package com.amresalehin.emregallery.ui

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amresalehin.emregallery.data.AppStorageBreakdown
import com.amresalehin.emregallery.data.AppStorageCleanupManager
import com.amresalehin.emregallery.data.ModelGroupSummary
import com.amresalehin.emregallery.data.ModelStorageGroup
import com.amresalehin.emregallery.data.StorageCleanupCategory
import com.amresalehin.emregallery.data.StorageSyncEvents
import com.amresalehin.emregallery.ocr.OcrSyncEvents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun StorageAndDataScreen(
    onBack: () -> Unit,
    onMetadataCachesCleared: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnMetadataCleared = rememberUpdatedState(onMetadataCachesCleared)

    var breakdown by remember { mutableStateOf<AppStorageBreakdown?>(null) }
    var isScanning by remember { mutableStateOf(true) }
    var busyKey by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isStatusWarning by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var scanJob by remember { mutableStateOf<Job?>(null) }

    var showClearAllDialog by remember { mutableStateOf(false) }
    var pendingCategoryConfirm by remember { mutableStateOf<StorageCleanupCategory?>(null) }
    var pendingModelGroupConfirm by remember { mutableStateOf<ModelStorageGroup?>(null) }

    fun refreshBreakdown() {
        scanJob?.cancel()
        scanJob = scope.launch {
            isScanning = true
            scanError = null
            try {
                breakdown = AppStorageCleanupManager.inspectStorage(context)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                scanError = t.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Could not calculate storage usage."
            } finally {
                isScanning = false
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshBreakdown()
    }

    // Re-sync automatically when returning from Indexing Status, OCR Settings, Browser, or background.
    DisposableEffect(lifecycleOwner) {
        var seenResume = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (seenResume && busyKey == null) {
                    refreshBreakdown()
                }
                seenResume = true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        var first = true
        StorageSyncEvents.storageVersion.collect {
            if (first) {
                first = false
                return@collect
            }
            if (busyKey == null) refreshBreakdown()
        }
    }

    LaunchedEffect(Unit) {
        var first = true
        OcrSyncEvents.modelInventoryVersion.collect {
            if (first) {
                first = false
                return@collect
            }
            if (busyKey == null) refreshBreakdown()
        }
    }

    fun runClearAllSafe() {
        if (busyKey != null) return
        scanJob?.cancel()
        scope.launch {
            busyKey = "ALL"
            scanError = null
            try {
                val result = AppStorageCleanupManager.clearAllSafeCacheAndJunk(context)
                breakdown = AppStorageCleanupManager.inspectStorage(context)
                latestOnMetadataCleared.value.invoke()
                val freedLabel = Formatter.formatShortFileSize(context, result.bytesFreed)
                isStatusWarning = false
                statusMessage = if (result.bytesFreed > 0L) {
                    "Cleared $freedLabel (${formatFileCount(result.filesRemoved)}) of cache and temporary files."
                } else {
                    "Caches and temporary files are already clean."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                isStatusWarning = true
                statusMessage = t.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Failed to clear caches."
            } finally {
                busyKey = null
                isScanning = false
            }
        }
    }

    fun runClearCategory(category: StorageCleanupCategory) {
        if (busyKey != null) return
        scanJob?.cancel()
        scope.launch {
            busyKey = category.name
            scanError = null
            try {
                val result = AppStorageCleanupManager.clearCategory(context, category)
                breakdown = AppStorageCleanupManager.inspectStorage(context)
                if (category == StorageCleanupCategory.METADATA_CACHES) {
                    latestOnMetadataCleared.value.invoke()
                }
                val skipped = result.skippedReason
                isStatusWarning = skipped != null
                statusMessage = when {
                    skipped != null && result.bytesFreed > 0L ->
                        "Freed ${Formatter.formatShortFileSize(context, result.bytesFreed)}. $skipped"
                    skipped != null -> skipped
                    category == StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY -> {
                        if (result.bytesFreed > 0L) {
                            "Cleared browsing data, searches, and ${Formatter.formatShortFileSize(context, result.bytesFreed)} of WebView cache."
                        } else {
                            "Cleared browsing history, cookies, site storage, and recent searches."
                        }
                    }
                    result.bytesFreed > 0L ->
                        "Freed ${Formatter.formatShortFileSize(context, result.bytesFreed)} (${formatFileCount(result.filesRemoved)})."
                    else -> "Nothing to clear in this category."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                isStatusWarning = true
                statusMessage = t.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Failed to clear selected category."
            } finally {
                busyKey = null
                isScanning = false
            }
        }
    }

    fun runClearModelGroup(group: ModelStorageGroup) {
        if (busyKey != null) return
        scanJob?.cancel()
        scope.launch {
            busyKey = "MODEL_${group.name}"
            scanError = null
            try {
                val result = AppStorageCleanupManager.clearModelGroup(context, group)
                breakdown = AppStorageCleanupManager.inspectStorage(context)
                val skipped = result.skippedReason
                isStatusWarning = skipped != null
                statusMessage = when {
                    skipped != null -> skipped
                    result.bytesFreed > 0L ->
                        "Deleted ${group.displayName} (${Formatter.formatShortFileSize(context, result.bytesFreed)} freed)."
                    else -> "${group.displayName} is already removed."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                isStatusWarning = true
                statusMessage = t.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Failed to delete ${group.displayName}."
            } finally {
                busyKey = null
                isScanning = false
            }
        }
    }

    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back to settings")
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "Storage & Clear Data",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Caches, temporary files & downloaded models",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = { refreshBreakdown() },
                enabled = !isScanning && busyKey == null
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh storage usage")
            }
        }

        AnimatedVisibility(visible = isScanning) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 6.dp,
                bottom = 28.dp + navBottomPadding
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Error banner if scan failed
            if (scanError != null) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = scanError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { refreshBreakdown() }) {
                                Text("Retry")
                            }
                        }
                    }
                }
            }

            // Summary + Segmented Bar + One-tap Safe Cleanup Card
            item {
                val current = breakdown
                val safeBytes = current?.totalSafeCacheAndJunkBytes ?: 0L
                val safeFiles = current?.totalSafeCacheAndJunkFiles ?: 0
                val browserBytes = current?.browserAndSearchData?.bytes ?: 0L
                val modelBytes = current?.downloadedModels?.bytes ?: 0L
                val deviceAvail = current?.deviceAvailableBytes ?: 0L
                val deviceTotal = current?.deviceTotalBytes ?: 0L

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.DeleteSweep,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Reclaimable Cache & Junk",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (isScanning && current == null) {
                                        "Calculating..."
                                    } else {
                                        Formatter.formatShortFileSize(context, safeBytes)
                                    },
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                if (current != null && safeFiles > 0) {
                                    Text(
                                        text = formatFileCount(safeFiles),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (current != null && (safeBytes + browserBytes + modelBytes) > 0L) {
                            Spacer(Modifier.height(14.dp))
                            StorageCompositionBar(
                                cacheBytes = safeBytes,
                                browserBytes = browserBytes,
                                modelBytes = modelBytes
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                StorageLegendDot(
                                    color = MaterialTheme.colorScheme.primary,
                                    label = "Caches ${Formatter.formatShortFileSize(context, safeBytes)}"
                                )
                                if (browserBytes > 0L) {
                                    StorageLegendDot(
                                        color = MaterialTheme.colorScheme.secondary,
                                        label = "Web ${Formatter.formatShortFileSize(context, browserBytes)}"
                                    )
                                }
                                if (modelBytes > 0L) {
                                    StorageLegendDot(
                                        color = MaterialTheme.colorScheme.tertiary,
                                        label = "Models ${Formatter.formatShortFileSize(context, modelBytes)}"
                                    )
                                }
                            }
                        }

                        if (deviceAvail > 0L && deviceTotal > 0L) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "${Formatter.formatShortFileSize(context, deviceAvail)} free of ${Formatter.formatShortFileSize(context, deviceTotal)} on device",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(Modifier.height(14.dp))

                        Button(
                            onClick = { showClearAllDialog = true },
                            enabled = busyKey == null && !isScanning && safeBytes > 0L,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("storage_clear_all_cache_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            if (busyKey == "ALL") {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(10.dp))
                                Text("Clearing...")
                            } else {
                                Text("Clear All Cache & Junk")
                            }
                        }

                        statusMessage?.let { msg ->
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isStatusWarning) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                        }
                    }
                }
            }

            // Section: Safe Caches & Temp
            item {
                StorageSectionLabel("Caches & Temporary Files")
            }

            item {
                val summary = breakdown?.tempAndJunk
                StorageCleanupItemCard(
                    icon = Icons.Default.DeleteOutline,
                    title = "Temporary & Junk Files",
                    subtitle = "Decrypted vault temp files, backup staging, browser blob captures & orphaned temp media",
                    sizeText = formatCategorySummary(context, summary?.bytes, summary?.fileCount, isScanning),
                    isBusy = busyKey == StorageCleanupCategory.TEMP_AND_JUNK.name,
                    enabled = busyKey == null && (summary?.bytes ?: 0L) > 0L,
                    onClear = { runClearCategory(StorageCleanupCategory.TEMP_AND_JUNK) }
                )
            }

            item {
                val summary = breakdown?.imageAndThumbnailCache
                StorageCleanupItemCard(
                    icon = Icons.Default.Image,
                    title = "Image & Thumbnail Caches",
                    subtitle = "Coil disk/RAM cache, prepared grid thumbnails & face crop thumbnails (rebuilt automatically)",
                    sizeText = formatCategorySummary(context, summary?.bytes, summary?.fileCount, isScanning),
                    isBusy = busyKey == StorageCleanupCategory.IMAGE_AND_THUMBNAIL_CACHE.name,
                    enabled = busyKey == null && (summary?.bytes ?: 0L) > 0L,
                    onClear = { runClearCategory(StorageCleanupCategory.IMAGE_AND_THUMBNAIL_CACHE) }
                )
            }

            item {
                val summary = breakdown?.mapTileCache
                StorageCleanupItemCard(
                    icon = Icons.Default.Map,
                    title = "Map Tile Cache",
                    subtitle = "Cached Photo Map tiles (re-downloaded when browsing the map)",
                    sizeText = formatCategorySummary(context, summary?.bytes, summary?.fileCount, isScanning),
                    isBusy = busyKey == StorageCleanupCategory.MAP_TILE_CACHE.name,
                    enabled = busyKey == null && (summary?.bytes ?: 0L) > 0L,
                    onClear = { runClearCategory(StorageCleanupCategory.MAP_TILE_CACHE) }
                )
            }

            item {
                val summary = breakdown?.metadataCaches
                StorageCleanupItemCard(
                    icon = Icons.Default.Storage,
                    title = "Catalog & Metadata Caches",
                    subtitle = "SQLite media catalog, startup snapshot, EXIF cache, capture-date cache & map location cache",
                    sizeText = formatCategorySummary(context, summary?.bytes, summary?.fileCount, isScanning),
                    isBusy = busyKey == StorageCleanupCategory.METADATA_CACHES.name,
                    enabled = busyKey == null && (summary?.bytes ?: 0L) > 0L,
                    onClear = { runClearCategory(StorageCleanupCategory.METADATA_CACHES) }
                )
            }

            // Section: History & Website Data
            item {
                StorageSectionLabel("History & Website Data")
            }

            item {
                val current = breakdown
                val browserSummary = formatBrowserAndSearchSummary(context, current, isScanning)
                StorageCleanupItemCard(
                    icon = Icons.Default.History,
                    title = "Browser & Search History",
                    subtitle = "Clears in-app browser history, WebView cache, cookies, site storage, gallery & inbox searches",
                    sizeText = browserSummary,
                    isBusy = busyKey == StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY.name,
                    enabled = busyKey == null,
                    onClear = { pendingCategoryConfirm = StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY }
                )
            }

            // Section: On-Device AI & OCR Models (Granular + Delete All)
            item {
                StorageSectionLabel("Downloaded On-Device Models")
            }

            item {
                val current = breakdown
                val modelGroups = current?.modelGroups.orEmpty()
                val installedGroups = modelGroups.filter { it.bytes > 0L || it.fileCount > 0 }
                val totalModelBytes = current?.downloadedModels?.bytes ?: 0L
                val totalModelFiles = current?.downloadedModels?.fileCount ?: 0

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "AI, Face & OCR Models",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    if (installedGroups.isEmpty() && !isScanning) {
                                        "No downloaded on-device models stored"
                                    } else {
                                        "Manage individual model weights or remove all"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    formatCategorySummary(context, totalModelBytes, totalModelFiles, isScanning && current == null),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (installedGroups.size >= 2 || (installedGroups.isEmpty() && totalModelBytes > 0L)) {
                                Spacer(Modifier.width(8.dp))
                                TextButton(
                                    onClick = { pendingCategoryConfirm = StorageCleanupCategory.DOWNLOADED_MODELS },
                                    enabled = busyKey == null && totalModelBytes > 0L
                                ) {
                                    if (busyKey == StorageCleanupCategory.DOWNLOADED_MODELS.name) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Text(
                                            "Delete All",
                                            color = if (busyKey == null && totalModelBytes > 0L) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (installedGroups.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                            installedGroups.forEachIndexed { index, modelSummary ->
                                ModelGroupRow(
                                    context = context,
                                    summary = modelSummary,
                                    isBusy = busyKey == "MODEL_${modelSummary.group.name}" ||
                                        busyKey == StorageCleanupCategory.DOWNLOADED_MODELS.name,
                                    enabled = busyKey == null && !modelSummary.isBusyInService,
                                    onDelete = { pendingModelGroupConfirm = modelSummary.group }
                                )
                                if (index < installedGroups.lastIndex) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Safety note
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Your photos, videos, Locked Vault files, custom albums, tags, notes, and settings are never deleted from this screen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = { Text("Clear all cache & junk?") },
            text = {
                Text(
                    "This removes temporary files, thumbnail caches, map tiles, and rebuildable metadata caches. Your photos, Locked Vault, albums, browsing logins, and downloaded AI models will remain untouched."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearAllDialog = false
                        runClearAllSafe()
                    }
                ) {
                    Text("Clear All", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    pendingCategoryConfirm?.let { category ->
        val (title, body, confirmLabel) = when (category) {
            StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY -> Triple(
                "Clear browser & search history?",
                "This clears in-app browsing history, WebView cache, cookies, website storage, gallery recent searches, and downloader searches. Saved shortcuts and downloaded media will remain.",
                "Clear"
            )
            StorageCleanupCategory.DOWNLOADED_MODELS -> Triple(
                "Delete all downloaded models?",
                "This removes downloaded Semantic, Deep Read VLM, PP-OCRv5, Tesseract, and Face recognition model files to free storage. Active indexing tasks are protected. You can re-download models anytime from Indexing Status or OCR Settings.",
                "Delete Models"
            )
            else -> Triple("Clear data?", "Clear selected cached data?", "Clear")
        }

        AlertDialog(
            onDismissRequest = { pendingCategoryConfirm = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingCategoryConfirm = null
                        runClearCategory(category)
                    }
                ) {
                    Text(
                        confirmLabel,
                        color = if (category == StorageCleanupCategory.DOWNLOADED_MODELS) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingCategoryConfirm = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    pendingModelGroupConfirm?.let { group ->
        AlertDialog(
            onDismissRequest = { pendingModelGroupConfirm = null },
            title = { Text("Delete ${group.displayName}?") },
            text = {
                Text(
                    "This removes downloaded ${group.displayName} weights from your device. Your indexed results stay intact, and you can re-download the model anytime from Indexing Status or OCR Settings."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingModelGroupConfirm = null
                        runClearModelGroup(group)
                    }
                ) {
                    Text(
                        "Delete",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingModelGroupConfirm = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun StorageCompositionBar(
    cacheBytes: Long,
    browserBytes: Long,
    modelBytes: Long
) {
    val total = (cacheBytes + browserBytes + modelBytes).coerceAtLeast(1L).toFloat()
    val cacheFraction = (cacheBytes / total).coerceIn(0f, 1f)
    val browserFraction = (browserBytes / total).coerceIn(0f, 1f)
    val modelFraction = (modelBytes / total).coerceIn(0f, 1f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (cacheFraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .weight(cacheFraction.coerceAtLeast(0.02f))
                    .background(MaterialTheme.colorScheme.primary)
            )
        }
        if (browserFraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .weight(browserFraction.coerceAtLeast(0.02f))
                    .background(MaterialTheme.colorScheme.secondary)
            )
        }
        if (modelFraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .weight(modelFraction.coerceAtLeast(0.02f))
                    .background(MaterialTheme.colorScheme.tertiary)
            )
        }
    }
}

@Composable
private fun StorageLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ModelGroupRow(
    context: android.content.Context,
    summary: ModelGroupSummary,
    isBusy: Boolean,
    enabled: Boolean,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = summary.group.displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = if (summary.isBusyInService) {
                    "In use by active task — stop indexing or download first"
                } else {
                    "${Formatter.formatShortFileSize(context, summary.bytes)} · ${formatFileCount(summary.fileCount)}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (summary.isBusyInService) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        Spacer(Modifier.width(8.dp))
        TextButton(
            onClick = onDelete,
            enabled = enabled
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp
                )
            } else {
                Text(
                    text = "Delete",
                    color = if (enabled) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    }
                )
            }
        }
    }
}

@Composable
private fun StorageSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp)
    )
}

@Composable
private fun StorageCleanupItemCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    sizeText: String,
    isBusy: Boolean,
    enabled: Boolean,
    isDestructive: Boolean = false,
    onClear: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isDestructive) {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        icon,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = if (isDestructive) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    sizeText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(
                onClick = onClear,
                enabled = enabled
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(
                        text = if (isDestructive) "Delete" else "Clear",
                        color = if (enabled && isDestructive) {
                            MaterialTheme.colorScheme.error
                        } else if (enabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        }
                    )
                }
            }
        }
    }
}

private fun formatCategorySummary(
    context: android.content.Context,
    bytes: Long?,
    fileCount: Int?,
    isScanning: Boolean
): String {
    if (bytes == null) return if (isScanning) "Calculating..." else "0 B"
    val size = Formatter.formatShortFileSize(context, bytes)
    val count = fileCount ?: 0
    return if (bytes > 0L && count > 0) {
        "$size · ${formatFileCount(count)}"
    } else {
        size
    }
}

private fun formatBrowserAndSearchSummary(
    context: android.content.Context,
    breakdown: AppStorageBreakdown?,
    isScanning: Boolean
): String {
    if (breakdown == null) return if (isScanning) "Calculating..." else "Cookies & site data"
    val parts = mutableListOf<String>()
    if (breakdown.browserAndSearchData.bytes > 0L) {
        parts += "${Formatter.formatShortFileSize(context, breakdown.browserAndSearchData.bytes)} cache"
    }
    if (breakdown.browserHistoryCount > 0) {
        val n = breakdown.browserHistoryCount
        parts += "$n ${if (n == 1) "site" else "sites"}"
    }
    val searches = breakdown.gallerySearchCount + breakdown.inboxSearchCount
    if (searches > 0) {
        parts += "$searches ${if (searches == 1) "search" else "searches"}"
    }
    return if (parts.isEmpty()) "Cookies & site data" else parts.joinToString(" · ")
}

private fun formatFileCount(count: Int): String =
    if (count == 1) "1 file" else "$count files"

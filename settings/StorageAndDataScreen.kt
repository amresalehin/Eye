package com.amresalehin.emregallery.settings

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amresalehin.emregallery.core.storage.AppStorageBreakdown
import com.amresalehin.emregallery.core.storage.AppStorageCleanupManager
import com.amresalehin.emregallery.core.storage.ModelGroupSummary
import com.amresalehin.emregallery.core.storage.ModelStorageGroup
import com.amresalehin.emregallery.core.storage.StorageCleanupCategory
import com.amresalehin.emregallery.core.storage.StorageSyncEvents
import com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material3.ExperimentalMaterial3Api
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageAndDataScreen(
    onBack: () -> Unit,
    onMetadataCachesCleared: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnMetadataCleared = rememberUpdatedState(onMetadataCachesCleared)

    var breakdown by remember { mutableStateOf(AppStorageCleanupManager.getCachedBreakdown()) }
    var isScanning by remember { mutableStateOf(false) }
    var busyKey by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isStatusWarning by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var scanJob by remember { mutableStateOf<Job?>(null) }

    var showClearAllDialog by remember { mutableStateOf(false) }
    var pendingCategoryConfirm by remember { mutableStateOf<StorageCleanupCategory?>(null) }
    var pendingModelGroupConfirm by remember { mutableStateOf<ModelStorageGroup?>(null) }

    fun refreshBreakdown(silent: Boolean = false) {
        scanJob?.cancel()
        scanJob = scope.launch {
            if (!silent) {
                isScanning = true
            }
            scanError = null
            try {
                breakdown = AppStorageCleanupManager.inspectStorage(context)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                scanError = t.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Could not calculate storage usage."
            } finally {
                if (!silent) {
                    isScanning = false
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshBreakdown(silent = true)
    }

    // Re-sync automatically when returning from Indexing Status, OCR Settings, Browser, or background.
    DisposableEffect(lifecycleOwner) {
        var seenResume = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (seenResume && busyKey == null) {
                    refreshBreakdown(silent = true)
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
            if (busyKey == null) refreshBreakdown(silent = true)
        }
    }

    LaunchedEffect(Unit) {
        var first = true
        OcrSyncEvents.modelInventoryVersion.collect {
            if (first) {
                first = false
                return@collect
            }
            if (busyKey == null) refreshBreakdown(silent = true)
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
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val pageBackground = MaterialTheme.colorScheme.background
    val cardBackground = MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(
        1.dp,
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        val storageHaptic = LocalHapticFeedback.current
        val storagePullRefreshState = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = isScanning,
            onRefresh = {
                storageHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (!isScanning && busyKey == null) refreshBreakdown()
            },
            modifier = Modifier.fillMaxSize(),
            state = storagePullRefreshState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = storagePullRefreshState,
                    isRefreshing = isScanning,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = statusBarTop + 68.dp)
                )
            }
        ) {
        LazyColumn(
            flingBehavior = rememberGalleryFlingBehavior(),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 68.dp,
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
                                Icons.Outlined.Warning,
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

            // Render breakdown cards only once data is ready to avoid a collapsed placeholder flash on open.
            val currentBreakdown = breakdown
            if (currentBreakdown != null) {
            // Summary + Segmented Bar + One-tap Safe Cleanup Card
            item {
                val current = breakdown
                val safeBytes = current?.totalSafeCacheAndJunkBytes ?: 0L
                val safeFiles = current?.totalSafeCacheAndJunkFiles ?: 0
                val browserBytes = current?.browserAndSearchData?.bytes ?: 0L
                val modelBytes = current?.downloadedModels?.bytes ?: 0L

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    color = cardBackground,
                    border = cardBorder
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
                StorageSectionLabel("Caches")
            }

            item {
                val summary = breakdown?.tempAndJunk
                StorageCleanupItemCard(
                    icon = Icons.Outlined.DeleteOutline,
                    title = "Temporary & Junk",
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
                    title = "Image & Thumbnails",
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
                    title = "Map Tiles",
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
                    title = "Catalog & Metadata",
                    sizeText = formatCategorySummary(context, summary?.bytes, summary?.fileCount, isScanning),
                    isBusy = busyKey == StorageCleanupCategory.METADATA_CACHES.name,
                    enabled = busyKey == null && (summary?.bytes ?: 0L) > 0L,
                    onClear = { runClearCategory(StorageCleanupCategory.METADATA_CACHES) }
                )
            }

            // Section: History & Website Data
            item {
                StorageSectionLabel("History")
            }

            item {
                val current = breakdown
                val browserSummary = formatBrowserAndSearchSummary(context, current, isScanning)
                StorageCleanupItemCard(
                    icon = Icons.Default.History,
                    title = "Browser & Search",
                    sizeText = browserSummary,
                    isBusy = busyKey == StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY.name,
                    enabled = busyKey == null,
                    onClear = { pendingCategoryConfirm = StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY }
                )
            }

            // Section: On-Device AI & OCR Models (Granular + Delete All)
            item {
                StorageSectionLabel("Models")
            }

            item {
                val current = breakdown
                val modelGroups = current?.modelGroups.orEmpty()
                val installedGroups = modelGroups.filter { it.bytes > 0L || it.fileCount > 0 }
                val totalModelBytes = current?.downloadedModels?.bytes ?: 0L
                val totalModelFiles = current?.downloadedModels?.fileCount ?: 0

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    color = cardBackground,
                    border = cardBorder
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
                                        Icons.Outlined.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "On-Device Models",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(2.dp))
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
            }

        }
        }

        // Floating Top Bar matching IndexingStatusScreen & BackupRestoreScreen
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            ) {
                Text(
                    text = "Storage & Data",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }

            Surface(
                onClick = { if (!isScanning && busyKey == null) refreshBreakdown() },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = "Refresh",
                        tint = if (!isScanning && busyKey == null) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        },
                        modifier = Modifier.size(20.dp)
                    )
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
    sizeText: String,
    isBusy: Boolean,
    enabled: Boolean,
    isDestructive: Boolean = false,
    onClear: () -> Unit
) {
    val cardBg = MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(
        1.dp,
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = cardBg,
        border = cardBorder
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

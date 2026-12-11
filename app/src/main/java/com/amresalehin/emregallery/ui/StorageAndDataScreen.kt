package com.amresalehin.emregallery.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.data.AppStorageBreakdown
import com.amresalehin.emregallery.data.AppStorageCleanupManager
import com.amresalehin.emregallery.data.StorageCleanupCategory
import kotlinx.coroutines.launch

@Composable
fun StorageAndDataScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var breakdown by remember { mutableStateOf<AppStorageBreakdown?>(null) }
    var isScanning by remember { mutableStateOf(true) }
    var busyCategory by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    var showClearAllDialog by remember { mutableStateOf(false) }
    var pendingCategoryConfirm by remember { mutableStateOf<StorageCleanupCategory?>(null) }

    fun refreshBreakdown() {
        scope.launch {
            isScanning = true
            breakdown = runCatching { AppStorageCleanupManager.inspectStorage(context) }.getOrNull()
            isScanning = false
        }
    }

    LaunchedEffect(Unit) {
        refreshBreakdown()
    }

    fun runClearAllSafe() {
        if (busyCategory != null) return
        scope.launch {
            busyCategory = "ALL"
            val result = runCatching {
                AppStorageCleanupManager.clearAllSafeCacheAndJunk(context)
            }.getOrNull()
            breakdown = runCatching { AppStorageCleanupManager.inspectStorage(context) }.getOrNull()
            busyCategory = null
            val freedLabel = result?.let { Formatter.formatShortFileSize(context, it.bytesFreed) } ?: "0 B"
            val msg = if ((result?.bytesFreed ?: 0L) > 0L) {
                "Cleared $freedLabel of cache and temporary files."
            } else {
                "Caches and temporary files are already clean."
            }
            statusMessage = msg
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun runClearCategory(category: StorageCleanupCategory) {
        if (busyCategory != null) return
        scope.launch {
            busyCategory = category.name
            val result = runCatching {
                AppStorageCleanupManager.clearCategory(context, category)
            }.getOrNull()
            breakdown = runCatching { AppStorageCleanupManager.inspectStorage(context) }.getOrNull()
            busyCategory = null
            val msg = when (category) {
                StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY ->
                    "Cleared browsing data and recent searches."
                else -> {
                    val freed = result?.bytesFreed ?: 0L
                    if (freed > 0L) {
                        "Freed ${Formatter.formatShortFileSize(context, freed)}."
                    } else {
                        "Nothing to clear in this category."
                    }
                }
            }
            statusMessage = msg
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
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
                enabled = !isScanning && busyCategory == null
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh storage usage")
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Summary + One-tap Safe Cleanup Card
            item {
                val safeBytes = breakdown?.totalSafeCacheAndJunkBytes ?: 0L
                val modelBytes = breakdown?.downloadedModels?.bytes ?: 0L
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
                                    text = if (isScanning && breakdown == null) {
                                        "Calculating..."
                                    } else {
                                        Formatter.formatShortFileSize(context, safeBytes)
                                    },
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (modelBytes > 0L) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Plus ${Formatter.formatShortFileSize(context, modelBytes)} in downloaded AI & OCR models (kept unless removed below).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(Modifier.height(14.dp))

                        Button(
                            onClick = { showClearAllDialog = true },
                            enabled = busyCategory == null && !isScanning && safeBytes > 0L,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("storage_clear_all_cache_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            if (busyCategory == "ALL") {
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
                                color = MaterialTheme.colorScheme.primary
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
                StorageCleanupItemCard(
                    icon = Icons.Default.DeleteOutline,
                    title = "Temporary & Junk Files",
                    subtitle = "Decrypted vault temp files, backup staging, browser blob captures & orphaned temp media",
                    sizeText = formatCategorySize(context, breakdown?.tempAndJunk?.bytes, isScanning),
                    isBusy = busyCategory == StorageCleanupCategory.TEMP_AND_JUNK.name,
                    enabled = busyCategory == null && (breakdown?.tempAndJunk?.bytes ?: 0L) > 0L,
                    onClear = { runClearCategory(StorageCleanupCategory.TEMP_AND_JUNK) }
                )
            }

            item {
                StorageCleanupItemCard(
                    icon = Icons.Default.Image,
                    title = "Image & Thumbnail Caches",
                    subtitle = "Coil disk/RAM cache, prepared grid thumbnails & face crop thumbnails (rebuilt automatically)",
                    sizeText = formatCategorySize(context, breakdown?.imageAndThumbnailCache?.bytes, isScanning),
                    isBusy = busyCategory == StorageCleanupCategory.IMAGE_AND_THUMBNAIL_CACHE.name,
                    enabled = busyCategory == null && (breakdown?.imageAndThumbnailCache?.bytes ?: 0L) > 0L,
                    onClear = { runClearCategory(StorageCleanupCategory.IMAGE_AND_THUMBNAIL_CACHE) }
                )
            }

            item {
                StorageCleanupItemCard(
                    icon = Icons.Default.Map,
                    title = "Map Tile Cache",
                    subtitle = "Cached Photo Map tiles (re-downloaded when browsing the map)",
                    sizeText = formatCategorySize(context, breakdown?.mapTileCache?.bytes, isScanning),
                    isBusy = busyCategory == StorageCleanupCategory.MAP_TILE_CACHE.name,
                    enabled = busyCategory == null && (breakdown?.mapTileCache?.bytes ?: 0L) > 0L,
                    onClear = { runClearCategory(StorageCleanupCategory.MAP_TILE_CACHE) }
                )
            }

            item {
                StorageCleanupItemCard(
                    icon = Icons.Default.Storage,
                    title = "Catalog & Metadata Caches",
                    subtitle = "Startup catalog snapshot, EXIF cache, capture-date cache & map location cache",
                    sizeText = formatCategorySize(context, breakdown?.metadataCaches?.bytes, isScanning),
                    isBusy = busyCategory == StorageCleanupCategory.METADATA_CACHES.name,
                    enabled = busyCategory == null && (breakdown?.metadataCaches?.bytes ?: 0L) > 0L,
                    onClear = { runClearCategory(StorageCleanupCategory.METADATA_CACHES) }
                )
            }

            // Section: History & Website Data
            item {
                StorageSectionLabel("History & Website Data")
            }

            item {
                StorageCleanupItemCard(
                    icon = Icons.Default.History,
                    title = "Browser & Search History",
                    subtitle = "Clears in-app browser history, cookies, website storage & recent gallery searches",
                    sizeText = "History & cookies",
                    isBusy = busyCategory == StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY.name,
                    enabled = busyCategory == null,
                    onClear = { pendingCategoryConfirm = StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY }
                )
            }

            // Section: On-Device AI & OCR Models
            item {
                StorageSectionLabel("Downloaded On-Device Models")
            }

            item {
                StorageCleanupItemCard(
                    icon = Icons.Default.AutoAwesome,
                    title = "AI, Face & OCR Models",
                    subtitle = "Semantic search, Deep Read VLM, PP-OCRv5, Tesseract & face recognition model weights",
                    sizeText = formatCategorySize(context, breakdown?.downloadedModels?.bytes, isScanning),
                    isBusy = busyCategory == StorageCleanupCategory.DOWNLOADED_MODELS.name,
                    enabled = busyCategory == null && (breakdown?.downloadedModels?.bytes ?: 0L) > 0L,
                    isDestructive = true,
                    onClear = { pendingCategoryConfirm = StorageCleanupCategory.DOWNLOADED_MODELS }
                )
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
                "This clears in-app browsing history, cookies, website storage, and recent gallery searches. Saved shortcuts and downloaded media will remain.",
                "Clear"
            )
            StorageCleanupCategory.DOWNLOADED_MODELS -> Triple(
                "Delete downloaded models?",
                "This removes downloaded Semantic, Deep Read VLM, PP-OCRv5, Tesseract, and Face recognition model files to free storage. You can re-download them anytime from Indexing Status or OCR Settings.",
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

private fun formatCategorySize(
    context: android.content.Context,
    bytes: Long?,
    isScanning: Boolean
): String {
    if (bytes == null) return if (isScanning) "Calculating..." else "0 B"
    return Formatter.formatShortFileSize(context, bytes)
}

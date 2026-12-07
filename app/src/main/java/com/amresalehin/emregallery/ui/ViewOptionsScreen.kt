package com.amresalehin.emregallery.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.amresalehin.emregallery.data.HiddenMediaScanner
import com.amresalehin.emregallery.data.MediaItem
import java.util.Locale

private object ViewOptionsHiddenFolderCache {
    @Volatile
    var discoveredMedia: List<MediaItem> = emptyList()
}

@Composable
fun ViewOptionsScreen(
    folderPaths: List<String>,
    hiddenFolders: Set<String>,
    visibleHiddenFolders: Set<String>,
    onFolderVisibilityChange: (String, Boolean) -> Unit,
    onHiddenFolderVisibilityChange: (String, Boolean) -> Unit,
    onBack: () -> Unit,
    media: List<MediaItem> = emptyList(),
    folderSortOrder: String = "name_asc",
    groupBy: String = "none",
    gridColumns: Int = 2,
    gridStyle: String = "square",
    listViewSelected: Boolean = true,
    onOpenViewOptions: () -> Unit = {}
) {
    val context = LocalContext.current
    val allFilesGranted = remember { hasAllFilesAccess() }

    // Show cached hidden folders immediately on frame 1 and refresh in the background so every
    // hidden folder appears in the unified list (toggled off by default unless opted in).
    var discoveredHiddenMedia by remember {
        mutableStateOf(
            if (allFilesGranted) ViewOptionsHiddenFolderCache.discoveredMedia else emptyList()
        )
    }
    LaunchedEffect(allFilesGranted) {
        if (allFilesGranted) {
            val scanned = runCatching {
                HiddenMediaScanner.scanHiddenMedia(context.applicationContext, media)
            }.getOrDefault(emptyList())
            ViewOptionsHiddenFolderCache.discoveredMedia = scanned
            discoveredHiddenMedia = scanned
        }
    }

    val visibleHiddenKeys = remember(visibleHiddenFolders) {
        visibleHiddenFolders.map { normalizeDeviceFolderPath(it).lowercase(Locale.ROOT) }.toSet()
    }
    val regularFolderKeys = remember(folderPaths, visibleHiddenKeys) {
        folderPaths
            .map { normalizeDeviceFolderPath(it).lowercase(Locale.ROOT) }
            .filter { it !in visibleHiddenKeys }
            .toSet()
    }
    val hiddenOnlyFolderKeys = remember(discoveredHiddenMedia, regularFolderKeys, visibleHiddenKeys) {
        val discoveredKeys = discoveredHiddenMedia.asSequence()
            .map { normalizeDeviceFolderPath(it.relativePath).lowercase(Locale.ROOT) }
            .filter { it !in regularFolderKeys }
            .toSet()
        discoveredKeys + visibleHiddenKeys
    }
    val combinedMedia = remember(media, discoveredHiddenMedia) {
        if (discoveredHiddenMedia.isEmpty()) {
            media
        } else {
            val existingUris = media.mapTo(HashSet(media.size)) { it.uri }
            media + discoveredHiddenMedia.filter { it.uri !in existingUris }
        }
    }
    val extraFolderPaths = remember(folderPaths, hiddenFolders, visibleHiddenFolders) {
        (folderPaths + hiddenFolders + visibleHiddenFolders)
            .map(::normalizeDeviceFolderPath)
            .distinctBy { it.lowercase(Locale.ROOT) }
    }

    DeviceFoldersScreen(
        media = combinedMedia,
        onBack = onBack,
        onOpenFolder = {},
        folderSortOrder = folderSortOrder,
        groupBy = groupBy,
        gridColumns = gridColumns,
        gridStyle = gridStyle,
        listViewSelected = listViewSelected,
        onOpenViewOptions = onOpenViewOptions,
        extraFolderPaths = extraFolderPaths,
        visibilityMode = true,
        isFolderVisible = { path ->
            val normalized = normalizeDeviceFolderPath(path)
            val key = normalized.lowercase(Locale.ROOT)
            if (key in hiddenOnlyFolderKeys) {
                key in visibleHiddenKeys
            } else {
                !isGalleryFolderHidden(normalized, hiddenFolders)
            }
        },
        onToggleFolderVisibility = { path, visible ->
            val normalized = normalizeDeviceFolderPath(path)
            val key = normalized.lowercase(Locale.ROOT)
            if (key in hiddenOnlyFolderKeys) {
                onHiddenFolderVisibilityChange(normalized, visible)
            } else {
                onFolderVisibilityChange(normalized, visible)
            }
        }
    )
}

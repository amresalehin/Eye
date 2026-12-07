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
    showHiddenFiles: Boolean,
    onShowHiddenFilesChange: (Boolean) -> Unit,
    onRescanHiddenFiles: () -> Unit,
    folderPaths: List<String>,
    hiddenFolders: Set<String>,
    onFolderVisibilityChange: (String, Boolean) -> Unit,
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

    // Discover hidden folders in the background when Show Hidden Files is off so they still
    // appear in the unified DeviceFoldersScreen list (toggled off by default) with previews.
    var discoveredHiddenMedia by remember {
        mutableStateOf(
            if (!showHiddenFiles && allFilesGranted) ViewOptionsHiddenFolderCache.discoveredMedia else emptyList()
        )
    }
    LaunchedEffect(allFilesGranted, showHiddenFiles) {
        if (!showHiddenFiles && allFilesGranted) {
            val scanned = runCatching {
                HiddenMediaScanner.scanHiddenMedia(context.applicationContext, media)
            }.getOrDefault(emptyList())
            ViewOptionsHiddenFolderCache.discoveredMedia = scanned
            discoveredHiddenMedia = scanned
        } else if (showHiddenFiles) {
            discoveredHiddenMedia = emptyList()
            onRescanHiddenFiles()
        }
    }

    val regularFolderKeys = remember(folderPaths) {
        folderPaths.map { normalizeDeviceFolderPath(it).lowercase(Locale.ROOT) }.toSet()
    }
    val hiddenOnlyFolderPaths = remember(discoveredHiddenMedia, regularFolderKeys, showHiddenFiles) {
        if (showHiddenFiles) {
            emptyList()
        } else {
            discoveredHiddenMedia.asSequence()
                .map { normalizeDeviceFolderPath(it.relativePath) }
                .distinctBy { it.lowercase(Locale.ROOT) }
                .filter { it.lowercase(Locale.ROOT) !in regularFolderKeys }
                .toList()
        }
    }
    val hiddenOnlyFolderKeys = remember(hiddenOnlyFolderPaths) {
        hiddenOnlyFolderPaths.map { it.lowercase(Locale.ROOT) }.toSet()
    }
    val combinedMedia = remember(media, discoveredHiddenMedia) {
        if (discoveredHiddenMedia.isEmpty()) media else media + discoveredHiddenMedia
    }
    val extraFolderPaths = remember(folderPaths, hiddenFolders) {
        (folderPaths + hiddenFolders)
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
            if (normalized.lowercase(Locale.ROOT) in hiddenOnlyFolderKeys) {
                false
            } else {
                !isGalleryFolderHidden(normalized, hiddenFolders)
            }
        },
        onToggleFolderVisibility = { path, visible ->
            val normalized = normalizeDeviceFolderPath(path)
            val isHiddenOnly = normalized.lowercase(Locale.ROOT) in hiddenOnlyFolderKeys
            if (isHiddenOnly && visible && !showHiddenFiles) {
                hiddenOnlyFolderPaths.forEach { otherPath ->
                    if (!otherPath.equals(normalized, ignoreCase = true)) {
                        onFolderVisibilityChange(otherPath, false)
                    }
                }
                onFolderVisibilityChange(normalized, true)
                onShowHiddenFilesChange(true)
            } else {
                onFolderVisibilityChange(normalized, visible)
            }
        }
    )
}

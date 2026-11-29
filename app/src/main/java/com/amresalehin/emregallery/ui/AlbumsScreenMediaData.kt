package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.MediaItem

internal data class AlbumFolderPreview(
    val key: String,
    val count: Int,
    val previewItems: List<MediaItem>
)

internal data class AlbumsScreenMediaData(
    val folders: List<AlbumFolderPreview> = emptyList(),
    val albumPreviews: Map<String, List<MediaItem>> = emptyMap(),
    val albumCounts: Map<String, Int> = emptyMap(),
    val binCount: Int = 0
)

internal fun normalizeDeviceFolderPath(path: String): String =
    path.trim().trim('/').ifBlank { "Internal storage" }

internal fun matchesDeviceFolderPath(
    itemRelativePath: String,
    selectedFolderPath: String
): Boolean {
    val itemPath = itemRelativePath.trim().trim('/')
    val folderPath = normalizeDeviceFolderPath(selectedFolderPath)
    return if (folderPath == "Internal storage") {
        itemPath.isBlank()
    } else {
        itemPath.equals(folderPath, ignoreCase = true) ||
            itemPath.startsWith("$folderPath/", ignoreCase = true)
    }
}

internal fun filterDeviceFolderMedia(
    media: List<MediaItem>,
    hidden: Set<String>,
    inBin: Set<String>,
    archive: Set<String>,
    folderPath: String
): List<MediaItem> {
    val normalizedFolderPath = normalizeDeviceFolderPath(folderPath)
    return media.filter { item ->
        item.uri !in hidden &&
            !item.isTrashed &&
            item.uri !in inBin &&
            item.uri !in archive &&
            matchesDeviceFolderPath(item.relativePath, normalizedFolderPath)
    }
}

private class FolderPreviewAccumulator(val key: String) {
    var count: Int = 0
    val previewItems = ArrayList<MediaItem>(4)
}

/**
 * Builds only the data the Albums landing screen needs.
 *
 * This is deliberately a plain function so callers can run it on Dispatchers.Default.
 * It performs one pass over the visible media list, instead of grouping the entire library
 * into duplicate per-folder lists and then rescanning that list once for every album card.
 */
internal fun buildAlbumsScreenMediaData(
    media: List<MediaItem>,
    hidden: Set<String>,
    inBin: Set<String>,
    archive: Set<String>,
    customAlbums: List<CustomAlbum>,
    includeFolders: Boolean = true
): AlbumsScreenMediaData {
    // Reverse album membership once. The media list is already in gallery display order,
    // so the first four hits for each album match its current card preview ordering.
    val albumIdsByUri = HashMap<String, MutableList<String>>()
    customAlbums.forEach { album ->
        album.mediaUris.forEach { uri ->
            albumIdsByUri.getOrPut(uri) { ArrayList(1) }.add(album.id)
        }
    }

    val albumPreviewBuilders = HashMap<String, ArrayList<MediaItem>>(customAlbums.size)
    val albumCounts = HashMap<String, Int>(customAlbums.size)
    customAlbums.forEach { album ->
        albumPreviewBuilders[album.id] = ArrayList(4)
        albumCounts[album.id] = 0
    }

    val folderBuilders = if (includeFolders) {
        LinkedHashMap<String, FolderPreviewAccumulator>()
    } else null
    var binCount = inBin.size

    media.forEach { item ->
        val isInBin = item.uri in inBin || item.isTrashed
        if (isInBin) {
            if (item.uri !in inBin) binCount++
            return@forEach
        }
        if (item.uri in hidden || item.uri in archive) return@forEach

        val folderKey = item.relativePath
            .substringBeforeLast('/', "Internal storage")
            .ifBlank { "Internal storage" }
        folderBuilders?.let { builders ->
            val folder = builders.getOrPut(folderKey) {
                FolderPreviewAccumulator(folderKey)
            }
            folder.count++
            if (folder.previewItems.size < 4) folder.previewItems.add(item)
        }

        albumIdsByUri[item.uri]?.forEach { albumId ->
            albumCounts[albumId] = (albumCounts[albumId] ?: 0) + 1
            val preview = albumPreviewBuilders[albumId]
            if (preview != null && preview.size < 4) preview.add(item)
        }
    }

    val folders = folderBuilders?.values
        ?.sortedByDescending { it.count }
        ?.map { folder ->
            AlbumFolderPreview(
                key = folder.key,
                count = folder.count,
                previewItems = folder.previewItems.toList()
            )
        } ?: emptyList()

    val albumPreviews = HashMap<String, List<MediaItem>>(albumPreviewBuilders.size)
    albumPreviewBuilders.forEach { (albumId, previews) ->
        albumPreviews[albumId] = previews.toList()
    }

    return AlbumsScreenMediaData(
        folders = folders,
        albumPreviews = albumPreviews,
        albumCounts = albumCounts,
        binCount = binCount
    )
}

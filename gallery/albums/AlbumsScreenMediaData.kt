package com.amresalehin.emregallery.gallery.albums

import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import com.amresalehin.emregallery.core.catalog.isNormalizedGalleryFolderHidden
import com.amresalehin.emregallery.core.catalog.normalizeHiddenFolderSet

internal data class DeviceFolderMediaProgress(
    val items: List<MediaItem>,
    val scannedItems: Int,
    val totalItems: Int,
    val isComplete: Boolean
)

internal data class AlbumFolderPreview(
    val key: String,
    val count: Int,
    val previewItems: List<MediaItem>
)

internal data class AlbumsScreenMediaData(
    val folders: List<AlbumFolderPreview> = emptyList(),
    val albumPreviews: Map<String, List<MediaItem>> = emptyMap(),
    val albumCounts: Map<String, Int> = emptyMap(),
    val albumLatestMillis: Map<String, Long> = emptyMap(),
    val binCount: Int = 0,
    val favouritesCount: Int = 0,
    val archiveCount: Int = 0,
    val legacyHiddenCount: Int = 0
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
        // A device-folder selection is a complete relative path, not a leaf name.
        // Keep same-named folders under different parents isolated.
        itemPath.equals(folderPath, ignoreCase = true) ||
            itemPath.startsWith("$folderPath/", ignoreCase = true)
    }
}

private fun MediaItem.isVisibleInDeviceFolder(
    hidden: Set<String>,
    inBin: Set<String>,
    archive: Set<String>,
    normalizedFolderPath: String
): Boolean =
    uri !in hidden &&
        !isTrashed &&
        uri !in inBin &&
        uri !in archive &&
        matchesDeviceFolderPath(relativePath, normalizedFolderPath)

internal fun filterDeviceFolderMedia(
    media: List<MediaItem>,
    hidden: Set<String>,
    inBin: Set<String>,
    archive: Set<String>,
    folderPath: String
): List<MediaItem> {
    val normalizedFolderPath = normalizeDeviceFolderPath(folderPath)
    return media.filter { item ->
        item.isVisibleInDeviceFolder(hidden, inBin, archive, normalizedFolderPath)
    }
}

/**
 * Emits cumulative, correctly scoped folder media while scanning the library.
 *
 * Checkpoints grow geometrically (256, 1,024, 4,096, ...), limiting repeated
 * grid rebuilds while still showing an early slice before the full scan completes.
 * The final emission is always marked complete, including when the folder is empty.
 */
internal fun filterDeviceFolderMediaProgressively(
    media: List<MediaItem>,
    hidden: Set<String>,
    inBin: Set<String>,
    archive: Set<String>,
    folderPath: String
): Flow<DeviceFolderMediaProgress> = flow {
    val normalizedFolderPath = normalizeDeviceFolderPath(folderPath)
    val matches = ArrayList<MediaItem>()
    val totalItems = media.size
    var nextCheckpoint = minOf(totalItems, 256)

    media.forEachIndexed { index, item ->
        if (item.isVisibleInDeviceFolder(hidden, inBin, archive, normalizedFolderPath)) {
            matches.add(item)
        }

        val scannedItems = index + 1
        if (scannedItems >= nextCheckpoint) {
            emit(
                DeviceFolderMediaProgress(
                    items = matches.toList(),
                    scannedItems = scannedItems,
                    totalItems = totalItems,
                    isComplete = false
                )
            )
            nextCheckpoint = if (nextCheckpoint >= totalItems) {
                Int.MAX_VALUE
            } else {
                (nextCheckpoint.toLong() * 4L)
                    .coerceAtMost(totalItems.toLong() + 1L)
                    .toInt()
            }
        }
    }

    emit(
        DeviceFolderMediaProgress(
            items = matches.toList(),
            scannedItems = totalItems,
            totalItems = totalItems,
            isComplete = true
        )
    )
}.flowOn(Dispatchers.Default)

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
    includeFolders: Boolean = true,
    hiddenFolders: Set<String> = emptySet(),
    favourites: Set<String> = emptySet()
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
    val albumLatestMillis = HashMap<String, Long>(customAlbums.size)
    customAlbums.forEach { album ->
        albumPreviewBuilders[album.id] = ArrayList(4)
        albumCounts[album.id] = 0
        albumLatestMillis[album.id] = 0L
    }

    val normalizedHiddenFolders = normalizeHiddenFolderSet(hiddenFolders)
    val folderBuilders = if (includeFolders) {
        LinkedHashMap<String, FolderPreviewAccumulator>()
    } else null
    var binCount = inBin.size
    var favouritesCount = 0
    var archiveCount = 0
    var legacyHiddenCount = 0

    media.forEach { item ->
        val isInBin = item.uri in inBin || item.isTrashed
        if (isInBin) {
            if (item.uri !in inBin) binCount++
            return@forEach
        }
        if (item.uri in hidden) {
            legacyHiddenCount++
            return@forEach
        }
        if (item.uri in archive) {
            archiveCount++
            return@forEach
        }
        if (item.uri in favourites) {
            favouritesCount++
        }

        val folderKey = item.relativePath
            .substringBeforeLast('/', "Internal storage")
            .ifBlank { "Internal storage" }
        if (!isNormalizedGalleryFolderHidden(item.relativePath, normalizedHiddenFolders)) {
            folderBuilders?.let { builders ->
                val folder = builders.getOrPut(folderKey) {
                    FolderPreviewAccumulator(folderKey)
                }
                folder.count++
                if (folder.previewItems.size < 4) folder.previewItems.add(item)
            }
        }

        val matchingAlbums = albumIdsByUri[item.uri]
        if (matchingAlbums != null) {
            val itemMillis = if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L
            matchingAlbums.forEach { albumId ->
                albumCounts[albumId] = (albumCounts[albumId] ?: 0) + 1
                val currentLatest = albumLatestMillis[albumId] ?: 0L
                if (itemMillis > currentLatest) {
                    albumLatestMillis[albumId] = itemMillis
                }
                val preview = albumPreviewBuilders[albumId]
                if (preview != null && preview.size < 4) preview.add(item)
            }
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
        albumLatestMillis = albumLatestMillis,
        binCount = binCount,
        favouritesCount = favouritesCount,
        archiveCount = archiveCount,
        legacyHiddenCount = legacyHiddenCount
    )
}

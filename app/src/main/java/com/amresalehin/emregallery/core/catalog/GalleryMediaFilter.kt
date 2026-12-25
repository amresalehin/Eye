package com.amresalehin.emregallery.core.catalog

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.amresalehin.emregallery.gallery.albums.filterDeviceFolderMediaProgressively
import com.amresalehin.emregallery.gallery.albums.matchesDeviceFolderPath
import com.amresalehin.emregallery.gallery.albums.normalizeDeviceFolderPath
import com.amresalehin.emregallery.navigation.Destination

data class PreparedFolderCollection(
    val folderPath: String,
    val returnDestination: Destination,
    val sourceMedia: List<MediaItem>,
    val sourceHidden: Set<String>,
    val sourceInBin: Set<String>,
    val sourceArchive: Set<String>,
    val filteredMedia: List<MediaItem>,
    val scannedItems: Int,
    val totalItems: Int,
    val isComplete: Boolean
)

/**
 * Pure filtering and collection-title helpers for the gallery screens.
 */
internal fun normalizeHiddenFolderSet(hiddenFolders: Set<String>): Set<String> {
    if (hiddenFolders.isEmpty()) return emptySet()
    return hiddenFolders.mapTo(HashSet(hiddenFolders.size)) { normalizeDeviceFolderPath(it).lowercase() }
}

internal fun isNormalizedGalleryFolderHidden(
    folderPath: String,
    normalizedHiddenFolders: Set<String>
): Boolean {
    if (normalizedHiddenFolders.isEmpty()) return false
    return normalizeDeviceFolderPath(folderPath).lowercase() in normalizedHiddenFolders
}

internal fun isGalleryFolderHidden(folderPath: String, hiddenFolders: Set<String>): Boolean {
    if (hiddenFolders.isEmpty()) return false
    val normalized = normalizeDeviceFolderPath(folderPath)
    return hiddenFolders.any { normalizeDeviceFolderPath(it).equals(normalized, ignoreCase = true) }
}

object GalleryMediaFilter {
    const val TAG_FILTER_PREFIX = "tag:"
    private const val RECENTLY_ADDED_WINDOW_MILLIS = 30L * 24 * 60 * 60 * 1000

    fun encodeTagFilter(tagPath: String): String {
        val normalized = MetadataNameNormalizer.normalizeTagPath(tagPath)
        return if (normalized.isNotEmpty()) "$TAG_FILTER_PREFIX$normalized" else "$TAG_FILTER_PREFIX${tagPath.trim()}"
    }

    fun extractTagFilterPath(albumFilter: String?): String? {
        if (albumFilter == null || !albumFilter.startsWith(TAG_FILTER_PREFIX)) return null
        return albumFilter.removePrefix(TAG_FILTER_PREFIX).trim().takeIf { it.isNotEmpty() }
    }

    private val SPECIAL_FILTER_KEYS = setOf(
        "Hidden", "Bin", "Archive", "Favourites", "Videos",
        "Recently added", "People", "Places", "Map", "Albums", "Folders"
    )

    fun filterStandardVisible(
        media: List<MediaItem>,
        hidden: Set<String>,
        inBin: Set<String>,
        archive: Set<String>,
        hiddenFolders: Set<String> = emptySet()
    ): List<MediaItem> {
        val normalizedHiddenFolders = normalizeHiddenFolderSet(hiddenFolders)
        return media.filter { item ->
            item.uri !in hidden &&
                !item.isTrashed &&
                item.uri !in inBin &&
                item.uri !in archive &&
                !isNormalizedGalleryFolderHidden(item.relativePath, normalizedHiddenFolders)
        }
    }

    fun filterVisibleMedia(
        media: List<MediaItem>,
        hidden: Set<String>,
        inBin: Set<String>,
        archive: Set<String>,
        favourites: Set<String>,
        albumFilter: String?,
        albumFilterReturnDestination: Destination,
        customAlbums: List<CustomAlbum>,
        isDeviceFolderCollection: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
        hiddenFolders: Set<String> = emptySet(),
        customTagsMap: Map<String, Set<String>> = emptyMap(),
        tagMatchedUris: Set<String> = emptySet()
    ): List<MediaItem> {
        val nowCutoff = nowMillis - RECENTLY_ADDED_WINDOW_MILLIS
        val isFolderScope = isDeviceFolderCollection ||
            albumFilterReturnDestination == Destination.DEVICE_FOLDERS ||
            albumFilterReturnDestination == Destination.HIDDEN_FOLDERS
        val activeTagPath = if (!isFolderScope) extractTagFilterPath(albumFilter) else null
        // Resolve the custom album once (O(M)) instead of scanning customAlbums for every media item (O(N*M)).
        val matchedCustomAlbum = if (!isFolderScope && activeTagPath == null && albumFilter != null && albumFilter !in SPECIAL_FILTER_KEYS) {
            customAlbums.firstOrNull {
                it.id == albumFilter || it.fullPath == albumFilter || it.name == albumFilter
            }
        } else {
            null
        }
        val matchedAlbumUris = matchedCustomAlbum?.mediaUris
        // Custom albums are independent of hidden device folders so their contents match their preview counts.
        val normalizedHiddenFolders = if (isFolderScope || matchedCustomAlbum != null) {
            emptySet()
        } else {
            normalizeHiddenFolderSet(hiddenFolders)
        }
        val normalizedFolderFilter = if (isFolderScope && albumFilter != null) {
            normalizeDeviceFolderPath(albumFilter)
        } else {
            null
        }

        return media.filter { item ->
            val isItemBinned = item.isTrashed || item.uri in inBin
            val inScope = when (albumFilter) {
                "Hidden" -> item.uri in hidden && !isItemBinned
                "Bin" -> isItemBinned
                "Archive" -> item.uri in archive && !isItemBinned
                else -> item.uri !in hidden &&
                    !isItemBinned &&
                    item.uri !in archive &&
                    !isNormalizedGalleryFolderHidden(item.relativePath, normalizedHiddenFolders)
            }
            if (!inScope) return@filter false

            when (albumFilter) {
                null, "Hidden", "Bin", "Archive", "People", "Places", "Map", "Albums", "Folders" -> true
                "Favourites" -> item.uri in favourites
                "Videos" -> item.isVideo
                "Recently added" -> item.dateAddedSeconds * 1000L > nowCutoff
                else -> {
                    if (normalizedFolderFilter != null) {
                        matchesDeviceFolderPath(item.relativePath, normalizedFolderFilter)
                    } else if (activeTagPath != null) {
                        item.uri in tagMatchedUris ||
                            customTagsMap[item.uri]?.any { rawTag ->
                                MetadataNameNormalizer.tagPathMatches(rawTag, activeTagPath, includeDescendants = true)
                            } == true
                    } else if (matchedAlbumUris != null) {
                        item.uri in matchedAlbumUris
                    } else {
                        item.relativePath.contains(albumFilter, ignoreCase = true)
                    }
                }
            }
        }
    }

    fun filterFavourites(
        media: List<MediaItem>,
        favourites: Set<String>,
        hidden: Set<String>,
        inBin: Set<String>,
        archive: Set<String>
    ): List<MediaItem> = media.filter {
        it.uri in favourites && it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive
    }

    fun filterBin(
        media: List<MediaItem>,
        inBin: Set<String>
    ): List<MediaItem> = media.filter { it.isTrashed || it.uri in inBin }

    fun filterVideos(
        media: List<MediaItem>,
        hidden: Set<String>,
        inBin: Set<String>,
        archive: Set<String>
    ): List<MediaItem> = media.filter {
        it.isVideo && it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive
    }

    fun filterRecentlyAdded(
        media: List<MediaItem>,
        hidden: Set<String>,
        inBin: Set<String>,
        archive: Set<String>,
        nowMillis: Long = System.currentTimeMillis()
    ): List<MediaItem> {
        val cutoff = nowMillis - RECENTLY_ADDED_WINDOW_MILLIS
        return media.filter { item ->
            item.uri !in hidden &&
                !item.isTrashed &&
                item.uri !in inBin &&
                item.uri !in archive &&
                item.dateAddedSeconds * 1000L > cutoff
        }
    }

    fun filterLegacyLocked(
        media: List<MediaItem>,
        hidden: Set<String>,
        inBin: Set<String>
    ): List<MediaItem> = media.filter { it.uri in hidden && !it.isTrashed && it.uri !in inBin }

    fun filterArchive(
        media: List<MediaItem>,
        archive: Set<String>,
        inBin: Set<String>,
        hidden: Set<String>
    ): List<MediaItem> = media.filter {
        it.uri in archive && !it.isTrashed && it.uri !in inBin && it.uri !in hidden
    }

    fun resolveCollectionMediaType(
        albumFilter: String?,
        albumFilterReturnDestination: Destination,
        activeCustomAlbum: CustomAlbum?,
        isDeviceFolderCollection: Boolean
    ): String? = when {
        isDeviceFolderCollection && albumFilter != null -> "folder"
        albumFilter != null && albumFilterReturnDestination in setOf(Destination.DEVICE_FOLDERS, Destination.HIDDEN_FOLDERS) -> "folder"
        extractTagFilterPath(albumFilter) != null -> "tag"
        activeCustomAlbum != null -> "album"
        else -> null
    }

    fun resolveCollectionTitle(
        albumFilter: String?,
        activeCustomAlbum: CustomAlbum?,
        albumFilterReturnDestination: Destination,
        isDeviceFolderCollection: Boolean
    ): String? {
        if (isDeviceFolderCollection || albumFilterReturnDestination in setOf(Destination.DEVICE_FOLDERS, Destination.HIDDEN_FOLDERS)) {
            return albumFilter
        }
        extractTagFilterPath(albumFilter)?.let { return it }
        return activeCustomAlbum?.fullPath ?: when (albumFilter) {
            "Hidden" -> "Locked folder"
            "Bin" -> "Bin"
            "Archive" -> "Archive"
            "Favourites" -> "Favourites"
            "Videos" -> "Videos"
            "Recently added" -> "Recently added"
            "People" -> "People & pets"
            "Places", "Map" -> "Map & Places"
            "Albums" -> "Albums"
            "Folders" -> "Device folders"
            else -> albumFilter
        }
    }
}

/**
 * Manages progressive background filtering when opening a device folder collection,
 * automatically restarting if the underlying media or visibility snapshot updates mid-scan.
 */
class DeviceFolderCollectionLoader(
    private val scope: CoroutineScope
) {
    private var folderOpenRequestId = 0
    private var activeJob: Job? = null

    private val _preparedCollection = MutableStateFlow<PreparedFolderCollection?>(null)
    val preparedCollection: StateFlow<PreparedFolderCollection?> = _preparedCollection.asStateFlow()

    fun cancelAndClear() {
        folderOpenRequestId += 1
        activeJob?.cancel()
        activeJob = null
        _preparedCollection.value = null
    }

    fun startLoading(
        requestedPath: String,
        returnDestination: Destination,
        snapshotProvider: () -> FolderSnapshotInputs,
        isFolderStillActive: (String) -> Boolean
    ) {
        folderOpenRequestId += 1
        val requestId = folderOpenRequestId
        activeJob?.cancel()

        val initialSnapshot = snapshotProvider()
        var sourceMedia = initialSnapshot.media
        var sourceHidden = initialSnapshot.hidden
        var sourceInBin = initialSnapshot.inBin
        var sourceArchive = initialSnapshot.archive

        _preparedCollection.value = PreparedFolderCollection(
            folderPath = requestedPath,
            returnDestination = returnDestination,
            sourceMedia = sourceMedia,
            sourceHidden = sourceHidden,
            sourceInBin = sourceInBin,
            sourceArchive = sourceArchive,
            filteredMedia = emptyList(),
            scannedItems = 0,
            totalItems = sourceMedia.size,
            isComplete = false
        )

        activeJob = scope.launch {
            while (requestId == folderOpenRequestId && isFolderStillActive(requestedPath)) {
                var sourceChangedDuringScan = false
                filterDeviceFolderMediaProgressively(
                    media = sourceMedia,
                    hidden = sourceHidden,
                    inBin = sourceInBin,
                    archive = sourceArchive,
                    folderPath = requestedPath
                ).takeWhile {
                    if (requestId != folderOpenRequestId || !isFolderStillActive(requestedPath)) {
                        false
                    } else {
                        val latest = snapshotProvider()
                        val sourceStillCurrent =
                            latest.media === sourceMedia &&
                                latest.hidden === sourceHidden &&
                                latest.inBin === sourceInBin &&
                                latest.archive === sourceArchive
                        if (!sourceStillCurrent) sourceChangedDuringScan = true
                        sourceStillCurrent
                    }
                }.collect { progress ->
                    _preparedCollection.value = PreparedFolderCollection(
                        folderPath = requestedPath,
                        returnDestination = returnDestination,
                        sourceMedia = sourceMedia,
                        sourceHidden = sourceHidden,
                        sourceInBin = sourceInBin,
                        sourceArchive = sourceArchive,
                        filteredMedia = progress.items,
                        scannedItems = progress.scannedItems,
                        totalItems = progress.totalItems,
                        isComplete = progress.isComplete
                    )
                    if (!progress.isComplete) delay(16L)
                }

                if (requestId != folderOpenRequestId || !isFolderStillActive(requestedPath)) {
                    return@launch
                }

                val latest = snapshotProvider()
                if (!sourceChangedDuringScan &&
                    sourceMedia === latest.media &&
                    sourceHidden === latest.hidden &&
                    sourceInBin === latest.inBin &&
                    sourceArchive === latest.archive
                ) {
                    return@launch
                }

                sourceMedia = latest.media
                sourceHidden = latest.hidden
                sourceInBin = latest.inBin
                sourceArchive = latest.archive
                _preparedCollection.value = PreparedFolderCollection(
                    folderPath = requestedPath,
                    returnDestination = returnDestination,
                    sourceMedia = sourceMedia,
                    sourceHidden = sourceHidden,
                    sourceInBin = sourceInBin,
                    sourceArchive = sourceArchive,
                    filteredMedia = emptyList(),
                    scannedItems = 0,
                    totalItems = sourceMedia.size,
                    isComplete = false
                )
            }
        }
    }

    suspend fun computeStandardVisible(
        media: List<MediaItem>,
        hidden: Set<String>,
        inBin: Set<String>,
        archive: Set<String>,
        favourites: Set<String>,
        albumFilter: String?,
        albumFilterReturnDestination: Destination,
        customAlbums: List<CustomAlbum>,
        isDeviceFolderCollection: Boolean,
        hiddenFolders: Set<String> = emptySet(),
        customTagsMap: Map<String, Set<String>> = emptyMap(),
        tagMatchedUris: Set<String> = emptySet()
    ): List<MediaItem> = if (media.size <= 150) {
        GalleryMediaFilter.filterVisibleMedia(
            media = media,
            hidden = hidden,
            inBin = inBin,
            archive = archive,
            favourites = favourites,
            albumFilter = albumFilter,
            albumFilterReturnDestination = albumFilterReturnDestination,
            customAlbums = customAlbums,
            isDeviceFolderCollection = isDeviceFolderCollection,
            hiddenFolders = hiddenFolders,
            customTagsMap = customTagsMap,
            tagMatchedUris = tagMatchedUris
        )
    } else {
        withContext(Dispatchers.Default) {
            GalleryMediaFilter.filterVisibleMedia(
                media = media,
                hidden = hidden,
                inBin = inBin,
                archive = archive,
                favourites = favourites,
                albumFilter = albumFilter,
                albumFilterReturnDestination = albumFilterReturnDestination,
                customAlbums = customAlbums,
                isDeviceFolderCollection = isDeviceFolderCollection,
                hiddenFolders = hiddenFolders,
                customTagsMap = customTagsMap,
                tagMatchedUris = tagMatchedUris
            )
        }
    }
}

data class FolderSnapshotInputs(
    val media: List<MediaItem>,
    val hidden: Set<String>,
    val inBin: Set<String>,
    val archive: Set<String>
)

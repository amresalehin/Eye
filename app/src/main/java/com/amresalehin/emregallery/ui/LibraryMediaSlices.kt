package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.data.MediaItem

/** Shared immutable destination lists, built in one background pass. */
internal data class LibraryMediaSlices(
    val available: List<MediaItem> = emptyList(),
    val favourites: List<MediaItem> = emptyList(),
    val bin: List<MediaItem> = emptyList(),
    val videos: List<MediaItem> = emptyList(),
    val recentlyAdded: List<MediaItem> = emptyList(),
    val locked: List<MediaItem> = emptyList(),
    val archived: List<MediaItem> = emptyList()
)

internal fun buildLibraryMediaSlices(
    media: List<MediaItem>,
    hidden: Set<String>,
    inBin: Set<String>,
    archive: Set<String>,
    favourites: Set<String>,
    nowMillis: Long
): LibraryMediaSlices {
    val cutoff = nowMillis - 30L * 24L * 60L * 60L * 1000L
    val available = ArrayList<MediaItem>()
    val favouriteItems = ArrayList<MediaItem>()
    val binItems = ArrayList<MediaItem>()
    val videoItems = ArrayList<MediaItem>()
    val recentItems = ArrayList<MediaItem>()
    val lockedItems = ArrayList<MediaItem>()
    val archivedItems = ArrayList<MediaItem>()

    media.forEach { item ->
        val trashed = item.isTrashed || item.uri in inBin
        val isHidden = item.uri in hidden
        val isArchived = item.uri in archive
        when {
            trashed -> binItems.add(item)
            isHidden -> lockedItems.add(item)
            isArchived -> archivedItems.add(item)
            else -> {
                available.add(item)
                if (item.uri in favourites) favouriteItems.add(item)
                if (item.isVideo) videoItems.add(item)
                if (item.dateAddedSeconds * 1000L > cutoff) recentItems.add(item)
            }
        }
    }
    return LibraryMediaSlices(available, favouriteItems, binItems, videoItems, recentItems, lockedItems, archivedItems)
}

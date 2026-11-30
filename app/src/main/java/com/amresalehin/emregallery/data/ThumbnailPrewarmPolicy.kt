package com.amresalehin.emregallery.data

internal object ThumbnailRequestParameters {
    const val IS_PREFETCH = "emre.thumbnail.prefetch"
}

/**
 * Background thumbnail preparation is allowed only while a media grid is visible and idle,
 * with no visible MediaStore thumbnail fetch or speculative Coil request active.
 */
internal fun shouldAllowBackgroundThumbnailPreparation(
    isScrolling: Boolean,
    activeVisibleRequests: Int,
    activePrefetchRequests: Int = 0,
    isGalleryVisible: Boolean = true
): Boolean = isGalleryVisible &&
    !isScrolling &&
    activeVisibleRequests == 0 &&
    activePrefetchRequests == 0


/**
 * Restores durable progress. An incomplete checkpoint at the end means the previous pass
 * finished with at least one failed item; restart from the beginning to recheck missing files.
 */
internal fun restoreThumbnailPrewarmIndex(
    mediaSize: Int,
    savedNextIndex: Int?,
    savedCompleted: Boolean
): Int {
    if (mediaSize <= 0) return 0
    val saved = savedNextIndex?.takeIf { it in 0..mediaSize } ?: return 0
    return when {
        savedCompleted && saved == mediaSize -> mediaSize
        saved < mediaSize -> saved
        else -> 0
    }
}

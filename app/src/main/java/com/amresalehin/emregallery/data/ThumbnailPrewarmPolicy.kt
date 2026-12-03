package com.amresalehin.emregallery.data

/**
 * Background thumbnail preparation is allowed only when the gallery is idle and no visible
 * MediaStore thumbnail fetch is active.
 */
internal fun shouldAllowBackgroundThumbnailPreparation(
    isScrolling: Boolean,
    activeVisibleRequests: Int,
    isGalleryActive: Boolean = true
): Boolean = isGalleryActive && !isScrolling && activeVisibleRequests == 0

/**
 * Produce a bounded, URI-deduplicated look-ahead list. Never pass the complete library to the
 * thumbnail worker; each new viewport replaces the previous window.
 */
internal fun boundedThumbnailLookAhead(
    items: Iterable<MediaItem>,
    maxItems: Int
): List<MediaItem> {
    if (maxItems <= 0) return emptyList()
    return items.asSequence()
        .filter { it.uri.isNotBlank() }
        .distinctBy { it.uri }
        .take(maxItems)
        .toList()
}

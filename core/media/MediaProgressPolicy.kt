package com.amresalehin.emregallery.core.media

internal const val MEDIA_PROGRESS_PUBLISH_THRESHOLD = 3072
internal const val MEDIA_TAIL_PROGRESS_PUBLISH_THRESHOLD = 64
internal const val MEDIA_TAIL_NEAR_END_ROWS = 240

/**
 * Publishes the initial page immediately, keeps background updates coarse, and switches
 * to immediate small-batch publication when the user scrolls near the loaded boundary.
 */
internal fun shouldPublishMediaProgress(
    hasPublishedProgress: Boolean,
    pendingItemCount: Int,
    isAtLoadedEnd: Boolean,
    isScrollingNearLoadedEnd: Boolean
): Boolean {
    if (!hasPublishedProgress) return true
    if (pendingItemCount >= MEDIA_PROGRESS_PUBLISH_THRESHOLD) return true
    return (isAtLoadedEnd || isScrollingNearLoadedEnd) &&
        pendingItemCount >= MEDIA_TAIL_PROGRESS_PUBLISH_THRESHOLD
}


/**
 * Some Home presentations require the full source set for globally correct ordering.
 * The loaded count is deliberately not part of this decision: small filtered collections
 * must continue through keyset pages rather than forcing a device-wide scan.
 */
internal fun shouldLoadCompleteMediaForHome(
    sortOrder: String,
    groupBy: String
): Boolean = sortOrder != "date_desc" || groupBy == "folder"

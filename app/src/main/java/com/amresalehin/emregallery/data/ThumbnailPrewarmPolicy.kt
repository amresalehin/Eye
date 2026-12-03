package com.amresalehin.emregallery.data

import kotlin.math.abs

internal const val DEFAULT_RAM_LOOK_AHEAD_ROWS = 3
internal const val DEFAULT_RAM_LOOK_BEHIND_ROWS = 1
internal const val DEFAULT_RAM_MAX_ITEMS = 12
internal const val DEFAULT_RAM_MICRO_BATCH_SIZE = 3
internal const val DEFAULT_DISK_LOOK_AHEAD_ROWS = 3
internal const val DEFAULT_DISK_MAX_ITEMS = 12
internal const val FAST_FLING_ROW_DELTA_THRESHOLD = 3

/**
 * Granular look-ahead schedule around the currently visible rows.
 *
 * - [ramMicroBatches]: Immediate look-ahead rows closest to the viewport (default 3 rows ahead +
 *   1 row behind), split into small row-sized micro-batches so row +1 warms into Coil's RAM cache
 *   before row +2 starts, and stale work cancels immediately when the user keeps scrolling.
 * - [diskItems]: A tight, bounded band just beyond the RAM window for idle disk-cache preparation.
 */
internal data class GranularLookAheadPlan(
    val ramMicroBatches: List<List<MediaItem>> = emptyList(),
    val diskItems: List<MediaItem> = emptyList()
)

/**
 * Run the bounded disk-prewarm worker whenever no visible thumbnail request is active.
 * It remains eligible during scrolling; visible requests always pre-empt speculative work.
 */
internal fun shouldAllowBackgroundThumbnailPreparation(
    activeVisibleRequests: Int,
    isGalleryActive: Boolean = true
): Boolean = isGalleryActive && activeVisibleRequests == 0

/**
 * Defer speculative look-ahead work during high-velocity flings so 100% of Coil's fetcher and
 * decoder slots stay free for the rows where the user actually lands.
 */
internal fun shouldDeferLookAheadForFling(
    previousAnchor: Int,
    currentAnchor: Int,
    isScrolling: Boolean,
    maxRowDelta: Int = FAST_FLING_ROW_DELTA_THRESHOLD
): Boolean = isScrolling && previousAnchor >= 0 && abs(currentAnchor - previousAnchor) > maxRowDelta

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

/**
 * Build a granular two-tier look-ahead plan around [visibleRowIndices]:
 * 1. Nearest rows ahead (and 1 row behind) chunked into small RAM-warmup micro-batches.
 * 2. Next few rows beyond the RAM window for idle disk preparation.
 *
 * Items already visible on screen are excluded so look-ahead never duplicates visible requests.
 */
internal fun buildGranularLookAheadPlan(
    rows: List<Pair<String, List<MediaItem>>>,
    visibleRowIndices: List<Int>,
    direction: Int,
    ramAheadRows: Int = DEFAULT_RAM_LOOK_AHEAD_ROWS,
    ramBehindRows: Int = DEFAULT_RAM_LOOK_BEHIND_ROWS,
    ramMaxItems: Int = DEFAULT_RAM_MAX_ITEMS,
    microBatchSize: Int = DEFAULT_RAM_MICRO_BATCH_SIZE,
    diskAheadRows: Int = DEFAULT_DISK_LOOK_AHEAD_ROWS,
    diskMaxItems: Int = DEFAULT_DISK_MAX_ITEMS
): GranularLookAheadPlan {
    if (rows.isEmpty() || visibleRowIndices.isEmpty()) return GranularLookAheadPlan()

    val lastIndex = rows.lastIndex
    val validVisible = visibleRowIndices.filter { it in 0..lastIndex }.distinct().sorted()
    if (validVisible.isEmpty()) return GranularLookAheadPlan()

    val visibleUris = HashSet<String>(validVisible.size * 4)
    for (rowIdx in validVisible) {
        for (item in rows[rowIdx].second) {
            if (item.uri.isNotBlank()) visibleUris.add(item.uri)
        }
    }

    val forward = direction >= 0
    val forwardAnchor = if (forward) validVisible.last() else validVisible.first()
    val backwardAnchor = if (forward) validVisible.first() else validVisible.last()
    val step = if (forward) 1 else -1

    val ramRowIndices = ArrayList<Int>(ramAheadRows.coerceAtLeast(0) + ramBehindRows.coerceAtLeast(0))
    for (offset in 1..ramAheadRows.coerceAtLeast(0)) {
        val idx = forwardAnchor + step * offset
        if (idx in 0..lastIndex) ramRowIndices.add(idx)
    }
    for (offset in 1..ramBehindRows.coerceAtLeast(0)) {
        val idx = backwardAnchor - step * offset
        if (idx in 0..lastIndex) ramRowIndices.add(idx)
    }

    val ramCandidates = ramRowIndices
        .asSequence()
        .flatMap { rows[it].second.asSequence() }
        .filter { it.uri.isNotBlank() && it.uri !in visibleUris }
        .asIterable()
    val ramItems = boundedThumbnailLookAhead(ramCandidates, ramMaxItems)
    val ramUris = ramItems.mapTo(HashSet(ramItems.size)) { it.uri }
    val ramMicroBatches = if (ramItems.isEmpty()) {
        emptyList()
    } else {
        ramItems.chunked(microBatchSize.coerceAtLeast(1))
    }

    val diskStartOffset = ramAheadRows.coerceAtLeast(0) + 1
    val diskEndOffset = diskStartOffset + diskAheadRows.coerceAtLeast(0) - 1
    val diskRowIndices = ArrayList<Int>(diskAheadRows.coerceAtLeast(0))
    if (diskAheadRows > 0) {
        for (offset in diskStartOffset..diskEndOffset) {
            val idx = forwardAnchor + step * offset
            if (idx in 0..lastIndex) diskRowIndices.add(idx)
        }
    }

    val diskCandidates = diskRowIndices
        .asSequence()
        .flatMap { rows[it].second.asSequence() }
        .filter { it.uri.isNotBlank() && it.uri !in visibleUris && it.uri !in ramUris }
        .asIterable()
    val diskItems = boundedThumbnailLookAhead(diskCandidates, diskMaxItems)

    return GranularLookAheadPlan(
        ramMicroBatches = ramMicroBatches,
        diskItems = diskItems
    )
}

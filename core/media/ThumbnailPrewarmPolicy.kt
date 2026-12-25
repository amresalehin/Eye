package com.amresalehin.emregallery.core.media

import kotlin.math.abs
import com.amresalehin.emregallery.core.catalog.MediaItem

internal const val DEFAULT_RAM_LOOK_AHEAD_ROWS = 3
internal const val DEFAULT_RAM_PREFETCH_ITEMS = 120
internal const val DEFAULT_RAM_LOOK_BEHIND_ROWS = 1
internal const val DEFAULT_RAM_MAX_ITEMS = DEFAULT_RAM_PREFETCH_ITEMS
internal const val DEFAULT_RAM_MICRO_BATCH_SIZE = 3
internal const val FAST_FLING_RAM_PREFETCH_ITEMS = 12
internal const val FAST_FLING_MICRO_BATCH_SIZE = 3
internal const val DEFAULT_DISK_LOOK_AHEAD_ROWS = 3
internal const val DEFAULT_DISK_MAX_ITEMS = 12
internal const val FAST_FLING_ROW_DELTA_THRESHOLD = 3

/**
 * Granular look-ahead schedule around the currently visible rows.
 *
 * - [ramMicroBatches]: Up to 120 forward items, split into small micro-batches so nearby items
 *   warm into Coil's RAM cache first; visible requests retain priority.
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
 * Detect a large viewport jump so look-ahead can shrink to a small landing window,
 * rather than stopping preparation completely during a fast fling.
 */
internal fun isFastScrollJump(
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
 * Build a two-tier look-ahead plan around [visibleRowIndices]:
 * 1. Up to [ramMaxItems] forward items, chunked into small RAM-warmup micro-batches.
 * 2. Next few rows beyond the RAM window for low-priority disk preparation.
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

    // Collect only as many rows as needed to reach the item cap. Home can pass the
    // library row count as the maximum search range, but this loop stops as soon as its
    // 120-item RAM window is full instead of building an index across the whole library.
    val safeRamMaxItems = ramMaxItems.coerceAtLeast(0)
    val ramRowIndices = ArrayList<Int>(
        minOf(
            ramAheadRows.coerceAtLeast(0) + ramBehindRows.coerceAtLeast(0),
            safeRamMaxItems
        )
    )
    val ramItems = ArrayList<MediaItem>(safeRamMaxItems)
    val ramUris = HashSet<String>(safeRamMaxItems)
    fun collectRamRow(index: Int): Boolean {
        if (index !in 0..lastIndex) return true
        ramRowIndices.add(index)
        for (item in rows[index].second) {
            if (item.uri.isBlank() || item.uri in visibleUris || !ramUris.add(item.uri)) continue
            ramItems.add(item)
            if (ramItems.size >= safeRamMaxItems) return false
        }
        return true
    }

    if (safeRamMaxItems > 0) {
        for (offset in 1..ramAheadRows.coerceAtLeast(0)) {
            val index = forwardAnchor + step * offset
            if (!collectRamRow(index)) break
        }
        if (ramItems.size < safeRamMaxItems) {
            for (offset in 1..ramBehindRows.coerceAtLeast(0)) {
                val index = backwardAnchor - step * offset
                if (!collectRamRow(index)) break
            }
        }
    }

    val ramMicroBatches = if (ramItems.isEmpty()) {
        emptyList()
    } else {
        ramItems.chunked(microBatchSize.coerceAtLeast(1))
    }

    val diskStartOffset = (ramRowIndices.maxOfOrNull { kotlin.math.abs(it - forwardAnchor) } ?: 0) + 1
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

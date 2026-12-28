package com.amresalehin.emregallery.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.amresalehin.emregallery.core.catalog.MediaItem

class ThumbnailPrewarmPolicyTest {

    private fun item(id: Long, uri: String = "content://media/$id") = MediaItem(
        id = id,
        uri = uri,
        name = "image_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = id,
        dateTakenMillis = id * 1_000L,
        sizeBytes = 1L,
        width = 1,
        height = 1,
        relativePath = "Pictures/",
        isVideo = false
    )

    private fun sampleRows(rowCount: Int, perRow: Int = 3): List<Pair<String, List<MediaItem>>> =
        (0 until rowCount).map { rowIdx ->
            val startId = rowIdx * perRow + 1L
            "row_$rowIdx" to (0 until perRow).map { offset -> item(startId + offset) }
        }

    @Test
    fun allowsPrewarmDuringScrollGapsWhenNoVisibleFetchIsRunning() {
        assertTrue(shouldAllowBackgroundThumbnailPreparation(activeVisibleRequests = 0))
    }

    @Test
    fun pausesPrewarmWhileAnyVisibleFetchIsRunning() {
        assertFalse(shouldAllowBackgroundThumbnailPreparation(activeVisibleRequests = 1))
    }

    @Test
    fun pausesPrewarmWhileMultipleVisibleFetchesAreRunning() {
        assertFalse(shouldAllowBackgroundThumbnailPreparation(activeVisibleRequests = 3))
    }

    @Test
    fun pausesPrewarmWhenHomeIsNotVisible() {
        assertFalse(
            shouldAllowBackgroundThumbnailPreparation(
                activeVisibleRequests = 0,
                isGalleryActive = false
            )
        )
    }

    @Test
    fun lookAheadIsBoundedAndDeduplicatedByUri() {
        val first = item(1L)
        val duplicateUri = item(2L, first.uri)
        val items = listOf(first, duplicateUri, item(3L), item(4L), item(5L))

        assertEquals(
            listOf(first, item(3L), item(4L)),
            boundedThumbnailLookAhead(items, maxItems = 3)
        )
    }

    @Test
    fun lookAheadRejectsBlankUrisAndNonPositiveLimits() {
        assertTrue(boundedThumbnailLookAhead(listOf(item(1L, "")), 10).isEmpty())
        assertTrue(boundedThumbnailLookAhead(listOf(item(1L)), 0).isEmpty())
    }

    @Test
    fun granularLookAheadSplitsNearestForwardRowsIntoMicroBatchesAndExcludesVisible() {
        val rows = sampleRows(rowCount = 12, perRow = 3)
        // Visible rows: 2 and 3. Forward (+1) RAM window should be rows 4, 5, 6 then behind row 1.
        // Disk window should be rows 7, 8, 9.
        val plan = buildGranularLookAheadPlan(
            rows = rows,
            visibleRowIndices = listOf(2, 3),
            direction = 1
        )

        assertEquals(4, plan.ramMicroBatches.size)
        assertEquals(rows[4].second, plan.ramMicroBatches[0])
        assertEquals(rows[5].second, plan.ramMicroBatches[1])
        assertEquals(rows[6].second, plan.ramMicroBatches[2])
        assertEquals(rows[1].second, plan.ramMicroBatches[3])

        val expectedDisk = rows[7].second + rows[8].second + rows[9].second
        assertEquals(expectedDisk, plan.diskItems)

        val visibleUris = (rows[2].second + rows[3].second).map { it.uri }.toSet()
        assertTrue(plan.ramMicroBatches.flatten().none { it.uri in visibleUris })
        assertTrue(plan.diskItems.none { it.uri in visibleUris })
    }

    @Test
    fun homeStyleRamLookAheadIncludesUpTo120ForwardItems() {
        val rows = sampleRows(rowCount = 60, perRow = 3)
        val plan = buildGranularLookAheadPlan(
            rows = rows,
            visibleRowIndices = listOf(0),
            direction = 1,
            ramAheadRows = rows.size,
            ramBehindRows = 0,
            ramMaxItems = DEFAULT_RAM_PREFETCH_ITEMS,
            microBatchSize = DEFAULT_RAM_MICRO_BATCH_SIZE,
            diskAheadRows = 0,
            diskMaxItems = 0
        )

        val prefetched = plan.ramMicroBatches.flatten()
        assertEquals(120, prefetched.size)
        assertEquals((4L..123L).toList(), prefetched.map { it.id })
        assertTrue(prefetched.none { it.uri in rows[0].second.map(MediaItem::uri) })
    }

    @Test
    fun fastFlingRamWindowIsSmallAndPrioritizesLandingRows() {
        val rows = sampleRows(rowCount = 40, perRow = 3)
        val plan = buildGranularLookAheadPlan(
            rows = rows,
            visibleRowIndices = listOf(10, 11, 12),
            direction = 1,
            ramAheadRows = 4,
            ramBehindRows = 0,
            ramMaxItems = FAST_FLING_RAM_PREFETCH_ITEMS,
            microBatchSize = FAST_FLING_MICRO_BATCH_SIZE,
            diskAheadRows = 0,
            diskMaxItems = 0
        )

        val prefetched = plan.ramMicroBatches.flatten()
        assertEquals(FAST_FLING_RAM_PREFETCH_ITEMS, prefetched.size)
        assertEquals(rows[13].second + rows[14].second + rows[15].second + rows[16].second, prefetched)
        assertEquals(4, plan.ramMicroBatches.size)
        assertTrue(plan.diskItems.isEmpty())
        val visibleUris = rows.slice(10..12).flatMap { it.second }.map { it.uri }.toSet()
        assertTrue(prefetched.none { it.uri in visibleUris })
    }

    @Test
    fun granularLookAheadFollowsBackwardScrollDirection() {
        val rows = sampleRows(rowCount = 12, perRow = 3)
        // Visible rows: 8 and 9. Backward (-1) RAM window should be rows 7, 6, 5 then behind row 10.
        // Disk window should be rows 4, 3, 2.
        val plan = buildGranularLookAheadPlan(
            rows = rows,
            visibleRowIndices = listOf(8, 9),
            direction = -1
        )

        assertEquals(4, plan.ramMicroBatches.size)
        assertEquals(rows[7].second, plan.ramMicroBatches[0])
        assertEquals(rows[6].second, plan.ramMicroBatches[1])
        assertEquals(rows[5].second, plan.ramMicroBatches[2])
        assertEquals(rows[10].second, plan.ramMicroBatches[3])

        val expectedDisk = rows[4].second + rows[3].second + rows[2].second
        assertEquals(expectedDisk, plan.diskItems)
    }

    @Test
    fun granularLookAheadHandlesEmptyAndOutOfBoundsInputs() {
        val rows = sampleRows(rowCount = 3, perRow = 3)
        assertTrue(buildGranularLookAheadPlan(emptyList(), listOf(0), 1).ramMicroBatches.isEmpty())
        assertTrue(buildGranularLookAheadPlan(rows, emptyList(), 1).ramMicroBatches.isEmpty())
        assertTrue(buildGranularLookAheadPlan(rows, listOf(-1, 99), 1).ramMicroBatches.isEmpty())
    }

    @Test
    fun fastScrollJumpDetectionSelectsReducedLookAheadWindow() {
        assertFalse(isFastScrollJump(previousAnchor = -1, currentAnchor = 10, isScrolling = true))
        assertFalse(isFastScrollJump(previousAnchor = 5, currentAnchor = 8, isScrolling = true))
        assertTrue(isFastScrollJump(previousAnchor = 5, currentAnchor = 9, isScrolling = true))
        assertTrue(isFastScrollJump(previousAnchor = 10, currentAnchor = 5, isScrolling = true))
        assertFalse(isFastScrollJump(previousAnchor = 5, currentAnchor = 20, isScrolling = false))

        val rows = sampleRows(rowCount = 12, perRow = 3)
        val fastPlan = buildGranularLookAheadPlan(
            rows = rows,
            visibleRowIndices = listOf(2, 3),
            direction = 1,
            ramAheadRows = 1,
            ramBehindRows = 0,
            ramMaxItems = DEFAULT_RAM_MICRO_BATCH_SIZE,
            diskAheadRows = 1,
            diskMaxItems = DEFAULT_RAM_MICRO_BATCH_SIZE
        )
        assertEquals(rows[4].second, fastPlan.ramMicroBatches.flatten())
        assertEquals(rows[5].second, fastPlan.diskItems)
    }

    @Test
    fun preparedThumbnailCacheIdentityChangesWhenGenerationVersionChanges() {
        val original = PreparedThumbnailCache.buildCacheIdentity(
            uri = "content://media/external/images/media/42",
            isVideo = false,
            cacheVersion = "1700000000_102400"
        )
        val edited = PreparedThumbnailCache.buildCacheIdentity(
            uri = "content://media/external/images/media/42",
            isVideo = false,
            cacheVersion = "1700000500_204800"
        )
        assertTrue(original != edited)
    }
}

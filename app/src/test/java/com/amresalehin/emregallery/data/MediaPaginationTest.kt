package com.amresalehin.emregallery.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPaginationTest {

    @Test
    fun cursorProgressMatchesMediaStoreSortOrder() {
        val current = MediaPageCursor(
            displayTimestampMillis = 1_000L,
            mediaId = 50L,
            volumeName = "external_primary"
        )

        assertTrue(isMediaPageCursorAfter(
            MediaPageCursor(999L, 99L, "external_primary"),
            current
        ))
        assertTrue(isMediaPageCursorAfter(
            MediaPageCursor(1_000L, 49L, "external_primary"),
            current
        ))
        assertTrue(isMediaPageCursorAfter(
            MediaPageCursor(1_000L, 50L, "external_sd"),
            current
        ))

        assertFalse(isMediaPageCursorAfter(
            MediaPageCursor(1_001L, 1L, "external_primary"),
            current
        ))
        assertFalse(isMediaPageCursorAfter(
            MediaPageCursor(1_000L, 51L, "external_primary"),
            current
        ))
        assertFalse(isMediaPageCursorAfter(current, current))
    }

    @Test
    fun failedPageKeepsItsCursorAndIsNotReportedAsEndOfLibrary() {
        val cursor = MediaPageCursor(
            displayTimestampMillis = 1_000L,
            mediaId = 50L,
            volumeName = "external_primary"
        )

        val failedPage = MediaPage(
            items = emptyList(),
            nextCursor = cursor,
            hasMore = true,
            successful = false
        )

        assertEquals(cursor, failedPage.nextCursor)
        assertTrue(failedPage.hasMore)
        assertFalse(failedPage.successful)
    }

    @Test
    fun pageMergeDeduplicatesUrisAcrossPageBoundaries() {
        val existing = listOf(mediaItem(1L, "content://media/external_primary/images/media/1"))
        val duplicate = mediaItem(
            1L,
            "content://media/external_primary/images/media/1"
        ).copy(name = "duplicate provider row")
        val next = mediaItem(2L, "content://media/external_primary/images/media/2")

        val merged = mergeMediaItemsByUri(existing, listOf(duplicate, next))

        assertEquals(2, merged.size)
        assertEquals(existing.single(), merged.first())
        assertEquals(next, merged.last())
    }

    private fun mediaItem(id: Long, uri: String) = MediaItem(
        id = id,
        uri = uri,
        name = "media-$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1L,
        dateTakenMillis = 1_000L,
        sizeBytes = 1_024L,
        width = 100,
        height = 100,
        relativePath = "Pictures/",
        isVideo = false
    )

    @Test
    fun keysetSelectionCastsEveryNumericArgumentSoTextBindingsCompareNumerically() {
        // ContentResolver binds selection args as TEXT; the timestamp CASE expression has no
        // column affinity, so uncast args can prevent the keyset cursor from advancing.
        val cursor = MediaPageCursor(1_000L, 50L, "external_primary")
        val selection = buildMediaPageSelection(cursor, includeVolumeTieBreak = true)

        assertEquals(4, "CAST(? AS INTEGER)".toRegex().findAll(selection).count())
        // The two media-type arguments and the volume-name tie-break remain TEXT.
        assertEquals(7, selection.count { it == '?' })
        assertTrue(selection.contains("volume_name > ?"))
    }

    @Test
    fun firstPageSelectionHasNoKeysetPredicate() {
        val selection = buildMediaPageSelection(null, includeVolumeTieBreak = true)
        assertFalse(selection.contains("CAST"))
        assertEquals(2, selection.count { it == '?' })
    }
}

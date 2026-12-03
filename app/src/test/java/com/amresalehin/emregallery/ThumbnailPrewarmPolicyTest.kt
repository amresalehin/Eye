package com.amresalehin.emregallery.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test
    fun allowsPrewarmWhenGalleryIsIdleAndNoVisibleFetchIsRunning() {
        assertTrue(shouldAllowBackgroundThumbnailPreparation(isScrolling = false, activeVisibleRequests = 0))
    }

    @Test
    fun pausesPrewarmDuringScrolling() {
        assertFalse(shouldAllowBackgroundThumbnailPreparation(isScrolling = true, activeVisibleRequests = 0))
    }

    @Test
    fun pausesPrewarmWhileAnyVisibleFetchIsRunning() {
        assertFalse(shouldAllowBackgroundThumbnailPreparation(isScrolling = false, activeVisibleRequests = 1))
    }

    @Test
    fun pausesPrewarmWhenScrollingAndVisibleFetchesOverlap() {
        assertFalse(shouldAllowBackgroundThumbnailPreparation(isScrolling = true, activeVisibleRequests = 3))
    }

    @Test
    fun pausesPrewarmWhenHomeIsNotVisible() {
        assertFalse(
            shouldAllowBackgroundThumbnailPreparation(
                isScrolling = false,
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
}

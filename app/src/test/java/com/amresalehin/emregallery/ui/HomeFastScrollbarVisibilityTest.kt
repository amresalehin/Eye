package com.amresalehin.emregallery.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFastScrollbarVisibilityTest {

    @Test
    fun affordanceRemainsHiddenBeforeRevealDistance() {
        assertFalse(
            hasReachedFastScrollbarRevealDistance(
                firstVisibleItemIndex = 1,
                firstVisibleItemScrollOffset = 139,
                estimatedItemHeightPx = 100f,
                revealDistancePx = 240f
            )
        )
    }

    @Test
    fun affordanceAppearsAtRevealDistance() {
        assertTrue(
            hasReachedFastScrollbarRevealDistance(
                firstVisibleItemIndex = 1,
                firstVisibleItemScrollOffset = 140,
                estimatedItemHeightPx = 100f,
                revealDistancePx = 240f
            )
        )
    }

    @Test
    fun affordanceAppearsAfterMultipleRows() {
        assertTrue(
            hasReachedFastScrollbarRevealDistance(
                firstVisibleItemIndex = 2,
                firstVisibleItemScrollOffset = 0,
                estimatedItemHeightPx = 120f,
                revealDistancePx = 240f
            )
        )
    }

    @Test
    fun negativeScrollValuesDoNotCreateFalseDistance() {
        assertFalse(
            hasReachedFastScrollbarRevealDistance(
                firstVisibleItemIndex = -1,
                firstVisibleItemScrollOffset = -50,
                estimatedItemHeightPx = 120f,
                revealDistancePx = 240f
            )
        )
    }

    @Test
    fun zeroRevealDistanceShowsImmediately() {
        assertTrue(
            hasReachedFastScrollbarRevealDistance(
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                estimatedItemHeightPx = 120f,
                revealDistancePx = 0f
            )
        )
    }

    @Test
    fun fastScrollbarThumbUsesFixed56DpLength() {
        assertEquals(
            56f,
            calculateFixedFastScrollbarThumbHeightPx(
                viewportHeightPx = 1000f,
                density = 1f
            ),
            0.01f
        )
        assertEquals(
            168f,
            calculateFixedFastScrollbarThumbHeightPx(
                viewportHeightPx = 1000f,
                density = 3f
            ),
            0.01f
        )
    }

    @Test
    fun fastScrollbarThumbIsCappedToShortViewport() {
        assertEquals(
            120f,
            calculateFixedFastScrollbarThumbHeightPx(
                viewportHeightPx = 120f,
                density = 3f
            ),
            0.01f
        )
    }

    @Test
    fun fastScrollbarThumbReturnsZeroForInvalidDimensions() {
        assertEquals(
            0f,
            calculateFixedFastScrollbarThumbHeightPx(
                viewportHeightPx = 0f,
                density = 3f
            ),
            0.01f
        )
        assertEquals(
            0f,
            calculateFixedFastScrollbarThumbHeightPx(
                viewportHeightPx = 1000f,
                density = 0f
            ),
            0.01f
        )
    }

    @Test
    fun gridScrollPositionConvertsCellIndexToRowPosition() {
        assertEquals(
            500f,
            gridFastScrollbarPositionPx(
                firstVisibleItemIndex = 6,
                firstVisibleItemScrollOffset = 100,
                gridColumns = 3,
                estimatedRowHeightPx = 200f
            ),
            0.01f
        )
    }

    @Test
    fun gridScrollPositionClampsInvalidValues() {
        assertEquals(
            0f,
            gridFastScrollbarPositionPx(
                firstVisibleItemIndex = -1,
                firstVisibleItemScrollOffset = -30,
                gridColumns = 0,
                estimatedRowHeightPx = 0f
            ),
            0.01f
        )
    }

    @Test
    fun fastScrollbarThumbCenterMatchesGroupMarkerCenterlineAtAnyDensity() {
        val density = 3f
        val markerCenterPx = 32f * density
        val thumbWidthPx = FAST_SCROLLBAR_THUMB_WIDTH_DP * density

        val thumbLeftPx = calculateFastScrollbarThumbLeftPx(
            markerCenterPx = markerCenterPx,
            thumbWidthPx = thumbWidthPx
        )

        assertEquals(29.5f * density, thumbLeftPx, 0.01f)
        assertEquals(
            markerCenterPx,
            thumbLeftPx + thumbWidthPx / 2f,
            0.01f
        )
    }
}

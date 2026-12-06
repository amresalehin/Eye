package com.amresalehin.emregallery.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeFastScrollbarVisibilityTest {

    @Test
    fun fastScrollbarDragMapsThumbMovementToContinuousContentPixels() {
        assertEquals(
            28.125f,
            calculateFastScrollbarDragScrollOffsetPx(
                thumbTopPx = 101.25f,
                dragStartThumbTopPx = 100f,
                maxThumbTravelPx = 400f,
                estimatedScrollRangePx = 9_000f
            ),
            0.001f
        )
        assertEquals(
            -28.125f,
            calculateFastScrollbarDragScrollOffsetPx(
                thumbTopPx = 98.75f,
                dragStartThumbTopPx = 100f,
                maxThumbTravelPx = 400f,
                estimatedScrollRangePx = 9_000f
            ),
            0.001f
        )
    }

    @Test
    fun fastScrollbarDragReturnsZeroForInvalidGeometry() {
        assertEquals(
            0f,
            calculateFastScrollbarDragScrollOffsetPx(
                thumbTopPx = 110f,
                dragStartThumbTopPx = 100f,
                maxThumbTravelPx = 0f,
                estimatedScrollRangePx = 9_000f
            ),
            0.001f
        )
        assertEquals(
            0f,
            calculateFastScrollbarDragScrollOffsetPx(
                thumbTopPx = 110f,
                dragStartThumbTopPx = 100f,
                maxThumbTravelPx = 400f,
                estimatedScrollRangePx = Float.NaN
            ),
            0.001f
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
    fun fastScrollbarThumbIsCenteredOnRailAtAnyDensity() {
        val density = 3f
        val thumbCenterPx = 32f * density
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

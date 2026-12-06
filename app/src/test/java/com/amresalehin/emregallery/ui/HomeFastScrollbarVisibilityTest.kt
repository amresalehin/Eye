package com.amresalehin.emregallery.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun groupMarkersAreThinnedForLongTimelinesAndKeepTheActiveGroup() {
        assertTrue(
            shouldDrawFastScrollMarker(
                index = 0,
                markerCount = 60,
                sectionItemIndex = 0,
                activeItemIndex = null
            )
        )
        assertFalse(
            shouldDrawFastScrollMarker(
                index = 1,
                markerCount = 60,
                sectionItemIndex = 1,
                activeItemIndex = null
            )
        )
        assertTrue(
            shouldDrawFastScrollMarker(
                index = 2,
                markerCount = 60,
                sectionItemIndex = 2,
                activeItemIndex = null
            )
        )
        assertTrue(
            shouldDrawFastScrollMarker(
                index = 1,
                markerCount = 60,
                sectionItemIndex = 1,
                activeItemIndex = 1
            )
        )
        assertFalse(
            shouldDrawFastScrollMarker(
                index = 0,
                markerCount = 10,
                sectionItemIndex = 0,
                activeItemIndex = null,
                maxMarkers = 0
            )
        )
    }

    @Test
    fun fastScrollbarThumbIsCenteredOnRailAtAnyDensity() {
        val density = 3f
        val thumbCenterPx = 32f * density
        val thumbWidthPx = FAST_SCROLLBAR_THUMB_WIDTH_DP * density

        val thumbLeftPx = calculateFastScrollbarThumbLeftPx(
            thumbCenterPx = thumbCenterPx,
            thumbWidthPx = thumbWidthPx
        )

        assertEquals(29.5f * density, thumbLeftPx, 0.01f)
        assertEquals(
            thumbCenterPx,
            thumbLeftPx + thumbWidthPx / 2f,
            0.01f
        )
    }

    @Test
    fun fastScrollbarDragTargetMapsThumbPositionToContinuousListIndexAndOffset() {
        val target = calculateFastScrollbarDragTarget(
            thumbTopPx = 100f,
            maxThumbTravelPx = 400f,
            maxIndex = 100f,
            itemSizePx = 200f,
            maxValidIndex = 105
        )
        assertEquals(FastScrollbarDragTarget(itemIndex = 25, scrollOffsetPx = 0), target)

        val fractionalTarget = calculateFastScrollbarDragTarget(
            thumbTopPx = 102f,
            maxThumbTravelPx = 400f,
            maxIndex = 100f,
            itemSizePx = 200f,
            maxValidIndex = 105
        )
        assertEquals(FastScrollbarDragTarget(itemIndex = 25, scrollOffsetPx = 100), fractionalTarget)
    }

    @Test
    fun fastScrollbarDragTargetMapsGridCellsMonotonicallyAcrossRow() {
        val rowStart = calculateFastScrollbarDragTarget(
            thumbTopPx = 90f,
            maxThumbTravelPx = 1000f,
            maxIndex = 100f,
            itemSizePx = 100f,
            maxValidIndex = 110,
            columns = 3
        )
        val rowMiddle = calculateFastScrollbarDragTarget(
            thumbTopPx = 100f,
            maxThumbTravelPx = 1000f,
            maxIndex = 100f,
            itemSizePx = 100f,
            maxValidIndex = 110,
            columns = 3
        )
        val rowLate = calculateFastScrollbarDragTarget(
            thumbTopPx = 110f,
            maxThumbTravelPx = 1000f,
            maxIndex = 100f,
            itemSizePx = 100f,
            maxValidIndex = 110,
            columns = 3
        )
        assertEquals(FastScrollbarDragTarget(itemIndex = 9, scrollOffsetPx = 0), rowStart)
        assertEquals(FastScrollbarDragTarget(itemIndex = 9, scrollOffsetPx = 100), rowMiddle)
        assertEquals(FastScrollbarDragTarget(itemIndex = 9, scrollOffsetPx = 200), rowLate)
    }

    @Test
    fun fastScrollbarDragTargetReturnsZeroForInvalidGeometry() {
        assertEquals(
            FastScrollbarDragTarget(),
            calculateFastScrollbarDragTarget(
                thumbTopPx = 100f,
                maxThumbTravelPx = 0f,
                maxIndex = 100f,
                itemSizePx = 200f,
                maxValidIndex = 105
            )
        )
        assertEquals(
            FastScrollbarDragTarget(),
            calculateFastScrollbarDragTarget(
                thumbTopPx = Float.NaN,
                maxThumbTravelPx = 400f,
                maxIndex = 100f,
                itemSizePx = 200f,
                maxValidIndex = 105
            )
        )
    }
}

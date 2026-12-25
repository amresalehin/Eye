package com.amresalehin.emregallery.gallery.home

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

    @Test
    fun gridFastScrollbarMetricsAdvancesSmoothlyAcrossFullRowWithoutEarlySaturation() {
        val geometry = FastScrollbarGeometry(
            totalItemsCount = 120,
            visibleItemsCount = 12,
            thumbHeightPx = 168f,
            maxThumbTravelPx = 1080f,
            maxIndex = 108f,
            firstVisibleItemSizePx = 300f,
            canScroll = true
        )
        val atZero = fastScrollbarMetrics(geometry, firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 0, columns = 3)
        val atThird = fastScrollbarMetrics(geometry, firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 100, columns = 3)
        val atTwoThirds = fastScrollbarMetrics(geometry, firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 200, columns = 3)
        val atNextRow = fastScrollbarMetrics(geometry, firstVisibleItemIndex = 3, firstVisibleItemScrollOffset = 0, columns = 3)

        assertEquals(0f, atZero.thumbTopPx, 0.01f)
        assertEquals(10f, atThird.thumbTopPx, 0.01f)
        assertEquals(20f, atTwoThirds.thumbTopPx, 0.01f)
        assertEquals(30f, atNextRow.thumbTopPx, 0.01f)
    }

    @Test
    fun sectionMarkerFractionDoesNotPileUpPastMaxIndex() {
        val nearEnd = fastScrollbarSectionMarkerFraction(sectionItemIndex = 92, totalItemsCount = 100)
        val last = fastScrollbarSectionMarkerFraction(sectionItemIndex = 99, totalItemsCount = 100)
        assertTrue(nearEnd < last)
        assertEquals(1f, last, 0.001f)
    }

    @Test
    fun galleryFlingVelocityThresholdsScaleWithDisplayDensity() {
        // 600 px/s is below xxhdpi boost threshold (900 px/s) but above mdpi boost threshold (300 px/s).
        assertEquals(600f, computeGalleryFlingVelocity(600f, density = 3f), 0.01f)
        assertTrue(computeGalleryFlingVelocity(600f, density = 1f) > 600f)
    }
}

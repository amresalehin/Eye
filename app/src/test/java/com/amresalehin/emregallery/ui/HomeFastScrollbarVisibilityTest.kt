package com.amresalehin.emregallery.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFastScrollbarVisibilityTest {

    @Test
    fun scrollbarRemainsHiddenBeforeRevealDistance() {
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
    fun scrollbarAppearsAtRevealDistance() {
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
    fun scrollbarAppearsAfterMultipleRows() {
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
}

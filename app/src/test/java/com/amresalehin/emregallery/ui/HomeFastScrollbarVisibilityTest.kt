package com.amresalehin.emregallery.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFastScrollbarVisibilityTest {

    @Test
    fun scrollbarRemainsHiddenBeforeRevealDistance() {
        assertFalse(
            hasReachedFastScrollbarRevealDistance(
                startItemIndex = 0,
                startScrollOffset = 0,
                currentItemIndex = 1,
                currentScrollOffset = 139,
                estimatedItemHeightPx = 100f,
                revealDistancePx = 240f
            )
        )
    }

    @Test
    fun scrollbarAppearsAtRevealDistance() {
        assertTrue(
            hasReachedFastScrollbarRevealDistance(
                startItemIndex = 0,
                startScrollOffset = 0,
                currentItemIndex = 1,
                currentScrollOffset = 140,
                estimatedItemHeightPx = 100f,
                revealDistancePx = 240f
            )
        )
    }

    @Test
    fun shortScrollFromMiddleOfLibraryDoesNotRevealScrollbar() {
        assertFalse(
            hasReachedFastScrollbarRevealDistance(
                startItemIndex = 120,
                startScrollOffset = 20,
                currentItemIndex = 121,
                currentScrollOffset = 80,
                estimatedItemHeightPx = 120f,
                revealDistancePx = 240f
            )
        )
    }

    @Test
    fun scrollbarAppearsAfterMultipleRows() {
        assertTrue(
            hasReachedFastScrollbarRevealDistance(
                startItemIndex = 0,
                startScrollOffset = 0,
                currentItemIndex = 2,
                currentScrollOffset = 0,
                estimatedItemHeightPx = 120f,
                revealDistancePx = 240f
            )
        )
    }

    @Test
    fun negativeScrollValuesDoNotCreateFalseDistance() {
        assertFalse(
            hasReachedFastScrollbarRevealDistance(
                startItemIndex = 0,
                startScrollOffset = 0,
                currentItemIndex = -1,
                currentScrollOffset = -50,
                estimatedItemHeightPx = 120f,
                revealDistancePx = 240f
            )
        )
    }

    @Test
    fun zeroRevealDistanceShowsImmediately() {
        assertTrue(
            hasReachedFastScrollbarRevealDistance(
                startItemIndex = 0,
                startScrollOffset = 0,
                currentItemIndex = 0,
                currentScrollOffset = 0,
                estimatedItemHeightPx = 120f,
                revealDistancePx = 0f
            )
        )
    }
}

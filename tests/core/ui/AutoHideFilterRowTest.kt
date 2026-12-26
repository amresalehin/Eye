package com.amresalehin.emregallery.core.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoHideFilterRowTest {

    @Test
    fun scrollingDownToNextItemHidesFilterRow() {
        assertEquals(
            false,
            resolveAutoHideFilterRowVisibility(
                previousIndex = 2,
                previousOffset = 80,
                currentIndex = 3,
                currentOffset = 0
            )
        )
    }

    @Test
    fun scrollingDownWithinSameItemHidesFilterRow() {
        assertEquals(
            false,
            resolveAutoHideFilterRowVisibility(
                previousIndex = 2,
                previousOffset = 80,
                currentIndex = 2,
                currentOffset = 120
            )
        )
    }

    @Test
    fun scrollingUpToPreviousItemShowsFilterRow() {
        assertEquals(
            true,
            resolveAutoHideFilterRowVisibility(
                previousIndex = 3,
                previousOffset = 40,
                currentIndex = 2,
                currentOffset = 100
            )
        )
    }

    @Test
    fun scrollingUpWithinSameItemShowsFilterRow() {
        assertEquals(
            true,
            resolveAutoHideFilterRowVisibility(
                previousIndex = 2,
                previousOffset = 120,
                currentIndex = 2,
                currentOffset = 80
            )
        )
    }

    @Test
    fun returningToTopAlwaysShowsFilterRow() {
        assertEquals(
            true,
            resolveAutoHideFilterRowVisibility(
                previousIndex = 1,
                previousOffset = 30,
                currentIndex = 0,
                currentOffset = 0
            )
        )
    }

    @Test
    fun unchangedScrollPositionKeepsCurrentVisibility() {
        assertEquals(
            null,
            resolveAutoHideFilterRowVisibility(
                previousIndex = 2,
                previousOffset = 80,
                currentIndex = 2,
                currentOffset = 80
            )
        )
    }
}

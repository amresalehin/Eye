package com.amresalehin.emregallery.search

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchScreenNavigationTest {

    @Test
    fun activeViewerTagFilterBackReturnsToOrigin() {
        assertTrue(
            shouldExitSearchToOriginOnBack(
                returnToOriginOnActiveFilter = true,
                hasActiveFilter = true
            )
        )
    }

    @Test
    fun ordinarySearchFilterBackStaysInSearch() {
        assertFalse(
            shouldExitSearchToOriginOnBack(
                returnToOriginOnActiveFilter = false,
                hasActiveFilter = true
            )
        )
    }

    @Test
    fun clearedInitialFilterDoesNotBlockNormalBackNavigation() {
        assertFalse(
            shouldExitSearchToOriginOnBack(
                returnToOriginOnActiveFilter = true,
                hasActiveFilter = false
            )
        )
    }
}

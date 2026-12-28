package com.amresalehin.emre.navigation.state

import com.amresalehin.emre.navigation.EmreNavigationState
import com.amresalehin.emre.navigation.SearchStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerColorSearchNavigationTest {

    @Test
    fun prepareSearchColorFromViewer_closesDetailsSetsSelectedColorAndReturnFlag() {
        val initial = EmreNavigationState(
            showDetails = true,
            searchQuery = "sunset",
            searchStage = SearchStage.RESULTS,
            returnToViewerOnSearchFilterBack = false,
            pendingSearchFilter = null
        )

        val updated = NavShortcutAndSearchTransitions.prepareSearchColorFromViewer(initial, "blue")

        assertFalse(updated.showDetails)
        assertTrue(updated.returnToViewerOnSearchFilterBack)
        assertEquals("", updated.searchQuery)
        assertEquals(SearchStage.DISCOVERY, updated.searchStage)
        assertEquals("blue", updated.pendingSearchFilter?.selectedColor)
    }
}

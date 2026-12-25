package com.amresalehin.emregallery.navigation

import androidx.activity.BackEventCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.amresalehin.emregallery.browser.downloader.DownloaderViewMode
import com.amresalehin.emregallery.core.ui.computePredictiveBackTransform
import com.amresalehin.emregallery.core.ui.resolvePredictivePeekDestination
import com.amresalehin.emregallery.core.ui.shouldEnableRootPredictiveBack
import com.amresalehin.emregallery.core.ui.shouldInterceptLockedFolderBack
import com.amresalehin.emregallery.core.ui.shouldInterceptMediaInboxBack
import com.amresalehin.emregallery.core.ui.shouldInterceptPeopleBack
import com.amresalehin.emregallery.core.ui.shouldInterceptSearchBack
import com.amresalehin.emregallery.people.ui.PeopleTab

class PredictiveNavigationFixesTest {

    @Test
    fun rootPredictiveBack_disabledDuringOnboardingOrMissingPermissions() {
        assertFalse(
            shouldEnableRootPredictiveBack(
                hasCompletedWelcome = false,
                allRequiredPermissions = true,
                canGoBack = true,
                isAlbumBrowserVisible = false,
                showSidePanel = false,
                destination = Destination.SETTINGS
            )
        )
        assertFalse(
            shouldEnableRootPredictiveBack(
                hasCompletedWelcome = true,
                allRequiredPermissions = false,
                canGoBack = true,
                isAlbumBrowserVisible = false,
                showSidePanel = false,
                destination = Destination.SETTINGS
            )
        )
    }

    @Test
    fun rootPredictiveBack_disabledWhenSidePanelBrowserOrViewerActive() {
        assertFalse(
            shouldEnableRootPredictiveBack(
                hasCompletedWelcome = true,
                allRequiredPermissions = true,
                canGoBack = true,
                isAlbumBrowserVisible = false,
                showSidePanel = true,
                destination = Destination.HOME
            )
        )
        assertFalse(
            shouldEnableRootPredictiveBack(
                hasCompletedWelcome = true,
                allRequiredPermissions = true,
                canGoBack = true,
                isAlbumBrowserVisible = true,
                showSidePanel = false,
                destination = Destination.ALBUMS
            )
        )
        assertFalse(
            shouldEnableRootPredictiveBack(
                hasCompletedWelcome = true,
                allRequiredPermissions = true,
                canGoBack = true,
                isAlbumBrowserVisible = false,
                showSidePanel = false,
                destination = Destination.VIEWER
            )
        )
        assertTrue(
            shouldEnableRootPredictiveBack(
                hasCompletedWelcome = true,
                allRequiredPermissions = true,
                canGoBack = true,
                isAlbumBrowserVisible = false,
                showSidePanel = false,
                destination = Destination.ALBUMS
            )
        )
    }

    @Test
    fun resolvePredictivePeekDestination_returnsPreviousOrHomeUnderlay() {
        val settingsState = GalleryNavigationState(
            destination = Destination.SETTINGS,
            backStack = listOf(NavBackStackEntry(destination = Destination.ALBUMS))
        )
        assertNull(resolvePredictivePeekDestination(settingsState, isPredictiveBackActive = false))
        assertEquals(
            Destination.ALBUMS,
            resolvePredictivePeekDestination(settingsState, isPredictiveBackActive = true)
        )

        val collectionOverlayState = GalleryNavigationState(
            destination = Destination.HOME,
            albumFilter = "vacation",
            albumFilterReturnDestination = Destination.ALBUMS
        )
        assertEquals(
            Destination.ALBUMS,
            resolvePredictivePeekDestination(collectionOverlayState, isPredictiveBackActive = true)
        )
    }

    @Test
    fun computePredictiveBackTransform_respectsSwipeEdgeAndClampsProgress() {
        val left = computePredictiveBackTransform(progress = 0.5f, swipeEdge = BackEventCompat.EDGE_LEFT, maxShiftPx = 100f)
        assertEquals(0.94f, left.scale, 1e-4f)
        assertEquals(50f, left.translationX, 1e-4f)
        assertEquals(14f, left.cornerRadiusDp, 1e-4f)

        val right = computePredictiveBackTransform(progress = 1.5f, swipeEdge = BackEventCompat.EDGE_RIGHT, maxShiftPx = 100f)
        assertEquals(0.88f, right.scale, 1e-4f)
        assertEquals(-100f, right.translationX, 1e-4f)
        assertEquals(28f, right.cornerRadiusDp, 1e-4f)
    }

    @Test
    fun searchBackGating_defersToParentPredictiveBackAtRootAndOriginExit() {
        assertFalse(
            shouldInterceptSearchBack(
                returnToOriginOnActiveFilter = false,
                hasActiveFilter = false,
                stage = SearchStage.DISCOVERY,
                query = ""
            )
        )
        assertFalse(
            shouldInterceptSearchBack(
                returnToOriginOnActiveFilter = true,
                hasActiveFilter = true,
                stage = SearchStage.RESULTS,
                query = "beach"
            )
        )
        assertTrue(
            shouldInterceptSearchBack(
                returnToOriginOnActiveFilter = false,
                hasActiveFilter = false,
                stage = SearchStage.RESULTS,
                query = "beach"
            )
        )
        assertTrue(
            shouldInterceptSearchBack(
                returnToOriginOnActiveFilter = false,
                hasActiveFilter = false,
                stage = SearchStage.TYPING,
                query = "b"
            )
        )
    }

    @Test
    fun lockedFolderBackGating_onlyInterceptsUnlockedSubStates() {
        assertFalse(shouldInterceptLockedFolderBack(isUnlocked = false, hasSelection = true, isSearchFocused = true, searchQuery = "a"))
        assertFalse(shouldInterceptLockedFolderBack(isUnlocked = true, hasSelection = false, isSearchFocused = false, searchQuery = ""))
        assertTrue(shouldInterceptLockedFolderBack(isUnlocked = true, hasSelection = true, isSearchFocused = false, searchQuery = ""))
        assertTrue(shouldInterceptLockedFolderBack(isUnlocked = true, hasSelection = false, isSearchFocused = true, searchQuery = ""))
    }

    @Test
    fun mediaInboxBackGating_defersAtRootAndInterceptsSubModesAndSheets() {
        assertFalse(
            shouldInterceptMediaInboxBack(
                isSelectionMode = false,
                isSearchFocused = false,
                searchQuery = "",
                hasSelectedStackDetail = false,
                showFilterSheet = false,
                currentViewMode = DownloaderViewMode.SEARCH_PAGE,
                initialViewMode = DownloaderViewMode.SEARCH_PAGE
            )
        )
        assertFalse(
            shouldInterceptMediaInboxBack(
                isSelectionMode = false,
                isSearchFocused = false,
                searchQuery = "",
                hasSelectedStackDetail = false,
                showFilterSheet = false,
                currentViewMode = DownloaderViewMode.SAVED_LIBRARY,
                initialViewMode = DownloaderViewMode.SAVED_LIBRARY
            )
        )
        assertTrue(
            shouldInterceptMediaInboxBack(
                isSelectionMode = false,
                isSearchFocused = false,
                searchQuery = "",
                hasSelectedStackDetail = false,
                showFilterSheet = true,
                currentViewMode = DownloaderViewMode.SEARCH_PAGE,
                initialViewMode = DownloaderViewMode.SEARCH_PAGE
            )
        )
        assertTrue(
            shouldInterceptMediaInboxBack(
                isSelectionMode = false,
                isSearchFocused = false,
                searchQuery = "",
                hasSelectedStackDetail = false,
                showFilterSheet = false,
                currentViewMode = DownloaderViewMode.ACTIVITY_PAGE,
                initialViewMode = DownloaderViewMode.SEARCH_PAGE
            )
        )
    }

    @Test
    fun peopleBackGating_allowsPredictiveExitFromDirectInitialPersonDetail() {
        assertFalse(
            shouldInterceptPeopleBack(
                isVisible = true,
                isBulkManagingPersonFaces = false,
                selectedPersonId = "p1",
                initialPersonId = "p1",
                isDetailSearchFocused = false,
                hasActiveDetailFilters = false,
                activeTab = PeopleTab.HOME,
                isMainSearchFocused = false,
                searchQuery = "",
                isMainPhotoSearchActive = false
            )
        )
        assertTrue(
            shouldInterceptPeopleBack(
                isVisible = true,
                isBulkManagingPersonFaces = false,
                selectedPersonId = "p1",
                initialPersonId = "p1",
                isDetailSearchFocused = true,
                hasActiveDetailFilters = false,
                activeTab = PeopleTab.HOME,
                isMainSearchFocused = false,
                searchQuery = "",
                isMainPhotoSearchActive = false
            )
        )
        assertTrue(
            shouldInterceptPeopleBack(
                isVisible = true,
                isBulkManagingPersonFaces = false,
                selectedPersonId = "p2",
                initialPersonId = "p1",
                isDetailSearchFocused = false,
                hasActiveDetailFilters = false,
                activeTab = PeopleTab.HOME,
                isMainSearchFocused = false,
                searchQuery = "",
                isMainPhotoSearchActive = false
            )
        )
    }
}

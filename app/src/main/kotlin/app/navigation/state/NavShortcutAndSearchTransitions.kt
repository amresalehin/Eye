package com.amresalehin.emre.navigation.state

import com.amresalehin.emre.batchorganizer.BatchOrganizerRequest
import com.amresalehin.emre.browser.downloader.DownloaderViewMode
import com.amresalehin.emre.datefixer.DateFixerRequest
import com.amresalehin.emre.imagestudio.ImageStudioRequest
import com.amresalehin.emre.navigation.Destination
import com.amresalehin.emre.navigation.EmreNavigationState
import com.amresalehin.emre.navigation.SearchStage
import com.amresalehin.emre.search.SearchFilterState
import com.amresalehin.emre.video.VideoEditorRequest

/**
 * Transitions for Albums filter shortcuts, Search stage/query state, and in-app Browser overlay.
 */
internal object NavShortcutAndSearchTransitions {

    fun openAlbumsFilterShortcut(s: EmreNavigationState, filter: String): EmreNavigationState = when (filter) {
        "Map" -> NavCoreTransitions.applyNavigation(s, Destination.MAP, rememberPrevious = true, newMapFocusItem = null)
        "Folders" -> NavCoreTransitions.applyNavigation(s, Destination.DEVICE_FOLDERS)
        "Hidden Folders" -> NavCoreTransitions.applyNavigation(s, Destination.HIDDEN_FOLDERS)
        "Albums" -> NavCoreTransitions.applyNavigation(s, Destination.ALBUM_CATALOG)
        "Tag Tree" -> NavCoreTransitions.applyNavigation(s, Destination.TAG_TREE)
        "3D Gallery", "Constellation" -> NavCoreTransitions.applyNavigation(s, Destination.GALLERY_3D)
        "Connections", "Knowledge Graph", "Visual" -> NavCoreTransitions.applyNavigation(s, Destination.CONNECTIONS)
        "Bookmarks" -> NavCoreTransitions.applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.BOOKMARKS)
        "Image Studio" -> NavCoreTransitions.applyNavigation(s, Destination.IMAGE_STUDIO, newImageStudioRequest = ImageStudioRequest())
        "Video Editor" -> NavCoreTransitions.applyNavigation(s, Destination.VIDEO_EDITOR, newVideoEditorRequest = VideoEditorRequest())
        "Batch Organizer" -> NavCoreTransitions.applyNavigation(s, Destination.BATCH_ORGANIZER, newBatchOrganizerRequest = BatchOrganizerRequest())
        "Date Fixer" -> NavCoreTransitions.applyNavigation(s, Destination.DATE_FIXER, newDateFixerRequest = DateFixerRequest())
        "Favourites" -> NavCoreTransitions.applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.FAVOURITES)
        "Bin" -> NavCoreTransitions.applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.BIN)
        "Videos" -> NavCoreTransitions.applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.VIDEOS)
        "Recently added" -> NavCoreTransitions.applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.RECENTLY_ADDED)
        "Hidden", "Locked folder" -> NavCoreTransitions.applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.LOCKED_FOLDER)
        "Archive" -> NavCoreTransitions.applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.ARCHIVE)
        "People" -> NavCoreTransitions.applyNavigation(
            s.copy(albumFilter = null, isDeviceFolderCollection = false, activePersonId = null),
            Destination.PEOPLE
        )
        "Saved", "Saved Media Library", "Saved Library" -> NavCoreTransitions.applyNavigation(
            s = s.copy(albumFilter = null, isDeviceFolderCollection = false),
            dest = Destination.MEDIA_INBOX,
            rememberPrevious = true,
            newInboxInitialViewMode = DownloaderViewMode.SAVED_LIBRARY
        )
        "Media Downloader", "Media Inbox", "Inbox" -> NavCoreTransitions.applyNavigation(
            s = s.copy(albumFilter = null, isDeviceFolderCollection = false),
            dest = Destination.MEDIA_INBOX,
            rememberPrevious = true,
            newInboxInitialViewMode = DownloaderViewMode.SEARCH_PAGE
        )
        else -> s
    }

    fun openBrowser(s: EmreNavigationState, url: String?): EmreNavigationState = if (url != null) {
        s.copy(
            albumBrowserInitialUrl = url,
            albumBrowserNavigationRequestId = s.albumBrowserNavigationRequestId + 1,
            hasOpenedAlbumBrowser = true,
            isAlbumBrowserVisible = true,
            showSidePanel = false
        )
    } else {
        s.copy(
            hasOpenedAlbumBrowser = true,
            isAlbumBrowserVisible = true,
            showSidePanel = false
        )
    }

    fun prepareSearchFromPill(s: EmreNavigationState): EmreNavigationState = s.copy(
        returnToViewerOnSearchFilterBack = false,
        searchStage = SearchStage.DISCOVERY,
        searchQuery = "",
        pendingSearchFilter = null
    )

    fun prepareSearchTagFromViewer(s: EmreNavigationState, tag: String): EmreNavigationState = s.copy(
        returnToViewerOnSearchFilterBack = true,
        searchQuery = "",
        searchStage = SearchStage.DISCOVERY,
        pendingSearchFilter = SearchFilterState(selectedTag = tag)
    )

    fun prepareSearchColorFromViewer(s: EmreNavigationState, colorKey: String): EmreNavigationState = s.copy(
        showDetails = false,
        returnToViewerOnSearchFilterBack = true,
        searchQuery = "",
        searchStage = SearchStage.DISCOVERY,
        pendingSearchFilter = SearchFilterState(selectedColor = colorKey)
    )

    fun updateSearchQuery(s: EmreNavigationState, query: String): EmreNavigationState = s.copy(
        searchQuery = query,
        searchStage = if (query.isBlank()) SearchStage.DISCOVERY else SearchStage.TYPING
    )

    fun submitSearch(s: EmreNavigationState, query: String): EmreNavigationState = s.copy(
        searchQuery = query,
        searchStage = SearchStage.RESULTS
    )

    fun resetSearchState(s: EmreNavigationState): EmreNavigationState = s.copy(
        returnToViewerOnSearchFilterBack = false,
        searchQuery = "",
        searchStage = SearchStage.DISCOVERY,
        pendingSearchFilter = null
    )
}

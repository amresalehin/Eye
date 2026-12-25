package com.amresalehin.emregallery.navigation

import androidx.compose.runtime.Immutable
import com.amresalehin.emregallery.browser.downloader.MediaInboxStack
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.search.SearchFilterState
import com.amresalehin.emregallery.core.catalog.StoryGroup
import com.amresalehin.emregallery.studio.video.VideoEditorRequest
import com.amresalehin.emregallery.studio.batchorganizer.BatchOrganizerRequest
import com.amresalehin.emregallery.studio.datefixer.DateFixerRequest
import com.amresalehin.emregallery.studio.imagetoolbox.ImageToolboxRequest
import com.amresalehin.emregallery.browser.downloader.DownloaderViewMode
import com.amresalehin.emregallery.files.explorer.FileViewerRequest
import com.amresalehin.emregallery.intelligence.ask.AiSettingsDestination

data class NavBackStackEntry(
    val destination: Destination,
    val selectedMedia: MediaItem? = null,
    val viewerMediaList: List<MediaItem> = emptyList(),
    val viewerStoryTitle: String? = null,
    val viewerStories: List<StoryGroup> = emptyList(),
    val currentStoryIndex: Int = 0,
    val mapFocusItem: MediaItem? = null,
    val albumFilter: String? = null,
    val albumFilterReturnDestination: Destination = Destination.ALBUMS,
    val inboxInitialViewMode: DownloaderViewMode = DownloaderViewMode.SEARCH_PAGE,
    val inboxInitialStack: MediaInboxStack? = null,
    val isDeviceFolderCollection: Boolean = false,
    val fileViewerRequest: FileViewerRequest? = null,
    val imageToolboxRequest: ImageToolboxRequest? = null,
    val videoEditorRequest: VideoEditorRequest? = null,
    val batchOrganizerRequest: BatchOrganizerRequest? = null,
    val dateFixerRequest: DateFixerRequest? = null
)

@Immutable
data class GalleryNavigationState(
    val destination: Destination = Destination.HOME,
    val previousDestination: Destination = Destination.HOME,
    val albumFilter: String? = null,
    val albumFilterReturnDestination: Destination = Destination.ALBUMS,
    val isDeviceFolderCollection: Boolean = false,
    val selectedMedia: MediaItem? = null,
    val viewerMediaList: List<MediaItem> = emptyList(),
    val viewerStoryTitle: String? = null,
    val viewerStories: List<StoryGroup> = emptyList(),
    val currentStoryIndex: Int = 0,
    val mapFocusItem: MediaItem? = null,
    val backStack: List<NavBackStackEntry> = emptyList(),
    val collectionOpenGeneration: Int = 0,
    val folderOpenGeneration: Int = 0,
    val activePersonId: String? = null,
    val hasOpenedPeopleScreen: Boolean = false,
    val hasOpenedAlbumsScreen: Boolean = false,
    val hasOpenedFilesScreen: Boolean = false,
    val showFilesGlobalNavigation: Boolean = true,
    val fileViewerRequest: FileViewerRequest? = null,
    val imageToolboxRequest: ImageToolboxRequest? = null,
    val videoEditorRequest: VideoEditorRequest? = null,
    val batchOrganizerRequest: BatchOrganizerRequest? = null,
    val dateFixerRequest: DateFixerRequest? = null,
    val filesRefreshNonce: Int = 0,
    val pendingRevealFilePath: String? = null,
    val pendingRevealFileNonce: Int = 0,
    val inboxInitialViewMode: DownloaderViewMode = DownloaderViewMode.SEARCH_PAGE,
    val inboxInitialStack: MediaInboxStack? = null,
    val showInboxGlobalNavigation: Boolean = true,
    val showAskEmreGlobalNavigation: Boolean = true,
    val hasOpenedAlbumBrowser: Boolean = false,
    val isAlbumBrowserVisible: Boolean = false,
    val albumBrowserInitialUrl: String = "",
    val albumBrowserNavigationRequestId: Int = 0,
    val showViewerControls: Boolean = false,
    val showDetails: Boolean = false,
    val searchStage: SearchStage = SearchStage.DISCOVERY,
    val searchQuery: String = "",
    val pendingSearchFilter: SearchFilterState? = null,
    val returnToViewerOnSearchFilterBack: Boolean = false,
    val isLockedFolderUnlocked: Boolean = false,
    val homeSelectedUris: Set<String> = emptySet(),
    val showSidePanel: Boolean = false,
    val showHomeViewOptionsSheet: Boolean = false,
    val albumCatalogListView: Boolean = true,
    val aiSettingsInitialDestination: AiSettingsDestination = AiSettingsDestination.HUB
) {
    val baseDestination: Destination
        get() = if (destination == Destination.VIEWER) previousDestination else destination

    val canGoBack: Boolean
        get() = homeSelectedUris.isNotEmpty() ||
            backStack.isNotEmpty() ||
            destination != Destination.HOME ||
            albumFilter != null ||
            showSidePanel ||
            (destination == Destination.VIEWER && showDetails)
}

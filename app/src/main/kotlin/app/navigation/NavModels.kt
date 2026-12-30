package com.amresalehin.emre.navigation

import androidx.compose.runtime.Immutable
import com.amresalehin.emre.browser.downloader.MediaInboxStack
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.search.SearchFilterState
import com.amresalehin.emre.core.catalog.StoryGroup
import com.amresalehin.emre.video.VideoEditorRequest
import com.amresalehin.emre.batchorganizer.BatchOrganizerRequest
import com.amresalehin.emre.datefixer.DateFixerRequest
import com.amresalehin.emre.imagestudio.ImageStudioRequest
import com.amresalehin.emre.browser.downloader.DownloaderViewMode
import com.amresalehin.emre.files.explorer.FileViewerRequest
import com.amresalehin.emre.ai.settings.AiSettingsDestination
import com.amresalehin.emre.gallery.albums.AiAlbumCreatorRequest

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
    val imageStudioRequest: ImageStudioRequest? = null,
    val videoEditorRequest: VideoEditorRequest? = null,
    val batchOrganizerRequest: BatchOrganizerRequest? = null,
    val dateFixerRequest: DateFixerRequest? = null,
    val aiAlbumCreatorRequest: AiAlbumCreatorRequest? = null
)

@Immutable
data class EmreNavigationState(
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
    val imageStudioRequest: ImageStudioRequest? = null,
    val videoEditorRequest: VideoEditorRequest? = null,
    val batchOrganizerRequest: BatchOrganizerRequest? = null,
    val dateFixerRequest: DateFixerRequest? = null,
    val aiAlbumCreatorRequest: AiAlbumCreatorRequest? = null,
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

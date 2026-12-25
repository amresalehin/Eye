package com.amresalehin.emregallery.navigation

import com.amresalehin.emregallery.browser.downloader.MediaInboxStack
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.search.SearchFilterState
import com.amresalehin.emregallery.core.catalog.StoryGroup
import com.amresalehin.emregallery.files.explorer.FileEntry
import com.amresalehin.emregallery.studio.video.VideoEditorRequest
import com.amresalehin.emregallery.studio.batchorganizer.BatchOrganizerRequest
import com.amresalehin.emregallery.studio.datefixer.DateFixerRequest
import com.amresalehin.emregallery.studio.imagetoolbox.ImageToolboxRequest
import com.amresalehin.emregallery.studio.imagetoolbox.ImageToolboxTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import com.amresalehin.emregallery.browser.downloader.DownloaderViewMode
import com.amresalehin.emregallery.files.explorer.FileViewerMode
import com.amresalehin.emregallery.files.explorer.FileViewerRequest
import com.amresalehin.emregallery.intelligence.ask.AiSettingsDestination

/**
 * Pure Kotlin state machine managing app navigation, back stack, viewer context,
 * collection/folder scoping, search stage, and browser visibility.
 */
class GalleryNavigationController {
    private val _state = MutableStateFlow(GalleryNavigationState())
    val state: StateFlow<GalleryNavigationState> = _state.asStateFlow()

    val current: GalleryNavigationState get() = _state.value

    private fun applyNavigation(
        s: GalleryNavigationState,
        dest: Destination,
        rememberPrevious: Boolean = true,
        newSelectedMedia: MediaItem? = s.selectedMedia,
        newMapFocusItem: MediaItem? = s.mapFocusItem,
        newViewerMediaList: List<MediaItem> = s.viewerMediaList,
        newViewerStoryTitle: String? = if (dest == Destination.VIEWER) s.viewerStoryTitle else null,
        newViewerStories: List<StoryGroup> = if (dest == Destination.VIEWER) s.viewerStories else emptyList(),
        newCurrentStoryIndex: Int = if (dest == Destination.VIEWER) s.currentStoryIndex else 0,
        newInboxInitialViewMode: DownloaderViewMode = DownloaderViewMode.SEARCH_PAGE,
        newInboxInitialStack: MediaInboxStack? = null,
        newFileViewerRequest: FileViewerRequest? = if (dest == Destination.FILE_VIEWER) s.fileViewerRequest else null,
        newImageToolboxRequest: ImageToolboxRequest? = if (dest == Destination.IMAGE_TOOLBOX) s.imageToolboxRequest else null,
        newVideoEditorRequest: VideoEditorRequest? = if (dest == Destination.VIDEO_EDITOR) s.videoEditorRequest else null,
        newBatchOrganizerRequest: BatchOrganizerRequest? = if (dest == Destination.BATCH_ORGANIZER) s.batchOrganizerRequest else null,
        newDateFixerRequest: DateFixerRequest? = if (dest == Destination.DATE_FIXER) s.dateFixerRequest else null
    ): GalleryNavigationState {
        val updatedBackStack = if (rememberPrevious && s.destination != dest) {
            s.backStack + NavBackStackEntry(
                destination = s.destination,
                selectedMedia = s.selectedMedia,
                viewerMediaList = s.viewerMediaList,
                viewerStoryTitle = s.viewerStoryTitle,
                viewerStories = s.viewerStories,
                currentStoryIndex = s.currentStoryIndex,
                mapFocusItem = s.mapFocusItem,
                albumFilter = s.albumFilter,
                albumFilterReturnDestination = s.albumFilterReturnDestination,
                inboxInitialViewMode = s.inboxInitialViewMode,
                inboxInitialStack = s.inboxInitialStack,
                isDeviceFolderCollection = s.isDeviceFolderCollection,
                fileViewerRequest = s.fileViewerRequest,
                imageToolboxRequest = s.imageToolboxRequest,
                videoEditorRequest = s.videoEditorRequest,
                batchOrganizerRequest = s.batchOrganizerRequest,
                dateFixerRequest = s.dateFixerRequest
            )
        } else {
            s.backStack
        }
        val updatedPrevious = if (rememberPrevious && s.destination != dest) {
            s.destination
        } else {
            s.previousDestination
        }
        return s.copy(
            hasOpenedPeopleScreen = s.hasOpenedPeopleScreen || dest == Destination.PEOPLE,
            hasOpenedAlbumsScreen = s.hasOpenedAlbumsScreen || dest == Destination.ALBUMS,
            hasOpenedFilesScreen = s.hasOpenedFilesScreen || dest == Destination.FILES,
            showFilesGlobalNavigation = if (dest == Destination.FILES) true else s.showFilesGlobalNavigation,
            showInboxGlobalNavigation = if (dest == Destination.MEDIA_INBOX) true else s.showInboxGlobalNavigation,
            isLockedFolderUnlocked = if (dest != Destination.LOCKED_FOLDER && dest != Destination.VIEWER) false else s.isLockedFolderUnlocked,
            homeSelectedUris = emptySet(),
            backStack = updatedBackStack,
            previousDestination = updatedPrevious,
            destination = dest,
            selectedMedia = newSelectedMedia,
            mapFocusItem = newMapFocusItem,
            viewerMediaList = newViewerMediaList,
            viewerStoryTitle = newViewerStoryTitle,
            viewerStories = newViewerStories,
            currentStoryIndex = newCurrentStoryIndex,
            inboxInitialViewMode = newInboxInitialViewMode,
            inboxInitialStack = newInboxInitialStack,
            fileViewerRequest = newFileViewerRequest,
            imageToolboxRequest = newImageToolboxRequest,
            videoEditorRequest = newVideoEditorRequest,
            batchOrganizerRequest = newBatchOrganizerRequest,
            dateFixerRequest = newDateFixerRequest
        )
    }

    fun navigateTo(
        dest: Destination,
        rememberPrevious: Boolean = true,
        newSelectedMedia: MediaItem? = _state.value.selectedMedia,
        newMapFocusItem: MediaItem? = _state.value.mapFocusItem,
        newViewerMediaList: List<MediaItem> = _state.value.viewerMediaList,
        newViewerStoryTitle: String? = if (dest == Destination.VIEWER) _state.value.viewerStoryTitle else null,
        newViewerStories: List<StoryGroup> = if (dest == Destination.VIEWER) _state.value.viewerStories else emptyList(),
        newCurrentStoryIndex: Int = if (dest == Destination.VIEWER) _state.value.currentStoryIndex else 0,
        newInboxInitialViewMode: DownloaderViewMode = DownloaderViewMode.SEARCH_PAGE,
        newInboxInitialStack: MediaInboxStack? = null
    ) {
        _state.update { s ->
            applyNavigation(
                s = s,
                dest = dest,
                rememberPrevious = rememberPrevious,
                newSelectedMedia = newSelectedMedia,
                newMapFocusItem = newMapFocusItem,
                newViewerMediaList = newViewerMediaList,
                newViewerStoryTitle = newViewerStoryTitle,
                newViewerStories = newViewerStories,
                newCurrentStoryIndex = newCurrentStoryIndex,
                newInboxInitialViewMode = newInboxInitialViewMode,
                newInboxInitialStack = newInboxInitialStack
            )
        }
    }

    fun openCollection(filter: String, returnDestination: Destination) {
        _state.update { s ->
            applyNavigation(s = s, dest = Destination.HOME).copy(
                collectionOpenGeneration = s.collectionOpenGeneration + 1,
                albumFilterReturnDestination = returnDestination,
                albumFilter = filter,
                isDeviceFolderCollection = false
            )
        }
    }

    fun openDeviceFolder(normalizedPath: String, returnDestination: Destination) {
        _state.update { s ->
            applyNavigation(s = s, dest = Destination.HOME).copy(
                folderOpenGeneration = s.folderOpenGeneration + 1,
                albumFilterReturnDestination = returnDestination,
                albumFilter = normalizedPath,
                isDeviceFolderCollection = true
            )
        }
    }

    fun openMediaInViewer(item: MediaItem, list: List<MediaItem>) {
        val safeList = if (list.any { it.uri == item.uri }) list else listOf(item)
        _state.update { s ->
            applyNavigation(
                s = s.copy(showViewerControls = false, showDetails = false),
                dest = Destination.VIEWER,
                rememberPrevious = true,
                newSelectedMedia = item,
                newViewerMediaList = safeList,
                newViewerStoryTitle = null,
                newViewerStories = emptyList(),
                newCurrentStoryIndex = 0
            )
        }
    }

    fun openFileInViewer(entry: FileEntry, mode: FileViewerMode) {
        _state.update { s ->
            applyNavigation(
                s = s,
                dest = Destination.FILE_VIEWER,
                rememberPrevious = true,
                newFileViewerRequest = FileViewerRequest(entry = entry, mode = mode)
            )
        }
    }

    fun openImageToolbox(
        items: List<MediaItem> = emptyList(),
        initialTool: ImageToolboxTool? = null,
        returnToViewerOnSave: Boolean = false
    ) {
        _state.update { s ->
            applyNavigation(
                s = s,
                dest = Destination.IMAGE_TOOLBOX,
                rememberPrevious = true,
                newImageToolboxRequest = ImageToolboxRequest(
                    items = items,
                    initialTool = initialTool,
                    returnToViewerOnSave = returnToViewerOnSave
                )
            )
        }
    }

    fun openVideoEditor(
        items: List<MediaItem> = emptyList(),
        returnToViewerOnSave: Boolean = false
    ) {
        _state.update { s ->
            applyNavigation(
                s = s,
                dest = Destination.VIDEO_EDITOR,
                rememberPrevious = true,
                newVideoEditorRequest = VideoEditorRequest(
                    items = items,
                    returnToViewerOnSave = returnToViewerOnSave
                )
            )
        }
    }

    fun openBatchOrganizer(request: BatchOrganizerRequest = BatchOrganizerRequest()) {
        _state.update { s ->
            applyNavigation(
                s = s,
                dest = Destination.BATCH_ORGANIZER,
                rememberPrevious = true,
                newBatchOrganizerRequest = request
            )
        }
    }

    fun openDateFixer(request: DateFixerRequest = DateFixerRequest()) {
        _state.update { s ->
            applyNavigation(
                s = s,
                dest = Destination.DATE_FIXER,
                rememberPrevious = true,
                newDateFixerRequest = request
            )
        }
    }

    fun notifyFilesChanged() {
        _state.update { it.copy(filesRefreshNonce = it.filesRefreshNonce + 1) }
    }

    fun revealFileInExplorer(filePath: String) {
        if (filePath.isBlank()) {
            navigateTo(Destination.FILES)
            return
        }
        _state.update {
            it.copy(
                pendingRevealFilePath = filePath,
                pendingRevealFileNonce = it.pendingRevealFileNonce + 1
            )
        }
        navigateTo(Destination.FILES)
    }

    fun consumePendingRevealFile() {
        _state.update { it.copy(pendingRevealFilePath = null) }
    }

    fun performBackNavigation(onInvalidateDeviceFolderScan: () -> Unit = {}) {
        val s = _state.value
        if (s.homeSelectedUris.isNotEmpty()) {
            _state.update { it.copy(homeSelectedUris = emptySet()) }
            return
        }
        val lockedClearedState = if (s.destination == Destination.LOCKED_FOLDER) {
            s.copy(isLockedFolderUnlocked = false, showHomeViewOptionsSheet = false)
        } else {
            s
        }
        when {
            lockedClearedState.showSidePanel -> {
                _state.value = lockedClearedState.copy(showSidePanel = false)
            }
            lockedClearedState.destination == Destination.VIEWER && lockedClearedState.showDetails -> {
                _state.value = lockedClearedState.copy(showDetails = false)
            }
            lockedClearedState.backStack.isNotEmpty() -> {
                val entry = lockedClearedState.backStack.last()
                val remaining = lockedClearedState.backStack.dropLast(1)
                if (lockedClearedState.isDeviceFolderCollection && !entry.isDeviceFolderCollection) {
                    onInvalidateDeviceFolderScan()
                }
                _state.value = lockedClearedState.copy(
                    backStack = remaining,
                    destination = entry.destination,
                    selectedMedia = entry.selectedMedia,
                    viewerMediaList = entry.viewerMediaList,
                    viewerStoryTitle = entry.viewerStoryTitle,
                    viewerStories = entry.viewerStories,
                    currentStoryIndex = entry.currentStoryIndex,
                    mapFocusItem = entry.mapFocusItem,
                    albumFilter = entry.albumFilter,
                    albumFilterReturnDestination = entry.albumFilterReturnDestination,
                    inboxInitialViewMode = entry.inboxInitialViewMode,
                    inboxInitialStack = entry.inboxInitialStack,
                    isDeviceFolderCollection = entry.isDeviceFolderCollection,
                    fileViewerRequest = entry.fileViewerRequest,
                    imageToolboxRequest = entry.imageToolboxRequest,
                    videoEditorRequest = entry.videoEditorRequest,
                    batchOrganizerRequest = entry.batchOrganizerRequest,
                    dateFixerRequest = entry.dateFixerRequest,
                    previousDestination = remaining.lastOrNull()?.destination ?: Destination.HOME
                )
            }
            lockedClearedState.albumFilter != null -> {
                onInvalidateDeviceFolderScan()
                _state.value = lockedClearedState.copy(
                    albumFilter = null,
                    isDeviceFolderCollection = false,
                    destination = lockedClearedState.albumFilterReturnDestination,
                    viewerStoryTitle = null
                )
            }
            lockedClearedState.destination == Destination.HIDDEN_FOLDERS -> {
                _state.value = lockedClearedState.copy(
                    destination = Destination.DEVICE_FOLDERS,
                    showHomeViewOptionsSheet = false
                )
            }
            lockedClearedState.destination in ALBUM_SUB_DESTINATIONS -> {
                _state.value = lockedClearedState.copy(
                    destination = Destination.ALBUMS,
                    mapFocusItem = null,
                    viewerStoryTitle = null
                )
            }
            lockedClearedState.destination in SETTINGS_SUB_DESTINATIONS -> {
                _state.value = lockedClearedState.copy(
                    destination = Destination.SETTINGS,
                    viewerStoryTitle = null
                )
            }
            lockedClearedState.destination == Destination.FILE_VIEWER -> {
                _state.value = lockedClearedState.copy(
                    destination = Destination.FILES,
                    fileViewerRequest = null
                )
            }
            lockedClearedState.destination == Destination.MEDIA_INBOX ||
                lockedClearedState.destination == Destination.FILES ||
                lockedClearedState.destination == Destination.ASK_EMRE -> {
                _state.value = lockedClearedState.copy(
                    destination = Destination.HOME,
                    mapFocusItem = null,
                    selectedMedia = null,
                    viewerStoryTitle = null
                )
            }
            lockedClearedState.destination == Destination.VIEWER -> {
                val targetDest = lockedClearedState.previousDestination.takeIf { it != Destination.VIEWER } ?: Destination.HOME
                _state.value = lockedClearedState.copy(
                    destination = targetDest,
                    selectedMedia = null,
                    viewerMediaList = emptyList(),
                    viewerStoryTitle = null
                )
            }
            else -> {
                _state.value = lockedClearedState.copy(
                    destination = Destination.HOME,
                    mapFocusItem = null,
                    selectedMedia = null,
                    viewerStoryTitle = null
                )
            }
        }
    }

    fun selectBottomNavDestination(dest: Destination) {
        _state.update { s ->
            val reset = s.copy(
                backStack = emptyList(),
                albumFilter = null,
                isDeviceFolderCollection = false,
                homeSelectedUris = emptySet(),
                inboxInitialViewMode = if (dest == Destination.MEDIA_INBOX) DownloaderViewMode.SEARCH_PAGE else s.inboxInitialViewMode,
                inboxInitialStack = if (dest == Destination.MEDIA_INBOX) null else s.inboxInitialStack
            )
            applyNavigation(
                s = reset,
                dest = dest,
                rememberPrevious = false,
                newSelectedMedia = null,
                newMapFocusItem = null,
                newInboxInitialViewMode = reset.inboxInitialViewMode,
                newInboxInitialStack = reset.inboxInitialStack
            )
        }
    }

    fun navigateFromDrawer(dest: Destination) {
        _state.update { s ->
            val closed = s.copy(isAlbumBrowserVisible = false, showSidePanel = false)
            if (dest in TOP_LEVEL_DESTINATIONS) {
                applyNavigation(
                    s = closed.copy(backStack = emptyList(), albumFilter = null, isDeviceFolderCollection = false),
                    dest = dest,
                    rememberPrevious = false,
                    newSelectedMedia = null,
                    newMapFocusItem = null
                )
            } else {
                val focusItem = if (dest == Destination.MAP) null else closed.mapFocusItem
                applyNavigation(
                    s = closed.copy(albumFilter = null, isDeviceFolderCollection = false),
                    dest = dest,
                    rememberPrevious = true,
                    newMapFocusItem = focusItem
                )
            }
        }
    }

    fun openAlbumsFilterShortcut(filter: String) {
        _state.update { s ->
            when (filter) {
                "Map" -> applyNavigation(s, Destination.MAP, rememberPrevious = true, newMapFocusItem = null)
                "Folders" -> applyNavigation(s, Destination.DEVICE_FOLDERS)
                "Hidden Folders" -> applyNavigation(s, Destination.HIDDEN_FOLDERS)
                "Albums" -> applyNavigation(s, Destination.ALBUM_CATALOG)
                "Tag Tree" -> applyNavigation(s, Destination.TAG_TREE)
                "Constellation" -> applyNavigation(s, Destination.CONSTELLATION)
                "Visual" -> applyNavigation(s, Destination.VISUAL_GRAPH)
                "Bookmarks" -> applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.BOOKMARKS)
                "Image Toolbox" -> applyNavigation(s, Destination.IMAGE_TOOLBOX, newImageToolboxRequest = ImageToolboxRequest())
                "Video Editor" -> applyNavigation(s, Destination.VIDEO_EDITOR, newVideoEditorRequest = VideoEditorRequest())
                "Batch Organizer" -> applyNavigation(s, Destination.BATCH_ORGANIZER, newBatchOrganizerRequest = BatchOrganizerRequest())
                "Date Fixer" -> applyNavigation(s, Destination.DATE_FIXER, newDateFixerRequest = DateFixerRequest())
                "Favourites" -> applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.FAVOURITES)
                "Bin" -> applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.BIN)
                "Videos" -> applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.VIDEOS)
                "Recently added" -> applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.RECENTLY_ADDED)
                "Hidden", "Locked folder" -> applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.LOCKED_FOLDER)
                "Archive" -> applyNavigation(s.copy(albumFilter = null, isDeviceFolderCollection = false), Destination.ARCHIVE)
                "People" -> applyNavigation(
                    s.copy(albumFilter = null, isDeviceFolderCollection = false, activePersonId = null),
                    Destination.PEOPLE
                )
                "Saved", "Saved Media Library", "Saved Library" -> applyNavigation(
                    s = s.copy(albumFilter = null, isDeviceFolderCollection = false),
                    dest = Destination.MEDIA_INBOX,
                    rememberPrevious = true,
                    newInboxInitialViewMode = DownloaderViewMode.SAVED_LIBRARY
                )
                "Media Downloader", "Media Inbox", "Inbox" -> applyNavigation(
                    s = s.copy(albumFilter = null, isDeviceFolderCollection = false),
                    dest = Destination.MEDIA_INBOX,
                    rememberPrevious = true,
                    newInboxInitialViewMode = DownloaderViewMode.SEARCH_PAGE
                )
                else -> s
            }
        }
    }

    fun clearAlbumFilter() {
        _state.update { it.copy(albumFilter = null, isDeviceFolderCollection = false) }
    }

    fun openBrowser(url: String? = null) {
        _state.update { s ->
            if (url != null) {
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
        }
    }

    fun closeBrowser() {
        _state.update { it.copy(isAlbumBrowserVisible = false) }
    }

    fun openSearchFromPill() {
        _state.update {
            it.copy(
                returnToViewerOnSearchFilterBack = false,
                searchStage = SearchStage.DISCOVERY,
                searchQuery = "",
                pendingSearchFilter = null
            )
        }
        navigateTo(Destination.SEARCH)
    }

    fun openSearchTagFromViewer(tag: String) {
        _state.update {
            it.copy(
                returnToViewerOnSearchFilterBack = true,
                searchQuery = "",
                searchStage = SearchStage.DISCOVERY,
                pendingSearchFilter = SearchFilterState(selectedTag = tag)
            )
        }
        navigateTo(Destination.SEARCH, rememberPrevious = true, newSelectedMedia = null)
    }

    fun openAiSettings(initialDestination: AiSettingsDestination = AiSettingsDestination.HUB) {
        _state.update { it.copy(aiSettingsInitialDestination = initialDestination) }
        navigateTo(Destination.AI_SETTINGS)
    }

    fun openAiSettingsFromViewer(
        initialDestination: AiSettingsDestination = AiSettingsDestination.MEDIA_ANALYSIS
    ) {
        _state.update {
            it.copy(
                showDetails = false,
                aiSettingsInitialDestination = initialDestination
            )
        }
        navigateTo(Destination.AI_SETTINGS, rememberPrevious = true, newSelectedMedia = null)
    }

    fun openMapFromViewer(item: MediaItem) {
        _state.update { it.copy(showDetails = false) }
        navigateTo(Destination.MAP, rememberPrevious = true, newMapFocusItem = item)
    }

    fun openPerson(personId: String?) {
        _state.update { it.copy(showDetails = false, activePersonId = personId) }
        navigateTo(Destination.PEOPLE)
    }

    fun setActivePersonId(personId: String?) {
        _state.update { it.copy(activePersonId = personId) }
    }

    fun updateSearchQuery(query: String) {
        _state.update {
            it.copy(
                searchQuery = query,
                searchStage = if (query.isBlank()) SearchStage.DISCOVERY else SearchStage.TYPING
            )
        }
    }

    fun submitSearch(query: String) {
        _state.update {
            it.copy(
                searchQuery = query,
                searchStage = SearchStage.RESULTS
            )
        }
    }

    fun resetSearchState() {
        _state.update {
            it.copy(
                returnToViewerOnSearchFilterBack = false,
                searchQuery = "",
                searchStage = SearchStage.DISCOVERY,
                pendingSearchFilter = null
            )
        }
    }

    fun consumeInitialSearchFilter() {
        _state.update { it.copy(pendingSearchFilter = null) }
    }

    fun toggleViewerControls() {
        _state.update { it.copy(showViewerControls = !it.showViewerControls) }
    }

    fun toggleViewerDetails() {
        _state.update { it.copy(showDetails = !it.showDetails, showViewerControls = true) }
    }

    fun updateSelectedViewerNeighbor(item: MediaItem) {
        _state.update { it.copy(selectedMedia = item, showDetails = false) }
    }

    fun openRelatedViewerMedia(item: MediaItem, mediaList: List<MediaItem>) {
        _state.update { s ->
            val updatedBackStack = if (s.destination == Destination.VIEWER && s.selectedMedia?.uri != item.uri) {
                s.backStack + NavBackStackEntry(
                    destination = s.destination,
                    selectedMedia = s.selectedMedia,
                    viewerMediaList = s.viewerMediaList,
                    viewerStoryTitle = s.viewerStoryTitle,
                    viewerStories = s.viewerStories,
                    currentStoryIndex = s.currentStoryIndex,
                    mapFocusItem = s.mapFocusItem,
                    albumFilter = s.albumFilter,
                    albumFilterReturnDestination = s.albumFilterReturnDestination,
                    inboxInitialViewMode = s.inboxInitialViewMode,
                    inboxInitialStack = s.inboxInitialStack,
                    isDeviceFolderCollection = s.isDeviceFolderCollection,
                    fileViewerRequest = s.fileViewerRequest,
                    imageToolboxRequest = s.imageToolboxRequest,
                    videoEditorRequest = s.videoEditorRequest,
                    batchOrganizerRequest = s.batchOrganizerRequest,
                    dateFixerRequest = s.dateFixerRequest
                )
            } else {
                s.backStack
            }
            s.copy(
                backStack = updatedBackStack,
                destination = Destination.VIEWER,
                selectedMedia = item,
                viewerMediaList = mediaList.ifEmpty { listOf(item) },
                viewerStoryTitle = null,
                viewerStories = emptyList(),
                currentStoryIndex = 0,
                showDetails = false
            )
        }
    }

    fun setSidePanelVisible(visible: Boolean) {
        _state.update { it.copy(showSidePanel = visible) }
    }

    fun setHomeViewOptionsVisible(visible: Boolean) {
        _state.update { it.copy(showHomeViewOptionsSheet = visible) }
    }

    fun setAlbumCatalogListView(enabled: Boolean) {
        _state.update { it.copy(albumCatalogListView = enabled) }
    }

    fun setLockedFolderUnlocked(unlocked: Boolean) {
        _state.update {
            it.copy(
                isLockedFolderUnlocked = unlocked,
                showHomeViewOptionsSheet = if (!unlocked) false else it.showHomeViewOptionsSheet
            )
        }
    }

    fun setHomeSelectedUris(uris: Set<String>) {
        _state.update { it.copy(homeSelectedUris = uris) }
    }

    fun setInboxGlobalNavigation(visible: Boolean) {
        _state.update { it.copy(showInboxGlobalNavigation = visible) }
    }

    fun setFilesGlobalNavigation(visible: Boolean) {
        _state.update { it.copy(showFilesGlobalNavigation = visible) }
    }

    fun setAskEmreGlobalNavigation(visible: Boolean) {
        _state.update { it.copy(showAskEmreGlobalNavigation = visible) }
    }

    private companion object {
        val TOP_LEVEL_DESTINATIONS = setOf(
            Destination.HOME,
            Destination.ALBUMS,
            Destination.FILES,
            Destination.SETTINGS
        )

        val ALBUM_SUB_DESTINATIONS = setOf(
            Destination.DEVICE_FOLDERS,
            Destination.HIDDEN_FOLDERS,
            Destination.ALBUM_CATALOG,
            Destination.TAG_TREE,
            Destination.FAVOURITES,
            Destination.BIN,
            Destination.VIDEOS,
            Destination.RECENTLY_ADDED,
            Destination.LOCKED_FOLDER,
            Destination.ARCHIVE,
            Destination.PEOPLE,
            Destination.MAP,
            Destination.CONSTELLATION,
            Destination.VISUAL_GRAPH,
            Destination.IMAGE_TOOLBOX,
            Destination.VIDEO_EDITOR,
            Destination.BATCH_ORGANIZER,
            Destination.DATE_FIXER
        )

        val SETTINGS_SUB_DESTINATIONS = setOf(
            Destination.LIBRARY_OVERVIEW,
            Destination.INDEXING_STATUS,
            Destination.OCR_SETTINGS,
            Destination.AI_SETTINGS,
            Destination.BACKUP_RESTORE,
            Destination.STORAGE_DATA,
            Destination.METADATA_SETTINGS,
            Destination.SEARCH_SETTINGS,
            Destination.SPEECH_TO_TEXT,
            Destination.ABOUT
        )
    }
}

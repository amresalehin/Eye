package com.amresalehin.emre.navigation

import com.amresalehin.emre.ai.settings.AiSettingsDestination
import com.amresalehin.emre.batchorganizer.BatchOrganizerRequest
import com.amresalehin.emre.browser.downloader.DownloaderViewMode
import com.amresalehin.emre.browser.downloader.MediaInboxStack
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.catalog.StoryGroup
import com.amresalehin.emre.datefixer.DateFixerRequest
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.gallery.albums.AiAlbumCreatorRequest
import com.amresalehin.emre.files.explorer.FileEntry
import com.amresalehin.emre.files.explorer.FileViewerMode
import com.amresalehin.emre.imagestudio.ImageStudioTool
import com.amresalehin.emre.navigation.state.NavCoreTransitions
import com.amresalehin.emre.navigation.state.NavShortcutAndSearchTransitions
import com.amresalehin.emre.navigation.state.NavViewerAndMediaTransitions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Pure Kotlin state machine coordinator managing app navigation, back stack, viewer context,
 * collection/folder scoping, search stage, and browser visibility.
 *
 * Delegates pure state transitions to focused reducers under
 * [com.amresalehin.emre.navigation.state].
 */
class EmreNavigationController {
    private val _state = MutableStateFlow(EmreNavigationState())
    val state: StateFlow<EmreNavigationState> = _state.asStateFlow()

    val current: EmreNavigationState get() = _state.value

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
            NavCoreTransitions.applyNavigation(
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
        _state.update { NavViewerAndMediaTransitions.openCollection(it, filter, returnDestination) }
    }

    fun openDeviceFolder(normalizedPath: String, returnDestination: Destination) {
        _state.update { NavViewerAndMediaTransitions.openDeviceFolder(it, normalizedPath, returnDestination) }
    }

    fun openMediaInViewer(item: MediaItem, list: List<MediaItem>) {
        _state.update { NavViewerAndMediaTransitions.openMediaInViewer(it, item, list) }
    }

    fun openFileInViewer(entry: FileEntry, mode: FileViewerMode) {
        _state.update { NavViewerAndMediaTransitions.openFileInViewer(it, entry, mode) }
    }

    fun openImageStudio(
        items: List<MediaItem> = emptyList(),
        initialTool: ImageStudioTool? = null,
        returnToViewerOnSave: Boolean = false
    ) {
        _state.update {
            NavViewerAndMediaTransitions.openImageStudio(it, items, initialTool, returnToViewerOnSave)
        }
    }

    fun openVideoEditor(
        items: List<MediaItem> = emptyList(),
        returnToViewerOnSave: Boolean = false
    ) {
        _state.update { NavViewerAndMediaTransitions.openVideoEditor(it, items, returnToViewerOnSave) }
    }

    fun openBatchOrganizer(request: BatchOrganizerRequest = BatchOrganizerRequest()) {
        _state.update { NavViewerAndMediaTransitions.openBatchOrganizer(it, request) }
    }

    fun openDateFixer(request: DateFixerRequest = DateFixerRequest()) {
        _state.update { NavViewerAndMediaTransitions.openDateFixer(it, request) }
    }

    fun openAiAlbumCreator(presetParent: String = "") {
        _state.update {
            NavViewerAndMediaTransitions.openAiAlbumCreator(
                it,
                AiAlbumCreatorRequest(presetParent = presetParent, targetAlbum = null)
            )
        }
    }

    fun openAiAlbumSync(album: CustomAlbum) {
        _state.update {
            NavViewerAndMediaTransitions.openAiAlbumCreator(
                it,
                AiAlbumCreatorRequest(presetParent = album.parentPath, targetAlbum = album)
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
        _state.value = NavCoreTransitions.performBackNavigation(_state.value, onInvalidateDeviceFolderScan)
    }

    fun selectBottomNavDestination(dest: Destination) {
        _state.update { NavCoreTransitions.selectBottomNavDestination(it, dest) }
    }

    fun navigateFromDrawer(dest: Destination) {
        _state.update { NavCoreTransitions.navigateFromDrawer(it, dest) }
    }

    fun openAlbumsFilterShortcut(filter: String) {
        _state.update { NavShortcutAndSearchTransitions.openAlbumsFilterShortcut(it, filter) }
    }

    fun clearAlbumFilter() {
        _state.update { it.copy(albumFilter = null, isDeviceFolderCollection = false) }
    }

    fun openBrowser(url: String? = null) {
        _state.update { NavShortcutAndSearchTransitions.openBrowser(it, url) }
    }

    fun closeBrowser() {
        _state.update { it.copy(isAlbumBrowserVisible = false) }
    }

    fun openSearchFromPill() {
        _state.update { NavShortcutAndSearchTransitions.prepareSearchFromPill(it) }
        navigateTo(Destination.SEARCH)
    }

    fun openSearchTagFromViewer(tag: String) {
        _state.update { NavShortcutAndSearchTransitions.prepareSearchTagFromViewer(it, tag) }
        navigateTo(Destination.SEARCH, rememberPrevious = true, newSelectedMedia = null)
    }

    fun openSearchColorFromViewer(colorKey: String) {
        val normalized = com.amresalehin.emre.core.catalog.MediaColorPaletteStore.normalizeColorKey(colorKey)
            ?: colorKey.trim().lowercase(java.util.Locale.ROOT).takeIf { it.isNotBlank() }
            ?: return
        _state.update { NavShortcutAndSearchTransitions.prepareSearchColorFromViewer(it, normalized) }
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
        _state.update { NavShortcutAndSearchTransitions.updateSearchQuery(it, query) }
    }

    fun submitSearch(query: String) {
        _state.update { NavShortcutAndSearchTransitions.submitSearch(it, query) }
    }

    fun resetSearchState() {
        _state.update { NavShortcutAndSearchTransitions.resetSearchState(it) }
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
        _state.update { NavViewerAndMediaTransitions.openRelatedViewerMedia(it, item, mediaList) }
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
}

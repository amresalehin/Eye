package com.amresalehin.emre.navigation.state

import com.amresalehin.emre.batchorganizer.BatchOrganizerRequest
import com.amresalehin.emre.browser.downloader.DownloaderViewMode
import com.amresalehin.emre.browser.downloader.MediaInboxStack
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.catalog.StoryGroup
import com.amresalehin.emre.datefixer.DateFixerRequest
import com.amresalehin.emre.files.explorer.FileViewerRequest
import com.amresalehin.emre.imagestudio.ImageStudioRequest
import com.amresalehin.emre.navigation.Destination
import com.amresalehin.emre.navigation.EmreNavigationState
import com.amresalehin.emre.navigation.NavBackStackEntry
import com.amresalehin.emre.video.VideoEditorRequest
import com.amresalehin.emre.gallery.albums.AiAlbumCreatorRequest

/**
 * Core navigation transitions: destination switching, back-stack snapshots/pops,
 * bottom-bar resets, and drawer navigation.
 */
internal object NavCoreTransitions {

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
        Destination.AI_ALBUM_CREATOR,
        Destination.TAG_TREE,
        Destination.FAVOURITES,
        Destination.BIN,
        Destination.VIDEOS,
        Destination.RECENTLY_ADDED,
        Destination.LOCKED_FOLDER,
        Destination.ARCHIVE,
        Destination.PEOPLE,
        Destination.MAP,
        Destination.GALLERY_3D,
        Destination.CONNECTIONS,
        Destination.IMAGE_STUDIO,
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

    fun snapshotBackStackEntry(s: EmreNavigationState): NavBackStackEntry = NavBackStackEntry(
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
        imageStudioRequest = s.imageStudioRequest,
        videoEditorRequest = s.videoEditorRequest,
        batchOrganizerRequest = s.batchOrganizerRequest,
        dateFixerRequest = s.dateFixerRequest,
        aiAlbumCreatorRequest = s.aiAlbumCreatorRequest
    )

    fun applyNavigation(
        s: EmreNavigationState,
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
        newImageStudioRequest: ImageStudioRequest? = if (dest == Destination.IMAGE_STUDIO) s.imageStudioRequest else null,
        newVideoEditorRequest: VideoEditorRequest? = if (dest == Destination.VIDEO_EDITOR) s.videoEditorRequest else null,
        newBatchOrganizerRequest: BatchOrganizerRequest? = if (dest == Destination.BATCH_ORGANIZER) s.batchOrganizerRequest else null,
        newDateFixerRequest: DateFixerRequest? = if (dest == Destination.DATE_FIXER) s.dateFixerRequest else null,
        newAiAlbumCreatorRequest: AiAlbumCreatorRequest? = if (dest == Destination.AI_ALBUM_CREATOR) s.aiAlbumCreatorRequest else null
    ): EmreNavigationState {
        val updatedBackStack = if (rememberPrevious && s.destination != dest) {
            s.backStack + snapshotBackStackEntry(s)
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
            imageStudioRequest = newImageStudioRequest,
            videoEditorRequest = newVideoEditorRequest,
            batchOrganizerRequest = newBatchOrganizerRequest,
            dateFixerRequest = newDateFixerRequest,
            aiAlbumCreatorRequest = newAiAlbumCreatorRequest
        )
    }

    fun performBackNavigation(
        s: EmreNavigationState,
        onInvalidateDeviceFolderScan: () -> Unit = {}
    ): EmreNavigationState {
        if (s.homeSelectedUris.isNotEmpty()) {
            return s.copy(homeSelectedUris = emptySet())
        }
        val lockedClearedState = if (s.destination == Destination.LOCKED_FOLDER) {
            s.copy(isLockedFolderUnlocked = false, showHomeViewOptionsSheet = false)
        } else {
            s
        }
        return when {
            lockedClearedState.showSidePanel -> {
                lockedClearedState.copy(showSidePanel = false)
            }
            lockedClearedState.destination == Destination.VIEWER && lockedClearedState.showDetails -> {
                lockedClearedState.copy(showDetails = false)
            }
            lockedClearedState.backStack.isNotEmpty() -> {
                val entry = lockedClearedState.backStack.last()
                val remaining = lockedClearedState.backStack.dropLast(1)
                if (lockedClearedState.isDeviceFolderCollection && !entry.isDeviceFolderCollection) {
                    onInvalidateDeviceFolderScan()
                }
                lockedClearedState.copy(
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
                    imageStudioRequest = entry.imageStudioRequest,
                    videoEditorRequest = entry.videoEditorRequest,
                    batchOrganizerRequest = entry.batchOrganizerRequest,
                    dateFixerRequest = entry.dateFixerRequest,
                    aiAlbumCreatorRequest = entry.aiAlbumCreatorRequest,
                    previousDestination = remaining.lastOrNull()?.destination ?: Destination.HOME
                )
            }
            lockedClearedState.albumFilter != null -> {
                onInvalidateDeviceFolderScan()
                lockedClearedState.copy(
                    albumFilter = null,
                    isDeviceFolderCollection = false,
                    destination = lockedClearedState.albumFilterReturnDestination,
                    viewerStoryTitle = null
                )
            }
            lockedClearedState.destination == Destination.HIDDEN_FOLDERS -> {
                lockedClearedState.copy(
                    destination = Destination.DEVICE_FOLDERS,
                    showHomeViewOptionsSheet = false
                )
            }
            lockedClearedState.destination in ALBUM_SUB_DESTINATIONS -> {
                lockedClearedState.copy(
                    destination = Destination.ALBUMS,
                    mapFocusItem = null,
                    viewerStoryTitle = null
                )
            }
            lockedClearedState.destination in SETTINGS_SUB_DESTINATIONS -> {
                lockedClearedState.copy(
                    destination = Destination.SETTINGS,
                    viewerStoryTitle = null
                )
            }
            lockedClearedState.destination == Destination.FILE_VIEWER -> {
                lockedClearedState.copy(
                    destination = Destination.FILES,
                    fileViewerRequest = null
                )
            }
            lockedClearedState.destination == Destination.MEDIA_INBOX ||
                lockedClearedState.destination == Destination.FILES ||
                lockedClearedState.destination == Destination.ASK_EMRE -> {
                lockedClearedState.copy(
                    destination = Destination.HOME,
                    mapFocusItem = null,
                    selectedMedia = null,
                    viewerStoryTitle = null
                )
            }
            lockedClearedState.destination == Destination.VIEWER -> {
                val targetDest = lockedClearedState.previousDestination.takeIf { it != Destination.VIEWER } ?: Destination.HOME
                lockedClearedState.copy(
                    destination = targetDest,
                    selectedMedia = null,
                    viewerMediaList = emptyList(),
                    viewerStoryTitle = null
                )
            }
            else -> {
                lockedClearedState.copy(
                    destination = Destination.HOME,
                    mapFocusItem = null,
                    selectedMedia = null,
                    viewerStoryTitle = null
                )
            }
        }
    }

    fun selectBottomNavDestination(s: EmreNavigationState, dest: Destination): EmreNavigationState {
        val reset = s.copy(
            backStack = emptyList(),
            albumFilter = null,
            isDeviceFolderCollection = false,
            homeSelectedUris = emptySet(),
            inboxInitialViewMode = if (dest == Destination.MEDIA_INBOX) DownloaderViewMode.SEARCH_PAGE else s.inboxInitialViewMode,
            inboxInitialStack = if (dest == Destination.MEDIA_INBOX) null else s.inboxInitialStack
        )
        return applyNavigation(
            s = reset,
            dest = dest,
            rememberPrevious = false,
            newSelectedMedia = null,
            newMapFocusItem = null,
            newInboxInitialViewMode = reset.inboxInitialViewMode,
            newInboxInitialStack = reset.inboxInitialStack
        )
    }

    fun navigateFromDrawer(s: EmreNavigationState, dest: Destination): EmreNavigationState {
        val closed = s.copy(isAlbumBrowserVisible = false, showSidePanel = false)
        return if (dest in TOP_LEVEL_DESTINATIONS) {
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

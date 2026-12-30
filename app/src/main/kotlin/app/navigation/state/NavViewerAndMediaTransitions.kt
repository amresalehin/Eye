package com.amresalehin.emre.navigation.state

import com.amresalehin.emre.batchorganizer.BatchOrganizerRequest
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.datefixer.DateFixerRequest
import com.amresalehin.emre.gallery.albums.AiAlbumCreatorRequest
import com.amresalehin.emre.files.explorer.FileEntry
import com.amresalehin.emre.files.explorer.FileViewerMode
import com.amresalehin.emre.files.explorer.FileViewerRequest
import com.amresalehin.emre.imagestudio.ImageStudioRequest
import com.amresalehin.emre.imagestudio.ImageStudioTool
import com.amresalehin.emre.navigation.Destination
import com.amresalehin.emre.navigation.EmreNavigationState
import com.amresalehin.emre.video.VideoEditorRequest

/**
 * Transitions for media/file viewers, collections, device folders, and creative/utility tools.
 */
internal object NavViewerAndMediaTransitions {

    fun openCollection(
        s: EmreNavigationState,
        filter: String,
        returnDestination: Destination
    ): EmreNavigationState = NavCoreTransitions.applyNavigation(s = s, dest = Destination.HOME).copy(
        collectionOpenGeneration = s.collectionOpenGeneration + 1,
        albumFilterReturnDestination = returnDestination,
        albumFilter = filter,
        isDeviceFolderCollection = false
    )

    fun openDeviceFolder(
        s: EmreNavigationState,
        normalizedPath: String,
        returnDestination: Destination
    ): EmreNavigationState = NavCoreTransitions.applyNavigation(s = s, dest = Destination.HOME).copy(
        folderOpenGeneration = s.folderOpenGeneration + 1,
        albumFilterReturnDestination = returnDestination,
        albumFilter = normalizedPath,
        isDeviceFolderCollection = true
    )

    fun openMediaInViewer(
        s: EmreNavigationState,
        item: MediaItem,
        list: List<MediaItem>
    ): EmreNavigationState {
        val safeList = if (list.any { it.uri == item.uri }) list else listOf(item)
        return NavCoreTransitions.applyNavigation(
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

    fun openFileInViewer(
        s: EmreNavigationState,
        entry: FileEntry,
        mode: FileViewerMode
    ): EmreNavigationState = NavCoreTransitions.applyNavigation(
        s = s,
        dest = Destination.FILE_VIEWER,
        rememberPrevious = true,
        newFileViewerRequest = FileViewerRequest(entry = entry, mode = mode)
    )

    fun openImageStudio(
        s: EmreNavigationState,
        items: List<MediaItem>,
        initialTool: ImageStudioTool?,
        returnToViewerOnSave: Boolean
    ): EmreNavigationState = NavCoreTransitions.applyNavigation(
        s = s,
        dest = Destination.IMAGE_STUDIO,
        rememberPrevious = true,
        newImageStudioRequest = ImageStudioRequest(
            items = items,
            initialTool = initialTool,
            returnToViewerOnSave = returnToViewerOnSave
        )
    )

    fun openVideoEditor(
        s: EmreNavigationState,
        items: List<MediaItem>,
        returnToViewerOnSave: Boolean
    ): EmreNavigationState = NavCoreTransitions.applyNavigation(
        s = s,
        dest = Destination.VIDEO_EDITOR,
        rememberPrevious = true,
        newVideoEditorRequest = VideoEditorRequest(
            items = items,
            returnToViewerOnSave = returnToViewerOnSave
        )
    )

    fun openBatchOrganizer(
        s: EmreNavigationState,
        request: BatchOrganizerRequest
    ): EmreNavigationState = NavCoreTransitions.applyNavigation(
        s = s,
        dest = Destination.BATCH_ORGANIZER,
        rememberPrevious = true,
        newBatchOrganizerRequest = request
    )

    fun openDateFixer(
        s: EmreNavigationState,
        request: DateFixerRequest
    ): EmreNavigationState = NavCoreTransitions.applyNavigation(
        s = s,
        dest = Destination.DATE_FIXER,
        rememberPrevious = true,
        newDateFixerRequest = request
    )

    fun openAiAlbumCreator(
        s: EmreNavigationState,
        request: AiAlbumCreatorRequest
    ): EmreNavigationState = NavCoreTransitions.applyNavigation(
        s = s,
        dest = Destination.AI_ALBUM_CREATOR,
        rememberPrevious = true,
        newAiAlbumCreatorRequest = request
    )

    fun openRelatedViewerMedia(
        s: EmreNavigationState,
        item: MediaItem,
        mediaList: List<MediaItem>
    ): EmreNavigationState {
        val updatedBackStack = if (s.destination == Destination.VIEWER && s.selectedMedia?.uri != item.uri) {
            s.backStack + NavCoreTransitions.snapshotBackStackEntry(s)
        } else {
            s.backStack
        }
        return s.copy(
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

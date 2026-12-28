package com.amresalehin.emre.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.people.engine.FaceEngineRegistry
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.imagestudio.ImageStudioTool
import com.amresalehin.emre.core.ui.MediaActionsController
import com.amresalehin.emre.gallery.home.EmreViewModel
import com.amresalehin.emre.gallery.viewer.ViewerScreen

/**
 * Hosts the full-screen media viewer overlay with saveable state per media URI.
 * Collects its own preference slices only when the viewer is active.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun EmreViewerHost(
    navState: EmreNavigationState,
    lockedVaultItems: List<MediaItem>,
    viewerTransitionProgress: Animatable<Float, AnimationVector1D>,
    viewerSaveableStateHolder: SaveableStateHolder,
    viewModel: EmreViewModel,
    actions: MediaActionsController,
    modalState: EmreModalState,
    onBack: () -> Unit
) {
    val activeViewerMedia = navState.selectedMedia
    if (navState.destination != Destination.VIEWER || activeViewerMedia == null) return

    val context = LocalContext.current
    val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
    val ocr by viewModel.prefsSlices.ocr.collectAsStateWithLifecycle()
    val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
    val isItemBinned = activeViewerMedia.isTrashed || activeViewerMedia.uri in collections.inBin
    val viewerMediaUriSet = remember(navState.viewerMediaList) {
        navState.viewerMediaList.mapTo(HashSet(navState.viewerMediaList.size)) { it.uri }
    }
    val itemsForViewer = remember(navState.viewerMediaList, viewerMediaUriSet, activeViewerMedia.uri) {
        if (activeViewerMedia.uri in viewerMediaUriSet) {
            navState.viewerMediaList
        } else {
            listOf(activeViewerMedia)
        }
    }

    // Keep ViewerScreen mounted continuously across neighbor swipes. Keying SaveableStateProvider
    // by activeViewerMedia.uri tears down HorizontalPager on every swipe and saves the *next*
    // page index under the *previous* item's key, causing swiping back to previous media to snap
    // forward to the stale saved page.
    ViewerScreen(
            item = activeViewerMedia,
            items = itemsForViewer,
            storyTitle = navState.viewerStoryTitle,
            storyGroups = navState.viewerStories,
            initialStoryIndex = navState.currentStoryIndex,
            defaultOcrLanguages = ocr.languages,
            defaultOcrModel = ocr.model,
            defaultMlKitLanguages = ocr.mlKitLanguages,
            defaultPpOcrScriptPacks = ocr.ppOcrScriptPacks,
            defaultOcrEngine = ocr.engine,
            favourite = activeViewerMedia.uri in collections.favourites,
            isHidden = activeViewerMedia.uri in collections.hidden,
            isBin = isItemBinned,
            isArchived = activeViewerMedia.uri in collections.archive,
            showControls = navState.showViewerControls,
            showDetails = navState.showDetails,
            customAlbums = collections.customAlbums,
            customTags = collections.customTagsMap[activeViewerMedia.uri] ?: emptySet(),
            customPeople = collections.customPeopleMap[activeViewerMedia.uri] ?: emptySet(),
            onAddTag = { tag -> viewModel.addTagForMedia(activeViewerMedia.uri, tag) },
            onAddTags = { tags -> viewModel.addTagsForMedia(activeViewerMedia.uri, tags) },
            onOpenTag = { tag -> viewModel.openTagCollection(tag, null, Destination.VIEWER) },
            onSearchColor = { colorKey -> viewModel.navigation.openSearchColorFromViewer(colorKey) },
            onOpenAlbum = { albumId -> viewModel.openCollection(albumId, Destination.VIEWER) },
            onAddToNamedAlbum = { albumNames -> actions.addToNamedAlbums(albumNames, activeViewerMedia.uri) },
            onOpenAiSettings = { viewModel.navigation.openAiSettingsFromViewer() },
            onAddPerson = { person -> viewModel.addPersonForMedia(activeViewerMedia.uri, person) },
            onToggleControls = { viewModel.navigation.toggleViewerControls() },
            onToggleDetails = { viewModel.navigation.toggleViewerDetails() },
            onBack = onBack,
            onFavourite = { viewModel.toggleFavourite(activeViewerMedia.uri) },
            onToggleHide = {
                val isAlreadyLocked = activeViewerMedia.relativePath == "Locked" ||
                    lockedVaultItems.any { it.uri == activeViewerMedia.uri }
                actions.toggleViewerLock(
                    item = activeViewerMedia,
                    isAlreadyLocked = isAlreadyLocked,
                    lockedFolderPinHash = generalPrefs.lockedFolderPinHash,
                    onRequirePinSetup = { modalState.showLockedFolderSetupPrompt = true },
                    onNavigateBack = onBack
                )
            },
            onToggleBin = {
                if (isItemBinned) {
                    actions.restoreFromDeviceTrash(listOf(activeViewerMedia))
                } else {
                    actions.moveToDeviceTrash(listOf(activeViewerMedia))
                }
                onBack()
            },
            onDeletePermanently = if (isItemBinned) {
                {
                    actions.permanentlyDelete(listOf(activeViewerMedia))
                    onBack()
                }
            } else null,
            onToggleArchive = {
                val willArchive = activeViewerMedia.uri !in collections.archive
                actions.toggleViewerArchive(activeViewerMedia, willArchive)
                onBack()
            },
            onAddTo = { modalState.openAddToAlbum(activeViewerMedia) },
            onEdit = if (!isItemBinned) {
                {
                    if (activeViewerMedia.isVideo) {
                        viewModel.navigation.openVideoEditor(
                            items = listOf(activeViewerMedia),
                            returnToViewerOnSave = true
                        )
                    } else {
                        viewModel.navigation.openImageStudio(
                            items = listOf(activeViewerMedia),
                            initialTool = ImageStudioTool.SINGLE_EDIT,
                            returnToViewerOnSave = true
                        )
                    }
                }
            } else null,
            onOpenNeighbor = { neighbor -> viewModel.navigation.updateSelectedViewerNeighbor(neighbor) },
            onOpenRelatedMedia = { targetUri ->
                val normalizedTarget = targetUri.trim()
                val libraryMedia = viewModel.mediaState.value.media
                val matchedItem = itemsForViewer.firstOrNull { it.uri == normalizedTarget }
                    ?: libraryMedia.firstOrNull { it.uri == normalizedTarget }
                    ?: lockedVaultItems.firstOrNull { it.uri == normalizedTarget }
                if (matchedItem != null) {
                    val targetList = when {
                        itemsForViewer.any { it.uri == matchedItem.uri } -> itemsForViewer
                        libraryMedia.any { it.uri == matchedItem.uri } -> libraryMedia
                        lockedVaultItems.any { it.uri == matchedItem.uri } -> lockedVaultItems
                        else -> listOf(matchedItem)
                    }
                    viewModel.navigation.openRelatedViewerMedia(matchedItem, targetList)
                } else {
                    actions.showMessage("Media item is no longer available")
                }
            },
            onOpenMap = { viewModel.navigation.openMapFromViewer(activeViewerMedia) },
            onOpenPerson = { personId, engineId ->
                if (engineId.isNotBlank()) {
                    FaceRecognitionSettings.setActiveEngine(context, engineId)
                }
                viewModel.navigation.openPerson(personId)
            },
            onKeepOnlyStackPhoto = { others ->
                if (others.isNotEmpty()) {
                    actions.moveToDeviceTrash(others)
                }
            },
            onConvertCompress = if (!isItemBinned && !activeViewerMedia.isVideo) {
                {
                    viewModel.navigation.openImageStudio(
                        items = listOf(activeViewerMedia),
                        initialTool = ImageStudioTool.RESIZE_COMPRESS,
                        returnToViewerOnSave = true
                    )
                }
            } else null,
            onRevealInFiles = { filePath ->
                onBack()
                viewModel.navigation.revealFileInExplorer(filePath)
            },
            onRefreshMedia = {
                viewModel.refreshMedia(userInitiated = true)
                viewModel.navigation.notifyFilesChanged()
            },
            onShowMessage = { msg -> actions.showMessage(msg) },
            transitionProgress = viewerTransitionProgress
    )
}

package com.amresalehin.emre.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.preferences.PreferencesRepository
import kotlinx.coroutines.launch
import com.amresalehin.emre.core.preferences.EmrePreferencesStateHolder
import com.amresalehin.emre.gallery.albums.AddPhotosToAlbumDialog
import com.amresalehin.emre.gallery.albums.AiAlbumCreatorSheet
import com.amresalehin.emre.gallery.albums.AddToAlbumBottomSheet
import com.amresalehin.emre.gallery.albums.CreateAlbumDialog
import com.amresalehin.emre.gallery.albums.formatItemCount
import com.amresalehin.emre.gallery.home.HomeViewOptionsBottomSheet

@Stable
class EmreModalState {
    var showLockedFolderSetupPrompt by mutableStateOf(false)
    var showCreateAlbumDialog by mutableStateOf(false)
    var createAlbumPresetParent by mutableStateOf("")
    var showAddToAlbumSheet by mutableStateOf(false)
    var mediaItemsForAddToAlbum by mutableStateOf<List<MediaItem>>(emptyList())
    var showAddPhotosPickerForAlbum by mutableStateOf<CustomAlbum?>(null)
    var showAiAlbumCreatorSheet by mutableStateOf(false)
    var aiAlbumCreatorPresetParent by mutableStateOf("")
    var aiAlbumSyncTargetAlbum by mutableStateOf<CustomAlbum?>(null)

    fun openCreateAlbum(parentPreset: String = "", pendingMediaItems: List<MediaItem> = emptyList()) {
        createAlbumPresetParent = parentPreset
        mediaItemsForAddToAlbum = pendingMediaItems
        showCreateAlbumDialog = true
    }

    fun openAiAlbumCreator(parentPreset: String = "") {
        aiAlbumSyncTargetAlbum = null
        aiAlbumCreatorPresetParent = parentPreset
        showAiAlbumCreatorSheet = true
    }

    fun openAiAlbumSync(album: CustomAlbum) {
        aiAlbumSyncTargetAlbum = album
        aiAlbumCreatorPresetParent = album.parentPath
        showAiAlbumCreatorSheet = true
    }

    fun openAddToAlbum(item: MediaItem) {
        openAddToAlbum(listOf(item))
    }

    fun openAddToAlbum(items: List<MediaItem>) {
        if (items.isEmpty()) return
        mediaItemsForAddToAlbum = items
        showAddToAlbumSheet = true
    }

    fun dismissAddToAlbum() {
        showAddToAlbumSheet = false
        mediaItemsForAddToAlbum = emptyList()
    }
}

@Composable
fun rememberEmreModalState(): EmreModalState = remember { EmreModalState() }

/**
 * Renders app-wide modal dialogs and bottom sheets (Locked Folder PIN setup prompt,
 * Create Album, Add to Album, Add Photos to Album, and Home/Collection View Options).
 * Collects preference slices only inside active modal branches.
 */
@Composable
fun EmreModalsHost(
    modalState: EmreModalState,
    navState: EmreNavigationState,
    prefsSlices: EmrePreferencesStateHolder,
    allMedia: List<MediaItem>,
    prefs: PreferencesRepository,
    snackbarHostState: SnackbarHostState,
    onSetupLockedPin: () -> Unit,
    onDismissViewOptions: () -> Unit,
    onSortOrderChange: (Destination, String) -> Unit,
    onGroupByChange: (Destination, String) -> Unit,
    onFolderSortOrderChange: (Destination, String) -> Unit,
    onGridColumnsChange: (Destination, Int) -> Unit,
    onGridStyleChange: (Destination, String) -> Unit,
    onListViewSelected: (Destination, Boolean) -> Unit
) {
    val scope = rememberCoroutineScope()

    if (modalState.showLockedFolderSetupPrompt) {
        AlertDialog(
            onDismissRequest = { modalState.showLockedFolderSetupPrompt = false },
            icon = { Icon(Icons.Outlined.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = {
                Text(
                    "Locked folder not configured",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    "Create a 4-digit PIN first so you can safely access and protect your locked photos.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        modalState.showLockedFolderSetupPrompt = false
                        onSetupLockedPin()
                    }
                ) {
                    Text("Set up PIN")
                }
            },
            dismissButton = {
                TextButton(onClick = { modalState.showLockedFolderSetupPrompt = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (modalState.showCreateAlbumDialog) {
        val customAlbums by prefsSlices.customAlbums.collectAsStateWithLifecycle()
        CreateAlbumDialog(
            presetParent = modalState.createAlbumPresetParent,
            existingAlbums = customAlbums,
            onDismiss = {
                modalState.showCreateAlbumDialog = false
                modalState.mediaItemsForAddToAlbum = emptyList()
            },
            onConfirm = { name, parentPath ->
                val pendingItems = modalState.mediaItemsForAddToAlbum
                modalState.mediaItemsForAddToAlbum = emptyList()
                modalState.showCreateAlbumDialog = false
                scope.launch {
                    val newAlbum = prefs.createCustomAlbum(name, parentPath)
                    if (newAlbum.id.isNotBlank() && pendingItems.isNotEmpty()) {
                        prefs.addMediaBatchToCustomAlbum(newAlbum.id, pendingItems.map { it.uri })
                        val message = if (pendingItems.size == 1) {
                            "Created ${newAlbum.name} and added 1 item"
                        } else {
                            "Created ${newAlbum.name} and added ${pendingItems.size} items"
                        }
                        snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
                    }
                }
            }
        )
    }

    if (modalState.showAiAlbumCreatorSheet) {
        val collections by prefsSlices.collections.collectAsStateWithLifecycle()
        val eligibleMedia = remember(allMedia, collections.hidden, collections.inBin, collections.archive) {
            allMedia.filter {
                it.uri !in collections.hidden &&
                    !it.isTrashed &&
                    it.uri !in collections.inBin &&
                    it.uri !in collections.archive
            }
        }
        val liveSyncTarget = modalState.aiAlbumSyncTargetAlbum?.let { target ->
            collections.customAlbums.firstOrNull { it.id == target.id } ?: target
        }
        AiAlbumCreatorSheet(
            presetParent = modalState.aiAlbumCreatorPresetParent,
            targetAlbum = liveSyncTarget,
            allMedia = eligibleMedia,
            existingAlbums = collections.customAlbums,
            customTagsMap = collections.customTagsMap,
            customPeopleMap = collections.customPeopleMap,
            favourites = collections.favourites,
            onDismiss = {
                modalState.showAiAlbumCreatorSheet = false
                modalState.aiAlbumSyncTargetAlbum = null
            },
            onCreateAlbum = { name, parentPath, selectedUris, aiDescription, autoSync, rejectedUris, strictnessKey ->
                modalState.showAiAlbumCreatorSheet = false
                modalState.aiAlbumSyncTargetAlbum = null
                scope.launch {
                    val newAlbum = prefs.createCustomAlbum(
                        name = name,
                        parentPath = parentPath,
                        aiDescription = aiDescription,
                        autoSync = autoSync,
                        excludedUris = rejectedUris,
                        matchStrictness = strictnessKey
                    )
                    if (newAlbum.id.isNotBlank() && selectedUris.isNotEmpty()) {
                        prefs.addMediaBatchToCustomAlbum(newAlbum.id, selectedUris)
                        snackbarHostState.showSnackbar(
                            "Created ${newAlbum.name} with ${formatItemCount(selectedUris.size)}",
                            duration = SnackbarDuration.Short
                        )
                    }
                }
            },
            onUpdateSmartAlbum = { albumId, aiDescription, autoSync, newUrisToAdd, rejectedUris, strictnessKey ->
                modalState.showAiAlbumCreatorSheet = false
                modalState.aiAlbumSyncTargetAlbum = null
                scope.launch {
                    prefs.updateCustomAlbumSmartRule(
                        albumId = albumId,
                        aiDescription = aiDescription,
                        autoSync = autoSync,
                        excludedUris = rejectedUris,
                        matchStrictness = strictnessKey
                    )
                    if (newUrisToAdd.isNotEmpty()) {
                        prefs.addMediaBatchToCustomAlbum(albumId, newUrisToAdd)
                        snackbarHostState.showSnackbar(
                            "Added ${formatItemCount(newUrisToAdd.size)} to ${liveSyncTarget?.name.orEmpty().ifBlank { "album" }}",
                            duration = SnackbarDuration.Short
                        )
                    } else {
                        snackbarHostState.showSnackbar(
                            "Updated smart album rule",
                            duration = SnackbarDuration.Short
                        )
                    }
                }
            }
        )
    }

    val activeMediaForAlbum = modalState.mediaItemsForAddToAlbum
    if (modalState.showAddToAlbumSheet && activeMediaForAlbum.isNotEmpty()) {
        val customAlbums by prefsSlices.customAlbums.collectAsStateWithLifecycle()
        AddToAlbumBottomSheet(
            items = activeMediaForAlbum,
            customAlbums = customAlbums,
            onDismiss = { modalState.dismissAddToAlbum() },
            onToggleAlbum = { album ->
                scope.launch {
                    val targetItems = modalState.mediaItemsForAddToAlbum.ifEmpty { activeMediaForAlbum }
                    val targetUris = targetItems.map { it.uri }
                    val allAlreadyInAlbum = targetUris.all { it in album.mediaUris }
                    if (allAlreadyInAlbum) {
                        prefs.removeMediaBatchFromCustomAlbum(album.id, targetUris)
                        val msg = if (targetUris.size == 1) {
                            "Removed from ${album.name}"
                        } else {
                            "Removed ${targetUris.size} items from ${album.name}"
                        }
                        snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
                    } else {
                        prefs.addMediaBatchToCustomAlbum(album.id, targetUris)
                        val msg = if (targetUris.size == 1) {
                            "Added to ${album.name}"
                        } else {
                            "Added ${targetUris.size} items to ${album.name}"
                        }
                        snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
                    }
                }
            },
            onCreateNewAlbum = {
                val pending = activeMediaForAlbum
                modalState.showAddToAlbumSheet = false
                modalState.openCreateAlbum("", pendingMediaItems = pending)
            }
        )
    }

    val activeAlbumForPicker = modalState.showAddPhotosPickerForAlbum
    if (activeAlbumForPicker != null) {
        val collections by prefsSlices.collections.collectAsStateWithLifecycle()
        val liveAlbum = collections.customAlbums.firstOrNull { it.id == activeAlbumForPicker.id }
        if (liveAlbum == null) {
            modalState.showAddPhotosPickerForAlbum = null
        } else {
            val pickableMedia = remember(allMedia, collections.hidden, collections.inBin, collections.archive) {
                allMedia.filter {
                    it.uri !in collections.hidden &&
                        !it.isTrashed &&
                        it.uri !in collections.inBin &&
                        it.uri !in collections.archive
                }
            }
            AddPhotosToAlbumDialog(
                album = liveAlbum,
                allMedia = pickableMedia,
                onDismiss = { modalState.showAddPhotosPickerForAlbum = null },
                onAddSelected = { uris ->
                    modalState.showAddPhotosPickerForAlbum = null
                    if (uris.isNotEmpty()) {
                        scope.launch {
                            prefs.addMediaBatchToCustomAlbum(liveAlbum.id, uris)
                            snackbarHostState.showSnackbar(
                                "Added ${formatItemCount(uris.size)} to ${liveAlbum.name}",
                                duration = SnackbarDuration.Short
                            )
                        }
                    }
                }
            )
        }
    }

    val destination = navState.destination
    if (navState.showHomeViewOptionsSheet &&
        (destination != Destination.LOCKED_FOLDER || navState.isLockedFolderUnlocked)
    ) {
        val homeAndCollections by prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
        val isDeviceFoldersCatalogue = destination == Destination.DEVICE_FOLDERS || destination == Destination.HIDDEN_FOLDERS
        val isAlbumCatalogue = destination == Destination.ALBUM_CATALOG
        val isTagTree = destination == Destination.TAG_TREE
        val isBinScreen = destination == Destination.BIN
        val isFavouritesScreen = destination == Destination.FAVOURITES
        val isLockedFolderScreen = destination == Destination.LOCKED_FOLDER
        val isArchiveScreen = destination == Destination.ARCHIVE

        val activeOptions = when {
            isDeviceFoldersCatalogue -> prefsSlices.deviceFoldersCatalogue.collectAsStateWithLifecycle().value
            isAlbumCatalogue -> prefsSlices.albumCatalogue.collectAsStateWithLifecycle().value
            isTagTree -> prefsSlices.tagTree.collectAsStateWithLifecycle().value
            isBinScreen -> prefsSlices.bin.collectAsStateWithLifecycle().value
            isFavouritesScreen -> prefsSlices.favourites.collectAsStateWithLifecycle().value
            isLockedFolderScreen -> prefsSlices.lockedFolder.collectAsStateWithLifecycle().value
            isArchiveScreen -> prefsSlices.archive.collectAsStateWithLifecycle().value
            else -> homeAndCollections.home
        }

        val activeGroupBy = activeOptions.groupBy
        val activeFolderSortOrder = when {
            isDeviceFoldersCatalogue || isAlbumCatalogue || isTagTree -> activeOptions.sortOrder
            else -> homeAndCollections.folderSortOrder
        }
        val activeListView = activeOptions.listView

        HomeViewOptionsBottomSheet(
            sortOrder = when {
                isBinScreen || isFavouritesScreen || isLockedFolderScreen || isArchiveScreen -> activeOptions.sortOrder
                else -> homeAndCollections.home.sortOrder
            },
            groupBy = activeGroupBy,
            folderSortOrder = activeFolderSortOrder,
            gridColumns = activeOptions.gridColumns,
            gridStyle = activeOptions.gridStyle,
            onSortOrderChange = { onSortOrderChange(destination, it) },
            onGroupByChange = { onGroupByChange(destination, it) },
            onFolderSortOrderChange = { onFolderSortOrderChange(destination, it) },
            onGridColumnsChange = { onGridColumnsChange(destination, it) },
            onGridStyleChange = { onGridStyleChange(destination, it) },
            onDismiss = onDismissViewOptions,
            showListOption = destination in LIST_OPTION_DESTINATIONS,
            listViewSelected = activeListView,
            onListViewSelected = { onListViewSelected(destination, it) },
            folderCatalogueMode = isDeviceFoldersCatalogue || isAlbumCatalogue || isTagTree,
            catalogueSortLabel = when {
                isAlbumCatalogue -> "Album"
                isTagTree -> "Tag"
                else -> "Folder"
            },
            hideDayAndYearGroupOptions = isDeviceFoldersCatalogue,
            hideDayMonthYearAndFolderGroupOptions = isAlbumCatalogue || isTagTree,
            sortSectionTitle = when {
                isBinScreen -> "Sort Bin"
                isFavouritesScreen -> "Sort Favourites"
                isLockedFolderScreen -> "Sort Locked Folder"
                isArchiveScreen -> "Sort Archive"
                else -> "Sort Media"
            },
            hideFolderSortSection = isBinScreen || isFavouritesScreen || isLockedFolderScreen || isArchiveScreen,
            resetGridColumns = if (isBinScreen || isFavouritesScreen || isLockedFolderScreen || isArchiveScreen) 2 else 3
        )
    }
}

private val LIST_OPTION_DESTINATIONS = setOf(
    Destination.DEVICE_FOLDERS,
    Destination.HIDDEN_FOLDERS,
    Destination.ALBUM_CATALOG,
    Destination.TAG_TREE,
    Destination.BIN,
    Destination.FAVOURITES,
    Destination.LOCKED_FOLDER,
    Destination.ARCHIVE
)

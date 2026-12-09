package com.amresalehin.emregallery.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PreferencesRepository
import kotlinx.coroutines.launch

@Stable
class GalleryModalState {
    var showLockedFolderSetupPrompt by mutableStateOf(false)
    var showCreateAlbumDialog by mutableStateOf(false)
    var createAlbumPresetParent by mutableStateOf("")
    var showAddToAlbumSheet by mutableStateOf(false)
    var mediaForAddToAlbum by mutableStateOf<MediaItem?>(null)
    var showAddPhotosPickerForAlbum by mutableStateOf<CustomAlbum?>(null)
    var hiddenFolderScanNonce by mutableIntStateOf(0)

    fun openCreateAlbum(parentPreset: String = "") {
        createAlbumPresetParent = parentPreset
        showCreateAlbumDialog = true
    }

    fun openAddToAlbum(item: MediaItem) {
        mediaForAddToAlbum = item
        showAddToAlbumSheet = true
    }
}

@Composable
fun rememberGalleryModalState(): GalleryModalState = remember { GalleryModalState() }

/**
 * Renders app-wide modal dialogs and bottom sheets (Locked Folder PIN setup prompt,
 * Create Album, Add to Album, Add Photos to Album, and Home/Collection View Options).
 * Collects preference slices only inside active modal branches.
 */
@Composable
fun GalleryModalsHost(
    modalState: GalleryModalState,
    navState: GalleryNavigationState,
    prefsSlices: GalleryPreferencesStateHolder,
    allMedia: List<MediaItem>,
    isInPipMode: Boolean,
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

    if (modalState.showLockedFolderSetupPrompt && !isInPipMode) {
        AlertDialog(
            onDismissRequest = { modalState.showLockedFolderSetupPrompt = false },
            icon = { Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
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

    if (modalState.showCreateAlbumDialog && !isInPipMode) {
        val customAlbums by prefsSlices.customAlbums.collectAsStateWithLifecycle()
        CreateAlbumDialog(
            presetParent = modalState.createAlbumPresetParent,
            existingAlbums = customAlbums,
            onDismiss = { modalState.showCreateAlbumDialog = false },
            onConfirm = { name, parentPath ->
                scope.launch {
                    val newAlbum = prefs.createCustomAlbum(name, parentPath)
                    modalState.mediaForAddToAlbum?.let { addedItem ->
                        prefs.addMediaToCustomAlbum(newAlbum.id, addedItem.uri)
                    }
                }
                modalState.showCreateAlbumDialog = false
            }
        )
    }

    val activeMediaForAlbum = modalState.mediaForAddToAlbum
    if (modalState.showAddToAlbumSheet && activeMediaForAlbum != null && !isInPipMode) {
        val customAlbums by prefsSlices.customAlbums.collectAsStateWithLifecycle()
        AddToAlbumBottomSheet(
            item = activeMediaForAlbum,
            customAlbums = customAlbums,
            onDismiss = { modalState.showAddToAlbumSheet = false },
            onToggleAlbum = { album ->
                scope.launch {
                    val mediaItem = modalState.mediaForAddToAlbum ?: activeMediaForAlbum
                    if (mediaItem.uri in album.mediaUris) {
                        prefs.removeMediaFromCustomAlbum(album.id, mediaItem.uri)
                        snackbarHostState.showSnackbar("Removed from ${album.name}", duration = SnackbarDuration.Short)
                    } else {
                        prefs.addMediaToCustomAlbum(album.id, mediaItem.uri)
                        snackbarHostState.showSnackbar("Added to ${album.name}", duration = SnackbarDuration.Short)
                    }
                }
            },
            onCreateNewAlbum = {
                modalState.showAddToAlbumSheet = false
                modalState.openCreateAlbum("")
            }
        )
    }

    val activeAlbumForPicker = modalState.showAddPhotosPickerForAlbum
    if (activeAlbumForPicker != null && !isInPipMode) {
        val collections by prefsSlices.collections.collectAsStateWithLifecycle()
        val pickableMedia = remember(allMedia, collections.hidden, collections.inBin) {
            allMedia.filter { it.uri !in collections.hidden && it.uri !in collections.inBin }
        }
        AddPhotosToAlbumDialog(
            album = activeAlbumForPicker,
            allMedia = pickableMedia,
            onDismiss = { modalState.showAddPhotosPickerForAlbum = null },
            onAddSelected = { uris ->
                val target = modalState.showAddPhotosPickerForAlbum ?: activeAlbumForPicker
                scope.launch {
                    uris.forEach { uri -> prefs.addMediaToCustomAlbum(target.id, uri) }
                }
                modalState.showAddPhotosPickerForAlbum = null
            }
        )
    }

    val destination = navState.destination
    if (navState.showHomeViewOptionsSheet &&
        !isInPipMode &&
        (destination != Destination.LOCKED_FOLDER || navState.isLockedFolderUnlocked)
    ) {
        val homeAndCollections by prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
        val isDeviceFoldersCatalogue = destination == Destination.DEVICE_FOLDERS
        val isViewOptionsScreen = destination == Destination.VIEW_OPTIONS
        val isAlbumCatalogue = destination == Destination.ALBUM_CATALOG
        val isBinScreen = destination == Destination.BIN
        val isFavouritesScreen = destination == Destination.FAVOURITES
        val isLockedFolderScreen = destination == Destination.LOCKED_FOLDER
        val isArchiveScreen = destination == Destination.ARCHIVE

        val activeOptions = when {
            isDeviceFoldersCatalogue -> prefsSlices.deviceFoldersCatalogue.collectAsStateWithLifecycle().value
            isViewOptionsScreen -> prefsSlices.viewOptions.collectAsStateWithLifecycle().value
            isBinScreen -> prefsSlices.bin.collectAsStateWithLifecycle().value
            isFavouritesScreen -> prefsSlices.favourites.collectAsStateWithLifecycle().value
            isLockedFolderScreen -> prefsSlices.lockedFolder.collectAsStateWithLifecycle().value
            isArchiveScreen -> prefsSlices.archive.collectAsStateWithLifecycle().value
            else -> homeAndCollections.home
        }
        val albumCatalogue = if (isAlbumCatalogue) {
            prefsSlices.albumCatalogue.collectAsStateWithLifecycle().value
        } else {
            null
        }

        val activeGroupBy = if (albumCatalogue != null) {
            albumCatalogue.groupBy
        } else {
            activeOptions.groupBy
        }
        val activeFolderSortOrder = when {
            isDeviceFoldersCatalogue || isViewOptionsScreen -> activeOptions.sortOrder
            albumCatalogue != null -> albumCatalogue.sortOrder
            else -> homeAndCollections.folderSortOrder
        }
        val activeListView = if (isAlbumCatalogue) {
            navState.albumCatalogListView
        } else {
            activeOptions.listView
        }

        HomeViewOptionsBottomSheet(
            sortOrder = when {
                isBinScreen || isFavouritesScreen || isLockedFolderScreen || isArchiveScreen -> activeOptions.sortOrder
                else -> homeAndCollections.home.sortOrder
            },
            groupBy = activeGroupBy,
            folderSortOrder = activeFolderSortOrder,
            gridColumns = if (isAlbumCatalogue) homeAndCollections.home.gridColumns else activeOptions.gridColumns,
            gridStyle = if (isAlbumCatalogue) homeAndCollections.home.gridStyle else activeOptions.gridStyle,
            onSortOrderChange = { onSortOrderChange(destination, it) },
            onGroupByChange = { onGroupByChange(destination, it) },
            onFolderSortOrderChange = { onFolderSortOrderChange(destination, it) },
            onGridColumnsChange = { onGridColumnsChange(destination, it) },
            onGridStyleChange = { onGridStyleChange(destination, it) },
            onDismiss = onDismissViewOptions,
            showListOption = destination in LIST_OPTION_DESTINATIONS,
            listViewSelected = activeListView,
            onListViewSelected = { onListViewSelected(destination, it) },
            folderCatalogueMode = isDeviceFoldersCatalogue || isAlbumCatalogue || isViewOptionsScreen,
            catalogueSortLabel = if (isAlbumCatalogue) "Album" else "Folder",
            hideDayAndYearGroupOptions = isDeviceFoldersCatalogue || isViewOptionsScreen,
            hideDayMonthYearAndFolderGroupOptions = isAlbumCatalogue,
            sortSectionTitle = when {
                isBinScreen -> "Sort Bin"
                isFavouritesScreen -> "Sort Favourites"
                isLockedFolderScreen -> "Sort Locked Folder"
                isArchiveScreen -> "Sort Archive"
                else -> "Sort Media"
            },
            hideFolderSortSection = isBinScreen || isFavouritesScreen || isLockedFolderScreen || isArchiveScreen,
            resetGridColumns = if (isBinScreen || isFavouritesScreen || isLockedFolderScreen || isArchiveScreen || isViewOptionsScreen) 2 else 3,
            showListHiddenFoldersAction = isViewOptionsScreen,
            onListHiddenFolders = { modalState.hiddenFolderScanNonce += 1 }
        )
    }
}

private val LIST_OPTION_DESTINATIONS = setOf(
    Destination.DEVICE_FOLDERS,
    Destination.VIEW_OPTIONS,
    Destination.ALBUM_CATALOG,
    Destination.BIN,
    Destination.FAVOURITES,
    Destination.LOCKED_FOLDER,
    Destination.ARCHIVE
)

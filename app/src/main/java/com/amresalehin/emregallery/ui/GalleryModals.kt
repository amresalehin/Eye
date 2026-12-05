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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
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
 */
@Composable
fun GalleryModalsHost(
    modalState: GalleryModalState,
    navState: GalleryNavigationState,
    prefsState: GalleryPreferencesState,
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
    val collections = prefsState.collections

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
        CreateAlbumDialog(
            presetParent = modalState.createAlbumPresetParent,
            existingAlbums = collections.customAlbums,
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
        AddToAlbumBottomSheet(
            item = activeMediaForAlbum,
            customAlbums = collections.customAlbums,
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
        AddPhotosToAlbumDialog(
            album = activeAlbumForPicker,
            allMedia = allMedia.filter { it.uri !in collections.hidden && it.uri !in collections.inBin },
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
        val presentation = prefsState.presentation
        val isDeviceFoldersCatalogue = destination == Destination.DEVICE_FOLDERS
        val isAlbumCatalogue = destination == Destination.ALBUM_CATALOG
        val isBinScreen = destination == Destination.BIN
        val isFavouritesScreen = destination == Destination.FAVOURITES
        val isLockedFolderScreen = destination == Destination.LOCKED_FOLDER
        val isArchiveScreen = destination == Destination.ARCHIVE

        val activeOptions = when {
            isDeviceFoldersCatalogue -> presentation.deviceFoldersCatalogue
            isBinScreen -> presentation.bin
            isFavouritesScreen -> presentation.favourites
            isLockedFolderScreen -> presentation.lockedFolder
            isArchiveScreen -> presentation.archive
            else -> presentation.home
        }

        val activeGroupBy = if (isAlbumCatalogue) {
            presentation.albumCatalogueGroupBy
        } else {
            activeOptions.groupBy
        }
        val activeFolderSortOrder = when {
            isDeviceFoldersCatalogue -> presentation.deviceFoldersCatalogue.sortOrder
            isAlbumCatalogue -> presentation.albumCatalogueSortOrder
            else -> presentation.folderSortOrder
        }
        val activeListView = if (isAlbumCatalogue) {
            navState.albumCatalogListView
        } else {
            activeOptions.listView
        }

        HomeViewOptionsBottomSheet(
            sortOrder = when {
                isBinScreen || isFavouritesScreen || isLockedFolderScreen || isArchiveScreen -> activeOptions.sortOrder
                else -> presentation.home.sortOrder
            },
            groupBy = activeGroupBy,
            folderSortOrder = activeFolderSortOrder,
            gridColumns = if (isAlbumCatalogue) presentation.home.gridColumns else activeOptions.gridColumns,
            gridStyle = if (isAlbumCatalogue) presentation.home.gridStyle else activeOptions.gridStyle,
            onSortOrderChange = { onSortOrderChange(destination, it) },
            onGroupByChange = { onGroupByChange(destination, it) },
            onFolderSortOrderChange = { onFolderSortOrderChange(destination, it) },
            onGridColumnsChange = { onGridColumnsChange(destination, it) },
            onGridStyleChange = { onGridStyleChange(destination, it) },
            onDismiss = onDismissViewOptions,
            showListOption = destination in LIST_OPTION_DESTINATIONS,
            listViewSelected = activeListView,
            onListViewSelected = { onListViewSelected(destination, it) },
            folderCatalogueMode = isDeviceFoldersCatalogue || isAlbumCatalogue,
            catalogueSortLabel = if (isAlbumCatalogue) "Album" else "Folder",
            hideDayAndYearGroupOptions = isDeviceFoldersCatalogue,
            hideDayMonthYearAndFolderGroupOptions = isAlbumCatalogue,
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
    Destination.ALBUM_CATALOG,
    Destination.BIN,
    Destination.FAVOURITES,
    Destination.LOCKED_FOLDER,
    Destination.ARCHIVE
)

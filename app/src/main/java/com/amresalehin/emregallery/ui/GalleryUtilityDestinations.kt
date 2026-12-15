package com.amresalehin.emregallery.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.SuggestionType

/**
 * Renders utility, settings, indexing, inbox, and search destinations.
 * Each branch collects only the preference slices it actually reads.
 */
@Composable
fun GalleryUtilityDestinationHost(
    baseDestination: Destination,
    navState: GalleryNavigationState,
    mediaState: MediaLibraryState,
    visibleMediaState: VisibleMediaUiState,
    bottomContentPadding: Dp,
    settingsTopPadding: Dp,
    viewModel: GalleryViewModel,
    actions: MediaActionsController,
    modalState: GalleryModalState,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val media = mediaState.media

    when (baseDestination) {
        Destination.SETTINGS -> {
            val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
            SettingsScreen(
                total = media.size,
                onMenuClick = { viewModel.navigation.setSidePanelVisible(true) },
                theme = generalPrefs.theme,
                topContentPadding = settingsTopPadding,
                bottomContentPadding = bottomContentPadding,
                onTheme = { viewModel.setTheme(it) },
                onRefresh = { viewModel.refreshMedia() },
                onSettings = { label ->
                    when (label) {
                        "AI & API Key" -> viewModel.navigation.navigateTo(Destination.AI_SETTINGS)
                        "Indexing Status" -> viewModel.navigation.navigateTo(Destination.INDEXING_STATUS)
                        "Backup & Restore" -> viewModel.navigation.navigateTo(Destination.BACKUP_RESTORE)
                        "Metadata & Sidecars" -> viewModel.navigation.navigateTo(Destination.METADATA_SETTINGS)
                        "Storage & Clear Data" -> viewModel.navigation.navigateTo(Destination.STORAGE_DATA)
                        "About" -> viewModel.navigation.navigateTo(Destination.ABOUT)
                        "View Options" -> viewModel.navigation.navigateTo(Destination.VIEW_OPTIONS)
                        "Inbox" -> viewModel.navigation.navigateTo(Destination.MEDIA_INBOX)
                        "Smart Albums & Rules" -> viewModel.navigation.navigateTo(Destination.AUTOMATION_RULES)
                        "Workstation, Sync & ASR" -> viewModel.navigation.navigateTo(Destination.WEB_WORKSTATION)
                    }
                },
                onPermissionSettings = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    )
                },
            )
        }

        Destination.VIEW_OPTIONS -> {
            val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
            val viewOptionsPresentation by viewModel.prefsSlices.viewOptions.collectAsStateWithLifecycle()
            val folderPaths = remember(media) {
                media.asSequence()
                    .map { normalizeDeviceFolderPath(it.relativePath) }
                    .distinct()
                    .sortedBy { it.lowercase(java.util.Locale.ROOT) }
                    .toList()
            }
            ViewOptionsScreen(
                folderPaths = folderPaths,
                hiddenFolders = generalPrefs.hiddenFolders,
                visibleHiddenFolders = generalPrefs.visibleHiddenFolders,
                onFolderVisibilityChange = { path, visible ->
                    viewModel.setGalleryFolderVisible(path, visible)
                },
                onHiddenFolderVisibilityChange = { path, visible ->
                    viewModel.setHiddenGalleryFolderVisible(path, visible)
                },
                onBack = onBack,
                media = media,
                folderSortOrder = viewOptionsPresentation.sortOrder,
                groupBy = viewOptionsPresentation.groupBy,
                gridColumns = viewOptionsPresentation.gridColumns,
                gridStyle = viewOptionsPresentation.gridStyle,
                listViewSelected = viewOptionsPresentation.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) },
                onOpenFolder = { folderPath -> viewModel.openDeviceFolder(folderPath, Destination.VIEW_OPTIONS) },
                scanHiddenFoldersNonce = modalState.hiddenFolderScanNonce
            )
        }

        Destination.LIBRARY_OVERVIEW -> {
            val visibleMedia = visibleMediaState.homeVisibleMedia
            LibraryOverviewScreen(
                media = visibleMedia,
                loading = mediaState.loading,
                isRefreshing = mediaState.isRefreshing,
                onBack = onBack,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) }
            )
        }

        Destination.INDEXING_STATUS -> {
            val ocr by viewModel.prefsSlices.ocr.collectAsStateWithLifecycle()
            val visibleMedia = visibleMediaState.homeVisibleMedia
            IndexingStatusScreen(
                media = visibleMedia,
                ocrLanguages = ocr.languages,
                ocrModel = ocr.model,
                ocrEngine = ocr.engine,
                mlKitLanguages = ocr.mlKitLanguages,
                ppOcrScriptPacks = ocr.ppOcrScriptPacks,
                onModelChange = { viewModel.setOcrModel(it) },
                onEngineChange = { viewModel.setOcrEngine(it) },
                onToggleLanguage = { viewModel.toggleOcrLanguage(it) },
                onToggleMlKitLanguage = { viewModel.toggleMlKitLanguage(it) },
                onTogglePpOcrScriptPack = { viewModel.togglePpOcrScriptPack(it) },
                onOpenMap = { viewModel.navigation.navigateTo(Destination.MAP) },
                onOpenAiSettings = { viewModel.navigation.navigateTo(Destination.AI_SETTINGS) },
                onBack = onBack
            )
        }

        Destination.OCR_SETTINGS -> {
            val ocr by viewModel.prefsSlices.ocr.collectAsStateWithLifecycle()
            OcrSettingsScreen(
                currentEngine = ocr.engine,
                currentModel = ocr.model,
                ocrLanguages = ocr.languages,
                mlKitLanguages = ocr.mlKitLanguages,
                ppOcrScriptPacks = ocr.ppOcrScriptPacks,
                onSelectEngine = { viewModel.setOcrEngine(it) },
                onSelectModel = { viewModel.setOcrModel(it) },
                onToggleLanguage = { viewModel.toggleOcrLanguage(it) },
                onToggleMlKitLanguage = { viewModel.toggleMlKitLanguage(it) },
                onTogglePpOcrScriptPack = { viewModel.togglePpOcrScriptPack(it) },
                autoIndexEnabled = ocr.autoIndexEnabled,
                onToggleAutoIndex = { viewModel.setOcrAutoIndexEnabled(it) },
                onBack = onBack
            )
        }

        Destination.AI_SETTINGS -> AiSettingsScreen(
            onBack = onBack,
            preloadedConfigFlow = viewModel.prefsSlices.aiConfig,
            preloadedProvidersFlow = viewModel.prefsSlices.aiProviders
        )
        Destination.BACKUP_RESTORE -> BackupRestoreScreen(
            media = media,
            onRestoreComplete = { viewModel.refreshMedia(userInitiated = true) },
            onBack = onBack
        )
        Destination.STORAGE_DATA -> StorageAndDataScreen(
            onBack = onBack,
            onMetadataCachesCleared = { viewModel.refreshMedia(userInitiated = false) }
        )
        Destination.METADATA_SETTINGS -> MetadataSettingsScreen(onBack = onBack)
        Destination.ABOUT -> AboutScreen(onBack = onBack)

        Destination.LIBRARY_CHAT -> LibraryChatScreen(
            allMedia = visibleMediaState.homeVisibleMedia,
            onOpenMedia = onOpenInViewer,
            onBack = onBack
        )

        Destination.CULL_STUDIO -> CullStudioScreen(
            allMedia = visibleMediaState.homeVisibleMedia,
            onToggleFavourite = { uri -> viewModel.toggleFavourite(uri) },
            onMoveToBin = { items -> actions.moveToDeviceTrash(items) },
            onOpenInViewer = onOpenInViewer,
            onBack = onBack
        )

        Destination.AUTOMATION_RULES -> AutomationRulesScreen(
            allMedia = visibleMediaState.homeVisibleMedia,
            onAddTag = { uri, tag -> viewModel.addTagForMedia(uri, tag) },
            onArchive = { uri -> viewModel.setArchived(uri, true) },
            onFavourite = { uri -> viewModel.toggleFavourite(uri) },
            onOpenSmartAlbumQuery = { query -> viewModel.navigation.openSearchWithQuery(query) },
            onBack = onBack
        )

        Destination.WEB_WORKSTATION -> WebWorkstationScreen(
            allMedia = visibleMediaState.homeVisibleMedia,
            onBack = onBack
        )

        Destination.MEDIA_INBOX -> MediaInboxScreen(
            initialViewMode = navState.inboxInitialViewMode,
            initialStackForDetail = navState.inboxInitialStack,
            onOpenMenu = { viewModel.navigation.setSidePanelVisible(true) },
            onGlobalNavigationVisibilityChanged = { viewModel.navigation.setInboxGlobalNavigation(it) },
            onOpenBrowser = { url -> viewModel.navigation.openBrowser(url) },
            onBack = onBack,
            onOpenMediaItem = { uri ->
                val targetItem = resolveInboxMediaItem(uri, media)
                onOpenInViewer(targetItem, listOf(targetItem))
            },
            onOpenMediaWithList = { uri, allUris ->
                val safeUris = if (allUris.contains(uri)) allUris else (listOf(uri) + allUris)
                val viewerItems = safeUris.map { resolveInboxMediaItem(it, media) }
                val target = viewerItems.firstOrNull { it.uri == uri } ?: viewerItems.first()
                onOpenInViewer(target, viewerItems)
            }
        )

        Destination.SEARCH -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val searchPresentation by viewModel.prefsSlices.search.collectAsStateWithLifecycle()
            val homeAndCollections by viewModel.prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
            val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
            val searchScopeMedia = visibleMediaState.homeVisibleMedia
            SearchScreen(
                query = navState.searchQuery,
                sortOrder = searchPresentation.sortOrder,
                groupBy = searchPresentation.groupBy,
                folderSortOrder = homeAndCollections.folderSortOrder,
                gridColumns = searchPresentation.gridColumns,
                gridStyle = searchPresentation.gridStyle,
                listView = searchPresentation.listView,
                onSortOrderChange = { viewModel.setSearchSortOrder(it) },
                onGroupByChange = { viewModel.setSearchGroupBy(it) },
                onFolderSortOrderChange = { viewModel.setFolderSortOrder(it) },
                onGridColumnsChange = { viewModel.setSearchGridColumns(it) },
                onGridStyleChange = { viewModel.setSearchGridStyle(it) },
                onListViewChange = { viewModel.setSearchListView(it) },
                stage = navState.searchStage,
                allMedia = searchScopeMedia,
                recentSearches = collections.recentSearches,
                customAlbums = collections.customAlbums,
                customTagsMap = collections.customTagsMap,
                customPeopleMap = collections.customPeopleMap,
                favourites = collections.favourites,
                themePref = generalPrefs.theme,
                onQueryChange = { viewModel.navigation.updateSearchQuery(it) },
                onSubmitSearch = { submitted ->
                    val clean = submitted.trim()
                    viewModel.navigation.submitSearch(clean)
                    if (clean.isNotBlank()) viewModel.addRecentSearch(clean)
                },
                onClearRecent = { viewModel.clearRecentSearches() },
                onBack = {
                    viewModel.navigation.resetSearchState()
                    onBack()
                },
                onOpenMedia = onOpenInViewer,
                onOpenSuggestion = { suggestion ->
                    when (suggestion.type) {
                        SuggestionType.PERSON -> {
                            val personId = suggestion.targetFilter?.selectedPersonId
                            if (!personId.isNullOrBlank() && !personId.startsWith("name:")) {
                                viewModel.navigation.resetSearchState()
                                viewModel.navigation.openPerson(personId)
                            }
                        }
                        SuggestionType.ALBUM -> {
                            val albumId = suggestion.targetFilter?.selectedAlbumId
                            if (!albumId.isNullOrBlank()) {
                                viewModel.openCollection(albumId, Destination.SEARCH)
                                viewModel.navigation.resetSearchState()
                            }
                        }
                        else -> Unit
                    }
                },
                onShareSelected = { actions.shareItems(it) },
                onMoveSelectedToLocked = { selectedItems ->
                    actions.moveItemsToLocked(selectedItems.map { it.uri }.toSet(), generalPrefs.lockedFolderPinHash) {
                        modalState.showLockedFolderSetupPrompt = true
                    }
                },
                onMoveSelectedToBin = { actions.moveToDeviceTrash(it) },
                onAddSelectedToAlbum = { selectedItems ->
                    if (selectedItems.isNotEmpty()) modalState.openAddToAlbum(selectedItems)
                },
                initialFilter = navState.pendingSearchFilter,
                returnToOriginOnActiveFilterBack = navState.returnToViewerOnSearchFilterBack,
                onConsumeInitialFilter = { viewModel.navigation.consumeInitialSearchFilter() }
            )
        }

        else -> Unit
    }
}

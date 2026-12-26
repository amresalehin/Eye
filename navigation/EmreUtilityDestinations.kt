package com.amresalehin.emregallery.navigation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import com.amresalehin.emregallery.AskEmreOpenRequest
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.search.SuggestionType
import com.amresalehin.emregallery.files.explorer.FileExplorerEngine
import com.amresalehin.emregallery.files.explorer.FileExplorerHardening
import com.amresalehin.emregallery.files.explorer.FileOpenStrategy
import java.io.File
import com.amresalehin.emregallery.browser.downloader.MediaInboxScreen
import com.amresalehin.emregallery.core.catalog.MediaLibraryState
import com.amresalehin.emregallery.core.preferences.resolveInboxMediaItem
import com.amresalehin.emregallery.core.ui.MediaActionsController
import com.amresalehin.emregallery.files.explorer.FileViewerMode
import com.amresalehin.emregallery.gallery.albums.LibraryOverviewScreen
import com.amresalehin.emregallery.gallery.home.EmreViewModel
import com.amresalehin.emregallery.gallery.home.VisibleMediaUiState
import com.amresalehin.emregallery.intelligence.ask.AiSettingsDestination
import com.amresalehin.emregallery.intelligence.ask.AiSettingsScreen
import com.amresalehin.emregallery.intelligence.ask.AskEmreScreen
import com.amresalehin.emregallery.intelligence.research.EmreResearchHubScreen
import com.amresalehin.emregallery.intelligence.indexing.IndexingStatusScreen
import com.amresalehin.emregallery.intelligence.ocr.OcrSettingsScreen
import com.amresalehin.emregallery.intelligence.speech.SpeechToTextScreen
import com.amresalehin.emregallery.pkm.webclipper.WebClipBookmarksScreen
import com.amresalehin.emregallery.search.SearchScreen
import com.amresalehin.emregallery.search.SearchSettingsScreen
import com.amresalehin.emregallery.settings.AboutScreen
import com.amresalehin.emregallery.settings.SettingsScreen
import com.amresalehin.emregallery.settings.StorageAndDataScreen
import com.amresalehin.emregallery.studio.backup.BackupRestoreScreen
import com.amresalehin.emregallery.studio.metadata.MetadataSettingsScreen

/**
 * Renders utility, settings, indexing, inbox, and search destinations.
 * Each branch collects only the preference slices it actually reads.
 */
@Composable
fun EmreUtilityDestinationHost(
    baseDestination: Destination,
    navState: EmreNavigationState,
    mediaState: MediaLibraryState,
    visibleMediaState: VisibleMediaUiState,
    bottomContentPadding: Dp,
    settingsTopPadding: Dp,
    viewModel: EmreViewModel,
    actions: MediaActionsController,
    modalState: EmreModalState,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit,
    externalAskEmreRequest: AskEmreOpenRequest? = null,
    onExternalAskEmreRequestConsumed: ((Long) -> Unit)? = null
) {
    val media = mediaState.media
    val context = LocalContext.current

    fun openAskEmreLocalFile(file: File) {
        if (!file.exists() || !file.isFile) {
            actions.showMessage("File no longer exists")
            return
        }
        val entry = FileExplorerEngine.toFileEntry(file)
        when (FileExplorerHardening.resolveOpenStrategy(entry)) {
            FileOpenStrategy.GALLERY_VIEWER -> {
                val item = FileExplorerEngine.toMediaItem(entry)
                onOpenInViewer(item, listOf(item))
            }
            FileOpenStrategy.PDF_VIEWER,
            FileOpenStrategy.GANDER_VIEWER -> {
                viewModel.navigation.openFileInViewer(entry, FileViewerMode.DOCUMENT)
            }
            FileOpenStrategy.AUDIO_PLAYER -> {
                viewModel.navigation.openFileInViewer(entry, FileViewerMode.AUDIO)
            }
            FileOpenStrategy.TEXT_EDITOR -> {
                viewModel.navigation.openFileInViewer(entry, FileViewerMode.TEXT)
            }
            FileOpenStrategy.ZIP_BROWSER -> {
                viewModel.navigation.openFileInViewer(entry, FileViewerMode.ZIP)
            }
            FileOpenStrategy.APK_INSPECTOR -> {
                viewModel.navigation.openFileInViewer(entry, FileViewerMode.APK)
            }
            FileOpenStrategy.HEX_OR_EXTERNAL -> {
                if (!FileExplorerEngine.openWithSystemApp(context, entry)) {
                    viewModel.navigation.openFileInViewer(entry, FileViewerMode.HEX)
                }
            }
        }
    }

    when (baseDestination) {
        Destination.SETTINGS -> {
            val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
            SettingsScreen(
                onMenuClick = { viewModel.navigation.setSidePanelVisible(true) },
                theme = generalPrefs.theme,
                topContentPadding = settingsTopPadding,
                bottomContentPadding = bottomContentPadding,
                onTheme = { viewModel.setTheme(it) },
                onSettings = { label ->
                    when (label) {
                        "Folders" -> viewModel.navigation.navigateTo(Destination.DEVICE_FOLDERS)
                        "People" -> viewModel.navigation.navigateTo(Destination.PEOPLE)
                        "AI & API Key" -> viewModel.navigation.openAiSettings(AiSettingsDestination.HUB)
                        "Indexing Status" -> viewModel.navigation.navigateTo(Destination.INDEXING_STATUS)
                        "Speech to Text" -> viewModel.navigation.navigateTo(Destination.SPEECH_TO_TEXT)
                        "Backup & Restore" -> viewModel.navigation.navigateTo(Destination.BACKUP_RESTORE)
                        "Metadata & Sidecars" -> viewModel.navigation.navigateTo(Destination.METADATA_SETTINGS)
                        "Batch Organizer" -> viewModel.navigation.openBatchOrganizer()
                        "Date Fixer" -> viewModel.navigation.openDateFixer()
                        "Search" -> viewModel.navigation.navigateTo(Destination.SEARCH_SETTINGS)
                        "Storage & Clear Data" -> viewModel.navigation.navigateTo(Destination.STORAGE_DATA)
                        "About" -> viewModel.navigation.navigateTo(Destination.ABOUT)
                    }
                }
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
                onOpenAiSettings = { viewModel.navigation.openAiSettings(AiSettingsDestination.MEDIA_ANALYSIS) },
                isMediaRefreshing = mediaState.isRefreshing,
                onRefreshMedia = { viewModel.refreshMedia(userInitiated = true) },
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
            preloadedProvidersFlow = viewModel.prefsSlices.aiProviders,
            initialDestination = navState.aiSettingsInitialDestination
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
        Destination.METADATA_SETTINGS -> MetadataSettingsScreen(media = media, onBack = onBack)
        Destination.SPEECH_TO_TEXT -> SpeechToTextScreen(
            onOpenAiSettings = { viewModel.navigation.openAiSettings(AiSettingsDestination.HUB) },
            onOpenIndexingStatus = { viewModel.navigation.navigateTo(Destination.INDEXING_STATUS) },
            onBack = onBack
        )

        Destination.SEARCH_SETTINGS -> SearchSettingsScreen(
            onClearHistory = { viewModel.clearRecentSearches() },
            onBack = onBack
        )
        Destination.ABOUT -> AboutScreen(onBack = onBack)

        Destination.ASK_EMRE -> AskEmreScreen(
            bottomContentPadding = bottomContentPadding,
            onOpenMenu = { viewModel.navigation.setSidePanelVisible(true) },
            onOpenAiSettings = { viewModel.navigation.openAiSettings(AiSettingsDestination.ASK_EMRE) },
            onOpenResearch = { viewModel.navigation.navigateTo(Destination.EMRE_RESEARCH) },
            onOpenLocalFile = ::openAskEmreLocalFile,
            onGlobalNavigationVisibilityChanged = { viewModel.navigation.setAskEmreGlobalNavigation(it) },
            externalAskEmreRequest = externalAskEmreRequest,
            onExternalAskEmreRequestConsumed = onExternalAskEmreRequestConsumed
        )

        Destination.EMRE_RESEARCH -> EmreResearchHubScreen(
            onBack = onBack,
            onOpenAiSettings = { viewModel.navigation.openAiSettings(AiSettingsDestination.ASK_EMRE) },
            onOpenLocalFile = ::openAskEmreLocalFile
        )

        Destination.BOOKMARKS -> WebClipBookmarksScreen(
            onBack = onBack,
            onOpenBrowser = { url -> viewModel.navigation.openBrowser(url) },
            onOpenMediaItem = { uri ->
                val targetItem = resolveInboxMediaItem(uri, media)
                onOpenInViewer(targetItem, listOf(targetItem))
            },
            onOpenMediaWithList = { uri, allUris ->
                val safeUris = if (allUris.contains(uri)) allUris else (listOf(uri) + allUris)
                val viewerItems = safeUris.map { resolveInboxMediaItem(it, media) }
                val target = viewerItems.firstOrNull { it.uri == uri }
                    ?: viewerItems.firstOrNull { it.uri == resolveInboxMediaItem(uri, media).uri }
                    ?: viewerItems.first()
                onOpenInViewer(target, viewerItems)
            },
            modifier = Modifier.fillMaxSize()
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
            },
            isRefreshing = mediaState.isRefreshing,
            onRefresh = { viewModel.refreshMedia(userInitiated = true) }
        )

        Destination.SEARCH -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val searchPresentation by viewModel.prefsSlices.search.collectAsStateWithLifecycle()
            val homeAndCollections by viewModel.prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
            val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
            val searchSettingsContext = androidx.compose.ui.platform.LocalContext.current
            val searchSettings by androidx.compose.runtime.remember(searchSettingsContext) {
                com.amresalehin.emregallery.search.SearchSettingsStore.settingsFlow(searchSettingsContext)
            }.collectAsStateWithLifecycle()
            val searchScopeMedia = androidx.compose.runtime.remember(
                visibleMediaState.homeVisibleMedia,
                media,
                collections.archive,
                collections.inBin,
                collections.hidden,
                searchSettings.includeArchivedMedia
            ) {
                if (!searchSettings.includeArchivedMedia || collections.archive.isEmpty()) {
                    visibleMediaState.homeVisibleMedia
                } else {
                    val existingUris = visibleMediaState.homeVisibleMedia.mapTo(HashSet()) { it.uri }
                    val archivedExtras = media.filter { item ->
                        !item.isTrashed &&
                            item.uri !in existingUris &&
                            item.uri in collections.archive &&
                            item.uri !in collections.inBin &&
                            item.uri !in collections.hidden
                    }
                    if (archivedExtras.isEmpty()) visibleMediaState.homeVisibleMedia
                    else visibleMediaState.homeVisibleMedia + archivedExtras
                }
            }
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
                    if (clean.isNotBlank() && searchSettings.saveRecentSearches) viewModel.addRecentSearch(clean)
                },
                onClearRecent = { viewModel.clearRecentSearches() },
                onBack = {
                    viewModel.navigation.resetSearchState()
                    onBack()
                },
                onOpenMedia = onOpenInViewer,
                onOpenAskEmre = { viewModel.navigation.navigateTo(Destination.ASK_EMRE) },
                onOpenIndexingStatus = { viewModel.navigation.navigateTo(Destination.INDEXING_STATUS) },
                onOpenFiles = { viewModel.navigation.navigateTo(Destination.FILES) },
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
                onConsumeInitialFilter = { viewModel.navigation.consumeInitialSearchFilter() },
                isRefreshing = mediaState.isRefreshing,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) }
            )
        }

        else -> Unit
    }
}

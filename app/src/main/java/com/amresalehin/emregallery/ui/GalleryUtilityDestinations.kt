package com.amresalehin.emregallery.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.SuggestionType

/**
 * Renders utility, settings, indexing, inbox, and search destinations.
 */
@Composable
fun GalleryUtilityDestinationHost(
    baseDestination: Destination,
    navState: GalleryNavigationState,
    mediaState: MediaLibraryState,
    prefsState: GalleryPreferencesState,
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
    val collections = prefsState.collections
    val presentation = prefsState.presentation

    when (baseDestination) {
        Destination.SETTINGS -> SettingsScreen(
            total = media.size,
            onMenuClick = { viewModel.navigation.setSidePanelVisible(true) },
            theme = prefsState.theme,
            topContentPadding = settingsTopPadding,
            bottomContentPadding = bottomContentPadding,
            onTheme = { viewModel.setTheme(it) },
            onRefresh = { viewModel.refreshMedia() },
            onSettings = { label ->
                when (label) {
                    "AI & API Key" -> viewModel.navigation.navigateTo(Destination.AI_SETTINGS)
                    "Indexing Status" -> viewModel.navigation.navigateTo(Destination.INDEXING_STATUS)
                    "About" -> viewModel.navigation.navigateTo(Destination.ABOUT)
                    "Inbox" -> viewModel.navigation.navigateTo(Destination.MEDIA_INBOX)
                }
            },
            onPermissionSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                )
            }
        )

        Destination.LIBRARY_OVERVIEW -> LibraryOverviewScreen(
            media = GalleryMediaFilter.filterStandardVisible(media, collections.hidden, collections.inBin, collections.archive),
            loading = mediaState.loading,
            isRefreshing = mediaState.isRefreshing,
            onBack = onBack,
            onRefresh = { viewModel.refreshMedia(userInitiated = true) }
        )

        Destination.INDEXING_STATUS -> IndexingStatusScreen(
            media = GalleryMediaFilter.filterStandardVisible(media, collections.hidden, collections.inBin, collections.archive),
            ocrLanguages = prefsState.ocr.languages,
            ocrModel = prefsState.ocr.model,
            ocrEngine = prefsState.ocr.engine,
            mlKitLanguages = prefsState.ocr.mlKitLanguages,
            ppOcrScriptPacks = prefsState.ocr.ppOcrScriptPacks,
            onModelChange = { viewModel.setOcrModel(it) },
            onEngineChange = { viewModel.setOcrEngine(it) },
            onToggleLanguage = { viewModel.toggleOcrLanguage(it) },
            onToggleMlKitLanguage = { viewModel.toggleMlKitLanguage(it) },
            onTogglePpOcrScriptPack = { viewModel.togglePpOcrScriptPack(it) },
            onOpenMap = { viewModel.navigation.navigateTo(Destination.MAP) },
            onOpenAiSettings = { viewModel.navigation.navigateTo(Destination.AI_SETTINGS) },
            onBack = onBack
        )

        Destination.OCR_SETTINGS -> OcrSettingsScreen(
            currentEngine = prefsState.ocr.engine,
            currentModel = prefsState.ocr.model,
            ocrLanguages = prefsState.ocr.languages,
            mlKitLanguages = prefsState.ocr.mlKitLanguages,
            ppOcrScriptPacks = prefsState.ocr.ppOcrScriptPacks,
            onSelectEngine = { viewModel.setOcrEngine(it) },
            onSelectModel = { viewModel.setOcrModel(it) },
            onToggleLanguage = { viewModel.toggleOcrLanguage(it) },
            onToggleMlKitLanguage = { viewModel.toggleMlKitLanguage(it) },
            onTogglePpOcrScriptPack = { viewModel.togglePpOcrScriptPack(it) },
            autoIndexEnabled = prefsState.ocr.autoIndexEnabled,
            onToggleAutoIndex = { viewModel.setOcrAutoIndexEnabled(it) },
            onBack = onBack
        )

        Destination.AI_SETTINGS -> AiSettingsScreen(onBack = onBack)
        Destination.ABOUT -> AboutScreen(onBack = onBack)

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
            val searchScopeMedia = remember(media, collections.hidden, collections.inBin, collections.archive) {
                GalleryMediaFilter.filterStandardVisible(media, collections.hidden, collections.inBin, collections.archive)
            }
            SearchScreen(
                query = navState.searchQuery,
                sortOrder = presentation.search.sortOrder,
                groupBy = presentation.search.groupBy,
                folderSortOrder = presentation.folderSortOrder,
                gridColumns = presentation.search.gridColumns,
                gridStyle = presentation.search.gridStyle,
                listView = presentation.search.listView,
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
                themePref = prefsState.theme,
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
                    actions.moveItemsToLocked(selectedItems.map { it.uri }.toSet(), prefsState.lockedFolderPinHash) {
                        modalState.showLockedFolderSetupPrompt = true
                    }
                },
                onMoveSelectedToBin = { actions.moveToDeviceTrash(it) },
                onAddSelectedToAlbum = { selectedItems ->
                    selectedItems.firstOrNull()?.let { modalState.openAddToAlbum(it) }
                },
                initialFilter = navState.pendingSearchFilter,
                returnToOriginOnActiveFilterBack = navState.returnToViewerOnSearchFilterBack,
                onConsumeInitialFilter = { viewModel.navigation.consumeInitialSearchFilter() }
            )
        }

        else -> Unit
    }
}

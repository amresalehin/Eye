package com.amresalehin.emre.bookmarks

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.ui.rememberAutoHideFilterRow
import com.amresalehin.emre.navigation.GalleryFloatingSnackbarHost
import com.amresalehin.emre.notes.TagSourceFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar

/**
 * Minimal, strictly monochrome Bookmarks & Read-It-Later hub matching Emre's design language.
 * Actions/dialog state live in [BookmarksScreenActions.kt], reader overlay hosting lives in
 * [BookmarksReaderOverlayHost.kt], and modal dialog/sheet hosting lives in [BookmarksDialogsHost.kt].
 */
@Composable
fun WebClipBookmarksScreen(
    onBack: () -> Unit,
    onOpenBrowser: ((String) -> Unit)? = null,
    onOpenMediaItem: ((String) -> Unit)? = null,
    onOpenMediaWithList: ((String, List<String>) -> Unit)? = null,
    onClipsChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    var clips by remember { mutableStateOf<List<WebClipRecord>>(emptyList()) }
    var trashedClips by remember { mutableStateOf<List<WebClipRecord>>(emptyList()) }
    var allHighlights by remember { mutableStateOf<List<ClipHighlight>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }

    val settings by WebClipperEngine.settingsFlow.collectAsState()
    val aiPreferences = remember(context) { PreferencesRepository.getInstance(context.applicationContext) }
    val aiProviders by aiPreferences.aiProviders.collectAsState(initial = emptyList())
    val aiFeatureAssignments by aiPreferences.aiFeatureAssignments.collectAsState(initial = emptyMap())
    val aiConfig by aiPreferences.aiConfig.collectAsState(initial = AiConfig())
    val configuredAiProviders = remember(aiProviders) { aiProviders.filter { it.isConfigured } }
    val defaultAiProvider = remember(configuredAiProviders, aiConfig.providerId) {
        configuredAiProviders.firstOrNull { it.id == aiConfig.providerId } ?: configuredAiProviders.firstOrNull()
    }
    val searchMode = settings.searchMode
    val omnibarUrl = remember(searchQuery) { extractSavableUrlOrNull(searchQuery) }

    var clipboardUrlCandidate by remember { mutableStateOf<String?>(null) }
    var sortOrder by remember { mutableStateOf("Newest") }
    var activeFilter by remember { mutableStateOf("All") }
    var activeTagFilter by remember { mutableStateOf<String?>(null) }
    var layoutMode by remember { mutableStateOf(BookmarkLayoutMode.LIST) }
    var activeTab by remember { mutableStateOf(BookmarkTab.LIBRARY) }
    var organizeSection by rememberSaveable { mutableStateOf(OrganizeSection.LISTS) }
    var showVisualStackOverlay by rememberSaveable { mutableStateOf(false) }
    var tagsTabSearchQuery by remember { mutableStateOf("") }
    val thumbnailAspectRatios = remember { mutableStateMapOf<String, Float>() }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var activeReaderClipPath by rememberSaveable { mutableStateOf<String?>(null) }
    var activeReaderClip by remember { mutableStateOf<WebClipRecord?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val dialogs = remember { BookmarksDialogsState() }

    var tagsSourceFilter by rememberSaveable { mutableStateOf(TagSourceFilter.ALL) }
    var tagsSortOrder by rememberSaveable { mutableStateOf("most_items") }
    var tagsGridMode by rememberSaveable { mutableStateOf(false) }
    var expandedBookmarkTagPaths by remember { mutableStateOf(setOf<String>()) }
    var isCapturingBulkScreenshots by remember { mutableStateOf(false) }

    val isSelectionMode = selectedPaths.isNotEmpty()
    val isInTrashView = activeFilter == "Trash"
    val isInHighlightsView = activeFilter == "Highlights"
    val clipsVersion by WebClipperEngine.clipsVersion.collectAsState()
    var isPullRefreshing by remember { mutableStateOf(false) }
    var refreshJob by remember { mutableStateOf<Job?>(null) }

    fun refreshClips(
        fromPull: Boolean = false,
        includeHighlights: Boolean = activeFilter == "Highlights" || (activeTab == BookmarkTab.ORGANIZE && organizeSection == OrganizeSection.HIGHLIGHTS)
    ) {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            if (fromPull) isPullRefreshing = true
            val (loaded, trashed, highlights) = withContext(Dispatchers.IO) {
                Triple(
                    WebClipperEngine.listClips(context),
                    WebClipperEngine.listTrashedClips(context),
                    if (includeHighlights) WebClipperEngine.listAllHighlights(context) else null
                )
            }
            clips = loaded
            trashedClips = trashed
            if (highlights != null) {
                allHighlights = highlights
            } else if (loaded.none { it.highlightsCount > 0 }) {
                allHighlights = emptyList()
            }
            onClipsChanged(loaded.size)
            if (activeFilter == "Trash" && trashed.isEmpty()) {
                activeFilter = "All"
            }
            val targetPath = activeReaderClip?.file?.absolutePath ?: activeReaderClipPath
            if (targetPath != null) {
                val resolved = (loaded + trashed).firstOrNull { it.file.absolutePath == targetPath }
                activeReaderClip = resolved
                if (resolved == null) activeReaderClipPath = null
            }
            if (fromPull) isPullRefreshing = false
        }
    }

    val actions = remember(context, scope, snackbarHostState, dialogs) {
        BookmarksActionRunner(
            context = context,
            scope = scope,
            snackbarHostState = snackbarHostState,
            dialogs = dialogs,
            onRefresh = { fromPull -> refreshClips(fromPull = fromPull) },
            onCapturingBulkScreenshotsChange = { isCapturingBulkScreenshots = it }
        )
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            WebClipperEngine.purgeExpiredTrash(context)
        }
    }

    val imageBookmarkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) actions.saveImageBookmark(uri) }

    val pdfBookmarkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) actions.savePdfBookmark(uri) }

    val bookmarkImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) actions.importBookmarksHtml(uri) }

    LaunchedEffect(clipsVersion) {
        WebClipperEngine.getSettings(context)
        refreshClips()
    }

    LaunchedEffect(activeFilter, activeTab, organizeSection) {
        if (activeFilter == "Highlights" || (activeTab == BookmarkTab.ORGANIZE && organizeSection == OrganizeSection.HIGHLIGHTS)) {
            allHighlights = withContext(Dispatchers.IO) {
                WebClipperEngine.listAllHighlights(context)
            }
        }
    }

    // Reconcile activeFilter & activeTagFilter whenever lists, smart lists, or clips change
    LaunchedEffect(settings.lists, settings.smartLists, clips) {
        if (activeFilter.startsWith("list:")) {
            val listId = activeFilter.removePrefix("list:").substringBefore('|')
            if (settings.lists.none { it.id == listId }) {
                activeFilter = "All"
            } else {
                val expected = "list:$listId|${WebClipperEngine.formatListDisplayPath(settings.lists, listId)}"
                if (activeFilter != expected) activeFilter = expected
            }
        } else if (activeFilter.startsWith("smart:")) {
            val smartId = activeFilter.removePrefix("smart:").substringBefore('|')
            val smart = settings.smartLists.firstOrNull { it.id == smartId }
            if (smart == null) {
                activeFilter = "All"
            } else {
                val expected = "smart:${smart.id}|✦ ${smart.name}"
                if (activeFilter != expected) activeFilter = expected
            }
        }
        val tagFilter = activeTagFilter
        if (tagFilter != null && clips.isNotEmpty()) {
            val tagStillExists = clips.any { clip ->
                clip.tags.any { normalizeBookmarkTag(it)?.equals(tagFilter, ignoreCase = true) == true }
            }
            if (!tagStillExists) activeTagFilter = null
        }
        val activeThumbs = clips.mapNotNull { it.thumbnailUrl }.toHashSet()
        thumbnailAspectRatios.keys.toList().forEach { key ->
            if (key !in activeThumbs) thumbnailAspectRatios.remove(key)
        }
    }

    BackHandler(
        enabled = isSelectionMode || isSearchFocused ||
            searchQuery.isNotEmpty() || activeTagFilter != null || dialogs.showSortSheet ||
            activeTab != BookmarkTab.LIBRARY
    ) {
        when {
            isSelectionMode -> selectedPaths = emptySet()
            dialogs.showSortSheet -> dialogs.showSortSheet = false
            activeTab != BookmarkTab.LIBRARY -> {
                activeTab = BookmarkTab.LIBRARY
                tagsTabSearchQuery = ""
            }
            activeTagFilter != null -> activeTagFilter = null
            isSearchFocused || searchQuery.isNotEmpty() -> {
                searchQuery = ""
                isSearchFocused = false
                focusManager.clearFocus()
                keyboardController?.hide()
            }
        }
    }

    val tagFilterPills = remember(clips, trashedClips, activeFilter) {
        computeBookmarkTagFilterPills(clips, trashedClips, activeFilter)
    }
    val filterPills = remember(clips, trashedClips, allHighlights, settings.lists, settings.smartLists) {
        computeBookmarkFilterPills(clips, allHighlights, settings.lists, settings.smartLists)
    }

    var displayedResults by remember { mutableStateOf<List<Pair<WebClipRecord, String?>>>(emptyList()) }
    LaunchedEffect(clips, trashedClips, searchQuery, searchMode, sortOrder, activeFilter, activeTagFilter, settings.lists, settings.smartLists) {
        if (searchQuery.isNotBlank()) {
            delay(220L)
        }
        val scoped = scopeBookmarksForFilter(
            clips = clips,
            trashedClips = trashedClips,
            activeFilter = activeFilter,
            activeTagFilter = activeTagFilter,
            lists = settings.lists,
            smartLists = settings.smartLists
        )
        val matched = withContext(Dispatchers.IO) {
            WebClipperEngine.searchClips(context, scoped, searchQuery, searchMode)
        }
        displayedResults = sortBookmarkSearchResults(matched, searchQuery, sortOrder)
    }

    val homeListState = rememberLazyListState()
    val homeStaggeredState = rememberLazyStaggeredGridState()
    val showListFilterRow = rememberAutoHideFilterRow(
        listState = homeListState,
        enabled = layoutMode != BookmarkLayoutMode.MOSAIC,
        resetKey = Triple(activeFilter, activeTagFilter, layoutMode)
    )
    var showMosaicFilterRow by remember(activeFilter, activeTagFilter, layoutMode) { mutableStateOf(true) }
    LaunchedEffect(homeStaggeredState, layoutMode, activeFilter, activeTagFilter) {
        if (layoutMode != BookmarkLayoutMode.MOSAIC) {
            showMosaicFilterRow = true
            return@LaunchedEffect
        }
        var lastIndex = homeStaggeredState.firstVisibleItemIndex
        var lastOffset = homeStaggeredState.firstVisibleItemScrollOffset
        snapshotFlow {
            homeStaggeredState.firstVisibleItemIndex to homeStaggeredState.firstVisibleItemScrollOffset
        }.distinctUntilChanged().collect { (index, offset) ->
            if (index == 0 && offset < 24) {
                showMosaicFilterRow = true
            } else {
                val scrollingDown = index > lastIndex || (index == lastIndex && offset > lastOffset + 12)
                val scrollingUp = index < lastIndex || (index == lastIndex && offset < lastOffset - 12)
                if (scrollingDown) showMosaicFilterRow = false
                else if (scrollingUp) showMosaicFilterRow = true
            }
            lastIndex = index
            lastOffset = offset
        }
    }
    val showHomeFilterRow = if (layoutMode == BookmarkLayoutMode.MOSAIC) showMosaicFilterRow else showListFilterRow

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .testTag("inbox_bookmarks_screen")
    ) {
        if (activeTab == BookmarkTab.LIBRARY) {
            Column(modifier = Modifier.fillMaxSize()) {
                val selectableClipPaths = remember(isInTrashView, trashedClips, clips) {
                    (if (isInTrashView) trashedClips else clips).map { it.file.absolutePath }.toSet()
                }
                val allVisibleSelected = selectableClipPaths.isNotEmpty() &&
                    selectableClipPaths.all { it in selectedPaths }
                BookmarksTopBar(
                    isSelectionMode = isSelectionMode,
                    selectedCount = selectedPaths.size,
                    allSelected = allVisibleSelected,
                    searchQuery = searchQuery,
                    isSearchFocused = isSearchFocused,
                    omnibarUrl = omnibarUrl,
                    clipboardUrlCandidate = clipboardUrlCandidate,
                    onSearchQueryChange = { searchQuery = it },
                    onSearchFocusChange = { isSearchFocused = it },
                    onClipboardCandidateChange = { clipboardUrlCandidate = it },
                    onBack = onBack,
                    onCancelSelection = { selectedPaths = emptySet() },
                    onToggleSelectAll = {
                        selectedPaths = if (allVisibleSelected) {
                            emptySet()
                        } else {
                            selectableClipPaths
                        }
                    },
                    onSaveUrlFromOmnibar = actions::clipUrlAndToast,
                    onAddUrlClick = { dialogs.showAddUrlDialog = true },
                    onSortClick = { dialogs.showSortSheet = true },
                    failedRetryCount = if (activeFilter == "Failed" && displayedResults.isNotEmpty()) displayedResults.size else 0,
                    onRetryFailed = actions::retryFailedClips
                )

                if (clips.isNotEmpty() || trashedClips.isNotEmpty() || activeTagFilter != null) {
                    AnimatedVisibility(
                        visible = showHomeFilterRow,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        BookmarksFilterPillRow(
                            filterPills = filterPills,
                            tagFilterPills = tagFilterPills,
                            activeFilter = activeFilter,
                            activeTagFilter = activeTagFilter,
                            onSelectFilter = { activeFilter = it },
                            onSelectTagFilter = { activeTagFilter = it }
                        )
                    }
                }

                // Failed clip retry is now rendered as a compact pill inside BookmarksTopBar.

                BookmarksHomeFeed(
                    listState = homeListState,
                    staggeredGridState = homeStaggeredState,
                    isPullRefreshing = isPullRefreshing,
                    onPullRefresh = { refreshClips(fromPull = true) },
                    isInHighlightsView = isInHighlightsView,
                    allHighlights = allHighlights,
                    clips = clips,
                    displayedResults = displayedResults,
                    searchQuery = searchQuery,
                    layoutMode = layoutMode,
                    selectedPaths = selectedPaths,
                    thumbnailAspectRatios = thumbnailAspectRatios,
                    onTagClick = { tag -> activeTagFilter = normalizeBookmarkTag(tag) ?: tag.trim().trimStart('#') },
                    onOpenClip = { clip ->
                        showVisualStackOverlay = false
                        activeReaderClip = clip
                        activeReaderClipPath = clip.file.absolutePath
                    },
                    onToggleSelect = { path ->
                        selectedPaths = if (path in selectedPaths) selectedPaths - path else selectedPaths + path
                    },
                    onMoreClick = { clip -> dialogs.quickActionClip = clip },
                    onSwipeArchive = actions::toggleArchiveWithUndo,
                    onSwipeTrash = { clip -> actions.trashWithUndo(listOf(clip)) }
                )
            }
        }

        if (activeTab == BookmarkTab.ORGANIZE && activeReaderClip == null) {
            BookmarksOrganizeTab(
                selectedSection = organizeSection,
                onSelectSection = { organizeSection = it },
                clips = clips,
                trashedClips = trashedClips,
                allHighlights = allHighlights,
                lists = settings.lists,
                smartLists = settings.smartLists,
                tagsTabSearchQuery = tagsTabSearchQuery,
                onTagsSearchQueryChange = { tagsTabSearchQuery = it },
                tagsSourceFilter = tagsSourceFilter,
                onTagsSourceFilterChange = { tagsSourceFilter = it },
                tagsSortOrder = tagsSortOrder,
                onTagsSortOrderChange = { tagsSortOrder = it },
                tagsGridMode = tagsGridMode,
                onToggleTagsGridMode = { tagsGridMode = !tagsGridMode },
                expandedTagPaths = expandedBookmarkTagPaths,
                onExpandedTagPathsChange = { expandedBookmarkTagPaths = it },
                activeTagFilter = activeTagFilter,
                isPullRefreshing = isPullRefreshing,
                onPullRefresh = { refreshClips(fromPull = true) },
                onBack = { activeTab = BookmarkTab.LIBRARY },
                onOpenListFilter = { list ->
                    val label = WebClipperEngine.formatListDisplayPath(settings.lists, list.id)
                    activeFilter = "list:${list.id}|$label"
                    activeTagFilter = null
                    activeTab = BookmarkTab.LIBRARY
                },
                onAddListClick = { dialogs.editingList = null; dialogs.showAddListDialog = true },
                onEditListClick = { list -> dialogs.editingList = list; dialogs.showAddListDialog = true },
                onDeleteListClick = { list ->
                    scope.launch {
                        withContext(Dispatchers.IO) { WebClipperEngine.deleteList(context, list.id) }
                        refreshClips()
                    }
                },
                onOpenSmartListFilter = { smart ->
                    activeFilter = "smart:${smart.id}|✦ ${smart.name}"
                    activeTagFilter = null
                    activeTab = BookmarkTab.LIBRARY
                },
                onAddSmartListClick = { dialogs.editingSmartList = null; dialogs.showAddSmartListDialog = true },
                onEditSmartListClick = { smart -> dialogs.editingSmartList = smart; dialogs.showAddSmartListDialog = true },
                onDeleteSmartListClick = { smart -> WebClipperEngine.deleteSmartList(context, smart.id) },
                onSelectTag = { fullPath ->
                    val isActive = activeTagFilter.equals(fullPath, ignoreCase = true)
                    activeTagFilter = if (isActive) null else fullPath
                    if (activeFilter == "Highlights") activeFilter = "All"
                    activeTab = BookmarkTab.LIBRARY
                },
                onRenameTagClick = { dialogs.tagToRename = it },
                onDeleteTagClick = { dialogs.tagToDelete = it },
                onTidyTagsClick = actions::previewTidyTags,
                onOpenClip = { clip ->
                    showVisualStackOverlay = false
                    activeReaderClip = clip
                    activeReaderClipPath = clip.file.absolutePath
                },
                onEmptyTrashClick = { dialogs.showEmptyTrashConfirm = true },
                onRestoreClip = { clip -> actions.restoreFromTrashWithSnackbar(clip) },
                onDeleteClipForever = actions::deleteForeverWithSnackbar
            )
        }

        if (activeTab == BookmarkTab.SETTINGS && activeReaderClip == null) {
            BookmarksSettingsTab(
                settings = settings,
                configuredAiProviders = configuredAiProviders,
                assignedProviderId = aiFeatureAssignments[AiFeatureSlot.BOOKMARKS],
                defaultAiProvider = defaultAiProvider,
                aiPreferences = aiPreferences,
                onBack = { activeTab = BookmarkTab.LIBRARY },
                onAddRuleClick = { dialogs.editingRule = null; dialogs.showAddRuleDialog = true },
                onEditRuleClick = { rule -> dialogs.editingRule = rule; dialogs.showAddRuleDialog = true },
                onDeleteRuleClick = { rule -> WebClipperEngine.deleteRule(context, rule.id) },
                onImportBookmarksClick = {
                    bookmarkImportLauncher.launch(arrayOf("text/html", "application/xhtml+xml", "*/*"))
                },
                onExportHighlightsClick = actions::exportHighlights,
                onTidyTagsClick = actions::previewTidyTags,
                onRetryFailedClick = actions::retryFailedClips,
                onExportBookmarksClick = actions::exportBookmarksHtml
            )
        }

        if (activeReaderClip == null) {
            if (isSelectionMode) {
                val bookmarkSelectionActions = if (isInTrashView) {
                    listOf(
                        CatalogueSelectionAction(
                            label = "Restore",
                            icon = Icons.Outlined.Refresh,
                            onClick = {
                                val targets = trashedClips.filter { it.file.absolutePath in selectedPaths }
                                selectedPaths = emptySet()
                                actions.bulkRestore(targets)
                            }
                        ),
                        CatalogueSelectionAction(
                            label = "Delete",
                            icon = Icons.Outlined.Delete,
                            isDestructive = true,
                            onClick = { dialogs.showDeleteConfirm = true }
                        )
                    )
                } else {
                    buildList {
                        add(
                            CatalogueSelectionAction(
                                label = "Read",
                                icon = Icons.Filled.CheckBox,
                                onClick = {
                                    val targets = clips.filter { it.file.absolutePath in selectedPaths }
                                    selectedPaths = emptySet()
                                    actions.bulkToggleRead(targets)
                                }
                            )
                        )
                        add(
                            CatalogueSelectionAction(
                                label = "Tag",
                                icon = Icons.Filled.LocalOffer,
                                onClick = { dialogs.showBulkTagDialog = true }
                            )
                        )
                        if (!isCapturingBulkScreenshots) {
                            add(
                                CatalogueSelectionAction(
                                    label = "Capture",
                                    icon = Icons.Filled.CameraAlt,
                                    testTag = "bookmarks_bulk_screenshot_btn",
                                    onClick = {
                                        val targets = clips.filter {
                                            it.file.absolutePath in selectedPaths && !it.url.isNullOrBlank()
                                        }
                                        if (targets.isEmpty()) {
                                            Toast.makeText(context, "No URL bookmarks selected", Toast.LENGTH_SHORT).show()
                                        } else {
                                            selectedPaths = emptySet()
                                            actions.bulkCaptureScreenshots(targets)
                                        }
                                    }
                                )
                            )
                        }
                        add(
                            CatalogueSelectionAction(
                                label = "Archive",
                                icon = Icons.Outlined.Archive,
                                onClick = {
                                    val targets = clips.filter { it.file.absolutePath in selectedPaths }
                                    selectedPaths = emptySet()
                                    actions.bulkToggleArchive(targets)
                                }
                            )
                        )
                        add(
                            CatalogueSelectionAction(
                                label = "Trash",
                                icon = Icons.Outlined.Delete,
                                isDestructive = true,
                                onClick = {
                                    val targets = clips.filter { it.file.absolutePath in selectedPaths }
                                    selectedPaths = emptySet()
                                    actions.trashWithUndo(targets)
                                }
                            )
                        )
                    }
                }
                CollectionSelectionActionBar(
                    actions = bookmarkSelectionActions,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            } else {
                BookmarksBottomNavigationBar(
                    activeTab = activeTab,
                    onSelectTab = { tab -> activeTab = tab },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }

        GalleryFloatingSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 84.dp)
        )

        activeReaderClip?.let { clip ->
            BookmarksReaderOverlayHost(
                clip = clip,
                isTrashed = trashedClips.any { it.file.absolutePath == clip.file.absolutePath },
                showVisualStackOverlay = showVisualStackOverlay,
                onShowVisualStackChange = { showVisualStackOverlay = it },
                onCloseReader = {
                    activeReaderClip = null
                    activeReaderClipPath = null
                    refreshClips()
                },
                onOpenBrowser = onOpenBrowser,
                onOpenMediaItem = onOpenMediaItem,
                onOpenMediaWithList = onOpenMediaWithList,
                onSelectTagFromReader = { tag ->
                    activeTagFilter = normalizeBookmarkTag(tag) ?: tag.trim().trimStart('#')
                    if (activeFilter == "Highlights") activeFilter = "All"
                    activeTab = BookmarkTab.LIBRARY
                    activeReaderClip = null
                    activeReaderClipPath = null
                },
                onRefresh = { refreshClips() },
                actions = actions
            )
        }
    }

    BookmarksDialogsHost(
        context = context,
        scope = scope,
        snackbarHostState = snackbarHostState,
        dialogs = dialogs,
        actions = actions,
        settings = settings,
        clips = clips,
        trashedClips = trashedClips,
        selectedPaths = selectedPaths,
        onClearSelection = { selectedPaths = emptySet() },
        layoutMode = layoutMode,
        onLayoutModeChange = { layoutMode = it },
        sortOrder = sortOrder,
        onSortOrderChange = { sortOrder = it },
        activeTagFilter = activeTagFilter,
        onActiveTagFilterChange = { activeTagFilter = it },
        onOpenBrowser = onOpenBrowser,
        onPickImage = { imageBookmarkLauncher.launch("image/*") },
        onPickPdf = { pdfBookmarkLauncher.launch("application/pdf") },
        onRefresh = { refreshClips() }
    )
}

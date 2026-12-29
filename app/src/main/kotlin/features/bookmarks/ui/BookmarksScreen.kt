package com.amresalehin.emre.bookmarks

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import com.amresalehin.emre.core.ui.PredictiveBackSubScreenContainer
import com.amresalehin.emre.core.ui.rememberAutoHideFilterRow
import com.amresalehin.emre.navigation.GalleryFloatingSnackbarHost
import com.amresalehin.emre.notes.TagSourceFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Minimal, strictly monochrome Bookmarks & Read-It-Later hub matching Emre's design language:
 * - Unread / All / Highlights / Pinned / Videos / Failed / Archived / Trash triage
 * - Full-text article body search + clickable #tag filtering + List/Grid/Mosaic layout
 * - Full-screen distraction-free Reader View with rich Markdown, TTS, typography & progress
 * - Offline image caching, rule engine, browser HTML import/export, highlights digest export, and bulk actions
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
    var quickActionClip by remember { mutableStateOf<WebClipRecord?>(null) }
    var quickEditTagsClip by remember { mutableStateOf<WebClipRecord?>(null) }
    var quickAssignListsClip by remember { mutableStateOf<WebClipRecord?>(null) }
    var tagsTabSearchQuery by remember { mutableStateOf("") }
    val thumbnailAspectRatios = remember { mutableStateMapOf<String, Float>() }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var activeReaderClipPath by rememberSaveable { mutableStateOf<String?>(null) }
    var activeReaderClip by remember { mutableStateOf<WebClipRecord?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    var showSortSheet by remember { mutableStateOf(false) }
    var tagsSourceFilter by rememberSaveable { mutableStateOf(TagSourceFilter.ALL) }
    var tagsSortOrder by rememberSaveable { mutableStateOf("most_items") }
    var tagsGridMode by rememberSaveable { mutableStateOf(false) }
    var expandedBookmarkTagPaths by remember { mutableStateOf(setOf<String>()) }
    var tagToRename by remember { mutableStateOf<String?>(null) }
    var tagToDelete by remember { mutableStateOf<String?>(null) }
    var isCapturingBulkScreenshots by remember { mutableStateOf(false) }
    var showAddUrlDialog by remember { mutableStateOf(false) }
    var showAddRuleDialog by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<WebClipRule?>(null) }
    var showAddListDialog by remember { mutableStateOf(false) }
    var editingList by remember { mutableStateOf<BookmarkList?>(null) }
    var showAddSmartListDialog by remember { mutableStateOf(false) }
    var editingSmartList by remember { mutableStateOf<SmartBookmarkList?>(null) }
    var pendingTidyPlan by remember { mutableStateOf<TagTidyPlan?>(null) }
    var showBulkTagDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showEmptyTrashConfirm by remember { mutableStateOf(false) }

    val isSelectionMode = selectedPaths.isNotEmpty()
    val isInTrashView = activeFilter == "Trash"
    val isInHighlightsView = activeFilter == "Highlights"
    val clipsVersion by WebClipperEngine.clipsVersion.collectAsState()
    var isPullRefreshing by remember { mutableStateOf(false) }
    var refreshJob by remember { mutableStateOf<Job?>(null) }

    fun refreshClips(fromPull: Boolean = false, includeHighlights: Boolean = activeFilter == "Highlights" || (activeTab == BookmarkTab.ORGANIZE && organizeSection == OrganizeSection.HIGHLIGHTS)) {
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

    fun clipUrlAndToast(targetUrl: String) {
        scope.launch {
            val res = WebClipperEngine.enqueueDurableUrlClip(context, targetUrl)
            val msg = when (res) {
                is WebClipResult.Saved -> if (res.updatedExisting) "Refreshing bookmark…" else "Saved! Enriching in background…"
                is WebClipResult.DuplicateSkipped -> "Already bookmarked: ${res.existing.title}"
                is WebClipResult.Failed -> "Clip failed: ${res.message}"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            refreshClips()
        }
    }

    fun previewTidyTags() {
        scope.launch {
            val plan = WebClipperEngine.previewTidyUpTags(context)
            if (plan.affectedClipCount == 0 && plan.merges.isEmpty()) {
                Toast.makeText(context, "All tags are already tidy", Toast.LENGTH_SHORT).show()
            } else {
                pendingTidyPlan = plan
            }
        }
    }

    fun retryFailedClips() {
        scope.launch {
            val queued = withContext(Dispatchers.IO) { WebClipperEngine.retryFailedClips(context) }
            Toast.makeText(context, "Retrying $queued clip(s)…", Toast.LENGTH_SHORT).show()
            refreshClips()
        }
    }

    fun trashWithUndo(targets: List<WebClipRecord>) {
        if (targets.isEmpty()) return
        scope.launch {
            val movedFiles = withContext(Dispatchers.IO) {
                targets.mapNotNull { WebClipperEngine.moveToTrash(context, it) }
            }
            refreshClips()
            if (movedFiles.isEmpty()) return@launch
            snackbarHostState.currentSnackbarData?.dismiss()
            val label = if (movedFiles.size == 1) "Moved bookmark to Trash" else "Moved ${movedFiles.size} bookmarks to Trash"
            val result = snackbarHostState.showSnackbar(
                message = label,
                actionLabel = "Undo",
                withDismissAction = true,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                withContext(Dispatchers.IO) {
                    movedFiles.forEach { WebClipperEngine.restoreFromTrash(context, it) }
                }
                refreshClips()
            }
        }
    }

    fun toggleArchiveWithUndo(target: WebClipRecord) {
        val wasArchived = target.isArchived
        scope.launch {
            withContext(Dispatchers.IO) {
                WebClipperEngine.toggleArchive(context, target.file)
            }
            refreshClips()
            snackbarHostState.currentSnackbarData?.dismiss()
            val label = if (wasArchived) "Moved back to Library" else "Archived bookmark"
            val result = snackbarHostState.showSnackbar(
                message = label,
                actionLabel = "Undo",
                withDismissAction = true,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                withContext(Dispatchers.IO) {
                    WebClipperEngine.toggleArchive(context, target.file)
                }
                refreshClips()
            }
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            WebClipperEngine.purgeExpiredTrash(context)
        }
    }

    val imageBookmarkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                Toast.makeText(context, "Saving image & running OCR…", Toast.LENGTH_SHORT).show()
                val res = WebClipperEngine.saveImageBookmark(context, uri)
                val msg = when (res) {
                    is WebClipResult.Saved -> "Saved image bookmark (OCR indexed)"
                    is WebClipResult.DuplicateSkipped -> "Already saved"
                    is WebClipResult.Failed -> "Save failed: ${res.message}"
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                refreshClips()
            }
        }
    }

    val pdfBookmarkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                Toast.makeText(context, "Extracting PDF…", Toast.LENGTH_SHORT).show()
                val res = WebClipperEngine.savePdfBookmark(context, uri)
                val msg = when (res) {
                    is WebClipResult.Saved -> "Saved PDF bookmark"
                    is WebClipResult.DuplicateSkipped -> "Already saved"
                    is WebClipResult.Failed -> "Save failed: ${res.message}"
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                refreshClips()
            }
        }
    }

    val bookmarkImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                Toast.makeText(context, "Importing browser bookmarks…", Toast.LENGTH_SHORT).show()
                val result = withContext(Dispatchers.IO) {
                    val html = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (html.isBlank()) null
                    else WebClipperEngine.importNetscapeBookmarksHtml(context, html)
                }
                if (result != null) {
                    Toast.makeText(
                        context,
                        "Imported ${result.importedCount} bookmarks (${result.skippedDuplicates} duplicates skipped).",
                        Toast.LENGTH_LONG
                    ).show()
                    refreshClips()
                } else {
                    Toast.makeText(context, "Could not read HTML bookmark file", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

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
            val exists = settings.lists.any { it.id == listId }
            if (!exists) {
                activeFilter = "All"
            } else {
                val updatedLabel = WebClipperEngine.formatListDisplayPath(settings.lists, listId)
                val expected = "list:$listId|$updatedLabel"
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
        // Evict stale thumbnail aspect ratios for removed/replaced thumbnails
        val activeThumbs = clips.mapNotNull { it.thumbnailUrl }.toHashSet()
        thumbnailAspectRatios.keys.toList().forEach { key ->
            if (key !in activeThumbs) thumbnailAspectRatios.remove(key)
        }
    }

    BackHandler(
        enabled = isSelectionMode || isSearchFocused ||
            searchQuery.isNotEmpty() || activeTagFilter != null || showSortSheet ||
            activeTab != BookmarkTab.LIBRARY
    ) {
        when {
            isSelectionMode -> selectedPaths = emptySet()
            showSortSheet -> showSortSheet = false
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

    // Async Keyword / Hybrid / Semantic search across metadata + article bodies + embeddings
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
                BookmarksTopBar(
                    isSelectionMode = isSelectionMode,
                    isInTrashView = isInTrashView,
                    selectedCount = selectedPaths.size,
                    isCapturingBulkScreenshots = isCapturingBulkScreenshots,
                    searchQuery = searchQuery,
                    isSearchFocused = isSearchFocused,
                    omnibarUrl = omnibarUrl,
                    clipboardUrlCandidate = clipboardUrlCandidate,
                    onSearchQueryChange = { searchQuery = it },
                    onSearchFocusChange = { isSearchFocused = it },
                    onClipboardCandidateChange = { clipboardUrlCandidate = it },
                    onBack = onBack,
                    onCancelSelection = { selectedPaths = emptySet() },
                    onRestoreSelected = {
                        val targets = trashedClips.filter { it.file.absolutePath in selectedPaths }
                        selectedPaths = emptySet()
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                targets.forEach { WebClipperEngine.restoreFromTrash(context, it.file) }
                            }
                            Toast.makeText(context, "Restored ${targets.size} bookmark(s)", Toast.LENGTH_SHORT).show()
                            refreshClips()
                        }
                    },
                    onDeleteSelectedForever = { showDeleteConfirm = true },
                    onBulkToggleRead = {
                        val targets = clips.filter { it.file.absolutePath in selectedPaths }
                        val markAsRead = targets.any { !it.isRead }
                        selectedPaths = emptySet()
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                WebClipperEngine.bulkMarkRead(context, targets.map { it.file }, markAsRead)
                            }
                            Toast.makeText(
                                context,
                                if (markAsRead) "Marked ${targets.size} as read" else "Marked ${targets.size} as unread",
                                Toast.LENGTH_SHORT
                            ).show()
                            refreshClips()
                        }
                    },
                    onBulkTagClick = { showBulkTagDialog = true },
                    onBulkCaptureScreenshots = {
                        val targets = clips.filter {
                            it.file.absolutePath in selectedPaths && !it.url.isNullOrBlank()
                        }
                        if (targets.isEmpty()) {
                            Toast.makeText(context, "No URL bookmarks selected", Toast.LENGTH_SHORT).show()
                        } else {
                            selectedPaths = emptySet()
                            isCapturingBulkScreenshots = true
                            Toast.makeText(context, "Capturing ${targets.size} screenshot(s)…", Toast.LENGTH_SHORT).show()
                            scope.launch {
                                var saved = 0
                                for (target in targets) {
                                    val res = WebClipperEngine.captureManualScreenshot(context, target)
                                    if (res is WebClipResult.Saved) saved++
                                }
                                isCapturingBulkScreenshots = false
                                Toast.makeText(
                                    context,
                                    if (saved > 0) "Captured $saved/${targets.size} screenshot(s)" else "Could not capture screenshot",
                                    Toast.LENGTH_SHORT
                                ).show()
                                refreshClips()
                            }
                        }
                    },
                    onBulkToggleArchive = {
                        val targets = clips.filter { it.file.absolutePath in selectedPaths }
                        selectedPaths = emptySet()
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                targets.forEach { WebClipperEngine.toggleArchive(context, it.file) }
                            }
                            Toast.makeText(context, "Updated archive for ${targets.size} bookmark(s)", Toast.LENGTH_SHORT).show()
                            refreshClips()
                        }
                    },
                    onBulkMoveToTrash = {
                        val targets = clips.filter { it.file.absolutePath in selectedPaths }
                        selectedPaths = emptySet()
                        trashWithUndo(targets)
                    },
                    onSaveUrlFromOmnibar = ::clipUrlAndToast,
                    onAddUrlClick = { showAddUrlDialog = true },
                    onSortClick = { showSortSheet = true }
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

                if (activeFilter == "Failed" && displayedResults.isNotEmpty()) {
                    BookmarksFailedBanner(
                        failedCount = displayedResults.size,
                        onRetryAll = ::retryFailedClips
                    )
                }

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
                    onMoreClick = { clip -> quickActionClip = clip },
                    onSwipeArchive = { clip -> toggleArchiveWithUndo(clip) },
                    onSwipeTrash = { clip -> trashWithUndo(listOf(clip)) }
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
                onAddListClick = { editingList = null; showAddListDialog = true },
                onEditListClick = { list -> editingList = list; showAddListDialog = true },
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
                onAddSmartListClick = { editingSmartList = null; showAddSmartListDialog = true },
                onEditSmartListClick = { smart -> editingSmartList = smart; showAddSmartListDialog = true },
                onDeleteSmartListClick = { smart -> WebClipperEngine.deleteSmartList(context, smart.id) },
                onSelectTag = { fullPath ->
                    val isActive = activeTagFilter.equals(fullPath, ignoreCase = true)
                    activeTagFilter = if (isActive) null else fullPath
                    if (activeFilter == "Highlights") activeFilter = "All"
                    activeTab = BookmarkTab.LIBRARY
                },
                onRenameTagClick = { tagToRename = it },
                onDeleteTagClick = { tagToDelete = it },
                onTidyTagsClick = ::previewTidyTags,
                onOpenClip = { clip ->
                    showVisualStackOverlay = false
                    activeReaderClip = clip
                    activeReaderClipPath = clip.file.absolutePath
                },
                onEmptyTrashClick = { showEmptyTrashConfirm = true },
                onRestoreClip = { clip ->
                    scope.launch {
                        withContext(Dispatchers.IO) { WebClipperEngine.restoreFromTrash(context, clip.file) }
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar("Restored bookmark", duration = SnackbarDuration.Short)
                        refreshClips()
                    }
                },
                onDeleteClipForever = { clip ->
                    scope.launch {
                        withContext(Dispatchers.IO) { WebClipperEngine.deleteClip(context, clip) }
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar("Deleted permanently", duration = SnackbarDuration.Short)
                        refreshClips()
                    }
                }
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
                onAddRuleClick = { editingRule = null; showAddRuleDialog = true },
                onEditRuleClick = { rule -> editingRule = rule; showAddRuleDialog = true },
                onDeleteRuleClick = { rule -> WebClipperEngine.deleteRule(context, rule.id) },
                onImportBookmarksClick = {
                    bookmarkImportLauncher.launch(arrayOf("text/html", "application/xhtml+xml", "*/*"))
                },
                onExportHighlightsClick = {
                    scope.launch {
                        val file = WebClipperEngine.exportHighlightsMarkdown(context)
                        Toast.makeText(context, "Saved ${file.name}", Toast.LENGTH_LONG).show()
                    }
                },
                onTidyTagsClick = ::previewTidyTags,
                onRetryFailedClick = ::retryFailedClips,
                onExportBookmarksClick = {
                    scope.launch {
                        val file = WebClipperEngine.exportNetscapeBookmarksHtml(context)
                        Toast.makeText(context, "Exported ${file.name}", Toast.LENGTH_LONG).show()
                    }
                }
            )
        }

        if (activeReaderClip == null && !isSelectionMode) {
            BookmarksBottomNavigationBar(
                activeTab = activeTab,
                onSelectTab = { tab -> activeTab = tab },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }

        GalleryFloatingSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 84.dp)
        )

        activeReaderClip?.let { clip ->
            val clipIsTrashed = trashedClips.any { it.file.absolutePath == clip.file.absolutePath }
            val mediaHandler: ((String, List<String>) -> Unit)? = if (onOpenMediaWithList != null || onOpenMediaItem != null) {
                { uri, allUris ->
                    if (onOpenMediaWithList != null) onOpenMediaWithList(uri, allUris)
                    else onOpenMediaItem?.invoke(uri)
                }
            } else null
            val closeReader = {
                if (showVisualStackOverlay) {
                    showVisualStackOverlay = false
                } else {
                    activeReaderClip = null
                    activeReaderClipPath = null
                    refreshClips()
                }
            }
            PredictiveBackSubScreenContainer(
                enabled = true,
                onBack = closeReader,
                modifier = Modifier.fillMaxSize()
            ) {
                if (showVisualStackOverlay) {
                    BookmarkStackDetailOverlay(
                        clip = clip,
                        isTrashed = clipIsTrashed,
                        onDismiss = { showVisualStackOverlay = false },
                        onOpenBrowser = onOpenBrowser,
                        onOpenMedia = mediaHandler,
                        onTagClick = { tag ->
                            activeTagFilter = normalizeBookmarkTag(tag) ?: tag.trim().trimStart('#')
                            if (activeFilter == "Highlights") activeFilter = "All"
                            activeTab = BookmarkTab.LIBRARY
                            showVisualStackOverlay = false
                            activeReaderClip = null
                            activeReaderClipPath = null
                        },
                        onUpdated = { refreshClips() },
                        onMoveToTrash = { target ->
                            showVisualStackOverlay = false
                            activeReaderClip = null
                            activeReaderClipPath = null
                            trashWithUndo(listOf(target))
                        },
                        onRestoreFromTrash = { target ->
                            showVisualStackOverlay = false
                            activeReaderClip = null
                            activeReaderClipPath = null
                            scope.launch {
                                withContext(Dispatchers.IO) { WebClipperEngine.restoreFromTrash(context, target.file) }
                                snackbarHostState.showSnackbar("Bookmark restored", duration = SnackbarDuration.Short)
                                refreshClips()
                            }
                        },
                        onDeleteForever = { target ->
                            showVisualStackOverlay = false
                            activeReaderClip = null
                            activeReaderClipPath = null
                            scope.launch {
                                withContext(Dispatchers.IO) { WebClipperEngine.deleteClip(context, target) }
                                snackbarHostState.showSnackbar("Deleted permanently", duration = SnackbarDuration.Short)
                                refreshClips()
                            }
                        }
                    )
                } else {
                    WebClipReaderOverlay(
                        clip = clip,
                        isTrashed = clipIsTrashed,
                        onDismiss = {
                            activeReaderClip = null
                            activeReaderClipPath = null
                            refreshClips()
                        },
                        onOpenBrowser = onOpenBrowser,
                        onOpenMedia = mediaHandler,
                        onOpenVisualStack = { showVisualStackOverlay = true },
                        onTagClick = { tag ->
                            activeTagFilter = normalizeBookmarkTag(tag) ?: tag.trim().trimStart('#')
                            if (activeFilter == "Highlights") activeFilter = "All"
                            activeTab = BookmarkTab.LIBRARY
                            activeReaderClip = null
                            activeReaderClipPath = null
                        },
                        onUpdated = { refreshClips() },
                        onMoveToTrash = { target ->
                            activeReaderClip = null
                            activeReaderClipPath = null
                            trashWithUndo(listOf(target))
                        },
                        onRestoreFromTrash = { target ->
                            activeReaderClip = null
                            activeReaderClipPath = null
                            scope.launch {
                                withContext(Dispatchers.IO) { WebClipperEngine.restoreFromTrash(context, target.file) }
                                snackbarHostState.showSnackbar("Bookmark restored", duration = SnackbarDuration.Short)
                                refreshClips()
                            }
                        },
                        onDeleteForever = { target ->
                            activeReaderClip = null
                            activeReaderClipPath = null
                            scope.launch {
                                withContext(Dispatchers.IO) { WebClipperEngine.deleteClip(context, target) }
                                snackbarHostState.showSnackbar("Deleted permanently", duration = SnackbarDuration.Short)
                                refreshClips()
                            }
                        }
                    )
                }
            }
        }
    }

    if (showAddUrlDialog) {
        AddBookmarkDialog(
            onDismiss = { showAddUrlDialog = false },
            onClipUrl = ::clipUrlAndToast,
            onSaveNote = { title, body, tags ->
                scope.launch {
                    val res = WebClipperEngine.saveQuickNoteBookmark(context, title, body, tags)
                    val msg = when (res) {
                        is WebClipResult.Saved -> "Saved note"
                        is WebClipResult.DuplicateSkipped -> "Already saved"
                        is WebClipResult.Failed -> "Save failed: ${res.message}"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    refreshClips()
                }
            },
            onPickImage = { imageBookmarkLauncher.launch("image/*") },
            onPickPdf = { pdfBookmarkLauncher.launch("application/pdf") }
        )
    }

    if (showBulkTagDialog) {
        BulkTagBookmarksDialog(
            selectedCount = selectedPaths.size,
            onDismiss = { showBulkTagDialog = false },
            onApplyTags = { tags ->
                val targets = clips.filter { it.file.absolutePath in selectedPaths }.map { it.file }
                selectedPaths = emptySet()
                scope.launch {
                    withContext(Dispatchers.IO) {
                        WebClipperEngine.bulkAddTags(context, targets, tags)
                    }
                    Toast.makeText(context, "Tagged ${targets.size} bookmark(s)", Toast.LENGTH_SHORT).show()
                    refreshClips()
                }
            }
        )
    }

    if (showSortSheet) {
        BookmarksViewAndSortSheet(
            layoutMode = layoutMode,
            sortOrder = sortOrder,
            onLayoutModeChange = { layoutMode = it },
            onSortOrderSelected = { sortOrder = it },
            onDismiss = { showSortSheet = false }
        )
    }

    tagToRename?.let { oldTag ->
        RenameBookmarkTagDialog(
            oldTag = oldTag,
            onDismiss = { tagToRename = null },
            onConfirmRename = { targetNew ->
                scope.launch {
                    val count = withContext(Dispatchers.IO) {
                        WebClipperEngine.renameTag(context, oldTag, targetNew)
                    }
                    if (activeTagFilter.equals(oldTag, ignoreCase = true)) {
                        activeTagFilter = targetNew
                    }
                    Toast.makeText(context, "Updated $count bookmark(s)", Toast.LENGTH_SHORT).show()
                    refreshClips()
                }
            }
        )
    }

    tagToDelete?.let { targetTag ->
        DeleteBookmarkTagDialog(
            targetTag = targetTag,
            onDismiss = { tagToDelete = null },
            onConfirmDelete = {
                scope.launch {
                    val count = withContext(Dispatchers.IO) {
                        WebClipperEngine.deleteTag(context, targetTag, includeChildren = true)
                    }
                    if (activeTagFilter.equals(targetTag, ignoreCase = true)) {
                        activeTagFilter = null
                    }
                    Toast.makeText(context, "Removed from $count bookmark(s)", Toast.LENGTH_SHORT).show()
                    refreshClips()
                }
            }
        )
    }

    if (showAddListDialog) {
        val currentEditList = editingList
        EditBookmarkListDialog(
            editingList = currentEditList,
            existingLists = settings.lists,
            onDismiss = { editingList = null; showAddListDialog = false },
            onSave = { listName, parentListId ->
                if (currentEditList != null) {
                    WebClipperEngine.updateList(context, currentEditList.id, listName, parentListId)
                } else {
                    WebClipperEngine.addList(context, listName, parentListId)
                }
            }
        )
    }

    if (showAddSmartListDialog) {
        val currentEditSmart = editingSmartList
        EditSmartBookmarkListDialog(
            editingSmartList = currentEditSmart,
            onDismiss = { editingSmartList = null; showAddSmartListDialog = false },
            onSave = { name, query, tag, unreadOnly, pinnedOnly, maxReadingMinutes ->
                if (currentEditSmart != null) {
                    WebClipperEngine.updateSmartList(
                        context = context,
                        smartListId = currentEditSmart.id,
                        name = name,
                        query = query,
                        tag = tag,
                        clipType = currentEditSmart.clipType,
                        unreadOnly = unreadOnly,
                        pinnedOnly = pinnedOnly,
                        maxReadingMinutes = maxReadingMinutes
                    )
                } else {
                    WebClipperEngine.addSmartList(
                        context = context,
                        name = name,
                        query = query,
                        tag = tag,
                        unreadOnly = unreadOnly,
                        pinnedOnly = pinnedOnly,
                        maxReadingMinutes = maxReadingMinutes
                    )
                }
            }
        )
    }

    if (showAddRuleDialog) {
        val currentEditRule = editingRule
        EditAutoRuleDialog(
            editingRule = currentEditRule,
            existingLists = settings.lists,
            onDismiss = { editingRule = null; showAddRuleDialog = false },
            onSave = { trigger, urlContains, titleContains, hasTag, clipTypeFilter, addTags, addToListId, autoPin, autoArchive, saveOfflineArchive ->
                if (currentEditRule != null) {
                    WebClipperEngine.updateRule(
                        context = context,
                        ruleId = currentEditRule.id,
                        urlContains = urlContains,
                        tags = addTags,
                        autoPin = autoPin,
                        trigger = trigger,
                        titleContains = titleContains,
                        hasTag = hasTag,
                        clipTypeFilter = clipTypeFilter,
                        addToListId = addToListId,
                        autoArchive = autoArchive,
                        saveOfflineArchive = saveOfflineArchive
                    )
                } else {
                    WebClipperEngine.addRule(
                        context = context,
                        urlContains = urlContains,
                        tags = addTags,
                        autoPin = autoPin,
                        trigger = trigger,
                        titleContains = titleContains,
                        hasTag = hasTag,
                        clipTypeFilter = clipTypeFilter,
                        addToListId = addToListId,
                        autoArchive = autoArchive,
                        saveOfflineArchive = saveOfflineArchive
                    )
                }
            }
        )
    }

    pendingTidyPlan?.let { plan ->
        TagTidyPreviewDialog(
            plan = plan,
            onDismiss = { pendingTidyPlan = null },
            onConfirmApply = {
                scope.launch {
                    val res = WebClipperEngine.applyTidyUpTags(context, plan)
                    refreshClips()
                    val snackRes = snackbarHostState.showSnackbar(
                        message = "Tidied ${res.mergedTagCount} tag(s) across ${res.updatedClipCount} clip(s)",
                        actionLabel = if (res.previousTagsByPath.isNotEmpty()) "Undo" else null,
                        duration = SnackbarDuration.Long
                    )
                    if (snackRes == SnackbarResult.ActionPerformed && res.previousTagsByPath.isNotEmpty()) {
                        WebClipperEngine.undoTidyUpTags(context, res.previousTagsByPath)
                        refreshClips()
                    }
                }
            }
        )
    }

    if (showDeleteConfirm) {
        ConfirmDeleteBookmarksDialog(
            selectedCount = selectedPaths.size,
            onDismiss = { showDeleteConfirm = false },
            onConfirmDelete = {
                val toDelete = trashedClips.filter { it.file.absolutePath in selectedPaths }
                selectedPaths = emptySet()
                scope.launch {
                    withContext(Dispatchers.IO) {
                        toDelete.forEach { WebClipperEngine.deleteClip(context, it) }
                    }
                    refreshClips()
                }
            }
        )
    }

    if (showEmptyTrashConfirm) {
        ConfirmEmptyTrashDialog(
            trashedCount = trashedClips.size,
            onDismiss = { showEmptyTrashConfirm = false },
            onConfirmEmpty = {
                scope.launch {
                    val removed = withContext(Dispatchers.IO) { WebClipperEngine.emptyTrash(context) }
                    Toast.makeText(context, "Removed $removed bookmark(s)", Toast.LENGTH_SHORT).show()
                    refreshClips()
                }
            }
        )
    }

    quickActionClip?.let { target ->
        BookmarkQuickActionSheet(
            clip = target,
            hasLists = settings.lists.isNotEmpty(),
            onDismiss = { quickActionClip = null },
            onToggleRead = {
                val wasRead = target.isRead
                scope.launch {
                    withContext(Dispatchers.IO) { WebClipperEngine.toggleRead(context, target.file) }
                    refreshClips()
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        if (wasRead) "Marked unread" else "Marked read",
                        duration = SnackbarDuration.Short
                    )
                }
            },
            onTogglePin = {
                scope.launch {
                    withContext(Dispatchers.IO) { WebClipperEngine.togglePin(context, target.file) }
                    refreshClips()
                }
            },
            onToggleArchive = { toggleArchiveWithUndo(target) },
            onEditTags = { quickEditTagsClip = target },
            onAssignLists = { quickAssignListsClip = target },
            onOpenBrowser = onOpenBrowser,
            onMoveToTrash = { trashWithUndo(listOf(target)) }
        )
    }

    quickEditTagsClip?.let { target ->
        EditBookmarkTagsDialog(
            initialTags = target.tags,
            onDismiss = { quickEditTagsClip = null },
            onSave = { updatedTags ->
                scope.launch {
                    withContext(Dispatchers.IO) { WebClipperEngine.updateTags(context, target.file, updatedTags) }
                    refreshClips()
                }
            }
        )
    }

    quickAssignListsClip?.let { target ->
        AssignBookmarkListsDialog(
            lists = settings.lists,
            initialSelectedIds = target.listIds.toSet(),
            onDismiss = { quickAssignListsClip = null },
            onSave = { selectedIds ->
                scope.launch {
                    withContext(Dispatchers.IO) { WebClipperEngine.setClipLists(context, target.file, selectedIds) }
                    refreshClips()
                }
            }
        )
    }
}

package com.amresalehin.emregallery.ui

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.AutoAwesomeMosaic
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.AiFeatureSlot
import com.amresalehin.emregallery.data.OkHttpDownloader
import com.amresalehin.emregallery.pkm.BookmarkList
import com.amresalehin.emregallery.pkm.BookmarkSearchMode
import com.amresalehin.emregallery.pkm.ClipHighlight
import com.amresalehin.emregallery.pkm.DuplicateClipPolicy
import com.amresalehin.emregallery.pkm.SmartBookmarkList
import com.amresalehin.emregallery.pkm.TagTidyPlan
import com.amresalehin.emregallery.pkm.WebClipRecord
import com.amresalehin.emregallery.pkm.WebClipResult
import com.amresalehin.emregallery.pkm.WebClipRule
import com.amresalehin.emregallery.pkm.WebClipRuleTrigger
import com.amresalehin.emregallery.pkm.WebClipperEngine
import com.amresalehin.emregallery.pkm.normalizeBookmarkTag
import com.amresalehin.emregallery.pkm.normalizeBookmarkTags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState

/**
 * Minimal, strictly monochrome Bookmarks & Read-It-Later hub matching Emre Gallery's design language:
 * - Unread / All / Highlights / Pinned / Videos / Failed / Archived / Trash triage
 * - Full-text article body search + clickable #tag filtering + List/Grid layout
 * - Full-screen distraction-free Reader View with rich Markdown, TTS, typography & progress
 * - Offline image caching, rule engine, browser HTML import/export, highlights digest export, and bulk actions
 */
private enum class BookmarkLayoutMode {
    LIST,
    GRID,
    MOSAIC
}

private enum class BookmarkTab {
    HOME,
    TAGS,
    BIN,
    SETTINGS
}

private data class BookmarkTagTreeNode(
    val fullPath: String,
    val name: String,
    val depth: Int,
    val totalCount: Int,
    val latestMillis: Long,
    val previewThumbnail: String?,
    val isAiOnly: Boolean,
    val hasCustom: Boolean,
    val hasAi: Boolean,
    val children: List<BookmarkTagTreeNode>
)

private fun buildBookmarkTagTree(
    clips: List<WebClipRecord>,
    sourceFilter: TagSourceFilter,
    sortOrder: String
): List<BookmarkTagTreeNode> {
    class MutableNode(
        val fullPath: String,
        val name: String,
        val depth: Int,
        var hasCustom: Boolean = false,
        var hasAi: Boolean = false
    ) {
        val directClips = LinkedHashMap<String, WebClipRecord>()
        val children = LinkedHashMap<String, MutableNode>()
    }

    val roots = LinkedHashMap<String, MutableNode>()
    fun insert(rawTag: String, clip: WebClipRecord, isAi: Boolean) {
        val clean = rawTag.trim().trimStart('#').trim('/')
        if (clean.isEmpty()) return
        val segments = clean.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return
        var currentMap = roots
        var pathAcc = ""
        segments.forEachIndexed { idx, segment ->
            pathAcc = if (pathAcc.isEmpty()) segment else "$pathAcc/$segment"
            val key = segment.lowercase(Locale.ROOT)
            val node = currentMap.getOrPut(key) {
                MutableNode(fullPath = pathAcc, name = segment, depth = idx)
            }
            if (isAi) node.hasAi = true else node.hasCustom = true
            if (idx == segments.lastIndex) {
                node.directClips[clip.file.absolutePath] = clip
            }
            currentMap = node.children
        }
    }

    clips.filterNot { it.isArchived }.forEach { clip ->
        val aiSet = clip.aiTags.map { it.trim().trimStart('#').lowercase(Locale.ROOT) }.toSet()
        clip.tags.forEach { raw ->
            val key = raw.trim().trimStart('#').lowercase(Locale.ROOT)
            val isAi = key in aiSet
            val include = when (sourceFilter) {
                TagSourceFilter.ALL -> true
                TagSourceFilter.CUSTOM -> !isAi
                TagSourceFilter.AI -> isAi
            }
            if (include) insert(raw, clip, isAi)
        }
    }

    fun sortNodes(nodes: List<BookmarkTagTreeNode>): List<BookmarkTagTreeNode> {
        val byName = compareBy<BookmarkTagTreeNode> { it.name.lowercase(Locale.ROOT) }
        val sorted = when (sortOrder) {
            "name_asc" -> nodes.sortedWith(byName)
            "name_desc" -> nodes.sortedWith(compareByDescending<BookmarkTagTreeNode> { it.name.lowercase(Locale.ROOT) })
            "newest" -> nodes.sortedWith(compareByDescending<BookmarkTagTreeNode> { it.latestMillis }.then(byName))
            "fewest_items" -> nodes.sortedWith(compareBy<BookmarkTagTreeNode> { it.totalCount }.then(byName))
            else -> nodes.sortedWith(compareByDescending<BookmarkTagTreeNode> { it.totalCount }.then(byName))
        }
        return sorted.map { if (it.children.isEmpty()) it else it.copy(children = sortNodes(it.children)) }
    }

    fun freeze(node: MutableNode): Pair<BookmarkTagTreeNode, Map<String, WebClipRecord>> {
        val allClips = LinkedHashMap(node.directClips)
        val frozenChildren = node.children.values.map { child ->
            val (frozen, childClips) = freeze(child)
            allClips.putAll(childClips)
            frozen
        }
        var latestTs = 0L
        var previewThumb: String? = null
        allClips.values.forEach { c ->
            if (c.createdMillis >= latestTs) {
                latestTs = c.createdMillis
                if (!c.thumbnailUrl.isNullOrBlank()) previewThumb = c.thumbnailUrl
            }
        }
        if (previewThumb == null) {
            previewThumb = allClips.values.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
        }
        val sortedChildren = sortNodes(frozenChildren)
        val hasCustom = node.hasCustom || sortedChildren.any { it.hasCustom }
        val hasAi = node.hasAi || sortedChildren.any { it.hasAi }
        return BookmarkTagTreeNode(
            fullPath = node.fullPath,
            name = node.name,
            depth = node.depth,
            totalCount = allClips.size,
            latestMillis = latestTs,
            previewThumbnail = previewThumb,
            isAiOnly = hasAi && !hasCustom,
            hasCustom = hasCustom,
            hasAi = hasAi,
            children = sortedChildren
        ) to allClips
    }

    return sortNodes(roots.values.map { freeze(it).first })
}

private fun filterBookmarkTagTree(nodes: List<BookmarkTagTreeNode>, query: String): List<BookmarkTagTreeNode> {
    val q = query.trim().lowercase(Locale.ROOT)
    if (q.isEmpty()) return nodes
    return nodes.mapNotNull { node ->
        val selfMatches = node.name.lowercase(Locale.ROOT).contains(q) || node.fullPath.lowercase(Locale.ROOT).contains(q)
        val matchedChildren = filterBookmarkTagTree(node.children, q)
        when {
            selfMatches -> node
            matchedChildren.isNotEmpty() -> node.copy(children = matchedChildren)
            else -> null
        }
    }
}

private fun flattenBookmarkTagTree(
    roots: List<BookmarkTagTreeNode>,
    expandedPaths: Set<String>,
    forceExpand: Boolean
): List<BookmarkTagTreeNode> {
    val out = ArrayList<BookmarkTagTreeNode>()
    fun walk(n: BookmarkTagTreeNode) {
        out += n
        if (n.children.isNotEmpty() && (forceExpand || n.fullPath in expandedPaths)) {
            n.children.forEach(::walk)
        }
    }
    roots.forEach(::walk)
    return out
}

private val BARE_DOMAIN_URL_REGEX = Regex(
    "^[a-zA-Z0-9-]+(\\.[a-zA-Z0-9-]+)*\\.[a-zA-Z]{2,24}(:\\d+)?(/.*)?$"
)

private fun extractSavableUrlOrNull(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        val afterScheme = trimmed.substringAfter("://")
        val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        return if (host.contains('.') || host.equals("localhost", ignoreCase = true)) trimmed else null
    }
    if (trimmed.startsWith("www.", ignoreCase = true) && trimmed.indexOf('.', startIndex = 4) > 4) {
        return "https://$trimmed"
    }
    if (BARE_DOMAIN_URL_REGEX.matches(trimmed)) {
        return "https://$trimmed"
    }
    return null
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
    val clipboard = LocalClipboardManager.current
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
    var activeTab by remember { mutableStateOf(BookmarkTab.HOME) }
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
    var showTagsSortMenu by remember { mutableStateOf(false) }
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
    var bookmarkSystemPromptInput by remember(settings.aiEnrichmentSystemPrompt) {
        mutableStateOf(settings.aiEnrichmentSystemPrompt)
    }
    var bookmarkPromptInput by remember(settings.aiEnrichmentPrompt) {
        mutableStateOf(settings.aiEnrichmentPrompt)
    }
    var bookmarkPromptSaveMessage by remember { mutableStateOf<String?>(null) }
    val clipsVersion by WebClipperEngine.clipsVersion.collectAsState()

    var isPullRefreshing by remember { mutableStateOf(false) }

    fun refreshClips(fromPull: Boolean = false) {
        scope.launch {
            if (fromPull) isPullRefreshing = true
            val (loaded, trashed, highlights) = withContext(Dispatchers.IO) {
                Triple(
                    WebClipperEngine.listClips(context),
                    WebClipperEngine.listTrashedClips(context),
                    WebClipperEngine.listAllHighlights(context)
                )
            }
            clips = loaded
            trashedClips = trashed
            allHighlights = highlights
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

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            WebClipperEngine.purgeExpiredTrash(context)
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

    BackHandler(
        enabled = activeReaderClip != null || isSelectionMode || isSearchFocused ||
            searchQuery.isNotEmpty() || activeTagFilter != null || showSortSheet ||
            activeTab != BookmarkTab.HOME
    ) {
        when {
            activeReaderClip != null -> {
                activeReaderClip = null
                activeReaderClipPath = null
                refreshClips()
            }
            isSelectionMode -> selectedPaths = emptySet()
            showSortSheet -> showSortSheet = false
            activeTab != BookmarkTab.HOME -> {
                activeTab = BookmarkTab.HOME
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
        val sourceClips = when (activeFilter) {
            "Archived" -> clips.filter { it.isArchived }
            "Trash" -> trashedClips
            else -> clips.filterNot { it.isArchived }
        }
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        sourceClips.forEach { clip ->
            normalizeBookmarkTags(clip.tags).forEach { tag ->
                val key = tag.lowercase(Locale.ROOT)
                val current = counts[key]
                counts[key] = (current?.first ?: tag) to ((current?.second ?: 0) + 1)
            }
        }
        counts.values.sortedWith(
            compareByDescending<Pair<String, Int>> { it.second }
                .thenBy { it.first.lowercase(Locale.ROOT) }
        )
    }

    val filterPills = remember(clips, trashedClips, allHighlights, settings.lists, settings.smartLists) {
        val activeClips = clips.filterNot { it.isArchived }
        val unreadCount = activeClips.count { !it.isRead }
        val pinnedCount = activeClips.count { it.isPinned }
        val videoCount = activeClips.count { it.isVideo }
        val noteCount = activeClips.count { it.clipType.equals("note", ignoreCase = true) }
        val imageCount = activeClips.count { it.clipType.equals("image", ignoreCase = true) }
        val pdfCount = activeClips.count { it.clipType.equals("pdf", ignoreCase = true) }
        val failedCount = activeClips.count {
            it.clipStatus.equals("failed", ignoreCase = true) ||
                it.clipStatus.equals("partial", ignoreCase = true) ||
                it.clipStatus.equals("pending", ignoreCase = true)
        }
        val archivedCount = clips.count { it.isArchived }
        buildList {
            add("All" to activeClips.size)
            if (unreadCount > 0) add("Unread" to unreadCount)
            if (allHighlights.isNotEmpty()) add("Highlights" to allHighlights.size)
            if (pinnedCount > 0) add("Pinned" to pinnedCount)
            if (noteCount > 0) add("Notes" to noteCount)
            if (imageCount > 0) add("Images" to imageCount)
            if (pdfCount > 0) add("PDFs" to pdfCount)
            if (videoCount > 0) add("Videos" to videoCount)
            if (failedCount > 0) add("Failed" to failedCount)
            settings.lists.forEach { list ->
                val targetIds = WebClipperEngine.collectListAndDescendantIds(settings.lists, list.id)
                val count = activeClips.count { c -> c.listIds.any { it in targetIds } }
                val pathLabel = WebClipperEngine.formatListDisplayPath(settings.lists, list.id)
                add("list:${list.id}|$pathLabel" to count)
            }
            settings.smartLists.forEach { smart ->
                val count = activeClips.count { WebClipperEngine.matchesSmartList(it, smart) }
                add("smart:${smart.id}|✦ ${smart.name}" to count)
            }
            if (archivedCount > 0) add("Archived" to archivedCount)
        }
    }

    // Async Keyword / Hybrid / Semantic search across metadata + article bodies + embeddings
    var displayedResults by remember { mutableStateOf<List<Pair<WebClipRecord, String?>>>(emptyList()) }
    LaunchedEffect(clips, trashedClips, searchQuery, searchMode, sortOrder, activeFilter, activeTagFilter, settings.lists, settings.smartLists) {
        if (searchQuery.isNotBlank()) {
            delay(220L)
        }
        val baseScoped = when {
            activeFilter == "All" -> clips.filterNot { it.isArchived }
            activeFilter == "Unread" -> clips.filter { !it.isRead && !it.isArchived }
            activeFilter == "Pinned" -> clips.filter { it.isPinned && !it.isArchived }
            activeFilter == "Notes" -> clips.filter { it.clipType.equals("note", ignoreCase = true) && !it.isArchived }
            activeFilter == "Images" -> clips.filter { it.clipType.equals("image", ignoreCase = true) && !it.isArchived }
            activeFilter == "PDFs" -> clips.filter { it.clipType.equals("pdf", ignoreCase = true) && !it.isArchived }
            activeFilter == "Videos" -> clips.filter { it.isVideo && !it.isArchived }
            activeFilter == "Failed" -> clips.filter {
                !it.isArchived && (
                    it.clipStatus.equals("failed", ignoreCase = true) ||
                        it.clipStatus.equals("partial", ignoreCase = true) ||
                        it.clipStatus.equals("pending", ignoreCase = true)
                    )
            }
            activeFilter == "Archived" -> clips.filter { it.isArchived }
            activeFilter == "Trash" -> trashedClips
            activeFilter.startsWith("list:") -> {
                val listId = activeFilter.removePrefix("list:").substringBefore('|')
                val targetIds = WebClipperEngine.collectListAndDescendantIds(settings.lists, listId)
                clips.filter { c -> !c.isArchived && c.listIds.any { it in targetIds } }
            }
            activeFilter.startsWith("smart:") -> {
                val smartId = activeFilter.removePrefix("smart:").substringBefore('|')
                val smart = settings.smartLists.firstOrNull { it.id == smartId }
                if (smart != null) clips.filter { WebClipperEngine.matchesSmartList(it, smart) } else emptyList()
            }
            else -> emptyList()
        }
        val tagScoped = activeTagFilter?.let { tag ->
            baseScoped.filter { clip ->
                clip.tags.any { normalizeBookmarkTag(it)?.equals(tag, ignoreCase = true) == true }
            }
        } ?: baseScoped

        val matched = withContext(Dispatchers.IO) {
            WebClipperEngine.searchClips(context, tagScoped, searchQuery, searchMode)
        }
        displayedResults = if (searchQuery.isNotBlank() && sortOrder == "Relevance") {
            matched
        } else {
            when (sortOrder) {
                "Oldest" -> matched.sortedWith(compareByDescending<Pair<WebClipRecord, String?>> { it.first.isPinned }.thenBy { it.first.createdMillis })
                "Unread First" -> matched.sortedWith(compareBy<Pair<WebClipRecord, String?>> { it.first.isRead }.thenByDescending { it.first.createdMillis })
                "Shortest Read" -> matched.sortedWith(compareBy<Pair<WebClipRecord, String?>> { it.first.readingMinutes }.thenByDescending { it.first.createdMillis })
                "Longest Read" -> matched.sortedWith(compareByDescending<Pair<WebClipRecord, String?>> { it.first.readingMinutes }.thenByDescending { it.first.createdMillis })
                "Title A–Z" -> matched.sortedWith(compareByDescending<Pair<WebClipRecord, String?>> { it.first.isPinned }.thenBy { it.first.title.lowercase() })
                else -> matched.sortedWith(compareByDescending<Pair<WebClipRecord, String?>> { it.first.isPinned }.thenByDescending { it.first.createdMillis })
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .testTag("inbox_bookmarks_screen")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Search / Multi-Select Capsule
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                if (isSelectionMode) {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { selectedPaths = emptySet() },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Cancel selection",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Text(
                                text = "${selectedPaths.size} selected",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp)
                            )
                            if (isInTrashView) {
                                IconButton(
                                    onClick = {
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
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = "Restore selected bookmarks",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { showDeleteConfirm = true },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Delete selected permanently",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = {
                                        val targets = clips.filter { it.file.absolutePath in selectedPaths }
                                        val markAsRead = targets.any { !it.isRead }
                                        selectedPaths = emptySet()
                                        scope.launch(Dispatchers.IO) {
                                            WebClipperEngine.bulkMarkRead(context, targets.map { it.file }, markAsRead)
                                        }
                                        Toast.makeText(
                                            context,
                                            if (markAsRead) "Marked ${targets.size} as read" else "Marked ${targets.size} as unread",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckBox,
                                        contentDescription = "Mark read/unread",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { showBulkTagDialog = true },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.LocalOffer,
                                        contentDescription = "Bulk add tags",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                IconButton(
                                    enabled = !isCapturingBulkScreenshots,
                                    onClick = {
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
                                    modifier = Modifier
                                        .size(38.dp)
                                        .testTag("bookmarks_bulk_screenshot_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CameraAlt,
                                        contentDescription = "Capture screenshot",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val targets = clips.filter { it.file.absolutePath in selectedPaths }
                                        selectedPaths = emptySet()
                                        scope.launch(Dispatchers.IO) {
                                            targets.forEach { WebClipperEngine.toggleArchive(context, it.file) }
                                        }
                                    },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Archive,
                                        contentDescription = "Toggle archive",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val targets = clips.filter { it.file.absolutePath in selectedPaths }
                                        selectedPaths = emptySet()
                                        trashWithUndo(targets)
                                    },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Move selected bookmarks to Trash",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("bookmarks_search_pill")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    if (isSearchFocused || searchQuery.isNotEmpty()) {
                                        searchQuery = ""
                                        isSearchFocused = false
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                    } else {
                                        onBack()
                                    }
                                },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = "Back",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            val saveUrlFromOmnibar: (String) -> Unit = { targetUrl ->
                                searchQuery = ""
                                isSearchFocused = false
                                focusManager.clearFocus()
                                keyboardController?.hide()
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

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Search or paste URL to save",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(
                                        imeAction = if (omnibarUrl != null) ImeAction.Done else ImeAction.Search
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            omnibarUrl?.let(saveUrlFromOmnibar) ?: keyboardController?.hide()
                                        },
                                        onSearch = {
                                            omnibarUrl?.let(saveUrlFromOmnibar) ?: keyboardController?.hide()
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { focusState ->
                                            isSearchFocused = focusState.isFocused
                                            if (focusState.isFocused) {
                                                clipboardUrlCandidate = extractSavableUrlOrNull(
                                                    clipboard.getText()?.text
                                                )
                                            }
                                        }
                                        .testTag("bookmarks_search_input")
                                )
                            }

                            val bookmarksVoice = rememberVoiceInputController(
                                onPartialResult = { partial -> searchQuery = partial },
                                onFinalResult = { finalText -> searchQuery = finalText },
                                onError = {}
                            )
                            IconButton(
                                onClick = bookmarksVoice.toggleListening,
                                modifier = Modifier
                                    .size(34.dp)
                                    .testTag("bookmarks_search_voice_button")
                            ) {
                                if (bookmarksVoice.isTranscribing) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(15.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = EmreMicIcon,
                                        contentDescription = if (bookmarksVoice.isListening) "Stop listening" else "Voice search",
                                        tint = if (bookmarksVoice.isListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            if (isSearchFocused || searchQuery.isNotEmpty()) {
                                if (omnibarUrl != null) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.inverseSurface,
                                        modifier = Modifier
                                            .height(30.dp)
                                            .clip(CircleShape)
                                            .clickable { saveUrlFromOmnibar(omnibarUrl) }
                                            .testTag("bookmarks_omnibar_save_btn")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier.padding(horizontal = 10.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Add,
                                                contentDescription = "Save URL bookmark",
                                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Save",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.inverseOnSurface
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(4.dp))
                                }
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Clear search",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = { showAddUrlDialog = true },
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("bookmarks_add_url_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Add,
                                        contentDescription = "Add URL bookmark",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { showSortSheet = true },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Tune,
                                        contentDescription = "View and sort",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }

                            }
                        }
                    }
                }
            }

            // One-tap clipboard link chip when focused with empty omnibar
            val copiedUrl = clipboardUrlCandidate
            if (isSearchFocused && searchQuery.isEmpty() && copiedUrl != null) {
                val displayHost = remember(copiedUrl) {
                    copiedUrl.substringAfter("://").removePrefix("www.").take(42)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                val target = copiedUrl
                                clipboardUrlCandidate = null
                                searchQuery = ""
                                isSearchFocused = false
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                scope.launch {
                                    val res = WebClipperEngine.enqueueDurableUrlClip(context, target)
                                    val msg = when (res) {
                                        is WebClipResult.Saved -> if (res.updatedExisting) "Refreshing bookmark…" else "Saved! Enriching in background…"
                                        is WebClipResult.DuplicateSkipped -> "Already bookmarked: ${res.existing.title}"
                                        is WebClipResult.Failed -> "Clip failed: ${res.message}"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    refreshClips()
                                }
                            }
                            .testTag("bookmarks_omnibar_clipboard_save_chip")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Save copied: $displayHost",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Single Triage & Active #tag Filter Row
            if (clips.isNotEmpty() || trashedClips.isNotEmpty() || activeTagFilter != null) {
                CenteredScrollablePillRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    spacing = 8.dp
                ) {
                    activeTagFilter?.takeIf { selected ->
                        tagFilterPills.none { it.first.equals(selected, ignoreCase = true) }
                    }?.let { tag ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.inverseSurface,
                            modifier = Modifier
                                .height(32.dp)
                                .clip(CircleShape)
                                .clickable { activeTagFilter = null }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.inverseOnSurface
                                )
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear tag filter",
                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                    filterPills.forEach { (label, count) ->
                        val displayLabel = if (label.contains('|')) label.substringAfter('|') else label
                        val selected = activeFilter == label
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier
                                .height(32.dp)
                                .clip(CircleShape)
                                .clickable { activeFilter = label }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = displayLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "$count",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.72f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                    tagFilterPills.forEach { (tag, count) ->
                        val selected = activeTagFilter.equals(tag, ignoreCase = true)
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier
                                .height(32.dp)
                                .clip(CircleShape)
                                .clickable { activeTagFilter = if (selected) null else tag }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = count.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.72f)
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Failed clips retry banner (monochrome neutral)
            if (activeFilter == "Failed" && displayedResults.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${displayedResults.size} failed",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                scope.launch {
                                    val queued = withContext(Dispatchers.IO) { WebClipperEngine.retryFailedClips(context) }
                                    Toast.makeText(context, "Retrying $queued clip(s)…", Toast.LENGTH_SHORT).show()
                                    refreshClips()
                                }
                            }
                        ) {
                            Text(
                                text = "Retry all",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Trash banner
            // Highlights Feed View
            val bookmarksHaptic = LocalHapticFeedback.current
            val bookmarksPullRefreshState = rememberPullToRefreshState()
            PullToRefreshBox(
                isRefreshing = isPullRefreshing,
                onRefresh = {
                    bookmarksHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    refreshClips(fromPull = true)
                },
                modifier = Modifier.fillMaxSize().weight(1f),
                state = bookmarksPullRefreshState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = bookmarksPullRefreshState,
                        isRefreshing = isPullRefreshing,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            ) {
            if (isInHighlightsView) {
                val filteredHighlights = remember(allHighlights, searchQuery) {
                    val q = searchQuery.trim().lowercase()
                    if (q.isEmpty()) allHighlights
                    else allHighlights.filter { h ->
                        "${h.text} ${h.note.orEmpty()} ${h.clipTitle} ${h.clipDomain}".lowercase().contains(q)
                    }
                }
                if (filteredHighlights.isEmpty()) {
                    EmptyBookmarksPlaceholder(title = "No highlights")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(filteredHighlights) { hl ->
                            HighlightFeedCard(
                                highlight = hl,
                                onClick = {
                                    val target = hl.clipFile?.let { f ->
                                        clips.firstOrNull { it.file.absolutePath == f.absolutePath }
                                    }
                                    if (target != null) { activeReaderClip = target; activeReaderClipPath = target.file.absolutePath }
                                }
                            )
                        }
                    }
                }
            } else if (displayedResults.isEmpty()) {
                EmptyBookmarksPlaceholder(
                    title = if (searchQuery.isBlank()) "No bookmarks" else "No results"
                )
            } else if (layoutMode == BookmarkLayoutMode.LIST) {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("bookmarks_grid")
                ) {
                    items(displayedResults, key = { it.first.file.absolutePath }) { (clip, matchSnippet) ->
                        val isSelected = clip.file.absolutePath in selectedPaths
                        WebClipBookmarkListRow(
                            clip = clip,
                            matchSnippet = matchSnippet,
                            isSelected = isSelected,
                            onTagClick = { tag -> activeTagFilter = normalizeBookmarkTag(tag) ?: tag.trim().trimStart('#') },
                            onClick = {
                                if (isSelectionMode) {
                                    selectedPaths = if (isSelected) selectedPaths - clip.file.absolutePath
                                    else selectedPaths + clip.file.absolutePath
                                } else {
                                    activeReaderClip = clip; activeReaderClipPath = clip.file.absolutePath
                                }
                            },
                            onLongClick = {
                                selectedPaths = if (isSelected) selectedPaths - clip.file.absolutePath
                                else selectedPaths + clip.file.absolutePath
                            }
                        )
                    }
                }
            } else if (layoutMode == BookmarkLayoutMode.GRID) {
                // Paired rows with IntrinsicSize.Max ensure both cards in every 2-column row
                // match in total outline height regardless of title, snippet, or tag length.
                val gridRows = remember(displayedResults) { displayedResults.chunked(2) }
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("bookmarks_grid")
                ) {
                    items(
                        items = gridRows,
                        key = { row -> row.joinToString("|") { it.first.file.absolutePath } }
                    ) { rowItems ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { (clip, matchSnippet) ->
                                val isSelected = clip.file.absolutePath in selectedPaths
                                WebClipBookmarkCard(
                                    clip = clip,
                                    matchSnippet = matchSnippet,
                                    isSelected = isSelected,
                                    onTagClick = { tag -> activeTagFilter = normalizeBookmarkTag(tag) ?: tag.trim().trimStart('#') },
                                    onClick = {
                                        if (isSelectionMode) {
                                            selectedPaths = if (isSelected) selectedPaths - clip.file.absolutePath
                                            else selectedPaths + clip.file.absolutePath
                                        } else {
                                            activeReaderClip = clip; activeReaderClipPath = clip.file.absolutePath
                                        }
                                    },
                                    onLongClick = {
                                        selectedPaths = if (isSelected) selectedPaths - clip.file.absolutePath
                                        else selectedPaths + clip.file.absolutePath
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            }
                            if (rowItems.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                // Pre-probe local cached thumbnail bounds off-thread so Mosaic lays out without reflow.
                LaunchedEffect(displayedResults) {
                    val localThumbs = displayedResults.mapNotNull { (clip, _) ->
                        val url = clip.thumbnailUrl
                        if (url != null && url.startsWith("/") && url !in thumbnailAspectRatios) url else null
                    }
                    if (localThumbs.isNotEmpty()) {
                        val decoded = withContext(Dispatchers.IO) {
                            buildMap<String, Float> {
                                localThumbs.forEach { path ->
                                    runCatching {
                                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                        BitmapFactory.decodeFile(path, opts)
                                        if (opts.outWidth > 0 && opts.outHeight > 0) {
                                            put(path, (opts.outWidth.toFloat() / opts.outHeight.toFloat()).coerceIn(0.55f, 2.2f))
                                        }
                                    }
                                }
                            }
                        }
                        thumbnailAspectRatios.putAll(decoded)
                    }
                }

                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalItemSpacing = 10.dp,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("bookmarks_grid")
                ) {
                    staggeredItems(displayedResults, key = { it.first.file.absolutePath }) { (clip, matchSnippet) ->
                        val isSelected = clip.file.absolutePath in selectedPaths
                        val thumbKey = clip.thumbnailUrl
                        val resolvedAspect = thumbKey?.let { thumbnailAspectRatios[it] } ?: 1.5f
                        WebClipBookmarkCard(
                            clip = clip,
                            matchSnippet = matchSnippet,
                            isSelected = isSelected,
                            preserveImageAspect = true,
                            imageAspectRatio = resolvedAspect,
                            onImageAspectResolved = { ratio ->
                                if (thumbKey != null && thumbKey !in thumbnailAspectRatios) {
                                    thumbnailAspectRatios[thumbKey] = ratio.coerceIn(0.55f, 2.2f)
                                }
                            },
                            onTagClick = { tag -> activeTagFilter = normalizeBookmarkTag(tag) ?: tag.trim().trimStart('#') },
                            onClick = {
                                if (isSelectionMode) {
                                    selectedPaths = if (isSelected) selectedPaths - clip.file.absolutePath
                                    else selectedPaths + clip.file.absolutePath
                                } else {
                                    activeReaderClip = clip; activeReaderClipPath = clip.file.absolutePath
                                }
                            },
                            onLongClick = {
                                selectedPaths = if (isSelected) selectedPaths - clip.file.absolutePath
                                else selectedPaths + clip.file.absolutePath
                            }
                        )
                    }
                }
            }
            }
        }

        // Dedicated Tags Tab Screen (aligned with Main Gallery TagTreeScreen)
        if (activeTab == BookmarkTab.TAGS && activeReaderClip == null) {
            val tagTreeRoots = remember(clips, tagsSourceFilter, tagsSortOrder) {
                buildBookmarkTagTree(clips, tagsSourceFilter, tagsSortOrder)
            }
            val filteredRoots = remember(tagTreeRoots, tagsTabSearchQuery) {
                filterBookmarkTagTree(tagTreeRoots, tagsTabSearchQuery)
            }
            val allBranchPaths = remember(filteredRoots) {
                val out = LinkedHashSet<String>()
                fun walk(nodes: List<BookmarkTagTreeNode>) {
                    nodes.forEach { n ->
                        if (n.children.isNotEmpty()) {
                            out += n.fullPath
                            walk(n.children)
                        }
                    }
                }
                walk(filteredRoots)
                out
            }
            val forceExpand = tagsTabSearchQuery.isNotBlank()
            val flatNodes = remember(filteredRoots, expandedBookmarkTagPaths, forceExpand) {
                flattenBookmarkTagTree(filteredRoots, expandedBookmarkTagPaths, forceExpand)
            }
            val allExpanded = allBranchPaths.isNotEmpty() && expandedBookmarkTagPaths.containsAll(allBranchPaths)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .testTag("bookmarks_tags_screen")
            ) {
                // Top Search + Controls Pill
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .height(52.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                if (tagsTabSearchQuery.isNotEmpty()) {
                                    tagsTabSearchQuery = ""
                                } else {
                                    activeTab = BookmarkTab.HOME
                                }
                            },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (tagsTabSearchQuery.isEmpty()) {
                                Text(
                                    text = "Search tags (${flatNodes.size})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = tagsTabSearchQuery,
                                onValueChange = { tagsTabSearchQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (tagsTabSearchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { tagsTabSearchQuery = "" },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else {
                            IconButton(
                                onClick = { tagsGridMode = !tagsGridMode },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = if (tagsGridMode) Icons.Filled.ViewAgenda else Icons.Filled.GridView,
                                    contentDescription = if (tagsGridMode) "List view" else "Grid view",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { showTagsSortMenu = true },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Tune,
                                        contentDescription = "Sort tags",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showTagsSortMenu,
                                    onDismissRequest = { showTagsSortMenu = false }
                                ) {
                                    listOf(
                                        "most_items" to "Most items",
                                        "fewest_items" to "Fewest items",
                                        "name_asc" to "Name A–Z",
                                        "name_desc" to "Name Z–A",
                                        "newest" to "Newest"
                                    ).forEach { (key, label) ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = label,
                                                    fontWeight = if (tagsSortOrder == key) FontWeight.SemiBold else FontWeight.Normal
                                                )
                                            },
                                            trailingIcon = if (tagsSortOrder == key) {
                                                { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                            } else null,
                                            onClick = {
                                                tagsSortOrder = key
                                                showTagsSortMenu = false
                                            }
                                        )
                                    }
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text("Tidy tags") },
                                        onClick = {
                                            showTagsSortMenu = false
                                            scope.launch {
                                                val plan = WebClipperEngine.previewTidyUpTags(context)
                                                if (plan.affectedClipCount == 0 && plan.merges.isEmpty()) {
                                                    Toast.makeText(context, "All tags are already tidy", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    pendingTidyPlan = plan
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Source Filter Pills (All / Custom / AI) + Expand/Collapse All (matches TagTreeScreen)
                CenteredScrollablePillRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    spacing = 8.dp
                ) {
                    TagSourceFilter.entries.forEach { filter ->
                        val selected = tagsSourceFilter == filter
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier
                                .height(32.dp)
                                .clip(CircleShape)
                                .clickable { tagsSourceFilter = filter }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (filter == TagSourceFilter.AI) {
                                    Icon(
                                        imageVector = Icons.Outlined.AutoAwesome,
                                        contentDescription = null,
                                        tint = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Text(
                                    text = filter.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                    if (allBranchPaths.isNotEmpty()) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .height(32.dp)
                                .clip(CircleShape)
                                .clickable {
                                    expandedBookmarkTagPaths = if (allExpanded) emptySet() else allBranchPaths
                                }
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (allExpanded) "Collapse all" else "Expand all",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (flatNodes.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = 104.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (tagsTabSearchQuery.isNotBlank()) "No matching tags" else "No tags",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (tagsGridMode) {
                    val tagsGridHaptic = LocalHapticFeedback.current
                    val tagsGridPullState = rememberPullToRefreshState()
                    PullToRefreshBox(
                        isRefreshing = isPullRefreshing,
                        onRefresh = {
                            tagsGridHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            refreshClips(fromPull = true)
                        },
                        modifier = Modifier.fillMaxSize().weight(1f),
                        state = tagsGridPullState,
                        indicator = {
                            PullToRefreshDefaults.Indicator(
                                state = tagsGridPullState,
                                isRefreshing = isPullRefreshing,
                                modifier = Modifier.align(Alignment.TopCenter)
                            )
                        }
                    ) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        gridItems(flatNodes, key = { "btag_grid_${it.fullPath.lowercase(Locale.ROOT)}" }) { node ->
                            val isActive = activeTagFilter.equals(node.fullPath, ignoreCase = true)
                            val tagHaptic = LocalHapticFeedback.current
                            var nodeMenuExpanded by remember { mutableStateOf(false) }
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = if (isActive) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .combinedClickable(
                                        onClick = {
                                            activeTagFilter = if (isActive) null else node.fullPath
                                            if (activeFilter == "Highlights") activeFilter = "All"
                                            activeTab = BookmarkTab.HOME
                                        },
                                        onLongClick = {
                                            tagHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            nodeMenuExpanded = true
                                        }
                                    )
                            ) {
                                Column {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(92.dp)
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (!node.previewThumbnail.isNullOrBlank()) {
                                            val model = if (node.previewThumbnail.startsWith("/")) File(node.previewThumbnail) else node.previewThumbnail
                                            AsyncImage(
                                                model = buildBookmarkThumbRequest(context, model, null),
                                                contentDescription = node.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Icon(
                                                imageVector = if (node.isAiOnly) Icons.Outlined.AutoAwesome else Icons.Filled.LocalOffer,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(26.dp)
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(4.dp)
                                        ) {
                                            IconButton(
                                                onClick = { nodeMenuExpanded = true },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.MoreVert,
                                                    contentDescription = "Tag options",
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = nodeMenuExpanded,
                                                onDismissRequest = { nodeMenuExpanded = false }
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text("Rename") },
                                                    leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                                    onClick = {
                                                        nodeMenuExpanded = false
                                                        tagToRename = node.fullPath
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                                    leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                                    onClick = {
                                                        nodeMenuExpanded = false
                                                        tagToDelete = node.fullPath
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = node.fullPath,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "${node.totalCount}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }
                } else {
                    val tagsListHaptic = LocalHapticFeedback.current
                    val tagsListPullState = rememberPullToRefreshState()
                    PullToRefreshBox(
                        isRefreshing = isPullRefreshing,
                        onRefresh = {
                            tagsListHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            refreshClips(fromPull = true)
                        },
                        modifier = Modifier.fillMaxSize().weight(1f),
                        state = tagsListPullState,
                        indicator = {
                            PullToRefreshDefaults.Indicator(
                                state = tagsListPullState,
                                isRefreshing = isPullRefreshing,
                                modifier = Modifier.align(Alignment.TopCenter)
                            )
                        }
                    ) {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(flatNodes, key = { "btag_list_${it.fullPath.lowercase(Locale.ROOT)}" }) { node ->
                            val isActive = activeTagFilter.equals(node.fullPath, ignoreCase = true)
                            val isExpanded = forceExpand || node.fullPath in expandedBookmarkTagPaths
                            val tagHaptic = LocalHapticFeedback.current
                            var nodeMenuExpanded by remember { mutableStateOf(false) }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (isActive) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = (node.depth * 18).dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .combinedClickable(
                                        onClick = {
                                            activeTagFilter = if (isActive) null else node.fullPath
                                            if (activeFilter == "Highlights") activeFilter = "All"
                                            activeTab = BookmarkTab.HOME
                                        },
                                        onLongClick = {
                                            tagHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            nodeMenuExpanded = true
                                        }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (node.children.isNotEmpty()) {
                                        IconButton(
                                            onClick = {
                                                expandedBookmarkTagPaths = if (node.fullPath in expandedBookmarkTagPaths) {
                                                    expandedBookmarkTagPaths - node.fullPath
                                                } else {
                                                    expandedBookmarkTagPaths + node.fullPath
                                                }
                                            },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isExpanded) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowRight,
                                                contentDescription = if (isExpanded) "Collapse" else "Expand",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            if (!node.previewThumbnail.isNullOrBlank()) {
                                                val model = if (node.previewThumbnail.startsWith("/")) File(node.previewThumbnail) else node.previewThumbnail
                                                AsyncImage(
                                                    model = buildBookmarkThumbRequest(context, model, null),
                                                    contentDescription = node.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = if (node.isAiOnly) Icons.Outlined.AutoAwesome else Icons.Filled.LocalOffer,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Text(
                                                text = node.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (node.isAiOnly) {
                                                Icon(
                                                    imageVector = Icons.Outlined.AutoAwesome,
                                                    contentDescription = "AI tag",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                        }
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                                    ) {
                                        Text(
                                            text = "${node.totalCount}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                    Box {
                                        IconButton(
                                            onClick = { nodeMenuExpanded = true },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.MoreVert,
                                                contentDescription = "Tag options",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = nodeMenuExpanded,
                                            onDismissRequest = { nodeMenuExpanded = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("Rename") },
                                                leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                                onClick = {
                                                    nodeMenuExpanded = false
                                                    tagToRename = node.fullPath
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                                leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                                onClick = {
                                                    nodeMenuExpanded = false
                                                    tagToDelete = node.fullPath
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }
        }

        // Dedicated Bin Tab Screen
        if (activeTab == BookmarkTab.BIN && activeReaderClip == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .testTag("bookmarks_bin_screen")
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .height(52.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { activeTab = BookmarkTab.HOME },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = if (trashedClips.isEmpty()) "Bin" else "Bin (${trashedClips.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp)
                        )
                        if (trashedClips.isNotEmpty()) {
                            TextButton(onClick = { showEmptyTrashConfirm = true }) {
                                Text(
                                    text = "Empty",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }

                if (trashedClips.isEmpty()) {
                    EmptyBookmarksPlaceholder(title = "Bin is empty")
                } else {
                    val binHaptic = LocalHapticFeedback.current
                    val binPullState = rememberPullToRefreshState()
                    PullToRefreshBox(
                        isRefreshing = isPullRefreshing,
                        onRefresh = {
                            binHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            refreshClips(fromPull = true)
                        },
                        modifier = Modifier.fillMaxSize().weight(1f),
                        state = binPullState,
                        indicator = {
                            PullToRefreshDefaults.Indicator(
                                state = binPullState,
                                isRefreshing = isPullRefreshing,
                                modifier = Modifier.align(Alignment.TopCenter)
                            )
                        }
                    ) {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(trashedClips, key = { it.file.absolutePath }) { clip ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable {
                                        activeReaderClip = clip
                                        activeReaderClipPath = clip.file.absolutePath
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = clip.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = clip.siteName?.takeIf { it.isNotBlank() } ?: clip.domain,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                withContext(Dispatchers.IO) { WebClipperEngine.restoreFromTrash(context, clip.file) }
                                                Toast.makeText(context, "Restored", Toast.LENGTH_SHORT).show()
                                                refreshClips()
                                            }
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Refresh,
                                            contentDescription = "Restore",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                withContext(Dispatchers.IO) { WebClipperEngine.deleteClip(context, clip) }
                                                Toast.makeText(context, "Deleted", Toast.LENGTH_SHORT).show()
                                                refreshClips()
                                            }
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Delete,
                                            contentDescription = "Delete forever",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }
        }

        // Dedicated Settings Tab Screen (full inline Web Clipper settings)
        if (activeTab == BookmarkTab.SETTINGS && activeReaderClip == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .testTag("bookmarks_settings_screen")
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .height(52.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { activeTab = BookmarkTab.HOME },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = "Bookmark Settings",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .padding(bottom = 104.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                // 0. Search Mode (full-width outlined pill)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("Search Mode")
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .testTag("bookmarks_settings_search_mode_pill")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BookmarkSearchMode.entries.forEach { mode ->
                                val selected = settings.searchMode == mode
                                Surface(
                                    shape = CircleShape,
                                    color = if (selected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                                    onClick = {
                                        WebClipperEngine.updateSettings(context) { it.copy(searchMode = mode) }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .testTag("bookmarks_settings_search_mode_${mode.key}")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = mode.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 1. Duplicate URL Policy
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("Duplicate URLs")
                    DuplicateClipPolicy.entries.forEach { policy ->
                        val selected = settings.duplicatePolicy == policy
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            onClick = {
                                WebClipperEngine.updateSettings(context) { it.copy(duplicatePolicy = policy) }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = {
                                        WebClipperEngine.updateSettings(context) { it.copy(duplicatePolicy = policy) }
                                    }
                                )
                                Text(
                                    text = policy.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // Bookmark-specific AI provider and enrichment controls.
                AiFeatureProviderSelector(
                    slot = AiFeatureSlot.BOOKMARKS,
                    configuredProviders = configuredAiProviders,
                    assignedProviderId = aiFeatureAssignments[AiFeatureSlot.BOOKMARKS],
                    defaultProvider = defaultAiProvider,
                    prefs = aiPreferences
                )

                // 2. Offline & Reading Workflow Toggles (grouped card)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("Capture & Reading")
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SettingsToggleRow(
                                title = "Cache images offline",
                                checked = settings.downloadImagesOffline,
                                onCheckedChange = { enabled ->
                                    WebClipperEngine.updateSettings(context) { it.copy(downloadImagesOffline = enabled) }
                                }
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                            )
                            SettingsToggleRow(
                                title = "Auto-archive when read",
                                checked = settings.autoArchiveOnRead,
                                onCheckedChange = { enabled ->
                                    WebClipperEngine.updateSettings(context) { it.copy(autoArchiveOnRead = enabled) }
                                }
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                            )
                            SettingsToggleRow(
                                title = "Offline archive (.mht)",
                                checked = settings.saveOfflineArchive,
                                onCheckedChange = { enabled ->
                                    WebClipperEngine.updateSettings(context) { it.copy(saveOfflineArchive = enabled) }
                                }
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                            )
                            SettingsToggleRow(
                                title = "Auto AI enrichment",
                                checked = settings.autoAiEnrichment,
                                onCheckedChange = { enabled ->
                                    WebClipperEngine.updateSettings(context) { it.copy(autoAiEnrichment = enabled) }
                                }
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                            )
                            SettingsToggleRow(
                                title = "Include existing tags",
                                checked = settings.aiEnrichmentIncludeExistingTags,
                                onCheckedChange = { enabled ->
                                    WebClipperEngine.updateSettings(context) {
                                        it.copy(aiEnrichmentIncludeExistingTags = enabled)
                                    }
                                }
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                            )
                            SettingsToggleRow(
                                title = "Use in-app browser cookies",
                                checked = settings.useBrowserCookies,
                                onCheckedChange = { enabled ->
                                    WebClipperEngine.updateSettings(context) { it.copy(useBrowserCookies = enabled) }
                                }
                            )
                        }
                    }
                }

                SettingsSectionHeader("AI Request Tuning")
                BookmarkAiTuningControls(
                    settings = settings,
                    onSettingsChange = { update ->
                        WebClipperEngine.updateSettings(context, update)
                    }
                )

                // 3. Bookmark Enhancement Prompt
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("AI Enhancement Prompt")
                    OutlinedTextField(
                        value = bookmarkSystemPromptInput,
                        onValueChange = {
                            bookmarkSystemPromptInput = it
                            bookmarkPromptSaveMessage = null
                        },
                        label = { Text("System prompt") },
                        minLines = 2,
                        maxLines = 6,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bookmark_ai_enrichment_system_prompt_input")
                    )
                    OutlinedTextField(
                        value = bookmarkPromptInput,
                        onValueChange = {
                            bookmarkPromptInput = it
                            bookmarkPromptSaveMessage = null
                        },
                        label = { Text("User prompt template") },
                        minLines = 4,
                        maxLines = 10,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bookmark_ai_enrichment_prompt_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TextButton(
                            onClick = {
                                keyboardController?.hide()
                                WebClipperEngine.updateSettings(context) {
                                    it.copy(
                                        aiEnrichmentSystemPrompt = com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT,
                                        aiEnrichmentPrompt = com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                                    )
                                }
                                bookmarkSystemPromptInput = com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                                bookmarkPromptInput = com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                                bookmarkPromptSaveMessage = "Default restored"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("bookmark_ai_enrichment_prompt_reset")
                        ) { Text("Reset") }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                val savedSystem = bookmarkSystemPromptInput.trim().ifBlank {
                                    com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                                }
                                val saved = bookmarkPromptInput.trim().ifBlank {
                                    com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                                }
                                WebClipperEngine.updateSettings(context) {
                                    it.copy(
                                        aiEnrichmentSystemPrompt = savedSystem,
                                        aiEnrichmentPrompt = saved
                                    )
                                }
                                bookmarkSystemPromptInput = savedSystem
                                bookmarkPromptInput = saved
                                bookmarkPromptSaveMessage = "Saved"
                            },
                            enabled = bookmarkPromptInput.trim() != settings.aiEnrichmentPrompt.trim() ||
                                bookmarkSystemPromptInput.trim() != settings.aiEnrichmentSystemPrompt.trim(),
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("bookmark_ai_enrichment_prompt_save")
                        ) { Text("Save") }
                    }
                    bookmarkPromptSaveMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("bookmark_ai_enrichment_prompt_feedback")
                        )
                    }
                    val (_, defaultSheetPreviewUser) = remember(settings, bookmarkSystemPromptInput, bookmarkPromptInput) {
                        WebClipperEngine.previewAiEnrichmentRequest(
                            settings = settings,
                            systemPromptOverride = bookmarkSystemPromptInput,
                            userPromptOverride = bookmarkPromptInput,
                            finalPromptOverride = ""
                        )
                    }
                    val (previewSys, previewUser) = remember(settings, bookmarkSystemPromptInput, bookmarkPromptInput) {
                        WebClipperEngine.previewAiEnrichmentRequest(
                            settings = settings,
                            systemPromptOverride = bookmarkSystemPromptInput,
                            userPromptOverride = bookmarkPromptInput
                        )
                    }
                    AiExactPromptPreviewCard(
                        title = "Prompt Preview",
                        systemPromptText = previewSys,
                        promptLabel = "Final user prompt",
                        promptText = previewUser,
                        isCustomOverride = settings.aiEnrichmentFinalPromptOverride.isNotBlank(),
                        onSave = { sys, finalPrompt ->
                            val savedSystem = sys?.trim().orEmpty().ifBlank {
                                com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                            }
                            val trimmedFinal = finalPrompt.trim()
                            val overrideToSave = if (trimmedFinal == defaultSheetPreviewUser.trim()) "" else trimmedFinal
                            WebClipperEngine.updateSettings(context) {
                                it.copy(
                                    aiEnrichmentSystemPrompt = savedSystem,
                                    aiEnrichmentFinalPromptOverride = overrideToSave
                                )
                            }
                            bookmarkSystemPromptInput = savedSystem
                        },
                        onReset = {
                            WebClipperEngine.updateSettings(context) {
                                it.copy(
                                    aiEnrichmentSystemPrompt = com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT,
                                    aiEnrichmentFinalPromptOverride = ""
                                )
                            }
                            bookmarkSystemPromptInput = com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                        },
                        testTag = "bookmark_sheet_exact_prompt_preview"
                    )
                }

                // 4a. Lists (including Nested Lists)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            SettingsSectionHeader("Lists (${settings.lists.size})")
                        }
                        TextButton(onClick = { editingList = null; showAddListDialog = true }) {
                            Text("Add list", color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    settings.lists.forEach { list ->
                        val displayPath = WebClipperEngine.formatListDisplayPath(settings.lists, list.id)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = displayPath,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        editingList = list
                                        showAddListDialog = true
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Edit,
                                        contentDescription = "Edit list",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) { WebClipperEngine.deleteList(context, list.id) }
                                            refreshClips()
                                        }
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Delete list",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 4b. Smart Lists
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            SettingsSectionHeader("Smart Lists (${settings.smartLists.size})")
                        }
                        TextButton(onClick = { editingSmartList = null; showAddSmartListDialog = true }) {
                            Text("Add smart list", color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    settings.smartLists.forEach { smart ->
                        val criteria = buildList {
                            if (smart.query.isNotBlank()) add("\"${smart.query}\"")
                            
                            smart.tag?.let { add(it) }
                            smart.clipType?.let { add(it.uppercase(Locale.ROOT)) }
                            if (smart.unreadOnly) add("Unread")
                            if (smart.pinnedOnly) add("Pinned")
                            smart.maxReadingMinutes?.let { add("≤${it}m") }
                        }.joinToString(" • ")
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "✦ ${smart.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (criteria.isNotBlank()) {
                                        Text(
                                            text = criteria,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        editingSmartList = smart
                                        showAddSmartListDialog = true
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Edit,
                                        contentDescription = "Edit smart list",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { WebClipperEngine.deleteSmartList(context, smart.id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Delete smart list",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 4c. Auto-Rules
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            SettingsSectionHeader("Auto-Rules (${settings.rules.size})")
                        }
                        TextButton(onClick = { editingRule = null; showAddRuleDialog = true }) {
                            Text("Add rule", color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    settings.rules.forEach { rule ->
                        val conditions = buildList {
                            add(rule.trigger.label)
                            if (rule.urlContains.isNotBlank()) add("URL: ${rule.urlContains}")
                            if (rule.titleContains.isNotBlank()) add("Title: ${rule.titleContains}")
                            if (rule.hasTag.isNotBlank()) add(rule.hasTag)
                            rule.clipTypeFilter?.let { add(it.uppercase(Locale.ROOT)) }
                        }.joinToString(" · ")
                        val listName = rule.addToListId?.let { id ->
                            WebClipperEngine.formatListDisplayPath(settings.lists, id).takeIf { it.isNotBlank() }
                        }
                        val actions = buildList {
                            
                            if (rule.addTags.isNotEmpty()) add(rule.addTags.joinToString(" "))
                            listName?.let { add("List: $it") }
                            if (rule.autoPin) add("Pin")
                            if (rule.autoArchive) add("Archive")
                            if (rule.saveOfflineArchive) add("Offline MHT")
                        }.joinToString(" • ")
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = conditions,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (actions.isNotBlank()) {
                                        Text(
                                            text = actions,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        editingRule = rule
                                        showAddRuleDialog = true
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Edit,
                                        contentDescription = "Edit rule",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { WebClipperEngine.deleteRule(context, rule.id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Delete rule",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 5. Library Tools
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("Library Tools")
                    LibraryToolCard(
                        title = "Import Bookmarks (.html)",
                        onClick = {
                            bookmarkImportLauncher.launch(arrayOf("text/html", "application/xhtml+xml", "*/*"))
                        }
                    )
                    LibraryToolCard(
                        title = "Export Highlights (.md)",
                        onClick = {
                            scope.launch {
                                val file = WebClipperEngine.exportHighlightsMarkdown(context)
                                Toast.makeText(context, "Saved ${file.name}", Toast.LENGTH_LONG).show()
                            }
                        }
                    )
                    LibraryToolCard(
                        title = "Tidy Up Tags",
                        onClick = {
                            scope.launch {
                                val plan = WebClipperEngine.previewTidyUpTags(context)
                                if (plan.affectedClipCount == 0 && plan.merges.isEmpty()) {
                                    Toast.makeText(context, "All tags are already tidy", Toast.LENGTH_SHORT).show()
                                } else {
                                    pendingTidyPlan = plan
                                }
                            }
                        }
                    )
                    LibraryToolCard(
                        title = "Retry failed clips",
                        onClick = {
                            scope.launch {
                                val queued = withContext(Dispatchers.IO) { WebClipperEngine.retryFailedClips(context) }
                                Toast.makeText(context, "Retrying $queued clip(s)…", Toast.LENGTH_SHORT).show()
                                refreshClips()
                            }
                        }
                    )
                    LibraryToolCard(
                        title = "Export Bookmarks (.html)",
                        onClick = {
                            scope.launch {
                                val file = WebClipperEngine.exportNetscapeBookmarksHtml(context)
                                Toast.makeText(context, "Exported ${file.name}", Toast.LENGTH_LONG).show()
                            }
                        }
                    )
                }
                }
            }
        }

        // Floating Bottom Navigation Bar (Home, Tags, Bin, Settings)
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

        // Card-Stack Detail View + Swipe-Up Full-Screen Reader Overlay
        activeReaderClip?.let { clip ->
            val clipIsTrashed = trashedClips.any { it.file.absolutePath == clip.file.absolutePath }
            BookmarkStackDetailOverlay(
                clip = clip,
                isTrashed = clipIsTrashed,
                onDismiss = {
                    activeReaderClip = null
                    activeReaderClipPath = null
                    refreshClips()
                },
                onOpenBrowser = onOpenBrowser,
                onOpenMedia = if (onOpenMediaWithList != null || onOpenMediaItem != null) {
                    { uri, allUris ->
                        if (onOpenMediaWithList != null) {
                            onOpenMediaWithList(uri, allUris)
                        } else {
                            onOpenMediaItem?.invoke(uri)
                        }
                    }
                } else {
                    null
                },
                onTagClick = { tag ->
                    activeTagFilter = normalizeBookmarkTag(tag) ?: tag.trim().trimStart('#')
                    if (activeFilter == "Highlights") activeFilter = "All"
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
                        Toast.makeText(context, "Bookmark restored", Toast.LENGTH_SHORT).show()
                        refreshClips()
                    }
                },
                onDeleteForever = { target ->
                    activeReaderClip = null
                    activeReaderClipPath = null
                    scope.launch {
                        withContext(Dispatchers.IO) { WebClipperEngine.deleteClip(context, target) }
                        Toast.makeText(context, "Deleted permanently", Toast.LENGTH_SHORT).show()
                        refreshClips()
                    }
                }
            )
        }
    }

    // Multi-Type Add Bookmark Dialog (URL / Note / Image OCR / PDF)
    if (showAddUrlDialog) {
        val clipboardCandidate = remember {
            clipboard.getText()?.text?.trim()?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            }.orEmpty()
        }
        var captureTab by remember { mutableStateOf("URL") }
        var urlInput by remember { mutableStateOf(clipboardCandidate) }
        var noteTitleInput by remember { mutableStateOf("") }
        var noteBodyInput by remember { mutableStateOf("") }
        var noteTagsInput by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAddUrlDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Text(
                    text = "Add Bookmark",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CenteredScrollablePillRow(
                        modifier = Modifier.fillMaxWidth(),
                        spacing = 6.dp
                    ) {
                        listOf("URL", "Note", "Image", "PDF").forEach { tab ->
                            val selected = captureTab == tab
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { captureTab = tab }
                            ) {
                                Text(
                                    text = tab,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                    when (captureTab) {
                        "URL" -> {
                            OutlinedTextField(
                                value = urlInput,
                                onValueChange = { urlInput = it },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                placeholder = { Text("https://") },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        "Note" -> {
                            OutlinedTextField(
                                value = noteTitleInput,
                                onValueChange = { noteTitleInput = it },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                label = { Text("Title") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = noteBodyInput,
                                onValueChange = { noteBodyInput = it },
                                minLines = 3,
                                maxLines = 6,
                                shape = RoundedCornerShape(14.dp),
                                label = { Text("Note") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = noteTagsInput,
                                onValueChange = { noteTagsInput = it },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                label = { Text("Tags") },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        "Image" -> {
                            Button(
                                onClick = {
                                    showAddUrlDialog = false
                                    imageBookmarkLauncher.launch("image/*")
                                },
                                shape = RoundedCornerShape(20.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Pick Image (OCR)") }
                        }
                        "PDF" -> {
                            Button(
                                onClick = {
                                    showAddUrlDialog = false
                                    pdfBookmarkLauncher.launch("application/pdf")
                                },
                                shape = RoundedCornerShape(20.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Pick PDF") }
                        }
                    }
                }
            },
            confirmButton = {
                if (captureTab == "URL") {
                    TextButton(
                        enabled = urlInput.trim().startsWith("http", ignoreCase = true),
                        onClick = {
                            val target = urlInput.trim()
                            showAddUrlDialog = false
                            scope.launch {
                                val res = WebClipperEngine.enqueueDurableUrlClip(context, target)
                                val msg = when (res) {
                                    is WebClipResult.Saved -> if (res.updatedExisting) "Refreshing bookmark…" else "Saved! Enriching in background…"
                                    is WebClipResult.DuplicateSkipped -> "Already bookmarked: ${res.existing.title}"
                                    is WebClipResult.Failed -> "Clip failed: ${res.message}"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                refreshClips()
                            }
                        }
                    ) { Text("Clip", fontWeight = FontWeight.SemiBold) }
                } else if (captureTab == "Note") {
                    TextButton(
                        enabled = noteBodyInput.isNotBlank(),
                        onClick = {
                            val t = noteTitleInput.trim().ifEmpty { null }
                            val b = noteBodyInput.trim()
                            val tags = noteTagsInput.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                            showAddUrlDialog = false
                            scope.launch {
                                val res = WebClipperEngine.saveQuickNoteBookmark(context, t, b, tags)
                                val msg = when (res) {
                                    is WebClipResult.Saved -> "Saved note"
                                    is WebClipResult.DuplicateSkipped -> "Already saved"
                                    is WebClipResult.Failed -> "Save failed: ${res.message}"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                refreshClips()
                            }
                        }
                    ) { Text("Save", fontWeight = FontWeight.SemiBold) }
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddUrlDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Bulk Add Tags Dialog
    if (showBulkTagDialog) {
        var bulkTagsInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBulkTagDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Text(
                    text = "Tag ${selectedPaths.size} Bookmarks",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                OutlinedTextField(
                    value = bulkTagsInput,
                    onValueChange = { bulkTagsInput = it },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("Tags") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = bulkTagsInput.isNotBlank(),
                    onClick = {
                        val tags = bulkTagsInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        val targets = clips.filter { it.file.absolutePath in selectedPaths }.map { it.file }
                        showBulkTagDialog = false
                        selectedPaths = emptySet()
                        scope.launch(Dispatchers.IO) {
                            WebClipperEngine.bulkAddTags(context, targets, tags)
                        }
                        Toast.makeText(context, "Tagged ${targets.size} bookmark(s)", Toast.LENGTH_SHORT).show()
                    }
                ) { Text("Apply", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showBulkTagDialog = false }) { Text("Cancel") }
            }
        )
    }

    // View & Sort Bottom Sheet
    if (showSortSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSortSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "View & Sort",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                // Layout toggle
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Layout",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            Triple(BookmarkLayoutMode.LIST, "List", Icons.Filled.ViewAgenda),
                            Triple(BookmarkLayoutMode.GRID, "Grid", Icons.Filled.GridView),
                            Triple(BookmarkLayoutMode.MOSAIC, "Mosaic", Icons.Filled.AutoAwesomeMosaic)
                        ).forEach { (modeOption, label, icon) ->
                            val selected = layoutMode == modeOption
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                onClick = { layoutMode = modeOption },
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }

                // Sort options
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Sort by",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    listOf("Relevance", "Newest", "Oldest", "Unread First", "Shortest Read", "Longest Read", "Title A–Z").forEach { option ->
                        val selected = sortOrder == option
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                            ),
                            onClick = {
                                sortOrder = option
                                showSortSheet = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = option,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    tagToRename?.let { oldTag ->
        var newTagInput by remember(oldTag) { mutableStateOf(oldTag) }
        AlertDialog(
            onDismissRequest = { tagToRename = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Rename Tag", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = newTagInput,
                    onValueChange = { newTagInput = it },
                    singleLine = true,
                    label = { Text("Tag") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newTagInput.trim().isNotEmpty() && !newTagInput.trim().equals(oldTag, ignoreCase = true),
                    onClick = {
                        val targetNew = newTagInput.trim()
                        tagToRename = null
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
                ) { Text("Rename", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { tagToRename = null }) { Text("Cancel") }
            }
        )
    }

    tagToDelete?.let { targetTag ->
        AlertDialog(
            onDismissRequest = { tagToDelete = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Delete Tag?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
            text = { Text("Remove \"$targetTag\" from all bookmarks.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        tagToDelete = null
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
                ) { Text("Delete", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { tagToDelete = null }) { Text("Cancel") }
            }
        )
    }

    if (showAddListDialog) {
        val currentEditList = editingList
        var listName by remember(currentEditList) { mutableStateOf(currentEditList?.name.orEmpty()) }
        var parentListId by remember(currentEditList) { mutableStateOf(currentEditList?.parentId) }
        AlertDialog(
            onDismissRequest = { showAddListDialog = false; editingList = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text(if (currentEditList != null) "Edit List" else "New List", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = listName,
                        onValueChange = { listName = it },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Name") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (settings.lists.isNotEmpty()) {
                        Text("Parent (optional)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        CenteredScrollablePillRow(
                            modifier = Modifier.fillMaxWidth(),
                            spacing = 6.dp
                        ) {
                            listOf<Pair<String?, String>>(null to "Root")
                                .plus(settings.lists.map { it.id to WebClipperEngine.formatListDisplayPath(settings.lists, it.id) })
                                .forEach { (id, label) ->
                                    val selected = parentListId == id
                                    Surface(
                                        shape = CircleShape,
                                        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.clip(CircleShape).clickable { parentListId = id }
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = listName.trim().isNotEmpty(),
                    onClick = {
                        if (currentEditList != null) {
                            WebClipperEngine.updateList(context, currentEditList.id, listName, parentListId)
                        } else {
                            WebClipperEngine.addList(context, listName, parentListId)
                        }
                        editingList = null
                        showAddListDialog = false
                    }
                ) { Text(if (currentEditList != null) "Save" else "Create", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { editingList = null; showAddListDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showAddSmartListDialog) {
        val currentEditSmart = editingSmartList
        var smartName by remember(currentEditSmart) { mutableStateOf(currentEditSmart?.name.orEmpty()) }
        var smartQuery by remember(currentEditSmart) { mutableStateOf(currentEditSmart?.query.orEmpty()) }
        var smartTag by remember(currentEditSmart) { mutableStateOf(currentEditSmart?.tag.orEmpty()) }
        var smartMaxMin by remember(currentEditSmart) { mutableStateOf(currentEditSmart?.maxReadingMinutes?.toString().orEmpty()) }
        var smartUnread by remember(currentEditSmart) { mutableStateOf(currentEditSmart?.unreadOnly ?: false) }
        var smartPinned by remember(currentEditSmart) { mutableStateOf(currentEditSmart?.pinnedOnly ?: false) }
        AlertDialog(
            onDismissRequest = { editingSmartList = null; showAddSmartListDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text(if (currentEditSmart != null) "Edit Smart List" else "New Smart List", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = smartName,
                        onValueChange = { smartName = it },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Name") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = smartQuery,
                        onValueChange = { smartQuery = it },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Query") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = smartTag,
                        onValueChange = { smartTag = it },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Tag") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = smartMaxMin,
                        onValueChange = { smartMaxMin = it.filter(Char::isDigit) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Max reading minutes") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = smartUnread, onCheckedChange = { smartUnread = it })
                        Text("Unread only", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.width(12.dp))
                        Checkbox(checked = smartPinned, onCheckedChange = { smartPinned = it })
                        Text("Pinned only", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = smartName.trim().isNotEmpty(),
                    onClick = {
                        if (currentEditSmart != null) {
                            WebClipperEngine.updateSmartList(
                                context = context,
                                smartListId = currentEditSmart.id,
                                name = smartName,
                                query = smartQuery,
                                
                                tag = smartTag.trim().ifEmpty { null },
                                clipType = currentEditSmart.clipType,
                                unreadOnly = smartUnread,
                                pinnedOnly = smartPinned,
                                maxReadingMinutes = smartMaxMin.toIntOrNull()
                            )
                        } else {
                            WebClipperEngine.addSmartList(
                                context = context,
                                name = smartName,
                                query = smartQuery,
                                
                                tag = smartTag.trim().ifEmpty { null },
                                unreadOnly = smartUnread,
                                pinnedOnly = smartPinned,
                                maxReadingMinutes = smartMaxMin.toIntOrNull()
                            )
                        }
                        editingSmartList = null
                        showAddSmartListDialog = false
                    }
                ) { Text(if (currentEditSmart != null) "Save" else "Create", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { editingSmartList = null; showAddSmartListDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showAddRuleDialog) {
        val currentEditRule = editingRule
        var selectedTrigger by remember(currentEditRule) { mutableStateOf(currentEditRule?.trigger ?: WebClipRuleTrigger.ON_SAVE) }
        var urlPattern by remember(currentEditRule) { mutableStateOf(currentEditRule?.urlContains.orEmpty()) }
        var titlePattern by remember(currentEditRule) { mutableStateOf(currentEditRule?.titleContains.orEmpty()) }
        var hasTagPattern by remember(currentEditRule) { mutableStateOf(currentEditRule?.hasTag.orEmpty()) }
        var clipTypeFilter by remember(currentEditRule) { mutableStateOf(currentEditRule?.clipTypeFilter) }
        var tagsText by remember(currentEditRule) { mutableStateOf(currentEditRule?.addTags?.joinToString(", ").orEmpty()) }
        var selectedListId by remember(currentEditRule) { mutableStateOf(currentEditRule?.addToListId) }
        var autoPin by remember(currentEditRule) { mutableStateOf(currentEditRule?.autoPin ?: false) }
        var autoArchive by remember(currentEditRule) { mutableStateOf(currentEditRule?.autoArchive ?: false) }
        var saveOfflineMht by remember(currentEditRule) { mutableStateOf(currentEditRule?.saveOfflineArchive ?: false) }
        val hasCondition = urlPattern.isNotBlank() || titlePattern.isNotBlank() || hasTagPattern.isNotBlank() || clipTypeFilter != null

        AlertDialog(
            onDismissRequest = { editingRule = null; showAddRuleDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Text(
                    text = if (currentEditRule != null) "Edit Auto-Rule" else "Add Auto-Rule",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CenteredScrollablePillRow(
                        modifier = Modifier.fillMaxWidth(),
                        spacing = 6.dp
                    ) {
                        WebClipRuleTrigger.entries.forEach { trig ->
                            val selected = selectedTrigger == trig
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.clip(CircleShape).clickable { selectedTrigger = trig }
                            ) {
                                Text(
                                    text = trig.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = urlPattern,
                        onValueChange = { urlPattern = it },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("URL contains") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = titlePattern,
                        onValueChange = { titlePattern = it },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Title contains") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = hasTagPattern,
                        onValueChange = { hasTagPattern = it },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Has tag") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    CenteredScrollablePillRow(
                        modifier = Modifier.fillMaxWidth(),
                        spacing = 6.dp
                    ) {
                        listOf<Pair<String?, String>>(null to "Any type", "link" to "Link", "note" to "Note", "image" to "Image", "pdf" to "PDF").forEach { (typeVal, label) ->
                            val selected = clipTypeFilter == typeVal
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.clip(CircleShape).clickable { clipTypeFilter = typeVal }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = tagsText,
                        onValueChange = { tagsText = it },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Add tags") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (settings.lists.isNotEmpty()) {
                        CenteredScrollablePillRow(
                            modifier = Modifier.fillMaxWidth(),
                            spacing = 6.dp
                        ) {
                            listOf<Pair<String?, String>>(null to "No list")
                                .plus(settings.lists.map { it.id to WebClipperEngine.formatListDisplayPath(settings.lists, it.id) })
                                .forEach { (id, label) ->
                                    val selected = selectedListId == id
                                    Surface(
                                        shape = CircleShape,
                                        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.clip(CircleShape).clickable { selectedListId = id }
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = autoPin, onCheckedChange = { autoPin = it })
                        Text("Pin", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.width(8.dp))
                        Checkbox(checked = autoArchive, onCheckedChange = { autoArchive = it })
                        Text("Archive", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.width(8.dp))
                        Checkbox(checked = saveOfflineMht, onCheckedChange = { saveOfflineMht = it })
                        Text("MHT", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = hasCondition,
                    onClick = {
                        val tags = tagsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        if (currentEditRule != null) {
                            WebClipperEngine.updateRule(
                                context = context,
                                ruleId = currentEditRule.id,
                                urlContains = urlPattern,
                                tags = tags,
                                
                                autoPin = autoPin,
                                trigger = selectedTrigger,
                                titleContains = titlePattern,
                                hasTag = hasTagPattern,
                                clipTypeFilter = clipTypeFilter,
                                addToListId = selectedListId,
                                autoArchive = autoArchive,
                                saveOfflineArchive = saveOfflineMht
                            )
                        } else {
                            WebClipperEngine.addRule(
                                context = context,
                                urlContains = urlPattern,
                                tags = tags,
                                
                                autoPin = autoPin,
                                trigger = selectedTrigger,
                                titleContains = titlePattern,
                                hasTag = hasTagPattern,
                                clipTypeFilter = clipTypeFilter,
                                addToListId = selectedListId,
                                autoArchive = autoArchive,
                                saveOfflineArchive = saveOfflineMht
                            )
                        }
                        editingRule = null
                        showAddRuleDialog = false
                    }
                ) { Text("Save", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { editingRule = null; showAddRuleDialog = false }) { Text("Cancel") }
            }
        )
    }

    pendingTidyPlan?.let { plan ->
        AlertDialog(
            onDismissRequest = { pendingTidyPlan = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Preview Tag Cleanup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${plan.affectedClipCount} bookmark(s) will be updated.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (plan.merges.isNotEmpty()) {
                        plan.merges.entries.take(25).forEach { (from, to) ->
                            Text(
                                text = "$from → $to",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (plan.merges.size > 25) {
                            Text(
                                text = "…and ${plan.merges.size - 25} more merge(s)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Text(
                            text = "Normalizes tag casing and separators.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingTidyPlan = null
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
                ) { Text("Apply", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { pendingTidyPlan = null }) { Text("Cancel") }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Delete ${selectedPaths.size} bookmark(s)?", fontWeight = FontWeight.SemiBold) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toDelete = trashedClips.filter { it.file.absolutePath in selectedPaths }
                        showDeleteConfirm = false
                        selectedPaths = emptySet()
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                toDelete.forEach { WebClipperEngine.deleteClip(context, it) }
                            }
                            refreshClips()
                        }
                    }
                ) { Text("Delete Forever", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showEmptyTrashConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyTrashConfirm = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Empty Trash (${trashedClips.size})?", fontWeight = FontWeight.SemiBold) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEmptyTrashConfirm = false
                        scope.launch {
                            val removed = withContext(Dispatchers.IO) { WebClipperEngine.emptyTrash(context) }
                            Toast.makeText(context, "Removed $removed bookmark(s)", Toast.LENGTH_SHORT).show()
                            refreshClips()
                        }
                    }
                ) { Text("Empty Trash", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrashConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SettingsToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun LibraryToolCard(title: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp)
        )
    }
}

@Composable
private fun EmptyBookmarksPlaceholder(title: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Language,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(34.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun HighlightFeedCard(highlight: ClipHighlight, onClick: () -> Unit) {
    val barAlpha = when (highlight.color.lowercase()) {
        "green" -> 0.60f
        "blue" -> 0.80f
        "pink" -> 1.00f
        else -> 0.38f
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = barAlpha))
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = highlight.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (!highlight.note.isNullOrBlank()) {
                    Text(
                        text = highlight.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "${highlight.clipTitle} • ${highlight.clipDomain}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WebClipBookmarkListRow(
    clip: WebClipRecord,
    matchSnippet: String?,
    isSelected: Boolean,
    onTagClick: (String) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val thumbModel: Any? = clip.thumbnailUrl?.let { if (it.startsWith("/")) File(it) else it }
    var imageLoadFailed by remember(thumbModel) { mutableStateOf(false) }
    val isFailed = clip.clipStatus.equals("failed", ignoreCase = true)
    val isPending = clip.clipStatus.equals("pending", ignoreCase = true)
    val isPartial = clip.clipStatus.equals("partial", ignoreCase = true)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isSelected) 1.75.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!clip.isRead) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurface)
                            )
                        }
                        val meta = buildString {
                            append(clip.domain)
                            append(" • ")
                            append("${clip.readingMinutes}m")
                            if (isFailed) append(" • Failed")
                            else if (isPending) append(" • Fetching…")
                            else if (isPartial) append(" • Partial preview")
                        }
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (clip.highlightsCount > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Notes,
                                    contentDescription = "Highlights",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "${clip.highlightsCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (clip.isPinned) {
                            Icon(
                                imageVector = Icons.Default.Favorite,
                                contentDescription = "Pinned",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }

                    Text(
                        text = clip.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (clip.isRead) FontWeight.Medium else FontWeight.SemiBold,
                        color = if (clip.isRead) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f) else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    val previewText = matchSnippet ?: clip.summary
                    if (!previewText.isNullOrBlank()) {
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (matchSnippet != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (clip.tags.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            val aiTagSet = clip.aiTags.map { it.lowercase(Locale.ROOT) }.toSet()
                            clip.tags.take(3).forEach { tag ->
                                val isAi = tag.lowercase(Locale.ROOT) in aiTagSet
                                Text(
                                    text = if (isAi) "✦ $tag" else tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                    modifier = Modifier.clickable { onTagClick(tag) }
                                )
                            }
                        }
                    }
                }

                if (thumbModel != null && !imageLoadFailed) {
                    AsyncImage(
                        model = buildBookmarkThumbRequest(context, thumbModel, clip.url),
                        contentDescription = clip.title,
                        contentScale = ContentScale.Crop,
                        onError = { imageLoadFailed = true },
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }
            }

            if (clip.readingProgress > 0.03f && clip.readingProgress < 0.98f && !clip.isRead) {
                LinearProgressIndicator(
                    progress = { clip.readingProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.5.dp),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WebClipBookmarkCard(
    clip: WebClipRecord,
    matchSnippet: String?,
    isSelected: Boolean,
    onTagClick: (String) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    preserveImageAspect: Boolean = false,
    imageAspectRatio: Float = 1.5f,
    onImageAspectResolved: ((Float) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val thumbModel: Any? = clip.thumbnailUrl?.let { if (it.startsWith("/")) File(it) else it }
    var imageLoadFailed by remember(thumbModel) { mutableStateOf(false) }
    val showThumbImage = thumbModel != null && !imageLoadFailed
    val isFailed = clip.clipStatus.equals("failed", ignoreCase = true)
    val isPending = clip.clipStatus.equals("pending", ignoreCase = true)
    val isPartial = clip.clipStatus.equals("partial", ignoreCase = true)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isSelected) 1.75.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val previewModifier = when {
                preserveImageAspect && showThumbImage -> Modifier
                    .fillMaxWidth()
                    .aspectRatio(imageAspectRatio.coerceIn(0.55f, 2.2f))
                preserveImageAspect && !showThumbImage -> Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                else -> Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.5f)
            }
            Box(
                modifier = previewModifier
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                if (showThumbImage) {
                    AsyncImage(
                        model = buildBookmarkThumbRequest(context, thumbModel, clip.url),
                        contentDescription = clip.title,
                        contentScale = if (preserveImageAspect) ContentScale.Fit else ContentScale.Crop,
                        onSuccess = { state ->
                            if (preserveImageAspect && onImageAspectResolved != null) {
                                val size = state.painter.intrinsicSize
                                if (size.width.isFinite() && size.height.isFinite() && size.width > 0f && size.height > 0f) {
                                    onImageAspectResolved(size.width / size.height)
                                }
                            }
                        },
                        onError = { imageLoadFailed = true },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = if (clip.isVideo) Icons.Outlined.PlayArrow else Icons.Default.Language,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.size(28.dp)
                    )
                }
                if (clip.isPinned) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.9f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = "Pinned",
                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier
                                .padding(4.dp)
                                .size(11.dp)
                        )
                    }
                }
            }

            if (clip.readingProgress > 0.03f && clip.readingProgress < 0.98f && !clip.isRead) {
                LinearProgressIndicator(
                    progress = { clip.readingProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.5.dp),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (!clip.isRead) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurface)
                        )
                    }
                    Text(
                        text = buildString {
                            append("${clip.domain} • ${clip.readingMinutes}m")
                            if (isFailed) append(" • Failed")
                            else if (isPending) append(" • Fetching…")
                            else if (isPartial) append(" • Partial preview")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    text = clip.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (clip.isRead) FontWeight.Medium else FontWeight.SemiBold,
                    color = if (clip.isRead) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f) else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val preview = matchSnippet ?: clip.summary
                if (!preview.isNullOrBlank()) {
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (matchSnippet != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (clip.tags.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        val aiTagSet = clip.aiTags.map { it.lowercase(Locale.ROOT) }.toSet()
                        clip.tags.take(2).forEach { tag ->
                            val isAi = tag.lowercase(Locale.ROOT) in aiTagSet
                            Text(
                                text = if (isAi) "✦ $tag" else tag,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { onTagClick(tag) }
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun buildBookmarkThumbRequest(
    context: android.content.Context,
    thumbModel: Any,
    refererUrl: String?
): ImageRequest {
    val builder = ImageRequest.Builder(context)
        .data(thumbModel)
        .crossfade(true)
    if (thumbModel is String && (thumbModel.startsWith("http://", ignoreCase = true) || thumbModel.startsWith("https://", ignoreCase = true))) {
        builder.addHeader("User-Agent", OkHttpDownloader.DEFAULT_USER_AGENT)
        refererUrl?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }?.let {
            builder.addHeader("Referer", it)
        }
    }
    return builder.build()
}

@Composable
private fun BookmarksBottomNavigationBar(
    activeTab: BookmarkTab,
    onSelectTab: (BookmarkTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOf(
        Triple(BookmarkTab.HOME, "Home", Icons.Outlined.Home to Icons.Filled.Home),
        Triple(BookmarkTab.TAGS, "Tags", Icons.Filled.LocalOffer to Icons.Filled.LocalOffer),
        Triple(BookmarkTab.BIN, "Bin", Icons.Outlined.Delete to Icons.Filled.Delete),
        Triple(BookmarkTab.SETTINGS, "Settings", Icons.Outlined.Settings to Icons.Filled.Settings)
    )
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("bookmarks_bottom_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { (tab, label, icons) ->
                val selected = activeTab == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onSelectTab(tab) }
                        .padding(vertical = 4.dp)
                        .testTag("bookmarks_bottom_nav_${label.lowercase(Locale.ROOT)}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (selected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                Color.Transparent
                            },
                            modifier = Modifier
                                .height(30.dp)
                                .width(if (selected) 56.dp else 36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (selected) icons.second else icons.first,
                                    contentDescription = label,
                                    tint = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

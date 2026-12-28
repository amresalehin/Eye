package com.amresalehin.emregallery.notes

import com.amresalehin.emregallery.core.ui.EmreTextField
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.ai.settings.AiMetadataStore
import com.amresalehin.emregallery.ai.settings.AiStoreEvents
import com.amresalehin.emregallery.search.FuzzySearchMatcher
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.catalog.MetadataNameNormalizer
import com.amresalehin.emregallery.core.catalog.RandomSortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.amresalehin.emregallery.core.media.ThumbnailUtils
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emregallery.gallery.albums.CatalogueSelectionBadge
import com.amresalehin.emregallery.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emregallery.gallery.albums.CollectionBrowserSearchBar
import com.amresalehin.emregallery.gallery.albums.CollectionSelectionActionBar
import com.amresalehin.emregallery.gallery.albums.CollectionSelectionTopBar
import com.amresalehin.emregallery.gallery.albums.formatItemCount
import com.amresalehin.emregallery.gallery.home.FastScrollSection
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import com.amresalehin.emregallery.gallery.home.buildGroupedFastScrollSections
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.ai.rag.*

enum class TagSourceFilter(val label: String) {
    ALL("All"),
    CUSTOM("Custom"),
    AI("AI")
}

data class TagTreeNode(
    val fullPath: String,
    val name: String,
    val depth: Int,
    val directMediaUris: Set<String>,
    val allMediaUris: Set<String> = directMediaUris,
    val totalMediaCount: Int,
    val latestTimestampMillis: Long = 0L,
    val previewUri: String?,
    val isAiTag: Boolean,
    val hasCustomTag: Boolean = !isAiTag,
    val hasAiTag: Boolean = isAiTag,
    val children: List<TagTreeNode>
)

private data class TagTreeSection(
    val key: String,
    val title: String?,
    val nodes: List<TagTreeNode>
)

internal fun buildTagTree(
    customTagsMap: Map<String, Set<String>>,
    aiTagsMap: Map<String, Set<String>> = emptyMap(),
    validMediaUris: Set<String>? = null,
    mediaTimestampsByUri: Map<String, Long> = emptyMap(),
    sortOrder: String = "most_items"
): List<TagTreeNode> {
    class MutableNode(
        val fullPath: String,
        val name: String,
        val depth: Int,
        var hasCustom: Boolean = false,
        var hasAi: Boolean = false
    ) {
        val directUris = LinkedHashSet<String>()
        val children = LinkedHashMap<String, MutableNode>()
    }

    val roots = LinkedHashMap<String, MutableNode>()

    fun insertTag(rawTag: String, mediaUri: String, isAi: Boolean) {
        if (validMediaUris != null && mediaUri !in validMediaUris) return
        val normalizedPath = MetadataNameNormalizer.normalizeTagPath(rawTag)
        if (normalizedPath.isEmpty()) return
        val segments = normalizedPath.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return

        var currentMap = roots
        var pathAcc = ""
        segments.forEachIndexed { idx, segment ->
            pathAcc = if (pathAcc.isEmpty()) segment else "$pathAcc/$segment"
            val key = segment.lowercase(Locale.ROOT)
            val node = currentMap.getOrPut(key) {
                MutableNode(
                    fullPath = pathAcc,
                    name = segment,
                    depth = idx
                )
            }
            if (isAi) node.hasAi = true else node.hasCustom = true
            if (idx == segments.lastIndex) {
                node.directUris += mediaUri
            }
            currentMap = node.children
        }
    }

    customTagsMap.forEach { (uri, tags) ->
        tags.forEach { tag -> insertTag(tag, uri, isAi = false) }
    }
    aiTagsMap.forEach { (uri, tags) ->
        tags.forEach { tag -> insertTag(tag, uri, isAi = true) }
    }

    fun freeze(node: MutableNode): Pair<TagTreeNode, Set<String>> {
        val allUris = LinkedHashSet<String>(node.directUris)
        val frozenChildren = node.children.values
            .map { child ->
                val (frozen, childUris) = freeze(child)
                allUris += childUris
                frozen
            }

        var latestTs = 0L
        var latestUri: String? = null
        allUris.forEach { uri ->
            val ts = mediaTimestampsByUri[uri] ?: 0L
            if (latestUri == null || ts > latestTs) {
                latestTs = ts
                latestUri = uri
            }
        }

        val sortedChildren = sortTagTreeNodes(frozenChildren, sortOrder)
        val hasCustom = node.hasCustom || sortedChildren.any { it.hasCustomTag }
        val hasAi = node.hasAi || sortedChildren.any { it.hasAiTag }

        return TagTreeNode(
            fullPath = node.fullPath,
            name = node.name,
            depth = node.depth,
            directMediaUris = node.directUris.toSet(),
            allMediaUris = allUris.toSet(),
            totalMediaCount = allUris.size,
            latestTimestampMillis = latestTs,
            previewUri = latestUri ?: allUris.firstOrNull(),
            isAiTag = hasAi && !hasCustom,
            hasCustomTag = hasCustom,
            hasAiTag = hasAi,
            children = sortedChildren
        ) to allUris
    }

    return sortTagTreeNodes(
        roots.values.map { freeze(it).first },
        sortOrder
    )
}

internal fun sortTagTreeNodes(
    nodes: List<TagTreeNode>,
    sortOrder: String
): List<TagTreeNode> {
    val byNameAsc = compareBy<TagTreeNode> { it.name.lowercase(Locale.ROOT) }
        .thenBy { it.fullPath.lowercase(Locale.ROOT) }

    val sorted = when (sortOrder) {
        "name_asc" -> nodes.sortedWith(byNameAsc)
        "name_desc" -> nodes.sortedWith(
            compareByDescending<TagTreeNode> { it.name.lowercase(Locale.ROOT) }
                .thenBy { it.fullPath.lowercase(Locale.ROOT) }
        )
        "newest" -> nodes.sortedWith(
            compareByDescending<TagTreeNode> { it.latestTimestampMillis }
                .then(byNameAsc)
        )
        "oldest" -> nodes.sortedWith(
            compareBy<TagTreeNode> { it.latestTimestampMillis }
                .then(byNameAsc)
        )
        "fewest_items" -> nodes.sortedWith(
            compareBy<TagTreeNode> { it.totalMediaCount }
                .then(byNameAsc)
        )
        "random" -> RandomSortOrder.sortByKey(nodes) { it.fullPath }
        else -> nodes.sortedWith(
            compareByDescending<TagTreeNode> { it.totalMediaCount }
                .then(byNameAsc)
        )
    }

    return sorted.map { node ->
        if (node.children.isEmpty()) node
        else node.copy(children = sortTagTreeNodes(node.children, sortOrder))
    }
}

internal fun groupTagTreeInDisplayOrder(
    roots: List<TagTreeNode>,
    groupBy: String
): List<Pair<String, List<TagTreeNode>>> {
    if (groupBy != "initial" || roots.isEmpty()) {
        return listOf("" to roots)
    }
    val groups = linkedMapOf<String, MutableList<TagTreeNode>>()
    roots.forEach { node ->
        val key = node.name.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
        groups.getOrPut(key) { mutableListOf() }.add(node)
    }
    return groups.map { (key, entries) -> key to entries.toList() }
}

private fun flattenTagTreeNodes(
    roots: List<TagTreeNode>,
    expandedPaths: Set<String>,
    forceExpand: Boolean
): List<TagTreeNode> {
    val out = ArrayList<TagTreeNode>()
    fun walk(node: TagTreeNode) {
        out += node
        if (node.children.isNotEmpty() && (forceExpand || node.fullPath in expandedPaths)) {
            node.children.forEach(::walk)
        }
    }
    roots.forEach(::walk)
    return out
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagTreeScreen(
    media: List<MediaItem>,
    customTagsMap: Map<String, Set<String>>,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onOpenTag: (String, Set<String>) -> Unit,
    onBack: () -> Unit,
    onAddPhotosToTag: ((String, List<String>) -> Unit)? = null,
    onRenameTag: ((String, String) -> Unit)? = null,
    onDeleteTag: ((String, Boolean) -> Unit)? = null,
    tagSortOrder: String = "most_items",
    groupBy: String = "none",
    gridColumns: Int = 3,
    gridStyle: String = "square",
    listViewSelected: Boolean = true,
    onOpenViewOptions: () -> Unit = {}
) {
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    val tagScope = rememberCoroutineScope()
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sourceFilter by rememberSaveable { mutableStateOf(TagSourceFilter.ALL) }
    var aiTagsMap by remember { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var aiReloadNonce by remember { mutableIntStateOf(0) }
    var expandedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }

    // Dialog states for tag management
    var createTagParentPath by remember { mutableStateOf<String?>(null) }
    var addPhotosTargetTag by remember { mutableStateOf<String?>(null) }
    var addPhotosExcludedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tagToRename by remember { mutableStateOf<TagTreeNode?>(null) }
    var tagToDelete by remember { mutableStateOf<TagTreeNode?>(null) }
    var selectedTagPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tagsPendingBatchDelete by remember { mutableStateOf<List<TagTreeNode>>(emptyList()) }
    val selectionMode = selectedTagPaths.isNotEmpty()

    val validUris = remember(media) { media.mapTo(HashSet(media.size)) { it.uri } }
    val mediaTimestampsByUri = remember(media) {
        HashMap<String, Long>(media.size).apply {
            media.forEach { item ->
                put(
                    item.uri,
                    if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1_000L
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        AiStoreEvents.updates.conflate().collect {
            aiReloadNonce += 1
            kotlinx.coroutines.delay(600L)
        }
    }

    LaunchedEffect(context, validUris.size, aiReloadNonce) {
        aiTagsMap = withContext(Dispatchers.IO) {
            runCatching {
                val store = AiMetadataStore.getInstance(context.applicationContext)
                val map = HashMap<String, Set<String>>()
                store.getAllCompleted().forEach { (uri, analysis) ->
                    if (uri in validUris && analysis.tags.isNotEmpty()) {
                        map[uri] = analysis.tags.toSet()
                    }
                }
                map
            }.getOrDefault(emptyMap())
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { UiResponsivenessCoordinator.setUiBusy("tag_tree_scroll", it) }
    }
    DisposableEffect(Unit) {
        onDispose { UiResponsivenessCoordinator.setUiBusy("tag_tree_scroll", false) }
    }

    val effectiveCustomTags = if (sourceFilter == TagSourceFilter.AI) emptyMap() else customTagsMap
    val effectiveAiTags = if (sourceFilter == TagSourceFilter.CUSTOM) emptyMap() else aiTagsMap

    val treeRoots = remember(effectiveCustomTags, effectiveAiTags, validUris, mediaTimestampsByUri, tagSortOrder) {
        buildTagTree(
            customTagsMap = effectiveCustomTags,
            aiTagsMap = effectiveAiTags,
            validMediaUris = validUris,
            mediaTimestampsByUri = mediaTimestampsByUri,
            sortOrder = tagSortOrder
        )
    }

    val allKnownTagPaths = remember(treeRoots) {
        buildSet {
            fun collect(node: TagTreeNode) {
                add(node.fullPath.lowercase(Locale.ROOT))
                node.children.forEach(::collect)
            }
            treeRoots.forEach(::collect)
        }
    }

    val allBranchPaths = remember(treeRoots) {
        buildSet {
            fun collect(node: TagTreeNode) {
                if (node.children.isNotEmpty()) {
                    add(node.fullPath)
                    node.children.forEach(::collect)
                }
            }
            treeRoots.forEach(::collect)
        }
    }

    val filteredRoots = remember(treeRoots, searchQuery) {
        val q = searchQuery.trim()
        if (q.isBlank()) {
            treeRoots
        } else {
            fun filterNode(node: TagTreeNode): TagTreeNode? {
                val matchedChildren = node.children.mapNotNull(::filterNode)
                val selfMatch = FuzzySearchMatcher.matchesAny(q, node.name, node.fullPath)
                return if (selfMatch || matchedChildren.isNotEmpty()) {
                    node.copy(children = matchedChildren)
                } else null
            }
            treeRoots.mapNotNull(::filterNode)
        }
    }

    val forceExpand = searchQuery.isNotBlank()
    val sections = remember(filteredRoots, groupBy, expandedPaths, forceExpand) {
        if (filteredRoots.isEmpty()) {
            emptyList()
        } else if (groupBy == "initial") {
            groupTagTreeInDisplayOrder(filteredRoots, groupBy).map { (key, roots) ->
                TagTreeSection(
                    key = key,
                    title = key,
                    nodes = flattenTagTreeNodes(roots, expandedPaths, forceExpand)
                )
            }
        } else {
            listOf(
                TagTreeSection(
                    key = "all",
                    title = null,
                    nodes = flattenTagTreeNodes(filteredRoots, expandedPaths, forceExpand)
                )
            )
        }
    }

    val columns = gridColumns.coerceIn(1, 6)
    val hasAnyVisibleTags = sections.any { it.nodes.isNotEmpty() }
    val hasAnyTagsInLibrary = customTagsMap.isNotEmpty() || aiTagsMap.isNotEmpty()

    val scrollbarSections = remember(sections, listViewSelected, columns) {
        buildGroupedFastScrollSections(
            sections.map { section ->
                section.title to if (listViewSelected) {
                    section.nodes.size
                } else {
                    (section.nodes.size + columns - 1) / columns
                }
            }
        )
    }
    val scrollbarPreviewSections = remember(sections, listViewSelected, columns, tagSortOrder) {
        val result = ArrayList<FastScrollSection>()
        // Offset 1 for the filter controls pill item at index 0.
        var itemIndex = 1
        sections.forEach { section ->
            if (section.title != null) itemIndex += 1
            val rows = if (listViewSelected) {
                section.nodes.map { listOf(it) }
            } else {
                section.nodes.chunked(columns)
            }
            rows.forEach { row ->
                val node = row.firstOrNull()
                if (node != null) {
                    val label = when (tagSortOrder) {
                        "newest", "oldest" -> formatTagTreeDate(node.latestTimestampMillis, "d MMM yyyy")
                        "most_items", "fewest_items" -> formatItemCount(node.totalMediaCount)
                        else -> node.name
                    }
                    result += FastScrollSection(itemIndex = itemIndex, label = label)
                }
                itemIndex += 1
            }
        }
        result
    }

    val showBackToTop by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 4 ||
                listState.firstVisibleItemScrollOffset > 1200
        }
    }

    val allVisibleNodes = remember(sections) { sections.flatMap { it.nodes } }
    val visibleTagPaths = remember(allVisibleNodes) { allVisibleNodes.mapTo(LinkedHashSet()) { it.fullPath } }
    val allVisibleTagsSelected = visibleTagPaths.isNotEmpty() && visibleTagPaths.all { it in selectedTagPaths }
    val selectedTagNodes = remember(allVisibleNodes, selectedTagPaths) {
        allVisibleNodes.filter { it.fullPath in selectedTagPaths }
    }

    LaunchedEffect(allVisibleNodes) {
        if (selectedTagPaths.isNotEmpty()) {
            val validPaths = allVisibleNodes.mapTo(HashSet(allVisibleNodes.size)) { it.fullPath }
            val pruned = selectedTagPaths.filterTo(LinkedHashSet()) { it in validPaths }
            if (pruned.size != selectedTagPaths.size) {
                selectedTagPaths = pruned
            }
        }
    }

    fun handleBack() {
        if (selectionMode) {
            selectedTagPaths = emptySet()
        } else if (searchQuery.isNotEmpty()) {
            searchQuery = ""
            keyboardController?.hide()
            focusManager.clearFocus()
        } else {
            onBack()
        }
    }

    BackHandler(enabled = selectionMode || searchQuery.isNotEmpty()) {
        handleBack()
    }

    // Create Tag / Add Sub-Tag Dialog
    val activeCreateParent = createTagParentPath
    if (activeCreateParent != null && onAddPhotosToTag != null) {
        CreateTagDialog(
            presetParentPath = activeCreateParent,
            onDismiss = { createTagParentPath = null },
            onConfirm = { fullTagPath ->
                createTagParentPath = null
                addPhotosTargetTag = fullTagPath
                addPhotosExcludedUris = emptySet()
            }
        )
    }

    // Add Photos to Tag Dialog
    val activeAddPhotosTag = addPhotosTargetTag
    if (activeAddPhotosTag != null && onAddPhotosToTag != null) {
        AddPhotosToTagDialog(
            tagPath = activeAddPhotosTag,
            allMedia = media,
            alreadyTaggedUris = addPhotosExcludedUris,
            onDismiss = { addPhotosTargetTag = null },
            onAddSelected = { uris ->
                val target = activeAddPhotosTag
                addPhotosTargetTag = null
                if (uris.isNotEmpty()) {
                    onAddPhotosToTag(target, uris)
                }
            }
        )
    }

    // Rename / Move Tag Dialog
    val activeRenameNode = tagToRename
    if (activeRenameNode != null && onRenameTag != null) {
        RenameTagDialog(
            node = activeRenameNode,
            existingTagPathsLower = allKnownTagPaths,
            onDismiss = { tagToRename = null },
            onConfirm = { newPath ->
                tagToRename = null
                onRenameTag(activeRenameNode.fullPath, newPath)
            }
        )
    }

    // Delete Tag Dialog
    val activeDeleteNode = tagToDelete
    if (activeDeleteNode != null && onDeleteTag != null) {
        DeleteTagDialog(
            node = activeDeleteNode,
            onDismiss = { tagToDelete = null },
            onConfirm = { includeDescendants ->
                tagToDelete = null
                onDeleteTag(activeDeleteNode.fullPath, includeDescendants)
            }
        )
    }

    if (tagsPendingBatchDelete.isNotEmpty() && onDeleteTag != null) {
        val targets = tagsPendingBatchDelete
        val hasAnySubTags = targets.any { it.children.isNotEmpty() }
        var includeSubTags by remember(targets) { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { tagsPendingBatchDelete = emptyList() },
            title = { Text("Delete ${targets.size} tags?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Photos and videos on your device won't be deleted.")
                    if (hasAnySubTags) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { includeSubTags = !includeSubTags }
                        ) {
                            Checkbox(checked = includeSubTags, onCheckedChange = { includeSubTags = it })
                            Spacer(Modifier.width(6.dp))
                            Text("Also delete nested sub-tags", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        targets.forEach { node ->
                            onDeleteTag(node.fullPath, includeSubTags)
                        }
                        tagsPendingBatchDelete = emptyList()
                        selectedTagPaths = emptySet()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { tagsPendingBatchDelete = emptyList() }) { Text("Cancel") }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("tag_tree_screen")
    ) {
    Column(modifier = Modifier.fillMaxSize()) {
        Spacer(Modifier.statusBarsPadding())
        if (selectionMode) {
            CollectionSelectionTopBar(
                selectedCount = selectedTagPaths.size,
                allSelected = allVisibleTagsSelected,
                onClose = { selectedTagPaths = emptySet() },
                onToggleSelectAll = {
                    selectedTagPaths = if (allVisibleTagsSelected) {
                        selectedTagPaths - visibleTagPaths
                    } else {
                        selectedTagPaths + visibleTagPaths
                    }
                },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        } else {
            CollectionBrowserSearchBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = "Search tags…",
                onBack = ::handleBack,
                onOpenViewOptions = onOpenViewOptions,
                focusRequester = searchFocusRequester,
                optionsIcon = Icons.Outlined.MoreVert,
                onAdd = onAddPhotosToTag?.let { { createTagParentPath = "" } },
                addDescription = "New tag",
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("tag_tree_search_bar")
            )
        }

        val pullRefreshState = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                aiReloadNonce += 1
                onRefresh?.invoke()
            },
            modifier = Modifier
                .fillMaxSize()
                .weight(1f),
            state = pullRefreshState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullRefreshState,
                    isRefreshing = isRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        ) {
            if (!hasAnyVisibleTags) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (hasAnyTagsInLibrary) {
                        TagTreeControlPillsRow(
                            sourceFilter = sourceFilter,
                            onSelectSourceFilter = { sourceFilter = it },
                            hasExpandableBranches = false,
                            allExpanded = false,
                            onToggleExpandAll = {},
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tag,
                                contentDescription = null,
                                modifier = Modifier.size(52.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = when {
                                    searchQuery.isNotBlank() -> "No matching tags"
                                    sourceFilter == TagSourceFilter.CUSTOM && hasAnyTagsInLibrary -> "No custom tags"
                                    sourceFilter == TagSourceFilter.AI && hasAnyTagsInLibrary -> "No AI tags"
                                    else -> "No tags yet"
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = when {
                                    searchQuery.isNotBlank() -> "Try another tag name or path."
                                    sourceFilter == TagSourceFilter.AI && hasAnyTagsInLibrary -> "Run AI analysis to automatically tag photos."
                                    else -> "Create tags like Travel/Japan to build a nested tag tree."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            if (onAddPhotosToTag != null && searchQuery.isBlank() && sourceFilter != TagSourceFilter.AI) {
                                Spacer(Modifier.height(18.dp))
                                Button(onClick = { createTagParentPath = "" }) {
                                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Create tag")
                                }
                            }
                        }
                    }
                }
            } else {
                val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("tag_tree_list"),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = navBarBottom + if (selectionMode) 112.dp else 28.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item(key = "tag_tree_controls", contentType = "controls") {
                            val allExpanded = allBranchPaths.isNotEmpty() && expandedPaths.containsAll(allBranchPaths)
                            TagTreeControlPillsRow(
                                sourceFilter = sourceFilter,
                                onSelectSourceFilter = { sourceFilter = it },
                                hasExpandableBranches = allBranchPaths.isNotEmpty(),
                                allExpanded = allExpanded,
                                onToggleExpandAll = {
                                    expandedPaths = if (allExpanded) emptySet() else allBranchPaths
                                }
                            )
                        }

                        sections.forEachIndexed { sectionIndex, section ->
                            if (section.title != null) {
                                item(
                                    key = "tag_section_${sectionIndex}_${section.key}",
                                    contentType = "section_header"
                                ) {
                                    Text(
                                        text = section.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 8.dp, bottom = 2.dp).basicMarquee(iterations = Int.MAX_VALUE),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }

                            if (listViewSelected) {
                                items(
                                    items = section.nodes,
                                    key = { "tag_list_${it.fullPath}" },
                                    contentType = { "tag_list_row" }
                                ) { node ->
                                    val isExpanded = forceExpand || node.fullPath in expandedPaths
                                    val isSelected = node.fullPath in selectedTagPaths
                                    TagTreeListCard(
                                        node = node,
                                        isExpanded = isExpanded,
                                        selected = isSelected,
                                        selectionMode = selectionMode,
                                        onToggleExpand = {
                                            expandedPaths = if (node.fullPath in expandedPaths) {
                                                expandedPaths - node.fullPath
                                            } else {
                                                expandedPaths + node.fullPath
                                            }
                                        },
                                        onClick = {
                                            if (selectionMode) {
                                                selectedTagPaths = if (isSelected) selectedTagPaths - node.fullPath else selectedTagPaths + node.fullPath
                                            } else {
                                                onOpenTag(node.fullPath, node.allMediaUris)
                                            }
                                        },
                                        onLongClick = {
                                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                            selectedTagPaths = if (isSelected) selectedTagPaths - node.fullPath else selectedTagPaths + node.fullPath
                                        },
                                        onAddPhotos = onAddPhotosToTag?.let {
                                            {
                                                addPhotosTargetTag = node.fullPath
                                                addPhotosExcludedUris = node.directMediaUris
                                            }
                                        },
                                        onAddSubTag = onAddPhotosToTag?.let {
                                            { createTagParentPath = node.fullPath }
                                        },
                                        onRename = onRenameTag?.let { { tagToRename = node } },
                                        onDelete = onDeleteTag?.let { { tagToDelete = node } }
                                    )
                                }
                            } else {
                                items(
                                    items = section.nodes.chunked(columns),
                                    key = { row -> "tag_grid_${row.firstOrNull()?.fullPath.orEmpty()}" },
                                    contentType = { "tag_grid_row" }
                                ) { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        row.forEach { node ->
                                            val isExpanded = forceExpand || node.fullPath in expandedPaths
                                            val isSelected = node.fullPath in selectedTagPaths
                                            Box(Modifier.weight(1f)) {
                                                TagTreeGridCard(
                                                    node = node,
                                                    masonry = gridStyle == "masonry",
                                                    isExpanded = isExpanded,
                                                    selected = isSelected,
                                                    selectionMode = selectionMode,
                                                    onToggleExpand = {
                                                        expandedPaths = if (node.fullPath in expandedPaths) {
                                                            expandedPaths - node.fullPath
                                                        } else {
                                                            expandedPaths + node.fullPath
                                                        }
                                                    },
                                                    onClick = {
                                                        if (selectionMode) {
                                                            selectedTagPaths = if (isSelected) selectedTagPaths - node.fullPath else selectedTagPaths + node.fullPath
                                                        } else {
                                                            onOpenTag(node.fullPath, node.allMediaUris)
                                                        }
                                                    },
                                                    onLongClick = {
                                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        selectedTagPaths = if (isSelected) selectedTagPaths - node.fullPath else selectedTagPaths + node.fullPath
                                                    },
                                                    onAddPhotos = onAddPhotosToTag?.let {
                                                        {
                                                            addPhotosTargetTag = node.fullPath
                                                            addPhotosExcludedUris = node.directMediaUris
                                                        }
                                                    },
                                                    onAddSubTag = onAddPhotosToTag?.let {
                                                        { createTagParentPath = node.fullPath }
                                                    },
                                                    onRename = onRenameTag?.let { { tagToRename = node } },
                                                    onDelete = onDeleteTag?.let { { tagToDelete = node } }
                                                )
                                            }
                                        }
                                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                    }

                    HomeFastScrollbar(
                        listState = listState,
                        topContentPadding = 0.dp,
                        bottomContentPadding = navBarBottom,
                        thumbColor = MaterialTheme.colorScheme.primary,
                        sections = scrollbarSections,
                        previewSections = scrollbarPreviewSections
                    )
                    CollectionBackToTopButton(
                        visible = showBackToTop && !selectionMode,
                        onClick = { tagScope.launch { listState.scrollToItem(0) } },
                        bottomPadding = navBarBottom + 16.dp
                    )
                }
            }
        }
    }
    if (selectionMode && selectedTagNodes.isNotEmpty()) {
        val singleNode = selectedTagNodes.singleOrNull()
        val tagSelectionActions = buildList {
            if (singleNode != null && onAddPhotosToTag != null) {
                add(
                    CatalogueSelectionAction(
                        label = "Add",
                        icon = Icons.Outlined.Add,
                        testTag = "tag_selection_add_photos",
                        onClick = {
                            selectedTagPaths = emptySet()
                            addPhotosTargetTag = singleNode.fullPath
                            addPhotosExcludedUris = singleNode.directMediaUris
                        }
                    )
                )
                add(
                    CatalogueSelectionAction(
                        label = "Sub-tag",
                        icon = Icons.Default.CreateNewFolder,
                        testTag = "tag_selection_add_subtag",
                        onClick = {
                            selectedTagPaths = emptySet()
                            createTagParentPath = singleNode.fullPath
                        }
                    )
                )
            }
            if (singleNode != null && onRenameTag != null) {
                add(
                    CatalogueSelectionAction(
                        label = "Rename",
                        icon = Icons.Outlined.Edit,
                        testTag = "tag_selection_rename",
                        onClick = {
                            selectedTagPaths = emptySet()
                            tagToRename = singleNode
                        }
                    )
                )
            }
            if (onDeleteTag != null) {
                add(
                    CatalogueSelectionAction(
                        label = "Delete",
                        icon = Icons.Outlined.Delete,
                        isDestructive = true,
                        testTag = "tag_selection_delete",
                        onClick = {
                            if (singleNode != null) {
                                selectedTagPaths = emptySet()
                                tagToDelete = singleNode
                            } else {
                                tagsPendingBatchDelete = selectedTagNodes
                            }
                        }
                    )
                )
            }
        }
        CollectionSelectionActionBar(
            actions = tagSelectionActions,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }
    }
}

@Composable
private fun TagTreeControlPillsRow(
    sourceFilter: TagSourceFilter,
    onSelectSourceFilter: (TagSourceFilter) -> Unit,
    hasExpandableBranches: Boolean,
    allExpanded: Boolean,
    onToggleExpandAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    CenteredScrollablePillRow(
        modifier = modifier,
        spacing = 8.dp
    ) {
        TagSourceFilter.entries.forEach { option ->
            val icon = when (option) {
                TagSourceFilter.ALL -> null
                TagSourceFilter.CUSTOM -> Icons.Default.Tag
                TagSourceFilter.AI -> Icons.Outlined.AutoAwesome
            }
            TagTreeFilterPill(
                label = option.label,
                selected = sourceFilter == option,
                icon = icon,
                onClick = { onSelectSourceFilter(option) }
            )
        }
        if (hasExpandableBranches) {
            TagTreeFilterPill(
                label = if (allExpanded) "Collapse all" else "Expand all",
                selected = allExpanded,
                icon = if (allExpanded) Icons.Outlined.KeyboardArrowDown else Icons.Default.ChevronRight,
                onClick = onToggleExpandAll
            )
        }
    }
}

@Composable
private fun TagTreeFilterPill(
    label: String,
    selected: Boolean,
    icon: ImageVector?,
    onClick: () -> Unit
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.inverseSurface
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.inverseOnSurface
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.inverseSurface
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    }

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = contentColor
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

@Composable
private fun TagTreeOverflowMenu(
    onOpen: () -> Unit,
    onAddPhotos: (() -> Unit)?,
    onAddSubTag: (() -> Unit)?,
    onRename: (() -> Unit)?,
    onDelete: (() -> Unit)?
) {
    if (onAddPhotos == null && onAddSubTag == null && onRename == null && onDelete == null) return
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { menuOpen = true },
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = "Tag options",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        if (menuOpen) {
            DropdownMenu(
                expanded = true,
                onDismissRequest = { menuOpen = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Open tag") },
                    onClick = {
                        menuOpen = false
                        onOpen()
                    },
                    leadingIcon = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) }
                )
                if (onAddPhotos != null) {
                    DropdownMenuItem(
                        text = { Text("Add photos") },
                        onClick = {
                            menuOpen = false
                            onAddPhotos()
                        },
                        leadingIcon = { Icon(Icons.Outlined.Add, contentDescription = null) }
                    )
                }
                if (onAddSubTag != null) {
                    DropdownMenuItem(
                        text = { Text("Add sub-tag") },
                        onClick = {
                            menuOpen = false
                            onAddSubTag()
                        },
                        leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) }
                    )
                }
                if (onRename != null) {
                    DropdownMenuItem(
                        text = { Text("Rename / move") },
                        onClick = {
                            menuOpen = false
                            onRename()
                        },
                        leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) }
                    )
                }
                if (onDelete != null) {
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TagTreeListCard(
    node: TagTreeNode,
    isExpanded: Boolean,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onToggleExpand: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onAddPhotos: (() -> Unit)? = null,
    onAddSubTag: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    val hasChildren = node.children.isNotEmpty()
    val indent = (node.depth * 18).dp
    val hasMenu = onAddPhotos != null || onAddSubTag != null || onRename != null || onDelete != null

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = indent)
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .testTag("tag_tree_row_${node.fullPath}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (hasChildren) {
                IconButton(
                    onClick = onToggleExpand,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Outlined.KeyboardArrowDown else Icons.Default.ChevronRight,
                        contentDescription = if (isExpanded) "Collapse" else "Expand",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else {
                Box(
                    modifier = Modifier.size(30.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (node.isAiTag) Icons.Outlined.AutoAwesome else Icons.Default.Tag,
                        contentDescription = null,
                        tint = if (node.isAiTag) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            TagTreeCover(
                previewUri = node.previewUri,
                isAiTag = node.isAiTag,
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(12.dp))
            )

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1f, fill = false).basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    if (node.isAiTag && hasChildren) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = "AI tag",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
                val subtitle = buildString {
                    append(formatItemCount(node.totalMediaCount))
                    if (hasChildren) {
                        append(" · ${node.children.size} ${if (node.children.size == 1) "sub-tag" else "sub-tags"}")
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }

            if (selectionMode) {
                CatalogueSelectionBadge(selected = selected)
            } else if (hasMenu) {
                if (!selectionMode) {
                    TagTreeOverflowMenu(
                        onOpen = onClick,
                        onAddPhotos = onAddPhotos,
                        onAddSubTag = onAddSubTag,
                        onRename = onRename,
                        onDelete = onDelete
                    )
                }
            } else {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = "Open tag",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TagTreeGridCard(
    node: TagTreeNode,
    masonry: Boolean,
    isExpanded: Boolean,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onToggleExpand: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onAddPhotos: (() -> Unit)? = null,
    onAddSubTag: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    val hasChildren = node.children.isNotEmpty()
    val parentPath = node.fullPath.substringBeforeLast('/', "")
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .testTag("tag_tree_grid_${node.fullPath}"),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (masonry) 0.88f else 1f)
                    .clip(RoundedCornerShape(10.dp))
            ) {
                TagTreeCover(
                    previewUri = node.previewUri,
                    isAiTag = node.isAiTag,
                    modifier = Modifier.fillMaxSize()
                )
                if (node.isAiTag) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.82f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = "AI tag",
                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier
                                .padding(4.dp)
                                .size(12.dp)
                        )
                    }
                }
                if (hasChildren) {
                    Surface(
                        onClick = onToggleExpand,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.82f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "${node.children.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.inverseOnSurface
                            )
                            Icon(
                                imageVector = if (isExpanded) Icons.Outlined.KeyboardArrowDown else Icons.Default.ChevronRight,
                                contentDescription = if (isExpanded) "Collapse sub-tags" else "Expand sub-tags",
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    if (parentPath.isNotBlank()) {
                        Text(
                            text = parentPath,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                    Text(
                        text = formatItemCount(node.totalMediaCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
                TagTreeOverflowMenu(
                    onOpen = onClick,
                    onAddPhotos = onAddPhotos,
                    onAddSubTag = onAddSubTag,
                    onRename = onRename,
                    onDelete = onDelete
                )
            }
        }
    }
}

@Composable
private fun TagTreeCover(
    previewUri: String?,
    isAiTag: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (previewUri != null) {
            AsyncImage(
                model = remember(previewUri, context) {
                    ThumbnailUtils.buildThumbnailRequest(context, previewUri, 240, 240)
                },
                contentDescription = "Tag cover",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(
                imageVector = if (isAiTag) Icons.Outlined.AutoAwesome else Icons.Default.Tag,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun CreateTagDialog(
    presetParentPath: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var tagInput by remember(presetParentPath) {
        mutableStateOf(if (presetParentPath.isNotBlank()) "$presetParentPath/" else "")
    }
    val normalized = remember(tagInput) { MetadataNameNormalizer.normalizeTagPath(tagInput) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (presetParentPath.isNotBlank()) "Add sub-tag" else "New tag")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EmreTextField(
                    value = tagInput,
                    onValueChange = { tagInput = it },
                    label = { Text("Tag name or path") },
                    placeholder = { Text("e.g. Travel/Japan") },
                    singleLine = true,
                    supportingText = { Text("Use / to create nested tags.") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (normalized.isNotEmpty()) onConfirm(normalized) },
                enabled = normalized.isNotEmpty()
            ) {
                Text("Select photos")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun RenameTagDialog(
    node: TagTreeNode,
    existingTagPathsLower: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var renameText by remember(node.fullPath) { mutableStateOf(node.fullPath) }
    val normalized = remember(renameText) { MetadataNameNormalizer.normalizeTagPath(renameText) }
    val isSame = normalized.equals(node.fullPath, ignoreCase = true)
    val willMerge = normalized.isNotEmpty() &&
        !isSame &&
        normalized.lowercase(Locale.ROOT) in existingTagPathsLower

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename / move tag") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EmreTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Tag path") },
                    singleLine = true,
                    supportingText = {
                        Text(
                            when {
                                willMerge -> "Matches existing tag \"$normalized\" — tags will be merged."
                                node.children.isNotEmpty() -> "Sub-tags under \"${node.fullPath}\" will move with it."
                                else -> "Use / to nest under another tag."
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (normalized.isNotEmpty() && !isSame) onConfirm(normalized) },
                enabled = normalized.isNotEmpty() && !isSame
            ) {
                Text(if (willMerge) "Merge" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun DeleteTagDialog(
    node: TagTreeNode,
    onDismiss: () -> Unit,
    onConfirm: (Boolean) -> Unit
) {
    val hasChildren = node.children.isNotEmpty()
    var includeDescendants by remember(node.fullPath) { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete tag?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Remove \"${node.fullPath}\" from ${formatItemCount(node.totalMediaCount)}? Photos and videos on your device won't be deleted."
                )
                if (hasChildren) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { includeDescendants = !includeDescendants }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(
                            checked = includeDescendants,
                            onCheckedChange = { includeDescendants = it }
                        )
                        Text(
                            text = "Also remove ${node.children.size} ${if (node.children.size == 1) "sub-tag" else "sub-tags"}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(if (hasChildren) includeDescendants else false) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun AddPhotosToTagDialog(
    tagPath: String,
    allMedia: List<MediaItem>,
    alreadyTaggedUris: Set<String>,
    onDismiss: () -> Unit,
    onAddSelected: (List<String>) -> Unit
) {
    var selectedUris by remember(tagPath) { mutableStateOf<Set<String>>(emptySet()) }
    var searchQuery by remember(tagPath) { mutableStateOf("") }
    val candidateMedia = remember(allMedia, alreadyTaggedUris) {
        allMedia.filterNot { it.uri in alreadyTaggedUris }
    }
    val filteredCandidates = remember(candidateMedia, searchQuery) {
        val q = searchQuery.trim()
        if (q.isBlank()) candidateMedia
        else candidateMedia.filter {
            FuzzySearchMatcher.matchesAny(q, it.name, it.relativePath)
        }
    }
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Add to #$tagPath",
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        },
        text = {
            if (candidateMedia.isEmpty()) {
                Text("All available photos and videos already have this tag.")
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EmreTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Filter by name or folder…") },
                        singleLine = true,
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Clear filter", modifier = Modifier.size(18.dp))
                                }
                            }
                        } else null,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                    ) {
                        if (filteredCandidates.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "No matching media found.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyVerticalGrid(
                                flingBehavior = rememberGalleryFlingBehavior(),
                                columns = GridCells.Fixed(3),
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(filteredCandidates, key = { it.id }) { item ->
                                    val isSelected = item.uri in selectedUris
                                    Box(
                                        modifier = Modifier
                                            .aspectRatio(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                selectedUris = if (isSelected) {
                                                    selectedUris - item.uri
                                                } else {
                                                    selectedUris + item.uri
                                                }
                                            }
                                    ) {
                                        AsyncImage(
                                            model = remember(item.uri, context) {
                                                ThumbnailUtils.buildThumbnailRequest(context, item.uri)
                                            },
                                            contentDescription = item.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        if (item.isVideo) {
                                            Icon(
                                                imageVector = Icons.Default.Videocam,
                                                contentDescription = "Video",
                                                tint = Color.White,
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(4.dp)
                                                    .size(16.dp)
                                            )
                                        }
                                        if (isSelected) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.CheckCircle,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(28.dp)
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
        },
        confirmButton = {
            if (candidateMedia.isNotEmpty()) {
                Button(
                    onClick = { onAddSelected(selectedUris.toList()) },
                    enabled = selectedUris.isNotEmpty()
                ) {
                    Text(if (selectedUris.isEmpty()) "Add" else "Add (${selectedUris.size})")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private val tagTreeDateFormats = ThreadLocal.withInitial {
    HashMap<String, SimpleDateFormat>()
}

private fun formatTagTreeDate(timestampMillis: Long, pattern: String): String {
    if (timestampMillis <= 0L) return "Unknown date"
    val locale = Locale.getDefault()
    val key = "${locale.toLanguageTag()}|$pattern"
    val formatter = tagTreeDateFormats.get()!!.getOrPut(key) {
        SimpleDateFormat(pattern, locale)
    }
    return formatter.format(Date(timestampMillis))
}

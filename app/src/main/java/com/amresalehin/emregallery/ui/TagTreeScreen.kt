package com.amresalehin.emregallery.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

data class TagTreeNode(
    val fullPath: String,
    val name: String,
    val depth: Int,
    val directMediaUris: Set<String>,
    val totalMediaCount: Int,
    val previewUri: String?,
    val isAiTag: Boolean,
    val children: List<TagTreeNode>
)

internal fun buildTagTree(
    customTagsMap: Map<String, Set<String>>,
    aiTagsMap: Map<String, Set<String>> = emptyMap(),
    validMediaUris: Set<String>? = null
): List<TagTreeNode> {
    class MutableNode(
        val fullPath: String,
        val name: String,
        val depth: Int,
        var isAiTag: Boolean
    ) {
        val directUris = LinkedHashSet<String>()
        val children = LinkedHashMap<String, MutableNode>()
    }

    val roots = LinkedHashMap<String, MutableNode>()

    fun insertTag(rawTag: String, mediaUri: String, isAi: Boolean) {
        if (validMediaUris != null && mediaUri !in validMediaUris) return
        val segments = rawTag.split('/', ':')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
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
                    depth = idx,
                    isAiTag = isAi
                )
            }
            if (!isAi) node.isAiTag = false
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
            .sortedWith(compareByDescending<TagTreeNode> { it.totalMediaCount }.thenBy { it.name.lowercase(Locale.ROOT) })

        return TagTreeNode(
            fullPath = node.fullPath,
            name = node.name,
            depth = node.depth,
            directMediaUris = node.directUris.toSet(),
            totalMediaCount = allUris.size,
            previewUri = allUris.firstOrNull(),
            isAiTag = node.isAiTag,
            children = frozenChildren
        ) to allUris
    }

    return roots.values
        .map { freeze(it).first }
        .sortedWith(compareByDescending<TagTreeNode> { it.totalMediaCount }.thenBy { it.name.lowercase(Locale.ROOT) })
}

@Composable
fun TagTreeScreen(
    media: List<MediaItem>,
    customTagsMap: Map<String, Set<String>>,
    onOpenTag: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val lightAppearance = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val pageBackground = if (lightAppearance) Color(0xFFF7F7F7) else MaterialTheme.colorScheme.background
    val cardBackground = if (lightAppearance) Color.White else MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(
        1.dp,
        if (lightAppearance) Color(0xFFE5E7EB) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )

    var searchQuery by remember { mutableStateOf("") }
    var includeAiTags by remember { mutableStateOf(true) }
    var aiTagsMap by remember { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var expandedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }

    val validUris = remember(media) { media.mapTo(HashSet(media.size)) { it.uri } }

    LaunchedEffect(context, validUris.size) {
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

    val treeRoots = remember(customTagsMap, aiTagsMap, includeAiTags, validUris) {
        buildTagTree(
            customTagsMap = customTagsMap,
            aiTagsMap = if (includeAiTags) aiTagsMap else emptyMap(),
            validMediaUris = validUris
        )
    }

    val filteredRoots = remember(treeRoots, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        if (q.isBlank()) {
            treeRoots
        } else {
            fun filterNode(node: TagTreeNode): TagTreeNode? {
                val matchedChildren = node.children.mapNotNull(::filterNode)
                val selfMatch = node.name.lowercase(Locale.ROOT).contains(q) ||
                    node.fullPath.lowercase(Locale.ROOT).contains(q)
                return if (selfMatch || matchedChildren.isNotEmpty()) {
                    node.copy(children = matchedChildren)
                } else null
            }
            treeRoots.mapNotNull(::filterNode)
        }
    }

    val flattenedVisible = remember(filteredRoots, expandedPaths, searchQuery) {
        val forceExpand = searchQuery.isNotBlank()
        val out = ArrayList<TagTreeNode>()
        fun walk(node: TagTreeNode) {
            out += node
            if (node.children.isNotEmpty() && (forceExpand || node.fullPath in expandedPaths)) {
                node.children.forEach(::walk)
            }
        }
        filteredRoots.forEach(::walk)
        out
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
            .testTag("tag_tree_screen")
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 72.dp,
                bottom = navBarBottom + 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Search & AI filter bar
            item(key = "tag_tree_controls") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        shape = CircleShape,
                        color = cardBackground,
                        border = cardBorder,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Box(modifier = Modifier.weight(1f)) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Filter tags…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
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
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = includeAiTags,
                            onClick = { includeAiTags = !includeAiTags },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            label = { Text("Include AI tags", style = MaterialTheme.typography.labelMedium) }
                        )
                        if (treeRoots.any { it.children.isNotEmpty() }) {
                            val allBranchPaths = remember(treeRoots) {
                                buildSet {
                                    fun collect(n: TagTreeNode) {
                                        if (n.children.isNotEmpty()) {
                                            add(n.fullPath)
                                            n.children.forEach(::collect)
                                        }
                                    }
                                    treeRoots.forEach(::collect)
                                }
                            }
                            val allExpanded = allBranchPaths.isNotEmpty() && expandedPaths.containsAll(allBranchPaths)
                            FilterChip(
                                selected = allExpanded,
                                onClick = {
                                    expandedPaths = if (allExpanded) emptySet() else allBranchPaths
                                },
                                label = {
                                    Text(
                                        if (allExpanded) "Collapse all" else "Expand all",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            )
                        }
                    }
                }
            }

            if (flattenedVisible.isEmpty()) {
                item(key = "tag_tree_empty") {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = cardBackground,
                        border = cardBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tag,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(34.dp)
                            )
                            Text(
                                text = if (searchQuery.isNotBlank()) "No matching tags" else "No tags yet",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Add tags like Travel/Japan on any photo to build a nested tag tree.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(flattenedVisible, key = { it.fullPath }) { node ->
                    val hasChildren = node.children.isNotEmpty()
                    val isExpanded = searchQuery.isNotBlank() || node.fullPath in expandedPaths
                    val indent = (node.depth * 18).dp

                    Surface(
                        onClick = { onOpenTag(node.fullPath) },
                        shape = RoundedCornerShape(18.dp),
                        color = cardBackground,
                        border = cardBorder,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = indent)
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
                                    onClick = {
                                        expandedPaths = if (node.fullPath in expandedPaths) {
                                            expandedPaths - node.fullPath
                                        } else {
                                            expandedPaths + node.fullPath
                                        }
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.ChevronRight,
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
                                        imageVector = if (node.isAiTag) Icons.Default.AutoAwesome else Icons.Default.Tag,
                                        contentDescription = null,
                                        tint = if (node.isAiTag) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            if (node.previewUri != null) {
                                AsyncImage(
                                    model = node.previewUri,
                                    contentDescription = node.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = node.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subtitle = buildString {
                                    append("${node.totalMediaCount} ${if (node.totalMediaCount == 1) "item" else "items"}")
                                    if (hasChildren) {
                                        append(" · ${node.children.size} ${if (node.children.size == 1) "sub-tag" else "sub-tags"}")
                                    }
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        // Floating Top Bar matching app screens
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            ) {
                Text(
                    text = "Tag Tree",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }

            Spacer(Modifier.size(44.dp))
        }
    }
}

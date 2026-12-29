package com.amresalehin.emre.bookmarks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emre.core.ui.rememberAutoHideFilterRow
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.notes.TagSourceFilter
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BookmarksTagsTab(
    clips: List<WebClipRecord>,
    tagsTabSearchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    tagsSourceFilter: TagSourceFilter,
    onSourceFilterChange: (TagSourceFilter) -> Unit,
    tagsSortOrder: String,
    onSortOrderChange: (String) -> Unit,
    tagsGridMode: Boolean,
    onToggleGridMode: () -> Unit,
    expandedTagPaths: Set<String>,
    onExpandedTagPathsChange: (Set<String>) -> Unit,
    activeTagFilter: String?,
    isPullRefreshing: Boolean,
    onPullRefresh: () -> Unit,
    onBack: () -> Unit,
    onSelectTag: (String) -> Unit,
    onRenameTagClick: (String) -> Unit,
    onDeleteTagClick: (String) -> Unit,
    onTidyTagsClick: () -> Unit,
    embedded: Boolean = false
) {
    val context = LocalContext.current
    var showTagsSortMenu by remember { mutableStateOf(false) }
    val tagsListState = rememberLazyListState()
    val showTagsFilterRow = rememberAutoHideFilterRow(
        listState = tagsListState,
        enabled = !tagsGridMode,
        resetKey = Pair(tagsSourceFilter, tagsGridMode)
    )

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
    val flatNodes = remember(filteredRoots, expandedTagPaths, forceExpand) {
        flattenBookmarkTagTree(filteredRoots, expandedTagPaths, forceExpand)
    }
    val allExpanded = allBranchPaths.isNotEmpty() && expandedTagPaths.containsAll(allBranchPaths)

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
                if (embedded) {
                    Box(
                        modifier = Modifier.size(34.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    IconButton(
                        onClick = {
                            if (tagsTabSearchQuery.isNotEmpty()) {
                                onSearchQueryChange("")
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
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                    BasicTextField(
                        value = tagsTabSearchQuery,
                        onValueChange = onSearchQueryChange,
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
                        onClick = { onSearchQueryChange("") },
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
                        onClick = onToggleGridMode,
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
                                        onSortOrderChange(key)
                                        showTagsSortMenu = false
                                    }
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Tidy tags") },
                                onClick = {
                                    showTagsSortMenu = false
                                    onTidyTagsClick()
                                }
                            )
                        }
                    }
                }
            }
        }

        // Source Filter Pills (All / Custom / AI) + Expand/Collapse All — auto-hides on scroll down
        AnimatedVisibility(
            visible = showTagsFilterRow,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            CenteredScrollablePillRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                spacing = 8.dp,
                outlinedRow = false
            ) {
                TagSourceFilter.entries.forEach { filter ->
                    val selected = tagsSourceFilter == filter
                    Surface(
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .clickable { onSourceFilterChange(filter) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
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
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .clickable {
                                onExpandedTagPathsChange(if (allExpanded) emptySet() else allBranchPaths)
                            }
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp),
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
                    onPullRefresh()
                },
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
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
                                    onClick = { onSelectTag(node.fullPath) },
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
                                                    onRenameTagClick(node.fullPath)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                                leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                                onClick = {
                                                    nodeMenuExpanded = false
                                                    onDeleteTagClick(node.fullPath)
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
                                        softWrap = false,
                                        modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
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
                    onPullRefresh()
                },
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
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
                    state = tagsListState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 104.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(flatNodes, key = { "btag_list_${it.fullPath.lowercase(Locale.ROOT)}" }) { node ->
                        val isActive = activeTagFilter.equals(node.fullPath, ignoreCase = true)
                        val isExpanded = forceExpand || node.fullPath in expandedTagPaths
                        val tagHaptic = LocalHapticFeedback.current
                        var nodeMenuExpanded by remember { mutableStateOf(false) }
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (isActive) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (node.depth * 18).dp)
                                .clip(RoundedCornerShape(18.dp))
                                .combinedClickable(
                                    onClick = { onSelectTag(node.fullPath) },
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
                                            onExpandedTagPathsChange(
                                                if (node.fullPath in expandedTagPaths) {
                                                    expandedTagPaths - node.fullPath
                                                } else {
                                                    expandedTagPaths + node.fullPath
                                                }
                                            )
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isExpanded) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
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
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                                                onRenameTagClick(node.fullPath)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                            onClick = {
                                                nodeMenuExpanded = false
                                                onDeleteTagClick(node.fullPath)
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

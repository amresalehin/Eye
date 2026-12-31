package com.amresalehin.emre.bookmarks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.notes.TagSourceFilter
import java.util.Locale
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.CheckCircle
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar
import com.amresalehin.emre.gallery.albums.CollectionSelectionTopBar

/**
 * Unified Organize hub for Bookmarks (Lists, Smart Lists, Tags, Highlights, and Bin),
 * keeping primary navigation focused and moving collection management out of Settings.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BookmarksOrganizeTab(
    selectedSection: OrganizeSection,
    onSelectSection: (OrganizeSection) -> Unit,
    clips: List<WebClipRecord>,
    trashedClips: List<WebClipRecord>,
    allHighlights: List<ClipHighlight>,
    lists: List<BookmarkList>,
    smartLists: List<SmartBookmarkList>,
    tagsTabSearchQuery: String,
    onTagsSearchQueryChange: (String) -> Unit,
    tagsSourceFilter: TagSourceFilter,
    onTagsSourceFilterChange: (TagSourceFilter) -> Unit,
    tagsSortOrder: String,
    onTagsSortOrderChange: (String) -> Unit,
    tagsGridMode: Boolean,
    onToggleTagsGridMode: () -> Unit,
    expandedTagPaths: Set<String>,
    onExpandedTagPathsChange: (Set<String>) -> Unit,
    activeTagFilter: String?,
    isPullRefreshing: Boolean,
    onPullRefresh: () -> Unit,
    onBack: () -> Unit,
    onOpenListFilter: (BookmarkList) -> Unit,
    onAddListClick: () -> Unit,
    onEditListClick: (BookmarkList) -> Unit,
    onDeleteListClick: (BookmarkList) -> Unit,
    onOpenSmartListFilter: (SmartBookmarkList) -> Unit,
    onAddSmartListClick: () -> Unit,
    onEditSmartListClick: (SmartBookmarkList) -> Unit,
    onDeleteSmartListClick: (SmartBookmarkList) -> Unit,
    onSelectTag: (String) -> Unit,
    onRenameTagClick: (String) -> Unit,
    onDeleteTagClick: (String) -> Unit,
    onTidyTagsClick: () -> Unit,
    onOpenClip: (WebClipRecord) -> Unit,
    onEmptyTrashClick: () -> Unit,
    onRestoreClip: (WebClipRecord) -> Unit,
    onDeleteClipForever: (WebClipRecord) -> Unit
) {
    var highlightQuery by remember { mutableStateOf("") }
    val activeClips = remember(clips) { clips.filterNot { it.isArchived } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("bookmarks_organize_screen")
    ) {
        // Compact top bar: Back button + inline Emre pill switcher (no redundant "Organize" header)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                onClick = onBack,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            BookmarkPillSwitchTrack(
                height = 44.dp,
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                modifier = Modifier.weight(1f)
            ) {
                OrganizeSection.entries.forEach { section ->
                    val selected = selectedSection == section
                    val countBadge = when (section) {
                        OrganizeSection.LISTS -> lists.size + smartLists.size
                        OrganizeSection.HIGHLIGHTS -> allHighlights.size
                        OrganizeSection.BIN -> trashedClips.size
                        OrganizeSection.TAGS -> 0
                    }
                    BookmarkPillSwitchItem(
                        selected = selected,
                        onClick = { onSelectSection(section) },
                        modifier = Modifier.testTag("bookmarks_organize_pill_${section.name.lowercase(Locale.ROOT)}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = section.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                            if (countBadge > 0) {
                                Text(
                                    text = countBadge.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.72f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                    },
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            if (selectedSection == OrganizeSection.BIN && trashedClips.isNotEmpty()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = onEmptyTrashClick,
                    modifier = Modifier.height(44.dp)
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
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

        when (selectedSection) {
            OrganizeSection.LISTS -> {
                var selectedOrganizeKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
                val isListSelectionMode = selectedOrganizeKeys.isNotEmpty()
                val allOrganizeKeys = remember(lists, smartLists) {
                    lists.map { "list:${it.id}" } + smartLists.map { "smart:${it.id}" }
                }
                BackHandler(enabled = isListSelectionMode) { selectedOrganizeKeys = emptySet() }

                Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = if (isListSelectionMode) 68.dp else 8.dp,
                            bottom = 104.dp
                        ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Lists card
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    SettingsSectionHeader("Lists (${lists.size})")
                                }
                                TextButton(onClick = onAddListClick) {
                                    Text("Add", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            if (lists.isEmpty()) {
                                Text(
                                    text = "No lists yet",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                                )
                            } else {
                                lists.forEachIndexed { index, list ->
                                    val targetIds = WebClipperEngine.collectListAndDescendantIds(lists, list.id)
                                    val itemCount = activeClips.count { c -> c.listIds.any { it in targetIds } }
                                    val displayPath = WebClipperEngine.formatListDisplayPath(lists, list.id)
                                    val listKey = "list:${list.id}"
                                    val isRowSelected = listKey in selectedOrganizeKeys
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                if (isRowSelected) MaterialTheme.colorScheme.surfaceContainerHighest
                                                else androidx.compose.ui.graphics.Color.Transparent
                                            )
                                            .combinedClickable(
                                                onClick = {
                                                    if (isListSelectionMode) {
                                                        selectedOrganizeKeys = if (isRowSelected) {
                                                            selectedOrganizeKeys - listKey
                                                        } else {
                                                            selectedOrganizeKeys + listKey
                                                        }
                                                    } else {
                                                        onOpenListFilter(list)
                                                    }
                                                },
                                                onLongClick = {
                                                    selectedOrganizeKeys = if (isRowSelected) {
                                                        selectedOrganizeKeys - listKey
                                                    } else {
                                                        selectedOrganizeKeys + listKey
                                                    }
                                                }
                                            )
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Folder,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = displayPath,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .weight(1f)
                                                .basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        Text(
                                            text = itemCount.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        IconButton(
                                            onClick = { onEditListClick(list) },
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
                                            onClick = { onDeleteListClick(list) },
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
                                    if (index < lists.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 14.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Smart Lists card
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    SettingsSectionHeader("Smart Lists (${smartLists.size})")
                                }
                                TextButton(onClick = onAddSmartListClick) {
                                    Text("Add", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            if (smartLists.isEmpty()) {
                                Text(
                                    text = "No smart lists yet",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                                )
                            } else {
                                smartLists.forEachIndexed { index, smart ->
                                    val matchCount = activeClips.count { WebClipperEngine.matchesSmartList(it, smart) }
                                    val criteria = buildList {
                                        if (smart.query.isNotBlank()) add("\"${smart.query}\"")
                                        smart.tag?.let { add(it) }
                                        smart.clipType?.let { add(it.uppercase(Locale.ROOT)) }
                                        if (smart.unreadOnly) add("Unread")
                                        if (smart.pinnedOnly) add("Pinned")
                                        smart.maxReadingMinutes?.let { add("≤${it}m") }
                                    }.joinToString(" • ")
                                    val smartKey = "smart:${smart.id}"
                                    val isSmartSelected = smartKey in selectedOrganizeKeys
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                if (isSmartSelected) MaterialTheme.colorScheme.surfaceContainerHighest
                                                else androidx.compose.ui.graphics.Color.Transparent
                                            )
                                            .combinedClickable(
                                                onClick = {
                                                    if (isListSelectionMode) {
                                                        selectedOrganizeKeys = if (isSmartSelected) {
                                                            selectedOrganizeKeys - smartKey
                                                        } else {
                                                            selectedOrganizeKeys + smartKey
                                                        }
                                                    } else {
                                                        onOpenSmartListFilter(smart)
                                                    }
                                                },
                                                onLongClick = {
                                                    selectedOrganizeKeys = if (isSmartSelected) {
                                                        selectedOrganizeKeys - smartKey
                                                    } else {
                                                        selectedOrganizeKeys + smartKey
                                                    }
                                                }
                                            )
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = smart.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            if (criteria.isNotBlank()) {
                                                Text(
                                                    text = criteria,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                )
                                            }
                                        }
                                        Text(
                                            text = matchCount.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        IconButton(
                                            onClick = { onEditSmartListClick(smart) },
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
                                            onClick = { onDeleteSmartListClick(smart) },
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
                                    if (index < smartLists.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 14.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (isListSelectionMode) {
                    CollectionSelectionTopBar(
                        selectedCount = selectedOrganizeKeys.size,
                        allSelected = allOrganizeKeys.isNotEmpty() && selectedOrganizeKeys.size == allOrganizeKeys.size,
                        onClose = { selectedOrganizeKeys = emptySet() },
                        onToggleSelectAll = {
                            selectedOrganizeKeys = if (selectedOrganizeKeys.size == allOrganizeKeys.size) {
                                emptySet()
                            } else {
                                allOrganizeKeys.toSet()
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                    CollectionSelectionActionBar(
                        actions = listOf(
                            CatalogueSelectionAction(
                                label = "Delete",
                                icon = Icons.Outlined.Delete,
                                isDestructive = true,
                                onClick = {
                                    val selectedLists = lists.filter { "list:${it.id}" in selectedOrganizeKeys }
                                    val selectedSmarts = smartLists.filter { "smart:${it.id}" in selectedOrganizeKeys }
                                    selectedOrganizeKeys = emptySet()
                                    selectedLists.forEach(onDeleteListClick)
                                    selectedSmarts.forEach(onDeleteSmartListClick)
                                }
                            )
                        ),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
                }
            }

            OrganizeSection.TAGS -> {
                BookmarksTagsTab(
                    clips = clips,
                    tagsTabSearchQuery = tagsTabSearchQuery,
                    onSearchQueryChange = onTagsSearchQueryChange,
                    tagsSourceFilter = tagsSourceFilter,
                    onSourceFilterChange = onTagsSourceFilterChange,
                    tagsSortOrder = tagsSortOrder,
                    onSortOrderChange = onTagsSortOrderChange,
                    tagsGridMode = tagsGridMode,
                    onToggleGridMode = onToggleTagsGridMode,
                    expandedTagPaths = expandedTagPaths,
                    onExpandedTagPathsChange = onExpandedTagPathsChange,
                    activeTagFilter = activeTagFilter,
                    isPullRefreshing = isPullRefreshing,
                    onPullRefresh = onPullRefresh,
                    onBack = onBack,
                    onSelectTag = onSelectTag,
                    onRenameTagClick = onRenameTagClick,
                    onDeleteTagClick = onDeleteTagClick,
                    onTidyTagsClick = onTidyTagsClick,
                    embedded = true
                )
            }

            OrganizeSection.HIGHLIGHTS -> {
                val filteredHighlights = remember(allHighlights, highlightQuery) {
                    val q = highlightQuery.trim().lowercase(Locale.ROOT)
                    if (q.isEmpty()) allHighlights
                    else allHighlights.filter { h ->
                        "${h.text} ${h.note.orEmpty()} ${h.clipTitle} ${h.clipDomain}".lowercase(Locale.ROOT).contains(q)
                    }
                }
                Column(modifier = Modifier.fillMaxSize()) {
                    if (allHighlights.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .height(46.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                    if (highlightQuery.isEmpty()) {
                                        Text(
                                            text = "Search highlights",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    BasicTextField(
                                        value = highlightQuery,
                                        onValueChange = { highlightQuery = it },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurface
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (highlightQuery.isNotEmpty()) {
                                    IconButton(
                                        onClick = { highlightQuery = "" },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "Clear",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (filteredHighlights.isEmpty()) {
                        EmptyBookmarksPlaceholder(
                            title = if (highlightQuery.isBlank()) "No highlights" else "No matching highlights"
                        )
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
                                        if (target != null) onOpenClip(target)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            OrganizeSection.BIN -> {
                BookmarksBinTab(
                    trashedClips = trashedClips,
                    isPullRefreshing = isPullRefreshing,
                    onPullRefresh = onPullRefresh,
                    onBack = onBack,
                    onEmptyTrashClick = onEmptyTrashClick,
                    onOpenClip = onOpenClip,
                    onRestoreClip = onRestoreClip,
                    onDeleteClipForever = onDeleteClipForever,
                    embedded = true
                )
            }
        }
    }
}

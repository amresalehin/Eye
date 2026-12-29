package com.amresalehin.emre.bookmarks

import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.ui.EmreMicIcon
import com.amresalehin.emre.core.ui.rememberVoiceInputController
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun BookmarksTopBar(
    isSelectionMode: Boolean,
    isInTrashView: Boolean,
    selectedCount: Int,
    isCapturingBulkScreenshots: Boolean,
    searchQuery: String,
    isSearchFocused: Boolean,
    omnibarUrl: String?,
    clipboardUrlCandidate: String?,
    onSearchQueryChange: (String) -> Unit,
    onSearchFocusChange: (Boolean) -> Unit,
    onClipboardCandidateChange: (String?) -> Unit,
    onBack: () -> Unit,
    onCancelSelection: () -> Unit,
    onRestoreSelected: () -> Unit,
    onDeleteSelectedForever: () -> Unit,
    onBulkToggleRead: () -> Unit,
    onBulkTagClick: () -> Unit,
    onBulkCaptureScreenshots: () -> Unit,
    onBulkToggleArchive: () -> Unit,
    onBulkMoveToTrash: () -> Unit,
    onSaveUrlFromOmnibar: (String) -> Unit,
    onAddUrlClick: () -> Unit,
    onSortClick: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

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
                        onClick = onCancelSelection,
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
                        text = "$selectedCount selected",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    )
                    if (isInTrashView) {
                        IconButton(
                            onClick = onRestoreSelected,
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
                            onClick = onDeleteSelectedForever,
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
                            onClick = onBulkToggleRead,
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
                            onClick = onBulkTagClick,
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
                            onClick = onBulkCaptureScreenshots,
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
                            onClick = onBulkToggleArchive,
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
                            onClick = onBulkMoveToTrash,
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
                                onSearchQueryChange("")
                                onSearchFocusChange(false)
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

                    val submitOmnibarUrl: (String) -> Unit = { targetUrl ->
                        onSearchQueryChange("")
                        onSearchFocusChange(false)
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        onSaveUrlFromOmnibar(targetUrl)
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
                            onValueChange = onSearchQueryChange,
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
                                    omnibarUrl?.let(submitOmnibarUrl) ?: keyboardController?.hide()
                                },
                                onSearch = {
                                    omnibarUrl?.let(submitOmnibarUrl) ?: keyboardController?.hide()
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { focusState ->
                                    onSearchFocusChange(focusState.isFocused)
                                    if (focusState.isFocused) {
                                        onClipboardCandidateChange(
                                            extractSavableUrlOrNull(clipboard.getText()?.text)
                                        )
                                    }
                                }
                                .testTag("bookmarks_search_input")
                        )
                    }

                    val bookmarksVoice = rememberVoiceInputController(
                        onPartialResult = onSearchQueryChange,
                        onFinalResult = onSearchQueryChange,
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
                                    .clickable { submitOmnibarUrl(omnibarUrl) }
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
                            onClick = { onSearchQueryChange("") },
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
                            onClick = onAddUrlClick,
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
                            onClick = onSortClick,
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
    if (!isSelectionMode && isSearchFocused && searchQuery.isEmpty() && clipboardUrlCandidate != null) {
        val displayHost = remember(clipboardUrlCandidate) {
            clipboardUrlCandidate.substringAfter("://").removePrefix("www.").take(42)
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
                        val target = clipboardUrlCandidate
                        onClipboardCandidateChange(null)
                        onSearchQueryChange("")
                        onSearchFocusChange(false)
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        onSaveUrlFromOmnibar(target)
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
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
            }
        }
    }
}

/**
 * Shared Emre-Style pill switch track matching [com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow]:
 * outer bordered CircleShape track (`surfaceContainerLow`), solid `inverseSurface` active pill,
 * and `Color.Transparent` inactive pills.
 */
@Composable
internal fun BookmarkPillSwitchTrack(
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 40.dp,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f),
    tonalElevation: androidx.compose.ui.unit.Dp = 0.dp,
    shadowElevation: androidx.compose.ui.unit.Dp = 0.dp,
    content: @Composable () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        CenteredScrollablePillRow(
            modifier = Modifier.fillMaxSize(),
            rowModifier = Modifier.fillMaxHeight(),
            spacing = 4.dp,
            contentPadding = PaddingValues(3.dp),
            outlinedRow = false,
            content = content
        )
    }
}

@Composable
internal fun BookmarkPillSwitchItem(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
        modifier = modifier.fillMaxHeight()
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            content()
        }
    }
}

@Composable
internal fun BookmarksFilterPillRow(
    filterPills: List<Pair<String, Int>>,
    tagFilterPills: List<Pair<String, Int>>,
    activeFilter: String,
    activeTagFilter: String?,
    onSelectFilter: (String) -> Unit,
    onSelectTagFilter: (String?) -> Unit
) {
    BookmarkPillSwitchTrack(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
    ) {
        activeTagFilter?.takeIf { selected ->
            tagFilterPills.none { it.first.equals(selected, ignoreCase = true) }
        }?.let { tag ->
            BookmarkPillSwitchItem(
                selected = true,
                onClick = { onSelectTagFilter(null) }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        maxLines = 1,
                        softWrap = false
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
            BookmarkPillSwitchItem(
                selected = selected,
                onClick = { onSelectFilter(label) }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = displayLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = "$count",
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
        tagFilterPills.forEach { (tag, count) ->
            val selected = activeTagFilter.equals(tag, ignoreCase = true)
            BookmarkPillSwitchItem(
                selected = selected,
                onClick = { onSelectTagFilter(if (selected) null else tag) }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = count.toString(),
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

@Composable
internal fun BookmarksFailedBanner(
    failedCount: Int,
    onRetryAll: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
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
                text = "$failedCount failed",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRetryAll) {
                Text(
                    text = "Retry all",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BookmarksHomeFeed(
    listState: LazyListState = rememberLazyListState(),
    staggeredGridState: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
    isPullRefreshing: Boolean,
    onPullRefresh: () -> Unit,
    isInHighlightsView: Boolean,
    allHighlights: List<ClipHighlight>,
    clips: List<WebClipRecord>,
    displayedResults: List<Pair<WebClipRecord, String?>>,
    searchQuery: String,
    layoutMode: BookmarkLayoutMode,
    selectedPaths: Set<String>,
    thumbnailAspectRatios: SnapshotStateMap<String, Float>,
    onTagClick: (String) -> Unit,
    onOpenClip: (WebClipRecord) -> Unit,
    onToggleSelect: (String) -> Unit,
    onMoreClick: (WebClipRecord) -> Unit = {},
    onSwipeArchive: (WebClipRecord) -> Unit = {},
    onSwipeTrash: (WebClipRecord) -> Unit = {}
) {
    val isSelectionMode = selectedPaths.isNotEmpty()
    val bookmarksHaptic = LocalHapticFeedback.current
    val bookmarksPullRefreshState = rememberPullToRefreshState()
    val feedScope = rememberCoroutineScope()
    val showBackToTop by remember(listState, staggeredGridState, layoutMode) {
        derivedStateOf {
            if (layoutMode == BookmarkLayoutMode.MOSAIC) {
                staggeredGridState.firstVisibleItemIndex > 3
            } else {
                listState.firstVisibleItemIndex > 4
            }
        }
    }

    PullToRefreshBox(
        isRefreshing = isPullRefreshing,
        onRefresh = {
            bookmarksHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onPullRefresh()
        },
        modifier = Modifier
            .fillMaxSize()
            .weight(1f),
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
                    state = listState,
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
        } else if (displayedResults.isEmpty()) {
            EmptyBookmarksPlaceholder(
                title = if (searchQuery.isBlank()) "No bookmarks" else "No results"
            )
        } else if (layoutMode == BookmarkLayoutMode.LIST) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("bookmarks_grid")
            ) {
                items(displayedResults, key = { it.first.file.absolutePath }) { (clip, matchSnippet) ->
                    val isSelected = clip.file.absolutePath in selectedPaths
                    if (isSelectionMode) {
                        WebClipBookmarkListRow(
                            clip = clip,
                            matchSnippet = matchSnippet,
                            isSelected = isSelected,
                            onTagClick = onTagClick,
                            onClick = { onToggleSelect(clip.file.absolutePath) },
                            onLongClick = { onToggleSelect(clip.file.absolutePath) }
                        )
                    } else {
                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { value ->
                                when (value) {
                                    SwipeToDismissBoxValue.StartToEnd -> {
                                        bookmarksHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onSwipeArchive(clip)
                                        false
                                    }
                                    SwipeToDismissBoxValue.EndToStart -> {
                                        bookmarksHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onSwipeTrash(clip)
                                        false
                                    }
                                    SwipeToDismissBoxValue.Settled -> false
                                }
                            }
                        )
                        SwipeToDismissBox(
                            state = dismissState,
                            enableDismissFromStartToEnd = true,
                            enableDismissFromEndToStart = true,
                            backgroundContent = {
                                val direction = dismissState.dismissDirection
                                val isTrashDir = direction == SwipeToDismissBoxValue.EndToStart
                                val bgColor = when (direction) {
                                    SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.surfaceContainerHighest
                                    SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
                                    SwipeToDismissBoxValue.Settled -> MaterialTheme.colorScheme.surfaceContainerLow
                                }
                                val iconTint = if (isTrashDir) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(bgColor)
                                        .padding(horizontal = 20.dp),
                                    contentAlignment = if (isTrashDir) Alignment.CenterEnd else Alignment.CenterStart
                                ) {
                                    if (direction != SwipeToDismissBoxValue.Settled) {
                                        Icon(
                                            imageVector = if (isTrashDir) {
                                                Icons.Outlined.Delete
                                            } else if (clip.isArchived) {
                                                Icons.Outlined.Unarchive
                                            } else {
                                                Icons.Outlined.Archive
                                            },
                                            contentDescription = if (isTrashDir) "Move to bin" else if (clip.isArchived) "Unarchive" else "Archive",
                                            tint = iconTint,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        ) {
                            WebClipBookmarkListRow(
                                clip = clip,
                                matchSnippet = matchSnippet,
                                isSelected = false,
                                onTagClick = onTagClick,
                                onClick = { onOpenClip(clip) },
                                onLongClick = { onToggleSelect(clip.file.absolutePath) },
                                onMoreClick = { onMoreClick(clip) }
                            )
                        }
                    }
                }
            }
        } else if (layoutMode == BookmarkLayoutMode.GRID) {
            // Paired rows with IntrinsicSize.Max ensure both cards in every 2-column row
            // match in total outline height regardless of title, snippet, or tag length.
            val gridRows = remember(displayedResults) { displayedResults.chunked(2) }
            LazyColumn(
                state = listState,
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
                                onTagClick = onTagClick,
                                onClick = {
                                    if (isSelectionMode) onToggleSelect(clip.file.absolutePath)
                                    else onOpenClip(clip)
                                },
                                onLongClick = { onToggleSelect(clip.file.absolutePath) },
                                onMoreClick = if (!isSelectionMode) ({ onMoreClick(clip) }) else null,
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
                                try {
                                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeFile(path, opts)
                                    if (opts.outWidth > 0 && opts.outHeight > 0) {
                                        put(path, (opts.outWidth.toFloat() / opts.outHeight.toFloat()).coerceIn(0.55f, 2.2f))
                                    }
                                } catch (_: Throwable) {
                                    // Ignore unreadable thumbnails
                                }
                            }
                        }
                    }
                    thumbnailAspectRatios.putAll(decoded)
                }
            }

            LazyVerticalStaggeredGrid(
                state = staggeredGridState,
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
                        onTagClick = onTagClick,
                        onClick = {
                            if (isSelectionMode) onToggleSelect(clip.file.absolutePath)
                            else onOpenClip(clip)
                        },
                        onLongClick = { onToggleSelect(clip.file.absolutePath) },
                        onMoreClick = if (!isSelectionMode) ({ onMoreClick(clip) }) else null
                    )
                }
            }
        }
        CollectionBackToTopButton(
            visible = showBackToTop && !isSelectionMode,
            onClick = {
                feedScope.launch {
                    if (layoutMode == BookmarkLayoutMode.MOSAIC) {
                        staggeredGridState.scrollToItem(0)
                    } else {
                        listState.scrollToItem(0)
                    }
                }
            },
            bottomPadding = 92.dp
        )
    }
}

package com.amresalehin.emre.files.explorer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesomeMosaic
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BookmarkRemove
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Videocam
import com.amresalehin.emre.files.converter.ConvertCategory
import com.amresalehin.emre.files.duplicates.CleanupScanMode
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import com.amresalehin.emre.batchorganizer.BatchActionType
import com.amresalehin.emre.batchorganizer.BatchOrganizerRequest
import com.amresalehin.emre.batchorganizer.BatchOrganizerTab
import com.amresalehin.emre.datefixer.DateFixerMode
import com.amresalehin.emre.datefixer.DateFixerRequest
import com.amresalehin.emre.datefixer.DateFixerTab
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.files.telegram.TelegramDriveIcons
import androidx.compose.ui.unit.sp
import java.util.Locale
import com.amresalehin.emre.gallery.albums.CollectionTile
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior

@Composable
fun FilesFloatingTopBar(
    title: String,
    subtitle: String? = null,
    canNavigateUp: Boolean,
    isSearchActive: Boolean,
    searchQuery: String,
    searchPlaceholder: String = "Search in $title…",
    tabCount: Int,
    isCurrentBookmarked: Boolean,
    showHidden: Boolean,
    showOverflow: Boolean,
    onOverflowChange: (Boolean) -> Unit,
    onMenuClick: () -> Unit,
    onNavigateUp: () -> Unit,
    onSearchToggle: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchSubmit: (String) -> Unit = {},
    onOpenViewOptions: () -> Unit,
    onOpenTabs: () -> Unit,
    onToggleHidden: () -> Unit,
    onRefresh: () -> Unit,
    onNewFolder: () -> Unit,
    onNewTextFile: () -> Unit,
    onToggleBookmark: () -> Unit,
    onNewTab: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    if (isSearchActive) {
        val textColor = MaterialTheme.colorScheme.onSurface
        val secondaryColor = MaterialTheme.colorScheme.onSurfaceVariant
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 1.dp,
            shadowElevation = 4.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("files_floating_search_bar")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        keyboardController?.hide()
                        onSearchToggle()
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("files_search_close_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = textColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = secondaryColor,
                    modifier = Modifier
                        .padding(start = 2.dp, end = 8.dp)
                        .size(20.dp)
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = searchPlaceholder,
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                            color = secondaryColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = textColor,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Normal
                        ),
                        cursorBrush = SolidColor(textColor),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                keyboardController?.hide()
                                if (searchQuery.isNotBlank()) {
                                    onSearchSubmit(searchQuery.trim())
                                }
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .testTag("files_search_input")
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { onSearchQueryChange("") },
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("files_search_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Clear search",
                            modifier = Modifier.size(18.dp),
                            tint = secondaryColor
                        )
                    }
                }
                IconButton(
                    onClick = onOpenViewOptions,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("files_search_view_options")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "View, sort and group options",
                        modifier = Modifier.size(20.dp),
                        tint = textColor
                    )
                }
            }
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 4.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("files_floating_top_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = if (canNavigateUp) onNavigateUp else onMenuClick,
                        modifier = Modifier
                            .size(44.dp)
                            .testTag(if (canNavigateUp) "files_up_button" else "open_side_panel")
                    ) {
                        Icon(
                            imageVector = if (canNavigateUp) Icons.Default.ArrowUpward else Icons.Outlined.Menu,
                            contentDescription = if (canNavigateUp) "Up folder" else "Open navigation menu",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(onClick = onSearchToggle)
                            .padding(horizontal = 6.dp)
                            .testTag("files_search_pill_trigger"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "Search files",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }

                    // Merged View, Sort & Group Options button
                    IconButton(
                        onClick = onOpenViewOptions,
                        modifier = Modifier
                            .size(38.dp)
                            .testTag("files_view_options_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = "View, sort and group options",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    // Browser-style tab switcher button: rounded outlined tile with tab count inside
                    IconButton(
                        onClick = onOpenTabs,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("files_tabs_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .border(
                                    BorderStroke(1.6.dp, MaterialTheme.colorScheme.onSurface),
                                    RoundedCornerShape(5.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (tabCount > 99) "99+" else tabCount.toString(),
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = if (tabCount > 99) 8.sp else 11.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                maxLines = 1
                            )
                        }
                    }

                    Box {
                        IconButton(
                            onClick = { onOverflowChange(true) },
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("files_overflow_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = "More options",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        DropdownMenu(
                            expanded = showOverflow,
                            onDismissRequest = { onOverflowChange(false) }
                        ) {
                            DropdownMenuItem(
                                text = { Text("New folder") },
                                leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                                onClick = {
                                    onOverflowChange(false)
                                    onNewFolder()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("New text file") },
                                leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) },
                                onClick = {
                                    onOverflowChange(false)
                                    onNewTextFile()
                                }
                            )
                            if (onNewTab != null) {
                                DropdownMenuItem(
                                    text = { Text("New tab") },
                                    leadingIcon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                                    onClick = {
                                        onOverflowChange(false)
                                        onNewTab()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (isCurrentBookmarked) "Unpin folder" else "Pin folder") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (isCurrentBookmarked) Icons.Default.BookmarkRemove else Icons.Default.BookmarkAdd,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    onOverflowChange(false)
                                    onToggleBookmark()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (showHidden) "Hide dotfiles" else "Show hidden files") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (showHidden) Icons.Default.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    onOverflowChange(false)
                                    onToggleHidden()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Refresh") },
                                leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                                onClick = {
                                    onOverflowChange(false)
                                    onRefresh()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesTabSwitcherSheet(
    tabs: List<FileExplorerTab>,
    activeTabId: String,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: () -> Unit,
    onNewTelegramTab: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 18.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Tabs",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${tabs.size} open",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close tabs overview")
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onNewTab,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("files_new_tab_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New tab", maxLines = 1)
                }
                if (onNewTelegramTab != null) {
                    FilledTonalButton(
                        onClick = onNewTelegramTab,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("files_new_telegram_tab_button")
                    ) {
                        Icon(TelegramDriveIcons.TelegramLogo, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Telegram Drive", maxLines = 1)
                    }
                }
            }

            LazyVerticalGrid(
                flingBehavior = rememberGalleryFlingBehavior(),
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .testTag("files_tabs_grid"),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(tabs, key = { it.id }) { tab ->
                    val isActive = tab.id == activeTabId
                    val tabIcon = when {
                        tab.isTelegramDrive -> TelegramDriveIcons.TelegramLogo
                        tab.activeCategory == FileCategory.IMAGES -> Icons.Default.Image
                        tab.activeCategory == FileCategory.VIDEOS -> Icons.Default.Videocam
                        tab.activeCategory == FileCategory.AUDIO -> Icons.Default.Audiotrack
                        tab.activeCategory == FileCategory.DOCUMENTS -> Icons.Default.Description
                        tab.activeCategory == FileCategory.ARCHIVES -> Icons.Outlined.Archive
                        tab.activeCategory == FileCategory.APKS -> Icons.Default.Apps
                        tab.activeCategory == FileCategory.LARGE_FILES -> Icons.Default.Storage
                        tab.activeCategory == FileCategory.RECENT -> Icons.Default.History
                        tab.isOnLanding || tab.currentPath == tab.volumeRoot -> Icons.Default.Storage
                        else -> Icons.Outlined.Folder
                    }
                    val tabSubtitle = when {
                        tab.isTelegramDrive -> "Cloud storage"
                        tab.activeCategory != null -> "Category"
                        tab.isOnLanding -> "Home"
                        tab.currentPath == tab.volumeRoot -> tab.volumeRoot
                        else -> tab.currentPath.removePrefix(tab.volumeRoot).trimStart('/').ifBlank { tab.currentPath }
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 132.dp)
                            .clickable { onSelectTab(tab.id) }
                            .testTag("files_tab_${tab.id}"),
                        shape = RoundedCornerShape(18.dp),
                        color = if (isActive) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isActive) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            }
                        ),
                        tonalElevation = if (isActive) 1.dp else 0.dp
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = tabIcon,
                                            contentDescription = null,
                                            tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onCloseTab(tab.id) },
                                    modifier = Modifier
                                        .size(32.dp)
                                        .testTag("files_close_tab_${tab.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Close ${tab.displayTitle} tab",
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                            Text(
                                text = tab.displayTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            Text(
                                text = tabSubtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class FilesQuickToolTile(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val testTag: String
)

@Composable
fun FilesQuickToolsRow(
    onOpenScanTool: (CleanupScanMode) -> Unit,
    onOpenAppManager: () -> Unit,
    onOpenTree: () -> Unit,
    onOpenConvertTool: (String, List<ConvertCategory>) -> Unit,
    onOpenBatchOrganizer: (BatchOrganizerRequest) -> Unit = {},
    onOpenDateFixer: (DateFixerRequest) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val tileBackground = MaterialTheme.colorScheme.surfaceContainerHigh
    val tileTint = MaterialTheme.colorScheme.onSurface
    val tools = listOf(
        FilesQuickToolTile(
            "Duplicate",
            "Exact copies",
            Icons.Outlined.Layers,
            { onOpenScanTool(CleanupScanMode.DUPLICATES) },
            "files_tool_duplicates"
        ),
        FilesQuickToolTile(
            "Similar Images",
            "Perceptual photos",
            Icons.Outlined.PhotoLibrary,
            { onOpenScanTool(CleanupScanMode.SIMILAR_IMAGES) },
            "files_tool_similar_images"
        ),
        FilesQuickToolTile(
            "Similar Videos",
            "Visual videos",
            Icons.Outlined.Videocam,
            { onOpenScanTool(CleanupScanMode.SIMILAR_VIDEOS) },
            "files_tool_similar_videos"
        ),
        FilesQuickToolTile(
            "Same Music",
            "Duplicate audio",
            Icons.Outlined.Audiotrack,
            { onOpenScanTool(CleanupScanMode.SAME_MUSIC) },
            "files_tool_same_music"
        ),
        FilesQuickToolTile(
            "Big Files",
            "Largest files",
            Icons.Outlined.Storage,
            { onOpenScanTool(CleanupScanMode.BIG_FILES) },
            "files_tool_big_files"
        ),
        FilesQuickToolTile(
            "Empty Files",
            "Zero-byte files",
            Icons.Outlined.HourglassEmpty,
            { onOpenScanTool(CleanupScanMode.EMPTY_FILES) },
            "files_tool_empty_files"
        ),
        FilesQuickToolTile(
            "Temp Files",
            "Cache & leftovers",
            Icons.Outlined.CleaningServices,
            { onOpenScanTool(CleanupScanMode.TEMPORARY_FILES) },
            "files_tool_temp_files"
        ),
        FilesQuickToolTile(
            "Bad Extensions",
            "Mismatched types",
            Icons.Outlined.Extension,
            { onOpenScanTool(CleanupScanMode.BAD_EXTENSIONS) },
            "files_tool_bad_extensions"
        ),
        FilesQuickToolTile(
            "Broken Files",
            "Corrupted media",
            Icons.Outlined.BrokenImage,
            { onOpenScanTool(CleanupScanMode.BROKEN_FILES) },
            "files_tool_broken_files"
        ),
        FilesQuickToolTile(
            "App Manager",
            "Installed apps & APKs",
            Icons.Outlined.Apps,
            onOpenAppManager,
            "files_tool_app_manager"
        ),
        FilesQuickToolTile(
            "Tree",
            "Disk space analyzer",
            Icons.Outlined.AutoAwesomeMosaic,
            onOpenTree,
            "files_tool_tree"
        ),
        FilesQuickToolTile(
            "PDF Tools",
            "Merge, split & compress",
            Icons.Outlined.PictureAsPdf,
            { onOpenConvertTool("PDF Tools", listOf(ConvertCategory.PDF)) },
            "files_tool_pdf_tools"
        ),
        FilesQuickToolTile(
            "Image Converter",
            "JPG, PNG, WebP & ICO",
            Icons.Outlined.Image,
            { onOpenConvertTool("Image Converter", listOf(ConvertCategory.IMAGE)) },
            "files_tool_image_converter"
        ),
        FilesQuickToolTile(
            "Media Extractor",
            "MP4, M4A, WAV & frames",
            Icons.Outlined.CompareArrows,
            { onOpenConvertTool("Media Extractor", listOf(ConvertCategory.MEDIA)) },
            "files_tool_media_extractor"
        ),
        FilesQuickToolTile(
            "Doc Converter",
            "DOCX, MD, HTML & SRT",
            Icons.Outlined.Description,
            { onOpenConvertTool("Doc Converter", listOf(ConvertCategory.DOCUMENT)) },
            "files_tool_doc_converter"
        ),
        FilesQuickToolTile(
            "Data & Archives",
            "JSON, CSV, XML & ZIP",
            Icons.Outlined.Archive,
            { onOpenConvertTool("Data & Archives", listOf(ConvertCategory.DATA, ConvertCategory.ARCHIVE)) },
            "files_tool_data_archives"
        ),
        FilesQuickToolTile(
            "Batch Rename",
            "Tokens & regex",
            Icons.Outlined.TextFields,
            { onOpenBatchOrganizer(BatchOrganizerRequest(initialTool = BatchActionType.RENAME, standaloneMode = true)) },
            "files_tool_batch_rename"
        ),
        FilesQuickToolTile(
            "Auto-Organize",
            "Folders & SMB rules",
            Icons.Outlined.DriveFileMove,
            { onOpenBatchOrganizer(BatchOrganizerRequest(initialTool = BatchActionType.ORGANIZE, standaloneMode = true)) },
            "files_tool_auto_organize"
        ),
        FilesQuickToolTile(
            "EXIF Editor",
            "Conditional metadata",
            Icons.Outlined.Tune,
            { onOpenBatchOrganizer(BatchOrganizerRequest(initialTool = BatchActionType.EXIF_EDIT, standaloneMode = true)) },
            "files_tool_exif_editor"
        ),
        FilesQuickToolTile(
            "GPX Geotag",
            "GPS from GPX tracks",
            Icons.Outlined.LocationOn,
            { onOpenBatchOrganizer(BatchOrganizerRequest(initialTool = BatchActionType.GPX_GEOTAG, standaloneMode = true)) },
            "files_tool_gpx_geotag"
        ),
        FilesQuickToolTile(
            "Optimize Images",
            "Resize & WebP",
            Icons.Outlined.Photo,
            { onOpenBatchOrganizer(BatchOrganizerRequest(initialTool = BatchActionType.OPTIMIZE_IMAGES, standaloneMode = true)) },
            "files_tool_optimize_images"
        ),
        FilesQuickToolTile(
            "Watchers",
            "Auto folder rules",
            Icons.Outlined.Visibility,
            { onOpenBatchOrganizer(BatchOrganizerRequest(initialTab = BatchOrganizerTab.WATCHERS, standaloneMode = true)) },
            "files_tool_watchers"
        ),
        FilesQuickToolTile(
            "Workflows",
            "Chained actions",
            Icons.Outlined.Bolt,
            { onOpenBatchOrganizer(BatchOrganizerRequest(initialTab = BatchOrganizerTab.WORKFLOWS, standaloneMode = true)) },
            "files_tool_workflows"
        ),
        FilesQuickToolTile(
            "Date Fixer",
            "EXIF, filename & WhatsApp",
            Icons.Outlined.Schedule,
            { onOpenDateFixer(DateFixerRequest(initialTab = DateFixerTab.ASSISTANT)) },
            "files_tool_date_fixer"
        ),
        FilesQuickToolTile(
            "Archive Restore",
            "Takeout, Meta & Snapchat",
            Icons.Outlined.Archive,
            { onOpenDateFixer(DateFixerRequest(initialTab = DateFixerTab.ARCHIVES, initialMode = DateFixerMode.ARCHIVE, standaloneMode = true)) },
            "files_tool_archive_restore"
        ),
        FilesQuickToolTile(
            "UTC Converter",
            "Offsets & timezones",
            Icons.Outlined.Language,
            { onOpenDateFixer(DateFixerRequest(initialTab = DateFixerTab.TOOLS, initialMode = DateFixerMode.UTC_CONVERSION, standaloneMode = true)) },
            "files_tool_utc_converter"
        )
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("files_quick_tools_grid"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        tools.chunked(2).forEach { rowTools ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowTools.forEach { tool ->
                    CollectionTile(
                        title = tool.title,
                        count = tool.subtitle,
                        icon = tool.icon,
                        iconTint = tileTint,
                        iconBg = tileBackground,
                        onClick = tool.onClick,
                        modifier = Modifier
                            .weight(1f)
                            .testTag(tool.testTag)
                    )
                }
                if (rowTools.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun FilesSelectionFloatingBar(
    selectedCount: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAllToggle: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onBatchRename: () -> Unit,
    onCompressZip: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onInvertSelection: (() -> Unit)? = null,
    onMultiProperties: (() -> Unit)? = null,
    onUploadToTelegramDrive: (() -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        tonalElevation = 8.dp,
        shadowElevation = 12.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("files_selection_floating_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("files_selection_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Exit selection",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = "$selectedCount",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                IconButton(
                    onClick = onSelectAllToggle,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("files_selection_select_all_button")
                ) {
                    Icon(
                        imageVector = if (allSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                        contentDescription = if (allSelected) "Deselect all" else "Select all",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (onInvertSelection != null) {
                    IconButton(
                        onClick = onInvertSelection,
                        modifier = Modifier
                            .size(38.dp)
                            .testTag("files_selection_invert_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CompareArrows,
                            contentDescription = "Invert selection",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("files_selection_copy_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy selected",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = onMove,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("files_selection_move_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DriveFileMove,
                        contentDescription = "Move selected",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = onBatchRename,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("files_selection_rename_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Batch rename",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = onCompressZip,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("files_selection_compress_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Archive,
                        contentDescription = "Compress to ZIP",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (onMultiProperties != null) {
                    IconButton(
                        onClick = onMultiProperties,
                        modifier = Modifier
                            .size(38.dp)
                            .testTag("files_selection_properties_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = "Selection properties",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                if (onUploadToTelegramDrive != null) {
                    IconButton(
                        onClick = onUploadToTelegramDrive,
                        modifier = Modifier
                            .size(38.dp)
                            .testTag("files_selection_telegram_upload_button")
                    ) {
                        Icon(
                            imageVector = TelegramDriveIcons.TelegramLogo,
                            contentDescription = "Upload to Telegram Drive",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                IconButton(
                    onClick = onShare,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("files_selection_share_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Share,
                        contentDescription = "Share selected",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("files_selection_delete_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = "Delete selected",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
fun FileExtensionBadge(
    extension: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier: Modifier = Modifier
) {
    val label = extension.trim().trimStart('.').uppercase(Locale.ROOT).take(5)
    if (label.isEmpty()) return

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = modifier.testTag("file_extension_badge_$label")
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                lineHeight = 12.sp,
                letterSpacing = 0.4.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = tint,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp).basicMarquee(iterations = Int.MAX_VALUE)
        )
    }
}


@Composable
fun FilesSolidTabStrip(
    tabs: List<FileExplorerTab>,
    activeTabId: String,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: () -> Unit,
    onOpenTelegramTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasTelegramTab = tabs.any { it.isTelegramDrive }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEach { tab ->
            val selected = tab.id == activeTabId
            Surface(
                onClick = { onSelectTab(tab.id) },
                shape = CircleShape,
                color = if (selected) {
                    MaterialTheme.colorScheme.inverseSurface
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = if (selected) {
                    null
                } else {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                },
                modifier = Modifier.height(32.dp)
            ) {
                Row(
                    modifier = Modifier.padding(
                        start = 10.dp,
                        end = if (selected && tabs.size > 1) 4.dp else 12.dp
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (tab.isTelegramDrive) {
                            TelegramDriveIcons.TelegramLogo
                        } else if (tab.isOnLanding) {
                            Icons.Default.Storage
                        } else {
                            Icons.Outlined.Folder
                        },
                        contentDescription = null,
                        tint = if (selected) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = tab.displayTitle,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        modifier = Modifier
                            .width(androidx.compose.ui.unit.Dp.Unspecified)
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    if (selected && tabs.size > 1) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clickable { onCloseTab(tab.id) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Close tab",
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }

        if (!hasTelegramTab) {
            Surface(
                onClick = onOpenTelegramTab,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                modifier = Modifier.height(32.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = TelegramDriveIcons.TelegramLogo,
                        contentDescription = "Open Telegram Drive tab",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Telegram",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                }
            }
        }

        Surface(
            onClick = onNewTab,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            modifier = Modifier.size(32.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = "New tab",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

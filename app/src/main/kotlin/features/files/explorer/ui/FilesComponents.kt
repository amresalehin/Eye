package com.amresalehin.emre.files.explorer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.SelectAll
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.CircularProgressIndicator

@OptIn(ExperimentalFoundationApi::class)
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
    pasteCount: Int = 0,
    pasteDescription: String = "Paste",
    onPasteClick: (() -> Unit)? = null,
    onPasteLongClick: (() -> Unit)? = null,
    transferProgressLabel: String? = null,
    onCancelTransfer: (() -> Unit)? = null,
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

                    if (!transferProgressLabel.isNullOrBlank() && onCancelTransfer != null) {
                        Surface(
                            onClick = onCancelTransfer,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .padding(end = 2.dp)
                                .height(30.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.6.dp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = transferProgressLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    if (pasteCount > 0 && onPasteClick != null) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .combinedClickable(
                                    onClick = onPasteClick,
                                    onLongClick = onPasteLongClick
                                )
                                .testTag("files_top_paste_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentPaste,
                                contentDescription = pasteDescription,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.inverseSurface,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 2.dp, end = 2.dp)
                            ) {
                                Text(
                                    text = if (pasteCount > 99) "99+" else pasteCount.toString(),
                                    color = MaterialTheme.colorScheme.inverseOnSurface,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    modifier = Modifier.padding(horizontal = 3.5.dp, vertical = 0.5.dp)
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
    val icon: ImageVector,
    val onClick: () -> Unit,
    val testTag: String
)

private data class FilesQuickToolSection(
    val title: String,
    val tools: List<FilesQuickToolTile>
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
    val sections = listOf(
        FilesQuickToolSection(
            title = "Cleanup",
            tools = listOf(
                FilesQuickToolTile(
                    "Duplicate",
                    Icons.Outlined.Layers,
                    { onOpenScanTool(CleanupScanMode.DUPLICATES) },
                    "files_tool_duplicates"
                ),
                FilesQuickToolTile(
                    "Similar Images",
                    Icons.Outlined.PhotoLibrary,
                    { onOpenScanTool(CleanupScanMode.SIMILAR_IMAGES) },
                    "files_tool_similar_images"
                ),
                FilesQuickToolTile(
                    "Similar Videos",
                    Icons.Outlined.Videocam,
                    { onOpenScanTool(CleanupScanMode.SIMILAR_VIDEOS) },
                    "files_tool_similar_videos"
                ),
                FilesQuickToolTile(
                    "Same Music",
                    Icons.Outlined.Audiotrack,
                    { onOpenScanTool(CleanupScanMode.SAME_MUSIC) },
                    "files_tool_same_music"
                ),
                FilesQuickToolTile(
                    "Big Files",
                    Icons.Outlined.Storage,
                    { onOpenScanTool(CleanupScanMode.BIG_FILES) },
                    "files_tool_big_files"
                ),
                FilesQuickToolTile(
                    "Empty Files",
                    Icons.Outlined.HourglassEmpty,
                    { onOpenScanTool(CleanupScanMode.EMPTY_FILES) },
                    "files_tool_empty_files"
                ),
                FilesQuickToolTile(
                    "Temp Files",
                    Icons.Outlined.CleaningServices,
                    { onOpenScanTool(CleanupScanMode.TEMPORARY_FILES) },
                    "files_tool_temp_files"
                ),
                FilesQuickToolTile(
                    "Bad Extensions",
                    Icons.Outlined.Extension,
                    { onOpenScanTool(CleanupScanMode.BAD_EXTENSIONS) },
                    "files_tool_bad_extensions"
                ),
                FilesQuickToolTile(
                    "Broken Files",
                    Icons.Outlined.BrokenImage,
                    { onOpenScanTool(CleanupScanMode.BROKEN_FILES) },
                    "files_tool_broken_files"
                )
            )
        ),
        FilesQuickToolSection(
            title = "Storage & Apps",
            tools = listOf(
                FilesQuickToolTile(
                    "App Manager",
                    Icons.Outlined.Apps,
                    onOpenAppManager,
                    "files_tool_app_manager"
                ),
                FilesQuickToolTile(
                    "Tree",
                    Icons.Outlined.AutoAwesomeMosaic,
                    onOpenTree,
                    "files_tool_tree"
                )
            )
        ),
        FilesQuickToolSection(
            title = "Converters",
            tools = listOf(
                FilesQuickToolTile(
                    "PDF Tools",
                    Icons.Outlined.PictureAsPdf,
                    { onOpenConvertTool("PDF Tools", listOf(ConvertCategory.PDF)) },
                    "files_tool_pdf_tools"
                ),
                FilesQuickToolTile(
                    "Image Converter",
                    Icons.Outlined.Image,
                    { onOpenConvertTool("Image Converter", listOf(ConvertCategory.IMAGE)) },
                    "files_tool_image_converter"
                ),
                FilesQuickToolTile(
                    "Media Extractor",
                    Icons.Outlined.CompareArrows,
                    { onOpenConvertTool("Media Extractor", listOf(ConvertCategory.MEDIA)) },
                    "files_tool_media_extractor"
                ),
                FilesQuickToolTile(
                    "Doc Converter",
                    Icons.Outlined.Description,
                    { onOpenConvertTool("Doc Converter", listOf(ConvertCategory.DOCUMENT)) },
                    "files_tool_doc_converter"
                ),
                FilesQuickToolTile(
                    "Data & Archives",
                    Icons.Outlined.Archive,
                    { onOpenConvertTool("Data & Archives", listOf(ConvertCategory.DATA, ConvertCategory.ARCHIVE)) },
                    "files_tool_data_archives"
                )
            )
        ),
        FilesQuickToolSection(
            title = "Organize & Automate",
            tools = listOf(
                FilesQuickToolTile(
                    "Batch Rename",
                    Icons.Outlined.TextFields,
                    { onOpenBatchOrganizer(BatchOrganizerRequest(initialTool = BatchActionType.RENAME, standaloneMode = true)) },
                    "files_tool_batch_rename"
                ),
                FilesQuickToolTile(
                    "Auto-Organize",
                    Icons.Outlined.DriveFileMove,
                    { onOpenBatchOrganizer(BatchOrganizerRequest(initialTool = BatchActionType.ORGANIZE, standaloneMode = true)) },
                    "files_tool_auto_organize"
                ),
                FilesQuickToolTile(
                    "EXIF Editor",
                    Icons.Outlined.Tune,
                    { onOpenBatchOrganizer(BatchOrganizerRequest(initialTool = BatchActionType.EXIF_EDIT, standaloneMode = true)) },
                    "files_tool_exif_editor"
                ),
                FilesQuickToolTile(
                    "GPX Geotag",
                    Icons.Outlined.LocationOn,
                    { onOpenBatchOrganizer(BatchOrganizerRequest(initialTool = BatchActionType.GPX_GEOTAG, standaloneMode = true)) },
                    "files_tool_gpx_geotag"
                ),
                FilesQuickToolTile(
                    "Optimize Images",
                    Icons.Outlined.Photo,
                    { onOpenBatchOrganizer(BatchOrganizerRequest(initialTool = BatchActionType.OPTIMIZE_IMAGES, standaloneMode = true)) },
                    "files_tool_optimize_images"
                ),
                FilesQuickToolTile(
                    "Watchers",
                    Icons.Outlined.Visibility,
                    { onOpenBatchOrganizer(BatchOrganizerRequest(initialTab = BatchOrganizerTab.WATCHERS, standaloneMode = true)) },
                    "files_tool_watchers"
                ),
                FilesQuickToolTile(
                    "Workflows",
                    Icons.Outlined.Bolt,
                    { onOpenBatchOrganizer(BatchOrganizerRequest(initialTab = BatchOrganizerTab.WORKFLOWS, standaloneMode = true)) },
                    "files_tool_workflows"
                )
            )
        ),
        FilesQuickToolSection(
            title = "Date & Archives",
            tools = listOf(
                FilesQuickToolTile(
                    "Date Fixer",
                    Icons.Outlined.Schedule,
                    { onOpenDateFixer(DateFixerRequest(initialTab = DateFixerTab.ASSISTANT)) },
                    "files_tool_date_fixer"
                ),
                FilesQuickToolTile(
                    "Archive Restore",
                    Icons.Outlined.Archive,
                    { onOpenDateFixer(DateFixerRequest(initialTab = DateFixerTab.ARCHIVES, initialMode = DateFixerMode.ARCHIVE, standaloneMode = true)) },
                    "files_tool_archive_restore"
                ),
                FilesQuickToolTile(
                    "UTC Converter",
                    Icons.Outlined.Language,
                    { onOpenDateFixer(DateFixerRequest(initialTab = DateFixerTab.TOOLS, initialMode = DateFixerMode.UTC_CONVERSION, standaloneMode = true)) },
                    "files_tool_utc_converter"
                )
            )
        )
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("files_quick_tools_grid"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        sections.forEach { section ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = section.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    section.tools.chunked(2).forEach { rowTools ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowTools.forEach { tool ->
                                CollectionTile(
                                    title = tool.title,
                                    count = "",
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
        }
    }
}

private data class FilesSelectionAction(
    val label: String,
    val icon: ImageVector,
    val isDestructive: Boolean = false,
    val testTag: String,
    val onClick: () -> Unit
)

/**
 * Floating top selection bar for Files, matching CollectionSelectionTopBar and HomeSelectionTopBar.
 * Holds Close, count, Properties, Invert, and Select All so the bottom bar stays dedicated to file actions.
 */
@Composable
fun FilesSelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAllToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onInvertSelection: (() -> Unit)? = null,
    onMultiProperties: (() -> Unit)? = null
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .testTag("files_selection_top_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(44.dp)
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
                text = "$selectedCount selected",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
                    .basicMarquee(iterations = Int.MAX_VALUE)
            )
            if (onMultiProperties != null) {
                IconButton(
                    onClick = onMultiProperties,
                    modifier = Modifier
                        .size(44.dp)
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
            if (onInvertSelection != null) {
                IconButton(
                    onClick = onInvertSelection,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("files_selection_invert_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CompareArrows,
                        contentDescription = "Invert selection",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            IconButton(
                onClick = onSelectAllToggle,
                modifier = Modifier
                    .size(44.dp)
                    .testTag("files_selection_select_all_button")
            ) {
                Icon(
                    imageVector = if (allSelected) Icons.Outlined.Deselect else Icons.Outlined.SelectAll,
                    contentDescription = if (allSelected) "Deselect all" else "Select all",
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

/**
 * Floating bottom action bar for Files multi-select, matching CollectionSelectionActionBar
 * and FloatingNavigationBar. Dedicated to labeled file operations.
 */
@Composable
fun FilesSelectionFloatingBar(
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onBatchRename: () -> Unit,
    onCompressZip: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onUploadToTelegramDrive: (() -> Unit)? = null
) {
    val actions = buildList {
        add(
            FilesSelectionAction(
                label = "Copy",
                icon = Icons.Outlined.ContentCopy,
                testTag = "files_selection_copy_button",
                onClick = onCopy
            )
        )
        add(
            FilesSelectionAction(
                label = "Move",
                icon = Icons.Outlined.DriveFileMove,
                testTag = "files_selection_move_button",
                onClick = onMove
            )
        )
        add(
            FilesSelectionAction(
                label = "Rename",
                icon = Icons.Outlined.Edit,
                testTag = "files_selection_rename_button",
                onClick = onBatchRename
            )
        )
        add(
            FilesSelectionAction(
                label = "Zip",
                icon = Icons.Outlined.Archive,
                testTag = "files_selection_compress_button",
                onClick = onCompressZip
            )
        )
        if (onUploadToTelegramDrive != null) {
            add(
                FilesSelectionAction(
                    label = "Telegram",
                    icon = TelegramDriveIcons.TelegramLogo,
                    testTag = "files_selection_telegram_upload_button",
                    onClick = onUploadToTelegramDrive
                )
            )
        }
        add(
            FilesSelectionAction(
                label = "Share",
                icon = Icons.Outlined.Share,
                testTag = "files_selection_share_button",
                onClick = onShare
            )
        )
        add(
            FilesSelectionAction(
                label = "Delete",
                icon = Icons.Outlined.Delete,
                isDestructive = true,
                testTag = "files_selection_delete_button",
                onClick = onDelete
            )
        )
    }

    val useScrollable = actions.size > 4
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("files_selection_floating_bar")
    ) {
        val rowModifier = if (useScrollable) {
            Modifier
                .fillMaxSize()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp)
        } else {
            Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp)
        }
        Row(
            modifier = rowModifier,
            horizontalArrangement = if (useScrollable) Arrangement.spacedBy(4.dp) else Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            actions.forEach { action ->
                val tint = if (action.isDestructive) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                val itemModifier = (if (useScrollable) Modifier.widthIn(min = 68.dp) else Modifier.weight(1f))
                    .fillMaxHeight()
                    .padding(vertical = 4.dp)
                    .testTag(action.testTag)
                Surface(
                    onClick = action.onClick,
                    shape = RoundedCornerShape(20.dp),
                    color = Color.Transparent,
                    modifier = itemModifier
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = action.icon,
                            contentDescription = action.label,
                            tint = tint,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = action.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = tint,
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

package com.amresalehin.emre.files.explorer

import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.basicMarquee
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.amresalehin.emre.core.media.formatBytes
import com.amresalehin.emre.core.ui.LocalScreenBackActive
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.SelectAll
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar

private fun distributeAdaptivePillWidths(
    naturalWidths: List<Int>,
    availableWidth: Int,
    spacingPx: Int
): List<Int> {
    val count = naturalWidths.size
    if (count == 0) return emptyList()
    val totalSpacing = spacingPx * (count - 1).coerceAtLeast(0)
    val usableWidth = (availableWidth - totalSpacing).coerceAtLeast(0)
    val equalSlot = usableWidth / count
    val remainder = usableWidth - equalSlot * count
    return if (naturalWidths.all { it <= equalSlot }) {
        List(count) { index -> equalSlot + if (index < remainder) 1 else 0 }
    } else {
        val slack = (usableWidth - naturalWidths.sum()).coerceAtLeast(0)
        val extraPerItem = slack / count
        val extraRemainder = slack - extraPerItem * count
        naturalWidths.mapIndexed { index, width ->
            width + extraPerItem + if (index < extraRemainder) 1 else 0
        }
    }
}

@Composable
internal fun CenteredScrollablePillRow(
    modifier: Modifier = Modifier,
    rowModifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    scrollState: ScrollState = rememberScrollState(),
    outlinedRow: Boolean = true,
    content: @Composable () -> Unit
) {
    val innerContent: @Composable (Modifier, PaddingValues) -> Unit = { boxModifier, innerPadding ->
        BoxWithConstraints(modifier = boxModifier.fillMaxWidth()) {
            val density = LocalDensity.current
            val layoutDirection = LocalLayoutDirection.current
            val startPadPx = with(density) { innerPadding.calculateStartPadding(layoutDirection).roundToPx() }
            val endPadPx = with(density) { innerPadding.calculateEndPadding(layoutDirection).roundToPx() }
            val containerWidthPx = with(density) { maxWidth.roundToPx() }
            val availableWidthPx = (containerWidthPx - startPadPx - endPadPx).coerceAtLeast(0)

            Layout(
                content = content,
                modifier = rowModifier
                    .horizontalScroll(scrollState)
                    .padding(innerPadding)
            ) { measurables, constraints ->
            if (measurables.isEmpty()) {
                return@Layout layout(availableWidthPx, constraints.minHeight) {}
            }
            val spacingPx = spacing.roundToPx()
            val totalSpacing = spacingPx * (measurables.size - 1).coerceAtLeast(0)
            val naturalWidths = try {
                measurables.map { it.maxIntrinsicWidth(Constraints.Infinity).coerceAtLeast(0) }
            } catch (_: IllegalStateException) {
                null
            }
            val fitsFullWidth = naturalWidths != null &&
                availableWidthPx > 0 &&
                naturalWidths.sum() + totalSpacing <= availableWidthPx

            val placeables = if (fitsFullWidth) {
                val targetWidths = distributeAdaptivePillWidths(
                    naturalWidths = naturalWidths!!,
                    availableWidth = availableWidthPx,
                    spacingPx = spacingPx
                )
                measurables.mapIndexed { index, measurable ->
                    val targetW = targetWidths[index]
                    measurable.measure(
                        constraints.copy(
                            minWidth = targetW,
                            maxWidth = targetW,
                            minHeight = 0
                        )
                    )
                }
            } else {
                measurables.map { measurable ->
                    measurable.measure(
                        constraints.copy(
                            minWidth = 0,
                            maxWidth = Constraints.Infinity,
                            minHeight = 0
                        )
                    )
                }
            }

            val totalWidth = if (fitsFullWidth) {
                availableWidthPx
            } else {
                (placeables.sumOf { it.width } + totalSpacing).coerceAtLeast(availableWidthPx)
            }
            val maxHeight = (placeables.maxOfOrNull { it.height } ?: 0).coerceAtLeast(constraints.minHeight)

            layout(totalWidth, maxHeight) {
                var x = 0
                placeables.forEachIndexed { index, placeable ->
                    val y = (maxHeight - placeable.height) / 2
                    placeable.placeRelative(x, y)
                    x += placeable.width
                    if (index < placeables.lastIndex) {
                        x += spacingPx
                    }
                }
            }
        }
    }
    }

    if (outlinedRow) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
            modifier = modifier
                .fillMaxWidth()
                .padding(contentPadding)
        ) {
            innerContent(Modifier, PaddingValues(4.dp))
        }
    } else {
        innerContent(modifier, contentPadding)
    }
}

@Composable
internal fun <T> FileToolScrollableChoicePillRow(
    options: List<T>,
    selectedOption: T?,
    labelFor: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
    ) {
        CenteredScrollablePillRow(
            modifier = Modifier.fillMaxSize(),
            rowModifier = Modifier.fillMaxHeight(),
            spacing = 4.dp,
            contentPadding = PaddingValues(3.dp),
            outlinedRow = false
        ) {
            options.forEach { option ->
                val selected = option == selectedOption
                Surface(
                    onClick = { onSelect(option) },
                    shape = CircleShape,
                    color = if (selected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Text(
                            text = labelFor(option),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.inverseOnSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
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
internal fun FileToolFloatingTopBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    searchQuery: String? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    searchPlaceholder: String = "Search…",
    searchEnabled: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val canSearch = onSearchQueryChange != null && searchEnabled
    var isSearching by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(canSearch) {
        if (!canSearch) isSearching = false
    }
    LaunchedEffect(isSearching) {
        if (isSearching) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val isBackActive = LocalScreenBackActive.current
    val activeSearch = canSearch && (isSearching || !searchQuery.isNullOrEmpty())
    BackHandler(enabled = isBackActive && activeSearch) {
        onSearchQueryChange?.invoke("")
        isSearching = false
    }

    val pillColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
    val pillBorder = BorderStroke(
        1.dp,
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )

    if (activeSearch) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = pillColor,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = pillBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            onSearchQueryChange?.invoke("")
                            isSearching = false
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Close search",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        val currentQuery = searchQuery.orEmpty()
                        if (currentQuery.isEmpty()) {
                            Text(
                                text = searchPlaceholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = currentQuery,
                            onValueChange = { onSearchQueryChange?.invoke(it) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                        )
                    }
                    if (!searchQuery.isNullOrEmpty()) {
                        IconButton(
                            onClick = { onSearchQueryChange?.invoke("") },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Clear search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    actions?.invoke(this)
                }
            }
        }
        return
    }

    // Floating 3-piece pill header matching Storage & Data and Backup & Restore.
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onBack,
            shape = CircleShape,
            color = pillColor,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = pillBorder,
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Surface(
            shape = CircleShape,
            color = pillColor,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = pillBorder,
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(horizontal = 8.dp)
                .then(
                    if (canSearch) {
                        Modifier.clip(CircleShape).clickable { isSearching = true }
                    } else {
                        Modifier
                    }
                )
        ) {
            if (subtitle.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .basicMarquee(iterations = Int.MAX_VALUE)
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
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

        if (canSearch || actions != null) {
            Surface(
                shape = CircleShape,
                color = pillColor,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = pillBorder,
                modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 2.dp)
                ) {
                    if (canSearch) {
                        IconButton(
                            onClick = { isSearching = true },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = "Search",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    actions?.invoke(this)
                }
            }
        } else {
            Spacer(Modifier.size(44.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FilesRecycleBinScreen(
    onRestore: (List<String>) -> Unit,
    onDeletePermanently: (List<String>) -> Unit,
    onEmptyTrash: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val dateFormatter = remember { SimpleDateFormat("d MMM yyyy, h:mm a", Locale.ENGLISH) }
    val listState = rememberLazyListState()

    var items by remember { mutableStateOf<List<TrashedFileItem>>(emptyList()) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val isSelectionMode = selectedIds.isNotEmpty()
    var loading by remember { mutableStateOf(true) }
    var showLoadingSpinner by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var showEmptyConfirm by remember { mutableStateOf(false) }

    BackHandler(enabled = isSelectionMode) {
        selectedIds = emptySet()
    }

    LaunchedEffect(loading) {
        if (loading) {
            kotlinx.coroutines.delay(140L)
            showLoadingSpinner = true
        } else {
            showLoadingSpinner = false
        }
    }

    LaunchedEffect(reloadKey) {
        loading = true
        val loaded = withContext(Dispatchers.IO) {
            runCatching { FileExplorerToolsEngine.listTrash(context) }.getOrDefault(emptyList())
        }
        items = loaded
        loading = false
    }

    val totalTrashBytes = remember(items) { items.sumOf { it.sizeBytes.coerceAtLeast(0L) } }

    if (showEmptyConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyConfirm = false },
            icon = {
                Icon(
                    Icons.Default.DeleteSweep,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text("Empty Recycle Bin?") },
            text = {
                Text("Permanently remove all ${items.size} trashed items? This cannot be undone.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showEmptyConfirm = false
                        onEmptyTrash()
                        items = emptyList()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Empty Bin")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyConfirm = false }) { Text("Cancel") }
            }
        )
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("files_tool_screen_bin"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = if (isSelectionMode) "${selectedIds.size} selected" else "Recycle Bin",
                subtitle = when {
                    isSelectionMode -> null
                    loading -> "Loading…"
                    else -> "${items.size} items · ${if (totalTrashBytes > 0L) formatBytes(totalTrashBytes) else "0 B"}"
                },
                onBack = {
                    if (isSelectionMode) selectedIds = emptySet() else onBack()
                },
                actions = {
                    if (isSelectionMode) {
                        val allSelected = items.isNotEmpty() && selectedIds.size == items.size
                        IconButton(
                            onClick = {
                                selectedIds = if (allSelected) emptySet() else items.map { it.id }.toSet()
                            }
                        ) {
                            Icon(
                                imageVector = if (allSelected) Icons.Outlined.Deselect else Icons.Outlined.SelectAll,
                                contentDescription = if (allSelected) "Deselect all" else "Select all",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else if (items.isNotEmpty()) {
                        TextButton(
                            onClick = { showEmptyConfirm = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("Empty Bin", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            )
        },
        bottomBar = {
            if (isSelectionMode) {
                CollectionSelectionActionBar(
                    actions = listOf(
                        CatalogueSelectionAction(
                            label = "Restore",
                            icon = Icons.Outlined.Restore,
                            onClick = {
                                val targets = selectedIds.toList()
                                selectedIds = emptySet()
                                items = items.filterNot { it.id in targets }
                                onRestore(targets)
                            }
                        ),
                        CatalogueSelectionAction(
                            label = "Delete",
                            icon = Icons.Outlined.DeleteOutline,
                            isDestructive = true,
                            onClick = {
                                val targets = selectedIds.toList()
                                selectedIds = emptySet()
                                items = items.filterNot { it.id in targets }
                                onDeletePermanently(targets)
                            }
                        )
                    ),
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            when {
                loading -> {
                    if (showLoadingSpinner) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }
                items.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = "Recycle Bin is empty",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Deleted files moved to the bin will appear here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                else -> {
                    val trashHaptic = LocalHapticFeedback.current
                    val trashPullRefreshState = rememberPullToRefreshState()
                    PullToRefreshBox(
                        isRefreshing = loading,
                        onRefresh = {
                            trashHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            reloadKey++
                        },
                        modifier = Modifier.fillMaxSize(),
                        state = trashPullRefreshState,
                        indicator = {
                            PullToRefreshDefaults.Indicator(
                                state = trashPullRefreshState,
                                isRefreshing = loading,
                                modifier = Modifier.align(Alignment.TopCenter)
                            )
                        }
                    ) {
                    LazyColumn(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = innerPadding.calculateTopPadding() + 8.dp,
                            bottom = innerPadding.calculateBottomPadding() + 24.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(items, key = { it.id }) { item ->
                            val isSelected = item.id in selectedIds
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer,
                                border = if (isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface) else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .combinedClickable(
                                        onClick = {
                                            if (isSelectionMode) {
                                                selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                                            }
                                        },
                                        onLongClick = {
                                            selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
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
                                    Icon(
                                        imageVector = if (item.isDirectory) Icons.Outlined.Folder else Icons.Default.InsertDriveFile,
                                        contentDescription = null,
                                        tint = if (item.isDirectory) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.originalName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        Text(
                                            text = item.originalPath,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        val deletedLabel = if (item.deletedAtMillis > 0L) {
                                            dateFormatter.format(Date(item.deletedAtMillis))
                                        } else {
                                            "Deleted"
                                        }
                                        Text(
                                            text = "${formatBytes(item.sizeBytes)} · $deletedLabel",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            onRestore(listOf(item.id))
                                            items = items.filterNot { it.id == item.id }
                                        }
                                    ) {
                                        Icon(
                                            Icons.Outlined.Restore,
                                            contentDescription = "Restore",
                                            tint = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            onDeletePermanently(listOf(item.id))
                                            items = items.filterNot { it.id == item.id }
                                        }
                                    ) {
                                        Icon(
                                            Icons.Outlined.DeleteForever,
                                            contentDescription = "Delete forever",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }

                    HomeFastScrollbar(
                        listState = listState,
                        topContentPadding = 8.dp,
                        bottomContentPadding = 24.dp,
                        thumbColor = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageAccessScreen(
    onRequestMountSaf: () -> Unit,
    onOpenSafRoot: (SafMountedRoot) -> Unit,
    onUnmountSafRoot: (SafMountedRoot) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var mountedRoots by remember(context) { mutableStateOf(SafStorageBridge.loadMountedRoots(context)) }
    var isRefreshingRoots by remember { mutableStateOf(false) }
    val safScope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("files_tool_screen_saf"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = "Storage Access & SAF",
                subtitle = "${mountedRoots.size} mounted ${if (mountedRoots.size == 1) "root" else "roots"}",
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            val safHaptic = LocalHapticFeedback.current
            val safPullState = rememberPullToRefreshState()
            PullToRefreshBox(
                isRefreshing = isRefreshingRoots,
                onRefresh = {
                    safHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    safScope.launch {
                        isRefreshingRoots = true
                        mountedRoots = withContext(Dispatchers.IO) {
                            SafStorageBridge.loadMountedRoots(context)
                        }
                        kotlinx.coroutines.delay(250L)
                        isRefreshingRoots = false
                    }
                },
                modifier = Modifier.fillMaxSize(),
                state = safPullState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = safPullState,
                        isRefreshing = isRefreshingRoots,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            ) {
            LazyColumn(
                flingBehavior = rememberGalleryFlingBehavior(),
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    bottom = innerPadding.calculateBottomPadding() + 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "saf_mount_button") {
                    Button(
                        onClick = onRequestMountSaf,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mount SD Card / USB OTG / Folder (SAF)")
                    }
                }

                if (mountedRoots.isNotEmpty()) {
                    item(key = "saf_mounted_header") {
                        Text(
                            text = "Mounted SAF Roots",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(mountedRoots, key = { it.treeUri }) { root ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenSafRoot(root) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.Default.Storage,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = root.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE),
                                    maxLines = 1,
                                    softWrap = false
                                )
                                TextButton(
                                    onClick = {
                                        onUnmountSafRoot(root)
                                        mountedRoots = SafStorageBridge.loadMountedRoots(context)
                                    }
                                ) {
                                    Text("Unmount")
                                }
                            }
                        }
                    }
                }
            }
            }

            HomeFastScrollbar(
                listState = listState,
                topContentPadding = 8.dp,
                bottomContentPadding = 24.dp,
                thumbColor = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppManagerScreen(
    backupDestinationDir: String,
    onBackupComplete: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var includeSystem by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<InstalledAppItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var backingUpPkg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(includeSystem, reloadKey) {
        loading = true
        apps = withContext(Dispatchers.IO) {
            FileExplorerToolsEngine.listInstalledApps(context, includeSystemApps = includeSystem)
        }
        loading = false
    }

    val filtered = remember(apps, search) {
        val q = search.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) apps else apps.filter {
            it.appName.lowercase(Locale.ROOT).contains(q) || it.packageName.lowercase(Locale.ROOT).contains(q)
        }
    }

    val fastScrollSections = remember(filtered) {
        val result = ArrayList<FastScrollSection>()
        var lastLetter: String? = null
        filtered.forEachIndexed { idx, app ->
            val label = fastScrollInitialLabel(app.appName)
            if (label.isNotEmpty() && label != lastLetter) {
                result += FastScrollSection(itemIndex = idx, label = label)
                lastLetter = label
            }
        }
        result
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("files_tool_screen_app_manager"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = "App Manager",
                subtitle = if (loading) "Loading apps…" else "${filtered.size} apps · APK backup",
                onBack = onBack,
                searchQuery = search,
                onSearchQueryChange = { search = it },
                searchPlaceholder = "Filter apps by name or package…"
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            if (loading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                val appMgrHaptic = LocalHapticFeedback.current
                val appMgrPullRefreshState = rememberPullToRefreshState()
                PullToRefreshBox(
                    isRefreshing = loading,
                    onRefresh = {
                        appMgrHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        reloadKey++
                    },
                    modifier = Modifier.fillMaxSize(),
                    state = appMgrPullRefreshState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = appMgrPullRefreshState,
                            isRefreshing = loading,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    }
                ) {
                    LazyColumn(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = innerPadding.calculateTopPadding() + 6.dp,
                            bottom = innerPadding.calculateBottomPadding() + 24.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "include_system_toggle") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Include system apps (${filtered.size} shown)", style = MaterialTheme.typography.bodySmall)
                                Switch(checked = includeSystem, onCheckedChange = { includeSystem = it })
                            }
                        }
                        items(filtered, key = { it.packageName }) { app ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    InstalledAppIcon(
                                        packageName = app.packageName,
                                        appName = app.appName,
                                        modifier = Modifier.size(40.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = app.appName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        Text(
                                            text = "${app.packageName} · v${app.versionName.ifBlank { "?" }} · ${formatBytes(app.apkSizeBytes)}" +
                                                if (app.splitApkPaths.isNotEmpty()) " (${app.splitApkPaths.size + 1} splits)" else "",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                    FilledTonalButton(
                                        enabled = backingUpPkg == null,
                                        onClick = {
                                            backingUpPkg = app.packageName
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) {
                                                    FileExplorerToolsEngine.backupInstalledAppApk(app, backupDestinationDir)
                                                }
                                                backingUpPkg = null
                                                onBackupComplete(res.message)
                                            }
                                        }
                                    ) {
                                        if (backingUpPkg == app.packageName) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(if (app.splitApkPaths.isNotEmpty()) "APKS" else "APK")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }

                    HomeFastScrollbar(
                        listState = listState,
                        topContentPadding = innerPadding.calculateTopPadding() + 6.dp,
                        bottomContentPadding = innerPadding.calculateBottomPadding() + 24.dp,
                        thumbColor = MaterialTheme.colorScheme.primary,
                        sections = fastScrollSections
                    )
            }
        }
    }
}

private object InstalledAppIconCache {
    private val cache = LruCache<String, ImageBitmap>(180)
    fun get(packageName: String): ImageBitmap? = cache.get(packageName)
    fun put(packageName: String, bitmap: ImageBitmap) {
        cache.put(packageName, bitmap)
    }
}

@Composable
private fun InstalledAppIcon(
    packageName: String,
    appName: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val initialBitmap = remember(packageName) { InstalledAppIconCache.get(packageName) }
    val loadedBitmap by produceState<ImageBitmap?>(initialValue = initialBitmap, key1 = packageName) {
        if (value != null) return@produceState
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                val sizePx = (96).coerceAtLeast(1)
                drawable.toBitmap(width = sizePx, height = sizePx).asImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) {
            InstalledAppIconCache.put(packageName, decoded)
            value = decoded
        }
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        if (loadedBitmap != null) {
            Image(
                bitmap = loadedBitmap!!,
                contentDescription = appName,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(3.dp)
                    .clip(RoundedCornerShape(8.dp))
            )
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Apps,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

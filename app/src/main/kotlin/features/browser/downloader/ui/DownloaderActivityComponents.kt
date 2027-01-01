package com.amresalehin.emre.browser.downloader

import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.amresalehin.emre.core.ui.LocalEmreDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import java.io.File
import com.amresalehin.emre.core.media.MediaClassifier
import com.amresalehin.emre.core.media.MediaKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material3.ExperimentalMaterial3Api
import com.amresalehin.emre.core.media.formatBytes
import com.amresalehin.emre.core.media.formatDuration
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.navigationBarsPadding
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar
import com.amresalehin.emre.gallery.albums.CollectionSelectionTopBar

/**
 * Returns a display-friendly format badge text (e.g. JPG, PNG, MP4, WEBP).
 * Strictly prevents false "4K" labels from appearing on thumbnails.
 */
fun getDisplayFormatBadge(item: DownloadActivityItem): String {
    val raw = item.format.trim().uppercase()
    // Strictly prevent false 4K on non-video items
    if (!item.isVideo && (raw == "4K" || raw.contains("4K"))) {
        // Fall through to determine genuine format from URL/title
    } else if (raw.isNotEmpty() && !raw.contains("4K") && raw != "UNKNOWN") {
        return if (raw == "JPEG") "JPG" else raw.take(4)
    } else if (item.isVideo && (raw.contains("4K") || item.title.contains("4K", ignoreCase = true))) {
        return "4K"
    }

    val classified = MediaClassifier.classify(item.mediaUrl).takeIf { it.mediaKind != MediaKind.OTHER }
        ?: MediaClassifier.classify(item.title).takeIf { it.mediaKind != MediaKind.OTHER }
    if (classified != null && classified.format.isNotBlank()) {
        return when {
            classified.format.equals("JPEG", ignoreCase = true) -> "JPG"
            classified.format.startsWith("HLS", ignoreCase = true) -> "HLS"
            classified.format.startsWith("DASH", ignoreCase = true) -> "DASH"
            else -> classified.format.uppercase().take(4)
        }
    }
    return when (item.mediaKind) {
        MediaKind.IMAGE -> "JPG"
        MediaKind.VIDEO -> "MP4"
        MediaKind.AUDIO -> "MP3"
        MediaKind.DOCUMENT -> "DOC"
        MediaKind.ARCHIVE -> "ZIP"
        MediaKind.SUBTITLE -> "SUB"
        MediaKind.PLAYLIST -> "M3U"
        MediaKind.FONT -> "FONT"
        MediaKind.MODEL_3D -> "3D"
        MediaKind.OTHER -> "FILE"
    }
}

/**
 * Filters download history by visible and diagnostic metadata.
 * An empty query returns the deduplicated activity list unchanged.
 */
fun filterDownloadActivityItems(
    items: List<DownloadActivityItem>,
    query: String
): List<DownloadActivityItem> {
    val normalizedQuery = query.trim()
    return items.distinctBy { it.id }.filter { item ->
        normalizedQuery.isEmpty() || listOf(
            item.title,
            item.mediaUrl,
            item.thumbnailUrl.orEmpty(),
            item.localUri.orEmpty(),
            item.sourceDomain.orEmpty(),
            item.sourceUrl.orEmpty(),
            item.stackTitle.orEmpty(),
            item.format,
            item.status.name,
            item.errorMessage.orEmpty()
        ).any { value -> value.contains(normalizedQuery, ignoreCase = true) }
    }
}

/**
 * Headerless Inbox activity preview. Reuses the full Activity page rows, including thumbnails,
 * progress, pause/resume, retry, delete, and finished-media actions. Shows at most five items.
 */
@Composable
fun ActivityPreviewCard(
    activities: List<DownloadActivityItem>,
    onOpenActivity: () -> Unit,
    onOpenMedia: ((DownloadActivityItem) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val previewActivities = remember(activities) {
        val active = activities.filter { it.isDownloading || it.isPaused || it.isRetrying }
        val failed = activities.filter { it.isFailed }
        val finished = activities.filter { it.isFinished }
        (active + failed + finished).distinctBy { it.id }.take(5)
    }

    var currentTimeMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(previewActivities) {
        if (previewActivities.any { it.isRetrying }) {
            while (true) {
                delay(500L)
                currentTimeMillis = System.currentTimeMillis()
            }
        }
    }

    val isDark = LocalEmreDarkTheme.current
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = if (isDark) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(
                alpha = if (isDark) 0.65f else 0.75f
            )
        ),
        modifier = modifier
            .shadow(
                elevation = 6.dp,
                shape = RoundedCornerShape(24.dp),
                ambientColor = if (isDark) Color.Black.copy(alpha = 0.5f) else Color.Black.copy(alpha = 0.12f),
                spotColor = if (isDark) Color.Black.copy(alpha = 0.65f) else Color.Black.copy(alpha = 0.18f)
            )
            .testTag("downloader_activity_preview_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            previewActivities.forEachIndexed { index, item ->
                when {
                    item.isDownloading || item.isPaused || item.isRetrying -> {
                        ActiveDownloadRow(
                            item = item,
                            currentTimeMillis = currentTimeMillis,
                            onPauseResume = {
                                if (item.isPaused) {
                                    DownloadActivityManager.resumeDownload(context, item.id)
                                } else {
                                    DownloadActivityManager.pauseDownload(context, item.id)
                                }
                            },
                            modifier = Modifier.testTag("downloader_activity_preview_row_$index")
                        )
                    }
                    item.isFailed -> {
                        FailedDownloadRow(
                            item = item,
                            currentTimeMillis = currentTimeMillis,
                            onRetry = { DownloadActivityManager.retryDownload(context, item.id) },
                            onDelete = { DownloadActivityManager.deleteActivity(item.id) },
                            modifier = Modifier.testTag("downloader_activity_preview_row_$index")
                        )
                    }
                    item.isFinished -> {
                        FinishedDownloadRow(
                            item = item,
                            onClick = {
                                if (onOpenMedia != null) onOpenMedia(item) else onOpenActivity()
                            },
                            modifier = Modifier.testTag("downloader_activity_preview_row_$index")
                        )
                    }
                }

                if (index < previewActivities.lastIndex) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    )
                }
            }

            if (activities.size > 5) {
                TextButton(
                    onClick = onOpenActivity,
                    modifier = Modifier
                        .align(Alignment.End)
                        .testTag("downloader_activity_see_all")
                ) {
                    Text("See all")
                }
            }
        }
    }
}
/**
 * Activity page with an integrated search/controls bar, status filters, download history,
 * and a modal sheet for global actions (retry all, cancel all, clear history).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloaderActivityPage(
    onBack: () -> Unit,
    onOpenMedia: ((DownloadActivityItem) -> Unit)? = null,
    showBackButton: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        DownloadActivityManager.initialize(context)
        DownloadActivityManager.syncWithInboxRepository()
    }

    val activities by DownloadActivityManager.activities.collectAsState()

    var selectedFilter by rememberSaveable { mutableStateOf("All") }
    var activitySearchQuery by rememberSaveable { mutableStateOf("") }
    val keyboardController = LocalSoftwareKeyboardController.current
    var showControlsSheet by remember { mutableStateOf(false) }

    var currentTimeMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(activities) {
        if (activities.any { it.isRetrying }) {
            while (true) {
                delay(500L)
                currentTimeMillis = System.currentTimeMillis()
            }
        }
    }

    val matchingActivities = remember(activities, activitySearchQuery) {
        filterDownloadActivityItems(activities, activitySearchQuery)
    }
    val downloadingItems = remember(matchingActivities) {
        matchingActivities.filter { it.isDownloading || it.isPaused || it.isRetrying }
    }
    val failedItems = remember(matchingActivities) {
        matchingActivities.filter { it.isFailed }
    }
    val finishedItems = remember(matchingActivities) {
        matchingActivities.filter { it.isFinished }
    }

    val filteredList = remember(matchingActivities, selectedFilter, downloadingItems, failedItems, finishedItems) {
        when (selectedFilter) {
            "Downloading" -> downloadingItems
            "Failed" -> failedItems
            "Finished" -> finishedItems
            else -> matchingActivities
        }
    }

    var selectedActivityIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val isSelectionMode = selectedActivityIds.isNotEmpty()
    BackHandler(enabled = isSelectionMode) { selectedActivityIds = emptySet() }

    Scaffold(
        modifier = modifier.fillMaxSize().testTag("downloader_activity_page"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (isSelectionMode) {
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                ) {
                    CollectionSelectionTopBar(
                        selectedCount = selectedActivityIds.size,
                        allSelected = filteredList.isNotEmpty() && selectedActivityIds.size == filteredList.size,
                        onClose = { selectedActivityIds = emptySet() },
                        onToggleSelectAll = {
                            selectedActivityIds = if (selectedActivityIds.size == filteredList.size) {
                                emptySet()
                            } else {
                                filteredList.map { it.id }.toSet()
                            }
                        },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            } else {
            Surface(
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (showBackButton) {
                        Surface(
                            onClick = onBack,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            tonalElevation = 6.dp,
                            shadowElevation = 8.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.size(44.dp).testTag("activity_back_btn")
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
                    }

                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 4.dp,
                        shadowElevation = 8.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .testTag("activity_search_bar")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = 10.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )

                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (activitySearchQuery.isEmpty()) {
                                    Text(
                                        text = "Search activity...",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = activitySearchQuery,
                                    onValueChange = { activitySearchQuery = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = {
                                        keyboardController?.hide()
                                    }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("activity_search_input")
                                )
                            }

                            if (activitySearchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { activitySearchQuery = "" },
                                    modifier = Modifier
                                        .size(38.dp)
                                        .testTag("activity_search_clear_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Clear search",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = { showControlsSheet = true },
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("activity_controls_tune_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Tune,
                                    contentDescription = "Activity Controls",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
            }
        },
        bottomBar = {
            if (isSelectionMode) {
                val selectedItems = filteredList.filter { it.id in selectedActivityIds }
                val hasFailed = selectedItems.any { it.isFailed }
                val hasActive = selectedItems.any { !it.isFailed && !it.isFinished }
                val anyPaused = selectedItems.any { !it.isFailed && !it.isFinished && it.isPaused }
                val actions = buildList {
                    if (hasFailed) {
                        add(
                            CatalogueSelectionAction(
                                label = "Retry",
                                icon = Icons.Outlined.Refresh,
                                onClick = {
                                    val targets = selectedItems.filter { it.isFailed }
                                    selectedActivityIds = emptySet()
                                    targets.forEach { DownloadActivityManager.retryDownload(context, it.id) }
                                }
                            )
                        )
                    }
                    if (hasActive) {
                        add(
                            CatalogueSelectionAction(
                                label = if (anyPaused) "Resume" else "Pause",
                                icon = if (anyPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                                onClick = {
                                    val targets = selectedItems.filter { !it.isFailed && !it.isFinished }
                                    selectedActivityIds = emptySet()
                                    targets.forEach {
                                        if (anyPaused) DownloadActivityManager.resumeDownload(context, it.id)
                                        else DownloadActivityManager.pauseDownload(context, it.id)
                                    }
                                }
                            )
                        )
                    }
                    add(
                        CatalogueSelectionAction(
                            label = "Delete",
                            icon = Icons.Outlined.DeleteOutline,
                            isDestructive = true,
                            onClick = {
                                val targets = selectedActivityIds.toList()
                                selectedActivityIds = emptySet()
                                targets.forEach { DownloadActivityManager.deleteActivity(it) }
                            }
                        )
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CollectionSelectionActionBar(actions = actions)
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Filter Pills Row matching image_ae11436d.png
            val filters = listOf(
                "All" to activities.size,
                "Downloading" to downloadingItems.size,
                "Failed" to failedItems.size,
                "Finished" to finishedItems.size
            )
            CenteredScrollablePillRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("activity_filter_pills_row"),
                spacing = 8.dp
            ) {
                filters.forEach { (name, count) ->
                    val isSelected = selectedFilter == name
                    val labelText = if (name == "All") name else "$name ($count)"
                    Surface(
                        onClick = { selectedFilter = name },
                        shape = RoundedCornerShape(20.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f)
                        },
                        border = null,
                        modifier = Modifier.height(36.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            Text(
                                text = labelText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.surface
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Activities List matching image_ae11436d.png
            if (filteredList.isNotEmpty()) {
                val activityHaptic = LocalHapticFeedback.current
                val activityPullState = rememberPullToRefreshState()
                var isRefreshingActivity by remember { mutableStateOf(false) }
                val activityRefreshScope = rememberCoroutineScope()
                PullToRefreshBox(
                    isRefreshing = isRefreshingActivity,
                    onRefresh = {
                        activityHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        activityRefreshScope.launch {
                            isRefreshingActivity = true
                            kotlinx.coroutines.delay(350L)
                            isRefreshingActivity = false
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    state = activityPullState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = activityPullState,
                            isRefreshing = isRefreshingActivity,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    }
                ) {
                LazyColumn(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Active Downloads Section
                    if (selectedFilter == "All" || selectedFilter == "Downloading") {
                        if (downloadingItems.isNotEmpty()) {
                            itemsIndexed(downloadingItems, key = { index, item -> "active_${item.id}_$index" }) { _, item ->
                                val isRowSelected = item.id in selectedActivityIds
                                ActiveDownloadRow(
                                    item = item,
                                    currentTimeMillis = currentTimeMillis,
                                    isSelected = isRowSelected,
                                    onSelectClick = if (isSelectionMode) {
                                        {
                                            selectedActivityIds = if (isRowSelected) selectedActivityIds - item.id else selectedActivityIds + item.id
                                        }
                                    } else null,
                                    onLongClick = {
                                        selectedActivityIds = if (isRowSelected) selectedActivityIds - item.id else selectedActivityIds + item.id
                                    },
                                    onPauseResume = {
                                        if (item.isPaused) {
                                            DownloadActivityManager.resumeDownload(context, item.id)
                                        } else {
                                            DownloadActivityManager.pauseDownload(context, item.id)
                                        }
                                    }
                                )
                            }
                        }
                    }

                    // Failed Downloads Section
                    if (selectedFilter == "All" || selectedFilter == "Failed") {
                        if (failedItems.isNotEmpty()) {
                            itemsIndexed(failedItems, key = { index, item -> "failed_${item.id}_$index" }) { _, item ->
                                val isRowSelected = item.id in selectedActivityIds
                                FailedDownloadRow(
                                    item = item,
                                    currentTimeMillis = currentTimeMillis,
                                    isSelected = isRowSelected,
                                    onSelectClick = if (isSelectionMode) {
                                        {
                                            selectedActivityIds = if (isRowSelected) selectedActivityIds - item.id else selectedActivityIds + item.id
                                        }
                                    } else null,
                                    onLongClick = {
                                        selectedActivityIds = if (isRowSelected) selectedActivityIds - item.id else selectedActivityIds + item.id
                                    },
                                    onRetry = {
                                        DownloadActivityManager.retryDownload(context, item.id)
                                    },
                                    onDelete = {
                                        DownloadActivityManager.deleteActivity(item.id)
                                    }
                                )
                            }
                        }
                    }

                    // Past Downloads Header & Items
                    if (selectedFilter == "All" || selectedFilter == "Finished") {
                        if (finishedItems.isNotEmpty()) {
                            item(key = "past_downloads_header_label") {
                                Text(
                                    text = "Past downloads",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 15.sp,
                                    modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
                                )
                            }
                            itemsIndexed(finishedItems, key = { index, item -> "finished_${item.id}_$index" }) { _, item ->
                                val isRowSelected = item.id in selectedActivityIds
                                FinishedDownloadRow(
                                    item = item,
                                    isSelected = isRowSelected,
                                    onClick = {
                                        if (isSelectionMode) {
                                            selectedActivityIds = if (isRowSelected) selectedActivityIds - item.id else selectedActivityIds + item.id
                                        } else {
                                            onOpenMedia?.invoke(item)
                                        }
                                    },
                                    onLongClick = {
                                        selectedActivityIds = if (isRowSelected) selectedActivityIds - item.id else selectedActivityIds + item.id
                                    }
                                )
                            }
                        }
                    }
                }
                }
            } else {
                // Empty state for current filter
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Inbox,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(52.dp)
                        )
                        Text(
                            text = if (activitySearchQuery.isNotBlank()) {
                                "No matching downloads"
                            } else {
                                when (selectedFilter) {
                                    "Downloading" -> "No active downloads"
                                    "Failed" -> "No failed downloads"
                                    "Finished" -> "No past downloads"
                                    else -> "No download activity yet"
                                }
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (activitySearchQuery.isNotBlank()) {
                                "Try another title, site, or format."
                            } else {
                                "Add media links to start downloading."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    // Controls Modal Bottom Sheet
    if (showControlsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showControlsSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Activity Controls",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (failedItems.isNotEmpty()) {
                    Button(
                        onClick = {
                            DownloadActivityManager.retryAllFailed(context)
                            showControlsSheet = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Retry All Failed (${failedItems.size})")
                    }
                }

                if (downloadingItems.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            DownloadActivityManager.cancelAllActive(context)
                            showControlsSheet = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Cancel All Active Downloads")
                    }
                }

                if (finishedItems.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            DownloadActivityManager.clearFinished()
                            showControlsSheet = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Clear Past Download History")
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/**
 * Removes short-lived signatures and tokens from diagnostics before they are displayed or copied.
 * The host, media path, HTTP status, and yt-dlp error text remain available for troubleshooting.
 */
private fun redactDownloadDiagnostic(message: String): String {
    val queryUrl = Regex(
        """(?i)(https?://[^\s?#]+|[a-z0-9._/-]+\.(?:m3u8|mpd|mp4|webm|ts))\?[^\s]+"""
    )
    return queryUrl.replace(message) { match ->
        val raw = match.value
        val trimmed = raw.trimEnd('.', ',', ';', ':', ')', ']', '}')
        val trailing = raw.substring(trimmed.length)
        val path = trimmed.substringBefore('?')
        "$path?[signed query redacted]$trailing"
    }.take(12_000)
}

/**
 * Thumbnail renderer for activity rows. HLS/DASH manifests are never sent to an image decoder.
 * A captured poster is preferred; completed videos fall back to their generated local frame/file.
 */
@Composable
private fun DownloadActivityPreview(
    item: DownloadActivityItem,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val youtubeId = remember(item.mediaUrl, item.sourceUrl) {
        com.amresalehin.emre.core.media.MediaClassifier.extractYouTubeVideoId(item.mediaUrl)
            ?: com.amresalehin.emre.core.media.MediaClassifier.extractYouTubeVideoId(item.sourceUrl)
    }
    val previewCandidates = remember(item.thumbnailUrl, item.localUri, item.mediaUrl, item.sourceUrl, item.isVideo, item.isAudio, item.isStream, item.mediaKind, youtubeId) {
        buildList {
            item.thumbnailUrl?.trim()?.takeIf { poster ->
                poster.isNotEmpty() &&
                    !com.amresalehin.emre.core.media.MediaClassifier.isStreamManifestUrl(poster) &&
                    !(item.isVideo && (
                        poster == item.localUri ||
                            poster == item.mediaUrl ||
                            poster == item.sourceUrl ||
                            poster.substringBefore('?').substringBefore('#').substringAfterLast('.').lowercase()
                                in setOf("mp4", "m4v", "webm", "mov", "mkv", "avi", "flv", "3gp", "ts", "m3u8", "mpd")
                    ))
            }?.let(::add)
            if (item.isVideo && youtubeId != null) {
                add("https://i.ytimg.com/vi/$youtubeId/hqdefault.jpg")
            }
            if (item.mediaKind == MediaKind.IMAGE) {
                item.localUri?.takeIf { it.isNotBlank() }?.let(::add)
                item.mediaUrl.takeIf { it.isNotBlank() }?.let(::add)
            }
        }.distinct()
    }
    var previewCandidateIndex by remember(item.id, previewCandidates) {
        mutableIntStateOf(0)
    }
    var previewFailed by remember(item.id, previewCandidates) {
        mutableStateOf(false)
    }
    val requestIndex = previewCandidateIndex
    val previewReference = previewCandidates.getOrNull(requestIndex)
    val model: Any? = remember(previewReference) {
        previewReference?.let { value ->
            val pathValue = value.removePrefix("file://")
            val localFile = if (value.startsWith("file://") ||
                (!value.startsWith("http://") && !value.startsWith("https://"))
            ) File(pathValue).takeIf { it.exists() && it.isFile && it.length() > 0L } else null
            localFile ?: value
        }
    }
    val request = remember(model, previewReference, item.downloadHeaders, item.sourceUrl, item.mediaUrl, requestIndex) {
        model?.let {
            val builder = ImageRequest.Builder(context).data(it).crossfade(false)
            val isRemote = previewReference?.startsWith("http://", true) == true ||
                previewReference?.startsWith("https://", true) == true
            if (isRemote) {
                val headers = item.downloadHeaders
                fun header(name: String): String? = headers.entries.firstOrNull {
                    it.key.equals(name, ignoreCase = true)
                }?.value?.takeIf { value -> value.isNotBlank() }
                builder.setHeader(
                    "User-Agent",
                    header("User-Agent") ?: com.amresalehin.emre.core.network.OkHttpDownloader.DEFAULT_USER_AGENT
                )
                builder.setHeader("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                header("Referer")?.let { builder.setHeader("Referer", it) }
                header("Cookie")?.let { builder.setHeader("Cookie", it) }
                header("Accept-Language")?.let { builder.setHeader("Accept-Language", it) }
            }
            builder.listener(
                onError = { _, _ ->
                    if (previewCandidateIndex == requestIndex) {
                        if (requestIndex < previewCandidates.lastIndex) {
                            previewCandidateIndex = requestIndex + 1
                        } else {
                            previewFailed = true
                        }
                    }
                }
            )
            builder.build()
        }
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (request == null || previewFailed) {
            DownloadActivityPreviewPlaceholder(item)
        } else {
            SubcomposeAsyncImage(
                model = request,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = { DownloadActivityPreviewPlaceholder(item) },
                error = { DownloadActivityPreviewPlaceholder(item) },
                success = { SubcomposeAsyncImageContent() }
            )
        }
        val duration = item.durationMillis?.takeIf { it > 0L }
        if (duration != null && (item.isVideo || item.isStream || item.isAudio)) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = Color.Black.copy(alpha = 0.78f),
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
            ) {
                Text(
                    text = formatDuration(duration),
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun DownloadActivityPreviewPlaceholder(item: DownloadActivityItem) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = when (item.mediaKind) {
                MediaKind.IMAGE -> Icons.Default.Image
                MediaKind.VIDEO -> Icons.Default.VideoLibrary
                MediaKind.AUDIO -> Icons.Default.Audiotrack
                MediaKind.DOCUMENT -> Icons.Default.Description
                MediaKind.ARCHIVE -> Icons.Outlined.Archive
                MediaKind.SUBTITLE -> Icons.Default.ClosedCaption
                MediaKind.PLAYLIST -> Icons.Default.QueueMusic
                MediaKind.FONT -> Icons.Default.FontDownload
                MediaKind.MODEL_3D -> Icons.Default.ViewInAr
                MediaKind.OTHER -> Icons.Default.InsertDriveFile
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
            modifier = Modifier.size(24.dp)
        )
    }
}

/**
 * Row displaying an active downloading item matching image_ae11436d.png
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActiveDownloadRow(
    item: DownloadActivityItem,
    onPauseResume: () -> Unit,
    modifier: Modifier = Modifier,
    currentTimeMillis: Long = System.currentTimeMillis(),
    isSelected: Boolean = false,
    onSelectClick: (() -> Unit)? = null,
    onLongClick: () -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
            .then(
                if (isSelected) Modifier.border(1.5.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(14.dp))
                else Modifier
            )
            .combinedClickable(
                onClick = { onSelectClick?.invoke() },
                onLongClick = onLongClick
            )
            .padding(if (isSelected) 6.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Thumbnail with format tag and play icon
        Box(
            modifier = Modifier
                .size(width = 96.dp, height = 62.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        ) {
            DownloadActivityPreview(
                item = item,
                modifier = Modifier.fillMaxSize()
            )

            // Dynamic format badge top-left (no false 4K)
            val formatBadge = getDisplayFormatBadge(item)
            if (formatBadge.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color.Black.copy(alpha = 0.8f),
                    modifier = Modifier
                        .padding(4.dp)
                        .align(Alignment.TopStart)
                ) {
                    Text(
                        text = formatBadge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        fontSize = 8.5.sp,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }

            // Play overlay if video
            if (item.isVideo) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.5f),
                    modifier = Modifier
                        .size(22.dp)
                        .align(Alignment.Center)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // Title, byte progress & speed / retry status, and linear progress bar
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )

            if (item.isRetrying) {
                val remainingSec = if (item.nextRetryTimestampMillis != null) {
                    ((item.nextRetryTimestampMillis - currentTimeMillis + 999L) / 1000L).coerceAtLeast(0L)
                } else 0L
                val retryLabel = if (remainingSec > 0) "Retrying in ${remainingSec}s" else "Retrying now..."
                Text(
                    text = retryLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp
                )
            } else {
                val speedText = DownloadActivityManager.formatSpeed(item.speedBytesPerSec)
                val bytesText = if (item.totalBytes > 0) {
                    "${DownloadActivityManager.formatBytes(item.bytesRead)} / ${DownloadActivityManager.formatBytes(item.totalBytes)}"
                } else {
                    "${DownloadActivityManager.formatBytes(item.bytesRead)} downloaded"
                }

                val durationText = item.durationMillis?.takeIf { it > 0L }?.let { formatDuration(it) }
                Text(
                    text = listOfNotNull(durationText, bytesText, speedText).joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }

            LinearProgressIndicator(
                progress = {
                    val p = if (item.isRetrying) 0.05f else item.progress
                    if (p.isNaN() || p.isInfinite() || p < 0f) 0.05f else p.coerceIn(0f, 1f)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = if (item.isRetrying) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            )
        }

        // Pause/Resume button matching image_ae11436d.png
        Surface(
            onClick = onPauseResume,
            shape = CircleShape,
            color = Color.Transparent,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(36.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (item.isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                    contentDescription = if (item.isPaused) "Resume" else "Pause",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Row displaying a failed item matching image_ae11436d.png with Retry and Delete buttons
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FailedDownloadRow(
    item: DownloadActivityItem,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    currentTimeMillis: Long = System.currentTimeMillis(),
    isSelected: Boolean = false,
    onSelectClick: (() -> Unit)? = null,
    onLongClick: () -> Unit = {}
) {
    var showErrorDetails by remember(item.id, item.errorMessage) { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current
    val diagnostic = remember(item.errorMessage) {
        redactDownloadDiagnostic(item.errorMessage ?: "Network error")
    }

    if (showErrorDetails) {
        AlertDialog(
            onDismissRequest = { showErrorDetails = false },
            title = { Text("Download error details") },
            text = {
                SelectionContainer {
                    Text(
                        text = diagnostic,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(diagnostic))
                        showErrorDetails = false
                    }
                ) {
                    Text("Copy diagnostic")
                }
            },
            dismissButton = {
                TextButton(onClick = { showErrorDetails = false }) {
                    Text("Close")
                }
            }
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
            .then(
                if (isSelected) Modifier.border(1.5.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(14.dp))
                else Modifier
            )
            .combinedClickable(
                onClick = { onSelectClick?.invoke() },
                onLongClick = onLongClick
            )
            .padding(if (isSelected) 6.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Thumbnail with dynamic format tag (NO false 4K)
        Box(
            modifier = Modifier
                .size(width = 96.dp, height = 62.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        ) {
            DownloadActivityPreview(
                item = item,
                modifier = Modifier.fillMaxSize()
            )

            val formatBadge = getDisplayFormatBadge(item)
            if (formatBadge.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color.Black.copy(alpha = 0.8f),
                    modifier = Modifier
                        .padding(4.dp)
                        .align(Alignment.TopStart)
                ) {
                    Text(
                        text = formatBadge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        fontSize = 8.5.sp,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }

        // Title and status/error message
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )

            if (item.isRetrying && item.nextRetryTimestampMillis != null) {
                val remainingSec = ((item.nextRetryTimestampMillis - currentTimeMillis + 999L) / 1000L).coerceAtLeast(1L)
                Text(
                    text = "Retrying in ${remainingSec}s",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            } else {
                val durationText = item.durationMillis?.takeIf { it > 0L }?.let { formatDuration(it) }
                if (durationText != null) {
                    Text(
                        text = durationText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.5.sp
                    )
                }
                val errorMsg = item.errorMessage ?: "Network error"
                Text(
                    text = "Failed • ${redactDownloadDiagnostic(errorMsg)}  ·  Tap for details",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clickable { showErrorDetails = true }.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
        }

        // Retry Button
        IconButton(
            onClick = onRetry,
            enabled = !item.isRetrying,
            modifier = Modifier.size(36.dp)
        ) {
            if (item.isRetrying) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "Retry download",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Delete Button
        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = "Delete",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * Row displaying a finished past download item matching image_ae11436d.png with green checkmark
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FinishedDownloadRow(
    item: DownloadActivityItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
    onLongClick: () -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
            .then(
                if (isSelected) Modifier.border(1.5.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(14.dp))
                else Modifier
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(if (isSelected) 6.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Thumbnail with format tag
        Box(
            modifier = Modifier
                .size(width = 96.dp, height = 62.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        ) {
            DownloadActivityPreview(
                item = item,
                modifier = Modifier.fillMaxSize()
            )

            val formatBadge = getDisplayFormatBadge(item)
            if (formatBadge.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color.Black.copy(alpha = 0.8f),
                    modifier = Modifier
                        .padding(4.dp)
                        .align(Alignment.TopStart)
                ) {
                    Text(
                        text = formatBadge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        fontSize = 8.5.sp,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }

        // Title and size • date
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )

            val sizeStr = DownloadActivityManager.formatBytes(item.bytesRead)
            val dateStr = DownloadActivityManager.formatDate(item.timestampMillis)
            val durationText = item.durationMillis?.takeIf { it > 0L }?.let { formatDuration(it) }
            Text(
                text = listOfNotNull(durationText, sizeStr, dateStr).joinToString(" • "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.5.sp
            )
        }

        // Monochrome finished checkmark icon
        Icon(
            imageVector = Icons.Outlined.CheckCircle,
            contentDescription = "Finished",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp)
        )
    }
}

package com.amresalehin.emre.navigation

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.CancellationException
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesomeMosaic
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.amresalehin.emre.R
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun FloatingSearchPill(
    label: String,
    onClick: () -> Unit,
    showMoreOptions: Boolean = false,
    onMenuClick: () -> Unit = {},
    onOptionsClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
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
                .testTag("floating_search_pill")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 4.dp, end = if (showMoreOptions) 4.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onMenuClick,
                    modifier = Modifier.size(44.dp).testTag("open_side_panel")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Menu,
                        contentDescription = "Open navigation menu",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(onClick = onClick)
                        .padding(start = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = "Search",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
                if (showMoreOptions) {
                    IconButton(
                        onClick = onOptionsClick,
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("home_options_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "View options",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FloatingNavigationBar(
    current: Destination,
    onSelect: (Destination) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("floating_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val items = listOf(
                Destination.HOME to ("Gallery" to Icons.Default.PhotoLibrary),
                Destination.ALBUMS to ("Discover" to Icons.Default.Explore),
                Destination.FILES to ("Files" to Icons.Outlined.Folder),
                Destination.ASK_EMRE to ("Ask" to Icons.Outlined.AutoAwesome),
                Destination.SETTINGS to ("Settings" to Icons.Outlined.Settings)
            )

            items.forEach { (dest, pair) ->
                val (label, icon) = pair
                val selected = current == dest
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val pillWidth by animateDpAsState(
                    targetValue = if (selected) 52.dp else 36.dp,
                    animationSpec = snap(),
                    label = "nav_pill_width"
                )
                val pillColor by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                    animationSpec = snap(),
                    label = "nav_pill_color"
                )
                val iconTint by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = snap(),
                    label = "nav_icon_tint"
                )
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh),
                    label = "nav_item_press"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 32.dp),
                            onClick = { onSelect(dest) }
                        )
                        .padding(vertical = 4.dp)
                        .testTag("nav_item_${label.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = pillColor,
                            modifier = Modifier.height(30.dp).width(pillWidth)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = label,
                                    tint = iconTint,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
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
fun SideNavigationDrawer(
    visible: Boolean,
    destination: Destination,
    albumFilter: String?,
    onNavigate: (Destination) -> Unit,
    onOpenBrowser: () -> Unit,
    onClose: () -> Unit
) {
    val drawerScope = rememberCoroutineScope()
    val drawerBackProgress = remember { Animatable(0f) }

    PredictiveBackHandler(enabled = visible) { progress: Flow<BackEventCompat> ->
        var cancelled = false
        try {
            progress.collect { backEvent ->
                drawerBackProgress.snapTo(backEvent.progress)
            }
            onClose()
        } catch (e: CancellationException) {
            cancelled = true
            drawerScope.launch {
                drawerBackProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f)
                )
            }
            throw e
        } finally {
            if (!cancelled) {
                drawerScope.launch { drawerBackProgress.snapTo(0f) }
            }
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(200)),
        exit = fadeOut(animationSpec = tween(180)),
        modifier = Modifier.fillMaxSize().zIndex(200f)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = drawerBackProgress.value.coerceIn(0f, 1f)
                    alpha = (1f - p * 0.65f).coerceIn(0f, 1f)
                }
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClose() }
                .testTag("side_panel_scrim")
        ) {
            Surface(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(304.dp)
                    .graphicsLayer {
                        val p = drawerBackProgress.value.coerceIn(0f, 1f)
                        translationX = -size.width * p
                    }
                    .animateEnterExit(
                        enter = slideInHorizontally(
                            initialOffsetX = { -it },
                            animationSpec = spring(
                                dampingRatio = 0.88f,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ),
                        exit = slideOutHorizontally(
                            targetOffsetX = { -it },
                            animationSpec = tween(180, easing = FastOutSlowInEasing)
                        )
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { /* Keep taps inside drawer from dismissing */ }
                    .testTag("side_panel"),
                shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 8.dp,
                shadowElevation = 16.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_app_logo),
                                    contentDescription = "Emre logo",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Emre", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text("Your media library", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = onClose) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close navigation menu")
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    Spacer(Modifier.height(12.dp))
                    val drawerSections: List<List<Triple<Destination?, String, androidx.compose.ui.graphics.vector.ImageVector>>> = listOf(
                        listOf(
                            Triple(Destination.HOME, "Gallery", Icons.Default.PhotoLibrary),
                            Triple(Destination.ALBUMS, "Discover", Icons.Default.Explore),
                            Triple(Destination.FILES, "Files", Icons.Outlined.Folder),
                            Triple(Destination.ASK_EMRE, "Ask Emre", Icons.Outlined.AutoAwesome),
                            Triple(Destination.EMRE_RESEARCH, "Research", Icons.Outlined.Search),
                            Triple(Destination.FAVOURITES, "Favourites", Icons.Default.Favorite)
                        ),
                        listOf(
                            Triple(Destination.PEOPLE, "People & pets", Icons.Outlined.Face),
                            Triple(Destination.MAP, "Map & Places", Icons.Default.Map),
                            Triple(Destination.GALLERY_3D, "3D Gallery", Icons.Outlined.AutoAwesome),
                            Triple(Destination.CONNECTIONS, "Connections", Icons.Outlined.Layers),
                            Triple(Destination.IMAGE_STUDIO, "Image Studio", Icons.Outlined.Tune),
                            Triple(Destination.VIDEO_EDITOR, "Video Editor", Icons.Default.VideoLibrary),
                            Triple(Destination.BATCH_ORGANIZER, "Batch Organizer", Icons.Outlined.DriveFileMove),
                            Triple(Destination.DATE_FIXER, "Date Fixer", Icons.Outlined.Schedule)
                        ),
                        listOf(
                            Triple(Destination.LOCKED_FOLDER, "Locked folder", Icons.Outlined.Lock),
                            Triple(Destination.ARCHIVE, "Archive", Icons.Outlined.Archive),
                            Triple(Destination.BIN, "Bin", Icons.Outlined.Delete)
                        ),
                        listOf(
                            Triple(Destination.MEDIA_INBOX, "Downloads", Icons.Default.Inbox),
                            Triple(null, "Browser", Icons.Default.Language),
                            Triple(Destination.SETTINGS, "Settings", Icons.Outlined.Settings),
                            Triple(Destination.INDEXING_STATUS, "Indexing Status", Icons.Default.Storage)
                        )
                    )

                    drawerSections.forEachIndexed { sectionIndex, group ->
                        if (sectionIndex > 0) {
                            Spacer(Modifier.height(6.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            Spacer(Modifier.height(6.dp))
                        }
                        group.forEach { (dest, label, icon) ->
                            val selected = dest != null && destination == dest && albumFilter == null
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                    .clickable {
                                        if (dest == null) onOpenBrowser() else onNavigate(dest)
                                    }
                                    .testTag(if (dest == null) "side_panel_browser" else "side_panel_${dest.name.lowercase()}")
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    icon,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.width(14.dp))
                                Text(
                                    label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }


                }
            }
        }
    }
}

private data class HomeSelectionAction(
    val label: String,
    val icon: ImageVector,
    val isDestructive: Boolean = false,
    val testTag: String,
    val onClick: () -> Unit
)

/**
 * Floating top selection bar matching [FloatingSearchPill] and CollectionSelectionTopBar.
 * Owns selection state controls (Close, count, Select All, plus optional secondary tools)
 * so [HomeSelectionToolbar] at the bottom can stay dedicated to thumb-zone item actions.
 */
@Composable
fun HomeSelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAllToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onInvertSelection: (() -> Unit)? = null,
    onEditMetadata: (() -> Unit)? = null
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
            .testTag("home_selection_top_bar")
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
                    .testTag("selection_close_button")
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
            if (onEditMetadata != null) {
                IconButton(
                    onClick = onEditMetadata,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("selection_edit_metadata_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Bulk edit metadata",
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
                        .testTag("selection_invert_button")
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
                    .testTag("selection_select_all_button")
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
 * Floating bottom action bar for gallery multi-select, matching CollectionSelectionActionBar
 * and [FloatingNavigationBar]. Dedicated to labeled item actions (horizontally scrollable
 * when more than 4 actions are visible) while [HomeSelectionTopBar] handles selection state.
 */
@Composable
fun HomeSelectionToolbar(
    onShare: () -> Unit,
    onMoveToLocked: () -> Unit,
    onMoveToBin: () -> Unit,
    onAddToAlbum: () -> Unit,
    onRemoveFromAlbum: (() -> Unit)? = null,
    onEditMetadata: (() -> Unit)? = null,
    onBatchGrade: (() -> Unit)? = null,
    onExportPdfOrCollage: (() -> Unit)? = null,
    onOpenImageStudio: (() -> Unit)? = null,
    onOpenVideoEditor: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val actions = buildList {
        add(
            HomeSelectionAction(
                label = "Share",
                icon = Icons.Outlined.Share,
                testTag = "selection_share_button",
                onClick = onShare
            )
        )
        add(
            HomeSelectionAction(
                label = "Album",
                icon = Icons.Default.CreateNewFolder,
                testTag = "selection_album_button",
                onClick = onAddToAlbum
            )
        )
        if (onRemoveFromAlbum != null) {
            add(
                HomeSelectionAction(
                    label = "Remove",
                    icon = Icons.Default.Remove,
                    testTag = "selection_remove_from_album_button",
                    onClick = onRemoveFromAlbum
                )
            )
        }
        add(
            HomeSelectionAction(
                label = "Lock",
                icon = Icons.Outlined.Lock,
                testTag = "selection_lock_button",
                onClick = onMoveToLocked
            )
        )
        add(
            HomeSelectionAction(
                label = "Bin",
                icon = Icons.Outlined.Delete,
                isDestructive = true,
                testTag = "selection_bin_button",
                onClick = onMoveToBin
            )
        )
        if (onOpenImageStudio != null) {
            add(
                HomeSelectionAction(
                    label = "Studio",
                    icon = Icons.Outlined.Tune,
                    testTag = "selection_image_toolbox_button",
                    onClick = onOpenImageStudio
                )
            )
        }
        if (onBatchGrade != null) {
            add(
                HomeSelectionAction(
                    label = "Grade",
                    icon = Icons.Outlined.AutoAwesome,
                    testTag = "selection_batch_grade_button",
                    onClick = onBatchGrade
                )
            )
        }
        if (onExportPdfOrCollage != null) {
            add(
                HomeSelectionAction(
                    label = "Export",
                    icon = Icons.Outlined.AutoAwesomeMosaic,
                    testTag = "selection_export_collage_button",
                    onClick = onExportPdfOrCollage
                )
            )
        }
        if (onOpenVideoEditor != null) {
            add(
                HomeSelectionAction(
                    label = "Video",
                    icon = Icons.Default.VideoLibrary,
                    testTag = "selection_video_editor_button",
                    onClick = onOpenVideoEditor
                )
            )
        }
        if (onEditMetadata != null) {
            add(
                HomeSelectionAction(
                    label = "Metadata",
                    icon = Icons.Outlined.Edit,
                    testTag = "selection_edit_metadata_button",
                    onClick = onEditMetadata
                )
            )
        }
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
            .testTag("floating_selection_toolbar")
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

/**
 * App-wide floating snackbar host matching the exact shape (RoundedCornerShape(28.dp)),
 * size (fillMaxWidth x 64.dp), and position (navigationBarsPadding + 16.dp horizontal /
 * 12.dp vertical padding at Alignment.BottomCenter) of FloatingNavigationBar.
 */
@Composable
fun GalleryFloatingSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val dismissThresholdPx = remember(density) { with(density) { 80.dp.toPx() } }
    val swipeExitDistancePx = remember(density) { with(density) { 360.dp.toPx() } }
    val scope = rememberCoroutineScope()

    SnackbarHost(
        hostState = hostState,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("gallery_floating_snackbar_host")
    ) { snackbarData ->
        val offsetX = remember(snackbarData) { Animatable(0f) }

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .graphicsLayer {
                    translationX = offsetX.value
                    alpha = (1f - abs(offsetX.value) / (dismissThresholdPx * 2.5f)).coerceIn(0.15f, 1f)
                }
                .pointerInput(snackbarData) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            scope.launch {
                                offsetX.snapTo(offsetX.value + dragAmount)
                            }
                        },
                        onDragEnd = {
                            val current = offsetX.value
                            if (abs(current) >= dismissThresholdPx) {
                                scope.launch {
                                    val target = if (current >= 0f) swipeExitDistancePx else -swipeExitDistancePx
                                    offsetX.animateTo(target, tween(140))
                                    snackbarData.dismiss()
                                }
                            } else {
                                scope.launch {
                                    offsetX.animateTo(
                                        0f,
                                        spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                offsetX.animateTo(
                                    0f,
                                    spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                            }
                        }
                    )
                }
                .testTag("gallery_floating_snackbar")
        ) {
            val hasAction = snackbarData.visuals.actionLabel != null
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 20.dp, end = if (hasAction) 12.dp else 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = snackbarData.visuals.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = if (hasAction) TextAlign.Start else TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                snackbarData.visuals.actionLabel?.let { actionLabel ->
                    Surface(
                        onClick = { snackbarData.performAction() },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ) {
                        Text(
                            text = actionLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                IconButton(
                    onClick = { snackbarData.dismiss() },
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("gallery_floating_snackbar_dismiss")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Dismiss",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

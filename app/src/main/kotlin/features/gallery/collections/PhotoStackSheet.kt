package com.amresalehin.emre.gallery.collections

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.gallery.locked.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.outlined.Check
import com.amresalehin.emre.gallery.albums.CollectionSelectionTopBar

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PhotoStackSheet(
    stack: PhotoStack,
    onDismiss: () -> Unit,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onSetTopPick: (stackId: String, mediaUri: String) -> Unit,
    onKeepOnlyTopPick: (urisToBin: Set<String>) -> Unit,
    onUnstack: (stackId: String) -> Unit,
    initialSelectedUri: String? = null,
    onKeepBestShot: ((KeepBestShotPlan) -> Unit)? = null
) {
    val context = LocalContext.current
    var selectedUri by remember(stack.id, initialSelectedUri) {
        mutableStateOf(PhotoStackActionPlanner.resolveSelectedItem(stack, initialSelectedUri).uri)
    }
    val selectedItem = remember(stack, selectedUri) {
        PhotoStackActionPlanner.resolveSelectedItem(stack, selectedUri)
    }
    var pendingKeepPlan by remember(stack.id) { mutableStateOf<KeepBestShotPlan?>(null) }
    var selectedBatchUris by remember(stack.id) { mutableStateOf<Set<String>>(emptySet()) }
    val isBatchSelecting = selectedBatchUris.isNotEmpty()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp)
                .testTag("photo_stack_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Photo stack · ${stack.count} photos",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                TextButton(
                    onClick = {
                        onUnstack(stack.id)
                        onDismiss()
                    }
                ) {
                    Text("Unstack")
                }
            }

            // Large preview of selected item
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable {
                        onDismiss()
                        onOpenInViewer(selectedItem, stack.items)
                    },
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = ThumbnailUtils.buildViewerRequest(
                        context = context,
                        uri = selectedItem.uri,
                        isVideo = selectedItem.isVideo,
                        cacheVersion = ThumbnailUtils.thumbnailVersionToken(selectedItem)
                    ),
                    contentDescription = selectedItem.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                if (selectedItem.uri == stack.topPick.uri) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.88f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Top pick",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Fullscreen,
                        contentDescription = "Open full screen",
                        tint = Color.White,
                        modifier = Modifier.padding(6.dp).size(18.dp)
                    )
                }
            }

            if (isBatchSelecting) {
                CollectionSelectionTopBar(
                    selectedCount = selectedBatchUris.size,
                    allSelected = selectedBatchUris.size == stack.items.size,
                    onClose = { selectedBatchUris = emptySet() },
                    onToggleSelectAll = {
                        selectedBatchUris = if (selectedBatchUris.size == stack.items.size) {
                            emptySet()
                        } else {
                            stack.items.map { it.uri }.toSet()
                        }
                    }
                )
            }

            // Filmstrip selector (tap to preview, long-tap to multi-select)
            LazyRow(
                flingBehavior = rememberGalleryFlingBehavior(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                itemsIndexed(stack.items, key = { _, item -> item.uri }) { _, item ->
                    val isSelected = item.uri == selectedItem.uri
                    val isBatchChecked = item.uri in selectedBatchUris
                    val isTopPick = item.uri == stack.topPick.uri
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .combinedClickable(
                                onClick = {
                                    if (isBatchSelecting) {
                                        selectedBatchUris = if (isBatchChecked) {
                                            selectedBatchUris - item.uri
                                        } else {
                                            selectedBatchUris + item.uri
                                        }
                                    } else {
                                        selectedUri = item.uri
                                    }
                                },
                                onLongClick = {
                                    selectedBatchUris = if (isBatchChecked) {
                                        selectedBatchUris - item.uri
                                    } else {
                                        selectedBatchUris + item.uri
                                    }
                                }
                            )
                    ) {
                        AsyncImage(
                            model = ThumbnailUtils.buildThumbnailRequest(context, item.uri, 160, 160),
                            contentDescription = item.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (isSelected) {
                            Surface(
                                color = Color.Transparent,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxSize()
                            ) {}
                        }
                        if (isBatchSelecting) {
                            Surface(
                                shape = CircleShape,
                                color = if (isBatchChecked) MaterialTheme.colorScheme.inverseSurface else Color.Black.copy(alpha = 0.45f),
                                border = if (isBatchChecked) null else BorderStroke(1.5.dp, Color.White.copy(alpha = 0.85f)),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(4.dp)
                                    .size(20.dp)
                            ) {
                                if (isBatchChecked) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (isTopPick) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(18.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = "Top pick",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(3.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Actions row
            if (isBatchSelecting) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val unselectedToBin = stack.items.map { it.uri }.toSet() - selectedBatchUris
                    FilledTonalButton(
                        onClick = {
                            if (unselectedToBin.isNotEmpty()) {
                                onKeepOnlyTopPick(unselectedToBin)
                                selectedBatchUris = emptySet()
                                onDismiss()
                            }
                        },
                        enabled = unselectedToBin.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Keep selected", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = {
                            val targets = selectedBatchUris
                            selectedBatchUris = emptySet()
                            onKeepOnlyTopPick(targets)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Bin selected", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (selectedItem.uri != stack.topPick.uri) {
                    FilledTonalButton(
                        onClick = { onSetTopPick(stack.id, selectedItem.uri) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Set top pick", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    FilledTonalButton(
                        onClick = {
                            onDismiss()
                            onOpenInViewer(selectedItem, stack.items)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Fullscreen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                OutlinedButton(
                    onClick = {
                        pendingKeepPlan = PhotoStackActionPlanner.planKeepBestShot(stack, selectedItem.uri)
                    },
                    enabled = stack.count > 1,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("photo_stack_keep_best_button")
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Keep best shot", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    pendingKeepPlan?.let { plan ->
        AlertDialog(
            onDismissRequest = { pendingKeepPlan = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Keep this shot only?") },
            text = {
                Text(
                    "Move ${plan.binCount} other ${if (plan.binCount == 1) "photo" else "photos"} in this stack to Bin?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingKeepPlan = null
                        if (onKeepBestShot != null) {
                            onKeepBestShot(plan)
                        } else {
                            onKeepOnlyTopPick(plan.urisToBin)
                        }
                        onDismiss()
                    }
                ) {
                    Text(
                        text = "Move to Bin",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingKeepPlan = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

/**
 * Google Photos-style bottom filmstrip shown inside the full-screen Viewer when
 * viewing any photo that belongs to a photo stack.
 */
@Composable
fun ViewerPhotoStackStrip(
    stack: PhotoStack,
    currentItem: MediaItem,
    onSelectItem: (MediaItem) -> Unit,
    onSetTopPick: (stackId: String, mediaUri: String) -> Unit,
    onKeepOnlyCurrent: (othersToBin: List<MediaItem>) -> Unit,
    onUnstack: (stackId: String) -> Unit,
    onOpenStackSheet: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val currentIndex = remember(stack.items, currentItem.uri) {
        stack.items.indexOfFirst { it.uri == currentItem.uri }.coerceAtLeast(0)
    }
    val isTopPick = currentItem.uri == stack.topPick.uri
    var showMenu by remember { mutableStateOf(false) }
    var confirmKeepOnly by remember { mutableStateOf(false) }

    LaunchedEffect(stack.id, currentIndex) {
        if (currentIndex in stack.items.indices) {
            runCatching { listState.animateScrollToItem(currentIndex) }
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color.Black.copy(alpha = 0.68f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("viewer_photo_stack_strip")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    onClick = { onOpenStackSheet?.invoke() },
                    enabled = onOpenStackSheet != null,
                    shape = CircleShape,
                    color = if (onOpenStackSheet != null) Color.White.copy(alpha = 0.14f) else Color.Transparent,
                    modifier = Modifier.testTag("viewer_photo_stack_open_sheet")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Layers,
                            contentDescription = "Manage photo stack",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${currentIndex + 1} / ${stack.count}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isTopPick) {
                        Surface(
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.18f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Top pick",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }
                        }
                    } else {
                        Surface(
                            onClick = { onSetTopPick(stack.id, currentItem.uri) },
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Set as top pick",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White
                                )
                            }
                        }
                    }

                    Box {
                        IconButton(
                            onClick = { showMenu = true },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = "Stack options",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            if (onOpenStackSheet != null) {
                                DropdownMenuItem(
                                    text = { Text("Manage stack") },
                                    leadingIcon = { Icon(Icons.Default.Layers, contentDescription = null) },
                                    onClick = {
                                        showMenu = false
                                        onOpenStackSheet()
                                    }
                                )
                            }
                            if (!isTopPick) {
                                DropdownMenuItem(
                                    text = { Text("Set as top pick") },
                                    leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) },
                                    onClick = {
                                        showMenu = false
                                        onSetTopPick(stack.id, currentItem.uri)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Keep best shot") },
                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    confirmKeepOnly = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Unstack photos") },
                                leadingIcon = { Icon(Icons.Default.Layers, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    onUnstack(stack.id)
                                }
                            )
                        }
                    }
                }
            }

            LazyRow(
                flingBehavior = rememberGalleryFlingBehavior(),
                state = listState,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                itemsIndexed(stack.items, key = { _, member -> member.uri }) { _, member ->
                    val selected = member.uri == currentItem.uri
                    val memberIsTopPick = member.uri == stack.topPick.uri
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectItem(member) }
                    ) {
                        AsyncImage(
                            model = remember(member.uri, context) {
                                ThumbnailUtils.buildThumbnailRequest(context, member.uri, 144, 144)
                            },
                            contentDescription = member.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (selected) {
                            Surface(
                                color = Color.Transparent,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(2.dp, Color.White),
                                modifier = Modifier.fillMaxSize()
                            ) {}
                        }
                        if (memberIsTopPick) {
                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(3.dp)
                                    .size(15.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = "Top pick",
                                    tint = Color.White,
                                    modifier = Modifier.padding(2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmKeepOnly) {
        val plan = remember(stack, currentItem.uri) {
            PhotoStackActionPlanner.planKeepBestShot(stack, currentItem.uri)
        }
        if (plan != null) {
            AlertDialog(
                onDismissRequest = { confirmKeepOnly = false },
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                title = { Text("Keep this shot only?") },
                text = {
                    Text(
                        "Move ${plan.binCount} other ${if (plan.binCount == 1) "photo" else "photos"} in this stack to Bin?"
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmKeepOnly = false
                            onKeepOnlyCurrent(plan.itemsToBin)
                        }
                    ) {
                        Text("Move to Bin", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmKeepOnly = false }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }
}

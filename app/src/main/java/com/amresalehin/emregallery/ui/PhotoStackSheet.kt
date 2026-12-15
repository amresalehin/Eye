package com.amresalehin.emregallery.ui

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
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.MediaQualityScore
import com.amresalehin.emregallery.data.MediaQualityScorer
import com.amresalehin.emregallery.data.PhotoStack

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoStackSheet(
    stack: PhotoStack,
    onDismiss: () -> Unit,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onSetTopPick: (stackId: String, mediaUri: String) -> Unit,
    onKeepOnlyTopPick: (urisToBin: Set<String>) -> Unit,
    onUnstack: (stackId: String) -> Unit
) {
    val context = LocalContext.current
    var selectedItem by remember(stack.id) { mutableStateOf(stack.topPick) }
    var qualityScores by remember(stack.id) { mutableStateOf<Map<String, MediaQualityScore>>(emptyMap()) }
    var autoBestUri by remember(stack.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(stack.id) {
        val (best, map) = MediaQualityScorer.pickBestShot(context, stack.items)
        qualityScores = map
        autoBestUri = best.uri
    }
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
                .padding(bottom = 28.dp),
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val bestUri = autoBestUri
                    if (bestUri != null && bestUri != stack.topPick.uri) {
                        TextButton(
                            onClick = {
                                onSetTopPick(stack.id, bestUri)
                                stack.items.firstOrNull { it.uri == bestUri }?.let { selectedItem = it }
                            }
                        ) {
                            Text("Auto-Best")
                        }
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
                    model = ThumbnailUtils.buildViewerRequest(context, selectedItem.uri, selectedItem.isVideo),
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
                        imageVector = Icons.Default.Fullscreen,
                        contentDescription = "Open full screen",
                        tint = Color.White,
                        modifier = Modifier.padding(6.dp).size(18.dp)
                    )
                }
            }

            // Filmstrip selector
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                itemsIndexed(stack.items, key = { _, item -> item.uri }) { _, item ->
                    val isSelected = item.uri == selectedItem.uri
                    val isTopPick = item.uri == stack.topPick.uri
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { selectedItem = item }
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
            Row(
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
                        Icon(Icons.Default.Fullscreen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                OutlinedButton(
                    onClick = {
                        val toBin = stack.items
                            .filterNot { it.uri == selectedItem.uri }
                            .mapTo(HashSet()) { it.uri }
                        if (toBin.isNotEmpty()) {
                            onKeepOnlyTopPick(toBin)
                        }
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Keep this only", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = null,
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
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Stack options",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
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
                                text = { Text("Keep this photo only") },
                                leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null) },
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
        val others = remember(stack.items, currentItem.uri) {
            stack.items.filterNot { it.uri == currentItem.uri }
        }
        AlertDialog(
            onDismissRequest = { confirmKeepOnly = false },
            title = { Text("Keep this photo only?") },
            text = {
                Text(
                    "Move ${others.size} other ${if (others.size == 1) "photo" else "photos"} in this stack to Bin?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmKeepOnly = false
                        if (others.isNotEmpty()) {
                            onKeepOnlyCurrent(others)
                        }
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

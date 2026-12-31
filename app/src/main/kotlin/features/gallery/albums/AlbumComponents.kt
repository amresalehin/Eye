package com.amresalehin.emre.gallery.albums

import com.amresalehin.emre.core.ui.EmreTextField
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.preferences.hasDuplicateCustomAlbumPath
import java.util.Locale
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.gallery.home.HomeSlideSelectionController
import com.amresalehin.emre.gallery.home.SectionSelectAllHeader
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.gallery.home.rememberSlideSelectionGestureModifier
import com.amresalehin.emre.gallery.home.rememberSlideSelectionTargetModifier

internal fun formatItemCount(count: Int): String =
    if (count == 1) "1 item" else "$count items"

@Composable
fun CreateAlbumDialog(
    presetParent: String = "",
    existingAlbums: List<CustomAlbum> = emptyList(),
    onDismiss: () -> Unit,
    onConfirm: (name: String, parentPath: String) -> Unit
) {
    var albumName by remember { mutableStateOf("") }
    var parentPath by remember { mutableStateOf(presetParent) }
    var showParentDropdown by remember { mutableStateOf(false) }
    val isDuplicate = remember(albumName, parentPath, existingAlbums) {
        hasDuplicateCustomAlbumPath(existingAlbums, albumName, parentPath)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (parentPath.isBlank()) "Create New Album" else "Create Nested Album")
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                EmreTextField(
                    value = albumName,
                    onValueChange = { albumName = it },
                    label = { Text("Album Name") },
                    singleLine = true,
                    isError = isDuplicate,
                    supportingText = if (isDuplicate) {
                        { Text("An album with this name already exists here.") }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )

                if (existingAlbums.isNotEmpty()) {
                    Column {
                        Text(
                            text = "Parent album (optional):",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Box {
                            OutlinedButton(
                                onClick = { showParentDropdown = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (parentPath.isBlank()) "None (Root level)" else parentPath,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                            DropdownMenu(
                                expanded = showParentDropdown,
                                onDismissRequest = { showParentDropdown = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("None (Root level)") },
                                    onClick = {
                                        parentPath = ""
                                        showParentDropdown = false
                                    }
                                )
                                existingAlbums.forEach { alb ->
                                    DropdownMenuItem(
                                        text = { Text(alb.fullPath, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)) },
                                        onClick = {
                                            parentPath = alb.fullPath
                                            showParentDropdown = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (albumName.isNotBlank() && !isDuplicate) {
                        onConfirm(albumName.trim(), parentPath)
                    }
                },
                enabled = albumName.isNotBlank() && !isDuplicate
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToAlbumBottomSheet(
    item: MediaItem,
    customAlbums: List<CustomAlbum>,
    onDismiss: () -> Unit,
    onToggleAlbum: (CustomAlbum) -> Unit,
    onCreateNewAlbum: () -> Unit,
    title: String = "Add to Album"
) {
    AddToAlbumBottomSheet(
        items = listOf(item),
        customAlbums = customAlbums,
        onDismiss = onDismiss,
        onToggleAlbum = onToggleAlbum,
        onCreateNewAlbum = onCreateNewAlbum,
        title = title
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToAlbumBottomSheet(
    items: List<MediaItem>,
    customAlbums: List<CustomAlbum>,
    onDismiss: () -> Unit,
    onToggleAlbum: (CustomAlbum) -> Unit,
    onCreateNewAlbum: () -> Unit,
    title: String = if (items.size > 1) "Add ${items.size} items to Album" else "Add to Album"
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PhotoAlbum,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
                TextButton(
                    onClick = {
                        onDismiss()
                        onCreateNewAlbum()
                    }
                ) {
                    Icon(Icons.Outlined.PhotoAlbum, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("New Album")
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (customAlbums.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.PhotoAlbum,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "No albums yet. Tap 'New Album' to create one and organize your media.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(customAlbums, key = { it.id }) { album ->
                        val inCount = remember(album.mediaUris, items) {
                            items.count { it.uri in album.mediaUris }
                        }
                        val contains = items.isNotEmpty() && inCount == items.size
                        val partiallyContained = items.size > 1 && inCount in 1 until items.size
                        Surface(
                            onClick = { onToggleAlbum(album) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (contains) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(
                                1.dp,
                                if (contains) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(
                                                if (contains) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                                                else MaterialTheme.colorScheme.surface
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.PhotoAlbum,
                                            contentDescription = null,
                                            tint = if (contains) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = album.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        if (album.parentPath.isNotBlank()) {
                                            Text(
                                                text = album.parentPath,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                        }
                                        Text(
                                            text = if (partiallyContained) {
                                                "${formatItemCount(album.mediaUris.size)} · $inCount/${items.size} already in album"
                                            } else {
                                                formatItemCount(album.mediaUris.size)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }
                                Checkbox(
                                    checked = contains,
                                    onCheckedChange = { onToggleAlbum(album) }
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Done")
            }
        }
    }
}

@Composable
fun AddPhotosToAlbumDialog(
    album: CustomAlbum,
    allMedia: List<MediaItem>,
    onDismiss: () -> Unit,
    onAddSelected: (List<String>) -> Unit
) {
    var selectedUris by remember(album.id) { mutableStateOf<Set<String>>(emptySet()) }
    var searchQuery by remember(album.id) { mutableStateOf("") }
    val candidateMedia = remember(allMedia, album.mediaUris) {
        allMedia.filterNot { it.uri in album.mediaUris }
    }
    val filteredCandidates = remember(candidateMedia, searchQuery) {
        val q = searchQuery.trim()
        if (q.isBlank()) candidateMedia
        else candidateMedia.filter {
            it.name.contains(q, ignoreCase = true) || it.relativePath.contains(q, ignoreCase = true)
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val pickerGridState = rememberLazyGridState()
    val slideSelectionController = remember(album.id) { HomeSlideSelectionController() }
    val allFilteredSelected = remember(filteredCandidates, selectedUris) {
        filteredCandidates.isNotEmpty() && filteredCandidates.all { it.uri in selectedUris }
    }
    SideEffect {
        slideSelectionController.updateSelection(
            selectedUris = selectedUris,
            onSelectionChange = { selectedUris = it },
            onTap = { item ->
                selectedUris = if (item.uri in selectedUris) {
                    selectedUris - item.uri
                } else {
                    selectedUris + item.uri
                }
            },
            orderedMedia = filteredCandidates
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Add to ${album.name}",
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        },
        text = {
            if (candidateMedia.isEmpty()) {
                Text("All available photos and videos are already in this album.")
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EmreTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Filter by name or folder…") },
                        singleLine = true,
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Clear filter", modifier = Modifier.size(18.dp))
                                }
                            }
                        } else null,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (filteredCandidates.isNotEmpty()) {
                        SectionSelectAllHeader(
                            title = if (allFilteredSelected) "Deselect all" else "Select all",
                            itemCount = filteredCandidates.size,
                            allSelected = allFilteredSelected,
                            onToggleSelectGroup = {
                                val visibleUris = filteredCandidates.mapTo(HashSet()) { it.uri }
                                selectedUris = if (allFilteredSelected) {
                                    selectedUris - visibleUris
                                } else {
                                    selectedUris + visibleUris
                                }
                            }
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                    ) {
                        if (filteredCandidates.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "No matching media found.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyVerticalGrid(
                                flingBehavior = rememberGalleryFlingBehavior(),
                                state = pickerGridState,
                                columns = GridCells.Fixed(3),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(rememberSlideSelectionGestureModifier(slideSelectionController, pickerGridState)),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(filteredCandidates, key = { it.id }) { item ->
                                    val isSelected = item.uri in selectedUris
                                    Box(
                                        modifier = Modifier
                                            .aspectRatio(1f)
                                            .then(rememberSlideSelectionTargetModifier(item, slideSelectionController))
                                            .clip(RoundedCornerShape(8.dp))
                                    ) {
                                        AsyncImage(
                                            model = remember(item.uri, context) {
                                                ThumbnailUtils.buildThumbnailRequest(context, item.uri)
                                            },
                                            contentDescription = item.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        if (item.isVideo) {
                                            Icon(
                                                imageVector = Icons.Default.Videocam,
                                                contentDescription = "Video",
                                                tint = Color.White,
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(4.dp)
                                                    .size(16.dp)
                                            )
                                        }
                                        if (isSelected) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.CheckCircle,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(28.dp)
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
        },
        confirmButton = {
            Button(
                onClick = { onAddSelected(selectedUris.toList()) },
                enabled = selectedUris.isNotEmpty()
            ) {
                Text("Add (${selectedUris.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun CollectionPill(
    title: String,
    count: String,
    icon: ImageVector,
    iconTint: Color = MaterialTheme.colorScheme.onSurface,
    iconBg: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tag = "collection_pill_" + title.lowercase(Locale.ROOT).replace(" ", "_")
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .testTag(tag),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 3.5.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (count.isNotBlank()) {
                    Text(
                        text = count,
                        style = MaterialTheme.typography.bodySmall,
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

@Composable
fun CollectionTile(
    title: String,
    count: String = "",
    icon: ImageVector,
    iconTint: Color = MaterialTheme.colorScheme.onSurface,
    iconBg: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tag = "collection_tile_" + title.lowercase(Locale.ROOT).replace(" ", "_")
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag(tag),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 3.5.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    text = count,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
        }
    }
}

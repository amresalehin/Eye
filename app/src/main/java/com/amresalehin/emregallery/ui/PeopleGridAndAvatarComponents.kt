package com.amresalehin.emregallery.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.EnteFaceConstants
import com.amresalehin.emregallery.face.FaceEngineRegistry
import com.amresalehin.emregallery.face.FaceThumbnailHelper
import com.amresalehin.emregallery.face.PersonSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeopleViewOptionsBottomSheet(
    groupByInitials: Boolean,
    sortBy: String,
    sortDirection: String,
    selectedEngineId: String,
    engineSelectionEnabled: Boolean,
    onEngineChange: (String) -> Unit,
    onApply: (groupByInitials: Boolean, sortBy: String, sortDirection: String) -> Unit
) {
    var tempGroupByInitials by remember(groupByInitials) {
        mutableStateOf(groupByInitials)
    }
    var tempSortBy by remember(sortBy) {
        mutableStateOf(sortBy)
    }
    var tempSortDirection by remember(sortDirection) {
        mutableStateOf(sortDirection)
    }
    val applySelections = {
        onApply(tempGroupByInitials, tempSortBy, tempSortDirection)
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = applySelections,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(
                text = "Face Engine",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PeopleViewOptionCard(
                    label = "Buffalo-L",
                    icon = Icons.Default.Face,
                    selected = selectedEngineId == BuffaloLFaceEngine.ENGINE_ID,
                    testTag = "people_engine_buffalo_l",
                    enabled = engineSelectionEnabled,
                    modifier = Modifier.weight(1f),
                    onClick = { onEngineChange(BuffaloLFaceEngine.ENGINE_ID) }
                )
                PeopleViewOptionCard(
                    label = "YOLO5",
                    icon = Icons.Default.AutoAwesome,
                    selected = selectedEngineId == EnteFaceConstants.ENGINE_ID,
                    testTag = "people_engine_ente",
                    enabled = engineSelectionEnabled,
                    labelMaxLines = 2,
                    modifier = Modifier.weight(1f),
                    onClick = { onEngineChange(EnteFaceConstants.ENGINE_ID) }
                )
            }

            Text(
                text = "Group By",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PeopleViewOptionCard(
                    label = "None",
                    icon = Icons.Default.Block,
                    selected = !tempGroupByInitials,
                    testTag = "people_group_none",
                    modifier = Modifier.weight(1f),
                    onClick = { tempGroupByInitials = false }
                )
                PeopleViewOptionCard(
                    label = "Initials",
                    icon = Icons.Default.TextFields,
                    selected = tempGroupByInitials,
                    testTag = "people_group_initials",
                    modifier = Modifier.weight(1f),
                    onClick = { tempGroupByInitials = true }
                )
            }

            Text(
                text = "Sort By",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PeopleViewOptionCard(
                    label = "Count",
                    icon = Icons.Default.BarChart,
                    selected = tempSortBy == "count",
                    sortDirection = tempSortDirection,
                    testTag = "people_sort_count",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (tempSortBy == "count") {
                            tempSortDirection = if (tempSortDirection == "asc") "desc" else "asc"
                        } else {
                            tempSortBy = "count"
                            tempSortDirection = "desc"
                        }
                    },
                    onAscendingClick = {
                        tempSortBy = "count"
                        tempSortDirection = "asc"
                    },
                    onDescendingClick = {
                        tempSortBy = "count"
                        tempSortDirection = "desc"
                    }
                )
                PeopleViewOptionCard(
                    label = "Initial",
                    icon = Icons.Default.SortByAlpha,
                    selected = tempSortBy == "initial",
                    sortDirection = tempSortDirection,
                    testTag = "people_sort_initial",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (tempSortBy == "initial") {
                            tempSortDirection = if (tempSortDirection == "asc") "desc" else "asc"
                        } else {
                            tempSortBy = "initial"
                            tempSortDirection = "asc"
                        }
                    },
                    onAscendingClick = {
                        tempSortBy = "initial"
                        tempSortDirection = "asc"
                    },
                    onDescendingClick = {
                        tempSortBy = "initial"
                        tempSortDirection = "desc"
                    }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = {
                        tempGroupByInitials = false
                        tempSortBy = "count"
                        tempSortDirection = "desc"
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("people_view_options_reset")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            Icons.Default.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Reset to Default",
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PeopleViewOptionCard(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    sortDirection: String? = null,
    onAscendingClick: (() -> Unit)? = null,
    onDescendingClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    labelMaxLines: Int = 1,
    onClick: () -> Unit
) {
    Surface(
        onClick = { if (enabled) onClick() },
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (selected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        modifier = modifier
            .height(if (labelMaxLines > 1) 88.dp else 82.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (selected && sortDirection == null) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    if (sortDirection != null && onAscendingClick != null && onDescendingClick != null) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.10f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)
                                    }
                                )
                                .padding(horizontal = 2.dp, vertical = 2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable(onClick = onAscendingClick),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowUpward,
                                    contentDescription = "Ascending",
                                    modifier = Modifier.size(14.dp),
                                    tint = if (selected && sortDirection == "asc") {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    }
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable(onClick = onDescendingClick),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowDownward,
                                    contentDescription = "Descending",
                                    modifier = Modifier.size(14.dp),
                                    tint = if (selected && sortDirection == "desc") {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    }
                                )
                            }
                        }
                    }
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = labelMaxLines,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun PeopleGridItem(
    person: PersonSummary,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            PersonAvatar(person = person, size = 108.dp)
            if (person.isPinned) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.surface),
                    modifier = Modifier
                        .padding(4.dp)
                        .size(22.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = "Pinned",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
        if (person.isNamed && person.displayName.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = person.displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun PersonAvatar(
    person: PersonSummary,
    size: androidx.compose.ui.unit.Dp = 88.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val targetUri = person.portraitUri ?: person.sampleUri
    val faceIndex = person.portraitFaceIndex ?: 0
    val parsedUri = remember(targetUri) {
        targetUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }
    var faceBitmap by remember(
        person.id,
        targetUri,
        faceIndex,
        person.portraitBounds,
        person.engineId
    ) {
        mutableStateOf(
            parsedUri?.let { uri ->
                FaceThumbnailHelper.peekMemoryCache(
                    uri = uri,
                    faceIndex = faceIndex,
                    engineId = person.engineId,
                    providedBounds = person.portraitBounds,
                    cropExpansion = FaceThumbnailHelper.DEFAULT_AVATAR_CROP_EXPANSION,
                    squareCrop = true
                )
            }
        )
    }

    LaunchedEffect(
        person.id,
        targetUri,
        faceIndex,
        person.portraitBounds,
        person.engineId
    ) {
        if (faceBitmap != null) return@LaunchedEffect
        val uri = parsedUri ?: return@LaunchedEffect
        faceBitmap = FaceThumbnailHelper.getFaceCropSuspending(
            context = context,
            uri = uri,
            faceIndex = faceIndex,
            engineId = person.engineId,
            providedBounds = person.portraitBounds,
            // Detector boxes tightly follow facial features; include the head and
            // surrounding context in a square crop for a less zoomed avatar.
            cropExpansion = FaceThumbnailHelper.DEFAULT_AVATAR_CROP_EXPANSION,
            squareCrop = true
        )
    }

    val currentFaceBitmap = faceBitmap
    val currentImageBitmap = remember(currentFaceBitmap) { currentFaceBitmap?.asImageBitmap() }
    if (currentImageBitmap != null) {
        androidx.compose.foundation.Image(
            bitmap = currentImageBitmap,
            contentDescription = if (person.isNamed) person.displayName else "Person",
            modifier = modifier
                .size(size)
                .clip(CircleShape),
            contentScale = ContentScale.Crop
        )
    } else {
        Surface(
            modifier = modifier.size(size),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (person.isNamed && person.displayName.isNotBlank()) {
                    Text(
                        text = person.displayName.trim().take(1).uppercase(),
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = (size.value * 0.38f).sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else {
                    Icon(
                        Icons.Default.Face,
                        contentDescription = null,
                        modifier = Modifier.size(size * 0.45f),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}


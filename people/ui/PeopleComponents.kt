package com.amresalehin.emregallery.people.ui

import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.core.media.ThumbnailUtils
import com.amresalehin.emregallery.people.data.PersonSummary
import com.amresalehin.emregallery.people.data.StoredFace
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import com.amresalehin.emregallery.people.engine.FaceImageDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Shared indexing action model used by Face, OCR, Semantic, Speech, Vault, and Graph cards.
 */
data class IndexingCardAction(
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val isDestructive: Boolean = false,
    val leadingIcon: ImageVector? = null,
    val iconContentDescription: String? = null,
    val testTag: String? = null
)

@Composable
internal fun IndexingCardActionButtonGrid(
    actions: List<IndexingCardAction>,
    modifier: Modifier = Modifier,
    columns: Int = 2,
    title: String? = null
) {
    if (actions.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        actions.chunked(columns.coerceAtLeast(1)).forEach { rowActions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowActions.forEach { action ->
                    val bg = if (action.isDestructive) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                    val fg = if (action.isDestructive) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (action.enabled) bg else bg.copy(alpha = 0.45f),
                        contentColor = if (action.enabled) fg else fg.copy(alpha = 0.45f),
                        modifier = Modifier
                            .weight(1f)
                            .let { m -> action.testTag?.let { m.testTag(it) } ?: m }
                            .clickable(enabled = action.enabled, onClick = action.onClick)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (action.leadingIcon != null) {
                                Icon(
                                    imageVector = action.leadingIcon,
                                    contentDescription = action.iconContentDescription,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = action.label,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (rowActions.size < columns) {
                    repeat(columns - rowActions.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
internal fun PeopleMinimalPill(
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    leadingIcon: ImageVector? = null,
    onClear: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
    Surface(
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (onClear != null) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Clear",
                    modifier = Modifier
                        .size(15.dp)
                        .clickable(onClick = onClear)
                )
            }
        }
    }
}

@Composable
internal fun PeopleSheetSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector = Icons.Outlined.Search,
    trailingContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        shape = RoundedCornerShape(22.dp),
        placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyMedium) },
        leadingIcon = { Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(18.dp)) },
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (value.isNotEmpty()) {
                    IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                    }
                }
                trailingContent?.invoke()
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
        ),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
internal fun PeopleFaceThumbnail(
    mediaUri: String?,
    faceIndex: Int?,
    engineId: String = YoloFaceConstants.ENGINE_ID,
    contentDescription: String? = null,
    bounds: RectF? = null,
    fallbackText: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val validUri = mediaUri?.takeIf { it.isNotBlank() }
    val request = remember(validUri, faceIndex, engineId, bounds, context) {
        if (validUri != null && faceIndex != null) {
            ThumbnailUtils.buildFaceThumbnailRequest(
                context = context,
                mediaUri = validUri,
                faceIndex = faceIndex,
                engineId = engineId,
                bounds = bounds
            )
        } else null
    }
    if (request != null) {
        AsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            val initial = fallbackText?.trim()?.firstOrNull()?.uppercaseChar()?.toString()
            if (initial != null) {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Person,
                    contentDescription = contentDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@Composable
internal fun PeopleAvatarCrop(
    mediaUri: String,
    faceIndex: Int,
    engineId: String = YoloFaceConstants.ENGINE_ID,
    bounds: RectF? = null,
    size: Dp? = 84.dp,
    shape: Shape = CircleShape,
    modifier: Modifier = Modifier
) {
    val sized = if (size != null) modifier.size(size).clip(shape) else modifier.clip(shape)
    PeopleFaceThumbnail(
        mediaUri = mediaUri,
        faceIndex = faceIndex,
        engineId = engineId,
        contentDescription = "Face",
        bounds = bounds,
        modifier = sized
    )
}

internal data class ViewerOverlayFace(
    val face: StoredFace,
    val personId: String?,
    val displayName: String,
    val isNamed: Boolean
)

@Composable
internal fun ViewerFaceBoxesOverlay(
    faces: List<ViewerOverlayFace>,
    imageWidth: Int,
    imageHeight: Int,
    onTapFace: (ViewerOverlayFace) -> Unit,
    modifier: Modifier = Modifier
) {
    if (faces.isEmpty() || imageWidth <= 0 || imageHeight <= 0) return
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
    ) {
        if (containerSize.width > 0 && containerSize.height > 0) {
            val cw = containerSize.width.toFloat()
            val ch = containerSize.height.toFloat()
            val scale = minOf(cw / imageWidth.toFloat(), ch / imageHeight.toFloat())
            val dispW = imageWidth * scale
            val dispH = imageHeight * scale
            val offX = (cw - dispW) / 2f
            val offY = (ch - dispH) / 2f

            faces.forEach { item ->
                val l = offX + item.face.boxLeft * dispW
                val t = offY + item.face.boxTop * dispH
                val w = ((item.face.boxRight - item.face.boxLeft) * dispW).coerceAtLeast(28f)
                val h = ((item.face.boxBottom - item.face.boxTop) * dispH).coerceAtLeast(28f)
                val wDp = with(density) { w.toDp() }
                val hDp = with(density) { h.toDp() }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(l.roundToInt(), t.roundToInt()) }
                        .size(wDp, hDp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.5.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(10.dp))
                        .clickable { onTapFace(item) }
                )

                val label = item.displayName.ifBlank { "Tag" }
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.72f),
                    contentColor = Color.White,
                    modifier = Modifier
                        .offset { IntOffset(l.roundToInt(), (t + h + 4f).roundToInt()) }
                        .clickable { onTapFace(item) }
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun FaceBoundingBoxEditorDialog(
    face: StoredFace,
    title: String = "Face region",
    confirmLabel: String = "Save",
    onDismiss: () -> Unit,
    onSave: (left: Float, top: Float, right: Float, bottom: Float) -> Unit
) {
    val context = LocalContext.current
    var preview by remember(face.mediaUri) { mutableStateOf<Bitmap?>(null) }
    var left by remember(face) { mutableFloatStateOf(face.boxLeft.coerceIn(0f, 0.9f)) }
    var top by remember(face) { mutableFloatStateOf(face.boxTop.coerceIn(0f, 0.9f)) }
    var right by remember(face) { mutableFloatStateOf(face.boxRight.coerceIn(left + 0.08f, 1f)) }
    var bottom by remember(face) { mutableFloatStateOf(face.boxBottom.coerceIn(top + 0.08f, 1f)) }

    LaunchedEffect(face.mediaUri) {
        preview = withContext(Dispatchers.IO) {
            FaceImageDecoder.decodeOrientedImage(context, Uri.parse(face.mediaUri), maxDimension = 900)?.bitmap
        }
    }
    DisposableEffect(preview) {
        val current = preview
        onDispose { current?.recycle() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            val bmp = preview
            if (bmp == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Loading…", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                val aspect = (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.5f, 2f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspect)
                        .clip(RoundedCornerShape(14.dp))
                        .pointerInput(Unit) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                val dx = drag.x / size.width.coerceAtLeast(1)
                                val dy = drag.y / size.height.coerceAtLeast(1)
                                val w = right - left
                                val h = bottom - top
                                left = (left + dx).coerceIn(0f, 1f - w)
                                top = (top + dy).coerceIn(0f, 1f - h)
                                right = left + w
                                bottom = top + h
                            }
                        }
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(
                            color = Color.White,
                            topLeft = Offset(left * size.width, top * size.height),
                            size = Size((right - left) * size.width, (bottom - top) * size.height),
                            style = Stroke(width = 3f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(left, top, right, bottom) }) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssignFacesSheet(
    faceCount: Int,
    allPeople: List<PersonSummary>,
    excludePersonId: String? = null,
    onOpenPhoto: (() -> Unit)? = null,
    onEditBoundingBox: (() -> Unit)? = null,
    onDismissDetection: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onAssignToExisting: (PersonSummary) -> Unit,
    onCreateNewPerson: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val candidates = remember(allPeople, excludePersonId, query) {
        val base = allPeople.filter { it.id != excludePersonId }
        val q = query.trim()
        if (q.isEmpty()) base else base.filter { it.displayName.contains(q, ignoreCase = true) }
    }

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (faceCount == 1) "Assign person" else "Assign $faceCount faces",
                style = MaterialTheme.typography.titleMedium
            )

            PeopleSheetSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search or type a new name"
            )

            if (query.isNotBlank()) {
                PeopleMinimalPill(
                    label = "Create \"${query.trim()}\"",
                    leadingIcon = Icons.Outlined.Add,
                    selected = true,
                    onClick = { onCreateNewPerson(query.trim()) }
                )
            }

            if (onEditBoundingBox != null || onDismissDetection != null || onOpenPhoto != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    onEditBoundingBox?.let {
                        PeopleMinimalPill(label = "Adjust box", leadingIcon = Icons.Outlined.Edit, onClick = it)
                    }
                    onDismissDetection?.let {
                        PeopleMinimalPill(label = "Remove", leadingIcon = Icons.Outlined.DeleteOutline, onClick = it)
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(candidates, key = { it.id }) { person ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onAssignToExisting(person) }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PeopleFaceThumbnail(
                                mediaUri = person.portraitUri,
                                faceIndex = person.portraitFaceIndex,
                                engineId = person.engineId,
                                bounds = person.portraitBounds,
                                fallbackText = person.displayName,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = person.displayName.ifBlank { "Unnamed" },
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${person.faceCount}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun formatHistoryRelativeTime(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val diff = (nowMs - timestampMs).coerceAtLeast(0L)
    val sec = diff / 1000L
    val min = sec / 60L
    val hr = min / 60L
    val day = hr / 24L
    return when {
        sec < 60L -> "Just now"
        min < 60L -> "${min}m ago"
        hr < 24L -> "${hr}h ago"
        day < 30L -> "${day}d ago"
        else -> "${day / 30L}mo ago"
    }
}

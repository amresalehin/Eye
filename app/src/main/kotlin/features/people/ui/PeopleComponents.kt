package com.amresalehin.emre.people.ui

import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.people.data.PersonSummary
import com.amresalehin.emre.people.data.StoredFace
import com.amresalehin.emre.people.engine.YoloFaceConstants
import com.amresalehin.emre.people.engine.FaceImageDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Shared indexing action model used by Face, OCR, Semantic, Speech, Vault, and Graph cards.
 */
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
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp).basicMarquee(iterations = Int.MAX_VALUE),
                        maxLines = 1,
                        softWrap = false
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
    // 0 = move, 1 = TL, 2 = TR, 3 = BL, 4 = BR
    var activeHandle by remember { mutableStateOf(0) }

    LaunchedEffect(face.mediaUri) {
        preview = withContext(Dispatchers.IO) {
            FaceImageDecoder.decodeOrientedImage(context, Uri.parse(face.mediaUri), maxDimension = 1400)?.bitmap
        }
    }
    DisposableEffect(preview) {
        val current = preview
        onDispose { current?.recycle() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            // Full-bleed interactive crop area
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 88.dp, bottom = 92.dp, start = 16.dp, end = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = preview
                if (bmp == null) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(32.dp))
                } else {
                    val aspect = (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.4f, 2.5f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(aspect)
                            .clip(RoundedCornerShape(12.dp))
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        val w = size.width.coerceAtLeast(1).toFloat()
                                        val h = size.height.coerceAtLeast(1).toFloat()
                                        val nx = startOffset.x / w
                                        val ny = startOffset.y / h
                                        val hitRadius = 0.09f
                                        val dTL = kotlin.math.hypot(nx - left, ny - top)
                                        val dTR = kotlin.math.hypot(nx - right, ny - top)
                                        val dBL = kotlin.math.hypot(nx - left, ny - bottom)
                                        val dBR = kotlin.math.hypot(nx - right, ny - bottom)
                                        val minD = minOf(dTL, dTR, dBL, dBR)
                                        activeHandle = if (minD <= hitRadius) {
                                            when (minD) {
                                                dTL -> 1
                                                dTR -> 2
                                                dBL -> 3
                                                else -> 4
                                            }
                                        } else {
                                            0
                                        }
                                    },
                                    onDragEnd = { activeHandle = 0 },
                                    onDragCancel = { activeHandle = 0 },
                                    onDrag = { change, drag ->
                                        change.consume()
                                        val dx = drag.x / size.width.coerceAtLeast(1)
                                        val dy = drag.y / size.height.coerceAtLeast(1)
                                        val minSize = 0.08f
                                        when (activeHandle) {
                                            1 -> {
                                                left = (left + dx).coerceIn(0f, right - minSize)
                                                top = (top + dy).coerceIn(0f, bottom - minSize)
                                            }
                                            2 -> {
                                                right = (right + dx).coerceIn(left + minSize, 1f)
                                                top = (top + dy).coerceIn(0f, bottom - minSize)
                                            }
                                            3 -> {
                                                left = (left + dx).coerceIn(0f, right - minSize)
                                                bottom = (bottom + dy).coerceIn(top + minSize, 1f)
                                            }
                                            4 -> {
                                                right = (right + dx).coerceIn(left + minSize, 1f)
                                                bottom = (bottom + dy).coerceIn(top + minSize, 1f)
                                            }
                                            else -> {
                                                val w = right - left
                                                val h = bottom - top
                                                left = (left + dx).coerceIn(0f, 1f - w)
                                                top = (top + dy).coerceIn(0f, 1f - h)
                                                right = left + w
                                                bottom = top + h
                                            }
                                        }
                                    }
                                )
                            }
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val l = left * size.width
                            val t = top * size.height
                            val r = right * size.width
                            val b = bottom * size.height
                            val scrim = Color.Black.copy(alpha = 0.55f)
                            // Darken outside the crop box
                            drawRect(scrim, topLeft = Offset.Zero, size = Size(size.width, t))
                            drawRect(scrim, topLeft = Offset(0f, b), size = Size(size.width, size.height - b))
                            drawRect(scrim, topLeft = Offset(0f, t), size = Size(l, b - t))
                            drawRect(scrim, topLeft = Offset(r, t), size = Size(size.width - r, b - t))
                            // Crisp bounding box outline
                            drawRect(
                                color = Color.White,
                                topLeft = Offset(l, t),
                                size = Size(r - l, b - t),
                                style = Stroke(width = 3f)
                            )
                            // Corner resize handles
                            val handleR = 11f
                            listOf(
                                Offset(l, t),
                                Offset(r, t),
                                Offset(l, b),
                                Offset(r, b)
                            ).forEach { corner ->
                                drawCircle(color = Color.White, radius = handleR, center = corner)
                                drawCircle(
                                    color = Color.Black.copy(alpha = 0.35f),
                                    radius = handleR,
                                    center = corner,
                                    style = Stroke(width = 2f)
                                )
                            }
                        }
                    }
                }
            }

            // Floating top bar
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close",
                        tint = Color.White
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                TextButton(onClick = { onSave(left, top, right, bottom) }) {
                    Text(
                        text = confirmLabel,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Bottom instruction pill
            Surface(
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.14f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = "Drag box to move · Drag corners to resize",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssignFacesSheet(
    faceCount: Int,
    allPeople: List<PersonSummary>,
    excludePersonId: String? = null,
    title: String? = null,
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
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title ?: if (faceCount == 1) "Assign person" else "Assign $faceCount faces",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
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
                    .heightIn(min = 180.dp, max = 420.dp),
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
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Text(
                                    text = "${person.faceCount} faces",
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

/**
 * Clean monochrome merge icon: two converging curved paths joining into a single upward arrow.
 */
internal val PeopleMergeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "PeopleMerge",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Upward arrowhead
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(8.5f, 7.5f)
            lineTo(12f, 4f)
            lineTo(15.5f, 7.5f)
        }
        // Center stem
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(12f, 4.5f)
            lineTo(12f, 13.5f)
        }
        // Left converging branch
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(6.5f, 19.5f)
            curveTo(6.5f, 15.8f, 9.2f, 14.2f, 12f, 12.2f)
        }
        // Right converging branch
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(17.5f, 19.5f)
            curveTo(17.5f, 15.8f, 14.8f, 14.2f, 12f, 12.2f)
        }
    }.build()
}

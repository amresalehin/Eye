package com.amresalehin.emregallery.ui

import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.amresalehin.emregallery.face.CorrectionHistoryEntry
import com.amresalehin.emregallery.face.DuplicatePersonSuggestion
import com.amresalehin.emregallery.face.FaceClusterSummary
import com.amresalehin.emregallery.face.FaceImageDecoder
import com.amresalehin.emregallery.face.FaceThumbnailHelper
import com.amresalehin.emregallery.face.NamedPersonPrototype
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.face.ReviewSuggestion
import com.amresalehin.emregallery.face.StoredFace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

internal typealias FaceKey = Pair<String, Int>

internal fun StoredFace.toFaceKey(): FaceKey = mediaUri to faceIndex

internal fun StoredFace.toBoundsRect(): RectF? =
    if (boxRight > boxLeft && boxBottom > boxTop) RectF(boxLeft, boxTop, boxRight, boxBottom) else null

internal fun ReviewSuggestion.toBoundsRect(): RectF? =
    if (boxRight > boxLeft && boxBottom > boxTop) RectF(boxLeft, boxTop, boxRight, boxBottom) else null

@Composable
internal fun FaceCropThumbnail(
    mediaUri: String,
    faceIndex: Int,
    engineId: String,
    bounds: RectF? = null,
    size: Dp? = 84.dp,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(12.dp),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val parsedUri = remember(mediaUri) { runCatching { Uri.parse(mediaUri) }.getOrNull() }
    var bitmap by remember(mediaUri, faceIndex, engineId, bounds) {
        mutableStateOf(
            parsedUri?.let { uri ->
                FaceThumbnailHelper.peekMemoryCache(
                    uri = uri,
                    faceIndex = faceIndex,
                    engineId = engineId,
                    providedBounds = bounds,
                    cropExpansion = FaceThumbnailHelper.DEFAULT_AVATAR_CROP_EXPANSION,
                    squareCrop = true
                )
            }
        )
    }

    LaunchedEffect(mediaUri, faceIndex, engineId, bounds) {
        if (bitmap != null) return@LaunchedEffect
        val uri = parsedUri ?: return@LaunchedEffect
        bitmap = FaceThumbnailHelper.getFaceCropSuspending(
            context = context,
            uri = uri,
            faceIndex = faceIndex,
            engineId = engineId,
            providedBounds = bounds,
            cropExpansion = FaceThumbnailHelper.DEFAULT_AVATAR_CROP_EXPANSION,
            squareCrop = true
        )
    }

    val sizedModifier = if (size != null) modifier.size(size) else modifier.aspectRatio(1f)
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }

    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap,
            contentDescription = "Face",
            contentScale = ContentScale.Crop,
            modifier = sizedModifier.clip(shape)
        )
    } else {
        Surface(
            modifier = sizedModifier,
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Face,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

private data class DecodedPreviewImage(
    val bitmap: Bitmap,
    val originalWidth: Float,
    val originalHeight: Float
)

/**
 * Interactive dialog for manually correcting a detected face's bounding box.
 */
@Composable
internal fun FaceBoundingBoxEditorDialog(
    face: StoredFace,
    title: String = "Edit box",
    confirmLabel: String = "Save",
    onDismiss: () -> Unit,
    onSave: (left: Float, top: Float, right: Float, bottom: Float) -> Unit
) {
    val context = LocalContext.current
    var decoded by remember(face.mediaUri) { mutableStateOf<DecodedPreviewImage?>(null) }
    var loadFailed by remember(face.mediaUri) { mutableStateOf(false) }

    var normLeft by remember(face) { mutableFloatStateOf(0.25f) }
    var normTop by remember(face) { mutableFloatStateOf(0.25f) }
    var normRight by remember(face) { mutableFloatStateOf(0.75f) }
    var normBottom by remember(face) { mutableFloatStateOf(0.75f) }
    var initialNorm by remember(face) { mutableStateOf(RectF(0.25f, 0.25f, 0.75f, 0.75f)) }

    LaunchedEffect(face.mediaUri, face.faceIndex, face.boxLeft, face.boxTop, face.boxRight, face.boxBottom) {
        loadFailed = false
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(face.mediaUri)
                val oriented = FaceImageDecoder.decodeOrientedImage(
                    context = context,
                    uri = uri,
                    maxDimension = 1080
                ) ?: return@runCatching null
                DecodedPreviewImage(
                    bitmap = oriented.bitmap,
                    originalWidth = oriented.originalWidth.coerceAtLeast(1).toFloat(),
                    originalHeight = oriented.originalHeight.coerceAtLeast(1).toFloat()
                )
            }.getOrNull()
        }

        if (result == null) {
            loadFailed = true
        } else {
            decoded = result
            val hasStoredBox = face.boxRight > face.boxLeft && face.boxBottom > face.boxTop
            val l = if (hasStoredBox) (face.boxLeft / result.originalWidth).coerceIn(0f, 0.92f) else 0.25f
            val t = if (hasStoredBox) (face.boxTop / result.originalHeight).coerceIn(0f, 0.92f) else 0.25f
            val r = if (hasStoredBox) (face.boxRight / result.originalWidth).coerceIn((l + 0.05f).coerceAtMost(1f), 1f) else 0.75f
            val b = if (hasStoredBox) (face.boxBottom / result.originalHeight).coerceIn((t + 0.05f).coerceAtMost(1f), 1f) else 0.75f
            normLeft = l
            normTop = t
            normRight = r
            normBottom = b
            initialNorm = RectF(l, t, r, b)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                val currentImage = decoded
                if (loadFailed) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Photo unavailable",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (currentImage == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                } else {
                    val aspect = (currentImage.originalWidth / currentImage.originalHeight).coerceIn(0.55f, 1.85f)
                    var boxCanvasSize by remember { mutableStateOf(IntSize.Zero) }
                    val imageBitmap = remember(currentImage.bitmap) { currentImage.bitmap.asImageBitmap() }
                    val strokeColor = MaterialTheme.colorScheme.inverseSurface

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                            .align(Alignment.CenterHorizontally)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black)
                            .onSizeChanged { boxCanvasSize = it }
                            .pointerInput(currentImage) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val w = boxCanvasSize.width.toFloat().coerceAtLeast(1f)
                                    val h = boxCanvasSize.height.toFloat().coerceAtLeast(1f)
                                    val dx = dragAmount.x / w
                                    val dy = dragAmount.y / h
                                    val boxW = (normRight - normLeft).coerceAtLeast(0.05f)
                                    val boxH = (normBottom - normTop).coerceAtLeast(0.05f)
                                    val newL = (normLeft + dx).coerceIn(0f, 1f - boxW)
                                    val newT = (normTop + dy).coerceIn(0f, 1f - boxH)
                                    normLeft = newL
                                    normRight = newL + boxW
                                    normTop = newT
                                    normBottom = newT + boxH
                                }
                            }
                    ) {
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = "Photo",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val leftPx = normLeft * size.width
                            val topPx = normTop * size.height
                            val rightPx = normRight * size.width
                            val bottomPx = normBottom * size.height
                            val rectW = (rightPx - leftPx).coerceAtLeast(4f)
                            val rectH = (bottomPx - topPx).coerceAtLeast(4f)

                            val scrim = Color.Black.copy(alpha = 0.45f)
                            drawRect(scrim, topLeft = Offset.Zero, size = Size(size.width, topPx))
                            drawRect(scrim, topLeft = Offset(0f, bottomPx), size = Size(size.width, size.height - bottomPx))
                            drawRect(scrim, topLeft = Offset(0f, topPx), size = Size(leftPx, rectH))
                            drawRect(scrim, topLeft = Offset(rightPx, topPx), size = Size(size.width - rightPx, rectH))

                            drawRect(
                                color = strokeColor,
                                topLeft = Offset(leftPx, topPx),
                                size = Size(rectW, rectH),
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BoundingBoxEdgeSlider(
                            label = "L",
                            value = normLeft,
                            range = 0f..(normRight - 0.05f).coerceAtLeast(0.01f),
                            onValueChange = { normLeft = it }
                        )
                        BoundingBoxEdgeSlider(
                            label = "R",
                            value = normRight,
                            range = (normLeft + 0.05f).coerceAtMost(0.99f)..1f,
                            onValueChange = { normRight = it }
                        )
                        BoundingBoxEdgeSlider(
                            label = "T",
                            value = normTop,
                            range = 0f..(normBottom - 0.05f).coerceAtLeast(0.01f),
                            onValueChange = { normTop = it }
                        )
                        BoundingBoxEdgeSlider(
                            label = "B",
                            value = normBottom,
                            range = (normTop + 0.05f).coerceAtMost(0.99f)..1f,
                            onValueChange = { normBottom = it }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        enabled = decoded != null,
                        onClick = {
                            normLeft = initialNorm.left
                            normTop = initialNorm.top
                            normRight = initialNorm.right
                            normBottom = initialNorm.bottom
                        }
                    ) {
                        Text("Reset")
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Button(
                        enabled = decoded != null,
                        shape = CircleShape,
                        onClick = {
                            val img = decoded ?: return@Button
                            onSave(
                                normLeft * img.originalWidth,
                                normTop * img.originalHeight,
                                normRight * img.originalWidth,
                                normBottom * img.originalHeight
                            )
                        }
                    ) {
                        Text(confirmLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun BoundingBoxEdgeSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(20.dp)
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "${(value * 100f).roundToInt()}%",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(34.dp),
            textAlign = TextAlign.End
        )
    }
}

internal data class ViewerOverlayFace(
    val face: StoredFace,
    val personId: String?,
    val displayName: String,
    val isNamed: Boolean
)

/**
 * Interactive face bounding-box overlay for the photo viewer.
 * Draws subtle monochrome frames and tappable name pills aligned to the photo's fitted bounds.
 */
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

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
    ) {
        if (containerSize.width > 0 && containerSize.height > 0) {
            val cw = containerSize.width.toFloat()
            val ch = containerSize.height.toFloat()
            val iw = imageWidth.toFloat()
            val ih = imageHeight.toFloat()
            val scale = minOf(cw / iw, ch / ih)
            val displayW = iw * scale
            val displayH = ih * scale
            val offsetX = (cw - displayW) / 2f
            val offsetY = (ch - displayH) / 2f

            Canvas(modifier = Modifier.fillMaxSize()) {
                for (entry in faces) {
                    val f = entry.face
                    if (f.boxRight <= f.boxLeft || f.boxBottom <= f.boxTop) continue
                    val left = offsetX + f.boxLeft * scale
                    val top = offsetY + f.boxTop * scale
                    val width = (f.boxRight - f.boxLeft) * scale
                    val height = (f.boxBottom - f.boxTop) * scale
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.85f),
                        topLeft = Offset(left, top),
                        size = Size(width, height),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                        style = Stroke(width = 1.75.dp.toPx())
                    )
                }
            }

            faces.forEach { entry ->
                val f = entry.face
                if (f.boxRight > f.boxLeft && f.boxBottom > f.boxTop) {
                    val leftPx = (offsetX + f.boxLeft * scale).roundToInt().coerceIn(0, (containerSize.width - 40).coerceAtLeast(0))
                    val bottomPx = (offsetY + f.boxBottom * scale).roundToInt().coerceIn(0, (containerSize.height - 32).coerceAtLeast(0))
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .offset { IntOffset(leftPx, (bottomPx + 6).coerceAtMost((containerSize.height - 32).coerceAtLeast(0))) }
                            .clip(CircleShape)
                            .clickable { onTapFace(entry) }
                    ) {
                        Text(
                            text = if (entry.isNamed) entry.displayName else "Tag",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

package com.amresalehin.emregallery.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Done
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.imagetoolbox.MarkupStroke
import com.amresalehin.emregallery.imagetoolbox.MarkupToolType
import com.amresalehin.emregallery.imagetoolbox.NormalizedCropRect
import com.amresalehin.emregallery.imagetoolbox.TransformState
import com.amresalehin.emregallery.imagetoolbox.NormalizedPoint
import com.amresalehin.emregallery.imagetoolbox.PaletteColorSwatch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.max
import kotlin.math.min

@Composable
internal fun ToolboxPillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    val bg = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
    Surface(
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        border = null,
        modifier = modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}


/**
 * Renders a row of choice pills that expands each pill evenly to fill full width
 * with clean spacing whenever the options fit on screen, and falls back to a
 * horizontally scrollable LazyRow when there are more options than fit comfortably.
 */
@Composable
internal fun <T> ToolboxAdaptivePillRow(
    items: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean,
    onClick: (T) -> Unit,
    modifier: Modifier = Modifier,
    minItemWidth: Dp = 84.dp,
    spacing: Dp = 10.dp,
    icon: ((T) -> ImageVector?)? = null
) {
    if (items.isEmpty()) return
    @Suppress("UNUSED_VARIABLE")
    val unusedMinItemWidth = minItemWidth
    CenteredScrollablePillRow(
        modifier = modifier,
        spacing = spacing,
        outlinedRow = true
    ) {
        items.forEach { item ->
            ToolboxPillChip(
                label = label(item),
                selected = selected(item),
                icon = icon?.invoke(item),
                onClick = { onClick(item) }
            )
        }
    }
}

@Composable
internal fun ToolboxToolCard(
    title: String,
    badge: String?,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!badge.isNullOrBlank()) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun ToolboxSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.onSurface,
                activeTrackColor = MaterialTheme.colorScheme.onSurface,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

private enum class CropDragHandle {
    NONE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, MOVE
}

/**
 * Interactive crop overlay rendered directly over a bitmap preview.
 */
@Composable
internal fun InteractiveCropPreview(
    bitmap: Bitmap,
    cropRect: NormalizedCropRect,
    transform: TransformState = TransformState(),
    onCropChange: (NormalizedCropRect) -> Unit,
    modifier: Modifier = Modifier
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val aspect = remember(bitmap) {
        (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.25f, 4f)
    }
    var activeHandle by remember { mutableStateOf(CropDragHandle.NONE) }
    var currentCrop by remember(cropRect) { mutableStateOf(cropRect) }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        // Fit the rotated image's bounding box to the available canvas. The
        // actual image and crop overlay are transformed together in a GPU layer,
        // so rotate/flip buttons update on the very next Compose frame.
        val rotation = transform.rotationDegrees.toFloat() + transform.straightenDegrees
        val radians = Math.toRadians(rotation.toDouble())
        val cosAngle = abs(cos(radians)).toFloat()
        val sinAngle = abs(sin(radians)).toFloat()
        val safeAspect = aspect.coerceAtLeast(0.01f)
        val fittedHeight = minOf(
            maxHeight.value / (sinAngle * safeAspect + cosAngle).coerceAtLeast(0.001f),
            maxWidth.value / (cosAngle * safeAspect + sinAngle).coerceAtLeast(0.001f)
        ).coerceAtLeast(1f).dp
        val fittedWidth = fittedHeight * safeAspect

        Box(
            modifier = Modifier
                .width(fittedWidth)
                .height(fittedHeight)
                .graphicsLayer {
                    rotationZ = rotation
                    scaleX = if (transform.flipHorizontal) -1f else 1f
                    scaleY = if (transform.flipVertical) -1f else 1f
                    clip = false
                }
        ) {
        Image(
            bitmap = imageBitmap,
            contentDescription = "Crop preview",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { start ->
                            val nx = (start.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val ny = (start.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val r = currentCrop
                            val tol = 0.10f
                            activeHandle = when {
                                abs(nx - r.left) < tol && abs(ny - r.top) < tol -> CropDragHandle.TOP_LEFT
                                abs(nx - r.right) < tol && abs(ny - r.top) < tol -> CropDragHandle.TOP_RIGHT
                                abs(nx - r.left) < tol && abs(ny - r.bottom) < tol -> CropDragHandle.BOTTOM_LEFT
                                abs(nx - r.right) < tol && abs(ny - r.bottom) < tol -> CropDragHandle.BOTTOM_RIGHT
                                nx in r.left..r.right && ny in r.top..r.bottom -> CropDragHandle.MOVE
                                else -> CropDragHandle.NONE
                            }
                        },
                        onDragEnd = { activeHandle = CropDragHandle.NONE },
                        onDragCancel = { activeHandle = CropDragHandle.NONE },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val dx = dragAmount.x / size.width.coerceAtLeast(1)
                            val dy = dragAmount.y / size.height.coerceAtLeast(1)
                            val r = currentCrop
                            val updated = when (activeHandle) {
                                CropDragHandle.TOP_LEFT -> r.copy(
                                    left = (r.left + dx).coerceIn(0f, r.right - NormalizedCropRect.MIN_SIZE),
                                    top = (r.top + dy).coerceIn(0f, r.bottom - NormalizedCropRect.MIN_SIZE)
                                )
                                CropDragHandle.TOP_RIGHT -> r.copy(
                                    right = (r.right + dx).coerceIn(r.left + NormalizedCropRect.MIN_SIZE, 1f),
                                    top = (r.top + dy).coerceIn(0f, r.bottom - NormalizedCropRect.MIN_SIZE)
                                )
                                CropDragHandle.BOTTOM_LEFT -> r.copy(
                                    left = (r.left + dx).coerceIn(0f, r.right - NormalizedCropRect.MIN_SIZE),
                                    bottom = (r.bottom + dy).coerceIn(r.top + NormalizedCropRect.MIN_SIZE, 1f)
                                )
                                CropDragHandle.BOTTOM_RIGHT -> r.copy(
                                    right = (r.right + dx).coerceIn(r.left + NormalizedCropRect.MIN_SIZE, 1f),
                                    bottom = (r.bottom + dy).coerceIn(r.top + NormalizedCropRect.MIN_SIZE, 1f)
                                )
                                CropDragHandle.MOVE -> {
                                    val w = r.right - r.left
                                    val h = r.bottom - r.top
                                    val nl = (r.left + dx).coerceIn(0f, 1f - w)
                                    val nt = (r.top + dy).coerceIn(0f, 1f - h)
                                    NormalizedCropRect(nl, nt, nl + w, nt + h)
                                }
                                CropDragHandle.NONE -> r
                            }.clamped()
                            currentCrop = updated
                            onCropChange(updated)
                        }
                    )
                }
        ) {
            val l = currentCrop.left * size.width
            val t = currentCrop.top * size.height
            val r = currentCrop.right * size.width
            val b = currentCrop.bottom * size.height
            val scrim = Color.Black.copy(alpha = 0.56f)

            // Darken outside crop rect
            drawRect(scrim, Offset(0f, 0f), Size(size.width, t))
            drawRect(scrim, Offset(0f, b), Size(size.width, size.height - b))
            drawRect(scrim, Offset(0f, t), Size(l, b - t))
            drawRect(scrim, Offset(r, t), Size(size.width - r, b - t))

            // Crop frame
            drawRect(
                color = Color.White,
                topLeft = Offset(l, t),
                size = Size(r - l, b - t),
                style = Stroke(width = 2.dp.toPx())
            )
            // Rule-of-thirds grid
            val thirdW = (r - l) / 3f
            val thirdH = (b - t) / 3f
            val gridColor = Color.White.copy(alpha = 0.4f)
            for (i in 1..2) {
                drawLine(gridColor, Offset(l + thirdW * i, t), Offset(l + thirdW * i, b), strokeWidth = 1.dp.toPx())
                drawLine(gridColor, Offset(l, t + thirdH * i), Offset(r, t + thirdH * i), strokeWidth = 1.dp.toPx())
            }
            // Corner handles
            val handleRadius = 7.dp.toPx()
            listOf(Offset(l, t), Offset(r, t), Offset(l, b), Offset(r, b)).forEach { pt ->
                drawCircle(Color.White, radius = handleRadius, center = pt)
                drawCircle(Color.Black, radius = handleRadius * 0.45f, center = pt)
            }
        }
        }
    }
}

/**
 * Interactive finger-drawing & markup canvas over the live preview bitmap.
 */
@Composable
internal fun InteractiveMarkupCanvas(
    bitmap: Bitmap,
    tool: MarkupToolType,
    colorArgb: Int,
    widthFraction: Float,
    existingStrokes: List<MarkupStroke>,
    onAddStroke: (MarkupStroke) -> Unit,
    rotationDegrees: Float = 0f,
    flipHorizontal: Boolean = false,
    flipVertical: Boolean = false,
    modifier: Modifier = Modifier
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val aspect = remember(bitmap) {
        (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.25f, 4f)
    }
    val activePoints = remember { mutableStateListOf<NormalizedPoint>() }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val radians = Math.toRadians(rotationDegrees.toDouble())
        val cosAngle = abs(cos(radians)).toFloat()
        val sinAngle = abs(sin(radians)).toFloat()
        val safeAspect = aspect.coerceAtLeast(0.01f)
        val fittedHeight = minOf(
            maxHeight.value / (sinAngle * safeAspect + cosAngle).coerceAtLeast(0.001f),
            maxWidth.value / (cosAngle * safeAspect + sinAngle).coerceAtLeast(0.001f)
        ).coerceAtLeast(1f).dp
        val fittedWidth = fittedHeight * safeAspect
        Box(
            modifier = Modifier
                .width(fittedWidth)
                .height(fittedHeight)
                .graphicsLayer {
                    rotationZ = rotationDegrees
                    scaleX = if (flipHorizontal) -1f else 1f
                    scaleY = if (flipVertical) -1f else 1f
                    clip = false
                }
        ) {
        Image(
            bitmap = imageBitmap,
            contentDescription = "Markup canvas",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(tool, colorArgb, widthFraction) {
                    detectDragGestures(
                        onDragStart = { start ->
                            activePoints.clear()
                            activePoints += NormalizedPoint(
                                (start.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                (start.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            )
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val p = change.position
                            activePoints += NormalizedPoint(
                                (p.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                (p.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            )
                        },
                        onDragEnd = {
                            if (activePoints.isNotEmpty()) {
                                onAddStroke(
                                    MarkupStroke(
                                        tool = tool,
                                        points = activePoints.toList(),
                                        colorArgb = colorArgb,
                                        widthFraction = widthFraction,
                                        alpha = if (tool == MarkupToolType.HIGHLIGHTER) 0.42f else 1f
                                    )
                                )
                                activePoints.clear()
                            }
                        },
                        onDragCancel = { activePoints.clear() }
                    )
                }
        ) {
            val allToPreview = if (activePoints.isNotEmpty()) {
                existingStrokes + MarkupStroke(tool, activePoints.toList(), colorArgb, widthFraction)
            } else {
                existingStrokes
            }
            val minDim = min(size.width, size.height).coerceAtLeast(1f)
            allToPreview.forEach { stroke ->
                if (stroke.points.isEmpty()) return@forEach
                val pxWidth = (stroke.widthFraction * minDim).coerceAtLeast(3f)
                val drawColor = when (stroke.tool) {
                    MarkupToolType.PIXELATE_BRUSH -> Color.White.copy(alpha = 0.65f)
                    MarkupToolType.HIGHLIGHTER -> Color(stroke.colorArgb).copy(alpha = 0.42f)
                    else -> Color(stroke.colorArgb)
                }
                val strokeStyle = Stroke(
                    width = if (stroke.tool == MarkupToolType.HIGHLIGHTER) pxWidth * 2.2f else pxWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                when (stroke.tool) {
                    MarkupToolType.PEN, MarkupToolType.HIGHLIGHTER, MarkupToolType.PIXELATE_BRUSH -> {
                        val path = Path()
                        val first = stroke.points.first()
                        path.moveTo(first.x * size.width, first.y * size.height)
                        for (i in 1 until stroke.points.size) {
                            val pt = stroke.points[i]
                            path.lineTo(pt.x * size.width, pt.y * size.height)
                        }
                        drawPath(path = path, color = drawColor, style = strokeStyle)
                    }
                    MarkupToolType.LINE, MarkupToolType.ARROW -> {
                        val s = stroke.points.first()
                        val e = stroke.points.last()
                        drawLine(
                            color = drawColor,
                            start = Offset(s.x * size.width, s.y * size.height),
                            end = Offset(e.x * size.width, e.y * size.height),
                            strokeWidth = pxWidth,
                            cap = StrokeCap.Round
                        )
                    }
                    MarkupToolType.RECTANGLE -> {
                        val s = stroke.points.first()
                        val e = stroke.points.last()
                        val left = min(s.x, e.x) * size.width
                        val top = min(s.y, e.y) * size.height
                        drawRect(
                            color = drawColor,
                            topLeft = Offset(left, top),
                            size = Size(abs(e.x - s.x) * size.width, abs(e.y - s.y) * size.height),
                            style = strokeStyle
                        )
                    }
                    MarkupToolType.OVAL -> {
                        val s = stroke.points.first()
                        val e = stroke.points.last()
                        val left = min(s.x, e.x) * size.width
                        val top = min(s.y, e.y) * size.height
                        drawOval(
                            color = drawColor,
                            topLeft = Offset(left, top),
                            size = Size(abs(e.x - s.x) * size.width, abs(e.y - s.y) * size.height),
                            style = strokeStyle
                        )
                    }
                }
            }
        }
        }
    }
}

/**
 * Interactive vertical split-curtain comparator between two bitmaps.
 */
@Composable
internal fun SplitComparePreview(
    leftBitmap: Bitmap,
    rightBitmap: Bitmap,
    modifier: Modifier = Modifier
) {
    val leftImg = remember(leftBitmap) { leftBitmap.asImageBitmap() }
    val rightImg = remember(rightBitmap) { rightBitmap.asImageBitmap() }
    var splitFraction by remember { mutableFloatStateOf(0.5f) }
    val aspect = remember(leftBitmap) {
        (leftBitmap.width.toFloat() / leftBitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.4f, 2.5f)
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val containerAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else aspect
        val fitModifier = if (aspect >= containerAspect) {
            Modifier.fillMaxWidth().aspectRatio(aspect, matchHeightConstraintsFirst = false)
        } else {
            Modifier.fillMaxHeight().aspectRatio(aspect, matchHeightConstraintsFirst = true)
        }
        BoxWithConstraints(
            modifier = fitModifier
                
                .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    splitFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0.05f, 0.95f)
                }
            }
    ) {
        Image(
            bitmap = rightImg,
            contentDescription = "Right image",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(splitFraction)
                .fillMaxHeight()
                .clip(RoundedCornerShape(0.dp))
        ) {
            Image(
                bitmap = leftImg,
                contentDescription = "Left image",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(this@BoxWithConstraints.maxWidth)
                    .fillMaxHeight()
            )
        }
        // Divider line + handle
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .padding(start = maxWidth * splitFraction)
                .width(2.dp)
                .background(Color.White)
        )
        }
    }
}

/**
 * Tap-to-sample eyedropper image view for Color & Palette tool.
 */
@Composable
internal fun EyedropperPreview(
    bitmap: Bitmap,
    samplePoint: NormalizedPoint?,
    onSample: (NormalizedPoint) -> Unit,
    modifier: Modifier = Modifier
) {
    val img = remember(bitmap) { bitmap.asImageBitmap() }
    val aspect = remember(bitmap) {
        (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.4f, 2.5f)
    }
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val containerAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else aspect
        val fitModifier = if (aspect >= containerAspect) {
            Modifier.fillMaxWidth().aspectRatio(aspect, matchHeightConstraintsFirst = false)
        } else {
            Modifier.fillMaxHeight().aspectRatio(aspect, matchHeightConstraintsFirst = true)
        }
        Box(
            modifier = fitModifier
                
                .pointerInput(Unit) {
                detectTapGestures { pos ->
                    onSample(
                        NormalizedPoint(
                            (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                            (pos.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        )
                    )
                }
            }
    ) {
        Image(
            bitmap = img,
            contentDescription = "Color picker preview",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )
        if (samplePoint != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(samplePoint.x * size.width, samplePoint.y * size.height)
                drawCircle(Color.White, radius = 14.dp.toPx(), center = center, style = Stroke(2.5.dp.toPx()))
                drawCircle(Color.Black, radius = 11.dp.toPx(), center = center, style = Stroke(1.5.dp.toPx()))
            }
        }
        }
    }
}

@Composable
internal fun PaletteSwatchRow(
    swatch: PaletteColorSwatch,
    onCopyHex: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onCopyHex(swatch.hex) }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color(swatch.argb))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = swatch.hex,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${swatch.rgbLabel} · ${swatch.hslLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Default.ContentCopy,
                contentDescription = "Copy HEX",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * In-app monochrome gallery image picker modal sheet so users can select 1 or multiple images
 * directly from Emre Gallery without leaving Image Toolbox.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolboxMediaPickerSheet(
    allImages: List<MediaItem>,
    initialSelectedUris: Set<String>,
    allowMultiple: Boolean,
    onConfirm: (List<MediaItem>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedUris by remember(initialSelectedUris) { mutableStateOf(initialSelectedUris) }
    var searchQuery by remember { mutableStateOf("") }
    val filteredImages = remember(allImages, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            allImages
        } else {
            allImages.filter { item ->
                item.name.contains(q, ignoreCase = true) ||
                    item.relativePath.contains(q, ignoreCase = true)
            }
        }
    }
    val gridState = rememberLazyGridState()
    val showBackToTop by remember(gridState) {
        derivedStateOf {
            gridState.firstVisibleItemIndex > 8 || gridState.firstVisibleItemScrollOffset > 1200
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (allowMultiple) "Select Images (${selectedUris.size})" else "Select Image",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolboxPillChip(
                        label = "Cancel",
                        selected = false,
                        icon = Icons.Default.Close,
                        onClick = onDismiss
                    )
                    ToolboxPillChip(
                        label = "Use",
                        selected = selectedUris.isNotEmpty(),
                        icon = Icons.Default.Done,
                        onClick = {
                            val chosen = allImages.filter { it.uri in selectedUris }
                            if (chosen.isNotEmpty()) onConfirm(chosen) else onDismiss()
                        },
                        modifier = Modifier.testTag("toolbox_picker_confirm_button")
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            PeopleSheetSearchField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "Search images or folders..."
            )
            Spacer(Modifier.height(10.dp))
            if (filteredImages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (searchQuery.isBlank()) "No images found in gallery" else "No images match \"$searchQuery\"",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                ) {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(4),
                    flingBehavior = rememberGalleryFlingBehavior(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(filteredImages, key = { it.uri }) { item ->
                        val isSelected = item.uri in selectedUris
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (allowMultiple) {
                                        selectedUris = if (isSelected) selectedUris - item.uri else selectedUris + item.uri
                                    } else {
                                        onConfirm(listOf(item))
                                    }
                                }
                        ) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(item.uri)
                                    .size(256)
                                    .crossfade(false)
                                    .build(),
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.38f))
                                        .border(2.dp, MaterialTheme.colorScheme.inverseSurface, RoundedCornerShape(10.dp))
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.inverseSurface,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(22.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = "Selected",
                                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                HomeFastGridScrollbar(
                    gridState = gridState,
                    thumbColor = MaterialTheme.colorScheme.primary
                )
                CollectionBackToTopButton(
                    visible = showBackToTop,
                    onClick = { scope.launch { gridState.animateScrollToItem(0) } },
                    bottomPadding = 16.dp
                )
                }
            }
        }
    }
}

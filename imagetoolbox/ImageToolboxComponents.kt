package com.amresalehin.emregallery.studio.imagetoolbox

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.max
import kotlin.math.min
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emregallery.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior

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
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (!badge.isNullOrBlank()) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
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

internal enum class CropDragHandle {
    NONE,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    LEFT,
    RIGHT,
    TOP,
    BOTTOM,
    MOVE
}

internal fun resolveCropDragHandle(
    startX: Float,
    startY: Float,
    width: Float,
    height: Float,
    crop: NormalizedCropRect,
    cornerHitRadiusPx: Float,
    edgeHitBandPx: Float
): CropDragHandle {
    val safeW = width.coerceAtLeast(1f)
    val safeH = height.coerceAtLeast(1f)
    val l = crop.left * safeW
    val r = crop.right * safeW
    val t = crop.top * safeH
    val b = crop.bottom * safeH

    val corners = listOf(
        CropDragHandle.TOP_LEFT to Offset(l, t),
        CropDragHandle.TOP_RIGHT to Offset(r, t),
        CropDragHandle.BOTTOM_LEFT to Offset(l, b),
        CropDragHandle.BOTTOM_RIGHT to Offset(r, b)
    )
    val nearestCorner = corners
        .map { (handle, pt) -> handle to hypot((startX - pt.x).toDouble(), (startY - pt.y).toDouble()).toFloat() }
        .minByOrNull { it.second }
    if (nearestCorner != null && nearestCorner.second <= cornerHitRadiusPx) {
        return nearestCorner.first
    }

    val edgeCandidates = mutableListOf<Pair<CropDragHandle, Float>>()
    if (startY in (t - edgeHitBandPx)..(b + edgeHitBandPx)) {
        val dLeft = abs(startX - l)
        if (dLeft <= edgeHitBandPx) edgeCandidates += CropDragHandle.LEFT to dLeft
        val dRight = abs(startX - r)
        if (dRight <= edgeHitBandPx) edgeCandidates += CropDragHandle.RIGHT to dRight
    }
    if (startX in (l - edgeHitBandPx)..(r + edgeHitBandPx)) {
        val dTop = abs(startY - t)
        if (dTop <= edgeHitBandPx) edgeCandidates += CropDragHandle.TOP to dTop
        val dBottom = abs(startY - b)
        if (dBottom <= edgeHitBandPx) edgeCandidates += CropDragHandle.BOTTOM to dBottom
    }
    val nearestEdge = edgeCandidates.minByOrNull { it.second }
    if (nearestEdge != null) {
        return nearestEdge.first
    }

    val nx = (startX / safeW).coerceIn(0f, 1f)
    val ny = (startY / safeH).coerceIn(0f, 1f)
    return if (nx in crop.left..crop.right && ny in crop.top..crop.bottom) {
        CropDragHandle.MOVE
    } else {
        CropDragHandle.NONE
    }
}

internal fun applyCropDrag(
    r: NormalizedCropRect,
    handle: CropDragHandle,
    dx: Float,
    dy: Float,
    normRatio: Float?
): NormalizedCropRect {
    val minSize = NormalizedCropRect.MIN_SIZE
    return when (handle) {
        CropDragHandle.TOP_LEFT -> {
            if (normRatio == null) {
                r.copy(
                    left = (r.left + dx).coerceIn(0f, r.right - minSize),
                    top = (r.top + dy).coerceIn(0f, r.bottom - minSize)
                )
            } else {
                val maxW = r.right
                val maxH = r.bottom
                var newW = (r.right - (r.left + dx)).coerceIn(minSize, maxW)
                var newH = newW / normRatio
                if (newH > maxH) {
                    newH = maxH
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                if (newH < minSize) {
                    newH = minSize
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                r.copy(left = r.right - newW, top = r.bottom - newH)
            }
        }
        CropDragHandle.TOP_RIGHT -> {
            if (normRatio == null) {
                r.copy(
                    right = (r.right + dx).coerceIn(r.left + minSize, 1f),
                    top = (r.top + dy).coerceIn(0f, r.bottom - minSize)
                )
            } else {
                val maxW = 1f - r.left
                val maxH = r.bottom
                var newW = ((r.right + dx) - r.left).coerceIn(minSize, maxW)
                var newH = newW / normRatio
                if (newH > maxH) {
                    newH = maxH
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                if (newH < minSize) {
                    newH = minSize
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                r.copy(right = r.left + newW, top = r.bottom - newH)
            }
        }
        CropDragHandle.BOTTOM_LEFT -> {
            if (normRatio == null) {
                r.copy(
                    left = (r.left + dx).coerceIn(0f, r.right - minSize),
                    bottom = (r.bottom + dy).coerceIn(r.top + minSize, 1f)
                )
            } else {
                val maxW = r.right
                val maxH = 1f - r.top
                var newW = (r.right - (r.left + dx)).coerceIn(minSize, maxW)
                var newH = newW / normRatio
                if (newH > maxH) {
                    newH = maxH
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                if (newH < minSize) {
                    newH = minSize
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                r.copy(left = r.right - newW, bottom = r.top + newH)
            }
        }
        CropDragHandle.BOTTOM_RIGHT -> {
            if (normRatio == null) {
                r.copy(
                    right = (r.right + dx).coerceIn(r.left + minSize, 1f),
                    bottom = (r.bottom + dy).coerceIn(r.top + minSize, 1f)
                )
            } else {
                val maxW = 1f - r.left
                val maxH = 1f - r.top
                var newW = ((r.right + dx) - r.left).coerceIn(minSize, maxW)
                var newH = newW / normRatio
                if (newH > maxH) {
                    newH = maxH
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                if (newH < minSize) {
                    newH = minSize
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                r.copy(right = r.left + newW, bottom = r.top + newH)
            }
        }
        CropDragHandle.LEFT -> {
            if (normRatio == null) {
                r.copy(left = (r.left + dx).coerceIn(0f, r.right - minSize))
            } else {
                val maxW = r.right
                var newW = (r.right - (r.left + dx)).coerceIn(minSize, maxW)
                var newH = newW / normRatio
                if (newH > 1f) {
                    newH = 1f
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                if (newH < minSize) {
                    newH = minSize
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                val centerY = (r.top + r.bottom) * 0.5f
                val nt = (centerY - newH * 0.5f).coerceIn(0f, 1f - newH)
                NormalizedCropRect(r.right - newW, nt, r.right, nt + newH)
            }
        }
        CropDragHandle.RIGHT -> {
            if (normRatio == null) {
                r.copy(right = (r.right + dx).coerceIn(r.left + minSize, 1f))
            } else {
                val maxW = 1f - r.left
                var newW = ((r.right + dx) - r.left).coerceIn(minSize, maxW)
                var newH = newW / normRatio
                if (newH > 1f) {
                    newH = 1f
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                if (newH < minSize) {
                    newH = minSize
                    newW = (newH * normRatio).coerceIn(minSize, maxW)
                }
                val centerY = (r.top + r.bottom) * 0.5f
                val nt = (centerY - newH * 0.5f).coerceIn(0f, 1f - newH)
                NormalizedCropRect(r.left, nt, r.left + newW, nt + newH)
            }
        }
        CropDragHandle.TOP -> {
            if (normRatio == null) {
                r.copy(top = (r.top + dy).coerceIn(0f, r.bottom - minSize))
            } else {
                val maxH = r.bottom
                var newH = (r.bottom - (r.top + dy)).coerceIn(minSize, maxH)
                var newW = newH * normRatio
                if (newW > 1f) {
                    newW = 1f
                    newH = (newW / normRatio).coerceIn(minSize, maxH)
                }
                if (newW < minSize) {
                    newW = minSize
                    newH = (newW / normRatio).coerceIn(minSize, maxH)
                }
                val centerX = (r.left + r.right) * 0.5f
                val nl = (centerX - newW * 0.5f).coerceIn(0f, 1f - newW)
                NormalizedCropRect(nl, r.bottom - newH, nl + newW, r.bottom)
            }
        }
        CropDragHandle.BOTTOM -> {
            if (normRatio == null) {
                r.copy(bottom = (r.bottom + dy).coerceIn(r.top + minSize, 1f))
            } else {
                val maxH = 1f - r.top
                var newH = ((r.bottom + dy) - r.top).coerceIn(minSize, maxH)
                var newW = newH * normRatio
                if (newW > 1f) {
                    newW = 1f
                    newH = (newW / normRatio).coerceIn(minSize, maxH)
                }
                if (newW < minSize) {
                    newW = minSize
                    newH = (newW / normRatio).coerceIn(minSize, maxH)
                }
                val centerX = (r.left + r.right) * 0.5f
                val nl = (centerX - newW * 0.5f).coerceIn(0f, 1f - newW)
                NormalizedCropRect(nl, r.top, nl + newW, r.top + newH)
            }
        }
        CropDragHandle.MOVE -> {
            val w = r.right - r.left
            val h = r.bottom - r.top
            val nl = (r.left + dx).coerceIn(0f, 1f - w)
            val nt = (r.top + dy).coerceIn(0f, 1f - h)
            NormalizedCropRect(nl, nt, nl + w, nt + h)
        }
        CropDragHandle.NONE -> r
    }.clamped()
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
    onCropChangeFinished: (NormalizedCropRect) -> Unit = onCropChange,
    modifier: Modifier = Modifier
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val aspect = remember(bitmap) {
        (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.15f, 6.5f)
    }
    var activeHandle by remember { mutableStateOf(CropDragHandle.NONE) }
    var currentCrop by remember(cropRect) { mutableStateOf(cropRect) }
    val latestOnCropChange by rememberUpdatedState(onCropChange)
    val latestOnCropChangeFinished by rememberUpdatedState(onCropChangeFinished)
    val latestTransform by rememberUpdatedState(transform)
    val latestAspect by rememberUpdatedState(aspect)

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
                .pointerInput(bitmap) {
                    detectDragGestures(
                        onDragStart = { start ->
                            activeHandle = resolveCropDragHandle(
                                startX = start.x,
                                startY = start.y,
                                width = size.width.toFloat(),
                                height = size.height.toFloat(),
                                crop = currentCrop,
                                cornerHitRadiusPx = 30.dp.toPx(),
                                edgeHitBandPx = 24.dp.toPx()
                            )
                        },
                        onDragEnd = {
                            if (activeHandle != CropDragHandle.NONE) {
                                latestOnCropChangeFinished(currentCrop)
                            }
                            activeHandle = CropDragHandle.NONE
                        },
                        onDragCancel = {
                            if (activeHandle != CropDragHandle.NONE) {
                                latestOnCropChangeFinished(currentCrop)
                            }
                            activeHandle = CropDragHandle.NONE
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val dx = dragAmount.x / size.width.coerceAtLeast(1)
                            val dy = dragAmount.y / size.height.coerceAtLeast(1)
                            val lockedRatio = latestTransform.aspectRatio.ratio
                            val normRatio = if (lockedRatio != null && lockedRatio > 0f && latestAspect > 0f) {
                                lockedRatio / latestAspect
                            } else {
                                null
                            }
                            val updated = applyCropDrag(
                                r = currentCrop,
                                handle = activeHandle,
                                dx = dx,
                                dy = dy,
                                normRatio = normRatio
                            )
                            currentCrop = updated
                            latestOnCropChange(updated)
                        }
                    )
                }
        ) {
            val l = currentCrop.left * size.width
            val t = currentCrop.top * size.height
            val r = currentCrop.right * size.width
            val b = currentCrop.bottom * size.height
            val cropW = (r - l).coerceAtLeast(1f)
            val cropH = (b - t).coerceAtLeast(1f)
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
                size = Size(cropW, cropH),
                style = Stroke(width = 1.5.dp.toPx())
            )
            // Rule-of-thirds grid
            val thirdW = cropW / 3f
            val thirdH = cropH / 3f
            val gridColor = Color.White.copy(alpha = 0.4f)
            for (i in 1..2) {
                drawLine(gridColor, Offset(l + thirdW * i, t), Offset(l + thirdW * i, b), strokeWidth = 1.dp.toPx())
                drawLine(gridColor, Offset(l, t + thirdH * i), Offset(r, t + thirdH * i), strokeWidth = 1.dp.toPx())
            }

            // Corner L-brackets and mid-edge grab bars (standard crop handles)
            val handleStroke = 3.5.dp.toPx()
            val shadowStroke = handleStroke + 2.dp.toPx()
            val shadowColor = Color.Black.copy(alpha = 0.45f)
            val cornerLen = minOf(18.dp.toPx(), cropW * 0.3f, cropH * 0.3f)
            val edgeHalfW = minOf(14.dp.toPx(), cropW * 0.18f)
            val edgeHalfH = minOf(14.dp.toPx(), cropH * 0.18f)
            val midX = (l + r) * 0.5f
            val midY = (t + b) * 0.5f

            val handleSegments = listOf(
                // Top-left
                Offset(l, t) to Offset(l + cornerLen, t),
                Offset(l, t) to Offset(l, t + cornerLen),
                // Top-right
                Offset(r, t) to Offset(r - cornerLen, t),
                Offset(r, t) to Offset(r, t + cornerLen),
                // Bottom-left
                Offset(l, b) to Offset(l + cornerLen, b),
                Offset(l, b) to Offset(l, b - cornerLen),
                // Bottom-right
                Offset(r, b) to Offset(r - cornerLen, b),
                Offset(r, b) to Offset(r, b - cornerLen),
                // Mid-edge handles (top, bottom, left, right)
                Offset(midX - edgeHalfW, t) to Offset(midX + edgeHalfW, t),
                Offset(midX - edgeHalfW, b) to Offset(midX + edgeHalfW, b),
                Offset(l, midY - edgeHalfH) to Offset(l, midY + edgeHalfH),
                Offset(r, midY - edgeHalfH) to Offset(r, midY + edgeHalfH)
            )
            handleSegments.forEach { (startPt, endPt) ->
                drawLine(shadowColor, startPt, endPt, strokeWidth = shadowStroke, cap = StrokeCap.Round)
                drawLine(Color.White, startPt, endPt, strokeWidth = handleStroke, cap = StrokeCap.Round)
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
        (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.15f, 6.5f)
    }
    val activePoints = remember { mutableStateListOf<NormalizedPoint>() }
    val latestTool by rememberUpdatedState(tool)
    val latestColorArgb by rememberUpdatedState(colorArgb)
    val latestWidthFraction by rememberUpdatedState(widthFraction)
    val latestOnAddStroke by rememberUpdatedState(onAddStroke)
    LaunchedEffect(bitmap) { activePoints.clear() }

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
                .pointerInput(bitmap) {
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
                                val currentTool = latestTool
                                latestOnAddStroke(
                                    MarkupStroke(
                                        tool = currentTool,
                                        points = activePoints.toList(),
                                        colorArgb = latestColorArgb,
                                        widthFraction = latestWidthFraction,
                                        alpha = if (currentTool == MarkupToolType.HIGHLIGHTER) 0.42f else 1f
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
                    MarkupToolType.BLUR_BRUSH -> Color(0xFF7DD3FC).copy(alpha = 0.55f)
                    MarkupToolType.ERASER -> Color(0xFFFCA5A5).copy(alpha = 0.65f)
                    MarkupToolType.HIGHLIGHTER -> Color(stroke.colorArgb).copy(alpha = 0.42f)
                    else -> Color(stroke.colorArgb)
                }
                val strokeWidthPx = when (stroke.tool) {
                    MarkupToolType.HIGHLIGHTER -> pxWidth * 2.2f
                    MarkupToolType.PIXELATE_BRUSH, MarkupToolType.BLUR_BRUSH -> pxWidth * 1.8f
                    MarkupToolType.ERASER -> pxWidth * 1.6f
                    else -> pxWidth
                }
                val strokeStyle = Stroke(
                    width = strokeWidthPx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                when (stroke.tool) {
                    MarkupToolType.PEN, MarkupToolType.HIGHLIGHTER, MarkupToolType.PIXELATE_BRUSH, MarkupToolType.BLUR_BRUSH, MarkupToolType.ERASER -> {
                        val first = stroke.points.first()
                        if (stroke.points.size == 1) {
                            drawCircle(
                                color = drawColor,
                                radius = strokeWidthPx * 0.5f,
                                center = Offset(first.x * size.width, first.y * size.height)
                            )
                        } else {
                            val path = Path()
                            path.moveTo(first.x * size.width, first.y * size.height)
                            for (i in 1 until stroke.points.size) {
                                val pt = stroke.points[i]
                                path.lineTo(pt.x * size.width, pt.y * size.height)
                            }
                            drawPath(path = path, color = drawColor, style = strokeStyle)
                        }
                    }
                    MarkupToolType.LINE -> {
                        if (stroke.points.size < 2) return@forEach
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
                    MarkupToolType.ARROW -> {
                        if (stroke.points.size < 2) return@forEach
                        val s = stroke.points.first()
                        val e = stroke.points.last()
                        val sx = s.x * size.width
                        val sy = s.y * size.height
                        val ex = e.x * size.width
                        val ey = e.y * size.height
                        val len = hypot((ex - sx).toDouble(), (ey - sy).toDouble()).toFloat()
                        if (len < 1f) return@forEach
                        drawLine(
                            color = drawColor,
                            start = Offset(sx, sy),
                            end = Offset(ex, ey),
                            strokeWidth = pxWidth,
                            cap = StrokeCap.Round
                        )
                        val angle = atan2((ey - sy).toDouble(), (ex - sx).toDouble())
                        val headLen = min(len * 0.45f, (pxWidth * 3.8f).coerceAtLeast(16f))
                        val spread = Math.toRadians(28.0)
                        val x1 = (ex - headLen * cos(angle - spread)).toFloat()
                        val y1 = (ey - headLen * sin(angle - spread)).toFloat()
                        val x2 = (ex - headLen * cos(angle + spread)).toFloat()
                        val y2 = (ey - headLen * sin(angle + spread)).toFloat()
                        drawLine(drawColor, Offset(ex, ey), Offset(x1, y1), strokeWidth = pxWidth, cap = StrokeCap.Round)
                        drawLine(drawColor, Offset(ex, ey), Offset(x2, y2), strokeWidth = pxWidth, cap = StrokeCap.Round)
                    }
                    MarkupToolType.RECTANGLE -> {
                        if (stroke.points.size < 2) return@forEach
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
                        if (stroke.points.size < 2) return@forEach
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
        (leftBitmap.width.toFloat() / leftBitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.15f, 6.5f)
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
                .pointerInput(leftBitmap, rightBitmap) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        splitFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0.02f, 0.98f)
                    }
                }
        ) {
            Image(
                bitmap = rightImg,
                contentDescription = "Right image",
                contentScale = ContentScale.Fit,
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
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .width(this@BoxWithConstraints.maxWidth)
                        .fillMaxHeight()
                )
            }
            // Centered divider line + draggable thumb handle
            Canvas(modifier = Modifier.fillMaxSize()) {
                val x = (size.width * splitFraction).coerceIn(0f, size.width)
                drawLine(
                    color = Color.White,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 2.dp.toPx()
                )
                val cy = size.height * 0.5f
                val thumbRadius = 14.dp.toPx()
                drawCircle(color = Color.Black.copy(alpha = 0.55f), radius = thumbRadius + 2.dp.toPx(), center = Offset(x, cy))
                drawCircle(color = Color.White, radius = thumbRadius, center = Offset(x, cy))
                val arrowOffset = 4.dp.toPx()
                drawLine(Color.Black, Offset(x - arrowOffset, cy - 4.dp.toPx()), Offset(x - arrowOffset, cy + 4.dp.toPx()), strokeWidth = 1.8.dp.toPx())
                drawLine(Color.Black, Offset(x + arrowOffset, cy - 4.dp.toPx()), Offset(x + arrowOffset, cy + 4.dp.toPx()), strokeWidth = 1.8.dp.toPx())
            }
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
        (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.15f, 6.5f)
    }
    val latestOnSample by rememberUpdatedState(onSample)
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
                .pointerInput(bitmap) {
                    detectTapGestures { pos ->
                        latestOnSample(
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

/**
 * Live grid-slice preview overlay for Grid Splitter tool.
 */
@Composable
internal fun GridSplitPreview(
    bitmap: Bitmap,
    rows: Int,
    cols: Int,
    modifier: Modifier = Modifier
) {
    val img = remember(bitmap) { bitmap.asImageBitmap() }
    val aspect = remember(bitmap) {
        (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.15f, 6.5f)
    }
    val safeRows = rows.coerceIn(1, 6)
    val safeCols = cols.coerceIn(1, 6)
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
        Box(modifier = fitModifier) {
            Image(
                bitmap = img,
                contentDescription = "Grid split preview",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = 1.8.dp.toPx()
                val shadowPx = 3.2.dp.toPx()
                for (c in 1 until safeCols) {
                    val x = size.width * (c.toFloat() / safeCols.toFloat())
                    drawLine(Color.Black.copy(alpha = 0.55f), Offset(x, 0f), Offset(x, size.height), strokeWidth = shadowPx)
                    drawLine(Color.White.copy(alpha = 0.92f), Offset(x, 0f), Offset(x, size.height), strokeWidth = strokePx)
                }
                for (r in 1 until safeRows) {
                    val y = size.height * (r.toFloat() / safeRows.toFloat())
                    drawLine(Color.Black.copy(alpha = 0.55f), Offset(0f, y), Offset(size.width, y), strokeWidth = shadowPx)
                    drawLine(Color.White.copy(alpha = 0.92f), Offset(0f, y), Offset(size.width, y), strokeWidth = strokePx)
                }
                drawRect(
                    color = Color.White.copy(alpha = 0.85f),
                    topLeft = Offset.Zero,
                    size = size,
                    style = Stroke(width = strokePx)
                )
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
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
 * directly from Emre without leaving Image Toolbox.
 */
/**
 * App-style floating capsule search top bar (matching FloatingSearchPill & SearchBarCapsule)
 * with navigation and action buttons floating directly inside the bar.
 */
@Composable
internal fun PickerFloatingSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    leadingContentDescription: String,
    onLeadingClick: () -> Unit,
    modifier: Modifier = Modifier,
    searchEnabled: Boolean = true,
    trailingContent: @Composable RowScope.() -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = colors.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 4.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onLeadingClick,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = leadingContentDescription,
                    tint = colors.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier
                    .padding(start = 2.dp, end = 8.dp)
                    .size(20.dp)
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    enabled = searchEnabled,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = TextStyle(
                        color = colors.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Normal
                    ),
                    singleLine = true,
                    cursorBrush = SolidColor(colors.onSurface),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear search",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            trailingContent()
        }
    }
}

@Composable
internal fun PickerBarActionPill(
    label: String,
    highlighted: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val bg = if (highlighted) colors.inverseSurface else colors.surfaceContainerHighest
    val fg = if (highlighted) colors.inverseOnSurface else colors.onSurface
    Surface(
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        modifier = modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
        ) {
            if (filteredImages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .padding(top = 64.dp, start = 16.dp, end = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (searchQuery.isBlank()) "No images found in gallery" else "No images match \"$searchQuery\"",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(4),
                    flingBehavior = rememberGalleryFlingBehavior(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 66.dp, bottom = 28.dp),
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
                                                imageVector = Icons.Outlined.Check,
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

            // Single app-style floating search top bar with Close & Use buttons inside it
            PickerFloatingSearchBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = if (allowMultiple && selectedUris.isNotEmpty()) {
                    "${selectedUris.size} selected · Search images…"
                } else {
                    "Search images or folders…"
                },
                leadingIcon = Icons.Outlined.Close,
                leadingContentDescription = "Close picker",
                onLeadingClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                trailingContent = {
                    if (allowMultiple || selectedUris.isNotEmpty()) {
                        PickerBarActionPill(
                            label = if (selectedUris.isNotEmpty()) "Use (${selectedUris.size})" else "Use",
                            highlighted = selectedUris.isNotEmpty(),
                            icon = Icons.Outlined.Done,
                            onClick = {
                                val chosen = allImages.filter { it.uri in selectedUris }
                                if (chosen.isNotEmpty()) onConfirm(chosen) else onDismiss()
                            },
                            modifier = Modifier.testTag("toolbox_picker_confirm_button")
                        )
                    }
                }
            )
        }
    }
}

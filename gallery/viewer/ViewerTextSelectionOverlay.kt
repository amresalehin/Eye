package com.amresalehin.emregallery.gallery.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.intelligence.ocr.OcrPoint
import com.amresalehin.emregallery.intelligence.ocr.OcrTextBox
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pixel rectangle occupied by a ContentScale.Fit image inside its host container.
 */
data class FittedImageRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

/**
 * Pure-Kotlin geometry helpers for projecting normalized [OcrTextBox] polygons onto
 * the viewer's fitted image bounds and hit-testing user taps/drags.
 */
object ViewerTextSelectionGeometry {

    fun computeFittedImageRect(
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Int,
        imageHeight: Int
    ): FittedImageRect {
        if (containerWidth <= 0f || containerHeight <= 0f) {
            return FittedImageRect(0f, 0f, 0f, 0f)
        }
        if (imageWidth <= 0 || imageHeight <= 0) {
            return FittedImageRect(0f, 0f, containerWidth, containerHeight)
        }
        val imageAspect = imageWidth.toFloat() / imageHeight.toFloat()
        val containerAspect = containerWidth / containerHeight
        return if (imageAspect > containerAspect) {
            val fittedW = containerWidth
            val fittedH = fittedW / imageAspect
            FittedImageRect(
                left = 0f,
                top = (containerHeight - fittedH) / 2f,
                width = fittedW,
                height = fittedH
            )
        } else {
            val fittedH = containerHeight
            val fittedW = fittedH * imageAspect
            FittedImageRect(
                left = (containerWidth - fittedW) / 2f,
                top = 0f,
                width = fittedW,
                height = fittedH
            )
        }
    }

    fun mapNormalizedPoint(point: OcrPoint, rect: FittedImageRect): Pair<Float, Float> =
        (rect.left + point.x * rect.width) to (rect.top + point.y * rect.height)

    fun hitTestBoxIndex(
        x: Float,
        y: Float,
        boxes: List<OcrTextBox>,
        rect: FittedImageRect,
        paddingPx: Float = 8f
    ): Int {
        if (rect.width <= 0f || rect.height <= 0f || boxes.isEmpty()) return -1
        var bestPaddedHit = -1
        var bestPaddedDistSq = Float.POSITIVE_INFINITY
        for (i in boxes.indices) {
            val pts = boxes[i].points
            if (pts.size < 3) continue
            val mapped = pts.map { mapNormalizedPoint(it, rect) }
            if (isPointInPolygon(x, y, mapped)) return i
            val minX = mapped.minOf { it.first } - paddingPx
            val maxX = mapped.maxOf { it.first } + paddingPx
            val minY = mapped.minOf { it.second } - paddingPx
            val maxY = mapped.maxOf { it.second } + paddingPx
            if (x in minX..maxX && y in minY..maxY) {
                val cx = mapped.sumOf { it.first.toDouble() }.toFloat() / mapped.size
                val cy = mapped.sumOf { it.second.toDouble() }.toFloat() / mapped.size
                val dx = x - cx
                val dy = y - cy
                val distSq = dx * dx + dy * dy
                if (distSq < bestPaddedDistSq) {
                    bestPaddedDistSq = distSq
                    bestPaddedHit = i
                }
            }
        }
        return bestPaddedHit
    }

    internal fun isPointInPolygon(x: Float, y: Float, vertices: List<Pair<Float, Float>>): Boolean {
        var inside = false
        var j = vertices.size - 1
        for (i in vertices.indices) {
            val (xi, yi) = vertices[i]
            val (xj, yj) = vertices[j]
            if (isPointOnSegment(x, y, xi, yi, xj, yj)) return true
            val intersects = ((yi > y) != (yj > y)) &&
                (x < (xj - xi) * (y - yi) / ((yj - yi).takeIf { it != 0f } ?: 1e-6f) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    private fun isPointOnSegment(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        eps: Float = 1e-3f
    ): Boolean {
        val minX = min(ax, bx) - eps
        val maxX = max(ax, bx) + eps
        val minY = min(ay, by) - eps
        val maxY = max(ay, by) + eps
        if (px < minX || px > maxX || py < minY || py > maxY) return false
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-6f) return hypot((px - ax).toDouble(), (py - ay).toDouble()) <= eps
        val cross = abs((px - ax) * dy - (py - ay) * dx)
        return cross <= eps * hypot(dx.toDouble(), dy.toDouble()).toFloat()
    }

    /**
     * Returns true when [boxes] contains real, selectable text (at least 2 Unicode letters
     * or digits across valid polygons), filtering out stray punctuation or 1-char OCR noise.
     */
    fun hasSelectableText(boxes: List<OcrTextBox>): Boolean {
        var meaningfulChars = 0
        for (box in boxes) {
            if (!box.isValid) continue
            for (ch in box.text) {
                if (ch.isLetterOrDigit()) {
                    meaningfulChars++
                    if (meaningfulChars >= 2) return true
                }
            }
        }
        return false
    }

    fun joinSelectedText(boxes: List<OcrTextBox>, selectedIndices: Set<Int>): String {
        val selected = selectedIndices
            .filter { it in boxes.indices }
            .map { boxes[it] }
            .filter { it.text.isNotBlank() }
        if (selected.isEmpty()) return ""
        if (selected.size == 1) return selected.first().text

        data class BoxBounds(
            val box: OcrTextBox,
            val minX: Float,
            val minY: Float,
            val maxY: Float,
            val centerY: Float,
            val height: Float
        )
        val withBounds = selected.map { box ->
            val minX = box.points.minOfOrNull { it.x } ?: 0f
            val minY = box.points.minOfOrNull { it.y } ?: 0f
            val maxY = box.points.maxOfOrNull { it.y } ?: minY
            BoxBounds(
                box = box,
                minX = minX,
                minY = minY,
                maxY = maxY,
                centerY = (minY + maxY) * 0.5f,
                height = (maxY - minY).coerceAtLeast(1e-4f)
            )
        }.sortedWith(compareBy<BoxBounds> { it.minY }.thenBy { it.minX })

        // Group boxes whose vertical centers overlap on the same visual line, sort left-to-right
        // within each line, and join same-line segments with a space and distinct lines with newline.
        val lines = mutableListOf<MutableList<BoxBounds>>()
        for (item in withBounds) {
            val existingLine = lines.lastOrNull()
            if (existingLine == null) {
                lines.add(mutableListOf(item))
            } else {
                val lineCenterY = existingLine.map { it.centerY }.average().toFloat()
                val lineHeight = existingLine.maxOf { it.height }
                val tolerance = max(lineHeight, item.height) * 0.5f
                if (abs(item.centerY - lineCenterY) <= tolerance) {
                    existingLine.add(item)
                } else {
                    lines.add(mutableListOf(item))
                }
            }
        }
        return lines.joinToString("\n") { line ->
            line.sortedBy { it.minX }.joinToString(" ") { it.box.text.trim() }
        }
    }
}

/**
 * Interactive Jetpack Compose Canvas overlay drawn directly over the viewer's fitted image.
 * Uses a single gesture handler supporting tap-to-toggle and single-finger drag-to-select
 * while yielding multi-touch pinch-to-zoom gestures to the parent zoomable container.
 */
@Composable
fun ViewerTextSelectionOverlay(
    boxes: List<OcrTextBox>,
    selectedIndices: Set<Int>,
    intrinsicWidth: Int,
    intrinsicHeight: Int,
    onToggleBox: (Int) -> Unit,
    onSelectBox: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val currentOnToggleBox by rememberUpdatedState(onToggleBox)
    val currentOnSelectBox by rememberUpdatedState(onSelectBox)
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    val reusablePath = remember { Path() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("viewer_text_selection_canvas")
            .onSizeChanged { containerSize = it }
            .pointerInput(boxes, intrinsicWidth, intrinsicHeight, containerSize) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val rect = ViewerTextSelectionGeometry.computeFittedImageRect(
                        containerWidth = containerSize.width.toFloat(),
                        containerHeight = containerSize.height.toFloat(),
                        imageWidth = intrinsicWidth,
                        imageHeight = intrinsicHeight
                    )
                    val downHit = ViewerTextSelectionGeometry.hitTestBoxIndex(
                        down.position.x,
                        down.position.y,
                        boxes,
                        rect
                    )
                    var dragged = false
                    var multiTouch = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressedChanges = event.changes.filter { it.pressed }
                        if (pressedChanges.size > 1) {
                            multiTouch = true
                            break
                        }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (!dragged && !multiTouch && downHit >= 0) {
                                change.consume()
                                currentOnToggleBox(downHit)
                            } else if (dragged) {
                                change.consume()
                            }
                            break
                        }
                        val moveDist = hypot(
                            (change.position.x - down.position.x).toDouble(),
                            (change.position.y - down.position.y).toDouble()
                        ).toFloat()
                        if (moveDist > touchSlop) {
                            dragged = true
                            if (downHit >= 0) currentOnSelectBox(downHit)
                        }
                        if (dragged) {
                            change.consume()
                            val moveHit = ViewerTextSelectionGeometry.hitTestBoxIndex(
                                change.position.x,
                                change.position.y,
                                boxes,
                                rect
                            )
                            if (moveHit >= 0) {
                                currentOnSelectBox(moveHit)
                            }
                        }
                    }
                }
            }
    ) {
        val rect = ViewerTextSelectionGeometry.computeFittedImageRect(
            containerWidth = size.width,
            containerHeight = size.height,
            imageWidth = intrinsicWidth,
            imageHeight = intrinsicHeight
        )
        if (rect.width <= 0f || rect.height <= 0f) return@Canvas

        boxes.forEachIndexed { index, box ->
            if (box.points.size < 3) return@forEachIndexed
            val isSelected = index in selectedIndices
            reusablePath.reset()
            val (startX, startY) = ViewerTextSelectionGeometry.mapNormalizedPoint(box.points[0], rect)
            reusablePath.moveTo(startX, startY)
            for (p in 1 until box.points.size) {
                val (px, py) = ViewerTextSelectionGeometry.mapNormalizedPoint(box.points[p], rect)
                reusablePath.lineTo(px, py)
            }
            reusablePath.close()
            if (isSelected) {
                drawPath(path = reusablePath, color = primaryColor.copy(alpha = 0.36f))
                drawPath(
                    path = reusablePath,
                    color = primaryColor,
                    style = Stroke(width = 2.dp.toPx())
                )
            } else {
                drawPath(path = reusablePath, color = Color.Black.copy(alpha = 0.12f))
                drawPath(
                    path = reusablePath,
                    color = Color.Black.copy(alpha = 0.55f),
                    style = Stroke(width = 2.dp.toPx())
                )
                drawPath(
                    path = reusablePath,
                    color = Color.White.copy(alpha = 0.85f),
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        }
    }
}

/**
 * Compact floating pill bar for toggling on-photo text selection and copying selected lines.
 */
@Composable
fun ViewerTextSelectionPillBar(
    isSelectionActive: Boolean,
    isScanning: Boolean,
    boxCount: Int,
    selectedCount: Int,
    onToggleSelectionMode: () -> Unit,
    onCopySelected: () -> Unit,
    onCopyAll: () -> Unit,
    onExitSelectionMode: () -> Unit,
    modifier: Modifier = Modifier,
    onSelectAll: (() -> Unit)? = null,
    onClearSelection: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onTranslate: (() -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color.Black.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
        modifier = modifier.testTag("viewer_text_selection_pill_bar")
    ) {
        if (!isSelectionActive) {
            Row(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onToggleSelectionMode,
                    enabled = !isScanning,
                    modifier = Modifier.testTag("viewer_select_text_toggle")
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Scanning text…", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    } else {
                        Icon(
                            Icons.Default.TextFields,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Select Text",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (selectedCount > 0) {
                    TextButton(
                        onClick = onCopySelected,
                        modifier = Modifier.testTag("viewer_copy_selected_text")
                    ) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "Copy ($selectedCount)",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                if (onSelectAll != null && boxCount > 0 && selectedCount < boxCount) {
                    TextButton(
                        onClick = onSelectAll,
                        modifier = Modifier.testTag("viewer_select_all_text")
                    ) {
                        Icon(
                            Icons.Default.SelectAll,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "Select All",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
                if (onClearSelection != null && selectedCount > 0) {
                    IconButton(
                        onClick = onClearSelection,
                        modifier = Modifier.size(44.dp).testTag("viewer_clear_text_selection")
                    ) {
                        Icon(
                            Icons.Default.Deselect,
                            contentDescription = "Clear selection",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                TextButton(
                    onClick = onCopyAll,
                    enabled = boxCount > 0,
                    modifier = Modifier.testTag("viewer_copy_all_text")
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "Copy All",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                if (onShare != null && boxCount > 0) {
                    IconButton(
                        onClick = onShare,
                        modifier = Modifier.size(44.dp).testTag("viewer_share_selected_text")
                    ) {
                        Icon(
                            Icons.Outlined.Share,
                            contentDescription = "Share text",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (onTranslate != null && boxCount > 0) {
                    IconButton(
                        onClick = onTranslate,
                        modifier = Modifier.size(44.dp).testTag("viewer_translate_selected_text")
                    ) {
                        Icon(
                            Icons.Default.Language,
                            contentDescription = "Translate text",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onExitSelectionMode,
                    modifier = Modifier.size(44.dp).testTag("viewer_exit_text_selection")
                ) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "Done selecting text",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

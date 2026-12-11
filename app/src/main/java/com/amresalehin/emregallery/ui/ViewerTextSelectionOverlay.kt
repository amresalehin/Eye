package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.TextFields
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
import com.amresalehin.emregallery.ocr.OcrPoint
import com.amresalehin.emregallery.ocr.OcrTextBox
import kotlin.math.hypot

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
        var paddedHit = -1
        for (i in boxes.indices) {
            val pts = boxes[i].points
            if (pts.size < 3) continue
            val mapped = pts.map { mapNormalizedPoint(it, rect) }
            if (isPointInPolygon(x, y, mapped)) return i
            if (paddedHit < 0) {
                val minX = mapped.minOf { it.first } - paddingPx
                val maxX = mapped.maxOf { it.first } + paddingPx
                val minY = mapped.minOf { it.second } - paddingPx
                val maxY = mapped.maxOf { it.second } + paddingPx
                if (x in minX..maxX && y in minY..maxY) {
                    paddedHit = i
                }
            }
        }
        return paddedHit
    }

    internal fun isPointInPolygon(x: Float, y: Float, vertices: List<Pair<Float, Float>>): Boolean {
        var inside = false
        var j = vertices.size - 1
        for (i in vertices.indices) {
            val (xi, yi) = vertices[i]
            val (xj, yj) = vertices[j]
            val intersects = ((yi > y) != (yj > y)) &&
                (x < (xj - xi) * (y - yi) / ((yj - yi).takeIf { it != 0f } ?: 1e-6f) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    fun joinSelectedText(boxes: List<OcrTextBox>, selectedIndices: Set<Int>): String =
        selectedIndices
            .filter { it in boxes.indices }
            .sorted()
            .map { boxes[it].text }
            .filter { it.isNotBlank() }
            .joinToString("\n")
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
                            val moveHit = ViewerTextSelectionGeometry.hitTestBoxIndex(
                                change.position.x,
                                change.position.y,
                                boxes,
                                rect
                            )
                            if (moveHit >= 0) {
                                change.consume()
                                currentOnSelectBox(moveHit)
                            } else if (downHit >= 0) {
                                change.consume()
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
            val path = Path().apply {
                val (startX, startY) = ViewerTextSelectionGeometry.mapNormalizedPoint(box.points[0], rect)
                moveTo(startX, startY)
                for (p in 1 until box.points.size) {
                    val (px, py) = ViewerTextSelectionGeometry.mapNormalizedPoint(box.points[p], rect)
                    lineTo(px, py)
                }
                close()
            }
            drawPath(
                path = path,
                color = if (isSelected) primaryColor.copy(alpha = 0.36f) else Color.White.copy(alpha = 0.16f)
            )
            drawPath(
                path = path,
                color = if (isSelected) primaryColor else Color.White.copy(alpha = 0.65f),
                style = Stroke(width = if (isSelected) 2.dp.toPx() else 1.dp.toPx())
            )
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
    modifier: Modifier = Modifier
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
                    .height(38.dp)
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
                            text = if (boxCount > 0) "Select Text ($boxCount)" else "Select Text",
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
                    .height(40.dp)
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
                TextButton(
                    onClick = onCopyAll,
                    enabled = boxCount > 0,
                    modifier = Modifier.testTag("viewer_copy_all_text")
                ) {
                    Icon(
                        Icons.Default.SelectAll,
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
                IconButton(
                    onClick = onExitSelectionMode,
                    modifier = Modifier.size(32.dp).testTag("viewer_exit_text_selection")
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Done selecting text",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

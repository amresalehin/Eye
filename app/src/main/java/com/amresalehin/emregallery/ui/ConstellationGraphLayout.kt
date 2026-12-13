package com.amresalehin.emregallery.ui

import androidx.compose.ui.geometry.Offset
import com.amresalehin.emregallery.knowledge.KnowledgeNode
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

/** Presentation-only markers that may represent one node or a temporary cluster. */
internal data class ConstellationRenderItem(
    val members: List<KnowledgeNode>,
    /** Graph/canvas coordinates before pan and zoom. */
    val center: Offset
) {
    val isCluster: Boolean get() = members.size > 1
    val representative: KnowledgeNode get() = members.first()
}

/**
 * Groups nearby nodes by their screen-space cells. The resulting clusters are transient
 * visual aggregates; they never become persisted nodes and never replace real graph edges.
 */
internal fun buildConstellationRenderItems(
    nodes: List<KnowledgeNode>,
    positions: Map<String, Offset>,
    canvasWidth: Float,
    canvasHeight: Float,
    scale: Float,
    panOffset: Offset,
    cellSizePx: Float,
    viewportMarginPx: Float = 48f
): List<ConstellationRenderItem> {
    if (nodes.isEmpty() || positions.isEmpty() || canvasWidth <= 0f || canvasHeight <= 0f) {
        return emptyList()
    }
    val safeCellSize = cellSizePx.coerceAtLeast(24f)
    val cx = canvasWidth / 2f
    val cy = canvasHeight / 2f
    val cells = LinkedHashMap<Pair<Int, Int>, MutableList<Pair<KnowledgeNode, Offset>>>()

    for (node in nodes) {
        val base = positions[node.id] ?: continue
        val sx = (base.x - cx) * scale + cx + panOffset.x
        val sy = (base.y - cy) * scale + cy + panOffset.y
        if (sx < -viewportMarginPx || sx > canvasWidth + viewportMarginPx ||
            sy < -viewportMarginPx || sy > canvasHeight + viewportMarginPx
        ) continue
        val cell = floor(sx / safeCellSize).toInt() to floor(sy / safeCellSize).toInt()
        cells.getOrPut(cell) { ArrayList() }.add(node to base)
    }

    return cells.values.map { entries ->
        val members = entries.map { it.first }
        val center = Offset(
            x = entries.sumOf { it.second.x.toDouble() }.toFloat() / entries.size,
            y = entries.sumOf { it.second.y.toDouble() }.toFloat() / entries.size
        )
        ConstellationRenderItem(members, center)
    }
}

/**
 * Bounded deterministic collision relaxation, executed only when graph positions change,
 * never during pinch-zoom or pan. It prevents nodes from starting at the same location.
 */
internal fun resolveConstellationNodeCollisions(
    nodes: List<KnowledgeNode>,
    positions: Map<String, Offset>,
    canvasWidth: Float,
    canvasHeight: Float,
    minSeparationPx: Float = 54f,
    passes: Int = 28
): Map<String, Offset> {
    if (nodes.size < 2 || positions.size < 2 || canvasWidth <= 48f || canvasHeight <= 48f) return positions

    val result = LinkedHashMap(positions)
    val ids = nodes.mapNotNull { node -> if (result.containsKey(node.id)) node.id else null }
    if (ids.size < 2) return result

    val spacing = min(
        minSeparationPx,
        min(canvasWidth, canvasHeight) / (sqrt(ids.size.toFloat()) * 0.78f)
    ).coerceAtLeast(24f)
    repeat(passes.coerceIn(1, 48)) {
        var moved = false
        for (i in 0 until ids.size) {
            for (j in i + 1 until ids.size) {
                val firstId = ids[i]
                val secondId = ids[j]
                val first = result[firstId] ?: continue
                val second = result[secondId] ?: continue
                var dx = second.x - first.x
                var dy = second.y - first.y
                var distance = hypot(dx, dy)
                if (distance >= spacing) continue
                if (distance < 0.001f) {
                    dx = if ((i + j) % 2 == 0) 1f else -1f
                    dy = if ((i * 3 + j) % 2 == 0) 0.35f else -0.35f
                    distance = hypot(dx, dy)
                }
                val displacement = (spacing - distance) * 0.52f
                val ux = dx / distance
                val uy = dy / distance
                result[firstId] = Offset(
                    first.x - ux * displacement,
                    first.y - uy * displacement
                )
                result[secondId] = Offset(
                    second.x + ux * displacement,
                    second.y + uy * displacement
                )
                moved = true
            }
        }
        if (!moved) return result
    }
    return result
}

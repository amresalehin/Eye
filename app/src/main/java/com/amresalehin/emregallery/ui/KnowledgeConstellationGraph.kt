package com.amresalehin.emregallery.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.knowledge.KnowledgeEdge
import com.amresalehin.emregallery.knowledge.KnowledgeEvolutionEvent
import com.amresalehin.emregallery.knowledge.KnowledgeEvolutionType
import com.amresalehin.emregallery.knowledge.KnowledgeInsight
import com.amresalehin.emregallery.knowledge.KnowledgeInsightCategory
import com.amresalehin.emregallery.knowledge.KnowledgeMemoryDynamics
import com.amresalehin.emregallery.knowledge.KnowledgeNode
import com.amresalehin.emregallery.knowledge.KnowledgeNodeType
import com.amresalehin.emregallery.knowledge.KnowledgeRelationType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConstellationScreen(
    nodes: List<KnowledgeNode>,
    edges: List<KnowledgeEdge>,
    pageBackground: Color,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onNodeTap: (KnowledgeNode) -> Unit,
    onBack: () -> Unit
) {
    var selectedTypeFilter by remember { mutableStateOf<KnowledgeNodeType?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val visibleNodes = remember(nodes, selectedTypeFilter) {
        val filter = selectedTypeFilter
        if (filter == null) nodes else nodes.filter { it.type == filter }
    }
    val visibleNodeIds = remember(visibleNodes) { visibleNodes.mapTo(HashSet(visibleNodes.size)) { it.id } }
    val visibleEdges = remember(edges, visibleNodeIds, selectedTypeFilter) {
        buildVisibleConstellationEdges(
            allEdges = edges,
            visibleNodeIds = visibleNodeIds,
            includeTwoHopProjection = selectedTypeFilter != null
        )
    }

    val density = LocalDensity.current
    val tapRadiusPx = with(density) { 32.dp.toPx() }
    val labelTextSizePx = with(density) { 11.5.sp.toPx() }
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val labelColorArgb = MaterialTheme.colorScheme.onSurface.toArgb()

    val labelPaint = remember(labelColorArgb, labelTextSizePx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColorArgb
            textSize = labelTextSizePx
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
    }

    val nodeSalience = remember(visibleNodes) {
        val now = System.currentTimeMillis()
        visibleNodes.associate { it.id to KnowledgeMemoryDynamics.normalizedSalience(it.effectiveActivation(now)) }
    }
    val positions = remember(visibleNodes, visibleEdges, canvasSize) {
        computeConstellationPositions(
            visibleNodes,
            visibleEdges,
            canvasSize.width.toFloat(),
            canvasSize.height.toFloat()
        )
    }

    val typeFilters = remember {
        listOf(
            null to "All",
            KnowledgeNodeType.PERSON to "People",
            KnowledgeNodeType.PLACE to "Places",
            KnowledgeNodeType.CONCEPT to "Concepts",
            KnowledgeNodeType.EPISODE to "Chapters",
            KnowledgeNodeType.NOTE to "Notes"
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        if (visibleNodes.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No nodes",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(0.55f, 3.5f)
                            panOffset += pan
                        }
                    }
                    .pointerInput(visibleNodes, positions, scale, panOffset, canvasSize) {
                        detectTapGestures { tap ->
                            val cx = canvasSize.width / 2f
                            val cy = canvasSize.height / 2f
                            val graphX = (tap.x - cx - panOffset.x) / scale + cx
                            val graphY = (tap.y - cy - panOffset.y) / scale + cy
                            val hit = visibleNodes.minByOrNull { n ->
                                val p = positions[n.id] ?: Offset(-10_000f, -10_000f)
                                hypot(p.x - graphX, p.y - graphY)
                            }
                            if (hit != null) {
                                val p = positions[hit.id]
                                val threshold = tapRadiusPx / scale.coerceAtLeast(0.75f)
                                if (p != null && hypot(p.x - graphX, p.y - graphY) <= threshold) {
                                    onNodeTap(hit)
                                }
                            }
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f

                    fun toScreen(pt: Offset): Offset = Offset(
                        x = (pt.x - cx) * scale + cx + panOffset.x,
                        y = (pt.y - cy) * scale + cy + panOffset.y
                    )

                    // Draw associative edges first (projected 2-hop edges use a softer translucent style)
                    for (edge in visibleEdges) {
                        val p1 = positions[edge.sourceId] ?: continue
                        val p2 = positions[edge.targetId] ?: continue
                        val isProjected = edge.contextNote == PROJECTED_TWO_HOP_MARKER
                        val baseAlpha = (0.20f + (edge.weight / 8f).coerceAtMost(0.55f))
                        val alpha = if (isProjected) (baseAlpha * 0.65f).coerceIn(0.14f, 0.42f) else baseAlpha
                        val stroke = if (isProjected) {
                            (1.0f + edge.evidenceCount * 0.20f).coerceAtMost(2.2f)
                        } else {
                            (1.2f + edge.evidenceCount * 0.25f).coerceAtMost(3.2f)
                        }
                        drawLine(
                            color = (if (isProjected) primaryColor else outlineColor).copy(alpha = alpha),
                            start = toScreen(p1),
                            end = toScreen(p2),
                            strokeWidth = stroke
                        )
                    }

                    // Draw nodes with readable labels underneath
                    for (node in visibleNodes) {
                        val base = positions[node.id] ?: continue
                        val center = toScreen(base)
                        val salience = nodeSalience[node.id] ?: 0.5f
                        val radius = (10f + salience * 13f) * scale.coerceIn(0.75f, 1.6f)
                        val nodeColor = when (node.type) {
                            KnowledgeNodeType.PERSON -> primaryColor
                            KnowledgeNodeType.PLACE -> tertiaryColor
                            KnowledgeNodeType.EPISODE -> secondaryColor
                            KnowledgeNodeType.NOTE -> Color(0xFFD97706)
                            else -> primaryColor.copy(alpha = 0.80f)
                        }
                        drawCircle(
                            color = nodeColor.copy(alpha = 0.20f),
                            radius = radius + 6f,
                            center = center
                        )
                        drawCircle(
                            color = nodeColor,
                            radius = radius,
                            center = center
                        )

                        val label = if (node.label.length > 16) node.label.take(15) + "…" else node.label
                        drawContext.canvas.nativeCanvas.drawText(
                            label,
                            center.x,
                            center.y + radius + labelTextSizePx + 6f,
                            labelPaint
                        )
                    }
                }
            }
        }

        // Floating Top Bar + Type Filter Pills directly below it
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onBack,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.height(44.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    ) {
                        Text(
                            text = "Constellation",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Surface(
                    onClick = {
                        scale = 1f
                        panOffset = Offset.Zero
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Reset view",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Top Floating Type Filter Pills directly below the top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("constellation_filter_pills_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                typeFilters.forEach { (type, label) ->
                    val selected = selectedTypeFilter == type
                    Surface(
                        onClick = {
                            selectedTypeFilter = type
                            scale = 1f
                            panOffset = Offset.Zero
                        },
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.inverseSurface else cardBackground.copy(alpha = 0.94f),
                        border = if (selected) null else cardBorder,
                        shadowElevation = 4.dp
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun computeConstellationPositions(
    nodes: List<KnowledgeNode>,
    edges: List<KnowledgeEdge>,
    width: Float,
    height: Float
): Map<String, Offset> {
    if (nodes.isEmpty() || width <= 10f || height <= 10f) return emptyMap()
    val cx = width / 2f
    val cy = height / 2f
    if (nodes.size == 1) return mapOf(nodes.first().id to Offset(cx, cy))

    val padX = (width * 0.12f).coerceAtLeast(44f)
    val padY = (height * 0.20f).coerceAtLeast(132f)
    val usableW = (width - padX * 2f).coerceAtLeast(120f)
    val usableH = (height - padY * 2f).coerceAtLeast(120f)
    val n = nodes.size

    // Deterministic golden-angle initial placement so layout is stable across recompositions
    val xs = FloatArray(n)
    val ys = FloatArray(n)
    val idToIdx = HashMap<String, Int>(n)
    val goldenAngle = 2.399963229728653
    for (i in 0 until n) {
        idToIdx[nodes[i].id] = i
        if (i == 0) {
            xs[i] = cx
            ys[i] = cy
        } else {
            val frac = sqrt(i.toFloat() / n.toFloat())
            val angle = i * goldenAngle
            xs[i] = cx + (cos(angle) * usableW * 0.42f * frac).toFloat()
            ys[i] = cy + (sin(angle) * usableH * 0.42f * frac).toFloat()
        }
    }

    val edgePairs = edges.mapNotNull { e ->
        val u = idToIdx[e.sourceId] ?: return@mapNotNull null
        val v = idToIdx[e.targetId] ?: return@mapNotNull null
        if (u == v) null else Triple(u, v, (1f + e.weight * 0.25f).coerceAtMost(2.5f))
    }

    // Fruchterman-Reingold force-directed relaxation (65 iterations)
    val area = usableW * usableH
    val k = sqrt(area / n.toFloat()) * 0.85f
    val kSq = k * k
    val dxArr = FloatArray(n)
    val dyArr = FloatArray(n)
    var temp = minOf(usableW, usableH) * 0.16f
    val iterations = 65

    repeat(iterations) {
        dxArr.fill(0f)
        dyArr.fill(0f)

        // Repulsive forces between all node pairs
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val dx = xs[i] - xs[j]
                val dy = ys[i] - ys[j]
                val dist = hypot(dx, dy).coerceAtLeast(1f)
                val rep = kSq / dist
                val fx = (dx / dist) * rep
                val fy = (dy / dist) * rep
                dxArr[i] += fx
                dyArr[i] += fy
                dxArr[j] -= fx
                dyArr[j] -= fy
            }
        }

        // Attractive forces along graph edges
        for ((u, v, w) in edgePairs) {
            val dx = xs[u] - xs[v]
            val dy = ys[u] - ys[v]
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val att = ((dist * dist) / k) * (0.45f * w)
            val fx = (dx / dist) * att
            val fy = (dy / dist) * att
            dxArr[u] -= fx
            dyArr[u] -= fy
            dxArr[v] += fx
            dyArr[v] += fy
        }

        // Gentle gravity toward center so disconnected components stay framed
        for (i in 0 until n) {
            dxArr[i] += (cx - xs[i]) * 0.08f
            dyArr[i] += (cy - ys[i]) * 0.08f
            val disp = hypot(dxArr[i], dyArr[i]).coerceAtLeast(0.001f)
            val step = minOf(disp, temp)
            xs[i] = (xs[i] + (dxArr[i] / disp) * step).coerceIn(padX, width - padX)
            ys[i] = (ys[i] + (dyArr[i] / disp) * step).coerceIn(padY, height - padY)
        }
        temp *= 0.94f
    }

    val result = LinkedHashMap<String, Offset>(n)
    for (i in 0 until n) {
        result[nodes[i].id] = Offset(xs[i], ys[i])
    }
    return result
}



internal const val PROJECTED_TWO_HOP_MARKER = "__projected_2hop__"

/**
 * Returns direct edges between [visibleNodeIds], and when [includeTwoHopProjection] is true
 * (e.g., when filtering the constellation to a single node type such as Concepts or People),
 * projects 2-hop co-occurrence edges between visible nodes that share intermediate neighbors.
 */
internal fun buildVisibleConstellationEdges(
    allEdges: List<KnowledgeEdge>,
    visibleNodeIds: Set<String>,
    includeTwoHopProjection: Boolean,
    maxProjectedEdges: Int = 60
): List<KnowledgeEdge> {
    if (visibleNodeIds.isEmpty()) return emptyList()
    val directEdges = allEdges.filter { it.sourceId in visibleNodeIds && it.targetId in visibleNodeIds }
    if (!includeTwoHopProjection || visibleNodeIds.size < 2) return directEdges

    val directPairs = HashSet<Pair<String, String>>(directEdges.size * 2)
    for (e in directEdges) {
        val a = if (e.sourceId <= e.targetId) e.sourceId else e.targetId
        val b = if (e.sourceId <= e.targetId) e.targetId else e.sourceId
        directPairs.add(a to b)
    }

    val byBridge = HashMap<String, MutableList<Pair<String, Float>>>()
    for (e in allEdges) {
        val srcVis = e.sourceId in visibleNodeIds
        val dstVis = e.targetId in visibleNodeIds
        if (srcVis && !dstVis) {
            byBridge.getOrPut(e.targetId) { ArrayList() }.add(e.sourceId to e.weight)
        } else if (dstVis && !srcVis) {
            byBridge.getOrPut(e.sourceId) { ArrayList() }.add(e.targetId to e.weight)
        }
    }

    data class Acc(var sharedCount: Int = 0, var weightSum: Float = 0f)
    val pairScores = HashMap<Pair<String, String>, Acc>()
    for ((_, attached) in byBridge) {
        val unique = attached.groupBy({ it.first }, { it.second })
            .map { (id, ws) -> id to (ws.maxOrNull() ?: 1f) }
            .take(18)
        for (i in 0 until unique.size) {
            val (u, wu) = unique[i]
            for (j in i + 1 until unique.size) {
                val (v, wv) = unique[j]
                val pair = if (u <= v) u to v else v to u
                if (pair in directPairs) continue
                val acc = pairScores.getOrPut(pair) { Acc() }
                acc.sharedCount += 1
                acc.weightSum += minOf(wu, wv).coerceIn(0.4f, 4f)
            }
        }
    }

    if (pairScores.isEmpty()) return directEdges

    val projected = pairScores.entries
        .sortedWith(compareByDescending<Map.Entry<Pair<String, String>, Acc>> { it.value.sharedCount }.thenByDescending { it.value.weightSum })
        .take(maxProjectedEdges)
        .map { (pair, acc) ->
            KnowledgeEdge(
                sourceId = pair.first,
                targetId = pair.second,
                relationType = KnowledgeRelationType.CO_OCCURS_WITH,
                weight = (acc.weightSum * 0.65f).coerceIn(0.6f, 6f),
                confidence = 0.72f,
                evidenceCount = acc.sharedCount,
                contextNote = PROJECTED_TWO_HOP_MARKER
            )
        }

    return directEdges + projected
}

package com.amresalehin.emregallery.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import com.amresalehin.emregallery.data.CustomMapPlace
import com.amresalehin.emregallery.data.CustomPlaceShape
import com.amresalehin.emregallery.data.PlaceVertex
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import kotlin.math.hypot

/**
 * Interactive screen-pixel vertex handle overlay for editing Box and Polygon custom places.
 *
 * - Draws constant-size screen-pixel vertex handles (never bloating to km-scale on zoom out).
 * - Supports dragging any vertex handle directly on the map.
 * - For polygons, draws midpoint "+" handles to insert a new vertex on any edge, and supports
 *   long-pressing any vertex handle to delete that vertex.
 */
class InteractiveVertexHandlesOverlay(
    private val density: Float,
    private val shape: CustomPlaceShape,
    private val vertices: List<PlaceVertex>,
    private val onDragStart: () -> Unit,
    private val onDragMove: (index: Int, newVertex: PlaceVertex) -> Unit,
    private val onDragEnd: () -> Unit,
    private val onInsertMidpoint: (afterIndex: Int, newVertex: PlaceVertex) -> Unit,
    private val onDeleteVertex: (index: Int) -> Unit
) : Overlay() {

    private val handleRadiusPx = 9.5f * density
    private val hitSlopPx = 24f * density
    private val midpointRadiusPx = 6f * density
    private val midpointHitSlopPx = 18f * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(245, 33, 150, 243)
        style = Paint.Style.FILL
    }
    private val draggingFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(255, 25, 118, 210)
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val midpointFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 255, 255)
        style = Paint.Style.FILL
    }
    private val midpointStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 33, 150, 243)
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
    }

    private var draggingIndex: Int = -1
    private val reusablePoint = Point()
    private val reusablePointB = Point()

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow || vertices.isEmpty()) return
        val proj = mapView.projection ?: return

        // Draw polygon edge midpoint insert handles first (behind primary vertices)
        if (shape == CustomPlaceShape.POLYGON && vertices.size >= 3) {
            for (i in vertices.indices) {
                val a = vertices[i]
                val b = vertices[(i + 1) % vertices.size]
                proj.toPixels(GeoPoint(a.latitude, a.longitude), reusablePoint)
                proj.toPixels(GeoPoint(b.latitude, b.longitude), reusablePointB)
                val distPx = hypot(
                    (reusablePointB.x - reusablePoint.x).toDouble(),
                    (reusablePointB.y - reusablePoint.y).toDouble()
                )
                if (distPx < 44.0 * density) continue
                val mx = 0.5f * (reusablePoint.x + reusablePointB.x)
                val my = 0.5f * (reusablePoint.y + reusablePointB.y)
                canvas.drawCircle(mx, my, midpointRadiusPx, midpointFillPaint)
                canvas.drawCircle(mx, my, midpointRadiusPx, midpointStrokePaint)
            }
        }

        // Draw primary vertex handles in constant screen pixels
        vertices.forEachIndexed { idx, v ->
            proj.toPixels(GeoPoint(v.latitude, v.longitude), reusablePoint)
            val cx = reusablePoint.x.toFloat()
            val cy = reusablePoint.y.toFloat()
            val r = if (idx == draggingIndex) handleRadiusPx * 1.25f else handleRadiusPx
            canvas.drawCircle(cx, cy + 1.5f * density, r + 1f * density, shadowPaint)
            canvas.drawCircle(cx, cy, r, if (idx == draggingIndex) draggingFillPaint else fillPaint)
            canvas.drawCircle(cx, cy, r, strokePaint)
        }
    }

    private fun findNearestVertexIndex(mapView: MapView, x: Float, y: Float): Int {
        val proj = mapView.projection ?: return -1
        var bestIdx = -1
        var bestDist = hitSlopPx.toDouble()
        vertices.forEachIndexed { idx, v ->
            proj.toPixels(GeoPoint(v.latitude, v.longitude), reusablePoint)
            val d = hypot((reusablePoint.x - x).toDouble(), (reusablePoint.y - y).toDouble())
            if (d <= bestDist) {
                bestDist = d
                bestIdx = idx
            }
        }
        return bestIdx
    }

    private fun findNearestMidpoint(mapView: MapView, x: Float, y: Float): Pair<Int, PlaceVertex>? {
        if (shape != CustomPlaceShape.POLYGON || vertices.size < 3) return null
        val proj = mapView.projection ?: return null
        var bestIdx = -1
        var bestDist = midpointHitSlopPx.toDouble()
        var bestPoint: PlaceVertex? = null
        for (i in vertices.indices) {
            val a = vertices[i]
            val b = vertices[(i + 1) % vertices.size]
            proj.toPixels(GeoPoint(a.latitude, a.longitude), reusablePoint)
            proj.toPixels(GeoPoint(b.latitude, b.longitude), reusablePointB)
            val mx = 0.5f * (reusablePoint.x + reusablePointB.x)
            val my = 0.5f * (reusablePoint.y + reusablePointB.y)
            val d = hypot((mx - x).toDouble(), (my - y).toDouble())
            if (d <= bestDist) {
                bestDist = d
                bestIdx = i
                val midGeo = proj.fromPixels(mx.toInt(), my.toInt())
                bestPoint = PlaceVertex(
                    midGeo.latitude.coerceIn(-85.0511, 85.0511),
                    CustomMapPlace.normalizeLongitude(midGeo.longitude)
                )
            }
        }
        return if (bestIdx >= 0 && bestPoint != null) bestIdx to bestPoint else null
    }

    override fun onTouchEvent(event: MotionEvent, mapView: MapView): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val idx = findNearestVertexIndex(mapView, event.x, event.y)
                if (idx >= 0) {
                    draggingIndex = idx
                    onDragStart()
                    mapView.parent?.requestDisallowInterceptTouchEvent(true)
                    mapView.invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingIndex >= 0) {
                    val geo = mapView.projection.fromPixels(event.x.toInt(), event.y.toInt())
                    val pt = PlaceVertex(
                        geo.latitude.coerceIn(-85.0511, 85.0511),
                        CustomMapPlace.normalizeLongitude(geo.longitude)
                    )
                    onDragMove(draggingIndex, pt)
                    mapView.invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingIndex >= 0) {
                    draggingIndex = -1
                    mapView.parent?.requestDisallowInterceptTouchEvent(false)
                    onDragEnd()
                    mapView.invalidate()
                    return true
                }
            }
        }
        return false
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        // Check midpoint insert handle tap
        val mid = findNearestMidpoint(mapView, e.x, e.y)
        if (mid != null) {
            onInsertMidpoint(mid.first, mid.second)
            return true
        }
        return false
    }

    override fun onLongPress(e: MotionEvent, mapView: MapView): Boolean {
        val idx = findNearestVertexIndex(mapView, e.x, e.y)
        if (idx >= 0) {
            draggingIndex = -1
            onDeleteVertex(idx)
            return true
        }
        return false
    }
}

/**
 * Draws screen-pixel pill labels ("Name · Count") at each saved custom place's interior labelPoint
 * and supports tapping a label to focus/open that place.
 */
class CustomPlaceLabelsOverlay(
    private val density: Float,
    private val items: List<MapPlaceItem>,
    private val focusedPlaceId: String?,
    private val interactive: Boolean,
    private val onTapPlace: (CustomMapPlace) -> Unit
) : Overlay() {

    private data class DrawnLabel(val rect: RectF, val place: CustomMapPlace)

    private val drawnLabels = ArrayList<DrawnLabel>()
    private val reusablePoint = Point()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(228, 255, 255, 255)
        style = Paint.Style.FILL
    }
    private val focusedBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(242, 25, 118, 210)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 33, 150, 243)
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 22, 32, 46)
        textSize = 11.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val focusedTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        drawnLabels.clear()
        val proj = mapView.projection ?: return
        val padH = 8f * density
        val padV = 4f * density
        val corner = 12f * density

        // Draw non-focused labels first, then focused label on top
        val ordered = items.sortedBy { it.customPlace?.id == focusedPlaceId }
        for (item in ordered) {
            val place = item.customPlace ?: continue
            val pt = place.labelPoint()
            proj.toPixels(GeoPoint(pt.latitude, pt.longitude), reusablePoint)
            if (reusablePoint.x < -120 || reusablePoint.x > mapView.width + 120 ||
                reusablePoint.y < -60 || reusablePoint.y > mapView.height + 60
            ) {
                continue
            }
            val isFocused = place.id == focusedPlaceId
            val labelText = if (item.count > 0) "${place.name} · ${item.count}" else place.name
            val tp = if (isFocused) focusedTextPaint else textPaint
            val textWidth = tp.measureText(labelText)
            val fm = tp.fontMetrics
            val textHeight = fm.descent - fm.ascent

            val left = reusablePoint.x - textWidth * 0.5f - padH
            val top = reusablePoint.y - textHeight * 0.5f - padV
            val right = reusablePoint.x + textWidth * 0.5f + padH
            val bottom = reusablePoint.y + textHeight * 0.5f + padV
            val rect = RectF(left, top, right, bottom)

            // Skip overlapping non-focused labels to keep map legible
            if (!isFocused && drawnLabels.any { RectF.intersects(it.rect, rect) }) continue

            canvas.drawRoundRect(rect, corner, corner, if (isFocused) focusedBgPaint else bgPaint)
            if (!isFocused) {
                canvas.drawRoundRect(rect, corner, corner, borderPaint)
            }
            val baseline = rect.centerY() - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(labelText, rect.left + padH, baseline, tp)
            drawnLabels.add(DrawnLabel(rect, place))
        }
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        if (!interactive) return false
        for (entry in drawnLabels.asReversed()) {
            if (entry.rect.contains(e.x, e.y)) {
                onTapPlace(entry.place)
                return true
            }
        }
        return false
    }
}

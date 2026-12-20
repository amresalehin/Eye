package com.amresalehin.emregallery.ocr

import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/**
 * Normalized 2D coordinate in oriented image space ([0f, 1f] along width and height).
 */
data class OcrPoint(
    val x: Float,
    val y: Float
)

/**
 * Spatial bounding polygon for a recognized text line or word.
 * [points] stores ordered corner vertices (typically 4 corners: top-left, top-right,
 * bottom-right, bottom-left) normalized to [0f, 1f] of the upright image dimensions.
 */
data class OcrTextBox(
    val text: String,
    val points: List<OcrPoint>,
    val confidence: Float = 1f
) {
    val isValid: Boolean
        get() {
            if (text.isBlank() || points.size < 3) return false
            if (points.any { !it.x.isFinite() || !it.y.isFinite() }) return false
            // Shoelace formula: reject degenerate zero-area/collinear polygons.
            var twiceArea = 0f
            var j = points.lastIndex
            for (i in points.indices) {
                twiceArea += (points[j].x + points[i].x) * (points[j].y - points[i].y)
                j = i
            }
            return abs(twiceArea) > 1e-6f
        }
}

/**
 * Compact JSON serializer for persisting [OcrTextBox] polygons in SQLite.
 */
object OcrTextBoxCodec {
    private const val KEY_TEXT = "t"
    private const val KEY_CONFIDENCE = "c"
    private const val KEY_POINTS = "p"

    fun encode(boxes: List<OcrTextBox>): String? {
        val validBoxes = boxes.filter { it.isValid }
        if (validBoxes.isEmpty()) return null
        val root = JSONArray()
        for (box in validBoxes) {
            val pointsArray = JSONArray()
            for (point in box.points) {
                if (!point.x.isFinite() || !point.y.isFinite()) continue
                val pair = JSONArray()
                pair.put(point.x.coerceIn(0f, 1f).toDouble())
                pair.put(point.y.coerceIn(0f, 1f).toDouble())
                pointsArray.put(pair)
            }
            if (pointsArray.length() < 3) continue
            val obj = JSONObject()
            obj.put(KEY_TEXT, box.text)
            obj.put(KEY_CONFIDENCE, box.confidence.takeIf { it.isFinite() }?.coerceIn(0f, 1f)?.toDouble() ?: 0.0)
            obj.put(KEY_POINTS, pointsArray)
            root.put(obj)
        }
        return if (root.length() == 0) null else root.toString()
    }

    fun decode(raw: String?): List<OcrTextBox> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = JSONArray(raw)
            buildList(root.length()) {
                for (index in 0 until root.length()) {
                    val obj = root.optJSONObject(index) ?: continue
                    if (obj.isNull(KEY_TEXT)) continue
                    val text = obj.optString(KEY_TEXT, "")
                    if (text.isBlank()) continue
                    val pointsArray = obj.optJSONArray(KEY_POINTS) ?: continue
                    val points = buildList(pointsArray.length()) {
                        for (pIdx in 0 until pointsArray.length()) {
                            val pair = pointsArray.optJSONArray(pIdx) ?: continue
                            if (pair.length() < 2) continue
                            val x = pair.optDouble(0, Double.NaN).toFloat()
                            val y = pair.optDouble(1, Double.NaN).toFloat()
                            if (x.isFinite() && y.isFinite()) {
                                add(OcrPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f)))
                            }
                        }
                    }
                    if (points.size < 3) continue
                    val confidence = obj.optDouble(KEY_CONFIDENCE, 0.0).toFloat()
                        .takeIf { it.isFinite() }
                        ?.coerceIn(0f, 1f)
                        ?: 0f
                    val decoded = OcrTextBox(text = text, points = points, confidence = confidence)
                    if (decoded.isValid) add(decoded)
                }
            }
        }.getOrDefault(emptyList())
    }
}

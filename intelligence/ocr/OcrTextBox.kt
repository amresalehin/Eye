package com.amresalehin.emregallery.intelligence.ocr

import kotlin.math.abs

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
 * Compact, JVM-compatible JSON serializer for persisting [OcrTextBox] polygons in SQLite.
 * Preserves the exact wire format: `[{"t":"...","c":0.9,"p":[[x,y],...]}]` without relying
 * on Android's `org.json` framework stubs during local JVM unit tests.
 */
object OcrTextBoxCodec {
    private const val KEY_TEXT = "t"
    private const val KEY_CONFIDENCE = "c"
    private const val KEY_POINTS = "p"

    fun encode(boxes: List<OcrTextBox>): String? {
        val validBoxes = boxes.filter { it.isValid }
        if (validBoxes.isEmpty()) return null

        val sb = StringBuilder(validBoxes.size * 64)
        sb.append('[')
        var written = 0
        for (box in validBoxes) {
            val cleanPoints = box.points.filter { it.x.isFinite() && it.y.isFinite() }
            if (cleanPoints.size < 3) continue

            if (written > 0) sb.append(',')
            sb.append('{')
            sb.append('"').append(KEY_TEXT).append("\":")
            appendJsonString(sb, box.text)
            sb.append(",\"").append(KEY_CONFIDENCE).append("\":")
            val conf = box.confidence.takeIf { it.isFinite() }?.coerceIn(0f, 1f)?.toDouble() ?: 0.0
            sb.append(conf)
            sb.append(",\"").append(KEY_POINTS).append("\":[")
            for (i in cleanPoints.indices) {
                if (i > 0) sb.append(',')
                val pt = cleanPoints[i]
                sb.append('[')
                sb.append(pt.x.coerceIn(0f, 1f).toDouble())
                sb.append(',')
                sb.append(pt.y.coerceIn(0f, 1f).toDouble())
                sb.append(']')
            }
            sb.append("]}")
            written++
        }
        if (written == 0) return null
        sb.append(']')
        return sb.toString()
    }

    fun decode(raw: String?): List<OcrTextBox> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val parsed = MiniJsonParser(raw).parseValue() as? List<*> ?: return emptyList()
            buildList(parsed.size) {
                for (entry in parsed) {
                    val obj = entry as? Map<*, *> ?: continue
                    val rawText = obj[KEY_TEXT] as? String ?: continue
                    if (rawText.isBlank()) continue
                    val rawPoints = obj[KEY_POINTS] as? List<*> ?: continue
                    val points = buildList(rawPoints.size) {
                        for (ptAny in rawPoints) {
                            val pair = ptAny as? List<*> ?: continue
                            if (pair.size < 2) continue
                            val x = (pair[0] as? Number)?.toFloat() ?: continue
                            val y = (pair[1] as? Number)?.toFloat() ?: continue
                            if (x.isFinite() && y.isFinite()) {
                                add(OcrPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f)))
                            }
                        }
                    }
                    if (points.size < 3) continue
                    val confidence = ((obj[KEY_CONFIDENCE] as? Number)?.toFloat() ?: 0f)
                        .takeIf { it.isFinite() }
                        ?.coerceIn(0f, 1f)
                        ?: 0f
                    val decoded = OcrTextBox(text = rawText, points = points, confidence = confidence)
                    if (decoded.isValid) add(decoded)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun appendJsonString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (i in value.indices) {
            when (val ch = value[i]) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u")
                        val hex = ch.code.toString(16)
                        for (pad in hex.length until 4) sb.append('0')
                        sb.append(hex)
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    /**
     * Minimal RFC 8259 JSON parser supporting arrays, objects, strings (with escapes),
     * numbers, booleans, and null so [OcrTextBoxCodec] works identically on Android and JVM.
     */
    private class MiniJsonParser(private val input: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= input.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val ch = input[pos]) {
                '[' -> parseArray()
                '{' -> parseObject()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected character '$ch' at $pos")
            }
        }

        private fun parseArray(): List<Any?> {
            pos++ // skip '['
            val result = ArrayList<Any?>()
            skipWhitespace()
            if (pos < input.length && input[pos] == ']') {
                pos++
                return result
            }
            while (true) {
                result.add(parseValue())
                skipWhitespace()
                if (pos >= input.length) throw IllegalArgumentException("Unterminated array")
                when (input[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return result
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // skip '{'
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (pos < input.length && input[pos] == '}') {
                pos++
                return result
            }
            while (true) {
                skipWhitespace()
                if (pos >= input.length || input[pos] != '"') {
                    throw IllegalArgumentException("Expected string key at $pos")
                }
                val key = parseString()
                skipWhitespace()
                if (pos >= input.length || input[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' at $pos")
                }
                pos++ // skip ':'
                result[key] = parseValue()
                skipWhitespace()
                if (pos >= input.length) throw IllegalArgumentException("Unterminated object")
                when (input[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return result
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // skip opening '"'
            val sb = StringBuilder()
            while (pos < input.length) {
                val ch = input[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= input.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = input[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > input.length) throw IllegalArgumentException("Incomplete unicode escape")
                                val code = input.substring(pos, pos + 4).toInt(16)
                                pos += 4
                                sb.append(code.toChar())
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseNumber(): Double {
            val start = pos
            if (input[pos] == '-') pos++
            while (pos < input.length && input[pos] in '0'..'9') pos++
            if (pos < input.length && input[pos] == '.') {
                pos++
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
                pos++
                if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) pos++
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            return input.substring(start, pos).toDouble()
        }

        private fun parseLiteral(expected: String, value: Any?): Any? {
            if (!input.startsWith(expected, pos)) {
                throw IllegalArgumentException("Expected '$expected' at $pos")
            }
            pos += expected.length
            return value
        }

        private fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }
    }
}

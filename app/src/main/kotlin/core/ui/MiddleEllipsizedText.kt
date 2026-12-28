package com.amresalehin.emregallery.core.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import java.text.BreakIterator
import java.util.Locale

/**
 * Single-line text with middle ellipsis that avoids [BoxWithConstraints] / [SubcomposeLayout]
 * inside lazy lists. Short headers that fit on one line render in a single plain [Text] pass
 * with zero [TextMeasurer] work; middle-ellipsis measurement runs only if [onTextLayout]
 * reports an actual width overflow.
 */
@Composable
internal fun MiddleEllipsizedText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null
) {
    var overflowWidthPx by remember(text, style, fontWeight) { mutableIntStateOf(0) }
    val displayText = if (overflowWidthPx <= 0) {
        text
    } else {
        val textMeasurer = rememberTextMeasurer()
        val measuredStyle = remember(style, fontWeight) {
            if (fontWeight == null) style else style.copy(fontWeight = fontWeight)
        }
        remember(text, overflowWidthPx, measuredStyle) {
            middleEllipsizeToWidth(
                text = text,
                maxWidthPx = overflowWidthPx,
                style = measuredStyle,
                textMeasurer = textMeasurer
            )
        }
    }

    Text(
        text = displayText,
        style = style,
        fontWeight = fontWeight,
        color = color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        onTextLayout = { layoutResult ->
            if (
                overflowWidthPx == 0 &&
                layoutResult.didOverflowWidth &&
                layoutResult.size.width > 0
            ) {
                overflowWidthPx = layoutResult.size.width
            }
        },
        modifier = modifier.semantics { contentDescription = text }
    )
}

private val middleEllipsisCache = android.util.LruCache<String, String>(256)

private fun middleEllipsizeToWidth(
    text: String,
    maxWidthPx: Int,
    style: TextStyle,
    textMeasurer: TextMeasurer
): String {
    if (text.isEmpty() || maxWidthPx <= 0 || maxWidthPx == Constraints.Infinity) return text
    val cacheKey = "$text|$maxWidthPx|${style.fontSize.value}|${style.fontWeight?.weight ?: 0}"
    middleEllipsisCache.get(cacheKey)?.let { return it }

    fun fits(candidate: String): Boolean =
        textMeasurer.measure(
            text = AnnotatedString(candidate),
            style = style,
            maxLines = 1,
            softWrap = false
        ).size.width <= maxWidthPx

    if (fits(text)) return text

    val clusters = splitIntoGraphemeClusters(text)
    val ellipsis = "…"
    if (!fits(ellipsis)) return ""

    var low = 0
    var high = clusters.size
    while (low < high) {
        val keptCount = (low + high + 1) / 2
        val prefixCount = (keptCount + 1) / 2
        val suffixCount = keptCount / 2
        val candidate = buildString {
            append(clusters.take(prefixCount).joinToString(separator = ""))
            append(ellipsis)
            if (suffixCount > 0) {
                append(clusters.takeLast(suffixCount).joinToString(separator = ""))
            }
        }
        if (fits(candidate)) low = keptCount else high = keptCount - 1
    }

    val prefixCount = (low + 1) / 2
    val suffixCount = low / 2
    val result = buildString {
        append(clusters.take(prefixCount).joinToString(separator = ""))
        append(ellipsis)
        if (suffixCount > 0) {
            append(clusters.takeLast(suffixCount).joinToString(separator = ""))
        }
    }
    middleEllipsisCache.put(cacheKey, result)
    return result
}

private fun splitIntoGraphemeClusters(text: String): List<String> {
    val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
    iterator.setText(text)
    val clusters = ArrayList<String>()
    var start = iterator.first()
    var end = iterator.next()
    while (end != BreakIterator.DONE) {
        clusters += text.substring(start, end)
        start = end
        end = iterator.next()
    }
    return clusters
}

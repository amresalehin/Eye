package com.amresalehin.emregallery.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import java.text.BreakIterator
import java.util.Locale

@Composable
internal fun MiddleEllipsizedText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null
) {
    BoxWithConstraints(modifier) {
        val textMeasurer = rememberTextMeasurer()
        val measuredStyle = remember(style, fontWeight) {
            if (fontWeight == null) style else style.copy(fontWeight = fontWeight)
        }
        val displayText = remember(text, constraints.maxWidth, measuredStyle) {
            middleEllipsizeToWidth(
                text = text,
                maxWidthPx = constraints.maxWidth,
                style = measuredStyle,
                textMeasurer = textMeasurer
            )
        }

        Text(
            text = displayText,
            style = style,
            fontWeight = fontWeight,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = text }
        )
    }
}

private fun middleEllipsizeToWidth(
    text: String,
    maxWidthPx: Int,
    style: TextStyle,
    textMeasurer: TextMeasurer
): String {
    if (text.isEmpty() || maxWidthPx <= 0 || maxWidthPx == Constraints.Infinity) return text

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
    return buildString {
        append(clusters.take(prefixCount).joinToString(separator = ""))
        append(ellipsis)
        if (suffixCount > 0) {
            append(clusters.takeLast(suffixCount).joinToString(separator = ""))
        }
    }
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

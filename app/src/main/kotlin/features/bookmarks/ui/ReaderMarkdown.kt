package com.amresalehin.emre.bookmarks

import android.content.Context
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import coil.request.ImageRequest
import com.amresalehin.emre.core.network.OkHttpDownloader
import java.io.File
import java.util.Locale

internal sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Code(val language: String, val code: String) : MdBlock
    data class Image(val alt: String, val source: String, val linkUrl: String? = null) : MdBlock
    data class Quote(val text: String, val highlightColor: String? = null, val note: String? = null) : MdBlock
    data class Bullet(val indent: Int, val marker: String, val text: String) : MdBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock
    data object Divider : MdBlock
}

internal data class ReaderPalette(
    val background: Color,
    val surface: Color,
    val onBackground: Color,
    val secondaryText: Color,
    val codeBg: Color,
    val divider: Color
)

internal fun highlightBarAlpha(name: String?): Float = when (name?.lowercase(Locale.ROOT)) {
    "yellow" -> 0.42f
    "green" -> 0.62f
    "blue" -> 0.82f
    "pink" -> 1.00f
    else -> 0.35f
}

internal fun highlightFillAlpha(name: String?): Float = when (name?.lowercase(Locale.ROOT)) {
    "yellow" -> 0.06f
    "green" -> 0.09f
    "blue" -> 0.13f
    "pink" -> 0.04f
    else -> 0.05f
}

private val LINKED_IMAGE_BLOCK_REGEX = Regex("""^\[!\[([^\]\n]*)]\(((?:[^)\s]|\([^)\s]*\))+)\)]\((https?://[^)\s]+)\)$""")
private val IMAGE_BLOCK_REGEX = Regex("""^!\[([^\]\n]*)]\(((?:[^)\s]|\([^)\s]*\))+)\)$""")
private val EMBEDDED_IMAGE_REGEX = Regex("""\[!\[([^\]\n]*)]\(((?:[^)\s]|\([^)\s]*\))+)\)]\((https?://[^)\s]+)\)|!\[([^\]\n]*)]\(((?:[^)\s]|\([^)\s]*\))+)\)""")
private val ORDERED_LIST_REGEX = Regex("""^(\s*)(\d+\.)\s+(.*)$""")
private val UNORDERED_LIST_REGEX = Regex("""^(\s*)[-*+]\s+(.*)$""")
private val INLINE_TOKEN_REGEX = Regex(
    """\[([^\]]+)]\((https?://[^)\s]+)\)|\*\*([^*]+)\*\*|~~([^~]+)~~|==([^=]+)==|`([^`]+)`|\*([^*]+)\*"""
)

internal data class BookmarkVisualMedia(
    val source: String,
    val viewerUri: String,
    val label: String,
    val isScreenshot: Boolean = false
)

internal fun normalizeBookmarkMediaUri(source: String): String {
    val clean = source.trim()
    return when {
        clean.startsWith("http://", ignoreCase = true) ||
            clean.startsWith("https://", ignoreCase = true) ||
            clean.startsWith("file://", ignoreCase = true) ||
            clean.startsWith("content://", ignoreCase = true) -> clean
        clean.startsWith("/") -> Uri.fromFile(File(clean)).toString()
        else -> clean
    }
}

internal fun extractBookmarkVisualMedia(
    clip: WebClipRecord,
    bodyMarkdown: String,
    liveThumbnailOverride: String? = null
): List<BookmarkVisualMedia> {
    val result = mutableListOf<BookmarkVisualMedia>()
    val seen = LinkedHashSet<String>()

    fun addSource(rawSource: String?, label: String, isScreenshot: Boolean = false) {
        val clean = rawSource?.trim()?.takeIf { it.isNotBlank() } ?: return
        if (clean.startsWith("data:", ignoreCase = true)) return
        if (clean.startsWith("/")) {
            val file = File(clean)
            if (!file.exists() || file.length() <= 0L) return
        }
        val normalized = normalizeBookmarkMediaUri(clean)
        val dedupKey = normalized.lowercase(Locale.ROOT)
        if (!seen.add(dedupKey)) return
        result += BookmarkVisualMedia(
            source = clean,
            viewerUri = normalized,
            label = label,
            isScreenshot = isScreenshot
        )
    }

    val thumb = (liveThumbnailOverride ?: clip.thumbnailUrl)?.trim()
    if (!thumb.isNullOrBlank()) {
        val isShot = thumb.contains("thumb_screenshot_", ignoreCase = true)
        addSource(
            rawSource = thumb,
            label = "",
            isScreenshot = isShot
        )
    }

    if (bodyMarkdown.isNotBlank()) {
        val blocks = parseMarkdownBlocks(bodyMarkdown)
        var imageIdx = 1
        for (block in blocks) {
            if (block is MdBlock.Image) {
                val caption = block.alt.trim().takeIf { it.isNotBlank() && !it.equals("image", ignoreCase = true) }
                    ?: "Image $imageIdx"
                addSource(block.source, caption, isScreenshot = false)
                imageIdx++
            }
        }
    }

    return result
}

internal fun buildReaderImageRequest(
    context: Context,
    source: String,
    refererUrl: String?
): ImageRequest {
    val clean = source.trim()
    val model: Any = if (clean.startsWith("/")) File(clean) else clean
    val builder = ImageRequest.Builder(context)
        .data(model)
        .crossfade(true)
    if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
        builder.addHeader("User-Agent", OkHttpDownloader.DEFAULT_USER_AGENT)
        refererUrl?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }?.let {
            builder.addHeader("Referer", it)
        }
    }
    return builder.build()
}

private fun matchStandaloneImageBlock(trimmed: String): MdBlock.Image? {
    val linked = LINKED_IMAGE_BLOCK_REGEX.find(trimmed)
    if (linked != null) {
        return MdBlock.Image(
            alt = linked.groupValues[1],
            source = linked.groupValues[2],
            linkUrl = linked.groupValues[3]
        )
    }
    val plain = IMAGE_BLOCK_REGEX.find(trimmed)
    if (plain != null) {
        return MdBlock.Image(
            alt = plain.groupValues[1],
            source = plain.groupValues[2]
        )
    }
    return null
}

private fun emitParagraphWithEmbeddedImages(text: String, blocks: MutableList<MdBlock>) {
    val matches = EMBEDDED_IMAGE_REGEX.findAll(text).toList()
    if (matches.isEmpty()) {
        blocks.add(MdBlock.Paragraph(text))
        return
    }
    var cursor = 0
    for (m in matches) {
        if (m.range.first > cursor) {
            val before = text.substring(cursor, m.range.first).trim()
            if (before.isNotEmpty()) blocks.add(MdBlock.Paragraph(before))
        }
        if (m.groupValues[2].isNotEmpty()) {
            blocks.add(MdBlock.Image(m.groupValues[1], m.groupValues[2], m.groupValues[3]))
        } else {
            blocks.add(MdBlock.Image(m.groupValues[4], m.groupValues[5]))
        }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) {
        val after = text.substring(cursor).trim()
        if (after.isNotEmpty()) blocks.add(MdBlock.Paragraph(after))
    }
}

internal fun parseMarkdownBlocks(markdown: String): List<MdBlock> {
    val lines = markdown.replace("\r\n", "\n").lines()
    val blocks = ArrayList<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            i++
            continue
        }
        // Fenced code block
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = ArrayList<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines.add(lines[i])
                i++
            }
            if (i < lines.size) i++
            if (codeLines.isNotEmpty()) {
                blocks.add(MdBlock.Code(lang, codeLines.joinToString("\n")))
            }
            continue
        }
        // Horizontal rule
        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            blocks.add(MdBlock.Divider)
            i++
            continue
        }
        // Heading
        val headingMatch = Regex("""^(#{1,6})\s+(.*)$""").find(trimmed)
        if (headingMatch != null) {
            blocks.add(MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim()))
            i++
            continue
        }
        // Standalone or linked image
        val imgBlock = matchStandaloneImageBlock(trimmed)
        if (imgBlock != null) {
            blocks.add(imgBlock)
            i++
            continue
        }
        // GFM Table
        if (trimmed.startsWith("|") && trimmed.endsWith("|") &&
            i + 1 < lines.size && lines[i + 1].trim().matches(Regex("""^\|[\s:|-]+\|$"""))
        ) {
            val headers = parseTableRow(trimmed)
            i += 2
            val rows = ArrayList<List<String>>()
            while (i < lines.size && lines[i].trim().startsWith("|") && lines[i].trim().endsWith("|")) {
                rows.add(parseTableRow(lines[i].trim()))
                i++
            }
            if (headers.isNotEmpty()) {
                blocks.add(MdBlock.Table(headers, rows))
            }
            continue
        }
        // Blockquote / Highlight
        if (trimmed.startsWith("> ")) {
            var content = trimmed.removePrefix("> ").trim()
            var hlColor: String? = null
            val colorMatch = Regex("""^\[!(yellow|green|blue|pink)]\s*(.*)$""", RegexOption.IGNORE_CASE).find(content)
            if (colorMatch != null) {
                hlColor = colorMatch.groupValues[1].lowercase(Locale.ROOT)
                content = colorMatch.groupValues[2].trim()
            } else if (content.startsWith("==") && content.endsWith("==")) {
                hlColor = "yellow"
            }
            val cleanQuote = content.removeSurrounding("==").trim()
            var note: String? = null
            if (i + 1 < lines.size && lines[i + 1].trim().startsWith("> Note:", ignoreCase = true)) {
                note = lines[i + 1].trim().substringAfter(":").trim()
                i++
            }
            blocks.add(MdBlock.Quote(cleanQuote, hlColor, note))
            i++
            continue
        }
        // Lists
        val olMatch = ORDERED_LIST_REGEX.find(raw)
        if (olMatch != null) {
            val indent = olMatch.groupValues[1].length / 2
            blocks.add(MdBlock.Bullet(indent, olMatch.groupValues[2], olMatch.groupValues[3].trim()))
            i++
            continue
        }
        val ulMatch = UNORDERED_LIST_REGEX.find(raw)
        if (ulMatch != null) {
            val indent = ulMatch.groupValues[1].length / 2
            blocks.add(MdBlock.Bullet(indent, "•", ulMatch.groupValues[2].trim()))
            i++
            continue
        }
        // Paragraph (group consecutive plain lines)
        val para = StringBuilder(trimmed)
        i++
        while (i < lines.size) {
            val next = lines[i].trim()
            if (next.isEmpty() || next.startsWith("#") || next.startsWith("> ") ||
                next.startsWith("```") || next.startsWith("|") ||
                matchStandaloneImageBlock(next) != null ||
                UNORDERED_LIST_REGEX.matches(lines[i]) ||
                ORDERED_LIST_REGEX.matches(lines[i])
            ) {
                break
            }
            para.append(' ').append(next)
            i++
        }
        emitParagraphWithEmbeddedImages(para.toString(), blocks)
    }
    return blocks
}

private fun parseTableRow(line: String): List<String> =
    line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

internal fun buildInlineMarkdown(
    raw: String,
    palette: ReaderPalette,
    onOpenUrl: (String) -> Unit
): AnnotatedString {
    return buildAnnotatedString {
        var cursor = 0
        for (match in INLINE_TOKEN_REGEX.findAll(raw)) {
            if (match.range.first > cursor) {
                append(raw.substring(cursor, match.range.first))
            }
            val linkLabel = match.groupValues[1]
            val linkUrl = match.groupValues[2]
            val bold = match.groupValues[3]
            val strike = match.groupValues[4]
            val highlight = match.groupValues[5]
            val code = match.groupValues[6]
            val italic = match.groupValues[7]

            when {
                linkLabel.isNotEmpty() && linkUrl.isNotEmpty() -> {
                    val start = length
                    append(linkLabel)
                    addLink(
                        clickable = LinkAnnotation.Clickable(
                            tag = "url",
                            styles = TextLinkStyles(
                                style = SpanStyle(
                                    color = palette.onBackground,
                                    textDecoration = TextDecoration.Underline
                                )
                            ),
                            linkInteractionListener = { onOpenUrl(linkUrl) }
                        ),
                        start = start,
                        end = length
                    )
                }
                bold.isNotEmpty() -> {
                    val start = length
                    append(bold)
                    addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
                }
                strike.isNotEmpty() -> {
                    val start = length
                    append(strike)
                    addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, length)
                }
                highlight.isNotEmpty() -> {
                    val start = length
                    append(highlight)
                    addStyle(SpanStyle(background = palette.onBackground.copy(alpha = 0.14f)), start, length)
                }
                code.isNotEmpty() -> {
                    val start = length
                    append(" $code ")
                    addStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = palette.codeBg
                        ),
                        start,
                        length
                    )
                }
                italic.isNotEmpty() -> {
                    val start = length
                    append(italic)
                    addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
                }
            }
            cursor = match.range.last + 1
        }
        if (cursor < raw.length) {
            append(raw.substring(cursor))
        }
    }
}

internal fun stripMarkdownForSpeech(md: String): String {
    return md
        .replace(Regex("""```[\s\S]*?```"""), " Code snippet omitted. ")
        .replace(Regex("""!\[[^\]]*]\([^)]+\)"""), "")
        .replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "$1")
        .replace(Regex("""[#>*_`~|=]+"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
}

package com.amresalehin.emregallery.pkm.webclipper

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.util.Locale

/**
 * Recursive Jsoup DOM-to-Markdown renderer preserving headings, paragraphs, links,
 * lazy images, tables, nested lists, blockquotes, and fenced code blocks.
 */
internal object ReadItLaterHtmlToMarkdown {

    fun renderElementToMarkdown(root: Element, baseUrl: String?): String {
        val sb = StringBuilder(4096)
        renderNodes(root.childNodes(), sb, baseUrl, listDepth = 0)
        return sb.toString()
    }

    private fun renderNodes(
        nodes: List<Node>,
        sb: StringBuilder,
        baseUrl: String?,
        listDepth: Int
    ) {
        for (node in nodes) {
            when (node) {
                is TextNode -> {
                    val t = node.text().replace(Regex("[ \\t\\r\\n]+"), " ")
                    if (t.isNotBlank()) {
                        sb.append(t)
                    } else if (t == " " && sb.isNotEmpty() && !sb.last().isWhitespace()) {
                        sb.append(' ')
                    }
                }
                is Element -> renderElement(node, sb, baseUrl, listDepth)
            }
        }
    }

    private fun renderElement(
        el: Element,
        sb: StringBuilder,
        baseUrl: String?,
        listDepth: Int
    ) {
        when (val tag = el.tagName().lowercase(Locale.ROOT)) {
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                val level = tag[1].digitToInt().coerceIn(1, 6)
                val text = renderInline(el, baseUrl).trim()
                if (text.isNotEmpty()) {
                    ensureBlankLine(sb)
                    sb.append("#".repeat(level)).append(' ').append(text)
                    ensureBlankLine(sb)
                }
            }
            "p" -> {
                val text = renderInline(el, baseUrl).trim()
                if (text.isNotEmpty()) {
                    ensureBlankLine(sb)
                    sb.append(text)
                    ensureBlankLine(sb)
                }
            }
            "br" -> sb.append("  \n")
            "hr" -> {
                ensureBlankLine(sb)
                sb.append("---")
                ensureBlankLine(sb)
            }
            "pre" -> {
                val codeEl = el.selectFirst("code")
                val lang = extractCodeLanguage(codeEl ?: el)
                val rawCode = (codeEl ?: el).wholeText()
                    .replace("\r\n", "\n")
                    .trimEnd()
                    .trimStart('\n')
                if (rawCode.isNotBlank()) {
                    ensureBlankLine(sb)
                    sb.append("```").append(lang).append('\n')
                    sb.append(rawCode).append('\n')
                    sb.append("```")
                    ensureBlankLine(sb)
                }
            }
            "blockquote" -> {
                val inner = normalizeMarkdownSpacing(renderElementToMarkdown(el, baseUrl))
                if (inner.isNotBlank()) {
                    ensureBlankLine(sb)
                    inner.lines().forEach { line ->
                        sb.append("> ").append(line).append('\n')
                    }
                    ensureBlankLine(sb)
                }
            }
            "ul", "ol" -> {
                val ordered = tag == "ol"
                if (listDepth == 0) ensureBlankLine(sb) else if (sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                var itemNum = el.attr("start").toIntOrNull() ?: 1
                for (child in el.children()) {
                    if (!child.tagName().equals("li", ignoreCase = true)) continue
                    val indent = "  ".repeat(listDepth)
                    val bullet = if (ordered) "${itemNum++}. " else "- "
                    val itemText = buildListItemText(child, baseUrl, listDepth)
                    if (itemText.isNotBlank()) {
                        sb.append(indent).append(bullet).append(itemText).append('\n')
                    }
                }
                if (listDepth == 0) ensureBlankLine(sb)
            }
            "figure" -> {
                val imgs = el.select("img")
                val caption = el.selectFirst("figcaption")?.text()?.trim().orEmpty()
                if (imgs.isNotEmpty()) {
                    var emittedAny = false
                    for (img in imgs) {
                        val imgMd = renderImage(img, baseUrl, fallbackAlt = if (imgs.size == 1) caption else "")
                        if (imgMd.isNotBlank()) {
                            ensureBlankLine(sb)
                            sb.append(imgMd)
                            emittedAny = true
                        }
                    }
                    if (emittedAny) {
                        if (caption.isNotBlank()) {
                            sb.append("\n*").append(caption).append('*')
                        }
                        ensureBlankLine(sb)
                    }
                } else {
                    renderNodes(el.childNodes(), sb, baseUrl, listDepth)
                }
            }
            "picture" -> {
                val img = el.selectFirst("img")
                val imgMd = if (img != null) {
                    renderImage(img, baseUrl)
                } else {
                    val srcUrl = el.select("source").firstNotNullOfOrNull { s ->
                        ReadItLaterParserUtils.parseFirstSrcsetUrl(s.attr("srcset")) ?: ReadItLaterParserUtils.parseFirstSrcsetUrl(s.attr("data-srcset"))
                    }
                    val abs = ReadItLaterParserUtils.resolveUrl(baseUrl, srcUrl)
                    if (abs != null && (abs.startsWith("http://", true) || abs.startsWith("https://", true))) {
                        "![image]($abs)"
                    } else ""
                }
                if (imgMd.isNotBlank()) {
                    ensureBlankLine(sb)
                    sb.append(imgMd)
                    ensureBlankLine(sb)
                }
            }
            "img" -> {
                val imgMd = renderImage(el, baseUrl)
                if (imgMd.isNotBlank()) {
                    ensureBlankLine(sb)
                    sb.append(imgMd)
                    ensureBlankLine(sb)
                }
            }
            "table" -> {
                val tableMd = renderTable(el, baseUrl)
                if (tableMd.isNotBlank()) {
                    ensureBlankLine(sb)
                    sb.append(tableMd)
                    ensureBlankLine(sb)
                }
            }
            "a", "strong", "b", "em", "i", "code", "del", "s", "mark", "span" -> {
                sb.append(renderInline(el, baseUrl))
            }
            "div", "section", "article", "main", "header", "dl", "dd", "dt" -> {
                val hasBlockChildren = el.children().any {
                    it.tagName().lowercase(Locale.ROOT) in setOf(
                        "p", "div", "section", "article", "h1", "h2", "h3", "h4", "h5", "h6",
                        "ul", "ol", "pre", "blockquote", "table", "figure", "hr"
                    )
                }
                if (hasBlockChildren) {
                    renderNodes(el.childNodes(), sb, baseUrl, listDepth)
                } else {
                    val inline = renderInline(el, baseUrl).trim()
                    if (inline.isNotEmpty()) {
                        ensureBlankLine(sb)
                        sb.append(inline)
                        ensureBlankLine(sb)
                    }
                }
            }
            else -> renderNodes(el.childNodes(), sb, baseUrl, listDepth)
        }
    }

    private fun buildListItemText(li: Element, baseUrl: String?, listDepth: Int): String {
        val inlineSb = StringBuilder()
        val nestedSb = StringBuilder()
        for (child in li.childNodes()) {
            if (child is Element && (child.tagName().equals("ul", true) || child.tagName().equals("ol", true))) {
                renderElement(child, nestedSb, baseUrl, listDepth + 1)
            } else if (child is Element) {
                inlineSb.append(renderInline(child, baseUrl))
            } else if (child is TextNode) {
                inlineSb.append(child.text().replace(Regex("[ \\t\\r\\n]+"), " "))
            }
        }
        val main = inlineSb.toString().replace(Regex("[ \\t]+"), " ").trim()
        val nested = nestedSb.toString().trimEnd()
        return if (nested.isNotBlank()) "$main\n$nested" else main
    }

    private fun renderInline(el: Element, baseUrl: String?): String {
        return when (val tag = el.tagName().lowercase(Locale.ROOT)) {
            "br" -> "  \n"
            "img" -> renderImage(el, baseUrl)
            "code" -> {
                val code = el.text().trim()
                if (code.isNotEmpty()) "`${code.replace("`", "\\`")}`" else ""
            }
            "a" -> {
                val href = ReadItLaterParserUtils.resolveUrl(baseUrl, el.attr("href"))
                val inner = renderInlineChildren(el, baseUrl).trim()
                when {
                    inner.isEmpty() -> ""
                    !href.isNullOrBlank() && (href.startsWith("http://", true) || href.startsWith("https://", true)) ->
                        "[$inner]($href)"
                    else -> inner
                }
            }
            "strong", "b" -> {
                val inner = renderInlineChildren(el, baseUrl).trim()
                if (inner.isNotEmpty()) "**$inner**" else ""
            }
            "em", "i" -> {
                val inner = renderInlineChildren(el, baseUrl).trim()
                if (inner.isNotEmpty()) "*$inner*" else ""
            }
            "del", "s" -> {
                val inner = renderInlineChildren(el, baseUrl).trim()
                if (inner.isNotEmpty()) "~~$inner~~" else ""
            }
            "mark" -> {
                val inner = renderInlineChildren(el, baseUrl).trim()
                if (inner.isNotEmpty()) "==$inner==" else ""
            }
            else -> renderInlineChildren(el, baseUrl)
        }
    }

    private fun renderInlineChildren(el: Element, baseUrl: String?): String {
        val sb = StringBuilder()
        for (child in el.childNodes()) {
            when (child) {
                is TextNode -> sb.append(child.text().replace(Regex("[ \\t\\r\\n]+"), " "))
                is Element -> sb.append(renderInline(child, baseUrl))
            }
        }
        return sb.toString()
    }

    private fun renderImage(img: Element, baseUrl: String?, fallbackAlt: String = ""): String {
        val w = img.attr("width").toIntOrNull()
        val h = img.attr("height").toIntOrNull()
        if ((w != null && w in 1..24) || (h != null && h in 1..24)) return ""

        val pictureSource = img.parent()
            ?.takeIf { it.tagName().equals("picture", ignoreCase = true) }
            ?.select("source")
            ?.firstNotNullOfOrNull { s ->
                ReadItLaterParserUtils.parseFirstSrcsetUrl(s.attr("srcset")) ?: ReadItLaterParserUtils.parseFirstSrcsetUrl(s.attr("data-srcset"))
            }
        val rawSrc = ReadItLaterParserUtils.firstNonBlank(
            img.attr("data-src"),
            img.attr("data-original"),
            img.attr("data-lazy-src"),
            pictureSource,
            ReadItLaterParserUtils.parseFirstSrcsetUrl(img.attr("srcset")),
            ReadItLaterParserUtils.parseFirstSrcsetUrl(img.attr("data-srcset")),
            img.attr("src")
        ) ?: return ""

        if (rawSrc.startsWith("data:", ignoreCase = true)) return ""
        val abs = ReadItLaterParserUtils.resolveUrl(baseUrl, rawSrc) ?: return ""
        if (!abs.startsWith("http://", true) && !abs.startsWith("https://", true)) return ""
        val alt = ReadItLaterParserUtils.firstNonBlank(img.attr("alt"), fallbackAlt, "image")!!
            .replace("[", "")
            .replace("]", "")
            .replace("\n", " ")
            .trim()
        return "![$alt]($abs)"
    }

    private fun renderTable(table: Element, baseUrl: String?): String {
        val rows = table.select("tr")
        if (rows.isEmpty()) return ""
        val matrix = rows.mapNotNull { tr ->
            val cells = tr.select("> th, > td").map { cell ->
                renderInline(cell, baseUrl)
                    .replace("|", "\\|")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }
            if (cells.isEmpty() || cells.all { it.isBlank() }) null else cells
        }
        if (matrix.isEmpty()) return ""
        val colCount = matrix.maxOf { it.size }
        if (colCount <= 0) return ""

        fun formatRow(cells: List<String>): String {
            val padded = (0 until colCount).map { cells.getOrElse(it) { "" } }
            return "| ${padded.joinToString(" | ")} |"
        }

        val sb = StringBuilder()
        sb.appendLine(formatRow(matrix.first()))
        sb.appendLine("| ${(0 until colCount).joinToString(" | ") { "---" }} |")
        matrix.drop(1).forEach { row ->
            sb.appendLine(formatRow(row))
        }
        return sb.toString().trimEnd()
    }

    private fun extractCodeLanguage(el: Element): String {
        val classes = "${el.className()} ${el.parent()?.className().orEmpty()}"
        val match = Regex("""(?:language|lang)-([a-zA-Z0-9_+#.-]+)""").find(classes)
        return match?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()
    }

    fun normalizeMarkdownSpacing(raw: String): String {
        val normalized = raw.replace("\r\n", "\n")
        val out = ArrayList<String>()
        var inCodeBlock = false
        var blankRun = 0
        for (line in normalized.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) {
                inCodeBlock = !inCodeBlock
                blankRun = 0
                out.add(trimmed)
                continue
            }
            if (inCodeBlock) {
                // Preserve exact code indentation & internal blank lines!
                out.add(line.trimEnd())
            } else if (trimmed.isEmpty()) {
                if (blankRun == 0 && out.isNotEmpty()) {
                    out.add("")
                }
                blankRun++
            } else {
                blankRun = 0
                out.add(line.trimEnd())
            }
        }
        return out.joinToString("\n").trim()
    }

    private fun ensureBlankLine(sb: StringBuilder) {
        if (sb.isEmpty()) return
        when {
            sb.endsWith("\n\n") -> Unit
            sb.endsWith("\n") -> sb.append('\n')
            else -> sb.append("\n\n")
        }
    }
}

package com.amresalehin.emregallery.files.converter

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import com.amresalehin.emregallery.files.disktree.*
import com.amresalehin.emregallery.files.duplicates.*

/**
 * Document & subtitle conversion pipeline (TXT, MD, HTML, RTF, DOCX, ODT, EPUB, PDF, SRT, VTT).
 */
internal object DocumentFileConverter {

    // -------------------------------------------------------------------------
    // 4. Documents & Subtitles Pipeline
    // -------------------------------------------------------------------------

    private fun extractDocumentText(source: File, srcExt: String): String {
        return when (srcExt) {
            "html", "htm" -> Jsoup.parse(source, "UTF-8").text()
            "rtf" -> stripRtfToText(source.readText(Charsets.UTF_8))
            "docx" -> extractXmlTextFromZip(source, "word/document.xml", paragraphTag = "w:p")
            "odt" -> extractXmlTextFromZip(source, "content.xml", paragraphTag = "text:p")
            "epub" -> extractEpubText(source)
            else -> source.readText(Charsets.UTF_8)
        }
    }

    internal fun stripRtfToText(rtf: String): String {
        val noGroups = rtf
            .replace(Regex("\\{\\\\\\*[^{}]*\\}"), "")
            .replace(Regex("\\\\par[d]?\\b"), "\n")
            .replace(Regex("\\\\line\\b"), "\n")
            .replace(Regex("\\\\tab\\b"), "\t")
            .replace(Regex("\\\\'[0-9a-fA-F]{2}")) { m ->
                val code = m.value.substring(2).toIntOrNull(16) ?: 32
                code.toChar().toString()
            }
            .replace(Regex("\\\\[a-zA-Z]+-?\\d* ?"), "")
            .replace("{", "")
            .replace("}", "")
        return noGroups.lines().joinToString("\n") { it.trimEnd() }.trim()
    }

    private fun extractXmlTextFromZip(source: File, entryPath: String, paragraphTag: String): String {
        ZipFile(source).use { zip ->
            val entry = zip.getEntry(entryPath) ?: throw IllegalStateException("Missing $entryPath in ${source.name}")
            val xml = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val doc = Jsoup.parse(xml, "", Parser.xmlParser())
            val paragraphs = doc.select(paragraphTag.replace(":", "|"))
            if (paragraphs.isNotEmpty()) {
                return paragraphs.joinToString("\n") { it.text() }.trim()
            }
            return doc.text().trim()
        }
    }

    private fun extractEpubText(source: File): String {
        val sb = StringBuilder()
        ZipFile(source).use { zip ->
            val htmlEntries = zip.entries().asSequence()
                .filter { !it.isDirectory && (it.name.endsWith(".xhtml", true) || it.name.endsWith(".html", true) || it.name.endsWith(".htm", true)) }
                .sortedBy { it.name }
                .toList()
            for (entry in htmlEntries) {
                val html = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val text = Jsoup.parse(html).text().trim()
                if (text.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append("\n\n")
                    sb.append(text)
                }
            }
        }
        return sb.toString()
    }

    internal fun convertDocumentFile(source: File, srcExt: String, outDir: File, options: ConversionOptions): File {
        val base = FileConverterFormatRegistry.baseNameWithoutExt(source)
        val plainText = extractDocumentText(source, srcExt)
        val title = base

        return when (options.targetFormat) {
            ConvertFormat.TXT -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "txt", options)
                out.writeText(plainText, Charsets.UTF_8)
                out
            }
            ConvertFormat.MD -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "md", options)
                val md = if (srcExt == "html" || srcExt == "htm") htmlToMarkdown(source.readText(Charsets.UTF_8)) else plainText
                out.writeText(md, Charsets.UTF_8)
                out
            }
            ConvertFormat.HTML -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "html", options)
                val bodyHtml = if (srcExt == "md" || srcExt == "markdown") {
                    markdownToHtmlBody(source.readText(Charsets.UTF_8))
                } else {
                    plainText.split("\n\n").joinToString("\n") { para ->
                        "<p>${escapeHtml(para).replace("\n", "<br>")}</p>"
                    }
                }
                out.writeText(wrapStandaloneHtml(title, bodyHtml), Charsets.UTF_8)
                out
            }
            ConvertFormat.RTF -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "rtf", options)
                out.writeText(textToRtf(plainText), Charsets.UTF_8)
                out
            }
            ConvertFormat.DOCX -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "docx", options)
                writeMinimalDocx(plainText, out)
                out
            }
            ConvertFormat.PDF -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "pdf", options)
                writeTextToPdf(title, plainText, out)
                out
            }
            else -> throw IllegalArgumentException("Unsupported document target: ${options.targetFormat.label}")
        }
    }

    internal fun htmlToMarkdown(html: String): String {
        val doc = Jsoup.parse(html)
        val sb = StringBuilder()
        for (el in doc.body().children()) {
            when (el.tagName().lowercase(Locale.ROOT)) {
                "h1" -> sb.append("# ").append(el.text()).append("\n\n")
                "h2" -> sb.append("## ").append(el.text()).append("\n\n")
                "h3" -> sb.append("### ").append(el.text()).append("\n\n")
                "ul", "ol" -> {
                    el.select("li").forEach { li -> sb.append("- ").append(li.text()).append("\n") }
                    sb.append("\n")
                }
                "pre", "code" -> sb.append("```\n").append(el.text()).append("\n```\n\n")
                else -> {
                    val txt = el.text().trim()
                    if (txt.isNotEmpty()) sb.append(txt).append("\n\n")
                }
            }
        }
        return sb.toString().trim().ifEmpty { doc.text() }
    }

    internal fun markdownToHtmlBody(md: String): String {
        val sb = StringBuilder()
        for (line in md.lines()) {
            val trimmed = line.trim()
            when {
                trimmed.startsWith("### ") -> sb.append("<h3>").append(escapeHtml(trimmed.drop(4))).append("</h3>\n")
                trimmed.startsWith("## ") -> sb.append("<h2>").append(escapeHtml(trimmed.drop(3))).append("</h2>\n")
                trimmed.startsWith("# ") -> sb.append("<h1>").append(escapeHtml(trimmed.drop(2))).append("</h1>\n")
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> sb.append("<p>&bull; ").append(escapeHtml(trimmed.drop(2))).append("</p>\n")
                trimmed.isEmpty() -> sb.append("<br>\n")
                else -> sb.append("<p>").append(escapeHtml(line)).append("</p>\n")
            }
        }
        return sb.toString()
    }

    internal fun wrapStandaloneHtml(title: String, bodyHtml: String): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
        <meta charset="UTF-8">
        <meta name="viewport" content="width=device-width, initial-scale=1.0">
        <title>${escapeHtml(title)}</title>
        <style>
          body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; max-width: 860px; margin: 32px auto; padding: 0 20px; line-height: 1.6; color: #1a1a1a; background: #fff; }
          table { border-collapse: collapse; width: 100%; margin: 16px 0; font-size: 14px; }
          th, td { border: 1px solid #d4d4d4; padding: 8px 10px; text-align: left; }
          th { background: #f2f2f2; font-weight: 600; }
          pre { background: #f5f5f5; padding: 12px; border-radius: 8px; overflow-x: auto; }
        </style>
        </head>
        <body>
        $bodyHtml
        </body>
        </html>
    """.trimIndent()

    internal fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    internal fun textToRtf(text: String): String {
        val sb = StringBuilder("{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Arial;}}\\fs22 ")
        for (ch in text) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '{' -> sb.append("\\{")
                '}' -> sb.append("\\}")
                '\n' -> sb.append("\\par\n")
                '\r' -> Unit
                else -> if (ch.code < 128) sb.append(ch) else sb.append("\\u${ch.code}?")
            }
        }
        sb.append("}")
        return sb.toString()
    }

    /**
     * Generates a valid OpenXML `.docx` document without any external dependencies.
     */
    internal fun writeMinimalDocx(text: String, outFile: File) {
        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>
        """.trimIndent()

        val rels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent()

        val bodyXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
            for (line in text.lines()) {
                append("<w:p><w:r><w:t xml:space=\"preserve\">")
                append(escapeHtml(line))
                append("</w:t></w:r></w:p>")
            }
            append("</w:body></w:document>")
        }

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zos ->
            fun putText(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            putText("[Content_Types].xml", contentTypes)
            putText("_rels/.rels", rels)
            putText("word/document.xml", bodyXml)
        }
    }

    internal fun writeTextToPdf(title: String, text: String, outFile: File) {
        val pageWidth = 595 // A4 @ 72 DPI
        val pageHeight = 842
        val margin = 42
        val contentWidth = pageWidth - margin * 2
        val contentHeight = pageHeight - margin * 2

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 11f
        }
        val fullText = if (title.isNotBlank()) "$title\n\n$text" else text
        val layout = StaticLayout.Builder.obtain(fullText, 0, fullText.length, paint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f, 1.15f)
            .build()

        val doc = PdfDocument()
        try {
            var currentLine = 0
            var pageNum = 1
            while (currentLine < layout.lineCount) {
                val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum++).create()
                val page = doc.startPage(info)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val pageTopY = layout.getLineTop(currentLine)
                var endLine = currentLine
                while (endLine < layout.lineCount && (layout.getLineBottom(endLine) - pageTopY) <= contentHeight) {
                    endLine++
                }
                if (endLine == currentLine) endLine++

                canvas.save()
                canvas.translate(margin.toFloat(), (margin - pageTopY).toFloat())
                canvas.clipRect(0, pageTopY, contentWidth, layout.getLineBottom(endLine - 1))
                layout.draw(canvas)
                canvas.restore()
                doc.finishPage(page)
                currentLine = endLine
            }
            BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    internal fun convertSubtitleFile(source: File, srcExt: String, outDir: File, options: ConversionOptions): File {
        val base = FileConverterFormatRegistry.baseNameWithoutExt(source)
        val raw = source.readText(Charsets.UTF_8)
        return when (options.targetFormat) {
            ConvertFormat.VTT -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "vtt", options)
                val body = if (srcExt == "srt") {
                    raw.replace(Regex("(\\d{2}:\\d{2}:\\d{2}),(\\d{3})"), "$1.$2")
                } else {
                    raw.removePrefix("WEBVTT").trimStart()
                }
                out.writeText("WEBVTT\n\n$body", Charsets.UTF_8)
                out
            }
            ConvertFormat.SRT -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "srt", options)
                val cleaned = raw.removePrefix("WEBVTT").trimStart()
                    .replace(Regex("(\\d{2}:\\d{2}:\\d{2})\\.(\\d{3})"), "$1,$2")
                out.writeText(cleaned, Charsets.UTF_8)
                out
            }
            ConvertFormat.TXT -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "txt", options)
                val plain = raw.lines()
                    .filter { line ->
                        val t = line.trim()
                        t.isNotEmpty() && t != "WEBVTT" && !t.matches(Regex("^\\d+$")) && !t.contains("-->")
                    }
                    .joinToString("\n")
                out.writeText(plain, Charsets.UTF_8)
                out
            }
            ConvertFormat.HTML -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "html", options)
                out.writeText(wrapStandaloneHtml(base, "<pre>${escapeHtml(raw)}</pre>"), Charsets.UTF_8)
                out
            }
            ConvertFormat.PDF -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "pdf", options)
                writeTextToPdf(base, raw, out)
                out
            }
            else -> throw IllegalArgumentException("Unsupported subtitle target: ${options.targetFormat.label}")
        }
    }
}

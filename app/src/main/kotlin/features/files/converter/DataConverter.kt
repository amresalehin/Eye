package com.amresalehin.emregallery.files.converter

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.util.zip.ZipFile
import com.amresalehin.emregallery.files.disktree.*

/**
 * Structured tabular data parsing and serialization (JSON, CSV, TSV, XML, YAML, INI, XLSX).
 */
internal object StructuredDataConverter {

    // -------------------------------------------------------------------------
    // 5. Structured Data Pipeline (JSON / CSV / TSV / XML / YAML / XLSX)
    // -------------------------------------------------------------------------

    internal fun parseStructuredData(source: File, srcExt: String): TabularData {
        return when (srcExt) {
            "csv" -> parseDelimited(source.readText(Charsets.UTF_8), ',')
            "tsv" -> parseDelimited(source.readText(Charsets.UTF_8), '\t')
            "json" -> parseJsonToTable(source.readText(Charsets.UTF_8))
            "xml" -> parseXmlToTable(source.readText(Charsets.UTF_8))
            "yaml", "yml", "ini", "properties" -> parseKeyValueToTable(source.readText(Charsets.UTF_8))
            "xlsx" -> parseXlsxToTable(source)
            else -> parseDelimited(source.readText(Charsets.UTF_8), ',')
        }
    }

    internal fun parseDelimited(text: String, delimiter: Char): TabularData {
        val parsedRows = ArrayList<List<String>>()
        val currentRow = ArrayList<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                inQuotes -> {
                    if (ch == '"') {
                        if (i + 1 < text.length && text[i + 1] == '"') {
                            cell.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        cell.append(ch)
                    }
                }
                ch == '"' -> inQuotes = true
                ch == delimiter -> {
                    currentRow.add(cell.toString())
                    cell.setLength(0)
                }
                ch == '\r' -> Unit
                ch == '\n' -> {
                    currentRow.add(cell.toString())
                    cell.setLength(0)
                    if (currentRow.any { it.isNotEmpty() }) parsedRows.add(currentRow.toList())
                    currentRow.clear()
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString())
            parsedRows.add(currentRow.toList())
        }
        if (parsedRows.isEmpty()) return TabularData(emptyList(), emptyList())
        val headers = parsedRows.first()
        val rows = parsedRows.drop(1)
        return TabularData(headers, rows)
    }

    private fun parseJsonToTable(text: String): TabularData {
        val trimmed = text.trim()
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            val headerSet = LinkedHashSet<String>()
            val objs = ArrayList<JSONObject>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i)
                if (obj != null) {
                    objs.add(obj)
                    obj.keys().forEach { headerSet.add(it) }
                } else {
                    headerSet.add("value")
                    objs.add(JSONObject().put("value", arr.opt(i)?.toString() ?: ""))
                }
            }
            val headers = headerSet.toList()
            val rows = objs.map { obj -> headers.map { h -> obj.opt(h)?.toString() ?: "" } }
            return TabularData(headers, rows)
        } else {
            val obj = JSONObject(trimmed)
            val rows = ArrayList<List<String>>()
            obj.keys().forEach { k -> rows.add(listOf(k, obj.opt(k)?.toString() ?: "")) }
            return TabularData(listOf("key", "value"), rows)
        }
    }

    private fun parseXmlToTable(xml: String): TabularData {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val root = doc.children().firstOrNull() ?: return TabularData(emptyList(), emptyList())
        val children = root.children()
        if (children.isEmpty()) return TabularData(listOf(root.tagName()), listOf(listOf(root.text())))
        val headerSet = LinkedHashSet<String>()
        for (item in children) {
            if (item.children().isNotEmpty()) {
                item.children().forEach { headerSet.add(it.tagName()) }
            } else {
                headerSet.add(item.tagName())
            }
        }
        val headers = headerSet.toList()
        val rows = children.map { item ->
            if (item.children().isNotEmpty()) {
                headers.map { h -> item.selectFirst(h)?.text() ?: "" }
            } else {
                headers.map { h -> if (item.tagName() == h) item.text() else "" }
            }
        }
        return TabularData(headers, rows)
    }

    private fun parseKeyValueToTable(text: String): TabularData {
        val rows = ArrayList<List<String>>()
        for (line in text.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")) continue
            val sep = trimmed.indexOf(':').takeIf { it > 0 } ?: trimmed.indexOf('=').takeIf { it > 0 }
            if (sep != null) {
                rows.add(listOf(trimmed.substring(0, sep).trim(), trimmed.substring(sep + 1).trim()))
            }
        }
        return TabularData(listOf("key", "value"), rows)
    }

    private fun parseXlsxToTable(source: File): TabularData {
        ZipFile(source).use { zip ->
            val sharedStrings = ArrayList<String>()
            zip.getEntry("xl/sharedStrings.xml")?.let { ssEntry ->
                val ssXml = zip.getInputStream(ssEntry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val ssDoc = Jsoup.parse(ssXml, "", Parser.xmlParser())
                for (si in ssDoc.select("si")) {
                    sharedStrings.add(si.text())
                }
            }
            val sheetEntry = zip.getEntry("xl/worksheets/sheet1.xml")
                ?: zip.entries().asSequence().firstOrNull { it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml") }
                ?: throw IllegalStateException("No worksheet found in XLSX")
            val sheetXml = zip.getInputStream(sheetEntry).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val doc = Jsoup.parse(sheetXml, "", Parser.xmlParser())
            val allRows = ArrayList<List<String>>()
            for (rowEl in doc.select("row")) {
                val cells = rowEl.select("c").map { c ->
                    val type = c.attr("t")
                    val v = c.selectFirst("v")?.text() ?: c.selectFirst("is")?.text() ?: ""
                    if (type == "s") {
                        val idx = v.toIntOrNull()
                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else v
                    } else {
                        v
                    }
                }
                if (cells.isNotEmpty()) allRows.add(cells)
            }
            if (allRows.isEmpty()) return TabularData(emptyList(), emptyList())
            return TabularData(allRows.first(), allRows.drop(1))
        }
    }

    internal fun convertDataFile(source: File, srcExt: String, outDir: File, options: ConversionOptions): File {
        val base = FileConverterFormatRegistry.baseNameWithoutExt(source)
        val table = parseStructuredData(source, srcExt)

        return when (options.targetFormat) {
            ConvertFormat.JSON -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "json", options)
                val arr = JSONArray()
                for (row in table.rows) {
                    val obj = JSONObject()
                    table.headers.forEachIndexed { idx, h ->
                        obj.put(h, row.getOrElse(idx) { "" })
                    }
                    arr.put(obj)
                }
                out.writeText(arr.toString(2), Charsets.UTF_8)
                out
            }
            ConvertFormat.CSV -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "csv", options)
                out.writeText(serializeDelimited(table, ','), Charsets.UTF_8)
                out
            }
            ConvertFormat.TSV -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "tsv", options)
                out.writeText(serializeDelimited(table, '\t'), Charsets.UTF_8)
                out
            }
            ConvertFormat.XML -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "xml", options)
                val xml = buildString {
                    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<records>\n")
                    for (row in table.rows) {
                        append("  <record>\n")
                        table.headers.forEachIndexed { idx, h ->
                            val tag = h.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "col_$idx" }
                            append("    <$tag>${DocumentFileConverter.escapeHtml(row.getOrElse(idx) { "" })}</$tag>\n")
                        }
                        append("  </record>\n")
                    }
                    append("</records>\n")
                }
                out.writeText(xml, Charsets.UTF_8)
                out
            }
            ConvertFormat.YAML -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "yaml", options)
                val yaml = buildString {
                    for (row in table.rows) {
                        table.headers.forEachIndexed { idx, h ->
                            val prefix = if (idx == 0) "- " else "  "
                            val value = row.getOrElse(idx) { "" }
                            val quoted = if (value.contains(':') || value.contains('#') || value.contains('\n')) {
                                "\"${value.replace("\"", "\\\"")}\""
                            } else {
                                value
                            }
                            append("$prefix$h: $quoted\n")
                        }
                    }
                }
                out.writeText(yaml, Charsets.UTF_8)
                out
            }
            ConvertFormat.MD -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "md", options)
                val md = buildString {
                    if (table.headers.isNotEmpty()) {
                        append("| ").append(table.headers.joinToString(" | ")).append(" |\n")
                        append("| ").append(table.headers.joinToString(" | ") { "---" }).append(" |\n")
                        for (row in table.rows) {
                            val padded = table.headers.indices.map { i -> row.getOrElse(i) { "" }.replace("|", "\\|") }
                            append("| ").append(padded.joinToString(" | ")).append(" |\n")
                        }
                    }
                }
                out.writeText(md, Charsets.UTF_8)
                out
            }
            ConvertFormat.HTML -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "html", options)
                val htmlTable = buildString {
                    append("<table><thead><tr>")
                    table.headers.forEach { append("<th>${DocumentFileConverter.escapeHtml(it)}</th>") }
                    append("</tr></thead><tbody>")
                    for (row in table.rows) {
                        append("<tr>")
                        table.headers.indices.forEach { i -> append("<td>${DocumentFileConverter.escapeHtml(row.getOrElse(i) { "" })}</td>") }
                        append("</tr>")
                    }
                    append("</tbody></table>")
                }
                out.writeText(DocumentFileConverter.wrapStandaloneHtml(base, htmlTable), Charsets.UTF_8)
                out
            }
            ConvertFormat.TXT -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "txt", options)
                out.writeText(serializeDelimited(table, '\t'), Charsets.UTF_8)
                out
            }
            ConvertFormat.PDF -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "pdf", options)
                DocumentFileConverter.writeTextToPdf(base, serializeDelimited(table, '\t'), out)
                out
            }
            else -> throw IllegalArgumentException("Unsupported data target: ${options.targetFormat.label}")
        }
    }

    private fun serializeDelimited(table: TabularData, delimiter: Char): String {
        fun esc(v: String): String {
            return if (delimiter == ',' && (v.contains(',') || v.contains('"') || v.contains('\n'))) {
                "\"${v.replace("\"", "\"\"")}\""
            } else {
                v.replace('\n', ' ')
            }
        }
        return buildString {
            if (table.headers.isNotEmpty()) {
                append(table.headers.joinToString(delimiter.toString()) { esc(it) }).append('\n')
            }
            for (row in table.rows) {
                append(table.headers.indices.joinToString(delimiter.toString()) { i -> esc(row.getOrElse(i) { "" }) })
                append('\n')
            }
        }
    }
}

package com.amresalehin.emregallery.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.amresalehin.emregallery.ocr.MlKitOcr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Extracts searchable text from local PDFs, DOCX, EPUB, ODT, Markdown, JSON, XML,
 * CSV, and source code files, storing results into [DocumentIndexStore] (FTS5) so
 * FilesScreen documents unify with Gallery search and "Ask Your Library" RAG chat.
 */
object DocumentIndexingEngine {
    private const val MAX_FILE_BYTES = 25L * 1024L * 1024L
    private const val MAX_EXTRACTED_CHARS = 120_000
    private const val MAX_PDF_OCR_PAGES = 12

    val SUPPORTED_TEXT_EXTENSIONS = setOf(
        "txt", "md", "markdown", "json", "xml", "csv", "tsv", "log", "yaml", "yml",
        "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "c", "cpp", "h", "hpp",
        "rs", "go", "sh", "sql", "html", "htm", "css", "tex", "ini", "toml", "properties"
    )
    val SUPPORTED_ZIP_DOC_EXTENSIONS = setOf("docx", "epub", "odt", "pptx", "xlsx")
    val ALL_INDEXABLE_EXTENSIONS = SUPPORTED_TEXT_EXTENSIONS + SUPPORTED_ZIP_DOC_EXTENSIONS + setOf("pdf")

    data class IndexingSummary(
        val scannedFiles: Int,
        val newlyIndexed: Int,
        val skippedUpToDate: Int,
        val failed: Int
    )

    suspend fun indexDirectory(
        context: Context,
        directory: File,
        recursive: Boolean = true,
        onProgress: (processed: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> }
    ): IndexingSummary = withContext(Dispatchers.IO) {
        if (!directory.isDirectory) return@withContext IndexingSummary(0, 0, 0, 0)
        val candidates = collectIndexableFiles(directory, recursive)
        val store = DocumentIndexStore.getInstance(context)
        var newlyIndexed = 0
        var skipped = 0
        var failed = 0

        candidates.forEachIndexed { idx, file ->
            onProgress(idx + 1, candidates.size, file.name)
            if (store.isUpToDate(file.absolutePath, file.lastModified(), file.length())) {
                skipped++
                return@forEachIndexed
            }
            val result = runCatching { extractDocument(context, file) }.getOrNull()
            if (result != null && result.extractedText.isNotBlank()) {
                store.upsert(result)
                newlyIndexed++
            } else {
                failed++
            }
        }
        IndexingSummary(
            scannedFiles = candidates.size,
            newlyIndexed = newlyIndexed,
            skippedUpToDate = skipped,
            failed = failed
        )
    }

    suspend fun indexSingleFile(context: Context, file: File): IndexedDocument? = withContext(Dispatchers.IO) {
        if (!file.isFile || !file.canRead() || file.length() > MAX_FILE_BYTES) return@withContext null
        val doc = runCatching { extractDocument(context, file) }.getOrNull() ?: return@withContext null
        if (doc.extractedText.isNotBlank()) {
            DocumentIndexStore.getInstance(context).upsert(doc)
        }
        doc
    }

    private fun collectIndexableFiles(root: File, recursive: Boolean): List<File> {
        val out = mutableListOf<File>()
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty() && out.size < 2000) {
            val dir = stack.removeFirst()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (recursive) stack.add(child)
                } else if (child.isFile && child.length() in 1L..MAX_FILE_BYTES) {
                    val ext = child.extension.lowercase(Locale.ROOT)
                    if (ext in ALL_INDEXABLE_EXTENSIONS) {
                        out.add(child)
                    }
                }
            }
        }
        return out
    }

    private suspend fun extractDocument(context: Context, file: File): IndexedDocument {
        val ext = file.extension.lowercase(Locale.ROOT)
        val (text, pages) = when {
            ext == "pdf" -> extractPdfText(context, file)
            ext in SUPPORTED_ZIP_DOC_EXTENSIONS -> extractZipXmlDocumentText(file, ext) to 1
            ext in SUPPORTED_TEXT_EXTENSIONS -> readPlainTextBounded(file) to 1
            else -> "" to 0
        }
        return IndexedDocument(
            path = file.absolutePath,
            name = file.name,
            extension = ext,
            sizeBytes = file.length(),
            lastModifiedMs = file.lastModified(),
            pageCount = pages,
            extractedText = text.take(MAX_EXTRACTED_CHARS).trim()
        )
    }

    private fun readPlainTextBounded(file: File): String {
        val maxRead = minOf(file.length(), 512L * 1024L).toInt()
        val buf = ByteArray(maxRead)
        val read = FileInputStream(file).use { it.read(buf) }.coerceAtLeast(0)
        return String(buf, 0, read, Charsets.UTF_8)
    }

    private fun extractZipXmlDocumentText(file: File, ext: String): String {
        val sb = StringBuilder()
        ZipInputStream(FileInputStream(file)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory) {
                    val nameLower = entry.name.lowercase(Locale.ROOT)
                    val isContentEntry = when (ext) {
                        "docx" -> nameLower == "word/document.xml" || nameLower.startsWith("word/header") || nameLower.startsWith("word/footer")
                        "epub" -> nameLower.endsWith(".xhtml") || nameLower.endsWith(".html") || nameLower.endsWith(".htm")
                        "odt" -> nameLower == "content.xml"
                        "pptx" -> nameLower.startsWith("ppt/slides/slide") && nameLower.endsWith(".xml")
                        "xlsx" -> nameLower == "xl/sharedstrings.xml"
                        else -> false
                    }
                    if (isContentEntry) {
                        val raw = zis.readBytes().toString(Charsets.UTF_8)
                        val stripped = stripXmlTags(raw)
                        if (stripped.isNotBlank()) {
                            sb.append(stripped).append('\n')
                        }
                        if (sb.length >= MAX_EXTRACTED_CHARS) break
                    }
                }
                zis.closeEntry()
            }
        }
        return sb.toString()
    }

    private fun stripXmlTags(xml: String): String {
        return xml
            .replace(Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private suspend fun extractPdfText(context: Context, file: File): Pair<String, Int> {
        // Fast path: attempt raw literal text extraction from uncompressed PDF text streams
        val rawCandidate = extractPdfRawStrings(file)
        var pageCount = 1
        val sb = StringBuilder()

        val pfd = runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()
        if (pfd != null) {
            pfd.use { descriptor ->
                runCatching {
                    PdfRenderer(descriptor).use { renderer ->
                        pageCount = renderer.pageCount.coerceAtLeast(1)
                        if (rawCandidate.length >= 60) {
                            sb.append(rawCandidate)
                        } else {
                            // Scanned or compressed PDF: render up to MAX_PDF_OCR_PAGES and run ML Kit OCR
                            val pagesToOcr = minOf(pageCount, MAX_PDF_OCR_PAGES)
                            for (p in 0 until pagesToOcr) {
                                renderer.openPage(p).use { page ->
                                    val scale = (1400f / maxOf(page.width, page.height, 1)).coerceIn(0.5f, 2.0f)
                                    val w = (page.width * scale).toInt().coerceAtLeast(64)
                                    val h = (page.height * scale).toInt().coerceAtLeast(64)
                                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                    try {
                                        bmp.eraseColor(Color.WHITE)
                                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        val ocrText = runCatching {
                                            MlKitOcr.recognizeResults(bmp).joinToString("\n") { it.text }
                                        }.getOrDefault("")
                                        if (ocrText.isNotBlank()) {
                                            sb.append(ocrText).append('\n')
                                        }
                                    } finally {
                                        bmp.recycle()
                                    }
                                }
                                if (sb.length >= MAX_EXTRACTED_CHARS) break
                            }
                        }
                    }
                }
            }
        } else if (rawCandidate.isNotBlank()) {
            sb.append(rawCandidate)
        }
        return sb.toString().trim() to pageCount
    }

    private fun extractPdfRawStrings(file: File): String {
        val bytes = runCatching {
            val len = minOf(file.length(), 1024L * 1024L).toInt()
            val arr = ByteArray(len)
            FileInputStream(file).use { it.read(arr) }
            arr
        }.getOrNull() ?: return ""
        val ascii = String(bytes, Charsets.ISO_8859_1)
        val regex = Regex("""\(([\x20-\x7E]{3,200})\)\s*Tj""")
        val out = StringBuilder()
        for (m in regex.findAll(ascii)) {
            out.append(m.groupValues[1]).append(' ')
            if (out.length >= 16_000) break
        }
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }
}

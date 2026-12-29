package com.amresalehin.emre.bookmarks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.FileOutputStream
import com.amresalehin.emre.core.network.OkHttpDownloader
import com.amresalehin.emre.files.explorer.FileContentSearchEngine
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.ai.documents.PdfOcrExtractor

/**
 * Direct PDF download, text/OCR extraction, first-page thumbnail rendering,
 * and Content-Disposition filename parsing.
 */
internal object BookmarkPdfParser {

    private const val MAX_PDF_DOWNLOAD_BYTES = 12 * 1024 * 1024

    /**
     * Direct PDF URL parser: downloads bounded PDF, runs embedded text extraction + ML Kit OCR fallback.
     */
    fun extractPdfUrl(
        context: Context,
        httpClient: OkHttpClient,
        url: String,
        clipId: String
    ): ExtractedWebPage? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", OkHttpDownloader.DEFAULT_USER_AGENT)
                .header("Accept", "application/pdf,*/*;q=0.8")
                .get()
                .build()
            (WebClipperEngine.executeSafeRequest(req, client = httpClient) ?: return null).use { resp ->
                if (!resp.isSuccessful) return null
                val ct = resp.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                if (ct.isNotEmpty() && !ct.contains("pdf") && !ct.contains("octet-stream")) {
                    return null
                }
                val body = resp.body ?: return null
                val dispName = parseContentDispositionFileName(resp.header("Content-Disposition"))
                val pdfFile = resolvePdfAssetFile(context, url, clipId, dispName)
                var total = 0
                body.byteStream().use { input ->
                    FileOutputStream(pdfFile).use { fos ->
                        val buf = ByteArray(8192)
                        while (total < MAX_PDF_DOWNLOAD_BYTES) {
                            val r = input.read(buf, 0, min(buf.size, MAX_PDF_DOWNLOAD_BYTES - total))
                            if (r <= 0) break
                            fos.write(buf, 0, r)
                            total += r
                        }
                    }
                }
                if (total < 16) {
                    runCatching { pdfFile.delete() }
                    return null
                }
                extractPdfFromFile(context, pdfFile, url, clipId)
            }
        }.getOrNull()
    }

    /**
     * Persists a downloaded PDF payload into `clips/assets/<clipId>/` and extracts readable text
     * via [FileContentSearchEngine.extractPdfText] with [PdfOcrExtractor] fallback for scanned PDFs.
     * Supports both `.pdf` URLs and extensionless PDFs (e.g. `arxiv.org/pdf/2401.12345`).
     */
    internal fun resolvePdfAssetFile(
        context: Context,
        url: String,
        clipId: String,
        suggestedFileName: String? = null
    ): File {
        val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/assets/$clipId").apply { mkdirs() }
        val rawName = suggestedFileName?.takeIf { it.isNotBlank() }
            ?: url.substringBefore('?').substringBefore('#').substringAfterLast('/').ifBlank { "document.pdf" }
        val safeName = rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_").let {
            if (it.endsWith(".pdf", ignoreCase = true)) it else "$it.pdf"
        }
        return File(assetsDir, safeName)
    }

    fun extractPdfFromBytes(
        context: Context,
        bytes: ByteArray,
        url: String,
        clipId: String,
        suggestedFileName: String? = null
    ): ExtractedWebPage? {
        if (bytes.size < 16) return null
        return runCatching {
            val pdfFile = resolvePdfAssetFile(context, url, clipId, suggestedFileName)
            pdfFile.writeBytes(bytes)
            extractPdfFromFile(context, pdfFile, url, clipId)
        }.getOrNull()
    }

    fun extractPdfFromFile(
        context: Context,
        pdfFile: File,
        url: String,
        clipId: String
    ): ExtractedWebPage? {
        if (!pdfFile.exists() || pdfFile.length() < 16L) return null
        return runCatching {
            val assetsDir = pdfFile.parentFile ?: File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/assets/$clipId").apply { mkdirs() }
            val safeName = pdfFile.name
            var extractedText = FileContentSearchEngine.extractPdfText(pdfFile).trim()
            if (extractedText.length < PdfOcrExtractor.MIN_EMBEDDED_TEXT_CHARS) {
                val ocrText = PdfOcrExtractor.extractTextFromScannedPdf(context, pdfFile, maxPages = 8)
                if (ocrText.length > extractedText.length) {
                    extractedText = ocrText
                }
            }
            val title = safeName.removeSuffix(".pdf").replace('_', ' ').replace('-', ' ').trim()
            val md = buildString {
                appendLine("**PDF Document** — [Open Original PDF]($url)")
                appendLine()
                if (extractedText.isNotBlank()) {
                    appendLine(extractedText)
                } else {
                    appendLine("_PDF downloaded locally (${pdfFile.length() / 1024} KB). No extractable text layer was detected._")
                }
            }.trim().take(BookmarkParserUtils.MAX_CLIP_MARKDOWN_CHARS)

            val pdfThumbPath = renderPdfFirstPageThumbnail(pdfFile, File(assetsDir, "thumb_pdf.jpg"))
            ExtractedWebPage(
                title = title.ifBlank { "PDF Document" },
                description = extractedText.replace(Regex("\\s+"), " ").take(220).ifBlank { "Saved PDF document" },
                imageUrl = pdfThumbPath,
                author = null,
                siteName = WebClipperEngine.extractDomain(url),
                publishedIso = null,
                markdown = md
            )
        }.getOrNull()
    }

    private fun renderPdfFirstPageThumbnail(pdfFile: File, outFile: File): String? {
        return runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return@runCatching null
                    renderer.openPage(0).use { page ->
                        val targetWidth = 640
                        val scale = targetWidth.toFloat() / max(1, page.width)
                        val targetHeight = max(1, (page.height * scale).toInt()).coerceAtMost(1280)
                        val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bmp)
                        canvas.drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { out ->
                            bmp.compress(Bitmap.CompressFormat.JPEG, 84, out)
                        }
                        bmp.recycle()
                        if (outFile.exists() && outFile.length() > 512L) outFile.absolutePath else {
                            outFile.delete()
                            null
                        }
                    }
                }
            }
        }.getOrNull()
    }

    internal fun parseContentDispositionFileName(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val match = Regex("filename\\*?=(?:UTF-8''|\")?([^\";\\r\\n]+)", RegexOption.IGNORE_CASE).find(header)
        return match?.groupValues?.getOrNull(1)?.trim()?.trim('"')?.takeIf { it.isNotBlank() }
    }
}

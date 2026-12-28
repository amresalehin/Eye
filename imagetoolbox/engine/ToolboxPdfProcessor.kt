package com.amresalehin.emregallery.studio.imagetoolbox.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.studio.imagetoolbox.BatchEditProgress
import com.amresalehin.emregallery.studio.imagetoolbox.PdfExtractOptions
import com.amresalehin.emregallery.studio.imagetoolbox.PdfPageSizing
import com.amresalehin.emregallery.studio.imagetoolbox.ToolboxSaveResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Multi-page image-to-PDF export, PDF page preview rendering, and PDF-to-gallery
 * page extraction using Android's native [PdfDocument] and [PdfRenderer].
 */
internal object ToolboxPdfProcessor {

    suspend fun exportImagesToPdf(
        context: Context,
        items: List<MediaItem>,
        pageSizing: PdfPageSizing,
        marginDp: Int = 24,
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        require(items.isNotEmpty()) { "Select at least one image to export to PDF." }
        val document = PdfDocument()
        var exportedCount = 0
        var failedCount = 0
        try {
            items.forEachIndexed { index, item ->
                coroutineContext.ensureActive()
                onProgress(BatchEditProgress(index + 1, items.size, item.name))
                val bmp = ImageBitmapIO.decodeBitmap(context, item.uri, maxEdgePx = 2200)
                if (bmp == null) {
                    failedCount++
                    return@forEachIndexed
                }
                try {
                    exportedCount++
                    val (pageW, pageH) = when (pageSizing) {
                        PdfPageSizing.FIT_IMAGE -> bmp.width.coerceAtLeast(1) to bmp.height.coerceAtLeast(1)
                        PdfPageSizing.A4 -> 595 to 842
                        PdfPageSizing.LETTER -> 612 to 792
                    }
                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, exportedCount).create()
                    val page = document.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val margin = if (pageSizing == PdfPageSizing.FIT_IMAGE) 0f else marginDp.coerceIn(0, 96).toFloat()
                    val availW = (pageW - margin * 2f).coerceAtLeast(1f)
                    val availH = (pageH - margin * 2f).coerceAtLeast(1f)
                    val scale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
                    val drawW = bmp.width * scale
                    val drawH = bmp.height * scale
                    val left = (pageW - drawW) * 0.5f
                    val top = (pageH - drawH) * 0.5f
                    canvas.drawBitmap(
                        bmp,
                        null,
                        RectF(left, top, left + drawW, top + drawH),
                        Paint(Paint.FILTER_BITMAP_FLAG)
                    )
                    document.finishPage(page)
                } finally {
                    bmp.recycle()
                }
            }

            if (exportedCount == 0) {
                throw IOException("Could not decode any of the selected images for PDF export.")
            }

            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val fileName = "ImageToolbox_$timestamp.pdf"
            val (savedUri, savedPath, byteCount) = ToolboxStorageExporter.writeDocumentToStorage(
                context = context,
                fileName = fileName,
                mimeType = "application/pdf"
            ) { outStream ->
                document.writeTo(outStream)
                outStream.flush()
            }
            val failedSuffix = if (failedCount > 0) " ($failedCount skipped)" else ""
            ToolboxSaveResult(
                savedUris = listOfNotNull(savedUri),
                savedPaths = listOfNotNull(savedPath),
                totalOutputBytes = byteCount,
                summary = "Exported $exportedCount ${if (exportedCount == 1) "image" else "images"} to $fileName$failedSuffix",
                savedMimeType = "application/pdf",
                failedCount = failedCount
            )
        } finally {
            document.close()
        }
    }

    suspend fun renderPdfPreviewPage(
        context: Context,
        pdfUri: Uri,
        pageIndex: Int = 0,
        maxEdgePx: Int = 1080
    ): Pair<Bitmap?, Int> = withContext(Dispatchers.IO) {
        val pfd = context.contentResolver.openFileDescriptor(pdfUri, "r") ?: return@withContext (null to 0)
        pfd.use { fd ->
            PdfRenderer(fd).use { renderer ->
                val count = renderer.pageCount
                if (count <= 0) return@withContext (null to 0)
                val safeIdx = pageIndex.coerceIn(0, count - 1)
                renderer.openPage(safeIdx).use { page ->
                    val scale = min(1.5f, maxEdgePx.toFloat() / max(page.width, page.height).coerceAtLeast(1).toFloat())
                    val outW = (page.width * scale).roundToInt().coerceAtLeast(1)
                    val outH = (page.height * scale).roundToInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    canvas.drawColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp to count
                }
            }
        }
    }

    suspend fun extractPdfPagesToGallery(
        context: Context,
        pdfUri: Uri,
        baseName: String = "pdf_page",
        options: PdfExtractOptions = PdfExtractOptions(),
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        val pfd = context.contentResolver.openFileDescriptor(pdfUri, "r")
            ?: throw IOException("Could not open selected PDF file.")
        val savedUris = mutableListOf<String>()
        val savedPaths = mutableListOf<String>()
        var totalBytes = 0L
        var lastW = 0
        var lastH = 0
        pfd.use { fd ->
            PdfRenderer(fd).use { renderer ->
                val count = renderer.pageCount
                if (count <= 0) throw IOException("Selected PDF has no pages.")
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    onProgress(BatchEditProgress(i + 1, count, "Page ${i + 1}"))
                    renderer.openPage(i).use { page ->
                        val rawScale = options.scaleFactor.coerceIn(0.5f, 3f)
                        val maxScale = 3000f / max(page.width, page.height).coerceAtLeast(1).toFloat()
                        val effectiveScale = min(rawScale, maxScale)
                        val outW = (page.width * effectiveScale).roundToInt().coerceAtLeast(1)
                        val outH = (page.height * effectiveScale).roundToInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val res = ToolboxStorageExporter.saveBitmapToGallery(
                                context = context,
                                bitmap = bmp,
                                baseName = baseName,
                                format = options.format,
                                quality = options.quality,
                                preserveExif = false,
                                suffix = "p${i + 1}"
                            )
                            savedUris += res.savedUris
                            savedPaths += res.savedPaths
                            totalBytes += res.totalOutputBytes
                            lastW = outW
                            lastH = outH
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        }
        ToolboxSaveResult(
            savedUris = savedUris,
            savedPaths = savedPaths,
            totalOutputBytes = totalBytes,
            summary = "Extracted ${savedUris.size} ${if (savedUris.size == 1) "page" else "pages"} (${ImageCodecAndColor.formatByteCount(totalBytes)})",
            savedMimeType = options.format.mimeType,
            savedWidth = lastW,
            savedHeight = lastH
        )
    }
}

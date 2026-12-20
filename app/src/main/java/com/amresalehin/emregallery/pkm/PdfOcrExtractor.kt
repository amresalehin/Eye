package com.amresalehin.emregallery.pkm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.amresalehin.emregallery.ocr.MlKitLanguage
import com.amresalehin.emregallery.ocr.MlKitOcr
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * On-device scanned-PDF OCR fallback using Android's built-in [PdfRenderer] and [MlKitOcr].
 *
 * Triggered only when [com.amresalehin.emregallery.files.FileContentSearchEngine.extractPdfText]
 * yields near-empty text (< [MIN_EMBEDDED_TEXT_CHARS] chars), keeping text-based PDFs fast
 * while making scanned PDFs searchable in the unified knowledge index.
 */
object PdfOcrExtractor {

    const val MIN_EMBEDDED_TEXT_CHARS = 40
    const val DEFAULT_MAX_PAGES = 5
    private const val MAX_RENDER_EDGE_PX = 1600
    private const val OCR_TIMEOUT_SECONDS = 15L

    /**
     * Renders up to [maxPages] pages of [pdfFile] and runs on-device ML Kit OCR.
     * Emits `[Page N]` markers so chunked RAG citations can point to exact pages.
     */
    fun extractTextFromScannedPdf(
        context: Context,
        pdfFile: File,
        maxPages: Int = DEFAULT_MAX_PAGES,
        language: MlKitLanguage = MlKitLanguage.LATIN
    ): String {
        if (!pdfFile.exists() || !pdfFile.isFile || !pdfFile.canRead() || maxPages <= 0) {
            return ""
        }
        return runCatching {
            val sb = StringBuilder()
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val pagesToScan = min(renderer.pageCount, maxPages)
                    if (pagesToScan <= 0) return ""
                    val recognizer = MlKitOcr.getRecognizer(language)

                    for (pageIndex in 0 until pagesToScan) {
                        renderer.openPage(pageIndex).use { page ->
                            val rawW = max(1, page.width)
                            val rawH = max(1, page.height)
                            val longest = max(rawW, rawH).toFloat()
                            val scale = if (longest > MAX_RENDER_EDGE_PX) {
                                MAX_RENDER_EDGE_PX / longest
                            } else {
                                // Upscale small PDF points (72 DPI) up to ~2x for crisp OCR, capped at MAX_RENDER_EDGE_PX.
                                min(2.0f, MAX_RENDER_EDGE_PX / longest)
                            }
                            val targetW = max(1, (rawW * scale).roundToInt())
                            val targetH = max(1, (rawH * scale).roundToInt())

                            val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bitmap).drawColor(Color.WHITE)
                                page.render(
                                    bitmap,
                                    null,
                                    null,
                                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                                )
                                val inputImage = InputImage.fromBitmap(bitmap, 0)
                                val recognized = Tasks.await(
                                    recognizer.process(inputImage),
                                    OCR_TIMEOUT_SECONDS,
                                    TimeUnit.SECONDS
                                )
                                val pageText = recognized?.text?.trim().orEmpty()
                                if (pageText.isNotEmpty()) {
                                    if (sb.isNotEmpty()) sb.append("\n\n")
                                    sb.append("[Page ").append(pageIndex + 1).append("]\n")
                                    sb.append(pageText)
                                }
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                }
            }
            sb.toString().trim()
        }.getOrDefault("")
    }
}

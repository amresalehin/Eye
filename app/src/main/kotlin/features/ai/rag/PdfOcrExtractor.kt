package com.amresalehin.emregallery.ai.rag

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import com.amresalehin.emregallery.core.preferences.EmreLimitsConfig
import com.amresalehin.emregallery.core.preferences.EmreLimitsStore
import android.os.ParcelFileDescriptor
import android.net.Uri
import com.amresalehin.emregallery.core.preferences.AiConfig
import com.amresalehin.emregallery.ai.ocr.vlm.LocalVlmVisionAnalyzer
import java.io.FileOutputStream
import com.amresalehin.emregallery.ai.ocr.MlKitLanguage
import com.amresalehin.emregallery.ai.ocr.MlKitOcr
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.notes.*

/**
 * On-device scanned-PDF OCR fallback using Android's built-in [PdfRenderer] and [MlKitOcr].
 *
 * Triggered only when [com.amresalehin.emregallery.files.FileContentSearchEngine.extractPdfText]
 * yields near-empty text (< [MIN_EMBEDDED_TEXT_CHARS] chars), keeping text-based PDFs fast
 * while making scanned PDFs searchable in the unified knowledge index.
 */
object PdfOcrExtractor {

    const val MIN_EMBEDDED_TEXT_CHARS = 40
    const val DEFAULT_MAX_PAGES = Int.MAX_VALUE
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
                    val configuredPages = EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(context).pdfOcrMaxPages)
                    val effectiveMax = if (maxPages == DEFAULT_MAX_PAGES) configuredPages else maxPages
                    val pagesToScan = min(renderer.pageCount, effectiveMax)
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

    /**
     * Captions charts, diagrams, tables, and complex figures in up to [maxPages] PDF pages
     * using an already-installed on-device general-vision model (Florence-2 ONNX or llama.cpp VLM).
     * Skips plain white text-only pages using a fast sampled visual-density check.
     * Emits `[Page N — Visual/Diagram]` markers so RAG citations and the graph link to exact pages.
     */
    fun extractVisualDiagramCaptions(
        context: Context,
        pdfFile: File,
        maxPages: Int = DEFAULT_MAX_PAGES
    ): String {
        if (!pdfFile.exists() || !pdfFile.isFile || !pdfFile.canRead() || maxPages <= 0) {
            return ""
        }
        val appCtx = context.applicationContext
        val visionProfile = runCatching {
            LocalVlmVisionAnalyzer.installedVisionProviderProfiles(appCtx).firstOrNull()
        }.getOrNull() ?: return ""
        val model = runCatching {
            LocalVlmVisionAnalyzer.resolveModel(visionProfile.baseUrl, visionProfile.modelId)
        }.getOrNull() ?: return ""
        if (!model.supportsGeneralVision) return ""

        val config = AiConfig(
            enabled = true,
            baseUrl = visionProfile.baseUrl,
            modelId = visionProfile.modelId
        )
        val prompt = "Describe any charts, diagrams, tables, graphs, or visual figures on this PDF page concisely, preserving key labels and numbers. Reply NONE if it is plain text only."
        val tmpFile = File(appCtx.cacheDir, "pdf_vlm_page_${pdfFile.name.hashCode()}_${System.nanoTime()}.jpg")

        return runCatching {
            val sb = StringBuilder()
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val configuredPages = EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(context).pdfOcrMaxPages)
                    val effectiveMax = if (maxPages == DEFAULT_MAX_PAGES) configuredPages else maxPages
                    val pagesToScan = min(renderer.pageCount, effectiveMax)
                    if (pagesToScan <= 0) return ""
                    for (pageIndex in 0 until pagesToScan) {
                        renderer.openPage(pageIndex).use { page ->
                            val rawW = max(1, page.width)
                            val rawH = max(1, page.height)
                            val longest = max(rawW, rawH).toFloat()
                            val scale = min(1.5f, 1024f / longest)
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
                                if (!hasRichVisualContent(bitmap)) continue
                                FileOutputStream(tmpFile).use { fos ->
                                    bitmap.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                                }
                                val caption = runCatching {
                                    LocalVlmVisionAnalyzer.extractMultimodalKnowledge(
                                        context = appCtx,
                                        mediaUri = Uri.fromFile(tmpFile).toString(),
                                        prompt = prompt,
                                        config = config
                                    ).trim()
                                }.getOrDefault("")
                                if (caption.isNotBlank() && !caption.equals("NONE", ignoreCase = true)) {
                                    if (sb.isNotEmpty()) sb.append("\n\n")
                                    sb.append("[Page ").append(pageIndex + 1).append(" — Visual/Diagram]\n")
                                    sb.append(caption)
                                }
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                }
            }
            sb.toString().trim()
        }.getOrDefault("").also {
            runCatching { if (tmpFile.exists()) tmpFile.delete() }
        }
    }

    /**
     * Fast sampled check for non-monochrome visual regions (charts, photos, colored diagrams).
     * Samples a coarse 24x24 grid so plain black-on-white text pages skip VLM inference instantly.
     */
    private fun hasRichVisualContent(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 32 || h < 32) return false
        val stepX = max(1, w / 24)
        val stepY = max(1, h / 24)
        var colorfulOrShaded = 0
        var total = 0
        var y = stepY / 2
        while (y < h) {
            var x = stepX / 2
            while (x < w) {
                val px = bitmap.getPixel(x, y)
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val sat = maxC - minC
                val isMidTone = maxC in 35..225 && minC in 35..225
                if (sat >= 24 || isMidTone) colorfulOrShaded++
                total++
                x += stepX
            }
            y += stepY
        }
        return total > 0 && colorfulOrShaded.toFloat() / total.toFloat() >= 0.08f
    }
}

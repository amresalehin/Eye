package com.amresalehin.emregallery.ocr.vlm

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.amresalehin.emregallery.face.FaceImageDecoder
import com.amresalehin.emregallery.ocr.OcrLanguageResult
import com.amresalehin.emregallery.ocr.OcrResultStatus
import java.io.File

/**
 * Tier-2 on-demand "Deep Read / Copy All" OCR engine.
 *
 * Reconstructs complex multi-column documents, tables, formulas, and messy handwriting
 * into clean Markdown using an optional downloaded GGUF VLM (GLM-OCR 0.9B or PaddleOCR-VL 1.6).
 * Results are stored under `engine_id = "deep_read_vlm"` so they coexist cleanly with
 * Tier-1 (PP-OCRv5 / ML Kit / Tesseract) results and are automatically indexed into FTS5.
 */
object DeepReadOcrEngine {

    const val ENGINE_ID = "deep_read_vlm"
    const val LANGUAGE_CODE = "markdown"
    private const val MAX_VLM_IMAGE_DIMENSION = 1600
    private const val DEFAULT_MAX_TOKENS = 1024
    private const val DEFAULT_THREADS = 4

    const val DEFAULT_PROMPT =
        "Extract all text, tables, mathematical formulas, and handwritten notes from this image " +
            "verbatim as clean Markdown. Preserve reading order and layout without adding commentary."

    fun recognizeDocument(
        context: Context,
        uri: Uri,
        model: DeepReadModel = DeepReadModelManager.getSelectedModel(context),
        backend: DeepReadBackend = LlamaCppBridge
    ): OcrLanguageResult {
        if (!DeepReadModelManager.isModelInstalled(context, model)) {
            return OcrLanguageResult(
                languageCode = LANGUAGE_CODE,
                languageName = "Deep Read (${model.shortName})",
                engine = ENGINE_ID,
                status = OcrResultStatus.FAILED,
                errorMessage = "${model.title} is not downloaded. Install it in OCR Settings → Tier 2 Deep Read.",
                modelId = model.id
            )
        }
        if (!backend.isAvailable()) {
            return OcrLanguageResult(
                languageCode = LANGUAGE_CODE,
                languageName = "Deep Read (${model.shortName})",
                engine = ENGINE_ID,
                status = OcrResultStatus.FAILED,
                errorMessage = "On-device llama.cpp runtime is not bundled in this APK yet.",
                modelId = model.id
            )
        }

        val tempImage = File(context.cacheDir, "deep_read_${System.currentTimeMillis()}.jpg")
        try {
            val decoded = FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension = MAX_VLM_IMAGE_DIMENSION)
                ?: error("Could not decode image for Deep Read.")
            try {
                tempImage.outputStream().use { out ->
                    decoded.bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                }
            } finally {
                decoded.bitmap.recycle()
            }

            val markdown = backend.extractDocument(
                modelPath = DeepReadModelManager.ggufFile(context, model).absolutePath,
                mmprojPath = DeepReadModelManager.mmprojFile(context, model).absolutePath,
                imagePath = tempImage.absolutePath,
                prompt = DEFAULT_PROMPT,
                maxTokens = DEFAULT_MAX_TOKENS,
                threads = DEFAULT_THREADS
            ).trim()

            return OcrLanguageResult(
                languageCode = LANGUAGE_CODE,
                languageName = "Deep Read (${model.shortName})",
                engine = ENGINE_ID,
                status = if (markdown.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
                text = markdown,
                modelId = model.id
            )
        } catch (error: Exception) {
            return OcrLanguageResult(
                languageCode = LANGUAGE_CODE,
                languageName = "Deep Read (${model.shortName})",
                engine = ENGINE_ID,
                status = OcrResultStatus.FAILED,
                errorMessage = error.localizedMessage ?: error.message ?: "Deep Read extraction failed.",
                modelId = model.id
            )
        } finally {
            runCatching { tempImage.delete() }
        }
    }
}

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
    private const val MAX_VLM_IMAGE_DIMENSION = 960
    private const val MIN_VLM_IMAGE_DIMENSION = 56
    private const val DEFAULT_MAX_TOKENS = 1024
    private const val DEFAULT_THREADS = 4

    const val DEFAULT_PROMPT = "Text Recognition:"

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

        val modelPath = DeepReadModelManager.ggufFile(context, model).absolutePath
        val mmprojPath = DeepReadModelManager.mmprojFile(context, model).absolutePath
        val prompt = model.defaultPrompt
        var tempImage: File? = null

        try {
            val decoded = FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension = MAX_VLM_IMAGE_DIMENSION)
                ?: error("Could not decode image for Deep Read.")

            val preparedBitmap = ensureSupportedDimensions(decoded.bitmap)
            if (preparedBitmap !== decoded.bitmap) {
                decoded.bitmap.recycle()
            }

            val markdown = if (backend === LlamaCppBridge && LlamaCppBridge.customBackend == null) {
                val width = preparedBitmap.width
                val height = preparedBitmap.height
                val rgbBytes = try {
                    LlamaCppBridge.bitmapToRgbBytes(preparedBitmap)
                } finally {
                    preparedBitmap.recycle()
                }
                backend.extractDocumentRgb(
                    modelPath = modelPath,
                    mmprojPath = mmprojPath,
                    rgbBytes = rgbBytes,
                    width = width,
                    height = height,
                    prompt = prompt,
                    maxTokens = DEFAULT_MAX_TOKENS,
                    threads = DEFAULT_THREADS
                ).trim()
            } else {
                val jpegFile = File(context.cacheDir, "deep_read_${System.currentTimeMillis()}.jpg")
                tempImage = jpegFile
                try {
                    jpegFile.outputStream().use { out ->
                        preparedBitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                    }
                } finally {
                    preparedBitmap.recycle()
                }
                backend.extractDocument(
                    modelPath = modelPath,
                    mmprojPath = mmprojPath,
                    imagePath = jpegFile.absolutePath,
                    prompt = prompt,
                    maxTokens = DEFAULT_MAX_TOKENS,
                    threads = DEFAULT_THREADS
                ).trim()
            }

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
            tempImage?.let { file -> runCatching { file.delete() } }
        }
    }

    private fun ensureSupportedDimensions(bitmap: Bitmap): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return bitmap
        if (w in MIN_VLM_IMAGE_DIMENSION..MAX_VLM_IMAGE_DIMENSION &&
            h in MIN_VLM_IMAGE_DIMENSION..MAX_VLM_IMAGE_DIMENSION
        ) {
            return bitmap
        }
        val scaleUp = maxOf(
            if (w < MIN_VLM_IMAGE_DIMENSION) MIN_VLM_IMAGE_DIMENSION.toFloat() / w else 1f,
            if (h < MIN_VLM_IMAGE_DIMENSION) MIN_VLM_IMAGE_DIMENSION.toFloat() / h else 1f
        )
        val scaleDown = minOf(
            if (w > MAX_VLM_IMAGE_DIMENSION) MAX_VLM_IMAGE_DIMENSION.toFloat() / w else 1f,
            if (h > MAX_VLM_IMAGE_DIMENSION) MAX_VLM_IMAGE_DIMENSION.toFloat() / h else 1f
        )
        val scale = if (scaleDown < 1f) scaleDown else scaleUp
        val targetW = (w * scale).toInt().coerceIn(MIN_VLM_IMAGE_DIMENSION, MAX_VLM_IMAGE_DIMENSION)
        val targetH = (h * scale).toInt().coerceIn(MIN_VLM_IMAGE_DIMENSION, MAX_VLM_IMAGE_DIMENSION)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }
}

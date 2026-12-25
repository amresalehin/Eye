package com.amresalehin.emregallery.intelligence.ocr.vlm

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.amresalehin.emregallery.people.engine.FaceImageDecoder
import com.amresalehin.emregallery.intelligence.ocr.OcrLanguageResult
import com.amresalehin.emregallery.intelligence.ocr.OcrOrientationHelper
import com.amresalehin.emregallery.intelligence.ocr.OcrResultStatus
import java.io.File
import kotlin.math.roundToInt

/**
 * Tier-2 on-demand "Deep Read / Copy All" OCR engine.
 *
 * Reconstructs complex multi-column documents, tables, formulas, and messy handwriting
 * into clean Markdown using an optional downloaded GGUF VLM (GLM-OCR 0.9B, PaddleOCR-VL 1.6,
 * or LFM2.5-VL 450M). Results are stored under `engine_id = "deep_read_vlm"` so they coexist
 * cleanly with Tier-1 (PP-OCRv5 / ML Kit / Tesseract) results and are automatically indexed into FTS5.
 */
object DeepReadOcrEngine {

    const val ENGINE_ID = "deep_read_vlm"
    const val LANGUAGE_CODE = "markdown"
    private const val MAX_VLM_IMAGE_DIMENSION = 1920
    private const val MAX_VLM_LONG_SCREENSHOT_DIMENSION = 2240
    private const val DEFAULT_MAX_TOKENS = 0 // 0 = use full remaining model context
    private const val DEFAULT_THREADS = 4

    const val DEFAULT_PROMPT = "Text Recognition:"

    fun recognizeDocument(
        context: Context,
        uri: Uri,
        model: DeepReadModel = DeepReadModelManager.getSelectedModel(context),
        backend: DeepReadBackend = LlamaCppBridge
    ): OcrLanguageResult {
        if (model.supportsGeneralVision) {
            return OcrLanguageResult(
                languageCode = LANGUAGE_CODE,
                languageName = "Deep Read (${model.shortName})",
                engine = ENGINE_ID,
                status = OcrResultStatus.FAILED,
                errorMessage = "${model.shortName} is a general LLM. Use GLM-OCR or PaddleOCR-VL for Deep Read, or AI OCR to enrich existing text.",
                modelId = model.id
            )
        }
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

        val bitmap = try {
            decodeSharpDocumentBitmap(context, uri, maxDimension = MAX_VLM_IMAGE_DIMENSION)
                ?: error("Could not decode image for Deep Read.")
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            return OcrLanguageResult(
                languageCode = LANGUAGE_CODE,
                languageName = "Deep Read (${model.shortName})",
                engine = ENGINE_ID,
                status = OcrResultStatus.FAILED,
                errorMessage = error.localizedMessage ?: error.message ?: "Could not decode image for Deep Read.",
                modelId = model.id
            )
        }
        return try {
            recognizeDocument(context, bitmap, model, backend)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    /**
     * Runs Deep Read VLM OCR directly on a caller-owned [bitmap] (used by video OCR).
     * Never recycles [bitmap].
     */
    fun recognizeDocument(
        context: Context,
        bitmap: Bitmap,
        model: DeepReadModel = DeepReadModelManager.getSelectedModel(context),
        backend: DeepReadBackend = LlamaCppBridge
    ): OcrLanguageResult {
        if (model.supportsGeneralVision) {
            return OcrLanguageResult(
                languageCode = LANGUAGE_CODE,
                languageName = "Deep Read (${model.shortName})",
                engine = ENGINE_ID,
                status = OcrResultStatus.FAILED,
                errorMessage = "${model.shortName} is a general LLM. Use GLM-OCR or PaddleOCR-VL for Deep Read, or AI OCR to enrich existing text.",
                modelId = model.id
            )
        }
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
        val prompt = DeepReadModelManager.resolveOcrPrompt(context, model)
        var tempImage: File? = null
        var ownedScaled: Bitmap? = null
        var ownedRotated: Bitmap? = null

        try {
            val longest = maxOf(bitmap.width, bitmap.height)
            val scaledBitmap = if (longest > MAX_VLM_IMAGE_DIMENSION && longest > 0) {
                val scale = MAX_VLM_IMAGE_DIMENSION.toFloat() / longest.toFloat()
                val targetW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
                val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, targetW, targetH, true).also {
                    if (it !== bitmap) ownedScaled = it
                }
            } else {
                bitmap
            }
            val uprightRotation = if (backend === LlamaCppBridge && LlamaCppBridge.customBackend == null) {
                OcrOrientationHelper.detectUprightRotationDegreesForVlm(scaledBitmap)
            } else {
                0
            }
            val workingBitmap = if (uprightRotation != 0) {
                OcrOrientationHelper.rotateClockwise(scaledBitmap, uprightRotation).also {
                    if (it !== scaledBitmap) ownedRotated = it
                }
            } else {
                scaledBitmap
            }

            val markdown = if (backend === LlamaCppBridge && LlamaCppBridge.customBackend == null) {
                val width = workingBitmap.width
                val height = workingBitmap.height
                val rgbBytes = LlamaCppBridge.bitmapToRgbBytes(workingBitmap)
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
                val jpegFile = File.createTempFile("deep_read_", ".jpg", context.cacheDir)
                tempImage = jpegFile
                jpegFile.outputStream().use { out ->
                    workingBitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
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
            if (error is kotlinx.coroutines.CancellationException) throw error
            return OcrLanguageResult(
                languageCode = LANGUAGE_CODE,
                languageName = "Deep Read (${model.shortName})",
                engine = ENGINE_ID,
                status = OcrResultStatus.FAILED,
                errorMessage = error.localizedMessage ?: error.message ?: "Deep Read extraction failed.",
                modelId = model.id
            )
        } finally {
            ownedRotated?.let { rotated -> if (!rotated.isRecycled) rotated.recycle() }
            ownedScaled?.let { scaled -> if (!scaled.isRecycled) scaled.recycle() }
            tempImage?.let { file -> runCatching { file.delete() } }
        }
    }

    /**
     * Decodes a document photo to an exact aspect-preserving long-edge resolution (up to [maxDimension])
     * instead of power-of-2 `sampleSize` downsampling, keeping small body text crisp for VLM OCR.
     */
    private fun decodeSharpDocumentBitmap(
        context: Context,
        uri: Uri,
        maxDimension: Int
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val targetUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                uri.scheme == ContentResolver.SCHEME_CONTENT
            ) {
                runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
            } else {
                uri
            }
            val decoded = runCatching {
                val source = if (uri.scheme == null || uri.scheme == ContentResolver.SCHEME_FILE || uri.scheme == "file") {
                    val file = File(uri.path ?: uri.toString())
                    if (file.exists() && file.canRead()) {
                        ImageDecoder.createSource(file)
                    } else {
                        ImageDecoder.createSource(context.contentResolver, targetUri)
                    }
                } else {
                    ImageDecoder.createSource(context.contentResolver, targetUri)
                }
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val w = info.size.width
                    val h = info.size.height
                    val longest = maxOf(w, h)
                    val shortest = minOf(w, h).coerceAtLeast(1)
                    val effectiveMax = if (longest.toFloat() / shortest.toFloat() >= 2.2f) {
                        maxOf(maxDimension, MAX_VLM_LONG_SCREENSHOT_DIMENSION)
                    } else {
                        maxDimension
                    }
                    if (longest > effectiveMax && longest > 0) {
                        val scale = effectiveMax.toFloat() / longest.toFloat()
                        val targetW = (w * scale).roundToInt().coerceAtLeast(1)
                        val targetH = (h * scale).roundToInt().coerceAtLeast(1)
                        decoder.setTargetSize(targetW, targetH)
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension = maxDimension)?.bitmap
    }
}

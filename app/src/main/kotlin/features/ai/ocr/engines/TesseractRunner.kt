package com.amresalehin.emre.ai.ocr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

/**
 * Executes on-device Tesseract OCR passes (bitmap decoding, orientation probes,
 * single-language and joint-multilingual TessBaseAPI runs, and line bounding-box extraction).
 */
internal object TesseractRecognitionRunner {

    private val engineLock = Any()
    private var cachedEngineKey: String? = null
    private var cachedEngine: TessBaseAPI? = null

    private fun acquireReusableEngine(baseDirPath: String, langSpec: String): TessBaseAPI? {
        val key = "$baseDirPath|$langSpec"
        synchronized(engineLock) {
            if (cachedEngineKey == key && cachedEngine != null) {
                return cachedEngine
            }
            runCatching { cachedEngine?.recycle() }
            cachedEngine = null
            cachedEngineKey = null
            val candidate = TessBaseAPI()
            if (!candidate.init(baseDirPath, langSpec, TessBaseAPI.OEM_LSTM_ONLY)) {
                runCatching { candidate.recycle() }
                return null
            }
            candidate.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            cachedEngine = candidate
            cachedEngineKey = key
            return candidate
        }
    }

    fun close() {
        synchronized(engineLock) {
            runCatching { cachedEngine?.recycle() }
            cachedEngine = null
            cachedEngineKey = null
        }
    }

    /**
     * Processes each selected Tesseract model separately against one decoded bitmap.
     * Engines are created and recycled sequentially to constrain peak native memory.
     */
    fun recognizeResults(
        context: Context,
        uri: Uri,
        languageCodes: List<String>,
        model: TesseractModel = TesseractModel.FAST
    ): List<OcrLanguageResult> {
        val validCodes = languageCodes.distinct().filter { it in TesseractModelManager.supportedLanguages.values }
        require(validCodes.isNotEmpty()) { "Choose at least one supported OCR language." }
        val bitmap = try {
            decodeBitmap(context, uri)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val message = error.localizedMessage ?: error.message ?: "Could not decode image."
            return validCodes.map { code -> OcrLanguageResult(
                languageCode = code,
                languageName = TesseractModelManager.supportedLanguages.entries.firstOrNull { it.value == code }?.key ?: code,
                engine = "tesseract",
                status = OcrResultStatus.FAILED,
                errorMessage = message,
                modelId = model.id
            ) }
        }
        return try {
            recognizeResults(context, bitmap, validCodes, model)
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Recognizes text directly from a caller-owned [bitmap] (used by video OCR and tests).
     * Never recycles [bitmap].
     */
    fun recognizeResults(
        context: Context,
        bitmap: Bitmap,
        languageCodes: List<String>,
        model: TesseractModel = TesseractModel.FAST
    ): List<OcrLanguageResult> {
        val validCodes = languageCodes.distinct().filter { it in TesseractModelManager.supportedLanguages.values }
        require(validCodes.isNotEmpty()) { "Choose at least one supported OCR language." }
        val baseDir = TesseractModelManager.getBaseDir(context, model)
        val tessdataDir = TesseractModelManager.getTessdataDir(context, model)
        if (!tessdataDir.exists() && !tessdataDir.mkdirs()) {
            error("Could not create OCR language-data directory for ${model.title}.")
        }
        val ownedCopy = if (bitmap.config != Bitmap.Config.ARGB_8888) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: return validCodes.map { code ->
                    OcrLanguageResult(
                        languageCode = code,
                        languageName = TesseractModelManager.supportedLanguages.entries.firstOrNull { it.value == code }?.key ?: code,
                        engine = "tesseract",
                        status = OcrResultStatus.FAILED,
                        errorMessage = "Could not prepare frame for Tesseract OCR.",
                        modelId = model.id
                    )
                }
        } else {
            null
        }
        val rawWorking = ownedCopy ?: bitmap
        // Upscale small low-res images so fine-print characters meet Tesseract's optimal cap height.
        val longestRaw = maxOf(rawWorking.width, rawWorking.height)
        val upscaledCopy = if (longestRaw in 64..899) {
            runCatching {
                Bitmap.createScaledBitmap(rawWorking, rawWorking.width * 2, rawWorking.height * 2, true)
            }.getOrNull()
        } else {
            null
        }
        val workingBitmap = upscaledCopy ?: rawWorking
        return try {
            val baseResults = runSingleOrientationPass(
                context = context,
                workingBitmap = workingBitmap,
                validCodes = validCodes,
                baseDir = baseDir,
                tessdataDir = tessdataDir,
                model = model
            )
            val (likelySideways, hasTextLike) = OcrOrientationHelper.analyzeEdgeStructure(workingBitmap)
            val baseHasAnyText = baseResults.any { it.status == OcrResultStatus.SUCCESS && it.text.isNotBlank() }
            if (!baseHasAnyText && !hasTextLike && !likelySideways) {
                return baseResults
            }
            if (!OcrOrientationHelper.needsOrientationFallback(baseResults, likelySideways)) {
                return baseResults
            }

            val baseScore = OcrOrientationHelper.scoreOrientationResults(baseResults)
            var bestResults = baseResults
            var bestScore = baseScore
            var bestDegrees = 0

            for (deg in OcrOrientationHelper.prioritizeCandidateRotations(likelySideways)) {
                val rotated = OcrOrientationHelper.rotateClockwise(workingBitmap, deg)
                val candidateResults = try {
                    runSingleOrientationPass(
                        context = context,
                        workingBitmap = rotated,
                        validCodes = validCodes,
                        baseDir = baseDir,
                        tessdataDir = tessdataDir,
                        model = model
                    )
                } finally {
                    if (rotated !== workingBitmap && !rotated.isRecycled) rotated.recycle()
                }
                val candidateScore = OcrOrientationHelper.scoreOrientationResults(candidateResults)
                if (candidateScore > bestScore && OcrOrientationHelper.isBetterOrientation(candidateScore, baseScore)) {
                    bestScore = candidateScore
                    bestResults = candidateResults
                    bestDegrees = deg
                    if (candidateScore >= OcrOrientationHelper.STRONG_ORIENTATION_SCORE) break
                }
            }

            if (bestDegrees != 0) {
                OcrOrientationHelper.unrotateResults(bestResults, bestDegrees)
            } else {
                bestResults
            }
        } finally {
            if (upscaledCopy != null && upscaledCopy !== rawWorking && !upscaledCopy.isRecycled) upscaledCopy.recycle()
            ownedCopy?.recycle()
        }
    }

    private fun runSingleOrientationPass(
        context: Context,
        workingBitmap: Bitmap,
        validCodes: List<String>,
        baseDir: File,
        tessdataDir: File,
        model: TesseractModel
    ): List<OcrLanguageResult> {
        // When 2+ languages are selected, run Tesseract's native joint multi-language LSTM
        // mode ("eng+ben+hin") in a single pass so mixed-script lines are decoded accurately
        // instead of forcing each single-language LSTM over foreign scripts.
        if (validCodes.size > 1) {
            val jointResult = runJointMultilingualPass(
                context = context,
                workingBitmap = workingBitmap,
                validCodes = validCodes,
                baseDir = baseDir,
                tessdataDir = tessdataDir,
                model = model
            )
            if (jointResult != null) {
                return jointResult
            }
        }

        val sequentialResults = validCodes.map { code ->
            try {
                val dataFile = File(tessdataDir, "$code.traineddata")
                if (!dataFile.isFile || dataFile.length() < 1024) {
                    TesseractModelManager.copyBundledTrainedData(context, code, model, dataFile)
                }
                synchronized(engineLock) {
                    val candidate = acquireReusableEngine(baseDir.absolutePath, code) ?: run {
                        runCatching { dataFile.delete() }
                        error("Tesseract could not initialize the $code model.")
                    }
                    try {
                        candidate.setImage(workingBitmap)
                        val text = candidate.getUTF8Text().orEmpty().trim()
                        val boxes = extractTesseractLineBoxes(candidate, workingBitmap.width, workingBitmap.height)
                        OcrLanguageResult(
                            languageCode = code,
                            languageName = TesseractModelManager.supportedLanguages.entries.firstOrNull { it.value == code }?.key ?: code,
                            engine = "tesseract",
                            status = if (text.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
                            text = text,
                            modelId = model.id,
                            boxes = boxes
                        )
                    } finally {
                        runCatching { candidate.clear() }
                    }
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                close()
                OcrLanguageResult(
                    languageCode = code,
                    languageName = TesseractModelManager.supportedLanguages.entries.firstOrNull { it.value == code }?.key ?: code,
                    engine = "tesseract",
                    status = OcrResultStatus.FAILED,
                    errorMessage = error.localizedMessage ?: error.message ?: "Tesseract recognition failed.",
                    modelId = model.id
                )
            }
        }
        return if (validCodes.size > 1) {
            OcrMultilingualMerger.deduplicateCompetingResults(sequentialResults)
        } else {
            sequentialResults
        }
    }

    private fun runJointMultilingualPass(
        context: Context,
        workingBitmap: Bitmap,
        validCodes: List<String>,
        baseDir: File,
        tessdataDir: File,
        model: TesseractModel
    ): List<OcrLanguageResult>? {
        // Prepare all selected traineddata files; if any fails to download/copy, fall back
        // to per-language execution so working languages still succeed independently.
        for (code in validCodes) {
            val dataFile = File(tessdataDir, "$code.traineddata")
            if (!dataFile.isFile || dataFile.length() < 1024) {
                try {
                    TesseractModelManager.copyBundledTrainedData(context, code, model, dataFile)
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    return null
                }
            }
        }

        val combinedSpec = validCodes.joinToString("+")
        return try {
            synchronized(engineLock) {
                val candidate = acquireReusableEngine(baseDir.absolutePath, combinedSpec) ?: return null
                try {
                    candidate.setImage(workingBitmap)
                    val fullText = candidate.getUTF8Text().orEmpty().trim()
                    val boxes = extractTesseractLineBoxes(candidate, workingBitmap.width, workingBitmap.height)
                    val partitioned = OcrMultilingualMerger.partitionJointBoxesByLanguage(
                        boxes = boxes,
                        languageCodes = validCodes,
                        fullTextFallback = fullText
                    )
                    validCodes.map { code ->
                        val (langText, langBoxes) = partitioned[code] ?: ("" to emptyList())
                        OcrLanguageResult(
                            languageCode = code,
                            languageName = TesseractModelManager.supportedLanguages.entries.firstOrNull { it.value == code }?.key ?: code,
                            engine = "tesseract",
                            status = if (langText.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
                            text = langText,
                            modelId = model.id,
                            boxes = langBoxes
                        )
                    }
                } finally {
                    runCatching { candidate.clear() }
                }
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            close()
            runCatching { android.util.Log.w("TesseractOcr", "Joint multilingual init ($combinedSpec) failed, falling back: ${error.message}", error) }
            null
        }
    }

    /** Compatibility accessor for older callers; results remain separate in the cache. */
    fun recognize(
        context: Context,
        uri: Uri,
        languageCodes: List<String>,
        model: TesseractModel = TesseractModel.FAST
    ): String =
        OcrMultilingualMerger.mergeMultilingualResults(recognizeResults(context, uri, languageCodes, model))
            ?.takeIf { it.hasText }
            ?.text
            .orEmpty()

    private fun extractTesseractLineBoxes(
        api: TessBaseAPI,
        imageWidth: Int,
        imageHeight: Int
    ): List<OcrTextBox> {
        if (imageWidth <= 0 || imageHeight <= 0) return emptyList()
        val iterator = runCatching { api.resultIterator }.getOrNull() ?: return emptyList()
        val boxes = mutableListOf<OcrTextBox>()
        val w = imageWidth.toFloat()
        val h = imageHeight.toFloat()
        try {
            iterator.begin()
            do {
                val lineText = runCatching {
                    iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                }.getOrNull()?.trim().orEmpty()
                if (lineText.isBlank()) continue
                val rect = runCatching {
                    iterator.getBoundingBox(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                }.getOrNull() ?: continue
                if (rect.size < 4) continue
                val left = (rect[0] / w).coerceIn(0f, 1f)
                val top = (rect[1] / h).coerceIn(0f, 1f)
                val right = (rect[2] / w).coerceIn(0f, 1f)
                val bottom = (rect[3] / h).coerceIn(0f, 1f)
                if (right <= left || bottom <= top) continue
                val conf = runCatching {
                    (iterator.confidence(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE) / 100f).coerceIn(0f, 1f)
                }.getOrDefault(0f)
                val box = OcrTextBox(
                    text = lineText,
                    points = listOf(
                        OcrPoint(left, top),
                        OcrPoint(right, top),
                        OcrPoint(right, bottom),
                        OcrPoint(left, bottom)
                    ),
                    confidence = conf
                )
                if (box.isValid) boxes.add(box)
            } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("TesseractOcr", "Box extraction failed: ${e.message}", e) }
        } finally {
            runCatching { iterator.delete() }
        }
        return boxes
    }

    internal fun decodeBitmap(context: Context, uri: Uri): Bitmap {
        val decoded = com.amresalehin.emre.people.engine.FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension = 2200, exactScale = true)
            ?: error("Could not decode image at URI: $uri. Check the file permissions and format.")
        val orientedBitmap = decoded.bitmap

        // Tesseract requires a software ARGB_8888 bitmap
        return if (orientedBitmap.config != Bitmap.Config.ARGB_8888) {
            val softwareBitmap = orientedBitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: run {
                    orientedBitmap.recycle()
                    error("Could not prepare this image for OCR. Try a different image.")
                }
            orientedBitmap.recycle()
            softwareBitmap
        } else {
            orientedBitmap
        }
    }
}

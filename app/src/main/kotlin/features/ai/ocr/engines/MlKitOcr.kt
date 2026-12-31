package com.amresalehin.emre.ai.ocr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.amresalehin.emre.people.engine.FaceImageDecoder
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock

/**
 * On-device Optical Character Recognition powered by Google ML Kit Text Recognition v2.
 * Fully offline, runs on-device neural text recognition supporting multiple scripts:
 * - Latin (English, Spanish, French, German, Italian, Portuguese, Turkish, Polish, Dutch, etc.)
 * - Chinese (Simplified & Traditional)
 * - Devanagari (Hindi, Marathi, Nepali, Sanskrit, etc.)
 * - Japanese (Kanji, Hiragana, Katakana)
 * - Korean (Hangul & Hanja)
 */
object MlKitOcr {

    private val recognizerCache = ConcurrentHashMap<MlKitLanguage, TextRecognizer>()
    private val recognizerRwLock = ReentrantReadWriteLock()
    private val recognizerCreateLock = Any()

    /**
     * Obtains or lazily creates a cached [TextRecognizer] client for the specified [language] script.
     */
    fun getRecognizer(language: MlKitLanguage): TextRecognizer {
        recognizerCache[language]?.let { return it }
        return synchronized(recognizerCreateLock) {
            recognizerCache.getOrPut(language) {
                when (language) {
                    MlKitLanguage.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    MlKitLanguage.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                    MlKitLanguage.DEVANAGARI -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
                    MlKitLanguage.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                    MlKitLanguage.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
                }
            }
        }
    }

    /**
     * Recognizes each selected ML Kit script independently and sequentially.
     */
    fun recognizeResults(
        context: Context,
        uri: Uri,
        languageCodes: Collection<String> = listOf("latin")
    ): List<OcrLanguageResult> {
        val selectedLanguages = MlKitLanguage.resolveSelection(languageCodes)
        var tempBitmap: Bitmap? = null
        val fallbackInputImage = try {
            val decoded = runCatching {
                FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension = 2200, exactScale = true)
            }.getOrElse { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                runCatching { android.util.Log.w("MlKitOcr", "Bounded decode fallback: ${error.message}", error) }
                null
            }
            if (decoded != null) {
                tempBitmap = decoded.bitmap
                null
            } else {
                InputImage.fromFilePath(context, uri)
            }
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            if (error !is Exception && error !is OutOfMemoryError) throw error
            val message = error.localizedMessage ?: error.message ?: "Could not decode image."
            return selectedLanguages.map { lang -> OcrLanguageResult(
                languageCode = lang.code,
                languageName = lang.title,
                engine = "google_mlkit",
                status = OcrResultStatus.FAILED,
                errorMessage = message
            ) }
        }
        return try {
            val decodedBmp = tempBitmap
            if (decodedBmp != null) {
                recognizeBitmapWithOrientationFallback(decodedBmp, 0, selectedLanguages)
            } else if (fallbackInputImage != null) {
                recognizeImageResults(fallbackInputImage, selectedLanguages)
            } else {
                selectedLanguages.map { lang ->
                    OcrLanguageResult(
                        languageCode = lang.code,
                        languageName = lang.title,
                        engine = "google_mlkit",
                        status = OcrResultStatus.FAILED,
                        errorMessage = "Could not decode image."
                    )
                }
            }
        } finally {
            tempBitmap?.recycle()
        }
    }

    fun recognizeResults(
        bitmap: Bitmap,
        rotationDegrees: Int = 0,
        languageCodes: Collection<String> = listOf("latin")
    ): List<OcrLanguageResult> {
        val selectedLanguages = MlKitLanguage.resolveSelection(languageCodes)
        return recognizeBitmapWithOrientationFallback(bitmap, rotationDegrees, selectedLanguages)
    }

    /**
     * Fast orientation probe used by VLM OCR to rotate sideways/upside-down documents
     * upright once before running expensive VLM inference. Returns 0, 90, 180, or 270.
     */
    internal fun detectBestRotationDegrees(bitmap: Bitmap): Int {
        val latinOnly = listOf(MlKitLanguage.LATIN)
        val baseResults = recognizeImageResults(InputImage.fromBitmap(bitmap, 0), latinOnly, timeoutSeconds = 4L)
        if (baseResults.all { it.status == OcrResultStatus.FAILED }) return 0
        val likelySideways = OcrOrientationHelper.isLikelySideways(bitmap)
        if (!OcrOrientationHelper.needsOrientationFallback(baseResults, likelySideways)) {
            return 0
        }
        val baseScore = OcrOrientationHelper.scoreOrientationResults(baseResults)
        var bestDegrees = 0
        var bestScore = baseScore
        for (candidateDeg in OcrOrientationHelper.prioritizeCandidateRotations(likelySideways)) {
            val candidateResults = recognizeImageResults(
                InputImage.fromBitmap(bitmap, candidateDeg),
                latinOnly,
                timeoutSeconds = 4L
            )
            val candidateScore = OcrOrientationHelper.scoreOrientationResults(candidateResults)
            if (candidateScore > bestScore && OcrOrientationHelper.isBetterOrientation(candidateScore, baseScore)) {
                bestScore = candidateScore
                bestDegrees = candidateDeg
                if (candidateScore >= OcrOrientationHelper.STRONG_ORIENTATION_SCORE) break
            }
        }
        return bestDegrees
    }

    private fun recognizeBitmapWithOrientationFallback(
        bitmap: Bitmap,
        baseRotationDegrees: Int,
        languages: List<MlKitLanguage>
    ): List<OcrLanguageResult> {
        val normalizedBase = OcrOrientationHelper.normalizeQuarterTurn(baseRotationDegrees)
        val baseResults = if (normalizedBase == 0) {
            recognizeWithAdaptiveTiling(bitmap, languages)
        } else {
            recognizeImageResults(InputImage.fromBitmap(bitmap, normalizedBase), languages)
        }
        val (likelySideways, hasTextLike) = OcrOrientationHelper.analyzeEdgeStructure(bitmap)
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
        var bestExtraDegrees = 0

        for (extraDeg in OcrOrientationHelper.prioritizeCandidateRotations(likelySideways)) {
            val totalRotation = (normalizedBase + extraDeg) % 360
            val candidateResults = recognizeImageResults(InputImage.fromBitmap(bitmap, totalRotation), languages)
            val candidateScore = OcrOrientationHelper.scoreOrientationResults(candidateResults)
            if (candidateScore > bestScore && OcrOrientationHelper.isBetterOrientation(candidateScore, baseScore)) {
                bestScore = candidateScore
                bestResults = candidateResults
                bestExtraDegrees = extraDeg
                if (candidateScore >= OcrOrientationHelper.STRONG_ORIENTATION_SCORE) break
            }
        }

        return if (bestExtraDegrees != 0) {
            OcrOrientationHelper.unrotateResults(bestResults, bestExtraDegrees)
        } else {
            bestResults
        }
    }

    /** Compatibility accessor for older consumers. New indexing and viewer UI use records. */
    fun recognize(
        context: Context,
        uri: Uri,
        languageCodes: Collection<String> = listOf("latin")
    ): String =
        OcrMultilingualMerger.mergeMultilingualResults(recognizeResults(context, uri, languageCodes))
            ?.takeIf { it.hasText }
            ?.text
            .orEmpty()

    private fun recognizeWithAdaptiveTiling(
        bitmap: Bitmap,
        languages: List<MlKitLanguage>
    ): List<OcrLanguageResult> {
        val fullPass = recognizeImageResults(InputImage.fromBitmap(bitmap, 0), languages)
        val longSide = maxOf(bitmap.width, bitmap.height)
        val shortSide = minOf(bitmap.width, bitmap.height).coerceAtLeast(1)
        // Only run extra tiles on extreme-aspect-ratio long screenshots or ultra-wide banners.
        if (longSide.toFloat() / shortSide.toFloat() < 2.2f) return fullPass

        val tiles = OcrOrientationHelper.computeAdaptiveTiles(
            width = bitmap.width,
            height = bitmap.height,
            minTriggerSide = 1400,
            maxTileSide = 1280,
            overlapRatio = 0.16f,
            maxTiles = Int.MAX_VALUE
        )
        if (tiles.isEmpty()) return fullPass

        val boxesByLang = LinkedHashMap<String, MutableList<OcrTextBox>>()
        for (res in fullPass) {
            boxesByLang.getOrPut(res.languageCode) { ArrayList() }.addAll(res.boxes)
        }

        for (tile in tiles) {
            if (tile.width < 32 || tile.height < 32) continue
            val crop = runCatching {
                Bitmap.createBitmap(bitmap, tile.left, tile.top, tile.width, tile.height)
            }.getOrNull() ?: continue
            val tileRes = try {
                recognizeImageResults(InputImage.fromBitmap(crop, 0), languages)
            } finally {
                if (crop !== bitmap && !crop.isRecycled) crop.recycle()
            }
            for (res in tileRes) {
                if (res.status != OcrResultStatus.SUCCESS) continue
                val targetList = boxesByLang.getOrPut(res.languageCode) { ArrayList() }
                for (box in res.boxes) {
                    val mappedPts = OcrOrientationHelper.mapTilePolygonToFull(
                        box.points, tile, bitmap.width, bitmap.height
                    )
                    targetList.add(box.copy(points = mappedPts))
                }
            }
        }

        return fullPass.map { res ->
            val mergedBoxes = OcrOrientationHelper.deduplicateTileBoxes(boxesByLang[res.languageCode].orEmpty())
            val mergedText = mergedBoxes.joinToString("\n") { it.text }.trim()
            if (mergedBoxes.isEmpty()) {
                res
            } else {
                res.copy(
                    status = OcrResultStatus.SUCCESS,
                    text = mergedText,
                    boxes = mergedBoxes
                )
            }
        }
    }

    private fun recognizeImageResults(
        inputImage: InputImage,
        languages: List<MlKitLanguage>,
        timeoutSeconds: Long = 45L
    ): List<OcrLanguageResult> {
        val uprightWidth = if (inputImage.rotationDegrees == 90 || inputImage.rotationDegrees == 270) {
            inputImage.height
        } else {
            inputImage.width
        }
        val uprightHeight = if (inputImage.rotationDegrees == 90 || inputImage.rotationDegrees == 270) {
            inputImage.width
        } else {
            inputImage.height
        }
        val readLock = recognizerRwLock.readLock()
        readLock.lock()
        return try {
            val rawResults = languages.map { language ->
                try {
                    val recognizer = getRecognizer(language)
                    val result = Tasks.await(recognizer.process(inputImage), timeoutSeconds, TimeUnit.SECONDS)
                    val text = result.text.trim()
                    val boxes = extractLineBoxes(result, uprightWidth, uprightHeight)
                    OcrLanguageResult(
                        languageCode = language.code,
                        languageName = language.title,
                        engine = "google_mlkit",
                        status = if (text.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
                        text = text,
                        boxes = boxes
                    )
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    if (error is InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw kotlinx.coroutines.CancellationException("ML Kit recognition interrupted")
                    }
                    OcrLanguageResult(
                        languageCode = language.code,
                        languageName = language.title,
                        engine = "google_mlkit",
                        status = OcrResultStatus.FAILED,
                        errorMessage = error.localizedMessage ?: error.message ?: "ML Kit recognition failed."
                    )
                }
            }
            if (languages.size > 1) {
                OcrMultilingualMerger.deduplicateCompetingResults(rawResults)
            } else {
                rawResults
            }
        } finally {
            readLock.unlock()
        }
    }

    internal fun extractLineBoxes(
        result: Text,
        uprightWidth: Int,
        uprightHeight: Int
    ): List<OcrTextBox> {
        if (uprightWidth <= 0 || uprightHeight <= 0) return emptyList()
        val w = uprightWidth.toFloat()
        val h = uprightHeight.toFloat()
        return buildList {
            for (block in result.textBlocks) {
                for (line in block.lines) {
                    val lineText = line.text.trim()
                    if (lineText.isEmpty()) continue
                    val corners = line.cornerPoints
                    val points = if (corners != null && corners.size >= 3) {
                        corners.map { pt ->
                            OcrPoint(
                                x = (pt.x / w).coerceIn(0f, 1f),
                                y = (pt.y / h).coerceIn(0f, 1f)
                            )
                        }
                    } else {
                        val rect = line.boundingBox ?: continue
                        listOf(
                            OcrPoint((rect.left / w).coerceIn(0f, 1f), (rect.top / h).coerceIn(0f, 1f)),
                            OcrPoint((rect.right / w).coerceIn(0f, 1f), (rect.top / h).coerceIn(0f, 1f)),
                            OcrPoint((rect.right / w).coerceIn(0f, 1f), (rect.bottom / h).coerceIn(0f, 1f)),
                            OcrPoint((rect.left / w).coerceIn(0f, 1f), (rect.bottom / h).coerceIn(0f, 1f))
                        )
                    }
                    val rawConfidence: Float? = line.confidence
                    val confidence = rawConfidence
                        ?.takeIf { it.isFinite() && it in 0f..1f }
                        ?: 1f
                    add(OcrTextBox(text = lineText, points = points, confidence = confidence))
                }
            }
        }
    }

    /**
     * Releases cached recognizer resources.
     */
    fun close() {
        val writeLock = recognizerRwLock.writeLock()
        writeLock.lock()
        try {
            recognizerCache.values.forEach { recognizer ->
                runCatching { recognizer.close() }
            }
            recognizerCache.clear()
        } finally {
            writeLock.unlock()
        }
    }
}

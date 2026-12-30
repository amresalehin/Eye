package com.amresalehin.emre.ai.ocr

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel
import com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
import com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Adaptive frame sampling policy for video OCR.
 */
object VideoOcrFrameSamplingPolicy {

    const val MAX_SAMPLED_FRAMES = 16
    const val MAX_DEEP_READ_FRAMES = 8
    const val MIN_SAMPLED_FRAMES = 1
    const val MAX_FRAME_DIMENSION = 1280
    const val MAX_VIDEO_OCR_BUDGET_MS = 40_000L

    /**
     * Computes deterministic frame sample timestamps in microseconds for a video of [durationMillis].
     */
    fun sampleTimestampsMicros(
        durationMillis: Long,
        maxFrames: Int = MAX_SAMPLED_FRAMES
    ): List<Long> {
        val safeMax = maxFrames.coerceIn(1, 256)
        if (durationMillis <= 0L) {
            return listOf(500_000L)
        }
        val durationUs = durationMillis * 1000L
        if (durationMillis <= 2_000L) {
            return listOf((durationUs / 2L).coerceAtLeast(0L))
        }

        val intervalMs = when {
            durationMillis <= 10_000L -> 2_000L
            durationMillis <= 60_000L -> 4_000L
            durationMillis <= 180_000L -> 8_000L
            else -> max(10_000L, durationMillis / safeMax)
        }

        val desiredCount = ((durationMillis / intervalMs).toInt() + 1)
            .coerceIn(MIN_SAMPLED_FRAMES, safeMax)

        // Skip exact 0ms (often black fade-in) and exact end (often black fade-out).
        val startMs = min(500L, durationMillis / 10L)
        val endMs = max(startMs, durationMillis - min(500L, durationMillis / 10L))
        if (desiredCount == 1 || endMs <= startMs) {
            return listOf(((startMs + endMs) / 2L) * 1000L)
        }

        val stepMs = (endMs - startMs).toDouble() / (desiredCount - 1).toDouble()
        return (0 until desiredCount).map { i ->
            val tMs = (startMs + i * stepMs).roundToLong().coerceIn(0L, durationMillis)
            tMs * 1000L
        }.distinct()
    }
}

/**
 * Deduplicates and merges OCR text extracted across sequential sampled video frames.
 */
object VideoOcrTextMerger {

    private val whitespaceRegex = Regex("\\s+")
    private val edgePunctuationRegex = Regex("^[\\p{Punct}\\s]+|[\\p{Punct}\\s]+$")

    internal fun normalizeLine(line: String): String =
        line.trim()
            .replace(whitespaceRegex, " ")
            .replace(edgePunctuationRegex, "")
            .lowercase(Locale.ROOT)

    /**
     * Merges chronologically ordered per-frame OCR texts into clean deduplicated lines.
     *
     * Handles repeated static captions/slides across frames as well as progressive
     * subtitle/typing reveals where a later frame contains a superset of the previous line.
     */
    fun mergeFrameTexts(frameTexts: List<String>): String {
        if (frameTexts.isEmpty()) return ""
        val keptLines = mutableListOf<String>()
        val keptNormalized = mutableListOf<String>()
        val seenNormalized = LinkedHashSet<String>()

        for (frameText in frameTexts) {
            if (frameText.isBlank()) continue
            val lines = frameText.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            for (line in lines) {
                val norm = normalizeLine(line)
                if (norm.isEmpty()) continue
                if (norm in seenNormalized) continue

                // Skip partial duplicates already contained in a previously captured line
                // (require >= 8 chars or >= 60% of the existing line so distinct short tokens are kept).
                if (norm.length >= 4 && keptNormalized.any { existing ->
                        existing.contains(norm) && (norm.length >= 8 || norm.length * 10 >= existing.length * 6)
                    }) {
                    continue
                }

                // If this line expands the immediately preceding line (e.g. progressive caption),
                // replace the shorter predecessor so we don't duplicate fragments.
                val lastIdx = keptNormalized.lastIndex
                if (lastIdx >= 0) {
                    val prevNorm = keptNormalized[lastIdx]
                    if (prevNorm.length >= 4 && norm.contains(prevNorm)) {
                        seenNormalized.remove(prevNorm)
                        keptLines[lastIdx] = line
                        keptNormalized[lastIdx] = norm
                        seenNormalized.add(norm)
                        continue
                    }
                }

                keptLines.add(line)
                keptNormalized.add(norm)
                seenNormalized.add(norm)
            }
        }
        return keptLines.joinToString("\n")
    }
}

/**
 * End-to-end video OCR recognizer supporting all 4 OCR engines:
 * - Google ML Kit (`google_mlkit`)
 * - PP-OCRv5 Mobile (`pp_ocrv5`)
 * - Tesseract (`tesseract` Fast/Best)
 * - AI Text Reader (`deep_read_vlm`)
 *
 * Samples representative frames with [MediaMetadataRetriever], runs the selected engine's
 * bitmap recognizer on each frame while immediately recycling bitmaps to bound peak memory,
 * and merges deduplicated text per language into standard [OcrLanguageResult] records.
 */
object VideoOcrRecognizer {

    fun recognizeVideo(
        context: Context,
        uri: Uri,
        durationMillis: Long = 0L,
        engineId: String,
        languageCodes: Collection<String>,
        tesseractModel: TesseractModel = TesseractModel.FAST,
        vlmOcrModel: VlmOcrModel = VlmModelManager.getSelectedModel(context)
    ): List<OcrLanguageResult> {
        val resolvedEngine = OcrEngine.fromId(engineId)
        val expectedSlots = resolveExpectedSlots(
            engine = resolvedEngine,
            languageCodes = languageCodes,
            tesseractModel = tesseractModel,
            vlmOcrModel = vlmOcrModel
        )
        val maxFrames = if (resolvedEngine == OcrEngine.VLM_OCR) {
            VideoOcrFrameSamplingPolicy.MAX_DEEP_READ_FRAMES
        } else {
            VideoOcrFrameSamplingPolicy.MAX_SAMPLED_FRAMES
        }

        val retriever = MediaMetadataRetriever()
        val perFrameResults = mutableListOf<List<OcrLanguageResult>>()
        var decodedFrameCount = 0
        var decodeError: String? = null

        try {
            setRetrieverDataSource(context, retriever, uri)
            val metaDuration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?: durationMillis
            val timestampsUs = VideoOcrFrameSamplingPolicy.sampleTimestampsMicros(
                durationMillis = metaDuration,
                maxFrames = maxFrames
            )

            val deadlineMs = System.currentTimeMillis() + VideoOcrFrameSamplingPolicy.MAX_VIDEO_OCR_BUDGET_MS
            for (tsUs in timestampsUs) {
                if (Thread.currentThread().isInterrupted || System.currentTimeMillis() >= deadlineMs) break
                val frame = extractScaledFrame(retriever, tsUs) ?: continue
                decodedFrameCount++
                try {
                    val frameResults = recognizeFrame(
                        context = context,
                        bitmap = frame,
                        engine = resolvedEngine,
                        languageCodes = languageCodes,
                        tesseractModel = tesseractModel,
                        vlmOcrModel = vlmOcrModel
                    )
                    perFrameResults.add(frameResults)
                } finally {
                    if (!frame.isRecycled) frame.recycle()
                }
            }

            // Fallback: if none of the sampled timestamps yielded a sync frame, try time 0.
            if (decodedFrameCount == 0) {
                val fallbackFrame = extractScaledFrame(retriever, 0L)
                if (fallbackFrame != null) {
                    decodedFrameCount++
                    try {
                        val frameResults = recognizeFrame(
                            context = context,
                            bitmap = fallbackFrame,
                            engine = resolvedEngine,
                            languageCodes = languageCodes,
                            tesseractModel = tesseractModel,
                            vlmOcrModel = vlmOcrModel
                        )
                        perFrameResults.add(frameResults)
                    } finally {
                        if (!fallbackFrame.isRecycled) fallbackFrame.recycle()
                    }
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (error !is Exception && error !is OutOfMemoryError) throw error
            decodeError = error.localizedMessage ?: error.message ?: "Could not decode video frames."
            runCatching { android.util.Log.w("VideoOcrRecognizer", "Video OCR failed: ${error.message}", error) }
        } finally {
            runCatching { retriever.release() }
        }

        if (decodedFrameCount == 0) {
            val message = decodeError ?: "Could not extract any decodable frames from video."
            return expectedSlots.map { slot ->
                slot.copy(
                    status = OcrResultStatus.FAILED,
                    text = "",
                    errorMessage = message,
                    boxes = emptyList()
                )
            }
        }

        return mergeLanguageResults(expectedSlots, perFrameResults)
    }

    internal fun resolveExpectedSlots(
        engine: OcrEngine,
        languageCodes: Collection<String>,
        tesseractModel: TesseractModel = TesseractModel.FAST,
        vlmOcrModel: VlmOcrModel = VlmOcrModel.DEFAULT
    ): List<OcrLanguageResult> = when (engine) {
        OcrEngine.VLM_OCR -> listOf(
            OcrLanguageResult(
                languageCode = VlmOcrEngine.LANGUAGE_CODE,
                languageName = "AI Text Reader (${vlmOcrModel.shortName})",
                engine = VlmOcrEngine.ENGINE_ID,
                status = OcrResultStatus.EMPTY,
                modelId = vlmOcrModel.id
            )
        )
        OcrEngine.PP_OCRV5 -> PpOcrV5ScriptPack.resolveSelection(languageCodes).map { pack ->
            OcrLanguageResult(
                languageCode = pack.code,
                languageName = pack.title,
                engine = PpOcrV5Engine.ENGINE_ID,
                status = OcrResultStatus.EMPTY,
                modelId = PpOcrV5Engine.MODEL_ID
            )
        }
        OcrEngine.GOOGLE_ML_KIT -> MlKitLanguage.resolveSelection(languageCodes).map { lang ->
            OcrLanguageResult(
                languageCode = lang.code,
                languageName = lang.title,
                engine = "google_mlkit",
                status = OcrResultStatus.EMPTY,
                modelId = ""
            )
        }
        OcrEngine.TESSERACT -> {
            val validCodes = languageCodes.distinct()
                .filter { it in TesseractOcr.supportedLanguages.values }
                .ifEmpty { listOf("eng") }
            validCodes.map { code ->
                OcrLanguageResult(
                    languageCode = code,
                    languageName = TesseractOcr.supportedLanguages.entries
                        .firstOrNull { it.value == code }?.key ?: code,
                    engine = "tesseract",
                    status = OcrResultStatus.EMPTY,
                    modelId = tesseractModel.id
                )
            }
        }
    }

    /**
     * Pure aggregation of per-frame [OcrLanguageResult] lists into one result per language slot.
     */
    internal fun mergeLanguageResults(
        expectedSlots: List<OcrLanguageResult>,
        perFrameResults: List<List<OcrLanguageResult>>
    ): List<OcrLanguageResult> {
        if (perFrameResults.isEmpty()) {
            return expectedSlots.map {
                it.copy(
                    status = OcrResultStatus.FAILED,
                    text = "",
                    errorMessage = "No video frames were processed.",
                    boxes = emptyList()
                )
            }
        }

        return expectedSlots.map { slot ->
            val matching = perFrameResults.flatten().filter { res ->
                res.engine.equals(slot.engine, ignoreCase = true) &&
                    res.languageCode.equals(slot.languageCode, ignoreCase = true) &&
                    res.modelId.equals(slot.modelId, ignoreCase = true)
            }
            if (matching.isEmpty()) {
                return@map slot.copy(
                    status = OcrResultStatus.FAILED,
                    text = "",
                    errorMessage = "OCR produced no results for ${slot.languageName}.",
                    boxes = emptyList()
                )
            }

            val nonBlankTexts = matching
                .filter { it.status == OcrResultStatus.SUCCESS && it.text.isNotBlank() }
                .map { it.text }
            val mergedText = VideoOcrTextMerger.mergeFrameTexts(nonBlankTexts)
            val hadAnyNonFailure = matching.any {
                it.status == OcrResultStatus.SUCCESS || it.status == OcrResultStatus.EMPTY
            }
            val firstError = matching.firstOrNull { it.status == OcrResultStatus.FAILED }?.errorMessage

            val bestBoxes = matching
                .filter { it.status == OcrResultStatus.SUCCESS && it.boxes.isNotEmpty() }
                .maxByOrNull { it.boxes.size }
                ?.boxes
                .orEmpty()

            when {
                mergedText.isNotBlank() -> slot.copy(
                    status = OcrResultStatus.SUCCESS,
                    text = mergedText,
                    errorMessage = null,
                    boxes = bestBoxes
                )
                hadAnyNonFailure -> slot.copy(
                    status = OcrResultStatus.EMPTY,
                    text = "",
                    errorMessage = null,
                    boxes = emptyList()
                )
                else -> slot.copy(
                    status = OcrResultStatus.FAILED,
                    text = "",
                    errorMessage = firstError ?: "Video OCR failed.",
                    boxes = emptyList()
                )
            }
        }
    }

    private fun recognizeFrame(
        context: Context,
        bitmap: Bitmap,
        engine: OcrEngine,
        languageCodes: Collection<String>,
        tesseractModel: TesseractModel,
        vlmOcrModel: VlmOcrModel
    ): List<OcrLanguageResult> = when (engine) {
        OcrEngine.VLM_OCR -> listOf(
            VlmOcrEngine.recognizeDocument(
                context = context,
                bitmap = bitmap,
                model = vlmOcrModel
            )
        )
        OcrEngine.PP_OCRV5 -> PpOcrV5Engine.recognizeResults(
            context = context,
            bitmap = bitmap,
            packs = PpOcrV5ScriptPack.resolveSelection(languageCodes)
        )
        OcrEngine.GOOGLE_ML_KIT -> MlKitOcr.recognizeResults(
            bitmap = bitmap,
            rotationDegrees = 0,
            languageCodes = languageCodes
        )
        OcrEngine.TESSERACT -> TesseractOcr.recognizeResults(
            context = context,
            bitmap = bitmap,
            languageCodes = languageCodes.toList().ifEmpty { listOf("eng") },
            model = tesseractModel
        )
    }

    private fun setRetrieverDataSource(
        context: Context,
        retriever: MediaMetadataRetriever,
        uri: Uri
    ) {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path ?: error("Invalid video file URI: $uri")
            retriever.setDataSource(path)
        } else {
            retriever.setDataSource(context.applicationContext, uri)
        }
    }

    private fun extractScaledFrame(retriever: MediaMetadataRetriever, timeUs: Long): Bitmap? {
        val raw = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    VideoOcrFrameSamplingPolicy.MAX_FRAME_DIMENSION,
                    VideoOcrFrameSamplingPolicy.MAX_FRAME_DIMENSION
                )
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        }.getOrNull() ?: runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }.getOrNull() ?: return null

        if (raw.width <= 0 || raw.height <= 0) {
            raw.recycle()
            return null
        }

        // Ensure software ARGB_8888 bitmap for Tesseract, PP-OCRv5, and VLM compatibility.
        if (raw.config == Bitmap.Config.ARGB_8888) {
            return raw
        }
        val software = try {
            raw.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: OutOfMemoryError) {
            null
        }
        raw.recycle()
        return software
    }
}

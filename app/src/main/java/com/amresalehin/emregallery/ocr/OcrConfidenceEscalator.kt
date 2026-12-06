package com.amresalehin.emregallery.ocr

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.ai.HybridVisionRouter
import com.amresalehin.emregallery.ai.VisionAnalysisOutcome
import com.amresalehin.emregallery.data.preferences.AiConfig

/**
 * Confidence-based Tier-1 -> Tier-2/Cloud OCR escalation.
 *
 * When PP-OCRv5 detects text regions (`boxes.isNotEmpty()`) but average recognition
 * confidence falls below [LOW_CONFIDENCE_THRESHOLD] (0.72, typical for cursive handwriting,
 * low-light scans, or mixed scripts), escalates the image through [HybridVisionRouter]
 * (Cloud VLM when online + permitted, or local GGUF VLM when offline / in Strict Local-Only mode).
 */
object OcrConfidenceEscalator {

    const val LOW_CONFIDENCE_THRESHOLD: Float = 0.72f

    fun averageConfidence(results: List<OcrLanguageResult>): Float? {
        val scores = results.mapNotNull { result ->
            if (!result.engine.equals(PpOcrV5Engine.ENGINE_ID, ignoreCase = true)) return@mapNotNull null
            if (result.status != OcrResultStatus.SUCCESS || result.boxes.isEmpty()) return@mapNotNull null
            result.averageConfidence ?: OcrLanguageResult.computeAverageConfidence(result.boxes)
        }
        return if (scores.isEmpty()) null else scores.average().toFloat()
    }

    fun shouldEscalate(
        results: List<OcrLanguageResult>,
        threshold: Float = LOW_CONFIDENCE_THRESHOLD
    ): Boolean {
        val avg = averageConfidence(results) ?: return false
        return avg < threshold
    }

    suspend fun maybeEscalate(
        context: Context,
        mediaUri: String,
        results: List<OcrLanguageResult>,
        aiConfig: AiConfig,
        relativePathHint: String? = null,
        router: HybridVisionRouter = HybridVisionRouter(),
        aiStore: AiMetadataStore = AiMetadataStore.getInstance(context.applicationContext),
        threshold: Float = LOW_CONFIDENCE_THRESHOLD
    ): Result<VisionAnalysisOutcome>? {
        if (!shouldEscalate(results, threshold)) return null
        val existing = aiStore.getAnalysis(mediaUri)
        if (existing != null && existing.isCompleted) return null

        val outcomeResult = router.analyze(
            context = context,
            mediaUri = mediaUri,
            config = aiConfig,
            relativePathHint = relativePathHint
        )
        outcomeResult.onSuccess { outcome ->
            aiStore.saveAnalysis(outcome.analysis)
            val markdown = outcome.analysis.extractedTextMarkdown?.trim()
            if (!markdown.isNullOrBlank()) {
                val escalatedOcr = OcrLanguageResult(
                    languageCode = "markdown",
                    languageName = "Escalated VLM (${outcome.source.label})",
                    engine = "vlm_escalated",
                    status = OcrResultStatus.SUCCESS,
                    text = markdown,
                    modelId = outcome.analysis.modelUsed
                )
                runCatching {
                    TesseractOcr.saveCachedResults(context, Uri.parse(mediaUri), listOf(escalatedOcr))
                }
            }
        }
        return outcomeResult
    }
}

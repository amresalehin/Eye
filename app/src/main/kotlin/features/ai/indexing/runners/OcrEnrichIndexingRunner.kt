package com.amresalehin.emre.ai.indexing.runners

import android.net.Uri
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_OCR_ENRICH
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.ai.ocr.OcrLanguageResult
import com.amresalehin.emre.ai.ocr.OcrResultStatus
import com.amresalehin.emre.ai.ocr.TesseractOcr
import com.amresalehin.emre.ai.ocr.aireader.AiOcrEnricher
import com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Batch-enriches existing raw OCR text into clean, readable text via [AiOcrEnricher]
 * (using the configured AI provider or on-device GGUF model for `AiFeatureSlot.OCR_VLM`).
 *
 * Original raw OCR results and bounding boxes remain untouched because enriched outputs
 * are stored under `engine_id = "ai_ocr_enrichment"` and `language_code = "enriched"`.
 */
internal class OcrEnrichIndexingRunner(
    private val runnerContext: IndexingRunnerContext
) {
    private companion object {
        const val DB_COMMIT_BATCH_SIZE = 4
    }

    suspend fun run(rescanAll: Boolean): String? {
        val appCtx = runnerContext.appContext
        if (!AiOcrEnricher.isEnrichmentReady(appCtx)) {
            throw IllegalStateException("No AI provider or local model configured for Fix OCR.")
        }

        val allEligibleUris = TesseractOcr.readRawOcrMediaUrisForEnrichment(appCtx)
        val alreadyEnriched = if (rescanAll) {
            emptySet()
        } else {
            TesseractOcr.enrichedMediaUris(appCtx)
        }
        val targets = allEligibleUris.filter { uri -> rescanAll || uri !in alreadyEnriched }

        val totalEligible = allEligibleUris.size
        val totalTargets = targets.size
        val initialProcessed = if (rescanAll) 0 else (totalEligible - totalTargets).coerceAtLeast(0)

        if (totalTargets == 0) {
            runnerContext.updateState(
                task = TASK_OCR_ENRICH,
                running = false,
                paused = false,
                processed = totalEligible,
                total = totalEligible,
                failed = 0,
                currentItemName = "",
                currentItemStatus = if (totalEligible == 0) "No OCR text found" else "All OCR text enriched",
                error = null
            )
            return null
        }

        var processed = initialProcessed
        var failed = 0
        var lastFailureReason: String? = null
        val pendingSaves = ArrayList<Pair<Uri, List<OcrLanguageResult>>>(DB_COMMIT_BATCH_SIZE)

        fun flushPendingSaves() {
            if (pendingSaves.isEmpty()) return
            TesseractOcr.saveCachedResultsBatch(appCtx, pendingSaves.toList())
            pendingSaves.clear()
        }

        val firstLabel = targets.first().substringAfterLast('/').ifBlank { "Item" }
        runnerContext.updateState(
            task = TASK_OCR_ENRICH,
            running = true,
            paused = runnerContext.isPaused(TASK_OCR_ENRICH),
            processed = processed,
            total = totalEligible,
            failed = 0,
            currentItemName = firstLabel,
            currentItemStatus = "Starting…",
            error = null
        )
        runnerContext.postProgress(
            TASK_OCR_ENRICH,
            "Fix OCR",
            "$processed / $totalEligible",
            processed,
            totalEligible,
            force = true
        )

        try {
            for ((index, mediaUriStr) in targets.withIndex()) {
                val rawText = TesseractOcr.readRawOcrTextForMedia(appCtx, mediaUriStr)
                if (rawText.isBlank()) {
                    processed++
                    continue
                }
                if (runnerContext.isPaused(TASK_OCR_ENRICH)) {
                    flushPendingSaves()
                }
                runnerContext.awaitResume(TASK_OCR_ENRICH)
                currentCoroutineContext().ensureActive()

                val itemName = mediaUriStr.substringAfterLast('/').ifBlank { "Item ${index + 1}" }
                if (index == 0) {
                    runnerContext.updateState(
                        task = TASK_OCR_ENRICH,
                        running = true,
                        paused = runnerContext.isPaused(TASK_OCR_ENRICH),
                        processed = processed,
                        total = totalEligible,
                        failed = failed,
                        currentItemName = itemName,
                        currentItemStatus = "Enriching…",
                        error = null
                    )
                }

                runnerContext.awaitThermalCooldown(task = TASK_OCR_ENRICH, delayMs = 10_000L)
                runnerContext.awaitMemoryHeadroom(TASK_OCR_ENRICH)

                val result: OcrLanguageResult? = try {
                    val enrichment = AiOcrEnricher.enrichTextWithConfiguredProvider(
                        context = appCtx,
                        rawOcrText = rawText
                    )
                    AiOcrEnricher.toOcrLanguageResult(enrichment)
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    lastFailureReason = t.message ?: t.javaClass.simpleName
                    null
                }

                if (result == null || result.status == OcrResultStatus.FAILED) {
                    failed++
                    if (result?.errorMessage?.isNotBlank() == true) {
                        lastFailureReason = result.errorMessage
                    }
                } else {
                    pendingSaves.add(Uri.parse(mediaUriStr) to listOf(result))
                    processed++
                    if (pendingSaves.size >= DB_COMMIT_BATCH_SIZE) {
                        flushPendingSaves()
                    }
                }

                val attempted = (processed + failed).coerceAtMost(totalEligible)
                runnerContext.updateState(
                    task = TASK_OCR_ENRICH,
                    running = true,
                    paused = runnerContext.isPaused(TASK_OCR_ENRICH),
                    processed = processed,
                    total = totalEligible,
                    failed = failed,
                    currentItemName = itemName,
                    currentItemStatus = "$attempted / $totalEligible",
                    error = null
                )
                runnerContext.postProgress(
                    TASK_OCR_ENRICH,
                    "Fix OCR",
                    "$attempted / $totalEligible",
                    attempted,
                    totalEligible
                )
            }
        } finally {
            try { flushPendingSaves() } catch (_: Throwable) {}
            try { LlamaCppBridge.release() } catch (_: Throwable) {}
        }

        return when {
            failed == 0 -> null
            failed == totalTargets -> lastFailureReason ?: "OCR enrichment failed"
            else -> "$failed failed: ${lastFailureReason ?: "OCR enrichment failed"}"
        }
    }
}

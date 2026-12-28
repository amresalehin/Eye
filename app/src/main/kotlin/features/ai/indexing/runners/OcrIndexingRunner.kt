package com.amresalehin.emregallery.ai.indexing.runners

import android.net.Uri
import android.os.Process
import android.util.Log
import com.amresalehin.emregallery.ai.indexing.service.IndexingForegroundService.Companion.TASK_OCR
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emregallery.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emregallery.ai.ocr.MlKitLanguage
import com.amresalehin.emregallery.ai.ocr.MlKitOcr
import com.amresalehin.emregallery.ai.ocr.OcrIndexingSettings
import com.amresalehin.emregallery.ai.ocr.OcrLanguageResult
import com.amresalehin.emregallery.ai.ocr.OcrResultStatus
import com.amresalehin.emregallery.ai.ocr.PpOcrV5Engine
import com.amresalehin.emregallery.ai.ocr.TesseractModel
import com.amresalehin.emregallery.ai.ocr.TesseractOcr
import com.amresalehin.emregallery.ai.ocr.VideoOcrRecognizer
import com.amresalehin.emregallery.ai.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.ai.ocr.vlm.DeepReadOcrEngine
import com.amresalehin.emregallery.ai.ocr.vlm.LlamaCppBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Executes batch OCR indexing across Tesseract, ML Kit, PP-OCRv5, and on-device Deep Read VLM
 * for photos and optional video keyframes.
 */
internal class OcrIndexingRunner(
    private val runnerContext: IndexingRunnerContext
) {
    suspend fun run(
        languages: List<String>,
        mlKitLanguages: List<String> = listOf(MlKitLanguage.LATIN.code),
        ppOcrPacks: List<String> = listOf("en"),
        rescanAll: Boolean,
        modelId: String = "fast",
        engineId: String = "tesseract"
    ): String? {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
        val appCtx = runnerContext.appContext

        val isDeepRead = engineId.equals(DeepReadOcrEngine.ENGINE_ID, ignoreCase = true) ||
            engineId.equals("deep_read", ignoreCase = true) ||
            engineId.equals("deepread", ignoreCase = true)
        val isPpOcr = !isDeepRead &&
            (engineId.equals("pp_ocrv5", ignoreCase = true) || engineId.equals("ppocrv5", ignoreCase = true))
        val isMlKit = !isDeepRead && !isPpOcr &&
            (engineId.equals("google_mlkit", ignoreCase = true) || engineId.equals("mlkit", ignoreCase = true))

        val model = TesseractModel.fromId(modelId)
        val deepReadModel = DeepReadModelManager.getSelectedModel(appCtx)
        if (isDeepRead) {
            if (deepReadModel.supportsGeneralVision) {
                return "${deepReadModel.shortName} is a general LLM. Choose GLM-OCR or PaddleOCR-VL for Deep Read."
            }
            if (!DeepReadModelManager.isModelInstalled(appCtx, deepReadModel)) {
                return "${deepReadModel.title} is not downloaded. Install it in OCR Settings first."
            }
            if (!LlamaCppBridge.isAvailable()) {
                return "On-device llama.cpp runtime is not bundled in this APK."
            }
        }

        val allOcrMedia = if (OcrIndexingSettings.isVideoOcrEnabled(appCtx)) {
            runnerContext.loadAllVisibleMedia()
        } else {
            runnerContext.loadPhotos()
        }
        val photos = OcrIndexingSettings.filterMediaForOcrIndexing(
            context = appCtx,
            media = allOcrMedia
        ) { it.relativePath }

        val selectedCodes = when {
            isDeepRead -> listOf(DeepReadOcrEngine.LANGUAGE_CODE)
            isPpOcr -> ppOcrPacks
            isMlKit -> mlKitLanguages
            else -> languages
        }
        val selectedEngineId = when {
            isDeepRead -> DeepReadOcrEngine.ENGINE_ID
            isPpOcr -> PpOcrV5Engine.ENGINE_ID
            isMlKit -> "google_mlkit"
            else -> "tesseract"
        }
        val selectedModelId = when {
            isDeepRead -> deepReadModel.id
            isPpOcr -> PpOcrV5Engine.MODEL_ID
            isMlKit -> ""
            else -> model.id
        }

        if (rescanAll) {
            withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                TesseractOcr.clearCachedResultsForSelection(
                    context = appCtx,
                    mediaUris = photos.map { it.uri },
                    engine = selectedEngineId,
                    modelId = selectedModelId,
                    languageCodes = selectedCodes
                )
            }
        }
        val doneSet = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
            TesseractOcr.cachedUriSetForSelection(appCtx, selectedEngineId, selectedCodes, selectedModelId)
        }
        val pending = if (doneSet != null) {
            photos.filterNot { it.uri in doneSet }
        } else {
            photos.filterNot { item ->
                TesseractOcr.hasCachedResultsForSelection(
                    appCtx, Uri.parse(item.uri), selectedEngineId, selectedCodes, selectedModelId
                )
            }
        }

        val initialDone = photos.size - pending.size
        runnerContext.updateState(
            task = TASK_OCR,
            running = true,
            paused = runnerContext.isPaused(TASK_OCR),
            processed = initialDone,
            total = photos.size,
            failed = 0,
            error = null
        )
        runnerContext.postProgress(TASK_OCR, "OCR", "$initialDone / ${photos.size}", initialDone, photos.size, force = true)

        var completed = initialDone
        var attempted = 0
        var failedCount = 0
        var lastFailureMessage: String? = null
        if (isDeepRead) {
            runnerContext.acquireNativeVlmUser()
        }

        try {
            for (item in pending) {
                runnerContext.awaitResume(TASK_OCR)
                currentCoroutineContext().ensureActive()
                runnerContext.awaitThermalCooldown(task = TASK_OCR, delayMs = 10_000L)

                attempted++
                var itemSucceeded = false
                try {
                    val mediaUri = Uri.parse(item.uri)
                    val results = if (item.isVideo) {
                        VideoOcrRecognizer.recognizeVideo(
                            context = appCtx,
                            uri = mediaUri,
                            durationMillis = item.durationMillis,
                            engineId = selectedEngineId,
                            languageCodes = selectedCodes,
                            tesseractModel = model,
                            deepReadModel = deepReadModel
                        )
                    } else {
                        when {
                            isDeepRead -> UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                                UiResponsivenessCoordinator.withBackgroundPriority {
                                    listOf(DeepReadOcrEngine.recognizeDocument(appCtx, mediaUri, deepReadModel))
                                }
                            }
                            isPpOcr -> UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                                UiResponsivenessCoordinator.withBackgroundPriority {
                                    PpOcrV5Engine.recognizeResults(appCtx, mediaUri, ppOcrPacks)
                                }
                            }
                            isMlKit -> UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                                UiResponsivenessCoordinator.withBackgroundPriority {
                                    MlKitOcr.recognizeResults(appCtx, mediaUri, mlKitLanguages)
                                }
                            }
                            else -> UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                                UiResponsivenessCoordinator.withBackgroundPriority {
                                    TesseractOcr.recognizeResults(appCtx, mediaUri, languages, model)
                                }
                            }
                        }
                    }

                    if (results.isEmpty()) {
                        saveFailedResults(appCtx, mediaUri, selectedCodes, selectedEngineId, selectedModelId, "OCR engine returned no results.")
                    } else {
                        TesseractOcr.saveCachedResults(appCtx, mediaUri, results)
                    }
                    itemSucceeded = results.isNotEmpty() && results.all {
                        it.status == OcrResultStatus.SUCCESS || it.status == OcrResultStatus.EMPTY
                    }
                    if (!itemSucceeded) {
                        failedCount++
                        lastFailureMessage = results.firstOrNull {
                            it.status == OcrResultStatus.FAILED
                        }?.errorMessage ?: lastFailureMessage
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    failedCount++
                    lastFailureMessage = e.localizedMessage ?: e.message ?: lastFailureMessage
                    runCatching { Log.w(TAG, "Suppressed exception: ${e.message}", e) }
                    runCatching {
                        saveFailedResults(appCtx, Uri.parse(item.uri), selectedCodes, selectedEngineId, selectedModelId, e.message)
                    }
                }

                if (itemSucceeded) {
                    completed++
                }
                val handled = initialDone + attempted
                runnerContext.updateState(task = TASK_OCR, processed = completed, total = photos.size, failed = failedCount)
                if (attempted % 4 == 0 || attempted == pending.size) {
                    val label = if (failedCount > 0) "$completed / ${photos.size} ($failedCount failed)" else "$completed / ${photos.size}"
                    runnerContext.postProgress(TASK_OCR, "OCR", label, handled.coerceAtMost(photos.size), photos.size)
                }
                yield()
            }
        } finally {
            if (isDeepRead) {
                runnerContext.releaseNativeVlmUser()
            }
            if (isMlKit) {
                runCatching { MlKitOcr.close() }
            }
        }

        return if (failedCount > 0 && failedCount == pending.size && pending.isNotEmpty()) {
            lastFailureMessage ?: "OCR failed for $failedCount images."
        } else {
            null
        }
    }

    private fun saveFailedResults(
        appCtx: android.content.Context,
        mediaUri: Uri,
        selectedCodes: List<String>,
        selectedEngineId: String,
        selectedModelId: String,
        errorMessage: String?
    ) {
        TesseractOcr.saveCachedResults(
            appCtx,
            mediaUri,
            selectedCodes.map { code ->
                OcrLanguageResult(
                    languageCode = code,
                    languageName = code,
                    engine = selectedEngineId,
                    status = OcrResultStatus.FAILED,
                    errorMessage = errorMessage,
                    modelId = selectedModelId
                )
            }
        )
    }

    companion object {
        private const val TAG = "OcrIndexingRunner"
    }
}

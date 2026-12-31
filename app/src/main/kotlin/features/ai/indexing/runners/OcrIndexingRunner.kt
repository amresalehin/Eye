package com.amresalehin.emre.ai.indexing.runners

import android.graphics.Bitmap
import android.net.Uri
import android.os.Process
import android.util.Log
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_OCR
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.ai.ocr.MlKitLanguage
import com.amresalehin.emre.ai.ocr.MlKitOcr
import com.amresalehin.emre.ai.ocr.OcrIndexingSettings
import com.amresalehin.emre.ai.ocr.OcrLanguageResult
import com.amresalehin.emre.ai.ocr.OcrResultStatus
import com.amresalehin.emre.ai.ocr.PpOcrV5Engine
import com.amresalehin.emre.ai.ocr.PpOcrV5ScriptPack
import com.amresalehin.emre.ai.ocr.TesseractModel
import com.amresalehin.emre.ai.ocr.TesseractOcr
import com.amresalehin.emre.ai.ocr.TesseractRecognitionRunner
import com.amresalehin.emre.ai.ocr.VideoOcrRecognizer
import com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
import com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine
import com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.coroutines.withTimeout

/**
 * Executes batch OCR indexing across Tesseract, ML Kit, PP-OCRv5, and on-device AI Text Reader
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

        val isVlmOcr = engineId.equals(VlmOcrEngine.ENGINE_ID, ignoreCase = true) ||
            engineId.equals("deep_read", ignoreCase = true) ||
            engineId.equals("deepread", ignoreCase = true)
        val isPpOcr = !isVlmOcr &&
            (engineId.equals("pp_ocrv5", ignoreCase = true) || engineId.equals("ppocrv5", ignoreCase = true))
        val isMlKit = !isVlmOcr && !isPpOcr &&
            (engineId.equals("google_mlkit", ignoreCase = true) || engineId.equals("mlkit", ignoreCase = true))

        val model = TesseractModel.fromId(modelId)
        val vlmOcrModel = VlmModelManager.getSelectedModel(appCtx)
        if (isVlmOcr) {
            if (vlmOcrModel.supportsGeneralVision) {
                return "${vlmOcrModel.shortName} is a general LLM. Choose GLM-OCR or PaddleOCR-VL for AI Text Reader."
            }
            if (!VlmModelManager.isModelInstalled(appCtx, vlmOcrModel)) {
                return "${vlmOcrModel.title} is not downloaded. Install it in OCR Settings first."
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
            isVlmOcr -> listOf(VlmOcrEngine.LANGUAGE_CODE)
            isPpOcr -> ppOcrPacks
            isMlKit -> mlKitLanguages
            else -> languages
        }
        val selectedEngineId = when {
            isVlmOcr -> VlmOcrEngine.ENGINE_ID
            isPpOcr -> PpOcrV5Engine.ENGINE_ID
            isMlKit -> "google_mlkit"
            else -> "tesseract"
        }
        val selectedModelId = when {
            isVlmOcr -> vlmOcrModel.id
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
        val resolvedPpOcrPacks = if (isPpOcr) PpOcrV5ScriptPack.resolveSelection(ppOcrPacks) else emptyList()
        val pendingDbWrites = ArrayList<Pair<Uri, List<OcrLanguageResult>>>(OCR_DB_BATCH_SIZE)

        fun flushPendingDbWrites() {
            if (pendingDbWrites.isNotEmpty()) {
                TesseractOcr.saveCachedResultsBatch(appCtx, pendingDbWrites.toList())
                pendingDbWrites.clear()
            }
        }

        if (isVlmOcr) {
            runnerContext.acquireNativeVlmUser()
        }

        try {
            data class PrefetchedOcr(
                val item: com.amresalehin.emre.core.catalog.MediaItem,
                val bitmap: Bitmap?,
                val decodeError: Throwable?
            )
            coroutineScope {
                // Bounded 2-slot prefetch overlaps disk/EXIF decode with OCR inference while capping
                // queued bitmap RAM; videos and VLM OCR pass through directly without prefetching.
                val prefetchChannel = Channel<PrefetchedOcr>(
                    capacity = if (isVlmOcr) 1 else OCR_PREFETCH_CAPACITY,
                    onUndeliveredElement = { undelivered ->
                        undelivered.bitmap?.let { if (!it.isRecycled) it.recycle() }
                    }
                )
                val producer = launch(Dispatchers.IO) {
                    try {
                        for (item in pending) {
                            currentCoroutineContext().ensureActive()
                            if (item.isVideo || isVlmOcr) {
                                prefetchChannel.send(PrefetchedOcr(item, null, null))
                            } else {
                                val uri = Uri.parse(item.uri)
                                val decoded = runCatching {
                                    UiResponsivenessCoordinator.withBackgroundPriority {
                                        when {
                                            isPpOcr -> PpOcrV5Engine.decodeSoftwareBitmap(appCtx, uri)
                                            isMlKit -> com.amresalehin.emre.people.engine.FaceImageDecoder
                                                .decodeOrientedImage(appCtx, uri, maxDimension = 2200, exactScale = true)
                                                ?.bitmap
                                            else -> TesseractRecognitionRunner.decodeBitmap(appCtx, uri)
                                        }
                                    }
                                }
                                prefetchChannel.send(
                                    PrefetchedOcr(
                                        item = item,
                                        bitmap = decoded.getOrNull(),
                                        decodeError = decoded.exceptionOrNull()
                                    )
                                )
                            }
                        }
                    } finally {
                        prefetchChannel.close()
                    }
                }

                try {
                    for (entry in prefetchChannel) {
                        val item = entry.item
                        val prefetchedBitmap = entry.bitmap
                        try {
                            if (runnerContext.isPaused(TASK_OCR)) {
                                flushPendingDbWrites()
                            }
                            runnerContext.awaitResume(TASK_OCR)
                            currentCoroutineContext().ensureActive()
                            if (attempted % 8 == 0) {
                                runnerContext.awaitThermalCooldown(task = TASK_OCR, delayMs = 5_000L, maxChecks = 3)
                                runnerContext.awaitMemoryHeadroom(TASK_OCR)
                            }

                            attempted++
                            var itemSucceeded = false
                            try {
                                val mediaUri = Uri.parse(item.uri)
                                val decodeErr = entry.decodeError
                                if (decodeErr != null) throw decodeErr
                                val itemTimeoutMs = if (item.isVideo) VIDEO_OCR_TIMEOUT_MS else PHOTO_OCR_TIMEOUT_MS
                                val results = withTimeout(itemTimeoutMs) {
                                    if (item.isVideo) {
                                        if (isVlmOcr) {
                                            UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                                                UiResponsivenessCoordinator.withBackgroundPriority {
                                                    VideoOcrRecognizer.recognizeVideo(
                                                        context = appCtx,
                                                        uri = mediaUri,
                                                        durationMillis = item.durationMillis,
                                                        engineId = selectedEngineId,
                                                        languageCodes = selectedCodes,
                                                        tesseractModel = model,
                                                        vlmOcrModel = vlmOcrModel
                                                    )
                                                }
                                            }
                                        } else {
                                            UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                                                UiResponsivenessCoordinator.withBackgroundPriority {
                                                    VideoOcrRecognizer.recognizeVideo(
                                                        context = appCtx,
                                                        uri = mediaUri,
                                                        durationMillis = item.durationMillis,
                                                        engineId = selectedEngineId,
                                                        languageCodes = selectedCodes,
                                                        tesseractModel = model,
                                                        vlmOcrModel = vlmOcrModel
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        when {
                                            isVlmOcr -> UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                                                UiResponsivenessCoordinator.withBackgroundPriority {
                                                    listOf(VlmOcrEngine.recognizeDocument(appCtx, mediaUri, vlmOcrModel))
                                                }
                                            }
                                            isPpOcr -> UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                                                UiResponsivenessCoordinator.withBackgroundPriority {
                                                    if (prefetchedBitmap != null) {
                                                        PpOcrV5Engine.recognizeResults(appCtx, prefetchedBitmap, resolvedPpOcrPacks)
                                                    } else {
                                                        PpOcrV5Engine.recognizeResults(appCtx, mediaUri, ppOcrPacks)
                                                    }
                                                }
                                            }
                                            isMlKit -> UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                                                UiResponsivenessCoordinator.withBackgroundPriority {
                                                    if (prefetchedBitmap != null) {
                                                        MlKitOcr.recognizeResults(prefetchedBitmap, 0, mlKitLanguages)
                                                    } else {
                                                        MlKitOcr.recognizeResults(appCtx, mediaUri, mlKitLanguages)
                                                    }
                                                }
                                            }
                                            else -> UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                                                UiResponsivenessCoordinator.withBackgroundPriority {
                                                    if (prefetchedBitmap != null) {
                                                        TesseractOcr.recognizeResults(appCtx, prefetchedBitmap, languages, model)
                                                    } else {
                                                        TesseractOcr.recognizeResults(appCtx, mediaUri, languages, model)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (results.isEmpty()) {
                                    pendingDbWrites.add(mediaUri to buildFailedResults(selectedCodes, selectedEngineId, selectedModelId, "OCR engine returned no results."))
                                } else {
                                    pendingDbWrites.add(mediaUri to results)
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
                            } catch (e: Throwable) {
                                if (e is CancellationException) throw e
                                if (e is OutOfMemoryError) {
                                    runCatching { PpOcrV5Engine.close() }
                                    runCatching { MlKitOcr.close() }
                                    runCatching { TesseractOcr.close() }
                                }
                                failedCount++
                                lastFailureMessage = e.localizedMessage ?: e.message ?: e.javaClass.simpleName
                                runCatching { Log.w(TAG, "OCR item failed: ${e.message}", e) }
                                pendingDbWrites.add(
                                    Uri.parse(item.uri) to buildFailedResults(selectedCodes, selectedEngineId, selectedModelId, lastFailureMessage)
                                )
                            }

                            if (pendingDbWrites.size >= OCR_DB_BATCH_SIZE) {
                                flushPendingDbWrites()
                            }

                            if (itemSucceeded) {
                                completed++
                            }
                            val handled = initialDone + attempted
                            if (attempted <= 5 || attempted % 4 == 0 || attempted == pending.size) {
                                runnerContext.updateState(task = TASK_OCR, processed = completed, total = photos.size, failed = failedCount)
                                val label = if (failedCount > 0) "$completed / ${photos.size} ($failedCount failed)" else "$completed / ${photos.size}"
                                runnerContext.postProgress(TASK_OCR, "OCR", label, handled.coerceAtMost(photos.size), photos.size)
                            }
                            yield()
                        } finally {
                            if (prefetchedBitmap != null && !prefetchedBitmap.isRecycled) {
                                prefetchedBitmap.recycle()
                            }
                        }
                    }
                } finally {
                    producer.cancel()
                    while (true) {
                        val leftover = prefetchChannel.tryReceive().getOrNull() ?: break
                        leftover.bitmap?.let { if (!it.isRecycled) it.recycle() }
                    }
                }
            }
        } finally {
            runCatching { flushPendingDbWrites() }
            if (isVlmOcr) {
                runnerContext.releaseNativeVlmUser()
            }
            if (isPpOcr) {
                runCatching { PpOcrV5Engine.close() }
            }
            if (isMlKit) {
                runCatching { MlKitOcr.close() }
            }
            if (!isVlmOcr && !isPpOcr && !isMlKit) {
                runCatching { TesseractOcr.close() }
            }
        }

        return if (failedCount > 0 && failedCount == pending.size && pending.isNotEmpty()) {
            lastFailureMessage ?: "OCR failed for $failedCount images."
        } else {
            null
        }
    }

    private fun buildFailedResults(
        selectedCodes: List<String>,
        selectedEngineId: String,
        selectedModelId: String,
        errorMessage: String?
    ): List<OcrLanguageResult> =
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

    companion object {
        private const val TAG = "OcrIndexingRunner"
        private const val PHOTO_OCR_TIMEOUT_MS = 45_000L
        private const val VIDEO_OCR_TIMEOUT_MS = 60_000L
        private const val OCR_PREFETCH_CAPACITY = 2
        private const val OCR_DB_BATCH_SIZE = 8
    }
}

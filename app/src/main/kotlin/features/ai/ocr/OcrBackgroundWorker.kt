package com.amresalehin.emre.ai.ocr

import android.content.Context
import com.amresalehin.emre.core.preferences.EmreLimitsConfig
import com.amresalehin.emre.core.preferences.EmreLimitsStore
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.amresalehin.emre.core.catalog.MediaRepository
import com.amresalehin.emre.core.preferences.PreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Tier-1 passive background OCR indexer managed by Android Jetpack WorkManager.
 *
 * Scheduled by [OcrBackgroundScheduler] (WorkManager default constraints, plus a battery-not-low
 * requirement) so new photos are automatically indexed into [OcrResultStore] and [OcrSearchIndex] (FTS5). Manual "Scan Now" runs continue to use [IndexingForegroundService].
 */
class OcrBackgroundWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    internal data class OcrPartition(
        val engineId: String,
        val modelId: String,
        val codes: List<String>
    )

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }

        val prefs = PreferencesRepository.getInstance(applicationContext)
        val enabled = runCatching { prefs.ocrAutoIndexEnabled.first() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(false)
        if (!enabled) return@withContext Result.success()

        // Yield if the user's manual foreground indexing service is actively running
        // or the device is under severe thermal throttling.
        if (isForegroundOcrRunning(applicationContext) || isThermallyThrottled(applicationContext)) {
            return@withContext Result.retry()
        }

        val engineRaw = runCatching { prefs.ocrEngine.first() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault("tesseract")
        val modelRaw = runCatching { prefs.ocrModel.first() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault("fast")
        val tessLanguages = runCatching { prefs.ocrLanguages.first() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(setOf("eng"))
        val mlKitLanguages = runCatching { prefs.mlKitLanguages.first() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(setOf("latin"))
        val ppOcrPacks = runCatching { prefs.ppOcrScriptPacks.first() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(PpOcrV5ScriptPack.DEFAULT_SELECTION)

        val selectedVlmOcrModel = com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
            .getSelectedModel(applicationContext)
        val partition = resolvePartition(
            engineId = engineRaw,
            tesseractModelId = modelRaw,
            tesseractLanguages = tessLanguages,
            mlKitLanguages = mlKitLanguages,
            ppOcrPacks = ppOcrPacks,
            vlmOcrModelId = selectedVlmOcrModel.id
        )

        val hiddenUris = runCatching { prefs.hidden.first() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(emptySet())
        val binUris = runCatching { prefs.bin.first() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(emptySet())
        val includeVideos = OcrIndexingSettings.isVideoOcrEnabled(applicationContext)
        val allPhotos = runCatching {
            MediaRepository(applicationContext.contentResolver).loadMedia().filterNot {
                (!includeVideos && it.isVideo) || it.isTrashed || it.uri in hiddenUris || it.uri in binUris
            }
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            return@withContext Result.retry()
        }
        val photos = OcrIndexingSettings.filterMediaForOcrIndexing(
            context = applicationContext,
            media = allPhotos
        ) { it.relativePath }

        if (photos.isEmpty()) return@withContext Result.success()

        val configuredMax = EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(applicationContext).ocrBackgroundMaxItems)
        val requestedMax = inputData.getInt(KEY_MAX_ITEMS_PER_RUN, configuredMax)
        val maxItems = if (requestedMax <= 0) Int.MAX_VALUE else requestedMax

        val isVlmOcr = partition.engineId == com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.ENGINE_ID
        if (isVlmOcr) {
            if (selectedVlmOcrModel.supportsGeneralVision ||
                !com.amresalehin.emre.ai.ocr.aireader.VlmModelManager.isModelInstalled(applicationContext, selectedVlmOcrModel) ||
                !com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge.isAvailable()
            ) {
                return@withContext Result.success()
            }
        }

        val doneSet = TesseractOcr.cachedUriSetForSelection(
            applicationContext, partition.engineId, partition.codes, partition.modelId
        )
        val failedSet = runCatching {
            OcrResultStore.get(applicationContext).failedMediaUrisForSelection(
                partition.engineId,
                partition.modelId,
                partition.codes
            )
        }.getOrDefault(emptySet())
        val skippedFailedSet = runCatching {
            OcrResultStore.get(applicationContext).skippedFailedMediaUrisForSelection(
                partition.engineId,
                partition.modelId,
                partition.codes
            )
        }.getOrDefault(emptySet())
        val pending = photos.asSequence()
            .filterNot { item ->
                item.uri in skippedFailedSet || if (doneSet != null) item.uri in doneSet else TesseractOcr.hasCachedResultsForSelection(
                    context = applicationContext,
                    uri = Uri.parse(item.uri),
                    engine = partition.engineId,
                    languageCodes = partition.codes,
                    modelId = partition.modelId
                )
            }
            .toList()
            .sortedBy { item ->
                // Items that already failed for this partition go last so they cannot starve the rest.
                if (item.uri in failedSet) 1 else 0
            }
            .take(maxItems)

        if (pending.isEmpty()) return@withContext Result.success()

        val tesseractModel = TesseractModel.fromId(modelRaw)
        var yieldedToForeground = false
        val pendingDbWrites = ArrayList<Pair<Uri, List<OcrLanguageResult>>>(8)
        fun flushPendingDbWrites() {
            if (pendingDbWrites.isNotEmpty()) {
                TesseractOcr.saveCachedResultsBatch(applicationContext, pendingDbWrites.toList())
                pendingDbWrites.clear()
            }
        }

        try {
            for (item in pending) {
                if (isStopped) break
                if (isForegroundOcrRunning(applicationContext) || isThermallyThrottled(applicationContext)) {
                    yieldedToForeground = true
                    break
                }
                currentCoroutineContext().ensureActive()
                try {
                    val mediaUri = Uri.parse(item.uri)
                    val results = if (item.isVideo) {
                        VideoOcrRecognizer.recognizeVideo(
                            context = applicationContext,
                            uri = mediaUri,
                            durationMillis = item.durationMillis,
                            engineId = partition.engineId,
                            languageCodes = partition.codes,
                            tesseractModel = tesseractModel,
                            vlmOcrModel = selectedVlmOcrModel
                        )
                    } else {
                        when (partition.engineId) {
                            com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.ENGINE_ID ->
                                listOf(
                                    com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.recognizeDocument(
                                        applicationContext,
                                        mediaUri,
                                        selectedVlmOcrModel
                                    )
                                )
                            PpOcrV5Engine.ENGINE_ID ->
                                PpOcrV5Engine.recognizeResults(applicationContext, mediaUri, partition.codes)
                            "google_mlkit" ->
                                MlKitOcr.recognizeResults(applicationContext, mediaUri, partition.codes)
                            else ->
                                TesseractOcr.recognizeResults(applicationContext, mediaUri, partition.codes, tesseractModel)
                        }
                    }
                    if (results.isNotEmpty()) {
                        pendingDbWrites.add(mediaUri to results)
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
                    runCatching { android.util.Log.w("OcrBackgroundWorker", "Suppressed exception: ${e.message}", e) }
                    pendingDbWrites.add(
                        Uri.parse(item.uri) to partition.codes.map { code ->
                            OcrLanguageResult(
                                languageCode = code, languageName = code, engine = partition.engineId,
                                status = OcrResultStatus.FAILED, errorMessage = e.message, modelId = partition.modelId
                            )
                        }
                    )
                    // Skip individual unreadable images; already-saved items remain checkpointed.
                }
                if (pendingDbWrites.size >= 8) {
                    flushPendingDbWrites()
                }
                yield()
            }
        } finally {
            runCatching { flushPendingDbWrites() }
            if (isVlmOcr) {
                runCatching { com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge.release() }
            }
            if (partition.engineId == PpOcrV5Engine.ENGINE_ID) {
                runCatching { PpOcrV5Engine.close() }
            }
            if (partition.engineId == "google_mlkit") {
                runCatching { MlKitOcr.close() }
            }
            if (partition.engineId == "tesseract") {
                runCatching { TesseractOcr.close() }
            }
        }

        if (yieldedToForeground) Result.retry() else Result.success()
    }

    private fun isForegroundOcrRunning(context: Context): Boolean {
        return com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.taskStates.value[
            com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.TASK_OCR
        ]?.running == true
    }

    private fun isThermallyThrottled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching {
            powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        }.getOrDefault(false)
    }

    companion object {
        const val KEY_MAX_ITEMS_PER_RUN = "max_items_per_run"
        const val DEFAULT_MAX_ITEMS_PER_RUN = Int.MAX_VALUE

        internal fun resolvePartition(
            engineId: String,
            tesseractModelId: String,
            tesseractLanguages: Set<String>,
            mlKitLanguages: Set<String>,
            ppOcrPacks: Set<String>,
            vlmOcrModelId: String = com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel.DEFAULT.id
        ): OcrPartition = when (OcrEngine.fromId(engineId)) {
            OcrEngine.VLM_OCR -> OcrPartition(
                engineId = com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.ENGINE_ID,
                modelId = vlmOcrModelId,
                codes = listOf(com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.LANGUAGE_CODE)
            )
            OcrEngine.PP_OCRV5 -> OcrPartition(
                engineId = PpOcrV5Engine.ENGINE_ID,
                modelId = PpOcrV5Engine.MODEL_ID,
                codes = ppOcrPacks.ifEmpty { PpOcrV5ScriptPack.DEFAULT_SELECTION }.toList()
            )
            OcrEngine.GOOGLE_ML_KIT -> OcrPartition(
                engineId = "google_mlkit",
                modelId = "",
                codes = mlKitLanguages.ifEmpty { MlKitLanguage.DEFAULT_SELECTION }.toList()
            )
            OcrEngine.TESSERACT -> OcrPartition(
                engineId = "tesseract",
                modelId = TesseractModel.fromId(tesseractModelId).id,
                codes = tesseractLanguages.ifEmpty { setOf("eng") }.toList()
            )
        }
    }
}

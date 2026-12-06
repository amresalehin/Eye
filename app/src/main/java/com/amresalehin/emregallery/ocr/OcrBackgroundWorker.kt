package com.amresalehin.emregallery.ocr

import android.content.Context
import android.net.Uri
import android.os.Process
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.ai.HybridVisionRouter
import com.amresalehin.emregallery.ai.embedding.VisionEmbeddingEngine
import com.amresalehin.emregallery.ai.embedding.VisionEmbeddingModelManager
import com.amresalehin.emregallery.ai.embedding.VisionEmbeddingStore
import com.amresalehin.emregallery.data.MediaRepository
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.preferences.AiConfig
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
 * Scheduled with charging + device-idle constraints by [OcrBackgroundScheduler] so
 * new photos are automatically indexed into [OcrResultStore] and [OcrSearchIndex] (FTS5)
 * without draining battery. Manual "Scan Now" runs continue to use [IndexingForegroundService].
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
        val enabled = runCatching { prefs.ocrAutoIndexEnabled.first() }.getOrDefault(false)
        if (!enabled) return@withContext Result.success()

        // Yield if the user's manual foreground indexing service is actively running.
        if (isForegroundOcrRunning(applicationContext)) {
            return@withContext Result.retry()
        }

        val engineRaw = runCatching { prefs.ocrEngine.first() }.getOrDefault(PpOcrV5Engine.ENGINE_ID)
        val modelRaw = runCatching { prefs.ocrModel.first() }.getOrDefault("fast")
        val tessLanguages = runCatching { prefs.ocrLanguages.first() }.getOrDefault(setOf("eng"))
        val mlKitLanguages = runCatching { prefs.mlKitLanguages.first() }.getOrDefault(setOf("latin"))
        val ppOcrPacks = runCatching { prefs.ppOcrScriptPacks.first() }.getOrDefault(PpOcrV5ScriptPack.DEFAULT_SELECTION)
        val selectedDeepReadModel = com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager.getSelectedModel(applicationContext)
        val autoEscalateLowConfidence = runCatching { prefs.ocrAutoEscalateLowConfidence.first() }.getOrDefault(false)
        val aiConfig = if (autoEscalateLowConfidence) {
            runCatching { prefs.aiConfig.first() }.getOrDefault(AiConfig())
        } else {
            AiConfig(enabled = false)
        }
        val visionRouter = if (autoEscalateLowConfidence) HybridVisionRouter() else null
        val aiStore = if (autoEscalateLowConfidence) AiMetadataStore.getInstance(applicationContext) else null
        val embeddingModel = VisionEmbeddingModelManager.getSelectedModel(applicationContext)
        val embeddingReady = VisionEmbeddingEngine.isReady(applicationContext, embeddingModel)
        val embeddingStore = if (embeddingReady) VisionEmbeddingStore.getInstance(applicationContext) else null

        val partition = resolvePartition(
            engineId = engineRaw,
            tesseractModelId = modelRaw,
            tesseractLanguages = tessLanguages,
            mlKitLanguages = mlKitLanguages,
            ppOcrPacks = ppOcrPacks,
            deepReadModelId = selectedDeepReadModel.id
        )

        val hiddenUris = runCatching { prefs.hidden.first() }.getOrDefault(emptySet())
        val binUris = runCatching { prefs.bin.first() }.getOrDefault(emptySet())
        val photos = runCatching {
            MediaRepository(applicationContext.contentResolver, applicationContext).loadMedia().filterNot {
                it.isVideo || it.isTrashed || it.uri in hiddenUris || it.uri in binUris
            }
        }.getOrElse {
            return@withContext Result.retry()
        }

        if (photos.isEmpty()) return@withContext Result.success()

        val maxItems = inputData.getInt(KEY_MAX_ITEMS_PER_RUN, DEFAULT_MAX_ITEMS_PER_RUN)
            .coerceIn(1, 500)

        val pending = photos.asSequence()
            .filterNot { item ->
                TesseractOcr.hasCachedResultsForSelection(
                    context = applicationContext,
                    uri = Uri.parse(item.uri),
                    engine = partition.engineId,
                    languageCodes = partition.codes,
                    modelId = partition.modelId
                )
            }
            .take(maxItems)
            .toList()

        if (pending.isEmpty()) return@withContext Result.success()

        val tesseractModel = TesseractModel.fromId(modelRaw)
        val isDeepRead = partition.engineId == com.amresalehin.emregallery.ocr.vlm.DeepReadOcrEngine.ENGINE_ID
        try {
            for (item in pending) {
                if (isStopped) break
                currentCoroutineContext().ensureActive()
                try {
                    val mediaUri = Uri.parse(item.uri)
                    val results = when (partition.engineId) {
                        com.amresalehin.emregallery.ocr.vlm.DeepReadOcrEngine.ENGINE_ID ->
                            listOf(
                                com.amresalehin.emregallery.ocr.vlm.DeepReadOcrEngine.recognizeDocument(
                                    context = applicationContext,
                                    uri = mediaUri,
                                    model = com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager.getSelectedModel(applicationContext),
                                    releaseAfterInference = false
                                )
                            )
                        PpOcrV5Engine.ENGINE_ID ->
                            PpOcrV5Engine.recognizeResults(applicationContext, mediaUri, partition.codes)
                        "google_mlkit" ->
                            MlKitOcr.recognizeResults(applicationContext, mediaUri, partition.codes)
                        else ->
                            TesseractOcr.recognizeResults(applicationContext, mediaUri, partition.codes, tesseractModel)
                    }
                    TesseractOcr.saveCachedResults(applicationContext, mediaUri, results)
                    if (embeddingReady && embeddingStore != null &&
                        !embeddingStore.hasMediaEmbedding(item.uri, embeddingModel.id)
                    ) {
                        runCatching {
                            VisionEmbeddingEngine.indexImage(
                                context = applicationContext,
                                uri = mediaUri,
                                model = embeddingModel,
                                store = embeddingStore
                            )
                        }
                    }
                    if (autoEscalateLowConfidence && visionRouter != null && aiStore != null &&
                        partition.engineId == PpOcrV5Engine.ENGINE_ID
                    ) {
                        runCatching {
                            OcrConfidenceEscalator.maybeEscalate(
                                context = applicationContext,
                                mediaUri = item.uri,
                                results = results,
                                aiConfig = aiConfig,
                                relativePathHint = item.relativePath,
                                router = visionRouter,
                                aiStore = aiStore
                            )
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Skip individual unreadable images; already-saved items remain checkpointed.
                }
                yield()
            }
        } finally {
            if (isDeepRead) {
                runCatching { com.amresalehin.emregallery.ocr.vlm.LlamaCppBridge.release() }
            }
        }

        Result.success()
    }

    private fun isForegroundOcrRunning(context: Context): Boolean {
        val statePrefs = context.getSharedPreferences("indexing_service_state", Context.MODE_PRIVATE)
        return statePrefs.getBoolean("running", false)
    }

    companion object {
        const val KEY_MAX_ITEMS_PER_RUN = "max_items_per_run"
        const val DEFAULT_MAX_ITEMS_PER_RUN = 60

        internal fun resolvePartition(
            engineId: String,
            tesseractModelId: String,
            tesseractLanguages: Set<String>,
            mlKitLanguages: Set<String>,
            ppOcrPacks: Set<String>,
            deepReadModelId: String = com.amresalehin.emregallery.ocr.vlm.DeepReadModel.DEFAULT.id
        ): OcrPartition = when (OcrEngine.fromId(engineId)) {
            OcrEngine.DEEP_READ_VLM -> OcrPartition(
                engineId = com.amresalehin.emregallery.ocr.vlm.DeepReadOcrEngine.ENGINE_ID,
                modelId = com.amresalehin.emregallery.ocr.vlm.DeepReadModel.fromId(deepReadModelId).id,
                codes = listOf(com.amresalehin.emregallery.ocr.vlm.DeepReadOcrEngine.LANGUAGE_CODE)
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

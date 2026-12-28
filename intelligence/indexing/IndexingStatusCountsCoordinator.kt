package com.amresalehin.emregallery.intelligence.indexing

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.IndexingForegroundService
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngineFactory
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import com.amresalehin.emregallery.people.engine.YoloFaceEngineFactory
import com.amresalehin.emregallery.people.engine.FaceEngineRegistry
import com.amresalehin.emregallery.people.data.FaceIndexingRepository
import com.amresalehin.emregallery.intelligence.ask.AiIndexingSettings
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.intelligence.ocr.TesseractOcr
import com.amresalehin.emregallery.intelligence.ocr.OcrIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope

/**
 * Coordinates immediate Frame-0 snapshots, media scoping, engine availability status,
 * lightweight OCR-only refreshes, and parallel full-store count refreshes.
 */
internal class IndexingStatusCountsCoordinator(
    private val runtime: IndexingStatusRuntimeState,
    private val scope: CoroutineScope
) {
    private val context: Context get() = runtime.appContext

    /**
     * Synchronously aligns UI state with current navigation/OCR prefs and live foreground service
     * task snapshots so re-opening IndexingStatusScreen never flashes stale values on Frame 0.
     */
    fun syncImmediateSnapshot(
        media: List<MediaItem>,
        ocrEngine: String,
        ocrModel: String,
        mlKitLanguages: Set<String>,
        ppOcrScriptPacks: Set<String>
    ) {
        val photosCount = media.count { !it.isVideo }
        val snapshots = IndexingForegroundService.taskStates.value
        runtime.uiState.update { state ->
            val ocrSnap = snapshots[IndexingForegroundService.TASK_OCR]
            val aiSnap = snapshots[IndexingForegroundService.TASK_AI]
            val semanticSnap = snapshots[IndexingForegroundService.TASK_SEMANTIC]
            val semanticModelSnap = snapshots[IndexingForegroundService.TASK_SEMANTIC_MODEL]
            val faceSnap = snapshots[IndexingForegroundService.TASK_FACE]
            val locSnap = snapshots[IndexingForegroundService.TASK_LOCATION]
            val modelSnap = snapshots[IndexingForegroundService.TASK_MODEL]
            state.copy(
                totalPhotos = photosCount,
                ocr = state.ocr.copy(
                    engine = ocrEngine,
                    model = ocrModel,
                    mlKitLanguages = mlKitLanguages,
                    ppOcrScriptPacks = ppOcrScriptPacks,
                    isRunning = ocrSnap?.running ?: state.ocr.isRunning,
                    isPaused = if (ocrSnap?.running == true) ocrSnap.paused else false,
                    processed = if (ocrSnap?.running == true && ocrSnap.total > 0) ocrSnap.processed else state.ocr.processed,
                    failedCount = if (ocrSnap?.running == true) ocrSnap.failed else state.ocr.failedCount,
                    scopedTotalPhotos = if (ocrSnap?.running == true && ocrSnap.total > 0) ocrSnap.total else state.ocr.scopedTotalPhotos,
                    error = ocrSnap?.error?.takeIf { it != "Cancelled" }
                ),
                ai = state.ai.copy(
                    isRunning = aiSnap?.running ?: state.ai.isRunning,
                    isPaused = if (aiSnap?.running == true) aiSnap.paused else false,
                    processed = if (aiSnap?.running == true && aiSnap.total > 0) aiSnap.processed else state.ai.processed,
                    failedCount = if (aiSnap?.running == true && aiSnap.failed >= 0) aiSnap.failed else state.ai.failedCount,
                    scopedTotalPhotos = if (aiSnap?.running == true && aiSnap.total > 0) aiSnap.total else state.ai.scopedTotalPhotos,
                    error = aiSnap?.error?.takeIf { it != "Cancelled" }
                ),
                semantic = state.semantic.copy(
                    isRunning = semanticSnap?.running ?: state.semantic.isRunning,
                    isPaused = if (semanticSnap?.running == true) semanticSnap.paused else false,
                    isDownloadingModel = semanticModelSnap?.running ?: state.semantic.isDownloadingModel,
                    processed = if (semanticSnap?.running == true && semanticSnap.total > 0) semanticSnap.processed else state.semantic.processed
                ),
                faceFinding = if (faceSnap != null && faceSnap.engineId != YoloFaceConstants.ENGINE_ID) {
                    state.faceFinding.copy(
                        isRunning = faceSnap.running,
                        isPaused = if (faceSnap.running) faceSnap.paused else false,
                        processed = if (faceSnap.running && faceSnap.total > 0) faceSnap.processed else state.faceFinding.processed,
                        scopedTotalPhotos = if (faceSnap.running && faceSnap.total > 0) faceSnap.total else state.faceFinding.scopedTotalPhotos
                    )
                } else state.faceFinding,
                yoloFaceFinding = if (faceSnap != null && faceSnap.engineId == YoloFaceConstants.ENGINE_ID) {
                    state.yoloFaceFinding.copy(
                        isRunning = faceSnap.running,
                        isPaused = if (faceSnap.running) faceSnap.paused else false,
                        processed = if (faceSnap.running && faceSnap.total > 0) faceSnap.processed else state.yoloFaceFinding.processed,
                        scopedTotalPhotos = if (faceSnap.running && faceSnap.total > 0) faceSnap.total else state.yoloFaceFinding.scopedTotalPhotos
                    )
                } else state.yoloFaceFinding,
                location = if (locSnap != null) {
                    state.location.copy(
                        isRunning = locSnap.running,
                        isPaused = if (locSnap.running) locSnap.paused else false,
                        processed = if (locSnap.running && locSnap.total > 0) locSnap.processed else state.location.processed,
                        locatedCount = if (locSnap.running && locSnap.located >= 0) locSnap.located else state.location.locatedCount
                    )
                } else state.location,
                modelDownload = if (modelSnap != null && modelSnap.engineId != YoloFaceConstants.ENGINE_ID) {
                    state.modelDownload.copy(
                        isDownloading = modelSnap.running,
                        isPaused = if (modelSnap.running) modelSnap.paused else false,
                        stage = modelSnap.stage,
                        bytesReceived = modelSnap.bytes,
                        totalBytes = modelSnap.bytesTotal
                    )
                } else state.modelDownload,
                yoloModelDownload = if (modelSnap != null && modelSnap.engineId == YoloFaceConstants.ENGINE_ID) {
                    state.yoloModelDownload.copy(
                        isDownloading = modelSnap.running,
                        isPaused = if (modelSnap.running) modelSnap.paused else false,
                        stage = modelSnap.stage,
                        bytesReceived = modelSnap.bytes,
                        totalBytes = modelSnap.bytesTotal
                    )
                } else state.yoloModelDownload
            )
        }
    }

    fun setMedia(
        media: List<MediaItem>,
        ocrLanguages: Set<String>,
        ocrModel: String = "fast",
        ocrEngine: String = "tesseract",
        mlKitLanguages: Set<String> = setOf("latin"),
        ppOcrScriptPacks: Set<String> = setOf("en")
    ) {
        val visibleMedia = media.filterNot { it.isTrashed }
        val photos = visibleMedia.filterNot { it.isVideo }
        val uris = photos.map { it.uri }
        val mediaUnchanged = runtime.currentPhotoUris == uris && runtime.currentAllMedia.size == visibleMedia.size && runtime.uiState.value.countsReady
        runtime.currentAllMedia = visibleMedia
        runtime.currentPhotos = photos
        runtime.currentPhotoUris = uris
        runtime.currentOcrLanguages = ocrLanguages
        runtime.currentMlKitLanguages = mlKitLanguages
        runtime.currentPpOcrScriptPacks = ppOcrScriptPacks
        runtime.currentOcrModel = ocrModel
        runtime.currentOcrEngine = ocrEngine

        val ocrAllFolders = OcrIndexingSettings.isIndexAllFolders(context)
        val ocrSelectedFolders = OcrIndexingSettings.getSelectedFolders(context)
        val ocrIncludeVideos = OcrIndexingSettings.isVideoOcrEnabled(context)
        val ocrCandidateMedia = if (ocrIncludeVideos) {
            visibleMedia.ifEmpty { photos }
        } else {
            photos
        }
        val scopedOcrPhotos = OcrIndexingSettings.filterMediaForOcrIndexing(context, ocrCandidateMedia) { it.relativePath }
        val semanticProfile = SemanticIndexingSettings.getSelectedProfile(context)
        val semanticAllFolders = SemanticIndexingSettings.isIndexAllFolders(context)
        val semanticSelectedFolders = SemanticIndexingSettings.getSelectedFolders(context)
        val scopedSemanticMedia = SemanticIndexingSettings.filterMediaForSemanticIndexing(context, visibleMedia) { it.relativePath }
        runtime.uiState.update {
            it.copy(
                totalPhotos = photos.size,
                ocr = it.ocr.copy(
                    model = ocrModel,
                    engine = ocrEngine,
                    mlKitLanguages = mlKitLanguages,
                    ppOcrScriptPacks = ppOcrScriptPacks,
                    includeVideos = ocrIncludeVideos,
                    isAllFolders = ocrAllFolders,
                    selectedFolders = ocrSelectedFolders,
                    scopedTotalPhotos = scopedOcrPhotos.size
                ),
                semantic = it.semantic.copy(
                    isAllFolders = semanticAllFolders,
                    selectedFolders = semanticSelectedFolders,
                    scopedTotalPhotos = scopedSemanticMedia.size,
                    selectedProfile = semanticProfile
                )
            )
        }
        if (visibleMedia.isEmpty() && runtime.currentAllMedia.isEmpty()) {
            // Avoid overwriting cached counts with zeros before media finishes loading.
            return
        }
        if (mediaUnchanged) {
            refreshOcrCountsOnly()
        } else {
            refreshCounts()
        }
    }

    /**
     * Lightweight OCR-only count refresh (<2ms) so engine/model/language/folder changes
     * and live OCR updates never re-query Face, Map, AI Vision, Semantic, or Knowledge stores.
     */
    fun refreshOcrCountsOnly() {
        runtime.ocrCountsJob?.cancel()
        runtime.ocrCountsJob = scope.launch {
            val photos = runtime.currentPhotos
            val ocrAllFolders = OcrIndexingSettings.isIndexAllFolders(context)
            val ocrSelectedFolders = OcrIndexingSettings.getSelectedFolders(context)
            val ocrIncludeVideos = OcrIndexingSettings.isVideoOcrEnabled(context)
            val ocrCandidateMedia = if (ocrIncludeVideos) {
                runtime.currentAllMedia.ifEmpty { photos }
            } else {
                photos
            }
            val ocrPhotos = OcrIndexingSettings.filterMediaForOcrIndexing(context, ocrCandidateMedia) { it.relativePath }
            val (processedForSelection, cachedTotal, failedForSelection) = withContext(Dispatchers.IO) {
                val partition = com.amresalehin.emregallery.intelligence.ocr.OcrBackgroundWorker.resolvePartition(
                    engineId = runtime.currentOcrEngine,
                    tesseractModelId = runtime.currentOcrModel,
                    tesseractLanguages = runtime.currentOcrLanguages,
                    mlKitLanguages = runtime.currentMlKitLanguages,
                    ppOcrPacks = runtime.currentPpOcrScriptPacks,
                    deepReadModelId = com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager.getSelectedModel(context).id
                )
                val selectionSet = TesseractOcr.cachedUriSetForSelection(
                    context, partition.engineId, partition.codes, partition.modelId
                )
                val processed = if (selectionSet != null) {
                    ocrPhotos.count { it.uri in selectionSet }
                } else {
                    ocrPhotos.count {
                        TesseractOcr.hasCachedResultsForSelection(
                            context, android.net.Uri.parse(it.uri), partition.engineId, partition.codes, partition.modelId
                        )
                    }
                }
                val failedSet = runCatching {
                    com.amresalehin.emregallery.intelligence.ocr.OcrResultStore.get(context)
                        .failedMediaUrisForSelection(partition.engineId, partition.modelId, partition.codes)
                }.getOrDefault(emptySet())
                val failed = ocrPhotos.count { it.uri in failedSet && (selectionSet == null || it.uri !in selectionSet) }
                Triple(processed, TesseractOcr.cachedResultCount(context), failed)
            }
            runtime.uiState.update { state ->
                state.copy(
                    ocr = state.ocr.copy(
                        processed = if (state.ocr.isRunning) state.ocr.processed else processedForSelection,
                        cachedCount = cachedTotal,
                        failedCount = if (state.ocr.isRunning) state.ocr.failedCount else failedForSelection,
                        includeVideos = ocrIncludeVideos,
                        isAllFolders = ocrAllFolders,
                        selectedFolders = ocrSelectedFolders,
                        scopedTotalPhotos = ocrPhotos.size
                    )
                )
            }
        }
    }

    fun updateEngineState() {
        val (buffaloName, buffaloFailure) = FaceIndexingRepository.queryEngineInfo(context, BuffaloLFaceEngineFactory)
        val (_, yoloFailure) = FaceIndexingRepository.queryEngineInfo(context, YoloFaceEngineFactory)
        val modelStatus = FaceRecognitionSettings.refreshModelStatus(context)
        val buffaloInstalled = modelStatus.isBuffaloLInstalled
        val yoloInstalled = modelStatus.isYoloInstalled

        runtime.uiState.update { state ->
            state.copy(
                engine = EngineState(
                    isBuffaloLInstalled = buffaloInstalled,
                    isYoloInstalled = yoloInstalled,
                    activeEngineName = buffaloName,
                    activeEngineId = FaceEngineRegistry.activeId,
                    primaryModelFailure = buffaloFailure,
                    yoloModelFailure = yoloFailure
                )
            )
        }
    }

    fun refreshCounts(userInitiated: Boolean = false) {
        updateEngineState()
        if (userInitiated) {
            IndexingStatusCountsCache.clear(context)
            scope.launch(Dispatchers.IO) {
                com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.refreshModelInventory(context)
            }
            com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.notifyModelInventoryChanged()
            syncImmediateSnapshot(
                media = runtime.currentAllMedia.ifEmpty { runtime.currentPhotos },
                ocrEngine = runtime.currentOcrEngine,
                ocrModel = runtime.currentOcrModel,
                mlKitLanguages = runtime.currentMlKitLanguages,
                ppOcrScriptPacks = runtime.currentPpOcrScriptPacks
            )
            runtime.uiState.update { it.copy(isRefreshing = true) }
        }
        runtime.refreshCountsJob?.cancel()
        runtime.refreshCountsJob = scope.launch {
            val startedAtMs = android.os.SystemClock.elapsedRealtime()
            try {
            val photos = runtime.currentPhotos
            val ocrIsAllFolders = OcrIndexingSettings.isIndexAllFolders(context)
            val ocrSelectedFolders = OcrIndexingSettings.getSelectedFolders(context)
            val ocrIncludeVideos = OcrIndexingSettings.isVideoOcrEnabled(context)
            val ocrCandidateMedia = if (ocrIncludeVideos) {
                runtime.currentAllMedia.ifEmpty { photos }
            } else {
                photos
            }
            val ocrPhotos = OcrIndexingSettings.filterMediaForOcrIndexing(context, ocrCandidateMedia) { it.relativePath }
            val isAll = FaceRecognitionSettings.isIndexAllFolders(context)
            val selectedFolders = FaceRecognitionSettings.getSelectedFolders(context)
            val faceCandidateMedia = if (FaceRecognitionSettings.isVideoRecognitionEnabled(context)) {
                runtime.currentAllMedia.ifEmpty { photos }
            } else {
                photos
            }
            val facePhotos = FaceRecognitionSettings.filterMediaForFaceIndexing(context, faceCandidateMedia) { it.relativePath }
            val facePhotoUris = facePhotos.map { it.uri }

            val aiIsAllFolders = AiIndexingSettings.isIndexAllFolders(context)
            val aiSelectedFolders = AiIndexingSettings.getSelectedFolders(context)
            val aiPhotos = AiIndexingSettings.filterMediaForAiIndexing(context, photos) { it.relativePath }
            val aiPhotoUris = aiPhotos.map { it.uri }

            val semanticProfile = SemanticIndexingSettings.getSelectedProfile(context)
            val semanticIsAllFolders = SemanticIndexingSettings.isIndexAllFolders(context)
            val semanticSelectedFolders = SemanticIndexingSettings.getSelectedFolders(context)
            val semanticMedia = SemanticIndexingSettings.filterMediaForSemanticIndexing(context, runtime.currentAllMedia.ifEmpty { photos }) { it.relativePath }


            val result = withContext(Dispatchers.IO) {
                coroutineScope {
                    val ocrDeferred = async {
                        val partition = com.amresalehin.emregallery.intelligence.ocr.OcrBackgroundWorker.resolvePartition(
                            engineId = runtime.currentOcrEngine,
                            tesseractModelId = runtime.currentOcrModel,
                            tesseractLanguages = runtime.currentOcrLanguages,
                            mlKitLanguages = runtime.currentMlKitLanguages,
                            ppOcrPacks = runtime.currentPpOcrScriptPacks,
                            deepReadModelId = com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager.getSelectedModel(context).id
                        )
                        val selectionSet = TesseractOcr.cachedUriSetForSelection(
                            context, partition.engineId, partition.codes, partition.modelId
                        )
                        val processedForSelection = if (selectionSet != null) {
                            ocrPhotos.count { it.uri in selectionSet }
                        } else {
                            ocrPhotos.count {
                                TesseractOcr.hasCachedResultsForSelection(
                                    context, android.net.Uri.parse(it.uri), partition.engineId, partition.codes, partition.modelId
                                )
                            }
                        }
                        val failedSet = runCatching {
                            com.amresalehin.emregallery.intelligence.ocr.OcrResultStore.get(context)
                                .failedMediaUrisForSelection(partition.engineId, partition.modelId, partition.codes)
                        }.getOrDefault(emptySet())
                        val failedForSelection = ocrPhotos.count {
                            it.uri in failedSet && (selectionSet == null || it.uri !in selectionSet)
                        }
                        Triple(processedForSelection, TesseractOcr.cachedResultCount(context), failedForSelection)
                    }
                    val buffaloDeferred = async {
                        runtime.faceStore.getEngineIndexingSnapshot(facePhotoUris, BuffaloLFaceEngine.ENGINE_ID) to
                            runtime.faceStore.summaries(BuffaloLFaceEngine.ENGINE_ID)
                    }
                    val yoloDeferred = async {
                        runtime.faceStore.getEngineIndexingSnapshot(facePhotoUris, YoloFaceConstants.ENGINE_ID) to
                            runtime.faceStore.summaries(YoloFaceConstants.ENGINE_ID)
                    }
                    val locDeferred = async {
                        val locCache = com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache.getInstance(context.applicationContext)
                        val locMap = locCache.loadAll()
                        photos.count { locMap.containsKey(it.uri) } to locMap.values.count { it.point != null }
                    }
                    val aiDeferred = async {
                        Triple(
                            runtime.aiStore.getCompletedCount(aiPhotoUris),
                            runtime.aiStore.getFailedItems(aiPhotoUris),
                            runtime.aiPrefs.currentConfigFor(AiFeatureSlot.MEDIA_ANALYSIS)
                        )
                    }
                    val semanticDeferred = async {
                        val isInstalled = SemanticModelManager.isInstalled(context, semanticProfile)
                        val knowledgeUris = runtime.knowledgeStore.getIndexedHashes(semanticProfile.knowledgeModelId).keys
                        val failedKnowledgeUris = runtime.knowledgeStore.getFailedHashes(semanticProfile.knowledgeModelId).keys
                        val clipUris = runtime.semanticStore.getIndexedUris(semanticProfile.visionModelId)
                        val failedClipUris = runtime.semanticStore.getFailedUris(semanticProfile.visionModelId)
                        val knowledgeModelInstalled = SemanticModelManager.isKnowledgeModelInstalled(context, semanticProfile)
                        var count = 0
                        var failedCount = 0
                        for (item in semanticMedia) {
                            val kbFailed = knowledgeModelInstalled && item.uri in failedKnowledgeUris && item.uri !in knowledgeUris
                            val visFailed = !item.isVideo && item.uri in failedClipUris && item.uri !in clipUris
                            if (kbFailed || visFailed) failedCount++
                            val hasKnowledge = !knowledgeModelInstalled || item.uri in knowledgeUris || item.uri in failedKnowledgeUris
                            val hasVisual = item.isVideo || item.uri in clipUris || item.uri in failedClipUris
                            if (hasKnowledge && hasVisual) count++
                        }
                        Triple(count, isInstalled, failedCount)
                    }

                    val (oCount, oFiles, oFailed) = ocrDeferred.await()
                    val (buffaloSnap, bSummaries) = buffaloDeferred.await()
                    val (yoloSnap, eSummaries) = yoloDeferred.await()
                    val (lProcessed, lLocated) = locDeferred.await()
                    val (aiProcessed, aiFailedItems, aiConfig) = aiDeferred.await()
                    val (semanticProcessed, semanticInstalled, semanticFailed) = semanticDeferred.await()

                    FullCountsResult(
                        oCount, oFiles, oFailed,
                        buffaloSnap.indexedCount, buffaloSnap.mediaWithFacesCount, buffaloSnap.totalFacesCount,
                        buffaloSnap.failedCount, bSummaries, buffaloSnap.failedMedia,
                        yoloSnap.indexedCount, yoloSnap.mediaWithFacesCount, yoloSnap.totalFacesCount,
                        yoloSnap.failedCount, eSummaries, yoloSnap.failedMedia,
                        lProcessed, lLocated,
                        aiProcessed, aiFailedItems.size, aiFailedItems,
                        aiConfig.isConfigured, aiConfig.modelId, aiConfig.endpointHost, aiConfig.providerId,
                        semanticProcessed, semanticInstalled, semanticFailed,
                        0, 0, 0, 0, 0, 0,
                        false, "", ""
                    )
                }
            }

            runtime.uiState.update { state ->
                val totalPhotos = photos.size
                val scopedFaceTotal = facePhotos.size
                state.copy(
                    countsReady = true,
                    totalPhotos = totalPhotos,
                    ocr = state.ocr.copy(
                        processed = if (state.ocr.isRunning) state.ocr.processed else result.ocrProcessed.coerceIn(0, ocrPhotos.size),
                        cachedCount = result.ocrCached,
                        failedCount = if (state.ocr.isRunning) state.ocr.failedCount else result.ocrFailedCount,
                        includeVideos = ocrIncludeVideos,
                        isAllFolders = ocrIsAllFolders,
                        selectedFolders = ocrSelectedFolders,
                        scopedTotalPhotos = ocrPhotos.size
                    ),
                    ai = state.ai.copy(
                        processed = if (state.ai.isRunning) state.ai.processed else result.aiProcessed.coerceIn(0, aiPhotos.size),
                        failedCount = if (state.ai.isRunning) state.ai.failedCount else result.aiFailedCount,
                        failedItems = result.aiFailedItems,
                        hasApiKey = result.aiConfigured,
                        modelId = result.aiModelId,
                        endpointLabel = result.aiEndpointLabel,
                        selectedProviderId = result.aiProviderId,
                        isAllFolders = aiIsAllFolders,
                        selectedFolders = aiSelectedFolders,
                        scopedTotalPhotos = if (state.ai.isRunning && state.ai.scopedTotalPhotos > 0) state.ai.scopedTotalPhotos else aiPhotos.size
                    ),
                    semantic = state.semantic.copy(
                        processed = if (state.semantic.isRunning) state.semantic.processed else result.semanticProcessed.coerceIn(0, semanticMedia.size),
                        failedCount = result.semanticFailedCount,
                        isModelInstalled = result.semanticInstalled,
                        isAllFolders = semanticIsAllFolders,
                        selectedFolders = semanticSelectedFolders,
                        scopedTotalPhotos = semanticMedia.size,
                        selectedProfile = semanticProfile
                    ),
                    faceFinding = state.faceFinding.copy(
                        processed = if (state.faceFinding.isRunning) state.faceFinding.processed else result.buffaloProcessed.coerceIn(0, scopedFaceTotal),
                        successfulCount = result.buffaloWithFaces.coerceIn(0, scopedFaceTotal),
                        totalDetected = result.buffaloDetected,
                        failedCount = result.buffaloFailures,
                        failedItems = result.buffaloFailedItems,
                        isAllFolders = isAll,
                        selectedFolders = selectedFolders,
                        scopedTotalPhotos = scopedFaceTotal
                    ),
                    clustering = state.clustering.copy(
                        summaries = result.buffaloSummaries
                    ),
                    yoloFaceFinding = state.yoloFaceFinding.copy(
                        processed = if (state.yoloFaceFinding.isRunning) state.yoloFaceFinding.processed else result.yoloProcessed.coerceIn(0, scopedFaceTotal),
                        successfulCount = result.yoloWithFaces.coerceIn(0, scopedFaceTotal),
                        totalDetected = result.yoloDetected,
                        failedCount = result.yoloFailures,
                        failedItems = result.yoloFailedItems,
                        isAllFolders = isAll,
                        selectedFolders = selectedFolders,
                        scopedTotalPhotos = scopedFaceTotal
                    ),
                    yoloClustering = state.yoloClustering.copy(
                        summaries = result.yoloSummaries
                    ),
                    location = state.location.copy(
                        processed = if (state.location.isRunning) state.location.processed else result.locProcessed.coerceIn(0, totalPhotos),
                        locatedCount = if (state.location.isRunning) state.location.locatedCount else result.locLocated
                    )
                )
            }

            val totalPhotos = photos.size
            val scopedFaceTotal = facePhotos.size
            if (totalPhotos > 0 || runtime.currentAllMedia.isNotEmpty() || userInitiated) IndexingStatusCountsCache.save(
                context,
                CachedIndexingCounts(
                    totalPhotos = totalPhotos,
                    ocrProcessed = result.ocrProcessed.coerceIn(0, ocrPhotos.size),
                    ocrCached = result.ocrCached,
                    ocrFailedCount = result.ocrFailedCount,
                    ocrScopedTotal = ocrPhotos.size,
                    aiProcessed = result.aiProcessed.coerceIn(0, aiPhotos.size),
                    aiFailedCount = result.aiFailedCount,
                    aiScopedTotal = aiPhotos.size,
                    semanticProcessed = result.semanticProcessed.coerceIn(0, semanticMedia.size),
                    semanticScopedTotal = semanticMedia.size,
                    semanticInstalled = result.semanticInstalled,
                    buffaloProcessed = result.buffaloProcessed.coerceIn(0, scopedFaceTotal),
                    buffaloWithFaces = result.buffaloWithFaces.coerceIn(0, scopedFaceTotal),
                    buffaloDetected = result.buffaloDetected,
                    buffaloFailedCount = result.buffaloFailures,
                    faceScopedTotal = scopedFaceTotal,
                    yoloProcessed = result.yoloProcessed.coerceIn(0, scopedFaceTotal),
                    yoloWithFaces = result.yoloWithFaces.coerceIn(0, scopedFaceTotal),
                    yoloDetected = result.yoloDetected,
                    yoloFailedCount = result.yoloFailures,
                    locProcessed = result.locProcessed.coerceIn(0, totalPhotos),
                    locLocated = result.locLocated,
                    knowledgeProcessed = result.knowledgeMultimodal.coerceIn(0, result.knowledgeMultimodalEligible),
                    knowledgeMultimodal = result.knowledgeMultimodal.coerceIn(0, result.knowledgeMultimodalEligible),
                    knowledgeClaims = result.knowledgeClaims,
                    knowledgeEvidence = result.knowledgeEvidence,
                    knowledgeFailed = result.knowledgeFailed,
                    knowledgeScopedTotal = result.knowledgeMultimodalEligible
                )
            )
            if (userInitiated) {
                val elapsed = android.os.SystemClock.elapsedRealtime() - startedAtMs
                if (elapsed < 280L) {
                    kotlinx.coroutines.delay(280L - elapsed)
                }
            }
            } finally {
                if (userInitiated) {
                    runtime.uiState.update { it.copy(isRefreshing = false) }
                }
            }
        }
    }

    private data class FullCountsResult(
        val ocrProcessed: Int,
        val ocrCached: Int,
        val ocrFailedCount: Int,
        val buffaloProcessed: Int,
        val buffaloWithFaces: Int,
        val buffaloDetected: Int,
        val buffaloFailures: Int,
        val buffaloSummaries: List<com.amresalehin.emregallery.people.data.FaceClusterSummary>,
        val buffaloFailedItems: List<Pair<String, String>>,
        val yoloProcessed: Int,
        val yoloWithFaces: Int,
        val yoloDetected: Int,
        val yoloFailures: Int,
        val yoloSummaries: List<com.amresalehin.emregallery.people.data.FaceClusterSummary>,
        val yoloFailedItems: List<Pair<String, String>>,
        val locProcessed: Int,
        val locLocated: Int,
        val aiProcessed: Int,
        val aiFailedCount: Int,
        val aiFailedItems: List<Pair<String, String>>,
        val aiConfigured: Boolean,
        val aiModelId: String,
        val aiEndpointLabel: String,
        val aiProviderId: String,
        val semanticProcessed: Int,
        val semanticInstalled: Boolean,
        val semanticFailedCount: Int,
        val knowledgeProcessed: Int,
        val knowledgeMultimodal: Int,
        val knowledgeMultimodalEligible: Int,
        val knowledgeClaims: Int,
        val knowledgeEvidence: Int,
        val knowledgeFailed: Int,
        val knowledgeAiConfigured: Boolean,
        val knowledgeModelId: String,
        val knowledgeProviderId: String
    )
}

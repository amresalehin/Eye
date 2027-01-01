package com.amresalehin.emre.ai.indexing

import android.content.Context
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emre.people.engine.YoloFaceConstants
import com.amresalehin.emre.people.data.FaceStoreEvents
import com.amresalehin.emre.people.data.StageProgress
import com.amresalehin.emre.people.data.StageState
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope

/**
 * Subscribes to foreground-service task snapshots, model inventory/store update events,
 * and AI provider configuration flows to keep [IndexingStatusUiState] live.
 */
internal class IndexingStatusServiceMonitor(
    private val runtime: IndexingStatusRuntimeState,
    private val scope: CoroutineScope,
    private val onUpdateEngineState: () -> Unit,
    private val onRefreshCounts: () -> Unit,
    private val onRefreshOcrCountsOnly: () -> Unit
) {
    private val context: Context get() = runtime.appContext

    fun start() {
        startServiceMonitoring()
        scope.launch {
            FaceRecognitionSettings.faceModelStatusFlow(context).collect { modelStatus ->
                runtime.uiState.update { state ->
                    if (state.engine.isBuffaloLInstalled == modelStatus.isBuffaloLInstalled &&
                        state.engine.isYoloInstalled == modelStatus.isYoloInstalled
                    ) {
                        state
                    } else {
                        state.copy(
                            engine = state.engine.copy(
                                isBuffaloLInstalled = modelStatus.isBuffaloLInstalled,
                                isYoloInstalled = modelStatus.isYoloInstalled
                            )
                        )
                    }
                }
            }
        }
        scope.launch {
            com.amresalehin.emre.backup.BackupRestoreEvents.restoreCompleted.collect {
                onRefreshCounts()
            }
        }
        scope.launch {
            kotlinx.coroutines.flow.combine(
                runtime.aiPrefs.configFor(AiFeatureSlot.MEDIA_ANALYSIS),
                com.amresalehin.emre.ai.ocr.OcrSyncEvents.modelInventoryVersion,
                com.amresalehin.emre.core.storage.StorageSyncEvents.modelInventoryVersion
            ) { _, _, _ -> Unit }.collect {
                val cfg = withContext(Dispatchers.IO) {
                    runtime.aiPrefs.currentConfigFor(AiFeatureSlot.MEDIA_ANALYSIS)
                }
                runtime.uiState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            hasApiKey = cfg.isConfigured,
                            modelId = cfg.modelId,
                            endpointLabel = cfg.endpointHost,
                            selectedProviderId = cfg.providerId
                        )
                    )
                }
            }
        }
        scope.launch {
            kotlinx.coroutines.flow.combine(
                runtime.aiPrefs.providers,
                com.amresalehin.emre.ai.ocr.OcrSyncEvents.modelInventoryVersion,
                com.amresalehin.emre.core.storage.StorageSyncEvents.modelInventoryVersion
            ) { providers, _, _ -> providers }.collect { providers ->
                val (installedIds, localProfiles) = withContext(Dispatchers.IO) {
                    val ids = com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel.GENERAL_VISION_PRIORITY
                        .filter { com.amresalehin.emre.ai.ocr.aireader.VlmModelManager.isModelInstalled(context, it) }
                        .mapTo(HashSet()) { it.id }
                    val locals = com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer.installedVisionProviderProfiles(context)
                    ids to locals
                }
                val remoteConfigured = providers.filter {
                    it.isConfigured && !com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl)
                }
                val configured = (localProfiles + remoteConfigured).distinctBy { it.id }
                runtime.uiState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            configuredProviders = configured,
                            providersLoaded = true,
                            installedLocalVlmIds = installedIds
                        )
                    )
                }
            }
        }
        scope.launch {
            var firstFaceEvent = true
            FaceStoreEvents.versionFlow.collect {
                if (firstFaceEvent) {
                    firstFaceEvent = false
                    return@collect
                }
                val s = runtime.uiState.value
                val faceBusy = s.yoloFaceFinding.isRunning ||
                    s.faceFinding.isRunning ||
                    s.yoloClustering.isClusteringRunning ||
                    s.clustering.isClusteringRunning
                if (!faceBusy) {
                    onRefreshCounts()
                }
            }
        }
        scope.launch {
            var first = true
            com.amresalehin.emre.ai.ocr.OcrSyncEvents.dataVersion.collect {
                if (first) {
                    first = false
                    return@collect
                }
                if (!runtime.uiState.value.ocr.isRunning) {
                    onRefreshOcrCountsOnly()
                }
            }
        }
        scope.launch {
            var first = true
            com.amresalehin.emre.ai.ocr.OcrSyncEvents.selectedVlmOcrModelId.collect {
                if (first) {
                    first = false
                    return@collect
                }
                onRefreshOcrCountsOnly()
            }
        }
        scope.launch {
            var first = true
            com.amresalehin.emre.ai.ocr.OcrSyncEvents.folderScopeVersion.collect {
                if (first) {
                    first = false
                    return@collect
                }
                onRefreshOcrCountsOnly()
            }
        }
        scope.launch {
            var first = true
            com.amresalehin.emre.ai.ocr.OcrSyncEvents.modelInventoryVersion.collect {
                if (first) {
                    first = false
                    return@collect
                }
                onRefreshOcrCountsOnly()
            }
        }
        scope.launch {
            com.amresalehin.emre.ai.settings.AiStoreEvents.updates.collect {
                if (!runtime.uiState.value.ai.isRunning) {
                    onRefreshCounts()
                }
            }
        }
        scope.launch {
            var first = true
            com.amresalehin.emre.core.storage.StorageSyncEvents.modelInventoryVersion.collect {
                if (first) {
                    first = false
                    return@collect
                }
                onRefreshCounts()
            }
        }
    }

    private fun startServiceMonitoring() {
        scope.launch {
            IndexingForegroundService.status(context)
            val prevRunningByTask = mutableMapOf<String, Boolean>()
            IndexingForegroundService.taskStates.collect { snapshots ->
                val now = System.currentTimeMillis()
                fun parseStage(stateStr: String, proc: Int, tot: Int): com.amresalehin.emre.people.data.StageProgress {
                    val s = runCatching { com.amresalehin.emre.people.data.StageState.valueOf(stateStr) }
                        .getOrDefault(com.amresalehin.emre.people.data.StageState.PENDING)
                    val pct = if (tot > 0) (proc * 100 / tot).coerceIn(0, 100) else if (s == com.amresalehin.emre.people.data.StageState.COMPLETED) 100 else 0
                    return com.amresalehin.emre.people.data.StageProgress(s, proc, tot, pct)
                }

                fun shouldApplySnapshot(taskKey: String, snap: com.amresalehin.emre.ai.indexing.service.IndexingTaskSnapshot): Boolean {
                    val guarded = now < (runtime.optimisticGuardUntilByTask[taskKey] ?: 0L)
                    if (snap.running) return true
                    if (snap.error == "Cancelled") {
                        runtime.optimisticGuardUntilByTask.remove(taskKey)
                        return true
                    }
                    // Never allow a stale non-running snapshot from a prior run to overwrite an active optimistic start.
                    if (guarded) return false
                    return true
                }

                var anyFinished = false
                runtime.uiState.update { state ->
                    var newOcr = state.ocr
                    var newAi = state.ai
                    var newSemantic = state.semantic
                    var newFace = state.faceFinding
                    var newYoloFace = state.yoloFaceFinding
                    var newLocation = state.location
                    var newDownload = state.modelDownload
                    var newYoloDownload = state.yoloModelDownload

                    snapshots[IndexingForegroundService.TASK_OCR]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_OCR, snap)) {
                            val ipm = if (snap.running && !snap.paused) runtime.calculateRate(snap.processed - runtime.ocrStartProcessed, runtime.ocrStartTimeMillis) else 0
                            newOcr = newOcr.copy(
                                isRunning = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                processed = if (snap.running && snap.total > 0) snap.processed else newOcr.processed,
                                failedCount = if (snap.running) snap.failed else newOcr.failedCount,
                                scopedTotalPhotos = if (snap.running && snap.total > 0) snap.total else newOcr.scopedTotalPhotos,
                                itemsPerMinute = ipm,
                                error = snap.error?.takeIf { it != "Cancelled" }
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_OCR] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_OCR] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_AI]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_AI, snap)) {
                            val ipm = if (snap.running && !snap.paused) runtime.calculateRate(snap.processed - runtime.aiStartProcessed, runtime.aiStartTimeMillis) else 0
                            newAi = newAi.copy(
                                isRunning = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                processed = if (snap.running && snap.total > 0) snap.processed else newAi.processed,
                                failedCount = if (snap.running && snap.failed >= 0) snap.failed else newAi.failedCount,
                                scopedTotalPhotos = if (snap.running && snap.total > 0) snap.total else newAi.scopedTotalPhotos,
                                currentItemName = if (snap.running) snap.currentItemName else "",
                                error = snap.error?.takeIf { it != "Cancelled" },
                                itemsPerMinute = ipm
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_AI] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_AI] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_FACE]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_FACE, snap)) {
                            val detStage = parseStage(snap.detectionState, snap.detectionProcessed, snap.detectionTotal)
                            val embStage = parseStage(snap.embeddingState, snap.embeddingProcessed, snap.embeddingTotal)
                            val cluStage = parseStage(snap.clusteringState, snap.clusteringProcessed, snap.clusteringTotal)
                            if (snap.engineId == YoloFaceConstants.ENGINE_ID) {
                                val ipm = if (snap.running && !snap.paused) runtime.calculateRate(snap.processed - runtime.yoloFaceStartProcessed, runtime.yoloFaceStartTimeMillis) else 0
                                newYoloFace = newYoloFace.copy(
                                    isRunning = snap.running,
                                    isPaused = if (snap.running) snap.paused else false,
                                    processed = if (snap.running && snap.total > 0) snap.processed else newYoloFace.processed,
                                    scopedTotalPhotos = if (snap.running && snap.total > 0) snap.total else newYoloFace.scopedTotalPhotos,
                                    successfulCount = if (snap.running && snap.photosWithFaces >= 0) snap.photosWithFaces else newYoloFace.successfulCount,
                                    totalDetected = if (snap.running && snap.faces >= 0) snap.faces else newYoloFace.totalDetected,
                                    failedCount = if (snap.running && snap.failed >= 0) snap.failed else newYoloFace.failedCount,
                                    error = snap.error?.takeIf { it != "Cancelled" },
                                    itemsPerMinute = ipm,
                                    currentItemName = if (snap.running) snap.currentItemName else "",
                                    currentItemStatus = if (snap.running) snap.currentItemStatus else "",
                                    groupingStatus = if (snap.running) snap.groupingStatus else newYoloFace.groupingStatus,
                                    activeEngineId = snap.engineId,
                                    detectionStage = if (snap.running) detStage else newYoloFace.detectionStage,
                                    embeddingStage = if (snap.running) embStage else newYoloFace.embeddingStage,
                                    clusteringStage = if (snap.running) cluStage else newYoloFace.clusteringStage
                                )
                            } else {
                                val ipm = if (snap.running && !snap.paused) runtime.calculateRate(snap.processed - runtime.faceStartProcessed, runtime.faceStartTimeMillis) else 0
                                newFace = newFace.copy(
                                    isRunning = snap.running,
                                    isPaused = if (snap.running) snap.paused else false,
                                    processed = if (snap.running && snap.total > 0) snap.processed else newFace.processed,
                                    scopedTotalPhotos = if (snap.running && snap.total > 0) snap.total else newFace.scopedTotalPhotos,
                                    successfulCount = if (snap.running && snap.photosWithFaces >= 0) snap.photosWithFaces else newFace.successfulCount,
                                    totalDetected = if (snap.running && snap.faces >= 0) snap.faces else newFace.totalDetected,
                                    failedCount = if (snap.running && snap.failed >= 0) snap.failed else newFace.failedCount,
                                    error = snap.error?.takeIf { it != "Cancelled" },
                                    itemsPerMinute = ipm,
                                    currentItemName = if (snap.running) snap.currentItemName else "",
                                    currentItemStatus = if (snap.running) snap.currentItemStatus else "",
                                    groupingStatus = if (snap.running) snap.groupingStatus else newFace.groupingStatus,
                                    activeEngineId = snap.engineId,
                                    detectionStage = if (snap.running) detStage else newFace.detectionStage,
                                    embeddingStage = if (snap.running) embStage else newFace.embeddingStage,
                                    clusteringStage = if (snap.running) cluStage else newFace.clusteringStage
                                )
                            }
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_FACE] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_FACE] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_MODEL]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_MODEL, snap)) {
                            if (snap.engineId == YoloFaceConstants.ENGINE_ID) {
                                newYoloDownload = newYoloDownload.copy(
                                    isDownloading = snap.running,
                                    isPaused = if (snap.running) snap.paused else false,
                                    stage = snap.stage,
                                    bytesReceived = snap.bytes,
                                    totalBytes = snap.bytesTotal,
                                    speedBytesPerSec = snap.speed,
                                    etaSeconds = snap.eta,
                                    engineId = snap.engineId,
                                    error = snap.error
                                )
                            } else {
                                newDownload = newDownload.copy(
                                    isDownloading = snap.running,
                                    isPaused = if (snap.running) snap.paused else false,
                                    stage = snap.stage,
                                    bytesReceived = snap.bytes,
                                    totalBytes = snap.bytesTotal,
                                    speedBytesPerSec = snap.speed,
                                    etaSeconds = snap.eta,
                                    engineId = snap.engineId,
                                    error = snap.error
                                )
                            }
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_MODEL] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_MODEL] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_LOCATION]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_LOCATION, snap)) {
                            val ipm = if (snap.running && !snap.paused) runtime.calculateRate(snap.processed - runtime.locationStartProcessed, runtime.locationStartTimeMillis) else 0
                            newLocation = newLocation.copy(
                                isRunning = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                processed = if (snap.running && snap.total > 0) snap.processed else newLocation.processed,
                                locatedCount = if (snap.running && snap.located >= 0) snap.located else newLocation.locatedCount,
                                itemsPerMinute = ipm
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_LOCATION] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_LOCATION] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_SEMANTIC]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_SEMANTIC, snap)) {
                            newSemantic = newSemantic.copy(
                                isRunning = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                processed = if (snap.running && snap.total > 0) snap.processed else newSemantic.processed,
                                scopedTotalPhotos = if (snap.running && snap.total > 0) snap.total else newSemantic.scopedTotalPhotos,
                                failedCount = if (snap.running && snap.failed >= 0) snap.failed else newSemantic.failedCount,
                                currentItemName = if (snap.running) snap.currentItemName else "",
                                error = snap.error?.takeIf { it != "Cancelled" }
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_SEMANTIC] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_SEMANTIC] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_SEMANTIC_MODEL]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_SEMANTIC_MODEL, snap)) {
                            newSemantic = newSemantic.copy(
                                isDownloadingModel = snap.running,
                                downloadBytes = snap.bytes,
                                downloadTotalBytes = snap.bytesTotal,
                                error = snap.error
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_SEMANTIC_MODEL] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_SEMANTIC_MODEL] = snap.running
                    }


                    state.copy(
                        ocr = newOcr,
                        ai = newAi,
                        semantic = newSemantic,
                        faceFinding = newFace,
                        yoloFaceFinding = newYoloFace,
                        location = newLocation,
                        modelDownload = newDownload,
                        yoloModelDownload = newYoloDownload
                    )
                }

                if (anyFinished) {
                    onRefreshCounts()
                }
            }
        }
    }
}

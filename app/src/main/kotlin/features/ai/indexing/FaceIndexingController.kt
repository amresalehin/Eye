package com.amresalehin.emre.ai.indexing

import android.content.Context
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emre.people.engine.BuffaloLFaceEngine
import com.amresalehin.emre.people.engine.FaceClustering
import com.amresalehin.emre.people.engine.YoloFaceConstants
import com.amresalehin.emre.people.engine.YoloFaceModelManager
import com.amresalehin.emre.people.data.FaceStoreEvents
import com.amresalehin.emre.people.data.StageProgress
import com.amresalehin.emre.people.data.StageState
import com.amresalehin.emre.people.engine.FaceProcessingCoordinator
import com.amresalehin.emre.people.engine.FaceProcessingOperation
import kotlinx.coroutines.CancellationException
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope

/**
 * Manages face-finding lifecycle, model downloads, manual face clustering/reset,
 * folder scoping, and recognition tuning thresholds for YOLO and BuffaloL engines.
 */
internal class FaceIndexingController(
    private val runtime: IndexingStatusRuntimeState,
    private val scope: CoroutineScope,
    private val onRefreshCounts: () -> Unit
) {
    // Both YOLO and Buffalo-L share FaceClustering.STRATEGY_VERSION via live inline assignment.

    private val context: Context get() = runtime.appContext

    fun retryFailedFaces(engineId: String = YoloFaceConstants.ENGINE_ID) {
        val state = runtime.uiState.value
        val isInstalled = if (engineId == YoloFaceConstants.ENGINE_ID) state.engine.isYoloInstalled else state.engine.isBuffaloLInstalled
        if (!isInstalled ||
            state.faceFinding.isRunning || state.yoloFaceFinding.isRunning ||
            state.modelDownload.isDownloading || state.yoloModelDownload.isDownloading
        ) return
        if (engineId == YoloFaceConstants.ENGINE_ID) {
            runtime.uiState.update { it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(isRunning = true, isPaused = false, error = null)) }
        } else {
            runtime.uiState.update { it.copy(faceFinding = it.faceFinding.copy(isRunning = true, isPaused = false, error = null)) }
        }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_FACE] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.retryFailedFaces(context, engineId)
    }

    fun toggleFaceFinding(
        onNeedsModelDownload: (rescanAll: Boolean) -> Unit,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        val state = runtime.uiState.value
        val targetState = if (engineId == YoloFaceConstants.ENGINE_ID) state.yoloFaceFinding else state.faceFinding
        if (targetState.isRunning) {
            val paused = !targetState.isPaused
            if (engineId == YoloFaceConstants.ENGINE_ID) {
                runtime.uiState.update { it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(isPaused = paused)) }
            } else {
                runtime.uiState.update { it.copy(faceFinding = it.faceFinding.copy(isPaused = paused)) }
            }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_FACE) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_FACE)
            return
        }

        val faceCandidateMedia = if (FaceRecognitionSettings.isVideoRecognitionEnabled(context)) {
            runtime.currentAllMedia.ifEmpty { runtime.currentPhotos }
        } else {
            runtime.currentPhotos
        }
        if (faceCandidateMedia.isEmpty()) return

        val isInstalled = if (engineId == YoloFaceConstants.ENGINE_ID) state.engine.isYoloInstalled else state.engine.isBuffaloLInstalled

        // Only prevent concurrent face/model tasks on the shared face store; OCR and AI Vision can run concurrently.
        if (state.modelDownload.isDownloading || state.yoloModelDownload.isDownloading ||
            state.faceFinding.isRunning || state.yoloFaceFinding.isRunning
        ) return

        // Avoid main-thread full-library filtering on click when scopedTotalPhotos is already known.
        val effectiveFaceTotal = if (targetState.scopedTotalPhotos > 0) {
            targetState.scopedTotalPhotos
        } else {
            FaceRecognitionSettings.filterMediaForFaceIndexing(context, faceCandidateMedia) { it.relativePath }.size
        }

        if (targetState.processed >= effectiveFaceTotal && effectiveFaceTotal > 0) {
            clearAndRescanFaces(onNeedsModelDownload = { onNeedsModelDownload(true) }, engineId = engineId)
            return
        }

        if (!isInstalled) {
            runtime.rescanAllRequested = false
            onNeedsModelDownload(false)
            return
        }

        if (engineId == YoloFaceConstants.ENGINE_ID) {
            runtime.yoloFaceStartTimeMillis = System.currentTimeMillis()
            runtime.yoloFaceStartProcessed = state.yoloFaceFinding.processed
            runtime.uiState.update { it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(isRunning = true, isPaused = false, currentItemStatus = "Starting…", error = null)) }
        } else {
            runtime.faceStartTimeMillis = System.currentTimeMillis()
            runtime.faceStartProcessed = state.faceFinding.processed
            runtime.uiState.update { it.copy(faceFinding = it.faceFinding.copy(isRunning = true, isPaused = false, currentItemStatus = "Starting…", error = null)) }
        }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_FACE] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.startFace(context, rescanAll = false, engineId = engineId)
    }

    fun setFaceIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        val state = runtime.uiState.value
        if (state.faceFinding.isRunning || state.yoloFaceFinding.isRunning ||
            state.modelDownload.isDownloading || state.yoloModelDownload.isDownloading
        ) return
        val effectiveFolders = if (allFolders) emptySet() else folders.mapTo(HashSet()) { FaceRecognitionSettings.normalizeFolderPath(it) }
        FaceRecognitionSettings.setIndexAllFolders(context, allFolders)
        FaceRecognitionSettings.setSelectedFolders(context, effectiveFolders)
        val faceCandidateMedia = if (FaceRecognitionSettings.isVideoRecognitionEnabled(context)) {
            runtime.currentAllMedia.ifEmpty { runtime.currentPhotos }
        } else {
            runtime.currentPhotos
        }
        val scopedCount = FaceRecognitionSettings.filterMediaForFaceIndexing(context, faceCandidateMedia) { it.relativePath }.size
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_FACE)
        runtime.uiState.update { s ->
            s.copy(
                faceFinding = s.faceFinding.copy(
                    isAllFolders = allFolders,
                    selectedFolders = effectiveFolders,
                    scopedTotalPhotos = scopedCount,
                    error = null
                ),
                yoloFaceFinding = s.yoloFaceFinding.copy(
                    isAllFolders = allFolders,
                    selectedFolders = effectiveFolders,
                    scopedTotalPhotos = scopedCount,
                    error = null
                )
            )
        }
        onRefreshCounts()
    }

    fun stopFaceFinding(engineId: String = YoloFaceConstants.ENGINE_ID) {
        runtime.optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_FACE)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_FACE)
        if (engineId == YoloFaceConstants.ENGINE_ID) {
            runtime.uiState.update { it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(isRunning = false, isPaused = false, itemsPerMinute = 0)) }
        } else {
            runtime.uiState.update { it.copy(faceFinding = it.faceFinding.copy(isRunning = false, isPaused = false, itemsPerMinute = 0)) }
        }
        onRefreshCounts()
    }

    fun clearAndRescanFaces(
        onNeedsModelDownload: () -> Unit,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        val state = runtime.uiState.value
        // Location indexing can run concurrently with OCR, AI Vision, and Face Scan.

        val isInstalled = if (engineId == YoloFaceConstants.ENGINE_ID) state.engine.isYoloInstalled else state.engine.isBuffaloLInstalled
        if (!isInstalled) {
            runtime.rescanAllRequested = true
            onNeedsModelDownload()
            return
        }

        if (engineId == YoloFaceConstants.ENGINE_ID) {
            runtime.yoloFaceStartTimeMillis = System.currentTimeMillis()
            runtime.yoloFaceStartProcessed = 0
            runtime.uiState.update { it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(isRunning = true, isPaused = false, currentItemStatus = "Starting…", error = null)) }
        } else {
            runtime.faceStartTimeMillis = System.currentTimeMillis()
            runtime.faceStartProcessed = 0
            runtime.uiState.update { it.copy(faceFinding = it.faceFinding.copy(isRunning = true, isPaused = false, currentItemStatus = "Starting…", error = null)) }
        }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_FACE] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.startFace(context, rescanAll = true, engineId = engineId)
    }

    fun startModelDownload(
        force: Boolean = false,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        val state = runtime.uiState.value
        if (state.modelDownload.isDownloading || state.yoloModelDownload.isDownloading ||
            state.faceFinding.isRunning || state.yoloFaceFinding.isRunning
        ) return

        if (engineId == YoloFaceConstants.ENGINE_ID) {
            runtime.uiState.update {
                it.copy(
                    yoloModelDownload = ModelDownloadState(
                        isDownloading = true,
                        isPaused = false,
                        stage = "downloading",
                        bytesReceived = 0L,
                        totalBytes = 0L,
                        error = null
                    )
                )
            }
        } else {
            runtime.uiState.update {
                it.copy(
                    modelDownload = ModelDownloadState(
                        isDownloading = true,
                        isPaused = false,
                        stage = "downloading",
                        bytesReceived = 0L,
                        totalBytes = 0L,
                        error = null
                    )
                )
            }
        }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_MODEL] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.downloadModel(context, force, engineId = engineId)
    }

    fun cancelModelDownload(engineId: String = YoloFaceConstants.ENGINE_ID) {
        runtime.optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_MODEL)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_MODEL)
        if (engineId == YoloFaceConstants.ENGINE_ID) {
            runtime.uiState.update {
                it.copy(yoloModelDownload = it.yoloModelDownload.copy(isDownloading = false, isPaused = false))
            }
        } else {
            runtime.uiState.update {
                it.copy(modelDownload = it.modelDownload.copy(isDownloading = false, isPaused = false))
            }
        }
    }

    fun deleteFaceModels(engineId: String = YoloFaceConstants.ENGINE_ID) {
        val state = runtime.uiState.value
        if (state.modelDownload.isDownloading || state.yoloModelDownload.isDownloading ||
            state.faceFinding.isRunning || state.yoloFaceFinding.isRunning
        ) return

        scope.launch(Dispatchers.IO) {
            runCatching {
                if (engineId == YoloFaceConstants.ENGINE_ID) {
                    YoloFaceModelManager.deleteModels(context)
                } else {
                    BuffaloLFaceEngine.deleteModels(context)
                }
            }
            val buffaloInstalled = runCatching { BuffaloLFaceEngine.isModelInstalled(context) }.getOrDefault(false)
            val yoloInstalled = runCatching { YoloFaceModelManager.isInstalled(context) }.getOrDefault(false)
            runtime.uiState.update {
                it.copy(
                    engine = it.engine.copy(
                        isBuffaloLInstalled = buffaloInstalled,
                        isYoloInstalled = yoloInstalled
                    )
                )
            }
            onRefreshCounts()
        }
    }

    fun updateDetectionConfidence(confidence: Float, engineId: String = YoloFaceConstants.ENGINE_ID) {
        val rounded = (confidence * 100).roundToInt() / 100f
        FaceRecognitionSettings.setDetectionConfidence(context, engineId, rounded)
        runtime.uiState.update {
            if (engineId == YoloFaceConstants.ENGINE_ID) {
                it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(detectionConfidence = rounded))
            } else {
                it.copy(faceFinding = it.faceFinding.copy(detectionConfidence = rounded))
            }
        }
    }

    fun updateMinGroupFaces(minFaces: Int, engineId: String = YoloFaceConstants.ENGINE_ID) {
        val coerced = minFaces.coerceIn(1, 30)
        FaceRecognitionSettings.setMinGroupFaces(context, engineId, coerced)
        runtime.uiState.update {
            if (engineId == YoloFaceConstants.ENGINE_ID) {
                it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(minGroupFaces = coerced))
            } else {
                it.copy(faceFinding = it.faceFinding.copy(minGroupFaces = coerced))
            }
        }
        FaceStoreEvents.notifyPeopleUpdated()
        onRefreshCounts()
    }

    fun updateClusterDistance(distance: Float, engineId: String = YoloFaceConstants.ENGINE_ID) {
        val rounded = (distance * 100).roundToInt() / 100f
        FaceRecognitionSettings.setRecognitionDistance(context, engineId, rounded)
        runtime.uiState.update {
            if (engineId == YoloFaceConstants.ENGINE_ID) {
                it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(recognitionDistance = rounded))
            } else {
                it.copy(faceFinding = it.faceFinding.copy(recognitionDistance = rounded))
            }
        }
    }
}

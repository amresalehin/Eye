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
    private companion object {
        const val MANUAL_CLUSTERING_STRATEGY_VERSION = 1
    }

    private val context: Context get() = runtime.appContext

    fun retryFailedFaces(engineId: String = YoloFaceConstants.ENGINE_ID) {
        val state = runtime.uiState.value
        val isInstalled = if (engineId == YoloFaceConstants.ENGINE_ID) state.engine.isYoloInstalled else state.engine.isBuffaloLInstalled
        if (!isInstalled ||
            state.faceFinding.isRunning || state.yoloFaceFinding.isRunning ||
            state.clustering.isClusteringRunning || state.yoloClustering.isClusteringRunning ||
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
            val modelVersion = if (engineId == YoloFaceConstants.ENGINE_ID) YoloFaceConstants.MODEL_VERSION else BuffaloLFaceEngine.MODEL_VERSION
            val strategyVersion = if (engineId == YoloFaceConstants.ENGINE_ID) FaceClustering.STRATEGY_VERSION else MANUAL_CLUSTERING_STRATEGY_VERSION.toString()
            // Provide immediate visual feedback while checking whether clustering or rescan is needed.
            if (engineId == YoloFaceConstants.ENGINE_ID) {
                runtime.uiState.update { it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(currentItemStatus = "Starting…", error = null)) }
            } else {
                runtime.uiState.update { it.copy(faceFinding = it.faceFinding.copy(currentItemStatus = "Starting…", error = null)) }
            }
            scope.launch {
                val groupingRequired = withContext(Dispatchers.IO) {
                    runtime.faceStore.isGroupingRequired(engineId, modelVersion, strategyVersion)
                }
                if (groupingRequired) {
                    val dist = if (engineId == YoloFaceConstants.ENGINE_ID) runtime.uiState.value.yoloClustering.clusterDistance else runtime.uiState.value.clustering.clusterDistance
                    runFaceClustering(dist, engineId, force = true)
                } else {
                    clearAndRescanFaces(onNeedsModelDownload = { onNeedsModelDownload(true) }, engineId = engineId)
                }
            }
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
            state.clustering.isClusteringRunning || state.yoloClustering.isClusteringRunning ||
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
            state.faceFinding.isRunning || state.yoloFaceFinding.isRunning ||
            state.clustering.isClusteringRunning || state.yoloClustering.isClusteringRunning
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

    fun runFaceClustering(
        threshold: Float,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        force: Boolean = true
    ) {
        val state = runtime.uiState.value
        val clusteringState = if (engineId == YoloFaceConstants.ENGINE_ID) state.yoloClustering else state.clustering
        val findingState = if (engineId == YoloFaceConstants.ENGINE_ID) state.yoloFaceFinding else state.faceFinding
        if (clusteringState.isClusteringRunning || findingState.isRunning || findingState.isPaused) return

        // The foreground service owns the shared face DB. Reject a stale UI action even if
        // its StateFlow hasn't yet reflected a newly started indexing job.
        if (IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_FACE)) return

        val modelVersion = if (engineId == YoloFaceConstants.ENGINE_ID) {
            YoloFaceConstants.MODEL_VERSION
        } else {
            BuffaloLFaceEngine.MODEL_VERSION
        }
        val strategyVersion = if (engineId == YoloFaceConstants.ENGINE_ID) {
            FaceClustering.STRATEGY_VERSION
        } else {
            MANUAL_CLUSTERING_STRATEGY_VERSION.toString()
        }

        runtime.uiState.update {
            if (engineId == YoloFaceConstants.ENGINE_ID) {
                it.copy(
                    yoloClustering = it.yoloClustering.copy(
                        isClusteringRunning = true,
                        statusMessage = "Grouping facial embeddings…"
                    ),
                    yoloFaceFinding = it.yoloFaceFinding.copy(
                        clusteringStage = StageProgress(StageState.RUNNING, 0, it.yoloFaceFinding.totalDetected, 0),
                        groupingStatus = "Grouping people…"
                    )
                )
            } else {
                it.copy(
                    clustering = it.clustering.copy(
                        isClusteringRunning = true,
                        statusMessage = "Grouping facial embeddings…"
                    ),
                    faceFinding = it.faceFinding.copy(
                        clusteringStage = StageProgress(StageState.RUNNING, 0, it.faceFinding.totalDetected, 0),
                        groupingStatus = "Grouping people…"
                    )
                )
            }
        }

        scope.launch {
            val clusterHandle = FaceProcessingCoordinator.beginOperation(
                operationId = "manual_clustering_$engineId",
                type = FaceProcessingOperation.GROUPING,
                engineId = engineId,
                description = "Grouping similar faces"
            )
            try {
                data class ClusteringResult(
                    val grouped: Boolean,
                    val peopleCount: Int,
                    val faceCount: Int,
                    val unassignedCount: Int,
                    val summaries: List<com.amresalehin.emre.people.data.FaceClusterSummary>
                )

                val result = withContext(Dispatchers.IO) {
                    if (!force && !runtime.faceStore.isGroupingRequired(engineId, modelVersion, strategyVersion)) {
                        return@withContext ClusteringResult(
                            grouped = false,
                            peopleCount = runtime.faceStore.personCount(engineId = engineId),
                            faceCount = runtime.faceStore.indexedFaceCount(engineId),
                            unassignedCount = runtime.faceStore.unassignedFaceCount(engineId, modelVersion),
                            summaries = runtime.faceStore.summaries(engineId)
                        )
                    }

                    val availableFaces = runtime.faceStore.indexedFaceCount(engineId)
                    if (availableFaces <= 0) {
                        return@withContext ClusteringResult(
                            grouped = false,
                            peopleCount = 0,
                            faceCount = 0,
                            unassignedCount = 0,
                            summaries = emptyList()
                        )
                    }
                    runtime.faceStore.markGroupingPending(engineId, modelVersion, strategyVersion)
                    val peopleCount = runtime.faceStore.reclusterAll(threshold.toDouble(), engineId)
                    runtime.faceStore.ensurePersonCovers(engineId)
                    val finalCount = runtime.faceStore.faceEmbeddingCount(engineId, modelVersion)
                    runtime.faceStore.markGroupingCompleted(engineId, modelVersion, strategyVersion, peopleCount, finalCount)
                    IndexingStatusCountsCache.clear(context)
                    FaceStoreEvents.notifyAllUpdated()
                    ClusteringResult(
                        grouped = true,
                        peopleCount = peopleCount,
                        faceCount = runtime.faceStore.indexedFaceCount(engineId),
                        unassignedCount = runtime.faceStore.unassignedFaceCount(engineId, modelVersion),
                        summaries = runtime.faceStore.summaries(engineId)
                    )
                }

                val statusMessage = when {
                    result.faceCount <= 0 -> "No detected faces to cluster yet."
                    result.grouped -> "Grouped ${result.faceCount} faces into ${result.peopleCount} people."
                    else -> "People are already grouped (${result.peopleCount} people)."
                }
                val groupingStatus = "Grouping complete · ${result.peopleCount} people · ${result.unassignedCount} unassigned"
                runtime.uiState.update {
                    if (engineId == YoloFaceConstants.ENGINE_ID) {
                        it.copy(
                            yoloClustering = it.yoloClustering.copy(
                                summaries = result.summaries,
                                isClusteringRunning = false,
                                statusMessage = statusMessage
                            ),
                            yoloFaceFinding = it.yoloFaceFinding.copy(
                                totalDetected = result.faceCount,
                                clusteringStage = StageProgress(StageState.COMPLETED, result.faceCount, result.faceCount, 100),
                                groupingStatus = groupingStatus
                            )
                        )
                    } else {
                        it.copy(
                            clustering = it.clustering.copy(
                                summaries = result.summaries,
                                isClusteringRunning = false,
                                statusMessage = statusMessage
                            ),
                            faceFinding = it.faceFinding.copy(
                                totalDetected = result.faceCount,
                                clusteringStage = StageProgress(StageState.COMPLETED, result.faceCount, result.faceCount, 100),
                                groupingStatus = groupingStatus
                            )
                        )
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val errorMsg = e.localizedMessage ?: e.message ?: "Clustering failed"
                runCatching {
                    withContext(Dispatchers.IO) {
                        runtime.faceStore.markGroupingFailed(engineId, modelVersion, strategyVersion, errorMsg)
                    }
                }
                FaceStoreEvents.notifyAllUpdated()
                runtime.uiState.update {
                    if (engineId == YoloFaceConstants.ENGINE_ID) {
                        it.copy(
                            yoloClustering = it.yoloClustering.copy(
                                isClusteringRunning = false,
                                statusMessage = "Clustering error: $errorMsg"
                            ),
                            yoloFaceFinding = it.yoloFaceFinding.copy(
                                clusteringStage = StageProgress(
                                    StageState.FAILED,
                                    it.yoloFaceFinding.clusteringStage.processed,
                                    it.yoloFaceFinding.clusteringStage.total,
                                    it.yoloFaceFinding.clusteringStage.percentage
                                ),
                                groupingStatus = "Grouping failed: $errorMsg"
                            )
                        )
                    } else {
                        it.copy(
                            clustering = it.clustering.copy(
                                isClusteringRunning = false,
                                statusMessage = "Clustering error: $errorMsg"
                            ),
                            faceFinding = it.faceFinding.copy(
                                clusteringStage = StageProgress(
                                    StageState.FAILED,
                                    it.faceFinding.clusteringStage.processed,
                                    it.faceFinding.clusteringStage.total,
                                    it.faceFinding.clusteringStage.percentage
                                ),
                                groupingStatus = "Grouping failed: $errorMsg"
                            )
                        )
                    }
                }
            } finally {
                clusterHandle.close()
                runtime.uiState.update {
                    if (engineId == YoloFaceConstants.ENGINE_ID) {
                        it.copy(yoloClustering = it.yoloClustering.copy(isClusteringRunning = false))
                    } else {
                        it.copy(clustering = it.clustering.copy(isClusteringRunning = false))
                    }
                }
            }
        }
    }

    fun resetFaceClusters(engineId: String = YoloFaceConstants.ENGINE_ID) {
        val state = runtime.uiState.value
        val clusteringState = if (engineId == YoloFaceConstants.ENGINE_ID) state.yoloClustering else state.clustering
        val findingState = if (engineId == YoloFaceConstants.ENGINE_ID) state.yoloFaceFinding else state.faceFinding
        if (clusteringState.isClusteringRunning || findingState.isRunning || findingState.isPaused) return
        if (IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_FACE)) return

        scope.launch {
            val resetHandle = FaceProcessingCoordinator.beginOperation(
                operationId = "manual_reset_clusters_$engineId",
                type = FaceProcessingOperation.FACE_DB_MUTATION,
                engineId = engineId,
                description = "Resetting face groups"
            )
            try {
                withContext(Dispatchers.IO) {
                    runtime.faceStore.resetClustersOnly(engineId)
                    IndexingStatusCountsCache.clear(context)
                    IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_FACE)
                }
                runtime.uiState.update {
                    if (engineId == YoloFaceConstants.ENGINE_ID) {
                        it.copy(
                            yoloClustering = it.yoloClustering.copy(
                                summaries = emptyList(),
                                isClusteringRunning = false,
                                statusMessage = "Clusters reset. Stored facial embeddings preserved."
                            ),
                            yoloFaceFinding = it.yoloFaceFinding.copy(
                                clusteringStage = StageProgress(),
                                groupingStatus = "Clusters reset · ready to cluster"
                            )
                        )
                    } else {
                        it.copy(
                            clustering = it.clustering.copy(
                                summaries = emptyList(),
                                isClusteringRunning = false,
                                statusMessage = "Clusters reset. Stored facial embeddings preserved."
                            ),
                            faceFinding = it.faceFinding.copy(
                                clusteringStage = StageProgress(),
                                groupingStatus = "Clusters reset · ready to cluster"
                            )
                        )
                    }
                }
                onRefreshCounts()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val errorMsg = e.localizedMessage ?: "Failed to reset clusters"
                runtime.uiState.update {
                    if (engineId == YoloFaceConstants.ENGINE_ID) {
                        it.copy(
                            yoloClustering = it.yoloClustering.copy(
                                isClusteringRunning = false,
                                statusMessage = "Reset error: $errorMsg"
                            )
                        )
                    } else {
                        it.copy(
                            clustering = it.clustering.copy(
                                isClusteringRunning = false,
                                statusMessage = "Reset error: $errorMsg"
                            )
                        )
                    }
                }
            } finally {
                resetHandle.close()
                runtime.uiState.update {
                    if (engineId == YoloFaceConstants.ENGINE_ID) {
                        it.copy(yoloClustering = it.yoloClustering.copy(isClusteringRunning = false))
                    } else {
                        it.copy(clustering = it.clustering.copy(isClusteringRunning = false))
                    }
                }
            }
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
                it.copy(yoloClustering = it.yoloClustering.copy(minGroupFaces = coerced))
            } else {
                it.copy(clustering = it.clustering.copy(minGroupFaces = coerced))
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
                it.copy(yoloClustering = it.yoloClustering.copy(clusterDistance = rounded))
            } else {
                it.copy(clustering = it.clustering.copy(clusterDistance = rounded))
            }
        }
    }
}

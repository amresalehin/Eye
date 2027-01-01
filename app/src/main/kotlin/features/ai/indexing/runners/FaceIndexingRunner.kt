package com.amresalehin.emre.ai.indexing.runners

import android.os.Process
import com.amresalehin.emre.AppNotifications
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_FACE
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_MODEL
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.FaceIndexingRepository
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.people.engine.FaceEngineRegistry
import com.amresalehin.emre.people.engine.FaceProcessingCoordinator
import com.amresalehin.emre.people.engine.FaceProcessingOperation
import com.amresalehin.emre.people.engine.YoloFaceConstants
import com.amresalehin.emre.people.engine.YoloFaceEngineFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Executes face detection/embedding/clustering runs and face model downloads.
 */
internal class FaceIndexingRunner(
    private val runnerContext: IndexingRunnerContext
) {
    suspend fun runFace(
        rescanAll: Boolean,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        retryFailedOnly: Boolean = false,
        folderFilter: Set<String>? = null
    ) {
        val appCtx = runnerContext.appContext
        val prevPriority = runCatching { Process.getThreadPriority(Process.myTid()) }.getOrNull()
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 2) }

        val allPhotos = if (FaceRecognitionSettings.isVideoRecognitionEnabled(appCtx)) {
            runnerContext.loadAllVisibleMedia()
        } else {
            runnerContext.loadPhotos()
        }
        val photos = if (!folderFilter.isNullOrEmpty()) {
            allPhotos.filter { FaceRecognitionSettings.normalizeFolderPath(it.relativePath) in folderFilter }
        } else {
            FaceRecognitionSettings.filterMediaForFaceIndexing(appCtx, allPhotos) { it.relativePath }
        }

        val store = FaceClusterStore.getInstance(appCtx)
        val factory = FaceEngineRegistry.getFactory(engineId) ?: YoloFaceEngineFactory
        val serviceHandle = FaceProcessingCoordinator.beginOperation(
            operationId = "foreground_service_face_$engineId",
            type = if (rescanAll) FaceProcessingOperation.RESCANNING else FaceProcessingOperation.SCANNING,
            engineId = engineId,
            description = "Service Face Indexing (${factory.displayName})"
        )
        try {
            if (rescanAll) {
                resetIndexedMediaForRescan(store, engineId, photos.map { it.uri }, folderFilter)
            }

            val targetUris = if (retryFailedOnly) {
                val failedUris = store.getFailedMedia(engineId).map { it.first }.toSet()
                photos.map { it.uri }.filter { it in failedUris }.toSet()
            } else {
                null
            }

            val relevantPhotos = if (targetUris != null) photos.filter { it.uri in targetUris } else photos
            val relevantUris = relevantPhotos.map { it.uri }
            val alreadyDone = if (retryFailedOnly) 0 else store.indexedMediaCount(relevantUris, engineId = engineId)
            val initialFaces = store.indexedFaceCount(engineId)
            val initialFailed = if (retryFailedOnly) 0 else store.failedMediaCount(relevantUris, engineId)
            var lastReportedClusteringState = "PENDING"

            runnerContext.updateState(
                task = TASK_FACE,
                running = true,
                paused = runnerContext.isPaused(TASK_FACE),
                processed = alreadyDone,
                total = relevantPhotos.size,
                faces = initialFaces,
                failed = initialFailed,
                photosWithFaces = store.mediaWithFacesCount(relevantUris, engineId),
                engineId = engineId,
                currentItemName = "Initializing ${factory.displayName}…",
                currentItemStatus = "",
                groupingStatus = "",
                detectionState = "PENDING",
                detectionProcessed = 0,
                detectionTotal = relevantPhotos.size,
                embeddingState = "PENDING",
                embeddingProcessed = 0,
                embeddingTotal = relevantPhotos.size,
                clusteringState = "PENDING",
                clusteringProcessed = 0,
                clusteringTotal = relevantPhotos.size,
                error = null
            )
            runnerContext.postProgress(
                TASK_FACE,
                "Faces",
                "$alreadyDone / ${relevantPhotos.size}",
                alreadyDone,
                relevantPhotos.size,
                force = true
            )

            FaceIndexingRepository(appCtx, factory).indexNewMedia(
                media = relevantPhotos,
                store = store,
                detectionThreshold = FaceRecognitionSettings.detectionConfidence(appCtx, engineId),
                recognitionDistance = FaceRecognitionSettings.recognitionDistance(appCtx, engineId),
                forceRescanUris = when {
                    retryFailedOnly -> targetUris ?: emptySet()
                    rescanAll -> relevantUris.toSet()
                    else -> emptySet()
                },
                targetUrisOnly = targetUris,
                awaitIfResumed = run {
                    val thermalTick = AtomicInteger(0)
                    suspend {
                        runnerContext.awaitResume(TASK_FACE)
                        currentCoroutineContext().ensureActive()
                        if (thermalTick.getAndIncrement() % 8 == 0) {
                            runnerContext.awaitThermalCooldown(task = TASK_FACE, delayMs = 5_000L, maxChecks = 3)
                        }
                    }
                },
                onProgress = { p ->
                    val done = p.processed.coerceAtMost(relevantPhotos.size)
                    val cluStateName = p.clusteringStage.state.name
                    val clusteringChanged = cluStateName != lastReportedClusteringState || cluStateName == "RUNNING"
                    if (done == 1 || done % 3 == 0 || done == relevantPhotos.size || clusteringChanged) {
                        lastReportedClusteringState = cluStateName
                        val faceCount = initialFaces + p.facesFound
                        runnerContext.updateState(
                            task = TASK_FACE,
                            processed = done,
                            total = relevantPhotos.size,
                            faces = faceCount,
                            failed = if (retryFailedOnly) p.failed else (initialFailed + p.failed),
                            photosWithFaces = p.photosWithFaces,
                            engineId = engineId,
                            currentItemName = p.currentItemName,
                            currentItemStatus = p.currentItemStatus,
                            groupingStatus = p.groupingStatus,
                            detectionState = p.detectionStage.state.name,
                            detectionProcessed = p.detectionStage.processed,
                            detectionTotal = p.detectionStage.total,
                            embeddingState = p.embeddingStage.state.name,
                            embeddingProcessed = p.embeddingStage.processed,
                            embeddingTotal = p.embeddingStage.total,
                            clusteringState = p.clusteringStage.state.name,
                            clusteringProcessed = p.clusteringStage.processed,
                            clusteringTotal = p.clusteringStage.total
                        )
                        val facePart = if (faceCount > 0) " · $faceCount faces" else ""
                        runnerContext.postProgress(
                            TASK_FACE,
                            "Faces",
                            "$done / ${relevantPhotos.size}$facePart",
                            done,
                            relevantPhotos.size
                        )
                    }
                }
            )
        } finally {
            if (prevPriority != null) {
                runCatching { Process.setThreadPriority(prevPriority) }
            }
            serviceHandle.close()
        }
    }

    suspend fun downloadModel(force: Boolean, engineId: String = YoloFaceConstants.ENGINE_ID) {
        val appCtx = runnerContext.appContext
        val factory = FaceEngineRegistry.getFactory(engineId) ?: YoloFaceEngineFactory
        val serviceHandle = FaceProcessingCoordinator.beginOperation(
            operationId = "foreground_service_model_$engineId",
            type = FaceProcessingOperation.MODEL_DOWNLOAD,
            engineId = engineId,
            description = "Service Model Download (${factory.displayName})"
        )
        try {
            runnerContext.updateState(
                task = TASK_MODEL,
                running = true,
                paused = runnerContext.isPaused(TASK_MODEL),
                processed = 0,
                total = 100,
                bytes = 0L,
                bytesTotal = 0L,
                speed = 0L,
                eta = 0L,
                engineId = engineId,
                error = null
            )
            runnerContext.postProgress(TASK_MODEL, "Face Model", "Connecting…", 0, 100, force = true)

            FaceIndexingRepository(appCtx, factory).downloadModel(
                force = force,
                onProgress = { received, total ->
                    val pct = if (total > 0) (received * 100 / total).toInt().coerceIn(0, 100) else 0
                    runnerContext.updateState(
                        task = TASK_MODEL,
                        bytes = received,
                        bytesTotal = total,
                        processed = pct,
                        total = 100,
                        engineId = engineId
                    )
                    val sizeText = if (total > 0) {
                        "${AppNotifications.formatCompactBytes(received)} / ${AppNotifications.formatCompactBytes(total)}"
                    } else {
                        AppNotifications.formatCompactBytes(received)
                    }
                    runnerContext.postProgress(TASK_MODEL, "Face Model", sizeText, pct, 100)
                },
                onStage = { stage ->
                    runnerContext.updateState(task = TASK_MODEL, stage = stage, engineId = engineId)
                    runnerContext.postProgress(
                        TASK_MODEL,
                        "Face Model",
                        when (stage) {
                            "connecting" -> "Connecting…"
                            "verifying" -> "Verifying…"
                            "extracting" -> "Extracting…"
                            "installing" -> "Installing…"
                            "ready" -> "Ready"
                            else -> "Preparing…"
                        },
                        -1,
                        0,
                        force = true
                    )
                },
                awaitIfResumed = {
                    runnerContext.awaitResume(TASK_MODEL)
                    currentCoroutineContext().ensureActive()
                },
                onDetailedProgress = { detail ->
                    runnerContext.updateState(
                        task = TASK_MODEL,
                        bytes = detail.bytesReceived,
                        bytesTotal = detail.totalBytes,
                        speed = detail.speedBytesPerSec,
                        eta = detail.etaSeconds,
                        stage = detail.stage,
                        processed = if (detail.totalBytes > 0) {
                            (detail.bytesReceived * 100 / detail.totalBytes).toInt().coerceIn(0, 100)
                        } else {
                            0
                        },
                        total = 100,
                        engineId = engineId
                    )
                }
            )
        } finally {
            FaceRecognitionSettings.refreshModelStatus(appCtx)
            serviceHandle.close()
        }
    }

    private suspend fun resetIndexedMediaForRescan(
        store: FaceClusterStore,
        engineId: String,
        uris: List<String>,
        folderFilter: Set<String>?
    ) {
        val appCtx = runnerContext.appContext
        withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
            if (FaceRecognitionSettings.isIndexAllFolders(appCtx) && folderFilter.isNullOrEmpty()) {
                store.writableDatabase.delete("indexed_media", "engine_id=?", arrayOf(engineId))
            } else {
                val db = store.writableDatabase
                db.beginTransaction()
                try {
                    for (chunk in uris.chunked(900)) {
                        val placeholders = chunk.joinToString(",") { "?" }
                        val args = (chunk + engineId).toTypedArray()
                        db.delete("indexed_media", "media_uri IN ($placeholders) AND engine_id=?", args)
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }
    }
}

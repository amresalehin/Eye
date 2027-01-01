package com.amresalehin.emre.people.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Process
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.people.engine.BuffaloLFaceEngine
import com.amresalehin.emre.people.engine.DecodedOrientedImage
import com.amresalehin.emre.people.engine.DetailedDownloadProgress
import com.amresalehin.emre.people.engine.FaceClustering
import com.amresalehin.emre.people.engine.FaceEngine
import com.amresalehin.emre.people.engine.FaceEngineFactory
import com.amresalehin.emre.people.engine.FaceImageDecoder
import com.amresalehin.emre.people.engine.InlineFaceAssigner
import com.amresalehin.emre.people.engine.PetRecognitionEngine
import com.amresalehin.emre.people.engine.RawFaceDetection
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.people.engine.YoloFaceEngineFactory
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

data class FaceIndexProgress(
    val processed: Int,
    val total: Int,
    val facesFound: Int,
    val photosWithFaces: Int,
    val failed: Int,
    val currentItemName: String = "",
    val currentItemStatus: String = "",
    val groupingStatus: String = "",
    val detectionStage: StageProgress = StageProgress(),
    val embeddingStage: StageProgress = StageProgress(),
    val clusteringStage: StageProgress = StageProgress()
)

/**
 * High-throughput pipelined indexing orchestrator shared by both YOLO v5 and Buffalo L engines:
 * 1. Downloads/verifies ONNX models for the active engine
 * 2. Runs a bounded producer-consumer pipeline:
 *    - 2 parallel IO image-decoder workers prefetch & EXIF-orient upcoming photos
 *    - 1 ONNX inference consumer runs XNNPACK-accelerated detection + batched 5-point embedding
 *    - 1 async thumbnail writer persists 256x256 JPEG avatar crops off the inference thread
 *    - Batched SQLite transactions commit 16 items per transaction
 * 3. Assigns each face inline during inference via uncapped low-RAM [InlineFaceAssigner]
 *    with a chunked end-of-scan border-rescue pass for deferred blurry faces
 */
class FaceIndexingRepository(
    private val context: Context,
    private val engineFactory: FaceEngineFactory = YoloFaceEngineFactory
) {
    private val appContext = context.applicationContext
    private val store = FaceClusterStore.getInstance(appContext)

    private data class DecodedPendingItem(
        val item: MediaItem,
        val decoded: DecodedOrientedImage? = null,
        val decodeError: String? = null
    )

    suspend fun downloadModel(
        force: Boolean = false,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        onStage: (String) -> Unit = {},
        awaitIfResumed: (suspend () -> Unit)? = null,
        onDetailedProgress: (DetailedDownloadProgress) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        awaitIfResumed?.invoke()
        engineFactory.downloadModel(appContext, force, onStage) { detail ->
            onProgress(detail.bytesReceived, detail.totalBytes)
            onDetailedProgress(detail)
        }
    }

    suspend fun indexNewMedia(
        media: List<MediaItem>,
        rescanAll: Boolean = false,
        @Suppress("UNUSED_PARAMETER") store: FaceClusterStore? = null,
        detectionThreshold: Float = FaceRecognitionSettings.detectionConfidence(appContext, engineFactory.engineId),
        recognitionDistance: Float = FaceRecognitionSettings.recognitionDistance(appContext, engineFactory.engineId),
        forceRescanUris: Set<String> = emptySet(),
        targetUrisOnly: Set<String>? = null,
        awaitIfResumed: (suspend () -> Unit)? = null,
        onProgress: (FaceIndexProgress) -> Unit = {}
    ): FaceIndexProgress = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
        val engineId = engineFactory.engineId
        val activeStore = store ?: this@FaceIndexingRepository.store
        val includeVideos = FaceRecognitionSettings.isVideoRecognitionEnabled(appContext)
        val candidates = media.filter { !it.isVideo || includeVideos }.let { list ->
            if (targetUrisOnly != null) list.filter { it.uri in targetUrisOnly } else list
        }
        if (candidates.isEmpty() || !engineFactory.isInstalled(appContext)) {
            return@withContext FaceIndexProgress(0, candidates.size, 0, 0, 0)
        }

        if (rescanAll) {
            activeStore.clearIndexedMediaForRescan(engineId)
        }

        val alreadyIndexed = if (rescanAll) emptySet() else activeStore.getIndexedMediaUris(engineId) - forceRescanUris
        val pending = candidates.filter { it.uri !in alreadyIndexed }
        var processed = candidates.size - pending.size
        var facesFound = 0
        var photosWithFaces = activeStore.mediaWithFacesCount(candidates.map { it.uri }, engineId)
        var failed = 0
        var finalGroupingStatus = ""
        var finalClusteringStage = StageProgress(StageState.COMPLETED, 0, 0, 100)

        if (pending.isEmpty()) {
            val unassigned = activeStore.unassignedFaceCount(engineId)
            if (unassigned > 0 || activeStore.isGroupingRequired(engineId)) {
                val totalFaces = activeStore.indexedFaceCount(engineId)
                onProgress(
                    FaceIndexProgress(
                        processed = processed,
                        total = candidates.size,
                        facesFound = 0,
                        photosWithFaces = photosWithFaces,
                        failed = 0,
                        groupingStatus = "Grouping people…",
                        detectionStage = StageProgress(StageState.COMPLETED, processed, candidates.size, 100),
                        embeddingStage = StageProgress(StageState.COMPLETED, processed, candidates.size, 100),
                        clusteringStage = StageProgress(StageState.RUNNING, 0, totalFaces, 0)
                    )
                )
                activeStore.runIncrementalClustering(recognitionDistance.toDouble(), engineId)
                runCatching { activeStore.runMissingFacesRefinementPass(recognitionDistance.toDouble(), engineId) }
                val peopleCount = activeStore.personCount(engineId)
                activeStore.ensurePersonCovers(engineId)
                activeStore.markGroupingCompleted(engineId, strategyVersion = FaceClustering.STRATEGY_VERSION, peopleCount = peopleCount, faceCount = totalFaces)
                FaceStoreEvents.notifyAllUpdated()
                val result = FaceIndexProgress(
                    processed = processed,
                    total = candidates.size,
                    facesFound = 0,
                    photosWithFaces = photosWithFaces,
                    failed = 0,
                    groupingStatus = "Grouping complete · $peopleCount people",
                    detectionStage = StageProgress(StageState.COMPLETED, processed, candidates.size, 100),
                    embeddingStage = StageProgress(StageState.COMPLETED, processed, candidates.size, 100),
                    clusteringStage = StageProgress(StageState.COMPLETED, totalFaces, totalFaces, 100)
                )
                onProgress(result)
                return@withContext result
            }
            val result = FaceIndexProgress(
                processed = processed,
                total = candidates.size,
                facesFound = 0,
                photosWithFaces = photosWithFaces,
                failed = 0,
                detectionStage = StageProgress(StageState.COMPLETED, processed, candidates.size, 100),
                embeddingStage = StageProgress(StageState.COMPLETED, processed, candidates.size, 100)
            )
            onProgress(result)
            return@withContext result
        }

        val isBuffaloL = engineId == BuffaloLFaceEngine.ENGINE_ID
        val effectiveDbBatchSize = if (isBuffaloL) BUFFALO_DB_BATCH_SIZE else DB_BATCH_SIZE
        val effectivePrefetchSize = if (isBuffaloL) BUFFALO_PREFETCH_BUFFER_SIZE else PREFETCH_BUFFER_SIZE
        val effectiveDecodeMaxDim = DECODE_MAX_DIM

        engineFactory.create(appContext).use { engine ->
            val inlineAssigner = InlineFaceAssigner(
                distanceThreshold = recognitionDistance.toDouble(),
                seeds = activeStore.loadInlineAssignerSeeds(engineId)
            )
            var deferredBorderFaces = 0
            var runningTotalFaces = activeStore.indexedFaceCount(engineId)
            var lastProgressEmitMs = 0L
            var lastLivePeopleNotifyMs = System.currentTimeMillis()
            val pendingDbBatch = ArrayList<FaceClusterStore.MediaFacesBatchEntry>(effectiveDbBatchSize)

            fun flushDbBatch() {
                val dirtySummaries = inlineAssigner.drainDirtySummaries()
                val merges = inlineAssigner.drainPendingMerges()
                if (pendingDbBatch.isNotEmpty() || dirtySummaries.isNotEmpty() || merges.isNotEmpty()) {
                    activeStore.commitInlineAssignedBatch(
                        entries = pendingDbBatch.toList(),
                        dirtySummaries = dirtySummaries,
                        merges = merges,
                        engineId = engineId,
                        modelVersion = engine.modelVersion,
                        hasDeferredBorderFaces = deferredBorderFaces > 0
                    )
                    pendingDbBatch.clear()
                    val nowNotify = System.currentTimeMillis()
                    if ((dirtySummaries.isNotEmpty() || merges.isNotEmpty()) &&
                        (nowNotify - lastLivePeopleNotifyMs) >= LIVE_PEOPLE_NOTIFY_INTERVAL_MS
                    ) {
                        lastLivePeopleNotifyMs = nowNotify
                        FaceStoreEvents.notifyPeopleUpdated()
                    }
                }
            }

            coroutineScope {
                val workQueue = Channel<MediaItem>(capacity = Channel.UNLIMITED)
                for (item in pending) {
                    workQueue.trySend(item)
                }
                workQueue.close()

                val decodedChannel = Channel<DecodedPendingItem>(
                    capacity = effectivePrefetchSize,
                    onUndeliveredElement = { undelivered ->
                        undelivered.decoded?.bitmap?.let { bmp ->
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                    }
                )

                val thumbChannel = Channel<Pair<File, Bitmap>>(
                    capacity = THUMB_WRITER_BUFFER_SIZE,
                    onUndeliveredElement = { (_, bmp) ->
                        if (!bmp.isRecycled) bmp.recycle()
                    }
                )

                val thumbWriterJob = launch(Dispatchers.IO) {
                    UiResponsivenessCoordinator.withBackgroundPriority {
                        for ((file, bmp) in thumbChannel) {
                            FaceThumbnailFetcher.persistExtractedFaceCrop(file, bmp)
                        }
                    }
                }

                val decoderWorkerCount = if (pending.size <= 1 || isBuffaloL) 1 else DECODER_WORKERS
                val decoderJobs = List(decoderWorkerCount) {
                    launch(Dispatchers.IO) {
                        for (item in workQueue) {
                            awaitIfResumed?.invoke()
                            currentCoroutineContext().ensureActive()
                            if (item.isVideo) {
                                decodedChannel.send(DecodedPendingItem(item = item))
                            } else {
                                val decoded = try {
                                    UiResponsivenessCoordinator.withBackgroundPriority {
                                        FaceImageDecoder.decodeOrientedImage(
                                            context = appContext,
                                            uri = Uri.parse(item.uri),
                                            maxDimension = effectiveDecodeMaxDim,
                                            skipVideoCheck = true,
                                            requireOriginal = false
                                        )
                                    }
                                } catch (t: Throwable) {
                                    if (t is CancellationException) throw t
                                    decodedChannel.send(DecodedPendingItem(item = item, decodeError = t.message ?: "Decode failed"))
                                    continue
                                }
                                if (decoded == null) {
                                    decodedChannel.send(DecodedPendingItem(item = item, decodeError = "Decode failed"))
                                } else {
                                    decodedChannel.send(DecodedPendingItem(item = item, decoded = decoded))
                                }
                            }
                        }
                    }
                }

                // Close decodedChannel as soon as all decoder workers finish
                launch(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                    try {
                        decoderJobs.joinAll()
                    } finally {
                        decodedChannel.close()
                    }
                }

                try {
                    for (ready in decodedChannel) {
                        awaitIfResumed?.invoke()
                        currentCoroutineContext().ensureActive()
                        val item = ready.item
                        val creationTimeMs = item.dateTakenMillis.takeIf { it > 0L } ?: (item.dateAddedSeconds * 1000L)
                        try {
                            if (item.isVideo) {
                                val detections = withTimeout(VIDEO_FACE_TIMEOUT_MS) {
                                    UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                                        UiResponsivenessCoordinator.withBackgroundPriority {
                                            detectFacesInVideo(
                                                engine = engine,
                                                videoUri = Uri.parse(item.uri),
                                                detectionThreshold = detectionThreshold,
                                                dedupDistance = recognitionDistance.toDouble()
                                            )
                                        }
                                    }
                                }
                                val videoFaceIds = if (detections.isEmpty()) emptyList() else List(detections.size) { idx ->
                                    faceKey(engineId, item.uri, idx)
                                }
                                val videoClusters = inlineAssigner.assignPhoto(
                                    detections = detections,
                                    isVideo = true,
                                    creationTimeMs = creationTimeMs,
                                    faceIds = videoFaceIds
                                )
                                deferredBorderFaces += videoClusters.count { it == null }
                                pendingDbBatch.add(
                                    FaceClusterStore.MediaFacesBatchEntry(
                                        mediaUri = item.uri,
                                        detections = detections,
                                        creationTimeMs = creationTimeMs,
                                        assignedClusterIds = videoClusters
                                    )
                                )
                                if (detections.isNotEmpty()) {
                                    facesFound += detections.size
                                    runningTotalFaces += detections.size
                                    photosWithFaces++
                                }
                            } else {
                                val decoded = ready.decoded
                                if (decoded == null) {
                                    activeStore.markMediaFailed(item.uri, engineId, ready.decodeError ?: "Decode failed")
                                    failed++
                                } else {
                                    try {
                                        val detections = withTimeout(PHOTO_FACE_TIMEOUT_MS) {
                                            UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                                                withInferencePriority {
                                                    engine.detectAndEmbed(decoded.bitmap, detectionThreshold)
                                                }
                                            }
                                        }
                                        val photoFaceIds = if (detections.isEmpty()) emptyList() else List(detections.size) { idx ->
                                            faceKey(engineId, item.uri, idx)
                                        }
                                        val photoClusters = inlineAssigner.assignPhoto(
                                            detections = detections,
                                            isVideo = false,
                                            creationTimeMs = creationTimeMs,
                                            faceIds = photoFaceIds
                                        )
                                        deferredBorderFaces += photoClusters.count { it == null }
                                        pendingDbBatch.add(
                                            FaceClusterStore.MediaFacesBatchEntry(
                                                mediaUri = item.uri,
                                                detections = detections,
                                                creationTimeMs = creationTimeMs,
                                                assignedClusterIds = photoClusters
                                            )
                                        )
                                        if (detections.isNotEmpty()) {
                                            for (faceIdx in detections.indices) {
                                                val det = detections[faceIdx]
                                                val cropPair = FaceThumbnailFetcher.extractFaceCropForAsyncPersist(
                                                    context = appContext,
                                                    mediaUri = item.uri,
                                                    faceIndex = faceIdx,
                                                    engineId = engineId,
                                                    bitmap = decoded.bitmap,
                                                    originalWidth = decoded.originalWidth,
                                                    originalHeight = decoded.originalHeight,
                                                    box = RectF(det.left, det.top, det.right, det.bottom)
                                                )
                                                if (cropPair != null) {
                                                    if (thumbChannel.trySend(cropPair).isFailure) {
                                                        // Backpressure fallback: write directly so bitmap is always recycled
                                                        FaceThumbnailFetcher.persistExtractedFaceCrop(cropPair.first, cropPair.second)
                                                    }
                                                }
                                            }
                                            facesFound += detections.size
                                            runningTotalFaces += detections.size
                                            photosWithFaces++
                                        }
                                    } finally {
                                        if (!decoded.bitmap.isRecycled) decoded.bitmap.recycle()
                                    }
                                }
                            }
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            activeStore.markMediaFailed(item.uri, engineId, t.message ?: "Indexing error")
                            failed++
                        }

                        processed++
                        if (pendingDbBatch.size >= effectiveDbBatchSize) {
                            flushDbBatch()
                        }

                        val itemName = item.name.ifBlank { item.uri.substringAfterLast('/') }
                        val scanPct = if (candidates.isNotEmpty()) ((processed * 100) / candidates.size).coerceIn(0, 100) else 100
                        val now = System.currentTimeMillis()
                        if (processed == 1 || processed == candidates.size || (now - lastProgressEmitMs) >= PROGRESS_THROTTLE_MS) {
                            lastProgressEmitMs = now
                            onProgress(
                                FaceIndexProgress(
                                    processed = processed,
                                    total = candidates.size,
                                    facesFound = facesFound,
                                    photosWithFaces = photosWithFaces,
                                    failed = failed,
                                    currentItemName = itemName,
                                    currentItemStatus = "$processed / ${candidates.size}",
                                    // Keep clusteringStage PENDING during live inline scanning so the UI
                                    // shows active scan % + Pause/Stop instead of locking on "Clustering…".
                                    detectionStage = StageProgress(StageState.RUNNING, processed, candidates.size, scanPct),
                                    embeddingStage = StageProgress(StageState.RUNNING, processed, candidates.size, scanPct),
                                    clusteringStage = StageProgress(StageState.PENDING, runningTotalFaces, runningTotalFaces, scanPct)
                                )
                            )
                        }
                    }
                } finally {
                    withContext(NonCancellable) {
                        runCatching { flushDbBatch() }
                        runCatching { workQueue.close() }
                        runCatching { decodedChannel.cancel() }
                        runCatching { thumbChannel.close() }
                        runCatching { thumbWriterJob.join() }
                    }
                }
            }

            val currentTotalFaces = activeStore.indexedFaceCount(engineId)
            finalClusteringStage = StageProgress(StageState.COMPLETED, currentTotalFaces, currentTotalFaces, 100)
            if (deferredBorderFaces > 0 || activeStore.unassignedFaceCount(engineId) > 0) {
                runCatching { activeStore.runDeferredBorderRescuePass(inlineAssigner, engineId) }
            }
            if (facesFound > 0 || deferredBorderFaces > 0 || activeStore.isGroupingRequired(engineId)) {
                val totalFaces = currentTotalFaces
                val peopleCount = activeStore.personCount(engineId)
                activeStore.ensurePersonCovers(engineId)
                activeStore.markGroupingCompleted(
                    engineId = engineId,
                    modelVersion = engine.modelVersion,
                    strategyVersion = FaceClustering.STRATEGY_VERSION,
                    peopleCount = peopleCount,
                    faceCount = totalFaces
                )
                runCatching { activeStore.precomputeAllSuggestions(engineId) }
                FaceStoreEvents.notifyAllUpdated()
                finalGroupingStatus = "Grouped live · $peopleCount people"
                finalClusteringStage = StageProgress(StageState.COMPLETED, totalFaces, totalFaces, 100)
            }

            if (FaceRecognitionSettings.isPetRecognitionEnabled(appContext)) {
                val petCandidateUris = candidates.filterNot { it.isVideo }.map { it.uri }
                if (petCandidateUris.isNotEmpty()) {
                    runCatching {
                        PetRecognitionEngine.detectAndClusterPets(
                            context = appContext,
                            store = activeStore,
                            candidateUris = petCandidateUris,
                            engineId = engineId
                        )
                    }
                }
            }
        }

        val finalProgress = FaceIndexProgress(
            processed = processed,
            total = candidates.size,
            facesFound = facesFound,
            photosWithFaces = photosWithFaces,
            failed = failed,
            groupingStatus = finalGroupingStatus,
            detectionStage = StageProgress(StageState.COMPLETED, processed, candidates.size, 100),
            embeddingStage = StageProgress(StageState.COMPLETED, processed, candidates.size, 100),
            clusteringStage = finalClusteringStage
        )
        onProgress(finalProgress)
        finalProgress
    }

    /**
     * Samples up to [MAX_VIDEO_FRAMES] keyframes across a video using hardware-scaled frame
     * extraction when available, and deduplicates repeated appearances of the same person.
     */
    private fun detectFacesInVideo(
        engine: FaceEngine,
        videoUri: Uri,
        detectionThreshold: Float,
        dedupDistance: Double
    ): List<RawFaceDetection> {
        val retriever = MediaMetadataRetriever()
        val collected = ArrayList<RawFaceDetection>()
        try {
            retriever.setDataSource(appContext, videoUri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L) ?: 0L
            val sampleTimesUs = computeVideoSampleTimesUs(durationMs)
            val deadlineMs = System.currentTimeMillis() + VIDEO_FACE_BUDGET_MS
            for (timeUs in sampleTimesUs) {
                if (Thread.currentThread().isInterrupted || System.currentTimeMillis() >= deadlineMs) break
                val frame = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            timeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            VIDEO_FRAME_MAX_DIM,
                            VIDEO_FRAME_MAX_DIM
                        )
                    } else {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    }
                }.getOrNull() ?: continue
                val working = downscaleIfNeeded(frame, maxDim = VIDEO_FRAME_MAX_DIM)
                try {
                    collected.addAll(engine.detectAndEmbed(working, detectionThreshold))
                } finally {
                    if (working !== frame && !working.isRecycled) working.recycle()
                    if (!frame.isRecycled) frame.recycle()
                }
            }
        } finally {
            runCatching { retriever.release() }
        }
        return deduplicateVideoDetections(collected, dedupDistance)
    }

    private fun downscaleIfNeeded(src: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(src.width, src.height)
        if (maxSide <= maxDim || maxSide <= 0) return src
        val scale = maxDim.toFloat() / maxSide
        return Bitmap.createScaledBitmap(
            src,
            (src.width * scale).toInt().coerceAtLeast(1),
            (src.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    /**
     * Runs ONNX inference at mild nice (+2) so it yields smoothly to the UI/RenderThread
     * without entering Android's `THREAD_PRIORITY_BACKGROUND` cgroup (which pins threads
     * strictly to LITTLE efficiency cores and makes Buffalo-L ResNet-50 3x-5x slower).
     */
    private inline fun <T> withInferencePriority(block: () -> T): T {
        val prevPriority = runCatching { Process.getThreadPriority(Process.myTid()) }.getOrNull()
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 2) }
        return try {
            block()
        } finally {
            if (prevPriority != null) {
                runCatching { Process.setThreadPriority(prevPriority) }
            }
        }
    }

    companion object {
        private const val DECODER_WORKERS = 2
        private const val PREFETCH_BUFFER_SIZE = 4
        private const val BUFFALO_PREFETCH_BUFFER_SIZE = 2
        private const val DECODE_MAX_DIM = 1024
        private const val THUMB_WRITER_BUFFER_SIZE = 16
        private const val DB_BATCH_SIZE = 32
        private const val BUFFALO_DB_BATCH_SIZE = 16
        private const val LIVE_PEOPLE_NOTIFY_INTERVAL_MS = 10_000L
        private const val PROGRESS_THROTTLE_MS = 150L
        private const val VIDEO_FRAME_MAX_DIM = 960
        private const val PHOTO_FACE_TIMEOUT_MS = 45_000L
        private const val VIDEO_FACE_TIMEOUT_MS = 60_000L
        private const val VIDEO_FACE_BUDGET_MS = 35_000L
        private const val MAX_VIDEO_FRAMES = 16

        private const val MIN_VIDEO_STEP_MS = 4_000L

        internal fun computeVideoSampleTimesUs(durationMs: Long): List<Long> {
            if (durationMs <= 1_500L) return listOf(0L)
            val count = ((durationMs / MIN_VIDEO_STEP_MS).toInt() + 1).coerceIn(2, MAX_VIDEO_FRAMES)
            val stepMs = durationMs / (count + 1)
            return (1..count).map { idx -> idx * stepMs * 1_000L }
        }

        internal fun deduplicateVideoDetections(
            detections: List<RawFaceDetection>,
            maxDistance: Double
        ): List<RawFaceDetection> {
            if (detections.size <= 1) return detections
            val ordered = detections.sortedWith(
                compareByDescending<RawFaceDetection> { !it.isBadQuality }
                    .thenByDescending { it.blurValue }
                    .thenByDescending { it.score }
            )
            val kept = ArrayList<RawFaceDetection>()
            for (cand in ordered) {
                val dup = kept.any { existing ->
                    existing.embedding.isNotEmpty() &&
                        cand.embedding.isNotEmpty() &&
                        FaceClustering.cosineDistance(existing.embedding, cand.embedding) <= maxDistance
                }
                if (!dup) kept.add(cand)
            }
            return kept
        }

        fun queryEngineInfo(context: Context, factory: FaceEngineFactory = YoloFaceEngineFactory): Pair<String, String?> {
            val installed = factory.isInstalled(context)
            return factory.displayName to if (installed) null else "Models not downloaded"
        }
    }
}

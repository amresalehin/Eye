package com.amresalehin.emregallery.people.data

import com.amresalehin.emregallery.people.engine.PetRecognitionEngine

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.people.engine.DetailedDownloadProgress
import com.amresalehin.emregallery.people.engine.FaceClustering
import com.amresalehin.emregallery.people.engine.FaceEngine
import com.amresalehin.emregallery.people.engine.FaceEngineFactory
import com.amresalehin.emregallery.people.engine.FaceImageDecoder
import com.amresalehin.emregallery.people.engine.RawFaceDetection
import com.amresalehin.emregallery.people.engine.YoloFaceEngineFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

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
 * Clean indexing orchestrator shared by both YOLO v5 and Buffalo L engines:
 * 1. Downloads/verifies ONNX models for the active engine
 * 2. Detects, aligns (5-point Umeyama), scores blur, and embeds faces on unindexed photos
 *    (and video keyframes when video face scanning is enabled)
 * 3. Runs incremental linear clustering (`FaceClustering.clusterIncrementally`)
 */
class FaceIndexingRepository(
    private val context: Context,
    private val engineFactory: FaceEngineFactory = YoloFaceEngineFactory
) {
    private val appContext = context.applicationContext
    private val store = FaceClusterStore.getInstance(appContext)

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

    suspend fun indexSingleMedia(
        mediaUri: String,
        creationTimeMs: Long = System.currentTimeMillis(),
        detectionThreshold: Float = FaceRecognitionSettings.detectionConfidence(appContext, engineFactory.engineId),
        recognitionDistance: Float = FaceRecognitionSettings.recognitionDistance(appContext, engineFactory.engineId),
        isVideo: Boolean = false
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            if (!engineFactory.isInstalled(appContext)) error("Face models are not installed")
            var finalGroupingStatus = ""
        var finalClusteringStage = StageProgress()
        engineFactory.create(appContext).use { engine ->
                val detections = if (isVideo) {
                    detectFacesInVideo(engine, Uri.parse(mediaUri), detectionThreshold, recognitionDistance.toDouble())
                } else {
                    val decoded = FaceImageDecoder.decodeOrientedImage(appContext, Uri.parse(mediaUri), maxDimension = 1600)
                        ?: error("Unable to decode image")
                    try {
                        engine.detectAndEmbed(decoded.bitmap, detectionThreshold)
                    } finally {
                        if (!decoded.bitmap.isRecycled) decoded.bitmap.recycle()
                    }
                }
                store.replaceFacesForMedia(mediaUri, detections, creationTimeMs, engine.engineId, engine.modelVersion)
                if (detections.isNotEmpty()) {
                    store.runIncrementalClustering(recognitionDistance.toDouble(), engine.engineId)
                }
                detections.size
            }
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
    ): FaceIndexProgress = withContext(Dispatchers.IO) {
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
                val peopleCount = activeStore.runIncrementalClustering(recognitionDistance.toDouble(), engineId)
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

        engineFactory.create(appContext).use { engine ->
            var newlyDetectedSinceCluster = 0
            for (item in pending) {
                awaitIfResumed?.invoke()
                currentCoroutineContext().ensureActive()
                try {
                    if (item.isVideo) {
                        val detections = detectFacesInVideo(
                            engine = engine,
                            videoUri = Uri.parse(item.uri),
                            detectionThreshold = detectionThreshold,
                            dedupDistance = recognitionDistance.toDouble()
                        )
                        activeStore.replaceFacesForMedia(
                            mediaUri = item.uri,
                            detections = detections,
                            creationTimeMs = item.dateTakenMillis.takeIf { it > 0L } ?: (item.dateAddedSeconds * 1000L),
                            engineId = engineId,
                            modelVersion = engine.modelVersion
                        )
                        if (detections.isNotEmpty()) {
                            facesFound += detections.size
                            photosWithFaces++
                            newlyDetectedSinceCluster += detections.size
                        }
                    } else {
                        val decoded = FaceImageDecoder.decodeOrientedImage(
                            appContext,
                            Uri.parse(item.uri),
                            maxDimension = 1600
                        )
                        if (decoded == null) {
                            activeStore.markMediaFailed(item.uri, engineId, "Decode failed")
                            failed++
                        } else {
                            try {
                                val detections = engine.detectAndEmbed(decoded.bitmap, detectionThreshold)
                                activeStore.replaceFacesForMedia(
                                    mediaUri = item.uri,
                                    detections = detections,
                                    creationTimeMs = item.dateTakenMillis.takeIf { it > 0L } ?: (item.dateAddedSeconds * 1000L),
                                    engineId = engineId,
                                    modelVersion = engine.modelVersion
                                )
                                if (detections.isNotEmpty()) {
                                    detections.forEachIndexed { faceIdx, det ->
                                        FaceThumbnailFetcher.warmFaceCropFromBitmap(
                                            context = appContext,
                                            mediaUri = item.uri,
                                            faceIndex = faceIdx,
                                            engineId = engineId,
                                            bitmap = decoded.bitmap,
                                            originalWidth = decoded.originalWidth,
                                            originalHeight = decoded.originalHeight,
                                            box = android.graphics.RectF(det.left, det.top, det.right, det.bottom)
                                        )
                                    }
                                    facesFound += detections.size
                                    photosWithFaces++
                                    newlyDetectedSinceCluster += detections.size
                                }
                            } finally {
                                if (!decoded.bitmap.isRecycled) decoded.bitmap.recycle()
                            }
                        }
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    activeStore.markMediaFailed(item.uri, engineId, t.message ?: "Indexing error")
                    failed++
                }

                processed++
                val itemName = item.name.ifBlank { item.uri.substringAfterLast('/') }
                val scanPct = if (candidates.isNotEmpty()) ((processed * 100) / candidates.size).coerceIn(0, 100) else 100
                if (newlyDetectedSinceCluster >= 32) {
                    val currentFaces = activeStore.indexedFaceCount(engineId)
                    onProgress(
                        FaceIndexProgress(
                            processed = processed,
                            total = candidates.size,
                            facesFound = facesFound,
                            photosWithFaces = photosWithFaces,
                            failed = failed,
                            currentItemName = itemName,
                            currentItemStatus = "Grouping faces…",
                            groupingStatus = "Grouping people…",
                            detectionStage = StageProgress(StageState.RUNNING, processed, candidates.size, scanPct),
                            embeddingStage = StageProgress(StageState.RUNNING, processed, candidates.size, scanPct),
                            clusteringStage = StageProgress(StageState.RUNNING, 0, currentFaces, 0)
                        )
                    )
                    activeStore.runIncrementalClustering(recognitionDistance.toDouble(), engineId)
                    newlyDetectedSinceCluster = 0
                }
                onProgress(
                    FaceIndexProgress(
                        processed = processed,
                        total = candidates.size,
                        facesFound = facesFound,
                        photosWithFaces = photosWithFaces,
                        failed = failed,
                        currentItemName = itemName,
                        currentItemStatus = "$processed / ${candidates.size}",
                        detectionStage = StageProgress(StageState.RUNNING, processed, candidates.size, scanPct),
                        embeddingStage = StageProgress(StageState.RUNNING, processed, candidates.size, scanPct),
                        clusteringStage = StageProgress(StageState.PENDING, 0, activeStore.indexedFaceCount(engineId), 0)
                    )
                )
            }

            val currentTotalFaces = activeStore.indexedFaceCount(engineId)
            finalClusteringStage = StageProgress(StageState.COMPLETED, currentTotalFaces, currentTotalFaces, 100)
            if (newlyDetectedSinceCluster > 0 || activeStore.unassignedFaceCount(engineId) > 0 || activeStore.isGroupingRequired(engineId)) {
                val totalFaces = activeStore.indexedFaceCount(engineId)
                onProgress(
                    FaceIndexProgress(
                        processed = processed,
                        total = candidates.size,
                        facesFound = facesFound,
                        photosWithFaces = photosWithFaces,
                        failed = failed,
                        currentItemStatus = "Grouping people…",
                        groupingStatus = "Grouping people…",
                        detectionStage = StageProgress(StageState.COMPLETED, processed, candidates.size, 100),
                        embeddingStage = StageProgress(StageState.COMPLETED, processed, candidates.size, 100),
                        clusteringStage = StageProgress(StageState.RUNNING, 0, totalFaces, 0)
                    )
                )
                val peopleCount = activeStore.runIncrementalClustering(recognitionDistance.toDouble(), engineId)
                activeStore.ensurePersonCovers(engineId)
                activeStore.markGroupingCompleted(
                    engineId = engineId,
                    modelVersion = engine.modelVersion,
                    strategyVersion = FaceClustering.STRATEGY_VERSION,
                    peopleCount = peopleCount,
                    faceCount = totalFaces
                )
                FaceStoreEvents.notifyAllUpdated()
                finalGroupingStatus = "Grouping complete · $peopleCount people"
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
     * Samples up to [MAX_VIDEO_FRAMES] keyframes across a video and deduplicates
     * repeated appearances of the same person by keeping their sharpest detection.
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
            for (timeUs in sampleTimesUs) {
                val frame = runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull() ?: continue
                val working = downscaleIfNeeded(frame, maxDim = 960)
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

    companion object {
        private const val MAX_VIDEO_FRAMES = 32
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

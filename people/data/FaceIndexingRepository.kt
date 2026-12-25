package com.amresalehin.emregallery.people.data

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.people.engine.DetailedDownloadProgress
import com.amresalehin.emregallery.people.engine.FaceEngineFactory
import com.amresalehin.emregallery.people.engine.FaceImageDecoder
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
        recognitionDistance: Float = FaceRecognitionSettings.recognitionDistance(appContext, engineFactory.engineId)
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            if (!engineFactory.isInstalled(appContext)) error("Face models are not installed")
            val decoded = FaceImageDecoder.decodeOrientedImage(appContext, Uri.parse(mediaUri), maxDimension = 1280)
                ?: error("Unable to decode image")
            try {
                engineFactory.create(appContext).use { engine ->
                    val detections = engine.detectAndEmbed(decoded.bitmap, detectionThreshold)
                    store.replaceFacesForMedia(mediaUri, detections, creationTimeMs, engine.engineId, engine.modelVersion)
                    if (detections.isNotEmpty()) {
                        store.runIncrementalClustering(recognitionDistance.toDouble(), engine.engineId)
                    }
                    detections.size
                }
            } finally {
                decoded.bitmap.recycle()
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
        val photos = media.filterNot { it.isVideo }.let { list ->
            if (targetUrisOnly != null) list.filter { it.uri in targetUrisOnly } else list
        }
        if (photos.isEmpty() || !engineFactory.isInstalled(appContext)) {
            return@withContext FaceIndexProgress(0, photos.size, 0, 0, 0)
        }

        if (rescanAll) {
            activeStore.clearIndexedMediaForRescan(engineId)
        }

        val alreadyIndexed = if (rescanAll) emptySet() else activeStore.getIndexedMediaUris(engineId) - forceRescanUris
        val pending = photos.filter { it.uri !in alreadyIndexed }
        var processed = photos.size - pending.size
        var facesFound = 0
        var photosWithFaces = activeStore.mediaWithFacesCount(photos.map { it.uri }, engineId)
        var failed = 0

        if (pending.isEmpty()) {
            val result = FaceIndexProgress(processed, photos.size, 0, photosWithFaces, 0)
            onProgress(result)
            return@withContext result
        }

        engineFactory.create(appContext).use { engine ->
            var newlyDetectedSinceCluster = 0
            for (item in pending) {
                awaitIfResumed?.invoke()
                currentCoroutineContext().ensureActive()
                try {
                    val decoded = FaceImageDecoder.decodeOrientedImage(
                        appContext,
                        Uri.parse(item.uri),
                        maxDimension = 1280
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
                                creationTimeMs = item.dateAddedSeconds * 1000L,
                                engineId = engineId,
                                modelVersion = engine.modelVersion
                            )
                            if (detections.isNotEmpty()) {
                                facesFound += detections.size
                                photosWithFaces++
                                newlyDetectedSinceCluster += detections.size
                            }
                        } finally {
                            decoded.bitmap.recycle()
                        }
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    activeStore.markMediaFailed(item.uri, engineId, t.message ?: "Indexing error")
                    failed++
                }

                processed++
                if (newlyDetectedSinceCluster >= 32) {
                    activeStore.runIncrementalClustering(recognitionDistance.toDouble(), engineId)
                    newlyDetectedSinceCluster = 0
                }
                onProgress(FaceIndexProgress(processed, photos.size, facesFound, photosWithFaces, failed))
            }

            if (newlyDetectedSinceCluster > 0 || activeStore.unassignedFaceCount(engineId) > 0) {
                activeStore.runIncrementalClustering(recognitionDistance.toDouble(), engineId)
            }
        }

        val finalProgress = FaceIndexProgress(processed, photos.size, facesFound, photosWithFaces, failed)
        onProgress(finalProgress)
        finalProgress
    }

    companion object {
        fun queryEngineInfo(context: Context, factory: FaceEngineFactory = YoloFaceEngineFactory): Pair<String, String?> {
            val installed = factory.isInstalled(context)
            return factory.displayName to if (installed) null else "Models not downloaded"
        }
    }
}

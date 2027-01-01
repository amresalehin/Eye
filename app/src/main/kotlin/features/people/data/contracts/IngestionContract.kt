package com.amresalehin.emre.people.data

import com.amresalehin.emre.people.engine.FaceClustering
import com.amresalehin.emre.people.engine.InlineFaceAssigner
import com.amresalehin.emre.people.engine.RawFaceDetection
import com.amresalehin.emre.people.engine.YoloFaceConstants

/** Media face ingestion, failure tracking, indexing snapshots, and grouping state contract. */
interface FaceClusterIngestionContract {
    fun replaceFacesForMedia(
        mediaUri: String,
        detections: List<RawFaceDetection>,
        creationTimeMs: Long = System.currentTimeMillis(),
        engineId: String = YoloFaceConstants.ENGINE_ID,
        modelVersion: String = YoloFaceConstants.MODEL_VERSION
    )
    fun replaceFacesForMediaBatch(
        entries: List<FaceClusterStore.MediaFacesBatchEntry>,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        modelVersion: String = YoloFaceConstants.MODEL_VERSION
    )
    fun loadInlineAssignerSeeds(
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): List<InlineFaceAssigner.ClusterSeed>
    fun commitInlineAssignedBatch(
        entries: List<FaceClusterStore.MediaFacesBatchEntry>,
        dirtySummaries: List<InlineFaceAssigner.DirtyClusterSummary>,
        merges: List<InlineFaceAssigner.ClusterMerge> = emptyList(),
        engineId: String = YoloFaceConstants.ENGINE_ID,
        modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        hasDeferredBorderFaces: Boolean = false
    )
    fun runDeferredBorderRescuePass(
        assigner: InlineFaceAssigner,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int
    fun markMediaFailed(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        errorMessage: String
    )
    fun clearIndexedMediaForRescan(engineId: String = YoloFaceConstants.ENGINE_ID)
    fun deleteMediaCompletely(mediaUris: Collection<String>)
    fun runIncrementalClustering(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : Int
    fun runMissingFacesRefinementPass(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : Int
    fun reclusterAll(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : Int
    fun resetClustersOnly(engineId: String = YoloFaceConstants.ENGINE_ID)
    fun getFailedMedia(engineId: String = YoloFaceConstants.ENGINE_ID) : List<Pair<String, String>>
    fun indexedMediaCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : Int
    fun failedMediaCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : Int
    fun getIndexedMediaUris(engineId: String = YoloFaceConstants.ENGINE_ID) : Set<String>
    fun getCachedMediaIndexedInfo(mediaUri: String, engineId: String = YoloFaceConstants.ENGINE_ID): Pair<Boolean, FaceClusterStore.MediaIndexedInfo?>
    fun getCachedGroupingRequired(engineId: String = YoloFaceConstants.ENGINE_ID): Boolean?
    fun getMediaIndexedInfo(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : FaceClusterStore.MediaIndexedInfo?
    fun getEngineIndexingSnapshot(
        scopedUris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : FaceClusterStore.EngineIndexingSnapshot
    fun mediaWithFacesCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : Int
    fun indexedFaceCount(engineId: String = YoloFaceConstants.ENGINE_ID) : Int
    fun faceEmbeddingCount(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ) : Int
    fun unassignedFaceCount(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ) : Int
    fun personCount(engineId: String = YoloFaceConstants.ENGINE_ID) : Int
    fun summaries(engineId: String = YoloFaceConstants.ENGINE_ID) : List<FaceClusterSummary>
    fun isGroupingRequired(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ) : Boolean
    fun groupingFailure(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ) : String?
    fun markGroupingPending(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    )
    fun markGroupingCompleted(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION,
        @Suppress("UNUSED_PARAMETER") peopleCount: Int = 0,
        @Suppress("UNUSED_PARAMETER") faceCount: Int = 0
    )
    fun markGroupingFailed(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION,
        error: String
    )
}

internal class FaceClusterIngestionAdapter(
    private val ingestionDao: FaceIngestionDao
) : FaceClusterIngestionContract {
    override fun replaceFacesForMedia(
        mediaUri: String,
        detections: List<RawFaceDetection>,
        creationTimeMs: Long,
        engineId: String,
        modelVersion: String) = ingestionDao.replaceFacesForMedia(mediaUri, detections, creationTimeMs, engineId, modelVersion)
    override fun replaceFacesForMediaBatch(
        entries: List<FaceClusterStore.MediaFacesBatchEntry>,
        engineId: String,
        modelVersion: String) = ingestionDao.replaceFacesForMediaBatch(entries, engineId, modelVersion)
    override fun loadInlineAssignerSeeds(
        engineId: String
    ): List<InlineFaceAssigner.ClusterSeed> = ingestionDao.loadInlineAssignerSeeds(engineId)
    override fun commitInlineAssignedBatch(
        entries: List<FaceClusterStore.MediaFacesBatchEntry>,
        dirtySummaries: List<InlineFaceAssigner.DirtyClusterSummary>,
        merges: List<InlineFaceAssigner.ClusterMerge>,
        engineId: String,
        modelVersion: String,
        hasDeferredBorderFaces: Boolean
    ) = ingestionDao.commitInlineAssignedBatch(entries, dirtySummaries, merges, engineId, modelVersion, hasDeferredBorderFaces)
    override fun runDeferredBorderRescuePass(
        assigner: InlineFaceAssigner,
        engineId: String
    ): Int = ingestionDao.runDeferredBorderRescuePass(assigner, engineId)
    override fun markMediaFailed(
        mediaUri: String,
        engineId: String,
        errorMessage: String) = ingestionDao.markMediaFailed(mediaUri, engineId, errorMessage)
    override fun clearIndexedMediaForRescan(engineId: String) = ingestionDao.clearIndexedMediaForRescan(engineId)
    override fun deleteMediaCompletely(mediaUris: Collection<String>) = ingestionDao.deleteMediaCompletely(mediaUris)
    override fun runIncrementalClustering(
        distanceThreshold: Double,
        engineId: String) : Int = ingestionDao.runIncrementalClustering(distanceThreshold, engineId)
    override fun runMissingFacesRefinementPass(
        distanceThreshold: Double,
        engineId: String) : Int = ingestionDao.runMissingFacesRefinementPass(distanceThreshold, engineId)
    override fun reclusterAll(
        distanceThreshold: Double,
        engineId: String) : Int = ingestionDao.reclusterAll(distanceThreshold, engineId)
    override fun resetClustersOnly(engineId: String) = ingestionDao.resetClustersOnly(engineId)
    override fun getFailedMedia(engineId: String) : List<Pair<String, String>> = ingestionDao.getFailedMedia(engineId)
    override fun indexedMediaCount(
        uris: Collection<String>,
        engineId: String) : Int = ingestionDao.indexedMediaCount(uris, engineId)
    override fun failedMediaCount(
        uris: Collection<String>,
        engineId: String) : Int = ingestionDao.failedMediaCount(uris, engineId)
    override fun getIndexedMediaUris(engineId: String) : Set<String> = ingestionDao.getIndexedMediaUris(engineId)
    override fun getCachedMediaIndexedInfo(mediaUri: String, engineId: String): Pair<Boolean, FaceClusterStore.MediaIndexedInfo?> = ingestionDao.getCachedMediaIndexedInfo(mediaUri, engineId)
    override fun getCachedGroupingRequired(engineId: String): Boolean? = ingestionDao.getCachedGroupingRequired(engineId)
    override fun getMediaIndexedInfo(
        mediaUri: String,
        engineId: String) : FaceClusterStore.MediaIndexedInfo? = ingestionDao.getMediaIndexedInfo(mediaUri, engineId)
    override fun getEngineIndexingSnapshot(
        scopedUris: Collection<String>,
        engineId: String) : FaceClusterStore.EngineIndexingSnapshot = ingestionDao.getEngineIndexingSnapshot(scopedUris, engineId)
    override fun mediaWithFacesCount(
        uris: Collection<String>,
        engineId: String) : Int = ingestionDao.mediaWithFacesCount(uris, engineId)
    override fun indexedFaceCount(engineId: String) : Int = ingestionDao.indexedFaceCount(engineId)
    override fun faceEmbeddingCount(
        engineId: String,
        @Suppress("UNUSED_PARAMETER") modelVersion: String) : Int = ingestionDao.faceEmbeddingCount(engineId, modelVersion)
    override fun unassignedFaceCount(
        engineId: String,
        @Suppress("UNUSED_PARAMETER") modelVersion: String) : Int = ingestionDao.unassignedFaceCount(engineId, modelVersion)
    override fun personCount(engineId: String) : Int = ingestionDao.personCount(engineId)
    override fun summaries(engineId: String) : List<FaceClusterSummary> = ingestionDao.summaries(engineId)
    override fun isGroupingRequired(
        engineId: String,
        @Suppress("UNUSED_PARAMETER") modelVersion: String,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String) : Boolean = ingestionDao.isGroupingRequired(engineId, modelVersion, strategyVersion)
    override fun groupingFailure(
        engineId: String,
        @Suppress("UNUSED_PARAMETER") modelVersion: String,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String) : String? = ingestionDao.groupingFailure(engineId, modelVersion, strategyVersion)
    override fun markGroupingPending(
        engineId: String,
        @Suppress("UNUSED_PARAMETER") modelVersion: String,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String) = ingestionDao.markGroupingPending(engineId, modelVersion, strategyVersion)
    override fun markGroupingCompleted(
        engineId: String,
        @Suppress("UNUSED_PARAMETER") modelVersion: String,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String,
        @Suppress("UNUSED_PARAMETER") peopleCount: Int,
        @Suppress("UNUSED_PARAMETER") faceCount: Int) = ingestionDao.markGroupingCompleted(engineId, modelVersion, strategyVersion, peopleCount, faceCount)
    override fun markGroupingFailed(
        engineId: String,
        @Suppress("UNUSED_PARAMETER") modelVersion: String,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String,
        error: String) = ingestionDao.markGroupingFailed(engineId, modelVersion, strategyVersion, error)
}

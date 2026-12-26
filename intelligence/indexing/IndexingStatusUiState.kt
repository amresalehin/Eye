package com.amresalehin.emregallery.intelligence.indexing

import android.content.Context
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile

import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import com.amresalehin.emregallery.people.data.FaceClusterSummary
import com.amresalehin.emregallery.core.preferences.AiProviderProfile

import com.amresalehin.emregallery.people.data.StageProgress
import com.amresalehin.emregallery.people.data.StageState

data class OcrState(
    val processed: Int = 0,
    val cachedCount: Int = 0,
    val failedCount: Int = 0,
    val includeVideos: Boolean = true,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val itemsPerMinute: Int = 0,
    val model: String = "fast",
    val engine: String = "tesseract",
    val mlKitLanguages: Set<String> = setOf("latin"),
    val ppOcrScriptPacks: Set<String> = setOf("en"),
    val isAllFolders: Boolean = true,
    val selectedFolders: Set<String> = emptySet(),
    val scopedTotalPhotos: Int = 0,
    val error: String? = null
)

data class FaceFindingState(
    val processed: Int = 0,
    val successfulCount: Int = 0,
    val totalDetected: Int = 0,
    val failedCount: Int = 0,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val itemsPerMinute: Int = 0,
    val detectionConfidence: Float = 0.60f,
    val currentItemName: String = "",
    val currentItemStatus: String = "",
    val groupingStatus: String = "",
    val activeEngineId: String = YoloFaceConstants.ENGINE_ID,
    val detectionStage: StageProgress = StageProgress(),
    val embeddingStage: StageProgress = StageProgress(),
    val clusteringStage: StageProgress = StageProgress(),
    val failedItems: List<Pair<String, String>> = emptyList(),
    val error: String? = null,
    val isAllFolders: Boolean = true,
    val selectedFolders: Set<String> = emptySet(),
    val scopedTotalPhotos: Int = 0
)

data class LocationIndexingState(
    val processed: Int = 0,
    val locatedCount: Int = 0,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val itemsPerMinute: Int = 0
)

data class ModelDownloadState(
    val isDownloading: Boolean = false,
    val isPaused: Boolean = false,
    val stage: String = "downloading",
    val bytesReceived: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = 0L,
    val engineId: String = YoloFaceConstants.ENGINE_ID,
    val error: String? = null
)

data class FaceClusteringState(
    val summaries: List<FaceClusterSummary> = emptyList(),
    val minGroupFaces: Int = 3,
    val clusterDistance: Float = 0.50f,
    val isClusteringRunning: Boolean = false,
    val statusMessage: String? = null
)

data class EngineState(
    val isBuffaloLInstalled: Boolean = false,
    val isYoloInstalled: Boolean = false,
    val activeEngineName: String = "Detecting...",
    val activeEngineId: String = YoloFaceConstants.ENGINE_ID,
    val primaryModelFailure: String? = null,
    val yoloModelFailure: String? = null
)

data class AiIndexingState(
    val processed: Int = 0,
    val failedCount: Int = 0,
    val failedItems: List<Pair<String, String>> = emptyList(),
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val itemsPerMinute: Int = 0,
    val currentItemName: String = "",
    val error: String? = null,
    val hasApiKey: Boolean = false,
    val modelId: String = "",
    val endpointLabel: String = "",
    val selectedProviderId: String = "",
    val configuredProviders: List<AiProviderProfile> = emptyList(),
    val providersLoaded: Boolean = false,
    val isAllFolders: Boolean = true,
    val selectedFolders: Set<String> = emptySet(),
    val scopedTotalPhotos: Int = 0,
    val installedLocalVlmIds: Set<String> = emptySet(),
    val downloadingLocalVlmId: String? = null,
    val localVlmDownloadProgress: Float = 0f
)

data class SemanticSearchIndexingState(
    val processed: Int = 0,
    val failedCount: Int = 0,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val isModelInstalled: Boolean = false,
    val isDownloadingModel: Boolean = false,
    val downloadBytes: Long = 0L,
    val downloadTotalBytes: Long = 0L,
    val currentItemName: String = "",
    val error: String? = null,
    val isAllFolders: Boolean = true,
    val selectedFolders: Set<String> = emptySet(),
    val scopedTotalPhotos: Int = 0,
    val selectedProfile: SemanticModelProfile = SemanticModelProfile.ACCURATE_MULTILINGUAL
)

data class KnowledgeIndexingState(
    val processed: Int = 0,
    val multimodalCount: Int = 0,
    val multimodalEligibleTotal: Int = 0,
    val claimCount: Int = 0,
    val evidenceCount: Int = 0,
    val failedCount: Int = 0,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val itemsPerMinute: Int = 0,
    val currentItemName: String = "",
    val currentStage: String = "",
    val error: String? = null,
    val hasAiProvider: Boolean = false,
    val modelId: String = "",
    val selectedProviderId: String = "",
    val configuredProviders: List<AiProviderProfile> = emptyList(),
    val providersLoaded: Boolean = false,
    val installedLocalVlmIds: Set<String> = emptySet(),
    val downloadingLocalVlmId: String? = null,
    val localVlmDownloadProgress: Float = 0f,
    val isAllFolders: Boolean = true,
    val selectedFolders: Set<String> = emptySet(),
    val scopedTotalMedia: Int = 0
)

data class IndexingStatusUiState(
    val totalPhotos: Int = 0,
    val countsReady: Boolean = false,
    val isRefreshing: Boolean = false,
    val ocr: OcrState = OcrState(),
    val ai: AiIndexingState = AiIndexingState(),
    val semantic: SemanticSearchIndexingState = SemanticSearchIndexingState(),
    val knowledge: KnowledgeIndexingState = KnowledgeIndexingState(),
    val faceFinding: FaceFindingState = FaceFindingState(),
    val location: LocationIndexingState = LocationIndexingState(),
    val modelDownload: ModelDownloadState = ModelDownloadState(),
    val clustering: FaceClusteringState = FaceClusteringState(),
    val yoloFaceFinding: FaceFindingState = FaceFindingState(detectionConfidence = YoloFaceConstants.DEFAULT_DETECTION_CONFIDENCE),
    val yoloModelDownload: ModelDownloadState = ModelDownloadState(),
    val yoloClustering: FaceClusteringState = FaceClusteringState(clusterDistance = YoloFaceConstants.DEFAULT_RECOGNITION_DISTANCE),
    val engine: EngineState = EngineState()
)

internal data class CachedIndexingCounts(
    val totalPhotos: Int,
    val ocrProcessed: Int,
    val ocrCached: Int,
    val ocrFailedCount: Int = 0,
    val ocrScopedTotal: Int,
    val aiProcessed: Int,
    val aiFailedCount: Int,
    val aiScopedTotal: Int,
    val semanticProcessed: Int,
    val semanticScopedTotal: Int,
    val semanticInstalled: Boolean,
    val buffaloProcessed: Int,
    val buffaloWithFaces: Int,
    val buffaloDetected: Int,
    val buffaloFailedCount: Int,
    val faceScopedTotal: Int,
    val yoloProcessed: Int,
    val yoloWithFaces: Int,
    val yoloDetected: Int,
    val yoloFailedCount: Int,
    val locProcessed: Int,
    val locLocated: Int,
    val knowledgeProcessed: Int = 0,
    val knowledgeMultimodal: Int = 0,
    val knowledgeClaims: Int = 0,
    val knowledgeEvidence: Int = 0,
    val knowledgeFailed: Int = 0,
    val knowledgeScopedTotal: Int = 0
)

/**
 * Lightweight cold-start SharedPreferences snapshot of Indexing Status counts so cards render
 * immediately on frame 1 without flashing zeros while SQLite stores reconcile in the background.
 */
object IndexingStatusCountsCache {
    private const val PREFS_NAME = "indexing_status_counts_cache"
    private const val KEY_HAS_SNAPSHOT = "has_snapshot"

    internal fun load(context: Context): CachedIndexingCounts? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_HAS_SNAPSHOT, false)) return null
        return CachedIndexingCounts(
            totalPhotos = prefs.getInt("total_photos", 0),
            ocrProcessed = prefs.getInt("ocr_processed", 0),
            ocrCached = prefs.getInt("ocr_cached", 0),
            ocrFailedCount = prefs.getInt("ocr_failed_count", 0),
            ocrScopedTotal = prefs.getInt("ocr_scoped_total", 0),
            aiProcessed = prefs.getInt("ai_processed", 0),
            aiFailedCount = prefs.getInt("ai_failed_count", 0),
            aiScopedTotal = prefs.getInt("ai_scoped_total", 0),
            semanticProcessed = prefs.getInt("semantic_processed", 0),
            semanticScopedTotal = prefs.getInt("semantic_scoped_total", 0),
            semanticInstalled = prefs.getBoolean("semantic_installed", false),
            buffaloProcessed = prefs.getInt("buffalo_processed", 0),
            buffaloWithFaces = prefs.getInt("buffalo_with_faces", 0),
            buffaloDetected = prefs.getInt("buffalo_detected", 0),
            buffaloFailedCount = prefs.getInt("buffalo_failed_count", 0),
            faceScopedTotal = prefs.getInt("face_scoped_total", 0),
            yoloProcessed = prefs.getInt("yolo_processed", 0),
            yoloWithFaces = prefs.getInt("yolo_with_faces", 0),
            yoloDetected = prefs.getInt("yolo_detected", 0),
            yoloFailedCount = prefs.getInt("yolo_failed_count", 0),
            locProcessed = prefs.getInt("loc_processed", 0),
            locLocated = prefs.getInt("loc_located", 0),
            knowledgeProcessed = prefs.getInt("knowledge_processed", 0),
            knowledgeMultimodal = prefs.getInt("knowledge_multimodal", 0),
            knowledgeClaims = prefs.getInt("knowledge_claims", 0),
            knowledgeEvidence = prefs.getInt("knowledge_evidence", 0),
            knowledgeFailed = prefs.getInt("knowledge_failed", 0),
            knowledgeScopedTotal = prefs.getInt("knowledge_scoped_total", 0)
        )
    }

    internal fun save(context: Context, snapshot: CachedIndexingCounts) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_HAS_SNAPSHOT, true)
            .putInt("total_photos", snapshot.totalPhotos)
            .putInt("ocr_processed", snapshot.ocrProcessed)
            .putInt("ocr_cached", snapshot.ocrCached)
            .putInt("ocr_failed_count", snapshot.ocrFailedCount)
            .putInt("ocr_scoped_total", snapshot.ocrScopedTotal)
            .putInt("ai_processed", snapshot.aiProcessed)
            .putInt("ai_failed_count", snapshot.aiFailedCount)
            .putInt("ai_scoped_total", snapshot.aiScopedTotal)
            .putInt("semantic_processed", snapshot.semanticProcessed)
            .putInt("semantic_scoped_total", snapshot.semanticScopedTotal)
            .putBoolean("semantic_installed", snapshot.semanticInstalled)
            .putInt("buffalo_processed", snapshot.buffaloProcessed)
            .putInt("buffalo_with_faces", snapshot.buffaloWithFaces)
            .putInt("buffalo_detected", snapshot.buffaloDetected)
            .putInt("buffalo_failed_count", snapshot.buffaloFailedCount)
            .putInt("face_scoped_total", snapshot.faceScopedTotal)
            .putInt("yolo_processed", snapshot.yoloProcessed)
            .putInt("yolo_with_faces", snapshot.yoloWithFaces)
            .putInt("yolo_detected", snapshot.yoloDetected)
            .putInt("yolo_failed_count", snapshot.yoloFailedCount)
            .putInt("loc_processed", snapshot.locProcessed)
            .putInt("loc_located", snapshot.locLocated)
            .putInt("knowledge_processed", snapshot.knowledgeProcessed)
            .putInt("knowledge_multimodal", snapshot.knowledgeMultimodal)
            .putInt("knowledge_claims", snapshot.knowledgeClaims)
            .putInt("knowledge_evidence", snapshot.knowledgeEvidence)
            .putInt("knowledge_failed", snapshot.knowledgeFailed)
            .putInt("knowledge_scoped_total", snapshot.knowledgeScopedTotal)
            .apply()
    }

    fun clear(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }
}

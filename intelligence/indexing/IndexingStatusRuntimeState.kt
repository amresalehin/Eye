package com.amresalehin.emregallery.intelligence.indexing

import android.content.Context
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import com.amresalehin.emregallery.intelligence.ask.AiIndexingSettings
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.intelligence.ocr.OcrIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Shared internal runtime state, store accessors, throughput trackers, optimistic task guards,
 * and active job handles coordinated across [IndexingStatusViewModel] controllers.
 */
internal class IndexingStatusRuntimeState(
    val appContext: Context
) {
    val faceStore: FaceClusterStore get() = FaceClusterStore.getInstance(appContext)
    val aiStore: AiMetadataStore get() = AiMetadataStore.getInstance(appContext)
    val semanticStore: SemanticEmbeddingStore get() = SemanticEmbeddingStore.getInstance(appContext)
    val knowledgeStore: MediaKnowledgeStore get() = MediaKnowledgeStore.getInstance(appContext)
    val aiPrefs: AiPreferencesManager = AiPreferencesManager(appContext)

    val uiState: MutableStateFlow<IndexingStatusUiState> =
        MutableStateFlow(buildInitialUiState(appContext))

    var currentAllMedia: List<MediaItem> = emptyList()
    var currentPhotos: List<MediaItem> = emptyList()
    var currentPhotoUris: List<String> = emptyList()
    var currentOcrLanguages: Set<String> = emptySet()
    var currentMlKitLanguages: Set<String> = setOf("latin")
    var currentPpOcrScriptPacks: Set<String> = setOf("en")
    var currentOcrModel: String = "fast"
    var currentOcrEngine: String = "tesseract"

    var rescanAllRequested: Boolean = false

    var ocrStartTimeMillis: Long = 0L
    var ocrStartProcessed: Int = 0
    var faceStartTimeMillis: Long = 0L
    var faceStartProcessed: Int = 0
    var yoloFaceStartTimeMillis: Long = 0L
    var yoloFaceStartProcessed: Int = 0
    var locationStartTimeMillis: Long = 0L
    var locationStartProcessed: Int = 0
    var aiStartTimeMillis: Long = 0L
    var aiStartProcessed: Int = 0
    val optimisticGuardUntilByTask: ConcurrentHashMap<String, Long> = ConcurrentHashMap()

    var ocrCountsJob: Job? = null
    var refreshCountsJob: Job? = null
    var localVlmDownloadJob: Job? = null

    fun calculateRate(items: Int, startTimeMillis: Long): Int {
        if (items <= 0 || startTimeMillis <= 0L) return 0
        val elapsedSec = (System.currentTimeMillis() - startTimeMillis) / 1000f
        if (elapsedSec < 3f) return 0
        return ((items / elapsedSec) * 60f).roundToInt()
    }

    companion object {
    fun buildInitialUiState(appContext: Context): IndexingStatusUiState {
        val cached = IndexingStatusCountsCache.load(appContext)
        val semanticProfile = SemanticIndexingSettings.getSelectedProfile(appContext)
        return IndexingStatusUiState(
            totalPhotos = cached?.totalPhotos ?: 0,
            countsReady = cached != null,
            ocr = OcrState(
                processed = cached?.ocrProcessed ?: 0,
                cachedCount = cached?.ocrCached ?: 0,
                failedCount = cached?.ocrFailedCount ?: 0,
                includeVideos = OcrIndexingSettings.isVideoOcrEnabled(appContext),
                isAllFolders = OcrIndexingSettings.isIndexAllFolders(appContext),
                selectedFolders = OcrIndexingSettings.getSelectedFolders(appContext),
                scopedTotalPhotos = cached?.ocrScopedTotal ?: 0
            ),
            ai = AiIndexingState(
                processed = cached?.aiProcessed ?: 0,
                failedCount = cached?.aiFailedCount ?: 0,
                isAllFolders = AiIndexingSettings.isIndexAllFolders(appContext),
                selectedFolders = AiIndexingSettings.getSelectedFolders(appContext),
                scopedTotalPhotos = cached?.aiScopedTotal ?: 0
            ),
            semantic = SemanticSearchIndexingState(
                processed = cached?.semanticProcessed ?: 0,
                isModelInstalled = cached?.semanticInstalled ?: false,
                isAllFolders = SemanticIndexingSettings.isIndexAllFolders(appContext),
                selectedFolders = SemanticIndexingSettings.getSelectedFolders(appContext),
                scopedTotalPhotos = cached?.semanticScopedTotal ?: 0,
                selectedProfile = semanticProfile
            ),
            faceFinding = FaceFindingState(
                processed = cached?.buffaloProcessed ?: 0,
                successfulCount = cached?.buffaloWithFaces ?: 0,
                totalDetected = cached?.buffaloDetected ?: 0,
                failedCount = cached?.buffaloFailedCount ?: 0,
                detectionConfidence = FaceRecognitionSettings.detectionConfidence(appContext, BuffaloLFaceEngine.ENGINE_ID),
                isAllFolders = FaceRecognitionSettings.isIndexAllFolders(appContext),
                selectedFolders = FaceRecognitionSettings.getSelectedFolders(appContext),
                scopedTotalPhotos = cached?.faceScopedTotal ?: 0
            ),
            clustering = FaceClusteringState(
                minGroupFaces = FaceRecognitionSettings.minGroupFaces(appContext, BuffaloLFaceEngine.ENGINE_ID),
                clusterDistance = FaceRecognitionSettings.recognitionDistance(appContext, BuffaloLFaceEngine.ENGINE_ID)
            ),
            yoloFaceFinding = FaceFindingState(
                processed = cached?.yoloProcessed ?: 0,
                successfulCount = cached?.yoloWithFaces ?: 0,
                totalDetected = cached?.yoloDetected ?: 0,
                failedCount = cached?.yoloFailedCount ?: 0,
                detectionConfidence = FaceRecognitionSettings.detectionConfidence(appContext, YoloFaceConstants.ENGINE_ID),
                isAllFolders = FaceRecognitionSettings.isIndexAllFolders(appContext),
                selectedFolders = FaceRecognitionSettings.getSelectedFolders(appContext),
                scopedTotalPhotos = cached?.faceScopedTotal ?: 0
            ),
            yoloClustering = FaceClusteringState(
                minGroupFaces = FaceRecognitionSettings.minGroupFaces(appContext, YoloFaceConstants.ENGINE_ID),
                clusterDistance = FaceRecognitionSettings.recognitionDistance(appContext, YoloFaceConstants.ENGINE_ID)
            ),
            location = LocationIndexingState(
                processed = cached?.locProcessed ?: 0,
                locatedCount = cached?.locLocated ?: 0
            )
        )
    }
    }
}

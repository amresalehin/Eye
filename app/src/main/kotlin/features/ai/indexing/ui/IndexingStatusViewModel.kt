package com.amresalehin.emre.ai.indexing

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.people.engine.YoloFaceConstants
import com.amresalehin.emre.ai.embeddings.SemanticModelProfile
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thin backward-compatible ViewModel façade coordinating the Indexing Status screen.
 *
 * Delegates to focused internal controllers in the same package:
 * - [IndexingStatusRuntimeState] (shared runtime snapshot, store accessors, guards, and job handles)
 * - [IndexingStatusCountsCoordinator] (Frame-0 sync, media scoping, OCR-only & full parallel refreshes)
 * - [IndexingStatusServiceMonitor] (foreground service task states & reactive store/inventory collectors)
 * - [FaceIndexingController] (face finding, model download, manual clustering/reset, tuning)
 * - [OcrAndLocationIndexingController] (OCR settings/indexing/cache and geolocation indexing)
 * - [PhotoAnalysisIndexingController] (AI Vision provider routing, local VLM downloads, and indexing)
 * - [SemanticIndexingController] (Semantic/Knowledge model profiles, downloads, and indexing)
 */
class IndexingStatusViewModel(application: Application) : AndroidViewModel(application) {

    private val runtime = IndexingStatusRuntimeState(application.applicationContext)

    val uiState: StateFlow<IndexingStatusUiState> = runtime.uiState.asStateFlow()

    val rescanAllRequested: Boolean
        get() = runtime.rescanAllRequested

    private val countsCoordinator = IndexingStatusCountsCoordinator(
        runtime = runtime,
        scope = viewModelScope
    )

    private val serviceMonitor = IndexingStatusServiceMonitor(
        runtime = runtime,
        scope = viewModelScope,
        onUpdateEngineState = { countsCoordinator.updateEngineState() },
        onRefreshCounts = { countsCoordinator.refreshCounts() },
        onRefreshOcrCountsOnly = { countsCoordinator.refreshOcrCountsOnly() }
    )

    private val faceController = FaceIndexingController(
        runtime = runtime,
        scope = viewModelScope,
        onRefreshCounts = { countsCoordinator.refreshCounts() }
    )

    private val ocrAndLocationController = OcrAndLocationIndexingController(
        runtime = runtime,
        scope = viewModelScope,
        onRefreshCounts = { countsCoordinator.refreshCounts() },
        onRefreshOcrCountsOnly = { countsCoordinator.refreshOcrCountsOnly() }
    )

    private val aiVisionController = PhotoAnalysisIndexingController(
        runtime = runtime,
        scope = viewModelScope,
        onRefreshCounts = { countsCoordinator.refreshCounts() }
    )

    private val semanticController = SemanticIndexingController(
        runtime = runtime,
        scope = viewModelScope,
        onRefreshCounts = { countsCoordinator.refreshCounts() }
    )

    init {
        countsCoordinator.updateEngineState()
        serviceMonitor.start()
    }

    // --- Snapshots, Media & Counts ---

    fun syncImmediateSnapshot(
        media: List<MediaItem>,
        ocrEngine: String,
        ocrModel: String,
        mlKitLanguages: Set<String>,
        ppOcrScriptPacks: Set<String>
    ) =
        countsCoordinator.syncImmediateSnapshot(media = media, ocrEngine = ocrEngine, ocrModel = ocrModel, mlKitLanguages = mlKitLanguages, ppOcrScriptPacks = ppOcrScriptPacks)

    fun setMedia(
        media: List<MediaItem>,
        ocrLanguages: Set<String>,
        ocrModel: String = "fast",
        ocrEngine: String = "tesseract",
        mlKitLanguages: Set<String> = setOf("latin"),
        ppOcrScriptPacks: Set<String> = setOf("en")
    ) =
        countsCoordinator.setMedia(media = media, ocrLanguages = ocrLanguages, ocrModel = ocrModel, ocrEngine = ocrEngine, mlKitLanguages = mlKitLanguages, ppOcrScriptPacks = ppOcrScriptPacks)

    fun refreshOcrCountsOnly() =
        countsCoordinator.refreshOcrCountsOnly()

    fun updateEngineState() =
        countsCoordinator.updateEngineState()

    fun refreshCounts(userInitiated: Boolean = false) =
        countsCoordinator.refreshCounts(userInitiated = userInitiated)

    // --- OCR & Location Actions ---

    fun setOcrModel(modelId: String) =
        ocrAndLocationController.setOcrModel(modelId = modelId)

    fun setOcrEngine(engineId: String) =
        ocrAndLocationController.setOcrEngine(engineId = engineId)

    fun setMlKitLanguages(languages: Set<String>) =
        ocrAndLocationController.setMlKitLanguages(languages = languages)

    fun setPpOcrScriptPacks(packs: Set<String>) =
        ocrAndLocationController.setPpOcrScriptPacks(packs = packs)

    fun setOcrIndexingFolders(allFolders: Boolean, folders: Set<String>) =
        ocrAndLocationController.setOcrIndexingFolders(allFolders = allFolders, folders = folders)

    fun toggleOcr() =
        ocrAndLocationController.toggleOcr()

    fun stopOcr() =
        ocrAndLocationController.stopOcr()

    fun clearAndReindexOcr() =
        ocrAndLocationController.clearAndReindexOcr()

    fun clearOcrCache() =
        ocrAndLocationController.clearOcrCache()

    fun toggleLocationIndexing() =
        ocrAndLocationController.toggleLocationIndexing()

    fun stopLocationIndexing() =
        ocrAndLocationController.stopLocationIndexing()

    fun clearAndReindexLocation() =
        ocrAndLocationController.clearAndReindexLocation()

    // --- Face Finding, Clustering & Tuning Actions ---

    fun retryFailedFaces(engineId: String = YoloFaceConstants.ENGINE_ID) =
        faceController.retryFailedFaces(engineId = engineId)

    fun toggleFaceFinding(
        onNeedsModelDownload: (rescanAll: Boolean) -> Unit,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) =
        faceController.toggleFaceFinding(onNeedsModelDownload = onNeedsModelDownload, engineId = engineId)

    fun setFaceIndexingFolders(allFolders: Boolean, folders: Set<String>) =
        faceController.setFaceIndexingFolders(allFolders = allFolders, folders = folders)

    fun stopFaceFinding(engineId: String = YoloFaceConstants.ENGINE_ID) =
        faceController.stopFaceFinding(engineId = engineId)

    fun clearAndRescanFaces(
        onNeedsModelDownload: () -> Unit,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) =
        faceController.clearAndRescanFaces(onNeedsModelDownload = onNeedsModelDownload, engineId = engineId)

    fun startModelDownload(
        force: Boolean = false,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) =
        faceController.startModelDownload(force = force, engineId = engineId)

    fun cancelModelDownload(engineId: String = YoloFaceConstants.ENGINE_ID) =
        faceController.cancelModelDownload(engineId = engineId)

    fun deleteFaceModels(engineId: String = YoloFaceConstants.ENGINE_ID) =
        faceController.deleteFaceModels(engineId = engineId)

    fun runFaceClustering(
        threshold: Float,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        force: Boolean = true
    ) =
        faceController.runFaceClustering(threshold = threshold, engineId = engineId, force = force)

    fun resetFaceClusters(engineId: String = YoloFaceConstants.ENGINE_ID) =
        faceController.resetFaceClusters(engineId = engineId)

    fun updateDetectionConfidence(confidence: Float, engineId: String = YoloFaceConstants.ENGINE_ID) =
        faceController.updateDetectionConfidence(confidence = confidence, engineId = engineId)

    fun updateMinGroupFaces(minFaces: Int, engineId: String = YoloFaceConstants.ENGINE_ID) =
        faceController.updateMinGroupFaces(minFaces = minFaces, engineId = engineId)

    fun updateClusterDistance(distance: Float, engineId: String = YoloFaceConstants.ENGINE_ID) =
        faceController.updateClusterDistance(distance = distance, engineId = engineId)

    // --- AI Vision & Local VLM Actions ---

    fun setAiIndexingFolders(allFolders: Boolean, folders: Set<String>) =
        aiVisionController.setAiIndexingFolders(allFolders = allFolders, folders = folders)

    fun selectAiProvider(providerId: String) =
        aiVisionController.selectAiProvider(providerId = providerId)

    fun downloadLocalVlmForVision(
        model: com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel = com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel.LFM2_5_VL_450M
    ) =
        aiVisionController.downloadLocalVlmForVision(model = model)

    fun cancelLocalVlmDownloadForVision() =
        aiVisionController.cancelLocalVlmDownloadForVision()

    fun toggleAiIndexing() =
        aiVisionController.toggleAiIndexing()

    fun stopAiIndexing() =
        aiVisionController.stopAiIndexing()

    fun clearAndReindexAi() =
        aiVisionController.clearAndReindexAi()

    fun retryFailedAi() =
        aiVisionController.retryFailedAi()

    fun dismissAiError(clearFailed: Boolean = true) =
        aiVisionController.dismissAiError(clearFailed = clearFailed)

    fun clearAiCache() =
        aiVisionController.clearAiCache()

    // --- Semantic Search Actions ---

    fun setSemanticModelProfile(profile: SemanticModelProfile) =
        semanticController.setSemanticModelProfile(profile = profile)

    fun setSemanticIndexingFolders(allFolders: Boolean, folders: Set<String>) =
        semanticController.setSemanticIndexingFolders(allFolders = allFolders, folders = folders)

    fun downloadSemanticModel(force: Boolean = false) =
        semanticController.downloadSemanticModel(force = force)

    fun stopSemanticModelDownload() =
        semanticController.stopSemanticModelDownload()

    fun toggleSemanticIndexing() =
        semanticController.toggleSemanticIndexing()

    fun stopSemanticIndexing() =
        semanticController.stopSemanticIndexing()

    fun clearAndReindexSemantic() =
        semanticController.clearAndReindexSemantic()

    fun clearSemanticEmbeddings() =
        semanticController.clearSemanticEmbeddings()

    fun deleteSemanticModel() =
        semanticController.deleteSemanticModel()
}

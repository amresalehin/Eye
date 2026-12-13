package com.amresalehin.emregallery.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emregallery.IndexingForegroundService
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.BuffaloLFaceEngineFactory
import com.amresalehin.emregallery.face.EnteFaceClusteringStrategy
import com.amresalehin.emregallery.face.EnteFaceConstants
import com.amresalehin.emregallery.face.EnteFaceEngineFactory
import com.amresalehin.emregallery.face.EnteFaceModelManager
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceEngineRegistry
import com.amresalehin.emregallery.face.FaceIndexingRepository
import com.amresalehin.emregallery.face.FaceStoreEvents
import com.amresalehin.emregallery.face.StageProgress
import com.amresalehin.emregallery.face.StageState
import com.amresalehin.emregallery.face.FaceProcessingCoordinator
import com.amresalehin.emregallery.face.FaceProcessingOperation
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.ai.AiIndexingSettings
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import com.amresalehin.emregallery.face.FaceRecognitionSettings
import com.amresalehin.emregallery.ocr.TesseractOcr
import com.amresalehin.emregallery.ocr.OcrIndexingSettings
import com.amresalehin.emregallery.knowledge.KnowledgeGraphStore
import com.amresalehin.emregallery.knowledge.KnowledgeIndexingSettings
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.semantic.SemanticModelManager
import com.amresalehin.emregallery.semantic.SemanticModelProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class IndexingStatusViewModel(application: Application) : AndroidViewModel(application) {

    private companion object {
        const val MANUAL_CLUSTERING_STRATEGY_VERSION = 1
    }

    private val context: Context get() = getApplication()
    private val faceStore get() = FaceClusterStore.getInstance(context.applicationContext)
    private val aiStore get() = AiMetadataStore.getInstance(context.applicationContext)
    private val semanticStore get() = SemanticEmbeddingStore.getInstance(context.applicationContext)
    private val knowledgeStore get() = MediaKnowledgeStore.getInstance(context.applicationContext)
    private val kgStore get() = KnowledgeGraphStore.getInstance(context.applicationContext)
    private val aiPrefs = AiPreferencesManager(context.applicationContext)

    private val _uiState = MutableStateFlow(buildInitialUiState(application.applicationContext))

    private fun buildInitialUiState(appContext: Context): IndexingStatusUiState {
        val cached = IndexingStatusCountsCache.load(appContext)
        val semanticProfile = SemanticIndexingSettings.getSelectedProfile(appContext)
        return IndexingStatusUiState(
            totalPhotos = cached?.totalPhotos ?: 0,
            countsReady = cached != null,
            ocr = OcrState(
                processed = cached?.ocrProcessed ?: 0,
                cachedCount = cached?.ocrCached ?: 0,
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
            knowledge = KnowledgeIndexingState(
                processed = cached?.knowledgeMultimodal ?: 0,
                multimodalCount = cached?.knowledgeMultimodal ?: 0,
                claimCount = cached?.knowledgeClaims ?: 0,
                evidenceCount = cached?.knowledgeEvidence ?: 0,
                failedCount = cached?.knowledgeFailed ?: 0,
                isAllFolders = KnowledgeIndexingSettings.isIndexAllFolders(appContext),
                selectedFolders = KnowledgeIndexingSettings.getSelectedFolders(appContext),
                scopedTotalMedia = cached?.knowledgeScopedTotal ?: 0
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
            enteFaceFinding = FaceFindingState(
                processed = cached?.enteProcessed ?: 0,
                successfulCount = cached?.enteWithFaces ?: 0,
                totalDetected = cached?.enteDetected ?: 0,
                failedCount = cached?.enteFailedCount ?: 0,
                detectionConfidence = FaceRecognitionSettings.detectionConfidence(appContext, EnteFaceConstants.ENGINE_ID),
                isAllFolders = FaceRecognitionSettings.isIndexAllFolders(appContext),
                selectedFolders = FaceRecognitionSettings.getSelectedFolders(appContext),
                scopedTotalPhotos = cached?.faceScopedTotal ?: 0
            ),
            enteClustering = FaceClusteringState(
                minGroupFaces = FaceRecognitionSettings.minGroupFaces(appContext, EnteFaceConstants.ENGINE_ID),
                clusterDistance = FaceRecognitionSettings.recognitionDistance(appContext, EnteFaceConstants.ENGINE_ID)
            ),
            location = LocationIndexingState(
                processed = cached?.locProcessed ?: 0,
                locatedCount = cached?.locLocated ?: 0
            )
        )
    }
    val uiState: StateFlow<IndexingStatusUiState> = _uiState.asStateFlow()

    private var currentAllMedia: List<MediaItem> = emptyList()
    private var currentPhotos: List<MediaItem> = emptyList()
    private var currentPhotoUris: List<String> = emptyList()
    private var currentOcrLanguages: Set<String> = emptySet()
    private var currentMlKitLanguages: Set<String> = setOf("latin")
    private var currentPpOcrScriptPacks: Set<String> = setOf("en")
    private var currentOcrModel: String = "fast"
    private var currentOcrEngine: String = "tesseract"

    var rescanAllRequested: Boolean = false
        private set

    private var ocrStartTimeMillis: Long = 0L
    private var ocrStartProcessed: Int = 0
    private var faceStartTimeMillis: Long = 0L
    private var faceStartProcessed: Int = 0
    private var enteFaceStartTimeMillis: Long = 0L
    private var enteFaceStartProcessed: Int = 0
    private var locationStartTimeMillis: Long = 0L
    private var locationStartProcessed: Int = 0
    private var aiStartTimeMillis: Long = 0L
    private var aiStartProcessed: Int = 0
    private var knowledgeStartTimeMillis: Long = 0L
    private var knowledgeStartProcessed: Int = 0
    private val optimisticGuardUntilByTask = java.util.concurrent.ConcurrentHashMap<String, Long>()

    init {
        updateEngineState()
        startServiceMonitoring()
        viewModelScope.launch {
            com.amresalehin.emregallery.backup.BackupRestoreEvents.restoreCompleted.collect {
                updateEngineState()
                refreshCounts()
            }
        }
        viewModelScope.launch {
            aiPrefs.aiConfig.collect { cfg ->
                val kgCfg = KnowledgeIndexingSettings.resolveKnowledgeAiConfig(context)
                _uiState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            hasApiKey = cfg.isConfigured,
                            modelId = cfg.modelId,
                            endpointLabel = cfg.endpointHost,
                            selectedProviderId = cfg.providerId
                        ),
                        knowledge = state.knowledge.copy(
                            hasAiProvider = kgCfg.enabled && kgCfg.isConfigured,
                            modelId = kgCfg.modelId,
                            selectedProviderId = kgCfg.providerId
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                aiPrefs.providers,
                com.amresalehin.emregallery.ocr.OcrSyncEvents.modelInventoryVersion,
                com.amresalehin.emregallery.data.StorageSyncEvents.modelInventoryVersion
            ) { providers, _, _ -> providers }.collect { providers ->
                val (installedIds, localProfiles) = withContext(Dispatchers.IO) {
                    val ids = com.amresalehin.emregallery.ocr.vlm.DeepReadModel.GENERAL_VISION_PRIORITY
                        .filter { com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager.isModelInstalled(context, it) }
                        .mapTo(HashSet()) { it.id }
                    val locals = com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.installedVisionProviderProfiles(context)
                    ids to locals
                }
                val remoteConfigured = providers.filter {
                    it.isConfigured && !com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl)
                }
                val configured = (localProfiles + remoteConfigured).distinctBy { it.id }
                val kgCfg = KnowledgeIndexingSettings.resolveKnowledgeAiConfig(context)
                _uiState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            configuredProviders = configured,
                            providersLoaded = true,
                            installedLocalVlmIds = installedIds
                        ),
                        knowledge = state.knowledge.copy(
                            configuredProviders = configured,
                            providersLoaded = true,
                            installedLocalVlmIds = installedIds,
                            hasAiProvider = kgCfg.enabled && kgCfg.isConfigured,
                            modelId = kgCfg.modelId,
                            selectedProviderId = kgCfg.providerId
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            var first = true
            com.amresalehin.emregallery.ocr.OcrSyncEvents.dataVersion.collect {
                if (first) {
                    first = false
                    return@collect
                }
                if (!_uiState.value.ocr.isRunning) {
                    refreshOcrCountsOnly()
                }
            }
        }
        viewModelScope.launch {
            var first = true
            com.amresalehin.emregallery.ocr.OcrSyncEvents.selectedDeepReadModelId.collect {
                if (first) {
                    first = false
                    return@collect
                }
                refreshOcrCountsOnly()
            }
        }
        viewModelScope.launch {
            var first = true
            com.amresalehin.emregallery.ocr.OcrSyncEvents.folderScopeVersion.collect {
                if (first) {
                    first = false
                    return@collect
                }
                refreshOcrCountsOnly()
            }
        }
        viewModelScope.launch {
            var first = true
            com.amresalehin.emregallery.ocr.OcrSyncEvents.modelInventoryVersion.collect {
                if (first) {
                    first = false
                    return@collect
                }
                refreshOcrCountsOnly()
            }
        }
        viewModelScope.launch {
            var first = true
            com.amresalehin.emregallery.data.StorageSyncEvents.modelInventoryVersion.collect {
                if (first) {
                    first = false
                    return@collect
                }
                updateEngineState()
                refreshCounts()
            }
        }
    }

    private var ocrCountsJob: kotlinx.coroutines.Job? = null

    /**
     * Synchronously aligns UI state with current navigation/OCR prefs and live foreground service
     * task snapshots so re-opening IndexingStatusScreen never flashes stale values on Frame 0.
     */
    fun syncImmediateSnapshot(
        media: List<MediaItem>,
        ocrEngine: String,
        ocrModel: String,
        mlKitLanguages: Set<String>,
        ppOcrScriptPacks: Set<String>
    ) {
        val photosCount = media.count { !it.isVideo }
        val snapshots = IndexingForegroundService.taskStates.value
        _uiState.update { state ->
            val ocrSnap = snapshots[IndexingForegroundService.TASK_OCR]
            val aiSnap = snapshots[IndexingForegroundService.TASK_AI]
            val semanticSnap = snapshots[IndexingForegroundService.TASK_SEMANTIC]
            val semanticModelSnap = snapshots[IndexingForegroundService.TASK_SEMANTIC_MODEL]
            val faceSnap = snapshots[IndexingForegroundService.TASK_FACE]
            val kgSnap = snapshots[IndexingForegroundService.TASK_KNOWLEDGE]
            val locSnap = snapshots[IndexingForegroundService.TASK_LOCATION]
            val modelSnap = snapshots[IndexingForegroundService.TASK_MODEL]
            state.copy(
                totalPhotos = photosCount,
                ocr = state.ocr.copy(
                    engine = ocrEngine,
                    model = ocrModel,
                    mlKitLanguages = mlKitLanguages,
                    ppOcrScriptPacks = ppOcrScriptPacks,
                    isRunning = ocrSnap?.running ?: state.ocr.isRunning,
                    isPaused = if (ocrSnap?.running == true) ocrSnap.paused else false,
                    processed = if (ocrSnap != null && ocrSnap.total > 0) ocrSnap.processed else state.ocr.processed,
                    error = ocrSnap?.error
                ),
                ai = state.ai.copy(
                    isRunning = aiSnap?.running ?: state.ai.isRunning,
                    isPaused = if (aiSnap?.running == true) aiSnap.paused else false,
                    processed = if (aiSnap != null && aiSnap.total > 0) aiSnap.processed else state.ai.processed
                ),
                semantic = state.semantic.copy(
                    isRunning = semanticSnap?.running ?: state.semantic.isRunning,
                    isPaused = if (semanticSnap?.running == true) semanticSnap.paused else false,
                    isDownloadingModel = semanticModelSnap?.running ?: state.semantic.isDownloadingModel,
                    processed = if (semanticSnap != null && semanticSnap.total > 0) semanticSnap.processed else state.semantic.processed
                ),
                knowledge = state.knowledge.copy(
                    isRunning = kgSnap?.running ?: state.knowledge.isRunning,
                    isPaused = if (kgSnap?.running == true) kgSnap.paused else false,
                    processed = if (kgSnap != null && kgSnap.total > 0) kgSnap.processed else state.knowledge.processed,
                    failedCount = if (kgSnap != null && kgSnap.failed >= 0) kgSnap.failed else state.knowledge.failedCount,
                    currentStage = if (kgSnap?.running == true) kgSnap.stage else ""
                ),
                faceFinding = if (faceSnap != null && faceSnap.engineId != EnteFaceConstants.ENGINE_ID) {
                    state.faceFinding.copy(
                        isRunning = faceSnap.running,
                        isPaused = if (faceSnap.running) faceSnap.paused else false,
                        processed = if (faceSnap.total > 0) faceSnap.processed else state.faceFinding.processed,
                        scopedTotalPhotos = if (faceSnap.total > 0) faceSnap.total else state.faceFinding.scopedTotalPhotos
                    )
                } else state.faceFinding,
                enteFaceFinding = if (faceSnap != null && faceSnap.engineId == EnteFaceConstants.ENGINE_ID) {
                    state.enteFaceFinding.copy(
                        isRunning = faceSnap.running,
                        isPaused = if (faceSnap.running) faceSnap.paused else false,
                        processed = if (faceSnap.total > 0) faceSnap.processed else state.enteFaceFinding.processed,
                        scopedTotalPhotos = if (faceSnap.total > 0) faceSnap.total else state.enteFaceFinding.scopedTotalPhotos
                    )
                } else state.enteFaceFinding,
                location = if (locSnap != null) {
                    state.location.copy(
                        isRunning = locSnap.running,
                        isPaused = if (locSnap.running) locSnap.paused else false,
                        processed = if (locSnap.total > 0) locSnap.processed else state.location.processed,
                        locatedCount = if (locSnap.located >= 0) locSnap.located else state.location.locatedCount
                    )
                } else state.location,
                modelDownload = if (modelSnap != null && modelSnap.engineId != EnteFaceConstants.ENGINE_ID) {
                    state.modelDownload.copy(
                        isDownloading = modelSnap.running,
                        isPaused = if (modelSnap.running) modelSnap.paused else false,
                        stage = modelSnap.stage,
                        bytesReceived = modelSnap.bytes,
                        totalBytes = modelSnap.bytesTotal
                    )
                } else state.modelDownload,
                enteModelDownload = if (modelSnap != null && modelSnap.engineId == EnteFaceConstants.ENGINE_ID) {
                    state.enteModelDownload.copy(
                        isDownloading = modelSnap.running,
                        isPaused = if (modelSnap.running) modelSnap.paused else false,
                        stage = modelSnap.stage,
                        bytesReceived = modelSnap.bytes,
                        totalBytes = modelSnap.bytesTotal
                    )
                } else state.enteModelDownload
            )
        }
    }

    fun setMedia(
        media: List<MediaItem>,
        ocrLanguages: Set<String>,
        ocrModel: String = "fast",
        ocrEngine: String = "tesseract",
        mlKitLanguages: Set<String> = setOf("latin"),
        ppOcrScriptPacks: Set<String> = setOf("en")
    ) {
        val visibleMedia = media.filterNot { it.isTrashed }
        val photos = visibleMedia.filterNot { it.isVideo }
        val uris = photos.map { it.uri }
        val mediaUnchanged = currentPhotoUris == uris && currentAllMedia.size == visibleMedia.size && _uiState.value.countsReady
        currentAllMedia = visibleMedia
        currentPhotos = photos
        currentPhotoUris = uris
        currentOcrLanguages = ocrLanguages
        currentMlKitLanguages = mlKitLanguages
        currentPpOcrScriptPacks = ppOcrScriptPacks
        currentOcrModel = ocrModel
        currentOcrEngine = ocrEngine

        val ocrAllFolders = OcrIndexingSettings.isIndexAllFolders(context)
        val ocrSelectedFolders = OcrIndexingSettings.getSelectedFolders(context)
        val ocrCandidateMedia = if (OcrIndexingSettings.isVideoOcrEnabled(context)) {
            visibleMedia.ifEmpty { photos }
        } else {
            photos
        }
        val scopedOcrPhotos = OcrIndexingSettings.filterMediaForOcrIndexing(context, ocrCandidateMedia) { it.relativePath }
        val semanticProfile = SemanticIndexingSettings.getSelectedProfile(context)
        val semanticAllFolders = SemanticIndexingSettings.isIndexAllFolders(context)
        val semanticSelectedFolders = SemanticIndexingSettings.getSelectedFolders(context)
        val scopedSemanticMedia = SemanticIndexingSettings.filterMediaForSemanticIndexing(context, visibleMedia) { it.relativePath }
        _uiState.update {
            it.copy(
                totalPhotos = photos.size,
                ocr = it.ocr.copy(
                    model = ocrModel,
                    engine = ocrEngine,
                    mlKitLanguages = mlKitLanguages,
                    ppOcrScriptPacks = ppOcrScriptPacks,
                    isAllFolders = ocrAllFolders,
                    selectedFolders = ocrSelectedFolders,
                    scopedTotalPhotos = scopedOcrPhotos.size
                ),
                semantic = it.semantic.copy(
                    isAllFolders = semanticAllFolders,
                    selectedFolders = semanticSelectedFolders,
                    scopedTotalPhotos = scopedSemanticMedia.size,
                    selectedProfile = semanticProfile
                )
            )
        }
        if (mediaUnchanged) {
            refreshOcrCountsOnly()
        } else {
            refreshCounts()
        }
    }

    /**
     * Lightweight OCR-only count refresh (<2ms) so engine/model/language/folder changes
     * and live OCR updates never re-query Face, Map, AI Vision, Semantic, or Knowledge stores.
     */
    fun refreshOcrCountsOnly() {
        ocrCountsJob?.cancel()
        ocrCountsJob = viewModelScope.launch {
            val photos = currentPhotos
            val ocrAllFolders = OcrIndexingSettings.isIndexAllFolders(context)
            val ocrSelectedFolders = OcrIndexingSettings.getSelectedFolders(context)
            val ocrCandidateMedia = if (OcrIndexingSettings.isVideoOcrEnabled(context)) {
                currentAllMedia.ifEmpty { photos }
            } else {
                photos
            }
            val ocrPhotos = OcrIndexingSettings.filterMediaForOcrIndexing(context, ocrCandidateMedia) { it.relativePath }
            val (processedForSelection, cachedTotal) = withContext(Dispatchers.IO) {
                val partition = com.amresalehin.emregallery.ocr.OcrBackgroundWorker.resolvePartition(
                    engineId = currentOcrEngine,
                    tesseractModelId = currentOcrModel,
                    tesseractLanguages = currentOcrLanguages,
                    mlKitLanguages = currentMlKitLanguages,
                    ppOcrPacks = currentPpOcrScriptPacks,
                    deepReadModelId = com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager.getSelectedModel(context).id
                )
                val selectionSet = TesseractOcr.cachedUriSetForSelection(
                    context, partition.engineId, partition.codes, partition.modelId
                )
                val processed = if (selectionSet != null) {
                    ocrPhotos.count { it.uri in selectionSet }
                } else {
                    ocrPhotos.count {
                        TesseractOcr.hasCachedResultsForSelection(
                            context, android.net.Uri.parse(it.uri), partition.engineId, partition.codes, partition.modelId
                        )
                    }
                }
                processed to TesseractOcr.cachedResultCount(context)
            }
            _uiState.update { state ->
                state.copy(
                    ocr = state.ocr.copy(
                        processed = if (state.ocr.isRunning) state.ocr.processed else processedForSelection,
                        cachedCount = cachedTotal,
                        isAllFolders = ocrAllFolders,
                        selectedFolders = ocrSelectedFolders,
                        scopedTotalPhotos = ocrPhotos.size
                    )
                )
            }
        }
    }

    fun setOcrModel(modelId: String) {
        currentOcrModel = modelId
        _uiState.update { it.copy(ocr = it.ocr.copy(model = modelId, error = null)) }
        refreshOcrCountsOnly()
    }

    fun setOcrEngine(engineId: String) {
        currentOcrEngine = engineId
        _uiState.update { it.copy(ocr = it.ocr.copy(engine = engineId, error = null)) }
        refreshOcrCountsOnly()
    }

    fun setMlKitLanguages(languages: Set<String>) {
        currentMlKitLanguages = languages
        _uiState.update { it.copy(ocr = it.ocr.copy(mlKitLanguages = languages, error = null)) }
        refreshOcrCountsOnly()
    }

    fun setPpOcrScriptPacks(packs: Set<String>) {
        currentPpOcrScriptPacks = packs
        _uiState.update { it.copy(ocr = it.ocr.copy(ppOcrScriptPacks = packs, error = null)) }
        refreshOcrCountsOnly()
    }

    fun setOcrIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        if (_uiState.value.ocr.isRunning) return
        OcrIndexingSettings.setIndexAllFolders(context, allFolders)
        OcrIndexingSettings.setSelectedFolders(context, folders)
        refreshOcrCountsOnly()
    }

    fun updateEngineState() {
        val (buffaloName, buffaloFailure) = FaceIndexingRepository.queryEngineInfo(context, BuffaloLFaceEngineFactory)
        val (_, enteFailure) = FaceIndexingRepository.queryEngineInfo(context, EnteFaceEngineFactory)
        val buffaloInstalled = BuffaloLFaceEngine.isModelInstalled(context)
        val enteInstalled = EnteFaceModelManager.isInstalled(context)

        _uiState.update { state ->
            state.copy(
                engine = EngineState(
                    isBuffaloLInstalled = buffaloInstalled,
                    isEnteInstalled = enteInstalled,
                    activeEngineName = buffaloName,
                    activeEngineId = FaceEngineRegistry.activeId,
                    primaryModelFailure = buffaloFailure,
                    enteModelFailure = enteFailure
                )
            )
        }
    }

    fun refreshCounts() {
        updateEngineState()
        viewModelScope.launch {
            val photos = currentPhotos
            val ocrIsAllFolders = OcrIndexingSettings.isIndexAllFolders(context)
            val ocrSelectedFolders = OcrIndexingSettings.getSelectedFolders(context)
            val ocrCandidateMedia = if (OcrIndexingSettings.isVideoOcrEnabled(context)) {
                currentAllMedia.ifEmpty { photos }
            } else {
                photos
            }
            val ocrPhotos = OcrIndexingSettings.filterMediaForOcrIndexing(context, ocrCandidateMedia) { it.relativePath }
            val isAll = FaceRecognitionSettings.isIndexAllFolders(context)
            val selectedFolders = FaceRecognitionSettings.getSelectedFolders(context)
            val faceCandidateMedia = if (FaceRecognitionSettings.isVideoRecognitionEnabled(context)) {
                currentAllMedia.ifEmpty { photos }
            } else {
                photos
            }
            val facePhotos = FaceRecognitionSettings.filterMediaForFaceIndexing(context, faceCandidateMedia) { it.relativePath }
            val facePhotoUris = facePhotos.map { it.uri }

            val aiIsAllFolders = AiIndexingSettings.isIndexAllFolders(context)
            val aiSelectedFolders = AiIndexingSettings.getSelectedFolders(context)
            val aiPhotos = AiIndexingSettings.filterMediaForAiIndexing(context, photos) { it.relativePath }
            val aiPhotoUris = aiPhotos.map { it.uri }

            val semanticProfile = SemanticIndexingSettings.getSelectedProfile(context)
            val semanticIsAllFolders = SemanticIndexingSettings.isIndexAllFolders(context)
            val semanticSelectedFolders = SemanticIndexingSettings.getSelectedFolders(context)
            val semanticMedia = SemanticIndexingSettings.filterMediaForSemanticIndexing(context, currentAllMedia.ifEmpty { photos }) { it.relativePath }

            val kgIsAllFolders = KnowledgeIndexingSettings.isIndexAllFolders(context)
            val kgSelectedFolders = KnowledgeIndexingSettings.getSelectedFolders(context)
            val kgMedia = KnowledgeIndexingSettings.filterMediaForKnowledgeIndexing(context, currentAllMedia.ifEmpty { photos }) { it.relativePath }
            val kgMediaUris = kgMedia.map { it.uri }

            val result = withContext(Dispatchers.IO) {
                coroutineScope {
                    val ocrDeferred = async {
                        val partition = com.amresalehin.emregallery.ocr.OcrBackgroundWorker.resolvePartition(
                            engineId = currentOcrEngine,
                            tesseractModelId = currentOcrModel,
                            tesseractLanguages = currentOcrLanguages,
                            mlKitLanguages = currentMlKitLanguages,
                            ppOcrPacks = currentPpOcrScriptPacks,
                            deepReadModelId = com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager.getSelectedModel(context).id
                        )
                        val selectionSet = TesseractOcr.cachedUriSetForSelection(
                            context, partition.engineId, partition.codes, partition.modelId
                        )
                        val processedForSelection = if (selectionSet != null) {
                            ocrPhotos.count { it.uri in selectionSet }
                        } else {
                            ocrPhotos.count {
                                TesseractOcr.hasCachedResultsForSelection(
                                    context, android.net.Uri.parse(it.uri), partition.engineId, partition.codes, partition.modelId
                                )
                            }
                        }
                        processedForSelection to TesseractOcr.cachedResultCount(context)
                    }
                    val buffaloDeferred = async {
                        faceStore.getEngineIndexingSnapshot(facePhotoUris, BuffaloLFaceEngine.ENGINE_ID) to
                            faceStore.summaries(BuffaloLFaceEngine.ENGINE_ID)
                    }
                    val enteDeferred = async {
                        faceStore.getEngineIndexingSnapshot(facePhotoUris, EnteFaceConstants.ENGINE_ID) to
                            faceStore.summaries(EnteFaceConstants.ENGINE_ID)
                    }
                    val locDeferred = async {
                        val locCache = com.amresalehin.emregallery.data.PhotoMapLocationCache.getInstance(context.applicationContext)
                        val locMap = locCache.loadAll()
                        photos.count { locMap.containsKey(it.uri) } to locMap.values.count { it.point != null }
                    }
                    val aiDeferred = async {
                        Triple(
                            aiStore.getCompletedCount(aiPhotoUris),
                            aiStore.getFailedItems(aiPhotoUris),
                            aiPrefs.currentConfig()
                        )
                    }
                    val semanticDeferred = async {
                        val isInstalled = SemanticModelManager.isInstalled(context, semanticProfile)
                        val knowledgeUris = knowledgeStore.getIndexedHashes(semanticProfile.knowledgeModelId).keys
                        val clipUris = semanticStore.getIndexedUris(semanticProfile.visionModelId)
                        val failedClipUris = semanticStore.getFailedUris(semanticProfile.visionModelId)
                        val knowledgeModelInstalled = SemanticModelManager.isKnowledgeModelInstalled(context, semanticProfile)
                        val count = semanticMedia.count { item ->
                            val hasKnowledge = !knowledgeModelInstalled || item.uri in knowledgeUris
                            val hasVisual = item.isVideo || item.uri in clipUris || item.uri in failedClipUris
                            hasKnowledge && hasVisual
                        }
                        count to isInstalled
                    }
                    val kgConfigDeferred = async {
                        KnowledgeIndexingSettings.resolveKnowledgeAiConfig(context)
                    }
                    val kgDeferred = async {
                        val kgConfig = kgConfigDeferred.await()
                        val eligible = if (
                            com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(kgConfig.baseUrl)
                        ) {
                            kgMedia.filterNot { it.isVideo }
                        } else {
                            kgMedia
                        }
                        val eligibleUris = eligible.map { it.uri }
                        val multimodal = kgStore.getMultimodalExtractedCount(eligibleUris)
                        val failed = kgStore.getFailedItems(eligibleUris).size
                        val summary = kgStore.getSummary()
                        Pair(kgConfig, listOf(multimodal, multimodal, eligible.size, summary.claimCount, summary.evidenceCount, failed))
                    }

                    val (oCount, oFiles) = ocrDeferred.await()
                    val (buffaloSnap, bSummaries) = buffaloDeferred.await()
                    val (enteSnap, eSummaries) = enteDeferred.await()
                    val (lProcessed, lLocated) = locDeferred.await()
                    val (aiProcessed, aiFailedItems, aiConfig) = aiDeferred.await()
                    val (semanticProcessed, semanticInstalled) = semanticDeferred.await()
                    val (kgConfig, kgStats) = kgDeferred.await()
                    val kgMultimodalEligible = kgStats[2]

                    FullCountsResult(
                        oCount, oFiles,
                        buffaloSnap.indexedCount, buffaloSnap.mediaWithFacesCount, buffaloSnap.totalFacesCount,
                        buffaloSnap.failedCount, bSummaries, buffaloSnap.failedMedia,
                        enteSnap.indexedCount, enteSnap.mediaWithFacesCount, enteSnap.totalFacesCount,
                        enteSnap.failedCount, eSummaries, enteSnap.failedMedia,
                        lProcessed, lLocated,
                        aiProcessed, aiFailedItems.size, aiFailedItems,
                        aiConfig.isConfigured, aiConfig.modelId, aiConfig.endpointHost,
                        semanticProcessed, semanticInstalled,
                        kgStats[0], kgStats[1], kgMultimodalEligible, kgStats[3], kgStats[4], kgStats[5],
                        kgConfig.enabled && kgConfig.isConfigured, kgConfig.modelId, kgConfig.providerId
                    )
                }
            }

            _uiState.update { state ->
                val totalPhotos = photos.size
                val scopedFaceTotal = facePhotos.size
                state.copy(
                    countsReady = true,
                    totalPhotos = totalPhotos,
                    ocr = state.ocr.copy(
                        processed = if (state.ocr.isRunning) state.ocr.processed else result.ocrProcessed.coerceIn(0, ocrPhotos.size),
                        cachedCount = result.ocrCached,
                        isAllFolders = ocrIsAllFolders,
                        selectedFolders = ocrSelectedFolders,
                        scopedTotalPhotos = ocrPhotos.size
                    ),
                    ai = state.ai.copy(
                        processed = if (state.ai.isRunning) state.ai.processed else result.aiProcessed.coerceIn(0, aiPhotos.size),
                        failedCount = result.aiFailedCount,
                        failedItems = result.aiFailedItems,
                        hasApiKey = result.aiConfigured,
                        modelId = result.aiModelId,
                        endpointLabel = result.aiEndpointLabel,
                        isAllFolders = aiIsAllFolders,
                        selectedFolders = aiSelectedFolders,
                        scopedTotalPhotos = aiPhotos.size
                    ),
                    semantic = state.semantic.copy(
                        processed = if (state.semantic.isRunning) state.semantic.processed else result.semanticProcessed.coerceIn(0, semanticMedia.size),
                        isModelInstalled = result.semanticInstalled,
                        isAllFolders = semanticIsAllFolders,
                        selectedFolders = semanticSelectedFolders,
                        scopedTotalPhotos = semanticMedia.size,
                        selectedProfile = semanticProfile
                    ),
                    knowledge = state.knowledge.copy(
                        processed = if (state.knowledge.isRunning) state.knowledge.processed else result.knowledgeMultimodal.coerceIn(0, result.knowledgeMultimodalEligible),
                        multimodalCount = result.knowledgeMultimodal.coerceIn(0, result.knowledgeMultimodalEligible),
                        multimodalEligibleTotal = result.knowledgeMultimodalEligible,
                        claimCount = result.knowledgeClaims,
                        evidenceCount = result.knowledgeEvidence,
                        failedCount = result.knowledgeFailed,
                        hasAiProvider = result.knowledgeAiConfigured,
                        modelId = result.knowledgeModelId,
                        selectedProviderId = result.knowledgeProviderId,
                        isAllFolders = kgIsAllFolders,
                        selectedFolders = kgSelectedFolders,
                        scopedTotalMedia = result.knowledgeMultimodalEligible
                    ),
                    faceFinding = state.faceFinding.copy(
                        processed = if (state.faceFinding.isRunning) state.faceFinding.processed else result.buffaloProcessed.coerceIn(0, scopedFaceTotal),
                        successfulCount = result.buffaloWithFaces.coerceIn(0, scopedFaceTotal),
                        totalDetected = result.buffaloDetected,
                        failedCount = result.buffaloFailures,
                        failedItems = result.buffaloFailedItems,
                        isAllFolders = isAll,
                        selectedFolders = selectedFolders,
                        scopedTotalPhotos = scopedFaceTotal
                    ),
                    clustering = state.clustering.copy(
                        summaries = result.buffaloSummaries
                    ),
                    enteFaceFinding = state.enteFaceFinding.copy(
                        processed = if (state.enteFaceFinding.isRunning) state.enteFaceFinding.processed else result.enteProcessed.coerceIn(0, scopedFaceTotal),
                        successfulCount = result.enteWithFaces.coerceIn(0, scopedFaceTotal),
                        totalDetected = result.enteDetected,
                        failedCount = result.enteFailures,
                        failedItems = result.enteFailedItems,
                        isAllFolders = isAll,
                        selectedFolders = selectedFolders,
                        scopedTotalPhotos = scopedFaceTotal
                    ),
                    enteClustering = state.enteClustering.copy(
                        summaries = result.enteSummaries
                    ),
                    location = state.location.copy(
                        processed = if (state.location.isRunning) state.location.processed else result.locProcessed.coerceIn(0, totalPhotos),
                        locatedCount = if (state.location.isRunning) state.location.locatedCount else result.locLocated
                    )
                )
            }

            val totalPhotos = photos.size
            val scopedFaceTotal = facePhotos.size
            IndexingStatusCountsCache.save(
                context,
                CachedIndexingCounts(
                    totalPhotos = totalPhotos,
                    ocrProcessed = result.ocrProcessed.coerceIn(0, ocrPhotos.size),
                    ocrCached = result.ocrCached,
                    ocrScopedTotal = ocrPhotos.size,
                    aiProcessed = result.aiProcessed.coerceIn(0, aiPhotos.size),
                    aiFailedCount = result.aiFailedCount,
                    aiScopedTotal = aiPhotos.size,
                    semanticProcessed = result.semanticProcessed.coerceIn(0, semanticMedia.size),
                    semanticScopedTotal = semanticMedia.size,
                    semanticInstalled = result.semanticInstalled,
                    buffaloProcessed = result.buffaloProcessed.coerceIn(0, scopedFaceTotal),
                    buffaloWithFaces = result.buffaloWithFaces.coerceIn(0, scopedFaceTotal),
                    buffaloDetected = result.buffaloDetected,
                    buffaloFailedCount = result.buffaloFailures,
                    faceScopedTotal = scopedFaceTotal,
                    enteProcessed = result.enteProcessed.coerceIn(0, scopedFaceTotal),
                    enteWithFaces = result.enteWithFaces.coerceIn(0, scopedFaceTotal),
                    enteDetected = result.enteDetected,
                    enteFailedCount = result.enteFailures,
                    locProcessed = result.locProcessed.coerceIn(0, totalPhotos),
                    locLocated = result.locLocated,
                    knowledgeProcessed = result.knowledgeMultimodal.coerceIn(0, result.knowledgeMultimodalEligible),
                    knowledgeMultimodal = result.knowledgeMultimodal.coerceIn(0, result.knowledgeMultimodalEligible),
                    knowledgeClaims = result.knowledgeClaims,
                    knowledgeEvidence = result.knowledgeEvidence,
                    knowledgeFailed = result.knowledgeFailed,
                    knowledgeScopedTotal = result.knowledgeMultimodalEligible
                )
            )
        }
    }

    private data class FullCountsResult(
        val ocrProcessed: Int,
        val ocrCached: Int,
        val buffaloProcessed: Int,
        val buffaloWithFaces: Int,
        val buffaloDetected: Int,
        val buffaloFailures: Int,
        val buffaloSummaries: List<com.amresalehin.emregallery.face.FaceClusterSummary>,
        val buffaloFailedItems: List<Pair<String, String>>,
        val enteProcessed: Int,
        val enteWithFaces: Int,
        val enteDetected: Int,
        val enteFailures: Int,
        val enteSummaries: List<com.amresalehin.emregallery.face.FaceClusterSummary>,
        val enteFailedItems: List<Pair<String, String>>,
        val locProcessed: Int,
        val locLocated: Int,
        val aiProcessed: Int,
        val aiFailedCount: Int,
        val aiFailedItems: List<Pair<String, String>>,
        val aiConfigured: Boolean,
        val aiModelId: String,
        val aiEndpointLabel: String,
        val semanticProcessed: Int,
        val semanticInstalled: Boolean,
        val knowledgeProcessed: Int,
        val knowledgeMultimodal: Int,
        val knowledgeMultimodalEligible: Int,
        val knowledgeClaims: Int,
        val knowledgeEvidence: Int,
        val knowledgeFailed: Int,
        val knowledgeAiConfigured: Boolean,
        val knowledgeModelId: String,
        val knowledgeProviderId: String
    )

    fun retryFailedFaces(engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        if (engineId == EnteFaceConstants.ENGINE_ID) {
            _uiState.update { it.copy(enteFaceFinding = it.enteFaceFinding.copy(isRunning = true, isPaused = false, error = null)) }
        } else {
            _uiState.update { it.copy(faceFinding = it.faceFinding.copy(isRunning = true, isPaused = false, error = null)) }
        }
        IndexingForegroundService.retryFailedFaces(context, engineId)
    }

    private fun startServiceMonitoring() {
        viewModelScope.launch {
            IndexingForegroundService.status(context)
            val prevRunningByTask = mutableMapOf<String, Boolean>()
            IndexingForegroundService.taskStates.collect { snapshots ->
                val now = System.currentTimeMillis()
                fun parseStage(stateStr: String, proc: Int, tot: Int): com.amresalehin.emregallery.face.StageProgress {
                    val s = runCatching { com.amresalehin.emregallery.face.StageState.valueOf(stateStr) }
                        .getOrDefault(com.amresalehin.emregallery.face.StageState.PENDING)
                    val pct = if (tot > 0) (proc * 100 / tot).coerceIn(0, 100) else if (s == com.amresalehin.emregallery.face.StageState.COMPLETED) 100 else 0
                    return com.amresalehin.emregallery.face.StageProgress(s, proc, tot, pct)
                }

                fun shouldApplySnapshot(taskKey: String, snap: com.amresalehin.emregallery.IndexingTaskSnapshot): Boolean {
                    val guarded = now < (optimisticGuardUntilByTask[taskKey] ?: 0L)
                    if (snap.running) return true
                    val explicitlyStopped = snap.error == "Cancelled" || prevRunningByTask[taskKey] == true
                    if (explicitlyStopped) {
                        optimisticGuardUntilByTask.remove(taskKey)
                        return true
                    }
                    return !guarded
                }

                var anyFinished = false
                _uiState.update { state ->
                    var newOcr = state.ocr
                    var newAi = state.ai
                    var newSemantic = state.semantic
                    var newKnowledge = state.knowledge
                    var newFace = state.faceFinding
                    var newEnteFace = state.enteFaceFinding
                    var newLocation = state.location
                    var newDownload = state.modelDownload
                    var newEnteDownload = state.enteModelDownload

                    snapshots[IndexingForegroundService.TASK_OCR]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_OCR, snap)) {
                            val ipm = if (snap.running && !snap.paused) calculateRate(snap.processed - ocrStartProcessed, ocrStartTimeMillis) else 0
                            newOcr = newOcr.copy(
                                isRunning = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                processed = if (snap.total > 0) snap.processed else newOcr.processed,
                                itemsPerMinute = ipm,
                                error = snap.error
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_OCR] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_OCR] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_AI]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_AI, snap)) {
                            val ipm = if (snap.running && !snap.paused) calculateRate(snap.processed - aiStartProcessed, aiStartTimeMillis) else 0
                            newAi = newAi.copy(
                                isRunning = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                processed = if (snap.total > 0) snap.processed else newAi.processed,
                                failedCount = if (snap.failed >= 0) snap.failed else newAi.failedCount,
                                currentItemName = if (snap.running) snap.currentItemName else "",
                                error = snap.error,
                                itemsPerMinute = ipm
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_AI] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_AI] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_FACE]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_FACE, snap)) {
                            val detStage = parseStage(snap.detectionState, snap.detectionProcessed, snap.detectionTotal)
                            val embStage = parseStage(snap.embeddingState, snap.embeddingProcessed, snap.embeddingTotal)
                            val cluStage = parseStage(snap.clusteringState, snap.clusteringProcessed, snap.clusteringTotal)
                            if (snap.engineId == EnteFaceConstants.ENGINE_ID) {
                                val ipm = if (snap.running && !snap.paused) calculateRate(snap.processed - enteFaceStartProcessed, enteFaceStartTimeMillis) else 0
                                newEnteFace = newEnteFace.copy(
                                    isRunning = snap.running,
                                    isPaused = if (snap.running) snap.paused else false,
                                    processed = if (snap.total > 0) snap.processed else newEnteFace.processed,
                                    scopedTotalPhotos = if (snap.total > 0) snap.total else newEnteFace.scopedTotalPhotos,
                                    successfulCount = if (snap.photosWithFaces >= 0) snap.photosWithFaces else newEnteFace.successfulCount,
                                    totalDetected = if (snap.faces >= 0) snap.faces else newEnteFace.totalDetected,
                                    failedCount = if (snap.failed >= 0) snap.failed else newEnteFace.failedCount,
                                    error = snap.error,
                                    itemsPerMinute = ipm,
                                    currentItemName = if (snap.running) snap.currentItemName else "",
                                    currentItemStatus = snap.currentItemStatus,
                                    groupingStatus = snap.groupingStatus,
                                    activeEngineId = snap.engineId,
                                    detectionStage = detStage,
                                    embeddingStage = embStage,
                                    clusteringStage = cluStage
                                )
                            } else {
                                val ipm = if (snap.running && !snap.paused) calculateRate(snap.processed - faceStartProcessed, faceStartTimeMillis) else 0
                                newFace = newFace.copy(
                                    isRunning = snap.running,
                                    isPaused = if (snap.running) snap.paused else false,
                                    processed = if (snap.total > 0) snap.processed else newFace.processed,
                                    scopedTotalPhotos = if (snap.total > 0) snap.total else newFace.scopedTotalPhotos,
                                    successfulCount = if (snap.photosWithFaces >= 0) snap.photosWithFaces else newFace.successfulCount,
                                    totalDetected = if (snap.faces >= 0) snap.faces else newFace.totalDetected,
                                    failedCount = if (snap.failed >= 0) snap.failed else newFace.failedCount,
                                    error = snap.error,
                                    itemsPerMinute = ipm,
                                    currentItemName = if (snap.running) snap.currentItemName else "",
                                    currentItemStatus = snap.currentItemStatus,
                                    groupingStatus = snap.groupingStatus,
                                    activeEngineId = snap.engineId,
                                    detectionStage = detStage,
                                    embeddingStage = embStage,
                                    clusteringStage = cluStage
                                )
                            }
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_FACE] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_FACE] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_MODEL]?.let { snap ->
                        if (snap.engineId == EnteFaceConstants.ENGINE_ID) {
                            newEnteDownload = newEnteDownload.copy(
                                isDownloading = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                stage = snap.stage,
                                bytesReceived = snap.bytes,
                                totalBytes = snap.bytesTotal,
                                speedBytesPerSec = snap.speed,
                                etaSeconds = snap.eta,
                                engineId = snap.engineId,
                                error = snap.error
                            )
                        } else {
                            newDownload = newDownload.copy(
                                isDownloading = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                stage = snap.stage,
                                bytesReceived = snap.bytes,
                                totalBytes = snap.bytesTotal,
                                speedBytesPerSec = snap.speed,
                                etaSeconds = snap.eta,
                                engineId = snap.engineId,
                                error = snap.error
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_MODEL] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_MODEL] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_LOCATION]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_LOCATION, snap)) {
                            val ipm = if (snap.running && !snap.paused) calculateRate(snap.processed - locationStartProcessed, locationStartTimeMillis) else 0
                            newLocation = newLocation.copy(
                                isRunning = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                processed = if (snap.total > 0) snap.processed else newLocation.processed,
                                locatedCount = if (snap.located >= 0) snap.located else newLocation.locatedCount,
                                itemsPerMinute = ipm
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_LOCATION] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_LOCATION] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_SEMANTIC]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_SEMANTIC, snap)) {
                            newSemantic = newSemantic.copy(
                                isRunning = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                processed = if (snap.total > 0) snap.processed else newSemantic.processed,
                                currentItemName = if (snap.running) snap.currentItemName else "",
                                error = snap.error
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_SEMANTIC] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_SEMANTIC] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_SEMANTIC_MODEL]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_SEMANTIC_MODEL, snap)) {
                            newSemantic = newSemantic.copy(
                                isDownloadingModel = snap.running,
                                downloadBytes = snap.bytes,
                                downloadTotalBytes = snap.bytesTotal,
                                error = if (snap.running) snap.error else (snap.error ?: newSemantic.error)
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_SEMANTIC_MODEL] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_SEMANTIC_MODEL] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_KNOWLEDGE]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_KNOWLEDGE, snap)) {
                            val ipm = if (snap.running && !snap.paused) calculateRate(snap.processed - knowledgeStartProcessed, knowledgeStartTimeMillis) else 0
                            newKnowledge = newKnowledge.copy(
                                isRunning = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                processed = if (snap.total > 0) snap.processed else newKnowledge.processed,
                                failedCount = if (snap.failed >= 0) snap.failed else newKnowledge.failedCount,
                                currentItemName = if (snap.running) snap.currentItemName else "",
                                currentStage = if (snap.running) snap.stage else "",
                                error = snap.error,
                                itemsPerMinute = ipm
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_KNOWLEDGE] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_KNOWLEDGE] = snap.running
                    }

                    state.copy(
                        ocr = newOcr,
                        ai = newAi,
                        semantic = newSemantic,
                        knowledge = newKnowledge,
                        faceFinding = newFace,
                        enteFaceFinding = newEnteFace,
                        location = newLocation,
                        modelDownload = newDownload,
                        enteModelDownload = newEnteDownload
                    )
                }

                if (anyFinished) {
                    refreshCounts()
                }
            }
        }
    }

    private fun calculateRate(items: Int, startTimeMillis: Long): Int {
        if (items <= 0 || startTimeMillis <= 0L) return 0
        val elapsedSec = (System.currentTimeMillis() - startTimeMillis) / 1000f
        if (elapsedSec < 3f) return 0
        return ((items / elapsedSec) * 60f).roundToInt()
    }

    // --- Face Finding Actions (Scoped by Engine) ---

    fun toggleFaceFinding(
        onNeedsModelDownload: (rescanAll: Boolean) -> Unit,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ) {
        val state = _uiState.value
        val faceCandidateMedia = if (FaceRecognitionSettings.isVideoRecognitionEnabled(context)) {
            currentAllMedia.ifEmpty { currentPhotos }
        } else {
            currentPhotos
        }
        if (faceCandidateMedia.isEmpty()) return

        val targetState = if (engineId == EnteFaceConstants.ENGINE_ID) state.enteFaceFinding else state.faceFinding
        val isInstalled = if (engineId == EnteFaceConstants.ENGINE_ID) state.engine.isEnteInstalled else state.engine.isBuffaloLInstalled

        if (targetState.isRunning) {
            val paused = !targetState.isPaused
            if (engineId == EnteFaceConstants.ENGINE_ID) {
                _uiState.update { it.copy(enteFaceFinding = it.enteFaceFinding.copy(isPaused = paused)) }
            } else {
                _uiState.update { it.copy(faceFinding = it.faceFinding.copy(isPaused = paused)) }
            }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_FACE) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_FACE)
            return
        }

        // Only prevent concurrent face/model tasks on the shared face store; OCR and AI Vision can run concurrently.
        if (state.modelDownload.isDownloading || state.enteModelDownload.isDownloading ||
            state.faceFinding.isRunning || state.enteFaceFinding.isRunning
        ) return

        val scopedFacePhotos = FaceRecognitionSettings.filterMediaForFaceIndexing(context, faceCandidateMedia) { it.relativePath }
        val effectiveFaceTotal = scopedFacePhotos.size

        if (targetState.processed >= effectiveFaceTotal && effectiveFaceTotal > 0) {
            val modelVersion = if (engineId == EnteFaceConstants.ENGINE_ID) EnteFaceConstants.MODEL_VERSION else BuffaloLFaceEngine.MODEL_VERSION
            val strategyVersion = if (engineId == EnteFaceConstants.ENGINE_ID) EnteFaceClusteringStrategy.strategyVersion else MANUAL_CLUSTERING_STRATEGY_VERSION
            if (faceStore.isGroupingRequired(engineId, modelVersion, strategyVersion)) {
                val dist = if (engineId == EnteFaceConstants.ENGINE_ID) state.enteClustering.clusterDistance else state.clustering.clusterDistance
                runFaceClustering(dist, engineId, force = true)
            } else {
                clearAndRescanFaces(onNeedsModelDownload = { onNeedsModelDownload(true) }, engineId = engineId)
            }
            return
        }

        if (!isInstalled) {
            rescanAllRequested = false
            onNeedsModelDownload(false)
            return
        }

        if (engineId == EnteFaceConstants.ENGINE_ID) {
            enteFaceStartTimeMillis = System.currentTimeMillis()
            enteFaceStartProcessed = state.enteFaceFinding.processed
            _uiState.update { it.copy(enteFaceFinding = it.enteFaceFinding.copy(isRunning = true, isPaused = false)) }
        } else {
            faceStartTimeMillis = System.currentTimeMillis()
            faceStartProcessed = state.faceFinding.processed
            _uiState.update { it.copy(faceFinding = it.faceFinding.copy(isRunning = true, isPaused = false)) }
        }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_FACE] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startFace(context, rescanAll = false, engineId = engineId)
    }

    fun setAiIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        if (_uiState.value.ai.isRunning) return
        AiIndexingSettings.setIndexAllFolders(context, allFolders)
        AiIndexingSettings.setSelectedFolders(context, folders)
        refreshCounts()
    }

    fun setFaceIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        FaceRecognitionSettings.setIndexAllFolders(context, allFolders)
        FaceRecognitionSettings.setSelectedFolders(context, folders)
        refreshCounts()
    }

    fun stopFaceFinding(engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_FACE)
        if (engineId == EnteFaceConstants.ENGINE_ID) {
            _uiState.update { it.copy(enteFaceFinding = it.enteFaceFinding.copy(isRunning = false, isPaused = false, itemsPerMinute = 0)) }
        } else {
            _uiState.update { it.copy(faceFinding = it.faceFinding.copy(isRunning = false, isPaused = false, itemsPerMinute = 0)) }
        }
        refreshCounts()
    }

    fun clearAndRescanFaces(
        onNeedsModelDownload: () -> Unit,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ) {
        val state = _uiState.value
        // Location indexing can run concurrently with OCR, AI Vision, and Face Scan.

        val isInstalled = if (engineId == EnteFaceConstants.ENGINE_ID) state.engine.isEnteInstalled else state.engine.isBuffaloLInstalled
        if (!isInstalled) {
            rescanAllRequested = true
            onNeedsModelDownload()
            return
        }

        if (engineId == EnteFaceConstants.ENGINE_ID) {
            enteFaceStartTimeMillis = System.currentTimeMillis()
            enteFaceStartProcessed = 0
            _uiState.update { it.copy(enteFaceFinding = it.enteFaceFinding.copy(isRunning = true, isPaused = false)) }
        } else {
            faceStartTimeMillis = System.currentTimeMillis()
            faceStartProcessed = 0
            _uiState.update { it.copy(faceFinding = it.faceFinding.copy(isRunning = true, isPaused = false)) }
        }
        IndexingForegroundService.startFace(context, rescanAll = true, engineId = engineId)
    }

    fun startModelDownload(
        force: Boolean = false,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ) {
        val state = _uiState.value
        if (state.modelDownload.isDownloading || state.enteModelDownload.isDownloading ||
            state.ocr.isRunning || state.ai.isRunning || state.faceFinding.isRunning || state.enteFaceFinding.isRunning
        ) return

        if (engineId == EnteFaceConstants.ENGINE_ID) {
            _uiState.update {
                it.copy(
                    enteModelDownload = ModelDownloadState(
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
            _uiState.update {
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
        IndexingForegroundService.downloadModel(context, force, engineId = engineId)
    }

    fun cancelModelDownload(engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_MODEL)
        if (engineId == EnteFaceConstants.ENGINE_ID) {
            _uiState.update {
                it.copy(enteModelDownload = it.enteModelDownload.copy(isDownloading = false, isPaused = false))
            }
        } else {
            _uiState.update {
                it.copy(modelDownload = it.modelDownload.copy(isDownloading = false, isPaused = false))
            }
        }
    }

    fun runFaceClustering(
        threshold: Float,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        force: Boolean = true
    ) {
        val state = _uiState.value
        val clusteringState = if (engineId == EnteFaceConstants.ENGINE_ID) state.enteClustering else state.clustering
        val findingState = if (engineId == EnteFaceConstants.ENGINE_ID) state.enteFaceFinding else state.faceFinding
        if (clusteringState.isClusteringRunning || findingState.isRunning || findingState.isPaused) return

        // The foreground service owns the shared face DB. Reject a stale UI action even if
        // its StateFlow hasn't yet reflected a newly started indexing job.
        if (IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_FACE)) return

        val modelVersion = if (engineId == EnteFaceConstants.ENGINE_ID) {
            EnteFaceConstants.MODEL_VERSION
        } else {
            BuffaloLFaceEngine.MODEL_VERSION
        }
        val strategyVersion = if (engineId == EnteFaceConstants.ENGINE_ID) {
            EnteFaceClusteringStrategy.strategyVersion
        } else {
            MANUAL_CLUSTERING_STRATEGY_VERSION
        }

        _uiState.update {
            if (engineId == EnteFaceConstants.ENGINE_ID) {
                it.copy(
                    enteClustering = it.enteClustering.copy(
                        isClusteringRunning = true,
                        statusMessage = "Grouping facial embeddings…"
                    ),
                    enteFaceFinding = it.enteFaceFinding.copy(
                        clusteringStage = StageProgress(StageState.RUNNING, 0, it.enteFaceFinding.totalDetected, 0),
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

        viewModelScope.launch {
            val clusterHandle = FaceProcessingCoordinator.beginOperation(
                operationId = "manual_clustering_$engineId",
                type = FaceProcessingOperation.GROUPING,
                engineId = engineId,
                description = "Grouping facial embeddings"
            )
            try {
                data class ClusteringResult(
                    val grouped: Boolean,
                    val peopleCount: Int,
                    val faceCount: Int,
                    val unassignedCount: Int,
                    val summaries: List<com.amresalehin.emregallery.face.FaceClusterSummary>
                )

                val result = withContext(Dispatchers.IO) {
                    if (!force && !faceStore.isGroupingRequired(engineId, modelVersion, strategyVersion)) {
                        return@withContext ClusteringResult(
                            grouped = false,
                            peopleCount = faceStore.personCount(engineId = engineId),
                            faceCount = faceStore.indexedFaceCount(engineId),
                            unassignedCount = faceStore.unassignedFaceCount(engineId, modelVersion),
                            summaries = faceStore.summaries(engineId)
                        )
                    }

                    faceStore.markGroupingPending(engineId, modelVersion, strategyVersion)
                    val peopleCount = if (engineId == EnteFaceConstants.ENGINE_ID) {
                        EnteFaceClusteringStrategy.reclusterChronologically(faceStore, threshold)
                    } else {
                        faceStore.reclusterAllSafely(threshold, engineId, modelVersion)
                    }
                    faceStore.ensurePersonCovers(engineId)
                    val finalCount = faceStore.faceEmbeddingCount(engineId, modelVersion)
                    faceStore.markGroupingCompleted(engineId, modelVersion, strategyVersion, peopleCount, finalCount)
                    FaceStoreEvents.notifyAllUpdated()
                    ClusteringResult(
                        grouped = true,
                        peopleCount = peopleCount,
                        faceCount = faceStore.indexedFaceCount(engineId),
                        unassignedCount = faceStore.unassignedFaceCount(engineId, modelVersion),
                        summaries = faceStore.summaries(engineId)
                    )
                }

                val statusMessage = if (result.grouped) {
                    "Successfully grouped into ${result.peopleCount} people profiles."
                } else {
                    "People are already grouped."
                }
                val groupingStatus = "Grouping complete · ${result.peopleCount} people · ${result.unassignedCount} unassigned"
                _uiState.update {
                    if (engineId == EnteFaceConstants.ENGINE_ID) {
                        it.copy(
                            enteClustering = it.enteClustering.copy(
                                summaries = result.summaries,
                                isClusteringRunning = false,
                                statusMessage = statusMessage
                            ),
                            enteFaceFinding = it.enteFaceFinding.copy(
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
            } catch (e: Exception) {
                val errorMsg = e.localizedMessage ?: e.message ?: "Clustering failed"
                runCatching {
                    withContext(Dispatchers.IO) {
                        faceStore.markGroupingFailed(engineId, modelVersion, strategyVersion, errorMsg)
                    }
                }
                FaceStoreEvents.notifyAllUpdated()
                _uiState.update {
                    if (engineId == EnteFaceConstants.ENGINE_ID) {
                        it.copy(
                            enteClustering = it.enteClustering.copy(
                                isClusteringRunning = false,
                                statusMessage = "Clustering error: $errorMsg"
                            ),
                            enteFaceFinding = it.enteFaceFinding.copy(
                                clusteringStage = StageProgress(
                                    StageState.FAILED,
                                    it.enteFaceFinding.clusteringStage.processed,
                                    it.enteFaceFinding.clusteringStage.total,
                                    it.enteFaceFinding.clusteringStage.percentage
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
                _uiState.update {
                    if (engineId == EnteFaceConstants.ENGINE_ID) {
                        it.copy(enteClustering = it.enteClustering.copy(isClusteringRunning = false))
                    } else {
                        it.copy(clustering = it.clustering.copy(isClusteringRunning = false))
                    }
                }
            }
        }
    }

    fun resetFaceClusters(engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        val state = _uiState.value
        val clusteringState = if (engineId == EnteFaceConstants.ENGINE_ID) state.enteClustering else state.clustering
        if (clusteringState.isClusteringRunning) return

        viewModelScope.launch {
            val resetHandle = FaceProcessingCoordinator.beginOperation(
                operationId = "manual_reset_clusters_$engineId",
                type = FaceProcessingOperation.FACE_DB_MUTATION,
                engineId = engineId,
                description = "Resetting face clusters"
            )
            try {
                withContext(Dispatchers.IO) {
                    faceStore.resetClustersOnly(engineId)
                }
                _uiState.update {
                    if (engineId == EnteFaceConstants.ENGINE_ID) {
                        it.copy(
                            enteClustering = it.enteClustering.copy(
                                summaries = emptyList(),
                                isClusteringRunning = false,
                                statusMessage = "Ente clusters reset. Stored facial embeddings preserved."
                            )
                        )
                    } else {
                        it.copy(
                            clustering = it.clustering.copy(
                                summaries = emptyList(),
                                isClusteringRunning = false,
                                statusMessage = "Clusters reset. Stored facial embeddings preserved."
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                val errorMsg = e.localizedMessage ?: "Failed to reset clusters"
                _uiState.update {
                    if (engineId == EnteFaceConstants.ENGINE_ID) {
                        it.copy(
                            enteClustering = it.enteClustering.copy(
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
                _uiState.update {
                    if (engineId == EnteFaceConstants.ENGINE_ID) {
                        it.copy(enteClustering = it.enteClustering.copy(isClusteringRunning = false))
                    } else {
                        it.copy(clustering = it.clustering.copy(isClusteringRunning = false))
                    }
                }
            }
        }
    }

    // --- Tuning Settings ---

    fun updateDetectionConfidence(confidence: Float, engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        val rounded = (confidence * 100).roundToInt() / 100f
        FaceRecognitionSettings.setDetectionConfidence(context, engineId, rounded)
        _uiState.update {
            if (engineId == EnteFaceConstants.ENGINE_ID) {
                it.copy(enteFaceFinding = it.enteFaceFinding.copy(detectionConfidence = rounded))
            } else {
                it.copy(faceFinding = it.faceFinding.copy(detectionConfidence = rounded))
            }
        }
    }

    fun updateMinGroupFaces(minFaces: Int, engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        val coerced = minFaces.coerceIn(1, 30)
        FaceRecognitionSettings.setMinGroupFaces(context, engineId, coerced)
        _uiState.update {
            if (engineId == EnteFaceConstants.ENGINE_ID) {
                it.copy(enteClustering = it.enteClustering.copy(minGroupFaces = coerced))
            } else {
                it.copy(clustering = it.clustering.copy(minGroupFaces = coerced))
            }
        }
    }

    fun updateClusterDistance(distance: Float, engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        val rounded = (distance * 100).roundToInt() / 100f
        FaceRecognitionSettings.setRecognitionDistance(context, engineId, rounded)
        _uiState.update {
            if (engineId == EnteFaceConstants.ENGINE_ID) {
                it.copy(enteClustering = it.enteClustering.copy(clusterDistance = rounded))
            } else {
                it.copy(clustering = it.clustering.copy(clusterDistance = rounded))
            }
        }
    }

    // --- Location Actions ---

    fun toggleLocationIndexing() {
        val state = _uiState.value
        if (!state.countsReady || currentPhotos.isEmpty()) return
        if (state.location.isRunning) {
            val paused = !state.location.isPaused
            _uiState.update { it.copy(location = it.location.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_LOCATION) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_LOCATION)
            return
        }
        if (state.ocr.isRunning || state.ai.isRunning || state.faceFinding.isRunning ||
            state.enteFaceFinding.isRunning || state.modelDownload.isDownloading || state.enteModelDownload.isDownloading
        ) return
        if (state.location.processed >= currentPhotos.size) return

        locationStartTimeMillis = System.currentTimeMillis()
        locationStartProcessed = state.location.processed
        _uiState.update { it.copy(location = it.location.copy(isRunning = true, isPaused = false)) }
        IndexingForegroundService.startLocation(context, rescanAll = false)
    }

    fun stopLocationIndexing() {
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_LOCATION)
        _uiState.update { it.copy(location = it.location.copy(isRunning = false, isPaused = false)) }
    }

    fun clearAndReindexLocation() {
        locationStartTimeMillis = System.currentTimeMillis()
        locationStartProcessed = 0
        _uiState.update { it.copy(location = it.location.copy(isRunning = true, isPaused = false, processed = 0, locatedCount = 0)) }
        IndexingForegroundService.startLocation(context, rescanAll = true)
    }

    // --- OCR Actions ---

    fun toggleOcr() {
        val state = _uiState.value
        val ocrCandidateMedia = if (OcrIndexingSettings.isVideoOcrEnabled(context)) {
            currentAllMedia.ifEmpty { currentPhotos }
        } else {
            currentPhotos
        }
        if (ocrCandidateMedia.isEmpty()) return
        if (state.ocr.isRunning) {
            val paused = !state.ocr.isPaused
            _uiState.update { it.copy(ocr = it.ocr.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_OCR) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_OCR)
            return
        }
        // OCR can run concurrently with AI Vision, Face Scan, and Location.
        val scopedOcrTotal = OcrIndexingSettings.filterMediaForOcrIndexing(
            context,
            ocrCandidateMedia
        ) { it.relativePath }.size
        if (state.ocr.processed >= scopedOcrTotal) return

        ocrStartTimeMillis = System.currentTimeMillis()
        ocrStartProcessed = state.ocr.processed
        _uiState.update { it.copy(ocr = it.ocr.copy(isRunning = true, isPaused = false, error = null)) }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_OCR] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startOcr(
            context = context,
            languages = currentOcrLanguages.toList(),
            rescanAll = false,
            modelId = currentOcrModel,
            engineId = currentOcrEngine,
            mlKitLanguages = currentMlKitLanguages.toList(),
            ppOcrPacks = currentPpOcrScriptPacks.toList()
        )
    }

    fun stopOcr() {
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_OCR)
        _uiState.update { it.copy(ocr = it.ocr.copy(isRunning = false, isPaused = false)) }
    }

    fun clearAndReindexOcr() {
        val ocrCandidateMedia = if (OcrIndexingSettings.isVideoOcrEnabled(context)) {
            currentAllMedia.ifEmpty { currentPhotos }
        } else {
            currentPhotos
        }
        if (ocrCandidateMedia.isEmpty()) return
        ocrStartTimeMillis = System.currentTimeMillis()
        ocrStartProcessed = 0
        _uiState.update { it.copy(ocr = it.ocr.copy(isRunning = true, isPaused = false, processed = 0, error = null)) }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_OCR] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startOcr(
            context = context,
            languages = currentOcrLanguages.toList(),
            rescanAll = true,
            modelId = currentOcrModel,
            engineId = currentOcrEngine,
            mlKitLanguages = currentMlKitLanguages.toList(),
            ppOcrPacks = currentPpOcrScriptPacks.toList()
        )
    }

    // Select which configured provider/model the AI Vision indexer will use.
    fun selectAiProvider(providerId: String) {
        if (_uiState.value.ai.isRunning) return
        viewModelScope.launch {
            runCatching { aiPrefs.selectProvider(providerId) }
        }
    }

    // Download a general-vision GGUF model directly from the Vision Card Model Pill and select it once ready.
    fun downloadLocalVlmForVision(
        model: com.amresalehin.emregallery.ocr.vlm.DeepReadModel = com.amresalehin.emregallery.ocr.vlm.DeepReadModel.LFM2_5_VL_450M
    ) {
        val ai = _uiState.value.ai
        if (ai.downloadingLocalVlmId != null || model.id in ai.installedLocalVlmIds) return
        _uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    downloadingLocalVlmId = model.id,
                    localVlmDownloadProgress = 0f,
                    error = null
                )
            )
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager.downloadModel(
                        context = context,
                        model = model
                    ) { downloaded, total, _ ->
                        val prog = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                        _uiState.update { state ->
                            state.copy(ai = state.ai.copy(localVlmDownloadProgress = prog))
                        }
                    }
                }
                val providerId = com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.providerIdForModel(model)
                aiPrefs.selectProvider(providerId)
            }.onSuccess {
                val localProfiles = withContext(Dispatchers.IO) {
                    com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.installedVisionProviderProfiles(context)
                }
                _uiState.update { state ->
                    val mergedProviders = (
                        localProfiles + state.ai.configuredProviders.filterNot {
                            com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl)
                        }
                    ).distinctBy { it.id }
                    state.copy(
                        ai = state.ai.copy(
                            configuredProviders = mergedProviders,
                            installedLocalVlmIds = state.ai.installedLocalVlmIds + model.id,
                            downloadingLocalVlmId = null,
                            localVlmDownloadProgress = 1f,
                            error = null
                        ),
                        knowledge = state.knowledge.copy(
                            configuredProviders = mergedProviders,
                            installedLocalVlmIds = state.knowledge.installedLocalVlmIds + model.id
                        )
                    )
                }
                com.amresalehin.emregallery.ocr.OcrSyncEvents.notifyModelInventoryChanged()
                refreshCounts()
            }.onFailure { err ->
                _uiState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            downloadingLocalVlmId = null,
                            localVlmDownloadProgress = 0f,
                            error = err.localizedMessage ?: err.message ?: "Failed to download ${model.shortName}."
                        )
                    )
                }
            }
        }
    }

    // --- AI Vision Actions ---

    fun toggleAiIndexing() {
        val state = _uiState.value
        if (state.ai.scopedTotalPhotos <= 0 || !state.ai.hasApiKey) return
        if (state.ai.isRunning) {
            val paused = !state.ai.isPaused
            _uiState.update { it.copy(ai = it.ai.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_AI) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_AI)
            return
        }
        // AI Vision can run concurrently with OCR, Face Scan, and Location.
        if (state.ai.processed >= state.ai.scopedTotalPhotos) return

        aiStartTimeMillis = System.currentTimeMillis()
        aiStartProcessed = state.ai.processed
        _uiState.update { it.copy(ai = it.ai.copy(isRunning = true, isPaused = false, error = null)) }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_AI] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startAi(context, rescanAll = false, retryFailedOnly = false)
    }

    fun stopAiIndexing() {
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_AI)
        _uiState.update { it.copy(ai = it.ai.copy(isRunning = false, isPaused = false, itemsPerMinute = 0, currentItemName = "")) }
    }

    fun clearAndReindexAi() {
        val state = _uiState.value
        if (!state.ai.hasApiKey || state.ai.scopedTotalPhotos <= 0) return
        // AI Vision can run concurrently with OCR, Face Scan, and Location.
        aiStartTimeMillis = System.currentTimeMillis()
        aiStartProcessed = 0
        _uiState.update { it.copy(ai = it.ai.copy(isRunning = true, isPaused = false, processed = 0, failedCount = 0, error = null)) }
        IndexingForegroundService.startAi(context, rescanAll = true, retryFailedOnly = false)
    }

    fun retryFailedAi() {
        val state = _uiState.value
        if (!state.ai.hasApiKey || state.ai.isRunning) return
        // AI Vision can run concurrently with OCR, Face Scan, and Location.
        aiStartTimeMillis = System.currentTimeMillis()
        aiStartProcessed = state.ai.processed
        _uiState.update { it.copy(ai = it.ai.copy(isRunning = true, isPaused = false, error = null)) }
        IndexingForegroundService.startAi(context, rescanAll = false, retryFailedOnly = true)
    }

    fun clearAiCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { aiStore.clearSearchIndexCache() }
            refreshCounts()
        }
    }

    // --- Semantic Search (CLIP ViT-B/32) Actions ---

    fun setSemanticModelProfile(profile: SemanticModelProfile) {
        val state = _uiState.value.semantic
        if (state.isRunning || state.isDownloadingModel || state.selectedProfile == profile) return
        SemanticIndexingSettings.setSelectedProfile(context, profile)
        _uiState.update { it.copy(semantic = it.semantic.copy(selectedProfile = profile, error = null)) }
        refreshCounts()
    }

    fun setSemanticIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        if (_uiState.value.semantic.isRunning) return
        SemanticIndexingSettings.setIndexAllFolders(context, allFolders)
        SemanticIndexingSettings.setSelectedFolders(context, folders)
        refreshCounts()
    }

    fun downloadSemanticModel(force: Boolean = false) {
        if (_uiState.value.semantic.isDownloadingModel) return
        _uiState.update {
            it.copy(semantic = it.semantic.copy(isDownloadingModel = true, error = null))
        }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_SEMANTIC_MODEL] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.downloadSemanticModel(context, force = force)
    }

    fun toggleSemanticIndexing() {
        val state = _uiState.value.semantic
        if (!state.isModelInstalled || state.scopedTotalPhotos <= 0) return
        if (state.isRunning) {
            val paused = !state.isPaused
            _uiState.update { it.copy(semantic = it.semantic.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_SEMANTIC)
            else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_SEMANTIC)
            return
        }
        if (state.processed >= state.scopedTotalPhotos) return
        _uiState.update { it.copy(semantic = it.semantic.copy(isRunning = true, isPaused = false, error = null)) }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_SEMANTIC] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startSemantic(context, rescanAll = false)
    }

    fun stopSemanticIndexing() {
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_SEMANTIC)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_SEMANTIC_MODEL)
        _uiState.update {
            it.copy(semantic = it.semantic.copy(isRunning = false, isPaused = false, isDownloadingModel = false, currentItemName = ""))
        }
    }

    fun clearAndReindexSemantic() {
        val state = _uiState.value.semantic
        if (!state.isModelInstalled || state.scopedTotalPhotos <= 0) return
        _uiState.update { it.copy(semantic = it.semantic.copy(isRunning = true, isPaused = false, processed = 0, error = null)) }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_SEMANTIC] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startSemantic(context, rescanAll = true)
    }

    fun clearSemanticEmbeddings() {
        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                semanticStore.clearForModel(profile.visionModelId)
                knowledgeStore.clearForModel(profile.knowledgeModelId)
            }
            refreshCounts()
        }
    }

    fun deleteSemanticModel() {
        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        stopSemanticIndexing()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { SemanticModelManager.deleteModel(context, profile) }
            refreshCounts()
        }
    }

    // --- Knowledge Extraction Actions ---

    fun setKnowledgeIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        if (_uiState.value.knowledge.isRunning) return
        KnowledgeIndexingSettings.setIndexAllFolders(context, allFolders)
        KnowledgeIndexingSettings.setSelectedFolders(context, folders)
        refreshCounts()
    }

    fun selectKnowledgeProvider(providerId: String) {
        if (_uiState.value.knowledge.isRunning) return
        KnowledgeIndexingSettings.setSelectedProviderId(context, providerId)
        viewModelScope.launch {
            val kgCfg = KnowledgeIndexingSettings.resolveKnowledgeAiConfig(context)
            _uiState.update { state ->
                state.copy(
                    knowledge = state.knowledge.copy(
                        selectedProviderId = kgCfg.providerId,
                        hasAiProvider = kgCfg.enabled && kgCfg.isConfigured,
                        modelId = kgCfg.modelId,
                        error = null
                    )
                )
            }
            refreshCounts()
        }
    }

    fun downloadLocalVlmForKnowledge(
        model: com.amresalehin.emregallery.ocr.vlm.DeepReadModel = com.amresalehin.emregallery.ocr.vlm.DeepReadModel.LFM2_5_VL_450M
    ) {
        val kg = _uiState.value.knowledge
        if (kg.downloadingLocalVlmId != null || model.id in kg.installedLocalVlmIds) return
        _uiState.update { state ->
            state.copy(
                knowledge = state.knowledge.copy(
                    downloadingLocalVlmId = model.id,
                    localVlmDownloadProgress = 0f,
                    error = null
                )
            )
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager.downloadModel(
                        context = context,
                        model = model
                    ) { downloaded, total, _ ->
                        val prog = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                        _uiState.update { state ->
                            state.copy(knowledge = state.knowledge.copy(localVlmDownloadProgress = prog))
                        }
                    }
                }
                val providerId = com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.providerIdForModel(model)
                KnowledgeIndexingSettings.setSelectedProviderId(context, providerId)
            }.onSuccess {
                val localProfiles = withContext(Dispatchers.IO) {
                    com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.installedVisionProviderProfiles(context)
                }
                val kgCfg = KnowledgeIndexingSettings.resolveKnowledgeAiConfig(context)
                _uiState.update { state ->
                    val mergedProviders = (
                        localProfiles + state.knowledge.configuredProviders.filterNot {
                            com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl)
                        }
                    ).distinctBy { it.id }
                    state.copy(
                        ai = state.ai.copy(
                            configuredProviders = mergedProviders,
                            installedLocalVlmIds = state.ai.installedLocalVlmIds + model.id
                        ),
                        knowledge = state.knowledge.copy(
                            configuredProviders = mergedProviders,
                            installedLocalVlmIds = state.knowledge.installedLocalVlmIds + model.id,
                            hasAiProvider = kgCfg.enabled && kgCfg.isConfigured,
                            modelId = kgCfg.modelId,
                            selectedProviderId = kgCfg.providerId,
                            downloadingLocalVlmId = null,
                            localVlmDownloadProgress = 1f,
                            error = null
                        )
                    )
                }
                com.amresalehin.emregallery.ocr.OcrSyncEvents.notifyModelInventoryChanged()
                refreshCounts()
            }.onFailure { err ->
                _uiState.update { state ->
                    state.copy(
                        knowledge = state.knowledge.copy(
                            downloadingLocalVlmId = null,
                            localVlmDownloadProgress = 0f,
                            error = err.localizedMessage ?: err.message ?: "Failed to download ${model.shortName}."
                        )
                    )
                }
            }
        }
    }

    fun toggleKnowledgeIndexing() {
        val state = _uiState.value.knowledge
        if (!state.hasAiProvider || state.scopedTotalMedia <= 0) return
        if (state.isRunning) {
            val paused = !state.isPaused
            _uiState.update { it.copy(knowledge = it.knowledge.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_KNOWLEDGE)
            else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_KNOWLEDGE)
            return
        }
        knowledgeStartTimeMillis = System.currentTimeMillis()
        knowledgeStartProcessed = state.processed
        _uiState.update { it.copy(knowledge = it.knowledge.copy(isRunning = true, isPaused = false, error = null)) }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_KNOWLEDGE] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startKnowledge(context, rescanAll = false, retryFailedOnly = false)
    }

    fun stopKnowledgeIndexing() {
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_KNOWLEDGE)
        _uiState.update {
            it.copy(
                knowledge = it.knowledge.copy(
                    isRunning = false,
                    isPaused = false,
                    itemsPerMinute = 0,
                    currentItemName = ""
                )
            )
        }
    }

    fun clearAndReindexKnowledge() {
        val state = _uiState.value.knowledge
        if (!state.hasAiProvider || state.scopedTotalMedia <= 0) return
        knowledgeStartTimeMillis = System.currentTimeMillis()
        knowledgeStartProcessed = 0
        _uiState.update {
            it.copy(
                knowledge = it.knowledge.copy(
                    isRunning = true,
                    isPaused = false,
                    processed = 0,
                    failedCount = 0,
                    error = null
                )
            )
        }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_KNOWLEDGE] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startKnowledge(context, rescanAll = true, retryFailedOnly = false)
    }

    fun retryFailedKnowledge() {
        val state = _uiState.value.knowledge
        if (state.isRunning || state.failedCount <= 0) return
        knowledgeStartTimeMillis = System.currentTimeMillis()
        knowledgeStartProcessed = state.processed
        _uiState.update { it.copy(knowledge = it.knowledge.copy(isRunning = true, isPaused = false, error = null)) }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_KNOWLEDGE] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startKnowledge(context, rescanAll = false, retryFailedOnly = true)
    }

    fun clearExtractedKnowledge() {
        if (_uiState.value.knowledge.isRunning) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                kgStore.resetAutoExtractedData(null)
            }
            refreshCounts()
        }
    }
}

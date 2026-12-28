package com.amresalehin.emregallery.intelligence.indexing

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emregallery.IndexingForegroundService
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngineFactory
import com.amresalehin.emregallery.people.engine.FaceClustering
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import com.amresalehin.emregallery.people.engine.YoloFaceEngineFactory
import com.amresalehin.emregallery.people.engine.YoloFaceModelManager
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.engine.FaceEngineRegistry
import com.amresalehin.emregallery.people.data.FaceIndexingRepository
import com.amresalehin.emregallery.people.data.FaceStoreEvents
import com.amresalehin.emregallery.people.data.StageProgress
import com.amresalehin.emregallery.people.data.StageState
import com.amresalehin.emregallery.people.engine.FaceProcessingCoordinator
import com.amresalehin.emregallery.people.engine.FaceProcessingOperation
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.intelligence.ask.AiIndexingSettings
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import kotlinx.coroutines.CancellationException
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.intelligence.ocr.TesseractOcr
import com.amresalehin.emregallery.intelligence.ocr.OcrIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelManager
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile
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
    private var yoloFaceStartTimeMillis: Long = 0L
    private var yoloFaceStartProcessed: Int = 0
    private var locationStartTimeMillis: Long = 0L
    private var locationStartProcessed: Int = 0
    private var aiStartTimeMillis: Long = 0L
    private var aiStartProcessed: Int = 0
    private val optimisticGuardUntilByTask = java.util.concurrent.ConcurrentHashMap<String, Long>()

    init {
        updateEngineState()
        startServiceMonitoring()
        viewModelScope.launch {
            FaceRecognitionSettings.faceModelStatusFlow(context).collect { modelStatus ->
                _uiState.update { state ->
                    if (state.engine.isBuffaloLInstalled == modelStatus.isBuffaloLInstalled &&
                        state.engine.isYoloInstalled == modelStatus.isYoloInstalled
                    ) {
                        state
                    } else {
                        state.copy(
                            engine = state.engine.copy(
                                isBuffaloLInstalled = modelStatus.isBuffaloLInstalled,
                                isYoloInstalled = modelStatus.isYoloInstalled
                            )
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            com.amresalehin.emregallery.studio.backup.BackupRestoreEvents.restoreCompleted.collect {
                updateEngineState()
                refreshCounts()
            }
        }
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                aiPrefs.configFor(AiFeatureSlot.MEDIA_ANALYSIS),
                com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.modelInventoryVersion,
                com.amresalehin.emregallery.core.storage.StorageSyncEvents.modelInventoryVersion
            ) { _, _, _ -> Unit }.collect {
                val cfg = withContext(Dispatchers.IO) {
                    aiPrefs.currentConfigFor(AiFeatureSlot.MEDIA_ANALYSIS)
                }
                _uiState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            hasApiKey = cfg.isConfigured,
                            modelId = cfg.modelId,
                            endpointLabel = cfg.endpointHost,
                            selectedProviderId = cfg.providerId
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                aiPrefs.providers,
                com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.modelInventoryVersion,
                com.amresalehin.emregallery.core.storage.StorageSyncEvents.modelInventoryVersion
            ) { providers, _, _ -> providers }.collect { providers ->
                val (installedIds, localProfiles) = withContext(Dispatchers.IO) {
                    val ids = com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModel.GENERAL_VISION_PRIORITY
                        .filter { com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager.isModelInstalled(context, it) }
                        .mapTo(HashSet()) { it.id }
                    val locals = com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.installedVisionProviderProfiles(context)
                    ids to locals
                }
                val remoteConfigured = providers.filter {
                    it.isConfigured && !com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl)
                }
                val configured = (localProfiles + remoteConfigured).distinctBy { it.id }
                _uiState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            configuredProviders = configured,
                            providersLoaded = true,
                            installedLocalVlmIds = installedIds
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            var firstFaceEvent = true
            FaceStoreEvents.versionFlow.collect {
                if (firstFaceEvent) {
                    firstFaceEvent = false
                    return@collect
                }
                val s = _uiState.value
                val faceBusy = s.yoloFaceFinding.isRunning ||
                    s.faceFinding.isRunning ||
                    s.yoloClustering.isClusteringRunning ||
                    s.clustering.isClusteringRunning
                if (!faceBusy) {
                    refreshCounts()
                }
            }
        }
        viewModelScope.launch {
            var first = true
            com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.dataVersion.collect {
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
            com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.selectedDeepReadModelId.collect {
                if (first) {
                    first = false
                    return@collect
                }
                refreshOcrCountsOnly()
            }
        }
        viewModelScope.launch {
            var first = true
            com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.folderScopeVersion.collect {
                if (first) {
                    first = false
                    return@collect
                }
                refreshOcrCountsOnly()
            }
        }
        viewModelScope.launch {
            var first = true
            com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.modelInventoryVersion.collect {
                if (first) {
                    first = false
                    return@collect
                }
                refreshOcrCountsOnly()
            }
        }
        viewModelScope.launch {
            com.amresalehin.emregallery.intelligence.ask.AiStoreEvents.updates.collect {
                if (!_uiState.value.ai.isRunning) {
                    refreshCounts()
                }
            }
        }
        viewModelScope.launch {
            var first = true
            com.amresalehin.emregallery.core.storage.StorageSyncEvents.modelInventoryVersion.collect {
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
    private var refreshCountsJob: kotlinx.coroutines.Job? = null
    private var localVlmDownloadJob: kotlinx.coroutines.Job? = null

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
                    processed = if (ocrSnap?.running == true && ocrSnap.total > 0) ocrSnap.processed else state.ocr.processed,
                    failedCount = if (ocrSnap?.running == true) ocrSnap.failed else state.ocr.failedCount,
                    scopedTotalPhotos = if (ocrSnap?.running == true && ocrSnap.total > 0) ocrSnap.total else state.ocr.scopedTotalPhotos,
                    error = ocrSnap?.error?.takeIf { it != "Cancelled" }
                ),
                ai = state.ai.copy(
                    isRunning = aiSnap?.running ?: state.ai.isRunning,
                    isPaused = if (aiSnap?.running == true) aiSnap.paused else false,
                    processed = if (aiSnap?.running == true && aiSnap.total > 0) aiSnap.processed else state.ai.processed,
                    failedCount = if (aiSnap?.running == true && aiSnap.failed >= 0) aiSnap.failed else state.ai.failedCount,
                    scopedTotalPhotos = if (aiSnap?.running == true && aiSnap.total > 0) aiSnap.total else state.ai.scopedTotalPhotos,
                    error = aiSnap?.error?.takeIf { it != "Cancelled" }
                ),
                semantic = state.semantic.copy(
                    isRunning = semanticSnap?.running ?: state.semantic.isRunning,
                    isPaused = if (semanticSnap?.running == true) semanticSnap.paused else false,
                    isDownloadingModel = semanticModelSnap?.running ?: state.semantic.isDownloadingModel,
                    processed = if (semanticSnap?.running == true && semanticSnap.total > 0) semanticSnap.processed else state.semantic.processed
                ),
                faceFinding = if (faceSnap != null && faceSnap.engineId != YoloFaceConstants.ENGINE_ID) {
                    state.faceFinding.copy(
                        isRunning = faceSnap.running,
                        isPaused = if (faceSnap.running) faceSnap.paused else false,
                        processed = if (faceSnap.running && faceSnap.total > 0) faceSnap.processed else state.faceFinding.processed,
                        scopedTotalPhotos = if (faceSnap.running && faceSnap.total > 0) faceSnap.total else state.faceFinding.scopedTotalPhotos
                    )
                } else state.faceFinding,
                yoloFaceFinding = if (faceSnap != null && faceSnap.engineId == YoloFaceConstants.ENGINE_ID) {
                    state.yoloFaceFinding.copy(
                        isRunning = faceSnap.running,
                        isPaused = if (faceSnap.running) faceSnap.paused else false,
                        processed = if (faceSnap.running && faceSnap.total > 0) faceSnap.processed else state.yoloFaceFinding.processed,
                        scopedTotalPhotos = if (faceSnap.running && faceSnap.total > 0) faceSnap.total else state.yoloFaceFinding.scopedTotalPhotos
                    )
                } else state.yoloFaceFinding,
                location = if (locSnap != null) {
                    state.location.copy(
                        isRunning = locSnap.running,
                        isPaused = if (locSnap.running) locSnap.paused else false,
                        processed = if (locSnap.running && locSnap.total > 0) locSnap.processed else state.location.processed,
                        locatedCount = if (locSnap.running && locSnap.located >= 0) locSnap.located else state.location.locatedCount
                    )
                } else state.location,
                modelDownload = if (modelSnap != null && modelSnap.engineId != YoloFaceConstants.ENGINE_ID) {
                    state.modelDownload.copy(
                        isDownloading = modelSnap.running,
                        isPaused = if (modelSnap.running) modelSnap.paused else false,
                        stage = modelSnap.stage,
                        bytesReceived = modelSnap.bytes,
                        totalBytes = modelSnap.bytesTotal
                    )
                } else state.modelDownload,
                yoloModelDownload = if (modelSnap != null && modelSnap.engineId == YoloFaceConstants.ENGINE_ID) {
                    state.yoloModelDownload.copy(
                        isDownloading = modelSnap.running,
                        isPaused = if (modelSnap.running) modelSnap.paused else false,
                        stage = modelSnap.stage,
                        bytesReceived = modelSnap.bytes,
                        totalBytes = modelSnap.bytesTotal
                    )
                } else state.yoloModelDownload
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
        val ocrIncludeVideos = OcrIndexingSettings.isVideoOcrEnabled(context)
        val ocrCandidateMedia = if (ocrIncludeVideos) {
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
                    includeVideos = ocrIncludeVideos,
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
        if (visibleMedia.isEmpty() && currentAllMedia.isEmpty()) {
            // Avoid overwriting cached counts with zeros before media finishes loading.
            return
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
            val ocrIncludeVideos = OcrIndexingSettings.isVideoOcrEnabled(context)
            val ocrCandidateMedia = if (ocrIncludeVideos) {
                currentAllMedia.ifEmpty { photos }
            } else {
                photos
            }
            val ocrPhotos = OcrIndexingSettings.filterMediaForOcrIndexing(context, ocrCandidateMedia) { it.relativePath }
            val (processedForSelection, cachedTotal, failedForSelection) = withContext(Dispatchers.IO) {
                val partition = com.amresalehin.emregallery.intelligence.ocr.OcrBackgroundWorker.resolvePartition(
                    engineId = currentOcrEngine,
                    tesseractModelId = currentOcrModel,
                    tesseractLanguages = currentOcrLanguages,
                    mlKitLanguages = currentMlKitLanguages,
                    ppOcrPacks = currentPpOcrScriptPacks,
                    deepReadModelId = com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager.getSelectedModel(context).id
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
                val failedSet = runCatching {
                    com.amresalehin.emregallery.intelligence.ocr.OcrResultStore.get(context)
                        .failedMediaUrisForSelection(partition.engineId, partition.modelId, partition.codes)
                }.getOrDefault(emptySet())
                val failed = ocrPhotos.count { it.uri in failedSet && (selectionSet == null || it.uri !in selectionSet) }
                Triple(processed, TesseractOcr.cachedResultCount(context), failed)
            }
            _uiState.update { state ->
                state.copy(
                    ocr = state.ocr.copy(
                        processed = if (state.ocr.isRunning) state.ocr.processed else processedForSelection,
                        cachedCount = cachedTotal,
                        failedCount = if (state.ocr.isRunning) state.ocr.failedCount else failedForSelection,
                        includeVideos = ocrIncludeVideos,
                        isAllFolders = ocrAllFolders,
                        selectedFolders = ocrSelectedFolders,
                        scopedTotalPhotos = ocrPhotos.size
                    )
                )
            }
        }
    }

    fun setOcrModel(modelId: String) {
        if (_uiState.value.ocr.isRunning) return
        currentOcrModel = modelId
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
        _uiState.update { it.copy(ocr = it.ocr.copy(model = modelId, error = null)) }
        refreshOcrCountsOnly()
    }

    fun setOcrEngine(engineId: String) {
        if (_uiState.value.ocr.isRunning) return
        currentOcrEngine = engineId
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
        _uiState.update { it.copy(ocr = it.ocr.copy(engine = engineId, error = null)) }
        refreshOcrCountsOnly()
    }

    fun setMlKitLanguages(languages: Set<String>) {
        if (_uiState.value.ocr.isRunning) return
        currentMlKitLanguages = languages
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
        _uiState.update { it.copy(ocr = it.ocr.copy(mlKitLanguages = languages, error = null)) }
        refreshOcrCountsOnly()
    }

    fun setPpOcrScriptPacks(packs: Set<String>) {
        if (_uiState.value.ocr.isRunning) return
        currentPpOcrScriptPacks = packs
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
        _uiState.update { it.copy(ocr = it.ocr.copy(ppOcrScriptPacks = packs, error = null)) }
        refreshOcrCountsOnly()
    }

    fun setOcrIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        if (_uiState.value.ocr.isRunning) return
        val effectiveFolders = if (allFolders) emptySet() else folders.mapTo(HashSet()) { OcrIndexingSettings.normalizeFolderPath(it) }
        OcrIndexingSettings.setIndexAllFolders(context, allFolders)
        OcrIndexingSettings.setSelectedFolders(context, effectiveFolders)
        val ocrCandidateMedia = if (OcrIndexingSettings.isVideoOcrEnabled(context)) {
            currentAllMedia.ifEmpty { currentPhotos }
        } else {
            currentPhotos
        }
        val scopedCount = OcrIndexingSettings.filterMediaForOcrIndexing(context, ocrCandidateMedia) { it.relativePath }.size
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
        _uiState.update { state ->
            state.copy(
                ocr = state.ocr.copy(
                    isAllFolders = allFolders,
                    selectedFolders = effectiveFolders,
                    scopedTotalPhotos = scopedCount,
                    error = null
                )
            )
        }
        refreshOcrCountsOnly()
    }

    fun updateEngineState() {
        val (buffaloName, buffaloFailure) = FaceIndexingRepository.queryEngineInfo(context, BuffaloLFaceEngineFactory)
        val (_, yoloFailure) = FaceIndexingRepository.queryEngineInfo(context, YoloFaceEngineFactory)
        val modelStatus = FaceRecognitionSettings.refreshModelStatus(context)
        val buffaloInstalled = modelStatus.isBuffaloLInstalled
        val yoloInstalled = modelStatus.isYoloInstalled

        _uiState.update { state ->
            state.copy(
                engine = EngineState(
                    isBuffaloLInstalled = buffaloInstalled,
                    isYoloInstalled = yoloInstalled,
                    activeEngineName = buffaloName,
                    activeEngineId = FaceEngineRegistry.activeId,
                    primaryModelFailure = buffaloFailure,
                    yoloModelFailure = yoloFailure
                )
            )
        }
    }

    fun refreshCounts(userInitiated: Boolean = false) {
        updateEngineState()
        if (userInitiated) {
            IndexingStatusCountsCache.clear(context)
            viewModelScope.launch(Dispatchers.IO) {
                com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.refreshModelInventory(context)
            }
            com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.notifyModelInventoryChanged()
            syncImmediateSnapshot(
                media = currentAllMedia.ifEmpty { currentPhotos },
                ocrEngine = currentOcrEngine,
                ocrModel = currentOcrModel,
                mlKitLanguages = currentMlKitLanguages,
                ppOcrScriptPacks = currentPpOcrScriptPacks
            )
            _uiState.update { it.copy(isRefreshing = true) }
        }
        refreshCountsJob?.cancel()
        refreshCountsJob = viewModelScope.launch {
            val startedAtMs = android.os.SystemClock.elapsedRealtime()
            try {
            val photos = currentPhotos
            val ocrIsAllFolders = OcrIndexingSettings.isIndexAllFolders(context)
            val ocrSelectedFolders = OcrIndexingSettings.getSelectedFolders(context)
            val ocrIncludeVideos = OcrIndexingSettings.isVideoOcrEnabled(context)
            val ocrCandidateMedia = if (ocrIncludeVideos) {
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


            val result = withContext(Dispatchers.IO) {
                coroutineScope {
                    val ocrDeferred = async {
                        val partition = com.amresalehin.emregallery.intelligence.ocr.OcrBackgroundWorker.resolvePartition(
                            engineId = currentOcrEngine,
                            tesseractModelId = currentOcrModel,
                            tesseractLanguages = currentOcrLanguages,
                            mlKitLanguages = currentMlKitLanguages,
                            ppOcrPacks = currentPpOcrScriptPacks,
                            deepReadModelId = com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager.getSelectedModel(context).id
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
                        val failedSet = runCatching {
                            com.amresalehin.emregallery.intelligence.ocr.OcrResultStore.get(context)
                                .failedMediaUrisForSelection(partition.engineId, partition.modelId, partition.codes)
                        }.getOrDefault(emptySet())
                        val failedForSelection = ocrPhotos.count {
                            it.uri in failedSet && (selectionSet == null || it.uri !in selectionSet)
                        }
                        Triple(processedForSelection, TesseractOcr.cachedResultCount(context), failedForSelection)
                    }
                    val buffaloDeferred = async {
                        faceStore.getEngineIndexingSnapshot(facePhotoUris, BuffaloLFaceEngine.ENGINE_ID) to
                            faceStore.summaries(BuffaloLFaceEngine.ENGINE_ID)
                    }
                    val yoloDeferred = async {
                        faceStore.getEngineIndexingSnapshot(facePhotoUris, YoloFaceConstants.ENGINE_ID) to
                            faceStore.summaries(YoloFaceConstants.ENGINE_ID)
                    }
                    val locDeferred = async {
                        val locCache = com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache.getInstance(context.applicationContext)
                        val locMap = locCache.loadAll()
                        photos.count { locMap.containsKey(it.uri) } to locMap.values.count { it.point != null }
                    }
                    val aiDeferred = async {
                        Triple(
                            aiStore.getCompletedCount(aiPhotoUris),
                            aiStore.getFailedItems(aiPhotoUris),
                            aiPrefs.currentConfigFor(AiFeatureSlot.MEDIA_ANALYSIS)
                        )
                    }
                    val semanticDeferred = async {
                        val isInstalled = SemanticModelManager.isInstalled(context, semanticProfile)
                        val knowledgeUris = knowledgeStore.getIndexedHashes(semanticProfile.knowledgeModelId).keys
                        val failedKnowledgeUris = knowledgeStore.getFailedHashes(semanticProfile.knowledgeModelId).keys
                        val clipUris = semanticStore.getIndexedUris(semanticProfile.visionModelId)
                        val failedClipUris = semanticStore.getFailedUris(semanticProfile.visionModelId)
                        val knowledgeModelInstalled = SemanticModelManager.isKnowledgeModelInstalled(context, semanticProfile)
                        var count = 0
                        var failedCount = 0
                        for (item in semanticMedia) {
                            val kbFailed = knowledgeModelInstalled && item.uri in failedKnowledgeUris && item.uri !in knowledgeUris
                            val visFailed = !item.isVideo && item.uri in failedClipUris && item.uri !in clipUris
                            if (kbFailed || visFailed) failedCount++
                            val hasKnowledge = !knowledgeModelInstalled || item.uri in knowledgeUris || item.uri in failedKnowledgeUris
                            val hasVisual = item.isVideo || item.uri in clipUris || item.uri in failedClipUris
                            if (hasKnowledge && hasVisual) count++
                        }
                        Triple(count, isInstalled, failedCount)
                    }

                    val (oCount, oFiles, oFailed) = ocrDeferred.await()
                    val (buffaloSnap, bSummaries) = buffaloDeferred.await()
                    val (yoloSnap, eSummaries) = yoloDeferred.await()
                    val (lProcessed, lLocated) = locDeferred.await()
                    val (aiProcessed, aiFailedItems, aiConfig) = aiDeferred.await()
                    val (semanticProcessed, semanticInstalled, semanticFailed) = semanticDeferred.await()

                    FullCountsResult(
                        oCount, oFiles, oFailed,
                        buffaloSnap.indexedCount, buffaloSnap.mediaWithFacesCount, buffaloSnap.totalFacesCount,
                        buffaloSnap.failedCount, bSummaries, buffaloSnap.failedMedia,
                        yoloSnap.indexedCount, yoloSnap.mediaWithFacesCount, yoloSnap.totalFacesCount,
                        yoloSnap.failedCount, eSummaries, yoloSnap.failedMedia,
                        lProcessed, lLocated,
                        aiProcessed, aiFailedItems.size, aiFailedItems,
                        aiConfig.isConfigured, aiConfig.modelId, aiConfig.endpointHost, aiConfig.providerId,
                        semanticProcessed, semanticInstalled, semanticFailed,
                        0, 0, 0, 0, 0, 0,
                        false, "", ""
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
                        failedCount = if (state.ocr.isRunning) state.ocr.failedCount else result.ocrFailedCount,
                        includeVideos = ocrIncludeVideos,
                        isAllFolders = ocrIsAllFolders,
                        selectedFolders = ocrSelectedFolders,
                        scopedTotalPhotos = ocrPhotos.size
                    ),
                    ai = state.ai.copy(
                        processed = if (state.ai.isRunning) state.ai.processed else result.aiProcessed.coerceIn(0, aiPhotos.size),
                        failedCount = if (state.ai.isRunning) state.ai.failedCount else result.aiFailedCount,
                        failedItems = result.aiFailedItems,
                        hasApiKey = result.aiConfigured,
                        modelId = result.aiModelId,
                        endpointLabel = result.aiEndpointLabel,
                        selectedProviderId = result.aiProviderId,
                        isAllFolders = aiIsAllFolders,
                        selectedFolders = aiSelectedFolders,
                        scopedTotalPhotos = if (state.ai.isRunning && state.ai.scopedTotalPhotos > 0) state.ai.scopedTotalPhotos else aiPhotos.size
                    ),
                    semantic = state.semantic.copy(
                        processed = if (state.semantic.isRunning) state.semantic.processed else result.semanticProcessed.coerceIn(0, semanticMedia.size),
                        failedCount = result.semanticFailedCount,
                        isModelInstalled = result.semanticInstalled,
                        isAllFolders = semanticIsAllFolders,
                        selectedFolders = semanticSelectedFolders,
                        scopedTotalPhotos = semanticMedia.size,
                        selectedProfile = semanticProfile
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
                    yoloFaceFinding = state.yoloFaceFinding.copy(
                        processed = if (state.yoloFaceFinding.isRunning) state.yoloFaceFinding.processed else result.yoloProcessed.coerceIn(0, scopedFaceTotal),
                        successfulCount = result.yoloWithFaces.coerceIn(0, scopedFaceTotal),
                        totalDetected = result.yoloDetected,
                        failedCount = result.yoloFailures,
                        failedItems = result.yoloFailedItems,
                        isAllFolders = isAll,
                        selectedFolders = selectedFolders,
                        scopedTotalPhotos = scopedFaceTotal
                    ),
                    yoloClustering = state.yoloClustering.copy(
                        summaries = result.yoloSummaries
                    ),
                    location = state.location.copy(
                        processed = if (state.location.isRunning) state.location.processed else result.locProcessed.coerceIn(0, totalPhotos),
                        locatedCount = if (state.location.isRunning) state.location.locatedCount else result.locLocated
                    )
                )
            }

            val totalPhotos = photos.size
            val scopedFaceTotal = facePhotos.size
            if (totalPhotos > 0 || currentAllMedia.isNotEmpty() || userInitiated) IndexingStatusCountsCache.save(
                context,
                CachedIndexingCounts(
                    totalPhotos = totalPhotos,
                    ocrProcessed = result.ocrProcessed.coerceIn(0, ocrPhotos.size),
                    ocrCached = result.ocrCached,
                    ocrFailedCount = result.ocrFailedCount,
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
                    yoloProcessed = result.yoloProcessed.coerceIn(0, scopedFaceTotal),
                    yoloWithFaces = result.yoloWithFaces.coerceIn(0, scopedFaceTotal),
                    yoloDetected = result.yoloDetected,
                    yoloFailedCount = result.yoloFailures,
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
            if (userInitiated) {
                val elapsed = android.os.SystemClock.elapsedRealtime() - startedAtMs
                if (elapsed < 280L) {
                    kotlinx.coroutines.delay(280L - elapsed)
                }
            }
            } finally {
                if (userInitiated) {
                    _uiState.update { it.copy(isRefreshing = false) }
                }
            }
        }
    }

    private data class FullCountsResult(
        val ocrProcessed: Int,
        val ocrCached: Int,
        val ocrFailedCount: Int,
        val buffaloProcessed: Int,
        val buffaloWithFaces: Int,
        val buffaloDetected: Int,
        val buffaloFailures: Int,
        val buffaloSummaries: List<com.amresalehin.emregallery.people.data.FaceClusterSummary>,
        val buffaloFailedItems: List<Pair<String, String>>,
        val yoloProcessed: Int,
        val yoloWithFaces: Int,
        val yoloDetected: Int,
        val yoloFailures: Int,
        val yoloSummaries: List<com.amresalehin.emregallery.people.data.FaceClusterSummary>,
        val yoloFailedItems: List<Pair<String, String>>,
        val locProcessed: Int,
        val locLocated: Int,
        val aiProcessed: Int,
        val aiFailedCount: Int,
        val aiFailedItems: List<Pair<String, String>>,
        val aiConfigured: Boolean,
        val aiModelId: String,
        val aiEndpointLabel: String,
        val aiProviderId: String,
        val semanticProcessed: Int,
        val semanticInstalled: Boolean,
        val semanticFailedCount: Int,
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

    fun retryFailedFaces(engineId: String = YoloFaceConstants.ENGINE_ID) {
        val state = _uiState.value
        val isInstalled = if (engineId == YoloFaceConstants.ENGINE_ID) state.engine.isYoloInstalled else state.engine.isBuffaloLInstalled
        if (!isInstalled ||
            state.faceFinding.isRunning || state.yoloFaceFinding.isRunning ||
            state.clustering.isClusteringRunning || state.yoloClustering.isClusteringRunning ||
            state.modelDownload.isDownloading || state.yoloModelDownload.isDownloading
        ) return
        if (engineId == YoloFaceConstants.ENGINE_ID) {
            _uiState.update { it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(isRunning = true, isPaused = false, error = null)) }
        } else {
            _uiState.update { it.copy(faceFinding = it.faceFinding.copy(isRunning = true, isPaused = false, error = null)) }
        }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_FACE] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.retryFailedFaces(context, engineId)
    }

    private fun startServiceMonitoring() {
        viewModelScope.launch {
            IndexingForegroundService.status(context)
            val prevRunningByTask = mutableMapOf<String, Boolean>()
            IndexingForegroundService.taskStates.collect { snapshots ->
                val now = System.currentTimeMillis()
                fun parseStage(stateStr: String, proc: Int, tot: Int): com.amresalehin.emregallery.people.data.StageProgress {
                    val s = runCatching { com.amresalehin.emregallery.people.data.StageState.valueOf(stateStr) }
                        .getOrDefault(com.amresalehin.emregallery.people.data.StageState.PENDING)
                    val pct = if (tot > 0) (proc * 100 / tot).coerceIn(0, 100) else if (s == com.amresalehin.emregallery.people.data.StageState.COMPLETED) 100 else 0
                    return com.amresalehin.emregallery.people.data.StageProgress(s, proc, tot, pct)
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
                    var newFace = state.faceFinding
                    var newYoloFace = state.yoloFaceFinding
                    var newLocation = state.location
                    var newDownload = state.modelDownload
                    var newYoloDownload = state.yoloModelDownload

                    snapshots[IndexingForegroundService.TASK_OCR]?.let { snap ->
                        if (shouldApplySnapshot(IndexingForegroundService.TASK_OCR, snap)) {
                            val ipm = if (snap.running && !snap.paused) calculateRate(snap.processed - ocrStartProcessed, ocrStartTimeMillis) else 0
                            newOcr = newOcr.copy(
                                isRunning = snap.running,
                                isPaused = if (snap.running) snap.paused else false,
                                processed = if (snap.running && snap.total > 0) snap.processed else newOcr.processed,
                                failedCount = if (snap.running) snap.failed else newOcr.failedCount,
                                scopedTotalPhotos = if (snap.running && snap.total > 0) snap.total else newOcr.scopedTotalPhotos,
                                itemsPerMinute = ipm,
                                error = snap.error?.takeIf { it != "Cancelled" }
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
                                processed = if (snap.running && snap.total > 0) snap.processed else newAi.processed,
                                failedCount = if (snap.running && snap.failed >= 0) snap.failed else newAi.failedCount,
                                scopedTotalPhotos = if (snap.running && snap.total > 0) snap.total else newAi.scopedTotalPhotos,
                                currentItemName = if (snap.running) snap.currentItemName else "",
                                error = snap.error?.takeIf { it != "Cancelled" },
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
                            if (snap.engineId == YoloFaceConstants.ENGINE_ID) {
                                val ipm = if (snap.running && !snap.paused) calculateRate(snap.processed - yoloFaceStartProcessed, yoloFaceStartTimeMillis) else 0
                                newYoloFace = newYoloFace.copy(
                                    isRunning = snap.running,
                                    isPaused = if (snap.running) snap.paused else false,
                                    processed = if (snap.running && snap.total > 0) snap.processed else newYoloFace.processed,
                                    scopedTotalPhotos = if (snap.running && snap.total > 0) snap.total else newYoloFace.scopedTotalPhotos,
                                    successfulCount = if (snap.running && snap.photosWithFaces >= 0) snap.photosWithFaces else newYoloFace.successfulCount,
                                    totalDetected = if (snap.running && snap.faces >= 0) snap.faces else newYoloFace.totalDetected,
                                    failedCount = if (snap.running && snap.failed >= 0) snap.failed else newYoloFace.failedCount,
                                    error = snap.error?.takeIf { it != "Cancelled" },
                                    itemsPerMinute = ipm,
                                    currentItemName = if (snap.running) snap.currentItemName else "",
                                    currentItemStatus = if (snap.running) snap.currentItemStatus else "",
                                    groupingStatus = if (snap.running) snap.groupingStatus else newYoloFace.groupingStatus,
                                    activeEngineId = snap.engineId,
                                    detectionStage = if (snap.running) detStage else newYoloFace.detectionStage,
                                    embeddingStage = if (snap.running) embStage else newYoloFace.embeddingStage,
                                    clusteringStage = if (snap.running) cluStage else newYoloFace.clusteringStage
                                )
                            } else {
                                val ipm = if (snap.running && !snap.paused) calculateRate(snap.processed - faceStartProcessed, faceStartTimeMillis) else 0
                                newFace = newFace.copy(
                                    isRunning = snap.running,
                                    isPaused = if (snap.running) snap.paused else false,
                                    processed = if (snap.running && snap.total > 0) snap.processed else newFace.processed,
                                    scopedTotalPhotos = if (snap.running && snap.total > 0) snap.total else newFace.scopedTotalPhotos,
                                    successfulCount = if (snap.running && snap.photosWithFaces >= 0) snap.photosWithFaces else newFace.successfulCount,
                                    totalDetected = if (snap.running && snap.faces >= 0) snap.faces else newFace.totalDetected,
                                    failedCount = if (snap.running && snap.failed >= 0) snap.failed else newFace.failedCount,
                                    error = snap.error?.takeIf { it != "Cancelled" },
                                    itemsPerMinute = ipm,
                                    currentItemName = if (snap.running) snap.currentItemName else "",
                                    currentItemStatus = if (snap.running) snap.currentItemStatus else "",
                                    groupingStatus = if (snap.running) snap.groupingStatus else newFace.groupingStatus,
                                    activeEngineId = snap.engineId,
                                    detectionStage = if (snap.running) detStage else newFace.detectionStage,
                                    embeddingStage = if (snap.running) embStage else newFace.embeddingStage,
                                    clusteringStage = if (snap.running) cluStage else newFace.clusteringStage
                                )
                            }
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_FACE] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_FACE] = snap.running
                    }

                    snapshots[IndexingForegroundService.TASK_MODEL]?.let { snap ->
                        if (snap.engineId == YoloFaceConstants.ENGINE_ID) {
                            newYoloDownload = newYoloDownload.copy(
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
                                processed = if (snap.running && snap.total > 0) snap.processed else newLocation.processed,
                                locatedCount = if (snap.running && snap.located >= 0) snap.located else newLocation.locatedCount,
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
                                processed = if (snap.running && snap.total > 0) snap.processed else newSemantic.processed,
                                currentItemName = if (snap.running) snap.currentItemName else "",
                                error = snap.error?.takeIf { it != "Cancelled" }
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
                                error = snap.error
                            )
                        }
                        if (prevRunningByTask[IndexingForegroundService.TASK_SEMANTIC_MODEL] == true && !snap.running) anyFinished = true
                        prevRunningByTask[IndexingForegroundService.TASK_SEMANTIC_MODEL] = snap.running
                    }


                    state.copy(
                        ocr = newOcr,
                        ai = newAi,
                        semantic = newSemantic,
                        faceFinding = newFace,
                        yoloFaceFinding = newYoloFace,
                        location = newLocation,
                        modelDownload = newDownload,
                        yoloModelDownload = newYoloDownload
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
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        val state = _uiState.value
        val targetState = if (engineId == YoloFaceConstants.ENGINE_ID) state.yoloFaceFinding else state.faceFinding
        if (targetState.isRunning) {
            val paused = !targetState.isPaused
            if (engineId == YoloFaceConstants.ENGINE_ID) {
                _uiState.update { it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(isPaused = paused)) }
            } else {
                _uiState.update { it.copy(faceFinding = it.faceFinding.copy(isPaused = paused)) }
            }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_FACE) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_FACE)
            return
        }

        val faceCandidateMedia = if (FaceRecognitionSettings.isVideoRecognitionEnabled(context)) {
            currentAllMedia.ifEmpty { currentPhotos }
        } else {
            currentPhotos
        }
        if (faceCandidateMedia.isEmpty()) return

        val isInstalled = if (engineId == YoloFaceConstants.ENGINE_ID) state.engine.isYoloInstalled else state.engine.isBuffaloLInstalled

        // Only prevent concurrent face/model tasks on the shared face store; OCR and AI Vision can run concurrently.
        if (state.modelDownload.isDownloading || state.yoloModelDownload.isDownloading ||
            state.faceFinding.isRunning || state.yoloFaceFinding.isRunning
        ) return

        val scopedFacePhotos = FaceRecognitionSettings.filterMediaForFaceIndexing(context, faceCandidateMedia) { it.relativePath }
        val effectiveFaceTotal = scopedFacePhotos.size

        if (targetState.processed >= effectiveFaceTotal && effectiveFaceTotal > 0) {
            val modelVersion = if (engineId == YoloFaceConstants.ENGINE_ID) YoloFaceConstants.MODEL_VERSION else BuffaloLFaceEngine.MODEL_VERSION
            val strategyVersion = if (engineId == YoloFaceConstants.ENGINE_ID) FaceClustering.STRATEGY_VERSION else MANUAL_CLUSTERING_STRATEGY_VERSION.toString()
            viewModelScope.launch {
                val groupingRequired = withContext(Dispatchers.IO) {
                    faceStore.isGroupingRequired(engineId, modelVersion, strategyVersion)
                }
                if (groupingRequired) {
                    val dist = if (engineId == YoloFaceConstants.ENGINE_ID) _uiState.value.yoloClustering.clusterDistance else _uiState.value.clustering.clusterDistance
                    runFaceClustering(dist, engineId, force = true)
                } else {
                    clearAndRescanFaces(onNeedsModelDownload = { onNeedsModelDownload(true) }, engineId = engineId)
                }
            }
            return
        }

        if (!isInstalled) {
            rescanAllRequested = false
            onNeedsModelDownload(false)
            return
        }

        if (engineId == YoloFaceConstants.ENGINE_ID) {
            yoloFaceStartTimeMillis = System.currentTimeMillis()
            yoloFaceStartProcessed = state.yoloFaceFinding.processed
            _uiState.update { it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(isRunning = true, isPaused = false)) }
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
        val normalizedFolders = if (allFolders) emptySet() else folders.mapTo(HashSet()) { AiIndexingSettings.normalizeFolderPath(it) }
        AiIndexingSettings.setIndexAllFolders(context, allFolders)
        AiIndexingSettings.setSelectedFolders(context, normalizedFolders)
        val scopedCount = AiIndexingSettings.filterMediaForAiIndexing(context, currentPhotos) { it.relativePath }.size
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_AI)
        _uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    isAllFolders = allFolders,
                    selectedFolders = normalizedFolders,
                    scopedTotalPhotos = scopedCount,
                    error = null
                )
            )
        }
        refreshCounts()
    }

    fun setFaceIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        val state = _uiState.value
        if (state.faceFinding.isRunning || state.yoloFaceFinding.isRunning ||
            state.clustering.isClusteringRunning || state.yoloClustering.isClusteringRunning ||
            state.modelDownload.isDownloading || state.yoloModelDownload.isDownloading
        ) return
        val effectiveFolders = if (allFolders) emptySet() else folders.mapTo(HashSet()) { FaceRecognitionSettings.normalizeFolderPath(it) }
        FaceRecognitionSettings.setIndexAllFolders(context, allFolders)
        FaceRecognitionSettings.setSelectedFolders(context, effectiveFolders)
        val faceCandidateMedia = if (FaceRecognitionSettings.isVideoRecognitionEnabled(context)) {
            currentAllMedia.ifEmpty { currentPhotos }
        } else {
            currentPhotos
        }
        val scopedCount = FaceRecognitionSettings.filterMediaForFaceIndexing(context, faceCandidateMedia) { it.relativePath }.size
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_FACE)
        _uiState.update { s ->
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
        refreshCounts()
    }

    fun stopFaceFinding(engineId: String = YoloFaceConstants.ENGINE_ID) {
        optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_FACE)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_FACE)
        if (engineId == YoloFaceConstants.ENGINE_ID) {
            _uiState.update { it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(isRunning = false, isPaused = false, itemsPerMinute = 0)) }
        } else {
            _uiState.update { it.copy(faceFinding = it.faceFinding.copy(isRunning = false, isPaused = false, itemsPerMinute = 0)) }
        }
        refreshCounts()
    }

    fun clearAndRescanFaces(
        onNeedsModelDownload: () -> Unit,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        val state = _uiState.value
        // Location indexing can run concurrently with OCR, AI Vision, and Face Scan.

        val isInstalled = if (engineId == YoloFaceConstants.ENGINE_ID) state.engine.isYoloInstalled else state.engine.isBuffaloLInstalled
        if (!isInstalled) {
            rescanAllRequested = true
            onNeedsModelDownload()
            return
        }

        if (engineId == YoloFaceConstants.ENGINE_ID) {
            yoloFaceStartTimeMillis = System.currentTimeMillis()
            yoloFaceStartProcessed = 0
            _uiState.update { it.copy(yoloFaceFinding = it.yoloFaceFinding.copy(isRunning = true, isPaused = false)) }
        } else {
            faceStartTimeMillis = System.currentTimeMillis()
            faceStartProcessed = 0
            _uiState.update { it.copy(faceFinding = it.faceFinding.copy(isRunning = true, isPaused = false)) }
        }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_FACE] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startFace(context, rescanAll = true, engineId = engineId)
    }

    fun startModelDownload(
        force: Boolean = false,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        val state = _uiState.value
        if (state.modelDownload.isDownloading || state.yoloModelDownload.isDownloading ||
            state.faceFinding.isRunning || state.yoloFaceFinding.isRunning
        ) return

        if (engineId == YoloFaceConstants.ENGINE_ID) {
            _uiState.update {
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
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_MODEL] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.downloadModel(context, force, engineId = engineId)
    }

    fun cancelModelDownload(engineId: String = YoloFaceConstants.ENGINE_ID) {
        optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_MODEL)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_MODEL)
        if (engineId == YoloFaceConstants.ENGINE_ID) {
            _uiState.update {
                it.copy(yoloModelDownload = it.yoloModelDownload.copy(isDownloading = false, isPaused = false))
            }
        } else {
            _uiState.update {
                it.copy(modelDownload = it.modelDownload.copy(isDownloading = false, isPaused = false))
            }
        }
    }

    fun runFaceClustering(
        threshold: Float,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        force: Boolean = true
    ) {
        val state = _uiState.value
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

        _uiState.update {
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
                    val summaries: List<com.amresalehin.emregallery.people.data.FaceClusterSummary>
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

                    val availableFaces = faceStore.indexedFaceCount(engineId)
                    if (availableFaces <= 0) {
                        return@withContext ClusteringResult(
                            grouped = false,
                            peopleCount = 0,
                            faceCount = 0,
                            unassignedCount = 0,
                            summaries = emptyList()
                        )
                    }
                    faceStore.markGroupingPending(engineId, modelVersion, strategyVersion)
                    val peopleCount = faceStore.reclusterAll(threshold.toDouble(), engineId)
                    faceStore.ensurePersonCovers(engineId)
                    val finalCount = faceStore.faceEmbeddingCount(engineId, modelVersion)
                    faceStore.markGroupingCompleted(engineId, modelVersion, strategyVersion, peopleCount, finalCount)
                    IndexingStatusCountsCache.clear(context)
                    FaceStoreEvents.notifyAllUpdated()
                    ClusteringResult(
                        grouped = true,
                        peopleCount = peopleCount,
                        faceCount = faceStore.indexedFaceCount(engineId),
                        unassignedCount = faceStore.unassignedFaceCount(engineId, modelVersion),
                        summaries = faceStore.summaries(engineId)
                    )
                }

                val statusMessage = when {
                    result.faceCount <= 0 -> "No detected faces to cluster yet."
                    result.grouped -> "Grouped ${result.faceCount} faces into ${result.peopleCount} people."
                    else -> "People are already grouped (${result.peopleCount} people)."
                }
                val groupingStatus = "Grouping complete · ${result.peopleCount} people · ${result.unassignedCount} unassigned"
                _uiState.update {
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
                        faceStore.markGroupingFailed(engineId, modelVersion, strategyVersion, errorMsg)
                    }
                }
                FaceStoreEvents.notifyAllUpdated()
                _uiState.update {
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
                _uiState.update {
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
        val state = _uiState.value
        val clusteringState = if (engineId == YoloFaceConstants.ENGINE_ID) state.yoloClustering else state.clustering
        val findingState = if (engineId == YoloFaceConstants.ENGINE_ID) state.yoloFaceFinding else state.faceFinding
        if (clusteringState.isClusteringRunning || findingState.isRunning || findingState.isPaused) return
        if (IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_FACE)) return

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
                    IndexingStatusCountsCache.clear(context)
                    IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_FACE)
                }
                _uiState.update {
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
                refreshCounts()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val errorMsg = e.localizedMessage ?: "Failed to reset clusters"
                _uiState.update {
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
                _uiState.update {
                    if (engineId == YoloFaceConstants.ENGINE_ID) {
                        it.copy(yoloClustering = it.yoloClustering.copy(isClusteringRunning = false))
                    } else {
                        it.copy(clustering = it.clustering.copy(isClusteringRunning = false))
                    }
                }
            }
        }
    }

    // --- Tuning Settings ---

    fun updateDetectionConfidence(confidence: Float, engineId: String = YoloFaceConstants.ENGINE_ID) {
        val rounded = (confidence * 100).roundToInt() / 100f
        FaceRecognitionSettings.setDetectionConfidence(context, engineId, rounded)
        _uiState.update {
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
        _uiState.update {
            if (engineId == YoloFaceConstants.ENGINE_ID) {
                it.copy(yoloClustering = it.yoloClustering.copy(minGroupFaces = coerced))
            } else {
                it.copy(clustering = it.clustering.copy(minGroupFaces = coerced))
            }
        }
        FaceStoreEvents.notifyPeopleUpdated()
        refreshCounts()
    }

    fun updateClusterDistance(distance: Float, engineId: String = YoloFaceConstants.ENGINE_ID) {
        val rounded = (distance * 100).roundToInt() / 100f
        FaceRecognitionSettings.setRecognitionDistance(context, engineId, rounded)
        _uiState.update {
            if (engineId == YoloFaceConstants.ENGINE_ID) {
                it.copy(yoloClustering = it.yoloClustering.copy(clusterDistance = rounded))
            } else {
                it.copy(clustering = it.clustering.copy(clusterDistance = rounded))
            }
        }
    }

    // --- Location Actions ---

    fun toggleLocationIndexing() {
        val state = _uiState.value
        if (state.location.isRunning) {
            val paused = !state.location.isPaused
            _uiState.update { it.copy(location = it.location.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_LOCATION) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_LOCATION)
            return
        }
        if (!state.countsReady || currentPhotos.isEmpty()) return
        if (state.location.processed >= currentPhotos.size) return

        locationStartTimeMillis = System.currentTimeMillis()
        locationStartProcessed = state.location.processed
        _uiState.update { it.copy(location = it.location.copy(isRunning = true, isPaused = false)) }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_LOCATION] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startLocation(context, rescanAll = false)
    }

    fun stopLocationIndexing() {
        optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_LOCATION)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_LOCATION)
        _uiState.update { it.copy(location = it.location.copy(isRunning = false, isPaused = false)) }
        refreshCounts()
    }

    fun clearAndReindexLocation() {
        if (_uiState.value.location.isRunning) return
        IndexingStatusCountsCache.clear(context)
        locationStartTimeMillis = System.currentTimeMillis()
        locationStartProcessed = 0
        _uiState.update { it.copy(location = it.location.copy(isRunning = true, isPaused = false, processed = 0, locatedCount = 0)) }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_LOCATION] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startLocation(context, rescanAll = true)
    }

    // --- OCR Actions ---

    fun toggleOcr() {
        val state = _uiState.value
        if (state.ocr.isRunning) {
            val paused = !state.ocr.isPaused
            _uiState.update { it.copy(ocr = it.ocr.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_OCR) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_OCR)
            return
        }
        val ocrCandidateMedia = if (OcrIndexingSettings.isVideoOcrEnabled(context)) {
            currentAllMedia.ifEmpty { currentPhotos }
        } else {
            currentPhotos
        }
        if (ocrCandidateMedia.isEmpty()) return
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
        optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_OCR)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_OCR)
        _uiState.update { it.copy(ocr = it.ocr.copy(isRunning = false, isPaused = false)) }
        refreshCounts()
    }

    fun clearAndReindexOcr() {
        if (_uiState.value.ocr.isRunning) return
        val ocrCandidateMedia = if (OcrIndexingSettings.isVideoOcrEnabled(context)) {
            currentAllMedia.ifEmpty { currentPhotos }
        } else {
            currentPhotos
        }
        if (ocrCandidateMedia.isEmpty()) return
        ocrStartTimeMillis = System.currentTimeMillis()
        ocrStartProcessed = 0
        _uiState.update { it.copy(ocr = it.ocr.copy(isRunning = true, isPaused = false, processed = 0, failedCount = 0, error = null)) }
        IndexingStatusCountsCache.clear(context)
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

    fun clearOcrCache() {
        if (_uiState.value.ocr.isRunning) return
        // Cancel any in-flight full or OCR-only count refresh started before the clear
        // so a stale pre-clear snapshot cannot overwrite the cleared OCR counts.
        refreshCountsJob?.cancel()
        ocrCountsJob?.cancel()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                TesseractOcr.clearCachedResults(context)
                IndexingStatusCountsCache.clear(context)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
            }
            refreshCountsJob?.cancel()
            _uiState.update {
                it.copy(ocr = it.ocr.copy(processed = 0, cachedCount = 0, failedCount = 0, error = null))
            }
            refreshOcrCountsOnly()
        }
    }

    // Select which configured provider/model the AI Vision indexer (MEDIA_ANALYSIS slot) will use.
    fun selectAiProvider(providerId: String) {
        val ai = _uiState.value.ai
        if (ai.isRunning || ai.downloadingLocalVlmId != null) return
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_AI)
        _uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    selectedProviderId = providerId,
                    error = null
                )
            )
        }
        viewModelScope.launch {
            runCatching {
                aiPrefs.setFeatureProvider(AiFeatureSlot.MEDIA_ANALYSIS, providerId)
            }.onFailure { err ->
                _uiState.update { state ->
                    state.copy(ai = state.ai.copy(error = err.localizedMessage ?: err.message ?: "Unable to select provider."))
                }
            }
        }
    }

    // Download a general-vision GGUF model directly from the Vision Card Model Pill and route MEDIA_ANALYSIS to it.
    fun downloadLocalVlmForVision(
        model: com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModel = com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModel.LFM2_5_VL_450M
    ) {
        val ai = _uiState.value.ai
        if (ai.isRunning || ai.downloadingLocalVlmId != null || model.id in ai.installedLocalVlmIds) return
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_AI)
        _uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    downloadingLocalVlmId = model.id,
                    localVlmDownloadProgress = 0f,
                    error = null
                )
            )
        }
        localVlmDownloadJob?.cancel()
        localVlmDownloadJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager.downloadModel(
                        context = context,
                        model = model
                    ) { downloaded, total, _ ->
                        val prog = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                        _uiState.update { state ->
                            state.copy(ai = state.ai.copy(localVlmDownloadProgress = prog))
                        }
                    }
                }
                val providerId = com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.providerIdForModel(model)
                aiPrefs.setFeatureProvider(AiFeatureSlot.MEDIA_ANALYSIS, providerId)
                val localProfiles = withContext(Dispatchers.IO) {
                    com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.installedVisionProviderProfiles(context)
                }
                _uiState.update { state ->
                    val mergedProviders = (
                        localProfiles + state.ai.configuredProviders.filterNot {
                            com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl)
                        }
                    ).distinctBy { it.id }
                    state.copy(
                        ai = state.ai.copy(
                            configuredProviders = mergedProviders,
                            installedLocalVlmIds = state.ai.installedLocalVlmIds + model.id,
                            selectedProviderId = providerId,
                            hasApiKey = true,
                            downloadingLocalVlmId = null,
                            localVlmDownloadProgress = 1f,
                            error = null
                        )
                    )
                }
                com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.refreshModelInventory(context)
                com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.notifyModelInventoryChanged()
                refreshCounts()
            } catch (_: CancellationException) {
                _uiState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            downloadingLocalVlmId = null,
                            localVlmDownloadProgress = 0f
                        )
                    )
                }
            } catch (err: Throwable) {
                _uiState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            downloadingLocalVlmId = null,
                            localVlmDownloadProgress = 0f,
                            error = err.localizedMessage ?: err.message ?: "Failed to download ${model.shortName}."
                        )
                    )
                }
            } finally {
                localVlmDownloadJob = null
            }
        }
    }

    fun cancelLocalVlmDownloadForVision() {
        localVlmDownloadJob?.cancel()
        localVlmDownloadJob = null
        _uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    downloadingLocalVlmId = null,
                    localVlmDownloadProgress = 0f
                )
            )
        }
    }

    // --- AI Vision Actions ---

    private fun effectiveAiScopedTotal(state: IndexingStatusUiState): Int {
        if (state.ai.scopedTotalPhotos > 0) return state.ai.scopedTotalPhotos
        if (currentPhotos.isEmpty()) return 0
        return AiIndexingSettings.filterMediaForAiIndexing(context, currentPhotos) { it.relativePath }.size
    }

    fun toggleAiIndexing() {
        val state = _uiState.value
        if (state.ai.isRunning) {
            val paused = !state.ai.isPaused
            _uiState.update { it.copy(ai = it.ai.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_AI) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_AI)
            return
        }
        val scopedTotal = effectiveAiScopedTotal(state)
        if (scopedTotal <= 0 || !state.ai.hasApiKey || state.ai.downloadingLocalVlmId != null) return
        // AI Vision can run concurrently with OCR, Face Scan, and Location.
        if (state.ai.processed >= scopedTotal) return

        aiStartTimeMillis = System.currentTimeMillis()
        aiStartProcessed = state.ai.processed
        _uiState.update {
            it.copy(
                ai = it.ai.copy(
                    isRunning = true,
                    isPaused = false,
                    scopedTotalPhotos = scopedTotal,
                    error = null
                )
            )
        }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_AI] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startAi(context, rescanAll = false, retryFailedOnly = false)
    }

    fun stopAiIndexing() {
        optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_AI)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_AI)
        _uiState.update { it.copy(ai = it.ai.copy(isRunning = false, isPaused = false, itemsPerMinute = 0, currentItemName = "")) }
        refreshCounts()
    }

    fun clearAndReindexAi() {
        val state = _uiState.value
        val scopedTotal = effectiveAiScopedTotal(state)
        if (state.ai.isRunning || state.ai.downloadingLocalVlmId != null || !state.ai.hasApiKey || scopedTotal <= 0) return
        // AI Vision can run concurrently with OCR, Face Scan, and Location.
        IndexingStatusCountsCache.clear(context)
        aiStartTimeMillis = System.currentTimeMillis()
        aiStartProcessed = 0
        _uiState.update {
            it.copy(
                ai = it.ai.copy(
                    isRunning = true,
                    isPaused = false,
                    processed = 0,
                    failedCount = 0,
                    failedItems = emptyList(),
                    scopedTotalPhotos = scopedTotal,
                    error = null
                )
            )
        }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_AI] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startAi(context, rescanAll = true, retryFailedOnly = false)
    }

    fun retryFailedAi() {
        val state = _uiState.value
        if (!state.ai.hasApiKey || state.ai.isRunning || state.ai.downloadingLocalVlmId != null) return
        // AI Vision can run concurrently with OCR, Face Scan, and Location.
        aiStartTimeMillis = System.currentTimeMillis()
        aiStartProcessed = state.ai.processed
        _uiState.update { it.copy(ai = it.ai.copy(isRunning = true, isPaused = false, error = null)) }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_AI] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startAi(context, rescanAll = false, retryFailedOnly = true)
    }

    fun dismissAiError(clearFailed: Boolean = true) {
        if (_uiState.value.ai.isRunning) return
        _uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    error = null,
                    failedCount = if (clearFailed) 0 else state.ai.failedCount,
                    failedItems = if (clearFailed) emptyList() else state.ai.failedItems
                )
            )
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                if (clearFailed) {
                    aiStore.clearFailed()
                }
                IndexingStatusCountsCache.clear(context)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_AI)
            }
            refreshCounts()
        }
    }

    fun clearAiCache() {
        if (_uiState.value.ai.isRunning || _uiState.value.ai.downloadingLocalVlmId != null) return
        _uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    processed = 0,
                    failedCount = 0,
                    failedItems = emptyList(),
                    error = null
                )
            )
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                aiStore.clearAll()
                IndexingStatusCountsCache.clear(context)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_AI)
            }
            refreshCounts()
        }
    }

    // --- Semantic Search (CLIP ViT-B/32) Actions ---

    fun setSemanticModelProfile(profile: SemanticModelProfile) {
        val state = _uiState.value.semantic
        if (state.isRunning || state.isDownloadingModel || state.selectedProfile == profile) return
        SemanticIndexingSettings.setSelectedProfile(context, profile)
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SEMANTIC)
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SEMANTIC_MODEL)
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_KNOWLEDGE)
        val installed = SemanticModelManager.isInstalled(context, profile)
        _uiState.update {
            it.copy(
                semantic = it.semantic.copy(
                    selectedProfile = profile,
                    isModelInstalled = installed,
                    processed = 0,
                    failedCount = 0,
                    downloadBytes = 0L,
                    downloadTotalBytes = 0L,
                    error = null
                )
            )
        }
        com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEvents.notifyChanged()
        refreshCounts()
    }

    private fun effectiveSemanticScopedTotal(state: IndexingStatusUiState): Int {
        if (state.semantic.scopedTotalPhotos > 0) return state.semantic.scopedTotalPhotos
        val media = currentAllMedia.ifEmpty { currentPhotos }
        if (media.isEmpty()) return state.totalPhotos
        return SemanticIndexingSettings.filterMediaForSemanticIndexing(context, media) { it.relativePath }.size
    }

    fun setSemanticIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        if (_uiState.value.semantic.isRunning) return
        val effectiveFolders = if (allFolders) emptySet() else folders.mapTo(HashSet()) { SemanticIndexingSettings.normalizeFolderPath(it) }
        SemanticIndexingSettings.setIndexAllFolders(context, allFolders)
        SemanticIndexingSettings.setSelectedFolders(context, effectiveFolders)
        val media = currentAllMedia.ifEmpty { currentPhotos }
        val scopedCount = SemanticIndexingSettings.filterMediaForSemanticIndexing(context, media) { it.relativePath }.size
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SEMANTIC)
        _uiState.update { state ->
            state.copy(
                semantic = state.semantic.copy(
                    isAllFolders = allFolders,
                    selectedFolders = effectiveFolders,
                    scopedTotalPhotos = scopedCount,
                    error = null
                )
            )
        }
        refreshCounts()
    }

    fun downloadSemanticModel(force: Boolean = false) {
        val sem = _uiState.value.semantic
        if (sem.isDownloadingModel || sem.isRunning) return
        _uiState.update {
            it.copy(semantic = it.semantic.copy(isDownloadingModel = true, error = null))
        }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_SEMANTIC_MODEL] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.downloadSemanticModel(context, force = force)
    }

    fun stopSemanticModelDownload() {
        optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_SEMANTIC_MODEL)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_SEMANTIC_MODEL)
        _uiState.update {
            it.copy(
                semantic = it.semantic.copy(
                    isDownloadingModel = false,
                    downloadBytes = 0L,
                    downloadTotalBytes = 0L
                )
            )
        }
        refreshCounts()
    }

    fun toggleSemanticIndexing() {
        val fullState = _uiState.value
        val state = fullState.semantic
        if (state.isRunning) {
            val paused = !state.isPaused
            _uiState.update { it.copy(semantic = it.semantic.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_SEMANTIC)
            else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_SEMANTIC)
            return
        }
        val scopedTotal = effectiveSemanticScopedTotal(fullState)
        if (!state.isModelInstalled || scopedTotal <= 0) return
        if (state.processed >= scopedTotal) return
        _uiState.update {
            it.copy(
                semantic = it.semantic.copy(
                    isRunning = true,
                    isPaused = false,
                    scopedTotalPhotos = scopedTotal,
                    error = null
                )
            )
        }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_SEMANTIC] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startSemantic(context, rescanAll = false)
    }

    fun stopSemanticIndexing() {
        optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_SEMANTIC)
        optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_SEMANTIC_MODEL)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_SEMANTIC)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_SEMANTIC_MODEL)
        _uiState.update {
            it.copy(
                semantic = it.semantic.copy(
                    isRunning = false,
                    isPaused = false,
                    isDownloadingModel = false,
                    downloadBytes = 0L,
                    downloadTotalBytes = 0L,
                    currentItemName = ""
                )
            )
        }
        refreshCounts()
    }

    fun clearAndReindexSemantic() {
        val fullState = _uiState.value
        val state = fullState.semantic
        val scopedTotal = effectiveSemanticScopedTotal(fullState)
        if (state.isRunning || !state.isModelInstalled || scopedTotal <= 0) return
        IndexingStatusCountsCache.clear(context)
        _uiState.update {
            it.copy(
                semantic = it.semantic.copy(
                    isRunning = true,
                    isPaused = false,
                    processed = 0,
                    scopedTotalPhotos = scopedTotal,
                    error = null
                )
            )
        }
        optimisticGuardUntilByTask[IndexingForegroundService.TASK_SEMANTIC] = System.currentTimeMillis() + 1_500L
        IndexingForegroundService.startSemantic(context, rescanAll = true)
    }

    fun clearSemanticEmbeddings() {
        if (_uiState.value.semantic.isRunning) return
        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                semanticStore.clearForModel(profile.visionModelId)
                knowledgeStore.clearForModel(profile.knowledgeModelId)
                runCatching {
                    com.amresalehin.emregallery.intelligence.semantic.EmbeddingGraphCacheStore
                        .getInstance(context)
                        .clearAll()
                }
                com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.clearFastFingerprintCache()
                com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.invalidateCountCache()
                IndexingStatusCountsCache.clear(context)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SEMANTIC)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_KNOWLEDGE)
            }
            com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEvents.notifyChanged()
            refreshCounts()
        }
    }

    fun deleteSemanticModel() {
        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        stopSemanticIndexing()
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_KNOWLEDGE)
        _uiState.update { it.copy(semantic = it.semantic.copy(isModelInstalled = false, error = null)) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                SemanticModelManager.deleteModel(context, profile)
                IndexingStatusCountsCache.clear(context)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SEMANTIC_MODEL)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_KNOWLEDGE)
            }
            com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEvents.notifyChanged()
            refreshCounts()
        }
    }

}

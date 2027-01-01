package com.amresalehin.emre.gallery.viewer

import com.amresalehin.emre.core.ui.EmreTextField
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.RectF
import android.location.Geocoder
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.ai.ocr.PpOcrV5ScriptPack
import com.amresalehin.emre.ai.ocr.OcrLanguageResult
import com.amresalehin.emre.ai.ocr.OcrResultStatus
import com.amresalehin.emre.ai.ocr.TesseractOcr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import org.osmdroid.util.GeoPoint
import java.util.Locale
import com.amresalehin.emre.core.media.readMediaMetadata
import com.amresalehin.emre.core.preferences.shareMultipleMediaItems
import com.amresalehin.emre.people.data.DetectedMediaFace
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.FaceIndexingRepository
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.people.data.FaceStoreEvents
import com.amresalehin.emre.people.data.PersonSummary
import com.amresalehin.emre.people.data.StageState
import com.amresalehin.emre.people.data.StoredFace
import com.amresalehin.emre.people.engine.YoloFaceEngineFactory
import com.amresalehin.emre.people.engine.YoloFaceConstants
import com.amresalehin.emre.people.engine.FaceEngineRegistry
import com.amresalehin.emre.people.engine.FaceProcessingCoordinator
import com.amresalehin.emre.people.engine.FaceProcessingOperation
import com.amresalehin.emre.people.engine.RawFaceDetection
import com.amresalehin.emre.people.ui.AssignFacesSheet
import com.amresalehin.emre.people.ui.FaceBoundingBoxEditorDialog
import com.amresalehin.emre.metadata.MetadataEditorBottomSheet
import com.amresalehin.emre.metadata.MetadataExplorerBottomSheet
import com.amresalehin.emre.metadata.MetadataUndoHistoryDialog

/**
 * State holder for the media details drawer (metadata and OCR).
 */
@Stable
class ViewerDetailsState(
    val context: Context,
    val item: MediaItem,
    defaultOcrLanguages: Set<String>,
    initialOcrModel: String = "fast",
    defaultMlKitLanguages: Set<String> = setOf("latin"),
    defaultPpOcrScriptPacks: Set<String> = setOf("en"),
    defaultOcrEngine: String = "tesseract"
) {
    var metadata by mutableStateOf<Map<String, String>>(emptyMap())
    var ocrResults by mutableStateOf<List<OcrLanguageResult>>(emptyList())
    var ocrEngine by mutableStateOf(defaultOcrEngine)
    var vlmOcrModelId by mutableStateOf(
        runCatching {
            com.amresalehin.emre.ai.ocr.aireader.VlmModelManager.getSelectedModel(
                context.applicationContext ?: context
            ).id
        }.getOrDefault(com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel.DEFAULT.id)
    )
    val selectedOcrResults: List<OcrLanguageResult>
        get() {
            val isVlmOcr = ocrEngine.equals(com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.ENGINE_ID, ignoreCase = true) ||
                ocrEngine.equals("deep_read", ignoreCase = true) ||
                ocrEngine.equals("deepread", ignoreCase = true)
            if (isVlmOcr) {
                return com.amresalehin.emre.ai.ocr.filterOcrLanguageResults(
                    results = ocrResults,
                    engineId = com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.ENGINE_ID,
                    modelId = vlmOcrModelId,
                    languageCodes = setOf(com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.LANGUAGE_CODE)
                )
            }
            val isPpOcr = ocrEngine.equals("pp_ocrv5", ignoreCase = true) || ocrEngine.equals("ppocrv5", ignoreCase = true)
            val isMlKit = !isPpOcr && (ocrEngine.equals("google_mlkit", ignoreCase = true) || ocrEngine.equals("mlkit", ignoreCase = true))
            val engine = when {
                isPpOcr -> com.amresalehin.emre.ai.ocr.PpOcrV5Engine.ENGINE_ID
                isMlKit -> "google_mlkit"
                else -> "tesseract"
            }
            val model = when {
                isPpOcr -> com.amresalehin.emre.ai.ocr.PpOcrV5Engine.MODEL_ID
                isMlKit -> ""
                else -> ocrModel
            }
            val languages = when {
                isPpOcr -> ppOcrScriptPacks.toSet()
                isMlKit -> mlKitLanguages.toSet()
                else -> ocrLanguages.toSet()
            }
            return com.amresalehin.emre.ai.ocr.filterOcrLanguageResults(
                results = ocrResults,
                engineId = engine,
                modelId = model,
                languageCodes = languages
            )
        }
    val selectedOcrResult: OcrLanguageResult?
        get() = com.amresalehin.emre.ai.ocr.OcrMultilingualMerger.mergeMultilingualResults(selectedOcrResults)
    val ocrText: String
        get() = selectedOcrResult?.text.orEmpty()
    var ocrError by mutableStateOf<String?>(null)
    var ocrBusy by mutableStateOf(false)
    var vlmOcrBusy by mutableStateOf(false)
    var vlmOcrError by mutableStateOf<String?>(null)
    var aiOcrBusy by mutableStateOf(false)
    var aiOcrError by mutableStateOf<String?>(null)
    val aiOcrResult: OcrLanguageResult?
        get() = ocrResults.lastOrNull {
            it.engine.equals(com.amresalehin.emre.ai.ocr.aireader.AiOcrEnricher.ENGINE_ID, ignoreCase = true)
        }
    var ocrModel by mutableStateOf(initialOcrModel)
    val ocrLanguages = mutableStateListOf<String>().apply {
        addAll(if (defaultOcrLanguages.isNotEmpty()) defaultOcrLanguages else setOf("eng"))
    }
    val mlKitLanguages = mutableStateListOf<String>().apply {
        addAll(if (defaultMlKitLanguages.isNotEmpty()) defaultMlKitLanguages else setOf("latin"))
    }
    val ppOcrScriptPacks = mutableStateListOf<String>().apply {
        addAll(if (defaultPpOcrScriptPacks.isNotEmpty()) defaultPpOcrScriptPacks else PpOcrV5ScriptPack.DEFAULT_SELECTION)
    }

    suspend fun loadData() {
        metadata = withContext(Dispatchers.IO) {
            runCatching { readMediaMetadata(context, item) }.getOrDefault(emptyMap())
        }
        ocrResults = withContext(Dispatchers.IO) {
            TesseractOcr.readCachedResults(context, Uri.parse(item.uri))
        }
        vlmOcrModelId = withContext(Dispatchers.IO) {
            com.amresalehin.emre.ai.ocr.aireader.VlmModelManager.getSelectedModel(context).id
        }
        ocrError = null
        vlmOcrError = null
        aiOcrError = null
    }

    suspend fun runOcr(engine: String = "tesseract") {
        val isVlmOcr = engine.equals(com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.ENGINE_ID, ignoreCase = true) ||
            engine.equals("deep_read", ignoreCase = true) ||
            engine.equals("deepread", ignoreCase = true)
        if (isVlmOcr) {
            ocrEngine = com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.ENGINE_ID
            runVlmOcr()
            return
        }
        val isPpOcr = engine.equals("pp_ocrv5", ignoreCase = true) || engine.equals("ppocrv5", ignoreCase = true)
        val isMlKit = !isPpOcr && (engine.equals("google_mlkit", ignoreCase = true) || engine.equals("mlkit", ignoreCase = true))
        ocrEngine = when {
            isPpOcr -> com.amresalehin.emre.ai.ocr.PpOcrV5Engine.ENGINE_ID
            isMlKit -> "google_mlkit"
            else -> "tesseract"
        }
        val noSelection = when {
            isPpOcr -> ppOcrScriptPacks.isEmpty()
            isMlKit -> mlKitLanguages.isEmpty()
            else -> ocrLanguages.isEmpty()
        }
        if (ocrBusy || vlmOcrBusy || noSelection) return
        ocrBusy = true
        ocrError = null
        try {
            val (recognized, cached) = withContext(Dispatchers.IO) {
                val mediaUri = Uri.parse(item.uri)
                val recognized = if (item.isVideo) {
                    val model = com.amresalehin.emre.ai.ocr.TesseractModel.fromId(ocrModel)
                    val selectedCodes = when {
                        isPpOcr -> ppOcrScriptPacks.toList()
                        isMlKit -> mlKitLanguages.toList()
                        else -> ocrLanguages.toList()
                    }
                    com.amresalehin.emre.ai.ocr.VideoOcrRecognizer.recognizeVideo(
                        context = context,
                        uri = mediaUri,
                        durationMillis = item.durationMillis,
                        engineId = ocrEngine,
                        languageCodes = selectedCodes,
                        tesseractModel = model
                    )
                } else {
                    when {
                        isPpOcr -> com.amresalehin.emre.ai.ocr.PpOcrV5Engine.recognizeResults(context, mediaUri, ppOcrScriptPacks)
                        isMlKit -> com.amresalehin.emre.ai.ocr.MlKitOcr.recognizeResults(context, mediaUri, mlKitLanguages)
                        else -> {
                            val model = com.amresalehin.emre.ai.ocr.TesseractModel.fromId(ocrModel)
                            TesseractOcr.recognizeResults(context, mediaUri, ocrLanguages.toList(), model)
                        }
                    }
                }
                TesseractOcr.saveCachedResults(context, mediaUri, recognized)
                recognized to TesseractOcr.readCachedResults(context, mediaUri)
            }
            ocrResults = cached
            if (recognized.isNotEmpty() && recognized.all { it.status == OcrResultStatus.FAILED }) {
                ocrError = "All selected OCR recognizers failed. Individual errors are shown below."
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            ocrError = error.message ?: "OCR failed. Please try again."
        } finally {
            ocrBusy = false
        }
    }

    suspend fun runVlmOcr() {
        if (vlmOcrBusy || ocrBusy) return
        vlmOcrBusy = true
        vlmOcrError = null
        try {
            val selectedModel = com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel.fromId(vlmOcrModelId)
            val (result, cached) = withContext(Dispatchers.IO) {
                val mediaUri = Uri.parse(item.uri)
                val result = if (item.isVideo) {
                    com.amresalehin.emre.ai.ocr.VideoOcrRecognizer.recognizeVideo(
                        context = context,
                        uri = mediaUri,
                        durationMillis = item.durationMillis,
                        engineId = com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.ENGINE_ID,
                        languageCodes = listOf(com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.LANGUAGE_CODE),
                        vlmOcrModel = selectedModel
                    ).first()
                } else {
                    com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine.recognizeDocument(
                        context = context,
                        uri = mediaUri,
                        model = selectedModel
                    )
                }
                if (result.status != OcrResultStatus.FAILED) {
                    TesseractOcr.saveCachedResults(context, mediaUri, listOf(result))
                }
                result to TesseractOcr.readCachedResults(context, mediaUri)
            }
            ocrResults = cached
            if (result.status == OcrResultStatus.FAILED) {
                vlmOcrError = result.errorMessage ?: "AI Text Reader failed."
            }
        } catch (err: Exception) {
            if (err is kotlinx.coroutines.CancellationException) throw err
            vlmOcrError = err.message ?: "AI Text Reader failed."
        } finally {
            vlmOcrBusy = false
        }
    }

    suspend fun runAiOcrEnrichment(sourceText: String = ocrText) {
        if (aiOcrBusy || ocrBusy || vlmOcrBusy || sourceText.isBlank()) return
        aiOcrBusy = true
        aiOcrError = null
        try {
            val (result, cached) = withContext(Dispatchers.IO) {
                val mediaUri = Uri.parse(item.uri)
                val enrichment = com.amresalehin.emre.ai.ocr.aireader.AiOcrEnricher.enrichTextWithConfiguredProvider(
                    context = context,
                    rawOcrText = sourceText
                )
                val result = com.amresalehin.emre.ai.ocr.aireader.AiOcrEnricher.toOcrLanguageResult(enrichment)
                if (result.status != OcrResultStatus.FAILED) {
                    TesseractOcr.saveCachedResults(context, mediaUri, listOf(result))
                }
                result to TesseractOcr.readCachedResults(context, mediaUri)
            }
            ocrResults = cached
            if (result.status == OcrResultStatus.FAILED) {
                aiOcrError = result.errorMessage ?: "AI OCR enrichment failed."
            }
        } catch (err: Exception) {
            if (err is kotlinx.coroutines.CancellationException) throw err
            aiOcrError = err.message ?: "AI OCR enrichment failed."
        } finally {
            aiOcrBusy = false
        }
    }

    fun copyOcrText(result: OcrLanguageResult? = selectedOcrResult) {
        val selectedText = result?.takeIf { it.hasText }?.text ?: return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Recognized text", selectedText))
    }
}

@Composable
fun rememberViewerDetailsState(
    item: MediaItem,
    defaultOcrLanguages: Set<String>,
    defaultOcrModel: String = "fast",
    defaultMlKitLanguages: Set<String> = setOf("latin"),
    defaultPpOcrScriptPacks: Set<String> = PpOcrV5ScriptPack.DEFAULT_SELECTION,
    defaultOcrEngine: String = "tesseract"
): ViewerDetailsState {
    val context = LocalContext.current
    val state = remember(item.uri) {
        ViewerDetailsState(context, item, defaultOcrLanguages, defaultOcrModel, defaultMlKitLanguages, defaultPpOcrScriptPacks, defaultOcrEngine)
    }

    // Keep the viewer's editable controls aligned with the shared preferences
    // without recreating the state holder or reloading cached OCR results.
    LaunchedEffect(defaultOcrLanguages, defaultOcrModel, defaultMlKitLanguages, defaultPpOcrScriptPacks, defaultOcrEngine) {
        if (!state.ocrBusy) {
            state.ocrLanguages.clear()
            state.ocrLanguages.addAll(defaultOcrLanguages.ifEmpty { setOf("eng") })
            state.ocrModel = defaultOcrModel
            state.mlKitLanguages.clear()
            state.mlKitLanguages.addAll(defaultMlKitLanguages.ifEmpty { setOf("latin") })
            state.ppOcrScriptPacks.clear()
            state.ppOcrScriptPacks.addAll(defaultPpOcrScriptPacks.ifEmpty { PpOcrV5ScriptPack.DEFAULT_SELECTION })
            state.ocrEngine = defaultOcrEngine
        }
    }

    LaunchedEffect(item.uri) {
        state.loadData()
    }

    LaunchedEffect(item.uri) {
        com.amresalehin.emre.ai.ocr.OcrSyncEvents.mutatedUris.collect { mutatedUri ->
            if (mutatedUri == null || mutatedUri == item.uri) {
                state.ocrResults = withContext(Dispatchers.IO) {
                    TesseractOcr.readCachedResults(context, Uri.parse(item.uri))
                }
            }
        }
    }

    LaunchedEffect(state) {
        com.amresalehin.emre.ai.ocr.OcrSyncEvents.selectedVlmOcrModelId.collect { modelId ->
            if (modelId != null) {
                state.vlmOcrModelId = withContext(Dispatchers.IO) {
                    com.amresalehin.emre.ai.ocr.aireader.VlmModelManager.getSelectedModel(context).id
                }
            }
        }
    }

    return state
}

private data class FaceStateSnapshot(
    val allFaces: List<DetectedMediaFace>,
    val visibleFaces: List<DetectedMediaFace>,
    val info: FaceClusterStore.MediaIndexedInfo?,
    val groupingRequired: Boolean,
    val groupingError: String?
)

/**
 * Native Android media detail drawer implemented with Material 3 ModalBottomSheet.
 * Features native gestures, partial expansion, flinging, nested scrolling, scrim, and dismissal.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerDetailsDrawer(
    item: MediaItem,
    items: List<MediaItem>,
    customAlbums: List<CustomAlbum>,
    customTags: Set<String>,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onAddTo: () -> Unit,
    onToggleBin: () -> Unit,
    onShowMore: () -> Unit,
    onOpenMap: () -> Unit,
    onAddTag: (String) -> Unit,
    isBin: Boolean,
    defaultOcrLanguages: Set<String> = setOf("eng"),
    defaultOcrModel: String = "fast",
    defaultMlKitLanguages: Set<String> = setOf("latin"),
    defaultPpOcrScriptPacks: Set<String> = PpOcrV5ScriptPack.DEFAULT_SELECTION,
    defaultOcrEngine: String = "tesseract",
    onOpenPerson: ((personId: String, engineId: String) -> Unit)? = null,
    onAddTags: (Collection<String>) -> Unit = { tags -> tags.forEach(onAddTag) },
    onAddToNamedAlbum: (Collection<String>) -> Unit = {},
    onOpenAiSettings: (() -> Unit)? = null,
    onOpenTag: (String) -> Unit = {},
    onSearchColor: ((String) -> Unit)? = null,
    onOpenAlbum: (String) -> Unit = {},
    onOpenRelatedMedia: ((String) -> Unit)? = null,
    onSeekVideo: ((Long) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val detailsState = rememberViewerDetailsState(item, defaultOcrLanguages, defaultOcrModel, defaultMlKitLanguages, defaultPpOcrScriptPacks, defaultOcrEngine)
    val ocrPreferences = remember(context) {
        com.amresalehin.emre.core.preferences.PreferencesRepository.getInstance(context.applicationContext)
    }
    fun persistOcrSettings() {
        val engine = detailsState.ocrEngine
        val model = detailsState.ocrModel
        val tesseractLanguages = detailsState.ocrLanguages.toSet()
        val mlKitLanguages = detailsState.mlKitLanguages.toSet()
        val ppOcrScriptPacks = detailsState.ppOcrScriptPacks.toSet()
        coroutineScope.launch {
            ocrPreferences.setOcrEngine(engine)
            ocrPreferences.setOcrModel(model)
            ocrPreferences.setOcrLanguages(tesseractLanguages)
            ocrPreferences.setMlKitLanguages(mlKitLanguages)
            ocrPreferences.setPpOcrScriptPacks(ppOcrScriptPacks)
        }
    }

    var selectedTab by rememberSaveable(item.uri) { mutableStateOf(DetailDrawerTab.OVERVIEW) }
    var explorerMetadata by remember(item.uri) { mutableStateOf<com.amresalehin.emre.metadata.UnifiedMediaMetadata?>(null) }
    var explorerInitialNamespace by remember(item.uri) { mutableStateOf<com.amresalehin.emre.metadata.MetadataNamespace?>(null) }
    var editorMetadata by remember(item.uri) { mutableStateOf<com.amresalehin.emre.metadata.UnifiedMediaMetadata?>(null) }
    var showMetadataUndoHistory by remember { mutableStateOf(false) }
    val mediaByUri = remember(items) { items.associateBy { it.uri } }
    val restoreVersion by com.amresalehin.emre.backup.BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    val faceStore = remember(context, restoreVersion) { FaceClusterStore.getInstance(context.applicationContext) }
    var faceReloadKey by remember { mutableIntStateOf(0) }
    val appContext = remember(context) { context.applicationContext ?: context }
    val rawActiveEngineId by remember(appContext) {
        FaceRecognitionSettings.activeEngineFlow(appContext)
    }.collectAsStateWithLifecycle()
    val faceModelStatus by remember(appContext) {
        FaceRecognitionSettings.faceModelStatusFlow(appContext)
    }.collectAsStateWithLifecycle()
    val serviceTaskStates by IndexingForegroundService.taskStates.collectAsStateWithLifecycle()
    val serviceModelSnap = serviceTaskStates[IndexingForegroundService.TASK_MODEL]
    val activeEngineId = FaceRecognitionSettings.normalizeEngineId(rawActiveEngineId)
    var selectedDrawerEngineId by rememberSaveable(activeEngineId) { mutableStateOf(activeEngineId) }
    LaunchedEffect(activeEngineId) {
        selectedDrawerEngineId = activeEngineId
    }
    val factory = remember(selectedDrawerEngineId) {
        FaceEngineRegistry.getFactory(selectedDrawerEngineId)
    }

    val initialCachedFaces = remember(item.uri, selectedDrawerEngineId, restoreVersion) {
        faceStore.getCachedFacesForMedia(item.uri, selectedDrawerEngineId)
    }
    val initialCachedInfo = remember(item.uri, selectedDrawerEngineId, restoreVersion) {
        faceStore.getCachedMediaIndexedInfo(item.uri, selectedDrawerEngineId)
    }
    val initialCachedGrouping = remember(selectedDrawerEngineId, restoreVersion) {
        faceStore.getCachedGroupingRequired(selectedDrawerEngineId)
    }
    var detectedFaces by remember(item.uri, selectedDrawerEngineId, restoreVersion) {
        mutableStateOf(initialCachedFaces.orEmpty())
    }
    var allDetectedFaces by remember(item.uri, selectedDrawerEngineId, restoreVersion) {
        mutableStateOf(initialCachedFaces.orEmpty())
    }
    var mediaIndexInfo by remember(item.uri, selectedDrawerEngineId, restoreVersion) {
        mutableStateOf(initialCachedInfo.second)
    }
    var groupingRequired by remember(item.uri, selectedDrawerEngineId, restoreVersion) {
        mutableStateOf(initialCachedGrouping ?: false)
    }
    var groupingError by remember(item.uri, selectedDrawerEngineId, restoreVersion) { mutableStateOf<String?>(null) }
    var isLoadingIndexInfo by remember(item.uri, selectedDrawerEngineId, restoreVersion) {
        mutableStateOf(initialCachedFaces == null && !initialCachedInfo.first)
    }

    var singleScanJob by remember(item.uri, selectedDrawerEngineId) { mutableStateOf<Job?>(null) }
    var scanPhase by remember(item.uri, selectedDrawerEngineId) { mutableStateOf<String?>(null) }
    var lastScanError by remember(item.uri, selectedDrawerEngineId) { mutableStateOf<String?>(null) }
    DisposableEffect(item.uri, selectedDrawerEngineId) {
        onDispose {
            singleScanJob?.cancel()
            singleScanJob = null
            scanPhase = null
        }
    }
    var showErrorDetailsDialog by remember { mutableStateOf(false) }
    var showFaceChooserDialog by remember { mutableStateOf(false) }
    val isProcessingActive by FaceProcessingCoordinator.isProcessingActive.collectAsStateWithLifecycle()
    LaunchedEffect(isProcessingActive) {
        if (isProcessingActive) {
            showFaceChooserDialog = false
        }
    }
    val isServiceDownloadingSelectedModel = serviceModelSnap?.running == true &&
        FaceRecognitionSettings.normalizeEngineId(serviceModelSnap.engineId) == selectedDrawerEngineId
    val isInstallingModel = isServiceDownloadingSelectedModel
    val modelInstallProgress = if (isServiceDownloadingSelectedModel) {
        val stageLabel = serviceModelSnap?.stage.orEmpty()
            .ifBlank { "downloading" }
            .replaceFirstChar { it.uppercase() }
        val pct = serviceModelSnap?.processed?.coerceIn(0, 100) ?: 0
        if (pct > 0) "$stageLabel ($pct%)" else "$stageLabel..."
    } else null

    val faceRefreshGeneration = remember(item.uri, selectedDrawerEngineId, restoreVersion) { AtomicInteger(0) }
    LaunchedEffect(item.uri, faceReloadKey, selectedDrawerEngineId, factory, restoreVersion) {
        suspend fun refreshFaceState() {
            val request = faceRefreshGeneration.incrementAndGet()
            val snapshot = withContext(Dispatchers.IO) {
                val allFaces = faceStore.facesForMedia(item.uri, selectedDrawerEngineId)
                val info = faceStore.getMediaIndexedInfo(item.uri, selectedDrawerEngineId)
                val strategy = factory.clusteringStrategy
                val needsGrouping = strategy?.let {
                    faceStore.isGroupingRequired(selectedDrawerEngineId, factory.modelVersion, it.strategyVersion)
                } ?: false
                val error = strategy?.let {
                    faceStore.groupingFailure(selectedDrawerEngineId, factory.modelVersion, it.strategyVersion)
                }
                val visibleFaces = if (item.isVideo) {
                    val bestByPerson = LinkedHashMap<String, DetectedMediaFace>()
                    val unassigned = mutableListOf<DetectedMediaFace>()
                    for (face in allFaces) {
                        val pid = face.personId?.takeIf { it.isNotBlank() }
                        if (pid == null) {
                            unassigned += face
                        } else {
                            val prev = bestByPerson[pid]
                            if (prev == null ||
                                (prev.displayName.isBlank() && face.displayName.isNotBlank()) ||
                                (prev.portraitMediaUri.isNullOrBlank() && !face.portraitMediaUri.isNullOrBlank())
                            ) {
                                bestByPerson[pid] = face
                            }
                        }
                    }
                    bestByPerson.values.toList() + unassigned
                } else {
                    allFaces
                }
                FaceStateSnapshot(allFaces, visibleFaces, info, needsGrouping, error)
            }
            if (request == faceRefreshGeneration.get()) {
                allDetectedFaces = snapshot.allFaces
                detectedFaces = snapshot.visibleFaces
                mediaIndexInfo = snapshot.info
                groupingRequired = snapshot.groupingRequired
                groupingError = snapshot.groupingError
                isLoadingIndexInfo = false
            }
        }

        kotlinx.coroutines.coroutineScope {
            launch {
                merge(
                    FaceStoreEvents.mediaUpdates
                        .filter { it.isBlank() || it == item.uri }
                        .map { Unit },
                    FaceStoreEvents.peopleUpdates
                ).collectLatest {
                    refreshFaceState()
                }
            }
            // Start the initial read only after the merged update collector has subscribed.
            refreshFaceState()
        }
    }

    var resumeCheckTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeCheckTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isModelInstalled = faceModelStatus.isInstalled(selectedDrawerEngineId)
    LaunchedEffect(selectedDrawerEngineId, faceReloadKey, isProcessingActive, restoreVersion, resumeCheckTick, isServiceDownloadingSelectedModel) {
        withContext(Dispatchers.IO) {
            FaceRecognitionSettings.refreshModelStatus(appContext)
        }
    }

    val startScan: (Boolean) -> Unit = { lowThreshold ->
        val retryGroupingOnlyPreflight = groupingError != null || groupingRequired
        if (singleScanJob?.isActive == true || item.isVideo || FaceProcessingCoordinator.isBusy(context)) {
            // mutex: active scan or busy
        } else if (!isModelInstalled && !retryGroupingOnlyPreflight) {
            // missing dependencies
        } else {
            lastScanError = null
            scanPhase = "Initializing..."
            singleScanJob = coroutineScope.launch {
                val scanHandle = FaceProcessingCoordinator.beginOperation(
                    operationId = "viewer_single_scan_${item.uri}",
                    type = FaceProcessingOperation.SCANNING,
                    engineId = selectedDrawerEngineId,
                    description = "Scanning single photo"
                )
                try {
                    val retryGroupingOnly = groupingError != null || groupingRequired
                    val threshold = if (lowThreshold) FaceRecognitionSettings.LOW_DETECTION_CONFIDENCE_THRESHOLD else FaceRecognitionSettings.detectionConfidence(context, selectedDrawerEngineId)
                    val repo = FaceIndexingRepository(context.applicationContext, factory)
                    repo.indexNewMedia(
                        media = listOf(item),
                        store = faceStore,
                        forceRescanUris = if (retryGroupingOnly) emptySet() else setOf(item.uri),
                        targetUrisOnly = setOf(item.uri),
                        detectionThreshold = threshold,
                        onProgress = { progress ->
                            scanPhase = when {
                                progress.clusteringStage.state == StageState.RUNNING -> "Clustering..."
                                progress.currentItemStatus.isNotBlank() -> progress.currentItemStatus
                                progress.embeddingStage.state == StageState.RUNNING -> "Generating embeddings..."
                                progress.detectionStage.state == StageState.RUNNING -> "Detecting faces..."
                                else -> "Processing..."
                            }
                        }
                    )
                    faceReloadKey++
                } catch (e: CancellationException) {
                    scanPhase = null
                } catch (e: Exception) {
                    val msg = e.localizedMessage ?: e.message ?: "Failed to scan photo"
                    lastScanError = msg
                    withContext(Dispatchers.IO) {
                        faceStore.markMediaFailed(item.uri, selectedDrawerEngineId, msg)
                    }
                    faceReloadKey++
                } finally {
                    scanHandle.close()
                    singleScanJob = null
                    scanPhase = null
                }
            }
        }
    }

    val cancelScan: () -> Unit = {
        if (isServiceDownloadingSelectedModel) {
            IndexingForegroundService.cancel(appContext, IndexingForegroundService.TASK_MODEL)
        }
        singleScanJob?.cancel()
        singleScanJob = null
        scanPhase = null
    }

    val installModel: () -> Unit = {
        if (!isInstallingModel && !FaceProcessingCoordinator.isBusy(appContext)) {
            IndexingForegroundService.downloadModel(
                context = appContext,
                force = true,
                engineId = selectedDrawerEngineId
            )
        }
    }

    val isScanning = singleScanJob?.isActive == true
    val faceUiState = remember(
        selectedDrawerEngineId,
        factory,
        isModelInstalled,
        isInstallingModel,
        modelInstallProgress,
        isScanning,
        scanPhase,
        detectedFaces,
        mediaIndexInfo,
        lastScanError,
        isLoadingIndexInfo,
        groupingRequired,
        groupingError,
        allDetectedFaces
    ) {
        val detectedCount = maxOf(mediaIndexInfo?.faceCount ?: 0, allDetectedFaces.size)
        when {
            isScanning -> ViewerFaceUiState(
                state = ViewerFaceState.IN_PROGRESS,
                progressPhase = scanPhase ?: "Scanning photo...",
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId
            )
            isInstallingModel -> ViewerFaceUiState(
                state = ViewerFaceState.IN_PROGRESS,
                progressPhase = modelInstallProgress ?: "Installing model...",
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId
            )
            detectedFaces.isNotEmpty() -> ViewerFaceUiState(
                state = ViewerFaceState.COMPLETED_FACES_FOUND,
                faces = detectedFaces,
                progressPhase = if (groupingRequired) "$detectedCount faces found · waiting to be grouped" else null,
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId,
                isModelInstalled = isModelInstalled
            )
            mediaIndexInfo?.let { it.status == "done" && it.faceCount == 0 } == true && detectedFaces.isEmpty() -> ViewerFaceUiState(
                state = ViewerFaceState.COMPLETED_NO_FACES,
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId,
                isModelInstalled = isModelInstalled
            )
            groupingError != null -> ViewerFaceUiState(
                state = ViewerFaceState.FAILED,
                errorMessage = "Grouping failed: $groupingError",
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId,
                groupingFailure = true,
                isModelInstalled = isModelInstalled
            )
            groupingRequired && detectedCount > 0 -> ViewerFaceUiState(
                state = ViewerFaceState.WAITING_FOR_GROUPING,
                progressPhase = "$detectedCount faces found · waiting to be grouped",
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId,
                isModelInstalled = isModelInstalled
            )
            detectedCount > 0 -> ViewerFaceUiState(
                state = ViewerFaceState.GROUPING_INCOMPLETE,
                progressPhase = "$detectedCount faces found · waiting for a person group",
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId,
                isModelInstalled = isModelInstalled
            )
            !isModelInstalled -> ViewerFaceUiState(
                state = ViewerFaceState.MODEL_MISSING,
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId,
                isModelInstalled = false
            )
            isLoadingIndexInfo -> ViewerFaceUiState(
                state = ViewerFaceState.NOT_INDEXED,
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId
            )
            lastScanError != null && detectedFaces.isEmpty() && groupingError == null -> ViewerFaceUiState(
                state = ViewerFaceState.FAILED,
                errorMessage = lastScanError,
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId
            )
            mediaIndexInfo?.status == "failed" -> ViewerFaceUiState(
                state = ViewerFaceState.FAILED,
                errorMessage = mediaIndexInfo?.errorMessage ?: "Face scan failed for this photo",
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId
            )
            else -> ViewerFaceUiState(
                state = ViewerFaceState.NOT_INDEXED,
                engineName = factory.displayName,
                engineId = selectedDrawerEngineId
            )
        }
    }

    val overviewListState = rememberLazyListState()
    val actionsListState = rememberLazyListState()

    var showAddLocationDialog by remember { mutableStateOf(false) }
    var showAiLocationDialog by remember { mutableStateOf(false) }
    var showAddTagDialog by remember { mutableStateOf(false) }
    var renamingFace by remember { mutableStateOf<DetectedMediaFace?>(null) }
    var showManualFaceBoxDialog by remember { mutableStateOf(false) }
    var pendingManualFaceBounds by remember { mutableStateOf<RectF?>(null) }
    var manualTagPeople by remember(selectedDrawerEngineId, restoreVersion) { mutableStateOf<List<PersonSummary>>(emptyList()) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            )
        },
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
                .imePadding()
        ) {
            DetailDrawerHeader(
                item = item,
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it }
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                when (selectedTab) {
                    DetailDrawerTab.OVERVIEW -> {
                        OverviewTabContent(
                            item = item,
                            ocrResult = detailsState.selectedOcrResult,
                            onSeekVideo = onSeekVideo,
                            onCloseDrawer = onClose,
                            onCopyOcrText = { detailsState.copyOcrText() },
                            customAlbums = customAlbums,
                            customTags = customTags,
                            detectedFaces = detectedFaces,
                            metadata = detailsState.metadata,
                            onOpenMap = onOpenMap,
                            onAddToAlbum = onAddTo,
                            onAddTag = { showAddTagDialog = true },
                            onEditLocation = { showAddLocationDialog = true },
                            onEstimateLocation = { showAiLocationDialog = true },
                            onConfirmEstimatedLocation = {
                                coroutineScope.launch {
                                    withContext(Dispatchers.IO) {
                                        val cache = PhotoMapLocationCache.getInstance(context.applicationContext)
                                        val existing = cache.get(item.uri)
                                        val pt = existing?.point
                                        if (pt != null) {
                                            val acc = existing.accuracyMeters ?: 50.0
                                            cache.save(
                                                uri = item.uri,
                                                point = pt,
                                                source = "user_confirmed_ai_cached",
                                                accuracyMeters = acc
                                            )
                                            com.amresalehin.emre.gallery.map.UserConfirmedAnchorStore.getInstance(context.applicationContext)
                                                .recordConfirmations(
                                                    listOf(
                                                        com.amresalehin.emre.gallery.map.UserConfirmedAnchorStore.ConfirmedAnchorRecord(
                                                            mediaUri = item.uri,
                                                            latitude = pt.latitude,
                                                            longitude = pt.longitude,
                                                            accuracyMeters = acc,
                                                            placeName = detailsState.metadata["location_place"],
                                                            sourceKey = "cached_ai",
                                                            confirmedAtMillis = System.currentTimeMillis()
                                                        )
                                                    )
                                                )
                                        }
                                    }
                                    detailsState.loadData()
                                }
                            },
                            onRejectEstimatedLocation = {
                                coroutineScope.launch {
                                    withContext(Dispatchers.IO) {
                                        val cache = PhotoMapLocationCache.getInstance(context.applicationContext)
                                        val existing = cache.get(item.uri)
                                        val pt = existing?.point
                                        if (pt != null) {
                                            com.amresalehin.emre.gallery.map.UserConfirmedAnchorStore.getInstance(context.applicationContext)
                                                .recordRejection(
                                                    mediaUri = item.uri,
                                                    latitude = pt.latitude,
                                                    longitude = pt.longitude,
                                                    suppressRadiusMeters = maxOf(
                                                        com.amresalehin.emre.gallery.map.UserConfirmedAnchorStore.DEFAULT_SUPPRESS_RADIUS_METERS,
                                                        existing.accuracyMeters ?: 1_500.0
                                                    )
                                                )
                                        }
                                        cache.deleteBatch(listOf(item.uri))
                                    }
                                    detailsState.loadData()
                                }
                            },
                            listState = overviewListState,
                            faceUiState = faceUiState,
                            selectedEngineId = selectedDrawerEngineId,
                            onSelectEngine = { newEngine ->
                                if (!FaceProcessingCoordinator.isBusy(context)) {
                                    val switched = FaceRecognitionSettings.setActiveEngine(appContext, newEngine)
                                    if (switched) {
                                        selectedDrawerEngineId = newEngine
                                    }
                                }
                            },
                            onScanThisPhoto = { startScan(false) },
                            onCancelScan = cancelScan,
                            onRescanPhoto = { startScan(false) },
                            onRescanLowThreshold = { startScan(true) },
                            onInstallModel = installModel,
                            onRetryScan = { startScan(false) },
                            onViewErrorDetails = { showErrorDetailsDialog = true },
                            onEditTagOrPerson = {
                                if (!FaceProcessingCoordinator.isBusy(context)) {
                                    if (detectedFaces.size == 1) {
                                        val f = detectedFaces.first()
                                        coroutineScope.launch {
                                            if (FaceProcessingCoordinator.isBusy(context)) return@launch
                                            val resolvedPersonId = if (!f.personId.isNullOrBlank()) {
                                                f.personId
                                            } else {
                                                withContext(Dispatchers.IO) {
                                                    FaceProcessingCoordinator.runIfIdle {
                                                        faceStore.ensurePersonForFace(
                                                            mediaUri = f.mediaUri,
                                                            faceIndex = f.faceIndex,
                                                            engineId = f.engineId.ifBlank { selectedDrawerEngineId }
                                                        )
                                                    }
                                                }
                                            }
                                            if (!resolvedPersonId.isNullOrBlank() && !FaceProcessingCoordinator.isBusy(context)) {
                                                onClose()
                                                onOpenPerson?.invoke(resolvedPersonId, f.engineId.ifBlank { selectedDrawerEngineId })
                                            }
                                        }
                                    } else if (detectedFaces.size > 1) {
                                        if (!FaceProcessingCoordinator.isBusy(context)) {
                                            showFaceChooserDialog = true
                                        }
                                    } else {
                                        showAddTagDialog = true
                                    }
                                }
                            },
                            onFaceClick = { face ->
                                if (!FaceProcessingCoordinator.isBusy(context)) {
                                    coroutineScope.launch {
                                        if (FaceProcessingCoordinator.isBusy(context)) return@launch
                                        val resolvedPersonId = if (!face.personId.isNullOrBlank()) {
                                            face.personId
                                        } else {
                                            withContext(Dispatchers.IO) {
                                                FaceProcessingCoordinator.runIfIdle {
                                                    faceStore.ensurePersonForFace(
                                                        mediaUri = face.mediaUri,
                                                        faceIndex = face.faceIndex,
                                                        engineId = face.engineId.ifBlank { selectedDrawerEngineId }
                                                    )
                                                }
                                            }
                                        }
                                        if (!resolvedPersonId.isNullOrBlank() && !FaceProcessingCoordinator.isBusy(context)) {
                                            onClose()
                                            onOpenPerson?.invoke(resolvedPersonId, face.engineId.ifBlank { selectedDrawerEngineId })
                                        }
                                    }
                                }
                            },
                            onAddTags = onAddTags,
                            onAddToNamedAlbum = onAddToNamedAlbum,
                            onOpenTag = onOpenTag,
                            onSearchColor = onSearchColor,
                            onOpenAlbum = onOpenAlbum,
                            onOpenRelatedMedia = onOpenRelatedMedia,
                            onOpenAiSettings = onOpenAiSettings?.let { openSettings ->
                                {
                                    onClose()
                                    openSettings()
                                }
                            }
                        )
                    }
                    DetailDrawerTab.ACTIONS -> {
                        ActionsTabContent(
                            item = item,
                            customTags = customTags,
                            detectedFaces = detectedFaces,
                            metadata = detailsState.metadata,
                            detailsState = detailsState,
                            onOcrSettingsChanged = { persistOcrSettings() },
                            onRenameFaceClick = { renamingFace = it },
                            onRescanPhoto = { startScan(false) },
                            onTagFace = if (!item.isVideo) {
                                { showManualFaceBoxDialog = true }
                            } else {
                                null
                            },
                            allMediaByUri = mediaByUri,
                            onOpenMetadataExplorer = { meta ->
                                explorerInitialNamespace = null
                                explorerMetadata = meta
                            },
                            onOpenProvenanceExplorer = { meta ->
                                explorerInitialNamespace = com.amresalehin.emre.metadata.resolveProvenanceInitialNamespace(meta)
                                explorerMetadata = meta
                            },
                            onOpenMetadataEditor = { meta -> editorMetadata = meta },
                            onOpenMetadataUndoHistory = { showMetadataUndoHistory = true },
                            onPrivacyShare = {
                                coroutineScope.launch {
                                    val scrubbedUri = withContext(Dispatchers.IO) {
                                        com.amresalehin.emre.metadata.MetadataPrivacyScrubber
                                            .createScrubbedShareUri(context, item)
                                    }
                                    if (scrubbedUri != null) {
                                        shareMultipleMediaItems(context, listOf(item.copy(uri = scrubbedUri.toString())))
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            "Could not strip metadata for privacy share.",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            listState = actionsListState
                        )
                    }
                }
            }
        }
    }

    // AI Location Estimation Dialog
    if (showAiLocationDialog) {
        com.amresalehin.emre.gallery.map.ViewerAiLocationEstimateDialog(
            item = item,
            onDismiss = { showAiLocationDialog = false },
            onApplyToMap = { _ ->
                // ViewerAiLocationEstimateDialog already saved as user_confirmed_ai_* and handles dismissal
                // after optional one-tap propagation to visually matching photos.
                coroutineScope.launch {
                    detailsState.loadData()
                }
            },
            onApplyToExif = { est ->
                showAiLocationDialog = false
                com.amresalehin.emre.gallery.map.AiLocationEstimationManager.applyEstimates(
                    context = context.applicationContext,
                    mediaByUri = mapOf(item.uri to item),
                    estimates = listOf(est),
                    writeToFileMode = com.amresalehin.emre.metadata.MetadataWriteMode.AUTO,
                    onCompleted = {
                        coroutineScope.launch { detailsState.loadData() }
                    }
                )
            }
        )
    }

    // Add Location Dialog
    if (showAddLocationDialog) {
        var locationInput by remember(item.uri) { mutableStateOf("") }
        var isGeocoding by remember(item.uri) { mutableStateOf(false) }
        var geocodeError by remember(item.uri) { mutableStateOf<String?>(null) }
        var geocodeJob by remember(item.uri) { mutableStateOf<Job?>(null) }
        DisposableEffect(item.uri) {
            onDispose {
                geocodeJob?.cancel()
                geocodeJob = null
            }
        }
        AlertDialog(
            onDismissRequest = {
                geocodeJob?.cancel()
                geocodeJob = null
                showAddLocationDialog = false
            },
            title = { Text("Add location") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter a place name, city, or coordinates:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    EmreTextField(
                        value = locationInput,
                        onValueChange = {
                            locationInput = it
                            geocodeError = null
                        },
                        label = { Text("Location name") },
                        singleLine = true,
                        isError = geocodeError != null,
                        supportingText = geocodeError?.let { err -> { Text(err) } },
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = {
                            geocodeJob?.cancel()
                            geocodeJob = null
                            showAddLocationDialog = false
                            onOpenMap()
                        },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Select on map")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val input = locationInput.trim()
                        if (input.isNotEmpty()) {
                            val targetUri = item.uri
                            isGeocoding = true
                            geocodeError = null
                            geocodeJob?.cancel()
                            geocodeJob = coroutineScope.launch {
                                try {
                                    val point = withContext(Dispatchers.IO) {
                                        val geocoder = runCatching {
                                            @Suppress("DEPRECATION")
                                            Geocoder(context.applicationContext, Locale.getDefault()).getFromLocationName(input, 1)
                                        }.getOrNull()?.firstOrNull()

                                        val resolved = if (geocoder != null) {
                                            GeoPoint(geocoder.latitude, geocoder.longitude)
                                        } else {
                                            val parts = input.split(",").mapNotNull { it.trim().toDoubleOrNull() }
                                            if (parts.size >= 2) GeoPoint(parts[0], parts[1]) else null
                                        }
                                        if (resolved != null) {
                                            PhotoMapLocationCache.getInstance(context.applicationContext).save(targetUri, resolved)
                                        }
                                        resolved
                                    }

                                    if (point != null) {
                                        val updated = detailsState.metadata.toMutableMap()
                                        updated["location"] = input
                                        updated["latitude"] = point.latitude.toString()
                                        updated["longitude"] = point.longitude.toString()
                                        detailsState.metadata = updated
                                        showAddLocationDialog = false
                                    } else {
                                        geocodeError = "Could not find coordinates. Enter a more specific place or latitude, longitude."
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } finally {
                                    isGeocoding = false
                                }
                            }
                        }
                    },
                    enabled = !isGeocoding && locationInput.isNotBlank()
                ) {
                    if (isGeocoding) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Save")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    geocodeJob?.cancel()
                    geocodeJob = null
                    showAddLocationDialog = false
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Add Tag Dialog
    if (showAddTagDialog) {
        var tagInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddTagDialog = false },
            title = { Text("Add tag") },
            text = {
                EmreTextField(
                    value = tagInput,
                    onValueChange = { tagInput = it },
                    label = { Text("Tag name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = tagInput.trim()
                        if (trimmed.isNotEmpty()) {
                            onAddTag(trimmed)
                            showAddTagDialog = false
                        }
                    },
                    enabled = tagInput.isNotBlank()
                ) {
                    Text("Add")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddTagDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Rename / Manage Person Dialog
    val currentRenamingFace = renamingFace
    if (currentRenamingFace != null) {
        val face = currentRenamingFace
        val personId = face.personId.orEmpty()
        var nameInput by remember(face) {
            val initial = if (face.displayName.isBlank() || face.displayName.equals("Unknown", ignoreCase = true)) "" else face.displayName
            mutableStateOf(initial)
        }
        AlertDialog(
            onDismissRequest = { renamingFace = null },
            title = {
                Text(if (face.displayName.isBlank() || face.displayName.equals("Unknown", ignoreCase = true)) "Name this person" else "Person details")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    EmreTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("Person name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = {
                            if (FaceProcessingCoordinator.isBusy(context)) return@TextButton
                            coroutineScope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        faceStore.removeFaceFromPerson(face.mediaUri, face.faceIndex, engineId = face.engineId)
                                    }
                                    faceReloadKey++
                                    renamingFace = null
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    android.widget.Toast.makeText(
                                        context,
                                        "Could not remove face: ${e.localizedMessage ?: "unknown error"}",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        enabled = !isProcessingActive,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                    ) {
                        Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Remove face from this person")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (FaceProcessingCoordinator.isBusy(context)) return@Button
                        val cleanName = nameInput.trim()
                        if (cleanName.isNotEmpty() && personId.isNotBlank()) {
                            coroutineScope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        faceStore.renamePerson(personId, cleanName)
                                    }
                                    faceReloadKey++
                                    renamingFace = null
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    android.widget.Toast.makeText(
                                        context,
                                        "Could not rename person: ${e.localizedMessage ?: "unknown error"}",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    },
                    enabled = !isProcessingActive && nameInput.isNotBlank() && personId.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingFace = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showErrorDetailsDialog) {
        val err = lastScanError ?: mediaIndexInfo?.errorMessage ?: "Unknown error"
        FaceErrorDetailsDialog(
            errorMessage = err,
            engineName = factory.displayName,
            onDismiss = { showErrorDetailsDialog = false }
        )
    }

    if (showFaceChooserDialog && detectedFaces.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showFaceChooserDialog = false },
            title = { Text("Select person to name") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    detectedFaces.forEach { face ->
                        val isNamed = face.displayName.isNotBlank() && !face.displayName.equals("Unknown", ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isProcessingActive) {
                                    if (FaceProcessingCoordinator.isBusy(context)) return@clickable
                                    showFaceChooserDialog = false
                                    coroutineScope.launch {
                                        if (FaceProcessingCoordinator.isBusy(context)) return@launch
                                        val resolvedPersonId = if (!face.personId.isNullOrBlank()) {
                                            face.personId
                                        } else {
                                            withContext(Dispatchers.IO) {
                                                FaceProcessingCoordinator.runIfIdle {
                                                    faceStore.ensurePersonForFace(
                                                        mediaUri = face.mediaUri,
                                                        faceIndex = face.faceIndex,
                                                        engineId = face.engineId.ifBlank { selectedDrawerEngineId }
                                                    )
                                                }
                                            }
                                        }
                                        if (!resolvedPersonId.isNullOrBlank() && !FaceProcessingCoordinator.isBusy(context)) {
                                            onClose()
                                            onOpenPerson?.invoke(resolvedPersonId, face.engineId.ifBlank { selectedDrawerEngineId })
                                        }
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    FaceCropThumbnail(
                                        mediaUri = face.portraitMediaUri ?: face.mediaUri,
                                        faceIndex = face.portraitFaceIndex ?: face.faceIndex,
                                        engineId = face.engineId,
                                        contentDescription = if (isNamed) face.displayName else "Person",
                                        modifier = Modifier.fillMaxSize().clip(CircleShape)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = if (isNamed) face.displayName else "Name this person",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFaceChooserDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showManualFaceBoxDialog) {
        val placeholderFace = remember(item.uri, selectedDrawerEngineId) {
            StoredFace(
                mediaUri = item.uri,
                faceIndex = -1,
                clusterId = "",
                embedding = FloatArray(0),
                boxLeft = 0f,
                boxTop = 0f,
                boxRight = 0f,
                boxBottom = 0f,
                confidence = 1f,
                quality = 1f,
                engineId = selectedDrawerEngineId
            )
        }
        FaceBoundingBoxEditorDialog(
            face = placeholderFace,
            title = "Tag face",
            confirmLabel = "Next",
            onDismiss = { showManualFaceBoxDialog = false },
            onSave = { left, top, right, bottom ->
                showManualFaceBoxDialog = false
                pendingManualFaceBounds = RectF(left, top, right, bottom)
                coroutineScope.launch(Dispatchers.IO) {
                    val loaded = faceStore.loadVisiblePeopleCached(selectedDrawerEngineId)
                    withContext(Dispatchers.Main) {
                        manualTagPeople = loaded
                    }
                }
            }
        )
    }

    val manualBounds = pendingManualFaceBounds
    if (manualBounds != null) {
        AssignFacesSheet(
            faceCount = 1,
            allPeople = manualTagPeople,
            onDismiss = { pendingManualFaceBounds = null },
            onAssignToExisting = { targetPerson ->
                val bounds = manualBounds
                val engId = selectedDrawerEngineId
                val targetUri = item.uri
                pendingManualFaceBounds = null
                coroutineScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            val embedded = runCatching {
                                val engFactory = FaceEngineRegistry.getFactory(engId)
                                if (engFactory != null && engFactory.isInstalled(context)) {
                                    val threshold = FaceRecognitionSettings.detectionConfidence(context, engId)
                                    engFactory.create(context, threshold).use { engine ->
                                        engine.embedFaces(
                                            android.net.Uri.parse(targetUri),
                                            listOf(RawFaceDetection(faceIndex = 0, bounds = bounds))
                                        ).firstOrNull()?.embedding
                                    }
                                } else null
                            }.getOrNull()
                            faceStore.addManualFaceTag(
                                mediaUri = targetUri,
                                left = bounds.left,
                                top = bounds.top,
                                right = bounds.right,
                                bottom = bounds.bottom,
                                targetPersonId = targetPerson.id,
                                rawEmbedding = embedded,
                                engineId = engId
                            )
                        }
                        faceReloadKey++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(
                            context,
                            "Could not tag face: ${e.localizedMessage ?: "unknown error"}",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            },
            onCreateNewPerson = { newName ->
                val bounds = manualBounds
                val engId = selectedDrawerEngineId
                val targetUri = item.uri
                pendingManualFaceBounds = null
                coroutineScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            val embedded = runCatching {
                                val engFactory = FaceEngineRegistry.getFactory(engId)
                                if (engFactory != null && engFactory.isInstalled(context)) {
                                    val threshold = FaceRecognitionSettings.detectionConfidence(context, engId)
                                    engFactory.create(context, threshold).use { engine ->
                                        engine.embedFaces(
                                            android.net.Uri.parse(targetUri),
                                            listOf(RawFaceDetection(faceIndex = 0, bounds = bounds))
                                        ).firstOrNull()?.embedding
                                    }
                                } else null
                            }.getOrNull()
                            faceStore.addManualFaceTag(
                                mediaUri = targetUri,
                                left = bounds.left,
                                top = bounds.top,
                                right = bounds.right,
                                bottom = bounds.bottom,
                                newPersonName = newName,
                                rawEmbedding = embedded,
                                engineId = engId
                            )
                        }
                        faceReloadKey++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(
                            context,
                            "Could not tag face: ${e.localizedMessage ?: "unknown error"}",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
    }

    explorerMetadata?.let { meta ->
        MetadataExplorerBottomSheet(
            item = item,
            initialMetadata = meta,
            initialNamespace = explorerInitialNamespace,
            onDismiss = {
                explorerMetadata = null
                explorerInitialNamespace = null
            },
            onEditClick = {
                explorerMetadata = null
                explorerInitialNamespace = null
                editorMetadata = meta
            }
        )
    }

    editorMetadata?.let { meta ->
        MetadataEditorBottomSheet(
            items = listOf(item),
            initialMetadata = meta,
            onDismiss = { editorMetadata = null },
            onApplied = { _, summary ->
                coroutineScope.launch {
                    detailsState.loadData()
                }
                android.widget.Toast.makeText(context, "Applied: $summary", android.widget.Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (showMetadataUndoHistory) {
        MetadataUndoHistoryDialog(
            allMediaByUri = mediaByUri,
            onDismiss = { showMetadataUndoHistory = false },
            onReverted = { count ->
                coroutineScope.launch {
                    detailsState.loadData()
                }
                android.widget.Toast.makeText(context, "Reverted $count item(s)", android.widget.Toast.LENGTH_SHORT).show()
            }
        )
    }
}

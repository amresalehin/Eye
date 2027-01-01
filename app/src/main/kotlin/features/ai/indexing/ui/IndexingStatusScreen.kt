package com.amresalehin.emre.ai.indexing

import com.amresalehin.emre.people.data.FaceRecognitionSettings
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.AppNotifications
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material3.*
import androidx.compose.ui.text.font.FontWeight
import com.amresalehin.emre.people.engine.BuffaloLFaceEngine
import com.amresalehin.emre.people.data.EngineComparisonResult
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.ai.ocr.TesseractOcr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.amresalehin.emre.core.media.hasNotificationPermission
import com.amresalehin.emre.core.media.isNotificationChannelEnabled
import com.amresalehin.emre.core.media.openNotificationSettings
import com.amresalehin.emre.ai.connections.KnowledgeGraphIndexingCard
import com.amresalehin.emre.ai.ocr.OcrEnrichCard
import com.amresalehin.emre.ai.ocr.OcrIndexingCard
import com.amresalehin.emre.ai.speech.SpeechIndexingCard
import com.amresalehin.emre.people.ui.FaceRecognitionCard
import com.amresalehin.emre.gallery.map.LocationEstimationIndexingCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IndexingStatusScreen(
    media: List<MediaItem>,
    ocrLanguages: Set<String>,
    ocrModel: String = "fast",
    ocrEngine: String = "tesseract",
    mlKitLanguages: Set<String> = setOf("latin"),
    ppOcrScriptPacks: Set<String> = setOf("en"),
    onModelChange: ((String) -> Unit)? = null,
    onEngineChange: ((String) -> Unit)? = null,
    onToggleLanguage: ((String) -> Unit)? = null,
    onToggleMlKitLanguage: ((String) -> Unit)? = null,
    onTogglePpOcrScriptPack: ((String) -> Unit)? = null,
    onOpenMap: (() -> Unit)? = null,
    onOpenAiSettings: (() -> Unit)? = null,
    isMediaRefreshing: Boolean = false,
    onRefreshMedia: (() -> Unit)? = null,
    onBack: () -> Unit,
    viewModel: IndexingStatusViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember(media, ocrEngine, ocrModel, mlKitLanguages, ppOcrScriptPacks) {
        viewModel.syncImmediateSnapshot(media, ocrEngine, ocrModel, mlKitLanguages, ppOcrScriptPacks)
        true
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val restoreVersion by com.amresalehin.emre.backup.BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    val faceStore = remember(context, restoreVersion) { FaceClusterStore.getInstance(context.applicationContext) }

    var activeTargetEngineId by remember { mutableStateOf(BuffaloLFaceEngine.ENGINE_ID) }
    var showFaceScanOptions by remember { mutableStateOf(false) }
    var showModelRequiredDialog by remember { mutableStateOf(false) }
    var showComparisonDialog by remember { mutableStateOf(false) }
    var comparisonResult by remember { mutableStateOf<EngineComparisonResult?>(null) }
    var manualRefreshTick by remember { mutableIntStateOf(0) }

    val availableFolders = remember(media) {
        media.filterNot { it.isVideo }
            .groupBy { FaceRecognitionSettings.normalizeFolderPath(it.relativePath) }
            .map { (path, items) ->
                FaceFolderInfo(
                    path = path,
                    name = path.substringAfterLast('/').ifBlank { "Internal storage" },
                    photoCount = items.size,
                    coverUri = items.firstOrNull()?.uri
                )
            }
            .sortedByDescending { it.photoCount }
    }

    val ocrAvailableFolders = remember(media, uiState.ocr.includeVideos) {
        val candidates = if (uiState.ocr.includeVideos) media else media.filterNot { it.isVideo }
        candidates
            .groupBy { com.amresalehin.emre.ai.ocr.OcrIndexingSettings.normalizeFolderPath(it.relativePath) }
            .map { (path, items) ->
                FaceFolderInfo(
                    path = path,
                    name = path.substringAfterLast('/').ifBlank { "Internal storage" },
                    photoCount = items.size,
                    coverUri = items.firstOrNull()?.uri
                )
            }
            .sortedByDescending { it.photoCount }
    }

    // Keep indexing notification permission & channel status synchronized with system settings
    val lifecycleOwner = LocalLifecycleOwner.current
    var indexingNotificationsEnabled by remember {
        mutableStateOf(isNotificationChannelEnabled(context, AppNotifications.CHANNEL_INDEXING))
    }
    var notificationRequestedInScreen by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                indexingNotificationsEnabled = isNotificationChannelEnabled(context, AppNotifications.CHANNEL_INDEXING)
                manualRefreshTick++
                viewModel.refreshCounts()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        notificationRequestedInScreen = true
        indexingNotificationsEnabled = isNotificationChannelEnabled(context, AppNotifications.CHANNEL_INDEXING)
    }

    fun enableIndexingNotifications() {
        val hasPerm = hasNotificationPermission(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPerm) {
            var cur: Context = context
            var hostActivity: Activity? = null
            while (cur is ContextWrapper) {
                if (cur is Activity) {
                    hostActivity = cur
                    break
                }
                cur = cur.baseContext
            }
            val permanentlyDenied = notificationRequestedInScreen && hostActivity != null &&
                !ActivityCompat.shouldShowRequestPermissionRationale(hostActivity, Manifest.permission.POST_NOTIFICATIONS)
            if (permanentlyDenied) {
                openNotificationSettings(context)
            } else {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            openNotificationSettings(context, AppNotifications.CHANNEL_INDEXING)
        }
    }

    LaunchedEffect(media, ocrLanguages, ocrModel, ocrEngine, mlKitLanguages, ppOcrScriptPacks) {
        viewModel.setMedia(media, ocrLanguages, ocrModel, ocrEngine, mlKitLanguages, ppOcrScriptPacks)
    }

    val pageBackground = MaterialTheme.colorScheme.background
    val cardBackground = MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(
        1.dp,
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )
    val numberFormat = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        // Main scrollable content with two simple cards
        val indexingHaptic = LocalHapticFeedback.current
        val indexingPullRefreshState = rememberPullToRefreshState()
        val isRefreshingIndexing = uiState.isRefreshing || isMediaRefreshing
        PullToRefreshBox(
            isRefreshing = isRefreshingIndexing,
            onRefresh = {
                indexingHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (!isRefreshingIndexing) {
                    indexingNotificationsEnabled = isNotificationChannelEnabled(context, AppNotifications.CHANNEL_INDEXING)
                    manualRefreshTick++
                    onRefreshMedia?.invoke()
                    viewModel.refreshCounts(userInitiated = true)
                }
            },
            modifier = Modifier.fillMaxSize(),
            state = indexingPullRefreshState,
            indicator = {}
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.statusBarsPadding())
            Spacer(Modifier.height(56.dp))

            if (!indexingNotificationsEnabled) {
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                    color = cardBackground,
                    border = cardBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Notifications,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Notifications off",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Enable for progress and quick controls",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = ::enableIndexingNotifications,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                        ) {
                            Text("Enable", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            // 1. OCR Indexing & Configuration Card
            OcrIndexingCard(
                totalPhotos = uiState.totalPhotos,
                ocrState = uiState.ocr,
                ocrLanguages = ocrLanguages,
                countsReady = uiState.countsReady,
                cardBackground = cardBackground,
                cardBorder = cardBorder,
                numberFormat = numberFormat,
                onToggleOcr = viewModel::toggleOcr,
                onStopOcr = viewModel::stopOcr,
                onReindexOcr = viewModel::clearAndReindexOcr,
                onEngineChange = { newEngine ->
                    viewModel.setOcrEngine(newEngine)
                    onEngineChange?.invoke(newEngine)
                },
                onModelChange = { newModel ->
                    viewModel.setOcrModel(newModel)
                    onModelChange?.invoke(newModel)
                },
                onToggleLanguage = { code ->
                    onToggleLanguage?.invoke(code)
                },
                onToggleMlKitLanguage = { code ->
                    onToggleMlKitLanguage?.invoke(code)
                },
                onTogglePpOcrScriptPack = { code ->
                    onTogglePpOcrScriptPack?.invoke(code)
                },
                onVlmOcrModelChange = viewModel::refreshOcrCountsOnly,
                availableFolders = ocrAvailableFolders,
                onToggleFolder = { folderPath ->
                    val isAll = uiState.ocr.isAllFolders
                    val availablePaths = ocrAvailableFolders.mapTo(HashSet()) { it.path }
                    val currentSelected = uiState.ocr.selectedFolders.filterTo(HashSet()) { it in availablePaths }
                    if (isAll) {
                        viewModel.setOcrIndexingFolders(allFolders = false, folders = setOf(folderPath))
                    } else {
                        val next = if (folderPath in currentSelected) currentSelected - folderPath
                            else currentSelected + folderPath
                        if (next.isEmpty() || (availablePaths.isNotEmpty() && next.size >= availablePaths.size)) {
                            viewModel.setOcrIndexingFolders(allFolders = true, folders = emptySet())
                        } else {
                            viewModel.setOcrIndexingFolders(allFolders = false, folders = next)
                        }
                    }
                },
                onSelectAllFolders = {
                    viewModel.setOcrIndexingFolders(allFolders = true, folders = emptySet())
                },
                onClearCache = viewModel::clearOcrCache
            )

            // 1a. OCR Enrich Card
            OcrEnrichCard(
                cardBackground = cardBackground,
                cardBorder = cardBorder,
                numberFormat = numberFormat,
                onOpenAiSettings = onOpenAiSettings,
                refreshTrigger = manualRefreshTick
            )

            // 1b. AI Vision Batch Indexing Card
            AiIndexingCard(
                totalPhotos = uiState.totalPhotos,
                aiState = uiState.ai,
                countsReady = uiState.countsReady,
                cardBackground = cardBackground,
                cardBorder = cardBorder,
                numberFormat = numberFormat,
                onToggleAi = viewModel::toggleAiIndexing,
                onStopAi = viewModel::stopAiIndexing,
                onReindexAi = viewModel::clearAndReindexAi,
                onRetryFailedAi = viewModel::retryFailedAi,
                onClearCache = viewModel::clearAiCache,
                onSelectProvider = viewModel::selectAiProvider,
                onDownloadLocalVlm = viewModel::downloadLocalVlmForVision,
                onCancelLocalVlmDownload = viewModel::cancelLocalVlmDownloadForVision,
                onDismissError = { viewModel.dismissAiError(clearFailed = true) },
                onOpenAiSettings = onOpenAiSettings,
                availableFolders = availableFolders,
                onToggleFolder = { folderPath ->
                    val availablePaths = availableFolders
                        .mapTo(HashSet()) { com.amresalehin.emre.ai.settings.AiIndexingSettings.normalizeFolderPath(it.path) }
                    val normalizedTarget = com.amresalehin.emre.ai.settings.AiIndexingSettings.normalizeFolderPath(folderPath)
                    val isAll = uiState.ai.isAllFolders
                    val currentSelected = uiState.ai.selectedFolders
                        .map { com.amresalehin.emre.ai.settings.AiIndexingSettings.normalizeFolderPath(it) }
                        .filterTo(HashSet()) { it in availablePaths }
                    if (isAll) {
                        if (availablePaths.size <= 1) {
                            viewModel.setAiIndexingFolders(allFolders = true, folders = emptySet())
                        } else {
                            viewModel.setAiIndexingFolders(allFolders = false, folders = setOf(normalizedTarget))
                        }
                    } else {
                        val newSelected = if (normalizedTarget in currentSelected) {
                            currentSelected - normalizedTarget
                        } else {
                            currentSelected + normalizedTarget
                        }
                        if (newSelected.isEmpty() || newSelected.size >= availablePaths.size) {
                            viewModel.setAiIndexingFolders(allFolders = true, folders = emptySet())
                        } else {
                            viewModel.setAiIndexingFolders(allFolders = false, folders = newSelected)
                        }
                    }
                },
                onSelectAllFolders = {
                    viewModel.setAiIndexingFolders(allFolders = true, folders = emptySet())
                }
            )

            // 1c. On-Device Semantic Search (CLIP ViT-B/32) Card
            SemanticIndexingCard(
                totalPhotos = uiState.totalPhotos,
                semanticState = uiState.semantic,
                countsReady = uiState.countsReady,
                cardBackground = cardBackground,
                cardBorder = cardBorder,
                numberFormat = numberFormat,
                onDownloadModel = viewModel::downloadSemanticModel,
                onToggleSemantic = viewModel::toggleSemanticIndexing,
                onStopSemantic = viewModel::stopSemanticIndexing,
                onReindexSemantic = viewModel::clearAndReindexSemantic,
                onClearEmbeddings = viewModel::clearSemanticEmbeddings,
                onDeleteModel = viewModel::deleteSemanticModel,
                onSelectProfile = viewModel::setSemanticModelProfile,
                availableFolders = availableFolders,
                onToggleFolder = { folderPath ->
                    val isAll = uiState.semantic.isAllFolders
                    val normalizedTarget = com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings.normalizeFolderPath(folderPath)
                    val availablePaths = availableFolders.mapTo(HashSet()) {
                        com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings.normalizeFolderPath(it.path)
                    }
                    val currentSelected = uiState.semantic.selectedFolders
                        .map { com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings.normalizeFolderPath(it) }
                        .filterTo(HashSet()) { it in availablePaths }
                    if (isAll) {
                        if (availablePaths.size <= 1) {
                            viewModel.setSemanticIndexingFolders(allFolders = true, folders = emptySet())
                        } else {
                            viewModel.setSemanticIndexingFolders(allFolders = false, folders = setOf(normalizedTarget))
                        }
                    } else {
                        val next = if (normalizedTarget in currentSelected) currentSelected - normalizedTarget
                            else currentSelected + normalizedTarget
                        if (next.isEmpty() || (availablePaths.isNotEmpty() && next.size >= availablePaths.size)) {
                            viewModel.setSemanticIndexingFolders(allFolders = true, folders = emptySet())
                        } else {
                            viewModel.setSemanticIndexingFolders(allFolders = false, folders = next)
                        }
                    }
                },
                onSelectAllFolders = {
                    viewModel.setSemanticIndexingFolders(allFolders = true, folders = emptySet())
                }
            )

            // 2. Face Recognition (Finding & Clustering) Card
            FaceRecognitionCard(
                totalPhotos = uiState.totalPhotos,
                faceFindingState = uiState.faceFinding,
                engineState = uiState.engine,
                modelDownloadState = uiState.modelDownload,
                clusteringState = uiState.clustering,
                yoloFaceFindingState = uiState.yoloFaceFinding,
                yoloModelDownloadState = uiState.yoloModelDownload,
                yoloClusteringState = uiState.yoloClustering,
                countsReady = uiState.countsReady,
                cardBackground = cardBackground,
                cardBorder = cardBorder,
                numberFormat = numberFormat,
                onConfidenceChange = viewModel::updateDetectionConfidence,
                onMinGroupFacesChange = viewModel::updateMinGroupFaces,
                onClusterDistanceChange = viewModel::updateClusterDistance,
                onToggleFaceFinding = { eng ->
                    activeTargetEngineId = eng
                    viewModel.toggleFaceFinding(
                        onNeedsModelDownload = { showModelRequiredDialog = true },
                        engineId = eng
                    )
                },
                onStopFaceFinding = { eng -> viewModel.stopFaceFinding(eng) },
                onRescanRequested = { eng ->
                    activeTargetEngineId = eng
                    showFaceScanOptions = true
                },
                onDownloadModel = { force, eng ->
                    activeTargetEngineId = eng
                    viewModel.startModelDownload(force, eng)
                },
                onCancelDownload = { eng -> viewModel.cancelModelDownload(eng) },
                onDeleteModel = { eng -> viewModel.deleteFaceModels(eng) },
                onClusterFaces = { threshold, eng -> viewModel.runFaceClustering(threshold, eng) },
                onResetClusters = { eng -> viewModel.resetFaceClusters(eng) },
                onRetryFailedFaces = { eng -> viewModel.retryFailedFaces(eng) },
                availableFolders = availableFolders,
                onToggleFolder = { folderPath ->
                    val isAll = uiState.faceFinding.isAllFolders
                    val availablePaths = availableFolders.mapTo(HashSet()) { it.path }
                    val currentSelected = uiState.faceFinding.selectedFolders.filterTo(HashSet()) { it in availablePaths }
                    if (isAll) {
                        viewModel.setFaceIndexingFolders(allFolders = false, folders = setOf(folderPath))
                    } else {
                        val newSelected = if (folderPath in currentSelected) {
                            currentSelected - folderPath
                        } else {
                            currentSelected + folderPath
                        }
                        if (newSelected.isEmpty() || (availablePaths.isNotEmpty() && newSelected.size >= availablePaths.size)) {
                            viewModel.setFaceIndexingFolders(allFolders = true, folders = emptySet())
                        } else {
                            viewModel.setFaceIndexingFolders(allFolders = false, folders = newSelected)
                        }
                    }
                },
                onSelectAllFolders = {
                    viewModel.setFaceIndexingFolders(allFolders = true, folders = emptySet())
                },
                onComparePipelines = {
                    scope.launch(Dispatchers.IO) {
                        val commonUri = faceStore.findCommonIndexedMediaUri(BuffaloLFaceEngine.ENGINE_ID, com.amresalehin.emre.people.engine.YoloFaceConstants.ENGINE_ID)
                            ?: media.firstOrNull { !it.isVideo }?.uri
                        if (commonUri != null) {
                            val result = faceStore.compareEnginesOnMedia(mediaUri = commonUri, context = context)
                            withContext(Dispatchers.Main) {
                                comparisonResult = result
                                showComparisonDialog = true
                            }
                        }
                    }
                }
            )

            // 3. Knowledge Vault Indexing Card
            KnowledgeVaultIndexingCard(
                cardBackground = cardBackground,
                cardBorder = cardBorder,
                numberFormat = numberFormat,
                isModelInstalled = null,
                isDownloadingModel = uiState.semantic.isDownloadingModel,
                downloadBytes = uiState.semantic.downloadBytes,
                downloadTotalBytes = uiState.semantic.downloadTotalBytes,
                downloadError = uiState.semantic.error,
                selectedProfile = uiState.semantic.selectedProfile,
                onSelectProfile = viewModel::setSemanticModelProfile,
                onDownloadModel = viewModel::downloadSemanticModel,
                onStopDownload = viewModel::stopSemanticModelDownload,
                onOpenAiSettings = onOpenAiSettings,
                refreshTrigger = manualRefreshTick
            )

            // 4. Visual Knowledge Graph Indexing Card
            KnowledgeGraphIndexingCard(
                cardBackground = cardBackground,
                cardBorder = cardBorder,
                numberFormat = numberFormat,
                onOpenAiSettings = onOpenAiSettings,
                refreshTrigger = manualRefreshTick
            )

            // 5. Multilingual Speech-to-Text (Local Whisper ONNX & Cloud) Card
            SpeechIndexingCard(
                cardBackground = cardBackground,
                cardBorder = cardBorder,
                onOpenAiSettings = onOpenAiSettings,
                refreshTrigger = manualRefreshTick
            )

            // 6. Bookmarks AI Enrichment & Indexing Card
            BookmarkIndexingCard(
                cardBackground = cardBackground,
                cardBorder = cardBorder,
                numberFormat = numberFormat,
                onOpenAiSettings = onOpenAiSettings,
                refreshTrigger = manualRefreshTick
            )

            // 7. AI Location Estimation & GPS Indexing Card
            LocationEstimationIndexingCard(
                media = media,
                cardBackground = cardBackground,
                cardBorder = cardBorder,
                numberFormat = numberFormat,
                onOpenMap = onOpenMap,
                onOpenAiSettings = onOpenAiSettings,
                refreshTrigger = manualRefreshTick
            )


            Spacer(Modifier.navigationBarsPadding())
            Spacer(Modifier.height(16.dp))
        }
        }

        // Floating Top Bar: Back & Refresh Buttons
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            val isRefreshingAll = uiState.isRefreshing || isMediaRefreshing
            Surface(
                onClick = {
                    indexingNotificationsEnabled = isNotificationChannelEnabled(context, AppNotifications.CHANNEL_INDEXING)
                    manualRefreshTick++
                    onRefreshMedia?.invoke()
                    viewModel.refreshCounts(userInitiated = true)
                },
                enabled = !isRefreshingAll,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isRefreshingAll) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    } else {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = "Refresh status",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    if (showFaceScanOptions) {
        FaceScanOptionsDialog(
            onDismiss = { showFaceScanOptions = false },
            onRescanAll = {
                showFaceScanOptions = false
                viewModel.clearAndRescanFaces(
                    onNeedsModelDownload = { showModelRequiredDialog = true },
                    engineId = activeTargetEngineId
                )
            },
            onRemainingOnly = {
                showFaceScanOptions = false
                viewModel.toggleFaceFinding(
                    onNeedsModelDownload = { showModelRequiredDialog = true },
                    engineId = activeTargetEngineId
                )
            }
        )
    }

    if (showModelRequiredDialog) {
        ModelDownloadRequiredDialog(
            engineId = activeTargetEngineId,
            onDismiss = { showModelRequiredDialog = false },
            onDownloadModel = {
                showModelRequiredDialog = false
                viewModel.startModelDownload(engineId = activeTargetEngineId)
            }
        )
    }

    val currentComparisonResult = comparisonResult
    if (showComparisonDialog && currentComparisonResult != null) {
        val comp = currentComparisonResult
        AlertDialog(
            onDismissRequest = { showComparisonDialog = false },
            title = {
                Text(
                    "Engine Comparison",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Sample: ${comp.mediaUri.substringAfterLast('/')}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Buffalo_L (InsightFace SCRFD-10GF)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Detected faces: ${comp.facesA.size}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "YOLO v5 (YOLOv5n-Face)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Detected faces: ${comp.facesB.size}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    Text(
                        "Spatial Overlap (IoU >= ${FaceRecognitionSettings.COMPARISON_IOU_THRESHOLD}): ${comp.matchingFaceCount} face(s)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            confirmButton = {
                Button(onClick = { showComparisonDialog = false }) {
                    Text("Done")
                }
            }
        )
    }
}

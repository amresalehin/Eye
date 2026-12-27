package com.amresalehin.emregallery.intelligence.ocr

import com.amresalehin.emregallery.intelligence.indexing.IndexingCardIssuesSection
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadOcrEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.outlined.DeleteOutline
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.intelligence.indexing.FaceFolderInfo
import com.amresalehin.emregallery.intelligence.indexing.OcrState
import com.amresalehin.emregallery.people.ui.IndexingCardAction
import com.amresalehin.emregallery.people.ui.IndexingCardActionButtonGrid

@Composable
fun OcrIndexingCard(
    totalPhotos: Int,
    ocrState: OcrState,
    ocrLanguages: Set<String>,
    countsReady: Boolean,
    cardBackground: Color,
    cardBorder: BorderStroke,
    numberFormat: NumberFormat,
    onToggleOcr: () -> Unit,
    onStopOcr: () -> Unit,
    onReindexOcr: () -> Unit,
    onEngineChange: (String) -> Unit = {},
    onModelChange: (String) -> Unit,
    onToggleLanguage: (String) -> Unit,
    onToggleMlKitLanguage: (String) -> Unit = {},
    onTogglePpOcrScriptPack: (String) -> Unit = {},
    onDeepReadModelChange: () -> Unit = {},
    onClearCache: () -> Unit,
    availableFolders: List<FaceFolderInfo> = emptyList(),
    onToggleFolder: (String) -> Unit = {},
    onSelectAllFolders: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val indexingPhotoCount = if (countsReady) ocrState.scopedTotalPhotos else totalPhotos
    val ocrProgress = if (indexingPhotoCount > 0) {
        (ocrState.processed.toFloat() / indexingPhotoCount).coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedProgress by animateFloatAsState(targetValue = ocrProgress, label = "ocr_progress")
    val ocrPercent = (ocrProgress * 100f).roundToInt()

    val isDeepRead = ocrState.engine.equals(DeepReadOcrEngine.ENGINE_ID, ignoreCase = true) ||
        ocrState.engine.equals("deep_read", ignoreCase = true) ||
        ocrState.engine.equals("deepread", ignoreCase = true)
    val isPpOcr = !isDeepRead && (ocrState.engine.equals("pp_ocrv5", ignoreCase = true) || ocrState.engine.equals("ppocrv5", ignoreCase = true))
    val isMlKit = !isDeepRead && !isPpOcr && (ocrState.engine.equals("google_mlkit", ignoreCase = true) || ocrState.engine.equals("mlkit", ignoreCase = true))
    val isBestModel = ocrState.model.equals("best", ignoreCase = true)
    val activeTesseractModel = if (isBestModel) TesseractModel.BEST else TesseractModel.FAST

    val selectedEngineOption = when {
        isDeepRead -> DeepReadOcrEngine.ENGINE_ID
        isPpOcr -> "pp_ocrv5"
        isMlKit -> "mlkit"
        isBestModel -> "tess_best"
        else -> "tess_fast"
    }
    val selectedPpOcrLanguages = remember(ocrState.ppOcrScriptPacks) {
        PpOcrV5ScriptPack.normalizeSelection(ocrState.ppOcrScriptPacks)
    }

    val appContext = remember(context) { context.applicationContext ?: context }
    var downloadError by remember { mutableStateOf<String?>(null) }
    var dismissedOcrError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ocrState.error, ocrState.isRunning) {
        if (ocrState.isRunning || ocrState.error.isNullOrBlank()) dismissedOcrError = null
    }
    val ocrInventory by remember(appContext) {
        OcrSyncEvents.modelInventoryFlow(appContext)
    }.collectAsState()
    val sharedPreparingKey by OcrSyncEvents.preparingKey.collectAsState()
    val downloadingLanguageCode: String? = when {
        sharedPreparingKey == null -> null
        sharedPreparingKey!!.startsWith("deep_read:") -> sharedPreparingKey!!.removePrefix("deep_read:")
        sharedPreparingKey!!.startsWith("ppocr:") -> sharedPreparingKey!!.removePrefix("ppocr:")
        sharedPreparingKey!!.startsWith("tess:${activeTesseractModel.id}:") ->
            sharedPreparingKey!!.removePrefix("tess:${activeTesseractModel.id}:")
        else -> sharedPreparingKey
    }
    val readyTesseractLanguages: Set<String>? = if (ocrInventory.loaded) ocrInventory.readyTesseract(activeTesseractModel) else null
    val readyPpOcrPacks: Set<String>? = if (ocrInventory.loaded) ocrInventory.readyPpOcrFamilies else null
    var selectedDeepReadModel by remember(appContext) {
        mutableStateOf(DeepReadModelManager.getSelectedModel(appContext))
    }
    val readyDeepReadModels: Set<String>? = if (ocrInventory.loaded) ocrInventory.readyDeepReadModels else null
    val modelInventoryVersion by OcrSyncEvents.modelInventoryVersion.collectAsState()
    val syncedDeepReadModelId by OcrSyncEvents.selectedDeepReadModelId.collectAsState()

    LaunchedEffect(syncedDeepReadModelId) {
        if (syncedDeepReadModelId != null) {
            selectedDeepReadModel = DeepReadModelManager.getSelectedModel(appContext)
        }
    }

    LaunchedEffect(appContext, modelInventoryVersion) {
        withContext(Dispatchers.IO) {
            OcrSyncEvents.refreshModelInventory(appContext)
        }
    }

    fun downloadAndSelectDeepReadModel(model: DeepReadModel) {
        if (sharedPreparingKey != null || ocrState.isRunning) return
        val prepKey = OcrSyncEvents.deepReadPreparingKey(model.id)
        OcrSyncEvents.setPreparingKey(prepKey)
        downloadError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    DeepReadModelManager.downloadModel(appContext, model)
                    OcrSyncEvents.refreshModelInventory(appContext)
                }
                selectedDeepReadModel = model
                DeepReadModelManager.setSelectedModel(appContext, model)
                onDeepReadModelChange()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                downloadError = e.message ?: "Failed to download ${model.shortName}."
            } finally {
                if (OcrSyncEvents.preparingKey.value == prepKey) {
                    OcrSyncEvents.setPreparingKey(null)
                }
            }
        }
    }

    fun downloadAndSelectPpOcrPack(pack: PpOcrV5ScriptPack, shouldSelect: Boolean) {
        if (sharedPreparingKey != null || ocrState.isRunning) return
        val familyCode = pack.modelFamily.code
        val prepKey = OcrSyncEvents.ppOcrPreparingKey(familyCode)
        OcrSyncEvents.setPreparingKey(prepKey)
        downloadError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    PpOcrV5ModelManager.prepareCoreAndPacks(appContext, listOf(pack))
                    OcrSyncEvents.refreshModelInventory(appContext)
                }
                if (shouldSelect) onTogglePpOcrScriptPack(pack.code)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                downloadError = e.message ?: "Failed to install ${pack.title}."
            } finally {
                if (OcrSyncEvents.preparingKey.value == prepKey) {
                    OcrSyncEvents.setPreparingKey(null)
                }
            }
        }
    }

    fun downloadAndSelectLanguage(code: String, shouldSelect: Boolean) {
        if (sharedPreparingKey != null || ocrState.isRunning) return
        val prepKey = OcrSyncEvents.tesseractPreparingKey(activeTesseractModel, code)
        OcrSyncEvents.setPreparingKey(prepKey)
        downloadError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    TesseractOcr.prepareLanguages(appContext, listOf(code), activeTesseractModel)
                    OcrSyncEvents.refreshModelInventory(appContext)
                }
                if (shouldSelect) onToggleLanguage(code)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                downloadError = e.message ?: "Failed to install language '$code'."
            } finally {
                if (OcrSyncEvents.preparingKey.value == prepKey) {
                    OcrSyncEvents.setPreparingKey(null)
                }
            }
        }
    }

    var expanded by rememberSaveable { mutableStateOf(false) }
    val isRunning = ocrState.isRunning && !ocrState.isPaused
    val isPaused = ocrState.isRunning && ocrState.isPaused
    val isCompleted = !ocrState.isRunning && indexingPhotoCount > 0 && ocrState.processed >= indexingPhotoCount
    val hasOnlyFailuresLeft = !ocrState.isRunning && !isCompleted && ocrState.failedCount > 0 &&
        (ocrState.processed + ocrState.failedCount) >= indexingPhotoCount

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("ocr_indexing_card")
    ) {
        val unitLabel = if (ocrState.includeVideos) "items" else "photos"
        val ocrSubtitle = when {
            isPaused -> buildString {
                append("Paused")
                if (indexingPhotoCount > 0) {
                    append(" · ")
                    append(numberFormat.format(ocrState.processed.coerceAtMost(indexingPhotoCount)))
                    append(" / ")
                    append(numberFormat.format(indexingPhotoCount))
                    append(" ")
                    append(unitLabel)
                }
                if (ocrState.failedCount > 0) {
                    append(" · ")
                    append(numberFormat.format(ocrState.failedCount))
                    append(" failed")
                }
            }
            !countsReady && !ocrState.isRunning && indexingPhotoCount <= 0 -> "Loading…"
            indexingPhotoCount <= 0 -> if (ocrState.includeVideos) "No media in scope" else "No photos in scope"
            else -> buildString {
                append(numberFormat.format(ocrState.processed.coerceAtMost(indexingPhotoCount)))
                append(" / ")
                append(numberFormat.format(indexingPhotoCount))
                append(" ")
                append(unitLabel)
                if (ocrState.failedCount > 0) {
                    append(" · ")
                    append(numberFormat.format(ocrState.failedCount))
                    append(" failed")
                }
                if (isRunning && ocrState.itemsPerMinute > 0) {
                    append(" · ")
                    append(numberFormat.format(ocrState.itemsPerMinute))
                    append("/min")
                }
            }
        }
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header Row: Icon, Title + Marquee Subtitle, Dynamic Corner Box
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(start = 18.dp, end = 10.dp, top = 18.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Circle with OCR Icon matching WelcomeScreen
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        OcrIcon(tint = MaterialTheme.colorScheme.onSurface)
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "OCR",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = ocrSubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(iterations = Int.MAX_VALUE)
                            .testTag("ocr_status_subtitle")
                    )
                }

                // Optional Stop button when running/paused
                if (ocrState.isRunning) {
                    IconButton(
                        onClick = onStopOcr,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("ocr_stop_button")
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "Cancel",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }

                // Dynamic Corner Box
                Box {
                    Surface(
                        onClick = {
                            when {
                                isRunning || isPaused -> onToggleOcr()
                                downloadingLanguageCode != null -> Unit
                                isCompleted -> onReindexOcr()
                                indexingPhotoCount > 0 -> onToggleOcr()
                            }
                        },
                        enabled = ocrState.isRunning || (indexingPhotoCount > 0 && downloadingLanguageCode == null),
                        shape = RoundedCornerShape(14.dp),
                        color = when {
                            isRunning -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                            isPaused -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                            isCompleted -> MaterialTheme.colorScheme.surfaceContainerHigh
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        border = BorderStroke(
                            1.dp,
                            when {
                                isRunning -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                isPaused -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            }
                        ),
                        modifier = Modifier
                            .height(40.dp)
                            .defaultMinSize(minWidth = 92.dp)
                            .testTag("ocr_corner_box_action")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            when {
                                isRunning -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "$ocrPercent%",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        Icons.Outlined.Pause,
                                        contentDescription = "Pause",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                isPaused -> {
                                    Icon(
                                        Icons.Outlined.PlayArrow,
                                        contentDescription = "Resume",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "Resume ($ocrPercent%)",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                    )
                                }
                                isCompleted -> {
                                    Icon(
                                        Icons.Outlined.Refresh,
                                        contentDescription = "Rerun",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "Rerun",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    )
                                }
                                else -> {
                                    Icon(
                                        Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = when {
                                            hasOnlyFailuresLeft -> "Retry ($ocrPercent%)"
                                            ocrState.processed > 0 -> "Start ($ocrPercent%)"
                                            else -> "Start"
                                        },
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    )
                                }
                            }
                        }
                    }

                }

                Spacer(Modifier.width(4.dp))

                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                        contentDescription = if (expanded) "Collapse" else "Expand",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Minimalist Divider with integrated Progress Indicator
            if (expanded || ocrProgress > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                ) {
                    if (expanded) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                            thickness = 1.dp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (ocrProgress > 0f) {
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent
                        )
                    }
                }
            }

            AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                val activeOcrError = (downloadError ?: ocrState.error?.takeIf { it != dismissedOcrError })
                    ?.takeIf { it.isNotBlank() && it != "Cancelled" }
                val hasOcrIssue = ocrState.failedCount > 0 || activeOcrError != null
                IndexingCardIssuesSection(
                    failedCount = ocrState.failedCount,
                    errorMessage = activeOcrError,
                    isRunning = ocrState.isRunning,
                    numberFormat = numberFormat,
                    itemWordSingular = if (ocrState.includeVideos) "item" else "photo",
                    itemWordPlural = if (ocrState.includeVideos) "items" else "photos",
                    failedVerb = "failed",
                    primaryActionLabel = if (ocrState.failedCount > 0 && !ocrState.isRunning && downloadingLanguageCode == null) "Retry" else null,
                    onPrimaryAction = if (ocrState.failedCount > 0 && !ocrState.isRunning && downloadingLanguageCode == null) onToggleOcr else null,
                    onDismiss = if (activeOcrError != null) {
                        {
                            downloadError = null
                            dismissedOcrError = ocrState.error
                            com.amresalehin.emregallery.IndexingForegroundService.clearIdleTaskSnapshot(
                                context.applicationContext,
                                com.amresalehin.emregallery.IndexingForegroundService.TASK_OCR
                            )
                        }
                    } else null,
                    sectionTestTag = "ocr_error_section",
                    countTestTag = "ocr_error_count_text",
                    messageTestTag = "ocr_error_text",
                    dismissActionTestTag = "ocr_error_dismiss_button",
                    dismissIconTestTag = "ocr_error_dismiss_icon"
                )
                if (hasOcrIssue) {
                    Spacer(Modifier.height(12.dp))
                }
                if (availableFolders.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Folders",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )

                        val ocrFoldersEnabled = !ocrState.isRunning && downloadingLanguageCode == null
                        val ocrFolderAlpha = if (ocrFoldersEnabled) 1f else 0.45f
                        Surface(
                            onClick = onSelectAllFolders,
                            enabled = ocrFoldersEnabled,
                            shape = RoundedCornerShape(16.dp),
                            color = if (ocrState.isAllFolders) {
                                MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (ocrFoldersEnabled) 1f else 0.6f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (ocrState.isAllFolders) {
                                    MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (ocrFoldersEnabled) 1f else 0.6f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                }
                            ),
                            modifier = Modifier
                                .height(36.dp)
                                .testTag("ocr_folders_all_pill")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp)
                            ) {
                                Text(
                                    text = "All folders",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.sp,
                                        fontWeight = if (ocrState.isAllFolders) FontWeight.SemiBold else FontWeight.Normal,
                                        color = (if (ocrState.isAllFolders) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface).copy(alpha = ocrFolderAlpha)
                                    )
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    val ocrFoldersEnabled = !ocrState.isRunning && downloadingLanguageCode == null
                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("ocr_folders_horizontal_row"),
                        spacing = 8.dp
                    ) {
                        availableFolders.forEach { folder ->
                            val selected = !ocrState.isAllFolders && folder.path in ocrState.selectedFolders
                            LanguageChip(
                                label = folder.name,
                                isSelected = selected,
                                onClick = { onToggleFolder(folder.path) },
                                testTag = "ocr_folder_chip_${folder.path.hashCode()}",
                                enabled = ocrFoldersEnabled
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                }

                // Engine Label (No explanatory text)
                Text(
                    text = "Engine",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                )

                Spacer(Modifier.height(8.dp))

                // Engine Segmented Buttons: Deep Read | PP-OCRv5 | ML Kit | Tess-Best | Tess-Fast
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                ) {
                    CenteredScrollablePillRow(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(3.dp),
                        rowModifier = Modifier.fillMaxHeight(),
                        spacing = 4.dp,
                        outlinedRow = false
                    ) {
                        val engineSwitchEnabled = !ocrState.isRunning && downloadingLanguageCode == null
                        SegmentOption(
                            text = "Deep Read",
                            isSelected = selectedEngineOption == DeepReadOcrEngine.ENGINE_ID,
                            enabled = engineSwitchEnabled,
                            onClick = {
                                if (engineSwitchEnabled) onEngineChange(DeepReadOcrEngine.ENGINE_ID)
                            },
                            modifier = Modifier.testTag("ocr_engine_deep_read")
                        )
                        SegmentOption(
                            text = "PP-OCRv5",
                            isSelected = selectedEngineOption == "pp_ocrv5",
                            enabled = engineSwitchEnabled,
                            onClick = {
                                if (engineSwitchEnabled) onEngineChange(PpOcrV5Engine.ENGINE_ID)
                            }
                        )
                        SegmentOption(
                            text = "ML Kit",
                            isSelected = selectedEngineOption == "mlkit",
                            enabled = engineSwitchEnabled,
                            onClick = {
                                if (engineSwitchEnabled) onEngineChange("google_mlkit")
                            }
                        )
                        SegmentOption(
                            text = "Tess-Best",
                            isSelected = selectedEngineOption == "tess_best",
                            enabled = engineSwitchEnabled,
                            onClick = {
                                if (engineSwitchEnabled) {
                                    onEngineChange("tesseract")
                                    onModelChange("best")
                                }
                            }
                        )
                        SegmentOption(
                            text = "Tess-Fast",
                            isSelected = selectedEngineOption == "tess_fast",
                            enabled = engineSwitchEnabled,
                            onClick = {
                                if (engineSwitchEnabled) {
                                    onEngineChange("tesseract")
                                    onModelChange("fast")
                                }
                            }
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Show the full engine catalogue; selection is indicated by each language/model chip.
                Text(
                    text = if (isDeepRead) "Model" else "Language(s)",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                )

                Spacer(Modifier.height(8.dp))

                if (isDeepRead) {
                    CenteredScrollablePillRow(
                        spacing = 8.dp,
                        rowModifier = Modifier.testTag("ocr_models_deep_read_row")
                    ) {
                        DeepReadModel.OCR_ONLY_MODELS.forEach { model ->
                            val isSelected = selectedDeepReadModel == model
                            val isReady = readyDeepReadModels?.contains(model.id) == true
                            val availability = when {
                                downloadingLanguageCode == model.id -> LanguageChipAvailability.PREPARING
                                readyDeepReadModels == null || isReady -> LanguageChipAvailability.READY
                                else -> LanguageChipAvailability.UNAVAILABLE
                            }
                            LanguageChip(
                                label = model.shortName,
                                isSelected = isSelected,
                                onClick = {
                                    if (downloadingLanguageCode != null || ocrState.isRunning) return@LanguageChip
                                    downloadError = null
                                    if (isReady) {
                                        selectedDeepReadModel = model
                                        DeepReadModelManager.setSelectedModel(context, model)
                                        onDeepReadModelChange()
                                    } else {
                                        downloadAndSelectDeepReadModel(model)
                                    }
                                },
                                testTag = "ocr_deep_read_model_${model.id}",
                                availability = availability,
                                enabled = downloadingLanguageCode == null && !ocrState.isRunning
                            )
                        }
                    }
                } else if (isPpOcr) {
                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("ocr_languages_ppocr_row"),
                        spacing = 8.dp
                    ) {
                        PpOcrV5ScriptPack.entries
                            .sortedBy { it.title.lowercase(java.util.Locale.ROOT) }
                            .forEach { pack ->
                            val familyCode = pack.modelFamily.code
                            val isSelected = pack.code in selectedPpOcrLanguages
                            val isReady = readyPpOcrPacks?.contains(familyCode) == true
                            val availability = when {
                                downloadingLanguageCode == familyCode -> LanguageChipAvailability.PREPARING
                                readyPpOcrPacks == null || isReady -> LanguageChipAvailability.READY
                                else -> LanguageChipAvailability.UNAVAILABLE
                            }
                            LanguageChip(
                                label = pack.title,
                                isSelected = isSelected,
                                onClick = {
                                    if (downloadingLanguageCode != null || ocrState.isRunning) return@LanguageChip
                                    downloadError = null
                                    if (isReady) {
                                        onTogglePpOcrScriptPack(pack.code)
                                    } else {
                                        downloadAndSelectPpOcrPack(pack, shouldSelect = !isSelected)
                                    }
                                },
                                testTag = "ocr_ppocr_language_${pack.code}",
                                availability = availability,
                                enabled = downloadingLanguageCode == null && !ocrState.isRunning
                            )
                        }
                    }
                } else if (isMlKit) {
                    val mlKitOptions = remember {
                        MlKitLanguage.entries.map { it.code to it.title }
                    }
                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("ocr_languages_mlkit_row"),
                        spacing = 8.dp
                    ) {
                        mlKitOptions.forEach { (code, label) ->
                            val isSelected = code in ocrState.mlKitLanguages
                            LanguageChip(
                                label = label,
                                isSelected = isSelected,
                                onClick = {
                                    if (!ocrState.isRunning) {
                                        downloadError = null
                                        onToggleMlKitLanguage(code)
                                    }
                                },
                                testTag = "ocr_lang_$code",
                                enabled = !ocrState.isRunning && downloadingLanguageCode == null
                            )
                        }
                    }
                } else {
                    val tesseractOptions = remember {
                        TesseractOcr.supportedLanguages.entries
                            .sortedBy { it.key.lowercase(java.util.Locale.ROOT) }
                            .map { it.value to it.key }
                    }
                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("ocr_languages_tesseract_row"),
                        spacing = 8.dp
                    ) {
                        tesseractOptions.forEach { (code, label) ->
                            val isSelected = code in ocrLanguages
                            val isReady = readyTesseractLanguages?.contains(code) == true
                            val availability = when {
                                downloadingLanguageCode == code -> LanguageChipAvailability.PREPARING
                                readyTesseractLanguages == null || isReady -> LanguageChipAvailability.READY
                                else -> LanguageChipAvailability.UNAVAILABLE
                            }
                            LanguageChip(
                                label = label,
                                isSelected = isSelected,
                                onClick = {
                                    if (downloadingLanguageCode != null || ocrState.isRunning) return@LanguageChip
                                    downloadError = null
                                    if (isReady) {
                                        onToggleLanguage(code)
                                    } else {
                                        downloadAndSelectLanguage(
                                            code = code,
                                            shouldSelect = !isSelected
                                        )
                                    }
                                },
                                testTag = "ocr_lang_$code",
                                availability = availability,
                                enabled = downloadingLanguageCode == null && !ocrState.isRunning
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                IndexingCardActionButtonGrid(
                    actions = buildList {
                        if (ocrState.isRunning) {
                            add(
                                IndexingCardAction(
                                    label = "Stop",
                                    leadingIcon = Icons.Default.Stop,
                                    isDestructive = true,
                                    onClick = onStopOcr,
                                    testTag = "ocr_action_stop"
                                )
                            )
                        }
                        add(
                            IndexingCardAction(
                                label = "Re-index",
                                leadingIcon = Icons.Outlined.Refresh,
                                enabled = !ocrState.isRunning && downloadingLanguageCode == null && indexingPhotoCount > 0,
                                onClick = onReindexOcr,
                                testTag = "ocr_action_reindex"
                            )
                        )
                        add(
                            IndexingCardAction(
                                label = "Clear Cache",
                                leadingIcon = Icons.Outlined.DeleteOutline,
                                enabled = !ocrState.isRunning && downloadingLanguageCode == null,
                                isDestructive = true,
                                onClick = onClearCache,
                                testTag = "ocr_action_clear_cache"
                            )
                        )
                    }
                )

                Spacer(Modifier.height(6.dp))
            }
            }
        }
    }
}

@Composable
internal fun SegmentOption(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    val contentAlpha = if (enabled) 1f else 0.45f
    if (isSelected) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = colors.inverseSurface.copy(alpha = if (enabled) 1f else 0.6f),
            modifier = modifier.fillMaxHeight()
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(horizontal = 12.dp)
            ) {
                Text(
                    text = text,
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.inverseOnSurface.copy(alpha = contentAlpha)
                    )
                )
            }
        }
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .fillMaxHeight()
                .clip(RoundedCornerShape(20.dp))
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = text,
                maxLines = 1,
                softWrap = false,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                    color = colors.onSurfaceVariant.copy(alpha = contentAlpha)
                )
            )
        }
    }
}

internal enum class LanguageChipAvailability {
    UNAVAILABLE,
    PREPARING,
    READY
}

@Composable
internal fun LanguageChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    availability: LanguageChipAvailability = LanguageChipAvailability.READY,
    enabled: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    val glowStrength by animateFloatAsState(
        targetValue = if (availability == LanguageChipAvailability.PREPARING) 1f else 0f,
        label = "language_chip_glow_$testTag"
    )
    val shape = RoundedCornerShape(16.dp)

    val containerColor = when (availability) {
        LanguageChipAvailability.UNAVAILABLE ->
            colors.surfaceVariant.copy(alpha = 0.32f)
        LanguageChipAvailability.PREPARING ->
            colors.primaryContainer.copy(alpha = 0.72f + 0.18f * glowStrength)
        LanguageChipAvailability.READY ->
            if (isSelected) colors.inverseSurface else colors.surfaceContainerHigh
    }
    val borderColor = when (availability) {
        LanguageChipAvailability.UNAVAILABLE ->
            colors.outlineVariant.copy(alpha = 0.28f)
        LanguageChipAvailability.PREPARING ->
            colors.primary.copy(alpha = 0.45f + 0.5f * glowStrength)
        LanguageChipAvailability.READY ->
            if (isSelected) colors.inverseSurface else colors.outlineVariant.copy(alpha = 0.65f)
    }
    val textColor = when (availability) {
        LanguageChipAvailability.UNAVAILABLE ->
            colors.onSurface.copy(alpha = 0.38f)
        LanguageChipAvailability.PREPARING ->
            colors.onPrimaryContainer
        LanguageChipAvailability.READY ->
            if (isSelected) colors.inverseOnSurface else colors.onSurfaceVariant
    }

    Surface(
        shape = shape,
        color = containerColor,
        contentColor = textColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = if (availability == LanguageChipAvailability.PREPARING) {
            (2f + 4f * glowStrength).dp
        } else {
            0.dp
        },
        modifier = Modifier
            .height(38.dp)
            .defaultMinSize(minWidth = 72.dp)
            .clickable(
                enabled = enabled && availability != LanguageChipAvailability.PREPARING,
                onClick = onClick
            )
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 14.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = textColor
                )
            )
        }
    }
}

@Composable
private fun OcrIcon(modifier: Modifier = Modifier, tint: Color = Color(0xFF181C22)) {
    Box(
        modifier = modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 1.6.dp.toPx()
            val cornerLength = 4.8.dp.toPx()
            val w = size.width
            val h = size.height

            // Top-left
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(0f, cornerLength), strokeWidth)

            // Top-right
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w, cornerLength), strokeWidth)

            // Bottom-left
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(0f, h - cornerLength), strokeWidth)

            // Bottom-right
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w, h - cornerLength), strokeWidth)
        }
        Text(
            text = "OCR",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 7.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.2.sp,
                color = tint
            )
        )
    }
}

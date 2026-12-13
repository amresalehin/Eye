package com.amresalehin.emregallery.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.ocr.MlKitLanguage
import com.amresalehin.emregallery.ocr.PpOcrV5Engine
import com.amresalehin.emregallery.ocr.PpOcrV5ModelManager
import com.amresalehin.emregallery.ocr.PpOcrV5ScriptPack
import com.amresalehin.emregallery.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.ocr.vlm.DeepReadOcrEngine
import com.amresalehin.emregallery.ocr.PpOcrV5ModelFamily
import com.amresalehin.emregallery.ocr.TesseractModel
import com.amresalehin.emregallery.ocr.TesseractOcr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import kotlin.math.roundToInt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.saveable.rememberSaveable

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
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

    var showActionMenu by remember { mutableStateOf(false) }
    var downloadingLanguageCode by remember { mutableStateOf<String?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }
    var readyTesseractLanguages by remember(context, activeTesseractModel) {
        mutableStateOf<Set<String>?>(null)
    }
    var readyPpOcrPacks by remember(context) {
        mutableStateOf<Set<String>?>(null)
    }
    var selectedDeepReadModel by remember(context) {
        mutableStateOf(DeepReadModelManager.getSelectedModel(context))
    }
    var readyDeepReadModels by remember(context) {
        mutableStateOf<Set<String>?>(null)
    }
    val modelInventoryVersion by com.amresalehin.emregallery.ocr.OcrSyncEvents.modelInventoryVersion.collectAsState()
    val syncedDeepReadModelId by com.amresalehin.emregallery.ocr.OcrSyncEvents.selectedDeepReadModelId.collectAsState()

    LaunchedEffect(syncedDeepReadModelId) {
        if (syncedDeepReadModelId != null) {
            selectedDeepReadModel = DeepReadModelManager.getSelectedModel(context)
        }
    }

    LaunchedEffect(context, activeTesseractModel, modelInventoryVersion) {
        readyTesseractLanguages = withContext(Dispatchers.IO) {
            TesseractOcr.supportedLanguages.values.filterTo(mutableSetOf()) { code ->
                TesseractOcr.isLanguageInstalled(context, code, activeTesseractModel) ||
                    TesseractOcr.isLanguageBundledInAssets(context, code, activeTesseractModel)
            }
        }
    }

    LaunchedEffect(context, modelInventoryVersion) {
        readyPpOcrPacks = withContext(Dispatchers.IO) {
            PpOcrV5ModelFamily.entries.filterTo(mutableSetOf()) { family ->
                PpOcrV5ModelManager.isFamilyReady(context, family)
            }.mapTo(mutableSetOf()) { it.code }
        }
        readyDeepReadModels = withContext(Dispatchers.IO) {
            DeepReadModel.OCR_ONLY_MODELS.filter { DeepReadModelManager.isModelInstalled(context, it) }
                .mapTo(mutableSetOf()) { it.id }
        }
    }

    fun downloadAndSelectDeepReadModel(model: DeepReadModel) {
        if (downloadingLanguageCode != null || ocrState.isRunning) return
        downloadingLanguageCode = model.id
        downloadError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    DeepReadModelManager.downloadModel(context, model)
                }
                readyDeepReadModels = readyDeepReadModels.orEmpty() + model.id
                selectedDeepReadModel = model
                DeepReadModelManager.setSelectedModel(context, model)
                onDeepReadModelChange()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                downloadError = e.message ?: "Failed to download ${model.shortName}."
            } finally {
                downloadingLanguageCode = null
            }
        }
    }

    fun downloadAndSelectPpOcrPack(pack: PpOcrV5ScriptPack, shouldSelect: Boolean) {
        if (downloadingLanguageCode != null || ocrState.isRunning) return
        val familyCode = pack.modelFamily.code
        downloadingLanguageCode = familyCode
        downloadError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    PpOcrV5ModelManager.prepareCoreAndPacks(context, listOf(pack))
                }
                readyPpOcrPacks = readyPpOcrPacks.orEmpty() + familyCode
                if (shouldSelect) onTogglePpOcrScriptPack(pack.code)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                downloadError = e.message ?: "Failed to install ${pack.title}."
            } finally {
                downloadingLanguageCode = null
            }
        }
    }

    fun downloadAndSelectLanguage(code: String, shouldSelect: Boolean) {
        if (downloadingLanguageCode != null || ocrState.isRunning) return
        downloadingLanguageCode = code
        downloadError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    TesseractOcr.prepareLanguages(context, listOf(code), activeTesseractModel)
                }
                readyTesseractLanguages = readyTesseractLanguages.orEmpty() + code
                if (shouldSelect) onToggleLanguage(code)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                downloadError = e.message ?: "Failed to install language '$code'."
            } finally {
                downloadingLanguageCode = null
            }
        }
    }

    var expanded by rememberSaveable { mutableStateOf(false) }
    val isRunning = ocrState.isRunning && !ocrState.isPaused
    val isPaused = ocrState.isRunning && ocrState.isPaused
    val isCompleted = !ocrState.isRunning && indexingPhotoCount > 0 && ocrState.processed >= indexingPhotoCount

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("ocr_indexing_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header Row: OCR icon, OCR Title, Dynamic Corner Box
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

                Text(
                    text = "OCR",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier.weight(1f)
                )

                // Optional Stop button when running/paused
                if (ocrState.isRunning) {
                    IconButton(
                        onClick = onStopOcr,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("ocr_stop_button")
                    ) {
                        Icon(
                            Icons.Default.Close,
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
                            if (isCompleted) {
                                onReindexOcr()
                            } else if (indexingPhotoCount > 0) {
                                onToggleOcr()
                            }
                        },
                        enabled = indexingPhotoCount > 0,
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
                                        Icons.Default.Pause,
                                        contentDescription = "Pause",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                isPaused -> {
                                    Icon(
                                        Icons.Default.PlayArrow,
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
                                        Icons.Default.Refresh,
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
                                        Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = if (ocrState.processed > 0) "Start ($ocrPercent%)" else "Start",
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

                Box {
                    IconButton(
                        onClick = { showActionMenu = true },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("ocr_more_actions_button")
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = "More OCR options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showActionMenu,
                        onDismissRequest = { showActionMenu = false }
                    ) {
                        if (ocrState.isRunning) {
                            DropdownMenuItem(
                                text = { Text("Stop Indexing") },
                                onClick = {
                                    showActionMenu = false
                                    onStopOcr()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(if (ocrState.isAllFolders) "Re-index All Photos" else "Re-index Selected Folders") },
                            enabled = indexingPhotoCount > 0,
                            onClick = {
                                showActionMenu = false
                                onReindexOcr()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Clear OCR Cache") },
                            enabled = !ocrState.isRunning,
                            onClick = {
                                showActionMenu = false
                                onClearCache()
                            }
                        )
                    }
                }

                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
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

                        Surface(
                            onClick = onSelectAllFolders,
                            enabled = !ocrState.isRunning,
                            shape = RoundedCornerShape(16.dp),
                            color = if (ocrState.isAllFolders) MaterialTheme.colorScheme.inverseSurface
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(
                                1.dp,
                                if (ocrState.isAllFolders) MaterialTheme.colorScheme.inverseSurface
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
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
                                        color = if (ocrState.isAllFolders) MaterialTheme.colorScheme.inverseOnSurface
                                            else MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("ocr_folders_horizontal_row"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableFolders.forEach { folder ->
                            val selected = !ocrState.isAllFolders && folder.path in ocrState.selectedFolders
                            LanguageChip(
                                label = folder.name,
                                isSelected = selected,
                                onClick = { onToggleFolder(folder.path) },
                                testTag = "ocr_folder_chip_${folder.path.hashCode()}",
                                enabled = !ocrState.isRunning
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
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(3.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxHeight()
                                .horizontalScroll(rememberScrollState())
                                .widthIn(min = maxWidth),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                        SegmentOption(
                            text = "Deep Read",
                            isSelected = selectedEngineOption == DeepReadOcrEngine.ENGINE_ID,
                            onClick = {
                                if (!ocrState.isRunning) onEngineChange(DeepReadOcrEngine.ENGINE_ID)
                            },
                            modifier = Modifier.testTag("ocr_engine_deep_read")
                        )

                        VerticalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.fillMaxHeight(0.6f).width(1.dp)
                        )

                        SegmentOption(
                            text = "PP-OCRv5",
                            isSelected = selectedEngineOption == "pp_ocrv5",
                            onClick = {
                                if (!ocrState.isRunning) onEngineChange(PpOcrV5Engine.ENGINE_ID)
                            }
                        )

                        VerticalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.fillMaxHeight(0.6f).width(1.dp)
                        )

                        SegmentOption(
                            text = "ML Kit",
                            isSelected = selectedEngineOption == "mlkit",
                            onClick = {
                                if (!ocrState.isRunning) onEngineChange("google_mlkit")
                            }
                        )

                        VerticalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.fillMaxHeight(0.6f).width(1.dp)
                        )

                        SegmentOption(
                            text = "Tess-Best",
                            isSelected = selectedEngineOption == "tess_best",
                            onClick = {
                                if (!ocrState.isRunning) {
                                    onEngineChange("tesseract")
                                    onModelChange("best")
                                }
                            }
                        )

                        VerticalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.fillMaxHeight(0.6f).width(1.dp)
                        )

                        SegmentOption(
                            text = "Tess-Fast",
                            isSelected = selectedEngineOption == "tess_fast",
                            onClick = {
                                if (!ocrState.isRunning) {
                                    onEngineChange("tesseract")
                                    onModelChange("fast")
                                }
                            }
                        )
                        }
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
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .widthIn(min = maxWidth)
                                .testTag("ocr_models_deep_read_row"),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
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
                    }
                } else if (isPpOcr) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("ocr_languages_ppocr_row"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("ocr_languages_mlkit_row"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("ocr_languages_tesseract_row"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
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

                val visibleError = downloadError ?: ocrState.error
                if (!visibleError.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = visibleError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("ocr_error_text")
                    )
                }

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
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    if (isSelected) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = colors.inverseSurface,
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
                        color = colors.inverseOnSurface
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
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = text,
                maxLines = 1,
                softWrap = false,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                    color = colors.onSurfaceVariant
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

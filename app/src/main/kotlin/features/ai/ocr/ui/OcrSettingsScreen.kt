package com.amresalehin.emre.ai.ocr

import com.amresalehin.emre.core.ui.EmreTextField
import android.content.Context
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel
import com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
import com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine
import com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OcrSettingsScreen(
    currentEngine: String = "tesseract",
    currentModel: String,
    ocrLanguages: Set<String>,
    mlKitLanguages: Set<String> = setOf("latin"),
    ppOcrScriptPacks: Set<String> = setOf("en"),
    onSelectEngine: (String) -> Unit = {},
    onSelectModel: (String) -> Unit,
    onToggleLanguage: (String) -> Unit,
    onToggleMlKitLanguage: (String) -> Unit = {},
    onTogglePpOcrScriptPack: (String) -> Unit = {},
    autoIndexEnabled: Boolean = false,
    onToggleAutoIndex: (Boolean) -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isVlmOcr = currentEngine.equals(VlmOcrEngine.ENGINE_ID, ignoreCase = true) ||
        currentEngine.equals("deep_read", ignoreCase = true) ||
        currentEngine.equals("deepread", ignoreCase = true)
    val isPpOcr = !isVlmOcr && (currentEngine.equals(PpOcrV5Engine.ENGINE_ID, ignoreCase = true) || currentEngine.equals("ppocrv5", ignoreCase = true))
    val isMlKit = !isVlmOcr && !isPpOcr && (currentEngine.equals("google_mlkit", ignoreCase = true) || currentEngine.equals("mlkit", ignoreCase = true))
    val activeModel = remember(currentModel) { TesseractModel.fromId(currentModel) }
    val normalizedPpOcrPacks = remember(ppOcrScriptPacks) { PpOcrV5ScriptPack.normalizeSelection(ppOcrScriptPacks) }
    val latestPpOcrPacks by rememberUpdatedState(normalizedPpOcrPacks)
    val numberFormat = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }

    var cachedTextCount by remember { mutableIntStateOf(0) }
    var fastStorageBytes by remember { mutableLongStateOf(0L) }
    var bestStorageBytes by remember { mutableLongStateOf(0L) }
    var ppOcrStorageBytes by remember { mutableLongStateOf(0L) }
    var installedPpOcrPacks by remember { mutableStateOf<Set<String>>(emptySet()) }
    var ppOcrPackSizes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    val appCtx = context.applicationContext
    val ocrSession by OcrSettingsLiveSession.state.collectAsState()
    val installingPpOcrPack = ocrSession.installingPpOcrPack
    var ppOcrLanguageQuery by remember { mutableStateOf("") }
    var selectedVlmOcrModel by remember { mutableStateOf(VlmModelManager.getSelectedModel(appCtx)) }
    var installedVlmOcrModels by remember { mutableStateOf<Set<String>>(emptySet()) }
    val downloadingVlmOcrModel = ocrSession.downloadingVlmOcrModel
    val vlmOcrDownloadStatus = ocrSession.vlmOcrDownloadStatus
    val installingLanguageCode = ocrSession.installingLanguageCode
    var actionMessage by remember { mutableStateOf<String?>(null) }
    var actionMessageIsError by remember { mutableStateOf(false) }
    LaunchedEffect(ocrSession.messageNonce) {
        if (ocrSession.actionMessage != null) {
            actionMessage = ocrSession.actionMessage
            actionMessageIsError = ocrSession.actionMessageIsError
        }
    }
    var showClearCacheDialog by remember { mutableStateOf(false) }

    fun refreshStats() {
        scope.launch(Dispatchers.IO) {
            val count = TesseractOcr.cachedResultCount(context)
            val fastBytes = TesseractOcr.getModelStorageBytes(context, TesseractModel.FAST)
            val bestBytes = TesseractOcr.getModelStorageBytes(context, TesseractModel.BEST)
            val ppBytes = PpOcrV5ModelManager.getTotalStorageBytes(context)
            val ppInstalled = PpOcrV5ModelManager.installedPackCodes(context)
            val ppSizes = PpOcrV5ScriptPack.entries.associate { pack ->
                pack.code to PpOcrV5ModelManager.getPackStorageBytes(context, pack)
            }
            val deepInstalled = VlmOcrModel.OCR_ONLY_MODELS
                .filter { VlmModelManager.isModelInstalled(context, it) }
                .mapTo(mutableSetOf()) { it.id }
            withContext(Dispatchers.Main) {
                cachedTextCount = count
                fastStorageBytes = fastBytes
                bestStorageBytes = bestBytes
                ppOcrStorageBytes = ppBytes
                installedPpOcrPacks = ppInstalled
                ppOcrPackSizes = ppSizes
                installedVlmOcrModels = deepInstalled
            }
        }
    }

    val ocrDataVersion by com.amresalehin.emre.ai.ocr.OcrSyncEvents.dataVersion.collectAsState()
    val modelInventoryVersion by com.amresalehin.emre.ai.ocr.OcrSyncEvents.modelInventoryVersion.collectAsState()
    val syncedVlmOcrModelId by com.amresalehin.emre.ai.ocr.OcrSyncEvents.selectedVlmOcrModelId.collectAsState()

    LaunchedEffect(currentModel, currentEngine, ocrDataVersion, modelInventoryVersion, syncedVlmOcrModelId) {
        selectedVlmOcrModel = VlmModelManager.getSelectedModel(context)
        refreshStats()
    }

    LaunchedEffect(ocrSession.refreshNonce) {
        if (ocrSession.refreshNonce > 0L) {
            selectedVlmOcrModel = VlmModelManager.getSelectedModel(appCtx)
            refreshStats()
        }
    }

    fun downloadAndInstall(code: String) {
        if (OcrSettingsLiveSession.current.installingLanguageCode != null) return
        val modelSnapshot = activeModel
        OcrSettingsLiveSession.update {
            it.copy(
                installingLanguageCode = code,
                actionMessageIsError = false,
                actionMessage = "Installing $code for ${modelSnapshot.title}…",
                messageNonce = it.messageNonce + 1L
            )
        }
        OcrSettingsLiveSession.scope.launch(Dispatchers.IO) {
            val success = runCatching {
                TesseractOcr.prepareLanguages(appCtx, listOf(code), modelSnapshot)
                true
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                OcrSettingsLiveSession.update {
                    it.copy(
                        actionMessageIsError = true,
                        actionMessage = "Failed to download $code: ${e.message}",
                        messageNonce = it.messageNonce + 1L
                    )
                }
            }.getOrDefault(false)

            OcrSettingsLiveSession.update {
                it.copy(
                    installingLanguageCode = null,
                    actionMessageIsError = if (success) false else it.actionMessageIsError,
                    actionMessage = if (success) "Successfully installed $code for ${modelSnapshot.title}!" else it.actionMessage,
                    messageNonce = if (success) it.messageNonce + 1L else it.messageNonce,
                    refreshNonce = if (success) it.refreshNonce + 1L else it.refreshNonce
                )
            }
        }
    }

    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            // Floating 3-piece pill header matching Storage & Data and Backup & Restore.
            Row(
                modifier = Modifier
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
                            imageVector = Icons.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(horizontal = 8.dp)
                ) {
                    Text(
                        text = "OCR & Text Recognition",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }

                Spacer(Modifier.size(44.dp))
            }
        }
    ) { innerPadding ->
        LazyColumn(
            flingBehavior = rememberGalleryFlingBehavior(),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + navBottomPadding + 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Action feedback banner if any
            if (actionMessage != null) {
                item {
                    val bannerContainerColor = if (actionMessageIsError) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    }
                    val bannerContentColor = if (actionMessageIsError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = bannerContainerColor,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (actionMessageIsError) Icons.Default.ErrorOutline else Icons.Outlined.Info,
                                contentDescription = null,
                                tint = bannerContentColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                actionMessage.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = bannerContentColor,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    actionMessage = null
                                    actionMessageIsError = false
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "Dismiss",
                                    tint = bannerContentColor,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Engine Switch Selector
            item {
                Text(
                    "Default OCR Engine",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    "Choose between AI Text Reader, PP-OCRv5 Mobile, Google ML Kit, or Tesseract LSTM.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
                )

                val selectedEngineOption = when {
                    isVlmOcr -> VlmOcrEngine.ENGINE_ID
                    isPpOcr -> PpOcrV5Engine.ENGINE_ID
                    isMlKit -> "google_mlkit"
                    else -> "tesseract"
                }
                FileToolScrollableChoicePillRow(
                    options = listOf(
                        VlmOcrEngine.ENGINE_ID,
                        PpOcrV5Engine.ENGINE_ID,
                        "google_mlkit",
                        "tesseract"
                    ),
                    selectedOption = selectedEngineOption,
                    labelFor = {
                        when (it) {
                            VlmOcrEngine.ENGINE_ID -> "AI Text Reader"
                            PpOcrV5Engine.ENGINE_ID -> "PP-OCRv5"
                            "google_mlkit" -> "ML Kit"
                            else -> "Tesseract"
                        }
                    },
                    onSelect = onSelectEngine
                )
            }

            // Tier-1 Automatic Background Indexing Toggle (WorkManager: idle + charging)
            item {
                ElevatedCard(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Auto-index in background",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Automatically indexes new photos in the background via WorkManager using your active OCR engine when battery isn't low.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = autoIndexEnabled,
                            onCheckedChange = onToggleAutoIndex
                        )
                    }
                }
            }

            if (isVlmOcr) {
                // Tier-2 AI Text Reader model cards render directly below.
            } else if (isPpOcr) {
                item {
                    ElevatedCard(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("PP-OCRv5 Mobile (ONNX Runtime)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "Official PP-OCRv5 language catalogue. Each language is selectable separately; languages assigned to the same official recognizer share one downloaded model and inference session.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "Installed model storage: ${"%.1f".format(ppOcrStorageBytes / (1024f * 1024f))} MB · ${normalizedPpOcrPacks.size} language(s) selected",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "Supported Languages (${PpOcrV5ScriptPack.entries.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        TextButton(onClick = { onTogglePpOcrScriptPack("all") }) {
                            Text(if (normalizedPpOcrPacks.containsAll(PpOcrV5ScriptPack.ALL_CODES)) "All selected" else "Select all")
                        }
                    }
                    EmreTextField(
                        value = ppOcrLanguageQuery,
                        onValueChange = { ppOcrLanguageQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Search languages") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        trailingIcon = {
                            if (ppOcrLanguageQuery.isNotEmpty()) {
                                IconButton(onClick = { ppOcrLanguageQuery = "" }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                                }
                            }
                        }
                    )
                    TextButton(onClick = { onTogglePpOcrScriptPack("english_only") }) {
                        Text("Select English only")
                    }
                }
                items(
                    PpOcrV5ScriptPack.entries.filter {
                        ppOcrLanguageQuery.isBlank() ||
                            it.title.contains(ppOcrLanguageQuery, ignoreCase = true) ||
                            it.code.contains(ppOcrLanguageQuery, ignoreCase = true)
                    },
                    key = { "ppocr_${it.code}" }
                ) { language ->
                    val isSelected = language.code in normalizedPpOcrPacks
                    val familyCode = language.modelFamily.code
                    val isInstalled = familyCode in installedPpOcrPacks
                    val isInstalling = installingPpOcrPack == familyCode
                    val packBytes = ppOcrPackSizes[language.code] ?: 0L

                    fun installRecognizerAndSelect() {
                        if (OcrSettingsLiveSession.current.installingPpOcrPack != null) return
                        OcrSettingsLiveSession.update {
                            it.copy(
                                installingPpOcrPack = familyCode,
                                actionMessageIsError = false,
                                actionMessage = "Installing ${language.modelFamily.modelName}…",
                                messageNonce = it.messageNonce + 1L
                            )
                        }
                        OcrSettingsLiveSession.scope.launch(Dispatchers.IO) {
                            val ok = runCatching {
                                PpOcrV5ModelManager.prepareCoreAndPacks(appCtx, listOf(language))
                                true
                            }.onFailure { err ->
                                if (err is kotlinx.coroutines.CancellationException) throw err
                                OcrSettingsLiveSession.update {
                                    it.copy(
                                        actionMessageIsError = true,
                                        actionMessage = "Failed: ${err.message}",
                                        messageNonce = it.messageNonce + 1L
                                    )
                                }
                            }.getOrDefault(false)
                            OcrSettingsLiveSession.update {
                                it.copy(
                                    installingPpOcrPack = null,
                                    actionMessageIsError = if (ok) false else it.actionMessageIsError,
                                    actionMessage = if (ok) "Installed ${language.modelFamily.modelName}" else it.actionMessage,
                                    messageNonce = if (ok) it.messageNonce + 1L else it.messageNonce,
                                    refreshNonce = if (ok) it.refreshNonce + 1L else it.refreshNonce
                                )
                            }
                            if (ok && language.code !in latestPpOcrPacks) {
                                withContext(Dispatchers.Main) { onTogglePpOcrScriptPack(language.code) }
                            }
                        }
                    }

                    OutlinedCard(
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().clickable(enabled = installingPpOcrPack == null) {
                            if (isInstalled) onTogglePpOcrScriptPack(language.code)
                            else installRecognizerAndSelect()
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = {
                                    if (isInstalled) onTogglePpOcrScriptPack(language.code)
                                    else installRecognizerAndSelect()
                                },
                                enabled = installingPpOcrPack == null
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(language.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
                                Text(
                                    language.nativeScript,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                val sizeSuffix = if (isInstalled && packBytes > 0L) {
                                    " · ${"%.1f".format(packBytes / (1024f * 1024f))} MB"
                                } else {
                                    ""
                                }
                                Text(
                                    "${language.code} · ${language.modelFamily.modelName}$sizeSuffix",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            when {
                                isInstalling -> CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                isInstalled -> Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.CheckCircle, contentDescription = "Recognizer installed", tint = MaterialTheme.colorScheme.primary)
                                    IconButton(
                                        onClick = {
                                            if (installingPpOcrPack != null) return@IconButton
                                            scope.launch(Dispatchers.IO) {
                                                val deleted = PpOcrV5ModelManager.deletePack(context, language)
                                                com.amresalehin.emre.ai.ocr.OcrSyncEvents.refreshModelInventory(context)
                                                withContext(Dispatchers.Main) {
                                                    actionMessageIsError = !deleted
                                                    actionMessage = if (deleted) {
                                                        "Deleted ${language.modelFamily.modelName}"
                                                    } else {
                                                        "Could not delete ${language.modelFamily.modelName}"
                                                    }
                                                    refreshStats()
                                                }
                                            }
                                        },
                                        enabled = installingPpOcrPack == null
                                    ) {
                                        Icon(
                                            Icons.Outlined.DeleteOutline,
                                            contentDescription = "Delete ${language.title} language pack",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                else -> Icon(Icons.Default.Download, contentDescription = "Download recognizer", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            } else if (isMlKit) {
                // GOOGLE ML KIT SECTION
                item {
                    ElevatedCard(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Outlined.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(
                                        "Google ML Kit Neural Engine",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "Zero downloads · Bundled on-device neural models",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Text(
                                "Each selected script is recognized independently. Emre keeps each output separate so you can switch between language results in the viewer detail drawer.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.weight(1f).padding(vertical = 4.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text("Scripts", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("5 Supported", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.weight(1f).padding(vertical = 4.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text("Privacy", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("100% Offline", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.weight(1f).padding(vertical = 4.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text("Active", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("${mlKitLanguages.size} Enabled", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                "Language Scripts (${mlKitLanguages.size} active)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                "Enable individual or multiple writing systems",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val allSelected = mlKitLanguages.containsAll(MlKitLanguage.ALL_CODES)
                            OutlinedButton(
                                onClick = {
                                    if (allSelected) {
                                        onToggleMlKitLanguage("latin_only")
                                    } else {
                                        onToggleMlKitLanguage("all")
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text(
                                    if (allSelected) "Latin Only" else "Select All",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }

                items(MlKitLanguage.entries) { lang ->
                    val isSelected = lang.code in mlKitLanguages

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleMlKitLanguage(lang.code) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { onToggleMlKitLanguage(lang.code) }
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        lang.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                                    ) {
                                        Text(
                                            lang.sampleText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    lang.nativeScript,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                                Text(
                                    lang.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = CircleShape,
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                Text(
                                    "Neural",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                item {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.MergeType,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Independent Language Results",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                "Each selected ML Kit recognizer produces its own result. Select a language result in the viewer detail drawer to inspect or copy it; outputs are never merged. Non-Latin models can also recognize embedded Latin characters and numerals.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                // TESSERACT SECTION
                item {
                    Text(
                        "Tesseract Recognition Model",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "Switch between integer-quantized fast inference and full-precision maximum accuracy models.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ModelOptionCard(
                            model = TesseractModel.FAST,
                            isSelected = activeModel == TesseractModel.FAST,
                            storageBytes = fastStorageBytes,
                            onSelect = { onSelectModel(TesseractModel.FAST.id) },
                            icon = Icons.Default.Bolt,
                            accentColor = MaterialTheme.colorScheme.primary
                        )

                        ModelOptionCard(
                            model = TesseractModel.BEST,
                            isSelected = activeModel == TesseractModel.BEST,
                            storageBytes = bestStorageBytes,
                            onSelect = { onSelectModel(TesseractModel.BEST.id) },
                            icon = Icons.Default.HighQuality,
                            accentColor = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }

                // Section 2: Model Comparison Summary
                item {
                    ElevatedCard(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.CompareArrows,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Model Comparison",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MetricCompareBox(
                                    title = "Speed",
                                    fastValue = "4x Faster",
                                    bestValue = "Standard",
                                    modifier = Modifier.weight(1f)
                                )
                                MetricCompareBox(
                                    title = "Accuracy",
                                    fastValue = "High (98%)",
                                    bestValue = "Max (99.5%)",
                                    modifier = Modifier.weight(1f)
                                )
                                MetricCompareBox(
                                    title = "RAM/Size",
                                    fastValue = "~4 MB/lang",
                                    bestValue = "~15 MB/lang",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // Section 3: Language Management
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                "Languages (${activeModel.title})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            Text(
                                "Select languages enabled during photo indexing",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        AssistChip(
                            onClick = {},
                            enabled = false,
                            label = {
                                Text(
                                    "${ocrLanguages.size} active",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                    }
                }

                items(TesseractOcr.supportedLanguages.entries.toList()) { (name, code) ->
                    val isSelected = code in ocrLanguages
                    val isBundled = remember(code, activeModel) {
                        TesseractOcr.isLanguageBundledInAssets(context, code, activeModel)
                    }
                    val isInstalled = remember(code, activeModel, fastStorageBytes, bestStorageBytes) {
                        TesseractOcr.isLanguageInstalled(context, code, activeModel)
                    }
                    val isInstalling = installingLanguageCode == code

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleLanguage(code) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { onToggleLanguage(code) }
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "($code)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    when {
                                        isBundled -> "Bundled in APK · Ready offline"
                                        isInstalled -> "Downloaded & installed on device"
                                        else -> "Official GitHub download (${activeModel.memoryFootprint})"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isBundled || isInstalled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (isInstalling) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                            } else if (isBundled) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
                                ) {
                                    Text(
                                        "Bundled",
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            } else if (isInstalled) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        "Installed",
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { downloadAndInstall(code) },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Install", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }

            // Common Section: Cache & Maintenance
            item {
                Spacer(Modifier.height(8.dp))
                Text(
                    "OCR Cache & Storage",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                ElevatedCard(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    ),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    "Cached Recognized Photos",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "${numberFormat.format(cachedTextCount)} images indexed and searchable",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(
                                onClick = { showClearCacheDialog = true },
                                enabled = cachedTextCount > 0,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                )
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Clear")
                            }
                        }
                    }
                }
            }

            // Tier 2: Optional On-Device "AI Text Reader" VLM Add-on
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Advanced AI Text Reader (On-Device)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "Optional GGUF Vision-Language Models for reconstructing tables, formulas, multi-column documents, and cursive handwriting into Markdown.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val runtimeReady = remember { LlamaCppBridge.isAvailable() }
                    Text(
                        if (runtimeReady) "Native llama.cpp runtime: Ready" else "Native llama.cpp runtime: Not bundled yet (weights can still be managed)",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (runtimeReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    vlmOcrDownloadStatus?.let { status ->
                        Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            items(VlmOcrModel.OCR_ONLY_MODELS, key = { "deep_read_${it.id}" }) { model ->
                val isInstalled = model.id in installedVlmOcrModels
                val isSelected = selectedVlmOcrModel == model
                val isDownloading = downloadingVlmOcrModel == model.id
                OutlinedCard(
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().clickable(enabled = downloadingVlmOcrModel == null) {
                        selectedVlmOcrModel = model
                        VlmModelManager.setSelectedModel(context, model)
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            enabled = downloadingVlmOcrModel == null,
                            onClick = {
                                selectedVlmOcrModel = model
                                VlmModelManager.setSelectedModel(context, model)
                            }
                        )
                        Spacer(Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${model.title} (${model.approxSizeLabel})", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
                            Text(model.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
                        }
                        Spacer(Modifier.width(8.dp))
                        when {
                            isDownloading -> CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            isInstalled -> IconButton(
                                enabled = downloadingVlmOcrModel == null,
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        VlmModelManager.deleteModel(context, model)
                                        withContext(Dispatchers.Main) {
                                            actionMessageIsError = false
                                            actionMessage = "Removed ${model.shortName}"
                                            refreshStats()
                                        }
                                    }
                                }
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete AI Text Reader model")
                            }
                            else -> IconButton(
                                enabled = downloadingVlmOcrModel == null,
                                onClick = {
                                    if (OcrSettingsLiveSession.current.downloadingVlmOcrModel != null) return@IconButton
                                    OcrSettingsLiveSession.update {
                                        it.copy(
                                            downloadingVlmOcrModel = model.id,
                                            vlmOcrDownloadStatus = "Starting ${model.shortName} download…"
                                        )
                                    }
                                    OcrSettingsLiveSession.scope.launch(Dispatchers.IO) {
                                        val ok = runCatching {
                                            VlmModelManager.downloadModel(appCtx, model) { received, total, stage ->
                                                val mb = received / (1024 * 1024)
                                                val totalMb = (total / (1024 * 1024)).coerceAtLeast(1)
                                                val statusText = if (total > 0) "$stage ($mb / $totalMb MB)" else "$stage ($mb MB)"
                                                OcrSettingsLiveSession.update { it.copy(vlmOcrDownloadStatus = statusText) }
                                            }
                                            true
                                        }.onFailure { err ->
                                            if (err is kotlinx.coroutines.CancellationException) throw err
                                            OcrSettingsLiveSession.update {
                                                it.copy(
                                                    actionMessageIsError = true,
                                                    actionMessage = "Download failed: ${err.message}",
                                                    messageNonce = it.messageNonce + 1L
                                                )
                                            }
                                        }.getOrDefault(false)
                                        if (ok) {
                                            VlmModelManager.setSelectedModel(appCtx, model)
                                        }
                                        OcrSettingsLiveSession.update {
                                            it.copy(
                                                downloadingVlmOcrModel = null,
                                                vlmOcrDownloadStatus = null,
                                                actionMessageIsError = if (ok) false else it.actionMessageIsError,
                                                actionMessage = if (ok) "Installed ${model.shortName}" else it.actionMessage,
                                                messageNonce = if (ok) it.messageNonce + 1L else it.messageNonce,
                                                refreshNonce = if (ok) it.refreshNonce + 1L else it.refreshNonce
                                            )
                                        }
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Download, contentDescription = "Download AI Text Reader model")
                            }
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showClearCacheDialog) {
        AlertDialog(
            onDismissRequest = { showClearCacheDialog = false },
            title = { Text("Clear OCR Text Cache?") },
            text = {
                Text("This will remove all cached text recognized from photos. You can re-index photos at any time using your selected engine and models.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val ocrActive = com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.taskStates.value[
                            com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.TASK_OCR
                        ]?.running == true
                        if (ocrActive) {
                            actionMessageIsError = true
                            actionMessage = "Stop active OCR indexing before clearing cache."
                            showClearCacheDialog = false
                            return@TextButton
                        }
                        scope.launch(Dispatchers.IO) {
                            val deleted = TesseractOcr.clearCachedResults(context)
                            withContext(Dispatchers.Main) {
                                actionMessageIsError = false
                                actionMessage = "Cleared $deleted cached OCR text results."
                                showClearCacheDialog = false
                                refreshStats()
                            }
                        }
                    }
                ) {
                    Text("Clear All", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ModelOptionCard(
    model: TesseractModel,
    isSelected: Boolean,
    storageBytes: Long,
    onSelect: () -> Unit,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val cardBorder = if (isSelected) {
        BorderStroke(2.dp, accentColor)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    }

    val cardBg = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .clickable { onSelect() }
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accentColor.copy(alpha = 0.15f),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            icon,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            model.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            shape = CircleShape,
                            color = accentColor.copy(alpha = 0.18f)
                        ) {
                            Text(
                                model.tag,
                                style = MaterialTheme.typography.labelSmall,
                                color = accentColor,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        model.shortName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                RadioButton(
                    selected = isSelected,
                    onClick = onSelect
                )
            }

            Text(
                model.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ModelPill(label = "Speed", value = model.speedSummary, modifier = Modifier.weight(1f))
                ModelPill(label = "Accuracy", value = model.accuracySummary, modifier = Modifier.weight(1f))
                ModelPill(
                    label = "Storage",
                    value = if (storageBytes > 0) "${storageBytes / (1024 * 1024)} MB" else "APK Bundled",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ModelPill(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.8f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

@Composable
private fun MetricCompareBox(title: String, fastValue: String, bestValue: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Fast:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    fastValue,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Best:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    bestValue,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }
    }
}

private data class OcrSettingsLiveState(
    val installingLanguageCode: String? = null,
    val installingPpOcrPack: String? = null,
    val downloadingVlmOcrModel: String? = null,
    val vlmOcrDownloadStatus: String? = null,
    val actionMessage: String? = null,
    val actionMessageIsError: Boolean = false,
    val messageNonce: Long = 0L,
    val refreshNonce: Long = 0L
)

private object OcrSettingsLiveSession {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(OcrSettingsLiveState())
    val state: StateFlow<OcrSettingsLiveState> = _state.asStateFlow()
    val current: OcrSettingsLiveState get() = _state.value
    fun update(transform: (OcrSettingsLiveState) -> OcrSettingsLiveState) = _state.update(transform)
}

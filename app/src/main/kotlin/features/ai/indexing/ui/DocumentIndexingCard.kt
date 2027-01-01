package com.amresalehin.emre.ai.indexing

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emre.ai.embeddings.SemanticModelManager
import kotlin.math.roundToInt
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emre.notes.KnowledgeLinkEvents
import com.amresalehin.emre.notes.KnowledgeUri
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.notes.SidecarTagCodec
import com.amresalehin.emre.ai.documents.KnowledgeFileWatcher
import com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.people.ui.IndexingCardAction
import com.amresalehin.emre.people.ui.IndexingCardActionButtonGrid
import com.amresalehin.emre.notes.AddIndexedFolderDialog
import com.amresalehin.emre.notes.VaultFolderPickerDialog

@Composable
private fun KnowledgeVaultIcon(
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified
) {
    Box(
        modifier = modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 1.6.dp.toPx()
            val cornerLength = 4.5.dp.toPx()
            val w = size.width
            val h = size.height

            // Match the scanner-frame corners used by OCR, Vision, Search, and Face icons.
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(0f, cornerLength), strokeWidth)

            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w, cornerLength), strokeWidth)

            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(0f, h - cornerLength), strokeWidth)

            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w, h - cornerLength), strokeWidth)
        }
        Icon(
            imageVector = Icons.Outlined.FolderCopy,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = tint
        )
    }
}

private data class VaultIndexingSnapshot(
    val totalFiles: Int = 0,
    val indexedDocs: Int = 0,
    val failedDocs: Int = 0,
    val vaultPathDisplay: String = "Device Storage",
    val vaultFullPath: String = "",
    val fullStorageEnabled: Boolean = true,
    val fullStoragePath: String = "",
    val extraFolders: List<File> = emptyList(),
    val availableFolders: List<File> = emptyList(),
    val localModelInstalled: Boolean = false
)

@Composable
fun KnowledgeVaultIndexingCard(
    cardBackground: Color,
    cardBorder: BorderStroke,
    numberFormat: NumberFormat,
    modifier: Modifier = Modifier,
    isModelInstalled: Boolean? = null,
    isDownloadingModel: Boolean = false,
    downloadBytes: Long = 0L,
    downloadTotalBytes: Long = 0L,
    downloadError: String? = null,
    selectedProfile: SemanticModelProfile? = null,
    onSelectProfile: ((SemanticModelProfile) -> Unit)? = null,
    onDownloadModel: (() -> Unit)? = null,
    onStopDownload: (() -> Unit)? = null,
    onOpenAiSettings: (() -> Unit)? = null,
    refreshTrigger: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val allTaskStates by IndexingForegroundService.taskStates.collectAsState()
    val knowledgeTask = allTaskStates[IndexingForegroundService.TASK_KNOWLEDGE]
    val isIndexing = knowledgeTask?.running == true && knowledgeTask.paused != true
    val isPaused = knowledgeTask?.running == true && knowledgeTask.paused == true
    val isTaskActive = knowledgeTask?.running == true
    var isCleaning by remember { mutableStateOf(false) }
    var isClearingIndex by remember { mutableStateOf(false) }
    var lastError by remember { mutableStateOf<String?>(null) }
    var dismissedDownloadError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(downloadError, isDownloadingModel) {
        if (isDownloadingModel || downloadError.isNullOrBlank()) dismissedDownloadError = null
    }

    LaunchedEffect(knowledgeTask?.running, knowledgeTask?.processed) {
        if (knowledgeTask?.running == false) {
            refreshTick++
        }
        val err = knowledgeTask?.error
        if (!err.isNullOrBlank() && err != "Cancelled") {
            lastError = err
        }
    }
    var showFolderPicker by remember { mutableStateOf(false) }
    var showAddFolderDialog by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf(VaultIndexingSnapshot()) }
    var isCountingFiles by remember { mutableStateOf(false) }
    var localProfile by remember { mutableStateOf(SemanticIndexingSettings.getSelectedProfile(context.applicationContext)) }
    val activeProfile = selectedProfile ?: localProfile
    var autoIndexEnabled by remember {
        mutableStateOf(KnowledgeIndexingSettings.load(context.applicationContext).autoIndexEnabled)
    }
    var includeAiMedia by remember {
        mutableStateOf(KnowledgeIndexingSettings.load(context.applicationContext).includeAiDescribedMedia)
    }
    var includeOcrOnlyMedia by remember {
        mutableStateOf(KnowledgeIndexingSettings.load(context.applicationContext).includeOcrOrTranscriptOnlyMedia)
    }

    LaunchedEffect(Unit) {
        KnowledgeLinkEvents.version.collect { refreshTick++ }
    }

    // Stage 1 (Instant): discover top-level folders + indexed SQLite count without blocking on recursive storage walk.
    LaunchedEffect(refreshTick, refreshTrigger, isModelInstalled, isDownloadingModel, activeProfile) {
        val kbCfg = KnowledgeIndexingSettings.load(context.applicationContext)
        autoIndexEnabled = kbCfg.autoIndexEnabled
        includeAiMedia = kbCfg.includeAiDescribedMedia
        includeOcrOnlyMedia = kbCfg.includeOcrOrTranscriptOnlyMedia
        localProfile = SemanticIndexingSettings.getSelectedProfile(context.applicationContext)
        val fastSnapshot = withContext(Dispatchers.IO) {
            runCatching {
                val appCtx = context.applicationContext
                val root = KnowledgeVaultManager.resolveVaultRoot(appCtx)
                val fullStorageEnabled = KnowledgeVaultManager.isFullStorageIndexingEnabled(appCtx)
                val fullStorageRoot = KnowledgeVaultManager.resolveFullExternalStorageRoot()
                val allIndexedExtras = KnowledgeVaultManager.getIndexedFolders(appCtx)
                val extras = allIndexedExtras
                    .filter { folder ->
                        folder.absolutePath != root.absolutePath &&
                            (!fullStorageEnabled || fullStorageRoot == null ||
                                !UnifiedKnowledgeIndexer.isPathInsideRoot(folder.absolutePath, fullStorageRoot.absolutePath))
                    }
                val discoveredFolders = buildList {
                    if (root.exists() && root.isDirectory) add(root)
                    fullStorageRoot
                        ?.listFiles()
                        ?.filter { child ->
                            child.isDirectory &&
                                child.canRead() &&
                                !child.name.startsWith(".") &&
                                !UnifiedKnowledgeIndexer.isIgnoredDirectoryName(child.name)
                        }
                        ?.sortedBy { it.name.lowercase() }
                        ?.forEach { add(it) }
                    allIndexedExtras
                        .filter { it.exists() && it.isDirectory }
                        .forEach { add(it) }
                }.distinctBy { it.absolutePath }
                val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
                val modelReady = SemanticModelManager.isKnowledgeModelInstalled(appCtx, profile)
                val activeRootPaths = KnowledgeVaultManager.getAllKnowledgeRoots(appCtx)
                    .map { it.first.absolutePath }
                val store = MediaKnowledgeStore.getInstance(appCtx)
                val indexedKeys = store.getIndexedHashes(profile.knowledgeModelId).keys
                val failedKeys = store.getFailedHashes(profile.knowledgeModelId).keys
                fun isScopedKnowledgeUri(uri: String): Boolean {
                    if (!uri.startsWith("note://", ignoreCase = true) &&
                        !uri.startsWith("file://", ignoreCase = true)
                    ) {
                        return false
                    }
                    val localPath = KnowledgeUri.extractLocalPath(uri) ?: return false
                    return activeRootPaths.any { rootPath ->
                        UnifiedKnowledgeIndexer.isPathInsideRoot(localPath, rootPath)
                    }
                }
                val indexedMediaSynth = if (com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isMediaKnowledgeEnabled(kbCfg)) {
                    runCatching {
                        store.listIndexedDocuments(
                            modelId = profile.knowledgeModelId,
                            onlyFilesAndNotes = false,
                            limit = Int.MAX_VALUE
                        ).count { com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isSynthesizedMediaFingerprint(it.fileFingerprint) }
                    }.getOrDefault(0)
                } else {
                    0
                }
                val indexedVault = indexedKeys.count { isScopedKnowledgeUri(it) } + indexedMediaSynth
                val failedVault = failedKeys.count { uri -> uri !in indexedKeys && isScopedKnowledgeUri(uri) }
                snapshot.copy(
                    indexedDocs = indexedVault,
                    failedDocs = failedVault,
                    vaultPathDisplay = root.name.ifBlank { "Device Storage" },
                    vaultFullPath = root.absolutePath,
                    fullStorageEnabled = fullStorageEnabled,
                    fullStoragePath = fullStorageRoot?.absolutePath.orEmpty(),
                    extraFolders = extras,
                    availableFolders = discoveredFolders,
                    localModelInstalled = modelReady
                )
            }.getOrDefault(snapshot)
        }
        snapshot = fastSnapshot

        // Stage 2 (Background): compute recursive file count asynchronously so folders render immediately.
        isCountingFiles = true
        val countedTotal = try {
            withContext(Dispatchers.IO) {
                runCatching {
                    UnifiedKnowledgeIndexer.countAllKnowledgeFiles(context.applicationContext)
                }.getOrDefault(fastSnapshot.totalFiles)
            }
        } finally {
            isCountingFiles = false
        }
        snapshot = snapshot.copy(totalFiles = countedTotal)
    }

    val effectiveModelInstalled = isModelInstalled ?: snapshot.localModelInstalled
    val downloadProgress = if (isDownloadingModel && downloadTotalBytes > 0L) {
        (downloadBytes.toFloat() / downloadTotalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val liveTotal = if (isTaskActive && (knowledgeTask?.total ?: 0) > 0) {
        knowledgeTask!!.total
    } else {
        snapshot.totalFiles
    }
    val liveProcessed = if (isTaskActive) {
        knowledgeTask?.processed ?: 0
    } else {
        snapshot.indexedDocs
    }
    val liveFailed = if (isTaskActive) {
        knowledgeTask?.failed ?: 0
    } else {
        snapshot.failedDocs
    }
    val rawProgress = if (liveTotal > 0) {
        (liveProcessed.toFloat() / liveTotal.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val effectiveProgress = if (isDownloadingModel) downloadProgress else rawProgress
    val downloadPercent = (downloadProgress * 100f).roundToInt()
    val indexPercent = when {
        liveTotal <= 0 -> 0
        liveProcessed >= liveTotal -> 100
        else -> (rawProgress * 100f).toInt().coerceIn(0, 99)
    }
    val animatedProgress by animateFloatAsState(targetValue = effectiveProgress, label = "knowledge_index_progress")
    val isActive = isIndexing || isDownloadingModel
    val isCompleted = effectiveModelInstalled && !isTaskActive && !isDownloadingModel && snapshot.totalFiles > 0 && snapshot.indexedDocs >= snapshot.totalFiles
    val hasOnlyFailuresLeft = effectiveModelInstalled && !isTaskActive && !isDownloadingModel &&
        snapshot.totalFiles > 0 && snapshot.failedDocs > 0 &&
        snapshot.indexedDocs < snapshot.totalFiles &&
        (snapshot.indexedDocs + snapshot.failedDocs) >= snapshot.totalFiles

    fun requestModelDownload() {
        lastError = null
        if (onDownloadModel != null) {
            onDownloadModel.invoke()
        } else {
            IndexingForegroundService.downloadSemanticModel(context.applicationContext, force = false)
        }
    }

    fun requestStopDownload() {
        if (onStopDownload != null) {
            onStopDownload.invoke()
        } else {
            IndexingForegroundService.cancel(context.applicationContext, IndexingForegroundService.TASK_SEMANTIC_MODEL)
        }
    }

    fun triggerIndexing(rescanAll: Boolean = false) {
        if (isDownloadingModel) return
        if (!effectiveModelInstalled) {
            requestModelDownload()
            return
        }
        if (isTaskActive) {
            if (isPaused) {
                IndexingForegroundService.resume(context.applicationContext, IndexingForegroundService.TASK_KNOWLEDGE)
            } else {
                IndexingForegroundService.pause(context.applicationContext, IndexingForegroundService.TASK_KNOWLEDGE)
            }
            return
        }
        lastError = null
        IndexingForegroundService.startKnowledge(context.applicationContext, rescanAll = rescanAll)
    }

    fun triggerCleanSidecars() {
        if (isCleaning) return
        isCleaning = true
        scope.launch {
            val removed = withContext(Dispatchers.IO) {
                runCatching {
                    KnowledgeVaultManager.getAllKnowledgeRoots(context.applicationContext)
                        .sumOf { (root, _) ->
                            SidecarTagCodec.cleanOrphanSidecars(root, dryRun = false)
                        }
                }.getOrDefault(0)
            }
            isCleaning = false
            Toast.makeText(
                context,
                if (removed > 0) "Cleaned $removed orphan sidecars" else "No orphan sidecars found",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun triggerClearIndex() {
        if (isClearingIndex || isTaskActive) return
        isClearingIndex = true
        lastError = null
        scope.launch {
            val cleared = withContext(Dispatchers.IO) {
                runCatching {
                    val count = UnifiedKnowledgeIndexer.clearKnowledgeIndex(context.applicationContext)
                    IndexingForegroundService.clearIdleTaskSnapshot(
                        context.applicationContext,
                        IndexingForegroundService.TASK_KNOWLEDGE
                    )
                    count
                }.getOrDefault(0)
            }
            isClearingIndex = false
            refreshTick++
            Toast.makeText(
                context,
                if (cleared > 0) "Cleared $cleared indexed files" else "Knowledge index already empty",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("knowledge_vault_card")
    ) {
        val needsAllFilesPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            snapshot.fullStorageEnabled &&
            !Environment.isExternalStorageManager()
        val failedSuffix = if (liveFailed > 0) " · ${numberFormat.format(liveFailed)} failed" else ""
        val knowledgeSubtitle = when {
            isDownloadingModel -> if (downloadTotalBytes > 0L) "Downloading model · $downloadPercent%" else "Downloading model…"
            isPaused -> if (liveTotal > 0) {
                "Paused · ${numberFormat.format(liveProcessed.coerceAtMost(liveTotal))} / ${numberFormat.format(liveTotal)} files$failedSuffix"
            } else {
                "Paused$failedSuffix"
            }
            !effectiveModelInstalled -> "Model not downloaded"
            liveTotal > 0 -> "${numberFormat.format(liveProcessed.coerceAtMost(liveTotal))} / ${numberFormat.format(liveTotal)} files$failedSuffix"
            liveProcessed > 0 -> "${numberFormat.format(liveProcessed)} files indexed$failedSuffix"
            needsAllFilesPermission -> "Grant All Files Access to index storage"
            isCountingFiles -> "Scanning folders…"
            else -> "No files indexed$failedSuffix"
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
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        KnowledgeVaultIcon(tint = MaterialTheme.colorScheme.onSurface)
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Knowledge",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = knowledgeSubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(iterations = Int.MAX_VALUE)
                            .testTag("knowledge_status_subtitle")
                    )
                }

                if (isDownloadingModel || isTaskActive) {
                    IconButton(
                        onClick = {
                            if (isDownloadingModel) {
                                requestStopDownload()
                            } else {
                                IndexingForegroundService.cancel(
                                    context.applicationContext,
                                    IndexingForegroundService.TASK_KNOWLEDGE
                                )
                            }
                        },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("knowledge_stop_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Cancel",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }

                // Dynamic Corner Box matching sibling cards (SemanticIndexingCard / OcrIndexingCard)
                Surface(
                    onClick = {
                        when {
                            isDownloadingModel -> requestStopDownload()
                            isTaskActive -> triggerIndexing(rescanAll = false)
                            !effectiveModelInstalled -> requestModelDownload()
                            needsAllFilesPermission && snapshot.totalFiles == 0 -> {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }.onFailure {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                }
                            }
                            isCompleted || hasOnlyFailuresLeft -> triggerIndexing(rescanAll = true)
                            else -> triggerIndexing(rescanAll = false)
                        }
                    },
                    enabled = !isClearingIndex,
                    shape = RoundedCornerShape(14.dp),
                    color = when {
                        isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        isPaused -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        1.dp,
                        when {
                            isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                            isPaused -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        }
                    ),
                    modifier = Modifier
                        .height(40.dp)
                        .defaultMinSize(minWidth = 92.dp)
                        .testTag("knowledge_corner_box_action")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        when {
                            isDownloadingModel -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "$downloadPercent% · Saving",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                )
                            }
                            !effectiveModelInstalled -> {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "Download embedding model",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Download",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                            isIndexing -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "$indexPercent%",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Outlined.Pause,
                                    contentDescription = "Pause",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            isPaused -> {
                                Icon(
                                    imageVector = Icons.Outlined.PlayArrow,
                                    contentDescription = "Resume",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Resume ($indexPercent%)",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                )
                            }
                            isCompleted -> {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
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
                            hasOnlyFailuresLeft -> {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = "Retry",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Retry ($indexPercent%)",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                            else -> {
                                Icon(
                                    imageVector = Icons.Outlined.PlayArrow,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (snapshot.indexedDocs > 0 && snapshot.totalFiles > 0) {
                                        "Start ($indexPercent%)"
                                    } else {
                                        "Start"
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

            // Minimalist Divider with integrated 2dp Progress Indicator matching sibling cards
            if (expanded || effectiveProgress > 0f || isActive) {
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
                    if ((isIndexing && liveTotal <= 0) || (isDownloadingModel && downloadTotalBytes <= 0L)) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent
                        )
                    } else if (effectiveProgress > 0f) {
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

            // Unified Minimal Body: Folders ("All folders" pill + scrollable chips) matching sibling cards
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val activeVaultError = lastError?.takeIf { it.isNotBlank() && it != "Cancelled" }
                        ?: downloadError?.takeIf { !effectiveModelInstalled && it.isNotBlank() && it != "Cancelled" && it != dismissedDownloadError }
                    IndexingCardIssuesSection(
                        failedCount = liveFailed,
                        errorMessage = activeVaultError,
                        isRunning = isTaskActive || isDownloadingModel,
                        numberFormat = numberFormat,
                        itemWordSingular = "file",
                        itemWordPlural = "files",
                        failedVerb = "failed to index",
                        primaryActionLabel = if (liveFailed > 0 && effectiveModelInstalled && !isTaskActive && !isDownloadingModel && !isClearingIndex) "Retry" else null,
                        onPrimaryAction = if (liveFailed > 0 && effectiveModelInstalled && !isTaskActive && !isDownloadingModel && !isClearingIndex) {
                            { triggerIndexing(rescanAll = false) }
                        } else null,
                        onDismiss = if (activeVaultError != null) {
                            {
                                lastError = null
                                dismissedDownloadError = downloadError
                                IndexingForegroundService.clearIdleTaskSnapshot(
                                    context.applicationContext,
                                    IndexingForegroundService.TASK_KNOWLEDGE
                                )
                                IndexingForegroundService.clearIdleTaskSnapshot(
                                    context.applicationContext,
                                    IndexingForegroundService.TASK_SEMANTIC_MODEL
                                )
                            }
                        } else null,
                        sectionTestTag = "knowledge_error_section",
                        countTestTag = "knowledge_error_count_text",
                        messageTestTag = "knowledge_error_message",
                        dismissActionTestTag = "knowledge_error_dismiss_button",
                        dismissIconTestTag = "knowledge_error_dismiss_icon"
                    )
                    val quickStorageFolders = snapshot.availableFolders
                    val indexedFolderPaths = remember(snapshot.extraFolders, refreshTick) {
                        KnowledgeVaultManager.getIndexedFolders(context.applicationContext)
                            .mapTo(HashSet()) { it.absolutePath }
                    }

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

                        val foldersEnabled = !isTaskActive && !isClearingIndex && !isDownloadingModel
                        val folderAlpha = if (foldersEnabled) 1f else 0.45f
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (snapshot.fullStorageEnabled) {
                                MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (foldersEnabled) 1f else 0.6f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                1.dp,
                                if (snapshot.fullStorageEnabled) {
                                    MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (foldersEnabled) 1f else 0.6f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                }
                            ),
                            modifier = Modifier
                                .height(36.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(enabled = foldersEnabled) {
                                    lastError = null
                                    IndexingForegroundService.clearIdleTaskSnapshot(
                                        context.applicationContext,
                                        IndexingForegroundService.TASK_KNOWLEDGE
                                    )
                                    KnowledgeVaultManager.setFullStorageIndexingEnabled(
                                        context.applicationContext,
                                        !snapshot.fullStorageEnabled
                                    )
                                    refreshTick++
                                }
                                .testTag("knowledge_folders_all_pill")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp)
                            ) {
                                Text(
                                    text = "All folders",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.sp,
                                        fontWeight = if (snapshot.fullStorageEnabled) FontWeight.SemiBold else FontWeight.Normal,
                                        color = (if (snapshot.fullStorageEnabled) {
                                            MaterialTheme.colorScheme.inverseOnSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }).copy(alpha = folderAlpha)
                                    )
                                )
                            }
                        }
                    }

                    if (quickStorageFolders.isNotEmpty()) {
                        val foldersEnabled = !isTaskActive && !isClearingIndex && !isDownloadingModel
                        Spacer(Modifier.height(4.dp))
                        CenteredScrollablePillRow(
                            rowModifier = Modifier.testTag("knowledge_folders_horizontal_row"),
                            spacing = 8.dp
                        ) {
                            quickStorageFolders.forEach { folder ->
                                val isSelected = !snapshot.fullStorageEnabled && folder.absolutePath in indexedFolderPaths
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (foldersEnabled) 1f else 0.6f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSelected) {
                                            MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (foldersEnabled) 1f else 0.6f)
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        }
                                    ),
                                    modifier = Modifier
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable(enabled = foldersEnabled) {
                                            lastError = null
                                            IndexingForegroundService.clearIdleTaskSnapshot(
                                                context.applicationContext,
                                                IndexingForegroundService.TASK_KNOWLEDGE
                                            )
                                            scope.launch {
                                                withContext(Dispatchers.IO) {
                                                    if (snapshot.fullStorageEnabled) {
                                                        KnowledgeVaultManager.setFullStorageIndexingEnabled(
                                                            context.applicationContext,
                                                            false
                                                        )
                                                        KnowledgeVaultManager.replaceIndexedFolders(
                                                            context.applicationContext,
                                                            listOf(folder.absolutePath)
                                                        )
                                                    } else if (isSelected) {
                                                        KnowledgeVaultManager.removeIndexedFolder(
                                                            context.applicationContext,
                                                            folder.absolutePath
                                                        )
                                                    } else {
                                                        KnowledgeVaultManager.addIndexedFolder(
                                                            context.applicationContext,
                                                            folder.absolutePath
                                                        )
                                                    }
                                                }
                                                refreshTick++
                                            }
                                        }
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 14.dp)
                                    ) {
                                        Text(
                                            text = folder.name.ifBlank { folder.absolutePath },
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontSize = 13.sp,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (isSelected) {
                                                    MaterialTheme.colorScheme.inverseOnSurface
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                }
                                            ),
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    // Embedding Model capsule matching SemanticIndexingCard
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Model",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val canSwitchModel = !isTaskActive && !isDownloadingModel && !isClearingIndex
                                val switchAlpha = if (canSwitchModel) 1f else 0.45f
                                listOf(
                                    SemanticModelProfile.FAST to "knowledge_model_pill_fast",
                                    SemanticModelProfile.ACCURATE_MULTILINGUAL to "knowledge_model_pill_accurate"
                                ).forEach { (profileOption, tag) ->
                                    val isActiveOption = activeProfile == profileOption
                                    Surface(
                                        onClick = {
                                            if (canSwitchModel) {
                                                lastError = null
                                                if (activeProfile != profileOption) {
                                                    localProfile = profileOption
                                                    if (onSelectProfile != null) {
                                                        onSelectProfile(profileOption)
                                                    } else {
                                                        SemanticIndexingSettings.setSelectedProfile(
                                                            context.applicationContext,
                                                            profileOption
                                                        )
                                                    }
                                                    refreshTick++
                                                } else if (!effectiveModelInstalled) {
                                                    requestModelDownload()
                                                }
                                            }
                                        },
                                        enabled = canSwitchModel,
                                        shape = CircleShape,
                                        color = if (isActiveOption) {
                                            MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (canSwitchModel) 1f else 0.6f)
                                        } else {
                                            Color.Transparent
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(38.dp)
                                            .testTag(tag)
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = 10.dp)
                                        ) {
                                            Text(
                                                text = profileOption.shortLabel,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontSize = 13.sp,
                                                    fontWeight = if (isActiveOption) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = (if (isActiveOption) {
                                                        MaterialTheme.colorScheme.inverseOnSurface
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    }).copy(alpha = switchAlpha)
                                                ),
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                val next = !includeAiMedia
                                includeAiMedia = next
                                KnowledgeIndexingSettings.saveIncludeAiDescribedMedia(context.applicationContext, next)
                                UnifiedKnowledgeIndexer.invalidateCountCache()
                                refreshTick++
                            }
                            .padding(vertical = 2.dp)
                            .testTag("knowledge_include_ai_media_row"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "AI-Described Media",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            )
                            Text(
                                text = "Index AI descriptions, OCR, people & EXIF",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = includeAiMedia,
                            onCheckedChange = { enabled ->
                                includeAiMedia = enabled
                                KnowledgeIndexingSettings.saveIncludeAiDescribedMedia(context.applicationContext, enabled)
                                UnifiedKnowledgeIndexer.invalidateCountCache()
                                refreshTick++
                            }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                val next = !includeOcrOnlyMedia
                                includeOcrOnlyMedia = next
                                KnowledgeIndexingSettings.saveIncludeOcrOrTranscriptOnlyMedia(context.applicationContext, next)
                                UnifiedKnowledgeIndexer.invalidateCountCache()
                                refreshTick++
                            }
                            .padding(vertical = 2.dp)
                            .testTag("knowledge_include_ocr_media_row"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "OCR & Transcript-Only Media",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            )
                            Text(
                                text = "Include scans & transcripts without AI description",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = includeOcrOnlyMedia,
                            onCheckedChange = { enabled ->
                                includeOcrOnlyMedia = enabled
                                KnowledgeIndexingSettings.saveIncludeOcrOrTranscriptOnlyMedia(context.applicationContext, enabled)
                                UnifiedKnowledgeIndexer.invalidateCountCache()
                                refreshTick++
                            }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                val next = !autoIndexEnabled
                                autoIndexEnabled = next
                                KnowledgeIndexingSettings.saveAutoIndexEnabled(context.applicationContext, next)
                                IndexingForegroundService.markAutoTask(
                                    context.applicationContext,
                                    IndexingForegroundService.TASK_KNOWLEDGE,
                                    next
                                )
                                if (next) {
                                    KnowledgeFileWatcher.start(context.applicationContext)
                                } else {
                                    KnowledgeFileWatcher.stop()
                                }
                            }
                            .padding(vertical = 2.dp)
                            .testTag("knowledge_auto_index_row"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Auto-Index",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        Switch(
                            checked = autoIndexEnabled,
                            onCheckedChange = { enabled ->
                                autoIndexEnabled = enabled
                                KnowledgeIndexingSettings.saveAutoIndexEnabled(context.applicationContext, enabled)
                                IndexingForegroundService.markAutoTask(
                                    context.applicationContext,
                                    IndexingForegroundService.TASK_KNOWLEDGE,
                                    enabled
                                )
                                if (enabled) {
                                    KnowledgeFileWatcher.start(context.applicationContext)
                                } else {
                                    KnowledgeFileWatcher.stop()
                                }
                            }
                        )
                    }

                    Spacer(Modifier.height(2.dp))

                    IndexingCardActionButtonGrid(
                        actions = buildList {
                            if (isTaskActive) {
                                add(
                                    IndexingCardAction(
                                        label = "Stop",
                                        leadingIcon = Icons.Outlined.Close,
                                        isDestructive = true,
                                        onClick = {
                                            IndexingForegroundService.cancel(
                                                context.applicationContext,
                                                IndexingForegroundService.TASK_KNOWLEDGE
                                            )
                                        },
                                        testTag = "knowledge_action_stop"
                                    )
                                )
                            } else if (effectiveModelInstalled && snapshot.totalFiles > 0) {
                                add(
                                    IndexingCardAction(
                                        label = "Re-index",
                                        leadingIcon = Icons.Outlined.Refresh,
                                        enabled = !isTaskActive && !isDownloadingModel && !isClearingIndex,
                                        onClick = { triggerIndexing(rescanAll = true) },
                                        testTag = "knowledge_action_reindex"
                                    )
                                )
                            }
                            if (!snapshot.fullStorageEnabled) {
                                add(
                                    IndexingCardAction(
                                        label = "Add Folder",
                                        leadingIcon = Icons.Outlined.Add,
                                        onClick = { showAddFolderDialog = true },
                                        testTag = "knowledge_action_add_folder"
                                    )
                                )
                            }
                            add(
                                IndexingCardAction(
                                    label = "Notes Folder",
                                    leadingIcon = Icons.Outlined.Edit,
                                    onClick = { showFolderPicker = true },
                                    testTag = "knowledge_action_change_vault"
                                )
                            )
                            add(
                                IndexingCardAction(
                                    label = "Clean Temp Files",
                                    leadingIcon = Icons.Outlined.DeleteOutline,
                                    enabled = !isCleaning,
                                    isDestructive = true,
                                    onClick = { triggerCleanSidecars() },
                                    testTag = "knowledge_action_clean_sidecars"
                                )
                            )
                            if (!effectiveModelInstalled && !isDownloadingModel) {
                                add(
                                    IndexingCardAction(
                                        label = "Download",
                                        leadingIcon = Icons.Default.Download,
                                        onClick = { requestModelDownload() },
                                        testTag = "knowledge_action_download"
                                    )
                                )
                            }
                            if (!isTaskActive && (snapshot.indexedDocs > 0 || snapshot.failedDocs > 0)) {
                                add(
                                    IndexingCardAction(
                                        label = "Clear Index",
                                        leadingIcon = Icons.Outlined.DeleteOutline,
                                        enabled = !isClearingIndex,
                                        isDestructive = true,
                                        onClick = { triggerClearIndex() },
                                        testTag = "knowledge_action_clear_index"
                                    )
                                )
                            }
                            if (onOpenAiSettings != null) {
                                add(
                                    IndexingCardAction(
                                        label = "Settings",
                                        leadingIcon = Icons.Outlined.Settings,
                                        onClick = onOpenAiSettings,
                                        testTag = "knowledge_action_settings"
                                    )
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    if (showFolderPicker) {
        VaultFolderPickerDialog(
            currentPath = snapshot.vaultFullPath,
            onDismiss = { showFolderPicker = false },
            onUpdated = {
                showFolderPicker = false
                refreshTick++
            }
        )
    }

    if (showAddFolderDialog) {
        AddIndexedFolderDialog(
            onDismiss = { showAddFolderDialog = false },
            onAdded = {
                showAddFolderDialog = false
                refreshTick++
            }
        )
    }
}

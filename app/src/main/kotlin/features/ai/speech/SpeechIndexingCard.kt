package com.amresalehin.emre.ai.speech

import com.amresalehin.emre.ai.indexing.IndexingCardIssuesSection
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
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emre.backup.BackupRestoreEvents
import com.amresalehin.emre.notes.KnowledgeLinkEvents
import com.amresalehin.emre.notes.KnowledgeUri
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.people.ui.IndexingCardAction
import com.amresalehin.emre.people.ui.IndexingCardActionButtonGrid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Composable
private fun SpeechScannerIcon(tint: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 1.6.dp.toPx()
            val cornerLength = 4.5.dp.toPx()
            val w = size.width
            val h = size.height

            // Match the scanner-frame geometry used by the other indexing cards.
            drawLine(tint, Offset(0f, 0f), Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, Offset(0f, 0f), Offset(0f, cornerLength), strokeWidth)

            drawLine(tint, Offset(w, 0f), Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, Offset(w, 0f), Offset(w, cornerLength), strokeWidth)

            drawLine(tint, Offset(0f, h), Offset(cornerLength, h), strokeWidth)
            drawLine(tint, Offset(0f, h), Offset(0f, h - cornerLength), strokeWidth)

            drawLine(tint, Offset(w, h), Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, Offset(w, h), Offset(w, h - cornerLength), strokeWidth)

            // Draw a compact 14dp microphone glyph in the centre, matching sibling icon scale.
            val glyphInset = (24.dp.toPx() - 14.dp.toPx()) / 2f
            val glyphCenterX = w / 2f
            val micWidth = 4.6.dp.toPx()
            val micTop = glyphInset + 2.1.dp.toPx()
            val micHeight = 6.8.dp.toPx()
            val micRadius = micWidth / 2f
            val roundCap = StrokeCap.Round

            drawRoundRect(
                color = tint,
                topLeft = Offset(glyphCenterX - micWidth / 2f, micTop),
                size = androidx.compose.ui.geometry.Size(micWidth, micHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(micRadius, micRadius),
                style = Stroke(strokeWidth)
            )

            val cradleWidth = 9.2.dp.toPx()
            val cradleTop = glyphInset + 5.3.dp.toPx()
            val cradleHeight = 6.2.dp.toPx()
            drawArc(
                color = tint,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(glyphCenterX - cradleWidth / 2f, cradleTop),
                size = androidx.compose.ui.geometry.Size(cradleWidth, cradleHeight),
                style = Stroke(strokeWidth, cap = roundCap)
            )

            val stemTop = cradleTop + cradleHeight / 2f
            val stemBottom = glyphInset + 13.2.dp.toPx()
            drawLine(
                tint,
                Offset(glyphCenterX, stemTop),
                Offset(glyphCenterX, stemBottom),
                strokeWidth,
                roundCap
            )
            drawLine(
                tint,
                Offset(glyphCenterX - 2.6.dp.toPx(), stemBottom),
                Offset(glyphCenterX + 2.6.dp.toPx(), stemBottom),
                strokeWidth,
                roundCap
            )
        }
    }
}

private data class SpeechAudioCounts(
    val totalAudioFiles: Int = 0,
    val indexedAudioFiles: Int = 0,
    val failedAudioFiles: List<File> = emptyList()
)

/**
 * Speech-to-text indexing card matching sibling Indexing Status cards (`OcrIndexingCard`,
 * `AiIndexingCard`, `SemanticIndexingCard`, `FaceRecognitionCard`, `KnowledgeVaultIndexingCard`,
 * and `KnowledgeGraphIndexingCard`) in header layout, corner box pause/resume/rerun behavior,
 * expand chevron, inset 2dp divider progress bar, folder chip selection, and action grid.
 */
@Composable
fun SpeechIndexingCard(
    cardBackground: Color,
    cardBorder: BorderStroke,
    onOpenAiSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    refreshTrigger: Int = 0
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val config by SpeechToTextSettings.state.collectAsState()
    val restoreVersion by BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    val knowledgeVersion by KnowledgeLinkEvents.version.collectAsState()
    val serviceTaskStates by IndexingForegroundService.taskStates.collectAsState()
    val speechTask = serviceTaskStates[IndexingForegroundService.TASK_SPEECH]

    val speechIsActive = speechTask?.running == true
    val isPaused = speechIsActive && speechTask?.paused == true
    val isTranscribing = speechIsActive && !isPaused

    var expanded by rememberSaveable { mutableStateOf(false) }
    var whisperInstalled by remember { mutableStateOf(false) }
    var whisperAvailable by remember { mutableStateOf(false) }
    var cloudReady by remember { mutableStateOf(false) }
    val modelSession by SpeechIndexingModelSession.state.collectAsState()
    val isDownloadingModel = modelSession.isDownloadingModel
    val isDeletingModel = modelSession.isDeletingModel
    val modelProgressCurrent = modelSession.modelProgressCurrent
    val modelProgressTotal = modelSession.modelProgressTotal
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var lastError by remember { mutableStateOf<String?>(null) }
    val activeJob = modelSession.activeJob
    LaunchedEffect(modelSession.statusMessage, modelSession.lastError) {
        if (modelSession.statusMessage != null) statusMessage = modelSession.statusMessage
        if (modelSession.lastError != null) lastError = modelSession.lastError
    }
    var availableFolders by remember { mutableStateOf<List<File>>(emptyList()) }
    var audioCounts by remember { mutableStateOf(SpeechAudioCounts()) }

    val isModelOperationRunning = isDownloadingModel || isDeletingModel
    val isTaskActive = speechIsActive || isModelOperationRunning
    val isActivelyRunning = isTranscribing || isModelOperationRunning

    LaunchedEffect(Unit) { SpeechToTextSettings.load(context) }

    LaunchedEffect(context, restoreVersion, refreshTrigger) {
        availableFolders = withContext(Dispatchers.IO) {
            val roots = KnowledgeVaultManager.getAllKnowledgeRoots(context)
            val fullStorage = KnowledgeVaultManager.resolveFullExternalStorageRoot()
            buildList {
                roots.forEach { (root, _) ->
                    if (fullStorage != null && root.absolutePath == fullStorage.absolutePath) {
                        val children = root.listFiles()
                            ?.filter { it.isDirectory && it.canRead() && !it.name.startsWith(".") && !UnifiedKnowledgeIndexer.isIgnoredDirectoryName(it.name) }
                            ?.sortedBy { it.name.lowercase() }
                            .orEmpty()
                        if (children.isEmpty()) add(root) else addAll(children)
                    } else if (root.exists() && root.isDirectory && root.canRead()) {
                        add(root)
                    }
                }
            }.distinctBy { it.absolutePath }.sortedBy { it.name.lowercase() }
        }
    }

    LaunchedEffect(config.whisperTier, config.engineMode, restoreVersion, refreshTrigger, modelSession.refreshNonce) {
        val ready = withContext(Dispatchers.IO) {
            Triple(
                WhisperOnnxEngine.isInstalled(context, config.whisperTier),
                WhisperOnnxEngine.anyTierInstalled(context) != null,
                SpeechToTextEngine.isCloudSttConfigured(context)
            )
        }
        whisperInstalled = ready.first
        whisperAvailable = ready.second
        cloudReady = ready.third
    }

    val selectedFolders = config.audioTranscriptionFolders
        .filter { path -> availableFolders.any { it.absolutePath == path } }
        .toSet()
    val allFoldersSelected = selectedFolders.isEmpty()

    LaunchedEffect(
        availableFolders,
        selectedFolders,
        speechTask?.running,
        speechTask?.processed,
        knowledgeVersion,
        restoreVersion,
        refreshTrigger
    ) {
        if (speechIsActive || availableFolders.isEmpty()) return@LaunchedEffect
        audioCounts = withContext(Dispatchers.IO) {
            val profile = SemanticIndexingSettings.getSelectedProfile(context)
            val store = MediaKnowledgeStore.getInstance(context)
            val indexedUris = runCatching {
                store.getIndexedHashes(profile.knowledgeModelId).keys
            }.getOrDefault(emptySet())
            val failedUris = runCatching {
                store.getFailedHashes(profile.knowledgeModelId).keys
            }.getOrDefault(emptySet())
            val roots = if (selectedFolders.isEmpty()) {
                availableFolders
            } else {
                availableFolders.filter { it.absolutePath in selectedFolders }
            }
            val audioFiles = roots.asSequence().flatMap { root ->
                root.walkTopDown()
                    .onEnter { dir -> !UnifiedKnowledgeIndexer.isIgnoredDirectoryName(dir.name) }
                    .filter { file ->
                        file.isFile &&
                            file.extension.lowercase() in SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS
                    }
            }.distinctBy { it.absolutePath }.toList()

            var indexedCount = 0
            val failedList = ArrayList<File>()
            audioFiles.forEach { file ->
                val uri = KnowledgeUri.forFile(file.absolutePath)
                if (uri in indexedUris) indexedCount++
                if (uri in failedUris) failedList.add(file)
            }
            SpeechAudioCounts(
                totalAudioFiles = audioFiles.size,
                indexedAudioFiles = indexedCount,
                failedAudioFiles = failedList
            )
        }
    }

    LaunchedEffect(speechTask?.running, speechTask?.error, speechTask?.currentItemStatus) {
        val taskError = speechTask?.error
        when {
            !taskError.isNullOrBlank() && taskError != "Cancelled" -> {
                lastError = taskError
                statusMessage = null
            }
            taskError == "Cancelled" -> {
                lastError = null
                statusMessage = "Stopped"
            }
            !speechTask?.currentItemStatus.isNullOrBlank() -> {
                lastError = null
                statusMessage = speechTask?.currentItemStatus
            }
        }
    }

    val failedAudioFiles = audioCounts.failedAudioFiles
    val deviceSpeechReady = remember(context) {
        com.amresalehin.emre.ai.speech.AndroidLiveSpeechEngine.supportsAudioSourcePipe(context)
    }
    val engineReady = when (config.engineMode) {
        SpeechEngineMode.AUTO -> whisperAvailable || cloudReady || deviceSpeechReady
        SpeechEngineMode.DEVICE -> deviceSpeechReady
        SpeechEngineMode.LOCAL -> whisperAvailable
        SpeechEngineMode.CLOUD -> cloudReady
    }
    val needsCloudConfiguration = config.engineMode == SpeechEngineMode.CLOUD && !cloudReady
    val needsModelDownload = !whisperAvailable && (
        config.engineMode == SpeechEngineMode.LOCAL ||
            (config.engineMode == SpeechEngineMode.AUTO && !cloudReady && !deviceSpeechReady)
        )

    val liveProcessed = when {
        isModelOperationRunning -> modelProgressCurrent
        speechIsActive -> speechTask?.processed ?: 0
        else -> audioCounts.indexedAudioFiles
    }
    val liveTotal = when {
        isModelOperationRunning -> modelProgressTotal
        speechIsActive -> speechTask?.total ?: 0
        else -> audioCounts.totalAudioFiles
    }
    val rawProgress = if (liveTotal > 0) {
        (liveProcessed.toFloat() / liveTotal.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val progressPercent = when {
        isDownloadingModel -> (rawProgress * 100f).roundToInt().coerceIn(0, 100)
        liveTotal <= 0 -> 0
        liveProcessed >= liveTotal -> 100
        else -> (rawProgress * 100f).toInt().coerceIn(0, 99)
    }
    val animatedProgress by animateFloatAsState(targetValue = rawProgress, label = "speech_progress")

    val isCompleted = engineReady && !isTaskActive && failedAudioFiles.isEmpty() && (
        (audioCounts.totalAudioFiles > 0 && audioCounts.indexedAudioFiles >= audioCounts.totalAudioFiles) ||
            (audioCounts.totalAudioFiles == 0 && speechTask?.currentItemStatus == "No audio files in selected folders")
        )

    fun stopActiveOperation() {
        if (speechIsActive) {
            statusMessage = "Stopping…"
            IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_SPEECH)
        } else if (isModelOperationRunning) {
            activeJob?.cancel()
            statusMessage = "Stopping…"
        }
    }

    fun togglePauseSpeech() {
        if (!speechIsActive) return
        if (isPaused) {
            IndexingForegroundService.resume(context, IndexingForegroundService.TASK_SPEECH)
        } else {
            IndexingForegroundService.pause(context, IndexingForegroundService.TASK_SPEECH)
        }
    }

    fun toggleWhisperModel() {
        if (isTaskActive || config.engineMode == SpeechEngineMode.CLOUD || config.engineMode == SpeechEngineMode.DEVICE) return
        val tier = config.whisperTier
        val deleting = whisperInstalled
        val appCtx = context.applicationContext
        val job = SpeechIndexingModelSession.scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                if (deleting) {
                    val removed = WhisperOnnxEngine.deleteModel(appCtx, tier)
                    val stillInstalled = WhisperOnnxEngine.isInstalled(appCtx, tier)
                    SpeechIndexingModelSession.update {
                        it.copy(
                            statusMessage = if (removed && !stillInstalled) "Whisper model removed" else null,
                            lastError = if (removed && !stillInstalled) null else "Could not remove Whisper model",
                            refreshNonce = it.refreshNonce + 1L
                        )
                    }
                } else {
                    val result = WhisperOnnxEngine.downloadModel(appCtx, tier) { bytes, total ->
                        if (total > 0L) {
                            val pct = ((bytes * 100L) / total).toInt().coerceIn(0, 100)
                            SpeechIndexingModelSession.update { it.copy(modelProgressCurrent = pct) }
                        }
                    }
                    val nowInstalled = WhisperOnnxEngine.isInstalled(appCtx, tier)
                    SpeechIndexingModelSession.update {
                        it.copy(
                            statusMessage = if (result.isSuccess && nowInstalled) "Whisper model ready" else null,
                            lastError = if (result.isSuccess && nowInstalled) null else (result.exceptionOrNull()?.message ?: "Whisper download failed"),
                            refreshNonce = it.refreshNonce + 1L
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                SpeechIndexingModelSession.update { it.copy(statusMessage = "Model operation stopped") }
                throw cancelled
            } catch (error: Exception) {
                SpeechIndexingModelSession.update { it.copy(lastError = error.message ?: "Model operation failed") }
            } finally {
                SpeechIndexingModelSession.update {
                    it.copy(isDownloadingModel = false, isDeletingModel = false, activeJob = null)
                }
            }
        }
        SpeechIndexingModelSession.update {
            it.copy(
                isDeletingModel = deleting,
                isDownloadingModel = !deleting,
                lastError = null,
                statusMessage = null,
                modelProgressCurrent = 0,
                modelProgressTotal = if (deleting) 0 else 100,
                activeJob = job
            )
        }
        job.start()
    }

    fun transcribeSelectedAudio(rescanAll: Boolean = false) {
        if (isTaskActive || availableFolders.isEmpty()) return
        lastError = null
        statusMessage = null
        IndexingForegroundService.startSpeechTranscription(
            context = context,
            rescanAll = rescanAll
        )
    }

    fun retryFailedAudio() {
        if (isTaskActive || failedAudioFiles.isEmpty()) return
        lastError = null
        statusMessage = null
        IndexingForegroundService.startSpeechTranscription(
            context = context,
            retryFailedOnly = true
        )
    }

    fun toggleFolder(path: String) {
        val next = if (selectedFolders.isEmpty()) {
            setOf(path)
        } else if (path in selectedFolders) {
            selectedFolders - path
        } else {
            selectedFolders + path
        }
        SpeechToTextSettings.setAudioTranscriptionFolders(
            context,
            if (next.isEmpty() || next.size >= availableFolders.size) emptySet() else next
        )
    }

    val cornerBoxEnabled = when {
        isDeletingModel -> false
        isDownloadingModel || speechIsActive -> true
        needsCloudConfiguration || needsModelDownload -> true
        failedAudioFiles.isNotEmpty() && engineReady -> true
        else -> engineReady && availableFolders.isNotEmpty()
    }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("speech_indexing_card")
    ) {
        val speechNumberFormat = remember { java.text.NumberFormat.getIntegerInstance() }
        val activeFailedCount = if (speechIsActive) (speechTask?.failed ?: 0) else failedAudioFiles.size
        val hasOnlyFailuresLeft = engineReady && !speechIsActive && !isCompleted &&
            liveTotal > 0 && failedAudioFiles.isNotEmpty() &&
            (liveProcessed + failedAudioFiles.size) >= liveTotal
        val speechSubtitle = when {
            isDownloadingModel -> "Downloading model · $progressPercent%"
            isDeletingModel -> "Removing model…"
            isPaused -> buildString {
                append("Paused")
                if (liveTotal > 0) {
                    append(" · ")
                    append(speechNumberFormat.format(liveProcessed.coerceAtMost(liveTotal)))
                    append(" / ")
                    append(speechNumberFormat.format(liveTotal))
                    append(" audio files")
                }
                if (activeFailedCount > 0) {
                    append(" · ")
                    append(speechNumberFormat.format(activeFailedCount))
                    append(" failed")
                }
            }
            needsCloudConfiguration -> "Cloud STT not configured"
            needsModelDownload -> "Whisper model not downloaded"
            liveTotal > 0 -> buildString {
                append(speechNumberFormat.format(liveProcessed.coerceAtMost(liveTotal)))
                append(" / ")
                append(speechNumberFormat.format(liveTotal))
                append(" audio files")
                if (activeFailedCount > 0) {
                    append(" · ")
                    append(speechNumberFormat.format(activeFailedCount))
                    append(" failed")
                }
            }
            else -> "No audio files found"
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
                        SpeechScannerIcon(MaterialTheme.colorScheme.onSurface)
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Speech",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = speechSubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(iterations = Int.MAX_VALUE)
                            .testTag("speech_status_subtitle")
                    )
                }

                if (isTaskActive) {
                    IconButton(
                        onClick = { stopActiveOperation() },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("speech_stop_button")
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

                // Dynamic Corner Box matching sibling cards
                Surface(
                    onClick = {
                        when {
                            isDownloadingModel -> stopActiveOperation()
                            speechIsActive -> togglePauseSpeech()
                            needsCloudConfiguration -> onOpenAiSettings?.invoke() ?: run { expanded = true }
                            needsModelDownload -> toggleWhisperModel()
                            hasOnlyFailuresLeft -> retryFailedAudio()
                            isCompleted -> transcribeSelectedAudio(rescanAll = true)
                            else -> transcribeSelectedAudio(rescanAll = false)
                        }
                    },
                    enabled = cornerBoxEnabled,
                    shape = RoundedCornerShape(14.dp),
                    color = when {
                        isActivelyRunning -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        isPaused -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        1.dp,
                        when {
                            isActivelyRunning -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                            isPaused -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        }
                    ),
                    modifier = Modifier
                        .height(40.dp)
                        .defaultMinSize(minWidth = 92.dp)
                        .testTag("speech_engine_status_action")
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
                                    text = "$progressPercent% · Saving",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    ),
                                    maxLines = 1
                                )
                            }
                            isDeletingModel -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Removing",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    ),
                                    maxLines = 1
                                )
                            }
                            isTranscribing -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "$progressPercent%",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    ),
                                    maxLines = 1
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
                                    text = if (liveTotal > 0) "Resume ($progressPercent%)" else "Resume",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.secondary
                                    ),
                                    maxLines = 1
                                )
                            }
                            needsCloudConfiguration -> {
                                Icon(
                                    imageVector = Icons.Outlined.Settings,
                                    contentDescription = "Configure AI",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Configure",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    maxLines = 1
                                )
                            }
                            needsModelDownload -> {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "Download Whisper model",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Download",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    maxLines = 1
                                )
                            }
                            hasOnlyFailuresLeft -> {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = "Retry failed",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Retry (${failedAudioFiles.size})",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error
                                    ),
                                    maxLines = 1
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
                                    ),
                                    maxLines = 1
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
                                    text = if (audioCounts.indexedAudioFiles > 0 && audioCounts.totalAudioFiles > 0) {
                                        "Start ($progressPercent%)"
                                    } else {
                                        "Start"
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    maxLines = 1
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
            if (expanded || rawProgress > 0f || isTaskActive) {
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
                    if (isActivelyRunning && liveTotal <= 0) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent
                        )
                    } else if (rawProgress > 0f) {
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

            // Unified Minimal Body matching sibling cards
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndexingCardIssuesSection(
                        failedCount = if (speechIsActive) (speechTask?.failed ?: 0) else failedAudioFiles.size,
                        errorMessage = lastError,
                        isRunning = isTaskActive,
                        numberFormat = speechNumberFormat,
                        itemWordSingular = "file",
                        itemWordPlural = "files",
                        failedVerb = "failed to transcribe",
                        primaryActionLabel = if (failedAudioFiles.isNotEmpty() && engineReady) {
                            "Retry (${speechNumberFormat.format(failedAudioFiles.size)})"
                        } else null,
                        primaryActionEnabled = !isTaskActive && engineReady,
                        onPrimaryAction = if (failedAudioFiles.isNotEmpty() && engineReady) {
                            { retryFailedAudio() }
                        } else null,
                        onDismiss = if (!lastError.isNullOrBlank()) {
                            {
                                lastError = null
                                IndexingForegroundService.clearIdleTaskSnapshot(
                                    context.applicationContext,
                                    IndexingForegroundService.TASK_SPEECH
                                )
                            }
                        } else null,
                        sectionTestTag = "speech_error_section",
                        countTestTag = "speech_error_count_text",
                        messageTestTag = "speech_error_message",
                        primaryActionTestTag = "speech_error_retry_button",
                        dismissActionTestTag = "speech_error_dismiss_button",
                        dismissIconTestTag = "speech_error_dismiss_icon"
                    )
                    Text(
                        text = "Engine",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                    FileToolScrollableChoicePillRow(
                        options = SpeechEngineMode.entries,
                        selectedOption = config.engineMode,
                        labelFor = { it.label },
                        onSelect = {
                            if (!isTaskActive) {
                                lastError = null
                                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SPEECH)
                                SpeechToTextSettings.setEngineMode(context, it)
                            }
                        }
                    )

                    Text(
                        text = "Language",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                    FileToolScrollableChoicePillRow(
                        options = SpeechLanguage.entries,
                        selectedOption = config.language,
                        labelFor = { it.label },
                        onSelect = {
                            if (!isTaskActive) {
                                lastError = null
                                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SPEECH)
                                SpeechToTextSettings.setLanguage(context, it)
                            }
                        }
                    )

                    if (config.engineMode != SpeechEngineMode.CLOUD && config.engineMode != SpeechEngineMode.DEVICE) {
                        Text(
                            text = "Model",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        FileToolScrollableChoicePillRow(
                            options = WhisperModelTier.entries,
                            selectedOption = config.whisperTier,
                            labelFor = { it.shortLabel },
                            onSelect = {
                                if (!isTaskActive) {
                                    lastError = null
                                    IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SPEECH)
                                    SpeechToTextSettings.setWhisperTier(context, it)
                                }
                            }
                        )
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

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (allFoldersSelected) {
                                MaterialTheme.colorScheme.inverseSurface
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                1.dp,
                                if (allFoldersSelected) {
                                    MaterialTheme.colorScheme.inverseSurface
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                }
                            ),
                            modifier = Modifier
                                .height(36.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(enabled = !isTaskActive) {
                                    lastError = null
                                    IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SPEECH)
                                    SpeechToTextSettings.setAudioTranscriptionFolders(context, emptySet())
                                }
                                .testTag("speech_all_folders")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp)
                            ) {
                                Text(
                                    text = "All folders",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.sp,
                                        fontWeight = if (allFoldersSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (allFoldersSelected) {
                                            MaterialTheme.colorScheme.inverseOnSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                )
                            }
                        }
                    }

                    if (availableFolders.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        CenteredScrollablePillRow(
                            rowModifier = Modifier.testTag("speech_folders_row"),
                            spacing = 8.dp
                        ) {
                            availableFolders.forEach { folder ->
                                val selected = !allFoldersSelected && folder.absolutePath in selectedFolders
                                val label = if (folder.absolutePath ==
                                    KnowledgeVaultManager.resolveFullExternalStorageRoot()?.absolutePath
                                ) {
                                    "Internal storage"
                                } else {
                                    folder.name.ifBlank { folder.absolutePath }
                                }
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.inverseSurface
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) {
                                            MaterialTheme.colorScheme.inverseSurface
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        }
                                    ),
                                    modifier = Modifier
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable(enabled = !isTaskActive) {
                                            lastError = null
                                            IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SPEECH)
                                            toggleFolder(folder.absolutePath)
                                        }
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 14.dp)
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontSize = 13.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (selected) {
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

                    if (!statusMessage.isNullOrBlank()) {
                        Text(
                            text = statusMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.height(2.dp))

                    IndexingCardActionButtonGrid(
                        modifier = Modifier.testTag("speech_actions_grid"),
                        actions = buildList {
                            if (isTaskActive) {
                                add(
                                    IndexingCardAction(
                                        label = if (isDownloadingModel) "Cancel" else "Stop",
                                        onClick = { stopActiveOperation() },
                                        isDestructive = true,
                                        leadingIcon = if (isDownloadingModel) Icons.Outlined.Close else Icons.Default.Stop,
                                        testTag = "speech_action_stop"
                                    )
                                )
                            }
                            if (config.engineMode != SpeechEngineMode.CLOUD && config.engineMode != SpeechEngineMode.DEVICE) {
                                add(
                                    IndexingCardAction(
                                        label = if (whisperInstalled) "Delete Model" else "Download",
                                        onClick = { toggleWhisperModel() },
                                        enabled = !isTaskActive,
                                        isDestructive = whisperInstalled,
                                        leadingIcon = if (whisperInstalled) {
                                            Icons.Outlined.DeleteForever
                                        } else {
                                            Icons.Default.Download
                                        },
                                        testTag = "speech_action_model"
                                    )
                                )
                            }
                            if (needsCloudConfiguration) {
                                add(
                                    IndexingCardAction(
                                        label = "Configure AI",
                                        onClick = { onOpenAiSettings?.invoke() },
                                        enabled = !isTaskActive && onOpenAiSettings != null,
                                        leadingIcon = Icons.Outlined.Settings,
                                        testTag = "speech_action_configure_ai"
                                    )
                                )
                            }
                            add(
                                IndexingCardAction(
                                    label = if (isCompleted) "Re-index" else "Transcribe",
                                    onClick = {
                                        transcribeSelectedAudio(rescanAll = isCompleted)
                                    },
                                    enabled = !isTaskActive && engineReady && availableFolders.isNotEmpty(),
                                    leadingIcon = if (isCompleted) Icons.Outlined.Refresh else Icons.Outlined.PlayArrow,
                                    testTag = "speech_action_transcribe"
                                )
                            )
                        }
                    )
                }
            }
        }
    }
}

private data class SpeechIndexingModelState(
    val isDownloadingModel: Boolean = false,
    val isDeletingModel: Boolean = false,
    val modelProgressCurrent: Int = 0,
    val modelProgressTotal: Int = 0,
    val statusMessage: String? = null,
    val lastError: String? = null,
    val activeJob: Job? = null,
    val refreshNonce: Long = 0L
)

private object SpeechIndexingModelSession {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(SpeechIndexingModelState())
    val state: StateFlow<SpeechIndexingModelState> = _state.asStateFlow()
    fun update(transform: (SpeechIndexingModelState) -> SpeechIndexingModelState) = _state.update(transform)
}

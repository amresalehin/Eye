package com.amresalehin.emregallery.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.amresalehin.emregallery.speech.SpeechEngineMode
import com.amresalehin.emregallery.speech.SpeechLanguage
import com.amresalehin.emregallery.speech.SpeechToTextEngine
import com.amresalehin.emregallery.speech.SpeechToTextSettings
import com.amresalehin.emregallery.speech.SpeechTranscriptRecord
import com.amresalehin.emregallery.speech.SpeechTranscriptStore
import com.amresalehin.emregallery.speech.WhisperModelTier
import com.amresalehin.emregallery.speech.WhisperOnnxEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dedicated full-screen Speech-to-Text Studio inspired by Scrib:
 * - Live voice recording & single/batch audio file transcription
 * - Inline transcript editor with Copy, Share, Save, Vault Markdown export, and .txt export
 * - Searchable, clearable transcript history + sync from indexed Vault audio
 * - Granular engine, language, local Whisper model manager, options, and custom remote endpoint
 */
@Composable
fun SpeechToTextScreen(
    onOpenAiSettings: (() -> Unit)? = null,
    onOpenIndexingStatus: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val appCtx = context.applicationContext
    val scope = rememberCoroutineScope()

    val config by SpeechToTextSettings.state.collectAsState()
    val history by SpeechTranscriptStore.records.collectAsState()

    val recorder = remember { SpeechToTextEngine.LivePcmRecorder() }
    var isRecording by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableIntStateOf(0) }
    var liveRmsLevel by remember { mutableFloatStateOf(0f) }

    var isTranscribing by remember { mutableStateOf(false) }
    var transcribeStatus by remember { mutableStateOf<String?>(null) }
    var transcribeProgress by remember { mutableFloatStateOf(0f) }
    var transcribeError by remember { mutableStateOf<String?>(null) }
    var activeTranscribeJob by remember { mutableStateOf<Job?>(null) }

    // Model manager state
    var installedTiers by remember { mutableStateOf<Set<WhisperModelTier>>(emptySet()) }
    var cloudConfigured by remember { mutableStateOf(false) }
    var downloadingTier by remember { mutableStateOf<WhisperModelTier?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var modelDownloadJob by remember { mutableStateOf<Job?>(null) }

    // Active editor state
    var activeRecordId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorTitle by rememberSaveable { mutableStateOf("") }
    var editorText by rememberSaveable { mutableStateOf("") }
    var editorEngine by rememberSaveable { mutableStateOf("") }
    var editorSourcePath by rememberSaveable { mutableStateOf("") }
    var editorDirty by remember { mutableStateOf(false) }

    // History & dialogs
    var historyQuery by rememberSaveable { mutableStateOf("") }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var cloudCardExpanded by rememberSaveable { mutableStateOf(false) }
    var isSyncing by remember { mutableStateOf(false) }

    // Cloud override form inputs
    var cloudEndpointInput by rememberSaveable { mutableStateOf("") }
    var cloudApiKeyInput by rememberSaveable { mutableStateOf("") }
    var cloudModelInput by rememberSaveable { mutableStateOf("") }

    fun refreshModelAndStoreState() {
        scope.launch {
            val (tiers, cloud) = withContext(Dispatchers.IO) {
                SpeechToTextSettings.load(appCtx)
                SpeechTranscriptStore.load(appCtx)
                val installed = WhisperModelTier.entries.filter {
                    WhisperOnnxEngine.isInstalled(appCtx, it)
                }.toSet()
                installed to SpeechToTextEngine.isCloudSttConfigured(appCtx)
            }
            installedTiers = tiers
            cloudConfigured = cloud
            cloudEndpointInput = SpeechToTextSettings.current(appCtx).cloudEndpointOverride
            cloudApiKeyInput = SpeechToTextSettings.current(appCtx).cloudApiKeyOverride
            cloudModelInput = SpeechToTextSettings.current(appCtx).cloudModelOverride
        }
    }

    LaunchedEffect(Unit) {
        refreshModelAndStoreState()
    }

    LaunchedEffect(isRecording) {
        if (!isRecording) {
            recordingSeconds = 0
            liveRmsLevel = 0f
            return@LaunchedEffect
        }
        val startMs = System.currentTimeMillis()
        while (isActive && isRecording) {
            recordingSeconds = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
            delay(250L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            recorder.cancel()
            activeTranscribeJob?.cancel()
            modelDownloadJob?.cancel()
        }
    }

    fun openRecordInEditor(record: SpeechTranscriptRecord) {
        activeRecordId = record.id
        editorTitle = record.title
        editorText = record.text
        editorEngine = record.engineUsed
        editorSourcePath = record.sourcePath
        editorDirty = false
    }

    fun saveEditorChanges(showToast: Boolean = true): SpeechTranscriptRecord? {
        if (editorText.isBlank() && editorTitle.isBlank()) return null
        val existing = history.firstOrNull { it.id == activeRecordId }
        val saved = SpeechTranscriptStore.upsert(
            appCtx,
            (existing ?: SpeechTranscriptRecord(
                title = editorTitle.ifBlank { SpeechTranscriptStore.defaultTitleFor() },
                text = editorText,
                sourcePath = editorSourcePath,
                engineUsed = editorEngine.ifBlank { "Manual" },
                languageIso = config.language.isoCode
            )).copy(
                title = editorTitle.ifBlank { SpeechTranscriptStore.defaultTitleFor() },
                text = editorText,
                engineUsed = editorEngine.ifBlank { existing?.engineUsed ?: "Manual" },
                sourcePath = editorSourcePath.ifBlank { existing?.sourcePath.orEmpty() }
            )
        )
        activeRecordId = saved.id
        editorTitle = saved.title
        editorDirty = false
        if (showToast) {
            Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show()
        }
        return saved
    }

    fun stopRecordingAndTranscribe() {
        if (!isRecording) return
        isRecording = false
        val capturedSeconds = recordingSeconds
        transcribeError = null
        activeTranscribeJob?.cancel()
        activeTranscribeJob = scope.launch {
            isTranscribing = true
            transcribeProgress = 0f
            transcribeStatus = "Transcribing voice…"
            try {
                val pcm = withContext(Dispatchers.IO) { recorder.stopAndGetPcm16k() }
                val result = SpeechToTextEngine.transcribePcm16k(appCtx, pcm)
                if (result.text.isNotBlank()) {
                    val saved = withContext(Dispatchers.IO) {
                        SpeechTranscriptStore.upsert(
                            appCtx,
                            SpeechTranscriptRecord(
                                title = SpeechTranscriptStore.defaultTitleFor(),
                                text = result.text.trim(),
                                engineUsed = result.engineUsed,
                                languageIso = config.language.isoCode,
                                durationSeconds = capturedSeconds
                            )
                        )
                    }
                    openRecordInEditor(saved)
                    transcribeStatus = null
                } else {
                    transcribeError = result.error ?: "No speech detected"
                }
            } catch (cancelled: CancellationException) {
                transcribeStatus = null
                throw cancelled
            } catch (err: Exception) {
                transcribeError = err.message ?: "Transcription failed"
            } finally {
                isTranscribing = false
                activeTranscribeJob = null
            }
        }
    }

    fun beginVoiceRecording() {
        if (isRecording || isTranscribing) return
        transcribeError = null
        val started = recorder.start(
            onRmsDb = { level -> liveRmsLevel = (level / 10f).coerceIn(0f, 1f) },
            autoStopOnSilence = config.autoStopOnSilence,
            silenceTimeoutMs = 2_200L,
            maxDurationMs = 180_000L,
            onAutoStop = {
                scope.launch(Dispatchers.Main) {
                    if (isRecording) stopRecordingAndTranscribe()
                }
            }
        )
        if (started) {
            isRecording = true
        } else {
            transcribeError = "Could not start microphone"
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            beginVoiceRecording()
        } else {
            transcribeError = "Microphone permission required"
        }
    }

    fun handleRecordClick() {
        if (isRecording) {
            stopRecordingAndTranscribe()
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            beginVoiceRecording()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun transcribePickedUris(uris: List<Uri>) {
        if (uris.isEmpty() || isTranscribing) return
        transcribeError = null
        activeTranscribeJob?.cancel()
        activeTranscribeJob = scope.launch {
            isTranscribing = true
            transcribeProgress = 0f
            var lastSaved: SpeechTranscriptRecord? = null
            var failedCount = 0
            var lastErr: String? = null
            try {
                uris.forEachIndexed { index, uri ->
                    val displayName = withContext(Dispatchers.IO) {
                        resolveUriDisplayName(appCtx, uri)
                    } ?: "audio_${index + 1}.m4a"
                    transcribeStatus = if (uris.size > 1) {
                        "${index + 1}/${uris.size} · $displayName"
                    } else {
                        "Transcribing $displayName…"
                    }
                    transcribeProgress = index.toFloat() / uris.size.toFloat()

                    val tempFile = withContext(Dispatchers.IO) {
                        copyUriToTempAudio(appCtx, uri, displayName)
                    }
                    if (tempFile == null) {
                        failedCount++
                        lastErr = "Could not read $displayName"
                        return@forEachIndexed
                    }
                    try {
                        val result = SpeechToTextEngine.transcribeAudioFile(appCtx, tempFile)
                        if (result.text.isNotBlank()) {
                            lastSaved = withContext(Dispatchers.IO) {
                                SpeechTranscriptStore.upsert(
                                    appCtx,
                                    SpeechTranscriptRecord(
                                        title = displayName.substringBeforeLast('.').ifBlank { displayName },
                                        text = result.text.trim(),
                                        sourcePath = uri.toString(),
                                        engineUsed = result.engineUsed,
                                        languageIso = config.language.isoCode
                                    )
                                )
                            }
                        } else {
                            failedCount++
                            lastErr = result.error ?: "Empty transcript for $displayName"
                        }
                    } finally {
                        withContext(Dispatchers.IO) { runCatching { tempFile.delete() } }
                    }
                    transcribeProgress = (index + 1).toFloat() / uris.size.toFloat()
                }
                lastSaved?.let { openRecordInEditor(it) }
                if (failedCount > 0) {
                    transcribeError = if (uris.size == 1) {
                        lastErr ?: "Transcription failed"
                    } else {
                        "$failedCount of ${uris.size} failed${lastErr?.let { " · $it" }.orEmpty()}"
                    }
                }
            } catch (cancelled: CancellationException) {
                transcribeStatus = null
                throw cancelled
            } catch (err: Exception) {
                transcribeError = err.message ?: "Transcription failed"
            } finally {
                isTranscribing = false
                transcribeStatus = null
                activeTranscribeJob = null
            }
        }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            transcribePickedUris(uris)
        }
    }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null && editorText.isNotBlank()) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching {
                    appCtx.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(editorText.toByteArray(Charsets.UTF_8))
                    }
                    true
                }.getOrDefault(false)
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        context,
                        if (ok) "Exported .txt" else "Export failed",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    fun startModelDownload(tier: WhisperModelTier) {
        if (downloadingTier != null) return
        transcribeError = null
        downloadingTier = tier
        downloadProgress = 0f
        modelDownloadJob = scope.launch(Dispatchers.IO) {
            try {
                val res = WhisperOnnxEngine.downloadModel(appCtx, tier) { bytes, total ->
                    if (total > 0L) {
                        downloadProgress = (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    }
                }
                val installed = WhisperModelTier.entries.filter {
                    WhisperOnnxEngine.isInstalled(appCtx, it)
                }.toSet()
                withContext(Dispatchers.Main) {
                    installedTiers = installed
                    if (res.isSuccess && tier in installed) {
                        SpeechToTextSettings.setWhisperTier(appCtx, tier)
                        Toast.makeText(context, "${tier.shortLabel} ready", Toast.LENGTH_SHORT).show()
                    } else {
                        transcribeError = res.exceptionOrNull()?.message ?: "Download failed"
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                withContext(Dispatchers.Main) {
                    transcribeError = err.message ?: "Download failed"
                }
            } finally {
                withContext(Dispatchers.Main) {
                    downloadingTier = null
                    downloadProgress = 0f
                    modelDownloadJob = null
                }
            }
        }
    }

    fun deleteModelTier(tier: WhisperModelTier) {
        if (downloadingTier != null) return
        scope.launch(Dispatchers.IO) {
            WhisperOnnxEngine.deleteModel(appCtx, tier)
            val installed = WhisperModelTier.entries.filter {
                WhisperOnnxEngine.isInstalled(appCtx, it)
            }.toSet()
            withContext(Dispatchers.Main) {
                installedTiers = installed
                Toast.makeText(context, "Removed ${tier.shortLabel}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun syncIndexedTranscripts() {
        if (isSyncing) return
        isSyncing = true
        scope.launch {
            val count = withContext(Dispatchers.IO) {
                SpeechTranscriptStore.syncFromIndexedAudio(appCtx)
            }
            isSyncing = false
            Toast.makeText(
                context,
                if (count > 0) "Imported $count indexed transcript${if (count == 1) "" else "s"}"
                else "All indexed transcripts already synced",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val filteredHistory = remember(history, historyQuery) {
        val q = historyQuery.trim()
        if (q.isEmpty()) history
        else history.filter {
            it.title.contains(q, ignoreCase = true) || it.text.contains(q, ignoreCase = true)
        }
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val cardBackground = MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    val dateFmt = remember { SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 68.dp,
                bottom = 36.dp + navBarBottom
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Transcribe Studio Card (Record Voice + Pick Single/Batch Audio)
            item(key = "stt_studio_card") {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBackground),
                    border = cardBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Record / Stop Voice Pill
                            Surface(
                                onClick = { handleRecordClick() },
                                enabled = !isTranscribing,
                                shape = CircleShape,
                                color = if (isRecording) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.inverseSurface
                                },
                                contentColor = if (isRecording) {
                                    MaterialTheme.colorScheme.onError
                                } else {
                                    MaterialTheme.colorScheme.inverseOnSurface
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .testTag("stt_record_button")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isRecording) Icons.Default.Stop else Icons.Outlined.Audiotrack,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (isRecording) formatElapsed(recordingSeconds) else "Record",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }

                            // Pick Audio File(s) Pill
                            Surface(
                                onClick = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                                enabled = !isRecording && !isTranscribing,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .testTag("stt_pick_audio_button")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Pick Audio",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        if (isRecording) {
                            val animatedLevel by animateFloatAsState(
                                targetValue = liveRmsLevel.coerceAtLeast(0.06f),
                                label = "stt_rms_level"
                            )
                            LinearProgressIndicator(
                                progress = { animatedLevel },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(CircleShape),
                                color = MaterialTheme.colorScheme.error,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                        }

                        if (isTranscribing) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = transcribeStatus ?: "Transcribing…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { activeTranscribeJob?.cancel() },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Cancel",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            if (transcribeProgress > 0f) {
                                LinearProgressIndicator(
                                    progress = { transcribeProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(CircleShape)
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(CircleShape)
                                )
                            }
                        }

                        if (!transcribeError.isNullOrBlank()) {
                            Text(
                                text = transcribeError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // 2. Active Transcript Editor Card
            if (editorText.isNotBlank() || activeRecordId != null) {
                item(key = "stt_editor_card") {
                    val wordCount = remember(editorText) {
                        editorText.trim().split(Regex("\\s+")).count { it.isNotBlank() }
                    }
                    Card(
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = cardBackground),
                        border = cardBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Transcript",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val meta = buildList {
                                        if (editorEngine.isNotBlank()) add(editorEngine)
                                        add("$wordCount words")
                                    }.joinToString(" · ")
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    IconButton(
                                        onClick = {
                                            activeRecordId = null
                                            editorTitle = ""
                                            editorText = ""
                                            editorEngine = ""
                                            editorSourcePath = ""
                                            editorDirty = false
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "Close editor",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }

                            SttRoundedTextField(
                                value = editorTitle,
                                onValueChange = {
                                    editorTitle = it
                                    editorDirty = true
                                },
                                placeholder = "Title",
                                singleLine = true
                            )

                            SttRoundedTextField(
                                value = editorText,
                                onValueChange = {
                                    editorText = it
                                    editorDirty = true
                                },
                                placeholder = "Transcribed text…",
                                singleLine = false,
                                minLines = 5,
                                maxLines = 14
                            )

                            CenteredScrollablePillRow(spacing = 8.dp) {
                                if (editorDirty) {
                                    SttActionPill(
                                        label = "Save",
                                        icon = Icons.Outlined.Check,
                                        primary = true,
                                        onClick = { saveEditorChanges(showToast = true) }
                                    )
                                }
                                SttActionPill(
                                    label = "Copy",
                                    icon = Icons.Outlined.ContentCopy,
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText(editorTitle.ifBlank { "Transcript" }, editorText))
                                        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                                    }
                                )
                                SttActionPill(
                                    label = "Share",
                                    icon = Icons.Outlined.Share,
                                    onClick = {
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, editorTitle.ifBlank { "Transcript" })
                                            putExtra(Intent.EXTRA_TEXT, editorText)
                                        }
                                        context.startActivity(Intent.createChooser(send, "Share transcript"))
                                    }
                                )
                                SttActionPill(
                                    label = "Save to Vault",
                                    icon = Icons.Outlined.Description,
                                    onClick = {
                                        val saved = saveEditorChanges(showToast = false) ?: return@SttActionPill
                                        scope.launch(Dispatchers.IO) {
                                            val file = SpeechTranscriptStore.exportToVaultNote(appCtx, saved)
                                            withContext(Dispatchers.Main) {
                                                Toast.makeText(
                                                    context,
                                                    if (file != null) "Saved to transcripts/${file.name}" else "Export failed",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    }
                                )
                                SttActionPill(
                                    label = "Export .txt",
                                    icon = Icons.Default.Download,
                                    onClick = {
                                        val safeName = editorTitle
                                            .replace(Regex("[^a-zA-Z0-9._\\- ]+"), "_")
                                            .trim()
                                            .ifBlank { "transcript" }
                                        exportTxtLauncher.launch("$safeName.txt")
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 3. Engine, Language & Options Card
            item(key = "stt_engine_card") {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBackground),
                    border = cardBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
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
                            onSelect = { SpeechToTextSettings.setEngineMode(appCtx, it) }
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
                            onSelect = { SpeechToTextSettings.setLanguage(appCtx, it) }
                        )

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                            modifier = Modifier.padding(vertical = 2.dp)
                        )

                        SttSwitchRow(
                            title = "Auto-stop on silence",
                            checked = config.autoStopOnSilence,
                            onCheckedChange = { SpeechToTextSettings.setAutoStopOnSilence(appCtx, it) }
                        )
                        SttSwitchRow(
                            title = "Timestamps in audio files",
                            checked = config.includeTimestamps,
                            onCheckedChange = { SpeechToTextSettings.setIncludeTimestamps(appCtx, it) }
                        )
                        SttSwitchRow(
                            title = "Speaker diarization",
                            checked = config.enableSpeakerDiarization,
                            onCheckedChange = { SpeechToTextSettings.setEnableSpeakerDiarization(appCtx, it) }
                        )
                    }
                }
            }

            // 4. Local Whisper Models Card
            if (config.engineMode != SpeechEngineMode.CLOUD) {
                item(key = "stt_models_card") {
                    Card(
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = cardBackground),
                        border = cardBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Models",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            )

                            WhisperModelTier.entries.forEach { tier ->
                                val isInstalled = tier in installedTiers
                                val isSelected = config.whisperTier == tier
                                val isDownloadingThis = downloadingTier == tier

                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSelected) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable(enabled = downloadingTier == null) {
                                            SpeechToTextSettings.setWhisperTier(appCtx, tier)
                                        }
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = tier.shortLabel,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = when {
                                                        isDownloadingThis -> "${(downloadProgress * 100f).toInt()}%"
                                                        isInstalled && isSelected -> "Active"
                                                        isInstalled -> "Installed"
                                                        else -> "Not downloaded"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (isInstalled) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                            }

                                            when {
                                                isDownloadingThis -> {
                                                    IconButton(
                                                        onClick = { modelDownloadJob?.cancel() },
                                                        modifier = Modifier.size(34.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Outlined.Close,
                                                            contentDescription = "Cancel download",
                                                            tint = MaterialTheme.colorScheme.error,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                                isInstalled -> {
                                                    IconButton(
                                                        onClick = { deleteModelTier(tier) },
                                                        enabled = downloadingTier == null,
                                                        modifier = Modifier.size(34.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Outlined.DeleteForever,
                                                            contentDescription = "Delete model",
                                                            tint = MaterialTheme.colorScheme.error,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                                else -> {
                                                    Surface(
                                                        onClick = { startModelDownload(tier) },
                                                        enabled = downloadingTier == null,
                                                        shape = CircleShape,
                                                        color = MaterialTheme.colorScheme.inverseSurface,
                                                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                                                        modifier = Modifier.height(32.dp)
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            modifier = Modifier.padding(horizontal = 12.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Download,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(14.dp)
                                                            )
                                                            Spacer(Modifier.width(5.dp))
                                                            Text(
                                                                text = "Get",
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = FontWeight.SemiBold
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        if (isDownloadingThis) {
                                            LinearProgressIndicator(
                                                progress = { downloadProgress },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(2.dp)
                                                    .clip(CircleShape)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 5. Collapsible Remote / Custom Cloud Endpoint Card
            item(key = "stt_cloud_override_card") {
                val hasCustomCloud = config.cloudEndpointOverride.isNotBlank() && config.cloudApiKeyOverride.isNotBlank()
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBackground),
                    border = cardBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { cloudCardExpanded = !cloudCardExpanded }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "Remote",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Text(
                                    text = when {
                                        hasCustomCloud -> "Custom"
                                        cloudConfigured -> "AI Provider"
                                        else -> "Off"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                imageVector = if (cloudCardExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                                contentDescription = if (cloudCardExpanded) "Collapse" else "Expand",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        AnimatedVisibility(visible = cloudCardExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SttRoundedTextField(
                                    value = cloudEndpointInput,
                                    onValueChange = { cloudEndpointInput = it },
                                    placeholder = "Endpoint URL (OpenAI / Groq / Whisper)",
                                    singleLine = true
                                )
                                SttRoundedTextField(
                                    value = cloudApiKeyInput,
                                    onValueChange = { cloudApiKeyInput = it },
                                    placeholder = "API Key",
                                    singleLine = true,
                                    isPassword = true
                                )
                                SttRoundedTextField(
                                    value = cloudModelInput,
                                    onValueChange = { cloudModelInput = it },
                                    placeholder = "Model (e.g. whisper-1, whisper-large-v3-turbo)",
                                    singleLine = true
                                )

                                CenteredScrollablePillRow(spacing = 8.dp) {
                                    SttActionPill(
                                        label = "Save",
                                        icon = Icons.Outlined.Check,
                                        primary = true,
                                        onClick = {
                                            SpeechToTextSettings.setCloudOverrides(
                                                appCtx,
                                                cloudEndpointInput,
                                                cloudApiKeyInput,
                                                cloudModelInput
                                            )
                                            refreshModelAndStoreState()
                                            Toast.makeText(context, "Endpoint saved", Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                    if (hasCustomCloud) {
                                        SttActionPill(
                                            label = "Clear",
                                            icon = Icons.Outlined.DeleteOutline,
                                            destructive = true,
                                            onClick = {
                                                cloudEndpointInput = ""
                                                cloudApiKeyInput = ""
                                                cloudModelInput = ""
                                                SpeechToTextSettings.setCloudOverrides(appCtx, "", "", "")
                                                refreshModelAndStoreState()
                                                Toast.makeText(context, "Using default AI provider", Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                    }
                                    if (onOpenAiSettings != null) {
                                        SttActionPill(
                                            label = "AI Settings",
                                            icon = Icons.Outlined.Settings,
                                            onClick = { onOpenAiSettings() }
                                        )
                                    }
                                    if (onOpenIndexingStatus != null) {
                                        SttActionPill(
                                            label = "Indexing",
                                            icon = Icons.Outlined.PlayArrow,
                                            onClick = { onOpenIndexingStatus() }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 6. Transcript History Card
            item(key = "stt_history_card") {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBackground),
                    border = cardBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "History (${history.size})",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(
                                    onClick = { syncIndexedTranscripts() },
                                    enabled = !isSyncing,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 12.dp)
                                    ) {
                                        Text(
                                            text = if (isSyncing) "Syncing…" else "Sync Indexed",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }

                                if (history.isNotEmpty()) {
                                    IconButton(
                                        onClick = { showClearHistoryDialog = true },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteSweep,
                                            contentDescription = "Clear history",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (history.size > 3) {
                            SttRoundedTextField(
                                value = historyQuery,
                                onValueChange = { historyQuery = it },
                                placeholder = "Search transcripts…",
                                singleLine = true
                            )
                        }

                        if (filteredHistory.isEmpty()) {
                            Text(
                                text = if (history.isEmpty()) "No transcripts yet" else "No matching transcripts",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp)
                            )
                        } else {
                            filteredHistory.forEach { rec ->
                                val isCurrent = rec.id == activeRecordId
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isCurrent) {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (isCurrent) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable { openRecordInEditor(rec) }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = rec.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = rec.text,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val subtitle = buildList {
                                                if (rec.engineUsed.isNotBlank()) add(rec.engineUsed)
                                                add(dateFmt.format(Date(rec.updatedAtMillis)))
                                            }.joinToString(" · ")
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                                maxLines = 1
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                SpeechTranscriptStore.delete(appCtx, rec.id)
                                                if (activeRecordId == rec.id) {
                                                    activeRecordId = null
                                                    editorTitle = ""
                                                    editorText = ""
                                                    editorDirty = false
                                                }
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.DeleteOutline,
                                                contentDescription = "Delete transcript",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating Top Bar matching IndexingStatusScreen & SearchSettingsScreen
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
                modifier = Modifier.height(44.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 18.dp)
                ) {
                    Text(
                        text = "Speech",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                }
            }

            Surface(
                onClick = { refreshModelAndStoreState() },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Refresh",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Text(
                    text = "Clear transcript history?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = "This removes all saved transcripts from history. Exported Vault notes stay intact.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearHistoryDialog = false
                        SpeechTranscriptStore.clearAll(appCtx)
                        activeRecordId = null
                        editorTitle = ""
                        editorText = ""
                        editorDirty = false
                    }
                ) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SttActionPill(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    primary: Boolean = false,
    destructive: Boolean = false
) {
    val bg = when {
        primary -> MaterialTheme.colorScheme.inverseSurface
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fg = when {
        primary -> MaterialTheme.colorScheme.inverseOnSurface
        destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        modifier = Modifier.height(36.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun SttSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun SttRoundedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 10,
    isPassword: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
        },
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        visualTransformation = if (isPassword) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        shape = RoundedCornerShape(22.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
        ),
        textStyle = MaterialTheme.typography.bodyMedium.copy(
            color = MaterialTheme.colorScheme.onSurface
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

private fun formatElapsed(totalSeconds: Int): String {
    val m = totalSeconds / 60
    val s = totalSeconds % 60
    return String.format(Locale.US, "Stop · %02d:%02d", m, s)
}

private fun resolveUriDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
}

private fun copyUriToTempAudio(context: Context, uri: Uri, displayName: String): File? {
    val ext = displayName.substringAfterLast('.', "m4a")
        .lowercase(Locale.ROOT)
        .takeIf { it.length in 2..5 && it.all { ch -> ch.isLetterOrDigit() } }
        ?: "m4a"
    val outFile = File(context.cacheDir, "stt_pick_${System.nanoTime()}.$ext")
    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            outFile.outputStream().use { output -> input.copyTo(output) }
        } ?: return null
        outFile
    }.getOrNull()
}

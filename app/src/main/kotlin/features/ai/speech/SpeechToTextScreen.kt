package com.amresalehin.emre.ai.speech

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Storage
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material3.ExperimentalMaterial3Api
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private enum class SpeechStudioTab(val label: String, val icon: ImageVector) {
    TRANSCRIBE("Transcribe", Icons.Outlined.Audiotrack),
    HISTORY("History", Icons.Outlined.History),
    MODELS("Models", Icons.Outlined.Storage),
    SETTINGS("Settings", Icons.Outlined.Settings)
}

private enum class HistorySourceFilter(val label: String, val kind: String?) {
    ALL("All", null),
    RECORDED("Recorded", SpeechTranscriptRecord.SOURCE_RECORDED),
    IMPORTED("Imported", SpeechTranscriptRecord.SOURCE_IMPORTED),
    INDEXED("Indexed", SpeechTranscriptRecord.SOURCE_INDEXED)
}

private enum class ModelFilter(val label: String) {
    ALL("All"),
    INSTALLED("Installed"),
    RECOMMENDED("Recommended")
}

private data class RemoteEndpointPreset(
    val label: String,
    val endpoint: String,
    val model: String
)

private val REMOTE_PRESETS = listOf(
    RemoteEndpointPreset("OpenAI", "https://api.openai.com/v1/audio/transcriptions", "whisper-1"),
    RemoteEndpointPreset("Groq", "https://api.groq.com/openai/v1/audio/transcriptions", "whisper-large-v3-turbo"),
    RemoteEndpointPreset("Cloudflare", "https://api.cloudflare.com/client/v4/accounts/ACCOUNT_ID/ai/run/@cf/openai/whisper", "@cf/openai/whisper"),
    RemoteEndpointPreset("Custom", "", "")
)

/**
 * Full-screen Speech Studio inspired by Scrib, matching Emre's floating top bar,
 * floating bottom navigation bar, and minimalist monochrome card system:
 * - Transcribe: live recording, batch audio picker, inline audio player, Find & Replace,
 *   Revert, Re-transcribe, and Copy / Share / Vault .md / .txt / .srt export
 * - History: searchable list, source filters, multi-select batch export/delete, Sync Indexed
 * - Models: compact Whisper ONNX rows with All / Installed / Recommended filters & storage total
 * - Settings: Engine, Language, Options, and Remote presets with Test & privacy host badge
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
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

    var activeTabName by rememberSaveable { mutableStateOf(SpeechStudioTab.TRANSCRIBE.name) }
    val activeTab = remember(activeTabName) {
        SpeechStudioTab.entries.firstOrNull { it.name == activeTabName } ?: SpeechStudioTab.TRANSCRIBE
    }

    val recorder = remember { SpeechToTextEngine.LivePcmRecorder() }
    var androidLiveSession by remember { mutableStateOf<AndroidLiveSpeechEngine.LiveSession?>(null) }
    var recordingDirectAndroidMode by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableIntStateOf(0) }
    var livePartialText by remember { mutableStateOf("") }
    var detectedLiveLanguage by remember { mutableStateOf("") }
    var recordingLevel by remember { mutableFloatStateOf(0f) }

    // Android built-in speech support & biasing state
    var androidSupportInfo by remember { mutableStateOf<AndroidSpeechSupportInfo?>(null) }
    var isDownloadingAndroidPack by remember { mutableStateOf(false) }
    var androidPackProgress by remember { mutableIntStateOf(0) }
    var androidPackStatusNote by remember { mutableStateOf<String?>(null) }
    var biasingPhrasesInput by rememberSaveable { mutableStateOf("") }

    val liveSession by SpeechStudioLiveSession.state.collectAsState()
    val isTranscribing = liveSession.isTranscribing
    val transcribeProgressText = liveSession.transcribeProgressText
    val transcribeJob = liveSession.transcribeJob
    var statusBanner by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(liveSession.bannerNonce) {
        if (liveSession.bannerNonce > 0L) statusBanner = liveSession.statusBanner
    }

    // Active editor state
    var activeRecordId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorTitle by rememberSaveable { mutableStateOf("") }
    var editorText by rememberSaveable { mutableStateOf("") }
    var editorOriginalText by rememberSaveable { mutableStateOf("") }
    var editorEngine by rememberSaveable { mutableStateOf("") }
    var editorLanguage by rememberSaveable { mutableStateOf("") }
    var editorDurationSec by rememberSaveable { mutableIntStateOf(0) }
    var editorAudioPath by rememberSaveable { mutableStateOf("") }
    var editorDirty by remember { mutableStateOf(false) }

    // Find & Replace inside editor
    var showReplaceBar by rememberSaveable { mutableStateOf(false) }
    var findQuery by rememberSaveable { mutableStateOf("") }
    var replaceText by rememberSaveable { mutableStateOf("") }

    // Inline audio player state
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlayingAudio by remember { mutableStateOf(false) }
    var playbackPosMs by remember { mutableIntStateOf(0) }
    var playbackDurMs by remember { mutableIntStateOf(0) }

    // History state
    var historyQuery by rememberSaveable { mutableStateOf("") }
    var historyFilterName by rememberSaveable { mutableStateOf(HistorySourceFilter.ALL.name) }
    val historyFilter = remember(historyFilterName) {
        HistorySourceFilter.entries.firstOrNull { it.name == historyFilterName } ?: HistorySourceFilter.ALL
    }
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isSyncingIndexed by remember { mutableStateOf(false) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var pendingBatchExportText by remember { mutableStateOf<String?>(null) }

    // Models state
    var installedTiers by remember { mutableStateOf<Set<WhisperModelTier>>(emptySet()) }
    var installedTierBytes by remember { mutableStateOf<Map<WhisperModelTier, Long>>(emptyMap()) }
    var modelFilterName by rememberSaveable { mutableStateOf(ModelFilter.ALL.name) }
    val modelFilter = remember(modelFilterName) {
        ModelFilter.entries.firstOrNull { it.name == modelFilterName } ?: ModelFilter.ALL
    }
    val downloadingTier = liveSession.downloadingTier
    val downloadProgress = liveSession.downloadProgress
    val downloadJob = liveSession.downloadJob

    // Remote / cloud state
    var cloudConfigured by remember { mutableStateOf(false) }
    var remoteEndpointInput by rememberSaveable { mutableStateOf("") }
    var remoteApiKeyInput by rememberSaveable { mutableStateOf("") }
    var remoteModelInput by rememberSaveable { mutableStateOf("") }
    var isTestingRemote by remember { mutableStateOf(false) }
    var remoteTestStatus by remember { mutableStateOf<String?>(null) }

    fun releasePlayer() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        isPlayingAudio = false
        playbackPosMs = 0
        playbackDurMs = 0
    }

    var isRefreshing by remember { mutableStateOf(false) }

    fun refreshModelAndStoreState(showFeedback: Boolean = false) {
        if (isRefreshing) return
        scope.launch {
            isRefreshing = true
            try {
                val (reloadedConfig, syncedCount, modelResult) = withContext(Dispatchers.IO) {
                    val cfg = SpeechToTextSettings.load(appCtx)
                    val synced = runCatching {
                        SpeechTranscriptStore.syncFromIndexedAudio(appCtx)
                    }.getOrDefault(0)
                    SpeechTranscriptStore.load(appCtx)
                    val map = mutableMapOf<WhisperModelTier, Long>()
                    val installed = WhisperModelTier.entries.filter { tier ->
                        val ok = WhisperOnnxEngine.isInstalled(appCtx, tier)
                        if (ok) {
                            val dir = WhisperOnnxEngine.getModelDir(appCtx, tier)
                            map[tier] = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                        }
                        ok
                    }.toSet()
                    val hasCloud = SpeechToTextEngine.isCloudSttConfigured(appCtx)
                    Triple(cfg, synced, Triple(installed, map.toMap(), hasCloud))
                }
                installedTiers = modelResult.first
                installedTierBytes = modelResult.second
                cloudConfigured = modelResult.third
                remoteEndpointInput = reloadedConfig.cloudEndpointOverride
                remoteApiKeyInput = reloadedConfig.cloudApiKeyOverride
                remoteModelInput = reloadedConfig.cloudModelOverride
                biasingPhrasesInput = reloadedConfig.biasingPhrases
                androidSupportInfo = runCatching {
                    AndroidLiveSpeechEngine.checkOfflineLanguageSupport(appCtx, reloadedConfig.language)
                }.getOrNull()
                if (showFeedback) {
                    Toast.makeText(
                        context,
                        if (syncedCount > 0) "Refreshed · imported $syncedCount" else "Refreshed",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } finally {
                isRefreshing = false
            }
        }
    }

    LaunchedEffect(Unit) {
        val loaded = SpeechToTextSettings.current(appCtx)
        remoteEndpointInput = loaded.cloudEndpointOverride
        remoteApiKeyInput = loaded.cloudApiKeyOverride
        remoteModelInput = loaded.cloudModelOverride
        biasingPhrasesInput = loaded.biasingPhrases
        refreshModelAndStoreState()
    }

    LaunchedEffect(config.language) {
        androidSupportInfo = AndroidLiveSpeechEngine.checkOfflineLanguageSupport(appCtx, config.language)
    }

    LaunchedEffect(history) {
        if (selectedIds.isNotEmpty()) {
            val valid = history.map { it.id }.toSet()
            selectedIds = selectedIds.intersect(valid)
            if (selectedIds.isEmpty()) selectionMode = false
        }
    }

    // Release player whenever active audio changes or screen leaves composition
    DisposableEffect(editorAudioPath) {
        releasePlayer()
        onDispose { releasePlayer() }
    }

    DisposableEffect(Unit) {
        onDispose {
            androidLiveSession?.cancel()
            androidLiveSession = null
            recorder.cancel()
            releasePlayer()
        }
    }

    LaunchedEffect(isRecording) {
        if (!isRecording) {
            recordingLevel = 0f
            livePartialText = ""
            detectedLiveLanguage = ""
            return@LaunchedEffect
        }
        val startMs = System.currentTimeMillis()
        while (isActive && isRecording) {
            recordingSeconds = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
            delay(250L)
        }
    }

    LaunchedEffect(isRecording, androidLiveSession, config.engineMode, config.language, config.whisperTier, installedTiers) {
        if (!isRecording || androidLiveSession != null || config.engineMode == SpeechEngineMode.CLOUD || config.engineMode == SpeechEngineMode.DEVICE || installedTiers.isEmpty()) {
            return@LaunchedEffect
        }
        var lastSamples = 0
        while (isActive && isRecording) {
            delay(2_200L)
            if (!isRecording) break
            val snap = withContext(Dispatchers.IO) { recorder.snapshotPcm16k() }
            if (snap.size >= lastSamples + WhisperOnnxEngine.SAMPLE_RATE) {
                lastSamples = snap.size
                // Decode rolling last 24 seconds for fast low-latency live preview
                val windowLen = minOf(snap.size, WhisperOnnxEngine.SAMPLE_RATE * 24)
                val slice = snap.copyOfRange(snap.size - windowLen, snap.size)
                val partial = withContext(Dispatchers.IO) {
                    val trimmed = SpeechToTextEngine.trimSilence(slice)
                    if (trimmed.size < WhisperOnnxEngine.SAMPLE_RATE / 2) ""
                    else WhisperOnnxEngine.transcribePcm16k(
                        context = appCtx,
                        pcm16k = trimmed,
                        language = config.language,
                        tier = config.whisperTier,
                        includeTimestamps = false
                    )
                }
                if (partial.isNotBlank() && isRecording) {
                    livePartialText = partial
                }
            }
        }
    }

    LaunchedEffect(isPlayingAudio, mediaPlayer) {
        while (isActive && isPlayingAudio && mediaPlayer != null) {
            val mp = mediaPlayer ?: break
            runCatching {
                playbackPosMs = mp.currentPosition
                if (mp.duration > 0) playbackDurMs = mp.duration
            }
            delay(200L)
        }
    }

    fun toggleAudioPlayback() {
        val path = editorAudioPath
        if (path.isBlank() || !File(path).isFile) {
            Toast.makeText(context, "Audio file unavailable", Toast.LENGTH_SHORT).show()
            return
        }
        val existing = mediaPlayer
        if (existing != null) {
            runCatching {
                if (existing.isPlaying) {
                    existing.pause()
                    isPlayingAudio = false
                } else {
                    existing.start()
                    isPlayingAudio = true
                }
            }
            return
        }
        runCatching {
            val mp = MediaPlayer().apply {
                setDataSource(path)
                prepare()
                setOnCompletionListener {
                    isPlayingAudio = false
                    playbackPosMs = 0
                    runCatching { seekTo(0) }
                }
                start()
            }
            mediaPlayer = mp
            playbackDurMs = mp.duration.coerceAtLeast(1)
            playbackPosMs = 0
            isPlayingAudio = true
        }.onFailure {
            releasePlayer()
            Toast.makeText(context, "Unable to play audio", Toast.LENGTH_SHORT).show()
        }
    }

    fun openRecordInEditor(record: SpeechTranscriptRecord, switchToTranscribe: Boolean = true) {
        activeRecordId = record.id
        editorTitle = record.title
        editorText = record.text
        editorOriginalText = record.originalText.ifBlank { record.text }
        editorEngine = record.engineUsed
        editorLanguage = record.languageIso
        editorDurationSec = record.durationSeconds
        editorAudioPath = record.audioPath
        editorDirty = false
        showReplaceBar = false
        statusBanner = null
        if (switchToTranscribe) {
            activeTabName = SpeechStudioTab.TRANSCRIBE.name
        }
    }

    fun clearEditor() {
        releasePlayer()
        activeRecordId = null
        editorTitle = ""
        editorText = ""
        editorOriginalText = ""
        editorEngine = ""
        editorLanguage = ""
        editorDurationSec = 0
        editorAudioPath = ""
        editorDirty = false
        showReplaceBar = false
        statusBanner = null
    }

    fun saveEditorChanges(showToast: Boolean = true): SpeechTranscriptRecord? {
        if (editorText.isBlank() && editorTitle.isBlank()) return null
        val existing = history.firstOrNull { it.id == activeRecordId }
        val saved = SpeechTranscriptStore.upsert(
            appCtx,
            SpeechTranscriptRecord(
                id = activeRecordId ?: UUID.randomUUID().toString(),
                title = editorTitle.ifBlank { SpeechTranscriptStore.defaultTitleFor() },
                text = editorText.trim(),
                originalText = editorOriginalText.ifBlank { editorText.trim() },
                sourcePath = existing?.sourcePath.orEmpty(),
                audioPath = editorAudioPath.ifBlank { existing?.audioPath.orEmpty() },
                sourceKind = existing?.resolvedSourceKind() ?: SpeechTranscriptRecord.SOURCE_RECORDED,
                engineUsed = editorEngine.ifBlank { existing?.engineUsed.orEmpty() },
                languageIso = editorLanguage.ifBlank { existing?.languageIso.orEmpty() },
                durationSeconds = editorDurationSec,
                createdAtMillis = existing?.createdAtMillis ?: System.currentTimeMillis()
            )
        )
        activeRecordId = saved.id
        editorTitle = saved.title
        editorOriginalText = saved.originalText
        editorDirty = false
        if (showToast) {
            Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show()
        }
        return saved
    }

    fun commitDirectAndroidTranscript(text: String, engineLabel: String, capturedSeconds: Int, detectedLang: String) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            statusBanner = "No speech detected"
            return
        }
        scope.launch {
            val newId = UUID.randomUUID().toString()
            val langIso = detectedLang.substringBefore('-').ifBlank { config.language.isoCode }
            val saved = withContext(Dispatchers.IO) {
                SpeechTranscriptStore.upsert(
                    appCtx,
                    SpeechTranscriptRecord(
                        id = newId,
                        title = SpeechTranscriptStore.defaultTitleFor(),
                        text = clean,
                        originalText = clean,
                        audioPath = "",
                        sourceKind = SpeechTranscriptRecord.SOURCE_RECORDED,
                        engineUsed = engineLabel,
                        languageIso = langIso,
                        durationSeconds = capturedSeconds
                    )
                )
            }
            openRecordInEditor(saved, switchToTranscribe = false)
        }
    }

    fun stopRecordingAndTranscribe() {
        if (!isRecording) return
        isRecording = false
        val capturedSeconds = recordingSeconds
        val capturedDetectedLang = detectedLiveLanguage
        val activeSession = androidLiveSession
        val wasDirectAndroid = recordingDirectAndroidMode
        androidLiveSession = null
        recordingDirectAndroidMode = false

        if (wasDirectAndroid) {
            val liveText = activeSession?.stop().orEmpty().ifBlank { livePartialText }
            val engineLabel = activeSession?.engineLabel ?: "Android On-Device"
            commitDirectAndroidTranscript(liveText, engineLabel, capturedSeconds, capturedDetectedLang)
            return
        }

        val liveFallbackText = activeSession?.stop().orEmpty().ifBlank { livePartialText }
        val liveEngineLabel = activeSession?.engineLabel ?: "Android On-Device"
        val isDevicePrimary = config.engineMode == SpeechEngineMode.DEVICE ||
            (config.engineMode == SpeechEngineMode.AUTO && installedTiers.isEmpty() && !cloudConfigured)

        SpeechStudioLiveSession.current.transcribeJob?.cancel()
        val initialProg = if (isDevicePrimary && liveFallbackText.isNotBlank()) {
            "Saving live transcript..."
        } else {
            "Transcribing recording..."
        }
        val recJob = SpeechStudioLiveSession.scope.launch(start = CoroutineStart.LAZY) {
            val selfJob = coroutineContext[Job]
            try {
                val pcm = withContext(Dispatchers.IO) { recorder.stopAndGetPcm16k() }
                val newId = UUID.randomUUID().toString()
                val savedWavPath = withContext(Dispatchers.IO) {
                    SpeechTranscriptStore.savePcm16kAsWav(
                        appCtx,
                        newId,
                        ShortArray(pcm.size) { index ->
                            (pcm[index].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                        }
                    )
                }
                val result = if (isDevicePrimary && liveFallbackText.isNotBlank()) {
                    com.amresalehin.emre.ai.speech.SpeechTranscriptResult(
                        text = liveFallbackText.trim(),
                        engineUsed = liveEngineLabel
                    )
                } else {
                    val primary = SpeechToTextEngine.transcribePcm16k(appCtx, pcm)
                    if (primary.text.isNotBlank()) {
                        primary
                    } else if (liveFallbackText.isNotBlank()) {
                        com.amresalehin.emre.ai.speech.SpeechTranscriptResult(
                            text = liveFallbackText.trim(),
                            engineUsed = liveEngineLabel
                        )
                    } else {
                        primary
                    }
                }
                if (result.error == null && result.text.isNotBlank()) {
                    val langIso = capturedDetectedLang.substringBefore('-').ifBlank { config.language.isoCode }
                    val saved = withContext(Dispatchers.IO) {
                        SpeechTranscriptStore.upsert(
                            appCtx,
                            SpeechTranscriptRecord(
                                id = newId,
                                title = SpeechTranscriptStore.defaultTitleFor(),
                                text = result.text,
                                originalText = result.text,
                                audioPath = savedWavPath,
                                sourceKind = SpeechTranscriptRecord.SOURCE_RECORDED,
                                engineUsed = result.engineUsed,
                                languageIso = langIso,
                                durationSeconds = capturedSeconds
                            )
                        )
                    }
                    SpeechStudioLiveSession.update {
                        it.copy(lastCompletedRecord = saved, completedRecordNonce = it.completedRecordNonce + 1L)
                    }
                } else {
                    SpeechStudioLiveSession.update {
                        it.copy(statusBanner = result.error ?: "No speech detected", bannerNonce = it.bannerNonce + 1L)
                    }
                }
            } catch (_: CancellationException) {
                SpeechStudioLiveSession.update {
                    it.copy(statusBanner = "Cancelled", bannerNonce = it.bannerNonce + 1L)
                }
            } finally {
                if (SpeechStudioLiveSession.current.transcribeJob === selfJob) {
                    SpeechStudioLiveSession.update {
                        it.copy(isTranscribing = false, transcribeProgressText = "", transcribeJob = null)
                    }
                }
            }
        }
        SpeechStudioLiveSession.update {
            it.copy(
                transcribeJob = recJob,
                isTranscribing = true,
                transcribeProgressText = initialProg,
                statusBanner = null,
                bannerNonce = it.bannerNonce + 1L
            )
        }
        recJob.start()
    }

    fun beginVoiceRecording() {
        releasePlayer()
        statusBanner = null
        livePartialText = ""
        detectedLiveLanguage = ""
        val isDevicePrimary = config.engineMode == SpeechEngineMode.DEVICE ||
            (config.engineMode == SpeechEngineMode.AUTO && installedTiers.isEmpty() && !cloudConfigured)
        val canPipe = AndroidLiveSpeechEngine.supportsAudioSourcePipe(appCtx)

        // Direct Android mic mode when DEVICE is primary on API < 33 (no EXTRA_AUDIO_SOURCE pipe)
        if (!canPipe && isDevicePrimary && AndroidLiveSpeechEngine.isAnyRecognitionAvailable(appCtx)) {
            val session = AndroidLiveSpeechEngine.LiveSession(
                context = appCtx,
                language = config.language,
                preferOffline = true,
                continuous = !config.autoStopOnSilence,
                autoPunctuation = config.autoPunctuation,
                biasingStrings = config.parsedBiasingStrings(),
                useAudioPipe = false,
                onUpdate = { full, _ ->
                    scope.launch(Dispatchers.Main) {
                        if (isRecording) livePartialText = full
                    }
                },
                onRmsDb = { level ->
                    scope.launch(Dispatchers.Main) {
                        if (isRecording) recordingLevel = level
                    }
                },
                onLanguageDetected = { tag ->
                    scope.launch(Dispatchers.Main) {
                        if (isRecording) detectedLiveLanguage = tag
                    }
                },
                onFinalized = { finalText, engineLabel ->
                    scope.launch(Dispatchers.Main) {
                        if (isRecording) {
                            val secs = recordingSeconds
                            val lang = detectedLiveLanguage
                            isRecording = false
                            recordingDirectAndroidMode = false
                            androidLiveSession = null
                            commitDirectAndroidTranscript(finalText, engineLabel, secs, lang)
                        }
                    }
                },
                onError = { msg ->
                    scope.launch(Dispatchers.Main) {
                        if (isRecording) {
                            isRecording = false
                            recordingDirectAndroidMode = false
                            androidLiveSession = null
                            statusBanner = msg
                        }
                    }
                }
            )
            if (session.start()) {
                androidLiveSession = session
                recordingDirectAndroidMode = true
                recordingSeconds = 0
                isRecording = true
                return
            }
        }

        // Simultaneous WAV recording + Android 13+ on-device live transcription pipe
        var pipeSession: AndroidLiveSpeechEngine.LiveSession? = null
        if (canPipe && (isDevicePrimary || config.liveAndroidPreview)) {
            val session = AndroidLiveSpeechEngine.LiveSession(
                context = appCtx,
                language = config.language,
                preferOffline = true,
                continuous = true,
                autoPunctuation = config.autoPunctuation,
                biasingStrings = config.parsedBiasingStrings(),
                useAudioPipe = true,
                onUpdate = { full, _ ->
                    scope.launch(Dispatchers.Main) {
                        if (isRecording) livePartialText = full
                    }
                },
                onLanguageDetected = { tag ->
                    scope.launch(Dispatchers.Main) {
                        if (isRecording) detectedLiveLanguage = tag
                    }
                },
                onError = { msg ->
                    scope.launch(Dispatchers.Main) {
                        if (isDevicePrimary && isRecording) statusBanner = msg
                    }
                }
            )
            if (session.start()) {
                pipeSession = session
                androidLiveSession = session
            }
        }

        val started = recorder.start(
            onRmsDb = { level -> recordingLevel = level },
            onAutoStop = {
                scope.launch { stopRecordingAndTranscribe() }
            },
            autoStopOnSilence = config.autoStopOnSilence,
            onPcmBytes = if (pipeSession != null) {
                { bytes, len -> pipeSession.writePcm16kBytes(bytes, len) }
            } else {
                null
            }
        )
        if (started) {
            recordingDirectAndroidMode = false
            recordingSeconds = 0
            isRecording = true
        } else {
            pipeSession?.cancel()
            androidLiveSession = null
            statusBanner = "Microphone busy or unavailable"
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            beginVoiceRecording()
        } else {
            statusBanner = "Microphone permission required"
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
        if (uris.isEmpty()) return
        releasePlayer()
        SpeechStudioLiveSession.current.transcribeJob?.cancel()
        val pickJob = SpeechStudioLiveSession.scope.launch(start = CoroutineStart.LAZY) {
            val selfJob = coroutineContext[Job]
            var lastSaved: SpeechTranscriptRecord? = null
            var successCount = 0
            var lastError: String? = null
            try {
                uris.forEachIndexed { index, uri ->
                    val displayName = withContext(Dispatchers.IO) {
                        resolveDisplayName(appCtx, uri) ?: "audio_${index + 1}"
                    }
                    val prog = if (uris.size > 1) {
                        "Transcribing ${index + 1}/${uris.size}: $displayName"
                    } else {
                        "Transcribing $displayName..."
                    }
                    SpeechStudioLiveSession.update { it.copy(transcribeProgressText = prog) }
                    val tempFile = withContext(Dispatchers.IO) {
                        copyUriToCacheFile(appCtx, uri, displayName)
                    }
                    if (tempFile == null) {
                        lastError = "Unable to read $displayName"
                        return@forEachIndexed
                    }
                    try {
                        val newId = UUID.randomUUID().toString()
                        val retainedAudio = withContext(Dispatchers.IO) {
                            SpeechTranscriptStore.copyAudioForPlayback(appCtx, newId, tempFile, displayName)
                        }
                        val result = SpeechToTextEngine.transcribeAudioFile(appCtx, tempFile)
                        if (result.error == null && result.text.isNotBlank()) {
                            val title = displayName.substringBeforeLast('.').ifBlank { displayName }
                            val saved = withContext(Dispatchers.IO) {
                                SpeechTranscriptStore.upsert(
                                    appCtx,
                                    SpeechTranscriptRecord(
                                        id = newId,
                                        title = title,
                                        text = result.text,
                                        originalText = result.text,
                                        sourcePath = uri.toString(),
                                        audioPath = retainedAudio,
                                        sourceKind = SpeechTranscriptRecord.SOURCE_IMPORTED,
                                        engineUsed = result.engineUsed,
                                        languageIso = config.language.isoCode
                                    )
                                )
                            }
                            lastSaved = saved
                            successCount++
                        } else {
                            lastError = result.error ?: "Failed to transcribe $displayName"
                        }
                    } finally {
                        runCatching { tempFile.delete() }
                    }
                }
                if (lastSaved != null) {
                    SpeechStudioLiveSession.update {
                        it.copy(lastCompletedRecord = lastSaved, completedRecordNonce = it.completedRecordNonce + 1L)
                    }
                }
                if (uris.size > 1) {
                    SpeechStudioLiveSession.update {
                        it.copy(statusBanner = "Transcribed $successCount of ${uris.size} files", bannerNonce = it.bannerNonce + 1L)
                    }
                } else if (successCount == 0 && !lastError.isNullOrBlank()) {
                    SpeechStudioLiveSession.update {
                        it.copy(statusBanner = lastError, bannerNonce = it.bannerNonce + 1L)
                    }
                }
            } catch (_: CancellationException) {
                SpeechStudioLiveSession.update {
                    it.copy(statusBanner = "Cancelled", bannerNonce = it.bannerNonce + 1L)
                }
            } finally {
                if (SpeechStudioLiveSession.current.transcribeJob === selfJob) {
                    SpeechStudioLiveSession.update {
                        it.copy(isTranscribing = false, transcribeProgressText = "", transcribeJob = null)
                    }
                }
            }
        }
        SpeechStudioLiveSession.update {
            it.copy(
                transcribeJob = pickJob,
                isTranscribing = true,
                transcribeProgressText = "Preparing audio...",
                statusBanner = null,
                bannerNonce = it.bannerNonce + 1L
            )
        }
        pickJob.start()
    }

    fun reTranscribeActiveAudio() {
        val path = editorAudioPath
        val audioFile = File(path)
        if (path.isBlank() || !audioFile.isFile) {
            Toast.makeText(context, "Audio file unavailable", Toast.LENGTH_SHORT).show()
            return
        }
        releasePlayer()
        SpeechStudioLiveSession.current.transcribeJob?.cancel()
        val reJob = SpeechStudioLiveSession.scope.launch(start = CoroutineStart.LAZY) {
            val selfJob = coroutineContext[Job]
            try {
                val result = SpeechToTextEngine.transcribeAudioFile(appCtx, audioFile)
                if (result.error == null && result.text.isNotBlank()) {
                    val existing = history.firstOrNull { it.id == activeRecordId }
                    val saved = withContext(Dispatchers.IO) {
                        SpeechTranscriptStore.upsert(
                            appCtx,
                            SpeechTranscriptRecord(
                                id = activeRecordId ?: UUID.randomUUID().toString(),
                                title = editorTitle.ifBlank { SpeechTranscriptStore.defaultTitleFor() },
                                text = result.text,
                                originalText = result.text,
                                sourcePath = existing?.sourcePath.orEmpty(),
                                audioPath = path,
                                sourceKind = existing?.resolvedSourceKind() ?: SpeechTranscriptRecord.SOURCE_RECORDED,
                                engineUsed = result.engineUsed,
                                languageIso = config.language.isoCode,
                                durationSeconds = editorDurationSec,
                                createdAtMillis = existing?.createdAtMillis ?: System.currentTimeMillis()
                            )
                        )
                    }
                    SpeechStudioLiveSession.update {
                        it.copy(lastCompletedRecord = saved, completedRecordNonce = it.completedRecordNonce + 1L)
                    }
                    Toast.makeText(appCtx, "Re-transcribed", Toast.LENGTH_SHORT).show()
                } else {
                    SpeechStudioLiveSession.update {
                        it.copy(statusBanner = result.error ?: "Re-transcription failed", bannerNonce = it.bannerNonce + 1L)
                    }
                }
            } catch (_: CancellationException) {
                SpeechStudioLiveSession.update {
                    it.copy(statusBanner = "Cancelled", bannerNonce = it.bannerNonce + 1L)
                }
            } finally {
                if (SpeechStudioLiveSession.current.transcribeJob === selfJob) {
                    SpeechStudioLiveSession.update {
                        it.copy(isTranscribing = false, transcribeProgressText = "", transcribeJob = null)
                    }
                }
            }
        }
        SpeechStudioLiveSession.update {
            it.copy(
                transcribeJob = reJob,
                isTranscribing = true,
                transcribeProgressText = "Re-transcribing...",
                statusBanner = null,
                bannerNonce = it.bannerNonce + 1L
            )
        }
        reJob.start()
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            transcribePickedUris(uris)
        }
    }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) {
            pendingBatchExportText = null
            return@rememberLauncherForActivityResult
        }
        val payload = pendingBatchExportText ?: editorText
        pendingBatchExportText = null
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                appCtx.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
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

    val exportSrtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val srt = SpeechTranscriptStore.formatAsSrt(editorText, editorDurationSec)
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                appCtx.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(srt.toByteArray(Charsets.UTF_8))
                }
                true
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    if (ok) "Exported .srt" else "Export failed",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    LaunchedEffect(liveSession.completedRecordNonce) {
        val rec = liveSession.lastCompletedRecord
        if (liveSession.completedRecordNonce > 0L && rec != null) {
            openRecordInEditor(rec, switchToTranscribe = false)
        }
    }

    LaunchedEffect(liveSession.modelsRefreshNonce) {
        if (liveSession.modelsRefreshNonce > 0L) {
            val (installed, bytesMap) = withContext(Dispatchers.IO) {
                val map = mutableMapOf<WhisperModelTier, Long>()
                val list = WhisperModelTier.entries.filter { t ->
                    val ok = WhisperOnnxEngine.isInstalled(appCtx, t)
                    if (ok) {
                        val d = WhisperOnnxEngine.getModelDir(appCtx, t)
                        map[t] = d.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    }
                    ok
                }.toSet()
                list to map.toMap()
            }
            installedTiers = installed
            installedTierBytes = bytesMap
        }
    }

    fun startModelDownload(tier: WhisperModelTier) {
        if (SpeechStudioLiveSession.current.downloadingTier != null) return
        SpeechStudioLiveSession.current.downloadJob?.cancel()
        val dlJob = SpeechStudioLiveSession.scope.launch(start = CoroutineStart.LAZY) {
            val selfJob = coroutineContext[Job]
            try {
                val res = WhisperOnnxEngine.downloadModel(appCtx, tier) { bytes, total ->
                    if (total > 0L) {
                        val pct = (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        SpeechStudioLiveSession.update { it.copy(downloadProgress = pct) }
                    }
                }
                if (res.isSuccess) {
                    SpeechToTextSettings.setWhisperTier(appCtx, tier)
                    Toast.makeText(appCtx, "${tier.shortLabel} ready", Toast.LENGTH_SHORT).show()
                } else {
                    SpeechStudioLiveSession.update {
                        it.copy(statusBanner = res.exceptionOrNull()?.message ?: "Download failed", bannerNonce = it.bannerNonce + 1L)
                    }
                }
                SpeechStudioLiveSession.update { it.copy(modelsRefreshNonce = it.modelsRefreshNonce + 1L) }
            } catch (_: CancellationException) {
                SpeechStudioLiveSession.update {
                    it.copy(statusBanner = "Download cancelled", bannerNonce = it.bannerNonce + 1L)
                }
            } finally {
                if (SpeechStudioLiveSession.current.downloadJob === selfJob) {
                    SpeechStudioLiveSession.update {
                        it.copy(downloadingTier = null, downloadProgress = 0f, downloadJob = null)
                    }
                }
            }
        }
        SpeechStudioLiveSession.update {
            it.copy(downloadingTier = tier, downloadProgress = 0f, downloadJob = dlJob)
        }
        dlJob.start()
    }

    fun deleteModelTier(tier: WhisperModelTier) {
        scope.launch {
            withContext(Dispatchers.IO) { WhisperOnnxEngine.deleteModel(appCtx, tier) }
            refreshModelAndStoreState()
            Toast.makeText(context, "Removed ${tier.shortLabel}", Toast.LENGTH_SHORT).show()
        }
    }

    fun syncIndexedTranscripts() {
        if (isSyncingIndexed) return
        scope.launch {
            isSyncingIndexed = true
            val count = withContext(Dispatchers.IO) {
                SpeechTranscriptStore.syncFromIndexedAudio(appCtx)
            }
            isSyncingIndexed = false
            Toast.makeText(
                context,
                if (count > 0) "Imported $count indexed" else "All indexed synced",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun testRemoteEndpoint() {
        val rawUrl = remoteEndpointInput.trim()
        if (rawUrl.isBlank()) {
            remoteTestStatus = "Enter an endpoint URL first"
            return
        }
        isTestingRemote = true
        remoteTestStatus = null
        scope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "HEAD"
                        connectTimeout = 6_000
                        readTimeout = 6_000
                        if (remoteApiKeyInput.isNotBlank()) {
                            setRequestProperty("Authorization", "Bearer ${remoteApiKeyInput.trim()}")
                        }
                    }
                    val code = conn.responseCode
                    conn.disconnect()
                    when (code) {
                        in 200..299 -> "Reachable ($code)"
                        401, 403 -> "Reachable — auth rejected ($code)"
                        405 -> "Reachable (POST endpoint ready)"
                        else -> "HTTP $code"
                    }
                }.getOrElse { err ->
                    err.message?.take(64) ?: "Connection failed"
                }
            }
            remoteTestStatus = message
            isTestingRemote = false
        }
    }

    // Active privacy badge label (Scrib-style on-screen transparency)
    val privacyBadge = remember(config, installedTiers, cloudConfigured, androidSupportInfo) {
        val usingRemote = when (config.engineMode) {
            SpeechEngineMode.CLOUD -> true
            SpeechEngineMode.LOCAL -> false
            SpeechEngineMode.DEVICE -> androidSupportInfo?.onDeviceAvailable == false
            SpeechEngineMode.AUTO -> installedTiers.isEmpty() && cloudConfigured
        }
        if (usingRemote) {
            val host = if (config.engineMode == SpeechEngineMode.DEVICE) "Android"
            else extractHostLabel(config.cloudEndpointOverride) ?: "Cloud"
            "Remote · $host" to true
        } else if (config.engineMode == SpeechEngineMode.DEVICE ||
            (config.engineMode == SpeechEngineMode.AUTO && installedTiers.isEmpty() && !cloudConfigured)
        ) {
            "Offline · Device" to false
        } else {
            "Offline" to false
        }
    }

    val recommendedTier = remember(config.language) {
        when (config.language) {
            SpeechLanguage.ENGLISH -> WhisperModelTier.TINY_MULTILINGUAL
            SpeechLanguage.HINDI,
            SpeechLanguage.BENGALI,
            SpeechLanguage.TAMIL,
            SpeechLanguage.URDU -> WhisperModelTier.INDIC_TRANSCRIBE_CORE_INT8
            else -> WhisperModelTier.BASE_MULTILINGUAL
        }
    }

    val filteredHistory = remember(history, historyQuery, historyFilter) {
        val q = historyQuery.trim()
        history.filter { rec ->
            val kindOk = historyFilter.kind == null || rec.resolvedSourceKind() == historyFilter.kind
            val queryOk = q.isBlank() ||
                rec.title.contains(q, ignoreCase = true) ||
                rec.text.contains(q, ignoreCase = true)
            kindOk && queryOk
        }
    }

    val filteredModels = remember(modelFilter, installedTiers, recommendedTier) {
        when (modelFilter) {
            ModelFilter.ALL -> WhisperModelTier.entries
            ModelFilter.INSTALLED -> WhisperModelTier.entries.filter { it in installedTiers }
            ModelFilter.RECOMMENDED -> listOf(recommendedTier)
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
            .testTag("speech_to_text_screen")
    ) {
        val sttHaptic = LocalHapticFeedback.current
        val sttPullRefreshState = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = {
                sttHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                refreshModelAndStoreState(showFeedback = false)
            },
            modifier = Modifier.fillMaxSize(),
            state = sttPullRefreshState,
            indicator = {}
        ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 68.dp,
                bottom = 104.dp + navBarBottom
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when (activeTab) {
                SpeechStudioTab.TRANSCRIBE -> {
                    // 1. Studio capture card
                    item(key = "stt_studio_card") {
                        Card(
                            shape = RoundedCornerShape(26.dp),
                            colors = CardDefaults.cardColors(containerColor = cardBackground),
                            border = cardBorder,
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Studio",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = if (privacyBadge.second) {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        }
                                    ) {
                                        Text(
                                            text = privacyBadge.first,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = if (privacyBadge.second) {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp).basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        onClick = { handleRecordClick() },
                                        enabled = !isTranscribing,
                                        shape = CircleShape,
                                        color = if (isRecording) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.inverseSurface
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .testTag("stt_record_btn")
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = 14.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = if (isRecording) Icons.Filled.Stop else Icons.Outlined.Audiotrack,
                                                contentDescription = null,
                                                tint = if (isRecording) {
                                                    MaterialTheme.colorScheme.onError
                                                } else {
                                                    MaterialTheme.colorScheme.inverseOnSurface
                                                },
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = if (isRecording) formatClock(recordingSeconds) else "Record",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (isRecording) {
                                                    MaterialTheme.colorScheme.onError
                                                } else {
                                                    MaterialTheme.colorScheme.inverseOnSurface
                                                },
                                                maxLines = 1
                                            )
                                        }
                                    }

                                    Surface(
                                        onClick = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                                        enabled = !isRecording && !isTranscribing,
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .testTag("stt_pick_audio_btn")
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = 14.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.FolderOpen,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = "Pick Audio",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }

                                AnimatedVisibility(visible = isRecording) {
                                    val animatedLevel by animateFloatAsState(
                                        targetValue = recordingLevel.coerceIn(0.05f, 1f),
                                        label = "stt_rms_level"
                                    )
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        LinearProgressIndicator(
                                            progress = { animatedLevel },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(5.dp)
                                                .clip(CircleShape),
                                            color = MaterialTheme.colorScheme.error,
                                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                        )
                                        if (detectedLiveLanguage.isNotBlank() || livePartialText.isNotBlank()) {
                                            Surface(
                                                shape = RoundedCornerShape(16.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    if (detectedLiveLanguage.isNotBlank()) {
                                                        Text(
                                                            text = detectedLiveLanguage,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Medium,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                    if (livePartialText.isNotBlank()) {
                                                        Text(
                                                            text = livePartialText,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 6,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.fillMaxWidth()
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                AnimatedVisibility(visible = isTranscribing) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Text(
                                            text = transcribeProgressText.ifBlank { "Transcribing..." },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        IconButton(
                                            onClick = { transcribeJob?.cancel() },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = "Cancel",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }

                                statusBanner?.let { msg ->
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }

                    // 2. Transcript editor card
                    item(key = "stt_editor_card") {
                        val wordCount = remember(editorText) {
                            editorText.trim().split(Regex("\\s+")).count { it.isNotBlank() }
                        }
                        val hasPlayableAudio = remember(editorAudioPath) {
                            editorAudioPath.isNotBlank() && File(editorAudioPath).isFile
                        }
                        val canRevert = editorOriginalText.isNotBlank() && editorText.trim() != editorOriginalText.trim()

                        Card(
                            shape = RoundedCornerShape(26.dp),
                            colors = CardDefaults.cardColors(containerColor = cardBackground),
                            border = cardBorder,
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Transcript",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        val meta = buildList {
                                            if (wordCount > 0) add("$wordCount w")
                                            if (editorEngine.isNotBlank()) add(editorEngine)
                                        }.joinToString(" · ")
                                        if (meta.isNotBlank()) {
                                            Text(
                                                text = meta,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (editorText.isNotBlank()) {
                                            IconButton(
                                                onClick = { showReplaceBar = !showReplaceBar },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Tune,
                                                    contentDescription = "Replace",
                                                    tint = if (showReplaceBar) {
                                                        MaterialTheme.colorScheme.onSurface
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        if (editorDirty) {
                                            IconButton(
                                                onClick = { saveEditorChanges(showToast = true) },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Check,
                                                    contentDescription = "Save",
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        if (activeRecordId != null || editorText.isNotBlank() || editorTitle.isNotBlank()) {
                                            IconButton(
                                                onClick = { clearEditor() },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Close,
                                                    contentDescription = "Clear",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                if (editorText.isBlank() && activeRecordId == null) {
                                    Text(
                                        text = "Record or pick audio to transcribe",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 20.dp)
                                    )
                                } else {
                                    // Inline audio player when local audio is available
                                    if (hasPlayableAudio) {
                                        Surface(
                                            shape = RoundedCornerShape(18.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Surface(
                                                    onClick = { toggleAudioPlayback() },
                                                    shape = CircleShape,
                                                    color = MaterialTheme.colorScheme.inverseSurface,
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            imageVector = if (isPlayingAudio) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                                            contentDescription = if (isPlayingAudio) "Pause" else "Play",
                                                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                                val totalMs = playbackDurMs.coerceAtLeast(
                                                    (editorDurationSec * 1000).coerceAtLeast(1000)
                                                )
                                                Slider(
                                                    value = (playbackPosMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
                                                    onValueChange = { fraction ->
                                                        val target = (fraction * totalMs).toInt()
                                                        playbackPosMs = target
                                                        runCatching { mediaPlayer?.seekTo(target) }
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Text(
                                                    text = "${formatClock(playbackPosMs / 1000)} / ${formatClock(totalMs / 1000)}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }

                                    // Collapsible Find & Replace bar
                                    AnimatedVisibility(visible = showReplaceBar) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedTextField(
                                                    value = findQuery,
                                                    onValueChange = { findQuery = it },
                                                    placeholder = { Text("Find") },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(22.dp),
                                                    colors = sttTextFieldColors(),
                                                    modifier = Modifier.weight(1f)
                                                )
                                                OutlinedTextField(
                                                    value = replaceText,
                                                    onValueChange = { replaceText = it },
                                                    placeholder = { Text("Replace") },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(22.dp),
                                                    colors = sttTextFieldColors(),
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            val matchCount = remember(editorText, findQuery) {
                                                if (findQuery.isBlank()) 0
                                                else Regex.escape(findQuery).toRegex(RegexOption.IGNORE_CASE).findAll(editorText).count()
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = if (findQuery.isBlank()) "Replace" else "$matchCount matches",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                SttActionPill(
                                                    label = "Replace All",
                                                    icon = Icons.Outlined.Check,
                                                    emphasized = matchCount > 0,
                                                    onClick = {
                                                        if (findQuery.isNotBlank() && matchCount > 0) {
                                                            editorText = editorText.replace(findQuery, replaceText, ignoreCase = true)
                                                            editorDirty = true
                                                            Toast.makeText(context, "Replaced $matchCount", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    }

                                    OutlinedTextField(
                                        value = editorTitle,
                                        onValueChange = {
                                            editorTitle = it
                                            editorDirty = true
                                        },
                                        placeholder = { Text("Title") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(22.dp),
                                        colors = sttTextFieldColors(),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    OutlinedTextField(
                                        value = editorText,
                                        onValueChange = {
                                            editorText = it
                                            editorDirty = true
                                        },
                                        placeholder = { Text("Transcript") },
                                        minLines = 5,
                                        maxLines = 14,
                                        shape = RoundedCornerShape(22.dp),
                                        colors = sttTextFieldColors(),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("stt_transcript_editor")
                                    )

                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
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
                                                context.startActivity(Intent.createChooser(send, "Share"))
                                            }
                                        )
                                        SttActionPill(
                                            label = "Notes",
                                            icon = Icons.Outlined.Description,
                                            emphasized = true,
                                            onClick = {
                                                val saved = saveEditorChanges(showToast = false) ?: return@SttActionPill
                                                scope.launch(Dispatchers.IO) {
                                                    val file = SpeechTranscriptStore.exportToVaultNote(appCtx, saved)
                                                    withContext(Dispatchers.Main) {
                                                        Toast.makeText(
                                                            context,
                                                            if (file != null) "Saved to Notes" else "Export failed",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                            }
                                        )
                                        SttActionPill(
                                            label = ".txt",
                                            icon = Icons.Outlined.Description,
                                            onClick = {
                                                saveEditorChanges(showToast = false)
                                                pendingBatchExportText = null
                                                val safeName = sanitizeExportFilename(editorTitle)
                                                exportTxtLauncher.launch("$safeName.txt")
                                            }
                                        )
                                        SttActionPill(
                                            label = ".srt",
                                            icon = Icons.Outlined.Description,
                                            onClick = {
                                                saveEditorChanges(showToast = false)
                                                val safeName = sanitizeExportFilename(editorTitle)
                                                exportSrtLauncher.launch("$safeName.srt")
                                            }
                                        )
                                        if (canRevert) {
                                            SttActionPill(
                                                label = "Revert",
                                                icon = Icons.Outlined.Restore,
                                                onClick = {
                                                    editorText = editorOriginalText
                                                    editorDirty = true
                                                    Toast.makeText(context, "Reverted", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                        }
                                        if (hasPlayableAudio && !isTranscribing) {
                                            SttActionPill(
                                                label = "Re-run",
                                                icon = Icons.Outlined.Refresh,
                                                onClick = { reTranscribeActiveAudio() }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SpeechStudioTab.HISTORY -> {
                    item(key = "stt_history_card") {
                        Card(
                            shape = RoundedCornerShape(26.dp),
                            colors = CardDefaults.cardColors(containerColor = cardBackground),
                            border = cardBorder,
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "History",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (history.isNotEmpty()) {
                                            Text(
                                                text = "${history.size}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SttCompactPill(
                                            label = if (isSyncingIndexed) "Syncing" else "Sync",
                                            selected = false,
                                            enabled = !isSyncingIndexed,
                                            onClick = { syncIndexedTranscripts() }
                                        )
                                        if (history.isNotEmpty()) {
                                            SttCompactPill(
                                                label = if (selectionMode) "Done" else "Select",
                                                selected = selectionMode,
                                                onClick = {
                                                    selectionMode = !selectionMode
                                                    if (!selectionMode) selectedIds = emptySet()
                                                }
                                            )
                                            if (!selectionMode) {
                                                IconButton(
                                                    onClick = { showClearHistoryDialog = true },
                                                    modifier = Modifier.size(30.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.DeleteSweep,
                                                        contentDescription = "Clear",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Multi-select action bar
                                AnimatedVisibility(visible = selectionMode) {
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        SttActionPill(
                                            label = "All",
                                            icon = Icons.Outlined.SelectAll,
                                            onClick = {
                                                val allIds = filteredHistory.map { it.id }.toSet()
                                                selectedIds = if (selectedIds == allIds) emptySet() else allIds
                                            }
                                        )
                                        SttActionPill(
                                            label = "Export (${selectedIds.size})",
                                            icon = Icons.Outlined.Description,
                                            emphasized = selectedIds.isNotEmpty(),
                                            onClick = {
                                                val chosen = history.filter { it.id in selectedIds }
                                                if (chosen.isNotEmpty()) {
                                                    pendingBatchExportText = SpeechTranscriptStore.formatBatchTxt(chosen)
                                                    exportTxtLauncher.launch("transcripts_batch.txt")
                                                }
                                            }
                                        )
                                        SttActionPill(
                                            label = "Delete (${selectedIds.size})",
                                            icon = Icons.Outlined.DeleteOutline,
                                            onClick = {
                                                if (selectedIds.isNotEmpty()) {
                                                    val toDelete = selectedIds
                                                    SpeechTranscriptStore.deleteIds(appCtx, toDelete)
                                                    if (activeRecordId in toDelete) {
                                                        activeRecordId = null
                                                        editorTitle = ""
                                                        editorText = ""
                                                        editorOriginalText = ""
                                                        editorAudioPath = ""
                                                        editorDirty = false
                                                    }
                                                    selectedIds = emptySet()
                                                    selectionMode = false
                                                }
                                            }
                                        )
                                    }
                                }

                                OutlinedTextField(
                                    value = historyQuery,
                                    onValueChange = { historyQuery = it },
                                    placeholder = { Text("Search") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.Search,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    trailingIcon = if (historyQuery.isNotBlank()) {
                                        {
                                            IconButton(onClick = { historyQuery = "" }) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Close,
                                                    contentDescription = "Clear",
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    } else null,
                                    singleLine = true,
                                    shape = RoundedCornerShape(22.dp),
                                    colors = sttTextFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                FileToolScrollableChoicePillRow(
                                    options = HistorySourceFilter.entries,
                                    selectedOption = historyFilter,
                                    labelFor = { it.label },
                                    onSelect = { historyFilterName = it.name }
                                )

                                if (filteredHistory.isEmpty()) {
                                    Text(
                                        text = if (history.isEmpty()) "No transcripts yet" else "No matching transcripts",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 18.dp)
                                    )
                                } else {
                                    filteredHistory.forEach { rec ->
                                        val isCurrent = rec.id == activeRecordId
                                        val isChecked = rec.id in selectedIds
                                        Surface(
                                            shape = RoundedCornerShape(16.dp),
                                            color = when {
                                                selectionMode && isChecked -> MaterialTheme.colorScheme.surfaceContainerHighest
                                                !selectionMode && isCurrent -> MaterialTheme.colorScheme.surfaceContainerHighest
                                                else -> MaterialTheme.colorScheme.surfaceContainerLow
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(16.dp))
                                                .clickable {
                                                    if (selectionMode) {
                                                        selectedIds = if (isChecked) selectedIds - rec.id else selectedIds + rec.id
                                                    } else {
                                                        openRecordInEditor(rec, switchToTranscribe = true)
                                                    }
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    Text(
                                                        text = rec.title,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Medium,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                    )
                                                    Text(
                                                        text = rec.text.replace('\n', ' '),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    val stamp = buildList {
                                                        add(dateFmt.format(Date(rec.updatedAtMillis)))
                                                        if (rec.engineUsed.isNotBlank()) add(rec.engineUsed)
                                                        if (rec.audioPath.isNotBlank() && File(rec.audioPath).isFile) add("Audio")
                                                    }.joinToString(" · ")
                                                    Text(
                                                        text = stamp,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                if (selectionMode) {
                                                    Surface(
                                                        shape = CircleShape,
                                                        color = if (isChecked) {
                                                            MaterialTheme.colorScheme.inverseSurface
                                                        } else {
                                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                                        },
                                                        modifier = Modifier.size(26.dp)
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            if (isChecked) {
                                                                Icon(
                                                                    imageVector = Icons.Outlined.Check,
                                                                    contentDescription = "Selected",
                                                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                                    modifier = Modifier.size(16.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                } else {
                                                    IconButton(
                                                        onClick = {
                                                            SpeechTranscriptStore.delete(appCtx, rec.id)
                                                            if (activeRecordId == rec.id) {
                                                                activeRecordId = null
                                                                editorTitle = ""
                                                                editorText = ""
                                                                editorOriginalText = ""
                                                                editorAudioPath = ""
                                                                editorDirty = false
                                                            }
                                                        },
                                                        modifier = Modifier.size(30.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Outlined.DeleteOutline,
                                                            contentDescription = "Delete",
                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.size(17.dp)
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
                }

                SpeechStudioTab.MODELS -> {
                    item(key = "stt_models_card") {
                        val totalInstalledMb = remember(installedTierBytes) {
                            installedTierBytes.values.sum() / (1024L * 1024L)
                        }
                        Card(
                            shape = RoundedCornerShape(26.dp),
                            colors = CardDefaults.cardColors(containerColor = cardBackground),
                            border = cardBorder,
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Models",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (totalInstalledMb > 0L) "$totalInstalledMb MB" else "0 MB",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                // Adaptive model filters: expand when they fit, scroll when they do not.
                                FileToolScrollableChoicePillRow(
                                    options = ModelFilter.entries,
                                    selectedOption = modelFilter,
                                    labelFor = { it.label },
                                    onSelect = { modelFilterName = it.name }
                                )

                                if (filteredModels.isEmpty()) {
                                    Text(
                                        text = "No installed models",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 18.dp)
                                    )
                                } else {
                                    filteredModels.forEach { tier ->
                                        val isInstalled = tier in installedTiers
                                        val isSelected = config.whisperTier == tier
                                        val isDownloadingThis = downloadingTier == tier
                                        val isRec = tier == recommendedTier
                                        val tierMb = installedTierBytes[tier]?.let { it / (1024L * 1024L) }

                                        Surface(
                                            shape = RoundedCornerShape(16.dp),
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.surfaceContainerHighest
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerLow
                                            },
                                            border = if (isSelected) {
                                                BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f))
                                            } else null,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(16.dp))
                                                .clickable(enabled = !isDownloadingThis) {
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
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = tier.shortLabel,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.Medium,
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                        val sub = buildList {
                                                            if (tier.tagline.isNotBlank()) add(tier.tagline)
                                                            add(if (isInstalled) "Installed" else tier.sizeLabel)
                                                            if (isInstalled && tierMb != null && tierMb > 0L) add("$tierMb MB")
                                                            if (isSelected) add("Active")
                                                            if (isRec) add("Recommended")
                                                        }.joinToString(" · ")
                                                        Text(
                                                            text = sub,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }

                                                    Row(
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        if (isDownloadingThis) {
                                                            IconButton(
                                                                onClick = { downloadJob?.cancel() },
                                                                modifier = Modifier.size(32.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Outlined.Close,
                                                                    contentDescription = "Cancel",
                                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    modifier = Modifier.size(18.dp)
                                                                )
                                                            }
                                                        } else if (isInstalled) {
                                                            if (!isSelected) {
                                                                SttCompactPill(
                                                                    label = "Use",
                                                                    selected = false,
                                                                    onClick = { SpeechToTextSettings.setWhisperTier(appCtx, tier) }
                                                                )
                                                            }
                                                            IconButton(
                                                                onClick = { deleteModelTier(tier) },
                                                                modifier = Modifier.size(32.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Outlined.DeleteForever,
                                                                    contentDescription = "Delete",
                                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    modifier = Modifier.size(18.dp)
                                                                )
                                                            }
                                                        } else {
                                                            Surface(
                                                                onClick = { startModelDownload(tier) },
                                                                enabled = downloadingTier == null,
                                                                shape = CircleShape,
                                                                color = MaterialTheme.colorScheme.inverseSurface,
                                                                modifier = Modifier.height(32.dp)
                                                            ) {
                                                                Row(
                                                                    modifier = Modifier.padding(horizontal = 12.dp),
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.Filled.Download,
                                                                        contentDescription = null,
                                                                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                                        modifier = Modifier.size(14.dp)
                                                                    )
                                                                    Text(
                                                                        text = "Get",
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        fontWeight = FontWeight.SemiBold,
                                                                        color = MaterialTheme.colorScheme.inverseOnSurface
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }

                                                if (isDownloadingThis) {
                                                    LinearProgressIndicator(
                                                        progress = { downloadProgress.coerceIn(0f, 1f) },
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(4.dp)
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
                }

                SpeechStudioTab.SETTINGS -> {
                    // 1. Engine, Language & Options card
                    item(key = "stt_engine_language_card") {
                        Card(
                            shape = RoundedCornerShape(26.dp),
                            colors = CardDefaults.cardColors(containerColor = cardBackground),
                            border = cardBorder,
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "Engine",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                FileToolScrollableChoicePillRow(
                                    options = SpeechEngineMode.entries,
                                    selectedOption = config.engineMode,
                                    labelFor = { it.label },
                                    onSelect = { SpeechToTextSettings.setEngineMode(appCtx, it) }
                                )

                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                )

                                Text(
                                    text = "Language",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                FileToolScrollableChoicePillRow(
                                    options = SpeechLanguage.entries,
                                    selectedOption = config.language,
                                    labelFor = { it.label },
                                    onSelect = { SpeechToTextSettings.setLanguage(appCtx, it) }
                                )

                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                )

                                Text(
                                    text = "Options",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                SttSwitchRow(
                                    title = "Timestamps",
                                    checked = config.includeTimestamps,
                                    onCheckedChange = { SpeechToTextSettings.setIncludeTimestamps(appCtx, it) }
                                )
                                SttSwitchRow(
                                    title = "Identify Speakers",
                                    checked = config.enableSpeakerDiarization,
                                    onCheckedChange = { SpeechToTextSettings.setEnableSpeakerDiarization(appCtx, it) }
                                )
                                SttSwitchRow(
                                    title = "Auto-stop",
                                    checked = config.autoStopOnSilence,
                                    onCheckedChange = { SpeechToTextSettings.setAutoStopOnSilence(appCtx, it) }
                                )
                                SttSwitchRow(
                                    title = "Auto-punctuation",
                                    checked = config.autoPunctuation,
                                    onCheckedChange = { SpeechToTextSettings.setAutoPunctuation(appCtx, it) }
                                )
                                SttSwitchRow(
                                    title = "Live preview",
                                    checked = config.liveAndroidPreview,
                                    onCheckedChange = { SpeechToTextSettings.setLiveAndroidPreview(appCtx, it) }
                                )
                            }
                        }
                    }

                    // 1b. Android Built-In Device Speech card (offline packs & contextual biasing)
                    item(key = "stt_device_speech_card") {
                        val support = androidSupportInfo
                        val packStatus = support?.status ?: AndroidLanguagePackStatus.UNAVAILABLE
                        val targetTag = support?.targetTag ?: AndroidLiveSpeechEngine.resolveBcp47Tag(config.language)
                        Card(
                            shape = RoundedCornerShape(26.dp),
                            colors = CardDefaults.cardColors(containerColor = cardBackground),
                            border = cardBorder,
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Device Speech",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = if (packStatus == AndroidLanguagePackStatus.INSTALLED) {
                                            MaterialTheme.colorScheme.inverseSurface
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        }
                                    ) {
                                        Text(
                                            text = "$targetTag · ${packStatus.label}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = if (packStatus == AndroidLanguagePackStatus.INSTALLED) {
                                                MaterialTheme.colorScheme.inverseOnSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }

                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (support?.onDeviceAvailable == true &&
                                        (packStatus == AndroidLanguagePackStatus.DOWNLOADABLE ||
                                            packStatus == AndroidLanguagePackStatus.PENDING ||
                                            packStatus == AndroidLanguagePackStatus.UNAVAILABLE)
                                    ) {
                                        SttActionPill(
                                            label = if (isDownloadingAndroidPack) "Downloading $androidPackProgress%" else "Download Pack",
                                            icon = Icons.Filled.Download,
                                            emphasized = true,
                                            onClick = {
                                                if (isDownloadingAndroidPack) return@SttActionPill
                                                scope.launch {
                                                    isDownloadingAndroidPack = true
                                                    androidPackProgress = 0
                                                    androidPackStatusNote = null
                                                    val res = AndroidLiveSpeechEngine.triggerLanguagePackDownload(
                                                        context = appCtx,
                                                        language = config.language,
                                                        onProgress = { pct ->
                                                            scope.launch(Dispatchers.Main) {
                                                                androidPackProgress = pct
                                                            }
                                                        }
                                                    )
                                                    isDownloadingAndroidPack = false
                                                    androidPackStatusNote = res.fold(
                                                        onSuccess = { it },
                                                        onFailure = { it.message ?: "Download failed" }
                                                    )
                                                    androidSupportInfo = AndroidLiveSpeechEngine.checkOfflineLanguageSupport(
                                                        appCtx,
                                                        config.language
                                                    )
                                                }
                                            }
                                        )
                                    }
                                    SttActionPill(
                                        label = "Check",
                                        icon = Icons.Outlined.Refresh,
                                        onClick = {
                                            scope.launch {
                                                androidPackStatusNote = null
                                                androidSupportInfo = AndroidLiveSpeechEngine.checkOfflineLanguageSupport(
                                                    appCtx,
                                                    config.language
                                                )
                                            }
                                        }
                                    )
                                }

                                if (isDownloadingAndroidPack) {
                                    LinearProgressIndicator(
                                        progress = { (androidPackProgress / 100f).coerceIn(0f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(CircleShape)
                                    )
                                }

                                androidPackStatusNote?.let { note ->
                                    Text(
                                        text = note,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                )

                                OutlinedTextField(
                                    value = biasingPhrasesInput,
                                    onValueChange = { biasingPhrasesInput = it },
                                    placeholder = { Text("Biasing terms (comma-separated)") },
                                    singleLine = false,
                                    maxLines = 3,
                                    shape = RoundedCornerShape(22.dp),
                                    colors = sttTextFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SttActionPill(
                                        label = "Save Terms",
                                        icon = Icons.Outlined.Check,
                                        emphasized = biasingPhrasesInput.trim() != config.biasingPhrases,
                                        onClick = {
                                            SpeechToTextSettings.setBiasingPhrases(appCtx, biasingPhrasesInput)
                                            Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                    if (biasingPhrasesInput.isNotBlank() || config.biasingPhrases.isNotBlank()) {
                                        SttActionPill(
                                            label = "Clear",
                                            icon = Icons.Outlined.Close,
                                            onClick = {
                                                biasingPhrasesInput = ""
                                                SpeechToTextSettings.setBiasingPhrases(appCtx, "")
                                                Toast.makeText(context, "Cleared", Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2. Remote endpoint card (Scrib Max / Remote style)
                    item(key = "stt_remote_card") {
                        val hasCustomCloud = config.cloudEndpointOverride.isNotBlank() && config.cloudApiKeyOverride.isNotBlank()
                        Card(
                            shape = RoundedCornerShape(26.dp),
                            colors = CardDefaults.cardColors(containerColor = cardBackground),
                            border = cardBorder,
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Remote",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                                    ) {
                                        Text(
                                            text = if (hasCustomCloud) "Custom" else if (cloudConfigured) "Default" else "Off",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }

                                // One-tap provider presets
                                val selectedRemotePreset = REMOTE_PRESETS.firstOrNull { preset ->
                                    preset.endpoint.isNotBlank() &&
                                        remoteEndpointInput.trim().equals(preset.endpoint, ignoreCase = true)
                                }
                                FileToolScrollableChoicePillRow(
                                    options = REMOTE_PRESETS,
                                    selectedOption = selectedRemotePreset,
                                    labelFor = { it.label },
                                    onSelect = { preset ->
                                        if (preset.endpoint.isNotBlank()) {
                                            remoteEndpointInput = preset.endpoint
                                            remoteModelInput = preset.model
                                        }
                                        remoteTestStatus = null
                                    }
                                )

                                OutlinedTextField(
                                    value = remoteEndpointInput,
                                    onValueChange = {
                                        remoteEndpointInput = it
                                        remoteTestStatus = null
                                    },
                                    placeholder = { Text("Endpoint URL") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(22.dp),
                                    colors = sttTextFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                OutlinedTextField(
                                    value = remoteApiKeyInput,
                                    onValueChange = {
                                        remoteApiKeyInput = it
                                        remoteTestStatus = null
                                    },
                                    placeholder = { Text("API Key") },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    shape = RoundedCornerShape(22.dp),
                                    colors = sttTextFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                OutlinedTextField(
                                    value = remoteModelInput,
                                    onValueChange = { remoteModelInput = it },
                                    placeholder = { Text("Model") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(22.dp),
                                    colors = sttTextFieldColors(),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SttActionPill(
                                        label = "Save",
                                        icon = Icons.Outlined.Check,
                                        emphasized = true,
                                        onClick = {
                                            SpeechToTextSettings.setCloudOverrides(
                                                appCtx,
                                                endpoint = remoteEndpointInput,
                                                apiKey = remoteApiKeyInput,
                                                model = remoteModelInput
                                            )
                                            scope.launch { cloudConfigured = withContext(Dispatchers.IO) { SpeechToTextEngine.isCloudSttConfigured(appCtx) } }
                                            Toast.makeText(context, "Endpoint saved", Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                    SttActionPill(
                                        label = if (isTestingRemote) "Testing" else "Test",
                                        icon = Icons.Outlined.Refresh,
                                        onClick = { if (!isTestingRemote) testRemoteEndpoint() }
                                    )
                                    if (hasCustomCloud || remoteEndpointInput.isNotBlank() || remoteApiKeyInput.isNotBlank()) {
                                        SttActionPill(
                                            label = "Clear",
                                            icon = Icons.Outlined.Close,
                                            onClick = {
                                                remoteEndpointInput = ""
                                                remoteApiKeyInput = ""
                                                remoteModelInput = ""
                                                remoteTestStatus = null
                                                SpeechToTextSettings.setCloudOverrides(appCtx, "", "", "")
                                                scope.launch { cloudConfigured = withContext(Dispatchers.IO) { SpeechToTextEngine.isCloudSttConfigured(appCtx) } }
                                                Toast.makeText(context, "Cleared", Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                    }
                                }

                                remoteTestStatus?.let { status ->
                                    Text(
                                        text = status,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }

        // Floating Top Bar matching StorageAndDataScreen & IndexingStatusScreen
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
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            ) {
                Text(
                    text = "Speech",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                )
            }

            Surface(
                onClick = { refreshModelAndStoreState(showFeedback = true) },
                enabled = !isRefreshing,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    } else {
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

        // Floating Bottom Navigation Bar matching FloatingNavigationBar in NavigationComponents.kt
        SpeechFloatingNavigationBar(
            current = activeTab,
            onSelect = { activeTabName = it.name },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Text(
                    text = "Clear history?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = "Removes all saved transcripts and local recordings. Saved notes stay untouched.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearHistoryDialog = false
                        releasePlayer()
                        SpeechTranscriptStore.clearAll(appCtx)
                        activeRecordId = null
                        editorTitle = ""
                        editorText = ""
                        editorOriginalText = ""
                        editorAudioPath = ""
                        editorDirty = false
                        selectedIds = emptySet()
                        selectionMode = false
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
private fun SpeechFloatingNavigationBar(
    current: SpeechStudioTab,
    onSelect: (SpeechStudioTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("speech_floating_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SpeechStudioTab.entries.forEach { tab ->
                val selected = current == tab
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val pillWidth by animateDpAsState(
                    targetValue = if (selected) 52.dp else 36.dp,
                    animationSpec = snap(),
                    label = "speech_nav_pill_width"
                )
                val pillColor by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                    animationSpec = snap(),
                    label = "speech_nav_pill_color"
                )
                val iconTint by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = snap(),
                    label = "speech_nav_icon_tint"
                )
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh),
                    label = "speech_nav_item_press"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 32.dp),
                            onClick = { onSelect(tab) }
                        )
                        .padding(vertical = 4.dp)
                        .testTag("speech_nav_${tab.label.lowercase(Locale.ROOT)}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = pillColor,
                            modifier = Modifier
                                .height(30.dp)
                                .width(pillWidth)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    tint = iconTint,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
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

@Composable
private fun sttTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
)

@Composable
private fun SttCompactPill(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.inverseSurface
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = Modifier.height(32.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.inverseOnSurface
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

@Composable
private fun SttActionPill(
    label: String,
    icon: ImageVector,
    emphasized: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (emphasized) {
            MaterialTheme.colorScheme.inverseSurface
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = if (emphasized) {
            null
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        },
        modifier = Modifier.height(38.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (emphasized) {
                    MaterialTheme.colorScheme.inverseOnSurface
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                color = if (emphasized) {
                    MaterialTheme.colorScheme.inverseOnSurface
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

private fun formatClock(totalSeconds: Int): String {
    val clamped = totalSeconds.coerceAtLeast(0)
    val mins = clamped / 60
    val secs = clamped % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

private fun sanitizeExportFilename(raw: String): String =
    raw.replace(Regex("[^a-zA-Z0-9._\\-]+"), "_")
        .trim('_')
        .take(48)
        .ifBlank { "transcript" }

private fun extractHostLabel(rawUrl: String): String? {
    val trimmed = rawUrl.trim()
    if (trimmed.isBlank()) return null
    return runCatching {
        URI(trimmed).host?.removePrefix("www.")
    }.getOrNull()?.takeIf { it.isNotBlank() }
}

private fun resolveDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()

private fun copyUriToCacheFile(context: Context, uri: Uri, displayName: String): File? = runCatching {
    val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        .takeIf { it.length in 2..5 && it.all { ch -> ch.isLetterOrDigit() } }
        ?: "m4a"
    val outFile = File(context.cacheDir, "stt_pick_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.$ext")
    context.contentResolver.openInputStream(uri)?.use { input ->
        outFile.outputStream().use { output ->
            input.copyTo(output)
        }
    } ?: return null
    outFile.takeIf { it.exists() && it.length() > 0L }
}.getOrNull()

private data class SpeechStudioLiveState(
    val isTranscribing: Boolean = false,
    val transcribeProgressText: String = "",
    val transcribeJob: Job? = null,
    val downloadingTier: WhisperModelTier? = null,
    val downloadProgress: Float = 0f,
    val downloadJob: Job? = null,
    val statusBanner: String? = null,
    val bannerNonce: Long = 0L,
    val lastCompletedRecord: SpeechTranscriptRecord? = null,
    val completedRecordNonce: Long = 0L,
    val modelsRefreshNonce: Long = 0L
)

private object SpeechStudioLiveSession {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(SpeechStudioLiveState())
    val state: StateFlow<SpeechStudioLiveState> = _state.asStateFlow()
    val current: SpeechStudioLiveState get() = _state.value
    fun update(transform: (SpeechStudioLiveState) -> SpeechStudioLiveState) = _state.update(transform)
}

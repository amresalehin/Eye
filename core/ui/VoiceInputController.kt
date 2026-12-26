package com.amresalehin.emregallery.core.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.amresalehin.emregallery.intelligence.speech.AndroidLiveSpeechEngine
import com.amresalehin.emregallery.intelligence.speech.SpeechEngineMode
import com.amresalehin.emregallery.intelligence.speech.SpeechLanguage
import com.amresalehin.emregallery.intelligence.speech.SpeechToTextEngine
import com.amresalehin.emregallery.intelligence.speech.SpeechToTextSettings
import com.amresalehin.emregallery.intelligence.speech.WhisperOnnxEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val EmreMicIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "EmreMic",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 14f)
            curveTo(13.66f, 14f, 15f, 12.66f, 15f, 11f)
            lineTo(15f, 5f)
            curveTo(15f, 3.34f, 13.66f, 2f, 12f, 2f)
            curveTo(10.34f, 2f, 9f, 3.34f, 9f, 5f)
            lineTo(9f, 11f)
            curveTo(9f, 12.66f, 10.34f, 14f, 12f, 14f)
            close()
            moveTo(17.3f, 11f)
            curveTo(17.3f, 14f, 14.76f, 16.1f, 12f, 16.1f)
            curveTo(9.24f, 16.1f, 6.7f, 14f, 6.7f, 11f)
            lineTo(5f, 11f)
            curveTo(5f, 14.41f, 7.72f, 17.23f, 11f, 17.72f)
            lineTo(11f, 21f)
            lineTo(13f, 21f)
            lineTo(13f, 17.72f)
            curveTo(16.28f, 17.23f, 19f, 14.41f, 19f, 11f)
            lineTo(17.3f, 11f)
            close()
        }
    }.build()
}

class VoiceInputController(
    val isListening: Boolean,
    val rmsDb: Float,
    val toggleListening: () -> Unit,
    val stopListening: () -> Unit,
    val isTranscribing: Boolean = false
)

internal fun speechErrorMessage(errorCode: Int): String? = when (errorCode) {
    SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that — try speaking again"
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected"
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required"
    SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition network error"
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy"
    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Offline language pack not downloaded"
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Selected language is not supported on-device"
    SpeechRecognizer.ERROR_CLIENT -> null
    else -> "Voice input error ($errorCode)"
}

/**
 * Unified multilingual voice input controller used across Ask Emre, Emre Assist Overlay,
 * Gallery Search, FileViewer Markdown dictation, and the Visual Knowledge Graph.
 *
 * Routes automatically based on [SpeechToTextSettings]:
 * - **Android Built-In On-Device Speech** (`AndroidLiveSpeechEngine.LiveSession`) in `DEVICE` mode
 *   or as the instant zero-setup fallback — with continuous segmented sessions, auto-punctuation,
 *   custom biasing strings, and automatic language detection/switching
 * - **Local Whisper ONNX** (99+ languages, 100% offline) when installed in `LOCAL` or `AUTO` mode
 * - **Cloud STT** (OpenAI/Groq Whisper or Google Gemini native audio) in `CLOUD` or `AUTO` mode
 */
@Composable
fun rememberVoiceInputController(
    onPartialResult: (String) -> Unit,
    onFinalResult: (String) -> Unit,
    onError: (String) -> Unit
): VoiceInputController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentOnPartial by rememberUpdatedState(onPartialResult)
    val currentOnFinal by rememberUpdatedState(onFinalResult)
    val currentOnError by rememberUpdatedState(onError)

    var isListening by remember { mutableStateOf(false) }
    var isTranscribing by remember { mutableStateOf(false) }
    var rmsDb by remember { mutableFloatStateOf(0f) }
    var liveSession by remember { mutableStateOf<AndroidLiveSpeechEngine.LiveSession?>(null) }
    var activePcmMode by remember { mutableStateOf(false) }
    val pcmRecorder = remember { SpeechToTextEngine.LivePcmRecorder() }
    var transcribeJob by remember { mutableStateOf<Job?>(null) }
    var interimJob by remember { mutableStateOf<Job?>(null) }

    val fallbackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        isListening = false
        rmsDb = 0f
        if (result.resultCode == Activity.RESULT_OK) {
            val transcript = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!transcript.isNullOrEmpty()) {
                currentOnFinal(transcript)
            }
        }
    }

    fun destroySession() {
        interimJob?.cancel()
        interimJob = null
        transcribeJob?.cancel()
        transcribeJob = null
        if (activePcmMode) {
            pcmRecorder.cancel()
            activePcmMode = false
        }
        runCatching { liveSession?.cancel() }
        liveSession = null
        isListening = false
        isTranscribing = false
        rmsDb = 0f
    }

    fun stopPcmAndTranscribe(ctx: Context) {
        if (!activePcmMode) return
        interimJob?.cancel()
        interimJob = null
        activePcmMode = false
        isListening = false
        rmsDb = 0f
        val pipedFallback = liveSession?.stop().orEmpty()
        liveSession = null
        isTranscribing = true
        transcribeJob?.cancel()
        transcribeJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                val pcm = pcmRecorder.stopAndGetPcm16k()
                SpeechToTextEngine.transcribePcm16k(ctx.applicationContext, pcm)
            }
            isTranscribing = false
            val finalText = result.text.ifBlank { pipedFallback }
            if (finalText.isNotBlank()) {
                currentOnFinal(finalText)
            } else {
                currentOnError(result.error ?: "Didn't catch that — try speaking again")
            }
        }
    }

    fun startPcmCapture(ctx: Context): Boolean {
        val cfg = SpeechToTextSettings.current(ctx.applicationContext)
        val useLiveAndroidPipe = cfg.liveAndroidPreview &&
            AndroidLiveSpeechEngine.supportsAudioSourcePipe(ctx.applicationContext)

        var pipeSession: AndroidLiveSpeechEngine.LiveSession? = null
        if (useLiveAndroidPipe) {
            val session = AndroidLiveSpeechEngine.LiveSession(
                context = ctx.applicationContext,
                language = cfg.language,
                preferOffline = true,
                continuous = true,
                autoPunctuation = cfg.autoPunctuation,
                biasingStrings = cfg.parsedBiasingStrings(),
                useAudioPipe = true,
                onUpdate = { full, _ ->
                    scope.launch(Dispatchers.Main) {
                        if (activePcmMode && full.isNotBlank()) currentOnPartial(full)
                    }
                }
            )
            if (session.start()) {
                pipeSession = session
                liveSession = session
            }
        }

        val started = pcmRecorder.start(
            onRmsDb = { db ->
                scope.launch(Dispatchers.Main) {
                    if (activePcmMode) rmsDb = db
                }
            },
            autoStopOnSilence = cfg.autoStopOnSilence,
            onAutoStop = {
                scope.launch(Dispatchers.Main) {
                    if (activePcmMode) stopPcmAndTranscribe(ctx)
                }
            },
            onPcmBytes = if (pipeSession != null) {
                { bytes, len -> pipeSession.writePcm16kBytes(bytes, len) }
            } else {
                null
            }
        )
        if (started) {
            activePcmMode = true
            isListening = true
            // Fall back to rolling Whisper preview only when Android live pipe isn't active
            val installedTier = WhisperOnnxEngine.anyTierInstalled(ctx.applicationContext)
            if (pipeSession == null && installedTier != null && cfg.engineMode != SpeechEngineMode.CLOUD) {
                interimJob?.cancel()
                interimJob = scope.launch(Dispatchers.IO) {
                    var lastLen = 0
                    while (isActive && activePcmMode) {
                        delay(2_000L)
                        if (!activePcmMode) break
                        val snap = pcmRecorder.snapshotPcm16k()
                        if (snap.size > lastLen + WhisperOnnxEngine.SAMPLE_RATE && snap.size <= WhisperOnnxEngine.SAMPLE_RATE * 25) {
                            lastLen = snap.size
                            val trimmed = SpeechToTextEngine.trimSilence(snap)
                            if (trimmed.size >= WhisperOnnxEngine.SAMPLE_RATE / 2) {
                                val partial = WhisperOnnxEngine.transcribePcm16k(
                                    context = ctx.applicationContext,
                                    pcm16k = trimmed,
                                    language = cfg.language,
                                    tier = cfg.whisperTier
                                )
                                if (partial.isNotBlank() && activePcmMode) {
                                    withContext(Dispatchers.Main) {
                                        if (activePcmMode) currentOnPartial(partial)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            return true
        }
        pipeSession?.cancel()
        liveSession = null
        currentOnError("Unable to access microphone")
        return false
    }

    fun startAndroidLiveSession(ctx: Context, cfg: com.amresalehin.emregallery.intelligence.speech.SpeechToTextConfig) {
        val preferOffline = cfg.engineMode == SpeechEngineMode.DEVICE || cfg.engineMode == SpeechEngineMode.LOCAL
        if (!AndroidLiveSpeechEngine.isAnyRecognitionAvailable(ctx)) {
            runCatching {
                isListening = true
                fallbackLauncher.launch(
                    AndroidLiveSpeechEngine.buildIntent(
                        language = cfg.language,
                        preferOffline = preferOffline,
                        continuous = false,
                        autoPunctuation = cfg.autoPunctuation,
                        biasingStrings = cfg.parsedBiasingStrings()
                    )
                )
            }.onFailure {
                isListening = false
                currentOnError("Voice recognition is unavailable on this device")
            }
            return
        }

        runCatching { liveSession?.cancel() }
        val session = AndroidLiveSpeechEngine.LiveSession(
            context = ctx.applicationContext,
            language = cfg.language,
            preferOffline = preferOffline,
            continuous = !cfg.autoStopOnSilence,
            autoPunctuation = cfg.autoPunctuation,
            biasingStrings = cfg.parsedBiasingStrings(),
            useAudioPipe = false,
            onUpdate = { full, _ ->
                scope.launch(Dispatchers.Main) {
                    if (isListening && full.isNotBlank()) currentOnPartial(full)
                }
            },
            onRmsDb = { level ->
                scope.launch(Dispatchers.Main) {
                    if (isListening) rmsDb = level * 10f
                }
            },
            onFinalized = { finalText, _ ->
                scope.launch(Dispatchers.Main) {
                    isListening = false
                    rmsDb = 0f
                    liveSession = null
                    if (finalText.isNotBlank()) currentOnFinal(finalText)
                }
            },
            onError = { msg ->
                scope.launch(Dispatchers.Main) {
                    isListening = false
                    rmsDb = 0f
                    liveSession = null
                    currentOnError(msg)
                }
            }
        )
        liveSession = session
        isListening = true
        if (!session.start()) {
            liveSession = null
            isListening = false
            currentOnError("Unable to start voice recognition")
        }
    }

    fun startNativeOrFallback(ctx: Context) {
        scope.launch {
            val sttCfg = SpeechToTextSettings.current(ctx.applicationContext)
            if (sttCfg.engineMode == SpeechEngineMode.DEVICE) {
                startAndroidLiveSession(ctx, sttCfg)
                return@launch
            }
            val (hasLocalWhisper, hasCloudStt) = withContext(Dispatchers.IO) {
                (WhisperOnnxEngine.anyTierInstalled(ctx.applicationContext) != null) to
                    SpeechToTextEngine.isCloudSttConfigured(ctx.applicationContext)
            }
            val shouldUsePcmEngine = when (sttCfg.engineMode) {
                SpeechEngineMode.CLOUD -> {
                    if (!hasCloudStt) {
                        currentOnError("Configure a Cloud AI key in AI Settings to use Cloud STT")
                        return@launch
                    }
                    true
                }
                SpeechEngineMode.LOCAL -> hasLocalWhisper
                SpeechEngineMode.AUTO -> hasLocalWhisper || hasCloudStt
                SpeechEngineMode.DEVICE -> false
            }

            if (shouldUsePcmEngine) {
                startPcmCapture(ctx)
                return@launch
            }

            startAndroidLiveSession(ctx, sttCfg)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startNativeOrFallback(context)
        } else {
            currentOnError("Microphone permission is required for voice input")
        }
    }

    DisposableEffect(Unit) {
        onDispose { destroySession() }
    }

    fun stopActive() {
        if (activePcmMode) {
            stopPcmAndTranscribe(context)
        } else if (isListening) {
            isListening = false
            rmsDb = 0f
            liveSession?.stop()
        }
    }

    return VoiceInputController(
        isListening = isListening,
        rmsDb = rmsDb,
        isTranscribing = isTranscribing,
        toggleListening = {
            if (isTranscribing) {
                return@VoiceInputController
            }
            if (isListening) {
                stopActive()
            } else {
                val hasPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (hasPermission) {
                    startNativeOrFallback(context)
                } else {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        },
        stopListening = { stopActive() }
    )
}

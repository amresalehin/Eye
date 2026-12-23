package com.amresalehin.emregallery.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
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
import com.amresalehin.emregallery.speech.SpeechEngineMode
import com.amresalehin.emregallery.speech.SpeechLanguage
import com.amresalehin.emregallery.speech.SpeechToTextEngine
import com.amresalehin.emregallery.speech.SpeechToTextSettings
import com.amresalehin.emregallery.speech.WhisperOnnxEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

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
    SpeechRecognizer.ERROR_CLIENT -> null
    else -> "Voice input error ($errorCode)"
}

/**
 * Unified multilingual voice input controller used across Ask Emre, Emre Assist Overlay,
 * Gallery Search, and the Visual Knowledge Graph.
 *
 * Routes automatically based on [SpeechToTextSettings]:
 * - **Local Whisper ONNX** (99+ languages, 100% offline) when installed in `LOCAL` or `AUTO` mode
 * - **Cloud STT** (OpenAI/Groq Whisper or Google Gemini native audio) in `CLOUD` or `AUTO` mode
 * - **Multilingual Android SpeechRecognizer** (preferring on-device recognizer on API 31+ in `LOCAL` mode)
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
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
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

    fun buildRecognizerIntent(language: SpeechLanguage, preferOffline: Boolean): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            val tag = language.bcp47Tag.ifBlank { Locale.getDefault().toLanguageTag() }
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, tag)
            if (preferOffline) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

    fun destroyRecognizer() {
        interimJob?.cancel()
        interimJob = null
        transcribeJob?.cancel()
        transcribeJob = null
        if (activePcmMode) {
            pcmRecorder.cancel()
            activePcmMode = false
        }
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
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
        isTranscribing = true
        transcribeJob?.cancel()
        transcribeJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                val pcm = pcmRecorder.stopAndGetPcm16k()
                SpeechToTextEngine.transcribePcm16k(ctx.applicationContext, pcm)
            }
            isTranscribing = false
            if (result.text.isNotBlank()) {
                currentOnFinal(result.text)
            } else {
                currentOnError(result.error ?: "Didn't catch that — try speaking again")
            }
        }
    }

    fun startPcmCapture(ctx: Context): Boolean {
        val autoStop = SpeechToTextSettings.current(ctx.applicationContext).autoStopOnSilence
        val started = pcmRecorder.start(
            onRmsDb = { db ->
                scope.launch(Dispatchers.Main) {
                    if (activePcmMode) rmsDb = db
                }
            },
            autoStopOnSilence = autoStop,
            onAutoStop = {
                scope.launch(Dispatchers.Main) {
                    if (activePcmMode) stopPcmAndTranscribe(ctx)
                }
            }
        )
        if (started) {
            activePcmMode = true
            isListening = true
            // Live interim word preview when Local Whisper ONNX is active (zero cloud cost)
            val cfg = SpeechToTextSettings.current(ctx.applicationContext)
            val installedTier = WhisperOnnxEngine.anyTierInstalled(ctx.applicationContext)
            if (installedTier != null && cfg.engineMode != SpeechEngineMode.CLOUD) {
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
        currentOnError("Unable to access microphone")
        return false
    }

    fun startNativeOrFallback(ctx: Context) {
        scope.launch {
            val sttCfg = SpeechToTextSettings.current(ctx.applicationContext)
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
        }

        if (shouldUsePcmEngine) {
            startPcmCapture(ctx)
            return@launch
        }

        val preferOffline = sttCfg.engineMode == SpeechEngineMode.LOCAL
        val useOnDeviceRecognizer = preferOffline &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)

        if (!useOnDeviceRecognizer && !SpeechRecognizer.isRecognitionAvailable(ctx)) {
            runCatching {
                isListening = true
                fallbackLauncher.launch(buildRecognizerIntent(sttCfg.language, preferOffline))
            }.onFailure {
                isListening = false
                currentOnError("Voice recognition is unavailable on this device")
            }
            return@launch
        }

        // Recreate recognizer so on-device vs standard mode matches current settings
        runCatching { recognizer?.destroy() }
        val sr = (if (useOnDeviceRecognizer && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        } else {
            SpeechRecognizer.createSpeechRecognizer(ctx)
        }).also { created ->
            created.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { isListening = true }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) { rmsDb = rmsdB.coerceAtLeast(0f) }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    isListening = false
                    rmsDb = 0f
                }
                override fun onError(error: Int) {
                    isListening = false
                    rmsDb = 0f
                    speechErrorMessage(error)?.let(currentOnError)
                }
                override fun onResults(results: Bundle?) {
                    isListening = false
                    rmsDb = 0f
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                    if (!text.isNullOrEmpty()) currentOnFinal(text)
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                    if (!partial.isNullOrEmpty()) currentOnPartial(partial)
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            recognizer = created
        }

        runCatching {
            isListening = true
            sr.startListening(buildRecognizerIntent(sttCfg.language, preferOffline))
        }.onFailure {
            isListening = false
            rmsDb = 0f
            currentOnError("Unable to start voice recognition")
        }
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
        onDispose { destroyRecognizer() }
    }

    fun stopActive() {
        if (activePcmMode) {
            stopPcmAndTranscribe(context)
        } else if (isListening) {
            runCatching { recognizer?.stopListening() }
            isListening = false
            rmsDb = 0f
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

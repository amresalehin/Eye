package com.amresalehin.emregallery.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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
    val stopListening: () -> Unit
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

@Composable
fun rememberVoiceInputController(
    onPartialResult: (String) -> Unit,
    onFinalResult: (String) -> Unit,
    onError: (String) -> Unit
): VoiceInputController {
    val context = LocalContext.current
    val currentOnPartial by rememberUpdatedState(onPartialResult)
    val currentOnFinal by rememberUpdatedState(onFinalResult)
    val currentOnError by rememberUpdatedState(onError)

    var isListening by remember { mutableStateOf(false) }
    var rmsDb by remember { mutableFloatStateOf(0f) }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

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

    fun buildRecognizerIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    }

    fun destroyRecognizer() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
        isListening = false
        rmsDb = 0f
    }

    fun startNativeOrFallback(ctx: Context) {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            runCatching {
                isListening = true
                fallbackLauncher.launch(buildRecognizerIntent())
            }.onFailure {
                isListening = false
                currentOnError("Voice recognition is unavailable on this device")
            }
            return
        }

        val sr = recognizer ?: SpeechRecognizer.createSpeechRecognizer(ctx).also { created ->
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
            sr.startListening(buildRecognizerIntent())
        }.onFailure {
            isListening = false
            rmsDb = 0f
            currentOnError("Unable to start voice recognition")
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

    return VoiceInputController(
        isListening = isListening,
        rmsDb = rmsDb,
        toggleListening = {
            if (isListening) {
                runCatching { recognizer?.stopListening() }
                isListening = false
                rmsDb = 0f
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
        stopListening = {
            if (isListening) {
                runCatching { recognizer?.stopListening() }
                isListening = false
                rmsDb = 0f
            }
        }
    )
}

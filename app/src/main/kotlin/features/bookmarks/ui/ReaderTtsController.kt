package com.amresalehin.emre.bookmarks

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.util.Locale

@Stable
internal class ReaderTtsState(private val context: Context) {
    var isSpeaking by mutableStateOf(false)
        private set
    var speechRate by mutableFloatStateOf(1.0f)
        private set
    private var ttsEngine: TextToSpeech? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun cycleSpeechRate() {
        speechRate = when {
            speechRate < 1.15f -> 1.25f
            speechRate < 1.4f -> 1.5f
            speechRate < 1.8f -> 2.0f
            else -> 1.0f
        }
        ttsEngine?.setSpeechRate(speechRate)
        Toast.makeText(context, "Speed ${speechRate}x", Toast.LENGTH_SHORT).show()
    }

    fun toggleSpeak(title: String, bodyMarkdown: String) {
        if (isSpeaking) {
            stop()
            return
        }
        val plain = stripMarkdownForSpeech("$title. $bodyMarkdown")
        if (plain.isBlank()) {
            Toast.makeText(context, "Nothing to read aloud", Toast.LENGTH_SHORT).show()
            return
        }
        val existing = ttsEngine
        if (existing != null) {
            speakChunks(existing, plain)
        } else {
            lateinit var created: TextToSpeech
            created = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    created.language = Locale.getDefault()
                    mainHandler.post { ttsEngine = created }
                    speakChunks(created, plain)
                } else {
                    mainHandler.post {
                        Toast.makeText(context, "Text-to-Speech unavailable on this device", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun stop() {
        try {
            ttsEngine?.stop()
        } catch (_: Throwable) {
            // Ignore TTS stop failures
        }
        isSpeaking = false
    }

    fun dispose() {
        try {
            ttsEngine?.stop()
            ttsEngine?.shutdown()
        } catch (_: Throwable) {
            // Ignore TTS shutdown failures
        }
        ttsEngine = null
        isSpeaking = false
    }

    private fun speakChunks(engine: TextToSpeech, plain: String) {
        val chunks = splitSpeechIntoChunks(plain)
        val lastUtteranceId = "emre_tts_${chunks.lastIndex}"
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                if (utteranceId == lastUtteranceId) {
                    mainHandler.post { isSpeaking = false }
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                mainHandler.post { isSpeaking = false }
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                mainHandler.post { isSpeaking = false }
            }
        })
        engine.setSpeechRate(speechRate)
        engine.stop()
        chunks.forEachIndexed { idx, chunk ->
            val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(chunk, mode, null, "emre_tts_$idx")
        }
        mainHandler.post { isSpeaking = true }
    }
}

@Composable
internal fun rememberReaderTtsState(context: Context, key: Any): ReaderTtsState {
    return remember(key) { ReaderTtsState(context) }
}

internal fun splitSpeechIntoChunks(text: String, maxLen: Int = 3200): List<String> {
    if (text.length <= maxLen) return listOf(text)
    val out = ArrayList<String>()
    var start = 0
    while (start < text.length) {
        val end = (start + maxLen).coerceAtMost(text.length)
        if (end == text.length) {
            out.add(text.substring(start).trim())
            break
        }
        val window = text.substring(start, end)
        val sentenceBreak = maxOf(
            window.lastIndexOf(". "),
            window.lastIndexOf("! "),
            window.lastIndexOf("? "),
            window.lastIndexOf('\n')
        )
        val splitAt = when {
            sentenceBreak >= maxLen / 2 -> start + sentenceBreak + 1
            window.lastIndexOf(' ') >= maxLen / 2 -> start + window.lastIndexOf(' ') + 1
            else -> end
        }
        val chunk = text.substring(start, splitAt).trim()
        if (chunk.isNotEmpty()) out.add(chunk)
        start = splitAt
    }
    return out
}

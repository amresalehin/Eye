package com.amresalehin.emregallery.intelligence.speech

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

enum class AndroidLanguagePackStatus(val label: String) {
    INSTALLED("Installed"),
    PENDING("Pending"),
    DOWNLOADABLE("Downloadable"),
    ONLINE_ONLY("Online"),
    UNAVAILABLE("Unavailable")
}

data class AndroidSpeechSupportInfo(
    val onDeviceAvailable: Boolean,
    val anyRecognitionAvailable: Boolean,
    val status: AndroidLanguagePackStatus,
    val targetTag: String,
    val installedLocales: List<String> = emptyList(),
    val supportedLocales: List<String> = emptyList()
)

/**
 * Wrapper around Android's built-in on-device [SpeechRecognizer] (Gboard / Speech Services by Google),
 * unlocking modern API 31–34+ capabilities:
 * - On-device recognition (`createOnDeviceSpeechRecognizer`)
 * - Continuous segmented sessions (`EXTRA_SEGMENTED_SESSION`) with flush-on-stop
 * - Automatic punctuation & formatting (`EXTRA_ENABLE_FORMATTING`)
 * - Custom vocabulary contextual biasing (`EXTRA_BIASING_STRINGS`)
 * - Automatic language detection & switching (`EXTRA_ENABLE_LANGUAGE_DETECTION` / `SWITCH`)
 * - Simultaneous PCM piping via `ParcelFileDescriptor` (`EXTRA_AUDIO_SOURCE`) for live captions
 *   alongside WAV recording and offline file transcription
 * - Offline language pack status inspection & download (`checkRecognitionSupport` / `triggerModelDownload`)
 */
object AndroidLiveSpeechEngine {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val callbackExecutor by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "EmreAndroidSpeechCb").apply { isDaemon = true }
        }
    }

    @Suppress("DEPRECATION")
    fun isOnDeviceAvailable(context: Context): Boolean {
        val appCtx = context.applicationContext
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appCtx) }.getOrDefault(false)
    }

    fun isAnyRecognitionAvailable(context: Context): Boolean {
        val appCtx = context.applicationContext
        return isOnDeviceAvailable(appCtx) ||
            runCatching { SpeechRecognizer.isRecognitionAvailable(appCtx) }.getOrDefault(false)
    }

    /**
     * Whether Android's built-in on-device recognizer can accept piped PCM audio (`EXTRA_AUDIO_SOURCE`).
     */
    fun supportsAudioSourcePipe(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isOnDeviceAvailable(context)

    fun resolveBcp47Tag(language: SpeechLanguage): String =
        language.bcp47Tag.ifBlank { Locale.getDefault().toLanguageTag().ifBlank { "en-US" } }

    fun buildIntent(
        language: SpeechLanguage,
        preferOffline: Boolean,
        continuous: Boolean,
        autoPunctuation: Boolean,
        biasingStrings: List<String>,
        audioSourceFd: ParcelFileDescriptor? = null,
        sampleRateHz: Int = WhisperOnnxEngine.SAMPLE_RATE
    ): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        val tag = resolveBcp47Tag(language)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, tag)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        if (preferOffline) {
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (autoPunctuation) {
                putExtra(
                    RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                    RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY
                )
            }
            val cleanedBias = biasingStrings
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(100)
            if (cleanedBias.isNotEmpty()) {
                putStringArrayListExtra(
                    RecognizerIntent.EXTRA_BIASING_STRINGS,
                    ArrayList(cleanedBias)
                )
            }
            if (audioSourceFd != null) {
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, audioSourceFd)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(
                    RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, sampleRateHz)
                if (continuous) {
                    putExtra(
                        RecognizerIntent.EXTRA_SEGMENTED_SESSION,
                        RecognizerIntent.EXTRA_AUDIO_SOURCE
                    )
                }
            } else if (continuous) {
                putExtra(
                    RecognizerIntent.EXTRA_SEGMENTED_SESSION,
                    RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS
                )
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 60_000)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 10_000)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && language == SpeechLanguage.AUTO) {
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
            putExtra(
                RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,
                RecognizerIntent.LANGUAGE_SWITCH_BALANCED
            )
        }
    }

    /**
     * Checks offline language pack status for [language] using API 33+ `checkRecognitionSupport`.
     */
    suspend fun checkOfflineLanguageSupport(
        context: Context,
        language: SpeechLanguage
    ): AndroidSpeechSupportInfo {
        val appCtx = context.applicationContext
        val onDevice = isOnDeviceAvailable(appCtx)
        val anyAvail = isAnyRecognitionAvailable(appCtx)
        val targetTag = resolveBcp47Tag(language)
        if (!onDevice || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return AndroidSpeechSupportInfo(
                onDeviceAvailable = onDevice,
                anyRecognitionAvailable = anyAvail,
                status = if (onDevice) AndroidLanguagePackStatus.INSTALLED
                else if (anyAvail) AndroidLanguagePackStatus.ONLINE_ONLY
                else AndroidLanguagePackStatus.UNAVAILABLE,
                targetTag = targetTag
            )
        }

        return withTimeoutOrNull(5_000L) {
            suspendCancellableCoroutine { cont ->
                mainHandler.post {
                    @Suppress("DEPRECATION")
                    val sr = runCatching {
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(appCtx)
                    }.getOrNull()
                    if (sr == null) {
                        cont.safeResume(
                            AndroidSpeechSupportInfo(
                                onDeviceAvailable = false,
                                anyRecognitionAvailable = anyAvail,
                                status = if (anyAvail) AndroidLanguagePackStatus.ONLINE_ONLY else AndroidLanguagePackStatus.UNAVAILABLE,
                                targetTag = targetTag
                            )
                        )
                        return@post
                    }
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, targetTag)
                    }
                    cont.invokeOnCancellation {
                        mainHandler.post { runCatching { sr.destroy() } }
                    }
                    runCatching {
                        sr.checkRecognitionSupport(
                            intent,
                            callbackExecutor,
                            object : RecognitionSupportCallback {
                                override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                                    mainHandler.post { runCatching { sr.destroy() } }
                                    val installed = recognitionSupport.installedOnDeviceLanguages
                                    val pending = recognitionSupport.pendingOnDeviceLanguages
                                    val supported = recognitionSupport.supportedOnDeviceLanguages
                                    val online = recognitionSupport.onlineLanguages
                                    val status = when {
                                        matchesLocale(installed, targetTag) -> AndroidLanguagePackStatus.INSTALLED
                                        matchesLocale(pending, targetTag) -> AndroidLanguagePackStatus.PENDING
                                        matchesLocale(supported, targetTag) -> AndroidLanguagePackStatus.DOWNLOADABLE
                                        matchesLocale(online, targetTag) -> AndroidLanguagePackStatus.ONLINE_ONLY
                                        else -> AndroidLanguagePackStatus.UNAVAILABLE
                                    }
                                    cont.safeResume(
                                        AndroidSpeechSupportInfo(
                                            onDeviceAvailable = true,
                                            anyRecognitionAvailable = true,
                                            status = status,
                                            targetTag = targetTag,
                                            installedLocales = installed,
                                            supportedLocales = supported
                                        )
                                    )
                                }

                                override fun onError(error: Int) {
                                    mainHandler.post { runCatching { sr.destroy() } }
                                    cont.safeResume(
                                        AndroidSpeechSupportInfo(
                                            onDeviceAvailable = true,
                                            anyRecognitionAvailable = anyAvail,
                                            status = AndroidLanguagePackStatus.UNAVAILABLE,
                                            targetTag = targetTag
                                        )
                                    )
                                }
                            }
                        )
                    }.onFailure {
                        mainHandler.post { runCatching { sr.destroy() } }
                        cont.safeResume(
                            AndroidSpeechSupportInfo(
                                onDeviceAvailable = true,
                                anyRecognitionAvailable = anyAvail,
                                status = AndroidLanguagePackStatus.UNAVAILABLE,
                                targetTag = targetTag
                            )
                        )
                    }
                }
            }
        } ?: AndroidSpeechSupportInfo(
            onDeviceAvailable = onDevice,
            anyRecognitionAvailable = anyAvail,
            status = AndroidLanguagePackStatus.UNAVAILABLE,
            targetTag = targetTag
        )
    }

    /**
     * Triggers an offline speech language pack download via Android's built-in recognizer (API 33+).
     */
    suspend fun triggerLanguagePackDownload(
        context: Context,
        language: SpeechLanguage,
        onProgress: (Int) -> Unit = {}
    ): Result<String> {
        val appCtx = context.applicationContext
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !isOnDeviceAvailable(appCtx)) {
            return Result.failure(IllegalStateException("On-device speech packs require Android 13+"))
        }
        val tag = resolveBcp47Tag(language)
        return suspendCancellableCoroutine { cont ->
            mainHandler.post {
                @Suppress("DEPRECATION")
                val sr = runCatching {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(appCtx)
                }.getOrNull()
                if (sr == null) {
                    cont.safeResume(Result.failure(IllegalStateException("On-device recognizer unavailable")))
                    return@post
                }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
                }
                cont.invokeOnCancellation {
                    mainHandler.post { runCatching { sr.destroy() } }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    runCatching {
                        sr.triggerModelDownload(
                            intent,
                            callbackExecutor,
                            object : ModelDownloadListener {
                                override fun onProgress(completedPercent: Int) {
                                    onProgress(completedPercent.coerceIn(0, 100))
                                }

                                override fun onSuccess() {
                                    mainHandler.post { runCatching { sr.destroy() } }
                                    onProgress(100)
                                    cont.safeResume(Result.success("Offline pack ready ($tag)"))
                                }

                                override fun onScheduled() {
                                    mainHandler.post { runCatching { sr.destroy() } }
                                    cont.safeResume(Result.success("Download scheduled ($tag)"))
                                }

                                override fun onError(error: Int) {
                                    mainHandler.post { runCatching { sr.destroy() } }
                                    cont.safeResume(Result.failure(IllegalStateException("Download error ($error)")))
                                }
                            }
                        )
                    }.onFailure { err ->
                        mainHandler.post { runCatching { sr.destroy() } }
                        cont.safeResume(Result.failure(err))
                    }
                } else {
                    runCatching {
                        sr.triggerModelDownload(intent)
                        mainHandler.post { runCatching { sr.destroy() } }
                        cont.safeResume(Result.success("Download requested ($tag)"))
                    }.onFailure { err ->
                        mainHandler.post { runCatching { sr.destroy() } }
                        cont.safeResume(Result.failure(err))
                    }
                }
            }
        }
    }

    /**
     * Transcribes 16 kHz mono float PCM offline using Android 13+'s built-in on-device recognizer
     * via `ParcelFileDescriptor` + `EXTRA_AUDIO_SOURCE`.
     */
    suspend fun transcribePcm16k(
        context: Context,
        pcm16k: FloatArray,
        language: SpeechLanguage,
        autoPunctuation: Boolean = true,
        biasingStrings: List<String> = emptyList()
    ): SpeechTranscriptResult {
        val appCtx = context.applicationContext
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !isOnDeviceAvailable(appCtx)) {
            return SpeechTranscriptResult(
                text = "",
                engineUsed = "Android On-Device",
                error = "On-device audio transcription requires Android 13+"
            )
        }
        if (pcm16k.isEmpty()) {
            return SpeechTranscriptResult("", "Android On-Device", "No speech detected")
        }

        val durationMs = ((pcm16k.size.toLong() * 1000L) / WhisperOnnxEngine.SAMPLE_RATE).coerceAtLeast(1_000L)
        val timeoutMs = (durationMs * 2L + 20_000L).coerceIn(25_000L, 180_000L)

        val result = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<SpeechTranscriptResult> { cont ->
                val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
                if (pipe == null) {
                    cont.safeResume(SpeechTranscriptResult("", "Android On-Device", "Failed to open audio pipe"))
                    return@suspendCancellableCoroutine
                }
                val readFd = pipe[0]
                val writeFd = pipe[1]
                val segments = mutableListOf<String>()
                var latestPartial = ""
                var recognizerRef: SpeechRecognizer? = null

                fun finish(errorMsg: String? = null) {
                    val combined = mergeTranscriptSegments(segments, latestPartial)
                    mainHandler.post {
                        runCatching { recognizerRef?.destroy() }
                        recognizerRef = null
                    }
                    runCatching { readFd.close() }
                    runCatching { writeFd.close() }
                    if (combined.isNotBlank()) {
                        cont.safeResume(SpeechTranscriptResult(combined, "Android On-Device"))
                    } else {
                        cont.safeResume(
                            SpeechTranscriptResult(
                                text = "",
                                engineUsed = "Android On-Device",
                                error = errorMsg ?: "No speech detected"
                            )
                        )
                    }
                }

                cont.invokeOnCancellation {
                    mainHandler.post {
                        runCatching { recognizerRef?.cancel() }
                        runCatching { recognizerRef?.destroy() }
                        recognizerRef = null
                    }
                    runCatching { readFd.close() }
                    runCatching { writeFd.close() }
                }

                mainHandler.post {
                    @Suppress("DEPRECATION")
                    val sr = runCatching {
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(appCtx)
                    }.getOrNull()
                    if (sr == null) {
                        finish("On-device recognizer unavailable")
                        return@post
                    }
                    recognizerRef = sr
                    sr.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) = Unit
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() = Unit

                        override fun onPartialResults(partialResults: Bundle?) {
                            val partial = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                            if (!partial.isNullOrEmpty()) latestPartial = partial
                        }

                        override fun onSegmentResults(segmentResults: Bundle) {
                            val seg = segmentResults
                                .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                            if (!seg.isNullOrEmpty()) {
                                segments.add(seg)
                                latestPartial = ""
                            }
                        }

                        override fun onEndOfSegmentedSession() {
                            finish()
                        }

                        override fun onResults(results: Bundle?) {
                            val text = results
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                            if (!text.isNullOrEmpty()) {
                                segments.add(text)
                                latestPartial = ""
                            }
                            finish()
                        }

                        override fun onError(error: Int) {
                            val msg = when (error) {
                                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                                    "Offline language pack not downloaded"
                                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
                                    "Language not supported on-device"
                                SpeechRecognizer.ERROR_NO_MATCH -> "No speech detected"
                                else -> "On-device speech error ($error)"
                            }
                            finish(msg)
                        }

                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })

                    val intent = buildIntent(
                        language = language,
                        preferOffline = true,
                        continuous = true,
                        autoPunctuation = autoPunctuation,
                        biasingStrings = biasingStrings,
                        audioSourceFd = readFd,
                        sampleRateHz = WhisperOnnxEngine.SAMPLE_RATE
                    )
                    runCatching {
                        sr.startListening(intent)
                    }.onFailure { err ->
                        finish(err.message ?: "Unable to start on-device recognizer")
                        return@post
                    }

                    // Stream PCM16LE bytes into writeFd on background thread, then close to signal EOF
                    Thread({
                        try {
                            ParcelFileDescriptor.AutoCloseOutputStream(writeFd).use { out ->
                                val chunkSamples = 1600 // 100 ms chunks
                                val bb = ByteBuffer.allocate(chunkSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
                                var idx = 0
                                while (idx < pcm16k.size && cont.isActive) {
                                    bb.clear()
                                    val end = minOf(pcm16k.size, idx + chunkSamples)
                                    for (i in idx until end) {
                                        val s = (pcm16k[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                                        bb.putShort(s)
                                    }
                                    out.write(bb.array(), 0, (end - idx) * 2)
                                    idx = end
                                }
                                out.flush()
                            }
                        } catch (_: Throwable) {
                            runCatching { writeFd.close() }
                        }
                    }, "EmrePcmPipeWriter").start()
                }
            }
        }

        return result ?: SpeechTranscriptResult("", "Android On-Device", "On-device transcription timed out")
    }

    /**
     * Continuous, low-latency live transcription session backed by Android's built-in [SpeechRecognizer].
     *
     * Supports both:
     * - **Direct microphone capture** (all Android versions, auto-restarting across pauses when continuous)
     * - **External PCM pipe capture** (API 33+ via `ParcelFileDescriptor` + `EXTRA_AUDIO_SOURCE`) so callers
     *   can record WAV audio via `AudioRecord` while simultaneously streaming live words.
     */
    class LiveSession(
        context: Context,
        private val language: SpeechLanguage,
        private val preferOffline: Boolean,
        private val continuous: Boolean,
        private val autoPunctuation: Boolean,
        private val biasingStrings: List<String>,
        private val useAudioPipe: Boolean,
        private val onUpdate: (fullText: String, interimText: String) -> Unit,
        private val onRmsDb: (Float) -> Unit = {},
        private val onLanguageDetected: (String) -> Unit = {},
        private val onFinalized: (fullText: String, engineLabel: String) -> Unit = { _, _ -> },
        private val onError: (String) -> Unit = {}
    ) {
        private val appCtx = context.applicationContext
        private val active = AtomicBoolean(false)
        private val stopping = AtomicBoolean(false)
        private val committedSegments = mutableListOf<String>()
        private var currentPartial: String = ""
        private var recognizer: SpeechRecognizer? = null
        private var readFd: ParcelFileDescriptor? = null
        private var writeStream: OutputStream? = null
        private val pipeLock = Any()
        private var usingOnDevice: Boolean = false

        val engineLabel: String
            get() = if (usingOnDevice) "Android On-Device" else "Android Speech"

        fun start(): Boolean {
            if (!active.compareAndSet(false, true)) return false
            stopping.set(false)
            synchronized(committedSegments) {
                committedSegments.clear()
                currentPartial = ""
            }

            if (useAudioPipe && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
                if (pipe == null) {
                    active.set(false)
                    return false
                }
                synchronized(pipeLock) {
                    readFd = pipe[0]
                    writeStream = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
                }
            }

            mainHandler.post { startRecognizerOnMain() }
            return true
        }

        /**
         * Feeds raw 16 kHz mono 16-bit little-endian PCM bytes into the recognizer pipe (API 33+ pipe mode).
         */
        fun writePcm16kBytes(bytes: ByteArray, length: Int) {
            if (!active.get() || length <= 0) return
            synchronized(pipeLock) {
                val out = writeStream ?: return
                runCatching { out.write(bytes, 0, length) }
                    .onFailure {
                        runCatching { out.close() }
                        writeStream = null
                    }
            }
        }

        fun currentTranscript(): String = synchronized(committedSegments) {
            mergeTranscriptSegments(committedSegments, currentPartial)
        }

        /**
         * Gracefully stops listening, flushes any in-flight partial text, and delivers the final transcript.
         */
        fun stop(): String {
            val wasActive = active.getAndSet(false)
            stopping.set(true)
            closeWritePipe()
            val snapshot = currentTranscript()
            if (wasActive) {
                mainHandler.post {
                    runCatching { recognizer?.stopListening() }
                    // Give the engine a brief moment to emit trailing final segment, then clean up
                    mainHandler.postDelayed({
                        val finalText = currentTranscript().ifBlank { snapshot }
                        cleanupOnMain()
                        onFinalized(finalText, engineLabel)
                    }, 220L)
                }
            } else {
                mainHandler.post { cleanupOnMain() }
            }
            return snapshot
        }

        fun cancel() {
            active.set(false)
            stopping.set(true)
            closeWritePipe()
            mainHandler.post { cleanupOnMain() }
        }

        private fun closeWritePipe() {
            synchronized(pipeLock) {
                runCatching { writeStream?.flush() }
                runCatching { writeStream?.close() }
                writeStream = null
            }
        }

        private fun cleanupOnMain() {
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
            recognizer = null
            synchronized(pipeLock) {
                runCatching { readFd?.close() }
                readFd = null
                runCatching { writeStream?.close() }
                writeStream = null
            }
            onRmsDb(0f)
        }

        @Suppress("DEPRECATION")
        private fun startRecognizerOnMain() {
            if (!active.get()) {
                cleanupOnMain()
                return
            }
            runCatching { recognizer?.destroy() }
            recognizer = null

            val canOnDevice = isOnDeviceAvailable(appCtx)
            usingOnDevice = canOnDevice && (preferOffline || useAudioPipe)
            val sr = runCatching {
                if (usingOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(appCtx)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(appCtx)
                }
            }.getOrNull()

            if (sr == null) {
                active.set(false)
                cleanupOnMain()
                onError("Android speech recognizer unavailable")
                return
            }

            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) {
                    if (!useAudioPipe) {
                        onRmsDb(((rmsdB.coerceIn(-2f, 12f) + 2f) / 14f).coerceIn(0f, 1f))
                    }
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    if (!continuous && !useAudioPipe) {
                        onRmsDb(0f)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        val full = synchronized(committedSegments) {
                            currentPartial = partial
                            mergeTranscriptSegments(committedSegments, currentPartial)
                        }
                        onUpdate(full, partial)
                    }
                }

                override fun onSegmentResults(segmentResults: Bundle) {
                    val seg = segmentResults
                        .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (seg.isNotEmpty()) {
                        val full = synchronized(committedSegments) {
                            committedSegments.add(seg)
                            currentPartial = ""
                            mergeTranscriptSegments(committedSegments, "")
                        }
                        onUpdate(full, "")
                    }
                }

                override fun onEndOfSegmentedSession() {
                    if (active.get() && continuous && !useAudioPipe) {
                        mainHandler.postDelayed({ startRecognizerOnMain() }, 120L)
                    } else if (!stopping.get()) {
                        val finalText = currentTranscript()
                        active.set(false)
                        cleanupOnMain()
                        onFinalized(finalText, engineLabel)
                    }
                }

                override fun onLanguageDetection(results: Bundle) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val detected = results.getString(SpeechRecognizer.DETECTED_LANGUAGE)?.trim().orEmpty()
                        if (detected.isNotEmpty()) {
                            onLanguageDetected(detected)
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    val full = synchronized(committedSegments) {
                        if (text.isNotEmpty()) {
                            committedSegments.add(text)
                            currentPartial = ""
                        } else if (currentPartial.isNotEmpty()) {
                            committedSegments.add(currentPartial)
                            currentPartial = ""
                        }
                        mergeTranscriptSegments(committedSegments, "")
                    }
                    if (full.isNotEmpty()) {
                        onUpdate(full, "")
                    }
                    if (active.get() && continuous && !useAudioPipe) {
                        mainHandler.postDelayed({ startRecognizerOnMain() }, 120L)
                    } else if (!stopping.get()) {
                        active.set(false)
                        cleanupOnMain()
                        onFinalized(full, engineLabel)
                    }
                }

                override fun onError(error: Int) {
                    if (stopping.get()) return
                    // In continuous mic mode, silently restart on pause/timeout errors
                    if (active.get() && continuous && !useAudioPipe &&
                        (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                    ) {
                        mainHandler.postDelayed({ startRecognizerOnMain() }, 150L)
                        return
                    }
                    val partialSoFar = currentTranscript()
                    active.set(false)
                    cleanupOnMain()
                    if (partialSoFar.isNotBlank() &&
                        (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                    ) {
                        onFinalized(partialSoFar, engineLabel)
                        return
                    }
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that — try speaking again"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required"
                        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            "Speech recognition network error"
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy"
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                            "Offline language pack not downloaded — download in Speech Settings"
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
                            "Selected language is not supported by Android speech"
                        SpeechRecognizer.ERROR_CLIENT -> null
                        else -> "Voice input error ($error)"
                    }
                    if (msg != null) onError(msg)
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val fd = synchronized(pipeLock) { readFd }
            val intent = buildIntent(
                language = language,
                preferOffline = preferOffline,
                continuous = continuous,
                autoPunctuation = autoPunctuation,
                biasingStrings = biasingStrings,
                audioSourceFd = fd,
                sampleRateHz = WhisperOnnxEngine.SAMPLE_RATE
            )
            runCatching {
                sr.startListening(intent)
            }.onFailure {
                active.set(false)
                cleanupOnMain()
                onError("Unable to start Android speech recognition")
            }
        }
    }

    internal fun mergeTranscriptSegments(segments: List<String>, partial: String): String {
        val parts = ArrayList<String>(segments.size + 1)
        segments.forEach { seg ->
            val trimmed = seg.trim()
            if (trimmed.isNotEmpty()) parts.add(trimmed)
        }
        val cleanPartial = partial.trim()
        if (cleanPartial.isNotEmpty()) {
            val last = parts.lastOrNull()
            if (last == null || !last.equals(cleanPartial, ignoreCase = true)) {
                parts.add(cleanPartial)
            }
        }
        return parts.joinToString(" ").trim()
    }

    internal fun matchesLocale(locales: List<String>, targetTag: String): Boolean {
        val normTarget = targetTag.replace('_', '-').lowercase(Locale.ROOT)
        val targetLang = normTarget.substringBefore('-')
        return locales.any { candidate ->
            val norm = candidate.replace('_', '-').lowercase(Locale.ROOT)
            norm == normTarget || norm.substringBefore('-') == targetLang
        }
    }

    private fun <T> CancellableContinuation<T>.safeResume(value: T) {
        if (isActive) resume(value)
    }
}

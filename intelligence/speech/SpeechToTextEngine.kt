package com.amresalehin.emregallery.intelligence.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Base64
import com.amresalehin.emregallery.core.preferences.AiConfig
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.log10
import kotlin.math.sqrt

data class SpeechTranscriptResult(
    val text: String,
    val engineUsed: String,
    val error: String? = null
)

/**
 * Unified multilingual Speech-to-Text engine supporting:
 * 1. **On-device Multilingual Whisper ONNX** (`WhisperOnnxEngine`) — 99+ languages, 100% offline
 * 2. **Cloud STT** — OpenAI / Groq / self-hosted Whisper (`/audio/transcriptions`) AND
 *    Google Gemini native audio (`inlineData` `audio/wav`) reusing your configured AI provider
 * 3. **Live 16 kHz Mono PCM Mic Recorder** (`LivePcmRecorder`) with real-time RMS dB metering
 */
object SpeechToTextEngine {

    val SUPPORTED_AUDIO_EXTENSIONS: Set<String> = setOf(
        "mp3", "m4a", "wav", "ogg", "opus", "flac", "aac", "amr", "3gp"
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    suspend fun isCloudSttConfigured(context: Context): Boolean = resolveCloudConfig(context) != null

    private suspend fun resolveCloudConfig(context: Context): AiConfig? {
        val sttCfg = SpeechToTextSettings.current(context)
        if (sttCfg.cloudEndpointOverride.isNotBlank() && sttCfg.cloudApiKeyOverride.isNotBlank()) {
            return AiConfig(
                enabled = true,
                baseUrl = sttCfg.cloudEndpointOverride.trim(),
                apiKey = sttCfg.cloudApiKeyOverride.trim(),
                modelId = sttCfg.cloudModelOverride.trim()
            )
        }
        val remote = runCatching {
            AiPreferencesManager(context.applicationContext).currentConfigFor(AiFeatureSlot.SPEECH_TRANSCRIPTION)
        }.getOrNull() ?: return null
        if (!remote.enabled || remote.apiKey.isBlank() || remote.baseUrl.isBlank()) return null
        if (LocalVlmVisionAnalyzer.isOnDeviceEndpoint(remote.baseUrl)) return null
        return remote
    }

    /**
     * Transcribes live 16 kHz mono float PCM from [LivePcmRecorder] using the active
     * [SpeechEngineMode] (`AUTO`, `LOCAL`, `CLOUD`) and [SpeechLanguage].
     */
    suspend fun transcribePcm16k(
        context: Context,
        pcm16k: FloatArray,
        languageOverride: SpeechLanguage? = null,
        modeOverride: SpeechEngineMode? = null
    ): SpeechTranscriptResult = withContext(Dispatchers.IO) {
        val trimmed = trimSilence(pcm16k)
        if (trimmed.size < WhisperOnnxEngine.SAMPLE_RATE / 5) {
            return@withContext SpeechTranscriptResult("", "none", "No speech detected")
        }
        val appCtx = context.applicationContext
        val cfg = SpeechToTextSettings.current(appCtx)
        val lang = languageOverride ?: cfg.language
        val mode = modeOverride ?: cfg.engineMode

        // 0. Android Built-In On-Device Recognizer when DEVICE mode is selected
        if (mode == SpeechEngineMode.DEVICE) {
            return@withContext AndroidLiveSpeechEngine.transcribePcm16k(
                context = appCtx,
                pcm16k = trimmed,
                language = lang,
                autoPunctuation = cfg.autoPunctuation,
                biasingStrings = cfg.parsedBiasingStrings()
            )
        }

        // 1. Local Whisper ONNX when LOCAL or AUTO (if installed)
        if (mode == SpeechEngineMode.LOCAL || (mode == SpeechEngineMode.AUTO && WhisperOnnxEngine.anyTierInstalled(appCtx) != null)) {
            if (WhisperOnnxEngine.anyTierInstalled(appCtx) != null) {
                val localText = WhisperOnnxEngine.transcribePcm16k(
                    context = appCtx,
                    pcm16k = trimmed,
                    language = lang,
                    tier = cfg.whisperTier,
                    includeTimestamps = cfg.includeTimestamps && trimmed.size > WhisperOnnxEngine.SAMPLE_RATE * 12
                )
                if (localText.isNotBlank()) {
                    val activeTier = if (WhisperOnnxEngine.isInstalled(appCtx, cfg.whisperTier)) {
                        cfg.whisperTier
                    } else {
                        WhisperOnnxEngine.anyTierInstalled(appCtx) ?: cfg.whisperTier
                    }
                    return@withContext SpeechTranscriptResult(localText, activeTier.engineDisplayName)
                }
            }
            if (mode == SpeechEngineMode.LOCAL) {
                return@withContext SpeechTranscriptResult("", "Whisper Local", "Local Whisper model not installed or returned empty")
            }
        }

        // 2. Cloud STT (OpenAI / Groq Whisper or Gemini native audio)
        if (mode == SpeechEngineMode.CLOUD || mode == SpeechEngineMode.AUTO) {
            val cloudCfg = resolveCloudConfig(appCtx)
            if (cloudCfg != null) {
                val wavFile = File(appCtx.cacheDir, "stt_live_${System.nanoTime()}.wav")
                try {
                    writePcm16kToWav(trimmed, wavFile)
                    val res = transcribeFileWithCloud(
                        audioFile = wavFile,
                        config = cloudCfg,
                        language = lang,
                        includeTimestamps = cfg.includeTimestamps && trimmed.size > WhisperOnnxEngine.SAMPLE_RATE * 12
                    )
                    if (res.text.isNotBlank()) return@withContext res
                    if (mode == SpeechEngineMode.CLOUD) return@withContext res
                } finally {
                    runCatching { if (wavFile.exists()) wavFile.delete() }
                }
            } else if (mode == SpeechEngineMode.CLOUD) {
                return@withContext SpeechTranscriptResult("", "Cloud STT", "Configure an AI API key in Settings for Cloud STT")
            }
        }

        // 3. AUTO fallback to Android Built-In On-Device Recognizer (API 33+)
        if (mode == SpeechEngineMode.AUTO && AndroidLiveSpeechEngine.supportsAudioSourcePipe(appCtx)) {
            val deviceRes = AndroidLiveSpeechEngine.transcribePcm16k(
                context = appCtx,
                pcm16k = trimmed,
                language = lang,
                autoPunctuation = cfg.autoPunctuation,
                biasingStrings = cfg.parsedBiasingStrings()
            )
            if (deviceRes.text.isNotBlank()) return@withContext deviceRes
        }

        SpeechTranscriptResult("", "none", "No speech engine produced a transcript")
    }

    /**
     * Transcribes an audio or video file on disk into searchable, timestamped text for
     * `UnifiedKnowledgeIndexer`, `MediaKnowledgeStore`, and the Visual Knowledge Graph.
     */
    suspend fun transcribeAudioFile(
        context: Context,
        file: File,
        languageOverride: SpeechLanguage? = null
    ): SpeechTranscriptResult = withContext(Dispatchers.IO) {
        if (!file.exists() || !file.isFile) {
            return@withContext SpeechTranscriptResult("", "none", "File not found")
        }
        val appCtx = context.applicationContext
        val cfg = SpeechToTextSettings.current(appCtx)
        val lang = languageOverride ?: cfg.language
        val mode = cfg.engineMode

        // 0. Explicit Android Built-In On-Device mode (API 33+ EXTRA_AUDIO_SOURCE streaming)
        if (mode == SpeechEngineMode.DEVICE) {
            return@withContext transcribeAudioFileWithAndroidOnDevice(appCtx, file, lang, cfg)
        }

        // Prefer local Whisper ONNX if installed and allowed (streaming 4-min windows up to 3 hours)
        if (mode == SpeechEngineMode.LOCAL || (mode == SpeechEngineMode.AUTO && WhisperOnnxEngine.anyTierInstalled(appCtx) != null)) {
            if (WhisperOnnxEngine.anyTierInstalled(appCtx) != null) {
                val out = StringBuilder()
                val callerJob = coroutineContext[Job]
                WhisperOnnxEngine.decodeMediaInWindows(
                    file = file,
                    windowSeconds = 240,
                    maxDurationSeconds = 10_800
                ) { offsetSec, pcm ->
                    if (callerJob?.isActive == false) return@decodeMediaInWindows false
                    val piece = WhisperOnnxEngine.transcribePcm16k(
                        context = appCtx,
                        pcm16k = pcm,
                        language = lang,
                        tier = cfg.whisperTier,
                        includeTimestamps = cfg.includeTimestamps,
                        baseOffsetSeconds = offsetSec
                    )
                    if (callerJob?.isActive == false) return@decodeMediaInWindows false
                    if (piece.isNotBlank()) {
                        if (out.isNotEmpty()) out.append(if (cfg.includeTimestamps) "\n" else " ")
                        out.append(piece.trim())
                    }
                    true
                }
                currentCoroutineContext().ensureActive()
                val text = out.toString().trim()
                if (text.isNotBlank()) {
                    val activeTier = if (WhisperOnnxEngine.isInstalled(appCtx, cfg.whisperTier)) {
                        cfg.whisperTier
                    } else {
                        WhisperOnnxEngine.anyTierInstalled(appCtx) ?: cfg.whisperTier
                    }
                    return@withContext SpeechTranscriptResult(text, activeTier.engineDisplayName)
                }
            }
            if (mode == SpeechEngineMode.LOCAL) {
                return@withContext SpeechTranscriptResult("", "Whisper Local", "Install Whisper model in Indexing → Speech")
            }
        }

        // Cloud STT fallback or explicit CLOUD mode (direct upload <= 20 MB, or streaming 4-min windows up to 3 hours)
        val cloudCfg = resolveCloudConfig(appCtx)
        if (cloudCfg != null && (mode == SpeechEngineMode.CLOUD || mode == SpeechEngineMode.AUTO)) {
            val ext = file.extension.lowercase()
            if (ext in setOf("mp3", "m4a", "wav", "ogg", "flac", "webm") && file.length() <= 20L * 1024L * 1024L &&
                !cloudCfg.baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true)
            ) {
                currentCoroutineContext().ensureActive()
                val directRes = transcribeFileWithCloud(
                    audioFile = file,
                    config = cloudCfg,
                    language = lang,
                    diarize = cfg.enableSpeakerDiarization,
                    includeTimestamps = cfg.includeTimestamps,
                    offsetSeconds = 0
                )
                if (directRes.text.isNotBlank() || mode == SpeechEngineMode.CLOUD) {
                    return@withContext directRes
                }
            }
            val out = StringBuilder()
            var lastEngine = "Cloud STT"
            var lastErr: String? = null
            val callerJob = coroutineContext[Job]
            val streamed = WhisperOnnxEngine.decodeMediaInWindows(
                file = file,
                windowSeconds = 240,
                maxDurationSeconds = 10_800
            ) { offsetSec, slice ->
                if (callerJob?.isActive == false) return@decodeMediaInWindows false
                val tmpWav = File(appCtx.cacheDir, "stt_file_${System.nanoTime()}.wav")
                try {
                    writePcm16kToWav(slice, tmpWav)
                    val res = transcribeFileWithCloud(
                        audioFile = tmpWav,
                        config = cloudCfg,
                        language = lang,
                        diarize = cfg.enableSpeakerDiarization,
                        includeTimestamps = cfg.includeTimestamps,
                        offsetSeconds = offsetSec
                    )
                    lastEngine = res.engineUsed
                    if (res.text.isNotBlank()) {
                        if (out.isNotEmpty()) out.append("\n")
                        val trimmedText = res.text.trim()
                        if (cfg.includeTimestamps && !trimmedText.startsWith("[")) {
                            out.append(WhisperOnnxEngine.formatTimestampTag(offsetSec)).append(' ')
                        }
                        out.append(trimmedText)
                    } else if (res.error != null) {
                        lastErr = res.error
                    }
                } finally {
                    runCatching { if (tmpWav.exists()) tmpWav.delete() }
                }
                true
            }
            currentCoroutineContext().ensureActive()
            if (streamed && (out.isNotEmpty() || mode == SpeechEngineMode.CLOUD)) {
                return@withContext SpeechTranscriptResult(out.toString().trim(), lastEngine, if (out.isEmpty()) lastErr else null)
            }
        }

        // AUTO fallback to Android Built-In On-Device Recognizer (API 33+)
        if (mode == SpeechEngineMode.AUTO && AndroidLiveSpeechEngine.supportsAudioSourcePipe(appCtx)) {
            val deviceRes = transcribeAudioFileWithAndroidOnDevice(appCtx, file, lang, cfg)
            if (deviceRes.text.isNotBlank()) return@withContext deviceRes
        }

        SpeechTranscriptResult("", "none", "No local Whisper model, device recognizer, or cloud API configured")
    }

    private suspend fun transcribeAudioFileWithAndroidOnDevice(
        appCtx: Context,
        file: File,
        lang: SpeechLanguage,
        cfg: SpeechToTextConfig
    ): SpeechTranscriptResult {
        if (!AndroidLiveSpeechEngine.supportsAudioSourcePipe(appCtx)) {
            return SpeechTranscriptResult(
                "",
                "Android On-Device",
                "On-device audio file transcription requires Android 13+ with Speech Services"
            )
        }
        val out = StringBuilder()
        var lastErr: String? = null
        val callerJob = coroutineContext[Job]
        val streamed = WhisperOnnxEngine.decodeMediaInWindows(
            file = file,
            windowSeconds = 90,
            maxDurationSeconds = 10_800
        ) { offsetSec, slice ->
            if (callerJob?.isActive == false) return@decodeMediaInWindows false
            val trimmed = trimSilence(slice)
            if (trimmed.size >= WhisperOnnxEngine.SAMPLE_RATE / 4) {
                val res = runBlocking {
                    AndroidLiveSpeechEngine.transcribePcm16k(
                        context = appCtx,
                        pcm16k = trimmed,
                        language = lang,
                        autoPunctuation = cfg.autoPunctuation,
                        biasingStrings = cfg.parsedBiasingStrings()
                    )
                }
                if (res.text.isNotBlank()) {
                    if (out.isNotEmpty()) out.append(if (cfg.includeTimestamps) "\n" else " ")
                    if (cfg.includeTimestamps) {
                        out.append(WhisperOnnxEngine.formatTimestampTag(offsetSec)).append(' ')
                    }
                    out.append(res.text.trim())
                } else if (res.error != null) {
                    lastErr = res.error
                }
            }
            true
        }
        val text = out.toString().trim()
        return if (streamed && text.isNotBlank()) {
            SpeechTranscriptResult(text, "Android On-Device")
        } else {
            SpeechTranscriptResult("", "Android On-Device", lastErr ?: "No speech detected")
        }
    }

    private fun transcribeFileWithCloud(
        audioFile: File,
        config: AiConfig,
        language: SpeechLanguage,
        diarize: Boolean = false,
        includeTimestamps: Boolean = true,
        offsetSeconds: Int = 0
    ): SpeechTranscriptResult {
        val base = config.baseUrl.trim().trimEnd('/')
        if (base.contains("generativelanguage.googleapis.com", ignoreCase = true)) {
            return transcribeWithGeminiNativeAudio(
                audioFile = audioFile,
                config = config,
                language = language,
                diarize = diarize,
                includeTimestamps = includeTimestamps,
                offsetSeconds = offsetSeconds
            )
        }
        return transcribeWithOpenAiCompatibleWhisper(
            audioFile = audioFile,
            config = config,
            language = language,
            includeTimestamps = includeTimestamps,
            offsetSeconds = offsetSeconds
        )
    }

    private fun transcribeWithOpenAiCompatibleWhisper(
        audioFile: File,
        config: AiConfig,
        language: SpeechLanguage,
        includeTimestamps: Boolean = true,
        offsetSeconds: Int = 0
    ): SpeechTranscriptResult = runCatching {
        val base = config.baseUrl.trim().trimEnd('/')
        val url = when {
            base.endsWith("/audio/transcriptions") -> base
            base.endsWith("/v1") -> "$base/audio/transcriptions"
            base.contains("/openai/v1") -> "$base/audio/transcriptions"
            else -> "$base/v1/audio/transcriptions"
        }
        val sttModel = when {
            config.modelId.contains("whisper", ignoreCase = true) ||
                config.modelId.contains("transcribe", ignoreCase = true) -> config.modelId
            base.contains("groq.com", ignoreCase = true) -> "whisper-large-v3-turbo"
            base.contains("api.openai.com", ignoreCase = true) -> "gpt-4o-mini-transcribe"
            else -> "whisper-1"
        }
        val mime = when (audioFile.extension.lowercase()) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "flac" -> "audio/flac"
            "webm" -> "audio/webm"
            else -> "audio/wav"
        }
        val supportsVerbose = includeTimestamps && !sttModel.contains("gpt-4o", ignoreCase = true)

        fun executeCall(useVerbose: Boolean): Pair<Int, String> {
            val bodyBuilder = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", audioFile.name, audioFile.asRequestBody(mime.toMediaType()))
                .addFormDataPart("model", sttModel)
                .addFormDataPart("response_format", if (useVerbose) "verbose_json" else "json")
            if (useVerbose) {
                bodyBuilder.addFormDataPart("timestamp_granularities[]", "segment")
            }
            if (language.isoCode.isNotEmpty()) {
                bodyBuilder.addFormDataPart("language", language.isoCode)
            }
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${config.apiKey.trim()}")
                .post(bodyBuilder.build())
                .build()
            return httpClient.newCall(request).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        }

        var (code, raw) = executeCall(supportsVerbose)
        if (supportsVerbose && (code == 400 || code == 422)) {
            val retry = executeCall(false)
            code = retry.first
            raw = retry.second
        }
        if (code !in 200..299) {
            return SpeechTranscriptResult("", "Cloud Whisper", "HTTP $code: ${raw.take(120)}")
        }
        val text = parseWhisperJsonResponse(raw, includeTimestamps, offsetSeconds)
        SpeechTranscriptResult(text, "Cloud Whisper")
    }.getOrElse { e ->
        SpeechTranscriptResult("", "Cloud Whisper", e.message ?: "Cloud transcription failed")
    }

    private fun parseWhisperJsonResponse(raw: String, includeTimestamps: Boolean, offsetSeconds: Int): String {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return raw.trim()
        if (includeTimestamps) {
            val segments = json.optJSONArray("segments")
            if (segments != null && segments.length() > 0) {
                val sb = StringBuilder()
                for (i in 0 until segments.length()) {
                    val seg = segments.optJSONObject(i) ?: continue
                    val segText = seg.optString("text", "").trim()
                    if (segText.isEmpty()) continue
                    val startSec = offsetSeconds + seg.optDouble("start", 0.0).toInt().coerceAtLeast(0)
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(WhisperOnnxEngine.formatTimestampTag(startSec)).append(' ').append(segText)
                }
                if (sb.isNotEmpty()) return sb.toString().trim()
            }
        }
        return json.optString("text", "").trim()
    }

    private fun transcribeWithGeminiNativeAudio(
        audioFile: File,
        config: AiConfig,
        language: SpeechLanguage,
        diarize: Boolean = false,
        includeTimestamps: Boolean = true,
        offsetSeconds: Int = 0
    ): SpeechTranscriptResult = runCatching {
        val model = config.modelId.ifBlank { "gemini-2.5-flash" }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${config.apiKey.trim()}"
        val b64 = Base64.encodeToString(audioFile.readBytes(), Base64.NO_WRAP)
        val langHint = if (language.isoCode.isNotEmpty()) {
            "The spoken language is ${language.label} (${language.isoCode}). "
        } else {
            "Detect the spoken language automatically (including multilingual or code-switched speech). "
        }
        val speakerHint = if (diarize) {
            "If multiple speakers are present, label speaker turns concisely as 'Speaker 1:', 'Speaker 2:', etc. on new lines. If only one speaker is present, omit speaker labels. "
        } else {
            ""
        }
        val tsHint = if (includeTimestamps) {
            "Prefix each natural sentence group or speaker turn on a new line with a [MM:SS] timestamp relative to the start of this clip. "
        } else {
            ""
        }
        val prompt = "${langHint}${speakerHint}${tsHint}Transcribe the audio accurately in its original script and language. Output ONLY the transcript text with no commentary."
        val payload = JSONObject().put(
            "contents",
            JSONArray().put(
                JSONObject().put(
                    "parts",
                    JSONArray()
                        .put(JSONObject().put("text", prompt))
                        .put(
                            JSONObject().put(
                                "inlineData",
                                JSONObject()
                                    .put("mimeType", "audio/wav")
                                    .put("data", b64)
                            )
                        )
                )
            )
        )
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return SpeechTranscriptResult("", "Gemini Audio", "HTTP ${resp.code}: ${raw.take(120)}")
            }
            val rawText = JSONObject(raw)
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text", "")
                .orEmpty()
                .trim()
            val text = if (includeTimestamps && offsetSeconds > 0) {
                shiftLeadingTimestamps(rawText, offsetSeconds)
            } else {
                rawText
            }
            SpeechTranscriptResult(text, "Gemini Audio")
        }
    }.getOrElse { e ->
        SpeechTranscriptResult("", "Gemini Audio", e.message ?: "Gemini audio transcription failed")
    }

    private fun shiftLeadingTimestamps(text: String, offsetSeconds: Int): String {
        val rx = Regex("""^\[(\d{1,2}):(\d{2})\]""")
        return text.lines().joinToString("\n") { line ->
            val match = rx.find(line.trimStart())
            if (match != null) {
                val m = match.groupValues[1].toIntOrNull() ?: 0
                val s = match.groupValues[2].toIntOrNull() ?: 0
                val shifted = WhisperOnnxEngine.formatTimestampTag(offsetSeconds + m * 60 + s)
                line.trimStart().replaceFirst(rx, shifted)
            } else {
                line
            }
        }
    }

    fun writePcm16kToWav(pcm16k: FloatArray, outFile: File) {
        val dataBytes = pcm16k.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataBytes)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(1) // Mono
            putInt(WhisperOnnxEngine.SAMPLE_RATE)
            putInt(WhisperOnnxEngine.SAMPLE_RATE * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(dataBytes)
        }.array()
        FileOutputStream(outFile).use { fos ->
            fos.write(header)
            val buf = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
            for (s in pcm16k) {
                val v = (s.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                if (buf.remaining() < 2) {
                    fos.write(buf.array(), 0, buf.position())
                    buf.clear()
                }
                buf.putShort(v)
            }
            if (buf.position() > 0) {
                fos.write(buf.array(), 0, buf.position())
            }
        }
    }

    /**
     * Trims leading and trailing silence (keeping 150 ms padding) to speed up Whisper/Cloud STT
     * and eliminate silence hallucinations.
     */
    fun trimSilence(pcm: FloatArray, threshold: Float = 0.008f): FloatArray {
        if (pcm.isEmpty()) return pcm
        val frameSize = 320 // 20 ms at 16 kHz
        var firstSpeech = -1
        var lastSpeech = -1
        var pos = 0
        while (pos < pcm.size) {
            val end = minOf(pcm.size, pos + frameSize)
            var sumSq = 0.0
            for (i in pos until end) {
                val v = pcm[i].toDouble()
                sumSq += v * v
            }
            val rms = sqrt(sumSq / (end - pos).coerceAtLeast(1)).toFloat()
            if (rms >= threshold) {
                if (firstSpeech < 0) firstSpeech = pos
                lastSpeech = end
            }
            pos = end
        }
        if (firstSpeech < 0 || lastSpeech <= firstSpeech) return FloatArray(0)
        val pad = WhisperOnnxEngine.SAMPLE_RATE / 6 // ~166 ms padding
        val start = (firstSpeech - pad).coerceAtLeast(0)
        val end = (lastSpeech + pad).coerceAtMost(pcm.size)
        return pcm.copyOfRange(start, end)
    }

    /**
     * Lightweight 16 kHz mono PCM microphone recorder for live dictation into Local Whisper or Cloud STT.
     */
    class LivePcmRecorder {
        private val recording = AtomicBoolean(false)
        private var worker: Thread? = null
        private val pcmOut = ByteArrayOutputStream(65_536)

        @SuppressLint("MissingPermission")
        fun start(
            onRmsDb: (Float) -> Unit,
            autoStopOnSilence: Boolean = true,
            silenceTimeoutMs: Long = 1_500L,
            maxDurationMs: Long = 600_000L,
            onAutoStop: (() -> Unit)? = null,
            onPcmBytes: ((ByteArray, Int) -> Unit)? = null
        ): Boolean {
            if (!recording.compareAndSet(false, true)) return false
            pcmOut.reset()
            val minBuf = AudioRecord.getMinBufferSize(
                WhisperOnnxEngine.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    WhisperOnnxEngine.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            }.getOrNull()
            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder?.release() }
                recording.set(false)
                return false
            }
            worker = Thread({
                val buf = ShortArray(1024)
                val byteBuf = ByteBuffer.allocate(buf.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                val startMs = System.currentTimeMillis()
                var speechDetected = false
                var lastSpeechMs = startMs
                var noiseFloor = 0.008
                var calibrationFrames = 0
                var triggeredAutoStop = false
                try {
                    recorder.startRecording()
                    while (recording.get()) {
                        val read = recorder.read(buf, 0, buf.size)
                        if (read > 0) {
                            var sumSq = 0.0
                            byteBuf.clear()
                            for (i in 0 until read) {
                                val s = buf[i]
                                sumSq += s.toDouble() * s.toDouble()
                                byteBuf.putShort(s)
                            }
                            val byteLen = read * 2
                            synchronized(pcmOut) {
                                pcmOut.write(byteBuf.array(), 0, byteLen)
                            }
                            onPcmBytes?.invoke(byteBuf.array(), byteLen)
                            val rms = sqrt(sumSq / read) / 32768.0
                            val db = if (rms > 1e-5) (20.0 * log10(rms) + 60.0).toFloat().coerceIn(0f, 60f) else 0f
                            onRmsDb(db / 6f)

                            val now = System.currentTimeMillis()
                            if (calibrationFrames < 4) {
                                noiseFloor = (noiseFloor * calibrationFrames + rms) / (calibrationFrames + 1)
                                calibrationFrames++
                            } else {
                                val speechThreshold = maxOf(0.015, noiseFloor * 2.4)
                                if (rms >= speechThreshold) {
                                    speechDetected = true
                                    lastSpeechMs = now
                                } else if (!speechDetected) {
                                    noiseFloor = noiseFloor * 0.92 + rms * 0.08
                                }
                            }
                            if (now - startMs >= maxDurationMs ||
                                (autoStopOnSilence && speechDetected && (now - lastSpeechMs) >= silenceTimeoutMs)
                            ) {
                                triggeredAutoStop = true
                                recording.set(false)
                                break
                            }
                        }
                    }
                } finally {
                    runCatching { recorder.stop() }
                    runCatching { recorder.release() }
                    onRmsDb(0f)
                }
                if (triggeredAutoStop) {
                    onAutoStop?.invoke()
                }
            }, "EmreLivePcmRecorder").apply { start() }
            return true
        }

        fun snapshotPcm16k(): FloatArray {
            val bytes = synchronized(pcmOut) { pcmOut.toByteArray() }
            if (bytes.size < 2) return FloatArray(0)
            val count = bytes.size / 2
            val floats = FloatArray(count)
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                floats[i] = (bb.short / 32768f).coerceIn(-1f, 1f)
            }
            return floats
        }

        fun stopAndGetPcm16k(): FloatArray {
            recording.set(false)
            runCatching { worker?.join(1500L) }
            worker = null
            val bytes = synchronized(pcmOut) { pcmOut.toByteArray() }
            if (bytes.size < 2) return FloatArray(0)
            val count = bytes.size / 2
            val floats = FloatArray(count)
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                floats[i] = (bb.short / 32768f).coerceIn(-1f, 1f)
            }
            return floats
        }

        fun cancel() {
            recording.set(false)
            runCatching { worker?.join(500L) }
            worker = null
            synchronized(pcmOut) { pcmOut.reset() }
        }
    }
}

package com.amresalehin.emregallery.intelligence.speech

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SpeechEngineMode(val id: String, val label: String) {
    AUTO("auto", "Auto"),
    DEVICE("device", "Device"),
    LOCAL("local", "Local"),
    CLOUD("cloud", "Cloud");

    companion object {
        fun fromId(raw: String?): SpeechEngineMode =
            entries.firstOrNull { it.id == raw } ?: AUTO
    }
}

enum class SpeechModelArchitecture {
    WHISPER_ONNX,
    NEMOTRON_RNNT_ONNX,
    CANARY_AED_ONNX
}

enum class WhisperModelTier(
    val id: String,
    val shortLabel: String,
    val sizeLabel: String,
    val subdir: String,
    val encoderUrl: String,
    val decoderUrl: String,
    val tokenizerUrl: String,
    val minEncoderBytes: Long,
    val minDecoderBytes: Long,
    val melBins: Int = 80,
    val architecture: SpeechModelArchitecture = SpeechModelArchitecture.WHISPER_ONNX,
    val encoderFileName: String = "encoder_model_quantized.onnx",
    val decoderFileName: String = "decoder_model_merged_quantized.onnx",
    val tokenizerFileName: String = "tokenizer.json",
    val extraModelUrl: String? = null,
    val extraModelFileName: String? = null,
    val minExtraBytes: Long = 0L,
    val minTokenizerBytes: Long = 100_000L,
    val engineDisplayName: String = "Whisper Local",
    val tagline: String = ""
) {
    TINY_MULTILINGUAL(
        id = "whisper_tiny_q8",
        shortLabel = "Whisper Tiny (65 MB)",
        sizeLabel = "65 MB",
        subdir = "models/whisper_tiny_q8",
        encoderUrl = "https://huggingface.co/onnx-community/whisper-tiny/resolve/main/onnx/encoder_model_quantized.onnx",
        decoderUrl = "https://huggingface.co/onnx-community/whisper-tiny/resolve/main/onnx/decoder_model_merged_quantized.onnx",
        tokenizerUrl = "https://huggingface.co/onnx-community/whisper-tiny/resolve/main/tokenizer.json",
        minEncoderBytes = 8_000_000L,
        minDecoderBytes = 20_000_000L
    ),
    BASE_MULTILINGUAL(
        id = "whisper_base_q8",
        shortLabel = "Whisper Base (115 MB)",
        sizeLabel = "115 MB",
        subdir = "models/whisper_base_q8",
        encoderUrl = "https://huggingface.co/onnx-community/whisper-base/resolve/main/onnx/encoder_model_quantized.onnx",
        decoderUrl = "https://huggingface.co/onnx-community/whisper-base/resolve/main/onnx/decoder_model_merged_quantized.onnx",
        tokenizerUrl = "https://huggingface.co/onnx-community/whisper-base/resolve/main/tokenizer.json",
        minEncoderBytes = 18_000_000L,
        minDecoderBytes = 40_000_000L
    ),
    SMALL_MULTILINGUAL(
        id = "whisper_small_q8",
        shortLabel = "Whisper Small (245 MB)",
        sizeLabel = "245 MB",
        subdir = "models/whisper_small_q8",
        encoderUrl = "https://huggingface.co/onnx-community/whisper-small/resolve/main/onnx/encoder_model_quantized.onnx",
        decoderUrl = "https://huggingface.co/onnx-community/whisper-small/resolve/main/onnx/decoder_model_merged_quantized.onnx",
        tokenizerUrl = "https://huggingface.co/onnx-community/whisper-small/resolve/main/tokenizer.json",
        minEncoderBytes = 75_000_000L,
        minDecoderBytes = 140_000_000L
    ),
    LARGE_V3_TURBO(
        id = "whisper_large_v3_turbo_q8",
        shortLabel = "Whisper Large v3 Turbo (1.05 GB)",
        sizeLabel = "1.05 GB",
        subdir = "models/whisper_large_v3_turbo_q8",
        encoderUrl = "https://huggingface.co/onnx-community/whisper-large-v3-turbo/resolve/main/onnx/encoder_model_quantized.onnx",
        decoderUrl = "https://huggingface.co/onnx-community/whisper-large-v3-turbo/resolve/main/onnx/decoder_model_merged_quantized.onnx",
        tokenizerUrl = "https://huggingface.co/onnx-community/whisper-large-v3-turbo/resolve/main/tokenizer.json",
        minEncoderBytes = 500_000_000L,
        minDecoderBytes = 350_000_000L,
        melBins = 128,
        tagline = "99+ languages · ONNX Q8"
    ),
    NEMOTRON_3_5_STREAMING_INT8(
        id = "nemotron_3_5_asr_streaming_0_6b_int8",
        shortLabel = "Nemotron 3.5 ASR 0.6B INT8",
        sizeLabel = "682 MB",
        subdir = "models/nemotron_3_5_asr_streaming_0_6b_int8",
        encoderUrl = "https://huggingface.co/ndgold/nemotron-3.5-asr-streaming-0.6b-onnx/resolve/main/encoder.int8.onnx",
        decoderUrl = "https://huggingface.co/ndgold/nemotron-3.5-asr-streaming-0.6b-onnx/resolve/main/decoder.int8.onnx",
        tokenizerUrl = "https://huggingface.co/ndgold/nemotron-3.5-asr-streaming-0.6b-onnx/resolve/main/tokens.txt",
        minEncoderBytes = 600_000_000L,
        minDecoderBytes = 10_000_000L,
        melBins = 128,
        architecture = SpeechModelArchitecture.NEMOTRON_RNNT_ONNX,
        encoderFileName = "encoder.int8.onnx",
        decoderFileName = "decoder.int8.onnx",
        tokenizerFileName = "tokens.txt",
        extraModelUrl = "https://huggingface.co/ndgold/nemotron-3.5-asr-streaming-0.6b-onnx/resolve/main/joiner.int8.onnx",
        extraModelFileName = "joiner.int8.onnx",
        minExtraBytes = 5_000_000L,
        minTokenizerBytes = 50_000L,
        engineDisplayName = "Nemotron 3.5 Local",
        tagline = "Streaming · 40 languages · ONNX INT8"
    ),
    INDIC_TRANSCRIBE_CORE_INT8(
        id = "indic_transcribe_core_int8_onnx",
        shortLabel = "Indic-Transcribe Core INT8",
        sizeLabel = "1.45 GB",
        subdir = "models/indic_transcribe_core_int8_onnx",
        encoderUrl = "https://huggingface.co/adidsh/indic-transcribe-core-int8-onnx/resolve/main/model/encoder.onnx",
        decoderUrl = "https://huggingface.co/adidsh/indic-transcribe-core-int8-onnx/resolve/main/model/decoder.onnx",
        tokenizerUrl = "https://huggingface.co/adidsh/indic-transcribe-core-int8-onnx/resolve/main/model/bodhan_vocab.json",
        minEncoderBytes = 900_000_000L,
        minDecoderBytes = 350_000_000L,
        melBins = 128,
        architecture = SpeechModelArchitecture.CANARY_AED_ONNX,
        encoderFileName = "encoder.onnx",
        decoderFileName = "decoder.onnx",
        tokenizerFileName = "bodhan_vocab.json",
        extraModelUrl = "https://huggingface.co/adidsh/indic-transcribe-core-int8-onnx/resolve/main/config/tokenizer_config.json",
        extraModelFileName = "tokenizer_config.json",
        minExtraBytes = 100L,
        minTokenizerBytes = 50_000L,
        engineDisplayName = "Indic-Transcribe Local",
        tagline = "25 Indian languages · Native script · ONNX INT8"
    );

    companion object {
        fun fromId(raw: String?): WhisperModelTier =
            entries.firstOrNull { it.id == raw } ?: TINY_MULTILINGUAL
    }
}

enum class SpeechLanguage(
    val isoCode: String,
    val bcp47Tag: String,
    val label: String
) {
    AUTO("", "", "Auto"),
    ENGLISH("en", "en-US", "English"),
    HINDI("hi", "hi-IN", "हिन्दी"),
    BENGALI("bn", "bn-IN", "বাংলা"),
    ARABIC("ar", "ar-SA", "العربية"),
    SPANISH("es", "es-ES", "Español"),
    FRENCH("fr", "fr-FR", "Français"),
    GERMAN("de", "de-DE", "Deutsch"),
    JAPANESE("ja", "ja-JP", "日本語"),
    KOREAN("ko", "ko-KR", "한국어"),
    CHINESE("zh", "zh-CN", "中文"),
    URDU("ur", "ur-PK", "اردو"),
    TAMIL("ta", "ta-IN", "தமிழ்"),
    PORTUGUESE("pt", "pt-BR", "Português"),
    RUSSIAN("ru", "ru-RU", "Русский");

    companion object {
        fun fromIso(raw: String?): SpeechLanguage =
            entries.firstOrNull { it.isoCode.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

data class SpeechToTextConfig(
    val engineMode: SpeechEngineMode = SpeechEngineMode.AUTO,
    val language: SpeechLanguage = SpeechLanguage.AUTO,
    val whisperTier: WhisperModelTier = WhisperModelTier.TINY_MULTILINGUAL,
    val audioTranscriptionFolders: Set<String> = emptySet(),
    val autoStopOnSilence: Boolean = true,
    val includeTimestamps: Boolean = true,
    val enableSpeakerDiarization: Boolean = true,
    val autoPunctuation: Boolean = true,
    val liveAndroidPreview: Boolean = true,
    val biasingPhrases: String = "",
    val cloudEndpointOverride: String = "",
    val cloudApiKeyOverride: String = "",
    val cloudModelOverride: String = ""
) {
    fun parsedBiasingStrings(): List<String> = biasingPhrases
        .split(',', '\n', ';')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(100)
}

object SpeechToTextSettings {
    private const val PREFS_NAME = "speech_to_text_prefs"
    private const val KEY_ENGINE_MODE = "engine_mode"
    private const val KEY_LANGUAGE = "language_iso"
    private const val KEY_WHISPER_TIER = "whisper_tier"
    private const val KEY_AUTO_VAULT_AUDIO = "auto_vault_audio"
    private const val KEY_AUDIO_FOLDERS = "audio_transcription_folders"
    private const val KEY_AUTO_STOP_SILENCE = "auto_stop_silence"
    private const val KEY_INCLUDE_TIMESTAMPS = "include_timestamps"
    private const val KEY_SPEAKER_DIARIZATION = "speaker_diarization"
    private const val KEY_AUTO_PUNCTUATION = "auto_punctuation"
    private const val KEY_LIVE_ANDROID_PREVIEW = "live_android_preview"
    private const val KEY_BIASING_PHRASES = "biasing_phrases"
    private const val KEY_CLOUD_ENDPOINT = "cloud_endpoint"
    private const val KEY_CLOUD_API_KEY = "cloud_api_key"
    private const val KEY_CLOUD_MODEL = "cloud_model"

    private val _state = MutableStateFlow(SpeechToTextConfig())
    val state: StateFlow<SpeechToTextConfig> = _state.asStateFlow()

    @Volatile
    private var loaded = false

    fun load(context: Context): SpeechToTextConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_AUTO_VAULT_AUDIO)) {
            prefs.edit().remove(KEY_AUTO_VAULT_AUDIO).apply()
        }
        val cfg = SpeechToTextConfig(
            engineMode = SpeechEngineMode.fromId(prefs.getString(KEY_ENGINE_MODE, null)),
            language = SpeechLanguage.fromIso(prefs.getString(KEY_LANGUAGE, "")),
            whisperTier = WhisperModelTier.fromId(prefs.getString(KEY_WHISPER_TIER, null)),
            audioTranscriptionFolders = prefs.getStringSet(KEY_AUDIO_FOLDERS, emptySet()).orEmpty().toSet(),
            autoStopOnSilence = prefs.getBoolean(KEY_AUTO_STOP_SILENCE, true),
            includeTimestamps = prefs.getBoolean(KEY_INCLUDE_TIMESTAMPS, true),
            enableSpeakerDiarization = prefs.getBoolean(KEY_SPEAKER_DIARIZATION, true),
            autoPunctuation = prefs.getBoolean(KEY_AUTO_PUNCTUATION, true),
            liveAndroidPreview = prefs.getBoolean(KEY_LIVE_ANDROID_PREVIEW, true),
            biasingPhrases = prefs.getString(KEY_BIASING_PHRASES, "").orEmpty(),
            cloudEndpointOverride = prefs.getString(KEY_CLOUD_ENDPOINT, "").orEmpty(),
            cloudApiKeyOverride = prefs.getString(KEY_CLOUD_API_KEY, "").orEmpty(),
            cloudModelOverride = prefs.getString(KEY_CLOUD_MODEL, "").orEmpty()
        )
        _state.value = cfg
        loaded = true
        return cfg
    }

    fun current(context: Context): SpeechToTextConfig =
        if (loaded) _state.value else load(context)

    fun setEngineMode(context: Context, mode: SpeechEngineMode) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_ENGINE_MODE, mode.id).apply()
        _state.value = current(context).copy(engineMode = mode)
    }

    fun setLanguage(context: Context, language: SpeechLanguage) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LANGUAGE, language.isoCode).apply()
        _state.value = current(context).copy(language = language)
    }

    fun setWhisperTier(context: Context, tier: WhisperModelTier) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_WHISPER_TIER, tier.id).apply()
        _state.value = current(context).copy(whisperTier = tier)
    }

    fun setAudioTranscriptionFolders(context: Context, folders: Set<String>) {
        val clean = folders.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY_AUDIO_FOLDERS, clean).apply()
        _state.value = current(context).copy(audioTranscriptionFolders = clean)
    }

    fun setAutoStopOnSilence(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AUTO_STOP_SILENCE, enabled).apply()
        _state.value = current(context).copy(autoStopOnSilence = enabled)
    }

    fun setIncludeTimestamps(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_INCLUDE_TIMESTAMPS, enabled).apply()
        _state.value = current(context).copy(includeTimestamps = enabled)
    }

    fun setEnableSpeakerDiarization(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_SPEAKER_DIARIZATION, enabled).apply()
        _state.value = current(context).copy(enableSpeakerDiarization = enabled)
    }

    fun setAutoPunctuation(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AUTO_PUNCTUATION, enabled).apply()
        _state.value = current(context).copy(autoPunctuation = enabled)
    }

    fun setLiveAndroidPreview(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_LIVE_ANDROID_PREVIEW, enabled).apply()
        _state.value = current(context).copy(liveAndroidPreview = enabled)
    }

    fun setBiasingPhrases(context: Context, phrases: String) {
        val clean = phrases.trim()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_BIASING_PHRASES, clean).apply()
        _state.value = current(context).copy(biasingPhrases = clean)
    }

    fun setCloudOverrides(
        context: Context,
        endpoint: String,
        apiKey: String,
        model: String
    ) {
        val cleanEndpoint = endpoint.trim()
        val cleanKey = apiKey.trim()
        val cleanModel = model.trim()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_CLOUD_ENDPOINT, cleanEndpoint)
            .putString(KEY_CLOUD_API_KEY, cleanKey)
            .putString(KEY_CLOUD_MODEL, cleanModel)
            .apply()
        _state.value = current(context).copy(
            cloudEndpointOverride = cleanEndpoint,
            cloudApiKeyOverride = cleanKey,
            cloudModelOverride = cleanModel
        )
    }
}

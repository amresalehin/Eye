package com.amresalehin.emre.ai.documents

import android.content.Context
import java.util.Locale
import com.amresalehin.emre.ai.agent.*
import com.amresalehin.emre.notes.*


enum class AskEmrePromptProfile(
    val storageKey: String,
    val title: String,
    val defaultPrompt: String
) {
    GLOBAL_INSTRUCTIONS("global", "Global Instructions", ""),
    GENERAL_CHAT("general_chat", "General Chat", ""),
    VAULT_QA("vault_qa", "Storage Q&A", ""),
    DOCUMENT_SUMMARIZATION("document_summarization", "Document Summarization", ""),
    FILE_ANALYSIS("file_analysis", "File Analysis", ""),
    NOTE_WRITING("note_writing", "Note Writing", ""),
    RESEARCH("research", "Research", ""),
    AGENT_OPERATIONS("agent_operations", "Agent Operations", ""),
    RETRIEVAL_REWRITING("retrieval_rewriting", "Retrieval Rewriting", ""),
    WORKSPACE_INSTRUCTIONS("workspace_instructions", "Workspace Instructions", ""),
    RUNTIME_CONTEXT("runtime_context", "Runtime Context", ""),
    OUTPUT_CONSTRAINTS("output_constraints", "Output Constraints", "")
}

data class KnowledgeIndexingConfig(
    val autoIndexEnabled: Boolean = KnowledgeIndexingSettings.DEFAULT_AUTO_INDEX_ENABLED,
    val includeAiDescribedMedia: Boolean = KnowledgeIndexingSettings.DEFAULT_INCLUDE_AI_DESCRIBED_MEDIA,
    val includeOcrOrTranscriptOnlyMedia: Boolean = KnowledgeIndexingSettings.DEFAULT_INCLUDE_OCR_OR_TRANSCRIPT_ONLY_MEDIA,
    val pdfVisualCaptioningEnabled: Boolean = KnowledgeIndexingSettings.DEFAULT_PDF_VISUAL_CAPTIONING_ENABLED,
    val maxFileSizeMb: Int = KnowledgeIndexingSettings.DEFAULT_MAX_FILE_SIZE_MB,
    val maxChunksPerFile: Int = KnowledgeIndexingSettings.DEFAULT_MAX_CHUNKS_PER_FILE,
    val maxFilesPerPass: Int = KnowledgeIndexingSettings.DEFAULT_MAX_FILES_PER_PASS,
    val extraExcludedFolders: Set<String> = emptySet(),
    val customExtensions: Set<String>? = null,
    val chunkWordLimit: Int = KnowledgeIndexingSettings.DEFAULT_CHUNK_WORD_LIMIT_AUTO,
    val chunkWordOverlap: Int = KnowledgeIndexingSettings.DEFAULT_CHUNK_WORD_OVERLAP,
    val qaContextWindowTokens: Int = KnowledgeIndexingSettings.DEFAULT_QA_CONTEXT_WINDOW_AUTO,
    val qaMaxSourceChunks: Int = KnowledgeIndexingSettings.DEFAULT_QA_MAX_SOURCE_CHUNKS,
    val qaMaxResponseTokens: Int = KnowledgeIndexingSettings.DEFAULT_QA_MAX_RESPONSE_TOKENS,
    val qaTemperature: Float = KnowledgeIndexingSettings.DEFAULT_QA_TEMPERATURE,
    val qaSystemPrompt: String = "",
    val qaPromptProfiles: Map<AskEmrePromptProfile, String> = emptyMap(),
    val qaFinalSystemPromptOverride: String = "",
    val qaNativeToolsEnabled: Boolean = KnowledgeIndexingSettings.DEFAULT_QA_NATIVE_TOOLS_ENABLED,
    val qaParallelReadOnlyTools: Boolean = KnowledgeIndexingSettings.DEFAULT_QA_PARALLEL_READ_ONLY_TOOLS,
    val qaRollingCompactionEnabled: Boolean = KnowledgeIndexingSettings.DEFAULT_QA_ROLLING_COMPACTION_ENABLED,
    val qaStreamingPacingEnabled: Boolean = KnowledgeIndexingSettings.DEFAULT_QA_STREAMING_PACING_ENABLED,
    val qaPrivacyPolicyMode: String = KnowledgeIndexingSettings.DEFAULT_QA_PRIVACY_POLICY_MODE,
    val qaMaxAgentIterations: Int = KnowledgeIndexingSettings.DEFAULT_QA_MAX_AGENT_ITERATIONS
) {
    fun promptFor(profile: AskEmrePromptProfile): String =
        if (profile == AskEmrePromptProfile.GLOBAL_INSTRUCTIONS) {
            qaSystemPrompt
        } else {
            qaPromptProfiles[profile].orEmpty()
        }

    val maxFileSizeBytes: Long
        get() = if (maxFileSizeMb <= 0) {
            Long.MAX_VALUE
        } else {
            maxFileSizeMb.coerceIn(
                1,
                KnowledgeIndexingSettings.MAX_FILE_SIZE_MB
            ).toLong() * 1024L * 1024L
        }

    val effectiveExtensions: Set<String>
        get() = customExtensions?.takeIf { it.isNotEmpty() } ?: UnifiedKnowledgeIndexer.INDEXABLE_EXTENSIONS

    val effectiveIgnoredDirectories: Set<String>
        get() = if (extraExcludedFolders.isEmpty()) {
            UnifiedKnowledgeIndexer.DEFAULT_IGNORED_DIRECTORIES
        } else {
            UnifiedKnowledgeIndexer.DEFAULT_IGNORED_DIRECTORIES + extraExcludedFolders
        }
}

/**
 * Persistent fine-tuning settings for Knowledge & Vault indexing and Ask Emre Q&A.
 * Stored in the same `emre_pkm_prefs` SharedPreferences file as [KnowledgeVaultManager].
 */
object KnowledgeIndexingSettings {

    private const val PREFS_NAME = "emre_pkm_prefs"

    private const val KEY_AUTO_INDEX_ENABLED = "kb_auto_index_enabled"
    private const val KEY_INCLUDE_AI_DESCRIBED_MEDIA = "kb_include_ai_described_media"
    private const val KEY_INCLUDE_OCR_OR_TRANSCRIPT_ONLY_MEDIA = "kb_include_ocr_or_transcript_only_media"
    private const val KEY_PDF_VISUAL_CAPTIONING_ENABLED = "kb_pdf_visual_captioning_enabled"
    private const val KEY_MAX_FILE_SIZE_MB = "kb_max_file_size_mb"
    private const val KEY_MAX_CHUNKS_PER_FILE = "kb_max_chunks_per_file"
    private const val KEY_MAX_FILES_PER_PASS = "kb_max_files_per_pass"
    private const val KEY_EXTRA_EXCLUDED_FOLDERS = "kb_extra_excluded_folders"
    private const val KEY_CUSTOM_EXTENSIONS = "kb_custom_extensions"
    private const val KEY_CHUNK_WORD_LIMIT = "kb_chunk_word_limit"
    private const val KEY_CHUNK_WORD_OVERLAP = "kb_chunk_word_overlap"
    private const val KEY_QA_CONTEXT_WINDOW = "kb_qa_context_window"
    private const val KEY_QA_MAX_SOURCES = "kb_qa_max_sources"
    private const val KEY_QA_MAX_RESPONSE_TOKENS = "kb_qa_max_response_tokens"
    private const val KEY_QA_TEMPERATURE = "kb_qa_temperature"
    private const val KEY_QA_SYSTEM_PROMPT = "kb_qa_system_prompt"
    private const val KEY_QA_PROMPT_PREFIX = "kb_qa_prompt_"
    private const val KEY_QA_FINAL_SYSTEM_PROMPT_OVERRIDE = "kb_qa_final_system_prompt_override"
    private const val KEY_QA_NATIVE_TOOLS_ENABLED = "qa_native_tools_enabled"
    private const val KEY_QA_PARALLEL_READ_ONLY_TOOLS = "qa_parallel_read_only_tools"
    private const val KEY_QA_ROLLING_COMPACTION_ENABLED = "qa_rolling_compaction_enabled"
    private const val KEY_QA_STREAMING_PACING_ENABLED = "qa_streaming_pacing_enabled"
    private const val KEY_QA_PRIVACY_POLICY_MODE = "qa_privacy_policy_mode"
    private const val KEY_QA_MAX_AGENT_ITERATIONS = "qa_max_agent_iterations"

    const val DEFAULT_AUTO_INDEX_ENABLED = false
    const val DEFAULT_INCLUDE_AI_DESCRIBED_MEDIA = true
    const val DEFAULT_INCLUDE_OCR_OR_TRANSCRIPT_ONLY_MEDIA = false
    const val DEFAULT_PDF_VISUAL_CAPTIONING_ENABLED = false
    const val DEFAULT_QA_NATIVE_TOOLS_ENABLED = true
    const val DEFAULT_QA_PARALLEL_READ_ONLY_TOOLS = true
    const val DEFAULT_QA_ROLLING_COMPACTION_ENABLED = true
    const val DEFAULT_QA_STREAMING_PACING_ENABLED = true
    const val DEFAULT_QA_PRIVACY_POLICY_MODE = "BALANCED"
    const val DEFAULT_QA_MAX_AGENT_ITERATIONS = 6
    const val MIN_QA_MAX_AGENT_ITERATIONS = 2
    const val MAX_QA_MAX_AGENT_ITERATIONS = 64
    val QA_AGENT_ITERATION_PRESETS = listOf(4, 8, 16, 32, 64)
    val QA_PRIVACY_POLICY_OPTIONS = listOf("STRICT", "BALANCED", "PERMISSIVE")

    const val MIN_FILE_SIZE_MB = 0
    const val DEFAULT_MAX_FILE_SIZE_MB = 0
    const val MAX_FILE_SIZE_MB = 500

    const val MIN_CHUNKS_PER_FILE = 0
    const val DEFAULT_MAX_CHUNKS_PER_FILE = 0
    const val MAX_CHUNKS_PER_FILE = 4096

    const val DEFAULT_CHUNK_WORD_LIMIT_AUTO = 0
    val CHUNK_WORD_LIMIT_PRESETS: List<Int> = listOf(0, 150, 250, 400, 600, 1000, 1500)
    const val MIN_CHUNK_WORD_OVERLAP = 0
    const val DEFAULT_CHUNK_WORD_OVERLAP = 35
    const val MAX_CHUNK_WORD_OVERLAP = 400

    const val MIN_FILES_PER_PASS = 0
    const val DEFAULT_MAX_FILES_PER_PASS = 0
    const val MAX_FILES_PER_PASS = 50000

    const val DEFAULT_QA_CONTEXT_WINDOW_AUTO = 0
    val QA_CONTEXT_WINDOW_PRESETS: List<Int> = listOf(0, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536, 131072)

    const val MIN_QA_SOURCE_CHUNKS = 2
    const val DEFAULT_QA_MAX_SOURCE_CHUNKS = 5
    const val MAX_QA_SOURCE_CHUNKS = 64

    const val MIN_QA_RESPONSE_TOKENS = 128
    const val DEFAULT_QA_MAX_RESPONSE_TOKENS = 2048
    const val MAX_QA_RESPONSE_TOKENS = 65536

    const val MIN_QA_TEMPERATURE = 0.0f
    const val DEFAULT_QA_TEMPERATURE = 0.6f
    const val MAX_QA_TEMPERATURE = 2.0f

    const val DEFAULT_QA_SYSTEM_PROMPT = ""

    private const val LEGACY_DEFAULT_QA_SYSTEM_PROMPT =
        "You are Emre, a personal on-device AI assistant. Be accurate, direct, and useful. Follow the user's intent, ask a focused clarification only when essential, and state uncertainty clearly. Never claim to have accessed files, tools, or external sources unless their results are present in the conversation."

    fun load(context: Context): KnowledgeIndexingConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val maxSizeMb = prefs.getInt(KEY_MAX_FILE_SIZE_MB, DEFAULT_MAX_FILE_SIZE_MB)
            .coerceIn(MIN_FILE_SIZE_MB, MAX_FILE_SIZE_MB)
        val maxChunks = prefs.getInt(KEY_MAX_CHUNKS_PER_FILE, DEFAULT_MAX_CHUNKS_PER_FILE)
            .coerceIn(MIN_CHUNKS_PER_FILE, MAX_CHUNKS_PER_FILE)
        val maxFiles = prefs.getInt(KEY_MAX_FILES_PER_PASS, DEFAULT_MAX_FILES_PER_PASS)
            .coerceIn(MIN_FILES_PER_PASS, MAX_FILES_PER_PASS)
        val extraExcluded = parseCommaList(prefs.getString(KEY_EXTRA_EXCLUDED_FOLDERS, null))
        val customExtRaw = prefs.getString(KEY_CUSTOM_EXTENSIONS, null)
        val customExts = customExtRaw?.let { parseExtensionList(it) }?.takeIf { it.isNotEmpty() }
        val chunkWordLimit = prefs.getInt(KEY_CHUNK_WORD_LIMIT, DEFAULT_CHUNK_WORD_LIMIT_AUTO)
            .let { if (it in CHUNK_WORD_LIMIT_PRESETS) it else DEFAULT_CHUNK_WORD_LIMIT_AUTO }
        val chunkWordOverlap = prefs.getInt(KEY_CHUNK_WORD_OVERLAP, DEFAULT_CHUNK_WORD_OVERLAP)
            .coerceIn(MIN_CHUNK_WORD_OVERLAP, MAX_CHUNK_WORD_OVERLAP)

        val qaContextWindow = prefs.getInt(KEY_QA_CONTEXT_WINDOW, DEFAULT_QA_CONTEXT_WINDOW_AUTO)
            .let { if (it in QA_CONTEXT_WINDOW_PRESETS) it else DEFAULT_QA_CONTEXT_WINDOW_AUTO }
        val qaMaxSources = prefs.getInt(KEY_QA_MAX_SOURCES, DEFAULT_QA_MAX_SOURCE_CHUNKS)
            .coerceIn(MIN_QA_SOURCE_CHUNKS, MAX_QA_SOURCE_CHUNKS)
        val qaMaxTokens = prefs.getInt(KEY_QA_MAX_RESPONSE_TOKENS, DEFAULT_QA_MAX_RESPONSE_TOKENS)
            .coerceIn(MIN_QA_RESPONSE_TOKENS, MAX_QA_RESPONSE_TOKENS)
        val qaTemp = prefs.getFloat(KEY_QA_TEMPERATURE, DEFAULT_QA_TEMPERATURE)
            .takeIf { it.isFinite() }
            ?.coerceIn(MIN_QA_TEMPERATURE, MAX_QA_TEMPERATURE)
            ?: DEFAULT_QA_TEMPERATURE
        val qaPrompt = prefs.getString(KEY_QA_SYSTEM_PROMPT, null)
            ?.trim()
            ?.takeUnless { it == LEGACY_DEFAULT_QA_SYSTEM_PROMPT }
            .orEmpty()
        val qaPromptProfiles = AskEmrePromptProfile.entries
            .filter { it != AskEmrePromptProfile.GLOBAL_INSTRUCTIONS }
            .associateWith { profile ->
                prefs.getString(KEY_QA_PROMPT_PREFIX + profile.storageKey, null)
                    ?.trim()
                    .orEmpty()
            }
        val qaFinalSystemPromptOverride = prefs.getString(KEY_QA_FINAL_SYSTEM_PROMPT_OVERRIDE, null)
            ?.trim()
            .orEmpty()

        return KnowledgeIndexingConfig(
            autoIndexEnabled = prefs.getBoolean(KEY_AUTO_INDEX_ENABLED, DEFAULT_AUTO_INDEX_ENABLED),
            includeAiDescribedMedia = prefs.getBoolean(KEY_INCLUDE_AI_DESCRIBED_MEDIA, DEFAULT_INCLUDE_AI_DESCRIBED_MEDIA),
            includeOcrOrTranscriptOnlyMedia = prefs.getBoolean(
                KEY_INCLUDE_OCR_OR_TRANSCRIPT_ONLY_MEDIA,
                DEFAULT_INCLUDE_OCR_OR_TRANSCRIPT_ONLY_MEDIA
            ),
            pdfVisualCaptioningEnabled = prefs.getBoolean(
                KEY_PDF_VISUAL_CAPTIONING_ENABLED,
                DEFAULT_PDF_VISUAL_CAPTIONING_ENABLED
            ),
            maxFileSizeMb = maxSizeMb,
            maxChunksPerFile = maxChunks,
            maxFilesPerPass = maxFiles,
            extraExcludedFolders = extraExcluded,
            customExtensions = customExts,
            chunkWordLimit = chunkWordLimit,
            chunkWordOverlap = chunkWordOverlap,
            qaContextWindowTokens = qaContextWindow,
            qaMaxSourceChunks = qaMaxSources,
            qaMaxResponseTokens = qaMaxTokens,
            qaTemperature = qaTemp,
            qaSystemPrompt = qaPrompt,
            qaPromptProfiles = qaPromptProfiles,
            qaFinalSystemPromptOverride = qaFinalSystemPromptOverride,
            qaNativeToolsEnabled = prefs.getBoolean(KEY_QA_NATIVE_TOOLS_ENABLED, DEFAULT_QA_NATIVE_TOOLS_ENABLED),
            qaParallelReadOnlyTools = prefs.getBoolean(KEY_QA_PARALLEL_READ_ONLY_TOOLS, DEFAULT_QA_PARALLEL_READ_ONLY_TOOLS),
            qaRollingCompactionEnabled = prefs.getBoolean(KEY_QA_ROLLING_COMPACTION_ENABLED, DEFAULT_QA_ROLLING_COMPACTION_ENABLED),
            qaStreamingPacingEnabled = prefs.getBoolean(KEY_QA_STREAMING_PACING_ENABLED, DEFAULT_QA_STREAMING_PACING_ENABLED),
            qaPrivacyPolicyMode = prefs.getString(KEY_QA_PRIVACY_POLICY_MODE, DEFAULT_QA_PRIVACY_POLICY_MODE)
                ?.uppercase()
                ?.takeIf { it in QA_PRIVACY_POLICY_OPTIONS }
                ?: DEFAULT_QA_PRIVACY_POLICY_MODE,
            qaMaxAgentIterations = prefs.getInt(KEY_QA_MAX_AGENT_ITERATIONS, DEFAULT_QA_MAX_AGENT_ITERATIONS)
                .coerceIn(MIN_QA_MAX_AGENT_ITERATIONS, MAX_QA_MAX_AGENT_ITERATIONS)
        )
    }

    fun saveAutoIndexEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AUTO_INDEX_ENABLED, enabled).apply()
    }

    fun saveIncludeAiDescribedMedia(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_INCLUDE_AI_DESCRIBED_MEDIA, enabled).apply()
    }

    fun saveIncludeOcrOrTranscriptOnlyMedia(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_INCLUDE_OCR_OR_TRANSCRIPT_ONLY_MEDIA, enabled).apply()
    }

    fun savePdfVisualCaptioningEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_PDF_VISUAL_CAPTIONING_ENABLED, enabled).apply()
    }

    fun saveIndexingTuning(
        context: Context,
        maxFileSizeMb: Int,
        maxChunksPerFile: Int,
        maxFilesPerPass: Int,
        extraExcludedFoldersRaw: String,
        extensionsRaw: String,
        chunkWordLimit: Int = DEFAULT_CHUNK_WORD_LIMIT_AUTO,
        chunkWordOverlap: Int = DEFAULT_CHUNK_WORD_OVERLAP
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cleanedExcluded = parseCommaList(extraExcludedFoldersRaw)
        val cleanedExts = parseExtensionList(extensionsRaw)
        prefs.edit().apply {
            putInt(KEY_MAX_FILE_SIZE_MB, maxFileSizeMb.coerceIn(MIN_FILE_SIZE_MB, MAX_FILE_SIZE_MB))
            putInt(KEY_MAX_CHUNKS_PER_FILE, maxChunksPerFile.coerceIn(MIN_CHUNKS_PER_FILE, MAX_CHUNKS_PER_FILE))
            putInt(KEY_MAX_FILES_PER_PASS, maxFilesPerPass.coerceIn(MIN_FILES_PER_PASS, MAX_FILES_PER_PASS))
            val validChunkLimit = if (chunkWordLimit in CHUNK_WORD_LIMIT_PRESETS) chunkWordLimit else DEFAULT_CHUNK_WORD_LIMIT_AUTO
            putInt(KEY_CHUNK_WORD_LIMIT, validChunkLimit)
            putInt(KEY_CHUNK_WORD_OVERLAP, chunkWordOverlap.coerceIn(MIN_CHUNK_WORD_OVERLAP, MAX_CHUNK_WORD_OVERLAP))
            if (cleanedExcluded.isEmpty()) {
                remove(KEY_EXTRA_EXCLUDED_FOLDERS)
            } else {
                putString(KEY_EXTRA_EXCLUDED_FOLDERS, cleanedExcluded.sorted().joinToString(", "))
            }
            if (cleanedExts.isEmpty() || cleanedExts == UnifiedKnowledgeIndexer.INDEXABLE_EXTENSIONS) {
                remove(KEY_CUSTOM_EXTENSIONS)
            } else {
                putString(KEY_CUSTOM_EXTENSIONS, cleanedExts.sorted().joinToString(", "))
            }
        }.apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
    }

    fun resetIndexingTuning(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_MAX_FILE_SIZE_MB)
            .remove(KEY_MAX_CHUNKS_PER_FILE)
            .remove(KEY_MAX_FILES_PER_PASS)
            .remove(KEY_EXTRA_EXCLUDED_FOLDERS)
            .remove(KEY_CUSTOM_EXTENSIONS)
            .remove(KEY_CHUNK_WORD_LIMIT)
            .remove(KEY_CHUNK_WORD_OVERLAP)
            .apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
    }

    fun saveQaTuning(
        context: Context,
        contextWindowTokens: Int,
        maxSourceChunks: Int,
        maxResponseTokens: Int,
        systemPrompt: String,
        temperature: Float = DEFAULT_QA_TEMPERATURE
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val validWindow = if (contextWindowTokens in QA_CONTEXT_WINDOW_PRESETS) {
            contextWindowTokens
        } else {
            DEFAULT_QA_CONTEXT_WINDOW_AUTO
        }
        val cleanPrompt = systemPrompt.trim()
        prefs.edit().apply {
            putInt(KEY_QA_CONTEXT_WINDOW, validWindow)
            putInt(KEY_QA_MAX_SOURCES, maxSourceChunks.coerceIn(MIN_QA_SOURCE_CHUNKS, MAX_QA_SOURCE_CHUNKS))
            putInt(KEY_QA_MAX_RESPONSE_TOKENS, maxResponseTokens.coerceIn(MIN_QA_RESPONSE_TOKENS, MAX_QA_RESPONSE_TOKENS))
            putFloat(
                KEY_QA_TEMPERATURE,
                temperature.takeIf { it.isFinite() }?.coerceIn(MIN_QA_TEMPERATURE, MAX_QA_TEMPERATURE)
                    ?: DEFAULT_QA_TEMPERATURE
            )
            if (cleanPrompt.isEmpty() || cleanPrompt == DEFAULT_QA_SYSTEM_PROMPT) {
                remove(KEY_QA_SYSTEM_PROMPT)
            } else {
                putString(KEY_QA_SYSTEM_PROMPT, cleanPrompt)
            }
        }.apply()
    }


    fun saveAgentEngineSettings(
        context: Context,
        nativeToolsEnabled: Boolean,
        parallelReadOnlyTools: Boolean,
        rollingCompactionEnabled: Boolean,
        streamingPacingEnabled: Boolean,
        privacyPolicyMode: String,
        maxAgentIterations: Int
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val normalizedPolicy = privacyPolicyMode.uppercase()
            .takeIf { it in QA_PRIVACY_POLICY_OPTIONS }
            ?: DEFAULT_QA_PRIVACY_POLICY_MODE
        prefs.edit()
            .putBoolean(KEY_QA_NATIVE_TOOLS_ENABLED, nativeToolsEnabled)
            .putBoolean(KEY_QA_PARALLEL_READ_ONLY_TOOLS, parallelReadOnlyTools)
            .putBoolean(KEY_QA_ROLLING_COMPACTION_ENABLED, rollingCompactionEnabled)
            .putBoolean(KEY_QA_STREAMING_PACING_ENABLED, streamingPacingEnabled)
            .putString(KEY_QA_PRIVACY_POLICY_MODE, normalizedPolicy)
            .putInt(
                KEY_QA_MAX_AGENT_ITERATIONS,
                maxAgentIterations.coerceIn(MIN_QA_MAX_AGENT_ITERATIONS, MAX_QA_MAX_AGENT_ITERATIONS)
            )
            .apply()
    }

    fun resetAgentEngineSettings(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_QA_NATIVE_TOOLS_ENABLED)
            .remove(KEY_QA_PARALLEL_READ_ONLY_TOOLS)
            .remove(KEY_QA_ROLLING_COMPACTION_ENABLED)
            .remove(KEY_QA_STREAMING_PACING_ENABLED)
            .remove(KEY_QA_PRIVACY_POLICY_MODE)
            .remove(KEY_QA_MAX_AGENT_ITERATIONS)
            .apply()
    }

    fun defaultPromptFor(profile: AskEmrePromptProfile): String = ""

    fun savePromptProfile(context: Context, profile: AskEmrePromptProfile, prompt: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cleanPrompt = prompt.trim()
        val key = if (profile == AskEmrePromptProfile.GLOBAL_INSTRUCTIONS) {
            KEY_QA_SYSTEM_PROMPT
        } else {
            KEY_QA_PROMPT_PREFIX + profile.storageKey
        }
        prefs.edit().apply {
            if (cleanPrompt.isEmpty()) {
                remove(key)
            } else {
                putString(key, cleanPrompt)
            }
        }.apply()
    }

    fun resetPromptProfile(context: Context, profile: AskEmrePromptProfile) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = if (profile == AskEmrePromptProfile.GLOBAL_INSTRUCTIONS) {
            KEY_QA_SYSTEM_PROMPT
        } else {
            KEY_QA_PROMPT_PREFIX + profile.storageKey
        }
        prefs.edit().remove(key).apply()
    }

    fun saveFinalSystemPromptOverride(context: Context, prompt: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cleanPrompt = prompt.trim()
        prefs.edit().apply {
            if (cleanPrompt.isEmpty()) {
                remove(KEY_QA_FINAL_SYSTEM_PROMPT_OVERRIDE)
            } else {
                putString(KEY_QA_FINAL_SYSTEM_PROMPT_OVERRIDE, cleanPrompt)
            }
        }.apply()
    }

    fun resetFinalSystemPromptOverride(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_QA_FINAL_SYSTEM_PROMPT_OVERRIDE).apply()
    }

    fun resetQaParameters(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_QA_CONTEXT_WINDOW)
            .remove(KEY_QA_MAX_SOURCES)
            .remove(KEY_QA_MAX_RESPONSE_TOKENS)
            .remove(KEY_QA_TEMPERATURE)
            .apply()
    }

    fun resetQaTuning(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_QA_CONTEXT_WINDOW)
            .remove(KEY_QA_MAX_SOURCES)
            .remove(KEY_QA_MAX_RESPONSE_TOKENS)
            .remove(KEY_QA_SYSTEM_PROMPT)
            .apply()
    }

    fun formatExtensions(extensions: Set<String>): String =
        extensions.sorted().joinToString(", ")

    fun formatExcludedFolders(folders: Set<String>): String =
        folders.sorted().joinToString(", ")

    fun parseCommaList(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return raw.split(',', ';', '\n')
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    fun parseExtensionList(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return raw.split(',', ';', ' ', '\n')
            .map { it.trim().trimStart('.').lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() && it.all { ch -> ch.isLetterOrDigit() } }
            .toSet()
    }
}

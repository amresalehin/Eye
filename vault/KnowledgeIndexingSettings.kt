package com.amresalehin.emregallery.pkm.vault

import android.content.Context
import java.util.Locale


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
    val qaFinalSystemPromptOverride: String = ""
) {
    fun promptFor(profile: AskEmrePromptProfile): String =
        if (profile == AskEmrePromptProfile.GLOBAL_INSTRUCTIONS) {
            qaSystemPrompt
        } else {
            qaPromptProfiles[profile].orEmpty()
        }

    val maxFileSizeBytes: Long
        get() = maxFileSizeMb.coerceIn(
            KnowledgeIndexingSettings.MIN_FILE_SIZE_MB,
            KnowledgeIndexingSettings.MAX_FILE_SIZE_MB
        ).toLong() * 1024L * 1024L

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

    const val MIN_FILE_SIZE_MB = 1
    const val DEFAULT_MAX_FILE_SIZE_MB = 15
    const val MAX_FILE_SIZE_MB = 500

    const val MIN_CHUNKS_PER_FILE = 8
    const val DEFAULT_MAX_CHUNKS_PER_FILE = UnifiedKnowledgeIndexer.MAX_CHUNKS_PER_FILE
    const val MAX_CHUNKS_PER_FILE = 4096

    const val DEFAULT_CHUNK_WORD_LIMIT_AUTO = 0
    val CHUNK_WORD_LIMIT_PRESETS: List<Int> = listOf(0, 150, 250, 400, 600, 1000, 1500)
    const val MIN_CHUNK_WORD_OVERLAP = 0
    const val DEFAULT_CHUNK_WORD_OVERLAP = 35
    const val MAX_CHUNK_WORD_OVERLAP = 400

    const val MIN_FILES_PER_PASS = 50
    const val DEFAULT_MAX_FILES_PER_PASS = 2000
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
            qaFinalSystemPromptOverride = qaFinalSystemPromptOverride
        )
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

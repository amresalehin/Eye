package com.amresalehin.emregallery.pkm

import android.content.Context
import java.util.Locale

data class KnowledgeIndexingConfig(
    val maxFileSizeMb: Int = KnowledgeIndexingSettings.DEFAULT_MAX_FILE_SIZE_MB,
    val maxChunksPerFile: Int = KnowledgeIndexingSettings.DEFAULT_MAX_CHUNKS_PER_FILE,
    val maxFilesPerPass: Int = KnowledgeIndexingSettings.DEFAULT_MAX_FILES_PER_PASS,
    val extraExcludedFolders: Set<String> = emptySet(),
    val customExtensions: Set<String>? = null,
    val qaContextWindowTokens: Int = KnowledgeIndexingSettings.DEFAULT_QA_CONTEXT_WINDOW_AUTO,
    val qaMaxSourceChunks: Int = KnowledgeIndexingSettings.DEFAULT_QA_MAX_SOURCE_CHUNKS,
    val qaMaxResponseTokens: Int = KnowledgeIndexingSettings.DEFAULT_QA_MAX_RESPONSE_TOKENS,
    val qaSystemPrompt: String = KnowledgeIndexingSettings.DEFAULT_QA_SYSTEM_PROMPT
) {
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
    private const val KEY_QA_CONTEXT_WINDOW = "kb_qa_context_window"
    private const val KEY_QA_MAX_SOURCES = "kb_qa_max_sources"
    private const val KEY_QA_MAX_RESPONSE_TOKENS = "kb_qa_max_response_tokens"
    private const val KEY_QA_SYSTEM_PROMPT = "kb_qa_system_prompt"

    const val MIN_FILE_SIZE_MB = 1
    const val DEFAULT_MAX_FILE_SIZE_MB = 15
    const val MAX_FILE_SIZE_MB = 100

    const val MIN_CHUNKS_PER_FILE = 8
    const val DEFAULT_MAX_CHUNKS_PER_FILE = UnifiedKnowledgeIndexer.MAX_CHUNKS_PER_FILE
    const val MAX_CHUNKS_PER_FILE = 128

    const val MIN_FILES_PER_PASS = 50
    const val DEFAULT_MAX_FILES_PER_PASS = 2000
    const val MAX_FILES_PER_PASS = 10000

    const val DEFAULT_QA_CONTEXT_WINDOW_AUTO = 0
    val QA_CONTEXT_WINDOW_PRESETS: List<Int> = listOf(0, 512, 1024, 2048, 4096)

    const val MIN_QA_SOURCE_CHUNKS = 2
    const val DEFAULT_QA_MAX_SOURCE_CHUNKS = 5
    const val MAX_QA_SOURCE_CHUNKS = 10

    const val MIN_QA_RESPONSE_TOKENS = 128
    const val DEFAULT_QA_MAX_RESPONSE_TOKENS = 256
    const val MAX_QA_RESPONSE_TOKENS = 1024

    const val DEFAULT_QA_SYSTEM_PROMPT =
        "You are Emre, a helpful personal AI assistant built into Emre Gallery. Answer clearly and accurately, using Markdown when it improves readability. Use relevant Vault context and attached documents when provided, cite supporting sources with [1], [2], etc., and never invent facts or citations. When the user asks beyond the available documents, distinguish general knowledge from information found in their files."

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

        val qaContextWindow = prefs.getInt(KEY_QA_CONTEXT_WINDOW, DEFAULT_QA_CONTEXT_WINDOW_AUTO)
            .let { if (it in QA_CONTEXT_WINDOW_PRESETS) it else DEFAULT_QA_CONTEXT_WINDOW_AUTO }
        val qaMaxSources = prefs.getInt(KEY_QA_MAX_SOURCES, DEFAULT_QA_MAX_SOURCE_CHUNKS)
            .coerceIn(MIN_QA_SOURCE_CHUNKS, MAX_QA_SOURCE_CHUNKS)
        val qaMaxTokens = prefs.getInt(KEY_QA_MAX_RESPONSE_TOKENS, DEFAULT_QA_MAX_RESPONSE_TOKENS)
            .coerceIn(MIN_QA_RESPONSE_TOKENS, MAX_QA_RESPONSE_TOKENS)
        val qaPrompt = prefs.getString(KEY_QA_SYSTEM_PROMPT, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_QA_SYSTEM_PROMPT

        return KnowledgeIndexingConfig(
            maxFileSizeMb = maxSizeMb,
            maxChunksPerFile = maxChunks,
            maxFilesPerPass = maxFiles,
            extraExcludedFolders = extraExcluded,
            customExtensions = customExts,
            qaContextWindowTokens = qaContextWindow,
            qaMaxSourceChunks = qaMaxSources,
            qaMaxResponseTokens = qaMaxTokens,
            qaSystemPrompt = qaPrompt
        )
    }

    fun saveIndexingTuning(
        context: Context,
        maxFileSizeMb: Int,
        maxChunksPerFile: Int,
        maxFilesPerPass: Int,
        extraExcludedFoldersRaw: String,
        extensionsRaw: String
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cleanedExcluded = parseCommaList(extraExcludedFoldersRaw)
        val cleanedExts = parseExtensionList(extensionsRaw)
        prefs.edit().apply {
            putInt(KEY_MAX_FILE_SIZE_MB, maxFileSizeMb.coerceIn(MIN_FILE_SIZE_MB, MAX_FILE_SIZE_MB))
            putInt(KEY_MAX_CHUNKS_PER_FILE, maxChunksPerFile.coerceIn(MIN_CHUNKS_PER_FILE, MAX_CHUNKS_PER_FILE))
            putInt(KEY_MAX_FILES_PER_PASS, maxFilesPerPass.coerceIn(MIN_FILES_PER_PASS, MAX_FILES_PER_PASS))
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
            .apply()
        KnowledgeLinkEvents.notifyChanged()
    }

    fun saveQaTuning(
        context: Context,
        contextWindowTokens: Int,
        maxSourceChunks: Int,
        maxResponseTokens: Int,
        systemPrompt: String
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
            if (cleanPrompt.isEmpty() || cleanPrompt == DEFAULT_QA_SYSTEM_PROMPT) {
                remove(KEY_QA_SYSTEM_PROMPT)
            } else {
                putString(KEY_QA_SYSTEM_PROMPT, cleanPrompt)
            }
        }.apply()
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

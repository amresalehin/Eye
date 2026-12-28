package com.amresalehin.emregallery.core.preferences

import android.content.Context

/**
 * User-configurable limits and budgets across Emre's AI, OCR, Knowledge Graph, Gallery,
 * Speech, and Browser subsystems.
 *
 * Convention: `0` means **Unlimited** (`Int.MAX_VALUE` via [resolveLimit]).
 * All defaults match the user-finalized uncapped / maxed-out / generous-cloud profile.
 */
data class EmreLimitsConfig(
    // Ask Emre context & tool budgets
    val qaCloudHistoryCharBudget: Int = DEFAULT_QA_CLOUD_HISTORY_CHARS,
    val qaToolReadMaxChars: Int = DEFAULT_QA_TOOL_READ_CHARS,
    val qaMaxAttachmentChars: Int = DEFAULT_QA_MAX_ATTACHMENT_CHARS,
    // Deep Research
    val deepResearchMaxIterations: Int = DEFAULT_DEEP_RESEARCH_ITERATIONS,
    val deepResearchMaxSources: Int = DEFAULT_DEEP_RESEARCH_SOURCES,
    val deepResearchSnippetChars: Int = DEFAULT_DEEP_RESEARCH_SNIPPET_CHARS,
    val deepResearchMaxTokens: Int = DEFAULT_DEEP_RESEARCH_MAX_TOKENS,
    // OCR & Indexing
    val pdfOcrMaxPages: Int = DEFAULT_PDF_OCR_MAX_PAGES,
    val ocrBackgroundMaxItems: Int = DEFAULT_OCR_BACKGROUND_MAX_ITEMS,
    // Knowledge Graph
    val kgMaxChunksPerDoc: Int = DEFAULT_KG_MAX_CHUNKS_PER_DOC,
    val kgExtractionMaxTokens: Int = DEFAULT_KG_EXTRACTION_MAX_TOKENS,
    val kgMaxTraversalDepth: Int = DEFAULT_KG_MAX_TRAVERSAL_DEPTH,
    // Gallery, Speech & Browser retention
    val galleryAgentMaxRows: Int = DEFAULT_GALLERY_AGENT_MAX_ROWS,
    val speechMaxTranscripts: Int = DEFAULT_SPEECH_MAX_TRANSCRIPTS,
    val browserMaxHistory: Int = DEFAULT_BROWSER_MAX_HISTORY
) {
    companion object {
        const val UNLIMITED = 0

        const val DEFAULT_QA_CLOUD_HISTORY_CHARS = 128_000
        const val DEFAULT_QA_TOOL_READ_CHARS = 64_000
        const val DEFAULT_QA_MAX_ATTACHMENT_CHARS = UNLIMITED

        const val DEFAULT_DEEP_RESEARCH_ITERATIONS = 15
        const val DEFAULT_DEEP_RESEARCH_SOURCES = 128
        const val DEFAULT_DEEP_RESEARCH_SNIPPET_CHARS = 8_000
        const val DEFAULT_DEEP_RESEARCH_MAX_TOKENS = 16_384

        const val DEFAULT_PDF_OCR_MAX_PAGES = UNLIMITED
        const val DEFAULT_OCR_BACKGROUND_MAX_ITEMS = UNLIMITED

        const val DEFAULT_KG_MAX_CHUNKS_PER_DOC = UNLIMITED
        const val DEFAULT_KG_EXTRACTION_MAX_TOKENS = 4_096
        const val DEFAULT_KG_MAX_TRAVERSAL_DEPTH = UNLIMITED

        const val DEFAULT_GALLERY_AGENT_MAX_ROWS = UNLIMITED
        const val DEFAULT_SPEECH_MAX_TRANSCRIPTS = UNLIMITED
        const val DEFAULT_BROWSER_MAX_HISTORY = UNLIMITED

        val QA_HISTORY_PRESETS = listOf(24_000, 48_000, 128_000, UNLIMITED)
        val QA_TOOL_READ_PRESETS = listOf(12_000, 32_000, 64_000, UNLIMITED)
        val QA_ATTACHMENT_PRESETS = listOf(12_000, 64_000, UNLIMITED)

        val DEEP_RESEARCH_ITERATION_PRESETS = listOf(3, 5, 10, 15)
        val DEEP_RESEARCH_SOURCE_PRESETS = listOf(16, 32, 64, 128, UNLIMITED)
        val DEEP_RESEARCH_SNIPPET_PRESETS = listOf(1_500, 4_000, 8_000, UNLIMITED)
        val DEEP_RESEARCH_TOKEN_PRESETS = listOf(4_096, 8_192, 16_384, 32_768)

        val PDF_OCR_PAGE_PRESETS = listOf(10, 50, 200, UNLIMITED)
        val OCR_BACKGROUND_BATCH_PRESETS = listOf(60, 250, 1_000, UNLIMITED)

        val KG_CHUNK_PRESETS = listOf(8, 32, 128, UNLIMITED)
        val KG_TOKEN_PRESETS = listOf(1_024, 2_048, 4_096, 8_192)
        val KG_DEPTH_PRESETS = listOf(3, 6, 12, UNLIMITED)

        val GALLERY_ROW_PRESETS = listOf(2_000, 10_000, 50_000, UNLIMITED)
        val RETENTION_PRESETS = listOf(200, 1_000, 5_000, UNLIMITED)

        fun resolveLimit(value: Int): Int = if (value <= 0) Int.MAX_VALUE else value

        fun formatLimitLabel(value: Int, suffix: String = ""): String {
            if (value <= 0) return "Unlimited"
            val formatted = when {
                value >= 1_000 && value % 1_000 == 0 -> "${value / 1_000}k"
                value >= 1_024 && value % 1_024 == 0 -> "${value / 1_024}k"
                else -> value.toString()
            }
            return if (suffix.isBlank()) formatted else "$formatted $suffix"
        }
    }
}

object EmreLimitsStore {

    private const val PREFS_NAME = "emre_configurable_limits"

    private const val KEY_QA_HISTORY_CHARS = "qa_cloud_history_chars"
    private const val KEY_QA_TOOL_READ_CHARS = "qa_tool_read_chars"
    private const val KEY_QA_ATTACHMENT_CHARS = "qa_attachment_chars"
    private const val KEY_DR_ITERS = "dr_max_iters"
    private const val KEY_DR_SOURCES = "dr_max_sources"
    private const val KEY_DR_SNIPPET = "dr_snippet_chars"
    private const val KEY_DR_TOKENS = "dr_max_tokens"
    private const val KEY_PDF_OCR_PAGES = "pdf_ocr_max_pages"
    private const val KEY_OCR_BG_ITEMS = "ocr_bg_max_items"
    private const val KEY_KG_CHUNKS = "kg_max_chunks"
    private const val KEY_KG_TOKENS = "kg_max_tokens"
    private const val KEY_KG_DEPTH = "kg_max_depth"
    private const val KEY_GALLERY_ROWS = "gallery_max_rows"
    private const val KEY_SPEECH_RECORDS = "speech_max_records"
    private const val KEY_BROWSER_HISTORY = "browser_max_history"

    @Volatile
    private var cached: EmreLimitsConfig? = null

    fun load(context: Context): EmreLimitsConfig {
        cached?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val loaded = EmreLimitsConfig(
            qaCloudHistoryCharBudget = prefs.getInt(KEY_QA_HISTORY_CHARS, EmreLimitsConfig.DEFAULT_QA_CLOUD_HISTORY_CHARS).coerceAtLeast(0),
            qaToolReadMaxChars = prefs.getInt(KEY_QA_TOOL_READ_CHARS, EmreLimitsConfig.DEFAULT_QA_TOOL_READ_CHARS).coerceAtLeast(0),
            qaMaxAttachmentChars = prefs.getInt(KEY_QA_ATTACHMENT_CHARS, EmreLimitsConfig.DEFAULT_QA_MAX_ATTACHMENT_CHARS).coerceAtLeast(0),
            deepResearchMaxIterations = prefs.getInt(KEY_DR_ITERS, EmreLimitsConfig.DEFAULT_DEEP_RESEARCH_ITERATIONS).coerceAtLeast(1),
            deepResearchMaxSources = prefs.getInt(KEY_DR_SOURCES, EmreLimitsConfig.DEFAULT_DEEP_RESEARCH_SOURCES).coerceAtLeast(0),
            deepResearchSnippetChars = prefs.getInt(KEY_DR_SNIPPET, EmreLimitsConfig.DEFAULT_DEEP_RESEARCH_SNIPPET_CHARS).coerceAtLeast(0),
            deepResearchMaxTokens = prefs.getInt(KEY_DR_TOKENS, EmreLimitsConfig.DEFAULT_DEEP_RESEARCH_MAX_TOKENS).coerceAtLeast(256),
            pdfOcrMaxPages = prefs.getInt(KEY_PDF_OCR_PAGES, EmreLimitsConfig.DEFAULT_PDF_OCR_MAX_PAGES).coerceAtLeast(0),
            ocrBackgroundMaxItems = prefs.getInt(KEY_OCR_BG_ITEMS, EmreLimitsConfig.DEFAULT_OCR_BACKGROUND_MAX_ITEMS).coerceAtLeast(0),
            kgMaxChunksPerDoc = prefs.getInt(KEY_KG_CHUNKS, EmreLimitsConfig.DEFAULT_KG_MAX_CHUNKS_PER_DOC).coerceAtLeast(0),
            kgExtractionMaxTokens = prefs.getInt(KEY_KG_TOKENS, EmreLimitsConfig.DEFAULT_KG_EXTRACTION_MAX_TOKENS).coerceAtLeast(256),
            kgMaxTraversalDepth = prefs.getInt(KEY_KG_DEPTH, EmreLimitsConfig.DEFAULT_KG_MAX_TRAVERSAL_DEPTH).coerceAtLeast(0),
            galleryAgentMaxRows = prefs.getInt(KEY_GALLERY_ROWS, EmreLimitsConfig.DEFAULT_GALLERY_AGENT_MAX_ROWS).coerceAtLeast(0),
            speechMaxTranscripts = prefs.getInt(KEY_SPEECH_RECORDS, EmreLimitsConfig.DEFAULT_SPEECH_MAX_TRANSCRIPTS).coerceAtLeast(0),
            browserMaxHistory = prefs.getInt(KEY_BROWSER_HISTORY, EmreLimitsConfig.DEFAULT_BROWSER_MAX_HISTORY).coerceAtLeast(0)
        )
        cached = loaded
        return loaded
    }

    fun update(context: Context, transform: (EmreLimitsConfig) -> EmreLimitsConfig): EmreLimitsConfig {
        val next = transform(load(context))
        save(context, next)
        return next
    }

    fun save(context: Context, config: EmreLimitsConfig) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt(KEY_QA_HISTORY_CHARS, config.qaCloudHistoryCharBudget.coerceAtLeast(0))
            .putInt(KEY_QA_TOOL_READ_CHARS, config.qaToolReadMaxChars.coerceAtLeast(0))
            .putInt(KEY_QA_ATTACHMENT_CHARS, config.qaMaxAttachmentChars.coerceAtLeast(0))
            .putInt(KEY_DR_ITERS, config.deepResearchMaxIterations.coerceAtLeast(1))
            .putInt(KEY_DR_SOURCES, config.deepResearchMaxSources.coerceAtLeast(0))
            .putInt(KEY_DR_SNIPPET, config.deepResearchSnippetChars.coerceAtLeast(0))
            .putInt(KEY_DR_TOKENS, config.deepResearchMaxTokens.coerceAtLeast(256))
            .putInt(KEY_PDF_OCR_PAGES, config.pdfOcrMaxPages.coerceAtLeast(0))
            .putInt(KEY_OCR_BG_ITEMS, config.ocrBackgroundMaxItems.coerceAtLeast(0))
            .putInt(KEY_KG_CHUNKS, config.kgMaxChunksPerDoc.coerceAtLeast(0))
            .putInt(KEY_KG_TOKENS, config.kgExtractionMaxTokens.coerceAtLeast(256))
            .putInt(KEY_KG_DEPTH, config.kgMaxTraversalDepth.coerceAtLeast(0))
            .putInt(KEY_GALLERY_ROWS, config.galleryAgentMaxRows.coerceAtLeast(0))
            .putInt(KEY_SPEECH_RECORDS, config.speechMaxTranscripts.coerceAtLeast(0))
            .putInt(KEY_BROWSER_HISTORY, config.browserMaxHistory.coerceAtLeast(0))
            .apply()
        cached = config
    }

    fun reset(context: Context): EmreLimitsConfig {
        val defaults = EmreLimitsConfig()
        save(context, defaults)
        return defaults
    }

    internal fun clearMemoryCacheForTests() {
        cached = null
    }
}

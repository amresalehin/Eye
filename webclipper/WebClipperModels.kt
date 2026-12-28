package com.amresalehin.emregallery.pkm.webclipper

import java.io.File
import java.util.Locale
import java.util.UUID
import com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec

enum class DuplicateClipPolicy(val key: String, val label: String, val description: String) {
    OVERWRITE(
        key = "overwrite",
        label = "Refresh existing",
        description = "Re-clipping a saved URL updates the existing Markdown note while preserving highlights"
    ),
    SKIP(
        key = "skip",
        label = "Skip duplicate",
        description = "Keep the existing clip and notify that the URL is already saved"
    );

    companion object {
        fun fromKey(raw: String?): DuplicateClipPolicy =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: OVERWRITE
    }
}

enum class ReaderFontOption(val key: String, val label: String) {
    SANS("sans", "Sans"),
    SERIF("serif", "Serif"),
    MONO("mono", "Mono");

    companion object {
        fun fromKey(raw: String?): ReaderFontOption =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: SERIF
    }
}

enum class ReaderThemeOption(val key: String, val label: String) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    SEPIA("sepia", "Sepia"),
    DARK("dark", "Dark");

    companion object {
        fun fromKey(raw: String?): ReaderThemeOption =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: SYSTEM
    }
}

data class ReaderTypographyPrefs(
    val font: ReaderFontOption = ReaderFontOption.SERIF,
    val fontSizeSp: Float = 16f,
    val lineHeightMultiplier: Float = 1.55f,
    val theme: ReaderThemeOption = ReaderThemeOption.SYSTEM
)

enum class BookmarkSearchMode(val key: String, val label: String) {
    KEYWORD("keyword", "Keyword"),
    HYBRID("hybrid", "All"),
    SEMANTIC("semantic", "Semantic");

    companion object {
        fun fromKey(raw: String?): BookmarkSearchMode =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: HYBRID
    }
}

enum class WebClipRuleTrigger(val key: String, val label: String) {
    ON_SAVE("on_save", "On Save"),
    ON_TAG_CHANGE("on_tag_change", "On Tag Change"),
    ON_ARCHIVE("on_archive", "On Archive");

    companion object {
        fun fromKey(raw: String?): WebClipRuleTrigger =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: ON_SAVE
    }
}

data class BookmarkList(
    val id: String = UUID.randomUUID().toString().replace("-", ""),
    val name: String,
    val parentId: String? = null
)

data class SmartBookmarkList(
    val id: String = UUID.randomUUID().toString().replace("-", ""),
    val name: String,
    val query: String = "",
    val tag: String? = null,
    val clipType: String? = null,
    val unreadOnly: Boolean = false,
    val pinnedOnly: Boolean = false,
    val maxReadingMinutes: Int? = null
)

data class WebClipRule(
    val id: String = UUID.randomUUID().toString().replace("-", ""),
    val urlContains: String = "",
    val addTags: List<String> = emptyList(),
    val autoPin: Boolean = false,
    val trigger: WebClipRuleTrigger = WebClipRuleTrigger.ON_SAVE,
    val titleContains: String = "",
    val hasTag: String = "",
    val clipTypeFilter: String? = null,
    val addToListId: String? = null,
    val autoArchive: Boolean = false,
    val saveOfflineArchive: Boolean = false
)

const val DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT = ""

const val DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT = """Analyze the bellow content and return ONLY valid JSON in this exact schema:
{
"description": "Return a detailed discussion on the content of the supplied material, do not summarize. Discuss it in detail",
"tags":[Return relevant tags suitable with the material separated by comma]
}

Title: {{title}}
Article content:
{{content}}"""

internal fun normalizeBookmarkAiEnrichmentPrompt(prompt: String?): String {
    val source = prompt?.takeIf { it.isNotBlank() } ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
    return source
        .replace(
            Regex(""",\s*"category"\s*:\s*"one of \[\{\{categories\}\}\]""", RegexOption.IGNORE_CASE),
            ""
        )
        .replace("{{categories}}", "")
}

internal const val DEFAULT_BOOKMARK_AI_ENRICHMENT_TIMEOUT_MS = 120_000L
internal const val DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE = 0.15f
internal const val DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS = 2048
internal const val DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS = 0
internal const val DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS = 6

internal fun normalizeBookmarkAiSettings(settings: WebClipperSettings): WebClipperSettings =
    settings.copy(
        aiEnrichmentTimeoutMs = settings.aiEnrichmentTimeoutMs.coerceIn(15_000L, 600_000L),
        aiEnrichmentTemperature = settings.aiEnrichmentTemperature
            .takeIf { it.isFinite() }
            ?.coerceIn(0f, 2f)
            ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE,
        aiEnrichmentMaxTokens = settings.aiEnrichmentMaxTokens.coerceAtLeast(128),
        aiEnrichmentMaxExcerptChars = settings.aiEnrichmentMaxExcerptChars.coerceAtLeast(0),
        aiEnrichmentMaxTags = settings.aiEnrichmentMaxTags.coerceIn(1, 200)
    )

internal fun normalizeBookmarkTag(raw: String): String? =
    TagSpacesSidecarCodec.sanitizeTagTitle(raw.trim().trimStart('#'))

internal fun normalizeBookmarkTags(rawTags: Iterable<String>): List<String> {
    val unique = LinkedHashMap<String, String>()
    rawTags.forEach { raw ->
        val clean = normalizeBookmarkTag(raw) ?: return@forEach
        unique.putIfAbsent(clean.lowercase(Locale.ROOT), clean)
    }
    return unique.values.toList()
}

internal fun mergeBookmarkAiTags(
    existingTags: List<String>,
    existingAiTags: List<String>,
    suggestedAiTags: List<String>
): Pair<List<String>, List<String>> {
    val tagsByKey = LinkedHashMap<String, String>()
    val aiKeys = LinkedHashSet<String>()

    normalizeBookmarkTags(existingTags).forEach { tag ->
        tagsByKey.putIfAbsent(tag.lowercase(Locale.ROOT), tag)
    }
    normalizeBookmarkTags(existingAiTags).forEach { tag ->
        val key = tag.lowercase(Locale.ROOT)
        tagsByKey.putIfAbsent(key, tag)
        aiKeys.add(key)
    }
    normalizeBookmarkTags(suggestedAiTags).forEach { normalized ->
        val tag = normalized.lowercase(Locale.ROOT)
        val key = tag.lowercase(Locale.ROOT)
        if (!tagsByKey.containsKey(key)) {
            tagsByKey[key] = tag
            aiKeys.add(key)
        }
    }
    return tagsByKey.values.toList() to aiKeys.mapNotNull(tagsByKey::get)
}

data class WebClipperSettings(
    val duplicatePolicy: DuplicateClipPolicy = DuplicateClipPolicy.OVERWRITE,
    val searchMode: BookmarkSearchMode = BookmarkSearchMode.HYBRID,
    val autoAiEnrichment: Boolean = true,
    val aiEnrichmentSystemPrompt: String = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT,
    val aiEnrichmentPrompt: String = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT,
    val aiEnrichmentFinalPromptOverride: String = "",
    val aiEnrichmentIncludeExistingTags: Boolean = false,
    val aiEnrichmentTimeoutMs: Long = DEFAULT_BOOKMARK_AI_ENRICHMENT_TIMEOUT_MS,
    val aiEnrichmentTemperature: Float = DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE,
    val aiEnrichmentMaxTokens: Int = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS,
    val aiEnrichmentMaxExcerptChars: Int = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS,
    val aiEnrichmentMaxTags: Int = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS,
    val saveOfflineArchive: Boolean = false,
    val downloadImagesOffline: Boolean = true,
    val autoArchiveOnRead: Boolean = false,
    val useBrowserCookies: Boolean = true,
    val rules: List<WebClipRule> = defaultRules(),
    val lists: List<BookmarkList> = emptyList(),
    val smartLists: List<SmartBookmarkList> = emptyList()
) {
    companion object {
        fun defaultRules(): List<WebClipRule> = listOf(
            WebClipRule(id = "rule_github", urlContains = "github.com", addTags = listOf("github", "code")),
            WebClipRule(id = "rule_youtube", urlContains = "youtube.com", addTags = listOf("video")),
            WebClipRule(id = "rule_arxiv", urlContains = "arxiv.org", addTags = listOf("paper", "research"))
        )
    }
}

data class WebClipRecord(
    val file: File,
    val id: String,
    val title: String,
    val url: String?,
    val canonicalUrl: String?,
    val domain: String,
    val summary: String?,
    val author: String?,
    val siteName: String?,
    val thumbnailUrl: String?,
    val archivePath: String?,
    val isPinned: Boolean,
    val isArchived: Boolean,
    val isVideo: Boolean,
    val readingMinutes: Int,
    val tags: List<String>,
    val createdMillis: Long,
    val sizeBytes: Long,
    val isRead: Boolean = false,
    val readingProgress: Float = 0f,
    val publishedIso: String? = null,
    val clipStatus: String = "ready",
    val highlightsCount: Int = 0,
    val clipType: String = "link",
    val aiTags: List<String> = emptyList(),
    val aiEnriched: Boolean = false,
    val listIds: List<String> = emptyList()
)

data class ExtractedWebPage(
    val title: String?,
    val description: String?,
    val imageUrl: String?,
    val author: String?,
    val siteName: String?,
    val markdown: String,
    val publishedIso: String? = null
)

data class BookmarkImportResult(
    val importedCount: Int,
    val skippedDuplicates: Int,
    val queuedForEnrichment: Int
)

data class TagTidyPlan(
    val merges: Map<String, String>,
    val affectedClipCount: Int
)

data class TagTidyResult(
    val mergedTagCount: Int,
    val updatedClipCount: Int,
    val previousTagsByPath: Map<String, List<String>> = emptyMap()
)

data class ParsedNetscapeBookmark(
    val url: String,
    val title: String,
    val folderPath: List<String>,
    val addDateSeconds: Long?,
    val tags: List<String>
)

data class WaybackLookupResult(
    val available: Boolean,
    val snapshotUrl: String?,
    val timestamp: String?,
    val saveUrl: String
)

data class GitHubRepoMetadata(
    val fullName: String,
    val description: String?,
    val stars: Int,
    val forks: Int,
    val language: String?,
    val topics: List<String>
)

sealed interface WebClipResult {
    data class Saved(val record: WebClipRecord, val updatedExisting: Boolean) : WebClipResult
    data class DuplicateSkipped(val existing: WebClipRecord) : WebClipResult
    data class Failed(val message: String) : WebClipResult
}

package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.amresalehin.emregallery.intelligence.ask.AiChatMessage
import com.amresalehin.emregallery.intelligence.ask.CustomAiClient
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.browser.downloader.GalleryDlEngine
import com.amresalehin.emregallery.browser.downloader.GalleryDlOptions
import com.amresalehin.emregallery.core.storage.OkHttpDownloader
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer
import com.amresalehin.emregallery.intelligence.ocr.MlKitOcr
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max
import com.amresalehin.emregallery.pkm.vault.AskLlmEngineMode
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkStore
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.pkm.vault.VaultGroundedQaEngine
import com.amresalehin.emregallery.pkm.vault.VaultNoteMetadata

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
internal const val MIN_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS = 128
internal const val MAX_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS = 32_768
internal const val MIN_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS = 1_000
internal const val MAX_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS = 100_000
internal const val MAX_BOOKMARK_AI_ENRICHMENT_MAX_TAGS = 30

internal fun normalizeBookmarkAiSettings(settings: WebClipperSettings): WebClipperSettings =
    settings.copy(
        aiEnrichmentTimeoutMs = settings.aiEnrichmentTimeoutMs.coerceIn(15_000L, 600_000L),
        aiEnrichmentTemperature = settings.aiEnrichmentTemperature
            .takeIf { it.isFinite() }
            ?.coerceIn(0f, 2f)
            ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE,
        aiEnrichmentMaxTokens = settings.aiEnrichmentMaxTokens.coerceIn(
            MIN_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS,
            MAX_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS
        ),
        aiEnrichmentMaxExcerptChars = settings.aiEnrichmentMaxExcerptChars
            .let { if (it == 0) 0 else it.coerceIn(
                MIN_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS,
                MAX_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS
            ) },
        aiEnrichmentMaxTags = settings.aiEnrichmentMaxTags.coerceIn(1, MAX_BOOKMARK_AI_ENRICHMENT_MAX_TAGS)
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

/**
 * Local-first Read-It-Later & Web Clipper engine modeled on Omnivore + obsidian-readitlater +
 * Karakeep on top of Emre's plain Markdown Vault + Ask Emre RAG.
 */
object WebClipperEngine {

    private const val PREFS_NAME = "emre_web_clipper_prefs"
    private const val KEY_DUPLICATE_POLICY = "duplicate_policy"
    private const val KEY_SEARCH_MODE = "search_mode"
    private const val KEY_AUTO_AI = "auto_ai_enrichment"
    private const val KEY_AI_ENRICHMENT_SYSTEM_PROMPT = "ai_enrichment_system_prompt"
    private const val KEY_AI_ENRICHMENT_PROMPT = "ai_enrichment_prompt"
    private const val KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE = "ai_enrichment_final_prompt_override"
    private const val KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS = "ai_enrichment_include_existing_tags"
    private const val KEY_AI_ENRICHMENT_TIMEOUT_MS = "ai_enrichment_timeout_ms"
    private const val KEY_AI_ENRICHMENT_TEMPERATURE = "ai_enrichment_temperature"
    private const val KEY_AI_ENRICHMENT_MAX_TOKENS = "ai_enrichment_max_tokens"
    private const val KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS = "ai_enrichment_max_excerpt_chars"
    private const val KEY_AI_ENRICHMENT_MAX_TAGS = "ai_enrichment_max_tags"
    private const val KEY_BOOKMARK_CATEGORY_MIGRATION = "bookmark_category_migration_v1"
    private const val KEY_SAVE_ARCHIVE = "save_offline_archive"
    private const val KEY_DOWNLOAD_IMAGES_OFFLINE = "download_images_offline"
    private const val KEY_AUTO_ARCHIVE_ON_READ = "auto_archive_on_read"
    private const val KEY_USE_BROWSER_COOKIES = "use_browser_cookies"
    private const val KEY_RULES_JSON = "auto_rules_json"
    private const val KEY_LISTS_JSON = "bookmark_lists_json"
    private const val KEY_SMART_LISTS_JSON = "bookmark_smart_lists_json"
    private const val KEY_READER_FONT = "reader_font"
    private const val KEY_READER_FONT_SIZE = "reader_font_size"
    private const val KEY_READER_LINE_HEIGHT = "reader_line_height"
    private const val KEY_READER_THEME = "reader_theme"
    private const val MAX_FETCH_BYTES = 25 * 1024 * 1024
    private const val MAX_CLIP_MARKDOWN_CHARS = Int.MAX_VALUE

    private val TRACKING_QUERY_PARAMS = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid",
        "si", "igsh", "igshid", "ref", "ref_src", "ref_url",
        "spm", "feature", "yclid", "_hsenc", "_hsmi", "mkt_tok"
    )

    private val VIDEO_DOMAINS = setOf(
        "youtube.com", "youtu.be", "m.youtube.com", "vimeo.com",
        "tiktok.com", "vm.tiktok.com", "twitch.tv", "dailymotion.com"
    )

    private val _settingsFlow = MutableStateFlow(WebClipperSettings())
    val settingsFlow: StateFlow<WebClipperSettings> = _settingsFlow.asStateFlow()

    private val _readerPrefsFlow = MutableStateFlow(ReaderTypographyPrefs())
    val readerPrefsFlow: StateFlow<ReaderTypographyPrefs> = _readerPrefsFlow.asStateFlow()

    private val _clipsVersion = MutableStateFlow(0L)
    val clipsVersion: StateFlow<Long> = _clipsVersion.asStateFlow()

    // Fast in-memory metadata cache keyed by absolutePath -> (fingerprint, WebClipRecord)
    private val clipCache = ConcurrentHashMap<String, Pair<String, WebClipRecord>>()
    private val canonicalPathIndex = ConcurrentHashMap<String, String>()

    @Volatile
    private var settingsInitialized = false

    @Volatile
    private var readerPrefsInitialized = false

    private val safePublicDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val cleanHost = hostname.trim().lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]")
            if (cleanHost.isBlank() || cleanHost == "localhost" || cleanHost.endsWith(".localhost") ||
                cleanHost.endsWith(".local") || cleanHost.endsWith(".internal")
            ) {
                throw UnknownHostException("Blocked non-public host: $hostname")
            }
            val resolved = Dns.SYSTEM.lookup(hostname)
            if (resolved.isEmpty() || resolved.any { !isPublicInetAddress(it) }) {
                throw UnknownHostException("Blocked non-public IP for host: $hostname")
            }
            return resolved
        }
    }

    private val readOnlyBrowserCookieJar = object : CookieJar {
        override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) {
            // Read-only: background clipping must never mutate the in-app browser's CookieManager.
        }

        override fun loadForRequest(url: okhttp3.HttpUrl): List<okhttp3.Cookie> =
            OkHttpDownloader.sharedCookieJar.loadForRequest(url)
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .dns(safePublicDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    private val browserCookieHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(readOnlyBrowserCookieJar)
            .dns(safePublicDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    internal fun activeHttpClient(useBrowserCookies: Boolean): OkHttpClient =
        if (useBrowserCookies) browserCookieHttpClient else httpClient

    internal enum class UrlSafetyCheck {
        SAFE,
        BLOCKED_UNSAFE,
        DNS_ERROR
    }

    internal fun checkPublicHttpUrl(rawUrl: String): UrlSafetyCheck {
        if (!isSafePublicHttpUrlSyntax(rawUrl)) return UrlSafetyCheck.BLOCKED_UNSAFE
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return UrlSafetyCheck.BLOCKED_UNSAFE
        val host = uri.host?.trim()?.lowercase(Locale.ROOT)?.removePrefix("[")?.removeSuffix("]")
            ?: return UrlSafetyCheck.BLOCKED_UNSAFE
        parseLiteralIpBytes(host)?.let { bytes ->
            return if (isPublicIpBytes(bytes)) UrlSafetyCheck.SAFE else UrlSafetyCheck.BLOCKED_UNSAFE
        }
        val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull()
            ?: return UrlSafetyCheck.DNS_ERROR
        if (addresses.isEmpty()) return UrlSafetyCheck.DNS_ERROR
        return if (addresses.all(::isPublicInetAddress)) UrlSafetyCheck.SAFE else UrlSafetyCheck.BLOCKED_UNSAFE
    }

    /**
     * Fast synchronous URL syntax & literal-host check (safe to call on the main thread, e.g. from
     * `WebViewClient.shouldOverrideUrlLoading`). Does not perform DNS lookups.
     */
    internal fun isSafePublicHttpUrlSyntax(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.trim()?.lowercase(Locale.ROOT)?.removePrefix("[")?.removeSuffix("]") ?: return false
        if (host.isBlank() || host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".local") || host.endsWith(".internal")
        ) {
            return false
        }
        // If host is a literal IPv4 or IPv6 address, validate its numeric bytes immediately without DNS.
        parseLiteralIpBytes(host)?.let { bytes ->
            return isPublicIpBytes(bytes)
        }
        return true
    }

    internal fun isSafePublicHttpUrl(rawUrl: String): Boolean {
        if (!isSafePublicHttpUrlSyntax(rawUrl)) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val host = uri.host?.trim()?.lowercase(Locale.ROOT)?.removePrefix("[")?.removeSuffix("]") ?: return false
        parseLiteralIpBytes(host)?.let { bytes ->
            return isPublicIpBytes(bytes)
        }
        val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
        if (addresses.isEmpty()) return false
        return addresses.all(::isPublicInetAddress)
    }

    internal fun isPublicInetAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return false
        }
        return isPublicIpBytes(addr.address)
    }

    private fun isPublicIpBytes(b: ByteArray): Boolean {
        return when (b.size) {
            4 -> !isNonPublicIpv4Bytes(b[0].toInt() and 0xFF, b[1].toInt() and 0xFF, b[2].toInt() and 0xFF)
            16 -> isPublicIpv6Bytes(b)
            else -> false
        }
    }

    private fun isNonPublicIpv4Bytes(o0: Int, o1: Int, o2: Int): Boolean {
        if (o0 == 0 || o0 == 10 || o0 == 127) return true
        if (o0 == 100 && o1 in 64..127) return true // CGNAT 100.64.0.0/10
        if (o0 == 169 && o1 == 254) return true // Link-local / cloud metadata
        if (o0 == 172 && o1 in 16..31) return true // RFC1918
        if (o0 == 192 && o1 == 168) return true // RFC1918
        if (o0 == 192 && o1 == 0 && (o2 == 0 || o2 == 2)) return true // IETF / TEST-NET-1
        if (o0 == 198 && (o1 == 18 || o1 == 19)) return true // Benchmark
        if (o0 == 198 && o1 == 51 && o2 == 100) return true // TEST-NET-2
        if (o0 == 203 && o1 == 0 && o2 == 113) return true // TEST-NET-3
        if (o0 >= 224) return true // Multicast (224/4) & reserved/broadcast (240/4)
        return false
    }

    private fun isPublicIpv6Bytes(b: ByteArray): Boolean {
        // :: (unspecified) and ::1 (loopback)
        val first15Zero = (0 until 15).all { b[it] == 0.toByte() }
        if (first15Zero && (b[15] == 0.toByte() || b[15] == 1.toByte())) return false

        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF

        // Unique Local Addresses fc00::/7 (fc00:: - fdff::)
        if ((b0 and 0xFE) == 0xFC) return false
        // Link-local fe80::/10
        if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return false
        // Deprecated site-local fec0::/10
        if (b0 == 0xFE && (b1 and 0xC0) == 0xC0) return false
        // Multicast ff00::/8
        if (b0 == 0xFF) return false
        // Discard prefix 100::/64
        if (b0 == 0x01 && b1 == 0x00 && (2 until 8).all { b[it] == 0.toByte() }) return false

        // IPv4-mapped IPv6 ::ffff:0:0/96
        val isIpv4Mapped = (0 until 10).all { b[it] == 0.toByte() } &&
            (b[10].toInt() and 0xFF) == 0xFF &&
            (b[11].toInt() and 0xFF) == 0xFF
        if (isIpv4Mapped) {
            return !isNonPublicIpv4Bytes(b[12].toInt() and 0xFF, b[13].toInt() and 0xFF, b[14].toInt() and 0xFF)
        }

        // IPv4-compatible IPv6 ::a.b.c.d (::/96)
        val isIpv4Compat = (0 until 12).all { b[it] == 0.toByte() }
        if (isIpv4Compat) {
            return !isNonPublicIpv4Bytes(b[12].toInt() and 0xFF, b[13].toInt() and 0xFF, b[14].toInt() and 0xFF)
        }

        // NAT64 well-known prefix 64:ff9b::/96
        val isNat64 = b0 == 0x00 && b1 == 0x64 &&
            (b[2].toInt() and 0xFF) == 0xFF && (b[3].toInt() and 0xFF) == 0x9B &&
            (4 until 12).all { b[it] == 0.toByte() }
        if (isNat64) {
            return !isNonPublicIpv4Bytes(b[12].toInt() and 0xFF, b[13].toInt() and 0xFF, b[14].toInt() and 0xFF)
        }

        return true
    }

    private fun parseLiteralIpBytes(host: String): ByteArray? {
        val clean = host.substringBefore('%') // strip IPv6 zone ID if present
        // Dotted IPv4 literal
        val ipv4Parts = clean.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { part -> part.isNotEmpty() && part.all(Char::isDigit) }) {
            val nums = ipv4Parts.map { it.toIntOrNull() ?: return null }
            if (nums.any { it !in 0..255 }) return null
            return byteArrayOf(nums[0].toByte(), nums[1].toByte(), nums[2].toByte(), nums[3].toByte())
        }
        // IPv6 literal (contains ':')
        if (clean.contains(':')) {
            return runCatching { InetAddress.getByName(clean).address }.getOrNull()
        }
        return null
    }

    internal fun executeSafeRequest(
        initialRequest: Request,
        maxRedirects: Int = 10,
        client: OkHttpClient = httpClient
    ): okhttp3.Response? {
        var currentReq = initialRequest
        repeat(maxRedirects + 1) {
            if (!isSafePublicHttpUrl(currentReq.url.toString())) return null
            val resp = runCatching { client.newCall(currentReq).execute() }.getOrNull() ?: return null
            val code = resp.code
            if (code in 300..308 && code != 304) {
                val location = resp.header("Location")?.trim()
                resp.close()
                if (location.isNullOrBlank()) return null
                val nextUrl = currentReq.url.resolve(location) ?: return null
                if (!isSafePublicHttpUrl(nextUrl.toString())) return null
                currentReq = currentReq.newBuilder().url(nextUrl).build()
            } else {
                return resp
            }
        }
        return null
    }

    const val DOM_MARKDOWN_EXTRACTOR_JS: String = """
        (function() {
            try {
                function meta(selectors) {
                    for (var i = 0; i < selectors.length; i++) {
                        var el = document.querySelector(selectors[i]);
                        if (el) {
                            var v = el.getAttribute('content') || el.getAttribute('datetime') || el.textContent || '';
                            v = v.trim();
                            if (v) return v;
                        }
                    }
                    return '';
                }
                function absUrl(raw) {
                    if (!raw) return '';
                    try { return new URL(raw, location.href).href; } catch (e) { return raw; }
                }
                function bestSrcsetUrl(srcset) {
                    if (!srcset) return '';
                    var s = srcset.trim(), i = 0, last = '';
                    while (i < s.length) {
                        while (i < s.length && (s[i] === ' ' || s[i] === '\t' || s[i] === '\n' || s[i] === ',')) i++;
                        if (i >= s.length) break;
                        var start = i;
                        while (i < s.length && !/\s/.test(s[i])) i++;
                        var u = s.slice(start, i).replace(/,+$/, '');
                        while (i < s.length && /\s/.test(s[i])) i++;
                        if (i < s.length && s[i] !== ',') { while (i < s.length && s[i] !== ',') i++; }
                        if (i < s.length && s[i] === ',') i++;
                        if (u && u.indexOf('data:') !== 0) last = u;
                    }
                    return last;
                }
                function resolveImgSrc(im) {
                    if (!im) return '';
                    var picSrc = '';
                    if (im.parentElement && im.parentElement.tagName && im.parentElement.tagName.toLowerCase() === 'picture') {
                        var sources = im.parentElement.querySelectorAll('source');
                        for (var si = 0; si < sources.length; si++) {
                            picSrc = bestSrcsetUrl(sources[si].getAttribute('srcset') || sources[si].getAttribute('data-srcset') || '');
                            if (picSrc) break;
                        }
                    }
                    return absUrl(
                        im.getAttribute('data-src') ||
                        im.getAttribute('data-original') ||
                        im.getAttribute('data-lazy-src') ||
                        picSrc ||
                        bestSrcsetUrl(im.getAttribute('srcset') || '') ||
                        bestSrcsetUrl(im.getAttribute('data-srcset') || '') ||
                        im.currentSrc ||
                        im.getAttribute('src') || ''
                    );
                }
                var title = meta(['meta[property="og:title"]', 'meta[name="twitter:title"]']) || (document.title || '').trim();
                var description = meta(['meta[property="og:description"]', 'meta[name="twitter:description"]', 'meta[name="description"]']);
                var linkImg = document.querySelector('link[rel="image_src"]');
                var image = absUrl(
                    meta([
                        'meta[property="og:image:secure_url"]',
                        'meta[property="og:image"]',
                        'meta[property="og:image:url"]',
                        'meta[name="og:image"]',
                        'meta[name="twitter:image"]',
                        'meta[name="twitter:image:src"]',
                        'meta[property="twitter:image"]',
                        'meta[itemprop="image"]'
                    ]) || (linkImg ? (linkImg.getAttribute('href') || '').trim() : '')
                );
                var author = meta(['meta[name="author"]', 'meta[property="article:author"]']);
                var siteName = meta(['meta[property="og:site_name"]']);
                var publishedIso = meta(['meta[property="article:published_time"]', 'meta[name="pubdate"]', 'time[datetime]']);

                var root = document.querySelector('article') ||
                    document.querySelector('[role="main"]') ||
                    document.querySelector('main') ||
                    document.querySelector('.post-content, .article-content, .entry-content, #content') ||
                    document.body;
                if (!image && root) {
                    var imgs = root.querySelectorAll('img');
                    for (var ii = 0; ii < imgs.length && ii < 12; ii++) {
                        var im = imgs[ii];
                        var cand = resolveImgSrc(im);
                        if (!cand || cand.indexOf('data:') === 0 || /\.svg(\?|$)/i.test(cand)) continue;
                        if (/(favicon|sprite|pixel|1x1|avatar|badge|icon)/i.test(cand)) continue;
                        var nw = im.naturalWidth || parseInt(im.getAttribute('width') || '0', 10) || 0;
                        var nh = im.naturalHeight || parseInt(im.getAttribute('height') || '0', 10) || 0;
                        if ((nw > 0 && nw < 120) || (nh > 0 && nh < 80)) continue;
                        image = cand;
                        break;
                    }
                }

                var clone = root ? root.cloneNode(true) : null;
                var markdown = '';
                if (clone) {
                    var noise = clone.querySelectorAll(
                        'script,style,noscript,template,svg,canvas,iframe,nav,footer,aside,form,button,input,select,textarea,' +
                        '[role="navigation"],[role="banner"],[role="contentinfo"],[aria-hidden="true"],' +
                        '.ad,.ads,.advertisement,.cookie,.cookie-banner,.newsletter,.social-share,.share-buttons,.comments,#comments'
                    );
                    for (var n = 0; n < noise.length; n++) {
                        if (noise[n].parentNode) noise[n].parentNode.removeChild(noise[n]);
                    }
                    function inlineText(node) {
                        if (!node) return '';
                        if (node.nodeType === 3) return node.nodeValue || '';
                        if (node.nodeType !== 1) return '';
                        var tag = node.tagName.toLowerCase();
                        if (tag === 'br') return '\n';
                        if (tag === 'code') return '`' + (node.textContent || '').trim() + '`';
                        if (tag === 'img') {
                            var src = resolveImgSrc(node);
                            if (!src || src.indexOf('data:') === 0) return '';
                            var alt = (node.getAttribute('alt') || 'image').replace(/[\[\]\n]/g, ' ').trim();
                            return '![' + alt + '](' + src + ')';
                        }
                        var acc = '';
                        for (var i = 0; i < node.childNodes.length; i++) acc += inlineText(node.childNodes[i]);
                        if (tag === 'a') {
                            var href = absUrl(node.getAttribute('href') || '');
                            var label = acc.replace(/\s+/g, ' ').trim();
                            if (label && href && /^https?:/i.test(href)) return '[' + label + '](' + href + ')';
                            return label;
                        }
                        if (tag === 'strong' || tag === 'b') {
                            var b = acc.trim();
                            return b ? '**' + b + '**' : '';
                        }
                        if (tag === 'em' || tag === 'i') {
                            var e = acc.trim();
                            return e ? '*' + e + '*' : '';
                        }
                        return acc;
                    }
                    var lines = [];
                    var blocks = clone.querySelectorAll('h1,h2,h3,h4,h5,h6,p,li,blockquote,pre,img,table,hr');
                    if (blocks.length === 0) {
                        markdown = (clone.innerText || clone.textContent || '').trim();
                    } else {
                        for (var j = 0; j < blocks.length; j++) {
                            var el = blocks[j];
                            if (el.closest('pre') && el.tagName.toLowerCase() !== 'pre') continue;
                            if (el.closest('table') && el.tagName.toLowerCase() !== 'table') continue;
                            var tag = el.tagName.toLowerCase();
                            if (tag === 'hr') {
                                lines.push('---');
                            } else if (tag === 'pre') {
                                var code = (el.textContent || '').replace(/\r\n/g, '\n').trimEnd();
                                if (code.trim()) lines.push('```\n' + code + '\n```');
                            } else if (tag === 'img') {
                                if (el.closest('p,li,blockquote')) continue;
                                var im = inlineText(el);
                                if (im) lines.push(im);
                            } else if (tag === 'table') {
                                var trs = el.querySelectorAll('tr');
                                var rows = [];
                                for (var r = 0; r < trs.length; r++) {
                                    var cells = trs[r].querySelectorAll('th,td');
                                    var rowVals = [];
                                    for (var c = 0; c < cells.length; c++) {
                                        rowVals.push(inlineText(cells[c]).replace(/\|/g, '\\|').replace(/\s+/g, ' ').trim());
                                    }
                                    if (rowVals.length > 0) rows.push(rowVals);
                                }
                                if (rows.length > 0) {
                                    var cols = rows[0].length;
                                    var tLines = [];
                                    tLines.push('| ' + rows[0].join(' | ') + ' |');
                                    var sep = [];
                                    for (var s = 0; s < cols; s++) sep.push('---');
                                    tLines.push('| ' + sep.join(' | ') + ' |');
                                    for (var r2 = 1; r2 < rows.length; r2++) {
                                        tLines.push('| ' + rows[r2].join(' | ') + ' |');
                                    }
                                    lines.push(tLines.join('\n'));
                                }
                            } else if (tag[0] === 'h' && tag.length === 2) {
                                var level = parseInt(tag[1], 10);
                                var ht = inlineText(el).replace(/\s+/g, ' ').trim();
                                if (ht) lines.push('#'.repeat(level) + ' ' + ht);
                            } else if (tag === 'li') {
                                var lt = inlineText(el).replace(/\s+/g, ' ').trim();
                                var isOl = el.parentElement && el.parentElement.tagName.toLowerCase() === 'ol';
                                if (lt) lines.push((isOl ? '1. ' : '- ') + lt);
                            } else if (tag === 'blockquote') {
                                var bt = inlineText(el).replace(/\s+/g, ' ').trim();
                                if (bt) lines.push('> ' + bt);
                            } else {
                                var pt = inlineText(el).replace(/\s+/g, ' ').trim();
                                if (pt && pt.length > 1) lines.push(pt);
                            }
                        }
                        markdown = lines.join('\n\n');
                    }
                }
                return JSON.stringify({
                    title: title,
                    description: description,
                    image: image,
                    author: author,
                    siteName: siteName,
                    publishedIso: publishedIso,
                    markdown: markdown.slice(0, 100000)
                });
            } catch (err) {
                return JSON.stringify({ title: '', description: '', image: '', author: '', siteName: '', publishedIso: '', markdown: '' });
            }
        })();
    """.trimIndent()

    private fun notifyClipsChanged() {
        _clipsVersion.value = _clipsVersion.value + 1L
    }

    private const val VAULT_CONFIG_FILENAME = ".web_clipper_config.json"

    private fun resolveVaultConfigFile(context: Context): File {
        val dir = File(KnowledgeVaultManager.resolveVaultRoot(context.applicationContext), "clips")
        return File(dir, VAULT_CONFIG_FILENAME)
    }

    private fun readVaultConfigJson(context: Context): JSONObject? {
        return runCatching {
            val file = resolveVaultConfigFile(context)
            if (!file.exists() || !file.isFile) return null
            val raw = file.readText(Charsets.UTF_8).trim()
            if (raw.isEmpty()) null else JSONObject(raw)
        }.getOrNull()
    }

    private fun writeVaultConfig(context: Context, settings: WebClipperSettings, readerPrefs: ReaderTypographyPrefs) {
        runCatching {
            val file = resolveVaultConfigFile(context)
            file.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("version", 1)
                put(KEY_DUPLICATE_POLICY, settings.duplicatePolicy.key)
                put(KEY_SEARCH_MODE, settings.searchMode.key)
                put(KEY_AUTO_AI, settings.autoAiEnrichment)
                put(KEY_AI_ENRICHMENT_SYSTEM_PROMPT, settings.aiEnrichmentSystemPrompt)
                put(KEY_AI_ENRICHMENT_PROMPT, settings.aiEnrichmentPrompt)
                put(KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE, settings.aiEnrichmentFinalPromptOverride)
                put(KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS, settings.aiEnrichmentIncludeExistingTags)
                put(KEY_AI_ENRICHMENT_TIMEOUT_MS, settings.aiEnrichmentTimeoutMs)
                put(KEY_AI_ENRICHMENT_TEMPERATURE, settings.aiEnrichmentTemperature.toDouble())
                put(KEY_AI_ENRICHMENT_MAX_TOKENS, settings.aiEnrichmentMaxTokens)
                put(KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS, settings.aiEnrichmentMaxExcerptChars)
                put(KEY_AI_ENRICHMENT_MAX_TAGS, settings.aiEnrichmentMaxTags)
                put(KEY_SAVE_ARCHIVE, settings.saveOfflineArchive)
                put(KEY_DOWNLOAD_IMAGES_OFFLINE, settings.downloadImagesOffline)
                put(KEY_AUTO_ARCHIVE_ON_READ, settings.autoArchiveOnRead)
                put(KEY_USE_BROWSER_COOKIES, settings.useBrowserCookies)
                put(KEY_RULES_JSON, JSONArray(serializeRulesJson(settings.rules)))
                put(KEY_LISTS_JSON, JSONArray(serializeListsJson(settings.lists)))
                put(KEY_SMART_LISTS_JSON, JSONArray(serializeSmartListsJson(settings.smartLists)))
                put(KEY_READER_FONT, readerPrefs.font.key)
                put(KEY_READER_FONT_SIZE, readerPrefs.fontSizeSp.toDouble())
                put(KEY_READER_LINE_HEIGHT, readerPrefs.lineHeightMultiplier.toDouble())
                put(KEY_READER_THEME, readerPrefs.theme.key)
            }
            val tmp = File(file.parentFile, "$VAULT_CONFIG_FILENAME.tmp")
            tmp.writeText(root.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun getSettings(context: Context): WebClipperSettings {
        if (!settingsInitialized) {
            synchronized(this) {
                if (!settingsInitialized) {
                    val appCtx = context.applicationContext
                    val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val vaultCfg = readVaultConfigJson(appCtx)

                    val prefsHasState = prefs.contains(KEY_RULES_JSON) || prefs.contains(KEY_LISTS_JSON) || prefs.contains(KEY_SMART_LISTS_JSON)
                    val rulesRaw = prefs.getString(KEY_RULES_JSON, null)
                        ?: vaultCfg?.optJSONArray(KEY_RULES_JSON)?.toString()
                    val rules = if (rulesRaw == null) WebClipperSettings.defaultRules() else parseRulesJson(rulesRaw)
                    val listsRaw = prefs.getString(KEY_LISTS_JSON, null)
                        ?: vaultCfg?.optJSONArray(KEY_LISTS_JSON)?.toString()
                    val lists = listsRaw?.let(::parseListsJson).orEmpty()
                    val smartRaw = prefs.getString(KEY_SMART_LISTS_JSON, null)
                        ?: vaultCfg?.optJSONArray(KEY_SMART_LISTS_JSON)?.toString()
                    val smartLists = smartRaw?.let(::parseSmartListsJson).orEmpty()

                    val loaded = WebClipperSettings(
                        duplicatePolicy = DuplicateClipPolicy.fromKey(
                            prefs.getString(KEY_DUPLICATE_POLICY, null)
                                ?: vaultCfg?.optString(KEY_DUPLICATE_POLICY)?.takeIf { it.isNotBlank() }
                        ),
                        searchMode = BookmarkSearchMode.fromKey(
                            prefs.getString(KEY_SEARCH_MODE, null)
                                ?: vaultCfg?.optString(KEY_SEARCH_MODE)?.takeIf { it.isNotBlank() }
                        ),
                        autoAiEnrichment = if (prefs.contains(KEY_AUTO_AI)) prefs.getBoolean(KEY_AUTO_AI, true) else vaultCfg?.optBoolean(KEY_AUTO_AI, true) ?: true,
                        aiEnrichmentSystemPrompt = when {
                            prefs.contains(KEY_AI_ENRICHMENT_SYSTEM_PROMPT) ->
                                prefs.getString(KEY_AI_ENRICHMENT_SYSTEM_PROMPT, DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT)
                                    ?: DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                            vaultCfg?.has(KEY_AI_ENRICHMENT_SYSTEM_PROMPT) == true ->
                                vaultCfg.optString(KEY_AI_ENRICHMENT_SYSTEM_PROMPT, DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT)
                            else -> DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                        },
                        aiEnrichmentPrompt = normalizeBookmarkAiEnrichmentPrompt(
                            prefs.getString(KEY_AI_ENRICHMENT_PROMPT, null)
                                ?: vaultCfg?.optString(KEY_AI_ENRICHMENT_PROMPT)?.takeIf { it.isNotBlank() }
                        ),
                        aiEnrichmentFinalPromptOverride = (
                            prefs.getString(KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE, null)
                                ?: vaultCfg?.optString(KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE)
                            )?.trim().orEmpty(),
                        aiEnrichmentIncludeExistingTags = if (prefs.contains(KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS)) {
                            prefs.getBoolean(KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS, false)
                        } else {
                            vaultCfg?.optBoolean(KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS, false) ?: false
                        },
                        aiEnrichmentTimeoutMs = if (prefs.contains(KEY_AI_ENRICHMENT_TIMEOUT_MS)) {
                            prefs.getLong(KEY_AI_ENRICHMENT_TIMEOUT_MS, DEFAULT_BOOKMARK_AI_ENRICHMENT_TIMEOUT_MS)
                        } else {
                            vaultCfg?.optLong(KEY_AI_ENRICHMENT_TIMEOUT_MS, DEFAULT_BOOKMARK_AI_ENRICHMENT_TIMEOUT_MS)
                                ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_TIMEOUT_MS
                        },
                        aiEnrichmentTemperature = if (prefs.contains(KEY_AI_ENRICHMENT_TEMPERATURE)) {
                            prefs.getFloat(KEY_AI_ENRICHMENT_TEMPERATURE, DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE)
                        } else {
                            vaultCfg?.optDouble(
                                KEY_AI_ENRICHMENT_TEMPERATURE,
                                DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE.toDouble()
                            )?.toFloat() ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE
                        },
                        aiEnrichmentMaxTokens = if (prefs.contains(KEY_AI_ENRICHMENT_MAX_TOKENS)) {
                            prefs.getInt(KEY_AI_ENRICHMENT_MAX_TOKENS, DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS)
                        } else {
                            vaultCfg?.optInt(KEY_AI_ENRICHMENT_MAX_TOKENS, DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS)
                                ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS
                        },
                        aiEnrichmentMaxExcerptChars = if (prefs.contains(KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS)) {
                            prefs.getInt(
                                KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS,
                                DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS
                            )
                        } else {
                            vaultCfg?.optInt(
                                KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS,
                                DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS
                            ) ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS
                        },
                        aiEnrichmentMaxTags = if (prefs.contains(KEY_AI_ENRICHMENT_MAX_TAGS)) {
                            prefs.getInt(KEY_AI_ENRICHMENT_MAX_TAGS, DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS)
                        } else {
                            vaultCfg?.optInt(KEY_AI_ENRICHMENT_MAX_TAGS, DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS)
                                ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS
                        },
                        saveOfflineArchive = if (prefs.contains(KEY_SAVE_ARCHIVE)) prefs.getBoolean(KEY_SAVE_ARCHIVE, false) else vaultCfg?.optBoolean(KEY_SAVE_ARCHIVE, false) ?: false,
                        downloadImagesOffline = if (prefs.contains(KEY_DOWNLOAD_IMAGES_OFFLINE)) prefs.getBoolean(KEY_DOWNLOAD_IMAGES_OFFLINE, true) else vaultCfg?.optBoolean(KEY_DOWNLOAD_IMAGES_OFFLINE, true) ?: true,
                        autoArchiveOnRead = if (prefs.contains(KEY_AUTO_ARCHIVE_ON_READ)) prefs.getBoolean(KEY_AUTO_ARCHIVE_ON_READ, false) else vaultCfg?.optBoolean(KEY_AUTO_ARCHIVE_ON_READ, false) ?: false,
                        useBrowserCookies = if (prefs.contains(KEY_USE_BROWSER_COOKIES)) prefs.getBoolean(KEY_USE_BROWSER_COOKIES, true) else vaultCfg?.optBoolean(KEY_USE_BROWSER_COOKIES, true) ?: true,
                        rules = rules,
                        lists = lists,
                        smartLists = smartLists
                    )
                    val normalizedLoaded = normalizeBookmarkAiSettings(loaded)
                    _settingsFlow.value = normalizedLoaded
                    if (!prefsHasState && vaultCfg != null) {
                        // Hydrate local prefs from restored vault config
                        prefs.edit()
                            .putString(KEY_DUPLICATE_POLICY, loaded.duplicatePolicy.key)
                            .putString(KEY_SEARCH_MODE, loaded.searchMode.key)
                            .putBoolean(KEY_AUTO_AI, normalizedLoaded.autoAiEnrichment)
                            .putString(KEY_AI_ENRICHMENT_SYSTEM_PROMPT, normalizedLoaded.aiEnrichmentSystemPrompt)
                            .putString(KEY_AI_ENRICHMENT_PROMPT, normalizedLoaded.aiEnrichmentPrompt)
                            .putString(KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE, normalizedLoaded.aiEnrichmentFinalPromptOverride)
                            .putLong(KEY_AI_ENRICHMENT_TIMEOUT_MS, normalizedLoaded.aiEnrichmentTimeoutMs)
                            .putFloat(KEY_AI_ENRICHMENT_TEMPERATURE, normalizedLoaded.aiEnrichmentTemperature)
                            .putInt(KEY_AI_ENRICHMENT_MAX_TOKENS, normalizedLoaded.aiEnrichmentMaxTokens)
                            .putInt(KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS, normalizedLoaded.aiEnrichmentMaxExcerptChars)
                            .putInt(KEY_AI_ENRICHMENT_MAX_TAGS, normalizedLoaded.aiEnrichmentMaxTags)
                            .putBoolean(KEY_SAVE_ARCHIVE, normalizedLoaded.saveOfflineArchive)
                            .putBoolean(KEY_DOWNLOAD_IMAGES_OFFLINE, loaded.downloadImagesOffline)
                            .putBoolean(KEY_AUTO_ARCHIVE_ON_READ, loaded.autoArchiveOnRead)
                            .putBoolean(KEY_USE_BROWSER_COOKIES, loaded.useBrowserCookies)
                            .putString(KEY_RULES_JSON, serializeRulesJson(loaded.rules))
                            .putString(KEY_LISTS_JSON, serializeListsJson(loaded.lists))
                            .putString(KEY_SMART_LISTS_JSON, serializeSmartListsJson(loaded.smartLists))
                            .apply()
                    }
                    if (prefs.getString(KEY_AI_ENRICHMENT_PROMPT, null) != loaded.aiEnrichmentPrompt) {
                        prefs.edit().putString(KEY_AI_ENRICHMENT_PROMPT, normalizedLoaded.aiEnrichmentPrompt).apply()
                    }
                    settingsInitialized = true
                }
            }
        }
        return _settingsFlow.value
    }

    fun updateSettings(context: Context, update: (WebClipperSettings) -> WebClipperSettings): WebClipperSettings {
        val current = getSettings(context)
        val next = normalizeBookmarkAiSettings(
            update(current).let { updated ->
                updated.copy(aiEnrichmentPrompt = normalizeBookmarkAiEnrichmentPrompt(updated.aiEnrichmentPrompt))
            }
        )
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_DUPLICATE_POLICY, next.duplicatePolicy.key)
            .putString(KEY_SEARCH_MODE, next.searchMode.key)
            .putBoolean(KEY_AUTO_AI, next.autoAiEnrichment)
            .putString(KEY_AI_ENRICHMENT_SYSTEM_PROMPT, next.aiEnrichmentSystemPrompt)
            .putString(KEY_AI_ENRICHMENT_PROMPT, next.aiEnrichmentPrompt)
            .putString(KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE, next.aiEnrichmentFinalPromptOverride.trim())
            .putBoolean(KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS, next.aiEnrichmentIncludeExistingTags)
            .putLong(KEY_AI_ENRICHMENT_TIMEOUT_MS, next.aiEnrichmentTimeoutMs)
            .putFloat(KEY_AI_ENRICHMENT_TEMPERATURE, next.aiEnrichmentTemperature)
            .putInt(KEY_AI_ENRICHMENT_MAX_TOKENS, next.aiEnrichmentMaxTokens)
            .putInt(KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS, next.aiEnrichmentMaxExcerptChars)
            .putInt(KEY_AI_ENRICHMENT_MAX_TAGS, next.aiEnrichmentMaxTags)
            .putBoolean(KEY_SAVE_ARCHIVE, next.saveOfflineArchive)
            .putBoolean(KEY_DOWNLOAD_IMAGES_OFFLINE, next.downloadImagesOffline)
            .putBoolean(KEY_AUTO_ARCHIVE_ON_READ, next.autoArchiveOnRead)
            .putBoolean(KEY_USE_BROWSER_COOKIES, next.useBrowserCookies)
            .putString(KEY_RULES_JSON, serializeRulesJson(next.rules))
            .putString(KEY_LISTS_JSON, serializeListsJson(next.lists))
            .putString(KEY_SMART_LISTS_JSON, serializeSmartListsJson(next.smartLists))
            .apply()
        _settingsFlow.value = next
        settingsInitialized = true
        writeVaultConfig(appCtx, next, getReaderTypographyPrefs(appCtx))
        return next
    }

    fun getReaderTypographyPrefs(context: Context): ReaderTypographyPrefs {
        if (!readerPrefsInitialized) {
            synchronized(this) {
                if (!readerPrefsInitialized) {
                    val appCtx = context.applicationContext
                    val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val vaultCfg = readVaultConfigJson(appCtx)
                    val fontKey = prefs.getString(KEY_READER_FONT, null)
                        ?: vaultCfg?.optString(KEY_READER_FONT)?.takeIf { it.isNotBlank() }
                    val fontSize = if (prefs.contains(KEY_READER_FONT_SIZE)) {
                        prefs.getFloat(KEY_READER_FONT_SIZE, 16f)
                    } else {
                        vaultCfg?.optDouble(KEY_READER_FONT_SIZE, 16.0)?.toFloat() ?: 16f
                    }
                    val lineHeight = if (prefs.contains(KEY_READER_LINE_HEIGHT)) {
                        prefs.getFloat(KEY_READER_LINE_HEIGHT, 1.55f)
                    } else {
                        vaultCfg?.optDouble(KEY_READER_LINE_HEIGHT, 1.55)?.toFloat() ?: 1.55f
                    }
                    val themeKey = prefs.getString(KEY_READER_THEME, null)
                        ?: vaultCfg?.optString(KEY_READER_THEME)?.takeIf { it.isNotBlank() }
                    _readerPrefsFlow.value = ReaderTypographyPrefs(
                        font = ReaderFontOption.fromKey(fontKey),
                        fontSizeSp = fontSize.coerceIn(13f, 24f),
                        lineHeightMultiplier = lineHeight.coerceIn(1.25f, 2.0f),
                        theme = ReaderThemeOption.fromKey(themeKey)
                    )
                    readerPrefsInitialized = true
                }
            }
        }
        return _readerPrefsFlow.value
    }

    fun updateReaderTypographyPrefs(
        context: Context,
        update: (ReaderTypographyPrefs) -> ReaderTypographyPrefs
    ): ReaderTypographyPrefs {
        val current = getReaderTypographyPrefs(context)
        val next = update(current).let {
            it.copy(
                fontSizeSp = it.fontSizeSp.coerceIn(13f, 24f),
                lineHeightMultiplier = it.lineHeightMultiplier.coerceIn(1.25f, 2.0f)
            )
        }
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_READER_FONT, next.font.key)
            .putFloat(KEY_READER_FONT_SIZE, next.fontSizeSp)
            .putFloat(KEY_READER_LINE_HEIGHT, next.lineHeightMultiplier)
            .putString(KEY_READER_THEME, next.theme.key)
            .apply()
        _readerPrefsFlow.value = next
        readerPrefsInitialized = true
        if (settingsInitialized) {
            writeVaultConfig(appCtx, _settingsFlow.value, next)
        }
        return next
    }

    fun addRule(
        context: Context,
        urlContains: String = "",
        tags: List<String> = emptyList(),
        autoPin: Boolean = false,
        trigger: WebClipRuleTrigger = WebClipRuleTrigger.ON_SAVE,
        titleContains: String = "",
        hasTag: String = "",
        clipTypeFilter: String? = null,
        addToListId: String? = null,
        autoArchive: Boolean = false,
        saveOfflineArchive: Boolean = false
    ) {
        val cleanUrl = urlContains.trim().lowercase(Locale.ROOT)
        val cleanTitle = titleContains.trim()
        val cleanHasTag = hasTag.trim().removePrefix("#").lowercase(Locale.ROOT)
        val cleanType = clipTypeFilter?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        if (cleanUrl.isEmpty() && cleanTitle.isEmpty() && cleanHasTag.isEmpty() && cleanType == null) return
        val rule = WebClipRule(
            urlContains = cleanUrl,
            addTags = tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.distinct(),
            autoPin = autoPin,
            trigger = trigger,
            titleContains = cleanTitle,
            hasTag = cleanHasTag,
            clipTypeFilter = cleanType,
            addToListId = addToListId?.trim()?.takeIf { it.isNotEmpty() },
            autoArchive = autoArchive,
            saveOfflineArchive = saveOfflineArchive
        )
        updateSettings(context) { it.copy(rules = it.rules + rule) }
    }

    fun updateRule(
        context: Context,
        ruleId: String,
        urlContains: String = "",
        tags: List<String> = emptyList(),
        autoPin: Boolean = false,
        trigger: WebClipRuleTrigger = WebClipRuleTrigger.ON_SAVE,
        titleContains: String = "",
        hasTag: String = "",
        clipTypeFilter: String? = null,
        addToListId: String? = null,
        autoArchive: Boolean = false,
        saveOfflineArchive: Boolean = false
    ) {
        val cleanUrl = urlContains.trim().lowercase(Locale.ROOT)
        val cleanTitle = titleContains.trim()
        val cleanHasTag = hasTag.trim().removePrefix("#").lowercase(Locale.ROOT)
        val cleanType = clipTypeFilter?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        if (cleanUrl.isEmpty() && cleanTitle.isEmpty() && cleanHasTag.isEmpty() && cleanType == null) return
        val updated = WebClipRule(
            id = ruleId,
            urlContains = cleanUrl,
            addTags = tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.distinct(),
            autoPin = autoPin,
            trigger = trigger,
            titleContains = cleanTitle,
            hasTag = cleanHasTag,
            clipTypeFilter = cleanType,
            addToListId = addToListId?.trim()?.takeIf { it.isNotEmpty() },
            autoArchive = autoArchive,
            saveOfflineArchive = saveOfflineArchive
        )
        updateSettings(context) { s ->
            s.copy(rules = s.rules.map { if (it.id == ruleId) updated else it })
        }
    }

    fun deleteRule(context: Context, ruleId: String) {
        updateSettings(context) { it.copy(rules = it.rules.filterNot { r -> r.id == ruleId }) }
    }

    fun addList(context: Context, name: String, parentId: String? = null): BookmarkList? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val list = BookmarkList(name = clean, parentId = parentId?.trim()?.takeIf { it.isNotEmpty() })
        updateSettings(context) { it.copy(lists = it.lists + list) }
        return list
    }

    fun updateList(context: Context, listId: String, newName: String, newParentId: String? = null): BookmarkList? {
        val clean = newName.trim()
        if (clean.isEmpty()) return null
        var result: BookmarkList? = null
        updateSettings(context) { s ->
            val descendants = collectListAndDescendantIds(s.lists, listId)
            val safeParent = newParentId?.trim()?.takeIf { it.isNotEmpty() && it !in descendants }
            val nextLists = s.lists.map { item ->
                if (item.id == listId) {
                    val updated = item.copy(name = clean, parentId = safeParent)
                    result = updated
                    updated
                } else {
                    item
                }
            }
            s.copy(lists = nextLists)
        }
        return result
    }

    fun deleteList(context: Context, listId: String) {
        var removedIds: Set<String> = emptySet()
        updateSettings(context) { s ->
            removedIds = collectListAndDescendantIds(s.lists, listId)
            val cleanedRules = s.rules.map { r ->
                if (r.addToListId != null && r.addToListId in removedIds) r.copy(addToListId = null) else r
            }
            s.copy(
                lists = s.lists.filterNot { it.id in removedIds },
                rules = cleanedRules
            )
        }
        if (removedIds.isNotEmpty()) {
            // Strip deleted list IDs from all clips so notes never retain orphaned listIds
            var touched = false
            for (clip in listClips(context)) {
                if (clip.listIds.any { it in removedIds }) {
                    val remaining = clip.listIds.filterNot { it in removedIds }
                    updateClipMetadata(context, clip.file, notifyListeners = false) { meta ->
                        meta.copy(listIds = remaining)
                    }
                    touched = true
                }
            }
            if (touched) notifyClipsChanged()
        }
    }

    fun collectListAndDescendantIds(lists: List<BookmarkList>, rootId: String): Set<String> {
        val result = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        queue.add(rootId)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (result.add(current)) {
                lists.filter { it.parentId == current }.forEach { queue.add(it.id) }
            }
        }
        return result
    }

    fun formatListDisplayPath(lists: List<BookmarkList>, listId: String): String {
        val byId = lists.associateBy { it.id }
        val parts = ArrayList<String>()
        var cursor: BookmarkList? = byId[listId]
        val visited = HashSet<String>()
        while (cursor != null && visited.add(cursor.id)) {
            parts.add(cursor.name)
            cursor = cursor.parentId?.let { byId[it] }
        }
        return parts.asReversed().joinToString(" / ")
    }

    fun addSmartList(
        context: Context,
        name: String,
        query: String = "",
        tag: String? = null,
        clipType: String? = null,
        unreadOnly: Boolean = false,
        pinnedOnly: Boolean = false,
        maxReadingMinutes: Int? = null
    ): SmartBookmarkList? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val smart = SmartBookmarkList(
            name = clean,
            query = query.trim(),
            tag = tag?.trim()?.removePrefix("#")?.takeIf { it.isNotEmpty() },
            clipType = clipType?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() },
            unreadOnly = unreadOnly,
            pinnedOnly = pinnedOnly,
            maxReadingMinutes = maxReadingMinutes?.takeIf { it > 0 }
        )
        updateSettings(context) { it.copy(smartLists = it.smartLists + smart) }
        return smart
    }

    fun updateSmartList(
        context: Context,
        smartListId: String,
        name: String,
        query: String = "",
        tag: String? = null,
        clipType: String? = null,
        unreadOnly: Boolean = false,
        pinnedOnly: Boolean = false,
        maxReadingMinutes: Int? = null
    ): SmartBookmarkList? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val updated = SmartBookmarkList(
            id = smartListId,
            name = clean,
            query = query.trim(),
            tag = tag?.trim()?.removePrefix("#")?.takeIf { it.isNotEmpty() },
            clipType = clipType?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() },
            unreadOnly = unreadOnly,
            pinnedOnly = pinnedOnly,
            maxReadingMinutes = maxReadingMinutes?.takeIf { it > 0 }
        )
        updateSettings(context) { s ->
            s.copy(smartLists = s.smartLists.map { if (it.id == smartListId) updated else it })
        }
        return updated
    }

    fun deleteSmartList(context: Context, smartListId: String) {
        updateSettings(context) { it.copy(smartLists = it.smartLists.filterNot { sl -> sl.id == smartListId }) }
    }

    fun matchesSmartList(clip: WebClipRecord, smart: SmartBookmarkList): Boolean {
        if (clip.isArchived) return false
        if (smart.unreadOnly && clip.isRead) return false
        if (smart.pinnedOnly && !clip.isPinned) return false
        if (smart.tag != null && clip.tags.none { it.equals(smart.tag, ignoreCase = true) }) return false
        if (smart.clipType != null && !clip.clipType.equals(smart.clipType, ignoreCase = true)) return false
        if (smart.maxReadingMinutes != null && clip.readingMinutes > smart.maxReadingMinutes) return false
        if (smart.query.isNotBlank()) {
            val tokens = smart.query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
            val haystack = "${clip.title} ${clip.domain} ${clip.summary.orEmpty()} ${clip.tags.joinToString(" ")}".lowercase(Locale.ROOT)
            if (!tokens.all { haystack.contains(it) }) return false
        }
        return true
    }

    fun setClipLists(context: Context, file: File, listIds: List<String>): WebClipRecord? {
        val cleanIds = listIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return updateClipMetadata(context, file) { it.copy(listIds = cleanIds) }
    }

    fun canonicalizeUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val uri = URI(trimmed)
            val scheme = (uri.scheme ?: "https").lowercase(Locale.ROOT)
            val rawHost = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching trimmed.substringBefore('#').trimEnd('/')
            val host = rawHost.removePrefix("www.")
            val port = if (uri.port > 0 && !((scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443))) {
                ":${uri.port}"
            } else {
                ""
            }
            val path = (uri.rawPath ?: "").trimEnd('/').ifEmpty { "" }
            val queryParams = (uri.rawQuery ?: "")
                .split('&')
                .filter { it.isNotBlank() }
                .filterNot { pair ->
                    val key = pair.substringBefore('=').lowercase(Locale.ROOT)
                    key.startsWith("utm_") || key.startsWith("mc_") || key in TRACKING_QUERY_PARAMS
                }
                .sorted()
            val query = if (queryParams.isNotEmpty()) "?${queryParams.joinToString("&")}" else ""
            "$scheme://$host$port$path$query"
        }.getOrDefault(trimmed.substringBefore('#').trimEnd('/'))
    }

    fun extractDomain(rawUrl: String?): String {
        val clean = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return "vault"
        return runCatching {
            URI(clean).host?.removePrefix("www.")?.lowercase(Locale.ROOT)
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: clean.removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore('?').ifBlank { "vault" }
    }

    fun isVideoUrl(rawUrl: String?): Boolean {
        val u = rawUrl?.trim()?.lowercase(Locale.ROOT) ?: return false
        val domain = extractDomain(u)
        if (domain in VIDEO_DOMAINS) return true
        return u.contains("/reel/") || u.contains("/shorts/") || u.contains("/watch")
    }

    fun estimateReadingMinutes(text: String): Int {
        val words = text.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        return max(1, (words + 199) / 200)
    }

    fun findClipByCanonicalUrlCached(context: Context, canonicalUrl: String): File? {
        val key = canonicalUrl.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return null
        canonicalPathIndex[key]?.let { path ->
            val f = File(path)
            if (f.exists() && f.isFile) return f else canonicalPathIndex.remove(key)
        }
        val found = KnowledgeVaultManager.findClipByCanonicalUrl(context, canonicalUrl)
        if (found != null) {
            canonicalPathIndex[key] = found.absolutePath
        }
        return found
    }

    /**
     * Durable instant share-to-save: commits a placeholder clip immediately (preserving tags
     * and shared quote/highlight) so nothing is lost if the share sheet
     * closes, then enqueues [WebClipWorker] to scrape & enrich.
     */
    suspend fun enqueueDurableUrlClip(
        context: Context,
        url: String,
        fallbackTitle: String? = null,
        baseTags: List<String> = emptyList(),
        initialHighlight: String? = null
    ): WebClipResult = withContext(Dispatchers.IO) {
        // Only hard-block invalid schemes or literal non-public IPs here so transient
        // DNS/offline errors still save a pending bookmark for WorkManager to retry.
        if (!isSafePublicHttpUrlSyntax(url)) {
            return@withContext WebClipResult.Failed("Blocked unsafe URL: only public HTTP/HTTPS URLs are supported")
        }
        val appCtx = context.applicationContext
        val settings = getSettings(appCtx)
        val canonical = canonicalizeUrl(url)
        val existingFile = canonical?.let { findClipByCanonicalUrlCached(appCtx, it) }
        if (existingFile != null && settings.duplicatePolicy == DuplicateClipPolicy.SKIP) {
            if (!initialHighlight.isNullOrBlank()) {
                addHighlight(appCtx, existingFile, initialHighlight)
            }
            parseClipFile(existingFile)?.let { return@withContext WebClipResult.DuplicateSkipped(it) }
        }

        val initialBody = buildString {
            append(url)
            if (!initialHighlight.isNullOrBlank()) {
                append("\n\n## Highlights\n\n> [!yellow] ==${initialHighlight.trim()}==\n")
            }
        }

        val placeholderFile = existingFile ?: KnowledgeVaultManager.clipWebContentToVault(
            context = appCtx,
            url = url,
            title = fallbackTitle?.takeIf { it.isNotBlank() } ?: extractDomain(url),
            rawContent = initialBody,
            isHtml = false,
            tags = baseTags,
            canonicalUrl = canonical,
            summary = "Fetching article in background…",
            thumbnailUrl = resolveVideoFallbackThumbnail(url),
            clearCategory = true,
            clipStatus = "pending",
            readingMinutes = 1
        )
        if (existingFile != null && !initialHighlight.isNullOrBlank()) {
            addHighlight(appCtx, existingFile, initialHighlight)
        }
        canonical?.let { canonicalPathIndex[it.lowercase(Locale.ROOT)] = placeholderFile.absolutePath }
        invalidateCacheFor(placeholderFile)
        notifyClipsChanged()

        WebClipWorker.enqueueUrlClip(
            context = appCtx,
            url = url,
            fallbackTitle = fallbackTitle,
            tags = baseTags,
            existingFile = placeholderFile
        )

        val record = parseClipFile(placeholderFile)
            ?: return@withContext WebClipResult.Failed("Could not save placeholder bookmark")
        WebClipResult.Saved(record = record, updatedExisting = existingFile != null)
    }

    suspend fun clipUrl(
        context: Context,
        url: String,
        fallbackTitle: String? = null,
        baseTags: List<String> = emptyList(),
        archivePath: String? = null,
        createdIsoOverride: String? = null,
        existingFileOverride: File? = null,
        forceRefresh: Boolean = false,
        clipTypeOverride: String? = null
    ): WebClipResult = withContext(Dispatchers.IO) {
        // Reject unsafe targets before site-specific parsers or any network access,
        // while distinguishing transient DNS/network errors from genuinely blocked IPs.
        when (checkPublicHttpUrl(url)) {
            UrlSafetyCheck.BLOCKED_UNSAFE -> return@withContext WebClipResult.Failed(
                "Blocked unsafe URL: only public HTTP/HTTPS URLs are supported"
            )
            UrlSafetyCheck.DNS_ERROR -> return@withContext WebClipResult.Failed(
                "Could not resolve host (network or DNS error)"
            )
            UrlSafetyCheck.SAFE -> Unit
        }
        val appCtx = context.applicationContext
        val settings = getSettings(appCtx)
        val clientForClip = activeHttpClient(settings.useBrowserCookies)
        val canonical = canonicalizeUrl(url)

        val existingFile = existingFileOverride
            ?: canonical?.let { findClipByCanonicalUrlCached(appCtx, it) }
        if (existingFile != null && !forceRefresh && settings.duplicatePolicy == DuplicateClipPolicy.SKIP) {
            parseClipFile(existingFile)?.let { return@withContext WebClipResult.DuplicateSkipped(it) }
        }

        val clipId = existingFile?.let { parseClipFile(it)?.id } ?: UUID.randomUUID().toString().replace("-", "")

        // 1. Try site-specific parsers first (.pdf, YouTube oEmbed, Reddit JSON, GitHub API+README)
        val specialExtracted = runCatching {
            ReadItLaterParsers.tryParseSpecialUrl(appCtx, clientForClip, url, clipId)
        }.getOrNull()

        var resolvedArchivePath = archivePath
        var rawHtmlForHeuristic: String? = null
        var isPdfPayload = false

        var extracted: ExtractedWebPage? = if (specialExtracted != null) {
            specialExtracted
        } else {
            when (val fetched = runCatching { fetchUrlPayload(url, clientForClip) }.getOrNull()) {
                is FetchedUrlPayload.Pdf -> {
                    isPdfPayload = true
                    ReadItLaterParsers.extractPdfFromBytes(
                        context = appCtx,
                        bytes = fetched.bytes,
                        url = url,
                        clipId = clipId,
                        suggestedFileName = fetched.suggestedFileName
                    )
                }
                is FetchedUrlPayload.Html -> {
                    rawHtmlForHeuristic = fetched.html
                    extractFromHtml(fetched.html, baseUrl = fetched.finalUrl)
                }
                else -> null
            }
        }

        // 1b. Reuse downloader metadata pipeline (yt-dlp / gallery-dl) when preview is missing or extraction failed
        if (specialExtracted == null && !isPdfPayload && extracted?.imageUrl.isNullOrBlank()) {
            val downloaderExtracted = runCatching {
                tryExtractPreviewViaDownloader(url, settings.useBrowserCookies)
            }.getOrNull()
            if (downloaderExtracted != null) {
                val current = extracted
                extracted = if (current == null) {
                    downloaderExtracted
                } else {
                    current.copy(
                        title = current.title?.takeIf { it.isNotBlank() } ?: downloaderExtracted.title,
                        description = current.description?.takeIf { it.isNotBlank() } ?: downloaderExtracted.description,
                        imageUrl = current.imageUrl?.takeIf { it.isNotBlank() } ?: downloaderExtracted.imageUrl,
                        author = current.author?.takeIf { it.isNotBlank() } ?: downloaderExtracted.author,
                        siteName = current.siteName?.takeIf { it.isNotBlank() } ?: downloaderExtracted.siteName,
                        markdown = current.markdown.takeIf { it.length >= 120 } ?: downloaderExtracted.markdown
                    )
                }
            }
        }

        // 2. Off-screen WebView fallback for JS-rendered SPAs, background `.mht` archiving, and fallback thumbnail screenshots
        val ruleRequestsOfflineArchive = settings.rules.any { r ->
            r.trigger == WebClipRuleTrigger.ON_SAVE &&
                r.saveOfflineArchive &&
                ruleMatchesValues(
                    rule = r,
                    url = url,
                    title = extracted?.title ?: fallbackTitle.orEmpty(),
                    tags = baseTags,
                    clipType = if (isPdfPayload) "pdf" else "link"
                )
        }
        val needsSpaFallback = specialExtracted == null && !isPdfPayload &&
            HeadlessWebViewClipper.isLikelyJsShellOrThinExtraction(extracted, rawHtmlForHeuristic)
        val needsBackgroundArchive = (settings.saveOfflineArchive || ruleRequestsOfflineArchive) &&
            resolvedArchivePath.isNullOrBlank() &&
            !isPdfPayload
        val needsFallbackScreenshot = specialExtracted == null && !isPdfPayload &&
            (extracted?.imageUrl.isNullOrBlank() || needsSpaFallback) &&
            resolveVideoFallbackThumbnail(url).isNullOrBlank()

        var screenshotFallbackPath: String? = null
        var screenshotAlreadyAttempted = false
        if ((needsSpaFallback || needsBackgroundArchive || needsFallbackScreenshot) && isSafePublicHttpUrl(url)) {
            if (needsFallbackScreenshot) screenshotAlreadyAttempted = true
            val archiveTargetFile = if (needsBackgroundArchive) {
                val archiveDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips/archives").apply { mkdirs() }
                val stem = existingFile?.nameWithoutExtension ?: "clip_$clipId"
                File(archiveDir, "$stem.mht")
            } else {
                null
            }
            val screenshotTargetFile = if (needsFallbackScreenshot) {
                val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips/assets/$clipId").apply { mkdirs() }
                File(assetsDir, "thumb_screenshot_${UUID.randomUUID().toString().take(8)}.jpg")
            } else {
                null
            }
            val wvCapture = runCatching {
                HeadlessWebViewClipper.capture(
                    context = appCtx,
                    url = url,
                    saveArchiveFile = archiveTargetFile,
                    saveScreenshotFile = screenshotTargetFile,
                    useBrowserCookies = settings.useBrowserCookies
                )
            }.getOrNull()

            if (wvCapture != null) {
                if (!wvCapture.archivePath.isNullOrBlank()) {
                    resolvedArchivePath = wvCapture.archivePath
                }
                val wvPage = wvCapture.extracted
                if (wvPage != null && needsSpaFallback && !HeadlessWebViewClipper.isJsShellOrBlockedPage(wvPage)) {
                    val prevLen = extracted?.markdown?.length ?: 0
                    val prevWasJsShell = HeadlessWebViewClipper.isJsShellOrBlockedPage(extracted)
                    if (prevWasJsShell || wvPage.markdown.length > prevLen || extracted == null) {
                        extracted = wvPage.copy(
                            title = wvPage.title?.takeIf { it.isNotBlank() && !HeadlessWebViewClipper.containsJsShellMarker(it) }
                                ?: extracted?.title?.takeIf { !HeadlessWebViewClipper.containsJsShellMarker(it) },
                            description = wvPage.description?.takeIf { it.isNotBlank() && !HeadlessWebViewClipper.containsJsShellMarker(it) }
                                ?: extracted?.description?.takeIf { !HeadlessWebViewClipper.containsJsShellMarker(it) },
                            imageUrl = wvPage.imageUrl?.takeIf { it.isNotBlank() } ?: extracted?.imageUrl,
                            author = wvPage.author?.takeIf { it.isNotBlank() } ?: extracted?.author,
                            siteName = wvPage.siteName?.takeIf { it.isNotBlank() } ?: extracted?.siteName,
                            publishedIso = wvPage.publishedIso?.takeIf { it.isNotBlank() } ?: extracted?.publishedIso
                        )
                    }
                }
                val wvDiscoveredImage = wvPage?.imageUrl?.takeIf { it.isNotBlank() }
                if (wvDiscoveredImage != null && extracted?.imageUrl.isNullOrBlank()) {
                    extracted = extracted?.copy(imageUrl = wvDiscoveredImage)
                }
                val capturedScreenshot = wvCapture.screenshotPath
                    ?.takeIf { path -> File(path).let { it.isFile && it.length() > 1024L } }
                if (capturedScreenshot != null) {
                    // Keep the screenshot until thumbnail caching has confirmed that any
                    // competing remote preview image was actually saved and is usable.
                    screenshotFallbackPath = capturedScreenshot
                    extracted = attachScreenshotFallback(
                        extracted = extracted,
                        screenshotPath = capturedScreenshot,
                        url = url,
                        fallbackTitle = fallbackTitle,
                        force = needsSpaFallback
                    )
                }
            }
        }

        // On refresh, never wipe out an existing usable preview/body with a failed or placeholder fetch.
        val existingRecordForRefresh = existingFile?.takeIf { it.exists() }?.let { parseClipFile(it) }
        val existingHasUsablePreview = existingRecordForRefresh != null && (
            !existingRecordForRefresh.thumbnailUrl.isNullOrBlank() ||
                (!existingRecordForRefresh.summary.isNullOrBlank() &&
                    existingRecordForRefresh.summary != "Fetching article in background…" &&
                    !existingRecordForRefresh.summary.startsWith("Preview unavailable."))
            )
        if (forceRefresh && extracted == null && existingHasUsablePreview) {
            if (!screenshotFallbackPath.isNullOrBlank()) {
                runCatching { File(screenshotFallbackPath).delete() }
            }
            return@withContext WebClipResult.Failed("Refresh failed — kept existing preview")
        }

        // A failed or authentication-gated fetch must not destroy the bookmark. Persist the
        // original URL and a useful explanation, while keeping the record retryable as partial.
        val extractionIncomplete = extracted == null ||
            (specialExtracted == null && HeadlessWebViewClipper.isLikelyJsShellOrThinExtraction(extracted, rawHtmlForHeuristic))
        val finalExtracted = extracted ?: createUnavailablePreview(url, fallbackTitle)

        val resolvedClipType = if (isPdfPayload || url.substringBefore('?').lowercase(Locale.ROOT).endsWith(".pdf")) "pdf" else null
        val saveResult = saveExtractedClip(
            context = appCtx,
            url = url,
            extracted = finalExtracted.copy(title = finalExtracted.title?.takeIf { it.isNotBlank() } ?: fallbackTitle),
            baseTags = baseTags,
            archivePath = resolvedArchivePath,
            createdIsoOverride = createdIsoOverride,
            existingFileOverride = existingFile,
            forceRefresh = forceRefresh,
            clipTypeOverride = resolvedClipType,
            clipStatusOverride = if (extractionIncomplete) "partial" else "ready",
            screenshotFallbackPath = screenshotFallbackPath,
            screenshotAlreadyAttempted = screenshotAlreadyAttempted
        )
        if (!screenshotFallbackPath.isNullOrBlank()) {
            val screenshotWasPersisted = when (saveResult) {
                is WebClipResult.Saved -> saveResult.record.thumbnailUrl == screenshotFallbackPath
                is WebClipResult.DuplicateSkipped -> saveResult.existing.thumbnailUrl == screenshotFallbackPath
                is WebClipResult.Failed -> false
            }
            if (!screenshotWasPersisted) {
                runCatching { File(screenshotFallbackPath).delete() }
            }
        }
        saveResult
    }

    /**
     * Captures a fresh off-screen WebView screenshot for an existing bookmark and replaces its
     * thumbnail only after the new screenshot file is successfully written and verified.
     */
    suspend fun captureManualScreenshot(
        context: Context,
        clip: WebClipRecord
    ): WebClipResult = withContext(Dispatchers.IO) {
        val url = clip.url?.trim()?.takeIf { it.isNotEmpty() }
            ?: return@withContext WebClipResult.Failed("Bookmark has no URL to screenshot")
        if (!isSafePublicHttpUrl(url)) {
            return@withContext WebClipResult.Failed("Blocked unsafe or unreachable URL")
        }
        if (!clip.file.exists()) {
            return@withContext WebClipResult.Failed("Bookmark file not found")
        }
        val appCtx = context.applicationContext
        val settings = getSettings(appCtx)
        val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips/assets/${clip.id}")
            .apply { mkdirs() }
        val targetFile = File(assetsDir, "thumb_screenshot_${UUID.randomUUID().toString().take(8)}.jpg")

        val captureResult = runCatching {
            HeadlessWebViewClipper.capture(
                context = appCtx,
                url = url,
                saveScreenshotFile = targetFile,
                useBrowserCookies = settings.useBrowserCookies
            )
        }.getOrNull()

        val savedPath = captureResult?.screenshotPath?.takeIf { path ->
            File(path).let { it.isFile && it.length() > 1024L }
        }
        if (savedPath == null) {
            runCatching { targetFile.delete() }
            return@withContext WebClipResult.Failed("Could not capture screenshot (page may be blank or blocked)")
        }

        val previousThumb = clip.thumbnailUrl
        val updated = updateClipMetadata(appCtx, clip.file) { meta ->
            meta.copy(thumbnailUrl = savedPath)
        }
        if (updated == null) {
            runCatching { File(savedPath).delete() }
            return@withContext WebClipResult.Failed("Failed to save screenshot to bookmark")
        }
        // Only remove the old generated screenshot after the new one is safely persisted.
        if (!previousThumb.isNullOrBlank() &&
            previousThumb != savedPath &&
            previousThumb.contains("thumb_screenshot_")
        ) {
            runCatching { File(previousThumb).delete() }
        }
        WebClipResult.Saved(record = updated, updatedExisting = true)
    }

    fun markClipFailed(context: Context, file: File, reason: String) {
        if (!file.exists()) return
        updateClipMetadata(context, file) { meta ->
            meta.copy(
                clipStatus = "failed",
                summary = if (meta.summary.isNullOrBlank() || meta.summary == "Fetching article in background…") {
                    "Could not fetch article ($reason) — tap Refresh to retry"
                } else {
                    meta.summary
                }
            )
        }
    }

    fun retryFailedClips(context: Context): Int {
        val failed = listClips(context).filter {
            it.clipStatus.equals("failed", ignoreCase = true) ||
                it.clipStatus.equals("partial", ignoreCase = true) ||
                it.clipStatus.equals("pending", ignoreCase = true) ||
                it.summary == "Fetching article in background…"
        }
        var queued = 0
        for (clip in failed) {
            val url = clip.url?.takeIf { it.isNotBlank() } ?: continue
            updateClipMetadata(context, clip.file) { it.copy(clipStatus = "pending") }
            WebClipWorker.enqueueUrlClip(
                context = context,
                url = url,
                fallbackTitle = clip.title,
                tags = clip.tags,
                    existingFile = clip.file
            )
            queued++
        }
        return queued
    }

    fun parseExtractedJson(rawJson: String?): ExtractedWebPage {
        val json = runCatching { JSONObject(rawJson.orEmpty()) }.getOrNull()
            ?: return ExtractedWebPage(null, null, null, null, null, "")
        return ExtractedWebPage(
            title = json.optString("title").trim().ifEmpty { null },
            description = json.optString("description").trim().ifEmpty { null },
            imageUrl = json.optString("image").trim().ifEmpty { null },
            author = json.optString("author").trim().ifEmpty { null },
            siteName = json.optString("siteName").trim().ifEmpty { null },
            markdown = json.optString("markdown").trim().take(MAX_CLIP_MARKDOWN_CHARS),
            publishedIso = json.optString("publishedIso").trim().ifEmpty { null }
        )
    }

    /**
     * Produces a useful URL-only bookmark when the source is private, temporarily unavailable,
     * or blocks the app's unauthenticated fetch. The record remains refreshable.
     */
    internal fun createUnavailablePreview(url: String, fallbackTitle: String? = null): ExtractedWebPage {
        val domain = extractDomain(url)
        return ExtractedWebPage(
            title = fallbackTitle?.trim()?.takeIf { it.isNotBlank() } ?: domain,
            description = "Preview unavailable. The page may require a signed-in session or may be temporarily unreachable. Open the link and refresh to retry extraction.",
            imageUrl = null,
            author = null,
            siteName = domain,
            markdown = url
        )
    }

    /**
     * Keeps a successful visual capture usable even when both the HTTP and WebView DOM
     * extractors fail. The original URL remains as minimal readable bookmark content.
     */
    internal fun attachScreenshotFallback(
        extracted: ExtractedWebPage?,
        screenshotPath: String?,
        url: String,
        fallbackTitle: String?,
        force: Boolean = false
    ): ExtractedWebPage? {
        val screenshot = screenshotPath?.takeIf { it.isNotBlank() } ?: return extracted
        if (!force && !extracted?.imageUrl.isNullOrBlank()) return extracted

        val domain = extractDomain(url)
        val base = extracted ?: ExtractedWebPage(
            title = fallbackTitle?.trim()?.takeIf { it.isNotEmpty() } ?: domain,
            description = "A page screenshot was saved; text extraction was unavailable.",
            imageUrl = null,
            author = null,
            siteName = domain,
            markdown = url
        )
        return base.copy(
            imageUrl = screenshot,
            markdown = base.markdown.trim().ifBlank { url }
        )
    }

    internal fun resolveBookmarkThumbnailAfterCache(
        candidateThumbnail: String?,
        screenshotFallbackPath: String?,
        thumbnailCachedLocally: Boolean,
        downloadImagesOffline: Boolean
    ): String? {
        val candidate = candidateThumbnail?.trim()?.takeIf { it.isNotEmpty() }
        val screenshot = screenshotFallbackPath?.trim()?.takeIf { it.isNotEmpty() }
            ?: return candidate
        if (candidate == null) return screenshot
        if (thumbnailCachedLocally) return candidate

        val normalizedPath = candidate.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        val isSvg = normalizedPath.endsWith(".svg")
        val isRemote = candidate.startsWith("http://", ignoreCase = true) ||
            candidate.startsWith("https://", ignoreCase = true)
        val isLocalPath = candidate.startsWith("/") || candidate.startsWith("file:", ignoreCase = true)

        return when {
            isSvg -> screenshot
            isLocalPath -> screenshot
            downloadImagesOffline && isRemote -> screenshot
            else -> candidate
        }
    }

    suspend fun saveExtractedClip(
        context: Context,
        url: String,
        extracted: ExtractedWebPage,
        baseTags: List<String> = emptyList(),
        archivePath: String? = null,
        createdIsoOverride: String? = null,
        existingFileOverride: File? = null,
        forceRefresh: Boolean = false,
        clipTypeOverride: String? = null,
        clipStatusOverride: String? = null,
        screenshotFallbackPath: String? = null,
        screenshotAlreadyAttempted: Boolean = false
    ): WebClipResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val settings = getSettings(appCtx)
        val canonical = canonicalizeUrl(url)

        val existingFile = existingFileOverride
            ?: canonical?.let { findClipByCanonicalUrlCached(appCtx, it) }
        if (existingFile != null && !forceRefresh && settings.duplicatePolicy == DuplicateClipPolicy.SKIP) {
            parseClipFile(existingFile)?.let { return@withContext WebClipResult.DuplicateSkipped(it) }
        }

        val existingRecord = existingFile?.let { parseClipFile(it) }
        val preservedAnnotations = existingFile?.takeIf { it.exists() }?.let {
            ReadItLaterParsers.extractUserAnnotations(readClipBody(it))
        }

        val sanitizedTitle = extracted.title?.trim()?.takeIf {
            it.isNotEmpty() && !HeadlessWebViewClipper.containsJsShellMarker(it)
        }
        val effectiveTitle = sanitizedTitle
            ?: existingRecord?.title?.takeIf { it.isNotBlank() && !HeadlessWebViewClipper.containsJsShellMarker(it) }
            ?: extractDomain(url)
        val existingUsableSummary = existingRecord?.summary?.trim()?.takeIf {
            it.isNotEmpty() &&
                it != "Fetching article in background…" &&
                !it.startsWith("Preview unavailable.") &&
                !HeadlessWebViewClipper.containsJsShellMarker(it)
        }
        val sanitizedDescription = extracted.description?.trim()?.takeIf {
            it.isNotEmpty() && !HeadlessWebViewClipper.containsJsShellMarker(it)
        }
        var summary = sanitizedDescription
            ?: existingUsableSummary
        val mergedTags = LinkedHashSet<String>().apply {
            normalizeBookmarkTags(existingRecord?.tags.orEmpty()).forEach(::add)
            normalizeBookmarkTags(baseTags).forEach(::add)
        }
        val rawBody = extracted.markdown.trim()
        var bodyMarkdown = if (rawBody.isBlank() || HeadlessWebViewClipper.isJsShellOrBlockedPage(extracted)) {
            url
        } else {
            rawBody
        }
        var autoPinned: Boolean? = null
        var autoArchived: Boolean? = null
        val mergedListIds = LinkedHashSet<String>().apply {
            existingRecord?.listIds?.forEach { if (it.isNotBlank()) add(it) }
        }
        val mergedAiTags = LinkedHashSet<String>().apply {
            normalizeBookmarkTags(existingRecord?.aiTags.orEmpty()).forEach(::add)
        }
        val detectedClipType = clipTypeOverride?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: if (url.substringBefore('?').lowercase(Locale.ROOT).endsWith(".pdf")) "pdf" else "link"

        // Apply user-configured ON_SAVE auto-rules
        for (rule in settings.rules) {
            if (rule.trigger != WebClipRuleTrigger.ON_SAVE) continue
            if (ruleMatchesValues(rule, url, effectiveTitle, mergedTags, detectedClipType)) {
                rule.addTags.forEach { t ->
                    TagSpacesSidecarCodec.sanitizeTagTitle(t)?.let { mergedTags.add(it) }
                }
                rule.addToListId?.takeIf { it.isNotBlank() }?.let { mergedListIds.add(it) }
                if (rule.autoPin) autoPinned = true
                if (rule.autoArchive) autoArchived = true
            }
        }

        var resolvedThumb = extracted.imageUrl?.takeIf { it.isNotBlank() } ?: resolveVideoFallbackThumbnail(url)
        var thumbnailCachedLocally = resolvedThumb
            ?.takeIf { it.startsWith("/") }
            ?.let { path -> File(path).let { it.isFile && it.length() > 0L } }
            ?: false
        val effectiveArchivePath = archivePath?.takeIf { it.isNotBlank() } ?: existingRecord?.archivePath

        // Cache thumbnail & inline article images locally for true offline reading. Keep a
        // screenshot candidate until the cache result confirms that a replacement thumbnail exists.
        val clipIdForAssets = existingRecord?.id ?: UUID.randomUUID().toString().replace("-", "")
        if (settings.downloadImagesOffline) {
            val cachedImages = runCatching {
                ReadItLaterParsers.cacheClipImagesLocally(
                    context = appCtx,
                    httpClient = activeHttpClient(settings.useBrowserCookies),
                    clipId = clipIdForAssets,
                    thumbnailUrl = resolvedThumb,
                    markdown = bodyMarkdown,
                    refererUrl = url
                )
            }.getOrNull()
            if (cachedImages != null) {
                resolvedThumb = cachedImages.thumbnailPathOrUrl
                thumbnailCachedLocally = cachedImages.thumbnailCachedLocally
                bodyMarkdown = cachedImages.markdown
            }
        }
        var usableScreenshotFallback = screenshotFallbackPath?.takeIf { path ->
            File(path).let { it.isFile && it.length() > 1024L }
        }
        var generatedScreenshotFallback: String? = null
        val thumbnailNeedsVisualFallback = !thumbnailCachedLocally && (
            resolvedThumb.isNullOrBlank() ||
                (settings.downloadImagesOffline &&
                    (resolvedThumb.startsWith("http://", ignoreCase = true) ||
                        resolvedThumb.startsWith("https://", ignoreCase = true))) ||
                resolvedThumb.substringBefore('?').substringBefore('#')
                    .endsWith(".svg", ignoreCase = true)
            )
        if (usableScreenshotFallback == null && !screenshotAlreadyAttempted && thumbnailNeedsVisualFallback && isSafePublicHttpUrl(url)) {
            val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips/assets/$clipIdForAssets")
                .apply { mkdirs() }
            val screenshotFile = File(
                assetsDir,
                "thumb_screenshot_${UUID.randomUUID().toString().take(8)}.jpg"
            )
            generatedScreenshotFallback = runCatching {
                HeadlessWebViewClipper.capture(
                    context = appCtx,
                    url = url,
                    saveScreenshotFile = screenshotFile,
                    useBrowserCookies = settings.useBrowserCookies
                )?.screenshotPath
            }.getOrNull()?.takeIf { path ->
                File(path).let { it.isFile && it.length() > 1024L }
            }
            usableScreenshotFallback = generatedScreenshotFallback
        }
        resolvedThumb = resolveBookmarkThumbnailAfterCache(
            candidateThumbnail = resolvedThumb,
            screenshotFallbackPath = usableScreenshotFallback,
            thumbnailCachedLocally = thumbnailCachedLocally,
            downloadImagesOffline = settings.downloadImagesOffline
        )
        // Preserve the existing bookmark preview if a refresh failed to yield a usable thumbnail.
        if (resolvedThumb.isNullOrBlank() && existingRecord?.thumbnailUrl?.isNotBlank() == true) {
            val prevThumb = existingRecord.thumbnailUrl.trim()
            val prevUsable = if (prevThumb.startsWith("/")) {
                File(prevThumb).let { it.isFile && it.length() > 0L }
            } else {
                true
            }
            if (prevUsable) {
                resolvedThumb = prevThumb
            }
        }

        // Re-attach preserved user highlights & personal notes so Refresh never wipes them!
        bodyMarkdown = ReadItLaterParsers.mergeUserAnnotations(bodyMarkdown, preservedAnnotations)

        val targetFile = runCatching {
            KnowledgeVaultManager.clipWebContentToVault(
                context = appCtx,
                url = url,
                title = effectiveTitle,
                rawContent = bodyMarkdown,
                isHtml = false,
                tags = mergedTags.toList(),
                canonicalUrl = canonical,
                summary = summary,
                author = extracted.author,
                siteName = extracted.siteName,
                thumbnailUrl = resolvedThumb,
                archivePath = effectiveArchivePath,
                clearCategory = true,
                isPinned = autoPinned ?: existingRecord?.isPinned,
                isArchived = autoArchived ?: existingRecord?.isArchived,
                isRead = existingRecord?.isRead,
                readingProgress = existingRecord?.readingProgress,
                publishedIso = extracted.publishedIso ?: existingRecord?.publishedIso,
                clipStatus = clipStatusOverride?.takeIf { it.isNotBlank() } ?: "ready",
                readingMinutes = estimateReadingMinutes(bodyMarkdown),
                clipType = detectedClipType,
                aiTags = mergedAiTags.toList(),
                listIds = mergedListIds.toList(),
                createdIsoOverride = createdIsoOverride,
                existingFileOverride = if (forceRefresh || settings.duplicatePolicy == DuplicateClipPolicy.OVERWRITE) existingFile else null
            )
        }.getOrElse { err ->
            generatedScreenshotFallback?.let { path -> runCatching { File(path).delete() } }
            return@withContext WebClipResult.Failed(err.message ?: "Failed to save web clip")
        }

        canonical?.let { canonicalPathIndex[it.lowercase(Locale.ROOT)] = targetFile.absolutePath }
        invalidateCacheFor(targetFile)

        runCatching {
            UnifiedKnowledgeIndexer.indexSingleFile(
                context = appCtx,
                file = targetFile,
                isVaultRoot = true
            )
        }
        // Publish the successfully extracted bookmark before the slower AI request. A delayed or
        // unavailable provider must never leave the user's bookmark stuck in "Fetching".
        notifyClipsChanged()

        if (settings.autoAiEnrichment && bodyMarkdown.length > 120 &&
            !clipStatusOverride.equals("partial", ignoreCase = true)
        ) {
            val aiEnrichment = try {
                generateAiEnrichment(appCtx, effectiveTitle, bodyMarkdown)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("WebClipperEngine", "Automatic bookmark AI enrichment failed", t)
                null
            }
            if (aiEnrichment != null) {
                val aiUpdated = updateClipMetadata(appCtx, targetFile, notifyListeners = false) { meta ->
                    val merged = mergeBookmarkAiTags(meta.tags, meta.aiTags, aiEnrichment.tags)
                    meta.copy(
                        summary = aiEnrichment.summary ?: meta.summary,
                        tags = merged.first,
                        aiTags = merged.second,
                        aiEnriched = true
                    )
                }
                if (aiUpdated != null) notifyClipsChanged()
            }
        }

        val record = parseClipFile(targetFile)
        if (record == null) {
            generatedScreenshotFallback?.let { path -> runCatching { File(path).delete() } }
            return@withContext WebClipResult.Failed("Saved clip could not be parsed")
        }
        if (!generatedScreenshotFallback.isNullOrBlank() && record.thumbnailUrl != generatedScreenshotFallback) {
            runCatching { File(generatedScreenshotFallback).delete() }
        }
        WebClipResult.Saved(record = record, updatedExisting = existingFile != null)
    }

    /**
     * Imports a Netscape Bookmark HTML file (Chrome, Firefox, Safari, Pocket, Raindrop),
     * preserving original save dates & folder names as tags, deduplicating via O(1) cached
     * canonical URL index, and queuing background enrichment via [WebClipWorker].
     */
    /**
     * Parses Netscape Bookmark HTML (Chrome, Firefox, Safari, Pocket, Raindrop) while pairing
     * `<H3>` headings strictly with their following `<DL>` / `</DL>` blocks so malformed or
     * unpaired tags cannot corrupt subsequent bookmarks' folder paths.
     */
    internal fun parseNetscapeBookmarksHtml(html: String): List<ParsedNetscapeBookmark> {
        val folderStack = ArrayDeque<String?>() // null marks a <DL> with no preceding <H3>
        var pendingFolder: String? = null
        val tokenRegex = Regex(
            """<H3\b[^>]*>([\s\S]*?)</H3>|<DL\b[^>]*>|</DL>|<A\b([^>]*)>([\s\S]*?)</A>""",
            RegexOption.IGNORE_CASE
        )
        val hrefRegex = Regex("""HREF=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val addDateRegex = Regex("""ADD_DATE=["']?(\d+)["']?""", RegexOption.IGNORE_CASE)
        val tagsAttrRegex = Regex("""TAGS=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

        val parsed = ArrayList<ParsedNetscapeBookmark>()
        for (match in tokenRegex.findAll(html)) {
            val raw = match.value
            when {
                raw.startsWith("<H3", ignoreCase = true) -> {
                    pendingFolder = cleanInline(match.groupValues[1]).takeIf { it.isNotBlank() }
                }
                raw.startsWith("<DL", ignoreCase = true) -> {
                    folderStack.addLast(pendingFolder)
                    pendingFolder = null
                }
                raw.equals("</DL>", ignoreCase = true) -> {
                    pendingFolder = null
                    if (folderStack.isNotEmpty()) folderStack.removeLast()
                }
                raw.startsWith("<A", ignoreCase = true) -> {
                    pendingFolder = null
                    val attrs = match.groupValues[2]
                    val title = cleanInline(match.groupValues[3])
                    val url = hrefRegex.find(attrs)?.groupValues?.getOrNull(1)?.trim() ?: continue
                    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                        continue
                    }
                    val addDateSec = addDateRegex.find(attrs)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    val attrTags = tagsAttrRegex.find(attrs)?.groupValues?.getOrNull(1)
                        ?.split(',')
                        ?.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }
                        .orEmpty()
                    val path = folderStack.mapNotNull { it }
                    parsed.add(
                        ParsedNetscapeBookmark(
                            url = url,
                            title = title,
                            folderPath = path,
                            addDateSeconds = addDateSec,
                            tags = attrTags
                        )
                    )
                }
            }
        }
        return parsed
    }

    suspend fun importNetscapeBookmarksHtml(
        context: Context,
        html: String,
        reuseFoldersAsTags: Boolean = true,
        enrichInBackground: Boolean = true
    ): BookmarkImportResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        // Prime canonical index once in O(N) instead of O(N^2) per bookmark!
        val existingCanonicals = HashSet<String>()
        listClips(appCtx).forEach { clip ->
            clip.canonicalUrl?.lowercase(Locale.ROOT)?.let { existingCanonicals.add(it) }
        }

        val parsedEntries = parseNetscapeBookmarksHtml(html)

        // Materialize nested BookmarkLists matching imported folder hierarchies
        val workingLists = getSettings(appCtx).lists.toMutableList()
        var listsModified = false
        fun ensureFolderListId(folderPath: List<String>): String? {
            if (folderPath.isEmpty()) return null
            var parentId: String? = null
            for (segment in folderPath) {
                val existing = workingLists.firstOrNull {
                    it.parentId == parentId && it.name.equals(segment, ignoreCase = true)
                }
                parentId = if (existing != null) {
                    existing.id
                } else {
                    val created = BookmarkList(name = segment, parentId = parentId)
                    workingLists.add(created)
                    listsModified = true
                    created.id
                }
            }
            return parentId
        }

        var imported = 0
        var skipped = 0
        val urlsToEnrich = ArrayList<String>()

        for (entry in parsedEntries) {
            val canonical = canonicalizeUrl(entry.url) ?: continue
            if (!existingCanonicals.add(canonical.lowercase(Locale.ROOT))) {
                skipped++
                continue
            }

            val leafListId = ensureFolderListId(entry.folderPath)
            val createdIso = entry.addDateSeconds?.let { formatEpochSecondsIso(it) }
            val tags = LinkedHashSet<String>().apply {
                add("imported")
                if (reuseFoldersAsTags && entry.folderPath.isNotEmpty()) {
                    TagSpacesSidecarCodec.sanitizeTagTitle(entry.folderPath.last())?.let(::add)
                }
                addAll(entry.tags)
            }.toList()

            val file = KnowledgeVaultManager.clipWebContentToVault(
                context = appCtx,
                url = entry.url,
                title = entry.title.ifBlank { extractDomain(entry.url) },
                rawContent = entry.url,
                isHtml = false,
                tags = tags,
                canonicalUrl = canonical,
                thumbnailUrl = resolveVideoFallbackThumbnail(entry.url),
                clearCategory = true,
                clipStatus = if (enrichInBackground) "pending" else "ready",
                readingMinutes = 1,
                listIds = listOfNotNull(leafListId),
                createdIsoOverride = createdIso
            )
            canonicalPathIndex[canonical.lowercase(Locale.ROOT)] = file.absolutePath
            invalidateCacheFor(file)
            runCatching { UnifiedKnowledgeIndexer.indexSingleFile(appCtx, file, isVaultRoot = true) }
            imported++
            urlsToEnrich.add(entry.url)
        }

        if (listsModified) {
            updateSettings(appCtx) { it.copy(lists = workingLists.toList()) }
        }
        if (enrichInBackground && urlsToEnrich.isNotEmpty()) {
            WebClipWorker.enqueueBatchEnrichment(appCtx, urlsToEnrich)
        }
        notifyClipsChanged()
        BookmarkImportResult(
            importedCount = imported,
            skippedDuplicates = skipped,
            queuedForEnrichment = if (enrichInBackground) urlsToEnrich.size else 0
        )
    }

    suspend fun exportNetscapeBookmarksHtml(context: Context): File = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val clips = listClips(appCtx)
        val outDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val outFile = File(outDir, "Emre_Bookmarks_$stamp.html")

        val html = buildString {
            appendLine("<!DOCTYPE NETSCAPE-Bookmark-file-1>")
            appendLine("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">")
            appendLine("<TITLE>Emre Bookmarks</TITLE>")
            appendLine("<H1>Emre Bookmarks</H1>")
            appendLine("<DL><p>")
            appendLine("    <DT><H3>Bookmarks</H3>")
            appendLine("    <DL><p>")
            for (clip in clips) {
                val href = escapeHtml(clip.url ?: "")
                if (href.isBlank()) continue
                val addDate = clip.createdMillis / 1000L
                val tagsAttr = escapeHtml(clip.tags.joinToString(","))
                appendLine("        <DT><A HREF=\"$href\" ADD_DATE=\"$addDate\" TAGS=\"$tagsAttr\">${escapeHtml(clip.title)}</A>")
                if (!clip.summary.isNullOrBlank()) {
                    appendLine("        <DD>${escapeHtml(clip.summary)}")
                }
            }
            appendLine("    </DL><p>")
            appendLine("</DL><p>")
        }
        outFile.writeText(html, Charsets.UTF_8)
        outFile
    }

    /**
     * Exports all highlights across all clips into a single Obsidian/Readwise-ready Markdown digest.
     */
    suspend fun exportHighlightsMarkdown(context: Context): File = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val allHighlights = listAllHighlights(appCtx)
        val outDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "notes").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val outFile = File(outDir, "Highlights_Digest_$stamp.md")
        val grouped = allHighlights.groupBy { it.clipTitle }
        val md = buildString {
            appendLine("# Reading Highlights Digest")
            appendLine()
            for ((title, items) in grouped) {
                val first = items.first()
                if (!first.clipUrl.isNullOrBlank()) {
                    appendLine("## [$title](${first.clipUrl})")
                } else {
                    appendLine("## $title")
                }
                appendLine()
                for (h in items) {
                    appendLine("> ==${h.text}==")
                    if (!h.note.isNullOrBlank()) {
                        appendLine("> Note: ${h.note}")
                    }
                    appendLine()
                }
            }
        }
        outFile.writeText(md, Charsets.UTF_8)
        outFile
    }

    suspend fun previewTidyUpTags(context: Context): TagTidyPlan = withContext(Dispatchers.IO) {
        val clips = listClips(context.applicationContext)
        val counts = HashMap<String, Int>()
        clips.forEach { clip ->
            clip.tags.forEach { t ->
                val norm = t.lowercase(Locale.ROOT).replace('_', '-').trim('-')
                if (norm.isNotEmpty()) counts[norm] = (counts[norm] ?: 0) + 1
            }
        }

        val merges = LinkedHashMap<String, String>()
        for (tag in counts.keys.sorted()) {
            val singular = if (tag.length > 4 && tag.endsWith("s") && !tag.endsWith("ss")) tag.dropLast(1) else null
            if (singular != null && counts.containsKey(singular)) {
                merges[tag] = singular
            }
        }

        var affected = 0
        for (clip in clips) {
            val normalized = clip.tags
                .map { t ->
                    val norm = t.lowercase(Locale.ROOT).replace('_', '-').trim('-')
                    merges[norm] ?: norm
                }
                .filter { it.isNotEmpty() }
                .distinct()
            if (normalized != clip.tags) affected++
        }
        TagTidyPlan(merges = merges, affectedClipCount = affected)
    }

    suspend fun applyTidyUpTags(context: Context, plan: TagTidyPlan): TagTidyResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val clips = listClips(appCtx)
        val previousTags = LinkedHashMap<String, List<String>>()
        var updatedClips = 0
        for (clip in clips) {
            val normalized = clip.tags
                .map { t ->
                    val norm = t.lowercase(Locale.ROOT).replace('_', '-').trim('-')
                    plan.merges[norm] ?: norm
                }
                .filter { it.isNotEmpty() }
                .distinct()
            if (normalized != clip.tags) {
                previousTags[clip.file.absolutePath] = clip.tags
                updateClipMetadata(appCtx, clip.file, notifyListeners = false) { meta -> meta.copy(tags = normalized) }
                updatedClips++
            }
        }
        if (updatedClips > 0) notifyClipsChanged()
        TagTidyResult(
            mergedTagCount = plan.merges.size,
            updatedClipCount = updatedClips,
            previousTagsByPath = previousTags
        )
    }

    suspend fun undoTidyUpTags(context: Context, previousTagsByPath: Map<String, List<String>>): Int = withContext(Dispatchers.IO) {
        if (previousTagsByPath.isEmpty()) return@withContext 0
        val appCtx = context.applicationContext
        var restored = 0
        for ((path, oldTags) in previousTagsByPath) {
            val file = File(path)
            if (file.exists()) {
                updateClipMetadata(appCtx, file, notifyListeners = false) { meta -> meta.copy(tags = oldTags) }
                restored++
            }
        }
        if (restored > 0) notifyClipsChanged()
        restored
    }

    fun togglePin(context: Context, file: File): WebClipRecord? =
        updateClipMetadata(context, file) { it.copy(isPinned = !it.isPinned) }

    fun toggleArchive(context: Context, file: File): WebClipRecord? {
        val rules = getSettings(context).rules.filter { it.trigger == WebClipRuleTrigger.ON_ARCHIVE }
        return updateClipMetadata(context, file) { meta ->
            val nextArchived = !meta.isArchived
            val base = meta.copy(isArchived = nextArchived)
            if (nextArchived && rules.isNotEmpty()) applyRulesToMetadata(base, rules) else base
        }
    }

    fun toggleRead(context: Context, file: File): WebClipRecord? {
        val autoArchive = getSettings(context).autoArchiveOnRead
        return updateClipMetadata(context, file) { meta ->
            val nextRead = !meta.isRead
            meta.copy(
                isRead = nextRead,
                isArchived = if (nextRead && autoArchive) true else meta.isArchived
            )
        }
    }

    fun markRead(context: Context, file: File, isRead: Boolean): WebClipRecord? {
        val autoArchive = getSettings(context).autoArchiveOnRead
        return updateClipMetadata(context, file) { meta ->
            meta.copy(
                isRead = isRead,
                isArchived = if (isRead && autoArchive) true else meta.isArchived
            )
        }
    }

    fun updateReadingProgress(context: Context, file: File, progress: Float): WebClipRecord? {
        val clamped = progress.coerceIn(0f, 1f)
        val autoArchive = getSettings(context).autoArchiveOnRead
        val reachedEnd = clamped >= 0.90f
        return updateClipMetadata(context, file, notifyListeners = false) { meta ->
            val nextRead = meta.isRead || reachedEnd
            meta.copy(
                readingProgress = max(meta.readingProgress, clamped),
                isRead = nextRead,
                isArchived = if (reachedEnd && autoArchive) true else meta.isArchived
            )
        }
    }

    fun bulkMarkRead(context: Context, files: List<File>, isRead: Boolean) {
        files.forEach { markRead(context, it, isRead) }
        notifyClipsChanged()
    }

    /**
     * Renames a bookmark tag (and any slash-delimited child tags) across all active clips.
     */
    fun renameTag(context: Context, oldTag: String, newTag: String): Int {
        val oldClean = oldTag.trim().trimStart('#').trim('/')
        val newClean = newTag.trim().trimStart('#').trim('/')
        if (oldClean.isEmpty() || newClean.isEmpty() || oldClean.equals(newClean, ignoreCase = true)) return 0
        var updatedCount = 0
        fun remap(raw: String): String {
            val clean = raw.trim().trimStart('#').trim('/')
            return when {
                clean.equals(oldClean, ignoreCase = true) -> newClean
                clean.startsWith("$oldClean/", ignoreCase = true) -> newClean + clean.substring(oldClean.length)
                else -> raw
            }
        }
        listClips(context).forEach { clip ->
            val nextTags = normalizeBookmarkTags(clip.tags.map(::remap))
            val nextAiTags = normalizeBookmarkTags(clip.aiTags.map(::remap))
            if (nextTags != clip.tags || nextAiTags != clip.aiTags) {
                updateClipMetadata(context, clip.file) { meta ->
                    meta.copy(tags = nextTags, aiTags = nextAiTags)
                }
                updatedCount++
            }
        }
        return updatedCount
    }

    /**
     * Deletes a bookmark tag (and optionally its slash-delimited child tags) across all active clips.
     */
    fun deleteTag(context: Context, tagPath: String, includeChildren: Boolean = true): Int {
        val target = tagPath.trim().trimStart('#').trim('/')
        if (target.isEmpty()) return 0
        var updatedCount = 0
        fun matches(raw: String): Boolean {
            val clean = raw.trim().trimStart('#').trim('/')
            return clean.equals(target, ignoreCase = true) ||
                (includeChildren && clean.startsWith("$target/", ignoreCase = true))
        }
        listClips(context).forEach { clip ->
            val nextTags = clip.tags.filterNot(::matches)
            val nextAiTags = clip.aiTags.filterNot(::matches)
            if (nextTags.size != clip.tags.size || nextAiTags.size != clip.aiTags.size) {
                updateClipMetadata(context, clip.file) { meta ->
                    meta.copy(tags = nextTags, aiTags = nextAiTags)
                }
                updatedCount++
            }
        }
        return updatedCount
    }

    fun bulkAddTags(context: Context, files: List<File>, tagsToAdd: List<String>) {
        val clean = normalizeBookmarkTags(tagsToAdd)
        if (clean.isEmpty()) return
        val rules = getSettings(context).rules.filter { it.trigger == WebClipRuleTrigger.ON_TAG_CHANGE }
        files.forEach { file ->
            updateClipMetadata(context, file, notifyListeners = false) { meta ->
                val updated = meta.copy(
                    tags = normalizeBookmarkTags(meta.tags + clean),
                    aiTags = normalizeBookmarkTags(meta.aiTags)
                        .filterNot { ai -> clean.any { it.equals(ai, ignoreCase = true) } }
                )
                if (rules.isNotEmpty()) applyRulesToMetadata(updated, rules) else updated
            }
        }
        notifyClipsChanged()
    }

    fun updateTags(context: Context, file: File, tags: List<String>): WebClipRecord? {
        val cleanTags = normalizeBookmarkTags(tags)
        val rules = getSettings(context).rules.filter { it.trigger == WebClipRuleTrigger.ON_TAG_CHANGE }
        return updateClipMetadata(context, file) { meta ->
            val cleanLower = cleanTags.map { it.lowercase(Locale.ROOT) }.toSet()
            val updated = meta.copy(
                tags = cleanTags,
                aiTags = normalizeBookmarkTags(meta.aiTags)
                    .filter { it.lowercase(Locale.ROOT) in cleanLower }
            )
            if (rules.isNotEmpty()) applyRulesToMetadata(updated, rules) else updated
        }
    }

    private fun ruleMatchesValues(
        rule: WebClipRule,
        url: String?,
        title: String,
        tags: Collection<String>,
        clipType: String
    ): Boolean {
        val hasAnyCondition = rule.urlContains.isNotBlank() ||
            rule.titleContains.isNotBlank() ||
            rule.hasTag.isNotBlank() ||
            !rule.clipTypeFilter.isNullOrBlank()
        if (!hasAnyCondition) return false
        if (rule.urlContains.isNotBlank()) {
            val lowerUrl = url.orEmpty().lowercase(Locale.ROOT)
            if (!lowerUrl.contains(rule.urlContains.lowercase(Locale.ROOT))) return false
        }
        if (rule.titleContains.isNotBlank()) {
            if (!title.lowercase(Locale.ROOT).contains(rule.titleContains.lowercase(Locale.ROOT))) return false
        }
        if (rule.hasTag.isNotBlank()) {
            val expectedTag = normalizeBookmarkTag(rule.hasTag) ?: return false
            if (tags.none { normalizeBookmarkTag(it)?.equals(expectedTag, ignoreCase = true) == true }) return false
        }
        if (!rule.clipTypeFilter.isNullOrBlank()) {
            if (!clipType.equals(rule.clipTypeFilter, ignoreCase = true)) return false
        }
        return true
    }

    private fun applyRulesToMetadata(meta: VaultNoteMetadata, rules: List<WebClipRule>): VaultNoteMetadata {
        var current = meta
        val clipType = meta.clipType ?: if (meta.sourceUrl.isNullOrBlank()) "note" else "link"
        for (rule in rules) {
            if (ruleMatchesValues(rule, current.sourceUrl, current.title, current.tags, clipType)) {
                val nextTags = normalizeBookmarkTags(
                    current.tags + rule.addTags.mapNotNull(::normalizeBookmarkTag)
                )
                val nextLists = rule.addToListId?.takeIf { it.isNotBlank() }?.let { (current.listIds + it).distinct() } ?: current.listIds
                current = current.copy(
                    tags = nextTags,
                    listIds = nextLists,
                    isPinned = if (rule.autoPin) true else current.isPinned,
                    isArchived = if (rule.autoArchive) true else current.isArchived
                )
            }
        }
        return current
    }

    /**
     * Saves a standalone quick text note directly into the Bookmarks library (`clipType = "note"`).
     */
    suspend fun saveQuickNoteBookmark(
        context: Context,
        title: String?,
        body: String,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cleanBody = body.trim()
        if (cleanBody.isEmpty()) return@withContext WebClipResult.Failed("Note body is empty")
        val settings = getSettings(appCtx)
        val effectiveTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: cleanBody.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(72)
            ?: "Quick Note"
        val mergedTags = LinkedHashSet<String>().apply {
            add("quick-note")
            tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach(::add)
        }
        val mergedLists = LinkedHashSet<String>(listIds.filter { it.isNotBlank() })
        var autoPin = false
        var autoArchive = false
        for (rule in settings.rules) {
            if (rule.trigger != WebClipRuleTrigger.ON_SAVE) continue
            if (ruleMatchesValues(rule, null, effectiveTitle, mergedTags, "note")) {
                rule.addTags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach { mergedTags.add(it) }
                rule.addToListId?.takeIf { it.isNotBlank() }?.let { mergedLists.add(it) }
                if (rule.autoPin) autoPin = true
                if (rule.autoArchive) autoArchive = true
            }
        }
        val targetFile = runCatching {
            KnowledgeVaultManager.clipWebContentToVault(
                context = appCtx,
                url = null,
                title = effectiveTitle,
                rawContent = cleanBody,
                isHtml = false,
                tags = mergedTags.toList(),
                summary = cleanBody.replace(Regex("\\s+"), " ").take(180),
                clearCategory = true,
                isPinned = autoPin,
                isArchived = autoArchive,
                clipStatus = "ready",
                readingMinutes = estimateReadingMinutes(cleanBody),
                clipType = "note",
                listIds = mergedLists.toList()
            )
        }.getOrElse { return@withContext WebClipResult.Failed(it.message ?: "Could not save note") }

        invalidateCacheFor(targetFile)
        runCatching { UnifiedKnowledgeIndexer.indexSingleFile(appCtx, targetFile, isVaultRoot = true) }
        notifyClipsChanged()
        val record = parseClipFile(targetFile) ?: return@withContext WebClipResult.Failed("Saved note could not be parsed")
        WebClipResult.Saved(record = record, updatedExisting = false)
    }

    /**
     * Saves a shared or picked image as a Bookmark with on-device ML Kit OCR text extraction.
     */
    suspend fun saveImageBookmark(
        context: Context,
        imageUri: Uri,
        title: String? = null,
        note: String? = null,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val clipId = UUID.randomUUID().toString().replace("-", "")
        val displayName = resolveContentDisplayName(appCtx, imageUri)
        val ext = displayName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
            ?.takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") } ?: "jpg"
        val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips/assets").apply { mkdirs() }
        val localImageFile = File(assetsDir, "img_${clipId}.$ext")
        val copied = runCatching {
            appCtx.contentResolver.openInputStream(imageUri)?.use { input ->
                localImageFile.outputStream().use { output -> input.copyTo(output) }
            } != null && localImageFile.exists() && localImageFile.length() > 0L
        }.getOrDefault(false)
        if (!copied) {
            localImageFile.delete()
            return@withContext WebClipResult.Failed("Could not read image")
        }

        val ocrText = runCatching {
            MlKitOcr.recognize(appCtx, Uri.fromFile(localImageFile))
        }.getOrDefault("").trim()

        val effectiveTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: displayName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            ?: ocrText.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(64)
            ?: "Saved Image"

        val bodyMarkdown = buildString {
            appendLine("![$effectiveTitle](${localImageFile.absolutePath})")
            appendLine()
            if (!note.isNullOrBlank()) {
                appendLine(note.trim())
                appendLine()
            }
            if (ocrText.isNotBlank()) {
                appendLine("## Extracted Text (OCR)")
                appendLine()
                appendLine(ocrText)
            }
        }.trim()

        val settings = getSettings(appCtx)
        val mergedTags = LinkedHashSet<String>().apply {
            add("image")
            if (ocrText.isNotBlank()) add("ocr")
            tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach(::add)
        }
        val mergedAiTags = LinkedHashSet<String>()
        val mergedLists = LinkedHashSet<String>(listIds.filter { it.isNotBlank() })
        var summary = ocrText.replace(Regex("\\s+"), " ").take(180).takeIf { it.isNotBlank() } ?: note?.trim()?.take(180)
        var autoPin = false
        var autoArchive = false

        for (rule in settings.rules) {
            if (rule.trigger != WebClipRuleTrigger.ON_SAVE) continue
            if (ruleMatchesValues(rule, null, effectiveTitle, mergedTags, "image")) {
                rule.addTags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach { mergedTags.add(it) }
                rule.addToListId?.takeIf { it.isNotBlank() }?.let { mergedLists.add(it) }
                if (rule.autoPin) autoPin = true
                if (rule.autoArchive) autoArchive = true
            }
        }

        if (settings.autoAiEnrichment && ocrText.length > 60) {
            val aiEnrichment = runCatching {
                generateAiEnrichment(appCtx, effectiveTitle, ocrText)
            }.getOrNull()
            if (aiEnrichment != null) {
                if (!aiEnrichment.summary.isNullOrBlank()) summary = aiEnrichment.summary
                val merged = mergeBookmarkAiTags(mergedTags.toList(), mergedAiTags.toList(), aiEnrichment.tags)
                mergedTags.clear()
                mergedTags.addAll(merged.first)
                mergedAiTags.clear()
                mergedAiTags.addAll(merged.second)
            }
        }

        val targetFile = runCatching {
            KnowledgeVaultManager.clipWebContentToVault(
                context = appCtx,
                url = null,
                title = effectiveTitle,
                rawContent = bodyMarkdown,
                isHtml = false,
                tags = mergedTags.toList(),
                summary = summary,
                thumbnailUrl = localImageFile.absolutePath,
                clearCategory = true,
                isPinned = autoPin,
                isArchived = autoArchive,
                clipStatus = "ready",
                readingMinutes = estimateReadingMinutes(bodyMarkdown),
                clipType = "image",
                aiTags = mergedAiTags.toList(),
                listIds = mergedLists.toList()
            )
        }.getOrElse { return@withContext WebClipResult.Failed(it.message ?: "Could not save image bookmark") }

        invalidateCacheFor(targetFile)
        runCatching { UnifiedKnowledgeIndexer.indexSingleFile(appCtx, targetFile, isVaultRoot = true) }
        notifyClipsChanged()
        val record = parseClipFile(targetFile) ?: return@withContext WebClipResult.Failed("Saved image could not be parsed")
        WebClipResult.Saved(record = record, updatedExisting = false)
    }

    /**
     * Saves a shared or picked local PDF as a searchable Bookmark (text extraction + scanned PDF OCR fallback).
     */
    suspend fun savePdfBookmark(
        context: Context,
        pdfUri: Uri,
        title: String? = null,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val clipId = UUID.randomUUID().toString().replace("-", "")
        val displayName = resolveContentDisplayName(appCtx, pdfUri) ?: "document_$clipId.pdf"
        val bytes = runCatching {
            appCtx.contentResolver.openInputStream(pdfUri)?.use { it.readBytes() }
        }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            return@withContext WebClipResult.Failed("Could not read PDF file")
        }

        val extracted = runCatching {
            ReadItLaterParsers.extractPdfFromBytes(
                context = appCtx,
                bytes = bytes,
                url = pdfUri.toString(),
                clipId = clipId,
                suggestedFileName = displayName
            )
        }.getOrNull() ?: return@withContext WebClipResult.Failed("Could not extract PDF content")

        val effectiveTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: extracted.title?.takeIf { it.isNotBlank() }
            ?: displayName.substringBeforeLast('.')
        val bodyMarkdown = extracted.markdown.trim().ifBlank { "_PDF saved: ${displayName}_" }

        val settings = getSettings(appCtx)
        val mergedTags = LinkedHashSet<String>().apply {
            add("pdf")
            tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach(::add)
        }
        val mergedAiTags = LinkedHashSet<String>()
        val mergedLists = LinkedHashSet<String>(listIds.filter { it.isNotBlank() })
        var summary = extracted.description?.takeIf { it.isNotBlank() }
        var autoPin = false
        var autoArchive = false

        for (rule in settings.rules) {
            if (rule.trigger != WebClipRuleTrigger.ON_SAVE) continue
            if (ruleMatchesValues(rule, null, effectiveTitle, mergedTags, "pdf")) {
                rule.addTags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach { mergedTags.add(it) }
                rule.addToListId?.takeIf { it.isNotBlank() }?.let { mergedLists.add(it) }
                if (rule.autoPin) autoPin = true
                if (rule.autoArchive) autoArchive = true
            }
        }

        if (settings.autoAiEnrichment && bodyMarkdown.length > 120) {
            val aiEnrichment = runCatching {
                generateAiEnrichment(appCtx, effectiveTitle, bodyMarkdown)
            }.getOrNull()
            if (aiEnrichment != null) {
                if (!aiEnrichment.summary.isNullOrBlank()) summary = aiEnrichment.summary
                val merged = mergeBookmarkAiTags(mergedTags.toList(), mergedAiTags.toList(), aiEnrichment.tags)
                mergedTags.clear()
                mergedTags.addAll(merged.first)
                mergedAiTags.clear()
                mergedAiTags.addAll(merged.second)
            }
        }

        val targetFile = runCatching {
            KnowledgeVaultManager.clipWebContentToVault(
                context = appCtx,
                url = null,
                title = effectiveTitle,
                rawContent = bodyMarkdown,
                isHtml = false,
                tags = mergedTags.toList(),
                summary = summary,
                siteName = "PDF",
                thumbnailUrl = extracted.imageUrl,
                clearCategory = true,
                isPinned = autoPin,
                isArchived = autoArchive,
                clipStatus = "ready",
                readingMinutes = estimateReadingMinutes(bodyMarkdown),
                clipType = "pdf",
                aiTags = mergedAiTags.toList(),
                listIds = mergedLists.toList()
            )
        }.getOrElse { return@withContext WebClipResult.Failed(it.message ?: "Could not save PDF bookmark") }

        invalidateCacheFor(targetFile)
        runCatching { UnifiedKnowledgeIndexer.indexSingleFile(appCtx, targetFile, isVaultRoot = true) }
        notifyClipsChanged()
        val record = parseClipFile(targetFile) ?: return@withContext WebClipResult.Failed("Saved PDF could not be parsed")
        WebClipResult.Saved(record = record, updatedExisting = false)
    }

    private fun resolveContentDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.trim()?.takeIf { it.isNotEmpty() } else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    fun addHighlight(
        context: Context,
        file: File,
        highlightText: String,
        note: String? = null,
        color: String = "yellow"
    ): WebClipRecord? {
        val clean = highlightText.trim()
        if (clean.isEmpty() || !file.exists()) return null
        val safeColor = color.lowercase(Locale.ROOT).takeIf { it in setOf("yellow", "green", "blue", "pink") } ?: "yellow"
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, fallbackTitle = file.nameWithoutExtension)
            val updatedBody = ReadItLaterParsers.insertHighlightIntoBody(
                body = parsed.body,
                highlightText = clean,
                note = note,
                color = safeColor
            )
            val updatedMeta = parsed.metadata.copy(updatedIso = KnowledgeVaultManager.nowIsoUtc())
            file.writeText(
                KnowledgeVaultManager.renderMarkdownWithFrontmatter(updatedMeta, updatedBody),
                Charsets.UTF_8
            )
            invalidateCacheFor(file)
            UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, file, isVaultRoot = true)
            notifyClipsChanged()
            parseClipFile(file)
        }.getOrNull()
    }

    fun updatePersonalNote(context: Context, file: File, note: String): WebClipRecord? {
        if (!file.exists()) return null
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, fallbackTitle = file.nameWithoutExtension)
            val updatedBody = ReadItLaterParsers.replacePersonalNoteInBody(parsed.body, note)
            val updatedMeta = parsed.metadata.copy(updatedIso = KnowledgeVaultManager.nowIsoUtc())
            file.writeText(
                KnowledgeVaultManager.renderMarkdownWithFrontmatter(updatedMeta, updatedBody),
                Charsets.UTF_8
            )
            invalidateCacheFor(file)
            UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, file, isVaultRoot = true)
            notifyClipsChanged()
            parseClipFile(file)
        }.getOrNull()
    }

    fun listAllHighlights(context: Context): List<ClipHighlight> {
        val clips = listClips(context)
        val all = ArrayList<ClipHighlight>()
        for (clip in clips) {
            if (clip.highlightsCount <= 0) continue
            val body = readClipBody(clip.file)
            all.addAll(
                ReadItLaterParsers.parseHighlightsFromBody(
                    body = body,
                    clipFile = clip.file,
                    clipTitle = clip.title,
                    clipDomain = clip.domain,
                    clipUrl = clip.url
                )
            )
        }
        return all
    }

    /**
     * Full-text search across bookmark metadata AND saved article body content.
     * Returns matched clips paired with an optional body snippet when the match occurred in the body.
     */
    /**
     * Searches scoped bookmarks using Keyword, Hybrid (RRF of lexical + dense semantic embeddings),
     * or Semantic-only mode via [MediaKnowledgeStore] and [MediaKnowledgeEmbedder].
     */
    suspend fun searchClips(
        context: Context,
        scopedClips: List<WebClipRecord>,
        query: String,
        mode: BookmarkSearchMode = BookmarkSearchMode.HYBRID
    ): List<Pair<WebClipRecord, String?>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext scopedClips.map { it to null }
        val appCtx = context.applicationContext
        val byUri = scopedClips.associateBy { KnowledgeUri.forNote(it.file.absolutePath) }
        val candidateUris = byUri.keys
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val store = MediaKnowledgeStore.getInstance(appCtx)

        // Fast in-memory metadata match (zero disk I/O)
        val metaMatches = searchClipsMetadataOnly(scopedClips, trimmed)
        val ftsHits = if (candidateUris.isNotEmpty()) {
            runCatching {
                store.searchLexicalChunks(
                    query = trimmed,
                    modelId = profile.knowledgeModelId,
                    candidateUris = candidateUris,
                    limit = 60,
                    maxChunksPerUri = 1
                )
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        if (mode == BookmarkSearchMode.KEYWORD) {
            if (ftsHits.isNotEmpty() || scopedClips.size > 150) {
                val seen = LinkedHashSet<String>()
                val combined = ArrayList<Pair<WebClipRecord, String?>>()
                metaMatches.forEach { clip ->
                    if (seen.add(clip.file.absolutePath)) combined.add(clip to null)
                }
                ftsHits.forEach { hit ->
                    val clip = byUri[hit.mediaUri] ?: return@forEach
                    if (seen.add(clip.file.absolutePath)) {
                        val s = hit.chunkText.replace(Regex("\\s+"), " ").trim().take(160)
                        combined.add(clip to if (s.isNotBlank()) "…$s…" else null)
                    }
                }
                return@withContext combined
            }
            // Small unindexed library fallback
            return@withContext searchClipsFullText(scopedClips, trimmed)
        }

        val queryVec = runCatching {
            MediaKnowledgeEmbedder.embedQuery(appCtx, trimmed, profile)
        }.getOrNull()

        val semanticHits = if (queryVec != null && queryVec.isNotEmpty() && candidateUris.isNotEmpty()) {
            runCatching {
                store.searchSimilarChunks(
                    queryEmbedding = queryVec,
                    candidateUris = candidateUris,
                    minSimilarity = 0.22f,
                    limit = 40,
                    maxChunksPerUri = 1,
                    modelId = profile.knowledgeModelId
                )
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        if (mode == BookmarkSearchMode.SEMANTIC) {
            if (semanticHits.isNotEmpty()) {
                return@withContext semanticHits.mapNotNull { hit ->
                    val clip = byUri[hit.mediaUri] ?: return@mapNotNull null
                    val snippet = hit.chunkText.replace(Regex("\\s+"), " ").trim().take(160)
                    clip to if (snippet.isNotBlank()) "…$snippet…" else null
                }
            }
            // Graceful fallback when local embedding model isn't downloaded or indexed yet
            return@withContext if (ftsHits.isNotEmpty() || scopedClips.size > 150) {
                metaMatches.map { it to null } + ftsHits.mapNotNull { hit ->
                    val clip = byUri[hit.mediaUri] ?: return@mapNotNull null
                    if (metaMatches.any { it.file.absolutePath == clip.file.absolutePath }) return@mapNotNull null
                    val s = hit.chunkText.replace(Regex("\\s+"), " ").trim().take(160)
                    clip to if (s.isNotBlank()) "…$s…" else null
                }
            } else {
                searchClipsFullText(scopedClips, trimmed)
            }
        }

        // HYBRID: Reciprocal Rank Fusion (k = 60) over metadata + FTS4 lexical + dense semantic (no full-file disk scan)
        val keywordResults = if (ftsHits.isEmpty() && semanticHits.isEmpty() && scopedClips.size <= 150) {
            searchClipsFullText(scopedClips, trimmed)
        } else {
            metaMatches.map { it to null }
        }

        val rrfK = 60f
        val scores = LinkedHashMap<String, Float>()
        val snippets = HashMap<String, String?>()
        val clipByPath = scopedClips.associateBy { it.file.absolutePath }

        keywordResults.forEachIndexed { idx, (clip, snip) ->
            val path = clip.file.absolutePath
            scores[path] = (scores[path] ?: 0f) + 1.2f / (rrfK + idx + 1)
            if (snip != null && !snippets.containsKey(path)) snippets[path] = snip
        }
        ftsHits.forEachIndexed { idx, hit ->
            val clip = byUri[hit.mediaUri] ?: return@forEachIndexed
            val path = clip.file.absolutePath
            scores[path] = (scores[path] ?: 0f) + 1.0f / (rrfK + idx + 1)
            if (!snippets.containsKey(path)) {
                val s = hit.chunkText.replace(Regex("\\s+"), " ").trim().take(160)
                if (s.isNotBlank()) snippets[path] = "…$s…"
            }
        }
        semanticHits.forEachIndexed { idx, hit ->
            val clip = byUri[hit.mediaUri] ?: return@forEachIndexed
            val path = clip.file.absolutePath
            scores[path] = (scores[path] ?: 0f) + 1.1f / (rrfK + idx + 1)
            if (!snippets.containsKey(path)) {
                val s = hit.chunkText.replace(Regex("\\s+"), " ").trim().take(160)
                if (s.isNotBlank()) snippets[path] = "…$s…"
            }
        }

        scores.entries
            .sortedByDescending { it.value }
            .mapNotNull { (path, _) -> clipByPath[path]?.let { it to snippets[path] } }
    }

    private fun searchClipsMetadataOnly(
        scopedClips: List<WebClipRecord>,
        query: String
    ): List<WebClipRecord> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return scopedClips
        val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        return scopedClips.filter { clip ->
            val metaHaystack = "${clip.title} ${clip.domain} ${clip.url.orEmpty()} ${clip.summary.orEmpty()} ${clip.author.orEmpty()} ${clip.tags.joinToString(" ")}".lowercase(Locale.ROOT)
            tokens.all { metaHaystack.contains(it) }
        }
    }

    fun searchClipsFullText(
        scopedClips: List<WebClipRecord>,
        query: String
    ): List<Pair<WebClipRecord, String?>> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return scopedClips.map { it to null }
        val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        val results = ArrayList<Pair<WebClipRecord, String?>>()
        for (clip in scopedClips) {
            val metaHaystack = "${clip.title} ${clip.domain} ${clip.url.orEmpty()} ${clip.summary.orEmpty()} ${clip.author.orEmpty()} ${clip.tags.joinToString(" ")}".lowercase(Locale.ROOT)
            if (tokens.all { metaHaystack.contains(it) }) {
                results.add(clip to null)
                continue
            }
            val body = readClipBody(clip.file)
            val lowerBody = body.lowercase(Locale.ROOT)
            if (tokens.all { lowerBody.contains(it) }) {
                val idx = lowerBody.indexOf(tokens.first())
                val start = max(0, idx - 45)
                val end = minOf(body.length, idx + 115)
                val snippet = body.substring(start, end)
                    .replace(Regex("\\s+"), " ")
                    .trim()
                results.add(clip to "…$snippet…")
            }
        }
        return results
    }

    fun readClipBody(file: File): String {
        if (!file.exists()) return ""
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, file.nameWithoutExtension).body
        }.getOrDefault("")
    }

    private fun updateClipMetadata(
        context: Context,
        file: File,
        notifyListeners: Boolean = true,
        transform: (VaultNoteMetadata) -> VaultNoteMetadata
    ): WebClipRecord? {
        if (!file.exists()) return null
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, fallbackTitle = file.nameWithoutExtension)
            val transformedMeta = transform(parsed.metadata)
            val normalizedTags = normalizeBookmarkTags(transformedMeta.tags)
            val normalizedTagKeys = normalizedTags.map { it.lowercase(Locale.ROOT) }.toSet()
            val updatedMeta = transformedMeta.copy(
                category = null,
                tags = normalizedTags,
                aiTags = normalizeBookmarkTags(transformedMeta.aiTags)
                    .filter { it.lowercase(Locale.ROOT) in normalizedTagKeys },
                updatedIso = KnowledgeVaultManager.nowIsoUtc()
            )
            file.writeText(
                KnowledgeVaultManager.renderMarkdownWithFrontmatter(updatedMeta, parsed.body),
                Charsets.UTF_8
            )
            invalidateCacheFor(file)
            UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, file, isVaultRoot = true)
            if (notifyListeners) notifyClipsChanged()
            parseClipFile(file)
        }.getOrNull()
    }

    fun resolveArchiveOutputFile(context: Context, clipFile: File): File {
        val dir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/archives").apply { mkdirs() }
        return File(dir, "${clipFile.nameWithoutExtension}.mht")
    }

    fun attachArchivePath(context: Context, clipFile: File, archivePath: String) {
        updateClipMetadata(context, clipFile) { it.copy(archivePath = archivePath) }
    }

    fun listClips(context: Context): List<WebClipRecord> {
        val clipsDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips")
        if (!clipsDir.exists() || !clipsDir.isDirectory) return emptyList()
        val files = clipsDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            ?: return emptyList()
        val appCtx = context.applicationContext
        val migrationPrefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!migrationPrefs.getBoolean(KEY_BOOKMARK_CATEGORY_MIGRATION, false)) {
            var migrationComplete = true
            files.forEach { file ->
                val metadata = runCatching {
                    val raw = file.readText(Charsets.UTF_8)
                    KnowledgeVaultManager.parseMarkdownWithFrontmatter(
                        raw,
                        fallbackTitle = file.nameWithoutExtension
                    ).metadata
                }.getOrElse {
                    migrationComplete = false
                    return@forEach
                }
                if (metadata.category != null) {
                    // updateClipMetadata clears the legacy field and re-indexes only this bookmark.
                    if (updateClipMetadata(appCtx, file, notifyListeners = false) { it } == null) {
                        migrationComplete = false
                    }
                }
            }
            if (migrationComplete) {
                migrationPrefs.edit().putBoolean(KEY_BOOKMARK_CATEGORY_MIGRATION, true).apply()
            }
        }

        val activePaths = files.mapTo(HashSet()) { it.absolutePath }
        clipCache.keys.retainAll(activePaths)
        return files
            .mapNotNull { parseClipFile(it) }
            .sortedWith(compareByDescending<WebClipRecord> { it.isPinned }.thenByDescending { it.createdMillis })
    }

    private const val TRASH_RETENTION_MS = 90L * 24L * 60L * 60L * 1000L

    private fun resolveTrashDir(context: Context): File =
        File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash").apply { mkdirs() }

    fun moveToTrash(context: Context, record: WebClipRecord): File? {
        if (!record.file.exists()) return null
        return runCatching {
            val trashDir = resolveTrashDir(context)
            var dest = File(trashDir, record.file.name)
            var counter = 1
            while (dest.exists()) {
                dest = File(trashDir, "${record.file.nameWithoutExtension}_$counter.${record.file.extension}")
                counter++
            }
            val moved = record.file.renameTo(dest) || run {
                record.file.copyTo(dest, overwrite = true)
                record.file.delete()
            }
            if (!moved) return null
            dest.setLastModified(System.currentTimeMillis())
            invalidateCacheFor(record.file)
            record.canonicalUrl?.lowercase(Locale.ROOT)?.let { canonicalPathIndex.remove(it) }
            val noteUri = KnowledgeUri.forNote(record.file.absolutePath)
            KnowledgeLinkStore.getInstance(context).deleteSource(noteUri)
            runCatching { MediaKnowledgeStore.getInstance(context).deleteDocument(noteUri) }
            KnowledgeLinkEvents.notifyChanged()
            notifyClipsChanged()
            dest
        }.getOrNull()
    }

    fun restoreFromTrash(context: Context, trashedFile: File): WebClipRecord? {
        if (!trashedFile.exists()) return null
        return runCatching {
            val clipsDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips").apply { mkdirs() }
            var dest = File(clipsDir, trashedFile.name)
            var counter = 1
            while (dest.exists()) {
                dest = File(clipsDir, "${trashedFile.nameWithoutExtension}_restored_$counter.${trashedFile.extension}")
                counter++
            }
            val moved = trashedFile.renameTo(dest) || run {
                trashedFile.copyTo(dest, overwrite = true)
                trashedFile.delete()
            }
            if (!moved) return null
            invalidateCacheFor(dest)
            UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, dest, isVaultRoot = true)
            notifyClipsChanged()
            parseClipFile(dest)
        }.getOrNull()
    }

    fun listTrashedClips(context: Context): List<WebClipRecord> {
        val trashDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash")
        if (!trashDir.exists() || !trashDir.isDirectory) return emptyList()
        return trashDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            ?.mapNotNull { parseClipFile(it) }
            ?.sortedByDescending { it.file.lastModified() }
            .orEmpty()
    }

    fun purgeExpiredTrash(context: Context): Int {
        val trashDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash")
        if (!trashDir.exists() || !trashDir.isDirectory) return 0
        val cutoff = System.currentTimeMillis() - TRASH_RETENTION_MS
        var purged = 0
        trashDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            ?.forEach { file ->
                if (file.lastModified() in 1L until cutoff) {
                    if (cleanupClipArtifacts(context, file, parseClipFile(file))) {
                        purged++
                    }
                }
            }
        if (purged > 0) notifyClipsChanged()
        return purged
    }

    private fun cleanupClipArtifacts(context: Context, file: File, record: WebClipRecord?): Boolean {
        runCatching {
            record?.archivePath?.let { path ->
                val f = File(path)
                if (f.exists()) f.delete()
            }
            val clipId = record?.id
            if (!clipId.isNullOrBlank()) {
                val vaultRoot = KnowledgeVaultManager.resolveVaultRoot(context)
                val assetsDir = File(vaultRoot, "clips/assets/$clipId")
                if (assetsDir.exists()) assetsDir.deleteRecursively()
                val thumbFile = File(vaultRoot, "clips/assets/thumb_$clipId.jpg")
                if (thumbFile.exists()) thumbFile.delete()
            }
            invalidateCacheFor(file)
            record?.canonicalUrl?.lowercase(Locale.ROOT)?.let { canonicalPathIndex.remove(it) }
            val noteUri = KnowledgeUri.forNote(file.absolutePath)
            KnowledgeLinkStore.getInstance(context).deleteSource(noteUri)
            runCatching { MediaKnowledgeStore.getInstance(context).deleteDocument(noteUri) }
            KnowledgeLinkEvents.notifyChanged()
        }
        return !file.exists() || runCatching { file.delete() }.getOrDefault(false)
    }

    fun emptyTrash(context: Context): Int {
        val trashDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash")
        if (!trashDir.exists() || !trashDir.isDirectory) return 0
        var removed = 0
        trashDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                if (cleanupClipArtifacts(context, file, parseClipFile(file))) removed++
            }
        }
        if (removed > 0) notifyClipsChanged()
        return removed
    }

    fun deleteClip(context: Context, record: WebClipRecord) {
        runCatching {
            record.archivePath?.let { path ->
                val f = File(path)
                if (f.exists()) f.delete()
            }
            val vaultRoot = KnowledgeVaultManager.resolveVaultRoot(context)
            val assetsDir = File(vaultRoot, "clips/assets/${record.id}")
            if (assetsDir.exists()) assetsDir.deleteRecursively()
            val thumbFile = File(vaultRoot, "clips/assets/thumb_${record.id}.jpg")
            if (thumbFile.exists()) thumbFile.delete()
            if (record.file.exists()) record.file.delete()
            invalidateCacheFor(record.file)
            record.canonicalUrl?.lowercase(Locale.ROOT)?.let { canonicalPathIndex.remove(it) }
            val noteUri = KnowledgeUri.forNote(record.file.absolutePath)
            KnowledgeLinkStore.getInstance(context).deleteSource(noteUri)
            runCatching { MediaKnowledgeStore.getInstance(context).deleteDocument(noteUri) }
            KnowledgeLinkEvents.notifyChanged()
            notifyClipsChanged()
        }
    }

    suspend fun lookupWaybackSnapshot(url: String): WaybackLookupResult = withContext(Dispatchers.IO) {
        val saveUrl = "https://web.archive.org/save/$url"
        runCatching {
            val encoded = URLEncoder.encode(url, "UTF-8")
            val req = Request.Builder()
                .url("https://archive.org/wayback/available?url=$encoded")
                .header("User-Agent", "EmreGallery-WebClipper/1.0")
                .build()
            (executeSafeRequest(req) ?: return@withContext WaybackLookupResult(false, null, null, saveUrl)).use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext WaybackLookupResult(false, null, null, saveUrl)
                }
                val body = resp.body?.string().orEmpty()
                val closest = JSONObject(body)
                    .optJSONObject("archived_snapshots")
                    ?.optJSONObject("closest")
                val available = closest?.optBoolean("available", false) == true
                val snapUrl = closest?.optString("url")?.trim()?.takeIf { it.isNotBlank() }
                val ts = closest?.optString("timestamp")?.trim()?.takeIf { it.isNotBlank() }
                WaybackLookupResult(
                    available = available && snapUrl != null,
                    snapshotUrl = snapUrl,
                    timestamp = ts,
                    saveUrl = saveUrl
                )
            }
        }.getOrElse {
            WaybackLookupResult(false, null, null, saveUrl)
        }
    }

    private val NON_REPO_GITHUB_OWNERS = setOf(
        "settings", "explore", "notifications", "marketplace", "topics",
        "search", "login", "signup", "orgs", "features", "pricing",
        "sponsors", "trending", "collections", "events", "issues", "pulls"
    )

    fun extractGitHubRepoSlug(url: String?): Pair<String, String>? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            val uri = URI(url.trim())
            val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return null
            if (host != "github.com") return null
            val parts = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
            if (parts.size < 2) return null
            val owner = parts[0]
            val repoName = parts[1].removeSuffix(".git")
            if (owner.lowercase(Locale.ROOT) in NON_REPO_GITHUB_OWNERS) return null
            if (owner.isBlank() || repoName.isBlank()) return null
            owner to repoName
        }.getOrNull()
    }

    suspend fun enrichGitHubRepoClip(context: Context, record: WebClipRecord): GitHubRepoMetadata? = withContext(Dispatchers.IO) {
        val (owner, repoName) = extractGitHubRepoSlug(record.url) ?: return@withContext null
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repoName")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "EmreGallery-WebClipper/1.0")
                .build()
            (executeSafeRequest(req) ?: return@withContext null).use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val json = JSONObject(resp.body?.string().orEmpty())
                val fullName = json.optString("full_name", "$owner/$repoName")
                val desc = json.optString("description").trim().takeIf { it.isNotBlank() && it != "null" }
                val stars = json.optInt("stargazers_count", 0)
                val forks = json.optInt("forks_count", 0)
                val lang = json.optString("language").trim().takeIf { it.isNotBlank() && it != "null" }
                val topicsArr = json.optJSONArray("topics")
                val topics = ArrayList<String>()
                if (topicsArr != null) {
                    for (i in 0 until minOf(topicsArr.length(), 4)) {
                        topicsArr.optString(i)?.trim()?.takeIf { it.isNotBlank() }?.let(topics::add)
                    }
                }
                val starsLabel = when {
                    stars >= 1_000_000 -> String.format(Locale.US, "%.1fM", stars / 1_000_000.0)
                    stars >= 1_000 -> String.format(Locale.US, "%.1fk", stars / 1_000.0)
                    else -> stars.toString()
                }
                val statsPrefix = buildString {
                    append("★ $starsLabel")
                    if (forks > 0) append(" • ⑂ $forks")
                    if (!lang.isNullOrBlank()) append(" • $lang")
                }
                val enrichedSummary = if (!desc.isNullOrBlank()) "$statsPrefix — $desc" else statsPrefix
                val extraTags = buildList {
                    add("github")
                    lang?.lowercase(Locale.ROOT)?.let { add(it) }
                    topics.forEach { add(it.lowercase(Locale.ROOT)) }
                }.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }

                updateClipMetadata(context, record.file) { meta ->
                    meta.copy(
                        summary = enrichedSummary.take(260),
                        tags = (meta.tags + extraTags).distinct()
                    )
                }
                GitHubRepoMetadata(
                    fullName = fullName,
                    description = desc,
                    stars = stars,
                    forks = forks,
                    language = lang,
                    topics = topics
                )
            }
        }.getOrNull()
    }

    private fun invalidateCacheFor(file: File) {
        clipCache.remove(file.absolutePath)
    }

    fun parseClipFile(file: File): WebClipRecord? {
        if (!file.exists() || !file.isFile) return null
        val fp = "${file.length()}:${file.lastModified()}"
        clipCache[file.absolutePath]?.let { (cachedFp, cachedRecord) ->
            if (cachedFp == fp) return cachedRecord
        }
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(
                rawMarkdown = raw,
                fallbackTitle = file.nameWithoutExtension.replace('_', ' ')
            )
            val meta = parsed.metadata
            val createdMillis = parseIsoToMillis(meta.createdIso) ?: file.lastModified()
            val domain = extractDomain(meta.sourceUrl)
            val thumb = meta.thumbnailUrl?.takeIf { it.isNotBlank() } ?: resolveVideoFallbackThumbnail(meta.sourceUrl)
            val canonical = meta.canonicalUrl ?: canonicalizeUrl(meta.sourceUrl)
            val highlightsCount = ReadItLaterParsers.parseHighlightsFromBody(parsed.body).size
            val status = meta.clipStatus?.takeIf { it.isNotBlank() }
                ?: if (meta.summary == "Fetching article in background…") "pending" else "ready"
            val record = WebClipRecord(
                file = file,
                id = meta.id,
                title = meta.title.ifBlank { file.nameWithoutExtension },
                url = meta.sourceUrl,
                canonicalUrl = canonical,
                domain = domain,
                summary = meta.summary,
                author = meta.author,
                siteName = meta.siteName,
                thumbnailUrl = thumb,
                archivePath = meta.archivePath?.takeIf { File(it).exists() },
                isPinned = meta.isPinned,
                isArchived = meta.isArchived,
                isVideo = isVideoUrl(meta.sourceUrl),
                readingMinutes = meta.readingMinutes ?: estimateReadingMinutes(parsed.body),
                tags = normalizeBookmarkTags(meta.tags),
                createdMillis = createdMillis,
                sizeBytes = file.length(),
                isRead = meta.isRead,
                readingProgress = meta.readingProgress,
                publishedIso = meta.publishedIso,
                clipStatus = status,
                highlightsCount = highlightsCount,
                clipType = meta.clipType?.takeIf { it.isNotBlank() }
                    ?: if (meta.sourceUrl.isNullOrBlank()) "note" else "link",
                aiTags = normalizeBookmarkTags(meta.aiTags),
                aiEnriched = meta.aiEnriched,
                listIds = meta.listIds
            )
            clipCache[file.absolutePath] = fp to record
            canonical?.lowercase(Locale.ROOT)?.let { canonicalPathIndex[it] = file.absolutePath }
            record
        }.getOrNull()
    }

    private fun resolveVideoFallbackThumbnail(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val ytId = MediaClassifier.extractYouTubeVideoId(url) ?: return null
        return "https://i.ytimg.com/vi/$ytId/mqdefault.jpg"
    }

    private sealed interface FetchedUrlPayload {
        data class Html(val html: String, val finalUrl: String) : FetchedUrlPayload
        data class Pdf(val bytes: ByteArray, val suggestedFileName: String?) : FetchedUrlPayload
    }

    private suspend fun tryExtractPreviewViaDownloader(
        url: String,
        useBrowserCookies: Boolean
    ): ExtractedWebPage? {
        if (!GalleryDlEngine.isAvailable()) return null
        val support = GalleryDlEngine.checkSupport(url)
        if (!support.isSupported) return null
        val cookies = if (useBrowserCookies) {
            OkHttpDownloader.sharedCookieJar.getCookieString(url).takeIf { it.isNotBlank() }
        } else {
            null
        }
        val result = GalleryDlEngine.extractMedia(
            url,
            GalleryDlOptions(cookies = cookies, timeoutSeconds = 20)
        )
        if (!result.success || result.items.isEmpty()) return null
        val first = result.items.first()
        val thumb = result.items.firstNotNullOfOrNull { item ->
            item.thumbnailUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
        } ?: first.url.takeIf { it.startsWith("http", ignoreCase = true) && !first.isVideo && !first.isAudio && !first.isStream }
        val title = result.pageTitle.takeIf { it.isNotBlank() } ?: first.title.takeIf { it.isNotBlank() }
        if (thumb.isNullOrBlank() && title.isNullOrBlank()) return null
        val domain = extractDomain(url)
        val siteName = result.extractorName.takeIf { it.isNotBlank() } ?: domain
        val md = buildString {
            if (!thumb.isNullOrBlank()) {
                appendLine("![${title ?: siteName}]($thumb)")
                appendLine()
            }
            if (!title.isNullOrBlank()) {
                appendLine("**$title**")
                appendLine()
            }
            appendLine("**Source:** [$domain]($url)")
        }.trim()
        return ExtractedWebPage(
            title = title,
            description = first.source.takeIf { it.isNotBlank() }?.let { "Saved from $it" },
            imageUrl = thumb,
            author = first.metadata["uploader"]?.takeIf { it.isNotBlank() },
            siteName = siteName,
            markdown = md
        )
    }

    private fun fetchUrlPayload(url: String, client: OkHttpClient = httpClient): FetchedUrlPayload? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", OkHttpDownloader.DEFAULT_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/pdf,application/xml;q=0.9,*/*;q=0.8")
            .get()
            .build()
        (executeSafeRequest(request, client = client) ?: return null).use { response ->
            if (!response.isSuccessful) return null
            val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
            val isPdfHeader = contentType.contains("application/pdf") || contentType.contains("application/x-pdf")
            val isTextOrHtml = contentType.isEmpty() || contentType.contains("html") || contentType.contains("xml") || contentType.contains("text/")
            if (!isPdfHeader && !isTextOrHtml && !contentType.contains("octet-stream")) {
                return null
            }
            val maxBytes = if (isPdfHeader) 12 * 1024 * 1024 else MAX_FETCH_BYTES
            val body = response.body ?: return null
            val stream = body.byteStream()
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (total < maxBytes) {
                val read = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
            val bytes = out.toByteArray()
            if (bytes.isEmpty()) return null
            val hasPdfMagic = bytes.size >= 5 &&
                bytes[0] == '%'.code.toByte() &&
                bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'D'.code.toByte() &&
                bytes[3] == 'F'.code.toByte() &&
                bytes[4] == '-'.code.toByte()
            if (isPdfHeader || hasPdfMagic) {
                val dispName = ReadItLaterParsers.parseContentDispositionFileName(response.header("Content-Disposition"))
                return FetchedUrlPayload.Pdf(bytes, dispName)
            }
            if (!isTextOrHtml) return null
            val finalUrl = response.request.url.toString().ifBlank { url }
            return FetchedUrlPayload.Html(String(bytes, Charsets.UTF_8), finalUrl)
        }
    }

    /**
     * Delegates to [ReadItLaterParsers.extractArticleWithJsoup] for full DOM Readability
     * scoring, JSON-LD metadata, tables, images, and indentation-preserving Markdown.
     */
    internal fun extractFromHtml(html: String, baseUrl: String? = null): ExtractedWebPage {
        return ReadItLaterParsers.extractArticleWithJsoup(html, baseUrl)
    }

    private const val BOOKMARK_ENRICHMENT_SYSTEM_PROMPT = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT

    internal fun previewAiEnrichmentRequest(
        settings: WebClipperSettings,
        systemPromptOverride: String = settings.aiEnrichmentSystemPrompt,
        userPromptOverride: String = settings.aiEnrichmentPrompt,
        sampleExistingTags: List<String> = listOf("research", "android", "reading-list"),
        finalPromptOverride: String = settings.aiEnrichmentFinalPromptOverride
    ): Pair<String, String> {
        val system = systemPromptOverride.trim()
        val customFinal = finalPromptOverride.trim()
        if (customFinal.isNotEmpty()) {
            return system to customFinal
        }
        val existing = if (settings.aiEnrichmentIncludeExistingTags) sampleExistingTags else emptyList()
        val user = buildAiEnrichmentPrompt(
            title = "<Webpage Title>",
            excerpt = "<Cleaned webpage excerpt up to ${settings.aiEnrichmentMaxExcerptChars} chars>",
            template = userPromptOverride,
            existingTags = existing
        )
        return system to user
    }

    internal fun resolveBookmarkFinalPrompt(
        override: String,
        title: String,
        excerpt: String,
        existingTags: List<String> = emptyList()
    ): String {
        val existingTagsCsv = existingTags.joinToString(", ")
        return override.trim()
            .replace("<Webpage Title>", title)
            .replace("{{title}}", title)
            .replace(Regex("<Cleaned webpage excerpt[^>]*>"), Regex.escapeReplacement(excerpt))
            .replace("{{content}}", excerpt)
            .replace("{{existing_tags}}", existingTagsCsv)
    }
    internal data class AiClipEnrichment(
        val summary: String?,
        val tags: List<String>
    )

    sealed class AiEnrichmentOutcome {
        data object Success : AiEnrichmentOutcome()
        data class Failure(val reason: String) : AiEnrichmentOutcome()
    }

    fun collectExistingTagVocabulary(context: Context, limit: Int = 500): List<String> {
        val counts = HashMap<String, Int>()
        val excluded = setOf("web-clip", "quick-note", "image", "pdf", "ocr")
        for (clip in listClips(context)) {
            for (tag in normalizeBookmarkTags(clip.tags)) {
                val clean = tag.lowercase(Locale.ROOT)
                if (clean.isNotEmpty() && clean !in excluded) {
                    counts[clean] = (counts[clean] ?: 0) + 1
                }
            }
        }
        return counts.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }

    internal fun buildAiEnrichmentPrompt(
        title: String,
        excerpt: String,
        template: String = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT,
        existingTags: List<String> = emptyList()
    ): String {
        val existingTagsCsv = existingTags.joinToString(", ")
        val effectiveTemplate = normalizeBookmarkAiEnrichmentPrompt(template)
        return Regex("""\{\{(title|content|existing_tags)\}\}""").replace(effectiveTemplate) { match ->
            when (match.groupValues[1]) {
                "title" -> title
                "content" -> excerpt
                "existing_tags" -> existingTagsCsv
                else -> match.value
            }
        }
    }

    /**
     * Strips markdown image/URL noise and large code blocks so token budget goes to prose,
     * keeping both the opening and conclusion of long articles.
     */
    internal fun prepareAiExcerpt(markdown: String, maxChars: Int = 0): String {
        val cleaned = markdown
            .replace(Regex("""!\[[^\]]*\]\([^)]+\)"""), "")
            .replace(Regex("""```[\s\S]*?```""")) { m ->
                if (m.value.length > 400) "[code snippet]" else m.value
            }
            .replace(Regex("""\[([^\]]+)\]\(https?://[^)]+\)"""), "$1")
            .replace(Regex("""https?://\S+"""), "")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .replace(Regex("""[ \t]{2,}"""), " ")
            .trim()
        if (maxChars <= 0 || cleaned.length <= maxChars) return cleaned
        val headLen = (maxChars * 0.72).toInt().coerceAtLeast(200)
        val tailLen = (maxChars - headLen - 5).coerceAtLeast(100)
        return cleaned.take(headLen).trimEnd() + "\n...\n" + cleaned.takeLast(tailLen).trimStart()
    }

    /**
     * Resilient JSON parser for LLM enrichment output:
     * - Strips <think>...</think> reasoning blocks and markdown fences
     * - Extracts balanced JSON objects even if commentary contains braces
     * - Accepts tags as an array, JSON-encoded array, or delimited string
     */
    internal fun parseAiEnrichmentJson(
        rawOutput: String,
        maxTags: Int = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS
    ): AiClipEnrichment? {
        val withoutClosedThink = rawOutput
            .replace(Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE), "")
        val withoutThink = if (withoutClosedThink.contains("<think>", ignoreCase = true) &&
            !withoutClosedThink.contains("</think>", ignoreCase = true)
        ) {
            val afterOpen = withoutClosedThink.substringAfter("<think>")
            val braceIdx = afterOpen.indexOf('{')
            if (braceIdx >= 0) afterOpen.substring(braceIdx) else ""
        } else {
            withoutClosedThink
        }
        val stripped = withoutThink
            .replace(Regex("""```(?:json)?""", RegexOption.IGNORE_CASE), "")
            .replace("```", "")
            .trim()
        if (stripped.isEmpty()) return null

        val json = extractFirstEnrichmentJsonObject(stripped)
        if (json == null) {
            return parseAiEnrichmentFallback(stripped, maxTags)
        }

        val keys = json.keys().asSequence().toList()
        val descriptionKey = keys.firstOrNull { it.equals("description", ignoreCase = true) }
            ?: keys.firstOrNull { it.equals("summary", ignoreCase = true) }
        val aiSummary = descriptionKey
            ?.let { json.optString(it) }
            ?.let(::cleanEnrichmentDescription)

        val rawTags = ArrayList<String>()
        val tagsKey = keys.firstOrNull {
            it.equals("tags", ignoreCase = true) ||
                it.equals("keywords", ignoreCase = true) ||
                it.equals("labels", ignoreCase = true)
        }
        when (val tagsValue = tagsKey?.let { json.opt(it) }) {
            is JSONArray -> {
                for (i in 0 until tagsValue.length()) {
                    val item = tagsValue.optString(i).trim()
                    if (item.isNotBlank() && !item.equals("null", ignoreCase = true)) {
                        appendSplitTagTokens(item, rawTags)
                    }
                }
            }
            is String -> {
                val tagText = tagsValue.trim()
                if (tagText.startsWith("[")) {
                    val embeddedArray = runCatching { JSONArray(tagText) }.getOrNull()
                    if (embeddedArray != null) {
                        for (i in 0 until embeddedArray.length()) {
                            val item = embeddedArray.optString(i).trim()
                            if (item.isNotBlank() && !item.equals("null", ignoreCase = true)) {
                                appendSplitTagTokens(item, rawTags)
                            }
                        }
                    } else {
                        appendSplitTagTokens(tagText.trim('[', ']'), rawTags)
                    }
                } else if (tagText.isNotEmpty()) {
                    appendSplitTagTokens(tagText, rawTags)
                }
            }
        }

        val tags = normalizeBookmarkTags(rawTags)
            .map { it.lowercase(Locale.ROOT) }
            .filter { it.length <= 32 }
            .take(maxTags.coerceIn(1, 200))

        if (aiSummary == null && tags.isEmpty()) return null
        return AiClipEnrichment(summary = aiSummary, tags = tags)
    }

    private fun cleanEnrichmentDescription(raw: String?): String? {
        if (raw == null) return null
        val normalized = raw
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
        if (normalized.isEmpty() || normalized.equals("null", ignoreCase = true)) return null
        return normalized
    }

    private fun appendSplitTagTokens(raw: String, out: MutableList<String>) {
        raw.split(Regex("[,;\\n]+"))
            .map { it.trim().trim('"', '\'').trimStart('-', '*', '•').trim() }
            .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            .forEach { out.add(it) }
    }

    private fun repairEnrichmentJson(rawJson: String): String {
        // 1. Escape raw newlines/tabs inside JSON string literals.
        val escapedStrings = buildString(rawJson.length + 16) {
            var inStr = false
            var esc = false
            for (c in rawJson) {
                if (inStr) {
                    if (esc) {
                        append(c)
                        esc = false
                    } else when (c) {
                        '\\' -> {
                            append(c)
                            esc = true
                        }
                        '"' -> {
                            append(c)
                            inStr = false
                        }
                        '\n' -> append("\\n")
                        '\r' -> {}
                        '\t' -> append("\\t")
                        else -> append(c)
                    }
                } else {
                    if (c == '"') inStr = true
                    append(c)
                }
            }
        }
        // 2. Quote unquoted comma-separated tokens inside "tags": [ ... ].
        val tagsArrayRegex = Regex(
            """("(?:tags|keywords|labels)"\s*:\s*\[)([^\]]*)(\])""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val quotedTags = tagsArrayRegex.replace(escapedStrings) { m ->
            val inner = m.groupValues[2].trim()
            if (inner.isEmpty() || inner.startsWith('"')) {
                m.value
            } else {
                val items = inner.split(Regex("[,;\n]+"))
                    .map { it.trim().trim('"', '\'').trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(",") { JSONObject.quote(it) }
                "${m.groupValues[1]}$items${m.groupValues[3]}"
            }
        }
        // 3. Remove trailing commas before closing } or ].
        return quotedTags.replace(Regex(""",\s*([}\]])"""), "$1")
    }

    private fun parseAiEnrichmentFallback(stripped: String, maxTags: Int): AiClipEnrichment? {
        val descMatch = Regex(
            """"(?:description|summary)"\s*:\s*"((?:\\.|[^"\\])*)"""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(stripped) ?: Regex(
            """"(?:description|summary)"\s*:\s*"((?:\\.|[^"\\])*)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(stripped)

        val aiSummary = descMatch?.groupValues?.getOrNull(1)
            ?.replace("\\n", "\n")
            ?.replace("\\\"", "\"")
            ?.replace("\\\\", "\\")
            ?.let(::cleanEnrichmentDescription)

        val rawTags = ArrayList<String>()
        val tagsArrayMatch = Regex(
            """"(?:tags|keywords|labels)"\s*:\s*\[([^\]]*)\]?""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(stripped)
        if (tagsArrayMatch != null) {
            appendSplitTagTokens(tagsArrayMatch.groupValues[1], rawTags)
        } else {
            val tagsStringMatch = Regex(
                """"(?:tags|keywords|labels)"\s*:\s*"([^"]*)"""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            ).find(stripped)
            if (tagsStringMatch != null) {
                appendSplitTagTokens(tagsStringMatch.groupValues[1], rawTags)
            }
        }

        val tags = normalizeBookmarkTags(rawTags)
            .map { it.lowercase(Locale.ROOT) }
            .filter { it.length <= 32 }
            .take(maxTags.coerceIn(1, 200))

        if (aiSummary == null && tags.isEmpty()) return null
        return AiClipEnrichment(summary = aiSummary, tags = tags)
    }

    private fun extractFirstEnrichmentJsonObject(text: String): JSONObject? {
        var idx = 0
        while (idx < text.length) {
            val start = text.indexOf('{', idx)
            if (start < 0) break
            var depth = 0
            var inString = false
            var escaped = false
            var end = -1
            for (i in start until text.length) {
                val c = text[i]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        inString = false
                    }
                } else {
                    when (c) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                end = i
                                break
                            }
                        }
                    }
                }
            }
            if (end > start) {
                val slice = text.substring(start, end + 1)
                val candidate = runCatching { JSONObject(slice) }.getOrNull()
                    ?: runCatching { JSONObject(repairEnrichmentJson(slice)) }.getOrNull()
                if (candidate != null) {
                    fun hasEnrichmentKeys(obj: JSONObject): Boolean =
                        obj.keys().asSequence().any { key ->
                            key.equals("description", ignoreCase = true) ||
                                key.equals("summary", ignoreCase = true) ||
                                key.equals("tags", ignoreCase = true) ||
                                key.equals("keywords", ignoreCase = true) ||
                                key.equals("labels", ignoreCase = true)
                        }
                    if (hasEnrichmentKeys(candidate)) return candidate
                    for (wrapperKey in listOf("result", "data", "response", "output")) {
                        val nested = candidate.optJSONObject(wrapperKey)
                        if (nested != null && hasEnrichmentKeys(nested)) return nested
                    }
                }
                idx = end + 1
            } else {
                idx = start + 1
            }
        }
        return null
    }

    /**
     * Single source of truth for whether a bookmark has been AI-enriched.
     * Never treats scraped HTML `<meta description>` or placeholder summaries as AI-enriched.
     */
    fun isClipAiEnriched(clip: WebClipRecord): Boolean =
        clip.aiEnriched || clip.aiTags.isNotEmpty()

    /**
     * Only bookmarks that have finished initial fetching are eligible for AI enrichment.
     */
    fun isClipEligibleForAiEnrichment(clip: WebClipRecord): Boolean =
        !clip.clipStatus.equals("pending", ignoreCase = true)

    /**
     * Single source of truth for whether Bookmarks AI enrichment can run, matching
     * [generateAiEnrichmentDetailed]: either a valid configured non-vision LLM provider
     * for [AiFeatureSlot.BOOKMARKS] or an installed local GGUF text model.
     */
    suspend fun isAiEnrichmentReady(context: Context): Boolean {
        val appCtx = context.applicationContext
        val providerConfig = runCatching {
            AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.BOOKMARKS)
        }.getOrNull()
        val remoteOrLocalProviderReady = providerConfig != null &&
            providerConfig.isConfigured &&
            providerConfig.enabled &&
            !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(providerConfig.baseUrl) &&
            !(providerConfig.strictLocalOnly && !providerConfig.isLocalEndpoint)
        if (remoteOrLocalProviderReady) return true
        return runCatching {
            VaultGroundedQaEngine.resolveActiveEngineSummary(
                context = appCtx,
                mode = AskLlmEngineMode.LOCAL,
                featureSlot = AiFeatureSlot.BOOKMARKS
            ).hasAnyLlm
        }.getOrDefault(false)
    }

    /**
     * Clears AI enrichment state (`aiEnriched` flag and AI-generated tags) across all saved
     * bookmarks while preserving user-added tags, highlights, notes, and bookmark files.
     */
    suspend fun clearAiEnrichment(context: Context): Int = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val clips = runCatching { listClips(appCtx) }.getOrDefault(emptyList())
        var cleared = 0
        for (clip in clips) {
            if (!isClipAiEnriched(clip) || !clip.file.exists()) continue
            val aiTagKeys = clip.aiTags.map { it.trim().lowercase(Locale.ROOT) }.toSet()
            val updated = updateClipMetadata(appCtx, clip.file, notifyListeners = false) { meta ->
                val remainingTags = if (aiTagKeys.isEmpty()) {
                    meta.tags
                } else {
                    meta.tags.filterNot { it.trim().lowercase(Locale.ROOT) in aiTagKeys }
                }
                meta.copy(
                    tags = remainingTags,
                    aiTags = emptyList(),
                    aiEnriched = false
                )
            }
            if (updated != null) cleared++
        }
        if (cleared > 0) {
            notifyClipsChanged()
        }
        cleared
    }

    /**
     * On-demand AI enrichment for an already-saved bookmark without re-downloading the page.
     * Preserves all user highlights, personal notes, read state, and archive metadata.
     */
    suspend fun enrichClipWithAi(context: Context, clip: WebClipRecord): Boolean =
        enrichClipWithAiDetailed(context, clip) is AiEnrichmentOutcome.Success

    suspend fun enrichClipWithAiDetailed(context: Context, clip: WebClipRecord): AiEnrichmentOutcome = withContext(Dispatchers.IO) {
        try {
            if (!clip.file.exists()) return@withContext AiEnrichmentOutcome.Failure("Bookmark file not found")
            val appCtx = context.applicationContext
            val raw = runCatching { clip.file.readText() }.getOrNull()
                ?: return@withContext AiEnrichmentOutcome.Failure("Could not read bookmark file")
            val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, fallbackTitle = clip.title)
            val bodyWithFallback = buildString {
                val cleanBody = parsed.body.trim()
                if (cleanBody.isNotEmpty()) append(cleanBody)
                if (length < 40) {
                    val desc = parsed.metadata.summary?.trim().orEmpty()
                    if (desc.isNotEmpty() && !cleanBody.contains(desc)) {
                        if (isNotEmpty()) append("\n\n")
                        append(desc)
                    }
                }
            }
            if (bodyWithFallback.length < 15 && parsed.metadata.title.trim().length < 10) {
                return@withContext AiEnrichmentOutcome.Failure("Bookmark has too little text to enrich")
            }

            val (enrichment, failureReason) = generateAiEnrichmentDetailed(appCtx, parsed.metadata.title, bodyWithFallback)
            if (enrichment == null) {
                return@withContext AiEnrichmentOutcome.Failure(failureReason ?: "AI enrichment unavailable")
            }
            val mergedTags = mergeBookmarkAiTags(
                existingTags = parsed.metadata.tags,
                existingAiTags = parsed.metadata.aiTags,
                suggestedAiTags = enrichment.tags
            )
            val updatedMeta = parsed.metadata.copy(
                summary = enrichment.summary ?: parsed.metadata.summary,
                category = null,
                tags = mergedTags.first,
                aiTags = mergedTags.second,
                aiEnriched = true
            )
            clip.file.writeText(KnowledgeVaultManager.renderMarkdownWithFrontmatter(updatedMeta, parsed.body))
            UnifiedKnowledgeIndexer.indexSingleFile(appCtx, clip.file, isVaultRoot = true)
            invalidateCacheFor(clip.file)
            notifyClipsChanged()
            AiEnrichmentOutcome.Success
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("WebClipperEngine", "AI enrichment failed for clip ${clip.id}", t)
            AiEnrichmentOutcome.Failure(t.message?.take(120) ?: "AI enrichment failed")
        }
    }

    private suspend fun generateAiEnrichment(
        context: Context,
        title: String,
        bodyMarkdown: String
    ): AiClipEnrichment? = generateAiEnrichmentDetailed(context, title, bodyMarkdown).first

    private suspend fun generateAiEnrichmentDetailed(
        context: Context,
        title: String,
        bodyMarkdown: String
    ): Pair<AiClipEnrichment?, String?> {
        val bookmarkSettings = getSettings(context)
        val rawExcerpt = prepareAiExcerpt(
            bodyMarkdown,
            maxChars = bookmarkSettings.aiEnrichmentMaxExcerptChars
        )
        val excerpt = if (rawExcerpt.length >= 20) rawExcerpt else title.trim()
        if (excerpt.length < 10) {
            return null to "Bookmark content is too short to enrich"
        }

        val existingTags = if (bookmarkSettings.aiEnrichmentIncludeExistingTags) {
            runCatching { collectExistingTagVocabulary(context, limit = 40) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val effectiveSystemPrompt = bookmarkSettings.aiEnrichmentSystemPrompt.trim()
        val prompt = if (bookmarkSettings.aiEnrichmentFinalPromptOverride.isNotBlank()) {
            resolveBookmarkFinalPrompt(
                override = bookmarkSettings.aiEnrichmentFinalPromptOverride,
                title = title,
                excerpt = excerpt,
                existingTags = existingTags
            )
        } else {
            buildAiEnrichmentPrompt(
                title = title,
                excerpt = excerpt,
                template = bookmarkSettings.aiEnrichmentPrompt,
                existingTags = existingTags
            )
        }

        // Use the provider selected for the Bookmarks feature directly. This avoids a separate
        // availability pre-check disagreeing with the provider that the request actually uses.
        val providerConfig = runCatching {
            AiPreferencesManager(context.applicationContext).currentConfigFor(AiFeatureSlot.BOOKMARKS)
        }.getOrNull()

        var cloudFailureReason: String? = null
        if (providerConfig == null || !providerConfig.isConfigured) {
            cloudFailureReason = if (providerConfig != null && !providerConfig.enabled) {
                "AI is disabled in AI Settings"
            } else {
                "No configured AI provider for Bookmarks"
            }
        } else if (LocalVlmVisionAnalyzer.isOnDeviceEndpoint(providerConfig.baseUrl)) {
            cloudFailureReason = "Bookmarks is assigned to an on-device vision endpoint"
        } else if (providerConfig.strictLocalOnly && !providerConfig.isLocalEndpoint) {
            cloudFailureReason = "Blocked by Strict Local Only mode"
        } else {
            try {
                val raw = withTimeoutOrNull(bookmarkSettings.aiEnrichmentTimeoutMs) {
                    CustomAiClient.shared.streamChat(
                        config = providerConfig,
                        messages = listOf(AiChatMessage("user", prompt)),
                        systemPrompt = effectiveSystemPrompt.ifBlank { null },
                        temperature = bookmarkSettings.aiEnrichmentTemperature.toDouble(),
                        maxTokens = bookmarkSettings.aiEnrichmentMaxTokens,
                        onDelta = {}
                    ).getOrThrow()
                }
                if (raw == null) {
                    cloudFailureReason = "AI timed out after ${bookmarkSettings.aiEnrichmentTimeoutMs / 1000L}s"
                    Log.w("WebClipperEngine", "Cloud bookmark AI enrichment timed out")
                } else {
                    val parsed = parseAiEnrichmentJson(raw, maxTags = bookmarkSettings.aiEnrichmentMaxTags)
                    if (parsed != null) return parsed to null
                    cloudFailureReason = "AI returned unparseable JSON (try raising Max Tokens)"
                    Log.w("WebClipperEngine", "Bookmark AI provider returned no parseable summary or tags: ${raw.take(200)}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                cloudFailureReason = t.message?.take(120)?.ifBlank { null } ?: "AI provider request failed"
                Log.w("WebClipperEngine", "Cloud bookmark AI enrichment failed; trying local model", t)
            }
        }

        // Fall back to an installed local GGUF model when the assigned cloud provider is absent,
        // invalid, or temporarily unavailable.
        val localSummary = VaultGroundedQaEngine.resolveActiveEngineSummary(
            context = context,
            mode = AskLlmEngineMode.LOCAL,
            featureSlot = AiFeatureSlot.BOOKMARKS
        )
        if (!localSummary.hasAnyLlm) {
            Log.w("WebClipperEngine", "Bookmark AI enrichment unavailable: $cloudFailureReason (no local GGUF model installed)")
            return null to (cloudFailureReason ?: "No configured Bookmarks provider or local model")
        }

        return try {
            val answer = withTimeoutOrNull(bookmarkSettings.aiEnrichmentTimeoutMs) {
                VaultGroundedQaEngine.streamChat(
                    context = context,
                    userMessage = prompt,
                    conversationHistory = emptyList(),
                    useVaultContext = false,
                    engineMode = AskLlmEngineMode.LOCAL,
                    enableAgentTools = false,
                    featureSlot = AiFeatureSlot.BOOKMARKS,
                    onRequestReview = { draft ->
                        draft.copy(
                            systemPrompt = effectiveSystemPrompt,
                            temperature = bookmarkSettings.aiEnrichmentTemperature.toDouble(),
                            maxTokens = bookmarkSettings.aiEnrichmentMaxTokens
                        )
                    },
                    onStatus = {},
                    onDelta = {}
                )
            } ?: run {
                Log.w("WebClipperEngine", "Local bookmark AI enrichment timed out")
                return null to (cloudFailureReason ?: "Local AI timed out")
            }
            if (answer.isExtractiveFallback) {
                Log.w("WebClipperEngine", "Local bookmark AI enrichment unavailable: ${answer.answerText.take(180)}")
                return null to (cloudFailureReason ?: "Local model unavailable")
            }
            val parsed = parseAiEnrichmentJson(answer.answerText, maxTags = bookmarkSettings.aiEnrichmentMaxTags)
            if (parsed == null) {
                Log.w("WebClipperEngine", "Local bookmark model returned no parseable enrichment JSON")
                null to (cloudFailureReason ?: "Local AI returned unparseable JSON")
            } else {
                parsed to null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("WebClipperEngine", "Local bookmark AI enrichment failed", t)
            null to (cloudFailureReason ?: t.message?.take(120) ?: "Local AI enrichment failed")
        }
    }

    private fun serializeRulesJson(rules: List<WebClipRule>): String {
        val arr = JSONArray()
        for (r in rules) {
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("urlContains", r.urlContains)
                    put("addTags", JSONArray(r.addTags))
                    put("autoPin", r.autoPin)
                    put("trigger", r.trigger.key)
                    if (r.titleContains.isNotBlank()) put("titleContains", r.titleContains)
                    if (r.hasTag.isNotBlank()) put("hasTag", r.hasTag)
                    if (!r.clipTypeFilter.isNullOrBlank()) put("clipTypeFilter", r.clipTypeFilter)
                    if (!r.addToListId.isNullOrBlank()) put("addToListId", r.addToListId)
                    if (r.autoArchive) put("autoArchive", true)
                    if (r.saveOfflineArchive) put("saveOfflineArchive", true)
                }
            )
        }
        return arr.toString()
    }

    private fun parseRulesJson(raw: String): List<WebClipRule> = runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val pattern = obj.optString("urlContains").trim()
                val titlePattern = obj.optString("titleContains").trim()
                val hasTag = obj.optString("hasTag").trim()
                val clipTypeFilter = obj.optString("clipTypeFilter").trim().ifEmpty { null }
                if (pattern.isEmpty() && titlePattern.isEmpty() && hasTag.isEmpty() && clipTypeFilter == null) continue
                val tagsArr = obj.optJSONArray("addTags")
                val tags = buildList {
                    if (tagsArr != null) {
                        for (j in 0 until tagsArr.length()) {
                            tagsArr.optString(j)?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
                        }
                    }
                }
                add(
                    WebClipRule(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString().replace("-", "") },
                        urlContains = pattern,
                        addTags = tags,
                        autoPin = obj.optBoolean("autoPin", false),
                        trigger = WebClipRuleTrigger.fromKey(obj.optString("trigger")),
                        titleContains = titlePattern,
                        hasTag = hasTag,
                        clipTypeFilter = clipTypeFilter,
                        addToListId = obj.optString("addToListId").trim().ifEmpty { null },
                        autoArchive = obj.optBoolean("autoArchive", false),
                        saveOfflineArchive = obj.optBoolean("saveOfflineArchive", false)
                    )
                )
            }
        }
    }.getOrElse { WebClipperSettings.defaultRules() }

    private fun serializeListsJson(lists: List<BookmarkList>): String {
        val arr = JSONArray()
        for (l in lists) {
            arr.put(
                JSONObject().apply {
                    put("id", l.id)
                    put("name", l.name)
                    if (!l.parentId.isNullOrBlank()) put("parentId", l.parentId)
                }
            )
        }
        return arr.toString()
    }

    private fun parseListsJson(raw: String): List<BookmarkList> = runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim()
                if (name.isEmpty()) continue
                add(
                    BookmarkList(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString().replace("-", "") },
                        name = name,
                        parentId = obj.optString("parentId").trim().ifEmpty { null }
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun serializeSmartListsJson(smartLists: List<SmartBookmarkList>): String {
        val arr = JSONArray()
        for (s in smartLists) {
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    if (s.query.isNotBlank()) put("query", s.query)
                    if (!s.tag.isNullOrBlank()) put("tag", s.tag)
                    if (!s.clipType.isNullOrBlank()) put("clipType", s.clipType)
                    if (s.unreadOnly) put("unreadOnly", true)
                    if (s.pinnedOnly) put("pinnedOnly", true)
                    s.maxReadingMinutes?.let { put("maxReadingMinutes", it) }
                }
            )
        }
        return arr.toString()
    }

    private fun parseSmartListsJson(raw: String): List<SmartBookmarkList> = runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim()
                if (name.isEmpty()) continue
                val maxMin = obj.optInt("maxReadingMinutes", 0).takeIf { it > 0 }
                add(
                    SmartBookmarkList(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString().replace("-", "") },
                        name = name,
                        query = obj.optString("query").trim(),
                        tag = obj.optString("tag").trim().ifEmpty { null },
                        clipType = obj.optString("clipType").trim().ifEmpty { null },
                        unreadOnly = obj.optBoolean("unreadOnly", false),
                        pinnedOnly = obj.optBoolean("pinnedOnly", false),
                        maxReadingMinutes = maxMin
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun cleanInline(raw: String): String {
        return KnowledgeVaultManager.htmlToReadableText(raw)
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun parseIsoToMillis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return runCatching {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            sdf.parse(iso)?.time
        }.getOrNull()
    }

    private fun formatEpochSecondsIso(epochSeconds: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(epochSeconds * 1000L))
    }

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}

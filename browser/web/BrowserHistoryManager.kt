package com.amresalehin.emregallery.browser.web

import android.content.Context
import com.amresalehin.emregallery.core.preferences.EmreLimitsConfig
import com.amresalehin.emregallery.core.preferences.EmreLimitsStore
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.util.Locale
import com.amresalehin.emregallery.core.preferences.galleryDataStore

data class BrowserSite(
    val url: String,
    val title: String,
    val domain: String,
    val visitCount: Int = 1,
    val lastVisitedMillis: Long = System.currentTimeMillis(),
    val siteName: String = ""
)

/**
 * Standard browser label resolver that mirrors Chrome/Brave/Firefox/Safari heuristics:
 * - Normalizes domains and skips mobile/locale/amp subdomains when deriving brand fallbacks.
 * - Filters out raw URLs and transient loading/challenge titles.
 * - Derives concise brand/site labels for compact shortcut tiles while keeping clean
 *   page titles for recently visited rows.
 */
object BrowserSiteLabelResolver {

    private val titleSeparators = listOf(" | ", " - ", " — ", " – ", " · ", " • ", " :: ", " : ")

    private val leadingBadgeRegex = Regex("""^\s*[\(\[]\s*\d+\+?\s*[\)\]]\s*""")

    private val multiPartTlds = setOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk",
        "com.au", "net.au", "org.au", "edu.au", "gov.au",
        "co.in", "net.in", "org.in", "gov.in", "ac.in", "edu.in",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "com.br", "org.br", "gov.br", "net.br",
        "com.mx", "org.mx", "gob.mx",
        "co.nz", "org.nz", "govt.nz",
        "co.za", "org.za", "gov.za",
        "com.sg", "org.sg", "gov.sg",
        "com.tr", "org.tr", "gov.tr",
        "com.tw", "org.tw", "gov.tw",
        "com.cn", "org.cn", "gov.cn",
        "com.hk", "org.hk", "gov.hk",
        "co.kr", "or.kr", "go.kr",
        "com.ar", "com.ua", "com.pl", "com.vn", "com.my", "com.ph", "com.pk", "com.bd"
    )

    private val genericSubdomains = setOf(
        "www", "m", "mobile", "amp", "old", "new", "web", "app", "beta", "touch", "wap",
        "en", "fr", "de", "es", "it", "pt", "ru", "ja", "ko", "zh", "ar", "hi", "bn",
        "nl", "pl", "tr", "vi", "th", "id", "ms", "sv", "da", "no", "fi", "cs", "el", "he", "uk"
    )

    private val transientTitles = setOf(
        "about:blank",
        "loading",
        "loading...",
        "loading…",
        "just a moment",
        "just a moment...",
        "just a moment…",
        "please wait",
        "please wait...",
        "please wait…",
        "redirecting",
        "redirecting...",
        "redirecting…",
        "untitled",
        "new tab",
        "home",
        "index",
        "webpage not available",
        "web page not available",
        "attention required!",
        "access denied",
        "403 forbidden",
        "404 not found",
        "502 bad gateway",
        "503 service unavailable"
    )

    private val knownBrands = mapOf(
        "youtube" to "YouTube",
        "youtu" to "YouTube",
        "github" to "GitHub",
        "gitlab" to "GitLab",
        "linkedin" to "LinkedIn",
        "whatsapp" to "WhatsApp",
        "tiktok" to "TikTok",
        "ebay" to "eBay",
        "imdb" to "IMDb",
        "bbc" to "BBC",
        "cnn" to "CNN",
        "espn" to "ESPN",
        "nasa" to "NASA",
        "ndtv" to "NDTV",
        "stackoverflow" to "Stack Overflow",
        "stackexchange" to "Stack Exchange",
        "nytimes" to "NY Times",
        "wikipedia" to "Wikipedia",
        "wikimedia" to "Wikimedia",
        "reddit" to "Reddit",
        "instagram" to "Instagram",
        "facebook" to "Facebook",
        "messenger" to "Messenger",
        "pinterest" to "Pinterest",
        "soundcloud" to "SoundCloud",
        "duckduckgo" to "DuckDuckGo",
        "chatgpt" to "ChatGPT",
        "openai" to "OpenAI",
        "x" to "X"
    )

    /**
     * Canonical URL key for per-page history and bookmark deduplication.
     * Preserves path and query string while normalizing scheme/host case and stripping fragments
     * and trailing slashes on non-root paths.
     */
    fun normalizeUrlKey(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        return runCatching {
            val uri = java.net.URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return@runCatching trimmed.lowercase(Locale.ROOT)
            val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.")?.trimEnd('.') ?: return@runCatching trimmed.lowercase(Locale.ROOT)
            val portPart = when {
                uri.port == -1 -> ""
                (scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443) -> ""
                else -> ":${uri.port}"
            }
            val rawPath = uri.rawPath.orEmpty().ifEmpty { "/" }
            val cleanPath = if (rawPath.length > 1) rawPath.trimEnd('/') else rawPath
            val queryPart = uri.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
            "$scheme://$host$portPart$cleanPath$queryPart"
        }.getOrElse { trimmed.substringBefore('#').trimEnd('/') }
    }

    fun normalizeDomain(rawUrlOrDomain: String): String {
        val trimmed = rawUrlOrDomain.trim()
        if (trimmed.isBlank()) return ""
        val host = runCatching {
            if (trimmed.contains("://")) URL(trimmed).host else trimmed.substringBefore("/").substringBefore("?").substringBefore("#")
        }.getOrDefault("")
        return host
            .trim()
            .lowercase(Locale.ROOT)
            .trimEnd('.')
            .removePrefix("www.")
    }

    fun cleanPageTitle(rawTitle: String?, domain: String): String {
        val raw = rawTitle
            ?.replace('\n', ' ')
            ?.replace('\r', ' ')
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.replace(leadingBadgeRegex, "")
            ?.trim()
            .orEmpty()
        if (!isUsableTitle(raw, domain)) return ""
        return raw
    }

    fun cleanSiteName(rawSiteName: String?, domain: String): String {
        val cleaned = cleanPageTitle(rawSiteName, domain)
        if (cleaned.isBlank()) return ""
        // Trim overly verbose site names like "Example - Official Website"
        val primarySegment = splitSegments(cleaned).firstOrNull()?.trim().orEmpty()
        return if (cleaned.length > 26 && primarySegment.length in 2..24) primarySegment else cleaned
    }

    fun isUsableTitle(candidate: String?, domain: String): Boolean {
        val text = candidate?.trim().orEmpty()
        if (text.isBlank()) return false
        val lower = text.lowercase(Locale.ROOT)
        if (lower in transientTitles) return false
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("about:") || lower.startsWith("javascript:")) {
            return false
        }
        val normalizedDomain = normalizeDomain(domain)
        if (normalizedDomain.isNotBlank()) {
            val withoutWww = lower.removePrefix("www.").trimEnd('/')
            if (withoutWww == normalizedDomain || withoutWww.startsWith("$normalizedDomain/")) {
                return false
            }
        }
        // Reject raw host/path-looking titles without spaces (e.g. "m.example.com/watch")
        if (!text.contains(' ') && text.contains('/') && text.contains('.')) {
            return false
        }
        return true
    }

    /**
     * Extracts a human-readable brand label from a normalized domain,
     * properly skipping mobile/locale subdomains and multi-part TLDs.
     */
    fun extractBrandFromDomain(domain: String): String {
        val host = normalizeDomain(domain)
        if (host.isBlank()) return "Web"
        val labels = host.split('.').filter { it.isNotBlank() }
        if (labels.isEmpty()) return "Web"
        if (labels.size == 1) return formatBrandToken(labels.first())

        val lastTwo = "${labels[labels.size - 2]}.${labels.last()}"
        val registrableIndex = if (lastTwo in multiPartTlds && labels.size >= 3) {
            labels.size - 3
        } else {
            labels.size - 2
        }
        val registrableLabel = labels[registrableIndex]
        val baseBrand = formatBrandToken(registrableLabel)

        // Preserve meaningful product subdomains like docs.google.com -> "Google Docs"
        if (registrableIndex > 0) {
            val sub = labels[registrableIndex - 1]
            if (sub !in genericSubdomains && !sub.all { it.isDigit() } && sub.length in 2..12) {
                val subFormatted = formatBrandToken(sub)
                if (registrableLabel in setOf("google", "youtube", "github", "microsoft", "apple", "amazon")) {
                    return "$baseBrand $subFormatted"
                }
            }
        }
        return baseBrand
    }

    /**
     * Short, clean label for home-page Shortcut and Saved tiles (like Chrome/Brave/Safari NTP).
     */
    fun resolveShortcutLabel(site: BrowserSite): String {
        return resolveShortcutLabel(
            siteName = site.siteName,
            pageTitle = site.title,
            domain = site.domain
        )
    }

    fun resolveShortcutLabel(
        siteName: String?,
        pageTitle: String?,
        domain: String
    ): String {
        val cleanedSiteName = cleanSiteName(siteName, domain)
        if (cleanedSiteName.isNotBlank()) return cleanedSiteName

        val cleanedTitle = cleanPageTitle(pageTitle, domain)
        val domainBrand = extractBrandFromDomain(domain)
        val normalizedBrandKey = compactAlphaNum(domainBrand)

        if (cleanedTitle.isNotBlank()) {
            val segments = splitSegments(cleanedTitle)
            if (segments.size > 1) {
                // Prefer the segment matching the site's domain brand (e.g. "Article - YouTube" -> "YouTube")
                val matchingSegment = segments.lastOrNull { seg ->
                    val key = compactAlphaNum(seg)
                    key.isNotBlank() && normalizedBrandKey.isNotBlank() &&
                        (key == normalizedBrandKey || key.contains(normalizedBrandKey) || normalizedBrandKey.contains(key))
                }
                if (matchingSegment != null && matchingSegment.length <= 24) {
                    return matchingSegment
                }
                // Otherwise prefer the trailing brand segment if concise (standard "Page - Site" pattern)
                val trailing = segments.last()
                if (trailing.length in 2..20 && segments.first().length > trailing.length) {
                    return trailing
                }
            } else if (cleanedTitle.length <= 22) {
                return cleanedTitle
            }
        }

        return domainBrand
    }

    /**
     * Clean readable page title for Recently Visited rows.
     */
    fun resolveRecentTitle(site: BrowserSite): String {
        val cleanedTitle = cleanPageTitle(site.title, site.domain)
        if (cleanedTitle.isNotBlank()) return cleanedTitle
        return resolveShortcutLabel(site)
    }

    fun isFallbackOnlyTitle(title: String, domain: String): Boolean {
        val trimmed = title.trim()
        if (trimmed.isBlank()) return true
        val normalizedDomain = normalizeDomain(domain)
        if (trimmed.equals(normalizedDomain, ignoreCase = true)) return true
        val naiveSubdomain = normalizedDomain.substringBefore('.')
        if (trimmed.equals(naiveSubdomain, ignoreCase = true)) return true
        val brand = extractBrandFromDomain(normalizedDomain)
        return trimmed.equals(brand, ignoreCase = true)
    }

    private fun splitSegments(title: String): List<String> {
        for (sep in titleSeparators) {
            if (title.contains(sep)) {
                val parts = title.split(sep).map { it.trim() }.filter { it.isNotBlank() }
                if (parts.size > 1) return parts
            }
        }
        return listOf(title)
    }

    private fun compactAlphaNum(value: String): String {
        return value.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
    }

    private fun formatBrandToken(token: String): String {
        val lower = token.lowercase(Locale.ROOT)
        knownBrands[lower]?.let { return it }
        if (lower.contains('-')) {
            return lower.split('-')
                .filter { it.isNotBlank() }
                .joinToString(" ") { part ->
                    knownBrands[part] ?: part.replaceFirstChar { it.uppercase(Locale.ROOT) }
                }
        }
        return lower.replaceFirstChar { it.uppercase(Locale.ROOT) }
    }
}

/**
 * Persists browser history and user-saved home shortcuts.
 */
class BrowserHistoryManager(private val context: Context) {

    private val historyKey = stringPreferencesKey("browser_sites_history_v1")
    private val savedSitesKey = stringPreferencesKey("browser_saved_sites_v1")

    // No hardcoded sites; shortcuts and recent sites are based on the user's activity.
    val defaultTopSites: List<BrowserSite> = emptyList()

    val allSites: Flow<List<BrowserSite>> = context.galleryDataStore.data.map { prefs ->
        decodeSites(prefs[historyKey])
    }.distinctUntilChanged()

    val savedSites: Flow<List<BrowserSite>> = context.galleryDataStore.data.map { prefs ->
        decodeSites(prefs[savedSitesKey]).sortedByDescending { it.lastVisitedMillis }
    }.distinctUntilChanged()

    suspend fun recordVisit(rawUrl: String, title: String? = null, siteName: String? = null) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank() || trimmed == "about:blank" || trimmed.startsWith("javascript:")) return

        val domain = BrowserSiteLabelResolver.normalizeDomain(trimmed)
        if (domain.isBlank()) return

        val cleanedTitle = BrowserSiteLabelResolver.cleanPageTitle(title, domain)
        val cleanedSiteName = BrowserSiteLabelResolver.cleanSiteName(siteName, domain)
        val fallbackTitle = cleanedSiteName.ifBlank { BrowserSiteLabelResolver.extractBrandFromDomain(domain) }
        val displayTitle = cleanedTitle.ifBlank { fallbackTitle }

        context.galleryDataStore.edit { prefs ->
            val list = decodeSites(prefs[historyKey]).toMutableList()
            val urlKey = BrowserSiteLabelResolver.normalizeUrlKey(trimmed)
            val existingIndex = list.indexOfFirst {
                BrowserSiteLabelResolver.normalizeUrlKey(it.url) == urlKey
            }

            if (existingIndex >= 0) {
                val existing = list[existingIndex]
                val resolvedTitle = when {
                    cleanedTitle.isNotBlank() -> cleanedTitle
                    existing.title.isNotBlank() && BrowserSiteLabelResolver.isUsableTitle(existing.title, domain) -> existing.title
                    else -> displayTitle
                }
                val resolvedSiteName = cleanedSiteName.ifBlank { existing.siteName }
                list[existingIndex] = existing.copy(
                    url = trimmed,
                    domain = domain,
                    title = resolvedTitle,
                    siteName = resolvedSiteName,
                    visitCount = existing.visitCount + 1,
                    lastVisitedMillis = System.currentTimeMillis()
                )
            } else {
                list.add(
                    BrowserSite(
                        url = trimmed,
                        title = displayTitle,
                        domain = domain,
                        visitCount = 1,
                        lastVisitedMillis = System.currentTimeMillis(),
                        siteName = cleanedSiteName
                    )
                )
            }

            val maxHist = EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(appContext).browserMaxHistory)
            val sortedHist = list.sortedByDescending { it.lastVisitedMillis }
            prefs[historyKey] = encodeSites(if (maxHist == Int.MAX_VALUE) sortedHist else sortedHist.take(maxHist))
        }
    }

    /**
     * Enriches an already-recorded site's page title and/or site name when
     * WebChromeClient.onReceivedTitle, onPageFinished, or DOM metadata arrives,
     * without inflating visit counts.
     */
    suspend fun updateSiteMetadata(
        rawUrl: String,
        title: String? = null,
        siteName: String? = null
    ) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank() || trimmed == "about:blank" || trimmed.startsWith("javascript:")) return

        val domain = BrowserSiteLabelResolver.normalizeDomain(trimmed)
        if (domain.isBlank()) return

        val cleanedTitle = BrowserSiteLabelResolver.cleanPageTitle(title, domain)
        val cleanedSiteName = BrowserSiteLabelResolver.cleanSiteName(siteName, domain)
        if (cleanedTitle.isBlank() && cleanedSiteName.isBlank()) return

        context.galleryDataStore.edit { prefs ->
            val urlKey = BrowserSiteLabelResolver.normalizeUrlKey(trimmed)
            val historyList = decodeSites(prefs[historyKey]).toMutableList()
            val historyIndex = historyList.indexOfFirst {
                BrowserSiteLabelResolver.normalizeUrlKey(it.url) == urlKey
            }.let { idx ->
                if (idx >= 0) idx else historyList.indexOfFirst {
                    BrowserSiteLabelResolver.normalizeDomain(it.domain).equals(domain, ignoreCase = true)
                }
            }
            if (historyIndex >= 0) {
                val existing = historyList[historyIndex]
                val nextTitle = cleanedTitle.ifBlank { existing.title }
                val nextSiteName = cleanedSiteName.ifBlank { existing.siteName }
                if (nextTitle != existing.title || nextSiteName != existing.siteName || existing.domain != domain) {
                    historyList[historyIndex] = existing.copy(
                        domain = domain,
                        title = nextTitle,
                        siteName = nextSiteName
                    )
                    prefs[historyKey] = encodeSites(historyList)
                }
            }

            val savedList = decodeSites(prefs[savedSitesKey]).toMutableList()
            val savedIndex = savedList.indexOfFirst {
                BrowserSiteLabelResolver.normalizeUrlKey(it.url) == urlKey
            }
            if (savedIndex >= 0) {
                val existing = savedList[savedIndex]
                val nextSiteName = cleanedSiteName.ifBlank { existing.siteName }
                val nextTitle = if (cleanedTitle.isNotBlank() && BrowserSiteLabelResolver.isFallbackOnlyTitle(existing.title, domain)) {
                    cleanedTitle
                } else {
                    existing.title
                }
                if (nextTitle != existing.title || nextSiteName != existing.siteName) {
                    savedList[savedIndex] = existing.copy(
                        title = nextTitle,
                        siteName = nextSiteName
                    )
                    prefs[savedSitesKey] = encodeSites(savedList)
                }
            }
        }
    }

    /**
     * Removes a single site from browsing history (Shortcuts / Recently visited)
     * without affecting saved shortcuts or other history entries.
     */
    suspend fun removeHistorySite(rawUrl: String) {
        val urlKey = BrowserSiteLabelResolver.normalizeUrlKey(rawUrl)
        val trimmed = rawUrl.trim()
        if (urlKey.isBlank() && trimmed.isBlank()) return
        context.galleryDataStore.edit { prefs ->
            val remaining = decodeSites(prefs[historyKey]).filterNot {
                BrowserSiteLabelResolver.normalizeUrlKey(it.url) == urlKey ||
                    it.url.equals(trimmed, ignoreCase = true)
            }
            if (remaining.isEmpty()) {
                prefs.remove(historyKey)
            } else {
                prefs[historyKey] = encodeSites(remaining)
            }
        }
    }

    /**
     * Saves one site as a persistent shortcut on the browser home page.
     * Saved shortcuts are stored separately so clearing browsing history does not remove them.
     */
    suspend fun saveSite(rawUrl: String, title: String? = null, siteName: String? = null) {
        val site = createSavableSite(rawUrl, title, siteName) ?: return

        context.galleryDataStore.edit { prefs ->
            val list = decodeSites(prefs[savedSitesKey]).toMutableList()
            val urlKey = BrowserSiteLabelResolver.normalizeUrlKey(site.url)
            val existingIndex = list.indexOfFirst {
                BrowserSiteLabelResolver.normalizeUrlKey(it.url) == urlKey
            }

            if (existingIndex >= 0) {
                val existing = list[existingIndex]
                list[existingIndex] = existing.copy(
                    url = site.url,
                    domain = site.domain,
                    title = site.title.ifBlank { existing.title },
                    siteName = site.siteName.ifBlank { existing.siteName },
                    lastVisitedMillis = System.currentTimeMillis()
                )
            } else {
                list.add(0, site)
            }

            prefs[savedSitesKey] = encodeSites(
                list.sortedByDescending { it.lastVisitedMillis }
            )
        }
    }

    /**
     * Removes the saved shortcut for the supplied site/domain only.
     * Browsing history remains untouched.
     */
    suspend fun removeSavedSite(rawUrl: String) {
        val site = createSavableSite(rawUrl, null, null) ?: return
        context.galleryDataStore.edit { prefs ->
            val urlKey = BrowserSiteLabelResolver.normalizeUrlKey(site.url)
            val remaining = decodeSites(prefs[savedSitesKey]).filterNot {
                BrowserSiteLabelResolver.normalizeUrlKey(it.url) == urlKey ||
                    it.url.equals(site.url, ignoreCase = true)
            }
            if (remaining.isEmpty()) {
                prefs.remove(savedSitesKey)
            } else {
                prefs[savedSitesKey] = encodeSites(remaining)
            }
        }
    }

    suspend fun clearHistory() {
        context.galleryDataStore.edit { prefs ->
            prefs.remove(historyKey)
        }
    }

    private fun createSavableSite(rawUrl: String, title: String?, siteName: String?): BrowserSite? {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) return null

        val domain = BrowserSiteLabelResolver.normalizeDomain(trimmed)
        if (domain.isBlank()) return null

        val cleanedTitle = BrowserSiteLabelResolver.cleanPageTitle(title, domain)
        val cleanedSiteName = BrowserSiteLabelResolver.cleanSiteName(siteName, domain)
        val displayTitle = cleanedTitle.ifBlank {
            cleanedSiteName.ifBlank { BrowserSiteLabelResolver.extractBrandFromDomain(domain) }
        }

        return BrowserSite(
            url = trimmed,
            title = displayTitle,
            domain = domain,
            visitCount = 0,
            lastVisitedMillis = System.currentTimeMillis(),
            siteName = cleanedSiteName
        )
    }

    private fun decodeSites(raw: String?): List<BrowserSite> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val url = obj.getString("url")
                    val storedDomain = obj.optString("domain", "")
                    val normalizedDomain = BrowserSiteLabelResolver.normalizeDomain(
                        storedDomain.ifBlank { url }
                    )
                    add(
                        BrowserSite(
                            url = url,
                            title = obj.optString("title", ""),
                            domain = normalizedDomain.ifBlank { storedDomain },
                            visitCount = obj.optInt("count", 1),
                            lastVisitedMillis = obj.optLong("time", 0L),
                            siteName = obj.optString("siteName", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeSites(sites: List<BrowserSite>): String {
        val array = JSONArray()
        sites.forEach { site ->
            array.put(
                JSONObject().apply {
                    put("url", site.url)
                    put("title", site.title)
                    put("domain", site.domain)
                    put("count", site.visitCount)
                    put("time", site.lastVisitedMillis)
                    if (site.siteName.isNotBlank()) {
                        put("siteName", site.siteName)
                    }
                }
            )
        }
        return array.toString()
    }
}

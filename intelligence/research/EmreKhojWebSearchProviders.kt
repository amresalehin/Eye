package com.amresalehin.emregallery.intelligence.research

import android.content.Context
import com.amresalehin.emregallery.pkm.vault.WebSearchHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.util.Locale

enum class EmreWebSearchProvider(val key: String, val label: String, val defaultBaseUrl: String) {
    DUCKDUCKGO("duckduckgo", "DuckDuckGo", "https://html.duckduckgo.com/html/"),
    SEARXNG("searxng", "SearXNG", ""),
    EXA("exa", "Exa", "https://api.exa.ai"),
    FIRECRAWL("firecrawl", "Firecrawl", "https://api.firecrawl.dev"),
    SERPER("serper", "Serper", "https://google.serper.dev"),
    GOOGLE_CSE("google_cse", "Google CSE", "https://www.googleapis.com/customsearch/v1");

    companion object {
        fun fromKey(raw: String?): EmreWebSearchProvider =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: DUCKDUCKGO
    }
}

data class EmreWebSearchConfig(
    val provider: EmreWebSearchProvider = EmreWebSearchProvider.DUCKDUCKGO,
    val baseUrl: String = "",
    val apiKey: String = "",
    val googleSearchEngineId: String = ""
) {
    val effectiveBaseUrl: String
        get() = baseUrl.trim().trimEnd('/').ifBlank { provider.defaultBaseUrl.trimEnd('/') }
}

object EmreWebSearchSettings {
    private const val PREFS_NAME = "emre_khoj_web_search_prefs"
    private const val KEY_PROVIDER = "provider"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_GOOGLE_CX = "google_cx"

    fun load(context: Context): EmreWebSearchConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return EmreWebSearchConfig(
            provider = EmreWebSearchProvider.fromKey(prefs.getString(KEY_PROVIDER, null)),
            baseUrl = prefs.getString(KEY_BASE_URL, "").orEmpty(),
            apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
            googleSearchEngineId = prefs.getString(KEY_GOOGLE_CX, "").orEmpty()
        )
    }

    fun save(context: Context, config: EmreWebSearchConfig) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROVIDER, config.provider.key)
            .putString(KEY_BASE_URL, config.baseUrl.trim())
            .putString(KEY_API_KEY, config.apiKey.trim())
            .putString(KEY_GOOGLE_CX, config.googleSearchEngineId.trim())
            .apply()
    }
}

/**
 * Pluggable web search & webpage scraping engine ported from Khoj (`processor/tools/online_search.py`).
 * Supports SearXNG, Exa, Firecrawl (/v2/search + /v2/scrape), Serper, Google CSE,
 * and automatic keyless DuckDuckGo HTML fallback.
 */
object EmreKhojWebSearchProviders {

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Emre/1.0"

    suspend fun search(
        context: Context,
        query: String,
        maxResults: Int = 5,
        client: OkHttpClient
    ): List<WebSearchHit> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val config = EmreWebSearchSettings.load(context)
        val capped = maxResults.coerceIn(1, 10)

        val primaryHits = runCatching {
            when (config.provider) {
                EmreWebSearchProvider.SEARXNG -> searchSearxng(clean, capped, config, client)
                EmreWebSearchProvider.EXA -> searchExa(clean, capped, config, client)
                EmreWebSearchProvider.FIRECRAWL -> searchFirecrawl(clean, capped, config, client)
                EmreWebSearchProvider.SERPER -> searchSerper(clean, capped, config, client)
                EmreWebSearchProvider.GOOGLE_CSE -> searchGoogleCse(clean, capped, config, client)
                EmreWebSearchProvider.DUCKDUCKGO -> emptyList()
            }
        }.getOrDefault(emptyList())

        if (primaryHits.isNotEmpty()) return@withContext primaryHits
        if (config.provider != EmreWebSearchProvider.DUCKDUCKGO) {
            return@withContext runCatching { searchDuckDuckGoHtml(clean, capped, client) }.getOrDefault(emptyList())
        }
        runCatching { searchDuckDuckGoHtml(clean, capped, client) }.getOrDefault(emptyList())
    }

    /**
     * Uses Firecrawl `/v2/scrape` for clean Markdown extraction when configured; returns null otherwise
     * so callers fall back to local Jsoup scraping.
     */
    suspend fun scrapeWebpageIfConfigured(
        context: Context,
        url: String,
        client: OkHttpClient
    ): String? = withContext(Dispatchers.IO) {
        val config = EmreWebSearchSettings.load(context)
        if (config.provider != EmreWebSearchProvider.FIRECRAWL || config.apiKey.isBlank()) {
            return@withContext null
        }
        val endpoint = "${config.effectiveBaseUrl}/v2/scrape"
        val payload = JSONObject()
            .put("url", url)
            .put("formats", JSONArray().put("markdown"))
            .put("onlyMainContent", true)
        val req = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("User-Agent", USER_AGENT)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                parseFirecrawlScrapeMarkdown(body)
            }
        }.getOrNull()
    }

    private fun searchSearxng(
        query: String,
        maxResults: Int,
        config: EmreWebSearchConfig,
        client: OkHttpClient
    ): List<WebSearchHit> {
        val base = config.effectiveBaseUrl
        if (base.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(query, "UTF-8")
        val jsonUrl = "$base/search?q=$encoded&format=json"
        val req = Request.Builder()
            .url(jsonUrl)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/html")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.isSuccessful && body.trimStart().startsWith("{")) {
                val parsed = parseSearxngJson(body, maxResults)
                if (parsed.isNotEmpty()) return parsed
            }
            if (resp.isSuccessful && body.isNotBlank()) {
                return parseSearxngHtml(body, maxResults)
            }
        }
        return emptyList()
    }

    private fun searchExa(
        query: String,
        maxResults: Int,
        config: EmreWebSearchConfig,
        client: OkHttpClient
    ): List<WebSearchHit> {
        if (config.apiKey.isBlank()) return emptyList()
        val payload = JSONObject()
            .put("query", query)
            .put("numResults", maxResults)
            .put("contents", JSONObject().put("text", JSONObject().put("maxCharacters", 600)))
        val req = Request.Builder()
            .url("${config.effectiveBaseUrl}/search")
            .header("x-api-key", config.apiKey)
            .header("User-Agent", USER_AGENT)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            return parseExaJson(resp.body?.string().orEmpty(), maxResults)
        }
    }

    private fun searchFirecrawl(
        query: String,
        maxResults: Int,
        config: EmreWebSearchConfig,
        client: OkHttpClient
    ): List<WebSearchHit> {
        if (config.apiKey.isBlank()) return emptyList()
        val payload = JSONObject()
            .put("query", query)
            .put("limit", maxResults)
        val req = Request.Builder()
            .url("${config.effectiveBaseUrl}/v2/search")
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("User-Agent", USER_AGENT)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            return parseFirecrawlSearchJson(resp.body?.string().orEmpty(), maxResults)
        }
    }

    private fun searchSerper(
        query: String,
        maxResults: Int,
        config: EmreWebSearchConfig,
        client: OkHttpClient
    ): List<WebSearchHit> {
        if (config.apiKey.isBlank()) return emptyList()
        val payload = JSONObject()
            .put("q", query)
            .put("num", maxResults)
        val req = Request.Builder()
            .url("${config.effectiveBaseUrl}/search")
            .header("X-API-KEY", config.apiKey)
            .header("User-Agent", USER_AGENT)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            return parseSerperJson(resp.body?.string().orEmpty(), maxResults)
        }
    }

    private fun searchGoogleCse(
        query: String,
        maxResults: Int,
        config: EmreWebSearchConfig,
        client: OkHttpClient
    ): List<WebSearchHit> {
        if (config.apiKey.isBlank() || config.googleSearchEngineId.isBlank()) return emptyList()
        val url = "${config.effectiveBaseUrl}?key=${URLEncoder.encode(config.apiKey, "UTF-8")}" +
            "&cx=${URLEncoder.encode(config.googleSearchEngineId, "UTF-8")}" +
            "&q=${URLEncoder.encode(query, "UTF-8")}&num=$maxResults"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            return parseGoogleCseJson(resp.body?.string().orEmpty(), maxResults)
        }
    }

    private fun searchDuckDuckGoHtml(
        query: String,
        maxResults: Int,
        client: OkHttpClient
    ): List<WebSearchHit> {
        val url = "https://html.duckduckgo.com/html/?q=${URLEncoder.encode(query, "UTF-8")}"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val html = resp.body?.string().orEmpty()
            val doc = Jsoup.parse(html)
            val hits = ArrayList<WebSearchHit>()
            for (el in doc.select(".result")) {
                if (hits.size >= maxResults) break
                val titleEl = el.selectFirst(".result__a") ?: continue
                val title = titleEl.text().trim()
                val href = titleEl.attr("href").trim()
                val snippet = el.selectFirst(".result__snippet")?.text()?.trim().orEmpty()
                if (title.isNotEmpty() && href.isNotEmpty()) {
                    hits += WebSearchHit(title = title, url = href, snippet = snippet)
                }
            }
            return hits
        }
    }

    // -------------------------------------------------------------------------
    // Pure JSON / HTML response parsers (unit-testable offline)
    // -------------------------------------------------------------------------

    internal fun parseSearxngJson(rawJson: String, maxResults: Int = 5): List<WebSearchHit> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<WebSearchHit>()
        for (i in 0 until arr.length()) {
            if (out.size >= maxResults) break
            val item = arr.optJSONObject(i) ?: continue
            val title = item.optString("title").trim()
            val url = item.optString("url").trim()
            val snippet = item.optString("content").trim()
            if (title.isNotEmpty() && url.isNotEmpty()) {
                out += WebSearchHit(title = title, url = url, snippet = snippet)
            }
        }
        return out
    }

    internal fun parseSearxngHtml(rawHtml: String, maxResults: Int = 5): List<WebSearchHit> {
        val doc = Jsoup.parse(rawHtml)
        val out = ArrayList<WebSearchHit>()
        for (article in doc.select("article.result")) {
            if (out.size >= maxResults) break
            val link = article.selectFirst("h3 a") ?: continue
            val title = link.text().trim()
            val url = link.attr("href").trim()
            val snippet = article.selectFirst("p.content")?.text()?.trim().orEmpty()
            if (title.isNotEmpty() && url.isNotEmpty()) {
                out += WebSearchHit(title = title, url = url, snippet = snippet)
            }
        }
        return out
    }

    internal fun parseExaJson(rawJson: String, maxResults: Int = 5): List<WebSearchHit> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<WebSearchHit>()
        for (i in 0 until arr.length()) {
            if (out.size >= maxResults) break
            val item = arr.optJSONObject(i) ?: continue
            val title = item.optString("title").trim()
            val url = item.optString("url").trim()
            val text = item.optString("text").trim().ifBlank { item.optString("summary").trim() }
            if (url.isNotEmpty()) {
                out += WebSearchHit(title = title.ifBlank { url }, url = url, snippet = text.take(500))
            }
        }
        return out
    }

    internal fun parseFirecrawlSearchJson(rawJson: String, maxResults: Int = 5): List<WebSearchHit> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val dataObj = root.optJSONObject("data")
        val arr = dataObj?.optJSONArray("web") ?: root.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<WebSearchHit>()
        for (i in 0 until arr.length()) {
            if (out.size >= maxResults) break
            val item = arr.optJSONObject(i) ?: continue
            val title = item.optString("title").trim()
            val url = item.optString("url").trim()
            val snippet = item.optString("description").trim().ifBlank { item.optString("markdown").trim() }
            if (url.isNotEmpty()) {
                out += WebSearchHit(title = title.ifBlank { url }, url = url, snippet = snippet.take(500))
            }
        }
        return out
    }

    internal fun parseFirecrawlScrapeMarkdown(rawJson: String): String? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val data = root.optJSONObject("data") ?: return null
        return data.optString("markdown").trim().takeIf { it.isNotEmpty() }
    }

    internal fun parseSerperJson(rawJson: String, maxResults: Int = 5): List<WebSearchHit> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val out = ArrayList<WebSearchHit>()
        root.optJSONObject("answerBox")?.let { ab ->
            val ans = ab.optString("answer").trim().ifBlank { ab.optString("snippet").trim() }
            val title = ab.optString("title").trim().ifBlank { "Answer" }
            val link = ab.optString("link").trim()
            if (ans.isNotEmpty() && link.isNotEmpty()) {
                out += WebSearchHit(title = title, url = link, snippet = ans)
            }
        }
        val organic = root.optJSONArray("organic") ?: return out
        for (i in 0 until organic.length()) {
            if (out.size >= maxResults) break
            val item = organic.optJSONObject(i) ?: continue
            val title = item.optString("title").trim()
            val url = item.optString("link").trim()
            val snippet = item.optString("snippet").trim()
            if (title.isNotEmpty() && url.isNotEmpty()) {
                out += WebSearchHit(title = title, url = url, snippet = snippet)
            }
        }
        return out
    }

    internal fun parseGoogleCseJson(rawJson: String, maxResults: Int = 5): List<WebSearchHit> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val items = root.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<WebSearchHit>()
        for (i in 0 until items.length()) {
            if (out.size >= maxResults) break
            val item = items.optJSONObject(i) ?: continue
            val title = item.optString("title").trim()
            val url = item.optString("link").trim()
            val snippet = item.optString("snippet").trim()
            if (title.isNotEmpty() && url.isNotEmpty()) {
                out += WebSearchHit(title = title, url = url, snippet = snippet)
            }
        }
        return out
    }
}

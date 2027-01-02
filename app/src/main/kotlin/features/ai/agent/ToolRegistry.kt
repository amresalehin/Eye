package com.amresalehin.emre.ai.agent

import android.content.Context
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.files.explorer.FileContentSearchEngine
import com.amresalehin.emre.files.explorer.FileEntry
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import com.amresalehin.emre.ai.connections.KnowledgeGraphStore
import com.amresalehin.emre.ai.connections.TemporalDateRange
import com.amresalehin.emre.ai.connections.TemporalQueryParser
import com.amresalehin.emre.ai.research.EmreDeepResearchEngine
import com.amresalehin.emre.ai.research.ResearchMediaEngine
import com.amresalehin.emre.ai.research.ResearchStore
import com.amresalehin.emre.ai.research.ResearchWebSearchProviders
import com.amresalehin.emre.ai.research.EmreMemoryItem
import com.amresalehin.emre.core.preferences.EmreLimitsConfig
import com.amresalehin.emre.core.preferences.EmreLimitsStore
import com.amresalehin.emre.ai.chat.EmreChatArtifact
import com.amresalehin.emre.ai.research.EmreWebSearchSettings
import com.amresalehin.emre.ai.documents.*
import com.amresalehin.emre.notes.*

data class ToolExecutionScope(
    val workspaceName: String? = null,
    val citations: List<VaultQaCitation> = emptyList(),
    val httpClient: OkHttpClient = VaultToolRegistry.defaultWebClient()
)

data class ToolExecutionResult(
    val success: Boolean,
    val content: String,
    val suggestedAction: VaultAssistantAction? = null,
    val discoveredCitations: List<VaultQaCitation> = emptyList(),
    val artifacts: List<EmreChatArtifact> = emptyList()
)

interface VaultAgentTool {
    val name: String
    val description: String
    val parametersSchema: JSONObject
    val requiresUserConfirmation: Boolean
    val statusLabel: String get() = "Running $name…"

    suspend fun execute(
        context: Context,
        args: JSONObject,
        scope: ToolExecutionScope
    ): ToolExecutionResult
}

data class WebSearchHit(
    val title: String,
    val url: String,
    val snippet: String
)

data class ConstellationNavigationRequest(
    val targetExpression: String,
    val dateRange: TemporalDateRange? = null,
    val entityId: String? = null,
    val requestedAtMillis: Long = System.currentTimeMillis()
)

object ConstellationNavigationEvents {
    private val _requests = kotlinx.coroutines.flow.MutableStateFlow<ConstellationNavigationRequest?>(null)
    val requests: kotlinx.coroutines.flow.StateFlow<ConstellationNavigationRequest?> = _requests

    fun requestNavigation(req: ConstellationNavigationRequest) {
        _requests.value = req
    }

    fun consume() {
        _requests.value = null
    }
}

object VaultToolRegistry {

    private const val WEB_TIMEOUT_SECONDS = 12L
    private const val MAX_WEB_BODY_BYTES = 256 * 1024
    private const val MAX_FILE_READ_CHARS = 64_000
    private const val DUCKDUCKGO_HTML_ENDPOINT = "https://html.duckduckgo.com/html/"

    private val sharedWebClient: OkHttpClient by lazy {
        AiClient.defaultHttpClient().newBuilder()
            .connectTimeout(WEB_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(WEB_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WEB_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    private val cachedDefaultTools: List<VaultAgentTool> by lazy {
        listOf(
            VaultSearchTool(),
            GraphQueryTool(),
            NavigateKnowledgeGraphTool(),
            VaultReadFileTool(),
            VaultSaveNoteTool(),
            VaultAppendDailyNoteTool(),
            VaultTagFilesTool(),
            WebSearchTool(),
            WebFetchTool(),
            AndroidCalendarEventTool(),
            AndroidDraftEmailTool(),
            AndroidShareTextTool(),
            SaveMemoryTool(),
            RecallMemoriesTool(),
            DeepResearchTool(),
            GenerateMermaidDiagramTool(),
            GenerateExcalidrawDiagramTool(),
            GenerateImageTool(),
            QueryTimelineJourneyTool(),
            SyncTimelineVaultJournalsTool()
        ) + EmreAgentTools.allTools() + listOf(EmreWebViewBrowserTool)
    }

    fun defaultWebClient(): OkHttpClient = sharedWebClient

    fun defaultTools(): List<VaultAgentTool> = cachedDefaultTools

    fun toPromptSchemaBlock(tools: List<VaultAgentTool>): String = buildString {
        appendLine("Available tools (invoke ONLY when needed using <tool_call>{\"name\":\"...\",\"arguments\":{...}}</tool_call>):")
        tools.forEach { tool ->
            appendLine("- `${tool.name}`: ${tool.description}")
            appendLine("  Parameters: ${tool.parametersSchema}")
            if (tool.requiresUserConfirmation) {
                appendLine("  (Produces a user-confirmation action chip before launching the Android app.)")
            }
        }
    }.trim()

    internal fun isPathInsideKnowledgeRoots(rawPath: String, allowedRoots: List<File>): Boolean {
        if (rawPath.isBlank() || allowedRoots.isEmpty()) return false
        val canonicalCandidate = runCatching { File(rawPath).canonicalPath }.getOrNull() ?: return false
        return allowedRoots.any { root ->
            val canonicalRoot = runCatching { root.canonicalPath }.getOrNull() ?: return@any false
            UnifiedKnowledgeIndexer.isPathInsideRoot(canonicalCandidate, canonicalRoot)
        }
    }

    internal fun isSafePublicHttpUrl(
        rawUrl: String,
        resolver: (String) -> Array<InetAddress> = { host -> InetAddress.getAllByName(host) }
    ): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.trim()?.lowercase(Locale.ROOT) ?: return false
        if (host.isEmpty() || host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
            return false
        }
        val addresses = runCatching { resolver(host) }.getOrNull() ?: return false
        if (addresses.isEmpty()) return false
        return addresses.none { isBlockedIp(it) }
    }

    internal fun isBlockedIp(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        val bytes = address.address
        return when (address) {
            is Inet4Address -> {
                if (bytes.size != 4) return true
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                b0 == 0 ||
                    b0 == 10 ||
                    b0 == 127 ||
                    (b0 == 169 && b1 == 254) ||
                    (b0 == 172 && b1 in 16..31) ||
                    (b0 == 192 && b1 == 168) ||
                    (b0 == 100 && b1 in 64..127)
            }
            is Inet6Address -> {
                if (bytes.size != 16) return true
                val b0 = bytes[0].toInt() and 0xFF
                (b0 and 0xFE) == 0xFC
            }
            else -> true
        }
    }

    internal fun parseDuckDuckGoHtml(html: String, maxResults: Int = 5): List<WebSearchHit> {
        if (html.isBlank()) return emptyList()
        val doc = Jsoup.parse(html)
        val resultElements = doc.select("div.result, div.results_links")
        val hits = ArrayList<WebSearchHit>(maxResults)
        for (el in resultElements) {
            if (hits.size >= maxResults) break
            val link = el.selectFirst("a.result__a") ?: continue
            val title = link.text().trim()
            val rawHref = link.attr("href").trim()
            val cleanUrl = unwrapDuckDuckGoUrl(rawHref)
            val snippet = el.selectFirst("a.result__snippet, div.result__snippet")?.text()?.trim().orEmpty()
            if (title.isNotEmpty() && cleanUrl.startsWith("http")) {
                hits.add(WebSearchHit(title = title, url = cleanUrl, snippet = snippet))
            }
        }
        return hits
    }

    internal fun unwrapDuckDuckGoUrl(rawHref: String): String {
        val href = if (rawHref.startsWith("//")) "https:$rawHref" else rawHref
        return runCatching {
            val uri = URI(href)
            if (uri.host?.contains("duckduckgo.com", ignoreCase = true) == true &&
                uri.rawQuery?.contains("uddg=") == true
            ) {
                uri.rawQuery.split('&')
                    .firstOrNull { it.startsWith("uddg=") }
                    ?.removePrefix("uddg=")
                    ?.let { URLDecoder.decode(it, "UTF-8") }
                    ?: href
            } else {
                href
            }
        }.getOrDefault(href)
    }

    private fun readBodyBounded(body: okhttp3.ResponseBody, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val chunk = ByteArray(8192)
        var total = 0
        body.byteStream().use { input ->
            while (total < maxBytes) {
                val n = input.read(chunk, 0, minOf(chunk.size, maxBytes - total))
                if (n <= 0) break
                out.write(chunk, 0, n)
                total += n
            }
        }
        return out.toByteArray()
    }

    // 1. vault_search
    class VaultSearchTool : VaultAgentTool {
        override val name = "vault_search"
        override val description = "Search files and documents across device storage. Supports search filters: dt>=\"last week\", file:\"*.md\", +\"exact\", -\"exclude\"."
        override val statusLabel = "Searching storage…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "Search query"))
                .put("limit", JSONObject().put("type", "integer").put("description", "Max results (1-15)")))
            .put("required", JSONArray().put("query"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val query = args.optString("query").trim()
            if (query.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: query")
            val limit = args.optInt("limit", 8).coerceIn(1, 15)
            val hits = UnifiedKnowledgeIndexer.searchVaultAndIndexedDocs(context, query, limit)
            if (hits.isEmpty()) {
                return ToolExecutionResult(true, "No matching files or documents found in storage for '$query'.")
            }
            val citations = hits.mapIndexed { idx, h ->
                VaultQaCitation(
                    index = idx + 1,
                    title = h.title,
                    uri = h.uri,
                    localPath = KnowledgeUri.extractLocalPath(h.uri)
                )
            }
            val text = buildString {
                hits.forEachIndexed { idx, h ->
                    val path = KnowledgeUri.extractLocalPath(h.uri).orEmpty()
                    val tags = if (h.tags.isNotEmpty()) " [tags: ${h.tags.joinToString(", ")}]" else ""
                    appendLine("${idx + 1}. ${h.title}$tags")
                    if (path.isNotBlank()) appendLine("   Path: $path")
                    if (h.snippet.isNotBlank()) appendLine("   Snippet: ${h.snippet}")
                }
            }.trim()
            return ToolExecutionResult(true, text, discoveredCitations = citations)
        }
    }

    // 2. vault_read_file
    class VaultReadFileTool : VaultAgentTool {
        override val name = "vault_read_file"
        override val description = "Read text content of a specific file from device storage."
        override val statusLabel = "Reading file…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("path", JSONObject().put("type", "string").put("description", "Absolute file path inside knowledge roots"))
                .put("max_chars", JSONObject().put("type", "integer").put("description", "Optional max characters (default 6000)")))
            .put("required", JSONArray().put("path"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val rawPath = args.optString("path").trim()
            if (rawPath.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: path")
            val allowedRoots = KnowledgeVaultManager.getAllKnowledgeRoots(context).map { it.first }
            if (!isPathInsideKnowledgeRoots(rawPath, allowedRoots)) {
                return ToolExecutionResult(false, "Access denied: path is outside accessible device storage.")
            }
            val file = File(rawPath)
            if (!file.exists() || !file.isFile) {
                return ToolExecutionResult(false, "File not found: ${file.name}")
            }
            val cfgLimit = EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(context).qaToolReadMaxChars)
            val maxChars = args.optInt("max_chars", cfgLimit).coerceIn(500, cfgLimit.coerceAtLeast(500))
            val ext = SidecarTagCodec.extractFileExtension(file.name)
            val entry = FileEntry(
                path = file.absolutePath,
                name = file.name,
                isDirectory = false,
                sizeBytes = file.length(),
                lastModifiedMillis = file.lastModified(),
                extension = ext,
                mimeType = "application/octet-stream"
            )
            val extracted = runCatching { FileContentSearchEngine.extractSearchableText(entry) }
                .getOrNull()
                .orEmpty()
                .trim()
                .take(maxChars)
            if (extracted.isBlank()) {
                return ToolExecutionResult(false, "Could not extract readable text from ${file.name}.")
            }
            return ToolExecutionResult(
                success = true,
                content = "=== ${file.name} ===\n$extracted",
                discoveredCitations = listOf(
                    VaultQaCitation(
                        index = 1,
                        title = file.name,
                        uri = if ((ext == "md" || ext == "markdown") &&
                            UnifiedKnowledgeIndexer.isPathInsideRoot(
                                file.absolutePath,
                                KnowledgeVaultManager.resolveVaultRoot(context).absolutePath
                            )
                        ) {
                            KnowledgeUri.forNote(file.absolutePath)
                        } else {
                            KnowledgeUri.forFile(file.absolutePath)
                        },
                        localPath = file.absolutePath
                    )
                )
            )
        }
    }

    // 3. vault_save_note
    class VaultSaveNoteTool : VaultAgentTool {
        override val name = "vault_save_note"
        override val description = "Save a new Markdown note to device storage."
        override val statusLabel = "Saving note…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("title", JSONObject().put("type", "string").put("description", "Note title"))
                .put("content", JSONObject().put("type", "string").put("description", "Markdown body"))
                .put("tags", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))))
            .put("required", JSONArray().put("title").put("content"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val title = args.optString("title").trim().ifBlank { "Note" }
            val content = args.optString("content").trim()
            if (content.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: content")
            val tagsArr = args.optJSONArray("tags")
            val tags = buildList {
                if (tagsArr != null) {
                    for (i in 0 until tagsArr.length()) {
                        tagsArr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                    }
                }
            }
            val saved = KnowledgeVaultManager.saveMarkdownNote(
                context = context,
                title = title,
                body = content,
                tags = tags
            )
            runCatching { UnifiedKnowledgeIndexer.indexSingleFile(context, saved, isVaultRoot = true) }
            return ToolExecutionResult(true, "Saved note '${saved.name}' (${saved.absolutePath}).")
        }
    }

    // 4. vault_append_daily_note
    class VaultAppendDailyNoteTool : VaultAgentTool {
        override val name = "vault_append_daily_note"
        override val description = "Append a Markdown snippet or summary to today's Daily Note."
        override val statusLabel = "Appending to Daily Note…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("heading", JSONObject().put("type", "string").put("description", "Optional section heading"))
                .put("content", JSONObject().put("type", "string").put("description", "Markdown content to append")))
            .put("required", JSONArray().put("content"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val heading = args.optString("heading").trim()
            val content = args.optString("content").trim()
            if (content.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: content")
            val block = if (heading.isNotEmpty()) "### $heading\n\n$content" else content
            val daily = KnowledgeVaultManager.appendToDailyNote(context, block)
            runCatching { UnifiedKnowledgeIndexer.indexSingleFile(context, daily, isVaultRoot = true) }
            return ToolExecutionResult(true, "Appended to today's Daily Note (${daily.name}).")
        }
    }

    // 5. vault_tag_files
    class VaultTagFilesTool : VaultAgentTool {
        override val name = "vault_tag_files"
        override val description = "Apply sidecar tags to cited local files in this conversation."
        override val statusLabel = "Tagging cited files…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("tags", JSONObject().put("type", "string").put("description", "Comma-separated tag names")))
            .put("required", JSONArray().put("tags"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val rawTags = args.optString("tags").trim()
            val tagList = rawTags.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
            if (tagList.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: tags")
            val res = VaultAssistantActions.tagCitedFiles(context, scope.citations, tagList)
            return ToolExecutionResult(res.success, res.message)
        }
    }

    // 6. web_search (pluggable Khoj providers: SearXNG, Exa, Firecrawl, Serper, Google CSE, DuckDuckGo)
    class WebSearchTool : VaultAgentTool {
        override val name = "web_search"
        override val description = "Search the live web via the configured provider (SearXNG, Exa, Firecrawl, Serper, Google CSE, or DuckDuckGo) and return titles, URLs, and snippets."
        override val statusLabel = "Searching the web…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "Web search query"))
                .put("max_results", JSONObject().put("type", "integer").put("description", "Max results (1-8)")))
            .put("required", JSONArray().put("query"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val query = args.optString("query").trim()
            if (query.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: query")
            val maxResults = args.optInt("max_results", 10).coerceIn(1, 50)

            return runCatching {
                val hits = ResearchWebSearchProviders.search(
                    context = context,
                    query = query,
                    maxResults = maxResults,
                    client = scope.httpClient
                )
                if (hits.isEmpty()) {
                    return ToolExecutionResult(true, "No web results found for '$query'.")
                }
                val providerLabel = EmreWebSearchSettings.load(context).provider.label
                val formatted = buildString {
                    hits.forEachIndexed { idx, hit ->
                        appendLine("${idx + 1}. ${hit.title}")
                        appendLine("   URL: ${hit.url}")
                        if (hit.snippet.isNotBlank()) appendLine("   Snippet: ${hit.snippet}")
                    }
                }.trim()
                val citations = hits.mapIndexed { idx, hit ->
                    VaultQaCitation(
                        index = idx + 1,
                        title = hit.title,
                        uri = hit.url,
                        localPath = null,
                        sectionLabel = "Web ($providerLabel)"
                    )
                }
                ToolExecutionResult(
                    success = true,
                    content = formatted,
                    discoveredCitations = citations
                )
            }.getOrElse { err ->
                ToolExecutionResult(false, "Web search error: ${err.message ?: "network failure"}")
            }
        }
    }

    // 7. web_fetch
    class WebFetchTool : VaultAgentTool {
        override val name = "web_fetch"
        override val description = "Fetch a public http/https webpage and extract its readable text."
        override val statusLabel = "Reading webpage…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("url", JSONObject().put("type", "string").put("description", "Public http or https URL"))
                .put("max_chars", JSONObject().put("type", "integer").put("description", "Max chars (default 6000)")))
            .put("required", JSONArray().put("url"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val url = args.optString("url").trim()
            if (!isSafePublicHttpUrl(url)) {
                return ToolExecutionResult(false, "Blocked URL: only public http/https URLs are permitted.")
            }
            val cfgLimit = EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(context).qaToolReadMaxChars)
            val maxChars = args.optInt("max_chars", cfgLimit).coerceIn(500, cfgLimit.coerceAtLeast(500))
            val firecrawlMarkdown = runCatching {
                ResearchWebSearchProviders.scrapeWebpageIfConfigured(context, url, scope.httpClient)
            }.getOrNull()
            if (!firecrawlMarkdown.isNullOrBlank()) {
                return ToolExecutionResult(true, "Source: $url\n\n${firecrawlMarkdown.take(maxChars).trim()}")
            }
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                .get()
                .build()

            return runCatching {
                scope.httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return ToolExecutionResult(false, "Failed to fetch URL (HTTP ${response.code}).")
                    }
                    val body = response.body ?: return ToolExecutionResult(false, "Empty webpage response.")
                    val raw = String(readBodyBounded(body, MAX_WEB_BODY_BYTES), Charsets.UTF_8)
                    val readable = KnowledgeVaultManager.htmlToReadableText(raw).take(maxChars).trim()
                    if (readable.isBlank()) {
                        return ToolExecutionResult(false, "No readable text found at $url.")
                    }
                    ToolExecutionResult(true, "Source: $url\n\n$readable")
                }
            }.getOrElse { err ->
                ToolExecutionResult(false, "Web fetch error: ${err.message ?: "network failure"}")
            }
        }
    }

    // 8. android_calendar_event
    class AndroidCalendarEventTool : VaultAgentTool {
        override val name = "android_calendar_event"
        override val description = "Prepare a Calendar event creation action chip for user confirmation."
        override val statusLabel = "Preparing calendar event…"
        override val requiresUserConfirmation = true
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("title", JSONObject().put("type", "string"))
                .put("description", JSONObject().put("type", "string"))
                .put("location", JSONObject().put("type", "string"))
                .put("start_millis", JSONObject().put("type", "integer"))
                .put("end_millis", JSONObject().put("type", "integer")))
            .put("required", JSONArray().put("title"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val title = args.optString("title").trim().ifBlank { "New Event" }
            val action = VaultAssistantAction(
                type = VaultActionType.CREATE_CALENDAR_EVENT,
                label = "Calendar: ${title.take(26)}",
                payload = args.toString()
            )
            return ToolExecutionResult(
                success = true,
                content = "Prepared calendar event confirmation chip for '$title'.",
                suggestedAction = action
            )
        }
    }

    // 9. android_draft_email
    class AndroidDraftEmailTool : VaultAgentTool {
        override val name = "android_draft_email"
        override val description = "Prepare an email draft action chip (mailto:) for user confirmation."
        override val statusLabel = "Preparing email draft…"
        override val requiresUserConfirmation = true
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("to", JSONObject().put("type", "string"))
                .put("subject", JSONObject().put("type", "string"))
                .put("body", JSONObject().put("type", "string")))
            .put("required", JSONArray().put("subject").put("body"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val subject = args.optString("subject").trim().ifBlank { "Draft Email" }
            val action = VaultAssistantAction(
                type = VaultActionType.DRAFT_EMAIL,
                label = "Email: ${subject.take(26)}",
                payload = args.toString()
            )
            return ToolExecutionResult(
                success = true,
                content = "Prepared email draft confirmation chip for '$subject'.",
                suggestedAction = action
            )
        }
    }

    // 10. android_share_text
    class AndroidShareTextTool : VaultAgentTool {
        override val name = "android_share_text"
        override val description = "Prepare an Android share-sheet action chip for user confirmation."
        override val statusLabel = "Preparing share action…"
        override val requiresUserConfirmation = true
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("title", JSONObject().put("type", "string"))
                .put("text", JSONObject().put("type", "string")))
            .put("required", JSONArray().put("text"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val text = args.optString("text").trim()
            if (text.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: text")
            val action = VaultAssistantAction(
                type = VaultActionType.SHARE_TEXT,
                label = "Share text",
                payload = args.toString()
            )
            return ToolExecutionResult(
                success = true,
                content = "Prepared Android share confirmation chip.",
                suggestedAction = action
            )
        }
    }

    // 11. graph_query (ported from paulvisciano/knowledge-graph MCP query_knowledge_graph)
    class GraphQueryTool : VaultAgentTool {
        override val name = "graph_query"
        override val description = "Query the local entity-and-relation knowledge graph by date range (e.g. 'last month', 'August 2026') or entity/URI neighborhood."
        override val statusLabel = "Traversing knowledge graph…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "Date expression, entity name, or URI to traverse."))
                .put("depth", JSONObject().put("type", "integer").put("description", "Hop depth 1 or 2 (default 1).")))
            .put("required", JSONArray().put("query"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val q = args.optString("query").trim()
            if (q.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: query")
            val depth = args.optInt("depth", 1).coerceIn(1, 2)
            val graph = KnowledgeGraphStore.getInstance(context)
            val sb = StringBuilder()

            val dateRange = TemporalQueryParser.scanDateRange(q)
            if (dateRange != null) {
                val items = graph.getContentEntitiesInDateRange(dateRange, limit = 25)
                sb.appendLine("Date range ${dateRange.startDate}..${dateRange.endDate} (${items.size} items):")
                for (item in items) {
                    sb.appendLine("- [${item.kind.wire}] ${item.label} (${item.id})")
                }
            }

            val matchedEntities = graph.findEntitiesByQuery(q, limit = 8)
            if (matchedEntities.isNotEmpty()) {
                sb.appendLine("Matched entities (${matchedEntities.size}):")
                for (e in matchedEntities) {
                    val desc = if (e.description.isNotBlank()) " — ${e.description.take(120)}" else ""
                    sb.appendLine("- [${e.kind.wire}] ${e.label} (${e.id})$desc")
                }
                val seedIds = matchedEntities.map { it.id }
                val neighbors = graph.getNeighborhood(seedIds, maxDepth = depth, maxNodes = 25)
                if (neighbors.isNotEmpty()) {
                    sb.appendLine("Connected entities (depth <= $depth):")
                    for (n in neighbors) {
                        sb.appendLine("- [${n.entity.kind.wire}] ${n.entity.label} (${n.entity.id}) via ${n.relation.relationType.wire} (hop ${n.hopDepth})")
                    }
                }
            }

            val resultText = sb.toString().trim()
            return if (resultText.isEmpty()) {
                ToolExecutionResult(true, "No matching graph entities found for '$q'.")
            } else {
                ToolExecutionResult(true, resultText)
            }
        }
    }

    // 12. navigate_knowledge_graph (ported from paulvisciano/knowledge-graph MCP navigate_knowledge_graph)
    class NavigateKnowledgeGraphTool : VaultAgentTool {
        override val name = "navigate_knowledge_graph"
        override val description = "Fly the 3D Constellation camera to a time period (e.g. 'last month', 'August 2026', 'yesterday') or entity."
        override val statusLabel = "Navigating 3D Constellation…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("target", JSONObject().put("type", "string").put("description", "Time expression or entity label/URI to navigate to.")))
            .put("required", JSONArray().put("target"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val target = args.optString("target").trim()
            if (target.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: target")
            val range = TemporalQueryParser.scanDateRange(target)
            ConstellationNavigationEvents.requestNavigation(
                ConstellationNavigationRequest(
                    targetExpression = target,
                    dateRange = range,
                    entityId = if (range == null) target else null
                )
            )
            val detail = if (range != null) {
                "Navigated Constellation to ${range.startDate}..${range.endDate} ('$target')."
            } else {
                "Requested Constellation navigation to entity '$target'."
            }
            return ToolExecutionResult(true, detail)
        }
    }

    // 13. save_memory (Khoj persistent user memory)
    class SaveMemoryTool : VaultAgentTool {
        override val name = "save_memory"
        override val description = "Save a durable personal fact, preference, or project detail into Emre's persistent memory."
        override val statusLabel = "Saving memory…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("content", JSONObject().put("type", "string").put("description", "Concise fact or preference to remember"))
                .put("category", JSONObject().put("type", "string").put("description", "General, Preference, Project, or Study"))
                .put("pinned", JSONObject().put("type", "boolean").put("description", "Pin for priority recall")))
            .put("required", JSONArray().put("content"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val content = args.optString("content").trim()
            if (content.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: content")
            val category = args.optString("category", EmreMemoryItem.CATEGORY_GENERAL).trim()
                .ifBlank { EmreMemoryItem.CATEGORY_GENERAL }
            val pinned = args.optBoolean("pinned", false)
            val saved = ResearchStore.getInstance(context).saveMemory(
                content = content,
                category = category,
                source = "agent",
                pinned = pinned
            )
            return ToolExecutionResult(true, "Saved memory [${saved.category}]: ${saved.content}")
        }
    }

    // 14. recall_memories (Khoj persistent user memory recall)
    class RecallMemoriesTool : VaultAgentTool {
        override val name = "recall_memories"
        override val description = "Search and recall saved personal memories relevant to a topic."
        override val statusLabel = "Recalling memories…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "Topic or keywords to match"))
                .put("limit", JSONObject().put("type", "integer").put("description", "Max memories (1-15)")))
            .put("required", JSONArray().put("query"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val query = args.optString("query").trim()
            val limit = args.optInt("limit", 8).coerceIn(1, 15)
            val hits = ResearchStore.getInstance(context).recallRelevantMemories(query, limit)
            if (hits.isEmpty()) {
                return ToolExecutionResult(true, "No saved memories found.")
            }
            val formatted = hits.joinToString("\n") { "- [${it.category}] ${it.content}" }
            return ToolExecutionResult(true, formatted)
        }
    }

    // 15. deep_research (Khoj iterative multi-step vault + web research)
    class DeepResearchTool : VaultAgentTool {
        override val name = "deep_research"
        override val description = "Run multi-step iterative research across local storage files and the web with citations."
        override val statusLabel = "Running deep research…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "Research question (supports dt>=, file:, +\"...\" filters)")))
            .put("required", JSONArray().put("query"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val query = args.optString("query").trim()
            if (query.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: query")
            val report = EmreDeepResearchEngine.runResearch(context = context, rawQuery = query)
            return ToolExecutionResult(
                success = true,
                content = report.answerMarkdown,
                discoveredCitations = report.citations
            )
        }
    }

    // 16. generate_mermaid_diagram (Khoj Mermaid.js diagram generator)
    class GenerateMermaidDiagramTool : VaultAgentTool {
        override val name = "generate_mermaid_diagram"
        override val description = "Generate a validated Mermaid.js diagram (flowchart, sequenceDiagram, mindmap, classDiagram, timeline, etc.) and save it to the local diagrams folder."
        override val statusLabel = "Generating Mermaid diagram…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("description", JSONObject().put("type", "string").put("description", "What the diagram should depict"))
                .put("diagram_type", JSONObject().put("type", "string").put("description", "Optional Mermaid diagram type (flowchart, mindmap, sequenceDiagram, timeline)"))
                .put("save_to_vault", JSONObject().put("type", "boolean").put("description", "Save markdown file to local diagrams folder (default true)")))
            .put("required", JSONArray().put("description"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val desc = args.optString("description").trim()
            if (desc.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: description")
            val diagramType = args.optString("diagram_type", "flowchart").trim().ifBlank { "flowchart" }
            val saveToVault = args.optBoolean("save_to_vault", true)
            val result = ResearchMediaEngine.generateMermaidDiagram(
                context = context,
                description = desc,
                diagramType = diagramType,
                saveToVault = saveToVault
            )
            val savedNote = result.savedFile?.let { "\n\nSaved: `${it.name}`" }.orEmpty()
            return ToolExecutionResult(
                success = true,
                content = "```mermaid\n${result.code}\n```$savedNote"
            )
        }
    }

    // 17. generate_excalidraw_diagram (Khoj Excalidraw scene generator)
    class GenerateExcalidrawDiagramTool : VaultAgentTool {
        override val name = "generate_excalidraw_diagram"
        override val description = "Generate a valid Excalidraw v2 .excalidraw JSON scene file with auto-laid-out monochrome boxes and arrows and save it to the local diagrams folder."
        override val statusLabel = "Generating Excalidraw scene…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("description", JSONObject().put("type", "string").put("description", "Concepts, steps, or architecture to draw"))
                .put("save_to_vault", JSONObject().put("type", "boolean").put("description", "Save .excalidraw file to local diagrams folder (default true)")))
            .put("required", JSONArray().put("description"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val desc = args.optString("description").trim()
            if (desc.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: description")
            val saveToVault = args.optBoolean("save_to_vault", true)
            val result = ResearchMediaEngine.generateExcalidrawDiagram(
                context = context,
                description = desc,
                saveToVault = saveToVault
            )
            val savedInfo = result.savedFile?.let { "Saved Excalidraw scene to `${it.name}`." }
                ?: "Generated Excalidraw v2 scene JSON."
            return ToolExecutionResult(
                success = true,
                content = "$savedInfo\n\n```json\n${result.code.take(3500)}\n```"
            )
        }
    }

    // 18. generate_image (Khoj text-to-image via OpenAI-compatible or Replicate)
    class GenerateImageTool : VaultAgentTool {
        override val name = "generate_image"
        override val description = "Generate an image from a text prompt using the configured OpenAI-compatible or Replicate image provider and save it to the local generated folder."
        override val statusLabel = "Generating image…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("prompt", JSONObject().put("type", "string").put("description", "Detailed visual description of the image to generate")))
            .put("required", JSONArray().put("prompt"))

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val prompt = args.optString("prompt").trim()
            if (prompt.isEmpty()) return ToolExecutionResult(false, "Missing required parameter: prompt")
            val result = ResearchMediaEngine.generateImage(
                context = context,
                prompt = prompt,
                client = scope.httpClient
            )
            if (result.errorMessage != null && result.savedFile == null && result.remoteUrl == null) {
                return ToolExecutionResult(false, result.errorMessage)
            }
            val detail = buildString {
                append("Generated image via ${result.provider}.")
                result.savedFile?.let { append(" Saved: `${it.name}`.") }
                result.remoteUrl?.let { append(" URL: $it") }
            }
            return ToolExecutionResult(true, detail)
        }
    }

    // 19. query_timeline_journey (Offline personal search & Q&A over imported Timeline trips, stops, and visited places)
    class QueryTimelineJourneyTool : VaultAgentTool {
        override val name = "query_timeline_journey"
        override val description = "Search and answer personal questions about where the user was using their imported Google Maps Timeline or GPX journey (trips, stops, visited places, flights, date itineraries, and most-visited places)."
        override val statusLabel = "Searching Timeline journey…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put(
                        "mode",
                        JSONObject()
                            .put("type", "string")
                            .put("description", "Query mode: 'auto', 'date', 'search', 'top_places', 'trips', or 'summary'.")
                    )
                    .put(
                        "query",
                        JSONObject()
                            .put("type", "string")
                            .put("description", "Optional place name, city, saved place, semantic type (e.g. Home/Work), or travel mode (e.g. flight, driving, train).")
                    )
                    .put(
                        "date",
                        JSONObject()
                            .put("type", "string")
                            .put("description", "Optional exact local date in YYYY-MM-DD format (e.g. '2025-07-14').")
                    )
                    .put(
                        "start_date",
                        JSONObject()
                            .put("type", "string")
                            .put("description", "Optional range start date in YYYY-MM-DD format.")
                    )
                    .put(
                        "end_date",
                        JSONObject()
                            .put("type", "string")
                            .put("description", "Optional range end date in YYYY-MM-DD format.")
                    )
                    .put(
                        "limit",
                        JSONObject()
                            .put("type", "integer")
                            .put("description", "Maximum number of stops/trips to return (default 15, max 50).")
                    )
            )

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val mode = args.optString("mode", "auto")
            val query = args.optString("query", "").takeIf { it.isNotBlank() }
            val date = args.optString("date", "").takeIf { it.isNotBlank() }
            val startDate = args.optString("start_date", "").takeIf { it.isNotBlank() }
            val endDate = args.optString("end_date", "").takeIf { it.isNotBlank() }
            val limit = args.optInt("limit", 15)
            val result = com.amresalehin.emre.gallery.map.TimelineJourneyQueryEngine.query(
                context = context,
                query = query,
                date = date,
                startDate = startDate,
                endDate = endDate,
                mode = mode,
                limit = limit
            )
            return ToolExecutionResult(
                success = true,
                content = result.summaryMarkdown
            )
        }
    }

    // 20. sync_timeline_journals_to_vault (Generate daily Markdown Journey journals in Emre Vault + chunking + Graph)
    class SyncTimelineVaultJournalsTool : VaultAgentTool {
        override val name = "sync_timeline_journals_to_vault"
        override val description = "Create or update one Markdown Journal file per day from the user's imported Timeline journey inside Emre Vault (journal/timeline/YYYY-MM-DD.md) and feed them into Knowledge Chunking and the Knowledge Graph."
        override val statusLabel = "Syncing Timeline journals to Vault…"
        override val requiresUserConfirmation = false
        override val parametersSchema: JSONObject = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put(
                        "start_date",
                        JSONObject()
                            .put("type", "string")
                            .put("description", "Optional inclusive start date filter (YYYY-MM-DD).")
                    )
                    .put(
                        "end_date",
                        JSONObject()
                            .put("type", "string")
                            .put("description", "Optional inclusive end date filter (YYYY-MM-DD).")
                    )
            )

        override suspend fun execute(
            context: Context,
            args: JSONObject,
            scope: ToolExecutionScope
        ): ToolExecutionResult {
            val startDate = args.optString("start_date", "").takeIf { it.isNotBlank() }
            val endDate = args.optString("end_date", "").takeIf { it.isNotBlank() }
            val summary = com.amresalehin.emre.gallery.map.TimelineVaultJournalSync.syncActiveTimelineToVault(
                context = context,
                startDate = startDate,
                endDate = endDate
            )
            if (summary.totalDays == 0) {
                return ToolExecutionResult(
                    success = false,
                    content = "No imported Timeline days matched. Import a Google Timeline backup or GPX track in Map -> Timeline first."
                )
            }
            return ToolExecutionResult(
                success = true,
                content = "${summary.toCompactStatus()}. Written: ${summary.writtenFiles}, unchanged skipped: ${summary.skippedUnchanged}."
            )
        }
    }
}

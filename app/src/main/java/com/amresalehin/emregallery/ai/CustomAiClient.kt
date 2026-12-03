package com.amresalehin.emregallery.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.data.MetadataNameNormalizer
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.isOllamaEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Like [runCatching] but never swallows coroutine cancellation. A plain runCatching around a
 * suspend call turns "the user stopped indexing / left the screen" into an ordinary failure,
 * which then gets recorded as a failed analysis instead of simply stopping.
 */
internal inline fun <T> suspendRunCatching(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

data class AiSearchMatchResult(
    val matchingUris: List<String>,
    val summary: String
)

data class CapabilityCheckResult(
    val supported: Boolean,
    val latencyMs: Long? = null,
    val detail: String = ""
)

data class EndpointCapabilityReport(
    val protocolLabel: String,
    val text: CapabilityCheckResult,
    val vision: CapabilityCheckResult
) {
    val fullyReady: Boolean get() = text.supported && vision.supported
}

internal enum class ProtocolAdapterKind(val label: String) {
    OPENAI_COMPATIBLE("OpenAI-compatible"),
    GEMINI_NATIVE("Gemini native"),
    ANTHROPIC_NATIVE("Anthropic native")
}

/**
 * Unified custom API client:
 * - Uses one common OpenAI-compatible client (`/chat/completions`) for providers exposing
 *   that protocol, including Gemini's compatibility endpoint (`/v1beta/openai`).
 * - Dispatches to internal native API adapters only when the configured endpoint URL
 *   targets a native protocol (e.g. Gemini `:generateContent` or Anthropic `/messages`),
 *   with zero model-name assumptions.
 * - Supports live verification of both text and vision capabilities.
 */
class CustomAiClient(
    private val httpClient: OkHttpClient = defaultHttpClient()
) {

    suspend fun fetchAvailableModels(config: AiConfig): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(config.normalizedBaseUrl.isNotBlank()) { "Base URL is required." }
                val base = config.normalizedBaseUrl
                val uri = URI(base)
                require(uri.scheme == "http" || uri.scheme == "https") {
                    "Base URL must start with http:// or https://."
                }
                require(!uri.host.isNullOrBlank()) { "Base URL must include a valid host." }

                val host = uri.host.orEmpty().lowercase()
                val path = uri.path.orEmpty().trimEnd('/')
                val isGemini = host.contains("generativelanguage.googleapis.com") &&
                    !path.contains("/openai", ignoreCase = true)
                val isAnthropic = host.contains("api.anthropic.com") ||
                    path.endsWith("/v1/messages") ||
                    path.endsWith("/messages") && !path.contains("/chat")

                // Accept either a provider root or a pasted operation URL, but query
                // the model-list endpoint rather than appending /models to the operation.
                val requestPath = when {
                    isGemini -> when {
                        path.endsWith("/models") -> path
                        path.contains("/v1beta/models/") ->
                            path.substring(0, path.indexOf("/v1beta")) + "/v1beta/models"
                        path.contains("/v1/models/") ->
                            path.substring(0, path.indexOf("/v1")) + "/v1/models"
                        path.endsWith("/v1beta") || path.endsWith("/v1") -> "$path/models"
                        else -> "$path/v1beta/models"
                    }
                    isAnthropic -> when {
                        path.endsWith("/v1/models") -> path
                        path.endsWith("/v1/messages") -> path.removeSuffix("/messages") + "/models"
                        path.endsWith("/v1") -> "$path/models"
                        path.endsWith("/messages") -> path.removeSuffix("/messages") + "/models"
                        else -> "$path/v1/models"
                    }
                    else -> {
                        if (path.endsWith("/models")) {
                            path
                        } else {
                            val apiRoot = listOf(
                                "/chat/completions",
                                "/responses",
                                "/embeddings"
                            ).firstOrNull { path.endsWith(it) }
                                ?.let { path.removeSuffix(it) }
                                ?: path
                            "$apiRoot/models"
                        }
                    }
                }.replace("//", "/").let { resolvedPath ->
                    if (resolvedPath.startsWith("/")) resolvedPath else "/$resolvedPath"
                }
                val url = URI(
                    uri.scheme,
                    uri.userInfo,
                    uri.host,
                    uri.port,
                    requestPath,
                    null,
                    null
                ).toASCIIString()

                val requestBuilder = Request.Builder().url(url).get()
                    .header("Accept", "application/json")
                when {
                    isGemini && config.apiKey.isNotBlank() ->
                        requestBuilder.header("x-goog-api-key", config.apiKey.trim())
                    isAnthropic -> {
                        if (config.apiKey.isNotBlank()) {
                            requestBuilder.header("x-api-key", config.apiKey.trim())
                        }
                        requestBuilder.header("anthropic-version", "2023-06-01")
                    }
                    config.apiKey.isNotBlank() ->
                        requestBuilder.header("Authorization", "Bearer ${config.apiKey.trim()}")
                }
                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        error(
                            extractErrorMessage(body)
                                ?: "Model list request failed with HTTP ${response.code}."
                        )
                    }
                    val root = JSONObject(body)
                    val models = when {
                        isGemini -> {
                            val items = root.optJSONArray("models") ?: JSONArray()
                            buildList {
                                for (i in 0 until items.length()) {
                                    val item = items.optJSONObject(i) ?: continue
                                    val methods = item.optJSONArray("supportedGenerationMethods")
                                    val supportsVisionGeneration = methods == null ||
                                        (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                                    val name = item.optString("name").removePrefix("models/").trim()
                                    if (name.isNotBlank() && supportsVisionGeneration) add(name)
                                }
                            }
                        }
                        else -> {
                            val items = root.optJSONArray("data")
                                ?: root.optJSONArray("models")
                                ?: root.optJSONArray("items")
                                ?: JSONArray()
                            buildList {
                                for (i in 0 until items.length()) {
                                    val item = items.optJSONObject(i) ?: continue
                                    val id = item.optString("id").ifBlank {
                                        item.optString("name").ifBlank { item.optString("model") }
                                    }.trim()
                                    if (id.isNotBlank()) add(id)
                                }
                            }
                        }
                    }.distinct().sorted()
                    if (models.isEmpty()) {
                        error("The endpoint responded, but returned no models. Check that the Base URL points to the provider API root.")
                    }
                    models
                }
            }
        }

    suspend fun testEndpointCapabilities(
        config: AiConfig,
        context: Context? = null
    ): Result<EndpointCapabilityReport> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                validateCredentials(config)
                if (config.isLocalModel) {
                    val appContext = requireNotNull(context) {
                        "Context is required to test an on-device model."
                    }
                    val spec = LocalVlmRegistry.findByBaseUrl(appContext, config.baseUrl)
                        ?: error("On-device model is not registered.")
                    require(LocalAiModelManager.isModelInstalled(appContext, spec)) {
                        "${spec.displayName} is not downloaded yet."
                    }

                    val textStart = System.currentTimeMillis()
                    val textCheck = suspendRunCatching {
                        val reply = LocalLlamaVlmEngine.generate(
                            context = appContext,
                            spec = spec,
                            prompt = "Reply with OK.",
                            bitmap = null,
                            maxTokens = 32,
                            temperature = 0.0f
                        ).trim()
                        val latency = (System.currentTimeMillis() - textStart).coerceAtLeast(1L)
                        if (reply.isBlank()) error("Empty text response")
                        CapabilityCheckResult(
                            supported = true,
                            latencyMs = latency,
                            detail = "${latency}ms · ${reply.take(36)}"
                        )
                    }.getOrElse { err ->
                        val latency = (System.currentTimeMillis() - textStart).coerceAtLeast(1L)
                        CapabilityCheckResult(
                            supported = false,
                            latencyMs = latency,
                            detail = err.message ?: "Text check failed"
                        )
                    }

                    val probeBitmap = createVisionProbeBitmap()
                    val visionStart = System.currentTimeMillis()
                    val visionCheck = try {
                        suspendRunCatching {
                            val reply = LocalLlamaVlmEngine.generate(
                                context = appContext,
                                spec = spec,
                                prompt = "What color is this solid image? Reply concisely.",
                                bitmap = probeBitmap,
                                maxTokens = 32,
                                temperature = 0.0f
                            ).trim()
                            val latency = (System.currentTimeMillis() - visionStart).coerceAtLeast(1L)
                            if (reply.isBlank()) error("Empty vision response")
                            CapabilityCheckResult(
                                supported = true,
                                latencyMs = latency,
                                detail = "${latency}ms · ${reply.take(36)}"
                            )
                        }.getOrElse { err ->
                            val latency = (System.currentTimeMillis() - visionStart).coerceAtLeast(1L)
                            CapabilityCheckResult(
                                supported = false,
                                latencyMs = latency,
                                detail = err.message ?: "Vision check failed"
                            )
                        }
                    } finally {
                        probeBitmap.recycle()
                    }

                    return@suspendRunCatching EndpointCapabilityReport(
                        protocolLabel = "On-Device (llama.cpp)",
                        text = textCheck,
                        vision = visionCheck
                    )
                }

                val adapter = selectAdapter(config.normalizedBaseUrl)

                val textStart = System.currentTimeMillis()
                val textCheck = runCatching {
                    val reply = executePrompt(
                        adapter = adapter,
                        prompt = "Reply with OK.",
                        jpegBase64 = null,
                        config = config,
                        expectJson = false
                    ).trim()
                    val latency = (System.currentTimeMillis() - textStart).coerceAtLeast(1L)
                    if (reply.isBlank()) error("Empty text response")
                    CapabilityCheckResult(
                        supported = true,
                        latencyMs = latency,
                        detail = "${latency}ms · ${reply.take(36)}"
                    )
                }.getOrElse { err ->
                    val latency = (System.currentTimeMillis() - textStart).coerceAtLeast(1L)
                    CapabilityCheckResult(
                        supported = false,
                        latencyMs = latency,
                        detail = err.message ?: "Text check failed"
                    )
                }

                val probeJpegBase64 = createVisionProbeJpegBase64()
                val visionStart = System.currentTimeMillis()
                val visionCheck = runCatching {
                    val reply = executePrompt(
                        adapter = adapter,
                        prompt = "What color is this solid image? Reply concisely.",
                        jpegBase64 = probeJpegBase64,
                        config = config,
                        expectJson = false
                    ).trim()
                    val latency = (System.currentTimeMillis() - visionStart).coerceAtLeast(1L)
                    if (reply.isBlank()) error("Empty vision response")
                    CapabilityCheckResult(
                        supported = true,
                        latencyMs = latency,
                        detail = "${latency}ms · ${reply.take(36)}"
                    )
                }.getOrElse { err ->
                    val latency = (System.currentTimeMillis() - visionStart).coerceAtLeast(1L)
                    CapabilityCheckResult(
                        supported = false,
                        latencyMs = latency,
                        detail = err.message ?: "Vision check failed"
                    )
                }

                EndpointCapabilityReport(
                    protocolLabel = adapter.kind.label,
                    text = textCheck,
                    vision = visionCheck
                )
            }
        }

    suspend fun analyzeImage(
        context: Context,
        mediaUri: String,
        config: AiConfig
    ): Result<AiMediaAnalysis> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            validateCredentials(config)

            val rawResponse = if (config.isLocalModel) {
                val prompt = buildLocalAnalysisPrompt()
                val spec = LocalVlmRegistry.findByBaseUrl(context, config.baseUrl)
                    ?: error("Selected on-device model is not registered.")
                val bitmap = decodeOrientedScaledBitmap(
                    context = context,
                    uriString = mediaUri,
                    maxDimension = spec.recommendedMaxImageDimension
                ) ?: error("Could not decode image for on-device AI analysis.")
                try {
                    LocalLlamaVlmEngine.generate(
                        context = context,
                        spec = spec,
                        prompt = prompt,
                        bitmap = bitmap,
                        maxTokens = spec.recommendedMaxTokens,
                        temperature = 0.2f,
                        expectJson = true
                    )
                } finally {
                    bitmap.recycle()
                }
            } else {
                val prompt = buildAnalysisPrompt(template = config.analysisPromptTemplate)
                val jpegBase64 = encodeImageToJpegBase64(context, mediaUri)
                    ?: error("Could not decode image for AI analysis.")
                val adapter = selectAdapter(config.normalizedBaseUrl)
                executePrompt(
                    adapter = adapter,
                    prompt = prompt,
                    jpegBase64 = jpegBase64,
                    config = config,
                    expectJson = true
                )
            }

            parseAnalysisJson(
                mediaUri = mediaUri,
                rawText = rawResponse,
                modelUsed = config.modelId
            )
        }
    }

    suspend fun askAboutImage(
        context: Context,
        mediaUri: String,
        question: String,
        config: AiConfig
    ): Result<String> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            validateCredentials(config)
            val trimmedQuestion = question.trim()
            require(trimmedQuestion.isNotEmpty()) { "Enter a question first." }

            val prompt = buildString {
                append("Answer the user's question about this image accurately and concisely.\n")
                if (config.customPromptInstructions.isNotBlank()) {
                    append("\nUser preferences: ")
                    append(config.customPromptInstructions.take(400))
                    append("\n")
                }
                append("\nQuestion: ")
                append(trimmedQuestion)
            }

            if (config.isLocalModel) {
                val spec = LocalVlmRegistry.findByBaseUrl(context, config.baseUrl)
                    ?: error("Selected on-device model is not registered.")
                val bitmap = decodeOrientedScaledBitmap(
                    context = context,
                    uriString = mediaUri,
                    maxDimension = spec.recommendedMaxImageDimension
                ) ?: error("Could not decode image.")
                try {
                    LocalLlamaVlmEngine.generate(
                        context = context,
                        spec = spec,
                        prompt = prompt,
                        bitmap = bitmap,
                        maxTokens = spec.recommendedMaxTokens,
                        temperature = 0.2f
                    ).trim()
                } finally {
                    bitmap.recycle()
                }
            } else {
                val jpegBase64 = encodeImageToJpegBase64(context, mediaUri)
                    ?: error("Could not decode image.")
                val adapter = selectAdapter(config.normalizedBaseUrl)
                executePrompt(
                    adapter = adapter,
                    prompt = prompt,
                    jpegBase64 = jpegBase64,
                    config = config,
                    expectJson = false
                ).trim()
            }
        }
    }

    suspend fun semanticSearch(
        query: String,
        analyses: List<AiMediaAnalysis>,
        config: AiConfig,
        context: Context? = null
    ): Result<AiSearchMatchResult> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            validateCredentials(config)
            val trimmedQuery = query.trim()
            require(trimmedQuery.isNotEmpty()) { "Enter a search query." }
            if (analyses.isEmpty()) {
                return@suspendRunCatching AiSearchMatchResult(
                    matchingUris = emptyList(),
                    summary = "No AI-analyzed photos yet."
                )
            }

            val indexedItems = analyses.take(120)

            if (config.isLocalModel) {
                val appContext = requireNotNull(context) {
                    "Context is required for on-device semantic search."
                }
                val spec = LocalVlmRegistry.findByBaseUrl(appContext, config.baseUrl)
                    ?: error("Selected on-device model is not registered.")
                return@suspendRunCatching localSemanticSearch(appContext, spec, trimmedQuery, indexedItems)
            }

            val prompt = buildSemanticSearchPrompt(trimmedQuery, buildSemanticCatalog(indexedItems, 180, 8))
            val raw = executePrompt(
                adapter = selectAdapter(config.normalizedBaseUrl),
                prompt = prompt,
                jpegBase64 = null,
                config = config,
                expectJson = true
            )
            val obj = extractJsonObject(raw)
            val uris = matchedUris(obj, indexedItems)
            AiSearchMatchResult(matchingUris = uris, summary = semanticSummary(obj, uris))
        }
    }

    /**
     * On-device models have a 2-3K token context, so the full 120-item catalog (~10K tokens)
     * can never fit in one prompt. Split the catalog into context-sized batches and merge the
     * ranked matches (bounded number of passes to keep latency reasonable).
     */
    private suspend fun localSemanticSearch(
        context: Context,
        spec: LocalVlmSpec,
        query: String,
        items: List<AiMediaAnalysis>
    ): AiSearchMatchResult {
        val charBudget = ((spec.recommendedContextSize - LOCAL_SEARCH_OUTPUT_TOKENS - LOCAL_SEARCH_OVERHEAD_TOKENS) * 3)
            .coerceAtLeast(900)
        val batches = partitionByCharBudget(items, charBudget).take(LOCAL_SEARCH_MAX_BATCHES)

        val uris = LinkedHashSet<String>()
        var summary = ""
        for (batch in batches) {
            val prompt = buildSemanticSearchPrompt(query, buildSemanticCatalog(batch, 80, 5))
            val raw = LocalLlamaVlmEngine.generate(
                context = context,
                spec = spec,
                prompt = prompt,
                bitmap = null,
                maxTokens = LOCAL_SEARCH_OUTPUT_TOKENS,
                temperature = 0.1f,
                expectJson = true
            )
            val obj = extractJsonObject(raw)
            uris.addAll(matchedUris(obj, batch))
            if (summary.isBlank()) summary = obj.optString("summary", "").trim()
        }
        val list = uris.toList()
        return AiSearchMatchResult(
            matchingUris = list,
            summary = summary.ifBlank {
                if (list.isEmpty()) "No AI matches found." else "Found ${list.size} matching items."
            }
        )
    }

    internal fun partitionByCharBudget(items: List<AiMediaAnalysis>, charBudget: Int): List<List<AiMediaAnalysis>> {
        val batches = mutableListOf<MutableList<AiMediaAnalysis>>()
        var current = mutableListOf<AiMediaAnalysis>()
        var used = 0
        for (item in items) {
            val cost = 40 + item.title.length.coerceAtMost(80) + item.description.length.coerceAtMost(80) +
                item.tags.take(5).sumOf { it.length + 3 }
            if (current.isNotEmpty() && used + cost > charBudget) {
                batches += current
                current = mutableListOf()
                used = 0
            }
            current += item
            used += cost
        }
        if (current.isNotEmpty()) batches += current
        return batches
    }

    private fun buildSemanticCatalog(items: List<AiMediaAnalysis>, descChars: Int, tagCount: Int): JSONArray {
        val catalogJson = JSONArray()
        items.forEachIndexed { idx, item ->
            catalogJson.put(
                JSONObject().apply {
                    put("i", idx)
                    put("title", item.title)
                    put("desc", item.description.take(descChars))
                    put("tags", JSONArray(item.tags.take(tagCount)))
                    if (item.suggestedCollections.isNotEmpty()) {
                        put("collections", JSONArray(item.suggestedCollections))
                    }
                }
            )
        }
        return catalogJson
    }

    private fun buildSemanticSearchPrompt(query: String, catalogJson: JSONArray): String = """
        You are a smart gallery search engine. Given the user's natural language search query and a catalog of analyzed photos/screenshots (indexed by "i"), return the matching item indices ranked from best match to weakest match.
        Return ONLY valid JSON with this exact schema:
        {
          "matched_indices": [0, 3],
          "summary": "Brief 1-sentence summary of what was matched"
        }
        If nothing matches, return {"matched_indices": [], "summary": "No matching analyzed photos found."}.

        Query: "$query"
        Catalog:
        $catalogJson
    """.trimIndent()

    private fun matchedUris(obj: JSONObject, items: List<AiMediaAnalysis>): List<String> {
        val indicesArr = obj.optJSONArray("matched_indices") ?: JSONArray()
        val uris = mutableListOf<String>()
        for (k in 0 until indicesArr.length()) {
            val idx = indicesArr.optInt(k, -1)
            if (idx in items.indices) {
                val uri = items[idx].mediaUri
                if (uri !in uris) uris.add(uri)
            }
        }
        return uris
    }

    private fun semanticSummary(obj: JSONObject, uris: List<String>): String =
        obj.optString("summary", "").trim()
            .ifBlank { if (uris.isEmpty()) "No AI matches found." else "Found ${uris.size} matching items." }

    private fun validateCredentials(config: AiConfig) {
        if (config.isLocalModel) {
            require(config.modelId.isNotBlank()) { "On-device model is not selected." }
            return
        }
        require(config.normalizedBaseUrl.isNotBlank()) { "Base URL is required." }
        require(config.apiKey.isNotBlank() || isOllamaEndpoint(config.baseUrl)) {
            "API key is required unless this is an Ollama endpoint."
        }
        require(config.modelId.isNotBlank()) { "Model ID is required." }
    }

    internal fun selectAdapter(rawBaseUrl: String): ProtocolAdapter {
        val base = rawBaseUrl.trim().trimEnd('/')
        val lower = base.lowercase()
        val host = runCatching { URI(base).host?.lowercase().orEmpty() }.getOrDefault("")
        val path = runCatching { URI(base).path?.lowercase().orEmpty() }.getOrDefault("")

        return when {
            // Explicit OpenAI compatibility endpoints (including Gemini's /v1beta/openai) always use common client
            path.contains("/openai") || path.endsWith("/chat/completions") -> openAiAdapter
            // Native Gemini REST endpoints
            path.contains(":generatecontent") ||
                (host.contains("generativelanguage.googleapis.com") && !path.contains("/openai")) ||
                (path.contains("/v1beta/models") || path.contains("/v1/models")) && !path.contains("/chat") ->
                geminiNativeAdapter
            // Native Anthropic Messages endpoints
            host.contains("api.anthropic.com") ||
                path.endsWith("/v1/messages") ||
                (path.endsWith("/messages") && !path.contains("/chat")) ->
                anthropicNativeAdapter
            // Default: unified OpenAI-compatible protocol
            else -> openAiAdapter
        }
    }

    private fun executePrompt(
        adapter: ProtocolAdapter,
        prompt: String,
        jpegBase64: String?,
        config: AiConfig,
        expectJson: Boolean
    ): String {
        return adapter.execute(
            httpClient = httpClient,
            prompt = prompt,
            jpegBase64 = jpegBase64,
            config = config,
            expectJson = expectJson
        )
    }

    internal interface ProtocolAdapter {
        val kind: ProtocolAdapterKind
        fun execute(
            httpClient: OkHttpClient,
            prompt: String,
            jpegBase64: String?,
            config: AiConfig,
            expectJson: Boolean
        ): String
    }

    private val openAiAdapter = object : ProtocolAdapter {
        override val kind = ProtocolAdapterKind.OPENAI_COMPATIBLE

        override fun execute(
            httpClient: OkHttpClient,
            prompt: String,
            jpegBase64: String?,
            config: AiConfig,
            expectJson: Boolean
        ): String {
            val base = config.normalizedBaseUrl
            val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"

            fun runAttempt(includeJsonFormat: Boolean): Pair<Int, String> {
                val contentValue: Any = if (jpegBase64 != null) {
                    JSONArray().apply {
                        put(JSONObject().apply {
                            put("type", "text")
                            put("text", prompt)
                        })
                        put(JSONObject().apply {
                            put("type", "image_url")
                            put(
                                "image_url",
                                JSONObject().put("url", "data:image/jpeg;base64,$jpegBase64")
                            )
                        })
                    }
                } else {
                    prompt
                }

                val payload = JSONObject().apply {
                    put("model", config.modelId)
                    put(
                        "messages",
                        JSONArray().put(
                            JSONObject().apply {
                                put("role", "user")
                                put("content", contentValue)
                            }
                        )
                    )
                    put("temperature", 0.2)
                    if (includeJsonFormat) {
                        put("response_format", JSONObject().put("type", "json_object"))
                    }
                }

                val requestBuilder = Request.Builder()
                    .url(url)
                    .header("Content-Type", "application/json")
                if (config.apiKey.isNotBlank()) {
                    requestBuilder.header("Authorization", "Bearer ${config.apiKey.trim()}")
                }
                val request = requestBuilder
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    return response.code to response.body?.string().orEmpty()
                }
            }

            var (code, bodyStr) = runAttempt(includeJsonFormat = expectJson)
            if (code in listOf(400, 422) && expectJson) {
                // Retry once without response_format in case the endpoint/model rejects json_object
                val retry = runAttempt(includeJsonFormat = false)
                code = retry.first
                bodyStr = retry.second
            }

            if (code !in 200..299) {
                val apiMsg = extractErrorMessage(bodyStr)
                error(apiMsg ?: "API error ($code)")
            }

            val root = JSONObject(bodyStr)
            val messageObj = root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
            val rawContent = messageObj?.opt("content")
            val text = when (rawContent) {
                is String -> rawContent.trim()
                is JSONArray -> buildString {
                    for (i in 0 until rawContent.length()) {
                        val partText = rawContent.optJSONObject(i)?.optString("text").orEmpty()
                        if (partText.isNotEmpty()) append(partText)
                    }
                }.trim()
                else -> ""
            }
            if (text.isEmpty()) error("Empty response from endpoint")
            return text
        }
    }

    private val geminiNativeAdapter = object : ProtocolAdapter {
        override val kind = ProtocolAdapterKind.GEMINI_NATIVE

        override fun execute(
            httpClient: OkHttpClient,
            prompt: String,
            jpegBase64: String?,
            config: AiConfig,
            expectJson: Boolean
        ): String {
            val base = config.normalizedBaseUrl
            val model = config.modelId.removePrefix("models/")
            val url = when {
                base.endsWith(":generateContent", ignoreCase = true) -> base
                base.endsWith("/models") -> "$base/$model:generateContent"
                base.endsWith("/v1beta") || base.endsWith("/v1") -> "$base/models/$model:generateContent"
                else -> "$base/v1beta/models/$model:generateContent"
            }

            fun runAttempt(includeJsonMime: Boolean): Pair<Int, String> {
                val parts = JSONArray().apply {
                    if (jpegBase64 != null) {
                        put(
                            JSONObject().put(
                                "inline_data",
                                JSONObject().apply {
                                    put("mime_type", "image/jpeg")
                                    put("data", jpegBase64)
                                }
                            )
                        )
                    }
                    put(JSONObject().put("text", prompt))
                }

                val payload = JSONObject().apply {
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().apply {
                                put("role", "user")
                                put("parts", parts)
                            }
                        )
                    )
                    put(
                        "generationConfig",
                        JSONObject().apply {
                            put("temperature", 0.2)
                            if (includeJsonMime) {
                                put("responseMimeType", "application/json")
                            }
                        }
                    )
                }

                val request = Request.Builder()
                    .url(url)
                    .header("x-goog-api-key", config.apiKey)
                    .header("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    return response.code to response.body?.string().orEmpty()
                }
            }

            var (code, bodyStr) = runAttempt(includeJsonMime = expectJson)
            if (code == 400 && expectJson) {
                val retry = runAttempt(includeJsonMime = false)
                code = retry.first
                bodyStr = retry.second
            }

            if (code !in 200..299) {
                val apiMsg = extractErrorMessage(bodyStr)
                error(apiMsg ?: "Native Gemini API error ($code)")
            }

            val root = JSONObject(bodyStr)
            val firstCandidate = root.optJSONArray("candidates")?.optJSONObject(0)
            val respParts = firstCandidate?.optJSONObject("content")?.optJSONArray("parts")
            val textBuilder = StringBuilder()
            if (respParts != null) {
                for (i in 0 until respParts.length()) {
                    val partText = respParts.optJSONObject(i)?.optString("text").orEmpty()
                    if (partText.isNotEmpty()) textBuilder.append(partText)
                }
            }
            val resultText = textBuilder.toString().trim()
            if (resultText.isEmpty()) {
                val finishReason = firstCandidate?.optString("finishReason").orEmpty()
                error(
                    if (finishReason.isNotBlank()) "Empty AI response ($finishReason)"
                    else "Empty response from Gemini native endpoint"
                )
            }
            return resultText
        }
    }

    private val anthropicNativeAdapter = object : ProtocolAdapter {
        override val kind = ProtocolAdapterKind.ANTHROPIC_NATIVE

        override fun execute(
            httpClient: OkHttpClient,
            prompt: String,
            jpegBase64: String?,
            config: AiConfig,
            expectJson: Boolean
        ): String {
            val base = config.normalizedBaseUrl
            val url = when {
                base.endsWith("/messages") -> base
                base.endsWith("/v1") -> "$base/messages"
                else -> "$base/v1/messages"
            }

            val contentArr = JSONArray().apply {
                if (jpegBase64 != null) {
                    put(
                        JSONObject().apply {
                            put("type", "image")
                            put(
                                "source",
                                JSONObject().apply {
                                    put("type", "base64")
                                    put("media_type", "image/jpeg")
                                    put("data", jpegBase64)
                                }
                            )
                        }
                    )
                }
                put(JSONObject().apply {
                    put("type", "text")
                    put("text", prompt)
                })
            }

            val payload = JSONObject().apply {
                put("model", config.modelId)
                put("max_tokens", 1024)
                put("temperature", 0.2)
                put(
                    "messages",
                    JSONArray().put(
                        JSONObject().apply {
                            put("role", "user")
                            put("content", contentArr)
                        }
                    )
                )
            }

            val request = Request.Builder()
                .url(url)
                .header("x-api-key", config.apiKey)
                .header("anthropic-version", "2023-06-01")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val apiMsg = extractErrorMessage(bodyStr)
                    error(apiMsg ?: "Anthropic API error (${response.code})")
                }
                val root = JSONObject(bodyStr)
                val blocks = root.optJSONArray("content")
                val sb = StringBuilder()
                if (blocks != null) {
                    for (i in 0 until blocks.length()) {
                        val block = blocks.optJSONObject(i)
                        if (block?.optString("type") == "text") {
                            sb.append(block.optString("text"))
                        }
                    }
                }
                val text = sb.toString().trim()
                if (text.isEmpty()) error("Empty response from Anthropic endpoint")
                return text
            }
        }
    }

    private fun extractErrorMessage(bodyStr: String): String? {
        return runCatching {
            val json = JSONObject(bodyStr)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
                ?: json.optString("detail").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun buildLocalAnalysisPrompt(): String =
        """Describe this image as JSON only:
{"title":"short title","description":"2-3 clear sentences describing the image","tags":["Tag One","Tag Two"],"collections":["Collection"]}
Use 4-6 Title Case tags and 1-2 Title Case collections. Return ONLY valid JSON."""

    private fun buildAnalysisPrompt(template: String): String {
        val editablePrompt = template.ifBlank { AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE }
            .replace(
                Regex("""(?m)^[ \t]*"key_details"\s*:\s*[^\r\n]*,?[ \t]*\r?\n?"""),
                ""
            )
            .replace(Regex(""",([ \t]*\r?\n[ \t]*[}])""")) { it.groupValues[1] }
            .replace("{{existing_collections}}", "")
            .replace(Regex("(?im)^Existing collections:\\s*$"), "")
            .replace(
                "- Choose a clean collection name such as Receipts, Documents, Code, Chats, Notes, Travel, Food, Shopping, Design, Memes, Nature, People, or Devices.",
                ""
            )
            .replace("- Prefer reusing one of the existing collections below when it fits well.", "")
            .replace(
                "\"collection\": \"Single concise collection name\",",
                "\"collections\": [\"granular, specific collection name\"],"
            )

        return buildString {
            append(editablePrompt.trim())
            append("\n\nMandatory output requirements:\n")
            append("Return the collections key as an array of strings, never as a single collection string. ")
            append("Generate 1–3 distinct collections that genuinely and meaningfully apply to this image; avoid redundant variations. ")
            append("Make collections context-aware, using a combination of broad, general categories and specific groupings where appropriate. ")
            append("Return an empty collections array only when no meaningful collection can be identified. ")
            append("Format every tag in Title Case, preserving standard acronyms and established brand casing. ")
            append("Format every collection name in Title Case; keep short connecting words lowercase and preserve standard acronyms and established brand casing. ")
            append("Keep tags relevant to the visual content of the image. ")
            append("Write a detailed description of the image. ")
            append("Do not return a separate details field; keep useful facts in the description.")
        }
    }

    internal fun parseAnalysisJson(
        mediaUri: String,
        rawText: String,
        modelUsed: String
    ): AiMediaAnalysis {
        val parsedObj = runCatching { extractJsonObject(rawText) }.getOrNull()
        if (parsedObj != null) {
            val title = parsedObj.optString("title", "").trim().ifBlank { "Analyzed Image" }
            val description = parsedObj.optString("description", "").trim()
            val collections = parseCollectionNames(parsedObj)
            val tagsArr = parsedObj.optJSONArray("tags") ?: JSONArray()
            val tags = MetadataNameNormalizer.normalizeTags(
                (0 until tagsArr.length()).map { tagsArr.optString(it, "") }
            )
            return AiMediaAnalysis(
                mediaUri = mediaUri,
                title = title,
                description = description,
                tags = tags,
                suggestedCollection = collections.firstOrNull().orEmpty(),
                suggestedCollections = collections,
                modelUsed = modelUsed,
                analyzedAtMillis = System.currentTimeMillis(),
                status = AiMediaAnalysis.STATUS_COMPLETED
            )
        }

        // Fallback for small on-device models that reply in plain text or truncated JSON.
        val cleaned = LocalLlamaVlmEngine.stripThinkingTags(rawText)
            .trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val salvagedDesc = Regex("""(?:"description")\s*:\s*"([^"]+)""")
            .find(cleaned)?.groupValues?.getOrNull(1)?.trim()
            ?: cleaned.takeIf { it.isNotBlank() && !it.startsWith("{") }
            ?: error("Model did not return valid JSON or readable text.")
        val salvagedTitle = Regex("""(?:"title")\s*:\s*"([^"]+)""")
            .find(cleaned)?.groupValues?.getOrNull(1)?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: salvagedDesc.substringBefore('.').trim().take(60).ifBlank { "Analyzed Image" }
        return AiMediaAnalysis(
            mediaUri = mediaUri,
            title = salvagedTitle,
            description = salvagedDesc,
            tags = emptyList(),
            suggestedCollection = "",
            suggestedCollections = emptyList(),
            modelUsed = modelUsed,
            analyzedAtMillis = System.currentTimeMillis(),
            status = AiMediaAnalysis.STATUS_COMPLETED
        )
    }

    private fun parseCollectionNames(obj: JSONObject): List<String> {
        val rawCollections = obj.opt("collections") ?: obj.opt("collection")
        val candidates = when (rawCollections) {
            is JSONArray -> buildList {
                for (index in 0 until rawCollections.length()) {
                    add(rawCollections.optString(index, ""))
                }
            }
            is String -> listOf(rawCollections)
            else -> emptyList()
        }
        return MetadataNameNormalizer.normalizeCollectionNames(candidates)
    }

    internal fun extractJsonObject(rawText: String): JSONObject {
        val withoutThinking = LocalLlamaVlmEngine.stripThinkingTags(rawText)
        val cleaned = withoutThinking.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        val slice = if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
        try {
            return JSONObject(slice)
        } catch (original: JSONException) {
            // On-device models are token-capped, so the object is often cut off mid-way.
            // Salvage the complete leading fields instead of discarding the whole analysis.
            for (candidate in TruncatedJson.repairCandidates(cleaned)) {
                try {
                    return JSONObject(candidate)
                } catch (_: JSONException) {
                    // try the next, less complete candidate
                }
            }
            throw original
        }
    }

    private fun createVisionProbeBitmap(): Bitmap {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(32, 96, 192))
        return bitmap
    }

    private fun createVisionProbeJpegBase64(): String {
        val bitmap = createVisionProbeBitmap()
        return try {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeOrientedScaledBitmap(context: Context, uriString: String, maxDimension: Int = 1024): Bitmap? {
        val uri = Uri.parse(uriString)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, boundsOpts)
        }
        val origW = boundsOpts.outWidth
        val origH = boundsOpts.outHeight
        if (origW <= 0 || origH <= 0) return null

        var sampleSize = 1
        while (origW / sampleSize > maxDimension * 2 || origH / sampleSize > maxDimension * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, decodeOpts)
        } ?: return null

        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val rotated = applyExifOrientation(decoded, orientation)
        val longest = max(rotated.width, rotated.height)
        return if (longest > maxDimension) {
            val scale = maxDimension.toFloat() / longest.toFloat()
            val targetW = (rotated.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (rotated.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(rotated, targetW, targetH, true).also {
                if (it !== rotated) rotated.recycle()
            }
        } else {
            rotated
        }
    }

    private fun encodeImageToJpegBase64(context: Context, uriString: String, maxDimension: Int = 1024): String? {
        val scaled = decodeOrientedScaledBitmap(context, uriString, maxDimension) ?: return null
        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            scaled.recycle()
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
                if (it !== bitmap) bitmap.recycle()
            }
        }.getOrDefault(bitmap)
    }

    companion object {
        private const val LOCAL_SEARCH_OUTPUT_TOKENS = 384
        private const val LOCAL_SEARCH_OVERHEAD_TOKENS = 320
        private const val LOCAL_SEARCH_MAX_BATCHES = 3
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

package com.amresalehin.emregallery.ai

import android.content.ContentResolver
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import android.util.LruCache
import com.amresalehin.emregallery.data.MetadataNameNormalizer
import com.amresalehin.emregallery.data.NaturalLanguageKnownEntities
import com.amresalehin.emregallery.data.preferences.isLocalEndpoint
import com.amresalehin.emregallery.data.PhotoMapLocationCache
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceRecognitionSettings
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
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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

internal data class AiPromptMediaMetadata(
    val fileName: String = "Not available",
    val localPath: String = "Not available",
    val dateTime: String = "Not available",
    val location: String? = null,
    val people: List<String> = emptyList()
)

data class AiSearchMatchResult(
    val matchingUris: List<String>,
    val summary: String
)

data class AiNaturalQueryTranslation(
    val structuredQuery: String,
    val visualQuery: String,
    val keywords: List<String>,
    val summary: String
) {
    val hasUsefulOutput: Boolean
        get() = structuredQuery.isNotBlank() || visualQuery.isNotBlank() || keywords.isNotEmpty()
}

data class AiKnowledgeAnswerResult(
    val answer: String,
    val matchingUris: List<String>
)

data class SynthesizedEvidenceInsight(
    val title: String,
    val body: String,
    val evidenceIndices: List<Int> = emptyList()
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
            suspendRunCatching {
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
        config: AiConfig
    ): Result<EndpointCapabilityReport> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                if (com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                    val model = com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.resolveModel(
                        config.baseUrl,
                        config.modelId
                    )
                    val runtimeReady = model.isOnnxFlorence2 ||
                        com.amresalehin.emregallery.ocr.vlm.LlamaCppBridge.isAvailable()
                    val visionSupported = model.supportsGeneralVision && runtimeReady
                    val visionDetail = when {
                        !model.supportsGeneralVision ->
                            "${model.shortName} is an OCR-only model and does not support general vision."
                        !runtimeReady ->
                            "On-device llama.cpp runtime is not bundled in this APK."
                        else ->
                            "On-device vision ready (${model.shortName})"
                    }
                    return@suspendRunCatching EndpointCapabilityReport(
                        protocolLabel = "On-device VLM",
                        text = CapabilityCheckResult(
                            supported = false,
                            latencyMs = 0L,
                            detail = "On-device VLM is vision-only (text-only features require a remote or Ollama endpoint)."
                        ),
                        vision = CapabilityCheckResult(
                            supported = visionSupported,
                            latencyMs = 0L,
                            detail = visionDetail
                        )
                    )
                }

                validateCredentials(config)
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
                    if (err is CancellationException) throw err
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
                    if (err is CancellationException) throw err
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
        config: AiConfig,
        relativePathHint: String? = null
    ): Result<AiMediaAnalysis> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            if (com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                return@suspendRunCatching com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.analyzeImage(
                    context = context,
                    mediaUri = mediaUri,
                    config = config
                )
            }
            val mediaMetadata = readMediaPromptMetadata(context.applicationContext, mediaUri)
            val prompt = buildAnalysisPrompt(
                template = config.analysisPromptTemplate,
                mediaMetadata = mediaMetadata,
                outputRequirements = config.analysisOutputRequirements
            )
            validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }
            val jpegBase64 = encodeImageToJpegBase64(context, mediaUri)
                ?: error("Could not decode image for AI analysis.")
            val adapter = selectAdapter(config.normalizedBaseUrl)
            val rawResponse = executePrompt(
                adapter = adapter,
                prompt = prompt,
                jpegBase64 = jpegBase64,
                config = config,
                expectJson = true
            )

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
            val trimmedQuestion = question.trim()
            require(trimmedQuestion.isNotEmpty()) { "Enter a question first." }
            if (com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                return@suspendRunCatching com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.askAboutImage(
                    context = context,
                    mediaUri = mediaUri,
                    question = trimmedQuestion,
                    config = config
                )
            }
            validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }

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

    suspend fun semanticSearch(
        query: String,
        analyses: List<AiMediaAnalysis>,
        config: AiConfig,
        context: Context? = null
    ): Result<AiSearchMatchResult> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            require(!com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.normalizedBaseUrl)) {
                "AI Semantic Search requires a remote or Ollama text LLM endpoint (on-device VLM is vision-only)."
            }
            validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }
            val trimmedQuery = query.trim()
            require(trimmedQuery.isNotEmpty()) { "Enter a search query." }
            if (analyses.isEmpty()) {
                return@suspendRunCatching AiSearchMatchResult(
                    matchingUris = emptyList(),
                    summary = "No AI-analyzed photos yet."
                )
            }

            val indexedItems = analyses.take(120)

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

    /**
     * Translates an open-ended or indirect natural language gallery query into
     * structured SearchQueryParser operators, a concise CLIP visual description,
     * and fallback keywords using the user's configured LLM provider.
     */
    suspend fun translateNaturalLanguageQuery(
        query: String,
        nowMillis: Long,
        knownEntities: NaturalLanguageKnownEntities,
        config: AiConfig
    ): Result<AiNaturalQueryTranslation> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            require(!com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.normalizedBaseUrl)) {
                "Natural-language query translation requires a remote or Ollama text LLM endpoint (on-device VLM is vision-only)."
            }
            validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }
            val trimmed = query.trim()
            require(trimmed.isNotEmpty()) { "Enter a search query." }

            val todayStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillis))
            val entitiesHash = hashKnownEntities(knownEntities)
            val cacheKey = "${config.modelId.trim()}|$todayStr|$entitiesHash|${trimmed.lowercase(Locale.ROOT)}"
            queryTranslationCache.get(cacheKey)?.let { return@suspendRunCatching it }
            val prompt = buildNaturalQueryTranslationPrompt(trimmed, todayStr, knownEntities)
            val raw = executePrompt(
                adapter = selectAdapter(config.normalizedBaseUrl),
                prompt = prompt,
                jpegBase64 = null,
                config = config,
                expectJson = true
            )
            val parsed = parseNaturalQueryTranslationJson(raw)
            if (parsed.hasUsefulOutput) {
                queryTranslationCache.put(cacheKey, parsed)
            }
            parsed
        }
    }

    private fun hashKnownEntities(entities: NaturalLanguageKnownEntities): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        fun feed(tag: String, items: Collection<String>, limit: Int) {
            digest.update(tag.toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
            for (item in items.take(limit)) {
                digest.update(item.toByteArray(Charsets.UTF_8))
                digest.update(31.toByte())
            }
            digest.update(30.toByte())
        }
        feed("people", entities.peopleNames, 40)
        feed("places", entities.placeNames, 40)
        feed("albums", entities.albumNames, 30)
        feed("folders", entities.folderNames, 30)
        feed("tags", entities.tagNames, 40)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun buildNaturalQueryTranslationPrompt(
        query: String,
        todayIsoDate: String,
        entities: NaturalLanguageKnownEntities
    ): String {
        val people = entities.peopleNames.take(40).joinToString(", ")
        val places = entities.placeNames.take(40).joinToString(", ")
        val albums = entities.albumNames.take(30).joinToString(", ")
        val folders = entities.folderNames.take(30).joinToString(", ")
        val tags = entities.tagNames.take(40).joinToString(", ")
        return """
            You translate natural-language photo gallery queries into structured search operators and visual search terms.
            Today's date is $todayIsoDate.
            Supported operators: type:(photo|video|gif|screenshot), year:YYYY or YYYY..YYYY, month:jan..dec, date:today|yesterday|lastweek|lastmonth|YYYY-MM-DD, before:YYYY-MM, after:YYYY-MM, season:spring|summer|monsoon|autumn|winter, time:morning|afternoon|evening|night|goldenhour, day:mon..sun|weekend|weekday, person:"Name", place:"Name", album:"Name", folder:"Name", tag:"Name", is:favorite|selfie|solo|couple|group|edited|hdr|raw, has:face|text|gps|ai, duration:>1m|<30s|short|long, size:>5mb|large|small, orientation:portrait|landscape|square|panorama, resolution:4k|hd, source:whatsapp|camera|downloads|instagram, sort:newest|oldest|largest|longest, limit:N. Prefix with - to negate.
            Known library entities (use exact spelling only when relevant):
            - People: ${people.ifBlank { "(none)" }}
            - Places: ${places.ifBlank { "(none)" }}
            - Albums: ${albums.ifBlank { "(none)" }}
            - Folders: ${folders.ifBlank { "(none)" }}
            - Tags: ${tags.ifBlank { "(none)" }}
            Return ONLY valid JSON with this exact schema:
            {
              "structured_query": "only valid operator clauses separated by spaces, or empty string",
              "visual_query": "short concrete visual scene description for CLIP image search, or empty string",
              "keywords": ["concise", "search", "keywords"],
              "summary": "short 3-8 word summary of the interpreted intent"
            }
            User query: "$query"
        """.trimIndent()
    }

    internal fun parseNaturalQueryTranslationJson(rawText: String): AiNaturalQueryTranslation {
        val obj = extractJsonObject(rawText)
        val structured = obj.optString("structured_query", "").trim()
        val visual = obj.optString("visual_query", "").trim()
        val kwArr = obj.optJSONArray("keywords") ?: JSONArray()
        val keywords = buildList {
            for (i in 0 until kwArr.length()) {
                val tok = kwArr.optString(i, "").trim()
                if (tok.length >= 2) add(tok)
            }
        }.distinct().take(8)
        val summary = obj.optString("summary", "").trim()
        return AiNaturalQueryTranslation(
            structuredQuery = structured,
            visualQuery = visual,
            keywords = keywords,
            summary = summary
        )
    }

    /**
     * NotebookLM-style grounded Q&A over top-K retrieved MediaKnowledgeDocuments.
     * Only the compact retrieved knowledge excerpts (never raw images or the full
     * MediaStore) are sent to the configured LLM, returning a grounded answer and
     * re-ranked matching URIs.
     */
    suspend fun answerFromMediaKnowledge(
        query: String,
        retrievedDocuments: List<Pair<String, String>>,
        config: AiConfig,
        totalMatchingCount: Int = retrievedDocuments.size,
        graphContext: String = ""
    ): Result<AiKnowledgeAnswerResult> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            require(!com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.normalizedBaseUrl)) {
                "Media Knowledge Q&A requires a remote or Ollama text LLM endpoint (on-device VLM is vision-only)."
            }
            validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }
            val trimmed = query.trim()
            require(trimmed.isNotEmpty()) { "Enter a search query." }
            if (retrievedDocuments.isEmpty()) {
                return@suspendRunCatching AiKnowledgeAnswerResult("", emptyList())
            }

            val docs = retrievedDocuments.take(24)
            val sourcesJson = JSONArray()
            docs.forEachIndexed { idx, (_, docText) ->
                sourcesJson.put(
                    JSONObject().apply {
                        put("i", idx)
                        put("source", docText.take(1500))
                    }
                )
            }
            val graphSection = if (graphContext.isNotBlank()) {
                "\nInterconnected evolving knowledge graph context (chapters, recurring connections, personal notes):\n${graphContext.take(1600)}\n"
            } else {
                ""
            }
            val prompt = """
                You are a grounded personal media knowledge assistant (like NotebookLM for a photo/video library).
                Answer the user's question using ONLY the retrieved media sources and evolving knowledge graph context below (media indexed by "i"). Never invent facts not present in the sources.
                Total library items matching the search before top-24 selection: $totalMatchingCount.
                Return ONLY valid JSON with this exact schema:
                {
                  "answer": "Concise 1-4 sentence grounded answer based strictly on the retrieved sources and graph context.",
                  "matched_indices": [0, 2]
                }
                User question: "$trimmed"$graphSection
                Retrieved media sources:
                $sourcesJson
            """.trimIndent()
            val raw = executePrompt(
                adapter = selectAdapter(config.normalizedBaseUrl),
                prompt = prompt,
                jpegBase64 = null,
                config = config,
                expectJson = true
            )
            parseKnowledgeAnswerJson(raw, docs.map { it.first })
        }
    }

    internal fun parseKnowledgeAnswerJson(
        rawText: String,
        indexedUris: List<String>
    ): AiKnowledgeAnswerResult {
        val obj = extractJsonObject(rawText)
        val answer = obj.optString("answer", "").trim()
        val arr = obj.optJSONArray("matched_indices") ?: JSONArray()
        val uris = mutableListOf<String>()
        for (k in 0 until arr.length()) {
            val idx = arr.optInt(k, -1)
            if (idx in indexedUris.indices) {
                val uri = indexedUris[idx]
                if (uri !in uris) uris.add(uri)
            }
        }
        return AiKnowledgeAnswerResult(answer = answer, matchingUris = uris)
    }

    /**
     * Synthesizes high-level evolving personal insights from a compact digest of the user's
     * knowledge graph (top active concepts, episodes, people, places, and co-occurrence edges).
     */
    suspend fun synthesizeEvolvingKnowledgeInsights(
        graphDigest: String,
        config: AiConfig
    ): Result<List<Pair<String, String>>> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            require(!com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                "AI Insight Synthesis requires a remote or Ollama text LLM endpoint (on-device VLM is vision-only)."
            }
            validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }
            val prompt = """
                You are an intelligent personal knowledge synthesizer analyzing a user's evolving personal memory graph.
                Based strictly on the interconnected nodes and relationships below, distill 3 to 4 concise, insightful, human-like observations about recurring themes, evolving interests, life chapters, or meaningful connections. Never invent facts not present in the graph digest.
                Return ONLY valid JSON with this exact schema:
                {
                  "insights": [
                    { "title": "Short 3-6 word headline", "body": "1-2 grounded sentences explaining the connection or evolution." }
                  ]
                }
                Knowledge graph digest:
                ${graphDigest.take(3200)}
            """.trimIndent()
            val raw = executePrompt(
                adapter = selectAdapter(config.normalizedBaseUrl),
                prompt = prompt,
                jpegBase64 = null,
                config = config,
                expectJson = true
            )
            parseSynthesizedInsightsJson(raw)
        }
    }

    internal fun parseSynthesizedInsightsJson(rawText: String): List<Pair<String, String>> {
        val obj = extractJsonObject(rawText)
        val arr = obj.optJSONArray("insights") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("title", "").trim()
                val body = item.optString("body", "").trim()
                if (title.isNotEmpty() && body.isNotEmpty()) {
                    add(title to body)
                }
            }
        }.take(5)
    }

    /**
     * Runs joint multimodal knowledge extraction (image + layout-preserved OCR + metadata)
     * returning raw structured JSON.
     */
    suspend fun extractMultimodalKnowledge(
        context: Context,
        mediaUri: String,
        isVideo: Boolean,
        prompt: String,
        config: AiConfig
    ): Result<String> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            if (com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                require(!isVideo) { "On-device VLM extraction supports image items only." }
                return@suspendRunCatching com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.extractMultimodalKnowledge(
                    context = context,
                    mediaUri = mediaUri,
                    prompt = prompt,
                    config = config
                )
            }
            validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }
            val jpegBase64 = if (isVideo) {
                null
            } else {
                encodeImageToJpegBase64(context, mediaUri)
                    ?: error("Could not decode image for multimodal knowledge extraction.")
            }
            val adapter = selectAdapter(config.normalizedBaseUrl)
            executePrompt(
                adapter = adapter,
                prompt = prompt,
                jpegBase64 = jpegBase64,
                config = config,
                expectJson = true
            )
        }
    }

    /**
     * Evidence-grounded longitudinal insight synthesis over indexed claims and verbatim evidence snippets.
     * Requires the model to cite exact `evidence_indices` so every insight is programmatically verifiable.
     */
    suspend fun synthesizeGroundedKnowledgeInsights(
        evidenceBrief: String,
        config: AiConfig
    ): Result<List<SynthesizedEvidenceInsight>> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(config.enabled) { "AI features are currently paused." }
            require(!com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                "AI Insight Synthesis requires a remote or Ollama text LLM endpoint (on-device VLM is vision-only)."
            }
            validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }
            val prompt = """
                You are an evidence-grounded personal knowledge synthesizer.
                Analyze ONLY the indexed factual claims, verbatim evidence quotes [E0], [E1], ..., and graph connections below.
                Distill 3 to 4 high-signal, non-obvious observations about recurring themes, factual patterns, study/work topics, or evolving connections.
                Every insight MUST cite the exact integer evidence indices that support it. Never invent facts not present in the evidence.
                Return ONLY valid JSON with this exact schema:
                {
                  "insights": [
                    {
                      "title": "Short 3-6 word headline",
                      "body": "1-2 grounded sentences citing concrete facts from the evidence.",
                      "evidence_indices": [0, 3]
                    }
                  ]
                }
                Grounded knowledge & evidence brief:
                ${evidenceBrief.take(4500)}
            """.trimIndent()
            val raw = executePrompt(
                adapter = selectAdapter(config.normalizedBaseUrl),
                prompt = prompt,
                jpegBase64 = null,
                config = config,
                expectJson = true
            )
            parseGroundedInsightsJson(raw)
        }
    }

    internal fun parseGroundedInsightsJson(rawText: String): List<SynthesizedEvidenceInsight> {
        val obj = extractJsonObject(rawText)
        val arr = obj.optJSONArray("insights") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("title", "").trim()
                val body = item.optString("body", "").trim()
                if (title.isEmpty() || body.isEmpty()) continue
                val idxArr = item.optJSONArray("evidence_indices") ?: JSONArray()
                val indices = buildList {
                    for (j in 0 until idxArr.length()) {
                        val v = idxArr.optInt(j, -1)
                        if (v >= 0 && v !in this) add(v)
                    }
                }
                add(SynthesizedEvidenceInsight(title = title, body = body, evidenceIndices = indices))
            }
        }.take(5)
    }

    private fun validateCredentials(config: AiConfig) {
        require(config.normalizedBaseUrl.isNotBlank()) { "Base URL is required." }
        require(
            config.apiKey.isNotBlank() ||
                isOllamaEndpoint(config.baseUrl) ||
                com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)
        ) {
            "API key is required unless this is an Ollama or on-device endpoint."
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
            val v1betaModelsIdx = base.indexOf("/v1beta/models/", ignoreCase = true)
            val v1ModelsIdx = base.indexOf("/v1/models/", ignoreCase = true)
            val url = when {
                base.endsWith(":generateContent", ignoreCase = true) -> base
                v1betaModelsIdx >= 0 -> "${base.substring(0, v1betaModelsIdx + "/v1beta/models".length)}/$model:generateContent"
                v1ModelsIdx >= 0 -> "${base.substring(0, v1ModelsIdx + "/v1/models".length)}/$model:generateContent"
                base.endsWith("/models", ignoreCase = true) -> "$base/$model:generateContent"
                base.endsWith("/v1beta", ignoreCase = true) || base.endsWith("/v1", ignoreCase = true) ->
                    "$base/models/$model:generateContent"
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
                    .header("x-goog-api-key", config.apiKey.trim())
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
                .header("x-api-key", config.apiKey.trim())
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

    internal fun buildAnalysisPrompt(
        template: String,
        mediaMetadata: AiPromptMediaMetadata = AiPromptMediaMetadata(),
        outputRequirements: String = AiConfig.MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS
    ): String {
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
            append("\n\n")
            append(outputRequirements.trim())

            append("\n\nMedia metadata context (verified file and app metadata):\n")
            append("File Name - ").append(mediaMetadata.fileName.ifBlank { "Not available" }).append('\n')
            append("Local Path - ").append(mediaMetadata.localPath.ifBlank { "Not available" }).append('\n')
            append("Date and Time - ").append(mediaMetadata.dateTime.ifBlank { "Not available" }).append('\n')
            mediaMetadata.location?.takeIf { it.isNotBlank() }?.let {
                append("Location - ").append(it).append('\n')
            }
            val namedPeople = mediaMetadata.people
                .map(String::trim)
                .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                .distinct()
            if (namedPeople.isNotEmpty()) {
                append("People - ").append(namedPeople.joinToString(", ")).append('\n')
            }
            append("Use this metadata only as factual context. Do not invent absent values, infer a location without GPS metadata, or identify people from the image unless their names are supplied in the People section.")
        }
    }

    private fun readMediaPromptMetadata(context: Context, mediaUri: String): AiPromptMediaMetadata {
        val uri = runCatching { Uri.parse(mediaUri) }.getOrNull()
            ?: return AiPromptMediaMetadata()
        val localFile = if (uri.scheme == "file" || uri.scheme == null) {
            runCatching { File(uri.path ?: mediaUri) }.getOrNull()
        } else null

        var displayName: String? = null
        var relativePath: String? = null
        var absolutePath: String? = localFile?.absolutePath
        var dateTakenMillis = 0L
        var dateAddedSeconds = 0L
        var dateModifiedSeconds = 0L
        var mimeType: String? = null

        if (uri.scheme == "content") {
            runCatching {
                val projection = buildList {
                    add(MediaStore.MediaColumns.DISPLAY_NAME)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        add(MediaStore.MediaColumns.RELATIVE_PATH)
                    }
                    add(MediaStore.MediaColumns.DATA)
                    add(MediaStore.Images.ImageColumns.DATE_TAKEN)
                    add(MediaStore.MediaColumns.DATE_ADDED)
                    add(MediaStore.MediaColumns.DATE_MODIFIED)
                    add(MediaStore.MediaColumns.MIME_TYPE)
                }.toTypedArray()
                context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        fun stringValue(column: String): String? {
                            val index = cursor.getColumnIndex(column)
                            return if (index >= 0 && !cursor.isNull(index)) cursor.getString(index) else null
                        }
                        fun longValue(column: String): Long {
                            val index = cursor.getColumnIndex(column)
                            return if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else 0L
                        }
                        displayName = stringValue(MediaStore.MediaColumns.DISPLAY_NAME)
                        relativePath = stringValue(MediaStore.MediaColumns.RELATIVE_PATH)
                        absolutePath = stringValue(MediaStore.MediaColumns.DATA)?.takeIf { it.isNotBlank() }
                        dateTakenMillis = longValue(MediaStore.Images.ImageColumns.DATE_TAKEN)
                        dateAddedSeconds = longValue(MediaStore.MediaColumns.DATE_ADDED)
                        dateModifiedSeconds = longValue(MediaStore.MediaColumns.DATE_MODIFIED)
                        mimeType = stringValue(MediaStore.MediaColumns.MIME_TYPE)
                    }
                }
            }
        }

        val fileName = displayName?.takeIf { it.isNotBlank() }
            ?: localFile?.name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "Not available"
        val localPath = absolutePath?.takeIf { it.isNotBlank() }
            ?: relativePath?.takeIf { it.isNotBlank() }?.trimEnd('/')?.let { "$it/$fileName" }
            ?: "Not available"

        val exifDateTime = readExifDateTime(context, uri)
        val fileModifiedMillis = localFile?.lastModified()?.takeIf { it > 0L } ?: 0L
        val (timestamp, timestampSource) = when {
            dateTakenMillis > 0L -> dateTakenMillis to "capture time"
            exifDateTime != null -> exifDateTime to "EXIF DateTimeOriginal"
            fileModifiedMillis > 0L -> fileModifiedMillis to "file modified time"
            dateModifiedSeconds > 0L -> dateModifiedSeconds * 1000L to "file modified time"
            dateAddedSeconds > 0L -> dateAddedSeconds * 1000L to "MediaStore added time"
            else -> 0L to ""
        }
        val dateTime = if (timestamp > 0L) {
            "${formatPromptDateTime(timestamp)} ($timestampSource)"
        } else {
            "Not available"
        }

        val location = runCatching {
            val point = PhotoMapLocationCache.extractLocation(
                context = context,
                uriString = mediaUri,
                isVideo = mimeType?.startsWith("video/", ignoreCase = true) == true
            ) ?: return@runCatching null
            if (!point.latitude.isFinite() || !point.longitude.isFinite() ||
                point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0 ||
                (point.latitude == 0.0 && point.longitude == 0.0)
            ) {
                null
            } else {
                String.format(Locale.US, "%.6f, %.6f", point.latitude, point.longitude)
            }
        }.getOrNull()

        val namedPeople = runCatching {
            FaceClusterStore.getInstance(context).namedPeopleForMedia(
                mediaUri = mediaUri,
                engineId = FaceRecognitionSettings.getActiveEngine(context)
            )
        }.getOrDefault(emptyList())

        return AiPromptMediaMetadata(
            fileName = fileName,
            localPath = localPath,
            dateTime = dateTime,
            location = location,
            people = namedPeople
        )
    }

    private fun readExifDateTime(context: Context, uri: Uri): Long? {
        val targetUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "content") {
            runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
        } else {
            uri
        }
        val rawDate = runCatching {
            context.contentResolver.openInputStream(targetUri)?.use { stream ->
                val exif = ExifInterface(stream)
                exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            }
        }.getOrNull() ?: return null
        val parser = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
            isLenient = false
        }
        return runCatching { parser.parse(rawDate)?.time }.getOrNull()
    }

    private fun formatPromptDateTime(timestampMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.getDefault()).format(Date(timestampMillis))

    internal fun parseAnalysisJson(
        mediaUri: String,
        rawText: String,
        modelUsed: String
    ): AiMediaAnalysis = Companion.parseAnalysisJson(mediaUri, rawText, modelUsed)

    internal fun extractJsonObject(rawText: String): JSONObject = Companion.extractJsonObject(rawText)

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
        val localFile = if (uri.scheme == null || uri.scheme == ContentResolver.SCHEME_FILE) {
            (uri.path ?: uriString).takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        } else {
            null
        }
        fun openImageStream(): InputStream? =
            if (localFile != null) FileInputStream(localFile) else context.contentResolver.openInputStream(uri)

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openImageStream()?.use { input ->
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
        val decoded = openImageStream()?.use { input ->
            BitmapFactory.decodeStream(input, null, decodeOpts)
        } ?: return null

        val orientation = runCatching {
            openImageStream()?.use { input ->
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
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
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
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val queryTranslationCache = object : LruCache<String, AiNaturalQueryTranslation>(32) {}

        val shared: CustomAiClient by lazy { CustomAiClient() }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()

        internal fun parseAnalysisJson(
            mediaUri: String,
            rawText: String,
            modelUsed: String
        ): AiMediaAnalysis {
            val parsedObj = runCatching { extractJsonObject(rawText) }.getOrNull()
            if (parsedObj != null) {
                val rawTitle = parsedObj.optString("title", "").trim()
                val description = parsedObj.optString("description", "").trim()
                val collections = parseCollectionNames(parsedObj)
                val tags = parseTagNames(parsedObj)
                if (rawTitle.isBlank() && description.isBlank() && tags.isEmpty() && collections.isEmpty()) {
                    throw IllegalArgumentException("Model returned an empty analysis payload.")
                }
                val title = rawTitle.ifBlank { "Analyzed Image" }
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

            // Fallback for providers that reply in plain text or truncated JSON.
            val cleaned = stripThinkingBlocksStatic(rawText)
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

        private fun parseTagNames(obj: JSONObject): List<String> {
            val rawTags = obj.opt("tags") ?: obj.opt("tag")
            val candidates = when (rawTags) {
                is JSONArray -> buildList {
                    for (index in 0 until rawTags.length()) {
                        add(rawTags.optString(index, ""))
                    }
                }
                is String -> rawTags.split(',', ';', '\n')
                else -> emptyList()
            }
            return MetadataNameNormalizer.normalizeTags(candidates)
        }

        private fun parseCollectionNames(obj: JSONObject): List<String> {
            val rawCollections = obj.opt("collections")
                ?: obj.opt("collection")
                ?: obj.opt("albums")
                ?: obj.opt("album")
                ?: obj.opt("suggested_collections")
                ?: obj.opt("suggested_collection")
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
            val withoutThinking = stripThinkingBlocksStatic(rawText)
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
                // Some models return token-limited JSON. Salvage complete leading fields
                // instead of discarding an otherwise useful analysis.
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

        private fun stripThinkingBlocksStatic(raw: String): String {
            val withoutClosedThink = raw.replace(
                Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE),
                ""
            )
            val closingTag = "</think>"
            val lastCloseIdx = withoutClosedThink.lastIndexOf(closingTag, ignoreCase = true)
            val withoutStrayClose = if (lastCloseIdx >= 0) {
                withoutClosedThink.substring(lastCloseIdx + closingTag.length)
            } else {
                withoutClosedThink
            }
            return withoutStrayClose.replace(
                Regex("""<think>[\s\S]*$""", RegexOption.IGNORE_CASE),
                ""
            )
        }
    }
}

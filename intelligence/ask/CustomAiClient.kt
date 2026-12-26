package com.amresalehin.emregallery.intelligence.ask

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
import com.amresalehin.emregallery.core.catalog.MetadataNameNormalizer
import com.amresalehin.emregallery.core.preferences.isLocalEndpoint
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.core.preferences.AiConfig
import com.amresalehin.emregallery.core.preferences.isOllamaEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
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

data class AiToolDefinition(
    val name: String,
    val description: String,
    val parametersSchema: JSONObject
)

data class AiToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class AiTokenUsage(
    val promptTokens: Int,
    val completionTokens: Int
) {
    val totalTokens: Int get() = promptTokens + completionTokens
}

data class AiStreamTurnResult(
    val text: String,
    val toolCalls: List<AiToolCall> = emptyList(),
    val usage: AiTokenUsage? = null
)

data class AiChatMessage(
    val role: String,
    val content: String,
    val images: List<Pair<String, String>> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val toolCalls: List<AiToolCall> = emptyList()
)

private fun JSONObject.optNonNullString(key: String): String? {
    if (isNull(key)) return null
    return optString(key).takeIf { it.isNotEmpty() }
}

internal data class AiPromptMediaMetadata(
    val fileName: String = "Not available",
    val localPath: String = "Not available",
    val dateTime: String = "Not available",
    val location: String? = null,
    val people: List<String> = emptyList()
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
                applyCustomHeaders(requestBuilder, config.customHeadersJson)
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
                if (com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                    val model = com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.resolveModel(
                        config.baseUrl,
                        config.modelId
                    )
                    val runtimeReady = model.isOnnxFlorence2 ||
                        com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaCppBridge.isAvailable()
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
                val adapter = selectAdapter(config.normalizedBaseUrl, config.protocolOverride)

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
            if (com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                return@suspendRunCatching com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.analyzeImage(
                    context = context,
                    mediaUri = mediaUri,
                    config = config
                )
            }
            val mediaMetadata = if (config.includeMetadataContext) {
                readMediaPromptMetadata(
                    context = context.applicationContext,
                    mediaUri = mediaUri,
                    includeLocation = config.includeLocationInPrompt,
                    includePeople = config.includePeopleInPrompt
                )
            } else {
                AiPromptMediaMetadata()
            }
            val prompt = buildAnalysisPrompt(
                template = config.analysisPromptTemplate,
                mediaMetadata = mediaMetadata,
                outputRequirements = config.analysisOutputRequirements,
                includeMetadataContext = config.includeMetadataContext,
                includeFileName = config.includeFileNameInPrompt,
                includeLocalPath = config.includeLocalPathInPrompt,
                includeDateTime = config.includeDateTimeInPrompt,
                includeLocation = config.includeLocationInPrompt,
                includePeople = config.includePeopleInPrompt,
                finalPromptOverride = config.analysisFinalPromptOverride
            )
            validateCredentials(config)
            if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
                error("Strict local-only mode is enabled.")
            }
            val jpegBase64 = encodeImageToJpegBase64(
                context = context,
                uriString = mediaUri,
                maxDimension = config.analysisImageMaxDimension,
                jpegQuality = config.analysisImageJpegQuality
            )
                ?: error("Could not decode image for AI analysis.")
            val adapter = selectAdapter(config.normalizedBaseUrl, config.protocolOverride)
            val rawResponse = executePrompt(
                adapter = adapter,
                prompt = prompt,
                jpegBase64 = jpegBase64,
                config = config,
                expectJson = true,
                systemPrompt = config.analysisSystemPrompt.trim().ifBlank { null }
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
            if (com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                return@suspendRunCatching com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.askAboutImage(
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
                    append(config.customPromptInstructions)
                    append("\n")
                }
                append("\nQuestion: ")
                append(trimmedQuestion)
            }

            val jpegBase64 = encodeImageToJpegBase64(
                context = context,
                uriString = mediaUri,
                maxDimension = config.analysisImageMaxDimension,
                jpegQuality = config.analysisImageJpegQuality
            )
                ?: error("Could not decode image.")
            val adapter = selectAdapter(config.normalizedBaseUrl, config.protocolOverride)
            executePrompt(
                adapter = adapter,
                prompt = prompt,
                jpegBase64 = jpegBase64,
                config = config,
                expectJson = false
            ).trim()
        }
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
            if (com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                require(!isVideo) { "On-device VLM extraction supports image items only." }
                return@suspendRunCatching com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.extractMultimodalKnowledge(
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
            val adapter = selectAdapter(config.normalizedBaseUrl, config.protocolOverride)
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
     * True multi-turn streaming LLM chat completion across OpenAI-compatible/Ollama,
     * Gemini native (:streamGenerateContent?alt=sse), and Anthropic native (/v1/messages).
     * Emits text deltas live via [onDelta] and cancels the underlying HTTP call immediately
     * if the calling coroutine is cancelled.
     */
    suspend fun streamChat(
        config: AiConfig,
        messages: List<AiChatMessage>,
        systemPrompt: String? = null,
        temperature: Double = 0.6,
        maxTokens: Int = 16384,
        onDelta: suspend (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(!com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                "On-device vision sentinel endpoint cannot be used for remote chat."
            }
            validateCredentials(config)
            val cleanMessages = messages.filter { it.content.isNotBlank() }
            require(cleanMessages.isNotEmpty()) { "At least one chat message is required." }

            val adapterKind = selectAdapter(config.normalizedBaseUrl, config.protocolOverride).kind
            val sys = systemPrompt?.trim()?.takeIf { it.isNotEmpty() }

            when (adapterKind) {
                ProtocolAdapterKind.GEMINI_NATIVE -> streamGeminiNativeChat(
                    config = config,
                    messages = cleanMessages,
                    systemPrompt = sys,
                    temperature = temperature,
                    maxTokens = maxTokens,
                    onDelta = onDelta
                )
                ProtocolAdapterKind.ANTHROPIC_NATIVE -> streamAnthropicNativeChat(
                    config = config,
                    messages = cleanMessages,
                    systemPrompt = sys,
                    temperature = temperature,
                    maxTokens = maxTokens,
                    onDelta = onDelta
                )
                ProtocolAdapterKind.OPENAI_COMPATIBLE -> streamOpenAiCompatibleChat(
                    config = config,
                    messages = cleanMessages,
                    systemPrompt = sys,
                    temperature = temperature,
                    maxTokens = maxTokens,
                    onDelta = onDelta
                )
            }
        }
    }

    /**
     * Native tool-calling streaming chat across OpenAI-compatible (DeepSeek, OpenAI, Qwen,
     * OpenRouter, Ollama), Gemini Native, and Anthropic Native protocols.
     *
     * Streams assistant prose live while accumulating out-of-band structured `tool_calls`
     * and provider token usage (`promptTokens` / `completionTokens`).
     */
    suspend fun streamChatWithTools(
        config: AiConfig,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>,
        systemPrompt: String? = null,
        temperature: Double = 0.6,
        maxTokens: Int = 16384,
        onDelta: suspend (String) -> Unit
    ): Result<AiStreamTurnResult> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(!com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                "On-device vision sentinel endpoint cannot be used for remote chat."
            }
            validateCredentials(config)
            val cleanMessages = messages.filter {
                it.content.isNotBlank() || it.images.isNotEmpty() || it.toolCalls.isNotEmpty()
            }
            require(cleanMessages.isNotEmpty()) { "At least one chat message is required." }

            val adapterKind = selectAdapter(config.normalizedBaseUrl, config.protocolOverride).kind
            val sys = systemPrompt?.trim()?.takeIf { it.isNotEmpty() }

            when (adapterKind) {
                ProtocolAdapterKind.GEMINI_NATIVE -> streamGeminiNativeChatWithTools(
                    config = config,
                    messages = cleanMessages,
                    tools = tools,
                    systemPrompt = sys,
                    temperature = temperature,
                    maxTokens = maxTokens,
                    onDelta = onDelta
                )
                ProtocolAdapterKind.ANTHROPIC_NATIVE -> streamAnthropicNativeChatWithTools(
                    config = config,
                    messages = cleanMessages,
                    tools = tools,
                    systemPrompt = sys,
                    temperature = temperature,
                    maxTokens = maxTokens,
                    onDelta = onDelta
                )
                ProtocolAdapterKind.OPENAI_COMPATIBLE -> streamOpenAiCompatibleChatWithTools(
                    config = config,
                    messages = cleanMessages,
                    tools = tools,
                    systemPrompt = sys,
                    temperature = temperature,
                    maxTokens = maxTokens,
                    onDelta = onDelta
                )
            }
        }
    }

    private suspend fun streamOpenAiCompatibleChatWithTools(
        config: AiConfig,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>,
        systemPrompt: String?,
        temperature: Double,
        maxTokens: Int,
        onDelta: suspend (String) -> Unit
    ): AiStreamTurnResult {
        val base = config.normalizedBaseUrl
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"

        val msgArray = JSONArray().apply {
            if (systemPrompt != null) {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", systemPrompt)
                })
            }
            messages.forEach { msg ->
                put(JSONObject().apply {
                    put("role", msg.role)
                    if (msg.role == "tool" && !msg.toolCallId.isNullOrBlank()) {
                        put("tool_call_id", msg.toolCallId)
                        if (!msg.toolName.isNullOrBlank()) put("name", msg.toolName)
                        put("content", msg.content)
                    } else if (msg.role == "assistant" && msg.toolCalls.isNotEmpty()) {
                        put("content", msg.content.ifBlank { JSONObject.NULL })
                        put("tool_calls", JSONArray().apply {
                            msg.toolCalls.forEach { tc ->
                                put(JSONObject().apply {
                                    put("id", tc.id)
                                    put("type", "function")
                                    put("function", JSONObject().apply {
                                        put("name", tc.name)
                                        put("arguments", tc.argumentsJson.ifBlank { "{}" })
                                    })
                                })
                            }
                        })
                    } else if (msg.images.isNotEmpty()) {
                        put("content", JSONArray().apply {
                            if (msg.content.isNotBlank()) {
                                put(JSONObject().apply {
                                    put("type", "text")
                                    put("text", msg.content)
                                })
                            }
                            msg.images.forEach { (mime, b64) ->
                                put(JSONObject().apply {
                                    put("type", "image_url")
                                    put("image_url", JSONObject().apply {
                                        put("url", "data:$mime;base64,$b64")
                                    })
                                })
                            }
                        })
                    } else {
                        put("content", msg.content)
                    }
                })
            }
        }

        val normalizedModel = config.modelId.trim().lowercase(Locale.US).substringAfterLast('/')
        val isOpenAiReasoningModel = Regex("^(o[1-9]|gpt-5)([-.]|$)").containsMatchIn(normalizedModel)
        val payload = JSONObject().apply {
            put("model", config.modelId)
            put("messages", msgArray)
            if (isOpenAiReasoningModel) {
                put("max_completion_tokens", maxTokens)
            } else {
                put("temperature", temperature)
                put("max_tokens", maxTokens)
            }
            if (tools.isNotEmpty()) {
                put("tools", JSONArray().apply {
                    tools.forEach { tool ->
                        put(JSONObject().apply {
                            put("type", "function")
                            put("function", JSONObject().apply {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("parameters", tool.parametersSchema)
                            })
                        })
                    }
                })
                put("tool_choice", "auto")
            }
            put("stream", true)
            if (!isOllamaEndpoint(config.baseUrl)) {
                put("stream_options", JSONObject().apply { put("include_usage", true) })
            }
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
        if (config.apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        applyCustomHeaders(requestBuilder, config.customHeadersJson)
        val request = requestBuilder
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = streamingHttpClient().newCall(request)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            if (it != null) call.cancel()
        }
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    val apiMsg = extractErrorMessage(errBody)
                    val retryAfter = if (response.code == 429) response.header("Retry-After")?.trim() else null
                    val suffix = if (!retryAfter.isNullOrBlank()) " (retry after ${retryAfter}s)" else ""
                    error((apiMsg ?: "AI endpoint error (${response.code})") + suffix)
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.US)
                val body = response.body ?: error("Empty response body from AI endpoint")

                if (contentType.contains("application/json") && !contentType.contains("ndjson")) {
                    val raw = body.string().trim()
                    val root = JSONObject(raw)
                    root.optJSONObject("error")?.let { errObj ->
                        error(errObj.optNonNullString("message") ?: "AI endpoint returned an error")
                    }
                    val msgObj = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                    val text = msgObj?.optNonNullString("content").orEmpty()
                    if (text.isNotEmpty()) onDelta(text)
                    val parsedCalls = parseOpenAiToolCallsArray(msgObj?.optJSONArray("tool_calls"))
                    val usage = parseOpenAiUsage(root.optJSONObject("usage"))
                    return@use AiStreamTurnResult(text = text.trim(), toolCalls = parsedCalls, usage = usage)
                }

                val acc = StringBuilder()
                val toolBuilders = linkedMapOf<Int, Triple<StringBuilder, StringBuilder, StringBuilder>>()
                var usage: AiTokenUsage? = null

                val reader = body.charStream().buffered()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith(":")) continue
                    val dataStr = when {
                        trimmed.startsWith("data:") -> trimmed.removePrefix("data:").trim()
                        trimmed.startsWith("{") -> trimmed
                        else -> continue
                    }
                    if (dataStr == "[DONE]") break
                    val obj = runCatching { JSONObject(dataStr) }.getOrNull() ?: continue
                    obj.optJSONObject("error")?.let { errObj ->
                        error(errObj.optString("message").ifBlank { "Streamed AI error" })
                    }
                    obj.optJSONObject("usage")?.let { u ->
                        parseOpenAiUsage(u)?.let { usage = it }
                    }
                    val choice = obj.optJSONArray("choices")?.optJSONObject(0)
                    val deltaObj = choice?.optJSONObject("delta")
                    val deltaText = deltaObj?.optNonNullString("content")
                        ?: obj.optJSONObject("message")?.optNonNullString("content")
                        ?: obj.optNonNullString("response")
                    if (deltaText != null) {
                        acc.append(deltaText)
                        onDelta(deltaText)
                    }
                    val deltaToolCalls = deltaObj?.optJSONArray("tool_calls")
                    if (deltaToolCalls != null) {
                        for (i in 0 until deltaToolCalls.length()) {
                            val tc = deltaToolCalls.optJSONObject(i) ?: continue
                            val idx = tc.optInt("index", i)
                            val entry = toolBuilders.getOrPut(idx) {
                                Triple(StringBuilder(), StringBuilder(), StringBuilder())
                            }
                            tc.optNonNullString("id")?.let { if (entry.first.isEmpty()) entry.first.append(it) }
                            val fn = tc.optJSONObject("function")
                            fn?.optNonNullString("name")?.let { entry.second.append(it) }
                            fn?.optNonNullString("arguments")?.let { entry.third.append(it) }
                        }
                    }
                }

                val finalizedCalls = toolBuilders.entries.sortedBy { it.key }.mapNotNull { (idx, triple) ->
                    val name = triple.second.toString().trim()
                    if (name.isEmpty()) return@mapNotNull null
                    val id = triple.first.toString().trim().ifEmpty { "call_$idx" }
                    val args = triple.third.toString().trim().ifEmpty { "{}" }
                    AiToolCall(id = id, name = name, argumentsJson = args)
                }
                val finalText = acc.toString().trim()
                if (finalText.isEmpty() && finalizedCalls.isEmpty()) {
                    error("Empty streamed response from AI endpoint")
                }
                AiStreamTurnResult(text = finalText, toolCalls = finalizedCalls, usage = usage)
            }
        } finally {
            cancelHandle.dispose()
        }
    }

    private suspend fun streamGeminiNativeChatWithTools(
        config: AiConfig,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>,
        systemPrompt: String?,
        temperature: Double,
        maxTokens: Int,
        onDelta: suspend (String) -> Unit
    ): AiStreamTurnResult {
        val base = config.normalizedBaseUrl.trimEnd('/')
        val modelPath = if (config.modelId.startsWith("models/")) config.modelId else "models/${config.modelId}"
        val sep = if (base.contains("?")) "&" else "?"
        val url = "$base/$modelPath:streamGenerateContent${sep}alt=sse"

        val contents = JSONArray().apply {
            messages.forEach { msg ->
                val geminiRole = when (msg.role) {
                    "assistant", "model" -> "model"
                    else -> "user"
                }
                val parts = JSONArray().apply {
                    if (msg.role == "tool" && !msg.toolName.isNullOrBlank()) {
                        put(JSONObject().apply {
                            put("functionResponse", JSONObject().apply {
                                put("name", msg.toolName)
                                put("response", JSONObject().apply { put("result", msg.content) })
                            })
                        })
                    } else if (msg.role == "assistant" && msg.toolCalls.isNotEmpty()) {
                        if (msg.content.isNotBlank()) put(JSONObject().apply { put("text", msg.content) })
                        msg.toolCalls.forEach { tc ->
                            put(JSONObject().apply {
                                put("functionCall", JSONObject().apply {
                                    put("name", tc.name)
                                    put("args", runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject()))
                                })
                            })
                        }
                    } else {
                        if (msg.content.isNotBlank()) put(JSONObject().apply { put("text", msg.content) })
                        msg.images.forEach { (mime, b64) ->
                            put(JSONObject().apply {
                                put("inline_data", JSONObject().apply {
                                    put("mime_type", mime)
                                    put("data", b64)
                                })
                            })
                        }
                    }
                }
                if (parts.length() > 0) {
                    put(JSONObject().apply {
                        put("role", geminiRole)
                        put("parts", parts)
                    })
                }
            }
        }

        val payload = JSONObject().apply {
            put("contents", contents)
            if (systemPrompt != null) {
                put("system_instruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().apply { put("text", systemPrompt) }))
                })
            }
            if (tools.isNotEmpty()) {
                put("tools", JSONArray().put(JSONObject().apply {
                    put("functionDeclarations", JSONArray().apply {
                        tools.forEach { tool ->
                            put(JSONObject().apply {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("parameters", tool.parametersSchema)
                            })
                        }
                    })
                }))
            }
            put("generationConfig", JSONObject().apply {
                put("temperature", temperature)
                put("maxOutputTokens", maxTokens)
            })
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
        if (config.apiKey.isNotBlank()) {
            requestBuilder.header("x-goog-api-key", config.apiKey.trim())
        }
        applyCustomHeaders(requestBuilder, config.customHeadersJson)
        val request = requestBuilder
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = streamingHttpClient().newCall(request)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            if (it != null) call.cancel()
        }
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    val apiMsg = extractErrorMessage(errBody)
                    error(apiMsg ?: "Gemini endpoint error (${response.code})")
                }
                val body = response.body ?: error("Empty response body from Gemini endpoint")
                val acc = StringBuilder()
                val calls = mutableListOf<AiToolCall>()
                var usage: AiTokenUsage? = null
                var callCounter = 0

                val reader = body.charStream().buffered()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith(":")) continue
                    val dataStr = if (trimmed.startsWith("data:")) trimmed.removePrefix("data:").trim() else trimmed
                    if (dataStr == "[DONE]") break
                    val root = runCatching { JSONObject(dataStr) }.getOrNull() ?: continue
                    root.optJSONObject("usageMetadata")?.let { um ->
                        val p = um.optInt("promptTokenCount", 0)
                        val c = um.optInt("candidatesTokenCount", 0)
                        if (p > 0 || c > 0) usage = AiTokenUsage(p, c)
                    }
                    val parts = root.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts") ?: continue
                    for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        val text = part.optNonNullString("text")
                        if (!text.isNullOrEmpty()) {
                            acc.append(text)
                            onDelta(text)
                        }
                        part.optJSONObject("functionCall")?.let { fc ->
                            val name = fc.optString("name", "").trim()
                            if (name.isNotEmpty()) {
                                val args = fc.optJSONObject("args")?.toString() ?: "{}"
                                calls.add(AiToolCall(id = "gemini_call_${callCounter++}", name = name, argumentsJson = args))
                            }
                        }
                    }
                }
                val finalText = acc.toString().trim()
                if (finalText.isEmpty() && calls.isEmpty()) error("Empty streamed response from Gemini endpoint")
                AiStreamTurnResult(text = finalText, toolCalls = calls, usage = usage)
            }
        } finally {
            cancelHandle.dispose()
        }
    }

    private suspend fun streamAnthropicNativeChatWithTools(
        config: AiConfig,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>,
        systemPrompt: String?,
        temperature: Double,
        maxTokens: Int,
        onDelta: suspend (String) -> Unit
    ): AiStreamTurnResult {
        val base = config.normalizedBaseUrl.trimEnd('/')
        val url = if (base.endsWith("/messages")) base else "$base/messages"

        val msgArray = JSONArray().apply {
            messages.forEach { msg ->
                val role = if (msg.role == "assistant") "assistant" else "user"
                val contentBlocks = JSONArray().apply {
                    if (msg.role == "tool" && !msg.toolCallId.isNullOrBlank()) {
                        put(JSONObject().apply {
                            put("type", "tool_result")
                            put("tool_use_id", msg.toolCallId)
                            put("content", msg.content)
                        })
                    } else if (msg.role == "assistant" && msg.toolCalls.isNotEmpty()) {
                        if (msg.content.isNotBlank()) {
                            put(JSONObject().apply {
                                put("type", "text")
                                put("text", msg.content)
                            })
                        }
                        msg.toolCalls.forEach { tc ->
                            put(JSONObject().apply {
                                put("type", "tool_use")
                                put("id", tc.id)
                                put("name", tc.name)
                                put("input", runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject()))
                            })
                        }
                    } else {
                        msg.images.forEach { (mime, b64) ->
                            put(JSONObject().apply {
                                put("type", "image")
                                put("source", JSONObject().apply {
                                    put("type", "base64")
                                    put("media_type", mime)
                                    put("data", b64)
                                })
                            })
                        }
                        if (msg.content.isNotBlank()) {
                            put(JSONObject().apply {
                                put("type", "text")
                                put("text", msg.content)
                            })
                        }
                    }
                }
                if (contentBlocks.length() > 0) {
                    put(JSONObject().apply {
                        put("role", role)
                        put("content", contentBlocks)
                    })
                }
            }
        }

        val payload = JSONObject().apply {
            put("model", config.modelId)
            put("max_tokens", maxTokens)
            put("temperature", temperature)
            if (systemPrompt != null) put("system", systemPrompt)
            put("messages", msgArray)
            if (tools.isNotEmpty()) {
                put("tools", JSONArray().apply {
                    tools.forEach { tool ->
                        put(JSONObject().apply {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("input_schema", tool.parametersSchema)
                        })
                    }
                })
            }
            put("stream", true)
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .header("anthropic-version", "2023-06-01")
        if (config.apiKey.isNotBlank()) {
            requestBuilder.header("x-api-key", config.apiKey.trim())
        }
        applyCustomHeaders(requestBuilder, config.customHeadersJson)
        val request = requestBuilder
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = streamingHttpClient().newCall(request)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            if (it != null) call.cancel()
        }
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    val apiMsg = extractErrorMessage(errBody)
                    error(apiMsg ?: "Anthropic endpoint error (${response.code})")
                }
                val body = response.body ?: error("Empty response body from Anthropic endpoint")
                val acc = StringBuilder()
                val toolBuilders = linkedMapOf<Int, Triple<String, String, StringBuilder>>()
                var inputTokens = 0
                var outputTokens = 0

                val reader = body.charStream().buffered()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("data:")) continue
                    val dataStr = trimmed.removePrefix("data:").trim()
                    if (dataStr == "[DONE]") break
                    val obj = runCatching { JSONObject(dataStr) }.getOrNull() ?: continue
                    when (obj.optString("type")) {
                        "message_start" -> {
                            inputTokens += obj.optJSONObject("message")?.optJSONObject("usage")?.optInt("input_tokens", 0) ?: 0
                        }
                        "message_delta" -> {
                            outputTokens += obj.optJSONObject("usage")?.optInt("output_tokens", 0) ?: 0
                        }
                        "content_block_start" -> {
                            val idx = obj.optInt("index", toolBuilders.size)
                            val block = obj.optJSONObject("content_block")
                            if (block?.optString("type") == "tool_use") {
                                val id = block.optString("id", "anthropic_call_$idx")
                                val name = block.optString("name", "")
                                toolBuilders[idx] = Triple(id, name, StringBuilder())
                            }
                        }
                        "content_block_delta" -> {
                            val idx = obj.optInt("index", -1)
                            val delta = obj.optJSONObject("delta") ?: continue
                            when (delta.optString("type")) {
                                "text_delta" -> {
                                    val txt = delta.optNonNullString("text")
                                    if (!txt.isNullOrEmpty()) {
                                        acc.append(txt)
                                        onDelta(txt)
                                    }
                                }
                                "input_json_delta" -> {
                                    val partial = delta.optNonNullString("partial_json").orEmpty()
                                    toolBuilders[idx]?.third?.append(partial)
                                }
                            }
                        }
                    }
                }
                val calls = toolBuilders.entries.sortedBy { it.key }.mapNotNull { (_, triple) ->
                    if (triple.second.isBlank()) return@mapNotNull null
                    AiToolCall(
                        id = triple.first,
                        name = triple.second,
                        argumentsJson = triple.third.toString().trim().ifEmpty { "{}" }
                    )
                }
                val usage = if (inputTokens > 0 || outputTokens > 0) AiTokenUsage(inputTokens, outputTokens) else null
                val finalText = acc.toString().trim()
                if (finalText.isEmpty() && calls.isEmpty()) error("Empty streamed response from Anthropic endpoint")
                AiStreamTurnResult(text = finalText, toolCalls = calls, usage = usage)
            }
        } finally {
            cancelHandle.dispose()
        }
    }

    private fun parseOpenAiToolCallsArray(arr: JSONArray?): List<AiToolCall> {
        if (arr == null) return emptyList()
        val out = ArrayList<AiToolCall>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val fn = obj.optJSONObject("function") ?: continue
            val name = fn.optString("name", "").trim()
            if (name.isEmpty()) continue
            val id = obj.optString("id", "call_$i").ifBlank { "call_$i" }
            val args = fn.optString("arguments", "{}").ifBlank { "{}" }
            out.add(AiToolCall(id = id, name = name, argumentsJson = args))
        }
        return out
    }

    private fun parseOpenAiUsage(obj: JSONObject?): AiTokenUsage? {
        if (obj == null) return null
        val prompt = obj.optInt("prompt_tokens", 0)
        val completion = obj.optInt("completion_tokens", 0)
        return if (prompt > 0 || completion > 0) AiTokenUsage(prompt, completion) else null
    }

    private fun streamingHttpClient(): OkHttpClient =
        httpClient.newBuilder()
            .readTimeout(300, TimeUnit.SECONDS)
            .build()

    private suspend fun streamOpenAiCompatibleChat(
        config: AiConfig,
        messages: List<AiChatMessage>,
        systemPrompt: String?,
        temperature: Double,
        maxTokens: Int,
        onDelta: suspend (String) -> Unit
    ): String {
        val base = config.normalizedBaseUrl
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"

        val msgArray = JSONArray().apply {
            if (systemPrompt != null) {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", systemPrompt)
                })
            }
            messages.forEach { msg ->
                put(JSONObject().apply {
                    put("role", msg.role)
                    if (msg.images.isNotEmpty()) {
                        put("content", JSONArray().apply {
                            if (msg.content.isNotBlank()) {
                                put(JSONObject().apply {
                                    put("type", "text")
                                    put("text", msg.content)
                                })
                            }
                            msg.images.forEach { (mime, b64) ->
                                put(JSONObject().apply {
                                    put("type", "image_url")
                                    put("image_url", JSONObject().apply {
                                        put("url", "data:$mime;base64,$b64")
                                    })
                                })
                            }
                        })
                    } else {
                        put("content", msg.content)
                    }
                })
            }
        }

        val normalizedModel = config.modelId.trim().lowercase(Locale.US).substringAfterLast('/')
        val isOpenAiReasoningModel = Regex("^(o[1-9]|gpt-5)([-.]|$)").containsMatchIn(normalizedModel)
        val payload = JSONObject().apply {
            put("model", config.modelId)
            put("messages", msgArray)
            if (isOpenAiReasoningModel) {
                put("max_completion_tokens", maxTokens)
            } else {
                put("temperature", temperature)
                put("max_tokens", maxTokens)
            }
            put("stream", true)
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
        if (config.apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        applyCustomHeaders(requestBuilder, config.customHeadersJson)
        val request = requestBuilder
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = streamingHttpClient().newCall(request)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            if (it != null) call.cancel()
        }
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    val apiMsg = extractErrorMessage(errBody)
                    val retryAfter = if (response.code == 429) response.header("Retry-After")?.trim() else null
                    val suffix = if (!retryAfter.isNullOrBlank()) " (retry after ${retryAfter}s)" else ""
                    error((apiMsg ?: "AI endpoint error (${response.code})") + suffix)
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.US)
                val body = response.body ?: error("Empty response body from AI endpoint")

                if (contentType.contains("application/json") && !contentType.contains("ndjson")) {
                    val raw = body.string().trim()
                    if (raw.contains("\n{")) {
                        // Proxy served Ollama NDJSON with application/json Content-Type
                        val ndAcc = StringBuilder()
                        raw.lineSequence().forEach { ln ->
                            val t = ln.trim()
                            if (t.startsWith("{")) {
                                val obj = runCatching { JSONObject(t) }.getOrNull()
                                val delta = obj?.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")?.optNonNullString("content")
                                    ?: obj?.optJSONObject("message")?.optNonNullString("content")
                                    ?: obj?.optNonNullString("response")
                                if (delta != null) {
                                    ndAcc.append(delta)
                                    onDelta(delta)
                                }
                            }
                        }
                        return@use ndAcc.toString().trim()
                    }
                    val root = JSONObject(raw)
                    root.optJSONObject("error")?.let { errObj ->
                        error(errObj.optNonNullString("message") ?: "AI endpoint returned an error")
                    }
                    val msgObj = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                    val contentVal = msgObj?.opt("content")
                    val text = when (contentVal) {
                        is String -> contentVal
                        is JSONArray -> buildString {
                            for (i in 0 until contentVal.length()) {
                                append(contentVal.optJSONObject(i)?.optNonNullString("text").orEmpty())
                            }
                        }
                        else -> msgObj?.optNonNullString("content") ?: root.optNonNullString("response").orEmpty()
                    }
                    if (text.isNotEmpty()) onDelta(text)
                    return@use text.trim()
                }

                val acc = StringBuilder()
                val reader = body.charStream().buffered()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith(":")) continue
                    val dataStr = when {
                        trimmed.startsWith("data:") -> trimmed.removePrefix("data:").trim()
                        trimmed.startsWith("{") -> trimmed
                        else -> continue
                    }
                    if (dataStr == "[DONE]") break
                    val obj = runCatching { JSONObject(dataStr) }.getOrNull() ?: continue
                    obj.optJSONObject("error")?.let { errObj ->
                        error(errObj.optString("message").ifBlank { "Streamed AI error" })
                    }
                    val delta = obj.optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("delta")
                        ?.optNonNullString("content")
                        ?: obj.optJSONObject("message")?.optNonNullString("content")
                        ?: obj.optNonNullString("response")
                    if (delta != null) {
                        acc.append(delta)
                        onDelta(delta)
                    }
                }
                val finalText = acc.toString().trim()
                if (finalText.isEmpty()) error("Empty streamed response from AI endpoint")
                finalText
            }
        } finally {
            cancelHandle.dispose()
        }
    }

    private suspend fun streamGeminiNativeChat(
        config: AiConfig,
        messages: List<AiChatMessage>,
        systemPrompt: String?,
        temperature: Double,
        maxTokens: Int,
        onDelta: suspend (String) -> Unit
    ): String {
        val base = config.normalizedBaseUrl
        val model = config.modelId.removePrefix("models/")
        val v1betaModelsIdx = base.indexOf("/v1beta/models/", ignoreCase = true)
        val v1ModelsIdx = base.indexOf("/v1/models/", ignoreCase = true)
        val baseStreamUrl = when {
            base.endsWith(":streamGenerateContent", ignoreCase = true) -> base
            base.endsWith(":generateContent", ignoreCase = true) ->
                base.dropLast(":generateContent".length) + ":streamGenerateContent"
            v1betaModelsIdx >= 0 ->
                "${base.substring(0, v1betaModelsIdx + "/v1beta/models".length)}/$model:streamGenerateContent"
            v1ModelsIdx >= 0 ->
                "${base.substring(0, v1ModelsIdx + "/v1/models".length)}/$model:streamGenerateContent"
            base.endsWith("/models", ignoreCase = true) -> "$base/$model:streamGenerateContent"
            base.endsWith("/v1beta", ignoreCase = true) || base.endsWith("/v1", ignoreCase = true) ->
                "$base/models/$model:streamGenerateContent"
            else -> "$base/v1beta/models/$model:streamGenerateContent"
        }
        val url = if (baseStreamUrl.contains("alt=sse", ignoreCase = true)) {
            baseStreamUrl
        } else if (baseStreamUrl.contains("?")) {
            "$baseStreamUrl&alt=sse"
        } else {
            "$baseStreamUrl?alt=sse"
        }

        val contents = JSONArray().apply {
            messages.forEach { msg ->
                val geminiRole = if (msg.role == "assistant" || msg.role == "model") "model" else "user"
                put(JSONObject().apply {
                    put("role", geminiRole)
                    put("parts", JSONArray().apply {
                        if (msg.content.isNotBlank()) {
                            put(JSONObject().put("text", msg.content))
                        }
                        msg.images.forEach { (mime, b64) ->
                            put(JSONObject().put(
                                "inline_data",
                                JSONObject().apply {
                                    put("mime_type", mime)
                                    put("data", b64)
                                }
                            ))
                        }
                    })
                })
            }
        }

        val payload = JSONObject().apply {
            if (systemPrompt != null) {
                put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                )
            }
            put("contents", contents)
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", temperature)
                    put("maxOutputTokens", maxTokens)
                }
            )
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .header("x-goog-api-key", config.apiKey.trim())
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
        applyCustomHeaders(requestBuilder, config.customHeadersJson)
        val request = requestBuilder
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = streamingHttpClient().newCall(request)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            if (it != null) call.cancel()
        }
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    val apiMsg = extractErrorMessage(errBody)
                    error(apiMsg ?: "Native Gemini API error (${response.code})")
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.US)
                val body = response.body ?: error("Empty response from Gemini native endpoint")
                val acc = StringBuilder()
                var lastFinishReason = ""

                suspend fun consumeGeminiRoot(root: JSONObject) {
                    root.optJSONObject("error")?.let { errObj ->
                        error(errObj.optString("message").ifBlank { "Gemini stream error" })
                    }
                    val blockReason = root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                    if (blockReason.isNotBlank()) {
                        error("Gemini blocked the prompt ($blockReason)")
                    }
                    val cand = root.optJSONArray("candidates")?.optJSONObject(0) ?: return
                    val fr = cand.optString("finishReason").orEmpty()
                    if (fr.isNotBlank()) lastFinishReason = fr
                    val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: return
                    for (i in 0 until parts.length()) {
                        val partObj = parts.optJSONObject(i) ?: continue
                        if (partObj.optBoolean("thought", false)) continue
                        val partText = partObj.optNonNullString("text").orEmpty()
                        if (partText.isNotEmpty()) {
                            acc.append(partText)
                            onDelta(partText)
                        }
                    }
                }

                if (contentType.contains("application/json")) {
                    val raw = body.string().trim()
                    if (raw.startsWith("[")) {
                        val arr = JSONArray(raw)
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.let { consumeGeminiRoot(it) }
                        }
                    } else if (raw.startsWith("{")) {
                        consumeGeminiRoot(JSONObject(raw))
                    }
                } else {
                    val reader = body.charStream().buffered()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = reader.readLine() ?: break
                        val trimmed = line.trim()
                        if (!trimmed.startsWith("data:")) continue
                        val dataStr = trimmed.removePrefix("data:").trim()
                        if (dataStr.isEmpty() || dataStr == "[DONE]") continue
                        val root = runCatching { JSONObject(dataStr) }.getOrNull() ?: continue
                        consumeGeminiRoot(root)
                    }
                }
                val finalText = acc.toString().trim()
                if (finalText.isEmpty()) {
                    error(
                        if (lastFinishReason.isNotBlank()) "Empty Gemini response ($lastFinishReason)"
                        else "Empty response from Gemini native endpoint"
                    )
                }
                finalText
            }
        } finally {
            cancelHandle.dispose()
        }
    }

    private suspend fun streamAnthropicNativeChat(
        config: AiConfig,
        messages: List<AiChatMessage>,
        systemPrompt: String?,
        temperature: Double,
        maxTokens: Int,
        onDelta: suspend (String) -> Unit
    ): String {
        val base = config.normalizedBaseUrl
        val url = when {
            base.endsWith("/messages") -> base
            base.endsWith("/v1") -> "$base/messages"
            else -> "$base/v1/messages"
        }

        val msgArray = JSONArray().apply {
            messages.forEach { msg ->
                val role = if (msg.role == "assistant") "assistant" else "user"
                put(JSONObject().apply {
                    put("role", role)
                    if (msg.images.isNotEmpty()) {
                        put("content", JSONArray().apply {
                            msg.images.forEach { (mime, b64) ->
                                put(JSONObject().apply {
                                    put("type", "image")
                                    put("source", JSONObject().apply {
                                        put("type", "base64")
                                        put("media_type", mime)
                                        put("data", b64)
                                    })
                                })
                            }
                            if (msg.content.isNotBlank()) {
                                put(JSONObject().apply {
                                    put("type", "text")
                                    put("text", msg.content)
                                })
                            }
                        })
                    } else {
                        put("content", msg.content)
                    }
                })
            }
        }

        val payload = JSONObject().apply {
            put("model", config.modelId)
            put("max_tokens", maxTokens)
            put("temperature", temperature)
            put("stream", true)
            if (systemPrompt != null) {
                put("system", systemPrompt)
            }
            put("messages", msgArray)
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .header("x-api-key", config.apiKey.trim())
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
        applyCustomHeaders(requestBuilder, config.customHeadersJson)
        val request = requestBuilder
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = streamingHttpClient().newCall(request)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            if (it != null) call.cancel()
        }
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    val apiMsg = extractErrorMessage(errBody)
                    error(apiMsg ?: "Anthropic API error (${response.code})")
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.US)
                val body = response.body ?: error("Empty response from Anthropic endpoint")
                val acc = StringBuilder()
                if (contentType.contains("application/json")) {
                    val root = JSONObject(body.string())
                    root.optJSONObject("error")?.let { errObj ->
                        error(errObj.optString("message").ifBlank { "Anthropic API error" })
                    }
                    val blocks = root.optJSONArray("content")
                    if (blocks != null) {
                        for (i in 0 until blocks.length()) {
                            val b = blocks.optJSONObject(i)
                            if (b?.optString("type") == "text") {
                                val t = b.optString("text").orEmpty()
                                if (t.isNotEmpty()) {
                                    acc.append(t)
                                    onDelta(t)
                                }
                            }
                        }
                    }
                } else {
                    val reader = body.charStream().buffered()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = reader.readLine() ?: break
                        val trimmed = line.trim()
                        if (!trimmed.startsWith("data:")) continue
                        val dataStr = trimmed.removePrefix("data:").trim()
                        if (dataStr.isEmpty() || dataStr == "[DONE]") continue
                        val root = runCatching { JSONObject(dataStr) }.getOrNull() ?: continue
                        when (root.optString("type")) {
                            "error" -> {
                                val errMsg = root.optJSONObject("error")?.optString("message")
                                error(errMsg?.takeIf { it.isNotBlank() } ?: "Anthropic stream error")
                            }
                            "message_stop" -> break
                            "content_block_delta" -> {
                                val deltaObj = root.optJSONObject("delta")
                                if (deltaObj?.optString("type") == "text_delta" || deltaObj?.has("text") == true) {
                                    val deltaText = deltaObj.optNonNullString("text").orEmpty()
                                    if (deltaText.isNotEmpty()) {
                                        acc.append(deltaText)
                                        onDelta(deltaText)
                                    }
                                }
                            }
                        }
                    }
                }
                val finalText = acc.toString().trim()
                if (finalText.isEmpty()) error("Empty response from Anthropic endpoint")
                finalText
            }
        } finally {
            cancelHandle.dispose()
        }
    }

    private fun validateCredentials(config: AiConfig) {
        require(config.normalizedBaseUrl.isNotBlank()) { "Base URL is required." }
        require(
            config.apiKey.isNotBlank() ||
                isOllamaEndpoint(config.baseUrl) ||
                com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)
        ) {
            "API key is required unless this is an Ollama or on-device endpoint."
        }
        require(config.modelId.isNotBlank()) { "Model ID is required." }
    }

    internal fun selectAdapter(
        rawBaseUrl: String,
        protocolOverride: String = "auto"
    ): ProtocolAdapter {
        when (protocolOverride.trim().lowercase(Locale.US)) {
            "openai" -> return openAiAdapter
            "gemini" -> return geminiNativeAdapter
            "anthropic" -> return anthropicNativeAdapter
        }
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

    private fun httpClientForTimeout(timeoutSec: Int): OkHttpClient {
        val clamped = timeoutSec.coerceIn(15, 300).toLong()
        return if (clamped == 120L) {
            httpClient
        } else {
            httpClient.newBuilder()
                .readTimeout(clamped, TimeUnit.SECONDS)
                .writeTimeout(clamped, TimeUnit.SECONDS)
                .build()
        }
    }

    private fun applyCustomHeaders(builder: Request.Builder, rawHeaders: String) {
        parseCustomHeaders(rawHeaders).forEach { (key, value) ->
            builder.header(key, value)
        }
    }

    private fun executePrompt(
        adapter: ProtocolAdapter,
        prompt: String,
        jpegBase64: String?,
        config: AiConfig,
        expectJson: Boolean,
        systemPrompt: String? = null
    ): String {
        return adapter.execute(
            httpClient = httpClientForTimeout(config.analysisRequestTimeoutSec),
            prompt = prompt,
            jpegBase64 = jpegBase64,
            config = config,
            expectJson = expectJson && config.analysisForceJsonMode,
            systemPrompt = systemPrompt
        )
    }

    internal interface ProtocolAdapter {
        val kind: ProtocolAdapterKind
        fun execute(
            httpClient: OkHttpClient,
            prompt: String,
            jpegBase64: String?,
            config: AiConfig,
            expectJson: Boolean,
            systemPrompt: String? = null
        ): String
    }

    private val openAiAdapter = object : ProtocolAdapter {
        override val kind = ProtocolAdapterKind.OPENAI_COMPATIBLE

        override fun execute(
            httpClient: OkHttpClient,
            prompt: String,
            jpegBase64: String?,
            config: AiConfig,
            expectJson: Boolean,
            systemPrompt: String?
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

                val normalizedModel = config.modelId.trim().lowercase(Locale.US).substringAfterLast('/')
                val isOpenAiReasoningModel = Regex("^(o[1-9]|gpt-5)([-.]|$)").containsMatchIn(normalizedModel)
                val messagesArr = JSONArray().apply {
                    systemPrompt?.trim()?.takeIf { it.isNotEmpty() }?.let { sys ->
                        put(
                            JSONObject().apply {
                                put("role", "system")
                                put("content", sys)
                            }
                        )
                    }
                    put(
                        JSONObject().apply {
                            put("role", "user")
                            put("content", contentValue)
                        }
                    )
                }
                val payload = JSONObject().apply {
                    put("model", config.modelId)
                    put("messages", messagesArr)
                    if (isOpenAiReasoningModel) {
                        put("max_completion_tokens", config.analysisMaxTokens.coerceIn(128, 65536))
                    } else {
                        put("temperature", config.analysisTemperature.coerceIn(0f, 2f).toDouble())
                        put("max_tokens", config.analysisMaxTokens.coerceIn(128, 65536))
                    }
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
                applyCustomHeaders(requestBuilder, config.customHeadersJson)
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
            expectJson: Boolean,
            systemPrompt: String?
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
                    systemPrompt?.trim()?.takeIf { it.isNotEmpty() }?.let { sys ->
                        put(
                            "system_instruction",
                            JSONObject().put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", sys))
                            )
                        )
                    }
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
                            put("temperature", config.analysisTemperature.coerceIn(0f, 2f).toDouble())
                            put("maxOutputTokens", config.analysisMaxTokens.coerceIn(128, 65536))
                            if (includeJsonMime) {
                                put("responseMimeType", "application/json")
                            }
                        }
                    )
                }

                val requestBuilder = Request.Builder()
                    .url(url)
                    .header("x-goog-api-key", config.apiKey.trim())
                    .header("Content-Type", "application/json")
                applyCustomHeaders(requestBuilder, config.customHeadersJson)
                val request = requestBuilder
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
            expectJson: Boolean,
            systemPrompt: String?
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
                put("max_tokens", config.analysisMaxTokens.coerceIn(128, 65536))
                put("temperature", config.analysisTemperature.coerceIn(0f, 2f).toDouble())
                systemPrompt?.trim()?.takeIf { it.isNotEmpty() }?.let { sys ->
                    put("system", sys)
                }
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

            val requestBuilder = Request.Builder()
                .url(url)
                .header("x-api-key", config.apiKey.trim())
                .header("anthropic-version", "2023-06-01")
                .header("Content-Type", "application/json")
            applyCustomHeaders(requestBuilder, config.customHeadersJson)
            val request = requestBuilder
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

    internal fun previewAnalysisPrompt(
        config: AiConfig,
        templateOverride: String = config.analysisPromptTemplate,
        outputRequirementsOverride: String = config.analysisOutputRequirements,
        finalPromptOverride: String = config.analysisFinalPromptOverride
    ): String = buildAnalysisPrompt(
        template = templateOverride,
        mediaMetadata = AiPromptMediaMetadata(
            fileName = "<image_file_name.jpg>",
            localPath = "<DCIM/Camera/image_file_name.jpg>",
            dateTime = "<2026-12-22 18:30:00 (EXIF capture time)>",
            location = "<latitude, longitude (if GPS EXIF exists)>",
            people = listOf("<Named Person (if recognized)>")
        ),
        outputRequirements = outputRequirementsOverride,
        includeMetadataContext = config.includeMetadataContext,
        includeFileName = config.includeFileNameInPrompt,
        includeLocalPath = config.includeLocalPathInPrompt,
        includeDateTime = config.includeDateTimeInPrompt,
        includeLocation = config.includeLocationInPrompt,
        includePeople = config.includePeopleInPrompt,
        finalPromptOverride = finalPromptOverride
    )

    internal fun buildAnalysisPrompt(
        template: String,
        mediaMetadata: AiPromptMediaMetadata = AiPromptMediaMetadata(),
        outputRequirements: String = AiConfig.MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS,
        includeMetadataContext: Boolean = true,
        includeFileName: Boolean = true,
        includeLocalPath: Boolean = true,
        includeDateTime: Boolean = true,
        includeLocation: Boolean = true,
        includePeople: Boolean = true,
        finalPromptOverride: String = ""
    ): String {
        val customFinal = finalPromptOverride.trim()
        if (customFinal.isNotEmpty()) {
            val namedPeople = mediaMetadata.people
                .map(String::trim)
                .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                .distinct()
            return customFinal
                .replace("<image_file_name.jpg>", mediaMetadata.fileName.ifBlank { "Not available" })
                .replace("<DCIM/Camera/image_file_name.jpg>", mediaMetadata.localPath.ifBlank { "Not available" })
                .replace("<2026-12-22 18:30:00 (EXIF capture time)>", mediaMetadata.dateTime.ifBlank { "Not available" })
                .replace(
                    "<latitude, longitude (if GPS EXIF exists)>",
                    mediaMetadata.location?.takeIf { it.isNotBlank() } ?: "Not available"
                )
                .replace(
                    "<Named Person (if recognized)>",
                    namedPeople.joinToString(", ").ifBlank { "Not available" }
                )
        }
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
            val req = outputRequirements.trim()
            if (req.isNotEmpty()) {
                append("\n\n")
                append(req)
            }

            val anyMetadataFieldEnabled = includeMetadataContext &&
                (includeFileName || includeLocalPath || includeDateTime || includeLocation || includePeople)
            if (anyMetadataFieldEnabled) {
                append("\n\nMedia metadata context (verified file and app metadata):\n")
                if (includeFileName) {
                    append("File Name - ").append(mediaMetadata.fileName.ifBlank { "Not available" }).append('\n')
                }
                if (includeLocalPath) {
                    append("Local Path - ").append(mediaMetadata.localPath.ifBlank { "Not available" }).append('\n')
                }
                if (includeDateTime) {
                    append("Date and Time - ").append(mediaMetadata.dateTime.ifBlank { "Not available" }).append('\n')
                }
                if (includeLocation) {
                    mediaMetadata.location?.takeIf { it.isNotBlank() }?.let {
                        append("Location - ").append(it).append('\n')
                    }
                }
                if (includePeople) {
                    val namedPeople = mediaMetadata.people
                        .map(String::trim)
                        .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                        .distinct()
                    if (namedPeople.isNotEmpty()) {
                        append("People - ").append(namedPeople.joinToString(", ")).append('\n')
                    }
                }
            }
        }.trimEnd()
    }

    private fun readMediaPromptMetadata(
        context: Context,
        mediaUri: String,
        includeLocation: Boolean = true,
        includePeople: Boolean = true
    ): AiPromptMediaMetadata {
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

        val location = if (includeLocation) {
            runCatching {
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
        } else {
            null
        }

        val namedPeople = if (includePeople) {
            runCatching {
                FaceClusterStore.getInstance(context).namedPeopleForMedia(
                    mediaUri = mediaUri,
                    engineId = FaceRecognitionSettings.getActiveEngine(context)
                )
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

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

    private fun encodeImageToJpegBase64(
        context: Context,
        uriString: String,
        maxDimension: Int = 1024,
        jpegQuality: Int = 82
    ): String? {
        val scaled = decodeOrientedScaledBitmap(context, uriString, maxDimension.coerceIn(384, 2048)) ?: return null
        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(40, 100), out)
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


        val shared: CustomAiClient by lazy { CustomAiClient() }

        internal fun parseCustomHeaders(raw: String): Map<String, String> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyMap()
            val result = LinkedHashMap<String, String>()
            if (trimmed.startsWith("{")) {
                runCatching {
                    val obj = JSONObject(trimmed)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next().trim()
                        val v = obj.optString(k, "").trim()
                        if (k.isNotEmpty() && v.isNotEmpty()) {
                            result[k] = v
                        }
                    }
                }
                if (result.isNotEmpty()) return result
            }
            trimmed.lineSequence().forEach { line ->
                val idx = line.indexOf(':')
                if (idx > 0) {
                    val k = line.substring(0, idx).trim()
                    val v = line.substring(idx + 1).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) {
                        result[k] = v
                    }
                }
            }
            return result
        }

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
                        val item = rawTags.optString(index, "")
                        if (item.contains(',') || item.contains(';') || item.contains('\n')) {
                            addAll(item.split(',', ';', '\n'))
                        } else {
                            add(item)
                        }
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
                val escapedNewlines = escapeRawControlCharsInJsonStrings(slice)
                if (escapedNewlines != slice) {
                    runCatching { JSONObject(escapedNewlines) }.getOrNull()?.let { return it }
                }
                // Some models return token-limited JSON. Salvage complete leading fields
                // instead of discarding an otherwise useful analysis.
                for (candidate in TruncatedJson.repairCandidates(escapeRawControlCharsInJsonStrings(cleaned))) {
                    try {
                        return JSONObject(candidate)
                    } catch (_: JSONException) {
                        // try the next, less complete candidate
                    }
                }
                throw original
            }
        }

        private fun escapeRawControlCharsInJsonStrings(raw: String): String {
            val sb = StringBuilder(raw.length + 16)
            var inStr = false
            var escaped = false
            for (c in raw) {
                if (inStr) {
                    if (escaped) {
                        sb.append(c)
                        escaped = false
                    } else when (c) {
                        '\\' -> {
                            sb.append(c)
                            escaped = true
                        }
                        '"' -> {
                            sb.append(c)
                            inStr = false
                        }
                        '\n' -> sb.append("\\n")
                        '\r' -> {}
                        '\t' -> sb.append("\\t")
                        else -> sb.append(c)
                    }
                } else {
                    if (c == '"') inStr = true
                    sb.append(c)
                }
            }
            return sb.toString()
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

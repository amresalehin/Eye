package com.amresalehin.emregallery.ai.client

import com.amresalehin.emregallery.core.preferences.AiConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import com.amresalehin.emregallery.ai.chat.*
import com.amresalehin.emregallery.ai.settings.*

/**
 * Live model-list discovery and text/vision endpoint capability probing.
 */
internal class CustomAiEndpointDiscovery(
    private val httpClient: OkHttpClient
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
                CustomAiHttpSupport.applyCustomHeaders(requestBuilder, config.customHeadersJson)
                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        error(
                            CustomAiHttpSupport.extractErrorMessage(body)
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
                if (com.amresalehin.emregallery.ai.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                    val model = com.amresalehin.emregallery.ai.ocr.vlm.LocalVlmVisionAnalyzer.resolveModel(
                        config.baseUrl,
                        config.modelId
                    )
                    val runtimeReady = model.isOnnxFlorence2 ||
                        com.amresalehin.emregallery.ai.ocr.vlm.LlamaCppBridge.isAvailable()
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

                CustomAiHttpSupport.validateCredentials(config)
                val adapter = CustomAiProtocolAdapters.selectAdapter(config.normalizedBaseUrl, config.protocolOverride)

                val textStart = System.currentTimeMillis()
                val textCheck = runCatching {
                    val reply = CustomAiProtocolAdapters.executePrompt(
                    httpClient = httpClient,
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

                val probeJpegBase64 = CustomAiVisionMediaSupport.createVisionProbeJpegBase64()
                val visionStart = System.currentTimeMillis()
                val visionCheck = runCatching {
                    val reply = CustomAiProtocolAdapters.executePrompt(
                    httpClient = httpClient,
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
}

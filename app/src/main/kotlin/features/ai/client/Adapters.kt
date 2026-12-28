package com.amresalehin.emregallery.ai.client

import com.amresalehin.emregallery.core.preferences.AiConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import com.amresalehin.emregallery.ai.chat.*
import com.amresalehin.emregallery.ai.settings.*

/**
 * Protocol adapter selection and non-streaming request execution across
 * OpenAI-compatible, Gemini native, and Anthropic native endpoints.
 */
internal object CustomAiProtocolAdapters {

    internal fun selectAdapter(
        rawBaseUrl: String,
        protocolOverride: String = "auto"
    ): CustomAiClient.ProtocolAdapter {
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

    fun executePrompt(
        httpClient: OkHttpClient,
        adapter: CustomAiClient.ProtocolAdapter,
        prompt: String,
        jpegBase64: String?,
        config: AiConfig,
        expectJson: Boolean,
        systemPrompt: String? = null
    ): String {
        return adapter.execute(
            httpClient = CustomAiHttpSupport.httpClientForTimeout(httpClient, config.analysisRequestTimeoutSec),
            prompt = prompt,
            jpegBase64 = jpegBase64,
            config = config,
            expectJson = expectJson && config.analysisForceJsonMode,
            systemPrompt = systemPrompt
        )
    }

    private val openAiAdapter = object : CustomAiClient.ProtocolAdapter {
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
                CustomAiHttpSupport.applyCustomHeaders(requestBuilder, config.customHeadersJson)
                val request = requestBuilder
                    .post(payload.toString().toRequestBody(CustomAiHttpSupport.JSON_MEDIA_TYPE))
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
                val apiMsg = CustomAiHttpSupport.extractErrorMessage(bodyStr)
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

    private val geminiNativeAdapter = object : CustomAiClient.ProtocolAdapter {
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
                CustomAiHttpSupport.applyCustomHeaders(requestBuilder, config.customHeadersJson)
                val request = requestBuilder
                    .post(payload.toString().toRequestBody(CustomAiHttpSupport.JSON_MEDIA_TYPE))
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
                val apiMsg = CustomAiHttpSupport.extractErrorMessage(bodyStr)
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

    private val anthropicNativeAdapter = object : CustomAiClient.ProtocolAdapter {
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
            CustomAiHttpSupport.applyCustomHeaders(requestBuilder, config.customHeadersJson)
            val request = requestBuilder
                .post(payload.toString().toRequestBody(CustomAiHttpSupport.JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val apiMsg = CustomAiHttpSupport.extractErrorMessage(bodyStr)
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
}

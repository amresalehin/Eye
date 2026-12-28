package com.amresalehin.emregallery.ai.client

import com.amresalehin.emregallery.core.preferences.AiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import com.amresalehin.emregallery.ai.chat.*
import com.amresalehin.emregallery.ai.settings.*

/**
 * SSE streaming chat execution across OpenAI-compatible, Gemini native, and Anthropic native endpoints.
 */
internal class CustomAiChatStreaming(
    private val httpClient: OkHttpClient
) {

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
            require(!com.amresalehin.emregallery.ai.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                "On-device vision sentinel endpoint cannot be used for remote chat."
            }
            CustomAiHttpSupport.validateCredentials(config)
            val cleanMessages = messages.filter { it.content.isNotBlank() }
            require(cleanMessages.isNotEmpty()) { "At least one chat message is required." }

            val adapterKind = CustomAiProtocolAdapters.selectAdapter(config.normalizedBaseUrl, config.protocolOverride).kind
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
        CustomAiHttpSupport.applyCustomHeaders(requestBuilder, config.customHeadersJson)
        val request = requestBuilder
            .post(payload.toString().toRequestBody(CustomAiHttpSupport.JSON_MEDIA_TYPE))
            .build()

        val call = CustomAiHttpSupport.streamingHttpClient(httpClient).newCall(request)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            if (it != null) call.cancel()
        }
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    val apiMsg = CustomAiHttpSupport.extractErrorMessage(errBody)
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
        CustomAiHttpSupport.applyCustomHeaders(requestBuilder, config.customHeadersJson)
        val request = requestBuilder
            .post(payload.toString().toRequestBody(CustomAiHttpSupport.JSON_MEDIA_TYPE))
            .build()

        val call = CustomAiHttpSupport.streamingHttpClient(httpClient).newCall(request)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            if (it != null) call.cancel()
        }
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    val apiMsg = CustomAiHttpSupport.extractErrorMessage(errBody)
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
        CustomAiHttpSupport.applyCustomHeaders(requestBuilder, config.customHeadersJson)
        val request = requestBuilder
            .post(payload.toString().toRequestBody(CustomAiHttpSupport.JSON_MEDIA_TYPE))
            .build()

        val call = CustomAiHttpSupport.streamingHttpClient(httpClient).newCall(request)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            if (it != null) call.cancel()
        }
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    val apiMsg = CustomAiHttpSupport.extractErrorMessage(errBody)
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
}

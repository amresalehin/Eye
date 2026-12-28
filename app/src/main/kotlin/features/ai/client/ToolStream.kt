package com.amresalehin.emregallery.ai.client

import com.amresalehin.emregallery.core.preferences.AiConfig
import com.amresalehin.emregallery.core.preferences.isOllamaEndpoint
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
 * Tool-calling SSE streaming chat execution across OpenAI-compatible, Gemini native,
 * and Anthropic native endpoints.
 */
internal class CustomAiToolChatStreaming(
    private val httpClient: OkHttpClient
) {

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
            require(!com.amresalehin.emregallery.ai.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                "On-device vision sentinel endpoint cannot be used for remote chat."
            }
            CustomAiHttpSupport.validateCredentials(config)
            val cleanMessages = messages.filter {
                it.content.isNotBlank() || it.images.isNotEmpty() || it.toolCalls.isNotEmpty()
            }
            require(cleanMessages.isNotEmpty()) { "At least one chat message is required." }

            val adapterKind = CustomAiProtocolAdapters.selectAdapter(config.normalizedBaseUrl, config.protocolOverride).kind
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
}

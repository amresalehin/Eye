package com.amresalehin.emregallery.ai.client

import com.amresalehin.emregallery.core.preferences.AiConfig
import com.amresalehin.emregallery.core.preferences.isOllamaEndpoint
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import com.amresalehin.emregallery.ai.settings.*

/**
 * Shared OkHttp client configuration, credential validation, custom header parsing,
 * and API error-body extraction for [CustomAiClient] modules.
 */
internal object CustomAiHttpSupport {

    val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    fun streamingHttpClient(httpClient: OkHttpClient): OkHttpClient =
        httpClient.newBuilder()
            .readTimeout(300, TimeUnit.SECONDS)
            .build()

    fun httpClientForTimeout(httpClient: OkHttpClient, timeoutSec: Int): OkHttpClient {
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

    fun validateCredentials(config: AiConfig) {
        require(config.normalizedBaseUrl.isNotBlank()) { "Base URL is required." }
        require(
            config.apiKey.isNotBlank() ||
                isOllamaEndpoint(config.baseUrl) ||
                com.amresalehin.emregallery.ai.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)
        ) {
            "API key is required unless this is an Ollama or on-device endpoint."
        }
        require(config.modelId.isNotBlank()) { "Model ID is required." }
    }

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

    fun applyCustomHeaders(builder: Request.Builder, rawHeaders: String) {
        parseCustomHeaders(rawHeaders).forEach { (key, value) ->
            builder.header(key, value)
        }
    }

    fun extractErrorMessage(bodyStr: String): String? {
        return runCatching {
            val json = JSONObject(bodyStr)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
                ?: json.optString("detail").takeIf { it.isNotBlank() }
        }.getOrNull()
    }
}

package com.amresalehin.emregallery.ai.client

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import com.amresalehin.emregallery.ai.settings.*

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

internal fun JSONObject.optNonNullString(key: String): String? {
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

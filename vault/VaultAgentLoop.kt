package com.amresalehin.emregallery.pkm.vault

import android.content.Context
import com.amresalehin.emregallery.intelligence.ask.AiChatMessage
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

data class VaultToolTrace(
    val toolName: String,
    val argsSummary: String,
    val success: Boolean,
    val outputPreview: String
)

data class ParsedToolCall(
    val name: String,
    val arguments: JSONObject,
    val rawBlock: String
)

data class AgentLoopResult(
    val finalText: String,
    val traces: List<VaultToolTrace>,
    val suggestedActions: List<VaultAssistantAction>,
    val discoveredCitations: List<VaultQaCitation>
)

/**
 * Multi-step tool-calling agent loop supporting `<tool_call>{...}</tool_call>` blocks
 * uniformly across cloud (OpenAI/Gemini/Anthropic/Ollama) and local GGUF backends,
 * with loop-guarding, per-tool timeouts, and full `[ACTION:...]` backward compatibility.
 */
object VaultAgentLoop {

    const val MAX_ITERATIONS = 4
    const val TOOL_TIMEOUT_MILLIS = 15_000L

    private val TOOL_CALL_TAG_REGEX = Regex(
        pattern = """<tool_call>\s*(\{[\s\S]*?\})\s*</tool_call>""",
        option = RegexOption.IGNORE_CASE
    )
    private val FENCED_TOOL_JSON_REGEX = Regex(
        pattern = """```(?:tool_call|json)\s*(\{[\s\S]*?"name"\s*:[\s\S]*?\})\s*```""",
        option = RegexOption.IGNORE_CASE
    )

    fun buildAgentSystemInstruction(tools: List<VaultAgentTool>): String = buildString {
        appendLine(VaultToolRegistry.toPromptSchemaBlock(tools))
        appendLine()
        appendLine("Tool-calling rules:")
        appendLine("1. If you can answer directly from the provided local storage context or your own knowledge, answer immediately without calling a tool.")
        appendLine("2. When you need live web data, deeper file reads, or to prepare an OS action, emit ONLY a single block:")
        appendLine("   <tool_call>{\"name\":\"tool_name\",\"arguments\":{...}}</tool_call>")
        appendLine("3. After receiving <tool_result>, either call one more tool if essential or synthesize the final answer cleanly without repeating raw JSON.")
    }.trim()

    internal fun parseToolCall(rawResponse: String): ParsedToolCall? {
        val tagMatch = TOOL_CALL_TAG_REGEX.find(rawResponse)
        val match = tagMatch ?: FENCED_TOOL_JSON_REGEX.find(rawResponse) ?: return null
        val jsonBody = match.groupValues[1].trim()
        val parsed = parseJsonLenient(jsonBody) ?: return null

        val name = parsed.optString("name").trim().ifBlank {
            parsed.optString("tool").trim()
        }
        if (name.isEmpty()) return null

        val argsObj = when (val rawArgs = parsed.opt("arguments") ?: parsed.opt("parameters") ?: parsed.opt("args")) {
            is JSONObject -> rawArgs
            is String -> parseJsonLenient(rawArgs) ?: JSONObject()
            else -> JSONObject()
        }
        return ParsedToolCall(name = name, arguments = argsObj, rawBlock = match.value)
    }

    internal fun stripToolCallMarkup(rawResponse: String): String {
        return TOOL_CALL_TAG_REGEX.replace(rawResponse, "")
            .replace(Regex("""<tool_result>[\s\S]*?</tool_result>""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun parseJsonLenient(raw: String): JSONObject? {
        runCatching { return JSONObject(raw) }
        // Recover trailing commas or unbalanced final brace
        val cleaned = raw
            .replace(Regex(""",\s*([}\]])"""), "$1")
            .trim()
        runCatching { return JSONObject(cleaned) }
        if (!cleaned.endsWith("}")) {
            runCatching { return JSONObject("$cleaned}") }
        }
        return null
    }

    suspend fun run(
        context: Context,
        initialMessages: List<AiChatMessage>,
        tools: List<VaultAgentTool>,
        scope: ToolExecutionScope,
        maxIterations: Int = MAX_ITERATIONS,
        toolTimeoutMillis: Long = TOOL_TIMEOUT_MILLIS,
        onStatus: suspend (String) -> Unit = {},
        onDelta: suspend (String) -> Unit = {},
        invokeModel: suspend (messages: List<AiChatMessage>, streamToUser: Boolean) -> String
    ): AgentLoopResult {
        val toolMap = tools.associateBy { it.name.lowercase() }
        val workingMessages = initialMessages.toMutableList()
        val traces = ArrayList<VaultToolTrace>()
        val actions = ArrayList<VaultAssistantAction>()
        val discoveredCitations = ArrayList<VaultQaCitation>()
        val seenSignatures = HashSet<String>()

        var lastResponse = ""

        for (step in 0 until maxIterations.coerceIn(1, MAX_ITERATIONS)) {
            val isFinalAllowedStep = step == maxIterations - 1
            // Buffer intermediate steps if tools are active so raw <tool_call> JSON never flashes in UI;
            // stream directly on the final allowed step.
            val response = invokeModel(workingMessages, isFinalAllowedStep)
            lastResponse = response

            val call = if (!isFinalAllowedStep) parseToolCall(response) else null
            if (call == null) {
                val cleaned = stripToolCallMarkup(response)
                val (prose, parsedActions) = VaultAssistantActions.parseActionsFromAnswer(cleaned)
                actions.addAll(parsedActions)
                val finalText = prose.ifBlank { cleaned }
                if (!isFinalAllowedStep && finalText.isNotBlank()) {
                    onDelta(finalText)
                }
                return AgentLoopResult(
                    finalText = finalText,
                    traces = traces,
                    suggestedActions = deduplicateActions(actions),
                    discoveredCitations = discoveredCitations
                )
            }

            val signature = "${call.name.lowercase()}:${call.arguments}"
            if (!seenSignatures.add(signature)) {
                workingMessages.add(AiChatMessage("assistant", response))
                workingMessages.add(
                    AiChatMessage(
                        "user",
                        "<tool_result name=\"${call.name}\" success=\"false\">Duplicate tool call blocked to prevent loop. Synthesize your final answer now.</tool_result>"
                    )
                )
                continue
            }

            val tool = toolMap[call.name.lowercase()]
            val result = if (tool == null) {
                ToolExecutionResult(false, "Unknown tool '${call.name}'. Available tools: ${toolMap.keys.joinToString(", ")}")
            } else {
                onStatus(tool.statusLabel)
                withTimeoutOrNull(toolTimeoutMillis) {
                    runCatching { tool.execute(context, call.arguments, scope) }
                        .getOrElse { err ->
                            ToolExecutionResult(false, "Tool '${tool.name}' failed: ${err.message ?: "unexpected error"}")
                        }
                } ?: ToolExecutionResult(false, "Tool '${tool.name}' timed out after ${toolTimeoutMillis / 1000}s.")
            }

            result.suggestedAction?.let { actions.add(it) }
            if (result.discoveredCitations.isNotEmpty()) {
                discoveredCitations.addAll(result.discoveredCitations)
            }
            traces.add(
                VaultToolTrace(
                    toolName = call.name,
                    argsSummary = call.arguments.toString().take(120),
                    success = result.success,
                    outputPreview = result.content.take(200)
                )
            )

            workingMessages.add(AiChatMessage("assistant", response))
            workingMessages.add(
                AiChatMessage(
                    "user",
                    "<tool_result name=\"${call.name}\" success=\"${result.success}\">\n${result.content.take(6_000)}\n</tool_result>"
                )
            )
            onStatus("Synthesizing answer…")
        }

        val cleaned = stripToolCallMarkup(lastResponse)
        val (prose, parsedActions) = VaultAssistantActions.parseActionsFromAnswer(cleaned)
        actions.addAll(parsedActions)
        return AgentLoopResult(
            finalText = prose.ifBlank { cleaned },
            traces = traces,
            suggestedActions = deduplicateActions(actions),
            discoveredCitations = discoveredCitations
        )
    }

    private fun deduplicateActions(actions: List<VaultAssistantAction>): List<VaultAssistantAction> {
        val seen = HashSet<String>()
        return actions.filter { seen.add("${it.type.wire}:${it.payload.lowercase()}") }
    }
}

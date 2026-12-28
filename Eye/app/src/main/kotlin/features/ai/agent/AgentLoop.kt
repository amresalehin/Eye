package com.amresalehin.emregallery.ai.agent

import android.content.Context
import com.amresalehin.emregallery.core.preferences.EmreLimitsConfig
import com.amresalehin.emregallery.core.preferences.EmreLimitsStore
import com.amresalehin.emregallery.ai.client.AiChatMessage
import com.amresalehin.emregallery.ai.client.AiStreamTurnResult
import com.amresalehin.emregallery.ai.client.AiTokenUsage
import com.amresalehin.emregallery.ai.client.AiToolCall
import com.amresalehin.emregallery.ai.chat.EmreChatArtifact
import com.amresalehin.emregallery.ai.chat.EmreParallelToolPolicy
import com.amresalehin.emregallery.ai.chat.EmreToolLoopGuard
import com.amresalehin.emregallery.ai.chat.EmreTurnUsageAccumulator
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import com.amresalehin.emregallery.ai.rag.*
import com.amresalehin.emregallery.notes.*

data class VaultToolTrace(
    val toolName: String,
    val argsSummary: String,
    val success: Boolean,
    val outputPreview: String
)

data class ParsedToolCall(
    val name: String,
    val arguments: JSONObject,
    val rawBlock: String,
    val callId: String = ""
)

data class AgentLoopResult(
    val finalText: String,
    val traces: List<VaultToolTrace>,
    val suggestedActions: List<VaultAssistantAction>,
    val discoveredCitations: List<VaultQaCitation>,
    val artifacts: List<EmreChatArtifact> = emptyList(),
    val tokenUsage: AiTokenUsage? = null,
    val loopGuardTripped: Boolean = false
)

/**
 * Multi-step ReAct agent loop for Emre, upgraded with PoLang's core reliability patterns:
 * - **Native `tool_calls` streaming** ([runNative]) across OpenAI-compatible, Gemini, and
 *   Anthropic endpoints — eliminating prompt-injected XML failures and streaming prose live.
 * - **Dual-channel [EmreToolLoopGuard]** catching both periodic cycles (`A -> B -> A -> B`)
 *   and consecutive all-error spin loops without false-positiving advancing pagination.
 * - **Concurrent read-only tool batching** ([EmreParallelToolPolicy]) via structured concurrency.
 * - **Per-turn token usage accumulation** ([EmreTurnUsageAccumulator]).
 * - **Backward-compatible `<tool_call>{...}</tool_call>` fallback** ([run]) for local GGUF
 *   or legacy endpoints that do not support native JSON tool schemas.
 */
object VaultAgentLoop {

    const val MAX_ITERATIONS = 64
    const val DEFAULT_ITERATIONS = 6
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

    internal fun parseToolCall(rawResponse: String): ParsedToolCall? =
        parseAllToolCalls(rawResponse).firstOrNull()

    internal fun parseAllToolCalls(rawResponse: String): List<ParsedToolCall> {
        val tagMatches = TOOL_CALL_TAG_REGEX.findAll(rawResponse).toList()
        val matches = if (tagMatches.isNotEmpty()) {
            tagMatches
        } else {
            FENCED_TOOL_JSON_REGEX.findAll(rawResponse).toList()
        }
        return matches.mapNotNull { match ->
            val jsonBody = match.groupValues[1].trim()
            val parsed = parseJsonLenient(jsonBody) ?: return@mapNotNull null

            val name = parsed.optString("name").trim().ifBlank {
                parsed.optString("tool").trim()
            }
            if (name.isEmpty()) return@mapNotNull null

            val argsObj = when (val rawArgs = parsed.opt("arguments") ?: parsed.opt("parameters") ?: parsed.opt("args")) {
                is JSONObject -> rawArgs
                is String -> parseJsonLenient(rawArgs) ?: JSONObject()
                else -> JSONObject()
            }
            ParsedToolCall(name = name, arguments = argsObj, rawBlock = match.value)
        }
    }

    internal fun stripToolCallMarkup(rawResponse: String): String {
        return TOOL_CALL_TAG_REGEX.replace(rawResponse, "")
            .replace(Regex("""<tool_result>[\s\S]*?</tool_result>""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    internal fun parseJsonLenient(raw: String): JSONObject? {
        if (raw.isBlank()) return JSONObject()
        runCatching { return JSONObject(raw) }
        val cleaned = raw
            .replace(Regex(""",\s*([}\]])"""), "$1")
            .trim()
        runCatching { return JSONObject(cleaned) }
        if (!cleaned.endsWith("}")) {
            runCatching { return JSONObject("$cleaned}") }
        }
        return null
    }

    /**
     * Native ReAct loop using structured provider `tool_calls` (OpenAI / Gemini / Anthropic).
     * Supports parallel read-only tool execution, dual-channel [EmreToolLoopGuard] circuit
     * breaking, and per-turn token usage tracking.
     */
    suspend fun runNative(
        context: Context,
        initialMessages: List<AiChatMessage>,
        tools: List<VaultAgentTool>,
        scope: ToolExecutionScope,
        maxIterations: Int = DEFAULT_ITERATIONS,
        toolTimeoutMillis: Long = TOOL_TIMEOUT_MILLIS,
        allowParallelReadOnly: Boolean = true,
        loopGuard: EmreToolLoopGuard = EmreToolLoopGuard(),
        onStatus: suspend (String) -> Unit = {},
        onDelta: suspend (String) -> Unit = {},
        invokeModel: suspend (messages: List<AiChatMessage>, allowTools: Boolean) -> AiStreamTurnResult
    ): AgentLoopResult {
        loopGuard.reset()
        val usageAcc = EmreTurnUsageAccumulator()
        val toolMap = tools.associateBy { it.name.lowercase() }
        val workingMessages = initialMessages.toMutableList()
        val traces = ArrayList<VaultToolTrace>()
        val actions = ArrayList<VaultAssistantAction>()
        val discoveredCitations = ArrayList<VaultQaCitation>()
        val collectedArtifacts = ArrayList<EmreChatArtifact>()

        val safeMax = maxIterations.coerceIn(1, MAX_ITERATIONS)
        var lastText = ""
        var guardTripped = false

        for (step in 0 until safeMax) {
            val isFinalAllowedStep = step == safeMax - 1
            val turnResult = invokeModel(workingMessages, !isFinalAllowedStep)
            usageAcc.record(turnResult.usage?.promptTokens, turnResult.usage?.completionTokens)
            if (turnResult.text.isNotBlank()) {
                lastText = turnResult.text
            }

            // Prefer native tool calls; fall back to XML parsing if provider returned text-only markup.
            val nativeCalls: List<AiToolCall> = if (!isFinalAllowedStep && turnResult.toolCalls.isNotEmpty()) {
                turnResult.toolCalls
            } else if (!isFinalAllowedStep && turnResult.text.isNotBlank()) {
                parseAllToolCalls(turnResult.text).mapIndexed { idx, parsed ->
                    AiToolCall(
                        id = parsed.callId.ifBlank { "call_${step}_$idx" },
                        name = parsed.name,
                        argumentsJson = parsed.arguments.toString()
                    )
                }
            } else {
                emptyList()
            }

            if (nativeCalls.isEmpty()) {
                val cleaned = stripToolCallMarkup(turnResult.text)
                val (prose, parsedActions) = VaultAssistantActions.parseActionsFromAnswer(cleaned)
                actions.addAll(parsedActions)
                val finalText = prose.ifBlank { cleaned }
                return AgentLoopResult(
                    finalText = finalText,
                    traces = traces,
                    suggestedActions = deduplicateActions(actions),
                    discoveredCitations = discoveredCitations,
                    artifacts = collectedArtifacts,
                    tokenUsage = usageAcc.snapshot(),
                    loopGuardTripped = false
                )
            }

            val parsedCalls = nativeCalls.map { call ->
                val argsObj = parseJsonLenient(call.argumentsJson) ?: JSONObject()
                call to argsObj
            }

            val runInParallel = allowParallelReadOnly && EmreParallelToolPolicy.canParallelize(parsedCalls.map { it.first.name })
            val batchStatus = if (runInParallel) {
                "Running ${parsedCalls.size} tools in parallel…"
            } else {
                toolMap[parsedCalls.first().first.name.lowercase()]?.statusLabel
                    ?: "Running ${parsedCalls.first().first.name}…"
            }
            onStatus(batchStatus)

            val executionPairs: List<Pair<AiToolCall, ToolExecutionResult>> = if (runInParallel) {
                coroutineScope {
                    parsedCalls.map { (call, argsObj) ->
                        async {
                            call to executeSingleTool(context, toolMap, call.name, argsObj, scope, toolTimeoutMillis)
                        }
                    }.awaitAll()
                }
            } else {
                parsedCalls.map { (call, argsObj) ->
                    toolMap[call.name.lowercase()]?.let { onStatus(it.statusLabel) }
                    call to executeSingleTool(context, toolMap, call.name, argsObj, scope, toolTimeoutMillis)
                }
            }

            val signals = ArrayList<EmreToolLoopGuard.RoundSignal>(executionPairs.size)
            workingMessages.add(
                AiChatMessage(
                    role = "assistant",
                    content = stripToolCallMarkup(turnResult.text),
                    toolCalls = nativeCalls
                )
            )

            for ((call, result) in executionPairs) {
                result.suggestedAction?.let { actions.add(it) }
                if (result.discoveredCitations.isNotEmpty()) {
                    discoveredCitations.addAll(result.discoveredCitations)
                }
                if (result.artifacts.isNotEmpty()) {
                    collectedArtifacts.addAll(result.artifacts)
                }
                traces.add(
                    VaultToolTrace(
                        toolName = call.name,
                        argsSummary = call.argumentsJson.take(120),
                        success = result.success,
                        outputPreview = result.content.take(200)
                    )
                )
                signals.add(
                    EmreToolLoopGuard.RoundSignal(
                        tool = call.name,
                        output = result.content,
                        isError = !result.success
                    )
                )
                workingMessages.add(
                    AiChatMessage(
                        role = "tool",
                        content = result.content.take(EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(context).qaToolReadMaxChars)),
                        toolCallId = call.id,
                        toolName = call.name
                    )
                )
            }

            if (loopGuard.checkAndRecord(signals)) {
                guardTripped = true
                workingMessages.add(
                    AiChatMessage(
                        role = "user",
                        content = "Tool loop circuit breaker triggered (${loopGuard.trippedReason}). Stop calling tools and synthesize the best possible final answer from the evidence gathered so far."
                    )
                )
                onStatus("Synthesizing final answer…")
                val recovery = invokeModel(workingMessages, false)
                usageAcc.record(recovery.usage?.promptTokens, recovery.usage?.completionTokens)
                val cleaned = stripToolCallMarkup(recovery.text)
                val (prose, parsedActions) = VaultAssistantActions.parseActionsFromAnswer(cleaned)
                actions.addAll(parsedActions)
                return AgentLoopResult(
                    finalText = prose.ifBlank { cleaned },
                    traces = traces,
                    suggestedActions = deduplicateActions(actions),
                    discoveredCitations = discoveredCitations,
                    artifacts = collectedArtifacts,
                    tokenUsage = usageAcc.snapshot(),
                    loopGuardTripped = true
                )
            }

            onStatus("Synthesizing answer…")
        }

        val cleaned = stripToolCallMarkup(lastText)
        val (prose, parsedActions) = VaultAssistantActions.parseActionsFromAnswer(cleaned)
        actions.addAll(parsedActions)
        if (prose.isNotBlank()) onDelta(prose)
        return AgentLoopResult(
            finalText = prose.ifBlank { cleaned },
            traces = traces,
            suggestedActions = deduplicateActions(actions),
            discoveredCitations = discoveredCitations,
            artifacts = collectedArtifacts,
            tokenUsage = usageAcc.snapshot(),
            loopGuardTripped = guardTripped
        )
    }

    /**
     * Legacy/fallback XML `<tool_call>` agent loop (used by local GGUF models or endpoints
     * without native tool schemas), upgraded with [EmreToolLoopGuard] and parallel read-only
     * execution while preserving 100% API compatibility with existing callers and tests.
     */
    suspend fun run(
        context: Context,
        initialMessages: List<AiChatMessage>,
        tools: List<VaultAgentTool>,
        scope: ToolExecutionScope,
        maxIterations: Int = MAX_ITERATIONS,
        toolTimeoutMillis: Long = TOOL_TIMEOUT_MILLIS,
        allowParallelReadOnly: Boolean = true,
        onStatus: suspend (String) -> Unit = {},
        onDelta: suspend (String) -> Unit = {},
        invokeModel: suspend (messages: List<AiChatMessage>, streamToUser: Boolean) -> String
    ): AgentLoopResult {
        val toolMap = tools.associateBy { it.name.lowercase() }
        val workingMessages = initialMessages.toMutableList()
        val traces = ArrayList<VaultToolTrace>()
        val actions = ArrayList<VaultAssistantAction>()
        val discoveredCitations = ArrayList<VaultQaCitation>()
        val collectedArtifacts = ArrayList<EmreChatArtifact>()
        val seenSignatures = HashSet<String>()
        val loopGuard = EmreToolLoopGuard()

        val safeMax = maxIterations.coerceIn(1, MAX_ITERATIONS)
        var lastResponse = ""

        for (step in 0 until safeMax) {
            val isFinalAllowedStep = step == safeMax - 1
            val response = invokeModel(workingMessages, isFinalAllowedStep)
            lastResponse = response

            val calls = if (!isFinalAllowedStep) parseAllToolCalls(response) else emptyList()
            if (calls.isEmpty()) {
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
                    discoveredCitations = discoveredCitations,
                    artifacts = collectedArtifacts
                )
            }

            // Preserve strict duplicate-call guard for single-step retries
            if (calls.size == 1) {
                val call = calls.first()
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
            }

            val runInParallel = allowParallelReadOnly && EmreParallelToolPolicy.canParallelize(calls.map { it.name })
            val results: List<Pair<ParsedToolCall, ToolExecutionResult>> = if (runInParallel) {
                onStatus("Running ${calls.size} tools in parallel…")
                coroutineScope {
                    calls.map { call ->
                        async {
                            call to executeSingleTool(context, toolMap, call.name, call.arguments, scope, toolTimeoutMillis)
                        }
                    }.awaitAll()
                }
            } else {
                calls.map { call ->
                    toolMap[call.name.lowercase()]?.let { onStatus(it.statusLabel) }
                    call to executeSingleTool(context, toolMap, call.name, call.arguments, scope, toolTimeoutMillis)
                }
            }

            workingMessages.add(AiChatMessage("assistant", response))
            val signals = ArrayList<EmreToolLoopGuard.RoundSignal>(results.size)
            val resultBlock = buildString {
                results.forEach { (call, result) ->
                    result.suggestedAction?.let { actions.add(it) }
                    if (result.discoveredCitations.isNotEmpty()) {
                        discoveredCitations.addAll(result.discoveredCitations)
                    }
                    if (result.artifacts.isNotEmpty()) {
                        collectedArtifacts.addAll(result.artifacts)
                    }
                    traces.add(
                        VaultToolTrace(
                            toolName = call.name,
                            argsSummary = call.arguments.toString().take(120),
                            success = result.success,
                            outputPreview = result.content.take(200)
                        )
                    )
                    signals.add(EmreToolLoopGuard.RoundSignal(call.name, result.content, !result.success))
                    appendLine("<tool_result name=\"${call.name}\" success=\"${result.success}\">")
                    appendLine(result.content.take(EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(context).qaToolReadMaxChars)))
                    appendLine("</tool_result>")
                }
            }.trim()

            if (loopGuard.checkAndRecord(signals)) {
                workingMessages.add(
                    AiChatMessage(
                        "user",
                        "$resultBlock\n\nTool loop circuit breaker triggered. Synthesize your final answer now without calling more tools."
                    )
                )
            } else {
                workingMessages.add(AiChatMessage("user", resultBlock))
            }
            onStatus("Synthesizing answer…")
        }

        val cleaned = stripToolCallMarkup(lastResponse)
        val (prose, parsedActions) = VaultAssistantActions.parseActionsFromAnswer(cleaned)
        actions.addAll(parsedActions)
        return AgentLoopResult(
            finalText = prose.ifBlank { cleaned },
            traces = traces,
            suggestedActions = deduplicateActions(actions),
            discoveredCitations = discoveredCitations,
            artifacts = collectedArtifacts
        )
    }

    private suspend fun executeSingleTool(
        context: Context,
        toolMap: Map<String, VaultAgentTool>,
        toolName: String,
        arguments: JSONObject,
        scope: ToolExecutionScope,
        toolTimeoutMillis: Long
    ): ToolExecutionResult {
        val tool = toolMap[toolName.lowercase()]
            ?: return ToolExecutionResult(
                false,
                "Unknown tool '$toolName'. Available tools: ${toolMap.keys.joinToString(", ")}"
            )
        return withTimeoutOrNull(toolTimeoutMillis) {
            runCatching { tool.execute(context, arguments, scope) }
                .getOrElse { err ->
                    ToolExecutionResult(false, "Tool '${tool.name}' failed: ${err.message ?: "unexpected error"}")
                }
        } ?: ToolExecutionResult(false, "Tool '${tool.name}' timed out after ${toolTimeoutMillis / 1000}s.")
    }

    private fun deduplicateActions(actions: List<VaultAssistantAction>): List<VaultAssistantAction> {
        val seen = HashSet<String>()
        return actions.filter { seen.add("${it.type.wire}:${it.payload.lowercase()}") }
    }
}

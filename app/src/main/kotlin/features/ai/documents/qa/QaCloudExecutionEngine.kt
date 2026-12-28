package com.amresalehin.emre.ai.documents.qa

import android.content.Context
import com.amresalehin.emre.ai.agent.AgentLoopResult
import com.amresalehin.emre.ai.agent.ToolExecutionScope
import com.amresalehin.emre.ai.agent.VaultAgentLoop
import com.amresalehin.emre.ai.agent.VaultAgentTool
import com.amresalehin.emre.ai.agent.VaultAssistantActions
import com.amresalehin.emre.ai.chat.EmreToolLoopGuard
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.ai.client.AiToolDefinition
import com.amresalehin.emre.ai.documents.KnowledgeIndexingConfig
import com.amresalehin.emre.ai.documents.VaultAiRequestDraft
import com.amresalehin.emre.ai.documents.VaultQaAnswer
import com.amresalehin.emre.ai.documents.VaultQaCitation
import com.amresalehin.emre.core.preferences.AiConfig

/**
 * Cloud / Ollama streaming execution engine supporting direct chat, native tool-calling ReAct
 * loops, and automatic XML tool fallback for legacy endpoints.
 */
internal object QaCloudExecutionEngine {

    suspend fun executeCloudTurn(
        appCtx: Context,
        remoteConfig: AiConfig,
        tuning: KnowledgeIndexingConfig,
        chatMessages: List<AiChatMessage>,
        activeTools: List<VaultAgentTool>,
        toolScope: ToolExecutionScope,
        citations: List<VaultQaCitation>,
        currentSystemPrompt: () -> String,
        prepareRequest: suspend (
            messages: List<AiChatMessage>,
            modelLabel: String,
            maxTokens: Int,
            agentToolsEnabled: Boolean
        ) -> VaultAiRequestDraft,
        onStatus: suspend (String) -> Unit,
        onDelta: suspend (String) -> Unit
    ): Result<VaultQaAnswer> {
        val label = remoteConfig.modelId.trim().ifBlank { "Cloud LLM" }
        onStatus("Streaming from $label…")
        val loopAttempt = QaPromptBuilder.suspendRunCatching {
            if (activeTools.isEmpty()) {
                val request = prepareRequest(
                    chatMessages,
                    label,
                    tuning.qaMaxResponseTokens,
                    false
                )
                val raw = AiClient.shared.streamChat(
                    config = remoteConfig,
                    messages = request.messages,
                    systemPrompt = request.systemPrompt,
                    temperature = request.temperature,
                    maxTokens = request.maxTokens,
                    onDelta = onDelta
                ).getOrThrow()
                val (cleanAnswer, actions) = VaultAssistantActions.parseActionsFromAnswer(raw)
                AgentLoopResult(
                    finalText = cleanAnswer.ifBlank { raw },
                    traces = emptyList(),
                    suggestedActions = actions,
                    discoveredCitations = emptyList()
                )
            } else {
                val toolDefs = activeTools.map { t ->
                    AiToolDefinition(
                        name = t.name,
                        description = t.description,
                        parametersSchema = t.parametersSchema
                    )
                }
                val nativeAttempt = if (tuning.qaNativeToolsEnabled) {
                    QaPromptBuilder.suspendRunCatching {
                        VaultAgentLoop.runNative(
                            context = appCtx,
                            initialMessages = chatMessages,
                            tools = activeTools,
                            scope = toolScope,
                            maxIterations = tuning.qaMaxAgentIterations,
                            allowParallelReadOnly = tuning.qaParallelReadOnlyTools,
                            loopGuard = EmreToolLoopGuard(),
                            onStatus = onStatus,
                            onDelta = onDelta
                        ) { turnMessages, allowTools ->
                            val request = prepareRequest(
                                turnMessages,
                                label,
                                tuning.qaMaxResponseTokens,
                                allowTools
                            )
                            AiClient.shared.streamChatWithTools(
                                config = remoteConfig,
                                messages = request.messages,
                                tools = if (allowTools) toolDefs else emptyList(),
                                systemPrompt = request.systemPrompt,
                                temperature = request.temperature,
                                maxTokens = request.maxTokens,
                                onDelta = onDelta
                            ).getOrThrow()
                        }
                    }
                } else {
                    Result.failure(IllegalStateException("Native tool calling disabled in settings"))
                }
                nativeAttempt.getOrElse { err ->
                    val msg = err.message.orEmpty().lowercase()
                    val toolSchemaUnsupported = msg.contains("tool") ||
                        msg.contains("function") ||
                        msg.contains("400") ||
                        msg.contains("unsupported")
                    if (!toolSchemaUnsupported) throw err
                    val xmlToolsPrompt = buildString {
                        append(currentSystemPrompt())
                        append("\n\n")
                        append(VaultAgentLoop.buildAgentSystemInstruction(activeTools))
                    }
                    VaultAgentLoop.run(
                        context = appCtx,
                        initialMessages = chatMessages,
                        tools = activeTools,
                        scope = toolScope,
                        maxIterations = tuning.qaMaxAgentIterations,
                        allowParallelReadOnly = tuning.qaParallelReadOnlyTools,
                        onStatus = onStatus,
                        onDelta = onDelta
                    ) { turnMessages, streamToUser ->
                        val request = prepareRequest(
                            turnMessages,
                            label,
                            tuning.qaMaxResponseTokens,
                            true
                        )
                        AiClient.shared.streamChat(
                            config = remoteConfig,
                            messages = request.messages,
                            systemPrompt = xmlToolsPrompt,
                            temperature = request.temperature,
                            maxTokens = request.maxTokens,
                            onDelta = { delta -> if (streamToUser) onDelta(delta) }
                        ).getOrThrow()
                    }
                }
            }
        }
        return loopAttempt.map { res ->
            val mergedCitations = (citations + res.discoveredCitations)
                .distinctBy { it.uri }
                .mapIndexed { idx, c -> c.copy(index = idx + 1) }
            VaultQaAnswer(
                answerText = res.finalText,
                citations = mergedCitations,
                engineLabel = label,
                isExtractiveFallback = false,
                suggestedActions = res.suggestedActions,
                toolTraces = res.traces,
                tokenUsage = res.tokenUsage,
                loopGuardTripped = res.loopGuardTripped,
                artifacts = res.artifacts
            )
        }
    }
}

package com.amresalehin.emre.ai.documents

import com.amresalehin.emre.ai.agent.VaultAssistantAction
import com.amresalehin.emre.ai.agent.VaultToolTrace
import com.amresalehin.emre.ai.chat.EmreChatArtifact
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.client.AiTokenUsage

enum class AskLlmEngineMode(val label: String) {
    AUTO("Auto"),
    CLOUD("Cloud"),
    LOCAL("Local")
}

data class AskLlmEngineSummary(
    val cloudModelLabel: String?,
    val localModelLabel: String?,
    val activeLabel: String,
    val hasAnyLlm: Boolean
)

data class VaultQaCitation(
    val index: Int,
    val title: String,
    val uri: String,
    val localPath: String?,
    val chunkIndex: Int? = null,
    val sectionLabel: String? = null
)

data class VaultQaAnswer(
    val answerText: String,
    val citations: List<VaultQaCitation>,
    val engineLabel: String,
    val isExtractiveFallback: Boolean,
    val suggestedActions: List<VaultAssistantAction> = emptyList(),
    val toolTraces: List<VaultToolTrace> = emptyList(),
    val tokenUsage: AiTokenUsage? = null,
    val loopGuardTripped: Boolean = false,
    val artifacts: List<EmreChatArtifact> = emptyList()
)

data class VaultQaTurn(
    val question: String,
    val answer: VaultQaAnswer
)

/**
 * Semantic request snapshot shown by Ask Emre before a model call.
 * Messages remain role-separated so provider adapters can serialize them correctly.
 */
data class VaultAiRequestDraft(
    val systemPrompt: String,
    val messages: List<AiChatMessage>,
    val modelLabel: String,
    val temperature: Double,
    val maxTokens: Int,
    val vaultGroundingEnabled: Boolean,
    val agentToolsEnabled: Boolean,
    val requestPurpose: String = "Chat response"
) {
    /**
     * Approximate text-only input size. Provider tokenizers, protocol overhead, and image tokens
     * vary, so this is an estimate for the request inspector rather than a billing calculation.
     */
    val estimatedTextInputTokens: Int
        get() = (
            systemPrompt.length +
                messages.sumOf { it.content.length } +
                messages.size * 12 +
                3
            ).div(4).coerceAtLeast(1)

    val attachedImageCount: Int
        get() = messages.sumOf { it.images.size }
}

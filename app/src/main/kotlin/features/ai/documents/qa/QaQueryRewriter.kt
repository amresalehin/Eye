package com.amresalehin.emre.ai.documents.qa

import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.ai.documents.AskEmrePromptProfile
import com.amresalehin.emre.ai.documents.VaultAiRequestDraft
import com.amresalehin.emre.core.preferences.AiConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Rewrites ambiguous multi-turn follow-up questions into standalone retrieval queries using
 * recent conversation context (fast cloud LLM rewrite with deterministic offline fallback).
 */
internal object QaQueryRewriter {

    private val FOLLOW_UP_CUES = setOf(
        "it", "its", "this", "that", "these", "those", "they", "them", "their",
        "he", "she", "his", "her", "more", "above", "previous", "earlier", "same",
        "why", "how", "compare", "expand", "elaborate", "continue", "again", "else"
    )

    private val GREETING_OR_ACK = setOf(
        "hi", "hello", "hey", "thanks", "thank", "ok", "okay", "sure",
        "cool", "great", "nice", "yes", "no", "bye", "yo", "sup"
    )

    suspend fun rewriteQueryForRetrieval(
        cleanQuery: String,
        conversationHistory: List<Pair<String, String>>,
        cloudConfig: AiConfig?,
        systemPrompt: String,
        onRequestReview: suspend (VaultAiRequestDraft) -> VaultAiRequestDraft? = { it }
    ): String {
        if (conversationHistory.isEmpty()) return cleanQuery
        val words = cleanQuery.lowercase(Locale.US)
            .split(QaPromptBuilder.TOKEN_SPLIT_REGEX)
            .filter { it.isNotBlank() }
        if (words.isEmpty() || (words.size <= 2 && words.all { it in GREETING_OR_ACK })) {
            return cleanQuery
        }
        val hasFollowUpCue = words.any { it in FOLLOW_UP_CUES }
        if (!hasFollowUpCue) return cleanQuery

        if (cloudConfig != null) {
            val recentContext = conversationHistory.takeLast(2).joinToString("\n") { (u, a) ->
                "User: ${u.take(200)}\nAssistant: ${a.take(240)}"
            }
            val rewriteMessages = listOf(
                AiChatMessage(
                    role = "user",
                    content = "Conversation:\n$recentContext\n\nFollow-up: $cleanQuery\n\n" +
                        "Rewrite the follow-up into a single self-contained search query (max 15 words, no quotes or commentary):"
                )
            )
            val rewriteDraft = onRequestReview(
                VaultAiRequestDraft(
                    systemPrompt = systemPrompt.trim().ifBlank {
                        AskEmrePromptProfile.RETRIEVAL_REWRITING.defaultPrompt
                    },
                    messages = rewriteMessages,
                    modelLabel = cloudConfig.modelId,
                    temperature = 0.0,
                    maxTokens = 64,
                    vaultGroundingEnabled = false,
                    agentToolsEnabled = false,
                    requestPurpose = "Storage retrieval query rewrite"
                )
            ) ?: throw CancellationException("AI request cancelled before sending")
            val rewritten = withTimeoutOrNull(1_800L) {
                QaPromptBuilder.suspendRunCatching {
                    AiClient.shared.streamChat(
                        config = cloudConfig,
                        messages = rewriteDraft.messages,
                        systemPrompt = rewriteDraft.systemPrompt,
                        temperature = rewriteDraft.temperature,
                        maxTokens = rewriteDraft.maxTokens,
                        onDelta = {}
                    ).getOrNull()
                }.getOrNull()
            }
                ?.lineSequence()
                ?.firstOrNull { it.isNotBlank() }
                ?.trim('"', '\'', ' ')
                ?.take(160)

            if (!rewritten.isNullOrBlank()) {
                return rewritten
            }
        }

        val prevUser = conversationHistory.lastOrNull()?.first.orEmpty()
        val prevTerms = prevUser.lowercase(Locale.US)
            .split(QaPromptBuilder.TOKEN_SPLIT_REGEX)
            .filter { it.length >= 3 && it !in QaPromptBuilder.STOP_WORDS }
            .distinct()
            .take(5)
        return if (prevTerms.isNotEmpty()) {
            "${prevTerms.joinToString(" ")} $cleanQuery"
        } else {
            cleanQuery
        }
    }
}

package com.amresalehin.emregallery.ai.agent

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import com.amresalehin.emregallery.ai.rag.*
import com.amresalehin.emregallery.notes.*

data class GroundedContextChunk(
    val sourceUri: String,
    val title: String,
    val text: String,
    val score: Float,
    val chunkIndex: Int? = null,
    val sectionLabel: String? = null
)

data class CompactedRagPrompt(
    val formattedPrompt: String,
    val includedCitations: List<GroundedContextChunk>,
    val estimatedTokens: Int,
    val contextBudgetTokens: Int
)

/**
 * AnythingLLM Mobile-inspired RAM-scaled prompt budgeting & context compactor for
 * small on-device GGUF models (`LlamaCppBridge`) during multi-source grounded Q&A.
 *
 * Keeps RAG chunks strictly within 35% of the available prompt budget, preserves
 * relevance order, and middle-truncates oversized chunks instead of blowing the KV cache.
 */
object ContextCompactor {

    const val CHARS_PER_TOKEN = 3.5f
    const val RESPONSE_RESERVE_RATIO = 0.35f
    const val CONTEXT_TEXTS_BUDGET_RATIO = 0.35f
    const val MIN_PARTIAL_CHUNK_TOKENS = 48
    const val CONTEXT_SAFETY_MARGIN = 16

    private const val TRUNCATION_MARKER = "\n[...truncated to fit the context window...]\n"

    /**
     * RAM-scaled default context length (matching AnythingLLM Mobile's RAM_TIERS):
     * `< 4 GB -> 512`, `< 6 GB -> 1024`, `>= 6 GB -> 2048`.
     */
    fun recommendContextWindowTokens(totalDeviceRamBytes: Long): Int {
        val gb = totalDeviceRamBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return when {
            gb <= 0.0 -> 1024
            gb < 4.0 -> 512
            gb < 6.0 -> 1024
            else -> 2048
        }
    }

    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        return max(1, floor(text.length / CHARS_PER_TOKEN).toInt())
    }

    fun truncateMiddle(text: String, maxChars: Int, headRatio: Float = 0.7f): String {
        if (maxChars <= 0) return ""
        if (text.length <= maxChars) return text
        if (maxChars <= TRUNCATION_MARKER.length + 16) {
            return text.take(maxChars)
        }
        val available = maxChars - TRUNCATION_MARKER.length
        val headChars = max(8, floor(available * headRatio.coerceIn(0.2f, 0.85f)).toInt())
        val tailChars = max(8, available - headChars)
        return text.take(headChars) + TRUNCATION_MARKER + text.takeLast(tailChars)
    }

    /**
     * Fits ranked RAG chunks into the prompt budget and prepends them to the live user
     * query in `[CONTEXT_START] ... [CONTEXT_END]` format so the system prompt prefix
     * remains static for KV-cache reuse.
     */
    const val HISTORY_BUDGET_RATIO = 0.20f

    fun buildGroundedPrompt(
        userQuery: String,
        rankedChunks: List<GroundedContextChunk>,
        contextWindowTokens: Int = 2048,
        requestedMaxPredictTokens: Int = 512,
        conversationHistory: List<Pair<String, String>> = emptyList()
    ): CompactedRagPrompt {
        val safeWindow = max(256, contextWindowTokens)
        val responseReserve = min(
            requestedMaxPredictTokens,
            max(128, floor(safeWindow * RESPONSE_RESERVE_RATIO).toInt())
        )
        val promptBudget = max(64, safeWindow - responseReserve - CONTEXT_SAFETY_MARGIN)
        val ragBudget = max(64, floor(promptBudget * CONTEXT_TEXTS_BUDGET_RATIO).toInt())

        val selected = ArrayList<GroundedContextChunk>()
        var usedTokens = 0

        for (chunk in rankedChunks.sortedByDescending { it.score }) {
            val cleanText = chunk.text.trim()
            if (cleanText.isEmpty()) continue
            val chunkTokens = estimateTokens(cleanText)
            val remaining = ragBudget - usedTokens
            if (chunkTokens <= remaining) {
                selected.add(chunk.copy(text = cleanText))
                usedTokens += chunkTokens
            } else if (remaining >= MIN_PARTIAL_CHUNK_TOKENS) {
                val allowedChars = floor(remaining * CHARS_PER_TOKEN).toInt()
                val clipped = truncateMiddle(cleanText, allowedChars)
                selected.add(chunk.copy(text = clipped))
                usedTokens += estimateTokens(clipped)
                break
            } else {
                break
            }
        }

        val historyBudget = max(32, floor(promptBudget * HISTORY_BUDGET_RATIO).toInt())
        val recentHistory = ArrayList<Pair<String, String>>()
        if (conversationHistory.isNotEmpty()) {
            var historyTokens = 0
            for ((q, a) in conversationHistory.asReversed()) {
                val cleanQ = q.trim()
                val cleanA = a.trim()
                if (cleanQ.isEmpty() || cleanA.isEmpty()) continue
                val turnTokens = estimateTokens("User: $cleanQ\nAssistant: $cleanA")
                if (historyTokens + turnTokens > historyBudget && recentHistory.isNotEmpty()) break
                recentHistory.add(cleanQ to cleanA)
                historyTokens += turnTokens
            }
            recentHistory.reverse()
        }

        val formatted = if (selected.isEmpty() && recentHistory.isEmpty()) {
            userQuery.trim()
        } else {
            buildString {
                if (selected.isNotEmpty()) {
                    appendLine("[CONTEXT_START]")
                    selected.forEachIndexed { idx, chunk ->
                        val sectionSuffix = chunk.sectionLabel
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { " · $it" }
                            .orEmpty()
                        append("Context ${idx + 1} (${chunk.title}$sectionSuffix): ")
                        appendLine(chunk.text)
                        if (idx < selected.lastIndex) appendLine()
                    }
                    appendLine("[CONTEXT_END]")
                    appendLine()
                }
                if (recentHistory.isNotEmpty()) {
                    appendLine("[CONVERSATION_HISTORY]")
                    recentHistory.forEach { (q, a) ->
                        appendLine("User: $q")
                        appendLine("Assistant: $a")
                    }
                    appendLine("[/CONVERSATION_HISTORY]")
                    appendLine()
                }
                append(userQuery.trim())
            }
        }

        return CompactedRagPrompt(
            formattedPrompt = formatted,
            includedCitations = selected,
            estimatedTokens = estimateTokens(formatted),
            contextBudgetTokens = ragBudget
        )
    }
}

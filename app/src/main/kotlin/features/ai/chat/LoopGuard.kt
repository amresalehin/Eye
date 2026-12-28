package com.amresalehin.emregallery.ai.chat

import com.amresalehin.emregallery.ai.client.*

/**
 * Dual-channel ReAct tool-loop circuit breaker & parallel tool-call policy,
 * ported from PoLang's `ToolLoopGuard` and `ParallelToolCallPolicy` and optimized
 * for Emre's Vault + Gallery + Knowledge Graph + Web tool ecosystem.
 *
 * Detection channels:
 * 1. **Periodic cycle detection**: Checks whether the trailing window of round signatures
 *    (`tool:output.take(120)`) repeats a period `1..maxPeriod` block `>= minRepeats` consecutive
 *    times. Covers both identical retries (`A -> A -> A`) and multi-tool ping-pong cycles
 *    (`A -> B -> A -> B -> A -> B`) while allowing legitimate pagination/refinement where
 *    tool output advances each round.
 * 2. **Consecutive all-error rounds**: Trips when `maxConsecutiveErrorRounds` consecutive rounds
 *    all fail, catching error loops where error text varies slightly between attempts.
 */
class EmreToolLoopGuard(
    private val maxPeriod: Int = DEFAULT_MAX_PERIOD,
    private val minRepeats: Int = DEFAULT_MIN_REPEATS,
    private val maxConsecutiveErrorRounds: Int = DEFAULT_MAX_CONSECUTIVE_ERROR_ROUNDS,
) {
    /** Per-tool execution signal recorded at the end of each ReAct step. */
    data class RoundSignal(
        val tool: String,
        val output: String,
        val isError: Boolean
    )

    private val roundSignatures = mutableListOf<String>()
    private var consecutiveErrorRounds = 0

    var tripped: Boolean = false
        private set

    var trippedReason: String? = null
        private set

    /**
     * Records a completed tool round and evaluates both circuit-breaker channels.
     * Returns `true` when the guard trips and the ReAct loop should stop calling tools.
     */
    fun checkAndRecord(signals: List<RoundSignal>): Boolean {
        if (tripped) return true
        if (signals.isEmpty()) return false

        consecutiveErrorRounds = if (signals.all { it.isError }) {
            consecutiveErrorRounds + 1
        } else {
            0
        }

        val signature = signals.joinToString("|") { signal ->
            "${signal.tool.lowercase()}:${signal.output.trim().take(MAX_OUTPUT_SIGNATURE_CHARS)}"
        }
        roundSignatures += signature

        if (consecutiveErrorRounds >= maxConsecutiveErrorRounds) {
            tripped = true
            trippedReason = CONSECUTIVE_ERRORS_REASON
        } else if (hasRepeatingCycle()) {
            tripped = true
            trippedReason = TRIPPED_REASON
        }
        return tripped
    }

    /** Clears per-turn state before starting a new ReAct run. */
    fun reset() {
        roundSignatures.clear()
        consecutiveErrorRounds = 0
        tripped = false
        trippedReason = null
    }

    private fun hasRepeatingCycle(): Boolean {
        for (period in 1..maxPeriod) {
            val window = period * minRepeats
            if (roundSignatures.size < window) continue
            val tail = roundSignatures.takeLast(window)
            val block = tail.subList(0, period)
            var repeats = true
            for (r in 1 until minRepeats) {
                if (tail.subList(r * period, (r + 1) * period) != block) {
                    repeats = false
                    break
                }
            }
            if (repeats) return true
        }
        return false
    }

    companion object {
        const val DEFAULT_MAX_PERIOD = 3
        const val DEFAULT_MIN_REPEATS = 3
        const val DEFAULT_MAX_CONSECUTIVE_ERROR_ROUNDS = 4
        const val MAX_OUTPUT_SIGNATURE_CHARS = 120

        const val TRIPPED_REASON = "tool_loop_guard_tripped"
        const val CONSECUTIVE_ERRORS_REASON = "tool_consecutive_errors_tripped"
        const val MAX_ITERATIONS_REASON = "max_iterations_reached"
    }
}

/**
 * Thrown or surfaced when an agent run hits a loop circuit breaker or iteration ceiling.
 */
class EmreAgentLoopStuckException(
    val reasonCode: String,
    message: String
) : Exception(message)

/**
 * Parallel execution policy for multi-tool ReAct turns.
 *
 * When the model emits 2+ tool calls in a single turn and every tool is side-effect-free
 * (read-only), Emre executes them concurrently via structured concurrency to cut latency.
 * Any batch containing a write/OS-action tool runs strictly sequentially.
 */
object EmreParallelToolPolicy {

    val READ_ONLY_TOOLS: Set<String> = setOf(
        "vault_search",
        "vault_read_file",
        "web_search",
        "web_fetch",
        "graph_query",
        "recall_memories",
        "deep_research",
        "gallery_search",
        "gallery_refine_search",
        "gallery_list_people",
        "gallery_analytics",
        "gallery_cleanup_plan",
        "browser_extract_page"
    )

    fun canParallelize(
        toolNames: List<String>,
        allowedTools: Set<String> = READ_ONLY_TOOLS
    ): Boolean = allowedTools.isNotEmpty() &&
        toolNames.size >= 2 &&
        toolNames.all { it.trim().lowercase() in allowedTools }
}

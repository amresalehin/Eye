package com.amresalehin.emregallery.ai.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import com.amresalehin.emregallery.ai.client.*

/**
 * Thread-safe per-turn token usage accumulator across multi-step ReAct rounds,
 * ported from PoLang's `TurnUsageAccumulator`.
 */
class EmreTurnUsageAccumulator {
    private val prompt = AtomicInteger(0)
    private val completion = AtomicInteger(0)

    val promptTokens: Int get() = prompt.get()
    val completionTokens: Int get() = completion.get()
    val totalTokens: Int get() = promptTokens + completionTokens

    fun record(inputTokens: Int?, outputTokens: Int?) {
        if (inputTokens != null && inputTokens > 0) prompt.addAndGet(inputTokens)
        if (outputTokens != null && outputTokens > 0) completion.addAndGet(outputTokens)
    }

    fun snapshot(): AiTokenUsage? {
        val p = promptTokens
        val c = completionTokens
        return if (p == 0 && c == 0) null else AiTokenUsage(promptTokens = p, completionTokens = c)
    }

    fun reset() {
        prompt.set(0)
        completion.set(0)
    }
}

/**
 * Smooth token streaming pacing controller, ported from PoLang's `StreamingPacingController`
 * and tuned for snappy Latin + CJK + Indic rendering in Jetpack Compose.
 *
 * Decouples bursty network SSE packets from UI state updates by advancing visible text on a
 * steady cadence with subtle micro-pauses after sentence punctuation and newlines.
 */
class EmreStreamingPacingController(
    private val scope: CoroutineScope,
    private val baseCharMs: Long = DEFAULT_BASE_CHAR_MS,
    private val punctPauseMs: Long = DEFAULT_PUNCT_PAUSE_MS,
    private val linePauseMs: Long = DEFAULT_LINE_PAUSE_MS,
    private val chunkSize: Int = DEFAULT_CHUNK_SIZE,
    private val onPaced: (visibleText: String, cursorVisible: Boolean) -> Unit
) {
    @Volatile
    private var latestFullText: String = ""
    private var shownLength: Int = 0
    @Volatile
    private var finished: Boolean = false
    private var loopJob: Job? = null

    fun start() {
        loopJob?.cancel()
        finished = false
        latestFullText = ""
        shownLength = 0
        loopJob = scope.launch { paceLoop() }
    }

    fun onTextSnapshot(fullText: String) {
        val prev = latestFullText
        if (fullText == prev) return
        val isContinuousGrowth = fullText.length > prev.length && fullText.startsWith(prev)
        latestFullText = fullText
        if (!isContinuousGrowth) {
            shownLength = 0
        }
    }

    fun reset() {
        latestFullText = ""
        shownLength = 0
    }

    fun finish() {
        finished = true
        loopJob?.cancel()
        loopJob = null
        val full = latestFullText
        if (full.isNotEmpty()) {
            shownLength = full.length
            onPaced(full, false)
        }
    }

    private suspend fun paceLoop() {
        while (scope.isActive && !finished) {
            val full = latestFullText
            val target = full.length
            if (target == 0) {
                delay(IDLE_POLL_MS)
                continue
            }
            if (shownLength < target) {
                val nextEnd = computeNextChunkEnd(full, shownLength, target)
                delay(computeDelayMs(full, shownLength, nextEnd))
                shownLength = nextEnd
                onPaced(full.substring(0, shownLength), true)
            } else {
                delay(IDLE_POLL_MS)
            }
        }
    }

    private fun computeNextChunkEnd(full: String, start: Int, target: Int): Int {
        if (start >= target) return start
        val c = full[start]
        if (c in PUNCT_CHARS || c.isWhitespace()) return start + 1
        // Accelerate gracefully when network buffer is far ahead so long outputs never lag behind.
        val backlog = target - start
        val adaptiveStep = when {
            backlog > 240 -> chunkSize * 4
            backlog > 100 -> chunkSize * 2
            else -> chunkSize
        }
        return min(start + adaptiveStep, target)
    }

    private fun computeDelayMs(full: String, start: Int, end: Int): Long {
        var ms = baseCharMs * (end - start).coerceAtMost(chunkSize)
        if (start > 0) {
            val prev = full[start - 1]
            if (prev in PUNCT_CHARS) ms += punctPauseMs
            else if (prev == '\n') ms += linePauseMs
        }
        return ms
    }

    companion object {
        const val DEFAULT_BASE_CHAR_MS = 18L
        const val DEFAULT_PUNCT_PAUSE_MS = 60L
        const val DEFAULT_LINE_PAUSE_MS = 110L
        const val DEFAULT_CHUNK_SIZE = 3
        const val IDLE_POLL_MS = 32L

        private val PUNCT_CHARS = setOf('.', ',', '?', '!', ':', ';', '。', '，', '？', '！', '：', '；', '।')
    }
}

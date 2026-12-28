package com.amresalehin.emregallery.ai.chat

import org.json.JSONArray
import org.json.JSONObject
import com.amresalehin.emregallery.ai.client.*

/**
 * Four-slot rolling conversation summary, ported from PoLang's `SessionCompaction` /
 * `CompactionSlots` and adapted to Emre's zero-extra-dependency `org.json` stack.
 *
 * Instead of hard-dropping old turns when history exceeds the context budget, older turns
 * are folded additively into four structured slots:
 * - [intent]: current user goal
 * - [decisions]: confirmed decisions and preferences
 * - [todos]: unresolved tasks or follow-ups
 * - [entities]: exact URIs (`content://`, `file://`, `vault://`), people, dates, and numbers
 */
data class EmreCompactionSlots(
    val intent: String = "",
    val decisions: List<String> = emptyList(),
    val todos: List<String> = emptyList(),
    val entities: List<String> = emptyList()
) {
    /**
     * Additive incremental merge (`v(n+1) = old.merge(newer)`):
     * - Non-blank `intent` replaces old intent; blank keeps old.
     * - List slots append new items while preserving order and deduplicating.
     */
    fun merge(newer: EmreCompactionSlots): EmreCompactionSlots = EmreCompactionSlots(
        intent = newer.intent.trim().ifBlank { intent },
        decisions = (decisions + newer.decisions.map { it.trim() }.filter { it.isNotEmpty() }).distinct(),
        todos = (todos + newer.todos.map { it.trim() }.filter { it.isNotEmpty() }).distinct(),
        entities = (entities + newer.entities.map { it.trim() }.filter { it.isNotEmpty() }).distinct()
    )

    fun isEmpty(): Boolean =
        intent.isBlank() && decisions.isEmpty() && todos.isEmpty() && entities.isEmpty()

    /** Renders non-empty slots for fresh system-prompt injection (never mutates raw history). */
    fun render(): String = buildString {
        if (intent.isNotBlank()) appendLine("Session intent: $intent")
        if (decisions.isNotEmpty()) {
            appendLine("Confirmed decisions:")
            decisions.forEach { appendLine("- $it") }
        }
        if (todos.isNotEmpty()) {
            appendLine("Open tasks:")
            todos.forEach { appendLine("- $it") }
        }
        if (entities.isNotEmpty()) {
            appendLine("Key entities, dates & URIs:")
            entities.forEach { appendLine("- $it") }
        }
    }.trimEnd()

    fun toJson(): JSONObject = JSONObject().apply {
        put("intent", intent)
        put("decisions", JSONArray(decisions))
        put("todos", JSONArray(todos))
        put("entities", JSONArray(entities))
    }

    companion object {
        fun fromJson(obj: JSONObject): EmreCompactionSlots = EmreCompactionSlots(
            intent = obj.optString("intent", "").trim(),
            decisions = readStringList(obj.optJSONArray("decisions")),
            todos = readStringList(obj.optJSONArray("todos")),
            entities = readStringList(obj.optJSONArray("entities"))
        )

        private fun readStringList(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "").trim()
                if (item.isNotEmpty()) out.add(item)
            }
            return out.distinct()
        }
    }
}

/**
 * Versioned persisted rolling summary for a chat session.
 */
data class EmreSessionCompaction(
    val version: Int,
    val slots: EmreCompactionSlots,
    val compactedUpToTurnIndex: Int,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    fun encode(): String = JSONObject().apply {
        put("version", version)
        put("slots", slots.toJson())
        put("compactedUpToTurnIndex", compactedUpToTurnIndex)
        put("createdAtMillis", createdAtMillis)
    }.toString()

    companion object {
        /** Decodes persisted JSON safely; returns `null` on corruption so chat is never blocked. */
        fun decode(raw: String?): EmreSessionCompaction? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val root = JSONObject(raw)
                val slotsObj = root.optJSONObject("slots") ?: return@runCatching null
                EmreSessionCompaction(
                    version = root.optInt("version", 1),
                    slots = EmreCompactionSlots.fromJson(slotsObj),
                    compactedUpToTurnIndex = root.optInt("compactedUpToTurnIndex", 0),
                    createdAtMillis = root.optLong("createdAtMillis", 0L)
                )
            }.getOrNull()
        }
    }
}

/**
 * Prompt builder for semantic-preserving 4-slot rolling compaction, ported from PoLang's
 * `CompactionPrompt`. Explicitly protects URIs, dates/numbers, and negative constraints
 * ("don't include X") from being lost or inverted during summarization.
 */
object EmreCompactionPrompt {
    fun build(
        previous: EmreSessionCompaction?,
        turnsToCompact: List<Pair<String, String>>
    ): String = buildString {
        appendLine("You are a conversation memory compactor. Compress the following earlier chat turns into a compact structured summary so later turns retain full context.")
        appendLine()
        appendLine("Output ONLY valid JSON with exactly these four keys:")
        appendLine("""{"intent": string, "decisions": [string], "todos": [string], "entities": [string]}""")
        appendLine()
        appendLine("Mandatory semantic preservation rules:")
        appendLine("- Preserve file paths, vault URIs, and media URIs (content://, file://, vault://, media://) verbatim.")
        appendLine("- Preserve exact dates, numbers, counts, and model/tool names verbatim.")
        appendLine("- Preserve negative constraints with their negation words intact (e.g. 'do not include screenshots', 'exclude 2023').")
        appendLine("- intent: 1 concise sentence capturing the user's goal; decisions: agreed choices; todos: unfinished items; entities: key people, places, files, dates.")
        appendLine("- Use empty string or empty array when a slot has no grounded information; never fabricate details.")

        val prevRendered = previous?.slots?.render().orEmpty()
        if (prevRendered.isNotBlank()) {
            appendLine()
            appendLine("Previous summary (incrementally update without dropping still-valid facts):")
            appendLine(prevRendered)
        }

        appendLine()
        appendLine("Earlier turns to compact:")
        turnsToCompact.forEachIndexed { idx, (userText, assistantText) ->
            appendLine("Turn ${idx + 1}:")
            appendLine("  User: ${userText.trim().take(600)}")
            appendLine("  Assistant: ${assistantText.trim().take(800)}")
        }
    }.trimEnd()
}

/** Injectable summary generator (production calls `CustomAiClient`; unit tests inject fakes). */
fun interface EmreSummaryGenerator {
    suspend fun generate(promptText: String): EmreCompactionSlots
}

/**
 * Rolling session compactor ported from PoLang's `SessionCompactor`.
 *
 * Selects turns outside the active recent-turn window once estimated token count exceeds
 * [triggerBudgetTokens], summarizes them into [EmreCompactionSlots], and merges them
 * incrementally with [previous]. Never mutates raw history and silently returns [previous]
 * if summarization fails so memory maintenance never blocks a live chat turn.
 */
class EmreSessionCompactor(
    private val generator: EmreSummaryGenerator,
    private val triggerBudgetTokens: Int = DEFAULT_TRIGGER_BUDGET_TOKENS,
    private val protectedRecentTurns: Int = DEFAULT_PROTECTED_RECENT_TURNS
) {
    /**
     * Returns the older turns eligible for compaction, or empty if history fits within budget.
     */
    fun selectCandidates(
        history: List<Pair<String, String>>,
        alreadyCompactedUpTo: Int = 0
    ): List<Pair<String, String>> {
        if (history.size <= protectedRecentTurns) return emptyList()
        val totalTokens = history.sumOf { (u, a) -> estimateTokens(u) + estimateTokens(a) }
        if (totalTokens <= triggerBudgetTokens) return emptyList()

        val candidateEnd = (history.size - protectedRecentTurns).coerceAtLeast(0)
        val start = alreadyCompactedUpTo.coerceIn(0, candidateEnd)
        if (start >= candidateEnd) return emptyList()
        return history.subList(start, candidateEnd)
    }

    /**
     * Runs incremental rolling compaction when needed. Returns the updated [EmreSessionCompaction],
     * or [previous] unchanged if no compaction is required or generation fails.
     */
    suspend fun maybeCompact(
        history: List<Pair<String, String>>,
        previous: EmreSessionCompaction? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): EmreSessionCompaction? {
        val alreadyUpTo = previous?.compactedUpToTurnIndex ?: 0
        val candidates = selectCandidates(history, alreadyUpTo)
        if (candidates.isEmpty()) return previous

        val prompt = EmreCompactionPrompt.build(previous, candidates)
        val generated = runCatching { generator.generate(prompt) }.getOrNull() ?: return previous
        if (generated.isEmpty()) return previous

        val merged = previous?.slots?.merge(generated) ?: generated
        return EmreSessionCompaction(
            version = (previous?.version ?: 0) + 1,
            slots = merged,
            compactedUpToTurnIndex = alreadyUpTo + candidates.size,
            createdAtMillis = nowMillis
        )
    }

    companion object {
        const val DEFAULT_TRIGGER_BUDGET_TOKENS = 2_400
        const val DEFAULT_PROTECTED_RECENT_TURNS = 4
        private const val CHARS_PER_TOKEN = 3.5

        fun estimateTokens(text: String): Int {
            if (text.isBlank()) return 0
            return (text.length / CHARS_PER_TOKEN).toInt().coerceAtLeast(1)
        }

        /** Parses a raw LLM JSON response (stripping markdown fences if present) into slots. */
        fun parseSlotsFromRawResponse(raw: String): EmreCompactionSlots? {
            val cleaned = raw.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return runCatching {
                EmreCompactionSlots.fromJson(JSONObject(cleaned.substring(start, end + 1)))
            }.getOrNull()
        }
    }
}

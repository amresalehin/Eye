package com.amresalehin.emre.ai.connections

import android.content.Context
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.Locale

internal object ConnectionEntityDeduplicator {

    private val DEDUP_NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
    private val DEDUP_WHITESPACE_REGEX = Regex("\\s+")

    private val DEDUPLICABLE_KINDS = setOf(
        GraphNodeKind.CONCEPT,
        GraphNodeKind.PERSON,
        GraphNodeKind.LOCATION,
        GraphNodeKind.EVENT
    )

    suspend fun deduplicateEntitiesWithEmbeddings(
        context: Context,
        similarityThreshold: Float = 0.88f,
        maxEntitiesPerKind: Int = Int.MAX_VALUE,
        beforeEachBatch: suspend () -> Unit = {},
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val store = KnowledgeGraphStore.getInstance(appCtx)
        // Uncapped + RAM-efficient: 4-column lightweight projection + SQLite GROUP BY degree map
        val allStubs = store.getAllEntityDedupStubs()
        val degreeById = store.getEntityDegrees()

        val aliasToCanonical = LinkedHashMap<String, String>()
        val byKind = allStubs
            .filter { it.kind in DEDUPLICABLE_KINDS && it.label.trim().length >= 3 }
            .groupBy { it.kind }
        val totalEntities = byKind.values
            .filter { it.size >= 2 }
            .sumOf { minOf(it.size, maxEntitiesPerKind) }
            .coerceAtLeast(1)
        var completedSteps = 0

        for ((_, group) in byKind) {
            if (group.size < 2) continue
            currentCoroutineContext().ensureActive()
            val sorted = group
                .sortedWith(
                    compareByDescending<EntityDedupStub> { degreeById[it.id] ?: 0 }
                        .thenByDescending { it.label.length }
                )
                .let { if (maxEntitiesPerKind < it.size) it.take(maxEntitiesPerKind) else it }

            // Pass 1: Fast lexical stem/punctuation normalization across ALL entities
            val lexicalCanonicalByNorm = HashMap<String, EntityDedupStub>(sorted.size)
            val survivors = ArrayList<EntityDedupStub>(sorted.size)
            for ((entityIndex, entity) in sorted.withIndex()) {
                if (entityIndex % 16 == 0) {
                    currentCoroutineContext().ensureActive()
                    beforeEachBatch()
                }
                val norm = normalizeForDedup(entity.label)
                if (norm.length >= 3) {
                    val existing = lexicalCanonicalByNorm[norm]
                    if (existing != null && existing.id != entity.id) {
                        aliasToCanonical[entity.id] = existing.id
                    } else {
                        lexicalCanonicalByNorm[norm] = entity
                        survivors.add(entity)
                    }
                }
                completedSteps++
                if (completedSteps % 4 == 0 || completedSteps >= totalEntities) {
                    onProgress(completedSteps.coerceAtMost(totalEntities), totalEntities)
                }
            }

            // Pass 2: Streaming chunked LLM semantic alias deduplication (covers all survivors in O(40)-RAM windows)
            if (survivors.size >= 2 && ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)) {
                for (window in survivors.chunked(40)) {
                    if (window.size < 2) continue
                    currentCoroutineContext().ensureActive()
                    beforeEachBatch()
                    val prompt = buildString {
                        appendLine("Identify duplicate or synonymous entities in the list below that refer to the exact same concept/person/place.")
                        appendLine("Return ONLY a JSON array of [aliasIndex, canonicalIndex] integer pairs (prefer the lower index as canonical). Return [] if none.")
                        window.forEachIndexed { idx, ent -> appendLine("[$idx] ${ent.label}") }
                    }
                    val completion = ConnectionGraphAiEngine.completePrompt(
                        context = appCtx,
                        systemPrompt = "You are a strict entity deduplicator. Output ONLY a JSON array of [aliasIndex, canonicalIndex] pairs.",
                        userPrompt = prompt,
                        maxTokens = 400,
                        temperature = 0.05,
                        expectJson = true
                    )
                    if (completion != null) {
                        val raw = completion.text
                        val st = raw.indexOf('[')
                        val en = raw.lastIndexOf(']')
                        if (st >= 0 && en > st) {
                            val arr = runCatching { JSONArray(raw.substring(st, en + 1)) }.getOrNull()
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val pair = arr.optJSONArray(i) ?: continue
                                    if (pair.length() < 2) continue
                                    val aliasIdx = pair.optInt(0, -1)
                                    val canonIdx = pair.optInt(1, -1)
                                    if (aliasIdx in window.indices && canonIdx in window.indices && aliasIdx != canonIdx) {
                                        aliasToCanonical[window[aliasIdx].id] = window[canonIdx].id
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        onProgress(totalEntities, totalEntities)

        if (aliasToCanonical.isEmpty()) return@withContext 0
        withContext(Dispatchers.IO) {
            store.mergeEntities(aliasToCanonical)
        }
    }

    private fun normalizeForDedup(raw: String): String {
        val cleaned = DEDUP_WHITESPACE_REGEX.replace(
            DEDUP_NON_ALNUM_REGEX.replace(raw.lowercase(Locale.ROOT), " "),
            " "
        ).trim()
        return if (cleaned.length > 4 && cleaned.endsWith("s") && !cleaned.endsWith("ss")) {
            cleaned.dropLast(1)
        } else {
            cleaned
        }
    }
}

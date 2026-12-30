package com.amresalehin.emre.ai.connections

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.Locale
import kotlin.math.min

/**
 * Graphiti-style 3-Tier Entity Resolution Ladder:
 * - **Tier 1 (Exact Lexical + Stem)**: Fast O(N) exact match after punctuation/plural normalization.
 * - **Tier 2 (MinHash 3-Gram LSH + Acronym Blocking)**: Blocks candidate pairs across the entire
 *   graph in near-linear time (no arbitrary `chunked(40)` boundary misses), auto-merges pairs with
 *   3-gram Jaccard `>= 0.90` (guarded against conflicting numeric version tokens like "Python 3.11"
 *   vs "Python 3.12"), and routes the ambiguous gray zone (`0.42..0.89` or acronym matches) to Tier 3.
 * - **Tier 3 (Ambiguous-Band Pairwise Batch LLM Verifier)**: Evaluates ONLY blocked gray-zone pairs
 *   in compact batches and resolves transitive merges via degree-prioritized Union-Find.
 */
internal object ConnectionEntityDeduplicator {

    private val DEDUP_NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
    private val DEDUP_WHITESPACE_REGEX = Regex("\\s+")
    private val DIGIT_TOKEN_REGEX = Regex("\\d+(?:\\.\\d+)*")

    private const val MINHASH_PERMS = 64
    private const val LSH_BANDS = 16
    private const val LSH_ROWS = 4 // 16 * 4 = 64
    private const val AUTO_MERGE_JACCARD = 0.90f
    private const val GRAY_ZONE_JACCARD_MIN = 0.42f
    private const val LLM_PAIR_BATCH_SIZE = 25

    // Deterministic universal hash coefficients for 64 MinHash permutations (odd multipliers)
    private val HASH_A = IntArray(MINHASH_PERMS) { i -> ((i * 2654435761L + 1013904223L) or 1L).toInt() }
    private val HASH_B = IntArray(MINHASH_PERMS) { i -> (i * 1664525L + 374761393L).toInt() }

    private val DEDUPLICABLE_KINDS = setOf(
        GraphNodeKind.CONCEPT,
        GraphNodeKind.PERSON,
        GraphNodeKind.LOCATION,
        GraphNodeKind.EVENT
    )

    internal data class CandidatePair(
        val canonicalIdx: Int,
        val aliasIdx: Int,
        val jaccard: Float,
        val isAcronymCandidate: Boolean
    )

    internal data class Tier2BlockingResult(
        val autoMergePairs: List<Pair<Int, Int>>,
        val ambiguousPairs: List<CandidatePair>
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

            // Tier 1: Fast lexical stem/punctuation normalization across ALL entities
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

            if (survivors.size < 2) continue

            // Tier 2: MinHash 3-gram LSH + Acronym blocking + Jaccard >= 0.90 auto-merge
            val labels = survivors.map { it.label }
            val blocking = blockAndClassifyCandidates(labels)
            val confirmedMerges = ArrayList<Pair<Int, Int>>(blocking.autoMergePairs)

            // Tier 3: Ambiguous gray-zone pairwise LLM verification (only blocked pairs, never blind chunks)
            if (blocking.ambiguousPairs.isNotEmpty() && ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)) {
                for (pairBatch in blocking.ambiguousPairs.chunked(LLM_PAIR_BATCH_SIZE)) {
                    currentCoroutineContext().ensureActive()
                    beforeEachBatch()
                    val prompt = buildString {
                        appendLine("Decide which candidate pairs refer to the EXACT same real-world concept, person, organization, or place.")
                        appendLine("Never merge distinct versions/years/numbers (e.g. Python 3.11 vs 3.12) or merely related topics.")
                        appendLine("Return ONLY a JSON array of integer pair indices that are true duplicates (e.g. [0, 3]). Return [] if none.")
                        pairBatch.forEachIndexed { idx, p ->
                            appendLine("[$idx] \"${survivors[p.canonicalIdx].label}\" <-> \"${survivors[p.aliasIdx].label}\"")
                        }
                    }
                    val completion = ConnectionGraphAiEngine.completePrompt(
                        context = appCtx,
                        systemPrompt = "You are a strict entity resolution judge. Output ONLY a JSON array of duplicate pair indices.",
                        userPrompt = prompt,
                        maxTokens = 256,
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
                                    val pairIdx = arr.optInt(i, -1)
                                    if (pairIdx in pairBatch.indices) {
                                        val p = pairBatch[pairIdx]
                                        confirmedMerges.add(p.canonicalIdx to p.aliasIdx)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Transitive Union-Find resolution favoring lower index (higher degree -> longer label)
            if (confirmedMerges.isNotEmpty()) {
                val parent = IntArray(survivors.size) { it }
                fun find(x: Int): Int {
                    var curr = x
                    while (parent[curr] != curr) {
                        parent[curr] = parent[parent[curr]]
                        curr = parent[curr]
                    }
                    return curr
                }
                for ((a, b) in confirmedMerges) {
                    val ra = find(a)
                    val rb = find(b)
                    if (ra != rb) {
                        // Keep the smaller index (higher degree, then longer label) as canonical root
                        if (ra < rb) parent[rb] = ra else parent[ra] = rb
                    }
                }
                for (i in survivors.indices) {
                    val root = find(i)
                    if (root != i) {
                        aliasToCanonical[survivors[i].id] = survivors[root].id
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

    /**
     * Pure-Kotlin Tier 2 candidate blocking & classification (fully unit-testable without Android/AI):
     * 1. Builds character 3-gram shingles + 64-perm MinHash + 16x4 LSH buckets.
     * 2. Also buckets by acronym/initialism keys and dominant content tokens.
     * 3. Guards against conflicting numeric version tokens (e.g. "Python 3.11" vs "Python 3.12").
     * 4. Auto-merges at 3-gram Jaccard `>= 0.90`, routes `0.42..0.89` & acronym pairs to Tier 3.
     */
    internal fun blockAndClassifyCandidates(labels: List<String>): Tier2BlockingResult {
        val n = labels.size
        if (n < 2) return Tier2BlockingResult(emptyList(), emptyList())

        val norms = Array(n) { normalizeForDedup(labels[it]) }
        val shingles = Array(n) { charNGrams(norms[it], 3) }
        val signatures = Array(n) { computeMinHashSignature(shingles[it]) }
        val numbers = Array(n) { extractNumericTokens(labels[it]) }
        val acronyms = Array(n) { buildInitialism(norms[it]) }

        // LSH banding buckets: band -> bucketHash -> list of entity indices
        val candidatePairs = LinkedHashSet<Long>()
        for (band in 0 until LSH_BANDS) {
            val buckets = HashMap<Int, ArrayList<Int>>()
            val base = band * LSH_ROWS
            for (i in 0 until n) {
                if (shingles[i].isEmpty()) continue
                var h = 17
                for (r in 0 until LSH_ROWS) {
                    h = 31 * h + signatures[i][base + r]
                }
                buckets.getOrPut(h) { ArrayList(2) }.add(i)
            }
            for ((_, bucket) in buckets) {
                if (bucket.size < 2) continue
                val cap = min(bucket.size, 24)
                for (a in 0 until cap) {
                    for (b in (a + 1) until cap) {
                        val u = bucket[a]
                        val v = bucket[b]
                        val lo = min(u, v)
                        val hi = if (lo == u) v else u
                        candidatePairs.add((lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL))
                    }
                }
            }
        }

        // Acronym & initialism blocking (e.g., "NVDA" <-> "NVIDIA", "IAS" <-> "Indian Administrative Service")
        val acronymBuckets = HashMap<String, ArrayList<Int>>()
        for (i in 0 until n) {
            val compact = norms[i].replace(" ", "")
            if (compact.length in 2..6 && !norms[i].contains(' ')) {
                acronymBuckets.getOrPut(compact) { ArrayList(2) }.add(i)
            }
            val init = acronyms[i]
            if (init.length in 2..6) {
                acronymBuckets.getOrPut(init) { ArrayList(2) }.add(i)
            }
            // Consonant skeleton for corporate tickers like NVDA <-> NVIDIA
            val cons = consonantSkeleton(compact)
            if (cons.length in 3..5) {
                acronymBuckets.getOrPut("c:$cons") { ArrayList(2) }.add(i)
            }
        }
        for ((_, bucket) in acronymBuckets) {
            if (bucket.size < 2) continue
            val cap = min(bucket.size, 16)
            for (a in 0 until cap) {
                for (b in (a + 1) until cap) {
                    val u = bucket[a]
                    val v = bucket[b]
                    val lo = min(u, v)
                    val hi = if (lo == u) v else u
                    candidatePairs.add((lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL))
                }
            }
        }

        val autoMerges = ArrayList<Pair<Int, Int>>()
        val ambiguous = ArrayList<CandidatePair>()

        for (packed in candidatePairs) {
            val lo = (packed ushr 32).toInt()
            val hi = (packed and 0xFFFFFFFFL).toInt()
            if (lo == hi || lo !in 0 until n || hi !in 0 until n) continue
            // Strict numeric version guard: never merge "Python 3.11" with "Python 3.12"
            if (hasConflictingNumbers(numbers[lo], numbers[hi])) continue

            val jaccard = jaccardSimilarity(shingles[lo], shingles[hi])
            val isAcronym = isAcronymMatch(norms[lo], acronyms[lo], norms[hi], acronyms[hi])
            if (jaccard >= AUTO_MERGE_JACCARD) {
                autoMerges.add(lo to hi)
            } else if (jaccard >= GRAY_ZONE_JACCARD_MIN || isAcronym) {
                ambiguous.add(
                    CandidatePair(
                        canonicalIdx = lo,
                        aliasIdx = hi,
                        jaccard = jaccard,
                        isAcronymCandidate = isAcronym
                    )
                )
            }
        }

        ambiguous.sortByDescending { if (it.isAcronymCandidate) it.jaccard + 0.25f else it.jaccard }
        return Tier2BlockingResult(autoMergePairs = autoMerges, ambiguousPairs = ambiguous)
    }

    internal fun charNGrams(text: String, n: Int = 3): Set<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptySet()
        if (clean.length <= n) return setOf(clean)
        val out = HashSet<String>(clean.length)
        for (i in 0..(clean.length - n)) {
            out.add(clean.substring(i, i + n))
        }
        return out
    }

    internal fun jaccardSimilarity(a: Set<String>, b: Set<String>): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        var inter = 0
        val (small, large) = if (a.size <= b.size) a to b else b to a
        for (item in small) {
            if (item in large) inter++
        }
        val union = a.size + b.size - inter
        return if (union <= 0) 0f else inter.toFloat() / union.toFloat()
    }

    private fun computeMinHashSignature(shingles: Set<String>): IntArray {
        val sig = IntArray(MINHASH_PERMS) { Int.MAX_VALUE }
        if (shingles.isEmpty()) return sig
        for (shingle in shingles) {
            val h = shingle.hashCode()
            for (p in 0 until MINHASH_PERMS) {
                val permuted = (HASH_A[p] * h + HASH_B[p]) and Int.MAX_VALUE
                if (permuted < sig[p]) sig[p] = permuted
            }
        }
        return sig
    }

    private fun extractNumericTokens(raw: String): Set<String> =
        DIGIT_TOKEN_REGEX.findAll(raw).map { it.value }.toHashSet()

    private fun hasConflictingNumbers(a: Set<String>, b: Set<String>): Boolean {
        if (a.isEmpty() && b.isEmpty()) return false
        return a != b
    }

    private fun buildInitialism(norm: String): String {
        val parts = norm.split(' ').filter { it.isNotBlank() }
        if (parts.size < 2) return ""
        return parts.joinToString("") { it.first().toString() }
    }

    private fun consonantSkeleton(compact: String): String =
        compact.filter { it !in "aeiou" }

    private fun isAcronymMatch(normA: String, initA: String, normB: String, initB: String): Boolean {
        val compA = normA.replace(" ", "")
        val compB = normB.replace(" ", "")
        if (compA.length >= 2 && compA == initB) return true
        if (compB.length >= 2 && compB == initA) return true
        val consA = consonantSkeleton(compA)
        val consB = consonantSkeleton(compB)
        return consA.length in 3..5 && consA == consB && compA != compB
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

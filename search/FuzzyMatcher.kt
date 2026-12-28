package com.amresalehin.emregallery.search

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * Lightweight, allocation-minimal fuzzy matcher supporting:
 * - Exact, prefix, and substring matches (highest rank)
 * - Latin diacritic folding (e.g. "cafe" -> "café", "sao paulo" -> "São Paulo")
 *   while preserving non-Latin scripts (Bengali, Devanagari, CJK, etc.) intact
 * - Multi-word out-of-order token matching
 * - Typo-tolerant Optimal String Alignment (Damerau-Levenshtein) distance
 *   including adjacent transpositions (e.g. "mounatin" -> "mountain", "bech" -> "beach")
 * - Typo-tolerant prefix matching (e.g. "scrensho" -> "screenshots")
 * - Initial-anchored subsequence matching (e.g. "mntn" -> "mountain")
 *
 * Short tokens (1-3 chars) require exact/prefix/substring matches to avoid noisy false positives.
 */
object FuzzySearchMatcher {

    private const val SCRATCH_CAPACITY = 65

    private class PreparedQuery(
        val raw: String,
        val normalized: String,
        val tokens: List<String>
    )

    @Volatile
    private var lastPreparedQuery: PreparedQuery? = null

    private val dlScratch: ThreadLocal<Array<IntArray>> =
        ThreadLocal.withInitial { Array(3) { IntArray(SCRATCH_CAPACITY) } }

    /** Returns true if [target] matches [query] either directly or fuzzily. */
    fun matches(target: String?, query: String): Boolean = score(target, query) > 0

    /** Returns true if any non-blank field in [fields] matches [query]. */
    fun matchesAny(query: String, vararg fields: String?): Boolean {
        val prepared = prepareQuery(query) ?: return true
        for (field in fields) {
            if (scorePrepared(field, prepared) > 0) return true
        }
        return false
    }

    /** Returns the highest fuzzy match score across [fields], or 0 if none match. */
    fun bestScore(query: String, vararg fields: String?): Int {
        val prepared = prepareQuery(query) ?: return 0
        var best = 0
        for (field in fields) {
            val s = scorePrepared(field, prepared)
            if (s > best) best = s
            if (best >= 100) return 100
        }
        return best
    }

    /**
     * Computes a relevance score in `0..100` for matching [query] against [target].
     * `0` means no match. Higher scores indicate closer/exact matches.
     */
    fun score(target: String?, query: String): Int {
        if (target.isNullOrBlank()) return 0
        val prepared = prepareQuery(query) ?: return 0
        return scorePrepared(target, prepared)
    }

    private fun prepareQuery(query: String): PreparedQuery? {
        if (query.isBlank()) return null
        val cached = lastPreparedQuery
        if (cached != null && cached.raw == query) return cached
        val normalized = normalizeForMatch(query)
        if (normalized.isEmpty()) return null
        val prepared = PreparedQuery(
            raw = query,
            normalized = normalized,
            tokens = tokenize(normalized)
        )
        lastPreparedQuery = prepared
        return prepared
    }

    private fun scorePrepared(target: String?, prepared: PreparedQuery): Int {
        if (target.isNullOrBlank()) return 0
        val q = prepared.normalized
        val t = normalizeForMatch(target)
        if (t.isEmpty()) return 0

        // Tier 1: Direct exact / prefix / substring matches preserve top relevance.
        if (t == q) return 100
        if (t.startsWith(q)) return 88
        if (t.contains(q)) return 74

        // Tier 2: Tokenized & fuzzy matching.
        val queryTokens = prepared.tokens
        if (queryTokens.isEmpty()) return 0
        val targetTokens = tokenize(t)
        if (targetTokens.isEmpty()) return 0

        var totalTokenScore = 0
        for (qToken in queryTokens) {
            var bestTokenScore = 0
            for (tToken in targetTokens) {
                val s = scoreToken(tToken, qToken)
                if (s > bestTokenScore) bestTokenScore = s
                if (bestTokenScore >= 90) break
            }
            if (bestTokenScore == 0) return 0
            totalTokenScore += bestTokenScore
        }

        // Cap below direct substring match (74) so exact hits always rank first.
        val avg = totalTokenScore / queryTokens.size
        return avg.coerceIn(1, 68)
    }

    /**
     * Lowercases, trims, and folds Latin combining diacritical marks (U+0300..U+036F)
     * with a zero-overhead ASCII fast path. Non-Latin scripts (e.g. Bengali, Devanagari)
     * are preserved intact.
     */
    private fun normalizeForMatch(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        var hasNonAscii = false
        for (i in trimmed.indices) {
            if (trimmed[i].code >= 128) {
                hasNonAscii = true
                break
            }
        }
        if (!hasNonAscii) return trimmed.lowercase(Locale.ROOT)

        val decomposed = Normalizer.normalize(trimmed, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (i in decomposed.indices) {
            val ch = decomposed[i]
            if (ch !in '\u0300'..'\u036F') {
                sb.append(ch)
            }
        }
        return sb.toString().lowercase(Locale.ROOT)
    }

    /**
     * Scores a single normalized query token [q] against a single normalized target token [t].
     */
    private fun scoreToken(t: String, q: String): Int {
        if (t == q) return 90
        if (t.startsWith(q)) return 78
        if (q.length >= 3 && t.contains(q)) return 64

        val maxDist = maxEditDistance(q.length)
        if (maxDist == 0) return 0

        // Full-token edit distance
        if (abs(t.length - q.length) <= maxDist) {
            val dist = boundedDamerauLevenshtein(q, t, maxDist)
            if (dist <= maxDist) {
                return (56 - dist * 14).coerceAtLeast(24)
            }
        }

        // Typo-tolerant prefix match against longer target tokens (e.g. "mountan" vs "mountains")
        if (t.length > q.length) {
            val prefixLen = min(t.length, q.length + 1)
            val prefix = t.substring(0, prefixLen)
            val dist = boundedDamerauLevenshtein(q, prefix, maxDist)
            if (dist <= maxDist) {
                return (50 - dist * 14).coerceAtLeast(20)
            }
            if (q.length >= 5) {
                val sameLenPrefix = t.substring(0, q.length)
                val sameLenDist = boundedDamerauLevenshtein(q, sameLenPrefix, maxDist)
                if (sameLenDist <= maxDist) {
                    return (48 - sameLenDist * 14).coerceAtLeast(20)
                }
            }
        }

        // Initial-anchored subsequence match (e.g. "mntn" -> "mountain")
        if (q.length >= 4 && t.length <= q.length * 2 + 2 && q[0] == t[0] && isSubsequence(q, t)) {
            return 22
        }

        return 0
    }

    private fun maxEditDistance(tokenLength: Int): Int = when {
        tokenLength <= 3 -> 0
        tokenLength <= 6 -> 1
        else -> 2
    }

    private fun isSubsequence(needle: String, haystack: String): Boolean {
        var ni = 0
        var hi = 0
        while (ni < needle.length && hi < haystack.length) {
            if (needle[ni] == haystack[hi]) ni++
            hi++
        }
        return ni == needle.length
    }

    /**
     * Optimal String Alignment (restricted Damerau-Levenshtein) distance with early exit
     * when the distance is guaranteed to exceed [maxDist].
     * Uses thread-local scratch buffers for tokens up to 64 chars to avoid per-call allocations.
     */
    internal fun boundedDamerauLevenshtein(a: String, b: String, maxDist: Int): Int {
        val m = a.length
        val n = b.length
        if (abs(m - n) > maxDist) return maxDist + 1
        if (m == 0) return n
        if (n == 0) return m

        var prev2: IntArray
        var prev1: IntArray
        var curr: IntArray
        if (n < SCRATCH_CAPACITY) {
            val rows = dlScratch.get()!!
            prev2 = rows[0]
            prev1 = rows[1]
            curr = rows[2]
            for (j in 0..n) {
                prev1[j] = j
            }
        } else {
            prev2 = IntArray(n + 1)
            prev1 = IntArray(n + 1) { it }
            curr = IntArray(n + 1)
        }

        for (i in 1..m) {
            curr[0] = i
            var rowMin = curr[0]
            val ai = a[i - 1]
            for (j in 1..n) {
                val cost = if (ai == b[j - 1]) 0 else 1
                var value = min(
                    min(prev1[j] + 1, curr[j - 1] + 1),
                    prev1[j - 1] + cost
                )
                if (i > 1 && j > 1 && ai == b[j - 2] && a[i - 2] == b[j - 1]) {
                    value = min(value, prev2[j - 2] + 1)
                }
                curr[j] = value
                if (value < rowMin) rowMin = value
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev2
            prev2 = prev1
            prev1 = curr
            curr = tmp
        }
        return prev1[n]
    }

    /**
     * Splits [text] into lowercase alphanumeric tokens without regex allocations.
     */
    private fun isTokenChar(ch: Char): Boolean {
        if (ch.isLetterOrDigit()) return true
        val type = Character.getType(ch)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private fun tokenize(text: String): List<String> {
        val tokens = ArrayList<String>(4)
        var start = -1
        for (i in text.indices) {
            if (isTokenChar(text[i])) {
                if (start == -1) start = i
            } else if (start != -1) {
                tokens.add(text.substring(start, i))
                start = -1
            }
        }
        if (start != -1) {
            tokens.add(text.substring(start))
        }
        return tokens
    }
}

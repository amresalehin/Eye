package com.amresalehin.emregallery.knowledge

import java.security.MessageDigest
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Human-like memory dynamics and concept extraction for the evolving knowledge system.
 *
 * Models:
 * 1. Hebbian reinforcement ("nodes that fire together, wire together") with sublinear
 *    logarithmic saturation so core memories grow strong without runaway weights.
 * 2. Multi-modal noisy-OR confidence fusion across independent signals (OCR, Vision, Face, GPS).
 * 3. ACT-R / Ebbinghaus stability-adjusted retention curve: repeated sightings and recalls
 *    increase memory stability (spaced repetition), while unreinforced one-off noise fades.
 * 4. Clean on-device concept extraction from AI descriptions, tags, OCR text, and folders.
 */
object KnowledgeMemoryDynamics {

    private const val MILLIS_PER_DAY = 86_400_000.0
    private const val MAX_STRENGTH = 12.0f
    private const val MAX_EDGE_WEIGHT = 10.0f

    fun canonicalNodeId(type: KnowledgeNodeType, rawKey: String): String {
        val normalized = normalizeKeyForType(type, rawKey)
        return "${type.id}:$normalized"
    }

    fun normalizeKeyForType(type: KnowledgeNodeType, raw: String): String =
        if (type == KnowledgeNodeType.MEDIA) raw.trim() else normalizeCanonicalKey(raw)

    fun normalizeCanonicalKey(raw: String): String {
        val trimmed = raw.trim().lowercase(Locale.ROOT)
        if (trimmed.isEmpty()) return ""
        return trimmed
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Sublinear Hebbian strength reinforcement.
     * New observations boost strength strongly at first and smoothly saturate as evidence accumulates.
     */
    fun reinforceStrength(
        currentStrength: Float,
        delta: Float = 0.65f,
        newEvidenceCount: Int = 1
    ): Float {
        val dampening = 1.0f / (1.0f + 0.18f * ln(max(1, newEvidenceCount).toDouble()).toFloat())
        val updated = currentStrength + (delta.coerceAtLeast(0.05f) * dampening)
        return updated.coerceIn(0.1f, MAX_STRENGTH)
    }

    /**
     * Sublinear Hebbian edge weight reinforcement.
     */
    fun reinforceEdgeWeight(
        currentWeight: Float,
        delta: Float = 0.55f,
        newEvidenceCount: Int = 1
    ): Float {
        val dampening = 1.0f / (1.0f + 0.22f * ln(max(1, newEvidenceCount).toDouble()).toFloat())
        val updated = currentWeight + (delta.coerceAtLeast(0.05f) * dampening)
        return updated.coerceIn(0.1f, MAX_EDGE_WEIGHT)
    }

    /**
     * Probabilistic noisy-OR confidence fusion across corroborating observations.
     * Example: two independent 0.6 signals fuse to 0.84.
     */
    fun fuseConfidence(existingConfidence: Float, newSignalConfidence: Float): Float {
        val c1 = existingConfidence.coerceIn(0.05f, 0.99f)
        val c2 = newSignalConfidence.coerceIn(0.05f, 0.99f)
        val fused = 1.0f - (1.0f - c1) * (1.0f - c2 * 0.5f)
        return fused.coerceIn(0.05f, 0.99f)
    }

    /**
     * Computes human-like effective recall activation combining:
     * - Base synaptic strength
     * - Stability-adjusted recency retention (Ebbinghaus curve where stability grows with
     *   both evidence count and user recall count)
     * - Recall bonus from recent user accesses
     */
    fun computeEffectiveActivation(
        strength: Float,
        evidenceCount: Int,
        accessCount: Int,
        lastSeenMillis: Long,
        lastAccessedMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Float {
        val mostRecent = max(lastSeenMillis, lastAccessedMillis)
        val ageDays = if (mostRecent > 0L && nowMillis > mostRecent) {
            (nowMillis - mostRecent).toDouble() / MILLIS_PER_DAY
        } else {
            0.0
        }
        // Stability in days grows with repeated evidence and spaced recalls (minimum 30 days).
        val stabilityDays = 30.0 + (22.0 * ln(1.0 + max(0, evidenceCount))) + (35.0 * ln(1.0 + max(0, accessCount)))
        // Gentle retention floor of 0.35 so cherished older memories are never erased, merely calmer.
        val retention = (0.35 + 0.65 * exp(-ageDays / stabilityDays)).toFloat()
        val recallBoost = 1.0f + (0.14f * ln(1.0 + max(0, accessCount)).toFloat())
        return (strength.coerceAtLeast(0.1f) * retention * recallBoost).coerceIn(0.05f, 20.0f)
    }

    /**
     * Computes effective edge weight factoring in confidence and stability-adjusted recency.
     */
    fun computeEffectiveEdgeWeight(
        weight: Float,
        confidence: Float,
        evidenceCount: Int,
        lastSeenMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Float {
        val ageDays = if (lastSeenMillis > 0L && nowMillis > lastSeenMillis) {
            (nowMillis - lastSeenMillis).toDouble() / MILLIS_PER_DAY
        } else {
            0.0
        }
        val stabilityDays = 45.0 + (28.0 * ln(1.0 + max(0, evidenceCount)))
        val retention = (0.40 + 0.60 * exp(-ageDays / stabilityDays)).toFloat()
        return (weight.coerceAtLeast(0.1f) * confidence.coerceIn(0.1f, 1.0f) * retention)
            .coerceIn(0.05f, 15.0f)
    }

    /**
     * Hub dampening for spreading activation: prevents ultra-high-degree hubs from drowning out
     * specific, meaningful associative pathways.
     */
    fun hubDampening(degree: Int): Float =
        1.0f / sqrt(max(1, degree).toFloat())

    /**
     * Computes normalized display salience in [0f, 1f] for UI indicators.
     */
    fun normalizedSalience(effectiveActivation: Float): Float =
        (ln(1.0 + effectiveActivation.coerceAtLeast(0f).toDouble()) / ln(13.0))
            .toFloat()
            .coerceIn(0.08f, 1.0f)

    /**
     * Extracts clean, deduplicated concepts (display label + confidence) from multi-modal media
     * metadata without polluting the graph with boilerplate words or filenames.
     */
    fun extractConcepts(
        aiTitle: String? = null,
        aiDescription: String? = null,
        aiTags: Collection<String> = emptyList(),
        suggestedCollections: Collection<String> = emptyList(),
        customTags: Collection<String> = emptyList(),
        ocrText: String? = null,
        folderPath: String? = null,
        maxConcepts: Int = 14
    ): List<Pair<String, Float>> {
        val scored = LinkedHashMap<String, Pair<String, Float>>()

        fun addCandidate(raw: String, confidence: Float) {
            val cleaned = cleanConceptLabel(raw) ?: return
            val key = normalizeCanonicalKey(cleaned)
            if (key.length < 2 || key in STOP_WORDS || isNoiseToken(key)) return
            val existing = scored[key]
            if (existing == null) {
                scored[key] = cleaned to confidence
            } else {
                scored[key] = existing.first to fuseConfidence(existing.second, confidence)
            }
        }

        // Highest signal: explicit user tags & AI structured tags / collections
        customTags.forEach { addCandidate(it, 0.92f) }
        aiTags.forEach { addCandidate(it, 0.85f) }
        suggestedCollections.forEach { addCandidate(it, 0.78f) }

        // Meaningful folder name (skip generic device camera/system folders)
        val leafFolder = folderPath?.trim()?.trim('/')?.substringAfterLast('/')?.trim().orEmpty()
        if (leafFolder.isNotBlank() && normalizeCanonicalKey(leafFolder) !in GENERIC_FOLDERS) {
            addCandidate(leafFolder.replace('_', ' ').replace('-', ' '), 0.65f)
        }

        // AI Title & Description key phrases
        if (!aiTitle.isNullOrBlank()) {
            extractSalientTerms(aiTitle, limit = 4).forEach { addCandidate(it, 0.76f) }
        }
        if (!aiDescription.isNullOrBlank()) {
            extractSalientTerms(aiDescription, limit = 5).forEach { addCandidate(it, 0.68f) }
        }

        // OCR text: extract high-frequency domain terms / capitalized entities (handles study notes, receipts, books)
        if (!ocrText.isNullOrBlank()) {
            extractSalientOcrConcepts(ocrText, limit = 5).forEach { addCandidate(it, 0.70f) }
        }

        return scored.values
            .sortedByDescending { it.second }
            .take(maxConcepts)
    }

    /**
     * Extracts salient keywords from short text (titles, descriptions, notes).
     */
    fun extractSalientTerms(text: String, limit: Int = 6): List<String> {
        val words = text
            .replace(Regex("[^\\p{L}\\p{N}\\s-]"), " ")
            .split(Regex("\\s+"))
            .map { it.trim('-') }
            .filter { it.length >= 3 }

        val counts = LinkedHashMap<String, Pair<String, Int>>()
        for (word in words) {
            val lower = word.lowercase(Locale.ROOT)
            if (lower in STOP_WORDS || isNoiseToken(lower)) continue
            val prev = counts[lower]
            val display = if (word.first().isUpperCase()) word else word.replaceFirstChar { it.titlecase(Locale.ROOT) }
            counts[lower] = (prev?.first ?: display) to ((prev?.second ?: 0) + 1)
        }

        return counts.values
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    /**
     * Extracts high-signal concepts from longer OCR text (documents, textbooks, receipts, notes)
     * by prioritizing repeated meaningful terms and multi-word capitalized headings/entities.
     */
    fun extractSalientOcrConcepts(ocrText: String, limit: Int = 5): List<String> {
        val trimmed = ocrText.trim()
        if (trimmed.length < 8) return emptyList()

        val phraseScores = LinkedHashMap<String, Pair<String, Float>>()

        // 1. Capitalized 2-word proper noun / heading phrases (e.g., "Indian Constitution", "Sarkaria Commission")
        val bigramRegex = Regex("\\b([\\p{Lu}][\\p{Ll}]{2,})\\s+([\\p{Lu}][\\p{Ll}]{2,})\\b")
        bigramRegex.findAll(trimmed.take(2500)).forEach { match ->
            val phrase = "${match.groupValues[1]} ${match.groupValues[2]}"
            val key = normalizeCanonicalKey(phrase)
            val w1 = match.groupValues[1].lowercase(Locale.ROOT)
            val w2 = match.groupValues[2].lowercase(Locale.ROOT)
            if (w1 !in STOP_WORDS && w2 !in STOP_WORDS) {
                val prev = phraseScores[key]
                phraseScores[key] = (prev?.first ?: phrase) to ((prev?.second ?: 0f) + 2.2f)
            }
        }

        // 2. High-frequency meaningful single words (>= 4 chars)
        val tokens = trimmed.take(3000)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 4 }

        val freq = HashMap<String, Pair<String, Int>>()
        for (tok in tokens) {
            val lower = tok.lowercase(Locale.ROOT)
            if (lower in STOP_WORDS || isNoiseToken(lower)) continue
            val prev = freq[lower]
            val display = tok.replaceFirstChar { it.titlecase(Locale.ROOT) }
            freq[lower] = (prev?.first ?: display) to ((prev?.second ?: 0) + 1)
        }

        for ((key, pair) in freq) {
            val (display, count) = pair
            // Require >= 2 occurrences in longer documents, or >= 1 if short text
            if (count >= 2 || tokens.size <= 18) {
                val score = count.toFloat() + min(1.5f, key.length / 10f)
                val prev = phraseScores[key]
                phraseScores[key] = (prev?.first ?: display) to max(prev?.second ?: 0f, score)
            }
        }

        return phraseScores.values
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    fun cleanEntityLabel(raw: String): String? {
        val cleaned = cleanConceptLabel(raw) ?: return null
        val key = normalizeCanonicalKey(cleaned)
        if (key.length < 2 || key in STOP_WORDS || isNoiseToken(key)) return null
        return cleaned
    }

    fun isGenericFolder(folderName: String): Boolean =
        normalizeCanonicalKey(folderName) in GENERIC_FOLDERS

    private fun cleanConceptLabel(raw: String): String? {
        val compact = raw
            .replace(Regex("[#*_`\\[\\](){}]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.', ',', ';', ':', '-', '/')
        if (compact.length !in 2..42) return null
        if (compact.count { it.isLetter() } < 2) return null
        return compact.split(' ').joinToString(" ") { part ->
            if (part.isNotEmpty() && part.all { it.isLowerCase() }) {
                part.replaceFirstChar { it.titlecase(Locale.ROOT) }
            } else {
                part
            }
        }
    }

    private fun isNoiseToken(lower: String): Boolean {
        if (lower.all { it.isDigit() }) return true
        if (lower.startsWith("img") || lower.startsWith("dsc") || lower.startsWith("pxl") || lower.startsWith("vid")) {
            if (lower.any { it.isDigit() }) return true
        }
        if (lower.startsWith("http") || lower.startsWith("www")) return true
        return false
    }

    fun sha256Hex(text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private val GENERIC_FOLDERS = setOf(
        "camera", "dcim", "pictures", "photos", "screenshots", "download", "downloads",
        "whatsapp images", "whatsapp video", "telegram", "instagram", "movies",
        "internal storage", "emulated", "media", "images", "videos", "restored", "other"
    )

    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "were", "been",
        "their", "there", "about", "which", "when", "where", "what", "while", "into",
        "onto", "over", "under", "above", "below", "between", "through", "during",
        "before", "after", "again", "further", "then", "once", "here", "just", "only",
        "very", "more", "most", "some", "such", "than", "also", "other", "each", "both",
        "does", "doing", "done", "make", "made", "shows", "showing", "shown", "image",
        "photo", "picture", "video", "screenshot", "capture", "taken", "featuring",
        "visible", "looking", "standing", "sitting", "wearing", "holding", "near",
        "around", "inside", "outside", "background", "foreground", "close", "view",
        "scene", "shot", "frame", "page", "text", "document", "file", "item", "note",
        "notes", "jpeg", "jpg", "png", "webp", "mp4", "gif", "heic", "null", "none",
        "true", "false", "unknown", "untitled", "default", "general", "misc"
    )
}

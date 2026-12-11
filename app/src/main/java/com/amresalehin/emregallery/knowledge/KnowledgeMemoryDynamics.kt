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
        val fused = 1.0f - (1.0f - c1) * (1.0f - c2)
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
     * Identifies stale, unreinforced one-off noise nodes eligible for background synaptic pruning.
     * Never prunes MEDIA, NOTE, USER_VERIFIED, or pinned nodes.
     */
    fun isPrunableNoise(
        node: KnowledgeNode,
        minActivation: Float = 0.38f,
        minAgeDays: Long = 30L,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (node.type == KnowledgeNodeType.MEDIA || node.type == KnowledgeNodeType.NOTE) return false
        if (node.source == KnowledgeSource.USER_VERIFIED || node.isPinned) return false
        if (node.evidenceCount > 1 || node.accessCount >= 3) return false
        val lastTouch = maxOf(node.lastSeenMillis, node.lastAccessedMillis, node.updatedAtMillis)
        if (lastTouch <= 0L || nowMillis <= lastTouch) return false
        val ageDays = (nowMillis - lastTouch).toDouble() / MILLIS_PER_DAY
        if (ageDays < minAgeDays) return false
        // Unreinforced one-off noise decays without the cherished-memory retention floor
        // so a strength-1 node decays below 0.38 after ~30 days (or ~55 days after a single view).
        val stabilityDays = 30.0 + (35.0 * ln(1.0 + max(0, node.accessCount)))
        val noiseActivation = (node.strength.coerceAtLeast(0.1f) * exp(-ageDays / stabilityDays)).toFloat()
        return noiseActivation < minActivation
    }

    fun cleanEntityLabel(raw: String): String? {
        val cleaned = cleanConceptLabel(raw) ?: return null
        val key = normalizeCanonicalKey(cleaned)
        if (key.length < 2 || key in STOP_WORDS || isNoiseToken(key)) return null
        return cleaned
    }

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

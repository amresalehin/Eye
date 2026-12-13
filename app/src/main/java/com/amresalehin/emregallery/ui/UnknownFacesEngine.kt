package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.face.FaceVectorMath
import com.amresalehin.emregallery.face.NamedPersonPrototype
import com.amresalehin.emregallery.face.StoredFace
import kotlin.math.roundToInt

/**
 * Filter presets for face quality scores (0..1) in Unknown Faces management.
 */
enum class FaceQualityFilter(val label: String) {
    ALL("Any quality"),
    HIGH("High (≥70%)"),
    MEDIUM("Medium (40–69%)"),
    LOW("Low (<40%)");

    fun matches(quality: Float): Boolean {
        val q = quality.coerceIn(0f, 1f)
        return when (this) {
            ALL -> true
            HIGH -> q >= 0.70f
            MEDIUM -> q >= 0.40f && q < 0.70f
            LOW -> q < 0.40f
        }
    }
}

/**
 * Filter presets for face detection / recognition confidence scores (0..1).
 */
enum class FaceConfidenceFilter(val label: String) {
    ALL("Any confidence"),
    HIGH("High (≥85%)"),
    MEDIUM("Medium (65–84%)"),
    LOW("Low (<65%)");

    fun matches(confidence: Float): Boolean {
        val c = confidence.coerceIn(0f, 1f)
        return when (this) {
            ALL -> true
            HIGH -> c >= 0.85f
            MEDIUM -> c >= 0.65f && c < 0.85f
            LOW -> c < 0.65f
        }
    }
}

/**
 * A suggested existing identity for an unknown face, ranked by cosine distance.
 */
data class IdentitySuggestion(
    val personId: String,
    val displayName: String,
    val distance: Float,
    val similarityPercent: Int
)

/**
 * A group of duplicate / near-identical unknown face observations likely belonging to the same person.
 */
data class UnknownFaceGroup(
    val id: String,
    val faces: List<StoredFace>,
    val averageQuality: Float,
    val averageConfidence: Float,
    val suggestions: List<IdentitySuggestion>
) {
    val primaryFace: StoredFace get() = faces.first()
    val size: Int get() = faces.size
}

/**
 * An unknown face whose embedding is close to 2+ distinct named people (ambiguous identity match).
 */
data class AmbiguousFaceMatch(
    val face: StoredFace,
    val candidates: List<IdentitySuggestion>
) {
    val margin: Float
        get() = if (candidates.size >= 2) {
            (candidates[1].distance - candidates[0].distance).coerceAtLeast(0f)
        } else {
            1f
        }
}

/**
 * Pure, unit-testable engine powering Unknown Faces management:
 * - Filtering by face quality and recognition confidence
 * - Suggesting existing named identities from stored person centroids
 * - Grouping duplicate observations of the same unknown face
 * - Detecting ambiguous identity matches where multiple named people compete closely
 */
object UnknownFacesEngine {

    const val DEFAULT_SUGGESTION_MAX_DISTANCE = 0.58f
    const val DEFAULT_DUPLICATE_MAX_DISTANCE = 0.42f
    const val DEFAULT_AMBIGUOUS_MAX_MARGIN = 0.12f

    fun filterUnknownFaces(
        faces: List<StoredFace>,
        qualityFilter: FaceQualityFilter = FaceQualityFilter.ALL,
        confidenceFilter: FaceConfidenceFilter = FaceConfidenceFilter.ALL
    ): List<StoredFace> {
        if (qualityFilter == FaceQualityFilter.ALL && confidenceFilter == FaceConfidenceFilter.ALL) {
            return faces
        }
        return faces.filter { face ->
            qualityFilter.matches(face.quality) && confidenceFilter.matches(face.confidence)
        }
    }

    /**
     * Ranks existing named people by cosine similarity to [face].
     * Returns up to [maxSuggestions] candidates within [maxCosineDistance].
     */
    fun suggestIdentitiesForFace(
        face: StoredFace,
        namedPrototypes: List<NamedPersonPrototype>,
        maxSuggestions: Int = 3,
        maxCosineDistance: Float = DEFAULT_SUGGESTION_MAX_DISTANCE
    ): List<IdentitySuggestion> {
        if (namedPrototypes.isEmpty() || face.embedding.isEmpty() || maxSuggestions <= 0) {
            return emptyList()
        }
        val normalizedFace = FaceVectorMath.normalize(face.embedding)
        return suggestIdentitiesForVector(
            normalizedVector = normalizedFace,
            namedPrototypes = namedPrototypes,
            maxSuggestions = maxSuggestions,
            maxCosineDistance = maxCosineDistance
        )
    }

    /**
     * Ranks existing named people by cosine similarity to the mean embedding of [faces].
     */
    fun suggestIdentitiesForGroup(
        faces: List<StoredFace>,
        namedPrototypes: List<NamedPersonPrototype>,
        maxSuggestions: Int = 3,
        maxCosineDistance: Float = DEFAULT_SUGGESTION_MAX_DISTANCE
    ): List<IdentitySuggestion> {
        if (faces.isEmpty() || namedPrototypes.isEmpty() || maxSuggestions <= 0) {
            return emptyList()
        }
        val valid = faces.filter { it.embedding.isNotEmpty() }
        if (valid.isEmpty()) return emptyList()
        val dim = valid.first().embedding.size
        val mean = FloatArray(dim)
        var count = 0
        for (face in valid) {
            if (face.embedding.size == dim) {
                val norm = FaceVectorMath.normalize(face.embedding)
                for (i in 0 until dim) mean[i] += norm[i]
                count++
            }
        }
        if (count == 0) return emptyList()
        val centroid = FaceVectorMath.normalize(mean)
        return suggestIdentitiesForVector(
            normalizedVector = centroid,
            namedPrototypes = namedPrototypes,
            maxSuggestions = maxSuggestions,
            maxCosineDistance = maxCosineDistance
        )
    }

    private fun suggestIdentitiesForVector(
        normalizedVector: FloatArray,
        namedPrototypes: List<NamedPersonPrototype>,
        maxSuggestions: Int,
        maxCosineDistance: Float
    ): List<IdentitySuggestion> {
        val matches = mutableListOf<IdentitySuggestion>()
        for (proto in namedPrototypes) {
            var bestDistance = Float.MAX_VALUE
            for (centroid in proto.centroids) {
                if (centroid.size != normalizedVector.size) continue
                val distance = FaceVectorMath.cosineDistance(normalizedVector, centroid)
                if (distance < bestDistance) {
                    bestDistance = distance
                }
            }
            if (bestDistance <= maxCosineDistance) {
                val similarityPct = ((1f - bestDistance).coerceIn(0f, 1f) * 100f).roundToInt()
                matches += IdentitySuggestion(
                    personId = proto.personId,
                    displayName = proto.displayName,
                    distance = bestDistance,
                    similarityPercent = similarityPct
                )
            }
        }
        return matches
            .sortedWith(compareBy<IdentitySuggestion> { it.distance }.thenBy { it.displayName.lowercase() })
            .take(maxSuggestions)
    }

    /**
     * Groups duplicate / same-person observations among unknown faces using quality-ordered
     * greedy centroid clustering over cosine distance (with clusterId fallback when embeddings
     * are empty). Runs in O(N * G) instead of O(N^2) and avoids single-linkage chaining.
     * Larger groups and higher-quality groups are ordered first.
     */
    fun groupDuplicateUnknownFaces(
        faces: List<StoredFace>,
        namedPrototypes: List<NamedPersonPrototype> = emptyList(),
        maxCosineDistance: Float = DEFAULT_DUPLICATE_MAX_DISTANCE
    ): List<UnknownFaceGroup> {
        if (faces.isEmpty()) return emptyList()

        // Sort highest-quality faces first so clean faces anchor group centroids.
        val ordered = faces.sortedWith(
            compareByDescending<StoredFace> { it.quality }
                .thenByDescending { it.confidence }
                .thenBy { it.mediaUri }
                .thenBy { it.faceIndex }
        )

        class CentroidBucket(
            val members: MutableList<StoredFace>,
            val centroidSum: FloatArray,
            var centroid: FloatArray
        )

        val embBuckets = mutableListOf<CentroidBucket>()
        val emptyClusterBuckets = LinkedHashMap<String, MutableList<StoredFace>>()
        val emptySingletonBuckets = mutableListOf<MutableList<StoredFace>>()

        for (face in ordered) {
            val emb = face.embedding
            if (emb.isEmpty()) {
                if (face.clusterId.isNotBlank()) {
                    emptyClusterBuckets.getOrPut(face.clusterId) { mutableListOf() }.add(face)
                } else {
                    emptySingletonBuckets.add(mutableListOf(face))
                }
                continue
            }

            val norm = FaceVectorMath.normalize(emb)
            var bestBucket: CentroidBucket? = null
            var bestDist = Float.POSITIVE_INFINITY
            for (bucket in embBuckets) {
                if (bucket.centroid.size != norm.size) continue
                val dist = FaceVectorMath.cosineDistance(norm, bucket.centroid)
                if (dist <= maxCosineDistance && dist < bestDist) {
                    bestDist = dist
                    bestBucket = bucket
                }
            }

            if (bestBucket != null) {
                bestBucket.members.add(face)
                for (i in norm.indices) bestBucket.centroidSum[i] += norm[i]
                bestBucket.centroid = FaceVectorMath.normalize(bestBucket.centroidSum)
            } else {
                embBuckets.add(
                    CentroidBucket(
                        members = mutableListOf(face),
                        centroidSum = norm.copyOf(),
                        centroid = norm
                    )
                )
            }
        }

        val groups = ArrayList<UnknownFaceGroup>(embBuckets.size + emptyClusterBuckets.size + emptySingletonBuckets.size)
        for (bucket in embBuckets) {
            val members = bucket.members
            val avgQuality = members.map { it.quality.coerceIn(0f, 1f) }.average().toFloat()
            val avgConfidence = members.map { it.confidence.coerceIn(0f, 1f) }.average().toFloat()
            val suggestions = if (namedPrototypes.isNotEmpty() && bucket.centroid.isNotEmpty()) {
                suggestIdentitiesForVector(
                    normalizedVector = bucket.centroid,
                    namedPrototypes = namedPrototypes,
                    maxSuggestions = 3,
                    maxCosineDistance = DEFAULT_SUGGESTION_MAX_DISTANCE
                )
            } else emptyList()
            val groupId = "${members.first().mediaUri}#${members.first().faceIndex}"
            groups.add(
                UnknownFaceGroup(
                    id = groupId,
                    faces = members,
                    averageQuality = avgQuality,
                    averageConfidence = avgConfidence,
                    suggestions = suggestions
                )
            )
        }
        for (members in emptyClusterBuckets.values) {
            val avgQuality = members.map { it.quality.coerceIn(0f, 1f) }.average().toFloat()
            val avgConfidence = members.map { it.confidence.coerceIn(0f, 1f) }.average().toFloat()
            val groupId = "${members.first().mediaUri}#${members.first().faceIndex}"
            groups.add(
                UnknownFaceGroup(
                    id = groupId,
                    faces = members,
                    averageQuality = avgQuality,
                    averageConfidence = avgConfidence,
                    suggestions = emptyList()
                )
            )
        }
        for (members in emptySingletonBuckets) {
            val avgQuality = members.map { it.quality.coerceIn(0f, 1f) }.average().toFloat()
            val avgConfidence = members.map { it.confidence.coerceIn(0f, 1f) }.average().toFloat()
            val groupId = "${members.first().mediaUri}#${members.first().faceIndex}"
            groups.add(
                UnknownFaceGroup(
                    id = groupId,
                    faces = members,
                    averageQuality = avgQuality,
                    averageConfidence = avgConfidence,
                    suggestions = emptyList()
                )
            )
        }

        return groups.sortedWith(
            compareByDescending<UnknownFaceGroup> { it.size }
                .thenByDescending { it.averageQuality }
                .thenBy { it.id }
        )
    }

    /**
     * Finds unknown faces whose embedding is within [maxCosineDistance] of at least two distinct
     * named people whose distances are within [maxMargin] of each other (ambiguous identity match).
     */
    fun findAmbiguousIdentityMatches(
        unknownFaces: List<StoredFace>,
        namedPrototypes: List<NamedPersonPrototype>,
        maxCosineDistance: Float = DEFAULT_SUGGESTION_MAX_DISTANCE,
        maxMargin: Float = DEFAULT_AMBIGUOUS_MAX_MARGIN,
        maxCandidatesPerFace: Int = 3
    ): List<AmbiguousFaceMatch> {
        if (unknownFaces.isEmpty() || namedPrototypes.size < 2) return emptyList()

        val ambiguous = mutableListOf<AmbiguousFaceMatch>()
        for (face in unknownFaces) {
            val candidates = suggestIdentitiesForFace(
                face = face,
                namedPrototypes = namedPrototypes,
                maxSuggestions = maxCandidatesPerFace.coerceAtLeast(2),
                maxCosineDistance = maxCosineDistance
            )
            if (candidates.size >= 2) {
                val margin = candidates[1].distance - candidates[0].distance
                if (margin <= maxMargin) {
                    ambiguous += AmbiguousFaceMatch(face = face, candidates = candidates)
                }
            }
        }
        return ambiguous.sortedWith(
            compareBy<AmbiguousFaceMatch> { it.margin }
                .thenBy { it.candidates.first().distance }
        )
    }
}

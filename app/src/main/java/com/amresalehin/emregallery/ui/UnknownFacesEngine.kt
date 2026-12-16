package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.face.DuplicatePersonSuggestion
import com.amresalehin.emregallery.face.FaceVectorMath
import com.amresalehin.emregallery.face.NamedPersonPrototype
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.face.ReviewSuggestion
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
data class ReviewSuggestionGroup(
    val id: String,
    val suggestedPersonId: String,
    val suggestedPersonName: String,
    val suggestions: List<ReviewSuggestion>,
    val averageSimilarityPercent: Int,
    val bestSimilarityPercent: Int,
    val averageQuality: Float
)

/**
 * An unknown face whose embedding is close to 2+ distinct named people (ambiguous identity match).
 */
enum class SimilarityTier(val label: String, val shortLabel: String) {
    HIGH("Very similar · 75%+", "75%+"),
    MEDIUM("Similar · 60–74%", "60–74%"),
    LOW("Possible matches · <60%", "<60%");

    companion object {
        fun fromPercent(percent: Int): SimilarityTier = when {
            percent >= 75 -> HIGH
            percent >= 60 -> MEDIUM
            else -> LOW
        }
    }
}

data class DuplicateMergeCandidate(
    val person: PersonSummary,
    val similarityPercent: Int,
    val distance: Float,
    val linkedPairIds: List<Pair<String, String>>
)

data class DuplicateMergeGroup(
    val id: String,
    val target: PersonSummary,
    val candidates: List<DuplicateMergeCandidate>,
    val bestSimilarityPercent: Int,
    val averageSimilarityPercent: Int,
    val tier: SimilarityTier
)

data class SuggestionSimilaritySection(
    val tier: SimilarityTier,
    val mergeGroups: List<DuplicateMergeGroup>,
    val identityGroups: List<ReviewSuggestionGroup>
) {
    val totalCount: Int get() = mergeGroups.size + identityGroups.size
}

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
                    // The candidate set is already thresholded; do not arbitrarily hide
                    // valid alternatives behind a hard-coded top-three limit.
                    maxSuggestions = namedPrototypes.size,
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
     * Groups pending identity suggestions by target person, then partitions each target's
     * observations into compact cosine-similarity clusters. Quality-ordered centroids avoid
     * single-linkage chaining; different target identities can never share a group.
     *
     * Embeddings are loaded with review suggestions, so this remains an in-memory operation.
     */
    fun groupReviewSuggestions(
        suggestions: List<ReviewSuggestion>,
        maxCosineDistance: Float = DEFAULT_DUPLICATE_MAX_DISTANCE
    ): List<ReviewSuggestionGroup> {
        if (suggestions.isEmpty()) return emptyList()

        class ReviewBucket(
            val members: MutableList<ReviewSuggestion>,
            val centroidSum: FloatArray,
            var centroid: FloatArray
        )

        val result = mutableListOf<ReviewSuggestionGroup>()
        for ((targetPersonId, targetSuggestions) in suggestions.groupBy { it.suggestedPersonId }.toSortedMap()) {
            val embeddingBuckets = mutableListOf<ReviewBucket>()
            val fallbackBuckets = linkedMapOf<String, ReviewBucket>()
            val fallbackSingletons = mutableListOf<ReviewBucket>()
            val ordered = targetSuggestions.sortedWith(
                compareByDescending<ReviewSuggestion> { it.quality }
                    .thenByDescending { it.confidence }
                    .thenBy { it.distance }
                    .thenBy { it.mediaUri }
                    .thenBy { it.faceIndex }
            )

            for (suggestion in ordered) {
                if (suggestion.embedding.isEmpty()) {
                    val key = suggestion.clusterId.trim()
                    if (key.isNotEmpty()) {
                        fallbackBuckets.getOrPut(key) {
                            ReviewBucket(mutableListOf(), FloatArray(0), FloatArray(0))
                        }.members.add(suggestion)
                    } else {
                        fallbackSingletons.add(ReviewBucket(mutableListOf(suggestion), FloatArray(0), FloatArray(0)))
                    }
                    continue
                }

                val normalized = FaceVectorMath.normalize(suggestion.embedding)
                var best: ReviewBucket? = null
                var bestDistance = Float.POSITIVE_INFINITY
                for (bucket in embeddingBuckets) {
                    if (bucket.centroid.size != normalized.size) continue
                    val distance = FaceVectorMath.cosineDistance(normalized, bucket.centroid)
                    if (distance <= maxCosineDistance && distance < bestDistance) {
                        bestDistance = distance
                        best = bucket
                    }
                }

                if (best != null) {
                    best.members.add(suggestion)
                    for (i in normalized.indices) best.centroidSum[i] += normalized[i]
                    best.centroid = FaceVectorMath.normalize(best.centroidSum)
                } else {
                    embeddingBuckets.add(ReviewBucket(mutableListOf(suggestion), normalized.copyOf(), normalized))
                }
            }

            val buckets = embeddingBuckets + fallbackBuckets.values + fallbackSingletons
            for (bucket in buckets) {
                val members = bucket.members.sortedWith(
                    compareBy<ReviewSuggestion> { it.distance }
                        .thenByDescending { it.quality }
                        .thenBy { it.mediaUri }
                        .thenBy { it.faceIndex }
                )
                if (members.isEmpty()) continue
                val averageSimilarity = members.map {
                    (1f - it.distance).coerceIn(0f, 1f) * 100f
                }.average().roundToInt()
                val bestSimilarity = ((1f - members.minOf { it.distance }).coerceIn(0f, 1f) * 100f).roundToInt()
                val averageQuality = members.map { it.quality.coerceIn(0f, 1f) }.average().toFloat()
                result.add(
                    ReviewSuggestionGroup(
                        id = "$targetPersonId#${members.first().faceId}",
                        suggestedPersonId = targetPersonId,
                        suggestedPersonName = members.first().suggestedPersonName,
                        suggestions = members,
                        averageSimilarityPercent = averageSimilarity,
                        bestSimilarityPercent = bestSimilarity,
                        averageQuality = averageQuality
                    )
                )
            }
        }

        return result.sortedWith(
            compareByDescending<ReviewSuggestionGroup> { it.bestSimilarityPercent }
                .thenByDescending { it.suggestions.size }
                .thenBy { it.suggestedPersonName.lowercase() }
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

    /**
     * Groups pairwise duplicate person suggestions into connected similarity components so that
     * multiple clusters of the same person appear together under a single anchor target instead
     * of fragmented 1-on-1 cards.
     */
    fun groupDuplicateSuggestionsBySimilarity(
        suggestions: List<DuplicatePersonSuggestion>,
        peopleById: Map<String, PersonSummary>
    ): List<DuplicateMergeGroup> {
        if (suggestions.isEmpty() || peopleById.isEmpty()) return emptyList()

        val validPairs = suggestions.filter { sug ->
            sug.personAId != sug.personBId &&
                sug.personAId in peopleById &&
                sug.personBId in peopleById
        }
        if (validPairs.isEmpty()) return emptyList()

        // Union-Find over involved person IDs to form similarity components.
        val parent = HashMap<String, String>()
        fun find(id: String): String {
            var cur = parent.getOrPut(id) { id }
            while (cur != parent[cur]) {
                val next = parent[cur] ?: cur
                parent[cur] = parent[next] ?: next
                cur = next
            }
            return cur
        }
        fun union(a: String, b: String) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        val edgesByPerson = HashMap<String, MutableList<DuplicatePersonSuggestion>>()
        for (pair in validPairs) {
            union(pair.personAId, pair.personBId)
            edgesByPerson.getOrPut(pair.personAId) { mutableListOf() }.add(pair)
            edgesByPerson.getOrPut(pair.personBId) { mutableListOf() }.add(pair)
        }

        val components = LinkedHashMap<String, MutableList<String>>()
        for (personId in parent.keys) {
            components.getOrPut(find(personId)) { mutableListOf() }.add(personId)
        }

        val groups = ArrayList<DuplicateMergeGroup>(components.size)
        for ((_, memberIds) in components) {
            val members = memberIds.mapNotNull { peopleById[it] }
            if (members.size < 2) continue

            // Anchor preference: named person first, then most faces, then deterministic ID.
            val target = members.sortedWith(
                compareByDescending<PersonSummary> { it.isNamed }
                    .thenByDescending { it.faceCount }
                    .thenBy { it.id }
            ).first()

            val candidates = members
                .filter { it.id != target.id }
                .map { candidate ->
                    val incident = edgesByPerson[candidate.id].orEmpty()
                        .filter { e ->
                            val other = if (e.personAId == candidate.id) e.personBId else e.personAId
                            other in memberIds
                        }
                    val bestEdge = incident.minByOrNull { it.distance }
                    val bestDist = bestEdge?.distance ?: 1f
                    val bestPct = bestEdge?.similarityPercent
                        ?: ((1f - bestDist).coerceIn(0f, 1f) * 100f).roundToInt()
                    val linkedPairs = incident.map { it.personAId to it.personBId }
                        .ifEmpty { listOf(target.id to candidate.id) }
                    DuplicateMergeCandidate(
                        person = candidate,
                        similarityPercent = bestPct,
                        distance = bestDist,
                        linkedPairIds = linkedPairs
                    )
                }
                .sortedWith(
                    compareByDescending<DuplicateMergeCandidate> { it.similarityPercent }
                        .thenByDescending { it.person.faceCount }
                        .thenBy { it.person.id }
                )

            if (candidates.isEmpty()) continue
            val bestSim = candidates.maxOf { it.similarityPercent }
            val avgSim = candidates.map { it.similarityPercent }.average().roundToInt()
            groups.add(
                DuplicateMergeGroup(
                    id = "merge_${target.id}_${candidates.first().person.id}",
                    target = target,
                    candidates = candidates,
                    bestSimilarityPercent = bestSim,
                    averageSimilarityPercent = avgSim,
                    tier = SimilarityTier.fromPercent(bestSim)
                )
            )
        }

        return groups.sortedWith(
            compareByDescending<DuplicateMergeGroup> { it.bestSimilarityPercent }
                .thenByDescending { it.candidates.size }
                .thenBy { it.target.displayName.lowercase() }
                .thenBy { it.id }
        )
    }

    /**
     * Organizes both duplicate merge groups and pending identity-match groups into
     * descending similarity tiers (Very similar 75%+, Similar 60-74%, Possible <60%).
     */
    fun buildSimilaritySections(
        mergeGroups: List<DuplicateMergeGroup>,
        identityGroups: List<ReviewSuggestionGroup>
    ): List<SuggestionSimilaritySection> {
        val mergesByTier = mergeGroups.groupBy { it.tier }
        val identitiesByTier = identityGroups.groupBy { SimilarityTier.fromPercent(it.bestSimilarityPercent) }
        return SimilarityTier.entries.mapNotNull { tier ->
            val m = mergesByTier[tier].orEmpty()
            val id = identitiesByTier[tier].orEmpty()
            if (m.isEmpty() && id.isEmpty()) null
            else SuggestionSimilaritySection(tier = tier, mergeGroups = m, identityGroups = id)
        }
    }
}

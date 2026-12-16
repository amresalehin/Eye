package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.face.DuplicatePersonSuggestion
import com.amresalehin.emregallery.face.NamedPersonPrototype
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.face.ReviewSuggestion
import com.amresalehin.emregallery.face.StoredFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnknownFacesEngineTest {

    private fun face(
        uri: String,
        index: Int = 0,
        embedding: FloatArray = floatArrayOf(1f, 0f, 0f, 0f),
        quality: Float = 0.8f,
        confidence: Float = 0.9f,
        clusterId: String = "c_$uri"
    ): StoredFace = StoredFace(
        mediaUri = uri,
        faceIndex = index,
        clusterId = clusterId,
        embedding = embedding,
        personId = null,
        boxLeft = 10f,
        boxTop = 20f,
        boxRight = 110f,
        boxBottom = 120f,
        confidence = confidence,
        quality = quality,
        engineId = "buffalo_l",
        modelVersion = "1.0"
    )

    @Test
    fun filterUnknownFaces_filtersByQualityAndConfidence() {
        val faces = listOf(
            face("content://media/1", quality = 0.90f, confidence = 0.95f),
            face("content://media/2", quality = 0.55f, confidence = 0.75f),
            face("content://media/3", quality = 0.25f, confidence = 0.50f),
            face("content://media/4", quality = 0.85f, confidence = 0.60f)
        )

        val highQuality = UnknownFacesEngine.filterUnknownFaces(faces, qualityFilter = FaceQualityFilter.HIGH)
        assertEquals(listOf("content://media/1", "content://media/4"), highQuality.map { it.mediaUri })

        val highBoth = UnknownFacesEngine.filterUnknownFaces(
            faces,
            qualityFilter = FaceQualityFilter.HIGH,
            confidenceFilter = FaceConfidenceFilter.HIGH
        )
        assertEquals(listOf("content://media/1"), highBoth.map { it.mediaUri })

        val lowConfidence = UnknownFacesEngine.filterUnknownFaces(faces, confidenceFilter = FaceConfidenceFilter.LOW)
        assertEquals(listOf("content://media/3", "content://media/4"), lowConfidence.map { it.mediaUri })
    }

    @Test
    fun suggestIdentitiesForFace_ranksClosestNamedPeopleWithinThreshold() {
        val prototypes = listOf(
            NamedPersonPrototype("p_alice", "Alice", listOf(floatArrayOf(1f, 0f, 0f, 0f))),
            NamedPersonPrototype("p_bob", "Bob", listOf(floatArrayOf(0.8f, 0.6f, 0f, 0f))),
            NamedPersonPrototype("p_far", "FarAway", listOf(floatArrayOf(0f, 0f, 0f, 1f)))
        )
        val unknown = face("content://media/10", embedding = floatArrayOf(0.98f, 0.2f, 0f, 0f))

        val suggestions = UnknownFacesEngine.suggestIdentitiesForFace(
            face = unknown,
            namedPrototypes = prototypes,
            maxSuggestions = 3,
            maxCosineDistance = 0.58f
        )

        assertEquals(2, suggestions.size)
        assertEquals("p_alice", suggestions[0].personId)
        assertEquals("p_bob", suggestions[1].personId)
        assertTrue(suggestions[0].similarityPercent > suggestions[1].similarityPercent)
    }

    @Test
    fun groupDuplicateUnknownFaces_returnsAllQualifiedIdentityCandidates() {
        val unknown = face("content://media/all-candidates")
        val prototypes = (1..5).map { index ->
            NamedPersonPrototype(
                personId = "person_$index",
                displayName = "Person $index",
                centroids = listOf(floatArrayOf(1f, index * 0.01f, 0f, 0f))
            )
        }

        val group = UnknownFacesEngine.groupDuplicateUnknownFaces(
            faces = listOf(unknown),
            namedPrototypes = prototypes
        ).single()

        assertEquals(5, group.suggestions.size)
        assertEquals(
            prototypes.map { it.personId }.toSet(),
            group.suggestions.map { it.personId }.toSet()
        )
    }

    @Test
    fun groupDuplicateUnknownFaces_groupsNearIdenticalObservations() {
        val f1 = face("content://media/a", embedding = floatArrayOf(1f, 0.05f, 0f, 0f), quality = 0.85f)
        val f2 = face("content://media/b", embedding = floatArrayOf(0.99f, 0.12f, 0f, 0f), quality = 0.72f)
        val f3 = face("content://media/c", embedding = floatArrayOf(0f, 0f, 1f, 0f), quality = 0.90f)
        val prototypes = listOf(
            NamedPersonPrototype("p_alice", "Alice", listOf(floatArrayOf(1f, 0f, 0f, 0f)))
        )

        val groups = UnknownFacesEngine.groupDuplicateUnknownFaces(
            faces = listOf(f1, f2, f3),
            namedPrototypes = prototypes
        )

        assertEquals(2, groups.size)
        assertEquals(2, groups[0].size)
        assertEquals("p_alice", groups[0].suggestions.firstOrNull()?.personId)
        assertEquals(1, groups[1].size)
        assertEquals("content://media/c", groups[1].primaryFace.mediaUri)
    }


    private fun reviewSuggestion(
        id: String,
        targetId: String,
        embedding: FloatArray,
        distance: Float = 0.25f,
        quality: Float = 0.8f,
        clusterId: String = ""
    ) = ReviewSuggestion(
        id = id, faceId = "face_$id", mediaUri = "content://media/$id", faceIndex = 0,
        suggestedPersonId = targetId,
        suggestedPersonName = targetId.replaceFirstChar { it.uppercase() },
        distance = distance, engineId = "buffalo_l", clusterId = clusterId,
        embedding = embedding, quality = quality
    )

    @Test
    fun groupReviewSuggestions_groupsSimilarFacesOnlyWithinSameSuggestedIdentity() {
        val suggestions = listOf(
            reviewSuggestion("a1", "person_a", floatArrayOf(1f, 0.02f, 0f, 0f), quality = 0.95f),
            reviewSuggestion("a2", "person_a", floatArrayOf(0.99f, 0.12f, 0f, 0f), quality = 0.8f),
            reviewSuggestion("a3", "person_a", floatArrayOf(0f, 0f, 1f, 0f), quality = 0.9f),
            reviewSuggestion("b1", "person_b", floatArrayOf(1f, 0.02f, 0f, 0f), quality = 0.9f)
        )
        val groups = UnknownFacesEngine.groupReviewSuggestions(suggestions)
        assertEquals(3, groups.size)
        val personA = groups.filter { it.suggestedPersonId == "person_a" }
        assertEquals(listOf(2, 1), personA.map { it.suggestions.size }.sortedDescending())
        assertEquals(1, groups.count { it.suggestedPersonId == "person_b" })
        assertEquals(setOf("a1", "a2"), personA.first { it.suggestions.size == 2 }.suggestions.map { it.id }.toSet())
        assertTrue(groups.all { it.bestSimilarityPercent >= 0 })
    }

    @Test
    fun groupReviewSuggestions_usesClusterFallbackWhenEmbeddingIsUnavailable() {
        val suggestions = listOf(
            reviewSuggestion("same_1", "person_a", floatArrayOf(0f), clusterId = "stored-cluster"),
            reviewSuggestion("same_2", "person_a", floatArrayOf(0f), clusterId = "stored-cluster"),
            reviewSuggestion("alone", "person_a", floatArrayOf(0f), clusterId = "")
        ).map { it.copy(embedding = FloatArray(0)) }
        val groups = UnknownFacesEngine.groupReviewSuggestions(suggestions)
        assertEquals(2, groups.size)
        assertEquals(2, groups.first { it.suggestions.size == 2 }.suggestions.size)
        assertEquals("alone", groups.first { it.suggestions.size == 1 }.suggestions.single().id)
    }

    @Test
    fun reviewSuggestionEqualityComparesEmbeddingContents() {
        val a = reviewSuggestion("same", "person_a", floatArrayOf(1f, 0f))
        val b = reviewSuggestion("same", "person_a", floatArrayOf(1f, 0f))
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }

    @Test
    fun findAmbiguousIdentityMatches_flagsOnlyCloseCompetingCandidates() {
        val prototypes = listOf(
            NamedPersonPrototype("p_alice", "Alice", listOf(floatArrayOf(1f, 0f, 0f, 0f))),
            NamedPersonPrototype("p_bob", "Bob", listOf(floatArrayOf(0.707f, 0.707f, 0f, 0f)))
        )
        // Halfway between Alice and Bob -> ambiguous
        val ambiguousFace = face("content://media/amb", embedding = floatArrayOf(0.92f, 0.39f, 0f, 0f))
        // Clearly Alice -> not ambiguous
        val clearFace = face("content://media/clear", embedding = floatArrayOf(1f, 0f, 0f, 0f))

        val matches = UnknownFacesEngine.findAmbiguousIdentityMatches(
            unknownFaces = listOf(ambiguousFace, clearFace),
            namedPrototypes = prototypes,
            maxCosineDistance = 0.58f,
            maxMargin = 0.12f
        )

        assertEquals(1, matches.size)
        assertEquals("content://media/amb", matches.first().face.mediaUri)
        assertEquals(2, matches.first().candidates.size)
    }

    @Test
    fun groupDuplicateSuggestionsBySimilarity_clustersConnectedPeopleUnderBestAnchor() {
        val people = listOf(
            PersonSummary(id = "p_named", displayName = "Alice", faceCount = 12, sampleUri = null, isNamed = true),
            PersonSummary(id = "p_u1", displayName = "", faceCount = 20, sampleUri = null, isNamed = false),
            PersonSummary(id = "p_u2", displayName = "", faceCount = 5, sampleUri = null, isNamed = false),
            PersonSummary(id = "p_b1", displayName = "Bob", faceCount = 8, sampleUri = null, isNamed = true),
            PersonSummary(id = "p_b2", displayName = "", faceCount = 3, sampleUri = null, isNamed = false)
        ).associateBy { it.id }

        val suggestions = listOf(
            DuplicatePersonSuggestion("p_named", "p_u1", distance = 0.18f, similarityPercent = 82),
            DuplicatePersonSuggestion("p_u1", "p_u2", distance = 0.25f, similarityPercent = 75),
            DuplicatePersonSuggestion("p_b1", "p_b2", distance = 0.38f, similarityPercent = 62)
        )

        val groups = UnknownFacesEngine.groupDuplicateSuggestionsBySimilarity(suggestions, people)
        assertEquals(2, groups.size)

        // Highest similarity group first, anchored by named person "Alice"
        assertEquals("p_named", groups[0].target.id)
        assertEquals(listOf("p_u1", "p_u2"), groups[0].candidates.map { it.person.id })
        assertEquals(82, groups[0].bestSimilarityPercent)
        assertEquals(SimilarityTier.HIGH, groups[0].tier)

        assertEquals("p_b1", groups[1].target.id)
        assertEquals(listOf("p_b2"), groups[1].candidates.map { it.person.id })
        assertEquals(SimilarityTier.MEDIUM, groups[1].tier)
    }

    @Test
    fun buildSimilaritySections_ordersTiersHighToLow() {
        val people = listOf(
            PersonSummary(id = "p1", displayName = "Alice", faceCount = 10, sampleUri = null, isNamed = true),
            PersonSummary(id = "p2", displayName = "", faceCount = 4, sampleUri = null, isNamed = false)
        ).associateBy { it.id }

        val mergeGroups = UnknownFacesEngine.groupDuplicateSuggestionsBySimilarity(
            listOf(DuplicatePersonSuggestion("p1", "p2", distance = 0.44f, similarityPercent = 56)),
            people
        )
        val identityGroups = UnknownFacesEngine.groupReviewSuggestions(
            listOf(
                reviewSuggestion("hi", "p1", floatArrayOf(1f, 0f, 0f, 0f), distance = 0.20f),
                reviewSuggestion("med", "p1", floatArrayOf(0f, 1f, 0f, 0f), distance = 0.34f)
            )
        )

        val sections = UnknownFacesEngine.buildSimilaritySections(mergeGroups, identityGroups)
        assertEquals(listOf(SimilarityTier.HIGH, SimilarityTier.MEDIUM, SimilarityTier.LOW), sections.map { it.tier })
        assertEquals(1, sections[0].identityGroups.size)
        assertEquals(1, sections[1].identityGroups.size)
        assertEquals(1, sections[2].mergeGroups.size)
    }
}

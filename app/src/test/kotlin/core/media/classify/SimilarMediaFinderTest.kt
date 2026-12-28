package com.amresalehin.emre.core.media

import com.amresalehin.emre.ai.embeddings.QuantizedVector
import com.amresalehin.emre.ai.embeddings.SemanticVectorMath
import com.amresalehin.emre.core.catalog.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarMediaFinderTest {

    private fun samplePhoto(
        id: Long,
        uri: String = "content://media/external/images/media/$id",
        isVideo: Boolean = false,
        isTrashed: Boolean = false
    ) = MediaItem(
        id = id,
        uri = uri,
        name = "IMG_$id.jpg",
        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
        dateAddedSeconds = 1_700_000_000L + id,
        dateTakenMillis = 1_700_000_000_000L + id * 1000L,
        sizeBytes = 1024L * 100L,
        width = 1200,
        height = 900,
        relativePath = "DCIM/Camera/",
        isVideo = isVideo,
        isTrashed = isTrashed
    )

    private fun quantizedOf(vararg values: Float): QuantizedVector =
        SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(values))

    @Test
    fun resolveMatchedCandidate_matchesExactLibraryUri() {
        val a = samplePhoto(101L)
        val b = samplePhoto(202L)
        val matched = SimilarMediaFinder.resolveMatchedCandidate(b.uri, listOf(a, b))
        assertEquals(b, matched)
    }

    @Test
    fun resolveMatchedCandidate_matchesPhotoPickerUriByTrailingMediaId() {
        val a = samplePhoto(101L)
        val b = samplePhoto(202L)
        val pickerUri = "content://media/picker/0/com.android.providers.media.photopicker/media/202"
        val matched = SimilarMediaFinder.resolveMatchedCandidate(pickerUri, listOf(a, b))
        assertEquals(b, matched)
    }

    @Test
    fun resolveMatchedCandidate_returnsNullForUnknownUri() {
        val a = samplePhoto(101L)
        assertNull(
            SimilarMediaFinder.resolveMatchedCandidate(
                "content://com.example.provider/documents/external_999.jpg",
                listOf(a)
            )
        )
    }

    @Test
    fun rankEmbeddingMatches_sortsDescendingFiltersThresholdAndExcludesInvalidItems() {
        val targetVec = quantizedOf(1f, 0f, 0f, 0f)
        val best = samplePhoto(1L)
        val good = samplePhoto(2L)
        val weak = samplePhoto(3L)
        val video = samplePhoto(4L, isVideo = true)
        val trashed = samplePhoto(5L, isTrashed = true)
        val wrongDim = samplePhoto(6L)

        val embeddings = mapOf(
            best.uri to quantizedOf(0.99f, 0.14f, 0f, 0f),
            good.uri to quantizedOf(0.80f, 0.60f, 0f, 0f),
            weak.uri to quantizedOf(0.20f, 0.98f, 0f, 0f),
            video.uri to quantizedOf(1f, 0f, 0f, 0f),
            trashed.uri to quantizedOf(1f, 0f, 0f, 0f),
            wrongDim.uri to quantizedOf(1f, 0f)
        )

        val matches = SimilarMediaFinder.rankEmbeddingMatches(
            targetVec = targetVec,
            eligible = listOf(weak, good, best, video, trashed, wrongDim),
            allEmbeddings = embeddings,
            minSimilarity = 0.62f,
            maxResults = 10
        )

        assertEquals(listOf(best.uri, good.uri), matches.map { it.item.uri })
        assertTrue(matches[0].similarity > matches[1].similarity)
        assertEquals("Visual AI", matches[0].method)
    }

    @Test
    fun rankEmbeddingMatches_respectsMaxResultsCap() {
        val targetVec = quantizedOf(1f, 0f, 0f, 0f)
        val items = (1L..5L).map { samplePhoto(it) }
        val embeddings = items.associate { it.uri to quantizedOf(1f, 0f, 0f, 0f) }

        val matches = SimilarMediaFinder.rankEmbeddingMatches(
            targetVec = targetVec,
            eligible = items,
            allEmbeddings = embeddings,
            minSimilarity = 0.5f,
            maxResults = 2
        )

        assertEquals(2, matches.size)
    }

    @Test
    fun scorePerceptualCandidate_combinesDHashAndColorOverlap() {
        val identicalHash = 0x0F0F_0F0F_0F0F_0F0FL
        val scoreNoColors = SimilarMediaFinder.scorePerceptualCandidate(
            targetHash = identicalHash,
            candidateHash = identicalHash,
            targetColors = emptySet(),
            candidateColors = emptySet()
        )
        assertEquals(0.88f, scoreNoColors, 0.001f)

        val scoreSameColors = SimilarMediaFinder.scorePerceptualCandidate(
            targetHash = identicalHash,
            candidateHash = identicalHash,
            targetColors = setOf("Blue", "White"),
            candidateColors = setOf("Blue", "White")
        )
        assertEquals(1.0f, scoreSameColors, 0.001f)

        val oppositeHash = identicalHash.inv()
        val scoreOpposite = SimilarMediaFinder.scorePerceptualCandidate(
            targetHash = identicalHash,
            candidateHash = oppositeHash,
            targetColors = setOf("Blue"),
            candidateColors = setOf("Red")
        )
        assertEquals(0.0f, scoreOpposite, 0.001f)
    }
}

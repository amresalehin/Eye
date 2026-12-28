package com.amresalehin.emregallery.gallery.collections

import com.amresalehin.emregallery.ai.embeddings.QuantizedVector
import com.amresalehin.emregallery.ai.embeddings.SemanticVectorMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.gallery.locked.*

class PhotoStackEngineTest {

    private fun photo(
        id: Long,
        timeMillis: Long,
        folder: String = "DCIM/Camera/",
        width: Int = 4000,
        height: Int = 3000,
        orientationDegrees: Int = 0,
        isVideo: Boolean = false
    ) = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        name = "IMG_$id.jpg",
        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
        dateAddedSeconds = timeMillis / 1000L,
        dateTakenMillis = timeMillis,
        sizeBytes = 2_000_000L + id,
        width = width,
        height = height,
        relativePath = folder,
        isVideo = isVideo,
        orientationDegrees = orientationDegrees
    )

    private fun embedding(vararg values: Float): QuantizedVector =
        SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(values))

    private fun fingerprint(
        hHash: Long,
        vHash: Long,
        r: Int,
        g: Int,
        b: Int,
        dominantBin: Int
    ): PerceptualFingerprint {
        val grid = ByteArray(PerceptualFingerprint.COLOR_GRID_BYTES) { idx ->
            when (idx % 3) {
                0 -> r.toByte()
                1 -> g.toByte()
                else -> b.toByte()
            }
        }
        val hist = ByteArray(PerceptualFingerprint.COLOR_HIST_BYTES)
        hist[dominantBin.coerceIn(0, PerceptualFingerprint.COLOR_HIST_BYTES - 1)] = 255.toByte()
        return PerceptualFingerprint(hHash = hHash, vHash = vHash, colorGrid = grid, colorHist = hist)
    }

    @Test
    fun unrelatedPhotosTakenTwoSecondsApartAreNotStacked() {
        val t0 = 1_700_000_000_000L
        val a = photo(1, t0)
        val b = photo(2, t0 + 2_000L)

        val signals = PhotoStackVisualSignals(
            embeddings = mapOf(
                a.uri to embedding(1f, 0f, 0f, 0f),
                b.uri to embedding(0f, 1f, 0f, 0f)
            ),
            fingerprints = mapOf(
                a.uri to fingerprint(0x0000_0000_0000_0000L, 0x0000_0000_0000_0000L, 20, 40, 220, 7),
                b.uri to fingerprint(-1L, -1L, 230, 180, 30, 1)
            )
        )

        val projection = PhotoStackEngine.project(listOf(a, b), visualSignals = signals)
        assertEquals(2, projection.displayMedia.size)
        assertTrue(projection.stackByTopUri.isEmpty())
    }

    @Test
    fun relatedRetakesNinetySecondsApartAcrossInterveningVideoAreStacked() {
        val t0 = 1_700_000_000_000L
        val a = photo(1, t0)
        val video = photo(2, t0 + 30_000L, isVideo = true)
        val unrelated = photo(3, t0 + 45_000L)
        val aRetake = photo(4, t0 + 90_000L)

        val signals = PhotoStackVisualSignals(
            embeddings = mapOf(
                a.uri to embedding(0.95f, 0.25f, 0.10f, 0.05f),
                unrelated.uri to embedding(0.05f, 0.10f, 0.95f, 0.25f),
                aRetake.uri to embedding(0.93f, 0.30f, 0.12f, 0.05f)
            )
        )

        val projection = PhotoStackEngine.project(
            sortedMedia = listOf(a, video, unrelated, aRetake),
            visualSignals = signals
        )

        assertEquals(3, projection.displayMedia.size)
        assertEquals(1, projection.stackByTopUri.size)
        val stack = projection.stackByMemberUri[a.uri]!!
        assertEquals(listOf(a.uri, aRetake.uri), stack.items.map { it.uri })
        // Timeline order preserved: stack at index 0, video at 1, unrelated at 2.
        assertEquals(video.uri, projection.displayMedia[1].uri)
        assertEquals(unrelated.uri, projection.displayMedia[2].uri)
    }

    @Test
    fun preventsTransitiveChainDriftAgainstAnchor() {
        val t0 = 1_700_000_000_000L
        val a = photo(1, t0)
        val b = photo(2, t0 + 3_000L)
        val c = photo(3, t0 + 6_000L)

        // A~B (~0.88), B~C (~0.88), but A~C (~0.55) -> C must NOT join A's stack.
        val signals = PhotoStackVisualSignals(
            embeddings = mapOf(
                a.uri to embedding(1.0f, 0.0f, 0.0f, 0.0f),
                b.uri to embedding(0.88f, 0.47f, 0.0f, 0.0f),
                c.uri to embedding(0.55f, 0.83f, 0.0f, 0.0f)
            )
        )

        val projection = PhotoStackEngine.project(listOf(a, b, c), visualSignals = signals)
        assertEquals(2, projection.displayMedia.size)
        val stackA = projection.stackByMemberUri[a.uri]!!
        assertEquals(listOf(a.uri, b.uri), stackA.items.map { it.uri })
        assertTrue(projection.stackByMemberUri[c.uri] == null)
    }

    @Test
    fun perceptualFallbackStacksSimilarRetakesWithoutEmbeddings() {
        val t0 = 1_700_000_000_000L
        val a = photo(1, t0)
        val b = photo(2, t0 + 40_000L)

        val fpA = fingerprint(0x0F0F_F0F0_0F0F_F0F0L, 0xAAAA_5555_AAAA_5555UL.toLong(), 120, 140, 160, 6)
        // Differ by only 4 bits out of 128 and tiny RGB shift
        val fpB = fingerprint(0x0F0F_F0F0_0F0F_F0F3L, 0xAAAA_5555_AAAA_5556UL.toLong(), 124, 138, 158, 6)

        val signals = PhotoStackVisualSignals(
            fingerprints = mapOf(a.uri to fpA, b.uri to fpB)
        )

        val projection = PhotoStackEngine.project(listOf(a, b), visualSignals = signals)
        assertEquals(1, projection.displayMedia.size)
        assertEquals(2, projection.stackByMemberUri[a.uri]?.count)
    }

    @Test
    fun orientationNormalizedAspectRatioAllowsRotatedSameOrientationMatch() {
        val t0 = 1_700_000_000_000L
        // Both are effectively 3:4 portrait (one stored 3000x4000 @0deg, one 4000x3000 @90deg)
        val a = photo(1, t0, width = 3000, height = 4000, orientationDegrees = 0)
        val b = photo(2, t0 + 5_000L, width = 4000, height = 3000, orientationDegrees = 90)

        val signals = PhotoStackVisualSignals(
            embeddings = mapOf(
                a.uri to embedding(0.9f, 0.3f, 0.1f, 0.1f),
                b.uri to embedding(0.89f, 0.32f, 0.1f, 0.1f)
            )
        )

        val projection = PhotoStackEngine.project(listOf(a, b), visualSignals = signals)
        assertEquals(1, projection.displayMedia.size)
        assertEquals(2, projection.stackByMemberUri[a.uri]?.count)
    }

    @Test
    fun unstackedIdsPreserveOriginalOrderAndPreventSubstackReformation() {
        val t0 = 1_700_000_000_000L
        val a = photo(1, t0)
        val b = photo(2, t0 + 2_000L)
        val c = photo(3, t0 + 4_000L)
        val vec = embedding(0.9f, 0.3f, 0.1f, 0.1f)
        val signals = PhotoStackVisualSignals(
            embeddings = mapOf(a.uri to vec, b.uri to vec, c.uri to vec)
        )

        val initial = PhotoStackEngine.project(listOf(a, b, c), visualSignals = signals)
        val stackId = initial.stackByMemberUri[a.uri]!!.id

        val unstacked = PhotoStackEngine.project(
            sortedMedia = listOf(a, b, c),
            unstackedIds = setOf(stackId),
            visualSignals = signals
        )
        assertEquals(listOf(a.uri, b.uri, c.uri), unstacked.displayMedia.map { it.uri })
        assertTrue(unstacked.stackByTopUri.isEmpty())
    }
}

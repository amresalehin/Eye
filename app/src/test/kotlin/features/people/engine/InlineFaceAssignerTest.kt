package com.amresalehin.emre.people.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class InlineFaceAssignerTest {

    private fun sharpFace(
        emb: FloatArray,
        left: Float = 0.1f,
        top: Float = 0.1f,
        right: Float = 0.4f,
        bottom: Float = 0.4f,
        score: Float = 0.96f,
        blurValue: Float = 500f,
        isSideways: Boolean = false
    ) = RawFaceDetection(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        score = score,
        embedding = emb,
        blurValue = blurValue,
        isSideways = isSideways
    )

    private fun unit2d(angleRad: Double, dim: Int = 512): FloatArray {
        val v = FloatArray(dim)
        v[0] = cos(angleRad).toFloat()
        v[1] = sin(angleRad).toFloat()
        return v
    }

    private fun randomUnitVec(rng: Random, dim: Int = 512): FloatArray {
        val v = FloatArray(dim) { (rng.nextFloat() * 2f) - 1f }
        return YoloFacePipeline.l2Normalize(v)
    }

    private fun floatCosineDist(a: FloatArray, b: FloatArray): Double {
        var dot = 0.0
        for (i in a.indices) dot += a[i].toDouble() * b[i].toDouble()
        return 1.0 - dot.coerceIn(-1.0, 1.0)
    }

    @Test
    fun assignPhoto_groupsSamePersonAndPromotesSingletonToEstablished() {
        val assigner = InlineFaceAssigner(distanceThreshold = 0.45)
        val embA1 = unit2d(0.0)
        val embA2 = unit2d(0.15) // cos dist ~0.011
        val embB1 = unit2d(Math.PI / 2.0) // orthogonal

        val c1 = assigner.assignPhoto(listOf(sharpFace(embA1)), creationTimeMs = 1_000L).single()
        assertNotNull(c1)
        assertEquals(0, assigner.establishedCount)
        assertEquals(1, assigner.activeSingletonCount)

        // Second photo of Person A promotes singleton -> established
        val c2 = assigner.assignPhoto(listOf(sharpFace(embA2)), creationTimeMs = 10_000L).single()
        assertEquals(c1, c2)
        assertEquals(1, assigner.establishedCount)
        assertEquals(0, assigner.activeSingletonCount)

        // Orthogonal Person B allocates a fresh singleton
        val cB = assigner.assignPhoto(listOf(sharpFace(embB1)), creationTimeMs = 20_000L).single()
        assertNotNull(cB)
        assertNotEquals(c1, cB)
        assertEquals(1, assigner.establishedCount)
        assertEquals(1, assigner.activeSingletonCount)
    }

    @Test
    fun int8Quantization_preservesHighDimensionalCosineAccuracy() {
        val rng = Random(42)
        val base = randomUnitVec(rng, dim = 512)
        val assigner = InlineFaceAssigner(
            distanceThreshold = 0.45,
            seeds = listOf(
                InlineFaceAssigner.ClusterSeed(
                    clusterId = "seed_a",
                    mean = base,
                    count = 5,
                    personId = "person_a"
                )
            )
        )
        // Add small noise so cosine distance is ~0.02
        val noisy = base.copyOf()
        for (i in noisy.indices) noisy[i] += ((rng.nextFloat() * 2f) - 1f) * 0.008f
        val noisyUnit = YoloFacePipeline.l2Normalize(noisy)

        val assigned = assigner.assignPhoto(listOf(sharpFace(noisyUnit))).single()
        assertEquals("seed_a", assigned)

        val drained = assigner.drainDirtySummaries()
        assertEquals(1, drained.size)
        val reconstructed = drained.single().mean
        // After 5+1 weighted update with close vector, distance to original base remains very small
        assertTrue(floatCosineDist(base, reconstructed) < 0.015)
    }

    @Test
    fun uncappedTiers_growDynamicallyWithoutEvictionAndStayCompactInInt8() {
        val assigner = InlineFaceAssigner(distanceThreshold = 0.25)
        val rng = Random(123)
        val vectors = ArrayList<FloatArray>(300)
        val firstIds = ArrayList<String>(300)

        // Feed 300 distinct random 512-d people (exceeds initial 64-slot allocation & SimHash threshold 256)
        for (i in 0 until 300) {
            val emb = randomUnitVec(rng, dim = 512)
            vectors.add(emb)
            val cid = assigner.assignPhoto(listOf(sharpFace(emb)), creationTimeMs = i * 10_000L).single()
            assertNotNull(cid)
            firstIds.add(cid!!)
        }

        // Zero artificial eviction: all 300 singletons remain active and matchable
        assertEquals(300, assigner.activeSingletonCount)
        assertEquals(0, assigner.establishedCount)

        // Even the very first singleton (index 0) is NEVER evicted and promotes cleanly on its second photo
        val promotedCid = assigner.assignPhoto(listOf(sharpFace(vectors[0])), creationTimeMs = 5_000_000L).single()
        assertEquals(firstIds[0], promotedCid)
        assertEquals(1, assigner.establishedCount)
        assertEquals(299, assigner.activeSingletonCount)

        // Packed Int8 footprint for 300 512-d clusters stays well under 1 MB
        assertTrue(
            "Expected compact Int8 heap under 1 MB for 300 clusters, got ${assigner.estimatedHeapBytes()}",
            assigner.estimatedHeapBytes() < 1024L * 1024L
        )
    }

    @Test
    fun coreFirstGating_defersBlurryFaceThenRescuesWithoutCentroidDrift() {
        val assigner = InlineFaceAssigner(distanceThreshold = 0.50)
        val embA = unit2d(0.0)
        val blurryEmb = unit2d(0.20) // close to A, but very blurry

        // Blurry face arrives BEFORE any sharp photo of Person A -> must be deferred (null)
        val blurryDet = sharpFace(
            emb = blurryEmb,
            blurValue = YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD - 10f
        )
        val deferred = assigner.assignPhoto(listOf(blurryDet), creationTimeMs = 1_000L).single()
        assertNull(deferred)
        assertEquals(0, assigner.establishedCount)
        assertEquals(0, assigner.activeSingletonCount)

        // Two sharp photos of Person A arrive later -> creates established cluster
        val c1 = assigner.assignPhoto(listOf(sharpFace(embA)), creationTimeMs = 10_000L).single()
        val c2 = assigner.assignPhoto(listOf(sharpFace(embA)), creationTimeMs = 20_000L).single()
        assertEquals(c1, c2)
        val beforeRescueMean = assigner.drainDirtySummaries().single().mean

        // End-of-scan deferred border rescue attaches the blurry face to Person A
        val rescuedCid = assigner.assignDeferredBorderFace(
            embedding = blurryEmb,
            quality = 0.35f,
            bad = true
        )
        assertEquals(c1, rescuedCid)

        // Count incremented to 3, but centroid was NOT drifted by the blurry face
        val afterRescue = assigner.drainDirtySummaries().single()
        assertEquals(3, afterRescue.count)
        assertTrue(floatCosineDist(beforeRescueMean, afterRescue.mean) < 1e-4)
    }

    @Test
    fun samePhotoExclusion_separatesIdenticalFacesInStillPhotoButAllowsVideo() {
        val emb = unit2d(0.0)
        val assigner = InlineFaceAssigner(distanceThreshold = 0.45)

        // Still photo with two very similar faces must NEVER assign both to the same cluster
        val stillAssigned = assigner.assignPhoto(
            detections = listOf(
                sharpFace(emb, left = 0.05f, right = 0.35f),
                sharpFace(emb, left = 0.55f, right = 0.85f)
            ),
            isVideo = false,
            creationTimeMs = 1_000L
        )
        assertEquals(2, stillAssigned.size)
        assertNotNull(stillAssigned[0])
        assertNotNull(stillAssigned[1])
        assertNotEquals(stillAssigned[0], stillAssigned[1])

        // Video with two keyframes of the same person SHOULD map both to the same cluster
        val videoAssigner = InlineFaceAssigner(distanceThreshold = 0.45)
        val videoAssigned = videoAssigner.assignPhoto(
            detections = listOf(
                sharpFace(emb, left = 0.1f, right = 0.4f),
                sharpFace(emb, left = 0.12f, right = 0.42f)
            ),
            isVideo = true,
            creationTimeMs = 2_000L
        )
        assertEquals(videoAssigned[0], videoAssigned[1])
    }

    @Test
    fun ambiguityMarginGuard_defersFaceEquidistantBetweenTwoDistinctPeople() {
        // Two established people separated by angle ~0.6 rad (~0.175 cos dist)
        val embA = unit2d(0.0)
        val embB = unit2d(0.60)
        val embMid = unit2d(0.30) // equidistant to both A and B (gap = 0 < AMBIGUITY_MARGIN)

        val assigner = InlineFaceAssigner(
            distanceThreshold = 0.50,
            seeds = listOf(
                InlineFaceAssigner.ClusterSeed("cA", embA, count = 4, personId = "pA"),
                InlineFaceAssigner.ClusterSeed("cB", embB, count = 4, personId = "pB")
            )
        )

        val assigned = assigner.assignPhoto(listOf(sharpFace(embMid)), creationTimeMs = 1_000L).single()
        assertNull("Ambiguous lookalike must return null instead of polluting either cluster", assigned)
    }

    @Test
    fun negativeFeedback_preventsAssigningToRejectedCluster() {
        val emb = unit2d(0.0)
        val assigner = InlineFaceAssigner(
            distanceThreshold = 0.50,
            seeds = listOf(
                InlineFaceAssigner.ClusterSeed("cRejected", emb, count = 5, personId = "pRejected")
            ),
            rejectedClustersByFaceId = mapOf("face_1" to setOf("cRejected"))
        )

        val assigned = assigner.assignPhoto(
            detections = listOf(sharpFace(emb)),
            faceIds = listOf("face_1")
        ).single()
        assertNotNull(assigned)
        assertNotEquals("cRejected", assigned)
    }

    @Test
    fun dirtyOnlyMicroMerge_mergesUnlockedPromotedClusterAndRespectsLockedCluster() {
        // Unlocked established cluster at angle 0.0
        val embCenter = unit2d(0.0)
        // Same-photo mutual exclusion: est_unlocked is claimed by face 0, so face 1 promotes
        // sing_near; tryMicroMergePromotedCluster must skip est_unlocked because it is used in this photo.
        val assigner = InlineFaceAssigner(
            distanceThreshold = 0.30,
            seeds = listOf(
                InlineFaceAssigner.ClusterSeed("est_unlocked", embCenter, count = 5, personId = "p1", isLocked = false),
                InlineFaceAssigner.ClusterSeed("sing_near", unit2d(0.25), count = 1, personId = null, isLocked = false)
            )
        )
        // Photo contains BOTH embCenter (claims est_unlocked) and unit2d(0.25) (cannot use est_unlocked -> promotes sing_near).
        // Because est_unlocked is used in the same photo, tryMicroMergePromotedCluster skips it!
        val samePhoto = assigner.assignPhoto(
            detections = listOf(
                sharpFace(embCenter, left = 0.05f, right = 0.30f),
                sharpFace(unit2d(0.25), left = 0.55f, right = 0.80f)
            ),
            creationTimeMs = 1_000L
        )
        assertEquals("est_unlocked", samePhoto[0])
        assertEquals("sing_near", samePhoto[1])
        assertTrue(assigner.drainPendingMerges().isEmpty())

        // Now test actual micro-merge when NOT in the same photo:
        // Seed est_unlocked at 0.0 (dist to 0.85 = 0.34 > 0.30) and sing_a at 0.85.
        // Actually use faceId rejection on est_unlocked for the promoting face so it matches sing_near instead.
        val mergeAssigner = InlineFaceAssigner(
            distanceThreshold = 0.35,
            seeds = listOf(
                InlineFaceAssigner.ClusterSeed("est_unlocked", embCenter, count = 5, personId = "p1", isLocked = false),
                InlineFaceAssigner.ClusterSeed("sing_near", unit2d(0.20), count = 1, personId = null, isLocked = false)
            ),
            rejectedClustersByFaceId = mapOf("promote_face" to setOf("est_unlocked"))
        )
        val mergedCid = mergeAssigner.assignPhoto(
            detections = listOf(sharpFace(unit2d(0.18))),
            faceIds = listOf("promote_face"),
            creationTimeMs = 5_000L
        ).single()
        assertEquals("est_unlocked", mergedCid)
        val merges = mergeAssigner.drainPendingMerges()
        assertEquals(1, merges.size)
        assertEquals("sing_near", merges.single().fromClusterId)
        assertEquals("est_unlocked", merges.single().intoClusterId)

        // Same setup with isLocked = true must NOT merge into the locked cluster
        val lockedAssigner = InlineFaceAssigner(
            distanceThreshold = 0.35,
            seeds = listOf(
                InlineFaceAssigner.ClusterSeed("est_locked", embCenter, count = 5, personId = "p1", isLocked = true),
                InlineFaceAssigner.ClusterSeed("sing_near", unit2d(0.20), count = 1, personId = null, isLocked = false)
            ),
            rejectedClustersByFaceId = mapOf("promote_face" to setOf("est_locked"))
        )
        val unmergedCid = lockedAssigner.assignPhoto(
            detections = listOf(sharpFace(unit2d(0.18))),
            faceIds = listOf("promote_face"),
            creationTimeMs = 5_000L
        ).single()
        assertEquals("sing_near", unmergedCid)
        assertTrue(lockedAssigner.drainPendingMerges().isEmpty())
    }

    @Test
    fun burstFastPath_reusesClusterWithinWindowAndRejectsDifferentPerson() {
        val assigner = InlineFaceAssigner(distanceThreshold = 0.45)
        val embA = unit2d(0.0)
        val embB = unit2d(Math.PI / 2.0)

        val frame1 = assigner.assignPhoto(
            detections = listOf(sharpFace(embA, left = 0.20f, top = 0.20f, right = 0.50f, bottom = 0.50f)),
            creationTimeMs = 10_000L
        ).single()
        assertNotNull(frame1)

        // Frame 2: 500ms later, high IoU, same person -> burst fast-path matches and promotes
        val frame2 = assigner.assignPhoto(
            detections = listOf(sharpFace(unit2d(0.05), left = 0.21f, top = 0.20f, right = 0.51f, bottom = 0.50f)),
            creationTimeMs = 10_500L
        ).single()
        assertEquals(frame1, frame2)

        // Frame 3: 500ms later, same bounding box, completely different person -> visual sanity gate blocks burst
        val frame3 = assigner.assignPhoto(
            detections = listOf(sharpFace(embB, left = 0.20f, top = 0.20f, right = 0.50f, bottom = 0.50f)),
            creationTimeMs = 11_000L
        ).single()
        assertNotNull(frame3)
        assertNotEquals(frame1, frame3)
    }

    @Test
    fun drainDirtySummaries_clearsDirtyFlagsAfterDrain() {
        val assigner = InlineFaceAssigner(distanceThreshold = 0.45)
        val emb = unit2d(0.0)

        assigner.assignPhoto(listOf(sharpFace(emb)), creationTimeMs = 1_000L)
        val firstDrain = assigner.drainDirtySummaries()
        assertEquals(1, firstDrain.size)
        assertEquals(1, firstDrain.single().count)

        val secondDrain = assigner.drainDirtySummaries()
        assertTrue("Second drain with no new assignments should be empty", secondDrain.isEmpty())
    }
}

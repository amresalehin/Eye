package com.amresalehin.emre.people.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceClusteringTest {

    private fun unitVec(dim: Int = 512, hotIndex: Int = 0, noise: Float = 0f): FloatArray {
        val arr = FloatArray(dim)
        arr[hotIndex % dim] = 1f
        if (noise != 0f) {
            arr[(hotIndex + 1) % dim] = noise
        }
        return YoloFacePipeline.l2Normalize(arr)
    }

    private fun blendVec(dim: Int = 512, idxA: Int, weightA: Float, idxB: Int, weightB: Float): FloatArray {
        val arr = FloatArray(dim)
        arr[idxA % dim] = weightA
        arr[idxB % dim] = weightB
        return YoloFacePipeline.l2Normalize(arr)
    }

    @Test
    fun linearIncremental_groupsIdenticalAndNearFaces() {
        val nodes = listOf(
            FaceClustering.FaceNode("a#0", unitVec(hotIndex = 0, noise = 0.00f), creationTime = 100L),
            FaceClustering.FaceNode("a#1", unitVec(hotIndex = 0, noise = 0.05f), creationTime = 200L),
            FaceClustering.FaceNode("b#0", unitVec(hotIndex = 10, noise = 0.00f), creationTime = 300L),
            FaceClustering.FaceNode("b#1", unitVec(hotIndex = 10, noise = 0.04f), creationTime = 400L)
        )

        val result = FaceClustering.clusterIncrementally(nodes, distanceThreshold = 0.55)
        assertEquals(result.assignments["a#0"], result.assignments["a#1"])
        assertEquals(result.assignments["b#0"], result.assignments["b#1"])
        assertNotEquals(result.assignments["a#0"], result.assignments["b#0"])
        assertEquals(2, result.means.size)
    }

    @Test
    fun completeLinkage_respectsNotPersonFeedback() {
        val vec = unitVec(hotIndex = 5)
        val n1 = FaceClustering.FaceNode("f1", vec, creationTime = 10L)
        val n2 = FaceClustering.FaceNode("f2", vec, creationTime = 20L, rejectedClusterIds = setOf("c_block"))
        val res1 = FaceClustering.clusterIncrementally(
            listOf(n1.copy(clusterId = "c_block"), n2),
            distanceThreshold = 0.55
        )
        assertNotEquals("c_block", res1.assignments["f2"])
    }

    @Test
    fun recluster_separatesOrthogonalIdentitiesAndRetainsNonIdealFaces() {
        val nodes = listOf(
            FaceClustering.FaceNode("p1_0", unitVec(hotIndex = 1), 1L, mediaUri = "content://img/1"),
            FaceClustering.FaceNode("p1_1", unitVec(hotIndex = 1, noise = 0.03f), 2L, mediaUri = "content://img/2"),
            FaceClustering.FaceNode("p1_soft", unitVec(hotIndex = 1, noise = 0.04f), 3L, bad = true, quality = 0.35f, mediaUri = "content://img/3"),
            FaceClustering.FaceNode("p2_0", unitVec(hotIndex = 20), 4L, mediaUri = "content://img/4"),
            FaceClustering.FaceNode("blurry_other", unitVec(hotIndex = 99), 5L, bad = true, quality = 0.30f, mediaUri = "content://img/5")
        )

        val result = FaceClustering.recluster(nodes, distanceThreshold = 0.55)
        assertEquals(result.assignments["p1_0"], result.assignments["p1_1"])
        assertEquals("Soft/candid face of person 1 should still group with person 1", result.assignments["p1_0"], result.assignments["p1_soft"])
        assertNotEquals(result.assignments["p1_0"], result.assignments["p2_0"])
        assertTrue("Unmatched blurry face should be isolated rather than dropped", "blurry_other" in result.assignments)
        assertNotEquals(result.assignments["p1_0"], result.assignments["blurry_other"])
        assertNotEquals(result.assignments["p2_0"], result.assignments["blurry_other"])
    }

    @Test
    fun clustering_enforcesSamePhotoMutualExclusion() {
        val v1 = unitVec(hotIndex = 3, noise = 0.00f)
        val v2 = unitVec(hotIndex = 3, noise = 0.05f)
        val nodes = listOf(
            FaceClustering.FaceNode("same_0", v1, creationTime = 1000L, mediaUri = "content://photo/group1"),
            FaceClustering.FaceNode("same_1", v2, creationTime = 1000L, mediaUri = "content://photo/group1")
        )

        val inc = FaceClustering.clusterIncrementally(nodes, distanceThreshold = 0.55)
        assertNotEquals(
            "Two distinct faces in the same still photo must not merge",
            inc.assignments["same_0"],
            inc.assignments["same_1"]
        )

        val rec = FaceClustering.recluster(nodes, distanceThreshold = 0.55)
        assertNotEquals(
            "Recluster must preserve same-photo mutual exclusion",
            rec.assignments["same_0"],
            rec.assignments["same_1"]
        )
    }

    @Test
    fun clustering_appliesTemporalAndLocationContextWithinVisualGate() {
        // Cosine distance between (1, 0) and (0.43, 0.9028) is 1 - 0.43 = 0.57 (just above 0.55, within +0.055 slack)
        val anchor = unitVec(hotIndex = 0)
        val borderline = blendVec(idxA = 0, weightA = 0.43f, idxB = 1, weightB = 0.9028f)
        val dissimilar = unitVec(hotIndex = 42) // cosine distance = 1.0 (outside hard visual gate)

        val t0 = 1_700_000_000_000L
        val nodes = listOf(
            FaceClustering.FaceNode("f1", anchor, creationTime = t0, mediaUri = "content://c/1", quality = 1.0f, latitude = 22.52, longitude = 88.36),
            FaceClustering.FaceNode("f2_ctx", borderline, creationTime = t0 + 60_000L, mediaUri = "content://c/2", quality = 1.0f, latitude = 22.52, longitude = 88.36),
            FaceClustering.FaceNode("f3_far", dissimilar, creationTime = t0 + 60_000L, mediaUri = "content://c/3", quality = 1.0f, latitude = 22.52, longitude = 88.36)
        )

        val result = FaceClustering.clusterIncrementally(nodes, distanceThreshold = 0.55)
        assertEquals("Burst time + same spot should assist borderline visual match", result.assignments["f1"], result.assignments["f2_ctx"])
        assertNotEquals("Hard visual gate must prevent context from merging dissimilar faces", result.assignments["f1"], result.assignments["f3_far"])
    }

    @Test
    fun recluster_preservesLockedPersonIdentityAndRejections() {
        val vec = unitVec(hotIndex = 7)
        val nodes = listOf(
            FaceClustering.FaceNode("locked_f1", vec, creationTime = 100L, clusterId = "c_alice", lockedPersonId = "person_alice", priorPersonId = "person_alice", mediaUri = "content://l/1"),
            FaceClustering.FaceNode("fluid_f2", vec, creationTime = 200L, mediaUri = "content://l/2"),
            FaceClustering.FaceNode("rejected_f3", vec, creationTime = 300L, rejectedClusterIds = setOf("c_alice"), mediaUri = "content://l/3")
        )

        val result = FaceClustering.recluster(nodes, distanceThreshold = 0.55)
        val aliceCluster = result.assignments["locked_f1"]!!
        assertEquals("person_alice", result.clusterToPersonId[aliceCluster])
        assertEquals(aliceCluster, result.assignments["fluid_f2"])
        assertNotEquals(aliceCluster, result.assignments["rejected_f3"])
    }

    @Test
    fun clusterIncrementallyFromSeeds_matchesExistingSeedsWithoutExistingFaceEmbeddings() {
        val seedMean = unitVec(hotIndex = 2)
        val seeds = listOf(
            FaceClustering.ExistingClusterSeed(
                clusterId = "cluster_existing_a",
                mean = seedMean,
                count = 5,
                mediaUris = setOf("content://img/old1")
            )
        )
        val unassigned = listOf(
            FaceClustering.FaceNode("new_match", unitVec(hotIndex = 2, noise = 0.04f), creationTime = 500L, mediaUri = "content://img/new1"),
            FaceClustering.FaceNode("new_other", unitVec(hotIndex = 30), creationTime = 600L, mediaUri = "content://img/new2")
        )
        val res = FaceClustering.clusterIncrementallyFromSeeds(unassigned, seeds, distanceThreshold = 0.55)
        assertEquals("cluster_existing_a", res.assignments["new_match"])
        assertNotEquals("cluster_existing_a", res.assignments["new_other"])
        assertEquals(6, res.means["cluster_existing_a"]?.count)
    }

    @Test
    fun clustering_allowsSameVideoUriFacesToGroupTogether() {
        val v1 = unitVec(hotIndex = 4, noise = 0.00f)
        val v2 = unitVec(hotIndex = 4, noise = 0.04f)
        val nodes = listOf(
            FaceClustering.FaceNode("vid_0", v1, creationTime = 1000L, mediaUri = "content://media/external/video/media/42", isVideo = true),
            FaceClustering.FaceNode("vid_1", v2, creationTime = 1000L, mediaUri = "content://media/external/video/media/42", isVideo = true)
        )
        val res = FaceClustering.recluster(nodes, distanceThreshold = 0.55)
        assertEquals("Video keyframes of the same person must merge", res.assignments["vid_0"], res.assignments["vid_1"])
    }
}

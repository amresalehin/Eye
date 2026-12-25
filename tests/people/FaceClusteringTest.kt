package com.amresalehin.emregallery.people.engine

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

    @Test
    fun linearIncremental_groupsIdenticalAndNearFaces() {
        val nodes = listOf(
            FaceClustering.FaceNode("a#0", unitVec(hotIndex = 0, noise = 0.00f), creationTime = 100L),
            FaceClustering.FaceNode("a#1", unitVec(hotIndex = 0, noise = 0.05f), creationTime = 200L),
            FaceClustering.FaceNode("b#0", unitVec(hotIndex = 10, noise = 0.00f), creationTime = 300L),
            FaceClustering.FaceNode("b#1", unitVec(hotIndex = 10, noise = 0.04f), creationTime = 400L)
        )

        val result = FaceClustering.clusterIncrementally(nodes, distanceThreshold = 0.24)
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
            distanceThreshold = 0.24
        )
        assertNotEquals("c_block", res1.assignments["f2"])
    }

    @Test
    fun recluster_separatesOrthogonalIdentitiesAndExcludesBadQuality() {
        val nodes = listOf(
            FaceClustering.FaceNode("p1_0", unitVec(hotIndex = 1), 1L),
            FaceClustering.FaceNode("p1_1", unitVec(hotIndex = 1, noise = 0.03f), 2L),
            FaceClustering.FaceNode("p2_0", unitVec(hotIndex = 20), 3L),
            FaceClustering.FaceNode("blurry", unitVec(hotIndex = 99), 4L, bad = true)
        )

        val result = FaceClustering.recluster(nodes, distanceThreshold = 0.24)
        assertEquals(result.assignments["p1_0"], result.assignments["p1_1"])
        assertNotEquals(result.assignments["p1_0"], result.assignments["p2_0"])
        assertTrue("Bad-quality face should not be assigned to a cluster", "blurry" !in result.assignments)
    }
}

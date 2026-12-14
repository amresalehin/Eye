package com.amresalehin.emregallery.semantic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class EmbeddingGraphEngineTest {

    private fun makeClusterVectors(
        clusterCount: Int,
        perCluster: Int,
        dim: Int = 64
    ): Map<String, FloatArray> {
        val map = LinkedHashMap<String, FloatArray>(clusterCount * perCluster)
        val stride = dim / clusterCount
        for (c in 0 until clusterCount) {
            for (i in 0 until perCluster) {
                val v = FloatArray(dim)
                val base = c * stride
                for (d in 0 until stride) {
                    v[base + d] = 1.0f + ((i * 7 + d * 3) % 11) * 0.015f
                }
                // Tiny cross-axis perturbation
                v[(base + stride + i) % dim] = 0.02f
                map["content://media/cluster_${c}_img_${i}"] = SemanticVectorMath.l2Normalize(v)
            }
        }
        return map
    }

    @Test
    fun buildGraph_handlesEmptyAndSingleNode() {
        val empty = EmbeddingGraphEngine.buildGraph(emptyMap(), modelId = "test_model")
        assertTrue(empty.nodes.isEmpty())
        assertTrue(empty.edges.isEmpty())
        assertTrue(empty.clusters.isEmpty())

        val singleVec = SemanticVectorMath.l2Normalize(FloatArray(32) { it.toFloat() + 1f })
        val single = EmbeddingGraphEngine.buildGraph(
            vectors = mapOf("content://media/1" to singleVec),
            modelId = "test_model"
        )
        assertEquals(1, single.nodes.size)
        assertEquals(1, single.clusters.size)
        assertEquals("content://media/1", single.clusters.first().coverUri)
        assertTrue(single.edges.isEmpty())
    }

    @Test
    fun buildGraph_separatesDistinctVisualClustersIn3DSpace() {
        val vectors = makeClusterVectors(clusterCount = 3, perCluster = 10, dim = 96)
        val snapshot = EmbeddingGraphEngine.buildGraph(
            vectors = vectors,
            modelId = "clip_vit_b32",
            kNeighbors = 6,
            minSimilarity = 0.55f
        )

        assertEquals(30, snapshot.nodes.size)
        assertEquals(3, snapshot.clusters.size)
        assertTrue(snapshot.edges.isNotEmpty())

        // Every coordinate is finite and normalized in [-1, 1]
        for (node in snapshot.nodes) {
            assertTrue(node.x.isFinite() && node.x in -1.001f..1.001f)
            assertTrue(node.y.isFinite() && node.y in -1.001f..1.001f)
            assertTrue(node.z.isFinite() && node.z in -1.001f..1.001f)
        }

        // All 10 items from each synthetic cluster share the same discovered clusterId
        val nodeByUri = snapshot.nodes.associateBy { it.uri }
        val discoveredClusterIds = (0 until 3).map { c ->
            val ids = (0 until 10).map { i -> nodeByUri.getValue("content://media/cluster_${c}_img_${i}").clusterId }.toSet()
            assertEquals("Synthetic cluster $c should map to a single cluster", 1, ids.size)
            ids.first()
        }.toSet()
        assertEquals(3, discoveredClusterIds.size)

        // Inter-cluster centroid distance should exceed intra-cluster spread
        val c0 = snapshot.clusters[0]
        val c1 = snapshot.clusters[1]
        val interDist = hypot(c0.centerX - c1.centerX, c0.centerY - c1.centerY)
        assertTrue("Expected well-separated clusters, got interDist=$interDist", interDist > 0.35f)
    }

    @Test
    fun buildGraph_isDeterministicAcrossRuns() {
        val vectors = makeClusterVectors(clusterCount = 3, perCluster = 8, dim = 64)
        val first = EmbeddingGraphEngine.buildGraph(vectors, modelId = "siglip2")
        val second = EmbeddingGraphEngine.buildGraph(vectors, modelId = "siglip2")

        assertEquals(first.signatureHash, second.signatureHash)
        assertEquals(first.nodes, second.nodes)
        assertEquals(first.edges, second.edges)
        assertEquals(first.clusters, second.clusters)
    }

    @Test
    fun buildGraph_lshPathProducesValidClusters() {
        val vectors = makeClusterVectors(clusterCount = 4, perCluster = 15, dim = 64)
        val snapshot = EmbeddingGraphEngine.buildGraph(
            vectors = vectors,
            modelId = "siglip2",
            kNeighbors = 6,
            minSimilarity = 0.55f,
            exactKnnLimit = 10 // Force LSH k-NN path
        )
        assertEquals(60, snapshot.nodes.size)
        assertTrue(snapshot.edges.isNotEmpty())
        assertTrue(snapshot.clusters.size in 4..8)
    }

    @Test
    fun project3D_preservesPerspectiveDepthOrdering() {
        val front = EmbeddingGraphEngine.project3D(
            x = 0f, y = 0f, z = 0.8f,
            yawRad = 0f, pitchRad = 0f,
            canvasWidth = 1000f, canvasHeight = 1000f, scale = 1f
        )
        val back = EmbeddingGraphEngine.project3D(
            x = 0f, y = 0f, z = -0.8f,
            yawRad = 0f, pitchRad = 0f,
            canvasWidth = 1000f, canvasHeight = 1000f, scale = 1f
        )
        assertTrue(front.depth > back.depth)
        assertTrue(front.perspectiveScale > back.perspectiveScale)
    }
}

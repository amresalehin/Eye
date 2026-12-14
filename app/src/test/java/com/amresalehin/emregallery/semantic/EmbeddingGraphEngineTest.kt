package com.amresalehin.emregallery.semantic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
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
                v[(base + stride + i) % dim] = 0.02f
                map["content://media/cluster_${c}_img_${i}"] = SemanticVectorMath.l2Normalize(v)
            }
        }
        return map
    }

    @Test
    fun int8Quantization_preservesCosineSimilarityWithinTinyTolerance() {
        val a = SemanticVectorMath.l2Normalize(FloatArray(512) { i -> ((i * 17) % 100 - 50).toFloat() })
        val b = SemanticVectorMath.l2Normalize(FloatArray(512) { i -> ((i * 23) % 100 - 45).toFloat() })
        val exact = SemanticVectorMath.dotProduct(a, b)
        val qa = SemanticVectorMath.quantizeInt8(a)
        val qb = SemanticVectorMath.quantizeInt8(b)
        val approx = SemanticVectorMath.dotProductQuantized(qa, qb)
        assertTrue("Expected < 0.005 error, got exact=$exact approx=$approx", abs(exact - approx) < 0.005f)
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

        for (node in snapshot.nodes) {
            assertTrue(node.x.isFinite() && node.x in -1.001f..1.001f)
            assertTrue(node.y.isFinite() && node.y in -1.001f..1.001f)
            assertTrue(node.z.isFinite() && node.z in -1.001f..1.001f)
        }

        val nodeByUri = snapshot.nodes.associateBy { it.uri }
        val discoveredClusterIds = (0 until 3).map { c ->
            val ids = (0 until 10).map { i -> nodeByUri.getValue("content://media/cluster_${c}_img_${i}").clusterId }.toSet()
            assertEquals("Synthetic cluster $c should map to a single cluster", 1, ids.size)
            ids.first()
        }.toSet()
        assertEquals(3, discoveredClusterIds.size)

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
    fun buildGraph_hierarchicalLargeLibraryPathProducesValidClustersAndBounds() {
        val vectors = makeClusterVectors(clusterCount = 8, perCluster = 20, dim = 64)
        val snapshot = EmbeddingGraphEngine.buildGraph(
            vectors = vectors,
            modelId = "siglip2",
            kNeighbors = 6,
            minSimilarity = 0.50f,
            exactKnnLimit = 10 // Force hierarchical 50k+ pipeline
        )
        assertEquals(160, snapshot.nodes.size)
        assertTrue(snapshot.clusters.size in 8..32)
        assertTrue(snapshot.edges.isNotEmpty())
        for (node in snapshot.nodes) {
            assertTrue(node.x.isFinite() && node.x in -1.001f..1.001f)
            assertTrue(node.y.isFinite() && node.y in -1.001f..1.001f)
            assertTrue(node.z.isFinite() && node.z in -1.001f..1.001f)
        }
    }

    @Test
    fun spatialGrid2D_queriesOnlyNodesInViewport() {
        val nodes = listOf(
            EmbeddingGraphNode("a", -0.9f, -0.9f, 0f, 0, 5),
            EmbeddingGraphNode("b", 0.0f, 0.0f, 0f, 1, 3),
            EmbeddingGraphNode("c", 0.9f, 0.9f, 0f, 2, 4)
        )
        val grid = EmbeddingSpatialGrid2D(nodes)
        val topLeft = grid.queryIndices(-1f, -0.5f, -1f, -0.5f, maxResults = 10)
        assertEquals(1, topLeft.size)
        assertEquals("a", nodes[topLeft[0]].uri)
    }

    @Test
    fun project3DBatch_matchesSingleProject3DAndPreservesDepthOrdering() {
        val xs = floatArrayOf(0f, 0f)
        val ys = floatArrayOf(0f, 0f)
        val zs = floatArrayOf(0.8f, -0.8f)
        val sx = FloatArray(2)
        val sy = FloatArray(2)
        val dp = FloatArray(2)
        val sc = FloatArray(2)
        EmbeddingGraphEngine.project3DBatch(
            xs, ys, zs, count = 2,
            yawRad = 0f, pitchRad = 0f,
            canvasWidth = 1000f, canvasHeight = 1000f, scale = 1f,
            outScreenX = sx, outScreenY = sy, outDepth = dp, outScale = sc
        )
        val singleFront = EmbeddingGraphEngine.project3D(0f, 0f, 0.8f, 0f, 0f, 1000f, 1000f, 1f)
        assertEquals(singleFront.screenX, sx[0], 0.01f)
        assertEquals(singleFront.depth, dp[0], 0.01f)
        assertTrue(dp[0] > dp[1])
        assertTrue(sc[0] > sc[1])
    }
}

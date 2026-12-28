package com.amresalehin.emregallery.ai.embeddings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import com.amresalehin.emregallery.ai.constellation.*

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
    fun project3DBatch_matchesSingleProject3DAndCullsBehindCamera() {
        val xs = floatArrayOf(0f, 0f, 0f)
        val ys = floatArrayOf(0f, 0f, 0f)
        val zs = floatArrayOf(0.5f, 1.2f, -0.8f)
        val sx = FloatArray(3)
        val sy = FloatArray(3)
        val dp = FloatArray(3)
        val sc = FloatArray(3)
        val vis = BooleanArray(3)
        EmbeddingGraphEngine.project3DBatch(
            xs, ys, zs, count = 3,
            yawRad = 0f, pitchRad = 0f,
            canvasWidth = 1000f, canvasHeight = 1000f, scale = 1f,
            outScreenX = sx, outScreenY = sy, outDepth = dp, outScale = sc,
            outVisible = vis
        )
        val singleNear = EmbeddingGraphEngine.project3D(0f, 0f, 0.5f, 0f, 0f, 1000f, 1000f, 1f)
        assertTrue(singleNear.visible && vis[0] && vis[1])
        assertTrue(!vis[2])
        assertEquals(singleNear.screenX, sx[0], 0.01f)
        assertEquals(singleNear.depth, dp[0], 0.01f)
        assertTrue(dp[0] < dp[1])
        assertTrue(sc[0] > sc[1])

        // Pulling scale out (< 1f) dollies camera outside the globe so even -Z nodes become visible
        val pulledOut = EmbeddingGraphEngine.project3D(0f, 0f, -0.8f, 0f, 0f, 1000f, 1000f, 0.35f)
        assertTrue(pulledOut.visible)
        assertTrue(pulledOut.depth > EmbeddingGraphEngine.INTERIOR_NEAR_PLANE)
    }

    @Test
    fun dollyAndFovCurves_areC1ContinuousAndMonotonic() {
        val eps = 1e-3f
        assertEquals(0f, EmbeddingGraphEngine.dollyDistanceForScale(1f), 1e-6f)
        val leftSlope = (EmbeddingGraphEngine.dollyDistanceForScale(1f) - EmbeddingGraphEngine.dollyDistanceForScale(1f - eps)) / eps
        val rightSlope = (EmbeddingGraphEngine.dollyDistanceForScale(1f + eps) - EmbeddingGraphEngine.dollyDistanceForScale(1f)) / eps
        assertEquals(leftSlope, rightSlope, 0.02f)

        val scales = floatArrayOf(0.25f, 0.5f, 0.8f, 1.0f, 1.5f, 2.2f, 3.0f, 5.0f, 8.0f)
        for (i in 1 until scales.size) {
            assertTrue(
                "dollyDistanceForScale should strictly decrease as scale increases",
                EmbeddingGraphEngine.dollyDistanceForScale(scales[i]) < EmbeddingGraphEngine.dollyDistanceForScale(scales[i - 1])
            )
            assertTrue(
                "dollyFovZoomForScale should be non-decreasing as scale increases",
                EmbeddingGraphEngine.dollyFovZoomForScale(scales[i]) >= EmbeddingGraphEngine.dollyFovZoomForScale(scales[i - 1])
            )
        }
        for (s in floatArrayOf(0.25f, 0.5f, 1.0f, 1.65f, 2.2f, 4.0f)) {
            val d = EmbeddingGraphEngine.dollyDistanceForScale(s)
            assertEquals(s, EmbeddingGraphEngine.scaleForDollyDistance(d), 1e-3f)
        }
    }

    @Test
    fun filterSnapshotToUris_filtersNodesEdgesAndClusterCoversWithoutRebuilding() {
        val vectors = makeClusterVectors(clusterCount = 2, perCluster = 8, dim = 64)
        val snapshot = EmbeddingGraphEngine.buildGraph(vectors, modelId = "siglip2")
        val hiddenCover = snapshot.clusters.first().coverUri
        val visible = snapshot.nodes.map { it.uri }.filterTo(HashSet()) { it != hiddenCover }

        val filtered = EmbeddingGraphEngine.filterSnapshotToUris(snapshot, visible)
        assertEquals(snapshot.nodes.size - 1, filtered.nodes.size)
        assertTrue(filtered.nodes.none { it.uri == hiddenCover })
        assertTrue(filtered.edges.none { it.sourceUri == hiddenCover || it.targetUri == hiddenCover })
        assertTrue(filtered.clusters.all { it.coverUri in visible && it.memberUris.all { m -> m in visible } })

        // Surviving node degrees must match surviving edges, and cluster centroids must match surviving members
        val expectedDegree = HashMap<String, Int>()
        for (edge in filtered.edges) {
            expectedDegree[edge.sourceUri] = (expectedDegree[edge.sourceUri] ?: 0) + 1
            expectedDegree[edge.targetUri] = (expectedDegree[edge.targetUri] ?: 0) + 1
        }
        for (node in filtered.nodes) {
            assertEquals(expectedDegree[node.uri] ?: 0, node.degree)
        }
        val nodesByUri = filtered.nodes.associateBy { it.uri }
        for (cluster in filtered.clusters) {
            val members = cluster.memberUris.mapNotNull { nodesByUri[it] }
            assertEquals(members.map { it.x }.average().toFloat(), cluster.centerX, 1e-4f)
            assertEquals(members.map { it.y }.average().toFloat(), cluster.centerY, 1e-4f)
            assertEquals(members.map { it.z }.average().toFloat(), cluster.centerZ, 1e-4f)
        }
    }

    @Test
    fun tryPruneCachedSnapshot_prunesMinorDeletionsAndRejectsAdditionsOrLargeDrops() {
        val vectors = makeClusterVectors(clusterCount = 2, perCluster = 10, dim = 64)
        val snapshot = EmbeddingGraphEngine.buildGraph(vectors, modelId = "siglip2")
        val allUris = snapshot.nodes.map { it.uri }

        // Removing 1 of 20 (5% drop) should prune cleanly in-place
        val minorSubset = allUris.drop(1).toSet()
        val newSig = EmbeddingGraphEngine.computeSignature("siglip2", minorSubset)
        val pruned = EmbeddingGraphEngine.tryPruneCachedSnapshot(snapshot, minorSubset, newSig)
        assertNotNull(pruned)
        assertEquals(19, pruned!!.nodes.size)
        assertEquals(newSig, pruned.signatureHash)

        // Adding a new unseen URI must return null (requires rebuild)
        val withAddition = (allUris.drop(2) + "content://media/new_photo").toSet()
        assertNull(
            EmbeddingGraphEngine.tryPruneCachedSnapshot(
                snapshot,
                withAddition,
                EmbeddingGraphEngine.computeSignature("siglip2", withAddition)
            )
        )

        // Removing > 10% (e.g. 5 of 20 = 25% drop) must return null (requires rebuild)
        val largeDrop = allUris.drop(5).toSet()
        assertNull(
            EmbeddingGraphEngine.tryPruneCachedSnapshot(
                snapshot,
                largeDrop,
                EmbeddingGraphEngine.computeSignature("siglip2", largeDrop)
            )
        )
    }
}

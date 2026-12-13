package com.amresalehin.emregallery

import android.content.Context
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.EmbeddingProvenance
import com.amresalehin.emregallery.face.EnteFaceClusteringStrategy
import com.amresalehin.emregallery.face.EnteFaceConstants
import com.amresalehin.emregallery.face.FaceClusterStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FacePipelineFixesTest {

    private lateinit var context: Context
    private lateinit var store: FaceClusterStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("face_index.db")
        store = FaceClusterStore(context)
    }

    private fun basisEmbedding(index: Int, dim: Int = 512): FloatArray {
        val arr = FloatArray(dim)
        arr[index % dim] = 1.0f
        return store.normalize(arr)
    }

    private fun blendedEmbedding(indexA: Int, indexB: Int, weightB: Float, dim: Int = 512): FloatArray {
        val arr = FloatArray(dim)
        arr[indexA % dim] = 1.0f - weightB
        arr[indexB % dim] = weightB
        return store.normalize(arr)
    }

    @Test
    fun lightweightQueriesAvoidEagerEmbeddingReads() {
        val emb1 = basisEmbedding(0)
        val emb2 = basisEmbedding(1)
        val c1 = store.addFace("content://media/u1", 0, emb1, bounds = RectF(0f, 0f, 50f, 50f))
        store.addFace("content://media/u2", 0, emb2, bounds = RectF(0f, 0f, 50f, 50f))
        val p1 = store.facesForMedia("content://media/u1").first().personId!!
        store.renamePerson(p1, "Alice")

        assertEquals(1, store.countUnknownFaces(BuffaloLFaceEngine.ENGINE_ID))
        assertEquals(
            1,
            store.countUnknownFaces(BuffaloLFaceEngine.ENGINE_ID, setOf("content://media/u2"))
        )
        assertEquals(
            0,
            store.countUnknownFaces(BuffaloLFaceEngine.ENGINE_ID, setOf("content://media/u1"))
        )

        val lightFaces = store.facesForCluster(c1, BuffaloLFaceEngine.ENGINE_ID, includeEmbeddings = false)
        assertEquals(1, lightFaces.size)
        assertEquals(0, lightFaces.first().embedding.size)

        val fullFaces = store.facesForCluster(c1, BuffaloLFaceEngine.ENGINE_ID, includeEmbeddings = true)
        assertEquals(512, fullFaces.first().embedding.size)
    }

    @Test
    fun deletingMediaRecomputesClusterCentroidAndPrunesEmptyClusters() {
        val embA = basisEmbedding(0)
        val embA2 = blendedEmbedding(0, 1, 0.20f)
        val clusterId = store.addFace("content://media/del_1", 0, embA, maxDistance = 0.60f, bounds = RectF(0f, 0f, 50f, 50f))
        val clusterId2 = store.addFace("content://media/del_2", 0, embA2, maxDistance = 0.60f, bounds = RectF(0f, 0f, 50f, 50f))
        assertEquals(clusterId, clusterId2)

        store.deleteMediaCompletely(listOf("content://media/del_2"))

        // Cluster must now have face_count == 1 and centroid equal to embA (not the stale mean of embA + embA2).
        var centroid: FloatArray? = null
        var faceCount = -1
        store.readableDatabase.rawQuery(
            "SELECT centroid, face_count FROM clusters WHERE id=?",
            arrayOf(clusterId)
        ).use { c ->
            if (c.moveToFirst()) {
                centroid = store.bytesToFloats(c.getBlob(0))
                faceCount = c.getInt(1)
            }
        }
        assertEquals(1, faceCount)
        assertNotNull(centroid)
        assertTrue(
            "Centroid should match remaining face after deletion",
            store.cosineDistance(centroid!!, embA) < 1e-4f
        )

        // Deleting the last photo must remove both the empty cluster and unnamed auto-person.
        store.deleteMediaCompletely(listOf("content://media/del_1"))
        assertEquals(0, store.clusterCount(BuffaloLFaceEngine.ENGINE_ID))
        assertEquals(0, store.personCount(includeHidden = true, engineId = BuffaloLFaceEngine.ENGINE_ID))
    }

    @Test
    fun sameModelForcedRescanReplacesEmbeddingAndRecomputesCentroidWithoutDoubleCounting() {
        val prov = EmbeddingProvenance.BUFFALO_L
        val oldEmb = basisEmbedding(10)
        val newEmb = basisEmbedding(11)

        val clusterId = store.addFace(
            mediaUri = "content://media/rescan_1",
            faceIndex = 0,
            rawEmbedding = oldEmb,
            bounds = RectF(10f, 10f, 60f, 60f),
            provenance = prov
        )

        // Forced rescan with the same model version must update embedding, bounds, and centroid cleanly.
        val updatedClusterId = store.addFace(
            mediaUri = "content://media/rescan_1",
            faceIndex = 0,
            rawEmbedding = newEmb,
            bounds = RectF(15f, 15f, 75f, 75f),
            provenance = prov,
            replaceExisting = true
        )
        assertEquals(clusterId, updatedClusterId)

        val stored = store.facesForCluster(clusterId, prov.engineId).first()
        assertEquals(RectF(15f, 15f, 75f, 75f), RectF(stored.boxLeft, stored.boxTop, stored.boxRight, stored.boxBottom))
        assertTrue(store.cosineDistance(stored.embedding, newEmb) < 1e-4f)

        var centroid: FloatArray? = null
        var faceCount = -1
        store.readableDatabase.rawQuery(
            "SELECT centroid, face_count FROM clusters WHERE id=?",
            arrayOf(clusterId)
        ).use { c ->
            if (c.moveToFirst()) {
                centroid = store.bytesToFloats(c.getBlob(0))
                faceCount = c.getInt(1)
            }
        }
        assertEquals("Rescan replacement must not double-count face_count", 1, faceCount)
        assertTrue(
            "Cluster centroid must reflect the updated embedding",
            store.cosineDistance(centroid!!, newEmb) < 1e-4f
        )
    }

    @Test
    fun reviewQueueRegeneratesWithValidRemappedPersonIdsAcrossBothEngines() {
        // Ente engine: unnamed cluster + borderline face -> ID-preservation remaps personId -> suggestion must remain joinable.
        val enteProv = EnteFaceConstants.PROVENANCE
        val embBase = FloatArray(512).apply { this[0] = 1.0f }
        // Cosine distance = 1 - 0.58 = 0.42 (borderline for threshold 0.40)
        val embBorderline = FloatArray(512).apply {
            this[0] = 0.58f
            this[1] = sqrt(1f - 0.58f * 0.58f)
        }
        store.addRawFaceObservation("content://media/ente_1", 0, embBase, RectF(0f, 0f, 80f, 80f), 0.95f, 0.95f, enteProv)
        store.addRawFaceObservation("content://media/ente_2", 0, embBorderline, RectF(0f, 0f, 80f, 80f), 0.95f, 0.95f, enteProv)

        EnteFaceClusteringStrategy.reclusterChronologically(store, maxDistance = 0.40f)
        val firstPassPersonId = store.facesForMedia("content://media/ente_1", EnteFaceConstants.ENGINE_ID).first().personId!!

        // Second recluster preserves firstPassPersonId on the unnamed cluster; suggestion must point to firstPassPersonId, not a dead temp UUID.
        EnteFaceClusteringStrategy.reclusterChronologically(store, maxDistance = 0.40f)
        val enteSuggestions = store.getPendingSuggestions(EnteFaceConstants.ENGINE_ID)
        assertTrue("Ente review suggestion should survive ID-preservation remapping", enteSuggestions.isNotEmpty())
        assertEquals(firstPassPersonId, enteSuggestions.first().suggestedPersonId)

        // Buffalo-L engine: reclusterAllSafely also regenerates review suggestions cleanly.
        val bufProv = EmbeddingProvenance.BUFFALO_L
        store.addFace("content://media/buf_1", 0, embBase, maxDistance = 0.40f, bounds = RectF(0f, 0f, 80f, 80f), provenance = bufProv)
        store.addFace("content://media/buf_2", 0, embBorderline, maxDistance = 0.40f, bounds = RectF(0f, 0f, 80f, 80f), provenance = bufProv)
        store.reclusterAllSafely(maxDistance = 0.40f, engineId = bufProv.engineId, modelVersion = bufProv.modelVersion)
        val bufSuggestions = store.getPendingSuggestions(bufProv.engineId)
        assertTrue("Buffalo-L reclusterAllSafely should regenerate borderline review suggestions", bufSuggestions.isNotEmpty())
        assertNotEquals(
            store.facesForMedia("content://media/buf_2", bufProv.engineId).first().personId,
            bufSuggestions.first().suggestedPersonId
        )
    }

    @Test
    fun pivotIndexedDuplicateSearchMatchesExactPairsAndRespectsDismissal() {
        // Create 40 distinct people (> 32 threshold so pivot-indexed metric search executes)
        // plus 2 near-duplicate pairs.
        for (i in 0 until 40) {
            store.addFace("content://media/dup_base_$i", 0, basisEmbedding(i), maxDistance = 0.20f, bounds = RectF(0f, 0f, 40f, 40f))
        }
        val dupEmb1 = blendedEmbedding(0, 50, 0.25f) // close to person 0
        val dupEmb2 = blendedEmbedding(5, 51, 0.30f) // close to person 5
        store.addFace("content://media/dup_match_1", 0, dupEmb1, maxDistance = 0.01f, bounds = RectF(0f, 0f, 40f, 40f))
        store.addFace("content://media/dup_match_2", 0, dupEmb2, maxDistance = 0.01f, bounds = RectF(0f, 0f, 40f, 40f))

        val p0 = store.facesForMedia("content://media/dup_base_0").first().personId!!
        val pDup1 = store.facesForMedia("content://media/dup_match_1").first().personId!!
        val p5 = store.facesForMedia("content://media/dup_base_5").first().personId!!
        val pDup2 = store.facesForMedia("content://media/dup_match_2").first().personId!!

        val suggestions = store.findDuplicatePersonSuggestions(
            engineId = BuffaloLFaceEngine.ENGINE_ID,
            maxCosineDistance = 0.36f,
            limit = 10
        )
        val pairSet = suggestions.map { setOf(it.personAId, it.personBId) }.toSet()
        assertTrue("Expected duplicate pair (p0, pDup1)", setOf(p0, pDup1) in pairSet)
        assertTrue("Expected duplicate pair (p5, pDup2)", setOf(p5, pDup2) in pairSet)

        // Dismiss one pair and ensure cache invalidates and dismissed pair is excluded.
        store.dismissMergeSuggestion(p0, pDup1, BuffaloLFaceEngine.ENGINE_ID)
        val afterDismiss = store.findDuplicatePersonSuggestions(
            engineId = BuffaloLFaceEngine.ENGINE_ID,
            maxCosineDistance = 0.36f,
            limit = 10
        )
        val pairSetAfter = afterDismiss.map { setOf(it.personAId, it.personBId) }.toSet()
        assertFalse("Dismissed pair must not reappear", setOf(p0, pDup1) in pairSetAfter)
        assertTrue("Undismissed pair must remain", setOf(p5, pDup2) in pairSetAfter)
    }
}

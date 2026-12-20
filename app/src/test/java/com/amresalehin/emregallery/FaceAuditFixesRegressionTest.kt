package com.amresalehin.emregallery

import android.content.Context
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.backup.BackupUriRemapper
import com.amresalehin.emregallery.data.FaceThumbnailFetcher
import com.amresalehin.emregallery.data.FaceThumbnailRequest
import com.amresalehin.emregallery.data.calculateFaceCropRectPx
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceQualityMetrics
import com.amresalehin.emregallery.face.FaceVectorMath
import com.amresalehin.emregallery.face.PersonMediaIndex
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.face.RecognitionContextScorer
import com.amresalehin.emregallery.ui.peopleInitialKey
import com.amresalehin.emregallery.ui.resolveVisiblePeopleSummaries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FaceAuditFixesRegressionTest {

    @Test
    fun faceVectorMath_handlesNaNAndInfiniteValuesSafely() {
        val nanVec = floatArrayOf(Float.NaN, 1f, 0f)
        val normNan = FaceVectorMath.normalize(nanVec)
        assertTrue(normNan.all { it == 0f })

        val infVec = floatArrayOf(Float.POSITIVE_INFINITY, 1f, 0f)
        val normInf = FaceVectorMath.normalize(infVec)
        assertTrue(normInf.all { it == 0f })

        val dist = FaceVectorMath.cosineDistance(nanVec, floatArrayOf(1f, 0f, 0f))
        assertTrue(dist.isInfinite() && dist > 0f)

        // Trailing corrupt bytes must not silently shift floats
        assertEquals(0, FaceVectorMath.bytesToFloats(ByteArray(5)).size)
    }

    @Test
    fun faceQualityMetrics_andContextScorer_resistNaNInputs() {
        val metrics = FaceQualityMetrics.compute(
            boundsWidth = Float.NaN,
            boundsHeight = 100f,
            imageWidth = 1000,
            imageHeight = 1000,
            confidence = Float.NaN,
            landmarks = FloatArray(10) { Float.NaN },
            laplacianVariance = Float.NaN
        )
        assertTrue(metrics.overallQuality.isFinite())
        assertTrue(metrics.overallQuality in 0.0f..1.0f)

        val eval = RecognitionContextScorer.evaluate(
            rawEmbeddingDistance = Float.NaN,
            maxDistance = 0.45f,
            observationContext = null,
            candidateContext = null
        )
        assertEquals("invalid_distance", eval.reason)
        assertTrue(eval.adjustedDistance.isInfinite())
    }

    @Test
    fun backupUriRemapper_rewritesTwoPartAndPetFaceIds() {
        val uriMap = mapOf("content://old/1" to "content://new/99")
        assertEquals(
            "content://new/99#2",
            BackupUriRemapper.rewriteFaceId("content://old/1#2", uriMap)
        )
        assertEquals(
            "buffalo_l#pet#content://new/99#0",
            BackupUriRemapper.rewriteFaceId("buffalo_l#pet#content://old/1#0", uriMap)
        )
        assertEquals(
            "buffalo_l#content://new/99#1",
            BackupUriRemapper.rewriteFaceId("buffalo_l#content://old/1#1", uriMap)
        )
    }

    @Test
    fun faceThumbnailFetcher_handlesNaNExpansionAndBoundsInCacheKey() {
        val rect = calculateFaceCropRectPx(
            imageWidth = 1000,
            imageHeight = 800,
            faceLeft = 100f,
            faceTop = 100f,
            faceRight = 220f,
            faceBottom = 220f,
            expansion = Float.NaN,
            square = true
        )
        assertNotNull(rect)
        assertTrue(rect!!.width > 120)

        val reqInvalid = FaceThumbnailRequest("content://media/1", 0, boundsLeft = Float.NaN, boundsTop = 0f, boundsRight = 50f, boundsBottom = 50f)
        assertNull(reqInvalid.boundsRect)

        val keyA = FaceThumbnailFetcher.buildCacheKey("content://media/1", 0, bounds = RectF(10f, 10f, 110f, 110f))
        val keyB = FaceThumbnailFetcher.buildCacheKey("content://media/1", 0, bounds = RectF(20f, 10f, 120f, 110f))
        assertNotEquals(keyA, keyB)
    }

    @Test
    fun peopleSortingAndGrouping_foldsDiacriticsAndHandlesEmptyReadyCatalog() {
        val emile = PersonSummary(
            id = "p1",
            displayName = "Émile",
            faceCount = 3,
            sampleUri = "content://media/1",
            isNamed = true
        )
        assertEquals("E", peopleInitialKey(emile))

        val unnamed = PersonSummary(
            id = "p2",
            displayName = "",
            faceCount = 2,
            sampleUri = "content://media/2",
            isNamed = false
        )
        val index = mapOf("p2" to PersonMediaIndex(faceCount = 2, mediaUris = setOf("content://media/2")))
        val visible = resolveVisiblePeopleSummaries(
            allPeople = listOf(unnamed),
            personMediaIndex = index,
            availableUris = emptySet(),
            isMediaCatalogReady = true,
            hasLoadedMediaIndex = true
        )
        assertTrue(visible.isEmpty())
    }

    @Test
    fun splitCluster_missingClusterDoesNotCreateOrphanPerson() {
        val context: Context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("face_index.db")
        val store = FaceClusterStore(context)
        try {
            val result = store.splitCluster("non-existent-cluster-id", "Orphan")
            assertEquals("", result)
            assertEquals(0, store.personCount(includeHidden = true, engineId = BuffaloLFaceEngine.ENGINE_ID))
        } finally {
            store.close()
        }
    }
}

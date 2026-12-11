package com.amresalehin.emregallery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.FaceClusterStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FaceManagementStoreTest {

    private lateinit var context: Context
    private lateinit var store: FaceClusterStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("face_index.db")
        store = FaceClusterStore(context)
    }

    private fun embedding(seed: Int, dim: Int = 512): FloatArray {
        val arr = FloatArray(dim)
        val start = (seed * 32) % dim
        for (i in start until (start + 32).coerceAtMost(dim)) {
            arr[i] = 1.0f
        }
        return store.normalize(arr)
    }

    private fun addFaceAndPersonId(uri: String, seed: Int): String {
        store.addFace(uri, 0, embedding(seed))
        return store.facesForMedia(uri, BuffaloLFaceEngine.ENGINE_ID).first().personId!!
    }

    @Test
    fun unknownFacesReturnsUnassignedAndUnnamedExcludingHidden() {
        val pNamed = addFaceAndPersonId("content://media/1", 1)
        store.renamePerson(pNamed, "Alice")

        addFaceAndPersonId("content://media/2", 2)
        val pHidden = addFaceAndPersonId("content://media/3", 3)
        store.setPersonHidden(pHidden, true)

        val unknown = store.getUnknownFaces(BuffaloLFaceEngine.ENGINE_ID)
        assertEquals(listOf("content://media/2"), unknown.map { it.mediaUri })
    }

    @Test
    fun manualFaceAssignmentAndBulkReassignmentMoveFacesCleanly() {
        val pAlice = addFaceAndPersonId("content://media/1", 1)
        store.renamePerson(pAlice, "Alice")

        addFaceAndPersonId("content://media/2", 2)
        addFaceAndPersonId("content://media/3", 3)

        val moved = store.assignFacesToPerson(
            faces = listOf("content://media/2" to 0, "content://media/3" to 0),
            targetPersonId = pAlice,
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )
        assertEquals(2, moved)

        val aliceFaces = store.facesForCluster(pAlice, BuffaloLFaceEngine.ENGINE_ID)
        assertEquals(3, aliceFaces.size)
        assertTrue(store.getUnknownFaces(BuffaloLFaceEngine.ENGINE_ID).isEmpty())
    }

    @Test
    fun splitFacesIntoNewPersonCreatesNamedGroupAndUpdatesOldPerson() {
        val pAlice = addFaceAndPersonId("content://media/1", 1)
        store.renamePerson(pAlice, "Alice")
        addFaceAndPersonId("content://media/2", 2)
        store.assignFaceToPerson("content://media/2", 0, pAlice, BuffaloLFaceEngine.ENGINE_ID)

        val newPersonId = store.splitFacesIntoNewPerson(
            faces = listOf("content://media/2" to 0),
            newPersonName = "Bob",
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )
        assertNotNull(newPersonId)
        assertEquals("Bob", store.getPersonName(newPersonId!!))
        assertEquals(1, store.facesForCluster(newPersonId, BuffaloLFaceEngine.ENGINE_ID).size)
        assertEquals(1, store.facesForCluster(pAlice, BuffaloLFaceEngine.ENGINE_ID).size)
    }

    @Test
    fun mergeMultiplePeopleCombinesAllSelectedDuplicatesIntoTarget() {
        val p1 = addFaceAndPersonId("content://media/1", 1)
        val p2 = addFaceAndPersonId("content://media/2", 2)
        val p3 = addFaceAndPersonId("content://media/3", 3)
        store.renamePerson(p1, "Alice")

        val merged = store.mergeMultiplePeople(listOf(p2, p3), p1)
        assertEquals(2, merged)
        assertEquals(3, store.facesForCluster(p1, BuffaloLFaceEngine.ENGINE_ID).size)
    }

    @Test
    fun dismissFacesRemovesFalseDetectionsAndCleansEmptyGroups() {
        addFaceAndPersonId("content://media/false1", 1)
        addFaceAndPersonId("content://media/false2", 2)
        addFaceAndPersonId("content://media/keep", 3)

        val dismissed = store.dismissFaces(
            faces = listOf("content://media/false1" to 0, "content://media/false2" to 0),
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )
        assertEquals(2, dismissed)

        val remaining = store.getUnknownFaces(BuffaloLFaceEngine.ENGINE_ID)
        assertEquals(listOf("content://media/keep"), remaining.map { it.mediaUri })
    }

    @Test
    fun updateFaceBoundingBoxPersistsCorrectedCoordinates() {
        addFaceAndPersonId("content://media/box", 1)

        val updated = store.updateFaceBoundingBox(
            mediaUri = "content://media/box",
            faceIndex = 0,
            left = 40f,
            top = 60f,
            right = 240f,
            bottom = 280f,
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )
        assertTrue(updated)

        val face = store.facesForMedia("content://media/box", BuffaloLFaceEngine.ENGINE_ID).first()
        assertEquals(40f, face.boxLeft, 0.01f)
        assertEquals(60f, face.boxTop, 0.01f)
        assertEquals(240f, face.boxRight, 0.01f)
        assertEquals(280f, face.boxBottom, 0.01f)
    }

    @Test
    fun getNamedPersonCentroidsReturnsOnlyNamedVisiblePeople() {
        val pAlice = addFaceAndPersonId("content://media/1", 1)
        store.renamePerson(pAlice, "Alice")

        val pHidden = addFaceAndPersonId("content://media/2", 2)
        store.renamePerson(pHidden, "HiddenPerson")
        store.setPersonHidden(pHidden, true)

        addFaceAndPersonId("content://media/3", 3) // Unnamed

        val prototypes = store.getNamedPersonCentroids(BuffaloLFaceEngine.ENGINE_ID)
        assertEquals(1, prototypes.size)
        assertEquals(pAlice, prototypes.first().personId)
        assertEquals("Alice", prototypes.first().displayName)
        assertTrue(prototypes.first().centroids.isNotEmpty())
    }
}

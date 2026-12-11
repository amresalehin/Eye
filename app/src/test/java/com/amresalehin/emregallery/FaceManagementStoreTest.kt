package com.amresalehin.emregallery

import android.content.Context
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.FaceClusterStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        store.addFace(uri, 0, embedding(seed), bounds = RectF(10f, 10f, 110f, 110f))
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

    @Test
    fun dismissFacesWithSnapshotTracksDismissedBoxAndSupportsUndoRestore() {
        store.addFace(
            mediaUri = "content://media/dismiss_me",
            faceIndex = 0,
            rawEmbedding = embedding(1),
            bounds = RectF(100f, 100f, 220f, 220f)
        )
        val snapshot = store.dismissFacesWithSnapshot(
            faces = listOf("content://media/dismiss_me" to 0),
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )
        assertEquals(1, snapshot.size)
        assertTrue(store.facesForMedia("content://media/dismiss_me", BuffaloLFaceEngine.ENGINE_ID).isEmpty())
        assertTrue(
            store.isFaceBoxDismissed(
                mediaUri = "content://media/dismiss_me",
                bounds = RectF(104f, 102f, 218f, 222f),
                engineId = BuffaloLFaceEngine.ENGINE_ID
            )
        )

        val restored = store.restoreDismissedFaces(snapshot, engineId = BuffaloLFaceEngine.ENGINE_ID)
        assertEquals(1, restored)
        assertEquals(1, store.facesForMedia("content://media/dismiss_me", BuffaloLFaceEngine.ENGINE_ID).size)
        assertFalse(
            store.isFaceBoxDismissed(
                mediaUri = "content://media/dismiss_me",
                bounds = RectF(100f, 100f, 220f, 220f),
                engineId = BuffaloLFaceEngine.ENGINE_ID
            )
        )
    }

    @Test
    fun mergePeopleWithUndoSnapshotRestoresMergedPersonCleanly() {
        val p1 = addFaceAndPersonId("content://media/m1", 1)
        val p2 = addFaceAndPersonId("content://media/m2", 2)
        store.renamePerson(p1, "Alice")
        store.renamePerson(p2, "Alice Duplicate")

        val snapshot = store.mergePeopleWithUndoSnapshot(listOf(p2), p1)
        assertNotNull(snapshot)
        assertEquals(2, store.facesForCluster(p1, BuffaloLFaceEngine.ENGINE_ID).size)

        val undone = store.undoMerge(snapshot!!)
        assertTrue(undone)
        assertEquals(1, store.facesForCluster(p1, BuffaloLFaceEngine.ENGINE_ID).size)
        assertEquals(1, store.facesForCluster(p2, BuffaloLFaceEngine.ENGINE_ID).size)
        assertEquals("Alice Duplicate", store.getPersonName(p2))
    }

    @Test
    fun addManualFaceTagCreatesFaceAndAssignsPerson() {
        val (faceIndex, personId) = store.addManualFaceTag(
            mediaUri = "content://media/manual1",
            left = 20f,
            top = 30f,
            right = 180f,
            bottom = 200f,
            newPersonName = "Manual Person",
            rawEmbedding = embedding(7),
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )
        assertTrue(faceIndex >= 0)
        assertEquals("Manual Person", store.getPersonName(personId))
        val faces = store.facesForMedia("content://media/manual1", BuffaloLFaceEngine.ENGINE_ID)
        assertEquals(1, faces.size)
        assertEquals(20f, faces.first().boxLeft, 0.01f)
    }

    @Test
    fun personProfileFlagsPinMePetShowLessAndCoverFacePersist() {
        val p1 = addFaceAndPersonId("content://media/prof1", 1)
        val p2 = addFaceAndPersonId("content://media/prof2", 2)
        store.renamePerson(p1, "Aarav")
        store.renamePerson(p2, "Milo")

        store.setPersonPinned(p2, true)
        store.setPersonIsMe(p1, true)
        store.setPersonIsPet(p2, true)
        store.setPersonShowLess(p1, true)
        store.updatePersonProfile(
            personId = p1,
            relationship = "Brother",
            aliases = "Aru, Avi",
            birthday = "1998-05-12"
        )
        store.setPersonCoverFace(p1, "content://media/prof1", 0)

        val summaries = store.personSummaries(engineId = BuffaloLFaceEngine.ENGINE_ID)
        assertEquals(p2, summaries.first().id) // Pinned person sorts first
        val milo = summaries.first { it.id == p2 }
        val aarav = summaries.first { it.id == p1 }
        assertTrue(milo.isPinned)
        assertTrue(milo.isPet)
        assertTrue(aarav.isMe)
        assertTrue(aarav.showLess)
        assertEquals("Brother", aarav.relationship)
        assertEquals("Aru, Avi", aarav.aliases)
        assertEquals("1998-05-12", aarav.birthday)
    }

    @Test
    fun findDuplicatePersonSuggestionsDetectsSimilarPeopleAndRespectsDismissal() {
        val embA = embedding(4)
        val embB = embA.copyOf().also { it[0] = (it[0] + 0.05f) }
        val p1 = addFaceAndPersonId("content://media/dup1", 4)
        store.renamePerson(p1, "Sam")
        val p2 = store.splitFacesIntoNewPerson(
            faces = listOf(
                run {
                    store.addFace("content://media/dup2", 0, store.normalize(embB), bounds = RectF(10f, 10f, 110f, 110f))
                    "content://media/dup2" to 0
                }
            ),
            newPersonName = "Sammy",
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )!!

        val suggestions = store.findDuplicatePersonSuggestions(
            engineId = BuffaloLFaceEngine.ENGINE_ID,
            maxCosineDistance = 0.5f
        )
        assertTrue(suggestions.any {
            (it.personAId == p1 && it.personBId == p2) || (it.personAId == p2 && it.personBId == p1)
        })

        store.dismissMergeSuggestion(p1, p2)
        val afterDismiss = store.findDuplicatePersonSuggestions(
            engineId = BuffaloLFaceEngine.ENGINE_ID,
            maxCosineDistance = 0.5f
        )
        assertFalse(afterDismiss.any {
            (it.personAId == p1 && it.personBId == p2) || (it.personAId == p2 && it.personBId == p1)
        })
    }
}

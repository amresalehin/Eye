package com.amresalehin.emregallery

import android.content.ContentValues
import android.content.Context
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceStoreEvents
import org.junit.After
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
class FaceEditMergeStabilityTest {

    private lateinit var context: Context
    private lateinit var store: FaceClusterStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("face_index.db")
        store = FaceClusterStore(context)
    }

    @After
    fun tearDown() {
        runCatching { store.close() }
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
    fun scheduledNotificationsBumpVersionSynchronouslyToPreventDoubleReload() {
        val v0 = FaceStoreEvents.currentVersion()
        FaceStoreEvents.scheduleNotifyAllUpdated()
        val v1 = FaceStoreEvents.currentVersion()
        assertTrue("scheduleNotifyAllUpdated must bump version synchronously", v1 > v0)

        FaceStoreEvents.scheduleNotifyPeopleMetadataUpdated()
        val v2 = FaceStoreEvents.currentVersion()
        assertTrue("scheduleNotifyPeopleMetadataUpdated must bump version synchronously", v2 > v1)
    }

    @Test
    fun qualityCoverIndexExistsOnFacesTable() {
        val hasIndex = store.readableDatabase.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='index' AND name='idx_faces_engine_person_quality'",
            null
        ).use { it.moveToFirst() }
        assertTrue("idx_faces_engine_person_quality should exist", hasIndex)
    }

    @Test
    fun ensurePersonCoversDoesNotLoopOnNullFaceIdsOrAlreadySetCovers() {
        val p1 = addFaceAndPersonId("content://media/cover1", 1)
        val firstRun = store.dbHelpers.ensurePersonCovers(BuffaloLFaceEngine.ENGINE_ID)
        // Second run at same version must be a no-op (0 rows updated).
        val secondRun = store.dbHelpers.ensurePersonCovers(BuffaloLFaceEngine.ENGINE_ID)
        assertEquals(0, secondRun)
        assertTrue(firstRun >= 0)

        // Force a face to have NULL face_id and clear cover_face_id: ensurePersonCovers must not loop.
        val db = store.writableDatabase
        db.execSQL("UPDATE faces SET face_id = NULL WHERE person_id = ?", arrayOf(p1))
        db.execSQL("UPDATE people SET cover_face_id = NULL WHERE id = ?", arrayOf(p1))
        store.clearPeopleMemoryCache()
        FaceStoreEvents.notifyPeopleUpdated()

        val updatedOnNullFaceId = store.dbHelpers.ensurePersonCovers(BuffaloLFaceEngine.ENGINE_ID)
        assertEquals(0, updatedOnNullFaceId)
    }

    @Test
    fun mergeWithUndoAndUndoCorrectionByIdWorkCleanlyWithoutNestedTxIssues() {
        val pAlice = addFaceAndPersonId("content://media/m1", 1)
        val pBob = addFaceAndPersonId("content://media/m2", 2)
        store.renamePerson(pAlice, "Alice")
        store.renamePerson(pBob, "Bob")

        val snap = store.mergePeopleWithUndoSnapshot(
            sourcePersonIds = listOf(pBob),
            targetPersonId = pAlice,
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )
        assertNotNull(snap)
        assertNotNull(snap!!.correctionHistoryId)
        assertEquals(2, store.facesForCluster(pAlice, BuffaloLFaceEngine.ENGINE_ID).size)

        val history = store.getCorrectionHistory(BuffaloLFaceEngine.ENGINE_ID)
        assertTrue(history.any { it.id == snap.correctionHistoryId })

        val undone = store.undoCorrectionById(snap.correctionHistoryId!!)
        assertTrue(undone)
        assertEquals(1, store.facesForCluster(pAlice, BuffaloLFaceEngine.ENGINE_ID).size)
        assertEquals(1, store.facesForCluster(pBob, BuffaloLFaceEngine.ENGINE_ID).size)
        assertEquals("Bob", store.getPersonName(pBob))
    }

    @Test
    fun bulkRemoveFacesFromPersonRunsInSingleTransactionAndPreservesIntegrity() {
        val pAlice = addFaceAndPersonId("content://media/r1", 1)
        store.renamePerson(pAlice, "Alice")
        addFaceAndPersonId("content://media/r2", 2)
        addFaceAndPersonId("content://media/r3", 3)
        store.assignFacesToPerson(
            faces = listOf("content://media/r2" to 0, "content://media/r3" to 0),
            targetPersonId = pAlice,
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )
        assertEquals(3, store.facesForCluster(pAlice, BuffaloLFaceEngine.ENGINE_ID).size)

        val removed = store.removeFacesFromPerson(
            faces = listOf("content://media/r2" to 0, "content://media/r3" to 0),
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )
        assertEquals(2, removed)
        assertEquals(1, store.facesForCluster(pAlice, BuffaloLFaceEngine.ENGINE_ID).size)
        assertEquals(3, store.personSummaries(engineId = BuffaloLFaceEngine.ENGINE_ID).size)
    }

    @Test
    fun savePersonProfileUpdatesAllFieldsAtomically() {
        val pAlice = addFaceAndPersonId("content://media/p1", 1)
        val versionBefore = FaceStoreEvents.currentVersion()
        store.savePersonProfile(
            personId = pAlice,
            engineId = BuffaloLFaceEngine.ENGINE_ID,
            name = "Alice",
            relationship = "Sister",
            aliases = "Ali",
            birthday = "1995-04-12",
            isPinned = true,
            isMe = true,
            isPet = false,
            showLess = true,
            allowRecognition = false,
            allowMemories = false,
            allowSearch = true
        )
        val versionAfter = FaceStoreEvents.currentVersion()
        // Exactly 1 version bump for the entire profile save (not 7).
        assertEquals(versionBefore + 1, versionAfter)

        val summary = store.personSummaries(engineId = BuffaloLFaceEngine.ENGINE_ID)
            .first { it.id == pAlice }
        assertEquals("Alice", summary.displayName)
        assertEquals("Sister", summary.relationship)
        assertEquals("Ali", summary.aliases)
        assertEquals("1995-04-12", summary.birthday)
        assertTrue(summary.isPinned)
        assertTrue(summary.isMe)
        assertFalse(summary.isPet)
        assertTrue(summary.showLess)

        val privacy = store.getPersonPrivacy(pAlice)
        assertFalse(privacy.allowRecognition)
        assertFalse(privacy.allowMemories)
        assertTrue(privacy.allowSearch)
    }

    @Test
    fun manualDismissRestoreAndAddKeepGroupingStateSynchronized() {
        val pAlice = addFaceAndPersonId("content://media/g1", 1)
        addFaceAndPersonId("content://media/g2", 2)
        store.markGroupingCompleted(
            engineId = BuffaloLFaceEngine.ENGINE_ID,
            modelVersion = BuffaloLFaceEngine.MODEL_VERSION,
            strategyVersion = 1,
            groupedPeople = 2
        )
        assertFalse(
            store.isGroupingRequired(
                BuffaloLFaceEngine.ENGINE_ID,
                BuffaloLFaceEngine.MODEL_VERSION,
                1
            )
        )

        // Dismiss a face -> grouping_state.face_count should stay in sync.
        val (dismissed, historyId) = store.dismissFacesWithHistoryId(
            faces = listOf("content://media/g2" to 0),
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )
        assertEquals(1, dismissed.size)
        assertNotNull(historyId)
        assertFalse(
            "Dismissing a face must not trigger full reclustering",
            store.isGroupingRequired(
                BuffaloLFaceEngine.ENGINE_ID,
                BuffaloLFaceEngine.MODEL_VERSION,
                1
            )
        )

        // Undo dismiss -> still in sync.
        assertTrue(store.undoCorrectionById(historyId!!))
        assertFalse(
            "Restoring a dismissed face must not trigger full reclustering",
            store.isGroupingRequired(
                BuffaloLFaceEngine.ENGINE_ID,
                BuffaloLFaceEngine.MODEL_VERSION,
                1
            )
        )

        // Add manual face tag -> still in sync.
        store.addManualFaceTag(
            mediaUri = "content://media/g3",
            left = 20f,
            top = 20f,
            right = 100f,
            bottom = 100f,
            targetPersonId = pAlice,
            engineId = BuffaloLFaceEngine.ENGINE_ID
        )
        assertFalse(
            "Adding a manual face tag must not trigger full reclustering",
            store.isGroupingRequired(
                BuffaloLFaceEngine.ENGINE_ID,
                BuffaloLFaceEngine.MODEL_VERSION,
                1
            )
        )
    }

    @Test
    fun getCorrectionHistoryHandlesLargePayloadsWithoutCursorOverflow() {
        val db = store.writableDatabase
        val bigPayload = "{\"note\":\"" + "x".repeat(40_000) + "\"}"
        val vals = ContentValues().apply {
            put("id", "hist-big-1")
            put("engine_id", BuffaloLFaceEngine.ENGINE_ID)
            put("action_type", "rename_person")
            put("summary", "Large test entry")
            put("payload_json", bigPayload)
            put("status", "applied")
            put("created_at", System.currentTimeMillis())
        }
        db.insertOrThrow("correction_history", null, vals)

        val entries = store.getCorrectionHistory(BuffaloLFaceEngine.ENGINE_ID)
        assertEquals(1, entries.size)
        assertEquals("Large test entry", entries.first().summary)
    }
}

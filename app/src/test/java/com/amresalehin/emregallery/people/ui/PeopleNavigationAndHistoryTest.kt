package com.amresalehin.emregallery.people.ui

import com.amresalehin.emregallery.people.data.CorrectionActionType
import com.amresalehin.emregallery.people.data.AssignFacesUndoPayload
import com.amresalehin.emregallery.people.data.CorrectionHistoryCodec
import com.amresalehin.emregallery.people.data.CorrectionHistoryEntry
import com.amresalehin.emregallery.people.data.DismissFacesUndoPayload
import com.amresalehin.emregallery.people.data.FaceBoxUndoPayload
import com.amresalehin.emregallery.people.data.PrivacyUndoPayload
import com.amresalehin.emregallery.people.data.RenameUndoPayload
import com.amresalehin.emregallery.people.data.StoredFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PeopleNavigationAndHistoryTest {

    @Test
    fun peopleTabsFollowRequestedOrder() {
        assertEquals(
            listOf("Home", "Hidden", "History"),
            PeopleTab.entries.map { it.label }
        )
    }

    @Test
    fun formatPeopleNavBadgeCapsAtNinetyNinePlus() {
        assertNull(formatPeopleNavBadge(-1))
        assertNull(formatPeopleNavBadge(0))
        assertEquals("1", formatPeopleNavBadge(1))
        assertEquals("99", formatPeopleNavBadge(99))
        assertEquals("99+", formatPeopleNavBadge(100))
    }

    @Test
    fun filterCorrectionHistorySeparatesActiveAndUndone() {
        val active = CorrectionHistoryEntry(
            id = "1",
            engineId = "buffalo_l",
            actionType = CorrectionActionType.MERGE_PEOPLE,
            summary = "Merged two groups",
            status = CorrectionHistoryEntry.STATUS_APPLIED,
            createdAt = 1000L,
            revertedAt = null
        )
        val undone = CorrectionHistoryEntry(
            id = "2",
            engineId = "buffalo_l",
            actionType = CorrectionActionType.RENAME_PERSON,
            summary = "Renamed Alex",
            status = CorrectionHistoryEntry.STATUS_REVERTED,
            createdAt = 2000L,
            revertedAt = 3000L
        )
        val all = listOf(active, undone)

        assertEquals(listOf("1", "2"), filterCorrectionHistory(all, HistoryFilter.ALL).map { it.id })
        assertEquals(listOf("1"), filterCorrectionHistory(all, HistoryFilter.ACTIVE).map { it.id })
        assertEquals(listOf("2"), filterCorrectionHistory(all, HistoryFilter.UNDONE).map { it.id })
    }

    @Test
    fun formatHistoryRelativeTimeFormatsMinutesHoursDays() {
        val now = 1_700_000_000_000L
        assertEquals("Just now", formatHistoryRelativeTime(now - 10_000L, now))
        assertEquals("5m ago", formatHistoryRelativeTime(now - 5 * 60_000L, now))
        assertEquals("3h ago", formatHistoryRelativeTime(now - 3 * 3_600_000L, now))
        assertEquals("2d ago", formatHistoryRelativeTime(now - 2 * 86_400_000L, now))
        assertEquals("", formatHistoryRelativeTime(0L, now))
    }

    @Test
    fun historyActionLabelsCoverAllTypes() {
        assertEquals("Merge", historyActionLabel(CorrectionActionType.MERGE_PEOPLE))
        assertEquals("Rename", historyActionLabel(CorrectionActionType.RENAME_PERSON))
        assertEquals("Assign", historyActionLabel(CorrectionActionType.ASSIGN_FACES))
        assertEquals("Split", historyActionLabel(CorrectionActionType.SPLIT_FACES))
        assertEquals("Dismiss", historyActionLabel(CorrectionActionType.DISMISS_FACES))
        assertEquals("Privacy", historyActionLabel(CorrectionActionType.UPDATE_PRIVACY))
        assertEquals("Face box", historyActionLabel(CorrectionActionType.UPDATE_FACE_BOX))
    }

    @Test
    fun extractVisualBuildsActionPreviewsForHistory() {
        val renameJson = CorrectionHistoryCodec.encodeRenamePayload(
            RenameUndoPayload(personId = "p1", previousName = "", newName = "Alex")
        )
        val renameVisual = CorrectionHistoryCodec.extractVisual(CorrectionActionType.RENAME_PERSON, renameJson)
        assertEquals("p1", renameVisual?.primaryPersonId)
        assertEquals("Unnamed", renameVisual?.previousLabel)
        assertEquals("Alex", renameVisual?.newLabel)

        val sampleFace = StoredFace(
            mediaUri = "content://media/1",
            faceIndex = 0,
            clusterId = "c1",
            embedding = FloatArray(0),
            personId = "p_old",
            boxLeft = 0.1f,
            boxTop = 0.1f,
            boxRight = 0.5f,
            boxBottom = 0.5f
        )
        val assignJson = CorrectionHistoryCodec.encodeAssignFacesPayload(
            AssignFacesUndoPayload(targetPersonId = "p_new", engineId = "buffalo_l", previousFaces = listOf(sampleFace))
        )
        val assignVisual = CorrectionHistoryCodec.extractVisual(CorrectionActionType.ASSIGN_FACES, assignJson)
        assertEquals("p_new", assignVisual?.primaryPersonId)
        assertEquals(1, assignVisual?.faceRefs?.size)
        assertEquals("content://media/1", assignVisual?.faceRefs?.first()?.mediaUri)

        val privacyJson = CorrectionHistoryCodec.encodePrivacyPayload(
            PrivacyUndoPayload(
                personId = "p1",
                prevAllowRecognition = true,
                prevAllowMemories = true,
                prevAllowSearch = true,
                newAllowRecognition = false,
                newAllowMemories = true,
                newAllowSearch = false
            )
        )
        val privacyVisual = CorrectionHistoryCodec.extractVisual(CorrectionActionType.UPDATE_PRIVACY, privacyJson)
        assertEquals(listOf("Recognition off", "Search off"), privacyVisual?.detailChips)

        val dismissJson = CorrectionHistoryCodec.encodeDismissFacesPayload(
            DismissFacesUndoPayload(engineId = "buffalo_l", dismissedFaces = listOf(sampleFace))
        )
        val dismissVisual = CorrectionHistoryCodec.extractVisual(CorrectionActionType.DISMISS_FACES, dismissJson)
        assertEquals(1, dismissVisual?.totalFaceCount)

        val boxJson = CorrectionHistoryCodec.encodeFaceBoxPayload(
            FaceBoxUndoPayload("content://media/2", 1, "buffalo_l", 0.2f, 0.2f, 0.6f, 0.6f)
        )
        val boxVisual = CorrectionHistoryCodec.extractVisual(CorrectionActionType.UPDATE_FACE_BOX, boxJson)
        assertEquals("content://media/2", boxVisual?.faceRefs?.single()?.mediaUri)
        assertEquals(1, boxVisual?.faceRefs?.single()?.faceIndex)
    }
}

package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.face.CorrectionActionType
import com.amresalehin.emregallery.face.CorrectionHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PeopleNavigationAndHistoryTest {

    @Test
    fun peopleTabsFollowRequestedOrder() {
        assertEquals(
            listOf("Home", "Review", "Hidden", "History"),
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
}

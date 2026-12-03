package com.amresalehin.emregallery

import com.amresalehin.emregallery.ui.toggleCollapsedGroupLabel
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeGroupCollapseTest {

    @Test
    fun groupsCollapseAndExpandIndependentlyByStableLabel() {
        val todayCollapsed = toggleCollapsedGroupLabel(emptySet(), "Today")
        assertEquals(setOf("Today"), todayCollapsed)

        val bothCollapsed = toggleCollapsedGroupLabel(todayCollapsed, "Yesterday")
        assertEquals(setOf("Today", "Yesterday"), bothCollapsed)

        assertEquals(setOf("Yesterday"), toggleCollapsedGroupLabel(bothCollapsed, "Today"))
    }

    @Test
    fun blankGroupLabelsDoNotCreateCollapsedState() {
        val current = setOf("Today")
        assertEquals(current, toggleCollapsedGroupLabel(current, " "))
    }
}

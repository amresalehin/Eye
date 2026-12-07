package com.amresalehin.emregallery.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Test

class GroupByPreferenceNormalizationTest {

    @Test
    fun missingPreferenceDefaultsToNone() {
        assertEquals("none", normalizeGroupByPreference(null))
    }

    @Test
    fun legacyDateValueMapsToDay() {
        assertEquals("day", normalizeGroupByPreference("date"))
    }

    @Test
    fun currentGroupingOptionsRemainUnchanged() {
        listOf("none", "day", "month", "year", "folder", "initial").forEach { option ->
            assertEquals(option, normalizeGroupByPreference(option))
        }
    }
}

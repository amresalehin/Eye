package com.amresalehin.emregallery.core.catalog

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaRepositoryScanPolicyTest {
    @Test
    fun displayTimestampPrefersDateTakenWhenAvailable() {
        assertEquals(1_700_000_000_123L, mediaDisplayTimestamp(1_700_000_000_123L, 1_800_000_000L))
    }
    @Test
    fun displayTimestampFallsBackToDateAddedWhenDateTakenIsMissing() {
        assertEquals(1_700_000_000_000L, mediaDisplayTimestamp(0L, 1_700_000_000L))
    }
    @Test
    fun negativeDateTakenFallsBackToDateAdded() {
        assertEquals(1_700_000_000_000L, mediaDisplayTimestamp(-1L, 1_700_000_000L))
    }
}

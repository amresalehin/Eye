package com.amresalehin.emregallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNotificationsTest {

    @Test
    fun allNotificationIdRangesAreStrictlyDisjoint() {
        val fixedIds = setOf(
            AppNotifications.INDEXING_NOTIFICATION_ID,
            AppNotifications.BACKUP_NOTIFICATION_ID,
            AppNotifications.VAULT_NOTIFICATION_ID
        )
        assertEquals("Fixed notification IDs must be distinct", 3, fixedIds.size)

        val downloadRange = AppNotifications.DOWNLOAD_NOTIFICATION_ID_BASE until
            (AppNotifications.DOWNLOAD_NOTIFICATION_ID_BASE + AppNotifications.DOWNLOAD_NOTIFICATION_ID_RANGE)
        val modelRange = AppNotifications.MODEL_DOWNLOAD_NOTIFICATION_ID_BASE until
            (AppNotifications.MODEL_DOWNLOAD_NOTIFICATION_ID_BASE + AppNotifications.MODEL_DOWNLOAD_NOTIFICATION_ID_RANGE)

        val sampleKeys = (0 until 5_000).map { "item_$it" } + listOf(
            "",
            "download_106",
            "deep_read_glm",
            "ppocrv5",
            Int.MIN_VALUE.toString(),
            Int.MAX_VALUE.toString()
        )
        for (key in sampleKeys) {
            val dlId = AppNotifications.downloadNotificationId(key)
            val modelId = AppNotifications.modelDownloadNotificationId(key)
            assertTrue("Download ID $dlId out of range", dlId in downloadRange)
            assertTrue("Model ID $modelId out of range", modelId in modelRange)
            assertTrue("Download ID $dlId collides with fixed IDs", dlId !in fixedIds)
            assertTrue("Model ID $modelId collides with fixed IDs", modelId !in fixedIds)
            assertTrue("Download ID $dlId collides with model range", dlId !in modelRange)
            assertTrue("Model ID $modelId collides with download range", modelId !in downloadRange)
        }
    }

    @Test
    fun allChannelsAreDistinctAndNonBlank() {
        val channels = listOf(
            AppNotifications.CHANNEL_INDEXING,
            AppNotifications.CHANNEL_DOWNLOADS,
            AppNotifications.CHANNEL_SYSTEM_TASKS
        )
        assertEquals(channels.size, channels.toSet().size)
        assertTrue(channels.all { it.isNotBlank() })
    }

    @Test
    fun trimTitleCollapsesWhitespaceAndTruncatesCleanly() {
        assertEquals("Short title", AppNotifications.trimTitle("  Short   title  "))
        val longTitle = "A very long media download filename that should be trimmed cleanly"
        val trimmed = AppNotifications.trimTitle(longTitle, maxLen = 20)
        assertTrue(trimmed.length <= 20)
        assertTrue(trimmed.endsWith("…"))
    }

    @Test
    fun formatDownloadDetailStaysCompactAndReadable() {
        assertEquals("Starting…", AppNotifications.formatDownloadDetail(0L, 0L, 0L))
        assertEquals(
            "12.0 MB / 48.0 MB · 2.5 MB/s",
            AppNotifications.formatDownloadDetail(
                bytesRead = 12L * 1024L * 1024L,
                totalBytes = 48L * 1024L * 1024L,
                speedBytesPerSec = (2.5 * 1024 * 1024).toLong()
            )
        )
        assertEquals(
            "512 KB",
            AppNotifications.formatDownloadDetail(
                bytesRead = 512L * 1024L,
                totalBytes = 0L,
                speedBytesPerSec = 0L
            )
        )
    }
}

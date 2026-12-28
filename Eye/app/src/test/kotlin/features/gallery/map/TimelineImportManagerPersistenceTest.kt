package com.amresalehin.emregallery.gallery.map

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class TimelineImportManagerPersistenceTest {

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        TimelineImportManager.resetInMemoryForTest()
        File(context.filesDir, "timeline_session").deleteRecursively()
    }

    @Test
    fun persistsAndRestoresMapOnlyPinsAcrossRestart() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pin = EstimatedPhotoLocation(
            id = "content://media/external/images/media/42",
            latitude = 22.528,
            longitude = 88.365,
            accuracyMeters = 18.0,
            nearestGapSeconds = 45.0,
            confidence = "high",
            source = "rts_interpolated"
        )

        TimelineImportManager.setMapOnlyPins(context, listOf(pin))
        // Wait briefly for IO persistence
        val sessionFile = File(File(context.filesDir, "timeline_session"), "session_state.json")
        val deadline = System.currentTimeMillis() + 3_000L
        while (!sessionFile.isFile && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L)
        }
        assertTrue(sessionFile.isFile)

        // Simulate app update / cold start
        TimelineImportManager.resetInMemoryForTest()
        TimelineImportManager.ensureRestoredBlocking(context)

        val restored = TimelineImportManager.state.value
        assertEquals(1, restored.mapOnlyPins.size)
        assertEquals(pin.id, restored.mapOnlyPins.first().id)
        assertEquals(pin.latitude, restored.mapOnlyPins.first().latitude, 1e-6)
        assertEquals(pin.longitude, restored.mapOnlyPins.first().longitude, 1e-6)
    }

    @Test
    fun recoversRelocatedImportFileWhenAbsolutePathPrefixChanges() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionDir = File(context.filesDir, "timeline_session").apply { mkdirs() }
        val importFile = File(sessionDir, "timeline_import_12345.json").apply {
            writeText("""{"locations":[]}""", Charsets.UTF_8)
        }
        val stateFile = File(sessionDir, "session_state.json")
        stateFile.writeText(
            """{"fileName":"Timeline.json","cachePath":"/old/prefix/timeline_import_12345.json"}""",
            Charsets.UTF_8
        )

        TimelineImportManager.resetInMemoryForTest()
        TimelineImportManager.ensureRestoredBlocking(context)

        val restored = TimelineImportManager.state.value
        assertNotNull(restored.cachePath)
        assertEquals(importFile.absolutePath, restored.cachePath)
    }

    @Test
    fun recoversFromBackupWhenPrimarySessionStateIsCorrupted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionDir = File(context.filesDir, "timeline_session").apply { mkdirs() }
        File(sessionDir, "session_state.json").writeText("{truncated", Charsets.UTF_8)
        File(sessionDir, "session_state.json.bak").writeText(
            """{"fileName":"Timeline.json","mapOnlyPins":[{"id":"uri_1","lat":10.0,"lon":20.0,"acc":5.0,"gap":1.0,"conf":"high","src":"rts_knot"}]}""",
            Charsets.UTF_8
        )

        TimelineImportManager.resetInMemoryForTest()
        TimelineImportManager.ensureRestoredBlocking(context)

        val restored = TimelineImportManager.state.value
        assertEquals("Timeline.json", restored.fileName)
        assertEquals(1, restored.mapOnlyPins.size)
        assertEquals("uri_1", restored.mapOnlyPins.first().id)
    }
}

package com.amresalehin.emregallery.ai.indexing

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emregallery.ai.indexing.service.IndexingTaskSnapshot
import com.amresalehin.emregallery.ai.indexing.service.IndexingNotificationController
import com.amresalehin.emregallery.ai.indexing.service.IndexingStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IndexingServiceRefactorTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(IndexingForegroundService.STATE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        IndexingStateStore.RESUMABLE_TASKS.forEach { task ->
            IndexingStateStore.updateState(context, task = task, running = false, paused = false, error = null)
            IndexingStateStore.clearIdleTaskSnapshot(context, task)
        }
    }

    @Test
    fun stateStore_preservesExistingErrorWhenKeepErrorSentinelUsed() {
        IndexingStateStore.updateState(
            context = context,
            task = IndexingForegroundService.TASK_OCR,
            running = true,
            processed = 5,
            total = 20,
            error = "Model warning"
        )
        IndexingStateStore.updateState(
            context = context,
            task = IndexingForegroundService.TASK_OCR,
            processed = 6
        )

        val snap = IndexingForegroundService.taskStates.value[IndexingForegroundService.TASK_OCR]
        assertEquals(6, snap?.processed)
        assertEquals("Model warning", snap?.error)

        IndexingStateStore.updateState(
            context = context,
            task = IndexingForegroundService.TASK_OCR,
            running = false,
            error = null
        )
        assertNull(IndexingForegroundService.taskStates.value[IndexingForegroundService.TASK_OCR]?.error)
    }

    @Test
    fun stateStore_visualGraphModeFallsBackToRebuildForUnknownMode() {
        IndexingStateStore.saveVisualGraphMode(context, IndexingForegroundService.VISUAL_GRAPH_MODE_ENRICH)
        assertEquals(
            IndexingForegroundService.VISUAL_GRAPH_MODE_ENRICH,
            IndexingForegroundService.getVisualGraphMode(context)
        )

        IndexingStateStore.saveVisualGraphMode(context, "invalid_mode")
        assertEquals(
            IndexingForegroundService.VISUAL_GRAPH_MODE_REBUILD,
            IndexingForegroundService.getVisualGraphMode(context)
        )

        IndexingStateStore.clearVisualGraphMode(context)
        assertEquals(
            IndexingForegroundService.VISUAL_GRAPH_MODE_REBUILD,
            IndexingForegroundService.getVisualGraphMode(context)
        )
    }

    @Test
    fun stateStore_claimDueAutoTasksRespectsCooldownWindow() {
        IndexingStateStore.markAutoTask(context, IndexingForegroundService.TASK_OCR, true)
        val firstClaim = IndexingStateStore.claimDueAutoTasks(context, nowMs = 100_000_000L)
        assertTrue(IndexingForegroundService.TASK_OCR in firstClaim)

        val tooSoon = IndexingStateStore.claimDueAutoTasks(context, nowMs = 100_000_000L + 60_000L)
        assertFalse(IndexingForegroundService.TASK_OCR in tooSoon)

        val afterCooldown = IndexingStateStore.claimDueAutoTasks(context, nowMs = 100_000_000L + 21L * 60L * 1000L)
        assertTrue(IndexingForegroundService.TASK_OCR in afterCooldown)
    }

    @Test
    fun notificationController_formatsTaskDisplayNamesAndStatuses() {
        assertEquals("OCR", IndexingNotificationController.taskDisplayName(IndexingForegroundService.TASK_OCR))
        assertEquals("Faces", IndexingNotificationController.taskDisplayName(IndexingForegroundService.TASK_FACE))
        assertEquals("Graph", IndexingNotificationController.taskDisplayName(IndexingForegroundService.TASK_VISUAL_GRAPH))
        assertEquals("Indexing", IndexingNotificationController.taskDisplayName("unknown"))

        val pausedSnap = IndexingTaskSnapshot(
            task = IndexingForegroundService.TASK_OCR,
            running = true,
            paused = true,
            processed = 3,
            total = 10
        )
        assertEquals("Paused", IndexingNotificationController.formatTaskSnapshotStatus(pausedSnap))

        val runningSnap = IndexingTaskSnapshot(
            task = IndexingForegroundService.TASK_OCR,
            running = true,
            paused = false,
            processed = 4,
            total = 10
        )
        assertEquals("4 / 10", IndexingNotificationController.formatTaskSnapshotStatus(runningSnap))

        val modelStageSnap = IndexingTaskSnapshot(
            task = IndexingForegroundService.TASK_MODEL,
            running = true,
            stage = "verifying"
        )
        assertEquals("Verifying", IndexingNotificationController.formatTaskSnapshotStatus(modelStageSnap))
    }
}

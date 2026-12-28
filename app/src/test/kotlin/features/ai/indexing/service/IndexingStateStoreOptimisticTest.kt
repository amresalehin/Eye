package com.amresalehin.emregallery.ai.indexing.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexingStateStoreOptimisticTest {

    @Test
    fun optimisticRunning_pause_cancel_andRollback_updateTaskStatesImmediately() {
        val taskKey = IndexingForegroundService.TASK_KNOWLEDGE
        val before = IndexingStateStore.taskStates.value[taskKey]
        try {
            val prev = IndexingStateStore.markOptimisticRunning(
                task = taskKey,
                statusText = "Starting…"
            )
            val runningSnap = IndexingStateStore.taskStates.value[taskKey]
            assertTrue(runningSnap != null && runningSnap.running)
            assertFalse(runningSnap!!.paused)
            assertEquals("Starting…", runningSnap.currentItemStatus)
            assertNull(runningSnap.error)

            IndexingStateStore.markOptimisticPaused(taskKey, paused = true)
            assertTrue(IndexingStateStore.taskStates.value[taskKey]?.paused == true)

            IndexingStateStore.markOptimisticPaused(taskKey, paused = false)
            assertFalse(IndexingStateStore.taskStates.value[taskKey]?.paused == true)

            IndexingStateStore.markOptimisticCancelled(taskKey)
            val cancelledSnap = IndexingStateStore.taskStates.value[taskKey]
            assertFalse(cancelledSnap?.running == true)
            assertEquals("Cancelled", cancelledSnap?.error)

            IndexingStateStore.rollbackOptimisticState(taskKey, prev)
            assertEquals(prev, IndexingStateStore.taskStates.value[taskKey])
        } finally {
            IndexingStateStore.rollbackOptimisticState(taskKey, before)
        }
    }

    @Test
    fun optimisticRunning_forFaceAndBookmarks_preservesEngineId() {
        val faceKey = IndexingForegroundService.TASK_FACE
        val bmKey = IndexingForegroundService.TASK_BOOKMARKS
        val prevFace = IndexingStateStore.taskStates.value[faceKey]
        val prevBm = IndexingStateStore.taskStates.value[bmKey]
        try {
            IndexingStateStore.markOptimisticRunning(
                task = faceKey,
                engineId = "yolo_v5",
                statusText = "Starting…"
            )
            IndexingStateStore.markOptimisticRunning(
                task = bmKey,
                statusText = "Starting…"
            )
            val faceSnap = IndexingStateStore.taskStates.value[faceKey]
            val bmSnap = IndexingStateStore.taskStates.value[bmKey]
            assertTrue(faceSnap?.running == true)
            assertEquals("yolo_v5", faceSnap?.engineId)
            assertTrue(bmSnap?.running == true)
        } finally {
            IndexingStateStore.rollbackOptimisticState(faceKey, prevFace)
            IndexingStateStore.rollbackOptimisticState(bmKey, prevBm)
        }
    }
}

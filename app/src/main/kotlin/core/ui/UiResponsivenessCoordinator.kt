package com.amresalehin.emre.core.ui

import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide UI-first scheduler and multi-indexer concurrency coordinator.
 *
 * Guarantees that user scrolling, flinging, and viewer swipes never compete with
 * heavy background indexing (OCR, AI Vision, Face Scan, Map GPS, or speculative
 * thumbnail prewarming), while preventing native VLM/ONNX contention or starvation
 * when multiple indexing pipelines run concurrently.
 */
object UiResponsivenessCoordinator {
    private val activeUiSources = ConcurrentHashMap.newKeySet<String>()
    private val _isUiBusy = MutableStateFlow(false)
    val isUiBusy: StateFlow<Boolean> = _isUiBusy.asStateFlow()

    /**
     * Bounded low-priority dispatcher for background indexers. Parallelism of 4
     * ensures concurrent pipelines (OCR, Face, Semantic, Location, AI, Knowledge)
     * make steady interleaved progress without starving or saturating all CPU cores.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val backgroundIndexingDispatcher = Dispatchers.IO.limitedParallelism(2)

    /**
     * Serializes access to the native llama.cpp VLM bridge across VLM OCR,
     * Local VLM AI Vision, and Knowledge Graph extraction so concurrent pipelines
     * never corrupt or prematurely release shared native state.
     */
    val nativeVlmMutex = Mutex()

    /**
     * Serializes heavy native ML inferences (ONNX/CLIP/Face/OCR/ASR) to 1 at a time
     * so multiple native sessions never stack peak RSS simultaneously and trigger LMK kills.
     */
    val heavyMlSemaphore = Semaphore(permits = 1)

    fun setUiBusy(sourceKey: String, busy: Boolean) {
        if (busy) {
            activeUiSources.add(sourceKey)
        } else {
            activeUiSources.remove(sourceKey)
        }
        val nowBusy = activeUiSources.isNotEmpty()
        if (_isUiBusy.value != nowBusy) {
            _isUiBusy.value = nowBusy
        }
    }

    /**
     * Executes [block] at [Process.THREAD_PRIORITY_BACKGROUND] and restores the previous
     * thread priority when finished, preventing pooled dispatcher threads from competing
     * with the UI/RenderThread during local indexing.
     */
    inline fun <T> withBackgroundPriority(block: () -> T): T {
        val prevPriority = runCatching { Process.getThreadPriority(Process.myTid()) }.getOrNull()
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
        return try {
            block()
        } finally {
            if (prevPriority != null) {
                runCatching { Process.setThreadPriority(prevPriority) }
            }
        }
    }

    suspend fun awaitUiIdle() {
        if (_isUiBusy.value) {
            // Bounded wait prevents permanent indexing stalls if a UI source leaks a busy flag.
            withTimeoutOrNull(1_500L) {
                _isUiBusy.first { !it }
            }
        }
    }
}

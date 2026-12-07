package com.amresalehin.emregallery.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide UI-first scheduler.
 *
 * Guarantees that user scrolling, flinging, and viewer swipes never compete with
 * heavy background indexing (OCR, AI Vision, Face Scan, Map GPS, or speculative
 * thumbnail prewarming). Background tasks yield immediately while the UI is active
 * and resume the moment the gesture settles.
 */
object UiResponsivenessCoordinator {
    private val activeUiSources = ConcurrentHashMap.newKeySet<String>()
    private val _isUiBusy = MutableStateFlow(false)
    val isUiBusy: StateFlow<Boolean> = _isUiBusy.asStateFlow()

    /**
     * Bounded low-priority dispatcher for all background indexers so concurrent
     * OCR, AI Vision, Face Scan, and Map GPS jobs can never saturate all CPU cores
     * or starve the Main thread, RenderThread, or visible Coil thumbnail decoders.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val backgroundIndexingDispatcher = Dispatchers.IO.limitedParallelism(2)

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

    suspend fun awaitUiIdle() {
        if (_isUiBusy.value) {
            _isUiBusy.first { !it }
        }
    }
}

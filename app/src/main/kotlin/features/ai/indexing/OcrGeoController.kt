package com.amresalehin.emregallery.ai.indexing

import android.content.Context
import com.amresalehin.emregallery.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emregallery.ai.ocr.TesseractOcr
import com.amresalehin.emregallery.ai.ocr.OcrIndexingSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope

/**
 * Manages OCR engine/model/language/folder configuration, OCR indexing & cache clearing,
 * and photo geolocation indexing lifecycle.
 */
internal class OcrAndLocationIndexingController(
    private val runtime: IndexingStatusRuntimeState,
    private val scope: CoroutineScope,
    private val onRefreshCounts: () -> Unit,
    private val onRefreshOcrCountsOnly: () -> Unit
) {
    private val context: Context get() = runtime.appContext

    fun setOcrModel(modelId: String) {
        if (runtime.uiState.value.ocr.isRunning) return
        runtime.currentOcrModel = modelId
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
        runtime.uiState.update { it.copy(ocr = it.ocr.copy(model = modelId, error = null)) }
        onRefreshOcrCountsOnly()
    }

    fun setOcrEngine(engineId: String) {
        if (runtime.uiState.value.ocr.isRunning) return
        runtime.currentOcrEngine = engineId
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
        runtime.uiState.update { it.copy(ocr = it.ocr.copy(engine = engineId, error = null)) }
        onRefreshOcrCountsOnly()
    }

    fun setMlKitLanguages(languages: Set<String>) {
        if (runtime.uiState.value.ocr.isRunning) return
        runtime.currentMlKitLanguages = languages
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
        runtime.uiState.update { it.copy(ocr = it.ocr.copy(mlKitLanguages = languages, error = null)) }
        onRefreshOcrCountsOnly()
    }

    fun setPpOcrScriptPacks(packs: Set<String>) {
        if (runtime.uiState.value.ocr.isRunning) return
        runtime.currentPpOcrScriptPacks = packs
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
        runtime.uiState.update { it.copy(ocr = it.ocr.copy(ppOcrScriptPacks = packs, error = null)) }
        onRefreshOcrCountsOnly()
    }

    fun setOcrIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        if (runtime.uiState.value.ocr.isRunning) return
        val effectiveFolders = if (allFolders) emptySet() else folders.mapTo(HashSet()) { OcrIndexingSettings.normalizeFolderPath(it) }
        OcrIndexingSettings.setIndexAllFolders(context, allFolders)
        OcrIndexingSettings.setSelectedFolders(context, effectiveFolders)
        val ocrCandidateMedia = if (OcrIndexingSettings.isVideoOcrEnabled(context)) {
            runtime.currentAllMedia.ifEmpty { runtime.currentPhotos }
        } else {
            runtime.currentPhotos
        }
        val scopedCount = OcrIndexingSettings.filterMediaForOcrIndexing(context, ocrCandidateMedia) { it.relativePath }.size
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
        runtime.uiState.update { state ->
            state.copy(
                ocr = state.ocr.copy(
                    isAllFolders = allFolders,
                    selectedFolders = effectiveFolders,
                    scopedTotalPhotos = scopedCount,
                    error = null
                )
            )
        }
        onRefreshOcrCountsOnly()
    }

    fun toggleOcr() {
        val state = runtime.uiState.value
        if (state.ocr.isRunning) {
            val paused = !state.ocr.isPaused
            runtime.uiState.update { it.copy(ocr = it.ocr.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_OCR) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_OCR)
            return
        }
        val ocrCandidateMedia = if (OcrIndexingSettings.isVideoOcrEnabled(context)) {
            runtime.currentAllMedia.ifEmpty { runtime.currentPhotos }
        } else {
            runtime.currentPhotos
        }
        if (ocrCandidateMedia.isEmpty()) return
        // Avoid main-thread full-library filtering on click when scopedTotalPhotos is already known.
        val scopedOcrTotal = if (state.ocr.scopedTotalPhotos > 0) {
            state.ocr.scopedTotalPhotos
        } else {
            OcrIndexingSettings.filterMediaForOcrIndexing(
                context,
                ocrCandidateMedia
            ) { it.relativePath }.size
        }
        if (state.ocr.processed >= scopedOcrTotal) return

        runtime.ocrStartTimeMillis = System.currentTimeMillis()
        runtime.ocrStartProcessed = state.ocr.processed
        runtime.uiState.update { it.copy(ocr = it.ocr.copy(isRunning = true, isPaused = false, error = null)) }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_OCR] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.startOcr(
            context = context,
            languages = runtime.currentOcrLanguages.toList(),
            rescanAll = false,
            modelId = runtime.currentOcrModel,
            engineId = runtime.currentOcrEngine,
            mlKitLanguages = runtime.currentMlKitLanguages.toList(),
            ppOcrPacks = runtime.currentPpOcrScriptPacks.toList()
        )
    }

    fun stopOcr() {
        runtime.optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_OCR)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_OCR)
        runtime.uiState.update { it.copy(ocr = it.ocr.copy(isRunning = false, isPaused = false)) }
        onRefreshCounts()
    }

    fun clearAndReindexOcr() {
        if (runtime.uiState.value.ocr.isRunning) return
        val ocrCandidateMedia = if (OcrIndexingSettings.isVideoOcrEnabled(context)) {
            runtime.currentAllMedia.ifEmpty { runtime.currentPhotos }
        } else {
            runtime.currentPhotos
        }
        if (ocrCandidateMedia.isEmpty()) return
        runtime.ocrStartTimeMillis = System.currentTimeMillis()
        runtime.ocrStartProcessed = 0
        runtime.uiState.update { it.copy(ocr = it.ocr.copy(isRunning = true, isPaused = false, processed = 0, failedCount = 0, error = null)) }
        IndexingStatusCountsCache.clear(context)
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_OCR] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.startOcr(
            context = context,
            languages = runtime.currentOcrLanguages.toList(),
            rescanAll = true,
            modelId = runtime.currentOcrModel,
            engineId = runtime.currentOcrEngine,
            mlKitLanguages = runtime.currentMlKitLanguages.toList(),
            ppOcrPacks = runtime.currentPpOcrScriptPacks.toList()
        )
    }

    fun clearOcrCache() {
        if (runtime.uiState.value.ocr.isRunning) return
        // Cancel any in-flight full or OCR-only count refresh started before the clear
        // so a stale pre-clear snapshot cannot overwrite the cleared OCR counts.
        runtime.refreshCountsJob?.cancel()
        runtime.ocrCountsJob?.cancel()
        scope.launch {
            withContext(Dispatchers.IO) {
                TesseractOcr.clearCachedResults(context)
                IndexingStatusCountsCache.clear(context)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_OCR)
            }
            runtime.refreshCountsJob?.cancel()
            runtime.uiState.update {
                it.copy(ocr = it.ocr.copy(processed = 0, cachedCount = 0, failedCount = 0, error = null))
            }
            onRefreshOcrCountsOnly()
        }
    }

    fun toggleLocationIndexing() {
        val state = runtime.uiState.value
        if (state.location.isRunning) {
            val paused = !state.location.isPaused
            runtime.uiState.update { it.copy(location = it.location.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_LOCATION) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_LOCATION)
            return
        }
        if (!state.countsReady || runtime.currentPhotos.isEmpty()) return
        if (state.location.processed >= runtime.currentPhotos.size) return

        runtime.locationStartTimeMillis = System.currentTimeMillis()
        runtime.locationStartProcessed = state.location.processed
        runtime.uiState.update { it.copy(location = it.location.copy(isRunning = true, isPaused = false)) }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_LOCATION] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.startLocation(context, rescanAll = false)
    }

    fun stopLocationIndexing() {
        runtime.optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_LOCATION)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_LOCATION)
        runtime.uiState.update { it.copy(location = it.location.copy(isRunning = false, isPaused = false)) }
        onRefreshCounts()
    }

    fun clearAndReindexLocation() {
        if (runtime.uiState.value.location.isRunning) return
        IndexingStatusCountsCache.clear(context)
        runtime.locationStartTimeMillis = System.currentTimeMillis()
        runtime.locationStartProcessed = 0
        runtime.uiState.update { it.copy(location = it.location.copy(isRunning = true, isPaused = false, processed = 0, locatedCount = 0)) }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_LOCATION] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.startLocation(context, rescanAll = true)
    }
}

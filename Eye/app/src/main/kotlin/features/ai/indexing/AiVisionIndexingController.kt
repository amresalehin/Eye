package com.amresalehin.emregallery.ai.indexing

import android.content.Context
import com.amresalehin.emregallery.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emregallery.ai.settings.AiIndexingSettings
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope

/**
 * Manages AI Vision indexing lifecycle, folder scoping, provider selection,
 * on-device GGUF VLM downloads, error dismissal, and cache clearing.
 */
internal class AiVisionIndexingController(
    private val runtime: IndexingStatusRuntimeState,
    private val scope: CoroutineScope,
    private val onRefreshCounts: () -> Unit
) {
    private val context: Context get() = runtime.appContext

    fun setAiIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        if (runtime.uiState.value.ai.isRunning) return
        val normalizedFolders = if (allFolders) emptySet() else folders.mapTo(HashSet()) { AiIndexingSettings.normalizeFolderPath(it) }
        AiIndexingSettings.setIndexAllFolders(context, allFolders)
        AiIndexingSettings.setSelectedFolders(context, normalizedFolders)
        val scopedCount = AiIndexingSettings.filterMediaForAiIndexing(context, runtime.currentPhotos) { it.relativePath }.size
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_AI)
        runtime.uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    isAllFolders = allFolders,
                    selectedFolders = normalizedFolders,
                    scopedTotalPhotos = scopedCount,
                    error = null
                )
            )
        }
        onRefreshCounts()
    }

    // Select which configured provider/model the AI Vision indexer (MEDIA_ANALYSIS slot) will use.
    fun selectAiProvider(providerId: String) {
        val ai = runtime.uiState.value.ai
        if (ai.isRunning || ai.downloadingLocalVlmId != null) return
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_AI)
        runtime.uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    selectedProviderId = providerId,
                    error = null
                )
            )
        }
        scope.launch {
            runCatching {
                runtime.aiPrefs.setFeatureProvider(AiFeatureSlot.MEDIA_ANALYSIS, providerId)
            }.onFailure { err ->
                runtime.uiState.update { state ->
                    state.copy(ai = state.ai.copy(error = err.localizedMessage ?: err.message ?: "Unable to select provider."))
                }
            }
        }
    }

    // Download a general-vision GGUF model directly from the Vision Card Model Pill and route MEDIA_ANALYSIS to it.
    fun downloadLocalVlmForVision(
        model: com.amresalehin.emregallery.ai.ocr.vlm.DeepReadModel = com.amresalehin.emregallery.ai.ocr.vlm.DeepReadModel.LFM2_5_VL_450M
    ) {
        val ai = runtime.uiState.value.ai
        if (ai.isRunning || ai.downloadingLocalVlmId != null || model.id in ai.installedLocalVlmIds) return
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_AI)
        runtime.uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    downloadingLocalVlmId = model.id,
                    localVlmDownloadProgress = 0f,
                    error = null
                )
            )
        }
        runtime.localVlmDownloadJob?.cancel()
        runtime.localVlmDownloadJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    com.amresalehin.emregallery.ai.ocr.vlm.DeepReadModelManager.downloadModel(
                        context = context,
                        model = model
                    ) { downloaded, total, _ ->
                        val prog = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                        runtime.uiState.update { state ->
                            state.copy(ai = state.ai.copy(localVlmDownloadProgress = prog))
                        }
                    }
                }
                val providerId = com.amresalehin.emregallery.ai.ocr.vlm.LocalVlmVisionAnalyzer.providerIdForModel(model)
                runtime.aiPrefs.setFeatureProvider(AiFeatureSlot.MEDIA_ANALYSIS, providerId)
                val localProfiles = withContext(Dispatchers.IO) {
                    com.amresalehin.emregallery.ai.ocr.vlm.LocalVlmVisionAnalyzer.installedVisionProviderProfiles(context)
                }
                runtime.uiState.update { state ->
                    val mergedProviders = (
                        localProfiles + state.ai.configuredProviders.filterNot {
                            com.amresalehin.emregallery.ai.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl)
                        }
                    ).distinctBy { it.id }
                    state.copy(
                        ai = state.ai.copy(
                            configuredProviders = mergedProviders,
                            installedLocalVlmIds = state.ai.installedLocalVlmIds + model.id,
                            selectedProviderId = providerId,
                            hasApiKey = true,
                            downloadingLocalVlmId = null,
                            localVlmDownloadProgress = 1f,
                            error = null
                        )
                    )
                }
                com.amresalehin.emregallery.ai.ocr.OcrSyncEvents.refreshModelInventory(context)
                com.amresalehin.emregallery.ai.ocr.OcrSyncEvents.notifyModelInventoryChanged()
                onRefreshCounts()
            } catch (_: CancellationException) {
                runtime.uiState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            downloadingLocalVlmId = null,
                            localVlmDownloadProgress = 0f
                        )
                    )
                }
            } catch (err: Throwable) {
                runtime.uiState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            downloadingLocalVlmId = null,
                            localVlmDownloadProgress = 0f,
                            error = err.localizedMessage ?: err.message ?: "Failed to download ${model.shortName}."
                        )
                    )
                }
            } finally {
                runtime.localVlmDownloadJob = null
            }
        }
    }

    fun cancelLocalVlmDownloadForVision() {
        runtime.localVlmDownloadJob?.cancel()
        runtime.localVlmDownloadJob = null
        runtime.uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    downloadingLocalVlmId = null,
                    localVlmDownloadProgress = 0f
                )
            )
        }
    }

    private fun effectiveAiScopedTotal(state: IndexingStatusUiState): Int {
        if (state.ai.scopedTotalPhotos > 0) return state.ai.scopedTotalPhotos
        if (runtime.currentPhotos.isEmpty()) return 0
        return AiIndexingSettings.filterMediaForAiIndexing(context, runtime.currentPhotos) { it.relativePath }.size
    }

    fun toggleAiIndexing() {
        val state = runtime.uiState.value
        if (state.ai.isRunning) {
            val paused = !state.ai.isPaused
            runtime.uiState.update { it.copy(ai = it.ai.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_AI) else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_AI)
            return
        }
        val scopedTotal = effectiveAiScopedTotal(state)
        if (scopedTotal <= 0 || !state.ai.hasApiKey || state.ai.downloadingLocalVlmId != null) return
        // AI Vision can run concurrently with OCR, Face Scan, and Location.
        if (state.ai.processed >= scopedTotal) return

        runtime.aiStartTimeMillis = System.currentTimeMillis()
        runtime.aiStartProcessed = state.ai.processed
        runtime.uiState.update {
            it.copy(
                ai = it.ai.copy(
                    isRunning = true,
                    isPaused = false,
                    scopedTotalPhotos = scopedTotal,
                    currentItemName = "Starting…",
                    error = null
                )
            )
        }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_AI] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.startAi(context, rescanAll = false, retryFailedOnly = false)
    }

    fun stopAiIndexing() {
        runtime.optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_AI)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_AI)
        runtime.uiState.update { it.copy(ai = it.ai.copy(isRunning = false, isPaused = false, itemsPerMinute = 0, currentItemName = "")) }
        onRefreshCounts()
    }

    fun clearAndReindexAi() {
        val state = runtime.uiState.value
        val scopedTotal = effectiveAiScopedTotal(state)
        if (state.ai.isRunning || state.ai.downloadingLocalVlmId != null || !state.ai.hasApiKey || scopedTotal <= 0) return
        // AI Vision can run concurrently with OCR, Face Scan, and Location.
        IndexingStatusCountsCache.clear(context)
        runtime.aiStartTimeMillis = System.currentTimeMillis()
        runtime.aiStartProcessed = 0
        runtime.uiState.update {
            it.copy(
                ai = it.ai.copy(
                    isRunning = true,
                    isPaused = false,
                    processed = 0,
                    failedCount = 0,
                    failedItems = emptyList(),
                    scopedTotalPhotos = scopedTotal,
                    currentItemName = "Starting…",
                    error = null
                )
            )
        }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_AI] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.startAi(context, rescanAll = true, retryFailedOnly = false)
    }

    fun retryFailedAi() {
        val state = runtime.uiState.value
        if (!state.ai.hasApiKey || state.ai.isRunning || state.ai.downloadingLocalVlmId != null) return
        // AI Vision can run concurrently with OCR, Face Scan, and Location.
        runtime.aiStartTimeMillis = System.currentTimeMillis()
        runtime.aiStartProcessed = state.ai.processed
        runtime.uiState.update { it.copy(ai = it.ai.copy(isRunning = true, isPaused = false, error = null)) }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_AI] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.startAi(context, rescanAll = false, retryFailedOnly = true)
    }

    fun dismissAiError(clearFailed: Boolean = true) {
        if (runtime.uiState.value.ai.isRunning) return
        runtime.uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    error = null,
                    failedCount = if (clearFailed) 0 else state.ai.failedCount,
                    failedItems = if (clearFailed) emptyList() else state.ai.failedItems
                )
            )
        }
        scope.launch {
            withContext(Dispatchers.IO) {
                if (clearFailed) {
                    runtime.aiStore.clearFailed()
                }
                IndexingStatusCountsCache.clear(context)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_AI)
            }
            onRefreshCounts()
        }
    }

    fun clearAiCache() {
        if (runtime.uiState.value.ai.isRunning || runtime.uiState.value.ai.downloadingLocalVlmId != null) return
        runtime.uiState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    processed = 0,
                    failedCount = 0,
                    failedItems = emptyList(),
                    error = null
                )
            )
        }
        scope.launch {
            withContext(Dispatchers.IO) {
                runtime.aiStore.clearAll()
                IndexingStatusCountsCache.clear(context)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_AI)
            }
            onRefreshCounts()
        }
    }
}

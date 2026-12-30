package com.amresalehin.emre.ai.indexing

import android.content.Context
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelManager
import com.amresalehin.emre.ai.embeddings.SemanticModelProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope

/**
 * Manages Semantic Search (CLIP + Knowledge) model profiles, downloads, folder scoping,
 * indexing lifecycle, embedding clearing, and model deletion.
 */
internal class SemanticIndexingController(
    private val runtime: IndexingStatusRuntimeState,
    private val scope: CoroutineScope,
    private val onRefreshCounts: () -> Unit
) {
    private val context: Context get() = runtime.appContext

    fun setSemanticModelProfile(profile: SemanticModelProfile) {
        val state = runtime.uiState.value.semantic
        if (state.isRunning || state.isDownloadingModel || state.selectedProfile == profile) return
        SemanticIndexingSettings.setSelectedProfile(context, profile)
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SEMANTIC)
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SEMANTIC_MODEL)
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_KNOWLEDGE)
        val installed = SemanticModelManager.isInstalled(context, profile)
        runtime.uiState.update {
            it.copy(
                semantic = it.semantic.copy(
                    selectedProfile = profile,
                    isModelInstalled = installed,
                    processed = 0,
                    failedCount = 0,
                    downloadBytes = 0L,
                    downloadTotalBytes = 0L,
                    error = null
                )
            )
        }
        com.amresalehin.emre.notes.KnowledgeLinkEvents.notifyChanged()
        onRefreshCounts()
    }

    private fun effectiveSemanticScopedTotal(state: IndexingStatusUiState): Int {
        if (state.semantic.scopedTotalPhotos > 0) return state.semantic.scopedTotalPhotos
        val media = runtime.currentAllMedia.ifEmpty { runtime.currentPhotos }
        if (media.isEmpty()) return state.totalPhotos
        return SemanticIndexingSettings.filterMediaForSemanticIndexing(context, media) { it.relativePath }.size
    }

    fun setSemanticIndexingFolders(allFolders: Boolean, folders: Set<String>) {
        if (runtime.uiState.value.semantic.isRunning) return
        val effectiveFolders = if (allFolders) emptySet() else folders.mapTo(HashSet()) { SemanticIndexingSettings.normalizeFolderPath(it) }
        SemanticIndexingSettings.setIndexAllFolders(context, allFolders)
        SemanticIndexingSettings.setSelectedFolders(context, effectiveFolders)
        val media = runtime.currentAllMedia.ifEmpty { runtime.currentPhotos }
        val scopedCount = SemanticIndexingSettings.filterMediaForSemanticIndexing(context, media) { it.relativePath }.size
        IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SEMANTIC)
        runtime.uiState.update { state ->
            state.copy(
                semantic = state.semantic.copy(
                    isAllFolders = allFolders,
                    selectedFolders = effectiveFolders,
                    scopedTotalPhotos = scopedCount,
                    error = null
                )
            )
        }
        onRefreshCounts()
    }

    fun downloadSemanticModel(force: Boolean = false) {
        val sem = runtime.uiState.value.semantic
        if (sem.isDownloadingModel || sem.isRunning) return
        runtime.uiState.update {
            it.copy(semantic = it.semantic.copy(isDownloadingModel = true, error = null))
        }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_SEMANTIC_MODEL] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.downloadSemanticModel(context, force = force)
    }

    fun stopSemanticModelDownload() {
        runtime.optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_SEMANTIC_MODEL)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_SEMANTIC_MODEL)
        runtime.uiState.update {
            it.copy(
                semantic = it.semantic.copy(
                    isDownloadingModel = false,
                    downloadBytes = 0L,
                    downloadTotalBytes = 0L
                )
            )
        }
        onRefreshCounts()
    }

    fun toggleSemanticIndexing() {
        val fullState = runtime.uiState.value
        val state = fullState.semantic
        if (state.isRunning) {
            val paused = !state.isPaused
            runtime.uiState.update { it.copy(semantic = it.semantic.copy(isPaused = paused)) }
            if (paused) IndexingForegroundService.pause(context, IndexingForegroundService.TASK_SEMANTIC)
            else IndexingForegroundService.resume(context, IndexingForegroundService.TASK_SEMANTIC)
            return
        }
        if (!state.isModelInstalled) {
            downloadSemanticModel()
            return
        }
        val scopedTotal = effectiveSemanticScopedTotal(fullState)
        if (scopedTotal <= 0) {
            runtime.uiState.update {
                it.copy(semantic = it.semantic.copy(error = "No photos in selected folders"))
            }
            return
        }
        val retryFailed = state.processed >= scopedTotal && state.failedCount > 0
        if (state.processed >= scopedTotal && !retryFailed) return
        runtime.uiState.update {
            it.copy(
                semantic = it.semantic.copy(
                    isRunning = true,
                    isPaused = false,
                    scopedTotalPhotos = scopedTotal,
                    currentItemName = "Starting…",
                    error = null
                )
            )
        }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_SEMANTIC] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.startSemantic(context, rescanAll = retryFailed)
    }

    fun stopSemanticIndexing() {
        runtime.optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_SEMANTIC)
        runtime.optimisticGuardUntilByTask.remove(IndexingForegroundService.TASK_SEMANTIC_MODEL)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_SEMANTIC)
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_SEMANTIC_MODEL)
        runtime.uiState.update {
            it.copy(
                semantic = it.semantic.copy(
                    isRunning = false,
                    isPaused = false,
                    isDownloadingModel = false,
                    downloadBytes = 0L,
                    downloadTotalBytes = 0L,
                    currentItemName = ""
                )
            )
        }
        onRefreshCounts()
    }

    fun clearAndReindexSemantic() {
        val fullState = runtime.uiState.value
        val state = fullState.semantic
        val scopedTotal = effectiveSemanticScopedTotal(fullState)
        if (state.isRunning || !state.isModelInstalled || scopedTotal <= 0) return
        IndexingStatusCountsCache.clear(context)
        runtime.uiState.update {
            it.copy(
                semantic = it.semantic.copy(
                    isRunning = true,
                    isPaused = false,
                    processed = 0,
                    scopedTotalPhotos = scopedTotal,
                    currentItemName = "Starting…",
                    error = null
                )
            )
        }
        runtime.optimisticGuardUntilByTask[IndexingForegroundService.TASK_SEMANTIC] = System.currentTimeMillis() + 4_000L
        IndexingForegroundService.startSemantic(context, rescanAll = true)
    }

    fun clearSemanticEmbeddings() {
        if (runtime.uiState.value.semantic.isRunning) return
        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        scope.launch {
            withContext(Dispatchers.IO) {
                runtime.semanticStore.clearForModel(profile.visionModelId)
                runtime.knowledgeStore.clearForModel(profile.knowledgeModelId)
                runCatching {
                    com.amresalehin.emre.ai.gallery3d.EmbeddingGraphCacheStore
                        .getInstance(context)
                        .clearAll()
                }
                com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer.clearFastFingerprintCache()
                com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer.invalidateCountCache()
                IndexingStatusCountsCache.clear(context)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SEMANTIC)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_KNOWLEDGE)
            }
            com.amresalehin.emre.notes.KnowledgeLinkEvents.notifyChanged()
            onRefreshCounts()
        }
    }

    fun deleteSemanticModel() {
        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        stopSemanticIndexing()
        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_KNOWLEDGE)
        runtime.uiState.update { it.copy(semantic = it.semantic.copy(isModelInstalled = false, error = null)) }
        scope.launch {
            withContext(Dispatchers.IO) {
                SemanticModelManager.deleteModel(context, profile)
                IndexingStatusCountsCache.clear(context)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_SEMANTIC_MODEL)
                IndexingForegroundService.clearIdleTaskSnapshot(context, IndexingForegroundService.TASK_KNOWLEDGE)
            }
            com.amresalehin.emre.notes.KnowledgeLinkEvents.notifyChanged()
            onRefreshCounts()
        }
    }
}

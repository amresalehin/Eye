package com.amresalehin.emre.ai.indexing.runners

import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_AI
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.ai.settings.AiIndexingSettings
import com.amresalehin.emre.ai.settings.AiMetadataStore
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Executes AI Vision description, tagging, and album suggestion analysis across gallery photos.
 */
internal class PhotoAnalysisIndexingRunner(
    private val runnerContext: IndexingRunnerContext
) {
    suspend fun run(
        rescanAll: Boolean = false,
        retryFailedOnly: Boolean = false
    ): String? {
        val appCtx = runnerContext.appContext
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }

        val config = AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.MEDIA_ANALYSIS)
        if (!config.isConfigured) {
            throw IllegalStateException("No AI provider configured. Add an API endpoint and model in AI Settings.")
        }

        val aiStore = AiMetadataStore.getInstance(appCtx)
        val aiClient = AiClient.shared
        val prefsRepo = PreferencesRepository.getInstance(appCtx)
        val photos = AiIndexingSettings.filterMediaForAiIndexing(appCtx, runnerContext.loadPhotos()) { it.relativePath }

        var failedCount = 0
        var lastError: String? = null
        val isOnDeviceAiVlm = LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)
        if (isOnDeviceAiVlm) {
            runnerContext.acquireNativeVlmUser()
        }

        try {
            if (rescanAll) {
                withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) { aiStore.clearForUris(photos.map { it.uri }) }
            }
            val pending = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                if (retryFailedOnly) {
                    val failedUris = aiStore.getFailedUris()
                    photos.filter { it.uri in failedUris }
                } else {
                    val completedUris = aiStore.getCompletedUris()
                    val failedUris = aiStore.getFailedUris()
                    photos.filterNot { it.uri in completedUris || it.uri in failedUris }
                }
            }
            val alreadyDone = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                aiStore.getCompletedCount(photos.map { it.uri })
            }
            failedCount = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                if (retryFailedOnly) 0 else aiStore.getFailedItems(photos.map { it.uri }).size
            }

            runnerContext.updateState(
                task = TASK_AI,
                running = true,
                paused = runnerContext.isPaused(TASK_AI),
                processed = alreadyDone,
                total = photos.size,
                failed = failedCount,
                currentItemName = "",
                error = null
            )
            runnerContext.postProgress(TASK_AI, "AI Vision", "$alreadyDone / ${photos.size}", alreadyDone, photos.size, force = true)

            val pendingTagsBatch = LinkedHashMap<String, List<String>>()
            val pendingAlbumsBatch = LinkedHashMap<String, List<String>>()
            var lastPrefsFlushMs = SystemClock.elapsedRealtime()
            suspend fun flushAutoMetadataBatch() {
                if (pendingTagsBatch.isEmpty() && pendingAlbumsBatch.isEmpty()) return
                val tagsCopy = LinkedHashMap(pendingTagsBatch)
                val albumsCopy = LinkedHashMap(pendingAlbumsBatch)
                pendingTagsBatch.clear()
                pendingAlbumsBatch.clear()
                lastPrefsFlushMs = SystemClock.elapsedRealtime()
                runCatching {
                    withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                        prefsRepo.applyAiMetadataBatch(tagsCopy, albumsCopy)
                    }
                }.onFailure { Log.w(TAG, "Failed to flush AI auto-tags/albums batch", it) }
            }

            try {
                var completed = alreadyDone
                for ((index, item) in pending.withIndex()) {
                    if (runnerContext.isPaused(TASK_AI)) {
                        flushAutoMetadataBatch()
                    }
                    runnerContext.awaitResume(TASK_AI)
                    if (isOnDeviceAiVlm) {
                        runnerContext.awaitThermalCooldown(task = TASK_AI, delayMs = 10_000L)
                    }
                    runnerContext.awaitMemoryHeadroom(TASK_AI)
                    currentCoroutineContext().ensureActive()
                    val itemName = item.name.ifBlank { item.uri.substringAfterLast('/') }
                    if (index == 0) {
                        runnerContext.updateState(
                            task = TASK_AI,
                            processed = completed,
                            total = photos.size,
                            failed = failedCount,
                            currentItemName = itemName,
                            error = if (failedCount > 0) lastError else null
                        )
                    }

                    try {
                        val result = if (isOnDeviceAiVlm) {
                            UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                                UiResponsivenessCoordinator.withBackgroundPriority {
                                    aiClient.analyzeImage(context = appCtx, mediaUri = item.uri, config = config)
                                }
                            }
                        } else {
                            aiClient.analyzeImage(context = appCtx, mediaUri = item.uri, config = config)
                        }
                        result.onSuccess { parsed ->
                            withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                                aiStore.saveAnalysis(parsed)
                            }
                            runCatching {
                                com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.syncSingleMediaAfterAiAnalysis(
                                    context = appCtx,
                                    mediaUri = item.uri,
                                    mediaItem = item
                                )
                            }
                            if (config.autoApplyTags && parsed.tags.isNotEmpty()) {
                                pendingTagsBatch[item.uri] = parsed.tags
                            }
                            if (config.autoOrganizeCollections && parsed.suggestedCollections.isNotEmpty()) {
                                pendingAlbumsBatch[item.uri] = parsed.suggestedCollections
                            }
                            completed++
                            if (failedCount == 0) {
                                lastError = null
                            }
                            val nowMs = SystemClock.elapsedRealtime()
                            val batchSize = maxOf(pendingTagsBatch.size, pendingAlbumsBatch.size)
                            if (batchSize >= PREFS_BATCH_SIZE || (batchSize > 0 && nowMs - lastPrefsFlushMs >= PREFS_FLUSH_INTERVAL_MS)) {
                                flushAutoMetadataBatch()
                            }
                        }.onFailure { err ->
                            failedCount++
                            val errMsg = err.message ?: "AI analysis failed"
                            lastError = errMsg
                            withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) { aiStore.markFailed(item.uri, config.modelId, errMsg) }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Throwable) {
                        if (e is CancellationException) throw e
                        failedCount++
                        val errMsg = e.message ?: e.javaClass.simpleName
                        lastError = errMsg
                        withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) { aiStore.markFailed(item.uri, config.modelId, errMsg) }
                    }

                    runnerContext.updateState(
                        task = TASK_AI,
                        processed = completed,
                        total = photos.size,
                        failed = failedCount,
                        currentItemName = itemName,
                        error = lastError
                    )
                    val failedSuffix = if (failedCount > 0) " · $failedCount failed" else ""
                    runnerContext.postProgress(
                        TASK_AI,
                        "AI Vision",
                        "$completed / ${photos.size}$failedSuffix",
                        completed,
                        photos.size
                    )
                    if (!isOnDeviceAiVlm && config.batchDelayMs > 0L) {
                        delay(config.batchDelayMs)
                    }
                    yield()
                }
            } finally {
                withContext(NonCancellable) {
                    flushAutoMetadataBatch()
                }
            }
        } finally {
            if (isOnDeviceAiVlm) {
                runnerContext.releaseNativeVlmUser()
            }
        }
        return if (failedCount > 0) lastError else null
    }

    companion object {
        private const val TAG = "PhotoAnalysisIndexingRunner"
        private const val PREFS_BATCH_SIZE = 10
        private const val PREFS_FLUSH_INTERVAL_MS = 5_000L
    }
}

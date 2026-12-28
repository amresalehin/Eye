package com.amresalehin.emregallery.intelligence.indexing.runners

import android.os.Process
import android.util.Log
import com.amresalehin.emregallery.IndexingForegroundService.Companion.TASK_AI
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emregallery.intelligence.ask.AiIndexingSettings
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.intelligence.ask.CustomAiClient
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingRunnerContext
import com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Executes AI Vision description, tagging, and album suggestion analysis across gallery photos.
 */
internal class AiVisionIndexingRunner(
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
        val aiClient = CustomAiClient.shared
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
                withContext(Dispatchers.IO) { aiStore.clearForUris(photos.map { it.uri }) }
            }
            val pending = withContext(Dispatchers.IO) {
                if (retryFailedOnly) {
                    val failedUris = aiStore.getFailedUris()
                    photos.filter { it.uri in failedUris }
                } else {
                    val completedUris = aiStore.getCompletedUris()
                    val failedUris = aiStore.getFailedUris()
                    photos.filterNot { it.uri in completedUris || it.uri in failedUris }
                }
            }
            val alreadyDone = withContext(Dispatchers.IO) {
                aiStore.getCompletedCount(photos.map { it.uri })
            }
            failedCount = withContext(Dispatchers.IO) {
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

            var completed = alreadyDone
            for (item in pending) {
                runnerContext.awaitResume(TASK_AI)
                currentCoroutineContext().ensureActive()
                val itemName = item.name.ifBlank { item.uri.substringAfterLast('/') }
                runnerContext.updateState(
                    task = TASK_AI,
                    processed = completed,
                    total = photos.size,
                    failed = failedCount,
                    currentItemName = itemName,
                    error = if (failedCount > 0) lastError else null
                )
                runnerContext.postProgress(TASK_AI, "AI Vision", "$completed / ${photos.size}", completed, photos.size)

                try {
                    val result = if (isOnDeviceAiVlm) {
                        UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                            aiClient.analyzeImage(context = appCtx, mediaUri = item.uri, config = config)
                        }
                    } else {
                        aiClient.analyzeImage(context = appCtx, mediaUri = item.uri, config = config)
                    }
                    result.onSuccess { parsed ->
                        withContext(Dispatchers.IO) { aiStore.saveAnalysis(parsed) }
                        if (config.autoApplyTags && parsed.tags.isNotEmpty()) {
                            runCatching { prefsRepo.addTagsForMedia(item.uri, parsed.tags) }
                                .onFailure { Log.w(TAG, "Failed to auto-apply AI tags for ${item.uri}", it) }
                        }
                        if (config.autoOrganizeCollections && parsed.suggestedCollections.isNotEmpty()) {
                            runCatching { prefsRepo.ensureAlbumsAndAddMedia(parsed.suggestedCollections, item.uri) }
                                .onFailure { Log.w(TAG, "Failed to auto-organize AI albums for ${item.uri}", it) }
                        }
                        completed++
                        if (failedCount == 0) {
                            lastError = null
                        }
                    }.onFailure { err ->
                        failedCount++
                        val errMsg = err.message ?: "AI analysis failed"
                        lastError = errMsg
                        withContext(Dispatchers.IO) { aiStore.markFailed(item.uri, config.modelId, errMsg) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    failedCount++
                    val errMsg = e.message ?: "AI analysis failed"
                    lastError = errMsg
                    withContext(Dispatchers.IO) { aiStore.markFailed(item.uri, config.modelId, errMsg) }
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
            if (isOnDeviceAiVlm) {
                runnerContext.releaseNativeVlmUser()
            }
        }
        return if (failedCount > 0) lastError else null
    }

    companion object {
        private const val TAG = "AiVisionIndexingRunner"
    }
}

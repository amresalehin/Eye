package com.amresalehin.emre.ai.indexing.runners

import android.os.Process
import android.util.Log
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_KNOWLEDGE
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelManager
import com.amresalehin.emre.notes.KnowledgeLinkEvents
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Indexes vault notes and configured knowledge roots into [UnifiedKnowledgeIndexer].
 */
internal class KnowledgeIndexingRunner(
    private val runnerContext: IndexingRunnerContext
) {
    suspend fun run(rescanAll: Boolean): String? {
        val appCtx = runnerContext.appContext
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        if (!SemanticModelManager.isKnowledgeModelInstalled(appCtx, profile)) {
            return "Embedding model (${profile.displayName}) is not installed."
        }
        val totalFiles = withContext(Dispatchers.IO) {
            UnifiedKnowledgeIndexer.countAllKnowledgeFiles(appCtx, forceRefresh = true)
        }
        runnerContext.updateState(
            task = TASK_KNOWLEDGE,
            running = true,
            paused = false,
            processed = 0,
            total = totalFiles,
            failed = 0,
            currentItemName = "",
            error = null
        )
        runnerContext.refreshAggregateNotification(force = true)

        return try {
            UnifiedKnowledgeIndexer.indexAllKnowledgeRoots(
                context = appCtx,
                rescanAll = rescanAll,
                precomputedTotalFiles = totalFiles,
                beforeEachFile = {
                    currentCoroutineContext().ensureActive()
                    runnerContext.awaitResume(TASK_KNOWLEDGE)
                    runnerContext.awaitThermalCooldown(task = TASK_KNOWLEDGE, delayMs = 10_000L)
                    runnerContext.awaitMemoryHeadroom(TASK_KNOWLEDGE)
                    runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
                },
                onProgressWithFailures = { processed, total, failed, currentName ->
                    runnerContext.updateState(
                        task = TASK_KNOWLEDGE,
                        running = true,
                        paused = runnerContext.isPaused(TASK_KNOWLEDGE),
                        processed = processed,
                        total = total,
                        failed = failed,
                        currentItemName = currentName,
                        error = null
                    )
                    runnerContext.refreshWakeLockLease()
                    runnerContext.refreshAggregateNotification(force = false)
                }
            )
            KnowledgeLinkEvents.notifyChanged()
            null
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            Log.w(TAG, "Knowledge indexing failed: ${e.message}", e)
            e.message?.takeIf { it.isNotBlank() } ?: "Knowledge indexing failed"
        } finally {
            runCatching { com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder.close() }
            runCatching { com.amresalehin.emre.ai.speech.NemoOnnxAsrEngine.close() }
            runCatching { com.amresalehin.emre.ai.ocr.MlKitOcr.close() }
            runCatching { UnifiedKnowledgeIndexer.clearFastFingerprintCache() }
        }
    }

    companion object {
        private const val TAG = "KnowledgeIndexingRunner"
    }
}

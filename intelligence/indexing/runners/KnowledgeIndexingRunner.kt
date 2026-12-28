package com.amresalehin.emregallery.intelligence.indexing.runners

import android.util.Log
import com.amresalehin.emregallery.IndexingForegroundService.Companion.TASK_KNOWLEDGE
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingRunnerContext
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelManager
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer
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
                beforeEachFile = {
                    currentCoroutineContext().ensureActive()
                    runnerContext.awaitResume(TASK_KNOWLEDGE)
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
        }
    }

    companion object {
        private const val TAG = "KnowledgeIndexingRunner"
    }
}

package com.amresalehin.emre.ai.indexing.runners

import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_BOOKMARKS
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.bookmarks.WebClipperEngine
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Enriches clipped bookmarks with AI summaries and tags via [WebClipperEngine].
 */
internal class BookmarkIndexingRunner(
    private val runnerContext: IndexingRunnerContext
) {
    suspend fun run(rescanAll: Boolean): String? {
        val appCtx = runnerContext.appContext
        if (!WebClipperEngine.isAiEnrichmentReady(appCtx)) {
            throw IllegalStateException("No AI provider or local text model configured for Bookmarks.")
        }
        val allClips = runCatching { WebClipperEngine.listClips(appCtx) }.getOrDefault(emptyList())
        val eligibleClips = allClips.filter { WebClipperEngine.isClipEligibleForAiEnrichment(it) }
        val targets = if (rescanAll) {
            eligibleClips
        } else {
            eligibleClips.filterNot { WebClipperEngine.isClipAiEnriched(it) }
        }

        val totalTargets = targets.size
        val totalClips = eligibleClips.size
        val alreadyEnriched = if (rescanAll) 0 else (totalClips - totalTargets).coerceAtLeast(0)
        if (totalTargets == 0) {
            runnerContext.updateState(
                task = TASK_BOOKMARKS,
                running = false,
                paused = false,
                processed = totalClips,
                total = totalClips,
                failed = 0,
                currentItemName = "",
                currentItemStatus = if (totalClips == 0) "No bookmarks" else "All bookmarks enriched",
                error = null
            )
            return null
        }

        var processed = alreadyEnriched
        var failed = 0
        var lastFailureReason: String? = null
        runnerContext.updateState(
            task = TASK_BOOKMARKS,
            running = true,
            paused = runnerContext.isPaused(TASK_BOOKMARKS),
            processed = processed,
            total = totalClips,
            failed = 0,
            currentItemName = targets.first().title,
            currentItemStatus = "Starting…",
            error = null
        )
        runnerContext.postProgress(TASK_BOOKMARKS, "Bookmarks", "$processed / $totalClips", processed, totalClips, force = true)

        for ((index, clip) in targets.withIndex()) {
            runnerContext.awaitResume(TASK_BOOKMARKS)
            currentCoroutineContext().ensureActive()
            if (index == 0) {
                runnerContext.updateState(
                    task = TASK_BOOKMARKS,
                    running = true,
                    paused = runnerContext.isPaused(TASK_BOOKMARKS),
                    processed = processed,
                    total = totalClips,
                    failed = failed,
                    currentItemName = clip.title,
                    currentItemStatus = "Enriching…",
                    error = null
                )
            }
            runnerContext.awaitThermalCooldown(task = TASK_BOOKMARKS, delayMs = 10_000L)
            runnerContext.awaitMemoryHeadroom(TASK_BOOKMARKS)
            val outcome = try {
                WebClipperEngine.enrichClipWithAiDetailed(appCtx, clip)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                WebClipperEngine.AiEnrichmentOutcome.Failure(t.message ?: t.javaClass.simpleName)
            }
            if (outcome is WebClipperEngine.AiEnrichmentOutcome.Failure) {
                failed++
                lastFailureReason = outcome.reason
            } else {
                processed++
            }
            val attempted = (processed + failed).coerceAtMost(totalClips)
            runnerContext.updateState(
                task = TASK_BOOKMARKS,
                running = true,
                paused = runnerContext.isPaused(TASK_BOOKMARKS),
                processed = processed,
                total = totalClips,
                failed = failed,
                currentItemName = clip.title,
                currentItemStatus = "$attempted / $totalClips",
                error = null
            )
            runnerContext.postProgress(TASK_BOOKMARKS, "Bookmarks", "$attempted / $totalClips", attempted, totalClips)
        }

        return when {
            failed == 0 -> null
            failed == totalTargets -> lastFailureReason ?: "Bookmark enrichment failed"
            else -> "$failed failed: ${lastFailureReason ?: "AI enrichment failed"}"
        }
    }
}

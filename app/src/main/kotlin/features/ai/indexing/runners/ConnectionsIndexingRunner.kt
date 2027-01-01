package com.amresalehin.emre.ai.indexing.runners

import android.util.Log
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_VISUAL_GRAPH
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.VISUAL_GRAPH_MODE_DEDUPE
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.VISUAL_GRAPH_MODE_ENRICH
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.VISUAL_GRAPH_MODE_REBUILD
import com.amresalehin.emre.ai.connections.KnowledgeGraphEvents
import com.amresalehin.emre.ai.connections.ConnectionGraphAiEngine
import com.amresalehin.emre.ai.connections.IntelligentLinkEngine
import com.amresalehin.emre.ai.connections.KnowledgeGraphExtractor
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Executes LLM-only Visual Knowledge Graph build, enrichment, and entity deduplication tasks.
 */
internal class ConnectionsIndexingRunner(
    private val runnerContext: IndexingRunnerContext
) {
    suspend fun run(mode: String): String? {
        return try {
            when (mode) {
                VISUAL_GRAPH_MODE_REBUILD -> runRebuild()
                VISUAL_GRAPH_MODE_ENRICH -> runEnrich()
                VISUAL_GRAPH_MODE_DEDUPE -> runDedupe()
                else -> "Unknown Visual Graph operation: $mode"
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Log.w(TAG, "Visual Graph operation failed: ${error.message}", error)
            error.localizedMessage?.takeIf { it.isNotBlank() } ?: "Visual Graph operation failed"
        }
    }

    private suspend fun runRebuild(): String? {
        val appCtx = runnerContext.appContext
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val mediaStore = MediaKnowledgeStore.getInstance(appCtx)
        syncEligibleMediaForGraph(appCtx, mediaStore, profile.knowledgeModelId)
        val docs = withContext(Dispatchers.IO) {
            loadEligibleGraphDocuments(appCtx, mediaStore, profile.knowledgeModelId)
        }
        if (docs.isEmpty()) {
            val msg = "No indexed documents yet — run Knowledge indexing first"
            runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", msg, 0, 0, force = true)
            return msg
        }

        val aiAvailable = ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)
        if (!aiAvailable) {
            val msg = "Configure Cloud or Local AI in Settings"
            runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", msg, 0, docs.size, force = true)
            return msg
        }

        // Explicit full rebuild resets enrichment markers so every document is re-extracted cleanly.
        KnowledgeGraphExtractor.clearEnrichedHistory(appCtx)

        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            paused = false,
            processed = 0,
            total = docs.size,
            failed = 0,
            bytes = 0L,
            bytesTotal = 0L,
            stage = "Rebuilding",
            currentItemName = "",
            currentItemStatus = "",
            error = null
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "Preparing ${docs.size} documents", 0, docs.size, force = true)

        var addedTotal = 0
        var aiDocCount = 0
        var failedCount = 0
        for ((index, doc) in docs.withIndex()) {
            currentCoroutineContext().ensureActive()
            runnerContext.awaitResume(TASK_VISUAL_GRAPH)
            runnerContext.awaitThermalCooldown(task = TASK_VISUAL_GRAPH, delayMs = 10_000L)
            runnerContext.awaitMemoryHeadroom(TASK_VISUAL_GRAPH)
            val res = UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                UiResponsivenessCoordinator.withBackgroundPriority {
                    KnowledgeGraphExtractor.enrichSource(
                        context = appCtx,
                        sourceUri = doc.mediaUri,
                        docTitle = doc.title,
                        replaceExistingForSource = true,
                        beforeEachChunk = { runnerContext.awaitResume(TASK_VISUAL_GRAPH) }
                    )
                }
            }
            addedTotal += res.triplesAdded
            if (res.usedLlm) aiDocCount++
            if (res.llmFailed) failedCount++
            if (res.shouldMarkEnriched) {
                KnowledgeGraphExtractor.markSourceEnriched(appCtx, doc.mediaUri, doc.fileFingerprint)
            }
            val processed = index + 1
            runnerContext.updateState(
                task = TASK_VISUAL_GRAPH,
                running = true,
                paused = runnerContext.isPaused(TASK_VISUAL_GRAPH),
                processed = processed,
                total = docs.size,
                failed = failedCount,
                stage = "Rebuilding",
                currentItemName = doc.title,
                currentItemStatus = "$addedTotal links"
            )
            runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "${doc.title} · $processed/${docs.size}", processed, docs.size)
        }

        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            paused = runnerContext.isPaused(TASK_VISUAL_GRAPH),
            processed = docs.size,
            total = docs.size,
            failed = failedCount,
            stage = "Consolidating with AI",
            currentItemName = ""
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "Synthesizing AI episodes & links…", docs.size, docs.size, force = true)
        runnerContext.awaitResume(TASK_VISUAL_GRAPH)
        val consolidation = runCatching { IntelligentLinkEngine.runConsolidationPass(appCtx) }.getOrNull()
        KnowledgeGraphEvents.notifyChanged()

        val epCount = consolidation?.eventsSynthesized ?: 0
        val sugCount = consolidation?.suggestionsAdded ?: 0
        val summary = buildString {
            append(if (aiDocCount > 0) "$addedTotal AI links ($aiDocCount docs)" else "$addedTotal extracted")
            if (epCount > 0) append(" · $epCount episodes")
            if (sugCount > 0) append(" · $sugCount suggested")
            if (failedCount > 0) append(" · $failedCount AI failed")
        }
        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            processed = docs.size,
            total = docs.size,
            failed = failedCount,
            stage = "Rebuild complete",
            currentItemName = "",
            currentItemStatus = summary
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", summary, docs.size, docs.size, force = true)
        return null
    }

    private suspend fun runEnrich(): String? {
        val appCtx = runnerContext.appContext
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val mediaStore = MediaKnowledgeStore.getInstance(appCtx)
        syncEligibleMediaForGraph(appCtx, mediaStore, profile.knowledgeModelId)
        val allDocs = withContext(Dispatchers.IO) {
            loadEligibleGraphDocuments(appCtx, mediaStore, profile.knowledgeModelId)
        }
        if (allDocs.isEmpty()) {
            val msg = "No indexed documents yet — run Knowledge indexing first"
            runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", msg, 0, 0, force = true)
            return msg
        }

        val aiAvailable = ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)
        if (!aiAvailable) {
            val msg = "Configure Cloud or Local AI in Settings"
            runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", msg, 0, allDocs.size, force = true)
            return msg
        }

        val enrichedMap = withContext(Dispatchers.IO) {
            KnowledgeGraphExtractor.getEnrichedFingerprints(appCtx)
        }
        val docs = allDocs.filterNot { doc ->
            enrichedMap[doc.mediaUri] == doc.fileFingerprint.ifBlank { "v1" }
        }
        val alreadyEnrichedCount = (allDocs.size - docs.size).coerceAtLeast(0)
        if (docs.isEmpty()) {
            val summary = "All ${allDocs.size} documents already indexed"
            runnerContext.updateState(
                task = TASK_VISUAL_GRAPH,
                running = true,
                paused = false,
                processed = allDocs.size,
                total = allDocs.size,
                failed = 0,
                bytes = 0L,
                bytesTotal = 0L,
                stage = "Enrichment complete",
                currentItemName = "",
                currentItemStatus = summary,
                error = null
            )
            runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", summary, allDocs.size, allDocs.size, force = true)
            return null
        }

        val stageLabel = if (alreadyEnrichedCount > 0) "Resuming" else "Building"
        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            paused = false,
            processed = alreadyEnrichedCount,
            total = allDocs.size,
            failed = 0,
            bytes = 0L,
            bytesTotal = 0L,
            stage = stageLabel,
            currentItemName = "",
            currentItemStatus = "",
            error = null
        )
        runnerContext.postProgress(
            TASK_VISUAL_GRAPH,
            "Graph",
            "$alreadyEnrichedCount / ${allDocs.size} documents",
            alreadyEnrichedCount,
            allDocs.size,
            force = true
        )

        var addedTotal = 0
        var llmHits = 0
        var failedCount = 0
        for ((index, doc) in docs.withIndex()) {
            currentCoroutineContext().ensureActive()
            runnerContext.awaitResume(TASK_VISUAL_GRAPH)
            runnerContext.awaitThermalCooldown(task = TASK_VISUAL_GRAPH, delayMs = 10_000L)
            runnerContext.awaitMemoryHeadroom(TASK_VISUAL_GRAPH)
            val isModifiedResync = doc.mediaUri in enrichedMap
            val result = UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                UiResponsivenessCoordinator.withBackgroundPriority {
                    KnowledgeGraphExtractor.enrichSource(
                        context = appCtx,
                        sourceUri = doc.mediaUri,
                        docTitle = doc.title,
                        replaceExistingForSource = isModifiedResync,
                        beforeEachChunk = { runnerContext.awaitResume(TASK_VISUAL_GRAPH) }
                    )
                }
            }
            addedTotal += result.triplesAdded
            if (result.usedLlm) llmHits++
            if (result.llmFailed) failedCount++
            if (result.shouldMarkEnriched) {
                KnowledgeGraphExtractor.markSourceEnriched(appCtx, doc.mediaUri, doc.fileFingerprint)
            }
            val processed = (alreadyEnrichedCount + index + 1).coerceAtMost(allDocs.size)
            runnerContext.updateState(
                task = TASK_VISUAL_GRAPH,
                running = true,
                paused = runnerContext.isPaused(TASK_VISUAL_GRAPH),
                processed = processed,
                total = allDocs.size,
                failed = failedCount,
                stage = stageLabel,
                currentItemName = doc.title,
                currentItemStatus = result.message
            )
            runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "${doc.title} · $processed/${allDocs.size}", processed, allDocs.size)
        }

        if (addedTotal > 0) {
            runnerContext.updateState(
                task = TASK_VISUAL_GRAPH,
                running = true,
                paused = runnerContext.isPaused(TASK_VISUAL_GRAPH),
                processed = allDocs.size,
                total = allDocs.size,
                failed = failedCount,
                stage = "Consolidating with AI",
                currentItemName = ""
            )
            runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "Synthesizing AI episodes & links…", allDocs.size, allDocs.size, force = true)
            runnerContext.awaitResume(TASK_VISUAL_GRAPH)
            runCatching { IntelligentLinkEngine.runConsolidationPass(appCtx) }
        }

        KnowledgeGraphEvents.notifyChanged()
        val summary = when {
            llmHits > 0 && failedCount > 0 ->
                "Enriched $llmHits/${docs.size} · $addedTotal links · $failedCount AI failed"
            llmHits > 0 ->
                "Enriched $llmHits/${docs.size} · $addedTotal links"
            failedCount > 0 ->
                "AI failed on $failedCount/${docs.size} · $addedTotal links"
            else ->
                "Processed ${docs.size} docs · $addedTotal links"
        }
        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            processed = allDocs.size,
            total = allDocs.size,
            failed = failedCount,
            stage = "Enrichment complete",
            currentItemName = "",
            currentItemStatus = summary
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", summary, allDocs.size, allDocs.size, force = true)
        return null
    }

    private suspend fun runDedupe(): String? {
        val appCtx = runnerContext.appContext
        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            paused = false,
            processed = 0,
            total = 1,
            failed = 0,
            bytes = 0L,
            bytesTotal = 0L,
            stage = "Deduplicating",
            currentItemName = "",
            currentItemStatus = "",
            error = null
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "Deduplicating entities…", 0, 1, force = true)
        val merged = KnowledgeGraphExtractor.deduplicateEntitiesWithEmbeddings(
            context = appCtx,
            beforeEachBatch = { runnerContext.awaitResume(TASK_VISUAL_GRAPH, waitForUiIdle = false) },
            onProgress = { processed, total ->
                runnerContext.updateState(
                    task = TASK_VISUAL_GRAPH,
                    running = true,
                    paused = runnerContext.isPaused(TASK_VISUAL_GRAPH),
                    processed = processed,
                    total = total,
                    stage = "Deduplicating"
                )
                runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "Comparing entities · $processed/$total", processed, total)
            }
        )
        KnowledgeGraphEvents.notifyChanged()
        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            processed = 1,
            total = 1,
            stage = "Deduplication complete",
            currentItemName = "",
            currentItemStatus = "Merged $merged duplicates"
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "Merged $merged duplicates", 1, 1, force = true)
        return null
    }

    private suspend fun syncEligibleMediaForGraph(
        appCtx: android.content.Context,
        mediaStore: MediaKnowledgeStore,
        knowledgeModelId: String
    ) {
        val kbConfig = com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings.load(appCtx)
        if (!com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isMediaKnowledgeEnabled(kbConfig)) return
        val eligibleMedia = runCatching {
            com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.countEligibleMediaForKnowledge(appCtx, kbConfig)
        }.getOrDefault(0)
        if (eligibleMedia <= 0) return
        val alreadySynthesized = runCatching {
            mediaStore.listIndexedDocuments(
                modelId = knowledgeModelId,
                onlyFilesAndNotes = false,
                limit = Int.MAX_VALUE
            ).count {
                com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isSynthesizedMediaFingerprint(it.fileFingerprint)
            }
        }.getOrDefault(0)
        if (alreadySynthesized >= eligibleMedia) return
        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            paused = false,
            processed = 0,
            total = eligibleMedia,
            stage = "Preparing media",
            currentItemName = "",
            currentItemStatus = "",
            error = null
        )
        var evaluated = 0
        runCatching {
            com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.indexEligibleMediaIntoKnowledgeStore(
                context = appCtx,
                rescanAll = false,
                beforeEachItem = {
                    currentCoroutineContext().ensureActive()
                    runnerContext.awaitResume(TASK_VISUAL_GRAPH)
                    runnerContext.awaitThermalCooldown(task = TASK_VISUAL_GRAPH, delayMs = 10_000L)
                    runnerContext.awaitMemoryHeadroom(TASK_VISUAL_GRAPH)
                },
                onItemOutcome = { itemName, _, _ ->
                    evaluated++
                    runnerContext.updateState(
                        task = TASK_VISUAL_GRAPH,
                        running = true,
                        paused = runnerContext.isPaused(TASK_VISUAL_GRAPH),
                        processed = evaluated.coerceAtMost(eligibleMedia),
                        total = maxOf(eligibleMedia, evaluated),
                        stage = "Preparing media",
                        currentItemName = itemName
                    )
                }
            )
        }.onFailure { err ->
            if (err is CancellationException) throw err
            Log.w(TAG, "Incremental media synthesis before graph run skipped: ${err.message}")
        }
    }

    private fun loadEligibleGraphDocuments(
        appCtx: android.content.Context,
        store: MediaKnowledgeStore,
        knowledgeModelId: String
    ): List<com.amresalehin.emre.ai.embeddings.IndexedKnowledgeDoc> {
        val kbConfig = com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings.load(appCtx)
        val includeMedia = com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isMediaKnowledgeEnabled(kbConfig)
        val rawDocs = store.listIndexedDocuments(
            modelId = knowledgeModelId,
            onlyFilesAndNotes = !includeMedia,
            limit = Int.MAX_VALUE
        ).ifEmpty {
            store.listIndexedDocuments(
                modelId = null,
                onlyFilesAndNotes = !includeMedia,
                limit = Int.MAX_VALUE
            )
        }
        if (!includeMedia) return rawDocs
        return rawDocs.filter { doc ->
            doc.mediaUri.startsWith("file://", ignoreCase = true) ||
                doc.mediaUri.startsWith("note://", ignoreCase = true) ||
                com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isSynthesizedMediaFingerprint(doc.fileFingerprint)
        }
    }

    companion object {
        private const val TAG = "ConnectionsIndexingRunner"
    }
}

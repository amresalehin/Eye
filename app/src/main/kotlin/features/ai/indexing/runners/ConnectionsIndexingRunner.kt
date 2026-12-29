package com.amresalehin.emre.ai.indexing.runners

import android.util.Log
import com.amresalehin.emre.AppNotifications
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_VISUAL_GRAPH
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.VISUAL_GRAPH_MODE_DEDUPE
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.VISUAL_GRAPH_MODE_ENRICH
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.VISUAL_GRAPH_MODE_GLINER_DOWNLOAD
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.VISUAL_GRAPH_MODE_GLINER_REMOVE
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.VISUAL_GRAPH_MODE_REBUILD
import com.amresalehin.emre.ai.connections.GlinerOnnxNerEngine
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
 * Executes Visual Knowledge Graph maintenance tasks: heuristic rebuild, LLM enrichment,
 * entity deduplication, and GLiNER ONNX NER model download/removal.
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
                VISUAL_GRAPH_MODE_GLINER_REMOVE -> runGlinerRemove()
                VISUAL_GRAPH_MODE_GLINER_DOWNLOAD -> runGlinerDownload()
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
        val docs = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
            mediaStore.listIndexedDocuments(
                modelId = profile.knowledgeModelId,
                onlyFilesAndNotes = true,
                limit = Int.MAX_VALUE
            )
        }
        if (docs.isEmpty()) {
            runnerContext.updateState(
                task = TASK_VISUAL_GRAPH,
                running = true,
                paused = false,
                processed = 0,
                total = 0,
                failed = 0,
                bytes = 0L,
                bytesTotal = 0L,
                stage = "Rebuild complete",
                currentItemName = "",
                currentItemStatus = "No indexed documents",
                error = null
            )
            runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "No indexed documents", 0, 0, force = true)
            return null
        }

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

        val aiAvailable = ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)
        var addedTotal = 0
        var aiDocCount = 0
        for ((index, doc) in docs.withIndex()) {
            currentCoroutineContext().ensureActive()
            runnerContext.awaitResume(TASK_VISUAL_GRAPH)
            runnerContext.awaitThermalCooldown(task = TASK_VISUAL_GRAPH, delayMs = 10_000L)
            if (aiAvailable && !KnowledgeGraphExtractor.isSourceEnriched(appCtx, doc.mediaUri, doc.fileFingerprint)) {
                val res = UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                    UiResponsivenessCoordinator.withBackgroundPriority {
                        KnowledgeGraphExtractor.enrichSource(
                            context = appCtx,
                            sourceUri = doc.mediaUri,
                            docTitle = doc.title,
                            beforeEachChunk = { runnerContext.awaitResume(TASK_VISUAL_GRAPH) }
                        )
                    }
                }
                addedTotal += res.triplesAdded
                if (res.usedLlm) aiDocCount++
                if (res.shouldMarkEnriched) {
                    KnowledgeGraphExtractor.markSourceEnriched(appCtx, doc.mediaUri, doc.fileFingerprint)
                }
            } else {
                val text = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                    mediaStore.getDocumentFullText(doc.mediaUri, modelId = profile.knowledgeModelId)
                }
                if (!text.isNullOrBlank()) {
                    addedTotal += withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                        UiResponsivenessCoordinator.withBackgroundPriority {
                            KnowledgeGraphExtractor.ingestHeuristicTriples(
                                context = appCtx,
                                sourceUri = doc.mediaUri,
                                docTitle = doc.title,
                                sourceText = text
                            )
                        }
                    }
                }
            }
            val processed = index + 1
            runnerContext.updateState(
                task = TASK_VISUAL_GRAPH,
                running = true,
                paused = runnerContext.isPaused(TASK_VISUAL_GRAPH),
                processed = processed,
                total = docs.size,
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
            processed = 0,
            total = 0,
            stage = "Linking similar documents",
            currentItemName = ""
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "Linking similar documents…", -1, 0, force = true)
        runnerContext.awaitResume(TASK_VISUAL_GRAPH)
        val similarLinks = KnowledgeGraphExtractor.linkSemanticallySimilarDocuments(appCtx)
        val consolidation = runCatching { IntelligentLinkEngine.runConsolidationPass(appCtx) }.getOrNull()
        KnowledgeGraphEvents.notifyChanged()

        val epCount = consolidation?.eventsSynthesized ?: 0
        val sugCount = consolidation?.suggestionsAdded ?: 0
        val summary = buildString {
            append(if (aiDocCount > 0) "$addedTotal AI links ($aiDocCount docs)" else "$addedTotal extracted")
            append(" · $similarLinks similar")
            if (epCount > 0) append(" · $epCount episodes")
            if (sugCount > 0) append(" · $sugCount suggested")
        }
        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            processed = docs.size,
            total = docs.size,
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
        val allDocs = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
            MediaKnowledgeStore.getInstance(appCtx).listIndexedDocuments(
                modelId = profile.knowledgeModelId,
                onlyFilesAndNotes = true,
                limit = Int.MAX_VALUE
            )
        }
        val docs = allDocs.filterNot { doc ->
            KnowledgeGraphExtractor.isSourceEnriched(appCtx, doc.mediaUri, doc.fileFingerprint)
        }
        if (docs.isEmpty()) {
            val summary = if (allDocs.isEmpty()) "No indexed documents" else "All ${allDocs.size} documents already enriched"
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

        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            paused = false,
            processed = 0,
            total = docs.size,
            failed = 0,
            bytes = 0L,
            bytesTotal = 0L,
            stage = "Enriching",
            currentItemName = "",
            currentItemStatus = "",
            error = null
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "Preparing ${docs.size} documents", 0, docs.size, force = true)

        var addedTotal = 0
        var llmHits = 0
        var failedCount = 0
        for ((index, doc) in docs.withIndex()) {
            currentCoroutineContext().ensureActive()
            runnerContext.awaitResume(TASK_VISUAL_GRAPH)
            runnerContext.awaitThermalCooldown(task = TASK_VISUAL_GRAPH, delayMs = 10_000L)
            val result = UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                UiResponsivenessCoordinator.withBackgroundPriority {
                    KnowledgeGraphExtractor.enrichSource(
                        context = appCtx,
                        sourceUri = doc.mediaUri,
                        docTitle = doc.title,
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
            val processed = index + 1
            runnerContext.updateState(
                task = TASK_VISUAL_GRAPH,
                running = true,
                paused = runnerContext.isPaused(TASK_VISUAL_GRAPH),
                processed = processed,
                total = docs.size,
                failed = failedCount,
                stage = "Enriching",
                currentItemName = doc.title,
                currentItemStatus = result.message
            )
            runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "${doc.title} · $processed/${docs.size}", processed, docs.size)
        }

        KnowledgeGraphEvents.notifyChanged()
        val summary = when {
            llmHits > 0 && failedCount > 0 ->
                "Enriched $llmHits/${docs.size} · $addedTotal links · $failedCount AI failed"
            llmHits > 0 ->
                "Enriched $llmHits/${docs.size} · $addedTotal links"
            failedCount > 0 ->
                "AI failed on $failedCount/${docs.size} · $addedTotal local links"
            else ->
                "Local pass on ${docs.size} · $addedTotal links"
        }
        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            processed = docs.size,
            total = docs.size,
            failed = failedCount,
            stage = "Enrichment complete",
            currentItemName = "",
            currentItemStatus = summary
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", summary, docs.size, docs.size, force = true)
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

    private suspend fun runGlinerRemove(): String? {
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
            stage = "Removing GLiNER",
            currentItemName = "",
            currentItemStatus = "",
            error = null
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "Removing GLiNER model…", 0, 1, force = true)
        runnerContext.awaitResume(TASK_VISUAL_GRAPH)
        val removed = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) { GlinerOnnxNerEngine.deleteModel(appCtx) }
        if (!removed) return "Could not remove GLiNER model"

        KnowledgeGraphEvents.notifyChanged()
        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            processed = 1,
            total = 1,
            bytes = 0L,
            bytesTotal = 0L,
            stage = "GLiNER removed",
            currentItemName = "",
            currentItemStatus = "GLiNER model removed"
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "GLiNER model removed", 1, 1, force = true)
        return null
    }

    private suspend fun runGlinerDownload(): String? {
        val appCtx = runnerContext.appContext
        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            paused = false,
            processed = 0,
            total = 100,
            failed = 0,
            bytes = 0L,
            bytesTotal = 0L,
            stage = "Downloading GLiNER",
            currentItemName = "",
            currentItemStatus = "",
            error = null
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "Downloading GLiNER…", 0, 100, force = true)
        val result = GlinerOnnxNerEngine.downloadModel(
            context = appCtx,
            awaitIfResumed = { runnerContext.awaitResume(TASK_VISUAL_GRAPH, waitForUiIdle = false) },
            onProgress = { downloaded, totalBytes ->
                val pct = if (totalBytes > 0L) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                runnerContext.updateState(
                    task = TASK_VISUAL_GRAPH,
                    running = true,
                    paused = runnerContext.isPaused(TASK_VISUAL_GRAPH),
                    processed = pct,
                    total = 100,
                    stage = "Downloading GLiNER",
                    bytes = downloaded,
                    bytesTotal = totalBytes
                )
                val sizeText = if (totalBytes > 0L) {
                    "${AppNotifications.formatCompactBytes(downloaded)} / ${AppNotifications.formatCompactBytes(totalBytes)}"
                } else {
                    AppNotifications.formatCompactBytes(downloaded)
                }
                runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", sizeText, pct, 100)
            }
        )
        val error = result.exceptionOrNull()
        if (error != null) throw error

        KnowledgeGraphEvents.notifyChanged()
        runnerContext.updateState(
            task = TASK_VISUAL_GRAPH,
            running = true,
            processed = 100,
            total = 100,
            stage = "GLiNER ready",
            currentItemName = "",
            currentItemStatus = "GLiNER NER ready for offline indexing"
        )
        runnerContext.postProgress(TASK_VISUAL_GRAPH, "Graph", "GLiNER ready", 100, 100, force = true)
        return null
    }

    companion object {
        private const val TAG = "ConnectionsIndexingRunner"
    }
}

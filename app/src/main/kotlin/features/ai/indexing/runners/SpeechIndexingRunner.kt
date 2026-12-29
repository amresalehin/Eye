package com.amresalehin.emre.ai.indexing.runners

import android.util.Log
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_SPEECH
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.speech.SpeechToTextEngine
import com.amresalehin.emre.ai.speech.SpeechToTextSettings
import com.amresalehin.emre.notes.KnowledgeLinkEvents
import com.amresalehin.emre.notes.KnowledgeUri
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.yield

/**
 * Discovers audio files across configured knowledge roots and transcribes/indexes them
 * via [UnifiedKnowledgeIndexer].
 */
internal class SpeechIndexingRunner(
    private val runnerContext: IndexingRunnerContext
) {
    suspend fun run(
        rescanAll: Boolean,
        retryFailedOnly: Boolean
    ): String? {
        val appCtx = runnerContext.appContext
        val config = SpeechToTextSettings.current(appCtx)
        val fullStorage = KnowledgeVaultManager.resolveFullExternalStorageRoot()

        val availableRoots = buildList {
            KnowledgeVaultManager.getAllKnowledgeRoots(appCtx).forEach { (root, _) ->
                if (fullStorage != null && root.absolutePath == fullStorage.absolutePath) {
                    val children = root.listFiles()
                        ?.filter {
                            it.isDirectory && it.canRead() && !it.name.startsWith(".") &&
                                !UnifiedKnowledgeIndexer.isIgnoredDirectoryName(it.name)
                        }
                        ?.sortedBy { it.name.lowercase() }
                        .orEmpty()
                    if (children.isEmpty()) add(root) else addAll(children)
                } else if (root.exists() && root.isDirectory && root.canRead()) {
                    add(root)
                }
            }
        }.distinctBy { it.absolutePath }

        val configuredFolders = config.audioTranscriptionFolders
            .filter { path -> availableRoots.any { it.absolutePath == path } }
            .toSet()
        val roots = if (configuredFolders.isEmpty()) {
            availableRoots
        } else {
            availableRoots.filter { it.absolutePath in configuredFolders }
        }

        val audioFiles = roots.asSequence()
            .flatMap { root ->
                root.walkTopDown()
                    .onEnter { dir -> !UnifiedKnowledgeIndexer.isIgnoredDirectoryName(dir.name) }
                    .filter { file ->
                        file.isFile && file.extension.lowercase() in SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS
                    }
            }
            .distinctBy { it.absolutePath }
            .toList()

        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val initiallyFailedUris = if (retryFailedOnly) {
            runCatching { knowledgeStore.getFailedHashes(profile.knowledgeModelId).keys }
                .getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val targetFiles = if (retryFailedOnly) {
            audioFiles.filter { file -> KnowledgeUri.forFile(file.absolutePath) in initiallyFailedUris }
        } else {
            audioFiles
        }

        runnerContext.updateState(
            task = TASK_SPEECH,
            running = true,
            paused = runnerContext.isPaused(TASK_SPEECH),
            processed = 0,
            total = targetFiles.size,
            failed = 0,
            bytes = 0L,
            bytesTotal = 0L,
            stage = "Transcribing",
            currentItemName = "",
            currentItemStatus = "",
            error = null
        )
        runnerContext.postProgress(
            TASK_SPEECH,
            "Speech",
            if (targetFiles.isEmpty()) "No audio files" else "0 / ${targetFiles.size}",
            0,
            targetFiles.size,
            force = true
        )

        if (targetFiles.isEmpty()) {
            val message = if (retryFailedOnly) {
                "No failed audio files to retry"
            } else {
                "No audio files in selected folders"
            }
            runnerContext.updateState(
                task = TASK_SPEECH,
                running = true,
                processed = 0,
                total = 0,
                failed = 0,
                stage = "Complete",
                currentItemStatus = message
            )
            return null
        }

        val vaultRoot = KnowledgeVaultManager.resolveVaultRoot(appCtx)
        var indexed = 0
        var skipped = 0
        var failedCount = 0
        val failedPaths = mutableSetOf<String>()

        try {
            targetFiles.forEachIndexed { index, file ->
                runnerContext.awaitResume(TASK_SPEECH)
                currentCoroutineContext().ensureActive()
                runnerContext.awaitThermalCooldown(task = TASK_SPEECH, delayMs = 10_000L)
                runnerContext.awaitMemoryHeadroom(TASK_SPEECH)
                try {
                    val inVault = UnifiedKnowledgeIndexer.isPathInsideRoot(file.absolutePath, vaultRoot.absolutePath)
                    val outcome = UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                        UiResponsivenessCoordinator.withBackgroundPriority {
                            UnifiedKnowledgeIndexer.indexSingleFileOutcome(
                                context = appCtx,
                                file = file,
                                isVaultRoot = inVault,
                                forceAudioTranscription = true,
                                rescanAll = rescanAll || retryFailedOnly
                            )
                        }
                    }
                    when (outcome) {
                        UnifiedKnowledgeIndexer.FileIndexOutcome.INDEXED -> indexed++
                        UnifiedKnowledgeIndexer.FileIndexOutcome.SKIPPED_UNCHANGED -> skipped++
                        UnifiedKnowledgeIndexer.FileIndexOutcome.FAILED -> {
                            failedCount++
                            failedPaths += file.absolutePath
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    if (error is OutOfMemoryError) {
                        runCatching { com.amresalehin.emre.ai.speech.NemoOnnxAsrEngine.close() }
                        runCatching { com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder.close() }
                    }
                    failedCount++
                    failedPaths += file.absolutePath
                    Log.w(TAG, "Speech transcription failed for ${file.name}: ${error.message}", error)
                }

                val processed = index + 1
                runnerContext.updateState(
                    task = TASK_SPEECH,
                    running = true,
                    paused = runnerContext.isPaused(TASK_SPEECH),
                    processed = processed,
                    total = targetFiles.size,
                    failed = failedCount,
                    stage = "Transcribing",
                    currentItemName = file.name
                )
                runnerContext.refreshWakeLockLease()
                runnerContext.postProgress(
                    TASK_SPEECH,
                    "Speech",
                    "$processed / ${targetFiles.size}",
                    processed,
                    targetFiles.size,
                    force = processed == targetFiles.size
                )
                yield()
            }
        } finally {
            runCatching { com.amresalehin.emre.ai.speech.NemoOnnxAsrEngine.close() }
            runCatching { com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder.close() }
        }

        if (indexed > 0) {
            KnowledgeLinkEvents.notifyChanged()
        }
        val failedUris = runCatching {
            knowledgeStore.getFailedHashes(profile.knowledgeModelId).keys
        }.getOrDefault(emptySet())
        val failedFiles = targetFiles.filter { file ->
            KnowledgeUri.forFile(file.absolutePath) in failedUris || file.absolutePath in failedPaths
        }
        val reportedFailed = maxOf(failedCount, failedFiles.size)
        val summary = if (retryFailedOnly) {
            "Retried ${targetFiles.size} failed files · indexed $indexed" +
                (if (reportedFailed > 0) " · $reportedFailed still failing" else "")
        } else {
            "Indexed $indexed of ${targetFiles.size}" +
                (if (skipped > 0) " · $skipped unchanged/skipped" else "") +
                (if (reportedFailed > 0) " · $reportedFailed failed" else "")
        }
        runnerContext.updateState(
            task = TASK_SPEECH,
            running = true,
            processed = targetFiles.size,
            total = targetFiles.size,
            failed = reportedFailed,
            stage = "Complete",
            currentItemName = "",
            currentItemStatus = summary
        )
        runnerContext.postProgress(
            TASK_SPEECH,
            "Speech",
            "${targetFiles.size} / ${targetFiles.size}",
            targetFiles.size,
            targetFiles.size,
            force = true
        )
        return null
    }

    companion object {
        private const val TAG = "SpeechIndexingRunner"
    }
}

package com.amresalehin.emregallery.files.explorer

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Background transfer queue manager for File Explorer operations (Copy, Move, Delete,
 * Recycle Bin, ZIP Compress, Archive Extract). Runs on a dedicated IO scope decoupled
 * from Compose lifecycles, drives [FileTransferService] foreground notifications,
 * reports live byte/item progress, supports cancellation, and suspends cleanly on
 * interactive [ConflictPolicy.ASK] decisions.
 */
object FileTransferManager {

    private data class QueuedTransfer(
        val id: String,
        val kind: FileTransferKind,
        val label: String,
        val appContext: Context,
        val block: suspend (
            onProgress: (FileTransferProgress) -> Unit,
            onConflict: suspend (FileConflictInfo) -> ConflictDecision
        ) -> FileOperationResult,
        val onComplete: ((FileOperationResult) -> Unit)? = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = ConcurrentLinkedQueue<QueuedTransfer>()
    private val lock = Any()

    private val _state = MutableStateFlow(TransferQueueState())
    val state: StateFlow<TransferQueueState> = _state.asStateFlow()

    @Volatile
    private var activeRunnerJob: Job? = null

    @Volatile
    private var pendingConflictDeferred: CompletableDeferred<ConflictDecision>? = null

    fun enqueuePaste(
        context: Context,
        clipboard: FileClipboard,
        destinationDirPath: String,
        defaultPolicy: ConflictPolicy = ConflictPolicy.ASK,
        onComplete: ((FileOperationResult) -> Unit)? = null
    ) {
        val kind = if (clipboard.operation == ClipboardOperation.COPY) {
            FileTransferKind.COPY
        } else {
            FileTransferKind.MOVE
        }
        val count = clipboard.sourcePaths.size
        val label = "${kind.label} $count ${if (count == 1) "item" else "items"}"
        enqueueInternal(
            context = context,
            kind = kind,
            label = label,
            onComplete = onComplete
        ) { onProgress, onConflict ->
            FileExplorerEngine.pasteClipboardSuspend(
                clipboard = clipboard,
                destinationDirPath = destinationDirPath,
                defaultPolicy = defaultPolicy,
                onProgress = { itemName, done, total, bytesDone, totalBytes ->
                    onProgress(
                        FileTransferProgress(
                            jobId = "",
                            kind = kind,
                            label = label,
                            currentItemName = itemName,
                            completedItems = done,
                            totalItems = total,
                            bytesTransferred = bytesDone,
                            totalBytes = totalBytes
                        )
                    )
                },
                onConflict = onConflict
            )
        }
    }

    fun enqueueDelete(
        context: Context,
        paths: List<String>,
        onComplete: ((FileOperationResult) -> Unit)? = null
    ) {
        val label = "Deleting ${paths.size} ${if (paths.size == 1) "item" else "items"}"
        enqueueInternal(
            context = context,
            kind = FileTransferKind.DELETE,
            label = label,
            onComplete = onComplete
        ) { onProgress, _ ->
            FileExplorerEngine.deletePathsSuspend(paths) { itemName, done, total ->
                onProgress(
                    FileTransferProgress(
                        jobId = "",
                        kind = FileTransferKind.DELETE,
                        label = label,
                        currentItemName = itemName,
                        completedItems = done,
                        totalItems = total
                    )
                )
            }
        }
    }

    fun enqueueMoveToTrash(
        context: Context,
        paths: List<String>,
        onComplete: ((FileOperationResult) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val label = "Moving ${paths.size} ${if (paths.size == 1) "item" else "items"} to Trash"
        enqueueInternal(
            context = appCtx,
            kind = FileTransferKind.TRASH,
            label = label,
            onComplete = onComplete
        ) { onProgress, _ ->
            onProgress(
                FileTransferProgress(
                    jobId = "",
                    kind = FileTransferKind.TRASH,
                    label = label,
                    completedItems = 0,
                    totalItems = paths.size
                )
            )
            FileExplorerToolsEngine.moveToTrash(appCtx, paths)
        }
    }

    fun enqueueCompressZip(
        context: Context,
        sourcePaths: List<String>,
        destinationZipPath: String,
        onComplete: ((FileOperationResult) -> Unit)? = null
    ) {
        val label = "Compressing ${sourcePaths.size} ${if (sourcePaths.size == 1) "item" else "items"}"
        enqueueInternal(
            context = context,
            kind = FileTransferKind.COMPRESS,
            label = label,
            onComplete = onComplete
        ) { onProgress, _ ->
            FileExplorerEngine.compressToZipSuspend(sourcePaths, destinationZipPath) { itemName, done, total ->
                onProgress(
                    FileTransferProgress(
                        jobId = "",
                        kind = FileTransferKind.COMPRESS,
                        label = label,
                        currentItemName = itemName,
                        completedItems = done,
                        totalItems = total
                    )
                )
            }
        }
    }

    fun enqueueExtractZip(
        context: Context,
        zipPath: String,
        destinationParentPath: String,
        onComplete: ((FileOperationResult) -> Unit)? = null
    ) {
        val label = "Extracting archive"
        enqueueInternal(
            context = context,
            kind = FileTransferKind.EXTRACT,
            label = label,
            onComplete = onComplete
        ) { onProgress, _ ->
            FileExplorerEngine.extractZipSuspend(zipPath, destinationParentPath) { itemName, extracted ->
                onProgress(
                    FileTransferProgress(
                        jobId = "",
                        kind = FileTransferKind.EXTRACT,
                        label = label,
                        currentItemName = itemName,
                        completedItems = extracted,
                        totalItems = 0
                    )
                )
            }
        }
    }

    fun resolveConflict(decision: ConflictDecision) {
        val deferred = pendingConflictDeferred
        pendingConflictDeferred = null
        _state.update { it.copy(pendingConflict = null) }
        deferred?.complete(decision)
    }

    fun cancelActiveJob() {
        val deferred = pendingConflictDeferred
        pendingConflictDeferred = null
        deferred?.cancel()
        activeRunnerJob?.cancel()
        _state.update { it.copy(pendingConflict = null) }
    }

    fun clearLastResult() {
        _state.update { it.copy(lastCompletedResult = null) }
    }

    private fun enqueueInternal(
        context: Context,
        kind: FileTransferKind,
        label: String,
        onComplete: ((FileOperationResult) -> Unit)?,
        block: suspend (
            onProgress: (FileTransferProgress) -> Unit,
            onConflict: suspend (FileConflictInfo) -> ConflictDecision
        ) -> FileOperationResult
    ) {
        val appCtx = context.applicationContext
        val item = QueuedTransfer(
            id = UUID.randomUUID().toString(),
            kind = kind,
            label = label,
            appContext = appCtx,
            block = block,
            onComplete = onComplete
        )
        synchronized(lock) {
            queue.add(item)
            _state.update { it.copy(queuedCount = queue.size) }
            if (activeRunnerJob == null || activeRunnerJob?.isActive != true) {
                startNextLocked(appCtx)
            }
        }
    }

    private fun startNextLocked(appContext: Context) {
        val next = queue.poll()
        if (next == null) {
            _state.update { it.copy(activeJob = null, queuedCount = 0, pendingConflict = null) }
            stopForegroundService(appContext)
            return
        }

        startForegroundService(appContext)
        _state.update {
            it.copy(
                activeJob = FileTransferProgress(
                    jobId = next.id,
                    kind = next.kind,
                    label = next.label
                ),
                queuedCount = queue.size,
                pendingConflict = null
            )
        }

        activeRunnerJob = scope.launch {
            val result = try {
                next.block(
                    { progress ->
                        _state.update {
                            it.copy(activeJob = progress.copy(jobId = next.id))
                        }
                    },
                    { conflictInfo ->
                        val deferred = CompletableDeferred<ConflictDecision>()
                        pendingConflictDeferred = deferred
                        _state.update { it.copy(pendingConflict = conflictInfo) }
                        try {
                            deferred.await()
                        } finally {
                            if (pendingConflictDeferred === deferred) {
                                pendingConflictDeferred = null
                            }
                            _state.update { it.copy(pendingConflict = null) }
                        }
                    }
                )
            } catch (_: CancellationException) {
                FileOperationResult(0, 1, "${next.kind.label} cancelled")
            } catch (t: Throwable) {
                FileOperationResult(0, 1, "${next.kind.label} failed: ${t.message}")
            }

            if (result.affectedPaths.isNotEmpty()) {
                FileExplorerEngine.notifyMediaScanner(next.appContext, result.affectedPaths)
            }
            _state.update { it.copy(lastCompletedResult = result) }
            next.onComplete?.invoke(result)

            synchronized(lock) {
                startNextLocked(next.appContext)
            }
        }
    }

    private fun startForegroundService(context: Context) {
        runCatching {
            val intent = Intent(context, FileTransferService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }

    private fun stopForegroundService(context: Context) {
        runCatching {
            val intent = Intent(context, FileTransferService::class.java)
            context.stopService(intent)
        }
    }
}

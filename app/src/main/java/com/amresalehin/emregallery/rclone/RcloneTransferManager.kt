package com.amresalehin.emregallery.rclone

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates background Rclone transfers (`copy`, `sync`, `bisync`, `download`)
 * with [RcloneTransferService] foreground notifications and live `core/stats` polling.
 */
object RcloneTransferManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val groupSeq = AtomicLong(1L)

    private val _state = MutableStateFlow(RcloneTransferUiState())
    val state: StateFlow<RcloneTransferUiState> = _state.asStateFlow()

    @Volatile
    private var pollJob: Job? = null

    fun startDownloadFile(
        context: Context,
        remoteName: String,
        remotePath: String,
        localDestDir: File,
        fileName: String,
        onFinished: ((Result<String>) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val group = "emre_rclone_${groupSeq.getAndIncrement()}"
        val label = "Downloading $fileName"
        localDestDir.mkdirs()

        launchTrackedTransfer(
            context = appCtx,
            label = label,
            mode = RcloneTransferMode.DOWNLOAD,
            group = group,
            startRpc = {
                RcloneEngine.copyFile(
                    context = appCtx,
                    srcFs = RcloneEngine.normalizeRemoteFs(remoteName),
                    srcRemote = remotePath,
                    dstFs = localDestDir.absolutePath,
                    dstRemote = fileName,
                    async = true,
                    group = group
                )
            },
            successMessage = "Saved $fileName",
            onFinished = onFinished
        )
    }

    fun startFolderTransfer(
        context: Context,
        mode: RcloneTransferMode,
        localFolder: String,
        remoteFsPath: String,
        direction: RcloneTaskDirection = RcloneTaskDirection.UPLOAD,
        resync: Boolean = false,
        onFinished: ((Result<String>) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val group = "emre_rclone_${groupSeq.getAndIncrement()}"
        val localName = File(localFolder).name.ifBlank { localFolder }
        val isDownload = direction == RcloneTaskDirection.DOWNLOAD || mode == RcloneTransferMode.DOWNLOAD
        val label = when {
            mode == RcloneTransferMode.BISYNC || direction == RcloneTaskDirection.BIDIRECTIONAL ->
                "Bisync: $localName ⇄ $remoteFsPath"
            isDownload -> "${mode.label}: $remoteFsPath → $localName"
            else -> "${mode.label}: $localName → $remoteFsPath"
        }

        launchTrackedTransfer(
            context = appCtx,
            label = label,
            mode = mode,
            group = group,
            startRpc = {
                when {
                    mode == RcloneTransferMode.BISYNC || direction == RcloneTaskDirection.BIDIRECTIONAL ->
                        RcloneEngine.bisync(appCtx, localFolder, remoteFsPath, resync = resync, async = true, group = group)
                    isDownload && mode == RcloneTransferMode.SYNC ->
                        RcloneEngine.sync(appCtx, remoteFsPath, localFolder, async = true, group = group)
                    isDownload ->
                        RcloneEngine.copy(appCtx, remoteFsPath, localFolder, async = true, group = group)
                    mode == RcloneTransferMode.SYNC ->
                        RcloneEngine.sync(appCtx, localFolder, remoteFsPath, async = true, group = group)
                    else ->
                        RcloneEngine.copy(appCtx, localFolder, remoteFsPath, async = true, group = group)
                }
            },
            successMessage = "${mode.label} completed",
            onFinished = onFinished
        )
    }

    private fun launchTrackedTransfer(
        context: Context,
        label: String,
        mode: RcloneTransferMode,
        group: String,
        startRpc: suspend () -> Result<Long?>,
        successMessage: String,
        onFinished: ((Result<String>) -> Unit)?
    ) {
        pollJob?.cancel()
        pollJob = scope.launch {
            val startResult = startRpc()
            val jobId = startResult.getOrElse { err ->
                val msg = err.message ?: "Transfer failed to start"
                _state.value = RcloneTransferUiState(activeTransfer = null, lastStatusMessage = msg)
                onFinished?.invoke(Result.failure(err))
                return@launch
            }

            if (jobId == null) {
                _state.value = RcloneTransferUiState(activeTransfer = null, lastStatusMessage = successMessage)
                onFinished?.invoke(Result.success(successMessage))
                return@launch
            }

            _state.value = RcloneTransferUiState(
                activeTransfer = RcloneActiveTransfer(
                    jobId = jobId,
                    group = group,
                    label = label,
                    mode = mode
                ),
                lastStatusMessage = null
            )
            startForegroundServiceSafe(context)

            while (true) {
                val stats = RcloneEngine.getStats(context, group).getOrNull()
                if (stats != null) {
                    val current = _state.value.activeTransfer
                    if (current != null && current.jobId == jobId) {
                        _state.value = _state.value.copy(
                            activeTransfer = current.copy(
                                bytes = stats.bytes,
                                totalBytes = stats.totalBytes,
                                speedBytesPerSec = stats.speed,
                                transfers = stats.transfers,
                                totalTransfers = stats.totalTransfers,
                                errors = stats.errors,
                                etaSec = stats.etaSec
                            )
                        )
                    }
                }

                val status = RcloneEngine.getJobStatus(context, jobId).getOrNull()
                if (status != null && status.finished) {
                    if (status.success) {
                        _state.value = RcloneTransferUiState(
                            activeTransfer = null,
                            lastStatusMessage = successMessage
                        )
                        onFinished?.invoke(Result.success(successMessage))
                    } else {
                        val errMsg = status.error ?: "${mode.label} failed"
                        _state.value = RcloneTransferUiState(
                            activeTransfer = null,
                            lastStatusMessage = errMsg
                        )
                        onFinished?.invoke(Result.failure(IllegalStateException(errMsg)))
                    }
                    break
                }
                delay(500L)
            }
        }
    }

    fun cancelActiveJob(context: Context) {
        val active = _state.value.activeTransfer ?: return
        val appCtx = context.applicationContext
        scope.launch {
            RcloneEngine.stopJob(appCtx, active.jobId)
            pollJob?.cancel()
            _state.value = RcloneTransferUiState(
                activeTransfer = null,
                lastStatusMessage = "Cancelled ${active.mode.label.lowercase()}"
            )
        }
    }

    private fun startForegroundServiceSafe(context: Context) {
        runCatching {
            val intent = Intent(context, RcloneTransferService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

package com.amresalehin.emregallery.files.rclone

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

    private suspend fun dispatchFinished(
        onFinished: ((Result<String>) -> Unit)?,
        result: Result<String>
    ) {
        if (onFinished == null) return
        val dispatched = runCatching {
            withContext(Dispatchers.Main.immediate) { onFinished(result) }
            true
        }.getOrDefault(false)
        if (!dispatched) {
            onFinished(result)
        }
    }

    private suspend fun stopPreviousActiveJobIfAny(context: Context) {
        val prev = _state.value.activeTransfer ?: return
        runCatching { RcloneEngine.stopJob(context, prev.jobId) }
    }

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

    fun startDownloadFiles(
        context: Context,
        remoteName: String,
        files: List<RcloneEntry>,
        localDestDir: File,
        onFinished: ((Result<String>) -> Unit)? = null
    ) {
        if (files.isEmpty()) return
        if (files.size == 1) {
            val single = files.first()
            startDownloadFile(context, remoteName, single.path, localDestDir, single.name, onFinished)
            return
        }
        val appCtx = context.applicationContext
        localDestDir.mkdirs()

        pollJob?.cancel()
        pollJob = scope.launch {
            stopPreviousActiveJobIfAny(appCtx)
            var downloaded = 0
            var lastError: String? = null
            try {
                files.forEachIndexed { idx, entry ->
                    val group = "emre_rclone_${groupSeq.getAndIncrement()}"
                    val label = "Downloading (${idx + 1}/${files.size}) ${entry.name}"
                    val startResult = RcloneEngine.copyFile(
                        context = appCtx,
                        srcFs = RcloneEngine.normalizeRemoteFs(remoteName),
                        srcRemote = entry.path,
                        dstFs = localDestDir.absolutePath,
                        dstRemote = entry.name,
                        async = true,
                        group = group
                    )
                    val jobId = startResult.getOrElse { err ->
                        lastError = err.message ?: "Failed to download ${entry.name}"
                        return@forEachIndexed
                    }
                    if (jobId == null) {
                        downloaded++
                        return@forEachIndexed
                    }
                    _state.value = RcloneTransferUiState(
                        activeTransfer = RcloneActiveTransfer(
                            jobId = jobId,
                            group = group,
                            label = label,
                            mode = RcloneTransferMode.DOWNLOAD,
                            transfers = idx,
                            totalTransfers = files.size
                        ),
                        lastStatusMessage = null
                    )
                    startForegroundServiceSafe(appCtx)
                    val itemRes = pollJobToCompletion(appCtx, jobId, group, RcloneTransferMode.DOWNLOAD)
                    if (itemRes.isSuccess) {
                        downloaded++
                    } else {
                        lastError = itemRes.exceptionOrNull()?.message ?: "Failed to download ${entry.name}"
                    }
                }
                val summary = if (downloaded == files.size) {
                    "Downloaded $downloaded files"
                } else {
                    "Downloaded $downloaded of ${files.size} files" + (lastError?.let { " ($it)" } ?: "")
                }
                _state.value = RcloneTransferUiState(activeTransfer = null, lastStatusMessage = summary)
                if (downloaded > 0) {
                    dispatchFinished(onFinished, Result.success(summary))
                } else {
                    dispatchFinished(onFinished, Result.failure(IllegalStateException(lastError ?: "Download failed")))
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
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

        val remoteToInvalidate = if (!isDownload || mode == RcloneTransferMode.BISYNC || direction == RcloneTaskDirection.BIDIRECTIONAL) {
            remoteFsPath.substringBefore(':').takeIf { it.isNotBlank() }
        } else null

        launchTrackedTransfer(
            context = appCtx,
            label = label,
            mode = mode,
            group = group,
            invalidateRemoteOnSuccess = remoteToInvalidate,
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

    private suspend fun pollJobToCompletion(
        context: Context,
        jobId: Long,
        group: String,
        mode: RcloneTransferMode
    ): Result<Unit> {
        var consecutiveStatusFailures = 0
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

            val statusRes = RcloneEngine.getJobStatus(context, jobId)
            val status = statusRes.getOrNull()
            if (status != null) {
                consecutiveStatusFailures = 0
                if (status.finished) {
                    return if (status.success) {
                        Result.success(Unit)
                    } else {
                        val errMsg = status.error ?: "${mode.label} failed"
                        Result.failure(IllegalStateException(errMsg))
                    }
                }
            } else {
                consecutiveStatusFailures++
                if (consecutiveStatusFailures >= 3) {
                    val errMsg = statusRes.exceptionOrNull()?.message ?: "Lost connection to transfer job"
                    return Result.failure(IllegalStateException(errMsg))
                }
            }
            delay(500L)
        }
    }

    private fun launchTrackedTransfer(
        context: Context,
        label: String,
        mode: RcloneTransferMode,
        group: String,
        invalidateRemoteOnSuccess: String? = null,
        startRpc: suspend () -> Result<Long?>,
        successMessage: String,
        onFinished: ((Result<String>) -> Unit)?
    ) {
        pollJob?.cancel()
        pollJob = scope.launch {
            stopPreviousActiveJobIfAny(context)
            val startResult = startRpc()
            val jobId = startResult.getOrElse { err ->
                val msg = err.message ?: "Transfer failed to start"
                _state.value = RcloneTransferUiState(activeTransfer = null, lastStatusMessage = msg)
                dispatchFinished(onFinished, Result.failure(err))
                return@launch
            }

            if (jobId == null) {
                invalidateRemoteOnSuccess?.let {
                    RcloneEngine.invalidateDirectoryCache(it, context = context)
                }
                _state.value = RcloneTransferUiState(activeTransfer = null, lastStatusMessage = successMessage)
                dispatchFinished(onFinished, Result.success(successMessage))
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

            val pollResult = pollJobToCompletion(context, jobId, group, mode)
            if (pollResult.isSuccess) {
                invalidateRemoteOnSuccess?.let {
                    RcloneEngine.invalidateDirectoryCache(it, context = context)
                }
                _state.value = RcloneTransferUiState(
                    activeTransfer = null,
                    lastStatusMessage = successMessage
                )
                dispatchFinished(onFinished, Result.success(successMessage))
            } else {
                val err = pollResult.exceptionOrNull() ?: IllegalStateException("${mode.label} failed")
                val errMsg = err.message ?: "${mode.label} failed"
                _state.value = RcloneTransferUiState(
                    activeTransfer = null,
                    lastStatusMessage = errMsg
                )
                dispatchFinished(onFinished, Result.failure(err))
            }
        }
    }

    fun cancelActiveJob(context: Context) {
        val active = _state.value.activeTransfer ?: return
        val appCtx = context.applicationContext
        pollJob?.cancel()
        pollJob = null
        _state.value = RcloneTransferUiState(
            activeTransfer = null,
            lastStatusMessage = "Cancelled ${active.mode.label.lowercase()}"
        )
        scope.launch {
            runCatching { RcloneEngine.stopJob(appCtx, active.jobId) }
        }
    }

    private fun startForegroundServiceSafe(context: Context) {
        runCatching {
            val intent = Intent(context, RcloneTransferService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

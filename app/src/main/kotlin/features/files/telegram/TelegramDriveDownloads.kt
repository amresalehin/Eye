package com.amresalehin.emre.files.telegram

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.amresalehin.emre.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import com.amresalehin.emre.ai.documents.PdfOcrExtractor
import com.amresalehin.emre.files.converter.ConversionOptions
import com.amresalehin.emre.files.converter.ConvertFormat
import com.amresalehin.emre.files.converter.ConvertOutputMode
import com.amresalehin.emre.files.converter.FileConverterEngine
import com.amresalehin.emre.files.rclone.RcloneEngine
import com.amresalehin.emre.files.rclone.RcloneEntry
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Fast RAM-only check for an already-completed local file path (zero disk stat() syscalls).
 */
fun TelegramDriveRepository.getFastCompletedLocalPath(file: TelegramDriveItem.File): String? {
    if (file.isEncrypted || file.isSplit) return null
    return _liveThumbnailPaths.value[file.telegramFileId]?.takeIf { it.isNotEmpty() }
        ?: streamServer.getCompletedLocalPath(file.telegramFileId)
}

fun TelegramDriveRepository.registerLazyStreamUrl(file: TelegramDriveItem.File): String? {
    if (file.isEncrypted || file.isSplit) return null
    val effectiveMime = file.mimeType.ifBlank { TelegramDriveFileUtils.getMimeType(file.name) }
    // Pure RAM lookup only (never run File.exists()/length() across 400 siblings on the main thread).
    val fastPath = getFastCompletedLocalPath(file)
    if (fastPath != null) {
        return streamServer.registerLocalFile(File(fastPath), effectiveMime, file.name)
    }
    if (file.telegramFileId > 0) {
        return streamServer.registerTdlibStream(
            fileId = file.telegramFileId,
            totalSize = file.size,
            mimeType = effectiveMime,
            fileName = file.name,
            chatId = file.parentChatId,
            messageId = file.id,
            priority = 16
        )
    }
    return null
}

/**
 * Quietly prefetches +/-2 adjacent photos at background priority (24) while viewing Telegram media
 * so swiping left/right between photos is instantaneous from local disk.
 */
fun TelegramDriveRepository.prefetchNeighborMedia(
    centerFile: TelegramDriveItem.File,
    siblingMedia: List<TelegramDriveItem.File>
) {
    if (!gateway.isAvailable || siblingMedia.size <= 1) return
    val idx = siblingMedia.indexOfFirst { it.id == centerFile.id && it.parentChatId == centerFile.parentChatId }
    if (idx < 0) return
    val neighborOffsets = intArrayOf(1, -1, 2, -2)
    for (offset in neighborOffsets) {
        val target = siblingMedia.getOrNull(idx + offset) ?: continue
        if (target.isEncrypted || target.isSplit || !target.isImage) continue
        if (target.telegramFileId <= 0) continue
        if (getFastCompletedLocalPath(target) != null) continue
        if (target.size > 15L * 1024L * 1024L) continue
        gateway.send(TdApi.DownloadFile(target.telegramFileId, 24, 0L, 0L, false)) { res ->
            if (res is TdApi.File) {
                streamServer.notifyFileUpdate(res)
                if (res.local.isDownloadingCompleted && res.local.path.isNotEmpty()) {
                    publishCompletedFile(res)
                }
            }
        }
    }
}

fun TelegramDriveRepository.prepareStreamUrl(
    file: TelegramDriveItem.File,
    onError: (String) -> Unit = {},
    onReady: (String) -> Unit
) {
    if (file.isEncrypted) {
        onError("Encrypted Vault files must be decrypted locally before playback.")
        return
    }
    val effectiveMime = file.mimeType.ifBlank { TelegramDriveFileUtils.getMimeType(file.name) }
    if (file.isSplit && !file.splitGroupId.isNullOrEmpty()) {
        clearPendingThumbnails()
        scope.launch {
            val parts = database.getSplitPartsSync(file.splitGroupId)
                .sortedBy { it.partIndex }
                .filter { it.telegramFileId > 0 && it.size > 0L }
            if (parts.isEmpty()) {
                onError("Split file parts unavailable for streaming.")
                return@launch
            }
            var offset = 0L
            val ranges = parts.map { part ->
                TelegramStreamServer.StreamSource.SplitPartRange(
                    fileId = part.telegramFileId,
                    startOffset = offset,
                    length = part.size
                ).also { offset += part.size }
            }
            val totalSplitSize = offset.coerceAtLeast(file.size)
            val firstPartId = parts.first().telegramFileId
            streamServer.cancelOtherStreams(firstPartId)
            val streamUrl = streamServer.registerSplitTdlibStream(
                parts = ranges,
                totalSize = totalSplitSize,
                mimeType = effectiveMime,
                fileName = file.name
            )
            gateway.send(TdApi.DownloadFile(firstPartId, 32, 0L, minOf(8L * 1024L * 1024L, parts.first().size), false))
            onReady(streamUrl)
        }
        return
    }
    clearPendingThumbnails()
    val fastCompleted = getFastCompletedLocalPath(file)?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
    if (fastCompleted != null) {
        val localUrl = streamServer.registerLocalFile(fastCompleted, effectiveMime, file.name)
        onReady(localUrl)
        return
    }
    if (file.telegramFileId > 0) {
        streamServer.cancelOtherStreams(file.telegramFileId)
        val streamUrl = streamServer.registerTdlibStream(
            fileId = file.telegramFileId,
            totalSize = file.size,
            mimeType = effectiveMime,
            fileName = file.name,
            chatId = file.parentChatId,
            messageId = file.id,
            priority = 32
        )
        // Continuous priority-32 stream from offset 0 (no window-boundary resets; canceled cleanly when player closes)
        val prefetchLimit = 0L
        streamServer.markDownloadStarted(file.telegramFileId, 0L, file.size)
        setLiveProgress(file.telegramFileId, 0L, file.size, force = true)
        gateway.send(TdApi.DownloadFile(file.telegramFileId, 32, 0L, prefetchLimit, false)) { res ->
            when (res) {
                is TdApi.File -> {
                    streamServer.notifyFileUpdate(res)
                    if (res.local.isDownloadingCompleted && res.local.path.isNotEmpty()) {
                        publishCompletedFile(res)
                    }
                }
                is TdApi.Error -> {
                    clearLiveProgress(file.telegramFileId)
                    // Proactively refresh expired Telegram file reference in background
                    gateway.send(TdApi.GetMessage(file.parentChatId, file.id)) { msgObj ->
                        val fresh = (msgObj as? TdApi.Message)?.let { extractTdFile(it.content) }
                        if (fresh != null && fresh.id > 0) {
                            streamServer.notifyFileUpdate(fresh)
                            if (!fresh.local.isDownloadingCompleted) {
                                gateway.send(TdApi.DownloadFile(fresh.id, 32, 0L, prefetchLimit, false)) { r2 ->
                                    if (r2 is TdApi.File) streamServer.notifyFileUpdate(r2)
                                }
                            }
                        }
                    }
                }
            }
        }
        onReady(streamUrl)
        return
    }
    gateway.send(TdApi.GetMessage(file.parentChatId, file.id)) { result ->
        if (result !is TdApi.Message) {
            onError("Failed to fetch stream metadata from Telegram.")
            return@send
        }
        val tdFile = extractTdFile(result.content)
        if (tdFile == null || tdFile.id == 0) {
            onError("Streamable attachment unavailable.")
            return@send
        }
        val totalSize = tdFile.expectedSize.takeIf { it > 0L }
            ?: tdFile.size.takeIf { it > 0L }
            ?: file.size
        streamServer.cancelOtherStreams(tdFile.id)
        streamServer.notifyFileUpdate(tdFile)
        val streamUrl = streamServer.registerTdlibStream(
            fileId = tdFile.id,
            totalSize = totalSize,
            mimeType = effectiveMime,
            fileName = file.name,
            chatId = file.parentChatId,
            messageId = file.id,
            priority = 32
        )
        val prefetchLimit = 0L
        setLiveProgress(tdFile.id, tdFile.local.downloadedSize, totalSize, force = true)
        if (!tdFile.local.isDownloadingCompleted) {
            streamServer.markDownloadStarted(tdFile.id, 0L, totalSize)
            gateway.send(TdApi.DownloadFile(tdFile.id, 32, 0L, prefetchLimit, false)) { res ->
                if (res is TdApi.File) {
                    streamServer.notifyFileUpdate(res)
                    if (res.local.isDownloadingCompleted && res.local.path.isNotEmpty()) {
                        publishCompletedFile(res)
                    }
                }
            }
        } else if (tdFile.local.path.isNotEmpty()) {
            publishCompletedFile(tdFile)
        }
        onReady(streamUrl)
    }
}


fun TelegramDriveRepository.downloadFile(
    file: TelegramDriveItem.File,
    startForegroundService: Boolean = true,
    onError: (String) -> Unit = {},
    onReady: (File) -> Unit = {}
) {
    if (file.isEncrypted && sessionVault.sessionPassword.value == null) {
        onError("Unlock Telegram Vault in Settings before downloading encrypted files.")
        return
    }

    if (file.isSplit && !file.splitGroupId.isNullOrEmpty()) {
        if (startForegroundService) startTransferService()
        downloadSplitFile(file, onError, onReady)
        return
    }

    // If already cached locally (in DB, TDLib stream cache, or live in-memory map), return immediately
    val verifiedCompleted = _liveThumbnailPaths.value[file.telegramFileId]
        ?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
        ?: streamServer.getCompletedLocalPath(file.telegramFileId)?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
        ?: file.localPath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { f ->
            f.exists() && f.length() > 0L && (file.size <= 0L || f.length() >= (file.size * 90L) / 100L)
        }
    if (verifiedCompleted == null && startForegroundService) {
        startTransferService()
    }
    if (verifiedCompleted != null) {
        prepareLocalFileForUse(file, verifiedCompleted, onError, onReady)
        return
    }

    clearPendingThumbnails()
    fun enqueueAtTopPriority(tdFileId: Int, remoteUniqueId: String, expectedSize: Long) {
        val targetTotal = expectedSize.takeIf { it > 0L } ?: file.size
        setLiveProgress(tdFileId, 0L, targetTotal, force = true)
        val transferKey = remoteUniqueId.ifEmpty { "dl_${tdFileId}_${System.nanoTime()}" }
        transferRepository.addManualTransfer(
            remoteUniqueId = transferKey,
            fileName = file.name,
            isDownload = true,
            totalSize = targetTotal,
            status = TelegramTransferStatus.DOWNLOADING
        )
        // Run user-tapped file downloads immediately on IO with TDLib synchronous=true
        // so they never stall behind the serial background downloadQueue or hit waitForCompletion races.
        scope.launch(Dispatchers.IO) {
            var resolvedFileId = tdFileId
            var completedPath: String? = null
            var downloadError: String? = null

            val firstRes = sendSuspend(TdApi.DownloadFile(tdFileId, 32, 0L, 0L, true), timeoutMs = 180_000L)
            when (firstRes) {
                is TdApi.File -> {
                    if (firstRes.local.isDownloadingCompleted && firstRes.local.path.isNotEmpty()) {
                        completedPath = firstRes.local.path
                        publishCompletedFile(firstRes)
                    } else if (firstRes.local.path.isNotEmpty() && File(firstRes.local.path).exists()) {
                        completedPath = firstRes.local.path
                    } else {
                        downloadError = "Download incomplete"
                    }
                }
                is TdApi.Error -> {
                    // Self-heal expired Telegram file reference via GetMessage and retry once
                    val refreshedMsg = sendSuspend(TdApi.GetMessage(file.parentChatId, file.id)) as? TdApi.Message
                    val refreshedFile = refreshedMsg?.let { extractTdFile(it.content) }
                    if (refreshedFile != null && refreshedFile.id > 0) {
                        resolvedFileId = refreshedFile.id
                        val retryRes = sendSuspend(TdApi.DownloadFile(resolvedFileId, 32, 0L, 0L, true), timeoutMs = 180_000L)
                        if (retryRes is TdApi.File && retryRes.local.isDownloadingCompleted && retryRes.local.path.isNotEmpty()) {
                            completedPath = retryRes.local.path
                            publishCompletedFile(retryRes)
                        } else if (retryRes is TdApi.Error) {
                            downloadError = retryRes.message
                        } else {
                            downloadError = "Download failed"
                        }
                    } else {
                        downloadError = firstRes.message
                    }
                }
                else -> {
                    downloadError = "Download timed out"
                }
            }

            clearLiveProgress(resolvedFileId)
            val downloaded = completedPath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                ?: _liveThumbnailPaths.value[resolvedFileId]?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                ?: (sendSuspend(TdApi.GetFile(resolvedFileId)) as? TdApi.File)
                    ?.takeIf { it.local.isDownloadingCompleted && it.local.path.isNotEmpty() }
                    ?.local?.path?.let(::File)?.takeIf { it.exists() && it.length() > 0L }

            if (downloaded != null) {
                transferRepository.updateTransferManual(transferKey, 1f, TelegramTransferStatus.COMPLETED)
                prepareLocalFileForUse(file, downloaded, onError, onReady)
            } else {
                val err = downloadError ?: "Could not download ${file.name}"
                transferRepository.updateTransferManual(transferKey, 0f, "${TelegramTransferStatus.FAILED}: $err")
                onError(err)
            }
        }
        Log.d(TelegramDriveRepository.TAG, "Started immediate priority-32 download $transferKey for ${file.name}")
    }

    if (file.telegramFileId > 0) {
        enqueueAtTopPriority(file.telegramFileId, file.remoteUniqueId.orEmpty(), file.size)
        return
    }

    gateway.send(TdApi.GetMessage(file.parentChatId, file.id)) { result ->
        if (result !is TdApi.Message) {
            onError("Failed to fetch message metadata from Telegram.")
            return@send
        }
        val tdFile = extractTdFile(result.content)
        if (tdFile == null || tdFile.id == 0) {
            onError("File attachment unavailable.")
            return@send
        }
        enqueueAtTopPriority(tdFile.id, tdFile.remote.uniqueId, tdFile.expectedSize)
    }
}

internal fun TelegramDriveRepository.downloadSplitFile(
    file: TelegramDriveItem.File,
    onError: (String) -> Unit,
    onReady: (File) -> Unit
) {
    val groupId = file.splitGroupId ?: return
    val password = sessionVault.sessionPassword.value
    if (file.isEncrypted && password == null) {
        onError("Unlock Telegram Vault in Settings before downloading encrypted files.")
        return
    }

    scope.launch {
        val safeName = file.name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val mergedTarget = File(
            TelegramDriveFileUtils.scopedPreviewDir(context, accountId),
            "split_${groupId}_$safeName"
        )
        if (mergedTarget.exists() && mergedTarget.length() > 0L) {
            onReady(mergedTarget)
            return@launch
        }

        val dbParts = database.getSplitPartsSync(groupId)
        val orderedPartIds: List<Pair<Long, Long>> = if (dbParts.size >= file.totalParts) {
            dbParts.map { it.parentChatId to it.id }
        } else {
            val masterIds = synchronized(manifestLock) {
                currentManifest.splitFileMasters[groupId]?.partMessageIds.orEmpty()
            }
            if (masterIds.size >= file.totalParts) {
                masterIds.map { file.parentChatId to it }
            } else {
                dbParts.map { it.parentChatId to it.id }
            }
        }

        if (orderedPartIds.isEmpty() || orderedPartIds.size < file.totalParts) {
            onError("Split parts are still syncing (${orderedPartIds.size}/${file.totalParts}). Refresh and retry.")
            return@launch
        }

        val totalParts = orderedPartIds.size
        val transferId = "split_dl_${groupId}_${System.nanoTime()}"
        transferRepository.addManualTransfer(
            remoteUniqueId = transferId,
            fileName = file.name,
            isDownload = true,
            totalSize = file.size,
            status = "${TelegramTransferStatus.DOWNLOADING} part 1/$totalParts"
        )

        try {
            val downloadedParts = ArrayList<File>(totalParts)
            val downloadedTdFileIds = ArrayList<Int>(totalParts)
            orderedPartIds.forEachIndexed { index, (chatId, msgId) ->
                transferRepository.updateTransferManual(
                    remoteUniqueId = transferId,
                    progress = (index.toFloat() / totalParts.toFloat()) * 0.8f,
                    status = "${TelegramTransferStatus.DOWNLOADING} part ${index + 1}/$totalParts"
                )
                val msgObj = sendSuspend(TdApi.GetMessage(chatId, msgId))
                val tdFile = (msgObj as? TdApi.Message)?.let { extractTdFile(it.content) }
                    ?: throw IllegalStateException("Part ${index + 1}/$totalParts unavailable")
                val localFile = ensureTdFileDownloaded(tdFile) { partProgress ->
                    val overall = ((index + partProgress) / totalParts.toFloat()) * 0.8f
                    transferRepository.updateTransferManual(
                        remoteUniqueId = transferId,
                        progress = overall.coerceIn(0f, 0.8f),
                        status = "${TelegramTransferStatus.DOWNLOADING} part ${index + 1}/$totalParts",
                        throttled = true
                    )
                }
                downloadedParts.add(localFile)
                downloadedTdFileIds.add(tdFile.id)
            }

            transferRepository.updateTransferManual(
                remoteUniqueId = transferId,
                progress = 0.8f,
                status = "${TelegramTransferStatus.MERGING} 0%"
            )
            TelegramDriveFileUtils.assembleSplitParts(
                partFiles = downloadedParts,
                targetFile = mergedTarget,
                tempDir = TelegramDriveFileUtils.scopedUploadPartsDir(context, accountId),
                isEncrypted = file.isEncrypted,
                password = password
            ) { mergeProgress ->
                val pct = (mergeProgress * 100).toInt().coerceIn(0, 100)
                transferRepository.updateTransferManual(
                    remoteUniqueId = transferId,
                    progress = 0.8f + (mergeProgress * 0.2f),
                    status = "${TelegramTransferStatus.MERGING} $pct%",
                    throttled = true
                )
            }

            // Immediately free raw TDLib split parts so we never keep 2x-3x duplicates on disk
            downloadedTdFileIds.forEach { partFileId ->
                if (partFileId > 0) gateway.send(TdApi.DeleteFile(partFileId))
            }
            TelegramDriveFileUtils.pruneDirectoryByLru(
                dir = TelegramDriveFileUtils.scopedPreviewDir(context, accountId),
                maxBytes = TelegramDriveFileUtils.PREVIEW_CACHE_MAX_BYTES,
                maxAgeMs = TelegramDriveFileUtils.PREVIEW_CACHE_MAX_AGE_MS,
                protectedPaths = setOf(mergedTarget.absolutePath) + activeTransferPaths()
            )
            transferRepository.updateTransferManual(
                remoteUniqueId = transferId,
                progress = 1f,
                status = TelegramTransferStatus.COMPLETED
            )
            onReady(mergedTarget)
        } catch (e: Exception) {
            val msg = e.message ?: "Split download failed"
            transferRepository.updateTransferManual(
                remoteUniqueId = transferId,
                progress = 0f,
                status = "${TelegramTransferStatus.FAILED}: $msg"
            )
            onError(msg)
        }
    }
}

internal suspend fun TelegramDriveRepository.sendSuspend(
    function: TdApi.Function<*>,
    timeoutMs: Long = 30_000L
): TdApi.Object? = withTimeoutOrNull(timeoutMs) {
    suspendCancellableCoroutine { cont ->
        gateway.send(function) { result ->
            if (cont.isActive) cont.resume(result)
        }
    }
}

internal suspend fun TelegramDriveRepository.ensureTdFileDownloaded(
    tdFile: TdApi.File,
    onProgress: (Float) -> Unit
): File {
    if (tdFile.local.isDownloadingCompleted && tdFile.local.path.isNotEmpty()) {
        val existing = File(tdFile.local.path)
        if (existing.exists()) {
            onProgress(1f)
            return existing
        }
    }

    val immediateComplete = CompletableDeferred<TdApi.File?>()
    val collectorDeferred = scope.async {
        withTimeoutOrNull(30 * 60 * 1000L) {
            gateway.updates.first { update ->
                if (update is TdApi.UpdateFile && update.file.id == tdFile.id) {
                    val f = update.file
                    val expected = f.expectedSize.takeIf { it > 0L } ?: f.size
                    if (expected > 0L) {
                        onProgress((f.local.downloadedSize.toFloat() / expected.toFloat()).coerceIn(0f, 1f))
                    }
                    f.local.isDownloadingCompleted && f.local.path.isNotEmpty()
                } else {
                    false
                }
            } as TdApi.UpdateFile
        }?.file
    }

    gateway.send(TdApi.DownloadFile(tdFile.id, 30, 0, 0, false)) { res ->
        if (res is TdApi.File && res.local.isDownloadingCompleted && res.local.path.isNotEmpty()) {
            immediateComplete.complete(res)
            collectorDeferred.cancel()
        } else if (res is TdApi.Error) {
            immediateComplete.complete(null)
            collectorDeferred.cancel()
        } else {
            immediateComplete.complete(null)
        }
    }

    val immediateFile = immediateComplete.await()
    val completedFile = immediateFile ?: runCatching { collectorDeferred.await() }.getOrNull()

    val finalPath = completedFile?.local?.path
        ?: ((sendSuspend(TdApi.GetFile(tdFile.id)) as? TdApi.File)?.local?.path)
        ?: throw IllegalStateException("Download timed out for file #${tdFile.id}")
    val resolved = File(finalPath)
    if (!resolved.exists()) {
        throw IllegalStateException("Downloaded chunk missing on disk")
    }
    onProgress(1f)
    return resolved
}

internal fun TelegramDriveRepository.prepareLocalFileForUse(
    file: TelegramDriveItem.File,
    downloadedFile: File,
    onError: (String) -> Unit,
    onReady: (File) -> Unit
) {
    scope.launch {
        if (!file.isEncrypted) {
            onReady(downloadedFile)
            return@launch
        }
        val password = sessionVault.sessionPassword.value
        if (password == null) {
            onError("Unlock Telegram Vault to decrypt ${file.name}.")
            return@launch
        }
        val decryptedOut = File(
            TelegramDriveFileUtils.scopedPreviewDir(context, accountId),
            "${file.id}_${file.name}"
        )
        runCatching {
            TelegramFileEncryptor.decryptFile(downloadedFile, decryptedOut, password)
            TelegramDriveFileUtils.pruneDirectoryByLru(
                dir = TelegramDriveFileUtils.scopedPreviewDir(context, accountId),
                maxBytes = TelegramDriveFileUtils.PREVIEW_CACHE_MAX_BYTES,
                maxAgeMs = TelegramDriveFileUtils.PREVIEW_CACHE_MAX_AGE_MS,
                protectedPaths = setOf(decryptedOut.absolutePath) + activeTransferPaths()
            )
            decryptedOut
        }.onSuccess(onReady)
            .onFailure { onError("Decryption failed: ${it.message ?: "Wrong password"}") }
    }
}

/**
 * Downloads a cloud file directly into a target local directory (used by Solid Explorer-style
 * cross-tab Copy/Cut -> Paste from Telegram Drive into any local File Explorer tab).
 * Cleans up temporary preview/TDLib copies after export to prevent storage bloat.
 */
fun TelegramDriveRepository.downloadFileToDirectory(
    file: TelegramDriveItem.File,
    destDir: File,
    deleteCloudAfter: Boolean = false,
    onResult: (Result<File>) -> Unit
) {
    downloadFile(
        file = file,
        onError = { err -> onResult(Result.failure(IllegalStateException(err))) },
        onReady = { src ->
            scope.launch {
                val res = runCatching {
                    if (!src.exists()) error("Downloaded file missing")
                    destDir.mkdirs()
                    val cleanName = TelegramDriveFileUtils.cleanEncryptedFileName(file.name)
                    var outFile = File(destDir, cleanName)
                    if (outFile.exists()) {
                        val dot = cleanName.lastIndexOf('.')
                        val base = if (dot > 0) cleanName.substring(0, dot) else cleanName
                        val ext = if (dot > 0) cleanName.substring(dot) else ""
                        var idx = 1
                        while (outFile.exists()) {
                            outFile = File(destDir, "${base}_$idx$ext")
                            idx++
                        }
                    }
                    src.inputStream().use { input ->
                        outFile.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
                    }
                    if (TelegramDriveFileUtils.isPreviewCachePath(context, src.absolutePath)) {
                        runCatching { src.delete() }
                    }
                    if (file.telegramFileId > 0) {
                        gateway.send(TdApi.DeleteFile(file.telegramFileId)) {}
                        if (file.remoteUniqueId.isNotEmpty()) {
                            database.updateLocalPathByUniqueId(file.remoteUniqueId, null)
                        }
                    }
                    if (deleteCloudAfter) {
                        permanentlyDeleteItems(listOf(file))
                    }
                    enforceStorageBudget(force = false)
                    outFile
                }
                onResult(res)
            }
        }
    )
}

fun TelegramDriveRepository.saveFileToDownloads(file: TelegramDriveItem.File, onResult: (Result<String>) -> Unit) {
    downloadFile(
        file = file,
        onError = { onResult(Result.failure(IllegalStateException(it))) },
        onReady = { readyFile ->
            scope.launch {
                val res = transferRepository.saveToPublicDownloads(readyFile, file.name)
                if (res.isSuccess) {
                    // Evict temporary preview/merged copy and TDLib duplicate once saved to public Downloads
                    val previewRoot = runCatching { TelegramDriveFileUtils.scopedPreviewDir(context, accountId).canonicalPath }.getOrNull()
                    val readyCanon = runCatching { readyFile.canonicalPath }.getOrNull()
                    if (previewRoot != null && readyCanon != null && readyCanon.startsWith(previewRoot)) {
                        runCatching { readyFile.delete() }
                    }
                    if (file.telegramFileId > 0 && gateway.isAvailable) {
                        gateway.send(TdApi.DeleteFile(file.telegramFileId))
                        if (!file.remoteUniqueId.isNullOrEmpty()) {
                            database.updateLocalPathByUniqueId(file.remoteUniqueId, "")
                        }
                    }
                    enforceStorageBudget(force = false)
                }
                onResult(res)
            }
        }
    )
}


fun TelegramDriveRepository.downloadFolderContents(folder: TelegramDriveItem.Folder) {
    if (folder.isVirtual) {
        folder.virtualId?.let { downloadVirtualFolderRecursive(it) }
    } else {
        gateway.send(TdApi.GetChatHistory(folder.telegramChatId, 0, 0, 1000, false)) { result ->
            if (result is TdApi.Messages) {
                result.messages.forEach { msg ->
                    val tdFile = extractTdFile(msg.content)
                    if (tdFile != null && tdFile.id != 0) {
                        gateway.send(TdApi.DownloadFile(tdFile.id, 1, 0, 0, false))
                    }
                }
            }
        }
    }
}

internal fun TelegramDriveRepository.downloadVirtualFolderRecursive(virtualId: String) {
    scope.launch {
        database.getItemsByVirtualParentSync(virtualId).forEach { child ->
            if (child.isFolder && child.isVirtual) {
                child.virtualId?.let { downloadVirtualFolderRecursive(it) }
            } else if (!child.isFolder) {
                (child.toDomain() as? TelegramDriveItem.File)?.let { downloadFile(it) }
            }
        }
    }
}

// ==================== Sharing ====================

fun TelegramDriveRepository.getFolderInviteLink(chatId: Long, callback: (String?) -> Unit) {
    gateway.send(TdApi.GetChat(chatId)) { result ->
        val supergroupId = ((result as? TdApi.Chat)?.type as? TdApi.ChatTypeSupergroup)?.supergroupId
        if (supergroupId != null) {
            gateway.send(TdApi.GetSupergroupFullInfo(supergroupId)) { fullInfo ->
                val existing = (fullInfo as? TdApi.SupergroupFullInfo)?.inviteLink?.inviteLink
                if (!existing.isNullOrEmpty()) {
                    callback(existing)
                } else {
                    createInviteLink(chatId, callback)
                }
            }
        } else {
            createInviteLink(chatId, callback)
        }
    }
}

internal fun TelegramDriveRepository.createInviteLink(chatId: Long, callback: (String?) -> Unit) {
    gateway.send(TdApi.CreateChatInviteLink(chatId, "Emre Telegram Drive Share", 0, 0, false)) { res ->
        callback((res as? TdApi.ChatInviteLink)?.inviteLink)
    }
}

fun TelegramDriveRepository.getChatAdministrators(chatId: Long, callback: (List<TelegramChatMemberInfo>) -> Unit) {
    gateway.send(TdApi.GetChatAdministrators(chatId)) { adminResult ->
        val members = (adminResult as? TdApi.ChatMembers)?.members
        val userIds = members?.mapNotNull { (it.memberId as? TdApi.MessageSenderUser)?.userId }.orEmpty()
        if (userIds.isEmpty()) {
            callback(emptyList())
            return@send
        }
        val collected = mutableListOf<TelegramChatMemberInfo>()
        val remaining = AtomicInteger(userIds.size)
        userIds.forEach { uid ->
            gateway.send(TdApi.GetUser(uid)) { userRes ->
                if (userRes is TdApi.User) {
                    val name = listOf(userRes.firstName, userRes.lastName)
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                        .ifBlank { "User $uid" }
                    synchronized(collected) {
                        collected.add(
                            TelegramChatMemberInfo(
                                userId = uid,
                                displayName = name,
                                username = userRes.usernames?.activeUsernames?.firstOrNull()
                            )
                        )
                    }
                }
                if (remaining.decrementAndGet() == 0) {
                    callback(synchronized(collected) { collected.toList() })
                }
            }
        }
    }
}

fun TelegramDriveRepository.shareFileToPhone(
    phoneNumber: String,
    messageId: Long,
    fromChatId: Long,
    callback: (Boolean, String?) -> Unit
) {
    gateway.send(TdApi.SearchUserByPhoneNumber(phoneNumber.trim(), false)) { userRes ->
        if (userRes is TdApi.User) {
            val options = TdApi.MessageSendOptions().apply {
                disableNotification = false
                fromBackground = false
            }
            gateway.send(
                TdApi.ForwardMessages(
                    userRes.id,
                    null,
                    fromChatId,
                    longArrayOf(messageId),
                    options,
                    false,
                    false
                )
            ) { fwd ->
                when (fwd) {
                    is TdApi.Messages -> callback(true, null)
                    is TdApi.Error -> callback(false, fwd.message)
                    else -> callback(false, "Forward failed")
                }
            }
        } else if (userRes is TdApi.Error) {
            callback(false, userRes.message)
        } else {
            callback(false, "Telegram user not found for that phone number")
        }
    }
}


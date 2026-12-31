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

// ==================== Folder & File Operations ====================

fun TelegramDriveRepository.createChannelFolder(name: String, onMessage: (String) -> Unit = {}) {
    gateway.send(
        TdApi.CreateNewSupergroupChat(name.trim(), false, true, "Emre Telegram Drive Folder", null, 0, false)
    ) { result ->
        if (result is TdApi.Chat) {
            fetchFiles()
            onMessage("Folder created")
        } else if (result is TdApi.Error) {
            onMessage(result.message)
        }
    }
}

fun TelegramDriveRepository.createSecureChannelFolder(name: String, onMessage: (String) -> Unit = {}) {
    gateway.send(
        TdApi.CreateNewSupergroupChat(name.trim(), false, false, "Emre Secure Folder", null, 0, false)
    ) { result ->
        if (result is TdApi.Chat) {
            synchronized(manifestLock) {
                val secureIds = currentManifest.secureFolderChatIds.toMutableSet().apply { add(result.id) }
                currentManifest = currentManifest.copy(
                    secureFolderChatIds = secureIds,
                    updatedAt = System.currentTimeMillis() / 1000L
                )
            }
            saveCloudManifest()
            fetchFiles()
            onMessage("Secure folder created")
        } else if (result is TdApi.Error) {
            onMessage(result.message)
        }
    }
}

fun TelegramDriveRepository.createVirtualFolder(name: String, parentId: String = "0", isSecure: Boolean = false) {
    val id = "vf_${System.nanoTime()}"
    val folder = VirtualFolder(
        id = id,
        name = name.trim(),
        parentId = parentId,
        createdAt = System.currentTimeMillis() / 1000L,
        isSecure = isSecure
    )
    synchronized(manifestLock) {
        val updated = currentManifest.virtualFolders.toMutableMap().apply { put(id, folder) }
        currentManifest = currentManifest.copy(
            virtualFolders = updated,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    syncVirtualFoldersToDb()

    if (savedMessagesChatId != 0L) {
        val text = "$TelegramDriveRepository.VFOLDER_META_PREFIX\n\n${TelegramManifestCodec.encodeVirtualFolder(folder)}"
        gateway.send(
            TdApi.SendMessage(
                savedMessagesChatId,
                null,
                null,
                null,
                null,
                TdApi.InputMessageText(TdApi.FormattedText(text, emptyArray()), null, true)
            )
        ) { result ->
            if (result is TdApi.Message) {
                synchronized(manifestLock) {
                    val metaIds = currentManifest.folderMetadataIds.toMutableMap().apply { put(id, result.id) }
                    currentManifest = currentManifest.copy(folderMetadataIds = metaIds)
                }
            }
            saveCloudManifest()
        }
    } else {
        saveCloudManifest()
    }
}

fun TelegramDriveRepository.uploadFile(
    filePath: String,
    originalFileName: String,
    chatId: Long? = null,
    virtualFolderId: String? = null,
    deleteSourceAfter: Boolean = false,
    uploadMode: TelegramUploadMode = _uploadMode.value,
    encryptOnUpload: Boolean? = null,
    onError: (String) -> Unit = {},
    onComplete: ((Boolean) -> Unit)? = null
) {
    val targetChatId = chatId ?: savedMessagesChatId
    if (targetChatId == 0L) {
        onError("Telegram Drive is not ready yet.")
        onComplete?.invoke(false)
        return
    }
    val sourceFile = File(filePath)
    if (!sourceFile.exists()) {
        onError("File not found.")
        onComplete?.invoke(false)
        return
    }

    // Multi-account folder routing: if this virtual folder matches a rule for another account, delegate cleanly.
    val vfNameForRouting = virtualFolderId?.takeIf { it.isNotBlank() && it != "0" }?.let { vfId ->
        synchronized(manifestLock) { currentManifest.virtualFolders[vfId]?.name }
    }
    val routingRule = resolveRoutingRuleForFolder(vfNameForRouting)
    if (routingRule != null && routingRule.targetAccountId != accountId) {
        val targetRepo = TelegramDriveGraph.getForAccount(context, routingRule.targetAccountId).driveRepository
        targetRepo.uploadFile(
            filePath = filePath,
            originalFileName = originalFileName,
            chatId = routingRule.targetChatId.takeIf { it != 0L },
            virtualFolderId = "0",
            deleteSourceAfter = deleteSourceAfter,
            uploadMode = uploadMode,
            encryptOnUpload = encryptOnUpload,
            onError = onError,
            onComplete = onComplete
        )
        return
    }

    // Capture prior version in manifest version history if a file with the same name already exists here.
    runCatching {
        val targetVf = virtualFolderId?.takeIf { it.isNotBlank() } ?: "0"
        val existingSameName = database.getFilesInChatSync(targetChatId).firstOrNull { entity ->
            !entity.isFolder &&
                entity.name.equals(originalFileName, ignoreCase = true) &&
                (entity.virtualParentId?.takeIf { it.isNotBlank() } ?: "0") == targetVf
        }
        if (existingSameName != null) {
            recordPreviousVersion(existingSameName)
        }
    }

    val vfTag = if (!virtualFolderId.isNullOrEmpty() && virtualFolderId != "0") "[VF:$virtualFolderId]" else ""
    val splitLimit = _splitThresholdMode.value.chunkBytes
    if (sourceFile.length() > splitLimit) {
        if (!TelegramDriveFileUtils.hasEnoughSpace(context, sourceFile.length())) {
            onError("Not enough free space to split large file.")
            onComplete?.invoke(false)
            return
        }
        startTransferService()
        scope.launch {
            val prepId = "split_${System.nanoTime()}"
            transferRepository.addManualTransfer(
                prepId,
                originalFileName,
                isDownload = false,
                totalSize = sourceFile.length(),
                status = TelegramTransferStatus.SPLITTING
            )
            try {
                val parts = TelegramDriveFileUtils.splitFile(
                    outputDir = TelegramDriveFileUtils.scopedUploadPartsDir(context, accountId),
                    sourceFile = sourceFile,
                    chunkSize = splitLimit
                ) { progress ->
                    transferRepository.updateTransferManual(
                        prepId,
                        progress,
                        "${TelegramTransferStatus.SPLITTING} ${(progress * 100).toInt()}%",
                        throttled = true
                    )
                }
                transferRepository.removeTransfer(prepId)

                val quickHash = TelegramDriveFileUtils.computeQuickFileHash(sourceFile)
                val ckptKey = "tg_split_ckpt_${targetChatId}_$quickHash"
                val savedCkpt = secureStore.getString(ckptKey, null)
                val ckptParts = savedCkpt?.split("|").orEmpty()
                val groupId = ckptParts.firstOrNull()?.takeIf { it.isNotBlank() }
                    ?: TelegramDriveFileUtils.generateSplitGroupId()
                val completedPartMap = linkedMapOf<Int, Long>()
                ckptParts.drop(1).forEach { entry ->
                    val kv = entry.split(":")
                    if (kv.size == 2) {
                        val pIdx = kv[0].toIntOrNull()
                        val mId = kv[1].toLongOrNull()
                        if (pIdx != null && mId != null && mId > 0L) completedPartMap[pIdx] = mId
                    }
                }
                fun persistCheckpoint() {
                    val encoded = buildString {
                        append(groupId)
                        synchronized(completedPartMap) {
                            completedPartMap.entries.sortedBy { it.key }.forEach { (k, v) ->
                                append("|").append(k).append(":").append(v)
                            }
                        }
                    }
                    secureStore.saveString(ckptKey, encoded)
                }
                val remainingParts = parts.withIndex().filter { (idx, _) -> !completedPartMap.containsKey(idx) }
                if (remainingParts.isEmpty()) {
                    parts.forEach { runCatching { it.delete() } }
                    sendSplitMasterMetadata(
                        groupId = groupId,
                        name = originalFileName,
                        size = sourceFile.length(),
                        mime = TelegramDriveFileUtils.getMimeType(originalFileName),
                        parts = parts.size,
                        vfId = virtualFolderId,
                        encrypted = isChatSecure(targetChatId) || (virtualFolderId != null && isVirtualFolderSecure(virtualFolderId)),
                        ids = completedPartMap.entries.sortedBy { it.key }.map { it.value }
                    )
                    secureStore.saveString(ckptKey, "")
                    onComplete?.invoke(true)
                } else {
                    remainingParts.forEachIndexed { remPos, (index, part) ->
                        val caption = "[TD_SPLIT|ID:$groupId|PART:$index/${parts.size}|NAME:$originalFileName]$vfTag"
                        uploadSinglePart(
                            filePath = part.absolutePath,
                            originalFileName = originalFileName,
                            targetChatId = targetChatId,
                            caption = caption,
                            virtualFolderId = virtualFolderId,
                            deleteSourceAfter = true,
                            onError = onError
                        ) { msgId ->
                            if (msgId != 0L) {
                                synchronized(completedPartMap) { completedPartMap[index] = msgId }
                                persistCheckpoint()
                            }
                            if (remPos == remainingParts.lastIndex) {
                                val allIds = synchronized(completedPartMap) {
                                    completedPartMap.entries.sortedBy { it.key }.map { it.value }
                                }
                                if (allIds.size == parts.size) {
                                    sendSplitMasterMetadata(
                                        groupId = groupId,
                                        name = originalFileName,
                                        size = sourceFile.length(),
                                        mime = TelegramDriveFileUtils.getMimeType(originalFileName),
                                        parts = parts.size,
                                        vfId = virtualFolderId,
                                        encrypted = isChatSecure(targetChatId) || (virtualFolderId != null && isVirtualFolderSecure(virtualFolderId)),
                                        ids = allIds
                                    )
                                    secureStore.saveString(ckptKey, "")
                                    onComplete?.invoke(true)
                                } else {
                                    onComplete?.invoke(false)
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                transferRepository.updateTransferManual(
                    prepId,
                    0f,
                    "${TelegramTransferStatus.FAILED}: Split failed"
                )
                onError("Failed to split file: ${e.message}")
                onComplete?.invoke(false)
            } finally {
                if (deleteSourceAfter) runCatching { sourceFile.delete() }
            }
        }
    } else {
        val caption = if (vfTag.isNotEmpty()) "$originalFileName $vfTag" else null
        uploadSinglePart(
            filePath = filePath,
            originalFileName = originalFileName,
            targetChatId = targetChatId,
            caption = caption,
            virtualFolderId = virtualFolderId,
            deleteSourceAfter = deleteSourceAfter,
            uploadMode = uploadMode,
            encryptOnUpload = encryptOnUpload,
            onError = onError,
            onUploadFinished = onComplete
        )
    }
}

suspend fun TelegramDriveRepository.uploadFileAndAwait(
    filePath: String,
    originalFileName: String,
    chatId: Long? = null,
    virtualFolderId: String? = null,
    deleteSourceAfter: Boolean = false,
    uploadMode: TelegramUploadMode = _uploadMode.value,
    encryptOnUpload: Boolean? = null
): Boolean {
    val deferred = CompletableDeferred<Boolean>()
    uploadFile(
        filePath = filePath,
        originalFileName = originalFileName,
        chatId = chatId,
        virtualFolderId = virtualFolderId,
        deleteSourceAfter = deleteSourceAfter,
        uploadMode = uploadMode,
        encryptOnUpload = encryptOnUpload,
        onError = { deferred.complete(false) },
        onComplete = { ok -> deferred.complete(ok) }
    )
    return runCatching { deferred.await() }.getOrDefault(false)
}

fun TelegramDriveRepository.uploadLocalFolder(
    folderPath: String,
    targetChatId: Long? = null,
    targetVirtualParentId: String = "0",
    compressAsZip: Boolean = false,
    deleteAfterUpload: Boolean = false,
    onStatus: (String) -> Unit = {}
) {
    val rootDir = File(folderPath)
    if (!rootDir.exists() || !rootDir.isDirectory) {
        onStatus("Folder not found")
        return
    }
    scope.launch {
        val allFiles = rootDir.walkTopDown()
            .filter { it.isFile && !it.name.startsWith(".") }
            .toList()
        if (allFiles.isEmpty()) {
            onStatus("Folder is empty")
            return@launch
        }
        if (compressAsZip) {
            val zipName = "${rootDir.name}.zip"
            val stagingZip = File(TelegramDriveFileUtils.scopedStagingDir(context, accountId), "stage_${System.nanoTime()}_$zipName")
            onStatus("Compressing ${allFiles.size} files...")
            try {
                val entries = allFiles.map { f ->
                    val rel = f.relativeTo(rootDir).path.replace('\\', '/')
                    f to rel
                }
                TelegramDriveFileUtils.createZipArchive(entries, stagingZip)
                val ok = uploadFileAndAwait(
                    filePath = stagingZip.absolutePath,
                    originalFileName = zipName,
                    chatId = targetChatId,
                    virtualFolderId = targetVirtualParentId.takeIf { it != "0" },
                    deleteSourceAfter = true
                )
                if (ok && deleteAfterUpload) {
                    allFiles.forEach { runCatching { it.delete() } }
                }
                onStatus(if (ok) "Uploaded $zipName" else "ZIP upload failed")
            } catch (e: Exception) {
                runCatching { stagingZip.delete() }
                onStatus("ZIP error: ${e.message}")
            }
        } else {
            val rootDestId = ensureVirtualFolderPath(
                segments = listOf(rootDir.name),
                rootParentId = targetVirtualParentId
            )
            var uploaded = 0
            for (file in allFiles) {
                val relDir = file.parentFile?.relativeToOrNull(rootDir)?.path.orEmpty()
                val subSegments = relDir.split('/', '\\').filter { it.isNotBlank() && it != "." }
                val destVfId = if (subSegments.isEmpty()) {
                    rootDestId
                } else {
                    ensureVirtualFolderPath(subSegments, rootParentId = rootDestId)
                }
                val ok = uploadFileAndAwait(
                    filePath = file.absolutePath,
                    originalFileName = file.name,
                    chatId = targetChatId,
                    virtualFolderId = destVfId,
                    deleteSourceAfter = deleteAfterUpload
                )
                if (ok) uploaded++
            }
            onStatus("Uploaded $uploaded of ${allFiles.size} files")
        }
    }
}

fun TelegramDriveRepository.compressAndUploadAsZip(
    stagedFiles: List<Pair<File, String>>,
    archiveName: String,
    chatId: Long? = null,
    virtualParentId: String = "0",
    deleteSourcesAfter: Boolean = true,
    onStatus: (String) -> Unit = {}
) {
    if (stagedFiles.isEmpty()) return
    scope.launch {
        val cleanName = if (archiveName.endsWith(".zip", ignoreCase = true)) archiveName else "$archiveName.zip"
        val stagingZip = File(TelegramDriveFileUtils.scopedStagingDir(context, accountId), "stage_${System.nanoTime()}_$cleanName")
        try {
            onStatus("Packing ${stagedFiles.size} files into $cleanName...")
            TelegramDriveFileUtils.createZipArchive(stagedFiles, stagingZip)
            val ok = uploadFileAndAwait(
                filePath = stagingZip.absolutePath,
                originalFileName = cleanName,
                chatId = chatId,
                virtualFolderId = virtualParentId.takeIf { it != "0" },
                deleteSourceAfter = true
            )
            onStatus(if (ok) "Uploaded $cleanName" else "ZIP upload failed")
        } catch (e: Exception) {
            runCatching { stagingZip.delete() }
            onStatus("Compression failed: ${e.message}")
        } finally {
            if (deleteSourcesAfter) {
                stagedFiles.forEach { (f, _) -> runCatching { f.delete() } }
            }
        }
    }
}

fun TelegramDriveRepository.copyItemsToFolder(
    files: List<TelegramDriveItem.File>,
    destChatId: Long,
    destVirtualParentId: String = "0",
    onComplete: (Int) -> Unit = {}
) {
    if (files.isEmpty() || !gateway.isAvailable) {
        onComplete(0)
        return
    }
    scope.launch {
        var copied = 0
        files.groupBy { it.parentChatId }.forEach { (fromChatId, group) ->
            val msgIds = group.map { it.id }.toLongArray()
            val res = sendSuspend(
                TdApi.ForwardMessages(
                    destChatId,
                    null,
                    fromChatId,
                    msgIds,
                    null,
                    false,
                    false
                )
            )
            if (res is TdApi.Messages) {
                res.messages?.filterNotNull()?.forEachIndexed { idx, msg ->
                    copied++
                    if (destVirtualParentId != "0" && savedMessagesChatId != 0L) {
                        val srcFile = group.getOrNull(idx)
                        synchronized(manifestLock) {
                            val updatedMap = currentManifest.fileMappings.toMutableMap()
                            updatedMap[msg.id.toString()] = destVirtualParentId
                            currentManifest = currentManifest.copy(
                                fileMappings = updatedMap,
                                updatedAt = System.currentTimeMillis() / 1000L
                            )
                        }
                        if (srcFile != null) {
                            sendFileMetadata(msg.id, srcFile.name, destVirtualParentId, srcFile.isEncrypted)
                        }
                    }
                }
            }
        }
        if (copied > 0) {
            saveCloudManifest()
            fetchFiles(destChatId)
        }
        onComplete(copied)
    }
}

internal fun TelegramDriveRepository.uploadSinglePart(
    filePath: String,
    originalFileName: String,
    targetChatId: Long,
    caption: String? = null,
    virtualFolderId: String? = null,
    deleteSourceAfter: Boolean = false,
    uploadMode: TelegramUploadMode = _uploadMode.value,
    encryptOnUpload: Boolean? = null,
    onError: (String) -> Unit = {},
    onUploadFinished: ((Boolean) -> Unit)? = null,
    onMessageSent: (Long) -> Unit = {}
) {
    val isSecure = isChatSecure(targetChatId) ||
        (virtualFolderId != null && isVirtualFolderSecure(virtualFolderId)) ||
        (encryptOnUpload ?: (isFolderEncryptOnUpload(targetChatId, virtualFolderId) || _defaultEncryptOnUpload.value))
    val password = sessionVault.sessionPassword.value
    if (isSecure && password == null) {
        onError("Unlock Telegram Vault before uploading encrypted files.")
        onUploadFinished?.invoke(false)
        return
    }

    startTransferService()
    val tempId = "up_${System.nanoTime()}"
    transferRepository.enqueueTransfer(
        fileId = 0,
        remoteUniqueId = tempId,
        fileName = originalFileName,
        isDownload = false,
        totalSize = File(filePath).length(),
        localPath = if (isSecure) null else filePath
    ) {
        var finalPath = filePath
        var finalCaption = caption ?: originalFileName
        var tempEncFile: File? = null

        try {
            transferRepository.updateTransferManual(tempId, 0f, TelegramTransferStatus.PREPARING)
            if (isSecure && password != null) {
                try {
                    val src = File(filePath)
                    tempEncFile = File(
                        TelegramDriveFileUtils.scopedStagingDir(context, accountId),
                        "enc_${System.nanoTime()}_${src.name}"
                    )
                    TelegramFileEncryptor.encryptFile(src, tempEncFile, password) { progress ->
                        transferRepository.updateTransferManual(
                            tempId,
                            progress,
                            "${TelegramTransferStatus.ENCRYPTING} ${(progress * 100).toInt()}%",
                            throttled = true
                        )
                    }
                    finalPath = tempEncFile.absolutePath
                    finalCaption = if (caption != null) "$caption [ENC]" else "$originalFileName [ENC]"
                    transferRepository.updateRemoteUniqueId(tempId, tempId, 0, finalPath)
                } catch (e: Exception) {
                    transferRepository.updateTransferManual(
                        tempId,
                        0f,
                        "${TelegramTransferStatus.FAILED}: Encryption failed"
                    )
                    return@enqueueTransfer
                }
            }

            val mime = TelegramDriveFileUtils.getMimeType(originalFileName)
            val inputContent: TdApi.InputMessageContent = if (!isSecure && uploadMode == TelegramUploadMode.MEDIA) {
                when {
                    mime.startsWith("image/", ignoreCase = true) &&
                        !mime.equals("image/gif", ignoreCase = true) &&
                        !mime.equals("image/svg+xml", ignoreCase = true) -> {
                        TdApi.InputMessagePhoto(
                            TdApi.InputFileLocal(finalPath),
                            null,
                            IntArray(0),
                            0,
                            0,
                            TdApi.FormattedText(finalCaption, emptyArray()),
                            false,
                            null,
                            false
                        )
                    }
                    mime.startsWith("video/", ignoreCase = true) -> {
                        TdApi.InputMessageVideo(
                            TdApi.InputFileLocal(finalPath),
                            null,
                            null,
                            0,
                            IntArray(0),
                            0,
                            0,
                            0,
                            true,
                            TdApi.FormattedText(finalCaption, emptyArray()),
                            false,
                            null,
                            false
                        )
                    }
                    else -> TdApi.InputMessageDocument(
                        TdApi.InputFileLocal(finalPath),
                        null,
                        false,
                        TdApi.FormattedText(finalCaption, emptyArray())
                    )
                }
            } else {
                TdApi.InputMessageDocument(
                    TdApi.InputFileLocal(finalPath),
                    null,
                    false,
                    TdApi.FormattedText(finalCaption, emptyArray())
                )
            }

            gateway.send(
                TdApi.SendMessage(
                    targetChatId,
                    null,
                    null,
                    null,
                    null,
                    inputContent
                )
            ) { result ->
                if (result is TdApi.Message) {
                    onMessageSent(result.id)
                    val tdFile = extractTdFile(result.content)
                    if (tdFile != null) {
                        transferRepository.updateRemoteUniqueId(tempId, tdFile.remote.uniqueId, tdFile.id, finalPath)
                        if (tdFile.remote.isUploadingCompleted) {
                            transferRepository.updateTransferManual(
                                tdFile.remote.uniqueId,
                                1f,
                                TelegramTransferStatus.COMPLETED
                            )
                        }
                        if (savedMessagesChatId != 0L && !finalCaption.contains("[TD_SPLIT|")) {
                            sendFileMetadata(result.id, originalFileName, virtualFolderId, isSecure)
                        }
                    } else {
                        transferRepository.updateTransferManual(tempId, 1f, TelegramTransferStatus.COMPLETED)
                    }
                } else {
                    val err = (result as? TdApi.Error)?.message ?: "SendMessage failed"
                    transferRepository.updateTransferManual(tempId, 0f, "${TelegramTransferStatus.FAILED}: $err")
                }
            }

            transferRepository.waitForCompletion(tempId)
            val finalTransfer = database.getAllTransfersSync().firstOrNull {
                it.remoteUniqueId == tempId || (it.localPath != null && it.localPath == finalPath)
            }
            val succeeded = finalTransfer == null || finalTransfer.status == TelegramTransferStatus.COMPLETED
            if (succeeded &&
                _rcloneMirrorEnabled.value &&
                _rcloneMirrorRemote.value.isNotBlank() &&
                !finalCaption.contains("[TD_SPLIT|")
            ) {
                val srcFile = File(filePath)
                if (srcFile.exists() && srcFile.isFile) {
                    val mirrorRemote = _rcloneMirrorRemote.value
                    val mirrorSubPath = _rcloneMirrorPath.value
                    val dstRemote = if (mirrorSubPath.isBlank()) originalFileName else "$mirrorSubPath/$originalFileName"
                    runCatching {
                        RcloneEngine.copyFile(
                            context = context,
                            srcFs = srcFile.parentFile?.absolutePath ?: srcFile.absolutePath,
                            srcRemote = srcFile.name,
                            dstFs = RcloneEngine.normalizeRemoteFs(mirrorRemote),
                            dstRemote = dstRemote,
                            async = false
                        )
                    }
                }
            }
            onUploadFinished?.invoke(succeeded)
            fetchFiles(targetChatId)
        } finally {
            runCatching { tempEncFile?.delete() }
            if (deleteSourceAfter) runCatching { File(filePath).delete() }
            enforceStorageBudget(force = false)
        }
    }
}

internal fun TelegramDriveRepository.sendFileMetadata(messageId: Long, fileName: String, virtualFolderId: String?, isEncrypted: Boolean) {
    val meta = FileMetadata(messageId, fileName, virtualFolderId, isEncrypted)
    val text = "$TelegramDriveRepository.FILE_META_PREFIX\n\n${TelegramManifestCodec.encodeFileMetadata(meta)}"
    gateway.send(
        TdApi.SendMessage(
            savedMessagesChatId,
            null,
            null,
            null,
            null,
            TdApi.InputMessageText(TdApi.FormattedText(text, emptyArray()), null, true)
        )
    ) { result ->
        if (result is TdApi.Message) {
            synchronized(manifestLock) {
                val ids = currentManifest.fileMetadataIds.toMutableMap().apply { put(messageId.toString(), result.id) }
                currentManifest = currentManifest.copy(fileMetadataIds = ids)
            }
        }
    }
}

internal fun TelegramDriveRepository.sendSplitMasterMetadata(
    groupId: String,
    name: String,
    size: Long,
    mime: String,
    parts: Int,
    vfId: String?,
    encrypted: Boolean,
    ids: List<Long>
) {
    val master = SplitFileMaster(
        groupId = groupId,
        originalName = name,
        totalSize = size,
        mimeType = mime,
        totalParts = parts,
        virtualFolderId = vfId,
        isEncrypted = encrypted,
        partMessageIds = ids,
        chunkSizeBytes = _splitThresholdMode.value.chunkBytes
    )
    val text = "$TelegramDriveRepository.FILE_META_PREFIX\n\n${TelegramManifestCodec.encodeSplitMaster(master)}"
    gateway.send(
        TdApi.SendMessage(
            savedMessagesChatId,
            null,
            null,
            null,
            null,
            TdApi.InputMessageText(TdApi.FormattedText(text, emptyArray()), null, true)
        )
    ) { result ->
        val finalMaster = if (result is TdApi.Message) master.copy(metadataMessageId = result.id) else master
        synchronized(manifestLock) {
            val masters = currentManifest.splitFileMasters.toMutableMap().apply { put(groupId, finalMaster) }
            currentManifest = currentManifest.copy(splitFileMasters = masters)
        }
        saveCloudManifest()
    }
}

/**
 * Registers a progressive loopback HTTP/1.1 Range stream for an unencrypted single-part
 * Telegram video or audio file so Emre's ViewerScreen can play and seek immediately.
 */

fun TelegramDriveRepository.uploadFromUrl(
    url: String,
    customName: String? = null,
    chatId: Long? = null,
    virtualFolderId: String = "0",
    encrypt: Boolean = defaultEncryptOnUpload.value,
    uploadMode: TelegramUploadMode = this.uploadMode.value,
    onProgress: (String) -> Unit = {},
    onComplete: (Result<String>) -> Unit = {}
) {
    scope.launch {
        onProgress("Downloading from URL…")
        val fetched = TelegramDrivePowerTools.fetchUrlToTempFile(
            context = context,
            rawUrl = url,
            customFileName = customName
        ) { read, total ->
            val msg = if (total > 0L) {
                val pct = ((read * 100L) / total).toInt().coerceIn(0, 100)
                "Fetching URL ($pct%)…"
            } else {
                "Fetching URL (${TelegramDriveFileUtils.formatSize(read)})…"
            }
            onProgress(msg)
        }
        fetched.onSuccess { res ->
            onProgress("Uploading ${res.displayName}…")
            uploadFile(
                filePath = res.file.absolutePath,
                originalFileName = res.displayName,
                chatId = chatId,
                virtualFolderId = virtualFolderId,
                encryptOnUpload = encrypt,
                uploadMode = uploadMode,
                deleteSourceAfter = true
            )
            withContext(Dispatchers.Main) { onComplete(Result.success(res.displayName)) }
        }.onFailure { err ->
            withContext(Dispatchers.Main) { onComplete(Result.failure(err)) }
        }
    }
}

fun TelegramDriveRepository.createTextNote(
    title: String,
    content: String,
    isMarkdown: Boolean = true,
    chatId: Long? = null,
    virtualFolderId: String = "0",
    encrypt: Boolean = defaultEncryptOnUpload.value,
    onComplete: (Result<String>) -> Unit = {}
) {
    scope.launch {
        val result = runCatching {
            val ext = if (isMarkdown) ".md" else ".txt"
            val baseTitle = title.trim().ifBlank { "Note_${System.currentTimeMillis()}" }
            val fileName = if (baseTitle.endsWith(".md", true) || baseTitle.endsWith(".txt", true)) {
                baseTitle
            } else {
                "$baseTitle$ext"
            }
            val safeName = fileName.replace(Regex("""[\\/:*?"<>|]"""), "_")
            val staged = File(TelegramDriveFileUtils.scopedStagingDir(context), "note_${System.nanoTime()}_$safeName")
            staged.writeText(content, Charsets.UTF_8)
            uploadFile(
                filePath = staged.absolutePath,
                originalFileName = safeName,
                chatId = chatId,
                virtualFolderId = virtualFolderId,
                encryptOnUpload = encrypt,
                uploadMode = TelegramUploadMode.ORIGINAL,
                deleteSourceAfter = true
            )
            safeName
        }
        withContext(Dispatchers.Main) { onComplete(result) }
    }
}


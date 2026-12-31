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

fun TelegramDriveRepository.togglePinnedOffline(file: TelegramDriveItem.File, onMessage: (String) -> Unit = {}) {
    val nextPinned = !file.isPinnedOffline
    scope.launch {
        database.updatePinnedOffline(file.id, file.parentChatId, nextPinned)
        if (nextPinned) {
            val localPath = _liveThumbnailPaths.value[file.telegramFileId]
                ?.takeIf { it.isNotEmpty() }
                ?: file.localPath?.takeIf { it.isNotEmpty() }
            val exists = localPath != null && File(localPath).exists() && File(localPath).length() > 0L
            if (!exists) {
                downloadFile(
                    file = file,
                    onError = { err -> onMessage(err) },
                    onReady = { onMessage("Saved offline: ${file.name}") }
                )
            } else {
                onMessage("Pinned offline: ${file.name}")
            }
        } else {
            onMessage("Removed offline pin: ${file.name}")
        }
    }
}

/**
 * Marks a folder (virtual or chat folder) and all its descendant files as offline-pinned
 * so cache eviction and `clearScopedCache` skip them, downloading uncached files if needed.
 */
fun TelegramDriveRepository.toggleFolderPinnedOffline(folder: TelegramDriveItem.Folder, onMessage: (String) -> Unit = {}) {
    val nextPinned = !folder.isPinnedOffline
    scope.launch {
        val childEntities = if (folder.isVirtual && !folder.virtualId.isNullOrBlank()) {
            database.getFilesInVirtualSubtreeSync(folder.virtualId)
        } else {
            database.getFilesInChatSync(folder.telegramChatId)
        }
        val pairs = buildList {
            add(folder.id to folder.parentChatId)
            childEntities.forEach { add(it.id to it.parentChatId) }
        }
        database.updatePinnedOfflineBatch(pairs, nextPinned)
        if (nextPinned) {
            var queued = 0
            childEntities.mapNotNull { it.toDomain() as? TelegramDriveItem.File }.forEach { f ->
                val cached = f.localPath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                if (cached == null) {
                    downloadFile(file = f)
                    queued++
                }
            }
            val suffix = if (queued > 0) " ($queued downloading)" else ""
            onMessage("Pinned folder offline: ${folder.name}$suffix")
        } else {
            onMessage("Removed offline pin: ${folder.name}")
        }
    }
}

/**
 * One-tap virtual auto-organization of loose files in Saved Messages purely in the
 * cloud manifest (zero re-uploads, zero Telegram message forwarding).
 */
fun TelegramDriveRepository.autoOrganizeSavedMessagesSync(
    mode: TelegramAutoOrganizeMode,
    targetChatId: Long = savedMessagesChatId
): TelegramAutoOrganizeResult {
    if (targetChatId == 0L) {
        return TelegramAutoOrganizeResult(0, 0, mode)
    }
    val looseFiles = database.getItemsSync(targetChatId, "0")
        .filter { !it.isFolder }
        .mapNotNull { it.toDomain() as? TelegramDriveItem.File }
    if (looseFiles.isEmpty()) {
        return TelegramAutoOrganizeResult(0, 0, mode)
    }

    var createdFolders = 0
    val dbUpdates = ArrayList<Pair<Long, String>>(looseFiles.size)
    synchronized(manifestLock) {
        val folders = currentManifest.virtualFolders.toMutableMap()
        val mappings = currentManifest.fileMappings.toMutableMap()

        fun ensurePathInMap(segments: List<String>): String {
            var parent = "0"
            for (raw in segments) {
                val clean = raw.trim()
                if (clean.isEmpty()) continue
                val existing = folders.values.firstOrNull {
                    it.parentId == parent && it.name.equals(clean, ignoreCase = true)
                }
                if (existing != null) {
                    parent = existing.id
                } else {
                    val newId = "vf_${System.nanoTime()}_${createdFolders}"
                    folders[newId] = VirtualFolder(
                        id = newId,
                        name = clean,
                        parentId = parent,
                        isSecure = false
                    )
                    parent = newId
                    createdFolders++
                }
            }
            return parent
        }

        looseFiles.forEach { file ->
            val segments = TelegramDriveFileUtils.computeAutoOrganizePath(
                name = file.name,
                mimeType = file.mimeType,
                createdAtMs = file.createdAt,
                mode = mode
            )
            val destVfId = ensurePathInMap(segments)
            if (destVfId != "0") {
                mappings[file.id.toString()] = destVfId
                dbUpdates.add(file.id to destVfId)
            }
        }

        if (createdFolders > 0 || dbUpdates.isNotEmpty()) {
            currentManifest = currentManifest.copy(
                virtualFolders = folders,
                fileMappings = mappings,
                updatedAt = System.currentTimeMillis() / 1000L
            )
        }
    }
    if (createdFolders > 0) {
        syncVirtualFoldersToDb()
    }
    if (dbUpdates.isNotEmpty()) {
        database.updateVirtualParentBatch(dbUpdates)
    }
    return TelegramAutoOrganizeResult(
        movedCount = dbUpdates.size,
        createdFoldersCount = createdFolders,
        mode = mode
    )
}

fun TelegramDriveRepository.autoOrganizeSavedMessages(
    mode: TelegramAutoOrganizeMode,
    onComplete: (TelegramAutoOrganizeResult) -> Unit = {}
) {
    scope.launch {
        val result = autoOrganizeSavedMessagesSync(mode)
        if (result.movedCount > 0 || result.createdFoldersCount > 0) {
            saveCloudManifest()
        }
        onComplete(result)
    }
}

/**
 * Copies Telegram Drive files straight to any configured [RcloneEngine] remote.
 * Ensures each file is locally cached first, then invokes `RcloneEngine.copyFile`.
 */
fun TelegramDriveRepository.copyFilesToRclone(
    files: List<TelegramDriveItem.File>,
    remoteName: String,
    remotePath: String = "",
    onProgress: (String) -> Unit = {},
    onComplete: (Int, Int) -> Unit = { _, _ -> }
) {
    val cleanRemote = remoteName.trim().removeSuffix(":")
    if (files.isEmpty() || cleanRemote.isEmpty()) {
        onComplete(0, files.size)
        return
    }
    val cleanSubPath = RcloneEngine.normalizeSubPath(remotePath)
    val dstFs = RcloneEngine.normalizeRemoteFs(cleanRemote)
    scope.launch {
        var succeeded = 0
        var failed = 0
        files.forEachIndexed { idx, file ->
            onProgress("Copying ${idx + 1}/${files.size}: ${file.name}")
            val transferKey = "rclone_${file.id}_${System.nanoTime()}"
            transferRepository.addManualTransfer(
                remoteUniqueId = transferKey,
                fileName = "${file.name} → $cleanRemote:",
                isDownload = false,
                totalSize = file.size,
                status = TelegramTransferStatus.PREPARING
            )
            val localFile: File? = run {
                val cached = _liveThumbnailPaths.value[file.telegramFileId]
                    ?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                    ?: file.localPath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                if (cached != null && !file.isEncrypted && !file.isSplit) {
                    cached
                } else {
                    val deferred = CompletableDeferred<File?>()
                    downloadFile(
                        file = file,
                        onError = { deferred.complete(null) },
                        onReady = { ready -> deferred.complete(ready) }
                    )
                    runCatching { deferred.await() }.getOrNull()
                }
            }
            if (localFile == null || !localFile.exists()) {
                failed++
                transferRepository.updateTransferManual(transferKey, 0f, "${TelegramTransferStatus.FAILED}: Download failed")
                return@forEachIndexed
            }
            transferRepository.updateTransferManual(transferKey, 0.5f, TelegramTransferStatus.UPLOADING)
            val srcParent = localFile.parentFile?.absolutePath ?: localFile.absolutePath
            val dstRemote = if (cleanSubPath.isBlank()) file.name else "$cleanSubPath/${file.name}"
            val res = RcloneEngine.copyFile(
                context = context,
                srcFs = srcParent,
                srcRemote = localFile.name,
                dstFs = dstFs,
                dstRemote = dstRemote,
                async = false
            )
            if (res.isSuccess) {
                succeeded++
                transferRepository.updateTransferManual(transferKey, 1f, TelegramTransferStatus.COMPLETED)
            } else {
                failed++
                val err = res.exceptionOrNull()?.message ?: "Rclone copy failed"
                transferRepository.updateTransferManual(transferKey, 0f, "${TelegramTransferStatus.FAILED}: $err")
            }
        }
        if (succeeded > 0) {
            RcloneEngine.invalidateDirectoryCache(cleanRemote, cleanSubPath, context)
        }
        onComplete(succeeded, failed)
    }
}

// =========================================================================
// Power Tools: Smart Filters, Shortcuts, Captions, Batch Rename, Trash,
// Duplicates, URL Fetch, In-Drive Notes, Cloud ZIP, Rclone Pull,
// Multi-Account Copy, Forward, LAN QR Share, EXIF Inspector, Converter/OCR,
// Watched Folders, Manifest Snapshot, Chat Storage Breakdown
// =========================================================================

internal suspend fun TelegramDriveRepository.ensureDecryptedLocalFile(file: TelegramDriveItem.File): File? {
    val cached = _liveThumbnailPaths.value[file.telegramFileId]
        ?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
        ?: file.localPath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
    if (cached != null && !file.isEncrypted && !file.isSplit) {
        return cached
    }
    val deferred = CompletableDeferred<File?>()
    downloadFile(
        file = file,
        onError = { deferred.complete(null) },
        onReady = { ready -> deferred.complete(ready) }
    )
    return runCatching { deferred.await() }.getOrNull()
}

fun TelegramDriveRepository.saveSmartFilter(filter: TelegramSmartFilter) {
    synchronized(manifestLock) {
        val next = currentManifest.smartFilters.toMutableMap()
        next[filter.id] = filter
        currentManifest = currentManifest.copy(
            smartFilters = next,
            updatedAt = System.currentTimeMillis() / 1000L
        )
        _smartFilters.value = next.values.sortedByDescending { it.createdAt }
    }
    scope.launch { saveCloudManifest() }
}

fun TelegramDriveRepository.deleteSmartFilter(filterId: String) {
    synchronized(manifestLock) {
        val next = currentManifest.smartFilters.toMutableMap()
        next.remove(filterId)
        currentManifest = currentManifest.copy(
            smartFilters = next,
            updatedAt = System.currentTimeMillis() / 1000L
        )
        _smartFilters.value = next.values.sortedByDescending { it.createdAt }
    }
    scope.launch { saveCloudManifest() }
}

fun TelegramDriveRepository.updateFolderCoverAndNote(
    virtualFolderId: String,
    coverFileId: Long = 0L,
    coverThumbPath: String? = null,
    note: String = ""
) {
    synchronized(manifestLock) {
        val existing = currentManifest.virtualFolders[virtualFolderId] ?: return
        val updated = existing.copy(
            coverFileId = coverFileId,
            coverThumbPath = coverThumbPath?.takeIf { it.isNotBlank() },
            note = note.trim()
        )
        val nextMap = currentManifest.virtualFolders.toMutableMap().apply { put(virtualFolderId, updated) }
        currentManifest = currentManifest.copy(
            virtualFolders = nextMap,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    database.notifyItemsChanged()
    scope.launch { saveCloudManifest() }
}

fun TelegramDriveRepository.addFileShortcuts(files: List<TelegramDriveItem.File>, targetVirtualFolderId: String): Int {
    if (files.isEmpty() || targetVirtualFolderId.isBlank() || targetVirtualFolderId == "0") return 0
    var added = 0
    synchronized(manifestLock) {
        val next = currentManifest.fileShortcuts.mapValues { it.value.toMutableSet() }.toMutableMap()
        files.forEach { f ->
            val key = "${f.parentChatId}_${f.id}"
            if (f.virtualParentId != targetVirtualFolderId) {
                if (next.getOrPut(key) { linkedSetOf() }.add(targetVirtualFolderId)) added++
            }
        }
        if (added > 0) {
            currentManifest = currentManifest.copy(
                fileShortcuts = next.mapValues { it.value.toSet() },
                updatedAt = System.currentTimeMillis() / 1000L
            )
        }
    }
    if (added > 0) {
        database.notifyItemsChanged()
        scope.launch { saveCloudManifest() }
    }
    return added
}

fun TelegramDriveRepository.removeFileShortcut(file: TelegramDriveItem.File, virtualFolderId: String) {
    val key = "${file.parentChatId}_${file.id}"
    synchronized(manifestLock) {
        val next = currentManifest.fileShortcuts.mapValues { it.value.toMutableSet() }.toMutableMap()
        next[key]?.remove(virtualFolderId)
        if (next[key]?.isEmpty() == true) next.remove(key)
        currentManifest = currentManifest.copy(
            fileShortcuts = next.mapValues { it.value.toSet() },
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    database.notifyItemsChanged()
    scope.launch { saveCloudManifest() }
}

fun TelegramDriveRepository.batchEditCaptionsAndTags(
    files: List<TelegramDriveItem.File>,
    appendTags: List<String> = emptyList(),
    removeTags: List<String> = emptyList(),
    replaceCaption: String? = null,
    onComplete: (Int) -> Unit = {}
) {
    if (files.isEmpty()) {
        onComplete(0)
        return
    }
    val cleanAppend = appendTags.mapNotNull { raw ->
        val t = raw.trim().removePrefix("#").lowercase(Locale.ROOT)
        if (t.isNotBlank()) "#$t" else null
    }.distinct()
    val cleanRemove = removeTags.mapNotNull { raw ->
        val t = raw.trim().removePrefix("#").lowercase(Locale.ROOT)
        if (t.isNotBlank()) "#$t" else null
    }.toSet()

    scope.launch {
        var updated = 0
        files.forEach { file ->
            val baseCaption = replaceCaption?.trim() ?: file.caption.trim()
            val existingTags = TelegramDriveFileUtils.extractHashtags(baseCaption) +
                file.tags.split(Regex("\\s+")).filter { it.isNotBlank() }.map {
                    if (it.startsWith("#")) it.lowercase(Locale.ROOT) else "#${it.lowercase(Locale.ROOT)}"
                }
            val finalTags = (existingTags + cleanAppend).distinct().filterNot { it in cleanRemove }
            // Strip removed tags from caption text and append newly added tags not already present
            var newCaption = baseCaption
            cleanRemove.forEach { rem ->
                newCaption = newCaption.replace(Regex("(?i)(^|\\s)${Regex.escape(rem)}(?=\\s|$)"), " ")
            }
            val captionLower = newCaption.lowercase(Locale.ROOT)
            val toAppendInText = cleanAppend.filter { it !in captionLower }
            if (toAppendInText.isNotEmpty()) {
                newCaption = listOf(newCaption.trim(), toAppendInText.joinToString(" "))
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
            }
            newCaption = newCaption.trim()
            val indexedTags = TelegramDriveFileUtils.formatTagsForIndex(finalTags)
            database.updateCaptionAndTags(file.id, file.parentChatId, newCaption, indexedTags)
            // Push caption update to Telegram via TDLib (best-effort; local DB & FTS4 already updated)
            if (file.parentChatId != 0L && file.id > 0L) {
                val tdCaption = TdApi.FormattedText(newCaption, emptyArray())
                gateway.send(TdApi.EditMessageCaption(file.parentChatId, file.id, null, tdCaption, false))
            }
            updated++
        }
        withContext(Dispatchers.Main) { onComplete(updated) }
    }
}

fun TelegramDriveRepository.batchRenameFiles(
    files: List<TelegramDriveItem.File>,
    rule: TelegramBatchRenameRule
): Int {
    if (files.isEmpty()) return 0
    val previews = TelegramDrivePowerTools.previewBatchRename(files, rule)
    var changed = 0
    synchronized(manifestLock) {
        val names = currentManifest.virtualDisplayNames.toMutableMap()
        previews.forEach { (file, newName) ->
            if (newName != file.name && newName.isNotBlank()) {
                names["${file.parentChatId}_${file.id}"] = newName
                database.updateDisplayName(file.id, file.parentChatId, newName)
                changed++
            }
        }
        if (changed > 0) {
            currentManifest = currentManifest.copy(
                virtualDisplayNames = names,
                updatedAt = System.currentTimeMillis() / 1000L
            )
        }
    }
    if (changed > 0) {
        scope.launch { saveCloudManifest() }
    }
    return changed
}

fun TelegramDriveRepository.moveFilesToTrash(files: List<TelegramDriveItem.File>): Int {
    if (files.isEmpty()) return 0
    val savedOrigins = database.moveItemsToTrash(files.map { it.id to it.parentChatId })
    if (savedOrigins.isNotEmpty()) {
        synchronized(manifestLock) {
            val tp = currentManifest.trashedOriginalParents.toMutableMap().apply { putAll(savedOrigins) }
            currentManifest = currentManifest.copy(
                trashedOriginalParents = tp,
                updatedAt = System.currentTimeMillis() / 1000L
            )
        }
        scope.launch { saveCloudManifest() }
    }
    return savedOrigins.size
}

fun TelegramDriveRepository.restoreFilesFromTrash(files: List<TelegramDriveItem.File>): Int {
    if (files.isEmpty()) return 0
    val restored = database.restoreItemsFromTrash(files.map { it.id to it.parentChatId })
    if (restored.isNotEmpty()) {
        synchronized(manifestLock) {
            val tp = currentManifest.trashedOriginalParents.toMutableMap()
            val fm = currentManifest.fileMappings.toMutableMap()
            restored.forEach { (key, targetVf) ->
                tp.remove(key)
                val fid = key.substringAfter('_')
                if (targetVf == "0") fm.remove(fid) else fm[fid] = targetVf
            }
            currentManifest = currentManifest.copy(
                trashedOriginalParents = tp,
                fileMappings = fm,
                updatedAt = System.currentTimeMillis() / 1000L
            )
        }
        scope.launch { saveCloudManifest() }
    }
    return restored.size
}

fun TelegramDriveRepository.observeTrashItems(): Flow<List<TelegramDriveItem.File>> =
    database.observeTrashItems()
        .conflate()
        .map { list -> list.mapNotNull { it.toDomain() as? TelegramDriveItem.File } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

fun TelegramDriveRepository.emptyTrash(onComplete: (Int) -> Unit = {}) {
    scope.launch {
        val trashed = database.getTrashItemsSync().mapNotNull { it.toDomain() as? TelegramDriveItem.File }
        if (trashed.isNotEmpty()) {
            permanentlyDeleteItems(trashed)
            synchronized(manifestLock) {
                val tp = currentManifest.trashedOriginalParents.toMutableMap()
                trashed.forEach { tp.remove("${it.parentChatId}_${it.id}") }
                currentManifest = currentManifest.copy(
                    trashedOriginalParents = tp,
                    updatedAt = System.currentTimeMillis() / 1000L
                )
            }
            saveCloudManifest()
        }
        withContext(Dispatchers.Main) { onComplete(trashed.size) }
    }
}

fun TelegramDriveRepository.cleanupDuplicates(
    groups: List<TelegramDuplicateGroup>,
    mode: TelegramDuplicateKeepMode
): Int {
    val redundant = TelegramDrivePowerTools.selectDuplicatesToTrash(groups, mode)
    return moveFilesToTrash(redundant)
}


fun TelegramDriveRepository.zipCloudFilesAndUpload(
    files: List<TelegramDriveItem.File>,
    zipName: String,
    chatId: Long? = null,
    virtualFolderId: String = "0",
    onProgress: (String) -> Unit = {},
    onComplete: (Result<String>) -> Unit = {}
) {
    scope.launch {
        val result = runCatching {
            require(files.isNotEmpty()) { "No files selected" }
            val localSources = mutableListOf<Pair<File, String>>()
            files.forEachIndexed { idx, file ->
                onProgress("Preparing ${idx + 1}/${files.size}: ${file.name}")
                val local = ensureDecryptedLocalFile(file)
                if (local != null && local.exists()) {
                    localSources.add(local to file.name)
                }
            }
            require(localSources.isNotEmpty()) { "Could not download any selected files" }
            onProgress("Building ZIP archive…")
            val finalName = zipName.trim().ifBlank { "archive_${System.currentTimeMillis()}" }
                .let { if (it.endsWith(".zip", true)) it else "$it.zip" }
            val safeName = finalName.replace(Regex("""[\\/:*?"<>|]"""), "_")
            val outZip = File(TelegramDriveFileUtils.scopedStagingDir(context), "zip_${System.nanoTime()}_$safeName")
            TelegramDrivePowerTools.buildZipArchive(localSources, outZip)
            onProgress("Uploading $safeName…")
            uploadFile(
                filePath = outZip.absolutePath,
                originalFileName = safeName,
                chatId = chatId,
                virtualFolderId = virtualFolderId,
                uploadMode = TelegramUploadMode.ORIGINAL,
                deleteSourceAfter = true
            )
            safeName
        }
        withContext(Dispatchers.Main) { onComplete(result) }
    }
}

fun TelegramDriveRepository.peekCloudZip(
    file: TelegramDriveItem.File,
    onComplete: (Result<List<TelegramZipEntryInfo>>) -> Unit
) {
    scope.launch {
        val res = runCatching {
            val local = ensureDecryptedLocalFile(file) ?: throw IllegalStateException("Could not download archive")
            TelegramDrivePowerTools.listZipEntries(local)
        }
        withContext(Dispatchers.Main) { onComplete(res) }
    }
}

fun TelegramDriveRepository.extractSingleZipEntryFromCloud(
    file: TelegramDriveItem.File,
    entryName: String,
    uploadBackToFolder: Boolean,
    targetChatId: Long? = null,
    targetVirtualFolderId: String = "0",
    onComplete: (Result<File>) -> Unit
) {
    scope.launch {
        val res = runCatching {
            val local = ensureDecryptedLocalFile(file) ?: throw IllegalStateException("Could not download archive")
            val outDir = if (uploadBackToFolder) {
                TelegramDriveFileUtils.scopedStagingDir(context)
            } else {
                File(
                    android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                    "Emre/Extracted"
                )
            }
            val extracted = TelegramDrivePowerTools.extractSingleZipEntry(local, entryName, outDir)
                ?: throw IllegalStateException("Entry not found in archive")
            if (uploadBackToFolder) {
                uploadFile(
                    filePath = extracted.absolutePath,
                    originalFileName = extracted.name,
                    chatId = targetChatId,
                    virtualFolderId = targetVirtualFolderId,
                    uploadMode = TelegramUploadMode.ORIGINAL,
                    deleteSourceAfter = true
                )
            }
            extracted
        }
        withContext(Dispatchers.Main) { onComplete(res) }
    }
}

fun TelegramDriveRepository.pullFilesFromRclone(
    remoteName: String,
    entries: List<RcloneEntry>,
    targetChatId: Long? = null,
    targetVirtualFolderId: String = "0",
    encrypt: Boolean = defaultEncryptOnUpload.value,
    onProgress: (String) -> Unit = {},
    onComplete: (Int, Int) -> Unit = { _, _ -> }
) {
    val cleanRemote = remoteName.trim().removeSuffix(":")
    val files = entries.filter { !it.isDir }
    if (files.isEmpty() || cleanRemote.isEmpty()) {
        onComplete(0, 0)
        return
    }
    val srcFs = RcloneEngine.normalizeRemoteFs(cleanRemote)
    scope.launch {
        var succeeded = 0
        var failed = 0
        val stagingDir = TelegramDriveFileUtils.scopedStagingDir(context)
        files.forEachIndexed { idx, entry ->
            onProgress("Pulling ${idx + 1}/${files.size}: ${entry.name}")
            val safeName = entry.name.replace(Regex("""[\\/:*?"<>|]"""), "_")
            val localDest = File(stagingDir, "rclone_pull_${System.nanoTime()}_$safeName")
            val res = RcloneEngine.copyFile(
                context = context,
                srcFs = srcFs,
                srcRemote = entry.path,
                dstFs = stagingDir.absolutePath,
                dstRemote = localDest.name,
                async = false
            )
            if (res.isSuccess && localDest.exists() && localDest.length() > 0L) {
                uploadFile(
                    filePath = localDest.absolutePath,
                    originalFileName = entry.name,
                    chatId = targetChatId,
                    virtualFolderId = targetVirtualFolderId,
                    encryptOnUpload = encrypt,
                    deleteSourceAfter = true
                )
                succeeded++
            } else {
                runCatching { localDest.delete() }
                failed++
            }
        }
        withContext(Dispatchers.Main) { onComplete(succeeded, failed) }
    }
}

fun TelegramDriveRepository.copyFilesToAnotherAccount(
    files: List<TelegramDriveItem.File>,
    targetAccountId: String,
    onProgress: (String) -> Unit = {},
    onComplete: (Int, Int) -> Unit = { _, _ -> }
) {
    if (files.isEmpty() || targetAccountId.isBlank()) {
        onComplete(0, files.size)
        return
    }
    scope.launch {
        val targetRepo = runCatching {
            TelegramDriveGraph.getForAccount(context, targetAccountId).driveRepository
        }.getOrNull()
        if (targetRepo == null) {
            withContext(Dispatchers.Main) { onComplete(0, files.size) }
            return@launch
        }
        var succeeded = 0
        var failed = 0
        files.forEachIndexed { idx, file ->
            onProgress("Copying ${idx + 1}/${files.size}: ${file.name}")
            val local = ensureDecryptedLocalFile(file)
            if (local != null && local.exists()) {
                val staged = File(
                    TelegramDriveFileUtils.scopedStagingDir(context),
                    "xacct_${System.nanoTime()}_${file.name.replace(Regex("""[\\/:*?"<>|]"""), "_")}"
                )
                runCatching { local.copyTo(staged, overwrite = true) }.onSuccess {
                    targetRepo.uploadFile(
                        filePath = staged.absolutePath,
                        originalFileName = file.name,
                        deleteSourceAfter = true
                    )
                    succeeded++
                }.onFailure { failed++ }
            } else {
                failed++
            }
        }
        withContext(Dispatchers.Main) { onComplete(succeeded, failed) }
    }
}

fun TelegramDriveRepository.forwardFilesToChat(
    files: List<TelegramDriveItem.File>,
    targetChatId: Long,
    onComplete: (Boolean, String) -> Unit = { _, _ -> }
) {
    if (files.isEmpty() || targetChatId == 0L) {
        onComplete(false, "Select files and a destination chat")
        return
    }
    scope.launch {
        val bySourceChat = files.groupBy { it.parentChatId }
        var forwarded = 0
        bySourceChat.forEach { (fromChat, group) ->
            val ids = group.map { it.id }.toLongArray()
            val deferred = CompletableDeferred<Boolean>()
            gateway.send(
                TdApi.ForwardMessages(
                    targetChatId,
                    null,
                    fromChat,
                    ids,
                    null,
                    false,
                    false
                )
            ) { obj ->
                deferred.complete(obj !is TdApi.Error)
            }
            if (runCatching { deferred.await() }.getOrDefault(false)) {
                forwarded += group.size
            }
        }
        withContext(Dispatchers.Main) {
            if (forwarded > 0) {
                onComplete(true, "Forwarded $forwarded file${if (forwarded == 1) "" else "s"}")
            } else {
                onComplete(false, "Could not forward files to that chat")
            }
        }
    }
}

fun TelegramDriveRepository.startLanShareForFile(
    file: TelegramDriveItem.File,
    ttlMinutes: Int = 30,
    onComplete: (Result<TelegramLanShareSession>) -> Unit
) {
    scope.launch {
        val res = runCatching {
            val ttlMs = ttlMinutes.coerceIn(5, 180) * 60L * 1000L
            val mime = file.mimeType.ifBlank { TelegramDriveFileUtils.getMimeType(file.name) }
            val cached = _liveThumbnailPaths.value[file.telegramFileId]
                ?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                ?: file.localPath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
            val session = if (cached != null && !file.isEncrypted && !file.isSplit) {
                TelegramLanShareManager.startLocalFileShare(cached, file.name, mime, ttlMs)
            } else if (!file.isEncrypted && !file.isSplit && file.telegramFileId > 0) {
                val loopback = streamServer.registerTdlibStream(
                    fileId = file.telegramFileId,
                    totalSize = file.size,
                    mimeType = mime,
                    fileName = file.name,
                    chatId = file.parentChatId,
                    messageId = file.id
                )
                TelegramLanShareManager.startLoopbackProxyShare(loopback, file.name, mime, ttlMs)
            } else {
                val local = ensureDecryptedLocalFile(file)
                    ?: throw IllegalStateException("Could not prepare file for LAN share")
                TelegramLanShareManager.startLocalFileShare(local, file.name, mime, ttlMs)
            }
            _activeLanShare.value = session
            session
        }
        withContext(Dispatchers.Main) { onComplete(res) }
    }
}

fun TelegramDriveRepository.stopLanShare() {
    _activeLanShare.value?.let { TelegramLanShareManager.revokeToken(it.token) }
    _activeLanShare.value = null
}


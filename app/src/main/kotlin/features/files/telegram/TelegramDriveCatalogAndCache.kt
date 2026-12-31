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

// ==================== Catalog Queries ====================

/**
 * Pure O(1) RAM-only snapshot (NEVER hits SQLite on the UI thread) so tapping tiles/folders
 * transitions immediately without blocking the main thread. Returns null on cold miss until
 * [observeItems] emits its first Dispatchers.IO result.
 */
fun TelegramDriveRepository.getCachedItemsSnapshot(
    chatId: Long?,
    virtualParentId: String = "0",
    searchQuery: String = ""
): List<TelegramDriveItem>? {
    if (searchQuery.isNotBlank()) return null
    val targetChat = chatId ?: savedMessagesChatId
    if (targetChat == 0L) return emptyList()
    val key = "$targetChat:$virtualParentId"
    return synchronized(folderItemsCacheLock) { cachedFolderItems[key] }
}

fun TelegramDriveRepository.observeItems(
    chatId: Long?,
    virtualParentId: String = "0",
    searchQuery: String = "",
    scopeSearchToFolder: Boolean = false,
    extFilter: String? = null,
    minSizeBytes: Long? = null,
    maxSizeBytes: Long? = null
): Flow<List<TelegramDriveItem>> {
    val targetChat = chatId ?: savedMessagesChatId
    val hasSearchFilter = searchQuery.isNotBlank() ||
        !extFilter.isNullOrBlank() ||
        minSizeBytes != null ||
        maxSizeBytes != null
    val cacheKey = if (!hasSearchFilter && targetChat != 0L) "$targetChat:$virtualParentId" else null
    val source = when {
        hasSearchFilter -> database.observeSearchGlobal(
            query = searchQuery,
            chatIdFilter = if (scopeSearchToFolder && targetChat != 0L) targetChat else null,
            virtualParentFilter = if (scopeSearchToFolder && virtualParentId != "0") virtualParentId else null,
            extFilter = extFilter,
            minSizeBytes = minSizeBytes,
            maxSizeBytes = maxSizeBytes
        )
        targetChat != 0L -> database.observeItems(targetChat, virtualParentId)
        else -> flowOf(emptyList())
    }
    return source
        .conflate()
        .map { entities ->
            val manifestSnap = synchronized(manifestLock) { currentManifest }
            val baseMapped = entities
                .filter { it.virtualParentId != TelegramDriveDatabase.TRASH_VIRTUAL_FOLDER_ID }
                .map { entity ->
                    when (val item = entity.toDomain()) {
                        is TelegramDriveItem.Folder -> {
                            val vf = item.virtualId?.let { manifestSnap.virtualFolders[it] }
                            if (vf != null) {
                                item.copy(
                                    coverThumbPath = vf.coverThumbPath,
                                    note = vf.note,
                                    encryptOnUpload = vf.encryptOnUpload
                                )
                            } else item
                        }
                        is TelegramDriveItem.File -> {
                            val key = "${item.parentChatId}_${item.id}"
                            val overrideName = manifestSnap.virtualDisplayNames[key]
                            if (!overrideName.isNullOrBlank()) item.copy(name = overrideName) else item
                        }
                    }
                }
            val mapped = if (!hasSearchFilter && virtualParentId != "0" && manifestSnap.fileShortcuts.isNotEmpty()) {
                val existingIds = baseMapped.mapTo(hashSetOf()) { it.id }
                val extras = mutableListOf<TelegramDriveItem>()
                manifestSnap.fileShortcuts.forEach { (fileKey, folders) ->
                    if (virtualParentId in folders) {
                        val parts = fileKey.split("_")
                        val cid = parts.getOrNull(0)?.toLongOrNull() ?: return@forEach
                        val fid = parts.getOrNull(1)?.toLongOrNull() ?: return@forEach
                        if (fid !in existingIds) {
                            database.getItemById(fid, cid)?.toDomain()?.let { item ->
                                if (item is TelegramDriveItem.File && item.virtualParentId != TelegramDriveDatabase.TRASH_VIRTUAL_FOLDER_ID) {
                                    val overrideName = manifestSnap.virtualDisplayNames[fileKey]
                                    extras.add(if (!overrideName.isNullOrBlank()) item.copy(name = overrideName) else item)
                                    existingIds.add(fid)
                                }
                            }
                        }
                    }
                }
                if (extras.isEmpty()) baseMapped else baseMapped + extras
            } else {
                baseMapped
            }
            if (cacheKey != null) {
                synchronized(folderItemsCacheLock) {
                    cachedFolderItems[cacheKey] = mapped
                    while (cachedFolderItems.size > 16) {
                        val oldest = cachedFolderItems.keys.firstOrNull() ?: break
                        cachedFolderItems.remove(oldest)
                    }
                }
            }
            mapped
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)
}

fun TelegramDriveRepository.getCachedAllFilesSnapshot(): List<TelegramDriveItem.File>? = cachedAllFiles

fun TelegramDriveRepository.getCachedAllFoldersSnapshot(): List<TelegramDriveItem.Folder>? = cachedAllFolders

fun TelegramDriveRepository.getCachedStarredItemsSnapshot(): List<TelegramDriveItem>? = cachedStarredItems

fun TelegramDriveRepository.getHomeSummarySnapshot(): TelegramHomeSummary = cachedHomeSummary ?: TelegramHomeSummary()

fun TelegramDriveRepository.observeHomeSummary(): Flow<TelegramHomeSummary> =
    database.observeHomeSummary().conflate().map { summary ->
        cachedHomeSummary = summary
        summary
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveRepository.observeRecentOpenedFiles(limit: Int = 15): Flow<List<TelegramRecentFile>> =
    database.observeRecentOpenedFiles(limit).conflate().distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveRepository.recordFileOpened(file: TelegramDriveItem.File) {
    scope.launch {
        database.recordFileOpened(file)
    }
}

fun TelegramDriveRepository.savePlaybackPosition(fileId: Long, parentChatId: Long, positionMs: Long, durationMs: Long = 0L) {
    scope.launch {
        database.updatePlaybackPosition(fileId, parentChatId, positionMs, durationMs)
    }
}

fun TelegramDriveRepository.savePdfPage(fileId: Long, parentChatId: Long, page: Int, totalPages: Int = 0) {
    scope.launch {
        database.updatePdfPage(fileId, parentChatId, page, totalPages)
    }
}

fun TelegramDriveRepository.getResumeState(fileId: Long, parentChatId: Long): TelegramRecentFile? =
    database.getResumeState(fileId, parentChatId)

fun TelegramDriveRepository.getFileById(fileId: Long, parentChatId: Long): TelegramDriveItem.File? =
    database.getItemById(fileId, parentChatId)?.toDomain() as? TelegramDriveItem.File

fun TelegramDriveRepository.getFolderStatsSnapshot(): Map<String, TelegramFolderStats> = cachedFolderStats ?: emptyMap()

fun TelegramDriveRepository.observeAllFiles(): Flow<List<TelegramDriveItem.File>> =
    database.observeAllFiles().conflate().map { list ->
        val mapped = list.mapNotNull { it.toDomain() as? TelegramDriveItem.File }
        cachedAllFiles = mapped
        mapped
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveRepository.observeAllFolders(): Flow<List<TelegramDriveItem.Folder>> =
    database.observeAllFolders().conflate().map { list ->
        val mapped = list.mapNotNull { it.toDomain() as? TelegramDriveItem.Folder }
        cachedAllFolders = mapped
        mapped
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveRepository.observeStarredItems(): Flow<List<TelegramDriveItem>> =
    database.observeStarredItems().conflate().map { list ->
        val mapped = list.map { it.toDomain() }
        cachedStarredItems = mapped
        mapped
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveRepository.observeCloudFileTypeStats(): Flow<List<CloudFileTypeStat>> =
    database.observeCloudFileTypeStats().conflate()

fun TelegramDriveRepository.observeTotalCloudStorageUsed(): Flow<Long> = database.observeAllFiles().conflate().map { files ->
    var total = 0L
    val seenGroups = HashSet<String>()
    for (file in files) {
        val gid = file.splitGroupId
        if (gid == null) {
            total += file.size
        } else if (seenGroups.add(gid)) {
            val master = synchronized(manifestLock) { currentManifest.splitFileMasters[gid] }
            total += master?.totalSize ?: (file.size * file.totalParts)
        }
    }
    total
}

fun TelegramDriveRepository.observeFolderStats(): Flow<Map<String, TelegramFolderStats>> =
    database.observeFolderStats().conflate().map { stats ->
        cachedFolderStats = stats
        stats
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveRepository.observeRecentFiles(limit: Int = 60): Flow<List<TelegramDriveItem.File>> =
    database.observeRecentFiles(limit).map { list ->
        list.mapNotNull { it.toDomain() as? TelegramDriveItem.File }
    }

fun TelegramDriveRepository.observeCloudDuplicates(): Flow<List<TelegramDuplicateGroup>> =
    observeAllFiles().map { files -> TelegramDriveFileUtils.findCloudDuplicates(files) }

fun TelegramDriveRepository.observeLargeCloudFiles(minBytes: Long = 25L * 1024L * 1024L): Flow<List<TelegramDriveItem.File>> =
    observeAllFiles().map { files ->
        files.filter { it.size >= minBytes }.sortedByDescending { it.size }
    }

fun TelegramDriveRepository.observeBackedUpFileCount(): Flow<Int> = database.observeBackedUpFileCount()


fun TelegramDriveRepository.toggleStarred(item: TelegramDriveItem) {
    scope.launch {
        database.updateStarred(item.id, item.parentChatId, !item.isStarred)
    }
}

fun TelegramDriveRepository.renameItem(item: TelegramDriveItem, newName: String) {
    val cleaned = newName.trim()
    if (cleaned.isEmpty()) return
    scope.launch {
        when (item) {
            is TelegramDriveItem.Folder -> {
                if (item.isVirtual) {
                    val vid = item.virtualId ?: return@launch
                    synchronized(manifestLock) {
                        val folder = currentManifest.virtualFolders[vid] ?: return@launch
                        val folders = currentManifest.virtualFolders.toMutableMap()
                        folders[vid] = folder.copy(name = cleaned)
                        currentManifest = currentManifest.copy(virtualFolders = folders)
                    }
                    saveCloudManifest()
                } else {
                    gateway.send(TdApi.SetChatTitle(item.telegramChatId, cleaned))
                }
                database.renameItem(item.id, item.parentChatId, cleaned)
            }
            is TelegramDriveItem.File -> {
                gateway.send(TdApi.GetMessage(item.parentChatId, item.id)) { result ->
                    if (result is TdApi.Message) {
                        val currentCaption = extractCaption(result.content)
                        val updatedCaption = TelegramDriveFileUtils.buildRenamedCaption(currentCaption, cleaned)
                        gateway.send(
                            TdApi.EditMessageCaption(
                                item.parentChatId,
                                item.id,
                                null,
                                TdApi.FormattedText(updatedCaption, emptyArray()),
                                false
                            )
                        ) { editResult ->
                            if (editResult is TdApi.Message) {
                                scope.launch { database.renameItem(item.id, item.parentChatId, cleaned) }
                            }
                        }
                    }
                }
                database.renameItem(item.id, item.parentChatId, cleaned)
            }
        }
    }
}

fun TelegramDriveRepository.moveItems(
    fromChatId: Long,
    toChatId: Long,
    messageIds: List<Long>,
    targetVirtualFolderId: String = "0",
    onComplete: (Boolean) -> Unit = {}
) {
    if (messageIds.isEmpty() || fromChatId == toChatId) {
        onComplete(false)
        return
    }
    val options = TdApi.MessageSendOptions(null, false, false, false, false, 0L, false, null, 0L, 0, false)
    gateway.send(
        TdApi.ForwardMessages(toChatId, null, fromChatId, messageIds.toLongArray(), options, false, false)
    ) { result ->
        if (result is TdApi.Messages) {
            val newMessages = result.messages.filterNotNull()
            if (targetVirtualFolderId != "0" && newMessages.isNotEmpty()) {
                synchronized(manifestLock) {
                    val mappings = currentManifest.fileMappings.toMutableMap()
                    newMessages.forEach { msg -> mappings[msg.id.toString()] = targetVirtualFolderId }
                    currentManifest = currentManifest.copy(
                        fileMappings = mappings,
                        updatedAt = System.currentTimeMillis() / 1000L
                    )
                }
                saveCloudManifest()
            }
            gateway.send(TdApi.DeleteMessages(fromChatId, messageIds.toLongArray(), true)) {
                scope.launch {
                    messageIds.forEach { id -> database.deleteItemCompletely(id, fromChatId) }
                }
                fetchFiles(toChatId)
                onComplete(true)
            }
        } else {
            onComplete(false)
        }
    }
}

fun TelegramDriveRepository.moveFilesToVirtualFolder(
    files: List<TelegramDriveItem.File>,
    targetVirtualFolderId: String
) {
    if (files.isEmpty()) return
    val normalizedTarget = targetVirtualFolderId.ifBlank { "0" }
    synchronized(manifestLock) {
        val mappings = currentManifest.fileMappings.toMutableMap()
        files.forEach { file ->
            if (normalizedTarget == "0") {
                mappings.remove(file.id.toString())
            } else {
                mappings[file.id.toString()] = normalizedTarget
            }
        }
        currentManifest = currentManifest.copy(
            fileMappings = mappings,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    scope.launch {
        files.forEach { file ->
            database.updateVirtualParent(file.id, normalizedTarget)
            if (savedMessagesChatId != 0L) {
                sendFileMetadata(file.id, file.name, normalizedTarget, file.isEncrypted)
            }
        }
        saveCloudManifest()
    }
}

fun TelegramDriveRepository.moveDriveFiles(
    files: List<TelegramDriveItem.File>,
    targetChatId: Long,
    targetVirtualFolderId: String = "0",
    onComplete: (String) -> Unit = {}
) {
    if (files.isEmpty()) return
    val resolvedTargetChat = if (targetChatId == 0L) savedMessagesChatId else targetChatId
    if (resolvedTargetChat == 0L) {
        onComplete("Destination unavailable")
        return
    }
    val normalizedVf = targetVirtualFolderId.ifBlank { "0" }
    val sameChat = files.filter { it.parentChatId == resolvedTargetChat }
    val otherChatGroups = files.filter { it.parentChatId != resolvedTargetChat }.groupBy { it.parentChatId }

    if (sameChat.isNotEmpty()) {
        moveFilesToVirtualFolder(sameChat, normalizedVf)
    }
    otherChatGroups.forEach { (fromChat, groupFiles) ->
        moveItems(
            fromChatId = fromChat,
            toChatId = resolvedTargetChat,
            messageIds = groupFiles.map { it.id },
            targetVirtualFolderId = normalizedVf
        )
    }
    onComplete("Moved ${files.size} file${if (files.size == 1) "" else "s"}")
}

fun TelegramDriveRepository.permanentlyDeleteItems(items: List<TelegramDriveItem>) {
    scope.launch {
        val filesByChat = items.filterIsInstance<TelegramDriveItem.File>().groupBy { it.parentChatId }
        filesByChat.forEach { (chatId, files) ->
            val ids = files.map { it.id }.toLongArray()
            gateway.send(TdApi.DeleteMessages(chatId, ids, true)) {
                scope.launch { files.forEach { f -> database.deleteItemCompletely(f.id, chatId) } }
            }
        }

        if (filesByChat.isNotEmpty()) {
            val metaToDelete = mutableListOf<Long>()
            synchronized(manifestLock) {
                val fileMeta = currentManifest.fileMetadataIds.toMutableMap()
                val mappings = currentManifest.fileMappings.toMutableMap()
                val splits = currentManifest.splitFileMasters.toMutableMap()
                items.filterIsInstance<TelegramDriveItem.File>().forEach { file ->
                    fileMeta.remove(file.id.toString())?.let { metaToDelete.add(it) }
                    mappings.remove(file.id.toString())
                    file.splitGroupId?.let { gid ->
                        splits.remove(gid)?.metadataMessageId?.takeIf { it != 0L }?.let { metaToDelete.add(it) }
                    }
                }
                currentManifest = currentManifest.copy(
                    fileMetadataIds = fileMeta,
                    fileMappings = mappings,
                    splitFileMasters = splits,
                    updatedAt = System.currentTimeMillis() / 1000L
                )
            }
            if (metaToDelete.isNotEmpty() && savedMessagesChatId != 0L) {
                gateway.send(TdApi.DeleteMessages(savedMessagesChatId, metaToDelete.toLongArray(), true))
            }
            saveCloudManifest()
        }

        items.filterIsInstance<TelegramDriveItem.Folder>()
            .filter { !it.isVirtual }
            .forEach { folder ->
                gateway.send(TdApi.DeleteChat(folder.telegramChatId)) {
                    scope.launch {
                        database.deleteItemsByChat(folder.telegramChatId)
                        database.deleteItemCompletely(folder.telegramChatId, folder.parentChatId)
                    }
                }
            }

        val virtualFolders = items.filterIsInstance<TelegramDriveItem.Folder>().filter { it.isVirtual }
        if (virtualFolders.isNotEmpty()) {
            virtualFolders.forEach { vf -> vf.virtualId?.let { deleteVirtualFolderRecursive(it) } }
            saveCloudManifest()
        }
    }
}

internal fun TelegramDriveRepository.deleteVirtualFolderRecursive(virtualId: String) {
    val children = database.getItemsByVirtualParentSync(virtualId)
    val filesByChat = children.filter { !it.isFolder }.groupBy { it.parentChatId }
    filesByChat.forEach { (chatId, entities) ->
        gateway.send(TdApi.DeleteMessages(chatId, entities.map { it.id }.toLongArray(), true))
    }

    val metaToDelete = mutableListOf<Long>()
    synchronized(manifestLock) {
        currentManifest.folderMetadataIds[virtualId]?.let { metaToDelete.add(it) }
        val folders = currentManifest.virtualFolders.toMutableMap().apply { remove(virtualId) }
        val folderMeta = currentManifest.folderMetadataIds.toMutableMap().apply { remove(virtualId) }
        val fileMeta = currentManifest.fileMetadataIds.toMutableMap()
        val mappings = currentManifest.fileMappings.toMutableMap()
        val splits = currentManifest.splitFileMasters.toMutableMap()
        val deleted = currentManifest.deletedFolderIds.toMutableMap().apply {
            put(virtualId, System.currentTimeMillis() / 1000L)
        }
        children.filter { !it.isFolder }.forEach { child ->
            fileMeta.remove(child.id.toString())?.let { metaToDelete.add(it) }
            mappings.remove(child.id.toString())
            child.splitGroupId?.let { gid ->
                splits.remove(gid)?.metadataMessageId?.takeIf { it != 0L }?.let { metaToDelete.add(it) }
            }
        }
        currentManifest = currentManifest.copy(
            virtualFolders = folders,
            folderMetadataIds = folderMeta,
            fileMetadataIds = fileMeta,
            fileMappings = mappings,
            splitFileMasters = splits,
            deletedFolderIds = deleted,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    if (metaToDelete.isNotEmpty() && savedMessagesChatId != 0L) {
        gateway.send(TdApi.DeleteMessages(savedMessagesChatId, metaToDelete.toLongArray(), true))
    }

    children.filter { it.isFolder && it.isVirtual }.forEach { sf ->
        sf.virtualId?.let { deleteVirtualFolderRecursive(it) }
    }
    database.getVirtualFolderById(virtualId)?.let { database.deleteItemCompletely(it.id, it.parentChatId) }
    children.forEach { database.deleteItemCompletely(it.id, it.parentChatId) }
}


// ==================== Scoped Cache & Settings ====================

fun TelegramDriveRepository.setCacheSizeLimit(limitBytes: Long) {
    secureStore.saveLong(TelegramDriveRepository.KEY_CACHE_SIZE_LIMIT, limitBytes)
    _cacheSizeLimit.value = limitBytes
    applyCacheSettings()
}

fun TelegramDriveRepository.setCacheAgeLimit(limitSeconds: Int) {
    secureStore.saveInt(TelegramDriveRepository.KEY_CACHE_AGE_LIMIT, limitSeconds)
    _cacheAgeLimit.value = limitSeconds
    applyCacheSettings()
}

fun TelegramDriveRepository.setThumbnailAutoDownload(enabled: Boolean) {
    secureStore.saveBoolean(TelegramDriveRepository.KEY_THUMBNAIL_AUTO_DOWNLOAD, enabled)
    _thumbnailAutoDownload.value = enabled
}

fun TelegramDriveRepository.setBackupWifiOnly(enabled: Boolean) {
    secureStore.saveBoolean(TelegramDriveRepository.KEY_BACKUP_WIFI_ONLY, enabled)
    _backupWifiOnly.value = enabled
    if (_autoBackupEnabled.value) {
        TelegramBackupScheduler.schedulePeriodicBackup(context, enabled = true, wifiOnly = enabled)
    }
}

fun TelegramDriveRepository.setAutoBackupEnabled(enabled: Boolean) {
    secureStore.saveBoolean(TelegramDriveRepository.KEY_AUTO_BACKUP_ENABLED, enabled)
    _autoBackupEnabled.value = enabled
    TelegramBackupScheduler.schedulePeriodicBackup(context, enabled = enabled, wifiOnly = _backupWifiOnly.value)
}

fun TelegramDriveRepository.setBackupDestinationChatId(chatId: Long) {
    secureStore.saveLong(TelegramDriveRepository.KEY_BACKUP_DESTINATION_CHAT_ID, chatId)
    _backupDestinationChatId.value = chatId
}

fun TelegramDriveRepository.addBackupFolder(path: String) {
    val updated = (_backupFolders.value + path.trim()).filter { it.isNotEmpty() }.distinct()
    secureStore.saveStringList(TelegramSecureStore.KEY_BACKUP_FOLDERS, updated)
    _backupFolders.value = updated
}

fun TelegramDriveRepository.removeBackupFolder(path: String) {
    val updated = _backupFolders.value.filterNot { it == path }
    secureStore.saveStringList(TelegramSecureStore.KEY_BACKUP_FOLDERS, updated)
    _backupFolders.value = updated
}

fun TelegramDriveRepository.recordBackupCompleted(timestampMillis: Long = System.currentTimeMillis()) {
    secureStore.saveLong(TelegramSecureStore.KEY_LAST_BACKUP_TIME, timestampMillis)
    _lastBackupTime.value = timestampMillis
}

fun TelegramDriveRepository.triggerManualBackup() {
    TelegramBackupScheduler.triggerOneTimeBackup(context, wifiOnly = _backupWifiOnly.value)
}

fun TelegramDriveRepository.triggerFullPhoneBackup() {
    TelegramBackupScheduler.triggerFullPhoneBackup(context, wifiOnly = _backupWifiOnly.value)
}

fun TelegramDriveRepository.setFreeUpSpaceAfterUpload(enabled: Boolean) {
    secureStore.saveBoolean(TelegramSecureStore.KEY_FREE_UP_SPACE_AFTER_UPLOAD, enabled)
    _freeUpSpaceAfterUpload.value = enabled
}

fun TelegramDriveRepository.scanReclaimableLocalFiles(): List<TelegramBackedUpFile> {
    return database.getAllBackedUpFilesSync().filter { entry ->
        val file = File(entry.localPath)
        file.exists() && file.isFile && (entry.fileSize <= 0L || file.length() == entry.fileSize)
    }
}

fun TelegramDriveRepository.freeUpLocalBackedUpFiles(entries: List<TelegramBackedUpFile>): Pair<Int, Long> {
    var count = 0
    var bytes = 0L
    entries.forEach { entry ->
        val file = File(entry.localPath)
        if (file.exists() && file.isFile) {
            val len = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) {
                count++
                bytes += len
            }
        }
    }
    return count to bytes
}

fun TelegramDriveRepository.applyCacheSettings() {
    if (!gateway.isAvailable) return
    val totalLimit = _cacheSizeLimit.value
    val ageLimit = _cacheAgeLimit.value
    scope.launch {
        gateway.send(TdApi.SetOption("use_storage_optimizer", TdApi.OptionValueBoolean(true)))
        if (totalLimit == 0L) {
            gateway.send(TdApi.SetOption("storage_max_files_size", TdApi.OptionValueInteger(0)))
        } else {
            val localTemp = TelegramDriveFileUtils.calculateDirectorySize(TelegramDriveFileUtils.scopedCacheDir(context, accountId))
            val tdlibLimit = (totalLimit - localTemp).coerceAtLeast(50L * 1024L * 1024L)
            gateway.send(TdApi.SetOption("storage_max_files_size", TdApi.OptionValueInteger(tdlibLimit)))
        }
        gateway.send(TdApi.SetOption("storage_max_time_from_last_access", TdApi.OptionValueInteger(ageLimit.toLong())))
        enforceStorageBudget(force = true)
    }
}

internal fun TelegramDriveRepository.activeTransferPaths(): Set<String> =
    database.getAllTransfersSync()
        .filter {
            it.status.startsWith(TelegramTransferStatus.DOWNLOADING) ||
                it.status.startsWith(TelegramTransferStatus.UPLOADING) ||
                it.status.startsWith(TelegramTransferStatus.QUEUED) ||
                it.status.startsWith(TelegramTransferStatus.PREPARING) ||
                it.status.startsWith(TelegramTransferStatus.ENCRYPTING) ||
                it.status.startsWith(TelegramTransferStatus.SPLITTING) ||
                it.status.startsWith(TelegramTransferStatus.MERGING)
        }
        .mapNotNull { it.localPath?.takeIf(String::isNotBlank) }
        .toSet() + database.getPinnedOfflinePathsSync()

fun TelegramDriveRepository.enforceStorageBudget(force: Boolean = false) {
    val now = System.currentTimeMillis()
    if (!force && now - lastStorageSweepMs.get() < TelegramDriveRepository.STORAGE_SWEEP_INTERVAL_MS) return
    lastStorageSweepMs.set(now)
    scope.launch {
        val active = activeTransferPaths()
        TelegramDriveFileUtils.sweepOrphanTempFiles(context, active, accountId = accountId)
        TelegramDriveFileUtils.pruneDirectoryByLru(
            dir = TelegramDriveFileUtils.scopedPreviewDir(context, accountId),
            maxBytes = TelegramDriveFileUtils.PREVIEW_CACHE_MAX_BYTES,
            maxAgeMs = TelegramDriveFileUtils.PREVIEW_CACHE_MAX_AGE_MS,
            protectedPaths = active
        )
        database.pruneOldTransfers(100)

        val totalLimit = _cacheSizeLimit.value
        val ageLimit = _cacheAgeLimit.value
        if (gateway.isAvailable && totalLimit > 0L) {
            val used = calculateScopedStorageBytes()
            if (used > totalLimit) {
                val localTemp = TelegramDriveFileUtils.calculateDirectorySize(TelegramDriveFileUtils.scopedCacheDir(context, accountId))
                val targetTdlib = (totalLimit - localTemp).coerceAtLeast(50L * 1024L * 1024L)
                val pinnedChats = database.getPinnedOfflineChatIdsSync().takeIf { it.isNotEmpty() }
                gateway.send(
                    TdApi.OptimizeStorage(
                        targetTdlib,
                        ageLimit.coerceAtLeast(0),
                        -1,
                        60,
                        null,
                        null,
                        pinnedChats,
                        false,
                        0
                    )
                )
            }
        }
    }
}

fun TelegramDriveRepository.observeScopedCacheSize(): Flow<Long> = flow {
    while (true) {
        emit(calculateScopedStorageBytes())
        delay(30_000L)
    }
}.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveRepository.getScopedCacheStats(onResult: (TelegramCacheStats) -> Unit) {
    if (!gateway.isAvailable) {
        val scoped = calculateScopedStorageBytes()
        onResult(TelegramCacheStats(totalSize = scoped, database = scoped))
        return
    }
    gateway.send(TdApi.GetStorageStatistics(100)) { result ->
        if (result is TdApi.StorageStatistics) {
            onResult(mapScopedStatistics(result))
        } else {
            val scoped = calculateScopedStorageBytes()
            onResult(TelegramCacheStats(totalSize = scoped, database = scoped))
        }
    }
}

fun TelegramDriveRepository.clearScopedCache(
    clearThumbnails: Boolean = true,
    clearMedia: Boolean = true,
    onResult: (TelegramCacheStats) -> Unit = {}
) {
    val fileTypes: Array<TdApi.FileType>? = when {
        clearThumbnails && clearMedia -> null
        clearMedia -> arrayOf(
            TdApi.FileTypePhoto(),
            TdApi.FileTypeVideo(),
            TdApi.FileTypeAudio(),
            TdApi.FileTypeDocument(),
            TdApi.FileTypeNone()
        )
        clearThumbnails -> arrayOf(TdApi.FileTypeThumbnail())
        else -> return
    }

    scope.launch {
        runCatching {
            TelegramDriveFileUtils.clearScopedTempCache(
                context = context,
                clearPreview = clearMedia || clearThumbnails,
                clearStagingAndParts = clearMedia || clearThumbnails,
                activePaths = activeTransferPaths(),
                accountId = accountId
            )
        }
        when {
            clearThumbnails && clearMedia -> {
                database.clearAllLocalPaths(preservePinned = true)
                database.clearAllThumbnailPaths(preservePinned = true)
                database.compactStorage()
            }
            clearMedia -> {
                database.clearAllLocalPaths(preservePinned = true)
                database.compactStorage()
            }
            clearThumbnails -> database.clearAllThumbnailPaths(preservePinned = true)
        }
    }

    if (!gateway.isAvailable) {
        getScopedCacheStats(onResult)
        return
    }
    val pinnedChats = database.getPinnedOfflineChatIdsSync().takeIf { it.isNotEmpty() }
    gateway.send(TdApi.OptimizeStorage(0, 0, 0, 0, fileTypes, null, pinnedChats, true, 0)) { result ->
        if (result is TdApi.StorageStatistics) {
            onResult(mapScopedStatistics(result))
        } else {
            getScopedCacheStats(onResult)
        }
    }
}

internal fun TelegramDriveRepository.calculateScopedStorageBytes(): Long {
    return TelegramDriveFileUtils.calculateDirectorySize(TelegramDriveFileUtils.scopedTdlibDir(context, accountId)) +
        TelegramDriveFileUtils.calculateDirectorySize(TelegramDriveFileUtils.scopedCacheDir(context, accountId))
}

internal fun TelegramDriveRepository.mapScopedStatistics(stats: TdApi.StorageStatistics): TelegramCacheStats {
    var thumbnails = 0L
    var mediaAndFiles = 0L
    stats.byChat.forEach { chatStat ->
        chatStat.byFileType.forEach { stat ->
            when (stat.fileType) {
                is TdApi.FileTypeThumbnail -> thumbnails += stat.size
                else -> mediaAndFiles += stat.size
            }
        }
    }
    val scopedTemp = TelegramDriveFileUtils.calculateDirectorySize(TelegramDriveFileUtils.scopedCacheDir(context, accountId))
    val totalScoped = calculateScopedStorageBytes()
    val dbAndIndex = (totalScoped - (mediaAndFiles + thumbnails + scopedTemp)).coerceAtLeast(0L)
    return TelegramCacheStats(
        totalSize = totalScoped,
        thumbnails = thumbnails + scopedTemp,
        mediaAndFiles = mediaAndFiles,
        database = dbAndIndex
    )
}


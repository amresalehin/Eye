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

// ==================== Sync & Manifest ====================

fun TelegramDriveRepository.fetchFiles(chatId: Long? = null, forceFullSync: Boolean = false) {
    if (!gateway.isAvailable) return
    _isSyncing.value = true
    val targetChatId = chatId ?: savedMessagesChatId
    if (targetChatId == 0L) {
        gateway.send(TdApi.GetMe()) { result ->
            if (result is TdApi.User) {
                savedMessagesChatId = result.id
                secureStore.saveLong(TelegramDriveRepository.KEY_SAVED_MESSAGES_CHAT_ID, result.id)
                _savedMessagesChatIdFlow.value = result.id
                fetchCloudManifest {
                    syncFolders()
                    loadAllDriveItems(savedMessagesChatId, forceFullSync = forceFullSync) {
                        _isSyncing.value = false
                    }
                }
            } else {
                _isSyncing.value = false
            }
        }
    } else if (chatId != null && chatId != savedMessagesChatId) {
        loadAllDriveItems(targetChatId, forceFullSync = forceFullSync) {
            _isSyncing.value = false
        }
    } else {
        fetchCloudManifest {
            syncFolders()
            loadAllDriveItems(targetChatId, forceFullSync = forceFullSync) {
                _isSyncing.value = false
            }
        }
    }
}

fun TelegramDriveRepository.fetchCloudManifest(onComplete: () -> Unit = {}) {
    if (savedMessagesChatId == 0L) {
        onComplete()
        return
    }
    val collected = mutableListOf<TdApi.Message>()
    val pending = AtomicInteger(2)

    fun doneOne() {
        if (pending.decrementAndGet() == 0) {
            val distinct = synchronized(collected) { collected.distinctBy { it.id } }
            processManifestMessages(distinct)
            onComplete()
        }
    }

    val searchReq = TdApi.SearchChatMessages().apply {
        chatId = savedMessagesChatId
        query = TelegramDriveRepository.MANIFEST_PREFIX
        limit = 100
    }
    gateway.send(searchReq) { result ->
        if (result is TdApi.Messages) {
            synchronized(collected) { collected.addAll(result.messages) }
        }
        doneOne()
    }

    gateway.send(TdApi.GetChatHistory(savedMessagesChatId, 0, 0, 500, false)) { result ->
        if (result is TdApi.Messages) {
            synchronized(collected) { collected.addAll(result.messages) }
        }
        doneOne()
    }
}

internal fun TelegramDriveRepository.processManifestMessages(messages: List<TdApi.Message>) {
    val candidates = messages.filter { msg ->
        val text = (msg.content as? TdApi.MessageText)?.text?.text ?: return@filter false
        text.contains(TelegramDriveRepository.MANIFEST_PREFIX) ||
            text.contains(TelegramDriveRepository.MANIFEST_BACKUP_PREFIX) ||
            text.contains("\"virtualFolders\"")
    }
    if (candidates.isEmpty()) return

    val primaryId = candidates
        .filter { msg ->
            val text = (msg.content as? TdApi.MessageText)?.text?.text.orEmpty()
            text.contains(TelegramDriveRepository.MANIFEST_PREFIX) && !text.contains(TelegramDriveRepository.MANIFEST_BACKUP_PREFIX)
        }
        .maxByOrNull { it.date }?.id ?: 0L

    var merged = TelegramDriveManifest()
    candidates.sortedBy { it.date }.forEach { msg ->
        val text = (msg.content as? TdApi.MessageText)?.text?.text ?: return@forEach
        val idx = text.indexOf('{')
        if (idx != -1) {
            runCatching {
                val decoded = TelegramManifestCodec.decodeManifest(text.substring(idx))
                merged = TelegramManifestCodec.mergeManifests(merged, decoded)
            }.onFailure {
                Log.w(TelegramDriveRepository.TAG, "Skipped malformed manifest message ${msg.id}: ${it.message}")
            }
        }
    }

    val secureIdsToLoad: Set<Long>
    synchronized(manifestLock) {
        manifestMessageId = primaryId
        currentManifest = merged
        secureIdsToLoad = merged.secureFolderChatIds.toSet()
    }
    syncVirtualFoldersToDb()
    secureIdsToLoad.forEach { loadAllDriveItems(it) }
    triggerPinnedChatsBackgroundWarmup()
}

internal fun TelegramDriveRepository.saveCloudManifest() {
    if (savedMessagesChatId == 0L) return
    val snapshot = synchronized(manifestLock) { currentManifest }
    val text = "$TelegramDriveRepository.MANIFEST_PREFIX\n\n${TelegramManifestCodec.encodeManifest(snapshot)}"
    val formatted = TdApi.FormattedText(text, emptyArray())
    val existingId = synchronized(manifestLock) { manifestMessageId }

    if (existingId != 0L) {
        gateway.send(
            TdApi.EditMessageText(
                savedMessagesChatId,
                existingId,
                null,
                TdApi.InputMessageText(formatted, null, true)
            )
        )
    } else {
        gateway.send(
            TdApi.SendMessage(
                savedMessagesChatId,
                null,
                null,
                null,
                null,
                TdApi.InputMessageText(formatted, null, true)
            )
        ) { result ->
            if (result is TdApi.Message) {
                synchronized(manifestLock) { manifestMessageId = result.id }
            }
        }
    }
}

fun TelegramDriveRepository.exportManifestToJson(): String =
    TelegramManifestCodec.encodeManifest(synchronized(manifestLock) { currentManifest })

fun TelegramDriveRepository.importManifestFromJson(jsonStr: String): Boolean {
    return runCatching {
        val imported = TelegramManifestCodec.decodeManifest(jsonStr)
        synchronized(manifestLock) { currentManifest = imported }
        saveCloudManifest()
        syncVirtualFoldersToDb()
        scope.launch {
            database.resetAllFileVirtualParents()
            fetchFiles()
        }
        true
    }.getOrDefault(false)
}

fun TelegramDriveRepository.fetchCloudBackups(onResult: (List<CloudBackup>) -> Unit) {
    if (savedMessagesChatId == 0L) {
        onResult(emptyList())
        return
    }
    val req = TdApi.SearchChatMessages().apply {
        chatId = savedMessagesChatId
        query = TelegramDriveRepository.MANIFEST_BACKUP_PREFIX
        limit = 50
    }
    gateway.send(req) { result ->
        if (result is TdApi.Messages) {
            val backups = result.messages.mapNotNull { msg ->
                val text = (msg.content as? TdApi.MessageText)?.text?.text ?: return@mapNotNull null
                if (!text.startsWith(TelegramDriveRepository.MANIFEST_BACKUP_PREFIX)) return@mapNotNull null
                val idx = text.indexOf('{')
                if (idx == -1) return@mapNotNull null
                runCatching {
                    val m = TelegramManifestCodec.decodeManifest(text.substring(idx))
                    CloudBackup(msg.id, msg.date.toLong() * 1000L, m.virtualFolders.size)
                }.getOrNull()
            }
            onResult(backups)
        } else {
            onResult(emptyList())
        }
    }
}

fun TelegramDriveRepository.createManualCloudBackup(onComplete: (Boolean) -> Unit = {}) {
    if (savedMessagesChatId == 0L) {
        onComplete(false)
        return
    }
    val snapshot = synchronized(manifestLock) { currentManifest }
    val text = "$TelegramDriveRepository.MANIFEST_BACKUP_PREFIX${System.currentTimeMillis()}\n\n${TelegramManifestCodec.encodeManifest(snapshot)}"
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
        onComplete(result is TdApi.Message)
    }
}

fun TelegramDriveRepository.restoreManifestFromMessage(messageId: Long, onResult: (Boolean) -> Unit) {
    if (savedMessagesChatId == 0L) {
        onResult(false)
        return
    }
    gateway.send(TdApi.GetMessage(savedMessagesChatId, messageId)) { result ->
        val text = ((result as? TdApi.Message)?.content as? TdApi.MessageText)?.text?.text
        val idx = text?.indexOf('{') ?: -1
        if (text == null || idx == -1) {
            onResult(false)
            return@send
        }
        val ok = importManifestFromJson(text.substring(idx))
        onResult(ok)
    }
}

internal fun TelegramDriveRepository.syncVirtualFoldersToDb() {
    scope.launch {
        val snapshot = synchronized(manifestLock) { currentManifest }
        val entities = snapshot.virtualFolders.values.map { vf ->
            val existing = database.getVirtualFolderById(vf.id)
            var targetChat = savedMessagesChatId
            var currentPid = vf.parentId
            var depth = 0
            while (currentPid != "0" && currentPid.isNotEmpty() && depth < 12) {
                if (currentPid.startsWith("vf_")) {
                    currentPid = snapshot.virtualFolders[currentPid]?.parentId ?: "0"
                } else {
                    targetChat = currentPid.toLongOrNull() ?: savedMessagesChatId
                    break
                }
                depth++
            }
            val finalVirtualParentId = if (vf.parentId.startsWith("vf_")) vf.parentId else "0"
            val deterministicId = vf.id.removePrefix("vf_").filter { it.isDigit() }.toLongOrNull()
                ?: (vf.id.hashCode().toLong() and 0x7FFFFFFFFFFFFFFFL)

            TelegramDriveEntity(
                id = existing?.id ?: deterministicId,
                name = vf.name,
                size = 0L,
                mimeType = "virtual_folder",
                telegramFileId = 0,
                parentChatId = targetChat,
                isFolder = true,
                createdAt = vf.createdAt * 1000L,
                isStarred = existing?.isStarred ?: false,
                isVirtual = true,
                virtualId = vf.id,
                virtualParentId = finalVirtualParentId,
                isSecure = vf.isSecure,
                colorKey = vf.colorKey
            )
        }
        database.syncVirtualFolders(entities)
    }
}

internal fun TelegramDriveRepository.syncFolders(onComplete: () -> Unit = {}) {
    val chatLists = listOf<TdApi.ChatList>(TdApi.ChatListMain(), TdApi.ChatListArchive())
    val listsRemaining = AtomicInteger(chatLists.size)

    chatLists.forEach { chatList ->
        gateway.send(TdApi.LoadChats(chatList, 200)) { _ ->
            gateway.send(TdApi.GetChats(chatList, Int.MAX_VALUE)) { result ->
            if (result is TdApi.Chats && result.chatIds.isNotEmpty()) {
                val chatsRemaining = AtomicInteger(result.chatIds.size)
                result.chatIds.forEach { cid ->
                    gateway.send(TdApi.GetChat(cid)) { chatResult ->
                        if (chatResult is TdApi.Chat) processDiscoveredFolder(chatResult)
                        if (chatsRemaining.decrementAndGet() == 0 &&
                            listsRemaining.decrementAndGet() == 0
                        ) {
                            onComplete()
                        }
                    }
                }
            } else {
                if (listsRemaining.decrementAndGet() == 0) onComplete()
            }
            }
        }
    }
}



internal fun TelegramDriveRepository.enqueueDiscoveredFolder(entity: TelegramDriveEntity) {
    synchronized(pendingFoldersLock) {
        pendingDiscoveredFolders[entity.id] = entity
    }
    if (folderFlushScheduled.compareAndSet(false, true)) {
        scope.launch {
            delay(200L)
            folderFlushScheduled.set(false)
            val batch = synchronized(pendingFoldersLock) {
                if (pendingDiscoveredFolders.isEmpty()) emptyList()
                else {
                    val list = pendingDiscoveredFolders.values.toList()
                    pendingDiscoveredFolders.clear()
                    list
                }
            }
            if (batch.isNotEmpty()) {
                val enriched = batch.map { folder ->
                    val existing = database.getItemById(folder.id, folder.parentChatId)
                    if (existing != null) {
                        folder.copy(
                            isStarred = existing.isStarred,
                            createdAt = existing.createdAt,
                            colorKey = folder.colorKey ?: existing.colorKey
                        )
                    } else {
                        folder
                    }
                }
                database.insertItemsPreservingStarred(enriched)
            }
        }
    }
}

internal fun TelegramDriveRepository.processDiscoveredFolder(chat: TdApi.Chat) {
    if (chat.id == savedMessagesChatId) return
    val (isKnownSecure, isLinkedChat, savedColor) = synchronized(manifestLock) {
        Triple(
            currentManifest.secureFolderChatIds.contains(chat.id),
            currentManifest.linkedChatIds.contains(chat.id),
            currentManifest.chatFolderColors[chat.id]
        )
    }
    fun insertFolderEntity() {
        enqueueDiscoveredFolder(
            TelegramDriveEntity(
                id = chat.id,
                name = chat.title,
                size = 0L,
                mimeType = "folder",
                telegramFileId = 0,
                parentChatId = savedMessagesChatId,
                isFolder = true,
                isStarred = false,
                createdAt = System.currentTimeMillis(),
                isSecure = isKnownSecure,
                colorKey = savedColor
            )
        )
    }
    if (isLinkedChat) {
        insertFolderEntity()
        return
    }
    when (val type = chat.type) {
        is TdApi.ChatTypeSupergroup -> {
            gateway.send(TdApi.GetSupergroup(type.supergroupId)) { sg ->
                if (sg is TdApi.Supergroup) {
                    val isCreator = sg.status is TdApi.ChatMemberStatusCreator
                    val isAdmin = sg.status is TdApi.ChatMemberStatusAdministrator
                    if (isCreator || isAdmin) insertFolderEntity()
                }
            }
        }
        is TdApi.ChatTypeBasicGroup -> {
            gateway.send(TdApi.GetBasicGroup(type.basicGroupId)) { bg ->
                if (bg is TdApi.BasicGroup) {
                    val isCreator = bg.status is TdApi.ChatMemberStatusCreator
                    val isAdmin = bg.status is TdApi.ChatMemberStatusAdministrator
                    if (isCreator || isAdmin) insertFolderEntity()
                }
            }
        }
    }
}

fun TelegramDriveRepository.refreshTelegramChats() {
    fetchLinkableChats { /* _telegramChats updated inside fetchLinkableChats */ }
}

fun TelegramDriveRepository.fetchLinkableChats(onResult: (List<TelegramLinkableChat>) -> Unit) {
    if (!gateway.isAvailable) {
        onResult(emptyList())
        return
    }
    scope.launch {
        val (linkedSnapshot, hiddenSnapshot, pinnedSnapshot) = synchronized(manifestLock) {
            Triple(
                currentManifest.linkedChatIds,
                currentManifest.hiddenChatIds,
                currentManifest.pinnedChatIds
            )
        }
        suspend fun collectCurrentChats(): List<TelegramLinkableChat> {
            val mainChats = sendSuspend(TdApi.GetChats(TdApi.ChatListMain(), Int.MAX_VALUE)) as? TdApi.Chats
            val archivedChats = sendSuspend(TdApi.GetChats(TdApi.ChatListArchive(), Int.MAX_VALUE)) as? TdApi.Chats
            val allIds = linkedSetOf<Long>()
            mainChats?.chatIds?.forEach { if (it != savedMessagesChatId) allIds.add(it) }
            archivedChats?.chatIds?.forEach { if (it != savedMessagesChatId) allIds.add(it) }
            val linkable = mutableListOf<TelegramLinkableChat>()
            for (chunk in allIds.toList().chunked(32)) {
                val fetched = coroutineScope {
                    chunk.map { cid ->
                        async {
                            val chat = sendSuspend(TdApi.GetChat(cid)) as? TdApi.Chat ?: return@async null
                            if (chat.title.isBlank()) return@async null
                            val (kind, typeLabel) = when (val t = chat.type) {
                                is TdApi.ChatTypePrivate -> TelegramChatKind.DM to "Chat"
                                is TdApi.ChatTypeSecret -> TelegramChatKind.DM to "Secret Chat"
                                is TdApi.ChatTypeBasicGroup -> TelegramChatKind.GROUP to "Group"
                                is TdApi.ChatTypeSupergroup -> if (t.isChannel) {
                                    TelegramChatKind.CHANNEL to "Channel"
                                } else {
                                    TelegramChatKind.GROUP to "Supergroup"
                                }
                                else -> TelegramChatKind.DM to "Chat"
                            }
                            val chatPhotoFile = chat.photo?.small
                            val existingChatPhoto = chatPhotoFile?.local?.path
                                ?.takeIf { chatPhotoFile.local?.isDownloadingCompleted == true && it.isNotBlank() && File(it).exists() }
                            if (existingChatPhoto == null && chatPhotoFile != null && chatPhotoFile.id != 0) {
                                gateway.send(TdApi.DownloadFile(chatPhotoFile.id, 8, 0L, 0L, true)) { dlRes ->
                                    val dlPath = (dlRes as? TdApi.File)?.local?.path
                                        ?.takeIf { it.isNotBlank() && File(it).exists() }
                                    if (dlPath != null) {
                                        _telegramChats.value = _telegramChats.value.map { c ->
                                            if (c.chatId == chat.id) c.copy(photoPath = dlPath) else c
                                        }
                                    }
                                }
                            }
                            TelegramLinkableChat(
                                chatId = chat.id,
                                title = chat.title,
                                typeLabel = typeLabel,
                                kind = kind,
                                isLinked = chat.id in linkedSnapshot,
                                isHidden = chat.id in hiddenSnapshot,
                                isPinned = chat.id in pinnedSnapshot,
                                photoPath = existingChatPhoto
                            )
                        }
                    }.awaitAll()
                }
                fetched.forEach { if (it != null) linkable.add(it) }
            }
            return linkable.sortedWith(
                compareByDescending<TelegramLinkableChat> { it.isPinned }
                    .thenByDescending { it.isLinked }
                    .thenBy { it.title.lowercase() }
            )
        }

        // 1. Fast path: immediately publish chats already cached in TDLib local DB (zero network wait)
        val cachedSorted = collectCurrentChats()
        if (cachedSorted.isNotEmpty()) {
            _telegramChats.value = cachedSorted
        }

        // 2. Network refresh: pull up to 200 additional chats per list without stalling initial render
        sendSuspend(TdApi.LoadChats(TdApi.ChatListMain(), 200))
        sendSuspend(TdApi.LoadChats(TdApi.ChatListArchive(), 200))
        val refreshedSorted = collectCurrentChats()
        if (refreshedSorted.isNotEmpty() || _telegramChats.value.isEmpty()) {
            _telegramChats.value = refreshedSorted
        }
        onResult(if (refreshedSorted.isNotEmpty()) refreshedSorted else _telegramChats.value)
    }
}

fun TelegramDriveRepository.hideChat(chatId: Long) {
    if (chatId == 0L || chatId == savedMessagesChatId) return
    synchronized(manifestLock) {
        currentManifest = currentManifest.copy(
            hiddenChatIds = currentManifest.hiddenChatIds + chatId,
            pinnedChatIds = currentManifest.pinnedChatIds - chatId,
            linkedChatIds = currentManifest.linkedChatIds - chatId,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    _telegramChats.value = _telegramChats.value.map {
        if (it.chatId == chatId) it.copy(isHidden = true, isPinned = false, isLinked = false) else it
    }
    saveCloudManifest()
}

fun TelegramDriveRepository.unhideChat(chatId: Long) {
    if (chatId == 0L) return
    synchronized(manifestLock) {
        currentManifest = currentManifest.copy(
            hiddenChatIds = currentManifest.hiddenChatIds - chatId,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    _telegramChats.value = _telegramChats.value.map {
        if (it.chatId == chatId) it.copy(isHidden = false) else it
    }
    saveCloudManifest()
}

fun TelegramDriveRepository.togglePinChat(chatId: Long) {
    if (chatId == 0L || chatId == savedMessagesChatId) return
    val nowPinned: Boolean
    synchronized(manifestLock) {
        val currentlyPinned = chatId in currentManifest.pinnedChatIds
        nowPinned = !currentlyPinned
        currentManifest = currentManifest.copy(
            pinnedChatIds = if (nowPinned) {
                currentManifest.pinnedChatIds + chatId
            } else {
                currentManifest.pinnedChatIds - chatId
            },
            hiddenChatIds = if (nowPinned) currentManifest.hiddenChatIds - chatId else currentManifest.hiddenChatIds,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    _telegramChats.value = _telegramChats.value.map {
        if (it.chatId == chatId) it.copy(isPinned = nowPinned, isHidden = if (nowPinned) false else it.isHidden) else it
    }
    saveCloudManifest()
}

fun TelegramDriveRepository.linkChatAsFolder(chatId: Long) {
    if (chatId == 0L || chatId == savedMessagesChatId) return
    synchronized(manifestLock) {
        currentManifest = currentManifest.copy(
            linkedChatIds = currentManifest.linkedChatIds + chatId,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    saveCloudManifest()
    gateway.send(TdApi.GetChat(chatId)) { res ->
        if (res is TdApi.Chat) {
            processDiscoveredFolder(res)
            fetchFiles(chatId)
        }
    }
}

fun TelegramDriveRepository.unlinkChatFolder(chatId: Long) {
    synchronized(manifestLock) {
        currentManifest = currentManifest.copy(
            linkedChatIds = currentManifest.linkedChatIds - chatId,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    saveCloudManifest()
    scope.launch {
        database.deleteItemCompletely(chatId, savedMessagesChatId)
    }
}

fun TelegramDriveRepository.setFolderColor(folder: TelegramDriveItem.Folder, colorKey: String?) {
    val normalized = colorKey?.takeIf { it.isNotBlank() && !it.equals(TelegramFolderColor.DEFAULT.key, ignoreCase = true) }
    synchronized(manifestLock) {
        if (folder.isVirtual && folder.virtualId != null) {
            val existing = currentManifest.virtualFolders[folder.virtualId] ?: return@synchronized
            val updatedMap = currentManifest.virtualFolders.toMutableMap()
            updatedMap[folder.virtualId] = existing.copy(colorKey = normalized)
            currentManifest = currentManifest.copy(
                virtualFolders = updatedMap,
                updatedAt = System.currentTimeMillis() / 1000L
            )
        } else {
            val updatedColors = currentManifest.chatFolderColors.toMutableMap()
            if (normalized == null) updatedColors.remove(folder.telegramChatId)
            else updatedColors[folder.telegramChatId] = normalized
            currentManifest = currentManifest.copy(
                chatFolderColors = updatedColors,
                updatedAt = System.currentTimeMillis() / 1000L
            )
        }
    }
    saveCloudManifest()
    scope.launch {
        database.updateFolderColor(folder.id, folder.parentChatId, normalized)
    }
}

fun TelegramDriveRepository.ensureVirtualFolderPath(
    segments: List<String>,
    rootParentId: String = "0",
    isSecure: Boolean = false
): String {
    var currentParent = rootParentId.ifBlank { "0" }
    var createdAny = false
    synchronized(manifestLock) {
        val map = currentManifest.virtualFolders.toMutableMap()
        for (raw in segments) {
            val clean = raw.trim()
            if (clean.isEmpty()) continue
            val existing = map.values.firstOrNull {
                it.parentId == currentParent && it.name.equals(clean, ignoreCase = true)
            }
            if (existing != null) {
                currentParent = existing.id
            } else {
                val newId = "vf_${System.nanoTime()}"
                val vf = VirtualFolder(
                    id = newId,
                    name = clean,
                    parentId = currentParent,
                    isSecure = isSecure || (currentParent.startsWith("vf_") && map[currentParent]?.isSecure == true)
                )
                map[newId] = vf
                currentParent = newId
                createdAny = true
            }
        }
        if (createdAny) {
            currentManifest = currentManifest.copy(
                virtualFolders = map,
                updatedAt = System.currentTimeMillis() / 1000L
            )
        }
    }
    if (createdAny) {
        syncVirtualFoldersToDb()
        saveCloudManifest()
    }
    return currentParent
}

fun TelegramDriveRepository.ensureVaultFolder(): TelegramDriveItem.Folder {
    val vId = ensureVirtualFolderPath(listOf("Private Vault"), rootParentId = "0", isSecure = true)
    val existing = database.getVirtualFolderById(vId)
    if (existing != null) return existing.toDomain() as TelegramDriveItem.Folder
    return TelegramDriveItem.Folder(
        id = vId.hashCode().toLong() and 0x7FFFFFFFFFFFFFFFL,
        parentChatId = savedMessagesChatId,
        name = "Private Vault",
        telegramChatId = 0L,
        isVirtual = true,
        virtualId = vId,
        virtualParentId = "0",
        isSecure = true,
        colorKey = TelegramFolderColor.VIOLET.key
    )
}

fun TelegramDriveRepository.lockVault() {
    sessionVault.lock()
}

fun TelegramDriveRepository.getChatSyncMode(chatId: Long): TelegramChatSyncMode {
    val raw = secureStore.getString("tg_chat_sync_mode_$chatId", TelegramChatSyncMode.ALL.key)
    return TelegramChatSyncMode.fromKey(raw)
}

fun TelegramDriveRepository.setChatSyncMode(chatId: Long, mode: TelegramChatSyncMode) {
    secureStore.saveString("tg_chat_sync_mode_$chatId", mode.key)
}

internal fun TelegramDriveRepository.isOnUnmeteredWifi(): Boolean = runCatching {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        ?: return@runCatching false
    val network = cm.activeNetwork ?: return@runCatching false
    val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
}.getOrDefault(false)



/**
 * Low-priority Wi-Fi delta warmup for pinned chats so Home Category tiles & global search
 * stay fresh even before opening each pinned chat manually.
 */
fun TelegramDriveRepository.triggerPinnedChatsBackgroundWarmup() {
    if (!gateway.isAvailable) return
    val now = System.currentTimeMillis()
    if (now - lastPinnedWarmupMs.get() < 10L * 60L * 1000L) return
    if (!isOnUnmeteredWifi()) return
    lastPinnedWarmupMs.set(now)
    scope.launch {
        kotlinx.coroutines.delay(2500L)
        val pinnedIds = synchronized(manifestLock) { currentManifest.pinnedChatIds.toList() }
        for (chatId in pinnedIds) {
            val state = database.getChatSyncState(chatId)
            if (state != null && (now - state.lastSyncedAt) < 10L * 60L * 1000L) continue
            loadAllDriveItems(chatId, forceFullSync = false)
            kotlinx.coroutines.delay(400L)
        }
    }
}

internal fun TelegramDriveRepository.loadAllDriveItems(
    chatId: Long,
    forceFullSync: Boolean = false,
    onComplete: () -> Unit = {}
) {
    if (!activeHistoryFetches.add(chatId)) {
        onComplete()
        return
    }
    _syncingChatIds.value = _syncingChatIds.value + chatId
    scope.launch {
        val syncState = if (forceFullSync) null else database.getChatSyncState(chatId)
        val stopAtMessageId = if (syncState != null && syncState.fullSyncDone && syncState.newestMessageId > 0L) {
            syncState.newestMessageId
        } else {
            0L
        }
        fetchHistoryRecursively(
            chatId = chatId,
            fromMessageId = 0L,
            stopAtMessageId = stopAtMessageId,
            fetchedIds = mutableListOf(),
            newestSeenRef = longArrayOf(syncState?.newestMessageId ?: 0L),
            oldestSeenRef = longArrayOf(syncState?.oldestMessageId ?: 0L)
        ) {
            activeHistoryFetches.remove(chatId)
            _syncingChatIds.value = _syncingChatIds.value - chatId
            onComplete()
        }
    }
}

internal fun TelegramDriveRepository.fetchHistoryRecursively(
    chatId: Long,
    fromMessageId: Long,
    stopAtMessageId: Long,
    fetchedIds: MutableList<Long>,
    newestSeenRef: LongArray,
    oldestSeenRef: LongArray,
    pageIndex: Int = 0,
    hasUnnotifiedWrites: Boolean = false,
    onComplete: () -> Unit
) {
    val isDeltaSync = stopAtMessageId > 0L
    gateway.send(TdApi.GetChatHistory(chatId, fromMessageId, 0, 100, false)) { result ->
        // Offload all mapping, mini-thumbnail disk I/O, and SQLite writes off TDLib's callback thread
        scope.launch {
            if (result !is TdApi.Messages) {
                if (hasUnnotifiedWrites) database.notifyItemsChanged()
                onComplete()
                return@launch
            }
            if (result.messages.isEmpty()) {
                if (!isDeltaSync) {
                    database.deleteFilesByChatNotInList(chatId, fetchedIds)
                }
                database.upsertChatSyncState(
                    chatId = chatId,
                    newestMessageId = newestSeenRef[0],
                    oldestMessageId = oldestSeenRef[0],
                    fullSyncDone = true
                )
                if (hasUnnotifiedWrites) database.notifyItemsChanged()
                onComplete()
                return@launch
            }

            var reachedKnownBoundary = false
            val pageMessages = if (isDeltaSync) {
                val fresh = ArrayList<TdApi.Message>(result.messages.size)
                for (msg in result.messages) {
                    if (msg.id <= stopAtMessageId) {
                        reachedKnownBoundary = true
                        break
                    }
                    fresh.add(msg)
                }
                fresh
            } else {
                result.messages.toList()
            }

            pageMessages.firstOrNull()?.id?.let { topId ->
                if (topId > newestSeenRef[0]) newestSeenRef[0] = topId
            }
            pageMessages.lastOrNull()?.id?.let { bottomId ->
                if (oldestSeenRef[0] == 0L || bottomId < oldestSeenRef[0]) oldestSeenRef[0] = bottomId
            }

            val entities = pageMessages.mapNotNull { msg ->
                if (msg.sendingState != null) return@mapNotNull null
                mapMessageToEntity(chatId, msg)
            }
            fetchedIds.addAll(entities.map { it.id })

            val nextFromId = result.messages.last().id
            val willContinue = !reachedKnownBoundary && nextFromId != fromMessageId
            // Notify immediately on first page, every 5 pages during large syncs, and on final page
            val shouldNotifyNow = pageIndex == 0 || pageIndex % 5 == 0 || !willContinue
            var nextUnnotified = hasUnnotifiedWrites
            if (entities.isNotEmpty()) {
                database.insertItemsPreservingStarred(entities, notify = shouldNotifyNow)
                nextUnnotified = !shouldNotifyNow
            }

            if (willContinue) {
                fetchHistoryRecursively(
                    chatId = chatId,
                    fromMessageId = nextFromId,
                    stopAtMessageId = stopAtMessageId,
                    fetchedIds = fetchedIds,
                    newestSeenRef = newestSeenRef,
                    oldestSeenRef = oldestSeenRef,
                    pageIndex = pageIndex + 1,
                    hasUnnotifiedWrites = nextUnnotified,
                    onComplete = onComplete
                )
            } else {
                if (!isDeltaSync) {
                    database.deleteFilesByChatNotInList(chatId, fetchedIds)
                }
                database.upsertChatSyncState(
                    chatId = chatId,
                    newestMessageId = newestSeenRef[0],
                    oldestMessageId = oldestSeenRef[0],
                    fullSyncDone = true
                )
                if (nextUnnotified) database.notifyItemsChanged()
                onComplete()
            }
        }
    }
}

internal fun TelegramDriveRepository.mapMessageToEntity(chatId: Long, message: TdApi.Message): TelegramDriveEntity? {
    val isSecureFolder = isChatSecure(chatId)
    val syncMode = getChatSyncMode(chatId)
    val content = message.content

    if (content is TdApi.MessageText && chatId == savedMessagesChatId) {
        handleDistributedMetadataMessage(message.id, content.text.text)
        return null
    }

    val entity = when (content) {
        is TdApi.MessageDocument -> {
            val caption = content.caption.text
            val isEncrypted = caption.contains("[ENC]") || isSecureFolder
            val splitInfo = TelegramDriveFileUtils.parseSplitMetadata(caption)
            val rawName = splitInfo?.originalName ?: content.document.fileName
            val cleanName = if (isEncrypted) TelegramDriveFileUtils.cleanEncryptedFileName(rawName) else rawName
            val mime = if (content.document.mimeType == "application/octet-stream" || content.document.mimeType.isEmpty()) {
                TelegramDriveFileUtils.getMimeType(cleanName)
            } else {
                content.document.mimeType
            }
            val thumb = content.document.thumbnail
            TelegramDriveEntity(
                id = message.id,
                name = cleanName,
                size = content.document.document.size.takeIf { it > 0L } ?: content.document.document.expectedSize,
                mimeType = mime,
                telegramFileId = content.document.document.id,
                parentChatId = chatId,
                isFolder = false,
                thumbnailPath = thumb?.file?.local?.path?.takeIf { it.isNotEmpty() } ?: persistMiniThumbnail("${chatId}_${message.id}", content.document.minithumbnail?.data),
                localPath = content.document.document.local.path.takeIf { content.document.document.local.isDownloadingCompleted && it.isNotEmpty() },
                createdAt = message.date.toLong() * 1000L,
                thumbnailFileId = thumb?.file?.id,
                remoteUniqueId = content.document.document.remote.uniqueId,
                thumbnailRemoteUniqueId = thumb?.file?.remote?.uniqueId,
                splitGroupId = splitInfo?.groupId,
                partIndex = splitInfo?.partIndex ?: 0,
                totalParts = splitInfo?.totalParts ?: 1,
                virtualParentId = resolveAndEnsureVirtualFolder(message.id, caption),
                isSecure = isSecureFolder,
                isEncrypted = isEncrypted,
                caption = TelegramDriveFileUtils.extractCleanCaption(caption),
                tags = TelegramDriveFileUtils.formatTagsForIndex(TelegramDriveFileUtils.extractHashtags(caption)),
                fileExt = TelegramDriveFileUtils.extractExtension(cleanName)
            )
        }
        is TdApi.MessagePhoto -> {
            val caption = content.caption.text
            val isEncrypted = caption.contains("[ENC]") || isSecureFolder
            val thumb = content.photo.sizes.firstOrNull { it.type == "m" }
                ?: content.photo.sizes.firstOrNull { it.type == "x" }
                ?: content.photo.sizes.firstOrNull()
            val full = content.photo.sizes.lastOrNull()?.photo
            TelegramDriveEntity(
                id = message.id,
                name = "Photo_${message.id}.jpg",
                size = full?.size?.takeIf { it > 0L } ?: full?.expectedSize ?: 0L,
                mimeType = "image/jpeg",
                telegramFileId = full?.id ?: 0,
                parentChatId = chatId,
                isFolder = false,
                thumbnailPath = thumb?.photo?.local?.path?.takeIf { it.isNotEmpty() } ?: persistMiniThumbnail("${chatId}_${message.id}", content.photo.minithumbnail?.data),
                localPath = full?.local?.path?.takeIf { full.local.isDownloadingCompleted && it.isNotEmpty() },
                createdAt = message.date.toLong() * 1000L,
                thumbnailFileId = thumb?.photo?.id,
                remoteUniqueId = full?.remote?.uniqueId,
                thumbnailRemoteUniqueId = thumb?.photo?.remote?.uniqueId,
                virtualParentId = resolveAndEnsureVirtualFolder(message.id, caption),
                isSecure = isSecureFolder,
                isEncrypted = isEncrypted,
                caption = TelegramDriveFileUtils.extractCleanCaption(caption),
                tags = TelegramDriveFileUtils.formatTagsForIndex(TelegramDriveFileUtils.extractHashtags(caption)),
                fileExt = "jpg"
            )
        }
        is TdApi.MessageVideo -> {
            val caption = content.caption.text
            val isEncrypted = caption.contains("[ENC]") || isSecureFolder
            val splitInfo = TelegramDriveFileUtils.parseSplitMetadata(caption)
            val rawName = splitInfo?.originalName ?: content.video.fileName.ifEmpty { "Video_${message.id}.mp4" }
            val cleanName = if (isEncrypted) TelegramDriveFileUtils.cleanEncryptedFileName(rawName) else rawName
            val mime = if (content.video.mimeType == "application/octet-stream" || content.video.mimeType.isEmpty()) {
                TelegramDriveFileUtils.getMimeType(cleanName)
            } else {
                content.video.mimeType
            }
            val thumb = content.video.thumbnail
            TelegramDriveEntity(
                id = message.id,
                name = cleanName,
                size = content.video.video.size.takeIf { it > 0L } ?: content.video.video.expectedSize,
                mimeType = mime,
                telegramFileId = content.video.video.id,
                parentChatId = chatId,
                isFolder = false,
                thumbnailPath = thumb?.file?.local?.path?.takeIf { it.isNotEmpty() } ?: persistMiniThumbnail("${chatId}_${message.id}", content.video.minithumbnail?.data),
                localPath = content.video.video.local.path.takeIf { content.video.video.local.isDownloadingCompleted && it.isNotEmpty() },
                createdAt = message.date.toLong() * 1000L,
                thumbnailFileId = thumb?.file?.id,
                remoteUniqueId = content.video.video.remote.uniqueId,
                thumbnailRemoteUniqueId = thumb?.file?.remote?.uniqueId,
                splitGroupId = splitInfo?.groupId,
                partIndex = splitInfo?.partIndex ?: 0,
                totalParts = splitInfo?.totalParts ?: 1,
                virtualParentId = resolveAndEnsureVirtualFolder(message.id, caption),
                isSecure = isSecureFolder,
                isEncrypted = isEncrypted,
                caption = TelegramDriveFileUtils.extractCleanCaption(caption),
                tags = TelegramDriveFileUtils.formatTagsForIndex(TelegramDriveFileUtils.extractHashtags(caption)),
                fileExt = TelegramDriveFileUtils.extractExtension(cleanName)
            )
        }
        is TdApi.MessageAudio -> {
            val caption = content.caption.text
            val isEncrypted = caption.contains("[ENC]") || isSecureFolder
            val splitInfo = TelegramDriveFileUtils.parseSplitMetadata(caption)
            val rawName = splitInfo?.originalName ?: content.audio.fileName.ifEmpty { "Audio_${message.id}.mp3" }
            val cleanName = if (isEncrypted) TelegramDriveFileUtils.cleanEncryptedFileName(rawName) else rawName
            val mime = if (content.audio.mimeType == "application/octet-stream" || content.audio.mimeType.isEmpty()) {
                TelegramDriveFileUtils.getMimeType(cleanName)
            } else {
                content.audio.mimeType
            }
            val audioThumb = content.audio.albumCoverThumbnail
            TelegramDriveEntity(
                id = message.id,
                name = cleanName,
                size = content.audio.audio.size.takeIf { it > 0L } ?: content.audio.audio.expectedSize,
                mimeType = mime,
                telegramFileId = content.audio.audio.id,
                parentChatId = chatId,
                isFolder = false,
                thumbnailPath = audioThumb?.file?.local?.path?.takeIf { it.isNotEmpty() } ?: persistMiniThumbnail("${chatId}_${message.id}", content.audio.albumCoverMinithumbnail?.data),
                localPath = content.audio.audio.local.path.takeIf { content.audio.audio.local.isDownloadingCompleted && it.isNotEmpty() },
                createdAt = message.date.toLong() * 1000L,
                thumbnailFileId = audioThumb?.file?.id,
                remoteUniqueId = content.audio.audio.remote.uniqueId,
                thumbnailRemoteUniqueId = audioThumb?.file?.remote?.uniqueId,
                splitGroupId = splitInfo?.groupId,
                partIndex = splitInfo?.partIndex ?: 0,
                totalParts = splitInfo?.totalParts ?: 1,
                virtualParentId = resolveAndEnsureVirtualFolder(message.id, caption),
                isSecure = isSecureFolder,
                isEncrypted = isEncrypted,
                caption = TelegramDriveFileUtils.extractCleanCaption(caption),
                tags = TelegramDriveFileUtils.formatTagsForIndex(TelegramDriveFileUtils.extractHashtags(caption)),
                fileExt = TelegramDriveFileUtils.extractExtension(cleanName)
            )
        }
        is TdApi.MessageAnimation -> {
            val caption = content.caption.text
            val isEncrypted = caption.contains("[ENC]") || isSecureFolder
            val thumb = content.animation.thumbnail
            TelegramDriveEntity(
                id = message.id,
                name = "Animation_${message.id}.mp4",
                size = content.animation.animation.size.takeIf { it > 0L } ?: content.animation.animation.expectedSize,
                mimeType = "video/mp4",
                telegramFileId = content.animation.animation.id,
                parentChatId = chatId,
                isFolder = false,
                thumbnailPath = thumb?.file?.local?.path?.takeIf { it.isNotEmpty() } ?: persistMiniThumbnail("${chatId}_${message.id}", content.animation.minithumbnail?.data),
                localPath = content.animation.animation.local.path.takeIf { content.animation.animation.local.isDownloadingCompleted && it.isNotEmpty() },
                createdAt = message.date.toLong() * 1000L,
                thumbnailFileId = thumb?.file?.id,
                remoteUniqueId = content.animation.animation.remote.uniqueId,
                thumbnailRemoteUniqueId = thumb?.file?.remote?.uniqueId,
                virtualParentId = resolveAndEnsureVirtualFolder(message.id, caption),
                isSecure = isSecureFolder,
                isEncrypted = isEncrypted,
                caption = TelegramDriveFileUtils.extractCleanCaption(caption),
                tags = TelegramDriveFileUtils.formatTagsForIndex(TelegramDriveFileUtils.extractHashtags(caption)),
                fileExt = "mp4"
            )
        }
        is TdApi.MessageVoiceNote -> TelegramDriveEntity(
            id = message.id,
            name = "Voice_${message.id}.ogg",
            size = content.voiceNote.voice.size.takeIf { it > 0L } ?: content.voiceNote.voice.expectedSize,
            mimeType = "audio/ogg",
            telegramFileId = content.voiceNote.voice.id,
            parentChatId = chatId,
            isFolder = false,
            localPath = content.voiceNote.voice.local.path.takeIf { content.voiceNote.voice.local.isDownloadingCompleted && it.isNotEmpty() },
            createdAt = message.date.toLong() * 1000L,
            remoteUniqueId = content.voiceNote.voice.remote.uniqueId,
            virtualParentId = "0",
            isSecure = isSecureFolder,
            isEncrypted = isSecureFolder
        )
        is TdApi.MessageVideoNote -> TelegramDriveEntity(
            id = message.id,
            name = "VideoNote_${message.id}.mp4",
            size = content.videoNote.video.size.takeIf { it > 0L } ?: content.videoNote.video.expectedSize,
            mimeType = "video/mp4",
            telegramFileId = content.videoNote.video.id,
            parentChatId = chatId,
            isFolder = false,
            localPath = content.videoNote.video.local.path.takeIf { content.videoNote.video.local.isDownloadingCompleted && it.isNotEmpty() },
            createdAt = message.date.toLong() * 1000L,
            remoteUniqueId = content.videoNote.video.remote.uniqueId,
            virtualParentId = "0",
            isSecure = isSecureFolder,
            isEncrypted = isSecureFolder
        )
        else -> null
    } ?: return null

    if (syncMode == TelegramChatSyncMode.MEDIA_ONLY && !entity.isFolder) {
        val isMedia = entity.mimeType.startsWith("image/", ignoreCase = true) ||
            entity.mimeType.startsWith("video/", ignoreCase = true) ||
            entity.mimeType.startsWith("audio/", ignoreCase = true)
        if (!isMedia) return null
    }

    return if (syncMode == TelegramChatSyncMode.AUTO_OFFLINE && !entity.isFolder) {
        entity.copy(isPinnedOffline = true)
    } else {
        entity
    }
}

internal fun TelegramDriveRepository.handleDistributedMetadataMessage(messageId: Long, text: String) {
    val idx = text.indexOf('{')
    if (idx == -1) return
    val jsonStr = text.substring(idx)

    if (text.startsWith(TelegramDriveRepository.VFOLDER_META_PREFIX)) {
        runCatching {
            val vf = TelegramManifestCodec.decodeVirtualFolder(jsonStr)
            var changed = false
            synchronized(manifestLock) {
                val deletedAt = currentManifest.deletedFolderIds[vf.id]
                if (deletedAt == null || vf.createdAt > deletedAt) {
                    val folders = currentManifest.virtualFolders.toMutableMap().apply { put(vf.id, vf) }
                    val metaIds = currentManifest.folderMetadataIds.toMutableMap().apply { put(vf.id, messageId) }
                    currentManifest = currentManifest.copy(
                        virtualFolders = folders,
                        folderMetadataIds = metaIds
                    )
                    changed = true
                }
            }
            if (changed) syncVirtualFoldersToDb()
        }
    } else if (text.startsWith(TelegramDriveRepository.FILE_META_PREFIX)) {
        runCatching {
            if (jsonStr.contains("partMessageIds")) {
                val master = TelegramManifestCodec.decodeSplitMaster(jsonStr)
                synchronized(manifestLock) {
                    val masters = currentManifest.splitFileMasters.toMutableMap()
                    masters[master.groupId] = master.copy(metadataMessageId = messageId)
                    currentManifest = currentManifest.copy(splitFileMasters = masters)
                }
            } else {
                val meta = TelegramManifestCodec.decodeFileMetadata(jsonStr)
                synchronized(manifestLock) {
                    val mappings = currentManifest.fileMappings.toMutableMap()
                    val metaIds = currentManifest.fileMetadataIds.toMutableMap()
                    mappings[meta.messageId.toString()] = meta.virtualFolderId ?: "0"
                    metaIds[meta.messageId.toString()] = messageId
                    currentManifest = currentManifest.copy(
                        fileMappings = mappings,
                        fileMetadataIds = metaIds
                    )
                }
                scope.launch { database.updateVirtualParent(meta.messageId, meta.virtualFolderId ?: "0") }
            }
        }
    }
}

internal fun TelegramDriveRepository.resolveAndEnsureVirtualFolder(messageId: Long, caption: String): String {
    val tagId = TelegramDriveFileUtils.parseVirtualFolderTag(caption)
    var shouldSave = false
    val finalId = synchronized(manifestLock) {
        val mappedId = currentManifest.fileMappings[messageId.toString()]
        val id = mappedId ?: tagId ?: "0"
        if (id != "0" && !currentManifest.virtualFolders.containsKey(id)) {
            if (currentManifest.deletedFolderIds.containsKey(id)) {
                return "0"
            }
            val recovered = VirtualFolder(
                id = id,
                name = "Recovered_${id.takeLast(6)}",
                parentId = "0",
                createdAt = System.currentTimeMillis() / 1000L
            )
            val folders = currentManifest.virtualFolders.toMutableMap().apply { put(id, recovered) }
            val mappings = currentManifest.fileMappings.toMutableMap()
            if (tagId != null) mappings[messageId.toString()] = tagId
            currentManifest = currentManifest.copy(virtualFolders = folders, fileMappings = mappings)
            shouldSave = true
        }
        id
    }
    if (shouldSave) {
        syncVirtualFoldersToDb()
        saveCloudManifest()
    }
    return finalId
}


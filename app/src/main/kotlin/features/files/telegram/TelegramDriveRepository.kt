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
 * Unified Telegram Drive repository covering:
 * - TDLib authentication (API credentials, phone, OTP, 2FA, logout)
 * - Saved Messages root drive + Telegram Channels / Private Groups / Archived Channels
 * - Virtual Folders, Cloud Manifest (`#TELEDRIVE_MANIFEST`), Distributed Metadata & Backups
 * - Auto-Split (>2 GB) & Merge, Client-Side AES-256-GCM Encryption for Secure Folders
 * - File CRUD (upload, download, preview, save to Downloads, star, rename, move, delete)
 * - Telegram Sharing (invite links, chat admins, forward to phone)
 * - Strictly scoped cache limits & storage analytics (never touches Emre's own app data)
 */
class TelegramDriveRepository(
    private val context: Context,
    private val gateway: TelegramGateway,
    val secureStore: TelegramSecureStore,
    val masterPassword: TelegramMasterPassword,
    val sessionVault: TelegramSessionVault,
    private val database: TelegramDriveDatabase,
    val transferRepository: TelegramTransferRepository,
    val streamServer: TelegramStreamServer = TelegramStreamServer(gateway),
    val accountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID,
    private val sharedApiStore: TelegramSecureStore = secureStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manifestLock = Any()
    private val thumbQueueLock = Any()
    private val inflightThumbIds = LinkedHashSet<Int>(MAX_INFLIGHT_THUMBNAILS + 2)
    private val lastStorageSweepMs = AtomicLong(0L)

    val hasBuiltInApiCredentials: Boolean
        get() = BuildConfig.TELEGRAM_API_ID > 0 && BuildConfig.TELEGRAM_API_HASH.isNotBlank()

    private fun resolveActiveApiCredentials(): Pair<Int, String>? {
        if (secureStore.isApiConfigured() &&
            !secureStore.getBoolean(TelegramSecureStore.KEY_API_CLEARED, false)
        ) {
            return secureStore.getApiId() to secureStore.getApiHash()
        }
        if (sharedApiStore !== secureStore &&
            sharedApiStore.isApiConfigured() &&
            !sharedApiStore.getBoolean(TelegramSecureStore.KEY_API_CLEARED, false)
        ) {
            return sharedApiStore.getApiId() to sharedApiStore.getApiHash()
        }
        if (hasBuiltInApiCredentials) {
            return BuildConfig.TELEGRAM_API_ID to BuildConfig.TELEGRAM_API_HASH
        }
        return null
    }

    private val _uploadMode = MutableStateFlow(
        TelegramUploadMode.fromKey(secureStore.getString(KEY_UPLOAD_MODE, TelegramUploadMode.ORIGINAL.key))
    )
    val uploadMode: StateFlow<TelegramUploadMode> = _uploadMode.asStateFlow()

    private val _defaultEncryptOnUpload = MutableStateFlow(
        secureStore.getBoolean(KEY_ENCRYPT_ON_UPLOAD, false)
    )
    val defaultEncryptOnUpload: StateFlow<Boolean> = _defaultEncryptOnUpload.asStateFlow()

    private val _rcloneMirrorRemote = MutableStateFlow(
        secureStore.getString(KEY_RCLONE_MIRROR_REMOTE, "").orEmpty()
    )
    val rcloneMirrorRemote: StateFlow<String> = _rcloneMirrorRemote.asStateFlow()

    private val _rcloneMirrorPath = MutableStateFlow(
        secureStore.getString(KEY_RCLONE_MIRROR_PATH, "").orEmpty()
    )
    val rcloneMirrorPath: StateFlow<String> = _rcloneMirrorPath.asStateFlow()

    private val _rcloneMirrorEnabled = MutableStateFlow(
        secureStore.getBoolean(KEY_RCLONE_MIRROR_ENABLED, false)
    )
    val rcloneMirrorEnabled: StateFlow<Boolean> = _rcloneMirrorEnabled.asStateFlow()

    fun setUploadMode(mode: TelegramUploadMode) {
        _uploadMode.value = mode
        secureStore.saveString(KEY_UPLOAD_MODE, mode.key)
    }

    fun setDefaultEncryptOnUpload(enabled: Boolean) {
        _defaultEncryptOnUpload.value = enabled
        secureStore.saveBoolean(KEY_ENCRYPT_ON_UPLOAD, enabled)
    }

    fun setRcloneMirrorDestination(remoteName: String, remotePath: String) {
        val cleanRemote = remoteName.trim().removeSuffix(":")
        val cleanPath = RcloneEngine.normalizeSubPath(remotePath)
        _rcloneMirrorRemote.value = cleanRemote
        _rcloneMirrorPath.value = cleanPath
        secureStore.saveString(KEY_RCLONE_MIRROR_REMOTE, cleanRemote)
        secureStore.saveString(KEY_RCLONE_MIRROR_PATH, cleanPath)
        if (cleanRemote.isBlank()) {
            _rcloneMirrorEnabled.value = false
            secureStore.saveBoolean(KEY_RCLONE_MIRROR_ENABLED, false)
        }
    }

    fun setRcloneMirrorEnabled(enabled: Boolean) {
        val effective = enabled && _rcloneMirrorRemote.value.isNotBlank()
        _rcloneMirrorEnabled.value = effective
        secureStore.saveBoolean(KEY_RCLONE_MIRROR_ENABLED, effective)
    }

    fun isFolderEncryptOnUpload(chatId: Long?, virtualFolderId: String?): Boolean {
        val vfId = virtualFolderId?.takeIf { it.isNotBlank() && it != "0" }
        synchronized(manifestLock) {
            if (vfId != null) {
                val vf = currentManifest.virtualFolders[vfId]
                if (vf != null && (vf.encryptOnUpload || vf.isSecure)) return true
            }
            val targetChat = chatId ?: savedMessagesChatId
            if (targetChat != 0L && (currentManifest.encryptedFolderChatIds.contains(targetChat) || currentManifest.secureFolderChatIds.contains(targetChat))) {
                return true
            }
        }
        return false
    }

    fun setFolderEncryptOnUpload(chatId: Long?, virtualFolderId: String?, enabled: Boolean) {
        val vfId = virtualFolderId?.takeIf { it.isNotBlank() && it != "0" }
        var changed = false
        synchronized(manifestLock) {
            if (vfId != null) {
                val existing = currentManifest.virtualFolders[vfId]
                if (existing != null && existing.encryptOnUpload != enabled) {
                    val updated = currentManifest.virtualFolders.toMutableMap()
                    updated[vfId] = existing.copy(encryptOnUpload = enabled)
                    currentManifest = currentManifest.copy(
                        virtualFolders = updated,
                        updatedAt = System.currentTimeMillis() / 1000L
                    )
                    changed = true
                }
            } else {
                val targetChat = chatId ?: savedMessagesChatId
                if (targetChat != 0L) {
                    val updated = currentManifest.encryptedFolderChatIds.toMutableSet()
                    changed = if (enabled) updated.add(targetChat) else updated.remove(targetChat)
                    if (changed) {
                        currentManifest = currentManifest.copy(
                            encryptedFolderChatIds = updated,
                            updatedAt = System.currentTimeMillis() / 1000L
                        )
                    }
                }
            }
        }
        if (changed) {
            saveCloudManifest()
            database.notifyItemsChanged()
        }
    }

    private val _liveThumbnailPaths = MutableStateFlow<Map<Int, String>>(emptyMap())
    val liveThumbnailPaths: StateFlow<Map<Int, String>> = _liveThumbnailPaths.asStateFlow()

    private val _smartFilters = MutableStateFlow<List<TelegramSmartFilter>>(emptyList())
    val smartFilters: StateFlow<List<TelegramSmartFilter>> = _smartFilters.asStateFlow()

    private val _watchedFolderRules = MutableStateFlow<List<TelegramWatchedFolderRule>>(
        TelegramWatchedFoldersStore.load(secureStore)
    )
    val watchedFolderRules: StateFlow<List<TelegramWatchedFolderRule>> = _watchedFolderRules.asStateFlow()

    private val _activeLanShare = MutableStateFlow<TelegramLanShareSession?>(null)
    val activeLanShare: StateFlow<TelegramLanShareSession?> = _activeLanShare.asStateFlow()

    private val _splitThresholdMode = MutableStateFlow(
        TelegramSplitThresholdMode.fromKey(secureStore.getString("tg_split_threshold_mode", "2gb"))
    )
    val splitThresholdMode: StateFlow<TelegramSplitThresholdMode> = _splitThresholdMode.asStateFlow()

    private val _clipboardDropChatId = MutableStateFlow(
        secureStore.getString("tg_clipboard_drop_chat_id", "0")?.toLongOrNull() ?: 0L
    )
    val clipboardDropChatId: StateFlow<Long> = _clipboardDropChatId.asStateFlow()

    private val _clipboardDropVirtualFolderId = MutableStateFlow(
        secureStore.getString("tg_clipboard_drop_vf_id", "0").orEmpty().ifBlank { "0" }
    )
    val clipboardDropVirtualFolderId: StateFlow<String> = _clipboardDropVirtualFolderId.asStateFlow()

    private val _accountRoutingRules = MutableStateFlow<List<TelegramAccountRoutingRule>>(
        TelegramAccountRoutingStore.load(context)
    )
    val accountRoutingRules: StateFlow<List<TelegramAccountRoutingRule>> = _accountRoutingRules.asStateFlow()

    fun setSplitThresholdMode(mode: TelegramSplitThresholdMode) {
        _splitThresholdMode.value = mode
        secureStore.saveString("tg_split_threshold_mode", mode.key)
    }

    fun setClipboardDropTarget(chatId: Long, virtualFolderId: String = "0") {
        val vf = virtualFolderId.ifBlank { "0" }
        _clipboardDropChatId.value = chatId
        _clipboardDropVirtualFolderId.value = vf
        secureStore.saveString("tg_clipboard_drop_chat_id", chatId.toString())
        secureStore.saveString("tg_clipboard_drop_vf_id", vf)
    }

    fun saveAccountRoutingRule(rule: TelegramAccountRoutingRule) {
        val next = _accountRoutingRules.value.filterNot { it.id == rule.id } + rule
        _accountRoutingRules.value = next
        TelegramAccountRoutingStore.save(context, next)
    }

    fun deleteAccountRoutingRule(ruleId: String) {
        val next = _accountRoutingRules.value.filterNot { it.id == ruleId }
        _accountRoutingRules.value = next
        TelegramAccountRoutingStore.save(context, next)
    }

    fun resolveRoutingRuleForFolder(folderName: String?): TelegramAccountRoutingRule? {
        val key = folderName?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
        return _accountRoutingRules.value.firstOrNull {
            it.folderName.trim().lowercase(Locale.US) == key
        }
    }
    private val pendingFilePathLock = Any()
    private val pendingFilePathUpdates = LinkedHashMap<Int, Triple<Int, String, String>>()
    private val pathFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun publishCompletedFile(file: TdApi.File) {
        val path = file.local.path
        if (path.isEmpty()) return
        synchronized(thumbQueueLock) { inflightThumbIds.remove(file.id) }
        clearLiveProgress(file.id)
        _liveThumbnailPaths.update { currentLive ->
            if (currentLive[file.id] == path) currentLive
            else {
                val next = LinkedHashMap<Int, String>(minOf(currentLive.size + 1, 4100))
                next.putAll(currentLive)
                next[file.id] = path
                while (next.size > 4096) {
                    val firstKey = next.keys.firstOrNull() ?: break
                    next.remove(firstKey)
                }
                next
            }
        }
        synchronized(pendingFilePathLock) {
            pendingFilePathUpdates[file.id] = Triple(file.id, file.remote.uniqueId, path)
        }
        if (pathFlushScheduled.compareAndSet(false, true)) {
            scope.launch {
                delay(250L)
                pathFlushScheduled.set(false)
                val batch = synchronized(pendingFilePathLock) {
                    if (pendingFilePathUpdates.isEmpty()) emptyList()
                    else {
                        val list = pendingFilePathUpdates.values.toList()
                        pendingFilePathUpdates.clear()
                        list
                    }
                }
                if (batch.isNotEmpty()) {
                    database.updateDownloadedFilePathsBatch(batch, notify = false)
                }
            }
        }
    }

    private val _liveFileProgress = MutableStateFlow<Map<Int, TelegramLiveFileProgress>>(emptyMap())
    val liveFileProgress: StateFlow<Map<Int, TelegramLiveFileProgress>> = _liveFileProgress.asStateFlow()
    private val lastProgressEmitMs = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    private fun setLiveProgress(fileId: Int, downloaded: Long, total: Long, force: Boolean = false) {
        if (fileId <= 0) return
        val now = System.currentTimeMillis()
        val prev = _liveFileProgress.value[fileId]
        val prevTime = lastProgressEmitMs[fileId] ?: 0L
        if (!force && prev != null && (now - prevTime) < 100L && downloaded < total) {
            val prevPct = prev.percent
            val nextPct = if (total > 0L) ((downloaded * 100L) / total).toInt() else 0
            if (kotlin.math.abs(nextPct - prevPct) < 2) return
        }
        lastProgressEmitMs[fileId] = now
        _liveFileProgress.update { current ->
            val next = LinkedHashMap<Int, TelegramLiveFileProgress>(current.size + 1)
            next.putAll(current)
            next[fileId] = TelegramLiveFileProgress(fileId, downloaded, total)
            next
        }
    }

    private fun clearLiveProgress(fileId: Int) {
        lastProgressEmitMs.remove(fileId)
        _liveFileProgress.update { current ->
            if (!current.containsKey(fileId)) current
            else {
                val next = LinkedHashMap<Int, TelegramLiveFileProgress>(current.size)
                next.putAll(current)
                next.remove(fileId)
                next
            }
        }
    }

    private fun persistMiniThumbnail(key: String, data: ByteArray?): String? {
        if (data == null || data.isEmpty()) return null
        return runCatching {
            val dir = TelegramDriveFileUtils.scopedPreviewDir(context, accountId)
            val file = File(dir, "mini_${key.replace(Regex("[^A-Za-z0-9_-]"), "_")}.jpg")
            if (!file.exists() || file.length() == 0L) {
                file.writeBytes(data)
            }
            file.absolutePath
        }.getOrNull()
    }

    private fun enqueueThumbnailDownload(fileId: Int, priority: Int = 20, expectedTotal: Long = 0L) {
        if (fileId <= 0 || !gateway.isAvailable) return
        var evictedId: Int? = null
        val shouldStart = synchronized(thumbQueueLock) {
            if (inflightThumbIds.remove(fileId)) {
                // Already in-flight: bump to most-recently-visible tail
                inflightThumbIds.add(fileId)
                false
            } else {
                if (inflightThumbIds.size >= MAX_INFLIGHT_THUMBNAILS) {
                    evictedId = inflightThumbIds.firstOrNull()
                    if (evictedId != null) inflightThumbIds.remove(evictedId)
                }
                inflightThumbIds.add(fileId)
                true
            }
        }
        evictedId?.let { oldId ->
            clearLiveProgress(oldId)
            gateway.send(TdApi.CancelDownloadFile(oldId, false))
        }
        if (!shouldStart) return
        setLiveProgress(fileId, 0L, expectedTotal, force = true)
        gateway.send(TdApi.DownloadFile(fileId, priority, 0, 0, false)) { result ->
            when {
                result is TdApi.Error -> {
                    synchronized(thumbQueueLock) { inflightThumbIds.remove(fileId) }
                    clearLiveProgress(fileId)
                }
                result is TdApi.File && result.local.isDownloadingCompleted && result.local.path.isNotEmpty() -> {
                    publishCompletedFile(result)
                }
            }
        }
    }

    /**
     * Cancels all pending off-view thumbnails immediately on folder/tab switch or when
     * prioritizing a foreground media stream or tapped file download.
     */
    fun clearPendingThumbnails() {
        val toCancel = synchronized(thumbQueueLock) {
            if (inflightThumbIds.isEmpty()) return
            val copy = inflightThumbIds.toList()
            inflightThumbIds.clear()
            copy
        }
        toCancel.forEach { oldId ->
            clearLiveProgress(oldId)
            if (gateway.isAvailable) {
                gateway.send(TdApi.CancelDownloadFile(oldId, false))
            }
        }
    }

    /**
     * Cancels a single item's pending thumbnail when its composable scrolls out of the viewport,
     * freeing TDLib download slots strictly for currently visible items.
     */
    fun cancelThumbnail(item: TelegramDriveItem.File) {
        val thumbId = item.thumbnailFileId
        val candidateIds = listOfNotNull(
            thumbId?.takeIf { it > 0 },
            item.telegramFileId.takeIf { it > 0 && thumbId == null }
        )
        if (candidateIds.isEmpty()) return
        val cancelled = synchronized(thumbQueueLock) {
            candidateIds.filter { inflightThumbIds.remove(it) }
        }
        cancelled.forEach { id ->
            clearLiveProgress(id)
            if (gateway.isAvailable) {
                gateway.send(TdApi.CancelDownloadFile(id, false))
            }
        }
    }

    /**
     * Zero-disk-I/O on-demand thumbnail loader called for visible items in List/Compact/Grid/Media views.
     * Uses a bounded visible-first queue (canceling scrolled-offscreen downloads) to prevent RAM/network
     * pressure, upgrades inline mini-thumbnails to crisp previews at priority 30, and fetches small
     * image documents (<= 4 MB) at priority 26.
     */
    fun requestThumbnail(item: TelegramDriveItem.File) {
        if (!gateway.isAvailable || !_thumbnailAutoDownload.value) return
        val thumbId = item.thumbnailFileId
        val liveMap = _liveThumbnailPaths.value
        val liveHit = (thumbId?.let { liveMap[it] } ?: liveMap[item.telegramFileId])
            ?.takeIf { it.isNotEmpty() }
        if (liveHit != null) return
        val existingThumb = item.thumbnailPath
            ?.takeIf { it.isNotEmpty() && !it.substringAfterLast('/').startsWith("mini_") }
        if (existingThumb != null) return
        if (!item.localPath.isNullOrEmpty()) return
        if (thumbId != null && thumbId > 0) {
            enqueueThumbnailDownload(thumbId, priority = 20)
        } else if (item.isImage && item.telegramFileId > 0 && item.size in 1L..4_000_000L && !item.isEncrypted) {
            enqueueThumbnailDownload(item.telegramFileId, priority = 16, expectedTotal = item.size)
        }
    }

    // ---- Auth state (optimistic READY when previously authorized to prevent screen flash) ----
    private val _authStep = MutableStateFlow(
        when {
            !gateway.isAvailable -> TelegramAuthStep.UNAVAILABLE
            secureStore.getBoolean(KEY_WAS_AUTHORIZED, false) -> TelegramAuthStep.READY
            else -> TelegramAuthStep.INITIALIZING
        }
    )
    val authStep: StateFlow<TelegramAuthStep> = _authStep.asStateFlow()

    private val _authError = MutableStateFlow<String?>(gateway.unavailableReason)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val _authDetails = MutableStateFlow(TelegramAuthDetails())
    val authDetails: StateFlow<TelegramAuthDetails> = _authDetails.asStateFlow()

    // ---- Drive & Manifest state (restored synchronously to prevent blank frame on open) ----
    private var savedMessagesChatId: Long = secureStore.getLong(KEY_SAVED_MESSAGES_CHAT_ID, 0L)
    private val _savedMessagesChatIdFlow = MutableStateFlow(savedMessagesChatId)
    val savedMessagesChatIdFlow: StateFlow<Long> = _savedMessagesChatIdFlow.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _syncingChatIds = MutableStateFlow<Set<Long>>(emptySet())
    val syncingChatIds: StateFlow<Set<Long>> = _syncingChatIds.asStateFlow()

    private val activeHistoryFetches = java.util.Collections.synchronizedSet(HashSet<Long>())
    private val folderItemsCacheLock = Any()
    private val cachedFolderItems = LinkedHashMap<String, List<TelegramDriveItem>>(18, 0.75f, true)
    @Volatile private var cachedAllFiles: List<TelegramDriveItem.File>? = null
    @Volatile private var cachedAllFolders: List<TelegramDriveItem.Folder>? = null
    @Volatile private var cachedStarredItems: List<TelegramDriveItem>? = null
    @Volatile private var cachedHomeSummary: TelegramHomeSummary? = null
    @Volatile private var cachedFolderStats: Map<String, TelegramFolderStats>? = null

    private val _telegramChats = MutableStateFlow<List<TelegramLinkableChat>>(emptyList())
    val telegramChats: StateFlow<List<TelegramLinkableChat>> = _telegramChats.asStateFlow()

    private var currentManifest = TelegramDriveManifest()
    private var manifestMessageId: Long = 0L

    // ---- Scoped Settings state ----
    private val _cacheSizeLimit = MutableStateFlow(
        secureStore.getLong(KEY_CACHE_SIZE_LIMIT, DEFAULT_CACHE_SIZE)
    )
    val cacheSizeLimit: StateFlow<Long> = _cacheSizeLimit.asStateFlow()

    private val _cacheAgeLimit = MutableStateFlow(
        secureStore.getInt(KEY_CACHE_AGE_LIMIT, DEFAULT_CACHE_AGE)
    )
    val cacheAgeLimit: StateFlow<Int> = _cacheAgeLimit.asStateFlow()

    private val _thumbnailAutoDownload = MutableStateFlow(
        secureStore.getBoolean(KEY_THUMBNAIL_AUTO_DOWNLOAD, true)
    )
    val thumbnailAutoDownload: StateFlow<Boolean> = _thumbnailAutoDownload.asStateFlow()

    private val _backupWifiOnly = MutableStateFlow(
        secureStore.getBoolean(KEY_BACKUP_WIFI_ONLY, true)
    )
    val backupWifiOnly: StateFlow<Boolean> = _backupWifiOnly.asStateFlow()

    private val _autoBackupEnabled = MutableStateFlow(
        secureStore.getBoolean(KEY_AUTO_BACKUP_ENABLED, false)
    )
    val autoBackupEnabled: StateFlow<Boolean> = _autoBackupEnabled.asStateFlow()

    private val _backupFolders = MutableStateFlow(
        secureStore.getStringList(TelegramSecureStore.KEY_BACKUP_FOLDERS)
    )
    val backupFolders: StateFlow<List<String>> = _backupFolders.asStateFlow()

    private val _lastBackupTime = MutableStateFlow(
        secureStore.getLong(TelegramSecureStore.KEY_LAST_BACKUP_TIME, 0L)
    )
    val lastBackupTime: StateFlow<Long> = _lastBackupTime.asStateFlow()

    private val _backupDestinationChatId = MutableStateFlow(
        secureStore.getLong(KEY_BACKUP_DESTINATION_CHAT_ID, 0L)
    )
    val backupDestinationChatId: StateFlow<Long> = _backupDestinationChatId.asStateFlow()

    private val _freeUpSpaceAfterUpload = MutableStateFlow(
        secureStore.getBoolean(TelegramSecureStore.KEY_FREE_UP_SPACE_AFTER_UPLOAD, false)
    )
    val freeUpSpaceAfterUpload: StateFlow<Boolean> = _freeUpSpaceAfterUpload.asStateFlow()

    init {
        streamServer.onStreamFinished = {
            enforceStorageBudget(force = false)
        }
        scope.launch {
            TelegramDriveFileUtils.sweepOrphanTempFiles(context, activeTransferPaths(), accountId = accountId)
            TelegramDriveFileUtils.pruneDirectoryByLru(
                dir = TelegramDriveFileUtils.scopedPreviewDir(context, accountId),
                maxBytes = TelegramDriveFileUtils.PREVIEW_CACHE_MAX_BYTES,
                maxAgeMs = TelegramDriveFileUtils.PREVIEW_CACHE_MAX_AGE_MS,
                protectedPaths = activeTransferPaths()
            )
            database.pruneOldTransfers(100)
        }
        if (gateway.isAvailable) {
            scope.launch {
                gateway.updates.collect { update ->
                    when (update) {
                        is TdApi.UpdateAuthorizationState -> handleAuthState(update.authorizationState)
                        is TdApi.UpdateNewMessage -> {
                            val msg = update.message
                            if (msg.sendingState == null) {
                                scope.launch {
                                    mapMessageToEntity(msg.chatId, msg)?.let { entity ->
                                        database.insertItemsPreservingStarred(listOf(entity))
                                        val prev = database.getChatSyncState(msg.chatId)
                                        if (prev != null && msg.id > prev.newestMessageId) {
                                            database.upsertChatSyncState(
                                                chatId = msg.chatId,
                                                newestMessageId = msg.id,
                                                oldestMessageId = prev.oldestMessageId,
                                                fullSyncDone = prev.fullSyncDone
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        is TdApi.UpdateDeleteMessages -> {
                            if ((update.isPermanent || !update.fromCache) && update.messageIds.isNotEmpty()) {
                                val cid = update.chatId
                                val ids = update.messageIds
                                scope.launch { database.deleteItemsByIds(cid, ids) }
                            }
                        }
                        is TdApi.UpdateFile -> {
                            val file = update.file
                            streamServer.notifyFileUpdate(file)
                            if (file.local.isDownloadingActive && !file.local.isDownloadingCompleted) {
                                val totalBytes = file.expectedSize.takeIf { it > 0L } ?: file.size
                                setLiveProgress(file.id, file.local.downloadedSize, totalBytes)
                            } else {
                                synchronized(thumbQueueLock) { inflightThumbIds.remove(file.id) }
                                clearLiveProgress(file.id)
                            }
                            if (file.local.isDownloadingCompleted && file.local.path.isNotEmpty()) {
                                publishCompletedFile(file)
                            }
                        }
                    }
                }
            }
            gateway.send(TdApi.GetAuthorizationState()) { result ->
                if (result is TdApi.AuthorizationState) {
                    handleAuthState(result)
                }
            }
        }
    }

    // ==================== Authentication ====================

    private fun handleAuthState(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                val creds = resolveActiveApiCredentials()
                if (creds != null) {
                    sendTdlibParameters(creds.first, creds.second)
                } else {
                    _authStep.value = TelegramAuthStep.NEED_API_CREDENTIALS
                }
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                secureStore.saveBoolean(KEY_WAS_AUTHORIZED, false)
                TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
                _authDetails.update { it.copy(isSubmitting = false, qrLink = "") }
                _authStep.value = TelegramAuthStep.NEED_PHONE_NUMBER
            }
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> {
                secureStore.saveBoolean(KEY_WAS_AUTHORIZED, false)
                TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
                _authError.value = null
                _authDetails.update { it.copy(qrLink = state.link, isSubmitting = false) }
                _authStep.value = TelegramAuthStep.NEED_QR_CONFIRMATION
            }
            is TdApi.AuthorizationStateWaitEmailAddress -> {
                secureStore.saveBoolean(KEY_WAS_AUTHORIZED, false)
                TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
                _authDetails.update { it.copy(isSubmitting = false) }
                _authStep.value = TelegramAuthStep.NEED_EMAIL_ADDRESS
            }
            is TdApi.AuthorizationStateWaitEmailCode -> {
                secureStore.saveBoolean(KEY_WAS_AUTHORIZED, false)
                TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
                _authDetails.update {
                    it.copy(
                        emailAddressPattern = state.codeInfo.emailAddressPattern,
                        isSubmitting = false
                    )
                }
                _authStep.value = TelegramAuthStep.NEED_EMAIL_CODE
            }
            is TdApi.AuthorizationStateWaitCode -> {
                secureStore.saveBoolean(KEY_WAS_AUTHORIZED, false)
                TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
                val info = state.codeInfo
                _authDetails.update {
                    it.copy(
                        phoneNumber = info.phoneNumber.ifBlank { it.phoneNumber },
                        codeTypeLabel = describeAuthCodeType(info.type),
                        nextCodeTypeLabel = info.nextType?.let { next -> describeAuthCodeType(next) },
                        codeLength = extractAuthCodeLength(info.type),
                        resendTimeoutSeconds = info.timeout.coerceAtLeast(0),
                        isSubmitting = false
                    )
                }
                _authStep.value = TelegramAuthStep.NEED_AUTH_CODE
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                secureStore.saveBoolean(KEY_WAS_AUTHORIZED, false)
                TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
                _authDetails.update {
                    it.copy(
                        passwordHint = state.passwordHint.orEmpty(),
                        hasRecoveryEmail = state.hasRecoveryEmailAddress,
                        recoveryEmailPattern = state.recoveryEmailAddressPattern.orEmpty(),
                        isSubmitting = false
                    )
                }
                _authStep.value = TelegramAuthStep.NEED_PASSWORD
            }
            is TdApi.AuthorizationStateWaitRegistration -> {
                secureStore.saveBoolean(KEY_WAS_AUTHORIZED, false)
                TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
                _authDetails.update { it.copy(isSubmitting = false) }
                _authStep.value = TelegramAuthStep.NEED_REGISTRATION
            }
            is TdApi.AuthorizationStateReady -> {
                secureStore.saveBoolean(KEY_WAS_AUTHORIZED, true)
                TelegramDriveGraph.markAccountAuthorizedState(context, accountId, true)
                _authError.value = null
                _authDetails.value = TelegramAuthDetails()
                _authStep.value = TelegramAuthStep.READY
                refreshAccountProfileMetadata()
                applyCacheSettings()
                fetchFiles()
                refreshTelegramChats()
            }
            is TdApi.AuthorizationStateLoggingOut,
            is TdApi.AuthorizationStateClosing,
            is TdApi.AuthorizationStateClosed -> {
                secureStore.saveBoolean(KEY_WAS_AUTHORIZED, false)
                _authStep.value = if (hasBuiltInApiCredentials) {
                    TelegramAuthStep.NEED_PHONE_NUMBER
                } else {
                    TelegramAuthStep.NEED_API_CREDENTIALS
                }
            }
        }
    }

    private fun sendTdlibParameters(apiId: Int, apiHash: String) {
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
        }.getOrDefault("1.0")
        val params = TdApi.SetTdlibParameters(
            false,
            TelegramDriveFileUtils.scopedTdlibDir(context, accountId).absolutePath,
            TelegramDriveFileUtils.scopedTdlibFilesDir(context, accountId).absolutePath,
            ByteArray(0),
            true,
            true,
            true,
            false,
            apiId,
            apiHash,
            "en",
            Build.MODEL,
            Build.VERSION.RELEASE,
            versionName
        )
        gateway.send(params) { result ->
            if (result is TdApi.Error) {
                _authError.value = result.message
                _authStep.value = if (hasBuiltInApiCredentials) {
                    TelegramAuthStep.NEED_PHONE_NUMBER
                } else {
                    TelegramAuthStep.NEED_API_CREDENTIALS
                }
            } else {
                _authError.value = null
                applyCacheSettings()
                gateway.send(TdApi.GetAuthorizationState()) { stateObj ->
                    if (stateObj is TdApi.AuthorizationState) {
                        handleAuthState(stateObj)
                    }
                }
            }
        }
    }

    fun saveApiCredentials(apiId: Int, apiHash: String) {
        if (apiId <= 0 || apiHash.isBlank()) {
            _authError.value = "Enter a valid numeric API ID and non-empty API Hash."
            return
        }
        _authError.value = null
        secureStore.saveApiCredentials(apiId, apiHash.trim())
        if (_authStep.value == TelegramAuthStep.NEED_API_CREDENTIALS ||
            _authStep.value == TelegramAuthStep.INITIALIZING
        ) {
            sendTdlibParameters(apiId, apiHash.trim())
        }
    }

    private fun describeAuthCodeType(type: TdApi.AuthenticationCodeType): String = when (type) {
        is TdApi.AuthenticationCodeTypeTelegramMessage -> "Telegram app"
        is TdApi.AuthenticationCodeTypeSms -> "SMS"
        is TdApi.AuthenticationCodeTypeCall -> "Phone call"
        is TdApi.AuthenticationCodeTypeFlashCall -> "Flash call"
        is TdApi.AuthenticationCodeTypeMissedCall -> "Missed call"
        is TdApi.AuthenticationCodeTypeFragment -> "Fragment"
        else -> "Telegram"
    }

    private fun extractAuthCodeLength(type: TdApi.AuthenticationCodeType): Int = when (type) {
        is TdApi.AuthenticationCodeTypeTelegramMessage -> type.length
        is TdApi.AuthenticationCodeTypeSms -> type.length
        is TdApi.AuthenticationCodeTypeCall -> type.length
        is TdApi.AuthenticationCodeTypeMissedCall -> type.length
        is TdApi.AuthenticationCodeTypeFragment -> type.length
        else -> 5
    }

    fun submitPhoneNumber(phoneNumber: String) {
        val cleaned = phoneNumber.trim()
        if (cleaned.length < 6) {
            _authError.value = "Enter your phone number in international format (e.g. +919876543210)."
            return
        }
        _authError.value = null
        _authDetails.update { it.copy(phoneNumber = cleaned, isSubmitting = true) }
        gateway.send(TdApi.SetAuthenticationPhoneNumber(cleaned, null)) { result ->
            if (result is TdApi.Error) {
                _authError.value = result.message
                _authDetails.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun requestQrLogin() {
        _authError.value = null
        _authDetails.update { it.copy(isSubmitting = true) }
        val otherUserIds = TelegramDriveGraph.accountsFlow(context).value
            .filter { it.id != accountId && it.isAuthorized && it.userId > 0L }
            .map { it.userId }
            .toLongArray()
        gateway.send(TdApi.RequestQrCodeAuthentication(otherUserIds)) { result ->
            if (result is TdApi.Error) {
                _authError.value = result.message
                _authDetails.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun switchToPhoneLogin() {
        _authError.value = null
        _authDetails.update { it.copy(isSubmitting = false, qrLink = "") }
        _authStep.value = TelegramAuthStep.NEED_PHONE_NUMBER
    }

    fun editPhoneNumber() {
        _authError.value = null
        _authDetails.update { it.copy(isSubmitting = false) }
        _authStep.value = TelegramAuthStep.NEED_PHONE_NUMBER
    }

    fun resendAuthCode() {
        _authError.value = null
        _authDetails.update { it.copy(isSubmitting = true) }
        gateway.send(TdApi.ResendAuthenticationCode()) { result ->
            if (result is TdApi.Error) {
                _authError.value = result.message
            }
            _authDetails.update { it.copy(isSubmitting = false) }
        }
    }

    fun submitEmailAddress(email: String) {
        val cleaned = email.trim()
        if (cleaned.isEmpty() || !cleaned.contains("@")) {
            _authError.value = "Enter a valid email address."
            return
        }
        _authError.value = null
        _authDetails.update { it.copy(isSubmitting = true) }
        gateway.send(TdApi.SetAuthenticationEmailAddress(cleaned)) { result ->
            if (result is TdApi.Error) {
                _authError.value = result.message
                _authDetails.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun submitEmailCode(code: String) {
        val cleaned = code.trim()
        if (cleaned.isEmpty()) {
            _authError.value = "Enter the email verification code."
            return
        }
        _authError.value = null
        _authDetails.update { it.copy(isSubmitting = true) }
        gateway.send(TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(cleaned))) { result ->
            if (result is TdApi.Error) {
                _authError.value = result.message
                _authDetails.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun resendEmailCode() {
        _authError.value = null
        gateway.send(TdApi.ResendEmailAddressVerificationCode()) { result ->
            if (result is TdApi.Error) _authError.value = result.message
        }
    }

    fun submitAuthCode(code: String) {
        val cleaned = code.trim()
        if (cleaned.isEmpty()) {
            _authError.value = "Enter the verification code sent to Telegram."
            return
        }
        _authError.value = null
        _authDetails.update { it.copy(isSubmitting = true) }
        gateway.send(TdApi.CheckAuthenticationCode(cleaned)) { result ->
            if (result is TdApi.Error) {
                _authError.value = result.message
                _authDetails.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun submitTwoFactorPassword(password: String) {
        _authError.value = null
        _authDetails.update { it.copy(isSubmitting = true) }
        gateway.send(TdApi.CheckAuthenticationPassword(password)) { result ->
            if (result is TdApi.Error) {
                _authError.value = result.message
                _authDetails.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun requestPasswordRecovery(onResult: (Boolean, String?) -> Unit) {
        _authError.value = null
        gateway.send(TdApi.RequestAuthenticationPasswordRecovery()) { result ->
            if (result is TdApi.Error) {
                _authError.value = result.message
                onResult(false, result.message)
            } else {
                val pattern = _authDetails.value.recoveryEmailPattern.ifBlank { "your recovery email" }
                onResult(true, "Recovery code sent to $pattern.")
            }
        }
    }

    fun recoverTwoFactorPassword(recoveryCode: String, newPassword: String, newHint: String) {
        _authError.value = null
        _authDetails.update { it.copy(isSubmitting = true) }
        gateway.send(
            TdApi.RecoverAuthenticationPassword(recoveryCode.trim(), newPassword, newHint.trim())
        ) { result ->
            if (result is TdApi.Error) {
                _authError.value = result.message
                _authDetails.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun submitRegistration(firstName: String, lastName: String) {
        val fn = firstName.trim()
        if (fn.isEmpty()) {
            _authError.value = "Enter your first name."
            return
        }
        _authError.value = null
        _authDetails.update { it.copy(isSubmitting = true) }
        gateway.send(TdApi.RegisterUser(fn, lastName.trim(), false)) { result ->
            if (result is TdApi.Error) {
                _authError.value = result.message
                _authDetails.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun openCustomApiCredentials() {
        _authError.value = null
        _authStep.value = TelegramAuthStep.NEED_API_CREDENTIALS
    }

    fun clearApiCredentials() {
        _authError.value = null
        secureStore.clearApiCredentials()
        sessionVault.lock()
        runCatching {
            TelegramDriveFileUtils.clearScopedTempCache(context, clearPreview = true, clearStagingAndParts = true, accountId = accountId)
        }
        _authStep.value = TelegramAuthStep.NEED_API_CREDENTIALS
        gateway.send(TdApi.LogOut())
    }

    private fun refreshAccountProfileMetadata() {
        if (!gateway.isAvailable) return
        gateway.send(TdApi.GetMe()) { result ->
            if (result is TdApi.User) {
                val displayName = listOf(result.firstName, result.lastName)
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                val username = result.usernames?.activeUsernames?.firstOrNull()
                val phone = result.phoneNumber.takeIf { it.isNotBlank() }?.let {
                    if (it.startsWith("+")) it else "+$it"
                }
                val photoFile = result.profilePhoto?.small
                val existingPhotoPath = photoFile?.local?.path
                    ?.takeIf { photoFile.local?.isDownloadingCompleted == true && it.isNotBlank() && File(it).exists() }
                TelegramDriveGraph.updateAccountProfile(
                    context = context,
                    accountId = accountId,
                    userId = result.id,
                    displayName = displayName,
                    username = username,
                    phoneNumber = phone,
                    isAuthorized = true,
                    profilePhotoPath = existingPhotoPath
                )
                if (existingPhotoPath == null && photoFile != null && photoFile.id != 0) {
                    gateway.send(TdApi.DownloadFile(photoFile.id, 16, 0L, 0L, true)) { dlRes ->
                        val downloadedPath = (dlRes as? TdApi.File)?.local?.path
                            ?.takeIf { it.isNotBlank() && File(it).exists() }
                        if (downloadedPath != null) {
                            TelegramDriveGraph.updateAccountProfile(
                                context = context,
                                accountId = accountId,
                                userId = result.id,
                                displayName = displayName,
                                username = username,
                                phoneNumber = phone,
                                isAuthorized = true,
                                profilePhotoPath = downloadedPath
                            )
                        }
                    }
                }
            }
        }
    }

    fun logout() {
        _authError.value = null
        sessionVault.lock()
        savedMessagesChatId = 0L
        _savedMessagesChatIdFlow.value = 0L
        runCatching {
            TelegramDriveFileUtils.clearScopedTempCache(
                context,
                clearPreview = true,
                clearStagingAndParts = true,
                accountId = accountId
            )
        }
        gateway.send(TdApi.LogOut()) { _ ->
            TelegramDriveGraph.removeAccount(context, accountId)
        }
    }

    // ==================== Catalog Queries ====================

    /**
     * Pure O(1) RAM-only snapshot (NEVER hits SQLite on the UI thread) so tapping tiles/folders
     * transitions immediately without blocking the main thread. Returns null on cold miss until
     * [observeItems] emits its first Dispatchers.IO result.
     */
    fun getCachedItemsSnapshot(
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

    fun observeItems(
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

    fun getCachedAllFilesSnapshot(): List<TelegramDriveItem.File>? = cachedAllFiles

    fun getCachedAllFoldersSnapshot(): List<TelegramDriveItem.Folder>? = cachedAllFolders

    fun getCachedStarredItemsSnapshot(): List<TelegramDriveItem>? = cachedStarredItems

    fun getHomeSummarySnapshot(): TelegramHomeSummary = cachedHomeSummary ?: TelegramHomeSummary()

    fun observeHomeSummary(): Flow<TelegramHomeSummary> =
        database.observeHomeSummary().conflate().map { summary ->
            cachedHomeSummary = summary
            summary
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeRecentOpenedFiles(limit: Int = 15): Flow<List<TelegramRecentFile>> =
        database.observeRecentOpenedFiles(limit).conflate().distinctUntilChanged().flowOn(Dispatchers.IO)

    fun recordFileOpened(file: TelegramDriveItem.File) {
        scope.launch {
            database.recordFileOpened(file)
        }
    }

    fun savePlaybackPosition(fileId: Long, parentChatId: Long, positionMs: Long, durationMs: Long = 0L) {
        scope.launch {
            database.updatePlaybackPosition(fileId, parentChatId, positionMs, durationMs)
        }
    }

    fun savePdfPage(fileId: Long, parentChatId: Long, page: Int, totalPages: Int = 0) {
        scope.launch {
            database.updatePdfPage(fileId, parentChatId, page, totalPages)
        }
    }

    fun getResumeState(fileId: Long, parentChatId: Long): TelegramRecentFile? =
        database.getResumeState(fileId, parentChatId)

    fun getFileById(fileId: Long, parentChatId: Long): TelegramDriveItem.File? =
        database.getItemById(fileId, parentChatId)?.toDomain() as? TelegramDriveItem.File

    fun getFolderStatsSnapshot(): Map<String, TelegramFolderStats> = cachedFolderStats ?: emptyMap()

    fun observeAllFiles(): Flow<List<TelegramDriveItem.File>> =
        database.observeAllFiles().conflate().map { list ->
            val mapped = list.mapNotNull { it.toDomain() as? TelegramDriveItem.File }
            cachedAllFiles = mapped
            mapped
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeAllFolders(): Flow<List<TelegramDriveItem.Folder>> =
        database.observeAllFolders().conflate().map { list ->
            val mapped = list.mapNotNull { it.toDomain() as? TelegramDriveItem.Folder }
            cachedAllFolders = mapped
            mapped
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeStarredItems(): Flow<List<TelegramDriveItem>> =
        database.observeStarredItems().conflate().map { list ->
            val mapped = list.map { it.toDomain() }
            cachedStarredItems = mapped
            mapped
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeCloudFileTypeStats(): Flow<List<CloudFileTypeStat>> =
        database.observeCloudFileTypeStats().conflate()

    fun observeTotalCloudStorageUsed(): Flow<Long> = database.observeAllFiles().conflate().map { files ->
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

    fun observeFolderStats(): Flow<Map<String, TelegramFolderStats>> =
        database.observeFolderStats().conflate().map { stats ->
            cachedFolderStats = stats
            stats
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeRecentFiles(limit: Int = 60): Flow<List<TelegramDriveItem.File>> =
        database.observeRecentFiles(limit).map { list ->
            list.mapNotNull { it.toDomain() as? TelegramDriveItem.File }
        }

    fun observeCloudDuplicates(): Flow<List<TelegramDuplicateGroup>> =
        observeAllFiles().map { files -> TelegramDriveFileUtils.findCloudDuplicates(files) }

    fun observeLargeCloudFiles(minBytes: Long = 25L * 1024L * 1024L): Flow<List<TelegramDriveItem.File>> =
        observeAllFiles().map { files ->
            files.filter { it.size >= minBytes }.sortedByDescending { it.size }
        }

    fun observeBackedUpFileCount(): Flow<Int> = database.observeBackedUpFileCount()

    // ==================== Sync & Manifest ====================

    fun fetchFiles(chatId: Long? = null, forceFullSync: Boolean = false) {
        if (!gateway.isAvailable) return
        _isSyncing.value = true
        val targetChatId = chatId ?: savedMessagesChatId
        if (targetChatId == 0L) {
            gateway.send(TdApi.GetMe()) { result ->
                if (result is TdApi.User) {
                    savedMessagesChatId = result.id
                    secureStore.saveLong(KEY_SAVED_MESSAGES_CHAT_ID, result.id)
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

    fun fetchCloudManifest(onComplete: () -> Unit = {}) {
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
            query = MANIFEST_PREFIX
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

    private fun processManifestMessages(messages: List<TdApi.Message>) {
        val candidates = messages.filter { msg ->
            val text = (msg.content as? TdApi.MessageText)?.text?.text ?: return@filter false
            text.contains(MANIFEST_PREFIX) ||
                text.contains(MANIFEST_BACKUP_PREFIX) ||
                text.contains("\"virtualFolders\"")
        }
        if (candidates.isEmpty()) return

        val primaryId = candidates
            .filter { msg ->
                val text = (msg.content as? TdApi.MessageText)?.text?.text.orEmpty()
                text.contains(MANIFEST_PREFIX) && !text.contains(MANIFEST_BACKUP_PREFIX)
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
                    Log.w(TAG, "Skipped malformed manifest message ${msg.id}: ${it.message}")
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

    private fun saveCloudManifest() {
        if (savedMessagesChatId == 0L) return
        val snapshot = synchronized(manifestLock) { currentManifest }
        val text = "$MANIFEST_PREFIX\n\n${TelegramManifestCodec.encodeManifest(snapshot)}"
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

    fun exportManifestToJson(): String =
        TelegramManifestCodec.encodeManifest(synchronized(manifestLock) { currentManifest })

    fun importManifestFromJson(jsonStr: String): Boolean {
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

    fun fetchCloudBackups(onResult: (List<CloudBackup>) -> Unit) {
        if (savedMessagesChatId == 0L) {
            onResult(emptyList())
            return
        }
        val req = TdApi.SearchChatMessages().apply {
            chatId = savedMessagesChatId
            query = MANIFEST_BACKUP_PREFIX
            limit = 50
        }
        gateway.send(req) { result ->
            if (result is TdApi.Messages) {
                val backups = result.messages.mapNotNull { msg ->
                    val text = (msg.content as? TdApi.MessageText)?.text?.text ?: return@mapNotNull null
                    if (!text.startsWith(MANIFEST_BACKUP_PREFIX)) return@mapNotNull null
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

    fun createManualCloudBackup(onComplete: (Boolean) -> Unit = {}) {
        if (savedMessagesChatId == 0L) {
            onComplete(false)
            return
        }
        val snapshot = synchronized(manifestLock) { currentManifest }
        val text = "$MANIFEST_BACKUP_PREFIX${System.currentTimeMillis()}\n\n${TelegramManifestCodec.encodeManifest(snapshot)}"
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

    fun restoreManifestFromMessage(messageId: Long, onResult: (Boolean) -> Unit) {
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

    private fun syncVirtualFoldersToDb() {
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

    private fun syncFolders(onComplete: () -> Unit = {}) {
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

    private val pendingFoldersLock = Any()
    private val pendingDiscoveredFolders = LinkedHashMap<Long, TelegramDriveEntity>()
    private val folderFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun enqueueDiscoveredFolder(entity: TelegramDriveEntity) {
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

    private fun processDiscoveredFolder(chat: TdApi.Chat) {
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

    fun refreshTelegramChats() {
        fetchLinkableChats { /* _telegramChats updated inside fetchLinkableChats */ }
    }

    fun fetchLinkableChats(onResult: (List<TelegramLinkableChat>) -> Unit) {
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

    fun hideChat(chatId: Long) {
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

    fun unhideChat(chatId: Long) {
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

    fun togglePinChat(chatId: Long) {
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

    fun linkChatAsFolder(chatId: Long) {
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

    fun unlinkChatFolder(chatId: Long) {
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

    fun setFolderColor(folder: TelegramDriveItem.Folder, colorKey: String?) {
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

    fun ensureVirtualFolderPath(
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

    fun ensureVaultFolder(): TelegramDriveItem.Folder {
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

    fun lockVault() {
        sessionVault.lock()
    }

    fun getChatSyncMode(chatId: Long): TelegramChatSyncMode {
        val raw = secureStore.getString("tg_chat_sync_mode_$chatId", TelegramChatSyncMode.ALL.key)
        return TelegramChatSyncMode.fromKey(raw)
    }

    fun setChatSyncMode(chatId: Long, mode: TelegramChatSyncMode) {
        secureStore.saveString("tg_chat_sync_mode_$chatId", mode.key)
    }

    private fun isOnUnmeteredWifi(): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return@runCatching false
        val network = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    private val lastPinnedWarmupMs = AtomicLong(0L)

    /**
     * Low-priority Wi-Fi delta warmup for pinned chats so Home Category tiles & global search
     * stay fresh even before opening each pinned chat manually.
     */
    fun triggerPinnedChatsBackgroundWarmup() {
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

    private fun loadAllDriveItems(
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

    private fun fetchHistoryRecursively(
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

    private fun mapMessageToEntity(chatId: Long, message: TdApi.Message): TelegramDriveEntity? {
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

    private fun handleDistributedMetadataMessage(messageId: Long, text: String) {
        val idx = text.indexOf('{')
        if (idx == -1) return
        val jsonStr = text.substring(idx)

        if (text.startsWith(VFOLDER_META_PREFIX)) {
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
        } else if (text.startsWith(FILE_META_PREFIX)) {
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

    private fun resolveAndEnsureVirtualFolder(messageId: Long, caption: String): String {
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

    // ==================== Folder & File Operations ====================

    fun createChannelFolder(name: String, onMessage: (String) -> Unit = {}) {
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

    fun createSecureChannelFolder(name: String, onMessage: (String) -> Unit = {}) {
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

    fun createVirtualFolder(name: String, parentId: String = "0", isSecure: Boolean = false) {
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
            val text = "$VFOLDER_META_PREFIX\n\n${TelegramManifestCodec.encodeVirtualFolder(folder)}"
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

    fun uploadFile(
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

    suspend fun uploadFileAndAwait(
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

    fun uploadLocalFolder(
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

    fun compressAndUploadAsZip(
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

    fun copyItemsToFolder(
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

    private fun uploadSinglePart(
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

    private fun sendFileMetadata(messageId: Long, fileName: String, virtualFolderId: String?, isEncrypted: Boolean) {
        val meta = FileMetadata(messageId, fileName, virtualFolderId, isEncrypted)
        val text = "$FILE_META_PREFIX\n\n${TelegramManifestCodec.encodeFileMetadata(meta)}"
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

    private fun sendSplitMasterMetadata(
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
        val text = "$FILE_META_PREFIX\n\n${TelegramManifestCodec.encodeSplitMaster(master)}"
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
    fun registerLazyStreamUrl(file: TelegramDriveItem.File): String? {
        if (file.isEncrypted || file.isSplit) return null
        val effectiveMime = file.mimeType.ifBlank { TelegramDriveFileUtils.getMimeType(file.name) }
        val verifiedPath = _liveThumbnailPaths.value[file.telegramFileId]?.takeIf { it.isNotEmpty() }
        val localFile = verifiedPath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
            ?: file.localPath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { f ->
                f.exists() && f.length() > 0L && (file.size <= 0L || f.length() >= (file.size * 90L) / 100L)
            }
        if (localFile != null) {
            return streamServer.registerLocalFile(localFile, effectiveMime, file.name)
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

    fun prepareStreamUrl(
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

    fun togglePinnedOffline(file: TelegramDriveItem.File, onMessage: (String) -> Unit = {}) {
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
    fun toggleFolderPinnedOffline(folder: TelegramDriveItem.Folder, onMessage: (String) -> Unit = {}) {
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
    fun autoOrganizeSavedMessagesSync(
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

    fun autoOrganizeSavedMessages(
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
    fun copyFilesToRclone(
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

    private suspend fun ensureDecryptedLocalFile(file: TelegramDriveItem.File): File? {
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

    fun saveSmartFilter(filter: TelegramSmartFilter) {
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

    fun deleteSmartFilter(filterId: String) {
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

    fun updateFolderCoverAndNote(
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

    fun addFileShortcuts(files: List<TelegramDriveItem.File>, targetVirtualFolderId: String): Int {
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

    fun removeFileShortcut(file: TelegramDriveItem.File, virtualFolderId: String) {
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

    fun batchEditCaptionsAndTags(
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

    fun batchRenameFiles(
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

    fun moveFilesToTrash(files: List<TelegramDriveItem.File>): Int {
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

    fun restoreFilesFromTrash(files: List<TelegramDriveItem.File>): Int {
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

    fun observeTrashItems(): Flow<List<TelegramDriveItem.File>> =
        database.observeTrashItems()
            .conflate()
            .map { list -> list.mapNotNull { it.toDomain() as? TelegramDriveItem.File } }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    fun emptyTrash(onComplete: (Int) -> Unit = {}) {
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

    fun cleanupDuplicates(
        groups: List<TelegramDuplicateGroup>,
        mode: TelegramDuplicateKeepMode
    ): Int {
        val redundant = TelegramDrivePowerTools.selectDuplicatesToTrash(groups, mode)
        return moveFilesToTrash(redundant)
    }

    fun uploadFromUrl(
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

    fun createTextNote(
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

    fun zipCloudFilesAndUpload(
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

    fun peekCloudZip(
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

    fun extractSingleZipEntryFromCloud(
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

    fun pullFilesFromRclone(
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

    fun copyFilesToAnotherAccount(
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

    fun forwardFilesToChat(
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

    fun startLanShareForFile(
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

    fun stopLanShare() {
        _activeLanShare.value?.let { TelegramLanShareManager.revokeToken(it.token) }
        _activeLanShare.value = null
    }

    fun inspectCloudFileDetails(
        file: TelegramDriveItem.File,
        downloadIfMissing: Boolean = false,
        onComplete: (TelegramFileDetailedInfo) -> Unit
    ) {
        scope.launch {
            val local = if (downloadIfMissing) {
                ensureDecryptedLocalFile(file)
            } else {
                _liveThumbnailPaths.value[file.telegramFileId]
                    ?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                    ?: file.localPath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
            }
            val info = TelegramDrivePowerTools.inspectFileDetails(file, local)
            withContext(Dispatchers.Main) { onComplete(info) }
        }
    }

    fun convertCloudFile(
        file: TelegramDriveItem.File,
        targetFormat: ConvertFormat,
        uploadBackToFolder: Boolean = true,
        onProgress: (String) -> Unit = {},
        onComplete: (Result<List<File>>) -> Unit = {}
    ) {
        scope.launch {
            val res = runCatching {
                onProgress("Downloading ${file.name}…")
                val local = ensureDecryptedLocalFile(file) ?: throw IllegalStateException("Could not download file")
                onProgress("Converting to ${targetFormat.label}…")
                val outDir = if (uploadBackToFolder) {
                    TelegramDriveFileUtils.scopedStagingDir(context)
                } else {
                    File(
                        android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                        "Emre/Converted"
                    ).apply { mkdirs() }
                }
                val conv = FileConverterEngine.convertSingleFile(
                    source = local,
                    options = ConversionOptions(
                        targetFormat = targetFormat,
                        outputMode = ConvertOutputMode.CUSTOM_FOLDER,
                        customOutputDir = outDir.absolutePath
                    )
                )
                require(conv.success && conv.outputPaths.isNotEmpty()) { conv.message.ifBlank { "Conversion failed" } }
                val outFiles = conv.outputPaths.map(::File).filter { it.exists() }
                if (uploadBackToFolder) {
                    outFiles.forEach { outFile ->
                        onProgress("Uploading ${outFile.name}…")
                        uploadFile(
                            filePath = outFile.absolutePath,
                            originalFileName = outFile.name,
                            chatId = file.parentChatId.takeIf { it != 0L },
                            virtualFolderId = file.virtualParentId,
                            deleteSourceAfter = true
                        )
                    }
                }
                outFiles
            }
            withContext(Dispatchers.Main) { onComplete(res) }
        }
    }

    fun extractOcrFromCloudFile(
        file: TelegramDriveItem.File,
        uploadTxtBack: Boolean = true,
        onProgress: (String) -> Unit = {},
        onComplete: (Result<String>) -> Unit = {}
    ) {
        scope.launch {
            val res = runCatching {
                onProgress("Downloading ${file.name}…")
                val local = ensureDecryptedLocalFile(file) ?: throw IllegalStateException("Could not download file")
                val ext = TelegramDriveFileUtils.extractExtension(file.name)
                val extractedText = if (ext == "pdf" || file.mimeType.equals("application/pdf", true)) {
                    onProgress("Extracting PDF text & OCR…")
                    val ocrRes = PdfOcrExtractor.extractPdfTextWithOcrFallback(
                        context = context,
                        pdfFile = local,
                        onPageProgress = { cur, tot -> onProgress("OCR page $cur/$tot…") }
                    )
                    ocrRes.text.trim()
                } else {
                    throw IllegalArgumentException("OCR extraction supports PDF documents")
                }
                require(extractedText.isNotBlank()) { "No readable text found in document" }
                if (uploadTxtBack) {
                    val txtName = PdfOcrExtractor.suggestedTxtFileName(file.name)
                    val staged = File(TelegramDriveFileUtils.scopedStagingDir(context), "ocr_${System.nanoTime()}_$txtName")
                    staged.writeText(extractedText, Charsets.UTF_8)
                    uploadFile(
                        filePath = staged.absolutePath,
                        originalFileName = txtName,
                        chatId = file.parentChatId.takeIf { it != 0L },
                        virtualFolderId = file.virtualParentId,
                        deleteSourceAfter = true
                    )
                }
                extractedText
            }
            withContext(Dispatchers.Main) { onComplete(res) }
        }
    }

    fun saveWatchedFolderRule(rule: TelegramWatchedFolderRule) {
        val next = _watchedFolderRules.value.filterNot { it.id == rule.id } + rule
        _watchedFolderRules.value = next
        TelegramWatchedFoldersStore.save(secureStore, next)
    }

    fun deleteWatchedFolderRule(ruleId: String) {
        val next = _watchedFolderRules.value.filterNot { it.id == ruleId }
        _watchedFolderRules.value = next
        TelegramWatchedFoldersStore.save(secureStore, next)
    }

    fun syncWatchedFolderRule(
        ruleId: String,
        onProgress: (String) -> Unit = {},
        onComplete: (Int, Int) -> Unit = { _, _ -> }
    ) {
        syncWatchedFolderRuleTwoWay(
            ruleId = ruleId,
            onProgress = onProgress,
            onComplete = { res -> onComplete(res.uploaded + res.downloaded, res.skipped) }
        )
    }

    fun syncWatchedFolderRuleTwoWay(
        ruleId: String,
        onProgress: (String) -> Unit = {},
        onComplete: (TelegramTwoWaySyncResult) -> Unit = {}
    ) {
        val rule = _watchedFolderRules.value.firstOrNull { it.id == ruleId }
        if (rule == null) {
            onComplete(TelegramTwoWaySyncResult(0, 0, 0))
            return
        }
        scope.launch {
            val dir = File(rule.localPath)
            if (!dir.exists() || !dir.isDirectory) {
                withContext(Dispatchers.Main) { onComplete(TelegramTwoWaySyncResult(0, 0, 0)) }
                return@launch
            }
            val effectiveChatId = rule.targetChatId.takeIf { it != 0L } ?: savedMessagesChatId
            val files = dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") && it.length() > 0L }.orEmpty()
            var uploaded = 0
            var downloaded = 0
            var skipped = 0
            val localNamesLower = mutableSetOf<String>()

            files.forEachIndexed { idx, local ->
                localNamesLower.add(local.name.lowercase(Locale.US))
                onProgress("Upload ${idx + 1}/${files.size}: ${local.name}")
                val hash = TelegramDriveFileUtils.computeQuickFileHash(local)
                if (hash != null && database.isFileBackedUpSync(hash)) {
                    skipped++
                } else {
                    uploadFile(
                        filePath = local.absolutePath,
                        originalFileName = local.name,
                        chatId = rule.targetChatId.takeIf { it != 0L },
                        virtualFolderId = rule.targetVirtualFolderId,
                        encryptOnUpload = rule.encryptOnUpload
                    )
                    if (hash != null) {
                        database.markFileBackedUp(hash, local.absolutePath, local.name, local.length(), effectiveChatId)
                    }
                    uploaded++
                }
            }

            // Two-Way pull pass: bring down cloud files from the paired Telegram folder missing locally.
            if (rule.syncDirection == TelegramSyncDirection.TWO_WAY && effectiveChatId != 0L) {
                val targetVf = rule.targetVirtualFolderId.ifBlank { "0" }
                val cloudEntities = database.getFilesInChatSync(effectiveChatId).filter { entity ->
                    !entity.isFolder &&
                        (targetVf == "0" || (entity.virtualParentId?.ifBlank { "0" } ?: "0") == targetVf)
                }
                cloudEntities.forEachIndexed { idx, entity ->
                    val safeName = entity.name.replace(Regex("[/\\]"), "_").ifBlank { "file_${entity.id}" }
                    if (safeName.lowercase(Locale.US) in localNamesLower) {
                        skipped++
                    } else {
                        onProgress("Pull ${idx + 1}/${cloudEntities.size}: $safeName")
                        val domainFile = entity.toDomain() as? TelegramDriveItem.File ?: return@forEachIndexed
                        val cachedLocal = domainFile.localPath?.takeIf { it.isNotBlank() }?.let { File(it) }
                        if (cachedLocal != null && cachedLocal.exists() && cachedLocal.length() > 0L) {
                            val destFile = File(dir, safeName)
                            val copied = runCatching {
                                cachedLocal.copyTo(destFile, overwrite = false)
                                true
                            }.getOrDefault(false)
                            if (copied) {
                                TelegramDriveFileUtils.computeQuickFileHash(destFile)?.let { h ->
                                    database.markFileBackedUp(h, destFile.absolutePath, destFile.name, destFile.length(), effectiveChatId)
                                }
                                downloaded++
                            }
                        } else {
                            downloadFileToDirectory(
                                file = domainFile,
                                destDir = dir,
                                deleteCloudAfter = false,
                                onResult = { _ -> }
                            )
                            downloaded++
                        }
                    }
                }
            }

            saveWatchedFolderRule(
                rule.copy(
                    lastSyncedAt = System.currentTimeMillis(),
                    lastPulledCount = downloaded
                )
            )
            withContext(Dispatchers.Main) {
                onComplete(TelegramTwoWaySyncResult(uploaded = uploaded, downloaded = downloaded, skipped = skipped))
            }
        }
    }

    // -------------------------------------------------------------------------
    // File Version History
    // -------------------------------------------------------------------------

    fun recordPreviousVersion(existing: TelegramDriveEntity, sha256: String? = null) {
        if (existing.isFolder || existing.id == 0L) return
        val key = TelegramDriveAdvancedHelpers.versionHistoryKey(
            chatId = existing.parentChatId,
            virtualFolderId = existing.virtualParentId,
            fileName = existing.name
        )
        synchronized(manifestLock) {
            val nextMap = currentManifest.fileVersions.toMutableMap()
            val list = nextMap[key].orEmpty().toMutableList()
            if (list.any { it.messageId == existing.id }) return
            val nextVersionNum = (list.maxOfOrNull { it.versionNumber } ?: 0) + 1
            list.add(
                0,
                TelegramFileVersionEntry(
                    messageId = existing.id,
                    chatId = existing.parentChatId,
                    fileName = existing.name,
                    sizeBytes = existing.size,
                    uploadedAt = existing.createdAt,
                    sha256 = sha256,
                    versionNumber = nextVersionNum
                )
            )
            nextMap[key] = list.take(25)
            currentManifest = currentManifest.copy(
                fileVersions = nextMap,
                updatedAt = System.currentTimeMillis() / 1000L
            )
        }
        saveCloudManifest()
    }

    fun getFileVersions(file: TelegramDriveItem.File): List<TelegramFileVersionEntry> {
        val key = TelegramDriveAdvancedHelpers.versionHistoryKey(
            chatId = file.parentChatId,
            virtualFolderId = file.virtualParentId,
            fileName = file.name
        )
        return synchronized(manifestLock) {
            currentManifest.fileVersions[key].orEmpty().sortedByDescending { it.versionNumber }
        }
    }

    fun restoreFileVersion(
        file: TelegramDriveItem.File,
        entry: TelegramFileVersionEntry,
        onResult: (Boolean) -> Unit = {}
    ) {
        val key = TelegramDriveAdvancedHelpers.versionHistoryKey(
            chatId = file.parentChatId,
            virtualFolderId = file.virtualParentId,
            fileName = file.name
        )
        val targetVf = file.virtualParentId?.takeIf { it.isNotBlank() } ?: "0"
        synchronized(manifestLock) {
            val nextMap = currentManifest.fileVersions.toMutableMap()
            val list = nextMap[key].orEmpty().filterNot { it.messageId == entry.messageId }.toMutableList()
            val nextVer = (list.maxOfOrNull { it.versionNumber } ?: entry.versionNumber) + 1
            list.add(
                0,
                TelegramFileVersionEntry(
                    messageId = file.id,
                    chatId = file.parentChatId,
                    fileName = file.name,
                    sizeBytes = file.size,
                    uploadedAt = file.createdAt,
                    versionNumber = nextVer
                )
            )
            nextMap[key] = list.take(25)

            val nextMappings = currentManifest.fileMappings.toMutableMap()
            if (targetVf != "0") {
                nextMappings[entry.messageId.toString()] = targetVf
            }
            currentManifest = currentManifest.copy(
                fileVersions = nextMap,
                fileMappings = nextMappings,
                updatedAt = System.currentTimeMillis() / 1000L
            )
        }
        saveCloudManifest()
        database.notifyItemsChanged()
        onResult(true)
    }

    fun deleteFileVersion(file: TelegramDriveItem.File, versionMessageId: Long) {
        val key = TelegramDriveAdvancedHelpers.versionHistoryKey(
            chatId = file.parentChatId,
            virtualFolderId = file.virtualParentId,
            fileName = file.name
        )
        synchronized(manifestLock) {
            val nextMap = currentManifest.fileVersions.toMutableMap()
            val updated = nextMap[key].orEmpty().filterNot { it.messageId == versionMessageId }
            if (updated.isEmpty()) nextMap.remove(key) else nextMap[key] = updated
            currentManifest = currentManifest.copy(
                fileVersions = nextMap,
                updatedAt = System.currentTimeMillis() / 1000L
            )
        }
        saveCloudManifest()
    }

    // -------------------------------------------------------------------------
    // Smart Virtual Folders Evaluation
    // -------------------------------------------------------------------------

    fun evaluateSmartFilter(filter: TelegramSmartFilter): List<TelegramDriveItem.File> {
        val nowSec = System.currentTimeMillis() / 1000L
        return database.getAllFilesSync()
            .asSequence()
            .filter { !it.isFolder }
            .mapNotNull { it.toDomain() as? TelegramDriveItem.File }
            .filter { TelegramDriveAdvancedHelpers.matchesSmartFilter(it, filter, nowSec) }
            .sortedByDescending { it.createdAt }
            .toList()
    }

    fun getSmartFilterCounts(): Map<String, Int> {
        val filters = _smartFilters.value
        if (filters.isEmpty()) return emptyMap()
        val nowSec = System.currentTimeMillis() / 1000L
        val allFiles = database.getAllFilesSync()
            .asSequence()
            .filter { !it.isFolder }
            .mapNotNull { it.toDomain() as? TelegramDriveItem.File }
            .toList()
        return filters.associate { sf ->
            sf.id to allFiles.count { TelegramDriveAdvancedHelpers.matchesSmartFilter(it, sf, nowSec) }
        }
    }

    // -------------------------------------------------------------------------
    // Multi-Account Unified View
    // -------------------------------------------------------------------------

    fun loadUnifiedAccountFiles(
        query: String = "",
        accountFilterId: String? = null,
        limit: Int = 250
    ): List<TelegramUnifiedAccountFile> {
        val accounts = TelegramDriveGraph.accountsFlow(context).value
            .filter { accountFilterId.isNullOrBlank() || it.id == accountFilterId }
        val q = query.trim().lowercase(Locale.US)
        val merged = mutableListOf<TelegramUnifiedAccountFile>()
        accounts.forEach { acc ->
            val accDb = runCatching { TelegramDriveGraph.getForAccount(context, acc.id).database }.getOrNull()
                ?: return@forEach
            val entities = runCatching { accDb.getAllFilesSync() }.getOrDefault(emptyList())
            entities.forEach { entity ->
                if (entity.isFolder) return@forEach
                if (q.isNotEmpty()) {
                    val hit = entity.name.lowercase(Locale.US).contains(q) ||
                        entity.caption.lowercase(Locale.US).contains(q) ||
                        entity.tags.lowercase(Locale.US).contains(q)
                    if (!hit) return@forEach
                }
                val domain = entity.toDomain() as? TelegramDriveItem.File ?: return@forEach
                merged.add(
                    TelegramUnifiedAccountFile(
                        accountId = acc.id,
                        accountLabel = acc.label,
                        file = domain
                    )
                )
            }
        }
        return merged.sortedByDescending { it.file.createdAt }.take(limit)
    }

    fun exportManifestSnapshotJson(): String {
        val snap = synchronized(manifestLock) { currentManifest }
        return TelegramDrivePowerTools.exportManifestSnapshotJson(snap)
    }

    fun importManifestSnapshotJson(json: String): Result<Int> {
        val parsed = TelegramDrivePowerTools.parseManifestSnapshotJson(json)
        return parsed.map { imported ->
            val count = synchronized(manifestLock) {
                currentManifest = TelegramManifestCodec.mergeManifests(currentManifest, imported)
                _smartFilters.value = currentManifest.smartFilters.values.sortedByDescending { it.createdAt }
                currentManifest.virtualFolders.size + currentManifest.smartFilters.size
            }
            syncVirtualFoldersToDb()
            scope.launch { saveCloudManifest() }
            count
        }
    }

    fun getChatStorageStats(): List<TelegramChatStorageStat> = database.getChatStorageStatsSync()

    fun downloadFile(
        file: TelegramDriveItem.File,
        onError: (String) -> Unit = {},
        onReady: (File) -> Unit = {}
    ) {
        if (file.isEncrypted && sessionVault.sessionPassword.value == null) {
            onError("Unlock Telegram Vault in Settings before downloading encrypted files.")
            return
        }
        startTransferService()

        if (file.isSplit && !file.splitGroupId.isNullOrEmpty()) {
            downloadSplitFile(file, onError, onReady)
            return
        }

        // If already cached locally (in DB or live in-memory map), return immediately
        val verifiedCompleted = _liveThumbnailPaths.value[file.telegramFileId]
            ?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
            ?: file.localPath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { f ->
                f.exists() && f.length() > 0L && (file.size <= 0L || f.length() >= (file.size * 90L) / 100L)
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
            Log.d(TAG, "Started immediate priority-32 download $transferKey for ${file.name}")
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

    private fun downloadSplitFile(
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

    private suspend fun sendSuspend(
        function: TdApi.Function<*>,
        timeoutMs: Long = 30_000L
    ): TdApi.Object? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            gateway.send(function) { result ->
                if (cont.isActive) cont.resume(result)
            }
        }
    }

    private suspend fun ensureTdFileDownloaded(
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

    private fun prepareLocalFileForUse(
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
    fun downloadFileToDirectory(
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

    fun saveFileToDownloads(file: TelegramDriveItem.File, onResult: (Result<String>) -> Unit) {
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

    fun toggleStarred(item: TelegramDriveItem) {
        scope.launch {
            database.updateStarred(item.id, item.parentChatId, !item.isStarred)
        }
    }

    fun renameItem(item: TelegramDriveItem, newName: String) {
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

    fun moveItems(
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

    fun moveFilesToVirtualFolder(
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

    fun moveDriveFiles(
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

    fun permanentlyDeleteItems(items: List<TelegramDriveItem>) {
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

    private fun deleteVirtualFolderRecursive(virtualId: String) {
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

    fun downloadFolderContents(folder: TelegramDriveItem.Folder) {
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

    private fun downloadVirtualFolderRecursive(virtualId: String) {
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

    fun getFolderInviteLink(chatId: Long, callback: (String?) -> Unit) {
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

    private fun createInviteLink(chatId: Long, callback: (String?) -> Unit) {
        gateway.send(TdApi.CreateChatInviteLink(chatId, "Emre Telegram Drive Share", 0, 0, false)) { res ->
            callback((res as? TdApi.ChatInviteLink)?.inviteLink)
        }
    }

    fun getChatAdministrators(chatId: Long, callback: (List<TelegramChatMemberInfo>) -> Unit) {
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

    fun shareFileToPhone(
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

    // ==================== Scoped Cache & Settings ====================

    fun setCacheSizeLimit(limitBytes: Long) {
        secureStore.saveLong(KEY_CACHE_SIZE_LIMIT, limitBytes)
        _cacheSizeLimit.value = limitBytes
        applyCacheSettings()
    }

    fun setCacheAgeLimit(limitSeconds: Int) {
        secureStore.saveInt(KEY_CACHE_AGE_LIMIT, limitSeconds)
        _cacheAgeLimit.value = limitSeconds
        applyCacheSettings()
    }

    fun setThumbnailAutoDownload(enabled: Boolean) {
        secureStore.saveBoolean(KEY_THUMBNAIL_AUTO_DOWNLOAD, enabled)
        _thumbnailAutoDownload.value = enabled
    }

    fun setBackupWifiOnly(enabled: Boolean) {
        secureStore.saveBoolean(KEY_BACKUP_WIFI_ONLY, enabled)
        _backupWifiOnly.value = enabled
        if (_autoBackupEnabled.value) {
            TelegramBackupScheduler.schedulePeriodicBackup(context, enabled = true, wifiOnly = enabled)
        }
    }

    fun setAutoBackupEnabled(enabled: Boolean) {
        secureStore.saveBoolean(KEY_AUTO_BACKUP_ENABLED, enabled)
        _autoBackupEnabled.value = enabled
        TelegramBackupScheduler.schedulePeriodicBackup(context, enabled = enabled, wifiOnly = _backupWifiOnly.value)
    }

    fun setBackupDestinationChatId(chatId: Long) {
        secureStore.saveLong(KEY_BACKUP_DESTINATION_CHAT_ID, chatId)
        _backupDestinationChatId.value = chatId
    }

    fun addBackupFolder(path: String) {
        val updated = (_backupFolders.value + path.trim()).filter { it.isNotEmpty() }.distinct()
        secureStore.saveStringList(TelegramSecureStore.KEY_BACKUP_FOLDERS, updated)
        _backupFolders.value = updated
    }

    fun removeBackupFolder(path: String) {
        val updated = _backupFolders.value.filterNot { it == path }
        secureStore.saveStringList(TelegramSecureStore.KEY_BACKUP_FOLDERS, updated)
        _backupFolders.value = updated
    }

    fun recordBackupCompleted(timestampMillis: Long = System.currentTimeMillis()) {
        secureStore.saveLong(TelegramSecureStore.KEY_LAST_BACKUP_TIME, timestampMillis)
        _lastBackupTime.value = timestampMillis
    }

    fun triggerManualBackup() {
        TelegramBackupScheduler.triggerOneTimeBackup(context, wifiOnly = _backupWifiOnly.value)
    }

    fun triggerFullPhoneBackup() {
        TelegramBackupScheduler.triggerFullPhoneBackup(context, wifiOnly = _backupWifiOnly.value)
    }

    fun setFreeUpSpaceAfterUpload(enabled: Boolean) {
        secureStore.saveBoolean(TelegramSecureStore.KEY_FREE_UP_SPACE_AFTER_UPLOAD, enabled)
        _freeUpSpaceAfterUpload.value = enabled
    }

    fun scanReclaimableLocalFiles(): List<TelegramBackedUpFile> {
        return database.getAllBackedUpFilesSync().filter { entry ->
            val file = File(entry.localPath)
            file.exists() && file.isFile && (entry.fileSize <= 0L || file.length() == entry.fileSize)
        }
    }

    fun freeUpLocalBackedUpFiles(entries: List<TelegramBackedUpFile>): Pair<Int, Long> {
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

    fun applyCacheSettings() {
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

    private fun activeTransferPaths(): Set<String> =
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

    fun enforceStorageBudget(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastStorageSweepMs.get() < STORAGE_SWEEP_INTERVAL_MS) return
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

    fun observeScopedCacheSize(): Flow<Long> = flow {
        while (true) {
            emit(calculateScopedStorageBytes())
            delay(30_000L)
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun getScopedCacheStats(onResult: (TelegramCacheStats) -> Unit) {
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

    fun clearScopedCache(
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

    private fun calculateScopedStorageBytes(): Long {
        return TelegramDriveFileUtils.calculateDirectorySize(TelegramDriveFileUtils.scopedTdlibDir(context, accountId)) +
            TelegramDriveFileUtils.calculateDirectorySize(TelegramDriveFileUtils.scopedCacheDir(context, accountId))
    }

    private fun mapScopedStatistics(stats: TdApi.StorageStatistics): TelegramCacheStats {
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

    // ==================== Helpers ====================

    fun isChatSecure(chatId: Long): Boolean =
        synchronized(manifestLock) { currentManifest.secureFolderChatIds.contains(chatId) }

    fun isVirtualFolderSecure(virtualId: String): Boolean =
        synchronized(manifestLock) { currentManifest.virtualFolders[virtualId]?.isSecure == true }

    fun getVirtualFolderName(virtualId: String): String? =
        synchronized(manifestLock) { currentManifest.virtualFolders[virtualId]?.name }

    fun getParentVirtualId(virtualId: String): String =
        synchronized(manifestLock) { currentManifest.virtualFolders[virtualId]?.parentId ?: "0" }

    fun getSavedMessagesChatId(): Long = savedMessagesChatId

    private fun startTransferService() {
        runCatching {
            val intent = Intent(context, TelegramTransferService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }.onFailure {
            Log.w(TAG, "Foreground transfer service could not start (background restriction): ${it.message}")
        }
    }

    private fun extractTdFile(content: TdApi.MessageContent): TdApi.File? = when (content) {
        is TdApi.MessageDocument -> content.document.document
        is TdApi.MessagePhoto -> content.photo.sizes.lastOrNull()?.photo
        is TdApi.MessageVideo -> content.video.video
        is TdApi.MessageAudio -> content.audio.audio
        is TdApi.MessageAnimation -> content.animation.animation
        is TdApi.MessageVoiceNote -> content.voiceNote.voice
        is TdApi.MessageVideoNote -> content.videoNote.video
        else -> null
    }

    private fun extractCaption(content: TdApi.MessageContent): String = when (content) {
        is TdApi.MessageDocument -> content.caption.text
        is TdApi.MessagePhoto -> content.caption.text
        is TdApi.MessageVideo -> content.caption.text
        is TdApi.MessageAudio -> content.caption.text
        is TdApi.MessageAnimation -> content.caption.text
        else -> ""
    }

    companion object {
        private const val TAG = "TelegramDriveRepo"
        private const val MAX_INFLIGHT_THUMBNAILS = 24
        private const val STORAGE_SWEEP_INTERVAL_MS = 5L * 60L * 1000L
        const val MANIFEST_PREFIX = "#TELEDRIVE_MANIFEST"
        const val MANIFEST_BACKUP_PREFIX = "#TELEDRIVE_MANIFEST_BACKUP_"
        const val VFOLDER_META_PREFIX = "#TELEDRIVE_VFOLDER_DATA"
        const val FILE_META_PREFIX = "#TELEDRIVE_FILE_DATA"

        private const val KEY_CACHE_SIZE_LIMIT = "cache_size_limit"
        private const val KEY_CACHE_AGE_LIMIT = "cache_age_limit"
        private const val KEY_THUMBNAIL_AUTO_DOWNLOAD = "thumbnail_auto_download"
        private const val KEY_WAS_AUTHORIZED = "tg_was_authorized"
        private const val KEY_SAVED_MESSAGES_CHAT_ID = "tg_saved_messages_chat_id"
        private const val KEY_BACKUP_WIFI_ONLY = "backup_wifi_only"
        private const val KEY_AUTO_BACKUP_ENABLED = "auto_backup_enabled"
        private const val KEY_BACKUP_DESTINATION_CHAT_ID = "backup_destination_chat_id"
        private const val KEY_UPLOAD_MODE = "upload_mode"
        private const val KEY_ENCRYPT_ON_UPLOAD = "encrypt_on_upload"
        private const val KEY_RCLONE_MIRROR_REMOTE = "rclone_mirror_remote"
        private const val KEY_RCLONE_MIRROR_PATH = "rclone_mirror_path"
        private const val KEY_RCLONE_MIRROR_ENABLED = "rclone_mirror_enabled"

        const val DEFAULT_CACHE_SIZE = 512L * 1024L * 1024L
        const val DEFAULT_CACHE_AGE = 30 * 24 * 60 * 60

        val CACHE_SIZE_OPTIONS = listOf(
            512L * 1024L * 1024L to "512 MB",
            1024L * 1024L * 1024L to "1 GB",
            2048L * 1024L * 1024L to "2 GB",
            5120L * 1024L * 1024L to "5 GB",
            10240L * 1024L * 1024L to "10 GB",
            0L to "Unlimited"
        )

        val CACHE_AGE_OPTIONS = listOf(
            7 * 24 * 60 * 60 to "1 week",
            30 * 24 * 60 * 60 to "1 month",
            90 * 24 * 60 * 60 to "3 months",
            365 * 24 * 60 * 60 to "1 year",
            0 to "Forever"
        )
    }
}

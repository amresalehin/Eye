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
    internal val context: Context,
    internal val gateway: TelegramGateway,
    val secureStore: TelegramSecureStore,
    val masterPassword: TelegramMasterPassword,
    val sessionVault: TelegramSessionVault,
    internal val database: TelegramDriveDatabase,
    val transferRepository: TelegramTransferRepository,
    val streamServer: TelegramStreamServer = TelegramStreamServer(gateway),
    val accountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID,
    internal val sharedApiStore: TelegramSecureStore = secureStore
) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val manifestLock = Any()
    internal val thumbQueueLock = Any()
    internal val inflightThumbIds = LinkedHashSet<Int>(MAX_INFLIGHT_THUMBNAILS + 2)
    internal val lastStorageSweepMs = AtomicLong(0L)

    val hasBuiltInApiCredentials: Boolean
        get() = BuildConfig.TELEGRAM_API_ID > 0 && BuildConfig.TELEGRAM_API_HASH.isNotBlank()

    internal fun resolveActiveApiCredentials(): Pair<Int, String>? {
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

    internal val _uploadMode = MutableStateFlow(
        TelegramUploadMode.fromKey(secureStore.getString(KEY_UPLOAD_MODE, TelegramUploadMode.ORIGINAL.key))
    )
    val uploadMode: StateFlow<TelegramUploadMode> = _uploadMode.asStateFlow()

    internal val _defaultEncryptOnUpload = MutableStateFlow(
        secureStore.getBoolean(KEY_ENCRYPT_ON_UPLOAD, false)
    )
    val defaultEncryptOnUpload: StateFlow<Boolean> = _defaultEncryptOnUpload.asStateFlow()

    internal val _rcloneMirrorRemote = MutableStateFlow(
        secureStore.getString(KEY_RCLONE_MIRROR_REMOTE, "").orEmpty()
    )
    val rcloneMirrorRemote: StateFlow<String> = _rcloneMirrorRemote.asStateFlow()

    internal val _rcloneMirrorPath = MutableStateFlow(
        secureStore.getString(KEY_RCLONE_MIRROR_PATH, "").orEmpty()
    )
    val rcloneMirrorPath: StateFlow<String> = _rcloneMirrorPath.asStateFlow()

    internal val _rcloneMirrorEnabled = MutableStateFlow(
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

    internal val _liveThumbnailPaths = MutableStateFlow<Map<Int, String>>(emptyMap())
    val liveThumbnailPaths: StateFlow<Map<Int, String>> = _liveThumbnailPaths.asStateFlow()

    internal val _smartFilters = MutableStateFlow<List<TelegramSmartFilter>>(emptyList())
    val smartFilters: StateFlow<List<TelegramSmartFilter>> = _smartFilters.asStateFlow()

    internal val _watchedFolderRules = MutableStateFlow<List<TelegramWatchedFolderRule>>(
        TelegramWatchedFoldersStore.load(secureStore)
    )
    val watchedFolderRules: StateFlow<List<TelegramWatchedFolderRule>> = _watchedFolderRules.asStateFlow()

    internal val _activeLanShare = MutableStateFlow<TelegramLanShareSession?>(null)
    val activeLanShare: StateFlow<TelegramLanShareSession?> = _activeLanShare.asStateFlow()

    internal val _splitThresholdMode = MutableStateFlow(
        TelegramSplitThresholdMode.fromKey(secureStore.getString("tg_split_threshold_mode", "2gb"))
    )
    val splitThresholdMode: StateFlow<TelegramSplitThresholdMode> = _splitThresholdMode.asStateFlow()

    internal val _clipboardDropChatId = MutableStateFlow(
        secureStore.getString("tg_clipboard_drop_chat_id", "0")?.toLongOrNull() ?: 0L
    )
    val clipboardDropChatId: StateFlow<Long> = _clipboardDropChatId.asStateFlow()

    internal val _clipboardDropVirtualFolderId = MutableStateFlow(
        secureStore.getString("tg_clipboard_drop_vf_id", "0").orEmpty().ifBlank { "0" }
    )
    val clipboardDropVirtualFolderId: StateFlow<String> = _clipboardDropVirtualFolderId.asStateFlow()

    internal val _accountRoutingRules = MutableStateFlow<List<TelegramAccountRoutingRule>>(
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
    internal val pendingFilePathLock = Any()
    internal val pendingFilePathUpdates = LinkedHashMap<Int, Triple<Int, String, String>>()
    internal val pathFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)

    internal fun publishCompletedFile(file: TdApi.File) {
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

    internal val _liveFileProgress = MutableStateFlow<Map<Int, TelegramLiveFileProgress>>(emptyMap())
    val liveFileProgress: StateFlow<Map<Int, TelegramLiveFileProgress>> = _liveFileProgress.asStateFlow()
    internal val lastProgressEmitMs = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    internal fun setLiveProgress(fileId: Int, downloaded: Long, total: Long, force: Boolean = false) {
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

    internal fun clearLiveProgress(fileId: Int) {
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

    internal fun persistMiniThumbnail(key: String, data: ByteArray?): String? {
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

    internal fun enqueueThumbnailDownload(fileId: Int, priority: Int = 20, expectedTotal: Long = 0L) {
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
    internal val _authStep = MutableStateFlow(
        when {
            !gateway.isAvailable -> TelegramAuthStep.UNAVAILABLE
            secureStore.getBoolean(KEY_WAS_AUTHORIZED, false) -> TelegramAuthStep.READY
            else -> TelegramAuthStep.INITIALIZING
        }
    )
    val authStep: StateFlow<TelegramAuthStep> = _authStep.asStateFlow()

    internal val _authError = MutableStateFlow<String?>(gateway.unavailableReason)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    internal val _authDetails = MutableStateFlow(TelegramAuthDetails())
    val authDetails: StateFlow<TelegramAuthDetails> = _authDetails.asStateFlow()

    // ---- Drive & Manifest state (restored synchronously to prevent blank frame on open) ----
    internal var savedMessagesChatId: Long = secureStore.getLong(KEY_SAVED_MESSAGES_CHAT_ID, 0L)
    internal val _savedMessagesChatIdFlow = MutableStateFlow(savedMessagesChatId)
    val savedMessagesChatIdFlow: StateFlow<Long> = _savedMessagesChatIdFlow.asStateFlow()

    internal val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    internal val _syncingChatIds = MutableStateFlow<Set<Long>>(emptySet())
    val syncingChatIds: StateFlow<Set<Long>> = _syncingChatIds.asStateFlow()

    internal val activeHistoryFetches = java.util.Collections.synchronizedSet(HashSet<Long>())
    internal val folderItemsCacheLock = Any()
    internal val cachedFolderItems = LinkedHashMap<String, List<TelegramDriveItem>>(18, 0.75f, true)
    @Volatile internal var cachedAllFiles: List<TelegramDriveItem.File>? = null
    @Volatile internal var cachedAllFolders: List<TelegramDriveItem.Folder>? = null
    @Volatile internal var cachedStarredItems: List<TelegramDriveItem>? = null
    @Volatile internal var cachedHomeSummary: TelegramHomeSummary? = null
    @Volatile internal var cachedFolderStats: Map<String, TelegramFolderStats>? = null

    internal val _telegramChats = MutableStateFlow<List<TelegramLinkableChat>>(emptyList())
    val telegramChats: StateFlow<List<TelegramLinkableChat>> = _telegramChats.asStateFlow()

    internal var currentManifest = TelegramDriveManifest()
    internal var manifestMessageId: Long = 0L

    // ---- Scoped Settings state ----
    internal val _cacheSizeLimit = MutableStateFlow(
        secureStore.getLong(KEY_CACHE_SIZE_LIMIT, DEFAULT_CACHE_SIZE)
    )
    val cacheSizeLimit: StateFlow<Long> = _cacheSizeLimit.asStateFlow()

    internal val _cacheAgeLimit = MutableStateFlow(
        secureStore.getInt(KEY_CACHE_AGE_LIMIT, DEFAULT_CACHE_AGE)
    )
    val cacheAgeLimit: StateFlow<Int> = _cacheAgeLimit.asStateFlow()

    internal val _thumbnailAutoDownload = MutableStateFlow(
        secureStore.getBoolean(KEY_THUMBNAIL_AUTO_DOWNLOAD, true)
    )
    val thumbnailAutoDownload: StateFlow<Boolean> = _thumbnailAutoDownload.asStateFlow()

    internal val _backupWifiOnly = MutableStateFlow(
        secureStore.getBoolean(KEY_BACKUP_WIFI_ONLY, true)
    )
    val backupWifiOnly: StateFlow<Boolean> = _backupWifiOnly.asStateFlow()

    internal val _autoBackupEnabled = MutableStateFlow(
        secureStore.getBoolean(KEY_AUTO_BACKUP_ENABLED, false)
    )
    val autoBackupEnabled: StateFlow<Boolean> = _autoBackupEnabled.asStateFlow()

    internal val _backupFolders = MutableStateFlow(
        secureStore.getStringList(TelegramSecureStore.KEY_BACKUP_FOLDERS)
    )
    val backupFolders: StateFlow<List<String>> = _backupFolders.asStateFlow()

    internal val _lastBackupTime = MutableStateFlow(
        secureStore.getLong(TelegramSecureStore.KEY_LAST_BACKUP_TIME, 0L)
    )
    val lastBackupTime: StateFlow<Long> = _lastBackupTime.asStateFlow()

    internal val _backupDestinationChatId = MutableStateFlow(
        secureStore.getLong(KEY_BACKUP_DESTINATION_CHAT_ID, 0L)
    )
    val backupDestinationChatId: StateFlow<Long> = _backupDestinationChatId.asStateFlow()

    internal val _freeUpSpaceAfterUpload = MutableStateFlow(
        secureStore.getBoolean(TelegramSecureStore.KEY_FREE_UP_SPACE_AFTER_UPLOAD, false)
    )
    val freeUpSpaceAfterUpload: StateFlow<Boolean> = _freeUpSpaceAfterUpload.asStateFlow()

    init {
        streamServer.onStreamFinished = {
            enforceStorageBudget(force = false)
        }
        // Pre-bind loopback HTTP stream server eagerly on IO so first video/photo tap has 0ms socket startup
        scope.launch {
            runCatching { streamServer.ensureStarted() }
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


    internal val pendingFoldersLock = Any()
    internal val pendingDiscoveredFolders = LinkedHashMap<Long, TelegramDriveEntity>()
    internal val folderFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val lastPinnedWarmupMs = AtomicLong(0L)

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

    internal fun startTransferService() {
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

    internal fun extractTdFile(content: TdApi.MessageContent): TdApi.File? = when (content) {
        is TdApi.MessageDocument -> content.document.document
        is TdApi.MessagePhoto -> content.photo.sizes.lastOrNull()?.photo
        is TdApi.MessageVideo -> content.video.video
        is TdApi.MessageAudio -> content.audio.audio
        is TdApi.MessageAnimation -> content.animation.animation
        is TdApi.MessageVoiceNote -> content.voiceNote.voice
        is TdApi.MessageVideoNote -> content.videoNote.video
        else -> null
    }

    internal fun extractCaption(content: TdApi.MessageContent): String = when (content) {
        is TdApi.MessageDocument -> content.caption.text
        is TdApi.MessagePhoto -> content.caption.text
        is TdApi.MessageVideo -> content.caption.text
        is TdApi.MessageAudio -> content.caption.text
        is TdApi.MessageAnimation -> content.caption.text
        else -> ""
    }

    companion object {
        internal const val TAG = "TelegramDriveRepo"
        internal const val MAX_INFLIGHT_THUMBNAILS = 24
        internal const val STORAGE_SWEEP_INTERVAL_MS = 5L * 60L * 1000L
        const val MANIFEST_PREFIX = "#TELEDRIVE_MANIFEST"
        const val MANIFEST_BACKUP_PREFIX = "#TELEDRIVE_MANIFEST_BACKUP_"
        const val VFOLDER_META_PREFIX = "#TELEDRIVE_VFOLDER_DATA"
        const val FILE_META_PREFIX = "#TELEDRIVE_FILE_DATA"

        internal const val KEY_CACHE_SIZE_LIMIT = "cache_size_limit"
        internal const val KEY_CACHE_AGE_LIMIT = "cache_age_limit"
        internal const val KEY_THUMBNAIL_AUTO_DOWNLOAD = "thumbnail_auto_download"
        internal const val KEY_WAS_AUTHORIZED = "tg_was_authorized"
        internal const val KEY_SAVED_MESSAGES_CHAT_ID = "tg_saved_messages_chat_id"
        internal const val KEY_BACKUP_WIFI_ONLY = "backup_wifi_only"
        internal const val KEY_AUTO_BACKUP_ENABLED = "auto_backup_enabled"
        internal const val KEY_BACKUP_DESTINATION_CHAT_ID = "backup_destination_chat_id"
        internal const val KEY_UPLOAD_MODE = "upload_mode"
        internal const val KEY_ENCRYPT_ON_UPLOAD = "encrypt_on_upload"
        internal const val KEY_RCLONE_MIRROR_REMOTE = "rclone_mirror_remote"
        internal const val KEY_RCLONE_MIRROR_PATH = "rclone_mirror_path"
        internal const val KEY_RCLONE_MIRROR_ENABLED = "rclone_mirror_enabled"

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

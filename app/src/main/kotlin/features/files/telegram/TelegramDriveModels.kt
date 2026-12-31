package com.amresalehin.emre.files.telegram

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/**
 * Domain models and wire-compatible JSON manifest codec for Emre Telegram Drive.
 *
 * Compatible with Awd TeleDrive's `#TELEDRIVE_MANIFEST`, `#TELEDRIVE_VFOLDER_DATA`,
 * `#TELEDRIVE_FILE_DATA`, and `#TELEDRIVE_MANIFEST_BACKUP_` schemas without requiring
 * the kotlinx-serialization compiler plugin.
 */
@Immutable
sealed class TelegramDriveItem {
    abstract val id: Long
    abstract val parentChatId: Long
    abstract val name: String
    abstract val isStarred: Boolean
    abstract val createdAt: Long

    @Immutable
    data class File(
        override val id: Long,
        override val parentChatId: Long,
        override val name: String,
        val size: Long,
        val mimeType: String,
        val telegramFileId: Int,
        val thumbnailPath: String? = null,
        val thumbnailFileId: Int? = null,
        val localPath: String? = null,
        override val isStarred: Boolean = false,
        override val createdAt: Long = 0L,
        val remoteUniqueId: String = "",
        val splitGroupId: String? = null,
        val totalParts: Int = 1,
        val virtualParentId: String = "0",
        val isEncrypted: Boolean = false,
        val isPinnedOffline: Boolean = false,
        val caption: String = "",
        val tags: String = ""
    ) : TelegramDriveItem() {
        val isSplit: Boolean get() = totalParts > 1
        val isImage: Boolean get() = mimeType.startsWith("image/", ignoreCase = true)
        val isVideo: Boolean get() = mimeType.startsWith("video/", ignoreCase = true)
        val isAudio: Boolean get() = mimeType.startsWith("audio/", ignoreCase = true)
        val isMedia: Boolean get() = isImage || isVideo
    }

    @Immutable
    data class Folder(
        override val id: Long,
        override val parentChatId: Long,
        override val name: String,
        val telegramChatId: Long,
        override val isStarred: Boolean = false,
        override val createdAt: Long = 0L,
        val isVirtual: Boolean = false,
        val virtualId: String? = null,
        val virtualParentId: String = "0",
        val isSecure: Boolean = false,
        val colorKey: String? = null,
        val isPinnedOffline: Boolean = false,
        val encryptOnUpload: Boolean = false,
        val coverThumbPath: String? = null,
        val note: String = ""
    ) : TelegramDriveItem()
}

enum class TelegramFolderColor(val key: String, val label: String, val argb: Long) {
    DEFAULT("default", "Default", 0xFF6B7280L),
    COBALT("cobalt", "Cobalt", 0xFF2563EBL),
    EMERALD("emerald", "Emerald", 0xFF059669L),
    AMBER("amber", "Amber", 0xFFD97706L),
    ROSE("rose", "Rose", 0xFFE11D48L),
    VIOLET("violet", "Violet", 0xFF7C3AEDL),
    TEAL("teal", "Teal", 0xFF0D9488L),
    SLATE("slate", "Slate", 0xFF475569L);

    companion object {
        fun fromKey(key: String?): TelegramFolderColor =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}

enum class TelegramFileCategory(val key: String, val label: String) {
    PHOTOS("photos", "Photos"),
    VIDEOS("videos", "Videos"),
    AUDIO("audio", "Audio"),
    DOCUMENTS("documents", "Documents"),
    APKS("apks", "APKs"),
    ARCHIVES("archives", "Archives"),
    OTHER("other", "Other")
}

@Immutable
data class TelegramLiveFileProgress(
    val fileId: Int,
    val downloadedBytes: Long,
    val totalBytes: Long
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    val percent: Int
        get() = (fraction * 100f).toInt().coerceIn(0, 100)
}

@Immutable
data class TelegramHomeSummary(
    val totalFiles: Int = 0,
    val totalBytes: Long = 0L,
    val categoryCounts: Map<TelegramFileCategory, TelegramFolderStats> = emptyMap(),
    val offlinePinnedCount: Int = 0,
    val offlinePinnedBytes: Long = 0L
)

enum class TelegramAutoOrganizeMode(val key: String, val label: String) {
    BY_YEAR_MONTH("year_month", "Year / Month"),
    BY_CATEGORY("category", "Category");

    companion object {
        fun fromKey(key: String?): TelegramAutoOrganizeMode =
            entries.firstOrNull { it.key == key } ?: BY_CATEGORY
    }
}

@Immutable
data class TelegramAutoOrganizeResult(
    val movedCount: Int,
    val createdFoldersCount: Int,
    val mode: TelegramAutoOrganizeMode
)

enum class TelegramUploadMode(val key: String, val label: String) {
    ORIGINAL("original", "Original"),
    MEDIA("media", "Compressed Media");

    companion object {
        fun fromKey(key: String?): TelegramUploadMode =
            entries.firstOrNull { it.key == key } ?: ORIGINAL
    }
}

@Immutable
data class TelegramRecentFile(
    val fileId: Long,
    val parentChatId: Long,
    val name: String,
    val mimeType: String,
    val size: Long,
    val thumbnailPath: String? = null,
    val openedAt: Long = System.currentTimeMillis(),
    val resumePositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val resumePage: Int = 0,
    val totalPages: Int = 0
)

@Immutable
data class TelegramSearchQuerySpec(
    val rawQuery: String = "",
    val textTerms: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val extension: String? = null,
    val minSizeBytes: Long? = null,
    val maxSizeBytes: Long? = null
) {
    val isEmpty: Boolean
        get() = textTerms.isEmpty() && tags.isEmpty() && extension.isNullOrBlank() && minSizeBytes == null && maxSizeBytes == null
}

@Immutable
data class TelegramFolderStats(
    val itemCount: Int = 0,
    val totalBytes: Long = 0L
)

enum class TelegramChatKind(val label: String) {
    DM("Chats"),
    GROUP("Groups"),
    CHANNEL("Channels")
}

@Immutable
data class TelegramLinkableChat(
    val chatId: Long,
    val title: String,
    val typeLabel: String,
    val kind: TelegramChatKind = TelegramChatKind.DM,
    val isLinked: Boolean = false,
    val isHidden: Boolean = false,
    val isPinned: Boolean = false,
    val photoPath: String? = null
)

@Immutable
data class TelegramBackedUpFile(
    val fileHash: String,
    val localPath: String,
    val fileName: String,
    val fileSize: Long,
    val chatId: Long,
    val backedUpAt: Long
)

@Immutable
data class TelegramDuplicateGroup(
    val key: String,
    val displayName: String,
    val fileSize: Long,
    val items: List<TelegramDriveItem.File>
) {
    val reclaimableBytes: Long get() = fileSize * (items.size - 1).coerceAtLeast(0)
}

@Immutable
data class TelegramZipEntryInfo(
    val name: String,
    val size: Long,
    val compressedSize: Long,
    val isDirectory: Boolean
)

data class TelegramDriveEntity(
    val id: Long,
    val name: String,
    val size: Long,
    val mimeType: String,
    val telegramFileId: Int,
    val parentChatId: Long,
    val isFolder: Boolean,
    val thumbnailPath: String? = null,
    val localPath: String? = null,
    val isStarred: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val thumbnailFileId: Int? = null,
    val remoteUniqueId: String? = null,
    val thumbnailRemoteUniqueId: String? = null,
    val splitGroupId: String? = null,
    val partIndex: Int = 0,
    val totalParts: Int = 1,
    val isVirtual: Boolean = false,
    val virtualId: String? = null,
    val virtualParentId: String = "0",
    val isSecure: Boolean = false,
    val isEncrypted: Boolean = false,
    val colorKey: String? = null,
    val isPinnedOffline: Boolean = false,
    val caption: String = "",
    val tags: String = "",
    val fileExt: String = ""
) {
    fun toDomain(): TelegramDriveItem = if (isFolder) {
        TelegramDriveItem.Folder(
            id = id,
            parentChatId = parentChatId,
            name = name,
            telegramChatId = id,
            isStarred = isStarred,
            createdAt = createdAt,
            isVirtual = isVirtual,
            virtualId = virtualId,
            virtualParentId = virtualParentId,
            isSecure = isSecure,
            colorKey = colorKey,
            isPinnedOffline = isPinnedOffline
        )
    } else {
        TelegramDriveItem.File(
            id = id,
            parentChatId = parentChatId,
            name = name,
            size = size,
            mimeType = mimeType,
            telegramFileId = telegramFileId,
            thumbnailPath = thumbnailPath,
            thumbnailFileId = thumbnailFileId,
            localPath = localPath,
            isStarred = isStarred,
            createdAt = createdAt,
            remoteUniqueId = remoteUniqueId.orEmpty(),
            splitGroupId = splitGroupId,
            totalParts = totalParts,
            virtualParentId = virtualParentId,
            isEncrypted = isEncrypted,
            isPinnedOffline = isPinnedOffline,
            caption = caption,
            tags = tags
        )
    }
}

@Immutable
data class TelegramChatSyncState(
    val chatId: Long,
    val newestMessageId: Long = 0L,
    val oldestMessageId: Long = 0L,
    val fullSyncDone: Boolean = false,
    val lastSyncedAt: Long = 0L
)

@Immutable
data class TelegramTransferSpeed(
    val bytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L
)

enum class TelegramChatSyncMode(val key: String, val label: String) {
    ALL("all", "All files"),
    MEDIA_ONLY("media", "Media only"),
    AUTO_OFFLINE("offline", "Auto offline");

    fun next(): TelegramChatSyncMode = when (this) {
        ALL -> MEDIA_ONLY
        MEDIA_ONLY -> AUTO_OFFLINE
        AUTO_OFFLINE -> ALL
    }

    companion object {
        fun fromKey(key: String?): TelegramChatSyncMode =
            entries.firstOrNull { it.key == key } ?: ALL
    }
}

/**
 * Lightweight bridge allowing Emre's ViewerScreen to invoke Telegram cloud actions
 * (Save to Downloads, Keep offline, Star, Share, Delete) for the currently viewed Telegram media
 * without altering ViewerScreen's existing navigation signature.
 */
object TelegramViewerCloudBridge {
    data class Actions(
        val filesById: Map<Long, TelegramDriveItem.File>,
        val onSaveToDownloads: (TelegramDriveItem.File) -> Unit,
        val onToggleOfflinePin: (TelegramDriveItem.File) -> Unit,
        val onToggleStar: (TelegramDriveItem.File) -> Unit,
        val onShare: (TelegramDriveItem.File) -> Unit,
        val onDelete: (TelegramDriveItem.File) -> Unit,
        val getResumePositionMs: (Long) -> Long = { 0L },
        val onSavePlaybackPosition: (Long, Long, Long) -> Unit = { _, _, _ -> },
        val getResumePdfPage: (Long) -> Int = { 0 },
        val onSavePdfPage: (Long, Int, Int) -> Unit = { _, _, _ -> },
        val resolveThumbnailPath: (Long) -> String? = { null },
        val resolveMiniThumbnailBytes: (Long) -> ByteArray? = { null },
        val onPrefetchNeighbors: (Long) -> Unit = {}
    )

    @Volatile
    var currentActions: Actions? = null

    fun resolveFile(mediaId: Long): TelegramDriveItem.File? = currentActions?.filesById?.get(mediaId)
    fun resolveThumbnailPath(mediaId: Long): String? = currentActions?.resolveThumbnailPath?.invoke(mediaId)
    fun resolveMiniThumbnailBytes(mediaId: Long): ByteArray? = currentActions?.resolveMiniThumbnailBytes?.invoke(mediaId)
}

/**
 * Instant-open bridge for non-media Telegram Drive files (PDF, DOCX, TXT, ZIP, APK, etc.).
 * Allows FileViewerScreen to open immediately on tap (0ms) with live download progress and
 * seamlessly swap in-place to the real file viewer the moment the bytes land on disk.
 */
object TelegramPendingFileBridge {
    const val PENDING_PREFIX = "tg-pending://"

    sealed class PendingState {
        data class Downloading(
            val progress: Float = 0f,
            val downloadedBytes: Long = 0L,
            val totalBytes: Long = 0L,
            val statusText: String = "Downloading from Telegram…"
        ) : PendingState()

        data class Ready(val localFile: java.io.File) : PendingState()
        data class Error(val message: String) : PendingState()
    }

    data class PendingSession(
        val pendingPath: String,
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val state: kotlinx.coroutines.flow.StateFlow<PendingState>,
        val onRetry: () -> Unit,
        val onCancel: () -> Unit
    )

    private val sessions = java.util.concurrent.ConcurrentHashMap<String, PendingSession>()

    fun isPendingPath(path: String): Boolean = path.startsWith(PENDING_PREFIX)

    fun register(session: PendingSession) {
        sessions[session.pendingPath] = session
    }

    fun get(path: String): PendingSession? = sessions[path]

    fun remove(path: String) {
        sessions.remove(path)
    }
}

data class TelegramDriveManifest(
    val version: Int = 1,
    val updatedAt: Long = System.currentTimeMillis() / 1000L,
    val virtualFolders: Map<String, VirtualFolder> = emptyMap(),
    val fileMappings: Map<String, String> = emptyMap(),
    val secureFolderChatIds: Set<Long> = emptySet(),
    val splitFileMasters: Map<String, SplitFileMaster> = emptyMap(),
    val folderMetadataIds: Map<String, Long> = emptyMap(),
    val fileMetadataIds: Map<String, Long> = emptyMap(),
    val deletedFolderIds: Map<String, Long> = emptyMap(),
    val chatFolderColors: Map<Long, String> = emptyMap(),
    val linkedChatIds: Set<Long> = emptySet(),
    val hiddenChatIds: Set<Long> = emptySet(),
    val pinnedChatIds: Set<Long> = emptySet(),
    val encryptedFolderChatIds: Set<Long> = emptySet(),
    val smartFilters: Map<String, TelegramSmartFilter> = emptyMap(),
    val fileShortcuts: Map<String, Set<String>> = emptyMap(),
    val virtualDisplayNames: Map<String, String> = emptyMap(),
    val trashedOriginalParents: Map<String, String> = emptyMap(),
    val fileVersions: Map<String, List<TelegramFileVersionEntry>> = emptyMap()
)

data class VirtualFolder(
    val id: String,
    val name: String,
    val parentId: String = "0",
    val createdAt: Long = System.currentTimeMillis() / 1000L,
    val type: String = "virtual_folder",
    val isSecure: Boolean = false,
    val colorKey: String? = null,
    val encryptOnUpload: Boolean = false,
    val coverFileId: Long = 0L,
    val coverThumbPath: String? = null,
    val note: String = ""
)

enum class TelegramSplitThresholdMode(val key: String, val label: String, val chunkBytes: Long) {
    COMPACT_1GB("1gb", "1 GB", 1000L * 1024L * 1024L),
    STANDARD_2GB("2gb", "2 GB", 2000L * 1024L * 1024L),
    PREMIUM_4GB("4gb", "4 GB", 3900L * 1024L * 1024L);

    companion object {
        fun fromKey(key: String?): TelegramSplitThresholdMode =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: STANDARD_2GB
    }
}

data class TelegramFileVersionEntry(
    val messageId: Long,
    val chatId: Long,
    val fileName: String,
    val sizeBytes: Long,
    val uploadedAt: Long,
    val sha256: String? = null,
    val versionNumber: Int = 1
)

data class TelegramUnifiedAccountFile(
    val accountId: String,
    val accountLabel: String,
    val file: TelegramDriveItem.File
)

data class TelegramAccountRoutingRule(
    val id: String,
    val folderName: String,
    val targetAccountId: String,
    val targetAccountLabel: String,
    val targetChatId: Long = 0L
)

enum class TelegramSyncDirection(val key: String, val label: String) {
    UPLOAD_ONLY("upload", "Upload"),
    TWO_WAY("two_way", "Two-Way");

    companion object {
        fun fromKey(key: String?): TelegramSyncDirection =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: UPLOAD_ONLY
    }
}

data class TelegramTwoWaySyncResult(
    val uploaded: Int,
    val downloaded: Int,
    val skipped: Int
)

data class TelegramSmartFilter(
    val id: String,
    val name: String,
    val query: String = "",
    val extFilter: String? = null,
    val minSizeBytes: Long? = null,
    val maxSizeBytes: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val categoryKey: String? = null,
    val maxAgeDays: Int? = null,
    val pinnedToHome: Boolean = true
)

data class TelegramWatchedFolderRule(
    val id: String,
    val localPath: String,
    val targetChatId: Long = 0L,
    val targetVirtualFolderId: String = "0",
    val targetFolderLabel: String = "Saved Messages",
    val encryptOnUpload: Boolean = false,
    val enabled: Boolean = true,
    val lastSyncedAt: Long = 0L,
    val syncDirection: TelegramSyncDirection = TelegramSyncDirection.UPLOAD_ONLY,
    val lastPulledCount: Int = 0
)

data class TelegramBatchRenameRule(
    val prefix: String = "",
    val suffix: String = "",
    val findText: String = "",
    val replaceText: String = "",
    val useNumbering: Boolean = false,
    val startNumber: Int = 1
)

enum class TelegramDuplicateKeepMode(val label: String) {
    KEEP_NEWEST("Keep Newest"),
    KEEP_LARGEST("Keep Largest")
}

data class TelegramFileDetailedInfo(
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val extension: String,
    val sha256: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val bitrateBps: Long? = null,
    val cameraModel: String? = null,
    val dateTaken: String? = null,
    val gpsLatLon: String? = null,
    val caption: String = "",
    val tags: List<String> = emptyList(),
    val messageLink: String? = null,
    val localPath: String? = null
)

data class TelegramLanShareSession(
    val token: String,
    val url: String,
    val fileName: String,
    val expiresAtMs: Long
)

data class TelegramChatStorageStat(
    val chatId: Long,
    val chatTitle: String,
    val fileCount: Int,
    val cloudBytes: Long,
    val cachedBytes: Long
)

data class SplitFileMaster(
    val groupId: String,
    val originalName: String,
    val totalSize: Long,
    val mimeType: String,
    val totalParts: Int,
    val virtualFolderId: String? = "0",
    val isEncrypted: Boolean = false,
    val partMessageIds: List<Long> = emptyList(),
    val metadataMessageId: Long = 0L,
    val originalSha256: String? = null,
    val chunkSizeBytes: Long = TelegramDriveFileUtils.MAX_FILE_SIZE
)

data class FileMetadata(
    val messageId: Long,
    val fileName: String,
    val virtualFolderId: String? = "0",
    val isEncrypted: Boolean = false,
    val splitGroupId: String? = null,
    val metadataMessageId: Long = 0L
)

data class CloudBackup(
    val messageId: Long,
    val dateMillis: Long,
    val folderCount: Int
)

object TelegramTransferStatus {
    const val QUEUED = "Queued"
    const val PREPARING = "Preparing"
    const val ENCRYPTING = "Encrypting"
    const val SPLITTING = "Splitting"
    const val MERGING = "Merging"
    const val DOWNLOADING = "Downloading"
    const val UPLOADING = "Uploading"
    const val PAUSED = "Paused"
    const val COMPLETED = "Completed"
    const val FAILED = "Failed"
    const val CANCELLED = "Cancelled"

    fun isPaused(status: String): Boolean = status == PAUSED

    fun isFailed(status: String): Boolean =
        status == FAILED ||
            status.startsWith("$FAILED:") ||
            status == CANCELLED

    fun isTerminal(status: String): Boolean =
        status == COMPLETED ||
            status == CANCELLED ||
            status == FAILED ||
            status.startsWith("$FAILED:")
}

data class TelegramTransferInfo(
    val fileId: Int,
    val remoteUniqueId: String,
    val fileName: String,
    val progress: Float,
    val isDownload: Boolean,
    val status: String,
    val totalSize: Long = 0L,
    val downloadedSize: Long = 0L,
    val localPath: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

data class TelegramCacheStats(
    val totalSize: Long = 0L,
    val thumbnails: Long = 0L,
    val mediaAndFiles: Long = 0L,
    val database: Long = 0L
)

data class CloudFileTypeStat(
    val category: String,
    val totalSize: Long,
    val count: Int
)

enum class TelegramAuthStep {
    INITIALIZING,
    NEED_API_CREDENTIALS,
    NEED_PHONE_NUMBER,
    NEED_QR_CONFIRMATION,
    NEED_EMAIL_ADDRESS,
    NEED_EMAIL_CODE,
    NEED_AUTH_CODE,
    NEED_PASSWORD,
    NEED_REGISTRATION,
    READY,
    UNAVAILABLE
}

@Immutable
data class TelegramAuthDetails(
    val phoneNumber: String = "",
    val codeTypeLabel: String = "",
    val nextCodeTypeLabel: String? = null,
    val codeLength: Int = 5,
    val resendTimeoutSeconds: Int = 0,
    val qrLink: String = "",
    val passwordHint: String = "",
    val hasRecoveryEmail: Boolean = false,
    val recoveryEmailPattern: String = "",
    val emailAddressPattern: String = "",
    val isSubmitting: Boolean = false
)

@Immutable
data class TelegramAccountProfile(
    val id: String,
    val userId: Long = 0L,
    val displayName: String = "",
    val username: String? = null,
    val phoneNumber: String? = null,
    val profilePhotoPath: String? = null,
    val isAuthorized: Boolean = false,
    val addedAt: Long = System.currentTimeMillis()
) {
    val label: String
        get() = displayName.takeIf { it.isNotBlank() }
            ?: username?.takeIf { it.isNotBlank() }?.let { "@$it" }
            ?: phoneNumber?.takeIf { it.isNotBlank() }
            ?: if (id == DEFAULT_ACCOUNT_ID) "Primary Account" else "Telegram Account"

    val secondaryLabel: String?
        get() = buildList {
            username?.takeIf { it.isNotBlank() }?.let { add("@$it") }
            phoneNumber?.takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString(" · ").takeIf { it.isNotBlank() }

    companion object {
        const val DEFAULT_ACCOUNT_ID = "default"
    }
}

data class TelegramChatMemberInfo(
    val userId: Long,
    val displayName: String,
    val username: String?
)

package com.amresalehin.emre.files.telegram

import org.json.JSONArray
import org.json.JSONObject

/**
 * Domain models and wire-compatible JSON manifest codec for Emre Telegram Drive.
 *
 * Compatible with Awd TeleDrive's `#TELEDRIVE_MANIFEST`, `#TELEDRIVE_VFOLDER_DATA`,
 * `#TELEDRIVE_FILE_DATA`, and `#TELEDRIVE_MANIFEST_BACKUP_` schemas without requiring
 * the kotlinx-serialization compiler plugin.
 */
sealed class TelegramDriveItem {
    abstract val id: Long
    abstract val parentChatId: Long
    abstract val name: String
    abstract val isStarred: Boolean
    abstract val createdAt: Long

    data class File(
        override val id: Long,
        override val parentChatId: Long,
        override val name: String,
        val size: Long,
        val mimeType: String,
        val telegramFileId: Int,
        val thumbnailPath: String? = null,
        val localPath: String? = null,
        override val isStarred: Boolean = false,
        override val createdAt: Long = 0L,
        val remoteUniqueId: String = "",
        val splitGroupId: String? = null,
        val totalParts: Int = 1,
        val virtualParentId: String = "0",
        val isEncrypted: Boolean = false
    ) : TelegramDriveItem() {
        val isSplit: Boolean get() = totalParts > 1
        val isImage: Boolean get() = mimeType.startsWith("image/", ignoreCase = true)
        val isVideo: Boolean get() = mimeType.startsWith("video/", ignoreCase = true)
        val isAudio: Boolean get() = mimeType.startsWith("audio/", ignoreCase = true)
        val isMedia: Boolean get() = isImage || isVideo
    }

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
        val isSecure: Boolean = false
    ) : TelegramDriveItem()
}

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
    val isEncrypted: Boolean = false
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
            isSecure = isSecure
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
            localPath = localPath,
            isStarred = isStarred,
            createdAt = createdAt,
            remoteUniqueId = remoteUniqueId.orEmpty(),
            splitGroupId = splitGroupId,
            totalParts = totalParts,
            virtualParentId = virtualParentId,
            isEncrypted = isEncrypted
        )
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
    val deletedFolderIds: Map<String, Long> = emptyMap()
)

data class VirtualFolder(
    val id: String,
    val name: String,
    val parentId: String = "0",
    val createdAt: Long = System.currentTimeMillis() / 1000L,
    val type: String = "virtual_folder",
    val isSecure: Boolean = false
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
    val metadataMessageId: Long = 0L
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
    NEED_AUTH_CODE,
    NEED_PASSWORD,
    READY,
    UNAVAILABLE
}

data class TelegramChatMemberInfo(
    val userId: Long,
    val displayName: String,
    val username: String?
)

object TelegramManifestCodec {

    fun encodeManifest(manifest: TelegramDriveManifest): String {
        val root = JSONObject()
        root.put("version", manifest.version)
        root.put("updatedAt", manifest.updatedAt)

        val vfObj = JSONObject()
        manifest.virtualFolders.forEach { (id, vf) ->
            vfObj.put(id, encodeVirtualFolderJson(vf))
        }
        root.put("virtualFolders", vfObj)

        val fmObj = JSONObject()
        manifest.fileMappings.forEach { (k, v) -> fmObj.put(k, v) }
        root.put("fileMappings", fmObj)

        val secArr = JSONArray()
        manifest.secureFolderChatIds.forEach { secArr.put(it) }
        root.put("secureFolderChatIds", secArr)

        val splitObj = JSONObject()
        manifest.splitFileMasters.forEach { (gid, master) ->
            splitObj.put(gid, encodeSplitMasterJson(master))
        }
        root.put("splitFileMasters", splitObj)

        val folderMetaObj = JSONObject()
        manifest.folderMetadataIds.forEach { (k, v) -> folderMetaObj.put(k, v) }
        root.put("folderMetadataIds", folderMetaObj)

        val fileMetaObj = JSONObject()
        manifest.fileMetadataIds.forEach { (k, v) -> fileMetaObj.put(k, v) }
        root.put("fileMetadataIds", fileMetaObj)

        val deletedObj = JSONObject()
        manifest.deletedFolderIds.forEach { (k, v) -> deletedObj.put(k, v) }
        root.put("deletedFolderIds", deletedObj)

        return root.toString()
    }

    fun decodeManifest(jsonStr: String): TelegramDriveManifest {
        val root = JSONObject(jsonStr.trim())
        val virtualFolders = linkedMapOf<String, VirtualFolder>()
        root.optJSONObject("virtualFolders")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                obj.optJSONObject(key)?.let { vfJson ->
                    virtualFolders[key] = decodeVirtualFolderJson(vfJson, fallbackId = key)
                }
            }
        }

        val fileMappings = linkedMapOf<String, String>()
        root.optJSONObject("fileMappings")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                fileMappings[key] = obj.optString(key, "0")
            }
        }

        val secureIds = linkedSetOf<Long>()
        root.optJSONArray("secureFolderChatIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                secureIds.add(arr.optLong(i))
            }
        }

        val splitMasters = linkedMapOf<String, SplitFileMaster>()
        root.optJSONObject("splitFileMasters")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                obj.optJSONObject(key)?.let { smJson ->
                    splitMasters[key] = decodeSplitMasterJson(smJson, fallbackGroupId = key)
                }
            }
        }

        val folderMetaIds = linkedMapOf<String, Long>()
        root.optJSONObject("folderMetadataIds")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                folderMetaIds[key] = obj.optLong(key)
            }
        }

        val fileMetaIds = linkedMapOf<String, Long>()
        root.optJSONObject("fileMetadataIds")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                fileMetaIds[key] = obj.optLong(key)
            }
        }

        val deletedIds = linkedMapOf<String, Long>()
        root.optJSONObject("deletedFolderIds")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                deletedIds[key] = obj.optLong(key)
            }
        }

        return TelegramDriveManifest(
            version = root.optInt("version", 1),
            updatedAt = root.optLong("updatedAt", System.currentTimeMillis() / 1000L),
            virtualFolders = virtualFolders,
            fileMappings = fileMappings,
            secureFolderChatIds = secureIds,
            splitFileMasters = splitMasters,
            folderMetadataIds = folderMetaIds,
            fileMetadataIds = fileMetaIds,
            deletedFolderIds = deletedIds
        )
    }

    fun encodeVirtualFolder(folder: VirtualFolder): String = encodeVirtualFolderJson(folder).toString()

    fun decodeVirtualFolder(jsonStr: String): VirtualFolder =
        decodeVirtualFolderJson(JSONObject(jsonStr.trim()))

    fun encodeSplitMaster(master: SplitFileMaster): String = encodeSplitMasterJson(master).toString()

    fun decodeSplitMaster(jsonStr: String): SplitFileMaster =
        decodeSplitMasterJson(JSONObject(jsonStr.trim()))

    fun encodeFileMetadata(meta: FileMetadata): String {
        return JSONObject().apply {
            put("messageId", meta.messageId)
            put("fileName", meta.fileName)
            put("virtualFolderId", meta.virtualFolderId ?: "0")
            put("isEncrypted", meta.isEncrypted)
            if (meta.splitGroupId != null) put("splitGroupId", meta.splitGroupId)
            put("metadataMessageId", meta.metadataMessageId)
        }.toString()
    }

    fun decodeFileMetadata(jsonStr: String): FileMetadata {
        val obj = JSONObject(jsonStr.trim())
        return FileMetadata(
            messageId = obj.optLong("messageId"),
            fileName = obj.optString("fileName", ""),
            virtualFolderId = obj.optString("virtualFolderId", "0").ifEmpty { "0" },
            isEncrypted = obj.optBoolean("isEncrypted", false),
            splitGroupId = obj.optString("splitGroupId", "").takeIf { it.isNotEmpty() },
            metadataMessageId = obj.optLong("metadataMessageId", 0L)
        )
    }

    fun mergeManifests(base: TelegramDriveManifest, other: TelegramDriveManifest): TelegramDriveManifest {
        val mergedDeletedIds = base.deletedFolderIds.toMutableMap()
        other.deletedFolderIds.forEach { (id, ts) ->
            val existing = mergedDeletedIds[id]
            if (existing == null || ts > existing) {
                mergedDeletedIds[id] = ts
            }
        }

        val mergedFolders = base.virtualFolders.toMutableMap()
        other.virtualFolders.forEach { (id, vf) ->
            val deletedAt = mergedDeletedIds[id]
            if (deletedAt == null || vf.createdAt > deletedAt) {
                mergedFolders[id] = vf
            }
        }
        val toRemove = mergedFolders.entries.filter { (id, vf) ->
            val deletedAt = mergedDeletedIds[id]
            deletedAt != null && vf.createdAt <= deletedAt
        }.map { it.key }
        toRemove.forEach { mergedFolders.remove(it) }

        val mergedMappings = base.fileMappings.toMutableMap().apply { putAll(other.fileMappings) }
        val mergedSecureIds = base.secureFolderChatIds.toMutableSet().apply { addAll(other.secureFolderChatIds) }
        val mergedSplitMasters = base.splitFileMasters.toMutableMap().apply { putAll(other.splitFileMasters) }
        val mergedFolderMetaIds = base.folderMetadataIds.toMutableMap().apply { putAll(other.folderMetadataIds) }
        val mergedFileMetaIds = base.fileMetadataIds.toMutableMap().apply { putAll(other.fileMetadataIds) }

        return base.copy(
            updatedAt = maxOf(base.updatedAt, other.updatedAt),
            virtualFolders = mergedFolders,
            fileMappings = mergedMappings,
            secureFolderChatIds = mergedSecureIds,
            splitFileMasters = mergedSplitMasters,
            folderMetadataIds = mergedFolderMetaIds,
            fileMetadataIds = mergedFileMetaIds,
            deletedFolderIds = mergedDeletedIds
        )
    }

    private fun encodeVirtualFolderJson(vf: VirtualFolder): JSONObject = JSONObject().apply {
        put("id", vf.id)
        put("name", vf.name)
        put("parentId", vf.parentId)
        put("createdAt", vf.createdAt)
        put("type", vf.type)
        put("isSecure", vf.isSecure)
    }

    private fun decodeVirtualFolderJson(obj: JSONObject, fallbackId: String = ""): VirtualFolder =
        VirtualFolder(
            id = obj.optString("id", fallbackId).ifEmpty { fallbackId },
            name = obj.optString("name", "Folder"),
            parentId = obj.optString("parentId", "0").ifEmpty { "0" },
            createdAt = obj.optLong("createdAt", System.currentTimeMillis() / 1000L),
            type = obj.optString("type", "virtual_folder"),
            isSecure = obj.optBoolean("isSecure", false)
        )

    private fun encodeSplitMasterJson(master: SplitFileMaster): JSONObject = JSONObject().apply {
        put("groupId", master.groupId)
        put("originalName", master.originalName)
        put("totalSize", master.totalSize)
        put("mimeType", master.mimeType)
        put("totalParts", master.totalParts)
        put("virtualFolderId", master.virtualFolderId ?: "0")
        put("isEncrypted", master.isEncrypted)
        put("partMessageIds", JSONArray().apply { master.partMessageIds.forEach { put(it) } })
        put("metadataMessageId", master.metadataMessageId)
    }

    private fun decodeSplitMasterJson(obj: JSONObject, fallbackGroupId: String = ""): SplitFileMaster {
        val partIds = mutableListOf<Long>()
        obj.optJSONArray("partMessageIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                partIds.add(arr.optLong(i))
            }
        }
        return SplitFileMaster(
            groupId = obj.optString("groupId", fallbackGroupId).ifEmpty { fallbackGroupId },
            originalName = obj.optString("originalName", ""),
            totalSize = obj.optLong("totalSize", 0L),
            mimeType = obj.optString("mimeType", "application/octet-stream"),
            totalParts = obj.optInt("totalParts", 1).coerceAtLeast(1),
            virtualFolderId = obj.optString("virtualFolderId", "0").ifEmpty { "0" },
            isEncrypted = obj.optBoolean("isEncrypted", false),
            partMessageIds = partIds,
            metadataMessageId = obj.optLong("metadataMessageId", 0L)
        )
    }
}

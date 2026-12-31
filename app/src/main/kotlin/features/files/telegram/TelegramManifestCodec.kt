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

        val colorsObj = JSONObject()
        manifest.chatFolderColors.forEach { (k, v) -> colorsObj.put(k.toString(), v) }
        root.put("chatFolderColors", colorsObj)

        val linkedArr = JSONArray()
        manifest.linkedChatIds.forEach { linkedArr.put(it) }
        root.put("linkedChatIds", linkedArr)

        val hiddenArr = JSONArray()
        manifest.hiddenChatIds.forEach { hiddenArr.put(it) }
        root.put("hiddenChatIds", hiddenArr)

        val pinnedArr = JSONArray()
        manifest.pinnedChatIds.forEach { pinnedArr.put(it) }
        root.put("pinnedChatIds", pinnedArr)

        val encChatsArr = JSONArray()
        manifest.encryptedFolderChatIds.forEach { encChatsArr.put(it) }
        root.put("encryptedFolderChatIds", encChatsArr)

        if (manifest.smartFilters.isNotEmpty()) {
            val sfObj = JSONObject()
            manifest.smartFilters.forEach { (id, sf) ->
                sfObj.put(id, JSONObject().apply {
                    put("id", sf.id)
                    put("name", sf.name)
                    put("query", sf.query)
                    if (!sf.extFilter.isNullOrBlank()) put("extFilter", sf.extFilter)
                    sf.minSizeBytes?.let { put("minSizeBytes", it) }
                    sf.maxSizeBytes?.let { put("maxSizeBytes", it) }
                    put("createdAt", sf.createdAt)
                    if (!sf.categoryKey.isNullOrBlank()) put("categoryKey", sf.categoryKey)
                    sf.maxAgeDays?.let { put("maxAgeDays", it) }
                    put("pinnedToHome", sf.pinnedToHome)
                })
            }
            root.put("smartFilters", sfObj)
        }

        if (manifest.fileShortcuts.isNotEmpty()) {
            val scObj = JSONObject()
            manifest.fileShortcuts.forEach { (fileKey, folders) ->
                if (folders.isNotEmpty()) {
                    val arr = JSONArray()
                    folders.forEach { arr.put(it) }
                    scObj.put(fileKey, arr)
                }
            }
            root.put("fileShortcuts", scObj)
        }

        if (manifest.virtualDisplayNames.isNotEmpty()) {
            val dnObj = JSONObject()
            manifest.virtualDisplayNames.forEach { (k, v) -> dnObj.put(k, v) }
            root.put("virtualDisplayNames", dnObj)
        }

        if (manifest.trashedOriginalParents.isNotEmpty()) {
            val tpObj = JSONObject()
            manifest.trashedOriginalParents.forEach { (k, v) -> tpObj.put(k, v) }
            root.put("trashedOriginalParents", tpObj)
        }

        if (manifest.fileVersions.isNotEmpty()) {
            val fvObj = JSONObject()
            manifest.fileVersions.forEach { (key, entries) ->
                if (entries.isNotEmpty()) {
                    val arr = JSONArray()
                    entries.forEach { entry ->
                        arr.put(JSONObject().apply {
                            put("messageId", entry.messageId)
                            put("chatId", entry.chatId)
                            put("fileName", entry.fileName)
                            put("sizeBytes", entry.sizeBytes)
                            put("uploadedAt", entry.uploadedAt)
                            if (!entry.sha256.isNullOrBlank()) put("sha256", entry.sha256)
                            put("versionNumber", entry.versionNumber)
                        })
                    }
                    fvObj.put(key, arr)
                }
            }
            root.put("fileVersions", fvObj)
        }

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

        val chatColors = linkedMapOf<Long, String>()
        root.optJSONObject("chatFolderColors")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val chatId = key.toLongOrNull() ?: continue
                val color = obj.optString(key, "").takeIf { it.isNotBlank() } ?: continue
                chatColors[chatId] = color
            }
        }

        val linkedChats = linkedSetOf<Long>()
        root.optJSONArray("linkedChatIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                val id = arr.optLong(i)
                if (id != 0L) linkedChats.add(id)
            }
        }

        val hiddenChats = linkedSetOf<Long>()
        root.optJSONArray("hiddenChatIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                val id = arr.optLong(i)
                if (id != 0L) hiddenChats.add(id)
            }
        }

        val pinnedChats = linkedSetOf<Long>()
        root.optJSONArray("pinnedChatIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                val id = arr.optLong(i)
                if (id != 0L) pinnedChats.add(id)
            }
        }

        val encChats = linkedSetOf<Long>()
        root.optJSONArray("encryptedFolderChatIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                val id = arr.optLong(i)
                if (id != 0L) encChats.add(id)
            }
        }

        val smartFilters = linkedMapOf<String, TelegramSmartFilter>()
        root.optJSONObject("smartFilters")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                obj.optJSONObject(key)?.let { sfJson ->
                    val id = sfJson.optString("id", key).ifBlank { key }
                    val name = sfJson.optString("name", "").ifBlank { "Filter" }
                    smartFilters[id] = TelegramSmartFilter(
                        id = id,
                        name = name,
                        query = sfJson.optString("query", ""),
                        extFilter = sfJson.optString("extFilter", "").takeIf { it.isNotBlank() },
                        minSizeBytes = if (sfJson.has("minSizeBytes")) sfJson.optLong("minSizeBytes") else null,
                        maxSizeBytes = if (sfJson.has("maxSizeBytes")) sfJson.optLong("maxSizeBytes") else null,
                        createdAt = sfJson.optLong("createdAt", System.currentTimeMillis()),
                        categoryKey = sfJson.optString("categoryKey", "").takeIf { it.isNotBlank() },
                        maxAgeDays = if (sfJson.has("maxAgeDays")) sfJson.optInt("maxAgeDays") else null,
                        pinnedToHome = sfJson.optBoolean("pinnedToHome", true)
                    )
                }
            }
        }

        val fileShortcuts = linkedMapOf<String, Set<String>>()
        root.optJSONObject("fileShortcuts")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val arr = obj.optJSONArray(key) ?: continue
                val set = linkedSetOf<String>()
                for (i in 0 until arr.length()) {
                    arr.optString(i, "").takeIf { it.isNotBlank() }?.let { set.add(it) }
                }
                if (set.isNotEmpty()) fileShortcuts[key] = set
            }
        }

        val virtualDisplayNames = linkedMapOf<String, String>()
        root.optJSONObject("virtualDisplayNames")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                obj.optString(key, "").takeIf { it.isNotBlank() }?.let { virtualDisplayNames[key] = it }
            }
        }

        val trashedOriginalParents = linkedMapOf<String, String>()
        root.optJSONObject("trashedOriginalParents")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                obj.optString(key, "").takeIf { it.isNotBlank() }?.let { trashedOriginalParents[key] = it }
            }
        }

        val fileVersions = linkedMapOf<String, List<TelegramFileVersionEntry>>()
        root.optJSONObject("fileVersions")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val arr = obj.optJSONArray(key) ?: continue
                val list = mutableListOf<TelegramFileVersionEntry>()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val msgId = item.optLong("messageId", 0L)
                    if (msgId == 0L) continue
                    list.add(
                        TelegramFileVersionEntry(
                            messageId = msgId,
                            chatId = item.optLong("chatId", 0L),
                            fileName = item.optString("fileName", ""),
                            sizeBytes = item.optLong("sizeBytes", 0L),
                            uploadedAt = item.optLong("uploadedAt", 0L),
                            sha256 = item.optString("sha256", "").takeIf { it.isNotBlank() },
                            versionNumber = item.optInt("versionNumber", i + 1).coerceAtLeast(1)
                        )
                    )
                }
                if (list.isNotEmpty()) fileVersions[key] = list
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
            deletedFolderIds = deletedIds,
            chatFolderColors = chatColors,
            linkedChatIds = linkedChats,
            hiddenChatIds = hiddenChats,
            pinnedChatIds = pinnedChats,
            encryptedFolderChatIds = encChats,
            smartFilters = smartFilters,
            fileShortcuts = fileShortcuts,
            virtualDisplayNames = virtualDisplayNames,
            trashedOriginalParents = trashedOriginalParents,
            fileVersions = fileVersions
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
        val mergedColors = base.chatFolderColors.toMutableMap().apply { putAll(other.chatFolderColors) }
        val mergedLinked = base.linkedChatIds.toMutableSet().apply { addAll(other.linkedChatIds) }
        val mergedHidden = base.hiddenChatIds.toMutableSet().apply { addAll(other.hiddenChatIds) }
        val mergedPinned = base.pinnedChatIds.toMutableSet().apply { addAll(other.pinnedChatIds) }
        val mergedEncChats = base.encryptedFolderChatIds.toMutableSet().apply { addAll(other.encryptedFolderChatIds) }
        val mergedSmartFilters = base.smartFilters.toMutableMap().apply { putAll(other.smartFilters) }
        val mergedShortcuts = base.fileShortcuts.mapValues { it.value.toMutableSet() }.toMutableMap()
        other.fileShortcuts.forEach { (k, v) ->
            mergedShortcuts.getOrPut(k) { linkedSetOf() }.addAll(v)
        }
        val mergedDisplayNames = base.virtualDisplayNames.toMutableMap().apply { putAll(other.virtualDisplayNames) }
        val mergedTrashedParents = base.trashedOriginalParents.toMutableMap().apply { putAll(other.trashedOriginalParents) }
        val mergedVersions = base.fileVersions.mapValues { it.value.toMutableList() }.toMutableMap()
        other.fileVersions.forEach { (k, entries) ->
            val target = mergedVersions.getOrPut(k) { mutableListOf() }
            val existingIds = target.map { it.messageId }.toMutableSet()
            entries.forEach { entry ->
                if (existingIds.add(entry.messageId)) target.add(entry)
            }
            target.sortByDescending { it.uploadedAt }
        }

        return base.copy(
            updatedAt = maxOf(base.updatedAt, other.updatedAt),
            virtualFolders = mergedFolders,
            fileMappings = mergedMappings,
            secureFolderChatIds = mergedSecureIds,
            splitFileMasters = mergedSplitMasters,
            folderMetadataIds = mergedFolderMetaIds,
            fileMetadataIds = mergedFileMetaIds,
            deletedFolderIds = mergedDeletedIds,
            chatFolderColors = mergedColors,
            linkedChatIds = mergedLinked,
            hiddenChatIds = mergedHidden,
            pinnedChatIds = mergedPinned,
            encryptedFolderChatIds = mergedEncChats,
            smartFilters = mergedSmartFilters,
            fileShortcuts = mergedShortcuts.mapValues { it.value.toSet() },
            virtualDisplayNames = mergedDisplayNames,
            trashedOriginalParents = mergedTrashedParents,
            fileVersions = mergedVersions.mapValues { it.value.toList() }
        )
    }

    private fun encodeVirtualFolderJson(vf: VirtualFolder): JSONObject = JSONObject().apply {
        put("id", vf.id)
        put("name", vf.name)
        put("parentId", vf.parentId)
        put("createdAt", vf.createdAt)
        put("type", vf.type)
        put("isSecure", vf.isSecure)
        if (!vf.colorKey.isNullOrBlank()) put("colorKey", vf.colorKey)
        if (vf.encryptOnUpload) put("encryptOnUpload", true)
        if (vf.coverFileId != 0L) put("coverFileId", vf.coverFileId)
        if (!vf.coverThumbPath.isNullOrBlank()) put("coverThumbPath", vf.coverThumbPath)
        if (vf.note.isNotBlank()) put("note", vf.note)
    }

    private fun decodeVirtualFolderJson(obj: JSONObject, fallbackId: String = ""): VirtualFolder =
        VirtualFolder(
            id = obj.optString("id", fallbackId).ifEmpty { fallbackId },
            name = obj.optString("name", "Folder"),
            parentId = obj.optString("parentId", "0").ifEmpty { "0" },
            createdAt = obj.optLong("createdAt", System.currentTimeMillis() / 1000L),
            type = obj.optString("type", "virtual_folder"),
            isSecure = obj.optBoolean("isSecure", false),
            colorKey = obj.optString("colorKey", "").takeIf { it.isNotBlank() },
            encryptOnUpload = obj.optBoolean("encryptOnUpload", false),
            coverFileId = obj.optLong("coverFileId", 0L),
            coverThumbPath = obj.optString("coverThumbPath", "").takeIf { it.isNotBlank() },
            note = obj.optString("note", "")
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
        if (!master.originalSha256.isNullOrBlank()) put("originalSha256", master.originalSha256)
        if (master.chunkSizeBytes > 0L) put("chunkSizeBytes", master.chunkSizeBytes)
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
            metadataMessageId = obj.optLong("metadataMessageId", 0L),
            originalSha256 = obj.optString("originalSha256", "").takeIf { it.isNotBlank() },
            chunkSizeBytes = obj.optLong("chunkSizeBytes", TelegramDriveFileUtils.MAX_FILE_SIZE)
                .takeIf { it > 0L } ?: TelegramDriveFileUtils.MAX_FILE_SIZE
        )
    }
}

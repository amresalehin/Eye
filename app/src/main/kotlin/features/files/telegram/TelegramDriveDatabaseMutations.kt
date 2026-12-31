package com.amresalehin.emre.files.telegram

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

fun TelegramDriveDatabase.updateStarred(id: Long, parentChatId: Long, starred: Boolean) {
    val cv = ContentValues().apply { put("isStarred", if (starred) 1 else 0) }
    writableDatabase.update(
        "drive_items",
        cv,
        "id = ? AND parentChatId = ?",
        arrayOf(id.toString(), parentChatId.toString())
    )
    notifyItemsChanged()
}

fun TelegramDriveDatabase.updatePinnedOffline(id: Long, parentChatId: Long, pinned: Boolean) = synchronized(this) {
    val cv = ContentValues().apply { put("isPinnedOffline", if (pinned) 1 else 0) }
    writableDatabase.update(
        "drive_items",
        cv,
        "id = ? AND parentChatId = ?",
        arrayOf(id.toString(), parentChatId.toString())
    )
    notifyItemsChanged()
}

fun TelegramDriveDatabase.updatePinnedOfflineBatch(items: List<Pair<Long, Long>>, pinned: Boolean) = synchronized(this) {
    if (items.isEmpty()) return@synchronized
    val db = writableDatabase
    val cv = ContentValues().apply { put("isPinnedOffline", if (pinned) 1 else 0) }
    db.beginTransaction()
    try {
        items.forEach { (id, parentChatId) ->
            db.update(
                "drive_items",
                cv,
                "id = ? AND parentChatId = ?",
                arrayOf(id.toString(), parentChatId.toString())
            )
        }
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
    notifyItemsChanged()
}


fun TelegramDriveDatabase.updateVirtualParentBatch(updates: List<Pair<Long, String>>) {
    if (updates.isEmpty()) return
    val db = writableDatabase
    db.beginTransaction()
    try {
        updates.forEach { (messageId, virtualParentId) ->
            val cv = ContentValues().apply { put("virtualParentId", virtualParentId) }
            db.update("drive_items", cv, "id = ? AND isFolder = 0", arrayOf(messageId.toString()))
        }
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
    notifyItemsChanged()
}

fun TelegramDriveDatabase.updateCaptionAndTags(id: Long, parentChatId: Long, caption: String, tags: String) = synchronized(this) {
    val db = writableDatabase
    val existing = getItemById(id, parentChatId)
    val cv = ContentValues().apply {
        put("caption", caption)
        put("tags", tags)
    }
    db.update("drive_items", cv, "id = ? AND parentChatId = ?", arrayOf(id.toString(), parentChatId.toString()))
    if (existing != null) {
        upsertFtsEntryLocked(
            db = db,
            id = id,
            parentChatId = parentChatId,
            name = existing.name,
            mimeType = existing.mimeType,
            caption = caption,
            tags = tags,
            fileExt = existing.fileExt
        )
    }
    notifyItemsChanged()
}

fun TelegramDriveDatabase.updateDisplayName(id: Long, parentChatId: Long, newName: String) = synchronized(this) {
    val trimmed = newName.trim()
    if (trimmed.isBlank()) return@synchronized
    val db = writableDatabase
    val existing = getItemById(id, parentChatId)
    val newExt = TelegramDriveFileUtils.extractExtension(trimmed)
    val cv = ContentValues().apply {
        put("name", trimmed)
        put("fileExt", newExt)
    }
    db.update("drive_items", cv, "id = ? AND parentChatId = ?", arrayOf(id.toString(), parentChatId.toString()))
    if (existing != null) {
        upsertFtsEntryLocked(
            db = db,
            id = id,
            parentChatId = parentChatId,
            name = trimmed,
            mimeType = existing.mimeType,
            caption = existing.caption,
            tags = existing.tags,
            fileExt = newExt
        )
    }
    notifyItemsChanged()
}

fun TelegramDriveDatabase.moveItemsToTrash(items: List<Pair<Long, Long>>): Map<String, String> = synchronized(this) {
    if (items.isEmpty()) return@synchronized emptyMap()
    val db = writableDatabase
    val savedOrigins = linkedMapOf<String, String>()
    db.beginTransaction()
    try {
        items.forEach { (id, chatId) ->
            var currentParent = "0"
            db.rawQuery(
                "SELECT virtualParentId FROM drive_items WHERE id = ? AND parentChatId = ? AND isFolder = 0 LIMIT 1",
                arrayOf(id.toString(), chatId.toString())
            ).use { c ->
                if (c.moveToFirst()) currentParent = c.getString(0)?.ifBlank { "0" } ?: "0"
            }
            if (currentParent != TelegramDriveDatabase.TRASH_VIRTUAL_FOLDER_ID) {
                val cv = ContentValues().apply {
                    put("originalVirtualParentId", currentParent)
                    put("virtualParentId", TelegramDriveDatabase.TRASH_VIRTUAL_FOLDER_ID)
                }
                db.update("drive_items", cv, "id = ? AND parentChatId = ? AND isFolder = 0", arrayOf(id.toString(), chatId.toString()))
                savedOrigins["${chatId}_${id}"] = currentParent
            }
        }
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
    if (savedOrigins.isNotEmpty()) notifyItemsChanged()
    return@synchronized savedOrigins
}

fun TelegramDriveDatabase.restoreItemsFromTrash(items: List<Pair<Long, Long>>): Map<String, String> = synchronized(this) {
    if (items.isEmpty()) return@synchronized emptyMap()
    val db = writableDatabase
    val restored = linkedMapOf<String, String>()
    db.beginTransaction()
    try {
        items.forEach { (id, chatId) ->
            var origin = "0"
            db.rawQuery(
                "SELECT originalVirtualParentId FROM drive_items WHERE id = ? AND parentChatId = ? AND isFolder = 0 LIMIT 1",
                arrayOf(id.toString(), chatId.toString())
            ).use { c ->
                if (c.moveToFirst()) origin = c.getString(0)?.ifBlank { "0" } ?: "0"
            }
            val target = if (origin.isBlank() || origin == TelegramDriveDatabase.TRASH_VIRTUAL_FOLDER_ID) "0" else origin
            val cv = ContentValues().apply {
                put("virtualParentId", target)
                put("originalVirtualParentId", "")
            }
            val updated = db.update(
                "drive_items",
                cv,
                "id = ? AND parentChatId = ? AND isFolder = 0 AND virtualParentId = ?",
                arrayOf(id.toString(), chatId.toString(), TelegramDriveDatabase.TRASH_VIRTUAL_FOLDER_ID)
            )
            if (updated > 0) restored["${chatId}_${id}"] = target
        }
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
    if (restored.isNotEmpty()) notifyItemsChanged()
    return@synchronized restored
}


fun TelegramDriveDatabase.getChatSyncState(chatId: Long): TelegramChatSyncState? {
    readableDatabase.rawQuery(
        "SELECT chatId, newestMessageId, oldestMessageId, fullSyncDone, lastSyncedAt FROM chat_sync_state WHERE chatId = ? LIMIT 1",
        arrayOf(chatId.toString())
    ).use { c ->
        if (!c.moveToFirst()) return null
        return TelegramChatSyncState(
            chatId = c.getLong(0),
            newestMessageId = c.getLong(1),
            oldestMessageId = c.getLong(2),
            fullSyncDone = c.getInt(3) != 0,
            lastSyncedAt = c.getLong(4)
        )
    }
}

fun TelegramDriveDatabase.upsertChatSyncState(
    chatId: Long,
    newestMessageId: Long,
    oldestMessageId: Long,
    fullSyncDone: Boolean
) = synchronized(this) {
    val cv = ContentValues().apply {
        put("chatId", chatId)
        put("newestMessageId", newestMessageId)
        put("oldestMessageId", oldestMessageId)
        put("fullSyncDone", if (fullSyncDone) 1 else 0)
        put("lastSyncedAt", System.currentTimeMillis())
    }
    writableDatabase.insertWithOnConflict("chat_sync_state", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
}

fun TelegramDriveDatabase.renameItem(id: Long, parentChatId: Long, newName: String) = synchronized(this) {
    val db = writableDatabase
    val ext = TelegramDriveFileUtils.extractExtension(newName)
    val cv = ContentValues().apply {
        put("name", newName)
        put("fileExt", ext)
    }
    db.update(
        "drive_items",
        cv,
        "id = ? AND parentChatId = ?",
        arrayOf(id.toString(), parentChatId.toString())
    )
    val updated = getItemById(id, parentChatId)
    upsertFtsEntryLocked(
        db,
        id,
        parentChatId,
        newName,
        updated?.mimeType ?: "",
        updated?.caption ?: "",
        updated?.tags ?: "",
        ext
    )
    notifyItemsChanged()
}

fun TelegramDriveDatabase.updateVirtualParent(messageId: Long, virtualParentId: String) = synchronized(this) {
    val cv = ContentValues().apply { put("virtualParentId", virtualParentId) }
    writableDatabase.update("drive_items", cv, "id = ? AND isFolder = 0", arrayOf(messageId.toString()))
    notifyItemsChanged()
}

fun TelegramDriveDatabase.resetAllFileVirtualParents() = synchronized(this) {
    val cv = ContentValues().apply { put("virtualParentId", "0") }
    writableDatabase.update("drive_items", cv, "isFolder = 0", null)
    notifyItemsChanged()
}

fun TelegramDriveDatabase.updateLocalPathByUniqueId(uniqueId: String, localPath: String?, notify: Boolean = true) = synchronized(this) {
    if (uniqueId.isEmpty()) return@synchronized
    val cv = ContentValues().apply {
        if (localPath == null) putNull("localPath") else put("localPath", localPath)
    }
    val rows = writableDatabase.update("drive_items", cv, "remoteUniqueId = ?", arrayOf(uniqueId))
    if (rows > 0 && notify) notifyItemsChanged()
}

fun TelegramDriveDatabase.updateThumbnailPathByUniqueId(uniqueId: String, thumbnailPath: String?, notify: Boolean = true) = synchronized(this) {
    if (uniqueId.isEmpty()) return@synchronized
    val cv = ContentValues().apply {
        if (thumbnailPath == null) putNull("thumbnailPath") else put("thumbnailPath", thumbnailPath)
    }
    val rows = writableDatabase.update("drive_items", cv, "thumbnailRemoteUniqueId = ?", arrayOf(uniqueId))
    if (rows > 0 && notify) notifyItemsChanged()
}

fun TelegramDriveDatabase.updateLocalPathByFileId(fileId: Int, localPath: String?, notify: Boolean = true) = synchronized(this) {
    if (fileId <= 0) return@synchronized
    val cv = ContentValues().apply {
        if (localPath == null) putNull("localPath") else put("localPath", localPath)
    }
    val rows = writableDatabase.update("drive_items", cv, "telegramFileId = ?", arrayOf(fileId.toString()))
    if (rows > 0 && notify) notifyItemsChanged()
}

fun TelegramDriveDatabase.updateThumbnailPathByFileId(fileId: Int, thumbnailPath: String?, notify: Boolean = true) = synchronized(this) {
    if (fileId <= 0) return@synchronized
    val cv = ContentValues().apply {
        if (thumbnailPath == null) putNull("thumbnailPath") else put("thumbnailPath", thumbnailPath)
    }
    val rows = writableDatabase.update(
        "drive_items",
        cv,
        "thumbnailFileId = ? OR (telegramFileId = ? AND thumbnailFileId IS NULL AND mimeType LIKE 'image/%')",
        arrayOf(fileId.toString(), fileId.toString())
    )
    if (rows > 0 && notify) notifyItemsChanged()
}

/**
 * Persists local/thumbnail paths in a single indexed SQLite transaction.
 * Passing notify = false avoids triggering full-table observer re-queries when
 * the UI already received the instant in-memory liveThumbnailPaths update.
 */
fun TelegramDriveDatabase.updateDownloadedFilePaths(
    fileId: Int,
    uniqueId: String,
    path: String,
    notify: Boolean = false
) = synchronized(this) {
    if (path.isEmpty() || (fileId <= 0 && uniqueId.isEmpty())) return@synchronized
    val db = writableDatabase
    var totalRows = 0
    db.beginTransaction()
    try {
        val localCv = ContentValues().apply { put("localPath", path) }
        val thumbCv = ContentValues().apply { put("thumbnailPath", path) }
        if (uniqueId.isNotEmpty()) {
            totalRows += db.update("drive_items", localCv, "remoteUniqueId = ?", arrayOf(uniqueId))
            totalRows += db.update("drive_items", thumbCv, "thumbnailRemoteUniqueId = ?", arrayOf(uniqueId))
        }
        if (fileId > 0) {
            val idArg = fileId.toString()
            totalRows += db.update("drive_items", localCv, "telegramFileId = ?", arrayOf(idArg))
            totalRows += db.update("drive_items", thumbCv, "thumbnailFileId = ?", arrayOf(idArg))
            totalRows += db.update(
                "drive_items",
                thumbCv,
                "telegramFileId = ? AND thumbnailFileId IS NULL AND mimeType LIKE \'image/%\'",
                arrayOf(idArg)
            )
        }
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
    if (totalRows > 0 && notify) notifyItemsChanged()
}

/**
 * Persists a batch of completed TDLib file/thumbnail paths in one single SQLite transaction.
 */
fun TelegramDriveDatabase.updateDownloadedFilePathsBatch(
    updates: List<Triple<Int, String, String>>,
    notify: Boolean = false
) {
    if (updates.isEmpty()) return
    var totalRows = 0
    synchronized(this) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((fileId, uniqueId, path) in updates) {
                if (path.isEmpty() || (fileId <= 0 && uniqueId.isEmpty())) continue
                val localCv = ContentValues().apply { put("localPath", path) }
                val thumbCv = ContentValues().apply { put("thumbnailPath", path) }
                if (uniqueId.isNotEmpty()) {
                    totalRows += db.update("drive_items", localCv, "remoteUniqueId = ?", arrayOf(uniqueId))
                    totalRows += db.update("drive_items", thumbCv, "thumbnailRemoteUniqueId = ?", arrayOf(uniqueId))
                }
                if (fileId > 0) {
                    val idArg = fileId.toString()
                    totalRows += db.update("drive_items", localCv, "telegramFileId = ?", arrayOf(idArg))
                    totalRows += db.update("drive_items", thumbCv, "thumbnailFileId = ?", arrayOf(idArg))
                    totalRows += db.update(
                        "drive_items",
                        thumbCv,
                        "telegramFileId = ? AND thumbnailFileId IS NULL AND mimeType LIKE \'image/%\'",
                        arrayOf(idArg)
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
    if (totalRows > 0 && notify) notifyItemsChanged()
}

fun TelegramDriveDatabase.clearAllLocalPaths(preservePinned: Boolean = true) = synchronized(this) {
    val cv = ContentValues().apply { putNull("localPath") }
    val where = if (preservePinned) "isPinnedOffline = 0" else null
    writableDatabase.update("drive_items", cv, where, null)
    notifyItemsChanged()
}

fun TelegramDriveDatabase.clearAllThumbnailPaths(preservePinned: Boolean = true) = synchronized(this) {
    val cv = ContentValues().apply { putNull("thumbnailPath") }
    val where = if (preservePinned) "isPinnedOffline = 0" else null
    writableDatabase.update("drive_items", cv, where, null)
    notifyItemsChanged()
}

fun TelegramDriveDatabase.deleteItemCompletely(id: Long, parentChatId: Long) = synchronized(this) {
    val db = writableDatabase
    db.delete(
        "drive_items",
        "id = ? AND parentChatId = ?",
        arrayOf(id.toString(), parentChatId.toString())
    )
    deleteFtsEntryLocked(db, id, parentChatId)
    notifyItemsChanged()
}

fun TelegramDriveDatabase.deleteItemsByIds(chatId: Long, messageIds: LongArray) = synchronized(this) {
    if (messageIds.isEmpty()) return@synchronized
    val db = writableDatabase
    var removed = 0
    db.beginTransaction()
    try {
        messageIds.forEach { msgId ->
            removed += db.delete(
                "drive_items",
                "id = ? AND parentChatId = ? AND isFolder = 0",
                arrayOf(msgId.toString(), chatId.toString())
            )
            deleteFtsEntryLocked(db, msgId, chatId)
        }
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
    if (removed > 0) notifyItemsChanged()
}

fun TelegramDriveDatabase.deleteItemsByChat(chatId: Long) = synchronized(this) {
    val db = writableDatabase
    db.delete("drive_items", "parentChatId = ?", arrayOf(chatId.toString()))
    deleteFtsByChatLocked(db, chatId)
    runCatching { db.delete("chat_sync_state", "chatId = ?", arrayOf(chatId.toString())) }
    notifyItemsChanged()
}

fun TelegramDriveDatabase.deleteFilesByChatNotInList(chatId: Long, keepIds: List<Long>) = synchronized(this) {
    val db = writableDatabase
    var deletedRows = 0
    if (keepIds.isEmpty()) {
        deletedRows = db.delete("drive_items", "parentChatId = ? AND isFolder = 0", arrayOf(chatId.toString()))
        if (deletedRows > 0) {
            deleteFtsByChatLocked(db, chatId)
        }
    } else {
        val keepSet = keepIds.toHashSet()
        val existingIds = mutableListOf<Long>()
        db.rawQuery(
            "SELECT id FROM drive_items WHERE parentChatId = ? AND isFolder = 0",
            arrayOf(chatId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                if (id !in keepSet) existingIds.add(id)
            }
        }
        if (existingIds.isNotEmpty()) {
            db.beginTransaction()
            try {
                existingIds.forEach { id ->
                    deletedRows += db.delete(
                        "drive_items",
                        "id = ? AND parentChatId = ? AND isFolder = 0",
                        arrayOf(id.toString(), chatId.toString())
                    )
                    deleteFtsEntryLocked(db, id, chatId)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }
    if (deletedRows > 0) notifyItemsChanged()
}

fun TelegramDriveDatabase.clearAllDriveItems() {
    synchronized(this) {
        val db = writableDatabase
        db.delete("drive_items", null, null)
        runCatching { db.delete("drive_items_fts", null, null) }
        runCatching { db.delete("drive_items_fts_map", null, null) }
    }
    notifyItemsChanged()
}


fun TelegramDriveDatabase.updateFolderColor(id: Long, parentChatId: Long, colorKey: String?) {
    val cv = ContentValues().apply {
        if (colorKey.isNullOrBlank()) putNull("colorKey") else put("colorKey", colorKey)
    }
    writableDatabase.update(
        "drive_items",
        cv,
        "id = ? AND parentChatId = ? AND isFolder = 1",
        arrayOf(id.toString(), parentChatId.toString())
    )
    notifyItemsChanged()
}


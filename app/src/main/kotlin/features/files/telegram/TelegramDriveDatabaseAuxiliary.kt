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

// ---- Recently Opened Files & Playback / PDF Resume ----

private fun nextMonotonicOpenedAt(db: SQLiteDatabase): Long {
    val now = System.currentTimeMillis()
    val maxExisting = db.rawQuery("SELECT MAX(openedAt) FROM recent_opened_files", null).use { c ->
        if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
    }
    return maxOf(now, maxExisting + 1L)
}

fun TelegramDriveDatabase.recordFileOpened(file: TelegramDriveItem.File, openedAt: Long = -1L) = synchronized(this) {
    val db = writableDatabase
    val effectiveOpenedAt = if (openedAt >= 0L) openedAt else nextMonotonicOpenedAt(db)
    val existing = getResumeState(file.id, file.parentChatId)
    val cv = ContentValues().apply {
        put("fileId", file.id)
        put("parentChatId", file.parentChatId)
        put("name", file.name)
        put("mimeType", file.mimeType)
        put("size", file.size)
        put("thumbnailPath", file.thumbnailPath)
        put("openedAt", effectiveOpenedAt)
        put("resumePositionMs", existing?.resumePositionMs ?: 0L)
        put("durationMs", existing?.durationMs ?: 0L)
        put("resumePage", existing?.resumePage ?: 0)
        put("totalPages", existing?.totalPages ?: 0)
    }
    db.insertWithOnConflict("recent_opened_files", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    // Keep table bounded to 100 latest opened files
    runCatching {
        db.execSQL(
            """
            DELETE FROM recent_opened_files
            WHERE (fileId || '_' || parentChatId) NOT IN (
                SELECT fileId || '_' || parentChatId FROM recent_opened_files
                ORDER BY openedAt DESC, rowid DESC
                LIMIT 100
            )
            """.trimIndent()
        )
    }
    notifyRecentChanged()
}

fun TelegramDriveDatabase.updatePlaybackPosition(
    fileId: Long,
    parentChatId: Long,
    positionMs: Long,
    durationMs: Long = 0L
) = synchronized(this) {
    val db = writableDatabase
    val safePos = positionMs.coerceAtLeast(0L)
    val safeDur = durationMs.coerceAtLeast(0L)
    // Clear resume position if finished (>= 97% watched)
    val storedPos = if (safeDur > 5_000L && safePos >= (safeDur * 97L) / 100L) 0L else safePos
    val cv = ContentValues().apply {
        put("resumePositionMs", storedPos)
        if (safeDur > 0L) put("durationMs", safeDur)
        put("openedAt", nextMonotonicOpenedAt(db))
    }
    val rows = db.update(
        "recent_opened_files",
        cv,
        "fileId = ? AND parentChatId = ?",
        arrayOf(fileId.toString(), parentChatId.toString())
    )
    if (rows > 0) notifyRecentChanged()
}

fun TelegramDriveDatabase.updatePdfPage(
    fileId: Long,
    parentChatId: Long,
    page: Int,
    totalPages: Int = 0
) = synchronized(this) {
    val db = writableDatabase
    val cv = ContentValues().apply {
        put("resumePage", page.coerceAtLeast(0))
        if (totalPages > 0) put("totalPages", totalPages)
        put("openedAt", nextMonotonicOpenedAt(db))
    }
    val rows = db.update(
        "recent_opened_files",
        cv,
        "fileId = ? AND parentChatId = ?",
        arrayOf(fileId.toString(), parentChatId.toString())
    )
    if (rows > 0) notifyRecentChanged()
}

fun TelegramDriveDatabase.getResumeState(fileId: Long, parentChatId: Long): TelegramRecentFile? {
    readableDatabase.rawQuery(
        "SELECT * FROM recent_opened_files WHERE fileId = ? AND parentChatId = ? LIMIT 1",
        arrayOf(fileId.toString(), parentChatId.toString())
    ).use { c ->
        return if (c.moveToFirst()) readRecentFile(c) else null
    }
}

fun TelegramDriveDatabase.getRecentOpenedFilesSync(limit: Int = 20): List<TelegramRecentFile> {
    val list = mutableListOf<TelegramRecentFile>()
    readableDatabase.rawQuery(
        "SELECT * FROM recent_opened_files ORDER BY openedAt DESC, rowid DESC LIMIT ?",
        arrayOf(limit.coerceAtLeast(1).toString())
    ).use { c ->
        while (c.moveToNext()) {
            list.add(readRecentFile(c))
        }
    }
    return list
}

fun TelegramDriveDatabase.clearRecentOpenedFiles() = synchronized(this) {
    writableDatabase.delete("recent_opened_files", null, null)
    notifyRecentChanged()
}

private fun TelegramDriveDatabase.readRecentFile(c: Cursor): TelegramRecentFile = TelegramRecentFile(
    fileId = c.getLong(c.getColumnIndexOrThrow("fileId")),
    parentChatId = c.getLong(c.getColumnIndexOrThrow("parentChatId")),
    name = c.getString(c.getColumnIndexOrThrow("name")),
    mimeType = c.getString(c.getColumnIndexOrThrow("mimeType")),
    size = c.getLong(c.getColumnIndexOrThrow("size")),
    thumbnailPath = c.getStringOrNull("thumbnailPath"),
    openedAt = c.getLong(c.getColumnIndexOrThrow("openedAt")),
    resumePositionMs = c.getLong(c.getColumnIndexOrThrow("resumePositionMs")),
    durationMs = c.getLong(c.getColumnIndexOrThrow("durationMs")),
    resumePage = c.getInt(c.getColumnIndexOrThrow("resumePage")),
    totalPages = c.getInt(c.getColumnIndexOrThrow("totalPages"))
)


// ---- Transfers ----

fun TelegramDriveDatabase.observeTransfers(): Flow<List<TelegramTransferInfo>> =
    transfersRevision.map { getAllTransfersSync() }.flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.getAllTransfersSync(): List<TelegramTransferInfo> {
    val db = readableDatabase
    val cursor = db.rawQuery("SELECT * FROM transfers ORDER BY createdAt DESC", null)
    val list = mutableListOf<TelegramTransferInfo>()
    cursor.use { c ->
        while (c.moveToNext()) {
            list.add(readTransfer(c))
        }
    }
    return list
}

fun TelegramDriveDatabase.getTransferByUniqueId(remoteUniqueId: String): TelegramTransferInfo? {
    val cursor = readableDatabase.rawQuery(
        "SELECT * FROM transfers WHERE remoteUniqueId = ? LIMIT 1",
        arrayOf(remoteUniqueId)
    )
    return cursor.use { if (it.moveToFirst()) readTransfer(it) else null }
}

fun TelegramDriveDatabase.getTransferByFileId(fileId: Int): TelegramTransferInfo? {
    if (fileId == 0) return null
    val cursor = readableDatabase.rawQuery(
        "SELECT * FROM transfers WHERE fileId = ? LIMIT 1",
        arrayOf(fileId.toString())
    )
    return cursor.use { if (it.moveToFirst()) readTransfer(it) else null }
}

fun TelegramDriveDatabase.getTransferByLocalPath(localPath: String): TelegramTransferInfo? {
    if (localPath.isEmpty()) return null
    val cursor = readableDatabase.rawQuery(
        "SELECT * FROM transfers WHERE localPath = ? LIMIT 1",
        arrayOf(localPath)
    )
    return cursor.use { if (it.moveToFirst()) readTransfer(it) else null }
}

fun TelegramDriveDatabase.insertTransfer(info: TelegramTransferInfo) = synchronized(this) {
    writableDatabase.insertWithOnConflict(
        "transfers",
        null,
        info.toContentValues(),
        SQLiteDatabase.CONFLICT_REPLACE
    )
    notifyTransfersChanged()
}

fun TelegramDriveDatabase.updateTransferProgress(
    remoteUniqueId: String,
    progress: Float,
    status: String,
    downloadedSize: Long? = null
) = synchronized(this) {
    val cv = ContentValues().apply {
        put("progress", progress.coerceIn(0f, 1f))
        put("status", status)
        if (downloadedSize != null) put("downloadedSize", downloadedSize)
    }
    val rows = writableDatabase.update("transfers", cv, "remoteUniqueId = ?", arrayOf(remoteUniqueId))
    if (rows > 0) notifyTransfersChanged()
}

fun TelegramDriveDatabase.migrateTransferUniqueId(oldId: String, newUniqueId: String, newFileId: Int, localPath: String?) = synchronized(this) {
    val db = writableDatabase
    db.beginTransaction()
    try {
        if (oldId != newUniqueId) {
            val exists = getTransferByUniqueId(newUniqueId) != null
            if (exists) {
                db.delete("transfers", "remoteUniqueId = ?", arrayOf(oldId))
            } else {
                val cv = ContentValues().apply { put("remoteUniqueId", newUniqueId) }
                db.update("transfers", cv, "remoteUniqueId = ?", arrayOf(oldId))
            }
        }
        val metaCv = ContentValues().apply {
            if (newFileId != 0) put("fileId", newFileId)
            if (localPath != null) put("localPath", localPath)
        }
        if (metaCv.size() > 0) {
            db.update("transfers", metaCv, "remoteUniqueId = ?", arrayOf(newUniqueId))
        }
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
    notifyTransfersChanged()
}

fun TelegramDriveDatabase.deleteTransfer(remoteUniqueId: String) = synchronized(this) {
    writableDatabase.delete("transfers", "remoteUniqueId = ?", arrayOf(remoteUniqueId))
    notifyTransfersChanged()
}

fun TelegramDriveDatabase.clearCompletedTransfers() = synchronized(this) {
    writableDatabase.delete(
        "transfers",
        "status IN (?, ?, ?) OR status LIKE ?",
        arrayOf(
            TelegramTransferStatus.COMPLETED,
            TelegramTransferStatus.CANCELLED,
            TelegramTransferStatus.FAILED,
            "${TelegramTransferStatus.FAILED}:%"
        )
    )
    notifyTransfersChanged()
}


// ---- Auto-Backup Deduplication Ledger ----

fun TelegramDriveDatabase.isFileBackedUpSync(fileHash: String): Boolean {
    if (fileHash.isBlank()) return false
    val cursor = readableDatabase.rawQuery(
        "SELECT 1 FROM backed_up_files WHERE fileHash = ? LIMIT 1",
        arrayOf(fileHash)
    )
    return cursor.use { it.moveToFirst() }
}

fun TelegramDriveDatabase.markFileBackedUp(
    fileHash: String,
    localPath: String,
    fileName: String,
    fileSize: Long,
    chatId: Long
) = synchronized(this) {
    if (fileHash.isBlank()) return@synchronized
    val cv = ContentValues().apply {
        put("fileHash", fileHash)
        put("localPath", localPath)
        put("fileName", fileName)
        put("fileSize", fileSize)
        put("chatId", chatId)
        put("backedUpAt", System.currentTimeMillis())
    }
    writableDatabase.insertWithOnConflict(
        "backed_up_files",
        null,
        cv,
        SQLiteDatabase.CONFLICT_REPLACE
    )
}

fun TelegramDriveDatabase.getBackedUpFileCountSync(): Int {
    val cursor = readableDatabase.rawQuery("SELECT COUNT(*) FROM backed_up_files", null)
    return cursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }
}

fun TelegramDriveDatabase.getAllBackedUpFilesSync(): List<TelegramBackedUpFile> {
    val cursor = readableDatabase.rawQuery(
        "SELECT fileHash, localPath, fileName, fileSize, chatId, backedUpAt FROM backed_up_files ORDER BY backedUpAt DESC",
        null
    )
    val out = mutableListOf<TelegramBackedUpFile>()
    cursor.use { c ->
        while (c.moveToNext()) {
            out.add(
                TelegramBackedUpFile(
                    fileHash = c.getString(0),
                    localPath = c.getString(1),
                    fileName = c.getString(2),
                    fileSize = c.getLong(3),
                    chatId = c.getLong(4),
                    backedUpAt = c.getLong(5)
                )
            )
        }
    }
    return out
}

fun TelegramDriveDatabase.deleteBackedUpEntry(fileHash: String) = synchronized(this) {
    writableDatabase.delete("backed_up_files", "fileHash = ?", arrayOf(fileHash))
    notifyItemsChanged()
}

fun TelegramDriveDatabase.clearBackupLedger() = synchronized(this) {
    writableDatabase.delete("backed_up_files", null, null)
    notifyItemsChanged()
}

/**
 * Keeps transfer history bounded so completed/failed rows do not accumulate indefinitely.
 */
fun TelegramDriveDatabase.pruneOldTransfers(keepLatest: Int = 100) = synchronized(this) {
    val safeKeep = keepLatest.coerceAtLeast(10)
    runCatching {
        writableDatabase.execSQL(
            """
            DELETE FROM transfers
            WHERE status NOT IN ('Downloading', 'Uploading', 'Queued', 'Preparing', 'Encrypting', 'Splitting', 'Merging', 'Paused')
              AND remoteUniqueId NOT IN (
                  SELECT remoteUniqueId FROM transfers
                  ORDER BY createdAt DESC
                  LIMIT ?
              )
            """.trimIndent(),
            arrayOf(safeKeep)
        )
        notifyTransfersChanged()
    }
}

/**
 * Truncates SQLite WAL journal and reclaims free pages after cache cleanup.
 */
fun TelegramDriveDatabase.compactStorage() {
    runCatching {
        pruneOldTransfers(100)
        writableDatabase.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { }
        writableDatabase.execSQL("VACUUM")
    }
}


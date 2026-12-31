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

/**
 * Lightweight SQLite catalog & transfer queue store for Emre Telegram Drive.
 * Replaces Room + SQLCipher + Kapt with zero annotation-processing overhead
 * and WAL-mode concurrent reads matching Emre's native storage pattern.
 */
class TelegramDriveDatabase(
    context: Context,
    dbName: String = DB_NAME
) : SQLiteOpenHelper(context.applicationContext, dbName, null, DB_VERSION) {

    internal val itemsRevision = MutableStateFlow(0L)
    internal val transfersRevision = MutableStateFlow(0L)
    internal val recentRevision = MutableStateFlow(0L)

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching { db.rawQuery("PRAGMA synchronous = NORMAL", null).use {} }
        runCatching { db.rawQuery("PRAGMA temp_store = MEMORY", null).use {} }
        runCatching { db.rawQuery("PRAGMA cache_size = -4000", null).use {} }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS drive_items (
                id INTEGER NOT NULL,
                parentChatId INTEGER NOT NULL,
                name TEXT NOT NULL,
                size INTEGER NOT NULL DEFAULT 0,
                mimeType TEXT NOT NULL DEFAULT 'application/octet-stream',
                telegramFileId INTEGER NOT NULL DEFAULT 0,
                isFolder INTEGER NOT NULL DEFAULT 0,
                thumbnailPath TEXT,
                localPath TEXT,
                isStarred INTEGER NOT NULL DEFAULT 0,
                createdAt INTEGER NOT NULL DEFAULT 0,
                thumbnailFileId INTEGER,
                remoteUniqueId TEXT,
                thumbnailRemoteUniqueId TEXT,
                splitGroupId TEXT,
                partIndex INTEGER NOT NULL DEFAULT 0,
                totalParts INTEGER NOT NULL DEFAULT 1,
                isVirtual INTEGER NOT NULL DEFAULT 0,
                virtualId TEXT,
                virtualParentId TEXT NOT NULL DEFAULT '0',
                isSecure INTEGER NOT NULL DEFAULT 0,
                isEncrypted INTEGER NOT NULL DEFAULT 0,
                colorKey TEXT,
                isPinnedOffline INTEGER NOT NULL DEFAULT 0,
                caption TEXT NOT NULL DEFAULT '',
                tags TEXT NOT NULL DEFAULT '',
                fileExt TEXT NOT NULL DEFAULT '',
                originalVirtualParentId TEXT NOT NULL DEFAULT '',
                PRIMARY KEY (id, parentChatId)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_parent ON drive_items(parentChatId, virtualParentId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_unique ON drive_items(remoteUniqueId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_virtual ON drive_items(virtualId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_file_id ON drive_items(telegramFileId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_thumb_id ON drive_items(thumbnailFileId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_thumb_unique ON drive_items(thumbnailRemoteUniqueId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_ext ON drive_items(fileExt)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_pinned ON drive_items(isPinnedOffline)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS transfers (
                remoteUniqueId TEXT PRIMARY KEY NOT NULL,
                fileId INTEGER NOT NULL DEFAULT 0,
                fileName TEXT NOT NULL,
                progress REAL NOT NULL DEFAULT 0,
                isDownload INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL,
                totalSize INTEGER NOT NULL DEFAULT 0,
                downloadedSize INTEGER NOT NULL DEFAULT 0,
                localPath TEXT,
                createdAt INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        createBackupLedgerTable(db)
        createChatSyncStateTable(db)
        createRecentOpenedFilesTable(db)
        createFtsTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createBackupLedgerTable(db)
        }
        if (oldVersion < 3) {
            runCatching { db.execSQL("ALTER TABLE drive_items ADD COLUMN colorKey TEXT") }
        }
        if (oldVersion < 4) {
            runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_file_id ON drive_items(telegramFileId)") }
            runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_thumb_id ON drive_items(thumbnailFileId)") }
            runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_thumb_unique ON drive_items(thumbnailRemoteUniqueId)") }
        }
        if (oldVersion < 5) {
            runCatching { db.execSQL("ALTER TABLE drive_items ADD COLUMN isPinnedOffline INTEGER NOT NULL DEFAULT 0") }
            createChatSyncStateTable(db)
        }
        if (oldVersion < 7) {
            runCatching { db.execSQL("ALTER TABLE drive_items ADD COLUMN caption TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE drive_items ADD COLUMN tags TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE drive_items ADD COLUMN fileExt TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_ext ON drive_items(fileExt)") }
            runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_drive_pinned ON drive_items(isPinnedOffline)") }
            createRecentOpenedFilesTable(db)
            runCatching { db.execSQL("DROP TABLE IF EXISTS drive_items_fts") }
            createFtsTable(db)
            rebuildFtsIndexLocked(db)
        }
        if (oldVersion < 8) {
            runCatching { db.execSQL("ALTER TABLE drive_items ADD COLUMN originalVirtualParentId TEXT NOT NULL DEFAULT ''") }
        }
    }

    private fun createRecentOpenedFilesTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS recent_opened_files (
                fileId INTEGER NOT NULL,
                parentChatId INTEGER NOT NULL,
                name TEXT NOT NULL,
                mimeType TEXT NOT NULL DEFAULT '',
                size INTEGER NOT NULL DEFAULT 0,
                thumbnailPath TEXT,
                openedAt INTEGER NOT NULL DEFAULT 0,
                resumePositionMs INTEGER NOT NULL DEFAULT 0,
                durationMs INTEGER NOT NULL DEFAULT 0,
                resumePage INTEGER NOT NULL DEFAULT 0,
                totalPages INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (fileId, parentChatId)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_recent_opened_at ON recent_opened_files(openedAt DESC)")
    }

    private fun createChatSyncStateTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS chat_sync_state (
                chatId INTEGER PRIMARY KEY NOT NULL,
                newestMessageId INTEGER NOT NULL DEFAULT 0,
                oldestMessageId INTEGER NOT NULL DEFAULT 0,
                fullSyncDone INTEGER NOT NULL DEFAULT 0,
                lastSyncedAt INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    private fun createFtsTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS drive_items_fts_map (
                    docid INTEGER PRIMARY KEY AUTOINCREMENT,
                    itemKey TEXT UNIQUE NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS drive_items_fts USING fts4(
                    itemKey,
                    name,
                    mimeType,
                    caption,
                    tags,
                    fileExt,
                    tokenize=unicode61
                )
                """.trimIndent()
            )
        }
    }

    internal fun ftsKey(id: Long, parentChatId: Long): String = "${parentChatId}_${id}"

    internal fun upsertFtsEntryLocked(
        db: SQLiteDatabase,
        id: Long,
        parentChatId: Long,
        name: String,
        mimeType: String,
        caption: String = "",
        tags: String = "",
        fileExt: String = ""
    ) {
        runCatching {
            val key = ftsKey(id, parentChatId)
            var existingDocId: Long? = null
            db.rawQuery(
                "SELECT docid FROM drive_items_fts_map WHERE itemKey = ? LIMIT 1",
                arrayOf(key)
            ).use { c ->
                if (c.moveToFirst()) existingDocId = c.getLong(0)
            }
            val docId = if (existingDocId != null) {
                db.delete("drive_items_fts", "docid = ?", arrayOf(existingDocId.toString()))
                existingDocId!!
            } else {
                val mapCv = ContentValues().apply { put("itemKey", key) }
                db.insert("drive_items_fts_map", null, mapCv)
            }
            if (docId > 0L) {
                val normalizedExt = fileExt.ifBlank { TelegramDriveFileUtils.extractExtension(name) }
                val bareTags = tags.replace("#", " ").trim()
                val cv = ContentValues().apply {
                    put("docid", docId)
                    put("itemKey", key)
                    put("name", name)
                    put("mimeType", mimeType)
                    put("caption", caption)
                    put("tags", "$tags $bareTags".trim())
                    put("fileExt", normalizedExt)
                }
                db.insert("drive_items_fts", null, cv)
            }
        }
    }

    internal fun deleteFtsEntryLocked(db: SQLiteDatabase, id: Long, parentChatId: Long) {
        runCatching {
            val key = ftsKey(id, parentChatId)
            var existingDocId: Long? = null
            db.rawQuery(
                "SELECT docid FROM drive_items_fts_map WHERE itemKey = ? LIMIT 1",
                arrayOf(key)
            ).use { c ->
                if (c.moveToFirst()) existingDocId = c.getLong(0)
            }
            existingDocId?.let { docId ->
                db.delete("drive_items_fts", "docid = ?", arrayOf(docId.toString()))
                db.delete("drive_items_fts_map", "docid = ?", arrayOf(docId.toString()))
            }
        }
    }

    internal fun deleteFtsByChatLocked(db: SQLiteDatabase, chatId: Long) {
        runCatching {
            val prefix = "${chatId}_%"
            db.execSQL(
                "DELETE FROM drive_items_fts WHERE docid IN (SELECT docid FROM drive_items_fts_map WHERE itemKey LIKE ?)",
                arrayOf(prefix)
            )
            db.delete("drive_items_fts_map", "itemKey LIKE ?", arrayOf(prefix))
        }
    }

    internal fun rebuildFtsIndexLocked(db: SQLiteDatabase) {
        runCatching {
            db.delete("drive_items_fts", null, null)
            db.delete("drive_items_fts_map", null, null)
            db.execSQL(
                """
                INSERT OR IGNORE INTO drive_items_fts_map(itemKey)
                SELECT parentChatId || '_' || id FROM drive_items
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO drive_items_fts(docid, itemKey, name, mimeType, caption, tags, fileExt)
                SELECT m.docid, m.itemKey, d.name, d.mimeType, COALESCE(d.caption, ''), COALESCE(d.tags, ''), COALESCE(d.fileExt, '')
                FROM drive_items d
                INNER JOIN drive_items_fts_map m ON m.itemKey = (d.parentChatId || '_' || d.id)
                """.trimIndent()
            )
        }
    }

    private fun createBackupLedgerTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS backed_up_files (
                fileHash TEXT PRIMARY KEY NOT NULL,
                localPath TEXT NOT NULL,
                fileName TEXT NOT NULL,
                fileSize INTEGER NOT NULL DEFAULT 0,
                chatId INTEGER NOT NULL DEFAULT 0,
                backedUpAt INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    fun notifyItemsChanged() {
        itemsRevision.value = itemsRevision.value + 1L
    }

    internal fun notifyTransfersChanged() {
        transfersRevision.value = transfersRevision.value + 1L
    }

    internal fun notifyRecentChanged() {
        recentRevision.value = recentRevision.value + 1L
    }


    fun insertItems(items: List<TelegramDriveEntity>) {
        if (items.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            items.forEach { raw ->
                val entity = normalizeEntityMetadata(raw)
                db.insertWithOnConflict(
                    "drive_items",
                    null,
                    entity.toContentValues(),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                upsertFtsEntryLocked(
                    db,
                    entity.id,
                    entity.parentChatId,
                    entity.name,
                    entity.mimeType,
                    entity.caption,
                    entity.tags,
                    entity.fileExt
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyItemsChanged()
    }

    fun insertItemsPreservingStarred(items: List<TelegramDriveEntity>, notify: Boolean = true) {
        if (items.isEmpty()) return
        synchronized(this) {
            val db = writableDatabase
            data class PreservedFields(
                val isStarred: Boolean,
                val localPath: String?,
                val thumbnailPath: String?,
                val isPinnedOffline: Boolean,
                val name: String,
                val mimeType: String,
                val caption: String,
                val tags: String,
                val fileExt: String
            )
            val existingByChat = hashMapOf<Long, MutableMap<Long, PreservedFields>>()
            val itemsByChat = items.groupBy { it.parentChatId }
            for ((cid, chatItems) in itemsByChat) {
                val map = HashMap<Long, PreservedFields>(chatItems.size)
                val distinctIds = chatItems.map { it.id }.distinct()
                for (idChunk in distinctIds.chunked(400)) {
                    val placeholders = idChunk.joinToString(",") { "?" }
                    val args = Array(idChunk.size + 1) { idx ->
                        if (idx == 0) cid.toString() else idChunk[idx - 1].toString()
                    }
                    db.rawQuery(
                        "SELECT id, isStarred, localPath, thumbnailPath, isPinnedOffline, name, mimeType, caption, tags, fileExt FROM drive_items WHERE parentChatId = ? AND id IN ($placeholders)",
                        args
                    ).use { c ->
                        while (c.moveToNext()) {
                            map[c.getLong(0)] = PreservedFields(
                                isStarred = c.getInt(1) != 0,
                                localPath = if (c.isNull(2)) null else c.getString(2),
                                thumbnailPath = if (c.isNull(3)) null else c.getString(3),
                                isPinnedOffline = c.getInt(4) != 0,
                                name = c.getString(5) ?: "",
                                mimeType = c.getString(6) ?: "",
                                caption = if (c.isNull(7)) "" else c.getString(7) ?: "",
                                tags = if (c.isNull(8)) "" else c.getString(8) ?: "",
                                fileExt = if (c.isNull(9)) "" else c.getString(9) ?: ""
                            )
                        }
                    }
                }
                existingByChat[cid] = map
            }
            db.beginTransaction()
            try {
                items.forEach { entity ->
                    val existing = existingByChat[entity.parentChatId]?.get(entity.id)
                    val normalized = normalizeEntityMetadata(entity)
                    val merged = if (existing != null) {
                        val incomingThumb = normalized.thumbnailPath?.takeIf { it.isNotEmpty() }
                        val prevThumb = existing.thumbnailPath?.takeIf { it.isNotEmpty() }
                        val incomingIsMini = incomingThumb != null && incomingThumb.substringAfterLast('/').startsWith("mini_")
                        val prevIsMini = prevThumb != null && prevThumb.substringAfterLast('/').startsWith("mini_")
                        // Never downgrade an existing crisp thumbnail to a blurry mini_ thumbnail during refresh
                        val bestThumb = when {
                            prevThumb != null && !prevIsMini && (incomingThumb == null || incomingIsMini) -> prevThumb
                            incomingThumb != null -> incomingThumb
                            else -> prevThumb
                        }
                        normalized.copy(
                            isStarred = existing.isStarred,
                            localPath = normalized.localPath?.takeIf { it.isNotEmpty() } ?: existing.localPath,
                            thumbnailPath = bestThumb,
                            isPinnedOffline = existing.isPinnedOffline || normalized.isPinnedOffline,
                            caption = normalized.caption.ifBlank { existing.caption },
                            tags = normalized.tags.ifBlank { existing.tags },
                            fileExt = normalized.fileExt.ifBlank { existing.fileExt }
                        )
                    } else {
                        normalized
                    }
                    db.insertWithOnConflict(
                        "drive_items",
                        null,
                        merged.toContentValues(),
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                    if (existing == null ||
                        existing.name != merged.name ||
                        existing.mimeType != merged.mimeType ||
                        existing.caption != merged.caption ||
                        existing.tags != merged.tags ||
                        existing.fileExt != merged.fileExt
                    ) {
                        upsertFtsEntryLocked(
                            db,
                            merged.id,
                            merged.parentChatId,
                            merged.name,
                            merged.mimeType,
                            merged.caption,
                            merged.tags,
                            merged.fileExt
                        )
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (notify) notifyItemsChanged()
    }

    @Synchronized
    fun syncVirtualFolders(folders: List<TelegramDriveEntity>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("drive_items", "isVirtual = 1", null)
            folders.forEach { entity ->
                db.insertWithOnConflict(
                    "drive_items",
                    null,
                    entity.toContentValues(),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyItemsChanged()
    }

    @Synchronized

    internal fun readDriveEntities(cursor: Cursor): List<TelegramDriveEntity> {
        val result = ArrayList<TelegramDriveEntity>(cursor.count.coerceAtLeast(0))
        while (cursor.moveToNext()) {
            result.add(readDriveEntity(cursor))
        }
        return result
    }

    internal fun readDriveEntity(c: Cursor): TelegramDriveEntity = TelegramDriveEntity(
        id = c.getLong(c.getColumnIndexOrThrow("id")),
        parentChatId = c.getLong(c.getColumnIndexOrThrow("parentChatId")),
        name = c.getString(c.getColumnIndexOrThrow("name")),
        size = c.getLong(c.getColumnIndexOrThrow("size")),
        mimeType = c.getString(c.getColumnIndexOrThrow("mimeType")),
        telegramFileId = c.getInt(c.getColumnIndexOrThrow("telegramFileId")),
        isFolder = c.getInt(c.getColumnIndexOrThrow("isFolder")) != 0,
        thumbnailPath = c.getStringOrNull("thumbnailPath"),
        localPath = c.getStringOrNull("localPath"),
        isStarred = c.getInt(c.getColumnIndexOrThrow("isStarred")) != 0,
        createdAt = c.getLong(c.getColumnIndexOrThrow("createdAt")),
        thumbnailFileId = c.getIntOrNull("thumbnailFileId"),
        remoteUniqueId = c.getStringOrNull("remoteUniqueId"),
        thumbnailRemoteUniqueId = c.getStringOrNull("thumbnailRemoteUniqueId"),
        splitGroupId = c.getStringOrNull("splitGroupId"),
        partIndex = c.getInt(c.getColumnIndexOrThrow("partIndex")),
        totalParts = c.getInt(c.getColumnIndexOrThrow("totalParts")),
        isVirtual = c.getInt(c.getColumnIndexOrThrow("isVirtual")) != 0,
        virtualId = c.getStringOrNull("virtualId"),
        virtualParentId = c.getStringOrNull("virtualParentId") ?: "0",
        isSecure = c.getInt(c.getColumnIndexOrThrow("isSecure")) != 0,
        isEncrypted = c.getInt(c.getColumnIndexOrThrow("isEncrypted")) != 0,
        colorKey = runCatching { c.getStringOrNull("colorKey") }.getOrNull(),
        isPinnedOffline = runCatching {
            val idx = c.getColumnIndex("isPinnedOffline")
            idx >= 0 && c.getInt(idx) != 0
        }.getOrDefault(false),
        caption = runCatching {
            val idx = c.getColumnIndex("caption")
            if (idx >= 0 && !c.isNull(idx)) c.getString(idx) else ""
        }.getOrDefault(""),
        tags = runCatching {
            val idx = c.getColumnIndex("tags")
            if (idx >= 0 && !c.isNull(idx)) c.getString(idx) else ""
        }.getOrDefault(""),
        fileExt = runCatching {
            val idx = c.getColumnIndex("fileExt")
            if (idx >= 0 && !c.isNull(idx)) c.getString(idx) else ""
        }.getOrDefault("")
    )

    internal fun normalizeEntityMetadata(entity: TelegramDriveEntity): TelegramDriveEntity {
        val cleanCap = TelegramDriveFileUtils.extractCleanCaption(entity.caption)
        val extractedTags = if (entity.tags.isNotBlank()) {
            entity.tags
        } else {
            TelegramDriveFileUtils.formatTagsForIndex(TelegramDriveFileUtils.extractHashtags(cleanCap))
        }
        val ext = if (entity.isFolder) {
            ""
        } else {
            entity.fileExt.ifBlank { TelegramDriveFileUtils.extractExtension(entity.name) }
        }
        return entity.copy(caption = cleanCap, tags = extractedTags, fileExt = ext)
    }

    internal fun readTransfer(c: Cursor): TelegramTransferInfo = TelegramTransferInfo(
        remoteUniqueId = c.getString(c.getColumnIndexOrThrow("remoteUniqueId")),
        fileId = c.getInt(c.getColumnIndexOrThrow("fileId")),
        fileName = c.getString(c.getColumnIndexOrThrow("fileName")),
        progress = c.getFloat(c.getColumnIndexOrThrow("progress")),
        isDownload = c.getInt(c.getColumnIndexOrThrow("isDownload")) != 0,
        status = c.getString(c.getColumnIndexOrThrow("status")),
        totalSize = c.getLong(c.getColumnIndexOrThrow("totalSize")),
        downloadedSize = c.getLong(c.getColumnIndexOrThrow("downloadedSize")),
        localPath = c.getStringOrNull("localPath"),
        createdAt = c.getLong(c.getColumnIndexOrThrow("createdAt"))
    )

    internal fun Cursor.getStringOrNull(column: String): String? {
        val idx = getColumnIndexOrThrow(column)
        return if (isNull(idx)) null else getString(idx)
    }

    internal fun Cursor.getIntOrNull(column: String): Int? {
        val idx = getColumnIndexOrThrow(column)
        return if (isNull(idx)) null else getInt(idx)
    }

    internal fun TelegramDriveEntity.toContentValues(): ContentValues = ContentValues().apply {
        put("id", id)
        put("parentChatId", parentChatId)
        put("name", name)
        put("size", size)
        put("mimeType", mimeType)
        put("telegramFileId", telegramFileId)
        put("isFolder", if (isFolder) 1 else 0)
        put("thumbnailPath", thumbnailPath)
        put("localPath", localPath)
        put("isStarred", if (isStarred) 1 else 0)
        put("createdAt", createdAt)
        if (thumbnailFileId != null) put("thumbnailFileId", thumbnailFileId) else putNull("thumbnailFileId")
        put("remoteUniqueId", remoteUniqueId)
        put("thumbnailRemoteUniqueId", thumbnailRemoteUniqueId)
        put("splitGroupId", splitGroupId)
        put("partIndex", partIndex)
        put("totalParts", totalParts)
        put("isVirtual", if (isVirtual) 1 else 0)
        put("virtualId", virtualId)
        put("virtualParentId", virtualParentId)
        put("isSecure", if (isSecure) 1 else 0)
        put("isEncrypted", if (isEncrypted) 1 else 0)
        if (colorKey != null) put("colorKey", colorKey) else putNull("colorKey")
        put("isPinnedOffline", if (isPinnedOffline) 1 else 0)
        put("caption", caption)
        put("tags", tags)
        put("fileExt", fileExt)
    }

    internal fun TelegramTransferInfo.toContentValues(): ContentValues = ContentValues().apply {
        put("remoteUniqueId", remoteUniqueId)
        put("fileId", fileId)
        put("fileName", fileName)
        put("progress", progress)
        put("isDownload", if (isDownload) 1 else 0)
        put("status", status)
        put("totalSize", totalSize)
        put("downloadedSize", downloadedSize)
        put("localPath", localPath)
        put("createdAt", createdAt)
    }


    companion object {
        private const val DB_NAME = "emre_telegram_drive.db"
        private const val DB_VERSION = 8
        const val TRASH_VIRTUAL_FOLDER_ID = "__tg_trash__"

        fun dbNameForAccount(accountId: String): String {
            if (accountId.isBlank() || accountId == TelegramAccountProfile.DEFAULT_ACCOUNT_ID) {
                return DB_NAME
            }
            val safe = accountId.replace(Regex("[^A-Za-z0-9_-]"), "_")
            return "emre_telegram_drive_${safe}.db"
        }
    }
}

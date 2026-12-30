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

    private val itemsRevision = MutableStateFlow(0L)
    private val transfersRevision = MutableStateFlow(0L)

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
            createFtsTable(db)
            rebuildFtsIndexLocked(db)
        } else if (oldVersion < 6) {
            createFtsTable(db)
            rebuildFtsIndexLocked(db)
        }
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
                    tokenize=unicode61
                )
                """.trimIndent()
            )
        }
    }

    private fun ftsKey(id: Long, parentChatId: Long): String = "${parentChatId}_${id}"

    private fun upsertFtsEntryLocked(db: SQLiteDatabase, id: Long, parentChatId: Long, name: String, mimeType: String) {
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
                val cv = ContentValues().apply {
                    put("docid", docId)
                    put("itemKey", key)
                    put("name", name)
                    put("mimeType", mimeType)
                }
                db.insert("drive_items_fts", null, cv)
            }
        }
    }

    private fun deleteFtsEntryLocked(db: SQLiteDatabase, id: Long, parentChatId: Long) {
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

    private fun deleteFtsByChatLocked(db: SQLiteDatabase, chatId: Long) {
        runCatching {
            val prefix = "${chatId}_%"
            db.execSQL(
                "DELETE FROM drive_items_fts WHERE docid IN (SELECT docid FROM drive_items_fts_map WHERE itemKey LIKE ?)",
                arrayOf(prefix)
            )
            db.delete("drive_items_fts_map", "itemKey LIKE ?", arrayOf(prefix))
        }
    }

    private fun rebuildFtsIndexLocked(db: SQLiteDatabase) {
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
                INSERT INTO drive_items_fts(docid, itemKey, name, mimeType)
                SELECT m.docid, m.itemKey, d.name, d.mimeType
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

    private fun notifyTransfersChanged() {
        transfersRevision.value = transfersRevision.value + 1L
    }

    // ---- Drive Items ----

    fun observeItems(chatId: Long, virtualParentId: String = "0"): Flow<List<TelegramDriveEntity>> =
        itemsRevision.map { getItemsSync(chatId, virtualParentId) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeSearchGlobal(
        query: String,
        chatIdFilter: Long? = null,
        virtualParentFilter: String? = null
    ): Flow<List<TelegramDriveEntity>> =
        itemsRevision.map { searchGlobalSync(query, chatIdFilter, virtualParentFilter) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeAllFiles(): Flow<List<TelegramDriveEntity>> =
        itemsRevision.map { getAllFilesSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeAllFolders(): Flow<List<TelegramDriveEntity>> =
        itemsRevision.map { getAllFoldersSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeStarredItems(): Flow<List<TelegramDriveEntity>> =
        itemsRevision.map { getStarredItemsSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeCloudFileTypeStats(): Flow<List<CloudFileTypeStat>> =
        itemsRevision.map { getCloudFileTypeStatsSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeFolderStats(): Flow<Map<String, TelegramFolderStats>> =
        itemsRevision.map { getFolderStatsSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeHomeSummary(): Flow<TelegramHomeSummary> =
        itemsRevision.map { getHomeSummarySync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeRecentFiles(limit: Int = 60): Flow<List<TelegramDriveEntity>> =
        itemsRevision.map { getRecentFilesSync(limit) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeBackedUpFileCount(): Flow<Int> =
        itemsRevision.map { getBackedUpFileCountSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun getItemsSync(chatId: Long, virtualParentId: String = "0"): List<TelegramDriveEntity> {
        val db = readableDatabase
        val cursor = db.rawQuery(
            """
            SELECT * FROM drive_items
            WHERE parentChatId = ? AND virtualParentId = ? AND (splitGroupId IS NULL OR partIndex = 0)
            ORDER BY isFolder DESC, createdAt DESC
            """.trimIndent(),
            arrayOf(chatId.toString(), virtualParentId)
        )
        return cursor.use { readDriveEntities(it) }
    }

    fun getItemsByVirtualParentSync(virtualParentId: String): List<TelegramDriveEntity> {
        val db = readableDatabase
        val cursor = db.rawQuery(
            "SELECT * FROM drive_items WHERE virtualParentId = ? ORDER BY isFolder DESC, createdAt DESC",
            arrayOf(virtualParentId)
        )
        return cursor.use { readDriveEntities(it) }
    }

    fun getSplitPartsSync(splitGroupId: String): List<TelegramDriveEntity> {
        val db = readableDatabase
        val cursor = db.rawQuery(
            "SELECT * FROM drive_items WHERE splitGroupId = ? ORDER BY partIndex ASC",
            arrayOf(splitGroupId)
        )
        return cursor.use { readDriveEntities(it) }
    }

    fun searchGlobalSync(
        query: String,
        chatIdFilter: Long? = null,
        virtualParentFilter: String? = null
    ): List<TelegramDriveEntity> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val db = readableDatabase
        val scopeWhere = buildString {
            if (chatIdFilter != null && chatIdFilter != 0L) {
                append(" AND d.parentChatId = ?")
                if (!virtualParentFilter.isNullOrEmpty()) {
                    append(" AND d.virtualParentId = ?")
                }
            }
        }
        val scopeArgs = buildList {
            if (chatIdFilter != null && chatIdFilter != 0L) {
                add(chatIdFilter.toString())
                if (!virtualParentFilter.isNullOrEmpty()) {
                    add(virtualParentFilter)
                }
            }
        }

        val tokens = trimmed.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
        if (tokens.isNotEmpty()) {
            val ftsMatch = tokens.joinToString(" ") { "${it}*" }
            val ftsResults = runCatching {
                val args = arrayOf(ftsMatch) + scopeArgs.toTypedArray()
                val c = db.rawQuery(
                    """
                    SELECT d.* FROM drive_items d
                    INNER JOIN drive_items_fts f ON f.itemKey = (d.parentChatId || '_' || d.id)
                    WHERE drive_items_fts MATCH ? AND (d.splitGroupId IS NULL OR d.partIndex = 0)$scopeWhere
                    ORDER BY d.isFolder DESC, d.createdAt DESC
                    """.trimIndent(),
                    args
                )
                c.use { readDriveEntities(it) }
            }.getOrNull()
            if (!ftsResults.isNullOrEmpty()) return ftsResults
        }

        val likeArgs = arrayOf("%$trimmed%") + scopeArgs.toTypedArray()
        val cursor = db.rawQuery(
            """
            SELECT d.* FROM drive_items d
            WHERE d.name LIKE ? AND (d.splitGroupId IS NULL OR d.partIndex = 0)$scopeWhere
            ORDER BY d.isFolder DESC, d.createdAt DESC
            """.trimIndent(),
            likeArgs
        )
        return cursor.use { readDriveEntities(it) }
    }

    fun getAllFoldersSync(): List<TelegramDriveEntity> {
        val db = readableDatabase
        val cursor = db.rawQuery(
            """
            SELECT * FROM drive_items
            WHERE isFolder = 1
            ORDER BY isVirtual ASC, name COLLATE NOCASE ASC
            """.trimIndent(),
            null
        )
        return cursor.use { readDriveEntities(it) }
    }

    fun getAllFilesSync(): List<TelegramDriveEntity> {
        val db = readableDatabase
        val cursor = db.rawQuery(
            """
            SELECT * FROM drive_items
            WHERE isFolder = 0 AND (splitGroupId IS NULL OR partIndex = 0)
            ORDER BY createdAt DESC
            """.trimIndent(),
            null
        )
        return cursor.use { readDriveEntities(it) }
    }

    fun getStarredItemsSync(): List<TelegramDriveEntity> {
        val db = readableDatabase
        val cursor = db.rawQuery(
            """
            SELECT * FROM drive_items
            WHERE isStarred = 1 AND (splitGroupId IS NULL OR partIndex = 0)
            ORDER BY isFolder DESC, createdAt DESC
            """.trimIndent(),
            null
        )
        return cursor.use { readDriveEntities(it) }
    }

    fun getItemById(id: Long, parentChatId: Long): TelegramDriveEntity? {
        val db = readableDatabase
        val cursor = db.rawQuery(
            "SELECT * FROM drive_items WHERE id = ? AND parentChatId = ? LIMIT 1",
            arrayOf(id.toString(), parentChatId.toString())
        )
        return cursor.use { if (it.moveToFirst()) readDriveEntity(it) else null }
    }

    fun getVirtualFolderById(virtualId: String): TelegramDriveEntity? {
        val db = readableDatabase
        val cursor = db.rawQuery(
            "SELECT * FROM drive_items WHERE isVirtual = 1 AND virtualId = ? LIMIT 1",
            arrayOf(virtualId)
        )
        return cursor.use { if (it.moveToFirst()) readDriveEntity(it) else null }
    }

    @Synchronized
    fun insertItems(items: List<TelegramDriveEntity>) {
        if (items.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            items.forEach { entity ->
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
                val mimeType: String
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
                        "SELECT id, isStarred, localPath, thumbnailPath, isPinnedOffline, name, mimeType FROM drive_items WHERE parentChatId = ? AND id IN ($placeholders)",
                        args
                    ).use { c ->
                        while (c.moveToNext()) {
                            map[c.getLong(0)] = PreservedFields(
                                isStarred = c.getInt(1) != 0,
                                localPath = if (c.isNull(2)) null else c.getString(2),
                                thumbnailPath = if (c.isNull(3)) null else c.getString(3),
                                isPinnedOffline = c.getInt(4) != 0,
                                name = c.getString(5) ?: "",
                                mimeType = c.getString(6) ?: ""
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
                    val merged = if (existing != null) {
                        val incomingThumb = entity.thumbnailPath?.takeIf { it.isNotEmpty() }
                        val prevThumb = existing.thumbnailPath?.takeIf { it.isNotEmpty() }
                        val incomingIsMini = incomingThumb != null && incomingThumb.substringAfterLast('/').startsWith("mini_")
                        val prevIsMini = prevThumb != null && prevThumb.substringAfterLast('/').startsWith("mini_")
                        // Never downgrade an existing crisp thumbnail to a blurry mini_ thumbnail during refresh
                        val bestThumb = when {
                            prevThumb != null && !prevIsMini && (incomingThumb == null || incomingIsMini) -> prevThumb
                            incomingThumb != null -> incomingThumb
                            else -> prevThumb
                        }
                        entity.copy(
                            isStarred = existing.isStarred,
                            localPath = entity.localPath?.takeIf { it.isNotEmpty() } ?: existing.localPath,
                            thumbnailPath = bestThumb,
                            isPinnedOffline = existing.isPinnedOffline
                        )
                    } else {
                        entity
                    }
                    db.insertWithOnConflict(
                        "drive_items",
                        null,
                        merged.toContentValues(),
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                    if (existing == null || existing.name != merged.name || existing.mimeType != merged.mimeType) {
                        upsertFtsEntryLocked(db, merged.id, merged.parentChatId, merged.name, merged.mimeType)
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
    fun updateStarred(id: Long, parentChatId: Long, starred: Boolean) {
        val cv = ContentValues().apply { put("isStarred", if (starred) 1 else 0) }
        writableDatabase.update(
            "drive_items",
            cv,
            "id = ? AND parentChatId = ?",
            arrayOf(id.toString(), parentChatId.toString())
        )
        notifyItemsChanged()
    }

    @Synchronized
    fun updatePinnedOffline(id: Long, parentChatId: Long, pinned: Boolean) {
        val cv = ContentValues().apply { put("isPinnedOffline", if (pinned) 1 else 0) }
        writableDatabase.update(
            "drive_items",
            cv,
            "id = ? AND parentChatId = ?",
            arrayOf(id.toString(), parentChatId.toString())
        )
        notifyItemsChanged()
    }

    fun getPinnedOfflinePathsSync(): Set<String> {
        val result = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT localPath, thumbnailPath FROM drive_items WHERE isPinnedOffline = 1",
            null
        ).use { c ->
            while (c.moveToNext()) {
                if (!c.isNull(0)) c.getString(0)?.takeIf { it.isNotBlank() }?.let(result::add)
                if (!c.isNull(1)) c.getString(1)?.takeIf { it.isNotBlank() }?.let(result::add)
            }
        }
        return result
    }

    fun getChatSyncState(chatId: Long): TelegramChatSyncState? {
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

    @Synchronized
    fun upsertChatSyncState(
        chatId: Long,
        newestMessageId: Long,
        oldestMessageId: Long,
        fullSyncDone: Boolean
    ) {
        val cv = ContentValues().apply {
            put("chatId", chatId)
            put("newestMessageId", newestMessageId)
            put("oldestMessageId", oldestMessageId)
            put("fullSyncDone", if (fullSyncDone) 1 else 0)
            put("lastSyncedAt", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("chat_sync_state", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun renameItem(id: Long, parentChatId: Long, newName: String) {
        val db = writableDatabase
        val cv = ContentValues().apply { put("name", newName) }
        db.update(
            "drive_items",
            cv,
            "id = ? AND parentChatId = ?",
            arrayOf(id.toString(), parentChatId.toString())
        )
        val mime = getItemById(id, parentChatId)?.mimeType ?: ""
        upsertFtsEntryLocked(db, id, parentChatId, newName, mime)
        notifyItemsChanged()
    }

    @Synchronized
    fun updateVirtualParent(messageId: Long, virtualParentId: String) {
        val cv = ContentValues().apply { put("virtualParentId", virtualParentId) }
        writableDatabase.update("drive_items", cv, "id = ? AND isFolder = 0", arrayOf(messageId.toString()))
        notifyItemsChanged()
    }

    @Synchronized
    fun resetAllFileVirtualParents() {
        val cv = ContentValues().apply { put("virtualParentId", "0") }
        writableDatabase.update("drive_items", cv, "isFolder = 0", null)
        notifyItemsChanged()
    }

    @Synchronized
    fun updateLocalPathByUniqueId(uniqueId: String, localPath: String?, notify: Boolean = true) {
        if (uniqueId.isEmpty()) return
        val cv = ContentValues().apply {
            if (localPath == null) putNull("localPath") else put("localPath", localPath)
        }
        val rows = writableDatabase.update("drive_items", cv, "remoteUniqueId = ?", arrayOf(uniqueId))
        if (rows > 0 && notify) notifyItemsChanged()
    }

    @Synchronized
    fun updateThumbnailPathByUniqueId(uniqueId: String, thumbnailPath: String?, notify: Boolean = true) {
        if (uniqueId.isEmpty()) return
        val cv = ContentValues().apply {
            if (thumbnailPath == null) putNull("thumbnailPath") else put("thumbnailPath", thumbnailPath)
        }
        val rows = writableDatabase.update("drive_items", cv, "thumbnailRemoteUniqueId = ?", arrayOf(uniqueId))
        if (rows > 0 && notify) notifyItemsChanged()
    }

    @Synchronized
    fun updateLocalPathByFileId(fileId: Int, localPath: String?, notify: Boolean = true) {
        if (fileId <= 0) return
        val cv = ContentValues().apply {
            if (localPath == null) putNull("localPath") else put("localPath", localPath)
        }
        val rows = writableDatabase.update("drive_items", cv, "telegramFileId = ?", arrayOf(fileId.toString()))
        if (rows > 0 && notify) notifyItemsChanged()
    }

    @Synchronized
    fun updateThumbnailPathByFileId(fileId: Int, thumbnailPath: String?, notify: Boolean = true) {
        if (fileId <= 0) return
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
    @Synchronized
    fun updateDownloadedFilePaths(
        fileId: Int,
        uniqueId: String,
        path: String,
        notify: Boolean = false
    ) {
        if (path.isEmpty() || (fileId <= 0 && uniqueId.isEmpty())) return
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
    fun updateDownloadedFilePathsBatch(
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

    @Synchronized
    fun clearAllLocalPaths() {
        val cv = ContentValues().apply { putNull("localPath") }
        writableDatabase.update("drive_items", cv, null, null)
        notifyItemsChanged()
    }

    @Synchronized
    fun clearAllThumbnailPaths() {
        val cv = ContentValues().apply { putNull("thumbnailPath") }
        writableDatabase.update("drive_items", cv, null, null)
        notifyItemsChanged()
    }

    @Synchronized
    fun deleteItemCompletely(id: Long, parentChatId: Long) {
        val db = writableDatabase
        db.delete(
            "drive_items",
            "id = ? AND parentChatId = ?",
            arrayOf(id.toString(), parentChatId.toString())
        )
        deleteFtsEntryLocked(db, id, parentChatId)
        notifyItemsChanged()
    }

    @Synchronized
    fun deleteItemsByIds(chatId: Long, messageIds: LongArray) {
        if (messageIds.isEmpty()) return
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

    @Synchronized
    fun deleteItemsByChat(chatId: Long) {
        val db = writableDatabase
        db.delete("drive_items", "parentChatId = ?", arrayOf(chatId.toString()))
        deleteFtsByChatLocked(db, chatId)
        runCatching { db.delete("chat_sync_state", "chatId = ?", arrayOf(chatId.toString())) }
        notifyItemsChanged()
    }

    @Synchronized
    fun deleteFilesByChatNotInList(chatId: Long, keepIds: List<Long>) {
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

    fun clearAllDriveItems() {
        synchronized(this) {
            val db = writableDatabase
            db.delete("drive_items", null, null)
            runCatching { db.delete("drive_items_fts", null, null) }
            runCatching { db.delete("drive_items_fts_map", null, null) }
        }
        notifyItemsChanged()
    }

    fun getCloudFileTypeStatsSync(): List<CloudFileTypeStat> {
        val files = getAllFilesSync()
        val totals = linkedMapOf<TelegramFileCategory, Pair<Long, Int>>()
        files.forEach { entity ->
            val cat = TelegramDriveFileUtils.classifyFileCategory(entity.name, entity.mimeType)
            val prev = totals[cat] ?: (0L to 0)
            totals[cat] = (prev.first + entity.size) to (prev.second + 1)
        }
        return totals.entries
            .map { (cat, pair) -> CloudFileTypeStat(cat.label, pair.first, pair.second) }
            .sortedByDescending { it.totalSize }
    }

    fun getRecentFilesSync(limit: Int = 60): List<TelegramDriveEntity> {
        val db = readableDatabase
        val cursor = db.rawQuery(
            """
            SELECT * FROM drive_items
            WHERE isFolder = 0 AND (splitGroupId IS NULL OR partIndex = 0)
            ORDER BY createdAt DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.coerceAtLeast(1).toString())
        )
        return cursor.use { readDriveEntities(it) }
    }

    fun getHomeSummarySync(): TelegramHomeSummary {
        val db = readableDatabase
        var totalFiles = 0
        var totalBytes = 0L
        val counts = HashMap<TelegramFileCategory, Int>()
        val bytes = HashMap<TelegramFileCategory, Long>()
        db.rawQuery(
            """
            SELECT name, mimeType, size FROM drive_items
            WHERE isFolder = 0 AND (splitGroupId IS NULL OR partIndex = 0)
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: ""
                val mime = c.getString(1) ?: ""
                val sz = c.getLong(2)
                totalFiles++
                totalBytes += sz
                val cat = TelegramDriveFileUtils.classifyFileCategory(name, mime)
                counts[cat] = (counts[cat] ?: 0) + 1
                bytes[cat] = (bytes[cat] ?: 0L) + sz
            }
        }
        val map = HashMap<TelegramFileCategory, TelegramFolderStats>(counts.size)
        counts.forEach { (cat, cnt) ->
            map[cat] = TelegramFolderStats(itemCount = cnt, totalBytes = bytes[cat] ?: 0L)
        }
        return TelegramHomeSummary(
            totalFiles = totalFiles,
            totalBytes = totalBytes,
            categoryCounts = map
        )
    }

    fun getFolderStatsSync(): Map<String, TelegramFolderStats> {
        val db = readableDatabase
        val result = hashMapOf<String, TelegramFolderStats>()

        // Channel / chat folders: SQL GROUP BY (zero file objects loaded into RAM)
        db.rawQuery(
            """
            SELECT parentChatId, COUNT(*), COALESCE(SUM(size), 0)
            FROM drive_items
            WHERE isFolder = 0 AND (splitGroupId IS NULL OR partIndex = 0)
            GROUP BY parentChatId
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                result["chat:${c.getLong(0)}"] = TelegramFolderStats(
                    itemCount = c.getInt(1),
                    totalBytes = c.getLong(2)
                )
            }
        }

        // Virtual folders: SQL GROUP BY direct files + lightweight recursive folder rollup
        val directVirtual = hashMapOf<String, TelegramFolderStats>()
        db.rawQuery(
            """
            SELECT virtualParentId, COUNT(*), COALESCE(SUM(size), 0)
            FROM drive_items
            WHERE isFolder = 0 AND virtualParentId != '0' AND (splitGroupId IS NULL OR partIndex = 0)
            GROUP BY virtualParentId
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                val vp = c.getString(0) ?: continue
                directVirtual[vp] = TelegramFolderStats(
                    itemCount = c.getInt(1),
                    totalBytes = c.getLong(2)
                )
            }
        }

        val virtualFolders = mutableListOf<Pair<String, String>>()
        db.rawQuery(
            "SELECT virtualId, virtualParentId FROM drive_items WHERE isFolder = 1 AND isVirtual = 1 AND virtualId IS NOT NULL",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val vid = c.getString(0)
                if (!vid.isNullOrBlank()) {
                    virtualFolders.add(vid to (c.getString(1) ?: "0"))
                }
            }
        }
        val childVirtualFolders = virtualFolders.groupBy({ it.second }, { it.first })
        val memo = hashMapOf<String, TelegramFolderStats>()
        fun computeVirtual(vId: String, visiting: MutableSet<String>): TelegramFolderStats {
            memo[vId]?.let { return it }
            if (!visiting.add(vId)) return TelegramFolderStats()
            val direct = directVirtual[vId]
            var count = direct?.itemCount ?: 0
            var bytes = direct?.totalBytes ?: 0L
            childVirtualFolders[vId].orEmpty().forEach { subId ->
                val subStats = computeVirtual(subId, visiting)
                count += 1 + subStats.itemCount
                bytes += subStats.totalBytes
            }
            visiting.remove(vId)
            return TelegramFolderStats(count, bytes).also { memo[vId] = it }
        }
        virtualFolders.forEach { (vId, _) ->
            result["vf:$vId"] = computeVirtual(vId, hashSetOf())
        }
        return result
    }

    @Synchronized
    fun updateFolderColor(id: Long, parentChatId: Long, colorKey: String?) {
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

    // ---- Transfers ----

    fun observeTransfers(): Flow<List<TelegramTransferInfo>> =
        transfersRevision.map { getAllTransfersSync() }.flowOn(Dispatchers.IO)

    fun getAllTransfersSync(): List<TelegramTransferInfo> {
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

    fun getTransferByUniqueId(remoteUniqueId: String): TelegramTransferInfo? {
        val cursor = readableDatabase.rawQuery(
            "SELECT * FROM transfers WHERE remoteUniqueId = ? LIMIT 1",
            arrayOf(remoteUniqueId)
        )
        return cursor.use { if (it.moveToFirst()) readTransfer(it) else null }
    }

    fun getTransferByFileId(fileId: Int): TelegramTransferInfo? {
        if (fileId == 0) return null
        val cursor = readableDatabase.rawQuery(
            "SELECT * FROM transfers WHERE fileId = ? LIMIT 1",
            arrayOf(fileId.toString())
        )
        return cursor.use { if (it.moveToFirst()) readTransfer(it) else null }
    }

    fun getTransferByLocalPath(localPath: String): TelegramTransferInfo? {
        if (localPath.isEmpty()) return null
        val cursor = readableDatabase.rawQuery(
            "SELECT * FROM transfers WHERE localPath = ? LIMIT 1",
            arrayOf(localPath)
        )
        return cursor.use { if (it.moveToFirst()) readTransfer(it) else null }
    }

    @Synchronized
    fun insertTransfer(info: TelegramTransferInfo) {
        writableDatabase.insertWithOnConflict(
            "transfers",
            null,
            info.toContentValues(),
            SQLiteDatabase.CONFLICT_REPLACE
        )
        notifyTransfersChanged()
    }

    @Synchronized
    fun updateTransferProgress(
        remoteUniqueId: String,
        progress: Float,
        status: String,
        downloadedSize: Long? = null
    ) {
        val cv = ContentValues().apply {
            put("progress", progress.coerceIn(0f, 1f))
            put("status", status)
            if (downloadedSize != null) put("downloadedSize", downloadedSize)
        }
        val rows = writableDatabase.update("transfers", cv, "remoteUniqueId = ?", arrayOf(remoteUniqueId))
        if (rows > 0) notifyTransfersChanged()
    }

    @Synchronized
    fun migrateTransferUniqueId(oldId: String, newUniqueId: String, newFileId: Int, localPath: String?) {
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

    @Synchronized
    fun deleteTransfer(remoteUniqueId: String) {
        writableDatabase.delete("transfers", "remoteUniqueId = ?", arrayOf(remoteUniqueId))
        notifyTransfersChanged()
    }

    @Synchronized
    fun clearCompletedTransfers() {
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

    private fun readDriveEntities(cursor: Cursor): List<TelegramDriveEntity> {
        val result = ArrayList<TelegramDriveEntity>(cursor.count.coerceAtLeast(0))
        while (cursor.moveToNext()) {
            result.add(readDriveEntity(cursor))
        }
        return result
    }

    private fun readDriveEntity(c: Cursor): TelegramDriveEntity = TelegramDriveEntity(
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
        }.getOrDefault(false)
    )

    private fun readTransfer(c: Cursor): TelegramTransferInfo = TelegramTransferInfo(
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

    private fun Cursor.getStringOrNull(column: String): String? {
        val idx = getColumnIndexOrThrow(column)
        return if (isNull(idx)) null else getString(idx)
    }

    private fun Cursor.getIntOrNull(column: String): Int? {
        val idx = getColumnIndexOrThrow(column)
        return if (isNull(idx)) null else getInt(idx)
    }

    private fun TelegramDriveEntity.toContentValues(): ContentValues = ContentValues().apply {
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
    }

    private fun TelegramTransferInfo.toContentValues(): ContentValues = ContentValues().apply {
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

    // ---- Auto-Backup Deduplication Ledger ----

    fun isFileBackedUpSync(fileHash: String): Boolean {
        if (fileHash.isBlank()) return false
        val cursor = readableDatabase.rawQuery(
            "SELECT 1 FROM backed_up_files WHERE fileHash = ? LIMIT 1",
            arrayOf(fileHash)
        )
        return cursor.use { it.moveToFirst() }
    }

    @Synchronized
    fun markFileBackedUp(
        fileHash: String,
        localPath: String,
        fileName: String,
        fileSize: Long,
        chatId: Long
    ) {
        if (fileHash.isBlank()) return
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

    fun getBackedUpFileCountSync(): Int {
        val cursor = readableDatabase.rawQuery("SELECT COUNT(*) FROM backed_up_files", null)
        return cursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    fun getAllBackedUpFilesSync(): List<TelegramBackedUpFile> {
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

    @Synchronized
    fun deleteBackedUpEntry(fileHash: String) {
        writableDatabase.delete("backed_up_files", "fileHash = ?", arrayOf(fileHash))
        notifyItemsChanged()
    }

    @Synchronized
    fun clearBackupLedger() {
        writableDatabase.delete("backed_up_files", null, null)
        notifyItemsChanged()
    }

    /**
     * Keeps transfer history bounded so completed/failed rows do not accumulate indefinitely.
     */
    @Synchronized
    fun pruneOldTransfers(keepLatest: Int = 100) {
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
    fun compactStorage() {
        runCatching {
            pruneOldTransfers(100)
            writableDatabase.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { }
            writableDatabase.execSQL("VACUUM")
        }
    }

    companion object {
        private const val DB_NAME = "emre_telegram_drive.db"
        private const val DB_VERSION = 6

        fun dbNameForAccount(accountId: String): String {
            if (accountId.isBlank() || accountId == TelegramAccountProfile.DEFAULT_ACCOUNT_ID) {
                return DB_NAME
            }
            val safe = accountId.replace(Regex("[^A-Za-z0-9_-]"), "_")
            return "emre_telegram_drive_${safe}.db"
        }
    }
}

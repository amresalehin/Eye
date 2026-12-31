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

// ---- Drive Items ----

fun TelegramDriveDatabase.observeItems(chatId: Long, virtualParentId: String = "0"): Flow<List<TelegramDriveEntity>> =
    itemsRevision.map { getItemsSync(chatId, virtualParentId) }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.observeSearchGlobal(
    query: String,
    chatIdFilter: Long? = null,
    virtualParentFilter: String? = null,
    extFilter: String? = null,
    minSizeBytes: Long? = null,
    maxSizeBytes: Long? = null
): Flow<List<TelegramDriveEntity>> =
    itemsRevision.map {
        searchGlobalSync(query, chatIdFilter, virtualParentFilter, extFilter, minSizeBytes, maxSizeBytes)
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.observeRecentOpenedFiles(limit: Int = 15): Flow<List<TelegramRecentFile>> =
    recentRevision.map { getRecentOpenedFilesSync(limit) }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.observeAllFiles(): Flow<List<TelegramDriveEntity>> =
    itemsRevision.map { getAllFilesSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.observeAllFolders(): Flow<List<TelegramDriveEntity>> =
    itemsRevision.map { getAllFoldersSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.observeStarredItems(): Flow<List<TelegramDriveEntity>> =
    itemsRevision.map { getStarredItemsSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.observeCloudFileTypeStats(): Flow<List<CloudFileTypeStat>> =
    itemsRevision.map { getCloudFileTypeStatsSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.observeFolderStats(): Flow<Map<String, TelegramFolderStats>> =
    itemsRevision.map { getFolderStatsSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.observeHomeSummary(): Flow<TelegramHomeSummary> =
    itemsRevision.map { getHomeSummarySync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.observeRecentFiles(limit: Int = 60): Flow<List<TelegramDriveEntity>> =
    itemsRevision.map { getRecentFilesSync(limit) }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.observeBackedUpFileCount(): Flow<Int> =
    itemsRevision.map { getBackedUpFileCountSync() }.distinctUntilChanged().flowOn(Dispatchers.IO)

fun TelegramDriveDatabase.getItemsSync(chatId: Long, virtualParentId: String = "0"): List<TelegramDriveEntity> {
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

fun TelegramDriveDatabase.getItemsByVirtualParentSync(virtualParentId: String): List<TelegramDriveEntity> {
    val db = readableDatabase
    val cursor = db.rawQuery(
        "SELECT * FROM drive_items WHERE virtualParentId = ? ORDER BY isFolder DESC, createdAt DESC",
        arrayOf(virtualParentId)
    )
    return cursor.use { readDriveEntities(it) }
}

fun TelegramDriveDatabase.getSplitPartsSync(splitGroupId: String): List<TelegramDriveEntity> {
    val db = readableDatabase
    val cursor = db.rawQuery(
        "SELECT * FROM drive_items WHERE splitGroupId = ? ORDER BY partIndex ASC",
        arrayOf(splitGroupId)
    )
    return cursor.use { readDriveEntities(it) }
}

fun TelegramDriveDatabase.searchGlobalSync(
    query: String,
    chatIdFilter: Long? = null,
    virtualParentFilter: String? = null,
    extFilter: String? = null,
    minSizeBytes: Long? = null,
    maxSizeBytes: Long? = null
): List<TelegramDriveEntity> {
    val spec = TelegramDriveFileUtils.parseSearchQuery(query)
    val effectiveExt = (extFilter?.trim()?.removePrefix(".")?.lowercase()?.takeIf { it.isNotEmpty() })
        ?: spec.extension
    val effectiveMin = listOfNotNull(minSizeBytes, spec.minSizeBytes).maxOrNull()
    val effectiveMax = listOfNotNull(maxSizeBytes, spec.maxSizeBytes).minOrNull()

    if (spec.isEmpty && effectiveExt == null && effectiveMin == null && effectiveMax == null) {
        return emptyList()
    }

    val db = readableDatabase
    val filterWhere = StringBuilder()
    val filterArgs = mutableListOf<String>()

    if (chatIdFilter != null && chatIdFilter != 0L) {
        filterWhere.append(" AND d.parentChatId = ?")
        filterArgs.add(chatIdFilter.toString())
        if (!virtualParentFilter.isNullOrEmpty()) {
            filterWhere.append(" AND d.virtualParentId = ?")
            filterArgs.add(virtualParentFilter)
        }
    }
    if (!effectiveExt.isNullOrBlank()) {
        filterWhere.append(" AND (LOWER(d.fileExt) = ? OR LOWER(d.name) LIKE ?)")
        filterArgs.add(effectiveExt)
        filterArgs.add("%.$effectiveExt")
    }
    if (effectiveMin != null) {
        filterWhere.append(" AND d.isFolder = 0 AND d.size >= ?")
        filterArgs.add(effectiveMin.toString())
    }
    if (effectiveMax != null) {
        filterWhere.append(" AND d.isFolder = 0 AND d.size <= ?")
        filterArgs.add(effectiveMax.toString())
    }
    spec.tags.forEach { tag ->
        filterWhere.append(" AND (LOWER(d.tags) LIKE ? OR LOWER(d.caption) LIKE ?)")
        filterArgs.add("%#$tag%")
        filterArgs.add("%#$tag%")
    }

    val textTokens = spec.textTerms
        .flatMap { it.split(Regex("[^\\p{L}\\p{N}_]+")) }
        .filter { it.isNotBlank() }

    // Structured-only query (e.g., `#invoice`, `ext:pdf`, `size:>10mb` with no free text)
    if (textTokens.isEmpty()) {
        val cursor = db.rawQuery(
            """
            SELECT d.* FROM drive_items d
            WHERE (d.splitGroupId IS NULL OR d.partIndex = 0)$filterWhere
            ORDER BY d.isFolder DESC, d.createdAt DESC
            """.trimIndent(),
            filterArgs.toTypedArray()
        )
        return cursor.use { readDriveEntities(it) }
    }

    val ftsMatch = textTokens.joinToString(" ") { "${it}*" }
    val ftsResults = runCatching {
        val args = arrayOf(ftsMatch) + filterArgs.toTypedArray()
        val c = db.rawQuery(
            """
            SELECT d.* FROM drive_items d
            INNER JOIN drive_items_fts f ON f.itemKey = (d.parentChatId || '_' || d.id)
            WHERE drive_items_fts MATCH ? AND (d.splitGroupId IS NULL OR d.partIndex = 0)$filterWhere
            ORDER BY d.isFolder DESC, d.createdAt DESC
            """.trimIndent(),
            args
        )
        c.use { readDriveEntities(it) }
    }.getOrNull()
    if (!ftsResults.isNullOrEmpty()) return ftsResults

    // LIKE fallback across name, caption, tags, fileExt
    val likeWhere = StringBuilder()
    val likeArgs = mutableListOf<String>()
    spec.textTerms.forEach { term ->
        val pat = "%$term%"
        likeWhere.append(" AND (d.name LIKE ? OR d.caption LIKE ? OR d.tags LIKE ? OR d.fileExt LIKE ?)")
        likeArgs.add(pat)
        likeArgs.add(pat)
        likeArgs.add(pat)
        likeArgs.add(pat)
    }
    val cursor = db.rawQuery(
        """
        SELECT d.* FROM drive_items d
        WHERE (d.splitGroupId IS NULL OR d.partIndex = 0)$likeWhere$filterWhere
        ORDER BY d.isFolder DESC, d.createdAt DESC
        """.trimIndent(),
        (likeArgs + filterArgs).toTypedArray()
    )
    return cursor.use { readDriveEntities(it) }
}

fun TelegramDriveDatabase.getAllFoldersSync(): List<TelegramDriveEntity> {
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

fun TelegramDriveDatabase.getAllFilesSync(): List<TelegramDriveEntity> {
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

fun TelegramDriveDatabase.getStarredItemsSync(): List<TelegramDriveEntity> {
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

fun TelegramDriveDatabase.getItemById(id: Long, parentChatId: Long): TelegramDriveEntity? {
    val db = readableDatabase
    val cursor = db.rawQuery(
        "SELECT * FROM drive_items WHERE id = ? AND parentChatId = ? LIMIT 1",
        arrayOf(id.toString(), parentChatId.toString())
    )
    return cursor.use { if (it.moveToFirst()) readDriveEntity(it) else null }
}

fun TelegramDriveDatabase.getVirtualFolderById(virtualId: String): TelegramDriveEntity? {
    val db = readableDatabase
    val cursor = db.rawQuery(
        "SELECT * FROM drive_items WHERE isVirtual = 1 AND virtualId = ? LIMIT 1",
        arrayOf(virtualId)
    )
    return cursor.use { if (it.moveToFirst()) readDriveEntity(it) else null }
}


fun TelegramDriveDatabase.getPinnedOfflinePathsSync(): Set<String> = synchronized(this) {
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
    return@synchronized result
}

fun TelegramDriveDatabase.getPinnedOfflineChatIdsSync(): LongArray {
    val result = LinkedHashSet<Long>()
    readableDatabase.rawQuery(
        "SELECT DISTINCT parentChatId, id, isFolder, isVirtual FROM drive_items WHERE isPinnedOffline = 1",
        null
    ).use { c ->
        while (c.moveToNext()) {
            val parentChatId = c.getLong(0)
            val id = c.getLong(1)
            val isFolder = c.getInt(2) != 0
            val isVirtual = c.getInt(3) != 0
            if (parentChatId != 0L) result.add(parentChatId)
            if (isFolder && !isVirtual && id != 0L) result.add(id)
        }
    }
    return result.toLongArray()
}

fun TelegramDriveDatabase.getFilesInChatSync(chatId: Long): List<TelegramDriveEntity> {
    val cursor = readableDatabase.rawQuery(
        "SELECT * FROM drive_items WHERE parentChatId = ? AND isFolder = 0 AND (splitGroupId IS NULL OR partIndex = 0)",
        arrayOf(chatId.toString())
    )
    return cursor.use { readDriveEntities(it) }
}

fun TelegramDriveDatabase.getFilesInVirtualSubtreeSync(rootVirtualId: String): List<TelegramDriveEntity> {
    if (rootVirtualId.isBlank() || rootVirtualId == "0") return emptyList()
    val allVirtualFolders = readableDatabase.rawQuery(
        "SELECT virtualId, virtualParentId FROM drive_items WHERE isFolder = 1 AND isVirtual = 1 AND virtualId IS NOT NULL",
        null
    ).use { c ->
        val list = mutableListOf<Pair<String, String>>()
        while (c.moveToNext()) {
            val vid = c.getString(0) ?: continue
            val vp = c.getString(1) ?: "0"
            list.add(vid to vp)
        }
        list
    }
    val byParent = allVirtualFolders.groupBy({ it.second }, { it.first })
    val subtreeIds = LinkedHashSet<String>()
    val queue = ArrayDeque<String>()
    queue.add(rootVirtualId)
    while (queue.isNotEmpty()) {
        val cur = queue.removeFirst()
        if (subtreeIds.add(cur)) {
            byParent[cur].orEmpty().forEach { queue.add(it) }
        }
    }
    val out = mutableListOf<TelegramDriveEntity>()
    subtreeIds.chunked(200).forEach { chunk ->
        val placeholders = chunk.joinToString(",") { "?" }
        readableDatabase.rawQuery(
            "SELECT * FROM drive_items WHERE isFolder = 0 AND virtualParentId IN ($placeholders) AND (splitGroupId IS NULL OR partIndex = 0)",
            chunk.toTypedArray()
        ).use { c -> out.addAll(readDriveEntities(c)) }
    }
    return out
}


fun TelegramDriveDatabase.getTrashItemsSync(): List<TelegramDriveEntity> = synchronized(this) {
    val db = readableDatabase
    val cursor = db.rawQuery(
        "SELECT * FROM drive_items WHERE isFolder = 0 AND virtualParentId = ? ORDER BY createdAt DESC",
        arrayOf(TelegramDriveDatabase.TRASH_VIRTUAL_FOLDER_ID)
    )
    return@synchronized cursor.use { readDriveEntities(it) }
}

fun TelegramDriveDatabase.observeTrashItems(): Flow<List<TelegramDriveEntity>> =
    itemsRevision.map { getTrashItemsSync() }

fun TelegramDriveDatabase.getChatStorageStatsSync(): List<TelegramChatStorageStat> {
    val db = readableDatabase
    val folderNames = linkedMapOf<Long, String>()
    db.rawQuery("SELECT id, name FROM drive_items WHERE isFolder = 1 AND isVirtual = 0", null).use { c ->
        while (c.moveToNext()) {
            val cid = c.getLong(0)
            val name = c.getString(1) ?: ""
            if (cid != 0L && name.isNotBlank()) folderNames[cid] = name
        }
    }
    val stats = mutableListOf<TelegramChatStorageStat>()
    db.rawQuery(
        """
        SELECT parentChatId,
               COUNT(*),
               COALESCE(SUM(size), 0),
               COALESCE(SUM(CASE WHEN localPath IS NOT NULL AND localPath != '' THEN size ELSE 0 END), 0)
        FROM drive_items
        WHERE isFolder = 0 AND (splitGroupId IS NULL OR partIndex = 0)
        GROUP BY parentChatId
        ORDER BY SUM(size) DESC
        """.trimIndent(),
        null
    ).use { c ->
        while (c.moveToNext()) {
            val cid = c.getLong(0)
            val count = c.getInt(1)
            val cloudBytes = c.getLong(2)
            val cachedBytes = c.getLong(3)
            val title = folderNames[cid] ?: if (cid > 0L) "Saved Messages" else "Chat $cid"
            stats.add(TelegramChatStorageStat(cid, title, count, cloudBytes, cachedBytes))
        }
    }
    return stats
}


fun TelegramDriveDatabase.getCloudFileTypeStatsSync(): List<CloudFileTypeStat> {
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

fun TelegramDriveDatabase.getRecentFilesSync(limit: Int = 60): List<TelegramDriveEntity> {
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

fun TelegramDriveDatabase.getHomeSummarySync(): TelegramHomeSummary {
    val db = readableDatabase
    var totalFiles = 0
    var totalBytes = 0L
    var offlineCount = 0
    var offlineBytes = 0L
    val counts = HashMap<TelegramFileCategory, Int>()
    val bytes = HashMap<TelegramFileCategory, Long>()
    db.rawQuery(
        """
        SELECT name, mimeType, size, isPinnedOffline FROM drive_items
        WHERE isFolder = 0 AND (splitGroupId IS NULL OR partIndex = 0)
        """.trimIndent(),
        null
    ).use { c ->
        while (c.moveToNext()) {
            val name = c.getString(0) ?: ""
            val mime = c.getString(1) ?: ""
            val sz = c.getLong(2)
            val pinned = c.getInt(3) != 0
            totalFiles++
            totalBytes += sz
            if (pinned) {
                offlineCount++
                offlineBytes += sz
            }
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
        categoryCounts = map,
        offlinePinnedCount = offlineCount,
        offlinePinnedBytes = offlineBytes
    )
}

fun TelegramDriveDatabase.getFolderStatsSync(): Map<String, TelegramFolderStats> {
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


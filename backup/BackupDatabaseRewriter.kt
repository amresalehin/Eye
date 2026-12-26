package com.amresalehin.emregallery.studio.backup

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Performs WAL-safe snapshotting, referenced-URI discovery, and in-place staged URI remapping
 * across all local Emre intelligence SQLite databases.
 */
internal object BackupDatabaseRewriter {

    private data class UriColumnSpec(
        val table: String,
        val column: String,
        val isPrimaryKeyColumn: Boolean
    )

    private val dbUriSpecs: Map<String, List<UriColumnSpec>> = mapOf(
        "face_index.db" to listOf(
            UriColumnSpec("faces", "media_uri", isPrimaryKeyColumn = true),
            UriColumnSpec("indexed_media", "media_uri", isPrimaryKeyColumn = true),
            UriColumnSpec("face_metrics_v2", "media_uri", isPrimaryKeyColumn = true),
            UriColumnSpec("review_suggestions", "media_uri", isPrimaryKeyColumn = false),
            UriColumnSpec("people", "cover_media_uri", isPrimaryKeyColumn = false),
            UriColumnSpec("pet_detections", "media_uri", isPrimaryKeyColumn = true),
            UriColumnSpec("video_face_tracks", "media_uri", isPrimaryKeyColumn = true),
            UriColumnSpec("dismissed_face_boxes", "media_uri", isPrimaryKeyColumn = false)
        ),
        "ocr_results.db" to listOf(
            UriColumnSpec("ocr_results", "media_uri", isPrimaryKeyColumn = true)
        ),
        "ocr_search.db" to listOf(
            UriColumnSpec("ocr_search_documents", "uri", isPrimaryKeyColumn = true)
        ),
        "emre_ai_metadata.db" to listOf(
            UriColumnSpec("ai_media_analysis", "media_uri", isPrimaryKeyColumn = true)
        ),
        "emre_media_colors.db" to listOf(
            UriColumnSpec("media_colors", "media_uri", isPrimaryKeyColumn = true)
        ),
        "emre_semantic_embeddings.db" to listOf(
            UriColumnSpec("semantic_embeddings", "media_uri", isPrimaryKeyColumn = true),
            UriColumnSpec("semantic_failed", "media_uri", isPrimaryKeyColumn = true)
        ),
        "emre_media_notes.db" to listOf(
            UriColumnSpec("media_notes", "media_uri", isPrimaryKeyColumn = true)
        ),
        "emre_media_knowledge.db" to listOf(
            UriColumnSpec("media_knowledge_docs", "media_uri", isPrimaryKeyColumn = true),
            UriColumnSpec("media_knowledge_chunks", "media_uri", isPrimaryKeyColumn = true),
            UriColumnSpec("media_knowledge_failed", "media_uri", isPrimaryKeyColumn = true)
        ),
        "emre_knowledge_links.db" to listOf(
            UriColumnSpec("knowledge_links", "source_uri", isPrimaryKeyColumn = true),
            UriColumnSpec("knowledge_links", "target_uri", isPrimaryKeyColumn = true)
        ),
        "emre_knowledge_graph.db" to listOf(
            UriColumnSpec("kg_entities", "id", isPrimaryKeyColumn = true),
            UriColumnSpec("kg_entities", "normalized_key", isPrimaryKeyColumn = false),
            UriColumnSpec("kg_entities", "source_uri", isPrimaryKeyColumn = false),
            UriColumnSpec("kg_relations", "source_id", isPrimaryKeyColumn = true),
            UriColumnSpec("kg_relations", "target_id", isPrimaryKeyColumn = true),
            UriColumnSpec("kg_pinned_positions", "entity_id", isPrimaryKeyColumn = true),
            UriColumnSpec("kg_suggested_links", "source_id", isPrimaryKeyColumn = true),
            UriColumnSpec("kg_suggested_links", "target_id", isPrimaryKeyColumn = true)
        ),
        "emre_vault_workspaces.db" to listOf(
            UriColumnSpec("vault_workspace_documents", "doc_uri", isPrimaryKeyColumn = true)
        ),
        "exif_metadata_cache.db" to listOf(
            UriColumnSpec("exif_metadata", "media_uri", isPrimaryKeyColumn = true)
        ),
        "emre_metadata.db" to listOf(
            UriColumnSpec("unified_metadata", "media_uri", isPrimaryKeyColumn = true)
        ),
        "emre_metadata_undo.db" to listOf(
            UriColumnSpec("metadata_undo_journal", "media_uri", isPrimaryKeyColumn = false)
        ),
        "photo_map_locations.db" to listOf(
            UriColumnSpec("photo_locations", "uri", isPrimaryKeyColumn = true)
        )
    )

    /**
     * Collects all distinct media URIs referenced inside a staged SQLite database file.
     */
    fun collectReferencedUris(dbFile: File, dbName: String): Set<String> {
        val specs = dbUriSpecs[dbName] ?: return emptySet()
        if (!dbFile.isFile || dbFile.length() == 0L) return emptySet()

        val uris = LinkedHashSet<String>()
        runCatching {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                for (spec in specs) {
                    if (!tableExists(db, spec.table)) continue
                    runCatching {
                        db.rawQuery(
                            "SELECT DISTINCT ${spec.column} FROM ${spec.table} WHERE ${spec.column} IS NOT NULL AND ${spec.column} != ''",
                            null
                        ).use { cursor ->
                            while (cursor.moveToNext()) {
                                val u = cursor.getString(0)
                                if (!u.isNullOrBlank()) uris.add(u)
                            }
                        }
                    }
                }
            }
        }
        return uris
    }

    /**
     * Rewrites all media URI references (and composite face_ids + FTS virtual tables) in a staged
     * copy of [dbFile] before it is swapped into the live database directory.
     */
    fun rewriteStagedDatabase(dbFile: File, dbName: String, uriMap: Map<String, String>) {
        if (!dbFile.isFile || dbFile.length() == 0L) return
        val specs = dbUriSpecs[dbName] ?: return
        if (uriMap.isEmpty() &&
            dbName != "emre_ai_metadata.db" &&
            dbName != "ocr_search.db" &&
            dbName != "emre_media_knowledge.db" &&
            dbName != "emre_metadata.db"
        ) return

        SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        ).use { db ->
            runCatching { db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() } }
            db.execSQL("PRAGMA foreign_keys = OFF")
            db.beginTransaction()
            try {
                if (uriMap.isNotEmpty()) {
                    for (spec in specs) {
                        if (!tableExists(db, spec.table)) continue
                        remapTableColumn(db, spec.table, spec.column, uriMap, spec.isPrimaryKeyColumn)
                    }

                    if (dbName == "face_index.db") {
                        remapFaceIdColumn(db, "faces", "face_id", uriMap, isUniqueColumn = true)
                        remapFaceIdColumn(db, "face_clusters", "face_id", uriMap, isUniqueColumn = true)
                        remapFaceIdColumn(db, "not_person_feedback", "face_id", uriMap)
                        remapFaceIdColumn(db, "people", "cover_face_id", uriMap)
                        remapFaceIdColumn(db, "clusters", "representative_face_id", uriMap)
                        remapFaceIdColumn(db, "review_suggestions", "face_id", uriMap)
                        remapFaceIdColumn(db, "face_feedback", "source_id", uriMap)
                        remapFaceIdColumn(db, "face_feedback", "target_id", uriMap)
                        remapFaceIdColumn(db, "pet_detections", "id", uriMap, isUniqueColumn = true)
                        remapCorrectionHistoryPayloads(db, uriMap)
                    }

                    if (dbName == "emre_knowledge_graph.db") {
                        remapKnowledgeGraphDismissedLinks(db, uriMap)
                    }
                }

                if (dbName == "emre_metadata.db" && (uriMap.isNotEmpty() || isUnifiedMetadataFtsOutOfSync(db))) {
                    rebuildUnifiedMetadataFts(db)
                }

                if (dbName == "emre_media_knowledge.db" && (uriMap.isNotEmpty() || isMediaKnowledgeFtsOutOfSync(db))) {
                    rebuildMediaKnowledgeFts(db)
                }

                if (dbName == "ocr_search.db" && (uriMap.isNotEmpty() || isOcrSearchFtsOutOfSync(db))) {
                    rebuildOcrSearchFts(db)
                }

                if (dbName == "emre_ai_metadata.db" && (uriMap.isNotEmpty() || isAiSearchFtsOutOfSync(db))) {
                    rebuildAiSearchFts(db)
                }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
                runCatching { db.execSQL("PRAGMA foreign_keys = ON") }
            }
        }
    }

    /**
     * Merges completed and newer AI analysis rows from [stagedBackupDbFile] into a copy of
     * [liveDbFile], preserving existing device analyses not present in the backup and rebuilding
     * `ai_search_fts` atomically.
     */
    internal fun mergeAiMetadataDatabase(
        liveDbFile: File,
        stagedBackupDbFile: File,
        mergedOutputFile: File
    ) {
        liveDbFile.copyTo(mergedOutputFile, overwrite = true)
        var fallbackToStagedCopy = false
        SQLiteDatabase.openDatabase(
            mergedOutputFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        ).use { targetDb ->
            runCatching { targetDb.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() } }
            if (!tableExists(targetDb, "ai_media_analysis")) {
                fallbackToStagedCopy = true
                return@use
            }
            SQLiteDatabase.openDatabase(
                stagedBackupDbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { sourceDb ->
                if (!tableExists(sourceDb, "ai_media_analysis")) return
                val existingMeta = HashMap<String, Pair<String, Long>>()
                targetDb.rawQuery(
                    "SELECT media_uri, status, analyzed_at_millis FROM ai_media_analysis",
                    null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val uri = cursor.getString(0) ?: continue
                        val status = cursor.getString(1) ?: ""
                        val analyzedAt = cursor.getLong(2)
                        existingMeta[uri] = status to analyzedAt
                    }
                }

                targetDb.beginTransaction()
                try {
                    sourceDb.rawQuery(
                        """
                        SELECT media_uri, title, description, tags_json, suggested_collection,
                               suggested_collections_json, model_used, analyzed_at_millis, status, error_message
                        FROM ai_media_analysis
                        """.trimIndent(),
                        null
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val uri = cursor.getString(0) ?: continue
                            val incomingStatus = cursor.getString(8) ?: "completed"
                            val incomingAt = cursor.getLong(7)
                            val current = existingMeta[uri]
                            val shouldWrite = when {
                                current == null -> true
                                current.first != "completed" && incomingStatus == "completed" -> true
                                current.first == "completed" && incomingStatus == "completed" && incomingAt > current.second -> true
                                else -> false
                            }
                            if (!shouldWrite) continue
                            val values = ContentValues().apply {
                                put("media_uri", uri)
                                put("title", cursor.getString(1) ?: "")
                                put("description", cursor.getString(2) ?: "")
                                put("tags_json", cursor.getString(3) ?: "[]")
                                put("suggested_collection", cursor.getString(4) ?: "")
                                put("suggested_collections_json", cursor.getString(5) ?: "[]")
                                put("model_used", cursor.getString(6) ?: "")
                                put("analyzed_at_millis", incomingAt)
                                put("status", incomingStatus)
                                if (cursor.isNull(9)) putNull("error_message") else put("error_message", cursor.getString(9))
                            }
                            targetDb.insertWithOnConflict(
                                "ai_media_analysis",
                                null,
                                values,
                                SQLiteDatabase.CONFLICT_REPLACE
                            )
                            existingMeta[uri] = incomingStatus to incomingAt
                        }
                    }
                    rebuildAiSearchFts(targetDb)
                    targetDb.setTransactionSuccessful()
                } finally {
                    targetDb.endTransaction()
                }
            }
        }
        if (fallbackToStagedCopy) {
            stagedBackupDbFile.copyTo(mergedOutputFile, overwrite = true)
        }
    }

    /**
     * Merges rows from [stagedBackupDbFile] into a copy of [liveDbFile] using table-level
     * `INSERT OR IGNORE`, preserving existing local rows across non-AI intelligence databases
     * (faces, OCR, embeddings, metadata, map locations) while safely skipping internal/virtual
     * FTS shadow tables and rebuilding FTS indices afterwards.
     */
    internal fun mergeGenericDatabase(
        liveDbFile: File,
        stagedBackupDbFile: File,
        mergedOutputFile: File,
        dbName: String
    ) {
        liveDbFile.copyTo(mergedOutputFile, overwrite = true)
        SQLiteDatabase.openDatabase(
            mergedOutputFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        ).use { targetDb ->
            runCatching { targetDb.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() } }
            targetDb.execSQL("ATTACH DATABASE ? AS backup_src", arrayOf<Any>(stagedBackupDbFile.absolutePath))
            try {
                val targetTables = readSchemaTables(targetDb, "main")
                val sourceTables = readSchemaTables(targetDb, "backup_src")
                val virtualTables = LinkedHashSet<String>()
                for ((name, sql) in targetTables) {
                    if (isVirtualTableDdl(sql)) virtualTables.add(name)
                }
                for ((name, sql) in sourceTables) {
                    if (isVirtualTableDdl(sql)) virtualTables.add(name)
                }

                targetDb.execSQL("PRAGMA foreign_keys = OFF")
                targetDb.beginTransaction()
                try {
                    var hasLocalKbKeys = false
                    if (dbName == "emre_media_knowledge.db" &&
                        sourceTables.containsKey("media_knowledge_docs") &&
                        targetTables.containsKey("media_knowledge_docs")
                    ) {
                        // Track which (media_uri, model_id) already exist locally so we never mix
                        // chunk rows from a backup document version into a newer local document.
                        targetDb.execSQL(
                            "CREATE TEMP TABLE IF NOT EXISTS _local_kb_keys (media_uri TEXT NOT NULL, model_id TEXT NOT NULL, PRIMARY KEY (media_uri, model_id))"
                        )
                        targetDb.execSQL("DELETE FROM _local_kb_keys")
                        targetDb.execSQL(
                            "INSERT OR IGNORE INTO _local_kb_keys (media_uri, model_id) SELECT media_uri, model_id FROM main.media_knowledge_docs"
                        )
                        hasLocalKbKeys = true
                    }

                    var hasLocalVwThreads = false
                    if (dbName == "emre_vault_workspaces.db" &&
                        sourceTables.containsKey("vault_chat_threads") &&
                        targetTables.containsKey("vault_chat_threads")
                    ) {
                        // Track local thread IDs so merging backup turns never duplicates turns into
                        // an existing local thread or drops backup-only turns due to AUTOINCREMENT id collisions.
                        targetDb.execSQL(
                            "CREATE TEMP TABLE IF NOT EXISTS _local_vw_threads (id TEXT PRIMARY KEY)"
                        )
                        targetDb.execSQL("DELETE FROM _local_vw_threads")
                        targetDb.execSQL(
                            "INSERT OR IGNORE INTO _local_vw_threads (id) SELECT id FROM main.vault_chat_threads"
                        )
                        hasLocalVwThreads = true
                    }

                    for ((tableName, sourceSql) in sourceTables) {
                        if (shouldSkipMergeTable(tableName, virtualTables)) continue
                        val quotedTable = quoteIdentifier(tableName)
                        if (!targetTables.containsKey(tableName)) {
                            if (!sourceSql.isNullOrBlank()) {
                                targetDb.execSQL(sourceSql)
                            } else {
                                continue
                            }
                        }
                        val targetCols = readTableColumns(targetDb, "main", tableName)
                        val sourceCols = readTableColumns(targetDb, "backup_src", tableName).toSet()
                        val sharedCols = targetCols.filter { it in sourceCols }
                        if (sharedCols.isEmpty()) continue
                        val colList = sharedCols.joinToString(", ") { quoteIdentifier(it) }
                        if (dbName == "face_index.db" && tableName == "indexed_media" && "status" in sourceCols && "media_uri" in sourceCols && "engine_id" in sourceCols) {
                            // Allow valid ('done') backup rows to replace failed live indexed_media rows.
                            targetDb.execSQL(
                                """DELETE FROM main.indexed_media
                                   WHERE status = 'failed'
                                     AND EXISTS (
                                         SELECT 1 FROM backup_src.indexed_media b
                                         WHERE b.media_uri = main.indexed_media.media_uri
                                           AND b.engine_id = main.indexed_media.engine_id
                                           AND b.status = 'done'
                                     )""".trimIndent()
                            )
                        }
                        if (dbName == "emre_media_knowledge.db" && tableName == "media_knowledge_chunks" && hasLocalKbKeys) {
                            val qualifiedSelect = sharedCols.joinToString(", ") { "s.${quoteIdentifier(it)}" }
                            targetDb.execSQL(
                                "INSERT OR IGNORE INTO main.$quotedTable ($colList) " +
                                    "SELECT $qualifiedSelect FROM backup_src.$quotedTable s " +
                                    "WHERE NOT EXISTS (" +
                                    "SELECT 1 FROM _local_kb_keys k WHERE k.media_uri = s.media_uri AND k.model_id = s.model_id" +
                                    ")"
                            )
                        } else if (dbName == "emre_metadata_undo.db" &&
                            tableName == "metadata_undo_journal" &&
                            "batch_id" in sharedCols &&
                            "media_uri" in sharedCols
                        ) {
                            // Omit AUTOINCREMENT id so backup undo rows don't collide with local row IDs.
                            val nonIdCols = sharedCols.filterNot { it.equals("id", ignoreCase = true) }
                            if (nonIdCols.isNotEmpty()) {
                                val nonIdList = nonIdCols.joinToString(", ") { quoteIdentifier(it) }
                                val qualifiedSelect = nonIdCols.joinToString(", ") { "s.${quoteIdentifier(it)}" }
                                targetDb.execSQL(
                                    "INSERT INTO main.$quotedTable ($nonIdList) " +
                                        "SELECT $qualifiedSelect FROM backup_src.$quotedTable s " +
                                        "WHERE NOT EXISTS (" +
                                        "SELECT 1 FROM main.$quotedTable m " +
                                        "WHERE m.batch_id = s.batch_id AND m.media_uri = s.media_uri" +
                                        ")"
                                )
                            }
                        } else if (dbName == "emre_vault_workspaces.db" &&
                            tableName == "vault_chat_turns" &&
                            "thread_id" in sharedCols
                        ) {
                            // Omit AUTOINCREMENT id and only import turns belonging to backup-only threads.
                            val nonIdCols = sharedCols.filterNot { it.equals("id", ignoreCase = true) }
                            if (nonIdCols.isNotEmpty()) {
                                val nonIdList = nonIdCols.joinToString(", ") { quoteIdentifier(it) }
                                val qualifiedSelect = nonIdCols.joinToString(", ") { "s.${quoteIdentifier(it)}" }
                                val whereClause = if (hasLocalVwThreads) {
                                    " WHERE NOT EXISTS (SELECT 1 FROM _local_vw_threads t WHERE t.id = s.thread_id)"
                                } else {
                                    ""
                                }
                                targetDb.execSQL(
                                    "INSERT INTO main.$quotedTable ($nonIdList) " +
                                        "SELECT $qualifiedSelect FROM backup_src.$quotedTable s$whereClause"
                                )
                            }
                        } else {
                            targetDb.execSQL(
                                "INSERT OR IGNORE INTO main.$quotedTable ($colList) SELECT $colList FROM backup_src.$quotedTable"
                            )
                        }
                    }

                    if (dbName == "emre_semantic_embeddings.db" &&
                        targetTables.containsKey("semantic_embeddings") &&
                        targetTables.containsKey("semantic_failed")
                    ) {
                        targetDb.execSQL(
                            "DELETE FROM main.semantic_failed WHERE EXISTS (" +
                                "SELECT 1 FROM main.semantic_embeddings e " +
                                "WHERE e.media_uri = main.semantic_failed.media_uri AND e.model_id = main.semantic_failed.model_id" +
                                ")"
                        )
                    } else if (dbName == "emre_media_knowledge.db" &&
                        targetTables.containsKey("media_knowledge_docs") &&
                        targetTables.containsKey("media_knowledge_failed")
                    ) {
                        targetDb.execSQL(
                            "DELETE FROM main.media_knowledge_failed WHERE EXISTS (" +
                                "SELECT 1 FROM main.media_knowledge_docs d " +
                                "WHERE d.media_uri = main.media_knowledge_failed.media_uri AND d.model_id = main.media_knowledge_failed.model_id" +
                                ")"
                        )
                    }

                    if (dbName == "face_index.db" &&
                        targetTables.containsKey("clusters") &&
                        targetTables.containsKey("faces")
                    ) {
                        runCatching {
                            targetDb.execSQL(
                                """UPDATE main.clusters
                                   SET face_count = (
                                       SELECT COUNT(*) FROM main.faces f
                                       WHERE f.cluster_id = main.clusters.id
                                         AND f.engine_id = main.clusters.engine_id
                                   )""".trimIndent()
                            )
                        }
                    }

                    if (dbName == "ocr_search.db") {
                        rebuildOcrSearchFts(targetDb)
                    } else if (dbName == "emre_ai_metadata.db") {
                        rebuildAiSearchFts(targetDb)
                    } else if (dbName == "emre_metadata.db") {
                        rebuildUnifiedMetadataFts(targetDb)
                    } else if (dbName == "emre_media_knowledge.db") {
                        rebuildMediaKnowledgeFts(targetDb)
                    }

                    targetDb.setTransactionSuccessful()
                } finally {
                    targetDb.endTransaction()
                    runCatching { targetDb.execSQL("PRAGMA foreign_keys = ON") }
                }
            } finally {
                runCatching { targetDb.execSQL("DETACH DATABASE backup_src") }
            }
        }
    }

    private fun readSchemaTables(db: SQLiteDatabase, schema: String): LinkedHashMap<String, String?> {
        val result = LinkedHashMap<String, String?>()
        db.rawQuery(
            "SELECT name, sql FROM $schema.sqlite_master WHERE type = 'table'",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0) ?: continue
                val sql = if (cursor.isNull(1)) null else cursor.getString(1)
                result[name] = sql
            }
        }
        return result
    }

    private fun readTableColumns(db: SQLiteDatabase, schema: String, tableName: String): List<String> {
        val cols = ArrayList<String>()
        val quoted = quoteIdentifier(tableName)
        db.rawQuery("PRAGMA $schema.table_info($quoted)", null).use { cursor ->
            while (cursor.moveToNext()) {
                val colName = cursor.getString(1)
                if (!colName.isNullOrBlank()) cols.add(colName)
            }
        }
        return cols
    }

    private fun isVirtualTableDdl(sql: String?): Boolean =
        sql?.trimStart()?.startsWith("CREATE VIRTUAL TABLE", ignoreCase = true) == true

    private fun shouldSkipMergeTable(tableName: String, virtualTables: Set<String>): Boolean {
        val lower = tableName.lowercase(Locale.ROOT)
        if (lower.startsWith("sqlite_") || lower == "android_metadata" || lower == "room_master_table") {
            return true
        }
        if (tableName in virtualTables) return true
        return virtualTables.any { vTable ->
            tableName.startsWith("${vTable}_", ignoreCase = true)
        }
    }

    private fun quoteIdentifier(identifier: String): String =
        "\"${identifier.replace("\"", "\"\"")}\""

    /**
     * Validates that a staged file is a readable, non-corrupt SQLite database.
     */
    fun validateSqliteFile(dbFile: File): Boolean {
        if (!dbFile.isFile || dbFile.length() < 100L) return false
        return runCatching {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery("PRAGMA quick_check", null).use { cursor ->
                    cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)
                }
            }
        }.getOrDefault(false)
    }

    private fun remapTableColumn(
        db: SQLiteDatabase,
        table: String,
        column: String,
        uriMap: Map<String, String>,
        isPrimaryKeyColumn: Boolean
    ) {
        // Only touch URIs that actually appear in this table.
        val presentUris = ArrayList<String>()
        db.rawQuery(
            "SELECT DISTINCT $column FROM $table WHERE $column IS NOT NULL",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val existing = cursor.getString(0) ?: continue
                if (uriMap.containsKey(existing)) {
                    presentUris.add(existing)
                }
            }
        }
        if (presentUris.isEmpty()) return

        // Always use two-phase prefixing to avoid A -> B -> C collision chains
        // on both primary-key and non-PK URI columns.
        val updateVerb = if (isPrimaryKeyColumn) "UPDATE OR REPLACE" else "UPDATE"
        val tempPrefix = "__emrebak_tmp_${System.nanoTime()}__"
        val tempToFinal = ArrayList<Pair<String, String>>(presentUris.size)
        for ((index, oldUri) in presentUris.withIndex()) {
            val newUri = uriMap[oldUri] ?: continue
            val tempUri = "$tempPrefix$index"
            db.execSQL(
                "$updateVerb $table SET $column = ? WHERE $column = ?",
                arrayOf<Any>(tempUri, oldUri)
            )
            tempToFinal.add(tempUri to newUri)
        }
        for ((tempUri, newUri) in tempToFinal) {
            db.execSQL(
                "$updateVerb $table SET $column = ? WHERE $column = ?",
                arrayOf<Any>(newUri, tempUri)
            )
        }
    }

    private fun remapCorrectionHistoryPayloads(
        db: SQLiteDatabase,
        uriMap: Map<String, String>
    ) {
        if (uriMap.isEmpty() || !tableExists(db, "correction_history")) return
        val updates = mutableListOf<Pair<String, String>>()
        db.rawQuery("SELECT id, payload_json FROM correction_history WHERE payload_json IS NOT NULL", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val raw = c.getString(1) ?: continue
                val rewritten = rewriteCorrectionPayloadJson(raw, uriMap)
                if (rewritten != null) {
                    updates += id to rewritten
                }
            }
        }
        for ((id, payload) in updates) {
            db.execSQL(
                "UPDATE correction_history SET payload_json = ? WHERE id = ?",
                arrayOf<Any>(payload, id)
            )
        }
    }

    internal fun rewriteCorrectionPayloadJson(raw: String, uriMap: Map<String, String>): String? {
        if (uriMap.isEmpty() || raw.isBlank()) return null
        return runCatching {
            val root = JSONObject(raw)
            if (remapJsonObjectStrings(root, uriMap)) root.toString() else null
        }.getOrNull()
    }

    private fun remapJsonObjectStrings(obj: JSONObject, uriMap: Map<String, String>): Boolean {
        var changed = false
        val keys = ArrayList<String>()
        val iter = obj.keys()
        while (iter.hasNext()) keys.add(iter.next())
        for (key in keys) {
            val value = obj.opt(key) ?: continue
            when (value) {
                is String -> {
                    val mapped = remapSingleUriOrFaceId(value, uriMap)
                    if (mapped != value) {
                        obj.put(key, mapped)
                        changed = true
                    }
                }
                is JSONObject -> {
                    if (remapJsonObjectStrings(value, uriMap)) changed = true
                }
                is JSONArray -> {
                    if (remapJsonArrayStrings(value, uriMap)) changed = true
                }
            }
        }
        return changed
    }

    private fun remapJsonArrayStrings(arr: JSONArray, uriMap: Map<String, String>): Boolean {
        var changed = false
        for (i in 0 until arr.length()) {
            val value = arr.opt(i) ?: continue
            when (value) {
                is String -> {
                    val mapped = remapSingleUriOrFaceId(value, uriMap)
                    if (mapped != value) {
                        arr.put(i, mapped)
                        changed = true
                    }
                }
                is JSONObject -> {
                    if (remapJsonObjectStrings(value, uriMap)) changed = true
                }
                is JSONArray -> {
                    if (remapJsonArrayStrings(value, uriMap)) changed = true
                }
            }
        }
        return changed
    }

    private fun remapSingleUriOrFaceId(value: String, uriMap: Map<String, String>): String {
        uriMap[value]?.let { return it }
        if (value.contains('#')) {
            val rewritten = BackupUriRemapper.rewriteFaceId(value, uriMap)
            if (!rewritten.isNullOrEmpty() && rewritten != value) return rewritten
        }
        return value
    }

    private fun remapKnowledgeGraphDismissedLinks(
        db: SQLiteDatabase,
        uriMap: Map<String, String>
    ) {
        if (uriMap.isEmpty() || !tableExists(db, "kg_dismissed_links")) return
        val updates = ArrayList<Pair<String, String>>()
        db.rawQuery("SELECT pair_key FROM kg_dismissed_links WHERE pair_key IS NOT NULL", null).use { c ->
            while (c.moveToNext()) {
                val oldKey = c.getString(0) ?: continue
                val sep = oldKey.indexOf('|')
                if (sep <= 0 || sep >= oldKey.lastIndex) continue
                val left = oldKey.substring(0, sep)
                val right = oldKey.substring(sep + 1)
                val newLeft = uriMap[left] ?: left
                val newRight = uriMap[right] ?: right
                if (newLeft != left || newRight != right) {
                    val newKey = if (newLeft <= newRight) "$newLeft|$newRight" else "$newRight|$newLeft"
                    if (newKey != oldKey) {
                        updates.add(oldKey to newKey)
                    }
                }
            }
        }
        if (updates.isEmpty()) return
        val tempPrefix = "__emrebak_kgp_${System.nanoTime()}__"
        val tempToFinal = ArrayList<Pair<String, String>>(updates.size)
        for ((index, pair) in updates.withIndex()) {
            val (oldKey, newKey) = pair
            val tempKey = "$tempPrefix$index"
            db.execSQL(
                "UPDATE OR REPLACE kg_dismissed_links SET pair_key = ? WHERE pair_key = ?",
                arrayOf<Any>(tempKey, oldKey)
            )
            tempToFinal.add(tempKey to newKey)
        }
        for ((tempKey, newKey) in tempToFinal) {
            db.execSQL(
                "UPDATE OR REPLACE kg_dismissed_links SET pair_key = ? WHERE pair_key = ?",
                arrayOf<Any>(newKey, tempKey)
            )
        }
    }

    private fun remapFaceIdColumn(
        db: SQLiteDatabase,
        table: String,
        column: String,
        uriMap: Map<String, String>,
        isUniqueColumn: Boolean = false
    ) {
        if (!tableExists(db, table)) return
        val updates = ArrayList<Pair<String, String>>()
        db.rawQuery(
            "SELECT DISTINCT $column FROM $table WHERE $column IS NOT NULL AND $column LIKE '%#%'",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val oldFaceId = cursor.getString(0) ?: continue
                val newFaceId = BackupUriRemapper.rewriteFaceId(oldFaceId, uriMap)
                if (newFaceId != null && newFaceId != oldFaceId) {
                    updates.add(oldFaceId to newFaceId)
                }
            }
        }
        if (updates.isEmpty()) return
        val updateVerb = if (isUniqueColumn) "UPDATE OR REPLACE" else "UPDATE"
        val tempPrefix = "__emrebak_fid_${System.nanoTime()}__"
        val tempToFinal = ArrayList<Pair<String, String>>(updates.size)
        for ((index, pair) in updates.withIndex()) {
            val (oldId, newId) = pair
            val tempId = "$tempPrefix$index"
            db.execSQL(
                "$updateVerb $table SET $column = ? WHERE $column = ?",
                arrayOf<Any>(tempId, oldId)
            )
            tempToFinal.add(tempId to newId)
        }
        for ((tempId, newId) in tempToFinal) {
            db.execSQL(
                "$updateVerb $table SET $column = ? WHERE $column = ?",
                arrayOf<Any>(newId, tempId)
            )
        }
    }

    private fun isOcrSearchFtsOutOfSync(db: SQLiteDatabase): Boolean {
        if (!tableExists(db, "ocr_search_documents") || !tableExists(db, "ocr_search_fts")) return false
        val docCount = runCatching {
            db.rawQuery(
                "SELECT COUNT(*) FROM ocr_search_documents WHERE TRIM(text) != ''",
                null
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        val ftsCount = runCatching {
            db.rawQuery("SELECT COUNT(*) FROM ocr_search_fts", null)
                .use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        return docCount != ftsCount
    }

    private fun rebuildOcrSearchFts(db: SQLiteDatabase) {
        if (!tableExists(db, "ocr_search_documents") || !tableExists(db, "ocr_search_fts")) return
        db.delete("ocr_search_fts", null, null)
        db.rawQuery("SELECT rowid, uri, text FROM ocr_search_documents", null).use { cursor ->
            while (cursor.moveToNext()) {
                val text = cursor.getString(2).orEmpty()
                if (text.isBlank()) continue
                val values = ContentValues().apply {
                    put("rowid", cursor.getLong(0))
                    put("uri", cursor.getString(1))
                    put("text", text)
                }
                db.insertOrThrow("ocr_search_fts", null, values)
            }
        }
    }

    private fun isAiSearchFtsOutOfSync(db: SQLiteDatabase): Boolean {
        if (!tableExists(db, "ai_media_analysis") || !tableExists(db, "ai_search_fts")) return false
        val completedCount = runCatching {
            db.rawQuery(
                "SELECT COUNT(*) FROM ai_media_analysis WHERE status = 'completed'",
                null
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        val ftsCount = runCatching {
            db.rawQuery("SELECT COUNT(*) FROM ai_search_fts", null)
                .use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        return completedCount != ftsCount
    }

    internal fun rebuildAiSearchFts(db: SQLiteDatabase) {
        if (!tableExists(db, "ai_media_analysis") || !tableExists(db, "ai_search_fts")) return
        runCatching {
            db.delete("ai_search_fts", null, null)
            db.rawQuery(
                "SELECT rowid, media_uri, title, description, tags_json, suggested_collections_json FROM ai_media_analysis WHERE status = 'completed'",
                null
            ).use { cursor ->
                val tokenRegex = Regex("[\\p{L}\\p{M}\\p{N}]+")
                while (cursor.moveToNext()) {
                    val title = cursor.getString(2) ?: ""
                    val description = cursor.getString(3) ?: ""
                    val tags = flattenJsonArray(cursor.getString(4))
                    val collections = flattenJsonArray(cursor.getString(5))
                    val searchableText = "$title $tags $collections".lowercase(Locale.ROOT)
                    val grams = tokenRegex
                        .findAll(searchableText)
                        .flatMap { it.value.windowed(size = 3, step = 1).asSequence() }
                        .joinToString(" ")
                    val values = ContentValues().apply {
                        put("rowid", cursor.getLong(0))
                        put("media_uri", cursor.getString(1))
                        put("title", title)
                        put("description", description)
                        put("tags", tags)
                        put("collections", collections)
                        put("search_grams", grams)
                    }
                    db.insert("ai_search_fts", null, values)
                }
            }
        }
    }

    private fun isMediaKnowledgeFtsOutOfSync(db: SQLiteDatabase): Boolean {
        if (!tableExists(db, "media_knowledge_chunks") || !tableExists(db, "media_knowledge_fts")) return false
        val chunkCount = runCatching {
            db.rawQuery(
                "SELECT COUNT(*) FROM media_knowledge_chunks WHERE field_type = 'search_doc'",
                null
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        val ftsCount = runCatching {
            db.rawQuery("SELECT COUNT(*) FROM media_knowledge_fts", null)
                .use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        return chunkCount != ftsCount
    }

    internal fun rebuildMediaKnowledgeFts(db: SQLiteDatabase) {
        if (!tableExists(db, "media_knowledge_chunks") || !tableExists(db, "media_knowledge_fts")) return
        runCatching {
            val hasDocsTable = tableExists(db, "media_knowledge_docs")
            val hasDocTitle = hasDocsTable &&
                readTableColumns(db, "main", "media_knowledge_docs").any { it.equals("doc_title", ignoreCase = true) }
            db.delete("media_knowledge_fts", null, null)
            if (hasDocTitle) {
                db.execSQL(
                    """
                    INSERT INTO media_knowledge_fts (media_uri, model_id, chunk_index, doc_title, chunk_text)
                    SELECT c.media_uri, c.model_id, c.chunk_index, COALESCE(d.doc_title, ''), c.chunk_text
                    FROM media_knowledge_chunks c
                    LEFT JOIN media_knowledge_docs d ON d.media_uri = c.media_uri AND d.model_id = c.model_id
                    WHERE c.field_type = 'search_doc'
                    """.trimIndent()
                )
            } else {
                db.execSQL(
                    """
                    INSERT INTO media_knowledge_fts (media_uri, model_id, chunk_index, doc_title, chunk_text)
                    SELECT c.media_uri, c.model_id, c.chunk_index, '', c.chunk_text
                    FROM media_knowledge_chunks c
                    WHERE c.field_type = 'search_doc'
                    """.trimIndent()
                )
            }
        }
    }

    private fun isUnifiedMetadataFtsOutOfSync(db: SQLiteDatabase): Boolean {
        if (!tableExists(db, "unified_metadata") || !tableExists(db, "unified_metadata_fts")) return false
        val metaCount = runCatching {
            db.rawQuery("SELECT COUNT(*) FROM unified_metadata", null)
                .use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        val ftsCount = runCatching {
            db.rawQuery("SELECT COUNT(*) FROM unified_metadata_fts", null)
                .use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)
        return metaCount != ftsCount
    }

    internal fun rebuildUnifiedMetadataFts(db: SQLiteDatabase) {
        if (!tableExists(db, "unified_metadata")) return
        runCatching {
            if (!tableExists(db, "unified_metadata_fts")) {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS unified_metadata_fts USING fts4(
                        media_uri,
                        author,
                        copyright,
                        title,
                        description,
                        keywords,
                        city,
                        country,
                        label,
                        camera,
                        video_codec,
                        c2pa_text,
                        tokenize=unicode61
                    )
                    """.trimIndent()
                )
            }
            db.delete("unified_metadata_fts", null, null)
            db.rawQuery(
                """
                SELECT media_uri, author, copyright, title, description, keywords_json,
                       city, country, label, make, model, lens, software,
                       video_codec, video_hdr_format, audio_codec, c2pa_json
                FROM unified_metadata
                """.trimIndent(),
                null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val mediaUri = cursor.getString(0) ?: continue
                    val author = cursor.getString(1) ?: ""
                    val copyright = cursor.getString(2) ?: ""
                    val title = cursor.getString(3) ?: ""
                    val description = cursor.getString(4) ?: ""
                    val keywords = flattenJsonArray(cursor.getString(5))
                    val city = cursor.getString(6) ?: ""
                    val country = cursor.getString(7) ?: ""
                    val label = cursor.getString(8) ?: ""
                    val make = cursor.getString(9) ?: ""
                    val model = cursor.getString(10) ?: ""
                    val lens = cursor.getString(11) ?: ""
                    val software = cursor.getString(12) ?: ""
                    val videoCodec = cursor.getString(13) ?: ""
                    val videoHdrFormat = cursor.getString(14) ?: ""
                    val audioCodec = cursor.getString(15) ?: ""
                    val c2paJson = cursor.getString(16) ?: ""

                    val cameraDisplayName = when {
                        make.isBlank() -> model
                        model.isBlank() -> make
                        model.startsWith(make, ignoreCase = true) -> model
                        else -> "$make $model"
                    }
                    val camera = "$cameraDisplayName $lens $software".trim()
                    val videoText = "$videoCodec $videoHdrFormat $audioCodec".trim()
                    val c2paText = if (c2paJson.isNotBlank()) {
                        runCatching {
                            val obj = JSONObject(c2paJson)
                            "${obj.optString("claimGenerator")} ${obj.optString("signerName")}".trim()
                        }.getOrDefault("")
                    } else ""

                    val values = ContentValues().apply {
                        put("media_uri", mediaUri)
                        put("author", author)
                        put("copyright", copyright)
                        put("title", title)
                        put("description", description)
                        put("keywords", keywords)
                        put("city", city)
                        put("country", country)
                        put("label", label)
                        put("camera", camera)
                        put("video_codec", videoText)
                        put("c2pa_text", c2paText)
                    }
                    db.insert("unified_metadata_fts", null, values)
                }
            }
        }
    }

    private fun flattenJsonArray(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return runCatching {
            val arr = JSONArray(raw)
            buildString {
                for (i in 0 until arr.length()) {
                    val token = arr.optString(i, "").trim()
                    if (token.isNotEmpty()) {
                        if (isNotEmpty()) append(' ')
                        append(token)
                    }
                }
            }
        }.getOrDefault("")
    }

    private fun tableExists(db: SQLiteDatabase, tableName: String): Boolean =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1",
            arrayOf(tableName)
        ).use { it.moveToFirst() }
}

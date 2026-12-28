package com.amresalehin.emregallery.people.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emregallery.people.engine.YoloFaceConstants

internal const val FACE_KEY_GROUPING_DIRTY = "grouping_dirty"
internal const val FACE_KEY_GROUPING_ERROR = "grouping_error"

internal fun faceKey(engineId: String, mediaUri: String, faceIndex: Int): String =
    "${FaceRecognitionSettings.normalizeEngineId(engineId)}\u0000$mediaUri\u0000$faceIndex"

internal fun metaKey(engineId: String, suffix: String): String =
    "${FaceRecognitionSettings.normalizeEngineId(engineId)}:$suffix"

internal fun setFaceMeta(db: SQLiteDatabase, key: String, value: String) {
    db.insertWithOnConflict(
        "ml_meta",
        null,
        ContentValues().apply {
            put("key", key)
            put("value", value)
        },
        SQLiteDatabase.CONFLICT_REPLACE
    )
}

internal fun getFaceMeta(db: SQLiteDatabase, key: String): String? =
    querySingleString(db, "SELECT value FROM ml_meta WHERE key = ?", arrayOf(key))

internal fun querySingleString(db: SQLiteDatabase, sql: String, args: Array<String>?): String? =
    db.rawQuery(sql, args).use { c -> if (c.moveToFirst()) c.getString(0) else null }

internal fun querySingleInt(db: SQLiteDatabase, sql: String, args: Array<String>?): Int? =
    db.rawQuery(sql, args).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else null }

/**
 * Owns SQLite schema creation, WAL/PRAGMA tuning, and incremental schema migrations
 * for `face_index.db` (DB_VERSION = 9).
 */
internal object FaceClusterSchema {

    fun configureDatabase(db: SQLiteDatabase) {
        runCatching { db.enableWriteAheadLogging() }
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA synchronous = NORMAL", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA temp_store = MEMORY", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA cache_size = -8000", null).use { it.moveToFirst() }
        }
    }

    fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS faces (
                face_id TEXT PRIMARY KEY,
                engine_id TEXT NOT NULL,
                media_uri TEXT NOT NULL,
                face_index INTEGER NOT NULL,
                box_left REAL NOT NULL,
                box_top REAL NOT NULL,
                box_right REAL NOT NULL,
                box_bottom REAL NOT NULL,
                embedding BLOB NOT NULL,
                score REAL NOT NULL,
                blur REAL NOT NULL DEFAULT 10000.0,
                is_sideways INTEGER NOT NULL DEFAULT 0,
                creation_time INTEGER NOT NULL DEFAULT 0,
                model_version TEXT NOT NULL DEFAULT ''
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_faces_engine_media ON faces(engine_id, media_uri);")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_faces_media ON faces(media_uri);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS face_clusters (
                face_id TEXT PRIMARY KEY,
                cluster_id TEXT NOT NULL,
                engine_id TEXT NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_fc_cluster ON face_clusters(cluster_id);")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_fc_engine ON face_clusters(engine_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS people (
                person_id TEXT PRIMARY KEY,
                engine_id TEXT NOT NULL,
                display_name TEXT NOT NULL DEFAULT '',
                is_hidden INTEGER NOT NULL DEFAULT 0,
                is_pinned INTEGER NOT NULL DEFAULT 0,
                is_me INTEGER NOT NULL DEFAULT 0,
                is_pet INTEGER NOT NULL DEFAULT 0,
                entity_type TEXT NOT NULL DEFAULT 'human',
                pet_species TEXT NOT NULL DEFAULT '',
                auto_detected_pet INTEGER NOT NULL DEFAULT 0,
                pet_confidence REAL NOT NULL DEFAULT 0.0,
                cover_face_id TEXT,
                updated_at INTEGER NOT NULL DEFAULT 0
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_people_engine ON people(engine_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cluster_person (
                cluster_id TEXT PRIMARY KEY,
                person_id TEXT NOT NULL,
                engine_id TEXT NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cp_person ON cluster_person(person_id);")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cp_engine ON cluster_person(engine_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cluster_summary (
                cluster_id TEXT PRIMARY KEY,
                engine_id TEXT NOT NULL,
                avg BLOB NOT NULL,
                count INTEGER NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cs_engine ON cluster_summary(engine_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS not_person_feedback (
                face_id TEXT NOT NULL,
                cluster_id TEXT NOT NULL,
                PRIMARY KEY (face_id, cluster_id)
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS indexed_media (
                media_uri TEXT NOT NULL,
                engine_id TEXT NOT NULL,
                status TEXT NOT NULL,
                face_count INTEGER NOT NULL DEFAULT 0,
                error_message TEXT,
                indexed_at INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (media_uri, engine_id)
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_im_engine ON indexed_media(engine_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ml_meta (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS people_summary_snapshot (
                engine_id TEXT PRIMARY KEY,
                min_faces INTEGER NOT NULL,
                payload TEXT NOT NULL,
                updated_at INTEGER NOT NULL DEFAULT 0
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS dismissed_merge_pairs (
                person_a TEXT NOT NULL,
                person_b TEXT NOT NULL,
                engine_id TEXT NOT NULL,
                PRIMARY KEY (person_a, person_b, engine_id)
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS dismissed_person_review_faces (
                person_id TEXT NOT NULL,
                face_id TEXT NOT NULL,
                engine_id TEXT NOT NULL,
                created_at INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (person_id, face_id, engine_id)
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_dprf_person ON dismissed_person_review_faces(engine_id, person_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS person_relations (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                engine_id TEXT NOT NULL,
                from_person_id TEXT NOT NULL,
                to_person_id TEXT NOT NULL,
                relation_type TEXT NOT NULL,
                label TEXT NOT NULL,
                updated_at INTEGER NOT NULL DEFAULT 0,
                UNIQUE(engine_id, from_person_id, to_person_id, relation_type)
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pr_from ON person_relations(engine_id, from_person_id);")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pr_to ON person_relations(engine_id, to_person_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS person_facts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                person_id TEXT NOT NULL,
                engine_id TEXT NOT NULL,
                fact_key TEXT NOT NULL,
                fact_value TEXT NOT NULL,
                updated_at INTEGER NOT NULL DEFAULT 0
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pf_person ON person_facts(engine_id, person_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS correction_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                engine_id TEXT NOT NULL,
                action_type TEXT NOT NULL,
                description TEXT NOT NULL,
                payload TEXT NOT NULL,
                created_at INTEGER NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_ch_engine ON correction_history(engine_id, id DESC);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pet_detections (
                id TEXT PRIMARY KEY,
                media_uri TEXT NOT NULL,
                pet_index INTEGER NOT NULL DEFAULT 0,
                person_id TEXT NOT NULL,
                species TEXT NOT NULL,
                breed_hint TEXT NOT NULL DEFAULT '',
                confidence REAL NOT NULL DEFAULT 0.0,
                detection_source TEXT NOT NULL DEFAULT '',
                embedding BLOB NOT NULL,
                embedding_dim INTEGER NOT NULL DEFAULT 0,
                box_left REAL NOT NULL DEFAULT 0.0,
                box_top REAL NOT NULL DEFAULT 0.0,
                box_right REAL NOT NULL DEFAULT 1.0,
                box_bottom REAL NOT NULL DEFAULT 1.0,
                engine_id TEXT NOT NULL,
                created_at INTEGER NOT NULL DEFAULT 0
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pet_engine_species ON pet_detections(engine_id, species);")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pet_person ON pet_detections(person_id);")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pet_media ON pet_detections(media_uri);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS precomputed_merge_suggestions (
                engine_id TEXT NOT NULL,
                source_person_id TEXT NOT NULL,
                target_person_id TEXT NOT NULL,
                distance REAL NOT NULL,
                min_faces INTEGER NOT NULL,
                max_distance_bits INTEGER NOT NULL,
                updated_at INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (engine_id, source_person_id, target_person_id)
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pms_engine_dist ON precomputed_merge_suggestions(engine_id, distance);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS precomputed_review_suggestions (
                engine_id TEXT NOT NULL,
                person_id TEXT NOT NULL,
                face_id TEXT NOT NULL,
                media_uri TEXT NOT NULL,
                face_index INTEGER NOT NULL,
                cluster_id TEXT NOT NULL DEFAULT '',
                source_person_id TEXT,
                source_person_name TEXT NOT NULL DEFAULT '',
                source_person_face_count INTEGER NOT NULL DEFAULT 1,
                box_left REAL NOT NULL DEFAULT 0.0,
                box_top REAL NOT NULL DEFAULT 0.0,
                box_right REAL NOT NULL DEFAULT 1.0,
                box_bottom REAL NOT NULL DEFAULT 1.0,
                score REAL NOT NULL DEFAULT 0.0,
                blur REAL NOT NULL DEFAULT 10000.0,
                is_sideways INTEGER NOT NULL DEFAULT 0,
                model_version TEXT NOT NULL DEFAULT '',
                distance REAL NOT NULL,
                updated_at INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (engine_id, person_id, face_id)
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_prs_engine_person_dist ON precomputed_review_suggestions(engine_id, person_id, distance);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS precomputed_review_meta (
                engine_id TEXT NOT NULL,
                person_id TEXT NOT NULL,
                max_distance_bits INTEGER NOT NULL,
                updated_at INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (engine_id, person_id)
            );
            """.trimIndent()
        )
    }


    private fun tableColumns(db: SQLiteDatabase, table: String): Set<String> {
        val cols = LinkedHashSet<String>()
        runCatching {
            db.rawQuery("PRAGMA table_info($table)", null).use { c ->
                val nameIdx = c.getColumnIndex("name")
                while (c.moveToNext()) {
                    if (nameIdx >= 0 && !c.isNull(nameIdx)) {
                        cols.add(c.getString(nameIdx))
                    }
                }
            }
        }
        return cols
    }

    private fun normalizeLegacyEngineId(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.equals("buffalo_l", ignoreCase = true)) return "buffalo_l"
        return YoloFaceConstants.ENGINE_ID
    }

    fun ensureSchemaAndMigrate(db: SQLiteDatabase) {
        val peopleCols = tableColumns(db, "people")
        val facesCols = tableColumns(db, "faces")
        val isLegacyPeople = "id" in peopleCols && "person_id" !in peopleCols
        val isLegacyFaces = facesCols.isNotEmpty() && "score" !in facesCols

        if (isLegacyPeople || isLegacyFaces) {
            migrateFromLegacySchema(db)
            return
        }

        onCreate(db)
        runCatching { db.execSQL("ALTER TABLE people ADD COLUMN is_me INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE people ADD COLUMN is_pet INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE people ADD COLUMN entity_type TEXT NOT NULL DEFAULT 'human'") }
        runCatching { db.execSQL("ALTER TABLE people ADD COLUMN pet_species TEXT NOT NULL DEFAULT ''") }
        runCatching { db.execSQL("ALTER TABLE people ADD COLUMN auto_detected_pet INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE people ADD COLUMN pet_confidence REAL NOT NULL DEFAULT 0.0") }
        runCatching { db.execSQL("ALTER TABLE people ADD COLUMN cover_face_id TEXT") }
        runCatching { db.execSQL("ALTER TABLE people ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0") }
    }

    private fun migrateFromLegacySchema(db: SQLiteDatabase) {
        val legacyTables = listOf(
            "people", "clusters", "faces", "indexed_media", "pet_detections",
            "correction_history", "face_feedback", "review_suggestions",
            "face_metrics_v2", "grouping_state", "dismissed_face_boxes", "video_face_tracks"
        )
        val legacyIndexes = listOf(
            "idx_people_engine", "idx_clusters_person", "idx_clusters_engine",
            "idx_faces_engine_cluster", "idx_faces_engine_person", "idx_faces_media",
            "idx_faces_engine_media", "idx_indexed_media_engine", "idx_im_engine",
            "idx_pet_engine_species", "idx_pet_person", "idx_pet_media",
            "idx_ch_engine", "idx_feedback_source", "idx_feedback_target", "idx_feedback_engine",
            "idx_suggestions_face"
        )

        runCatching { db.execSQL("PRAGMA foreign_keys = OFF") }
        for (idx in legacyIndexes) {
            runCatching { db.execSQL("DROP INDEX IF EXISTS $idx") }
        }
        val renamed = mutableSetOf<String>()
        for (tbl in legacyTables) {
            if (tableColumns(db, tbl).isNotEmpty()) {
                runCatching { db.execSQL("DROP TABLE IF EXISTS _legacy_$tbl") }
                runCatching {
                    db.execSQL("ALTER TABLE $tbl RENAME TO _legacy_$tbl")
                    renamed.add(tbl)
                }
            }
        }

        // Create clean v7 tables & indexes
        onCreate(db)

        // 1. Migrate legacy people -> people + optional legacy relationship/aliases/birthday facts
        if ("people" in renamed) {
            runCatching {
                val cols = tableColumns(db, "_legacy_people")
                db.rawQuery("SELECT * FROM _legacy_people", null).use { c ->
                    fun str(col: String, def: String = ""): String {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getString(i) else def
                    }
                    fun intVal(col: String, def: Int = 0): Int {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getInt(i) else def
                    }
                    fun longVal(col: String, def: Long = 0L): Long {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getLong(i) else def
                    }
                    fun dblVal(col: String, def: Double = 0.0): Double {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getDouble(i) else def
                    }
                    while (c.moveToNext()) {
                        val pid = str("id").ifBlank { str("person_id") }
                        if (pid.isBlank()) continue
                        val eng = normalizeLegacyEngineId(str("engine_id", "buffalo_l"))
                        val name = str("name").ifBlank { str("display_name") }
                        val updatedAt = longVal("updated_at", System.currentTimeMillis())
                        val cv = ContentValues().apply {
                            put("person_id", pid)
                            put("engine_id", eng)
                            put("display_name", name)
                            put("is_hidden", intVal("is_hidden"))
                            put("is_pinned", intVal("is_pinned"))
                            put("is_me", intVal("is_me"))
                            put("is_pet", intVal("is_pet"))
                            put("entity_type", str("entity_type", "human").ifBlank { "human" })
                            put("pet_species", str("pet_species"))
                            put("auto_detected_pet", intVal("auto_detected_pet"))
                            put("pet_confidence", dblVal("pet_confidence"))
                            val cover = str("cover_face_id")
                            if (cover.isNotBlank()) put("cover_face_id", cover) else putNull("cover_face_id")
                            put("updated_at", updatedAt)
                        }
                        db.insertWithOnConflict("people", null, cv, SQLiteDatabase.CONFLICT_REPLACE)

                        if ("aliases" in cols) {
                            str("aliases").split(",", ";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { alias ->
                                val fcv = ContentValues().apply {
                                    put("person_id", pid)
                                    put("engine_id", eng)
                                    put("fact_key", "Alias")
                                    put("fact_value", alias)
                                    put("updated_at", updatedAt)
                                }
                                db.insert("person_facts", null, fcv)
                            }
                        }
                        if ("birthday" in cols) {
                            val bday = str("birthday").trim()
                            if (bday.isNotEmpty()) {
                                val fcv = ContentValues().apply {
                                    put("person_id", pid)
                                    put("engine_id", eng)
                                    put("fact_key", "Birthday")
                                    put("fact_value", bday)
                                    put("updated_at", updatedAt)
                                }
                                db.insert("person_facts", null, fcv)
                            }
                        }
                    }
                }
            }
        }

        // 2. Migrate legacy clusters -> cluster_person + cluster_summary
        if ("clusters" in renamed) {
            runCatching {
                db.rawQuery("SELECT * FROM _legacy_clusters", null).use { c ->
                    fun str(col: String, def: String = ""): String {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getString(i) else def
                    }
                    fun intVal(col: String, def: Int = 0): Int {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getInt(i) else def
                    }
                    val centroidIdx = c.getColumnIndex("centroid")
                    while (c.moveToNext()) {
                        val cid = str("id")
                        if (cid.isBlank()) continue
                        val eng = normalizeLegacyEngineId(str("engine_id", "buffalo_l"))
                        val pid = str("person_id")
                        if (pid.isNotBlank()) {
                            val cp = ContentValues().apply {
                                put("cluster_id", cid)
                                put("person_id", pid)
                                put("engine_id", eng)
                            }
                            db.insertWithOnConflict("cluster_person", null, cp, SQLiteDatabase.CONFLICT_REPLACE)
                        }
                        if (centroidIdx >= 0 && !c.isNull(centroidIdx)) {
                            val blob = c.getBlob(centroidIdx)
                            if (blob != null && blob.isNotEmpty()) {
                                val cs = ContentValues().apply {
                                    put("cluster_id", cid)
                                    put("engine_id", eng)
                                    put("avg", blob)
                                    put("count", intVal("face_count", 1).coerceAtLeast(1))
                                }
                                db.insertWithOnConflict("cluster_summary", null, cs, SQLiteDatabase.CONFLICT_REPLACE)
                            }
                        }
                    }
                }
            }
        }

        // 3. Migrate legacy faces -> faces + face_clusters (+ fallback cluster_person)
        if ("faces" in renamed) {
            runCatching {
                db.rawQuery("SELECT * FROM _legacy_faces", null).use { c ->
                    fun str(col: String, def: String = ""): String {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getString(i) else def
                    }
                    fun intVal(col: String, def: Int = 0): Int {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getInt(i) else def
                    }
                    fun longVal(col: String, def: Long = 0L): Long {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getLong(i) else def
                    }
                    fun dblVal(col: String, def: Double = 0.0): Double {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getDouble(i) else def
                    }
                    val embIdx = c.getColumnIndex("embedding")
                    while (c.moveToNext()) {
                        val uri = str("media_uri")
                        if (uri.isBlank()) continue
                        val faceIndex = intVal("face_index")
                        val eng = normalizeLegacyEngineId(str("engine_id", "buffalo_l"))
                        val faceId = str("face_id").ifBlank { faceKey(eng, uri, faceIndex) }
                        val emb = if (embIdx >= 0 && !c.isNull(embIdx)) c.getBlob(embIdx) else ByteArray(0)
                        val score = dblVal("detection_confidence", dblVal("score", 1.0))
                        val rawQual = dblVal("quality_score", dblVal("blur", 10000.0))
                        val blur = if (rawQual <= 1.0) 10000.0 else rawQual
                        val created = longVal("created_at", longVal("creation_time", 0L))

                        val fcv = ContentValues().apply {
                            put("face_id", faceId)
                            put("engine_id", eng)
                            put("media_uri", uri)
                            put("face_index", faceIndex)
                            put("box_left", dblVal("box_left"))
                            put("box_top", dblVal("box_top"))
                            put("box_right", dblVal("box_right"))
                            put("box_bottom", dblVal("box_bottom"))
                            put("embedding", emb)
                            put("score", score)
                            put("blur", blur)
                            put("is_sideways", intVal("is_sideways", 0))
                            put("creation_time", created)
                            put("model_version", str("model_version"))
                        }
                        db.insertWithOnConflict("faces", null, fcv, SQLiteDatabase.CONFLICT_REPLACE)

                        val cid = str("cluster_id")
                        val pid = str("person_id")
                        val effectiveCluster = cid.ifBlank { if (pid.isNotBlank()) "legacy_$pid" else "" }
                        if (effectiveCluster.isNotBlank()) {
                            val fc = ContentValues().apply {
                                put("face_id", faceId)
                                put("cluster_id", effectiveCluster)
                                put("engine_id", eng)
                            }
                            db.insertWithOnConflict("face_clusters", null, fc, SQLiteDatabase.CONFLICT_REPLACE)
                            if (pid.isNotBlank()) {
                                val cp = ContentValues().apply {
                                    put("cluster_id", effectiveCluster)
                                    put("person_id", pid)
                                    put("engine_id", eng)
                                }
                                db.insertWithOnConflict("cluster_person", null, cp, SQLiteDatabase.CONFLICT_IGNORE)
                            }
                        }
                    }
                }
            }
        }

        // 4. Migrate legacy indexed_media -> indexed_media
        if ("indexed_media" in renamed) {
            runCatching {
                db.rawQuery("SELECT * FROM _legacy_indexed_media", null).use { c ->
                    fun str(col: String, def: String = ""): String {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getString(i) else def
                    }
                    fun intVal(col: String, def: Int = 0): Int {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getInt(i) else def
                    }
                    fun longVal(col: String, def: Long = 0L): Long {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getLong(i) else def
                    }
                    while (c.moveToNext()) {
                        val uri = str("media_uri")
                        if (uri.isBlank()) continue
                        val eng = normalizeLegacyEngineId(str("engine_id", "buffalo_l"))
                        val cv = ContentValues().apply {
                            put("media_uri", uri)
                            put("engine_id", eng)
                            put("status", str("status", "DONE").ifBlank { "DONE" })
                            put("face_count", intVal("face_count"))
                            val err = str("error_message")
                            if (err.isNotBlank()) put("error_message", err) else putNull("error_message")
                            put("indexed_at", longVal("indexed_at"))
                        }
                        db.insertWithOnConflict("indexed_media", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                    }
                }
            }
        }

        // 5. Migrate legacy pet_detections -> pet_detections
        if ("pet_detections" in renamed) {
            runCatching {
                db.rawQuery("SELECT * FROM _legacy_pet_detections", null).use { c ->
                    fun str(col: String, def: String = ""): String {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getString(i) else def
                    }
                    fun intVal(col: String, def: Int = 0): Int {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getInt(i) else def
                    }
                    fun longVal(col: String, def: Long = 0L): Long {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getLong(i) else def
                    }
                    fun dblVal(col: String, def: Double = 0.0): Double {
                        val i = c.getColumnIndex(col)
                        return if (i >= 0 && !c.isNull(i)) c.getDouble(i) else def
                    }
                    val embIdx = c.getColumnIndex("embedding")
                    while (c.moveToNext()) {
                        val id = str("id")
                        val uri = str("media_uri")
                        if (id.isBlank() || uri.isBlank()) continue
                        val eng = normalizeLegacyEngineId(str("engine_id", "buffalo_l"))
                        val emb = if (embIdx >= 0 && !c.isNull(embIdx)) c.getBlob(embIdx) else ByteArray(0)
                        val cv = ContentValues().apply {
                            put("id", id)
                            put("media_uri", uri)
                            put("pet_index", intVal("pet_index"))
                            put("person_id", str("person_id"))
                            put("species", str("species", "Pet").ifBlank { "Pet" })
                            put("breed_hint", str("breed_hint"))
                            put("confidence", dblVal("confidence"))
                            put("detection_source", str("detection_source"))
                            put("embedding", emb)
                            put("embedding_dim", intVal("embedding_dim"))
                            put("box_left", dblVal("box_left", 0.0))
                            put("box_top", dblVal("box_top", 0.0))
                            put("box_right", dblVal("box_right", 1.0))
                            put("box_bottom", dblVal("box_bottom", 1.0))
                            put("engine_id", eng)
                            put("created_at", longVal("created_at"))
                        }
                        db.insertWithOnConflict("pet_detections", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                    }
                }
            }
        }

        // Clean up temporary legacy tables
        for (tbl in renamed) {
            runCatching { db.execSQL("DROP TABLE IF EXISTS _legacy_$tbl") }
        }
    }

}

package com.amresalehin.emregallery.people.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.RectF
import com.amresalehin.emregallery.people.engine.FaceClustering
import com.amresalehin.emregallery.people.engine.RawFaceDetection
import com.amresalehin.emregallery.people.engine.PetDetection
import com.amresalehin.emregallery.people.engine.PetRecognitionEngine
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import com.amresalehin.emregallery.people.engine.YoloFacePipeline
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Lean, engine-isolated SQLite store supporting both YOLO v5 and Buffalo L:
 * - `faces` (detected faces + embeddings + blur/sideways quality metrics, scoped by `engine_id`)
 * - `face_clusters` (face_id -> cluster_id)
 * - `people` (named/hidden/pinned person metadata + optional custom cover face, scoped by `engine_id`)
 * - `cluster_person` (person_id <-> cluster_id mapping; merging people is O(1) reassignment)
 * - `cluster_summary` (precomputed L2-normalized cluster centroids + counts)
 * - `not_person_feedback` (negative feedback so rejected faces/clusters are never re-grouped)
 * - `indexed_media` (scan status per media URI & engine)
 * - `ml_meta` (per-engine clustering status key-value store)
 */
class FaceClusterStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    data class MediaIndexedInfo(
        val mediaUri: String,
        val engineId: String,
        val status: String,
        val faceCount: Int,
        val errorMessage: String?,
        val indexedAt: Long
    )

    data class EngineIndexingSnapshot(
        val indexedCount: Int,
        val mediaWithFacesCount: Int,
        val totalFacesCount: Int,
        val failedCount: Int,
        val failedMedia: List<Pair<String, String>>
    )

    private data class MergeSuggestionsCacheEntry(
        val version: Long,
        val minFaces: Int,
        val maxDistanceBits: Long,
        val items: List<MergeSuggestion>
    )

    private data class ReviewSuggestionsCacheEntry(
        val version: Long,
        val engineId: String,
        val maxDistanceBits: Long,
        val items: List<PersonReviewSuggestion>
    )

    private val appContext = context.applicationContext
    private val visibleCacheByEngine = ConcurrentHashMap<String, Triple<Long, Int, List<PersonSummary>>>()
    private val mergeSuggestionsCacheByEngine = ConcurrentHashMap<String, MergeSuggestionsCacheEntry>()
    private val reviewSuggestionsCacheByPerson = ConcurrentHashMap<String, ReviewSuggestionsCacheEntry>()
    private val personFacesCache = ConcurrentHashMap<String, List<StoredFace>>()
    @Volatile
    private var allFacesPreloadedEngine: String? = null

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        runCatching { db.enableWriteAheadLogging() }
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA synchronous = NORMAL", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA temp_store = MEMORY", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA cache_size = -8000", null).use { it.moveToFirst() }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        ensureSchemaAndMigrate(db)
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Never crash if a restored or pre-existing face_index.db has a higher schema version.
        ensureSchemaAndMigrate(db)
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

    private fun ensureSchemaAndMigrate(db: SQLiteDatabase) {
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

    private fun faceKey(engineId: String, mediaUri: String, faceIndex: Int): String =
        "$engineId|$mediaUri#$faceIndex"

    private fun metaKey(engineId: String, key: String): String = "$engineId:$key"

    private fun invalidateCaches(engineId: String? = null) {
        if (engineId == null) {
            visibleCacheByEngine.clear()
            mergeSuggestionsCacheByEngine.clear()
            reviewSuggestionsCacheByPerson.clear()
            runCatching { writableDatabase.delete("people_summary_snapshot", null, null) }
        } else {
            visibleCacheByEngine.remove(engineId)
            mergeSuggestionsCacheByEngine.remove(engineId)
            reviewSuggestionsCacheByPerson.entries.removeIf { it.value.engineId == engineId }
            runCatching { writableDatabase.delete("people_summary_snapshot", "engine_id = ?", arrayOf(engineId)) }
        }
        personFacesCache.clear()
        allFacesPreloadedEngine = null
    }

    // ---- Ingestion & Indexing ----

    fun replaceFacesForMedia(
        mediaUri: String,
        detections: List<RawFaceDetection>,
        creationTimeMs: Long = System.currentTimeMillis(),
        engineId: String = YoloFaceConstants.ENGINE_ID,
        modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                "UPDATE people SET cover_face_id = NULL WHERE engine_id = ? AND cover_face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND engine_id = ?)",
                arrayOf(engineId, mediaUri, engineId)
            )
            db.execSQL(
                "DELETE FROM face_clusters WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND engine_id = ?)",
                arrayOf(mediaUri, engineId)
            )
            db.delete("faces", "media_uri = ? AND engine_id = ?", arrayOf(mediaUri, engineId))

            detections.forEachIndexed { idx, det ->
                val faceId = faceKey(engineId, mediaUri, idx)
                val cv = ContentValues().apply {
                    put("face_id", faceId)
                    put("engine_id", engineId)
                    put("media_uri", mediaUri)
                    put("face_index", idx)
                    put("box_left", det.left)
                    put("box_top", det.top)
                    put("box_right", det.right)
                    put("box_bottom", det.bottom)
                    put("embedding", encodeFloatArray(det.embedding))
                    put("score", det.score)
                    put("blur", det.blurValue)
                    put("is_sideways", if (det.isSideways) 1 else 0)
                    put("creation_time", creationTimeMs)
                    put("model_version", modelVersion)
                }
                db.insertWithOnConflict("faces", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }

            val idxCv = ContentValues().apply {
                put("media_uri", mediaUri)
                put("engine_id", engineId)
                put("status", "DONE")
                put("face_count", detections.size)
                putNull("error_message")
                put("indexed_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("indexed_media", null, idxCv, SQLiteDatabase.CONFLICT_REPLACE)
            setMeta(db, metaKey(engineId, KEY_GROUPING_DIRTY), "1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyMediaUpdated()
    }

    data class MediaFacesBatchEntry(
        val mediaUri: String,
        val detections: List<RawFaceDetection>,
        val creationTimeMs: Long
    )

    /**
     * Commits a batch of scanned media items and their face detections in a single SQLite
     * transaction, eliminating per-photo fsync and UI cache-invalidation overhead.
     */
    fun replaceFacesForMediaBatch(
        entries: List<MediaFacesBatchEntry>,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ) {
        if (entries.isEmpty()) return
        val db = writableDatabase
        val nowMs = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val clearCoverStmt = db.compileStatement(
                "UPDATE people SET cover_face_id = NULL WHERE engine_id = ? AND cover_face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND engine_id = ?)"
            )
            val delClusterStmt = db.compileStatement(
                "DELETE FROM face_clusters WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND engine_id = ?)"
            )
            val delFacesStmt = db.compileStatement(
                "DELETE FROM faces WHERE media_uri = ? AND engine_id = ?"
            )
            val insFaceStmt = db.compileStatement(
                "INSERT OR REPLACE INTO faces (face_id, engine_id, media_uri, face_index, box_left, box_top, box_right, box_bottom, embedding, score, blur, is_sideways, creation_time, model_version) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
            )
            val insIdxStmt = db.compileStatement(
                "INSERT OR REPLACE INTO indexed_media (media_uri, engine_id, status, face_count, error_message, indexed_at) VALUES (?, ?, 'DONE', ?, NULL, ?)"
            )
            try {
                for (entry in entries) {
                    val mediaUri = entry.mediaUri
                    clearCoverStmt.bindString(1, engineId)
                    clearCoverStmt.bindString(2, mediaUri)
                    clearCoverStmt.bindString(3, engineId)
                    clearCoverStmt.executeUpdateDelete()

                    delClusterStmt.bindString(1, mediaUri)
                    delClusterStmt.bindString(2, engineId)
                    delClusterStmt.executeUpdateDelete()

                    delFacesStmt.bindString(1, mediaUri)
                    delFacesStmt.bindString(2, engineId)
                    delFacesStmt.executeUpdateDelete()

                    val dets = entry.detections
                    for (idx in dets.indices) {
                        val det = dets[idx]
                        insFaceStmt.bindString(1, faceKey(engineId, mediaUri, idx))
                        insFaceStmt.bindString(2, engineId)
                        insFaceStmt.bindString(3, mediaUri)
                        insFaceStmt.bindLong(4, idx.toLong())
                        insFaceStmt.bindDouble(5, det.left.toDouble())
                        insFaceStmt.bindDouble(6, det.top.toDouble())
                        insFaceStmt.bindDouble(7, det.right.toDouble())
                        insFaceStmt.bindDouble(8, det.bottom.toDouble())
                        insFaceStmt.bindBlob(9, encodeFloatArray(det.embedding))
                        insFaceStmt.bindDouble(10, det.score.toDouble())
                        insFaceStmt.bindDouble(11, det.blurValue.toDouble())
                        insFaceStmt.bindLong(12, if (det.isSideways) 1L else 0L)
                        insFaceStmt.bindLong(13, entry.creationTimeMs)
                        insFaceStmt.bindString(14, modelVersion)
                        insFaceStmt.executeInsert()
                    }

                    insIdxStmt.bindString(1, mediaUri)
                    insIdxStmt.bindString(2, engineId)
                    insIdxStmt.bindLong(3, dets.size.toLong())
                    insIdxStmt.bindLong(4, nowMs)
                    insIdxStmt.executeInsert()
                }
            } finally {
                clearCoverStmt.close()
                delClusterStmt.close()
                delFacesStmt.close()
                insFaceStmt.close()
                insIdxStmt.close()
            }
            setMeta(db, metaKey(engineId, KEY_GROUPING_DIRTY), "1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyMediaUpdated()
    }

    fun markMediaFailed(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        errorMessage: String
    ) {
        val cv = ContentValues().apply {
            put("media_uri", mediaUri)
            put("engine_id", engineId)
            put("status", "FAILED")
            put("face_count", 0)
            put("error_message", errorMessage.take(300))
            put("indexed_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("indexed_media", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        FaceStoreEvents.notifyMediaUpdated(mediaUri)
    }

    fun clearIndexedMediaForRescan(engineId: String = YoloFaceConstants.ENGINE_ID) {
        writableDatabase.delete("indexed_media", "engine_id = ?", arrayOf(engineId))
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    fun deleteMediaCompletely(mediaUris: Collection<String>) {
        if (mediaUris.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (uri in mediaUris) {
                db.execSQL("UPDATE people SET cover_face_id = NULL WHERE cover_face_id IN (SELECT face_id FROM faces WHERE media_uri = ?)", arrayOf(uri))
                db.execSQL("DELETE FROM face_clusters WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ?)", arrayOf(uri))
                db.execSQL("DELETE FROM not_person_feedback WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ?)", arrayOf(uri))
                db.delete("faces", "media_uri = ?", arrayOf(uri))
                runCatching { db.delete("pet_detections", "media_uri = ?", arrayOf(uri)) }
                db.delete("indexed_media", "media_uri = ?", arrayOf(uri))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches()
        FaceStoreEvents.notifyAllUpdated()
    }

    // ---- Clustering (Incremental Linear & Complete-Linkage) ----

    fun runIncrementalClustering(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val nodes = loadFaceNodes(engineId)
        if (nodes.isEmpty()) return 0
        val prevMeans = loadClusterMeans(engineId)
        val result = FaceClustering.clusterIncrementally(nodes, distanceThreshold, prevMeans)
        persistClusteringResult(result, engineId, clearExisting = false)
        return personCount(engineId)
    }

    fun reclusterAll(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val nodes = loadFaceNodes(engineId)
        if (nodes.isEmpty()) return 0
        val result = FaceClustering.recluster(nodes, distanceThreshold)
        persistClusteringResult(result, engineId, clearExisting = true)
        return personCount(engineId)
    }

    fun resetClustersOnly(engineId: String = YoloFaceConstants.ENGINE_ID) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("face_clusters", "engine_id = ?", arrayOf(engineId))
            db.delete("cluster_person", "engine_id = ?", arrayOf(engineId))
            db.delete("cluster_summary", "engine_id = ?", arrayOf(engineId))
            db.delete("people", "engine_id = ?", arrayOf(engineId))
            setMeta(db, metaKey(engineId, KEY_GROUPING_DIRTY), "1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    private fun persistClusteringResult(
        result: FaceClustering.ClusteringResult,
        engineId: String,
        clearExisting: Boolean
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (clearExisting) {
                db.execSQL("UPDATE people SET cover_face_id = NULL WHERE engine_id = ? AND COALESCE(display_name, '') = '' AND COALESCE(is_hidden, 0) = 0 AND COALESCE(is_pinned, 0) = 0 AND COALESCE(is_me, 0) = 0", arrayOf(engineId))
                db.delete("face_clusters", "engine_id = ?", arrayOf(engineId))
                db.delete("cluster_summary", "engine_id = ?", arrayOf(engineId))
                db.delete("cluster_person", "engine_id = ?", arrayOf(engineId))
            }
            for ((faceId, clusterId) in result.assignments) {
                val cv = ContentValues().apply {
                    put("face_id", faceId)
                    put("cluster_id", clusterId)
                    put("engine_id", engineId)
                }
                db.insertWithOnConflict("face_clusters", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            for ((clusterId, mean) in result.means) {
                val cv = ContentValues().apply {
                    put("cluster_id", clusterId)
                    put("engine_id", engineId)
                    put("avg", encodeFloatArray(mean.mean))
                    put("count", mean.count)
                }
                db.insertWithOnConflict("cluster_summary", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            val now = System.currentTimeMillis()
            val allClusters = HashSet<String>(result.assignments.values)
            for (cid in allClusters) {
                val existingPerson = querySingleString(db, "SELECT person_id FROM cluster_person WHERE cluster_id = ?", arrayOf(cid))
                if (existingPerson == null) {
                    val preservedPersonId = result.clusterToPersonId[cid]
                    val pid = preservedPersonId ?: "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                    db.insertWithOnConflict(
                        "people",
                        null,
                        ContentValues().apply {
                            put("person_id", pid)
                            put("engine_id", engineId)
                            put("display_name", "")
                            put("is_hidden", 0)
                            put("is_pinned", 0)
                            put("updated_at", now)
                        },
                        SQLiteDatabase.CONFLICT_IGNORE
                    )
                    db.insertWithOnConflict(
                        "cluster_person",
                        null,
                        ContentValues().apply {
                            put("cluster_id", cid)
                            put("person_id", pid)
                            put("engine_id", engineId)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
            }
            if (clearExisting) {
                db.execSQL(
                    "DELETE FROM people WHERE engine_id = ? AND COALESCE(auto_detected_pet, 0) = 0 " +
                        "AND COALESCE(display_name, '') = '' AND COALESCE(is_hidden, 0) = 0 " +
                        "AND COALESCE(is_pinned, 0) = 0 AND COALESCE(is_me, 0) = 0 " +
                        "AND person_id NOT IN (SELECT person_id FROM cluster_person WHERE engine_id = ?) " +
                        "AND person_id NOT IN (SELECT person_id FROM pet_detections WHERE engine_id = ?)",
                    arrayOf(engineId, engineId, engineId)
                )
            }
            setMeta(db, metaKey(engineId, KEY_GROUPING_DIRTY), "0")
            setMeta(db, metaKey(engineId, KEY_GROUPING_ERROR), "")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    // ---- Person Management (Name, Merge, Split/Remove, Hide, Pin, Cover, Manual Tag) ----

    fun renamePerson(personId: String, newName: String) {
        val clean = newName.trim()
        val db = writableDatabase
        val engineId = resolvePersonEngineId(db, personId)
        val oldName = querySingleString(db, "SELECT display_name FROM people WHERE person_id = ?", arrayOf(personId)).orEmpty()
        val cv = ContentValues().apply {
            put("display_name", clean)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("people", cv, "person_id = ?", arrayOf(personId))
        if (oldName != clean) {
            val payload = JSONObject()
                .put("personId", personId)
                .put("oldName", oldName)
                .toString()
            recordCorrection(db, engineId, "rename", "Renamed to ${clean.ifBlank { "Unnamed" }}", payload)
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPersonHidden(personId: String, hidden: Boolean) {
        val cv = ContentValues().apply {
            put("is_hidden", if (hidden) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", cv, "person_id = ?", arrayOf(personId))
        invalidateCaches()
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPersonPinned(personId: String, pinned: Boolean) {
        val cv = ContentValues().apply {
            put("is_pinned", if (pinned) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", cv, "person_id = ?", arrayOf(personId))
        invalidateCaches()
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPeopleHiddenBatch(personIds: Collection<String>, hidden: Boolean) {
        if (personIds.isEmpty()) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("is_hidden", if (hidden) 1 else 0)
            put("updated_at", now)
        }
        db.beginTransaction()
        try {
            for (pid in personIds) {
                db.update("people", cv, "person_id = ?", arrayOf(pid))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches()
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPeoplePinnedBatch(personIds: Collection<String>, pinned: Boolean) {
        if (personIds.isEmpty()) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("is_pinned", if (pinned) 1 else 0)
            put("updated_at", now)
        }
        db.beginTransaction()
        try {
            for (pid in personIds) {
                db.update("people", cv, "person_id = ?", arrayOf(pid))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches()
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPersonCoverFace(personId: String, mediaUri: String, faceIndex: Int) {
        val engineId = resolvePersonEngineId(writableDatabase, personId)
        val cv = ContentValues().apply {
            put("cover_face_id", faceKey(engineId, mediaUri, faceIndex))
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", cv, "person_id = ?", arrayOf(personId))
        invalidateCaches(engineId)
        FaceStoreEvents.notifyPeopleUpdated()
    }

    /**
     * O(1) person merge: reassign all cluster_person rows from sourcePersonId -> targetPersonId.
     */
    fun mergePeople(sourcePersonId: String, targetPersonId: String) {
        if (sourcePersonId == targetPersonId) return
        val db = writableDatabase
        val engineId = resolvePersonEngineId(db, targetPersonId)
        db.beginTransaction()
        try {
            var srcName = ""
            var srcHidden = 0
            var srcPinned = 0
            var srcMe = 0
            var srcCover: String? = null
            db.rawQuery(
                "SELECT display_name, is_hidden, is_pinned, is_me, cover_face_id FROM people WHERE person_id = ?",
                arrayOf(sourcePersonId)
            ).use { c ->
                if (c.moveToFirst()) {
                    srcName = c.getString(0).orEmpty()
                    srcHidden = c.getInt(1)
                    srcPinned = c.getInt(2)
                    srcMe = c.getInt(3)
                    srcCover = c.getString(4)
                }
            }
            val movedClusters = JSONArray()
            db.rawQuery(
                "SELECT cluster_id FROM cluster_person WHERE person_id = ?",
                arrayOf(sourcePersonId)
            ).use { c ->
                while (c.moveToNext()) movedClusters.put(c.getString(0))
            }

            val cv = ContentValues().apply { put("person_id", targetPersonId) }
            db.update("cluster_person", cv, "person_id = ?", arrayOf(sourcePersonId))

            // Migrate person_facts and person_relations cleanly without self-loops or duplicates
            db.update("person_facts", cv, "person_id = ?", arrayOf(sourcePersonId))
            db.execSQL(
                "DELETE FROM person_relations WHERE (from_person_id = ? AND to_person_id = ?) OR (from_person_id = ? AND to_person_id = ?)",
                arrayOf(sourcePersonId, targetPersonId, targetPersonId, sourcePersonId)
            )
            db.execSQL(
                "UPDATE OR IGNORE person_relations SET from_person_id = ? WHERE from_person_id = ?",
                arrayOf(targetPersonId, sourcePersonId)
            )
            db.execSQL(
                "UPDATE OR IGNORE person_relations SET to_person_id = ? WHERE to_person_id = ?",
                arrayOf(targetPersonId, sourcePersonId)
            )
            db.delete("person_relations", "from_person_id = ? OR to_person_id = ?", arrayOf(sourcePersonId, sourcePersonId))

            db.delete("people", "person_id = ?", arrayOf(sourcePersonId))
            val targetUpdate = ContentValues().apply {
                put("updated_at", System.currentTimeMillis())
                if (srcMe != 0) put("is_me", 1)
            }
            db.update("people", targetUpdate, "person_id = ?", arrayOf(targetPersonId))

            val payload = JSONObject()
                .put("sourcePersonId", sourcePersonId)
                .put("targetPersonId", targetPersonId)
                .put("sourceName", srcName)
                .put("sourceHidden", srcHidden)
                .put("sourcePinned", srcPinned)
                .put("sourceMe", srcMe)
                .put("sourceCover", srcCover ?: JSONObject.NULL)
                .put("movedClusters", movedClusters)
                .toString()
            recordCorrection(db, engineId, "merge", "Merged people", payload)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    /**
     * Single-transaction multi-person merge: avoids N sequential transactions and N UI reload storms.
     */
    fun mergePeopleBatch(sourcePersonIds: List<String>, targetPersonId: String) {
        val sources = sourcePersonIds.distinct().filter { it != targetPersonId }
        if (sources.isEmpty()) return
        val db = writableDatabase
        val engineId = resolvePersonEngineId(db, targetPersonId)
        db.beginTransaction()
        try {
            var anySrcMe = false
            val cvTarget = ContentValues().apply { put("person_id", targetPersonId) }
            for (sourcePersonId in sources) {
                var srcName = ""
                var srcHidden = 0
                var srcPinned = 0
                var srcMe = 0
                var srcCover: String? = null
                db.rawQuery(
                    "SELECT display_name, is_hidden, is_pinned, is_me, cover_face_id FROM people WHERE person_id = ?",
                    arrayOf(sourcePersonId)
                ).use { c ->
                    if (c.moveToFirst()) {
                        srcName = c.getString(0).orEmpty()
                        srcHidden = c.getInt(1)
                        srcPinned = c.getInt(2)
                        srcMe = c.getInt(3)
                        srcCover = c.getString(4)
                    } else {
                        continue
                    }
                }
                if (srcMe != 0) anySrcMe = true
                val movedClusters = JSONArray()
                db.rawQuery(
                    "SELECT cluster_id FROM cluster_person WHERE person_id = ?",
                    arrayOf(sourcePersonId)
                ).use { c ->
                    while (c.moveToNext()) movedClusters.put(c.getString(0))
                }
                db.update("cluster_person", cvTarget, "person_id = ?", arrayOf(sourcePersonId))
                db.update("person_facts", cvTarget, "person_id = ?", arrayOf(sourcePersonId))
                db.execSQL(
                    "DELETE FROM person_relations WHERE (from_person_id = ? AND to_person_id = ?) OR (from_person_id = ? AND to_person_id = ?)",
                    arrayOf(sourcePersonId, targetPersonId, targetPersonId, sourcePersonId)
                )
                db.execSQL(
                    "UPDATE OR IGNORE person_relations SET from_person_id = ? WHERE from_person_id = ?",
                    arrayOf(targetPersonId, sourcePersonId)
                )
                db.execSQL(
                    "UPDATE OR IGNORE person_relations SET to_person_id = ? WHERE to_person_id = ?",
                    arrayOf(targetPersonId, sourcePersonId)
                )
                db.delete("person_relations", "from_person_id = ? OR to_person_id = ?", arrayOf(sourcePersonId, sourcePersonId))
                db.delete("people", "person_id = ?", arrayOf(sourcePersonId))

                val payload = JSONObject()
                    .put("sourcePersonId", sourcePersonId)
                    .put("targetPersonId", targetPersonId)
                    .put("sourceName", srcName)
                    .put("sourceHidden", srcHidden)
                    .put("sourcePinned", srcPinned)
                    .put("sourceMe", srcMe)
                    .put("sourceCover", srcCover ?: JSONObject.NULL)
                    .put("movedClusters", movedClusters)
                    .toString()
                recordCorrection(db, engineId, "merge", "Merged people", payload)
            }
            val targetUpdate = ContentValues().apply {
                put("updated_at", System.currentTimeMillis())
                if (anySrcMe) put("is_me", 1)
            }
            db.update("people", targetUpdate, "person_id = ?", arrayOf(targetPersonId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    /**
     * Removes a face from its current person, records `not_person_feedback` for its old cluster,
     * and moves it into a fresh standalone cluster.
     */
    fun removeFaceFromPerson(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        val faceId = faceKey(engineId, mediaUri, faceIndex)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
            if (oldCluster != null) {
                db.insertWithOnConflict(
                    "not_person_feedback",
                    null,
                    ContentValues().apply {
                        put("face_id", faceId)
                        put("cluster_id", oldCluster)
                    },
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            }
            db.execSQL("UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ?", arrayOf(faceId))
            val newCluster = FaceClustering.newClusterId()
            val newPersonId = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            db.insertWithOnConflict(
                "face_clusters",
                null,
                ContentValues().apply {
                    put("face_id", faceId)
                    put("cluster_id", newCluster)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.insertWithOnConflict(
                "people",
                null,
                ContentValues().apply {
                    put("person_id", newPersonId)
                    put("engine_id", engineId)
                    put("display_name", "")
                    put("updated_at", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_IGNORE
            )
            db.insertWithOnConflict(
                "cluster_person",
                null,
                ContentValues().apply {
                    put("cluster_id", newCluster)
                    put("person_id", newPersonId)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            if (oldCluster != null) {
                val payload = JSONObject()
                    .put("faceId", faceId)
                    .put("oldCluster", oldCluster)
                    .put("newCluster", newCluster)
                    .put("newPersonId", newPersonId)
                    .toString()
                recordCorrection(db, engineId, "remove_face", "Removed face from person", payload)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    fun assignFaceToPerson(mediaUri: String, faceIndex: Int, targetPersonId: String, engineId: String? = null) {
        val db = writableDatabase
        val resolvedEngine = engineId ?: resolvePersonEngineId(db, targetPersonId)
        val faceId = faceKey(resolvedEngine, mediaUri, faceIndex)
        db.beginTransaction()
        try {
            val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
            val targetCluster = querySingleString(
                db,
                "SELECT cluster_id FROM cluster_person WHERE person_id = ? LIMIT 1",
                arrayOf(targetPersonId)
            ) ?: FaceClustering.newClusterId().also { cid ->
                db.insertWithOnConflict(
                    "cluster_person",
                    null,
                    ContentValues().apply {
                        put("cluster_id", cid)
                        put("person_id", targetPersonId)
                        put("engine_id", resolvedEngine)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.execSQL(
                "UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ? AND person_id != ?",
                arrayOf(faceId, targetPersonId)
            )
            db.insertWithOnConflict(
                "face_clusters",
                null,
                ContentValues().apply {
                    put("face_id", faceId)
                    put("cluster_id", targetCluster)
                    put("engine_id", resolvedEngine)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            if (oldCluster != null && oldCluster != targetCluster) {
                val payload = JSONObject()
                    .put("faceId", faceId)
                    .put("oldCluster", oldCluster)
                    .put("newCluster", targetCluster)
                    .toString()
                recordCorrection(db, resolvedEngine, "assign_face", "Moved face to person", payload)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(resolvedEngine)
        FaceStoreEvents.notifyAllUpdated()
    }

    fun createPersonWithName(name: String, engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): String {
        val pid = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val cid = FaceClustering.newClusterId()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "people",
                null,
                ContentValues().apply {
                    put("person_id", pid)
                    put("engine_id", engineId)
                    put("display_name", name.trim())
                    put("updated_at", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.insertWithOnConflict(
                "cluster_person",
                null,
                ContentValues().apply {
                    put("cluster_id", cid)
                    put("person_id", pid)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyPeopleUpdated()
        return pid
    }

    fun ensurePersonForFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String {
        val faceId = faceKey(engineId, mediaUri, faceIndex)
        val db = writableDatabase
        val existing = querySingleString(
            db,
            """
            SELECT cp.person_id FROM face_clusters fc
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE fc.face_id = ?
            """.trimIndent(),
            arrayOf(faceId)
        )
        if (existing != null) return existing
        val pid = createPersonWithName("", engineId)
        assignFaceToPerson(mediaUri, faceIndex, pid, engineId)
        return pid
    }

    fun addManualFaceTag(
        mediaUri: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        targetPersonId: String? = null,
        newPersonName: String? = null,
        rawEmbedding: FloatArray? = null,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String {
        val pid = targetPersonId ?: createPersonWithName(newPersonName.orEmpty(), engineId)
        val resolvedEngine = if (targetPersonId != null) resolvePersonEngineId(writableDatabase, targetPersonId) else engineId
        val nextIdx = (querySingleInt(
            readableDatabase,
            "SELECT MAX(face_index) FROM faces WHERE media_uri = ? AND engine_id = ?",
            arrayOf(mediaUri, resolvedEngine)
        ) ?: -1) + 1
        val faceId = faceKey(resolvedEngine, mediaUri, nextIdx)
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "faces",
                null,
                ContentValues().apply {
                    put("face_id", faceId)
                    put("engine_id", resolvedEngine)
                    put("media_uri", mediaUri)
                    put("face_index", nextIdx)
                    put("box_left", left)
                    put("box_top", top)
                    put("box_right", right)
                    put("box_bottom", bottom)
                    put("embedding", encodeFloatArray(rawEmbedding ?: FloatArray(0)))
                    put("score", 1.0f)
                    put("blur", 10_000f)
                    put("is_sideways", 0)
                    put("creation_time", System.currentTimeMillis())
                    put("model_version", resolvedEngine)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        assignFaceToPerson(mediaUri, nextIdx, pid, resolvedEngine)
        return pid
    }

    fun updateFaceBoundingBox(
        mediaUri: String,
        faceIndex: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        engineId: String? = null
    ) {
        val cv = ContentValues().apply {
            put("box_left", left)
            put("box_top", top)
            put("box_right", right)
            put("box_bottom", bottom)
        }
        if (engineId != null) {
            writableDatabase.update("faces", cv, "face_id = ?", arrayOf(faceKey(engineId, mediaUri, faceIndex)))
        } else {
            writableDatabase.update("faces", cv, "media_uri = ? AND face_index = ?", arrayOf(mediaUri, faceIndex.toString()))
        }
        FaceThumbnailFetcher.clearMetadataCache()
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    fun deleteFace(mediaUri: String, faceIndex: Int, engineId: String? = null) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (engineId != null) {
                val fid = faceKey(engineId, mediaUri, faceIndex)
                db.execSQL("UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ?", arrayOf(fid))
                db.delete("face_clusters", "face_id = ?", arrayOf(fid))
                db.delete("not_person_feedback", "face_id = ?", arrayOf(fid))
                db.delete("faces", "face_id = ?", arrayOf(fid))
            } else {
                db.execSQL(
                    "UPDATE people SET cover_face_id = NULL WHERE cover_face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND face_index = ?)",
                    arrayOf(mediaUri, faceIndex.toString())
                )
                db.execSQL(
                    "DELETE FROM face_clusters WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND face_index = ?)",
                    arrayOf(mediaUri, faceIndex.toString())
                )
                db.execSQL(
                    "DELETE FROM not_person_feedback WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND face_index = ?)",
                    arrayOf(mediaUri, faceIndex.toString())
                )
                db.delete("faces", "media_uri = ? AND face_index = ?", arrayOf(mediaUri, faceIndex.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }


    fun loadAllPeopleCached(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        loadAllPeople(engineId)

    fun dismissFaces(
        faces: List<Pair<String, Int>>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        for ((uri, idx) in faces) {
            removeFaceFromPerson(uri, idx, engineId)
        }
    }

    fun assignFacesToPerson(
        faces: List<Pair<String, Int>>,
        targetPersonId: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        for ((uri, idx) in faces) {
            assignFaceToPerson(uri, idx, targetPersonId, engineId)
        }
    }

    fun splitFacesIntoNewPerson(
        faces: List<Pair<String, Int>>,
        newPersonName: String = "",
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String {
        val pid = createPersonWithName(newPersonName, engineId)
        for ((uri, idx) in faces) {
            assignFaceToPerson(uri, idx, pid, engineId)
        }
        return pid
    }


    fun getFailedMedia(engineId: String = YoloFaceConstants.ENGINE_ID): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        readableDatabase.rawQuery(
            "SELECT media_uri, COALESCE(error_message, '') FROM indexed_media WHERE status = 'FAILED' AND engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) out.add(c.getString(0) to c.getString(1))
        }
        return out
    }

    fun indexedMediaCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val done = getIndexedMediaUris(engineId)
        return if (uris.isEmpty()) done.size else uris.count { it in done }
    }

    fun failedMediaCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val failed = getFailedMedia(engineId).map { it.first }.toHashSet()
        return if (uris.isEmpty()) failed.size else uris.count { it in failed }
    }

    // ---- Queries & Caching ----

    fun prewarmActivePeopleCache(context: Context) {
        runCatching {
            val engineId = FaceRecognitionSettings.getActiveEngine(context)
            loadVisiblePeopleCached(engineId)
        }
    }

    fun getCachedVisiblePeople(engineId: String = YoloFaceConstants.ENGINE_ID): List<PersonSummary>? =
        visibleCacheByEngine[engineId]?.third

    fun isVisiblePeopleCacheFresh(engineId: String = YoloFaceConstants.ENGINE_ID): Boolean {
        val entry = visibleCacheByEngine[engineId] ?: return false
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId).coerceAtLeast(1)
        return entry.first == FaceStoreEvents.currentVersion() && entry.second == minFaces
    }

    private fun readVisiblePeopleSnapshot(engineId: String, minFaces: Int): List<PersonSummary>? {
        return runCatching {
            readableDatabase.rawQuery(
                "SELECT min_faces, payload FROM people_summary_snapshot WHERE engine_id = ? LIMIT 1",
                arrayOf(engineId)
            ).use { c ->
                if (!c.moveToFirst()) return null
                if (c.getInt(0) != minFaces) return null
                val arr = JSONArray(c.getString(1))
                val out = ArrayList<PersonSummary>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val hasBounds = o.optBoolean("hb", false)
                    val bounds = if (hasBounds) {
                        RectF(
                            o.optDouble("bl", 0.0).toFloat(),
                            o.optDouble("bt", 0.0).toFloat(),
                            o.optDouble("br", 0.0).toFloat(),
                            o.optDouble("bb", 0.0).toFloat()
                        )
                    } else null
                    out.add(
                        PersonSummary(
                            id = o.getString("id"),
                            displayName = o.optString("n", ""),
                            faceCount = o.optInt("fc", 0),
                            sampleUri = o.optString("su", "").takeIf { it.isNotEmpty() },
                            isHidden = o.optBoolean("h", false),
                            isNamed = o.optBoolean("in", false),
                            clusterCount = o.optInt("cc", 0),
                            updatedAt = o.optLong("ua", 0L),
                            engineId = o.optString("e", engineId),
                            portraitUri = o.optString("pu", "").takeIf { it.isNotEmpty() },
                            portraitFaceIndex = if (o.has("pi") && !o.isNull("pi")) o.getInt("pi") else null,
                            portraitBounds = bounds,
                            isPinned = o.optBoolean("ip", false),
                            isMe = o.optBoolean("im", false),
                            isPet = o.optBoolean("pet", false),
                            entityType = o.optString("et", "human"),
                            petSpecies = o.optString("ps", ""),
                            autoDetectedPet = o.optBoolean("adp", false),
                            petConfidence = o.optDouble("pc", 0.0).toFloat()
                        )
                    )
                }
                out
            }
        }.getOrNull()
    }

    private fun writeVisiblePeopleSnapshot(engineId: String, minFaces: Int, people: List<PersonSummary>) {
        runCatching {
            val arr = JSONArray()
            for (p in people) {
                val o = JSONObject()
                o.put("id", p.id)
                o.put("n", p.displayName)
                o.put("fc", p.faceCount)
                if (!p.sampleUri.isNullOrEmpty()) o.put("su", p.sampleUri)
                o.put("h", p.isHidden)
                o.put("in", p.isNamed)
                o.put("cc", p.clusterCount)
                o.put("ua", p.updatedAt)
                o.put("e", p.engineId)
                if (!p.portraitUri.isNullOrEmpty()) o.put("pu", p.portraitUri)
                if (p.portraitFaceIndex != null) o.put("pi", p.portraitFaceIndex)
                val b = p.portraitBounds
                if (b != null) {
                    o.put("hb", true)
                    o.put("bl", b.left.toDouble())
                    o.put("bt", b.top.toDouble())
                    o.put("br", b.right.toDouble())
                    o.put("bb", b.bottom.toDouble())
                }
                o.put("ip", p.isPinned)
                o.put("im", p.isMe)
                o.put("pet", p.isPet)
                o.put("et", p.entityType)
                o.put("ps", p.petSpecies)
                o.put("adp", p.autoDetectedPet)
                o.put("pc", p.petConfidence.toDouble())
                arr.put(o)
            }
            val cv = ContentValues().apply {
                put("engine_id", engineId)
                put("min_faces", minFaces)
                put("payload", arr.toString())
                put("updated_at", System.currentTimeMillis())
            }
            writableDatabase.insertWithOnConflict("people_summary_snapshot", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    fun loadVisiblePeopleCached(engineId: String = YoloFaceConstants.ENGINE_ID): List<PersonSummary> {
        val v = FaceStoreEvents.currentVersion()
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
        val cached = visibleCacheByEngine[engineId]
        if (cached != null && cached.first == v && cached.second == minFaces) return cached.third
        val snapshot = readVisiblePeopleSnapshot(engineId, minFaces)
        if (snapshot != null) {
            visibleCacheByEngine[engineId] = Triple(v, minFaces, snapshot)
            return snapshot
        }
        val loaded = loadPeople(engineId = engineId, includeHidden = false, minFacesForUnnamed = minFaces)
        visibleCacheByEngine[engineId] = Triple(v, minFaces, loaded)
        writeVisiblePeopleSnapshot(engineId, minFaces, loaded)
        return loaded
    }

    fun loadHiddenPeople(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        loadPeople(engineId = engineId, includeHidden = true, minFacesForUnnamed = 1, onlyHidden = true)

    fun loadAllPeople(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        loadPeople(engineId = engineId, includeHidden = true, minFacesForUnnamed = 1)

    private fun loadPeople(
        engineId: String,
        includeHidden: Boolean,
        minFacesForUnnamed: Int,
        onlyHidden: Boolean = false
    ): List<PersonSummary> {
        val whereClause = when {
            onlyHidden -> "WHERE p.engine_id = ? AND p.is_hidden = 1"
            includeHidden -> "WHERE p.engine_id = ?"
            else -> "WHERE p.engine_id = ? AND p.is_hidden = 0"
        }
        val sql = """
            SELECT
                p.person_id,
                p.display_name,
                p.is_hidden,
                p.is_pinned,
                p.is_me,
                COALESCE(p.is_pet, 0),
                COALESCE(p.entity_type, 'human'),
                COALESCE(p.pet_species, ''),
                COALESCE(p.auto_detected_pet, 0),
                COALESCE(p.pet_confidence, 0.0),
                p.cover_face_id,
                p.updated_at,
                COUNT(DISTINCT fc.face_id) AS face_count,
                COUNT(DISTINCT cp.cluster_id) AS cluster_count
            FROM people p
            JOIN cluster_person cp ON p.person_id = cp.person_id
            JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id
            $whereClause
            GROUP BY p.person_id
            ORDER BY p.is_me DESC, p.is_pinned DESC, (CASE WHEN LENGTH(TRIM(p.display_name)) > 0 THEN 0 ELSE 1 END) ASC, face_count DESC
        """.trimIndent()

        class RawPersonRow(
            val pid: String,
            val name: String,
            val hidden: Boolean,
            val pinned: Boolean,
            val isMe: Boolean,
            val isPetFlag: Boolean,
            val entityType: String,
            val petSpecies: String,
            val autoDetectedPet: Boolean,
            val petConfidence: Float,
            val coverFaceId: String?,
            val updatedAt: Long,
            val count: Int,
            val clusterCount: Int,
            val isNamed: Boolean
        )

        val rows = ArrayList<RawPersonRow>()
        val neededIds = HashSet<String>()
        val seenIds = HashSet<String>()
        readableDatabase.rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                val name = c.getString(1).orEmpty()
                val hidden = c.getInt(2) != 0
                val pinned = c.getInt(3) != 0
                val isMe = c.getInt(4) != 0
                val isPetFlag = c.getInt(5) != 0
                val entityType = c.getString(6).orEmpty().ifBlank { "human" }
                val petSpecies = c.getString(7).orEmpty()
                val autoDetectedPet = c.getInt(8) != 0
                val petConfidence = c.getFloat(9)
                val coverFaceId = c.getString(10)
                val updatedAt = c.getLong(11)
                val count = c.getInt(12)
                val clusterCount = c.getInt(13)
                val isNamed = name.isNotBlank()
                if (!isNamed && !hidden && !isMe && count < minFacesForUnnamed) continue
                neededIds.add(pid)
                seenIds.add(pid)
                rows.add(
                    RawPersonRow(
                        pid, name, hidden, pinned, isMe, isPetFlag, entityType,
                        petSpecies, autoDetectedPet, petConfidence, coverFaceId,
                        updatedAt, count, clusterCount, isNamed
                    )
                )
            }
        }

        val portraitsByPerson = if (neededIds.isEmpty()) {
            emptyMap()
        } else {
            batchPickPortraitFaces(engineId, neededIds)
        }

        val result = ArrayList<PersonSummary>(rows.size)
        for (r in rows) {
            val portrait = portraitsByPerson[r.pid] ?: pickPortraitFace(r.pid, r.coverFaceId, engineId)
            result.add(
                PersonSummary(
                    id = r.pid,
                    displayName = r.name,
                    faceCount = r.count,
                    sampleUri = portrait?.mediaUri,
                    isHidden = r.hidden,
                    isNamed = r.isNamed,
                    clusterCount = r.clusterCount,
                    updatedAt = r.updatedAt,
                    engineId = engineId,
                    portraitUri = portrait?.mediaUri,
                    portraitFaceIndex = portrait?.faceIndex,
                    portraitBounds = portrait?.let { RectF(it.boxLeft, it.boxTop, it.boxRight, it.boxBottom) },
                    isPinned = r.pinned,
                    isMe = r.isMe,
                    isPet = r.isPetFlag || r.entityType == "pet",
                    entityType = r.entityType,
                    petSpecies = r.petSpecies,
                    autoDetectedPet = r.autoDetectedPet,
                    petConfidence = r.petConfidence
                )
            )
        }

        // Also include automatic pet identities backed by `pet_detections`.
        val petSql = """
            SELECT
                p.person_id,
                p.display_name,
                p.is_hidden,
                p.is_pinned,
                COALESCE(p.pet_species, ''),
                COALESCE(p.auto_detected_pet, 1),
                COALESCE(p.pet_confidence, 0.0),
                p.updated_at,
                COUNT(DISTINCT pd.id) AS det_count,
                MIN(pd.media_uri) AS sample_uri
            FROM people p
            JOIN pet_detections pd ON p.person_id = pd.person_id AND pd.engine_id = p.engine_id
            $whereClause
            GROUP BY p.person_id
            ORDER BY p.is_pinned DESC, (CASE WHEN LENGTH(TRIM(p.display_name)) > 0 THEN 0 ELSE 1 END) ASC, det_count DESC
        """.trimIndent()
        readableDatabase.rawQuery(petSql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                if (pid in seenIds) continue
                val name = c.getString(1).orEmpty()
                val hidden = c.getInt(2) != 0
                val pinned = c.getInt(3) != 0
                val petSpecies = c.getString(4).orEmpty()
                val autoDetectedPet = c.getInt(5) != 0
                val petConfidence = c.getFloat(6)
                val updatedAt = c.getLong(7)
                val count = c.getInt(8)
                val sampleUri = c.getString(9)
                result.add(
                    PersonSummary(
                        id = pid,
                        displayName = name,
                        faceCount = count,
                        sampleUri = sampleUri,
                        isHidden = hidden,
                        isNamed = name.isNotBlank(),
                        clusterCount = 1,
                        updatedAt = updatedAt,
                        engineId = engineId,
                        portraitUri = sampleUri,
                        portraitFaceIndex = null,
                        portraitBounds = null,
                        isPinned = pinned,
                        isMe = false,
                        isPet = true,
                        entityType = "pet",
                        petSpecies = petSpecies,
                        autoDetectedPet = autoDetectedPet,
                        petConfidence = petConfidence
                    )
                )
            }
        }
        return result
    }

    private fun looksLikeVideoUriString(uri: String): Boolean {
        if (uri.contains("/video/", ignoreCase = true)) return true
        val lower = uri.lowercase()
        return lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".mov") ||
            lower.endsWith(".webm") || lower.endsWith(".3gp") || lower.endsWith(".avi")
    }

    private fun isBetterPortraitCandidate(
        candValidBox: Boolean,
        candIsVideo: Boolean,
        candSideways: Boolean,
        candScore: Float,
        candBlur: Float,
        candUri: String,
        candIndex: Int,
        cur: StoredFace
    ): Boolean {
        val curValidBox = cur.boxRight > cur.boxLeft && cur.boxBottom > cur.boxTop
        if (candValidBox != curValidBox) return candValidBox
        val curIsVideo = looksLikeVideoUriString(cur.mediaUri)
        if (candIsVideo != curIsVideo) return !candIsVideo
        if (candSideways != cur.isSideways) return !candSideways
        if (candScore != cur.confidence) return candScore > cur.confidence
        if (candBlur != cur.blurValue) return candBlur > cur.blurValue
        val uriCmp = candUri.compareTo(cur.mediaUri)
        if (uriCmp != 0) return uriCmp < 0
        return candIndex < cur.faceIndex
    }

    /**
     * Fast cover-first portrait resolution:
     * 1. Reads persisted `people.cover_face_id` via PK join AND verifies the cover face still
     *    belongs to that person with a valid bounding box.
     * 2. Only if any needed person lacks a valid persisted cover, does a single unordered linear
     *    scan in Kotlin (avoiding SQLite's expensive 6-column temp B-tree sort) and persists the
     *    chosen `cover_face_id` so subsequent loads stay instant.
     */
    private fun batchPickPortraitFaces(
        engineId: String,
        neededPersonIds: Set<String>? = null
    ): Map<String, StoredFace> {
        val db = readableDatabase
        val out = HashMap<String, StoredFace>()
        // 1. Persisted / user-selected cover faces verified to belong to this person
        val coverSql = """
            SELECT p.person_id, f.media_uri, f.face_index, fc.cluster_id,
                   f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways
            FROM people p
            JOIN faces f ON p.cover_face_id = f.face_id
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id AND cp.person_id = p.person_id
            WHERE p.engine_id = ?
              AND p.cover_face_id IS NOT NULL AND p.cover_face_id != ''
              AND f.box_right > f.box_left AND f.box_bottom > f.box_top
        """.trimIndent()
        db.rawQuery(coverSql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                if (neededPersonIds != null && pid !in neededPersonIds) continue
                out[pid] = StoredFace(
                    mediaUri = c.getString(1),
                    faceIndex = c.getInt(2),
                    clusterId = c.getString(3),
                    embedding = FloatArray(0),
                    personId = pid,
                    boxLeft = c.getFloat(4),
                    boxTop = c.getFloat(5),
                    boxRight = c.getFloat(6),
                    boxBottom = c.getFloat(7),
                    confidence = c.getFloat(8),
                    blurValue = c.getFloat(9),
                    isSideways = c.getInt(10) != 0,
                    engineId = engineId
                )
            }
        }

        // Fast exit when every requested person already has a valid persisted cover face
        if (neededPersonIds != null && out.size >= neededPersonIds.size) {
            return out
        }

        val missingIds = neededPersonIds?.filterTo(HashSet()) { it !in out }
        // 2. Single unordered linear pass (no SQLite temp B-tree sort) for people missing/stale covers
        val fallbackSql = """
            SELECT cp.person_id, f.face_id, f.media_uri, f.face_index, fc.cluster_id,
                   f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.engine_id = ?
        """.trimIndent()
        val chosenFaceIds = HashMap<String, String>()
        db.rawQuery(fallbackSql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                if (missingIds != null && pid !in missingIds) continue
                if (missingIds == null && pid in out && pid !in chosenFaceIds) continue
                val faceId = c.getString(1)
                val uri = c.getString(2)
                val faceIndex = c.getInt(3)
                val boxL = c.getFloat(5)
                val boxT = c.getFloat(6)
                val boxR = c.getFloat(7)
                val boxB = c.getFloat(8)
                val score = c.getFloat(9)
                val blur = c.getFloat(10)
                val isSideways = c.getInt(11) != 0
                val validBox = boxR > boxL && boxB > boxT
                val isVideo = looksLikeVideoUriString(uri)
                val existing = out[pid]
                if (existing == null || isBetterPortraitCandidate(validBox, isVideo, isSideways, score, blur, uri, faceIndex, existing)) {
                    out[pid] = StoredFace(
                        mediaUri = uri,
                        faceIndex = faceIndex,
                        clusterId = c.getString(4),
                        embedding = FloatArray(0),
                        personId = pid,
                        boxLeft = boxL,
                        boxTop = boxT,
                        boxRight = boxR,
                        boxBottom = boxB,
                        confidence = score,
                        blurValue = blur,
                        isSideways = isSideways,
                        engineId = engineId
                    )
                    chosenFaceIds[pid] = faceId
                }
            }
        }

        // Persist valid auto-picked cover_face_id (also healing any stale/orphaned cover_face_id)
        if (chosenFaceIds.isNotEmpty()) {
            runCatching {
                val wdb = writableDatabase
                if (!wdb.inTransaction()) {
                    wdb.beginTransaction()
                    try {
                        val stmt = wdb.compileStatement(
                            "UPDATE people SET cover_face_id = ? WHERE person_id = ?"
                        )
                        for ((pid, fid) in chosenFaceIds) {
                            stmt.clearBindings()
                            stmt.bindString(1, fid)
                            stmt.bindString(2, pid)
                            stmt.executeUpdateDelete()
                        }
                        wdb.setTransactionSuccessful()
                    } finally {
                        wdb.endTransaction()
                    }
                }
            }
        }
        return out
    }

    private fun pickPortraitFace(personId: String, coverFaceId: String?, engineId: String): StoredFace? {
        if (!coverFaceId.isNullOrBlank()) {
            getFaceById(coverFaceId)?.takeIf {
                it.personId == personId && it.boxRight > it.boxLeft && it.boxBottom > it.boxTop
            }?.let { return it }
        }
        val sql = """
            SELECT f.media_uri, f.face_index, fc.cluster_id, f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE cp.person_id = ?
            ORDER BY f.is_sideways ASC, f.score DESC, f.blur DESC, f.media_uri ASC, f.face_index ASC
            LIMIT 1
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(personId)).use { c ->
            if (c.moveToFirst()) {
                return StoredFace(
                    mediaUri = c.getString(0),
                    faceIndex = c.getInt(1),
                    clusterId = c.getString(2),
                    embedding = FloatArray(0),
                    personId = personId,
                    boxLeft = c.getFloat(3),
                    boxTop = c.getFloat(4),
                    boxRight = c.getFloat(5),
                    boxBottom = c.getFloat(6),
                    confidence = c.getFloat(7),
                    blurValue = c.getFloat(8),
                    isSideways = c.getInt(9) != 0,
                    engineId = engineId
                )
            }
        }
        return null
    }

    fun getCachedFacesForPerson(personId: String): List<StoredFace>? =
        personFacesCache[personId]

    fun preloadAllPeopleFaces(engineId: String = YoloFaceConstants.ENGINE_ID) {
        if (allFacesPreloadedEngine == engineId && personFacesCache.isNotEmpty()) return
        val sql = """
            SELECT cp.person_id, f.media_uri, f.face_index, fc.cluster_id, f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways, f.engine_id
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.engine_id = ?
            ORDER BY f.creation_time DESC
        """.trimIndent()
        val grouped = HashMap<String, ArrayList<StoredFace>>(64)
        readableDatabase.rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                grouped.getOrPut(pid) { ArrayList() }.add(
                    StoredFace(
                        mediaUri = c.getString(1),
                        faceIndex = c.getInt(2),
                        clusterId = c.getString(3),
                        embedding = FloatArray(0),
                        personId = pid,
                        boxLeft = c.getFloat(4),
                        boxTop = c.getFloat(5),
                        boxRight = c.getFloat(6),
                        boxBottom = c.getFloat(7),
                        confidence = c.getFloat(8),
                        blurValue = c.getFloat(9),
                        isSideways = c.getInt(10) != 0,
                        engineId = c.getString(11)
                    )
                )
            }
        }
        for ((pid, faces) in grouped) {
            personFacesCache[pid] = faces
        }
        allFacesPreloadedEngine = engineId
    }

    fun facesForPerson(personId: String): List<StoredFace> {
        personFacesCache[personId]?.let { return it }
        val sql = """
            SELECT f.media_uri, f.face_index, fc.cluster_id, f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways, f.engine_id
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE cp.person_id = ?
            ORDER BY f.creation_time DESC
        """.trimIndent()
        val list = ArrayList<StoredFace>()
        readableDatabase.rawQuery(sql, arrayOf(personId)).use { c ->
            while (c.moveToNext()) {
                list.add(
                    StoredFace(
                        mediaUri = c.getString(0),
                        faceIndex = c.getInt(1),
                        clusterId = c.getString(2),
                        embedding = FloatArray(0),
                        personId = personId,
                        boxLeft = c.getFloat(3),
                        boxTop = c.getFloat(4),
                        boxRight = c.getFloat(5),
                        boxBottom = c.getFloat(6),
                        confidence = c.getFloat(7),
                        blurValue = c.getFloat(8),
                        isSideways = c.getInt(9) != 0,
                        engineId = c.getString(10)
                    )
                )
            }
        }
        personFacesCache[personId] = list
        return list
    }

    fun mediaUrisForPerson(personId: String): Set<String> {
        val out = LinkedHashSet<String>()
        val sql = """
            SELECT DISTINCT f.media_uri FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE cp.person_id = ?
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(personId)).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        runCatching {
            readableDatabase.rawQuery(
                "SELECT DISTINCT media_uri FROM pet_detections WHERE person_id = ?",
                arrayOf(personId)
            ).use { c ->
                while (c.moveToNext()) c.getString(0)?.let { out.add(it) }
            }
        }
        return out
    }

    fun facesForMedia(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): List<DetectedMediaFace> {
        val sql = """
            SELECT f.media_uri, f.face_index, COALESCE(fc.cluster_id, ''), COALESCE(p.display_name, ''), p.person_id,
                   f.box_left, f.box_top, f.box_right, f.box_bottom
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            LEFT JOIN people p ON cp.person_id = p.person_id
            WHERE f.media_uri = ? AND f.engine_id = ?
            ORDER BY f.face_index ASC
        """.trimIndent()
        val out = ArrayList<DetectedMediaFace>()
        readableDatabase.rawQuery(sql, arrayOf(mediaUri, engineId)).use { c ->
            while (c.moveToNext()) {
                out.add(
                    DetectedMediaFace(
                        mediaUri = c.getString(0),
                        faceIndex = c.getInt(1),
                        clusterId = c.getString(2),
                        displayName = c.getString(3),
                        personId = c.getString(4),
                        boxLeft = c.getFloat(5),
                        boxTop = c.getFloat(6),
                        boxRight = c.getFloat(7),
                        boxBottom = c.getFloat(8),
                        engineId = engineId,
                        portraitMediaUri = c.getString(0),
                        portraitFaceIndex = c.getInt(1)
                    )
                )
            }
        }
        return out
    }

    fun getFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): StoredFace? = getFaceById(faceKey(engineId, mediaUri, faceIndex))

    private fun getFaceById(faceId: String): StoredFace? {
        val sql = """
            SELECT f.media_uri, f.face_index, COALESCE(fc.cluster_id, ''), cp.person_id,
                   f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways, f.engine_id
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.face_id = ?
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(faceId)).use { c ->
            if (c.moveToFirst()) {
                return StoredFace(
                    mediaUri = c.getString(0),
                    faceIndex = c.getInt(1),
                    clusterId = c.getString(2),
                    embedding = FloatArray(0),
                    personId = c.getString(3),
                    boxLeft = c.getFloat(4),
                    boxTop = c.getFloat(5),
                    boxRight = c.getFloat(6),
                    boxBottom = c.getFloat(7),
                    confidence = c.getFloat(8),
                    blurValue = c.getFloat(9),
                    isSideways = c.getInt(10) != 0,
                    engineId = c.getString(11)
                )
            }
        }
        return null
    }

    fun namedPeopleForMedia(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): List<String> = facesForMedia(mediaUri, engineId).mapNotNull { it.displayName.takeIf(String::isNotBlank) }.distinct()

    fun personMediaIndex(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        allowedUris: Collection<String>? = null
    ): Map<String, PersonMediaIndex> {
        val filter = allowedUris?.toHashSet()
        val byPerson = HashMap<String, MutableSet<String>>()
        val counts = HashMap<String, Int>()
        val sql = """
            SELECT cp.person_id, f.media_uri
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.engine_id = ?
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                val uri = c.getString(1)
                if (filter != null && uri !in filter) continue
                byPerson.getOrPut(pid) { LinkedHashSet() }.add(uri)
                counts[pid] = (counts[pid] ?: 0) + 1
            }
        }
        runCatching {
            readableDatabase.rawQuery(
                "SELECT person_id, media_uri FROM pet_detections WHERE engine_id = ?",
                arrayOf(engineId)
            ).use { c ->
                while (c.moveToNext()) {
                    val pid = c.getString(0) ?: continue
                    val uri = c.getString(1) ?: continue
                    if (filter != null && uri !in filter) continue
                    byPerson.getOrPut(pid) { LinkedHashSet() }.add(uri)
                    counts[pid] = (counts[pid] ?: 0) + 1
                }
            }
        }
        return byPerson.mapValues { (pid, uris) -> PersonMediaIndex(counts[pid] ?: uris.size, uris) }
    }

    fun getMediaUrisWithFaces(engineId: String = YoloFaceConstants.ENGINE_ID): Set<String> {
        val set = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT media_uri FROM faces WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) set.add(c.getString(0))
        }
        return set
    }

    fun getFaceCountsByMediaUri(engineId: String = YoloFaceConstants.ENGINE_ID): Map<String, Int> {
        val map = HashMap<String, Int>()
        readableDatabase.rawQuery(
            "SELECT media_uri, COUNT(*) FROM faces WHERE engine_id = ? GROUP BY media_uri",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) map[c.getString(0)] = c.getInt(1)
        }
        return map
    }

    fun getIndexedMediaUris(engineId: String = YoloFaceConstants.ENGINE_ID): Set<String> {
        val set = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT media_uri FROM indexed_media WHERE status = 'DONE' AND engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) set.add(c.getString(0))
        }
        return set
    }

    fun getMediaIndexedInfo(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): MediaIndexedInfo? {
        readableDatabase.rawQuery(
            "SELECT media_uri, status, face_count, error_message, indexed_at FROM indexed_media WHERE media_uri = ? AND engine_id = ?",
            arrayOf(mediaUri, engineId)
        ).use { c ->
            if (c.moveToFirst()) {
                return MediaIndexedInfo(
                    mediaUri = c.getString(0),
                    engineId = engineId,
                    status = c.getString(1),
                    faceCount = c.getInt(2),
                    errorMessage = c.getString(3),
                    indexedAt = c.getLong(4)
                )
            }
        }
        return null
    }

    fun getEngineIndexingSnapshot(
        scopedUris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): EngineIndexingSnapshot {
        val scope = scopedUris.toHashSet()
        var indexed = 0
        var withFaces = 0
        var totalFaces = 0
        val failedList = ArrayList<Pair<String, String>>()
        readableDatabase.rawQuery(
            "SELECT media_uri, status, face_count, error_message FROM indexed_media WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0)
                if (scope.isNotEmpty() && uri !in scope) continue
                val status = c.getString(1)
                val faces = c.getInt(2)
                if (status == "DONE") {
                    indexed++
                    if (faces > 0) withFaces++
                    totalFaces += faces
                } else if (status == "FAILED") {
                    failedList.add(uri to c.getString(3).orEmpty())
                }
            }
        }
        return EngineIndexingSnapshot(indexed, withFaces, totalFaces, failedList.size, failedList)
    }

    fun mediaWithFacesCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val withFaces = getMediaUrisWithFaces(engineId)
        return if (uris.isEmpty()) withFaces.size else uris.count { it in withFaces }
    }

    fun indexedFaceCount(engineId: String = YoloFaceConstants.ENGINE_ID): Int =
        querySingleInt(readableDatabase, "SELECT COUNT(*) FROM faces WHERE engine_id = ?", arrayOf(engineId)) ?: 0

    fun faceEmbeddingCount(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ): Int = indexedFaceCount(engineId)

    fun unassignedFaceCount(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ): Int = querySingleInt(
        readableDatabase,
        "SELECT COUNT(*) FROM faces f LEFT JOIN face_clusters fc ON f.face_id = fc.face_id WHERE f.engine_id = ? AND fc.face_id IS NULL",
        arrayOf(engineId)
    ) ?: 0

    fun personCount(engineId: String = YoloFaceConstants.ENGINE_ID): Int =
        loadVisiblePeopleCached(engineId).size

    fun summaries(engineId: String = YoloFaceConstants.ENGINE_ID): List<FaceClusterSummary> =
        loadVisiblePeopleCached(engineId).map { FaceClusterSummary(it.id, it.displayName, it.faceCount, it.sampleUri) }

    fun isGroupingRequired(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ): Boolean = unassignedFaceCount(engineId) > 0 || getMeta(metaKey(engineId, KEY_GROUPING_DIRTY)) == "1"

    fun groupingFailure(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ): String? = getMeta(metaKey(engineId, KEY_GROUPING_ERROR))?.takeIf(String::isNotBlank)

    fun markGroupingPending(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ) {
        setMeta(writableDatabase, metaKey(engineId, KEY_GROUPING_DIRTY), "1")
        setMeta(writableDatabase, metaKey(engineId, KEY_GROUPING_ERROR), "")
    }

    fun markGroupingCompleted(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION,
        @Suppress("UNUSED_PARAMETER") peopleCount: Int = 0,
        @Suppress("UNUSED_PARAMETER") faceCount: Int = 0
    ) {
        setMeta(writableDatabase, metaKey(engineId, KEY_GROUPING_DIRTY), "0")
        setMeta(writableDatabase, metaKey(engineId, KEY_GROUPING_ERROR), "")
    }

    fun markGroupingFailed(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION,
        error: String
    ) {
        setMeta(writableDatabase, metaKey(engineId, KEY_GROUPING_ERROR), error)
    }

    fun ensurePersonCovers(engineId: String = YoloFaceConstants.ENGINE_ID) {
        runCatching { batchPickPortraitFaces(engineId, neededPersonIds = null) }
    }

    // ---- Auto-Merge Suggestion Queue & Per-Person Review Suggestions ----

    private fun defaultMergeMaxDistance(engineId: String): Double =
        FaceRecognitionSettings.recognitionDistance(appContext, engineId).toDouble() * 1.18

    private fun defaultReviewMaxDistance(engineId: String): Double =
        (FaceRecognitionSettings.recognitionDistance(appContext, engineId).toDouble() * 1.32).coerceAtMost(0.78)

    /**
     * Computes L2-normalized centroids for [targetPersonIds], reading precomputed cluster summaries
     * first and automatically backfilling any person missing from `cluster_summary` (for example
     * after manual split/assign/create/undo) directly from `faces` embeddings.
     */
    private fun computePersonCentroids(
        engineId: String,
        targetPersonIds: Set<String>
    ): Map<String, FloatArray> {
        if (targetPersonIds.isEmpty()) return emptyMap()
        val sums = HashMap<String, FloatArray>(targetPersonIds.size * 2)
        val summarySql = """
            SELECT cp.person_id, cs.avg, cs.count
            FROM cluster_person cp
            JOIN cluster_summary cs ON cp.cluster_id = cs.cluster_id
            WHERE cp.engine_id = ? AND cs.engine_id = ?
        """.trimIndent()
        readableDatabase.rawQuery(summarySql, arrayOf(engineId, engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                if (pid !in targetPersonIds) continue
                val vec = decodeFloatArray(c.getBlob(1))
                val weight = c.getInt(2).coerceAtLeast(1)
                if (vec.isEmpty()) continue
                val acc = sums[pid]
                if (acc == null) {
                    sums[pid] = FloatArray(vec.size) { i -> vec[i] * weight }
                } else if (acc.size == vec.size) {
                    for (i in acc.indices) acc[i] += vec[i] * weight
                }
            }
        }

        val missingIds = targetPersonIds.filterTo(HashSet()) { it !in sums }
        if (missingIds.isNotEmpty()) {
            val faceSql = """
                SELECT cp.person_id, f.embedding
                FROM cluster_person cp
                JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id
                JOIN faces f ON fc.face_id = f.face_id
                WHERE cp.engine_id = ? AND fc.engine_id = ? AND f.engine_id = ?
            """.trimIndent()
            readableDatabase.rawQuery(faceSql, arrayOf(engineId, engineId, engineId)).use { c ->
                while (c.moveToNext()) {
                    val pid = c.getString(0)
                    if (pid !in missingIds) continue
                    val rawVec = decodeFloatArray(c.getBlob(1))
                    if (rawVec.isEmpty()) continue
                    val normVec = normalize(rawVec)
                    val acc = sums[pid]
                    if (acc == null) {
                        sums[pid] = normVec.copyOf()
                    } else if (acc.size == normVec.size) {
                        for (i in acc.indices) acc[i] += normVec[i]
                    }
                }
            }
        }

        val normalized = HashMap<String, FloatArray>(sums.size * 2)
        for ((pid, vec) in sums) {
            var sumSq = 0.0
            for (k in vec.indices) {
                val x = vec[k].toDouble()
                sumSq += x * x
            }
            val norm = kotlin.math.sqrt(sumSq).toFloat()
            if (norm > 1e-6f) {
                for (k in vec.indices) vec[k] /= norm
                normalized[pid] = vec
            }
        }
        return normalized
    }

    fun getCachedMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<MergeSuggestion>? {
        val entry = mergeSuggestionsCacheByEngine[engineId] ?: return null
        val v = FaceStoreEvents.currentVersion()
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
        val maxDistBits = defaultMergeMaxDistance(engineId).toBits()
        return if (entry.version == v && entry.minFaces == minFaces && entry.maxDistanceBits == maxDistBits) {
            entry.items
        } else {
            null
        }
    }

    fun findMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        maxDistance: Double = defaultMergeMaxDistance(engineId),
        limit: Int = Int.MAX_VALUE
    ): List<MergeSuggestion> {
        val v = FaceStoreEvents.currentVersion()
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
        val maxDistBits = maxDistance.toBits()
        val isDefaultQuery = limit == Int.MAX_VALUE && maxDistBits == defaultMergeMaxDistance(engineId).toBits()
        if (isDefaultQuery) {
            val cached = mergeSuggestionsCacheByEngine[engineId]
            if (cached != null &&
                cached.version == v &&
                cached.minFaces == minFaces &&
                cached.maxDistanceBits == maxDistBits
            ) {
                return cached.items
            }
        }
        val visible = loadVisiblePeopleCached(engineId).filter { it.entityType != "pet" }
        if (visible.size < 2) {
            if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
                mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(v, minFaces, maxDistBits, emptyList())
            }
            return emptyList()
        }
        val byId = visible.associateBy { it.id }

        val dismissed = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT person_a, person_b FROM dismissed_merge_pairs WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                dismissed.add("${c.getString(0)}\u0000${c.getString(1)}")
            }
        }

        val personCentroids = computePersonCentroids(engineId, byId.keys)
        val n = personCentroids.size
        if (n < 2) {
            if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
                mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(v, minFaces, maxDistBits, emptyList())
            }
            return emptyList()
        }

        val idArr = ArrayList<String>(n)
        val embArr = ArrayList<FloatArray>(n)
        val personArr = ArrayList<PersonSummary>(n)
        for ((pid, vec) in personCentroids) {
            val summary = byId[pid] ?: continue
            idArr.add(pid)
            embArr.add(vec)
            personArr.add(summary)
        }

        val count = idArr.size
        val minDot = (1.0 - maxDistance).toFloat()
        val hasDismissed = dismissed.isNotEmpty()
        val suggestions = ArrayList<MergeSuggestion>()
        for (i in 0 until count) {
            val idA = idArr[i]
            val embA = embArr[i]
            val dim = embA.size
            val pA = personArr[i]
            for (j in i + 1 until count) {
                val embB = embArr[j]
                if (embB.size != dim) continue
                var dot = 0f
                var k = 0
                while (k < dim) {
                    dot += embA[k] * embB[k]
                    k++
                }
                if (dot >= minDot) {
                    val idB = idArr[j]
                    if (hasDismissed) {
                        val key = if (idA <= idB) "$idA\u0000$idB" else "$idB\u0000$idA"
                        if (key in dismissed) continue
                    }
                    val pB = personArr[j]
                    val dist = (1f - dot).coerceAtLeast(0f)
                    // Prefer keeping named / higher-count person as target
                    val (source, target) = when {
                        pA.isNamed && !pB.isNamed -> pB to pA
                        !pA.isNamed && pB.isNamed -> pA to pB
                        pA.faceCount >= pB.faceCount -> pB to pA
                        else -> pA to pB
                    }
                    suggestions.add(MergeSuggestion(source = source, target = target, distance = dist))
                }
            }
        }
        val sorted = suggestions.sortedBy { it.distance }
        if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
            mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(v, minFaces, maxDistBits, sorted)
        }
        return if (limit in 1 until Int.MAX_VALUE) sorted.take(limit) else sorted
    }

    fun dismissMergeSuggestion(
        personAId: String,
        personBId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        val (a, b) = if (personAId <= personBId) personAId to personBId else personBId to personAId
        writableDatabase.insertWithOnConflict(
            "dismissed_merge_pairs",
            null,
            ContentValues().apply {
                put("person_a", a)
                put("person_b", b)
                put("engine_id", engineId)
            },
            SQLiteDatabase.CONFLICT_REPLACE
        )
        // Update cached suggestions in-place without triggering a full People reload storm
        val cached = mergeSuggestionsCacheByEngine[engineId]
        if (cached != null) {
            val filtered = cached.items.filterNot { s ->
                (s.source.id == a && s.target.id == b) || (s.source.id == b && s.target.id == a)
            }
            mergeSuggestionsCacheByEngine[engineId] = cached.copy(items = filtered)
        }
    }

    fun getCachedReviewSuggestionsForPerson(
        personId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<PersonReviewSuggestion>? {
        val entry = reviewSuggestionsCacheByPerson["$engineId|$personId"] ?: return null
        val v = FaceStoreEvents.currentVersion()
        val maxDistBits = defaultReviewMaxDistance(engineId).toBits()
        return if (entry.version == v && entry.engineId == engineId && entry.maxDistanceBits == maxDistBits) {
            entry.items
        } else {
            null
        }
    }

    /**
     * Finds candidate faces outside [personId] (including 1-face singletons and borderline matches)
     * that closely resemble [personId]'s centroid, excluding same-photo conflicts, pets,
     * dismissed review faces, dismissed merge pairs, and `not_person_feedback` rejections.
     */
    fun findReviewSuggestionsForPerson(
        personId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        maxDistance: Double = defaultReviewMaxDistance(engineId),
        limit: Int = Int.MAX_VALUE
    ): List<PersonReviewSuggestion> {
        val v = FaceStoreEvents.currentVersion()
        val maxDistBits = maxDistance.toBits()
        val cacheKey = "$engineId|$personId"
        val isDefaultQuery = limit == Int.MAX_VALUE && maxDistBits == defaultReviewMaxDistance(engineId).toBits()
        if (isDefaultQuery) {
            val cached = reviewSuggestionsCacheByPerson[cacheKey]
            if (cached != null &&
                cached.version == v &&
                cached.engineId == engineId &&
                cached.maxDistanceBits == maxDistBits
            ) {
                return cached.items
            }
        }

        val personCentroid = computePersonCentroids(engineId, setOf(personId))[personId]
        if (personCentroid == null || personCentroid.isEmpty()) {
            if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
                reviewSuggestionsCacheByPerson[cacheKey] = ReviewSuggestionsCacheEntry(v, engineId, maxDistBits, emptyList())
            }
            return emptyList()
        }

        val db = readableDatabase
        val ownClusters = HashSet<String>()
        db.rawQuery(
            "SELECT cluster_id FROM cluster_person WHERE person_id = ? AND engine_id = ?",
            arrayOf(personId, engineId)
        ).use { c ->
            while (c.moveToNext()) ownClusters.add(c.getString(0))
        }

        val ownStillMediaUris = HashSet<String>()
        db.rawQuery(
            """
            SELECT DISTINCT f.media_uri
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE cp.person_id = ? AND cp.engine_id = ? AND f.engine_id = ?
            """.trimIndent(),
            arrayOf(personId, engineId, engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0)
                if (!looksLikeVideoUriString(uri)) ownStillMediaUris.add(uri)
            }
        }

        val dismissedFaceIds = HashSet<String>()
        db.rawQuery(
            "SELECT face_id FROM dismissed_person_review_faces WHERE person_id = ? AND engine_id = ?",
            arrayOf(personId, engineId)
        ).use { c ->
            while (c.moveToNext()) dismissedFaceIds.add(c.getString(0))
        }

        if (ownClusters.isNotEmpty()) {
            db.rawQuery("SELECT face_id, cluster_id FROM not_person_feedback", null).use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) in ownClusters) {
                        dismissedFaceIds.add(c.getString(0))
                    }
                }
            }
        }

        val dismissedOtherPersonIds = HashSet<String>()
        db.rawQuery(
            "SELECT person_a, person_b FROM dismissed_merge_pairs WHERE engine_id = ? AND (person_a = ? OR person_b = ?)",
            arrayOf(engineId, personId, personId)
        ).use { c ->
            while (c.moveToNext()) {
                val a = c.getString(0)
                val b = c.getString(1)
                dismissedOtherPersonIds.add(if (a == personId) b else a)
            }
        }

        val faceCountsByPerson = HashMap<String, Int>()
        db.rawQuery(
            """
            SELECT cp.person_id, COUNT(DISTINCT fc.face_id)
            FROM cluster_person cp
            JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id
            WHERE cp.engine_id = ? AND fc.engine_id = ?
            GROUP BY cp.person_id
            """.trimIndent(),
            arrayOf(engineId, engineId)
        ).use { c ->
            while (c.moveToNext()) {
                faceCountsByPerson[c.getString(0)] = c.getInt(1)
            }
        }

        val minDot = (1.0 - maxDistance).toFloat()
        val dim = personCentroid.size
        val bestByMedia = LinkedHashMap<String, PersonReviewSuggestion>()
        val sql = """
            SELECT
                f.face_id,
                f.media_uri,
                f.face_index,
                f.box_left,
                f.box_top,
                f.box_right,
                f.box_bottom,
                f.embedding,
                f.score,
                f.blur,
                f.is_sideways,
                f.model_version,
                COALESCE(fc.cluster_id, ''),
                cp.person_id,
                COALESCE(p.display_name, ''),
                COALESCE(p.entity_type, 'human')
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id AND fc.engine_id = f.engine_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id AND cp.engine_id = f.engine_id
            LEFT JOIN people p ON cp.person_id = p.person_id AND p.engine_id = f.engine_id
            WHERE f.engine_id = ?
              AND (cp.person_id IS NULL OR cp.person_id != ?)
              AND COALESCE(p.entity_type, 'human') != 'pet'
        """.trimIndent()

        db.rawQuery(sql, arrayOf(engineId, personId)).use { c ->
            while (c.moveToNext()) {
                val faceId = c.getString(0)
                if (faceId in dismissedFaceIds) continue
                val sourcePid = if (c.isNull(13)) null else c.getString(13)
                if (sourcePid != null && sourcePid in dismissedOtherPersonIds) continue
                val mediaUri = c.getString(1)
                if (mediaUri in ownStillMediaUris) continue
                val rawEmb = decodeFloatArray(c.getBlob(7))
                if (rawEmb.size != dim) continue
                val normEmb = normalize(rawEmb)
                var dot = 0f
                var k = 0
                while (k < dim) {
                    dot += personCentroid[k] * normEmb[k]
                    k++
                }
                if (dot < minDot) continue
                val dist = (1f - dot).coerceAtLeast(0f)
                val existing = bestByMedia[mediaUri]
                if (existing != null && existing.distance <= dist) continue

                val faceIndex = c.getInt(2)
                val clusterId = c.getString(12).orEmpty()
                val sourceName = c.getString(14).orEmpty()
                val storedFace = StoredFace(
                    mediaUri = mediaUri,
                    faceIndex = faceIndex,
                    clusterId = clusterId,
                    embedding = normEmb,
                    personId = sourcePid,
                    boxLeft = c.getFloat(3),
                    boxTop = c.getFloat(4),
                    boxRight = c.getFloat(5),
                    boxBottom = c.getFloat(6),
                    confidence = c.getFloat(8),
                    blurValue = c.getFloat(9),
                    isSideways = c.getInt(10) != 0,
                    engineId = engineId,
                    modelVersion = c.getString(11).orEmpty()
                )
                bestByMedia[mediaUri] = PersonReviewSuggestion(
                    personId = personId,
                    face = storedFace,
                    sourcePersonId = sourcePid,
                    sourcePersonName = sourceName,
                    sourcePersonFaceCount = if (sourcePid != null) (faceCountsByPerson[sourcePid] ?: 1) else 1,
                    distance = dist
                )
            }
        }

        val sorted = bestByMedia.values.sortedBy { it.distance }
        if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
            reviewSuggestionsCacheByPerson[cacheKey] = ReviewSuggestionsCacheEntry(v, engineId, maxDistBits, sorted)
        }
        return if (limit in 1 until Int.MAX_VALUE) sorted.take(limit) else sorted
    }

    fun confirmReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        assignFaceToPerson(mediaUri, faceIndex, personId, engineId)
    }

    fun dismissReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        val db = writableDatabase
        val faceId = faceKey(engineId, mediaUri, faceIndex)
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "dismissed_person_review_faces",
                null,
                ContentValues().apply {
                    put("person_id", personId)
                    put("face_id", faceId)
                    put("engine_id", engineId)
                    put("created_at", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.rawQuery(
                "SELECT cluster_id FROM cluster_person WHERE person_id = ? AND engine_id = ?",
                arrayOf(personId, engineId)
            ).use { c ->
                while (c.moveToNext()) {
                    db.insertWithOnConflict(
                        "not_person_feedback",
                        null,
                        ContentValues().apply {
                            put("face_id", faceId)
                            put("cluster_id", c.getString(0))
                        },
                        SQLiteDatabase.CONFLICT_IGNORE
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val cacheKey = "$engineId|$personId"
        val cached = reviewSuggestionsCacheByPerson[cacheKey]
        if (cached != null) {
            val filtered = cached.items.filterNot {
                it.face.mediaUri == mediaUri && it.face.faceIndex == faceIndex
            }
            reviewSuggestionsCacheByPerson[cacheKey] = cached.copy(items = filtered)
        }
    }

    // ---- Undo / Correction History ----

    private fun recordCorrection(
        db: SQLiteDatabase,
        engineId: String,
        actionType: String,
        description: String,
        payload: String
    ) {
        db.insert(
            "correction_history",
            null,
            ContentValues().apply {
                put("engine_id", engineId)
                put("action_type", actionType)
                put("description", description)
                put("payload", payload)
                put("created_at", System.currentTimeMillis())
            }
        )
        // Correction history retained without an arbitrary 25-row trim.
    }

    private data class FacePreviewRef(
        val mediaUri: String,
        val faceIndex: Int,
        val bounds: RectF?
    )

    private fun resolveFacePreview(db: SQLiteDatabase, engineId: String, faceId: String?): FacePreviewRef? {
        if (faceId.isNullOrBlank()) return null
        val splitIdx = faceId.lastIndexOf('#')
        val parsedUri = if (splitIdx > 0) faceId.substring(0, splitIdx) else null
        val parsedIndex = if (splitIdx > 0) faceId.substring(splitIdx + 1).toIntOrNull() else null
        db.rawQuery(
            "SELECT media_uri, face_index, box_left, box_top, box_right, box_bottom FROM faces WHERE face_id = ? AND engine_id = ? LIMIT 1",
            arrayOf(faceId, engineId)
        ).use { c ->
            if (c.moveToFirst()) {
                val bounds = RectF(c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5))
                    .takeIf { it.width() > 0f && it.height() > 0f }
                return FacePreviewRef(c.getString(0), c.getInt(1), bounds)
            }
        }
        return if (parsedUri != null && parsedIndex != null) FacePreviewRef(parsedUri, parsedIndex, null) else null
    }

    private fun resolvePersonPreview(db: SQLiteDatabase, engineId: String, personId: String?): FacePreviewRef? {
        if (personId.isNullOrBlank()) return null
        db.rawQuery(
            """
            SELECT f.media_uri, f.face_index, f.box_left, f.box_top, f.box_right, f.box_bottom
            FROM people p
            JOIN faces f ON p.cover_face_id = f.face_id AND f.engine_id = p.engine_id
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id AND cp.person_id = p.person_id
            WHERE p.person_id = ? AND p.engine_id = ?
              AND p.cover_face_id IS NOT NULL AND p.cover_face_id != ''
              AND f.box_right > f.box_left AND f.box_bottom > f.box_top
            LIMIT 1
            """.trimIndent(),
            arrayOf(personId, engineId)
        ).use { c ->
            if (c.moveToFirst()) {
                val bounds = RectF(c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5))
                    .takeIf { it.width() > 0f && it.height() > 0f }
                return FacePreviewRef(c.getString(0), c.getInt(1), bounds)
            }
        }
        db.rawQuery(
            """
            SELECT f.media_uri, f.face_index, f.box_left, f.box_top, f.box_right, f.box_bottom
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id AND f.engine_id = fc.engine_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id AND fc.engine_id = cp.engine_id
            WHERE cp.person_id = ? AND f.engine_id = ?
            ORDER BY f.is_sideways ASC, f.score DESC, f.blur DESC
            LIMIT 1
            """.trimIndent(),
            arrayOf(personId, engineId)
        ).use { c ->
            if (c.moveToFirst()) {
                val bounds = RectF(c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5))
                    .takeIf { it.width() > 0f && it.height() > 0f }
                return FacePreviewRef(c.getString(0), c.getInt(1), bounds)
            }
        }
        return null
    }

    private fun resolveClusterPreview(db: SQLiteDatabase, engineId: String, clusterId: String?): FacePreviewRef? {
        if (clusterId.isNullOrBlank()) return null
        val personId = db.rawQuery(
            "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
            arrayOf(clusterId, engineId)
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }
        resolvePersonPreview(db, engineId, personId)?.let { return it }
        db.rawQuery(
            """
            SELECT f.media_uri, f.face_index, f.box_left, f.box_top, f.box_right, f.box_bottom
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id AND f.engine_id = fc.engine_id
            WHERE fc.cluster_id = ? AND f.engine_id = ?
            ORDER BY f.is_sideways ASC, f.score DESC, f.blur DESC
            LIMIT 1
            """.trimIndent(),
            arrayOf(clusterId, engineId)
        ).use { c ->
            if (c.moveToFirst()) {
                val bounds = RectF(c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5))
                    .takeIf { it.width() > 0f && it.height() > 0f }
                return FacePreviewRef(c.getString(0), c.getInt(1), bounds)
            }
        }
        return null
    }

    fun latestCorrectionId(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): Long? {
        return readableDatabase.rawQuery(
            "SELECT id FROM correction_history WHERE engine_id = ? ORDER BY id DESC LIMIT 1",
            arrayOf(engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    }

    fun getRecentCorrections(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        limit: Int = 200
    ): List<CorrectionEntry> {
        val db = readableDatabase
        val list = ArrayList<CorrectionEntry>()
        db.rawQuery(
            "SELECT id, action_type, description, created_at, payload FROM correction_history WHERE engine_id = ? ORDER BY id DESC LIMIT ?",
            arrayOf(engineId, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val actionType = c.getString(1)
                val description = c.getString(2)
                val createdAt = c.getLong(3)
                val payload = runCatching { JSONObject(c.getString(4)) }.getOrNull()
                var primary: FacePreviewRef? = null
                var secondary: FacePreviewRef? = null
                if (payload != null) {
                    when (actionType) {
                        "rename" -> {
                            primary = resolvePersonPreview(db, engineId, payload.optString("personId"))
                        }
                        "merge" -> {
                            val srcCover = if (payload.isNull("sourceCover")) null else payload.optString("sourceCover")
                            val movedArr = payload.optJSONArray("movedClusters")
                            val firstMovedCluster = if (movedArr != null && movedArr.length() > 0) movedArr.optString(0) else null
                            val srcPreview = resolveFacePreview(db, engineId, srcCover)
                                ?: resolvePersonPreview(db, engineId, payload.optString("sourcePersonId"))
                                ?: resolveClusterPreview(db, engineId, firstMovedCluster)
                            val dstPreview = resolvePersonPreview(db, engineId, payload.optString("targetPersonId"))
                            if (srcPreview != null && dstPreview != null &&
                                (srcPreview.mediaUri != dstPreview.mediaUri || srcPreview.faceIndex != dstPreview.faceIndex)
                            ) {
                                primary = srcPreview
                                secondary = dstPreview
                            } else {
                                primary = dstPreview ?: srcPreview
                            }
                        }
                        "remove_face" -> {
                            primary = resolveFacePreview(db, engineId, payload.optString("faceId"))
                                ?: resolvePersonPreview(db, engineId, payload.optString("newPersonId"))
                        }
                        "assign_face" -> {
                            primary = resolveFacePreview(db, engineId, payload.optString("faceId"))
                            val targetPreview = resolveClusterPreview(db, engineId, payload.optString("newCluster"))
                            if (primary == null) {
                                primary = targetPreview
                            } else if (targetPreview != null &&
                                (targetPreview.mediaUri != primary.mediaUri || targetPreview.faceIndex != primary.faceIndex)
                            ) {
                                secondary = targetPreview
                            }
                        }
                    }
                }
                list.add(
                    CorrectionEntry(
                        id = id,
                        actionType = actionType,
                        description = description,
                        createdAt = createdAt,
                        engineId = engineId,
                        previewMediaUri = primary?.mediaUri,
                        previewFaceIndex = primary?.faceIndex,
                        previewBounds = primary?.bounds,
                        secondaryPreviewMediaUri = secondary?.mediaUri,
                        secondaryPreviewFaceIndex = secondary?.faceIndex,
                        secondaryPreviewBounds = secondary?.bounds
                    )
                )
            }
        }
        return list
    }

    private data class RawCorrectionRow(
        val id: Long,
        val actionType: String,
        val description: String,
        val payload: JSONObject
    )

    private fun extractCorrectionEntities(actionType: String, payload: JSONObject): Set<String> {
        val refs = HashSet<String>()
        fun addIfPresent(prefix: String, key: String) {
            val v = payload.optString(key, "")
            if (v.isNotBlank()) refs.add("$prefix:$v")
        }
        when (actionType) {
            "rename" -> addIfPresent("p", "personId")
            "merge" -> {
                addIfPresent("p", "sourcePersonId")
                addIfPresent("p", "targetPersonId")
                val arr = payload.optJSONArray("movedClusters")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val cid = arr.optString(i, "")
                        if (cid.isNotBlank()) refs.add("c:$cid")
                    }
                }
            }
            "remove_face" -> {
                addIfPresent("f", "faceId")
                addIfPresent("c", "oldCluster")
                addIfPresent("c", "newCluster")
                addIfPresent("p", "newPersonId")
            }
            "assign_face" -> {
                addIfPresent("f", "faceId")
                addIfPresent("c", "oldCluster")
                addIfPresent("c", "newCluster")
            }
        }
        return refs
    }

    private fun applyCorrectionUndoRow(db: SQLiteDatabase, engineId: String, row: RawCorrectionRow) {
        val payload = row.payload
        when (row.actionType) {
            "rename" -> {
                val personId = payload.getString("personId")
                val oldName = payload.getString("oldName")
                db.update(
                    "people",
                    ContentValues().apply {
                        put("display_name", oldName)
                        put("updated_at", System.currentTimeMillis())
                    },
                    "person_id = ?",
                    arrayOf(personId)
                )
            }
            "merge" -> {
                val sourcePersonId = payload.getString("sourcePersonId")
                val srcName = payload.optString("sourceName", "")
                val srcHidden = payload.optInt("sourceHidden", 0)
                val srcPinned = payload.optInt("sourcePinned", 0)
                val srcMe = payload.optInt("sourceMe", 0)
                val srcCover = if (payload.isNull("sourceCover")) null else payload.optString("sourceCover")
                val clusters = payload.optJSONArray("movedClusters") ?: JSONArray()
                db.insertWithOnConflict(
                    "people",
                    null,
                    ContentValues().apply {
                        put("person_id", sourcePersonId)
                        put("engine_id", engineId)
                        put("display_name", srcName)
                        put("is_hidden", srcHidden)
                        put("is_pinned", srcPinned)
                        put("is_me", srcMe)
                        if (srcCover != null) put("cover_face_id", srcCover)
                        put("updated_at", System.currentTimeMillis())
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                for (i in 0 until clusters.length()) {
                    val cid = clusters.getString(i)
                    db.update(
                        "cluster_person",
                        ContentValues().apply { put("person_id", sourcePersonId) },
                        "cluster_id = ?",
                        arrayOf(cid)
                    )
                }
            }
            "remove_face" -> {
                val faceId = payload.getString("faceId")
                val oldCluster = payload.getString("oldCluster")
                val newCluster = payload.getString("newCluster")
                val newPersonId = payload.getString("newPersonId")
                db.insertWithOnConflict(
                    "face_clusters",
                    null,
                    ContentValues().apply {
                        put("face_id", faceId)
                        put("cluster_id", oldCluster)
                        put("engine_id", engineId)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                db.delete("not_person_feedback", "face_id = ? AND cluster_id = ?", arrayOf(faceId, oldCluster))
                db.delete("cluster_person", "cluster_id = ? AND person_id = ?", arrayOf(newCluster, newPersonId))
                db.delete("people", "person_id = ?", arrayOf(newPersonId))
            }
            "assign_face" -> {
                val faceId = payload.getString("faceId")
                val oldCluster = payload.getString("oldCluster")
                db.insertWithOnConflict(
                    "face_clusters",
                    null,
                    ContentValues().apply {
                        put("face_id", faceId)
                        put("cluster_id", oldCluster)
                        put("engine_id", engineId)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
        }
        db.delete("correction_history", "id = ?", arrayOf(row.id.toString()))
    }

    fun undoLastCorrection(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): String? {
        val latestId = readableDatabase.rawQuery(
            "SELECT id FROM correction_history WHERE engine_id = ? ORDER BY id DESC LIMIT 1",
            arrayOf(engineId)
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else null } ?: return null
        return undoCorrection(latestId, engineId)
    }

    fun undoCorrection(
        correctionId: Long,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): String? {
        val db = writableDatabase
        val candidateRows = ArrayList<RawCorrectionRow>()
        db.rawQuery(
            "SELECT id, action_type, description, payload FROM correction_history WHERE engine_id = ? AND id >= ? ORDER BY id ASC",
            arrayOf(engineId, correctionId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val payload = runCatching { JSONObject(c.getString(3)) }.getOrNull() ?: continue
                candidateRows.add(RawCorrectionRow(c.getLong(0), c.getString(1), c.getString(2), payload))
            }
        }
        val target = candidateRows.firstOrNull { it.id == correctionId } ?: return null

        // Collect the target plus any newer edits that touch the same people, clusters, or faces
        // (transitively) so reverting an older entry never leaves orphaned clusters or broken references.
        val touched = HashSet<String>(extractCorrectionEntities(target.actionType, target.payload))
        val toUndoAsc = ArrayList<RawCorrectionRow>()
        toUndoAsc.add(target)
        for (row in candidateRows) {
            if (row.id <= target.id) continue
            val rowEntities = extractCorrectionEntities(row.actionType, row.payload)
            if (rowEntities.any { it in touched }) {
                toUndoAsc.add(row)
                touched.addAll(rowEntities)
            }
        }

        db.beginTransaction()
        try {
            for (row in toUndoAsc.asReversed()) {
                applyCorrectionUndoRow(db, engineId, row)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
        val extraCount = toUndoAsc.size - 1
        return if (extraCount > 0) {
            "Undid: ${target.description} (+$extraCount dependent)"
        } else {
            "Undid: ${target.description}"
        }
    }

    // ---- "Me" Self-Identity Anchor, Relationship Graph & Fact Memory ----

    fun setPersonAsMe(personId: String, isMe: Boolean) {
        val db = writableDatabase
        val engineId = resolvePersonEngineId(db, personId)
        db.beginTransaction()
        try {
            if (isMe) {
                db.update(
                    "people",
                    ContentValues().apply { put("is_me", 0) },
                    "engine_id = ?",
                    arrayOf(engineId)
                )
            }
            db.update(
                "people",
                ContentValues().apply {
                    put("is_me", if (isMe) 1 else 0)
                    if (isMe) put("is_pet", 0)
                    put("updated_at", System.currentTimeMillis())
                },
                "person_id = ?",
                arrayOf(personId)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun getMePerson(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): PersonSummary? =
        loadAllPeople(engineId).firstOrNull { it.isMe }

    fun upsertPersonRelation(
        fromPersonId: String,
        toPersonId: String,
        relationType: String,
        label: String = PersonRelationType.fromKey(relationType).defaultLabel,
        createInverse: Boolean = true
    ) {
        if (fromPersonId == toPersonId) return
        val db = writableDatabase
        val engineId = resolvePersonEngineId(db, fromPersonId)
        val cleanType = PersonRelationType.fromKey(relationType).key
        val cleanLabel = label.trim().ifBlank { PersonRelationType.fromKey(cleanType).defaultLabel }
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "person_relations",
                null,
                ContentValues().apply {
                    put("engine_id", engineId)
                    put("from_person_id", fromPersonId)
                    put("to_person_id", toPersonId)
                    put("relation_type", cleanType)
                    put("label", cleanLabel)
                    put("updated_at", now)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            if (createInverse && cleanType != PersonRelationType.PET.key && cleanType != PersonRelationType.CUSTOM.key) {
                val inv = PersonRelationType.inverseOf(cleanType)
                db.insertWithOnConflict(
                    "person_relations",
                    null,
                    ContentValues().apply {
                        put("engine_id", engineId)
                        put("from_person_id", toPersonId)
                        put("to_person_id", fromPersonId)
                        put("relation_type", inv.key)
                        put("label", inv.defaultLabel)
                        put("updated_at", now)
                    },
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun deletePersonRelation(relationId: Long) {
        writableDatabase.delete("person_relations", "id = ?", arrayOf(relationId.toString()))
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun relationsForPerson(personId: String): List<PersonRelation> {
        val db = readableDatabase
        val engineId = resolvePersonEngineId(db, personId)
        val peopleById = loadAllPeople(engineId).associateBy { it.id }
        val out = ArrayList<PersonRelation>()
        db.rawQuery(
            "SELECT id, from_person_id, to_person_id, relation_type, label FROM person_relations WHERE engine_id = ? AND from_person_id = ? ORDER BY updated_at DESC",
            arrayOf(engineId, personId)
        ).use { c ->
            while (c.moveToNext()) {
                val toId = c.getString(2)
                val other = peopleById[toId]
                out.add(
                    PersonRelation(
                        id = c.getLong(0),
                        fromPersonId = c.getString(1),
                        toPersonId = toId,
                        relationType = c.getString(3),
                        label = c.getString(4),
                        otherPersonName = other?.displayName?.ifBlank { if (other.isMe) "Me" else "Unnamed" } ?: "Unnamed",
                        otherPortraitUri = other?.portraitUri,
                        otherPortraitFaceIndex = other?.portraitFaceIndex,
                        otherPortraitBounds = other?.portraitBounds,
                        engineId = engineId
                    )
                )
            }
        }
        return out
    }

    fun addPersonFact(personId: String, key: String, value: String) {
        val cleanKey = key.trim().ifBlank { "Note" }
        val cleanValue = value.trim()
        if (cleanValue.isEmpty()) return
        val db = writableDatabase
        val engineId = resolvePersonEngineId(db, personId)
        db.insert(
            "person_facts",
            null,
            ContentValues().apply {
                put("person_id", personId)
                put("engine_id", engineId)
                put("fact_key", cleanKey)
                put("fact_value", cleanValue)
                put("updated_at", System.currentTimeMillis())
            }
        )
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun deletePersonFact(factId: Long) {
        writableDatabase.delete("person_facts", "id = ?", arrayOf(factId.toString()))
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun factsForPerson(personId: String): List<PersonFact> {
        val list = ArrayList<PersonFact>()
        readableDatabase.rawQuery(
            "SELECT id, person_id, fact_key, fact_value, updated_at FROM person_facts WHERE person_id = ? ORDER BY updated_at DESC",
            arrayOf(personId)
        ).use { c ->
            while (c.moveToNext()) {
                list.add(PersonFact(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)))
            }
        }
        return list
    }

    /**
     * Resolves natural-language relationship queries (e.g. "me", "my wife", "sister", "daughter")
     * against the "Me" anchor and the person-relationship graph.
     */
    fun findPeopleByRelationQuery(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<PersonSummary> {
        val normalized = query.trim().lowercase()
            .removePrefix("my ")
            .removePrefix("photos of ")
            .removePrefix("pictures of ")
            .removePrefix("with ")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val allPeople = loadVisiblePeopleCached(engineId)
        val byId = allPeople.associateBy { it.id }

        if (normalized in setOf("me", "myself", "self")) {
            return allPeople.filter { it.isMe }
        }

        val synonymToTypes = mapOf(
            "wife" to setOf("spouse", "partner"),
            "husband" to setOf("spouse", "partner"),
            "spouse" to setOf("spouse", "partner"),
            "partner" to setOf("partner", "spouse"),
            "mom" to setOf("parent"),
            "mother" to setOf("parent"),
            "dad" to setOf("parent"),
            "father" to setOf("parent"),
            "parent" to setOf("parent"),
            "parents" to setOf("parent"),
            "daughter" to setOf("child"),
            "son" to setOf("child"),
            "child" to setOf("child"),
            "kid" to setOf("child"),
            "kids" to setOf("child"),
            "sister" to setOf("sibling"),
            "brother" to setOf("sibling"),
            "sibling" to setOf("sibling"),
            "friend" to setOf("friend"),
            "best friend" to setOf("friend"),
            "colleague" to setOf("colleague"),
            "coworker" to setOf("colleague"),
            "relative" to setOf("relative"),
            "family" to setOf("spouse", "partner", "parent", "child", "sibling", "relative"),
            "pet" to setOf("pet")
        )
        val matchedTypes = synonymToTypes[normalized].orEmpty()
        val mePerson = allPeople.firstOrNull { it.isMe }

        val matchedIds = LinkedHashSet<String>()
        readableDatabase.rawQuery(
            "SELECT from_person_id, to_person_id, relation_type, label FROM person_relations WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val fromId = c.getString(0)
                val toId = c.getString(1)
                val relType = c.getString(2).lowercase()
                val label = c.getString(3).lowercase()
                val labelMatch = label == normalized || label.contains(normalized)
                val typeMatch = relType in matchedTypes || relType == normalized
                if (!labelMatch && !typeMatch) continue

                // If Me is anchored, prefer relations attached to Me; otherwise match any person with that relation label
                if (mePerson != null) {
                    if (toId == mePerson.id) {
                        matchedIds.add(fromId)
                    } else if (fromId == mePerson.id && labelMatch) {
                        matchedIds.add(toId)
                    }
                } else {
                    matchedIds.add(fromId)
                }
            }
        }
        return matchedIds.mapNotNull { byId[it] }
    }

    fun findPeopleByFactOrAlias(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<PersonSummary> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        val byId = loadVisiblePeopleCached(engineId).associateBy { it.id }
        val matchedIds = LinkedHashSet<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT person_id FROM person_facts WHERE engine_id = ? AND (LOWER(fact_value) LIKE ? OR LOWER(fact_key) LIKE ?)",
            arrayOf(engineId, "%$q%", "%$q%")
        ).use { c ->
            while (c.moveToNext()) matchedIds.add(c.getString(0))
        }
        return matchedIds.mapNotNull { byId[it] }
    }

    // ---- Co-Appearance Graph & Solo/Group Photo Filters ----

    fun coAppearancesForPerson(personId: String, limit: Int = 100): List<CoAppearanceSummary> {
        val db = readableDatabase
        val engineId = resolvePersonEngineId(db, personId)
        val visibleById = loadVisiblePeopleCached(engineId).associateBy { it.id }
        val sql = """
            SELECT cp2.person_id, COUNT(DISTINCT f1.media_uri) AS shared_count
            FROM cluster_person cp1
            JOIN face_clusters fc1 ON cp1.cluster_id = fc1.cluster_id
            JOIN faces f1 ON fc1.face_id = f1.face_id
            JOIN faces f2 ON f1.media_uri = f2.media_uri AND f1.engine_id = f2.engine_id
            JOIN face_clusters fc2 ON f2.face_id = fc2.face_id
            JOIN cluster_person cp2 ON fc2.cluster_id = cp2.cluster_id
            WHERE cp1.person_id = ? AND cp2.person_id != ? AND f1.engine_id = ?
            GROUP BY cp2.person_id
            ORDER BY shared_count DESC
            LIMIT ?
        """.trimIndent()
        val out = ArrayList<CoAppearanceSummary>()
        db.rawQuery(sql, arrayOf(personId, personId, engineId, limit.toString())).use { c ->
            while (c.moveToNext()) {
                val other = visibleById[c.getString(0)] ?: continue
                out.add(CoAppearanceSummary(other, c.getInt(1)))
            }
        }
        return out
    }

    fun sharedMediaUris(personAId: String, personBId: String): Set<String> {
        val urisA = mediaUrisForPerson(personAId)
        if (urisA.isEmpty()) return emptySet()
        val urisB = mediaUrisForPerson(personBId)
        return urisA.intersect(urisB)
    }

    /**
     * Computes both solo (1 face) and group (2+ faces) media URI sets for [personId]
     * in a single indexed SQL pass instead of two correlated subqueries.
     */
    fun splitSoloAndGroupMediaUris(personId: String): Pair<Set<String>, Set<String>> {
        val db = readableDatabase
        val engineId = resolvePersonEngineId(db, personId)
        val sql = """
            SELECT f_all.media_uri, COUNT(*) AS face_cnt
            FROM faces f_all
            WHERE f_all.engine_id = ?
              AND f_all.media_uri IN (
                  SELECT DISTINCT f.media_uri
                  FROM cluster_person cp
                  JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id
                  JOIN faces f ON fc.face_id = f.face_id
                  WHERE cp.person_id = ? AND f.engine_id = ?
              )
            GROUP BY f_all.media_uri
        """.trimIndent()
        val solo = LinkedHashSet<String>()
        val group = LinkedHashSet<String>()
        db.rawQuery(sql, arrayOf(engineId, personId, engineId)).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0)
                if (c.getInt(1) == 1) solo.add(uri) else group.add(uri)
            }
        }
        return solo to group
    }

    fun mediaUrisByFaceCount(personId: String, soloOnly: Boolean): Set<String> {
        val (solo, group) = splitSoloAndGroupMediaUris(personId)
        return if (soloOnly) solo else group
    }

    /**
     * PoLang exact-N-people combo ("just these people"): returns media URIs that contain
     * ALL of [personIds] and NO other recognized or unclustered faces outside [personIds].
     * Scoped to the anchor person's media so it runs in O(person_photos) instead of O(all_faces).
     */
    fun exactSharedMediaUris(
        personIds: Collection<String>,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): Set<String> {
        val target = personIds.filter { it.isNotBlank() }.toSet()
        if (target.isEmpty()) return emptySet()
        val anchorPersonId = target.first()
        val db = readableDatabase
        val peopleByMedia = HashMap<String, MutableSet<String>>()
        val totalFacesByMedia = HashMap<String, Int>()
        val sql = """
            SELECT f.media_uri, cp.person_id
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.engine_id = ?
              AND f.media_uri IN (
                  SELECT DISTINCT f0.media_uri
                  FROM cluster_person cp0
                  JOIN face_clusters fc0 ON cp0.cluster_id = fc0.cluster_id
                  JOIN faces f0 ON fc0.face_id = f0.face_id
                  WHERE cp0.person_id = ? AND f0.engine_id = ?
              )
        """.trimIndent()
        db.rawQuery(sql, arrayOf(engineId, anchorPersonId, engineId)).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0)
                totalFacesByMedia[uri] = (totalFacesByMedia[uri] ?: 0) + 1
                if (!c.isNull(1)) {
                    peopleByMedia.getOrPut(uri) { HashSet() }.add(c.getString(1))
                }
            }
        }
        val out = LinkedHashSet<String>()
        for ((uri, peopleSet) in peopleByMedia) {
            if (peopleSet == target && (totalFacesByMedia[uri] ?: target.size) <= target.size) {
                out.add(uri)
            }
        }
        return out
    }

    /**
     * PoLang natural-language people query resolver:
     * Supports names, relationships ("my daughter", "my wife", "me"), facts/aliases,
     * pet species ("dog", "cat", "pets"), multi-person co-appearance ("me and Alice", "Alice & Bob"),
     * exact-group combos ("only Alice and Bob", "just me and Alice"),
     * and solo/selfie/group modifiers ("Alice solo", "Alice group photo").
     */
    fun resolveNaturalLanguagePeopleQuery(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        eligibleMediaUris: Collection<String>? = null
    ): Set<String> {
        val raw = query.trim()
        if (raw.isBlank()) return emptySet()
        val lower = raw.lowercase()
        val eligibleSet = eligibleMediaUris?.toHashSet()

        fun filterEligible(uris: Set<String>): Set<String> =
            if (eligibleSet == null) uris else uris.filterTo(LinkedHashSet()) { it in eligibleSet }

        // Detect exact-group and solo/group modifiers
        val exactOnly = Regex("\\b(only|just)\\b").containsMatchIn(lower)
        val wantsSolo = Regex("\\b(solo|selfie|alone)\\b").containsMatchIn(lower)
        val wantsGroup = Regex("\\b(group|group photo|together|with others)\\b").containsMatchIn(lower)

        val cleaned = lower
            .replace(Regex("\\b(photos?|pictures?|pics?|of|only|just|solo|selfie|alone|group photo|group|together|with others)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        val allVisible = loadVisiblePeopleCached(engineId)
        if (allVisible.isEmpty()) return emptySet()

        // Helper to resolve a single person/pet clause to matching person IDs
        fun resolveClause(clause: String): Set<String> {
            val q = clause.trim()
            if (q.isBlank()) return emptySet()
            if (q == "me" || q == "myself" || q == "self") {
                val me = getMePerson(engineId)
                if (me != null) return setOf(me.id)
            }
            val ids = LinkedHashSet<String>()
            // 1. Direct name match
            for (p in allVisible) {
                if (p.displayName.isNotBlank() &&
                    (p.displayName.equals(q, ignoreCase = true) || p.displayName.lowercase().contains(q))
                ) {
                    ids.add(p.id)
                }
            }
            // 2. Relation graph ("my daughter", "wife", "me", custom labels)
            for (p in findPeopleByRelationQuery(q, engineId)) {
                ids.add(p.id)
            }
            // 3. Facts & aliases
            for (p in findPeopleByFactOrAlias(q, engineId)) {
                ids.add(p.id)
            }
            // 4. Pet species / generic pet query
            val petToken = q.removePrefix("my ").trim()
            if (petToken == "pet" || petToken == "pets") {
                allVisible.filter { it.isPet }.forEach { ids.add(it.id) }
            } else {
                allVisible.filter {
                    it.isPet && it.petSpecies.isNotBlank() &&
                        (it.petSpecies.equals(petToken, ignoreCase = true) ||
                            "${it.petSpecies}s".equals(petToken, ignoreCase = true))
                }.forEach { ids.add(it.id) }
            }
            return ids
        }

        // Split multi-person conjunctions: "me and Alice", "Alice & Bob", "Alice with Bob"
        val parts = cleaned
            .split(Regex("\\s+(?:and|with|&)\\s+|\\s*,\\s*"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        if (parts.size >= 2) {
            val resolvedGroups = parts.map { resolveClause(it) }
            if (resolvedGroups.all { it.isNotEmpty() }) {
                val index = personMediaIndex(engineId, eligibleSet)
                // If each part resolved to a single person and exactOnly is requested, enforce exact N-people combo
                if (exactOnly && resolvedGroups.all { it.size == 1 }) {
                    val exactIds = resolvedGroups.map { it.first() }
                    return filterEligible(exactSharedMediaUris(exactIds, engineId))
                }
                // Otherwise intersect across all person groups (union within each ambiguous group)
                var intersection: MutableSet<String>? = null
                for (group in resolvedGroups) {
                    val groupUris = group.flatMapTo(HashSet()) { pid -> index[pid]?.mediaUris.orEmpty() }
                    if (intersection == null) {
                        intersection = groupUris
                    } else {
                        intersection.retainAll(groupUris)
                    }
                }
                return filterEligible(intersection.orEmpty())
            }
        }

        // Single-clause resolution
        val targetQuery = cleaned.ifBlank { lower }
        val matchedIds = resolveClause(targetQuery)
        if (matchedIds.isEmpty()) return emptySet()

        if (wantsSolo) {
            val soloUris = matchedIds.flatMapTo(LinkedHashSet()) { pid -> mediaUrisByFaceCount(pid, soloOnly = true) }
            return filterEligible(soloUris)
        }
        if (exactOnly && matchedIds.size == 1) {
            return filterEligible(exactSharedMediaUris(matchedIds, engineId))
        }
        if (wantsGroup) {
            val groupUris = matchedIds.flatMapTo(LinkedHashSet()) { pid -> mediaUrisByFaceCount(pid, soloOnly = false) }
            return filterEligible(groupUris)
        }

        val index = personMediaIndex(engineId, eligibleSet)
        val uris = matchedIds.flatMapTo(LinkedHashSet()) { pid -> index[pid]?.mediaUris.orEmpty() }
        return filterEligible(uris)
    }

    // ---- Pet Recognition (Manual Categorization & Automatic Species-Partitioned Clustering) ----

    fun setPersonIsPet(personId: String, isPet: Boolean) {
        val db = writableDatabase
        val engineId = resolvePersonEngineId(db, personId)
        db.update(
            "people",
            ContentValues().apply {
                put("is_pet", if (isPet) 1 else 0)
                if (isPet) put("is_me", 0)
                put("updated_at", System.currentTimeMillis())
            },
            "person_id = ?",
            arrayOf(personId)
        )
        invalidateCaches(engineId)
        FaceStoreEvents.notifyPeopleUpdated()
    }

    @Synchronized
    fun addOrClusterPetDetection(
        detection: PetDetection,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        maxDistance: Float = PetRecognitionEngine.DEFAULT_PET_CLUSTER_DISTANCE
    ): String? {
        if (detection.mediaUri.isBlank() || detection.visualEmbedding.isEmpty()) return null
        if (!detection.visualEmbedding.all { it.isFinite() }) return null
        val normEmb = normalize(detection.visualEmbedding)
        if (normEmb.all { it == 0f }) return null

        val db = writableDatabase
        val now = System.currentTimeMillis()
        val existingPersonId = db.rawQuery(
            "SELECT person_id FROM pet_detections WHERE media_uri = ? AND pet_index = ? AND engine_id = ?",
            arrayOf(detection.mediaUri, detection.petIndex.toString(), engineId)
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }

        var matchedPersonId: String? = existingPersonId
        if (matchedPersonId == null) {
            var bestDist = Float.POSITIVE_INFINITY
            db.rawQuery(
                """SELECT pd.person_id, pd.embedding, pd.breed_hint
                   FROM pet_detections pd
                   INNER JOIN people p ON pd.person_id = p.person_id
                   WHERE pd.engine_id = ?
                     AND pd.species = ?
                     AND COALESCE(p.entity_type, 'human') = 'pet'
                     AND pd.embedding IS NOT NULL""".trimIndent(),
                arrayOf(engineId, detection.species.label)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val pId = cursor.getString(0) ?: continue
                    val emb = decodeFloatArray(cursor.getBlob(1))
                    if (emb.size != normEmb.size) continue
                    val breed = cursor.getString(2).orEmpty()
                    var dist = cosineDistance(normEmb, normalize(emb))
                    if (detection.breedHint.isNotBlank() && breed.isNotBlank() &&
                        !detection.breedHint.equals(breed, ignoreCase = true)
                    ) {
                        dist += 0.12f
                    }
                    if (dist <= maxDistance && dist < bestDist) {
                        bestDist = dist
                        matchedPersonId = pId
                    }
                }
            }
        }

        db.beginTransaction()
        try {
            val resolvedPersonId = matchedPersonId ?: UUID.randomUUID().toString()
            if (matchedPersonId == null) {
                db.insertWithOnConflict(
                    "people",
                    null,
                    ContentValues().apply {
                        put("person_id", resolvedPersonId)
                        put("engine_id", engineId)
                        put("display_name", "")
                        put("is_hidden", 0)
                        put("is_pinned", 0)
                        put("is_me", 0)
                        put("is_pet", 1)
                        put("entity_type", "pet")
                        put("pet_species", detection.species.label)
                        put("auto_detected_pet", 1)
                        put("pet_confidence", detection.confidence)
                        put("updated_at", now)
                    },
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            } else {
                db.update(
                    "people",
                    ContentValues().apply {
                        put("is_pet", 1)
                        put("entity_type", "pet")
                        put("pet_species", detection.species.label)
                        put("auto_detected_pet", 1)
                        put("updated_at", now)
                    },
                    "person_id = ?",
                    arrayOf(resolvedPersonId)
                )
            }

            db.insertWithOnConflict(
                "pet_detections",
                null,
                ContentValues().apply {
                    put("id", "${engineId}#pet#${detection.mediaUri}#${detection.petIndex}")
                    put("media_uri", detection.mediaUri)
                    put("pet_index", detection.petIndex)
                    put("person_id", resolvedPersonId)
                    put("species", detection.species.label)
                    put("breed_hint", detection.breedHint)
                    put("confidence", detection.confidence)
                    put("detection_source", detection.detectionSource)
                    put("embedding", encodeFloatArray(normEmb))
                    put("embedding_dim", normEmb.size)
                    put("box_left", detection.bounds.left)
                    put("box_top", detection.bounds.top)
                    put("box_right", detection.bounds.right)
                    put("box_bottom", detection.bounds.bottom)
                    put("engine_id", engineId)
                    put("created_at", now)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
            return resolvedPersonId
        } finally {
            db.endTransaction()
            invalidateCaches(engineId)
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    // ---- Pipeline Comparison (Buffalo L vs YOLO v5) ----

    fun findCommonIndexedMediaUri(engineA: String, engineB: String): String? {
        val sql = """
            SELECT a.media_uri
            FROM indexed_media a
            JOIN indexed_media b ON a.media_uri = b.media_uri
            WHERE a.engine_id = ? AND b.engine_id = ? AND a.face_count > 0 AND b.face_count > 0
            ORDER BY a.indexed_at DESC
            LIMIT 1
        """.trimIndent()
        return querySingleString(readableDatabase, sql, arrayOf(engineA, engineB))
    }

    fun compareEnginesOnMedia(
        mediaUri: String,
        @Suppress("UNUSED_PARAMETER") context: Context? = null,
        engineA: String = com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine.ENGINE_ID,
        engineB: String = YoloFaceConstants.ENGINE_ID
    ): EngineComparisonResult {
        val facesA = facesForMedia(mediaUri, engineA).map {
            EngineComparisonFace(it.faceIndex, RectF(it.boxLeft, it.boxTop, it.boxRight, it.boxBottom), 1f)
        }
        val facesB = facesForMedia(mediaUri, engineB).map {
            EngineComparisonFace(it.faceIndex, RectF(it.boxLeft, it.boxTop, it.boxRight, it.boxBottom), 1f)
        }
        var matches = 0
        val usedB = BooleanArray(facesB.size)
        for (a in facesA) {
            var bestIdx = -1
            var bestIou = 0f
            for (j in facesB.indices) {
                if (usedB[j]) continue
                val b = facesB[j].bounds
                val interL = maxOf(a.bounds.left, b.left)
                val interT = maxOf(a.bounds.top, b.top)
                val interR = minOf(a.bounds.right, b.right)
                val interB = minOf(a.bounds.bottom, b.bottom)
                val interArea = maxOf(0f, interR - interL) * maxOf(0f, interB - interT)
                val areaA = maxOf(0f, a.bounds.width()) * maxOf(0f, a.bounds.height())
                val areaB = maxOf(0f, b.width()) * maxOf(0f, b.height())
                val denom = areaA + areaB - interArea
                val iou = if (denom > 0f) interArea / denom else 0f
                if (iou >= FaceRecognitionSettings.COMPARISON_IOU_THRESHOLD && iou > bestIou) {
                    bestIou = iou
                    bestIdx = j
                }
            }
            if (bestIdx >= 0) {
                usedB[bestIdx] = true
                matches++
            }
        }
        return EngineComparisonResult(mediaUri, engineA, facesA, engineB, facesB, matches)
    }

    // ---- Internal Helpers ----

    private fun resolvePersonEngineId(db: SQLiteDatabase, personId: String): String =
        querySingleString(db, "SELECT engine_id FROM people WHERE person_id = ?", arrayOf(personId))
            ?: FaceRecognitionSettings.getActiveEngine(appContext)

    private fun loadFaceNodes(engineId: String): List<FaceClustering.FaceNode> {
        val rejected = HashMap<String, MutableSet<String>>()
        readableDatabase.rawQuery("SELECT face_id, cluster_id FROM not_person_feedback", null).use { c ->
            while (c.moveToNext()) {
                rejected.getOrPut(c.getString(0)) { HashSet() }.add(c.getString(1))
            }
        }
        val lockedPeople = HashSet<String>()
        readableDatabase.rawQuery(
            """
            SELECT person_id FROM people
            WHERE engine_id = ?
              AND (COALESCE(display_name, '') != '' OR COALESCE(is_hidden, 0) = 1
                   OR COALESCE(is_pinned, 0) = 1 OR COALESCE(is_me, 0) = 1)
            """.trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                c.getString(0)?.takeIf { it.isNotBlank() }?.let { lockedPeople.add(it) }
            }
        }
        val cachedLocations = runCatching {
            PhotoMapLocationCache.getInstance(appContext).loadAll()
        }.getOrDefault(emptyMap())
        val nodes = ArrayList<FaceClustering.FaceNode>()
        val sql = """
            SELECT f.face_id, f.embedding, f.creation_time, fc.cluster_id, f.score, f.blur, f.is_sideways,
                   f.media_uri, f.box_left, f.box_top, f.box_right, f.box_bottom, cp.person_id
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.engine_id = ?
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val fid = c.getString(0)
                val emb = decodeFloatArray(c.getBlob(1))
                if (emb.isEmpty()) continue
                val time = c.getLong(2)
                val cid = c.getString(3)
                val score = c.getFloat(4)
                val blur = c.getFloat(5)
                val sideways = c.getInt(6) != 0
                val mediaUri = c.getString(7)
                val boxW = (c.getFloat(10) - c.getFloat(8)).coerceAtLeast(0f)
                val boxH = (c.getFloat(11) - c.getFloat(9)).coerceAtLeast(0f)
                val priorPersonId = c.getString(12)
                val bad = blur < YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD ||
                    score < YoloFaceConstants.MIN_QUALITY_FACE_SCORE ||
                    sideways
                val quality = YoloFacePipeline.computeContinuousQuality(
                    score = score,
                    blurValue = blur,
                    isSideways = sideways,
                    boxWidthNorm = boxW,
                    boxHeightNorm = boxH
                )
                val locPoint = if (!mediaUri.isNullOrBlank()) cachedLocations[mediaUri]?.point else null
                nodes.add(
                    FaceClustering.FaceNode(
                        faceId = fid,
                        embedding = emb,
                        creationTime = time,
                        clusterId = cid,
                        bad = bad,
                        rejectedClusterIds = rejected[fid].orEmpty(),
                        mediaUri = mediaUri,
                        quality = quality,
                        lockedPersonId = if (priorPersonId != null && priorPersonId in lockedPeople) priorPersonId else null,
                        priorPersonId = priorPersonId,
                        latitude = locPoint?.latitude,
                        longitude = locPoint?.longitude
                    )
                )
            }
        }
        return nodes
    }

    private fun loadClusterMeans(engineId: String): Map<String, FaceClustering.ClusterMean> {
        val map = HashMap<String, FaceClustering.ClusterMean>()
        readableDatabase.rawQuery(
            "SELECT cluster_id, avg, count FROM cluster_summary WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val avg = decodeFloatArray(c.getBlob(1))
                if (avg.isNotEmpty()) {
                    map[c.getString(0)] = FaceClustering.ClusterMean(avg, c.getInt(2))
                }
            }
        }
        return map
    }

    private fun setMeta(db: SQLiteDatabase, key: String, value: String) {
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

    private fun getMeta(key: String): String? =
        querySingleString(readableDatabase, "SELECT value FROM ml_meta WHERE key = ?", arrayOf(key))

    private fun querySingleString(db: SQLiteDatabase, sql: String, args: Array<String>?): String? =
        db.rawQuery(sql, args).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    private fun querySingleInt(db: SQLiteDatabase, sql: String, args: Array<String>?): Int? =
        db.rawQuery(sql, args).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else null }

    companion object {
        const val DB_NAME = "face_index.db"
        const val DATABASE_NAME = DB_NAME
        private const val DB_VERSION = 8
        private const val KEY_GROUPING_DIRTY = "grouping_dirty"
        private const val KEY_GROUPING_ERROR = "grouping_error"

        @Volatile private var instance: FaceClusterStore? = null

        fun getInstance(context: Context): FaceClusterStore {
            return instance ?: synchronized(this) {
                instance ?: FaceClusterStore(context.applicationContext).also { instance = it }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
            }
        }

        internal fun encodeFloatArray(arr: FloatArray): ByteArray {
            val buf = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in arr) buf.putFloat(v)
            return buf.array()
        }

        internal fun decodeFloatArray(bytes: ByteArray?): FloatArray {
            if (bytes == null || bytes.size < 4) return FloatArray(0)
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(bytes.size / 4) { buf.float }
        }

        fun normalize(vec: FloatArray): FloatArray {
            if (vec.isEmpty()) return FloatArray(0)
            var sumSq = 0.0
            for (v in vec) {
                if (!v.isFinite()) return FloatArray(vec.size)
                sumSq += v.toDouble() * v.toDouble()
            }
            val norm = kotlin.math.sqrt(sumSq)
            if (norm <= 1e-12) return FloatArray(vec.size)
            return FloatArray(vec.size) { i -> (vec[i] / norm).toFloat() }
        }

        fun cosineDistance(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size || a.isEmpty()) return 1f
            var dot = 0.0
            for (i in a.indices) dot += a[i].toDouble() * b[i].toDouble()
            return (1.0 - dot.coerceIn(-1.0, 1.0)).toFloat()
        }
    }
}

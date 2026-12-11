package com.amresalehin.emregallery.face

import android.database.sqlite.SQLiteDatabase

/**
 * Encapsulates table names, DDL creation statements, and version migrations
 * for the face recognition SQLite database.
 */
object FaceDbSchema {

    const val DATABASE_NAME = "face_index.db"
    const val DATABASE_VERSION = 6

    const val TABLE_PEOPLE = "people"
    const val TABLE_CLUSTERS = "clusters"
    const val TABLE_FACES = "faces"
    const val TABLE_INDEXED_MEDIA = "indexed_media"
    const val TABLE_FACE_FEEDBACK = "face_feedback"
    const val TABLE_REVIEW_SUGGESTIONS = "review_suggestions"
    const val TABLE_FACE_METRICS_V2 = "face_metrics_v2"
    const val TABLE_GROUPING_STATE = "grouping_state"
    const val TABLE_DISMISSED_FACE_BOXES = "dismissed_face_boxes"
    const val TABLE_PET_DETECTIONS = "pet_detections"
    const val TABLE_VIDEO_FACE_TRACKS = "video_face_tracks"
    const val TABLE_CORRECTION_HISTORY = "correction_history"

    fun createAll(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE people (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL DEFAULT '',
                cover_face_id TEXT,
                cover_media_uri TEXT,
                cover_face_index INTEGER,
                is_hidden INTEGER NOT NULL DEFAULT 0,
                is_pinned INTEGER NOT NULL DEFAULT 0,
                is_me INTEGER NOT NULL DEFAULT 0,
                is_pet INTEGER NOT NULL DEFAULT 0,
                entity_type TEXT NOT NULL DEFAULT 'human',
                pet_species TEXT NOT NULL DEFAULT '',
                auto_detected_pet INTEGER NOT NULL DEFAULT 0,
                pet_confidence REAL NOT NULL DEFAULT 0.0,
                show_less INTEGER NOT NULL DEFAULT 0,
                allow_recognition INTEGER NOT NULL DEFAULT 1,
                allow_memories INTEGER NOT NULL DEFAULT 1,
                allow_search INTEGER NOT NULL DEFAULT 1,
                relationship TEXT NOT NULL DEFAULT '',
                aliases TEXT NOT NULL DEFAULT '',
                birthday TEXT NOT NULL DEFAULT '',
                engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX idx_people_engine ON people(engine_id)")

        db.execSQL(
            """CREATE TABLE clusters (
                id TEXT PRIMARY KEY,
                person_id TEXT,
                display_name TEXT NOT NULL,
                centroid BLOB NOT NULL,
                embedding_dim INTEGER NOT NULL DEFAULT 512,
                engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                model_version TEXT NOT NULL DEFAULT 'w600k_r50',
                face_count INTEGER NOT NULL DEFAULT 0,
                representative_face_id TEXT,
                created_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL,
                FOREIGN KEY(person_id) REFERENCES people(id) ON DELETE SET NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX idx_clusters_person ON clusters(person_id)")
        db.execSQL("CREATE INDEX idx_clusters_engine ON clusters(engine_id, model_version)")

        db.execSQL(
            """CREATE TABLE faces (
                media_uri TEXT NOT NULL,
                face_index INTEGER NOT NULL,
                engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                face_id TEXT,
                cluster_id TEXT,
                person_id TEXT,
                embedding BLOB NOT NULL,
                model_version TEXT NOT NULL DEFAULT 'w600k_r50',
                embedding_dim INTEGER NOT NULL DEFAULT 512,
                format_version INTEGER NOT NULL DEFAULT 1,
                box_left REAL NOT NULL DEFAULT 0.0,
                box_top REAL NOT NULL DEFAULT 0.0,
                box_right REAL NOT NULL DEFAULT 0.0,
                box_bottom REAL NOT NULL DEFAULT 0.0,
                detection_confidence REAL NOT NULL DEFAULT 1.0,
                quality_score REAL NOT NULL DEFAULT 1.0,
                created_at INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(media_uri, face_index, engine_id),
                FOREIGN KEY(cluster_id) REFERENCES clusters(id) ON DELETE SET NULL,
                FOREIGN KEY(person_id) REFERENCES people(id) ON DELETE SET NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX idx_faces_engine_cluster ON faces(engine_id, cluster_id)")
        db.execSQL("CREATE INDEX idx_faces_engine_person ON faces(engine_id, person_id)")
        db.execSQL("CREATE INDEX idx_faces_media ON faces(media_uri)")

        db.execSQL(
            """CREATE TABLE indexed_media (
                media_uri TEXT NOT NULL,
                engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                indexed_at INTEGER NOT NULL,
                face_count INTEGER NOT NULL,
                status TEXT NOT NULL,
                error_message TEXT,
                capture_time_ms INTEGER NOT NULL DEFAULT 0,
                latitude REAL,
                longitude REAL,
                is_video INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(media_uri, engine_id)
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX idx_indexed_media_engine ON indexed_media(engine_id, status)")

        db.execSQL(
            """CREATE TABLE face_feedback (
                id TEXT PRIMARY KEY,
                feedback_type TEXT NOT NULL,
                source_id TEXT NOT NULL,
                target_id TEXT NOT NULL,
                engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                notes TEXT,
                created_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX idx_feedback_source ON face_feedback(source_id)")
        db.execSQL("CREATE INDEX idx_feedback_target ON face_feedback(target_id)")
        db.execSQL("CREATE INDEX idx_feedback_engine ON face_feedback(engine_id)")

        db.execSQL(
            """CREATE TABLE review_suggestions (
                id TEXT PRIMARY KEY,
                face_id TEXT NOT NULL,
                media_uri TEXT NOT NULL,
                face_index INTEGER NOT NULL,
                engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                suggested_person_id TEXT NOT NULL,
                distance REAL NOT NULL,
                status TEXT NOT NULL DEFAULT 'pending',
                created_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX idx_suggestions_face ON review_suggestions(face_id)")
        db.execSQL("CREATE INDEX idx_suggestions_person ON review_suggestions(suggested_person_id)")
        db.execSQL("CREATE INDEX idx_suggestions_engine ON review_suggestions(engine_id)")

        db.execSQL(
            """CREATE TABLE IF NOT EXISTS face_metrics_v2 (
                media_uri TEXT NOT NULL,
                face_index INTEGER NOT NULL,
                engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                blur_score REAL NOT NULL DEFAULT 1.0,
                pose_score REAL NOT NULL DEFAULT 1.0,
                size_ratio REAL NOT NULL DEFAULT 0.05,
                aspect_ratio REAL NOT NULL DEFAULT 0.85,
                overall_quality REAL NOT NULL DEFAULT 1.0,
                version INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                PRIMARY KEY(media_uri, face_index, engine_id)
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_face_metrics_engine ON face_metrics_v2(engine_id)")

        db.execSQL(
            """CREATE TABLE IF NOT EXISTS grouping_state (
                engine_id TEXT NOT NULL, model_version TEXT NOT NULL,
                strategy_version INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'pending',
                grouped_people INTEGER NOT NULL DEFAULT 0, face_count INTEGER NOT NULL DEFAULT 0,
                error_message TEXT, updated_at INTEGER NOT NULL,
                PRIMARY KEY(engine_id, model_version)
            )""".trimIndent()
        )

        db.execSQL(
            """CREATE TABLE IF NOT EXISTS dismissed_face_boxes (
                id TEXT PRIMARY KEY,
                media_uri TEXT NOT NULL,
                engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                box_left REAL NOT NULL,
                box_top REAL NOT NULL,
                box_right REAL NOT NULL,
                box_bottom REAL NOT NULL,
                created_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_dismissed_boxes_media ON dismissed_face_boxes(media_uri, engine_id)")

        createV6Tables(db)
        ensureIndexes(db)
    }

    private fun createV6Tables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS pet_detections (
                id TEXT PRIMARY KEY,
                media_uri TEXT NOT NULL,
                pet_index INTEGER NOT NULL DEFAULT 0,
                person_id TEXT,
                species TEXT NOT NULL,
                breed_hint TEXT NOT NULL DEFAULT '',
                confidence REAL NOT NULL DEFAULT 0.0,
                detection_source TEXT NOT NULL DEFAULT 'auto',
                embedding BLOB,
                embedding_dim INTEGER NOT NULL DEFAULT 0,
                box_left REAL NOT NULL DEFAULT 0.0,
                box_top REAL NOT NULL DEFAULT 0.0,
                box_right REAL NOT NULL DEFAULT 1.0,
                box_bottom REAL NOT NULL DEFAULT 1.0,
                engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                created_at INTEGER NOT NULL,
                UNIQUE(media_uri, pet_index, engine_id),
                FOREIGN KEY(person_id) REFERENCES people(id) ON DELETE SET NULL
            )""".trimIndent()
        )

        db.execSQL(
            """CREATE TABLE IF NOT EXISTS video_face_tracks (
                id TEXT PRIMARY KEY,
                media_uri TEXT NOT NULL,
                engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                track_index INTEGER NOT NULL,
                person_id TEXT,
                cluster_id TEXT,
                start_time_ms INTEGER NOT NULL DEFAULT 0,
                end_time_ms INTEGER NOT NULL DEFAULT 0,
                best_frame_time_ms INTEGER NOT NULL DEFAULT 0,
                frame_count INTEGER NOT NULL DEFAULT 1,
                confidence REAL NOT NULL DEFAULT 1.0,
                quality_score REAL NOT NULL DEFAULT 1.0,
                box_left REAL NOT NULL DEFAULT 0.0,
                box_top REAL NOT NULL DEFAULT 0.0,
                box_right REAL NOT NULL DEFAULT 0.0,
                box_bottom REAL NOT NULL DEFAULT 0.0,
                created_at INTEGER NOT NULL,
                UNIQUE(media_uri, track_index, engine_id),
                FOREIGN KEY(person_id) REFERENCES people(id) ON DELETE SET NULL
            )""".trimIndent()
        )

        db.execSQL(
            """CREATE TABLE IF NOT EXISTS correction_history (
                id TEXT PRIMARY KEY,
                engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                action_type TEXT NOT NULL,
                summary TEXT NOT NULL,
                payload_json TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'applied',
                created_at INTEGER NOT NULL,
                reverted_at INTEGER
            )""".trimIndent()
        )
    }

    fun ensureIndexes(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_faces_engine_model ON faces(engine_id, model_version)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_faces_cluster_engine_model ON faces(cluster_id, engine_id, model_version)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_faces_person_media ON faces(person_id, media_uri)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_faces_engine_person_media ON faces(engine_id, person_id, media_uri)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_faces_media_engine ON faces(media_uri, engine_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_clusters_engine_person ON clusters(engine_id, person_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_faces_face_id ON faces(face_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_people_engine_hidden ON people(engine_id, is_hidden)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_suggestions_engine_status_dist ON review_suggestions(engine_id, status, distance)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_suggestions_media ON review_suggestions(media_uri)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_feedback_engine_type_source ON face_feedback(engine_id, feedback_type, source_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_pet_detections_engine_person ON pet_detections(engine_id, person_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_pet_detections_media ON pet_detections(media_uri, engine_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_video_tracks_media ON video_face_tracks(media_uri, engine_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_video_tracks_person ON video_face_tracks(person_id, engine_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_correction_history_engine_time ON correction_history(engine_id, status, created_at DESC)")
        }
    }

    fun upgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS face_metrics_v2 (
                    media_uri TEXT NOT NULL,
                    face_index INTEGER NOT NULL,
                    engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                    blur_score REAL NOT NULL DEFAULT 1.0,
                    pose_score REAL NOT NULL DEFAULT 1.0,
                    size_ratio REAL NOT NULL DEFAULT 0.05,
                    aspect_ratio REAL NOT NULL DEFAULT 0.85,
                    overall_quality REAL NOT NULL DEFAULT 1.0,
                    version INTEGER NOT NULL DEFAULT 1,
                    created_at INTEGER NOT NULL,
                    PRIMARY KEY(media_uri, face_index, engine_id)
                )""".trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_face_metrics_engine ON face_metrics_v2(engine_id)")
        }
        if (oldVersion < 3) {
            runCatching {
                db.execSQL("ALTER TABLE indexed_media ADD COLUMN error_message TEXT")
            }
        }
        if (oldVersion < 4) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS grouping_state (
                    engine_id TEXT NOT NULL, model_version TEXT NOT NULL,
                    strategy_version INTEGER NOT NULL DEFAULT 0,
                    status TEXT NOT NULL DEFAULT 'pending',
                    grouped_people INTEGER NOT NULL DEFAULT 0, face_count INTEGER NOT NULL DEFAULT 0,
                    error_message TEXT, updated_at INTEGER NOT NULL,
                    PRIMARY KEY(engine_id, model_version)
                )""".trimIndent()
            )
        }
        if (oldVersion < 5) {
            val alterColumns = listOf(
                "ALTER TABLE people ADD COLUMN cover_face_index INTEGER",
                "ALTER TABLE people ADD COLUMN is_pinned INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE people ADD COLUMN is_me INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE people ADD COLUMN is_pet INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE people ADD COLUMN show_less INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE people ADD COLUMN relationship TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE people ADD COLUMN aliases TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE people ADD COLUMN birthday TEXT NOT NULL DEFAULT ''"
            )
            alterColumns.forEach { sql -> runCatching { db.execSQL(sql) } }
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS dismissed_face_boxes (
                    id TEXT PRIMARY KEY,
                    media_uri TEXT NOT NULL,
                    engine_id TEXT NOT NULL DEFAULT 'buffalo_l',
                    box_left REAL NOT NULL,
                    box_top REAL NOT NULL,
                    box_right REAL NOT NULL,
                    box_bottom REAL NOT NULL,
                    created_at INTEGER NOT NULL
                )""".trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_dismissed_boxes_media ON dismissed_face_boxes(media_uri, engine_id)")
        }
        if (oldVersion < 6) {
            val alterV6Columns = listOf(
                "ALTER TABLE people ADD COLUMN entity_type TEXT NOT NULL DEFAULT 'human'",
                "ALTER TABLE people ADD COLUMN pet_species TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE people ADD COLUMN auto_detected_pet INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE people ADD COLUMN pet_confidence REAL NOT NULL DEFAULT 0.0",
                "ALTER TABLE people ADD COLUMN allow_recognition INTEGER NOT NULL DEFAULT 1",
                "ALTER TABLE people ADD COLUMN allow_memories INTEGER NOT NULL DEFAULT 1",
                "ALTER TABLE people ADD COLUMN allow_search INTEGER NOT NULL DEFAULT 1",
                "ALTER TABLE indexed_media ADD COLUMN capture_time_ms INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE indexed_media ADD COLUMN latitude REAL",
                "ALTER TABLE indexed_media ADD COLUMN longitude REAL",
                "ALTER TABLE indexed_media ADD COLUMN is_video INTEGER NOT NULL DEFAULT 0"
            )
            alterV6Columns.forEach { sql -> runCatching { db.execSQL(sql) } }
            createV6Tables(db)
            ensureIndexes(db)
        }
    }
}

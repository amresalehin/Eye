package com.amresalehin.emre.ai.embeddings

import android.database.sqlite.SQLiteDatabase

/** SQLite schema constants, FTS5 setup, and version migrations for [MediaKnowledgeStore]. */
internal object MediaKnowledgeSchema {
    const val DB_NAME = "emre_media_knowledge.db"
    const val DB_VERSION = 5
    const val TABLE_DOCS = "media_knowledge_docs"
    const val TABLE_CHUNKS = "media_knowledge_chunks"
    const val TABLE_FAILED = "media_knowledge_failed"
    const val TABLE_SKIPPED = "media_knowledge_skipped"
    const val TABLE_FTS = "media_knowledge_fts"
    const val IVF_MIN_CHUNKS = 2048
    const val FIELD_TYPE_SEARCH_DOC = "search_doc"
    val FTS_TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{Nd}_]+")

    fun createAllTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_DOCS (
                media_uri TEXT NOT NULL,
                content_hash TEXT NOT NULL,
                full_text TEXT NOT NULL,
                model_id TEXT NOT NULL,
                indexed_at_millis INTEGER NOT NULL DEFAULT 0,
                file_fingerprint TEXT NOT NULL DEFAULT '',
                doc_title TEXT NOT NULL DEFAULT '',
                PRIMARY KEY (media_uri, model_id)
            )
            """.trimIndent()
        )
        createV3ChunksTable(db, TABLE_CHUNKS)
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model ON $TABLE_CHUNKS(model_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model_field ON $TABLE_CHUNKS(model_id, field_type)")
        createFailedTable(db)
        createSkippedTable(db)
        createFtsTable(db)
    }

    private fun createFtsTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts4(
                    media_uri,
                    model_id,
                    chunk_index,
                    doc_title,
                    chunk_text,
                    notindexed=media_uri,
                    notindexed=model_id,
                    notindexed=chunk_index
                )
                """.trimIndent()
            )
        }.onFailure {
            runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts4(
                        media_uri,
                        model_id,
                        chunk_index,
                        doc_title,
                        chunk_text
                    )
                    """.trimIndent()
                )
            }
        }
    }

    fun hasFtsTable(db: SQLiteDatabase): Boolean = runCatching {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1",
            arrayOf(TABLE_FTS)
        ).use { it.moveToFirst() }
    }.getOrDefault(false)

    fun createSkippedTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_SKIPPED (
                media_uri TEXT NOT NULL,
                model_id TEXT NOT NULL,
                file_fingerprint TEXT NOT NULL DEFAULT '',
                skipped_at_millis INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (media_uri, model_id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_skipped_model ON $TABLE_SKIPPED(model_id)")
    }

        private fun createFailedTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_FAILED (
                media_uri TEXT NOT NULL,
                model_id TEXT NOT NULL,
                content_hash TEXT NOT NULL DEFAULT '',
                error_reason TEXT NOT NULL DEFAULT '',
                failed_at_millis INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (media_uri, model_id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_failed_model ON $TABLE_FAILED(model_id)")
    }

    private fun createV3ChunksTable(db: SQLiteDatabase, tableName: String) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $tableName (
                media_uri TEXT NOT NULL,
                chunk_index INTEGER NOT NULL,
                chunk_text TEXT NOT NULL,
                dim INTEGER NOT NULL,
                embedding BLOB NOT NULL,
                model_id TEXT NOT NULL,
                field_type TEXT NOT NULL DEFAULT 'search_doc',
                PRIMARY KEY (media_uri, model_id, field_type, chunk_index)
            )
            """.trimIndent()
        )
    }

    fun upgradeDatabase(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.beginTransaction()
            try {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ${TABLE_DOCS}_v2 (
                        media_uri TEXT NOT NULL,
                        content_hash TEXT NOT NULL,
                        full_text TEXT NOT NULL,
                        model_id TEXT NOT NULL,
                        indexed_at_millis INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY (media_uri, model_id)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO ${TABLE_DOCS}_v2 (media_uri, content_hash, full_text, model_id, indexed_at_millis)
                    SELECT media_uri, content_hash, full_text, model_id, indexed_at_millis FROM $TABLE_DOCS
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE $TABLE_DOCS")
                db.execSQL("ALTER TABLE ${TABLE_DOCS}_v2 RENAME TO $TABLE_DOCS")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ${TABLE_CHUNKS}_v2 (
                        media_uri TEXT NOT NULL,
                        chunk_index INTEGER NOT NULL,
                        chunk_text TEXT NOT NULL,
                        dim INTEGER NOT NULL,
                        embedding BLOB NOT NULL,
                        model_id TEXT NOT NULL,
                        PRIMARY KEY (media_uri, model_id, chunk_index)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO ${TABLE_CHUNKS}_v2 (media_uri, chunk_index, chunk_text, dim, embedding, model_id)
                    SELECT media_uri, chunk_index, chunk_text, dim, embedding, model_id FROM $TABLE_CHUNKS
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE $TABLE_CHUNKS")
                db.execSQL("ALTER TABLE ${TABLE_CHUNKS}_v2 RENAME TO $TABLE_CHUNKS")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model ON $TABLE_CHUNKS(model_id)")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (oldVersion < 3) {
            db.beginTransaction()
            try {
                createV3ChunksTable(db, "${TABLE_CHUNKS}_v3")
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO ${TABLE_CHUNKS}_v3 (media_uri, chunk_index, chunk_text, dim, embedding, model_id, field_type)
                    SELECT media_uri, chunk_index, chunk_text, dim, embedding, model_id, '$FIELD_TYPE_SEARCH_DOC' FROM $TABLE_CHUNKS
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE $TABLE_CHUNKS")
                db.execSQL("ALTER TABLE ${TABLE_CHUNKS}_v3 RENAME TO $TABLE_CHUNKS")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model ON $TABLE_CHUNKS(model_id)")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model_field ON $TABLE_CHUNKS(model_id, field_type)")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (oldVersion < 4) {
            createFailedTable(db)
        }
        if (oldVersion < 5) {
            runCatching {
                db.execSQL("ALTER TABLE $TABLE_DOCS ADD COLUMN file_fingerprint TEXT NOT NULL DEFAULT ''")
            }
            runCatching {
                db.execSQL("ALTER TABLE $TABLE_DOCS ADD COLUMN doc_title TEXT NOT NULL DEFAULT ''")
            }
            createFtsTable(db)
            if (hasFtsTable(db)) {
                runCatching {
                    db.execSQL("DELETE FROM $TABLE_FTS")
                    db.execSQL(
                        """
                        INSERT INTO $TABLE_FTS (media_uri, model_id, chunk_index, doc_title, chunk_text)
                        SELECT c.media_uri, c.model_id, c.chunk_index, COALESCE(d.doc_title, ''), c.chunk_text
                        FROM $TABLE_CHUNKS c
                        LEFT JOIN $TABLE_DOCS d ON d.media_uri = c.media_uri AND d.model_id = c.model_id
                        WHERE c.field_type = '$FIELD_TYPE_SEARCH_DOC'
                        """.trimIndent()
                    )
                }
            }
        }
    }
}

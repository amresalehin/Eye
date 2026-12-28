package com.amresalehin.emregallery.files.explorer

import android.database.sqlite.SQLiteDatabase

/**
 * Owns SQLite DDL creation, schema migrations (v1..v6), and FTS4 table availability checks
 * for `eye_file_explorer.db`.
 */
internal class FileExplorerSchema {

    @Volatile
    private var cachedHasSearchFts: Boolean? = null

    @Volatile
    private var cachedHasContentFts: Boolean? = null

    fun createAllTables(db: SQLiteDatabase) {
        createIndexedTables(db)

        db.execSQL(
            """
            CREATE TABLE folder_size_cache (
                folder_path TEXT PRIMARY KEY NOT NULL,
                size_bytes INTEGER NOT NULL,
                file_count INTEGER NOT NULL,
                folder_count INTEGER NOT NULL,
                updated_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE recent_folders (
                path TEXT PRIMARY KEY NOT NULL,
                visited_at_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE custom_bookmarks (
                path TEXT PRIMARY KEY NOT NULL,
                label TEXT NOT NULL,
                created_at_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE folder_display_overrides (
                directory_path TEXT PRIMARY KEY NOT NULL,
                view_mode TEXT,
                grid_columns INTEGER,
                sort_field TEXT,
                sort_ascending INTEGER,
                sort_folders_first INTEGER,
                group_by TEXT,
                show_hidden INTEGER,
                show_folder_sizes INTEGER,
                updated_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createIndexedTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS indexed_files (
                path TEXT PRIMARY KEY NOT NULL,
                root_path TEXT NOT NULL,
                parent_path TEXT NOT NULL,
                name TEXT NOT NULL,
                is_directory INTEGER NOT NULL,
                size_bytes INTEGER NOT NULL,
                last_modified_millis INTEGER NOT NULL,
                extension TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                is_hidden INTEGER NOT NULL,
                category TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_cat ON indexed_files(root_path, is_directory, category, is_hidden, last_modified_millis DESC)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_cat_name ON indexed_files(root_path, is_directory, category, is_hidden, name COLLATE NOCASE)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_cat_size ON indexed_files(root_path, is_directory, category, is_hidden, size_bytes DESC)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_size ON indexed_files(root_path, is_directory, is_hidden, size_bytes DESC)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_mod ON indexed_files(root_path, is_directory, is_hidden, last_modified_millis DESC)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_parent ON indexed_files(parent_path, is_directory, name COLLATE NOCASE)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_name ON indexed_files(root_path, name COLLATE NOCASE)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_ext ON indexed_files(root_path, is_directory, extension, is_hidden)"
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS index_sync_state (
                root_path TEXT PRIMARY KEY NOT NULL,
                last_synced_millis INTEGER NOT NULL,
                file_count INTEGER NOT NULL,
                total_bytes INTEGER NOT NULL,
                media_store_version TEXT NOT NULL DEFAULT '',
                media_store_generation INTEGER NOT NULL DEFAULT -1,
                sync_source TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS directory_snapshots (
                directory_path TEXT PRIMARY KEY NOT NULL,
                dir_last_modified_millis INTEGER NOT NULL,
                synced_at_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )
        createSearchFtsTable(db)
        createContentIndexTables(db)
    }

    private fun createSearchFtsTable(db: SQLiteDatabase) {
        cachedHasSearchFts = null
        val created = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS indexed_files_fts USING fts4(
                    name_tokens,
                    path_tokens,
                    extension,
                    tokenize=unicode61,
                    prefix='1,2,3'
                )
                """.trimIndent()
            )
            true
        }.getOrDefault(false)
        if (!created) {
            runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS indexed_files_fts USING fts4(
                        name_tokens,
                        path_tokens,
                        extension
                    )
                    """.trimIndent()
                )
            }
        }
    }

    private fun createContentIndexTables(db: SQLiteDatabase) {
        cachedHasContentFts = null
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS file_content_meta (
                path TEXT PRIMARY KEY NOT NULL,
                root_path TEXT NOT NULL,
                last_modified_millis INTEGER NOT NULL,
                size_bytes INTEGER NOT NULL,
                indexed_at_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_file_content_meta_root ON file_content_meta(root_path)"
        )
        val created = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS file_content_fts USING fts4(
                    body,
                    tokenize=unicode61,
                    prefix='1,2,3'
                )
                """.trimIndent()
            )
            true
        }.getOrDefault(false)
        if (!created) {
            runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS file_content_fts USING fts4(
                        body
                    )
                    """.trimIndent()
                )
            }
        }
    }

    fun hasContentFtsTable(db: SQLiteDatabase): Boolean {
        cachedHasContentFts?.let { return it }
        val exists = runCatching {
            db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='file_content_fts' LIMIT 1",
                null
            ).use { it.moveToFirst() }
        }.getOrDefault(false)
        cachedHasContentFts = exists
        return exists
    }

    fun hasSearchFtsTable(db: SQLiteDatabase): Boolean {
        cachedHasSearchFts?.let { return it }
        val exists = runCatching {
            db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='indexed_files_fts' LIMIT 1",
                null
            ).use { it.moveToFirst() }
        }.getOrDefault(false)
        cachedHasSearchFts = exists
        return exists
    }

    private fun rebuildSearchFts(db: SQLiteDatabase) {
        if (!hasSearchFtsTable(db)) return
        runCatching {
            db.delete("indexed_files_fts", null, null)
            val insertStmt = db.compileStatement(
                "INSERT INTO indexed_files_fts(rowid, name_tokens, path_tokens, extension) VALUES (?, ?, ?, ?)"
            )
            try {
                db.rawQuery(
                    "SELECT rowid, name, parent_path, extension FROM indexed_files",
                    null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val rowId = cursor.getLong(0)
                        val name = cursor.getString(1) ?: ""
                        val parentPath = cursor.getString(2) ?: ""
                        val ext = cursor.getString(3) ?: ""
                        insertStmt.clearBindings()
                        insertStmt.bindLong(1, rowId)
                        insertStmt.bindString(2, FileExplorerSearchEngine.buildSearchableTokens(name))
                        insertStmt.bindString(3, FileExplorerSearchEngine.buildSearchableTokens(parentPath))
                        insertStmt.bindString(4, ext.lowercase())
                        insertStmt.executeInsert()
                    }
                }
            } finally {
                insertStmt.close()
            }
        }
    }

    fun upgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE index_sync_state ADD COLUMN media_store_version TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE index_sync_state ADD COLUMN media_store_generation INTEGER NOT NULL DEFAULT -1") }
            runCatching { db.execSQL("ALTER TABLE index_sync_state ADD COLUMN sync_source TEXT NOT NULL DEFAULT ''") }
        }
        if (oldVersion < 3) {
            createIndexedTables(db)
        }
        if (oldVersion < 4) {
            createSearchFtsTable(db)
            rebuildSearchFts(db)
        }
        if (oldVersion < 5) {
            createContentIndexTables(db)
        }
        if (oldVersion < 6) {
            runCatching {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_ext ON indexed_files(root_path, is_directory, extension, is_hidden)"
                )
            }
        }
    }
}

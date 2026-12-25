package com.amresalehin.emregallery.studio.backup

import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaItem
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IntelligenceBackupTest {

    @Before
    fun setUp() {
        BackupRestoreUiController.resetForTests()
    }

    @Test
    fun cryptoRoundTripAndWrongPassphraseRejection() {
        val tempDir = Files.createTempDirectory("emrebak_crypto_test_").toFile()
        try {
            val plain = File(tempDir, "plain.zip").apply {
                writeBytes("PK\u0003\u0004synthetic-backup-payload-1234567890".toByteArray(Charsets.UTF_8))
            }
            val encrypted = File(tempDir, "out.emrebak")
            val decrypted = File(tempDir, "dec.zip")

            assertFalse(IntelligenceBackupCrypto.isEncryptedFile(plain))

            FileOutputStream(encrypted).use { out ->
                IntelligenceBackupCrypto.encryptFileToStream(
                    plainZipFile = plain,
                    outputStream = out,
                    passphrase = "correct-horse-battery".toCharArray(),
                    iterations = 15_000
                )
            }

            assertTrue(IntelligenceBackupCrypto.isEncryptedFile(encrypted))

            IntelligenceBackupCrypto.decryptFileToFile(
                encryptedFile = encrypted,
                destPlainZipFile = decrypted,
                passphrase = "correct-horse-battery".toCharArray()
            )
            assertArrayEquals(plain.readBytes(), decrypted.readBytes())

            // Wrong passphrase must throw InvalidBackupPassphraseException and delete temp output
            val badDecrypted = File(tempDir, "bad.zip")
            try {
                IntelligenceBackupCrypto.decryptFileToFile(
                    encryptedFile = encrypted,
                    destPlainZipFile = badDecrypted,
                    passphrase = "wrong-passphrase".toCharArray()
                )
                fail("Expected InvalidBackupPassphraseException")
            } catch (_: InvalidBackupPassphraseException) {
                assertFalse(badDecrypted.exists())
            }

            // Tampered GCM tag must fail authentication deterministically
            val tampered = File(tempDir, "tampered.emrebak").apply {
                val bytes = encrypted.readBytes()
                bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0xFF).toByte()
                writeBytes(bytes)
            }
            try {
                IntelligenceBackupCrypto.decryptFileToFile(
                    encryptedFile = tampered,
                    destPlainZipFile = badDecrypted,
                    passphrase = "correct-horse-battery".toCharArray()
                )
                fail("Expected InvalidBackupPassphraseException for tampered ciphertext")
            } catch (_: InvalidBackupPassphraseException) {
                assertFalse(badDecrypted.exists())
            }

            // Blank passphrase must throw BackupPassphraseRequiredException
            try {
                IntelligenceBackupCrypto.decryptFileToFile(
                    encryptedFile = encrypted,
                    destPlainZipFile = badDecrypted,
                    passphrase = CharArray(0)
                )
                fail("Expected BackupPassphraseRequiredException")
            } catch (_: BackupPassphraseRequiredException) {
                // expected
            }

            // Truncated archive must throw InvalidBackupArchiveException, NOT InvalidBackupPassphraseException
            val truncated = File(tempDir, "truncated.emrebak").apply {
                writeBytes(encrypted.readBytes().copyOf(20))
            }
            try {
                IntelligenceBackupCrypto.decryptFileToFile(
                    encryptedFile = truncated,
                    destPlainZipFile = badDecrypted,
                    passphrase = "correct-horse-battery".toCharArray()
                )
                fail("Expected InvalidBackupArchiveException")
            } catch (_: InvalidBackupArchiveException) {
                assertFalse(badDecrypted.exists())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun uiControllerGuardsDoublePickerLaunchAndPreservesExportOptions() {
        val ctx = RuntimeEnvironment.getApplication()
        // LOCKED_VAULT is opt-in by default; first All toggle selects every category (and enforces encryption),
        // second All toggle clears selection.
        assertFalse(BackupCategory.LOCKED_VAULT in BackupRestoreUiController.uiState.value.selectedExportCategories)
        BackupRestoreUiController.toggleSelectAllExportCategories()
        assertEquals(BackupCategory.entries.toSet(), BackupRestoreUiController.uiState.value.selectedExportCategories)
        assertTrue(BackupRestoreUiController.uiState.value.encryptBackup)
        // Encryption cannot be disabled while LOCKED_VAULT is selected.
        BackupRestoreUiController.setEncryptBackup(false)
        assertTrue(BackupRestoreUiController.uiState.value.encryptBackup)

        BackupRestoreUiController.toggleSelectAllExportCategories()
        assertTrue(BackupRestoreUiController.uiState.value.selectedExportCategories.isEmpty())
        BackupRestoreUiController.setEncryptBackup(false)
        assertFalse(BackupRestoreUiController.prepareExportPicker("", ""))

        BackupRestoreUiController.toggleExportCategory(BackupCategory.COLLECTIONS)
        BackupRestoreUiController.setEncryptBackup(true)

        // Short or mismatched passphrase must be rejected
        assertFalse(BackupRestoreUiController.prepareExportPicker("abc", "abc"))
        assertFalse(BackupRestoreUiController.prepareExportPicker("abcd", "abce"))

        // Valid encrypted export captures snapshot and blocks concurrent second launch
        assertTrue(BackupRestoreUiController.prepareExportPicker("secret-pass", "secret-pass"))
        assertTrue(BackupRestoreUiController.uiState.value.isLaunchingPicker)
        assertEquals(
            setOf(BackupCategory.COLLECTIONS),
            BackupRestoreUiController.uiState.value.pendingExportRequest?.categories
        )
        assertEquals(
            "secret-pass",
            BackupRestoreUiController.uiState.value.pendingExportRequest?.passphrase
        )
        assertFalse(BackupRestoreUiController.prepareExportPicker("secret-pass", "secret-pass"))
        assertFalse(BackupRestoreUiController.prepareImportPicker())

        // Cancelling the SAF picker clears launching flag and pending request
        BackupRestoreUiController.onExportPickerResult(ctx, uri = null, media = emptyList())
        assertFalse(BackupRestoreUiController.uiState.value.isLaunchingPicker)
        assertNull(BackupRestoreUiController.uiState.value.pendingExportRequest)

        // Picker launch failure surfaces error and clears lock
        assertTrue(BackupRestoreUiController.prepareImportPicker())
        BackupRestoreUiController.onPickerLaunchFailed("No file manager")
        assertFalse(BackupRestoreUiController.uiState.value.isLaunchingPicker)
        assertEquals("No file manager", BackupRestoreUiController.uiState.value.errorMessage)
    }

    @Test
    fun uiControllerFormatsCollectionsOnlyRestoreMessageCleanly() {
        val collectionsOnly = BackupRestoreResult(
            restoredCategories = setOf(BackupCategory.COLLECTIONS),
            restoredDatabaseCount = 0,
            collectionsRestored = true,
            exactMatches = 12,
            remappedMatches = 3,
            unmatchedCount = 1
        )
        assertEquals(
            "Restored albums & curation · 12 matched · 3 remapped · 1 unmatched",
            BackupRestoreUiController.formatRestoreSuccessMessage(collectionsOnly)
        )

        val dbsAndCollections = BackupRestoreResult(
            restoredCategories = setOf(BackupCategory.COLLECTIONS, BackupCategory.FACES),
            restoredDatabaseCount = 1,
            collectionsRestored = true,
            exactMatches = 5,
            remappedMatches = 0,
            unmatchedCount = 0
        )
        assertEquals(
            "Restored 1 database & curation · 5 matched",
            BackupRestoreUiController.formatRestoreSuccessMessage(dbsAndCollections)
        )
    }

    @Test
    fun backupRestoreEventsIncrementsVersionForAllCallSites() {
        val before = BackupRestoreEvents.restoreVersion.value
        BackupRestoreEvents.notifyRestoreCompleted(setOf(BackupCategory.FACES, BackupCategory.SEMANTIC))
        assertEquals(before + 1L, BackupRestoreEvents.restoreVersion.value)
    }

    @Test
    fun uriRemapperHandlesAllFourTiersAndFaceIdRewriting() {
        val archived = linkedMapOf(
            // Tier 1: exact URI & name still present
            "content://media/external/images/media/10" to MediaFingerprint(
                uri = "content://media/external/images/media/10",
                name = "IMG_001.jpg",
                relativePath = "DCIM/Camera",
                sizeBytes = 1000L,
                dateTakenMillis = 1_700_000_000_000L
            ),
            // Tier 2: new phone changed MediaStore ID, same path + name + size
            "content://media/external/images/media/20" to MediaFingerprint(
                uri = "content://media/external/images/media/20",
                name = "IMG_002.jpg",
                relativePath = "DCIM/Camera/",
                sizeBytes = 2500L,
                dateTakenMillis = 1_700_000_010_000L
            ),
            // Tier 3: moved folder, matched by name + size + dateTaken within tolerance
            "content://media/external/images/media/30" to MediaFingerprint(
                uri = "content://media/external/images/media/30",
                name = "RECEIPT.png",
                relativePath = "Pictures/Screenshots",
                sizeBytes = 4200L,
                dateTakenMillis = 1_700_000_050_000L
            ),
            // Tier 4: unique name + size with missing dateTaken
            "content://media/external/images/media/40" to MediaFingerprint(
                uri = "content://media/external/images/media/40",
                name = "SCAN_NOTES.jpg",
                relativePath = "Documents",
                sizeBytes = 9999L,
                dateTakenMillis = 0L
            ),
            // Unmatched: photo not copied to new phone yet
            "content://media/external/images/media/50" to MediaFingerprint(
                uri = "content://media/external/images/media/50",
                name = "MISSING.jpg",
                relativePath = "DCIM/Camera",
                sizeBytes = 7777L,
                dateTakenMillis = 1_700_000_090_000L
            )
        )

        val currentDevice = listOf(
            fakeMedia(10L, "content://media/external/images/media/10", "IMG_001.jpg", "DCIM/Camera", 1000L, 1_700_000_000_000L),
            fakeMedia(902L, "content://media/external/images/media/902", "IMG_002.jpg", "dcim/camera", 2500L, 1_700_000_010_000L),
            fakeMedia(903L, "content://media/external/images/media/903", "RECEIPT.png", "Pictures/Archive", 4200L, 1_700_000_050_500L),
            fakeMedia(904L, "content://media/external/images/media/904", "SCAN_NOTES.jpg", "Download/Scans", 9999L, 1_700_000_080_000L)
        )

        val remap = BackupUriRemapper.buildRemap(archived, currentDevice)
        assertEquals(1, remap.exactCount)
        assertEquals(3, remap.remappedCount)
        assertEquals(1, remap.unmatchedCount)
        assertEquals("content://media/external/images/media/902", remap.uriMap["content://media/external/images/media/20"])
        assertEquals("content://media/external/images/media/903", remap.uriMap["content://media/external/images/media/30"])
        assertEquals("content://media/external/images/media/904", remap.uriMap["content://media/external/images/media/40"])
        assertNull(remap.uriMap["content://media/external/images/media/10"])
        assertNull(remap.uriMap["content://media/external/images/media/50"])

        val rewrittenFaceId = BackupUriRemapper.rewriteFaceId(
            "buffalo_l#content://media/external/images/media/20#1",
            remap.uriMap
        )
        assertEquals("buffalo_l#content://media/external/images/media/902#1", rewrittenFaceId)
        assertEquals(
            "buffalo_l#content://media/external/images/media/10#0",
            BackupUriRemapper.rewriteFaceId("buffalo_l#content://media/external/images/media/10#0", remap.uriMap)
        )
    }

    @Test
    fun collectionsCodecAndRemapRoundTrip() {
        val original = BackupCollectionsSnapshot(
            favourites = setOf("uri://old/1", "uri://old/2"),
            archive = setOf("uri://old/3"),
            customAlbums = listOf(
                CustomAlbum(
                    id = "alb-1",
                    name = "Trips",
                    parentPath = "2026",
                    mediaUris = setOf("uri://old/1", "uri://old/3")
                )
            ),
            customTagsMap = mapOf("uri://old/1" to setOf("sunset", "beach")),
            customPeopleMap = mapOf("uri://old/2" to setOf("Jui")),
            recentSearches = listOf("receipts", "person:Jui")
        )

        val encoded = BackupJsonCodec.encodeCollections(original)
        val decoded = BackupJsonCodec.decodeCollections(encoded)
        assertEquals(original, decoded)

        val remapped = BackupJsonCodec.remapCollections(
            decoded,
            mapOf("uri://old/1" to "uri://new/101", "uri://old/2" to "uri://new/102")
        )
        assertEquals(setOf("uri://new/101", "uri://new/102"), remapped.favourites)
        assertEquals(setOf("uri://old/3"), remapped.archive)
        assertEquals(setOf("uri://new/101", "uri://old/3"), remapped.customAlbums.first().mediaUris)
        assertEquals(setOf("sunset", "beach"), remapped.customTagsMap["uri://new/101"])
        assertEquals(setOf("Jui"), remapped.customPeopleMap["uri://new/102"])
    }

    @Test
    fun aiMetadataRewriteRebuildsFtsAndMergePreservesLiveAnalyses() {
        val ctx = RuntimeEnvironment.getApplication()
        val tempDir = Files.createTempDirectory("emrebak_ai_fts_test_").toFile()
        try {
            val store = com.amresalehin.emregallery.intelligence.ask.AiMetadataStore(ctx)
            try {
                store.clearAll()
                store.saveAnalysis(
                    com.amresalehin.emregallery.intelligence.ask.AiMediaAnalysis(
                        mediaUri = "content://media/external/images/media/old_1",
                        title = "Golden Sunset",
                        description = "Sunset over calm ocean waves",
                        tags = listOf("Sunset", "Beach"),
                        suggestedCollection = "Travel",
                        suggestedCollections = listOf("Travel"),
                        modelUsed = "test-model",
                        analyzedAtMillis = 2000L
                    )
                )
                store.markFailed("content://media/external/images/media/old_2", "test-model", "Timeout")
            } finally {
                store.close()
            }

            val liveDbPath = ctx.getDatabasePath("emre_ai_metadata.db")
            val stagedDb = File(tempDir, "staged_ai.db")
            liveDbPath.copyTo(stagedDb, overwrite = true)

            // Remap URI and ensure ai_search_fts is rebuilt with valid columns & completed-only rows
            BackupDatabaseRewriter.rewriteStagedDatabase(
                dbFile = stagedDb,
                dbName = "emre_ai_metadata.db",
                uriMap = mapOf("content://media/external/images/media/old_1" to "content://media/external/images/media/new_1")
            )

            android.database.sqlite.SQLiteDatabase.openDatabase(
                stagedDb.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery(
                    "SELECT media_uri, tags, collections, search_grams FROM ai_search_fts WHERE ai_search_fts MATCH 'sunset*'",
                    null
                ).use { cursor ->
                    assertTrue("Remapped AI row must be searchable in ai_search_fts", cursor.moveToFirst())
                    assertEquals("content://media/external/images/media/new_1", cursor.getString(0))
                    assertTrue(cursor.getString(1).contains("Sunset"))
                    assertTrue(cursor.getString(2).contains("Travel"))
                    assertTrue(cursor.getString(3).contains("sun"))
                    assertFalse("Failed row must not appear in ai_search_fts", cursor.moveToNext())
                }
            }

            // Merge staged backup into live DB: should retain both live old_1 and remapped new_1
            val mergedDb = File(tempDir, "merged_ai.db")
            BackupDatabaseRewriter.mergeAiMetadataDatabase(liveDbPath, stagedDb, mergedDb)
            android.database.sqlite.SQLiteDatabase.openDatabase(
                mergedDb.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery(
                    "SELECT COUNT(*) FROM ai_media_analysis WHERE status = 'completed'",
                    null
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(2, cursor.getInt(0))
                }
                db.rawQuery("SELECT COUNT(*) FROM ai_search_fts", null).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(2, cursor.getInt(0))
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun correctionHistoryJsonRemappingHandlesEscapedSlashesPrefixesAndChains() {
        val rawJson = org.json.JSONObject().apply {
            put("mediaUri", "content://media/external/images/media/1")
            put("otherUri", "content://media/external/images/media/10")
            put(
                "previousFaces",
                org.json.JSONArray().apply {
                    put(
                        org.json.JSONObject().apply {
                            put("mediaUri", "content://media/external/images/media/2")
                            put("faceId", "buffalo_l#content://media/external/images/media/1#0")
                        }
                    )
                }
            )
        }.toString()

        val uriMap = linkedMapOf(
            "content://media/external/images/media/1" to "content://media/external/images/media/2",
            "content://media/external/images/media/2" to "content://media/external/images/media/3"
        )

        val rewritten = BackupDatabaseRewriter.rewriteCorrectionPayloadJson(rawJson, uriMap)
        assertNotNull(rewritten)
        val parsed = org.json.JSONObject(rewritten!!)
        assertEquals("content://media/external/images/media/2", parsed.getString("mediaUri"))
        assertEquals("content://media/external/images/media/10", parsed.getString("otherUri"))
        val faceObj = parsed.getJSONArray("previousFaces").getJSONObject(0)
        assertEquals("content://media/external/images/media/3", faceObj.getString("mediaUri"))
        assertEquals("buffalo_l#content://media/external/images/media/2#0", faceObj.getString("faceId"))
    }

    @Test
    fun mediaKnowledgeRewriteAndMergeRebuildsFts4AndRemapsFailedTable() {
        val tempDir = Files.createTempDirectory("emrebak_kb_fts_test_").toFile()
        try {
            fun createKbDb(file: File, uri: String, title: String, chunk: String, failedUri: String) {
                android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                    db.execSQL(
                        """
                        CREATE TABLE media_knowledge_docs (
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
                    db.execSQL(
                        """
                        CREATE TABLE media_knowledge_chunks (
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
                    db.execSQL(
                        """
                        CREATE TABLE media_knowledge_failed (
                            media_uri TEXT NOT NULL,
                            model_id TEXT NOT NULL,
                            content_hash TEXT NOT NULL DEFAULT '',
                            error_reason TEXT NOT NULL DEFAULT '',
                            failed_at_millis INTEGER NOT NULL DEFAULT 0,
                            PRIMARY KEY (media_uri, model_id)
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE VIRTUAL TABLE media_knowledge_fts USING fts4(
                            media_uri, model_id, chunk_index, doc_title, chunk_text
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        "INSERT INTO media_knowledge_docs VALUES (?, 'h1', ?, 'm1', 1000, '', ?)",
                        arrayOf<Any>(uri, chunk, title)
                    )
                    db.execSQL(
                        "INSERT INTO media_knowledge_chunks VALUES (?, 0, ?, 2, X'00000000', 'm1', 'search_doc')",
                        arrayOf<Any>(uri, chunk)
                    )
                    db.execSQL(
                        "INSERT INTO media_knowledge_failed VALUES (?, 'm1', 'hf', 'oom', 1000)",
                        arrayOf<Any>(failedUri)
                    )
                    db.execSQL(
                        "INSERT INTO media_knowledge_fts VALUES (?, 'm1', 0, ?, ?)",
                        arrayOf<Any>(uri, title, chunk)
                    )
                }
            }

            val staged = File(tempDir, "staged_kb.db")
            val live = File(tempDir, "live_kb.db")
            val merged = File(tempDir, "merged_kb.db")

            createKbDb(staged, "uri://old/1", "Receipt", "Coffee shop receipt total", "uri://old/fail")
            createKbDb(live, "uri://live/1", "Passport", "Travel passport scan", "uri://live/fail")

            BackupDatabaseRewriter.rewriteStagedDatabase(
                dbFile = staged,
                dbName = "emre_media_knowledge.db",
                uriMap = mapOf(
                    "uri://old/1" to "uri://new/1",
                    "uri://old/fail" to "uri://new/fail"
                )
            )

            android.database.sqlite.SQLiteDatabase.openDatabase(
                staged.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery("SELECT media_uri FROM media_knowledge_fts WHERE media_knowledge_fts MATCH 'coffee'", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("uri://new/1", c.getString(0))
                }
                db.rawQuery("SELECT media_uri FROM media_knowledge_failed", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("uri://new/fail", c.getString(0))
                }
            }

            BackupDatabaseRewriter.mergeGenericDatabase(live, staged, merged, "emre_media_knowledge.db")
            android.database.sqlite.SQLiteDatabase.openDatabase(
                merged.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery("SELECT COUNT(*) FROM media_knowledge_fts", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(2, c.getInt(0))
                }
                db.rawQuery("SELECT media_uri FROM media_knowledge_fts WHERE media_knowledge_fts MATCH 'coffee'", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("uri://new/1", c.getString(0))
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun knowledgeGraphAndMediaNotesAreIncludedAndRemappedCleanly() {
        assertTrue("emre_media_notes.db" in BackupCategory.COLLECTIONS.dbFileNames)
        assertTrue("emre_media_colors.db" in BackupCategory.AI_METADATA.dbFileNames)
        assertTrue("eye_file_explorer.db" in BackupCategory.TRANSCRIPTS_AND_TIMELINE.dbFileNames)
        assertTrue("emre_knowledge_graph.db" in BackupCategory.SEMANTIC.dbFileNames)
        assertTrue("emre_vault_workspaces.db" in BackupCategory.SEMANTIC.dbFileNames)
        assertTrue(BackupCategory.LOCKED_VAULT.requiresEncryption)
        assertFalse(BackupCategory.LOCKED_VAULT.defaultSelected)

        val tempDir = Files.createTempDirectory("emrebak_kg_test_").toFile()
        try {
            val kgDb = File(tempDir, "emre_knowledge_graph.db")
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(kgDb, null).use { db ->
                db.execSQL(
                    "CREATE TABLE kg_entities (id TEXT PRIMARY KEY, kind TEXT NOT NULL, label TEXT NOT NULL, normalized_key TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', source_uri TEXT NOT NULL DEFAULT '', timestamp_millis INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE kg_relations (source_id TEXT NOT NULL, target_id TEXT NOT NULL, relation_type TEXT NOT NULL, weight REAL NOT NULL DEFAULT 1.0, description TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL, PRIMARY KEY (source_id, target_id, relation_type))"
                )
                db.execSQL(
                    "CREATE TABLE kg_pinned_positions (entity_id TEXT NOT NULL, layout_key TEXT NOT NULL, x REAL NOT NULL, y REAL NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY (entity_id, layout_key))"
                )
                db.execSQL(
                    "CREATE TABLE kg_suggested_links (source_id TEXT NOT NULL, target_id TEXT NOT NULL, relation_type TEXT NOT NULL, confidence REAL NOT NULL DEFAULT 0.8, reason TEXT NOT NULL DEFAULT '', method TEXT NOT NULL DEFAULT 'embedding_bridge', created_at INTEGER NOT NULL, PRIMARY KEY (source_id, target_id))"
                )
                db.execSQL(
                    "CREATE TABLE kg_dismissed_links (pair_key TEXT PRIMARY KEY, dismissed_at INTEGER NOT NULL)"
                )
                db.execSQL("INSERT INTO kg_entities VALUES ('uri://old/b', 'photo', 'B', 'uri://old/b', '', 'uri://old/b', 0, 1)")
                db.execSQL("INSERT INTO kg_relations VALUES ('uri://old/b', 'date://2026-01-01', 'taken_on', 1.0, '', 1)")
                db.execSQL("INSERT INTO kg_pinned_positions VALUES ('uri://old/b', '2d', 1.0, 2.0, 1)")
                db.execSQL("INSERT INTO kg_suggested_links VALUES ('uri://old/b', 'note://a.md', 'relates_to', 0.9, '', 'bridge', 1)")
                db.execSQL("INSERT INTO kg_dismissed_links VALUES ('note://a.md|uri://old/b', 1)")
            }

            BackupDatabaseRewriter.rewriteStagedDatabase(
                dbFile = kgDb,
                dbName = "emre_knowledge_graph.db",
                uriMap = mapOf("uri://old/b" to "aaa://new/1")
            )

            android.database.sqlite.SQLiteDatabase.openDatabase(
                kgDb.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery("SELECT id, source_uri FROM kg_entities", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("aaa://new/1", c.getString(0))
                    assertEquals("aaa://new/1", c.getString(1))
                }
                db.rawQuery("SELECT pair_key FROM kg_dismissed_links", null).use { c ->
                    assertTrue(c.moveToFirst())
                    // Re-canonicalized lexicographically: aaa://new/1 < note://a.md
                    assertEquals("aaa://new/1|note://a.md", c.getString(0))
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun metadataUndoAndVaultTurnsMergeWithoutAutoincrementCollisions() {
        val tempDir = Files.createTempDirectory("emrebak_autoinc_test_").toFile()
        try {
            val liveUndo = File(tempDir, "live_undo.db")
            val backupUndo = File(tempDir, "backup_undo.db")
            val mergedUndo = File(tempDir, "merged_undo.db")

            fun createUndoDb(file: File, batchId: String, uri: String) {
                android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                    db.execSQL(
                        """
                        CREATE TABLE metadata_undo_journal (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            batch_id TEXT NOT NULL,
                            batch_summary TEXT NOT NULL,
                            created_at_ms INTEGER NOT NULL,
                            media_uri TEXT NOT NULL,
                            media_name TEXT NOT NULL DEFAULT '',
                            snapshot_json TEXT NOT NULL,
                            reverted INTEGER NOT NULL DEFAULT 0
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        "INSERT INTO metadata_undo_journal (batch_id, batch_summary, created_at_ms, media_uri, media_name, snapshot_json, reverted) VALUES (?, 'Edit', 1000, ?, 'a.jpg', '{}', 0)",
                        arrayOf<Any>(batchId, uri)
                    )
                }
            }

            createUndoDb(liveUndo, "batch-live", "uri://1")
            createUndoDb(backupUndo, "batch-backup", "uri://2")

            BackupDatabaseRewriter.mergeGenericDatabase(liveUndo, backupUndo, mergedUndo, "emre_metadata_undo.db")
            android.database.sqlite.SQLiteDatabase.openDatabase(
                mergedUndo.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery("SELECT COUNT(*) FROM metadata_undo_journal", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(2, c.getInt(0))
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun cryptoEncryptAndDecryptReportMonotonicByteProgress() {
        val tempDir = Files.createTempDirectory("emrebak_crypto_prog_").toFile()
        try {
            val payload = ByteArray(600 * 1024) { (it % 251).toByte() }
            val plain = File(tempDir, "plain.zip").apply { writeBytes(payload) }
            val encrypted = File(tempDir, "out.emrebak")
            val decrypted = File(tempDir, "dec.zip")

            val encEvents = ArrayList<Pair<Long, Long>>()
            FileOutputStream(encrypted).use { out ->
                IntelligenceBackupCrypto.encryptFileToStream(
                    plainZipFile = plain,
                    outputStream = out,
                    passphrase = "progress-passphrase".toCharArray(),
                    iterations = 15_000,
                    onBytesProcessed = { done, total -> encEvents.add(done to total) }
                )
            }
            assertTrue("Expected multiple encryption progress callbacks", encEvents.size >= 3)
            for (i in 1 until encEvents.size) {
                assertTrue(encEvents[i].first >= encEvents[i - 1].first)
            }
            assertEquals(encEvents.last().second, encEvents.last().first)

            val decEvents = ArrayList<Pair<Long, Long>>()
            IntelligenceBackupCrypto.decryptFileToFile(
                encryptedFile = encrypted,
                destPlainZipFile = decrypted,
                passphrase = "progress-passphrase".toCharArray(),
                onBytesProcessed = { done, total -> decEvents.add(done to total) }
            )
            assertTrue("Expected multiple decryption progress callbacks", decEvents.size >= 3)
            for (i in 1 until decEvents.size) {
                assertTrue(decEvents[i].first >= decEvents[i - 1].first)
            }
            assertEquals(decEvents.last().second, decEvents.last().first)
            assertArrayEquals(payload, decrypted.readBytes())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun mergeGenericDatabaseHandlesMissingTablesInPartialSchemas() {
        val tempDir = Files.createTempDirectory("emrebak_partial_merge_").toFile()
        try {
            // 1. Live emre_media_knowledge.db without media_knowledge_docs table
            val liveKb = File(tempDir, "live_kb.db")
            val backupKb = File(tempDir, "backup_kb.db")
            val mergedKb = File(tempDir, "merged_kb.db")

            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(liveKb, null).use { db ->
                db.execSQL("CREATE TABLE media_knowledge_failed (media_uri TEXT PRIMARY KEY, failed_at_ms INTEGER NOT NULL DEFAULT 0)")
                db.execSQL("INSERT INTO media_knowledge_failed VALUES ('uri://live/fail', 1)")
            }
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(backupKb, null).use { db ->
                db.execSQL("CREATE TABLE media_knowledge_failed (media_uri TEXT PRIMARY KEY, failed_at_ms INTEGER NOT NULL DEFAULT 0)")
                db.execSQL("CREATE TABLE media_knowledge_docs (media_uri TEXT PRIMARY KEY, doc_title TEXT DEFAULT '', doc_type TEXT DEFAULT '')")
                db.execSQL("CREATE TABLE media_knowledge_chunks (chunk_id TEXT PRIMARY KEY, media_uri TEXT NOT NULL, heading TEXT DEFAULT '', body TEXT DEFAULT '')")
                db.execSQL("INSERT INTO media_knowledge_docs VALUES ('uri://bk/1', 'Doc 1', 'note')")
                db.execSQL("INSERT INTO media_knowledge_chunks VALUES ('c1', 'uri://bk/1', 'Intro', 'hello world')")
            }

            BackupDatabaseRewriter.mergeGenericDatabase(liveKb, backupKb, mergedKb, "emre_media_knowledge.db")
            assertTrue(mergedKb.isFile)

            // 2. Live emre_vault_workspaces.db without vault_chat_threads table
            val liveVw = File(tempDir, "live_vw.db")
            val backupVw = File(tempDir, "backup_vw.db")
            val mergedVw = File(tempDir, "merged_vw.db")

            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(liveVw, null).use { db ->
                db.execSQL("CREATE TABLE vault_workspaces (id TEXT PRIMARY KEY, name TEXT NOT NULL)")
                db.execSQL("INSERT INTO vault_workspaces VALUES ('w1', 'Live Workspace')")
            }
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(backupVw, null).use { db ->
                db.execSQL("CREATE TABLE vault_workspaces (id TEXT PRIMARY KEY, name TEXT NOT NULL)")
                db.execSQL("CREATE TABLE vault_chat_threads (id TEXT PRIMARY KEY, workspace_id TEXT NOT NULL, title TEXT NOT NULL)")
                db.execSQL("CREATE TABLE vault_chat_turns (id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id TEXT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL)")
                db.execSQL("INSERT INTO vault_workspaces VALUES ('w2', 'Backup Workspace')")
                db.execSQL("INSERT INTO vault_chat_threads VALUES ('t1', 'w2', 'Thread 1')")
                db.execSQL("INSERT INTO vault_chat_turns (thread_id, role, content) VALUES ('t1', 'user', 'hi')")
            }

            BackupDatabaseRewriter.mergeGenericDatabase(liveVw, backupVw, mergedVw, "emre_vault_workspaces.db")
            android.database.sqlite.SQLiteDatabase.openDatabase(
                mergedVw.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery("SELECT COUNT(*) FROM vault_workspaces", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(2, c.getInt(0))
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun rebuildMediaKnowledgeFtsSupportsLegacySchemaWithoutDocTitle() {
        val tempDir = Files.createTempDirectory("emrebak_legacy_kb_").toFile()
        try {
            val kbDb = File(tempDir, "emre_media_knowledge.db")
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(kbDb, null).use { db ->
                // Legacy v3/v4 schema without doc_title column on media_knowledge_docs
                db.execSQL(
                    "CREATE TABLE media_knowledge_docs (media_uri TEXT NOT NULL, model_id TEXT NOT NULL, PRIMARY KEY (media_uri, model_id))"
                )
                db.execSQL(
                    "CREATE TABLE media_knowledge_chunks (media_uri TEXT NOT NULL, model_id TEXT NOT NULL, chunk_index INTEGER NOT NULL, field_type TEXT NOT NULL, chunk_text TEXT NOT NULL, PRIMARY KEY (media_uri, model_id, chunk_index, field_type))"
                )
                db.execSQL(
                    "CREATE VIRTUAL TABLE media_knowledge_fts USING fts4(media_uri, model_id, chunk_index, doc_title, chunk_text)"
                )
                db.execSQL("INSERT INTO media_knowledge_docs VALUES ('uri://old/1', 'm1')")
                db.execSQL("INSERT INTO media_knowledge_chunks VALUES ('uri://old/1', 'm1', 0, 'search_doc', 'cardiac output formula')")
            }

            BackupDatabaseRewriter.rewriteStagedDatabase(
                dbFile = kbDb,
                dbName = "emre_media_knowledge.db",
                uriMap = mapOf("uri://old/1" to "uri://new/1")
            )

            android.database.sqlite.SQLiteDatabase.openDatabase(
                kbDb.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery(
                    "SELECT media_uri, doc_title FROM media_knowledge_fts WHERE media_knowledge_fts MATCH 'cardiac'",
                    null
                ).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("uri://new/1", c.getString(0))
                    assertEquals("", c.getString(1))
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun fakeMedia(
        id: Long,
        uri: String,
        name: String,
        relativePath: String,
        sizeBytes: Long,
        dateTakenMillis: Long
    ) = MediaItem(
        id = id,
        uri = uri,
        name = name,
        mimeType = "image/jpeg",
        dateAddedSeconds = 0L,
        dateTakenMillis = dateTakenMillis,
        sizeBytes = sizeBytes,
        width = 1000,
        height = 1000,
        relativePath = relativePath,
        isVideo = false
    )
}

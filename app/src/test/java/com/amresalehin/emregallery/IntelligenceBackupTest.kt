package com.amresalehin.emregallery

import com.amresalehin.emregallery.backup.*
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.MediaItem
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
        BackupRestoreUiController.toggleSelectAllExportCategories()
        assertTrue(BackupRestoreUiController.uiState.value.selectedExportCategories.isEmpty())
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
            val store = com.amresalehin.emregallery.ai.AiMetadataStore(ctx)
            try {
                store.clearAll()
                store.saveAnalysis(
                    com.amresalehin.emregallery.ai.AiMediaAnalysis(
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

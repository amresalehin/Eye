package com.amresalehin.emre.files.telegram

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TelegramDriveUnitTest {

    @Test
    fun manifestCodec_roundTripsAndMergesTombstones() {
        val vfKeep = VirtualFolder(id = "vf_1", name = "Docs", parentId = "0", createdAt = 100L, isSecure = false)
        val vfDeleted = VirtualFolder(id = "vf_2", name = "Old", parentId = "0", createdAt = 50L, isSecure = true)
        val split = SplitFileMaster(
            groupId = "abcd1234",
            originalName = "archive.tar",
            totalSize = 3_000_000_000L,
            mimeType = "application/x-tar",
            totalParts = 2,
            virtualFolderId = "vf_1",
            isEncrypted = true,
            partMessageIds = listOf(10L, 11L),
            metadataMessageId = 12L
        )
        val base = TelegramDriveManifest(
            version = 1,
            updatedAt = 200L,
            virtualFolders = mapOf("vf_1" to vfKeep, "vf_2" to vfDeleted),
            fileMappings = mapOf("100" to "vf_1"),
            secureFolderChatIds = setOf(-10012345L),
            splitFileMasters = mapOf("abcd1234" to split),
            folderMetadataIds = mapOf("vf_1" to 77L),
            fileMetadataIds = mapOf("100" to 88L),
            deletedFolderIds = emptyMap()
        )

        val encoded = TelegramManifestCodec.encodeManifest(base)
        val decoded = TelegramManifestCodec.decodeManifest(encoded)
        assertEquals(base, decoded)

        val remoteDelete = TelegramDriveManifest(
            updatedAt = 300L,
            deletedFolderIds = mapOf("vf_2" to 250L)
        )
        val merged = TelegramManifestCodec.mergeManifests(decoded, remoteDelete)
        assertTrue(merged.virtualFolders.containsKey("vf_1"))
        assertFalse(merged.virtualFolders.containsKey("vf_2"))
        assertEquals(300L, merged.updatedAt)
    }

    @Test
    fun fileEncryptor_encryptsDecryptsAndRejectsWrongPassword() = runBlocking {
        val dir = Files.createTempDirectory("tg_crypto_test").toFile()
        try {
            val plain = File(dir, "sample.bin")
            val payload = ByteArray(128 * 1024) { (it * 31 % 251).toByte() }
            plain.writeBytes(payload)

            val encrypted = File(dir, "sample.enc")
            val decrypted = File(dir, "sample.dec")

            TelegramFileEncryptor.encryptFile(plain, encrypted, "correct-horse-battery")
            // Wire format: 16B salt + 12B IV + ciphertext + 16B GCM tag
            assertEquals(payload.size + 16 + 12 + 16, encrypted.length().toInt())

            TelegramFileEncryptor.decryptFile(encrypted, decrypted, "correct-horse-battery")
            assertArrayEquals(payload, decrypted.readBytes())

            val badOut = File(dir, "bad.dec")
            var threw = false
            try {
                TelegramFileEncryptor.decryptFile(encrypted, badOut, "wrong-password")
            } catch (_: Exception) {
                threw = true
            }
            assertTrue("Wrong password must fail GCM authentication", threw)
            assertFalse("Failed decrypt must delete partial output", badOut.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun masterPassword_hashesAndVerifiesConstantTime() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = TelegramSecureStore(context)
        val mp = TelegramMasterPassword(store)
        mp.clearPassword()
        assertFalse(mp.isPasswordSet())

        mp.setPassword("emre-vault-2026")
        assertTrue(mp.isPasswordSet())
        assertTrue(mp.verifyPassword("emre-vault-2026"))
        assertFalse(mp.verifyPassword("emre-vault-2025"))
        assertEquals("emre-vault-2026", mp.getStoredPasswordForBiometric())
    }

    @Test
    fun fileUtils_splitMergeAndCaptionParsersWorkLosslessly() = runBlocking {
        val dir = Files.createTempDirectory("tg_split_test").toFile()
        try {
            val source = File(dir, "big_video.mp4")
            val raw = ByteArray(250_000) { (it % 199).toByte() }
            source.writeBytes(raw)

            val partsDir = File(dir, "parts")
            val parts = TelegramDriveFileUtils.splitFile(partsDir, source, chunkSize = 80_000L)
            assertEquals(4, parts.size)
            assertEquals(80_000L, parts[0].length())
            assertEquals(10_000L, parts[3].length())

            val merged = File(dir, "merged_video.mp4")
            TelegramDriveFileUtils.mergeFiles(parts, merged)
            assertArrayEquals(raw, merged.readBytes())

            val splitMeta = TelegramDriveFileUtils.parseSplitMetadata(
                "[TD_SPLIT|ID:a1b2c3d4|PART:0/4|NAME:big_video.mp4][VF:vf_99]"
            )
            assertNotNull(splitMeta)
            assertEquals("a1b2c3d4", splitMeta?.groupId)
            assertEquals(0, splitMeta?.partIndex)
            assertEquals(4, splitMeta?.totalParts)
            assertEquals("big_video.mp4", splitMeta?.originalName)
            assertEquals("vf_99", TelegramDriveFileUtils.parseVirtualFolderTag("[TD_SPLIT|ID:x|PART:0/2|NAME:a][VF:vf_99]"))
            assertNull(TelegramDriveFileUtils.parseVirtualFolderTag("plain caption"))

            assertEquals("notes.pdf", TelegramDriveFileUtils.cleanEncryptedFileName("enc_173540000_notes.pdf"))
            assertEquals(
                "renamed.pdf [VF:vf_1][ENC]",
                TelegramDriveFileUtils.buildRenamedCaption("old.pdf [VF:vf_1][ENC]", "renamed.pdf")
            )
            assertEquals("0 B", TelegramDriveFileUtils.formatSize(0L))
            assertEquals("1.0 KB", TelegramDriveFileUtils.formatSize(1024L))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun database_preservesStarredAndTracksTransfersAndStats() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TelegramDriveDatabase(context, "test_telegram_drive_${System.nanoTime()}.db")
        try {
            val chatId = 999L
            val file1 = TelegramDriveEntity(
                id = 1L,
                name = "sunset.jpg",
                size = 2048L,
                mimeType = "image/jpeg",
                telegramFileId = 10,
                parentChatId = chatId,
                isFolder = false,
                remoteUniqueId = "uniq_1",
                createdAt = 1000L
            )
            val file2 = TelegramDriveEntity(
                id = 2L,
                name = "report.pdf",
                size = 4096L,
                mimeType = "application/pdf",
                telegramFileId = 11,
                parentChatId = chatId,
                isFolder = false,
                remoteUniqueId = "uniq_2",
                createdAt = 2000L
            )
            db.insertItems(listOf(file1, file2))
            db.updateStarred(1L, chatId, true)

            // Re-syncing must preserve starred flag
            db.insertItemsPreservingStarred(listOf(file1.copy(isStarred = false, size = 2048L)))
            val reloaded = db.getItemById(1L, chatId)
            assertTrue(reloaded?.isStarred == true)

            val searchResults = db.searchGlobalSync("report")
            assertEquals(1, searchResults.size)
            assertEquals("report.pdf", searchResults.first().name)

            val stats = db.getCloudFileTypeStatsSync().associateBy { it.category }
            assertEquals(2048L, stats["Photos"]?.totalSize)
            assertEquals(4096L, stats["Documents"]?.totalSize)

            db.insertTransfer(
                TelegramTransferInfo(
                    fileId = 10,
                    remoteUniqueId = "temp_1",
                    fileName = "sunset.jpg",
                    progress = 0.25f,
                    isDownload = false,
                    status = TelegramTransferStatus.UPLOADING,
                    totalSize = 2048L
                )
            )
            db.migrateTransferUniqueId("temp_1", "uniq_1", 10, "/tmp/sunset.jpg")
            assertNull(db.getTransferByUniqueId("temp_1"))
            val migrated = db.getTransferByUniqueId("uniq_1")
            assertNotNull(migrated)
            assertEquals("/tmp/sunset.jpg", migrated?.localPath)
        } finally {
            db.close()
        }
    }

    @Test
    fun assembleSplitParts_handlesPlainAndEncryptedChunksAndCleansTemp() = runBlocking {
        val dir = Files.createTempDirectory("tg_assemble_test").toFile()
        try {
            val source = File(dir, "movie_4gb_sim.bin")
            val payload = ByteArray(180_000) { ((it * 17 + 7) % 251).toByte() }
            source.writeBytes(payload)

            val partsDir = File(dir, "parts")
            val tempDir = File(dir, "temp")
            val plainParts = TelegramDriveFileUtils.splitFile(partsDir, source, chunkSize = 60_000L)
            assertEquals(3, plainParts.size)

            // 1. Plain assembly
            val plainOut = File(dir, "merged_plain.bin")
            var lastProgress = 0f
            TelegramDriveFileUtils.assembleSplitParts(
                partFiles = plainParts,
                targetFile = plainOut,
                tempDir = tempDir,
                isEncrypted = false
            ) { lastProgress = it }
            assertArrayEquals(payload, plainOut.readBytes())
            assertEquals(1f, lastProgress, 0.01f)

            // 2. Independently encrypted chunks (matches uploadFile -> uploadSinglePart behavior)
            val password = "vault-split-password"
            val encParts = plainParts.mapIndexed { idx, part ->
                val enc = File(dir, "part_$idx.enc")
                TelegramFileEncryptor.encryptFile(part, enc, password)
                enc
            }
            val decOut = File(dir, "merged_dec.bin")
            TelegramDriveFileUtils.assembleSplitParts(
                partFiles = encParts,
                targetFile = decOut,
                tempDir = tempDir,
                isEncrypted = true,
                password = password
            )
            assertArrayEquals(payload, decOut.readBytes())
            assertTrue("Temp decrypted parts must be cleaned up", tempDir.listFiles().orEmpty().isEmpty())

            // 3. Wrong password fails and deletes partial target
            val badOut = File(dir, "merged_bad.bin")
            var failed = false
            try {
                TelegramDriveFileUtils.assembleSplitParts(
                    partFiles = encParts,
                    targetFile = badOut,
                    tempDir = tempDir,
                    isEncrypted = true,
                    password = "wrong-password"
                )
            } catch (_: Exception) {
                failed = true
            }
            assertTrue(failed)
            assertFalse(badOut.exists())
            assertTrue(tempDir.listFiles().orEmpty().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun database_listsAllFoldersAndMovesFilesAcrossVirtualFolders() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TelegramDriveDatabase(context, "test_tg_folders_${System.nanoTime()}.db")
        try {
            val savedId = 100L
            db.insertItems(
                listOf(
                    TelegramDriveEntity(
                        id = -1001L,
                        name = "Work Channel",
                        size = 0L,
                        mimeType = "folder",
                        telegramFileId = 0,
                        parentChatId = savedId,
                        isFolder = true,
                        isVirtual = false,
                        isSecure = false
                    ),
                    TelegramDriveEntity(
                        id = -1002L,
                        name = "Archive Channel",
                        size = 0L,
                        mimeType = "folder",
                        telegramFileId = 0,
                        parentChatId = savedId,
                        isFolder = true,
                        isVirtual = false,
                        isSecure = true
                    ),
                    TelegramDriveEntity(
                        id = 5001L,
                        name = "Invoices",
                        size = 0L,
                        mimeType = "virtual_folder",
                        telegramFileId = 0,
                        parentChatId = savedId,
                        isFolder = true,
                        isVirtual = true,
                        virtualId = "vf_invoices",
                        virtualParentId = "0"
                    ),
                    TelegramDriveEntity(
                        id = 9001L,
                        name = "tax_2026.pdf",
                        size = 1024L,
                        mimeType = "application/pdf",
                        telegramFileId = 55,
                        parentChatId = savedId,
                        isFolder = false,
                        virtualParentId = "0"
                    )
                )
            )

            val folders = db.getAllFoldersSync()
            assertEquals(3, folders.size)
            assertEquals("Archive Channel", folders[0].name)
            assertEquals("Work Channel", folders[1].name)
            assertEquals("Invoices", folders[2].name)

            db.updateVirtualParent(9001L, "vf_invoices")
            val inRoot = db.getItemsSync(savedId, "0").filter { !it.isFolder }
            val inInvoices = db.getItemsSync(savedId, "vf_invoices")
            assertTrue(inRoot.isEmpty())
            assertEquals(1, inInvoices.size)
            assertEquals("tax_2026.pdf", inInvoices.first().name)
        } finally {
            db.close()
        }
    }
}

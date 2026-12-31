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
import java.net.HttpURLConnection
import java.net.URL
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

    @Test
    fun streamServer_servesHeadGetAndHttpByteRanges() {
        val dir = Files.createTempDirectory("tg_stream_test").toFile()
        val server = TelegramStreamServer(gateway = null)
        try {
            val payload = ByteArray(150_000) { ((it * 29 + 13) % 251).toByte() }
            val mediaFile = File(dir, "clip_4k.mp4").apply { writeBytes(payload) }

            val urlStr = server.registerLocalFile(mediaFile, "video/mp4", "clip_4k.mp4")
            assertTrue(urlStr.startsWith("http://127.0.0.1:"))

            // 1. HEAD request
            val headConn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 5000
                readTimeout = 5000
            }
            assertEquals(200, headConn.responseCode)
            assertEquals("bytes", headConn.getHeaderField("Accept-Ranges"))
            assertEquals(payload.size.toString(), headConn.getHeaderField("Content-Length"))
            assertEquals("video/mp4", headConn.getHeaderField("Content-Type"))
            headConn.disconnect()

            // 2. Partial Range GET (bytes=1000-2999)
            val rangeConn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Range", "bytes=1000-2999")
                connectTimeout = 5000
                readTimeout = 5000
            }
            assertEquals(206, rangeConn.responseCode)
            assertEquals("bytes 1000-2999/${payload.size}", rangeConn.getHeaderField("Content-Range"))
            val slice = rangeConn.inputStream.use { it.readBytes() }
            assertEquals(2000, slice.size)
            assertArrayEquals(payload.copyOfRange(1000, 3000), slice)
            rangeConn.disconnect()

            // 3. Suffix Range GET (bytes=-512)
            val suffixConn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Range", "bytes=-512")
                connectTimeout = 5000
                readTimeout = 5000
            }
            assertEquals(206, suffixConn.responseCode)
            val tail = suffixConn.inputStream.use { it.readBytes() }
            assertEquals(512, tail.size)
            assertArrayEquals(payload.copyOfRange(payload.size - 512, payload.size), tail)
            suffixConn.disconnect()

            // 4. Out-of-bounds Range -> 416
            val oobConn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Range", "bytes=999999-")
                connectTimeout = 5000
                readTimeout = 5000
            }
            assertEquals(416, oobConn.responseCode)
            oobConn.disconnect()
        } finally {
            server.stop()
            dir.deleteRecursively()
        }
    }

    @Test
    fun backupLedger_deduplicatesByQuickFileHashAcrossRenamesAndTimestampShifts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TelegramDriveDatabase(context, "test_tg_dedup_${System.nanoTime()}.db")
        val dir = Files.createTempDirectory("tg_dedup_test").toFile()
        try {
            val content = ByteArray(200_000) { ((it * 7 + 3) % 251).toByte() }
            val original = File(dir, "IMG_0001.jpg").apply { writeBytes(content) }
            val renamedCopy = File(dir, "IMG_0001_copy.jpg").apply {
                writeBytes(content)
                setLastModified(original.lastModified() + 60_000L)
            }
            val modifiedTail = File(dir, "IMG_0001_edited.jpg").apply {
                val mutated = content.copyOf()
                mutated[mutated.lastIndex] = (mutated[mutated.lastIndex].toInt() xor 0xFF).toByte()
                writeBytes(mutated)
            }

            val hashOriginal = TelegramDriveFileUtils.computeQuickFileHash(original)
            val hashRenamed = TelegramDriveFileUtils.computeQuickFileHash(renamedCopy)
            val hashModified = TelegramDriveFileUtils.computeQuickFileHash(modifiedTail)

            assertEquals(64, hashOriginal.length)
            assertEquals(hashOriginal, hashRenamed)
            assertFalse("Tail modification must produce a different hash", hashOriginal == hashModified)

            assertFalse(db.isFileBackedUpSync(hashOriginal))
            db.markFileBackedUp(hashOriginal, original.absolutePath, original.name, original.length(), -1001L)
            assertTrue(db.isFileBackedUpSync(hashOriginal))
            assertTrue(db.isFileBackedUpSync(hashRenamed))
            assertFalse(db.isFileBackedUpSync(hashModified))
            assertEquals(1, db.getBackedUpFileCountSync())

            db.clearBackupLedger()
            assertEquals(0, db.getBackedUpFileCountSync())
            assertFalse(db.isFileBackedUpSync(hashOriginal))
        } finally {
            db.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun transferRepository_pausesResumesAndRetriesFailedTransfers() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TelegramDriveDatabase(context, "test_tg_transfers_${System.nanoTime()}.db")
        val store = TelegramSecureStore(context)
        val fakeGateway = object : TelegramGateway {
            override val isAvailable: Boolean = true
            override val unavailableReason: String? = null
            override val updates = kotlinx.coroutines.flow.MutableSharedFlow<org.drinkless.tdlib.TdApi.Object>()
            override val fileUpdates = kotlinx.coroutines.flow.MutableSharedFlow<org.drinkless.tdlib.TdApi.UpdateFile>()
            override fun send(
                function: org.drinkless.tdlib.TdApi.Function<out org.drinkless.tdlib.TdApi.Object>,
                resultHandler: (org.drinkless.tdlib.TdApi.Object) -> Unit
            ) {}
        }
        val repo = TelegramTransferRepository(context, fakeGateway, store, db)
        try {
            // Seed a downloading transfer and pause -> resume it
            db.insertTransfer(
                TelegramTransferInfo(
                    fileId = 42,
                    remoteUniqueId = "dl_42",
                    fileName = "lecture.mp4",
                    progress = 0.4f,
                    isDownload = true,
                    status = TelegramTransferStatus.DOWNLOADING,
                    totalSize = 10_000L,
                    downloadedSize = 4_000L
                )
            )
            assertTrue(repo.pauseTransfer("dl_42"))
            val paused = db.getTransferByUniqueId("dl_42")
            assertEquals(TelegramTransferStatus.PAUSED, paused?.status)
            assertEquals(4_000L, paused?.downloadedSize)

            assertTrue(repo.resumeTransfer("dl_42"))
            val resumed = db.getTransferByUniqueId("dl_42")
            assertTrue(
                resumed?.status == TelegramTransferStatus.QUEUED ||
                    resumed?.status == TelegramTransferStatus.DOWNLOADING
            )

            // Seed a failed download and retryAllFailed()
            db.insertTransfer(
                TelegramTransferInfo(
                    fileId = 99,
                    remoteUniqueId = "dl_99",
                    fileName = "notes.pdf",
                    progress = 0.1f,
                    isDownload = true,
                    status = "${TelegramTransferStatus.FAILED}: Network timeout",
                    totalSize = 5_000L,
                    downloadedSize = 500L
                )
            )
            assertEquals(1, repo.retryAllFailed())
            val retried = db.getTransferByUniqueId("dl_99")
            assertTrue(
                retried?.status == TelegramTransferStatus.QUEUED ||
                    retried?.status == TelegramTransferStatus.DOWNLOADING
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun pruneDirectoryByLru_evictsExpiredAndOldestRespectingProtectedPaths() {
        val dir = Files.createTempDirectory("tg_lru_test").toFile()
        try {
            val now = 1_000_000_000L
            val expired = File(dir, "expired.bin").apply {
                writeBytes(ByteArray(100))
                setLastModified(now - 200_000L)
            }
            val oldest = File(dir, "oldest.bin").apply {
                writeBytes(ByteArray(300))
                setLastModified(now - 50_000L)
            }
            val protectedFile = File(dir, "protected.bin").apply {
                writeBytes(ByteArray(300))
                setLastModified(now - 40_000L)
            }
            val newest = File(dir, "newest.bin").apply {
                writeBytes(ByteArray(200))
                setLastModified(now - 10_000L)
            }

            val reclaimed = TelegramDriveFileUtils.pruneDirectoryByLru(
                dir = dir,
                maxBytes = 250L,
                maxAgeMs = 100_000L,
                protectedPaths = setOf(protectedFile.absolutePath),
                nowMs = now
            )

            assertFalse("Expired file should be deleted", expired.exists())
            assertFalse("Oldest unprotected file should be evicted for LRU budget", oldest.exists())
            assertTrue("Protected active file must never be evicted", protectedFile.exists())
            assertTrue("Newest file within cap should remain", newest.exists())
            assertEquals(400L, reclaimed)
        } finally {
            dir.deleteRecursively()
        }
    }


    @Test
    fun classifyFileCategory_coversAllTelefyTypes() {
        assertEquals(TelegramFileCategory.PHOTOS, TelegramDriveFileUtils.classifyFileCategory("IMG_001.JPG", "image/jpeg"))
        assertEquals(TelegramFileCategory.VIDEOS, TelegramDriveFileUtils.classifyFileCategory("clip.mp4", "video/mp4"))
        assertEquals(TelegramFileCategory.AUDIO, TelegramDriveFileUtils.classifyFileCategory("track.flac", "audio/flac"))
        assertEquals(TelegramFileCategory.DOCUMENTS, TelegramDriveFileUtils.classifyFileCategory("notes.pdf", "application/pdf"))
        assertEquals(TelegramFileCategory.APKS, TelegramDriveFileUtils.classifyFileCategory("app-release.apk", "application/vnd.android.package-archive"))
        assertEquals(TelegramFileCategory.ARCHIVES, TelegramDriveFileUtils.classifyFileCategory("backup.zip", "application/zip"))
        assertEquals(TelegramFileCategory.ARCHIVES, TelegramDriveFileUtils.classifyFileCategory("bundle.7z", "application/octet-stream"))
        assertEquals(TelegramFileCategory.OTHER, TelegramDriveFileUtils.classifyFileCategory("data.bin", "application/octet-stream"))
        assertTrue(TelegramDriveFileUtils.isZipArchive("bundle.zip", "application/zip"))
        assertFalse(TelegramDriveFileUtils.isZipArchive("notes.pdf", "application/pdf"))
    }

    @Test
    fun zipArchive_createListExtractAndBlocksZipSlip() {
        val dir = Files.createTempDirectory("tg_zip_test").toFile()
        try {
            val f1 = File(dir, "hello.txt").apply { writeText("hello world") }
            val subDir = File(dir, "nested").apply { mkdirs() }
            val f2 = File(subDir, "data.json").apply { writeText("ok=true") }
            val zipOut = File(dir, "bundle.zip")

            TelegramDriveFileUtils.createZipArchive(
                listOf(f1 to "hello.txt", f2 to "nested/data.json"),
                zipOut
            )
            assertTrue(zipOut.exists() && zipOut.length() > 0L)

            val entries = TelegramDriveFileUtils.listZipEntries(zipOut)
            assertEquals(2, entries.size)
            assertTrue(entries.any { it.name == "hello.txt" })
            assertTrue(entries.any { it.name == "nested/data.json" })

            val extractDir = File(dir, "extracted")
            val extracted = TelegramDriveFileUtils.extractZipArchive(zipOut, extractDir)
            assertEquals(2, extracted.size)
            assertEquals("hello world", File(extractDir, "hello.txt").readText())
            assertEquals("ok=true", File(extractDir, "nested/data.json").readText())

            // ZipSlip guard: craft a zip with "../escape.txt" and ensure it cannot write outside target dir
            val traversalZip = File(dir, "traversal.zip")
            java.util.zip.ZipOutputStream(traversalZip.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("../escape.txt"))
                zos.write("blocked".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("safe.txt"))
                zos.write("ok".toByteArray())
                zos.closeEntry()
            }
            val safeDir = File(dir, "safe_out")
            val safeExtracted = TelegramDriveFileUtils.extractZipArchive(traversalZip, safeDir)
            assertFalse("ZipSlip file must not be written outside destDir", File(dir, "escape.txt").exists())
            assertEquals(1, safeExtracted.size)
            assertEquals("ok", File(safeDir, "safe.txt").readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cloudDuplicates_groupsMatchingNameAndSize() {
        val a1 = TelegramDriveItem.File(id = 1L, parentChatId = 10L, name = "photo.jpg", size = 5000L, mimeType = "image/jpeg", telegramFileId = 101, createdAt = 100L)
        val a2 = TelegramDriveItem.File(id = 2L, parentChatId = 20L, name = "photo.jpg", size = 5000L, mimeType = "image/jpeg", telegramFileId = 102, createdAt = 200L)
        val unique = TelegramDriveItem.File(id = 3L, parentChatId = 10L, name = "unique.pdf", size = 9000L, mimeType = "application/pdf", telegramFileId = 103, createdAt = 300L)

        val groups = TelegramDriveFileUtils.findCloudDuplicates(listOf(a1, a2, unique))
        assertEquals(1, groups.size)
        assertEquals("photo.jpg", groups.first().displayName)
        assertEquals(2, groups.first().items.size)
        assertEquals(5000L, groups.first().reclaimableBytes)
    }

    @Test
    fun manifestCodec_roundTripsFolderColorsAndLinkedChats() {
        val vf = VirtualFolder(id = "vf_col", name = "Work", parentId = "0", createdAt = 100L, colorKey = "slate")
        val manifest = TelegramDriveManifest(
            version = 1,
            updatedAt = 500L,
            virtualFolders = mapOf("vf_col" to vf),
            chatFolderColors = mapOf(-100555L to "amber"),
            linkedChatIds = setOf(-100555L, -100777L)
        )
        val encoded = TelegramManifestCodec.encodeManifest(manifest)
        val decoded = TelegramManifestCodec.decodeManifest(encoded)
        assertEquals("slate", decoded.virtualFolders["vf_col"]?.colorKey)
        assertEquals("amber", decoded.chatFolderColors[-100555L])
        assertEquals(setOf(-100555L, -100777L), decoded.linkedChatIds)
    }

    @Test
    fun database_v3_folderStatsColorsAndPruneTransfers() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TelegramDriveDatabase(context, "test_v3_${System.nanoTime()}.db")
        try {
            val savedChatId = 1000L
            val parentFolder = TelegramDriveEntity(
                id = 10L,
                name = "Projects",
                size = 0L,
                mimeType = "folder",
                telegramFileId = 0,
                parentChatId = savedChatId,
                isFolder = true,
                isVirtual = true,
                virtualId = "vf_parent",
                virtualParentId = "0",
                colorKey = "slate"
            )
            val childFolder = TelegramDriveEntity(
                id = 11L,
                name = "2026",
                size = 0L,
                mimeType = "folder",
                telegramFileId = 0,
                parentChatId = savedChatId,
                isFolder = true,
                isVirtual = true,
                virtualId = "vf_child",
                virtualParentId = "vf_parent"
            )
            val f1 = TelegramDriveEntity(
                id = 101L,
                name = "spec.pdf",
                size = 1500L,
                mimeType = "application/pdf",
                telegramFileId = 1,
                parentChatId = savedChatId,
                isFolder = false,
                virtualParentId = "vf_parent"
            )
            val f2 = TelegramDriveEntity(
                id = 102L,
                name = "app.apk",
                size = 3500L,
                mimeType = "application/vnd.android.package-archive",
                telegramFileId = 2,
                parentChatId = savedChatId,
                isFolder = false,
                virtualParentId = "vf_child"
            )
            db.insertItems(listOf(parentFolder, childFolder, f1, f2))

            val stats = db.getFolderStatsSync()
            assertEquals(1, stats["vf:vf_child"]?.itemCount)
            assertEquals(3500L, stats["vf:vf_child"]?.totalBytes)
            assertEquals(3, stats["vf:vf_parent"]?.itemCount)
            assertEquals(5000L, stats["vf:vf_parent"]?.totalBytes)

            db.updateFolderColor(10L, savedChatId, "sage")
            assertEquals("sage", db.getItemById(10L, savedChatId)?.colorKey)

            val typeStats = db.getCloudFileTypeStatsSync().associateBy { it.category }
            assertEquals(3500L, typeStats["APKs"]?.totalSize)
            assertEquals(1500L, typeStats["Documents"]?.totalSize)

            // Regression check for pruneOldTransfers()
            for (i in 1..15) {
                db.insertTransfer(
                    TelegramTransferInfo(
                        fileId = i,
                        remoteUniqueId = "done_$i",
                        fileName = "f$i.bin",
                        progress = 1f,
                        isDownload = false,
                        status = TelegramTransferStatus.COMPLETED,
                        totalSize = 100L,
                        createdAt = i.toLong() * 1000L
                    )
                )
            }
            db.pruneOldTransfers(keepLatest = 10)
            assertEquals(10, db.getAllTransfersSync().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun manifestCodec_roundTripsHiddenAndPinnedChats() {
        val original = TelegramDriveManifest(
            updatedAt = 2000L,
            hiddenChatIds = setOf(-100111L, 555L),
            pinnedChatIds = setOf(-100222L)
        )
        val encoded = TelegramManifestCodec.encodeManifest(original)
        val decoded = TelegramManifestCodec.decodeManifest(encoded)
        assertEquals(setOf(-100111L, 555L), decoded.hiddenChatIds)
        assertEquals(setOf(-100222L), decoded.pinnedChatIds)

        val merged = TelegramManifestCodec.mergeManifests(
            decoded,
            TelegramDriveManifest(updatedAt = 2005L, hiddenChatIds = setOf(777L), pinnedChatIds = setOf(-100333L))
        )
        assertEquals(setOf(-100111L, 555L, 777L), merged.hiddenChatIds)
        assertEquals(setOf(-100222L, -100333L), merged.pinnedChatIds)
    }

    @Test
    fun searchQueryParser_andFts4Index_matchCaptionsTagsExtensionsAndSizeRanges() {
        val spec = TelegramDriveFileUtils.parseSearchQuery("#tax ext:pdf size:1mb..50mb invoice")
        assertEquals(listOf("tax"), spec.tags)
        assertEquals("pdf", spec.extension)
        assertEquals(1L * 1024L * 1024L, spec.minSizeBytes)
        assertEquals(50L * 1024L * 1024L, spec.maxSizeBytes)
        assertEquals(listOf("invoice"), spec.textTerms)

        val gtSpec = TelegramDriveFileUtils.parseSearchQuery("size:>10mb")
        assertEquals(10L * 1024L * 1024L + 1L, gtSpec.minSizeBytes)
        assertNull(gtSpec.maxSizeBytes)

        val tags = TelegramDriveFileUtils.extractHashtags("Quarterly #Finance_2026 #Tax [VF:vf_1]")
        assertEquals(listOf("#finance_2026", "#tax"), tags)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TelegramDriveDatabase(context, "test_tg_fts_caption_${System.nanoTime()}.db")
        try {
            val chatId = 500L
            db.insertItems(
                listOf(
                    TelegramDriveEntity(
                        id = 1L,
                        name = "doc_001.pdf",
                        size = 5L * 1024L * 1024L,
                        mimeType = "application/pdf",
                        telegramFileId = 10,
                        parentChatId = chatId,
                        isFolder = false,
                        caption = "Annual tax filing receipt #tax #finance",
                        tags = "tax finance",
                        fileExt = "pdf",
                        createdAt = 1000L
                    ),
                    TelegramDriveEntity(
                        id = 2L,
                        name = "vacation_clip.mp4",
                        size = 120L * 1024L * 1024L,
                        mimeType = "video/mp4",
                        telegramFileId = 11,
                        parentChatId = chatId,
                        isFolder = false,
                        caption = "Goa beach sunset #travel",
                        tags = "travel",
                        fileExt = "mp4",
                        createdAt = 2000L
                    )
                )
            )

            // Match by caption text
            val byCaption = db.searchGlobalSync("filing receipt")
            assertEquals(1, byCaption.size)
            assertEquals(1L, byCaption.first().id)

            // Match by #hashtag
            val byTag = db.searchGlobalSync("#travel")
            assertEquals(1, byTag.size)
            assertEquals(2L, byTag.first().id)

            // Match by structured ext + size range without free text
            val byFilterOnly = db.searchGlobalSync("", extFilter = "pdf", minSizeBytes = 1024L, maxSizeBytes = 10L * 1024L * 1024L)
            assertEquals(1, byFilterOnly.size)
            assertEquals(1L, byFilterOnly.first().id)

            // Out-of-range size excludes the PDF
            val outOfRange = db.searchGlobalSync("#tax size:>20mb")
            assertTrue(outOfRange.isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun offlinePin_preservesLocalCacheAndCountsInHomeSummaryAndFilter() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TelegramDriveDatabase(context, "test_tg_offline_pin_${System.nanoTime()}.db")
        try {
            val chatId = 700L
            db.insertItems(
                listOf(
                    TelegramDriveEntity(
                        id = 10L,
                        name = "pinned_manual.pdf",
                        size = 4096L,
                        mimeType = "application/pdf",
                        telegramFileId = 100,
                        parentChatId = chatId,
                        isFolder = false,
                        localPath = "/tmp/pinned_manual.pdf",
                        thumbnailPath = "/tmp/pinned_thumb.jpg",
                        isPinnedOffline = true
                    ),
                    TelegramDriveEntity(
                        id = 11L,
                        name = "ephemeral.jpg",
                        size = 2048L,
                        mimeType = "image/jpeg",
                        telegramFileId = 101,
                        parentChatId = chatId,
                        isFolder = false,
                        localPath = "/tmp/ephemeral.jpg",
                        thumbnailPath = "/tmp/ephemeral_thumb.jpg",
                        isPinnedOffline = false
                    )
                )
            )

            // Cache clear with preservePinned=true must skip pinned files
            db.clearAllLocalPaths(preservePinned = true)
            db.clearAllThumbnailPaths(preservePinned = true)
            val pinnedAfter = db.getItemById(10L, chatId)
            val unpinnedAfter = db.getItemById(11L, chatId)
            assertEquals("/tmp/pinned_manual.pdf", pinnedAfter?.localPath)
            assertEquals("/tmp/pinned_thumb.jpg", pinnedAfter?.thumbnailPath)
            assertNull(unpinnedAfter?.localPath)
            assertNull(unpinnedAfter?.thumbnailPath)

            // Pinned chat IDs returned for TDLib OptimizeStorage exclusion
            assertEquals(listOf(chatId), db.getPinnedOfflineChatIdsSync().toList())

            // Home summary reports offline pinned count & bytes
            val summary = db.getHomeSummarySync()
            assertEquals(1, summary.offlinePinnedCount)
            assertEquals(4096L, summary.offlinePinnedBytes)

            // TelegramFileFilter.OFFLINE filters to pinned items only
            val domainItems = listOfNotNull(pinnedAfter?.toDomain(), unpinnedAfter?.toDomain())
            val filtered = applyTelegramViewOptions(
                items = domainItems,
                sortOrder = TelegramSortOrder.NAME_ASC,
                filter = TelegramFileFilter.OFFLINE
            )
            assertEquals(1, filtered.size)
            assertEquals("pinned_manual.pdf", filtered.first().name)
        } finally {
            db.close()
        }
    }

    @Test
    fun recentFiles_tracksPlaybackAndPdfResumeAndResetsOnCompletion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TelegramDriveDatabase(context, "test_tg_recent_${System.nanoTime()}.db")
        try {
            val chatId = 800L
            val videoFile = TelegramDriveItem.File(
                id = 1L,
                name = "lecture.mp4",
                size = 50_000_000L,
                mimeType = "video/mp4",
                telegramFileId = 42,
                parentChatId = chatId
            )
            db.recordFileOpened(videoFile, openedAt = 10_000L)
            db.updatePlaybackPosition(1L, chatId, positionMs = 125_000L, durationMs = 600_000L)
            val state = db.getResumeState(1L, chatId)
            assertNotNull(state)
            assertEquals(125_000L, state?.resumePositionMs)
            assertEquals(600_000L, state?.durationMs)

            // Reaching >= 97% resets playback position to 0
            db.updatePlaybackPosition(1L, chatId, positionMs = 590_000L, durationMs = 600_000L)
            assertEquals(0L, db.getResumeState(1L, chatId)?.resumePositionMs)

            // PDF page tracking
            val pdfFile = TelegramDriveItem.File(
                id = 2L,
                name = "handbook.pdf",
                size = 4_000_000L,
                mimeType = "application/pdf",
                telegramFileId = 43,
                parentChatId = chatId
            )
            db.recordFileOpened(pdfFile, openedAt = 20_000L)
            db.updatePdfPage(2L, chatId, page = 14, totalPages = 40)
            val pdfState = db.getResumeState(2L, chatId)
            assertEquals(14, pdfState?.resumePage)
            assertEquals(40, pdfState?.totalPages)

            // Most recently opened appears first
            val recent = db.getRecentOpenedFilesSync(10)
            assertEquals(2, recent.size)
            assertEquals("handbook.pdf", recent[0].name)
            assertEquals("lecture.mp4", recent[1].name)
        } finally {
            db.close()
        }
    }

    @Test
    fun autoOrganize_computesYearMonthAndCategoryPathsAndUpdatesVirtualFolders() {
        val ts = 1_765_000_000_000L // Dec 2025 UTC
        val ym = TelegramDriveFileUtils.computeAutoOrganizePath(
            name = "photo.jpg",
            mimeType = "image/jpeg",
            createdAtMs = ts,
            mode = TelegramAutoOrganizeMode.BY_YEAR_MONTH
        )
        assertEquals(2, ym.size)
        assertTrue(ym[0].matches(Regex("""\d{4}""")))

        assertEquals(
            listOf("Photos"),
            TelegramDriveFileUtils.computeAutoOrganizePath("a.jpg", "image/jpeg", ts, TelegramAutoOrganizeMode.BY_CATEGORY)
        )
        assertEquals(
            listOf("Videos"),
            TelegramDriveFileUtils.computeAutoOrganizePath("b.mp4", "video/mp4", ts, TelegramAutoOrganizeMode.BY_CATEGORY)
        )
        assertEquals(
            listOf("PDFs"),
            TelegramDriveFileUtils.computeAutoOrganizePath("c.pdf", "application/pdf", ts, TelegramAutoOrganizeMode.BY_CATEGORY)
        )
        assertEquals(
            listOf("Audio"),
            TelegramDriveFileUtils.computeAutoOrganizePath("d.mp3", "audio/mpeg", ts, TelegramAutoOrganizeMode.BY_CATEGORY)
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TelegramDriveDatabase(context, "test_tg_autoorg_${System.nanoTime()}.db")
        try {
            val chatId = 900L
            db.insertItems(
                listOf(
                    TelegramDriveEntity(
                        id = 101L,
                        name = "doc.pdf",
                        size = 1000L,
                        mimeType = "application/pdf",
                        telegramFileId = 1,
                        parentChatId = chatId,
                        isFolder = false,
                        virtualParentId = "0"
                    )
                )
            )
            db.updateVirtualParentBatch(listOf(101L to "vf_pdfs"))
            assertEquals("vf_pdfs", db.getItemById(101L, chatId)?.virtualParentId)
        } finally {
            db.close()
        }
    }

    @Test
    fun manifestCodec_roundTripsAndMergesEncryptOnUploadSettings() {
        val vf = VirtualFolder(
            id = "vf_enc",
            name = "Sensitive Docs",
            parentId = "0",
            createdAt = 100L,
            isSecure = false,
            encryptOnUpload = true
        )
        val base = TelegramDriveManifest(
            updatedAt = 500L,
            virtualFolders = mapOf("vf_enc" to vf),
            encryptedFolderChatIds = setOf(-100555L)
        )
        val decoded = TelegramManifestCodec.decodeManifest(TelegramManifestCodec.encodeManifest(base))
        assertTrue(decoded.virtualFolders["vf_enc"]?.encryptOnUpload == true)
        assertEquals(setOf(-100555L), decoded.encryptedFolderChatIds)

        val merged = TelegramManifestCodec.mergeManifests(
            decoded,
            TelegramDriveManifest(updatedAt = 600L, encryptedFolderChatIds = setOf(-100666L))
        )
        assertEquals(setOf(-100555L, -100666L), merged.encryptedFolderChatIds)
    }

    @Test
    fun transferRepository_persistsParallelLimitAndSupportsUploadPauseResume() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TelegramDriveDatabase(context, "test_tg_xfer_${System.nanoTime()}.db")
        val store = TelegramSecureStore(context)
        val gateway = TdlibTelegramGateway()
        val repo = TelegramTransferRepository(context, gateway, store, db)
        try {
            repo.setParallelTransferLimit(4)
            assertEquals(4, repo.parallelTransferLimit.value)
            assertEquals(4, store.getInt(TelegramTransferRepository.KEY_PARALLEL_TRANSFER_LIMIT, 2))

            // Out-of-band values snap cleanly to closest valid option (1 / 2 / 4)
            repo.setParallelTransferLimit(3)
            assertEquals(4, repo.parallelTransferLimit.value)
            repo.setParallelTransferLimit(1)
            assertEquals(1, repo.parallelTransferLimit.value)

            // Enqueue, pause, and resume an upload transfer entry
            val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            repo.enqueueTransfer(
                fileId = 77,
                remoteUniqueId = "up_77",
                fileName = "backup.zip",
                isDownload = false,
                totalSize = 10_000L
            ) {
                gate.await()
            }
            assertTrue(repo.pauseTransfer("up_77"))
            assertEquals(TelegramTransferStatus.PAUSED, db.getTransferByUniqueId("up_77")?.status)
            assertTrue(repo.resumeTransfer("up_77"))
            val resumedStatus = db.getTransferByUniqueId("up_77")?.status
            assertTrue(
                resumedStatus == TelegramTransferStatus.QUEUED || resumedStatus == TelegramTransferStatus.UPLOADING
            )
            repo.cancelTransfer("up_77")
            gate.complete(Unit)
        } finally {
            db.close()
        }
    }

    // ==================== Batch 2 Power Tools Tests ====================

    @Test
    fun manifestCodec_roundTripsAndMergesBatch2Fields() {
        val vf = VirtualFolder(
            id = "vf_travel",
            name = "Japan Trip",
            coverFileId = 42L,
            coverThumbPath = "/tmp/cover.jpg",
            note = "Autumn itinerary & receipts"
        )
        val sf = TelegramSmartFilter(
            id = "sf_receipts",
            name = "PDF Receipts",
            query = "#receipt ext:pdf",
            extFilter = "pdf",
            createdAt = 1_700_000_000_000L
        )
        val manifest = TelegramDriveManifest(
            virtualFolders = mapOf(vf.id to vf),
            smartFilters = mapOf(sf.id to sf),
            fileShortcuts = mapOf("100:42" to setOf("vf_travel", "vf_fav")),
            virtualDisplayNames = mapOf("100:42" to "Shinkansen_Ticket.pdf"),
            trashedOriginalParents = mapOf("100:99" to "vf_travel")
        )

        val encoded = TelegramManifestCodec.encodeManifest(manifest)
        val decoded = TelegramManifestCodec.decodeManifest(encoded)
        assertEquals("Japan Trip", decoded.virtualFolders["vf_travel"]?.name)
        assertEquals(42L, decoded.virtualFolders["vf_travel"]?.coverFileId)
        assertEquals("/tmp/cover.jpg", decoded.virtualFolders["vf_travel"]?.coverThumbPath)
        assertEquals("Autumn itinerary & receipts", decoded.virtualFolders["vf_travel"]?.note)
        assertEquals("PDF Receipts", decoded.smartFilters["sf_receipts"]?.name)
        assertEquals("#receipt ext:pdf", decoded.smartFilters["sf_receipts"]?.query)
        assertEquals(setOf("vf_travel", "vf_fav"), decoded.fileShortcuts["100:42"])
        assertEquals("Shinkansen_Ticket.pdf", decoded.virtualDisplayNames["100:42"])
        assertEquals("vf_travel", decoded.trashedOriginalParents["100:99"])

        val snapshotJson = TelegramDrivePowerTools.exportManifestSnapshotJson(manifest)
        val parsedSnap = TelegramDrivePowerTools.parseManifestSnapshotJson(snapshotJson).getOrThrow()
        assertEquals(decoded.smartFilters, parsedSnap.smartFilters)
        assertEquals(decoded.virtualDisplayNames, parsedSnap.virtualDisplayNames)
    }

    @Test
    fun batchRename_appliesPrefixSuffixFindReplaceAndNumberingPreservingExtension() {
        val rule = TelegramBatchRenameRule(
            prefix = "2026_",
            suffix = "_final",
            findText = "draft",
            replaceText = "release",
            useNumbering = true,
            startNumber = 1
        )
        assertEquals(
            "2026_release_notes_final_01.pdf",
            TelegramDrivePowerTools.applyBatchRenameToName("draft_notes.pdf", rule, 0, 2)
        )
        assertEquals(
            "2026_release_notes_final_02.pdf",
            TelegramDrivePowerTools.applyBatchRenameToName("draft_notes.pdf", rule, 1, 2)
        )
        assertEquals(
            "2026_README_final_01",
            TelegramDrivePowerTools.applyBatchRenameToName("README", rule, 0, 1)
        )
    }

    @Test
    fun smartDuplicateCleanup_selectsVictimsForKeepNewestAndKeepLargest() {
        val olderSmall = TelegramDriveItem.File(
            id = 1L, name = "photo.jpg", size = 1_000L, mimeType = "image/jpeg",
            telegramFileId = 1, parentChatId = 10L, createdAt = 100L
        )
        val newerMedium = TelegramDriveItem.File(
            id = 2L, name = "photo.jpg", size = 2_000L, mimeType = "image/jpeg",
            telegramFileId = 2, parentChatId = 10L, createdAt = 300L
        )
        val middleLarge = TelegramDriveItem.File(
            id = 3L, name = "photo.jpg", size = 5_000L, mimeType = "image/jpeg",
            telegramFileId = 3, parentChatId = 10L, createdAt = 200L
        )
        val group = TelegramDuplicateGroup(
            key = "photo.jpg",
            displayName = "photo.jpg",
            fileSize = 2_000L,
            items = listOf(olderSmall, newerMedium, middleLarge)
        )

        val trashNewest = TelegramDrivePowerTools.selectDuplicatesToTrash(
            listOf(group), TelegramDuplicateKeepMode.KEEP_NEWEST
        )
        assertEquals(setOf(1L, 3L), trashNewest.map { it.id }.toSet())

        val trashLargest = TelegramDrivePowerTools.selectDuplicatesToTrash(
            listOf(group), TelegramDuplicateKeepMode.KEEP_LARGEST
        )
        assertEquals(setOf(1L, 2L), trashLargest.map { it.id }.toSet())
    }

    @Test
    fun subtitleMatcher_andMessageDeepLinkBuilder_workAccurately() {
        val video = TelegramDriveItem.File(
            id = 5242880L, name = "Inception.2010.1080p.mkv", size = 1_500_000_000L,
            mimeType = "video/x-matroska", telegramFileId = 11, parentChatId = -1001234567890L
        )
        val sub = TelegramDriveItem.File(
            id = 5242881L, name = "Inception.2010.1080p.en.srt", size = 48_000L,
            mimeType = "application/x-subrip", telegramFileId = 12, parentChatId = -1001234567890L
        )
        val other = TelegramDriveItem.File(
            id = 5242882L, name = "Interstellar.srt", size = 42_000L,
            mimeType = "application/x-subrip", telegramFileId = 13, parentChatId = -1001234567890L
        )
        assertEquals(sub.id, TelegramDrivePowerTools.findMatchingSubtitle(video, listOf(video, other, sub))?.id)
        assertEquals("https://t.me/c/1234567890/5", TelegramDrivePowerTools.buildMessageDeepLink(video))
    }

    @Test
    fun zipBuilder_peekAndSingleFileExtract_workEndToEnd() {
        val tmpDir = Files.createTempDirectory("tg_zip_test").toFile()
        try {
            val f1 = File(tmpDir, "alpha.txt").apply { writeText("Hello Telegram Cloud!") }
            val f2 = File(tmpDir, "beta.md").apply { writeText("# Notes\nLine 2") }
            val zipOut = File(tmpDir, "bundle.zip")

            TelegramDrivePowerTools.buildZipArchive(listOf(f1 to "alpha.txt", f2 to "beta.md"), zipOut)
            assertTrue(zipOut.exists() && zipOut.length() > 0L)

            val entries = TelegramDrivePowerTools.listZipEntries(zipOut)
            assertEquals(listOf("alpha.txt", "beta.md"), entries.map { it.name })

            val outDir = File(tmpDir, "extracted")
            val extracted = TelegramDrivePowerTools.extractSingleZipEntry(zipOut, "beta.md", outDir)
            assertNotNull(extracted)
            assertEquals("# Notes\nLine 2", extracted!!.readText())

            val sha = TelegramDrivePowerTools.computeSha256(f1)
            assertNotNull(sha)
            assertEquals(64, sha!!.length)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun lanShareManager_servesFullAndRangeRequestsWithTokenAuth() {
        val tmpDir = Files.createTempDirectory("tg_lan_test").toFile()
        try {
            val payload = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
            val f = File(tmpDir, "sample.txt").apply { writeText(payload) }
            val session = TelegramLanShareManager.startLocalFileShare(
                file = f,
                fileName = "sample.txt",
                mimeType = "text/plain",
                ttlMs = 5L * 60L * 1000L
            )
            val port = java.net.URI(session.url).port
            val localUrl = "http://127.0.0.1:$port/share/${session.token}/sample.txt"

            // 1. Full 200 GET
            val conn = (URL(localUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
            }
            assertEquals(200, conn.responseCode)
            assertEquals(payload, conn.inputStream.bufferedReader().readText())
            conn.disconnect()

            // 2. Partial 206 Range GET
            val rangeConn = (URL(localUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("Range", "bytes=10-15")
                connectTimeout = 3000
                readTimeout = 3000
            }
            assertEquals(206, rangeConn.responseCode)
            assertEquals("ABCDEF", rangeConn.inputStream.bufferedReader().readText())
            rangeConn.disconnect()

            // 3. Invalid/expired token -> 410 Gone
            val badConn = (URL("http://127.0.0.1:$port/share/wrong/sample.txt").openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
            }
            assertEquals(410, badConn.responseCode)
            badConn.disconnect()
        } finally {
            TelegramLanShareManager.stop()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun databaseV8_trashRestoreCaptionUpdateDisplayNameAndChatStats_workCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TelegramDriveDatabase(context, "test_tg_v8_${System.nanoTime()}.db")
        try {
            val entity = TelegramDriveEntity(
                id = 501L,
                isFolder = false,
                name = "report.pdf",
                size = 2048L,
                mimeType = "application/pdf",
                telegramFileId = 501,
                parentChatId = 1001L,
                virtualParentId = "vf_work",
                caption = "Q1 report #finance",
                tags = "#finance"
            )
            db.insertItems(listOf(entity))

            // Caption + tags update
            db.updateCaptionAndTags(501L, 1001L, "Q1 final #finance #urgent", "#finance #urgent")
            val ftsHits = db.searchGlobalSync("#urgent")
            assertEquals(1, ftsHits.size)
            assertEquals(501L, ftsHits.first().id)

            // Virtual display name update
            db.updateDisplayName(501L, 1001L, "Q1_Final_Report.pdf")
            assertEquals("Q1_Final_Report.pdf", db.getItemById(501L, 1001L)?.name)

            // Chat storage stats
            val stats = db.getChatStorageStatsSync()
            assertEquals(1, stats.size)
            assertEquals(1001L, stats.first().chatId)
            assertEquals(2048L, stats.first().cloudBytes)

            // Move to Trash -> verify in trash -> Restore to original virtual folder
            db.moveItemsToTrash(listOf(501L to 1001L))
            assertEquals(1, db.getTrashItemsSync().size)
            assertEquals(TelegramDriveDatabase.TRASH_VIRTUAL_FOLDER_ID, db.getItemById(501L, 1001L)?.virtualParentId)

            db.restoreItemsFromTrash(listOf(501L to 1001L))
            assertEquals(0, db.getTrashItemsSync().size)
            assertEquals("vf_work", db.getItemById(501L, 1001L)?.virtualParentId)
        } finally {
            db.close()
        }
    }

    @Test
    fun `split threshold modes and SplitFileMaster codec preserve 4GB chunk metadata`() {
        assertEquals(TelegramSplitThresholdMode.PREMIUM_4GB, TelegramSplitThresholdMode.fromKey("4gb"))
        assertEquals(TelegramSplitThresholdMode.COMPACT_1GB, TelegramSplitThresholdMode.fromKey("1gb"))
        assertEquals(TelegramSplitThresholdMode.STANDARD_2GB, TelegramSplitThresholdMode.fromKey("unknown"))

        val master = SplitFileMaster(
            groupId = "grp_4gb",
            originalName = "ubuntu.iso",
            totalSize = 5_000_000_000L,
            mimeType = "application/octet-stream",
            totalParts = 2,
            virtualFolderId = "vf_isos",
            isEncrypted = false,
            partMessageIds = listOf(101L, 102L),
            metadataMessageId = 103L,
            originalSha256 = "abc123sha",
            chunkSizeBytes = TelegramSplitThresholdMode.PREMIUM_4GB.chunkBytes
        )
        val encoded = TelegramManifestCodec.encodeSplitMaster(master)
        val decoded = TelegramManifestCodec.decodeSplitMaster(encoded)
        assertEquals("abc123sha", decoded.originalSha256)
        assertEquals(TelegramSplitThresholdMode.PREMIUM_4GB.chunkBytes, decoded.chunkSizeBytes)
        assertEquals(listOf(101L, 102L), decoded.partMessageIds)
    }

    @Test
    fun `manifest codec round-trips and merges file version history stacks`() {
        val key = TelegramDriveAdvancedHelpers.versionHistoryKey(100L, "vf_docs", "Report.PDF")
        assertEquals("100:vf_docs:report.pdf", key)

        val v1 = TelegramFileVersionEntry(
            messageId = 10L,
            chatId = 100L,
            fileName = "Report.pdf",
            sizeBytes = 1024L,
            uploadedAt = 1_700_000_000L,
            sha256 = "h1",
            versionNumber = 1
        )
        val v2 = TelegramFileVersionEntry(
            messageId = 20L,
            chatId = 100L,
            fileName = "Report.pdf",
            sizeBytes = 2048L,
            uploadedAt = 1_700_001_000L,
            sha256 = "h2",
            versionNumber = 2
        )

        val m1 = TelegramDriveManifest(fileVersions = mapOf(key to listOf(v1)))
        val decoded = TelegramManifestCodec.decodeManifest(TelegramManifestCodec.encodeManifest(m1))
        assertEquals(1, decoded.fileVersions[key]?.size)
        assertEquals(10L, decoded.fileVersions[key]?.first()?.messageId)

        val m2 = TelegramDriveManifest(fileVersions = mapOf(key to listOf(v2)))
        val merged = TelegramManifestCodec.mergeManifests(decoded, m2)
        val mergedList = merged.fileVersions[key].orEmpty()
        assertEquals(2, mergedList.size)
        assertEquals(20L, mergedList.first().messageId)
    }

    @Test
    fun `account routing store encodes and decodes folder routing rules`() {
        val rules = listOf(
            TelegramAccountRoutingRule(
                id = "r1",
                folderName = "Work",
                targetAccountId = "acc_2",
                targetAccountLabel = "Work Telegram",
                targetChatId = -100123L
            )
        )
        val raw = TelegramAccountRoutingStore.encode(rules)
        val decoded = TelegramAccountRoutingStore.decode(raw)
        assertEquals(1, decoded.size)
        assertEquals("Work", decoded.first().folderName)
        assertEquals("acc_2", decoded.first().targetAccountId)
        assertEquals(-100123L, decoded.first().targetChatId)
    }

    @Test
    fun `smart virtual filter matcher evaluates category age size and hashtag rules`() {
        val nowSec = 1_750_000_000L
        val bigRecentVideo = TelegramDriveItem.File(
            id = 1L,
            parentChatId = 10L,
            name = "lecture_4k.mp4",
            size = 700L * 1024L * 1024L,
            mimeType = "video/mp4",
            telegramFileId = 1,
            createdAt = nowSec - 2L * 86_400L,
            caption = "Neurology #study",
            tags = "study"
        )
        val oldSmallPdf = TelegramDriveItem.File(
            id = 2L,
            parentChatId = 10L,
            name = "notes.pdf",
            size = 500_000L,
            mimeType = "application/pdf",
            telegramFileId = 2,
            createdAt = nowSec - 40L * 86_400L,
            caption = "#study archive",
            tags = "study"
        )

        val videoRule = TelegramSmartFilter(
            id = "sf1",
            name = "Videos > 500 MB",
            categoryKey = "videos",
            minSizeBytes = 500L * 1024L * 1024L,
            maxAgeDays = 7
        )
        assertTrue(TelegramDriveAdvancedHelpers.matchesSmartFilter(bigRecentVideo, videoRule, nowSec))
        assertFalse(TelegramDriveAdvancedHelpers.matchesSmartFilter(oldSmallPdf, videoRule, nowSec))

        val tagRule = TelegramSmartFilter(id = "sf2", name = "#study", query = "#study")
        assertTrue(TelegramDriveAdvancedHelpers.matchesSmartFilter(bigRecentVideo, tagRule, nowSec))
        assertTrue(TelegramDriveAdvancedHelpers.matchesSmartFilter(oldSmallPdf, tagRule, nowSec))

        // Verify extended TelegramSmartFilter fields round-trip in manifest codec
        val manifest = TelegramDriveManifest(smartFilters = mapOf("sf1" to videoRule))
        val rt = TelegramManifestCodec.decodeManifest(TelegramManifestCodec.encodeManifest(manifest))
        val rtFilter = rt.smartFilters["sf1"]
        assertNotNull(rtFilter)
        assertEquals("videos", rtFilter?.categoryKey)
        assertEquals(7, rtFilter?.maxAgeDays)
        assertTrue(rtFilter?.pinnedToHome == true)
    }

    @Test
    fun `two-way sync direction and clipboard payload classifier work accurately`() {
        assertEquals(TelegramSyncDirection.TWO_WAY, TelegramSyncDirection.fromKey("two_way"))
        assertEquals(TelegramSyncDirection.UPLOAD_ONLY, TelegramSyncDirection.fromKey("upload"))

        assertEquals(TelegramClipboardDropPayload.Empty, TelegramClipboardDrop.classifyClipboardText("   "))
        assertEquals(
            TelegramClipboardDropPayload.Url("https://example.com/file.pdf"),
            TelegramClipboardDrop.classifyClipboardText("  https://example.com/file.pdf ")
        )
        assertEquals(
            TelegramClipboardDropPayload.MarkdownText("# Notes\nLine 2"),
            TelegramClipboardDrop.classifyClipboardText("# Notes\nLine 2")
        )
    }

}

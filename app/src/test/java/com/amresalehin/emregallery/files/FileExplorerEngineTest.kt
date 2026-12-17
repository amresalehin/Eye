package com.amresalehin.emregallery.files

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileExplorerEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun listDirectoryRespectsHiddenToggleAndSorting() {
        val root = tempFolder.newFolder("browse")
        File(root, "zeta.txt").writeText("z")
        File(root, "alpha.jpg").writeText("aaa")
        File(root, ".secret").writeText("hidden")
        File(root, "SubFolder").mkdir()

        val visibleOnly = FileExplorerEngine.listDirectory(
            directoryPath = root.absolutePath,
            showHidden = false,
            sortOrder = FileSortOrder(field = FileSortField.NAME, ascending = true, foldersFirst = true)
        )
        assertEquals(listOf("SubFolder", "alpha.jpg", "zeta.txt"), visibleOnly.map { it.name })
        assertTrue(visibleOnly.first().isDirectory)
        // Child counts are intentionally deferred during directory navigation.
        assertEquals(-1, visibleOnly.first().childCount)

        val withHidden = FileExplorerEngine.listDirectory(
            directoryPath = root.absolutePath,
            showHidden = true,
            sortOrder = FileSortOrder(field = FileSortField.NAME, ascending = true, foldersFirst = true)
        )
        assertEquals(listOf("SubFolder", ".secret", "alpha.jpg", "zeta.txt"), withHidden.map { it.name })
    }

    @Test
    fun createRenameCopyMoveAndDeleteWorkCleanly() {
        val root = tempFolder.newFolder("ops")
        val createDir = FileExplorerEngine.createFolder(root.absolutePath, "Docs")
        assertEquals(1, createDir.successCount)
        val docsDir = File(root, "Docs")
        assertTrue(docsDir.isDirectory)

        val createFile = FileExplorerEngine.createTextFile(docsDir.absolutePath, "note.txt", "hello eye")
        assertEquals(1, createFile.successCount)
        val noteFile = File(docsDir, "note.txt")
        assertEquals("hello eye", noteFile.readText())

        val renameRes = FileExplorerEngine.rename(noteFile.absolutePath, "readme.md")
        assertEquals(1, renameRes.successCount)
        val renamedFile = File(docsDir, "readme.md")
        assertTrue(renamedFile.exists())
        assertFalse(noteFile.exists())

        // Copy into same directory should auto-resolve conflict to "readme (1).md"
        val copyRes = FileExplorerEngine.pasteClipboard(
            FileClipboard(ClipboardOperation.COPY, listOf(renamedFile.absolutePath)),
            docsDir.absolutePath
        )
        assertEquals(1, copyRes.successCount)
        val copiedFile = File(docsDir, "readme (1).md")
        assertTrue(copiedFile.exists())

        // Move into sibling folder
        val destDir = File(root, "Archive").apply { mkdir() }
        val moveRes = FileExplorerEngine.pasteClipboard(
            FileClipboard(ClipboardOperation.MOVE, listOf(copiedFile.absolutePath)),
            destDir.absolutePath
        )
        assertEquals(1, moveRes.successCount)
        assertFalse(copiedFile.exists())
        assertTrue(File(destDir, "readme (1).md").exists())

        // Delete folder recursively
        val deleteRes = FileExplorerEngine.deletePaths(listOf(destDir.absolutePath))
        assertEquals(1, deleteRes.successCount)
        assertFalse(destDir.exists())
    }

    @Test
    fun zipCompressExtractAndZipSlipProtection() {
        val root = tempFolder.newFolder("zip_ops")
        val srcDir = File(root, "project").apply { mkdir() }
        File(srcDir, "a.txt").writeText("alpha")
        File(srcDir, "b.txt").writeText("beta")

        val zipPath = File(root, "bundle.zip").absolutePath
        val compressRes = FileExplorerEngine.compressToZip(listOf(srcDir.absolutePath), zipPath)
        assertEquals(1, compressRes.successCount)
        assertTrue(File(zipPath).exists())

        val outParent = File(root, "out").apply { mkdir() }
        val extractRes = FileExplorerEngine.extractZip(zipPath, outParent.absolutePath)
        assertEquals(0, extractRes.failureCount)
        assertEquals("alpha", File(outParent, "bundle/project/a.txt").readText())
        assertEquals("beta", File(outParent, "bundle/project/b.txt").readText())

        // Verify Zip-Slip archive is blocked
        val maliciousZip = File(root, "evil.zip")
        ZipOutputStream(FileOutputStream(maliciousZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../../escaped.txt"))
            zos.write("nope".toByteArray())
            zos.closeEntry()
        }
        val maliciousRes = FileExplorerEngine.extractZip(maliciousZip.absolutePath, outParent.absolutePath)
        assertEquals(1, maliciousRes.failureCount)
        assertFalse(File(root, "escaped.txt").exists())
    }

    @Test
    fun recursiveSearchAndPropertiesWithSha256() = runBlocking {
        val root = tempFolder.newFolder("search_ops")
        val nested = File(root, "a/b/c").apply { mkdirs() }
        val target = File(nested, "invoice_2026.pdf").apply { writeText("PDF-DATA") }

        val matches = FileExplorerEngine.searchRecursive(root.absolutePath, "invoice", showHidden = false)
        assertEquals(1, matches.size)
        assertEquals(target.absolutePath, matches.first().path)

        val props = FileExplorerEngine.inspectProperties(matches.first(), includeSha256 = true)
        assertEquals(8L, props.recursiveSizeBytes)
        assertNotNull(props.sha256)
        assertEquals(64, props.sha256?.length)
    }

    @Test
    fun groupEntriesSupportsTypeSizeDateAndInitial() {
        val now = 1_765_756_800_000L // 2025-12-15 00:00:00 UTC
        val entries = listOf(
            FileEntry(
                path = "/storage/emulated/0/Docs",
                name = "Docs",
                isDirectory = true,
                sizeBytes = 0L,
                lastModifiedMillis = now,
                extension = "",
                mimeType = "inode/directory"
            ),
            FileEntry(
                path = "/storage/emulated/0/alpha.jpg",
                name = "alpha.jpg",
                isDirectory = false,
                sizeBytes = 2L * 1024L * 1024L,
                lastModifiedMillis = now,
                extension = "jpg",
                mimeType = "image/jpeg",
                category = FileCategory.IMAGES
            ),
            FileEntry(
                path = "/storage/emulated/0/99_archive.zip",
                name = "99_archive.zip",
                isDirectory = false,
                sizeBytes = 120L * 1024L * 1024L,
                lastModifiedMillis = now - 40L * 24L * 60L * 60L * 1000L,
                extension = "zip",
                mimeType = "application/zip",
                category = FileCategory.ARCHIVES
            )
        )

        val noneGroups = FileExplorerEngine.groupEntries(entries, FileGroupBy.NONE, now)
        assertEquals(1, noneGroups.size)
        assertEquals(null, noneGroups.first().title)

        val typeGroups = FileExplorerEngine.groupEntries(entries, FileGroupBy.TYPE, now)
        assertEquals(listOf("Folders", "Images", "Archives"), typeGroups.map { it.title })

        val sizeGroups = FileExplorerEngine.groupEntries(entries, FileGroupBy.SIZE, now)
        assertEquals(listOf("Folders", "Small (1–10 MB)", "Large (100 MB+)"), sizeGroups.map { it.title })

        val initialGroups = FileExplorerEngine.groupEntries(entries, FileGroupBy.INITIAL, now)
        assertEquals(listOf("D", "A", "#"), initialGroups.map { it.title })
    }

    @Test
    fun dottedFolderConflictResolutionAndSameParentMoveNoOp() {
        val root = tempFolder.newFolder("dotted_folder_ops")
        val existing = File(root, "backup.v1").apply { mkdir() }
        val nonConflicting = FileExplorerEngine.resolveNonConflictingTarget(
            destDir = root,
            originalName = "backup.v1",
            isDirectory = true
        )
        assertEquals("backup.v1 (1)", nonConflicting.name)

        val file = File(existing, "data.txt").apply { writeText("payload") }
        val sameParentMove = FileExplorerEngine.pasteClipboard(
            FileClipboard(ClipboardOperation.MOVE, listOf(file.absolutePath)),
            existing.absolutePath
        )
        assertEquals(0, sameParentMove.failureCount)
        assertTrue(file.exists())
        assertFalse(File(existing, "data (1).txt").exists())
    }

    @Test
    fun conflictResolutionSupportsOverwriteSkipRenameAndMerge() = runBlocking {
        val root = tempFolder.newFolder("conflict_ops")
        val srcDir = File(root, "src").apply { mkdir() }
        val dstDir = File(root, "dst").apply { mkdir() }

        val srcFile = File(srcDir, "report.txt").apply { writeText("NEW") }
        val dstFile = File(dstDir, "report.txt").apply { writeText("OLD") }

        // SKIP leaves destination untouched
        FileExplorerEngine.pasteClipboardSuspend(
            clipboard = FileClipboard(ClipboardOperation.COPY, listOf(srcFile.absolutePath)),
            destinationDirPath = dstDir.absolutePath,
            defaultPolicy = ConflictPolicy.SKIP
        )
        assertEquals("OLD", dstFile.readText())

        // OVERWRITE replaces destination atomically
        FileExplorerEngine.pasteClipboardSuspend(
            clipboard = FileClipboard(ClipboardOperation.COPY, listOf(srcFile.absolutePath)),
            destinationDirPath = dstDir.absolutePath,
            defaultPolicy = ConflictPolicy.OVERWRITE
        )
        assertEquals("NEW", dstFile.readText())

        // MERGE combines folders without deleting existing destination files
        val srcFolder = File(srcDir, "Album").apply { mkdir() }
        File(srcFolder, "new.txt").writeText("from-src")
        val dstFolder = File(dstDir, "Album").apply { mkdir() }
        File(dstFolder, "existing.txt").writeText("from-dst")

        FileExplorerEngine.pasteClipboardSuspend(
            clipboard = FileClipboard(ClipboardOperation.COPY, listOf(srcFolder.absolutePath)),
            destinationDirPath = dstDir.absolutePath,
            defaultPolicy = ConflictPolicy.MERGE
        )
        assertEquals("from-dst", File(dstFolder, "existing.txt").readText())
        assertEquals("from-src", File(dstFolder, "new.txt").readText())
    }

    @Test
    fun advancedSearchSupportsWildcardsBooleanNegationRegexAndFilters() = runBlocking {
        val root = tempFolder.newFolder("adv_search")
        File(root, "invoice_2025.pdf").writeText("1234567890")
        File(root, "invoice_2026.pdf").writeText("12345678901234567890")
        File(root, "receipt_2026.jpg").writeText("img")
        File(root, "notes.txt").writeText("hello")

        // Wildcard + negation
        val wildcard = FileExplorerEngine.searchAdvanced(
            rootPath = root.absolutePath,
            query = "invoice_*.pdf !2025",
            filter = FileSearchFilter()
        )
        assertEquals(listOf("invoice_2026.pdf"), wildcard.map { it.name })

        // OR operator
        val orQuery = FileExplorerEngine.searchAdvanced(
            rootPath = root.absolutePath,
            query = "*.jpg | *.txt",
            filter = FileSearchFilter()
        )
        assertEquals(setOf("receipt_2026.jpg", "notes.txt"), orQuery.map { it.name }.toSet())

        // Regex + minimum size
        val regexSize = FileExplorerEngine.searchAdvanced(
            rootPath = root.absolutePath,
            query = "^invoice_\\d{4}\\.pdf$",
            filter = FileSearchFilter(useRegex = true, minSizeBytes = 15L)
        )
        assertEquals(listOf("invoice_2026.pdf"), regexSize.map { it.name })
    }

    @Test
    fun batchRenameRegexCaseTransformCrc32AndAesEncryptionRoundTrip() = runBlocking {
        val root = tempFolder.newFolder("power_tools")
        val f1 = File(root, "IMG_001.JPG").apply { writeText("photo-bytes-1") }
        val entry = FileEntry(
            path = f1.absolutePath,
            name = f1.name,
            isDirectory = false,
            sizeBytes = f1.length(),
            lastModifiedMillis = f1.lastModified(),
            extension = "jpg",
            mimeType = "image/jpeg"
        )

        val previews = FileExplorerToolsEngine.previewBatchRename(
            entries = listOf(entry),
            options = BatchRenameOptions(
                findText = "IMG_(\\d+)",
                replaceText = "trip_$1",
                useRegex = true,
                caseTransform = BatchRenameCase.LOWER,
                customExtension = "jpeg"
            )
        )
        assertEquals("trip_001.jpeg", previews.first().newName)

        // Multi-hash includes CRC32 and matchesChecksum works case-insensitively
        val hashes = requireNotNull(FileExplorerToolsEngine.computeAllHashes(f1))
        assertEquals(8, hashes.crc32.length)
        assertEquals("CRC32", hashes.matchesChecksum(hashes.crc32.lowercase()))
        assertEquals("SHA-256", hashes.matchesChecksum(hashes.sha256.uppercase()))

        // Portable AES-256-GCM encrypt & decrypt round-trip
        val encRes = FileExplorerToolsEngine.encryptFileWithPassphrase(f1.absolutePath, "strong-pass-123")
        assertEquals(1, encRes.successCount)
        val encFile = File("${f1.absolutePath}${FileExplorerToolsEngine.ENCRYPTED_EXTENSION}")
        assertTrue(encFile.exists())

        // Wrong passphrase must fail
        val badDec = FileExplorerToolsEngine.decryptFileWithPassphrase(encFile.absolutePath, "wrong-pass")
        assertEquals(1, badDec.failureCount)

        // Correct passphrase restores original bytes
        val goodDec = FileExplorerToolsEngine.decryptFileWithPassphrase(encFile.absolutePath, "strong-pass-123")
        assertEquals(1, goodDec.successCount)
        val restored = File(goodDec.affectedPaths.first())
        assertEquals("photo-bytes-1", restored.readText())
    }

    @Test
    fun duplicateFinderReusesInventoryUntilExplicitInvalidation() = runBlocking {
        val root = tempFolder.newFolder("shared_storage_tools")
        val duplicateBytes = ByteArray(2_048) { (it % 251).toByte() }
        File(root, "one.bin").writeBytes(duplicateBytes)
        File(root, "two.bin").writeBytes(duplicateBytes)

        FileExplorerToolsEngine.invalidateToolScanCache(root.absolutePath)

        val duplicates = FileExplorerToolsEngine.findDuplicates(root.absolutePath, showHidden = false)
        assertEquals(1, duplicates.size)
        assertEquals(duplicateBytes.size.toLong(), duplicates.single().sizeBytes)
        assertEquals(2, duplicates.single().files.size)

        // A new duplicate file does not cause a silent re-walk until cache invalidation.
        File(root, "three.bin").writeBytes(duplicateBytes)
        val cachedDuplicates = FileExplorerToolsEngine.findDuplicates(root.absolutePath, showHidden = false)
        assertEquals(2, cachedDuplicates.single().files.size)

        FileExplorerToolsEngine.invalidateToolScanCache(root.absolutePath)
        val refreshedDuplicates = FileExplorerToolsEngine.findDuplicates(root.absolutePath, showHidden = false)
        assertEquals(1, refreshedDuplicates.size)
        assertEquals(3, refreshedDuplicates.single().files.size)
    }


    @Test
    fun groupEntriesByFolderGroupsByParentAndDisambiguatesDuplicateLeafNames() {
        val now = 1_765_756_800_000L
        val entries = listOf(
            FileEntry(
                path = "/storage/emulated/0/DCIM/Camera/img1.jpg",
                name = "img1.jpg",
                isDirectory = false,
                sizeBytes = 100L,
                lastModifiedMillis = now,
                extension = "jpg",
                mimeType = "image/jpeg",
                category = FileCategory.IMAGES
            ),
            FileEntry(
                path = "/storage/emulated/0/Pictures/Camera/img2.jpg",
                name = "img2.jpg",
                isDirectory = false,
                sizeBytes = 200L,
                lastModifiedMillis = now,
                extension = "jpg",
                mimeType = "image/jpeg",
                category = FileCategory.IMAGES
            ),
            FileEntry(
                path = "/storage/emulated/0/Downloads/shot.png",
                name = "shot.png",
                isDirectory = false,
                sizeBytes = 300L,
                lastModifiedMillis = now,
                extension = "png",
                mimeType = "image/png",
                category = FileCategory.IMAGES
            ),
            FileEntry(
                path = "/storage/emulated/0/DCIM/Camera/img3.jpg",
                name = "img3.jpg",
                isDirectory = false,
                sizeBytes = 150L,
                lastModifiedMillis = now,
                extension = "jpg",
                mimeType = "image/jpeg",
                category = FileCategory.IMAGES
            )
        )

        val groups = FileExplorerEngine.groupEntries(entries, FileGroupBy.FOLDER, now)
        assertEquals(3, groups.size)
        val byTitle = groups.associateBy { it.title }
        assertEquals(listOf("img1.jpg", "img3.jpg"), byTitle["DCIM/Camera"]?.entries?.map { it.name })
        assertEquals(listOf("img2.jpg"), byTitle["Pictures/Camera"]?.entries?.map { it.name })
        assertEquals(listOf("shot.png"), byTitle["Downloads"]?.entries?.map { it.name })
    }

    @Test
    fun scanCategoryFilesIsNotCappedAtSixHundredResults() = runBlocking {
        val root = tempFolder.newFolder("uncapped_images")
        val sub = File(root, "DCIM").apply { mkdir() }
        for (i in 1..650) {
            File(sub, "photo_$i.jpg").writeBytes(byteArrayOf(1, 2, 3))
        }

        val scanned = FileExplorerEngine.scanCategoryFiles(
            rootPath = root.absolutePath,
            category = FileCategory.IMAGES,
            showHidden = false
        )
        assertEquals(650, scanned.size)
    }


    @Test
    fun readTextChunkLoadsSmallFileInFull() {
        val file = tempFolder.newFile("small.txt")
        val expected = "Hello world\nSecond line\n"
        file.writeText(expected, Charsets.UTF_8)

        val chunk = FileExplorerEngine.readTextChunk(file.absolutePath).getOrThrow()
        assertTrue(chunk.isFullFile)
        assertFalse(chunk.hasMore)
        assertEquals(0L, chunk.startOffset)
        assertEquals(file.length(), chunk.endOffset)
        assertEquals(file.length(), chunk.totalBytes)
        assertEquals(expected, chunk.text)
    }

    @Test
    fun readTextChunkPagesFilesLargerThan512KbWithoutDataLoss() {
        val file = tempFolder.newFile("large_log.log")
        val sb = StringBuilder()
        // ~650 KB of structured log lines (> 512 KB MAX_TEXT_EDITOR_BYTES)
        for (i in 1..10_000) {
            sb.append("2026-12-17T10:00:00Z INFO [worker-$i] Processed event payload #$i successfully\n")
        }
        val expected = sb.toString()
        file.writeText(expected, Charsets.UTF_8)
        assertTrue(file.length() > FileExplorerEngine.MAX_TEXT_EDITOR_BYTES)

        val reconstructed = StringBuilder()
        var offset = 0L
        var pages = 0
        while (true) {
            val chunk = FileExplorerEngine.readTextChunk(file.absolutePath, offset = offset).getOrThrow()
            assertFalse(chunk.isFullFile)
            assertTrue(chunk.endOffset > chunk.startOffset)
            reconstructed.append(chunk.text)
            pages++
            if (!chunk.hasMore) {
                assertEquals(file.length(), chunk.endOffset)
                break
            }
            offset = chunk.endOffset
        }

        assertTrue(pages >= 5)
        assertEquals(expected, reconstructed.toString())
    }

    @Test
    fun readTextChunkPreservesMultiByteUtf8AcrossChunkBoundaries() {
        val file = tempFolder.newFile("utf8_large.txt")
        // Mix of 1-byte ASCII, 3-byte Bengali, and 4-byte emoji without newlines
        val pattern = "Aবাংলা😀"
        val expected = pattern.repeat(400)
        file.writeText(expected, Charsets.UTF_8)

        val reconstructed = StringBuilder()
        var offset = 0L
        while (true) {
            val chunk = FileExplorerEngine.readTextChunk(
                path = file.absolutePath,
                offset = offset,
                maxBytes = 65
            ).getOrThrow()
            assertFalse(chunk.text.contains('\uFFFD'))
            reconstructed.append(chunk.text)
            if (!chunk.hasMore) break
            assertTrue(chunk.endOffset > offset)
            offset = chunk.endOffset
        }

        assertEquals(expected, reconstructed.toString())
    }
}

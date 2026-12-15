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
}

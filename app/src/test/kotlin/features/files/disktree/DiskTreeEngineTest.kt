package com.amresalehin.emregallery.files.disktree

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import com.amresalehin.emregallery.files.converter.*
import com.amresalehin.emregallery.files.duplicates.*

class DiskTreeEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun scanLiveComputesExactRecursiveTotalsExtensionsAndSorting() = runBlocking {
        val root = tempFolder.newFolder("tree_root")
        val mediaDir = File(root, "Media").apply { mkdir() }
        val docsDir = File(root, "Docs").apply { mkdir() }
        val nestedDir = File(mediaDir, "Clips").apply { mkdir() }

        File(nestedDir, "clip1.mp4").writeBytes(ByteArray(5000))
        File(mediaDir, "photo1.jpg").writeBytes(ByteArray(2000))
        File(docsDir, "report.pdf").writeBytes(ByteArray(1000))
        File(root, "readme.txt").writeBytes(ByteArray(500))

        DiskTreeEngine.invalidateCache()
        val snap = DiskTreeEngine.scanLive(root.absolutePath, showHidden = true)

        assertEquals(8500L, snap.rootNode.sizeBytes)
        assertEquals(4, snap.rootNode.fileCount)
        assertEquals(3, snap.rootNode.folderCount)

        // Largest child at root should be Media (7000 bytes)
        assertEquals("Media", snap.rootNode.children.first().name)
        assertEquals(7000L, snap.rootNode.children.first().sizeBytes)

        // Global file view sorted descending by size
        assertEquals(
            listOf("clip1.mp4", "photo1.jpg", "report.pdf", "readme.txt"),
            snap.allFilesBySize.map { it.name }
        )

        // Extension stats ranked by total bytes
        assertEquals("mp4", snap.extensionStats.first().extension)
        assertEquals(5000L, snap.extensionStats.first().totalSizeBytes)
        assertEquals(1, snap.extensionStats.first().fileCount)

        // Breadcrumbs work down to nested folder
        val crumbs = DiskTreeEngine.breadcrumbsFor(snap, nestedDir.absolutePath)
        assertEquals(listOf("tree_root", "Media", "Clips"), crumbs.map { it.name })
    }

    @Test
    fun scanLiveRespectsShowHiddenToggle() = runBlocking {
        val root = tempFolder.newFolder("hidden_test")
        File(root, "visible.bin").writeBytes(ByteArray(1000))
        File(root, ".hidden.bin").writeBytes(ByteArray(4000))

        val withoutHidden = DiskTreeEngine.scanLive(root.absolutePath, showHidden = false)
        assertEquals(1, withoutHidden.rootNode.fileCount)
        assertEquals(1000L, withoutHidden.rootNode.sizeBytes)

        val withHidden = DiskTreeEngine.scanLive(root.absolutePath, showHidden = true)
        assertEquals(2, withHidden.rootNode.fileCount)
        assertEquals(5000L, withHidden.rootNode.sizeBytes)
    }

    @Test
    fun filterFilesSupportsWildcardsRegexSizeAndDuplicates() = runBlocking {
        val root = tempFolder.newFolder("filter_test")
        val a = File(root, "A").apply { mkdir() }
        val b = File(root, "B").apply { mkdir() }

        File(a, "IMG_001.jpg").writeBytes(ByteArray(3000))
        File(b, "IMG_001.jpg").writeBytes(ByteArray(3000))
        File(a, "movie.mp4").writeBytes(ByteArray(12000))
        File(b, "notes.txt").writeBytes(ByteArray(200))

        val snap = DiskTreeEngine.scanLive(root.absolutePath, showHidden = true)

        // Wildcard
        val mp4s = DiskTreeEngine.filterFiles(snap, query = "*.mp4")
        assertEquals(listOf("movie.mp4"), mp4s.map { it.name })

        // Pipe-separated wildcards
        val media = DiskTreeEngine.filterFiles(snap, query = "*.mp4|*.jpg")
        assertEquals(3, media.size)

        // Regex
        val regexHit = DiskTreeEngine.filterFiles(snap, query = "^IMG_\\d+\\.jpg$", useRegex = true)
        assertEquals(2, regexHit.size)

        // Size threshold
        val big = DiskTreeEngine.filterFiles(snap, minSizeBytes = 5000L)
        assertEquals(listOf("movie.mp4"), big.map { it.name })

        // Duplicates-only (WizTree name+size match)
        assertEquals(1, snap.duplicateGroups.size)
        assertEquals(3000L, snap.duplicateGroups.first().reclaimableBytes)
        val dupFiles = DiskTreeEngine.filterFiles(snap, duplicatesOnly = true)
        assertEquals(2, dupFiles.size)
        assertTrue(dupFiles.all { it.name == "IMG_001.jpg" })
    }

    @Test
    fun computeSquarifiedTreemapFillsBoundsAndGroupsTail() {
        val nodes = (1..20).map { i ->
            DiskTreeNode(
                path = "/root/file_$i.bin",
                parentPath = "/root",
                name = "file_$i.bin",
                isDirectory = false,
                extension = "bin",
                sizeBytes = (21 - i) * 1000L,
                allocatedBytes = (21 - i) * 1000L,
                fileCount = 1,
                folderCount = 0,
                lastModifiedMillis = 0L
            )
        }

        val rects = DiskTreeEngine.computeSquarifiedTreemap(nodes, width = 1000f, height = 500f, maxBlocks = 10)
        assertEquals(10, rects.size)
        assertTrue(rects.any { it.isGroupedOther })

        val totalRectArea = rects.sumOf { it.area.toDouble() }
        assertEquals(500_000.0, totalRectArea, 50.0)
        rects.forEach { r ->
            assertTrue(r.left >= -0.01f && r.right <= 1000.01f)
            assertTrue(r.top >= -0.01f && r.bottom <= 500.01f)
            assertFalse(r.width.isNaN() || r.height.isNaN())
        }
    }

    @Test
    fun removePathsFromSnapshotAndExportCsvWorkCleanly() = runBlocking {
        val root = tempFolder.newFolder("mutate_test")
        val f1 = File(root, "keep.dat").apply { writeBytes(ByteArray(4000)) }
        val f2 = File(root, "remove.dat").apply { writeBytes(ByteArray(6000)) }

        val snap = DiskTreeEngine.scanLive(root.absolutePath, showHidden = true)
        assertEquals(10000L, snap.rootNode.sizeBytes)

        val updated = DiskTreeEngine.removePathsFromSnapshot(snap, setOf(f2.absolutePath))
        assertEquals(4000L, updated.rootNode.sizeBytes)
        assertEquals(1, updated.rootNode.fileCount)
        assertEquals(listOf(f1.name), updated.allFilesBySize.map { it.name })

        val exportDir = tempFolder.newFolder("csv_out")
        val exportRes = DiskTreeEngine.exportToCsv(updated, exportDir)
        assertEquals(1, exportRes.successCount)
        val csvFile = File(exportRes.affectedPaths.first())
        assertTrue(csvFile.exists())
        val csvText = csvFile.readText()
        assertTrue(csvText.startsWith("File Name,Size,Allocated,Modified,Attributes,Files,Folders"))
        assertTrue(csvText.contains("keep.dat"))
    }
}

package com.amresalehin.emregallery.files.explorer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FileExplorerDatabaseTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun openFreshDb(): FileExplorerDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(FileExplorerDatabase.DATABASE_NAME)
        return FileExplorerDatabase(context)
    }

    @Test
    fun replaceRootIndexAndQueryCategoryReturnsUncappedResultsAndCounts() {
        val db = openFreshDb()
        val rootPath = "/storage/emulated/0"
        val now = System.currentTimeMillis()

        // Seed 650 image entries + 1 large video + 1 hidden image to verify uncapped queries
        val entries = ArrayList<FileEntry>(652)
        for (i in 1..650) {
            entries.add(
                FileEntry(
                    path = "$rootPath/DCIM/Camera/IMG_$i.jpg",
                    name = "IMG_$i.jpg",
                    isDirectory = false,
                    sizeBytes = 500_000L,
                    lastModifiedMillis = now - i * 1_000L,
                    extension = "jpg",
                    mimeType = "image/jpeg",
                    isHidden = false,
                    category = FileCategory.IMAGES
                )
            )
        }
        entries.add(
            FileEntry(
                path = "$rootPath/Movies/feature.mp4",
                name = "feature.mp4",
                isDirectory = false,
                sizeBytes = 120L * 1024L * 1024L,
                lastModifiedMillis = now - 60_000L,
                extension = "mp4",
                mimeType = "video/mp4",
                isHidden = false,
                category = FileCategory.VIDEOS
            )
        )
        entries.add(
            FileEntry(
                path = "$rootPath/DCIM/.hidden.jpg",
                name = ".hidden.jpg",
                isDirectory = false,
                sizeBytes = 100_000L,
                lastModifiedMillis = now,
                extension = "jpg",
                mimeType = "image/jpeg",
                isHidden = true,
                category = FileCategory.IMAGES
            )
        )

        db.replaceRootIndex(rootPath = rootPath, entries = entries, syncedAtMillis = now)

        assertTrue(db.hasSyncedRoot(rootPath))
        assertEquals(now, db.lastSyncedMillis(rootPath))

        val visibleImages = db.queryCategory(
            rootPath = rootPath,
            category = FileCategory.IMAGES,
            showHidden = false,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = now - 7L * 24L * 60L * 60L * 1000L
        )
        assertEquals(650, visibleImages.size)

        val allImagesIncludingHidden = db.queryCategory(
            rootPath = rootPath,
            category = FileCategory.IMAGES,
            showHidden = true,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = now - 7L * 24L * 60L * 60L * 1000L
        )
        assertEquals(651, allImagesIncludingHidden.size)

        val counts = db.queryCategoryCounts(
            rootPath = rootPath,
            showHidden = false,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = now - 7L * 24L * 60L * 60L * 1000L
        )
        assertEquals(650, counts[FileCategory.IMAGES])
        assertEquals(1, counts[FileCategory.VIDEOS])
        assertEquals(1, counts[FileCategory.LARGE_FILES])
        assertEquals(651, counts[FileCategory.RECENT])

        db.close()
    }

    @Test
    fun folderSizeCacheRecentFoldersBookmarksAndOverridesPersist() {
        val db = openFreshDb()
        val folderA = tempFolder.newFolder("PinnedA")
        val folderB = tempFolder.newFolder("PinnedB")

        // Folder size cache
        db.saveCachedFolderSize(folderA.absolutePath, sizeBytes = 4_096L, fileCount = 3, folderCount = 1)
        assertEquals(4_096L, db.getCachedFolderSize(folderA.absolutePath))

        // Recent folders
        db.recordRecentFolder(folderA.absolutePath)
        db.recordRecentFolder(folderB.absolutePath)
        val recents = db.loadRecentFolders(limit = 10)
        assertEquals(2, recents.size)
        assertTrue(recents.containsAll(listOf(folderA.absolutePath, folderB.absolutePath)))

        // Custom bookmarks (folders and files)
        val pinnedFile = tempFolder.newFile("pinned_notes.pdf")
        assertTrue(db.toggleCustomBookmark(folderA.absolutePath))
        assertTrue(db.toggleCustomBookmark(pinnedFile.absolutePath))
        assertTrue(db.hasAnyCustomBookmarks())
        val loadedBookmarks = db.loadCustomBookmarks().associateBy { it.path }
        assertEquals(2, loadedBookmarks.size)
        assertEquals(true, loadedBookmarks[folderA.absolutePath]?.isDirectory)
        assertEquals(false, loadedBookmarks[pinnedFile.absolutePath]?.isDirectory)
        assertFalse(db.toggleCustomBookmark(folderA.absolutePath))
        assertFalse(db.toggleCustomBookmark(pinnedFile.absolutePath))
        assertFalse(db.hasAnyCustomBookmarks())

        // Per-folder / per-category display overrides
        val overrideKey = "__category__:IMAGES"
        val expected = FolderDisplayOverride(
            viewMode = FileViewMode.GRID,
            gridColumns = 3,
            sortOrder = FileSortOrder(FileSortField.DATE_MODIFIED, ascending = false, foldersFirst = true),
            groupBy = FileGroupBy.FOLDER,
            showHidden = false,
            showFolderSizes = true
        )
        db.saveFolderOverride(overrideKey, expected)
        val loaded = db.loadAllFolderOverrides()[overrideKey]
        assertNotNull(loaded)
        assertEquals(expected, loaded)

        db.clearFolderOverride(overrideKey)
        assertNull(db.loadAllFolderOverrides()[overrideKey])

        db.close()
    }

    @Test
    fun deletePathsAndDescendantsRemovesTargetAndChildrenFromIndexAndSizeCache() {
        val db = openFreshDb()
        val rootPath = "/storage/emulated/0"
        val now = System.currentTimeMillis()
        db.replaceRootIndex(
            rootPath = rootPath,
            entries = listOf(
                FileEntry("$rootPath/TrashMe", "TrashMe", true, 0L, now, "", "inode/directory"),
                FileEntry("$rootPath/TrashMe/a.jpg", "a.jpg", false, 100L, now, "jpg", "image/jpeg", category = FileCategory.IMAGES),
                FileEntry("$rootPath/KeepMe/b.jpg", "b.jpg", false, 100L, now, "jpg", "image/jpeg", category = FileCategory.IMAGES)
            ),
            syncedAtMillis = now
        )
        db.saveCachedFolderSize("$rootPath/TrashMe", 100L, 1, 0)
        db.saveCachedFolderSize("$rootPath/KeepMe", 100L, 1, 0)

        db.deletePathsAndDescendants(listOf("$rootPath/TrashMe"))

        val remainingImages = db.queryCategory(
            rootPath = rootPath,
            category = FileCategory.IMAGES,
            showHidden = true,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = 0L
        )
        assertEquals(listOf("$rootPath/KeepMe/b.jpg"), remainingImages.map { it.path })
        assertNull(db.getCachedFolderSize("$rootPath/TrashMe"))
        assertEquals(100L, db.getCachedFolderSize("$rootPath/KeepMe"))

        db.close()
    }

    @Test
    fun generationCheckpointIncrementalSyncAndSqlSortingWorkAcrossReopens() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db1 = openFreshDb()
        val rootPath = "/storage/emulated/0"
        val now = System.currentTimeMillis()
        db1.replaceRootIndex(
            rootPath = rootPath,
            entries = listOf(
                FileEntry("$rootPath/DCIM/zeta.jpg", "zeta.jpg", false, 100L, now - 3_000L, "jpg", "image/jpeg", category = FileCategory.IMAGES),
                FileEntry("$rootPath/DCIM/alpha.jpg", "alpha.jpg", false, 900L, now - 1_000L, "jpg", "image/jpeg", category = FileCategory.IMAGES)
            ),
            syncedAtMillis = now,
            mediaStoreVersion = "vol-v1",
            mediaStoreGeneration = 100L,
            syncSource = "mediastore"
        )
        db1.close()

        // Reopen database to verify persistence across app launches
        val db2 = FileExplorerDatabase(context)
        val cp = db2.loadSyncCheckpoint(rootPath)
        assertNotNull(cp)
        assertEquals("vol-v1", cp?.mediaStoreVersion)
        assertEquals(100L, cp?.mediaStoreGeneration)
        assertEquals("mediastore", cp?.syncSource)

        // Incremental delta sync: add beta.jpg, delete zeta.jpg, keep alpha.jpg untouched
        db2.applyIncrementalSync(
            rootPath = rootPath,
            upserts = listOf(
                FileEntry("$rootPath/DCIM/beta.jpg", "beta.jpg", false, 500L, now, "jpg", "image/jpeg", category = FileCategory.IMAGES)
            ),
            deletedPaths = listOf("$rootPath/DCIM/zeta.jpg"),
            syncedAtMillis = now + 5_000L,
            mediaStoreVersion = "vol-v1",
            mediaStoreGeneration = 105L,
            syncSource = "mediastore"
        )

        assertEquals(105L, db2.loadSyncCheckpoint(rootPath)?.mediaStoreGeneration)

        val byNameAsc = db2.queryCategory(
            rootPath = rootPath,
            category = FileCategory.IMAGES,
            showHidden = false,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = 0L,
            sortOrder = FileSortOrder(FileSortField.NAME, ascending = true)
        )
        assertEquals(listOf("alpha.jpg", "beta.jpg"), byNameAsc.map { it.name })

        val bySizeDesc = db2.queryCategory(
            rootPath = rootPath,
            category = FileCategory.IMAGES,
            showHidden = false,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = 0L,
            sortOrder = FileSortOrder(FileSortField.SIZE, ascending = false)
        )
        assertEquals(listOf("alpha.jpg", "beta.jpg"), bySizeDesc.map { it.name })

        db2.close()
    }

    @Test
    fun directorySnapshotsAndQueryDirectoryPersistAndSortFoldersFirst() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db1 = openFreshDb()
        val rootPath = "/storage/emulated/0"
        val dirPath = "$rootPath/Downloads"
        val now = System.currentTimeMillis()
        db1.replaceDirectoryChildren(
            rootPath = rootPath,
            directoryPath = dirPath,
            children = listOf(
                FileEntry("$dirPath/zeta.pdf", "zeta.pdf", false, 500L, now, "pdf", "application/pdf", isHidden = false, category = FileCategory.DOCUMENTS),
                FileEntry("$dirPath/SubFolder", "SubFolder", true, 0L, now, "", "inode/directory", isHidden = false, category = FileCategory.ALL),
                FileEntry("$dirPath/.secret", ".secret", false, 10L, now, "", "application/octet-stream", isHidden = true, category = FileCategory.ALL),
                FileEntry("$dirPath/alpha.txt", "alpha.txt", false, 100L, now, "txt", "text/plain", isHidden = false, category = FileCategory.DOCUMENTS)
            ),
            dirLastModifiedMillis = 123_456_789L,
            syncedAtMillis = now
        )
        db1.close()

        val db2 = FileExplorerDatabase(context)
        val snap = db2.loadDirectorySnapshot(dirPath)
        assertNotNull(snap)
        assertEquals(123_456_789L, snap?.dirLastModifiedMillis)

        val visibleFoldersFirst = db2.queryDirectory(
            directoryPath = dirPath,
            showHidden = false,
            sortOrder = FileSortOrder(FileSortField.NAME, ascending = true, foldersFirst = true)
        )
        assertEquals(listOf("SubFolder", "alpha.txt", "zeta.pdf"), visibleFoldersFirst.map { it.name })

        val withHidden = db2.queryDirectory(
            directoryPath = dirPath,
            showHidden = true,
            sortOrder = FileSortOrder(FileSortField.NAME, ascending = true, foldersFirst = true)
        )
        assertEquals(listOf("SubFolder", ".secret", "alpha.txt", "zeta.pdf"), withHidden.map { it.name })

        db2.close()
    }

    @Test
    fun searchIndexedFilesUsesFtsAndSqlPushdownAcrossScopeAndSync() {
        val db = openFreshDb()
        val rootPath = "/storage/emulated/0"
        val now = System.currentTimeMillis()
        db.replaceRootIndex(
            rootPath = rootPath,
            entries = listOf(
                FileEntry("$rootPath/Docs", "Docs", true, 0L, now, "", "inode/directory"),
                FileEntry("$rootPath/Docs/MyBudget_2026.xlsx", "MyBudget_2026.xlsx", false, 20L * 1024L * 1024L, now, "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", category = FileCategory.DOCUMENTS),
                FileEntry("$rootPath/Downloads/invoice_2026.pdf", "invoice_2026.pdf", false, 2L * 1024L * 1024L, now - 1_000L, "pdf", "application/pdf", category = FileCategory.DOCUMENTS),
                FileEntry("$rootPath/Downloads/.secret_budget.txt", ".secret_budget.txt", false, 100L, now, "txt", "text/plain", isHidden = true, category = FileCategory.DOCUMENTS)
            ),
            syncedAtMillis = now
        )

        // FTS4 camelCase + underscore token match with hidden excluded
        val compiled = FileExplorerSearchEngine.compile("budget 2026", FileSearchFilter(showHidden = false), now)
        val ftsHits = db.searchIndexedFiles(
            rootPath = rootPath,
            scopePath = rootPath,
            includeSubfolders = true,
            hints = compiled.sqlHints,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = now - 7L * 24L * 60L * 60L * 1000L
        )
        assertEquals(listOf("MyBudget_2026.xlsx"), ftsHits.map { it.name })

        // Scope isolation (only under Downloads)
        val scopedCompiled = FileExplorerSearchEngine.compile("2026", FileSearchFilter(showHidden = false), now)
        val downloadsOnly = db.searchIndexedFiles(
            rootPath = rootPath,
            scopePath = "$rootPath/Downloads",
            includeSubfolders = true,
            hints = scopedCompiled.sqlHints,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = now - 7L * 24L * 60L * 60L * 1000L
        )
        assertEquals(listOf("invoice_2026.pdf"), downloadsOnly.map { it.name })

        // Incremental delete keeps FTS4 in sync
        db.deletePathsAndDescendants(listOf("$rootPath/Docs/MyBudget_2026.xlsx"))
        val afterDelete = db.searchIndexedFiles(
            rootPath = rootPath,
            scopePath = rootPath,
            includeSubfolders = true,
            hints = compiled.sqlHints,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = now - 7L * 24L * 60L * 60L * 1000L
        )
        assertTrue(afterDelete.isEmpty())

        db.close()
    }

    @Test
    fun streamFuzzySearchAndFtsOrAndSkipSqlSortWorkUncapped() {
        val db = openFreshDb()
        val rootPath = "/storage/emulated/0"
        val now = System.currentTimeMillis()
        db.replaceRootIndex(
            rootPath = rootPath,
            entries = listOf(
                FileEntry("$rootPath/DCIM/IMG20261227.jpg", "IMG20261227.jpg", false, 2_000_000L, now, "jpg", "image/jpeg", category = FileCategory.IMAGES),
                FileEntry("$rootPath/Docs/invoice_2026.pdf", "invoice_2026.pdf", false, 500_000L, now - 1_000L, "pdf", "application/pdf", category = FileCategory.DOCUMENTS),
                FileEntry("$rootPath/Docs/résumé_final.pdf", "résumé_final.pdf", false, 300_000L, now - 2_000L, "pdf", "application/pdf", category = FileCategory.DOCUMENTS),
                FileEntry("$rootPath/Downloads/archive.zip", "archive.zip", false, 10_000L, now - 3_000L, "zip", "application/zip", category = FileCategory.ARCHIVES)
            ),
            syncedAtMillis = now
        )

        // Letter-digit boundary token in FTS4 with skipSqlSort=true
        val yearCompiled = FileExplorerSearchEngine.compile("2026", FileSearchFilter(), now)
        val yearHits = db.searchIndexedFiles(
            rootPath = rootPath,
            scopePath = rootPath,
            includeSubfolders = true,
            hints = yearCompiled.sqlHints,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = 0L,
            skipSqlSort = true
        )
        assertEquals(setOf("IMG20261227.jpg", "invoice_2026.pdf"), yearHits.map { it.name }.toSet())

        // Multi-branch OR in FTS4
        val orCompiled = FileExplorerSearchEngine.compile("invoice | archive", FileSearchFilter(), now)
        val orHits = db.searchIndexedFiles(
            rootPath = rootPath,
            scopePath = rootPath,
            includeSubfolders = true,
            hints = orCompiled.sqlHints,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = 0L,
            skipSqlSort = true
        )
        assertEquals(setOf("invoice_2026.pdf", "archive.zip"), orHits.map { it.name }.toSet())

        // Uncapped streaming fuzzy fallback (typo + diacritic)
        val typoCompiled = FileExplorerSearchEngine.compile("invocie", FileSearchFilter(), now)
        val typoHits = db.streamFuzzySearchIndexedFiles(
            rootPath = rootPath,
            scopePath = rootPath,
            includeSubfolders = true,
            compiled = typoCompiled,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = 0L
        )
        assertEquals(listOf("invoice_2026.pdf"), typoHits.map { it.name })

        val diacriticCompiled = FileExplorerSearchEngine.compile("resume", FileSearchFilter(), now)
        val diacriticHits = db.streamFuzzySearchIndexedFiles(
            rootPath = rootPath,
            scopePath = rootPath,
            includeSubfolders = true,
            compiled = diacriticCompiled,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = 0L
        )
        assertEquals(listOf("résumé_final.pdf"), diacriticHits.map { it.name })

        // Immediate cancellation stops streaming scan
        val cancelledHits = db.streamFuzzySearchIndexedFiles(
            rootPath = rootPath,
            scopePath = rootPath,
            includeSubfolders = true,
            compiled = typoCompiled,
            largeFileThresholdBytes = 50L * 1024L * 1024L,
            recentCutoffMillis = 0L,
            isCancelled = { true }
        )
        assertTrue(cancelledHits.isEmpty())

        db.close()
    }
}

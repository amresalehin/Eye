package com.amresalehin.emregallery.files.explorer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileExplorerSearchEngineTest {

    private val root = "/storage/emulated/0"
    private val now = 1_766_000_000_000L

    private fun file(
        relPath: String,
        size: Long = 1024L,
        modOffsetMs: Long = 0L,
        isDir: Boolean = false,
        hidden: Boolean = false,
        category: FileCategory = FileCategory.DOCUMENTS
    ): FileEntry {
        val full = "$root/$relPath"
        val name = relPath.substringAfterLast('/')
        val ext = if (isDir) "" else name.substringAfterLast('.', "").lowercase()
        return FileEntry(
            path = full,
            name = name,
            isDirectory = isDir,
            sizeBytes = if (isDir) 0L else size,
            lastModifiedMillis = now - modOffsetMs,
            extension = ext,
            mimeType = if (isDir) "inode/directory" else "application/octet-stream",
            isHidden = hidden,
            category = if (isDir) FileCategory.ALL else category
        )
    }

    @Test
    fun relevanceRankingPrioritizesExactPrefixWordBoundarySubstringThenPath() {
        val entries = listOf(
            file("notes/archive.txt"),
            file("Docs/my_old_notes_backup.txt"),
            file("Docs/meeting_notes.txt"),
            file("Docs/notes_2026.txt"),
            file("Docs/notes.txt")
        )
        val compiled = FileExplorerSearchEngine.compile("notes", FileSearchFilter(), now)
        val ranked = FileExplorerSearchEngine.filterAndRank(entries, compiled, root, nowMillis = now)
        assertEquals(
            listOf(
                "notes.txt",
                "notes_2026.txt",
                "meeting_notes.txt",
                "my_old_notes_backup.txt",
                "archive.txt"
            ),
            ranked.map { it.name }
        )
    }

    @Test
    fun supportsFuzzyTyposDiacriticsAndMultiFieldParentPathMatching() {
        val entries = listOf(
            file("Documents/invoice_2026.pdf"),
            file("Documents/résumé_final.pdf"),
            file("Android/media/WhatsApp/WhatsApp Documents/clinic_bill.pdf"),
            file("Downloads/random.zip", category = FileCategory.ARCHIVES)
        )

        // Typo tolerance
        val typo = FileExplorerSearchEngine.compile("invocie", FileSearchFilter(), now)
        assertEquals(
            listOf("invoice_2026.pdf"),
            FileExplorerSearchEngine.filterAndRank(entries, typo, root, nowMillis = now).map { it.name }
        )

        // Diacritic folding
        val diacritic = FileExplorerSearchEngine.compile("resume", FileSearchFilter(), now)
        assertEquals(
            listOf("résumé_final.pdf"),
            FileExplorerSearchEngine.filterAndRank(entries, diacritic, root, nowMillis = now).map { it.name }
        )

        // Parent folder + extension / name multi-token match
        val pathAndType = FileExplorerSearchEngine.compile("whatsapp pdf", FileSearchFilter(), now)
        assertEquals(
            listOf("clinic_bill.pdf"),
            FileExplorerSearchEngine.filterAndRank(entries, pathAndType, root, nowMillis = now).map { it.name }
        )
    }

    @Test
    fun supportsInlineOperatorsExtTypeIsSizeInDateAndQuotedPhrases() {
        val dayMs = 24L * 60L * 60L * 1000L
        val entries = listOf(
            file("Downloads/Projects", isDir = true),
            file("Downloads/tax return 2026.pdf", size = 15L * 1024L * 1024L, modOffsetMs = 2L * dayMs, category = FileCategory.DOCUMENTS),
            file("Downloads/holiday.jpg", size = 2L * 1024L * 1024L, modOffsetMs = 20L * dayMs, category = FileCategory.IMAGES),
            file("DCIM/clip.mp4", size = 80L * 1024L * 1024L, modOffsetMs = 1L * dayMs, category = FileCategory.VIDEOS)
        )

        // ext + size + in:folder + quoted phrase
        val q1 = FileExplorerSearchEngine.compile(
            "\"tax return\" ext:pdf size:>10mb in:downloads",
            FileSearchFilter(),
            now
        )
        assertEquals(
            listOf("tax return 2026.pdf"),
            FileExplorerSearchEngine.filterAndRank(entries, q1, root, nowMillis = now).map { it.name }
        )

        // is:folder
        val q2 = FileExplorerSearchEngine.compile("is:folder", FileSearchFilter(), now)
        assertEquals(
            listOf("Projects"),
            FileExplorerSearchEngine.filterAndRank(entries, q2, root, nowMillis = now).map { it.name }
        )

        // type:video + date:7d
        val q3 = FileExplorerSearchEngine.compile("type:video date:7d", FileSearchFilter(), now)
        assertEquals(
            listOf("clip.mp4"),
            FileExplorerSearchEngine.filterAndRank(entries, q3, root, nowMillis = now).map { it.name }
        )
        assertTrue(q3.sqlHints.category == FileCategory.VIDEOS)
        assertFalse(q3.sqlHints.foldersOnly)
    }

    @Test
    fun buildSearchableTokensSplitsSeparatorsCamelCaseAndLetterDigitBoundaries() {
        val tokens = FileExplorerSearchEngine.buildSearchableTokens("MyBudget_2026-final.xlsx")
        assertTrue(tokens.contains("my"))
        assertTrue(tokens.contains("budget"))
        assertTrue(tokens.contains("2026"))
        assertTrue(tokens.contains("final"))
        assertTrue(tokens.contains("xlsx"))

        val photoTokens = FileExplorerSearchEngine.buildSearchableTokens("IMG20261227.jpg")
        assertTrue(photoTokens.contains("img"))
        assertTrue(photoTokens.contains("20261227"))
        assertTrue(photoTokens.contains("jpg"))
    }

    @Test
    fun buildFtsMatchExpressionSupportsSingleCharOrBranchesAndLeadingWildcardSafety() {
        val single = FileExplorerSearchEngine.compile("a", FileSearchFilter(), now)
        assertTrue(single.sqlHints.canUseFtsFastPath)
        assertEquals("a*", single.sqlHints.ftsMatchExpression)

        val orQuery = FileExplorerSearchEngine.compile("pdf | docx", FileSearchFilter(), now)
        assertTrue(orQuery.sqlHints.canUseFtsFastPath)
        assertEquals("pdf* OR docx*", orQuery.sqlHints.ftsMatchExpression)

        val leadingWildcard = FileExplorerSearchEngine.compile("*ice.pdf", FileSearchFilter(), now)
        assertFalse(leadingWildcard.sqlHints.canUseFtsFastPath)
        assertTrue(leadingWildcard.sqlHints.likeTokens.isNotEmpty())
    }

    @Test
    fun fuzzyBitmaskPreFilterPreservesSubsequencesTyposAndNonAscii() {
        val entries = listOf(
            file("Trips/mountain_trip.jpg", category = FileCategory.IMAGES),
            file("Docs/বাংলা_নোটস.txt"),
            file("Docs/unrelated_xyz.bin")
        )
        val subseq = FileExplorerSearchEngine.compile("mntn", FileSearchFilter(), now)
        assertEquals(
            listOf("mountain_trip.jpg"),
            FileExplorerSearchEngine.filterAndRank(entries, subseq, root, nowMillis = now).map { it.name }
        )

        val bengali = FileExplorerSearchEngine.compile("বাংলা", FileSearchFilter(), now)
        assertEquals(
            listOf("বাংলা_নোটস.txt"),
            FileExplorerSearchEngine.filterAndRank(entries, bengali, root, nowMillis = now).map { it.name }
        )
    }
}

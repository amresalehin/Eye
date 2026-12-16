package com.amresalehin.emregallery.files

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DuplicateFinderEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun hashScanUsesPrehashEliminationAndSupportsMultipleAlgorithms() = runBlocking {
        val root = tempFolder.newFolder("czkawka_hash")
        val sameA = ByteArray(16_384) { (it % 251).toByte() }
        val diffSameSize = ByteArray(16_384) { ((it + 7) % 251).toByte() }

        File(root, "alpha.bin").writeBytes(sameA)
        File(root, "beta.bin").writeBytes(sameA)
        File(root, "gamma_diff.bin").writeBytes(diffSameSize)

        for (algo in listOf(
            DuplicateHashAlgorithm.SHA256,
            DuplicateHashAlgorithm.MD5,
            DuplicateHashAlgorithm.CRC32
        )) {
            val summary = DuplicateFinderEngine.scan(
                context = null,
                config = DuplicateScanConfig(
                    includedDirectories = listOf(root.absolutePath),
                    checkMethod = DuplicateCheckMethod.HASH,
                    hashAlgorithm = algo,
                    minSizeBytes = 1024L,
                    usePersistentCache = false
                )
            )
            assertEquals("Expected 1 duplicate group for $algo", 1, summary.groups.size)
            assertEquals(2, summary.groups.single().files.size)
            assertEquals(16_384L, summary.totalReclaimableBytes)
            assertEquals("Prehash should eliminate gamma_diff.bin", 1, summary.prehashEliminated)
        }
    }

    @Test
    fun nameSizeAndSizePlusNameModesWorkWithFiltersAndExclusions() = runBlocking {
        val root = tempFolder.newFolder("czkawka_modes")
        val sub = File(root, "sub").apply { mkdir() }
        val excluded = File(root, "cache_dir").apply { mkdir() }

        File(root, "Report.txt").writeText("1234567890")
        File(sub, "report.txt").writeText("abcdefghij12345")
        File(sub, "other.txt").writeText("0987654321")
        File(excluded, "Report.txt").writeText("1234567890")
        File(root, "ignore_me.tmp").writeText("1234567890")

        // NAME (case-insensitive) finds Report.txt and report.txt, excluding cache_dir and *.tmp
        val nameSummary = DuplicateFinderEngine.scan(
            context = null,
            config = DuplicateScanConfig(
                includedDirectories = listOf(root.absolutePath),
                excludedDirectories = listOf(excluded.absolutePath),
                excludedNamePatterns = listOf("*.tmp"),
                checkMethod = DuplicateCheckMethod.NAME,
                caseSensitiveName = false,
                minSizeBytes = 1L,
                usePersistentCache = false
            )
        )
        assertEquals(1, nameSummary.groups.size)
        assertEquals(2, nameSummary.groups.single().files.size)

        // NAME (case-sensitive) should not match Report.txt vs report.txt
        val caseSummary = DuplicateFinderEngine.scan(
            context = null,
            config = DuplicateScanConfig(
                includedDirectories = listOf(root.absolutePath),
                excludedDirectories = listOf(excluded.absolutePath),
                checkMethod = DuplicateCheckMethod.NAME,
                caseSensitiveName = true,
                minSizeBytes = 1L,
                usePersistentCache = false
            )
        )
        assertEquals(0, caseSummary.groups.size)

        // SIZE finds Report.txt (10B) and other.txt (10B)
        val sizeSummary = DuplicateFinderEngine.scan(
            context = null,
            config = DuplicateScanConfig(
                includedDirectories = listOf(root.absolutePath),
                excludedDirectories = listOf(excluded.absolutePath),
                excludedNamePatterns = listOf("*.tmp"),
                checkMethod = DuplicateCheckMethod.SIZE,
                minSizeBytes = 1L,
                usePersistentCache = false
            )
        )
        assertEquals(1, sizeSummary.groups.size)
        assertEquals(setOf("Report.txt", "other.txt"), sizeSummary.groups.single().files.map { it.name }.toSet())
    }

    @Test
    fun referenceFolderProtectsMasterFilesAndFiltersGroups() = runBlocking {
        val masterDir = tempFolder.newFolder("master_ref")
        val downloadsDir = tempFolder.newFolder("downloads")
        val payload = ByteArray(2_048) { (it % 199).toByte() }
        val otherPayload = ByteArray(2_048) { ((it + 33) % 199).toByte() }

        val refFile = File(masterDir, "original.dat").apply { writeBytes(payload) }
        val dupFile = File(downloadsDir, "copy.dat").apply { writeBytes(payload) }
        File(downloadsDir, "local1.dat").writeBytes(otherPayload)
        File(downloadsDir, "local2.dat").writeBytes(otherPayload)

        val summary = DuplicateFinderEngine.scan(
            context = null,
            config = DuplicateScanConfig(
                includedDirectories = listOf(downloadsDir.absolutePath),
                referenceDirectories = listOf(masterDir.absolutePath),
                onlyGroupsWithReference = true,
                minSizeBytes = 512L,
                usePersistentCache = false
            )
        )

        assertEquals(1, summary.groups.size)
        val group = summary.groups.single()
        assertTrue(refFile.absolutePath in group.referencePaths)
        assertFalse(dupFile.absolutePath in group.referencePaths)

        // Every selection rule must protect reference files and select only non-reference copies
        for (rule in DuplicateSelectionRule.entries) {
            val selected = DuplicateFinderEngine.applySelectionRule(summary.groups, rule)
            assertEquals(setOf(dupFile.absolutePath), selected)
        }
    }

    @Test
    fun smartSelectionRulesPathFilterAndBatchMoveExportWork() = runBlocking {
        val root = tempFolder.newFolder("selection_rules")
        val deepDir = File(root, "nested/whatsapp/media").apply { mkdirs() }
        val payload = ByteArray(2_048) { (it % 131).toByte() }

        val olderShort = File(root, "a.bin").apply {
            writeBytes(payload)
            setLastModified(1_700_000_000_000L)
        }
        val newerLong = File(deepDir, "a_copy_long_name.bin").apply {
            writeBytes(payload)
            setLastModified(1_710_000_000_000L)
        }

        val summary = DuplicateFinderEngine.scan(
            context = null,
            config = DuplicateScanConfig(
                includedDirectories = listOf(root.absolutePath),
                minSizeBytes = 512L,
                usePersistentCache = false
            )
        )
        assertEquals(1, summary.groups.size)

        assertEquals(
            setOf(newerLong.absolutePath),
            DuplicateFinderEngine.applySelectionRule(summary.groups, DuplicateSelectionRule.KEEP_OLDEST)
        )
        assertEquals(
            setOf(olderShort.absolutePath),
            DuplicateFinderEngine.applySelectionRule(summary.groups, DuplicateSelectionRule.KEEP_NEWEST)
        )
        assertEquals(
            setOf(newerLong.absolutePath),
            DuplicateFinderEngine.applySelectionRule(summary.groups, DuplicateSelectionRule.KEEP_SHORTEST_PATH)
        )
        assertEquals(
            setOf(newerLong.absolutePath),
            DuplicateFinderEngine.applySelectionRule(summary.groups, DuplicateSelectionRule.KEEP_SHORTEST_NAME)
        )

        // Path filter selects whatsapp copy cleanly
        val byPath = DuplicateFinderEngine.selectByPathFilter(summary.groups, "whatsapp", useRegex = false)
        assertEquals(setOf(newerLong.absolutePath), byPath)

        // Export JSON & TXT reports
        val exportDir = tempFolder.newFolder("reports")
        val jsonReport = DuplicateFinderEngine.exportReport(summary, exportDir.absolutePath, asJson = true).getOrThrow()
        val txtReport = DuplicateFinderEngine.exportReport(summary, exportDir.absolutePath, asJson = false).getOrThrow()
        assertTrue(jsonReport.exists() && jsonReport.readText().contains("totalReclaimableBytes"))
        assertTrue(txtReport.exists() && txtReport.readText().contains("Duplicate Finder Report"))

        // Quarantine move
        val quarantine = tempFolder.newFolder("quarantine")
        val moveRes = DuplicateFinderEngine.moveDuplicatesToFolder(listOf(newerLong.absolutePath), quarantine.absolutePath)
        assertEquals(1, moveRes.successCount)
        assertFalse(newerLong.exists())
        assertTrue(File(quarantine, newerLong.name).exists())
    }
}

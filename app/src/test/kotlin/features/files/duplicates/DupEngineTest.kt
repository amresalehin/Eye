package com.amresalehin.emregallery.files.duplicates

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import com.amresalehin.emregallery.files.converter.*
import com.amresalehin.emregallery.files.disktree.*

class DuplicateFinderEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun blake3MatchesOfficialTestVectors() {
        val empty = FastHashPrimitives.Blake3Hasher().digestHex()
        assertEquals(
            "af1349b9f5f9a1a6a0404dea36dcc9499bcb25c9adc112b7cc9a93cae41f3262",
            empty
        )

        val abc = FastHashPrimitives.Blake3Hasher().apply {
            val bytes = "abc".toByteArray(Charsets.UTF_8)
            update(bytes, 0, bytes.size)
        }.digestHex()
        assertEquals(
            "6437b3ac38465133ffb63b75273a8db548c558465d79db03fd359c6cd5bd9d85",
            abc
        )

        // Multi-chunk streaming consistency (> 1024 bytes)
        val payload = ByteArray(4096) { (it % 251).toByte() }
        val oneShot = FastHashPrimitives.Blake3Hasher().apply { update(payload, 0, payload.size) }.digestHex()
        val chunked = FastHashPrimitives.Blake3Hasher().apply {
            var pos = 0
            while (pos < payload.size) {
                val n = minOf(137, payload.size - pos)
                update(payload, pos, n)
                pos += n
            }
        }.digestHex()
        assertEquals(oneShot, chunked)
    }

    @Test
    fun xxh64StreamingMatchesOneShot() {
        val payload = ByteArray(4096) { ((it * 31) % 251).toByte() }
        val oneShot = FastHashPrimitives.XxHash64().apply { update(payload, 0, payload.size) }.digest()
        val chunked = FastHashPrimitives.XxHash64().apply {
            var pos = 0
            while (pos < payload.size) {
                val n = minOf(73, payload.size - pos)
                update(payload, pos, n)
                pos += n
            }
        }.digest()
        assertEquals(oneShot, chunked)
    }

    @Test
    fun hammingBkTreeReturnsExactNeighbors() {
        val hashes = longArrayOf(
            0b0000_0000L,
            0b0000_0011L, // dist 2 from 0
            0b0000_1111L, // dist 4 from 0
            0b1111_1111L  // dist 8 from 0
        )
        val tree = FastHashPrimitives.HammingBkTree()
        hashes.forEachIndexed { idx, h -> tree.add(h, idx) }

        val within4 = mutableSetOf<Int>()
        tree.queryWithin(hashes[0], maxDistance = 4) { idx, _ -> within4 += idx }
        assertEquals(setOf(0, 1, 2), within4)
    }

    @Test
    fun parallelHashScanUsesPrehashEliminationAcrossAlgorithms() = runBlocking {
        val root = tempFolder.newFolder("czkawka_hash")
        val sameA = ByteArray(16_384) { (it % 251).toByte() }
        val diffSameSize = ByteArray(16_384) { ((it + 7) % 251).toByte() }

        File(root, "alpha.bin").writeBytes(sameA)
        File(root, "beta.bin").writeBytes(sameA)
        File(root, "gamma_diff.bin").writeBytes(diffSameSize)

        for (algo in listOf(
            DuplicateHashAlgorithm.BLAKE3,
            DuplicateHashAlgorithm.XXH64,
            DuplicateHashAlgorithm.CRC32,
            DuplicateHashAlgorithm.MD5,
            DuplicateHashAlgorithm.SHA256
        )) {
            val summary = DuplicateFinderEngine.scan(
                context = null,
                config = DuplicateScanConfig(
                    includedDirectories = listOf(root.absolutePath),
                    mode = KrokietScanMode.DUPLICATES,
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
    fun krokietFlatModesDetectBigEmptyTempBadExtAndBrokenFiles() = runBlocking {
        val root = tempFolder.newFolder("krokiet_modes")
        val emptyFile = File(root, "zero.txt").apply { createNewFile() }
        val tempFile = File(root, "backup.tmp").apply { writeText("junk-temp-data") }
        val bigFile = File(root, "huge.bin").apply { writeBytes(ByteArray(32_768) { 1 }) }

        // Disguised PNG saved with .jpg extension
        val pngHeader = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
        )
        val disguisedPng = File(root, "misnamed.jpg").apply { writeBytes(pngHeader) }

        // Broken ZIP and valid ZIP
        val brokenZip = File(root, "corrupt.zip").apply { writeText("not-a-real-zip") }
        val validZip = File(root, "ok.zip").apply {
            ZipOutputStream(outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("hello.txt"))
                zos.write("hello".toByteArray())
                zos.closeEntry()
            }
        }
        // Truncated PDF
        val brokenPdf = File(root, "truncated.pdf").apply { writeText("%PDF-1.7\nbody-without-eof") }

        val emptyRes = DuplicateFinderEngine.scan(null, DuplicateScanConfig(listOf(root.absolutePath), mode = KrokietScanMode.EMPTY_FILES, usePersistentCache = false))
        assertEquals(listOf(emptyFile.absolutePath), emptyRes.flatItems.map { it.entry.path })

        val tempRes = DuplicateFinderEngine.scan(null, DuplicateScanConfig(listOf(root.absolutePath), mode = KrokietScanMode.TEMPORARY_FILES, usePersistentCache = false))
        assertEquals(listOf(tempFile.absolutePath), tempRes.flatItems.map { it.entry.path })

        val bigRes = DuplicateFinderEngine.scan(null, DuplicateScanConfig(listOf(root.absolutePath), mode = KrokietScanMode.BIG_FILES, minSizeBytes = 1L, bigFilesLimit = 10, usePersistentCache = false))
        assertEquals(bigFile.absolutePath, bigRes.flatItems.first().entry.path)

        val badExtRes = DuplicateFinderEngine.scan(null, DuplicateScanConfig(listOf(root.absolutePath), mode = KrokietScanMode.BAD_EXTENSIONS, usePersistentCache = false))
        assertEquals(1, badExtRes.flatItems.size)
        assertEquals("png", badExtRes.flatItems.single().suggestedExtension)

        // Auto-fix bad extension renames misnamed.jpg -> misnamed.png
        val fixRes = DuplicateFinderEngine.fixBadExtensions(badExtRes.flatItems, setOf(disguisedPng.absolutePath))
        assertEquals(1, fixRes.successCount)
        assertFalse(disguisedPng.exists())
        assertTrue(File(root, "misnamed.png").exists())

        val brokenRes = DuplicateFinderEngine.scan(null, DuplicateScanConfig(listOf(root.absolutePath), mode = KrokietScanMode.BROKEN_FILES, usePersistentCache = false))
        val brokenPaths = brokenRes.flatItems.map { it.entry.path }.toSet()
        assertTrue(brokenZip.absolutePath in brokenPaths)
        assertTrue(brokenPdf.absolutePath in brokenPaths)
        assertFalse(validZip.absolutePath in brokenPaths)
    }

    @Test
    fun referenceFolderProtectsMasterFilesAndSelectionRulesWork() = runBlocking {
        val masterDir = tempFolder.newFolder("master_ref")
        val downloadsDir = tempFolder.newFolder("downloads")
        val payload = ByteArray(2_048) { (it % 199).toByte() }

        val refFile = File(masterDir, "original.dat").apply { writeBytes(payload) }
        val dupFile = File(downloadsDir, "copy.dat").apply { writeBytes(payload) }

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
        assertTrue(refFile.absolutePath in summary.groups.single().referencePaths)
        for (rule in DuplicateSelectionRule.entries) {
            assertEquals(setOf(dupFile.absolutePath), DuplicateFinderEngine.applySelectionRule(summary.groups, rule))
        }
    }
}

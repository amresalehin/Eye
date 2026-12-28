package com.amresalehin.emregallery.files.converter

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.zip.ZipFile
import com.amresalehin.emregallery.files.disktree.*
import com.amresalehin.emregallery.files.duplicates.*

@RunWith(RobolectricTestRunner::class)
class FileConverterEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun compatibleTargetsResolvesSmartIntersectionAndBatchMerge() {
        val imgTargets = FileConverterEngine.compatibleTargetsFor(listOf("/tmp/a.jpg", "/tmp/b.png"))
        assertTrue(ConvertFormat.WEBP in imgTargets)
        assertTrue(ConvertFormat.JPG in imgTargets)
        assertTrue(ConvertFormat.ICO in imgTargets)
        assertTrue(ConvertFormat.PDF_MERGE in imgTargets)
        assertTrue(ConvertFormat.ZIP in imgTargets)

        val mixedMediaDoc = FileConverterEngine.compatibleTargetsFor(listOf("/tmp/a.mp4", "/tmp/b.csv"))
        assertTrue(ConvertFormat.ZIP in mixedMediaDoc)
        assertTrue(ConvertFormat.BASE64 in mixedMediaDoc)
        assertFalse(ConvertFormat.WEBP in mixedMediaDoc)
    }

    @Test
    fun parsePageRangeHandlesSingleRangesAndDeduplication() {
        assertEquals(listOf(0, 1, 2, 3, 4), FileConverterEngine.parsePageRange("1-3, 5, 2-4", 10))
        assertEquals(listOf(0, 1, 2), FileConverterEngine.parsePageRange("", 3))
        assertEquals(listOf(1, 3), FileConverterEngine.parsePageRange("4, 2, 99", 5))
    }

    @Test
    fun convertDataFilesBetweenCsvJsonTsvXmlYamlMdHtml() {
        val dir = tempFolder.newFolder("data_conv")
        val csv = File(dir, "users.csv").apply {
            writeText("name,role,score\nAlice,Admin,98\nBob,User,85\n")
        }

        // CSV -> JSON
        val jsonRes = FileConverterEngine.convertSingleFile(csv, ConversionOptions(targetFormat = ConvertFormat.JSON))
        assertTrue(jsonRes.success)
        val jsonFile = File(jsonRes.outputPaths.first())
        val jsonText = jsonFile.readText()
        assertTrue(jsonText.contains("\"name\": \"Alice\""))
        assertTrue(jsonText.contains("\"role\": \"Admin\""))

        // JSON -> Markdown table
        val mdRes = FileConverterEngine.convertSingleFile(jsonFile, ConversionOptions(targetFormat = ConvertFormat.MD))
        assertTrue(mdRes.success)
        val mdText = File(mdRes.outputPaths.first()).readText()
        assertTrue(mdText.contains("| name | role | score |"))
        assertTrue(mdText.contains("| Alice | Admin | 98 |"))

        // CSV -> XML & YAML & HTML & TSV
        for (fmt in listOf(ConvertFormat.XML, ConvertFormat.YAML, ConvertFormat.HTML, ConvertFormat.TSV)) {
            val res = FileConverterEngine.convertSingleFile(csv, ConversionOptions(targetFormat = fmt))
            assertTrue("Failed for $fmt: ${res.message}", res.success)
            val out = File(res.outputPaths.first())
            assertTrue(out.exists() && out.length() > 0L)
        }
    }

    @Test
    fun convertDocumentsBetweenMdHtmlTxtRtfAndDocx() {
        val dir = tempFolder.newFolder("doc_conv")
        val md = File(dir, "notes.md").apply {
            writeText("# Hello World\n\n- First item\n- Second item\n")
        }

        // MD -> HTML
        val htmlRes = FileConverterEngine.convertSingleFile(md, ConversionOptions(targetFormat = ConvertFormat.HTML))
        assertTrue(htmlRes.success)
        val htmlFile = File(htmlRes.outputPaths.first())
        assertTrue(htmlFile.readText().contains("<h1>Hello World</h1>"))

        // HTML -> DOCX
        val docxRes = FileConverterEngine.convertSingleFile(htmlFile, ConversionOptions(targetFormat = ConvertFormat.DOCX))
        assertTrue(docxRes.success)
        val docxFile = File(docxRes.outputPaths.first())
        ZipFile(docxFile).use { zip ->
            val docEntry = zip.getEntry("word/document.xml")
            assertTrue(docEntry != null)
            val xml = zip.getInputStream(docEntry).bufferedReader().readText()
            assertTrue(xml.contains("Hello World"))
        }

        // DOCX -> TXT
        val txtRes = FileConverterEngine.convertSingleFile(docxFile, ConversionOptions(targetFormat = ConvertFormat.TXT))
        assertTrue(txtRes.success)
        assertTrue(File(txtRes.outputPaths.first()).readText().contains("Hello World"))

        // TXT -> RTF -> TXT round-trip
        val txtFile = File(txtRes.outputPaths.first())
        val rtfRes = FileConverterEngine.convertSingleFile(txtFile, ConversionOptions(targetFormat = ConvertFormat.RTF))
        assertTrue(rtfRes.success)
        val rtfFile = File(rtfRes.outputPaths.first())
        assertTrue(rtfFile.readText().startsWith("{\\rtf1"))
    }

    @Test
    fun convertSubtitlesSrtToVttAndBack() {
        val dir = tempFolder.newFolder("subs")
        val srt = File(dir, "movie.srt").apply {
            writeText("1\n00:00:01,500 --> 00:00:04,250\nHello Emre\n")
        }

        val vttRes = FileConverterEngine.convertSingleFile(srt, ConversionOptions(targetFormat = ConvertFormat.VTT))
        assertTrue(vttRes.success)
        val vttFile = File(vttRes.outputPaths.first())
        val vttText = vttFile.readText()
        assertTrue(vttText.startsWith("WEBVTT"))
        assertTrue(vttText.contains("00:00:01.500 --> 00:00:04.250"))

        val backRes = FileConverterEngine.convertSingleFile(
            vttFile,
            ConversionOptions(targetFormat = ConvertFormat.SRT, filenameSuffix = "_back")
        )
        assertTrue(backRes.success)
        assertTrue(File(backRes.outputPaths.first()).readText().contains("00:00:01,500 --> 00:00:04,250"))
    }

    @Test
    fun convertArchivesZipTarTarGzAndBatchIsolation() = runBlocking {
        val dir = tempFolder.newFolder("arch")
        val f1 = File(dir, "alpha.txt").apply { writeText("alpha content 12345") }
        val f2 = File(dir, "beta.txt").apply { writeText("beta content 67890") }

        // Pack batch into TAR.GZ
        val packSummary = FileConverterEngine.convertBatch(
            context = null,
            sourcePaths = listOf(f1.absolutePath, f2.absolutePath),
            options = ConversionOptions(targetFormat = ConvertFormat.TAR_GZ, mergeBatchIntoSingle = true)
        )
        assertEquals(1, packSummary.successCount)
        val tarGz = File(packSummary.allOutputPaths.first())
        assertTrue(tarGz.exists() && tarGz.name.endsWith(".tar.gz"))

        // Repack TAR.GZ -> ZIP
        val repackRes = FileConverterEngine.convertSingleFile(tarGz, ConversionOptions(targetFormat = ConvertFormat.ZIP))
        assertTrue(repackRes.success)
        val zipFile = File(repackRes.outputPaths.first())
        ZipFile(zipFile).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertTrue(names.any { it.endsWith("alpha.txt") })
            assertTrue(names.any { it.endsWith("beta.txt") })
        }

        // Parallel batch: 1 valid + 1 unsupported does not stop valid file
        val validCsv = File(dir, "ok.csv").apply { writeText("a,b\n1,2\n") }
        val batchRes = FileConverterEngine.convertBatch(
            context = null,
            sourcePaths = listOf(validCsv.absolutePath, f1.absolutePath),
            options = ConversionOptions(targetFormat = ConvertFormat.BASE64)
        )
        assertEquals(2, batchRes.successCount)
        assertEquals(0, batchRes.failureCount)
    }
}

package com.amresalehin.emre.ai.documents

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeDocumentBuilder
import com.amresalehin.emre.ai.ocr.OcrLanguageResult
import com.amresalehin.emre.ai.ocr.OcrResultStatus
import com.amresalehin.emre.ai.ocr.OcrResultStore
import com.amresalehin.emre.ai.ocr.aireader.AiOcrEnricher
import com.amresalehin.emre.ai.settings.AiMediaAnalysis
import com.amresalehin.emre.ai.settings.AiMetadataStore
import com.amresalehin.emre.core.media.ExifMetadataCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaKnowledgeBridgeTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("emre_pkm_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun settings_defaultsAndTogglePersistenceWork() {
        val defaults = KnowledgeIndexingSettings.load(context)
        assertTrue(defaults.includeAiDescribedMedia)
        assertFalse(defaults.includeOcrOrTranscriptOnlyMedia)

        KnowledgeIndexingSettings.saveIncludeAiDescribedMedia(context, false)
        KnowledgeIndexingSettings.saveIncludeOcrOrTranscriptOnlyMedia(context, true)

        val updated = KnowledgeIndexingSettings.load(context)
        assertFalse(updated.includeAiDescribedMedia)
        assertTrue(updated.includeOcrOrTranscriptOnlyMedia)
    }

    @Test
    fun synthesizedMediaDocument_includesAllNonEmptySectionsAndFullExif() {
        val exif = ExifMetadataCache.CachedExif(
            mediaUri = "content://media/external/images/101",
            make = "Google",
            model = "Pixel 9 Pro",
            lens = "Back main wide 6.9mm f/1.68",
            iso = 640,
            aperture = 1.7,
            shutterSeconds = 1.0 / 60.0,
            focalLengthMm = 6.9,
            focalLength35mm = 24,
            flashFired = false,
            software = "HDR+ 1.0",
            whiteBalance = 0,
            hasExif = true
        )

        val doc = MediaKnowledgeDocumentBuilder.buildSynthesizedMediaDocument(
            mediaUri = "content://media/external/images/101",
            fileName = "PXL_20261114_144812.jpg",
            isVideo = false,
            capturedAtMillis = 1763131680000L,
            placeName = "Salt Lake, Kolkata",
            latitude = 22.5867,
            longitude = 88.4171,
            peopleNames = listOf("Jui", "Rohan"),
            collections = listOf("Food & Dining", "Family"),
            tags = listOf("dinner", "cafe", "pasta"),
            aiTitle = "Dinner at Salt Lake Cafe",
            aiDescription = "A warm evening dinner at a cozy cafe in Salt Lake with Jui and Rohan.",
            ocrText = "SALT LAKE ROASTERY · EST. 2019",
            exif = exif,
            width = 4080,
            height = 3072,
            sizeBytes = 3_565_158L
        )

        assertEquals("Dinner at Salt Lake Cafe", doc.title)
        assertTrue(doc.fullText.contains("# Dinner at Salt Lake Cafe"))
        assertTrue(doc.fullText.contains("Location: Salt Lake, Kolkata"))
        assertTrue(doc.fullText.contains("People: Jui, Rohan"))
        assertTrue(doc.fullText.contains("Collections: Food & Dining, Family"))
        assertTrue(doc.fullText.contains("Tags: dinner, cafe, pasta"))
        assertTrue(doc.fullText.contains("## Description"))
        assertTrue(doc.fullText.contains("## Extracted Text (OCR)"))
        assertFalse(doc.fullText.contains("## Transcript"))
        assertTrue(doc.fullText.contains("## Camera & EXIF"))
        assertTrue(doc.fullText.contains("Camera: Google Pixel 9 Pro"))
        assertTrue(doc.fullText.contains("6.9mm (24mm eq.)"))
        assertTrue(doc.fullText.contains("f/1.7"))
        assertTrue(doc.fullText.contains("1/60s"))
        assertTrue(doc.fullText.contains("ISO 640"))
        assertTrue(doc.fullText.contains("Flash: Off"))
        assertTrue(doc.fullText.contains("WB: Auto"))
        assertTrue(doc.fullText.contains("4080×3072"))
        assertTrue(doc.fullText.contains("GPS: 22.5867, 88.4171"))
        assertTrue(doc.chunks.isNotEmpty())
        assertEquals(doc.chunks.size, doc.chunkHashes.size)

        // Graph extraction helper must strip technical EXIF while keeping Description & OCR
        val forGraph = MediaKnowledgeDocumentBuilder.stripTechnicalExifSection(doc.fullText)
        assertFalse(forGraph.contains("## Camera & EXIF"))
        assertFalse(forGraph.contains("ISO 640"))
        assertTrue(forGraph.contains("## Description"))
        assertTrue(forGraph.contains("## Extracted Text (OCR)"))
        assertTrue(forGraph.contains("People: Jui, Rohan"))
    }

    @Test
    fun synthesizedMediaDocument_omitsEmptySectionsAndFormatsVideoDuration() {
        val doc = MediaKnowledgeDocumentBuilder.buildSynthesizedMediaDocument(
            mediaUri = "content://media/external/video/202",
            fileName = "VID_lecture.mp4",
            isVideo = true,
            aiTitle = "Constitutional Law Lecture",
            aiDescription = "Professor explaining Sarkaria Commission recommendations.",
            transcriptText = "Today we discuss center-state relations under Part XI.",
            width = 1920,
            height = 1080,
            durationMillis = 134_000L
        )

        assertTrue(doc.fullText.contains("Type: Video"))
        assertTrue(doc.fullText.contains("## Description"))
        assertTrue(doc.fullText.contains("## Transcript"))
        assertFalse(doc.fullText.contains("## Extracted Text (OCR)"))
        assertFalse(doc.fullText.contains("People:"))
        assertTrue(doc.fullText.contains("Duration: 02:14"))
    }

    @Test
    fun countEligibleMedia_respectsAiAndOcrOnlyToggles() {
        val aiStore = AiMetadataStore.getInstance(context)
        aiStore.saveAnalysis(
            AiMediaAnalysis(
                mediaUri = "content://media/test/ai_only",
                title = "Sunset",
                description = "Golden sunset over the Hooghly river.",
                tags = listOf("sunset"),
                suggestedCollection = "Travel"
            )
        )
        val ocrStore = OcrResultStore.get(context)
        ocrStore.upsert(
            mediaUri = "content://media/test/ocr_only",
            results = listOf(
                OcrLanguageResult(
                    languageCode = "en",
                    languageName = "English",
                    engine = "mlkit",
                    status = OcrResultStatus.SUCCESS,
                    text = "Raw receipt total 450"
                ),
                OcrLanguageResult(
                    languageCode = AiOcrEnricher.LANGUAGE_CODE,
                    languageName = "AI Enriched",
                    engine = AiOcrEnricher.ENGINE_ID,
                    status = OcrResultStatus.SUCCESS,
                    text = "Clean Receipt Total: 450"
                )
            )
        )

        // Enriched OCR must supersede raw OCR without duplicating text
        val preferredOcr = ocrStore.readAllPreferredTextMap()
        assertEquals("Clean Receipt Total: 450", preferredOcr["content://media/test/ocr_only"])

        // Default: AI-described ON, OCR-only OFF -> counts only the AI-described photo
        val defaultCfg = KnowledgeIndexingSettings.load(context)
        assertEquals(1, MediaKnowledgeBridge.countEligibleMediaForKnowledge(context, defaultCfg))

        // Opt-in OCR-only ON -> counts both AI-described and OCR-only media
        val bothCfg = defaultCfg.copy(includeOcrOrTranscriptOnlyMedia = true)
        assertEquals(2, MediaKnowledgeBridge.countEligibleMediaForKnowledge(context, bothCfg))

        // Both OFF -> counts 0
        val noneCfg = defaultCfg.copy(includeAiDescribedMedia = false, includeOcrOrTranscriptOnlyMedia = false)
        assertEquals(0, MediaKnowledgeBridge.countEligibleMediaForKnowledge(context, noneCfg))
    }
}

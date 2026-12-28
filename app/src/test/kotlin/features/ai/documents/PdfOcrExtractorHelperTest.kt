package com.amresalehin.emre.ai.documents

import com.amresalehin.emre.ai.ocr.MlKitLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfOcrExtractorHelperTest {

    @Test
    fun shouldFallbackToPdfOcr_triggersBelowThreshold() {
        assertTrue(PdfOcrExtractor.shouldFallbackToPdfOcr(""))
        assertTrue(PdfOcrExtractor.shouldFallbackToPdfOcr("   \n\t  "))
        assertTrue(PdfOcrExtractor.shouldFallbackToPdfOcr("a".repeat(PdfOcrExtractor.MIN_EMBEDDED_TEXT_CHARS - 1)))
    }

    @Test
    fun shouldFallbackToPdfOcr_skipsAtOrAboveThreshold() {
        val exact = "a".repeat(PdfOcrExtractor.MIN_EMBEDDED_TEXT_CHARS)
        assertFalse(PdfOcrExtractor.shouldFallbackToPdfOcr(exact))
        assertFalse(
            PdfOcrExtractor.shouldFallbackToPdfOcr(
                "This PDF already has a complete embedded text layer that can be copied immediately."
            )
        )
    }

    @Test
    fun suggestedTxtFileName_handlesPdfExtensionsAndEdgeCases() {
        assertEquals("report_extracted.txt", PdfOcrExtractor.suggestedTxtFileName("report.pdf"))
        assertEquals("SCAN_01_extracted.txt", PdfOcrExtractor.suggestedTxtFileName("SCAN_01.PDF"))
        assertEquals("notes.v2_extracted.txt", PdfOcrExtractor.suggestedTxtFileName("notes.v2.pdf"))
        assertEquals("handout_extracted.txt", PdfOcrExtractor.suggestedTxtFileName("handout"))
        assertEquals("extracted_text.txt", PdfOcrExtractor.suggestedTxtFileName("   "))
        assertEquals("extracted_text.txt", PdfOcrExtractor.suggestedTxtFileName(".pdf"))
    }

    @Test
    fun countWords_handlesMultilineAndPageMarkers() {
        assertEquals(0, PdfOcrExtractor.countWords(""))
        assertEquals(0, PdfOcrExtractor.countWords("   \n\t "))
        assertEquals(6, PdfOcrExtractor.countWords("[Page 1]\nHello world\n\nfrom Emre"))
    }

    @Test
    fun formatExtractionSummary_formatsEmbeddedAndOcrModes() {
        val embedded = PdfTextExtractionResult(
            text = "First sentence of an embedded PDF document.",
            usedOcr = false,
            pageCount = 1,
            language = MlKitLanguage.LATIN
        )
        assertEquals("Embedded text · 1 page · 7 words", PdfOcrExtractor.formatExtractionSummary(embedded))

        val ocrDevanagari = PdfTextExtractionResult(
            text = "नमस्ते",
            usedOcr = true,
            pageCount = 4,
            language = MlKitLanguage.DEVANAGARI
        )
        assertEquals("OCR (Devanagari) · 4 pages · 1 word", PdfOcrExtractor.formatExtractionSummary(ocrDevanagari))

        val unknownPages = PdfTextExtractionResult(
            text = "Scanned line",
            usedOcr = true,
            pageCount = 0,
            language = MlKitLanguage.LATIN
        )
        assertEquals("OCR (Latin) · 2 words", PdfOcrExtractor.formatExtractionSummary(unknownPages))
    }
}

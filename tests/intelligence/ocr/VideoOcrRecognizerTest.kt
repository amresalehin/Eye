package com.amresalehin.emregallery.intelligence.ocr

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadOcrEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoOcrRecognizerTest {

    @Test
    fun samplingPolicy_handlesZeroShortMediumAndLongDurations() {
        assertEquals(listOf(500_000L), VideoOcrFrameSamplingPolicy.sampleTimestampsMicros(0L))
        assertEquals(listOf(750_000L), VideoOcrFrameSamplingPolicy.sampleTimestampsMicros(1_500L))

        val tenSec = VideoOcrFrameSamplingPolicy.sampleTimestampsMicros(10_000L)
        assertTrue("Expected multiple frames for 10s video", tenSec.size in 2..VideoOcrFrameSamplingPolicy.MAX_SAMPLED_FRAMES)
        assertTrue("Expected ascending timestamps", tenSec == tenSec.sorted())
        assertTrue("Should avoid exact 0ms fade-in", tenSec.first() > 0L)
        assertTrue("Should avoid exact end fade-out", tenSec.last() < 10_000_000L)

        val longVideo = VideoOcrFrameSamplingPolicy.sampleTimestampsMicros(600_000L)
        assertTrue("Long videos must produce samples", longVideo.isNotEmpty())
        assertTrue(
            "Long-video sampling must respect the configured frame ceiling",
            longVideo.size <= VideoOcrFrameSamplingPolicy.MAX_SAMPLED_FRAMES
        )
        assertEquals("Long-video timestamps must be ordered", longVideo, longVideo.sorted())

        val deepReadBudget = VideoOcrFrameSamplingPolicy.sampleTimestampsMicros(
            durationMillis = 600_000L,
            maxFrames = VideoOcrFrameSamplingPolicy.MAX_DEEP_READ_FRAMES
        )
        assertEquals(VideoOcrFrameSamplingPolicy.MAX_DEEP_READ_FRAMES, deepReadBudget.size)
    }

    @Test
    fun textMerger_deduplicatesRepeatedLinesAndExpandsProgressiveCaptions() {
        val merged = VideoOcrTextMerger.mergeFrameTexts(
            listOf(
                "Invoice #1042\nTotal: $49.00",
                "  invoice #1042 \nTotal: $49.00!",
                "Thank you",
                "Thank you for shopping with us",
                "   ",
                "Total: $49.00"
            )
        )
        assertEquals(
            "Invoice #1042\nTotal: $49.00\nThank you for shopping with us",
            merged
        )
    }

    @Test
    fun mergeLanguageResults_aggregatesSuccessEmptyAndFailedPerLanguage() {
        val slots = VideoOcrRecognizer.resolveExpectedSlots(
            engine = OcrEngine.GOOGLE_ML_KIT,
            languageCodes = listOf("latin", "devanagari")
        )
        val merged = VideoOcrRecognizer.mergeLanguageResults(
            expectedSlots = slots,
            perFrameResults = listOf(
                listOf(
                    OcrLanguageResult("latin", "Latin", "google_mlkit", OcrResultStatus.SUCCESS, text = "Hello World"),
                    OcrLanguageResult("devanagari", "Devanagari", "google_mlkit", OcrResultStatus.EMPTY)
                ),
                listOf(
                    OcrLanguageResult("latin", "Latin", "google_mlkit", OcrResultStatus.SUCCESS, text = "Hello World\nLine 2"),
                    OcrLanguageResult("devanagari", "Devanagari", "google_mlkit", OcrResultStatus.FAILED, errorMessage = "transient")
                )
            )
        )
        val latin = merged.first { it.languageCode == "latin" }
        val devanagari = merged.first { it.languageCode == "devanagari" }
        assertEquals(OcrResultStatus.SUCCESS, latin.status)
        assertEquals("Hello World\nLine 2", latin.text)
        assertEquals(OcrResultStatus.EMPTY, devanagari.status)
        assertEquals("", devanagari.text)
    }

    @Test
    fun mergeLanguageResults_returnsFailedWhenAllFramesFail() {
        val slots = VideoOcrRecognizer.resolveExpectedSlots(
            engine = OcrEngine.DEEP_READ_VLM,
            languageCodes = listOf(DeepReadOcrEngine.LANGUAGE_CODE),
            deepReadModel = DeepReadModel.DEFAULT
        )
        val merged = VideoOcrRecognizer.mergeLanguageResults(
            expectedSlots = slots,
            perFrameResults = listOf(
                listOf(
                    OcrLanguageResult(
                        languageCode = DeepReadOcrEngine.LANGUAGE_CODE,
                        languageName = "Deep Read (${DeepReadModel.DEFAULT.shortName})",
                        engine = DeepReadOcrEngine.ENGINE_ID,
                        status = OcrResultStatus.FAILED,
                        errorMessage = "Model not installed",
                        modelId = DeepReadModel.DEFAULT.id
                    )
                )
            )
        )
        assertEquals(1, merged.size)
        assertEquals(OcrResultStatus.FAILED, merged.first().status)
        assertEquals("Model not installed", merged.first().errorMessage)
    }

    @Test
    fun ocrIndexingSettings_videoOcrDefaultsToTrueAndPersistsToggle() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(OcrIndexingSettings.isVideoOcrEnabled(context))
        OcrIndexingSettings.setVideoOcrEnabled(context, false)
        assertFalse(OcrIndexingSettings.isVideoOcrEnabled(context))
        OcrIndexingSettings.setVideoOcrEnabled(context, true)
        assertTrue(OcrIndexingSettings.isVideoOcrEnabled(context))
    }

    @Test
    fun textMerger_keepsShortDistinctLinesAndMergeLanguageResultsRetainsBestBoxes() {
        val merged = VideoOcrTextMerger.mergeFrameTexts(
            listOf("Date: 2026-12-19 Invoice", "2026")
        )
        assertEquals("Date: 2026-12-19 Invoice\n2026", merged)

        val slots = VideoOcrRecognizer.resolveExpectedSlots(
            engine = OcrEngine.GOOGLE_ML_KIT,
            languageCodes = listOf("latin")
        )
        val box = OcrTextBox(
            text = "Hello",
            points = listOf(OcrPoint(0.1f, 0.1f), OcrPoint(0.5f, 0.1f), OcrPoint(0.5f, 0.2f), OcrPoint(0.1f, 0.2f))
        )
        val result = VideoOcrRecognizer.mergeLanguageResults(
            expectedSlots = slots,
            perFrameResults = listOf(
                listOf(OcrLanguageResult("latin", "Latin", "google_mlkit", OcrResultStatus.SUCCESS, text = "Hello", boxes = listOf(box)))
            )
        )
        assertEquals(1, result.first().boxes.size)
    }
}

package com.amresalehin.emregallery.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OcrBackgroundSchedulerTest {

    @Test
    fun backgroundConstraintsRequireChargingIdleAndHealthyBattery() {
        val constraints = OcrBackgroundScheduler.buildConstraints()
        assertTrue(constraints.requiresCharging())
        assertTrue(constraints.requiresDeviceIdle())
        assertTrue(constraints.requiresBatteryNotLow())
    }

    @Test
    fun periodicAndCatchUpRequestsCarryExpectedTags() {
        val periodic = OcrBackgroundScheduler.buildPeriodicRequest(repeatIntervalHours = 6L, maxItemsPerRun = 40)
        assertNotNull(periodic.id)
        assertTrue(periodic.tags.contains(OcrBackgroundScheduler.WORK_TAG))

        val catchUp = OcrBackgroundScheduler.buildIdleCatchUpRequest(maxItemsPerRun = 25)
        assertNotNull(catchUp.id)
        assertTrue(catchUp.tags.contains(OcrBackgroundScheduler.WORK_TAG))
    }

    @Test
    fun workerResolvesPartitionCorrectlyAcrossAllThreeEngines() {
        val pp = OcrBackgroundWorker.resolvePartition(
            engineId = "pp_ocrv5",
            tesseractModelId = "fast",
            tesseractLanguages = setOf("eng"),
            mlKitLanguages = setOf("latin"),
            ppOcrPacks = setOf("latin", "bengali")
        )
        assertEquals(PpOcrV5Engine.ENGINE_ID, pp.engineId)
        assertEquals(PpOcrV5Engine.MODEL_ID, pp.modelId)
        assertEquals(listOf("latin", "bengali"), pp.codes)

        val ml = OcrBackgroundWorker.resolvePartition(
            engineId = "google_mlkit",
            tesseractModelId = "best",
            tesseractLanguages = setOf("eng"),
            mlKitLanguages = setOf("latin", "devanagari"),
            ppOcrPacks = setOf("latin")
        )
        assertEquals("google_mlkit", ml.engineId)
        assertEquals("", ml.modelId)
        assertEquals(listOf("latin", "devanagari"), ml.codes)

        val tess = OcrBackgroundWorker.resolvePartition(
            engineId = "tesseract",
            tesseractModelId = "best",
            tesseractLanguages = setOf("eng", "ben"),
            mlKitLanguages = setOf("latin"),
            ppOcrPacks = setOf("latin")
        )
        assertEquals("tesseract", tess.engineId)
        assertEquals("best", tess.modelId)
        assertEquals(listOf("eng", "ben"), tess.codes)
    }
}

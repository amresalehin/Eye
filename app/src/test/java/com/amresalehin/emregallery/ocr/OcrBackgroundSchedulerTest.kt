package com.amresalehin.emregallery.ocr

import com.amresalehin.emregallery.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.ocr.vlm.DeepReadOcrEngine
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
    fun periodicAndCatchUpRequestsEnforceChargingAndIdleConstraints() {
        val periodic = OcrBackgroundScheduler.buildPeriodicRequest(repeatIntervalHours = 6L, maxItemsPerRun = 40)
        assertNotNull(periodic.id)
        assertTrue(periodic.tags.contains(OcrBackgroundScheduler.WORK_TAG))
        assertTrue(periodic.workSpec.constraints.requiresCharging())
        assertTrue(periodic.workSpec.constraints.requiresDeviceIdle())

        val catchUp = OcrBackgroundScheduler.buildIdleCatchUpRequest(maxItemsPerRun = 25)
        assertNotNull(catchUp.id)
        assertTrue(catchUp.tags.contains(OcrBackgroundScheduler.WORK_TAG))
        assertTrue(catchUp.workSpec.constraints.requiresCharging())
        assertTrue(catchUp.workSpec.constraints.requiresDeviceIdle())
    }

    @Test
    fun workerResolvesPartitionCorrectlyAcrossAllEnginesIncludingSelectedDeepReadModel() {
        val pp = OcrBackgroundWorker.resolvePartition(
            engineId = "pp_ocrv5",
            tesseractModelId = "fast",
            tesseractLanguages = setOf("eng"),
            mlKitLanguages = setOf("latin"),
            ppOcrPacks = setOf("latin", "devanagari")
        )
        assertEquals(PpOcrV5Engine.ENGINE_ID, pp.engineId)
        assertEquals(PpOcrV5Engine.MODEL_ID, pp.modelId)
        assertEquals(listOf("latin", "devanagari"), pp.codes)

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

        val deepRead = OcrBackgroundWorker.resolvePartition(
            engineId = DeepReadOcrEngine.ENGINE_ID,
            tesseractModelId = "fast",
            tesseractLanguages = setOf("eng"),
            mlKitLanguages = setOf("latin"),
            ppOcrPacks = setOf("latin"),
            deepReadModelId = DeepReadModel.QWEN3_VL_2B.id
        )
        assertEquals(DeepReadOcrEngine.ENGINE_ID, deepRead.engineId)
        assertEquals(DeepReadModel.QWEN3_VL_2B.id, deepRead.modelId)
        assertEquals(listOf(DeepReadOcrEngine.LANGUAGE_CODE), deepRead.codes)
    }
}

package com.amresalehin.emregallery.people.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import com.amresalehin.emregallery.people.engine.*

class FacePipelineAndStoreTest {

    @Test
    fun l2Normalize_producesUnitLengthVector() {
        val raw = floatArrayOf(3f, 4f, 0f)
        val norm = YoloFacePipeline.l2Normalize(raw)
        assertEquals(0.6f, norm[0], 1e-5f)
        assertEquals(0.8f, norm[1], 1e-5f)
        assertEquals(0.0f, norm[2], 1e-5f)
    }

    @Test
    fun greedyNms_suppressesOverlappingLowerConfidenceBoxes() {
        val high = RawFaceDetection(0.1f, 0.1f, 0.5f, 0.5f, score = 0.95f)
        val dup = RawFaceDetection(0.12f, 0.12f, 0.51f, 0.51f, score = 0.70f)
        val other = RawFaceDetection(0.6f, 0.6f, 0.9f, 0.9f, score = 0.85f)

        val kept = YoloFacePipeline.greedyNms(listOf(dup, other, high), iouThreshold = 0.4f)
        assertEquals(2, kept.size)
        assertTrue(kept.any { abs(it.score - 0.95f) < 1e-4f })
        assertTrue(kept.any { abs(it.score - 0.85f) < 1e-4f })
    }

    @Test
    fun engineRegistry_supportsBothYoloAndBuffalo() {
        FaceEngineRegistry.register(YoloFaceEngineFactory)
        FaceEngineRegistry.register(BuffaloLFaceEngineFactory)

        assertEquals(YoloFaceEngineFactory, FaceEngineRegistry.getFactory(YoloFaceConstants.ENGINE_ID))
        assertEquals(BuffaloLFaceEngineFactory, FaceEngineRegistry.getFactory(BuffaloLFaceEngine.ENGINE_ID))
        assertFalse(YoloFaceConstants.ENGINE_ID == BuffaloLFaceEngine.ENGINE_ID)
    }

    @Test
    fun flattenFloatOutput_flattensNested3DArrayWithoutBoxing() {
        val nested = arrayOf(
            arrayOf(floatArrayOf(1f, 2f, 3f), floatArrayOf(4f, 5f, 6f))
        )
        val flat = YoloFacePipeline.flattenFloatOutput(nested)!!
        assertEquals(6, flat.size)
        for (i in 0 until 6) {
            assertEquals((i + 1).toFloat(), flat[i], 1e-6f)
        }
    }
}

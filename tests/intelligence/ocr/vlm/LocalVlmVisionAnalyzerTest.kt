package com.amresalehin.emregallery.intelligence.ocr.vlm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalVlmVisionAnalyzerTest {

    @Test
    fun recognizesOnDeviceDeepReadEndpoints() {
        assertTrue(LocalVlmVisionAnalyzer.isOnDeviceEndpoint("ondevice://deepread/lfm2_5_vl_450m_q4_0"))
        assertFalse(LocalVlmVisionAnalyzer.isOnDeviceEndpoint("https://api.openai.com/v1"))
        assertEquals(
            DeepReadModel.LFM2_5_VL_450M,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/lfm2_5_vl_450m_q4_0", "")
        )
        assertEquals(
            DeepReadModel.FLORENCE2_BASE_FT,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/microsoft_florence2_base_ft_int8", "")
        )
        assertEquals(
            DeepReadModel.FLORENCE2_LARGE_FT,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/microsoft_florence2_large_ft_int8", "")
        )
        assertEquals(
            DeepReadModel.SMOLVLM2_256M,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/smolvlm2_256m_video_instruct_q8_0", "")
        )
        assertEquals(
            DeepReadModel.SMOLVLM2_500M,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/smolvlm2_500m_video_instruct_q8_0", "")
        )
        assertEquals(
            DeepReadModel.QWEN3_0_6B_VISUAL,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/qwen3_0_6b_visual_q4_k_m", "")
        )
        assertEquals(
            DeepReadModel.QWEN3_5_0_8B_Q4_0,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/qwen3_5_0_8b_q4_0", "")
        )
        assertEquals(
            DeepReadModel.QWEN3_5_0_8B,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/qwen3_5_0_8b_q4_k_m", "")
        )
        assertEquals(
            DeepReadModel.QWEN3_5_0_8B_Q8_0,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/qwen3_5_0_8b_q8_0", "")
        )
        assertEquals(
            DeepReadModel.INTERNVL3_5_1B,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/internvl3_5_1b_q4_k_m", "")
        )
        assertEquals(
            DeepReadModel.QWEN3_VL_2B,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/qwen3_vl_2b_instruct_q4_k_m", "")
        )
        assertEquals(
            DeepReadModel.SMOLVLM2_2_2B,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/smolvlm2_2_2b_instruct_q4_k_m", "")
        )
        assertEquals(
            DeepReadModel.PHI4_MULTIMODAL,
            LocalVlmVisionAnalyzer.resolveModel("ondevice://deepread/microsoft_phi4_multimodal_q4_k_m", "")
        )

        val expectedGeneralVision = listOf(
            DeepReadModel.LFM2_5_VL_450M,
            DeepReadModel.FLORENCE2_BASE_FT,
            DeepReadModel.SMOLVLM2_256M,
            DeepReadModel.SMOLVLM2_500M,
            DeepReadModel.QWEN3_0_6B_VISUAL,
            DeepReadModel.QWEN3_5_0_8B_Q4_0,
            DeepReadModel.QWEN3_5_0_8B,
            DeepReadModel.INTERNVL3_5_1B,
            DeepReadModel.FLORENCE2_LARGE_FT,
            DeepReadModel.QWEN3_5_0_8B_Q8_0,
            DeepReadModel.QWEN3_VL_2B,
            DeepReadModel.SMOLVLM2_2_2B,
            DeepReadModel.PHI4_MULTIMODAL
        )
        assertTrue(DeepReadModel.GENERAL_VISION_PRIORITY.containsAll(expectedGeneralVision))
        expectedGeneralVision.forEach { model ->
            assertTrue("${model.name} should support general vision", model.supportsGeneralVision)
            assertFalse("${model.name} should not be in OCR_ONLY_MODELS", model in DeepReadModel.OCR_ONLY_MODELS)
            assertTrue("${model.name} base URL must be HTTPS", model.defaultBaseUrl.startsWith("https://"))
            if (model.isOnnxFlorence2) {
                assertTrue("${model.name} should use .onnx files", model.ggufFileName.endsWith(".onnx"))
            } else {
                assertTrue("${model.name} gguf must end with .gguf", model.ggufFileName.endsWith(".gguf"))
                assertTrue("${model.name} mmproj must end with .gguf", model.mmprojFileName.endsWith(".gguf"))
            }
        }
    }

    @Test
    fun parsesStructuredJsonMetadataResponse() {
        val raw = """
            {
              "title": "Golden Sunset Over Beach",
              "description": "Warm orange sunset reflecting across calm ocean waves on a sandy shoreline.",
              "tags": ["sunset", "beach", "ocean", "golden hour"],
              "collections": ["Travel", "Nature & Landscapes"]
            }
        """.trimIndent()
        val parsed = LocalVlmVisionAnalyzer.parseLocalVisionResponse(
            mediaUri = "content://media/external/images/media/101",
            rawText = raw,
            modelUsed = DeepReadModel.LFM2_5_VL_450M.id
        )

        assertEquals("Golden Sunset Over Beach", parsed.title)
        assertTrue(parsed.description.contains("orange sunset"))
        assertTrue(parsed.tags.contains("Sunset"))
        assertTrue(parsed.tags.contains("Beach"))
        assertTrue(parsed.suggestedCollections.contains("Travel"))
        assertEquals(DeepReadModel.LFM2_5_VL_450M.id, parsed.modelUsed)
    }

    @Test
    fun fallsBackCleanlyOnKeyValueFormattedOutput() {
        val raw = """
            Title: Espresso Latte Art
            Description: A ceramic cup of latte with leaf foam art on a wooden cafe table.
            Tags: coffee, latte art, cafe, wooden table
            Albums: Food & Drinks, Coffee Shops
        """.trimIndent()
        val parsed = LocalVlmVisionAnalyzer.parseLocalVisionResponse(
            mediaUri = "content://media/external/images/media/102",
            rawText = raw,
            modelUsed = DeepReadModel.LFM2_5_VL_450M.id
        )

        assertEquals("Espresso Latte Art", parsed.title)
        assertTrue(parsed.description.contains("latte"))
        assertTrue(parsed.tags.contains("Coffee"))
        assertTrue(parsed.suggestedCollections.contains("Coffee Shops"))
    }

    @Test
    fun ignoresMarkdownFenceLinesWhenFallbackParsesMalformedJson() {
        val raw = """
            ```json
            {
              "title": "Mountain Lake View",
              "description": "Calm alpine lake reflecting snow-capped peaks under a clear sky.",
              "tags": ["mountain", "lake", "nature"]
        """.trimIndent()
        val parsed = LocalVlmVisionAnalyzer.parseLocalVisionResponse(
            mediaUri = "content://media/external/images/media/103",
            rawText = raw,
            modelUsed = DeepReadModel.LFM2_5_VL_450M.id
        )

        assertFalse(parsed.description.contains("```"))
        assertEquals("Mountain Lake View", parsed.title)
        assertTrue(parsed.description.contains("alpine lake"))
        assertTrue(parsed.tags.contains("Mountain"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFenceOnlyVisionOutput() {
        LocalVlmVisionAnalyzer.parseLocalVisionResponse(
            mediaUri = "content://media/external/images/media/104",
            rawText = "```json\n",
            modelUsed = DeepReadModel.LFM2_5_VL_450M.id
        )
    }
}

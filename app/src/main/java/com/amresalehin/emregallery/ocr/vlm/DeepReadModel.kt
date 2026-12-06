package com.amresalehin.emregallery.ocr.vlm

/**
 * Optional Tier-2 on-device Vision-Language Models (GGUF) for high-accuracy
 * document, table, formula, cursive handwriting extraction, and offline scene
 * descriptions/structured tagging via llama.cpp (`libmtmd`).
 */
enum class DeepReadModel(
    val id: String,
    val title: String,
    val shortName: String,
    val approxSizeLabel: String,
    val ggufFileName: String,
    val mmprojFileName: String,
    val defaultBaseUrl: String,
    val defaultPrompt: String,
    val description: String,
    val supportsGeneralVision: Boolean = false
) {
    SMOLVLM2_500M(
        id = "smolvlm2_500m_q4_k_m",
        title = "SmolVLM2 500M (Ultra-Light · Q4_K_M)",
        shortName = "SmolVLM2 500M",
        approxSizeLabel = "~400 MB",
        ggufFileName = "SmolVLM2-500M-Video-Instruct-Q4_K_M.gguf",
        mmprojFileName = "mmproj-SmolVLM2-500M-Video-Instruct-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/ggml-org/SmolVLM2-500M-Video-Instruct-GGUF/resolve/main",
        defaultPrompt = "Describe this image concisely and list any visible text.",
        description = "Ultra-lightweight 500M Apache-2.0 edge VLM (~400 MB total) for fast offline captions, structured tags, and fallback vision analysis on any Android phone.",
        supportsGeneralVision = true
    ),
    QWEN3_VL_2B(
        id = "qwen3_vl_2b_q4_k_m",
        title = "Qwen3-VL 2B Instruct (Best Offline · Q4_K_M)",
        shortName = "Qwen3-VL 2B",
        approxSizeLabel = "~1.5 GB",
        ggufFileName = "Qwen3VL-2B-Instruct-Q4_K_M.gguf",
        mmprojFileName = "mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/main",
        defaultPrompt = "Describe this image in detail and transcribe any visible text cleanly.",
        description = "High-quality 2B Apache-2.0 multilingual VLM (~1.5 GB total) with strong scene understanding, in-image text reading, and reliable structured JSON output.",
        supportsGeneralVision = true
    ),
    LFM2_5_VL_450M(
        id = "lfm2_5_vl_450m_q4_0",
        title = "LFM2.5-VL 450M (Lite · Q4_0)",
        shortName = "LFM2.5-VL 450M",
        approxSizeLabel = "~320 MB",
        ggufFileName = "LFM2.5-VL-450M-Q4_0.gguf",
        mmprojFileName = "mmproj-LFM2.5-VL-450m-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/LiquidAI/LFM2.5-VL-450M-GGUF/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown. Preserve reading order and layout without adding commentary.",
        description = "Ultra-lightweight 450M edge VLM (~320 MB total) for fast on-device document, screenshot, and note transcription on any Android phone.",
        supportsGeneralVision = true
    ),
    GLM_OCR_0_9B(
        id = "glm_ocr_0_9b_q4_k_m",
        title = "GLM-OCR 0.9B (Q8_0)",
        shortName = "GLM-OCR 0.9B",
        approxSizeLabel = "~1.4 GB",
        ggufFileName = "GLM-OCR-Q8_0.gguf",
        mmprojFileName = "mmproj-GLM-OCR-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/ggml-org/GLM-OCR-GGUF/resolve/main",
        defaultPrompt = "Text Recognition:",
        description = "Compact 0.9B VLM tuned for complex documents, multi-column layouts, tables, formulas, and cursive handwriting into clean Markdown.",
        supportsGeneralVision = false
    ),
    PADDLE_OCR_VL_1_6(
        id = "paddleocr_vl_1_6_q4_k_m",
        title = "PaddleOCR-VL 1.6 (F16)",
        shortName = "PaddleOCR-VL 1.6",
        approxSizeLabel = "~1.8 GB",
        ggufFileName = "PaddleOCR-VL-1.6-GGUF.gguf",
        mmprojFileName = "PaddleOCR-VL-1.6-GGUF-mmproj.gguf",
        defaultBaseUrl = "https://huggingface.co/PaddlePaddle/PaddleOCR-VL-1.6-GGUF/resolve/main",
        defaultPrompt = "OCR:",
        description = "0.9B multilingual document VLM for dense receipts, Indic/CJK mixed scripts, structured tables, and blurry book pages.",
        supportsGeneralVision = false
    );

    companion object {
        val DEFAULT: DeepReadModel = GLM_OCR_0_9B

        /** Preferred priority order when selecting an installed general-purpose offline VLM. */
        val GENERAL_VISION_PRIORITY: List<DeepReadModel> = listOf(
            QWEN3_VL_2B,
            SMOLVLM2_500M,
            LFM2_5_VL_450M
        )

        fun fromId(id: String?): DeepReadModel =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DEFAULT
    }
}

package com.amresalehin.emregallery.ocr.vlm

/**
 * Optional Tier-2 on-device Vision-Language Models (GGUF) for high-accuracy
 * document, table, formula, and cursive handwriting extraction via llama.cpp (`libmtmd`).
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
        description = "Compact 0.9B VLM tuned for complex documents, multi-column layouts, tables, formulas, and cursive handwriting into clean Markdown."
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
        description = "0.9B multilingual document VLM for dense receipts, Indic/CJK mixed scripts, structured tables, and blurry book pages."
    );

    companion object {
        val DEFAULT: DeepReadModel = GLM_OCR_0_9B
        val GENERAL_VISION_PRIORITY: List<DeepReadModel> = listOf(LFM2_5_VL_450M)

        fun fromId(id: String?): DeepReadModel =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DEFAULT
    }
}

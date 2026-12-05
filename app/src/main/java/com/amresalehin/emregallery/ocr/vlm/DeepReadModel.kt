package com.amresalehin.emregallery.ocr.vlm

/**
 * Optional Tier-2 on-device Vision-Language Models (GGUF Q4_K_M) for high-accuracy
 * document, table, formula, and cursive handwriting extraction via llama.cpp.
 */
enum class DeepReadModel(
    val id: String,
    val title: String,
    val shortName: String,
    val approxSizeLabel: String,
    val ggufFileName: String,
    val mmprojFileName: String,
    val defaultBaseUrl: String,
    val description: String
) {
    GLM_OCR_0_9B(
        id = "glm_ocr_0_9b_q4_k_m",
        title = "GLM-OCR 0.9B (Q4_K_M)",
        shortName = "GLM-OCR 0.9B",
        approxSizeLabel = "~800 MB",
        ggufFileName = "glm-ocr-0.9b-q4_k_m.gguf",
        mmprojFileName = "glm-ocr-0.9b-mmproj-f16.gguf",
        defaultBaseUrl = "https://huggingface.co/ggml-org/GLM-OCR-GGUF/resolve/main",
        description = "Compact 0.9B VLM tuned for complex documents, multi-column layouts, tables, formulas, and cursive handwriting into clean Markdown."
    ),
    PADDLE_OCR_VL_1_6(
        id = "paddleocr_vl_1_6_q4_k_m",
        title = "PaddleOCR-VL 1.6 (Q4_K_M)",
        shortName = "PaddleOCR-VL 1.6",
        approxSizeLabel = "~1.0 GB",
        ggufFileName = "paddleocr-vl-1.6-0.96b-q4_k_m.gguf",
        mmprojFileName = "paddleocr-vl-1.6-mmproj-f16.gguf",
        defaultBaseUrl = "https://huggingface.co/ggml-org/PaddleOCR-VL-1.6-GGUF/resolve/main",
        description = "0.96B multilingual document VLM for dense receipts, Indic/CJK mixed scripts, structured tables, and blurry book pages."
    );

    companion object {
        val DEFAULT: DeepReadModel = GLM_OCR_0_9B

        fun fromId(id: String?): DeepReadModel =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DEFAULT
    }
}

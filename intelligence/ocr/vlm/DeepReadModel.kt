package com.amresalehin.emregallery.intelligence.ocr.vlm

/**
 * Execution runtime used by an on-device Vision-Language Model.
 */
enum class LocalVlmRuntime {
    LLAMA_CPP,
    FLORENCE2_ONNX
}

/**
 * Optional Tier-2 on-device Vision-Language Models (GGUF via llama.cpp `libmtmd` or
 * quantized ONNX via ONNX Runtime) for high-accuracy document OCR, scene description,
 * tagging, and album suggestion.
 */
enum class DeepReadModel(
    val id: String,
    val title: String,
    val shortName: String,
    val compactName: String,
    val approxSizeLabel: String,
    val ggufFileName: String,
    val mmprojFileName: String,
    val defaultBaseUrl: String,
    val defaultPrompt: String,
    val description: String,
    val supportsGeneralVision: Boolean = false,
    val runtime: LocalVlmRuntime = LocalVlmRuntime.LLAMA_CPP
) {
    LFM2_5_VL_450M(
        id = "lfm2_5_vl_450m_q4_0",
        title = "LFM2.5-VL 450M (Lite · Q4_0)",
        shortName = "LFM2.5-VL 450M",
        compactName = "LFM2.5",
        approxSizeLabel = "~320 MB",
        ggufFileName = "LFM2.5-VL-450M-Q4_0.gguf",
        mmprojFileName = "mmproj-LFM2.5-VL-450m-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/LiquidAI/LFM2.5-VL-450M-GGUF/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown. Preserve reading order and layout without adding commentary.",
        description = "Ultra-lightweight 450M edge VLM (~320 MB total) for fast on-device document, screenshot, and note transcription on any Android phone.",
        supportsGeneralVision = true
    ),
    FLORENCE2_BASE_FT(
        id = "microsoft_florence2_base_ft_int8",
        title = "Florence-2 Base (Microsoft · INT8 ONNX)",
        shortName = "Florence-2 Base",
        compactName = "Florence-2 Base",
        approxSizeLabel = "~265 MB",
        ggufFileName = "vision_encoder_int8.onnx",
        mmprojFileName = "decoder_model_merged_int8.onnx",
        defaultBaseUrl = "https://huggingface.co/onnx-community/Florence-2-base-ft/resolve/main",
        defaultPrompt = "<MORE_DETAILED_CAPTION>",
        description = "Microsoft 0.23B vision-language model (~265 MB INT8 ONNX) running on ONNX Runtime for fast detailed captions, object tagging, and OCR.",
        supportsGeneralVision = true,
        runtime = LocalVlmRuntime.FLORENCE2_ONNX
    ),
    SMOLVLM2_256M(
        id = "smolvlm2_256m_video_instruct_q8_0",
        title = "SmolVLM2 256M (Ultra-Lite · Q8_0)",
        shortName = "SmolVLM2 256M",
        compactName = "SmolVLM2 256M",
        approxSizeLabel = "~265 MB",
        ggufFileName = "SmolVLM2-256M-Video-Instruct-Q8_0.gguf",
        mmprojFileName = "mmproj-SmolVLM2-256M-Video-Instruct-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/ggml-org/SmolVLM2-256M-Video-Instruct-GGUF/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown without adding commentary.",
        description = "Smallest on-device HuggingFace VLM (~265 MB total, Q8_0) built for instant photo captioning, basic tagging, and low-RAM phones.",
        supportsGeneralVision = true
    ),
    SMOLVLM2_500M(
        id = "smolvlm2_500m_video_instruct_q8_0",
        title = "SmolVLM2 500M (Q8_0)",
        shortName = "SmolVLM2 500M",
        compactName = "SmolVLM2 500M",
        approxSizeLabel = "~520 MB",
        ggufFileName = "SmolVLM2-500M-Video-Instruct-Q8_0.gguf",
        mmprojFileName = "mmproj-SmolVLM2-500M-Video-Instruct-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/ggml-org/SmolVLM2-500M-Video-Instruct-GGUF/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown without adding commentary.",
        description = "Balanced sub-1GB HuggingFace VLM (~520 MB total, Q8_0) for crisp photo descriptions, tags, album suggestions, and visual Q&A.",
        supportsGeneralVision = true
    ),
    QWEN3_0_6B_VISUAL(
        id = "qwen3_0_6b_visual_q4_k_m",
        title = "Qwen3 0.6B Visual (Q4_K_M)",
        shortName = "Qwen3 0.6B Visual",
        compactName = "Qwen3 0.6B",
        approxSizeLabel = "~545 MB",
        ggufFileName = "Qwen3-0.6B-Visual-Q4_K_M.gguf",
        mmprojFileName = "mmproj-Qwen3-0.6B-Visual-F16.gguf",
        defaultBaseUrl = "https://huggingface.co/oOundefinedOo/Qwen3-0.6B-Visual-GGUF/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown. Preserve reading order and layout without adding commentary.",
        description = "Ultra-compact 0.6B Qwen3 vision model (~545 MB total) for fast on-device photo captioning, tagging, and visual Q&A.",
        supportsGeneralVision = true
    ),
    QWEN3_5_0_8B_Q4_0(
        id = "qwen3_5_0_8b_q4_0",
        title = "Qwen3.5 0.8B (Lite · Q4_0)",
        shortName = "Qwen3.5 0.8B Q4_0",
        compactName = "Qwen3.5 Q4_0",
        approxSizeLabel = "~650 MB",
        ggufFileName = "Qwen3.5-0.8B-Q4_0.gguf",
        mmprojFileName = "mmproj-Qwen3.5-0.8B-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/ggml-org/Qwen3.5-0.8B-GGUF/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown. Preserve reading order, tables, and layout without adding commentary.",
        description = "Official ggml-org Q4_0 + Q8_0 mmproj build of Qwen3.5 0.8B (~650 MB total), tuned for fast ARM64 mobile CPU inference.",
        supportsGeneralVision = true
    ),
    QWEN3_5_0_8B(
        id = "qwen3_5_0_8b_q4_k_m",
        title = "Qwen3.5 0.8B (Q4_K_M)",
        shortName = "Qwen3.5 0.8B Q4_K_M",
        compactName = "Qwen3.5 Q4_K_M",
        approxSizeLabel = "~705 MB",
        ggufFileName = "Qwen3.5-0.8B-Q4_K_M.gguf",
        mmprojFileName = "mmproj-F16.gguf",
        defaultBaseUrl = "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown. Preserve reading order, tables, and layout without adding commentary.",
        description = "Natively multimodal 0.8B Qwen3.5 VLM (~705 MB total) with F16 vision projector for crisp scene understanding, JSON tagging, and multilingual OCR.",
        supportsGeneralVision = true
    ),
    QWEN3_5_0_8B_Q8_0(
        id = "qwen3_5_0_8b_q8_0",
        title = "Qwen3.5 0.8B (High Precision · Q8_0)",
        shortName = "Qwen3.5 0.8B Q8_0",
        compactName = "Qwen3.5 Q8_0",
        approxSizeLabel = "~905 MB",
        ggufFileName = "Qwen3.5-0.8B-Q8_0.gguf",
        mmprojFileName = "mmproj-Qwen3.5-0.8B-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/ggml-org/Qwen3.5-0.8B-GGUF/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown. Preserve reading order, tables, and layout without adding commentary.",
        description = "Near-lossless 8-bit Qwen3.5 0.8B VLM (~905 MB total, official ggml-org) for maximum sub-1GB tagging, OCR, and visual Q&A accuracy.",
        supportsGeneralVision = true
    ),
    INTERNVL3_5_1B(
        id = "internvl3_5_1b_q4_k_m",
        title = "InternVL3.5 1B (Q4_K_M)",
        shortName = "InternVL3.5 1B",
        compactName = "InternVL3.5 1B",
        approxSizeLabel = "~780 MB",
        ggufFileName = "InternVL3_5-1B.Q4_K_M.gguf",
        mmprojFileName = "InternVL3_5-1B.mmproj-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/mradermacher/InternVL3_5-1B-GGUF/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown. Preserve reading order and layout without adding commentary.",
        description = "Compact 1B OpenGVLab VLM (~780 MB total) pairing InternViT-300M with a Qwen3 backbone for detailed scene descriptions and visual Q&A.",
        supportsGeneralVision = true
    ),
    FLORENCE2_LARGE_FT(
        id = "microsoft_florence2_large_ft_int8",
        title = "Florence-2 Large (Microsoft · INT8 ONNX)",
        shortName = "Florence-2 Large",
        compactName = "Florence-2 Large",
        approxSizeLabel = "~795 MB",
        ggufFileName = "vision_encoder_int8.onnx",
        mmprojFileName = "decoder_model_merged_int8.onnx",
        defaultBaseUrl = "https://huggingface.co/onnx-community/Florence-2-large-ft/resolve/main",
        defaultPrompt = "<MORE_DETAILED_CAPTION>",
        description = "Microsoft 0.77B vision-language model (~795 MB INT8 ONNX) running on ONNX Runtime for rich photo captions, fine-grained object tags, and OCR.",
        supportsGeneralVision = true,
        runtime = LocalVlmRuntime.FLORENCE2_ONNX
    ),
    QWEN3_VL_2B(
        id = "qwen3_vl_2b_instruct_q4_k_m",
        title = "Qwen3-VL 2B Instruct (Q4_K_M)",
        shortName = "Qwen3-VL 2B",
        compactName = "Qwen3-VL",
        approxSizeLabel = "~1.55 GB",
        ggufFileName = "Qwen3VL-2B-Instruct-Q4_K_M.gguf",
        mmprojFileName = "mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown. Preserve reading order, tables, and layout without adding commentary.",
        description = "Flagship compact 2B multimodal VLM (~1.55 GB) with superior scene understanding, strict JSON tagging/albums, and 32-language OCR.",
        supportsGeneralVision = true
    ),
    SMOLVLM2_2_2B(
        id = "smolvlm2_2_2b_instruct_q4_k_m",
        title = "SmolVLM2 2.2B Instruct (Q4_K_M)",
        shortName = "SmolVLM2 2.2B",
        compactName = "SmolVLM2 2.2B",
        approxSizeLabel = "~1.45 GB",
        ggufFileName = "SmolVLM2-2.2B-Instruct-Q4_K_M.gguf",
        mmprojFileName = "mmproj-SmolVLM2-2.2B-Instruct-Q8_0.gguf",
        defaultBaseUrl = "https://huggingface.co/ggml-org/SmolVLM2-2.2B-Instruct-GGUF/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown without adding commentary.",
        description = "Fast HuggingFace 2.2B VLM (~1.45 GB) tuned for efficient on-device image description, tagging, and general visual Q&A.",
        supportsGeneralVision = true
    ),
    PHI4_MULTIMODAL(
        id = "microsoft_phi4_multimodal_q4_k_m",
        title = "Phi-4 Multimodal 5.6B (Microsoft · Q4_K_M)",
        shortName = "Phi-4 Multimodal",
        compactName = "Phi-4 MM",
        approxSizeLabel = "~3.1 GB",
        ggufFileName = "phi4-mm-Q4_K_M.gguf",
        mmprojFileName = "mmproj-phi4-mm-f16.gguf",
        defaultBaseUrl = "https://huggingface.co/Swicked86/phi4-mm-gguf/resolve/main",
        defaultPrompt = "Extract all visible text from this image verbatim as clean Markdown. Preserve reading order, tables, and layout without adding commentary.",
        description = "Microsoft 5.6B multimodal model (~3.1 GB total) for flagship on-device scene reasoning, structured JSON tagging, and visual Q&A on high-RAM phones.",
        supportsGeneralVision = true
    ),
    GLM_OCR_0_9B(
        id = "glm_ocr_0_9b_q4_k_m",
        title = "GLM-OCR 0.9B (Q8_0)",
        shortName = "GLM-OCR 0.9B",
        compactName = "GLM-OCR",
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
        compactName = "PaddleOCR",
        approxSizeLabel = "~1.8 GB",
        ggufFileName = "PaddleOCR-VL-1.6-GGUF.gguf",
        mmprojFileName = "PaddleOCR-VL-1.6-GGUF-mmproj.gguf",
        defaultBaseUrl = "https://huggingface.co/PaddlePaddle/PaddleOCR-VL-1.6-GGUF/resolve/main",
        defaultPrompt = "OCR:",
        description = "0.9B multilingual document VLM for dense receipts, Indic/CJK mixed scripts, structured tables, and blurry book pages."
    );

    val isOnnxFlorence2: Boolean
        get() = runtime == LocalVlmRuntime.FLORENCE2_ONNX

    companion object {
        val DEFAULT: DeepReadModel = GLM_OCR_0_9B
        val OCR_ONLY_MODELS: List<DeepReadModel> = listOf(
            GLM_OCR_0_9B,
            PADDLE_OCR_VL_1_6
        )
        val GENERAL_VISION_PRIORITY: List<DeepReadModel> = listOf(
            LFM2_5_VL_450M,
            FLORENCE2_BASE_FT,
            SMOLVLM2_256M,
            SMOLVLM2_500M,
            QWEN3_0_6B_VISUAL,
            QWEN3_5_0_8B_Q4_0,
            QWEN3_5_0_8B,
            INTERNVL3_5_1B,
            FLORENCE2_LARGE_FT,
            QWEN3_5_0_8B_Q8_0,
            QWEN3_VL_2B,
            SMOLVLM2_2_2B,
            PHI4_MULTIMODAL
        )

        fun fromId(id: String?): DeepReadModel =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DEFAULT
    }
}

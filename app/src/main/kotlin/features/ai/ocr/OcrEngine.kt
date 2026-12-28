package com.amresalehin.emre.ai.ocr

enum class OcrEngine(
    val id: String,
    val title: String,
    val shortName: String,
    val description: String
) {
    TESSERACT(
        id = "tesseract",
        title = "Tesseract",
        shortName = "Tesseract",
        description = "Open-source LSTM OCR engine with custom models (Fast/Best) and downloadable language packs."
    ),
    GOOGLE_ML_KIT(
        id = "google_mlkit",
        title = "Google ML Kit",
        shortName = "ML Kit",
        description = "On-device neural text recognition by Google. Fast, offline multi-language support (Latin, Chinese, Devanagari, Japanese, Korean)."
    ),
    PP_OCRV5(
        id = "pp_ocrv5",
        title = "PP-OCRv5 Mobile",
        shortName = "PP-OCRv5",
        description = "On-device 3-stage ONNX Runtime OCR (det → orientation cls → rec) with 100+ language script packs and exact polygon bounding boxes."
    ),
    VLM_OCR(
        id = "deep_read_vlm",
        title = "AI Text Reader",
        shortName = "AI Text Reader",
        description = "On-device GGUF Vision-Language Model (LFM2.5-VL 450M / GLM-OCR 0.9B / PaddleOCR-VL 1.6) via llama.cpp for complex documents, tables, formulas, and handwriting."
    );

    companion object {
        fun fromId(id: String?): OcrEngine = when {
            id.equals("vlm_ocr", ignoreCase = true) ||
                id.equals("deep_read_vlm", ignoreCase = true) ||
                id.equals("deep_read", ignoreCase = true) ||
                id.equals("deepread", ignoreCase = true) -> VLM_OCR
            id.equals("pp_ocrv5", ignoreCase = true) || id.equals("ppocrv5", ignoreCase = true) -> PP_OCRV5
            id.equals("google_mlkit", ignoreCase = true) || id.equals("mlkit", ignoreCase = true) -> GOOGLE_ML_KIT
            id.equals("tesseract", ignoreCase = true) -> TESSERACT
            else -> TESSERACT
        }
    }
}

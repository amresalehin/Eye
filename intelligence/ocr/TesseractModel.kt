package com.amresalehin.emregallery.intelligence.ocr

enum class TesseractModel(
    val id: String,
    val title: String,
    val shortName: String,
    val tag: String,
    val description: String,
    val speedSummary: String,
    val accuracySummary: String,
    val memoryFootprint: String,
    val assetFolder: String,
    val storageDirName: String,
    val repoUrl: String
) {
    FAST(
        id = "fast",
        title = "tessdata_fast",
        shortName = "Fast (Quantized)",
        tag = "Recommended for Mobile",
        description = "Integer-quantized 8-bit LSTM neural network models. Optimized for high speed, low RAM footprint, and battery-friendly photo indexing.",
        speedSummary = "Up to 4x faster",
        accuracySummary = "High accuracy",
        memoryFootprint = "~4 MB per language",
        assetFolder = "tessdata_fast",
        storageDirName = "tesseract_fast",
        repoUrl = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main"
    ),
    BEST(
        id = "best",
        title = "tessdata_best",
        shortName = "Best (Full Precision)",
        tag = "Maximum Quality",
        description = "Full-precision floating-point LSTM neural network models directly from Tesseract training. Delivers maximum character recognition accuracy on complex documents, low-contrast text, and signs.",
        speedSummary = "Standard speed",
        accuracySummary = "Maximum accuracy",
        memoryFootprint = "~15 MB per language",
        assetFolder = "tessdata_best",
        storageDirName = "tesseract_best",
        repoUrl = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/main"
    );

    companion object {
        fun fromId(id: String?): TesseractModel =
            entries.find { it.id.equals(id, ignoreCase = true) || it.title.equals(id, ignoreCase = true) } ?: FAST
    }
}

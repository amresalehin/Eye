package com.amresalehin.emregallery.ocr

/** One independent OCR output from a single recognizer and language model. */
enum class OcrResultStatus {
    PENDING,
    SUCCESS,
    EMPTY,
    FAILED
}

data class OcrLanguageResult(
    val languageCode: String,
    val languageName: String,
    val engine: String,
    val status: OcrResultStatus,
    val text: String = "",
    val errorMessage: String? = null,
    val modelId: String = ""
) {
    val id: String
        get() = "${engine.lowercase()}:${modelId.lowercase()}:${languageCode.lowercase()}"

    val hasText: Boolean
        get() = status == OcrResultStatus.SUCCESS && text.isNotBlank()
}

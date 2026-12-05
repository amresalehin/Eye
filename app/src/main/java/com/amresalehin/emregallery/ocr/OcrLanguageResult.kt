package com.amresalehin.emregallery.ocr

import java.util.Locale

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
    val modelId: String = "",
    val boxes: List<OcrTextBox> = emptyList()
) {
    val id: String
        get() = "${engine.lowercase(Locale.ROOT)}:${modelId.lowercase(Locale.ROOT)}:${languageCode.lowercase(Locale.ROOT)}"

    val hasText: Boolean
        get() = status == OcrResultStatus.SUCCESS && text.isNotBlank()

    val hasBoxes: Boolean
        get() = boxes.isNotEmpty()
}

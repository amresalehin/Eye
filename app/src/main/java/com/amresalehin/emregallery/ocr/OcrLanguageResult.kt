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
    val boxes: List<OcrTextBox> = emptyList(),
    val structuredDataJson: String? = null
) {
    val id: String
        get() = "${engine.lowercase(Locale.ROOT)}:${modelId.lowercase(Locale.ROOT)}:${languageCode.lowercase(Locale.ROOT)}"

    val hasText: Boolean
        get() = status == OcrResultStatus.SUCCESS && text.isNotBlank()

    val hasBoxes: Boolean
        get() = boxes.isNotEmpty()

    val extractedTextMarkdown: String
        get() = text

    val averageConfidence: Float
        get() = computeAverageConfidence()

    fun computeAverageConfidence(): Float =
        computeAverageConfidence(boxes, fallbackWhenEmpty = if (hasText) 1f else 0f)
}

internal fun computeAverageConfidence(
    boxes: List<OcrTextBox>,
    fallbackWhenEmpty: Float = 0f
): Float {
    if (boxes.isEmpty()) return fallbackWhenEmpty
    return boxes.map { it.confidence }.average().toFloat()
}

internal fun computeAverageConfidence(result: OcrLanguageResult): Float =
    result.computeAverageConfidence()

/**
 * Returns only OCR records belonging to the currently selected engine, model, and
 * language set. Cached outputs from previous runs remain stored for search, but are
 * never surfaced in the viewer unless their exact selection is active.
 */
internal fun filterOcrLanguageResults(
    results: List<OcrLanguageResult>,
    engineId: String,
    modelId: String,
    languageCodes: Collection<String>
): List<OcrLanguageResult> {
    val selectedEngine = engineId.trim()
    val selectedModel = modelId.trim()
    val selectedLanguages = languageCodes
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()

    if (selectedEngine.isEmpty() || selectedLanguages.isEmpty()) return emptyList()

    return results.filter { result ->
        result.engine.equals(selectedEngine, ignoreCase = true) &&
            result.modelId.equals(selectedModel, ignoreCase = true) &&
            selectedLanguages.any { it.equals(result.languageCode, ignoreCase = true) }
    }
}

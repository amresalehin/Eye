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
    val averageConfidence: Float? = computeAverageConfidence(boxes)
) {
    val id: String
        get() = "${engine.lowercase(Locale.ROOT)}:${modelId.lowercase(Locale.ROOT)}:${languageCode.lowercase(Locale.ROOT)}"

    val hasText: Boolean
        get() = status == OcrResultStatus.SUCCESS && text.isNotBlank()

    val hasBoxes: Boolean
        get() = boxes.isNotEmpty()

    companion object {
        fun computeAverageConfidence(boxes: List<OcrTextBox>): Float? {
            if (boxes.isEmpty()) return null
            var sum = 0f
            var count = 0
            for (box in boxes) {
                if (box.confidence.isFinite()) {
                    sum += box.confidence.coerceIn(0f, 1f)
                    count++
                }
            }
            return if (count > 0) sum / count else null
        }
    }
}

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

package com.amresalehin.emregallery.ocr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.amresalehin.emregallery.face.FaceImageDecoder
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * On-device Optical Character Recognition powered by Google ML Kit Text Recognition v2.
 * Fully offline, runs on-device neural text recognition supporting multiple scripts:
 * - Latin (English, Spanish, French, German, Italian, Portuguese, Turkish, Polish, Dutch, etc.)
 * - Chinese (Simplified & Traditional)
 * - Devanagari (Hindi, Marathi, Nepali, Sanskrit, etc.)
 * - Japanese (Kanji, Hiragana, Katakana)
 * - Korean (Hangul & Hanja)
 */
object MlKitOcr {

    private val recognizerCache = ConcurrentHashMap<MlKitLanguage, TextRecognizer>()

    /**
     * Obtains or lazily creates a cached [TextRecognizer] client for the specified [language] script.
     */
    fun getRecognizer(language: MlKitLanguage): TextRecognizer {
        return recognizerCache.computeIfAbsent(language) { lang ->
            when (lang) {
                MlKitLanguage.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                MlKitLanguage.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                MlKitLanguage.DEVANAGARI -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
                MlKitLanguage.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                MlKitLanguage.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            }
        }
    }

    /**
     * Recognizes each selected ML Kit script independently and sequentially.
     */
    fun recognizeResults(
        context: Context,
        uri: Uri,
        languageCodes: Collection<String> = listOf("latin")
    ): List<OcrLanguageResult> {
        val selectedLanguages = MlKitLanguage.resolveSelection(languageCodes)
        var tempBitmap: Bitmap? = null
        val inputImage = try {
            try {
                InputImage.fromFilePath(context, uri)
            } catch (_: Exception) {
                val decoded = FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension = 2200)
                    ?: error("Could not decode image at URI: $uri")
                tempBitmap = decoded.bitmap
                InputImage.fromBitmap(decoded.bitmap, 0)
            }
        } catch (error: Exception) {
            val message = error.localizedMessage ?: error.message ?: "Could not decode image."
            return selectedLanguages.map { lang -> OcrLanguageResult(
                languageCode = lang.code,
                languageName = lang.title,
                engine = "google_mlkit",
                status = OcrResultStatus.FAILED,
                errorMessage = message
            ) }
        }
        return try {
            recognizeImageResults(inputImage, selectedLanguages)
        } finally {
            tempBitmap?.recycle()
        }
    }

    fun recognizeResults(
        bitmap: Bitmap,
        rotationDegrees: Int = 0,
        languageCodes: Collection<String> = listOf("latin")
    ): List<OcrLanguageResult> {
        val selectedLanguages = MlKitLanguage.resolveSelection(languageCodes)
        return recognizeImageResults(InputImage.fromBitmap(bitmap, rotationDegrees), selectedLanguages)
    }

    /** Compatibility accessor for older consumers. New indexing and viewer UI use records. */
    fun recognize(
        context: Context,
        uri: Uri,
        languageCodes: Collection<String> = listOf("latin")
    ): String =
        recognizeResults(context, uri, languageCodes)
            .filter { it.status == OcrResultStatus.SUCCESS && it.text.isNotBlank() }
            .joinToString("\n\n") { it.text }

    private fun recognizeImageResults(
        inputImage: InputImage,
        languages: List<MlKitLanguage>
    ): List<OcrLanguageResult> = languages.map { language ->
        try {
            val recognizer = getRecognizer(language)
            val result = Tasks.await(recognizer.process(inputImage), 45, TimeUnit.SECONDS)
            val text = result.text.trim()
            OcrLanguageResult(
                languageCode = language.code,
                languageName = language.title,
                engine = "google_mlkit",
                status = if (text.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
                text = text
            )
        } catch (error: Exception) {
            OcrLanguageResult(
                languageCode = language.code,
                languageName = language.title,
                engine = "google_mlkit",
                status = OcrResultStatus.FAILED,
                errorMessage = error.localizedMessage ?: error.message ?: "ML Kit recognition failed."
            )
        }
    }

    /**
     * Releases cached recognizer resources.
     */
    fun close() {
        recognizerCache.values.forEach { recognizer ->
            runCatching { recognizer.close() }
        }
        recognizerCache.clear()
    }
}

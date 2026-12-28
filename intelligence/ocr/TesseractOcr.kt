package com.amresalehin.emregallery.intelligence.ocr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.amresalehin.emregallery.core.catalog.MediaItem
import java.io.File

/**
 * Fully on-device OCR using Tesseract (tesseract4android).
 * Traineddata models (tessdata_fast and tessdata_best) are bundled into APK assets
 * and extracted to model-specific internal storage directories, with on-demand download
 * fallback from official Tesseract GitHub repositories.
 */
object TesseractOcr {

    val supportedLanguages: LinkedHashMap<String, String>
        get() = TesseractModelManager.supportedLanguages

    // --- Cache & Search Index ---

    fun hasCachedResult(context: Context, uri: Uri): Boolean =
        TesseractOcrCacheManager.hasCachedResult(context, uri)

    fun readCachedResults(context: Context, uri: Uri): List<OcrLanguageResult> =
        TesseractOcrCacheManager.readCachedResults(context, uri)

    fun readCachedResult(context: Context, uri: Uri): String? =
        TesseractOcrCacheManager.readCachedResult(context, uri)

    fun cachedUriSetForSelection(
        context: Context,
        engine: String,
        languageCodes: Collection<String>,
        modelId: String = ""
    ): Set<String>? =
        TesseractOcrCacheManager.cachedUriSetForSelection(context, engine, languageCodes, modelId)

    fun hasCachedResultsForSelection(
        context: Context,
        uri: Uri,
        engine: String,
        languageCodes: Collection<String>,
        modelId: String = ""
    ): Boolean =
        TesseractOcrCacheManager.hasCachedResultsForSelection(context, uri, engine, languageCodes, modelId)

    fun saveCachedResults(context: Context, uri: Uri, results: List<OcrLanguageResult>) =
        TesseractOcrCacheManager.saveCachedResults(context, uri, results)

    fun clearCachedResultsForSelection(
        context: Context,
        mediaUris: Collection<String>,
        engine: String,
        modelId: String,
        languageCodes: Collection<String>
    ): Int =
        TesseractOcrCacheManager.clearCachedResultsForSelection(context, mediaUris, engine, modelId, languageCodes)

    fun saveCachedResult(context: Context, uri: Uri, text: String) =
        TesseractOcrCacheManager.saveCachedResult(context, uri, text)

    fun searchCachedResults(
        context: Context,
        query: String,
        limit: Int? = null,
        allowFuzzy: Boolean = true
    ): Set<String> =
        TesseractOcrCacheManager.searchCachedResults(context, query, limit, allowFuzzy)

    fun indexExistingCachedResults(context: Context, media: List<MediaItem>): Int =
        TesseractOcrCacheManager.indexExistingCachedResults(context, media)

    fun cachedResultCount(context: Context): Int =
        TesseractOcrCacheManager.cachedResultCount(context)

    fun countCachedResults(context: Context, mediaUris: Collection<String>): Int =
        TesseractOcrCacheManager.countCachedResults(context, mediaUris)

    fun clearCachedResults(context: Context): Int =
        TesseractOcrCacheManager.clearCachedResults(context)

    // --- Model & Language Management ---

    fun getBaseDir(context: Context, model: TesseractModel): File =
        TesseractModelManager.getBaseDir(context, model)

    fun getTessdataDir(context: Context, model: TesseractModel): File =
        TesseractModelManager.getTessdataDir(context, model)

    fun isLanguageBundledInAssets(context: Context, code: String, model: TesseractModel): Boolean =
        TesseractModelManager.isLanguageBundledInAssets(context, code, model)

    fun isLanguageInstalled(context: Context, code: String, model: TesseractModel): Boolean =
        TesseractModelManager.isLanguageInstalled(context, code, model)

    fun getInstalledLanguageSizeBytes(context: Context, code: String, model: TesseractModel): Long =
        TesseractModelManager.getInstalledLanguageSizeBytes(context, code, model)

    fun getModelStorageBytes(context: Context, model: TesseractModel): Long =
        TesseractModelManager.getModelStorageBytes(context, model)

    fun installedLanguages(context: Context, model: TesseractModel = TesseractModel.FAST): Set<String> =
        TesseractModelManager.installedLanguages(context, model)

    fun prepareLanguages(
        context: Context,
        languageCodes: List<String>,
        model: TesseractModel = TesseractModel.FAST
    ) = TesseractModelManager.prepareLanguages(context, languageCodes, model)

    fun deleteModelStorage(context: Context, model: TesseractModel): Boolean =
        TesseractModelManager.deleteModelStorage(context, model)

    // --- Recognition Execution ---

    fun recognizeResults(
        context: Context,
        uri: Uri,
        languageCodes: List<String>,
        model: TesseractModel = TesseractModel.FAST
    ): List<OcrLanguageResult> =
        TesseractRecognitionRunner.recognizeResults(context, uri, languageCodes, model)

    fun recognizeResults(
        context: Context,
        bitmap: Bitmap,
        languageCodes: List<String>,
        model: TesseractModel = TesseractModel.FAST
    ): List<OcrLanguageResult> =
        TesseractRecognitionRunner.recognizeResults(context, bitmap, languageCodes, model)

    fun recognize(
        context: Context,
        uri: Uri,
        languageCodes: List<String>,
        model: TesseractModel = TesseractModel.FAST
    ): String =
        TesseractRecognitionRunner.recognize(context, uri, languageCodes, model)
}

package com.amresalehin.emregallery.intelligence.ocr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.storage.ModelDownloadHttpClient
import okhttp3.OkHttpClient
import okhttp3.Request
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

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

/**
 * Fully on-device OCR using Tesseract (tesseract4android).
 * Traineddata models (tessdata_fast and tessdata_best) are bundled into APK assets
 * and extracted to model-specific internal storage directories, with on-demand download
 * fallback from official Tesseract GitHub repositories.
 */
object TesseractOcr {
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val sha256Local = ThreadLocal.withInitial { java.security.MessageDigest.getInstance("SHA-256") }

    private fun cacheKey(uri: Uri): String {
        val md = sha256Local.get() ?: java.security.MessageDigest.getInstance("SHA-256")
        md.reset()
        val bytes = md.digest(uri.toString().toByteArray(Charsets.UTF_8))
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xff
            chars[i * 2] = HEX_CHARS[v ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[v and 0x0f]
        }
        return String(chars)
    }

    private fun cacheDirectory(context: Context): File =
        File(context.filesDir, "ocr-results").also {
            if (!it.exists() && !it.mkdirs()) error("Could not create OCR result cache.")
        }

    private fun cacheFile(context: Context, uri: Uri): File =
        File(cacheDirectory(context), "${cacheKey(uri)}.txt")

    private fun cacheResultsFile(context: Context, uri: Uri): File =
        File(cacheDirectory(context), "${cacheKey(uri)}.json")

    private fun importLegacyCacheFiles(context: Context, uri: Uri) {
        val legacyDir = File(context.filesDir, "ocr-results")
        if (!legacyDir.isDirectory) return
        val store = OcrResultStore.get(context)
        val structuredFile = runCatching { cacheResultsFile(context, uri) }.getOrNull()
        if (structuredFile?.isFile == true) {
            val imported = runCatching {
                val root = JSONObject(structuredFile.readText(Charsets.UTF_8))
                val array = root.optJSONArray("results") ?: JSONArray()
                buildList {
                    for (index in 0 until array.length()) {
                        val value = array.optJSONObject(index) ?: continue
                        val status = runCatching {
                            OcrResultStatus.valueOf(value.optString("status", "FAILED"))
                        }.getOrDefault(OcrResultStatus.FAILED)
                        add(OcrLanguageResult(
                            languageCode = value.optString("languageCode", "unknown"),
                            languageName = value.optString("languageName", "Unknown language"),
                            engine = value.optString("engine", "unknown"),
                            status = status,
                            text = value.optString("text", ""),
                            errorMessage = if (value.isNull("errorMessage")) null else value.optString("errorMessage"),
                            modelId = value.optString("modelId", "")
                        ))
                    }
                }
            }.getOrNull()
            if (imported != null) {
                store.importIfAbsent(uri.toString(), imported)
                structuredFile.delete()
            }
        }

        val legacyFile = runCatching { cacheFile(context, uri) }.getOrNull()
        if (legacyFile?.isFile == true) {
            val text = runCatching { legacyFile.readText(Charsets.UTF_8) }.getOrDefault("")
            store.importIfAbsent(uri.toString(), listOf(OcrLanguageResult(
                languageCode = "legacy",
                languageName = "Previous OCR result",
                engine = "legacy",
                status = if (text.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
                text = text,
                modelId = "legacy"
            )))
            legacyFile.delete()
        }
    }

    fun hasCachedResult(context: Context, uri: Uri): Boolean =
        readCachedResults(context, uri).isNotEmpty()

    /** Reads all independent engine/model/language records, migrating old cache files once. */
    fun readCachedResults(context: Context, uri: Uri): List<OcrLanguageResult> {
        importLegacyCacheFiles(context, uri)
        return OcrResultStore.get(context).readForMedia(uri.toString())
    }

    /** Compatibility accessor used by document search and older call sites. */
    fun readCachedResult(context: Context, uri: Uri): String? =
        readCachedResults(context, uri)
            .filter { it.status == OcrResultStatus.SUCCESS && it.text.isNotBlank() }
            .joinToString("\n\n") { it.text }
            .takeIf { it.isNotBlank() }

    /**
     * One-query set of media already processed for this exact engine/model/languages.
     * Returns null when legacy per-file caches still exist (callers then use the per-item path).
     */
    fun cachedUriSetForSelection(
        context: Context,
        engine: String,
        languageCodes: Collection<String>,
        modelId: String = ""
    ): Set<String>? {
        val legacyDir = File(context.filesDir, "ocr-results")
        val hasLegacyFiles = legacyDir.isDirectory && legacyDir.listFiles()
            ?.any { it.isFile && (it.extension == "txt" || it.extension == "json") } == true
        if (hasLegacyFiles) return null
        return runCatching {
            OcrResultStore.get(context).mediaUrisForSelection(engine, modelId, languageCodes)
        }.getOrNull()
    }

    fun hasCachedResultsForSelection(
        context: Context,
        uri: Uri,
        engine: String,
        languageCodes: Collection<String>,
        modelId: String = ""
    ): Boolean {
        if (languageCodes.isEmpty()) return false
        val results = readCachedResults(context, uri)
        return languageCodes.distinct().all { code ->
            results.any { result ->
                result.engine.equals(engine, true) &&
                    result.languageCode.equals(code, true) &&
                    result.modelId.equals(modelId, true) &&
                    (result.status == OcrResultStatus.SUCCESS || result.status == OcrResultStatus.EMPTY)
            }
        }
    }

    /** Upserts only matching engine/model/language keys; all other OCR results are retained. */
    fun saveCachedResults(context: Context, uri: Uri, results: List<OcrLanguageResult>) {
        if (results.isEmpty()) return
        importLegacyCacheFiles(context, uri)
        OcrResultStore.get(context).upsert(uri.toString(), results)
        refreshSearchIndex(context, listOf(uri.toString()))
    }

    /**
     * Clears only the selected OCR engine, model, and languages across the supplied media set.
     * Legacy per-image files are migrated first so their unrelated OCR records are preserved.
     */
    fun clearCachedResultsForSelection(
        context: Context,
        mediaUris: Collection<String>,
        engine: String,
        modelId: String,
        languageCodes: Collection<String>
    ): Int {
        if (mediaUris.isEmpty() || languageCodes.isEmpty()) return 0
        mediaUris.distinct().forEach { mediaUri ->
            runCatching { importLegacyCacheFiles(context, Uri.parse(mediaUri)) }
        }
        val (deleted, affectedUris) = OcrResultStore.get(context).deleteSelection(
            engine,
            modelId,
            languageCodes,
            mediaUris
        )
        refreshSearchIndex(context, affectedUris)
        return deleted
    }

    private fun refreshSearchIndex(context: Context, mediaUris: Collection<String>) {
        if (mediaUris.isEmpty()) return
        runCatching {
            val store = OcrResultStore.get(context)
            val index = OcrSearchIndex.get(context)
            mediaUris.distinct().forEach { mediaUri ->
                val searchableText = store.readForMedia(mediaUri)
                    .filter { it.status == OcrResultStatus.SUCCESS && it.text.isNotBlank() }
                    .joinToString("\n\n") { it.text }
                index.save(mediaUri, searchableText)
            }
        }
    }

    /** Legacy wrapper for older callers. New OCR code should save language result records. */
    fun saveCachedResult(context: Context, uri: Uri, text: String) {
        saveCachedResults(context, uri, listOf(OcrLanguageResult(
            languageCode = "legacy",
            languageName = "Previous OCR result",
            engine = "legacy",
            status = if (text.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
            text = text,
            modelId = "legacy"
        )))
    }

        /** Returns media URIs whose already-recognized OCR text matches the query. */
    fun searchCachedResults(
        context: Context,
        query: String,
        limit: Int? = null,
        allowFuzzy: Boolean = true
    ): Set<String> =
        runCatching {
            OcrSearchIndex.get(context).searchUris(query, limit, allowFuzzy)
        }.getOrDefault(emptySet())

    /**
     * Imports legacy OCR cache files into the searchable SQLite index.
     * Runs on a background dispatcher when called by the search screen.
     */
    fun indexExistingCachedResults(context: Context, media: List<MediaItem>): Int {
        if (media.isEmpty()) return 0
        val index = OcrSearchIndex.get(context)
        val alreadyIndexed = index.indexedUris()
        val pending = media.filterNot { it.uri in alreadyIndexed }
        if (pending.isEmpty()) return 0

        var imported = 0
        pending.chunked(200).forEach { batch ->
            val documents = batch.map { item ->
                val text = runCatching {
                    readCachedResult(context, Uri.parse(item.uri)).orEmpty()
                }.getOrDefault("")
                item.uri to text
            }
            imported += index.importLegacyCache(documents)
        }
        return imported
    }

    val supportedLanguages = linkedMapOf(
        // Existing
        "English" to "eng",
        "Hindi" to "hin",
        "Bengali" to "ben",
        "Arabic" to "ara",
        "Urdu" to "urd",
        "French" to "fra",
        "German" to "deu",
        "Spanish" to "spa",
        "Portuguese" to "por",
        "Russian" to "rus",
        "Chinese (Simplified)" to "chi_sim",
        "Japanese" to "jpn",
        // Indian and South Asian additions
        "Assamese" to "asm",
        "Gujarati" to "guj",
        "Punjabi (Gurmukhi)" to "pan",
        "Odia" to "ori",
        "Tamil" to "tam",
        "Telugu" to "tel",
        "Kannada" to "kan",
        "Malayalam" to "mal",
        "Marathi" to "mar",
        "Nepali" to "nep",
        "Sanskrit" to "san",
        "Sinhala" to "sin",
        // International additions
        "Italian" to "ita",
        "Dutch" to "nld",
        "Turkish" to "tur",
        "Polish" to "pol",
        "Indonesian" to "ind",
        "Malay" to "msa",
        "Vietnamese" to "vie",
        "Greek" to "ell",
        "Hebrew" to "heb",
        "Thai" to "tha",
        "Khmer" to "khm"
    )

    fun getBaseDir(context: Context, model: TesseractModel): File =
        File(context.filesDir, model.storageDirName)

    fun getTessdataDir(context: Context, model: TesseractModel): File =
        File(getBaseDir(context, model), "tessdata")

    /** Checks whether a traineddata binary is bundled directly in APK assets for the given model. */
    fun isLanguageBundledInAssets(context: Context, code: String, model: TesseractModel): Boolean {
        val modelSpecificAsset = runCatching {
            context.assets.open("${model.assetFolder}/$code.traineddata").use { true }
        }.getOrDefault(false)
        if (modelSpecificAsset) return true

        return runCatching {
            context.assets.open("tessdata/$code.traineddata").use { true }
        }.getOrDefault(false)
    }

    /** Checks whether the language data is already extracted to disk and ready to use. */
    fun isLanguageInstalled(context: Context, code: String, model: TesseractModel): Boolean {
        val file = File(getTessdataDir(context, model), "$code.traineddata")
        return file.isFile && file.length() >= 1024
    }

    /** Returns the size in bytes of the installed language model on disk, or 0 if not installed. */
    fun getInstalledLanguageSizeBytes(context: Context, code: String, model: TesseractModel): Long {
        val file = File(getTessdataDir(context, model), "$code.traineddata")
        return if (file.isFile) file.length() else 0L
    }

    /** Returns total disk storage in bytes used by all extracted traineddata files for this model. */
    fun getModelStorageBytes(context: Context, model: TesseractModel): Long {
        val dir = getTessdataDir(context, model)
        return dir.listFiles()?.filter { it.isFile && it.name.endsWith(".traineddata") }
            ?.sumOf { it.length() } ?: 0L
    }

    /** Returns selected traineddata files that are already extracted and usable for the given model. */
    fun installedLanguages(context: Context, model: TesseractModel = TesseractModel.FAST): Set<String> {
        val directory = getTessdataDir(context, model)
        return supportedLanguages.values.filterTo(mutableSetOf()) { code ->
            File(directory, "$code.traineddata").let { it.isFile && it.length() >= 1024 }
        }
    }

    /** Extracts bundled language models or downloads missing ones to private storage before OCR. */
    fun prepareLanguages(
        context: Context,
        languageCodes: List<String>,
        model: TesseractModel = TesseractModel.FAST
    ) {
        val directory = getTessdataDir(context, model)
        if (!directory.exists() && !directory.mkdirs()) {
            error("Could not create OCR language-data directory for ${model.title}.")
        }
        languageCodes.distinct().filter { it in supportedLanguages.values }.forEach { code ->
            val destination = File(directory, "$code.traineddata")
            if (!destination.isFile || destination.length() < 1024) {
                copyBundledTrainedData(context, code, model, destination)
            }
        }
    }

    fun cachedResultCount(context: Context): Int {
        val databaseCount = runCatching { OcrResultStore.get(context).cachedMediaCount() }.getOrDefault(0)
        val legacyFileCount = File(context.filesDir, "ocr-results").listFiles()
            ?.count { it.isFile && (it.extension == "txt" || it.extension == "json") } ?: 0
        return databaseCount + legacyFileCount
    }

    /**
     * Counts how many of [mediaUris] have a cached OCR result using a single bulk DB query
     * instead of per-photo SQLite/filesystem checks.
     */
    fun countCachedResults(context: Context, mediaUris: Collection<String>): Int {
        if (mediaUris.isEmpty()) return 0
        val dbUris = runCatching { OcrResultStore.get(context).cachedMediaUris() }.getOrDefault(emptySet())
        val legacyDir = File(context.filesDir, "ocr-results")
        val hasLegacyFiles = legacyDir.isDirectory && legacyDir.listFiles()
            ?.any { it.isFile && (it.extension == "txt" || it.extension == "json") } == true
        if (!hasLegacyFiles) {
            return mediaUris.count { it in dbUris }
        }
        return mediaUris.count { uri ->
            uri in dbUris || hasCachedResult(context, Uri.parse(uri))
        }
    }

    fun clearCachedResults(context: Context): Int {
        val legacyDirectory = File(context.filesDir, "ocr-results")
        val legacyFileCount = legacyDirectory.listFiles()
            ?.count { it.isFile && (it.extension == "txt" || it.extension == "json") } ?: 0
        val deletedMediaCount = runCatching { OcrResultStore.get(context).clearAll() }.getOrDefault(0)
        val directory = File(context.filesDir, "ocr-results")
        if (directory.isDirectory) {
            directory.listFiles()?.filter {
                it.isFile && (it.extension == "txt" || it.extension == "json")
            }?.forEach { it.delete() }
            if (directory.list()?.isEmpty() == true) {
                directory.delete()
            }
        }
        runCatching {
            OcrSearchIndex.get(context).clear()
        }
        runCatching {
            com.amresalehin.emregallery.intelligence.indexing.IndexingStatusCountsCache.clear(context)
            com.amresalehin.emregallery.IndexingForegroundService.clearIdleTaskSnapshot(
                context,
                com.amresalehin.emregallery.IndexingForegroundService.TASK_OCR
            )
        }
        OcrSyncEvents.notifyBulkDataChanged()
        return deletedMediaCount + legacyFileCount
    }

    fun deleteModelStorage(context: Context, model: TesseractModel): Boolean =
        getTessdataDir(context, model).deleteRecursively().also {
            OcrSyncEvents.notifyModelInventoryChanged()
        }

    /**
     * Processes each selected Tesseract model separately against one decoded bitmap.
     * Engines are created and recycled sequentially to constrain peak native memory.
     */
    fun recognizeResults(
        context: Context,
        uri: Uri,
        languageCodes: List<String>,
        model: TesseractModel = TesseractModel.FAST
    ): List<OcrLanguageResult> {
        val validCodes = languageCodes.distinct().filter { it in supportedLanguages.values }
        require(validCodes.isNotEmpty()) { "Choose at least one supported OCR language." }
        val bitmap = try {
            decodeBitmap(context, uri)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val message = error.localizedMessage ?: error.message ?: "Could not decode image."
            return validCodes.map { code -> OcrLanguageResult(
                languageCode = code,
                languageName = supportedLanguages.entries.firstOrNull { it.value == code }?.key ?: code,
                engine = "tesseract",
                status = OcrResultStatus.FAILED,
                errorMessage = message,
                modelId = model.id
            ) }
        }
        return try {
            recognizeResults(context, bitmap, validCodes, model)
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Recognizes text directly from a caller-owned [bitmap] (used by video OCR and tests).
     * Never recycles [bitmap].
     */
    fun recognizeResults(
        context: Context,
        bitmap: Bitmap,
        languageCodes: List<String>,
        model: TesseractModel = TesseractModel.FAST
    ): List<OcrLanguageResult> {
        val validCodes = languageCodes.distinct().filter { it in supportedLanguages.values }
        require(validCodes.isNotEmpty()) { "Choose at least one supported OCR language." }
        val baseDir = getBaseDir(context, model)
        val tessdataDir = getTessdataDir(context, model)
        if (!tessdataDir.exists() && !tessdataDir.mkdirs()) {
            error("Could not create OCR language-data directory for ${model.title}.")
        }
        val ownedCopy = if (bitmap.config != Bitmap.Config.ARGB_8888) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: return validCodes.map { code ->
                    OcrLanguageResult(
                        languageCode = code,
                        languageName = supportedLanguages.entries.firstOrNull { it.value == code }?.key ?: code,
                        engine = "tesseract",
                        status = OcrResultStatus.FAILED,
                        errorMessage = "Could not prepare frame for Tesseract OCR.",
                        modelId = model.id
                    )
                }
        } else {
            null
        }
        val rawWorking = ownedCopy ?: bitmap
        // Upscale small low-res images so fine-print characters meet Tesseract's optimal cap height.
        val longestRaw = maxOf(rawWorking.width, rawWorking.height)
        val upscaledCopy = if (longestRaw in 64..899) {
            runCatching {
                Bitmap.createScaledBitmap(rawWorking, rawWorking.width * 2, rawWorking.height * 2, true)
            }.getOrNull()
        } else {
            null
        }
        val workingBitmap = upscaledCopy ?: rawWorking
        return try {
            val baseResults = runSingleOrientationPass(
                context = context,
                workingBitmap = workingBitmap,
                validCodes = validCodes,
                baseDir = baseDir,
                tessdataDir = tessdataDir,
                model = model
            )
            val likelySideways = OcrOrientationHelper.isLikelySideways(workingBitmap)
            if (!OcrOrientationHelper.needsOrientationFallback(baseResults, likelySideways)) {
                return baseResults
            }

            val baseScore = OcrOrientationHelper.scoreOrientationResults(baseResults)
            var bestResults = baseResults
            var bestScore = baseScore
            var bestDegrees = 0

            for (deg in OcrOrientationHelper.prioritizeCandidateRotations(likelySideways)) {
                val rotated = OcrOrientationHelper.rotateClockwise(workingBitmap, deg)
                val candidateResults = try {
                    runSingleOrientationPass(
                        context = context,
                        workingBitmap = rotated,
                        validCodes = validCodes,
                        baseDir = baseDir,
                        tessdataDir = tessdataDir,
                        model = model
                    )
                } finally {
                    if (rotated !== workingBitmap && !rotated.isRecycled) rotated.recycle()
                }
                val candidateScore = OcrOrientationHelper.scoreOrientationResults(candidateResults)
                if (candidateScore > bestScore && OcrOrientationHelper.isBetterOrientation(candidateScore, baseScore)) {
                    bestScore = candidateScore
                    bestResults = candidateResults
                    bestDegrees = deg
                    if (candidateScore >= OcrOrientationHelper.STRONG_ORIENTATION_SCORE) break
                }
            }

            if (bestDegrees != 0) {
                OcrOrientationHelper.unrotateResults(bestResults, bestDegrees)
            } else {
                bestResults
            }
        } finally {
            if (upscaledCopy != null && upscaledCopy !== rawWorking && !upscaledCopy.isRecycled) upscaledCopy.recycle()
            ownedCopy?.recycle()
        }
    }

    private fun runSingleOrientationPass(
        context: Context,
        workingBitmap: Bitmap,
        validCodes: List<String>,
        baseDir: File,
        tessdataDir: File,
        model: TesseractModel
    ): List<OcrLanguageResult> {
        // When 2+ languages are selected, run Tesseract's native joint multi-language LSTM
        // mode ("eng+ben+hin") in a single pass so mixed-script lines are decoded accurately
        // instead of forcing each single-language LSTM over foreign scripts.
        if (validCodes.size > 1) {
            val jointResult = runJointMultilingualPass(
                context = context,
                workingBitmap = workingBitmap,
                validCodes = validCodes,
                baseDir = baseDir,
                tessdataDir = tessdataDir,
                model = model
            )
            if (jointResult != null) {
                return jointResult
            }
        }

        val sequentialResults = validCodes.map { code ->
            var engine: TessBaseAPI? = null
            try {
                val dataFile = File(tessdataDir, "$code.traineddata")
                if (!dataFile.isFile || dataFile.length() < 1024) {
                    copyBundledTrainedData(context, code, model, dataFile)
                }
                val candidate = TessBaseAPI()
                engine = candidate
                val initialized = candidate.init(baseDir.absolutePath, code, TessBaseAPI.OEM_LSTM_ONLY)
                if (!initialized) {
                    runCatching { dataFile.delete() }
                    error("Tesseract could not initialize the $code model.")
                }
                candidate.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                candidate.setImage(workingBitmap)
                val text = candidate.getUTF8Text().orEmpty().trim()
                val boxes = extractTesseractLineBoxes(candidate, workingBitmap.width, workingBitmap.height)
                OcrLanguageResult(
                    languageCode = code,
                    languageName = supportedLanguages.entries.firstOrNull { it.value == code }?.key ?: code,
                    engine = "tesseract",
                    status = if (text.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
                    text = text,
                    modelId = model.id,
                    boxes = boxes
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                OcrLanguageResult(
                    languageCode = code,
                    languageName = supportedLanguages.entries.firstOrNull { it.value == code }?.key ?: code,
                    engine = "tesseract",
                    status = OcrResultStatus.FAILED,
                    errorMessage = error.localizedMessage ?: error.message ?: "Tesseract recognition failed.",
                    modelId = model.id
                )
            } finally {
                engine?.recycle()
            }
        }
        return if (validCodes.size > 1) {
            OcrMultilingualMerger.deduplicateCompetingResults(sequentialResults)
        } else {
            sequentialResults
        }
    }

    private fun runJointMultilingualPass(
        context: Context,
        workingBitmap: Bitmap,
        validCodes: List<String>,
        baseDir: File,
        tessdataDir: File,
        model: TesseractModel
    ): List<OcrLanguageResult>? {
        // Prepare all selected traineddata files; if any fails to download/copy, fall back
        // to per-language execution so working languages still succeed independently.
        for (code in validCodes) {
            val dataFile = File(tessdataDir, "$code.traineddata")
            if (!dataFile.isFile || dataFile.length() < 1024) {
                try {
                    copyBundledTrainedData(context, code, model, dataFile)
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    return null
                }
            }
        }

        val combinedSpec = validCodes.joinToString("+")
        var engine: TessBaseAPI? = null
        return try {
            val candidate = TessBaseAPI()
            engine = candidate
            val initialized = candidate.init(baseDir.absolutePath, combinedSpec, TessBaseAPI.OEM_LSTM_ONLY)
            if (!initialized) {
                return null
            }
            candidate.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            candidate.setImage(workingBitmap)
            val fullText = candidate.getUTF8Text().orEmpty().trim()
            val boxes = extractTesseractLineBoxes(candidate, workingBitmap.width, workingBitmap.height)
            val partitioned = OcrMultilingualMerger.partitionJointBoxesByLanguage(
                boxes = boxes,
                languageCodes = validCodes,
                fullTextFallback = fullText
            )
            validCodes.map { code ->
                val (langText, langBoxes) = partitioned[code] ?: ("" to emptyList())
                OcrLanguageResult(
                    languageCode = code,
                    languageName = supportedLanguages.entries.firstOrNull { it.value == code }?.key ?: code,
                    engine = "tesseract",
                    status = if (langText.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
                    text = langText,
                    modelId = model.id,
                    boxes = langBoxes
                )
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            runCatching { android.util.Log.w("TesseractOcr", "Joint multilingual init ($combinedSpec) failed, falling back: ${error.message}", error) }
            null
        } finally {
            engine?.recycle()
        }
    }

    /** Compatibility accessor for older callers; results remain separate in the cache. */
    fun recognize(
        context: Context,
        uri: Uri,
        languageCodes: List<String>,
        model: TesseractModel = TesseractModel.FAST
    ): String =
        OcrMultilingualMerger.mergeMultilingualResults(recognizeResults(context, uri, languageCodes, model))
            ?.takeIf { it.hasText }
            ?.text
            .orEmpty()

    private fun extractTesseractLineBoxes(
        api: TessBaseAPI,
        imageWidth: Int,
        imageHeight: Int
    ): List<OcrTextBox> {
        if (imageWidth <= 0 || imageHeight <= 0) return emptyList()
        val iterator = runCatching { api.resultIterator }.getOrNull() ?: return emptyList()
        val boxes = mutableListOf<OcrTextBox>()
        val w = imageWidth.toFloat()
        val h = imageHeight.toFloat()
        try {
            iterator.begin()
            do {
                val lineText = runCatching {
                    iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                }.getOrNull()?.trim().orEmpty()
                if (lineText.isBlank()) continue
                val rect = runCatching {
                    iterator.getBoundingBox(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                }.getOrNull() ?: continue
                if (rect.size < 4) continue
                val left = (rect[0] / w).coerceIn(0f, 1f)
                val top = (rect[1] / h).coerceIn(0f, 1f)
                val right = (rect[2] / w).coerceIn(0f, 1f)
                val bottom = (rect[3] / h).coerceIn(0f, 1f)
                if (right <= left || bottom <= top) continue
                val conf = runCatching {
                    (iterator.confidence(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE) / 100f).coerceIn(0f, 1f)
                }.getOrDefault(0f)
                val box = OcrTextBox(
                    text = lineText,
                    points = listOf(
                        OcrPoint(left, top),
                        OcrPoint(right, top),
                        OcrPoint(right, bottom),
                        OcrPoint(left, bottom)
                    ),
                    confidence = conf
                )
                if (box.isValid) boxes.add(box)
            } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("TesseractOcr", "Box extraction failed: ${e.message}", e) }
        } finally {
            runCatching { iterator.delete() }
        }
        return boxes
    }

    private val trainedDataLock = Any()

    private val httpClient: OkHttpClient by lazy {
        ModelDownloadHttpClient.createClient(connectTimeoutSec = 15L, readTimeoutSec = 60L)
    }

    private fun copyBundledTrainedData(
        context: Context,
        code: String,
        model: TesseractModel,
        destination: File
    ): Unit = synchronized(trainedDataLock) {
        if (destination.isFile && destination.length() >= 1024) return
        val parent = destination.parentFile ?: error("Invalid destination parent directory")
        if (!parent.exists() && !parent.mkdirs()) {
            error("Could not create directory for language: $code")
        }
        val temporary = File.createTempFile("$code.traineddata.", ".tmp", parent)
        try {
            var loaded = false
            // 1. Try model-specific asset folder (e.g. assets/tessdata_fast/$code.traineddata or assets/tessdata_best/$code.traineddata)
            try {
                context.assets.open("${model.assetFolder}/$code.traineddata").use { input ->
                    temporary.outputStream().use { output -> input.copyTo(output) }
                }
                loaded = temporary.length() >= 1024
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                runCatching { android.util.Log.w("TesseractOcr", "Suppressed exception: ${e.message}", e) }
                loaded = false
            }

            // 2. Fallback to generic assets/tessdata/$code.traineddata if available
            if (!loaded) {
                try {
                    context.assets.open("tessdata/$code.traineddata").use { input ->
                        temporary.outputStream().use { output -> input.copyTo(output) }
                    }
                    loaded = temporary.length() >= 1024
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    runCatching { android.util.Log.w("TesseractOcr", "Suppressed exception: ${e.message}", e) }
                    loaded = false
                }
            }

            // 3. Download on-demand from GitHub (with DoH DNS fallback + jsDelivr CDN mirror)
            if (!loaded) {
                val primaryUrl = "${model.repoUrl}/$code.traineddata"
                var lastError: Throwable? = null
                var downloaded = false
                for (candidateUrl in ModelDownloadHttpClient.expandWithMirrorFallbacks(primaryUrl)) {
                    temporary.delete()
                    val result = runCatching {
                        val req = Request.Builder()
                            .url(candidateUrl)
                            .header("User-Agent", "EmreGallery-Android/1.0")
                            .get()
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) error("HTTP ${resp.code} while fetching $candidateUrl")
                            val contentType = resp.header("Content-Type").orEmpty().lowercase()
                            if ("text/html" in contentType) {
                                error("Unexpected HTML response ($contentType) while fetching $candidateUrl")
                            }
                            val body = resp.body ?: error("Empty response body while fetching $candidateUrl")
                            val expectedLength = body.contentLength()
                            body.byteStream().use { input ->
                                temporary.outputStream().use { output -> input.copyTo(output) }
                            }
                            if (expectedLength > 0L && temporary.length() != expectedLength) {
                                error("Incomplete traineddata download from $candidateUrl (${temporary.length()} / $expectedLength bytes)")
                            }
                        }
                        if (temporary.length() < 1024L) {
                            error("Incomplete traineddata download from $candidateUrl (${temporary.length()} bytes)")
                        }
                        val head = temporary.inputStream().use { input ->
                            val buf = ByteArray(64)
                            val read = input.read(buf)
                            if (read > 0) String(buf, 0, read, Charsets.UTF_8).trimStart() else ""
                        }
                        if (head.startsWith("<!doctype", ignoreCase = true) || head.startsWith("<html", ignoreCase = true)) {
                            error("Received HTML error page instead of traineddata from $candidateUrl")
                        }
                    }
                    if (result.isSuccess) {
                        downloaded = true
                        break
                    } else {
                        val err = result.exceptionOrNull()
                        if (err is kotlinx.coroutines.CancellationException) throw err
                        lastError = err
                    }
                }
                if (!downloaded) {
                    throw (lastError ?: IllegalStateException("Could not download $primaryUrl"))
                }
            }

            if (temporary.length() < 1024) error("Language data for '$code' (${model.title}) is incomplete.")
            if (destination.exists()) {
                destination.delete()
            }
            if (!temporary.renameTo(destination)) {
                temporary.copyTo(destination, overwrite = true)
                temporary.delete()
            }
            OcrSyncEvents.notifyModelInventoryChanged()
        } catch (e: Exception) {
            temporary.delete()
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw IllegalStateException(
                "OCR data for '$code' (${model.title}) could not be installed: ${e.message}",
                e
            )
        }
    }

    private fun decodeBitmap(context: Context, uri: Uri): Bitmap {
        val decoded = com.amresalehin.emregallery.people.engine.FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension = 2200, exactScale = true)
            ?: error("Could not decode image at URI: $uri. Check the file permissions and format.")
        val orientedBitmap = decoded.bitmap

        // Tesseract requires a software ARGB_8888 bitmap
        return if (orientedBitmap.config != Bitmap.Config.ARGB_8888) {
            val softwareBitmap = orientedBitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: run {
                    orientedBitmap.recycle()
                    error("Could not prepare this image for OCR. Try a different image.")
                }
            orientedBitmap.recycle()
            softwareBitmap
        } else {
            orientedBitmap
        }
    }

}

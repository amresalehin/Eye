package com.amresalehin.emregallery.intelligence.ocr

import android.content.Context
import com.amresalehin.emregallery.core.storage.ModelDownloadHttpClient
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * Manages Tesseract language catalog, tessdata directory layout, asset extraction,
 * on-demand traineddata downloads, and model storage cleanup.
 */
internal object TesseractModelManager {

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

    fun deleteModelStorage(context: Context, model: TesseractModel): Boolean =
        getTessdataDir(context, model).deleteRecursively().also {
            OcrSyncEvents.notifyModelInventoryChanged()
        }

    private val trainedDataLock = Any()

    private val httpClient: OkHttpClient by lazy {
        ModelDownloadHttpClient.createClient(connectTimeoutSec = 15L, readTimeoutSec = 60L)
    }

    internal fun copyBundledTrainedData(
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
}

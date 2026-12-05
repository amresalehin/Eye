package com.amresalehin.emregallery.ocr

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Manages bundled and on-demand ONNX models and character dictionaries for PP-OCRv5 Mobile.
 *
 * Lookup order for each model file:
 * 1. Already extracted/downloaded in private storage (`filesDir/ppocrv5/`).
 * 2. Bundled in APK assets (`assets/ppocrv5/`).
 * 3. On-demand HTTPS download from the configured model repository URL.
 */
object PpOcrV5ModelManager {

    const val ASSET_DIR = "ppocrv5"
    const val STORAGE_DIR_NAME = "ppocrv5"
    const val DET_MODEL_FILE = "PP-OCRv5_mobile_det.onnx"
    const val CLS_MODEL_FILE = "ch_ppocr_mobile_v2.0_cls.onnx"

    private const val PREFS_NAME = "ppocrv5_model_prefs"
    private const val KEY_BASE_URL = "model_base_url"
    private const val DEFAULT_BASE_URL =
        "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/models/ppocrv5"
    private const val MIN_ONNX_BYTES = 1024L
    private const val MIN_DICT_BYTES = 16L

    fun getStorageDir(context: Context): File =
        File(context.applicationContext.filesDir, STORAGE_DIR_NAME)

    fun detModelFile(context: Context): File = File(getStorageDir(context), DET_MODEL_FILE)

    fun clsModelFile(context: Context): File = File(getStorageDir(context), CLS_MODEL_FILE)

    fun recModelFile(context: Context, pack: PpOcrV5ScriptPack): File =
        File(getStorageDir(context), pack.recModelFile)

    fun dictFile(context: Context, pack: PpOcrV5ScriptPack): File =
        File(getStorageDir(context), pack.dictFile)

    fun getModelBaseUrl(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL)
            ?.trim()
            ?.trimEnd('/')
            ?.ifBlank { DEFAULT_BASE_URL }
            ?: DEFAULT_BASE_URL
    }

    fun setModelBaseUrl(context: Context, url: String) {
        val cleaned = url.trim().trimEnd('/')
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (cleaned.isBlank()) {
            prefs.edit().remove(KEY_BASE_URL).apply()
        } else {
            prefs.edit().putString(KEY_BASE_URL, cleaned).apply()
        }
    }

    fun isFileBundledInAssets(context: Context, fileName: String): Boolean =
        runCatching {
            context.assets.open("$ASSET_DIR/$fileName").use { true }
        }.getOrDefault(false)

    fun isCoreInstalled(context: Context): Boolean {
        val det = detModelFile(context)
        return det.isFile && det.length() >= MIN_ONNX_BYTES
    }

    fun isClsInstalled(context: Context): Boolean {
        val cls = clsModelFile(context)
        return cls.isFile && cls.length() >= MIN_ONNX_BYTES
    }

    fun isPackBundledInAssets(context: Context, pack: PpOcrV5ScriptPack): Boolean =
        isFileBundledInAssets(context, pack.recModelFile) && isFileBundledInAssets(context, pack.dictFile)

    fun isPackInstalled(context: Context, pack: PpOcrV5ScriptPack): Boolean {
        val rec = recModelFile(context, pack)
        val dict = dictFile(context, pack)
        return rec.isFile && rec.length() >= MIN_ONNX_BYTES &&
            dict.isFile && dict.length() >= MIN_DICT_BYTES
    }

    fun isPackReady(context: Context, pack: PpOcrV5ScriptPack): Boolean =
        (isCoreInstalled(context) || isFileBundledInAssets(context, DET_MODEL_FILE)) &&
            (isPackInstalled(context, pack) || isPackBundledInAssets(context, pack))

    fun installedPackCodes(context: Context): Set<String> =
        PpOcrV5ScriptPack.entries
            .filter { isPackInstalled(context, it) }
            .mapTo(mutableSetOf()) { it.code }

    fun getPackStorageBytes(context: Context, pack: PpOcrV5ScriptPack): Long {
        val recBytes = recModelFile(context, pack).let { if (it.isFile) it.length() else 0L }
        val dictBytes = dictFile(context, pack).let { if (it.isFile) it.length() else 0L }
        return recBytes + dictBytes
    }

    fun getTotalStorageBytes(context: Context): Long {
        val dir = getStorageDir(context)
        return dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    }

    /**
     * Ensures the shared detector (and optional orientation classifier) plus the requested
     * script pack(s) are extracted from assets or downloaded into private storage.
     */
    fun prepareCoreAndPacks(
        context: Context,
        packs: Collection<PpOcrV5ScriptPack>,
        onProgress: ((String) -> Unit)? = null
    ) {
        val dir = getStorageDir(context)
        if (!dir.exists() && !dir.mkdirs()) {
            error("Could not create PP-OCRv5 storage directory.")
        }
        if (!isCoreInstalled(context)) {
            onProgress?.invoke("Preparing PP-OCRv5 detector…")
            ensureFile(context, DET_MODEL_FILE, detModelFile(context), MIN_ONNX_BYTES)
        }
        // Orientation classifier improves rotated/180° text; install opportunistically if available.
        if (!isClsInstalled(context)) {
            runCatching {
                onProgress?.invoke("Preparing orientation classifier…")
                ensureFile(context, CLS_MODEL_FILE, clsModelFile(context), MIN_ONNX_BYTES)
            }
        }
        for (pack in packs.distinct()) {
            if (!isPackInstalled(context, pack)) {
                onProgress?.invoke("Installing ${pack.title}…")
                ensureFile(context, pack.recModelFile, recModelFile(context, pack), MIN_ONNX_BYTES)
                ensureFile(context, pack.dictFile, dictFile(context, pack), MIN_DICT_BYTES)
            }
        }
    }

    fun deletePack(context: Context, pack: PpOcrV5ScriptPack): Boolean {
        val recDeleted = recModelFile(context, pack).let { !it.exists() || it.delete() }
        val dictDeleted = dictFile(context, pack).let { !it.exists() || it.delete() }
        return recDeleted && dictDeleted
    }

    fun deleteAllModels(context: Context): Boolean =
        getStorageDir(context).deleteRecursively()

    private fun ensureFile(
        context: Context,
        fileName: String,
        destination: File,
        minBytes: Long
    ) {
        if (destination.isFile && destination.length() >= minBytes) return
        val parent = destination.parentFile ?: error("Invalid destination directory for $fileName")
        if (!parent.exists() && !parent.mkdirs()) {
            error("Could not create directory for $fileName")
        }
        val temporary = File(parent, "$fileName.tmp_${System.currentTimeMillis()}")
        try {
            var loaded = false
            // 1. Try bundled APK asset first
            try {
                context.assets.open("$ASSET_DIR/$fileName").use { input ->
                    temporary.outputStream().use { output -> input.copyTo(output) }
                }
                loaded = temporary.length() >= minBytes
            } catch (_: Exception) {
                loaded = false
            }

            // 2. Download on demand from configured model repository
            if (!loaded) {
                val urlString = "${getModelBaseUrl(context)}/$fileName"
                val connection = URL(urlString).openConnection() as HttpURLConnection
                connection.connectTimeout = 15_000
                connection.readTimeout = 90_000
                connection.instanceFollowRedirects = true
                try {
                    connection.connect()
                    if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                        connection.inputStream.use { input ->
                            temporary.outputStream().use { output -> input.copyTo(output) }
                        }
                    } else {
                        error("HTTP ${connection.responseCode} while fetching $urlString")
                    }
                } finally {
                    connection.disconnect()
                }
            }

            if (temporary.length() < minBytes) {
                error("Downloaded PP-OCRv5 asset '$fileName' is incomplete (${temporary.length()} bytes).")
            }
            if (destination.exists()) destination.delete()
            if (!temporary.renameTo(destination)) {
                temporary.copyTo(destination, overwrite = true)
                temporary.delete()
            }
        } catch (e: Exception) {
            temporary.delete()
            throw IllegalStateException(
                "PP-OCRv5 asset '$fileName' could not be installed: ${e.message}",
                e
            )
        }
    }
}

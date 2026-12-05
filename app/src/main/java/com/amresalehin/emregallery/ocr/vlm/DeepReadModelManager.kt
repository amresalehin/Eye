package com.amresalehin.emregallery.ocr.vlm

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Manages optional on-demand GGUF + multimodal projector downloads for Tier-2 "Deep Read" OCR.
 *
 * Weights live under `filesDir/models/ocr_vlm/<model_id>/`, separate from the retired
 * `models/local_vlm` path cleaned at startup in `GalleryApplication`.
 */
object DeepReadModelManager {

    const val STORAGE_SUBPATH = "models/ocr_vlm"
    private const val PREFS_NAME = "deep_read_ocr_prefs"
    private const val KEY_SELECTED_MODEL = "selected_model_id"
    private const val MIN_GGUF_BYTES = 1024L * 1024L // 1 MB sanity floor

    fun getRootDir(context: Context): File =
        File(context.applicationContext.filesDir, STORAGE_SUBPATH)

    fun getModelDir(context: Context, model: DeepReadModel): File =
        File(getRootDir(context), model.id)

    fun ggufFile(context: Context, model: DeepReadModel): File =
        File(getModelDir(context, model), model.ggufFileName)

    fun mmprojFile(context: Context, model: DeepReadModel): File =
        File(getModelDir(context, model), model.mmprojFileName)

    fun getSelectedModel(context: Context): DeepReadModel {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return DeepReadModel.fromId(prefs.getString(KEY_SELECTED_MODEL, DeepReadModel.DEFAULT.id))
    }

    fun setSelectedModel(context: Context, model: DeepReadModel) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SELECTED_MODEL, model.id).apply()
    }

    fun isModelInstalled(context: Context, model: DeepReadModel): Boolean {
        val gguf = ggufFile(context, model)
        val mmproj = mmprojFile(context, model)
        return gguf.isFile && gguf.length() >= MIN_GGUF_BYTES &&
            mmproj.isFile && mmproj.length() >= MIN_GGUF_BYTES
    }

    fun getModelStorageBytes(context: Context, model: DeepReadModel): Long {
        val ggufBytes = ggufFile(context, model).let { if (it.isFile) it.length() else 0L }
        val mmprojBytes = mmprojFile(context, model).let { if (it.isFile) it.length() else 0L }
        return ggufBytes + mmprojBytes
    }

    fun getTotalStorageBytes(context: Context): Long {
        val root = getRootDir(context)
        if (!root.exists()) return 0L
        return root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun downloadModel(
        context: Context,
        model: DeepReadModel,
        onProgress: ((downloadedBytes: Long, totalBytes: Long, stage: String) -> Unit)? = null
    ) {
        val dir = getModelDir(context, model)
        if (!dir.exists() && !dir.mkdirs()) {
            error("Could not create Deep Read model directory.")
        }
        downloadFile(
            urlString = "${model.defaultBaseUrl}/${model.mmprojFileName}",
            destination = mmprojFile(context, model),
            stageLabel = "Downloading vision projector (${model.shortName})…",
            onProgress = onProgress
        )
        downloadFile(
            urlString = "${model.defaultBaseUrl}/${model.ggufFileName}",
            destination = ggufFile(context, model),
            stageLabel = "Downloading ${model.title}…",
            onProgress = onProgress
        )
    }

    fun deleteModel(context: Context, model: DeepReadModel): Boolean =
        getModelDir(context, model).deleteRecursively()

    private fun downloadFile(
        urlString: String,
        destination: File,
        stageLabel: String,
        onProgress: ((Long, Long, String) -> Unit)?
    ) {
        if (destination.isFile && destination.length() >= MIN_GGUF_BYTES) return
        val temp = File(destination.parentFile, "${destination.name}.tmp_${System.currentTimeMillis()}")
        try {
            val connection = URL(urlString).openConnection() as HttpURLConnection
            connection.connectTimeout = 20_000
            connection.readTimeout = 120_000
            connection.instanceFollowRedirects = true
            try {
                connection.connect()
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    error("HTTP ${connection.responseCode} while downloading $urlString")
                }
                val total = connection.contentLengthLong.coerceAtLeast(0L)
                var downloaded = 0L
                var lastReportTime = 0L
                val buffer = ByteArray(64 * 1024)
                connection.inputStream.use { input ->
                    temp.outputStream().use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportTime >= 250L || (total > 0L && downloaded >= total)) {
                                lastReportTime = now
                                onProgress?.invoke(downloaded, total, stageLabel)
                            }
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            if (temp.length() < MIN_GGUF_BYTES) {
                error("Downloaded model file '${destination.name}' is incomplete.")
            }
            if (destination.exists()) destination.delete()
            if (!temp.renameTo(destination)) {
                temp.copyTo(destination, overwrite = true)
                temp.delete()
            }
        } catch (e: Exception) {
            temp.delete()
            throw IllegalStateException("Deep Read download failed: ${e.message}", e)
        }
    }
}

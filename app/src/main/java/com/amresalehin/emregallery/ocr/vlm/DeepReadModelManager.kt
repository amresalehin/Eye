package com.amresalehin.emregallery.ocr.vlm

import android.content.Context
import android.os.SystemClock
import com.amresalehin.emregallery.AppNotifications
import com.amresalehin.emregallery.data.ModelDownloadHttpClient
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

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
    private const val KEY_CUSTOM_OCR_PROMPT = "custom_ocr_prompt"
    private const val MIN_GGUF_BYTES = 1024L * 1024L // 1 MB sanity floor
    private val GGUF_MAGIC = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())

    private val httpClient: OkHttpClient by lazy {
        ModelDownloadHttpClient.createClient(connectTimeoutSec = 30L, readTimeoutSec = 120L, writeTimeoutSec = 30L)
    }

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
        val saved = DeepReadModel.fromId(prefs.getString(KEY_SELECTED_MODEL, DeepReadModel.DEFAULT.id))
        return if (saved.supportsGeneralVision) DeepReadModel.DEFAULT else saved
    }

    fun setSelectedModel(context: Context, model: DeepReadModel) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val safeModel = if (model.supportsGeneralVision) DeepReadModel.DEFAULT else model
        prefs.edit().putString(KEY_SELECTED_MODEL, safeModel.id).apply()
        com.amresalehin.emregallery.ocr.OcrSyncEvents.notifySelectedDeepReadModelChanged(safeModel.id)
    }

    fun getCustomOcrPrompt(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_CUSTOM_OCR_PROMPT, "").orEmpty()
    }

    fun setCustomOcrPrompt(context: Context, prompt: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) {
            prefs.edit().remove(KEY_CUSTOM_OCR_PROMPT).apply()
        } else {
            prefs.edit().putString(KEY_CUSTOM_OCR_PROMPT, trimmed).apply()
        }
    }

    fun resolveOcrPrompt(context: Context, model: DeepReadModel): String {
        val custom = getCustomOcrPrompt(context).trim()
        return custom.ifBlank { model.defaultPrompt }
    }

    fun isValidGgufFile(file: File): Boolean {
        if (!file.isFile || file.length() < MIN_GGUF_BYTES) return false
        return runCatching {
            val header = ByteArray(4)
            RandomAccessFile(file, "r").use { raf ->
                if (raf.read(header) != 4) return false
            }
            header.contentEquals(GGUF_MAGIC)
        }.getOrDefault(false)
    }

    private const val MIN_ONNX_BYTES = 512L * 1024L // 512 KB sanity floor
    private const val MIN_JSON_BYTES = 1024L        // 1 KB sanity floor

    fun isValidOnnxFile(file: File): Boolean {
        if (!file.isFile || file.length() < MIN_ONNX_BYTES) return false
        return runCatching {
            val header = ByteArray(16)
            RandomAccessFile(file, "r").use { raf ->
                if (raf.read(header) < 8) return false
            }
            val headStr = String(header, Charsets.US_ASCII).trimStart().lowercase()
            !headStr.startsWith("<!doctype") && !headStr.startsWith("<html") && !headStr.startsWith("version https://git-lfs")
        }.getOrDefault(false)
    }

    fun isValidJsonFile(file: File): Boolean {
        if (!file.isFile || file.length() < MIN_JSON_BYTES) return false
        return runCatching {
            val header = ByteArray(16)
            RandomAccessFile(file, "r").use { raf ->
                if (raf.read(header) < 2) return false
            }
            String(header, Charsets.UTF_8).trimStart().startsWith("{")
        }.getOrDefault(false)
    }

    fun isModelInstalled(context: Context, model: DeepReadModel): Boolean {
        if (model.isOnnxFlorence2) {
            val dir = getModelDir(context, model)
            return Florence2OnnxEngine.REQUIRED_FILES.all { req ->
                val f = File(dir, req.localFileName)
                if (req.isJson) isValidJsonFile(f) else isValidOnnxFile(f)
            }
        }
        return isValidGgufFile(ggufFile(context, model)) && isValidGgufFile(mmprojFile(context, model))
    }

    fun getModelStorageBytes(context: Context, model: DeepReadModel): Long {
        if (model.isOnnxFlorence2) {
            val dir = getModelDir(context, model)
            return Florence2OnnxEngine.REQUIRED_FILES.sumOf { req ->
                val f = File(dir, req.localFileName)
                if (f.isFile) f.length() else 0L
            }
        }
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
        val appCtx = context.applicationContext
        val dir = getModelDir(appCtx, model)
        if (!dir.exists() && !dir.mkdirs()) {
            error("Could not create Deep Read model directory.")
        }
        val notifId = AppNotifications.modelDownloadNotificationId("deep_read_${model.id}")
        val openIntent = AppNotifications.createOpenOcrSettingsPendingIntent(appCtx)
        var lastNotifMs = 0L

        fun notifyModelProgress(downloadedBytes: Long, totalBytes: Long, force: Boolean = false) {
            val now = SystemClock.elapsedRealtime()
            if (!force && now - lastNotifMs < 450L) return
            lastNotifMs = now
            val pct = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else -1
            val detail = AppNotifications.formatDownloadDetail(downloadedBytes, totalBytes)
            AppNotifications.showTaskProgressNotification(
                context = appCtx,
                channelId = AppNotifications.CHANNEL_DOWNLOADS,
                notificationId = notifId,
                title = model.shortName,
                detailText = detail,
                progressPercent = pct,
                contentIntent = openIntent
            )
        }

        val combinedProgress: (Long, Long, String) -> Unit = { downloaded, total, stage ->
            notifyModelProgress(downloaded, total)
            onProgress?.invoke(downloaded, total, stage)
        }

        val needsDownload = !isModelInstalled(appCtx, model)
        if (needsDownload) {
            notifyModelProgress(0L, 0L, force = true)
        }
        try {
            if (model.isOnnxFlorence2) {
                val files = Florence2OnnxEngine.REQUIRED_FILES
                files.forEachIndexed { idx, req ->
                    val dest = File(dir, req.localFileName)
                    val stage = "Downloading ${model.shortName} (${idx + 1}/${files.size})…"
                    downloadValidatedFile(
                        urlString = "${model.defaultBaseUrl}/${req.remoteRelativePath}",
                        destination = dest,
                        stageLabel = stage,
                        validator = { f -> if (req.isJson) isValidJsonFile(f) else isValidOnnxFile(f) },
                        invalidMessage = "Downloaded file '${dest.name}' is not a valid ${if (req.isJson) "JSON tokenizer" else "ONNX model"}.",
                        onProgress = { fileDone, fileTotal, st ->
                            val frac = if (fileTotal > 0L) (fileDone.toDouble() / fileTotal.toDouble()).coerceIn(0.0, 1.0) else 0.0
                            val overallPct = (((idx.toDouble() + frac) / files.size.toDouble()) * 1000.0).toLong().coerceIn(0L, 1000L)
                            combinedProgress(overallPct, 1000L, st)
                        }
                    )
                }
            } else {
                downloadValidatedFile(
                    urlString = "${model.defaultBaseUrl}/${model.mmprojFileName}",
                    destination = mmprojFile(appCtx, model),
                    stageLabel = "Downloading vision projector (${model.shortName})…",
                    validator = ::isValidGgufFile,
                    invalidMessage = "Downloaded file '${model.mmprojFileName}' is not a valid GGUF binary.",
                    onProgress = combinedProgress
                )
                downloadValidatedFile(
                    urlString = "${model.defaultBaseUrl}/${model.ggufFileName}",
                    destination = ggufFile(appCtx, model),
                    stageLabel = "Downloading ${model.title}…",
                    validator = ::isValidGgufFile,
                    invalidMessage = "Downloaded file '${model.ggufFileName}' is not a valid GGUF binary.",
                    onProgress = combinedProgress
                )
            }
            com.amresalehin.emregallery.ocr.OcrSyncEvents.notifyModelInventoryChanged()
            if (needsDownload) {
                AppNotifications.showTaskResultNotification(
                    context = appCtx,
                    channelId = AppNotifications.CHANNEL_DOWNLOADS,
                    notificationId = notifId,
                    title = model.shortName,
                    detailText = "Model ready",
                    contentIntent = openIntent
                )
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            AppNotifications.safeCancel(appCtx, notifId)
            throw ce
        } catch (t: Throwable) {
            if (needsDownload) {
                AppNotifications.showTaskResultNotification(
                    context = appCtx,
                    channelId = AppNotifications.CHANNEL_DOWNLOADS,
                    notificationId = notifId,
                    title = model.shortName,
                    detailText = "Download failed",
                    contentIntent = openIntent
                )
            }
            throw t
        }
    }

    fun deleteModel(context: Context, model: DeepReadModel): Boolean {
        if (model.isOnnxFlorence2) {
            Florence2OnnxEngine.release()
        } else {
            LlamaCppBridge.release()
        }
        return getModelDir(context, model).deleteRecursively().also {
            com.amresalehin.emregallery.ocr.OcrSyncEvents.notifyModelInventoryChanged()
        }
    }

    private val downloadLock = Any()

    private fun downloadValidatedFile(
        urlString: String,
        destination: File,
        stageLabel: String,
        validator: (File) -> Boolean,
        invalidMessage: String,
        onProgress: ((Long, Long, String) -> Unit)?
    ) {
        synchronized(downloadLock) {
            if (validator(destination)) return
            val candidates = ModelDownloadHttpClient.expandWithMirrorFallbacks(urlString)
            var lastError: Throwable? = null
            for (candidateUrl in candidates) {
                val result = runCatching {
                    downloadFileFromUrl(candidateUrl, destination, stageLabel, validator, invalidMessage, onProgress)
                }
                if (result.isSuccess) return
                val err = result.exceptionOrNull()
                if (err is kotlinx.coroutines.CancellationException) throw err
                lastError = err
            }
            throw (lastError ?: IllegalStateException("Deep Read download failed for $urlString"))
        }
    }

    private fun downloadFileFromUrl(
        urlString: String,
        destination: File,
        stageLabel: String,
        validator: (File) -> Boolean,
        invalidMessage: String,
        onProgress: ((Long, Long, String) -> Unit)?
    ) {
        val partFile = File(destination.parentFile, "${destination.name}.part")
        try {
            var retriedRange = false
            while (true) {
                val existingBytes = if (partFile.isFile) partFile.length() else 0L
                val requestBuilder = Request.Builder()
                    .url(urlString)
                    .header("User-Agent", "EmreGallery/1.0 (Android)")
                if (existingBytes > 0L) {
                    requestBuilder.header("Range", "bytes=$existingBytes-")
                }

                var shouldRetryFromZero = false
                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val isPartial = response.code == 206 && existingBytes > 0L
                    if (!response.isSuccessful && !isPartial) {
                        if (response.code == 416 && existingBytes > 0L && !retriedRange) {
                            partFile.delete()
                            retriedRange = true
                            shouldRetryFromZero = true
                            return@use
                        }
                        if (response.code == 416 && existingBytes > 0L) {
                            partFile.delete()
                        }
                        error("HTTP ${response.code} while downloading $urlString")
                    }

                    val body = response.body ?: error("Empty response body for $urlString")
                    val contentLength = body.contentLength()
                    val resumeOffset = if (isPartial) existingBytes else 0L
                    val totalBytes = if (contentLength > 0L) resumeOffset + contentLength else 0L

                    var downloaded = resumeOffset
                    var lastReportTime = 0L
                    val buffer = ByteArray(64 * 1024)

                    body.byteStream().use { input ->
                        FileOutputStream(partFile, isPartial).use { output ->
                            while (true) {
                                if (Thread.currentThread().isInterrupted) {
                                    throw kotlinx.coroutines.CancellationException("Deep Read download cancelled")
                                }
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportTime >= 250L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                    lastReportTime = now
                                    onProgress?.invoke(downloaded, totalBytes, stageLabel)
                                }
                            }
                        }
                    }
                }
                if (!shouldRetryFromZero) break
            }

            if (!validator(partFile)) {
                partFile.delete()
                error(invalidMessage)
            }
            if (destination.exists()) destination.delete()
            if (!partFile.renameTo(destination)) {
                partFile.copyTo(destination, overwrite = true)
                partFile.delete()
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw IllegalStateException("Deep Read download failed: ${e.message}", e)
        }
    }
}

package com.amresalehin.emregallery.ai

import android.content.Context
import android.net.Uri
import android.os.StatFs
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

enum class LocalModelInstallStatus {
    NOT_DOWNLOADED,
    DOWNLOADING,
    READY,
    FAILED
}

data class LocalModelDownloadState(
    val modelId: String,
    val status: LocalModelInstallStatus = LocalModelInstallStatus.NOT_DOWNLOADED,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val stageLabel: String = "",
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)
}

/**
 * Manages on-device GGUF + mmproj model files with WorkManager foreground downloads,
 * HTTP Range resume, exact byte-length + GGUF header verification, storage checks,
 * SAF custom import, and automatic synchronization with AiPreferencesManager.
 */
object LocalAiModelManager {

    private const val MODELS_ROOT_SUBDIR = "models/local_vlm"
    private const val STORAGE_HEADROOM_BYTES = 256L * 1024L * 1024L
    private const val MIN_VALID_GGUF_BYTES = 1_024L * 1024L
    private const val STAGE_QUEUED = "Queued"

    private val activeDownloads = ConcurrentHashMap.newKeySet<String>()

    private val _states = MutableStateFlow<Map<String, LocalModelDownloadState>>(emptyMap())
    val states: StateFlow<Map<String, LocalModelDownloadState>> = _states.asStateFlow()

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            // Never follow an https -> http redirect: that would let a network attacker swap model weights.
            .followSslRedirects(false)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun getRootDir(context: Context): File =
        File(context.applicationContext.filesDir, MODELS_ROOT_SUBDIR)

    fun getModelDir(context: Context, modelId: String): File =
        File(getRootDir(context), modelId)

    fun getModelFile(context: Context, spec: LocalVlmSpec): File =
        File(getModelDir(context, spec.id), spec.modelFilename)

    fun getMmprojFile(context: Context, spec: LocalVlmSpec): File =
        File(getModelDir(context, spec.id), spec.mmprojFilename)

    fun isModelInstalled(context: Context, spec: LocalVlmSpec): Boolean {
        val modelFile = getModelFile(context, spec)
        val mmprojFile = getMmprojFile(context, spec)
        val minModelBytes = expectedMinBytesFor(spec.modelExpectedBytes, spec.isCustom)
        val minMmprojBytes = expectedMinBytesFor(spec.mmprojExpectedBytes, spec.isCustom)
        return isValidGgufFile(modelFile, minModelBytes) &&
            isValidGgufFile(mmprojFile, minMmprojBytes)
    }

    fun isModelInstalledById(context: Context, modelId: String): Boolean {
        val spec = LocalVlmRegistry.findById(context, modelId) ?: return false
        return isModelInstalled(context, spec)
    }

    fun getInstalledBytes(context: Context, spec: LocalVlmSpec): Long {
        if (!isModelInstalled(context, spec)) return 0L
        return getModelFile(context, spec).length() + getMmprojFile(context, spec).length()
    }

    fun getTotalInstalledBytes(context: Context): Long =
        LocalVlmRegistry.allModels(context).sumOf { getInstalledBytes(context, it) }

    fun refreshStates(context: Context) {
        val appContext = context.applicationContext
        val all = LocalVlmRegistry.allModels(appContext)
        _states.update { current ->
            buildMap {
                all.forEach { spec ->
                    val existing = current[spec.id]
                    if (existing?.status == LocalModelInstallStatus.DOWNLOADING &&
                        (activeDownloads.contains(spec.id) || existing.stageLabel == STAGE_QUEUED)
                    ) {
                        put(spec.id, existing)
                    } else if (isModelInstalled(appContext, spec)) {
                        val size = getInstalledBytes(appContext, spec)
                        put(
                            spec.id,
                            LocalModelDownloadState(
                                modelId = spec.id,
                                status = LocalModelInstallStatus.READY,
                                bytesDownloaded = size,
                                totalBytes = size,
                                stageLabel = "Ready"
                            )
                        )
                    } else {
                        put(
                            spec.id,
                            LocalModelDownloadState(
                                modelId = spec.id,
                                status = LocalModelInstallStatus.NOT_DOWNLOADED,
                                bytesDownloaded = 0L,
                                totalBytes = spec.totalExpectedBytes
                            )
                        )
                    }
                }
            }
        }
    }

    fun startDownload(context: Context, modelId: String) {
        val appContext = context.applicationContext
        val spec = LocalVlmRegistry.findById(appContext, modelId) ?: return
        if (spec.modelUrl.isBlank() || spec.mmprojUrl.isBlank()) return
        if (activeDownloads.contains(modelId)) return

        updateState(
            spec.id,
            LocalModelDownloadState(
                modelId = spec.id,
                status = LocalModelInstallStatus.DOWNLOADING,
                bytesDownloaded = currentPartialBytes(appContext, spec),
                totalBytes = spec.totalExpectedBytes,
                stageLabel = STAGE_QUEUED
            )
        )

        val request = OneTimeWorkRequestBuilder<LocalModelDownloadWorker>()
            .setInputData(workDataOf(LocalModelDownloadWorker.KEY_MODEL_ID to modelId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .addTag(LocalModelDownloadWorker.uniqueWorkName(modelId))
            .build()

        WorkManager.getInstance(appContext).enqueueUniqueWork(
            LocalModelDownloadWorker.uniqueWorkName(modelId),
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun cancelDownload(context: Context, modelId: String) {
        val appContext = context.applicationContext
        WorkManager.getInstance(appContext)
            .cancelUniqueWork(LocalModelDownloadWorker.uniqueWorkName(modelId))
        activeDownloads.remove(modelId)

        val spec = LocalVlmRegistry.findById(appContext, modelId)
        if (spec != null) {
            val dir = getModelDir(appContext, spec.id)
            File(dir, "${spec.modelFilename}.part").delete()
            File(dir, "${spec.mmprojFilename}.part").delete()
            updateState(
                modelId = spec.id,
                state = LocalModelDownloadState(
                    modelId = spec.id,
                    status = if (isModelInstalled(appContext, spec)) {
                        LocalModelInstallStatus.READY
                    } else {
                        LocalModelInstallStatus.NOT_DOWNLOADED
                    },
                    totalBytes = spec.totalExpectedBytes
                )
            )
        }
    }

    internal suspend fun executeDownloadForWorker(
        context: Context,
        modelId: String,
        onNotificationProgress: (LocalModelDownloadState) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val spec = LocalVlmRegistry.findById(appContext, modelId)
            ?: error("Unknown local model: $modelId")

        if (!activeDownloads.add(modelId)) return@withContext
        try {
            downloadSpec(appContext, spec, onNotificationProgress)
            AiPreferencesManager(appContext).upsertLocalModelProvider(
                spec = spec,
                selectIfNoConfiguredProvider = true
            )
            refreshStates(appContext)
        } catch (cancelled: CancellationException) {
            updateState(
                modelId = spec.id,
                state = LocalModelDownloadState(
                    modelId = spec.id,
                    status = if (isModelInstalled(appContext, spec)) {
                        LocalModelInstallStatus.READY
                    } else {
                        LocalModelInstallStatus.NOT_DOWNLOADED
                    },
                    bytesDownloaded = 0L,
                    totalBytes = spec.totalExpectedBytes
                )
            )
            throw cancelled
        } catch (err: Exception) {
            // Preserve .part files on transient failures so Retry resumes cleanly
            updateState(
                modelId = spec.id,
                state = LocalModelDownloadState(
                    modelId = spec.id,
                    status = LocalModelInstallStatus.FAILED,
                    bytesDownloaded = currentPartialBytes(appContext, spec),
                    totalBytes = spec.totalExpectedBytes,
                    errorMessage = err.message ?: "Download failed"
                )
            )
            throw err
        } finally {
            activeDownloads.remove(modelId)
        }
    }

    suspend fun deleteModel(context: Context, modelId: String) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        WorkManager.getInstance(appContext)
            .cancelUniqueWork(LocalModelDownloadWorker.uniqueWorkName(modelId))
        activeDownloads.remove(modelId)
        LocalLlamaVlmEngine.unloadIfMatching(modelId)

        val spec = LocalVlmRegistry.findById(appContext, modelId)
        val dir = getModelDir(appContext, modelId)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
        if (spec?.isCustom == true) {
            LocalVlmRegistry.removeCustomModel(appContext, modelId)
        }
        AiPreferencesManager(appContext).removeLocalModelProvider(modelId)
        refreshStates(appContext)
    }

    suspend fun importCustomModel(
        context: Context,
        displayName: String,
        modelUri: Uri,
        mmprojUri: Uri
    ): Result<LocalVlmSpec> = withContext(Dispatchers.IO) {
        try {
            val appContext = context.applicationContext
            val cleanName = displayName.trim().ifBlank { "Custom GGUF" }
            val id = "local_custom_${UUID.randomUUID().toString().take(8)}"
            val dir = getModelDir(appContext, id)
            if (!dir.exists() && !dir.mkdirs()) {
                error("Could not create local model directory.")
            }
            val modelFile = File(dir, "model.gguf")
            val mmprojFile = File(dir, "mmproj.gguf")
            try {
                copyUriToFile(appContext, modelUri, modelFile)
                require(isValidGgufFile(modelFile)) { "Selected model file is not a valid GGUF file." }

                copyUriToFile(appContext, mmprojUri, mmprojFile)
                require(isValidGgufFile(mmprojFile)) { "Selected vision projector is not a valid GGUF file." }

                val inferredStyle = when {
                    cleanName.contains("qwen3.5", ignoreCase = true) ||
                        cleanName.contains("qwen 3.5", ignoreCase = true) ->
                        LocalVlmPromptStyle.CHATML_QWEN35_NO_THINK
                    cleanName.contains("smolvlm", ignoreCase = true) ->
                        LocalVlmPromptStyle.CHATML_SMOLVLM
                    cleanName.contains("qwen", ignoreCase = true) ->
                        LocalVlmPromptStyle.CHATML_QWEN25_VL
                    else -> LocalVlmPromptStyle.CHATML_GENERIC
                }

                val spec = LocalVlmSpec(
                    id = id,
                    displayName = cleanName,
                    quantLabel = "Imported",
                    modelFilename = modelFile.name,
                    modelUrl = "",
                    modelExpectedBytes = modelFile.length(),
                    mmprojFilename = mmprojFile.name,
                    mmprojUrl = "",
                    mmprojExpectedBytes = mmprojFile.length(),
                    promptStyle = inferredStyle,
                    isCustom = true
                )
                LocalVlmRegistry.saveCustomModel(appContext, spec)
                AiPreferencesManager(appContext).upsertLocalModelProvider(
                    spec = spec,
                    selectIfNoConfiguredProvider = true
                )
                refreshStates(appContext)
                Result.success(spec)
            } catch (e: Throwable) {
                // Covers cancellation too: never leave a half-copied multi-GB import behind.
                dir.deleteRecursively()
                throw e
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    private suspend fun downloadSpec(
        context: Context,
        spec: LocalVlmSpec,
        onNotificationProgress: (LocalModelDownloadState) -> Unit
    ) {
        val dir = getModelDir(context, spec.id)
        if (!dir.exists() && !dir.mkdirs()) {
            error("Unable to create storage folder for ${spec.displayName}.")
        }

        val modelTarget = getModelFile(context, spec)
        val mmprojTarget = getMmprojFile(context, spec)
        val minModelBytes = expectedMinBytesFor(spec.modelExpectedBytes, spec.isCustom)
        val minMmprojBytes = expectedMinBytesFor(spec.mmprojExpectedBytes, spec.isCustom)

        val modelPartBytes = File(dir, "${spec.modelFilename}.part").takeIf { it.isFile }?.length() ?: 0L
        val mmprojPartBytes = File(dir, "${spec.mmprojFilename}.part").takeIf { it.isFile }?.length() ?: 0L

        val needModelBytes = if (isValidGgufFile(modelTarget, minModelBytes)) {
            0L
        } else {
            (spec.modelExpectedBytes - modelPartBytes).coerceAtLeast(0L)
        }
        val needMmprojBytes = if (isValidGgufFile(mmprojTarget, minMmprojBytes)) {
            0L
        } else {
            (spec.mmprojExpectedBytes - mmprojPartBytes).coerceAtLeast(0L)
        }
        val requiredFree = needModelBytes + needMmprojBytes + STORAGE_HEADROOM_BYTES
        val availableBytes = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        require(availableBytes >= requiredFree) {
            val needGb = String.format(Locale.US, "%.2f", requiredFree / 1_000_000_000.0)
            "Not enough free storage (need at least $needGb GB)."
        }

        val totalExpected = spec.totalExpectedBytes
        val initialState = LocalModelDownloadState(
            modelId = spec.id,
            status = LocalModelInstallStatus.DOWNLOADING,
            bytesDownloaded = currentPartialBytes(context, spec),
            totalBytes = totalExpected,
            stageLabel = "Weights"
        )
        updateState(spec.id, initialState)
        onNotificationProgress(initialState)

        if (!isValidGgufFile(modelTarget, minModelBytes)) {
            downloadFileResumable(
                url = spec.modelUrl,
                targetFile = modelTarget,
                minExpectedBytes = minModelBytes,
                baseOffsetBytes = 0L,
                combinedTotalBytes = totalExpected,
                modelId = spec.id,
                stageLabel = "Weights",
                onNotificationProgress = onNotificationProgress
            )
        }

        val modelSize = modelTarget.length()
        if (!isValidGgufFile(mmprojTarget, minMmprojBytes)) {
            downloadFileResumable(
                url = spec.mmprojUrl,
                targetFile = mmprojTarget,
                minExpectedBytes = minMmprojBytes,
                baseOffsetBytes = modelSize,
                combinedTotalBytes = maxOf(totalExpected, modelSize + spec.mmprojExpectedBytes),
                modelId = spec.id,
                stageLabel = "Vision encoder",
                onNotificationProgress = onNotificationProgress
            )
        }

        require(isValidGgufFile(modelTarget, minModelBytes) && isValidGgufFile(mmprojTarget, minMmprojBytes)) {
            "Downloaded model files failed GGUF verification."
        }
    }

    private suspend fun downloadFileResumable(
        url: String,
        targetFile: File,
        minExpectedBytes: Long,
        baseOffsetBytes: Long,
        combinedTotalBytes: Long,
        modelId: String,
        stageLabel: String,
        onNotificationProgress: (LocalModelDownloadState) -> Unit,
        allowRangeRetry: Boolean = true
    ) {
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        var existingBytes = if (partFile.isFile) partFile.length() else 0L

        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "EmreGallery/1.0 (Android)")
            .header("Accept-Encoding", "identity")
        if (existingBytes > 0L) {
            requestBuilder.header("Range", "bytes=$existingBytes-")
        }

        var downloaded: Long
        var fileTotal: Long

        downloadClient.newCall(requestBuilder.build()).execute().use { response ->
            if (response.code == 416 && existingBytes > 0L) {
                // "bytes */<total>": if the partial file already holds every byte, finish it
                // instead of throwing away (and re-downloading) gigabytes.
                val serverTotal = response.header("Content-Range").orEmpty()
                    .substringAfter("*/", "")
                    .trim()
                    .toLongOrNull()
                if (serverTotal != null && serverTotal == existingBytes) {
                    downloaded = existingBytes
                    fileTotal = existingBytes
                    return@use
                }
            }
            if (response.code == 416 && allowRangeRetry) {
                partFile.delete()
                downloadFileResumable(
                    url = url,
                    targetFile = targetFile,
                    minExpectedBytes = minExpectedBytes,
                    baseOffsetBytes = baseOffsetBytes,
                    combinedTotalBytes = combinedTotalBytes,
                    modelId = modelId,
                    stageLabel = stageLabel,
                    onNotificationProgress = onNotificationProgress,
                    allowRangeRetry = false
                )
                return
            }
            if (!response.isSuccessful) {
                error("Download failed (HTTP ${response.code}) for ${targetFile.name}.")
            }

            val body = response.body ?: error("Empty response body for ${targetFile.name}.")
            var isPartial = response.code == 206
            if (isPartial && existingBytes > 0L) {
                val contentRange = response.header("Content-Range").orEmpty()
                if (!contentRange.startsWith("bytes $existingBytes-", ignoreCase = true)) {
                    // Server returned an unexpected range offset; restart cleanly once
                    if (allowRangeRetry) {
                        partFile.delete()
                        downloadFileResumable(
                            url = url,
                            targetFile = targetFile,
                            minExpectedBytes = minExpectedBytes,
                            baseOffsetBytes = baseOffsetBytes,
                            combinedTotalBytes = combinedTotalBytes,
                            modelId = modelId,
                            stageLabel = stageLabel,
                            onNotificationProgress = onNotificationProgress,
                            allowRangeRetry = false
                        )
                        return
                    }
                    isPartial = false
                }
            }
            if (!isPartial && existingBytes > 0L) {
                partFile.delete()
                existingBytes = 0L
            }

            val contentLength = body.contentLength()
            fileTotal = if (contentLength > 0L) existingBytes + contentLength else 0L
            val effectiveCombinedTotal = maxOf(combinedTotalBytes, baseOffsetBytes + fileTotal)
            downloaded = existingBytes

            FileOutputStream(partFile, isPartial).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var lastEmitMs = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 150L) {
                            lastEmitMs = now
                            val state = LocalModelDownloadState(
                                modelId = modelId,
                                status = LocalModelInstallStatus.DOWNLOADING,
                                bytesDownloaded = baseOffsetBytes + downloaded,
                                totalBytes = effectiveCombinedTotal,
                                stageLabel = stageLabel
                            )
                            updateState(modelId, state)
                            onNotificationProgress(state)
                        }
                    }
                    out.flush()
                }
            }

            val finalTick = LocalModelDownloadState(
                modelId = modelId,
                status = LocalModelInstallStatus.DOWNLOADING,
                bytesDownloaded = baseOffsetBytes + downloaded,
                totalBytes = effectiveCombinedTotal,
                stageLabel = stageLabel
            )
            updateState(modelId, finalTick)
            onNotificationProgress(finalTick)
        }

        // Strict completeness check: preserve .part on premature EOF so Retry resumes
        if (fileTotal > 0L && downloaded < fileTotal) {
            throw IOException("Download interrupted; tap Retry to resume.")
        }
        if (!isValidGgufFile(partFile, minExpectedBytes)) {
            if (fileTotal <= 0L && partFile.length() < minExpectedBytes) {
                throw IOException("Download incomplete; tap Retry to resume.")
            }
            partFile.delete()
            error("Downloaded file ${targetFile.name} is not a valid GGUF artifact.")
        }

        if (targetFile.exists()) targetFile.delete()
        if (!partFile.renameTo(targetFile)) {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
        }
    }

    private fun currentPartialBytes(context: Context, spec: LocalVlmSpec): Long {
        val dir = getModelDir(context, spec.id)
        val modelTarget = getModelFile(context, spec)
        val mmprojTarget = getMmprojFile(context, spec)
        val modelBytes = when {
            modelTarget.isFile -> modelTarget.length()
            else -> File(dir, "${spec.modelFilename}.part").takeIf { it.isFile }?.length() ?: 0L
        }
        val mmprojBytes = when {
            mmprojTarget.isFile -> mmprojTarget.length()
            else -> File(dir, "${spec.mmprojFilename}.part").takeIf { it.isFile }?.length() ?: 0L
        }
        return modelBytes + mmprojBytes
    }

    private fun expectedMinBytesFor(expectedBytes: Long, isCustom: Boolean): Long {
        if (isCustom || expectedBytes <= 0L) return MIN_VALID_GGUF_BYTES
        return maxOf(MIN_VALID_GGUF_BYTES, (expectedBytes * 0.85).toLong())
    }

    private suspend fun copyUriToFile(context: Context, uri: Uri, dest: File) {
        val input = context.contentResolver.openInputStream(uri)
            ?: error("Unable to open selected file.")
        input.use { src ->
            FileOutputStream(dest).use { dst ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    coroutineContext.ensureActive()
                    val read = src.read(buffer)
                    if (read == -1) break
                    dst.write(buffer, 0, read)
                }
                dst.flush()
            }
        }
    }

    internal fun isValidGgufFile(file: File, minBytes: Long = MIN_VALID_GGUF_BYTES): Boolean {
        if (!file.isFile || file.length() < minBytes) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val magic = ByteArray(4)
                if (raf.read(magic) != 4) return false
                magic[0] == 'G'.code.toByte() &&
                    magic[1] == 'G'.code.toByte() &&
                    magic[2] == 'U'.code.toByte() &&
                    magic[3] == 'F'.code.toByte()
            }
        }.getOrDefault(false)
    }

    private fun updateState(modelId: String, state: LocalModelDownloadState) {
        _states.update { current -> current + (modelId to state) }
    }
}

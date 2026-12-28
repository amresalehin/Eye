package com.amresalehin.emregallery.people.engine

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

enum class YoloModelState {
    NOT_DOWNLOADED,
    DOWNLOADING,
    INSTALLED_AND_VALID,
    CORRUPT_OR_INCOMPLETE
}

data class YoloModelArtifact(
    val filename: String,
    val expectedMinBytes: Long,
    val sha256Hex: String,
    val downloadUrl: String
)

/**
 * Manages the on-device ONNX models for the YOLO face pipeline:
 * 1. YOLOv5n-Face (640x640 detector + 5 landmarks)
 * 2. MobileFaceNet (112x112 aligned RGB -> L2-normalized embedding)
 */
object YoloFaceModelManager {

    val REQUIRED_ARTIFACTS = listOf(
        YoloModelArtifact(
            filename = YoloFaceConstants.DETECTOR_FILENAME,
            expectedMinBytes = 10_000_000L,
            sha256Hex = "eb244a06e36999db732b317c2b30fa113cd6cfc1a397eaf738f2d6f33c01f640",
            downloadUrl = "https://github.com/yakhyo/yolov5-face-onnx-inference/releases/download/weights/yolov5n_face.onnx"
        ),
        YoloModelArtifact(
            filename = YoloFaceConstants.EMBEDDER_FILENAME,
            expectedMinBytes = 10_000_000L,
            sha256Hex = "9cc6e4a75f0e2bf0b1aed94578f144d15175f357bdc05e815e5c4a02b319eb4f",
            downloadUrl = "https://huggingface.co/deepghs/insightface/resolve/main/buffalo_s/w600k_mbf.onnx"
        )
    )

    fun getModelDir(context: Context): File = File(context.filesDir, YoloFaceConstants.MODEL_SUBDIR)

    fun getDetectorFile(context: Context): File = File(getModelDir(context), YoloFaceConstants.DETECTOR_FILENAME)

    fun getEmbedderFile(context: Context): File = File(getModelDir(context), YoloFaceConstants.EMBEDDER_FILENAME)

    fun isInstalled(context: Context): Boolean = getModelState(context) == YoloModelState.INSTALLED_AND_VALID

    fun getModelState(context: Context): YoloModelState {
        val dir = getModelDir(context)
        if (!dir.exists()) return YoloModelState.NOT_DOWNLOADED
        var allPresent = true
        for (artifact in REQUIRED_ARTIFACTS) {
            val file = File(dir, artifact.filename)
            if (!file.exists()) {
                allPresent = false
            } else if (file.length() < artifact.expectedMinBytes) {
                return YoloModelState.CORRUPT_OR_INCOMPLETE
            }
        }
        return if (allPresent) YoloModelState.INSTALLED_AND_VALID else YoloModelState.NOT_DOWNLOADED
    }

    fun deleteModels(context: Context) {
        getModelDir(context).deleteRecursively()
    }

    suspend fun downloadModels(
        context: Context,
        force: Boolean = false,
        onStage: (String) -> Unit = {},
        onDetailedProgress: (DetailedDownloadProgress) -> Unit = {}
    ): Result<Unit> = runCatching {
        val dir = getModelDir(context).apply { mkdirs() }
        if (!force && isInstalled(context)) {
            onStage("ready")
            return@runCatching
        }

        val totalEstimated = REQUIRED_ARTIFACTS.sumOf { it.expectedMinBytes }
        var completedBaseBytes = 0L
        val startMs = System.currentTimeMillis()

        for (artifact in REQUIRED_ARTIFACTS) {
            currentCoroutineContext().ensureActive()
            val target = File(dir, artifact.filename)
            if (!force && target.exists() && target.length() >= artifact.expectedMinBytes &&
                computeSha256(target).equals(artifact.sha256Hex, ignoreCase = true)
            ) {
                completedBaseBytes += target.length()
                continue
            }

            onStage("downloading")
            val temp = File(dir, "${artifact.filename}.tmp")
            try {
                downloadFile(artifact.downloadUrl, temp) { received, contentLength ->
                    val currentTotal = maxOf(totalEstimated, completedBaseBytes + maxOf(contentLength, artifact.expectedMinBytes))
                    val totalReceived = completedBaseBytes + received
                    val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
                    val speed = (totalReceived / elapsedSec).toLong()
                    val eta = if (speed > 0) ((currentTotal - totalReceived).coerceAtLeast(0L) / speed) else 0L
                    onDetailedProgress(
                        DetailedDownloadProgress(
                            bytesReceived = totalReceived,
                            totalBytes = currentTotal,
                            speedBytesPerSec = speed,
                            etaSeconds = eta,
                            stage = "downloading"
                        )
                    )
                }

                onStage("verifying")
                val actualHash = computeSha256(temp)
                if (!actualHash.equals(artifact.sha256Hex, ignoreCase = true)) {
                    temp.delete()
                    error("Checksum mismatch for ${artifact.filename}")
                }
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                completedBaseBytes += target.length()
            } catch (e: CancellationException) {
                temp.delete()
                throw e
            } catch (e: Throwable) {
                temp.delete()
                throw e
            }
        }

        onDetailedProgress(
            DetailedDownloadProgress(
                bytesReceived = completedBaseBytes,
                totalBytes = completedBaseBytes,
                stage = "ready"
            )
        )
        onStage("ready")
    }

    private suspend fun downloadFile(
        urlStr: String,
        dest: File,
        onProgress: (received: Long, total: Long) -> Unit
    ) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 30_000
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code downloading $urlStr")
            val total = conn.contentLengthLong.coerceAtLeast(0L)
            BufferedInputStream(conn.inputStream).use { input ->
                dest.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var received = 0L
                    var lastEmit = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        received += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L) {
                            lastEmit = now
                            onProgress(received, total)
                        }
                    }
                    onProgress(received, total)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    internal fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

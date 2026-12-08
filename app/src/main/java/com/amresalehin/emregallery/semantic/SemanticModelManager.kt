package com.amresalehin.emregallery.semantic

import android.content.Context
import android.os.StatFs
import com.amresalehin.emregallery.face.DetailedDownloadProgress
import kotlinx.coroutines.CancellationException
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

enum class SemanticModelState {
    NOT_DOWNLOADED,
    INSTALLED_AND_VALID,
    CORRUPT_OR_INCOMPLETE
}

data class SemanticModelArtifact(
    val filename: String,
    val expectedMinBytes: Long,
    val downloadUrl: String
)

/**
 * Manages download, verification, and deletion of on-device CLIP ViT-B/32 quantized ONNX weights
 * and tokenizer files inside an isolated private directory (`models/semantic_clip_vit_b32`).
 */
object SemanticModelManager {

    val REQUIRED_ARTIFACTS = listOf(
        SemanticModelArtifact(
            filename = SemanticSearchConstants.VISION_MODEL_FILENAME,
            expectedMinBytes = 60_000_000L, // ~89.1 MB
            downloadUrl = SemanticSearchConstants.VISION_MODEL_URL
        ),
        SemanticModelArtifact(
            filename = SemanticSearchConstants.TEXT_MODEL_FILENAME,
            expectedMinBytes = 40_000_000L, // ~64.5 MB
            downloadUrl = SemanticSearchConstants.TEXT_MODEL_URL
        ),
        SemanticModelArtifact(
            filename = SemanticSearchConstants.VOCAB_FILENAME,
            expectedMinBytes = 400_000L, // ~862 KB
            downloadUrl = SemanticSearchConstants.VOCAB_URL
        ),
        SemanticModelArtifact(
            filename = SemanticSearchConstants.MERGES_FILENAME,
            expectedMinBytes = 300_000L, // ~525 KB
            downloadUrl = SemanticSearchConstants.MERGES_URL
        ),
        SemanticModelArtifact(
            filename = SemanticSearchConstants.KNOWLEDGE_MODEL_FILENAME,
            expectedMinBytes = 15_000_000L, // ~23 MB all-MiniLM-L6-v2 quantized
            downloadUrl = SemanticSearchConstants.KNOWLEDGE_MODEL_URL
        ),
        SemanticModelArtifact(
            filename = SemanticSearchConstants.KNOWLEDGE_VOCAB_FILENAME,
            expectedMinBytes = 150_000L, // ~232 KB WordPiece vocab
            downloadUrl = SemanticSearchConstants.KNOWLEDGE_VOCAB_URL
        )
    )

    fun getModelDir(context: Context): File =
        File(context.applicationContext.filesDir, SemanticSearchConstants.MODEL_SUBDIR)

    fun getVisionModelFile(context: Context): File =
        File(getModelDir(context), SemanticSearchConstants.VISION_MODEL_FILENAME)

    fun getTextModelFile(context: Context): File =
        File(getModelDir(context), SemanticSearchConstants.TEXT_MODEL_FILENAME)

    fun getVocabFile(context: Context): File =
        File(getModelDir(context), SemanticSearchConstants.VOCAB_FILENAME)

    fun getMergesFile(context: Context): File =
        File(getModelDir(context), SemanticSearchConstants.MERGES_FILENAME)

    fun getTextEmbedderModelFile(context: Context): File =
        File(getModelDir(context), SemanticSearchConstants.KNOWLEDGE_MODEL_FILENAME)

    fun getTextEmbedderVocabFile(context: Context): File =
        File(getModelDir(context), SemanticSearchConstants.KNOWLEDGE_VOCAB_FILENAME)

    fun isKnowledgeModelInstalled(context: Context): Boolean {
        val m = getTextEmbedderModelFile(context)
        val v = getTextEmbedderVocabFile(context)
        return m.isFile && m.length() >= 15_000_000L && v.isFile && v.length() >= 150_000L
    }

    fun getModelState(context: Context): SemanticModelState {
        val dir = getModelDir(context)
        if (!dir.exists()) return SemanticModelState.NOT_DOWNLOADED

        var hasAll = true
        var isCorrupt = false
        for (artifact in REQUIRED_ARTIFACTS) {
            val file = File(dir, artifact.filename)
            if (!file.exists()) {
                hasAll = false
            } else if (file.length() < artifact.expectedMinBytes) {
                isCorrupt = true
            }
        }
        return when {
            isCorrupt -> SemanticModelState.CORRUPT_OR_INCOMPLETE
            hasAll -> SemanticModelState.INSTALLED_AND_VALID
            else -> SemanticModelState.NOT_DOWNLOADED
        }
    }

    fun isInstalled(context: Context): Boolean =
        getModelState(context) == SemanticModelState.INSTALLED_AND_VALID

    fun deleteModel(context: Context) {
        ClipOnnxEngine.closeAll()
        MediaKnowledgeEmbedder.close()
        val dir = getModelDir(context)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    suspend fun downloadModel(
        context: Context,
        force: Boolean = false,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        onStage: (String) -> Unit = {},
        awaitIfResumed: suspend () -> Unit = {},
        onDetailedProgress: (DetailedDownloadProgress) -> Unit = {}
    ) {
        val modelDir = getModelDir(context)
        if (!modelDir.exists() && !modelDir.mkdirs()) {
            error("Cannot create semantic model directory: ${modelDir.absolutePath}")
        }

        val totalEstimated = SemanticSearchConstants.ESTIMATED_TOTAL_BYTES
        if (!force && isInstalled(context)) {
            onStage("ready")
            onProgress(totalEstimated, totalEstimated)
            onDetailedProgress(DetailedDownloadProgress(totalEstimated, totalEstimated, 0L, 0L, "ready"))
            return
        }

        val availableBytes = StatFs(modelDir.absolutePath).availableBytes
        check(availableBytes >= SemanticSearchConstants.MIN_FREE_SPACE_BYTES) {
            "Insufficient storage space. At least 210 MB free space is required for CLIP semantic search."
        }

        val stagingDir = File(modelDir, "staging").apply { if (!exists()) mkdirs() }
        var cumulativeBytes = 0L

        try {
            onStage("connecting")
            onDetailedProgress(DetailedDownloadProgress(0L, totalEstimated, 0L, 0L, "connecting"))

            for (artifact in REQUIRED_ARTIFACTS) {
                awaitIfResumed()
                if (Thread.currentThread().isInterrupted) throw CancellationException("Download cancelled.")

                val target = File(modelDir, artifact.filename)
                if (!force && target.isFile && target.length() >= artifact.expectedMinBytes) {
                    cumulativeBytes += target.length()
                    onProgress(cumulativeBytes, totalEstimated)
                    onDetailedProgress(
                        DetailedDownloadProgress(cumulativeBytes, totalEstimated, 0L, 0L, "downloading")
                    )
                    continue
                }

                val stagingFile = File(stagingDir, "${artifact.filename}.part")
                val startTime = System.currentTimeMillis()
                var sessionBytes = 0L

                downloadFile(
                    urlString = artifact.downloadUrl,
                    destination = stagingFile,
                    onBytes = { chunk ->
                        cumulativeBytes += chunk
                        sessionBytes += chunk
                        val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000.0).coerceAtLeast(0.1)
                        val speed = (sessionBytes / elapsedSec).toLong()
                        val remaining = (totalEstimated - cumulativeBytes).coerceAtLeast(0L)
                        val eta = if (speed > 0L) remaining / speed else 0L
                        onProgress(cumulativeBytes, totalEstimated)
                        onDetailedProgress(
                            DetailedDownloadProgress(
                                bytesReceived = cumulativeBytes,
                                totalBytes = totalEstimated,
                                speedBytesPerSec = speed,
                                etaSeconds = eta,
                                stage = "downloading"
                            )
                        )
                    },
                    onConnecting = {
                        onStage("connecting")
                        onDetailedProgress(
                            DetailedDownloadProgress(cumulativeBytes, totalEstimated, 0L, 0L, "connecting")
                        )
                    },
                    onDownloading = { onStage("downloading") },
                    awaitIfResumed = awaitIfResumed
                )

                onStage("verifying")
                if (stagingFile.length() < artifact.expectedMinBytes) {
                    stagingFile.delete()
                    error("Downloaded ${artifact.filename} is incomplete (${stagingFile.length()} bytes).")
                }

                if (target.exists()) target.delete()
                if (!stagingFile.renameTo(target)) {
                    stagingFile.copyTo(target, overwrite = true)
                    stagingFile.delete()
                }
            }

            check(isInstalled(context)) { "Semantic model verification failed after download." }
            onStage("ready")
            onProgress(totalEstimated, totalEstimated)
            onDetailedProgress(DetailedDownloadProgress(totalEstimated, totalEstimated, 0L, 0L, "ready"))
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private suspend fun downloadFile(
        urlString: String,
        destination: File,
        onBytes: (Long) -> Unit,
        onConnecting: () -> Unit,
        onDownloading: () -> Unit,
        awaitIfResumed: suspend () -> Unit
    ) {
        onConnecting()
        var currentUrl = urlString
        var redirects = 0
        var conn: HttpURLConnection? = null
        try {
            while (redirects < 6) {
                val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "EmreGallery-Android/1.0")
                }
                val code = c.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = c.getHeaderField("Location")
                    c.disconnect()
                    if (loc.isNullOrBlank()) error("HTTP redirect missing Location header for $currentUrl")
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    c.disconnect()
                    error("HTTP $code downloading $currentUrl")
                }
                conn = c
                break
            }
            val activeConn = conn ?: error("Too many redirects downloading $urlString")
            onDownloading()
            BufferedInputStream(activeConn.inputStream, 32 * 1024).use { input ->
                destination.outputStream().buffered(32 * 1024).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        awaitIfResumed()
                        if (Thread.currentThread().isInterrupted) throw CancellationException("Download cancelled.")
                        output.write(buffer, 0, read)
                        onBytes(read.toLong())
                    }
                    output.flush()
                }
            }
        } finally {
            conn?.disconnect()
        }
    }
}

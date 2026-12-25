package com.amresalehin.emregallery.intelligence.semantic

import android.content.Context
import android.os.StatFs
import com.amresalehin.emregallery.people.engine.DetailedDownloadProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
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
    val downloadUrl: String,
    val fallbackUrls: List<String> = emptyList()
)

/**
 * Manages download, verification, and deletion of on-device Semantic Search ONNX weights
 * and tokenizer files across selectable [SemanticModelProfile] tiers, each stored in its
 * own isolated private directory.
 */
object SemanticModelManager {

    val REQUIRED_ARTIFACTS: List<SemanticModelArtifact>
        get() = SemanticModelProfile.FAST.artifacts

    fun getModelDir(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): File = File(context.applicationContext.filesDir, profile.modelSubdir)

    fun getVisionModelFile(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): File = File(getModelDir(context, profile), profile.visionModelFilename)

    fun getTextModelFile(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): File = File(getModelDir(context, profile), profile.textModelFilename)

    fun getVocabFile(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): File = File(getModelDir(context, profile), SemanticSearchConstants.VOCAB_FILENAME)

    fun getMergesFile(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): File = File(getModelDir(context, profile), SemanticSearchConstants.MERGES_FILENAME)

    fun getVisionTokenizerJsonFile(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): File = File(getModelDir(context, profile), profile.visionTokenizerFilename)

    fun getTextEmbedderModelFile(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): File = File(getModelDir(context, profile), profile.knowledgeModelFilename)

    fun getTextEmbedderVocabFile(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): File = File(getModelDir(context, profile), profile.knowledgeTokenizerFilename)

    fun isKnowledgeModelInstalled(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): Boolean {
        val dir = getModelDir(context, profile)
        val modelArtifact = profile.artifacts.firstOrNull { it.filename == profile.knowledgeModelFilename } ?: return false
        val tokArtifact = profile.artifacts.firstOrNull { it.filename == profile.knowledgeTokenizerFilename } ?: return false
        val m = File(dir, modelArtifact.filename)
        val t = File(dir, tokArtifact.filename)
        return m.isFile && m.length() >= modelArtifact.expectedMinBytes &&
            t.isFile && t.length() >= tokArtifact.expectedMinBytes
    }

    fun getModelState(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): SemanticModelState {
        val dir = getModelDir(context, profile)
        if (!dir.exists()) return SemanticModelState.NOT_DOWNLOADED

        var hasAll = true
        var isCorrupt = false
        for (artifact in profile.artifacts) {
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

    fun isInstalled(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): Boolean = getModelState(context, profile) == SemanticModelState.INSTALLED_AND_VALID

    fun deleteModel(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ) {
        ClipOnnxEngine.closeIfProfile(profile)
        MediaKnowledgeEmbedder.closeIfProfile(profile)
        val dir = getModelDir(context, profile)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    suspend fun downloadModel(
        context: Context,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context),
        force: Boolean = false,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        onStage: (String) -> Unit = {},
        awaitIfResumed: suspend () -> Unit = {},
        onDetailedProgress: (DetailedDownloadProgress) -> Unit = {}
    ) {
        val modelDir = getModelDir(context, profile)
        if (!modelDir.exists() && !modelDir.mkdirs()) {
            error("Cannot create semantic model directory: ${modelDir.absolutePath}")
        }

        val totalEstimated = profile.estimatedTotalBytes
        if (!force && isInstalled(context, profile)) {
            onStage("ready")
            onProgress(totalEstimated, totalEstimated)
            onDetailedProgress(DetailedDownloadProgress(totalEstimated, totalEstimated, 0L, 0L, "ready"))
            return
        }

        val availableBytes = StatFs(modelDir.absolutePath).availableBytes
        val requiredMb = profile.minFreeSpaceBytes / (1024L * 1024L)
        check(availableBytes >= profile.minFreeSpaceBytes) {
            "Insufficient storage space. At least $requiredMb MB free space is required for ${profile.displayName}."
        }

        val stagingDir = File(modelDir, "staging").apply { if (!exists()) mkdirs() }
        var cumulativeBytes = 0L

        try {
            onStage("connecting")
            onDetailedProgress(DetailedDownloadProgress(0L, totalEstimated, 0L, 0L, "connecting"))

            for (artifact in profile.artifacts) {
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
                val candidateUrls = listOf(artifact.downloadUrl) + artifact.fallbackUrls
                var lastErr: Throwable? = null
                var downloaded = false

                for (url in candidateUrls) {
                    val startTime = System.currentTimeMillis()
                    var sessionBytes = 0L
                    val baseBytesBeforeArtifact = cumulativeBytes
                    if (stagingFile.exists()) stagingFile.delete()
                    try {
                        downloadFile(
                            urlString = url,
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
                        downloaded = true
                        break
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (err: Throwable) {
                        cumulativeBytes = baseBytesBeforeArtifact
                        lastErr = err
                    }
                }
                if (!downloaded) {
                    throw lastErr ?: IllegalStateException("Failed to download ${artifact.filename}")
                }

                onStage("verifying")
                if (stagingFile.length() < artifact.expectedMinBytes) {
                    val actualSize = stagingFile.length()
                    stagingFile.delete()
                    error("Downloaded ${artifact.filename} is incomplete ($actualSize bytes).")
                }

                if (target.exists()) target.delete()
                if (!stagingFile.renameTo(target)) {
                    val tempTarget = File(modelDir, "${artifact.filename}.tmp")
                    try {
                        if (tempTarget.exists()) tempTarget.delete()
                        stagingFile.copyTo(tempTarget, overwrite = true)
                        if (!tempTarget.renameTo(target)) {
                            error("Failed to install ${artifact.filename} into ${target.absolutePath}")
                        }
                    } catch (err: Throwable) {
                        tempTarget.delete()
                        throw err
                    } finally {
                        stagingFile.delete()
                    }
                }
            }

            check(isInstalled(context, profile)) { "Semantic model verification failed after download." }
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
            val contentLength = activeConn.contentLengthLong
            var bytesRead = 0L
            onDownloading()
            BufferedInputStream(activeConn.inputStream, 32 * 1024).use { input ->
                destination.outputStream().buffered(32 * 1024).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        awaitIfResumed()
                        if (Thread.currentThread().isInterrupted) throw CancellationException("Download cancelled.")
                        output.write(buffer, 0, read)
                        bytesRead += read
                        onBytes(read.toLong())
                    }
                    output.flush()
                }
            }
            if (contentLength > 0L && bytesRead != contentLength) {
                destination.delete()
                throw IOException("Truncated download for $urlString: got $bytesRead of $contentLength bytes.")
            }
        } finally {
            conn?.disconnect()
        }
    }
}

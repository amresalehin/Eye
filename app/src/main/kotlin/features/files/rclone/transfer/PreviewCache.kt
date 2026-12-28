package com.amresalehin.emregallery.files.rclone

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Managed LRU preview cache (`cacheDir/rclone/open_cache/`) for opening remote files
 * directly via local HTTP streaming with RPC copy fallback.
 */
internal object RclonePreviewCache {

    private const val OPEN_CACHE_MAX_BYTES = 150L * 1024L * 1024L

    /**
     * Streams a remote file into a managed LRU preview cache (`cacheDir/rclone/open_cache/`)
     * so non-media files (PDF, Office, audio, text, ZIP, APK, etc.) can be opened directly
     * without manually downloading them into user storage. Re-opening the same version is instant.
     */
    fun isPreviewCachePath(context: Context, path: String): Boolean {
        if (path.isBlank()) return false
        return runCatching {
            val appContext = context.applicationContext ?: context
            val cacheRoot = File(appContext.cacheDir, "rclone/open_cache").canonicalPath
            val target = File(path).canonicalPath
            target == cacheRoot || target.startsWith("$cacheRoot${File.separator}")
        }.getOrDefault(false)
    }

    suspend fun openRemoteFileToPreviewCache(
        context: Context,
        remoteName: String,
        entry: RcloneEntry,
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val appContext = context.applicationContext ?: context
            val cleanRemote = remoteName.trim().removeSuffix(":")
            val cleanPath = RcloneRpcUtils.normalizeSubPath(entry.path)
            val cacheRoot = File(appContext.cacheDir, "rclone/open_cache").apply { mkdirs() }
            val keyHash = RcloneRpcUtils.sha256Hex("$cleanRemote|$cleanPath|${entry.size}|${entry.modTime}").take(20)
            val safeName = entry.name.replace(Regex("""[/\\:*?"<>|]"""), "_").ifBlank { "file" }
            val entryDir = File(cacheRoot, keyHash).apply { mkdirs() }
            val targetFile = File(entryDir, safeName)

            val now = System.currentTimeMillis()
            val cacheAgeMs = (now - targetFile.lastModified()).coerceAtLeast(0L)
            val hasTrustedVersion = entry.modTime.isNotBlank() && entry.size >= 0L
            val isFreshCacheHit = targetFile.isFile && when {
                hasTrustedVersion -> targetFile.length() == entry.size
                entry.size > 0L -> targetFile.length() == entry.size && cacheAgeMs < 5L * 60_000L
                else -> targetFile.length() > 0L && cacheAgeMs < 60_000L
            }
            if (isFreshCacheHit) {
                targetFile.setLastModified(now)
                val finalSize = targetFile.length()
                onProgress?.invoke(finalSize, finalSize)
                return@withContext Result.success(targetFile)
            }

            currentCoroutineContext().ensureActive()
            val tmpFile = File(entryDir, "$safeName.part")
            if (tmpFile.exists()) tmpFile.delete()

            var fetched = false
            val server = RcloneServeManager.ensureHttpServer(appContext, cleanRemote).getOrNull()
            if (server != null) {
                val streamUrl = RcloneServeManager.buildStreamUrl(server, cleanPath)
                fetched = try {
                    val conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15_000
                        readTimeout = 120_000
                        requestMethod = "GET"
                    }
                    try {
                        val code = conn.responseCode
                        if (code !in 200..299) error("HTTP $code")
                        val contentLen = conn.contentLengthLong.takeIf { it > 0L } ?: entry.size.coerceAtLeast(0L)
                        var downloaded = 0L
                        var lastReportedBytes = 0L
                        var lastReportedAt = 0L
                        onProgress?.invoke(0L, contentLen)
                        BufferedInputStream(conn.inputStream, 32 * 1024).use { input ->
                            BufferedOutputStream(FileOutputStream(tmpFile), 32 * 1024).use { output ->
                                val buf = ByteArray(32 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    output.write(buf, 0, n)
                                    downloaded += n
                                    val tick = System.currentTimeMillis()
                                    if (downloaded - lastReportedBytes >= 64 * 1024 || tick - lastReportedAt >= 100L) {
                                        lastReportedBytes = downloaded
                                        lastReportedAt = tick
                                        onProgress?.invoke(downloaded, contentLen)
                                    }
                                }
                            }
                        }
                        onProgress?.invoke(downloaded, contentLen.coerceAtLeast(downloaded))
                        true
                    } finally {
                        conn.disconnect()
                    }
                } catch (ce: CancellationException) {
                    tmpFile.delete()
                    throw ce
                } catch (_: Throwable) {
                    tmpFile.delete()
                    false
                }
            }

            currentCoroutineContext().ensureActive()
            if (!fetched) {
                val copyRes = RcloneOperationsClient.copyFile(
                    context = appContext,
                    srcFs = RcloneRpcUtils.normalizeRemoteFs(cleanRemote),
                    srcRemote = cleanPath,
                    dstFs = entryDir.absolutePath,
                    dstRemote = tmpFile.name,
                    async = false
                )
                if (copyRes.isFailure) {
                    tmpFile.delete()
                    return@withContext Result.failure(
                        copyRes.exceptionOrNull() ?: IllegalStateException("Failed to open ${entry.name}")
                    )
                }
            }

            currentCoroutineContext().ensureActive()
            if (!tmpFile.isFile) {
                return@withContext Result.failure(IllegalStateException("Could not retrieve ${entry.name}"))
            }
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
            targetFile.setLastModified(System.currentTimeMillis())
            pruneOpenPreviewCache(cacheRoot, keepFile = targetFile)
            Result.success(targetFile)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun pruneOpenPreviewCache(cacheRoot: File, keepFile: File) {
        runCatching {
            val stalePartCutoff = System.currentTimeMillis() - 10L * 60_000L
            cacheRoot.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".part") && it.lastModified() < stalePartCutoff }
                .forEach { it.delete() }
            val allFiles = cacheRoot.walkTopDown()
                .filter { it.isFile && !it.name.endsWith(".part") }
                .toList()
            var totalBytes = allFiles.sumOf { it.length() }
            if (totalBytes <= OPEN_CACHE_MAX_BYTES) return@runCatching
            for (f in allFiles.sortedBy { it.lastModified() }) {
                if (totalBytes <= OPEN_CACHE_MAX_BYTES) break
                if (f.absolutePath == keepFile.absolutePath) continue
                val len = f.length()
                if (f.delete()) {
                    totalBytes -= len
                    f.parentFile?.let { parent ->
                        if (parent != cacheRoot && parent.listFiles().isNullOrEmpty()) {
                            parent.delete()
                        }
                    }
                }
            }
        }
    }
}

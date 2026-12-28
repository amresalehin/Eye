package com.amresalehin.emregallery.files.rclone

import android.content.Context
import android.util.JsonReader
import android.util.JsonWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap

/**
 * Two-tier (memory + disk) directory listing cache, in-flight request deduplication,
 * remote root prewarming, and bounded-concurrency subdirectory lookahead.
 */
internal object RcloneDirectoryCache {

    private const val DIR_CACHE_FRESH_TTL_MS = 300_000L // 5 min (matches rclone VFS --dir-cache-time)
    private const val DIR_CACHE_STALE_TTL_MS = 1_800_000L // 30 min (matches FsCacheExpireDuration)
    private const val DIR_CACHE_DISK_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    private const val MAX_CACHED_DIRS = 128
    private const val MAX_DISK_CACHED_DIRS = 160

    private val diskCacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal data class DirCacheKey(
        val remoteName: String,
        val path: String
    )

    internal data class ListingRequestKey(
        val cacheKey: DirCacheKey,
        val includeModTime: Boolean
    )

    private data class CachedDirEntries(
        val entries: List<RcloneEntry>,
        val fetchedAtMs: Long
    )

    private val directoryCache = ConcurrentHashMap<DirCacheKey, CachedDirEntries>()
    internal val inFlightListings = ConcurrentHashMap<ListingRequestKey, CompletableDeferred<Result<List<RcloneEntry>>>>()

    internal fun cacheKey(remoteName: String, remotePath: String): DirCacheKey =
        DirCacheKey(
            remoteName = remoteName.trim().removeSuffix(":"),
            path = RcloneRpcUtils.normalizeSubPath(remotePath)
        )

    private fun dirCacheRoot(context: Context): File {
        val appContext = context.applicationContext ?: context
        return File(appContext.cacheDir, "rclone/dir_cache").apply { mkdirs() }
    }

    private fun dirCacheFile(context: Context, key: DirCacheKey): File {
        val safeRemote = key.remoteName.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val hash = RcloneRpcUtils.sha256Hex("${key.remoteName}|${key.path}").take(24)
        return File(dirCacheRoot(context), "${safeRemote}__${hash}.json")
    }

    private fun readDiskDirCache(context: Context, key: DirCacheKey): CachedDirEntries? {
        val file = dirCacheFile(context, key)
        if (!file.isFile) return null
        return runCatching {
            var fetchedAt = 0L
            val parsed = ArrayList<RcloneEntry>()
            JsonReader(InputStreamReader(BufferedInputStream(FileInputStream(file), 16 * 1024), Charsets.UTF_8)).use { reader ->
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "fetchedAtMs" -> fetchedAt = reader.nextLong()
                        "entries" -> {
                            reader.beginArray()
                            while (reader.hasNext()) {
                                var p = ""
                                var n = ""
                                var sz = -1L
                                var mime = ""
                                var mod = ""
                                var dir = false
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "p" -> p = RcloneRpcUtils.nextSafeString(reader)
                                        "n" -> n = RcloneRpcUtils.nextSafeString(reader)
                                        "s" -> sz = RcloneRpcUtils.nextSafeLong(reader, -1L)
                                        "m" -> mime = RcloneRpcUtils.nextSafeString(reader)
                                        "t" -> mod = RcloneRpcUtils.nextSafeString(reader)
                                        "d" -> dir = RcloneRpcUtils.nextSafeBoolean(reader, false)
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()
                                if (n.isNotBlank()) {
                                    parsed.add(RcloneEntry(p, n, sz, mime, mod, dir))
                                }
                            }
                            reader.endArray()
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
            }
            if (fetchedAt <= 0L) fetchedAt = file.lastModified()
            val ageMs = System.currentTimeMillis() - fetchedAt
            if (ageMs > DIR_CACHE_DISK_MAX_AGE_MS) {
                runCatching { file.delete() }
                null
            } else {
                CachedDirEntries(entries = parsed, fetchedAtMs = fetchedAt)
            }
        }.getOrNull()
    }

    private fun writeDiskDirCache(context: Context, key: DirCacheKey, cached: CachedDirEntries) {
        runCatching {
            val root = dirCacheRoot(context)
            val target = dirCacheFile(context, key)
            val tmp = File(root, "${target.name}.tmp")
            JsonWriter(OutputStreamWriter(BufferedOutputStream(FileOutputStream(tmp), 16 * 1024), Charsets.UTF_8)).use { writer ->
                writer.beginObject()
                writer.name("fetchedAtMs").value(cached.fetchedAtMs)
                writer.name("entries")
                writer.beginArray()
                for (entry in cached.entries) {
                    writer.beginObject()
                    writer.name("p").value(entry.path)
                    writer.name("n").value(entry.name)
                    writer.name("s").value(entry.size)
                    writer.name("m").value(entry.mimeType)
                    writer.name("t").value(entry.modTime)
                    writer.name("d").value(entry.isDir)
                    writer.endObject()
                }
                writer.endArray()
                writer.endObject()
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            val files = root.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            if (files != null && files.size > MAX_DISK_CACHED_DIRS) {
                files.sortedBy { it.lastModified() }
                    .take(files.size - MAX_DISK_CACHED_DIRS)
                    .forEach { runCatching { it.delete() } }
            }
        }
    }

    fun getCachedEntries(
        remoteName: String,
        remotePath: String = "",
        context: Context? = null
    ): RcloneEngine.CachedDirectorySnapshot? {
        val key = cacheKey(remoteName, remotePath)
        val inMemory = directoryCache[key]
        if (inMemory != null) {
            val ageMs = System.currentTimeMillis() - inMemory.fetchedAtMs
            if (ageMs <= DIR_CACHE_STALE_TTL_MS) {
                return RcloneEngine.CachedDirectorySnapshot(
                    entries = inMemory.entries,
                    isFresh = ageMs <= DIR_CACHE_FRESH_TTL_MS
                )
            }
            directoryCache.remove(key, inMemory)
        }
        if (context != null) {
            val fromDisk = readDiskDirCache(context, key)
            if (fromDisk != null) {
                directoryCache[key] = fromDisk
                val ageMs = System.currentTimeMillis() - fromDisk.fetchedAtMs
                return RcloneEngine.CachedDirectorySnapshot(
                    entries = fromDisk.entries,
                    isFresh = ageMs <= DIR_CACHE_FRESH_TTL_MS
                )
            }
        }
        return null
    }

    fun invalidateDirectoryCache(
        remoteName: String? = null,
        remotePath: String? = null,
        context: Context? = null
    ) {
        if (remoteName.isNullOrBlank()) {
            directoryCache.clear()
            if (context != null) {
                runCatching { dirCacheRoot(context).listFiles()?.forEach { it.delete() } }
            }
            return
        }
        val cleanRemote = remoteName.trim().removeSuffix(":")
        if (remotePath == null) {
            directoryCache.keys.removeAll { it.remoteName == cleanRemote }
            if (context != null) {
                val safePrefix = cleanRemote.replace(Regex("[^A-Za-z0-9_.-]"), "_") + "__"
                runCatching {
                    dirCacheRoot(context).listFiles()?.forEach { f ->
                        if (f.name.startsWith(safePrefix)) f.delete()
                    }
                }
            }
        } else {
            val key = DirCacheKey(cleanRemote, RcloneRpcUtils.normalizeSubPath(remotePath))
            directoryCache.remove(key)
            if (context != null) {
                runCatching { dirCacheFile(context, key).delete() }
            }
        }
    }

    internal fun clearDirectoryCacheForTests(context: Context? = null) {
        directoryCache.clear()
        inFlightListings.clear()
        if (context != null) {
            runCatching { dirCacheRoot(context).listFiles()?.forEach { it.delete() } }
        }
    }

    internal fun putCachedEntries(context: Context, key: DirCacheKey, entries: List<RcloneEntry>) {
        if (directoryCache.size >= MAX_CACHED_DIRS && !directoryCache.containsKey(key)) {
            val oldest = directoryCache.entries.minByOrNull { it.value.fetchedAtMs }?.key
            if (oldest != null) {
                directoryCache.remove(oldest)
            }
        }
        val cached = CachedDirEntries(
            entries = entries,
            fetchedAtMs = System.currentTimeMillis()
        )
        directoryCache[key] = cached
        if (RcloneNativeBridge.testTransportOverride != null) {
            writeDiskDirCache(context, key, cached)
        } else {
            val appContext = context.applicationContext ?: context
            diskCacheScope.launch {
                writeDiskDirCache(appContext, key, cached)
            }
        }
    }

    /**
     * Quietly warms backend Fs instances, OAuth tokens, TLS connections, and root directory
     * listings in the background right after remotes load so opening a cloud remote feels instant.
     */
    suspend fun prewarmRemotes(
        context: Context,
        remotes: List<RcloneRemote>,
        maxRemotes: Int = 3
    ) = withContext(Dispatchers.IO) {
        if (remotes.isEmpty() || !RcloneNativeBridge.isAvailable(context)) return@withContext
        val targets = remotes.take(maxRemotes.coerceAtLeast(1))
        coroutineScope {
            targets.map { remote ->
                async {
                    val existing = getCachedEntries(remote.name, "", context)
                    if (existing == null || !existing.isFresh) {
                        try {
                            RcloneOperationsClient.listEntries(context, remote.name, "", forceRefresh = false)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            // Best-effort background warmup; ignore offline/auth errors silently
                        }
                    }
                }
            }.awaitAll()
        }
    }

    /**
     * Prefetches the first visible child folders of the current directory in the background
     * (bounded concurrency) so tapping into a subfolder resolves instantly from cache or
     * attaches to an already in-flight listing request.
     */
    suspend fun prefetchSubdirectories(
        context: Context,
        remoteName: String,
        entries: List<RcloneEntry>,
        maxDirs: Int = 6,
        concurrency: Int = 3
    ) = withContext(Dispatchers.IO) {
        if (entries.isEmpty() || !RcloneNativeBridge.isAvailable(context)) return@withContext
        val cleanRemote = remoteName.trim().removeSuffix(":")
        val subDirs = entries
            .asSequence()
            .filter { it.isDir && it.path.isNotBlank() }
            .take(maxDirs.coerceAtLeast(1))
            .toList()
        if (subDirs.isEmpty()) return@withContext
        val gate = Semaphore(concurrency.coerceAtLeast(1))
        coroutineScope {
            subDirs.map { dir ->
                async {
                    val cleanSub = RcloneRpcUtils.normalizeSubPath(dir.path)
                    val existing = getCachedEntries(cleanRemote, cleanSub, context)
                    if (existing == null || !existing.isFresh) {
                        gate.withPermit {
                            try {
                                RcloneOperationsClient.listEntries(context, cleanRemote, cleanSub, forceRefresh = false)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                // Best-effort lookahead; ignore network/auth errors silently
                            }
                        }
                    }
                }
            }.awaitAll()
        }
    }
}

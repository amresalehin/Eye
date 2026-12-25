package com.amresalehin.emregallery.files.rclone

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * High-level Kotlin API over the bundled in-process Rclone RC/RPC runtime.
 */
object RcloneEngine {

    private val REMOTE_NAME_REGEX = Regex("^[A-Za-z0-9_.-]+$")
    private const val PREFS_OAUTH_CLIENTS = "rclone_oauth_clients"

    /**
     * Config keys that Rclone stores in obscured form; leaving them blank during edit
     * preserves the existing obscured secret instead of double-obscuring or wiping it.
     */
    val OBSCURED_PASSWORD_KEYS: Set<String> = setOf("pass", "password", "password2")

    fun saveOAuthClientCredentials(
        context: Context,
        providerType: String,
        clientId: String,
        clientSecret: String
    ) {
        val key = providerType.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return
        val prefs = context.getSharedPreferences(PREFS_OAUTH_CLIENTS, Context.MODE_PRIVATE)
        val cleanId = clientId.trim()
        val cleanSecret = clientSecret.trim()
        prefs.edit().apply {
            if (cleanId.isEmpty()) remove("${key}_client_id") else putString("${key}_client_id", cleanId)
            if (cleanSecret.isEmpty()) remove("${key}_client_secret") else putString("${key}_client_secret", cleanSecret)
        }.apply()
    }

    fun loadOAuthClientCredentials(context: Context, providerType: String): Pair<String, String> {
        val key = providerType.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return "" to ""
        val prefs = context.getSharedPreferences(PREFS_OAUTH_CLIENTS, Context.MODE_PRIVATE)
        val id = prefs.getString("${key}_client_id", "").orEmpty()
        val secret = prefs.getString("${key}_client_secret", "").orEmpty()
        return id to secret
    }

    fun clearOAuthClientCredentials(context: Context, providerType: String) {
        val key = providerType.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return
        context.getSharedPreferences(PREFS_OAUTH_CLIENTS, Context.MODE_PRIVATE)
            .edit()
            .remove("${key}_client_id")
            .remove("${key}_client_secret")
            .apply()
    }

    private const val DIR_CACHE_FRESH_TTL_MS = 300_000L // 5 min (matches rclone VFS --dir-cache-time)
    private const val DIR_CACHE_STALE_TTL_MS = 1_800_000L // 30 min (matches FsCacheExpireDuration)
    private const val DIR_CACHE_DISK_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    private const val MAX_CACHED_DIRS = 128
    private const val MAX_DISK_CACHED_DIRS = 160
    private const val OPEN_CACHE_MAX_BYTES = 150L * 1024L * 1024L

    private val diskCacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private data class DirCacheKey(
        val remoteName: String,
        val path: String
    )

    private data class ListingRequestKey(
        val cacheKey: DirCacheKey,
        val includeModTime: Boolean
    )

    private data class CachedDirEntries(
        val entries: List<RcloneEntry>,
        val fetchedAtMs: Long
    )

    data class CachedDirectorySnapshot(
        val entries: List<RcloneEntry>,
        val isFresh: Boolean
    )

    private val directoryCache = ConcurrentHashMap<DirCacheKey, CachedDirEntries>()
    private val inFlightListings = ConcurrentHashMap<ListingRequestKey, CompletableDeferred<Result<List<RcloneEntry>>>>()

    private fun JSONObject.optCleanString(key: String): String =
        if (isNull(key)) "" else optString(key, "")

    @JvmOverloads
    fun isAvailable(context: Context? = null): Boolean = RcloneNativeBridge.isAvailable(context)

    private fun cacheKey(remoteName: String, remotePath: String): DirCacheKey =
        DirCacheKey(
            remoteName = remoteName.trim().removeSuffix(":"),
            path = normalizeSubPath(remotePath)
        )

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(Character.forDigit((b.toInt() shr 4) and 0xF, 16))
            sb.append(Character.forDigit(b.toInt() and 0xF, 16))
        }
        return sb.toString()
    }

    private fun dirCacheRoot(context: Context): File {
        val appContext = context.applicationContext ?: context
        return File(appContext.cacheDir, "rclone/dir_cache").apply { mkdirs() }
    }

    private fun dirCacheFile(context: Context, key: DirCacheKey): File {
        val safeRemote = key.remoteName.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val hash = sha256Hex("${key.remoteName}|${key.path}").take(24)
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
                                        "p" -> p = nextSafeString(reader)
                                        "n" -> n = nextSafeString(reader)
                                        "s" -> sz = nextSafeLong(reader, -1L)
                                        "m" -> mime = nextSafeString(reader)
                                        "t" -> mod = nextSafeString(reader)
                                        "d" -> dir = nextSafeBoolean(reader, false)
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

    @JvmOverloads
    fun getCachedEntries(
        remoteName: String,
        remotePath: String = "",
        context: Context? = null
    ): CachedDirectorySnapshot? {
        val key = cacheKey(remoteName, remotePath)
        val inMemory = directoryCache[key]
        if (inMemory != null) {
            val ageMs = System.currentTimeMillis() - inMemory.fetchedAtMs
            if (ageMs <= DIR_CACHE_STALE_TTL_MS) {
                return CachedDirectorySnapshot(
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
                return CachedDirectorySnapshot(
                    entries = fromDisk.entries,
                    isFresh = ageMs <= DIR_CACHE_FRESH_TTL_MS
                )
            }
        }
        return null
    }

    @JvmOverloads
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
            val key = DirCacheKey(cleanRemote, normalizeSubPath(remotePath))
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

    private fun putCachedEntries(context: Context, key: DirCacheKey, entries: List<RcloneEntry>) {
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
            val cleanPath = normalizeSubPath(entry.path)
            val cacheRoot = File(appContext.cacheDir, "rclone/open_cache").apply { mkdirs() }
            val keyHash = sha256Hex("$cleanRemote|$cleanPath|${entry.size}|${entry.modTime}").take(20)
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
                val copyRes = copyFile(
                    context = appContext,
                    srcFs = normalizeRemoteFs(cleanRemote),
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

    /**
     * Quietly warms backend Fs instances, OAuth tokens, TLS connections, and root directory
     * listings in the background right after remotes load so opening a cloud remote feels instant.
     */
    suspend fun prewarmRemotes(
        context: Context,
        remotes: List<RcloneRemote>,
        maxRemotes: Int = 3
    ) = withContext(Dispatchers.IO) {
        if (remotes.isEmpty() || !isAvailable(context)) return@withContext
        val targets = remotes.take(maxRemotes.coerceAtLeast(1))
        coroutineScope {
            targets.map { remote ->
                async {
                    val existing = getCachedEntries(remote.name, "", context)
                    if (existing == null || !existing.isFresh) {
                        try {
                            listEntries(context, remote.name, "", forceRefresh = false)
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
        if (entries.isEmpty() || !isAvailable(context)) return@withContext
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
                    val cleanSub = normalizeSubPath(dir.path)
                    val existing = getCachedEntries(cleanRemote, cleanSub, context)
                    if (existing == null || !existing.isFresh) {
                        gate.withPermit {
                            try {
                                listEntries(context, cleanRemote, cleanSub, forceRefresh = false)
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

    fun isValidRemoteName(name: String): Boolean {
        val trimmed = name.trim()
        return trimmed.isNotEmpty() && !trimmed.startsWith("-") && REMOTE_NAME_REGEX.matches(trimmed)
    }

    fun normalizeRemoteFs(remoteName: String): String {
        val clean = remoteName.trim().removeSuffix(":")
        return "$clean:"
    }

    fun normalizeSubPath(path: String): String =
        path.trim().trimStart('/').trimEnd('/')

    fun extractErrorMessage(result: RcloneRpcResult): String {
        val parsed = runCatching { JSONObject(result.output) }.getOrNull()
        val err = parsed?.optCleanString("error")?.takeIf { it.isNotBlank() }
        return err ?: "Rclone RPC failed (HTTP ${result.status})"
    }

    suspend fun getVersion(context: Context): RcloneVersionInfo? {
        val res = RcloneNativeBridge.rpc(context, "core/version", "{}")
        if (!res.isSuccess) return null
        return parseVersionInfo(res.output)
    }

    internal fun parseVersionInfo(json: String): RcloneVersionInfo? = runCatching {
        val obj = JSONObject(json)
        val version = obj.optString("version").ifBlank { return null }
        RcloneVersionInfo(
            version = version,
            goVersion = obj.optString("goVersion"),
            os = obj.optString("os"),
            arch = obj.optString("arch")
        )
    }.getOrNull()

    suspend fun listRemotes(context: Context): Result<List<RcloneRemote>> = coroutineScope {
        suspend fun fetchOnce(): Result<List<RcloneRemote>> = coroutineScope {
            val listDeferred = async { RcloneNativeBridge.rpc(context, "config/listremotes", "{}") }
            val dumpDeferred = async { RcloneNativeBridge.rpc(context, "config/dump", "{}") }
            val listRes = listDeferred.await()
            if (!listRes.isSuccess) {
                return@coroutineScope Result.failure(IllegalStateException(extractErrorMessage(listRes)))
            }
            val dumpRes = dumpDeferred.await()
            val dumpJson = if (dumpRes.isSuccess) dumpRes.output else "{}"
            Result.success(parseRemotes(listRes.output, dumpJson))
        }

        val initial = fetchOnce()
        val remotes = initial.getOrNull()
        if (remotes != null && remotes.isEmpty()) {
            val diskSections = parseConfigSectionNames(readConfigText(context))
            if (diskSections.isNotEmpty()) {
                reloadConfig(context)
                return@coroutineScope fetchOnce()
            }
        }
        initial
    }

    internal fun parseRemotes(listJson: String, dumpJson: String): List<RcloneRemote> {
        val listObj = runCatching { JSONObject(listJson) }.getOrNull() ?: return emptyList()
        val dumpObj = runCatching { JSONObject(dumpJson) }.getOrNull()
        val remotesArray: JSONArray = listObj.optJSONArray("remotes") ?: return emptyList()
        val out = ArrayList<RcloneRemote>(remotesArray.length())
        for (i in 0 until remotesArray.length()) {
            val name = remotesArray.optString(i).trim()
            if (name.isEmpty()) continue
            val type = dumpObj?.optJSONObject(name)?.optString("type").orEmpty().ifBlank { "remote" }
            out.add(RcloneRemote(name = name, type = type))
        }
        return out.sortedBy { it.name.lowercase() }
    }

    suspend fun createRemote(
        context: Context,
        name: String,
        type: String,
        parameters: Map<String, String>
    ): Result<Unit> {
        val cleanName = name.trim()
        if (!isValidRemoteName(cleanName)) {
            return Result.failure(IllegalArgumentException("Remote name must use letters, digits, _, ., or -"))
        }
        val cleanType = type.trim()
        if (cleanType.isEmpty()) {
            return Result.failure(IllegalArgumentException("Remote type cannot be empty"))
        }
        val paramsJson = JSONObject()
        parameters.forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty() && v.isNotBlank()) {
                paramsJson.put(key, v.trim())
            }
        }
        val payload = JSONObject().apply {
            put("name", cleanName)
            put("type", cleanType)
            put("parameters", paramsJson)
            put("opt", JSONObject().put("obscure", true).put("nonInteractive", true))
        }
        val res = RcloneNativeBridge.rpc(context, "config/create", payload.toString())
        return if (res.isSuccess) {
            reloadConfig(context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
    }

    /**
     * Queries Rclone v1.75+ `config/oauthstatus` to obtain the active local OAuth authorization URL
     * without relying solely on stdout/stderr scraping.
     */
    suspend fun getOAuthStatus(context: Context): RcloneOAuthStatus? {
        val res = RcloneNativeBridge.rpc(context, "config/oauthstatus", "{}")
        if (!res.isSuccess) return null
        return parseOAuthStatus(res.output)
    }

    internal fun parseOAuthStatus(json: String): RcloneOAuthStatus? = runCatching {
        val obj = JSONObject(json)
        val status = obj.optCleanString("status").trim()
        val running = status.equals("running", ignoreCase = true)
        val authUrl = obj.optCleanString("authUrl").trim().takeIf { it.isNotBlank() }
        RcloneOAuthStatus(running = running, authUrl = authUrl)
    }.getOrNull()

    /**
     * Stops any lingering OAuth loopback listener on port 53682 via `config/oauthstop`.
     */
    suspend fun stopOAuthServer(context: Context): Result<Unit> {
        val res = RcloneNativeBridge.rpc(context, "config/oauthstop", "{}")
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(IllegalStateException(extractErrorMessage(res)))
    }

    /**
     * Starts Rclone's non-interactive config state machine (`config/create` with `nonInteractive=true`),
     * used for OAuth providers (Google Drive, OneDrive, Dropbox, Google Photos, Box, pCloud, Yandex).
     */
    suspend fun startInteractiveCreate(
        context: Context,
        name: String,
        type: String,
        parameters: Map<String, String> = emptyMap()
    ): Result<RcloneConfigStep> {
        val cleanName = name.trim()
        if (!isValidRemoteName(cleanName)) {
            return Result.failure(IllegalArgumentException("Remote name must use letters, digits, _, ., or -"))
        }
        val cleanType = type.trim()
        if (cleanType.isEmpty()) {
            return Result.failure(IllegalArgumentException("Remote type cannot be empty"))
        }
        val paramsJson = JSONObject()
        parameters.forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty() && v.isNotBlank()) {
                paramsJson.put(key, v.trim())
            }
        }
        val payload = JSONObject().apply {
            put("name", cleanName)
            put("type", cleanType)
            put("parameters", paramsJson)
            put("opt", JSONObject().put("obscure", true).put("nonInteractive", true))
        }
        val res = RcloneNativeBridge.rpc(context, "config/create", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        return Result.success(parseConfigStep(res.output))
    }

    /**
     * Advances Rclone's interactive config state machine (`config/update` with `state` + `result`).
     */
    suspend fun continueInteractiveConfig(
        context: Context,
        name: String,
        state: String,
        resultValue: String
    ): Result<RcloneConfigStep> {
        val payload = JSONObject().apply {
            put("name", name.trim())
            put("parameters", JSONObject())
            put(
                "opt",
                JSONObject()
                    .put("nonInteractive", true)
                    .put("continue", true)
                    .put("state", state)
                    .put("result", resultValue)
            )
        }
        val res = RcloneNativeBridge.rpc(context, "config/update", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        return Result.success(parseConfigStep(res.output))
    }

    /**
     * Returns `true` when [url] is the loopback OAuth redirect callback returning to
     * Rclone's local listener (for example `http://127.0.0.1:53682/?code=...&state=...`),
     * excluding the initial `/auth` launch URL.
     */
    fun isOAuthLoopbackCallbackUrl(url: String, expectedAuthUrl: String? = null): Boolean {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = parsed.host?.lowercase(Locale.ROOT) ?: return false
        if (host != "127.0.0.1" && host != "localhost" && host != "::1" && host != "[::1]") {
            return false
        }
        val expectedPort = expectedAuthUrl
            ?.let { runCatching { Uri.parse(it).port }.getOrNull() }
            ?.takeIf { it > 0 }
            ?: 53682
        val actualPort = parsed.port
        if (actualPort > 0 && actualPort != expectedPort) return false
        if (actualPort <= 0 && expectedPort != 80 && expectedPort != 443) return false
        val normalizedPath = (parsed.path ?: "").trimEnd('/').lowercase(Locale.ROOT)
        if (normalizedPath == "/auth") return false
        return !parsed.getQueryParameter("code").isNullOrBlank() ||
            !parsed.getQueryParameter("state").isNullOrBlank() ||
            !parsed.getQueryParameter("access_token").isNullOrBlank() ||
            !parsed.getQueryParameter("error").isNullOrBlank()
    }

    /**
     * Returns the OAuth error description/code when [url] is a loopback OAuth callback carrying
     * an `error` query parameter (such as `access_denied`), or `null` otherwise.
     */
    fun extractOAuthCallbackError(url: String, expectedAuthUrl: String? = null): String? {
        if (!isOAuthLoopbackCallbackUrl(url, expectedAuthUrl)) return null
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val err = parsed.getQueryParameter("error")?.trim().orEmpty()
        if (err.isEmpty()) return null
        val desc = parsed.getQueryParameter("error_description")?.trim().orEmpty()
        return if (desc.isNotEmpty()) "$err: $desc" else err
    }

    /**
     * Reads the current non-empty OAuth `token` value for [name] via `config/get`
     * (falling back to scanning `rclone.conf` on disk), or `null` if none is stored.
     */
    suspend fun getRemoteToken(context: Context, name: String): String? {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return null
        val payload = JSONObject().put("name", cleanName)
        val res = runCatching { RcloneNativeBridge.rpc(context, "config/get", payload.toString()) }.getOrNull()
        if (res != null && res.isSuccess) {
            val token = runCatching { JSONObject(res.output).optCleanString("token") }.getOrNull()?.trim().orEmpty()
            if (token.isNotEmpty() && token != "{}" && token != "null") {
                return token
            }
        }
        val configText = readConfigText(context)
        if (configText.isBlank()) return null
        var inTargetSection = false
        for (rawLine in configText.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("[") && line.endsWith("]") && line.length > 2) {
                inTargetSection = line.substring(1, line.length - 1).trim() == cleanName
            } else if (inTargetSection) {
                val eq = line.indexOf('=')
                if (eq > 0) {
                    val key = line.substring(0, eq).trim()
                    val value = line.substring(eq + 1).trim()
                    if (key.equals("token", ignoreCase = true) &&
                        value.isNotEmpty() &&
                        value != "{}" &&
                        value != "null"
                    ) {
                        return value
                    }
                }
            }
        }
        return null
    }

    /**
     * Checks whether Rclone has already persisted a non-empty OAuth `token` for [name]
     * via `config/get` (falling back to scanning `rclone.conf` on disk).
     */
    suspend fun hasRemoteToken(context: Context, name: String): Boolean =
        getRemoteToken(context, name) != null

    /**
     * Executes Rclone's local loopback OAuth flow (`config_is_local = true`) asynchronously,
     * stops any stale port-53682 listener first, obtains the auth URL via `config/oauthstatus`
     * (with JNI stdio capture fallback), invokes [onOpenAuthUrl] to launch the browser,
     * and waits for Rclone's OAuth callback to complete.
     *
     * Handles both standard `job/status` completion and cases where the async RC job expires
     * or stops reporting after the loopback callback has already saved the OAuth token.
     */
    suspend fun authorizeOAuthInBrowser(
        context: Context,
        name: String,
        state: String,
        onOpenAuthUrl: (String) -> Unit,
        hasCallbackCompleted: () -> Boolean = { false },
        previousToken: String? = null,
        pollIntervalMs: Long = 150L,
        timeoutMs: Long = 180_000L,
        postCallbackGraceMs: Long = 1_500L
    ): Result<RcloneConfigStep> {
        suspend fun hasFreshToken(): Boolean {
            val current = getRemoteToken(context, name.trim()) ?: return false
            return previousToken == null || current != previousToken
        }
        // Ensure any previous cancelled OAuth listener on 127.0.0.1:53682 is stopped first
        runCatching { stopOAuthServer(context) }
        RcloneNativeBridge.consumeCapturedAuthUrl()

        val cleanName = name.trim()
        val payload = JSONObject().apply {
            put("name", cleanName)
            put("parameters", JSONObject())
            put(
                "opt",
                JSONObject()
                    .put("nonInteractive", true)
                    .put("continue", true)
                    .put("state", state)
                    .put("result", "true")
            )
            put("_async", true)
        }
        val startRes = RcloneNativeBridge.rpc(context, "config/update", payload.toString())
        if (!startRes.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(startRes)))
        }
        val jobId = runCatching { JSONObject(startRes.output).optLong("jobid", -1L) }.getOrDefault(-1L)
        if (jobId <= 0L) {
            reloadConfig(context)
            return Result.success(parseConfigStep(startRes.output))
        }

        var browserLaunched = false
        var oauthServerSeenRunning = false
        var oauthServerStoppedAtMs = 0L
        var callbackSeenAtMs = 0L
        val deadline = System.currentTimeMillis() + timeoutMs
        try {
            while (System.currentTimeMillis() < deadline) {
                val now = System.currentTimeMillis()
                if (!browserLaunched) {
                    val oauthStatus = getOAuthStatus(context)
                    if (oauthStatus?.running == true) {
                        oauthServerSeenRunning = true
                    }
                    val fromRc = oauthStatus
                        ?.takeIf { it.running }
                        ?.authUrl
                    val captured = fromRc ?: RcloneNativeBridge.consumeCapturedAuthUrl()
                    if (!captured.isNullOrBlank()) {
                        browserLaunched = true
                        onOpenAuthUrl(captured)
                    }
                }
                val statusRes = getJobStatus(context, jobId)
                val status = statusRes.getOrNull()
                if (status != null && status.finished) {
                    return if (status.success) {
                        reloadConfig(context)
                        Result.success(parseConfigStep(status.outputJson ?: "{}"))
                    } else {
                        Result.failure(IllegalStateException(status.error ?: "OAuth authorization failed"))
                    }
                }
                if (browserLaunched) {
                    if (callbackSeenAtMs == 0L && runCatching { hasCallbackCompleted() }.getOrDefault(false)) {
                        callbackSeenAtMs = now
                    }
                    if (statusRes.isFailure) {
                        // Async RC jobs can expire after job_expire_duration (60s) while the user
                        // completes sign-in; recover cleanly if Rclone already persisted a fresh token.
                        if (hasFreshToken()) {
                            reloadConfig(context)
                            return Result.success(RcloneConfigStep(state = ""))
                        }
                    } else {
                        val oauthStatus = getOAuthStatus(context)
                        if (oauthStatus?.running == true) {
                            oauthServerSeenRunning = true
                            oauthServerStoppedAtMs = 0L
                        } else if (oauthStatus != null && !oauthStatus.running &&
                            (oauthServerSeenRunning || callbackSeenAtMs > 0L)
                        ) {
                            if (oauthServerStoppedAtMs == 0L) {
                                oauthServerStoppedAtMs = now
                            }
                        }
                        val oauthStopReady = oauthServerStoppedAtMs > 0L &&
                            (now - oauthServerStoppedAtMs) >= postCallbackGraceMs
                        val callbackReady = callbackSeenAtMs > 0L &&
                            (now - callbackSeenAtMs) >= (postCallbackGraceMs + 1_000L)
                        if ((oauthStopReady || callbackReady) && hasFreshToken()) {
                            val finalCheck = getJobStatus(context, jobId).getOrNull()
                            if (finalCheck != null && finalCheck.finished) {
                                return if (finalCheck.success) {
                                    reloadConfig(context)
                                    Result.success(parseConfigStep(finalCheck.outputJson ?: "{}"))
                                } else {
                                    Result.failure(IllegalStateException(finalCheck.error ?: "OAuth authorization failed"))
                                }
                            }
                            reloadConfig(context)
                            return Result.success(RcloneConfigStep(state = ""))
                        }
                    }
                }
                delay(pollIntervalMs)
            }
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                runCatching { stopOAuthServer(context) }
                runCatching { stopJob(context, jobId) }
            }
            throw ce
        }
        runCatching { stopOAuthServer(context) }
        runCatching { stopJob(context, jobId) }
        return Result.failure(IllegalStateException("Timed out waiting for OAuth sign-in"))
    }

    internal fun parseConfigStep(json: String): RcloneConfigStep {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return RcloneConfigStep(state = "")
        val state = obj.optCleanString("State").trim()
        val error = obj.optCleanString("Error").trim()
        val opt = obj.optJSONObject("Option")
        val examples = mutableListOf<RcloneConfigExample>()
        val exArr = opt?.optJSONArray("Examples")
        if (exArr != null) {
            for (i in 0 until exArr.length()) {
                val ex = exArr.optJSONObject(i) ?: continue
                examples.add(
                    RcloneConfigExample(
                        value = ex.optCleanString("Value"),
                        help = ex.optCleanString("Help")
                    )
                )
            }
        }
        val rawDefault = opt?.let {
            if (it.isNull("Default")) "" else it.opt("Default")?.toString().orEmpty()
        }.orEmpty()
        return RcloneConfigStep(
            state = state,
            optionName = opt?.optCleanString("Name").orEmpty(),
            optionHelp = opt?.optCleanString("Help").orEmpty(),
            optionType = opt?.optCleanString("Type").orEmpty().ifBlank { "string" },
            defaultValue = opt?.optCleanString("DefaultStr").orEmpty()
                .ifBlank { rawDefault },
            examples = examples,
            error = error,
            exclusive = opt?.optBoolean("Exclusive", false) ?: false,
            isPassword = opt?.optBoolean("IsPassword", false) ?: false,
            required = opt?.optBoolean("Required", false) ?: false
        )
    }


    suspend fun getRemoteConfig(context: Context, name: String): Result<Map<String, String>> {
        val payload = JSONObject().put("name", name.trim())
        val res = RcloneNativeBridge.rpc(context, "config/get", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        val obj = runCatching { JSONObject(res.output) }.getOrNull() ?: JSONObject()
        val map = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optCleanString(k)
            if (k != "type" && k != "token") {
                map[k] = v
            }
        }
        return Result.success(map)
    }

    suspend fun updateRemote(
        context: Context,
        name: String,
        parameters: Map<String, String>
    ): Result<Unit> {
        val paramsJson = JSONObject()
        parameters.forEach { (k, v) ->
            val key = k.trim()
            val trimmed = v.trim()
            if (key.isNotEmpty() && !(key in OBSCURED_PASSWORD_KEYS && trimmed.isEmpty())) {
                paramsJson.put(key, trimmed)
            }
        }
        val payload = JSONObject().apply {
            put("name", name.trim())
            put("parameters", paramsJson)
            put("opt", JSONObject().put("obscure", true).put("nonInteractive", true))
        }
        val res = RcloneNativeBridge.rpc(context, "config/update", payload.toString())
        return if (res.isSuccess) {
            reloadConfig(context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
    }

    /**
     * Updates an existing remote's parameters and starts Rclone's interactive config/re-auth
     * state machine (`config/update` with `all=true`, `nonInteractive=true`), allowing OAuth
     * remotes to re-authorize after changing `client_id` / `client_secret` or token expiry.
     */
    suspend fun startInteractiveUpdate(
        context: Context,
        name: String,
        parameters: Map<String, String> = emptyMap()
    ): Result<RcloneConfigStep> {
        val cleanName = name.trim()
        if (!isValidRemoteName(cleanName)) {
            return Result.failure(IllegalArgumentException("Remote name must use letters, digits, _, ., or -"))
        }
        val paramsJson = JSONObject()
        parameters.forEach { (k, v) ->
            val key = k.trim()
            val trimmed = v.trim()
            if (key.isNotEmpty() && !(key in OBSCURED_PASSWORD_KEYS && trimmed.isEmpty())) {
                paramsJson.put(key, trimmed)
            }
        }
        val payload = JSONObject().apply {
            put("name", cleanName)
            put("parameters", paramsJson)
            put(
                "opt",
                JSONObject()
                    .put("obscure", true)
                    .put("nonInteractive", true)
                    .put("all", true)
            )
        }
        val res = RcloneNativeBridge.rpc(context, "config/update", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        reloadConfig(context)
        return Result.success(parseConfigStep(res.output))
    }

    suspend fun moveFile(
        context: Context,
        srcFs: String,
        srcRemote: String,
        dstFs: String,
        dstRemote: String
    ): Result<Unit> {
        val payload = JSONObject().apply {
            put("srcFs", srcFs)
            put("srcRemote", normalizeSubPath(srcRemote))
            put("dstFs", dstFs)
            put("dstRemote", normalizeSubPath(dstRemote))
        }
        val res = RcloneNativeBridge.rpc(context, "operations/movefile", payload.toString())
        return if (res.isSuccess) {
            val srcRemoteName = srcFs.substringBefore(':')
            val dstRemoteName = dstFs.substringBefore(':')
            invalidateDirectoryCache(srcRemoteName, normalizeSubPath(srcRemote).substringBeforeLast('/', ""), context)
            invalidateDirectoryCache(dstRemoteName, normalizeSubPath(dstRemote).substringBeforeLast('/', ""), context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
    }

    suspend fun publicLink(
        context: Context,
        remoteName: String,
        remotePath: String
    ): Result<String> {
        val payload = JSONObject().apply {
            put("fs", normalizeRemoteFs(remoteName))
            put("remote", normalizeSubPath(remotePath))
        }
        val res = RcloneNativeBridge.rpc(context, "operations/publiclink", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        val url = runCatching { JSONObject(res.output).optCleanString("url") }.getOrDefault("").trim()
        return if (url.isNotBlank()) Result.success(url)
        else Result.failure(IllegalStateException("Remote did not return a public link"))
    }

    fun loadSavedTasks(context: Context): List<RcloneSavedTask> {
        val prefs = context.getSharedPreferences("emre_rclone_tasks", Context.MODE_PRIVATE)
        val raw = prefs.getString("tasks_json", null) ?: return emptyList()
        return parseSavedTasks(raw)
    }

    fun saveTasks(context: Context, tasks: List<RcloneSavedTask>) {
        val prefs = context.getSharedPreferences("emre_rclone_tasks", Context.MODE_PRIVATE)
        prefs.edit().putString("tasks_json", serializeSavedTasks(tasks)).apply()
    }

    internal fun serializeSavedTasks(tasks: List<RcloneSavedTask>): String {
        val arr = JSONArray()
        tasks.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("title", t.title)
                    put("remoteName", t.remoteName)
                    put("remotePath", t.remotePath)
                    put("localPath", t.localPath)
                    put("mode", t.mode.name)
                    put("direction", t.direction.name)
                    put("bisyncResync", t.bisyncResync)
                }
            )
        }
        return arr.toString()
    }

    internal fun parseSavedTasks(json: String): List<RcloneSavedTask> = runCatching {
        val arr = JSONArray(json)
        val out = ArrayList<RcloneSavedTask>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val mode = runCatching { RcloneTransferMode.valueOf(obj.optString("mode")) }
                .getOrDefault(RcloneTransferMode.COPY)
            val direction = runCatching { RcloneTaskDirection.valueOf(obj.optString("direction")) }
                .getOrDefault(RcloneTaskDirection.UPLOAD)
            val id = obj.optString("id").ifBlank { continue }
            val remoteName = obj.optString("remoteName").ifBlank { continue }
            out.add(
                RcloneSavedTask(
                    id = id,
                    title = obj.optString("title").ifBlank { "$remoteName ${mode.label}" },
                    remoteName = remoteName,
                    remotePath = obj.optString("remotePath"),
                    localPath = obj.optString("localPath"),
                    mode = mode,
                    direction = direction,
                    bisyncResync = obj.optBoolean("bisyncResync", false)
                )
            )
        }
        out
    }.getOrDefault(emptyList())

    suspend fun deleteRemote(context: Context, name: String): Result<Unit> {
        val payload = JSONObject().put("name", name.trim())
        val res = RcloneNativeBridge.rpc(context, "config/delete", payload.toString())
        return if (res.isSuccess) {
            invalidateDirectoryCache(name, context = context)
            runCatching { RcloneNativeBridge.rpc(context, "fscache/clear", "{}") }
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
    }

    suspend fun listEntries(
        context: Context,
        remoteName: String,
        remotePath: String = "",
        forceRefresh: Boolean = false,
        includeModTime: Boolean = false
    ): Result<List<RcloneEntry>> {
        val key = cacheKey(remoteName, remotePath)
        val reqKey = ListingRequestKey(key, includeModTime)
        if (!forceRefresh) {
            val cached = getCachedEntries(key.remoteName, key.path)
            if (cached != null && cached.isFresh && (!includeModTime || cached.entries.none { !it.isDir && it.modTime.isBlank() })) {
                return Result.success(cached.entries)
            }
            inFlightListings[reqKey]?.let { existing ->
                try {
                    return existing.await()
                } catch (ce: CancellationException) {
                    if (!coroutineContext.isActive) throw ce
                    // Leader coroutine (e.g. background prefetch) was cancelled; fall through to fetch directly.
                }
            }
        }

        val deferred = CompletableDeferred<Result<List<RcloneEntry>>>()
        if (!forceRefresh) {
            val raced = inFlightListings.putIfAbsent(reqKey, deferred)
            if (raced != null) {
                try {
                    return raced.await()
                } catch (ce: CancellationException) {
                    if (!coroutineContext.isActive) throw ce
                    // Leader cancelled while racing; continue with our own request below.
                }
            }
        }

        val result = try {
            // Fast listing options matching official rclone GUI / RC best practices:
            // - recurse=false keeps single-directory scope explicit
            // - noMimeType=true skips per-entry fs.MimeType() lookups (extension detection handles media/files)
            // - noModTime=true (default) eliminates per-object HEAD/STAT round-trips on S3/B2/WebDAV/HTTP/SFTP
            val opt = JSONObject().apply {
                put("recurse", false)
                put("noMimeType", true)
                put("noModTime", !includeModTime)
            }
            val payload = JSONObject().apply {
                put("fs", normalizeRemoteFs(key.remoteName))
                put("remote", key.path)
                put("opt", opt)
            }
            val res = RcloneNativeBridge.rpcBytes(context, "operations/list", payload.toString())
            if (!res.isSuccess) {
                Result.failure(IllegalStateException(extractErrorMessage(RcloneRpcResult(res.status, res.outputString()))))
            } else {
                val parsed = withContext(Dispatchers.Default) { parseEntries(res.outputBytes) }
                putCachedEntries(context, key, parsed)
                Result.success(parsed)
            }
        } catch (ce: CancellationException) {
            if (!forceRefresh) {
                inFlightListings.remove(reqKey, deferred)
            }
            deferred.cancel(ce)
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            if (!forceRefresh) {
                inFlightListings.remove(reqKey, deferred)
            }
        }
        deferred.complete(result)
        return result
    }

    private fun nextSafeString(reader: JsonReader): String =
        when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                ""
            }
            JsonToken.STRING -> reader.nextString()
            JsonToken.NUMBER -> reader.nextString()
            JsonToken.BOOLEAN -> reader.nextBoolean().toString()
            else -> {
                reader.skipValue()
                ""
            }
        }

    private fun nextSafeLong(reader: JsonReader, defaultValue: Long): Long =
        when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                defaultValue
            }
            JsonToken.NUMBER -> runCatching { reader.nextLong() }.getOrDefault(defaultValue)
            JsonToken.STRING -> reader.nextString().toLongOrNull() ?: defaultValue
            else -> {
                reader.skipValue()
                defaultValue
            }
        }

    private fun nextSafeBoolean(reader: JsonReader, defaultValue: Boolean): Boolean =
        when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                defaultValue
            }
            JsonToken.BOOLEAN -> reader.nextBoolean()
            JsonToken.STRING -> reader.nextString().equals("true", ignoreCase = true)
            else -> {
                reader.skipValue()
                defaultValue
            }
        }

    internal fun parseEntries(json: String): List<RcloneEntry> =
        parseEntries(json.toByteArray(Charsets.UTF_8))

    internal fun parseEntries(bytes: ByteArray): List<RcloneEntry> {
        if (bytes.isEmpty()) return emptyList()
        val out = ArrayList<RcloneEntry>(64)
        runCatching {
            JsonReader(InputStreamReader(ByteArrayInputStream(bytes), Charsets.UTF_8)).use { reader ->
                reader.isLenient = true
                if (reader.peek() != JsonToken.BEGIN_OBJECT) return emptyList()
                reader.beginObject()
                while (reader.hasNext()) {
                    if (reader.nextName() == "list" && reader.peek() == JsonToken.BEGIN_ARRAY) {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                                reader.skipValue()
                                continue
                            }
                            var path = ""
                            var name = ""
                            var size = -1L
                            var mimeType = ""
                            var modTime = ""
                            var isDir = false
                            reader.beginObject()
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "Path" -> path = nextSafeString(reader)
                                    "Name" -> name = nextSafeString(reader)
                                    "Size" -> size = nextSafeLong(reader, -1L)
                                    "MimeType" -> mimeType = nextSafeString(reader)
                                    "ModTime" -> modTime = nextSafeString(reader)
                                    "IsDir" -> isDir = nextSafeBoolean(reader, false)
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                            val resolvedName = name.ifBlank { path.substringAfterLast('/') }
                            if (resolvedName.isNotBlank()) {
                                out.add(
                                    RcloneEntry(
                                        path = path,
                                        name = resolvedName,
                                        size = size,
                                        mimeType = mimeType,
                                        modTime = modTime,
                                        isDir = isDir
                                    )
                                )
                            }
                        }
                        reader.endArray()
                    } else {
                        reader.skipValue()
                    }
                }
                reader.endObject()
            }
        }
        return out.sortedWith(compareByDescending<RcloneEntry> { it.isDir }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    suspend fun about(context: Context, remoteName: String): Result<RcloneAbout> {
        val payload = JSONObject().put("fs", normalizeRemoteFs(remoteName))
        val res = RcloneNativeBridge.rpc(context, "operations/about", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        return Result.success(parseAbout(res.output))
    }

    internal fun parseAbout(json: String): RcloneAbout {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return RcloneAbout()
        fun optNullableLong(key: String): Long? = if (obj.has(key) && !obj.isNull(key)) obj.optLong(key) else null
        return RcloneAbout(
            total = optNullableLong("total"),
            used = optNullableLong("used"),
            free = optNullableLong("free"),
            trashed = optNullableLong("trashed")
        )
    }

    suspend fun mkdir(context: Context, remoteName: String, remotePath: String): Result<Unit> {
        val cleanPath = normalizeSubPath(remotePath)
        val payload = JSONObject().apply {
            put("fs", normalizeRemoteFs(remoteName))
            put("remote", cleanPath)
        }
        val res = RcloneNativeBridge.rpc(context, "operations/mkdir", payload.toString())
        return if (res.isSuccess) {
            invalidateDirectoryCache(remoteName, cleanPath.substringBeforeLast('/', ""), context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
    }

    suspend fun deleteFile(context: Context, remoteName: String, remotePath: String): Result<Unit> {
        val cleanPath = normalizeSubPath(remotePath)
        val payload = JSONObject().apply {
            put("fs", normalizeRemoteFs(remoteName))
            put("remote", cleanPath)
        }
        val res = RcloneNativeBridge.rpc(context, "operations/deletefile", payload.toString())
        return if (res.isSuccess) {
            invalidateDirectoryCache(remoteName, cleanPath.substringBeforeLast('/', ""), context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
    }

    suspend fun purgeDir(context: Context, remoteName: String, remotePath: String): Result<Unit> {
        val cleanPath = normalizeSubPath(remotePath)
        val payload = JSONObject().apply {
            put("fs", normalizeRemoteFs(remoteName))
            put("remote", cleanPath)
        }
        val res = RcloneNativeBridge.rpc(context, "operations/purge", payload.toString())
        return if (res.isSuccess) {
            invalidateDirectoryCache(remoteName, context = context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
    }

    suspend fun copyFile(
        context: Context,
        srcFs: String,
        srcRemote: String,
        dstFs: String,
        dstRemote: String,
        async: Boolean = false,
        group: String? = null
    ): Result<Long?> {
        val payload = JSONObject().apply {
            put("srcFs", srcFs)
            put("srcRemote", normalizeSubPath(srcRemote))
            put("dstFs", dstFs)
            put("dstRemote", normalizeSubPath(dstRemote))
            if (async) put("_async", true)
            if (!group.isNullOrBlank()) put("_group", group)
        }
        val res = RcloneNativeBridge.rpc(context, "operations/copyfile", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        val jobId = runCatching { JSONObject(res.output).optLong("jobid", -1L) }
            .getOrDefault(-1L)
            .takeIf { it > 0L }
        return Result.success(jobId)
    }

    suspend fun sync(
        context: Context,
        srcFs: String,
        dstFs: String,
        async: Boolean = true,
        group: String? = null
    ): Result<Long?> = runSyncLike(context, "sync/sync", srcFs, dstFs, async, group)

    suspend fun copy(
        context: Context,
        srcFs: String,
        dstFs: String,
        async: Boolean = true,
        group: String? = null
    ): Result<Long?> = runSyncLike(context, "sync/copy", srcFs, dstFs, async, group)

    suspend fun move(
        context: Context,
        srcFs: String,
        dstFs: String,
        async: Boolean = true,
        group: String? = null
    ): Result<Long?> = runSyncLike(context, "sync/move", srcFs, dstFs, async, group)

    suspend fun bisync(
        context: Context,
        path1: String,
        path2: String,
        resync: Boolean = false,
        async: Boolean = true,
        group: String? = null
    ): Result<Long?> {
        val payload = JSONObject().apply {
            put("path1", path1)
            put("path2", path2)
            if (resync) put("resync", true)
            if (async) put("_async", true)
            if (!group.isNullOrBlank()) put("_group", group)
        }
        val res = RcloneNativeBridge.rpc(context, "sync/bisync", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        val jobId = runCatching { JSONObject(res.output).optLong("jobid", -1L) }
            .getOrDefault(-1L)
            .takeIf { it > 0L }
        return Result.success(jobId)
    }

    private suspend fun runSyncLike(
        context: Context,
        method: String,
        srcFs: String,
        dstFs: String,
        async: Boolean,
        group: String?
    ): Result<Long?> {
        val payload = JSONObject().apply {
            put("srcFs", srcFs)
            put("dstFs", dstFs)
            if (async) put("_async", true)
            if (!group.isNullOrBlank()) put("_group", group)
        }
        val res = RcloneNativeBridge.rpc(context, method, payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        val jobId = runCatching { JSONObject(res.output).optLong("jobid", -1L) }
            .getOrDefault(-1L)
            .takeIf { it > 0L }
        return Result.success(jobId)
    }

    suspend fun serveStart(
        context: Context,
        remoteName: String,
        type: String = "http",
        addr: String = "127.0.0.1:0",
        vfsCacheMode: String = "minimal"
    ): Result<RcloneServeInstance> {
        val payload = JSONObject().apply {
            put("type", type)
            put("fs", normalizeRemoteFs(remoteName))
            put("addr", addr)
            put("vfsOpt", JSONObject().put("CacheMode", vfsCacheMode))
        }
        val res = RcloneNativeBridge.rpc(context, "serve/start", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        val obj = runCatching { JSONObject(res.output) }.getOrNull()
        val id = obj?.optCleanString("id").orEmpty()
        val boundAddr = obj?.optCleanString("addr").orEmpty()
        if (id.isBlank() || boundAddr.isBlank()) {
            return Result.failure(IllegalStateException("serve/start returned incomplete server info"))
        }
        return Result.success(
            RcloneServeInstance(
                id = id,
                remoteName = remoteName.trim().removeSuffix(":"),
                addr = boundAddr,
                type = type
            )
        )
    }

    suspend fun serveStop(context: Context, serverId: String): Result<Unit> {
        val payload = JSONObject().put("id", serverId)
        val res = RcloneNativeBridge.rpc(context, "serve/stop", payload.toString())
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(IllegalStateException(extractErrorMessage(res)))
    }

    suspend fun serveList(context: Context): Result<List<RcloneServeInstance>> {
        val res = RcloneNativeBridge.rpc(context, "serve/list", "{}")
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        val obj = runCatching { JSONObject(res.output) }.getOrNull()
        val arr = obj?.optJSONArray("list") ?: return Result.success(emptyList())
        val out = ArrayList<RcloneServeInstance>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optCleanString("id")
            val addr = item.optCleanString("addr")
            val params = item.optJSONObject("params")
            val fs = params?.optCleanString("fs").orEmpty().removeSuffix(":")
            val type = params?.optCleanString("type").orEmpty().ifBlank { "http" }
            if (id.isNotBlank() && addr.isNotBlank()) {
                out.add(RcloneServeInstance(id = id, remoteName = fs, addr = addr, type = type))
            }
        }
        return Result.success(out)
    }

    suspend fun getJobStatus(context: Context, jobId: Long): Result<RcloneJobStatus> {
        val payload = JSONObject().put("jobid", jobId)
        val res = RcloneNativeBridge.rpc(context, "job/status", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        return Result.success(parseJobStatus(jobId, res.output))
    }

    internal fun parseJobStatus(jobId: Long, json: String): RcloneJobStatus {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return RcloneJobStatus(
            jobId = jobId,
            finished = true,
            success = false,
            error = "Invalid job status payload"
        )
        val outputObj = obj.optJSONObject("output")
        return RcloneJobStatus(
            jobId = obj.optLong("id", jobId),
            finished = obj.optBoolean("finished", false),
            success = obj.optBoolean("success", false),
            error = obj.optCleanString("error").takeIf { it.isNotBlank() },
            durationSec = obj.optDouble("duration", 0.0),
            outputJson = outputObj?.toString()
        )
    }

    suspend fun stopJob(context: Context, jobId: Long): Result<Unit> {
        val payload = JSONObject().put("jobid", jobId)
        val res = RcloneNativeBridge.rpc(context, "job/stop", payload.toString())
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(IllegalStateException(extractErrorMessage(res)))
    }

    suspend fun getStats(context: Context, group: String? = null): Result<RcloneTransferStats> {
        val payload = JSONObject().apply {
            if (!group.isNullOrBlank()) put("group", group)
        }
        val res = RcloneNativeBridge.rpc(context, "core/stats", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        return Result.success(parseTransferStats(res.output))
    }

    internal fun parseTransferStats(json: String): RcloneTransferStats {
        val obj = runCatching { JSONObject(json) }.getOrNull()
        return RcloneTransferStats(
            bytes = obj?.optLong("bytes", 0L) ?: 0L,
            totalBytes = obj?.optLong("totalBytes", 0L) ?: 0L,
            speed = obj?.optDouble("speed", 0.0) ?: 0.0,
            transfers = obj?.optInt("transfers", 0) ?: 0,
            totalTransfers = obj?.optInt("totalTransfers", 0) ?: 0,
            errors = obj?.optInt("errors", 0) ?: 0,
            etaSec = if (obj != null && obj.has("eta") && !obj.isNull("eta")) obj.optLong("eta") else null
        )
    }

    suspend fun runRawRpc(
        context: Context,
        method: String,
        jsonInput: String
    ): RcloneRpcResult = RcloneNativeBridge.rpc(
        context = context,
        method = method.trim(),
        inputJson = jsonInput.trim().ifEmpty { "{}" }
    )

    suspend fun readConfigText(context: Context): String = withContext(Dispatchers.IO) {
        val file = RcloneNativeBridge.configFile(context)
        if (file.isFile) runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("") else ""
    }

    data class RcloneBackupPayload(
        val configText: String,
        val savedTasks: List<RcloneSavedTask>?,
        val isZipBackup: Boolean
    )

    data class RcloneImportSummary(
        val remoteNames: List<String>,
        val importedTaskCount: Int,
        val merged: Boolean,
        val wasZipBackup: Boolean
    )

    /**
     * Forces librclone to reload `rclone.conf` from disk and invalidates cached
     * backend instances so newly imported or edited credentials apply immediately
     * without restarting the app.
     */
    suspend fun reloadConfig(context: Context) {
        invalidateDirectoryCache(context = context)
        val file = RcloneNativeBridge.configFile(context)
        if (!isAvailable(context)) return
        runCatching {
            val payload = JSONObject().put("path", file.absolutePath).toString()
            RcloneNativeBridge.rpc(context, "config/setpath", payload)
        }
        runCatching {
            RcloneNativeBridge.rpc(context, "fscache/clear", "{}")
        }
    }

    suspend fun writeConfigText(context: Context, content: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val file = RcloneNativeBridge.configFile(context)
            file.parentFile?.mkdirs()
            file.writeText(content, Charsets.UTF_8)
            reloadConfig(context)
            file
        }
    }

    fun parseConfigSectionNames(configText: String): List<String> {
        val names = LinkedHashSet<String>()
        configText.lineSequence().forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length > 2) {
                val section = trimmed.substring(1, trimmed.length - 1).trim()
                if (section.isNotEmpty()) names.add(section)
            }
        }
        return names.toList()
    }

    /**
     * Merges INI `[remote]` sections from [incoming] into [existing].
     * Matching remote names are updated with the incoming definition; all other
     * existing remotes are preserved in order.
     */
    fun mergeRcloneConfigs(existing: String, incoming: String): String {
        fun parseSections(text: String): LinkedHashMap<String, MutableList<String>> {
            val map = LinkedHashMap<String, MutableList<String>>()
            var currentKey = ""
            text.lineSequence().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length > 2) {
                    currentKey = trimmed.substring(1, trimmed.length - 1).trim()
                    map[currentKey] = mutableListOf(trimmed)
                } else if (currentKey.isNotEmpty()) {
                    map.getOrPut(currentKey) { mutableListOf("[$currentKey]") }.add(line)
                }
            }
            return map
        }

        val merged = parseSections(existing)
        val inc = parseSections(incoming)
        for ((k, lines) in inc) {
            merged[k] = lines
        }
        return merged.values.joinToString("\n\n") { lines ->
            lines.dropLastWhile { it.isBlank() }.joinToString("\n")
        }.trimEnd() + if (merged.isNotEmpty()) "\n" else ""
    }

    /**
     * Parses either a standalone `rclone.conf` INI file or a Round Sync / Emre Gallery
     * backup `.zip` archive (containing `rclone.conf` and optional `tasks.json`).
     */
    fun parseImportedBytes(bytes: ByteArray): Result<RcloneBackupPayload> = runCatching {
        if (bytes.isEmpty()) error("Selected file is empty")
        val isZip = bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte()) &&
            (bytes[3] == 0x04.toByte() || bytes[3] == 0x06.toByte() || bytes[3] == 0x08.toByte())

        if (isZip) {
            var confText: String? = null
            var tasksText: String? = null
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val lower = entry.name.lowercase()
                        when {
                            lower == "rclone.conf" || lower.endsWith("/rclone.conf") || (confText == null && lower.endsWith(".conf")) -> {
                                confText = zis.readBytes().toString(Charsets.UTF_8)
                            }
                            lower == "tasks.json" || lower.endsWith("/tasks.json") -> {
                                tasksText = zis.readBytes().toString(Charsets.UTF_8)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            val resolvedConf = confText ?: error("No rclone.conf found inside backup zip")
            val parsedTasks = tasksText?.let { parseSavedTasks(it) }
            RcloneBackupPayload(
                configText = resolvedConf,
                savedTasks = parsedTasks,
                isZipBackup = true
            )
        } else {
            val text = bytes.toString(Charsets.UTF_8)
            val sections = parseConfigSectionNames(text)
            if (sections.isEmpty()) {
                error("File does not look like a valid rclone.conf (no [remote] sections found)")
            }
            RcloneBackupPayload(
                configText = text,
                savedTasks = null,
                isZipBackup = false
            )
        }
    }

    fun buildBackupZipBytes(configText: String, savedTasks: List<RcloneSavedTask>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("rclone.conf"))
            zos.write(configText.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("tasks.json"))
            zos.write(serializeSavedTasks(savedTasks).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        merge: Boolean
    ): Result<RcloneImportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not open selected file")
            val payload = parseImportedBytes(bytes).getOrThrow()
            val finalConf = if (merge) {
                val current = readConfigText(context)
                if (current.isBlank()) payload.configText else mergeRcloneConfigs(current, payload.configText)
            } else {
                payload.configText
            }
            writeConfigText(context, finalConf).getOrThrow()

            var importedTasks = 0
            val incomingTasks = payload.savedTasks
            if (!incomingTasks.isNullOrEmpty()) {
                val mergedTasks = if (merge) {
                    val existing = loadSavedTasks(context)
                    val existingIds = existing.map { it.id }.toSet()
                    val added = incomingTasks.filterNot { it.id in existingIds }
                    importedTasks = added.size
                    existing + added
                } else {
                    importedTasks = incomingTasks.size
                    incomingTasks
                }
                saveTasks(context, mergedTasks)
            }

            RcloneImportSummary(
                remoteNames = parseConfigSectionNames(payload.configText),
                importedTaskCount = importedTasks,
                merged = merge,
                wasZipBackup = payload.isZipBackup
            )
        }
    }

    private fun openWritableStream(context: Context, uri: Uri) =
        runCatching { context.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: context.contentResolver.openOutputStream(uri, "w")
            ?: context.contentResolver.openOutputStream(uri)

    suspend fun exportConfigToUri(context: Context, uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val conf = readConfigText(context)
            openWritableStream(context, uri)?.use { out ->
                out.write(conf.toByteArray(Charsets.UTF_8))
            } ?: error("Could not open destination file")
        }
    }

    suspend fun exportBackupZipToUri(context: Context, uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val conf = readConfigText(context)
            val tasks = loadSavedTasks(context)
            val zipBytes = buildBackupZipBytes(conf, tasks)
            openWritableStream(context, uri)?.use { out ->
                out.write(zipBytes)
            } ?: error("Could not open destination file")
        }
    }
}

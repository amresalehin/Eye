package com.amresalehin.emregallery.files.rclone

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import kotlin.coroutines.coroutineContext

/**
 * Remote file/directory operations, streaming entry parsing, sync/copy/move/bisync,
 * local serve lifecycle, and async job status/transfer stats RPCs.
 */
internal object RcloneOperationsClient {

    suspend fun moveFile(
        context: Context,
        srcFs: String,
        srcRemote: String,
        dstFs: String,
        dstRemote: String
    ): Result<Unit> {
        val payload = JSONObject().apply {
            put("srcFs", srcFs)
            put("srcRemote", RcloneRpcUtils.normalizeSubPath(srcRemote))
            put("dstFs", dstFs)
            put("dstRemote", RcloneRpcUtils.normalizeSubPath(dstRemote))
        }
        val res = RcloneNativeBridge.rpc(context, "operations/movefile", payload.toString())
        return if (res.isSuccess) {
            val srcRemoteName = srcFs.substringBefore(':')
            val dstRemoteName = dstFs.substringBefore(':')
            RcloneDirectoryCache.invalidateDirectoryCache(srcRemoteName, RcloneRpcUtils.normalizeSubPath(srcRemote).substringBeforeLast('/', ""), context)
            RcloneDirectoryCache.invalidateDirectoryCache(dstRemoteName, RcloneRpcUtils.normalizeSubPath(dstRemote).substringBeforeLast('/', ""), context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
        }
    }

    suspend fun publicLink(
        context: Context,
        remoteName: String,
        remotePath: String
    ): Result<String> {
        val payload = JSONObject().apply {
            put("fs", RcloneRpcUtils.normalizeRemoteFs(remoteName))
            put("remote", RcloneRpcUtils.normalizeSubPath(remotePath))
        }
        val res = RcloneNativeBridge.rpc(context, "operations/publiclink", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
        }
        val url = runCatching { JSONObject(res.output).optCleanString("url") }.getOrDefault("").trim()
        return if (url.isNotBlank()) Result.success(url)
        else Result.failure(IllegalStateException("Remote did not return a public link"))
    }

    suspend fun listEntries(
        context: Context,
        remoteName: String,
        remotePath: String = "",
        forceRefresh: Boolean = false,
        includeModTime: Boolean = false
    ): Result<List<RcloneEntry>> {
        val key = RcloneDirectoryCache.cacheKey(remoteName, remotePath)
        val reqKey = RcloneDirectoryCache.ListingRequestKey(key, includeModTime)
        if (!forceRefresh) {
            val cached = RcloneDirectoryCache.getCachedEntries(key.remoteName, key.path)
            if (cached != null && cached.isFresh && (!includeModTime || cached.entries.none { !it.isDir && it.modTime.isBlank() })) {
                return Result.success(cached.entries)
            }
            RcloneDirectoryCache.inFlightListings[reqKey]?.let { existing ->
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
            val raced = RcloneDirectoryCache.inFlightListings.putIfAbsent(reqKey, deferred)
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
                put("fs", RcloneRpcUtils.normalizeRemoteFs(key.remoteName))
                put("remote", key.path)
                put("opt", opt)
            }
            val res = RcloneNativeBridge.rpcBytes(context, "operations/list", payload.toString())
            if (!res.isSuccess) {
                Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(RcloneRpcResult(res.status, res.outputString()))))
            } else {
                val parsed = withContext(Dispatchers.Default) { parseEntries(res.outputBytes) }
                RcloneDirectoryCache.putCachedEntries(context, key, parsed)
                Result.success(parsed)
            }
        } catch (ce: CancellationException) {
            if (!forceRefresh) {
                RcloneDirectoryCache.inFlightListings.remove(reqKey, deferred)
            }
            deferred.cancel(ce)
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            if (!forceRefresh) {
                RcloneDirectoryCache.inFlightListings.remove(reqKey, deferred)
            }
        }
        deferred.complete(result)
        return result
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
                                    "Path" -> path = RcloneRpcUtils.nextSafeString(reader)
                                    "Name" -> name = RcloneRpcUtils.nextSafeString(reader)
                                    "Size" -> size = RcloneRpcUtils.nextSafeLong(reader, -1L)
                                    "MimeType" -> mimeType = RcloneRpcUtils.nextSafeString(reader)
                                    "ModTime" -> modTime = RcloneRpcUtils.nextSafeString(reader)
                                    "IsDir" -> isDir = RcloneRpcUtils.nextSafeBoolean(reader, false)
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
        val payload = JSONObject().put("fs", RcloneRpcUtils.normalizeRemoteFs(remoteName))
        val res = RcloneNativeBridge.rpc(context, "operations/about", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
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
        val cleanPath = RcloneRpcUtils.normalizeSubPath(remotePath)
        val payload = JSONObject().apply {
            put("fs", RcloneRpcUtils.normalizeRemoteFs(remoteName))
            put("remote", cleanPath)
        }
        val res = RcloneNativeBridge.rpc(context, "operations/mkdir", payload.toString())
        return if (res.isSuccess) {
            RcloneDirectoryCache.invalidateDirectoryCache(remoteName, cleanPath.substringBeforeLast('/', ""), context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
        }
    }

    suspend fun deleteFile(context: Context, remoteName: String, remotePath: String): Result<Unit> {
        val cleanPath = RcloneRpcUtils.normalizeSubPath(remotePath)
        val payload = JSONObject().apply {
            put("fs", RcloneRpcUtils.normalizeRemoteFs(remoteName))
            put("remote", cleanPath)
        }
        val res = RcloneNativeBridge.rpc(context, "operations/deletefile", payload.toString())
        return if (res.isSuccess) {
            RcloneDirectoryCache.invalidateDirectoryCache(remoteName, cleanPath.substringBeforeLast('/', ""), context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
        }
    }

    suspend fun purgeDir(context: Context, remoteName: String, remotePath: String): Result<Unit> {
        val cleanPath = RcloneRpcUtils.normalizeSubPath(remotePath)
        val payload = JSONObject().apply {
            put("fs", RcloneRpcUtils.normalizeRemoteFs(remoteName))
            put("remote", cleanPath)
        }
        val res = RcloneNativeBridge.rpc(context, "operations/purge", payload.toString())
        return if (res.isSuccess) {
            RcloneDirectoryCache.invalidateDirectoryCache(remoteName, context = context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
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
            put("srcRemote", RcloneRpcUtils.normalizeSubPath(srcRemote))
            put("dstFs", dstFs)
            put("dstRemote", RcloneRpcUtils.normalizeSubPath(dstRemote))
            if (async) put("_async", true)
            if (!group.isNullOrBlank()) put("_group", group)
        }
        val res = RcloneNativeBridge.rpc(context, "operations/copyfile", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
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
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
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
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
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
            put("fs", RcloneRpcUtils.normalizeRemoteFs(remoteName))
            put("addr", addr)
            put("vfsOpt", JSONObject().put("CacheMode", vfsCacheMode))
        }
        val res = RcloneNativeBridge.rpc(context, "serve/start", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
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
        else Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
    }

    suspend fun serveList(context: Context): Result<List<RcloneServeInstance>> {
        val res = RcloneNativeBridge.rpc(context, "serve/list", "{}")
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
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
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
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
        else Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
    }

    suspend fun getStats(context: Context, group: String? = null): Result<RcloneTransferStats> {
        val payload = JSONObject().apply {
            if (!group.isNullOrBlank()) put("group", group)
        }
        val res = RcloneNativeBridge.rpc(context, "core/stats", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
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
}

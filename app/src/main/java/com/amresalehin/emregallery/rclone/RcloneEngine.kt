package com.amresalehin.emregallery.rclone

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * High-level Kotlin API over the bundled in-process Rclone RC/RPC runtime.
 */
object RcloneEngine {

    private val REMOTE_NAME_REGEX = Regex("^[A-Za-z0-9_.-]+$")

    fun isAvailable(): Boolean = RcloneNativeBridge.isAvailable()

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
        val err = parsed?.optString("error")?.takeIf { it.isNotBlank() }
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

    suspend fun listRemotes(context: Context): Result<List<RcloneRemote>> {
        val listRes = RcloneNativeBridge.rpc(context, "config/listremotes", "{}")
        if (!listRes.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(listRes)))
        }
        val dumpRes = RcloneNativeBridge.rpc(context, "config/dump", "{}")
        val dumpJson = if (dumpRes.isSuccess) dumpRes.output else "{}"
        return Result.success(parseRemotes(listRes.output, dumpJson))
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
            put("opt", JSONObject().put("obscure", true))
        }
        val res = RcloneNativeBridge.rpc(context, "config/create", payload.toString())
        return if (res.isSuccess) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
    }

    suspend fun deleteRemote(context: Context, name: String): Result<Unit> {
        val payload = JSONObject().put("name", name.trim())
        val res = RcloneNativeBridge.rpc(context, "config/delete", payload.toString())
        return if (res.isSuccess) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
    }

    suspend fun listEntries(
        context: Context,
        remoteName: String,
        remotePath: String = ""
    ): Result<List<RcloneEntry>> {
        val payload = JSONObject().apply {
            put("fs", normalizeRemoteFs(remoteName))
            put("remote", normalizeSubPath(remotePath))
        }
        val res = RcloneNativeBridge.rpc(context, "operations/list", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(extractErrorMessage(res)))
        }
        return Result.success(parseEntries(res.output))
    }

    internal fun parseEntries(json: String): List<RcloneEntry> {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val arr = obj.optJSONArray("list") ?: return emptyList()
        val out = ArrayList<RcloneEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val name = item.optString("Name").ifBlank { item.optString("Path").substringAfterLast('/') }
            if (name.isBlank()) continue
            out.add(
                RcloneEntry(
                    path = item.optString("Path"),
                    name = name,
                    size = item.optLong("Size", -1L),
                    mimeType = item.optString("MimeType"),
                    modTime = item.optString("ModTime"),
                    isDir = item.optBoolean("IsDir", false)
                )
            )
        }
        return out.sortedWith(compareByDescending<RcloneEntry> { it.isDir }.thenBy { it.name.lowercase() })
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
        val payload = JSONObject().apply {
            put("fs", normalizeRemoteFs(remoteName))
            put("remote", normalizeSubPath(remotePath))
        }
        val res = RcloneNativeBridge.rpc(context, "operations/mkdir", payload.toString())
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(IllegalStateException(extractErrorMessage(res)))
    }

    suspend fun deleteFile(context: Context, remoteName: String, remotePath: String): Result<Unit> {
        val payload = JSONObject().apply {
            put("fs", normalizeRemoteFs(remoteName))
            put("remote", normalizeSubPath(remotePath))
        }
        val res = RcloneNativeBridge.rpc(context, "operations/deletefile", payload.toString())
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(IllegalStateException(extractErrorMessage(res)))
    }

    suspend fun purgeDir(context: Context, remoteName: String, remotePath: String): Result<Unit> {
        val payload = JSONObject().apply {
            put("fs", normalizeRemoteFs(remoteName))
            put("remote", normalizeSubPath(remotePath))
        }
        val res = RcloneNativeBridge.rpc(context, "operations/purge", payload.toString())
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(IllegalStateException(extractErrorMessage(res)))
    }

    suspend fun copyFile(
        context: Context,
        srcFs: String,
        srcRemote: String,
        dstFs: String,
        dstRemote: String,
        async: Boolean = false
    ): Result<Long?> {
        val payload = JSONObject().apply {
            put("srcFs", srcFs)
            put("srcRemote", normalizeSubPath(srcRemote))
            put("dstFs", dstFs)
            put("dstRemote", normalizeSubPath(dstRemote))
            if (async) put("_async", true)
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
        async: Boolean = true
    ): Result<Long?> = runSyncLike(context, "sync/sync", srcFs, dstFs, async)

    suspend fun copy(
        context: Context,
        srcFs: String,
        dstFs: String,
        async: Boolean = true
    ): Result<Long?> = runSyncLike(context, "sync/copy", srcFs, dstFs, async)

    suspend fun move(
        context: Context,
        srcFs: String,
        dstFs: String,
        async: Boolean = true
    ): Result<Long?> = runSyncLike(context, "sync/move", srcFs, dstFs, async)

    private suspend fun runSyncLike(
        context: Context,
        method: String,
        srcFs: String,
        dstFs: String,
        async: Boolean
    ): Result<Long?> {
        val payload = JSONObject().apply {
            put("srcFs", srcFs)
            put("dstFs", dstFs)
            if (async) put("_async", true)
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
        return RcloneJobStatus(
            jobId = obj.optLong("id", jobId),
            finished = obj.optBoolean("finished", false),
            success = obj.optBoolean("success", false),
            error = obj.optString("error").takeIf { it.isNotBlank() },
            durationSec = obj.optDouble("duration", 0.0)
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

    suspend fun writeConfigText(context: Context, content: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val file = RcloneNativeBridge.configFile(context)
            file.parentFile?.mkdirs()
            file.writeText(content, Charsets.UTF_8)
            file
        }
    }
}

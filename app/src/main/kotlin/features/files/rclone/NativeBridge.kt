package com.amresalehin.emregallery.files.rclone

import android.content.Context
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * In-process JNI bridge to bundled Rclone (`libemre_rclone.so` built from `librclone.so`).
 *
 * - Runs Rclone's Go RPC engine directly inside the app process via `System.loadLibrary("emre_rclone")`
 *   (compatible with `useLegacyPackaging = false`, 16 KB page sizes, and Android 10–16 W^X).
 * - Sets process env vars via `Os.setenv` BEFORE `dlopen("librclone.so")` so Go's runtime
 *   snapshots `HOME`, `XDG_CONFIG_HOME`, `XDG_CACHE_HOME`, and `TMPDIR` on startup, AND explicitly
 *   binds `rclone.conf` via `config/setpath` (because `librclone` does not parse CLI flags or
 *   `RCLONE_*` environment variables).
 * - Configures global performance defaults (`UseServerModTime`, 30-minute `FsCacheExpireDuration`)
 *   via `options/set` right after `RcloneInitialize()`.
 * - Uses binary-safe `nativeRpcBytes` returning raw UTF-8 bytes so 4-byte UTF-8 filenames (emojis,
 *   CJK Ext-B) never trigger ART's `NewStringUTF` Modified-UTF-8 abort, and large directory listings
 *   can be streamed directly into `JsonReader` without building giant DOM trees.
 * - Falls back gracefully (`isAvailable() == false`) in unit tests or local builds where
 *   `libemre_rclone.so` has not been compiled yet.
 */
object RcloneNativeBridge {

    fun interface RpcTransport {
        fun call(method: String, inputJson: String): RcloneRpcResult
    }

    data class RcloneRpcBytesResult(
        val status: Int,
        val outputBytes: ByteArray
    ) {
        val isSuccess: Boolean get() = status in 200..299
        fun outputString(): String =
            if (outputBytes.isEmpty()) "{}" else String(outputBytes, Charsets.UTF_8).ifBlank { "{}" }
    }

    private const val FS_CACHE_EXPIRE_DURATION_NS = 1_800_000_000_000L // 30 minutes
    private const val CONNECT_TIMEOUT_NS = 15_000_000_000L // 15 seconds

    @Volatile
    private var nativeLoadAttempted = false

    @Volatile
    private var nativeLoaded = false

    @Volatile
    private var runtimeInitialized = false

    @Volatile
    internal var testTransportOverride: RpcTransport? = null

    @Volatile
    internal var testAuthUrlProvider: (() -> String?)? = null

    @JvmStatic
    private external fun nativeSetEnv(key: String, value: String): Boolean

    @JvmStatic
    private external fun nativeInitialize()

    @JvmStatic
    private external fun nativeFinalize()

    @JvmStatic
    private external fun nativeConsumeAuthUrl(): String?

    @JvmStatic
    private external fun nativeRpcBytes(method: String, inputBytes: ByteArray): ByteArray?

    @JvmStatic
    private external fun nativeRpc(method: String, inputJson: String): Array<String>?

    private data class RcloneDirs(
        val homeDir: File,
        val confFile: File,
        val cacheDir: File,
        val tempDir: File
    )

    private fun prepareDirs(context: Context): RcloneDirs {
        val appContext = context.applicationContext ?: context
        val homeDir = File(appContext.filesDir, "rclone").apply { mkdirs() }
        val confFile = File(homeDir, "rclone.conf")
        if (!confFile.exists()) {
            runCatching { confFile.createNewFile() }
        }
        val cacheDir = File(appContext.cacheDir, "rclone/cache").apply { mkdirs() }
        val tempDir = File(appContext.cacheDir, "rclone/tmp").apply { mkdirs() }
        return RcloneDirs(
            homeDir = homeDir,
            confFile = confFile,
            cacheDir = cacheDir,
            tempDir = tempDir
        )
    }

    /**
     * Populates the process environment via Android's `Os.setenv` BEFORE `librclone.so`
     * is `dlopen`'d so Go's `runtime.goenvs()` snapshots valid writable Android paths.
     */
    private fun applyProcessEnvPreload(dirs: RcloneDirs) {
        val env = mapOf(
            "HOME" to dirs.homeDir.absolutePath,
            "XDG_CONFIG_HOME" to dirs.homeDir.absolutePath,
            "XDG_CACHE_HOME" to dirs.cacheDir.absolutePath,
            "TMPDIR" to dirs.tempDir.absolutePath,
            "RCLONE_CONFIG" to dirs.confFile.absolutePath,
            "RCLONE_CACHE_DIR" to dirs.cacheDir.absolutePath,
            "RCLONE_TEMP_DIR" to dirs.tempDir.absolutePath
        )
        env.forEach { (k, v) ->
            runCatching { Os.setenv(k, v, true) }
        }
    }

    @JvmOverloads
    fun isNativeLibraryLoaded(context: Context? = null): Boolean {
        if (testTransportOverride != null) return true
        if (!nativeLoadAttempted) {
            synchronized(this) {
                if (!nativeLoadAttempted) {
                    if (context != null) {
                        runCatching { applyProcessEnvPreload(prepareDirs(context)) }
                    }
                    nativeLoaded = runCatching {
                        System.loadLibrary("rclone")
                        System.loadLibrary("emre_rclone")
                        true
                    }.getOrDefault(false)
                    nativeLoadAttempted = true
                }
            }
        }
        return nativeLoaded
    }

    @JvmOverloads
    fun isAvailable(context: Context? = null): Boolean = isNativeLibraryLoaded(context)

    fun configFile(context: Context): File {
        val appContext = context.applicationContext ?: context
        val dir = File(appContext.filesDir, "rclone").apply { mkdirs() }
        return File(dir, "rclone.conf")
    }

    fun ensureInitialized(context: Context): Boolean {
        if (testTransportOverride != null) return true
        val dirs = prepareDirs(context)
        if (!isNativeLibraryLoaded(context)) return false
        if (runtimeInitialized) return true
        synchronized(this) {
            if (runtimeInitialized) return true
            applyProcessEnvPreload(dirs)
            nativeSetEnv("HOME", dirs.homeDir.absolutePath)
            nativeSetEnv("XDG_CONFIG_HOME", dirs.homeDir.absolutePath)
            nativeSetEnv("XDG_CACHE_HOME", dirs.cacheDir.absolutePath)
            nativeSetEnv("TMPDIR", dirs.tempDir.absolutePath)
            nativeSetEnv("RCLONE_CONFIG", dirs.confFile.absolutePath)
            nativeSetEnv("RCLONE_CACHE_DIR", dirs.cacheDir.absolutePath)
            nativeSetEnv("RCLONE_TEMP_DIR", dirs.tempDir.absolutePath)

            nativeInitialize()

            // librclone does not parse CLI flags or RCLONE_* environment variables.
            // Explicitly bind our persistent rclone.conf path immediately after init so
            // saved remotes are loaded on every fresh launch before the first RPC runs.
            val setPathPayload = JSONObject().put("path", dirs.confFile.absolutePath).toString()
            runCatching { nativeRpcBytes("config/setpath", setPathPayload.toByteArray(Charsets.UTF_8)) }

            // Tune global rclone options for fast GUI-style cloud browsing:
            // - UseServerModTime avoids per-object HEAD requests on S3/B2/HTTP/Swift listings
            // - 30-minute FsCacheExpireDuration keeps backend Fs/dircache/OAuth/HTTP2 pools warm
            // - Checkers=16 doubles concurrent directory/stat workers
            // - UseMmap returns large listing buffers to Android OS immediately
            // - ConnectTimeout=15s & LowLevelRetries=3 fail fast on dead/flaky endpoints
            val perfOptions = linkedMapOf<String, Any>(
                "UseServerModTime" to true,
                "FsCacheExpireDuration" to FS_CACHE_EXPIRE_DURATION_NS,
                "Checkers" to 16,
                "UseMmap" to true,
                "ConnectTimeout" to CONNECT_TIMEOUT_NS,
                "LowLevelRetries" to 3
            )
            val batchedMain = JSONObject().apply {
                perfOptions.forEach { (k, v) -> put(k, v) }
            }
            val batchedRes = runCatching {
                nativeRpcBytes("options/set", JSONObject().put("main", batchedMain).toString().toByteArray(Charsets.UTF_8))
            }.getOrNull()
            val batchedOk = batchedRes != null && batchedRes.size >= 4 && (
                (((batchedRes[0].toInt() and 0xFF) shl 24) or
                    ((batchedRes[1].toInt() and 0xFF) shl 16) or
                    ((batchedRes[2].toInt() and 0xFF) shl 8) or
                    (batchedRes[3].toInt() and 0xFF)) in 200..299
            )
            if (!batchedOk) {
                perfOptions.forEach { (k, v) ->
                    runCatching {
                        val single = JSONObject().put("main", JSONObject().put(k, v)).toString()
                        nativeRpcBytes("options/set", single.toByteArray(Charsets.UTF_8))
                    }
                }
            }

            runtimeInitialized = true
            return true
        }
    }

    fun consumeCapturedAuthUrl(): String? {
        testAuthUrlProvider?.let { return it.invoke() }
        if (!nativeLoaded) return null
        return runCatching { nativeConsumeAuthUrl() }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    suspend fun rpcBytes(
        context: Context,
        method: String,
        inputJson: String = "{}"
    ): RcloneRpcBytesResult = withContext(Dispatchers.IO) {
        val override = testTransportOverride
        if (override != null) {
            val res = override.call(method, inputJson)
            return@withContext RcloneRpcBytesResult(
                status = res.status,
                outputBytes = res.output.toByteArray(Charsets.UTF_8)
            )
        }
        if (!ensureInitialized(context)) {
            return@withContext RcloneRpcBytesResult(
                status = 503,
                outputBytes = """{"error":"libemre_rclone.so is not loaded in this build"}""".toByteArray(Charsets.UTF_8)
            )
        }
        val packed = runCatching { nativeRpcBytes(method, inputJson.toByteArray(Charsets.UTF_8)) }.getOrNull()
        if (packed == null || packed.size < 4) {
            return@withContext RcloneRpcBytesResult(
                status = 500,
                outputBytes = """{"error":"nativeRpcBytes returned an empty response"}""".toByteArray(Charsets.UTF_8)
            )
        }
        val status = ((packed[0].toInt() and 0xFF) shl 24) or
            ((packed[1].toInt() and 0xFF) shl 16) or
            ((packed[2].toInt() and 0xFF) shl 8) or
            (packed[3].toInt() and 0xFF)
        val payload = packed.copyOfRange(4, packed.size)
        RcloneRpcBytesResult(status = status, outputBytes = payload)
    }

    suspend fun rpc(
        context: Context,
        method: String,
        inputJson: String = "{}"
    ): RcloneRpcResult {
        val bytesRes = rpcBytes(context, method, inputJson)
        return RcloneRpcResult(
            status = bytesRes.status,
            output = bytesRes.outputString()
        )
    }

    fun shutdown() {
        if (testTransportOverride != null) return
        if (!runtimeInitialized) return
        synchronized(this) {
            if (runtimeInitialized && nativeLoaded) {
                runCatching { nativeFinalize() }
                runtimeInitialized = false
            }
        }
    }
}

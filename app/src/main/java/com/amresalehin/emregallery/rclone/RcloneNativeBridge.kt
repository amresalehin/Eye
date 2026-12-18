package com.amresalehin.emregallery.rclone

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * In-process JNI bridge to bundled Rclone (`libemre_rclone.so` built from `librclone.a`).
 *
 * - Runs Rclone's Go RPC engine directly inside the app process via `System.loadLibrary("emre_rclone")`
 *   (compatible with `useLegacyPackaging = false`, 16 KB page sizes, and Android 10–16 W^X).
 * - Stores `rclone.conf` under `filesDir/rclone/rclone.conf` and temp/cache under `cacheDir/rclone/`.
 * - Captures local OAuth browser URLs (`http://127.0.0.1:53682/auth?state=...`) emitted by rclone.
 * - Falls back gracefully (`isAvailable() == false`) in unit tests or local builds where
 *   `libemre_rclone.so` has not been compiled yet.
 */
object RcloneNativeBridge {

    fun interface RpcTransport {
        fun call(method: String, inputJson: String): RcloneRpcResult
    }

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
    private external fun nativeRpc(method: String, inputJson: String): Array<String>?

    fun isNativeLibraryLoaded(): Boolean {
        if (testTransportOverride != null) return true
        if (!nativeLoadAttempted) {
            synchronized(this) {
                if (!nativeLoadAttempted) {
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

    fun isAvailable(): Boolean = isNativeLibraryLoaded()

    fun configFile(context: Context): File {
        val dir = File(context.filesDir, "rclone").apply { mkdirs() }
        return File(dir, "rclone.conf")
    }

    fun ensureInitialized(context: Context): Boolean {
        if (testTransportOverride != null) return true
        if (!isNativeLibraryLoaded()) return false
        if (runtimeInitialized) return true
        synchronized(this) {
            if (runtimeInitialized) return true
            val homeDir = File(context.filesDir, "rclone").apply { mkdirs() }
            val confFile = File(homeDir, "rclone.conf")
            if (!confFile.exists()) {
                runCatching { confFile.createNewFile() }
            }
            val cacheDir = File(context.cacheDir, "rclone/cache").apply { mkdirs() }
            val tempDir = File(context.cacheDir, "rclone/tmp").apply { mkdirs() }

            nativeSetEnv("HOME", homeDir.absolutePath)
            nativeSetEnv("XDG_CONFIG_HOME", homeDir.absolutePath)
            nativeSetEnv("XDG_CACHE_HOME", cacheDir.absolutePath)
            nativeSetEnv("TMPDIR", tempDir.absolutePath)
            nativeSetEnv("RCLONE_CONFIG", confFile.absolutePath)
            nativeSetEnv("RCLONE_CACHE_DIR", cacheDir.absolutePath)
            nativeSetEnv("RCLONE_TEMP_DIR", tempDir.absolutePath)

            nativeInitialize()
            runtimeInitialized = true
            return true
        }
    }

    fun consumeCapturedAuthUrl(): String? {
        testAuthUrlProvider?.let { return it.invoke() }
        if (!isNativeLibraryLoaded()) return null
        return runCatching { nativeConsumeAuthUrl() }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    suspend fun rpc(
        context: Context,
        method: String,
        inputJson: String = "{}"
    ): RcloneRpcResult = withContext(Dispatchers.IO) {
        val override = testTransportOverride
        if (override != null) {
            return@withContext override.call(method, inputJson)
        }
        if (!ensureInitialized(context)) {
            return@withContext RcloneRpcResult(
                status = 503,
                output = """{"error":"libemre_rclone.so is not loaded in this build"}"""
            )
        }
        val raw = runCatching { nativeRpc(method, inputJson) }.getOrNull()
        if (raw == null || raw.size < 2) {
            return@withContext RcloneRpcResult(
                status = 500,
                output = """{"error":"nativeRpc returned an empty response"}"""
            )
        }
        val status = raw[0].toIntOrNull() ?: 500
        val output = raw[1].ifBlank { "{}" }
        RcloneRpcResult(status = status, output = output)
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

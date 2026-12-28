package com.amresalehin.emregallery.files.rclone

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONObject
import java.security.MessageDigest

internal fun JSONObject.optCleanString(key: String): String =
    if (isNull(key)) "" else optString(key, "")

/**
 * Shared Rclone RPC helpers: remote name/path normalization, error extraction,
 * streaming JsonReader utilities, SHA-256 hashing, version info, and raw RPC dispatch.
 */
internal object RcloneRpcUtils {

    private val REMOTE_NAME_REGEX = Regex("^[A-Za-z0-9_.-]+$")

    /**
     * Config keys that Rclone stores in obscured form; leaving them blank during edit
     * preserves the existing obscured secret instead of double-obscuring or wiping it.
     */
    internal val OBSCURED_PASSWORD_KEYS: Set<String> = setOf("pass", "password", "password2")

    internal fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(Character.forDigit((b.toInt() shr 4) and 0xF, 16))
            sb.append(Character.forDigit(b.toInt() and 0xF, 16))
        }
        return sb.toString()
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

    internal fun nextSafeString(reader: JsonReader): String =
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

    internal fun nextSafeLong(reader: JsonReader, defaultValue: Long): Long =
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

    internal fun nextSafeBoolean(reader: JsonReader, defaultValue: Boolean): Boolean =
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

    suspend fun runRawRpc(
        context: Context,
        method: String,
        jsonInput: String
    ): RcloneRpcResult = RcloneNativeBridge.rpc(
        context = context,
        method = method.trim(),
        inputJson = jsonInput.trim().ifEmpty { "{}" }
    )
}

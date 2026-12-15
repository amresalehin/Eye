package com.amresalehin.emregallery.network

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class WebDavConfig(
    val baseUrl: String = "",
    val username: String = "",
    val password: String = "",
    val remoteBackupFilename: String = "eye-intelligence-backup.ebak"
)

/**
 * Lightweight OkHttp-based WebDAV client for pushing and pulling encrypted
 * IntelligenceBackupManager archives to a self-hosted NAS, Nextcloud, or local WebDAV server.
 */
object WebDavSyncClient {
    private const val PREFS_NAME = "eye_webdav_sync_prefs"
    private const val KEY_URL = "base_url"
    private const val KEY_USER = "username"
    private const val KEY_PASS = "password"
    private const val KEY_FILE = "remote_filename"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    fun loadConfig(context: Context): WebDavConfig {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WebDavConfig(
            baseUrl = p.getString(KEY_URL, "") ?: "",
            username = p.getString(KEY_USER, "") ?: "",
            password = p.getString(KEY_PASS, "") ?: "",
            remoteBackupFilename = p.getString(KEY_FILE, "eye-intelligence-backup.ebak") ?: "eye-intelligence-backup.ebak"
        )
    }

    fun saveConfig(context: Context, config: WebDavConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_URL, config.baseUrl.trim())
            .putString(KEY_USER, config.username.trim())
            .putString(KEY_PASS, config.password)
            .putString(KEY_FILE, config.remoteBackupFilename.trim().ifBlank { "eye-intelligence-backup.ebak" })
            .apply()
    }

    suspend fun testConnection(config: WebDavConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val url = config.baseUrl.trim().trimEnd('/') + "/"
            require(url.startsWith("http://") || url.startsWith("https://")) { "Enter a valid http:// or https:// WebDAV URL." }
            val req = Request.Builder()
                .url(url)
                .method("OPTIONS", null)
                .applyAuth(config)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 405) {
                    error("WebDAV server returned HTTP ${resp.code}")
                }
                val davHeader = resp.header("DAV").orEmpty()
                if (davHeader.isNotBlank()) "Connected (DAV $davHeader)" else "Connected (HTTP ${resp.code})"
            }
        }
    }

    suspend fun uploadFile(config: WebDavConfig, localFile: File): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(localFile.isFile) { "Local file does not exist." }
            val targetUrl = config.baseUrl.trim().trimEnd('/') + "/" + config.remoteBackupFilename.trim()
            val body = localFile.asRequestBody("application/octet-stream".toMediaType())
            val req = Request.Builder()
                .url(targetUrl)
                .put(body)
                .applyAuth(config)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Upload failed: HTTP ${resp.code}")
                "Uploaded ${localFile.length() / 1024} KB to $targetUrl"
            }
        }
    }

    suspend fun downloadFile(config: WebDavConfig, destFile: File): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val targetUrl = config.baseUrl.trim().trimEnd('/') + "/" + config.remoteBackupFilename.trim()
            val req = Request.Builder()
                .url(targetUrl)
                .get()
                .applyAuth(config)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Download failed: HTTP ${resp.code}")
                val body = resp.body ?: error("Empty response body")
                destFile.parentFile?.mkdirs()
                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { out -> input.copyTo(out) }
                }
                destFile
            }
        }
    }

    private fun Request.Builder.applyAuth(config: WebDavConfig): Request.Builder {
        if (config.username.isNotBlank() || config.password.isNotBlank()) {
            header("Authorization", Credentials.basic(config.username, config.password))
        }
        return this
    }
}

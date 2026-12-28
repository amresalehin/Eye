package com.amresalehin.emregallery.files.rclone

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

/**
 * OAuth client credential storage, loopback callback verification, token inspection,
 * and asynchronous browser OAuth orchestration.
 */
internal object RcloneOAuthManager {

    private const val PREFS_OAUTH_CLIENTS = "rclone_oauth_clients"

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
        else Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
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
        val configText = RcloneConfigBackupStore.readConfigText(context)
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
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(startRes)))
        }
        val jobId = runCatching { JSONObject(startRes.output).optLong("jobid", -1L) }.getOrDefault(-1L)
        if (jobId <= 0L) {
            RcloneConfigBackupStore.reloadConfig(context)
            return Result.success(RcloneRemoteConfigManager.parseConfigStep(startRes.output))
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
                val statusRes = RcloneOperationsClient.getJobStatus(context, jobId)
                val status = statusRes.getOrNull()
                if (status != null && status.finished) {
                    return if (status.success) {
                        RcloneConfigBackupStore.reloadConfig(context)
                        Result.success(RcloneRemoteConfigManager.parseConfigStep(status.outputJson ?: "{}"))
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
                            RcloneConfigBackupStore.reloadConfig(context)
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
                            val finalCheck = RcloneOperationsClient.getJobStatus(context, jobId).getOrNull()
                            if (finalCheck != null && finalCheck.finished) {
                                return if (finalCheck.success) {
                                    RcloneConfigBackupStore.reloadConfig(context)
                                    Result.success(RcloneRemoteConfigManager.parseConfigStep(finalCheck.outputJson ?: "{}"))
                                } else {
                                    Result.failure(IllegalStateException(finalCheck.error ?: "OAuth authorization failed"))
                                }
                            }
                            RcloneConfigBackupStore.reloadConfig(context)
                            return Result.success(RcloneConfigStep(state = ""))
                        }
                    }
                }
                delay(pollIntervalMs)
            }
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                runCatching { stopOAuthServer(context) }
                runCatching { RcloneOperationsClient.stopJob(context, jobId) }
            }
            throw ce
        }
        runCatching { stopOAuthServer(context) }
        runCatching { RcloneOperationsClient.stopJob(context, jobId) }
        return Result.failure(IllegalStateException("Timed out waiting for OAuth sign-in"))
    }
}

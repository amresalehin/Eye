package com.amresalehin.emregallery.core.network

import android.content.Context
import android.os.Environment
import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import com.amresalehin.emregallery.core.storage.*

/**
 * Shared session HTTP client, cookie synchronization bridge,
 * and deterministic download storage helpers.
 * All HTML scraping and media downloads are routed exclusively through the Python engines
 * (yt-dlp and gallery-dl) in [GalleryDlEngine].
 */
object OkHttpDownloader {

    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    /**
     * Shared bidirectional CookieJar bridging Android WebView CookieManager and in-memory cache.
     */
    class SharedSessionCookieJar : CookieJar {
        private val cookieLock = Any()
        private val inMemoryCookies = ConcurrentHashMap<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val urlString = url.toString()

            synchronized(cookieLock) {
                for (newCookie in cookies) {
                    val domainKey = newCookie.domain.lowercase(java.util.Locale.ROOT)
                    val currentList = inMemoryCookies.getOrPut(domainKey) { mutableListOf() }
                    currentList.removeAll {
                        it.name == newCookie.name &&
                            it.domain.equals(newCookie.domain, ignoreCase = true) &&
                            it.path == newCookie.path
                    }
                    currentList.add(newCookie)
                }
            }

            // Sync into Android WebView CookieManager outside cookieLock to avoid monitor contention
            try {
                val cookieManager = CookieManager.getInstance()
                for (cookie in cookies) {
                    cookieManager.setCookie(urlString, cookie.toString())
                }
            } catch (_: Throwable) {
                // Ignore in non-Android or JVM unit test environments
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val host = url.host.lowercase(java.util.Locale.ROOT)
            val urlString = url.toString()
            val now = System.currentTimeMillis()

            val result = synchronized(cookieLock) {
                val mem = mutableListOf<Cookie>()
                val candidateDomains = buildList {
                    var current = host
                    while (current.isNotEmpty()) {
                        add(current)
                        val dot = current.indexOf('.')
                        if (dot < 0 || dot == current.lastIndex) break
                        current = current.substring(dot + 1)
                    }
                }
                for (domainKey in candidateDomains) {
                    inMemoryCookies[domainKey]?.let { list ->
                        list.removeAll { it.expiresAt <= now }
                        for (cookie in list) {
                            if (cookie.matches(url) && mem.none { it.name == cookie.name && it.path == cookie.path }) {
                                mem.add(cookie)
                            }
                        }
                    }
                }
                mem
            }

            // Load from Android WebView CookieManager outside cookieLock to avoid monitor contention
            try {
                val cookieManager = CookieManager.getInstance()
                val rawCookieStr = cookieManager.getCookie(urlString)
                if (!rawCookieStr.isNullOrBlank()) {
                    val parsed = rawCookieStr.split(";").mapNotNull { part ->
                        val trimmed = part.trim()
                        if (trimmed.isNotEmpty()) {
                            Cookie.parse(url, trimmed)
                        } else null
                    }
                    for (c in parsed) {
                        if (result.none { it.name == c.name }) {
                            result.add(c)
                        }
                    }
                }
            } catch (_: Throwable) {
                // Ignore in unit test environments
            }

            return result
        }

        fun getCookieString(url: String): String {
            val httpUrl = url.toHttpUrlOrNull() ?: return ""
            return loadForRequest(httpUrl).joinToString("; ") { "${it.name}=${it.value}" }
        }

        fun setManualCookie(url: String, cookieName: String, cookieValue: String) {
            val httpUrl = url.toHttpUrlOrNull() ?: return
            val cookie = Cookie.Builder()
                .domain(httpUrl.host)
                .path("/")
                .name(cookieName)
                .value(cookieValue)
                .build()
            saveFromResponse(httpUrl, listOf(cookie))
        }

        fun clearSession() {
            synchronized(cookieLock) {
                inMemoryCookies.clear()
            }
            try {
                val cm = CookieManager.getInstance()
                cm.removeAllCookies(null)
                cm.flush()
            } catch (_: Throwable) {}
        }
    }

    val sharedCookieJar = SharedSessionCookieJar()

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(sharedCookieJar)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val requestBuilder = original.newBuilder()

                if (original.header("User-Agent").isNullOrBlank()) {
                    requestBuilder.header("User-Agent", DEFAULT_USER_AGENT)
                }
                if (original.header("Accept").isNullOrBlank()) {
                    requestBuilder.header(
                        "Accept",
                        "text/html,application/xhtml+xml,application/xml;q=0.9,image/*;q=0.8,video/*;q=0.8,audio/*;q=0.8,*/*;q=0.7"
                    )
                }
                chain.proceed(requestBuilder.build())
            }
            .build()
    }

    /**
     * Parses the HTTP 'Retry-After' header (RFC 7231/9110) as seconds or HTTP-date.
     */
    fun parseRetryAfterHeader(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val trimmed = header.trim()
        val seconds = trimmed.toLongOrNull()
        if (seconds != null) {
            return seconds.coerceIn(1L, 300L)
        }
        return try {
            val format = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
            val date = format.parse(trimmed)
            if (date != null) {
                val diffSec = (date.time - System.currentTimeMillis()) / 1000L
                if (diffSec > 0) diffSec.coerceIn(1L, 300L) else null
            } else null
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("OkHttpDownloader", "Suppressed exception: ${e.message}", e) }
            null
        }
    }

    /**
     * Generates a deterministic file identifier from URL and file name to persist partial downloads across retries.
     */
    fun generateDeterministicId(mediaUrl: String, fileName: String): String {
        val hash = runCatching {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            val bytes = md.digest(mediaUrl.toByteArray(Charsets.UTF_8))
            bytes.take(8).joinToString("") { "%02x".format(it) }
        }.getOrDefault(Integer.toHexString(mediaUrl.hashCode()))
        val base = fileName.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32)
        val ext = fileName.substringAfterLast('.', "")
            .replace(Regex("[^a-zA-Z0-9_-]"), "")
            .take(12)
        return if (ext.isNotEmpty()) "${base}_$hash.$ext" else "${base}_$hash"
    }

    /**
     * Resolves and ensures existence of the target storage directory (public Downloads or app external storage).
     */
    fun getTargetStorageDir(context: Context, subfolder: String? = null): File {
        val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val emreGalleryDir = File(publicDownloads, "Emre")
        if (!emreGalleryDir.exists()) {
            emreGalleryDir.mkdirs()
        }
        val baseDir = if (emreGalleryDir.exists() && emreGalleryDir.canWrite()) {
            emreGalleryDir
        } else {
            val appExternal = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            val fallbackFolder = File(appExternal ?: context.filesDir, "Emre")
            if (!fallbackFolder.exists()) fallbackFolder.mkdirs()
            fallbackFolder
        }
        val cleanSub = subfolder?.trim()?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
        return if (cleanSub != null) {
            val subDir = File(baseDir, cleanSub)
            val baseCanonical = runCatching { baseDir.canonicalPath }.getOrNull()
            val subCanonical = runCatching { subDir.canonicalPath }.getOrNull()
            val withinBase = baseCanonical != null && subCanonical != null &&
                subCanonical.startsWith(baseCanonical + File.separator)
            if (!withinBase) {
                baseDir
            } else {
                if (!subDir.exists()) subDir.mkdirs()
                if (subDir.exists() && subDir.canWrite()) subDir else baseDir
            }
        } else {
            baseDir
        }
    }
}

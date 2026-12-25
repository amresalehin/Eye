package com.amresalehin.emregallery.core.storage

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp client factory for on-device model downloads (PP-OCRv5, Tesseract, Deep Read VLMs).
 *
 * When the device's system DNS fails to resolve a host (e.g. `UnknownHostException` /
 * "No address associated with hostname" on `huggingface.co` or `raw.githubusercontent.com` due
 * to ISP DNS blocking or stale Android DNS cache), it transparently falls back to
 * DNS-over-HTTPS via direct bootstrap IPs (`1.1.1.1`, `8.8.8.8`) and public DoH endpoints.
 */
object ModelDownloadHttpClient {

    private const val CACHE_TTL_MS = 10 * 60 * 1000L

    private data class CachedResolution(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long
    )

    private val dnsCache = ConcurrentHashMap<String, CachedResolution>()

    private val dohBootstrapClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    private val fallbackDohDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            try {
                val system = Dns.SYSTEM.lookup(hostname)
                if (system.isNotEmpty()) return system
            } catch (_: UnknownHostException) {
                // Fall through to DoH lookup.
            }

            val now = System.currentTimeMillis()
            val cached = dnsCache[hostname]
            if (cached != null && now < cached.expiresAtMs && cached.addresses.isNotEmpty()) {
                return cached.addresses
            }

            val resolved = resolveViaDoh(hostname)
            if (resolved.isNotEmpty()) {
                dnsCache[hostname] = CachedResolution(resolved, now + CACHE_TTL_MS)
                return resolved
            }

            throw UnknownHostException("Unable to resolve host \"$hostname\" via system DNS or DoH.")
        }
    }

    private fun resolveViaDoh(hostname: String): List<InetAddress> {
        val encoded = URLEncoder.encode(hostname, Charsets.UTF_8.name())
        val endpoints = listOf(
            "https://1.1.1.1/dns-query?name=$encoded&type=A",
            "https://8.8.8.8/resolve?name=$encoded&type=A",
            "https://cloudflare-dns.com/dns-query?name=$encoded&type=A",
            "https://dns.google/resolve?name=$encoded&type=A"
        )
        for (endpoint in endpoints) {
            val addresses = runCatching { queryDohJson(endpoint) }.getOrNull()
            if (!addresses.isNullOrEmpty()) return addresses
        }
        return emptyList()
    }

    private fun queryDohJson(url: String): List<InetAddress> {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/dns-json")
            .get()
            .build()
        dohBootstrapClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) return emptyList()
            val answers = JSONObject(body).optJSONArray("Answer") ?: return emptyList()
            val out = ArrayList<InetAddress>(answers.length())
            for (i in 0 until answers.length()) {
                val item = answers.optJSONObject(i) ?: continue
                val type = item.optInt("type", -1)
                if (type != 1 && type != 28) continue
                val data = item.optString("data").trim()
                if (data.isEmpty()) continue
                runCatching { InetAddress.getByName(data) }.getOrNull()?.let { out.add(it) }
            }
            return out
        }
    }

    private val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(fallbackDohDns)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun createClient(
        connectTimeoutSec: Long = 20L,
        readTimeoutSec: Long = 120L,
        writeTimeoutSec: Long = 30L
    ): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
        .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
        .writeTimeout(writeTimeoutSec, TimeUnit.SECONDS)
        .build()

    /**
     * Returns `[primaryUrl]` followed by mirror fallback URLs for known model hosts so downloads
     * succeed even when a specific domain is DNS-blocked or unreachable on the user's network.
     */
    fun expandWithMirrorFallbacks(primaryUrl: String): List<String> {
        val out = ArrayList<String>(2)
        out.add(primaryUrl)
        when {
            primaryUrl.startsWith("https://huggingface.co/") -> {
                out.add(primaryUrl.replaceFirst("https://huggingface.co/", "https://hf-mirror.com/"))
            }
            primaryUrl.startsWith("https://raw.githubusercontent.com/") -> {
                val rest = primaryUrl.removePrefix("https://raw.githubusercontent.com/")
                val parts = rest.split('/', limit = 4)
                if (parts.size == 4) {
                    val (owner, repo, branch, path) = parts
                    out.add("https://cdn.jsdelivr.net/gh/$owner/$repo@$branch/$path")
                }
            }
        }
        return out
    }
}

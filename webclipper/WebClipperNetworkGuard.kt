package com.amresalehin.emregallery.pkm.webclipper

import com.amresalehin.emregallery.core.storage.OkHttpDownloader
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.max
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager

internal object WebClipperNetworkGuard : WebClipperNetworkContract {

    internal const val MAX_FETCH_BYTES = 25 * 1024 * 1024

    private val TRACKING_QUERY_PARAMS = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid",
        "si", "igsh", "igshid", "ref", "ref_src", "ref_url",
        "spm", "feature", "yclid", "_hsenc", "_hsmi", "mkt_tok"
    )

    private val VIDEO_DOMAINS = setOf(
        "youtube.com", "youtu.be", "m.youtube.com", "vimeo.com",
        "tiktok.com", "vm.tiktok.com", "twitch.tv", "dailymotion.com"
    )

    private val safePublicDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val cleanHost = hostname.trim().lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]")
            if (cleanHost.isBlank() || cleanHost == "localhost" || cleanHost.endsWith(".localhost") ||
                cleanHost.endsWith(".local") || cleanHost.endsWith(".internal")
            ) {
                throw UnknownHostException("Blocked non-public host: $hostname")
            }
            val resolved = Dns.SYSTEM.lookup(hostname)
            if (resolved.isEmpty() || resolved.any { !isPublicInetAddress(it) }) {
                throw UnknownHostException("Blocked non-public IP for host: $hostname")
            }
            return resolved
        }
    }

    private val readOnlyBrowserCookieJar = object : CookieJar {
        override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) {
            // Read-only: background clipping must never mutate the in-app browser's CookieManager.
        }

        override fun loadForRequest(url: okhttp3.HttpUrl): List<okhttp3.Cookie> =
            OkHttpDownloader.sharedCookieJar.loadForRequest(url)
    }

    internal val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .dns(safePublicDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    private val browserCookieHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(readOnlyBrowserCookieJar)
            .dns(safePublicDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    override fun activeHttpClient(useBrowserCookies: Boolean): OkHttpClient =
        if (useBrowserCookies) browserCookieHttpClient else httpClient

    override fun checkPublicHttpUrl(rawUrl: String): WebClipperEngine.UrlSafetyCheck {
        if (!isSafePublicHttpUrlSyntax(rawUrl)) return WebClipperEngine.UrlSafetyCheck.BLOCKED_UNSAFE
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return WebClipperEngine.UrlSafetyCheck.BLOCKED_UNSAFE
        val host = uri.host?.trim()?.lowercase(Locale.ROOT)?.removePrefix("[")?.removeSuffix("]")
            ?: return WebClipperEngine.UrlSafetyCheck.BLOCKED_UNSAFE
        parseLiteralIpBytes(host)?.let { bytes ->
            return if (isPublicIpBytes(bytes)) WebClipperEngine.UrlSafetyCheck.SAFE else WebClipperEngine.UrlSafetyCheck.BLOCKED_UNSAFE
        }
        val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull()
            ?: return WebClipperEngine.UrlSafetyCheck.DNS_ERROR
        if (addresses.isEmpty()) return WebClipperEngine.UrlSafetyCheck.DNS_ERROR
        return if (addresses.all(::isPublicInetAddress)) WebClipperEngine.UrlSafetyCheck.SAFE else WebClipperEngine.UrlSafetyCheck.BLOCKED_UNSAFE
    }

    /**
     * Fast synchronous URL syntax & literal-host check (safe to call on the main thread, e.g. from
     * `WebViewClient.shouldOverrideUrlLoading`). Does not perform DNS lookups.
     */
    override fun isSafePublicHttpUrlSyntax(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.trim()?.lowercase(Locale.ROOT)?.removePrefix("[")?.removeSuffix("]") ?: return false
        if (host.isBlank() || host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".local") || host.endsWith(".internal")
        ) {
            return false
        }
        // If host is a literal IPv4 or IPv6 address, validate its numeric bytes immediately without DNS.
        parseLiteralIpBytes(host)?.let { bytes ->
            return isPublicIpBytes(bytes)
        }
        return true
    }

    override fun isSafePublicHttpUrl(rawUrl: String): Boolean {
        if (!isSafePublicHttpUrlSyntax(rawUrl)) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val host = uri.host?.trim()?.lowercase(Locale.ROOT)?.removePrefix("[")?.removeSuffix("]") ?: return false
        parseLiteralIpBytes(host)?.let { bytes ->
            return isPublicIpBytes(bytes)
        }
        val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
        if (addresses.isEmpty()) return false
        return addresses.all(::isPublicInetAddress)
    }

    override fun isPublicInetAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return false
        }
        return isPublicIpBytes(addr.address)
    }

    private fun isPublicIpBytes(b: ByteArray): Boolean {
        return when (b.size) {
            4 -> !isNonPublicIpv4Bytes(b[0].toInt() and 0xFF, b[1].toInt() and 0xFF, b[2].toInt() and 0xFF)
            16 -> isPublicIpv6Bytes(b)
            else -> false
        }
    }

    private fun isNonPublicIpv4Bytes(o0: Int, o1: Int, o2: Int): Boolean {
        if (o0 == 0 || o0 == 10 || o0 == 127) return true
        if (o0 == 100 && o1 in 64..127) return true // CGNAT 100.64.0.0/10
        if (o0 == 169 && o1 == 254) return true // Link-local / cloud metadata
        if (o0 == 172 && o1 in 16..31) return true // RFC1918
        if (o0 == 192 && o1 == 168) return true // RFC1918
        if (o0 == 192 && o1 == 0 && (o2 == 0 || o2 == 2)) return true // IETF / TEST-NET-1
        if (o0 == 198 && (o1 == 18 || o1 == 19)) return true // Benchmark
        if (o0 == 198 && o1 == 51 && o2 == 100) return true // TEST-NET-2
        if (o0 == 203 && o1 == 0 && o2 == 113) return true // TEST-NET-3
        if (o0 >= 224) return true // Multicast (224/4) & reserved/broadcast (240/4)
        return false
    }

    private fun isPublicIpv6Bytes(b: ByteArray): Boolean {
        // :: (unspecified) and ::1 (loopback)
        val first15Zero = (0 until 15).all { b[it] == 0.toByte() }
        if (first15Zero && (b[15] == 0.toByte() || b[15] == 1.toByte())) return false

        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF

        // Unique Local Addresses fc00::/7 (fc00:: - fdff::)
        if ((b0 and 0xFE) == 0xFC) return false
        // Link-local fe80::/10
        if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return false
        // Deprecated site-local fec0::/10
        if (b0 == 0xFE && (b1 and 0xC0) == 0xC0) return false
        // Multicast ff00::/8
        if (b0 == 0xFF) return false
        // Discard prefix 100::/64
        if (b0 == 0x01 && b1 == 0x00 && (2 until 8).all { b[it] == 0.toByte() }) return false

        // IPv4-mapped IPv6 ::ffff:0:0/96
        val isIpv4Mapped = (0 until 10).all { b[it] == 0.toByte() } &&
            (b[10].toInt() and 0xFF) == 0xFF &&
            (b[11].toInt() and 0xFF) == 0xFF
        if (isIpv4Mapped) {
            return !isNonPublicIpv4Bytes(b[12].toInt() and 0xFF, b[13].toInt() and 0xFF, b[14].toInt() and 0xFF)
        }

        // IPv4-compatible IPv6 ::a.b.c.d (::/96)
        val isIpv4Compat = (0 until 12).all { b[it] == 0.toByte() }
        if (isIpv4Compat) {
            return !isNonPublicIpv4Bytes(b[12].toInt() and 0xFF, b[13].toInt() and 0xFF, b[14].toInt() and 0xFF)
        }

        // NAT64 well-known prefix 64:ff9b::/96
        val isNat64 = b0 == 0x00 && b1 == 0x64 &&
            (b[2].toInt() and 0xFF) == 0xFF && (b[3].toInt() and 0xFF) == 0x9B &&
            (4 until 12).all { b[it] == 0.toByte() }
        if (isNat64) {
            return !isNonPublicIpv4Bytes(b[12].toInt() and 0xFF, b[13].toInt() and 0xFF, b[14].toInt() and 0xFF)
        }

        return true
    }

    private fun parseLiteralIpBytes(host: String): ByteArray? {
        val clean = host.substringBefore('%') // strip IPv6 zone ID if present
        // Dotted IPv4 literal
        val ipv4Parts = clean.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { part -> part.isNotEmpty() && part.all(Char::isDigit) }) {
            val nums = ipv4Parts.map { it.toIntOrNull() ?: return null }
            if (nums.any { it !in 0..255 }) return null
            return byteArrayOf(nums[0].toByte(), nums[1].toByte(), nums[2].toByte(), nums[3].toByte())
        }
        // IPv6 literal (contains ':')
        if (clean.contains(':')) {
            return runCatching { InetAddress.getByName(clean).address }.getOrNull()
        }
        return null
    }

    override fun executeSafeRequest(
        initialRequest: Request,
        maxRedirects: Int,
        client: OkHttpClient): okhttp3.Response? {
        var currentReq = initialRequest
        repeat(maxRedirects + 1) {
            if (!isSafePublicHttpUrl(currentReq.url.toString())) return null
            val resp = runCatching { client.newCall(currentReq).execute() }.getOrNull() ?: return null
            val code = resp.code
            if (code in 300..308 && code != 304) {
                val location = resp.header("Location")?.trim()
                resp.close()
                if (location.isNullOrBlank()) return null
                val nextUrl = currentReq.url.resolve(location) ?: return null
                if (!isSafePublicHttpUrl(nextUrl.toString())) return null
                currentReq = currentReq.newBuilder().url(nextUrl).build()
            } else {
                return resp
            }
        }
        return null
    }

    override fun canonicalizeUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val uri = URI(trimmed)
            val scheme = (uri.scheme ?: "https").lowercase(Locale.ROOT)
            val rawHost = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching trimmed.substringBefore('#').trimEnd('/')
            val host = rawHost.removePrefix("www.")
            val port = if (uri.port > 0 && !((scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443))) {
                ":${uri.port}"
            } else {
                ""
            }
            val path = (uri.rawPath ?: "").trimEnd('/').ifEmpty { "" }
            val queryParams = (uri.rawQuery ?: "")
                .split('&')
                .filter { it.isNotBlank() }
                .filterNot { pair ->
                    val key = pair.substringBefore('=').lowercase(Locale.ROOT)
                    key.startsWith("utm_") || key.startsWith("mc_") || key in TRACKING_QUERY_PARAMS
                }
                .sorted()
            val query = if (queryParams.isNotEmpty()) "?${queryParams.joinToString("&")}" else ""
            "$scheme://$host$port$path$query"
        }.getOrDefault(trimmed.substringBefore('#').trimEnd('/'))
    }

    override fun extractDomain(rawUrl: String?): String {
        val clean = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return "vault"
        return runCatching {
            URI(clean).host?.removePrefix("www.")?.lowercase(Locale.ROOT)
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: clean.removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore('?').ifBlank { "vault" }
    }

    override fun isVideoUrl(rawUrl: String?): Boolean {
        val u = rawUrl?.trim()?.lowercase(Locale.ROOT) ?: return false
        val domain = extractDomain(u)
        if (domain in VIDEO_DOMAINS) return true
        return u.contains("/reel/") || u.contains("/shorts/") || u.contains("/watch")
    }

    override fun estimateReadingMinutes(text: String): Int {
        val words = text.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        return max(1, (words + 199) / 200)
    }

    internal sealed interface FetchedUrlPayload {
        data class Html(val html: String, val finalUrl: String) : FetchedUrlPayload
        data class Pdf(val bytes: ByteArray, val suggestedFileName: String?) : FetchedUrlPayload
    }

    internal fun fetchUrlPayload(url: String, client: OkHttpClient = httpClient): FetchedUrlPayload? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", OkHttpDownloader.DEFAULT_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/pdf,application/xml;q=0.9,*/*;q=0.8")
            .get()
            .build()
        (executeSafeRequest(request, client = client) ?: return null).use { response ->
            if (!response.isSuccessful) return null
            val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
            val isPdfHeader = contentType.contains("application/pdf") || contentType.contains("application/x-pdf")
            val isTextOrHtml = contentType.isEmpty() || contentType.contains("html") || contentType.contains("xml") || contentType.contains("text/")
            if (!isPdfHeader && !isTextOrHtml && !contentType.contains("octet-stream")) {
                return null
            }
            val maxBytes = if (isPdfHeader) 12 * 1024 * 1024 else MAX_FETCH_BYTES
            val body = response.body ?: return null
            val stream = body.byteStream()
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (total < maxBytes) {
                val read = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
            val bytes = out.toByteArray()
            if (bytes.isEmpty()) return null
            val hasPdfMagic = bytes.size >= 5 &&
                bytes[0] == '%'.code.toByte() &&
                bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'D'.code.toByte() &&
                bytes[3] == 'F'.code.toByte() &&
                bytes[4] == '-'.code.toByte()
            if (isPdfHeader || hasPdfMagic) {
                val dispName = ReadItLaterParsers.parseContentDispositionFileName(response.header("Content-Disposition"))
                return FetchedUrlPayload.Pdf(bytes, dispName)
            }
            if (!isTextOrHtml) return null
            val finalUrl = response.request.url.toString().ifBlank { url }
            return FetchedUrlPayload.Html(String(bytes, Charsets.UTF_8), finalUrl)
        }
    }

    internal fun cleanInline(raw: String): String {
        return KnowledgeVaultManager.htmlToReadableText(raw)
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    internal fun parseIsoToMillis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return runCatching {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            sdf.parse(iso)?.time
        }.getOrNull()
    }

    internal fun formatEpochSecondsIso(epochSeconds: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(epochSeconds * 1000L))
    }

    internal fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

}

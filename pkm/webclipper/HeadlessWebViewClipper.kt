package com.amresalehin.emregallery.pkm.webclipper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.amresalehin.emregallery.core.storage.OkHttpDownloader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Request
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class HeadlessWebViewCaptureResult(
    val extracted: ExtractedWebPage?,
    val archivePath: String?,
    val screenshotPath: String? = null
)

/**
 * Off-screen Android [WebView] capture helper for:
 * 1. JS-rendered SPAs (Notion, X/Twitter, React/Next.js apps) where raw OkHttp GET returns
 *    an empty shell or "enable JavaScript" stub.
 * 2. Background `.mht` offline archiving (`WebView.saveWebArchive`) for clips saved via
 *    Share Sheet, Quick-Add URL, or HTML bookmark import when `saveOfflineArchive` is enabled.
 *
 * Security invariants:
 * - Every initial URL, redirect, and subresource request is validated against
 *   [WebClipperEngine.isSafePublicHttpUrl] and executed through the DNS-pinned safe HTTP client.
 *   Browser cookies are read from the shared session jar only when the user enables
 *   `useBrowserCookies`; response cookies are kept in a capture-scoped ephemeral jar and never
 *   written back to the browser session.
 *   Public-IP validation blocks loopback, RFC1918, link-local, metadata, and IPv6 ULA hosts.
 * - Local file and content URI access are explicitly disabled on the WebView.
 *
 * Serialized behind a [Mutex] with strict timeouts and guaranteed `WebView.destroy()` cleanup.
 */
object HeadlessWebViewClipper {

    private const val PAGE_LOAD_TIMEOUT_MS = 25_000L
    private const val JS_HYDRATION_DELAY_MS = 2_500L
    private const val EVAL_TIMEOUT_MS = 5_000L
    private const val ARCHIVE_TIMEOUT_MS = 12_000L
    private const val MAX_INTERCEPTED_RESPONSE_BYTES = 5 * 1024 * 1024
    private const val SUBRESOURCE_CONNECT_TIMEOUT_SEC = 8L
    private const val SUBRESOURCE_READ_TIMEOUT_SEC = 10L
    private const val SUBRESOURCE_CALL_TIMEOUT_SEC = 12L

    private val webViewMutex = Mutex()

    private val JS_SHELL_MARKERS = listOf(
        "enable javascript",
        "javascript is required",
        "javascript is disabled",
        "javascript is not available",
        "please enable javascript",
        "please turn on javascript",
        "you need to enable javascript",
        "switch to a supported browser",
        "browser is no longer supported",
        "checking your browser",
        "just a moment...",
        "requires javascript",
        "sign in to continue",
        "log in to continue",
        "authentication required",
        "access denied",
        "verify you are human",
        "checking your connection"
    )

    private val FORWARDED_REQUEST_HEADERS = setOf(
        "accept",
        "accept-language",
        "referer",
        "origin",
        "sec-fetch-dest",
        "sec-fetch-mode",
        "sec-fetch-site",
        "sec-fetch-user",
        "sec-ch-ua",
        "sec-ch-ua-mobile",
        "sec-ch-ua-platform",
        "x-requested-with",
        "x-csrf-token",
        "content-type"
    )

    /**
     * Per-capture in-memory cookie jar so sites that set a JS/guest/challenge cookie during
     * page load receive it on subsequent subresource requests without mutating the shared
     * in-app browser session jar.
     */
    private class EphemeralCaptureCookieJar(
        private val useBrowserCookies: Boolean
    ) : CookieJar {
        private val lock = Any()
        private val cookiesByDomain = ConcurrentHashMap<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            synchronized(lock) {
                for (cookie in cookies) {
                    val key = cookie.domain.lowercase(Locale.ROOT)
                    val list = cookiesByDomain.getOrPut(key) { mutableListOf() }
                    list.removeAll {
                        it.name == cookie.name &&
                            it.domain.equals(cookie.domain, ignoreCase = true) &&
                            it.path == cookie.path
                    }
                    list.add(cookie)
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val host = url.host.lowercase(Locale.ROOT)
            val combined = mutableListOf<Cookie>()

            synchronized(lock) {
                var current = host
                while (current.isNotEmpty()) {
                    cookiesByDomain[current]?.let { list ->
                        list.removeAll { it.expiresAt <= now }
                        for (cookie in list) {
                            if (cookie.matches(url) &&
                                combined.none { it.name == cookie.name && it.path == cookie.path }
                            ) {
                                combined.add(cookie)
                            }
                        }
                    }
                    val dot = current.indexOf('.')
                    if (dot < 0 || dot == current.lastIndex) break
                    current = current.substring(dot + 1)
                }
            }

            if (useBrowserCookies) {
                val browserCookies = runCatching {
                    OkHttpDownloader.sharedCookieJar.loadForRequest(url)
                }.getOrDefault(emptyList())
                for (cookie in browserCookies) {
                    if (combined.none { it.name == cookie.name && it.path == cookie.path }) {
                        combined.add(cookie)
                    }
                }
            }
            return combined
        }
    }

    private fun blockedWebResourceResponse(): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "utf-8",
            403,
            "Blocked",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0))
        )

    /**
     * Returns true when a short text snippet (title, description, or rendered body text)
     * appears to be a JS-disabled warning, unsupported-browser stub, or anti-bot gate.
     */
    internal fun containsJsShellMarker(text: String?): Boolean {
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length >= 900) return false
        val lower = trimmed.lowercase(Locale.ROOT)
        return JS_SHELL_MARKERS.any { lower.contains(it) }
    }

    /**
     * Returns true when an extracted page consists primarily of a JS-disabled / anti-bot shell.
     */
    internal fun isJsShellOrBlockedPage(extracted: ExtractedWebPage?): Boolean {
        if (extracted == null) return false
        val md = extracted.markdown.trim()
        if (md.length < 900 && containsJsShellMarker(md)) return true
        if (md.length < 400 && (containsJsShellMarker(extracted.title) || containsJsShellMarker(extracted.description))) {
            return true
        }
        return false
    }

    /**
     * Heuristic to decide if a raw OkHttp + Jsoup extraction likely hit a JS-rendered SPA
     * or anti-bot shell and should fall back to an off-screen [WebView] DOM capture.
     */
    internal fun isLikelyJsShellOrThinExtraction(extracted: ExtractedWebPage?, rawHtml: String?): Boolean {
        if (extracted == null) return true
        if (isJsShellOrBlockedPage(extracted)) return true
        val md = extracted.markdown.trim()
        if (md.length < 240) return true
        val lowerHtml = rawHtml.orEmpty().lowercase(Locale.ROOT)
        if (md.length < 400 && (lowerHtml.contains("__next_data__") || lowerHtml.contains("id=\"root\"") || lowerHtml.contains("id=\"app\""))) {
            return true
        }
        return false
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun capture(
        context: Context,
        url: String,
        saveArchiveFile: File? = null,
        saveScreenshotFile: File? = null,
        useBrowserCookies: Boolean = false
    ): HeadlessWebViewCaptureResult? = webViewMutex.withLock {
        val isPublic = withContext(Dispatchers.IO) {
            WebClipperEngine.isSafePublicHttpUrl(url)
        }
        if (!isPublic) return@withLock null

        val appCtx = context.applicationContext
        val loadImages = saveArchiveFile != null || saveScreenshotFile != null
        val ephemeralCookieJar = EphemeralCaptureCookieJar(useBrowserCookies)
        val subresourceClient = WebClipperEngine.activeHttpClient(useBrowserCookies = false)
            .newBuilder()
            .cookieJar(ephemeralCookieJar)
            .connectTimeout(SUBRESOURCE_CONNECT_TIMEOUT_SEC, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(SUBRESOURCE_READ_TIMEOUT_SEC, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(SUBRESOURCE_CALL_TIMEOUT_SEC, java.util.concurrent.TimeUnit.SECONDS)
            .build()

        runCatching {
            withContext(Dispatchers.Main.immediate) {
                var webView: WebView? = null
                try {
                    val wv = WebView(appCtx)
                    webView = wv
                    val nativeUa = wv.settings.userAgentString
                        ?.replace("; wv)", ")")
                        ?.takeIf { it.isNotBlank() }
                        ?: OkHttpDownloader.DEFAULT_USER_AGENT

                    @Suppress("DEPRECATION")
                    wv.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = false
                        allowFileAccess = false
                        allowContentAccess = false
                        allowFileAccessFromFileURLs = false
                        allowUniversalAccessFromFileURLs = false
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        loadsImagesAutomatically = loadImages
                        blockNetworkImage = !loadImages
                        cacheMode = WebSettings.LOAD_NO_CACHE
                        userAgentString = nativeUa
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    }
                    // Never enable or mutate global CookieManager.setAcceptCookie (shared with DirectBrowserView).
                    // Explicitly disable third-party cookies for this WebView instance.
                    runCatching {
                        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, false)
                    }

                    val pageFinished = CompletableDeferred<Boolean>()
                    wv.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val target = request?.url?.toString().orEmpty()
                            // Synchronous syntax/literal-host guard on main thread; full DNS check runs in shouldInterceptRequest.
                            return !WebClipperEngine.isSafePublicHttpUrlSyntax(target)
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val req = request ?: return blockedWebResourceResponse()
                            val reqUrl = req.url?.toString().orEmpty()
                            if (!WebClipperEngine.isSafePublicHttpUrl(reqUrl)) {
                                return blockedWebResourceResponse()
                            }
                            // Allow safe CORS preflight OPTIONS without leaking internal network access.
                            if (req.method.equals("OPTIONS", ignoreCase = true)) {
                                val origin = req.requestHeaders?.entries
                                    ?.firstOrNull { it.key.equals("Origin", ignoreCase = true) }
                                    ?.value
                                    ?.takeIf { it.isNotBlank() }
                                val preflightHeaders = linkedMapOf(
                                    "Access-Control-Allow-Origin" to (origin ?: "*"),
                                    "Access-Control-Allow-Methods" to "GET, HEAD, POST, OPTIONS",
                                    "Access-Control-Allow-Headers" to "*"
                                )
                                if (origin != null) {
                                    preflightHeaders["Access-Control-Allow-Credentials"] = "true"
                                }
                                return WebResourceResponse(
                                    "text/plain",
                                    "utf-8",
                                    204,
                                    "No Content",
                                    preflightHeaders,
                                    ByteArrayInputStream(ByteArray(0))
                                )
                            }
                            // Proxy GET/HEAD requests through the DNS-pinned safe HTTP client with
                            // bounded subresource timeouts and per-capture ephemeral cookies.
                            val isHead = req.method.equals("HEAD", ignoreCase = true)
                            if (!req.method.equals("GET", ignoreCase = true) && !isHead) {
                                return blockedWebResourceResponse()
                            }
                            val okReqBuilder = Request.Builder()
                                .url(reqUrl)
                                .header("User-Agent", nativeUa)
                                .apply { if (isHead) head() else get() }
                            req.requestHeaders?.forEach { (k, v) ->
                                val lowerKey = k.lowercase(Locale.ROOT)
                                if (lowerKey in FORWARDED_REQUEST_HEADERS ||
                                    (useBrowserCookies && lowerKey == "authorization")
                                ) {
                                    okReqBuilder.header(k, v)
                                }
                            }
                            val resp = runCatching {
                                WebClipperEngine.executeSafeRequest(
                                    initialRequest = okReqBuilder.build(),
                                    client = subresourceClient
                                )
                            }.getOrNull() ?: return blockedWebResourceResponse()

                            return resp.use { r ->
                                val ctHeader = r.header("Content-Type").orEmpty()
                                val mimeType = ctHeader.substringBefore(';').trim()
                                    .ifEmpty { "application/octet-stream" }
                                val charset = ctHeader.split(';')
                                    .drop(1)
                                    .map { it.trim() }
                                    .firstOrNull { it.startsWith("charset=", ignoreCase = true) }
                                    ?.substringAfter('=')
                                    ?.trim()
                                    ?.removeSurrounding("\"")
                                    ?.ifEmpty { null }
                                    ?: "utf-8"

                                val bodyBytes = r.body?.byteStream()?.use { input ->
                                    val out = java.io.ByteArrayOutputStream()
                                    val buf = ByteArray(8192)
                                    var total = 0
                                    while (total < MAX_INTERCEPTED_RESPONSE_BYTES) {
                                        val read = input.read(buf, 0, minOf(buf.size, MAX_INTERCEPTED_RESPONSE_BYTES - total))
                                        if (read <= 0) break
                                        out.write(buf, 0, read)
                                        total += read
                                    }
                                    out.toByteArray()
                                } ?: ByteArray(0)

                                val headers = LinkedHashMap<String, String>()
                                r.headers.names().forEach { name ->
                                    if (!name.equals("Set-Cookie", ignoreCase = true)) {
                                        r.header(name)?.let { headers[name] = it }
                                    }
                                }
                                val reason = r.message.ifBlank { if (r.isSuccessful) "OK" else "Error" }
                                WebResourceResponse(
                                    mimeType,
                                    charset,
                                    r.code,
                                    reason,
                                    headers,
                                    ByteArrayInputStream(bodyBytes)
                                )
                            }
                        }

                        override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                            if (!pageFinished.isCompleted && finishedUrl != null && finishedUrl != "about:blank") {
                                pageFinished.complete(true)
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (request?.isForMainFrame == true && !pageFinished.isCompleted) {
                                pageFinished.complete(false)
                            }
                        }
                    }

                    if (saveScreenshotFile != null) {
                        // Force software layer so a detached off-screen WebView renders into Canvas
                        // instead of returning a blank hardware-composited frame.
                        wv.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                        val widthSpec = View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY)
                        val heightSpec = View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)
                        wv.measure(widthSpec, heightSpec)
                        wv.layout(0, 0, 1280, 720)
                    }
                    wv.loadUrl(url)
                    val loaded = withTimeoutOrNull(PAGE_LOAD_TIMEOUT_MS) { pageFinished.await() } ?: false
                    if (!loaded && saveScreenshotFile == null) {
                        return@withContext null
                    }

                    var extracted: ExtractedWebPage? = null
                    var savedArchivePath: String? = null
                    if (loaded) {
                        // Allow client-side SPA frameworks a brief settle window after onPageFinished
                        delay(JS_HYDRATION_DELAY_MS)

                        val jsDeferred = CompletableDeferred<String>()
                        wv.evaluateJavascript(WebClipperEngine.DOM_MARKDOWN_EXTRACTOR_JS) { raw ->
                            if (!jsDeferred.isCompleted) jsDeferred.complete(raw.orEmpty())
                        }
                        val rawJs = withTimeoutOrNull(EVAL_TIMEOUT_MS) { jsDeferred.await() }
                        val decodedJson = rawJs?.let {
                            runCatching { JSONTokener(it).nextValue() as? String ?: "" }.getOrDefault("")
                        }
                        extracted = decodedJson
                            ?.takeIf { it.isNotBlank() }
                            ?.let { WebClipperEngine.parseExtractedJson(it) }

                        if (saveArchiveFile != null) {
                            saveArchiveFile.parentFile?.mkdirs()
                            val archiveDeferred = CompletableDeferred<String?>()
                            wv.saveWebArchive(saveArchiveFile.absolutePath, false) { path ->
                                if (!archiveDeferred.isCompleted) {
                                    archiveDeferred.complete(path?.takeIf { it.isNotBlank() })
                                }
                            }
                            savedArchivePath = withTimeoutOrNull(ARCHIVE_TIMEOUT_MS) { archiveDeferred.await() }
                        }
                    } else {
                        // Give a partially rendered page a brief paint window before checking text.
                        delay(1_250L)
                    }

                    // Inspect visible text even on partial/non-loaded frames so we never persist
                    // a screenshot of a "JavaScript is disabled" or anti-bot error screen.
                    var renderedLooksLikeJsError = isJsShellOrBlockedPage(extracted)
                    if (!renderedLooksLikeJsError && saveScreenshotFile != null) {
                        val textCheckDeferred = CompletableDeferred<String>()
                        wv.evaluateJavascript(
                            "(function(){try{return ((document.title||'')+'\\n'+((document.body&&document.body.innerText)||'')).slice(0,1000);}catch(e){return '';}})();"
                        ) { raw ->
                            if (!textCheckDeferred.isCompleted) textCheckDeferred.complete(raw.orEmpty())
                        }
                        val rawText = withTimeoutOrNull(1_500L) { textCheckDeferred.await() }
                        val visibleText = rawText?.let {
                            runCatching { JSONTokener(it).nextValue() as? String ?: "" }.getOrDefault("")
                        }
                        if (containsJsShellMarker(visibleText)) {
                            renderedLooksLikeJsError = true
                        }
                    }

                    var savedScreenshotPath: String? = null
                    if (saveScreenshotFile != null && !renderedLooksLikeJsError) {
                        wv.invalidate()
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                            val visualReady = CompletableDeferred<Unit>()
                            wv.postVisualStateCallback(1L, object : WebView.VisualStateCallback() {
                                override fun onComplete(requestId: Long) {
                                    if (!visualReady.isCompleted) visualReady.complete(Unit)
                                }
                            })
                            withTimeoutOrNull(800L) { visualReady.await() }
                        }
                        delay(350L)
                        savedScreenshotPath = runCatching {
                            val vw = wv.width.takeIf { it > 0 } ?: 1280
                            val vh = wv.height.takeIf { it > 0 } ?: 720
                            var rawBitmap = Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888)
                            Canvas(rawBitmap).apply {
                                drawColor(android.graphics.Color.WHITE)
                                wv.draw(this)
                            }
                            if (isMostlyBlankFrame(rawBitmap)) {
                                // Detached software WebView often flushes tiles on a second draw cycle.
                                wv.requestLayout()
                                wv.invalidate()
                                delay(500L)
                                Canvas(rawBitmap).apply {
                                    drawColor(android.graphics.Color.WHITE)
                                    wv.draw(this)
                                }
                            }
                            if (isMostlyBlankFrame(rawBitmap)) {
                                rawBitmap.recycle()
                                return@runCatching null
                            }
                            val scaled = Bitmap.createScaledBitmap(rawBitmap, 960, 540, true)
                            if (scaled !== rawBitmap) rawBitmap.recycle()
                            withContext(Dispatchers.IO) {
                                saveScreenshotFile.parentFile?.mkdirs()
                                FileOutputStream(saveScreenshotFile).use { out ->
                                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                                }
                                scaled.recycle()
                                if (saveScreenshotFile.exists() && saveScreenshotFile.length() > 1024L) {
                                    saveScreenshotFile.absolutePath
                                } else {
                                    saveScreenshotFile.delete()
                                    null
                                }
                            }
                        }.getOrNull()
                    } else if (saveScreenshotFile != null && saveScreenshotFile.exists()) {
                        runCatching { saveScreenshotFile.delete() }
                    }

                    HeadlessWebViewCaptureResult(
                        extracted = extracted,
                        archivePath = savedArchivePath,
                        screenshotPath = savedScreenshotPath
                    )
                } finally {
                    webView?.let { wv ->
                        runCatching {
                            wv.stopLoading()
                            wv.webViewClient = WebViewClient()
                            wv.loadUrl("about:blank")
                            wv.clearHistory()
                            wv.removeAllViews()
                            wv.destroy()
                        }
                    }
                }
            }
        }.getOrNull()
    }

    /**
     * Rejects detached WebView captures that rendered as a solid/blank white or single-color frame.
     */
    private fun isMostlyBlankFrame(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return true
        val cols = 16
        val rows = 9
        val firstPixel = bitmap.getPixel(w / 2, h / 2)
        val r0 = android.graphics.Color.red(firstPixel)
        val g0 = android.graphics.Color.green(firstPixel)
        val b0 = android.graphics.Color.blue(firstPixel)
        var distinctSamples = 0
        val totalSamples = cols * rows
        for (ry in 0 until rows) {
            val y = ((ry + 0.5f) * h / rows).toInt().coerceIn(0, h - 1)
            for (cx in 0 until cols) {
                val x = ((cx + 0.5f) * w / cols).toInt().coerceIn(0, w - 1)
                val p = bitmap.getPixel(x, y)
                val dr = kotlin.math.abs(android.graphics.Color.red(p) - r0)
                val dg = kotlin.math.abs(android.graphics.Color.green(p) - g0)
                val db = kotlin.math.abs(android.graphics.Color.blue(p) - b0)
                if (dr + dg + db > 24) {
                    distinctSamples++
                }
            }
        }
        return distinctSamples < (totalSamples * 0.04f)
    }
}

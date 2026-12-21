package com.amresalehin.emregallery.pkm

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.amresalehin.emregallery.data.OkHttpDownloader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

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
 * Serialized behind a [Mutex] with strict timeouts and guaranteed `WebView.destroy()` cleanup.
 */
object HeadlessWebViewClipper {

    private const val PAGE_LOAD_TIMEOUT_MS = 16_000L
    private const val JS_HYDRATION_DELAY_MS = 1_200L
    private const val EVAL_TIMEOUT_MS = 5_000L
    private const val ARCHIVE_TIMEOUT_MS = 8_000L

    private val webViewMutex = Mutex()

    private val JS_SHELL_MARKERS = listOf(
        "enable javascript",
        "javascript is required",
        "javascript is disabled",
        "please turn on javascript",
        "you need to enable javascript",
        "checking your browser",
        "just a moment...",
        "requires javascript"
    )

    /**
     * Heuristic to decide if a raw OkHttp + Jsoup extraction likely hit a JS-rendered SPA
     * or anti-bot shell and should fall back to an off-screen [WebView] DOM capture.
     */
    internal fun isLikelyJsShellOrThinExtraction(extracted: ExtractedWebPage?, rawHtml: String?): Boolean {
        if (extracted == null) return true
        val md = extracted.markdown.trim()
        if (md.length < 240) return true
        val lowerMd = md.lowercase(Locale.ROOT)
        if (md.length < 900 && JS_SHELL_MARKERS.any { lowerMd.contains(it) }) return true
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
        saveScreenshotFile: File? = null
    ): HeadlessWebViewCaptureResult? = webViewMutex.withLock {
        val appCtx = context.applicationContext
        val loadImages = saveArchiveFile != null || saveScreenshotFile != null

        runCatching {
            withContext(Dispatchers.Main.immediate) {
                var webView: WebView? = null
                try {
                    val wv = WebView(appCtx)
                    webView = wv
                    wv.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        loadsImagesAutomatically = loadImages
                        blockNetworkImage = !loadImages
                        cacheMode = WebSettings.LOAD_DEFAULT
                        userAgentString = OkHttpDownloader.DEFAULT_USER_AGENT
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    }
                    runCatching {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(wv, true)
                    }

                    val pageFinished = CompletableDeferred<Boolean>()
                    wv.webViewClient = object : WebViewClient() {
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
                        val widthSpec = View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY)
                        val heightSpec = View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)
                        wv.measure(widthSpec, heightSpec)
                        wv.layout(0, 0, 1280, 720)
                    }
                    wv.loadUrl(url)
                    val loaded = withTimeoutOrNull(PAGE_LOAD_TIMEOUT_MS) { pageFinished.await() } ?: false
                    if (!loaded) {
                        return@withContext null
                    }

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
                    val extracted = decodedJson
                        ?.takeIf { it.isNotBlank() }
                        ?.let { WebClipperEngine.parseExtractedJson(it) }

                    var savedArchivePath: String? = null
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

                    var savedScreenshotPath: String? = null
                    if (saveScreenshotFile != null) {
                        savedScreenshotPath = runCatching {
                            val vw = wv.width.takeIf { it > 0 } ?: 1280
                            val vh = wv.height.takeIf { it > 0 } ?: 720
                            val rawBitmap = Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(rawBitmap)
                            wv.draw(canvas)
                            val scaled = Bitmap.createScaledBitmap(rawBitmap, 640, 360, true)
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
}

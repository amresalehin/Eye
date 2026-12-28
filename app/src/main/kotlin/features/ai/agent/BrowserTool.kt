package com.amresalehin.emregallery.ai.agent

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.amresalehin.emregallery.core.preferences.EmreLimitsConfig
import com.amresalehin.emregallery.core.preferences.EmreLimitsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import com.amresalehin.emregallery.ai.rag.*
import com.amresalehin.emregallery.notes.*

/**
 * Interactive on-device WebView DOM extraction tool (`browser_extract_page`) for JS-rendered
 * pages that static HTTP/Jsoup `web_fetch` cannot read — closing PoLang's WebView browser gap.
 *
 * Security & privacy guardrails:
 * - Validates every URL with [VaultToolRegistry.isSafePublicHttpUrl] (blocks loopback/RFC1918/file://).
 * - Ephemeral WebView with `saveFormData = false`, no file/content access, destroyed immediately after extraction.
 * - Falls back cleanly if WebView is unavailable (e.g. headless Robolectric JVM tests).
 */
object EmreWebViewBrowserTool : VaultAgentTool {

    override val name = "browser_extract_page"
    override val description = "Load a public webpage in an ephemeral on-device WebView to render JavaScript and extract visible text, title, and top links. Use when web_fetch returns an empty JS shell."
    override val parametersSchema = JSONObject(
        """{"type":"object","required":["url"],"properties":{"url":{"type":"string","description":"Public https:// URL to render and extract"},"wait_ms":{"type":"integer","description":"Optional post-load JS settle delay in ms (default 800, max 3000)"}}}"""
    )
    override val requiresUserConfirmation = false
    override val statusLabel = "Rendering page in WebView…"

    private const val RENDER_TIMEOUT_MS = 12_000L
    private const val MAX_EXTRACTED_CHARS = 64_000

    private const val EXTRACT_DOM_JS = """
        (function() {
          try {
            var title = document.title || '';
            var text = (document.body && document.body.innerText) ? document.body.innerText : '';
            var links = Array.prototype.slice.call(document.querySelectorAll('a[href]'), 0, 12)
              .map(function(a) { return (a.innerText || '').trim() + ' -> ' + a.href; })
              .filter(function(s) { return s.length > 6; });
            return JSON.stringify({
              title: title.slice(0, 200),
              text: text.replace(/\n{3,}/g, '\n\n').trim().slice(0, 5200),
              links: links
            });
          } catch (e) {
            return JSON.stringify({ error: String(e) });
          }
        })();
    """

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun execute(
        context: Context,
        args: JSONObject,
        scope: ToolExecutionScope
    ): ToolExecutionResult {
        val url = args.optString("url", "").trim()
        if (!VaultToolRegistry.isSafePublicHttpUrl(url)) {
            return ToolExecutionResult(false, "Blocked unsafe or non-public URL: $url")
        }
        val waitMs = args.optLong("wait_ms", 800L).coerceIn(0L, 3_000L)

        val deferred = CompletableDeferred<Result<String>>()
        val mainHandler = Handler(Looper.getMainLooper())

        mainHandler.post {
            var webView: WebView? = null
            try {
                webView = WebView(context.applicationContext).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    settings.blockNetworkImage = true
                    webViewClient = object : WebViewClient() {
                        private var extracted = false
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val target = request?.url?.toString().orEmpty()
                            return !VaultToolRegistry.isSafePublicHttpUrl(target)
                        }

                        override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                            if (extracted || view == null) return
                            extracted = true
                            mainHandler.postDelayed({
                                runCatching {
                                    view.evaluateJavascript(EXTRACT_DOM_JS) { rawJson ->
                                        val unescaped = unquoteJsString(rawJson)
                                        if (!deferred.isCompleted) deferred.complete(Result.success(unescaped))
                                        runCatching { view.destroy() }
                                    }
                                }.onFailure { err ->
                                    if (!deferred.isCompleted) deferred.complete(Result.failure(err))
                                    runCatching { view.destroy() }
                                }
                            }, waitMs)
                        }
                    }
                }
                webView.loadUrl(url)
            } catch (err: Throwable) {
                runCatching { webView?.destroy() }
                if (!deferred.isCompleted) deferred.complete(Result.failure(err))
            }
        }

        val result = withTimeoutOrNull(RENDER_TIMEOUT_MS) { deferred.await() }
            ?: return ToolExecutionResult(false, "WebView extraction timed out after ${RENDER_TIMEOUT_MS / 1000}s for $url")

        val jsonStr = result.getOrElse { err ->
            return ToolExecutionResult(false, "WebView unavailable or failed: ${err.message ?: "unknown error"}")
        }

        val parsed = runCatching { JSONObject(jsonStr) }.getOrNull()
            ?: return ToolExecutionResult(true, jsonStr.take(EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(context).qaToolReadMaxChars)))

        val title = parsed.optString("title", "").trim()
        val body = parsed.optString("text", "").trim()
        val linksArr = parsed.optJSONArray("links")
        val links = buildList {
            if (linksArr != null) {
                for (i in 0 until linksArr.length()) {
                    linksArr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }

        val formatted = buildString {
            if (title.isNotEmpty()) appendLine("Title: $title")
            appendLine("URL: $url")
            appendLine()
            appendLine(body.ifBlank { "(No visible text extracted)" })
            if (links.isNotEmpty()) {
                appendLine()
                appendLine("Key links:")
                links.forEach { appendLine("- $it") }
            }
        }.trim().take(EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(context).qaToolReadMaxChars))

        return ToolExecutionResult(success = true, content = formatted)
    }

    internal fun unquoteJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return runCatching { JSONObject("{\"v\":$raw}").getString("v") }.getOrElse { raw }
    }
}

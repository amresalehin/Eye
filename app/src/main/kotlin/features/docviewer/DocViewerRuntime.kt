package com.amresalehin.emre.docviewer

import android.content.Context
import android.os.Build
import android.os.Process
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import java.util.concurrent.Executor

/**
 * Runtime entry point for the bundled Emre viewer module.
 * Replaces Emre's standalone Application class so the host Application can guard
 * isolated PDF renderer processes and warm up Chromium WebView off the critical launch path.
 */
object DocViewerRuntime {

    /**
     * Returns true when running inside one of Emre's `android:isolatedProcess="true"`
     * PDF renderer services, which have no data directory and must skip host Application init.
     */
    fun isIsolatedProcess(): Boolean =
        if (Build.VERSION.SDK_INT >= 28) Process.isIsolated()
        else Process.myUid() % 100_000 in 99_000..99_999

    /**
     * Best-effort background Chromium WebView startup so the first document opens faster.
     */
    fun warmUpWebView(context: Context) {
        if (isIsolatedProcess()) return
        val appContext = context.applicationContext
        val warmUpThread = Executor { r ->
            Thread(r, "emre-webview-warmup").apply { isDaemon = true }.start()
        }
        val config = WebViewStartUpConfig.Builder(warmUpThread)
            .setShouldRunUiThreadStartUpTasks(true)
            .build()

        runCatching {
            WebViewCompat.startUpWebView(
                appContext,
                config,
                object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                    override fun onResult(result: WebViewStartUpResult) = Unit
                    override fun onError(error: WebViewStartupException) = Unit
                }
            )
        }
    }
}

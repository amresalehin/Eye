package com.amresalehin.emregallery.browser.web

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Local-only favicon cache populated from WebChromeClient.onReceivedIcon so the New Tab Page
 * and tab switcher never leak visited domains to third-party favicon proxy endpoints.
 */
object BrowserFaviconCache {
    private const val DIR_NAME = "browser_favicons"
    private const val MAX_ICON_PX = 128

    fun cacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, DIR_NAME)

    fun fileForDomain(context: Context, rawDomainOrUrl: String): File? {
        val host = BrowserSiteLabelResolver.normalizeDomain(rawDomainOrUrl)
        if (host.isBlank() || host.any { it.isWhitespace() || it in "/?#@\\:*" }) return null
        val safeName = host.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]"), "_")
        return File(cacheDir(context), "$safeName.png")
    }

    fun getCachedIconFile(context: Context, rawDomainOrUrl: String): File? {
        val file = fileForDomain(context, rawDomainOrUrl) ?: return null
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    fun saveIcon(context: Context, rawDomainOrUrl: String, icon: Bitmap?) {
        if (icon == null || icon.isRecycled || icon.width <= 0 || icon.height <= 0) return
        val target = fileForDomain(context, rawDomainOrUrl) ?: return
        runCatching {
            val dir = target.parentFile ?: return
            if (!dir.exists()) dir.mkdirs()
            val toWrite = if (icon.width > MAX_ICON_PX || icon.height > MAX_ICON_PX) {
                Bitmap.createScaledBitmap(icon, MAX_ICON_PX, MAX_ICON_PX, true)
            } else {
                icon
            }
            val tmp = File(dir, "${target.name}.tmp")
            FileOutputStream(tmp).use { out ->
                toWrite.compress(Bitmap.CompressFormat.PNG, 90, out)
            }
            if (toWrite !== icon) {
                toWrite.recycle()
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun clearAll(context: Context) {
        runCatching {
            cacheDir(context).deleteRecursively()
        }
    }
}

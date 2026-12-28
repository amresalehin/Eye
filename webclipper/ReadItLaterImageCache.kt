package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import android.graphics.BitmapFactory
import com.amresalehin.emregallery.core.storage.OkHttpDownloader
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import kotlin.math.min
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager

/**
 * Downloads and caches hero and inline Markdown images locally under `<VaultRoot>/clips/assets/<id>/`.
 */
internal object ReadItLaterImageCache {

    private const val MAX_IMAGE_DOWNLOAD_BYTES = 8 * 1024 * 1024

    private const val MAX_OFFLINE_INLINE_IMAGES = Int.MAX_VALUE

    private val INLINE_IMAGE_MD_REGEX = Regex("""!\[([^\]\n]*)\]\((https?://[^)\s]+)\)""")

    fun cacheClipImagesLocally(
        context: Context,
        httpClient: OkHttpClient,
        clipId: String,
        thumbnailUrl: String?,
        markdown: String,
        refererUrl: String? = null
    ): ReadItLaterParsers.OfflineImageCacheResult {
        val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/assets/$clipId")
        val downloadedMap = HashMap<String, String>()

        fun downloadOnce(remoteUrl: String, allowSvg: Boolean = true): String? {
            downloadedMap[remoteUrl]?.let { return it }
            if (!remoteUrl.startsWith("http://", true) && !remoteUrl.startsWith("https://", true)) return null
            if (!allowSvg && remoteUrl.substringBefore('?').lowercase(Locale.ROOT).endsWith(".svg")) return null
            return runCatching {
                val reqBuilder = Request.Builder()
                    .url(remoteUrl)
                    .header("User-Agent", OkHttpDownloader.DEFAULT_USER_AGENT)
                    .header("Accept", "image/webp,image/apng,image/jpeg,image/png,image/gif,image/*;q=0.8,*/*;q=0.5")
                    .get()
                refererUrl?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }?.let {
                    reqBuilder.header("Referer", it)
                }
                (WebClipperEngine.executeSafeRequest(reqBuilder.build(), client = httpClient) ?: return null).use { resp ->
                    if (!resp.isSuccessful) return null
                    val ct = resp.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                    if (ct.isNotEmpty() && !ct.contains("image")) return null
                    if (!allowSvg && ct.contains("svg")) return null
                    val ext = when {
                        ct.contains("png") -> "png"
                        ct.contains("webp") -> "webp"
                        ct.contains("gif") -> "gif"
                        ct.contains("avif") -> "avif"
                        ct.contains("svg") -> "svg"
                        else -> "jpg"
                    }
                    assetsDir.mkdirs()
                    val hash = ReadItLaterParserUtils.sha1Hex(remoteUrl).take(12)
                    val outFile = File(assetsDir, "img_$hash.$ext")
                    val body = resp.body ?: return null
                    var total = 0
                    var truncated = false
                    body.byteStream().use { input ->
                        outFile.outputStream().use { output ->
                            val buf = ByteArray(8192)
                            while (total < MAX_IMAGE_DOWNLOAD_BYTES) {
                                val r = input.read(buf, 0, min(buf.size, MAX_IMAGE_DOWNLOAD_BYTES - total))
                                if (r <= 0) break
                                output.write(buf, 0, r)
                                total += r
                            }
                            if (total >= MAX_IMAGE_DOWNLOAD_BYTES && input.read() != -1) {
                                truncated = true
                            }
                        }
                    }
                    if (total < 128 || truncated) {
                        outFile.delete()
                        return null
                    }
                    if (ext != "svg") {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(outFile.absolutePath, bounds)
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                            outFile.delete()
                            return null
                        }
                    }
                    val localPath = outFile.absolutePath
                    downloadedMap[remoteUrl] = localPath
                    localPath
                }
            }.getOrNull()
        }

        val resolvedThumb = if (!thumbnailUrl.isNullOrBlank()) {
            if (thumbnailUrl.startsWith("/")) {
                thumbnailUrl
            } else {
                downloadOnce(thumbnailUrl, allowSvg = false)
                    ?: thumbnailUrl.takeUnless { it.substringBefore('?').lowercase(Locale.ROOT).endsWith(".svg") }
            }
        } else {
            null
        }

        var count = 0
        var firstCachedInlineImage: String? = null
        val rewrittenMd = INLINE_IMAGE_MD_REGEX.replace(markdown) { match ->
            val alt = match.groupValues[1]
            val imgUrl = match.groupValues[2]
            if (count >= MAX_OFFLINE_INLINE_IMAGES && !downloadedMap.containsKey(imgUrl)) {
                match.value
            } else {
                val local = downloadOnce(imgUrl)
                if (local != null) {
                    count++
                    if (firstCachedInlineImage == null && !local.endsWith(".svg", ignoreCase = true)) {
                        firstCachedInlineImage = local
                    }
                    "![$alt]($local)"
                } else {
                    match.value
                }
            }
        }
        var finalThumb = resolvedThumb
        var thumbnailCachedLocally = finalThumb
            ?.takeIf { it.startsWith("/") }
            ?.let { path -> File(path).let { it.isFile && it.length() > 0L } }
            ?: false
        if (!thumbnailCachedLocally && !firstCachedInlineImage.isNullOrBlank()) {
            finalThumb = firstCachedInlineImage
            thumbnailCachedLocally = true
        }
        return ReadItLaterParsers.OfflineImageCacheResult(
            thumbnailPathOrUrl = finalThumb,
            markdown = rewrittenMd,
            thumbnailCachedLocally = thumbnailCachedLocally
        )
    }
}

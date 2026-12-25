package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.FileOutputStream
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.core.storage.OkHttpDownloader
import com.amresalehin.emregallery.files.explorer.FileContentSearchEngine
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.min
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.PdfOcrExtractor

/**
 * Structured user highlight stored inside a clip's `## Highlights` section.
 */
data class ClipHighlight(
    val text: String,
    val note: String? = null,
    val color: String = "yellow",
    val clipFile: File? = null,
    val clipTitle: String = "",
    val clipDomain: String = "",
    val clipUrl: String? = null
)

/**
 * Preserved user-authored sections (`## Personal Notes` and `## Highlights`) that must survive
 * re-scraping/refreshing a bookmark.
 */
data class PreservedUserAnnotations(
    val personalNotesSection: String? = null,
    val highlightsSection: String? = null
)

/**
 * Omnivore + obsidian-readitlater grade extraction engine:
 * - True Jsoup DOM Readability scoring & recursive Markdown converter (preserving paragraphs,
 *   headings, links, images, lazy `data-src`, tables, nested lists, and indented code blocks)
 * - JSON-LD + OpenGraph + Twitter Card metadata extraction (including `publishedIso`)
 * - Site-specific parsers for YouTube (oEmbed), Reddit (.json), GitHub (API + README),
 *   StackExchange (question + top answers), Wikipedia, and direct PDF URLs
 * - Optional offline image caching into `<VaultRoot>/clips/assets/<id>/`
 * - Lossless highlight & personal-note preservation across refreshes
 */
object ReadItLaterParsers {

    private const val MAX_CLIP_MARKDOWN_CHARS = 100_000
    private const val MAX_PDF_DOWNLOAD_BYTES = 12 * 1024 * 1024
    private const val MAX_IMAGE_DOWNLOAD_BYTES = 8 * 1024 * 1024
    private const val MAX_OFFLINE_INLINE_IMAGES = 24

    private val NEGATIVE_HINT_REGEX = Regex(
        """(comment|combx|disqus|foot|header|menu|meta|nav|rss|shoutbox|sidebar|sponsor|ad-break|agegate|pagination|pager|popup|promo|related|recommend|share|social|cookie|consent|newsletter|subscribe|modal|banner|breadcrumb|toolbar|widget)""",
        RegexOption.IGNORE_CASE
    )
    private val POSITIVE_HINT_REGEX = Regex(
        """(article|body|content|entry|hentry|main|page|post|story|text|blog|markdown|prose|wiki|readme)""",
        RegexOption.IGNORE_CASE
    )
    private val INLINE_IMAGE_MD_REGEX = Regex("""!\[([^\]\n]*)\]\((https?://[^)\s]+)\)""")

    // -------------------------------------------------------------------------
    // 1. Site-specific parser dispatch (obsidian-readitlater style)
    // -------------------------------------------------------------------------

    fun tryParseSpecialUrl(
        context: Context,
        httpClient: OkHttpClient,
        url: String,
        clipId: String
    ): ExtractedWebPage? {
        val domain = WebClipperEngine.extractDomain(url)
        val lowerUrl = url.lowercase(Locale.ROOT)
        return when {
            lowerUrl.substringBefore('?').endsWith(".pdf") ->
                extractPdfUrl(context, httpClient, url, clipId)
            domain in setOf("youtube.com", "youtu.be", "m.youtube.com") &&
                MediaClassifier.extractYouTubeVideoId(url) != null ->
                extractYouTube(httpClient, url)
            domain == "reddit.com" || domain.endsWith(".reddit.com") ->
                extractReddit(httpClient, url)
            WebClipperEngine.extractGitHubRepoSlug(url) != null && isGitHubRepoRoot(url) ->
                extractGitHubRepo(httpClient, url)
            else -> null
        }
    }

    private fun isGitHubRepoRoot(url: String): Boolean {
        return runCatching {
            val parts = URI(url.trim()).path.orEmpty().split('/').filter { it.isNotBlank() }
            parts.size == 2 || (parts.size == 3 && parts[2].equals("readme", ignoreCase = true))
        }.getOrDefault(false)
    }

    /**
     * YouTube oEmbed parser (like obsidian-readitlater's YouTubeNoteParser).
     */
    internal fun extractYouTube(httpClient: OkHttpClient, url: String): ExtractedWebPage? {
        val videoId = MediaClassifier.extractYouTubeVideoId(url) ?: return null
        val encoded = URLEncoder.encode(url, "UTF-8")
        val oembedUrl = "https://www.youtube.com/oembed?url=$encoded&format=json"
        val json = fetchJsonObject(httpClient, oembedUrl)
        val title = json?.optString("title")?.trim()?.takeIf { it.isNotBlank() }
        val author = json?.optString("author_name")?.trim()?.takeIf { it.isNotBlank() }
        val authorUrl = json?.optString("author_url")?.trim()?.takeIf { it.isNotBlank() }
        val maxResUrl = "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg"
        val hasMaxRes = runCatching {
            val req = Request.Builder()
                .url(maxResUrl)
                .header("User-Agent", OkHttpDownloader.DEFAULT_USER_AGENT)
                .head()
                .build()
            (WebClipperEngine.executeSafeRequest(req, client = httpClient) ?: return@runCatching false).use { it.isSuccessful }
        }.getOrDefault(false)
        val oembedThumb = json?.optString("thumbnail_url")?.trim()?.takeIf { it.isNotBlank() }
            ?.replace("/hqdefault.jpg", "/mqdefault.jpg")
        val thumb = if (hasMaxRes) maxResUrl else (oembedThumb ?: "https://i.ytimg.com/vi/$videoId/mqdefault.jpg")

        val md = buildString {
            appendLine("![${title ?: "YouTube Video"}]($thumb)")
            appendLine()
            if (!author.isNullOrBlank()) {
                if (!authorUrl.isNullOrBlank()) {
                    appendLine("**Channel:** [$author]($authorUrl)")
                } else {
                    appendLine("**Channel:** $author")
                }
            }
            appendLine("**Watch:** [Open on YouTube]($url)")
            appendLine()
            appendLine("_Saved via YouTube parser — add timestamped notes or highlights below._")
        }.trim()

        return ExtractedWebPage(
            title = title ?: "YouTube Video ($videoId)",
            description = author?.let { "YouTube video by $it" },
            imageUrl = thumb,
            author = author,
            siteName = "YouTube",
            publishedIso = null,
            markdown = md
        )
    }

    /**
     * Reddit JSON parser (fetches post + top comments cleanly without JS wall).
     */
    internal fun extractReddit(httpClient: OkHttpClient, url: String): ExtractedWebPage? {
        val cleanBase = url.substringBefore('?').substringBefore('#').trimEnd('/')
        if (!cleanBase.contains("/comments/")) return null
        val jsonUrl = "$cleanBase.json?raw_json=1"
        val body = fetchTextBounded(httpClient, jsonUrl, maxBytes = 1024 * 1024) ?: return null
        return parseRedditJson(body, url)
    }

    internal fun parseRedditJson(rawJson: String, sourceUrl: String): ExtractedWebPage? {
        return runCatching {
            val root = JSONArray(rawJson)
            val postData = root.optJSONObject(0)
                ?.optJSONObject("data")
                ?.optJSONArray("children")
                ?.optJSONObject(0)
                ?.optJSONObject("data")
                ?: return null

            val title = postData.optString("title").trim().ifBlank { null } ?: return null
            val subreddit = postData.optString("subreddit_name_prefixed").trim()
            val author = postData.optString("author").trim().takeIf { it.isNotBlank() && it != "[deleted]" }
            val score = postData.optInt("score", 0)
            val numComments = postData.optInt("num_comments", 0)
            val selftext = postData.optString("selftext").trim()
            val linkedUrl = postData.optString("url_overridden_by_dest").trim()
                .takeIf { it.isNotBlank() && !it.contains("reddit.com/r/") }
            val createdUtc = postData.optDouble("created_utc", 0.0).toLong()
            val publishedIso = if (createdUtc > 0L) formatEpochSecondsIso(createdUtc) else null
            val previewImg = extractRedditPreviewImage(postData)
                ?: postData.optJSONArray("crosspost_parent_list")
                    ?.optJSONObject(0)
                    ?.let { extractRedditPreviewImage(it) }
                ?: linkedUrl?.takeIf {
                    it.matches(Regex(""".*\.(png|jpe?g|gif|webp)(\?.*)?$""", RegexOption.IGNORE_CASE))
                }
                ?: postData.optString("thumbnail").takeIf { it.startsWith("http") }

            val md = buildString {
                val metaParts = buildList {
                    if (subreddit.isNotBlank()) add("**$subreddit**")
                    if (!author.isNullOrBlank()) add("by u/$author")
                    add("▲ $score")
                    add("$numComments comments")
                }
                appendLine(metaParts.joinToString(" • "))
                appendLine()
                if (!linkedUrl.isNullOrBlank()) {
                    if (linkedUrl.matches(Regex(".*\\.(png|jpe?g|gif|webp)(\\?.*)?$", RegexOption.IGNORE_CASE))) {
                        appendLine("![Attached media]($linkedUrl)")
                    } else {
                        appendLine("**Linked URL:** [$linkedUrl]($linkedUrl)")
                    }
                    appendLine()
                }
                if (selftext.isNotBlank()) {
                    appendLine(selftext)
                    appendLine()
                }

                val commentsArr = root.optJSONObject(1)
                    ?.optJSONObject("data")
                    ?.optJSONArray("children")
                if (commentsArr != null && commentsArr.length() > 0) {
                    val topComments = ArrayList<String>()
                    for (i in 0 until commentsArr.length()) {
                        if (topComments.size >= 8) break
                        val c = commentsArr.optJSONObject(i)?.optJSONObject("data") ?: continue
                        if (c.optBoolean("stickied", false)) continue
                        val cBody = c.optString("body").trim()
                        if (cBody.isBlank() || cBody == "[deleted]" || cBody == "[removed]") continue
                        val cAuthor = c.optString("author").ifBlank { "redditor" }
                        val cScore = c.optInt("score", 0)
                        val quoted = cBody.lines().joinToString("\n") { "> $it" }
                        topComments.add("**u/$cAuthor** (▲ $cScore)\n$quoted")
                    }
                    if (topComments.isNotEmpty()) {
                        appendLine("## Top Comments")
                        appendLine()
                        appendLine(topComments.joinToString("\n\n"))
                    }
                }
            }.trim().take(MAX_CLIP_MARKDOWN_CHARS)

            val summary = selftext.replace(Regex("\\s+"), " ").take(220).ifBlank {
                "$subreddit discussion ($score points, $numComments comments)"
            }

            ExtractedWebPage(
                title = title,
                description = summary,
                imageUrl = previewImg,
                author = author?.let { "u/$it" },
                siteName = subreddit.ifBlank { "Reddit" },
                publishedIso = publishedIso,
                markdown = md
            )
        }.getOrNull()
    }

    private fun extractRedditPreviewImage(postData: JSONObject): String? {
        postData.optJSONObject("preview")
            ?.optJSONArray("images")
            ?.optJSONObject(0)
            ?.optJSONObject("source")
            ?.optString("url")
            ?.replace("&amp;", "&")
            ?.takeIf { it.startsWith("http") }
            ?.let { return it }

        // Reddit image galleries store full-res images in media_metadata.<id>.s.u
        val mediaMeta = postData.optJSONObject("media_metadata")
        if (mediaMeta != null) {
            val keys = mediaMeta.keys()
            while (keys.hasNext()) {
                val item = mediaMeta.optJSONObject(keys.next()) ?: continue
                val sourceUrl = item.optJSONObject("s")?.optString("u")
                    ?.replace("&amp;", "&")
                    ?.takeIf { it.startsWith("http") }
                if (sourceUrl != null) return sourceUrl
                val previews = item.optJSONArray("p")
                if (previews != null && previews.length() > 0) {
                    val best = previews.optJSONObject(previews.length() - 1)
                        ?.optString("u")
                        ?.replace("&amp;", "&")
                        ?.takeIf { it.startsWith("http") }
                    if (best != null) return best
                }
            }
        }
        return null
    }

    /**
     * GitHub repository parser: pulls repo metadata + raw README.md cleanly.
     */
    internal fun extractGitHubRepo(httpClient: OkHttpClient, url: String): ExtractedWebPage? {
        val (owner, repo) = WebClipperEngine.extractGitHubRepoSlug(url) ?: return null
        val apiJson = fetchJsonObject(
            httpClient = httpClient,
            url = "https://api.github.com/repos/$owner/$repo",
            accept = "application/vnd.github+json"
        ) ?: return null

        val fullName = apiJson.optString("full_name", "$owner/$repo")
        val description = apiJson.optString("description").trim().takeIf { it.isNotBlank() && it != "null" }
        val stars = apiJson.optInt("stargazers_count", 0)
        val forks = apiJson.optInt("forks_count", 0)
        val lang = apiJson.optString("language").trim().takeIf { it.isNotBlank() && it != "null" }
        val defaultBranch = apiJson.optString("default_branch", "main").ifBlank { "main" }
        val homepage = apiJson.optString("homepage").trim().takeIf { it.startsWith("http") }
        val avatar = apiJson.optJSONObject("owner")?.optString("avatar_url")?.takeIf { it.startsWith("http") }
        val previewCard = "https://opengraph.githubassets.com/1/$owner/$repo".takeIf { owner.isNotBlank() && repo.isNotBlank() } ?: avatar
        val createdAt = apiJson.optString("created_at").trim().takeIf { it.isNotBlank() }

        val readmeText = listOf("README.md", "readme.md", "README.MD", "Readme.md")
            .firstNotNullOfOrNull { name ->
                fetchTextBounded(
                    httpClient,
                    "https://raw.githubusercontent.com/$owner/$repo/$defaultBranch/$name",
                    maxBytes = 256 * 1024
                )?.takeIf { it.isNotBlank() }
            }

        val stats = buildList {
            add("★ $stars")
            if (forks > 0) add("⑂ $forks")
            if (!lang.isNullOrBlank()) add(lang)
        }.joinToString(" • ")

        val md = buildString {
            appendLine("**$fullName** — $stats")
            if (!homepage.isNullOrBlank()) {
                appendLine("**Homepage:** [$homepage]($homepage)")
            }
            appendLine()
            if (!description.isNullOrBlank()) {
                appendLine("> $description")
                appendLine()
            }
            if (!readmeText.isNullOrBlank()) {
                appendLine(readmeText.trim())
            }
        }.trim().take(MAX_CLIP_MARKDOWN_CHARS)

        val summary = if (!description.isNullOrBlank()) "$stats — $description" else stats
        return ExtractedWebPage(
            title = fullName,
            description = summary.take(260),
            imageUrl = previewCard,
            author = owner,
            siteName = "GitHub",
            publishedIso = createdAt,
            markdown = md
        )
    }

    /**
     * Direct PDF URL parser: downloads bounded PDF, runs embedded text extraction + ML Kit OCR fallback.
     */
    fun extractPdfUrl(
        context: Context,
        httpClient: OkHttpClient,
        url: String,
        clipId: String
    ): ExtractedWebPage? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", OkHttpDownloader.DEFAULT_USER_AGENT)
                .header("Accept", "application/pdf,*/*;q=0.8")
                .get()
                .build()
            (WebClipperEngine.executeSafeRequest(req, client = httpClient) ?: return null).use { resp ->
                if (!resp.isSuccessful) return null
                val ct = resp.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                if (ct.isNotEmpty() && !ct.contains("pdf") && !ct.contains("octet-stream")) {
                    return null
                }
                val body = resp.body ?: return null
                val out = java.io.ByteArrayOutputStream()
                body.byteStream().use { input ->
                    val buf = ByteArray(8192)
                    var total = 0
                    while (total < MAX_PDF_DOWNLOAD_BYTES) {
                        val r = input.read(buf, 0, min(buf.size, MAX_PDF_DOWNLOAD_BYTES - total))
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        total += r
                    }
                }
                val dispName = parseContentDispositionFileName(resp.header("Content-Disposition"))
                extractPdfFromBytes(context, out.toByteArray(), url, clipId, dispName)
            }
        }.getOrNull()
    }

    /**
     * Persists a downloaded PDF payload into `clips/assets/<clipId>/` and extracts readable text
     * via [FileContentSearchEngine.extractPdfText] with [PdfOcrExtractor] fallback for scanned PDFs.
     * Supports both `.pdf` URLs and extensionless PDFs (e.g. `arxiv.org/pdf/2401.12345`).
     */
    fun extractPdfFromBytes(
        context: Context,
        bytes: ByteArray,
        url: String,
        clipId: String,
        suggestedFileName: String? = null
    ): ExtractedWebPage? {
        if (bytes.size < 16) return null
        return runCatching {
            val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/assets/$clipId").apply { mkdirs() }
            val rawName = suggestedFileName?.takeIf { it.isNotBlank() }
                ?: url.substringBefore('?').substringBefore('#').substringAfterLast('/').ifBlank { "document.pdf" }
            val safeName = rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_").let {
                if (it.endsWith(".pdf", ignoreCase = true)) it else "$it.pdf"
            }
            val pdfFile = File(assetsDir, safeName)
            pdfFile.writeBytes(bytes)

            var extractedText = FileContentSearchEngine.extractPdfText(pdfFile).trim()
            if (extractedText.length < PdfOcrExtractor.MIN_EMBEDDED_TEXT_CHARS) {
                val ocrText = PdfOcrExtractor.extractTextFromScannedPdf(context, pdfFile, maxPages = 8)
                if (ocrText.length > extractedText.length) {
                    extractedText = ocrText
                }
            }
            val title = safeName.removeSuffix(".pdf").replace('_', ' ').replace('-', ' ').trim()
            val md = buildString {
                appendLine("**PDF Document** — [Open Original PDF]($url)")
                appendLine()
                if (extractedText.isNotBlank()) {
                    appendLine(extractedText)
                } else {
                    appendLine("_PDF downloaded locally (${pdfFile.length() / 1024} KB). No extractable text layer was detected._")
                }
            }.trim().take(MAX_CLIP_MARKDOWN_CHARS)

            val pdfThumbPath = renderPdfFirstPageThumbnail(pdfFile, File(assetsDir, "thumb_pdf.jpg"))
            ExtractedWebPage(
                title = title.ifBlank { "PDF Document" },
                description = extractedText.replace(Regex("\\s+"), " ").take(220).ifBlank { "Saved PDF document" },
                imageUrl = pdfThumbPath,
                author = null,
                siteName = WebClipperEngine.extractDomain(url),
                publishedIso = null,
                markdown = md
            )
        }.getOrNull()
    }

    private fun renderPdfFirstPageThumbnail(pdfFile: File, outFile: File): String? {
        return runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return@runCatching null
                    renderer.openPage(0).use { page ->
                        val targetWidth = 640
                        val scale = targetWidth.toFloat() / max(1, page.width)
                        val targetHeight = max(1, (page.height * scale).toInt()).coerceAtMost(1280)
                        val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bmp)
                        canvas.drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { out ->
                            bmp.compress(Bitmap.CompressFormat.JPEG, 84, out)
                        }
                        bmp.recycle()
                        if (outFile.exists() && outFile.length() > 512L) outFile.absolutePath else {
                            outFile.delete()
                            null
                        }
                    }
                }
            }
        }.getOrNull()
    }

    internal fun parseContentDispositionFileName(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val match = Regex("filename\\*?=(?:UTF-8''|\")?([^\";\\r\\n]+)", RegexOption.IGNORE_CASE).find(header)
        return match?.groupValues?.getOrNull(1)?.trim()?.trim('"')?.takeIf { it.isNotBlank() }
    }

    // -------------------------------------------------------------------------
    // 2. True Jsoup DOM Readability + Markdown Converter
    // -------------------------------------------------------------------------

    fun extractArticleWithJsoup(html: String, baseUrl: String? = null): ExtractedWebPage {
        val doc = Jsoup.parse(html, baseUrl.orEmpty())
        val jsonLd = extractJsonLdMetadata(doc)

        val title = firstNonBlank(
            metaContent(doc, "property", "og:title"),
            metaContent(doc, "name", "twitter:title"),
            jsonLd.title,
            doc.selectFirst("h1")?.text()?.trim(),
            doc.title().trim()
        )
        val description = firstNonBlank(
            metaContent(doc, "property", "og:description"),
            metaContent(doc, "name", "twitter:description"),
            metaContent(doc, "name", "description"),
            jsonLd.description
        )
        val rawImage = firstNonBlank(
            metaContent(doc, "property", "og:image:secure_url"),
            metaContent(doc, "property", "og:image"),
            metaContent(doc, "property", "og:image:url"),
            metaContent(doc, "name", "og:image"),
            metaContent(doc, "name", "twitter:image"),
            metaContent(doc, "name", "twitter:image:src"),
            metaContent(doc, "property", "twitter:image"),
            metaContent(doc, "itemprop", "image"),
            doc.selectFirst("link[rel=image_src]")?.attr("href")?.trim()?.takeIf { it.isNotBlank() },
            jsonLd.imageUrl
        )
        var imageUrl = resolveUrl(baseUrl, rawImage)
        val author = firstNonBlank(
            metaContent(doc, "name", "author"),
            metaContent(doc, "property", "article:author"),
            metaContent(doc, "name", "twitter:creator"),
            jsonLd.author
        )
        val siteName = firstNonBlank(
            metaContent(doc, "property", "og:site_name"),
            jsonLd.siteName
        )
        val publishedIso = firstNonBlank(
            metaContent(doc, "property", "article:published_time"),
            metaContent(doc, "name", "pubdate"),
            metaContent(doc, "name", "publishdate"),
            metaContent(doc, "name", "date"),
            doc.selectFirst("time[datetime]")?.attr("datetime")?.trim(),
            jsonLd.publishedIso
        )

        val domain = WebClipperEngine.extractDomain(baseUrl)
        val workDoc = doc.clone()

        // Site-specific DOM cleanup for Wikipedia & StackExchange
        if (domain.contains("wikipedia.org")) {
            workDoc.select(".mw-editsection, .navbox, .vertical-navbox, .reflist, .sistersitebox, .metadata, sup.reference, .hatnote, #toc, .toc").remove()
        }
        val stackExchangeMd = if (isStackExchangeDomain(domain)) {
            extractStackExchangeMarkdown(workDoc, baseUrl)
        } else {
            null
        }

        val markdown = if (!stackExchangeMd.isNullOrBlank()) {
            stackExchangeMd
        } else {
            pruneNoise(workDoc)
            val contentRoot = selectBestContentRoot(workDoc)
            if (imageUrl.isNullOrBlank()) {
                imageUrl = extractHeroImageFromElement(contentRoot, baseUrl)
            }
            val rawMd = renderElementToMarkdown(contentRoot, baseUrl)
            normalizeMarkdownSpacing(rawMd)
        }.take(MAX_CLIP_MARKDOWN_CHARS)

        val fallbackDesc = description ?: markdown
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.length > 40 && !it.startsWith("#") && !it.startsWith("![") && !it.startsWith("```") }
            ?.take(220)

        return ExtractedWebPage(
            title = title,
            description = fallbackDesc,
            imageUrl = imageUrl,
            author = author,
            siteName = siteName,
            publishedIso = publishedIso,
            markdown = markdown
        )
    }

    private fun extractHeroImageFromElement(root: Element, baseUrl: String?): String? {
        for (img in root.select("img").take(20)) {
            val pictureSource = img.parent()
                ?.takeIf { it.tagName().equals("picture", ignoreCase = true) }
                ?.select("source")
                ?.firstNotNullOfOrNull { s ->
                    parseFirstSrcsetUrl(s.attr("srcset")) ?: parseFirstSrcsetUrl(s.attr("data-srcset"))
                }
            val rawSrc = firstNonBlank(
                img.attr("data-src"),
                img.attr("data-original"),
                img.attr("data-lazy-src"),
                pictureSource,
                parseFirstSrcsetUrl(img.attr("srcset")),
                parseFirstSrcsetUrl(img.attr("data-srcset")),
                img.attr("src")
            ) ?: continue
            val resolved = resolveUrl(baseUrl, rawSrc) ?: continue
            if (!resolved.startsWith("http://", true) && !resolved.startsWith("https://", true)) continue
            val lower = resolved.lowercase(Locale.ROOT)
            if (lower.substringBefore('?').endsWith(".svg")) continue
            if (listOf("favicon", "sprite", "pixel", "1x1", "avatar", "badge", "emoji", "/icons/").any { lower.contains(it) }) {
                continue
            }
            val w = img.attr("width").filter { it.isDigit() }.toIntOrNull()
            val h = img.attr("height").filter { it.isDigit() }.toIntOrNull()
            if ((w != null && w < 120) || (h != null && h < 80)) continue
            return resolved
        }
        return null
    }

    private fun isStackExchangeDomain(domain: String): Boolean {
        return domain == "stackoverflow.com" ||
            domain == "superuser.com" ||
            domain == "serverfault.com" ||
            domain == "askubuntu.com" ||
            domain.endsWith(".stackexchange.com")
    }

    private fun extractStackExchangeMarkdown(doc: Document, baseUrl: String?): String? {
        val questionBody = doc.selectFirst("#question .js-post-body, .question .s-prose") ?: return null
        val sb = StringBuilder()
        sb.appendLine("## Question")
        sb.appendLine()
        sb.appendLine(normalizeMarkdownSpacing(renderElementToMarkdown(questionBody, baseUrl)))
        val answers = doc.select("#answers .answer")
        if (answers.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("## Top Answers")
            answers.take(3).forEachIndexed { idx, ans ->
                val isAccepted = ans.hasClass("accepted-answer")
                val votes = ans.selectFirst(".js-vote-count")?.text()?.trim().orEmpty()
                val ansBody = ans.selectFirst(".js-post-body, .s-prose") ?: return@forEachIndexed
                val badge = buildString {
                    append("### Answer ${idx + 1}")
                    if (isAccepted) append(" ✓ Accepted")
                    if (votes.isNotBlank()) append(" ($votes votes)")
                }
                sb.appendLine()
                sb.appendLine(badge)
                sb.appendLine()
                sb.appendLine(normalizeMarkdownSpacing(renderElementToMarkdown(ansBody, baseUrl)))
            }
        }
        return sb.toString().trim().takeIf { it.length > 60 }
    }

    private fun pruneNoise(doc: Document) {
        doc.select(
            "script, style, noscript, template, svg, canvas, iframe, nav, footer, aside, form, button, input, select, textarea, dialog, " +
                "[role=navigation], [role=banner], [role=contentinfo], [role=complementary], [aria-hidden=true], [hidden]"
        ).remove()

        // Remove obvious ad/cookie/share/comment blocks without deleting the main article
        val candidates = doc.select("div, section, ul, ol")
        for (el in candidates) {
            if (el.parent() == null) continue
            val idClass = "${el.id()} ${el.className()}"
            if (idClass.isBlank()) continue
            if (NEGATIVE_HINT_REGEX.containsMatchIn(idClass) && !POSITIVE_HINT_REGEX.containsMatchIn(idClass)) {
                val textLen = el.text().length
                val pCount = el.select("p").size
                if (textLen < 600 || pCount <= 1) {
                    el.remove()
                }
            }
        }
    }

    private fun selectBestContentRoot(doc: Document): Element {
        val body = doc.body() ?: return doc
        val candidates = LinkedHashSet<Element>()
        candidates.addAll(body.select("article, main, [role=main], .post-content, .article-content, .entry-content, #mw-content-text, #content"))
        body.select("p").forEach { p ->
            if (p.text().length >= 40) {
                p.parent()?.let { candidates.add(it) }
                p.parent()?.parent()?.let { candidates.add(it) }
            }
        }
        if (candidates.isEmpty()) return body

        var best: Element = body
        var bestScore = Double.NEGATIVE_INFINITY
        for (el in candidates) {
            if (el.tagName().equals("body", ignoreCase = true) || el.tagName().equals("html", ignoreCase = true)) continue
            val text = el.text().trim()
            if (text.length < 80) continue
            val linkTextLen = el.select("a").sumOf { it.text().length }
            val linkDensity = linkTextLen.toDouble() / max(1, text.length).toDouble()
            if (linkDensity > 0.65) continue

            val pCount = el.select("p").count { it.text().trim().length >= 25 }
            val commaCount = text.count { it == ',' }
            val codeBonus = el.select("pre").size * 35.0
            val idClass = "${el.id()} ${el.className()}"
            var score = min(text.length.toDouble(), 15_000.0) * 0.08 + pCount * 22.0 + commaCount * 1.5 + codeBonus
            if (el.tagName().equals("article", ignoreCase = true) || el.tagName().equals("main", ignoreCase = true)) {
                score += 60.0
            }
            if (POSITIVE_HINT_REGEX.containsMatchIn(idClass)) score += 40.0
            if (NEGATIVE_HINT_REGEX.containsMatchIn(idClass)) score -= 50.0
            score *= (1.0 - linkDensity * 0.7)

            if (score > bestScore) {
                bestScore = score
                best = el
            }
        }
        return best
    }

    private fun renderElementToMarkdown(root: Element, baseUrl: String?): String {
        val sb = StringBuilder(4096)
        renderNodes(root.childNodes(), sb, baseUrl, listDepth = 0)
        return sb.toString()
    }

    private fun renderNodes(
        nodes: List<Node>,
        sb: StringBuilder,
        baseUrl: String?,
        listDepth: Int
    ) {
        for (node in nodes) {
            when (node) {
                is TextNode -> {
                    val t = node.text().replace(Regex("[ \\t\\r\\n]+"), " ")
                    if (t.isNotBlank()) {
                        sb.append(t)
                    } else if (t == " " && sb.isNotEmpty() && !sb.last().isWhitespace()) {
                        sb.append(' ')
                    }
                }
                is Element -> renderElement(node, sb, baseUrl, listDepth)
            }
        }
    }

    private fun renderElement(
        el: Element,
        sb: StringBuilder,
        baseUrl: String?,
        listDepth: Int
    ) {
        when (val tag = el.tagName().lowercase(Locale.ROOT)) {
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                val level = tag[1].digitToInt().coerceIn(1, 6)
                val text = renderInline(el, baseUrl).trim()
                if (text.isNotEmpty()) {
                    ensureBlankLine(sb)
                    sb.append("#".repeat(level)).append(' ').append(text)
                    ensureBlankLine(sb)
                }
            }
            "p" -> {
                val text = renderInline(el, baseUrl).trim()
                if (text.isNotEmpty()) {
                    ensureBlankLine(sb)
                    sb.append(text)
                    ensureBlankLine(sb)
                }
            }
            "br" -> sb.append("  \n")
            "hr" -> {
                ensureBlankLine(sb)
                sb.append("---")
                ensureBlankLine(sb)
            }
            "pre" -> {
                val codeEl = el.selectFirst("code")
                val lang = extractCodeLanguage(codeEl ?: el)
                val rawCode = (codeEl ?: el).wholeText()
                    .replace("\r\n", "\n")
                    .trimEnd()
                    .trimStart('\n')
                if (rawCode.isNotBlank()) {
                    ensureBlankLine(sb)
                    sb.append("```").append(lang).append('\n')
                    sb.append(rawCode).append('\n')
                    sb.append("```")
                    ensureBlankLine(sb)
                }
            }
            "blockquote" -> {
                val inner = normalizeMarkdownSpacing(renderElementToMarkdown(el, baseUrl))
                if (inner.isNotBlank()) {
                    ensureBlankLine(sb)
                    inner.lines().forEach { line ->
                        sb.append("> ").append(line).append('\n')
                    }
                    ensureBlankLine(sb)
                }
            }
            "ul", "ol" -> {
                val ordered = tag == "ol"
                if (listDepth == 0) ensureBlankLine(sb) else if (sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                var itemNum = el.attr("start").toIntOrNull() ?: 1
                for (child in el.children()) {
                    if (!child.tagName().equals("li", ignoreCase = true)) continue
                    val indent = "  ".repeat(listDepth)
                    val bullet = if (ordered) "${itemNum++}. " else "- "
                    val itemText = buildListItemText(child, baseUrl, listDepth)
                    if (itemText.isNotBlank()) {
                        sb.append(indent).append(bullet).append(itemText).append('\n')
                    }
                }
                if (listDepth == 0) ensureBlankLine(sb)
            }
            "figure" -> {
                val imgs = el.select("img")
                val caption = el.selectFirst("figcaption")?.text()?.trim().orEmpty()
                if (imgs.isNotEmpty()) {
                    var emittedAny = false
                    for (img in imgs) {
                        val imgMd = renderImage(img, baseUrl, fallbackAlt = if (imgs.size == 1) caption else "")
                        if (imgMd.isNotBlank()) {
                            ensureBlankLine(sb)
                            sb.append(imgMd)
                            emittedAny = true
                        }
                    }
                    if (emittedAny) {
                        if (caption.isNotBlank()) {
                            sb.append("\n*").append(caption).append('*')
                        }
                        ensureBlankLine(sb)
                    }
                } else {
                    renderNodes(el.childNodes(), sb, baseUrl, listDepth)
                }
            }
            "picture" -> {
                val img = el.selectFirst("img")
                val imgMd = if (img != null) {
                    renderImage(img, baseUrl)
                } else {
                    val srcUrl = el.select("source").firstNotNullOfOrNull { s ->
                        parseFirstSrcsetUrl(s.attr("srcset")) ?: parseFirstSrcsetUrl(s.attr("data-srcset"))
                    }
                    val abs = resolveUrl(baseUrl, srcUrl)
                    if (abs != null && (abs.startsWith("http://", true) || abs.startsWith("https://", true))) {
                        "![image]($abs)"
                    } else ""
                }
                if (imgMd.isNotBlank()) {
                    ensureBlankLine(sb)
                    sb.append(imgMd)
                    ensureBlankLine(sb)
                }
            }
            "img" -> {
                val imgMd = renderImage(el, baseUrl)
                if (imgMd.isNotBlank()) {
                    ensureBlankLine(sb)
                    sb.append(imgMd)
                    ensureBlankLine(sb)
                }
            }
            "table" -> {
                val tableMd = renderTable(el, baseUrl)
                if (tableMd.isNotBlank()) {
                    ensureBlankLine(sb)
                    sb.append(tableMd)
                    ensureBlankLine(sb)
                }
            }
            "a", "strong", "b", "em", "i", "code", "del", "s", "mark", "span" -> {
                sb.append(renderInline(el, baseUrl))
            }
            "div", "section", "article", "main", "header", "dl", "dd", "dt" -> {
                val hasBlockChildren = el.children().any {
                    it.tagName().lowercase(Locale.ROOT) in setOf(
                        "p", "div", "section", "article", "h1", "h2", "h3", "h4", "h5", "h6",
                        "ul", "ol", "pre", "blockquote", "table", "figure", "hr"
                    )
                }
                if (hasBlockChildren) {
                    renderNodes(el.childNodes(), sb, baseUrl, listDepth)
                } else {
                    val inline = renderInline(el, baseUrl).trim()
                    if (inline.isNotEmpty()) {
                        ensureBlankLine(sb)
                        sb.append(inline)
                        ensureBlankLine(sb)
                    }
                }
            }
            else -> renderNodes(el.childNodes(), sb, baseUrl, listDepth)
        }
    }

    private fun buildListItemText(li: Element, baseUrl: String?, listDepth: Int): String {
        val inlineSb = StringBuilder()
        val nestedSb = StringBuilder()
        for (child in li.childNodes()) {
            if (child is Element && (child.tagName().equals("ul", true) || child.tagName().equals("ol", true))) {
                renderElement(child, nestedSb, baseUrl, listDepth + 1)
            } else if (child is Element) {
                inlineSb.append(renderInline(child, baseUrl))
            } else if (child is TextNode) {
                inlineSb.append(child.text().replace(Regex("[ \\t\\r\\n]+"), " "))
            }
        }
        val main = inlineSb.toString().replace(Regex("[ \\t]+"), " ").trim()
        val nested = nestedSb.toString().trimEnd()
        return if (nested.isNotBlank()) "$main\n$nested" else main
    }

    private fun renderInline(el: Element, baseUrl: String?): String {
        return when (val tag = el.tagName().lowercase(Locale.ROOT)) {
            "br" -> "  \n"
            "img" -> renderImage(el, baseUrl)
            "code" -> {
                val code = el.text().trim()
                if (code.isNotEmpty()) "`${code.replace("`", "\\`")}`" else ""
            }
            "a" -> {
                val href = resolveUrl(baseUrl, el.attr("href"))
                val inner = renderInlineChildren(el, baseUrl).trim()
                when {
                    inner.isEmpty() -> ""
                    !href.isNullOrBlank() && (href.startsWith("http://", true) || href.startsWith("https://", true)) ->
                        "[$inner]($href)"
                    else -> inner
                }
            }
            "strong", "b" -> {
                val inner = renderInlineChildren(el, baseUrl).trim()
                if (inner.isNotEmpty()) "**$inner**" else ""
            }
            "em", "i" -> {
                val inner = renderInlineChildren(el, baseUrl).trim()
                if (inner.isNotEmpty()) "*$inner*" else ""
            }
            "del", "s" -> {
                val inner = renderInlineChildren(el, baseUrl).trim()
                if (inner.isNotEmpty()) "~~$inner~~" else ""
            }
            "mark" -> {
                val inner = renderInlineChildren(el, baseUrl).trim()
                if (inner.isNotEmpty()) "==$inner==" else ""
            }
            else -> renderInlineChildren(el, baseUrl)
        }
    }

    private fun renderInlineChildren(el: Element, baseUrl: String?): String {
        val sb = StringBuilder()
        for (child in el.childNodes()) {
            when (child) {
                is TextNode -> sb.append(child.text().replace(Regex("[ \\t\\r\\n]+"), " "))
                is Element -> sb.append(renderInline(child, baseUrl))
            }
        }
        return sb.toString()
    }

    private fun renderImage(img: Element, baseUrl: String?, fallbackAlt: String = ""): String {
        val w = img.attr("width").toIntOrNull()
        val h = img.attr("height").toIntOrNull()
        if ((w != null && w in 1..24) || (h != null && h in 1..24)) return ""

        val pictureSource = img.parent()
            ?.takeIf { it.tagName().equals("picture", ignoreCase = true) }
            ?.select("source")
            ?.firstNotNullOfOrNull { s ->
                parseFirstSrcsetUrl(s.attr("srcset")) ?: parseFirstSrcsetUrl(s.attr("data-srcset"))
            }
        val rawSrc = firstNonBlank(
            img.attr("data-src"),
            img.attr("data-original"),
            img.attr("data-lazy-src"),
            pictureSource,
            parseFirstSrcsetUrl(img.attr("srcset")),
            parseFirstSrcsetUrl(img.attr("data-srcset")),
            img.attr("src")
        ) ?: return ""

        if (rawSrc.startsWith("data:", ignoreCase = true)) return ""
        val abs = resolveUrl(baseUrl, rawSrc) ?: return ""
        if (!abs.startsWith("http://", true) && !abs.startsWith("https://", true)) return ""
        val alt = firstNonBlank(img.attr("alt"), fallbackAlt, "image")!!
            .replace("[", "")
            .replace("]", "")
            .replace("\n", " ")
            .trim()
        return "![$alt]($abs)"
    }

    private fun renderTable(table: Element, baseUrl: String?): String {
        val rows = table.select("tr")
        if (rows.isEmpty()) return ""
        val matrix = rows.mapNotNull { tr ->
            val cells = tr.select("> th, > td").map { cell ->
                renderInline(cell, baseUrl)
                    .replace("|", "\\|")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }
            if (cells.isEmpty() || cells.all { it.isBlank() }) null else cells
        }
        if (matrix.isEmpty()) return ""
        val colCount = matrix.maxOf { it.size }.coerceAtMost(8)
        if (colCount <= 0) return ""

        fun formatRow(cells: List<String>): String {
            val padded = (0 until colCount).map { cells.getOrElse(it) { "" } }
            return "| ${padded.joinToString(" | ")} |"
        }

        val sb = StringBuilder()
        sb.appendLine(formatRow(matrix.first()))
        sb.appendLine("| ${(0 until colCount).joinToString(" | ") { "---" }} |")
        matrix.drop(1).forEach { row ->
            sb.appendLine(formatRow(row))
        }
        return sb.toString().trimEnd()
    }

    private fun extractCodeLanguage(el: Element): String {
        val classes = "${el.className()} ${el.parent()?.className().orEmpty()}"
        val match = Regex("""(?:language|lang)-([a-zA-Z0-9_+#.-]+)""").find(classes)
        return match?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()
    }

    private fun normalizeMarkdownSpacing(raw: String): String {
        val normalized = raw.replace("\r\n", "\n")
        val out = ArrayList<String>()
        var inCodeBlock = false
        var blankRun = 0
        for (line in normalized.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) {
                inCodeBlock = !inCodeBlock
                blankRun = 0
                out.add(trimmed)
                continue
            }
            if (inCodeBlock) {
                // Preserve exact code indentation & internal blank lines!
                out.add(line.trimEnd())
            } else if (trimmed.isEmpty()) {
                if (blankRun == 0 && out.isNotEmpty()) {
                    out.add("")
                }
                blankRun++
            } else {
                blankRun = 0
                out.add(line.trimEnd())
            }
        }
        return out.joinToString("\n").trim()
    }

    private fun ensureBlankLine(sb: StringBuilder) {
        if (sb.isEmpty()) return
        when {
            sb.endsWith("\n\n") -> Unit
            sb.endsWith("\n") -> sb.append('\n')
            else -> sb.append("\n\n")
        }
    }

    // -------------------------------------------------------------------------
    // 3. JSON-LD & Meta extraction
    // -------------------------------------------------------------------------

    private data class JsonLdMeta(
        val title: String? = null,
        val description: String? = null,
        val author: String? = null,
        val imageUrl: String? = null,
        val siteName: String? = null,
        val publishedIso: String? = null
    )

    private fun extractJsonLdMetadata(doc: Document): JsonLdMeta {
        var title: String? = null
        var description: String? = null
        var author: String? = null
        var imageUrl: String? = null
        var siteName: String? = null
        var publishedIso: String? = null

        val scripts = doc.select("script[type=application/ld+json]")
        for (script in scripts) {
            val raw = script.data().trim()
            if (raw.isEmpty()) continue
            val objects = flattenJsonLd(raw)
            for (obj in objects) {
                if (title == null) {
                    title = firstNonBlank(obj.optString("headline"), obj.optString("name"))
                }
                if (description == null) {
                    description = obj.optString("description").trim().takeIf { it.isNotBlank() }
                }
                if (publishedIso == null) {
                    publishedIso = firstNonBlank(obj.optString("datePublished"), obj.optString("uploadDate"))
                }
                if (author == null) {
                    author = extractJsonLdAuthor(obj.opt("author"))
                }
                if (imageUrl == null) {
                    imageUrl = extractJsonLdImage(obj.opt("image"))
                }
                if (siteName == null) {
                    val pub = obj.optJSONObject("publisher")
                    siteName = pub?.optString("name")?.trim()?.takeIf { it.isNotBlank() }
                }
            }
        }
        return JsonLdMeta(title, description, author, imageUrl, siteName, publishedIso)
    }

    private fun flattenJsonLd(raw: String): List<JSONObject> {
        val result = ArrayList<JSONObject>()
        fun collect(any: Any?) {
            when (any) {
                is JSONObject -> {
                    result.add(any)
                    any.optJSONArray("@graph")?.let { collect(it) }
                }
                is JSONArray -> {
                    for (i in 0 until any.length()) collect(any.opt(i))
                }
            }
        }
        runCatching {
            val trimmed = raw.trim()
            if (trimmed.startsWith("[")) collect(JSONArray(trimmed))
            else if (trimmed.startsWith("{")) collect(JSONObject(trimmed))
        }
        return result
    }

    private fun extractJsonLdAuthor(any: Any?): String? = when (any) {
        is String -> any.trim().takeIf { it.isNotBlank() }
        is JSONObject -> any.optString("name").trim().takeIf { it.isNotBlank() }
        is JSONArray -> (0 until any.length()).firstNotNullOfOrNull { extractJsonLdAuthor(any.opt(it)) }
        else -> null
    }

    private fun extractJsonLdImage(any: Any?): String? = when (any) {
        is String -> any.trim().takeIf { it.startsWith("http") }
        is JSONObject -> any.optString("url").trim().takeIf { it.startsWith("http") }
        is JSONArray -> (0 until any.length()).firstNotNullOfOrNull { extractJsonLdImage(any.opt(it)) }
        else -> null
    }

    private fun metaContent(doc: Document, attrName: String, attrValue: String): String? {
        return doc.selectFirst("meta[$attrName=\"$attrValue\"]")
            ?.attr("content")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    // -------------------------------------------------------------------------
    // 4. Offline Image Caching (obsidian-readitlater style)
    // -------------------------------------------------------------------------

    data class OfflineImageCacheResult(
        val thumbnailPathOrUrl: String?,
        val markdown: String,
        val thumbnailCachedLocally: Boolean = false
    )

    fun cacheClipImagesLocally(
        context: Context,
        httpClient: OkHttpClient,
        clipId: String,
        thumbnailUrl: String?,
        markdown: String,
        refererUrl: String? = null
    ): OfflineImageCacheResult {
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
                    val hash = sha1Hex(remoteUrl).take(12)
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
        return OfflineImageCacheResult(
            thumbnailPathOrUrl = finalThumb,
            markdown = rewrittenMd,
            thumbnailCachedLocally = thumbnailCachedLocally
        )
    }

    // -------------------------------------------------------------------------
    // 5. Lossless Highlight & Personal Note Preservation + Parsing
    // -------------------------------------------------------------------------

    const val USER_HIGHLIGHTS_MARKER = "<!-- emre-user-highlights -->"
    const val USER_NOTES_MARKER = "<!-- emre-user-notes -->"

    private data class SectionBounds(val startIdx: Int, val endIdx: Int, val hasMarker: Boolean)

    private fun isHighlightCalloutLine(line: String): Boolean {
        val t = line.trim()
        return t.startsWith("> [!") || t.startsWith("> ==")
    }

    private fun findUserSectionBounds(
        lines: List<String>,
        heading: String,
        marker: String,
        requireCalloutOnLegacyFallback: Boolean
    ): SectionBounds? {
        // 1. Prefer explicitly keyed marker so article headings named "## Highlights" or "## Personal Notes" never collide.
        val markerIdx = lines.indexOfLast { it.trim().equals(marker, ignoreCase = true) }
        if (markerIdx >= 0) {
            var headingIdx = markerIdx
            for (i in (markerIdx + 1) until minOf(lines.size, markerIdx + 4)) {
                val t = lines[i].trim()
                if (t.isEmpty()) continue
                if (t.equals("## $heading", ignoreCase = true)) {
                    headingIdx = i
                }
                break
            }
            var endIdx = lines.size
            for (i in (headingIdx + 1) until lines.size) {
                val t = lines[i].trim()
                if (t.startsWith("## ") || t.equals(USER_HIGHLIGHTS_MARKER, ignoreCase = true) || t.equals(USER_NOTES_MARKER, ignoreCase = true)) {
                    endIdx = i
                    break
                }
            }
            return SectionBounds(startIdx = markerIdx, endIdx = endIdx, hasMarker = true)
        }

        // 2. Legacy fallback for notes created before markers existed: scan from the bottom up.
        val candidates = ArrayList<SectionBounds>()
        for (i in lines.indices) {
            if (lines[i].trim().equals("## $heading", ignoreCase = true)) {
                var endIdx = lines.size
                for (j in (i + 1) until lines.size) {
                    val t = lines[j].trim()
                    if (t.startsWith("## ") || t.equals(USER_HIGHLIGHTS_MARKER, ignoreCase = true) || t.equals(USER_NOTES_MARKER, ignoreCase = true)) {
                        endIdx = j
                        break
                    }
                }
                candidates.add(SectionBounds(startIdx = i, endIdx = endIdx, hasMarker = false))
            }
        }
        if (candidates.isEmpty()) return null
        if (requireCalloutOnLegacyFallback) {
            return candidates.lastOrNull { b ->
                lines.subList(b.startIdx + 1, b.endIdx).any(::isHighlightCalloutLine)
            }
        }
        return candidates.last()
    }

    private fun extractUserSection(
        body: String,
        heading: String,
        marker: String,
        requireCalloutOnLegacyFallback: Boolean
    ): String? {
        val lines = body.replace("\r\n", "\n").lines()
        val bounds = findUserSectionBounds(lines, heading, marker, requireCalloutOnLegacyFallback) ?: return null
        val content = lines.subList(bounds.startIdx, bounds.endIdx).joinToString("\n").trim()
        return if (bounds.hasMarker) content else "$marker\n$content"
    }

    private fun removeUserSection(
        body: String,
        heading: String,
        marker: String,
        requireCalloutOnLegacyFallback: Boolean
    ): String {
        val lines = body.replace("\r\n", "\n").lines()
        val bounds = findUserSectionBounds(lines, heading, marker, requireCalloutOnLegacyFallback) ?: return body
        val kept = lines.subList(0, bounds.startIdx) + lines.subList(bounds.endIdx, lines.size)
        return kept.joinToString("\n").replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    /**
     * Inserts a highlight block directly inside the keyed user `## Highlights` section
     * (before any following H2), upgrading legacy sections with [USER_HIGHLIGHTS_MARKER]
     * and never colliding with an article's own `## Highlights` heading.
     */
    fun insertHighlightIntoBody(
        body: String,
        highlightText: String,
        note: String? = null,
        color: String = "yellow"
    ): String {
        val clean = highlightText.trim()
        if (clean.isEmpty()) return body
        val safeColor = color.lowercase(Locale.ROOT).takeIf { it in setOf("yellow", "green", "blue", "pink") } ?: "yellow"
        val cleanNote = note?.trim().orEmpty()
        val entryLines = buildList {
            add("> [!$safeColor] ==$clean==")
            if (cleanNote.isNotEmpty()) {
                add("> Note: $cleanNote")
            }
        }

        val normalized = body.replace("\r\n", "\n")
        val lines = normalized.lines()
        val bounds = findUserSectionBounds(lines, "Highlights", USER_HIGHLIGHTS_MARKER, requireCalloutOnLegacyFallback = true)
            ?: return buildString {
                append(normalized.trimEnd())
                if (isNotEmpty()) append("\n\n")
                append(USER_HIGHLIGHTS_MARKER)
                append("\n## Highlights\n\n")
                entryLines.forEach { appendLine(it) }
            }.trimEnd() + "\n"

        val before = lines.subList(0, bounds.startIdx).toMutableList()
        val section = lines.subList(bounds.startIdx, bounds.endIdx).toMutableList()
        val after = lines.subList(bounds.endIdx, lines.size)

        while (section.isNotEmpty() && section.last().isBlank()) {
            section.removeAt(section.lastIndex)
        }
        if (!bounds.hasMarker) {
            section.add(0, USER_HIGHLIGHTS_MARKER)
        }
        section.add("")
        section.addAll(entryLines)

        val rebuilt = buildString {
            val beforeText = before.joinToString("\n").trimEnd()
            if (beforeText.isNotEmpty()) {
                append(beforeText)
                append("\n\n")
            }
            append(section.joinToString("\n").trimEnd())
            val afterText = after.joinToString("\n").trimStart()
            if (afterText.isNotEmpty()) {
                append("\n\n")
                append(afterText)
            }
            append("\n")
        }
        return rebuilt
    }

    fun extractUserAnnotations(body: String): PreservedUserAnnotations {
        val personalNotes = extractUserSection(body, "Personal Notes", USER_NOTES_MARKER, requireCalloutOnLegacyFallback = false)
        val highlights = extractUserSection(body, "Highlights", USER_HIGHLIGHTS_MARKER, requireCalloutOnLegacyFallback = true)
        return PreservedUserAnnotations(
            personalNotesSection = personalNotes,
            highlightsSection = highlights
        )
    }

    fun mergeUserAnnotations(freshBody: String, preserved: PreservedUserAnnotations?): String {
        if (preserved == null) return freshBody
        var result = freshBody.trimEnd()
        if (!preserved.personalNotesSection.isNullOrBlank() && !result.contains(USER_NOTES_MARKER, ignoreCase = true)) {
            val section = preserved.personalNotesSection.trim()
            val tagged = if (section.startsWith(USER_NOTES_MARKER, ignoreCase = true)) section else "$USER_NOTES_MARKER\n$section"
            result = "$result\n\n$tagged"
        }
        if (!preserved.highlightsSection.isNullOrBlank() && !result.contains(USER_HIGHLIGHTS_MARKER, ignoreCase = true)) {
            val section = preserved.highlightsSection.trim()
            val tagged = if (section.startsWith(USER_HIGHLIGHTS_MARKER, ignoreCase = true)) section else "$USER_HIGHLIGHTS_MARKER\n$section"
            result = "$result\n\n$tagged"
        }
        return result
    }

    fun parseHighlightsFromBody(
        body: String,
        clipFile: File? = null,
        clipTitle: String = "",
        clipDomain: String = "",
        clipUrl: String? = null
    ): List<ClipHighlight> {
        val section = extractUserSection(body, "Highlights", USER_HIGHLIGHTS_MARKER, requireCalloutOnLegacyFallback = true)
            ?: return emptyList()
        val results = ArrayList<ClipHighlight>()
        val lines = section.lines()
            .dropWhile { it.trim().equals(USER_HIGHLIGHTS_MARKER, ignoreCase = true) || it.trim().isEmpty() }
            .let { if (it.firstOrNull()?.trim()?.equals("## Highlights", ignoreCase = true) == true) it.drop(1) else it }
        var i = 0
        while (i < lines.size) {
            val trimmed = lines[i].trim()
            if (trimmed.startsWith("> ")) {
                var content = trimmed.removePrefix("> ").trim()
                var color = "yellow"
                val colorTagMatch = Regex("""^\[!(yellow|green|blue|pink)\]\s*(.*)$""", RegexOption.IGNORE_CASE)
                    .find(content)
                if (colorTagMatch != null) {
                    color = colorTagMatch.groupValues[1].lowercase(Locale.ROOT)
                    content = colorTagMatch.groupValues[2].trim()
                }
                val cleanText = content.removeSurrounding("==").trim()
                var note: String? = null
                if (i + 1 < lines.size) {
                    val nextTrim = lines[i + 1].trim()
                    if (nextTrim.startsWith("> Note:", ignoreCase = true)) {
                        note = nextTrim.substringAfter(":").trim().takeIf { it.isNotEmpty() }
                        i++
                    } else if (nextTrim.startsWith("- Note:", ignoreCase = true)) {
                        note = nextTrim.substringAfter(":").trim().takeIf { it.isNotEmpty() }
                        i++
                    }
                }
                if (cleanText.isNotEmpty()) {
                    results.add(
                        ClipHighlight(
                            text = cleanText,
                            note = note,
                            color = color,
                            clipFile = clipFile,
                            clipTitle = clipTitle,
                            clipDomain = clipDomain,
                            clipUrl = clipUrl
                        )
                    )
                }
            }
            i++
        }
        return results
    }

    fun extractPersonalNoteText(body: String): String {
        val section = extractUserSection(body, "Personal Notes", USER_NOTES_MARKER, requireCalloutOnLegacyFallback = false) ?: return ""
        return section.lines()
            .dropWhile { it.trim().equals(USER_NOTES_MARKER, ignoreCase = true) || it.trim().isEmpty() }
            .let { if (it.firstOrNull()?.trim()?.equals("## Personal Notes", ignoreCase = true) == true) it.drop(1) else it }
            .joinToString("\n")
            .trim()
    }

    fun replacePersonalNoteInBody(body: String, newNote: String): String {
        val clean = newNote.trim()
        val stripped = removeUserSection(body, "Personal Notes", USER_NOTES_MARKER, requireCalloutOnLegacyFallback = false).trimEnd()
        if (clean.isEmpty()) return stripped
        val highlights = extractUserSection(stripped, "Highlights", USER_HIGHLIGHTS_MARKER, requireCalloutOnLegacyFallback = true)
        val withoutHighlights = if (highlights != null) {
            removeUserSection(stripped, "Highlights", USER_HIGHLIGHTS_MARKER, requireCalloutOnLegacyFallback = true).trimEnd()
        } else {
            stripped
        }
        return buildString {
            append(withoutHighlights)
            append("\n\n")
            append(USER_NOTES_MARKER)
            append("\n## Personal Notes\n\n")
            append(clean)
            if (!highlights.isNullOrBlank()) {
                append("\n\n")
                append(highlights.trim())
            }
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun fetchJsonObject(
        httpClient: OkHttpClient,
        url: String,
        accept: String = "application/json"
    ): JSONObject? {
        val text = fetchTextBounded(httpClient, url, accept = accept, maxBytes = 512 * 1024) ?: return null
        return runCatching { JSONObject(text) }.getOrNull()
    }

    private fun fetchTextBounded(
        httpClient: OkHttpClient,
        url: String,
        accept: String = "application/json,text/plain,*/*",
        maxBytes: Int = 512 * 1024
    ): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "EmreGallery-ReadItLater/2.0 (Android)")
                .header("Accept", accept)
                .get()
                .build()
            (WebClipperEngine.executeSafeRequest(req, client = httpClient) ?: return null).use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                val stream = body.byteStream()
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (total < maxBytes) {
                    val r = stream.read(buf, 0, min(buf.size, maxBytes - total))
                    if (r <= 0) break
                    out.write(buf, 0, r)
                    total += r
                }
                out.toString(Charsets.UTF_8.name())
            }
        }.getOrNull()
    }

    internal fun parseFirstSrcsetUrl(srcset: String): String? {
        if (srcset.isBlank()) return null
        // Parse srcset candidates without splitting on commas embedded inside CDN transform
        // paths (e.g. Cloudinary/Substack/Medium `w_800,f_auto,q_auto/photo.jpg 800w`).
        val candidates = ArrayList<String>()
        val trimmed = srcset.trim()
        var i = 0
        while (i < trimmed.length) {
            while (i < trimmed.length && (trimmed[i].isWhitespace() || trimmed[i] == ',')) i++
            if (i >= trimmed.length) break
            val urlStart = i
            while (i < trimmed.length && !trimmed[i].isWhitespace()) i++
            var rawUrl = trimmed.substring(urlStart, i)
            // Skip optional width/density descriptor (e.g., "800w", "2x") up to the next comma.
            while (i < trimmed.length && trimmed[i].isWhitespace()) i++
            if (i < trimmed.length && trimmed[i] != ',') {
                while (i < trimmed.length && trimmed[i] != ',') i++
            }
            if (i < trimmed.length && trimmed[i] == ',') i++
            rawUrl = rawUrl.trimEnd(',')
            if (rawUrl.isNotBlank() && !rawUrl.startsWith("data:", ignoreCase = true)) {
                candidates.add(rawUrl)
            }
        }
        return candidates.lastOrNull()
    }

    private fun resolveUrl(baseUrl: String?, candidate: String?): String? {
        val c = candidate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (c.startsWith("http://", true) || c.startsWith("https://", true)) return c
        if (c.startsWith("//")) return "https:$c"
        if (baseUrl.isNullOrBlank()) return null
        return runCatching { URI(baseUrl).resolve(c).toString() }.getOrNull()
    }

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }?.trim()

    private fun formatEpochSecondsIso(epochSeconds: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(epochSeconds * 1000L))
    }

    private fun sha1Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}

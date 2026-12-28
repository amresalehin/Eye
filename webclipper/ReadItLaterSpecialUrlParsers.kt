package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.core.storage.OkHttpDownloader
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

/**
 * Site-specific URL parsers (YouTube oEmbed, Reddit JSON, GitHub API/README, and direct PDF URLs).
 */
internal object ReadItLaterSpecialUrlParsers {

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
                ReadItLaterPdfParser.extractPdfUrl(context, httpClient, url, clipId)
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
        val json = ReadItLaterParserUtils.fetchJsonObject(httpClient, oembedUrl)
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
        val body = ReadItLaterParserUtils.fetchTextBounded(httpClient, jsonUrl, maxBytes = 1024 * 1024) ?: return null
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
            val publishedIso = if (createdUtc > 0L) ReadItLaterParserUtils.formatEpochSecondsIso(createdUtc) else null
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
            }.trim().take(ReadItLaterParserUtils.MAX_CLIP_MARKDOWN_CHARS)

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
        val apiJson = ReadItLaterParserUtils.fetchJsonObject(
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
                ReadItLaterParserUtils.fetchTextBounded(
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
        }.trim().take(ReadItLaterParserUtils.MAX_CLIP_MARKDOWN_CHARS)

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
}

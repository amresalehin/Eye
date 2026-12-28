package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec

internal object WebClipperExternalEnricher : WebClipperExternalEnrichmentContract {

    override suspend fun lookupWaybackSnapshot(url: String): WaybackLookupResult = withContext(Dispatchers.IO) {
        val saveUrl = "https://web.archive.org/save/$url"
        runCatching {
            val encoded = URLEncoder.encode(url, "UTF-8")
            val req = Request.Builder()
                .url("https://archive.org/wayback/available?url=$encoded")
                .header("User-Agent", "EmreGallery-WebClipper/1.0")
                .build()
            (WebClipperNetworkGuard.executeSafeRequest(req) ?: return@withContext WaybackLookupResult(false, null, null, saveUrl)).use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext WaybackLookupResult(false, null, null, saveUrl)
                }
                val body = resp.body?.string().orEmpty()
                val closest = JSONObject(body)
                    .optJSONObject("archived_snapshots")
                    ?.optJSONObject("closest")
                val available = closest?.optBoolean("available", false) == true
                val snapUrl = closest?.optString("url")?.trim()?.takeIf { it.isNotBlank() }
                val ts = closest?.optString("timestamp")?.trim()?.takeIf { it.isNotBlank() }
                WaybackLookupResult(
                    available = available && snapUrl != null,
                    snapshotUrl = snapUrl,
                    timestamp = ts,
                    saveUrl = saveUrl
                )
            }
        }.getOrElse {
            WaybackLookupResult(false, null, null, saveUrl)
        }
    }

    private val NON_REPO_GITHUB_OWNERS = setOf(
        "settings", "explore", "notifications", "marketplace", "topics",
        "search", "login", "signup", "orgs", "features", "pricing",
        "sponsors", "trending", "collections", "events", "issues", "pulls"
    )

    override fun extractGitHubRepoSlug(url: String?): Pair<String, String>? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            val uri = URI(url.trim())
            val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return null
            if (host != "github.com") return null
            val parts = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
            if (parts.size < 2) return null
            val owner = parts[0]
            val repoName = parts[1].removeSuffix(".git")
            if (owner.lowercase(Locale.ROOT) in NON_REPO_GITHUB_OWNERS) return null
            if (owner.isBlank() || repoName.isBlank()) return null
            owner to repoName
        }.getOrNull()
    }

    override suspend fun enrichGitHubRepoClip(context: Context, record: WebClipRecord): GitHubRepoMetadata? = withContext(Dispatchers.IO) {
        val (owner, repoName) = extractGitHubRepoSlug(record.url) ?: return@withContext null
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repoName")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "EmreGallery-WebClipper/1.0")
                .build()
            (WebClipperNetworkGuard.executeSafeRequest(req) ?: return@withContext null).use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val json = JSONObject(resp.body?.string().orEmpty())
                val fullName = json.optString("full_name", "$owner/$repoName")
                val desc = json.optString("description").trim().takeIf { it.isNotBlank() && it != "null" }
                val stars = json.optInt("stargazers_count", 0)
                val forks = json.optInt("forks_count", 0)
                val lang = json.optString("language").trim().takeIf { it.isNotBlank() && it != "null" }
                val topicsArr = json.optJSONArray("topics")
                val topics = ArrayList<String>()
                if (topicsArr != null) {
                    for (i in 0 until minOf(topicsArr.length(), 4)) {
                        topicsArr.optString(i)?.trim()?.takeIf { it.isNotBlank() }?.let(topics::add)
                    }
                }
                val starsLabel = when {
                    stars >= 1_000_000 -> String.format(Locale.US, "%.1fM", stars / 1_000_000.0)
                    stars >= 1_000 -> String.format(Locale.US, "%.1fk", stars / 1_000.0)
                    else -> stars.toString()
                }
                val statsPrefix = buildString {
                    append("★ $starsLabel")
                    if (forks > 0) append(" • ⑂ $forks")
                    if (!lang.isNullOrBlank()) append(" • $lang")
                }
                val enrichedSummary = if (!desc.isNullOrBlank()) "$statsPrefix — $desc" else statsPrefix
                val extraTags = buildList {
                    add("github")
                    lang?.lowercase(Locale.ROOT)?.let { add(it) }
                    topics.forEach { add(it.lowercase(Locale.ROOT)) }
                }.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }

                WebClipperStorageDao.updateClipMetadata(context, record.file) { meta ->
                    meta.copy(
                        summary = enrichedSummary.take(260),
                        tags = (meta.tags + extraTags).distinct()
                    )
                }
                GitHubRepoMetadata(
                    fullName = fullName,
                    description = desc,
                    stars = stars,
                    forks = forks,
                    language = lang,
                    topics = topics
                )
            }
        }.getOrNull()
    }

}

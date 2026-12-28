package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer

internal object WebClipperImportExportService {

    /**
     * Parses Netscape Bookmark HTML (Chrome, Firefox, Safari, Pocket, Raindrop) while pairing
     * `<H3>` headings strictly with their following `<DL>` / `</DL>` blocks so malformed or
     * unpaired tags cannot corrupt subsequent bookmarks' folder paths.
     */
    internal fun parseNetscapeBookmarksHtml(html: String): List<ParsedNetscapeBookmark> {
        val folderStack = ArrayDeque<String?>() // null marks a <DL> with no preceding <H3>
        var pendingFolder: String? = null
        val tokenRegex = Regex(
            """<H3\b[^>]*>([\s\S]*?)</H3>|<DL\b[^>]*>|</DL>|<A\b([^>]*)>([\s\S]*?)</A>""",
            RegexOption.IGNORE_CASE
        )
        val hrefRegex = Regex("""HREF=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val addDateRegex = Regex("""ADD_DATE=["']?(\d+)["']?""", RegexOption.IGNORE_CASE)
        val tagsAttrRegex = Regex("""TAGS=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

        val parsed = ArrayList<ParsedNetscapeBookmark>()
        for (match in tokenRegex.findAll(html)) {
            val raw = match.value
            when {
                raw.startsWith("<H3", ignoreCase = true) -> {
                    pendingFolder = WebClipperNetworkGuard.cleanInline(match.groupValues[1]).takeIf { it.isNotBlank() }
                }
                raw.startsWith("<DL", ignoreCase = true) -> {
                    folderStack.addLast(pendingFolder)
                    pendingFolder = null
                }
                raw.equals("</DL>", ignoreCase = true) -> {
                    pendingFolder = null
                    if (folderStack.isNotEmpty()) folderStack.removeLast()
                }
                raw.startsWith("<A", ignoreCase = true) -> {
                    pendingFolder = null
                    val attrs = match.groupValues[2]
                    val title = WebClipperNetworkGuard.cleanInline(match.groupValues[3])
                    val url = hrefRegex.find(attrs)?.groupValues?.getOrNull(1)?.trim() ?: continue
                    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                        continue
                    }
                    val addDateSec = addDateRegex.find(attrs)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    val attrTags = tagsAttrRegex.find(attrs)?.groupValues?.getOrNull(1)
                        ?.split(',')
                        ?.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }
                        .orEmpty()
                    val path = folderStack.mapNotNull { it }
                    parsed.add(
                        ParsedNetscapeBookmark(
                            url = url,
                            title = title,
                            folderPath = path,
                            addDateSeconds = addDateSec,
                            tags = attrTags
                        )
                    )
                }
            }
        }
        return parsed
    }

    suspend fun importNetscapeBookmarksHtml(
        context: Context,
        html: String,
        reuseFoldersAsTags: Boolean = true,
        enrichInBackground: Boolean = true
    ): BookmarkImportResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        // Prime canonical index once in O(N) instead of O(N^2) per bookmark!
        val existingCanonicals = HashSet<String>()
        WebClipperStorageDao.listClips(appCtx).forEach { clip ->
            clip.canonicalUrl?.lowercase(Locale.ROOT)?.let { existingCanonicals.add(it) }
        }

        val parsedEntries = parseNetscapeBookmarksHtml(html)

        // Materialize nested BookmarkLists matching imported folder hierarchies
        val workingLists = WebClipperSettingsStore.getSettings(appCtx).lists.toMutableList()
        var listsModified = false
        fun ensureFolderListId(folderPath: List<String>): String? {
            if (folderPath.isEmpty()) return null
            var parentId: String? = null
            for (segment in folderPath) {
                val existing = workingLists.firstOrNull {
                    it.parentId == parentId && it.name.equals(segment, ignoreCase = true)
                }
                parentId = if (existing != null) {
                    existing.id
                } else {
                    val created = BookmarkList(name = segment, parentId = parentId)
                    workingLists.add(created)
                    listsModified = true
                    created.id
                }
            }
            return parentId
        }

        var imported = 0
        var skipped = 0
        val urlsToEnrich = ArrayList<String>()

        for (entry in parsedEntries) {
            val canonical = WebClipperNetworkGuard.canonicalizeUrl(entry.url) ?: continue
            if (!existingCanonicals.add(canonical.lowercase(Locale.ROOT))) {
                skipped++
                continue
            }

            val leafListId = ensureFolderListId(entry.folderPath)
            val createdIso = entry.addDateSeconds?.let { WebClipperNetworkGuard.formatEpochSecondsIso(it) }
            val tags = LinkedHashSet<String>().apply {
                add("imported")
                if (reuseFoldersAsTags && entry.folderPath.isNotEmpty()) {
                    TagSpacesSidecarCodec.sanitizeTagTitle(entry.folderPath.last())?.let(::add)
                }
                addAll(entry.tags)
            }.toList()

            val file = KnowledgeVaultManager.clipWebContentToVault(
                context = appCtx,
                url = entry.url,
                title = entry.title.ifBlank { WebClipperNetworkGuard.extractDomain(entry.url) },
                rawContent = entry.url,
                isHtml = false,
                tags = tags,
                canonicalUrl = canonical,
                thumbnailUrl = WebClipperDomExtractor.resolveVideoFallbackThumbnail(entry.url),
                clearCategory = true,
                clipStatus = if (enrichInBackground) "pending" else "ready",
                readingMinutes = 1,
                listIds = listOfNotNull(leafListId),
                createdIsoOverride = createdIso
            )
            WebClipperStorageDao.canonicalPathIndex[canonical.lowercase(Locale.ROOT)] = file.absolutePath
            WebClipperStorageDao.invalidateCacheFor(file)
            runCatching { UnifiedKnowledgeIndexer.indexSingleFile(appCtx, file, isVaultRoot = true) }
            imported++
            urlsToEnrich.add(entry.url)
        }

        if (listsModified) {
            WebClipperSettingsStore.updateSettings(appCtx) { it.copy(lists = workingLists.toList()) }
        }
        if (enrichInBackground && urlsToEnrich.isNotEmpty()) {
            WebClipWorker.enqueueBatchEnrichment(appCtx, urlsToEnrich)
        }
        WebClipperStorageDao.notifyClipsChanged()
        BookmarkImportResult(
            importedCount = imported,
            skippedDuplicates = skipped,
            queuedForEnrichment = if (enrichInBackground) urlsToEnrich.size else 0
        )
    }

    suspend fun exportNetscapeBookmarksHtml(context: Context): File = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val clips = WebClipperStorageDao.listClips(appCtx)
        val outDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val outFile = File(outDir, "Emre_Bookmarks_$stamp.html")

        val html = buildString {
            appendLine("<!DOCTYPE NETSCAPE-Bookmark-file-1>")
            appendLine("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">")
            appendLine("<TITLE>Emre Bookmarks</TITLE>")
            appendLine("<H1>Emre Bookmarks</H1>")
            appendLine("<DL><p>")
            appendLine("    <DT><H3>Bookmarks</H3>")
            appendLine("    <DL><p>")
            for (clip in clips) {
                val href = WebClipperNetworkGuard.escapeHtml(clip.url ?: "")
                if (href.isBlank()) continue
                val addDate = clip.createdMillis / 1000L
                val tagsAttr = WebClipperNetworkGuard.escapeHtml(clip.tags.joinToString(","))
                appendLine("        <DT><A HREF=\"$href\" ADD_DATE=\"$addDate\" TAGS=\"$tagsAttr\">${escapeHtml(clip.title)}</A>")
                if (!clip.summary.isNullOrBlank()) {
                    appendLine("        <DD>${escapeHtml(clip.summary)}")
                }
            }
            appendLine("    </DL><p>")
            appendLine("</DL><p>")
        }
        outFile.writeText(html, Charsets.UTF_8)
        outFile
    }

    /**
     * Exports all highlights across all clips into a single Obsidian/Readwise-ready Markdown digest.
     */
    suspend fun exportHighlightsMarkdown(context: Context): File = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val allHighlights = WebClipperStorageDao.listAllHighlights(appCtx)
        val outDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "notes").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val outFile = File(outDir, "Highlights_Digest_$stamp.md")
        val grouped = allHighlights.groupBy { it.clipTitle }
        val md = buildString {
            appendLine("# Reading Highlights Digest")
            appendLine()
            for ((title, items) in grouped) {
                val first = items.first()
                if (!first.clipUrl.isNullOrBlank()) {
                    appendLine("## [$title](${first.clipUrl})")
                } else {
                    appendLine("## $title")
                }
                appendLine()
                for (h in items) {
                    appendLine("> ==${h.text}==")
                    if (!h.note.isNullOrBlank()) {
                        appendLine("> Note: ${h.note}")
                    }
                    appendLine()
                }
            }
        }
        outFile.writeText(md, Charsets.UTF_8)
        outFile
    }

    suspend fun previewTidyUpTags(context: Context): TagTidyPlan = withContext(Dispatchers.IO) {
        val clips = WebClipperStorageDao.listClips(context.applicationContext)
        val counts = HashMap<String, Int>()
        clips.forEach { clip ->
            clip.tags.forEach { t ->
                val norm = t.lowercase(Locale.ROOT).replace('_', '-').trim('-')
                if (norm.isNotEmpty()) counts[norm] = (counts[norm] ?: 0) + 1
            }
        }

        val merges = LinkedHashMap<String, String>()
        for (tag in counts.keys.sorted()) {
            val singular = if (tag.length > 4 && tag.endsWith("s") && !tag.endsWith("ss")) tag.dropLast(1) else null
            if (singular != null && counts.containsKey(singular)) {
                merges[tag] = singular
            }
        }

        var affected = 0
        for (clip in clips) {
            val normalized = clip.tags
                .map { t ->
                    val norm = t.lowercase(Locale.ROOT).replace('_', '-').trim('-')
                    merges[norm] ?: norm
                }
                .filter { it.isNotEmpty() }
                .distinct()
            if (normalized != clip.tags) affected++
        }
        TagTidyPlan(merges = merges, affectedClipCount = affected)
    }

    suspend fun applyTidyUpTags(context: Context, plan: TagTidyPlan): TagTidyResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val clips = WebClipperStorageDao.listClips(appCtx)
        val previousTags = LinkedHashMap<String, List<String>>()
        var updatedClips = 0
        for (clip in clips) {
            val normalized = clip.tags
                .map { t ->
                    val norm = t.lowercase(Locale.ROOT).replace('_', '-').trim('-')
                    plan.merges[norm] ?: norm
                }
                .filter { it.isNotEmpty() }
                .distinct()
            if (normalized != clip.tags) {
                previousTags[clip.file.absolutePath] = clip.tags
                WebClipperStorageDao.updateClipMetadata(appCtx, clip.file, notifyListeners = false) { meta -> meta.copy(tags = normalized) }
                updatedClips++
            }
        }
        if (updatedClips > 0) WebClipperStorageDao.notifyClipsChanged()
        TagTidyResult(
            mergedTagCount = plan.merges.size,
            updatedClipCount = updatedClips,
            previousTagsByPath = previousTags
        )
    }

    suspend fun undoTidyUpTags(context: Context, previousTagsByPath: Map<String, List<String>>): Int = withContext(Dispatchers.IO) {
        if (previousTagsByPath.isEmpty()) return@withContext 0
        val appCtx = context.applicationContext
        var restored = 0
        for ((path, oldTags) in previousTagsByPath) {
            val file = File(path)
            if (file.exists()) {
                WebClipperStorageDao.updateClipMetadata(appCtx, file, notifyListeners = false) { meta -> meta.copy(tags = oldTags) }
                restored++
            }
        }
        if (restored > 0) WebClipperStorageDao.notifyClipsChanged()
        restored
    }

    suspend fun lookupWaybackSnapshot(url: String): WaybackLookupResult = withContext(Dispatchers.IO) {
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

    fun extractGitHubRepoSlug(url: String?): Pair<String, String>? {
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

    suspend fun enrichGitHubRepoClip(context: Context, record: WebClipRecord): GitHubRepoMetadata? = withContext(Dispatchers.IO) {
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

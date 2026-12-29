package com.amresalehin.emre.bookmarks

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.notes.SidecarTagCodec
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer

internal object WebClipperImportExportService : WebClipperImportExportContract {

    /**
     * Parses Netscape Bookmark HTML (Chrome, Firefox, Safari, Pocket, Raindrop) while pairing
     * `<H3>` headings strictly with their following `<DL>` / `</DL>` blocks so malformed or
     * unpaired tags cannot corrupt subsequent bookmarks' folder paths.
     */
    override fun parseNetscapeBookmarksHtml(html: String): List<ParsedNetscapeBookmark> {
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
                        ?.mapNotNull { SidecarTagCodec.sanitizeTagTitle(it) }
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

    override suspend fun importNetscapeBookmarksHtml(
        context: Context,
        html: String,
        reuseFoldersAsTags: Boolean,
        enrichInBackground: Boolean): BookmarkImportResult = withContext(Dispatchers.IO) {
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
                    SidecarTagCodec.sanitizeTagTitle(entry.folderPath.last())?.let(::add)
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

    override suspend fun exportNetscapeBookmarksHtml(context: Context): File = withContext(Dispatchers.IO) {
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
                appendLine("        <DT><A HREF=\"$href\" ADD_DATE=\"$addDate\" TAGS=\"$tagsAttr\">${WebClipperNetworkGuard.escapeHtml(clip.title)}</A>")
                if (!clip.summary.isNullOrBlank()) {
                    appendLine("        <DD>${WebClipperNetworkGuard.escapeHtml(clip.summary)}")
                }
            }
            appendLine("    </DL><p>")
            appendLine("</DL><p>")
        }
        outFile.writeText(html, Charsets.UTF_8)
        // Retain the 3 most recent HTML exports to prevent unbounded accumulation in clips/.
        runCatching {
            outDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith("Emre_Bookmarks_") && it.name.endsWith(".html") }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(3)
                ?.forEach { it.delete() }
        }
        outFile
    }

    /**
     * Exports all highlights across all clips into a single Obsidian/Readwise-ready Markdown digest.
     */
    override suspend fun exportHighlightsMarkdown(context: Context): File = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val allHighlights = WebClipperMetadataMutator.listAllHighlights(appCtx)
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

    override suspend fun previewTidyUpTags(context: Context): TagTidyPlan = withContext(Dispatchers.IO) {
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

    override suspend fun applyTidyUpTags(context: Context, plan: TagTidyPlan): TagTidyResult = withContext(Dispatchers.IO) {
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

    override suspend fun undoTidyUpTags(context: Context, previousTagsByPath: Map<String, List<String>>): Int = withContext(Dispatchers.IO) {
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
}

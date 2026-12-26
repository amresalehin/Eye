package com.amresalehin.emregallery.pkm.vault

import android.content.Context
import android.os.Environment
import com.amresalehin.emregallery.core.catalog.MediaItem
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import com.amresalehin.emregallery.pkm.webclipper.WebClipperEngine

data class VaultNoteMetadata(
    val id: String = UUID.randomUUID().toString().replace("-", ""),
    val title: String,
    val createdIso: String = KnowledgeVaultManager.nowIsoUtc(),
    val updatedIso: String = createdIso,
    val sourceUrl: String? = null,
    val canonicalUrl: String? = null,
    val summary: String? = null,
    val author: String? = null,
    val siteName: String? = null,
    val thumbnailUrl: String? = null,
    val archivePath: String? = null,
    val category: String? = null,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isRead: Boolean = false,
    val readingProgress: Float = 0f,
    val publishedIso: String? = null,
    val clipStatus: String? = null,
    val readingMinutes: Int? = null,
    val linkedMediaUri: String? = null,
    val clipType: String? = null,
    val tags: List<String> = emptyList(),
    val aiTags: List<String> = emptyList(),
    val aiEnriched: Boolean = false,
    val listIds: List<String> = emptyList()
)

data class ParsedVaultNote(
    val metadata: VaultNoteMetadata,
    val body: String
)

/**
 * Local-first Markdown Vault manager inspired by TagSpaces Web Clipper and Logseq daily notes.
 *
 * Stores plain `.md` files with YAML frontmatter under `<vaultRoot>/{notes,daily,clips}/`,
 * keeping every note human-readable, Rclone-syncable, and automatically linked into
 * [KnowledgeLinkStore].
 */
object KnowledgeVaultManager {

    private const val DEFAULT_VAULT_DIR_NAME = "EmreVault"
    private const val PREFS_NAME = "emre_pkm_prefs"
    private const val KEY_VAULT_ROOT = "vault_root_path"
    private const val KEY_INDEXED_FOLDERS = "indexed_local_folders"
    private const val KEY_FULL_STORAGE_INDEXING = "kb_full_storage_indexing"

    private val dailyNoteLock = Any()
    private const val MAX_LINK_SYNC_BYTES = 8 * 1024 * 1024

    private fun readUtf8Bounded(file: File, maxBytes: Int = MAX_LINK_SYNC_BYTES): String {
        if (!file.exists() || !file.isFile) return ""
        val len = file.length()
        if (len <= 0L) return ""
        if (len <= maxBytes) return runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
        return runCatching {
            file.inputStream().use { input ->
                val buf = ByteArray(maxBytes)
                val read = input.read(buf)
                if (read > 0) String(buf, 0, read, Charsets.UTF_8) else ""
            }
        }.getOrDefault("")
    }

    private fun isDirectoryWritable(dir: File): Boolean {
        return runCatching {
            if (!dir.exists() && !dir.mkdirs()) return@runCatching false
            dir.isDirectory && dir.canWrite()
        }.getOrDefault(false)
    }

    fun resolveVaultRoot(context: Context): File {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val customPath = prefs.getString(KEY_VAULT_ROOT, null)?.trim()
        if (!customPath.isNullOrEmpty()) {
            val customDir = File(customPath)
            if (isDirectoryWritable(customDir)) {
                return customDir
            }
        }
        val fallback = File(appCtx.filesDir, DEFAULT_VAULT_DIR_NAME)
        runCatching { if (!fallback.exists()) fallback.mkdirs() }
        return fallback
    }

    fun setCustomVaultRoot(context: Context, path: String?) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            if (path.isNullOrBlank()) remove(KEY_VAULT_ROOT) else putString(KEY_VAULT_ROOT, path.trim())
        }.apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
    }

    fun getIndexedFolders(context: Context): List<File> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getStringSet(KEY_INDEXED_FOLDERS, emptySet()).orEmpty()
        return raw.mapNotNull { path ->
            val trimmed = path.trim()
            if (trimmed.isEmpty()) null else File(trimmed)
        }.distinctBy { it.absolutePath }.sortedBy { it.absolutePath.lowercase(Locale.ROOT) }
    }

    fun addIndexedFolder(context: Context, path: String): Boolean {
        val clean = path.trim()
        if (clean.isEmpty()) return false
        val dir = File(clean)
        if (!dir.exists() || !dir.isDirectory) return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = LinkedHashSet(prefs.getStringSet(KEY_INDEXED_FOLDERS, emptySet()).orEmpty())
        updated.add(dir.absolutePath)
        prefs.edit().putStringSet(KEY_INDEXED_FOLDERS, updated).apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
        return true
    }

    fun replaceIndexedFolders(context: Context, paths: Collection<String>) {
        val cleaned = LinkedHashSet<String>()
        for (raw in paths) {
            val clean = raw.trim()
            if (clean.isEmpty()) continue
            val dir = File(clean)
            if (dir.exists() && dir.isDirectory) {
                cleaned.add(dir.absolutePath)
            }
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY_INDEXED_FOLDERS, cleaned).apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
    }

    fun removeIndexedFolder(context: Context, path: String) {
        val clean = path.trim()
        if (clean.isEmpty()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = LinkedHashSet(prefs.getStringSet(KEY_INDEXED_FOLDERS, emptySet()).orEmpty())
        updated.remove(clean)
        updated.remove(File(clean).absolutePath)
        prefs.edit().putStringSet(KEY_INDEXED_FOLDERS, updated).apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
    }

    fun isFullStorageIndexingEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_FULL_STORAGE_INDEXING, true)
    }

    fun setFullStorageIndexingEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_FULL_STORAGE_INDEXING, enabled).apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
    }

    fun resolveFullExternalStorageRoot(): File? {
        return runCatching {
            Environment.getExternalStorageDirectory()
                ?.takeIf { it.exists() && it.isDirectory && it.canRead() }
        }.getOrNull()
    }

    fun isFolderIndexed(context: Context, path: String): Boolean {
        val target = File(path.trim()).absolutePath
        val vaultPath = resolveVaultRoot(context).absolutePath
        if (target == vaultPath) return true
        if (isFullStorageIndexingEnabled(context)) {
            val extRoot = resolveFullExternalStorageRoot()?.absolutePath
            if (extRoot != null && UnifiedKnowledgeIndexer.isPathInsideRoot(target, extRoot)) {
                return true
            }
        }
        return getIndexedFolders(context).any { it.absolutePath == target }
    }

    /**
     * Returns all knowledge roots to crawl/search: the primary Vault root (`isVault = true`),
     * full external storage (`isVault = false`) by default when [isFullStorageIndexingEnabled] is true,
     * and any additional user-added folders outside external storage, deduplicated.
     */
    /**
     * Full-storage-first knowledge root resolution:
     * 1. Primary root is Full Device Storage (`Environment.getExternalStorageDirectory()`) whenever
     *    readable and full-storage indexing is enabled (default = true).
     * 2. App notes/clips directory (`resolveVaultRoot`) is included only if it lies outside
     *    external storage (e.g., app-private `filesDir`) so nothing is crawled twice.
     * 3. Any additional user-added folders outside external storage are appended, deduplicated.
     */
    fun getAllKnowledgeRoots(context: Context): List<Pair<File, Boolean>> {
        val seen = LinkedHashSet<String>()
        val result = ArrayList<Pair<File, Boolean>>()
        val fullStorageRoot = if (isFullStorageIndexingEnabled(context)) {
            resolveFullExternalStorageRoot()
        } else {
            null
        }
        if (fullStorageRoot != null && seen.add(fullStorageRoot.absolutePath)) {
            result.add(fullStorageRoot to false)
        }
        val notesRoot = resolveVaultRoot(context)
        val notesInsideFullStorage = fullStorageRoot != null &&
            UnifiedKnowledgeIndexer.isPathInsideRoot(notesRoot.absolutePath, fullStorageRoot.absolutePath)
        if (!notesInsideFullStorage && seen.add(notesRoot.absolutePath)) {
            result.add(notesRoot to true)
        }
        for (folder in getIndexedFolders(context)) {
            if (!folder.exists() || !folder.isDirectory) continue
            val abs = folder.absolutePath
            if (fullStorageRoot != null && UnifiedKnowledgeIndexer.isPathInsideRoot(abs, fullStorageRoot.absolutePath)) {
                continue
            }
            if (seen.add(abs)) {
                result.add(folder to false)
            }
        }
        return result
    }

    fun saveMarkdownNote(
        context: Context,
        title: String,
        body: String,
        tags: List<String> = emptyList(),
        sourceUrl: String? = null,
        linkedMediaUri: String? = null,
        subFolder: String = "notes",
        vaultRootOverride: File? = null,
        canonicalUrl: String? = null,
        summary: String? = null,
        author: String? = null,
        siteName: String? = null,
        thumbnailUrl: String? = null,
        archivePath: String? = null,
        category: String? = null,
        clearCategory: Boolean = false,
        isPinned: Boolean? = null,
        isArchived: Boolean? = null,
        isRead: Boolean? = null,
        readingProgress: Float? = null,
        publishedIso: String? = null,
        clipStatus: String? = null,
        readingMinutes: Int? = null,
        clipType: String? = null,
        aiTags: List<String>? = null,
        aiEnriched: Boolean? = null,
        listIds: List<String>? = null,
        createdIsoOverride: String? = null,
        existingFileOverride: File? = null
    ): File {
        val root = vaultRootOverride ?: resolveVaultRoot(context)
        val folder = File(root, subFolder).apply { mkdirs() }
        val cleanTitle = title.trim().ifBlank { "Untitled Note" }
        val slug = sanitizeFileName(cleanTitle)
        val targetFile = existingFileOverride ?: resolveUniqueFile(folder, "$slug.md")
        val existingMeta = existingFileOverride?.takeIf { it.exists() }?.let {
            runCatching { parseMarkdownWithFrontmatter(readUtf8Bounded(it), cleanTitle).metadata }.getOrNull()
        }

        val meta = VaultNoteMetadata(
            id = existingMeta?.id ?: UUID.randomUUID().toString().replace("-", ""),
            title = cleanTitle,
            createdIso = createdIsoOverride ?: existingMeta?.createdIso ?: nowIsoUtc(),
            updatedIso = nowIsoUtc(),
            sourceUrl = sourceUrl?.trim()?.takeIf { it.isNotEmpty() },
            canonicalUrl = canonicalUrl?.trim()?.takeIf { it.isNotEmpty() },
            summary = summary?.trim()?.takeIf { it.isNotEmpty() },
            author = author?.trim()?.takeIf { it.isNotEmpty() },
            siteName = siteName?.trim()?.takeIf { it.isNotEmpty() },
            thumbnailUrl = thumbnailUrl?.trim()?.takeIf { it.isNotEmpty() },
            archivePath = archivePath?.trim()?.takeIf { it.isNotEmpty() },
            category = if (clearCategory) null else category?.trim()?.takeIf { it.isNotEmpty() } ?: existingMeta?.category,
            isPinned = isPinned ?: existingMeta?.isPinned ?: false,
            isArchived = isArchived ?: existingMeta?.isArchived ?: false,
            isRead = isRead ?: existingMeta?.isRead ?: false,
            readingProgress = (readingProgress ?: existingMeta?.readingProgress ?: 0f).coerceIn(0f, 1f),
            publishedIso = publishedIso?.trim()?.takeIf { it.isNotEmpty() } ?: existingMeta?.publishedIso,
            clipStatus = clipStatus?.trim()?.takeIf { it.isNotEmpty() } ?: existingMeta?.clipStatus,
            readingMinutes = readingMinutes ?: existingMeta?.readingMinutes,
            linkedMediaUri = linkedMediaUri?.trim()?.takeIf { it.isNotEmpty() },
            clipType = clipType?.trim()?.takeIf { it.isNotEmpty() } ?: existingMeta?.clipType,
            tags = tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.distinct(),
            aiTags = (aiTags ?: existingMeta?.aiTags ?: emptyList())
                .mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }
                .distinct(),
            aiEnriched = aiEnriched ?: existingMeta?.aiEnriched ?: false,
            listIds = (listIds ?: existingMeta?.listIds ?: emptyList())
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
        )
        val content = renderMarkdownWithFrontmatter(meta, body.trim())
        targetFile.writeText(content, Charsets.UTF_8)

        val noteUri = KnowledgeUri.forNote(targetFile.absolutePath)
        val extraLinks = buildList {
            meta.linkedMediaUri?.let { mediaUri ->
                add(
                    ParsedLink(
                        targetUri = mediaUri,
                        targetLabel = cleanTitle,
                        linkType = KnowledgeLinkType.MEDIA_EMBED
                    )
                )
            }
            meta.sourceUrl?.let { url ->
                add(
                    ParsedLink(
                        targetUri = KnowledgeUri.forWeb(url),
                        targetLabel = url,
                        linkType = KnowledgeLinkType.WEB_CLIP
                    )
                )
            }
            meta.tags.forEach { tag ->
                add(
                    ParsedLink(
                        targetUri = "tag://${tag.lowercase(Locale.ROOT)}",
                        targetLabel = "#$tag",
                        linkType = KnowledgeLinkType.TAG
                    )
                )
            }
        }
        runCatching {
            KnowledgeLinkStore.getInstance(context).syncLinksFromText(
                sourceUri = noteUri,
                text = body,
                extraLinks = extraLinks
            )
        }
        return targetFile
    }

    /**
     * One-tap "Promote to Note" workflow: converts a photo/screenshot plus its OCR text
     * and caption into a portable Markdown note with a live backlink to the media item.
     */
    fun promoteMediaToNote(
        context: Context,
        item: MediaItem,
        ocrText: String?,
        userNote: String?,
        tags: List<String> = emptyList(),
        vaultRootOverride: File? = null
    ): File {
        val title = item.name.substringBeforeLast('.').ifBlank { "Media Note" }
        val body = buildString {
            appendLine("# $title")
            appendLine()
            if (!userNote.isNullOrBlank()) {
                appendLine(userNote.trim())
                appendLine()
            }
            if (!ocrText.isNullOrBlank()) {
                appendLine("## Extracted Text")
                appendLine()
                appendLine(ocrText.trim())
                appendLine()
            }
            appendLine("## Source Media")
            appendLine("- `${item.name}` (`media://${item.uri}`)")
        }
        val mergedTags = buildList {
            addAll(tags)
            if (item.name.contains("screenshot", ignoreCase = true) ||
                item.relativePath.contains("screenshot", ignoreCase = true)
            ) {
                add("screenshot")
            }
            if (!ocrText.isNullOrBlank()) add("ocr")
        }.distinct()

        return saveMarkdownNote(
            context = context,
            title = title,
            body = body,
            tags = mergedTags,
            linkedMediaUri = item.uri,
            subFolder = "notes",
            vaultRootOverride = vaultRootOverride
        )
    }

    /**
     * Ensures today's `daily/YYYY-MM-DD.md` note exists on disk and returns it for editing.
     */
    fun ensureDailyNoteFile(
        context: Context,
        dateMillis: Long = System.currentTimeMillis(),
        vaultRootOverride: File? = null
    ): File = synchronized(dailyNoteLock) {
        val appCtx = context.applicationContext
        val root = vaultRootOverride ?: resolveVaultRoot(appCtx)
        val dailyDir = File(root, "daily").apply {
            if (!exists()) mkdirs()
        }
        val dayStamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(dateMillis))
        val dailyFile = File(dailyDir, "$dayStamp.md")
        if (!dailyFile.exists()) {
            val meta = VaultNoteMetadata(
                title = "Daily Note $dayStamp",
                tags = listOf("daily")
            )
            val initialContent = renderMarkdownWithFrontmatter(meta, "# $dayStamp\n\n")
            dailyFile.writeText(initialContent, Charsets.UTF_8)
            runCatching {
                KnowledgeLinkStore.getInstance(appCtx).syncLinksFromText(
                    sourceUri = KnowledgeUri.forNote(dailyFile.absolutePath),
                    text = initialContent
                )
                KnowledgeLinkEvents.notifyChanged()
            }
        }
        dailyFile
    }

    /**
     * Appends a timestamped entry to today's `daily/YYYY-MM-DD.md` note.
     */
    fun appendToDailyNote(
        context: Context,
        entryText: String,
        linkedUri: String? = null,
        tags: List<String> = emptyList(),
        dateMillis: Long = System.currentTimeMillis(),
        vaultRootOverride: File? = null
    ): File = synchronized(dailyNoteLock) {
        val cleanEntry = entryText.trim()
        if (cleanEntry.isEmpty() && linkedUri.isNullOrBlank() && tags.isEmpty()) {
            return@synchronized ensureDailyNoteFile(context, dateMillis, vaultRootOverride)
        }
        val appCtx = context.applicationContext
        val root = vaultRootOverride ?: resolveVaultRoot(appCtx)
        val dailyDir = File(root, "daily").apply {
            if (!exists()) mkdirs()
        }
        val dayStamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(dateMillis))
        val timeStamp = SimpleDateFormat("HH:mm", Locale.US).format(Date(dateMillis))
        val dailyFile = File(dailyDir, "$dayStamp.md")

        val entryLine = buildString {
            append("- **$timeStamp** ")
            append(cleanEntry)
            if (!linkedUri.isNullOrBlank()) {
                append(" (`$linkedUri`)")
            }
            val cleanTags = tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }
            if (cleanTags.isNotEmpty()) {
                append(" ")
                append(cleanTags.joinToString(" ") { "#$it" })
            }
        }

        if (!dailyFile.exists()) {
            val meta = VaultNoteMetadata(
                title = "Daily Note $dayStamp",
                tags = listOf("daily")
            )
            dailyFile.writeText(
                renderMarkdownWithFrontmatter(meta, "# $dayStamp\n\n$entryLine\n"),
                Charsets.UTF_8
            )
        } else {
            dailyFile.appendText("\n$entryLine\n", Charsets.UTF_8)
        }

        val fullText = readUtf8Bounded(dailyFile)
        runCatching {
            KnowledgeLinkStore.getInstance(appCtx).syncLinksFromText(
                sourceUri = KnowledgeUri.forNote(dailyFile.absolutePath),
                text = fullText
            )
            KnowledgeLinkEvents.notifyChanged()
        }
        dailyFile
    }

    /**
     * Clips a shared web page or text snippet into `clips/` as clean Markdown with YAML frontmatter.
     */
    fun findClipByCanonicalUrl(
        context: Context,
        canonicalUrl: String,
        vaultRootOverride: File? = null
    ): File? {
        val root = vaultRootOverride ?: resolveVaultRoot(context)
        val clipsDir = File(root, "clips")
        if (!clipsDir.exists() || !clipsDir.isDirectory) return null
        val target = canonicalUrl.trim()
        if (target.isEmpty()) return null
        return clipsDir.listFiles()?.firstOrNull { file ->
            if (!file.isFile || !file.extension.equals("md", ignoreCase = true)) return@firstOrNull false
            val meta = runCatching {
                parseMarkdownWithFrontmatter(readUtf8Bounded(file, 32 * 1024), file.nameWithoutExtension).metadata
            }.getOrNull() ?: return@firstOrNull false
            val existingCanonical = meta.canonicalUrl ?: WebClipperEngine.canonicalizeUrl(meta.sourceUrl)
            existingCanonical != null && existingCanonical.equals(target, ignoreCase = true)
        }
    }

    fun clipWebContentToVault(
        context: Context,
        url: String?,
        title: String?,
        rawContent: String,
        isHtml: Boolean = false,
        tags: List<String> = emptyList(),
        vaultRootOverride: File? = null,
        canonicalUrl: String? = null,
        summary: String? = null,
        author: String? = null,
        siteName: String? = null,
        thumbnailUrl: String? = null,
        archivePath: String? = null,
        category: String? = null,
        clearCategory: Boolean = false,
        isPinned: Boolean? = null,
        isArchived: Boolean? = null,
        isRead: Boolean? = null,
        readingProgress: Float? = null,
        publishedIso: String? = null,
        clipStatus: String? = null,
        readingMinutes: Int? = null,
        clipType: String? = null,
        aiTags: List<String>? = null,
        aiEnriched: Boolean? = null,
        listIds: List<String>? = null,
        createdIsoOverride: String? = null,
        existingFileOverride: File? = null
    ): File {
        val cleanedBody = if (isHtml) htmlToReadableText(rawContent) else rawContent.trim()
        val effectiveTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: url?.removePrefix("https://")?.removePrefix("http://")?.substringBefore('/')
            ?: "Quick Clip"
        val body = buildString {
            appendLine("# $effectiveTitle")
            appendLine()
            if (!url.isNullOrBlank()) {
                appendLine("Source: $url")
                appendLine()
            }
            if (!summary.isNullOrBlank()) {
                appendLine("> ${summary.trim()}")
                appendLine()
            }
            if (cleanedBody.isNotBlank()) {
                appendLine(cleanedBody)
            }
        }
        return saveMarkdownNote(
            context = context,
            title = effectiveTitle,
            body = body,
            tags = tags,
            sourceUrl = url,
            subFolder = "clips",
            vaultRootOverride = vaultRootOverride,
            canonicalUrl = canonicalUrl,
            summary = summary,
            author = author,
            siteName = siteName,
            thumbnailUrl = thumbnailUrl,
            archivePath = archivePath,
            category = category,
            clearCategory = clearCategory,
            isPinned = isPinned,
            isArchived = isArchived,
            isRead = isRead,
            readingProgress = readingProgress,
            publishedIso = publishedIso,
            clipStatus = clipStatus,
            readingMinutes = readingMinutes,
            clipType = clipType,
            aiTags = aiTags,
            aiEnriched = aiEnriched,
            listIds = listIds,
            createdIsoOverride = createdIsoOverride,
            existingFileOverride = existingFileOverride
        )
    }

    /**
     * Clean zero-dependency HTML-to-readable-text converter (modeled on AnythingLLM Mobile's
     * `htmlToText` sanitizer: strips scripts/styles/head/comments, preserves block breaks).
     */
    fun htmlToReadableText(html: String): String {
        if (html.isBlank()) return ""
        var text = html
            .replace(Regex("<!--[\\s\\S]*?-->"), "")
            .replace(Regex("<(script|style|head|noscript|template)\\b[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</(p|div|h[1-6]|li|tr|blockquote|pre|section|article|header|footer|table|ul|ol|dd|dt)>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</?(td|th)\\b[^>]*>", RegexOption.IGNORE_CASE), "\t")
            .replace(Regex("<[^>]+>"), "")
        text = decodeBasicHtmlEntities(text)
        return text.lines()
            .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    fun renderMarkdownWithFrontmatter(meta: VaultNoteMetadata, body: String): String {
        return buildString {
            append("---\n")
            append("id: \"").append(escapeYamlString(meta.id)).append("\"\n")
            append("title: \"").append(escapeYamlString(meta.title)).append("\"\n")
            append("date: \"").append(escapeYamlString(meta.createdIso)).append("\"\n")
            append("updated: \"").append(escapeYamlString(meta.updatedIso)).append("\"\n")
            meta.sourceUrl?.let {
                append("url: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.canonicalUrl?.let {
                append("canonical_url: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.summary?.let {
                append("summary: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.author?.let {
                append("author: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.siteName?.let {
                append("site_name: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.thumbnailUrl?.let {
                append("thumbnail: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.archivePath?.let {
                append("archive: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.category?.let {
                append("category: \"").append(escapeYamlString(it)).append("\"\n")
            }
            if (meta.isPinned) {
                append("pinned: true\n")
            }
            if (meta.isArchived) {
                append("archived: true\n")
            }
            if (meta.isRead) {
                append("read: true\n")
            }
            if (meta.readingProgress > 0f) {
                append("reading_progress: ").append(String.format(Locale.US, "%.3f", meta.readingProgress.coerceIn(0f, 1f))).append("\n")
            }
            meta.publishedIso?.let {
                append("published: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.clipStatus?.let {
                append("clip_status: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.readingMinutes?.let {
                append("reading_minutes: ").append(it).append("\n")
            }
            meta.linkedMediaUri?.let {
                append("linked_media: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.clipType?.let {
                append("clip_type: \"").append(escapeYamlString(it)).append("\"\n")
            }
            if (meta.tags.isNotEmpty()) {
                append("tags:\n")
                for (tag in meta.tags) {
                    append("  - \"").append(escapeYamlString(tag)).append("\"\n")
                }
            }
            if (meta.aiTags.isNotEmpty()) {
                append("ai_tags:\n")
                for (tag in meta.aiTags) {
                    append("  - \"").append(escapeYamlString(tag)).append("\"\n")
                }
            }
            if (meta.aiEnriched) {
                append("ai_enriched: true\n")
            }
            if (meta.listIds.isNotEmpty()) {
                append("lists:\n")
                for (listId in meta.listIds) {
                    append("  - \"").append(escapeYamlString(listId)).append("\"\n")
                }
            }
            append("---\n\n")
            append(body)
            if (!body.endsWith("\n")) append("\n")
        }
    }

    /**
     * Parses YAML frontmatter tolerantly for both LF (`\n`) and CRLF (`\r\n`) files.
     */
    fun parseMarkdownWithFrontmatter(rawMarkdown: String, fallbackTitle: String = "Note"): ParsedVaultNote {
        val normalized = rawMarkdown.replace("\r\n", "\n")
        val fmRegex = Regex("^---\\n([\\s\\S]*?)\\n---\\n?")
        val match = fmRegex.find(normalized)
        if (match == null) {
            return ParsedVaultNote(
                metadata = VaultNoteMetadata(title = fallbackTitle),
                body = normalized.trim()
            )
        }
        val fmBlock = match.groupValues[1]
        val body = normalized.substring(match.range.last + 1).trim()

        var id = UUID.randomUUID().toString().replace("-", "")
        var title = fallbackTitle
        var created = nowIsoUtc()
        var updated = created
        var sourceUrl: String? = null
        var canonicalUrl: String? = null
        var summary: String? = null
        var author: String? = null
        var siteName: String? = null
        var thumbnailUrl: String? = null
        var archivePath: String? = null
        var category: String? = null
        var isPinned = false
        var isArchived = false
        var isRead = false
        var readingProgress = 0f
        var publishedIso: String? = null
        var clipStatus: String? = null
        var readingMinutes: Int? = null
        var linkedMedia: String? = null
        var clipType: String? = null
        val tags = ArrayList<String>()
        val aiTags = ArrayList<String>()
        var aiEnriched = false
        val listIds = ArrayList<String>()
        var activeListTarget: MutableList<String>? = null

        for (rawLine in fmBlock.lines()) {
            val line = rawLine.trimEnd()
            if (activeListTarget != null && line.trimStart().startsWith("- ")) {
                val item = unquoteYamlString(line.trimStart().removePrefix("- ").trim())
                if (item.isNotEmpty()) activeListTarget.add(item)
                continue
            }
            activeListTarget = null
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) continue
            val key = line.substring(0, colonIdx).trim().lowercase(Locale.ROOT)
            val value = unquoteYamlString(line.substring(colonIdx + 1).trim())
            when (key) {
                "id" -> if (value.isNotEmpty()) id = value
                "title" -> if (value.isNotEmpty()) title = value
                "date", "created" -> if (value.isNotEmpty()) created = value
                "updated" -> if (value.isNotEmpty()) updated = value
                "url" -> if (value.isNotEmpty()) sourceUrl = value
                "canonical_url" -> if (value.isNotEmpty()) canonicalUrl = value
                "summary" -> if (value.isNotEmpty()) summary = value
                "author" -> if (value.isNotEmpty()) author = value
                "site_name" -> if (value.isNotEmpty()) siteName = value
                "thumbnail" -> if (value.isNotEmpty()) thumbnailUrl = value
                "archive" -> if (value.isNotEmpty()) archivePath = value
                "category" -> if (value.isNotEmpty()) category = value
                "pinned" -> isPinned = value.equals("true", ignoreCase = true)
                "archived" -> isArchived = value.equals("true", ignoreCase = true)
                "read" -> isRead = value.equals("true", ignoreCase = true)
                "ai_enriched" -> aiEnriched = value.equals("true", ignoreCase = true)
                "reading_progress" -> readingProgress = (value.toFloatOrNull() ?: 0f).coerceIn(0f, 1f)
                "published" -> if (value.isNotEmpty()) publishedIso = value
                "clip_status" -> if (value.isNotEmpty()) clipStatus = value
                "reading_minutes" -> readingMinutes = value.toIntOrNull()
                "linked_media" -> if (value.isNotEmpty()) linkedMedia = value
                "clip_type" -> if (value.isNotEmpty()) clipType = value
                "tags" -> {
                    if (value.isEmpty()) {
                        activeListTarget = tags
                    } else if (value.startsWith("[") && value.endsWith("]")) {
                        value.removeSurrounding("[", "]")
                            .split(',')
                            .map { unquoteYamlString(it.trim()) }
                            .filter { it.isNotEmpty() }
                            .forEach { tags.add(it) }
                    }
                }
                "ai_tags" -> {
                    if (value.isEmpty()) {
                        activeListTarget = aiTags
                    } else if (value.startsWith("[") && value.endsWith("]")) {
                        value.removeSurrounding("[", "]")
                            .split(',')
                            .map { unquoteYamlString(it.trim()) }
                            .filter { it.isNotEmpty() }
                            .forEach { aiTags.add(it) }
                    }
                }
                "lists" -> {
                    if (value.isEmpty()) {
                        activeListTarget = listIds
                    } else if (value.startsWith("[") && value.endsWith("]")) {
                        value.removeSurrounding("[", "]")
                            .split(',')
                            .map { unquoteYamlString(it.trim()) }
                            .filter { it.isNotEmpty() }
                            .forEach { listIds.add(it) }
                    }
                }
            }
        }

        return ParsedVaultNote(
            metadata = VaultNoteMetadata(
                id = id,
                title = title,
                createdIso = created,
                updatedIso = updated,
                sourceUrl = sourceUrl,
                canonicalUrl = canonicalUrl,
                summary = summary,
                author = author,
                siteName = siteName,
                thumbnailUrl = thumbnailUrl,
                archivePath = archivePath,
                category = category,
                isPinned = isPinned,
                isArchived = isArchived,
                isRead = isRead,
                readingProgress = readingProgress,
                publishedIso = publishedIso,
                clipStatus = clipStatus,
                readingMinutes = readingMinutes,
                linkedMediaUri = linkedMedia,
                clipType = clipType,
                tags = tags.distinct(),
                aiTags = aiTags.distinct(),
                aiEnriched = aiEnriched,
                listIds = listIds.distinct()
            ),
            body = body
        )
    }

    internal fun nowIsoUtc(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }

    private fun escapeYamlString(value: String): String {
        return value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
    }

    private fun unquoteYamlString(value: String): String {
        val trimmed = value.trim()
        val unquoted = if (trimmed.length >= 2 &&
            ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) ||
                (trimmed.startsWith("'") && trimmed.endsWith("'")))
        ) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }
        return unquoted
            .replace("\\n", "\n")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }

    private fun decodeBasicHtmlEntities(input: String): String {
        return input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[^\\p{L}\\p{N}\\s._-]"), "")
            .trim()
            .replace(Regex("\\s+"), "_")
            .take(80)
            .ifBlank { "Note_${System.currentTimeMillis()}" }
    }

    private fun resolveUniqueFile(dir: File, fileName: String): File {
        val candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val stem = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "")
        var idx = 1
        while (true) {
            val next = File(dir, if (ext.isNotEmpty()) "${stem}_$idx.$ext" else "${stem}_$idx")
            if (!next.exists()) return next
            idx++
        }
    }
}

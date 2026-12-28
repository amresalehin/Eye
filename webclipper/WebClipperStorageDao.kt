package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkStore
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.pkm.vault.VaultNoteMetadata

internal object WebClipperStorageDao {

    private val _clipsVersion = MutableStateFlow(0L)
    val clipsVersion: StateFlow<Long> = _clipsVersion.asStateFlow()

    // Fast in-memory metadata cache keyed by absolutePath -> (fingerprint, WebClipRecord)
    private val clipCache = ConcurrentHashMap<String, Pair<String, WebClipRecord>>()
    internal val canonicalPathIndex = ConcurrentHashMap<String, String>()

    internal fun notifyClipsChanged() {
        _clipsVersion.value = _clipsVersion.value + 1L
    }

    fun setClipLists(context: Context, file: File, listIds: List<String>): WebClipRecord? {
        val cleanIds = listIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return updateClipMetadata(context, file) { it.copy(listIds = cleanIds) }
    }

    fun findClipByCanonicalUrlCached(context: Context, canonicalUrl: String): File? {
        val key = canonicalUrl.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return null
        canonicalPathIndex[key]?.let { path ->
            val f = File(path)
            if (f.exists() && f.isFile) return f else canonicalPathIndex.remove(key)
        }
        val found = KnowledgeVaultManager.findClipByCanonicalUrl(context, canonicalUrl)
        if (found != null) {
            canonicalPathIndex[key] = found.absolutePath
        }
        return found
    }

    fun togglePin(context: Context, file: File): WebClipRecord? =
        updateClipMetadata(context, file) { it.copy(isPinned = !it.isPinned) }

    fun toggleArchive(context: Context, file: File): WebClipRecord? {
        val rules = WebClipperSettingsStore.getSettings(context).rules.filter { it.trigger == WebClipRuleTrigger.ON_ARCHIVE }
        return updateClipMetadata(context, file) { meta ->
            val nextArchived = !meta.isArchived
            val base = meta.copy(isArchived = nextArchived)
            if (nextArchived && rules.isNotEmpty()) WebClipperSettingsStore.applyRulesToMetadata(base, rules) else base
        }
    }

    fun toggleRead(context: Context, file: File): WebClipRecord? {
        val autoArchive = WebClipperSettingsStore.getSettings(context).autoArchiveOnRead
        return updateClipMetadata(context, file) { meta ->
            val nextRead = !meta.isRead
            meta.copy(
                isRead = nextRead,
                isArchived = if (nextRead && autoArchive) true else meta.isArchived
            )
        }
    }

    fun markRead(context: Context, file: File, isRead: Boolean): WebClipRecord? {
        val autoArchive = WebClipperSettingsStore.getSettings(context).autoArchiveOnRead
        return updateClipMetadata(context, file) { meta ->
            meta.copy(
                isRead = isRead,
                isArchived = if (isRead && autoArchive) true else meta.isArchived
            )
        }
    }

    fun updateReadingProgress(context: Context, file: File, progress: Float): WebClipRecord? {
        val clamped = progress.coerceIn(0f, 1f)
        val autoArchive = WebClipperSettingsStore.getSettings(context).autoArchiveOnRead
        val reachedEnd = clamped >= 0.90f
        return updateClipMetadata(context, file, notifyListeners = false) { meta ->
            val nextRead = meta.isRead || reachedEnd
            meta.copy(
                readingProgress = max(meta.readingProgress, clamped),
                isRead = nextRead,
                isArchived = if (reachedEnd && autoArchive) true else meta.isArchived
            )
        }
    }

    fun bulkMarkRead(context: Context, files: List<File>, isRead: Boolean) {
        files.forEach { markRead(context, it, isRead) }
        notifyClipsChanged()
    }

    /**
     * Renames a bookmark tag (and any slash-delimited child tags) across all active clips.
     */
    fun renameTag(context: Context, oldTag: String, newTag: String): Int {
        val oldClean = oldTag.trim().trimStart('#').trim('/')
        val newClean = newTag.trim().trimStart('#').trim('/')
        if (oldClean.isEmpty() || newClean.isEmpty() || oldClean.equals(newClean, ignoreCase = true)) return 0
        var updatedCount = 0
        fun remap(raw: String): String {
            val clean = raw.trim().trimStart('#').trim('/')
            return when {
                clean.equals(oldClean, ignoreCase = true) -> newClean
                clean.startsWith("$oldClean/", ignoreCase = true) -> newClean + clean.substring(oldClean.length)
                else -> raw
            }
        }
        listClips(context).forEach { clip ->
            val nextTags = normalizeBookmarkTags(clip.tags.map(::remap))
            val nextAiTags = normalizeBookmarkTags(clip.aiTags.map(::remap))
            if (nextTags != clip.tags || nextAiTags != clip.aiTags) {
                updateClipMetadata(context, clip.file) { meta ->
                    meta.copy(tags = nextTags, aiTags = nextAiTags)
                }
                updatedCount++
            }
        }
        return updatedCount
    }

    /**
     * Deletes a bookmark tag (and optionally its slash-delimited child tags) across all active clips.
     */
    fun deleteTag(context: Context, tagPath: String, includeChildren: Boolean = true): Int {
        val target = tagPath.trim().trimStart('#').trim('/')
        if (target.isEmpty()) return 0
        var updatedCount = 0
        fun matches(raw: String): Boolean {
            val clean = raw.trim().trimStart('#').trim('/')
            return clean.equals(target, ignoreCase = true) ||
                (includeChildren && clean.startsWith("$target/", ignoreCase = true))
        }
        listClips(context).forEach { clip ->
            val nextTags = clip.tags.filterNot(::matches)
            val nextAiTags = clip.aiTags.filterNot(::matches)
            if (nextTags.size != clip.tags.size || nextAiTags.size != clip.aiTags.size) {
                updateClipMetadata(context, clip.file) { meta ->
                    meta.copy(tags = nextTags, aiTags = nextAiTags)
                }
                updatedCount++
            }
        }
        return updatedCount
    }

    fun bulkAddTags(context: Context, files: List<File>, tagsToAdd: List<String>) {
        val clean = normalizeBookmarkTags(tagsToAdd)
        if (clean.isEmpty()) return
        val rules = WebClipperSettingsStore.getSettings(context).rules.filter { it.trigger == WebClipRuleTrigger.ON_TAG_CHANGE }
        files.forEach { file ->
            updateClipMetadata(context, file, notifyListeners = false) { meta ->
                val updated = meta.copy(
                    tags = normalizeBookmarkTags(meta.tags + clean),
                    aiTags = normalizeBookmarkTags(meta.aiTags)
                        .filterNot { ai -> clean.any { it.equals(ai, ignoreCase = true) } }
                )
                if (rules.isNotEmpty()) WebClipperSettingsStore.applyRulesToMetadata(updated, rules) else updated
            }
        }
        notifyClipsChanged()
    }

    fun updateTags(context: Context, file: File, tags: List<String>): WebClipRecord? {
        val cleanTags = normalizeBookmarkTags(tags)
        val rules = WebClipperSettingsStore.getSettings(context).rules.filter { it.trigger == WebClipRuleTrigger.ON_TAG_CHANGE }
        return updateClipMetadata(context, file) { meta ->
            val cleanLower = cleanTags.map { it.lowercase(Locale.ROOT) }.toSet()
            val updated = meta.copy(
                tags = cleanTags,
                aiTags = normalizeBookmarkTags(meta.aiTags)
                    .filter { it.lowercase(Locale.ROOT) in cleanLower }
            )
            if (rules.isNotEmpty()) WebClipperSettingsStore.applyRulesToMetadata(updated, rules) else updated
        }
    }

    fun addHighlight(
        context: Context,
        file: File,
        highlightText: String,
        note: String? = null,
        color: String = "yellow"
    ): WebClipRecord? {
        val clean = highlightText.trim()
        if (clean.isEmpty() || !file.exists()) return null
        val safeColor = color.lowercase(Locale.ROOT).takeIf { it in setOf("yellow", "green", "blue", "pink") } ?: "yellow"
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, fallbackTitle = file.nameWithoutExtension)
            val updatedBody = ReadItLaterParsers.insertHighlightIntoBody(
                body = parsed.body,
                highlightText = clean,
                note = note,
                color = safeColor
            )
            val updatedMeta = parsed.metadata.copy(updatedIso = KnowledgeVaultManager.nowIsoUtc())
            file.writeText(
                KnowledgeVaultManager.renderMarkdownWithFrontmatter(updatedMeta, updatedBody),
                Charsets.UTF_8
            )
            invalidateCacheFor(file)
            UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, file, isVaultRoot = true)
            notifyClipsChanged()
            parseClipFile(file)
        }.getOrNull()
    }

    fun updatePersonalNote(context: Context, file: File, note: String): WebClipRecord? {
        if (!file.exists()) return null
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, fallbackTitle = file.nameWithoutExtension)
            val updatedBody = ReadItLaterParsers.replacePersonalNoteInBody(parsed.body, note)
            val updatedMeta = parsed.metadata.copy(updatedIso = KnowledgeVaultManager.nowIsoUtc())
            file.writeText(
                KnowledgeVaultManager.renderMarkdownWithFrontmatter(updatedMeta, updatedBody),
                Charsets.UTF_8
            )
            invalidateCacheFor(file)
            UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, file, isVaultRoot = true)
            notifyClipsChanged()
            parseClipFile(file)
        }.getOrNull()
    }

    fun listAllHighlights(context: Context): List<ClipHighlight> {
        val clips = listClips(context)
        val all = ArrayList<ClipHighlight>()
        for (clip in clips) {
            if (clip.highlightsCount <= 0) continue
            val body = readClipBody(clip.file)
            all.addAll(
                ReadItLaterParsers.parseHighlightsFromBody(
                    body = body,
                    clipFile = clip.file,
                    clipTitle = clip.title,
                    clipDomain = clip.domain,
                    clipUrl = clip.url
                )
            )
        }
        return all
    }

    /**
     * Full-text search across bookmark metadata AND saved article body content.
     * Returns matched clips paired with an optional body snippet when the match occurred in the body.
     */

    fun readClipBody(file: File): String {
        if (!file.exists()) return ""
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, file.nameWithoutExtension).body
        }.getOrDefault("")
    }

    internal fun updateClipMetadata(
        context: Context,
        file: File,
        notifyListeners: Boolean = true,
        transform: (VaultNoteMetadata) -> VaultNoteMetadata
    ): WebClipRecord? {
        if (!file.exists()) return null
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, fallbackTitle = file.nameWithoutExtension)
            val transformedMeta = transform(parsed.metadata)
            val normalizedTags = normalizeBookmarkTags(transformedMeta.tags)
            val normalizedTagKeys = normalizedTags.map { it.lowercase(Locale.ROOT) }.toSet()
            val updatedMeta = transformedMeta.copy(
                category = null,
                tags = normalizedTags,
                aiTags = normalizeBookmarkTags(transformedMeta.aiTags)
                    .filter { it.lowercase(Locale.ROOT) in normalizedTagKeys },
                updatedIso = KnowledgeVaultManager.nowIsoUtc()
            )
            file.writeText(
                KnowledgeVaultManager.renderMarkdownWithFrontmatter(updatedMeta, parsed.body),
                Charsets.UTF_8
            )
            invalidateCacheFor(file)
            UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, file, isVaultRoot = true)
            if (notifyListeners) notifyClipsChanged()
            parseClipFile(file)
        }.getOrNull()
    }

    fun resolveArchiveOutputFile(context: Context, clipFile: File): File {
        val dir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/archives").apply { mkdirs() }
        return File(dir, "${clipFile.nameWithoutExtension}.mht")
    }

    fun attachArchivePath(context: Context, clipFile: File, archivePath: String) {
        updateClipMetadata(context, clipFile) { it.copy(archivePath = archivePath) }
    }

    fun listClips(context: Context): List<WebClipRecord> {
        val clipsDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips")
        if (!clipsDir.exists() || !clipsDir.isDirectory) return emptyList()
        val files = clipsDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            ?: return emptyList()
        val appCtx = context.applicationContext
        val migrationPrefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!migrationPrefs.getBoolean(KEY_BOOKMARK_CATEGORY_MIGRATION, false)) {
            var migrationComplete = true
            files.forEach { file ->
                val metadata = runCatching {
                    val raw = file.readText(Charsets.UTF_8)
                    KnowledgeVaultManager.parseMarkdownWithFrontmatter(
                        raw,
                        fallbackTitle = file.nameWithoutExtension
                    ).metadata
                }.getOrElse {
                    migrationComplete = false
                    return@forEach
                }
                if (metadata.category != null) {
                    // updateClipMetadata clears the legacy field and re-indexes only this bookmark.
                    if (updateClipMetadata(appCtx, file, notifyListeners = false) { it } == null) {
                        migrationComplete = false
                    }
                }
            }
            if (migrationComplete) {
                migrationPrefs.edit().putBoolean(KEY_BOOKMARK_CATEGORY_MIGRATION, true).apply()
            }
        }

        val activePaths = files.mapTo(HashSet()) { it.absolutePath }
        clipCache.keys.retainAll(activePaths)
        return files
            .mapNotNull { parseClipFile(it) }
            .sortedWith(compareByDescending<WebClipRecord> { it.isPinned }.thenByDescending { it.createdMillis })
    }

    private const val TRASH_RETENTION_MS = 90L * 24L * 60L * 60L * 1000L

    private fun resolveTrashDir(context: Context): File =
        File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash").apply { mkdirs() }

    fun moveToTrash(context: Context, record: WebClipRecord): File? {
        if (!record.file.exists()) return null
        return runCatching {
            val trashDir = resolveTrashDir(context)
            var dest = File(trashDir, record.file.name)
            var counter = 1
            while (dest.exists()) {
                dest = File(trashDir, "${record.file.nameWithoutExtension}_$counter.${record.file.extension}")
                counter++
            }
            val moved = record.file.renameTo(dest) || run {
                record.file.copyTo(dest, overwrite = true)
                record.file.delete()
            }
            if (!moved) return null
            dest.setLastModified(System.currentTimeMillis())
            invalidateCacheFor(record.file)
            record.canonicalUrl?.lowercase(Locale.ROOT)?.let { canonicalPathIndex.remove(it) }
            val noteUri = KnowledgeUri.forNote(record.file.absolutePath)
            KnowledgeLinkStore.getInstance(context).deleteSource(noteUri)
            runCatching { MediaKnowledgeStore.getInstance(context).deleteDocument(noteUri) }
            KnowledgeLinkEvents.notifyChanged()
            notifyClipsChanged()
            dest
        }.getOrNull()
    }

    fun restoreFromTrash(context: Context, trashedFile: File): WebClipRecord? {
        if (!trashedFile.exists()) return null
        return runCatching {
            val clipsDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips").apply { mkdirs() }
            var dest = File(clipsDir, trashedFile.name)
            var counter = 1
            while (dest.exists()) {
                dest = File(clipsDir, "${trashedFile.nameWithoutExtension}_restored_$counter.${trashedFile.extension}")
                counter++
            }
            val moved = trashedFile.renameTo(dest) || run {
                trashedFile.copyTo(dest, overwrite = true)
                trashedFile.delete()
            }
            if (!moved) return null
            invalidateCacheFor(dest)
            UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, dest, isVaultRoot = true)
            notifyClipsChanged()
            parseClipFile(dest)
        }.getOrNull()
    }

    fun listTrashedClips(context: Context): List<WebClipRecord> {
        val trashDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash")
        if (!trashDir.exists() || !trashDir.isDirectory) return emptyList()
        return trashDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            ?.mapNotNull { parseClipFile(it) }
            ?.sortedByDescending { it.file.lastModified() }
            .orEmpty()
    }

    fun purgeExpiredTrash(context: Context): Int {
        val trashDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash")
        if (!trashDir.exists() || !trashDir.isDirectory) return 0
        val cutoff = System.currentTimeMillis() - TRASH_RETENTION_MS
        var purged = 0
        trashDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            ?.forEach { file ->
                if (file.lastModified() in 1L until cutoff) {
                    if (cleanupClipArtifacts(context, file, parseClipFile(file))) {
                        purged++
                    }
                }
            }
        if (purged > 0) notifyClipsChanged()
        return purged
    }

    private fun cleanupClipArtifacts(context: Context, file: File, record: WebClipRecord?): Boolean {
        runCatching {
            record?.archivePath?.let { path ->
                val f = File(path)
                if (f.exists()) f.delete()
            }
            val clipId = record?.id
            if (!clipId.isNullOrBlank()) {
                val vaultRoot = KnowledgeVaultManager.resolveVaultRoot(context)
                val assetsDir = File(vaultRoot, "clips/assets/$clipId")
                if (assetsDir.exists()) assetsDir.deleteRecursively()
                val thumbFile = File(vaultRoot, "clips/assets/thumb_$clipId.jpg")
                if (thumbFile.exists()) thumbFile.delete()
            }
            invalidateCacheFor(file)
            record?.canonicalUrl?.lowercase(Locale.ROOT)?.let { canonicalPathIndex.remove(it) }
            val noteUri = KnowledgeUri.forNote(file.absolutePath)
            KnowledgeLinkStore.getInstance(context).deleteSource(noteUri)
            runCatching { MediaKnowledgeStore.getInstance(context).deleteDocument(noteUri) }
            KnowledgeLinkEvents.notifyChanged()
        }
        return !file.exists() || runCatching { file.delete() }.getOrDefault(false)
    }

    fun emptyTrash(context: Context): Int {
        val trashDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash")
        if (!trashDir.exists() || !trashDir.isDirectory) return 0
        var removed = 0
        trashDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                if (cleanupClipArtifacts(context, file, parseClipFile(file))) removed++
            }
        }
        if (removed > 0) notifyClipsChanged()
        return removed
    }

    fun deleteClip(context: Context, record: WebClipRecord) {
        runCatching {
            record.archivePath?.let { path ->
                val f = File(path)
                if (f.exists()) f.delete()
            }
            val vaultRoot = KnowledgeVaultManager.resolveVaultRoot(context)
            val assetsDir = File(vaultRoot, "clips/assets/${record.id}")
            if (assetsDir.exists()) assetsDir.deleteRecursively()
            val thumbFile = File(vaultRoot, "clips/assets/thumb_${record.id}.jpg")
            if (thumbFile.exists()) thumbFile.delete()
            if (record.file.exists()) record.file.delete()
            invalidateCacheFor(record.file)
            record.canonicalUrl?.lowercase(Locale.ROOT)?.let { canonicalPathIndex.remove(it) }
            val noteUri = KnowledgeUri.forNote(record.file.absolutePath)
            KnowledgeLinkStore.getInstance(context).deleteSource(noteUri)
            runCatching { MediaKnowledgeStore.getInstance(context).deleteDocument(noteUri) }
            KnowledgeLinkEvents.notifyChanged()
            notifyClipsChanged()
        }
    }

    internal fun invalidateCacheFor(file: File) {
        clipCache.remove(file.absolutePath)
    }

    fun parseClipFile(file: File): WebClipRecord? {
        if (!file.exists() || !file.isFile) return null
        val fp = "${file.length()}:${file.lastModified()}"
        clipCache[file.absolutePath]?.let { (cachedFp, cachedRecord) ->
            if (cachedFp == fp) return cachedRecord
        }
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(
                rawMarkdown = raw,
                fallbackTitle = file.nameWithoutExtension.replace('_', ' ')
            )
            val meta = parsed.metadata
            val createdMillis = WebClipperNetworkGuard.parseIsoToMillis(meta.createdIso) ?: file.lastModified()
            val domain = WebClipperNetworkGuard.extractDomain(meta.sourceUrl)
            val thumb = meta.thumbnailUrl?.takeIf { it.isNotBlank() } ?: WebClipperDomExtractor.resolveVideoFallbackThumbnail(meta.sourceUrl)
            val canonical = meta.canonicalUrl ?: WebClipperNetworkGuard.canonicalizeUrl(meta.sourceUrl)
            val highlightsCount = ReadItLaterParsers.parseHighlightsFromBody(parsed.body).size
            val status = meta.clipStatus?.takeIf { it.isNotBlank() }
                ?: if (meta.summary == "Fetching article in background…") "pending" else "ready"
            val record = WebClipRecord(
                file = file,
                id = meta.id,
                title = meta.title.ifBlank { file.nameWithoutExtension },
                url = meta.sourceUrl,
                canonicalUrl = canonical,
                domain = domain,
                summary = meta.summary,
                author = meta.author,
                siteName = meta.siteName,
                thumbnailUrl = thumb,
                archivePath = meta.archivePath?.takeIf { File(it).exists() },
                isPinned = meta.isPinned,
                isArchived = meta.isArchived,
                isVideo = WebClipperNetworkGuard.isVideoUrl(meta.sourceUrl),
                readingMinutes = meta.readingMinutes ?: WebClipperNetworkGuard.estimateReadingMinutes(parsed.body),
                tags = normalizeBookmarkTags(meta.tags),
                createdMillis = createdMillis,
                sizeBytes = file.length(),
                isRead = meta.isRead,
                readingProgress = meta.readingProgress,
                publishedIso = meta.publishedIso,
                clipStatus = status,
                highlightsCount = highlightsCount,
                clipType = meta.clipType?.takeIf { it.isNotBlank() }
                    ?: if (meta.sourceUrl.isNullOrBlank()) "note" else "link",
                aiTags = normalizeBookmarkTags(meta.aiTags),
                aiEnriched = meta.aiEnriched,
                listIds = meta.listIds
            )
            clipCache[file.absolutePath] = fp to record
            canonical?.lowercase(Locale.ROOT)?.let { canonicalPathIndex[it] = file.absolutePath }
            record
        }.getOrNull()
    }

}

package com.amresalehin.emre.bookmarks

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer
import com.amresalehin.emre.notes.VaultNoteMetadata

internal object WebClipperStorageDao : WebClipperStorageContract {

    private val _clipsVersion = MutableStateFlow(0L)
    override val clipsVersion: StateFlow<Long> = _clipsVersion.asStateFlow()

    // Fast in-memory metadata cache keyed by absolutePath -> (fingerprint, WebClipRecord)
    internal val clipCache = ConcurrentHashMap<String, Pair<String, WebClipRecord>>()
    internal val canonicalPathIndex = ConcurrentHashMap<String, String>()
    private val fileLocks = ConcurrentHashMap<String, Any>()

    internal inline fun <T> withFileLock(file: File, block: () -> T): T {
        val lock = fileLocks.computeIfAbsent(file.absolutePath) { Any() }
        return synchronized(lock) { block() }
    }

    internal fun writeTextAtomic(file: File, content: String) {
        val parent = file.parentFile
        if (parent != null && parent.exists()) {
            val tmp = File(parent, ".${file.name}.${System.nanoTime()}.tmp")
            try {
                tmp.writeText(content, Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(content, Charsets.UTF_8)
                    tmp.delete()
                }
                return
            } catch (_: Throwable) {
                runCatching { tmp.delete() }
            }
        }
        file.writeText(content, Charsets.UTF_8)
    }

    internal fun notifyClipsChanged() {
        _clipsVersion.value = _clipsVersion.value + 1L
    }

    override fun findClipByCanonicalUrlCached(context: Context, canonicalUrl: String): File? {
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

    /**
     * Full-text search across bookmark metadata AND saved article body content.
     * Returns matched clips paired with an optional body snippet when the match occurred in the body.
     */

    override fun readClipBody(file: File): String {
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
        return withFileLock(file) {
            if (!file.exists()) return@withFileLock null
            runCatching {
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
                writeTextAtomic(
                    file,
                    KnowledgeVaultManager.renderMarkdownWithFrontmatter(updatedMeta, parsed.body)
                )
                invalidateCacheFor(file)
                UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, file, isVaultRoot = true)
                if (notifyListeners) notifyClipsChanged()
                parseClipFile(file)
            }.getOrNull()
        }
    }

    override fun resolveArchiveOutputFile(context: Context, clipFile: File): File {
        val dir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/archives").apply { mkdirs() }
        return File(dir, "${clipFile.nameWithoutExtension}.mht")
    }

    override fun attachArchivePath(context: Context, clipFile: File, archivePath: String) {
        updateClipMetadata(context, clipFile) { it.copy(archivePath = archivePath) }
    }

    override fun listClips(context: Context): List<WebClipRecord> {
        val clipsDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips")
        if (!clipsDir.exists() || !clipsDir.isDirectory) return emptyList()
        val files = clipsDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            ?: return emptyList()
        val appCtx = context.applicationContext
        val migrationPrefs = appCtx.getSharedPreferences(WebClipperSettingsStore.PREFS_NAME, Context.MODE_PRIVATE)
        if (!migrationPrefs.getBoolean(WebClipperSettingsStore.KEY_BOOKMARK_CATEGORY_MIGRATION, false)) {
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
                migrationPrefs.edit().putBoolean(WebClipperSettingsStore.KEY_BOOKMARK_CATEGORY_MIGRATION, true).apply()
            }
        }

        val activePaths = files.mapTo(HashSet()) { it.absolutePath }
        val clipsPrefix = clipsDir.absolutePath + File.separator
        val trashPrefix = File(clipsDir, ".trash").absolutePath + File.separator
        clipCache.keys.removeAll { path ->
            path.startsWith(clipsPrefix) && !path.startsWith(trashPrefix) && path !in activePaths
        }
        return files
            .mapNotNull { parseClipFile(it) }
            .sortedWith(compareByDescending<WebClipRecord> { it.isPinned }.thenByDescending { it.createdMillis })
    }

    internal fun invalidateCacheFor(file: File) {
        clipCache.remove(file.absolutePath)
    }

    override fun parseClipFile(file: File): WebClipRecord? {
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
            val highlightsCount = BookmarkParsers.parseHighlightsFromBody(parsed.body).size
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

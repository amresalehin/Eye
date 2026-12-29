package com.amresalehin.emre.bookmarks

import android.content.Context
import java.io.File
import java.util.Locale
import kotlin.math.max
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer

internal object WebClipperMetadataMutator : WebClipperMetadataContract {

    override fun setClipLists(context: Context, file: File, listIds: List<String>): WebClipRecord? {
        val cleanIds = listIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return WebClipperStorageDao.updateClipMetadata(context, file) { it.copy(listIds = cleanIds) }
    }

    override fun togglePin(context: Context, file: File): WebClipRecord? =
        WebClipperStorageDao.updateClipMetadata(context, file) { it.copy(isPinned = !it.isPinned) }

    override fun toggleArchive(context: Context, file: File): WebClipRecord? {
        val rules = WebClipperSettingsStore.getSettings(context).rules.filter { it.trigger == WebClipRuleTrigger.ON_ARCHIVE }
        return WebClipperStorageDao.updateClipMetadata(context, file) { meta ->
            val nextArchived = !meta.isArchived
            val base = meta.copy(isArchived = nextArchived)
            if (nextArchived && rules.isNotEmpty()) WebClipperRulesAndListsStore.applyRulesToMetadata(base, rules) else base
        }
    }

    override fun toggleRead(context: Context, file: File): WebClipRecord? {
        val autoArchive = WebClipperSettingsStore.getSettings(context).autoArchiveOnRead
        return WebClipperStorageDao.updateClipMetadata(context, file) { meta ->
            val nextRead = !meta.isRead
            meta.copy(
                isRead = nextRead,
                isArchived = if (nextRead && autoArchive) true else meta.isArchived
            )
        }
    }

    override fun markRead(context: Context, file: File, isRead: Boolean): WebClipRecord? {
        val autoArchive = WebClipperSettingsStore.getSettings(context).autoArchiveOnRead
        return WebClipperStorageDao.updateClipMetadata(context, file) { meta ->
            meta.copy(
                isRead = isRead,
                isArchived = if (isRead && autoArchive) true else meta.isArchived
            )
        }
    }

    override fun updateReadingProgress(context: Context, file: File, progress: Float): WebClipRecord? {
        val clamped = progress.coerceIn(0f, 1f)
        val autoArchive = WebClipperSettingsStore.getSettings(context).autoArchiveOnRead
        val reachedEnd = clamped >= 0.90f
        return WebClipperStorageDao.updateClipMetadata(context, file, notifyListeners = true) { meta ->
            val nextRead = meta.isRead || reachedEnd
            meta.copy(
                readingProgress = max(meta.readingProgress, clamped),
                isRead = nextRead,
                isArchived = if (reachedEnd && autoArchive) true else meta.isArchived
            )
        }
    }

    override fun bulkMarkRead(context: Context, files: List<File>, isRead: Boolean) {
        if (files.isEmpty()) return
        val autoArchive = WebClipperSettingsStore.getSettings(context).autoArchiveOnRead
        var updated = false
        files.forEach { file ->
            val res = WebClipperStorageDao.updateClipMetadata(context, file, notifyListeners = false) { meta ->
                meta.copy(
                    isRead = isRead,
                    isArchived = if (isRead && autoArchive) true else meta.isArchived
                )
            }
            if (res != null) updated = true
        }
        if (updated) WebClipperStorageDao.notifyClipsChanged()
    }

    /**
     * Renames a bookmark tag (and any slash-delimited child tags) across all active clips.
     */
    override fun renameTag(context: Context, oldTag: String, newTag: String): Int {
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
        WebClipperStorageDao.listClips(context).forEach { clip ->
            val nextTags = normalizeBookmarkTags(clip.tags.map(::remap))
            val nextAiTags = normalizeBookmarkTags(clip.aiTags.map(::remap))
            if (nextTags != clip.tags || nextAiTags != clip.aiTags) {
                WebClipperStorageDao.updateClipMetadata(context, clip.file, notifyListeners = false) { meta ->
                    meta.copy(tags = nextTags, aiTags = nextAiTags)
                }
                updatedCount++
            }
        }
        if (updatedCount > 0) WebClipperStorageDao.notifyClipsChanged()
        return updatedCount
    }

    /**
     * Deletes a bookmark tag (and optionally its slash-delimited child tags) across all active clips.
     */
    override fun deleteTag(context: Context, tagPath: String, includeChildren: Boolean): Int {
        val target = tagPath.trim().trimStart('#').trim('/')
        if (target.isEmpty()) return 0
        var updatedCount = 0
        fun matches(raw: String): Boolean {
            val clean = raw.trim().trimStart('#').trim('/')
            return clean.equals(target, ignoreCase = true) ||
                (includeChildren && clean.startsWith("$target/", ignoreCase = true))
        }
        WebClipperStorageDao.listClips(context).forEach { clip ->
            val nextTags = clip.tags.filterNot(::matches)
            val nextAiTags = clip.aiTags.filterNot(::matches)
            if (nextTags.size != clip.tags.size || nextAiTags.size != clip.aiTags.size) {
                WebClipperStorageDao.updateClipMetadata(context, clip.file, notifyListeners = false) { meta ->
                    meta.copy(tags = nextTags, aiTags = nextAiTags)
                }
                updatedCount++
            }
        }
        if (updatedCount > 0) WebClipperStorageDao.notifyClipsChanged()
        return updatedCount
    }

    override fun bulkAddTags(context: Context, files: List<File>, tagsToAdd: List<String>) {
        val clean = normalizeBookmarkTags(tagsToAdd)
        if (clean.isEmpty()) return
        val rules = WebClipperSettingsStore.getSettings(context).rules.filter { it.trigger == WebClipRuleTrigger.ON_TAG_CHANGE }
        files.forEach { file ->
            WebClipperStorageDao.updateClipMetadata(context, file, notifyListeners = false) { meta ->
                val updated = meta.copy(
                    tags = normalizeBookmarkTags(meta.tags + clean),
                    aiTags = normalizeBookmarkTags(meta.aiTags)
                        .filterNot { ai -> clean.any { it.equals(ai, ignoreCase = true) } }
                )
                if (rules.isNotEmpty()) WebClipperRulesAndListsStore.applyRulesToMetadata(updated, rules) else updated
            }
        }
        WebClipperStorageDao.notifyClipsChanged()
    }

    override fun updateTags(context: Context, file: File, tags: List<String>): WebClipRecord? {
        val cleanTags = normalizeBookmarkTags(tags)
        val rules = WebClipperSettingsStore.getSettings(context).rules.filter { it.trigger == WebClipRuleTrigger.ON_TAG_CHANGE }
        return WebClipperStorageDao.updateClipMetadata(context, file) { meta ->
            val cleanLower = cleanTags.map { it.lowercase(Locale.ROOT) }.toSet()
            val updated = meta.copy(
                tags = cleanTags,
                aiTags = normalizeBookmarkTags(meta.aiTags)
                    .filter { it.lowercase(Locale.ROOT) in cleanLower }
            )
            if (rules.isNotEmpty()) WebClipperRulesAndListsStore.applyRulesToMetadata(updated, rules) else updated
        }
    }

    override fun addHighlight(
        context: Context,
        file: File,
        highlightText: String,
        note: String?,
        color: String): WebClipRecord? {
        val clean = highlightText.trim()
        if (clean.isEmpty() || !file.exists()) return null
        val safeColor = color.lowercase(Locale.ROOT).takeIf { it in setOf("yellow", "green", "blue", "pink") } ?: "yellow"
        return WebClipperStorageDao.withFileLock(file) {
            if (!file.exists()) return@withFileLock null
            runCatching {
                val raw = file.readText(Charsets.UTF_8)
                val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, fallbackTitle = file.nameWithoutExtension)
                val updatedBody = BookmarkParsers.insertHighlightIntoBody(
                    body = parsed.body,
                    highlightText = clean,
                    note = note,
                    color = safeColor
                )
                val updatedMeta = parsed.metadata.copy(updatedIso = KnowledgeVaultManager.nowIsoUtc())
                WebClipperStorageDao.writeTextAtomic(
                    file,
                    KnowledgeVaultManager.renderMarkdownWithFrontmatter(updatedMeta, updatedBody)
                )
                WebClipperStorageDao.invalidateCacheFor(file)
                UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, file, isVaultRoot = true)
                WebClipperStorageDao.notifyClipsChanged()
                WebClipperStorageDao.parseClipFile(file)
            }.getOrNull()
        }
    }

    override fun updatePersonalNote(context: Context, file: File, note: String): WebClipRecord? {
        if (!file.exists()) return null
        return WebClipperStorageDao.withFileLock(file) {
            if (!file.exists()) return@withFileLock null
            runCatching {
                val raw = file.readText(Charsets.UTF_8)
                val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, fallbackTitle = file.nameWithoutExtension)
                val updatedBody = BookmarkParsers.replacePersonalNoteInBody(parsed.body, note)
                val updatedMeta = parsed.metadata.copy(updatedIso = KnowledgeVaultManager.nowIsoUtc())
                WebClipperStorageDao.writeTextAtomic(
                    file,
                    KnowledgeVaultManager.renderMarkdownWithFrontmatter(updatedMeta, updatedBody)
                )
                WebClipperStorageDao.invalidateCacheFor(file)
                UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, file, isVaultRoot = true)
                WebClipperStorageDao.notifyClipsChanged()
                WebClipperStorageDao.parseClipFile(file)
            }.getOrNull()
        }
    }

    override fun listAllHighlights(context: Context): List<ClipHighlight> {
        val clips = WebClipperStorageDao.listClips(context)
        val all = ArrayList<ClipHighlight>()
        for (clip in clips) {
            if (clip.highlightsCount <= 0) continue
            val body = WebClipperStorageDao.readClipBody(clip.file)
            all.addAll(
                BookmarkParsers.parseHighlightsFromBody(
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

}

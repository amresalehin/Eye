package com.amresalehin.emregallery.notes

import android.content.Context
import com.amresalehin.emregallery.core.catalog.MediaItem
import java.io.File
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.ai.rag.*

/**
 * Local-first Markdown Vault manager inspired by TagSpaces Web Clipper and Logseq daily notes.
 *
 * Stores plain `.md` files with YAML frontmatter under `<vaultRoot>/{notes,daily,clips}/`,
 * keeping every note human-readable, Rclone-syncable, and automatically linked into
 * [KnowledgeLinkStore].
 */
object KnowledgeVaultManager {

    // Vault root & indexed folder registry

    fun resolveVaultRoot(context: Context): File = VaultRootAndIndexRegistry.resolveVaultRoot(context = context)

    fun setCustomVaultRoot(context: Context, path: String?) = VaultRootAndIndexRegistry.setCustomVaultRoot(context = context, path = path)

    fun getIndexedFolders(context: Context): List<File> = VaultRootAndIndexRegistry.getIndexedFolders(context = context)

    fun addIndexedFolder(context: Context, path: String): Boolean = VaultRootAndIndexRegistry.addIndexedFolder(context = context, path = path)

    fun replaceIndexedFolders(context: Context, paths: Collection<String>) = VaultRootAndIndexRegistry.replaceIndexedFolders(context = context, paths = paths)

    fun removeIndexedFolder(context: Context, path: String) = VaultRootAndIndexRegistry.removeIndexedFolder(context = context, path = path)

    fun isFullStorageIndexingEnabled(context: Context): Boolean = VaultRootAndIndexRegistry.isFullStorageIndexingEnabled(context = context)

    fun setFullStorageIndexingEnabled(context: Context, enabled: Boolean) = VaultRootAndIndexRegistry.setFullStorageIndexingEnabled(context = context, enabled = enabled)

    fun resolveFullExternalStorageRoot(): File? = VaultRootAndIndexRegistry.resolveFullExternalStorageRoot()

    fun isFolderIndexed(context: Context, path: String): Boolean = VaultRootAndIndexRegistry.isFolderIndexed(context = context, path = path)

    fun getAllKnowledgeRoots(context: Context): List<Pair<File, Boolean>> = VaultRootAndIndexRegistry.getAllKnowledgeRoots(context = context)


    // Markdown note & daily note persistence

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
    ): File = VaultNoteWriter.saveMarkdownNote(context = context, title = title, body = body, tags = tags, sourceUrl = sourceUrl, linkedMediaUri = linkedMediaUri, subFolder = subFolder, vaultRootOverride = vaultRootOverride, canonicalUrl = canonicalUrl, summary = summary, author = author, siteName = siteName, thumbnailUrl = thumbnailUrl, archivePath = archivePath, category = category, clearCategory = clearCategory, isPinned = isPinned, isArchived = isArchived, isRead = isRead, readingProgress = readingProgress, publishedIso = publishedIso, clipStatus = clipStatus, readingMinutes = readingMinutes, clipType = clipType, aiTags = aiTags, aiEnriched = aiEnriched, listIds = listIds, createdIsoOverride = createdIsoOverride, existingFileOverride = existingFileOverride)

    fun promoteMediaToNote(
        context: Context,
        item: MediaItem,
        ocrText: String?,
        userNote: String?,
        tags: List<String> = emptyList(),
        vaultRootOverride: File? = null
    ): File = VaultNoteWriter.promoteMediaToNote(context = context, item = item, ocrText = ocrText, userNote = userNote, tags = tags, vaultRootOverride = vaultRootOverride)

    fun ensureDailyNoteFile(
        context: Context,
        dateMillis: Long = System.currentTimeMillis(),
        vaultRootOverride: File? = null
    ): File = VaultNoteWriter.ensureDailyNoteFile(context = context, dateMillis = dateMillis, vaultRootOverride = vaultRootOverride)

    fun appendToDailyNote(
        context: Context,
        entryText: String,
        linkedUri: String? = null,
        tags: List<String> = emptyList(),
        dateMillis: Long = System.currentTimeMillis(),
        vaultRootOverride: File? = null
    ): File = VaultNoteWriter.appendToDailyNote(context = context, entryText = entryText, linkedUri = linkedUri, tags = tags, dateMillis = dateMillis, vaultRootOverride = vaultRootOverride)


    // Web clip storage & deduplication

    fun findClipByCanonicalUrl(
        context: Context,
        canonicalUrl: String,
        vaultRootOverride: File? = null
    ): File? = VaultWebClipStore.findClipByCanonicalUrl(context = context, canonicalUrl = canonicalUrl, vaultRootOverride = vaultRootOverride)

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
    ): File = VaultWebClipStore.clipWebContentToVault(context = context, url = url, title = title, rawContent = rawContent, isHtml = isHtml, tags = tags, vaultRootOverride = vaultRootOverride, canonicalUrl = canonicalUrl, summary = summary, author = author, siteName = siteName, thumbnailUrl = thumbnailUrl, archivePath = archivePath, category = category, clearCategory = clearCategory, isPinned = isPinned, isArchived = isArchived, isRead = isRead, readingProgress = readingProgress, publishedIso = publishedIso, clipStatus = clipStatus, readingMinutes = readingMinutes, clipType = clipType, aiTags = aiTags, aiEnriched = aiEnriched, listIds = listIds, createdIsoOverride = createdIsoOverride, existingFileOverride = existingFileOverride)


    // Frontmatter codec & readable HTML extraction

    fun htmlToReadableText(html: String): String = VaultFrontmatterCodec.htmlToReadableText(html = html)

    fun renderMarkdownWithFrontmatter(meta: VaultNoteMetadata, body: String): String = VaultFrontmatterCodec.renderMarkdownWithFrontmatter(meta = meta, body = body)

    fun parseMarkdownWithFrontmatter(rawMarkdown: String, fallbackTitle: String = "Note"): ParsedVaultNote = VaultFrontmatterCodec.parseMarkdownWithFrontmatter(rawMarkdown = rawMarkdown, fallbackTitle = fallbackTitle)


    // Shared timestamp helper

    internal fun nowIsoUtc(): String = VaultIoHelpers.nowIsoUtc()
}

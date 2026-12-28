package com.amresalehin.emregallery.notes

import android.content.Context
import java.io.File
import com.amresalehin.emregallery.bookmarks.WebClipperEngine
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.ai.rag.*

/** Canonical-URL web-clip deduplication and vault persistence for clipped web content. */
internal object VaultWebClipStore {

    /**
     * Clips a shared web page or text snippet into `clips/` as clean Markdown with YAML frontmatter.
     */
    fun findClipByCanonicalUrl(
        context: Context,
        canonicalUrl: String,
        vaultRootOverride: File? = null
    ): File? {
        val root = vaultRootOverride ?: VaultRootAndIndexRegistry.resolveVaultRoot(context)
        val clipsDir = File(root, "clips")
        if (!clipsDir.exists() || !clipsDir.isDirectory) return null
        val target = canonicalUrl.trim()
        if (target.isEmpty()) return null
        return clipsDir.listFiles()?.firstOrNull { file ->
            if (!file.isFile || !file.extension.equals("md", ignoreCase = true)) return@firstOrNull false
            val meta = runCatching {
                VaultFrontmatterCodec.parseMarkdownWithFrontmatter(VaultIoHelpers.readUtf8Bounded(file, 32 * 1024), file.nameWithoutExtension).metadata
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
        val cleanedBody = if (isHtml) VaultFrontmatterCodec.htmlToReadableText(rawContent) else rawContent.trim()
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
        return VaultNoteWriter.saveMarkdownNote(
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
}

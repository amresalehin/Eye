package com.amresalehin.emregallery.notes

import android.content.Context
import com.amresalehin.emregallery.core.catalog.MediaItem
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.ai.rag.*

/** Markdown note creation/update, media-to-note promotion, and thread-safe daily note operations. */
internal object VaultNoteWriter {

    private val dailyNoteLock = Any()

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
        val root = vaultRootOverride ?: VaultRootAndIndexRegistry.resolveVaultRoot(context)
        val folder = File(root, subFolder).apply { mkdirs() }
        val cleanTitle = title.trim().ifBlank { "Untitled Note" }
        val slug = VaultIoHelpers.sanitizeFileName(cleanTitle)
        val targetFile = existingFileOverride ?: VaultIoHelpers.resolveUniqueFile(folder, "$slug.md")
        val existingMeta = existingFileOverride?.takeIf { it.exists() }?.let {
            runCatching { VaultFrontmatterCodec.parseMarkdownWithFrontmatter(VaultIoHelpers.readUtf8Bounded(it), cleanTitle).metadata }.getOrNull()
        }

        val meta = VaultNoteMetadata(
            id = existingMeta?.id ?: UUID.randomUUID().toString().replace("-", ""),
            title = cleanTitle,
            createdIso = createdIsoOverride ?: existingMeta?.createdIso ?: VaultIoHelpers.nowIsoUtc(),
            updatedIso = VaultIoHelpers.nowIsoUtc(),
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
        val content = VaultFrontmatterCodec.renderMarkdownWithFrontmatter(meta, body.trim())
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
        val root = vaultRootOverride ?: VaultRootAndIndexRegistry.resolveVaultRoot(appCtx)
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
            val initialContent = VaultFrontmatterCodec.renderMarkdownWithFrontmatter(meta, "# $dayStamp\n\n")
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
        val root = vaultRootOverride ?: VaultRootAndIndexRegistry.resolveVaultRoot(appCtx)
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
                VaultFrontmatterCodec.renderMarkdownWithFrontmatter(meta, "# $dayStamp\n\n$entryLine\n"),
                Charsets.UTF_8
            )
        } else {
            dailyFile.appendText("\n$entryLine\n", Charsets.UTF_8)
        }

        val fullText = VaultIoHelpers.readUtf8Bounded(dailyFile)
        runCatching {
            KnowledgeLinkStore.getInstance(appCtx).syncLinksFromText(
                sourceUri = KnowledgeUri.forNote(dailyFile.absolutePath),
                text = fullText
            )
            KnowledgeLinkEvents.notifyChanged()
        }
        dailyFile
    }
}

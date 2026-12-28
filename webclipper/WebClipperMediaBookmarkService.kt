package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.amresalehin.emregallery.intelligence.ocr.MlKitOcr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer

internal object WebClipperMediaBookmarkService {

    suspend fun saveQuickNoteBookmark(
        context: Context,
        title: String?,
        body: String,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cleanBody = body.trim()
        if (cleanBody.isEmpty()) return@withContext WebClipResult.Failed("Note body is empty")
        val settings = WebClipperSettingsStore.getSettings(appCtx)
        val effectiveTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: cleanBody.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(72)
            ?: "Quick Note"
        val mergedTags = LinkedHashSet<String>().apply {
            add("quick-note")
            tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach(::add)
        }
        val mergedLists = LinkedHashSet<String>(listIds.filter { it.isNotBlank() })
        var autoPin = false
        var autoArchive = false
        for (rule in settings.rules) {
            if (rule.trigger != WebClipRuleTrigger.ON_SAVE) continue
            if (WebClipperRulesAndListsStore.ruleMatchesValues(rule, null, effectiveTitle, mergedTags, "note")) {
                rule.addTags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach { mergedTags.add(it) }
                rule.addToListId?.takeIf { it.isNotBlank() }?.let { mergedLists.add(it) }
                if (rule.autoPin) autoPin = true
                if (rule.autoArchive) autoArchive = true
            }
        }
        val targetFile = runCatching {
            KnowledgeVaultManager.clipWebContentToVault(
                context = appCtx,
                url = null,
                title = effectiveTitle,
                rawContent = cleanBody,
                isHtml = false,
                tags = mergedTags.toList(),
                summary = cleanBody.replace(Regex("\\s+"), " ").take(180),
                clearCategory = true,
                isPinned = autoPin,
                isArchived = autoArchive,
                clipStatus = "ready",
                readingMinutes = WebClipperNetworkGuard.estimateReadingMinutes(cleanBody),
                clipType = "note",
                listIds = mergedLists.toList()
            )
        }.getOrElse { return@withContext WebClipResult.Failed(it.message ?: "Could not save note") }

        WebClipperStorageDao.invalidateCacheFor(targetFile)
        runCatching { UnifiedKnowledgeIndexer.indexSingleFile(appCtx, targetFile, isVaultRoot = true) }
        WebClipperStorageDao.notifyClipsChanged()
        val record = WebClipperStorageDao.parseClipFile(targetFile) ?: return@withContext WebClipResult.Failed("Saved note could not be parsed")
        WebClipResult.Saved(record = record, updatedExisting = false)
    }

    /**
     * Saves a shared or picked image as a Bookmark with on-device ML Kit OCR text extraction.
     */
    suspend fun saveImageBookmark(
        context: Context,
        imageUri: Uri,
        title: String? = null,
        note: String? = null,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val clipId = UUID.randomUUID().toString().replace("-", "")
        val displayName = resolveContentDisplayName(appCtx, imageUri)
        val ext = displayName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
            ?.takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") } ?: "jpg"
        val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips/assets").apply { mkdirs() }
        val localImageFile = File(assetsDir, "img_${clipId}.$ext")
        val copied = runCatching {
            appCtx.contentResolver.openInputStream(imageUri)?.use { input ->
                localImageFile.outputStream().use { output -> input.copyTo(output) }
            } != null && localImageFile.exists() && localImageFile.length() > 0L
        }.getOrDefault(false)
        if (!copied) {
            localImageFile.delete()
            return@withContext WebClipResult.Failed("Could not read image")
        }

        val ocrText = runCatching {
            MlKitOcr.recognize(appCtx, Uri.fromFile(localImageFile))
        }.getOrDefault("").trim()

        val effectiveTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: displayName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            ?: ocrText.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(64)
            ?: "Saved Image"

        val bodyMarkdown = buildString {
            appendLine("![$effectiveTitle](${localImageFile.absolutePath})")
            appendLine()
            if (!note.isNullOrBlank()) {
                appendLine(note.trim())
                appendLine()
            }
            if (ocrText.isNotBlank()) {
                appendLine("## Extracted Text (OCR)")
                appendLine()
                appendLine(ocrText)
            }
        }.trim()

        val settings = WebClipperSettingsStore.getSettings(appCtx)
        val mergedTags = LinkedHashSet<String>().apply {
            add("image")
            if (ocrText.isNotBlank()) add("ocr")
            tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach(::add)
        }
        val mergedAiTags = LinkedHashSet<String>()
        val mergedLists = LinkedHashSet<String>(listIds.filter { it.isNotBlank() })
        var summary = ocrText.replace(Regex("\\s+"), " ").take(180).takeIf { it.isNotBlank() } ?: note?.trim()?.take(180)
        var autoPin = false
        var autoArchive = false

        for (rule in settings.rules) {
            if (rule.trigger != WebClipRuleTrigger.ON_SAVE) continue
            if (WebClipperRulesAndListsStore.ruleMatchesValues(rule, null, effectiveTitle, mergedTags, "image")) {
                rule.addTags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach { mergedTags.add(it) }
                rule.addToListId?.takeIf { it.isNotBlank() }?.let { mergedLists.add(it) }
                if (rule.autoPin) autoPin = true
                if (rule.autoArchive) autoArchive = true
            }
        }

        if (settings.autoAiEnrichment && ocrText.length > 60) {
            val aiEnrichment = runCatching {
                WebClipperAiEnricher.generateAiEnrichment(appCtx, effectiveTitle, ocrText)
            }.getOrNull()
            if (aiEnrichment != null) {
                if (!aiEnrichment.summary.isNullOrBlank()) summary = aiEnrichment.summary
                val merged = mergeBookmarkAiTags(mergedTags.toList(), mergedAiTags.toList(), aiEnrichment.tags)
                mergedTags.clear()
                mergedTags.addAll(merged.first)
                mergedAiTags.clear()
                mergedAiTags.addAll(merged.second)
            }
        }

        val targetFile = runCatching {
            KnowledgeVaultManager.clipWebContentToVault(
                context = appCtx,
                url = null,
                title = effectiveTitle,
                rawContent = bodyMarkdown,
                isHtml = false,
                tags = mergedTags.toList(),
                summary = summary,
                thumbnailUrl = localImageFile.absolutePath,
                clearCategory = true,
                isPinned = autoPin,
                isArchived = autoArchive,
                clipStatus = "ready",
                readingMinutes = WebClipperNetworkGuard.estimateReadingMinutes(bodyMarkdown),
                clipType = "image",
                aiTags = mergedAiTags.toList(),
                listIds = mergedLists.toList()
            )
        }.getOrElse { return@withContext WebClipResult.Failed(it.message ?: "Could not save image bookmark") }

        WebClipperStorageDao.invalidateCacheFor(targetFile)
        runCatching { UnifiedKnowledgeIndexer.indexSingleFile(appCtx, targetFile, isVaultRoot = true) }
        WebClipperStorageDao.notifyClipsChanged()
        val record = WebClipperStorageDao.parseClipFile(targetFile) ?: return@withContext WebClipResult.Failed("Saved image could not be parsed")
        WebClipResult.Saved(record = record, updatedExisting = false)
    }

    /**
     * Saves a shared or picked local PDF as a searchable Bookmark (text extraction + scanned PDF OCR fallback).
     */
    suspend fun savePdfBookmark(
        context: Context,
        pdfUri: Uri,
        title: String? = null,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val clipId = UUID.randomUUID().toString().replace("-", "")
        val displayName = resolveContentDisplayName(appCtx, pdfUri) ?: "document_$clipId.pdf"
        val bytes = runCatching {
            appCtx.contentResolver.openInputStream(pdfUri)?.use { it.readBytes() }
        }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            return@withContext WebClipResult.Failed("Could not read PDF file")
        }

        val extracted = runCatching {
            ReadItLaterParsers.extractPdfFromBytes(
                context = appCtx,
                bytes = bytes,
                url = pdfUri.toString(),
                clipId = clipId,
                suggestedFileName = displayName
            )
        }.getOrNull() ?: return@withContext WebClipResult.Failed("Could not extract PDF content")

        val effectiveTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: extracted.title?.takeIf { it.isNotBlank() }
            ?: displayName.substringBeforeLast('.')
        val bodyMarkdown = extracted.markdown.trim().ifBlank { "_PDF saved: ${displayName}_" }

        val settings = WebClipperSettingsStore.getSettings(appCtx)
        val mergedTags = LinkedHashSet<String>().apply {
            add("pdf")
            tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach(::add)
        }
        val mergedAiTags = LinkedHashSet<String>()
        val mergedLists = LinkedHashSet<String>(listIds.filter { it.isNotBlank() })
        var summary = extracted.description?.takeIf { it.isNotBlank() }
        var autoPin = false
        var autoArchive = false

        for (rule in settings.rules) {
            if (rule.trigger != WebClipRuleTrigger.ON_SAVE) continue
            if (WebClipperRulesAndListsStore.ruleMatchesValues(rule, null, effectiveTitle, mergedTags, "pdf")) {
                rule.addTags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.forEach { mergedTags.add(it) }
                rule.addToListId?.takeIf { it.isNotBlank() }?.let { mergedLists.add(it) }
                if (rule.autoPin) autoPin = true
                if (rule.autoArchive) autoArchive = true
            }
        }

        if (settings.autoAiEnrichment && bodyMarkdown.length > 120) {
            val aiEnrichment = runCatching {
                WebClipperAiEnricher.generateAiEnrichment(appCtx, effectiveTitle, bodyMarkdown)
            }.getOrNull()
            if (aiEnrichment != null) {
                if (!aiEnrichment.summary.isNullOrBlank()) summary = aiEnrichment.summary
                val merged = mergeBookmarkAiTags(mergedTags.toList(), mergedAiTags.toList(), aiEnrichment.tags)
                mergedTags.clear()
                mergedTags.addAll(merged.first)
                mergedAiTags.clear()
                mergedAiTags.addAll(merged.second)
            }
        }

        val targetFile = runCatching {
            KnowledgeVaultManager.clipWebContentToVault(
                context = appCtx,
                url = null,
                title = effectiveTitle,
                rawContent = bodyMarkdown,
                isHtml = false,
                tags = mergedTags.toList(),
                summary = summary,
                siteName = "PDF",
                thumbnailUrl = extracted.imageUrl,
                clearCategory = true,
                isPinned = autoPin,
                isArchived = autoArchive,
                clipStatus = "ready",
                readingMinutes = WebClipperNetworkGuard.estimateReadingMinutes(bodyMarkdown),
                clipType = "pdf",
                aiTags = mergedAiTags.toList(),
                listIds = mergedLists.toList()
            )
        }.getOrElse { return@withContext WebClipResult.Failed(it.message ?: "Could not save PDF bookmark") }

        WebClipperStorageDao.invalidateCacheFor(targetFile)
        runCatching { UnifiedKnowledgeIndexer.indexSingleFile(appCtx, targetFile, isVaultRoot = true) }
        WebClipperStorageDao.notifyClipsChanged()
        val record = WebClipperStorageDao.parseClipFile(targetFile) ?: return@withContext WebClipResult.Failed("Saved PDF could not be parsed")
        WebClipResult.Saved(record = record, updatedExisting = false)
    }

    private fun resolveContentDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.trim()?.takeIf { it.isNotEmpty() } else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

}

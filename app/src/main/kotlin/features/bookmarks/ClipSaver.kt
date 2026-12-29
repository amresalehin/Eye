package com.amresalehin.emre.bookmarks

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.notes.SidecarTagCodec
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer

internal object WebClipperClipSaver : WebClipperClipSavingContract {

    override suspend fun saveExtractedClip(
        context: Context,
        url: String,
        extracted: ExtractedWebPage,
        baseTags: List<String>,
        archivePath: String?,
        createdIsoOverride: String?,
        existingFileOverride: File?,
        forceRefresh: Boolean,
        clipTypeOverride: String?,
        clipStatusOverride: String?,
        screenshotFallbackPath: String?,
        screenshotAlreadyAttempted: Boolean): WebClipResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val settings = WebClipperSettingsStore.getSettings(appCtx)
        val canonical = WebClipperNetworkGuard.canonicalizeUrl(url)

        val existingFile = existingFileOverride
            ?: canonical?.let { WebClipperStorageDao.findClipByCanonicalUrlCached(appCtx, it) }
        if (existingFile != null && !forceRefresh && settings.duplicatePolicy == DuplicateClipPolicy.SKIP) {
            WebClipperStorageDao.parseClipFile(existingFile)?.let { return@withContext WebClipResult.DuplicateSkipped(it) }
        }

        val existingRecord = existingFile?.let { WebClipperStorageDao.parseClipFile(it) }
        val preservedAnnotations = existingFile?.takeIf { it.exists() }?.let {
            BookmarkParsers.extractUserAnnotations(WebClipperStorageDao.readClipBody(it))
        }

        val sanitizedTitle = extracted.title?.trim()?.takeIf {
            it.isNotEmpty() && !HeadlessWebViewClipper.containsJsShellMarker(it)
        }
        val effectiveTitle = sanitizedTitle
            ?: existingRecord?.title?.takeIf { it.isNotBlank() && !HeadlessWebViewClipper.containsJsShellMarker(it) }
            ?: WebClipperNetworkGuard.extractDomain(url)
        val existingUsableSummary = existingRecord?.summary?.trim()?.takeIf {
            it.isNotEmpty() &&
                it != "Fetching article in background…" &&
                !it.startsWith("Preview unavailable.") &&
                !HeadlessWebViewClipper.containsJsShellMarker(it)
        }
        val sanitizedDescription = extracted.description?.trim()?.takeIf {
            it.isNotEmpty() && !HeadlessWebViewClipper.containsJsShellMarker(it)
        }
        var summary = sanitizedDescription
            ?: existingUsableSummary
        val mergedTags = LinkedHashSet<String>().apply {
            normalizeBookmarkTags(existingRecord?.tags.orEmpty()).forEach(::add)
            normalizeBookmarkTags(baseTags).forEach(::add)
        }
        val rawBody = extracted.markdown.trim()
        var bodyMarkdown = if (rawBody.isBlank() || HeadlessWebViewClipper.isJsShellOrBlockedPage(extracted)) {
            url
        } else {
            rawBody
        }
        var autoPinned: Boolean? = null
        var autoArchived: Boolean? = null
        val mergedListIds = LinkedHashSet<String>().apply {
            existingRecord?.listIds?.forEach { if (it.isNotBlank()) add(it) }
        }
        val mergedAiTags = LinkedHashSet<String>().apply {
            normalizeBookmarkTags(existingRecord?.aiTags.orEmpty()).forEach(::add)
        }
        val detectedClipType = clipTypeOverride?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: if (url.substringBefore('?').lowercase(Locale.ROOT).endsWith(".pdf")) "pdf" else "link"

        // Apply user-configured ON_SAVE auto-rules
        for (rule in settings.rules) {
            if (rule.trigger != WebClipRuleTrigger.ON_SAVE) continue
            if (WebClipperRulesAndListsStore.ruleMatchesValues(rule, url, effectiveTitle, mergedTags, detectedClipType)) {
                rule.addTags.forEach { t ->
                    SidecarTagCodec.sanitizeTagTitle(t)?.let { mergedTags.add(it) }
                }
                rule.addToListId?.takeIf { it.isNotBlank() }?.let { mergedListIds.add(it) }
                if (rule.autoPin) autoPinned = true
                if (rule.autoArchive) autoArchived = true
            }
        }

        var resolvedThumb = extracted.imageUrl?.takeIf { it.isNotBlank() } ?: WebClipperDomExtractor.resolveVideoFallbackThumbnail(url)
        var thumbnailCachedLocally = resolvedThumb
            ?.takeIf { it.startsWith("/") }
            ?.let { path -> File(path).let { it.isFile && it.length() > 0L } }
            ?: false
        val effectiveArchivePath = archivePath?.takeIf { it.isNotBlank() } ?: existingRecord?.archivePath

        // Cache thumbnail & inline article images locally for true offline reading. Keep a
        // screenshot candidate until the cache result confirms that a replacement thumbnail exists.
        val clipIdForAssets = existingRecord?.id ?: UUID.randomUUID().toString().replace("-", "")
        if (settings.downloadImagesOffline) {
            val cachedImages = runCatching {
                BookmarkParsers.cacheClipImagesLocally(
                    context = appCtx,
                    httpClient = WebClipperNetworkGuard.activeHttpClient(settings.useBrowserCookies),
                    clipId = clipIdForAssets,
                    thumbnailUrl = resolvedThumb,
                    markdown = bodyMarkdown,
                    refererUrl = url
                )
            }.getOrNull()
            if (cachedImages != null) {
                resolvedThumb = cachedImages.thumbnailPathOrUrl
                thumbnailCachedLocally = cachedImages.thumbnailCachedLocally
                bodyMarkdown = cachedImages.markdown
            }
        }
        var usableScreenshotFallback = screenshotFallbackPath?.takeIf { path ->
            File(path).let { it.isFile && it.length() > 1024L }
        }
        var generatedScreenshotFallback: String? = null
        val thumbnailNeedsVisualFallback = !thumbnailCachedLocally && (
            resolvedThumb.isNullOrBlank() ||
                (settings.downloadImagesOffline &&
                    (resolvedThumb.startsWith("http://", ignoreCase = true) ||
                        resolvedThumb.startsWith("https://", ignoreCase = true))) ||
                resolvedThumb.substringBefore('?').substringBefore('#')
                    .endsWith(".svg", ignoreCase = true)
            )
        if (usableScreenshotFallback == null && !screenshotAlreadyAttempted && thumbnailNeedsVisualFallback && WebClipperNetworkGuard.isSafePublicHttpUrl(url)) {
            val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips/assets/$clipIdForAssets")
                .apply { mkdirs() }
            val screenshotFile = File(
                assetsDir,
                "thumb_screenshot_${UUID.randomUUID().toString().take(8)}.jpg"
            )
            generatedScreenshotFallback = runCatching {
                HeadlessWebViewClipper.capture(
                    context = appCtx,
                    url = url,
                    saveScreenshotFile = screenshotFile,
                    useBrowserCookies = settings.useBrowserCookies
                )?.screenshotPath
            }.getOrNull()?.takeIf { path ->
                File(path).let { it.isFile && it.length() > 1024L }
            }
            usableScreenshotFallback = generatedScreenshotFallback
        }
        resolvedThumb = WebClipperDomExtractor.resolveBookmarkThumbnailAfterCache(
            candidateThumbnail = resolvedThumb,
            screenshotFallbackPath = usableScreenshotFallback,
            thumbnailCachedLocally = thumbnailCachedLocally,
            downloadImagesOffline = settings.downloadImagesOffline
        )
        // Preserve the existing bookmark preview if a refresh failed to yield a usable thumbnail.
        if (resolvedThumb.isNullOrBlank() && existingRecord?.thumbnailUrl?.isNotBlank() == true) {
            val prevThumb = existingRecord.thumbnailUrl.trim()
            val prevUsable = if (prevThumb.startsWith("/")) {
                File(prevThumb).let { it.isFile && it.length() > 0L }
            } else {
                true
            }
            if (prevUsable) {
                resolvedThumb = prevThumb
            }
        }

        // Re-attach preserved user highlights & personal notes so Refresh never wipes them!
        bodyMarkdown = BookmarkParsers.mergeUserAnnotations(bodyMarkdown, preservedAnnotations)

        val targetFile = runCatching {
            KnowledgeVaultManager.clipWebContentToVault(
                context = appCtx,
                url = url,
                title = effectiveTitle,
                rawContent = bodyMarkdown,
                isHtml = false,
                tags = mergedTags.toList(),
                canonicalUrl = canonical,
                summary = summary,
                author = extracted.author,
                siteName = extracted.siteName,
                thumbnailUrl = resolvedThumb,
                archivePath = effectiveArchivePath,
                clearCategory = true,
                isPinned = autoPinned ?: existingRecord?.isPinned,
                isArchived = autoArchived ?: existingRecord?.isArchived,
                isRead = existingRecord?.isRead,
                readingProgress = existingRecord?.readingProgress,
                publishedIso = extracted.publishedIso ?: existingRecord?.publishedIso,
                clipStatus = clipStatusOverride?.takeIf { it.isNotBlank() } ?: "ready",
                readingMinutes = WebClipperNetworkGuard.estimateReadingMinutes(bodyMarkdown),
                clipType = detectedClipType,
                aiTags = mergedAiTags.toList(),
                listIds = mergedListIds.toList(),
                createdIsoOverride = createdIsoOverride,
                existingFileOverride = if (forceRefresh || settings.duplicatePolicy == DuplicateClipPolicy.OVERWRITE) existingFile else null
            )
        }.getOrElse { err ->
            generatedScreenshotFallback?.let { path -> runCatching { File(path).delete() } }
            return@withContext WebClipResult.Failed(err.message ?: "Failed to save web clip")
        }

        canonical?.let { WebClipperStorageDao.canonicalPathIndex[it.lowercase(Locale.ROOT)] = targetFile.absolutePath }
        WebClipperStorageDao.invalidateCacheFor(targetFile)

        runCatching {
            UnifiedKnowledgeIndexer.indexSingleFile(
                context = appCtx,
                file = targetFile,
                isVaultRoot = true
            )
        }
        // Publish the successfully extracted bookmark before the slower AI request. A delayed or
        // unavailable provider must never leave the user's bookmark stuck in "Fetching".
        WebClipperStorageDao.notifyClipsChanged()

        if (settings.autoAiEnrichment && bodyMarkdown.length > 120 &&
            !clipStatusOverride.equals("partial", ignoreCase = true)
        ) {
            val aiEnrichment = try {
                WebClipperAiEnricher.generateAiEnrichment(appCtx, effectiveTitle, bodyMarkdown)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("WebClipperEngine", "Automatic bookmark AI enrichment failed", t)
                null
            }
            if (aiEnrichment != null) {
                val aiUpdated = WebClipperStorageDao.updateClipMetadata(appCtx, targetFile, notifyListeners = false) { meta ->
                    val merged = mergeBookmarkAiTags(meta.tags, meta.aiTags, aiEnrichment.tags)
                    meta.copy(
                        summary = aiEnrichment.summary ?: meta.summary,
                        tags = merged.first,
                        aiTags = merged.second,
                        aiEnriched = true
                    )
                }
                if (aiUpdated != null) WebClipperStorageDao.notifyClipsChanged()
            }
        }

        val record = WebClipperStorageDao.parseClipFile(targetFile)
        if (record == null) {
            generatedScreenshotFallback?.let { path -> runCatching { File(path).delete() } }
            return@withContext WebClipResult.Failed("Saved clip could not be parsed")
        }
        if (!generatedScreenshotFallback.isNullOrBlank() && record.thumbnailUrl != generatedScreenshotFallback) {
            runCatching { File(generatedScreenshotFallback).delete() }
        }
        pruneStaleClipAssets(
            context = appCtx,
            clipId = clipIdForAssets,
            activeThumbnailUrl = record.thumbnailUrl,
            bodyMarkdown = bodyMarkdown
        )
        WebClipResult.Saved(record = record, updatedExisting = existingFile != null)
    }

    /**
     * Deletes unreferenced cached inline images (`img_*`) and old fallback screenshots
     * (`thumb_screenshot_*`) inside this clip's asset folder after a refresh or overwrite,
     * leaving active media and PDFs completely untouched.
     */
    private fun pruneStaleClipAssets(
        context: Context,
        clipId: String,
        activeThumbnailUrl: String?,
        bodyMarkdown: String
    ) {
        if (clipId.isBlank()) return
        runCatching {
            val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/assets/$clipId")
            if (!assetsDir.exists() || !assetsDir.isDirectory) return
            val files = assetsDir.listFiles() ?: return
            for (file in files) {
                if (!file.isFile) continue
                val name = file.name
                val isManagedCacheAsset = name.startsWith("img_") || name.startsWith("thumb_screenshot_")
                if (!isManagedCacheAsset) continue
                val path = file.absolutePath
                val isReferenced = path == activeThumbnailUrl ||
                    bodyMarkdown.contains(path) ||
                    bodyMarkdown.contains(name)
                if (!isReferenced) {
                    file.delete()
                }
            }
        }
    }
}

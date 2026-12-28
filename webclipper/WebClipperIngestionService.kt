package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer

internal object WebClipperIngestionService {

    /**
     * Durable instant share-to-save: commits a placeholder clip immediately (preserving tags
     * and shared quote/highlight) so nothing is lost if the share sheet
     * closes, then enqueues [WebClipWorker] to scrape & enrich.
     */
    suspend fun enqueueDurableUrlClip(
        context: Context,
        url: String,
        fallbackTitle: String? = null,
        baseTags: List<String> = emptyList(),
        initialHighlight: String? = null
    ): WebClipResult = withContext(Dispatchers.IO) {
        // Only hard-block invalid schemes or literal non-public IPs here so transient
        // DNS/offline errors still save a pending bookmark for WorkManager to retry.
        if (!WebClipperNetworkGuard.isSafePublicHttpUrlSyntax(url)) {
            return@withContext WebClipResult.Failed("Blocked unsafe URL: only public HTTP/HTTPS URLs are supported")
        }
        val appCtx = context.applicationContext
        val settings = WebClipperSettingsStore.getSettings(appCtx)
        val canonical = WebClipperNetworkGuard.canonicalizeUrl(url)
        val existingFile = canonical?.let { WebClipperStorageDao.findClipByCanonicalUrlCached(appCtx, it) }
        if (existingFile != null && settings.duplicatePolicy == DuplicateClipPolicy.SKIP) {
            if (!initialHighlight.isNullOrBlank()) {
                WebClipperStorageDao.addHighlight(appCtx, existingFile, initialHighlight)
            }
            WebClipperStorageDao.parseClipFile(existingFile)?.let { return@withContext WebClipResult.DuplicateSkipped(it) }
        }

        val initialBody = buildString {
            append(url)
            if (!initialHighlight.isNullOrBlank()) {
                append("\n\n## Highlights\n\n> [!yellow] ==${initialHighlight.trim()}==\n")
            }
        }

        val placeholderFile = existingFile ?: KnowledgeVaultManager.clipWebContentToVault(
            context = appCtx,
            url = url,
            title = fallbackTitle?.takeIf { it.isNotBlank() } ?: WebClipperNetworkGuard.extractDomain(url),
            rawContent = initialBody,
            isHtml = false,
            tags = baseTags,
            canonicalUrl = canonical,
            summary = "Fetching article in background…",
            thumbnailUrl = WebClipperDomExtractor.resolveVideoFallbackThumbnail(url),
            clearCategory = true,
            clipStatus = "pending",
            readingMinutes = 1
        )
        if (existingFile != null && !initialHighlight.isNullOrBlank()) {
            WebClipperStorageDao.addHighlight(appCtx, existingFile, initialHighlight)
        }
        canonical?.let { WebClipperStorageDao.canonicalPathIndex[it.lowercase(Locale.ROOT)] = placeholderFile.absolutePath }
        WebClipperStorageDao.invalidateCacheFor(placeholderFile)
        WebClipperStorageDao.notifyClipsChanged()

        WebClipWorker.enqueueUrlClip(
            context = appCtx,
            url = url,
            fallbackTitle = fallbackTitle,
            tags = baseTags,
            existingFile = placeholderFile
        )

        val record = WebClipperStorageDao.parseClipFile(placeholderFile)
            ?: return@withContext WebClipResult.Failed("Could not save placeholder bookmark")
        WebClipResult.Saved(record = record, updatedExisting = existingFile != null)
    }

    suspend fun clipUrl(
        context: Context,
        url: String,
        fallbackTitle: String? = null,
        baseTags: List<String> = emptyList(),
        archivePath: String? = null,
        createdIsoOverride: String? = null,
        existingFileOverride: File? = null,
        forceRefresh: Boolean = false,
        clipTypeOverride: String? = null
    ): WebClipResult = withContext(Dispatchers.IO) {
        // Reject unsafe targets before site-specific parsers or any network access,
        // while distinguishing transient DNS/network errors from genuinely blocked IPs.
        when (WebClipperNetworkGuard.checkPublicHttpUrl(url)) {
            UrlSafetyCheck.BLOCKED_UNSAFE -> return@withContext WebClipResult.Failed(
                "Blocked unsafe URL: only public HTTP/HTTPS URLs are supported"
            )
            UrlSafetyCheck.DNS_ERROR -> return@withContext WebClipResult.Failed(
                "Could not resolve host (network or DNS error)"
            )
            UrlSafetyCheck.SAFE -> Unit
        }
        val appCtx = context.applicationContext
        val settings = WebClipperSettingsStore.getSettings(appCtx)
        val clientForClip = WebClipperNetworkGuard.activeHttpClient(settings.useBrowserCookies)
        val canonical = WebClipperNetworkGuard.canonicalizeUrl(url)

        val existingFile = existingFileOverride
            ?: canonical?.let { WebClipperStorageDao.findClipByCanonicalUrlCached(appCtx, it) }
        if (existingFile != null && !forceRefresh && settings.duplicatePolicy == DuplicateClipPolicy.SKIP) {
            WebClipperStorageDao.parseClipFile(existingFile)?.let { return@withContext WebClipResult.DuplicateSkipped(it) }
        }

        val clipId = existingFile?.let { WebClipperStorageDao.parseClipFile(it)?.id } ?: UUID.randomUUID().toString().replace("-", "")

        // 1. Try site-specific parsers first (.pdf, YouTube oEmbed, Reddit JSON, GitHub API+README)
        val specialExtracted = runCatching {
            ReadItLaterParsers.tryParseSpecialUrl(appCtx, clientForClip, url, clipId)
        }.getOrNull()

        var resolvedArchivePath = archivePath
        var rawHtmlForHeuristic: String? = null
        var isPdfPayload = false

        var extracted: ExtractedWebPage? = if (specialExtracted != null) {
            specialExtracted
        } else {
            when (val fetched = runCatching { WebClipperNetworkGuard.fetchUrlPayload(url, clientForClip) }.getOrNull()) {
                is WebClipperNetworkGuard.FetchedUrlPayload.Pdf -> {
                    isPdfPayload = true
                    ReadItLaterParsers.extractPdfFromBytes(
                        context = appCtx,
                        bytes = fetched.bytes,
                        url = url,
                        clipId = clipId,
                        suggestedFileName = fetched.suggestedFileName
                    )
                }
                is WebClipperNetworkGuard.FetchedUrlPayload.Html -> {
                    rawHtmlForHeuristic = fetched.html
                    WebClipperDomExtractor.extractFromHtml(fetched.html, baseUrl = fetched.finalUrl)
                }
                else -> null
            }
        }

        // 1b. Reuse downloader metadata pipeline (yt-dlp / gallery-dl) when preview is missing or extraction failed
        if (specialExtracted == null && !isPdfPayload && extracted?.imageUrl.isNullOrBlank()) {
            val downloaderExtracted = runCatching {
                WebClipperDomExtractor.tryExtractPreviewViaDownloader(url, settings.useBrowserCookies)
            }.getOrNull()
            if (downloaderExtracted != null) {
                val current = extracted
                extracted = if (current == null) {
                    downloaderExtracted
                } else {
                    current.copy(
                        title = current.title?.takeIf { it.isNotBlank() } ?: downloaderExtracted.title,
                        description = current.description?.takeIf { it.isNotBlank() } ?: downloaderExtracted.description,
                        imageUrl = current.imageUrl?.takeIf { it.isNotBlank() } ?: downloaderExtracted.imageUrl,
                        author = current.author?.takeIf { it.isNotBlank() } ?: downloaderExtracted.author,
                        siteName = current.siteName?.takeIf { it.isNotBlank() } ?: downloaderExtracted.siteName,
                        markdown = current.markdown.takeIf { it.length >= 120 } ?: downloaderExtracted.markdown
                    )
                }
            }
        }

        // 2. Off-screen WebView fallback for JS-rendered SPAs, background `.mht` archiving, and fallback thumbnail screenshots
        val ruleRequestsOfflineArchive = settings.rules.any { r ->
            r.trigger == WebClipRuleTrigger.ON_SAVE &&
                r.saveOfflineArchive &&
                WebClipperSettingsStore.ruleMatchesValues(
                    rule = r,
                    url = url,
                    title = extracted?.title ?: fallbackTitle.orEmpty(),
                    tags = baseTags,
                    clipType = if (isPdfPayload) "pdf" else "link"
                )
        }
        val needsSpaFallback = specialExtracted == null && !isPdfPayload &&
            HeadlessWebViewClipper.isLikelyJsShellOrThinExtraction(extracted, rawHtmlForHeuristic)
        val needsBackgroundArchive = (settings.saveOfflineArchive || ruleRequestsOfflineArchive) &&
            resolvedArchivePath.isNullOrBlank() &&
            !isPdfPayload
        val needsFallbackScreenshot = specialExtracted == null && !isPdfPayload &&
            (extracted?.imageUrl.isNullOrBlank() || needsSpaFallback) &&
            WebClipperDomExtractor.resolveVideoFallbackThumbnail(url).isNullOrBlank()

        var screenshotFallbackPath: String? = null
        var screenshotAlreadyAttempted = false
        if ((needsSpaFallback || needsBackgroundArchive || needsFallbackScreenshot) && WebClipperNetworkGuard.isSafePublicHttpUrl(url)) {
            if (needsFallbackScreenshot) screenshotAlreadyAttempted = true
            val archiveTargetFile = if (needsBackgroundArchive) {
                val archiveDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips/archives").apply { mkdirs() }
                val stem = existingFile?.nameWithoutExtension ?: "clip_$clipId"
                File(archiveDir, "$stem.mht")
            } else {
                null
            }
            val screenshotTargetFile = if (needsFallbackScreenshot) {
                val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips/assets/$clipId").apply { mkdirs() }
                File(assetsDir, "thumb_screenshot_${UUID.randomUUID().toString().take(8)}.jpg")
            } else {
                null
            }
            val wvCapture = runCatching {
                HeadlessWebViewClipper.capture(
                    context = appCtx,
                    url = url,
                    saveArchiveFile = archiveTargetFile,
                    saveScreenshotFile = screenshotTargetFile,
                    useBrowserCookies = settings.useBrowserCookies
                )
            }.getOrNull()

            if (wvCapture != null) {
                if (!wvCapture.archivePath.isNullOrBlank()) {
                    resolvedArchivePath = wvCapture.archivePath
                }
                val wvPage = wvCapture.extracted
                if (wvPage != null && needsSpaFallback && !HeadlessWebViewClipper.isJsShellOrBlockedPage(wvPage)) {
                    val prevLen = extracted?.markdown?.length ?: 0
                    val prevWasJsShell = HeadlessWebViewClipper.isJsShellOrBlockedPage(extracted)
                    if (prevWasJsShell || wvPage.markdown.length > prevLen || extracted == null) {
                        extracted = wvPage.copy(
                            title = wvPage.title?.takeIf { it.isNotBlank() && !HeadlessWebViewClipper.containsJsShellMarker(it) }
                                ?: extracted?.title?.takeIf { !HeadlessWebViewClipper.containsJsShellMarker(it) },
                            description = wvPage.description?.takeIf { it.isNotBlank() && !HeadlessWebViewClipper.containsJsShellMarker(it) }
                                ?: extracted?.description?.takeIf { !HeadlessWebViewClipper.containsJsShellMarker(it) },
                            imageUrl = wvPage.imageUrl?.takeIf { it.isNotBlank() } ?: extracted?.imageUrl,
                            author = wvPage.author?.takeIf { it.isNotBlank() } ?: extracted?.author,
                            siteName = wvPage.siteName?.takeIf { it.isNotBlank() } ?: extracted?.siteName,
                            publishedIso = wvPage.publishedIso?.takeIf { it.isNotBlank() } ?: extracted?.publishedIso
                        )
                    }
                }
                val wvDiscoveredImage = wvPage?.imageUrl?.takeIf { it.isNotBlank() }
                if (wvDiscoveredImage != null && extracted?.imageUrl.isNullOrBlank()) {
                    extracted = extracted?.copy(imageUrl = wvDiscoveredImage)
                }
                val capturedScreenshot = wvCapture.screenshotPath
                    ?.takeIf { path -> File(path).let { it.isFile && it.length() > 1024L } }
                if (capturedScreenshot != null) {
                    // Keep the screenshot until thumbnail caching has confirmed that any
                    // competing remote preview image was actually saved and is usable.
                    screenshotFallbackPath = capturedScreenshot
                    extracted = WebClipperDomExtractor.attachScreenshotFallback(
                        extracted = extracted,
                        screenshotPath = capturedScreenshot,
                        url = url,
                        fallbackTitle = fallbackTitle,
                        force = needsSpaFallback
                    )
                }
            }
        }

        // On refresh, never wipe out an existing usable preview/body with a failed or placeholder fetch.
        val existingRecordForRefresh = existingFile?.takeIf { it.exists() }?.let { WebClipperStorageDao.parseClipFile(it) }
        val existingHasUsablePreview = existingRecordForRefresh != null && (
            !existingRecordForRefresh.thumbnailUrl.isNullOrBlank() ||
                (!existingRecordForRefresh.summary.isNullOrBlank() &&
                    existingRecordForRefresh.summary != "Fetching article in background…" &&
                    !existingRecordForRefresh.summary.startsWith("Preview unavailable."))
            )
        if (forceRefresh && extracted == null && existingHasUsablePreview) {
            if (!screenshotFallbackPath.isNullOrBlank()) {
                runCatching { File(screenshotFallbackPath).delete() }
            }
            return@withContext WebClipResult.Failed("Refresh failed — kept existing preview")
        }

        // A failed or authentication-gated fetch must not destroy the bookmark. Persist the
        // original URL and a useful explanation, while keeping the record retryable as partial.
        val extractionIncomplete = extracted == null ||
            (specialExtracted == null && HeadlessWebViewClipper.isLikelyJsShellOrThinExtraction(extracted, rawHtmlForHeuristic))
        val finalExtracted = extracted ?: WebClipperDomExtractor.createUnavailablePreview(url, fallbackTitle)

        val resolvedClipType = if (isPdfPayload || url.substringBefore('?').lowercase(Locale.ROOT).endsWith(".pdf")) "pdf" else null
        val saveResult = saveExtractedClip(
            context = appCtx,
            url = url,
            extracted = finalExtracted.copy(title = finalExtracted.title?.takeIf { it.isNotBlank() } ?: fallbackTitle),
            baseTags = baseTags,
            archivePath = resolvedArchivePath,
            createdIsoOverride = createdIsoOverride,
            existingFileOverride = existingFile,
            forceRefresh = forceRefresh,
            clipTypeOverride = resolvedClipType,
            clipStatusOverride = if (extractionIncomplete) "partial" else "ready",
            screenshotFallbackPath = screenshotFallbackPath,
            screenshotAlreadyAttempted = screenshotAlreadyAttempted
        )
        if (!screenshotFallbackPath.isNullOrBlank()) {
            val screenshotWasPersisted = when (saveResult) {
                is WebClipResult.Saved -> saveResult.record.thumbnailUrl == screenshotFallbackPath
                is WebClipResult.DuplicateSkipped -> saveResult.existing.thumbnailUrl == screenshotFallbackPath
                is WebClipResult.Failed -> false
            }
            if (!screenshotWasPersisted) {
                runCatching { File(screenshotFallbackPath).delete() }
            }
        }
        saveResult
    }

    /**
     * Captures a fresh off-screen WebView screenshot for an existing bookmark and replaces its
     * thumbnail only after the new screenshot file is successfully written and verified.
     */
    suspend fun captureManualScreenshot(
        context: Context,
        clip: WebClipRecord
    ): WebClipResult = withContext(Dispatchers.IO) {
        val url = clip.url?.trim()?.takeIf { it.isNotEmpty() }
            ?: return@withContext WebClipResult.Failed("Bookmark has no URL to screenshot")
        if (!WebClipperNetworkGuard.isSafePublicHttpUrl(url)) {
            return@withContext WebClipResult.Failed("Blocked unsafe or unreachable URL")
        }
        if (!clip.file.exists()) {
            return@withContext WebClipResult.Failed("Bookmark file not found")
        }
        val appCtx = context.applicationContext
        val settings = WebClipperSettingsStore.getSettings(appCtx)
        val assetsDir = File(KnowledgeVaultManager.resolveVaultRoot(appCtx), "clips/assets/${clip.id}")
            .apply { mkdirs() }
        val targetFile = File(assetsDir, "thumb_screenshot_${UUID.randomUUID().toString().take(8)}.jpg")

        val captureResult = runCatching {
            HeadlessWebViewClipper.capture(
                context = appCtx,
                url = url,
                saveScreenshotFile = targetFile,
                useBrowserCookies = settings.useBrowserCookies
            )
        }.getOrNull()

        val savedPath = captureResult?.screenshotPath?.takeIf { path ->
            File(path).let { it.isFile && it.length() > 1024L }
        }
        if (savedPath == null) {
            runCatching { targetFile.delete() }
            return@withContext WebClipResult.Failed("Could not capture screenshot (page may be blank or blocked)")
        }

        val previousThumb = clip.thumbnailUrl
        val updated = WebClipperStorageDao.updateClipMetadata(appCtx, clip.file) { meta ->
            meta.copy(thumbnailUrl = savedPath)
        }
        if (updated == null) {
            runCatching { File(savedPath).delete() }
            return@withContext WebClipResult.Failed("Failed to save screenshot to bookmark")
        }
        // Only remove the old generated screenshot after the new one is safely persisted.
        if (!previousThumb.isNullOrBlank() &&
            previousThumb != savedPath &&
            previousThumb.contains("thumb_screenshot_")
        ) {
            runCatching { File(previousThumb).delete() }
        }
        WebClipResult.Saved(record = updated, updatedExisting = true)
    }

    fun markClipFailed(context: Context, file: File, reason: String) {
        if (!file.exists()) return
        WebClipperStorageDao.updateClipMetadata(context, file) { meta ->
            meta.copy(
                clipStatus = "failed",
                summary = if (meta.summary.isNullOrBlank() || meta.summary == "Fetching article in background…") {
                    "Could not fetch article ($reason) — tap Refresh to retry"
                } else {
                    meta.summary
                }
            )
        }
    }

    fun retryFailedClips(context: Context): Int {
        val failed = WebClipperStorageDao.listClips(context).filter {
            it.clipStatus.equals("failed", ignoreCase = true) ||
                it.clipStatus.equals("partial", ignoreCase = true) ||
                it.clipStatus.equals("pending", ignoreCase = true) ||
                it.summary == "Fetching article in background…"
        }
        var queued = 0
        for (clip in failed) {
            val url = clip.url?.takeIf { it.isNotBlank() } ?: continue
            WebClipperStorageDao.updateClipMetadata(context, clip.file) { it.copy(clipStatus = "pending") }
            WebClipWorker.enqueueUrlClip(
                context = context,
                url = url,
                fallbackTitle = clip.title,
                tags = clip.tags,
                    existingFile = clip.file
            )
            queued++
        }
        return queued
    }

    suspend fun saveExtractedClip(
        context: Context,
        url: String,
        extracted: ExtractedWebPage,
        baseTags: List<String> = emptyList(),
        archivePath: String? = null,
        createdIsoOverride: String? = null,
        existingFileOverride: File? = null,
        forceRefresh: Boolean = false,
        clipTypeOverride: String? = null,
        clipStatusOverride: String? = null,
        screenshotFallbackPath: String? = null,
        screenshotAlreadyAttempted: Boolean = false
    ): WebClipResult = withContext(Dispatchers.IO) {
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
            ReadItLaterParsers.extractUserAnnotations(WebClipperStorageDao.readClipBody(it))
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
            if (WebClipperSettingsStore.ruleMatchesValues(rule, url, effectiveTitle, mergedTags, detectedClipType)) {
                rule.addTags.forEach { t ->
                    TagSpacesSidecarCodec.sanitizeTagTitle(t)?.let { mergedTags.add(it) }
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
                ReadItLaterParsers.cacheClipImagesLocally(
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
        bodyMarkdown = ReadItLaterParsers.mergeUserAnnotations(bodyMarkdown, preservedAnnotations)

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
        WebClipResult.Saved(record = record, updatedExisting = existingFile != null)
    }
}

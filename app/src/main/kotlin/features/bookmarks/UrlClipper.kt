package com.amresalehin.emre.bookmarks

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import com.amresalehin.emre.notes.KnowledgeVaultManager

internal object WebClipperUrlClipper : WebClipperUrlClippingContract {

    /**
     * Durable instant share-to-save: commits a placeholder clip immediately (preserving tags
     * and shared quote/highlight) so nothing is lost if the share sheet
     * closes, then enqueues [WebClipWorker] to scrape & enrich.
     */
    override suspend fun enqueueDurableUrlClip(
        context: Context,
        url: String,
        fallbackTitle: String?,
        baseTags: List<String>,
        initialHighlight: String?): WebClipResult = withContext(Dispatchers.IO) {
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
                WebClipperMetadataMutator.addHighlight(appCtx, existingFile, initialHighlight)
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
            WebClipperMetadataMutator.addHighlight(appCtx, existingFile, initialHighlight)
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

    override suspend fun clipUrl(
        context: Context,
        url: String,
        fallbackTitle: String?,
        baseTags: List<String>,
        archivePath: String?,
        createdIsoOverride: String?,
        existingFileOverride: File?,
        forceRefresh: Boolean,
        clipTypeOverride: String?): WebClipResult = withContext(Dispatchers.IO) {
        // Reject unsafe targets before site-specific parsers or any network access,
        // while distinguishing transient DNS/network errors from genuinely blocked IPs.
        when (WebClipperNetworkGuard.checkPublicHttpUrl(url)) {
            WebClipperEngine.UrlSafetyCheck.BLOCKED_UNSAFE -> return@withContext WebClipResult.Failed(
                "Blocked unsafe URL: only public HTTP/HTTPS URLs are supported"
            )
            WebClipperEngine.UrlSafetyCheck.DNS_ERROR -> return@withContext WebClipResult.Failed(
                "Could not resolve host (network or DNS error)"
            )
            WebClipperEngine.UrlSafetyCheck.SAFE -> Unit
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
            BookmarkParsers.tryParseSpecialUrl(appCtx, clientForClip, url, clipId)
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
                    BookmarkParsers.extractPdfFromBytes(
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
                WebClipperRulesAndListsStore.ruleMatchesValues(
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
        val saveResult = WebClipperClipSaver.saveExtractedClip(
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
    override suspend fun captureManualScreenshot(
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

    override fun markClipFailed(context: Context, file: File, reason: String) {
        if (!file.exists()) return
        val existing = WebClipperStorageDao.parseClipFile(file)
        val hasUsableContent = existing != null && (
            !existing.thumbnailUrl.isNullOrBlank() ||
                (!existing.summary.isNullOrBlank() &&
                    existing.summary != "Fetching article in background…" &&
                    !existing.summary.startsWith("Preview unavailable.") &&
                    !existing.summary.startsWith("Could not fetch article"))
            )
        if (hasUsableContent) {
            // Preserve existing usable bookmark instead of falsely flagging it as failed.
            if (existing?.clipStatus.equals("pending", ignoreCase = true)) {
                WebClipperStorageDao.updateClipMetadata(context, file) { meta ->
                    meta.copy(clipStatus = "ready")
                }
            }
            return
        }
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

    override fun retryFailedClips(context: Context): Int {
        val staleThresholdMs = System.currentTimeMillis() - 120_000L
        val failed = WebClipperStorageDao.listClips(context).filter {
            it.clipStatus.equals("failed", ignoreCase = true) ||
                it.clipStatus.equals("partial", ignoreCase = true) ||
                ((it.clipStatus.equals("pending", ignoreCase = true) ||
                    it.summary == "Fetching article in background…") &&
                    it.file.lastModified() < staleThresholdMs)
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
}

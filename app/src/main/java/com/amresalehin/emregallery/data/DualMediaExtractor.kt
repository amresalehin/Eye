package com.amresalehin.emregallery.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URL

data class MediaRequestContext(
    val url: String,
    val domain: String
) {
    companion object {
        fun create(targetUrl: String): MediaRequestContext {
            val trimmed = targetUrl.trim()
            val normalized = if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
                "https://$trimmed"
            } else {
                trimmed
            }
            val domain = runCatching { URL(normalized).host }.getOrDefault("")
            return MediaRequestContext(url = normalized, domain = domain)
        }
    }
}

data class MediaExtractionResult(
    val items: List<ScrapedMediaItem> = emptyList(),
    val pageTitle: String? = null,
    val errorMessage: String? = null
)

interface ExtractionProvider {
    fun isApplicable(context: MediaRequestContext): Boolean
    suspend fun extract(
        context: MediaRequestContext,
        onItemDiscovered: (ScrapedMediaItem) -> Unit,
        onStatusUpdate: (String) -> Unit
    ): MediaExtractionResult
}

class DirectMediaProvider : ExtractionProvider {
    override fun isApplicable(context: MediaRequestContext): Boolean {
        if (!MediaClassifier.isValidMedia(context.url)) return false
        val classification = MediaClassifier.classify(context.url)
        return classification.isVideo || classification.isAudio || classification.isStream ||
                context.url.endsWith(".jpg", true) || context.url.endsWith(".jpeg", true) ||
                context.url.endsWith(".png", true) || context.url.endsWith(".webp", true) ||
                context.url.endsWith(".gif", true) || context.url.endsWith(".svg", true)
    }

    override suspend fun extract(
        context: MediaRequestContext,
        onItemDiscovered: (ScrapedMediaItem) -> Unit,
        onStatusUpdate: (String) -> Unit
    ): MediaExtractionResult {
        val resolvedInfo = MediaClassifier.resolveOriginalMedia(context.url)
        val downloadUrl = resolvedInfo.mediaUrl
        val classification = MediaClassifier.classify(downloadUrl)
        val fileName = resolvedInfo.cleanTitle ?: MediaClassifier.deriveFileName(downloadUrl, classification.format, 0)
        val thumb = resolvedInfo.thumbnailUrl ?: if (classification.category == MediaCategory.IMAGES) downloadUrl else null
        val item = ScrapedMediaItem(
            id = "direct_${System.currentTimeMillis()}",
            url = downloadUrl,
            title = fileName,
            isVideo = classification.isVideo,
            isAudio = classification.isAudio,
            isStream = classification.isStream,
            category = classification.category,
            format = classification.format,
            mediaKind = classification.mediaKind,
            deliveryProtocol = classification.deliveryProtocol,
            liveStatus = classification.liveStatus,
            thumbnailUrl = thumb,
            mimeType = classification.mimeType,
            source = "Direct Link",
            provenance = MediaProvenance(
                extractorEngine = "Direct URL",
                pageUrl = context.url
            ),
            metadata = mapOf("source_url" to context.url),
            downloadHeaders = mapOf(
                "User-Agent" to OkHttpDownloader.DEFAULT_USER_AGENT,
                "Referer" to context.url
            )
        )
        onItemDiscovered(item)
        return MediaExtractionResult(items = listOf(item), pageTitle = fileName)
    }
}

class GalleryDlProvider : ExtractionProvider {
    override fun isApplicable(context: MediaRequestContext): Boolean {
        if (!GalleryDlEngine.isAvailable()) return false
        val support = GalleryDlEngine.checkSupport(context.url)
        return support.isSupported && "gallery-dl" in support.supportedEngines
    }

    override suspend fun extract(
        context: MediaRequestContext,
        onItemDiscovered: (ScrapedMediaItem) -> Unit,
        onStatusUpdate: (String) -> Unit
    ): MediaExtractionResult {
        onStatusUpdate("Extracting with gallery-dl...")
        val cookies = OkHttpDownloader.sharedCookieJar.getCookieString(context.url).takeIf { it.isNotBlank() }
        val res = GalleryDlEngine.extractGalleryDl(
            context.url,
            GalleryDlOptions(cookies = cookies)
        )
        if (res.success) {
            for (item in res.items) {
                onItemDiscovered(item)
            }
            return MediaExtractionResult(items = res.items, pageTitle = res.pageTitle)
        }
        return MediaExtractionResult(items = emptyList(), errorMessage = res.errorMessage)
    }
}

class YtDlpProvider : ExtractionProvider {
    override fun isApplicable(context: MediaRequestContext): Boolean {
        if (!GalleryDlEngine.isAvailable() || !MediaClassifier.isValidWebUrl(context.url)) return false
        val support = GalleryDlEngine.checkSupport(context.url)
        // Engine selection comes from yt-dlp's live extractor registry (including
        // its generic HTTP(S) fallback), never from a manually maintained host list.
        return support.isSupported && "yt-dlp" in support.supportedEngines
    }

    override suspend fun extract(
        context: MediaRequestContext,
        onItemDiscovered: (ScrapedMediaItem) -> Unit,
        onStatusUpdate: (String) -> Unit
    ): MediaExtractionResult {
        onStatusUpdate("Extracting with yt-dlp...")
        val cookies = OkHttpDownloader.sharedCookieJar.getCookieString(context.url).takeIf { it.isNotBlank() }
        val res = GalleryDlEngine.extractYtDlp(
            context.url,
            GalleryDlOptions(cookies = cookies)
        )
        if (res.success) {
            for (item in res.items) {
                onItemDiscovered(item)
            }
            return MediaExtractionResult(items = res.items, pageTitle = res.pageTitle)
        }
        return MediaExtractionResult(items = emptyList(), errorMessage = res.errorMessage)
    }
}

class StaticHtmlProvider : ExtractionProvider {
    private val scraper = StaticMediaScraper()

    override fun isApplicable(context: MediaRequestContext): Boolean = true

    override suspend fun extract(
        context: MediaRequestContext,
        onItemDiscovered: (ScrapedMediaItem) -> Unit,
        onStatusUpdate: (String) -> Unit
    ): MediaExtractionResult {
        onStatusUpdate("Parsing page HTML & DOM...")
        val res = scraper.scrape(context.url)
        for (item in res.items) {
            onItemDiscovered(item)
        }
        return MediaExtractionResult(
            items = res.items,
            pageTitle = res.pageTitle,
            errorMessage = res.errorMessage
        )
    }
}

class BrowserProvider(private val context: Context) : ExtractionProvider {
    private val browserExtractor = BrowserMediaExtractor(context)

    companion object {
        private const val MAX_EMBEDDED_PAGES = 4
        private const val MAX_EMBEDDED_FRAME_DEPTH = 2
    }

    override fun isApplicable(context: MediaRequestContext): Boolean = true

    override suspend fun extract(
        context: MediaRequestContext,
        onItemDiscovered: (ScrapedMediaItem) -> Unit,
        onStatusUpdate: (String) -> Unit
    ): MediaExtractionResult {
        // Reuse the visible browser tab first, but only treat it as authoritative when it
        // actually found video/audio/stream media. A poster or unrelated page image must not
        // prevent the isolated player-aware extraction fallback from running.
        val liveResult = LiveBrowserWebViewRegistry.captureIfAvailable(
            targetUrl = context.url,
            onItemDiscovered = onItemDiscovered,
            onStatusUpdate = onStatusUpdate
        )
        val liveVideoItems = liveResult?.items?.filter {
            it.isVideo || it.isStream
        }.orEmpty()
        val liveVideosHavePreviewMetadata = liveVideoItems.isEmpty() ||
            liveVideoItems.all { item -> !item.thumbnailUrl.isNullOrBlank() }
        val liveHasPlayableMedia = liveResult?.items?.any {
            it.isVideo || it.isAudio || it.isStream
        } == true

        // A manifest found in the visible tab is not sufficient when its poster is missing.
        // Duration is probed separately (HLS VOD has a duration; live streams may not). The
        // top-level page cannot inspect a cross-origin iframe's <video>; continue in an isolated
        // WebView so the bounded embedded-player pass can capture its poster.
        if (liveResult != null && liveHasPlayableMedia && liveVideosHavePreviewMetadata) {
            return liveResult
        }
        if (liveResult != null) {
            onStatusUpdate(
                if (liveHasPlayableMedia) {
                    "Video found; resolving missing player thumbnail/duration in embedded frames…"
                } else {
                    "The open tab had no playable media; inspecting the page and embedded players…"
                }
            )
        }

        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                browserExtractor.cleanup()
            }

            val discoveredByUrl = LinkedHashMap<String, ScrapedMediaItem>()
            liveResult?.items?.forEach { item ->
                discoveredByUrl[MediaClassifier.canonicalKey(item.url)] = item
            }

            // Each page gets one browser pass. The queue is deliberately small and depth-limited:
            // it follows visible player frames without turning every ad/analytics iframe into a
            // recursive crawl.
            val pendingPages = java.util.ArrayDeque<Pair<String, Int>>()
            val visitedPages = LinkedHashSet<String>()
            val rootKey = MediaCaptureEngine.canonicalWebPageKey(context.url)
            if (rootKey != null) visitedPages.add(rootKey)
            var scheduledEmbeddedPages = 0
            val pageTitle = liveResult?.pageTitle

            fun enqueueEmbeddedPage(url: String, parentDepth: Int) {
                if (parentDepth >= MAX_EMBEDDED_FRAME_DEPTH ||
                    scheduledEmbeddedPages >= MAX_EMBEDDED_PAGES
                ) return

                val key = MediaCaptureEngine.canonicalWebPageKey(url) ?: return
                if (AdBlockEngine.isAdOrTracker(url)) return
                synchronized(pendingPages) {
                    if (visitedPages.add(key) && scheduledEmbeddedPages < MAX_EMBEDDED_PAGES) {
                        pendingPages.addLast(url to (parentDepth + 1))
                        scheduledEmbeddedPages++
                    }
                }
            }

            fun mergeDiscoveredItem(item: ScrapedMediaItem) {
                val key = MediaClassifier.canonicalKey(item.url)
                val accepted = synchronized(discoveredByUrl) {
                    val existing = discoveredByUrl[key]
                    when {
                        existing == null -> {
                            discoveredByUrl[key] = item
                            item
                        }
                        else -> {
                            val merged = MediaClassifier.mergeScrapedMediaItems(existing, item)
                            if (merged == existing) null else {
                                discoveredByUrl[key] = merged
                                merged
                            }
                        }
                    }
                }
                accepted?.let(onItemDiscovered)
            }

            fun nextPage(): Pair<String, Int>? = synchronized(pendingPages) {
                if (pendingPages.isEmpty()) null else pendingPages.removeFirst()
            }

            fun startPage(pageUrl: String, depth: Int, attempt: Int) {
                if (!continuation.isActive) {
                    browserExtractor.cleanup()
                    return
                }

                if (depth > 0) {
                    onStatusUpdate("Inspecting embedded video player ($scheduledEmbeddedPages/$MAX_EMBEDDED_PAGES)…")
                }
                browserExtractor.startLiveExtraction(
                    targetUrl = pageUrl,
                    onStatusUpdate = { status ->
                        onStatusUpdate(if (depth > 0) "Embedded player: $status" else status)
                    },
                    onMediaDiscovered = ::mergeDiscoveredItem,
                    onFinished = { failureReason ->
                        val rendererCrashed = failureReason?.contains(
                            "Browser renderer process crashed",
                            ignoreCase = true
                        ) == true

                        if (rendererCrashed && attempt == 0 && continuation.isActive) {
                            onStatusUpdate("The page renderer stopped. Retrying this extraction pass once…")
                            startPage(pageUrl, depth, 1)
                        } else {
                            val next = nextPage()
                            if (next != null && continuation.isActive) {
                                startPage(next.first, next.second, 0)
                            } else {
                                val results = synchronized(discoveredByUrl) {
                                    discoveredByUrl.values.toList()
                                }
                                if (continuation.isActive) {
                                    continuation.resume(
                                        MediaExtractionResult(
                                            items = results,
                                            pageTitle = pageTitle,
                                            errorMessage = if (results.isEmpty()) failureReason else null
                                        ),
                                        onCancellation = { browserExtractor.cleanup() }
                                    )
                                }
                                browserExtractor.cleanup()
                            }
                        }
                    },
                    onEmbeddedPageDiscovered = { frameUrl ->
                        enqueueEmbeddedPage(frameUrl, depth)
                    }
                )
            }

            startPage(context.url, 0, 0)
        }
    }

    fun cleanup() {
        browserExtractor.cleanup()
    }
}

/**
 * Multi-Provider Media Extraction Engine Coordinator.
 * Coordinates DirectMediaProvider, GalleryDlProvider, YtDlpProvider, StaticHtmlProvider,
 * and BrowserProvider.
 * Gates headless BrowserProvider when yt-dlp or gallery-dl already succeeds on a known social/structured
 * platform so WebView network interception does not pollute muxed videos with silent DASH video segments.
 */
class DualMediaExtractor(private val context: Context) {

    private var extractionJob: Job? = null
    private var activeBrowserProvider: BrowserProvider? = null

    data class ExtractionState(
        val isRunning: Boolean = false,
        val statusMessage: String = "",
        val phase: ExtractionPhase = ExtractionPhase.IDLE,
        val pageTitle: String = "",
        val domain: String = "",
        val items: List<ScrapedMediaItem> = emptyList(),
        val errorMessage: String? = null
    )

    enum class ExtractionPhase {
        IDLE,
        DIRECT_MEDIA,
        GALLERY_DL,
        STATIC_SCRAPING,
        BROWSER_INTERCEPTING,
        AUTO_SCROLLING,
        COMPLETED,
        ERROR
    }

    private val _state = MutableStateFlow(ExtractionState())
    val state: StateFlow<ExtractionState> = _state.asStateFlow()

    companion object {
        /**
         * Kept for source and test compatibility. Browser extraction must never be suppressed
         * because yt-dlp or gallery-dl already discovered media.
         */
        @Deprecated("Browser discovery now always runs alongside structured extractors")
        fun shouldSkipHeadlessBrowser(
            targetUrl: String,
            isStructuredApplicable: Boolean,
            gdlResult: MediaExtractionResult?,
            ytdlpResult: MediaExtractionResult?
        ): Boolean = false
    }

    // Every applicable discovery engine is allowed to contribute results.
    // A successful structured extractor must never suppress browser discovery.

    fun extract(targetUrl: String, scope: CoroutineScope, directOnly: Boolean = false) {
        cancel()

        val trimmed = targetUrl.trim()
        if (!MediaClassifier.isValidWebUrl(trimmed)) {
            _state.value = ExtractionState(
                errorMessage = "Please enter a valid URL (e.g. https://example.com)",
                isRunning = false,
                items = emptyList()
            )
            return
        }

        val requestContext = MediaRequestContext.create(trimmed)
        val domain = requestContext.domain

        _state.value = ExtractionState(
            isRunning = true,
            statusMessage = "Starting extraction engine...",
            phase = ExtractionPhase.DIRECT_MEDIA,
            domain = domain,
            items = emptyList()
        )

        extractionJob = scope.launch {
            val itemsMap = LinkedHashMap<String, ScrapedMediaItem>()
            val itemsMutex = Mutex()
            val videoKeysByPosterKey = HashMap<String, MutableSet<String>>()
            val posterKeysByVideoKey = HashMap<String, Set<String>>()

            fun unindexVideo(videoKey: String) {
                posterKeysByVideoKey.remove(videoKey)?.forEach { posterKey ->
                    val videoKeys = videoKeysByPosterKey[posterKey] ?: return@forEach
                    videoKeys.remove(videoKey)
                    if (videoKeys.isEmpty()) videoKeysByPosterKey.remove(posterKey)
                }
            }

            fun indexVideo(videoKey: String, video: ScrapedMediaItem) {
                unindexVideo(videoKey)
                if (!video.isVideo) return

                val posterKeys = linkedSetOf<String>()
                video.thumbnailUrl?.let { posterKeys.add(MediaClassifier.deduplicationKey(it)) }
                val ytId = MediaClassifier.extractYouTubeVideoId(video.url) ?:
                    video.thumbnailUrl?.let { MediaClassifier.extractYouTubeVideoId(it) } ?:
                    MediaClassifier.extractYouTubeVideoId(video.provenance.pageUrl)
                if (ytId != null) {
                    posterKeys.add("ytthumb:${ytId.lowercase(java.util.Locale.ROOT)}")
                }
                if (posterKeys.isNotEmpty()) {
                    posterKeysByVideoKey[videoKey] = posterKeys
                    posterKeys.forEach { posterKey ->
                        videoKeysByPosterKey.getOrPut(posterKey) { linkedSetOf() }.add(videoKey)
                    }
                }
            }

            suspend fun updateItems(
                newList: List<ScrapedMediaItem>,
                title: String? = null,
                msg: String? = null,
                phase: ExtractionPhase? = null
            ) = withContext(Dispatchers.Default) {
                itemsMutex.withLock {
                    var modified = false
                    val sessionUpserts = LinkedHashMap<String, ScrapedMediaItem>()
                    val sessionRemovals = LinkedHashSet<String>()

                    fun rememberSessionUpsert(item: ScrapedMediaItem) {
                        val canonical = MediaClassifier.canonicalKey(item.url)
                        sessionUpserts[canonical] = item
                        sessionRemovals.remove(canonical)
                    }

                    fun rememberSessionRemoval(item: ScrapedMediaItem) {
                        val canonical = MediaClassifier.canonicalKey(item.url)
                        sessionUpserts.remove(canonical)
                        sessionRemovals.add(canonical)
                    }

                    for (item in newList) {
                        val key = MediaClassifier.deduplicationKey(item.url)

                        // Case A: Incoming item is a Video.
                        if (item.isVideo) {
                            val ytId = MediaClassifier.extractYouTubeVideoId(item.url) ?:
                                item.thumbnailUrl?.let { MediaClassifier.extractYouTubeVideoId(it) } ?:
                                MediaClassifier.extractYouTubeVideoId(item.provenance.pageUrl)
                            val videoPosterKeys = mutableSetOf<String>()
                            item.thumbnailUrl?.let { videoPosterKeys.add(MediaClassifier.deduplicationKey(it)) }
                            if (ytId != null) {
                                videoPosterKeys.add("ytthumb:${ytId.lowercase(java.util.Locale.ROOT)}")
                            }

                            var bestThumb = item.thumbnailUrl
                            for (posterKey in videoPosterKeys) {
                                val existingImage = itemsMap[posterKey]
                                if (existingImage != null && !existingImage.isVideo) {
                                    if (bestThumb == null ||
                                        MediaClassifier.compareMediaQuality(existingImage, item.copy(url = bestThumb)) > 0
                                    ) {
                                        bestThumb = existingImage.thumbnailUrl ?: existingImage.url
                                    }
                                    itemsMap.remove(posterKey)
                                    rememberSessionRemoval(existingImage)
                                    modified = true
                                }
                            }

                            val candidateVideo = if (bestThumb != item.thumbnailUrl) {
                                item.copy(thumbnailUrl = bestThumb)
                            } else item
                            val existing = itemsMap[key]
                            if (existing == null) {
                                itemsMap[key] = candidateVideo
                                indexVideo(key, candidateVideo)
                                rememberSessionUpsert(candidateVideo)
                                modified = true
                            } else {
                                val cmp = MediaClassifier.compareMediaQuality(candidateVideo, existing)
                                val preferred = if (cmp > 0) candidateVideo else existing
                                val secondary = if (preferred === candidateVideo) existing else candidateVideo
                                val engines = listOf(
                                    existing.provenance.extractorEngine,
                                    candidateVideo.provenance.extractorEngine
                                ).distinct()
                                val upgraded = preferred.copy(
                                    id = existing.id,
                                    thumbnailUrl = preferred.thumbnailUrl ?: secondary.thumbnailUrl,
                                    provenance = preferred.provenance.copy(
                                        extractorEngine = engines.joinToString(" + ")
                                    ),
                                    downloadHeaders = secondary.downloadHeaders + preferred.downloadHeaders,
                                    metadata = secondary.metadata + preferred.metadata
                                )
                                if (upgraded != existing) {
                                    itemsMap[key] = upgraded
                                    indexVideo(key, upgraded)
                                    rememberSessionUpsert(upgraded)
                                    modified = true
                                }
                            }
                            continue
                        }

                        // Case B: Incoming image is a video poster. Resolve matching
                        // videos from the reverse index rather than scanning the whole map.
                        val matchingVideoKeys = videoKeysByPosterKey[key]?.toList().orEmpty()
                        if (matchingVideoKeys.isNotEmpty()) {
                            for (videoKey in matchingVideoKeys) {
                                val existingVideo = itemsMap[videoKey] ?: continue
                                val existingPoster = existingVideo.thumbnailUrl
                                if (existingPoster == null ||
                                    MediaClassifier.compareMediaQuality(
                                        item,
                                        existingVideo.copy(url = existingPoster)
                                    ) > 0
                                ) {
                                    val updatedVideo = existingVideo.copy(
                                        thumbnailUrl = item.thumbnailUrl ?: item.url
                                    )
                                    itemsMap[videoKey] = updatedVideo
                                    indexVideo(videoKey, updatedVideo)
                                    rememberSessionUpsert(updatedVideo)
                                    modified = true
                                }
                            }
                            continue
                        }

                        val existing = itemsMap[key]
                        if (existing == null) {
                            itemsMap[key] = item
                            rememberSessionUpsert(item)
                            modified = true
                        } else {
                            // Merge and deduplicate across scrapers and variants.
                            val cmp = MediaClassifier.compareMediaQuality(item, existing)
                            val preferred = if (cmp > 0) item else existing
                            val secondary = if (preferred === item) existing else item

                            val engines = listOf(
                                existing.provenance.extractorEngine,
                                item.provenance.extractorEngine
                            ).distinct()
                            val mergedThumb = preferred.thumbnailUrl ?: secondary.thumbnailUrl
                            val mergedResolution = when {
                                MediaClassifier.parsePixelArea(preferred) != null ->
                                    preferred.resolutionHint ?: secondary.resolutionHint
                                MediaClassifier.parsePixelArea(secondary) != null ->
                                    secondary.resolutionHint ?: preferred.resolutionHint
                                !preferred.resolutionHint.isNullOrBlank() && preferred.resolutionHint != "Network" ->
                                    preferred.resolutionHint
                                !secondary.resolutionHint.isNullOrBlank() && secondary.resolutionHint != "Network" ->
                                    secondary.resolutionHint
                                else -> preferred.resolutionHint ?: secondary.resolutionHint
                            }
                            val mergedHeaders = secondary.downloadHeaders + preferred.downloadHeaders
                            val resolvedUrl = MediaClassifier.resolveOriginalMedia(preferred.url).mediaUrl

                            val upgraded = preferred.copy(
                                id = existing.id,
                                url = resolvedUrl,
                                thumbnailUrl = mergedThumb,
                                resolutionHint = mergedResolution,
                                provenance = preferred.provenance.copy(
                                    extractorEngine = engines.joinToString(" + ")
                                ),
                                downloadHeaders = mergedHeaders,
                                metadata = secondary.metadata + preferred.metadata
                            )
                            if (upgraded != existing) {
                                itemsMap[key] = upgraded
                                rememberSessionUpsert(upgraded)
                                modified = true
                            }
                        }
                    }

                    if (modified || msg != null || phase != null || title != null) {
                        val currentItems = itemsMap.values.toList()
                        _state.value = _state.value.copy(
                            items = currentItems,
                            pageTitle = if (_state.value.pageTitle.isBlank() && !title.isNullOrBlank()) {
                                title
                            } else {
                                _state.value.pageTitle
                            },
                            statusMessage = msg ?: _state.value.statusMessage,
                            phase = phase ?: _state.value.phase
                        )
                        DownloaderSession.applyDiscoveredDelta(
                            upserts = sessionUpserts.values.toList(),
                            removedCanonicalKeys = sessionRemovals
                        )
                        if (title != null && title.isNotBlank()) {
                            DownloaderSession.setPageTitle(title)
                        }
                        if (msg != null) {
                            DownloaderSession.setStatusMessage(msg)
                        }
                    }
                }
            }

            suspend fun updateStatus(status: String, phase: ExtractionPhase? = null) = itemsMutex.withLock {
                _state.value = _state.value.copy(
                    statusMessage = status,
                    phase = phase ?: _state.value.phase
                )
            }

            try {
                // Provider 1: Direct Media Provider (Fast-path initial discovery)
                val directProvider = DirectMediaProvider()
                if (directProvider.isApplicable(requestContext)) {
                    updateStatus("Identified direct media link...", ExtractionPhase.DIRECT_MEDIA)
                    val directRes = coroutineScope {
                        directProvider.extract(
                            context = requestContext,
                            onItemDiscovered = { item -> launch { updateItems(listOf(item)) } },
                            onStatusUpdate = {}
                        )
                    }
                    if (directRes.items.isNotEmpty()) {
                        updateItems(
                            newList = directRes.items,
                            title = directRes.pageTitle ?: domain,
                            msg = "Discovered direct media file"
                        )
                    }
                }

                if (directOnly) {
                    itemsMutex.withLock {
                        _state.value = _state.value.copy(
                            isRunning = false,
                            phase = ExtractionPhase.COMPLETED,
                            statusMessage = if (itemsMap.isNotEmpty()) "Discovered direct media file" else "No direct media found"
                        )
                    }
                    return@launch
                }

                val galleryDlProvider = GalleryDlProvider()
                val ytDlpProvider = YtDlpProvider()
                val staticHtmlProvider = StaticHtmlProvider()
                // Initialize Python-backed extractors off the main thread. These are independent
                // discovery passes: none may suppress another merely because it found media.
                withContext(Dispatchers.IO) {
                    GalleryDlEngine.init(context.applicationContext)
                }

                var gdlResult: MediaExtractionResult? = null
                var ytdlpResult: MediaExtractionResult? = null
                var staticResult: MediaExtractionResult? = null
                var browserResult: MediaExtractionResult? = null

                updateStatus("Searching with all available extraction engines...", ExtractionPhase.GALLERY_DL)

                try {
                    coroutineScope {
                        val gdlDeferred = async(Dispatchers.IO) {
                            try {
                                if (galleryDlProvider.isApplicable(requestContext)) {
                                    galleryDlProvider.extract(
                                        context = requestContext,
                                        onItemDiscovered = { item ->
                                            launch { updateItems(listOf(item)) }
                                        },
                                        onStatusUpdate = { status ->
                                            launch { updateStatus(status, ExtractionPhase.GALLERY_DL) }
                                        }
                                    )
                                } else null
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                Log.w("DualMediaExtractor", "gallery-dl extraction error", e)
                                null
                            }
                        }

                        val ytdlpDeferred = async(Dispatchers.IO) {
                            try {
                                if (ytDlpProvider.isApplicable(requestContext)) {
                                    ytDlpProvider.extract(
                                        context = requestContext,
                                        onItemDiscovered = { item ->
                                            launch { updateItems(listOf(item)) }
                                        },
                                        onStatusUpdate = { status ->
                                            launch { updateStatus(status, ExtractionPhase.GALLERY_DL) }
                                        }
                                    )
                                } else null
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                Log.w("DualMediaExtractor", "yt-dlp extraction error", e)
                                null
                            }
                        }

                        val staticDeferred = async(Dispatchers.IO) {
                            try {
                                staticHtmlProvider.extract(
                                    context = requestContext,
                                    onItemDiscovered = { item ->
                                        launch { updateItems(listOf(item)) }
                                    },
                                    onStatusUpdate = { status ->
                                        launch { updateStatus(status, ExtractionPhase.STATIC_SCRAPING) }
                                    }
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                Log.w("DualMediaExtractor", "StaticHtmlProvider error", e)
                                null
                            }
                        }

                        // Start the live WebView extraction at the same time as the other engines,
                        // including on sites supported by gallery-dl / yt-dlp. It may discover
                        // JavaScript-created URLs, lazy-loaded media, and network-only candidates.
                        val browserProvider = BrowserProvider(context)
                        activeBrowserProvider = browserProvider
                        val browserDeferred = async {
                            try {
                                browserProvider.extract(
                                    context = requestContext,
                                    onItemDiscovered = { item ->
                                        launch { updateItems(listOf(item)) }
                                    },
                                    onStatusUpdate = { status ->
                                        val phase = if (status.contains("scrolling", ignoreCase = true)) {
                                            ExtractionPhase.AUTO_SCROLLING
                                        } else {
                                            ExtractionPhase.BROWSER_INTERCEPTING
                                        }
                                        launch { updateStatus(status, phase) }
                                    }
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                Log.w("DualMediaExtractor", "Browser extraction error", e)
                                null
                            }
                        }

                        // Await every provider independently. All discoveries have already been
                        // streamed into updateItems; these awaits ensure no engine is abandoned.
                        gdlResult = gdlDeferred.await()
                        ytdlpResult = ytdlpDeferred.await()
                        staticResult = staticDeferred.await()
                        browserResult = browserDeferred.await()

                        if (gdlResult != null && gdlResult.items.isNotEmpty()) {
                            updateItems(gdlResult.items, title = gdlResult.pageTitle)
                        }
                        if (ytdlpResult != null && ytdlpResult.items.isNotEmpty()) {
                            updateItems(ytdlpResult.items, title = ytdlpResult.pageTitle)
                        }
                        if (staticResult != null && staticResult.items.isNotEmpty()) {
                            updateItems(staticResult.items, title = staticResult.pageTitle)
                        }
                        if (browserResult != null && browserResult.items.isNotEmpty()) {
                            updateItems(browserResult.items, title = browserResult.pageTitle)
                        }
                    }
                } finally {
                    activeBrowserProvider?.cleanup()
                    activeBrowserProvider = null
                }

                itemsMutex.withLock {
                    val finalCount = itemsMap.size
                    val detectedReason: String? = if (finalCount == 0) {
                        browserResult?.errorMessage?.takeIf { it.isNotBlank() }
                            ?: staticResult?.errorMessage?.takeIf { it.isNotBlank() }
                            ?: gdlResult?.errorMessage?.takeIf { it.isNotBlank() }
                    } else null

                    _state.value = _state.value.copy(
                        isRunning = false,
                        phase = if (detectedReason != null) ExtractionPhase.ERROR else ExtractionPhase.COMPLETED,
                        statusMessage = if (finalCount > 0) "Extraction completed. Discovered $finalCount media items." else (detectedReason ?: "No media discovered on this page."),
                        errorMessage = detectedReason
                    )
                    if (detectedReason != null && finalCount == 0) {
                        DownloaderSession.setStatusMessage(detectedReason)
                    }
                }
            } catch (ce: CancellationException) {
                _state.value = _state.value.copy(
                    isRunning = false,
                    phase = ExtractionPhase.IDLE,
                    statusMessage = "Extraction stopped"
                )
            } catch (e: Exception) {
                Log.e("DualMediaExtractor", "Orchestration error", e)
                _state.value = _state.value.copy(
                    isRunning = false,
                    phase = ExtractionPhase.ERROR,
                    statusMessage = "Extraction failed: ${e.localizedMessage}",
                    errorMessage = e.localizedMessage
                )
            }
        }
    }

    @Synchronized
    fun addDiscoveredItems(newList: List<ScrapedMediaItem>, title: String? = null, domain: String? = null) {
        val existingMap = LinkedHashMap<String, ScrapedMediaItem>()
        for (item in _state.value.items) {
            existingMap[MediaClassifier.deduplicationKey(item.url)] = item
        }
        var modified = false
        for (item in newList) {
            val key = MediaClassifier.deduplicationKey(item.url)
            val existing = existingMap[key]
            if (existing == null) {
                existingMap[key] = item
                modified = true
            } else {
                val cmp = MediaClassifier.compareMediaQuality(item, existing)
                val preferred = if (cmp > 0) item else existing
                val secondary = if (preferred === item) existing else item
                val engines = listOf(existing.provenance.extractorEngine, item.provenance.extractorEngine).distinct()
                val mergedEngine = engines.joinToString(" + ")
                val mergedThumb = preferred.thumbnailUrl ?: secondary.thumbnailUrl
                val mergedHeaders = secondary.downloadHeaders + preferred.downloadHeaders
                val resolvedUrl = MediaClassifier.resolveOriginalMedia(preferred.url).mediaUrl
                val upgraded = preferred.copy(
                    id = existing.id,
                    url = resolvedUrl,
                    thumbnailUrl = mergedThumb,
                    provenance = preferred.provenance.copy(extractorEngine = mergedEngine),
                    downloadHeaders = mergedHeaders,
                    metadata = secondary.metadata + preferred.metadata
                )
                if (upgraded != existing) {
                    existingMap[key] = upgraded
                    modified = true
                }
            }
        }
        if (modified || title != null || domain != null) {
            _state.value = _state.value.copy(
                items = existingMap.values.toList(),
                pageTitle = title ?: _state.value.pageTitle,
                domain = domain ?: _state.value.domain,
                statusMessage = "Discovered ${existingMap.size} media items from Browser"
            )
        }
    }

    fun addDiscoveredItem(item: ScrapedMediaItem) {
        addDiscoveredItems(listOf(item))
    }

    fun cancel() {
        extractionJob?.cancel()
        extractionJob = null
        activeBrowserProvider?.cleanup()
        activeBrowserProvider = null
        if (_state.value.isRunning) {
            _state.value = _state.value.copy(
                isRunning = false,
                phase = ExtractionPhase.IDLE,
                statusMessage = "Extraction stopped"
            )
        }
    }

    fun reset() {
        cancel()
        _state.value = ExtractionState()
    }

    fun cleanup() {
        reset()
    }
}

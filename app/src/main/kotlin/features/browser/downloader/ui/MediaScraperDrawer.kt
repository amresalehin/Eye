package com.amresalehin.emregallery.browser.downloader

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emregallery.core.media.DeliveryProtocol
import com.amresalehin.emregallery.core.media.LiveStatus
import com.amresalehin.emregallery.core.media.MediaCategory
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.core.media.MediaKind
import com.amresalehin.emregallery.core.media.formatBytes
import com.amresalehin.emregallery.core.media.formatDuration
import com.amresalehin.emregallery.core.network.OkHttpDownloader

/**
 * Real Scraped Media Card displayed in the 3-column grid
 */
@Composable
fun RealScrapedCard(
    item: ScrapedMediaItem,
    isSelected: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    dynamicDimensions: Map<String, Pair<Int, Int>> = emptyMap(),
    dynamicDurations: Map<String, Long> = emptyMap()
) {
    val durationMillis = resolveScrapedDurationMillis(item, dynamicDurations)
    val mosaicHeight = remember(item, dynamicDimensions[item.id]) {
        val (width, height) = dynamicDimensions[item.id] ?: parseScrapedMediaDimensions(item)
        if (width != null && height != null && width > 0) {
            val ratio = height.toFloat() / width.toFloat()
            when {
                ratio > 1.25f -> 160.dp // portrait
                ratio < 0.75f -> 100.dp // landscape
                else -> 125.dp
            }
        } else if (item.isStream || item.isVideo) {
            130.dp
        } else if (item.isAudio) {
            95.dp
        } else {
            val mod = Math.abs(item.url.hashCode()) % 4
            when (mod) {
                0 -> 155.dp
                1 -> 115.dp
                2 -> 140.dp
                else -> 120.dp
            }
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onToggle() }
            .testTag("scraped_media_card_${item.id}"),
        shape = RoundedCornerShape(16.dp),
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(mosaicHeight)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                val previewUrl = item.thumbnailUrl ?: item.url
                if (item.category == MediaCategory.AUDIO && item.thumbnailUrl == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Audiotrack,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                } else {
                    SubcomposeAsyncImage(
                        model = previewUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        loading = {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f)),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 1.5.dp,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                )
                            }
                        },
                        error = {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (item.isVideo || item.isStream) Icons.Default.VideoLibrary else Icons.Default.Image,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    )
                }

                // Top Format / Resolution Badge
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color.Black.copy(alpha = 0.65f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                ) {
                    val formatLabel = item.format.uppercase(Locale.ROOT).ifBlank {
                        if (item.isStream) "HLS" else if (item.isVideo) "MP4" else "IMG"
                    }
                    Text(
                        text = formatLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }

                // Checkbox indicator on top right
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(20.dp)
                ) {
                    if (isSelected) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(2.dp)
                            )
                        }
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.40f),
                            border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.75f)),
                            modifier = Modifier.fillMaxSize()
                        ) {}
                    }
                }

                // Bottom-Right Duration Badge for videos, audio, and streams
                if (durationMillis != null && durationMillis > 0L && (item.isVideo || item.isAudio || item.isStream)) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Black.copy(alpha = 0.72f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .testTag("scraped_media_duration_${item.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = if (item.isAudio || item.category == MediaCategory.AUDIO) Icons.Default.Audiotrack else Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(10.dp)
                            )
                            Text(
                                text = formatDuration(durationMillis),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 9.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Card Footer
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    softWrap = false,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val (w, h) = dynamicDimensions[item.id] ?: parseScrapedMediaDimensions(item)
                    val dimText = when {
                        w != null && h != null -> "${w}x${h}"
                        w != null -> "${w}w"
                        !item.resolutionHint.isNullOrBlank() -> item.resolutionHint
                        else -> item.category.name.lowercase().replaceFirstChar { it.uppercase() }
                    }
                    Text(
                        text = dimText ?: "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Comprehensive parser for media dimensions from resolution hints, URL patterns, and titles.
 */
fun parseScrapedMediaDimensions(item: ScrapedMediaItem): Pair<Int?, Int?> {
    val hint = item.resolutionHint?.trim()
    if (!hint.isNullOrBlank()) {
        val match = Regex("""(\d{2,5})\s*[xX×]\s*(\d{2,5})""").find(hint)
        if (match != null) {
            val w = match.groupValues[1].toIntOrNull()
            val h = match.groupValues[2].toIntOrNull()
            if (w != null && h != null && w > 0 && h > 0) return Pair(w, h)
        }
        val pMatch = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE).find(hint)
        if (pMatch != null) {
            val h = pMatch.groupValues[1].toIntOrNull()
            if (h != null && h > 0) {
                return Pair((h * 16) / 9, h)
            }
        }
        val wMatch = Regex("""(\d{2,5})w""", RegexOption.IGNORE_CASE).find(hint)
        if (wMatch != null) {
            val w = wMatch.groupValues[1].toIntOrNull()
            if (w != null && w > 0) return Pair(w, null)
        }
        val pxMatch = Regex("""(\d{2,5})px""", RegexOption.IGNORE_CASE).find(hint)
        if (pxMatch != null) {
            val w = pxMatch.groupValues[1].toIntOrNull()
            if (w != null && w > 0) return Pair(w, null)
        }
    }

    // 1. WxH in URL or Title (e.g., 800x600, 1920x1080)
    val urlMatch = Regex("""(?:^|[/_.-])(\d{2,5})\s*[xX×]\s*(\d{2,5})(?:[/_.-]|$)""").find(item.url)
        ?: Regex("""(?:^|[/_.-])(\d{2,5})\s*[xX×]\s*(\d{2,5})(?:[/_.-]|$)""").find(item.title)
    if (urlMatch != null) {
        val w = urlMatch.groupValues[1].toIntOrNull()
        val h = urlMatch.groupValues[2].toIntOrNull()
        if (w != null && h != null && w >= 10 && h >= 10) {
            return Pair(w, h)
        }
    }

    // 2. Wikimedia / standard thumbnail pattern: /(\d+)px- or title starting with (\d+)px
    val pxMatch = Regex("""(?:^|[/_-])(\d{2,5})px(?:[-_./]|$)""", RegexOption.IGNORE_CASE).find(item.url)
        ?: Regex("""(?:^|[/_-])(\d{2,5})px(?:[-_./]|$)""", RegexOption.IGNORE_CASE).find(item.title)
    if (pxMatch != null) {
        val w = pxMatch.groupValues[1].toIntOrNull()
        if (w != null && w >= 10) {
            return Pair(w, null)
        }
    }

    // 3. Query params: ?width=800&height=600 or ?w=800&h=600
    val wQuery = Regex("""[?&](?:width|w)=(\d{2,5})""", RegexOption.IGNORE_CASE).find(item.url)?.groupValues?.get(1)?.toIntOrNull()
    val hQuery = Regex("""[?&](?:height|h)=(\d{2,5})""", RegexOption.IGNORE_CASE).find(item.url)?.groupValues?.get(1)?.toIntOrNull()
    if (wQuery != null || hQuery != null) {
        return Pair(wQuery, hQuery)
    }

    // 4. Folder dimension descriptor e.g. /736x/, /474x/, /236x/
    val folderDim = Regex("""/(\d{2,5})x/""").find(item.url)?.groupValues?.get(1)?.toIntOrNull()
    if (folderDim != null && folderDim >= 10) {
        return Pair(folderDim, null)
    }

    return Pair(null, null)
}

private val NON_DIMENSION_RESOLUTION_HINTS = setOf(
    "network", "dom", "html", "css", "srcset", "iframe", "opengraph", "poster",
    "full link", "audio", "video", "image", "stream", "json-ld", "json-ld-thumb",
    "json-ld-image", "background", "meta", "link"
)

/**
 * Formats a scraped media item's primary metadata badge for DownloaderMediaCard:
 * 1. Exact dimensions ("W × H" or "Ww") when probed or parsed from URL/hint.
 * 2. Explicit resolution hint (e.g. "1080p", "4K") when non-generic.
 * 3. Known file size (e.g. "2.4 MB", "340 KB") when sizeBytes or probed Content-Length is available.
 * 4. Clean source or format label (e.g. "yt-dlp", "MP3", "MP4") without dummy dimension placeholders.
 */
fun formatScrapedMediaDimensionOrSize(
    item: ScrapedMediaItem,
    dynamicDimensions: Map<String, Pair<Int, Int>> = emptyMap()
): String {
    val probed = dynamicDimensions[item.id] ?: ImageDimensionProber.getCached(item.url)
    if (probed != null && probed.first > 0 && probed.second > 0) {
        return "${probed.first} × ${probed.second}"
    }

    val (parsedW, parsedH) = parseScrapedMediaDimensions(item)
    if (parsedW != null && parsedH != null && parsedW > 0 && parsedH > 0) {
        return "$parsedW × $parsedH"
    }
    if (parsedW != null && parsedW > 0) {
        return "${parsedW}w"
    }

    val hint = item.resolutionHint?.trim()
    if (!hint.isNullOrBlank() && hint.lowercase(Locale.ROOT) !in NON_DIMENSION_RESOLUTION_HINTS) {
        return hint
    }

    val knownBytes = item.sizeBytes?.takeIf { it > 0L }
        ?: ImageDimensionProber.getCachedSize(item.url)?.takeIf { it > 0L }
    if (knownBytes != null) {
        return formatBytes(knownBytes)
    }

    val formatClean = item.format.trim().uppercase(Locale.ROOT)
    val engineLabels = setOf("dom", "yt-dlp", "ytdlp", "gallery-dl", "gallerydl", "hybrid", "static", "browser")
    val cleanFormat = formatClean.takeIf { it.isNotBlank() && it.lowercase(Locale.ROOT) !in engineLabels }
    val cleanSource = item.source.trim().takeIf { it.isNotBlank() && it.lowercase(Locale.ROOT) !in engineLabels }
    return when {
        cleanFormat != null -> cleanFormat
        cleanSource != null -> cleanSource
        else -> item.mediaKind.singularLabel
    }
}

/**
 * Evaluates whether a media item satisfies the active dimension filter.
 */
fun passesDimensionFilter(
    item: ScrapedMediaItem,
    targetMinWidth: Int,
    targetMinHeight: Int,
    dynamicDimensions: Map<String, Pair<Int, Int>>
): Boolean {
    // 1. Any Dimensions setting (default 0, 0) matches everything
    if (targetMinWidth <= 0 && targetMinHeight <= 0) return true

    // 2. Audio, Video, and Stream files have no image-based spatial filtering requirements; exclude them from dimension filtering
    if (item.mediaKind != MediaKind.IMAGE) {
        return true
    }

    // 3. Reject decorative small UI elements, buttons, icons, or donate badges
    val lowerUrl = item.url.lowercase(Locale.ROOT)
    val lowerTitle = item.title.lowercase(Locale.ROOT)
    val isTinyUiMedia = lowerUrl.contains("donate") || lowerUrl.contains("/icon") ||
            lowerUrl.contains("-icon.") || lowerUrl.contains("_icon.") ||
            lowerUrl.contains("favicon") || lowerUrl.contains("badge") ||
            lowerTitle.contains("donate") || lowerTitle.contains("favicon") ||
            lowerTitle.contains("icon")
    if (isTinyUiMedia) {
        return false
    }

    val (w, h) = dynamicDimensions[item.id] ?: parseScrapedMediaDimensions(item)

    // Treat unknown dimensions as pending or excluded in strict mode
    if (targetMinWidth > 0 && w == null) return false
    if (targetMinHeight > 0 && h == null) return false

    // When strict filtering is active, require every enabled dimension constraint to be satisfied
    if (targetMinWidth > 0 && (w == null || w < targetMinWidth)) return false
    if (targetMinHeight > 0 && (h == null || h < targetMinHeight)) return false

    return true
}

/**
 * Lightweight background prober for media items with undetermined dimensions.
 * Uses Semaphore(4) concurrency throttling, HttpUrl validation, `Accept-Encoding: identity`,
 * and HTTP Range 0-8191 with immediate stream/response closure after reading the 8 KB header.
 */
object ImageDimensionProber {
    val probeSemaphore = Semaphore(4)
    private val dimCache = ConcurrentHashMap<String, Pair<Int, Int>>()
    private val sizeCache = ConcurrentHashMap<String, Long>()

    suspend fun probe(url: String, referer: String? = null): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        val cleanUrl = if (url.startsWith("//")) "https:$url" else url
        dimCache[cleanUrl]?.let { return@withContext it }

        val httpUrl = cleanUrl.toHttpUrlOrNull() ?: return@withContext null

        probeSemaphore.withPermit {
            dimCache[cleanUrl]?.let { return@withPermit it }

            try {
                val reqBuilder = okhttp3.Request.Builder()
                    .url(httpUrl)
                    .header("User-Agent", OkHttpDownloader.DEFAULT_USER_AGENT)
                    .header("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
                    .header("Accept-Encoding", "identity")
                    .header("Range", "bytes=0-8191")

                if (!referer.isNullOrBlank()) {
                    reqBuilder.header("Referer", referer)
                } else if (cleanUrl.contains("wikimedia.org") || cleanUrl.contains("wikipedia.org")) {
                    reqBuilder.header("Referer", "https://en.wikipedia.org/")
                }

                OkHttpDownloader.client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val contentRange = resp.header("Content-Range")
                        val totalSize = if (!contentRange.isNullOrBlank() && contentRange.contains("/")) {
                            contentRange.substringAfterLast("/").trim().toLongOrNull()
                        } else if (resp.code == 200) {
                            resp.header("Content-Length")?.toLongOrNull()
                        } else null

                        if (totalSize != null && totalSize > 0L) {
                            sizeCache[cleanUrl] = totalSize
                        }

                        val body = resp.body ?: return@withPermit null
                        val maxProbeBytes = 8192
                        val buffer = ByteArray(maxProbeBytes)
                        var totalRead = 0
                        body.byteStream().use { stream ->
                            while (totalRead < maxProbeBytes) {
                                val read = stream.read(buffer, totalRead, maxProbeBytes - totalRead)
                                if (read == -1) break
                                totalRead += read
                            }
                        }
                        if (totalRead > 0) {
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(buffer, 0, totalRead, opts)
                            if (opts.outWidth > 0 && opts.outHeight > 0) {
                                val dims = Pair(opts.outWidth, opts.outHeight)
                                dimCache[cleanUrl] = dims
                                return@withPermit dims
                            }
                        }
                    }
                }
            } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; runCatching { android.util.Log.w("MediaScraperDrawer", "Suppressed exception: ${e.message}", e) } }
            null
        }
    }

    fun getCached(url: String): Pair<Int, Int>? {
        val cleanUrl = if (url.startsWith("//")) "https:$url" else url
        return dimCache[cleanUrl]
    }

    fun getCachedSize(url: String): Long? {
        val cleanUrl = if (url.startsWith("//")) "https:$url" else url
        return sizeCache[cleanUrl]
    }
}

/**
 * Resolves the best available media duration (in milliseconds) for a pre-download scraped item:
 * 1. Scraped item's explicit [ScrapedMediaItem.durationMillis]
 * 2. Metadata `"duration_ms"`
 * 3. Dynamically probed duration in [dynamicDurations]
 * 4. Cached result in [VideoDurationProber]
 */
fun resolveScrapedDurationMillis(
    item: ScrapedMediaItem,
    dynamicDurations: Map<String, Long> = emptyMap()
): Long? {
    item.durationMillis?.takeIf { it > 0L }?.let { return it }
    item.metadata["duration_ms"]?.toLongOrNull()?.takeIf { it > 0L }?.let { return it }
    dynamicDurations[item.id]?.takeIf { it > 0L }?.let { return it }
    return VideoDurationProber.getCached(item.url)
}

/**
 * Lightweight background prober for direct video/audio URLs missing page-level duration metadata.
 * Uses MediaMetadataRetriever with Semaphore(2) throttling, timeout guard, and negative caching (-1L).
 */
object VideoDurationProber {
    val probeSemaphore = Semaphore(2)
    private val durationCache = ConcurrentHashMap<String, Long>()
    private val liveStatusCache = ConcurrentHashMap<String, LiveStatus>()
    private val mediaKindCache = ConcurrentHashMap<String, MediaKind>()

    private val DIRECT_MEDIA_EXTENSIONS = setOf(
        "mp4", "m4v", "webm", "mov", "mkv", "avi", "3gp",
        "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac"
    )

    private val STREAM_MANIFEST_MARKERS = listOf(".m3u8", ".mpd", "master.json", "playlist.json")
    private val HLS_DURATION_REGEX = Regex("""(?m)^#EXTINF:([0-9]+(?:\.[0-9]+)?)""")
    private val DASH_DURATION_REGEX = Regex("""(?i)mediaPresentationDuration\s*=\s*["'](PT[^"']+)["']""")

    fun normalizeUrl(url: String): String = if (url.startsWith("//")) "https:$url" else url.trim()

    internal fun parseHlsLiveStatus(playlist: String): LiveStatus {
        val upper = playlist.uppercase(Locale.ROOT)
        return when {
            upper.contains("#EXT-X-PLAYLIST-TYPE:VOD") -> LiveStatus.VOD
            upper.contains("#EXT-X-PLAYLIST-TYPE:EVENT") -> LiveStatus.EVENT
            upper.contains("#EXT-X-ENDLIST") -> LiveStatus.VOD
            upper.contains("#EXTINF:") && !upper.contains("#EXT-X-STREAM-INF:") -> LiveStatus.LIVE
            else -> LiveStatus.UNKNOWN
        }
    }

    internal fun parseDashLiveStatus(manifest: String): LiveStatus {
        val type = Regex("""(?i)\btype\s*=\s*["'](static|dynamic)["']""")
            .find(manifest)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT)
        return when (type) {
            "static" -> LiveStatus.VOD
            "dynamic" -> LiveStatus.LIVE
            else -> LiveStatus.UNKNOWN
        }
    }

    internal fun parseHlsMediaKind(playlist: String): MediaKind? {
        val lines = playlist.lines()
        val variantLines = lines.filter { it.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) }
        if (variantLines.isNotEmpty()) {
            val codecs = variantLines.mapNotNull {
                Regex("""(?i)CODECS\s*=\s*["']([^"']+)["']""").find(it)?.groupValues?.getOrNull(1)
            }.joinToString(",").lowercase(Locale.ROOT)
            val hasVideoCodec = listOf("avc1", "hvc1", "hev1", "vp09", "av01", "theora").any(codecs::contains)
            val hasAudioCodec = listOf("mp4a", "ac-3", "ec-3", "opus", "vorbis", "flac").any(codecs::contains)
            if (hasVideoCodec) return MediaKind.VIDEO
            if (hasAudioCodec) return MediaKind.AUDIO
        }

        val segmentExtensions = lines.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { it.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() }
            .toList()
        if (segmentExtensions.isNotEmpty()) {
            if (segmentExtensions.any { it in setOf("aac", "ac3", "ec3", "m4a", "mp3", "opus", "ogg") }) {
                return MediaKind.AUDIO
            }
            if (segmentExtensions.any { it in setOf("ts", "m4s", "mp4", "cmfv", "cmfa") }) {
                return MediaKind.VIDEO
            }
        }
        return null
    }

    internal fun parseDashMediaKind(manifest: String): MediaKind? {
        val audio = Regex("""(?i)(?:contentType|mimeType)\s*=\s*["'](?:audio|audio/[^"']+)["']""").containsMatchIn(manifest)
        val video = Regex("""(?i)(?:contentType|mimeType)\s*=\s*["'](?:video|video/[^"']+)["']""").containsMatchIn(manifest)
        return when {
            video -> MediaKind.VIDEO
            audio -> MediaKind.AUDIO
            else -> null
        }
    }

    fun getCachedLiveStatus(url: String): LiveStatus =
        liveStatusCache[normalizeUrl(url)] ?: LiveStatus.UNKNOWN

    fun getCachedMediaKind(url: String): MediaKind? =
        mediaKindCache[normalizeUrl(url)]

    fun isDirectlyProbable(item: ScrapedMediaItem): Boolean {
        val cleanUrl = normalizeUrl(item.url)
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) return false

        if (item.deliveryProtocol == DeliveryProtocol.HLS || item.deliveryProtocol == DeliveryProtocol.DASH) {
            return MediaClassifier.isStreamManifestUrl(cleanUrl) &&
                (item.mediaKind == MediaKind.VIDEO || item.mediaKind == MediaKind.AUDIO)
        }
        if (item.mediaKind != MediaKind.VIDEO && item.mediaKind != MediaKind.AUDIO) return false

        val lowerUrl = cleanUrl.lowercase(Locale.ROOT)
        if (STREAM_MANIFEST_MARKERS.any { lowerUrl.contains(it) }) return false
        val path = lowerUrl.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "")
        if (ext in DIRECT_MEDIA_EXTENSIONS) return true
        if (lowerUrl.contains("videoplayback") || lowerUrl.contains("googlevideo.com")) return true

        val mimeLower = item.mimeType.lowercase(Locale.ROOT)
        val isMediaMime = (mimeLower.startsWith("video/") || mimeLower.startsWith("audio/")) &&
            !mimeLower.contains("mpegurl") && !mimeLower.contains("dash")
        return isMediaMime &&
            (item.source.equals("Network", ignoreCase = true) || item.source.equals("DOM", ignoreCase = true))
    }

    suspend fun probe(
        url: String,
        referer: String? = null,
        requestHeaders: Map<String, String> = emptyMap()
    ): Long? = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeUrl(url)
        durationCache[cleanUrl]?.let { cached ->
            return@withContext if (cached > 0L) cached else null
        }
        if (cleanUrl.toHttpUrlOrNull() == null) return@withContext null

        probeSemaphore.withPermit {
            durationCache[cleanUrl]?.let { cached ->
                return@withPermit if (cached > 0L) cached else null
            }

            val parsedDuration = withTimeoutOrNull(9_000L) {
                when {
                    cleanUrl.substringBefore('?').substringBefore('#').endsWith(".m3u8", true) ->
                        probeHlsDuration(cleanUrl, referer, requestHeaders)
                    cleanUrl.substringBefore('?').substringBefore('#').endsWith(".mpd", true) ->
                        probeDashDuration(cleanUrl, referer, requestHeaders)
                    else -> probeDirectDuration(cleanUrl, referer, requestHeaders)
                }
            }

            if (parsedDuration != null && parsedDuration > 0L) {
                durationCache[cleanUrl] = parsedDuration
                parsedDuration
            } else {
                durationCache[cleanUrl] = -1L
                null
            }
        }
    }

    private fun buildProbeHeaders(referer: String?, supplied: Map<String, String>): Map<String, String> {
        val headers = linkedMapOf<String, String>()
        headers["User-Agent"] = supplied.entries.firstOrNull { it.key.equals("User-Agent", true) }
            ?.value?.takeIf { it.isNotBlank() } ?: OkHttpDownloader.DEFAULT_USER_AGENT
        supplied.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank() && value.length <= 2048) {
                val allowed = setOf(
                    "referer", "origin", "accept", "accept-language", "cookie",
                    "authorization", "sec-fetch-site", "sec-fetch-mode", "sec-fetch-dest",
                    "sec-ch-ua", "sec-ch-ua-mobile", "sec-ch-ua-platform"
                )
                if (key.lowercase(Locale.ROOT) in allowed) headers[key] = value
            }
        }
        if (!headers.keys.any { it.equals("Referer", true) } && !referer.isNullOrBlank()) {
            headers["Referer"] = referer
        }
        return headers
    }

    private fun probeDirectDuration(
        url: String,
        referer: String?,
        suppliedHeaders: Map<String, String>
    ): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            val headers = HashMap(buildProbeHeaders(referer, suppliedHeaders))
            retriever.setDataSource(url, headers)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaScraperDrawer", "Suppressed exception: ${e.message}", e) }
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun fetchManifestText(
        url: String,
        referer: String?,
        suppliedHeaders: Map<String, String>
    ): String? {
        val requestHeaders = buildProbeHeaders(referer, suppliedHeaders)
        val request = okhttp3.Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.apple.mpegurl, application/x-mpegURL, application/dash+xml, */*")
            .apply { requestHeaders.forEach { (name, value) -> header(name, value) } }
            .build()
        val client = OkHttpDownloader.client.newBuilder()
            .callTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                val source = body.source()
                val result = StringBuilder()
                while (!source.exhausted() && result.length < 512 * 1024) {
                    val line = source.readUtf8Line() ?: break
                    result.append(line).append('\n')
                }
                result.toString()
            }
        }.getOrNull()
    }

    internal fun parseHlsVodDuration(playlist: String): Long? {
        val isVod = playlist.contains("#EXT-X-ENDLIST", ignoreCase = true) ||
            playlist.contains("#EXT-X-PLAYLIST-TYPE:VOD", ignoreCase = true)
        if (!isVod) return null
        val seconds = HLS_DURATION_REGEX.findAll(playlist)
            .mapNotNull { it.groupValues.getOrNull(1)?.toDoubleOrNull() }
            .filter { it.isFinite() && it > 0.0 }
            .sum()
        return (seconds * 1000.0).toLong().takeIf { it > 0L }
    }

    private fun inheritMasterQuery(parentUrl: String, childUrl: String): String {
        return runCatching {
            val parentQuery = java.net.URI(parentUrl).rawQuery
            val childUri = java.net.URI(childUrl)
            if (childUri.rawQuery.isNullOrBlank() && !parentQuery.isNullOrBlank()) {
                val hashIndex = childUrl.indexOf('#')
                val withoutFragment = if (hashIndex >= 0) childUrl.substring(0, hashIndex) else childUrl
                val fragment = if (hashIndex >= 0) childUrl.substring(hashIndex) else ""
                "$withoutFragment?$parentQuery$fragment"
            } else childUrl
        }.getOrDefault(childUrl)
    }

    private fun probeHlsDuration(
        manifestUrl: String,
        referer: String?,
        suppliedHeaders: Map<String, String>
    ): Long? {
        val master = fetchManifestText(manifestUrl, referer, suppliedHeaders) ?: return null
        parseHlsLiveStatus(master).takeIf { it != LiveStatus.UNKNOWN }?.let {
            liveStatusCache[manifestUrl] = it
        }
        parseHlsMediaKind(master)?.let { mediaKindCache[manifestUrl] = it }
        parseHlsVodDuration(master)?.let { return it }

        val lines = master.lines()
        val variants = mutableListOf<Pair<Int, String>>()
        for (index in lines.indices) {
            if (!lines[index].startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) continue
            val rawUri = lines.drop(index + 1).firstOrNull { it.isNotBlank() && !it.trimStart().startsWith("#") }
                ?: continue
            val resolved = MediaClassifier.resolveUrl(rawUri.trim(), manifestUrl) ?: continue
            val inherited = inheritMasterQuery(manifestUrl, resolved)
            val width = Regex("""(?i)RESOLUTION=([0-9]+)x[0-9]+""")
                .find(lines[index])?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            variants.add(width to inherited)
        }
        val selected = variants.sortedByDescending { it.first }.take(2)
        for ((_, variantUrl) in selected) {
            val childPlaylist = fetchManifestText(variantUrl, referer, suppliedHeaders) ?: continue
            parseHlsLiveStatus(childPlaylist).takeIf { it != LiveStatus.UNKNOWN }?.let {
                liveStatusCache[manifestUrl] = it
            }
            parseHlsMediaKind(childPlaylist)?.let { mediaKindCache[manifestUrl] = it }
            parseHlsVodDuration(childPlaylist)?.let { return it }
        }
        return null
    }

    private fun probeDashDuration(
        manifestUrl: String,
        referer: String?,
        suppliedHeaders: Map<String, String>
    ): Long? {
        val manifest = fetchManifestText(manifestUrl, referer, suppliedHeaders) ?: return null
        parseDashLiveStatus(manifest).takeIf { it != LiveStatus.UNKNOWN }?.let {
            liveStatusCache[manifestUrl] = it
        }
        parseDashMediaKind(manifest)?.let { mediaKindCache[manifestUrl] = it }
        val value = DASH_DURATION_REGEX.find(manifest)?.groupValues?.getOrNull(1) ?: return null
        return MediaCaptureEngine.parseDurationToMillis(value)
    }

    fun getCached(url: String): Long? {
        val cleanUrl = normalizeUrl(url)
        return durationCache[cleanUrl]?.takeIf { it > 0L }
    }

    fun hasAttempted(url: String): Boolean {
        val cleanUrl = normalizeUrl(url)
        return durationCache.containsKey(cleanUrl)
    }
}

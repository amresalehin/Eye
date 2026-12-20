package com.amresalehin.emregallery.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Gif
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoAwesomeOff
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.data.AiFilter
import com.amresalehin.emregallery.data.GpsFilter
import com.amresalehin.emregallery.data.MediaColorPaletteStore
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.MediaTypeFilter
import com.amresalehin.emregallery.data.NamedColorFilter
import com.amresalehin.emregallery.data.OcrTextFilter
import com.amresalehin.emregallery.data.PhotoMapLocationCache
import com.amresalehin.emregallery.data.SearchFilterState
import com.amresalehin.emregallery.ocr.TesseractOcr
import com.amresalehin.emregallery.pkm.KnowledgeUri
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeHit
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random

/**
 * Sections shown on the Discover (Albums) screen, supporting user reordering and show/hide.
 */
enum class DiscoverSectionId(val label: String) {
    SHORTCUTS("Quick Access"),
    MEMORIES_SERENDIPITY("Rediscover"),
    MEDIA_TYPES("Media Types & Utilities"),
    PEOPLE("People"),
    VAULT_NOTES("Vault & Recent Notes"),
    COLORS("Browse by Color"),
    ALBUMS("Albums"),
    FOLDERS("Device Folders"),
    LIBRARY_HEALTH("Library Health"),
    MAP("Map & Places");

    companion object {
        val defaultOrder: List<DiscoverSectionId> = entries.toList()
    }
}

data class DiscoverLayoutConfig(
    val order: List<DiscoverSectionId> = DiscoverSectionId.defaultOrder,
    val hidden: Set<DiscoverSectionId> = emptySet()
) {
    val visibleSections: List<DiscoverSectionId>
        get() = order.filter { it !in hidden }
}

object DiscoverLayoutPrefs {
    private const val PREFS_NAME = "discover_layout_prefs"
    private const val KEY_ORDER = "section_order"
    private const val KEY_HIDDEN = "section_hidden"

    fun load(context: Context): DiscoverLayoutConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawOrder = prefs.getString(KEY_ORDER, null)
        val parsedOrder = rawOrder
            ?.split(',')
            ?.mapNotNull { name -> DiscoverSectionId.entries.firstOrNull { it.name == name.trim() } }
            ?.distinct()
            .orEmpty()
        val completeOrder = parsedOrder + DiscoverSectionId.defaultOrder.filter { it !in parsedOrder }
        val hiddenNames = prefs.getStringSet(KEY_HIDDEN, emptySet()).orEmpty()
        val hiddenSet = hiddenNames
            .mapNotNull { name -> DiscoverSectionId.entries.firstOrNull { it.name == name } }
            .toSet()
        return DiscoverLayoutConfig(order = completeOrder, hidden = hiddenSet)
    }

    fun save(context: Context, config: DiscoverLayoutConfig) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_ORDER, config.order.joinToString(",") { it.name })
            .putStringSet(KEY_HIDDEN, config.hidden.map { it.name }.toSet())
            .apply()
    }

    fun reset(context: Context): DiscoverLayoutConfig {
        val def = DiscoverLayoutConfig()
        save(context, def)
        return def
    }
}

data class DiscoverLibraryStats(
    val documentsCount: Int = 0,
    val screenshotsCount: Int = 0,
    val videosCount: Int = 0,
    val gifsCount: Int = 0,
    val rawCount: Int = 0,
    val aiAnalyzedCount: Int = 0,
    val notAiAnalyzedCount: Int = 0,
    val noLocationCount: Int = 0
)

data class DiscoverThrowbackItem(
    val media: MediaItem,
    val badge: String,
    val isOnThisDay: Boolean
)

private val RAW_EXTENSIONS = setOf("dng", "raw", "cr2", "cr3", "nef", "arw", "orf", "rw2", "raf")

internal fun computeDiscoverLibraryStats(
    context: Context,
    visibleMedia: List<MediaItem>
): DiscoverLibraryStats {
    if (visibleMedia.isEmpty()) return DiscoverLibraryStats()
    val appCtx = context.applicationContext
    val visibleUris = visibleMedia.mapTo(HashSet(visibleMedia.size)) { it.uri }

    var screenshots = 0
    var videos = 0
    var gifs = 0
    var raw = 0
    for (item in visibleMedia) {
        if (item.isVideo) videos++
        if (item.mimeType.equals("image/gif", ignoreCase = true) ||
            item.name.endsWith(".gif", ignoreCase = true)
        ) {
            gifs++
        }
        val lowerPath = "${item.relativePath}/${item.name}".lowercase(Locale.ROOT)
        if ("screenshot" in lowerPath) screenshots++
        val ext = item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in RAW_EXTENSIONS) raw++
    }

    val docsCount = runCatching {
        TesseractOcr.countCachedResults(appCtx, visibleUris)
    }.getOrDefault(0)

    val aiCompleted = runCatching {
        AiMetadataStore.getInstance(appCtx).getCompletedUris()
    }.getOrDefault(emptySet())
    val aiAnalyzedCount = visibleUris.count { it in aiCompleted }
    val notAiAnalyzedCount = (visibleMedia.size - aiAnalyzedCount).coerceAtLeast(0)

    val locatedUris = runCatching {
        PhotoMapLocationCache.getInstance(appCtx)
            .loadAll()
            .filterValues { it.point != null }
            .keys
    }.getOrDefault(emptySet())
    val noLocationCount = visibleUris.count { it !in locatedUris }

    return DiscoverLibraryStats(
        documentsCount = docsCount,
        screenshotsCount = screenshots,
        videosCount = videos,
        gifsCount = gifs,
        rawCount = raw,
        aiAnalyzedCount = aiAnalyzedCount,
        notAiAnalyzedCount = notAiAnalyzedCount,
        noLocationCount = noLocationCount
    )
}

internal fun computeRediscoverItems(
    visibleMedia: List<MediaItem>,
    shuffleSeed: Int,
    nowMillis: Long = System.currentTimeMillis(),
    limit: Int = 10
): List<DiscoverThrowbackItem> {
    if (visibleMedia.isEmpty()) return emptyList()
    val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
    val currentYear = nowCal.get(Calendar.YEAR)
    val currentDayOfYear = nowCal.get(Calendar.DAY_OF_YEAR)
    val thirtyDaysAgo = nowMillis - 30L * 24L * 60L * 60L * 1000L
    val monthYearFormat = SimpleDateFormat("MMM yyyy", Locale.getDefault())

    val onThisDay = ArrayList<DiscoverThrowbackItem>()
    val olderPool = ArrayList<MediaItem>()

    val cal = Calendar.getInstance()
    for (item in visibleMedia) {
        val ts = item.dateTakenMillis.takeIf { it > 0L } ?: (item.dateAddedSeconds * 1000L)
        if (ts <= 0L) continue
        cal.timeInMillis = ts
        val year = cal.get(Calendar.YEAR)
        val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
        val yearsAgo = currentYear - year
        if (yearsAgo >= 1 && abs(dayOfYear - currentDayOfYear) <= 4) {
            val badge = if (yearsAgo == 1) "1 yr ago" else "$yearsAgo yrs ago"
            onThisDay.add(DiscoverThrowbackItem(media = item, badge = badge, isOnThisDay = true))
        } else if (ts < thirtyDaysAgo) {
            olderPool.add(item)
        }
    }

    val result = ArrayList<DiscoverThrowbackItem>(limit)
    val seenUris = HashSet<String>()

    // Prioritize "On This Day" items first (shuffled deterministically by seed).
    val rng = Random(shuffleSeed.toLong() * 31L + currentDayOfYear)
    onThisDay.shuffled(rng).take(limit / 2 + 2).forEach { tb ->
        if (seenUris.add(tb.media.uri)) {
            result.add(tb)
        }
    }

    // Fill remaining slots with Serendipity picks from older media (or full pool if library is brand new).
    val pool = if (olderPool.isNotEmpty()) olderPool else visibleMedia
    if (result.size < limit) {
        pool.shuffled(rng).forEach { item ->
            if (result.size >= limit) return@forEach
            if (seenUris.add(item.uri)) {
                val ts = item.dateTakenMillis.takeIf { it > 0L } ?: (item.dateAddedSeconds * 1000L)
                val badge = if (ts > 0L) monthYearFormat.format(Date(ts)) else "Memory"
                result.add(DiscoverThrowbackItem(media = item, badge = badge, isOnThisDay = false))
            }
        }
    }

    return result
}

@Composable
internal fun DiscoverRediscoverSection(
    items: List<DiscoverThrowbackItem>,
    onShuffle: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit
) {
    if (items.isEmpty()) return
    val hasOnThisDay = items.any { it.isOnThisDay }
    val allMediaList = remember(items) { items.map { it.media } }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = if (hasOnThisDay) "On This Day & Serendipity" else "Serendipity",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (hasOnThisDay) "Throwbacks & random memories" else "Rediscover forgotten moments",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onShuffle)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Shuffle memories",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Shuffle",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(end = 4.dp)
        ) {
            items(items, key = { it.media.uri }) { entry ->
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .width(122.dp)
                        .height(152.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onOpenMedia(entry.media, allMediaList) }
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AsyncImage(
                            model = entry.media.uri,
                            contentDescription = entry.media.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            Color.Black.copy(alpha = 0.62f)
                                        )
                                    )
                                )
                        )
                        Surface(
                            shape = CircleShape,
                            color = if (entry.isOnThisDay) {
                                MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.90f)
                            } else {
                                Color.Black.copy(alpha = 0.56f)
                            },
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp)
                        ) {
                            Text(
                                text = entry.badge,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (entry.isOnThisDay) {
                                    MaterialTheme.colorScheme.inverseOnSurface
                                } else {
                                    Color.White
                                },
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class MediaTypeUtilityTile(
    val id: String,
    val label: String,
    val count: Int,
    val icon: ImageVector,
    val filter: SearchFilterState,
    val query: String = ""
)

@Composable
internal fun DiscoverMediaTypesSection(
    stats: DiscoverLibraryStats,
    onOpenSearchFilter: (SearchFilterState, String) -> Unit
) {
    val tiles = remember(stats) {
        listOf(
            MediaTypeUtilityTile(
                id = "documents",
                label = "Documents",
                count = stats.documentsCount,
                icon = Icons.Default.TextFields,
                filter = SearchFilterState(ocrTextFilter = OcrTextFilter.HAS_TEXT)
            ),
            MediaTypeUtilityTile(
                id = "screenshots",
                label = "Screenshots",
                count = stats.screenshotsCount,
                icon = Icons.Default.Image,
                filter = SearchFilterState(),
                query = "screenshot"
            ),
            MediaTypeUtilityTile(
                id = "videos",
                label = "Videos",
                count = stats.videosCount,
                icon = Icons.Default.Videocam,
                filter = SearchFilterState(mediaType = MediaTypeFilter.VIDEOS)
            ),
            MediaTypeUtilityTile(
                id = "gifs",
                label = "GIFs",
                count = stats.gifsCount,
                icon = Icons.Default.Gif,
                filter = SearchFilterState(mediaType = MediaTypeFilter.GIFS)
            ),
            MediaTypeUtilityTile(
                id = "raw",
                label = "RAW / DNG",
                count = stats.rawCount,
                icon = Icons.Default.CameraAlt,
                filter = SearchFilterState(),
                query = ".dng"
            ),
            MediaTypeUtilityTile(
                id = "ai_analyzed",
                label = "AI Analyzed",
                count = stats.aiAnalyzedCount,
                icon = Icons.Outlined.AutoAwesome,
                filter = SearchFilterState(aiFilter = AiFilter.AI_ANALYZED)
            ),
            MediaTypeUtilityTile(
                id = "not_analyzed",
                label = "Not Analyzed",
                count = stats.notAiAnalyzedCount,
                icon = Icons.Outlined.AutoAwesomeOff,
                filter = SearchFilterState(aiFilter = AiFilter.NOT_ANALYZED)
            ),
            MediaTypeUtilityTile(
                id = "no_location",
                label = "No Location",
                count = stats.noLocationCount,
                icon = Icons.Default.LocationOff,
                filter = SearchFilterState(gpsFilter = GpsFilter.NO_GPS)
            )
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Media Types & Utilities",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 4.dp)
        ) {
            items(tiles, key = { it.id }) { tile ->
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onOpenSearchFilter(tile.filter, tile.query) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = tile.icon,
                            contentDescription = tile.label,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = tile.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (tile.count > 0) {
                            Text(
                                text = "${tile.count}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DiscoverColorsSection(
    onSelectColor: (NamedColorFilter) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Browse by Color",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 4.dp)
        ) {
            items(MediaColorPaletteStore.NAMED_COLORS, key = { it.key }) { colorFilter ->
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onSelectColor(colorFilter) }
                ) {
                    Row(
                        modifier = Modifier.padding(start = 8.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(Color(colorFilter.sampleArgb))
                        )
                        Text(
                            text = colorFilter.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DiscoverVaultNotesSection(
    recentNotes: List<UnifiedKnowledgeHit>,
    onOpenNoteHit: (UnifiedKnowledgeHit) -> Unit,
    onCreateDailyNote: () -> Unit,
    onOpenAskEmre: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Vault & Notes",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onCreateDailyNote)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = "Daily Note",
                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Daily Note",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.inverseOnSurface
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onOpenAskEmre)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = "Ask Emre",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Ask",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        if (recentNotes.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = onOpenAskEmre)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Notes,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Start a Daily Note or open Ask Emre to search across your documents.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(end = 4.dp)
            ) {
                items(recentNotes, key = { it.uri }) { hit ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .width(196.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onOpenNoteHit(hit) }
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Description,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = hit.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (hit.snippet.isNotBlank()) {
                                Text(
                                    text = hit.snippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            val metaLine = remember(hit.uri, hit.tags) {
                                if (hit.tags.isNotEmpty()) {
                                    hit.tags.take(3).joinToString("  ") { "#$it" }
                                } else {
                                    KnowledgeUri.extractLocalPath(hit.uri)
                                        ?.let { File(it).parentFile?.name }
                                        .orEmpty()
                                }
                            }
                            if (metaLine.isNotBlank()) {
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DiscoverLibraryHealthSection(
    stats: DiscoverLibraryStats,
    onOpenUnanalyzed: () -> Unit,
    onOpenNoLocation: () -> Unit,
    onOpenIndexingStatus: () -> Unit,
    onOpenFiles: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Library Health",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DiscoverHealthTile(
                title = "Not Analyzed",
                subtitle = "${stats.notAiAnalyzedCount} items",
                icon = Icons.Outlined.AutoAwesomeOff,
                onClick = onOpenUnanalyzed,
                modifier = Modifier.weight(1f)
            )
            DiscoverHealthTile(
                title = "No Location",
                subtitle = "${stats.noLocationCount} items",
                icon = Icons.Default.LocationOff,
                onClick = onOpenNoLocation,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DiscoverHealthTile(
                title = "Indexing Hub",
                subtitle = "OCR, AI & Knowledge",
                icon = Icons.Outlined.Tune,
                onClick = onOpenIndexingStatus,
                modifier = Modifier.weight(1f)
            )
            DiscoverHealthTile(
                title = "Storage & Tools",
                subtitle = "Duplicates & Disk Tree",
                icon = Icons.Default.Storage,
                onClick = onOpenFiles,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun DiscoverHealthTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun CustomizeDiscoverFooterButton(
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onClick)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = "Customize Discover",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Customize Discover",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
internal fun CustomizeDiscoverDialog(
    config: DiscoverLayoutConfig,
    onUpdate: (DiscoverLayoutConfig) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Customize Discover",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Choose which sections appear on Discover and reorder them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                config.order.forEachIndexed { index, section ->
                    val isVisible = section !in config.hidden
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                val nextHidden = if (isVisible) {
                                    config.hidden + section
                                } else {
                                    config.hidden - section
                                }
                                onUpdate(config.copy(hidden = nextHidden))
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = isVisible,
                            onCheckedChange = { checked ->
                                val nextHidden = if (checked) {
                                    config.hidden - section
                                } else {
                                    config.hidden + section
                                }
                                onUpdate(config.copy(hidden = nextHidden))
                            }
                        )
                        Text(
                            text = section.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                if (index > 0) {
                                    val mutable = config.order.toMutableList()
                                    val moved = mutable.removeAt(index)
                                    mutable.add(index - 1, moved)
                                    onUpdate(config.copy(order = mutable))
                                }
                            },
                            enabled = index > 0,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.KeyboardArrowUp,
                                contentDescription = "Move up",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                if (index < config.order.lastIndex) {
                                    val mutable = config.order.toMutableList()
                                    val moved = mutable.removeAt(index)
                                    mutable.add(index + 1, moved)
                                    onUpdate(config.copy(order = mutable))
                                }
                            },
                            enabled = index < config.order.lastIndex,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.KeyboardArrowDown,
                                contentDescription = "Move down",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onReset) {
                Text("Reset")
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

package com.amresalehin.emregallery.search

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.outlined.Add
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
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.core.catalog.MediaColorPaletteStore
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.catalog.NamedColorFilter
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeHit
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior

data class SearchRediscoverItem(
    val media: MediaItem,
    val badge: String,
    val isOnThisDay: Boolean
)

internal fun computeRediscoverItems(
    visibleMedia: List<MediaItem>,
    shuffleSeed: Int,
    nowMillis: Long = System.currentTimeMillis(),
    limit: Int = 10
): List<SearchRediscoverItem> {
    if (visibleMedia.isEmpty()) return emptyList()
    val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
    val currentYear = nowCal.get(Calendar.YEAR)
    val currentDayOfYear = nowCal.get(Calendar.DAY_OF_YEAR)
    val thirtyDaysAgo = nowMillis - 30L * 24L * 60L * 60L * 1000L
    val monthYearFormat = SimpleDateFormat("MMM yyyy", Locale.getDefault())

    val onThisDay = ArrayList<SearchRediscoverItem>()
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
            onThisDay.add(SearchRediscoverItem(media = item, badge = badge, isOnThisDay = true))
        } else if (ts < thirtyDaysAgo) {
            olderPool.add(item)
        }
    }

    val result = ArrayList<SearchRediscoverItem>(limit)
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
                result.add(SearchRediscoverItem(media = item, badge = badge, isOnThisDay = false))
            }
        }
    }

    return result
}

@Composable
internal fun SearchRediscoverSection(
    items: List<SearchRediscoverItem>,
    onShuffle: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    isDark: Boolean = false
) {
    if (items.isEmpty()) return
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val cardSurface = searchCardSurfaceColor(isDark)
    val dividerCol = searchDividerColor(isDark)
    val hasOnThisDay = items.any { it.isOnThisDay }
    val allMediaList = remember(items) { items.map { it.media } }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (hasOnThisDay) "On This Day" else "Rediscover",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                ),
                color = textColor
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onShuffle)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "Shuffle",
                    tint = secondaryText,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Shuffle",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = secondaryText
                )
            }
        }

        LazyRow(
            flingBehavior = rememberGalleryFlingBehavior(),
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(items, key = { it.media.uri }) { entry ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = cardSurface,
                    border = BorderStroke(1.dp, dividerCol),
                    modifier = Modifier
                        .width(108.dp)
                        .height(132.dp)
                        .clip(RoundedCornerShape(14.dp))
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
                                            Color.Black.copy(alpha = 0.58f)
                                        )
                                    )
                                )
                        )
                        Text(
                            text = entry.badge,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchColorsSection(
    onSelectColor: (NamedColorFilter) -> Unit,
    isDark: Boolean = false
) {
    val textColor = searchPrimaryTextColor(isDark)
    val cardSurface = searchCardSurfaceColor(isDark)
    val dividerCol = searchDividerColor(isDark)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Colors",
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            ),
            color = textColor,
            modifier = Modifier.padding(horizontal = 14.dp)
        )
        LazyRow(
            flingBehavior = rememberGalleryFlingBehavior(),
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(MediaColorPaletteStore.NAMED_COLORS, key = { it.key }) { colorFilter ->
                Surface(
                    shape = CircleShape,
                    color = cardSurface,
                    border = BorderStroke(1.dp, dividerCol),
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(onClickLabel = "Filter by ${colorFilter.label}") {
                            onSelectColor(colorFilter)
                        }
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(Color(colorFilter.sampleArgb))
                        )
                    }
                }
            }
        }
    }
}

/**
 * Sections shown on the Search screen before typing (State A pre-typing suggestions),
 * supporting user reordering and show/hide.
 */
enum class SearchSuggestionSectionId(val label: String) {
    RECENT_SEARCHES("Recent Searches"),
    MEMORIES_SERENDIPITY("Rediscover"),
    CATEGORIES("Categories"),
    COLORS("Colors"),
    PEOPLE("People"),
    PLACES("Places"),
    ALBUMS("Albums"),
    FOLDERS("Folders"),
    TAGS("Tags");

    companion object {
        val defaultOrder: List<SearchSuggestionSectionId> = entries.toList()
    }
}

data class SearchSuggestionLayoutConfig(
    val order: List<SearchSuggestionSectionId> = SearchSuggestionSectionId.defaultOrder,
    val hidden: Set<SearchSuggestionSectionId> = emptySet()
) {
    val visibleSections: List<SearchSuggestionSectionId>
        get() = order.filter { it !in hidden }
}

object SearchSuggestionLayoutPrefs {
    private const val PREFS_NAME = "search_suggestion_layout_prefs"
    private const val KEY_ORDER = "section_order"
    private const val KEY_HIDDEN = "section_hidden"

    fun load(context: Context): SearchSuggestionLayoutConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawOrder = prefs.getString(KEY_ORDER, null)
        val parsedOrder = rawOrder
            ?.split(',')
            ?.mapNotNull { name -> SearchSuggestionSectionId.entries.firstOrNull { it.name == name.trim() } }
            ?.distinct()
            .orEmpty()
        // Migrate a previously saved untouched default order to the new default while
        // preserving any deliberate user-defined section ordering.
        val previousDefaultOrder = listOf(
            SearchSuggestionSectionId.RECENT_SEARCHES,
            SearchSuggestionSectionId.MEMORIES_SERENDIPITY,
            SearchSuggestionSectionId.CATEGORIES,
            SearchSuggestionSectionId.COLORS,
            SearchSuggestionSectionId.PEOPLE,
            SearchSuggestionSectionId.PLACES,
            SearchSuggestionSectionId.ALBUMS,
            SearchSuggestionSectionId.FOLDERS,
            SearchSuggestionSectionId.TAGS
        )
        val effectiveOrder = if (parsedOrder == previousDefaultOrder) {
            SearchSuggestionSectionId.defaultOrder
        } else {
            parsedOrder
        }
        val completeOrder = effectiveOrder + SearchSuggestionSectionId.defaultOrder.filter { it !in effectiveOrder }
        val hiddenNames = prefs.getStringSet(KEY_HIDDEN, emptySet()).orEmpty()
        val hiddenSet = hiddenNames
            .mapNotNull { name -> SearchSuggestionSectionId.entries.firstOrNull { it.name == name } }
            .toSet()
        return SearchSuggestionLayoutConfig(order = completeOrder, hidden = hiddenSet)
    }

    fun save(context: Context, config: SearchSuggestionLayoutConfig) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_ORDER, config.order.joinToString(",") { it.name })
            .putStringSet(KEY_HIDDEN, config.hidden.map { it.name }.toSet())
            .apply()
    }

    fun reset(context: Context): SearchSuggestionLayoutConfig {
        val def = SearchSuggestionLayoutConfig()
        save(context, def)
        return def
    }
}

@Composable
internal fun CustomizeSearchSuggestionsFooterButton(
    onClick: () -> Unit,
    isDark: Boolean = false
) {
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val cardSurface = searchCardSurfaceColor(isDark)
    val dividerCol = searchDividerColor(isDark)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = cardSurface,
            border = BorderStroke(1.dp, dividerCol),
            modifier = Modifier
                .height(34.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = null,
                    tint = secondaryText,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Customize Suggestions",
                    style = MaterialTheme.typography.labelMedium,
                    color = textColor
                )
            }
        }
    }
}

@Composable
internal fun CustomizeSearchSuggestionsDialog(
    config: SearchSuggestionLayoutConfig,
    onUpdate: (SearchSuggestionLayoutConfig) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = "Customize Suggestions",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                config.order.forEachIndexed { idx, section ->
                    val isVisible = section !in config.hidden
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                val nextHidden = if (isVisible) config.hidden + section else config.hidden - section
                                onUpdate(config.copy(hidden = nextHidden))
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = isVisible,
                            onCheckedChange = { checked ->
                                val nextHidden = if (checked) config.hidden - section else config.hidden + section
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
                                if (idx > 0) {
                                    val mutable = config.order.toMutableList()
                                    val moved = mutable.removeAt(idx)
                                    mutable.add(idx - 1, moved)
                                    onUpdate(config.copy(order = mutable))
                                }
                            },
                            enabled = idx > 0,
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
                                if (idx < config.order.lastIndex) {
                                    val mutable = config.order.toMutableList()
                                    val moved = mutable.removeAt(idx)
                                    mutable.add(idx + 1, moved)
                                    onUpdate(config.copy(order = mutable))
                                }
                            },
                            enabled = idx < config.order.lastIndex,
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
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onReset) {
                Text("Reset")
            }
        }
    )
}

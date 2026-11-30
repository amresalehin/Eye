package com.amresalehin.emregallery.ui

import androidx.compose.runtime.Immutable
import com.amresalehin.emregallery.data.MediaItem
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Immutable
data class DayGroup(
    val dayKey: Long,
    val dayLabel: String,
    val items: List<MediaItem>
)

/** Applies the same grouping choices to both Home and Search result sets. */
fun groupMediaBy(media: List<MediaItem>, groupBy: String): List<DayGroup> = when (groupBy) {
    "day" -> groupMediaByDay(media)
    "month" -> groupMediaByMonth(media)
    "year" -> groupMediaByYear(media)
    "folder" -> groupMediaByFolder(media)
    "initial" -> groupMediaByInitial(media)
    "none" -> if (media.isEmpty()) emptyList() else {
        listOf(DayGroup(dayKey = 0L, dayLabel = "", items = media))
    }
    else -> groupMediaByDay(media)
}

/**
 * Shared row preparation for Home and Search.
 *
 * Both screens render the same prepared row structure; only the source groups differ.
 * Call from a background dispatcher when preparing a large media collection.
 */
fun buildGroupedRows(
    groups: List<DayGroup>,
    columns: Int
): List<Pair<DayGroup, List<List<MediaItem>>>> {
    val columnCount = columns.coerceIn(1, 6)
    return groups.map { group ->
        group to group.items.chunked(columnCount)
    }
}


/** A precomputed fast-scroll anchor in the LazyColumn's absolute item index space. */
@Immutable
internal data class FastScrollSection(
    val itemIndex: Int,
    val label: String,
    val groupKey: Long? = null
)

/** Exact capture-date anchor for the currently visible media row. */
@Immutable
internal data class FastScrollDateMarker(
    val itemIndex: Int,
    val timestampMillis: Long
)

/** A year marker positioned at the first section belonging to that year. */
@Immutable
internal data class FastScrollYearMarker(
    val itemIndex: Int,
    val label: String
)

/** A visible month boundary, anchored to the exact LazyColumn header item. */
@Immutable
internal data class FastScrollMonthMarker(
    val itemIndex: Int,
    val label: String,
    val year: Int,
    val month: Int
)

/**
 * Builds one marker at each real calendar-year boundary in the timeline.
 * Synthetic keys from folder/initial groupings are intentionally ignored.
 */
internal fun buildFastScrollYearMarkers(
    sections: List<FastScrollSection>
): List<FastScrollYearMarker> {
    val markers = ArrayList<FastScrollYearMarker>()
    val calendar = Calendar.getInstance()
    var previousYear: Int? = null

    sections.forEach { section ->
        val timestamp = section.groupKey ?: return@forEach
        if (timestamp == 0L) return@forEach

        calendar.timeInMillis = timestamp
        val year = calendar.get(Calendar.YEAR)
        if (year != previousYear) {
            markers += FastScrollYearMarker(
                itemIndex = section.itemIndex,
                label = year.toString()
            )
            previousYear = year
        }
    }
    return markers
}

/**
 * Creates one marker per calendar month in timeline order. The year is appended only
 * when the timeline crosses into a different year, so year transitions stay attached
 * to their month boundary instead of becoming a separate, duplicate year chip.
 */
internal fun buildFastScrollMonthMarkers(
    sections: List<FastScrollSection>
): List<FastScrollMonthMarker> {
    val markers = ArrayList<FastScrollMonthMarker>()
    val calendar = Calendar.getInstance()
    val monthFormat = SimpleDateFormat("MMM", Locale.getDefault())
    val monthYearFormat = SimpleDateFormat("MMM yyyy", Locale.getDefault())
    var previousYear: Int? = null
    var previousMonth: Int? = null

    sections.forEach { section ->
        val timestamp = section.groupKey ?: return@forEach
        if (timestamp == 0L) return@forEach

        calendar.timeInMillis = timestamp
        val year = calendar.get(Calendar.YEAR)
        val month = calendar.get(Calendar.MONTH)
        if (year != previousYear || month != previousMonth) {
            markers += FastScrollMonthMarker(
                itemIndex = section.itemIndex,
                label = if (previousYear != null && year != previousYear) {
                    monthYearFormat.format(Date(timestamp))
                } else {
                    monthFormat.format(Date(timestamp))
                },
                year = year,
                month = month
            )
            previousYear = year
            previousMonth = month
        }
    }
    return markers
}

/** The active month is already shown in the floating pill attached to the scrollbar grip. */
internal fun isActiveMonthMarker(
    marker: FastScrollMonthMarker,
    activeSection: FastScrollSection?
): Boolean {
    val timestamp = activeSection?.groupKey ?: return false
    if (timestamp == 0L) return false

    val calendar = Calendar.getInstance()
    calendar.timeInMillis = timestamp
    return marker.year == calendar.get(Calendar.YEAR) &&
        marker.month == calendar.get(Calendar.MONTH)
}

/**
 * The floating active month pill already communicates its calendar year. Suppress
 * the matching right-edge year chip so the same year is never shown twice.
 */
internal fun isActiveYearMarker(
    marker: FastScrollYearMarker,
    activeSection: FastScrollSection?
): Boolean {
    val timestamp = activeSection?.groupKey ?: return false
    if (timestamp == 0L) return false

    val activeYear = Calendar.getInstance().apply {
        timeInMillis = timestamp
    }.get(Calendar.YEAR).toString()
    return marker.label == activeYear
}

/**
 * Builds fast-scroll anchors from the exact LazyColumn structure used by Home and Search.
 * Day grouping intentionally exposes one anchor per month (not one per day); other
 * grouping modes use their real section labels. Item counts differ between grid and list
 * presentations, and callers can account for fixed content before the grouped media.
 */
internal fun buildFastScrollSections(
    groupedRows: List<Pair<DayGroup, List<List<MediaItem>>>>,
    groupBy: String,
    listMode: Boolean = false,
    leadingItemCount: Int = 0
): List<FastScrollSection> {
    val monthFormat = SimpleDateFormat("MMM yyyy", Locale.getDefault())
    val sections = ArrayList<FastScrollSection>()
    var itemIndex = leadingItemCount.coerceAtLeast(0)
    var previousLabel: String? = null

    groupedRows.forEach { (group, rows) ->
        if (group.dayLabel.isNotBlank()) {
            val label = when (groupBy) {
                "day", "month" -> monthFormat.format(Date(group.dayKey))
                "none" -> ""
                else -> group.dayLabel
            }
            if (label.isNotBlank() && label != previousLabel) {
                sections += FastScrollSection(
                    itemIndex = itemIndex,
                    label = label,
                    groupKey = group.dayKey.takeIf { groupBy != "folder" && groupBy != "initial" && groupBy != "none" }
                )
            }
            if (label.isNotBlank()) previousLabel = label
            itemIndex += 1 // This group contributes its visible header.
        }
        itemIndex += if (listMode) group.items.size else rows.size
    }
    return sections
}

/**
 * Precomputes date anchors in the same LazyColumn item-index space used by Home.
 * Each group header and each rendered media row/item gets an anchor. This lets the
 * floating date pill follow the actual visible media without scanning the media list
 * during scrolling.
 */
internal fun buildFastScrollDateMarkers(
    groupedRows: List<Pair<DayGroup, List<List<MediaItem>>>>,
    listMode: Boolean = false,
    leadingItemCount: Int = 0
): List<FastScrollDateMarker> {
    val markers = ArrayList<FastScrollDateMarker>()
    var itemIndex = leadingItemCount.coerceAtLeast(0)

    fun addMarker(item: MediaItem) {
        val timestamp = item.dateTakenMillis.takeIf { it > 0L }
            ?: (item.dateAddedSeconds * 1_000L).takeIf { it > 0L }
        if (timestamp != null) {
            markers += FastScrollDateMarker(itemIndex = itemIndex, timestampMillis = timestamp)
        }
    }

    groupedRows.forEach { (group, rows) ->
        if (group.dayLabel.isNotBlank()) {
            group.items.firstOrNull()?.let(::addMarker)
            itemIndex += 1 // Group header.
        }

        if (listMode) {
            group.items.forEach { item ->
                addMarker(item)
                itemIndex += 1
            }
        } else {
            rows.forEach { row ->
                row.firstOrNull()?.let(::addMarker)
                itemIndex += 1
            }
        }
    }

    return markers
}

/** Binary-searches the precomputed date anchors; this stays O(log n) during scrolling. */
internal fun findActiveFastScrollDateMarker(
    markers: List<FastScrollDateMarker>,
    firstVisibleItemIndex: Int
): FastScrollDateMarker? {
    if (markers.isEmpty()) return null

    var low = 0
    var high = markers.lastIndex
    var activeIndex = 0
    while (low <= high) {
        val middle = (low + high) ushr 1
        if (markers[middle].itemIndex <= firstVisibleItemIndex) {
            activeIndex = middle
            low = middle + 1
        } else {
            high = middle - 1
        }
    }
    return markers[activeIndex]
}

fun groupMediaByDay(media: List<MediaItem>): List<DayGroup> {
    if (media.isEmpty()) return emptyList()

    val cal = Calendar.getInstance()
    val todayCal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val todayStart = todayCal.timeInMillis
    val yesterdayStart = todayStart - (24 * 60 * 60 * 1000L)
    val currentYear = todayCal.get(Calendar.YEAR)

    val dayFormatSameYear = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
    val dayFormatOtherYear = SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault())

    val groupedMap = LinkedHashMap<Long, MutableList<MediaItem>>()
    var lastDayStart = Long.MIN_VALUE

    for (item in media) {
        val timestamp = if (item.dateTakenMillis != 0L) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
        val validTimestamp = if (timestamp != 0L) timestamp else todayStart

        // Fast-path: Chronologically adjacent items falling on the exact same day reuse the dayStart
        // without invoking 4 sequential Calendar field mutations.
        val dayStart = if (lastDayStart != Long.MIN_VALUE && validTimestamp >= lastDayStart && validTimestamp < lastDayStart + 86_400_000L) {
            lastDayStart
        } else {
            cal.timeInMillis = validTimestamp
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            cal.timeInMillis
        }
        lastDayStart = dayStart
        groupedMap.getOrPut(dayStart) { mutableListOf() }.add(item)
    }

    return groupedMap.entries
        .sortedByDescending { it.key }
        .map { (dayStart, dayItems) ->
            val label = when (dayStart) {
                todayStart -> "Today"
                yesterdayStart -> "Yesterday"
                else -> {
                    cal.timeInMillis = dayStart
                    if (cal.get(Calendar.YEAR) == currentYear) {
                        dayFormatSameYear.format(Date(dayStart))
                    } else {
                        dayFormatOtherYear.format(Date(dayStart))
                    }
                }
            }
            DayGroup(dayKey = dayStart, dayLabel = label, items = dayItems)
        }
}

fun groupMediaByMonth(media: List<MediaItem>): List<DayGroup> {
    if (media.isEmpty()) return emptyList()

    val cal = Calendar.getInstance()
    val todayCal = Calendar.getInstance()
    val currentYear = todayCal.get(Calendar.YEAR)

    val monthFormatSameYear = SimpleDateFormat("MMMM", Locale.getDefault())
    val monthFormatOtherYear = SimpleDateFormat("MMMM yyyy", Locale.getDefault())

    val groupedMap = LinkedHashMap<Long, MutableList<MediaItem>>()
    var lastMonthStart = Long.MIN_VALUE
    var lastMonthNumber = -1

    for (item in media) {
        val timestamp = if (item.dateTakenMillis != 0L) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
        val validTimestamp = if (timestamp != 0L) timestamp else System.currentTimeMillis()

        val monthStart = if (lastMonthStart != Long.MIN_VALUE && validTimestamp >= lastMonthStart && validTimestamp < lastMonthStart + 27 * 86_400_000L) {
            cal.timeInMillis = validTimestamp
            if (cal.get(Calendar.MONTH) == lastMonthNumber) {
                lastMonthStart
            } else {
                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                lastMonthNumber = cal.get(Calendar.MONTH)
                cal.timeInMillis
            }
        } else {
            cal.timeInMillis = validTimestamp
            cal.set(Calendar.DAY_OF_MONTH, 1)
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            lastMonthNumber = cal.get(Calendar.MONTH)
            cal.timeInMillis
        }
        lastMonthStart = monthStart
        groupedMap.getOrPut(monthStart) { mutableListOf() }.add(item)
    }

    return groupedMap.entries
        .sortedByDescending { it.key }
        .map { (monthStart, monthItems) ->
            cal.timeInMillis = monthStart
            val label = if (cal.get(Calendar.YEAR) == currentYear) {
                monthFormatSameYear.format(Date(monthStart))
            } else {
                monthFormatOtherYear.format(Date(monthStart))
            }
            DayGroup(dayKey = monthStart, dayLabel = label, items = monthItems)
        }
}

fun groupMediaByYear(media: List<MediaItem>): List<DayGroup> {
    if (media.isEmpty()) return emptyList()
    val cal = Calendar.getInstance()
    val groupedMap = LinkedHashMap<Long, MutableList<MediaItem>>()
    var lastYearStart = Long.MIN_VALUE

    for (item in media) {
        val timestamp = if (item.dateTakenMillis != 0L) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
        val validTimestamp = if (timestamp != 0L) timestamp else System.currentTimeMillis()

        val yearStart = if (lastYearStart != Long.MIN_VALUE && validTimestamp >= lastYearStart && validTimestamp < lastYearStart + 365L * 86_400_000L) {
            lastYearStart
        } else {
            cal.timeInMillis = validTimestamp
            cal.set(Calendar.MONTH, 0)
            cal.set(Calendar.DAY_OF_MONTH, 1)
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            cal.timeInMillis
        }
        lastYearStart = yearStart
        groupedMap.getOrPut(yearStart) { mutableListOf() }.add(item)
    }
    val yearFormat = SimpleDateFormat("yyyy", Locale.getDefault())
    return groupedMap.entries
        .sortedByDescending { it.key }
        .map { (yearStart, yearItems) ->
            DayGroup(dayKey = yearStart, dayLabel = yearFormat.format(Date(yearStart)), items = yearItems)
        }
}

fun groupMediaByFolder(media: List<MediaItem>): List<DayGroup> {
    if (media.isEmpty()) return emptyList()
    var syntheticKey = 0L
    return media.groupBy {
        it.relativePath.substringBeforeLast('/', "Internal storage").ifBlank { "Internal storage" }
    }.map { (folder, folderItems) ->
        DayGroup(dayKey = syntheticKey++, dayLabel = folder, items = folderItems)
    }
}

fun groupMediaByInitial(media: List<MediaItem>): List<DayGroup> {
    if (media.isEmpty()) return emptyList()
    var syntheticKey = 0L
    return media.groupBy {
        val firstChar = it.name.trim().firstOrNull()?.uppercaseChar()
        if (firstChar != null && firstChar.isLetter()) firstChar.toString() else "#"
    }.toSortedMap().map { (initial, initialItems) ->
        DayGroup(dayKey = syntheticKey++, dayLabel = initial, items = initialItems)
    }
}

/**
 * Flattens the row sequence exactly as it is presented by the Home grid.
 *
 * Grouping by folder or initial can change the visible order from the global
 * sort order. The viewer must navigate this displayed sequence so swiping
 * never jumps over media that appears between items in the gallery.
 */
fun flattenHomeGridRows(
    groupedRows: List<Pair<DayGroup, List<List<MediaItem>>>>
): List<MediaItem> = groupedRows.flatMap { (_, rows) -> rows.flatMap { it } }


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
fun groupMediaBy(media: List<MediaItem>, groupBy: String, folderSortOrder: String = "name_asc"): List<DayGroup> = when (groupBy) {
    "day" -> groupMediaByDay(media)
    "month" -> groupMediaByMonth(media)
    "year" -> groupMediaByYear(media)
    "folder" -> groupMediaByFolder(media, folderSortOrder)
    "initial" -> groupMediaByInitial(media)
    "none" -> if (media.isEmpty()) emptyList() else {
        listOf(DayGroup(dayKey = 0L, dayLabel = "", items = media))
    }
    else -> groupMediaByDay(media)
}

/**
 * Returns the true display aspect ratio (width / height) of [item], accounting for
 * 90/270-degree video track rotation and bounding only extreme degenerate ratios.
 */
internal fun trueMediaAspectRatio(item: MediaItem): Float {
    if (item.width <= 0 || item.height <= 0) return 1f
    val rotated = item.orientationDegrees % 180 != 0
    val displayWidth = if (rotated) item.height else item.width
    val displayHeight = if (rotated) item.width else item.height
    return (displayWidth.toFloat() / displayHeight.toFloat()).coerceIn(0.25f, 4.0f)
}

/**
 * Packs [items] sequentially into justified mosaic rows whose summed true aspect ratios
 * closely match [columns], preserving exact media order so wide landscapes take fewer
 * slots per row and tall portraits sit side-by-side without cropping.
 */
internal fun packTrueMosaicRows(
    items: List<MediaItem>,
    columns: Int
): List<List<MediaItem>> {
    if (items.isEmpty()) return emptyList()
    val columnCount = columns.coerceIn(1, 6)
    if (columnCount == 1) return items.map { listOf(it) }

    val targetAspectSum = columnCount.toFloat()
    val minFillAspectSum = targetAspectSum * 0.72f
    val maxItemsPerRow = (columnCount * 2).coerceAtMost(8)
    val rows = ArrayList<List<MediaItem>>()
    var currentRow = ArrayList<MediaItem>()
    var currentAspectSum = 0f

    for (item in items) {
        val itemAspect = trueMediaAspectRatio(item)
        if (currentRow.isEmpty()) {
            currentRow.add(item)
            currentAspectSum = itemAspect
            if (currentAspectSum >= targetAspectSum) {
                rows.add(currentRow)
                currentRow = ArrayList()
                currentAspectSum = 0f
            }
            continue
        }

        val candidateSum = currentAspectSum + itemAspect
        val currentDeviation = kotlin.math.abs(targetAspectSum - currentAspectSum)
        val candidateDeviation = kotlin.math.abs(candidateSum - targetAspectSum)
        val shouldAdd = currentRow.size < maxItemsPerRow &&
            (currentAspectSum < minFillAspectSum || candidateDeviation <= currentDeviation)

        if (shouldAdd) {
            currentRow.add(item)
            currentAspectSum = candidateSum
            if (currentAspectSum >= targetAspectSum || currentRow.size >= maxItemsPerRow) {
                rows.add(currentRow)
                currentRow = ArrayList()
                currentAspectSum = 0f
            }
        } else {
            rows.add(currentRow)
            currentRow = ArrayList<MediaItem>().apply { add(item) }
            currentAspectSum = itemAspect
            if (currentAspectSum >= targetAspectSum) {
                rows.add(currentRow)
                currentRow = ArrayList()
                currentAspectSum = 0f
            }
        }
    }

    if (currentRow.isNotEmpty()) {
        rows.add(currentRow)
    }
    return rows
}

/**
 * Shared row preparation for Home and Search.
 *
 * Both screens render the same prepared row structure; only the source groups differ.
 * Call from a background dispatcher when preparing a large media collection.
 */
fun buildGroupedRows(
    groups: List<DayGroup>,
    columns: Int,
    isTrueMosaic: Boolean = false
): List<Pair<DayGroup, List<List<MediaItem>>>> {
    val columnCount = columns.coerceIn(1, 6)
    return groups.map { group ->
        val rows = if (isTrueMosaic) {
            packTrueMosaicRows(group.items, columnCount)
        } else {
            group.items.chunked(columnCount)
        }
        group to rows
    }
}


/** A precomputed fast-scroll anchor in the LazyColumn's absolute item index space. */
@Immutable
internal data class FastScrollSection(
    val itemIndex: Int,
    val label: String,
    val groupKey: Long? = null
)

/**
 * Builds fast-scroll anchors from the exact LazyList/LazyGrid item order.
 * Each titled group contributes one full-span header before its content items.
 */
internal fun buildGroupedFastScrollSections(
    groups: List<Pair<String?, Int>>,
    leadingItemCount: Int = 0
): List<FastScrollSection> {
    val sections = ArrayList<FastScrollSection>()
    var itemIndex = leadingItemCount.coerceAtLeast(0)
    groups.forEach { (label, contentItemCount) ->
        if (!label.isNullOrBlank()) {
            sections += FastScrollSection(itemIndex = itemIndex, label = label)
            itemIndex += 1
        }
        itemIndex += contentItemCount.coerceAtLeast(0)
    }
    return sections
}

/**
 * Builds one section-marker anchor for each visible section created by the selected
 * Group by mode. Day grouping stays daily; it is not collapsed into monthly markers.
 */
internal fun buildFastScrollSections(
    groupedRows: List<Pair<DayGroup, List<List<MediaItem>>>>,
    groupBy: String,
    listMode: Boolean = false,
    leadingItemCount: Int = 0,
    collapsedGroupLabels: Set<String> = emptySet()
): List<FastScrollSection> {
    val monthFormat = SimpleDateFormat("MMM yyyy", Locale.getDefault())
    val yearFormat = SimpleDateFormat("yyyy", Locale.getDefault())
    val sections = ArrayList<FastScrollSection>()
    var itemIndex = leadingItemCount.coerceAtLeast(0)

    groupedRows.forEach { (group, rows) ->
        if (group.dayLabel.isNotBlank()) {
            val label = when (groupBy) {
                "month" -> monthFormat.format(Date(group.dayKey))
                "year" -> yearFormat.format(Date(group.dayKey))
                else -> group.dayLabel
            }
            sections += FastScrollSection(
                itemIndex = itemIndex,
                label = label,
                groupKey = group.dayKey
            )
            itemIndex += 1 // The visible group header is a LazyColumn item.
        }

        // A collapsed group retains its own header/marker but contributes no media rows.
        if (group.dayLabel !in collapsedGroupLabels) {
            itemIndex += if (listMode) group.items.size else rows.size
        }
    }

    return sections
}

/** Returns the value represented by the user's active sort key for one visible media row. */
internal fun fastScrollSortLabel(item: MediaItem, sortOrder: String): String =
    fastScrollSortLabel(item, sortOrder, SimpleDateFormat("d MMM yyyy", Locale.getDefault()))

/**
 * Builds sort-preview anchors for a LazyVerticalGrid. Group dots use separate
 * group-header anchors; this list contains one sort-value anchor per media cell.
 */
internal fun buildGroupedGridSortPreviewSections(
    groups: List<Pair<String?, List<MediaItem>>>,
    sortOrder: String,
    leadingItemCount: Int = 0
): List<FastScrollSection> {
    val dateFormat = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
    val sections = ArrayList<FastScrollSection>()
    var itemIndex = leadingItemCount.coerceAtLeast(0)

    groups.forEach { (groupLabel, items) ->
        if (!groupLabel.isNullOrBlank()) itemIndex += 1 // Full-span group header.
        items.forEach { item ->
            sections += FastScrollSection(
                itemIndex = itemIndex++,
                label = fastScrollSortLabel(item, sortOrder, dateFormat)
            )
        }
    }
    return sections
}

private fun fastScrollSortLabel(
    item: MediaItem,
    sortOrder: String,
    dateFormat: SimpleDateFormat
): String = when {
    sortOrder.startsWith("name_") ->
        item.name.ifBlank { "Unnamed file" }

    sortOrder.startsWith("size_") ->
        formatFastScrollFileSize(item.sizeBytes)

    sortOrder.startsWith("date_added_") -> {
        val addedAt = item.dateAddedSeconds * 1_000L
        if (addedAt > 0L) dateFormat.format(Date(addedAt)) else "Unknown date added"
    }

    else -> {
        val takenAt = if (item.dateTakenMillis > 0L) {
            item.dateTakenMillis
        } else {
            item.dateAddedSeconds * 1_000L
        }
        if (takenAt > 0L) dateFormat.format(Date(takenAt)) else "Unknown date"
    }
}

/**
 * Builds the floating indicator's sort-value anchors from the exact LazyColumn structure.
 * In grid mode each visible mosaic row uses its first item; in list mode every media item
 * gets its own anchor. Group labels never replace the selected sort value in this pill.
 */
internal fun buildFastScrollSortPreviewSections(
    groupedRows: List<Pair<DayGroup, List<List<MediaItem>>>>,
    sortOrder: String = "date_desc",
    listMode: Boolean = false,
    leadingItemCount: Int = 0,
    collapsedGroupLabels: Set<String> = emptySet()
): List<FastScrollSection> {
    val dateFormat = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
    val sections = ArrayList<FastScrollSection>()
    var itemIndex = leadingItemCount.coerceAtLeast(0)

    groupedRows.forEach { (group, rows) ->
        if (group.dayLabel.isNotBlank()) itemIndex += 1 // Visible group header.

        if (group.dayLabel in collapsedGroupLabels) return@forEach

        if (listMode) {
            group.items.forEach { item ->
                sections += FastScrollSection(
                    itemIndex = itemIndex++,
                    label = fastScrollSortLabel(item, sortOrder, dateFormat),
                    groupKey = group.dayKey
                )
            }
        } else {
            rows.forEach { row ->
                val firstItem = row.firstOrNull()
                if (firstItem != null) {
                    sections += FastScrollSection(
                        itemIndex = itemIndex,
                        label = fastScrollSortLabel(firstItem, sortOrder, dateFormat),
                        groupKey = group.dayKey
                    )
                }
                itemIndex += 1 // Every rendered mosaic row is one LazyColumn item.
            }
        }
    }

    return sections
}

/** Compact, locale-aware file size label for the selected size sort mode. */
internal fun formatFastScrollFileSize(sizeBytes: Long): String {
    if (sizeBytes < 0L) return "Unknown size"
    if (sizeBytes < 1024L) return "$sizeBytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = sizeBytes.toDouble()
    var unitIndex = -1
    do {
        value /= 1024.0
        unitIndex++
    } while (value >= 1024.0 && unitIndex < units.lastIndex)
    return String.format(Locale.getDefault(), "%.1f %s", value, units[unitIndex])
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
        val timestamp = if (item.dateTakenMillis > 0) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
        val validTimestamp = if (timestamp > 0) timestamp else todayStart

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
        val timestamp = if (item.dateTakenMillis > 0) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
        val validTimestamp = if (timestamp > 0) timestamp else System.currentTimeMillis()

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
        val timestamp = if (item.dateTakenMillis > 0) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
        val validTimestamp = if (timestamp > 0) timestamp else System.currentTimeMillis()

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

fun groupMediaByFolder(media: List<MediaItem>, sortOrder: String = "name_asc"): List<DayGroup> {
    if (media.isEmpty()) return emptyList()

    // Full parent paths remain the identity, so identically named folders never merge.
    // Sorting groups does not change the incoming Sort Media order inside each group.
    val grouped = media.groupBy {
        it.relativePath.substringBeforeLast("/", "Internal storage")
            .trim().trim('/').ifBlank { "Internal storage" }
    }

    // Compute each folder's sort keys once. Calculating min/max timestamps inside the
    // comparator repeatedly rescanned every media item in the compared folders.
    data class FolderSortKey(
        val path: String,
        val label: String,
        val items: List<MediaItem>,
        val newestTimestamp: Long,
        val oldestTimestamp: Long
    )

    val entries = grouped.map { (path, items) ->
        var newestTimestamp = 0L
        var oldestTimestamp = Long.MAX_VALUE
        items.forEach { item ->
            val timestamp = if (item.dateTakenMillis > 0L) {
                item.dateTakenMillis
            } else {
                item.dateAddedSeconds * 1_000L
            }
            if (timestamp > 0L) {
                if (timestamp > newestTimestamp) newestTimestamp = timestamp
                if (timestamp < oldestTimestamp) oldestTimestamp = timestamp
            }
        }
        FolderSortKey(
            path = path,
            label = path.substringAfterLast('/').ifBlank { "Internal storage" },
            items = items,
            newestTimestamp = newestTimestamp,
            oldestTimestamp = oldestTimestamp
        )
    }.sortedWith { left, right ->
        val labelCompare = left.label.compareTo(right.label, ignoreCase = true)
        val primary = when (sortOrder) {
            "name_desc" -> -labelCompare
            "newest" -> right.newestTimestamp.compareTo(left.newestTimestamp)
            "oldest" -> left.oldestTimestamp.compareTo(right.oldestTimestamp)
            "most_items" -> right.items.size.compareTo(left.items.size)
            "fewest_items" -> left.items.size.compareTo(right.items.size)
            else -> labelCompare
        }
        if (primary != 0) primary else left.path.compareTo(right.path)
    }

    return entries.mapIndexed { index, entry ->
        DayGroup(dayKey = index.toLong(), dayLabel = entry.label, items = entry.items)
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


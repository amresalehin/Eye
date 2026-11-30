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

/**
 * Builds fast-scroll anchors from the exact LazyColumn structure used by Home and Search.
 * Day grouping intentionally exposes one anchor per month (not one per day); other
 * grouping modes use their real section labels. Item counts differ between grid and list
 * presentations, and callers can account for fixed content before the grouped media.
 */
/**
 * Builds fine-grained labels for the floating date pill without changing the coarser
 * monthly/section anchors used for scrollbar dots and magnetic drag snapping.
 */
internal fun buildFastScrollPreviewSections(
    groupedRows: List<Pair<DayGroup, List<List<MediaItem>>>>,
    groupBy: String,
    listMode: Boolean = false,
    leadingItemCount: Int = 0
): List<FastScrollSection> {
    val dateFormat = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
    val monthFormat = SimpleDateFormat("MMM yyyy", Locale.getDefault())
    val sections = ArrayList<FastScrollSection>()
    var itemIndex = leadingItemCount.coerceAtLeast(0)

    groupedRows.forEach { (group, rows) ->
        if (group.dayLabel.isNotBlank()) {
            val label = when (groupBy) {
                "day" -> dateFormat.format(Date(group.dayKey))
                "month" -> monthFormat.format(Date(group.dayKey))
                "none" -> ""
                else -> group.dayLabel
            }
            if (label.isNotBlank()) {
                sections += FastScrollSection(
                    itemIndex = itemIndex,
                    label = label,
                    groupKey = group.dayKey
                )
            }
            itemIndex += 1 // The visible group header.
        }
        itemIndex += if (listMode) group.items.size else rows.size
    }

    return sections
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


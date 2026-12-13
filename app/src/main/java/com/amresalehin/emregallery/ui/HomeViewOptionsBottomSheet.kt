package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** Keeps persisted/legacy view-mode values aligned with the Home renderer. */
internal fun normalizeHomeGridStyle(value: String): String = when (value.trim().lowercase()) {
    "square", "grid" -> "square"
    "masonry" -> "masonry"
    "mosaic" -> "mosaic"
    else -> "square"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeViewOptionsBottomSheet(
    sortOrder: String,
    groupBy: String,
    folderSortOrder: String = "name_asc",
    gridColumns: Int,
    gridStyle: String,
    onSortOrderChange: (String) -> Unit,
    onGroupByChange: (String) -> Unit,
    onFolderSortOrderChange: (String) -> Unit = {},
    onGridColumnsChange: (Int) -> Unit,
    onGridStyleChange: (String) -> Unit,
    onDismiss: () -> Unit,
    showListOption: Boolean = false,
    listViewSelected: Boolean = false,
    onListViewSelected: (Boolean) -> Unit = {},
    folderCatalogueMode: Boolean = false,
    catalogueSortLabel: String = "Folder",
    hideDayAndYearGroupOptions: Boolean = false,
    hideDayMonthYearAndFolderGroupOptions: Boolean = false,
    sortSectionTitle: String = "Sort Media",
    hideFolderSortSection: Boolean = false,
    resetGridColumns: Int = 3,
    showListHiddenFoldersAction: Boolean = false,
    onListHiddenFolders: () -> Unit = {}
) {
    var tempGridStyle by remember(gridStyle) { mutableStateOf(normalizeHomeGridStyle(gridStyle)) }
    var tempGridColumns by remember(gridColumns) { mutableIntStateOf(gridColumns.coerceIn(1, 6)) }
    var tempListView by remember(listViewSelected) { mutableStateOf(listViewSelected) }

    val initialField = when {
        com.amresalehin.emregallery.data.RandomSortOrder.isRandom(sortOrder) -> "random"
        sortOrder.startsWith("date_added") -> "date_added"
        sortOrder.startsWith("name") -> "name"
        sortOrder.startsWith("size") -> "size"
        else -> "date_taken"
    }
    val initialDirection = if (sortOrder.endsWith("_asc")) "asc" else "desc"

    var tempSortField by remember(sortOrder) { mutableStateOf(initialField) }
    var tempSortDirection by remember(sortOrder) { mutableStateOf(initialDirection) }
    var tempGroupBy by remember(groupBy, hideDayAndYearGroupOptions, hideDayMonthYearAndFolderGroupOptions) {
        mutableStateOf(
            when {
                groupBy.isBlank() -> "none"
                hideDayMonthYearAndFolderGroupOptions && groupBy in setOf("day", "month", "year", "folder") -> "none"
                hideDayAndYearGroupOptions && groupBy in setOf("day", "year") -> "month"
                else -> groupBy
            }
        )
    }
    var tempFolderSortOrder by remember(folderSortOrder) { mutableStateOf(folderSortOrder) }

    val applySelections = {
        onGridStyleChange(normalizeHomeGridStyle(tempGridStyle))
        onGridColumnsChange(tempGridColumns)
        if (showListOption) onListViewSelected(tempListView)
        val mappedSortOrder = when (tempSortField) {
            "random" -> com.amresalehin.emregallery.data.RandomSortOrder.SORT_KEY
            "date_taken" -> if (tempSortDirection == "asc") "date_taken_asc" else "date_taken_desc"
            "date_added" -> if (tempSortDirection == "asc") "date_added_asc" else "date_added_desc"
            "name" -> if (tempSortDirection == "asc") "name_asc" else "name_desc"
            "size" -> if (tempSortDirection == "asc") "size_asc" else "size_desc"
            else -> "date_taken_desc"
        }
        if (!folderCatalogueMode) onSortOrderChange(mappedSortOrder)
        onGroupByChange(tempGroupBy)
        if (!hideFolderSortSection && (tempGroupBy == "folder" || folderCatalogueMode)) {
            onFolderSortOrderChange(tempFolderSortOrder)
        }
        onDismiss()
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = applySelections,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 1. View section
            Text(
                text = "View",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            val showMosaicOption = !folderCatalogueMode
            val normalizedTempStyle = normalizeHomeGridStyle(tempGridStyle)
            val optionCount = 2 + (if (showMosaicOption) 1 else 0) + (if (showListOption) 1 else 0)
            val compactTileLayout = optionCount >= 3

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (compactTileLayout) 8.dp else 12.dp)
            ) {
                ViewModeOptionTile(
                    label = "Grid",
                    icon = Icons.Default.GridView,
                    selected = !tempListView && normalizedTempStyle == "square",
                    compact = compactTileLayout,
                    testTag = "view_option_grid",
                    modifier = Modifier.weight(1f),
                    onClick = { tempListView = false; tempGridStyle = "square" }
                )

                ViewModeOptionTile(
                    label = "Masonry",
                    icon = Icons.Default.Dashboard,
                    selected = !tempListView && normalizedTempStyle == "masonry",
                    compact = compactTileLayout,
                    testTag = "view_option_masonry",
                    modifier = Modifier.weight(1f),
                    onClick = { tempListView = false; tempGridStyle = "masonry" }
                )

                if (showMosaicOption) {
                    ViewModeOptionTile(
                        label = "Mosaic",
                        icon = Icons.Default.AutoAwesomeMosaic,
                        selected = !tempListView && normalizedTempStyle == "mosaic",
                        compact = compactTileLayout,
                        testTag = "view_option_mosaic",
                        modifier = Modifier.weight(1f),
                        onClick = { tempListView = false; tempGridStyle = "mosaic" }
                    )
                }

                if (showListOption) {
                    ViewModeOptionTile(
                        label = "List",
                        icon = Icons.Default.ViewAgenda,
                        selected = tempListView,
                        compact = compactTileLayout,
                        testTag = "view_option_list",
                        modifier = Modifier.weight(1f),
                        onClick = { tempListView = true }
                    )
                }
            }

            // 2. Columns section
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Columns",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.width(16.dp))
                Icon(
                    Icons.Default.GridView,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
                Slider(
                    value = tempGridColumns.toFloat(),
                    onValueChange = { tempGridColumns = it.roundToInt() },
                    valueRange = 1f..6f,
                    steps = 4,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .testTag("view_columns_slider"),
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                        activeTickColor = MaterialTheme.colorScheme.onPrimary,
                        inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
                Icon(
                    Icons.Default.Apps,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$tempGridColumns",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (!folderCatalogueMode) {
                // 3. Sort by section
                Text(
                    text = sortSectionTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            val sortFields = listOf(
                Triple("date_taken", "Date Taken", Icons.Default.CalendarMonth),
                Triple("date_added", "Date Added", Icons.Default.EventAvailable),
                Triple("name", "File Name", Icons.Default.SortByAlpha),
                Triple("size", "File Size", Icons.Default.Description)
            )

            val isRandomSortSelected = tempSortField == "random"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sortFields.forEach { (field, label, icon) ->
                    val isSelected = tempSortField == field
                    Surface(
                        onClick = {
                            if (!isSelected) {
                                tempSortField = field
                            } else {
                                tempSortDirection = if (tempSortDirection == "asc") "desc" else "asc"
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = if (isSelected) {
                            BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
                        } else {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        },
                        modifier = Modifier
                            .width(84.dp)
                            .height(82.dp)
                            .testTag("sort_card_$field")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 7.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp),
                                    tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.10f) else Color.Transparent)
                                        .padding(horizontal = 2.dp, vertical = 2.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable {
                                                tempSortField = field
                                                tempSortDirection = "asc"
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.ArrowUpward,
                                            contentDescription = "Ascending",
                                            modifier = Modifier.size(13.dp),
                                            tint = if (isSelected && tempSortDirection == "asc") MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable {
                                                tempSortField = field
                                                tempSortDirection = "desc"
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.ArrowDownward,
                                            contentDescription = "Descending",
                                            modifier = Modifier.size(13.dp),
                                            tint = if (isSelected && tempSortDirection == "desc") MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // Random sort card matching the other sort buttons
                Surface(
                    onClick = {
                        if (isRandomSortSelected) {
                            com.amresalehin.emregallery.data.RandomSortOrder.reshuffle()
                        } else {
                            tempSortField = "random"
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = if (isRandomSortSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = if (isRandomSortSelected) {
                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
                    } else {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    },
                    modifier = Modifier
                        .width(84.dp)
                        .height(82.dp)
                        .testTag("sort_card_random")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 7.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Default.SwapVert,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = if (isRandomSortSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (isRandomSortSelected) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.10f)
                                        else Color.Transparent
                                    )
                                    .clickable {
                                        tempSortField = "random"
                                        com.amresalehin.emregallery.data.RandomSortOrder.reshuffle()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.RestartAlt,
                                    contentDescription = "Reshuffle",
                                    modifier = Modifier.size(15.dp),
                                    tint = if (isRandomSortSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                )
                            }
                        }
                        Text(
                            text = "Random",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isRandomSortSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isRandomSortSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            }

            // 4. Group by section
            Text(
                text = "Group By",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            val groupOptions = listOf(
                Triple("none", "None", Icons.Default.Block),
                Triple("day", "Day", Icons.Default.CalendarToday),
                Triple("month", "Month", Icons.Default.CalendarMonth),
                Triple("year", "Year", Icons.Default.DateRange),
                Triple("folder", "Folder", Icons.Default.Folder),
                Triple("initial", "Initial", Icons.Default.TextFields)
            ).filterNot { (key, _, _) ->
                (hideDayAndYearGroupOptions && key in setOf("day", "year")) ||
                    (hideDayMonthYearAndFolderGroupOptions && key in setOf("day", "month", "year", "folder"))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                groupOptions.forEach { (key, label, icon) ->
                    val isSelected = tempGroupBy == key
                    Surface(
                        onClick = { tempGroupBy = key },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = if (isSelected) {
                            BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
                        } else {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        },
                        modifier = Modifier
                            .width(68.dp)
                            .height(72.dp)
                            .testTag("group_card_$key")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                icon,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                                tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            if (!hideFolderSortSection && (tempGroupBy == "folder" || folderCatalogueMode)) {
                Text(
                    text = if (folderCatalogueMode) "Sort ${catalogueSortLabel}s" else "Sort Folder",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val folderSortField = when (tempFolderSortOrder) {
                    "random" -> "random"
                    "name_asc", "name_desc" -> "name"
                    "newest", "oldest" -> "date"
                    else -> "count"
                }
                val folderSortDirection = when (tempFolderSortOrder) {
                    "name_asc", "oldest", "fewest_items" -> "asc"
                    else -> "desc"
                }
                val folderSortFields = listOf(
                    Triple("name", "${catalogueSortLabel} Name", Icons.Default.Folder),
                    Triple("date", "Item Date", Icons.Default.CalendarMonth),
                    Triple("count", "Item Count", Icons.Default.Collections)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    folderSortFields.forEach { (field, label, icon) ->
                        val isSelected = folderSortField == field
                        Surface(
                            onClick = {
                                if (!isSelected) {
                                    tempFolderSortOrder = when (field) {
                                        "name" -> "name_asc"
                                        "date" -> "newest"
                                        else -> "most_items"
                                    }
                                } else {
                                    tempFolderSortOrder = when (field) {
                                        "name" -> if (folderSortDirection == "asc") "name_desc" else "name_asc"
                                        "date" -> if (folderSortDirection == "asc") "newest" else "oldest"
                                        else -> if (folderSortDirection == "asc") "most_items" else "fewest_items"
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            border = if (isSelected) {
                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
                            } else {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(82.dp)
                                .testTag("folder_sort_$field")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 7.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                        tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                                    )
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.10f) else Color.Transparent)
                                            .padding(horizontal = 2.dp, vertical = 2.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable {
                                                    tempFolderSortOrder = when (field) {
                                                        "name" -> "name_asc"
                                                        "date" -> "oldest"
                                                        else -> "fewest_items"
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Default.ArrowUpward,
                                                contentDescription = "Ascending",
                                                modifier = Modifier.size(13.dp),
                                                tint = if (isSelected && folderSortDirection == "asc") MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                            )
                                        }
                                        Spacer(Modifier.height(2.dp))
                                        Box(
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable {
                                                    tempFolderSortOrder = when (field) {
                                                        "name" -> "name_desc"
                                                        "date" -> "newest"
                                                        else -> "most_items"
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Default.ArrowDownward,
                                                contentDescription = "Descending",
                                                modifier = Modifier.size(13.dp),
                                                tint = if (isSelected && folderSortDirection == "desc") MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    val isFolderRandom = tempFolderSortOrder == "random"
                    Surface(
                        onClick = {
                            if (isFolderRandom) {
                                com.amresalehin.emregallery.data.RandomSortOrder.reshuffle()
                            } else {
                                tempFolderSortOrder = "random"
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isFolderRandom) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = if (isFolderRandom) {
                            BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
                        } else {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(82.dp)
                            .testTag("folder_sort_random")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 7.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SwapVert,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp),
                                    tint = if (isFolderRandom) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(
                                            if (isFolderRandom) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.10f)
                                            else Color.Transparent
                                        )
                                        .clickable {
                                            tempFolderSortOrder = "random"
                                            com.amresalehin.emregallery.data.RandomSortOrder.reshuffle()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.RestartAlt,
                                        contentDescription = "Reshuffle",
                                        modifier = Modifier.size(15.dp),
                                        tint = if (isFolderRandom) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    )
                                }
                            }
                            Text(
                                text = "Random",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isFolderRandom) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isFolderRandom) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            if (!folderCatalogueMode) {
                val sheetContext = androidx.compose.ui.platform.LocalContext.current
                val sheetPrefsRepo = remember(sheetContext) {
                    com.amresalehin.emregallery.data.PreferencesRepository.getInstance(sheetContext.applicationContext)
                }
                val photoStacksEnabled by sheetPrefsRepo.photoStacksEnabled.collectAsState(initial = false)
                val stackScope = rememberCoroutineScope()
                Surface(
                    onClick = { stackScope.launch { sheetPrefsRepo.setPhotoStacksEnabled(!photoStacksEnabled) } },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Layers,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Stack Similar Photos",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Switch(
                            checked = photoStacksEnabled,
                            onCheckedChange = { enabled ->
                                stackScope.launch { sheetPrefsRepo.setPhotoStacksEnabled(enabled) }
                            }
                        )
                    }
                }
            }

            // 5. Reset to default
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Reset to default
                Surface(
                    onClick = {
                        tempGridStyle = "square"
                        tempGridColumns = resetGridColumns.coerceIn(1, 6)
                        tempSortField = "date_taken"
                        tempSortDirection = "desc"
                        tempGroupBy = "none"
                        tempFolderSortOrder = "name_asc"
                        tempListView = false
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("reset_view_options_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            Icons.Default.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (showListHiddenFoldersAction) "Reset" else "Reset to Default",
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (showListHiddenFoldersAction) {
                    Surface(
                        onClick = {
                            applySelections()
                            onListHiddenFolders()
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("list_hidden_folders_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                Icons.Default.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "List Hidden Folders",
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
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

@Composable
private fun ViewModeOptionTile(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    compact: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)) else null,
        modifier = modifier
            .height(if (compact) 64.dp else 58.dp)
            .testTag(testTag)
    ) {
        if (compact) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(21.dp)
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = label,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (selected) {
                        Spacer(Modifier.width(3.dp))
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected",
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = label,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (selected) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Selected",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

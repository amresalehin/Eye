package com.amresalehin.emregallery.files.explorer

import com.amresalehin.emregallery.core.ui.EmreTextField
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.amresalehin.emregallery.core.media.formatBytes

@Composable
fun FileTransferProgressBanner(
    transferState: TransferQueueState,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val active = transferState.activeJob ?: return
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = buildString {
                            append(active.label)
                            if (transferState.queuedCount > 0) {
                                append(" (+${transferState.queuedCount} queued)")
                            }
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    val subtitle = buildString {
                        if (active.currentItemName.isNotBlank()) {
                            append(active.currentItemName)
                        }
                        if (active.totalBytes > 0L) {
                            if (isNotEmpty()) append(" · ")
                            append("${formatBytes(active.bytesTransferred)} / ${formatBytes(active.totalBytes)}")
                        } else if (active.totalItems > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("${active.completedItems}/${active.totalItems}")
                        }
                    }
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
                if (active.isCancellable) {
                    IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.Cancel,
                            contentDescription = "Cancel transfer",
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
            if (active.totalBytes > 0L || active.totalItems > 0) {
                LinearProgressIndicator(
                    progress = { active.fraction },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
fun FileConflictResolutionDialog(
    conflict: FileConflictInfo,
    onDecision: (ConflictDecision) -> Unit,
    onCancelTransfer: () -> Unit
) {
    var applyToAll by remember(conflict.sourcePath, conflict.destinationPath) { mutableStateOf(false) }
    val dateFmt = remember { SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()) }
    val bothDirs = conflict.sourceIsDirectory && conflict.destinationIsDirectory

    AlertDialog(
        onDismissRequest = onCancelTransfer,
        icon = { Icon(Icons.Outlined.Warning, contentDescription = null) },
        title = {
            Text(
                text = if (bothDirs) "Folder already exists" else "File already exists",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "\"${conflict.sourceName}\" already exists in the destination folder.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Source: ${if (conflict.sourceIsDirectory) "Folder" else formatBytes(conflict.sourceSizeBytes)} · ${dateFmt.format(Date(conflict.sourceModifiedMillis))}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "Existing: ${if (conflict.destinationIsDirectory) "Folder" else formatBytes(conflict.destinationSizeBytes)} · ${dateFmt.format(Date(conflict.destinationModifiedMillis))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { applyToAll = !applyToAll }
                ) {
                    Checkbox(checked = applyToAll, onCheckedChange = { applyToAll = it })
                    Spacer(Modifier.width(4.dp))
                    Text("Apply to all remaining conflicts", style = MaterialTheme.typography.bodySmall)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (bothDirs) {
                        Button(
                            onClick = { onDecision(ConflictDecision(ConflictPolicy.MERGE, applyToAll)) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Merge folders")
                        }
                    }
                    FilledTonalButton(
                        onClick = { onDecision(ConflictDecision(ConflictPolicy.OVERWRITE, applyToAll)) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Overwrite existing")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onDecision(ConflictDecision(ConflictPolicy.RENAME, applyToAll)) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Keep both")
                        }
                        OutlinedButton(
                            onClick = { onDecision(ConflictDecision(ConflictPolicy.SKIP, applyToAll)) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Skip")
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancelTransfer) {
                Text("Cancel transfer")
            }
        }
    )
}

@Composable
private fun FileSearchFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leadingIcon: ImageVector? = null,
    showClearOnSelected: Boolean = false,
    onClear: (() -> Unit)? = null,
    testTag: String = "",
    modifier: Modifier = Modifier
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.inverseSurface
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.inverseOnSurface
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.inverseSurface
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .height(34.dp)
            .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
    ) {
        val showClose = onClear != null || (selected && showClearOnSelected)
        Row(
            modifier = Modifier.padding(
                start = if (leadingIcon != null) 10.dp else 12.dp,
                end = if (showClose) 8.dp else 12.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (selected) contentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
            if (showClose) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Clear $label",
                    tint = contentColor.copy(alpha = 0.85f),
                    modifier = Modifier
                        .size(14.dp)
                        .then(
                            if (onClear != null) {
                                Modifier
                                    .clip(CircleShape)
                                    .clickable(onClick = onClear)
                            } else {
                                Modifier
                            }
                        )
                )
            }
        }
    }
}

@Composable
fun FileAdvancedSearchFilterBar(
    filter: FileSearchFilter,
    onFilterChange: (FileSearchFilter) -> Unit,
    showScopePill: Boolean = true,
    modifier: Modifier = Modifier
) {
    val scroll = rememberScrollState()
    val hasSizeFilter = filter.minSizeBytes != null || filter.maxSizeBytes != null
    val sizePresetLabel = when (filter.minSizeBytes) {
        100L * 1024L * 1024L -> "> 100 MB"
        50L * 1024L * 1024L -> "> 50 MB"
        10L * 1024L * 1024L -> "> 10 MB"
        else -> if (filter.maxSizeBytes == 1024L * 1024L) "< 1 MB" else "Size"
    }
    val now = System.currentTimeMillis()
    val hasDateFilter = filter.modifiedAfterMillis != null
    val datePresetLabel = when {
        filter.modifiedAfterMillis == null -> "Date"
        (now - filter.modifiedAfterMillis) <= 30L * 60L * 60L * 1000L -> "24h"
        (now - filter.modifiedAfterMillis) <= 8L * 24L * 60L * 60L * 1000L -> "7d"
        else -> "30d"
    }

    CenteredScrollablePillRow(
        modifier = modifier,
        spacing = 8.dp,
        contentPadding = PaddingValues(vertical = 2.dp),
        scrollState = scroll
    ) {
        if (showScopePill) {
            FileSearchFilterPill(
                label = "Full storage",
                selected = filter.searchFullStorage,
                onClick = {
                    val nextFull = !filter.searchFullStorage
                    onFilterChange(
                        filter.copy(
                            searchFullStorage = nextFull,
                            includeSubfolders = if (nextFull) true else filter.includeSubfolders
                        )
                    )
                },
                leadingIcon = Icons.Default.Storage,
                testTag = "files_search_full_storage_chip"
            )
            if (!filter.searchFullStorage) {
                FileSearchFilterPill(
                    label = "Subfolders",
                    selected = filter.includeSubfolders,
                    onClick = { onFilterChange(filter.copy(includeSubfolders = !filter.includeSubfolders)) },
                    leadingIcon = Icons.Default.Layers,
                    testTag = "files_search_recursive_chip"
                )
            }
        }
        FileSearchFilterPill(
            label = "Content",
            selected = filter.searchContent,
            onClick = {
                val nextContent = !filter.searchContent
                onFilterChange(
                    filter.copy(
                        searchContent = nextContent,
                        foldersOnly = if (nextContent) false else filter.foldersOnly
                    )
                )
            },
            leadingIcon = Icons.Default.TextFields,
            showClearOnSelected = true,
            testTag = "files_search_pill_content"
        )
        FileSearchFilterPill(
            label = "Folders",
            selected = filter.foldersOnly,
            onClick = {
                val nextFolders = !filter.foldersOnly
                onFilterChange(
                    filter.copy(
                        foldersOnly = nextFolders,
                        searchContent = if (nextFolders) false else filter.searchContent,
                        category = if (nextFolders) null else filter.category
                    )
                )
            },
            leadingIcon = Icons.Outlined.Folder,
            showClearOnSelected = true,
            testTag = "files_search_pill_folders"
        )
        val categoryPills = listOf(
            Triple(FileCategory.IMAGES, "Images", Icons.Default.Image),
            Triple(FileCategory.VIDEOS, "Videos", Icons.Default.Videocam),
            Triple(FileCategory.DOCUMENTS, "Docs", Icons.Default.Description),
            Triple(FileCategory.AUDIO, "Audio", Icons.Default.Audiotrack),
            Triple(FileCategory.ARCHIVES, "Archives", Icons.Outlined.Archive),
            Triple(FileCategory.APKS, "APKs", Icons.Default.Apps)
        )
        for ((cat, label, icon) in categoryPills) {
            val isSelected = filter.category == cat
            FileSearchFilterPill(
                label = label,
                selected = isSelected,
                onClick = {
                    onFilterChange(
                        filter.copy(
                            category = if (isSelected) null else cat,
                            foldersOnly = false
                        )
                    )
                },
                leadingIcon = icon,
                showClearOnSelected = true,
                testTag = "files_search_pill_${cat.name.lowercase(Locale.ROOT)}"
            )
        }
        FileSearchFilterPill(
            label = sizePresetLabel,
            selected = hasSizeFilter,
            onClick = {
                val next = when {
                    filter.minSizeBytes == null && filter.maxSizeBytes == null ->
                        filter.copy(minSizeBytes = 10L * 1024L * 1024L, maxSizeBytes = null, foldersOnly = false)
                    filter.minSizeBytes == 10L * 1024L * 1024L ->
                        filter.copy(minSizeBytes = 50L * 1024L * 1024L, maxSizeBytes = null, foldersOnly = false)
                    filter.minSizeBytes == 50L * 1024L * 1024L ->
                        filter.copy(minSizeBytes = 100L * 1024L * 1024L, maxSizeBytes = null, foldersOnly = false)
                    filter.minSizeBytes == 100L * 1024L * 1024L ->
                        filter.copy(minSizeBytes = null, maxSizeBytes = 1024L * 1024L, foldersOnly = false)
                    else -> filter.copy(minSizeBytes = null, maxSizeBytes = null)
                }
                onFilterChange(next)
            },
            leadingIcon = Icons.Default.Storage,
            onClear = if (hasSizeFilter) {
                { onFilterChange(filter.copy(minSizeBytes = null, maxSizeBytes = null)) }
            } else {
                null
            },
            testTag = "files_search_pill_size"
        )
        FileSearchFilterPill(
            label = datePresetLabel,
            selected = hasDateFilter,
            onClick = {
                val cur = filter.modifiedAfterMillis
                val nextAfter = when {
                    cur == null -> System.currentTimeMillis() - 24L * 60L * 60L * 1000L
                    (System.currentTimeMillis() - cur) <= 30L * 60L * 60L * 1000L ->
                        System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L
                    (System.currentTimeMillis() - cur) <= 8L * 24L * 60L * 60L * 1000L ->
                        System.currentTimeMillis() - 30L * 24L * 60L * 60L * 1000L
                    else -> null
                }
                onFilterChange(filter.copy(modifiedAfterMillis = nextAfter))
            },
            leadingIcon = Icons.Outlined.DateRange,
            onClear = if (hasDateFilter) {
                { onFilterChange(filter.copy(modifiedAfterMillis = null, modifiedBeforeMillis = null)) }
            } else {
                null
            },
            testTag = "files_search_pill_date"
        )
        FileSearchFilterPill(
            label = "Regex",
            selected = filter.useRegex,
            onClick = { onFilterChange(filter.copy(useRegex = !filter.useRegex)) },
            showClearOnSelected = true,
            testTag = "files_search_pill_regex"
        )
        if (filter.hasActiveConstraints || filter.searchContent) {
            FileSearchFilterPill(
                label = "Reset",
                selected = false,
                onClick = {
                    onFilterChange(
                        FileSearchFilter(
                            includeSubfolders = filter.includeSubfolders,
                            showHidden = filter.showHidden
                        )
                    )
                },
                leadingIcon = Icons.Outlined.Close,
                testTag = "files_search_pill_reset"
            )
        }
    }
}

@Composable
fun FileSearchIdlePanel(
    recentSearches: List<String>,
    onSelectRecent: (String) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onClearAllRecent: () -> Unit,
    onApplyQuickPreset: (query: String, filter: FileSearchFilter) -> Unit,
    baseFilter: FileSearchFilter,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (recentSearches.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Recent searches",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onClearAllRecent)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                CenteredScrollablePillRow(spacing = 8.dp) {
                    for (recent in recentSearches) {
                        FileSearchFilterPill(
                            label = recent,
                            selected = false,
                            onClick = { onSelectRecent(recent) },
                            leadingIcon = Icons.Default.History,
                            onClear = { onRemoveRecent(recent) }
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Quick search",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val quickPresets = listOf(
                Triple("Today", Icons.Outlined.DateRange) {
                    onApplyQuickPreset("", baseFilter.copy(modifiedAfterMillis = System.currentTimeMillis() - 24L * 60L * 60L * 1000L))
                },
                Triple("Last 7 days", Icons.Default.History) {
                    onApplyQuickPreset("", baseFilter.copy(modifiedAfterMillis = System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L))
                },
                Triple("Large > 50 MB", Icons.Default.Storage) {
                    onApplyQuickPreset("", baseFilter.copy(minSizeBytes = 50L * 1024L * 1024L, maxSizeBytes = null, foldersOnly = false))
                },
                Triple("Huge > 200 MB", Icons.Default.Storage) {
                    onApplyQuickPreset("", baseFilter.copy(minSizeBytes = 200L * 1024L * 1024L, maxSizeBytes = null, foldersOnly = false))
                },
                Triple("Downloads", Icons.Default.Download) {
                    onApplyQuickPreset("in:download", baseFilter)
                },
                Triple("WhatsApp", Icons.Default.Search) {
                    onApplyQuickPreset("in:whatsapp", baseFilter)
                },
                Triple("PDFs", Icons.Default.Description) {
                    onApplyQuickPreset("ext:pdf", baseFilter)
                },
                Triple("Office Docs", Icons.Default.Description) {
                    onApplyQuickPreset("ext:doc,docx,xls,xlsx,ppt,pptx", baseFilter)
                },
                Triple("Notes & Text", Icons.Default.TextFields) {
                    onApplyQuickPreset("ext:md,txt,json,csv", baseFilter)
                },
                Triple("Photos", Icons.Default.Image) {
                    onApplyQuickPreset("", baseFilter.copy(category = FileCategory.IMAGES, foldersOnly = false))
                },
                Triple("Videos", Icons.Default.Videocam) {
                    onApplyQuickPreset("", baseFilter.copy(category = FileCategory.VIDEOS, foldersOnly = false))
                },
                Triple("Audio", Icons.Default.Audiotrack) {
                    onApplyQuickPreset("", baseFilter.copy(category = FileCategory.AUDIO, foldersOnly = false))
                },
                Triple("Archives", Icons.Outlined.Archive) {
                    onApplyQuickPreset("", baseFilter.copy(category = FileCategory.ARCHIVES, foldersOnly = false))
                },
                Triple("APKs", Icons.Default.Apps) {
                    onApplyQuickPreset("", baseFilter.copy(category = FileCategory.APKS, foldersOnly = false))
                },
                Triple("Folders", Icons.Outlined.Folder) {
                    onApplyQuickPreset("", baseFilter.copy(foldersOnly = true, category = null))
                },
                Triple("Screenshots", Icons.Default.Image) {
                    onApplyQuickPreset("in:screenshots", baseFilter)
                },
                Triple("Code", Icons.Default.TextFields) {
                    onApplyQuickPreset("ext:kt,java,py,js,ts,c,cpp,json,xml,sh", baseFilter)
                },
                Triple("Encrypted", Icons.Outlined.Lock) {
                    onApplyQuickPreset("ext:emreenc", baseFilter)
                }
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                quickPresets.chunked(3).forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        for ((label, icon, action) in rowPresets) {
                            Surface(
                                onClick = action,
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(76.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                        }
                        repeat(3 - rowPresets.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MultiItemPropertiesDialog(
    entries: List<FileEntry>,
    onDismiss: () -> Unit
) {
    var summary by remember(entries) { mutableStateOf<Triple<Long, Int, Int>?>(null) }
    LaunchedEffect(entries) {
        summary = withContext(Dispatchers.IO) {
            FileExplorerEngine.inspectMultipleProperties(entries)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Info, contentDescription = null) },
        title = { Text("Selection properties") },
        text = {
            if (summary == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Text("Calculating total size…")
                }
            } else {
                val (totalBytes, fileCount, folderCount) = summary!!
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Selected items: ${entries.size}", style = MaterialTheme.typography.bodyMedium)
                    Text("Contains: $fileCount files, $folderCount folders", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Total size: ${formatBytes(totalBytes)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun FilePassphraseDialog(
    entry: FileEntry,
    isDecrypt: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var passphrase by remember(entry.path, isDecrypt) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (isDecrypt) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                contentDescription = null
            )
        },
        title = {
            Text(if (isDecrypt) "Decrypt ${entry.name}" else "Encrypt ${entry.name} (AES-256)")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (isDecrypt) {
                        "Enter the passphrase to decrypt this portable .emreenc file."
                    } else {
                        "Creates a portable AES-256-GCM encrypted copy (${entry.name}.emreenc) that survives app reinstalls."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                EmreTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    singleLine = true,
                    label = { Text("Passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = passphrase.length >= 4,
                onClick = { onConfirm(passphrase) }
            ) {
                Text(if (isDecrypt) "Decrypt" else "Encrypt")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}


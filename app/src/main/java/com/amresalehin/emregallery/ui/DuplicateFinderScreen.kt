package com.amresalehin.emregallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.files.DuplicateCheckMethod
import com.amresalehin.emregallery.files.DuplicateFinderEngine
import com.amresalehin.emregallery.files.DuplicateGroup
import com.amresalehin.emregallery.files.DuplicateHashAlgorithm
import com.amresalehin.emregallery.files.DuplicateScanConfig
import com.amresalehin.emregallery.files.DuplicateScanPhase
import com.amresalehin.emregallery.files.DuplicateScanProgress
import com.amresalehin.emregallery.files.DuplicateScanSummary
import com.amresalehin.emregallery.files.DuplicateSelectionRule
import com.amresalehin.emregallery.files.DuplicateSortOption
import com.amresalehin.emregallery.files.FileCategory
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.files.FileExplorerEngine
import com.amresalehin.emregallery.files.FileExplorerToolsEngine
import com.amresalehin.emregallery.files.ImageHashAlgorithm
import com.amresalehin.emregallery.files.ImageSimilarityPreset
import com.amresalehin.emregallery.files.KrokietFlatItem
import com.amresalehin.emregallery.files.KrokietScanMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DuplicateFinderScreen(
    rootPath: String,
    showHidden: Boolean,
    onDeletePaths: (List<String>) -> Unit,
    onBack: () -> Unit,
    onOpenEntry: ((FileEntry) -> Unit)? = null,
    onJumpToFolder: ((String) -> Unit)? = null,
    onRefreshExplorer: ((List<String>) -> Unit)? = null,
    onMessage: ((String) -> Unit)? = null,
    screenTitle: String = "Duplicates",
    allowedModes: List<KrokietScanMode> = listOf(KrokietScanMode.DUPLICATES),
    initialMode: KrokietScanMode = allowedModes.firstOrNull() ?: KrokietScanMode.DUPLICATES,
    screenTestTag: String = "files_tool_screen_duplicates"
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dateFormatter = remember { SimpleDateFormat("d MMM yyyy", Locale.ENGLISH) }
    val listState = rememberLazyListState()

    val effectiveModes = remember(allowedModes) {
        allowedModes.ifEmpty { listOf(KrokietScanMode.DUPLICATES) }
    }
    val canSwitchModes = effectiveModes.size > 1
    val resolvedInitialMode = remember(effectiveModes, initialMode) {
        if (initialMode in effectiveModes) initialMode else effectiveModes.first()
    }

    var config by remember(rootPath, showHidden, resolvedInitialMode) {
        mutableStateOf(
            DuplicateScanConfig(
                includedDirectories = listOf(rootPath),
                includeHidden = showHidden,
                mode = resolvedInitialMode
            )
        )
    }
    var sortOption by remember { mutableStateOf(DuplicateSortOption.RECLAIMABLE_DESC) }
    var searchQuery by remember { mutableStateOf("") }

    var hasStartedScan by remember(rootPath, resolvedInitialMode) { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var busyAction by remember { mutableStateOf(false) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<DuplicateScanProgress?>(null) }
    var summary by remember(rootPath, resolvedInitialMode) { mutableStateOf<DuplicateScanSummary?>(null) }
    var groups by remember(rootPath, resolvedInitialMode) { mutableStateOf<List<DuplicateGroup>>(emptyList()) }
    var flatItems by remember(rootPath, resolvedInitialMode) { mutableStateOf<List<KrokietFlatItem>>(emptyList()) }
    var selectedPaths by remember(rootPath, resolvedInitialMode) { mutableStateOf<Set<String>>(emptySet()) }
    var errorMessage by remember(rootPath, resolvedInitialMode) { mutableStateOf<String?>(null) }

    var showConfigSheet by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showModeSidebar by remember { mutableStateOf(false) }
    var showMoreActionsMenu by remember { mutableStateOf(false) }
    var showPathSelectDialog by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showPermanentDeleteConfirm by remember { mutableStateOf(false) }
    var compareGroup by remember { mutableStateOf<DuplicateGroup?>(null) }
    var pickerTarget by remember { mutableStateOf<String?>(null) } // "included", "reference", "excluded"

    val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

    fun notify(msg: String) {
        onMessage?.invoke(msg)
    }

    fun startScan(activeConfig: DuplicateScanConfig = config) {
        scanJob?.cancel()
        hasStartedScan = true
        scanning = true
        errorMessage = null
        progress = DuplicateScanProgress(phase = DuplicateScanPhase.WALKING)
        scanJob = scope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    DuplicateFinderEngine.scan(
                        context = context,
                        config = activeConfig,
                        onProgress = { p -> progress = p }
                    )
                }
                summary = res
                groups = DuplicateFinderEngine.sortGroups(res.groups, sortOption)
                flatItems = res.flatItems
                selectedPaths = emptySet()
            } catch (_: CancellationException) {
                notify("Scan cancelled")
            } catch (t: Throwable) {
                errorMessage = t.message ?: "Failed to scan files."
            } finally {
                scanning = false
            }
        }
    }

    fun pruneResolvedPaths(resolved: Set<String>) {
        if (resolved.isEmpty()) return
        if (config.mode.isGrouped) {
            val updated = groups.mapNotNull { group ->
                val remaining = group.files.filterNot { it.path in resolved }
                if (remaining.size >= 2) {
                    group.copy(
                        files = remaining,
                        referencePaths = group.referencePaths - resolved
                    )
                } else {
                    null
                }
            }
            groups = DuplicateFinderEngine.sortGroups(updated, sortOption)
        } else {
            flatItems = flatItems.filterNot { it.entry.path in resolved }
        }
        selectedPaths = selectedPaths - resolved
        summary = summary?.copy(
            groups = groups,
            flatItems = flatItems,
            totalDuplicateFiles = if (config.mode.isGrouped) groups.sumOf { (it.files.size - 1).coerceAtLeast(0) } else flatItems.size,
            totalReclaimableBytes = if (config.mode.isGrouped) groups.sumOf { it.reclaimableBytes } else flatItems.filterNot { it.isReference }.sumOf { it.entry.sizeBytes }
        )
    }

    fun addOrReplaceIncluded(chosen: String) {
        val current = config.includedDirectories
        val next = when {
            chosen == rootPath -> listOf(rootPath)
            current.size == 1 && current.first() == rootPath -> listOf(chosen)
            chosen in current -> current
            else -> current + chosen
        }
        config = config.copy(includedDirectories = next)
    }

    val displayedGroups = remember(groups, sortOption, searchQuery) {
        val sorted = DuplicateFinderEngine.sortGroups(groups, sortOption)
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            sorted
        } else {
            sorted.filter { group ->
                group.files.any { it.name.contains(q, ignoreCase = true) || it.path.contains(q, ignoreCase = true) }
            }
        }
    }

    val displayedFlatItems = remember(flatItems, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            flatItems
        } else {
            flatItems.filter {
                it.entry.name.contains(q, ignoreCase = true) ||
                    it.entry.path.contains(q, ignoreCase = true) ||
                    it.badge.contains(q, ignoreCase = true)
            }
        }
    }

    val hasResults = if (config.mode.isGrouped) groups.isNotEmpty() else flatItems.isNotEmpty()
    val totalReclaimable = remember(groups, flatItems, config.mode) {
        if (config.mode.isGrouped) {
            groups.sumOf { it.reclaimableBytes }
        } else {
            flatItems.filterNot { it.isReference }.sumOf { it.entry.sizeBytes }
        }
    }
    val selectedBytes = remember(groups, flatItems, selectedPaths, config.mode) {
        if (config.mode.isGrouped) {
            groups.flatMap { it.files }.filter { it.path in selectedPaths }.sumOf { it.sizeBytes }
        } else {
            flatItems.filter { it.entry.path in selectedPaths }.sumOf { it.entry.sizeBytes }
        }
    }

    val activeFilterCount = remember(config, showHidden) {
        var count = 0
        if (config.mode != KrokietScanMode.EMPTY_FILES && config.minSizeBytes != 1024L) count++
        if (config.maxSizeBytes != null) count++
        if (config.categoryFilter != null) count++
        if (config.allowedExtensions.isNotEmpty()) count++
        if (config.excludedNamePatterns.isNotEmpty()) count++
        if (!config.recursive) count++
        if (config.includeHidden != showHidden) count++
        if (config.onlyGroupsWithReference) count++
        count
    }

    val quickFolders = remember(rootPath) {
        val rootFile = File(rootPath)
        val presets = listOf("DCIM", "Pictures", "Download", "Documents", "Movies", "Music")
            .map { File(rootFile, it) }
            .filter { it.exists() && it.isDirectory }
            .map { it.name to it.absolutePath }
        listOf("Full Storage" to rootPath) + presets
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .testTag(screenTestTag),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                FileToolFloatingTopBar(
                    title = screenTitle,
                    subtitle = when {
                        scanning -> progress?.phase?.label ?: "Scanning…"
                        !hasStartedScan -> if (canSwitchModes) config.mode.label else null
                        config.mode.isGrouped -> "${groups.size} groups · ${formatBytes(totalReclaimable)}"
                        else -> "${flatItems.size} items · ${formatBytes(totalReclaimable)}"
                    },
                    onBack = {
                        scanJob?.cancel()
                        onBack()
                    },
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    searchPlaceholder = "Filter results by name or path…",
                    searchEnabled = hasStartedScan && !scanning && hasResults,
                    actions = {
                        if (canSwitchModes) {
                            IconButton(
                                onClick = { showModeSidebar = true },
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("duplicate_sidebar_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Menu,
                                    contentDescription = "Scan modes",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = { showConfigSheet = true },
                            enabled = !scanning && !busyAction,
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("duplicate_options_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Scan options",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        if (hasStartedScan && config.mode.isGrouped && groups.isNotEmpty()) {
                            Box {
                                IconButton(
                                    onClick = { showSortMenu = true },
                                    enabled = !scanning && !busyAction,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SwapVert,
                                        contentDescription = "Sort groups",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false }
                                ) {
                                    DuplicateSortOption.entries.forEach { opt ->
                                        DropdownMenuItem(
                                            text = { Text(opt.label) },
                                            trailingIcon = if (sortOption == opt) {
                                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                                            } else null,
                                            onClick = {
                                                sortOption = opt
                                                showSortMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        if (hasStartedScan) {
                            IconButton(
                                onClick = {
                                    FileExplorerToolsEngine.invalidateToolScanCache()
                                    startScan()
                                },
                                enabled = !scanning && !busyAction,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Rescan",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (!hasStartedScan && !scanning) {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Button(
                            onClick = { startScan() },
                            enabled = !busyAction,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("duplicate_start_scan_button")
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Start Scan",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else if (hasStartedScan && !scanning && hasResults && selectedPaths.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 4.dp,
                            shadowElevation = 8.dp,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${selectedPaths.size} selected",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (selectedBytes > 0L) {
                                        Text(
                                            text = formatBytes(selectedBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                if (config.mode == KrokietScanMode.BAD_EXTENSIONS) {
                                    Button(
                                        onClick = {
                                            val targets = selectedPaths
                                            if (targets.isEmpty()) return@Button
                                            scope.launch {
                                                busyAction = true
                                                val res = withContext(Dispatchers.IO) {
                                                    DuplicateFinderEngine.fixBadExtensions(flatItems, targets)
                                                }
                                                busyAction = false
                                                if (res.successCount > 0) {
                                                    pruneResolvedPaths(targets)
                                                    onRefreshExplorer?.invoke(res.affectedPaths)
                                                }
                                                notify(res.message)
                                            }
                                        },
                                        enabled = selectedPaths.isNotEmpty() && !busyAction,
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                        ),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                                    ) {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Fix Ext", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            val targets = selectedPaths.toList()
                                            if (targets.isEmpty()) return@Button
                                            if (onRefreshExplorer == null) {
                                                onDeletePaths(targets)
                                            } else {
                                                scope.launch {
                                                    busyAction = true
                                                    val res = withContext(Dispatchers.IO) {
                                                        FileExplorerToolsEngine.moveToTrash(context, targets)
                                                    }
                                                    busyAction = false
                                                    FileExplorerToolsEngine.invalidateToolScanCache()
                                                    pruneResolvedPaths(targets.toSet())
                                                    notify(res.message)
                                                    onRefreshExplorer(res.affectedPaths)
                                                }
                                            }
                                        },
                                        enabled = selectedPaths.isNotEmpty() && !busyAction,
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                        ),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Bin", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                    }
                                }

                                Box {
                                    IconButton(
                                        onClick = { showMoreActionsMenu = true },
                                        enabled = !busyAction,
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.MoreVert,
                                            contentDescription = "More actions",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = showMoreActionsMenu,
                                        onDismissRequest = { showMoreActionsMenu = false }
                                    ) {
                                        if (config.mode == KrokietScanMode.BAD_EXTENSIONS) {
                                            DropdownMenuItem(
                                                text = { Text("Move to Bin") },
                                                leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null) },
                                                enabled = selectedPaths.isNotEmpty(),
                                                onClick = {
                                                    showMoreActionsMenu = false
                                                    val targets = selectedPaths.toList()
                                                    scope.launch {
                                                        busyAction = true
                                                        val res = withContext(Dispatchers.IO) {
                                                            FileExplorerToolsEngine.moveToTrash(context, targets)
                                                        }
                                                        busyAction = false
                                                        pruneResolvedPaths(targets.toSet())
                                                        notify(res.message)
                                                        onRefreshExplorer?.invoke(res.affectedPaths)
                                                    }
                                                }
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text("Delete permanently") },
                                            leadingIcon = { Icon(Icons.Default.DeleteForever, contentDescription = null) },
                                            enabled = selectedPaths.isNotEmpty(),
                                            onClick = {
                                                showMoreActionsMenu = false
                                                showPermanentDeleteConfirm = true
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Move to folder…") },
                                            leadingIcon = { Icon(Icons.Default.DriveFileMove, contentDescription = null) },
                                            enabled = selectedPaths.isNotEmpty(),
                                            onClick = {
                                                showMoreActionsMenu = false
                                                showMoveDialog = true
                                            }
                                        )
                                        if (hasStartedScan && config.mode == KrokietScanMode.DUPLICATES) {
                                            DropdownMenuItem(
                                                text = { Text("Replace with hardlinks") },
                                                leadingIcon = { Icon(Icons.Default.CompareArrows, contentDescription = null) },
                                                enabled = selectedPaths.isNotEmpty(),
                                                onClick = {
                                                    showMoreActionsMenu = false
                                                    scope.launch {
                                                        busyAction = true
                                                        val res = withContext(Dispatchers.IO) {
                                                            DuplicateFinderEngine.replaceWithHardlinks(groups, selectedPaths)
                                                        }
                                                        busyAction = false
                                                        if (res.successCount > 0) {
                                                            FileExplorerToolsEngine.invalidateToolScanCache()
                                                            pruneResolvedPaths(res.affectedPaths.toSet())
                                                            onRefreshExplorer?.invoke(res.affectedPaths)
                                                        }
                                                        notify(res.message)
                                                    }
                                                }
                                            )
                                        }
                                        HorizontalDivider()
                                        DropdownMenuItem(
                                            text = { Text("Export report (JSON)") },
                                            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                                            enabled = summary != null,
                                            onClick = {
                                                showMoreActionsMenu = false
                                                val snap = summary ?: return@DropdownMenuItem
                                                scope.launch {
                                                    val exportDir = File(FileExplorerEngine.primaryStorageRootPath(), "Download/Duplicate_Reports").absolutePath
                                                    val res = withContext(Dispatchers.IO) {
                                                        DuplicateFinderEngine.exportReport(snap, exportDir, asJson = true)
                                                    }
                                                    res.onSuccess { f -> notify("Exported ${f.name}") }
                                                        .onFailure { e -> notify(e.message ?: "Export failed") }
                                                }
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Export report (TXT)") },
                                            leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) },
                                            enabled = summary != null,
                                            onClick = {
                                                showMoreActionsMenu = false
                                                val snap = summary ?: return@DropdownMenuItem
                                                scope.launch {
                                                    val exportDir = File(FileExplorerEngine.primaryStorageRootPath(), "Download/Duplicate_Reports").absolutePath
                                                    val res = withContext(Dispatchers.IO) {
                                                        DuplicateFinderEngine.exportReport(snap, exportDir, asJson = false)
                                                    }
                                                    res.onSuccess { f -> notify("Exported ${f.name}") }
                                                        .onFailure { e -> notify(e.message ?: "Export failed") }
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when {
                    !hasStartedScan && !scanning -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 96.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // 1. Scan Mode Card
                            if (canSwitchModes) item(key = "mode_card") {
                                Surface(
                                    onClick = { showModeSidebar = true },
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = cardBorder,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = modeIconFor(config.mode),
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Mode",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = config.mode.label,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                        DuplicateActionPill(
                                            label = "Switch",
                                            icon = Icons.Default.Menu,
                                            onClick = { showModeSidebar = true }
                                        )
                                    }
                                }
                            }

                            // 2. Folders & Scope Card
                            item(key = "folders_card") {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = cardBorder,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Folders",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.padding(start = 2.dp)
                                            )
                                            DuplicateActionPill(
                                                label = "Pick",
                                                icon = Icons.Default.FolderOpen,
                                                onClick = { pickerTarget = "included" },
                                                modifier = Modifier.testTag("duplicate_pick_folder_button")
                                            )
                                        }

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            quickFolders.forEach { (label, folderPath) ->
                                                DuplicateChoicePill(
                                                    label = label,
                                                    selected = config.includedDirectories == listOf(folderPath),
                                                    onClick = {
                                                        config = config.copy(includedDirectories = listOf(folderPath))
                                                    }
                                                )
                                            }
                                        }

                                        FolderScopeList(
                                            title = "Included",
                                            icon = Icons.Default.Folder,
                                            paths = config.includedDirectories,
                                            rootPath = rootPath,
                                            onAddClick = { pickerTarget = "included" },
                                            onMakeReference = { path ->
                                                val nextRef = if (path in config.referenceDirectories) {
                                                    config.referenceDirectories
                                                } else {
                                                    config.referenceDirectories + path
                                                }
                                                val nextInc = if (config.includedDirectories.size > 1) {
                                                    config.includedDirectories - path
                                                } else {
                                                    config.includedDirectories
                                                }
                                                config = config.copy(includedDirectories = nextInc, referenceDirectories = nextRef)
                                            },
                                            onRemove = { path ->
                                                if (config.includedDirectories.size > 1) {
                                                    config = config.copy(includedDirectories = config.includedDirectories - path)
                                                }
                                            }
                                        )

                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                                        FolderScopeList(
                                            title = "Reference",
                                            icon = Icons.Default.Shield,
                                            paths = config.referenceDirectories,
                                            rootPath = rootPath,
                                            onAddClick = { pickerTarget = "reference" },
                                            onRemove = { path ->
                                                config = config.copy(referenceDirectories = config.referenceDirectories - path)
                                            }
                                        )

                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                                        FolderScopeList(
                                            title = "Excluded",
                                            icon = Icons.Default.FolderOff,
                                            paths = config.excludedDirectories,
                                            rootPath = rootPath,
                                            onAddClick = { pickerTarget = "excluded" },
                                            onRemove = { path ->
                                                config = config.copy(excludedDirectories = config.excludedDirectories - path)
                                            }
                                        )
                                    }
                                }
                            }

                            // 3. Mode-Specific Settings & Options Card
                            item(key = "settings_card") {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = cardBorder,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = when (config.mode) {
                                                    KrokietScanMode.DUPLICATES -> "Matching"
                                                    KrokietScanMode.SIMILAR_IMAGES,
                                                    KrokietScanMode.SIMILAR_VIDEOS -> "Similarity"
                                                    KrokietScanMode.BIG_FILES -> "Limit"
                                                    else -> "Filters"
                                                },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.padding(start = 2.dp)
                                            )
                                            DuplicateActionPill(
                                                label = if (activeFilterCount > 0) "Options · $activeFilterCount" else "Options",
                                                icon = Icons.Default.Tune,
                                                onClick = { showConfigSheet = true }
                                            )
                                        }

                                        when (config.mode) {
                                            KrokietScanMode.DUPLICATES -> {
                                                Text(
                                                    text = "Method",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(start = 2.dp)
                                                )
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    DuplicateCheckMethod.entries.forEach { method ->
                                                        DuplicateChoicePill(
                                                            label = method.label,
                                                            selected = config.checkMethod == method,
                                                            onClick = { config = config.copy(checkMethod = method) }
                                                        )
                                                    }
                                                }
                                                if (config.checkMethod == DuplicateCheckMethod.HASH) {
                                                    Text(
                                                        text = "Hash",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(start = 2.dp, top = 2.dp)
                                                    )
                                                    FlowRow(
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        DuplicateHashAlgorithm.entries.forEach { algo ->
                                                            DuplicateChoicePill(
                                                                label = algo.label,
                                                                selected = config.hashAlgorithm == algo,
                                                                onClick = { config = config.copy(hashAlgorithm = algo) }
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            KrokietScanMode.SIMILAR_IMAGES -> {
                                                Text(
                                                    text = "Algorithm",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(start = 2.dp)
                                                )
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    ImageHashAlgorithm.entries.forEach { algo ->
                                                        DuplicateChoicePill(
                                                            label = algo.label,
                                                            selected = config.imageHashAlgorithm == algo,
                                                            onClick = { config = config.copy(imageHashAlgorithm = algo) }
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = "Threshold",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(start = 2.dp, top = 2.dp)
                                                )
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    ImageSimilarityPreset.entries.forEach { preset ->
                                                        DuplicateChoicePill(
                                                            label = preset.label,
                                                            selected = config.imageSimilarityPreset == preset,
                                                            onClick = { config = config.copy(imageSimilarityPreset = preset) }
                                                        )
                                                    }
                                                }
                                            }
                                            KrokietScanMode.SIMILAR_VIDEOS -> {
                                                Text(
                                                    text = "Threshold",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(start = 2.dp)
                                                )
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    ImageSimilarityPreset.entries.forEach { preset ->
                                                        DuplicateChoicePill(
                                                            label = preset.label,
                                                            selected = config.imageSimilarityPreset == preset,
                                                            onClick = { config = config.copy(imageSimilarityPreset = preset) }
                                                        )
                                                    }
                                                }
                                            }
                                            KrokietScanMode.BIG_FILES -> {
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    listOf(50, 100, 250, 500).forEach { limit ->
                                                        DuplicateChoicePill(
                                                            label = "Top $limit",
                                                            selected = config.bigFilesLimit == limit,
                                                            onClick = { config = config.copy(bigFilesLimit = limit) }
                                                        )
                                                    }
                                                }
                                            }
                                            else -> {
                                                if (config.mode != KrokietScanMode.EMPTY_FILES) {
                                                    Text(
                                                        text = "Minimum Size",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(start = 2.dp)
                                                    )
                                                    val sizePresets = listOf(
                                                        0L to "Any",
                                                        1024L to "1 KB",
                                                        100L * 1024L to "100 KB",
                                                        1024L * 1024L to "1 MB",
                                                        10L * 1024L * 1024L to "10 MB"
                                                    )
                                                    FlowRow(
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        sizePresets.forEach { (bytes, label) ->
                                                            DuplicateChoicePill(
                                                                label = label,
                                                                selected = config.minSizeBytes == bytes,
                                                                onClick = { config = config.copy(minSizeBytes = bytes) }
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    scanning -> {
                        val p = progress
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = cardBorder,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 24.dp)
                                ) {
                                    Text(
                                        text = p?.phase?.label ?: "Scanning…",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    val frac = p?.fraction
                                    if (frac != null) {
                                        LinearProgressIndicator(
                                            progress = { frac },
                                            color = MaterialTheme.colorScheme.onSurface,
                                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(CircleShape)
                                        )
                                    } else {
                                        LinearProgressIndicator(
                                            color = MaterialTheme.colorScheme.onSurface,
                                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(CircleShape)
                                        )
                                    }
                                    Text(
                                        text = buildString {
                                            if ((p?.scannedFiles ?: 0) > 0) append("${p?.scannedFiles} scanned")
                                            if ((p?.totalCandidates ?: 0) > 0) {
                                                if (isNotEmpty()) append(" · ")
                                                append("${p?.processedCandidates}/${p?.totalCandidates}")
                                            }
                                        }.ifBlank { "Inspecting storage…" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (!p?.detail.isNullOrBlank()) {
                                        Text(
                                            text = p?.detail.orEmpty(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    DuplicateActionPill(
                                        label = "Cancel",
                                        icon = Icons.Default.Cancel,
                                        onClick = { scanJob?.cancel() }
                                    )
                                }
                            }
                        }
                    }

                    errorMessage != null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = errorMessage ?: "Scan failed.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                DuplicateChoicePill(
                                    label = "Retry",
                                    selected = true,
                                    onClick = { startScan() }
                                )
                            }
                        }
                    }

                    !hasResults -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "No matches found",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                summary?.let { s ->
                                    Text(
                                        text = "${s.totalScannedFiles} files scanned",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                DuplicateActionPill(
                                    label = "Adjust Filters",
                                    icon = Icons.Default.Tune,
                                    onClick = { showConfigSheet = true }
                                )
                            }
                        }
                    }

                    else -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // Single horizontal monochrome pill row for smart selection
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (config.mode.isGrouped) {
                                    DuplicateSelectionRule.entries.forEach { rule ->
                                        DuplicateActionPill(
                                            label = rule.label,
                                            icon = Icons.Default.AutoAwesome,
                                            onClick = {
                                                selectedPaths = DuplicateFinderEngine.applySelectionRule(displayedGroups, rule)
                                            }
                                        )
                                    }
                                } else {
                                    DuplicateActionPill(
                                        label = "Select All",
                                        icon = Icons.Default.SelectAll,
                                        onClick = {
                                            selectedPaths = displayedFlatItems.filterNot { it.isReference }.map { it.entry.path }.toSet()
                                        }
                                    )
                                }
                                DuplicateActionPill(
                                    label = "By Path",
                                    icon = Icons.Default.FolderOpen,
                                    onClick = { showPathSelectDialog = true }
                                )
                                DuplicateActionPill(
                                    label = "Invert",
                                    onClick = {
                                        selectedPaths = if (config.mode.isGrouped) {
                                            DuplicateFinderEngine.invertSelection(displayedGroups, selectedPaths)
                                        } else {
                                            displayedFlatItems
                                                .filterNot { it.isReference }
                                                .map { it.entry.path }
                                                .filterNot { it in selectedPaths }
                                                .toSet()
                                        }
                                    }
                                )
                                if (selectedPaths.isNotEmpty()) {
                                    DuplicateActionPill(
                                        label = "Clear",
                                        icon = Icons.Default.Deselect,
                                        onClick = { selectedPaths = emptySet() }
                                    )
                                }
                            }

                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(
                                        start = 14.dp,
                                        end = 14.dp,
                                        top = 4.dp,
                                        bottom = if (selectedPaths.isNotEmpty()) 96.dp else 24.dp
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (config.mode.isGrouped) {
                                        items(displayedGroups, key = { "${it.sha256}_${it.sizeBytes}" }) { group ->
                                            DuplicateGroupCard(
                                                group = group,
                                                selectedPaths = selectedPaths,
                                                dateFormatter = dateFormatter,
                                                cardBorder = cardBorder,
                                                onTogglePath = { path ->
                                                    if (path !in group.referencePaths) {
                                                        selectedPaths = if (path in selectedPaths) selectedPaths - path else selectedPaths + path
                                                    }
                                                },
                                                onCompareImages = if (group.files.count { it.category == FileCategory.IMAGES } >= 2) {
                                                    { compareGroup = group }
                                                } else null,
                                                onOpenEntry = onOpenEntry,
                                                onJumpToFolder = onJumpToFolder
                                            )
                                        }
                                    } else {
                                        items(displayedFlatItems, key = { it.entry.path }) { item ->
                                            KrokietFlatItemRow(
                                                item = item,
                                                checked = item.entry.path in selectedPaths,
                                                dateFormatter = dateFormatter,
                                                cardBorder = cardBorder,
                                                onToggle = {
                                                    if (!item.isReference) {
                                                        val p = item.entry.path
                                                        selectedPaths = if (p in selectedPaths) selectedPaths - p else selectedPaths + p
                                                    }
                                                },
                                                onOpenEntry = onOpenEntry,
                                                onJumpToFolder = onJumpToFolder
                                            )
                                        }
                                    }
                                }
                                HomeFastScrollbar(
                                    listState = listState,
                                    topContentPadding = 4.dp,
                                    bottomContentPadding = 24.dp,
                                    thumbColor = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }

        if (canSwitchModes) DuplicateModeSidebar(
            visible = showModeSidebar,
            activeMode = config.mode,
            allowedModes = effectiveModes,
            enabled = !scanning,
            onSelectMode = { mode ->
                showModeSidebar = false
                if (!scanning && config.mode != mode) {
                    val next = config.copy(mode = mode)
                    config = next
                    selectedPaths = emptySet()
                    if (hasStartedScan) {
                        startScan(next)
                    }
                }
            },
            onClose = { showModeSidebar = false }
        )
    }

    pickerTarget?.let { target ->
        FolderPickerDialog(
            initialPath = rootPath,
            title = when (target) {
                "included" -> "Add Included Folder"
                "reference" -> "Add Reference Folder"
                else -> "Add Excluded Folder"
            },
            onSelect = { chosen ->
                when (target) {
                    "included" -> addOrReplaceIncluded(chosen)
                    "reference" -> if (chosen !in config.referenceDirectories) {
                        config = config.copy(referenceDirectories = config.referenceDirectories + chosen)
                    }
                    "excluded" -> if (chosen !in config.excludedDirectories) {
                        config = config.copy(excludedDirectories = config.excludedDirectories + chosen)
                    }
                }
                pickerTarget = null
            },
            onDismiss = { pickerTarget = null }
        )
    }

    if (showConfigSheet) {
        DuplicateConfigBottomSheet(
            config = config,
            hasStartedScan = hasStartedScan,
            onClearCache = {
                DuplicateFinderEngine.clearPersistentCache(context)
                FileExplorerToolsEngine.invalidateToolScanCache()
                notify("Hash cache cleared")
            },
            onApply = { updated, rescan ->
                config = updated
                showConfigSheet = false
                if (rescan) startScan(updated)
            },
            onDismiss = { showConfigSheet = false }
        )
    }

    compareGroup?.let { group ->
        SideBySideImageCompareDialog(
            group = group,
            selectedPaths = selectedPaths,
            dateFormatter = dateFormatter,
            onToggleSelect = { path ->
                if (path !in group.referencePaths) {
                    selectedPaths = if (path in selectedPaths) selectedPaths - path else selectedPaths + path
                }
            },
            onDismiss = { compareGroup = null }
        )
    }

    if (showPathSelectDialog) {
        SelectByPathDialog(
            onApply = { query, useRegex ->
                showPathSelectDialog = false
                val matched = if (config.mode.isGrouped) {
                    DuplicateFinderEngine.selectByPathFilter(
                        groups = displayedGroups,
                        query = query,
                        useRegex = useRegex,
                        protectAtLeastOnePerGroup = true
                    )
                } else {
                    DuplicateFinderEngine.selectFlatByPathFilter(
                        items = displayedFlatItems,
                        query = query,
                        useRegex = useRegex
                    )
                }
                selectedPaths = selectedPaths + matched
                notify("Selected ${matched.size} matching ${if (matched.size == 1) "file" else "files"}")
            },
            onDismiss = { showPathSelectDialog = false }
        )
    }

    if (showMoveDialog) {
        MoveDuplicatesDialog(
            defaultDest = File(rootPath, "Duplicate_Review").absolutePath,
            count = selectedPaths.size,
            onConfirm = { destPath ->
                showMoveDialog = false
                val targets = selectedPaths.toList()
                scope.launch {
                    busyAction = true
                    val res = withContext(Dispatchers.IO) {
                        DuplicateFinderEngine.moveDuplicatesToFolder(targets, destPath)
                    }
                    busyAction = false
                    if (res.successCount > 0) {
                        FileExplorerToolsEngine.invalidateToolScanCache()
                        pruneResolvedPaths(targets.toSet())
                        onRefreshExplorer?.invoke(res.affectedPaths)
                    }
                    notify(res.message)
                }
            },
            onDismiss = { showMoveDialog = false }
        )
    }

    if (showPermanentDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showPermanentDeleteConfirm = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Delete permanently?") },
            text = {
                Text(
                    "Permanently delete ${selectedPaths.size} selected ${if (selectedPaths.size == 1) "file" else "files"} (${formatBytes(selectedBytes)})? This cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPermanentDeleteConfirm = false
                        val targets = selectedPaths.toList()
                        scope.launch {
                            busyAction = true
                            val res = withContext(Dispatchers.IO) {
                                FileExplorerEngine.deletePathsSuspend(targets)
                            }
                            busyAction = false
                            FileExplorerToolsEngine.invalidateToolScanCache()
                            pruneResolvedPaths(targets.toSet())
                            notify(res.message)
                            onRefreshExplorer?.invoke(res.affectedPaths)
                        }
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermanentDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

private fun modeIconFor(mode: KrokietScanMode): ImageVector = when (mode) {
    KrokietScanMode.DUPLICATES -> Icons.Default.Layers
    KrokietScanMode.SIMILAR_IMAGES -> Icons.Default.PhotoLibrary
    KrokietScanMode.SIMILAR_VIDEOS -> Icons.Default.Videocam
    KrokietScanMode.SAME_MUSIC -> Icons.Default.MusicNote
    KrokietScanMode.BIG_FILES -> Icons.Default.Storage
    KrokietScanMode.EMPTY_FILES -> Icons.Default.InsertDriveFile
    KrokietScanMode.TEMPORARY_FILES -> Icons.Default.DeleteSweep
    KrokietScanMode.BAD_EXTENSIONS -> Icons.Default.Warning
    KrokietScanMode.BROKEN_FILES -> Icons.Default.ErrorOutline
}

private fun categoryIconFor(category: FileCategory): ImageVector = when (category) {
    FileCategory.IMAGES -> Icons.Default.PhotoLibrary
    FileCategory.VIDEOS -> Icons.Default.Videocam
    FileCategory.AUDIO -> Icons.Default.MusicNote
    FileCategory.DOCUMENTS -> Icons.Default.Description
    else -> Icons.Default.InsertDriveFile
}

private fun displayFolderLabel(path: String, rootPath: String): String {
    if (path == rootPath) return "Full Storage"
    val rel = path.removePrefix(rootPath).trimStart('/')
    return rel.ifBlank { File(path).name.ifBlank { path } }
}

@Composable
private fun DuplicateChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun DuplicateActionPill(
    label: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DuplicateSwitchCard(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        onClick = { onCheckedChange(!checked) },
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
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
        }
    }
}

@Composable
private fun FolderScopeList(
    title: String,
    icon: ImageVector,
    paths: List<String>,
    rootPath: String,
    onAddClick: () -> Unit,
    onRemove: (String) -> Unit,
    onMakeReference: ((String) -> Unit)? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = 2.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = if (paths.isEmpty()) title else "$title (${paths.size})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            DuplicateActionPill(
                label = "Add",
                icon = Icons.Default.Add,
                onClick = onAddClick
            )
        }

        paths.forEach { path ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = displayFolderLabel(path, rootPath),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (onMakeReference != null) {
                        IconButton(
                            onClick = { onMakeReference(path) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = "Protect as reference",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    if (onMakeReference == null || paths.size > 1) {
                        IconButton(
                            onClick = { onRemove(path) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Remove folder",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DuplicateGroupCard(
    group: DuplicateGroup,
    selectedPaths: Set<String>,
    dateFormatter: SimpleDateFormat,
    cardBorder: BorderStroke,
    onTogglePath: (String) -> Unit,
    onCompareImages: (() -> Unit)?,
    onOpenEntry: ((FileEntry) -> Unit)?,
    onJumpToFolder: ((String) -> Unit)?
) {
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "${group.files.size} copies",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = group.matchLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onCompareImages != null) {
                        DuplicateActionPill(
                            label = "Compare",
                            onClick = onCompareImages
                        )
                    }
                    Text(
                        text = formatBytes(group.reclaimableBytes),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            group.files.forEachIndexed { idx, file ->
                val isRef = file.path in group.referencePaths
                val checked = file.path in selectedPaths
                val isMedia = file.category == FileCategory.IMAGES || file.category == FileCategory.VIDEOS
                if (idx > 0) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                        modifier = Modifier.padding(start = 32.dp)
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !isRef) { onTogglePath(file.path) }
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isRef) {
                        Icon(
                            Icons.Default.Shield,
                            contentDescription = "Reference",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        Icon(
                            imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                            contentDescription = null,
                            tint = if (checked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .size(42.dp)
                            .clickable(enabled = onOpenEntry != null) { onOpenEntry?.invoke(file) }
                    ) {
                        if (isMedia) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(File(file.path))
                                    .size(96)
                                    .crossfade(false)
                                    .build(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = categoryIconFor(file.category),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = file.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = File(file.path).parent ?: file.path,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${formatBytes(file.sizeBytes)} · ${dateFormatter.format(Date(file.lastModifiedMillis))}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }

                    if (isRef) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface) {
                            Text(
                                text = "REF",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    } else if (idx == 0 && !checked && group.referencePaths.isEmpty()) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                            Text(
                                text = "Keep",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }

                    if (onJumpToFolder != null) {
                        IconButton(onClick = { onJumpToFolder(file.path) }, modifier = Modifier.size(32.dp)) {
                            Icon(
                                Icons.Default.FolderOpen,
                                contentDescription = "Open folder",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KrokietFlatItemRow(
    item: KrokietFlatItem,
    checked: Boolean,
    dateFormatter: SimpleDateFormat,
    cardBorder: BorderStroke,
    onToggle: () -> Unit,
    onOpenEntry: ((FileEntry) -> Unit)?,
    onJumpToFolder: ((String) -> Unit)?
) {
    val context = LocalContext.current
    val file = item.entry
    val isMedia = file.category == FileCategory.IMAGES || file.category == FileCategory.VIDEOS
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !item.isReference, onClick = onToggle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (item.isReference) {
                Icon(
                    Icons.Default.Shield,
                    contentDescription = "Reference",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            } else {
                Icon(
                    imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    contentDescription = null,
                    tint = if (checked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .size(42.dp)
                    .clickable(enabled = onOpenEntry != null) { onOpenEntry?.invoke(file) }
            ) {
                if (isMedia) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(File(file.path))
                            .size(96)
                            .crossfade(false)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = categoryIconFor(file.category),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${formatBytes(file.sizeBytes)} · ${dateFormatter.format(Date(file.lastModifiedMillis))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Text(
                    text = item.badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }

            if (onJumpToFolder != null) {
                IconButton(onClick = { onJumpToFolder(file.path) }, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.FolderOpen,
                        contentDescription = "Open folder",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SideBySideImageCompareDialog(
    group: DuplicateGroup,
    selectedPaths: Set<String>,
    dateFormatter: SimpleDateFormat,
    onToggleSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val images = remember(group) { group.files.filter { it.category == FileCategory.IMAGES } }
    if (images.size < 2) {
        onDismiss()
        return
    }
    var leftIndex by remember(group) { mutableIntStateOf(0) }
    var rightIndex by remember(group) { mutableIntStateOf(1.coerceAtMost(images.lastIndex)) }
    val left = images[leftIndex.coerceIn(0, images.lastIndex)]
    val right = images[rightIndex.coerceIn(0, images.lastIndex)]

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = "Compare (${group.matchLabel})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(left, right).forEach { entry ->
                        val isRef = entry.path in group.referencePaths
                        val isSel = entry.path in selectedPaths
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                            ) {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(File(entry.path))
                                        .size(360)
                                        .crossfade(false)
                                        .build(),
                                    contentDescription = entry.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${formatBytes(entry.sizeBytes)} · ${dateFormatter.format(Date(entry.lastModifiedMillis))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                            Surface(
                                onClick = { if (!isRef) onToggleSelect(entry.path) },
                                enabled = !isRef,
                                shape = CircleShape,
                                color = if (isSel) {
                                    MaterialTheme.colorScheme.inverseSurface
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = if (isSel) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = when {
                                            isRef -> "Protected"
                                            isSel -> "Selected"
                                            else -> "Select"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isSel) {
                                            MaterialTheme.colorScheme.inverseOnSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                if (images.size > 2) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = { leftIndex = (leftIndex + 1) % images.size }) {
                            Text("Next Left (${leftIndex + 1}/${images.size})")
                        }
                        TextButton(onClick = { rightIndex = (rightIndex + 1) % images.size }) {
                            Text("Next Right (${rightIndex + 1}/${images.size})")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text("Done")
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DuplicateConfigBottomSheet(
    config: DuplicateScanConfig,
    hasStartedScan: Boolean,
    onClearCache: () -> Unit,
    onApply: (DuplicateScanConfig, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draftConfig by remember(config) { mutableStateOf(config) }
    var maxSizeMbText by remember(config) {
        mutableStateOf(config.maxSizeBytes?.let { (it / (1024L * 1024L)).toString() }.orEmpty())
    }
    var extensionsText by remember(config) {
        mutableStateOf(config.allowedExtensions.joinToString(", "))
    }
    var excludedPatternsText by remember(config) {
        mutableStateOf(config.excludedNamePatterns.joinToString(", "))
    }

    fun syncDraft(
        next: DuplicateScanConfig = draftConfig,
        nextMaxSizeText: String = maxSizeMbText,
        nextExtensionsText: String = extensionsText,
        nextExcludedText: String = excludedPatternsText
    ) {
        val parsedMax = nextMaxSizeText.trim().toLongOrNull()?.takeIf { it > 0L }?.times(1024L * 1024L)
        val parsedExts = nextExtensionsText.split(',', ';', ' ')
            .map { it.trim().trimStart('.').lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()
        val parsedPatterns = nextExcludedText.split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        draftConfig = next.copy(
            maxSizeBytes = parsedMax,
            allowedExtensions = parsedExts,
            excludedNamePatterns = parsedPatterns
        )
    }

    val mode = draftConfig.mode

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Scan Options",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (mode != KrokietScanMode.EMPTY_FILES) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Minimum Size",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val sizePresets = listOf(
                        0L to "Any",
                        1024L to "1 KB",
                        100L * 1024L to "100 KB",
                        1024L * 1024L to "1 MB",
                        10L * 1024L * 1024L to "10 MB"
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        sizePresets.forEach { (bytes, label) ->
                            DuplicateChoicePill(
                                label = label,
                                selected = draftConfig.minSizeBytes == bytes,
                                onClick = { syncDraft(draftConfig.copy(minSizeBytes = bytes)) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = maxSizeMbText,
                        onValueChange = {
                            val cleaned = it.filter { ch -> ch.isDigit() }
                            maxSizeMbText = cleaned
                            syncDraft(nextMaxSizeText = cleaned)
                        },
                        label = { Text("Max size (MB)") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (mode == KrokietScanMode.DUPLICATES || mode == KrokietScanMode.BIG_FILES) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Category",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val catOptions = listOf(
                        null,
                        FileCategory.IMAGES,
                        FileCategory.VIDEOS,
                        FileCategory.AUDIO,
                        FileCategory.DOCUMENTS,
                        FileCategory.ARCHIVES,
                        FileCategory.APKS
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        catOptions.forEach { cat ->
                            DuplicateChoicePill(
                                label = cat?.label ?: "All",
                                selected = draftConfig.categoryFilter == cat,
                                onClick = { syncDraft(draftConfig.copy(categoryFilter = cat)) }
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Filters",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                OutlinedTextField(
                    value = extensionsText,
                    onValueChange = {
                        extensionsText = it
                        syncDraft(nextExtensionsText = it)
                    },
                    label = { Text("Allowed extensions (e.g. jpg, png, mp4)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = excludedPatternsText,
                    onValueChange = {
                        excludedPatternsText = it
                        syncDraft(nextExcludedText = it)
                    },
                    label = { Text("Exclude patterns (e.g. *cache*, *.tmp)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DuplicateSwitchCard("Scan subfolders", draftConfig.recursive) {
                    syncDraft(draftConfig.copy(recursive = it))
                }
                DuplicateSwitchCard("Include hidden files", draftConfig.includeHidden) {
                    syncDraft(draftConfig.copy(includeHidden = it))
                }
                if (mode == KrokietScanMode.DUPLICATES) {
                    DuplicateSwitchCard("Ignore hardlinks", draftConfig.ignoreHardlinks) {
                        syncDraft(draftConfig.copy(ignoreHardlinks = it))
                    }
                    if (draftConfig.checkMethod == DuplicateCheckMethod.NAME ||
                        draftConfig.checkMethod == DuplicateCheckMethod.SIZE_AND_NAME
                    ) {
                        DuplicateSwitchCard("Case-sensitive names", draftConfig.caseSensitiveName) {
                            syncDraft(draftConfig.copy(caseSensitiveName = it))
                        }
                    }
                }
                if (draftConfig.referenceDirectories.isNotEmpty() && mode.isGrouped) {
                    DuplicateSwitchCard("Reference matches only", draftConfig.onlyGroupsWithReference) {
                        syncDraft(draftConfig.copy(onlyGroupsWithReference = it))
                    }
                }
                DuplicateSwitchCard("Hash cache", draftConfig.usePersistentCache) {
                    syncDraft(draftConfig.copy(usePersistentCache = it))
                }
            }

            Surface(
                onClick = onClearCache,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.height(44.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Clear hash cache",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    onClick = { onApply(draftConfig, false) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (hasStartedScan) "Save" else "Done",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                if (hasStartedScan) {
                    Button(
                        onClick = { onApply(draftConfig, true) },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier
                            .weight(1.3f)
                            .height(48.dp)
                    ) {
                        Text(
                            text = "Apply & Scan",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderPickerDialog(
    initialPath: String,
    title: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var currentDir by remember(initialPath) { mutableStateOf(File(initialPath)) }
    var customPathInput by remember { mutableStateOf("") }
    var showCustomInput by remember { mutableStateOf(false) }

    val subfolders = remember(currentDir) {
        currentDir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase(Locale.ROOT) }
            ?: emptyList()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = currentDir.absolutePath,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                DuplicateActionPill(
                    label = if (showCustomInput) "Browse" else "Path",
                    onClick = { showCustomInput = !showCustomInput }
                )
            }
        },
        text = {
            if (showCustomInput) {
                OutlinedTextField(
                    value = customPathInput,
                    onValueChange = { customPathInput = it },
                    label = { Text("Folder path") },
                    placeholder = { Text("/storage/emulated/0/…") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                ) {
                    val parent = currentDir.parentFile
                    if (parent != null && parent.canRead()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { currentDir = parent }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = "Parent folder", modifier = Modifier.size(18.dp))
                            Text(".. (Up)", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(subfolders, key = { it.absolutePath }) { dir ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { currentDir = dir }
                                    .padding(vertical = 6.dp, horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    dir.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                DuplicateActionPill(
                                    label = "Select",
                                    onClick = { onSelect(dir.absolutePath) }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val target = if (showCustomInput) customPathInput.trim() else currentDir.absolutePath
                    if (target.isNotEmpty()) onSelect(target)
                },
                enabled = !showCustomInput || customPathInput.trim().isNotEmpty(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text(if (showCustomInput) "Add" else "Select Folder")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun SelectByPathDialog(onApply: (String, Boolean) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var useRegex by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Select by path", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Substring, *wildcard*, or regex") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                DuplicateSwitchCard("Regular expression", useRegex) { useRegex = it }
            }
        },
        confirmButton = {
            Button(
                onClick = { onApply(query, useRegex) },
                enabled = query.trim().isNotEmpty(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text("Select")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun MoveDuplicatesDialog(defaultDest: String, count: Int, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var dest by remember { mutableStateOf(defaultDest) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Move $count items", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
        text = {
            OutlinedTextField(
                value = dest,
                onValueChange = { dest = it },
                label = { Text("Destination folder") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(dest.trim()) },
                enabled = dest.trim().isNotEmpty(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text("Move")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun DuplicateModeSidebar(
    visible: Boolean,
    activeMode: KrokietScanMode,
    allowedModes: List<KrokietScanMode>,
    enabled: Boolean,
    onSelectMode: (KrokietScanMode) -> Unit,
    onClose: () -> Unit
) {
    val allowedSet = remember(allowedModes) { allowedModes.toSet() }
    val sections = remember(allowedSet) {
        listOf(
            listOf(
                Triple(KrokietScanMode.DUPLICATES, "Duplicates", Icons.Default.Layers),
                Triple(KrokietScanMode.SIMILAR_IMAGES, "Similar Images", Icons.Default.PhotoLibrary),
                Triple(KrokietScanMode.SIMILAR_VIDEOS, "Similar Videos", Icons.Default.Videocam),
                Triple(KrokietScanMode.SAME_MUSIC, "Same Music", Icons.Default.MusicNote)
            ),
            listOf(
                Triple(KrokietScanMode.BIG_FILES, "Big Files", Icons.Default.Storage),
                Triple(KrokietScanMode.EMPTY_FILES, "Empty Files", Icons.Default.InsertDriveFile),
                Triple(KrokietScanMode.TEMPORARY_FILES, "Temp Files", Icons.Default.DeleteSweep)
            ),
            listOf(
                Triple(KrokietScanMode.BAD_EXTENSIONS, "Bad Extensions", Icons.Default.Warning),
                Triple(KrokietScanMode.BROKEN_FILES, "Broken Files", Icons.Default.ErrorOutline)
            )
        ).map { section -> section.filter { it.first in allowedSet } }
            .filter { it.isNotEmpty() }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(200)),
        exit = fadeOut(animationSpec = tween(180)),
        modifier = Modifier
            .fillMaxSize()
            .zIndex(200f)
    ) {
        BackHandler(enabled = visible) { onClose() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClose() }
                .testTag("duplicate_sidebar_scrim")
        ) {
            Surface(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(304.dp)
                    .animateEnterExit(
                        enter = slideInHorizontally(
                            initialOffsetX = { -it },
                            animationSpec = spring(
                                dampingRatio = 0.88f,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ),
                        exit = slideOutHorizontally(
                            targetOffsetX = { -it },
                            animationSpec = tween(180, easing = FastOutSlowInEasing)
                        )
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { /* Keep taps inside drawer from dismissing */ }
                    .testTag("duplicate_sidebar"),
                shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 8.dp,
                shadowElevation = 16.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 18.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Scan Modes",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onClose) {
                            Icon(Icons.Default.Close, contentDescription = "Close sidebar")
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    Spacer(Modifier.height(10.dp))

                    sections.forEachIndexed { sectionIndex, group ->
                        if (sectionIndex > 0) {
                            Spacer(Modifier.height(6.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            Spacer(Modifier.height(6.dp))
                        }
                        group.forEach { (mode, label, icon) ->
                            val selected = activeMode == mode
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                    .clickable(enabled = enabled) { onSelectMode(mode) }
                                    .testTag("duplicate_sidebar_${mode.name.lowercase(Locale.ROOT)}")
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

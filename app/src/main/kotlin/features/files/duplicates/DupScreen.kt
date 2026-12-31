package com.amresalehin.emre.files.duplicates

import com.amresalehin.emre.core.ui.EmreTextField
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Warning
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
import androidx.compose.material3.ripple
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.size.Precision
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emre.files.explorer.DuplicateGroup
import com.amresalehin.emre.files.explorer.FileCategory
import com.amresalehin.emre.files.explorer.FileEntry
import com.amresalehin.emre.files.explorer.FileExplorerEngine
import com.amresalehin.emre.files.explorer.FileExplorerToolsEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.amresalehin.emre.core.media.formatBytes
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.files.explorer.FileToolFloatingTopBar
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.files.explorer.fastScrollInitialLabel
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.files.converter.*
import com.amresalehin.emre.files.disktree.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable

@OptIn(ExperimentalMaterial3Api::class)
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
    allowedModes: List<CleanupScanMode> = listOf(CleanupScanMode.DUPLICATES),
    initialMode: CleanupScanMode = allowedModes.firstOrNull() ?: CleanupScanMode.DUPLICATES,
    screenTestTag: String = "files_tool_screen_duplicates"
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dateFormatter = remember { SimpleDateFormat("d MMM yyyy", Locale.ENGLISH) }
    val listState = rememberLazyListState()

    val effectiveModes = remember(allowedModes) {
        allowedModes.ifEmpty { listOf(CleanupScanMode.DUPLICATES) }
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
    var flatItems by remember(rootPath, resolvedInitialMode) { mutableStateOf<List<CleanupFlatItem>>(emptyList()) }
    var selectedPaths by remember(rootPath, resolvedInitialMode) { mutableStateOf<Set<String>>(emptySet()) }
    var errorMessage by remember(rootPath, resolvedInitialMode) { mutableStateOf<String?>(null) }

    var showConfigSheet by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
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
        val appCtx = context.applicationContext
        scanJob = DupScanBgScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    DuplicateFinderEngine.scan(
                        context = appCtx,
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
        if (config.mode != CleanupScanMode.EMPTY_FILES && config.minSizeBytes != 1024L) count++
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
                        IconButton(
                            onClick = { showConfigSheet = true },
                            enabled = !scanning && !busyAction,
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("duplicate_options_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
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
                                                { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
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
                                    imageVector = Icons.Outlined.Refresh,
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
                if (hasStartedScan && !scanning && hasResults && selectedPaths.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 6.dp,
                            shadowElevation = 10.dp,
                            border = cardBorder,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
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
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }

                                if (config.mode == CleanupScanMode.BAD_EXTENSIONS) {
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
                                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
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
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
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
                                            imageVector = Icons.Outlined.MoreVert,
                                            contentDescription = "More actions",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = showMoreActionsMenu,
                                        onDismissRequest = { showMoreActionsMenu = false }
                                    ) {
                                        if (config.mode == CleanupScanMode.BAD_EXTENSIONS) {
                                            DropdownMenuItem(
                                                text = { Text("Move to Bin") },
                                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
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
                                            leadingIcon = { Icon(Icons.Outlined.DeleteForever, contentDescription = null) },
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
                                        if (hasStartedScan && config.mode == CleanupScanMode.DUPLICATES) {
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
                } else if (canSwitchModes || (!hasStartedScan && !scanning)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!hasStartedScan && !scanning) {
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
                                Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Start Scan",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        if (canSwitchModes) {
                            ScanModeBottomNavigationBar(
                                modes = effectiveModes,
                                activeMode = config.mode,
                                enabled = !scanning && !busyAction,
                                onSelectMode = { mode ->
                                    if (!scanning && config.mode != mode) {
                                        val next = config.copy(mode = mode)
                                        config = next
                                        selectedPaths = emptySet()
                                        if (hasStartedScan) {
                                            startScan(next)
                                        }
                                    }
                                }
                            )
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
                val dupHaptic = LocalHapticFeedback.current
                val dupPullRefreshState = rememberPullToRefreshState()
                PullToRefreshBox(
                    isRefreshing = scanning,
                    onRefresh = {
                        dupHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (!scanning && !busyAction) startScan()
                    },
                    modifier = Modifier.fillMaxSize(),
                    state = dupPullRefreshState,
                    indicator = {}
                ) {
                when {
                    !hasStartedScan && !scanning -> {
                        LazyColumn(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 96.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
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

                                        FileToolScrollableChoicePillRow(
                                            options = quickFolders,
                                            selectedOption = quickFolders.firstOrNull { (_, folderPath) ->
                                                config.includedDirectories == listOf(folderPath)
                                            },
                                            labelFor = { it.first },
                                            onSelect = { (_, folderPath) ->
                                                config = config.copy(includedDirectories = listOf(folderPath))
                                            }
                                        )

                                        FolderScopeList(
                                            title = "Included",
                                            icon = Icons.Outlined.Folder,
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
                                                    CleanupScanMode.DUPLICATES -> "Matching"
                                                    CleanupScanMode.SIMILAR_IMAGES,
                                                    CleanupScanMode.SIMILAR_VIDEOS -> "Similarity"
                                                    CleanupScanMode.BIG_FILES -> "Limit"
                                                    else -> "Filters"
                                                },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.padding(start = 2.dp)
                                            )
                                            DuplicateActionPill(
                                                label = if (activeFilterCount > 0) "Options · $activeFilterCount" else "Options",
                                                icon = Icons.Outlined.Tune,
                                                onClick = { showConfigSheet = true }
                                            )
                                        }

                                        when (config.mode) {
                                            CleanupScanMode.DUPLICATES -> {
                                                Text(
                                                    text = "Method",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(start = 2.dp)
                                                )
                                                FileToolScrollableChoicePillRow(
                                                    options = DuplicateCheckMethod.entries,
                                                    selectedOption = config.checkMethod,
                                                    labelFor = { it.label },
                                                    onSelect = { config = config.copy(checkMethod = it) }
                                                )
                                                if (config.checkMethod == DuplicateCheckMethod.HASH) {
                                                    Text(
                                                        text = "Hash",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(start = 2.dp, top = 2.dp)
                                                    )
                                                    FileToolScrollableChoicePillRow(
                                                        options = DuplicateHashAlgorithm.entries,
                                                        selectedOption = config.hashAlgorithm,
                                                        labelFor = { it.label },
                                                        onSelect = { config = config.copy(hashAlgorithm = it) }
                                                    )
                                                }
                                            }
                                            CleanupScanMode.SIMILAR_IMAGES -> {
                                                Text(
                                                    text = "Algorithm",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(start = 2.dp)
                                                )
                                                FileToolScrollableChoicePillRow(
                                                    options = ImageHashAlgorithm.entries,
                                                    selectedOption = config.imageHashAlgorithm,
                                                    labelFor = { it.label },
                                                    onSelect = { config = config.copy(imageHashAlgorithm = it) }
                                                )
                                                Text(
                                                    text = "Threshold",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(start = 2.dp, top = 2.dp)
                                                )
                                                FileToolScrollableChoicePillRow(
                                                    options = ImageSimilarityPreset.entries,
                                                    selectedOption = config.imageSimilarityPreset,
                                                    labelFor = { it.label },
                                                    onSelect = { config = config.copy(imageSimilarityPreset = it) }
                                                )
                                            }
                                            CleanupScanMode.SIMILAR_VIDEOS -> {
                                                Text(
                                                    text = "Threshold",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(start = 2.dp)
                                                )
                                                FileToolScrollableChoicePillRow(
                                                    options = ImageSimilarityPreset.entries,
                                                    selectedOption = config.imageSimilarityPreset,
                                                    labelFor = { it.label },
                                                    onSelect = { config = config.copy(imageSimilarityPreset = it) }
                                                )
                                            }
                                            CleanupScanMode.BIG_FILES -> {
                                                FileToolScrollableChoicePillRow(
                                                    options = listOf(50, 100, 250, 500),
                                                    selectedOption = config.bigFilesLimit,
                                                    labelFor = { "Top $it" },
                                                    onSelect = { config = config.copy(bigFilesLimit = it) }
                                                )
                                            }
                                            else -> {
                                                if (config.mode != CleanupScanMode.EMPTY_FILES) {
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
                                                    FileToolScrollableChoicePillRow(
                                                        options = sizePresets,
                                                        selectedOption = sizePresets.firstOrNull { it.first == config.minSizeBytes },
                                                        labelFor = { it.second },
                                                        onSelect = { (bytes, _) -> config = config.copy(minSizeBytes = bytes) }
                                                    )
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
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                                            Icons.Outlined.Check,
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
                                    icon = Icons.Outlined.Tune,
                                    onClick = { showConfigSheet = true }
                                )
                            }
                        }
                    }

                    else -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // Single horizontal monochrome pill row for smart selection
                            CenteredScrollablePillRow(
                                spacing = 8.dp,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                if (config.mode.isGrouped) {
                                    DuplicateSelectionRule.entries.forEach { rule ->
                                        DuplicateActionPill(
                                            label = rule.label,
                                            icon = Icons.Outlined.AutoAwesome,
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
                                    flingBehavior = rememberGalleryFlingBehavior(),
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
                                            CleanupFlatItemRow(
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
                                val resultPreviewSections = remember(displayedGroups, displayedFlatItems, config.mode, sortOption) {
                                    val result = ArrayList<FastScrollSection>()
                                    var lastLabel: String? = null
                                    if (config.mode.isGrouped) {
                                        displayedGroups.forEachIndexed { idx, group ->
                                            val label = when (sortOption) {
                                                DuplicateSortOption.RECLAIMABLE_DESC -> formatBytes(group.reclaimableBytes)
                                                DuplicateSortOption.SIZE_DESC -> formatBytes(group.sizeBytes)
                                                DuplicateSortOption.COUNT_DESC -> "${group.files.size} copies"
                                                DuplicateSortOption.NAME_ASC -> fastScrollInitialLabel(
                                                    group.files.minOfOrNull { it.name }.orEmpty()
                                                )
                                                DuplicateSortOption.NEWEST_DESC -> {
                                                    val ts = group.files.maxOfOrNull { it.lastModifiedMillis } ?: 0L
                                                    if (ts > 0L) dateFormatter.format(Date(ts)) else ""
                                                }
                                                DuplicateSortOption.OLDEST_ASC -> {
                                                    val ts = group.files.minOfOrNull { it.lastModifiedMillis } ?: 0L
                                                    if (ts > 0L) dateFormatter.format(Date(ts)) else ""
                                                }
                                            }
                                            if (label.isNotEmpty() && label != lastLabel) {
                                                result += FastScrollSection(itemIndex = idx, label = label)
                                                lastLabel = label
                                            }
                                        }
                                    } else {
                                        displayedFlatItems.forEachIndexed { idx, item ->
                                            val label = if (config.mode == CleanupScanMode.BIG_FILES) {
                                                formatBytes(item.entry.sizeBytes)
                                            } else {
                                                fastScrollInitialLabel(item.entry.name)
                                            }
                                            if (label.isNotEmpty() && label != lastLabel) {
                                                result += FastScrollSection(itemIndex = idx, label = label)
                                                lastLabel = label
                                            }
                                        }
                                    }
                                    result
                                }
                                HomeFastScrollbar(
                                    listState = listState,
                                    topContentPadding = 4.dp,
                                    bottomContentPadding = 24.dp,
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    previewSections = resultPreviewSections
                                )
                            }
                        }
                    }
                }
                }
            }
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

private fun modeIconFor(mode: CleanupScanMode): ImageVector = when (mode) {
    CleanupScanMode.DUPLICATES -> Icons.Default.Layers
    CleanupScanMode.SIMILAR_IMAGES -> Icons.Default.PhotoLibrary
    CleanupScanMode.SIMILAR_VIDEOS -> Icons.Default.Videocam
    CleanupScanMode.SAME_MUSIC -> Icons.Default.MusicNote
    CleanupScanMode.BIG_FILES -> Icons.Default.Storage
    CleanupScanMode.EMPTY_FILES -> Icons.Default.InsertDriveFile
    CleanupScanMode.TEMPORARY_FILES -> Icons.Default.DeleteSweep
    CleanupScanMode.BAD_EXTENSIONS -> Icons.Outlined.Warning
    CleanupScanMode.BROKEN_FILES -> Icons.Default.ErrorOutline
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
            softWrap = false,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp).basicMarquee(iterations = Int.MAX_VALUE)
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
        border = null
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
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
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                icon = Icons.Outlined.Add,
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
                        softWrap = false,
                        modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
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
                                imageVector = Icons.Outlined.Close,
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

@OptIn(ExperimentalFoundationApi::class)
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
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp).basicMarquee(iterations = Int.MAX_VALUE)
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
                        .combinedClickable(
                            enabled = !isRef,
                            onClick = { onTogglePath(file.path) },
                            onLongClick = { onTogglePath(file.path) }
                        )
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
                                    .precision(Precision.INEXACT)
                                    .memoryCacheKey("dup_thumb:${file.path}:96")
                                    .diskCacheKey("dup_thumb:${file.path}:96")
                                    .allowRgb565(true)
                                    .allowHardware(true)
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
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Text(
                            text = File(file.path).parent ?: file.path,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Text(
                            text = "${formatBytes(file.sizeBytes)} · ${dateFormatter.format(Date(file.lastModifiedMillis))}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CleanupFlatItemRow(
    item: CleanupFlatItem,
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
            .combinedClickable(
                enabled = !item.isReference,
                onClick = onToggle,
                onLongClick = onToggle
            )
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
                            .precision(Precision.INEXACT)
                            .memoryCacheKey("dup_thumb:${file.path}:96")
                            .diskCacheKey("dup_thumb:${file.path}:96")
                            .allowRgb565(true)
                            .allowHardware(true)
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
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    text = item.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    text = "${formatBytes(file.sizeBytes)} · ${dateFormatter.format(Date(file.lastModifiedMillis))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                                        .precision(Precision.INEXACT)
                                        .memoryCacheKey("dup_thumb:${entry.path}:360")
                                        .diskCacheKey("dup_thumb:${entry.path}:360")
                                        .allowRgb565(true)
                                        .allowHardware(true)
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
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            Text(
                                text = "${formatBytes(entry.sizeBytes)} · ${dateFormatter.format(Date(entry.lastModifiedMillis))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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

@OptIn(ExperimentalMaterial3Api::class)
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

            if (mode != CleanupScanMode.EMPTY_FILES) {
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
                    FileToolScrollableChoicePillRow(
                        options = sizePresets,
                        selectedOption = sizePresets.firstOrNull { it.first == draftConfig.minSizeBytes },
                        labelFor = { it.second },
                        onSelect = { (bytes, _) -> syncDraft(draftConfig.copy(minSizeBytes = bytes)) }
                    )
                    EmreTextField(
                        value = maxSizeMbText,
                        onValueChange = {
                            val cleaned = it.filter { ch -> ch.isDigit() }
                            maxSizeMbText = cleaned
                            syncDraft(nextMaxSizeText = cleaned)
                        },
                        label = { Text("Max size (MB)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (mode == CleanupScanMode.DUPLICATES || mode == CleanupScanMode.BIG_FILES) {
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
                    FileToolScrollableChoicePillRow(
                        options = catOptions,
                        selectedOption = draftConfig.categoryFilter,
                        labelFor = { it?.label ?: "All" },
                        onSelect = { cat -> syncDraft(draftConfig.copy(categoryFilter = cat)) }
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Filters",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                EmreTextField(
                    value = extensionsText,
                    onValueChange = {
                        extensionsText = it
                        syncDraft(nextExtensionsText = it)
                    },
                    label = { Text("Allowed extensions (e.g. jpg, png, mp4)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = excludedPatternsText,
                    onValueChange = {
                        excludedPatternsText = it
                        syncDraft(nextExcludedText = it)
                    },
                    label = { Text("Exclude patterns (e.g. *cache*, *.tmp)") },
                    singleLine = true,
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
                if (mode == CleanupScanMode.DUPLICATES) {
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
                        imageVector = Icons.Outlined.DeleteOutline,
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
internal fun FolderPickerDialog(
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
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                EmreTextField(
                    value = customPathInput,
                    onValueChange = { customPathInput = it },
                    label = { Text("Folder path") },
                    placeholder = { Text("/storage/emulated/0/…") },
                    singleLine = true,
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
                    LazyColumn(modifier = Modifier.fillMaxWidth(), flingBehavior = rememberGalleryFlingBehavior()) {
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
                                    Icons.Outlined.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    dir.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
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
                EmreTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Substring, *wildcard*, or regex") },
                    singleLine = true,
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
            EmreTextField(
                value = dest,
                onValueChange = { dest = it },
                label = { Text("Destination folder") },
                singleLine = true,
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

private fun shortLabelFor(mode: CleanupScanMode): String = when (mode) {
    CleanupScanMode.DUPLICATES -> "Duplicates"
    CleanupScanMode.SIMILAR_IMAGES -> "Images"
    CleanupScanMode.SIMILAR_VIDEOS -> "Videos"
    CleanupScanMode.SAME_MUSIC -> "Music"
    CleanupScanMode.BIG_FILES -> "Big"
    CleanupScanMode.EMPTY_FILES -> "Empty"
    CleanupScanMode.TEMPORARY_FILES -> "Temp"
    CleanupScanMode.BAD_EXTENSIONS -> "Bad Ext"
    CleanupScanMode.BROKEN_FILES -> "Broken"
}

@Composable
private fun ScanModeBottomNavigationBar(
    modes: List<CleanupScanMode>,
    activeMode: CleanupScanMode,
    enabled: Boolean,
    onSelectMode: (CleanupScanMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val activePillWidth = if (modes.size >= 5) 44.dp else 52.dp
    val inactivePillWidth = if (modes.size >= 5) 32.dp else 36.dp

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("scan_mode_bottom_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            modes.forEach { mode ->
                val selected = activeMode == mode
                val label = shortLabelFor(mode)
                val icon = modeIconFor(mode)
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessHigh
                    ),
                    label = "scan_mode_nav_item_press"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            enabled = enabled,
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 32.dp),
                            onClick = { onSelectMode(mode) }
                        )
                        .padding(vertical = 4.dp)
                        .testTag("scan_mode_nav_${mode.name.lowercase(Locale.ROOT)}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (selected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                Color.Transparent
                            },
                            modifier = Modifier
                                .height(30.dp)
                                .width(if (selected) activePillWidth else inactivePillWidth)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = mode.label,
                                    tint = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }
        }
    }
}

private val DupScanBgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

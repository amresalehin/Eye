package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    onMessage: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dateFormatter = remember { SimpleDateFormat("d MMM yyyy", Locale.ENGLISH) }
    val listState = rememberLazyListState()

    var config by remember(rootPath, showHidden) {
        mutableStateOf(
            DuplicateScanConfig(
                includedDirectories = listOf(rootPath),
                includeHidden = showHidden
            )
        )
    }
    var sortOption by remember { mutableStateOf(DuplicateSortOption.RECLAIMABLE_DESC) }
    var searchQuery by remember { mutableStateOf("") }

    var hasStartedScan by remember(rootPath) { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var busyAction by remember { mutableStateOf(false) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<DuplicateScanProgress?>(null) }
    var summary by remember(rootPath) { mutableStateOf<DuplicateScanSummary?>(null) }
    var groups by remember(rootPath) { mutableStateOf<List<DuplicateGroup>>(emptyList()) }
    var flatItems by remember(rootPath) { mutableStateOf<List<KrokietFlatItem>>(emptyList()) }
    var selectedPaths by remember(rootPath) { mutableStateOf<Set<String>>(emptySet()) }
    var errorMessage by remember(rootPath) { mutableStateOf<String?>(null) }

    var showConfigSheet by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showMoreActionsMenu by remember { mutableStateOf(false) }
    var showPathSelectDialog by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showPermanentDeleteConfirm by remember { mutableStateOf(false) }
    var compareGroup by remember { mutableStateOf<DuplicateGroup?>(null) }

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

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("files_tool_screen_duplicates"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = "Duplicate Finder",
                subtitle = when {
                    scanning -> progress?.phase?.label ?: "Scanning…"
                    !hasStartedScan -> "${config.mode.label} · ${config.includedDirectories.size} ${if (config.includedDirectories.size == 1) "folder" else "folders"}"
                    config.mode.isGrouped -> "${groups.size} groups · ${formatBytes(totalReclaimable)} reclaimable"
                    else -> "${flatItems.size} items · ${formatBytes(totalReclaimable)}"
                },
                onBack = {
                    scanJob?.cancel()
                    onBack()
                },
                actions = {
                    IconButton(
                        onClick = { showConfigSheet = true },
                        enabled = !scanning && !busyAction
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "Configure scan")
                    }
                    if (hasStartedScan && config.mode.isGrouped && groups.isNotEmpty()) {
                        Box {
                            IconButton(
                                onClick = { showSortMenu = true },
                                enabled = !scanning && !busyAction
                            ) {
                                Icon(Icons.Default.SwapVert, contentDescription = "Sort groups")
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
                    IconButton(
                        onClick = {
                            FileExplorerToolsEngine.invalidateToolScanCache()
                            startScan()
                        },
                        enabled = !scanning && !busyAction
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Rescan")
                    }
                }
            )
        },
        bottomBar = {
            if (hasStartedScan && !scanning && hasResults) {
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
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${selectedPaths.size} selected",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (selectedBytes > 0L) formatBytes(selectedBytes) else "Select items to act on",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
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
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                    )
                                ) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Fix Ext")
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
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                    )
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Bin")
                                }
                            }

                            Box {
                                IconButton(
                                    onClick = { showMoreActionsMenu = true },
                                    enabled = !busyAction
                                ) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "More actions")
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
                                    if (config.mode == KrokietScanMode.DUPLICATES) {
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Krokiet Top Mode Strip (all 9 modes)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KrokietScanMode.entries.forEach { mode ->
                    val selected = config.mode == mode
                    Surface(
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.inverseSurface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        onClick = {
                            if (!scanning && config.mode != mode) {
                                val next = config.copy(mode = mode)
                                config = next
                                selectedPaths = emptySet()
                                if (hasStartedScan) {
                                    startScan(next)
                                }
                            }
                        }
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.inverseOnSurface
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Sub-method quick pills for Duplicates mode (Hash / Name / Size / Size+Name)
            if (config.mode == KrokietScanMode.DUPLICATES) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DuplicateCheckMethod.entries.forEach { method ->
                        FilterChip(
                            selected = config.checkMethod == method,
                            onClick = {
                                if (!scanning && config.checkMethod != method) {
                                    val next = config.copy(checkMethod = method)
                                    config = next
                                    if (hasStartedScan) startScan(next)
                                }
                            },
                            label = { Text(method.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    !hasStartedScan && !scanning -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "Scan Profile",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    DuplicateConfigRow("Mode", config.mode.label)
                                    when (config.mode) {
                                        KrokietScanMode.DUPLICATES -> {
                                            val detail = if (config.checkMethod == DuplicateCheckMethod.HASH) {
                                                "${config.checkMethod.label} (${config.hashAlgorithm.label})"
                                            } else config.checkMethod.label
                                            DuplicateConfigRow("Method", detail)
                                        }
                                        KrokietScanMode.SIMILAR_IMAGES -> {
                                            DuplicateConfigRow("Perceptual", "${config.imageHashAlgorithm.label} · ${config.imageSimilarityPreset.label}")
                                        }
                                        KrokietScanMode.SIMILAR_VIDEOS -> {
                                            DuplicateConfigRow("Threshold", config.imageSimilarityPreset.label)
                                        }
                                        KrokietScanMode.BIG_FILES -> {
                                            DuplicateConfigRow("Limit", "Top ${config.bigFilesLimit} files")
                                        }
                                        else -> Unit
                                    }
                                    DuplicateConfigRow(
                                        "Included",
                                        config.includedDirectories.joinToString(", ") { File(it).name.ifBlank { it } }
                                    )
                                    if (config.referenceDirectories.isNotEmpty()) {
                                        DuplicateConfigRow("Reference", "${config.referenceDirectories.size} protected")
                                    }
                                    if (config.excludedDirectories.isNotEmpty()) {
                                        DuplicateConfigRow("Excluded", "${config.excludedDirectories.size} folders")
                                    }
                                    if (config.mode != KrokietScanMode.EMPTY_FILES) {
                                        DuplicateConfigRow(
                                            "Size",
                                            buildString {
                                                append("≥ ${formatBytes(config.minSizeBytes)}")
                                                config.maxSizeBytes?.let { append(" · ≤ ${formatBytes(it)}") }
                                            }
                                        )
                                    }
                                    if (config.allowedExtensions.isNotEmpty() || config.categoryFilter != null) {
                                        DuplicateConfigRow(
                                            "Filter",
                                            config.categoryFilter?.label ?: config.allowedExtensions.joinToString(", ")
                                        )
                                    }
                                    DuplicateConfigRow(
                                        "Engine",
                                        buildList {
                                            add("${com.amresalehin.emregallery.files.FastHashPrimitives.workerCount()} parallel threads")
                                            if (config.usePersistentCache) add("Bulk RAM cache")
                                            if (config.ignoreHardlinks) add("Ignore hardlinks")
                                        }.joinToString(" · ")
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { showConfigSheet = true },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Configure")
                                }
                                Button(
                                    onClick = { startScan() },
                                    modifier = Modifier.weight(1.4f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                    )
                                ) {
                                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Start Scan")
                                }
                            }
                        }
                    }
                    scanning -> {
                        val p = progress
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = p?.phase?.label ?: "Scanning…",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val frac = p?.fraction
                                if (frac != null) {
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier
                                            .fillMaxWidth(0.8f)
                                            .height(6.dp)
                                            .clip(CircleShape)
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth(0.8f)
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
                                OutlinedButton(onClick = { scanJob?.cancel() }) {
                                    Icon(Icons.Default.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Cancel")
                                }
                            }
                        }
                    }
                    errorMessage != null -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(40.dp))
                                Text(errorMessage ?: "Scan failed.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                FilledTonalButton(onClick = { startScan() }) { Text("Retry") }
                            }
                        }
                    }
                    !hasResults -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(40.dp))
                                Text("No matches found", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                summary?.let { s ->
                                    Text(
                                        text = "${s.totalScannedFiles} files scanned in ${s.elapsedMillis} ms (${s.workerThreads} threads)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(onClick = { showConfigSheet = true }) { Text("Adjust Filters") }
                            }
                        }
                    }
                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp)
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("Filter results by name or path…") },
                                singleLine = true,
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                trailingIcon = if (searchQuery.isNotEmpty()) {
                                    {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(Icons.Default.Clear, contentDescription = "Clear filter", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                } else null,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp)
                            )

                            // Smart Selection Toolbar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(bottom = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (config.mode.isGrouped) {
                                    DuplicateSelectionRule.entries.forEach { rule ->
                                        AssistChip(
                                            onClick = {
                                                selectedPaths = DuplicateFinderEngine.applySelectionRule(displayedGroups, rule)
                                            },
                                            label = { Text(rule.label, style = MaterialTheme.typography.labelSmall) },
                                            leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp)) }
                                        )
                                    }
                                } else {
                                    AssistChip(
                                        onClick = {
                                            selectedPaths = displayedFlatItems.filterNot { it.isReference }.map { it.entry.path }.toSet()
                                        },
                                        label = { Text("Select All", style = MaterialTheme.typography.labelSmall) },
                                        leadingIcon = { Icon(Icons.Default.SelectAll, contentDescription = null, modifier = Modifier.size(14.dp)) }
                                    )
                                }
                                AssistChip(
                                    onClick = { showPathSelectDialog = true },
                                    label = { Text("By Path…", style = MaterialTheme.typography.labelSmall) },
                                    leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp)) }
                                )
                                AssistChip(
                                    onClick = {
                                        selectedPaths = if (config.mode.isGrouped) {
                                            DuplicateFinderEngine.invertSelection(displayedGroups, selectedPaths)
                                        } else {
                                            displayedFlatItems.filterNot { it.isReference }.map { it.entry.path }.filterNot { it in selectedPaths }.toSet()
                                        }
                                    },
                                    label = { Text("Invert", style = MaterialTheme.typography.labelSmall) }
                                )
                                if (selectedPaths.isNotEmpty()) {
                                    AssistChip(
                                        onClick = { selectedPaths = emptySet() },
                                        label = { Text("Clear", style = MaterialTheme.typography.labelSmall) },
                                        leadingIcon = { Icon(Icons.Default.Deselect, contentDescription = null, modifier = Modifier.size(14.dp)) }
                                    )
                                }
                            }

                            // Engine telemetry strip
                            summary?.let { s ->
                                Text(
                                    text = buildString {
                                        append("${s.totalScannedFiles} scanned · ${s.elapsedMillis} ms · ${s.workerThreads}T")
                                        if (s.prehashEliminated > 0) append(" · ${s.prehashEliminated} prehash-skipped")
                                        if (s.cacheHits > 0) append(" · ${s.cacheHits} cached")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 8.dp)
                                )
                            }

                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(bottom = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (config.mode.isGrouped) {
                                        items(displayedGroups, key = { "${it.sha256}_${it.sizeBytes}" }) { group ->
                                            DuplicateGroupCard(
                                                group = group,
                                                selectedPaths = selectedPaths,
                                                dateFormatter = dateFormatter,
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
                                    bottomContentPadding = 16.dp,
                                    thumbColor = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showConfigSheet) {
        DuplicateConfigBottomSheet(
            rootPath = rootPath,
            config = config,
            onClearCache = {
                DuplicateFinderEngine.clearPersistentCache(context)
                FileExplorerToolsEngine.invalidateToolScanCache()
                notify("Duplicate hash cache cleared")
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
            title = { Text("Delete permanently?") },
            text = {
                Text(
                    "Permanently delete ${selectedPaths.size} selected ${if (selectedPaths.size == 1) "file" else "files"} (${formatBytes(selectedBytes)})? This bypasses the Recycle Bin and cannot be undone."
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
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete Permanently")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermanentDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun DuplicateGroupCard(
    group: DuplicateGroup,
    selectedPaths: Set<String>,
    dateFormatter: SimpleDateFormat,
    onTogglePath: (String) -> Unit,
    onCompareImages: (() -> Unit)?,
    onOpenEntry: ((FileEntry) -> Unit)?,
    onJumpToFolder: ((String) -> Unit)?
) {
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "${group.files.size} copies",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = group.matchLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onCompareImages != null) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onCompareImages
                        ) {
                            Text(
                                text = "Compare",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        text = "Save ${formatBytes(group.reclaimableBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            group.files.forEachIndexed { idx, file ->
                val isRef = file.path in group.referencePaths
                val checked = file.path in selectedPaths
                val isMedia = file.category == FileCategory.IMAGES || file.category == FileCategory.VIDEOS
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !isRef) { onTogglePath(file.path) }
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isRef) {
                        Icon(Icons.Default.Shield, contentDescription = "Reference", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                    } else {
                        Icon(
                            imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                            contentDescription = null,
                            tint = if (checked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .size(40.dp)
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
                                Icon(Icons.Default.InsertDriveFile, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                            }
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(File(file.path).parent ?: file.path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${formatBytes(file.sizeBytes)} · ${dateFormatter.format(Date(file.lastModifiedMillis))}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }

                    if (isRef) {
                        Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.inverseSurface) {
                            Text("REF", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    } else if (idx == 0 && !checked && group.referencePaths.isEmpty()) {
                        Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                            Text("Keep", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    }

                    if (onJumpToFolder != null) {
                        IconButton(onClick = { onJumpToFolder(file.path) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.FolderOpen, contentDescription = "Open folder", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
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
    onToggle: () -> Unit,
    onOpenEntry: ((FileEntry) -> Unit)?,
    onJumpToFolder: ((String) -> Unit)?
) {
    val context = LocalContext.current
    val file = item.entry
    val isMedia = file.category == FileCategory.IMAGES || file.category == FileCategory.VIDEOS
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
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
                Icon(Icons.Default.Shield, contentDescription = "Reference", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
            } else {
                Icon(
                    imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    contentDescription = null,
                    tint = if (checked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .size(40.dp)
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
                        Icon(Icons.Default.InsertDriveFile, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${formatBytes(file.sizeBytes)} · ${dateFormatter.format(Date(file.lastModifiedMillis))}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Text(
                    text = item.badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            if (onJumpToFolder != null) {
                IconButton(onClick = { onJumpToFolder(file.path) }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.FolderOpen, contentDescription = "Open folder", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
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
        title = { Text("Compare Images (${group.matchLabel})") },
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
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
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
                            Text(entry.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${formatBytes(entry.sizeBytes)} · ${dateFormatter.format(Date(entry.lastModifiedMillis))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                            OutlinedButton(
                                onClick = { onToggleSelect(entry.path) },
                                enabled = !isRef,
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = when {
                                        isRef -> "Protected"
                                        isSel -> "Selected"
                                        else -> "Select"
                                    },
                                    style = MaterialTheme.typography.labelSmall
                                )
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
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}

@Composable
private fun DuplicateConfigRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DuplicateConfigBottomSheet(
    rootPath: String,
    config: DuplicateScanConfig,
    onClearCache: () -> Unit,
    onApply: (DuplicateScanConfig, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var mode by remember { mutableStateOf(config.mode) }
    var checkMethod by remember { mutableStateOf(config.checkMethod) }
    var hashAlgo by remember { mutableStateOf(config.hashAlgorithm) }
    var imgHashAlgo by remember { mutableStateOf(config.imageHashAlgorithm) }
    var simPreset by remember { mutableStateOf(config.imageSimilarityPreset) }
    var bigFilesLimit by remember { mutableIntStateOf(config.bigFilesLimit) }
    var minSizeBytes by remember { mutableStateOf(config.minSizeBytes) }
    var maxSizeMbText by remember {
        mutableStateOf(config.maxSizeBytes?.let { (it / (1024L * 1024L)).toString() }.orEmpty())
    }
    var categoryFilter by remember { mutableStateOf(config.categoryFilter) }
    var extensionsText by remember { mutableStateOf(config.allowedExtensions.joinToString(", ")) }
    var excludedPatternsText by remember { mutableStateOf(config.excludedNamePatterns.joinToString(", ")) }
    var includedDirs by remember { mutableStateOf(config.includedDirectories) }
    var excludedDirs by remember { mutableStateOf(config.excludedDirectories) }
    var referenceDirs by remember { mutableStateOf(config.referenceDirectories) }
    var newIncludedInput by remember { mutableStateOf("") }
    var newExcludedInput by remember { mutableStateOf("") }
    var newReferenceInput by remember { mutableStateOf("") }
    var pickerTarget by remember { mutableStateOf<String?>(null) } // "included", "reference", "excluded"
    var recursive by remember { mutableStateOf(config.recursive) }
    var includeHidden by remember { mutableStateOf(config.includeHidden) }
    var ignoreHardlinks by remember { mutableStateOf(config.ignoreHardlinks) }
    var caseSensitiveName by remember { mutableStateOf(config.caseSensitiveName) }
    var usePersistentCache by remember { mutableStateOf(config.usePersistentCache) }
    var onlyGroupsWithRef by remember { mutableStateOf(config.onlyGroupsWithReference) }

    fun buildUpdatedConfig(): DuplicateScanConfig {
        val parsedMax = maxSizeMbText.trim().toLongOrNull()?.takeIf { it > 0L }?.times(1024L * 1024L)
        val parsedExts = extensionsText.split(',', ';', ' ')
            .map { it.trim().trimStart('.').lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()
        val parsedPatterns = excludedPatternsText.split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return DuplicateScanConfig(
            includedDirectories = includedDirs.ifEmpty { config.includedDirectories },
            excludedDirectories = excludedDirs,
            referenceDirectories = referenceDirs,
            excludedNamePatterns = parsedPatterns,
            allowedExtensions = parsedExts,
            categoryFilter = categoryFilter,
            mode = mode,
            checkMethod = checkMethod,
            hashAlgorithm = hashAlgo,
            imageHashAlgorithm = imgHashAlgo,
            imageSimilarityPreset = simPreset,
            bigFilesLimit = bigFilesLimit,
            minSizeBytes = minSizeBytes,
            maxSizeBytes = parsedMax,
            recursive = recursive,
            includeHidden = includeHidden,
            caseSensitiveName = caseSensitiveName,
            ignoreHardlinks = ignoreHardlinks,
            usePersistentCache = usePersistentCache,
            onlyGroupsWithReference = onlyGroupsWithRef
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Scan Configuration", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

            if (mode == KrokietScanMode.DUPLICATES) {
                Text("Check Method", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DuplicateCheckMethod.entries.forEach { method ->
                        FilterChip(selected = checkMethod == method, onClick = { checkMethod = method }, label = { Text(method.label) })
                    }
                }
                if (checkMethod == DuplicateCheckMethod.HASH) {
                    Text("Hash Algorithm", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DuplicateHashAlgorithm.entries.forEach { algo ->
                            FilterChip(selected = hashAlgo == algo, onClick = { hashAlgo = algo }, label = { Text(algo.label) })
                        }
                    }
                }
            } else if (mode == KrokietScanMode.SIMILAR_IMAGES) {
                Text("Perceptual Algorithm", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ImageHashAlgorithm.entries.forEach { algo ->
                        FilterChip(selected = imgHashAlgo == algo, onClick = { imgHashAlgo = algo }, label = { Text(algo.label) })
                    }
                }
                Text("Similarity Threshold", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ImageSimilarityPreset.entries.forEach { preset ->
                        FilterChip(selected = simPreset == preset, onClick = { simPreset = preset }, label = { Text(preset.label) })
                    }
                }
            } else if (mode == KrokietScanMode.SIMILAR_VIDEOS) {
                Text("Video Similarity Threshold", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ImageSimilarityPreset.entries.forEach { preset ->
                        FilterChip(selected = simPreset == preset, onClick = { simPreset = preset }, label = { Text(preset.label) })
                    }
                }
            } else if (mode == KrokietScanMode.BIG_FILES) {
                Text("Max Results", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(50, 100, 250, 500).forEach { limit ->
                        FilterChip(selected = bigFilesLimit == limit, onClick = { bigFilesLimit = limit }, label = { Text("Top $limit") })
                    }
                }
            }

            if (mode != KrokietScanMode.EMPTY_FILES) {
                Text("Minimum File Size", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val sizePresets = listOf(0L to "Any", 1024L to "1 KB", 100L * 1024L to "100 KB", 1024L * 1024L to "1 MB", 10L * 1024L * 1024L to "10 MB")
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    sizePresets.forEach { (bytes, label) ->
                        FilterChip(selected = minSizeBytes == bytes, onClick = { minSizeBytes = bytes }, label = { Text(label) })
                    }
                }
                OutlinedTextField(
                    value = maxSizeMbText,
                    onValueChange = { maxSizeMbText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Max file size (MB, optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (mode == KrokietScanMode.DUPLICATES || mode == KrokietScanMode.BIG_FILES) {
                Text("Category Filter", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val catOptions = listOf(null, FileCategory.IMAGES, FileCategory.VIDEOS, FileCategory.AUDIO, FileCategory.DOCUMENTS, FileCategory.ARCHIVES, FileCategory.APKS)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    catOptions.forEach { cat ->
                        FilterChip(selected = categoryFilter == cat, onClick = { categoryFilter = cat }, label = { Text(cat?.label ?: "All") })
                    }
                }
            }

            OutlinedTextField(
                value = extensionsText,
                onValueChange = { extensionsText = it },
                label = { Text("Allowed extensions (e.g. jpg, png, mp4)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = excludedPatternsText,
                onValueChange = { excludedPatternsText = it },
                label = { Text("Exclude name patterns (e.g. *cache*, *.tmp)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            DirectoryListEditor(
                title = "Included Folders",
                icon = Icons.Default.Folder,
                paths = includedDirs,
                input = newIncludedInput,
                onInputChange = { newIncludedInput = it },
                onBrowse = { pickerTarget = "included" },
                onAdd = {
                    val p = newIncludedInput.trim()
                    if (p.isNotEmpty() && p !in includedDirs) {
                        includedDirs = includedDirs + p
                        newIncludedInput = ""
                    }
                },
                onRemove = { path -> if (includedDirs.size > 1) includedDirs = includedDirs - path }
            )

            DirectoryListEditor(
                title = "Reference Folders (Protected)",
                icon = Icons.Default.Shield,
                paths = referenceDirs,
                input = newReferenceInput,
                onInputChange = { newReferenceInput = it },
                onBrowse = { pickerTarget = "reference" },
                onAdd = {
                    val p = newReferenceInput.trim()
                    if (p.isNotEmpty() && p !in referenceDirs) {
                        referenceDirs = referenceDirs + p
                        newReferenceInput = ""
                    }
                },
                onRemove = { path -> referenceDirs = referenceDirs - path }
            )

            DirectoryListEditor(
                title = "Excluded Folders",
                icon = Icons.Default.FolderOff,
                paths = excludedDirs,
                input = newExcludedInput,
                onInputChange = { newExcludedInput = it },
                onBrowse = { pickerTarget = "excluded" },
                onAdd = {
                    val p = newExcludedInput.trim()
                    if (p.isNotEmpty() && p !in excludedDirs) {
                        excludedDirs = excludedDirs + p
                        newExcludedInput = ""
                    }
                },
                onRemove = { path -> excludedDirs = excludedDirs - path }
            )

            DuplicateSwitchRow("Scan subfolders recursively", recursive) { recursive = it }
            DuplicateSwitchRow("Include hidden files & folders", includeHidden) { includeHidden = it }
            if (mode == KrokietScanMode.DUPLICATES) {
                DuplicateSwitchRow("Ignore hardlinked duplicates (same inode)", ignoreHardlinks) { ignoreHardlinks = it }
                if (checkMethod == DuplicateCheckMethod.NAME || checkMethod == DuplicateCheckMethod.SIZE_AND_NAME) {
                    DuplicateSwitchRow("Case-sensitive file names", caseSensitiveName) { caseSensitiveName = it }
                }
            }
            if (referenceDirs.isNotEmpty() && mode.isGrouped) {
                DuplicateSwitchRow("Only show groups matching a Reference folder", onlyGroupsWithRef) { onlyGroupsWithRef = it }
            }
            DuplicateSwitchRow("Use bulk RAM-backed hash cache", usePersistentCache) { usePersistentCache = it }

            OutlinedButton(onClick = onClearCache, modifier = Modifier.fillMaxWidth()) {
                Text("Clear Persistent Hash Cache")
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { onApply(buildUpdatedConfig(), false) }, modifier = Modifier.weight(1f)) { Text("Save") }
                Button(
                    onClick = { onApply(buildUpdatedConfig(), true) },
                    modifier = Modifier.weight(1.3f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    )
                ) { Text("Apply & Scan") }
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
                    "included" -> if (chosen !in includedDirs) includedDirs = includedDirs + chosen
                    "reference" -> if (chosen !in referenceDirs) referenceDirs = referenceDirs + chosen
                    "excluded" -> if (chosen !in excludedDirs) excludedDirs = excludedDirs + chosen
                }
                pickerTarget = null
            },
            onDismiss = { pickerTarget = null }
        )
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
    val subfolders = remember(currentDir) {
        currentDir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase(Locale.ROOT) }
            ?: emptyList()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = currentDir.absolutePath,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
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
                            .clip(RoundedCornerShape(8.dp))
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
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { currentDir = dir }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(dir.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSelect(currentDir.absolutePath) }) {
                Text("Select This Folder")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun DirectoryListEditor(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    paths: List<String>,
    input: String,
    onInputChange: (String) -> Unit,
    onBrowse: () -> Unit,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = onBrowse, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Browse", style = MaterialTheme.typography.labelSmall)
            }
        }
        paths.forEach { path ->
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(path, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onRemove(path) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Remove path", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                placeholder = { Text("/storage/emulated/0/…") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onAdd, enabled = input.trim().isNotEmpty()) {
                Icon(Icons.Default.Add, contentDescription = "Add folder")
            }
        }
    }
}

@Composable
private fun DuplicateSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SelectByPathDialog(onApply: (String, Boolean) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var useRegex by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select by path or wildcard") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Path substring, *wildcard*, or regex") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                DuplicateSwitchRow("Treat as Regular Expression", useRegex) { useRegex = it }
                Text("At least one copy per group and all Reference files stay protected.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button(onClick = { onApply(query, useRegex) }, enabled = query.trim().isNotEmpty()) { Text("Select Matches") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun MoveDuplicatesDialog(defaultDest: String, count: Int, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var dest by remember { mutableStateOf(defaultDest) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move $count items") },
        text = {
            OutlinedTextField(
                value = dest,
                onValueChange = { dest = it },
                label = { Text("Destination folder path") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(dest.trim()) }, enabled = dest.trim().isNotEmpty()) { Text("Move") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

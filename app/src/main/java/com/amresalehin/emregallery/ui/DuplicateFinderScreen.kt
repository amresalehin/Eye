package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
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
import com.amresalehin.emregallery.files.DuplicateScanProgress
import com.amresalehin.emregallery.files.DuplicateSelectionRule
import com.amresalehin.emregallery.files.DuplicateSortOption
import com.amresalehin.emregallery.files.FileCategory
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.files.FileExplorerEngine
import com.amresalehin.emregallery.files.FileExplorerToolsEngine
import com.amresalehin.emregallery.files.ImageSimilarityPreset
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
    var summary by remember(rootPath) { mutableStateOf<com.amresalehin.emregallery.files.DuplicateScanSummary?>(null) }
    var groups by remember(rootPath) { mutableStateOf<List<DuplicateGroup>>(emptyList()) }
    var selectedPaths by remember(rootPath) { mutableStateOf<Set<String>>(emptySet()) }
    var errorMessage by remember(rootPath) { mutableStateOf<String?>(null) }

    var showConfigSheet by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showMoreActionsMenu by remember { mutableStateOf(false) }
    var showPathSelectDialog by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showPermanentDeleteConfirm by remember { mutableStateOf(false) }

    fun notify(msg: String) {
        onMessage?.invoke(msg)
    }

    fun startScan(activeConfig: DuplicateScanConfig = config) {
        scanJob?.cancel()
        hasStartedScan = true
        scanning = true
        errorMessage = null
        progress = DuplicateScanProgress(phase = com.amresalehin.emregallery.files.DuplicateScanPhase.WALKING)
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
                selectedPaths = emptySet()
            } catch (_: CancellationException) {
                notify("Scan cancelled")
            } catch (t: Throwable) {
                errorMessage = t.message ?: "Failed to scan for duplicate files."
            } finally {
                scanning = false
            }
        }
    }

    fun pruneResolvedPaths(resolved: Set<String>) {
        if (resolved.isEmpty()) return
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
        selectedPaths = selectedPaths - resolved
        summary = summary?.copy(
            groups = groups,
            totalDuplicateFiles = groups.sumOf { (it.files.size - 1).coerceAtLeast(0) },
            totalReclaimableBytes = groups.sumOf { it.reclaimableBytes }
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

    val totalReclaimable = remember(groups) { groups.sumOf { it.reclaimableBytes } }
    val selectedBytes = remember(groups, selectedPaths) {
        groups.flatMap { it.files }
            .filter { it.path in selectedPaths }
            .sumOf { it.sizeBytes }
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
                    !hasStartedScan -> "${config.checkMethod.label} · ${config.includedDirectories.size} ${if (config.includedDirectories.size == 1) "folder" else "folders"}"
                    else -> "${groups.size} groups · ${if (totalReclaimable > 0L) formatBytes(totalReclaimable) else "0 B"} reclaimable"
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
                    if (hasStartedScan && groups.isNotEmpty()) {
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
                        Icon(Icons.Default.Refresh, contentDescription = "Rescan duplicates")
                    }
                }
            )
        },
        bottomBar = {
            if (hasStartedScan && !scanning && groups.isNotEmpty()) {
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
                                    text = if (selectedBytes > 0L) "Reclaim ${formatBytes(selectedBytes)}" else "Select copies to act on",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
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
                            Box {
                                IconButton(
                                    onClick = { showMoreActionsMenu = true },
                                    enabled = !busyAction
                                ) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "More duplicate actions")
                                }
                                DropdownMenu(
                                    expanded = showMoreActionsMenu,
                                    onDismissRequest = { showMoreActionsMenu = false }
                                ) {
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
            // Quick Mode Pill Strip (Krokiet-style mode switcher)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DuplicateCheckMethod.entries.forEach { method ->
                    val selected = config.checkMethod == method
                    Surface(
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.inverseSurface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        onClick = {
                            if (!scanning && config.checkMethod != method) {
                                val next = config.copy(checkMethod = method)
                                config = next
                                if (hasStartedScan) {
                                    startScan(next)
                                }
                            }
                        }
                    ) {
                        Text(
                            text = method.label,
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
                                    DuplicateConfigRow("Method", when (config.checkMethod) {
                                        DuplicateCheckMethod.HASH -> "${config.checkMethod.label} (${config.hashAlgorithm.label})"
                                        DuplicateCheckMethod.SIMILAR_IMAGES -> "${config.checkMethod.label} (${config.imageSimilarityPreset.label})"
                                        else -> config.checkMethod.label
                                    })
                                    DuplicateConfigRow(
                                        "Included",
                                        config.includedDirectories.joinToString(", ") { File(it).name.ifBlank { it } }
                                    )
                                    if (config.referenceDirectories.isNotEmpty()) {
                                        DuplicateConfigRow(
                                            "Reference",
                                            "${config.referenceDirectories.size} protected"
                                        )
                                    }
                                    if (config.excludedDirectories.isNotEmpty()) {
                                        DuplicateConfigRow(
                                            "Excluded",
                                            "${config.excludedDirectories.size} folders"
                                        )
                                    }
                                    DuplicateConfigRow(
                                        "Size",
                                        buildString {
                                            append("≥ ${formatBytes(config.minSizeBytes)}")
                                            config.maxSizeBytes?.let { append(" · ≤ ${formatBytes(it)}") }
                                        }
                                    )
                                    if (config.allowedExtensions.isNotEmpty() || config.categoryFilter != null) {
                                        DuplicateConfigRow(
                                            "Filter",
                                            config.categoryFilter?.label
                                                ?: config.allowedExtensions.joinToString(", ")
                                        )
                                    }
                                    DuplicateConfigRow(
                                        "Options",
                                        buildList {
                                            if (config.recursive) add("Recursive")
                                            if (config.ignoreHardlinks) add("Ignore hardlinks")
                                            if (config.usePersistentCache) add("Hash cache")
                                            if (config.includeHidden) add("Hidden")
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
                                        if ((p?.scannedFiles ?: 0) > 0) append("${p?.scannedFiles} files scanned")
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
                                OutlinedButton(
                                    onClick = { scanJob?.cancel() }
                                ) {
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
                                Icon(
                                    Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text(
                                    text = errorMessage ?: "Scan failed.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                FilledTonalButton(onClick = { startScan() }) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                    groups.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text(
                                    text = "No duplicates found",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                summary?.let { s ->
                                    Text(
                                        text = "Scanned ${s.totalScannedFiles} files in ${s.elapsedMillis} ms",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(onClick = { showConfigSheet = true }) {
                                    Text("Adjust Filters")
                                }
                            }
                        }
                    }
                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp)
                        ) {
                            // Search results + compact scan telemetry
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("Filter results by name or path…") },
                                singleLine = true,
                                leadingIcon = {
                                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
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

                            // Krokiet Smart Selection Toolbar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                DuplicateSelectionRule.entries.forEach { rule ->
                                    AssistChip(
                                        onClick = {
                                            selectedPaths = DuplicateFinderEngine.applySelectionRule(displayedGroups, rule)
                                        },
                                        label = { Text(rule.label, style = MaterialTheme.typography.labelSmall) },
                                        leadingIcon = {
                                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                                        }
                                    )
                                }
                                AssistChip(
                                    onClick = { showPathSelectDialog = true },
                                    label = { Text("By Path…", style = MaterialTheme.typography.labelSmall) },
                                    leadingIcon = {
                                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                                    }
                                )
                                AssistChip(
                                    onClick = {
                                        selectedPaths = DuplicateFinderEngine.invertSelection(displayedGroups, selectedPaths)
                                    },
                                    label = { Text("Invert", style = MaterialTheme.typography.labelSmall) }
                                )
                                if (selectedPaths.isNotEmpty()) {
                                    AssistChip(
                                        onClick = { selectedPaths = emptySet() },
                                        label = { Text("Clear", style = MaterialTheme.typography.labelSmall) },
                                        leadingIcon = {
                                            Icon(Icons.Default.Deselect, contentDescription = null, modifier = Modifier.size(14.dp))
                                        }
                                    )
                                }
                            }

                            // Scan stats strip
                            summary?.let { s ->
                                Text(
                                    text = buildString {
                                        append("${s.totalScannedFiles} scanned · ${s.elapsedMillis} ms")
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
                                    items(displayedGroups, key = { "${it.sha256}_${it.sizeBytes}" }) { group ->
                                        DuplicateGroupCard(
                                            group = group,
                                            selectedPaths = selectedPaths,
                                            dateFormatter = dateFormatter,
                                            onTogglePath = { path ->
                                                if (path !in group.referencePaths) {
                                                    selectedPaths = if (path in selectedPaths) {
                                                        selectedPaths - path
                                                    } else {
                                                        selectedPaths + path
                                                    }
                                                }
                                            },
                                            onOpenEntry = onOpenEntry,
                                            onJumpToFolder = onJumpToFolder
                                        )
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

    if (showPathSelectDialog) {
        SelectByPathDialog(
            onApply = { query, useRegex ->
                showPathSelectDialog = false
                val matched = DuplicateFinderEngine.selectByPathFilter(
                    groups = displayedGroups,
                    query = query,
                    useRegex = useRegex,
                    protectAtLeastOnePerGroup = true
                )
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
                TextButton(onClick = { showPermanentDeleteConfirm = false }) {
                    Text("Cancel")
                }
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
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = "Save ${formatBytes(group.reclaimableBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = "Protected reference file",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        Icon(
                            imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                            contentDescription = null,
                            tint = if (checked) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    // Thumbnail or file icon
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
                                Icon(
                                    imageVector = Icons.Default.InsertDriveFile,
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
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.inverseSurface
                        ) {
                            Text(
                                text = "REF",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    } else if (idx == 0 && !checked && group.referencePaths.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest
                        ) {
                            Text(
                                text = "Keep",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    if (onJumpToFolder != null) {
                        IconButton(
                            onClick = { onJumpToFolder(file.path) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = "Open containing folder",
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
private fun DuplicateConfigRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DuplicateConfigBottomSheet(
    config: DuplicateScanConfig,
    onClearCache: () -> Unit,
    onApply: (DuplicateScanConfig, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var checkMethod by remember { mutableStateOf(config.checkMethod) }
    var hashAlgo by remember { mutableStateOf(config.hashAlgorithm) }
    var simPreset by remember { mutableStateOf(config.imageSimilarityPreset) }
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
            checkMethod = checkMethod,
            hashAlgorithm = hashAlgo,
            imageSimilarityPreset = simPreset,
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
            Text(
                text = "Duplicate Scan Settings",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            // Check Method
            Text("Check Method", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DuplicateCheckMethod.entries.forEach { method ->
                    FilterChip(
                        selected = checkMethod == method,
                        onClick = { checkMethod = method },
                        label = { Text(method.label) }
                    )
                }
            }

            if (checkMethod == DuplicateCheckMethod.HASH) {
                Text("Hash Algorithm", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DuplicateHashAlgorithm.entries.forEach { algo ->
                        FilterChip(
                            selected = hashAlgo == algo,
                            onClick = { hashAlgo = algo },
                            label = { Text(algo.label) }
                        )
                    }
                }
            } else if (checkMethod == DuplicateCheckMethod.SIMILAR_IMAGES) {
                Text("Visual Similarity Threshold", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ImageSimilarityPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = simPreset == preset,
                            onClick = { simPreset = preset },
                            label = { Text(preset.label) }
                        )
                    }
                }
            }

            // Min / Max Size
            Text("Minimum File Size", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val sizePresets = listOf(
                0L to "Any",
                1024L to "1 KB",
                100L * 1024L to "100 KB",
                1024L * 1024L to "1 MB",
                10L * 1024L * 1024L to "10 MB"
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                sizePresets.forEach { (bytes, label) ->
                    FilterChip(
                        selected = minSizeBytes == bytes,
                        onClick = { minSizeBytes = bytes },
                        label = { Text(label) }
                    )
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

            // Category & Extensions
            if (checkMethod != DuplicateCheckMethod.SIMILAR_IMAGES) {
                Text("Category Filter", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val catOptions = listOf(null, FileCategory.IMAGES, FileCategory.VIDEOS, FileCategory.AUDIO, FileCategory.DOCUMENTS, FileCategory.ARCHIVES, FileCategory.APKS)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    catOptions.forEach { cat ->
                        FilterChip(
                            selected = categoryFilter == cat,
                            onClick = { categoryFilter = cat },
                            label = { Text(cat?.label ?: "All") }
                        )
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

            // Directory lists: Included, Reference, Excluded
            DirectoryListEditor(
                title = "Included Folders",
                icon = Icons.Default.Folder,
                paths = includedDirs,
                input = newIncludedInput,
                onInputChange = { newIncludedInput = it },
                onAdd = {
                    val p = newIncludedInput.trim()
                    if (p.isNotEmpty() && p !in includedDirs) {
                        includedDirs = includedDirs + p
                        newIncludedInput = ""
                    }
                },
                onRemove = { path ->
                    if (includedDirs.size > 1) includedDirs = includedDirs - path
                }
            )

            DirectoryListEditor(
                title = "Reference Folders (Protected / Never Deleted)",
                icon = Icons.Default.Shield,
                paths = referenceDirs,
                input = newReferenceInput,
                onInputChange = { newReferenceInput = it },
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
                onAdd = {
                    val p = newExcludedInput.trim()
                    if (p.isNotEmpty() && p !in excludedDirs) {
                        excludedDirs = excludedDirs + p
                        newExcludedInput = ""
                    }
                },
                onRemove = { path -> excludedDirs = excludedDirs - path }
            )

            // Switches
            DuplicateSwitchRow("Scan subfolders recursively", recursive) { recursive = it }
            DuplicateSwitchRow("Include hidden files & folders", includeHidden) { includeHidden = it }
            DuplicateSwitchRow("Ignore hardlinked duplicates (same inode)", ignoreHardlinks) { ignoreHardlinks = it }
            if (checkMethod == DuplicateCheckMethod.NAME || checkMethod == DuplicateCheckMethod.SIZE_AND_NAME) {
                DuplicateSwitchRow("Case-sensitive file names", caseSensitiveName) { caseSensitiveName = it }
            }
            if (referenceDirs.isNotEmpty()) {
                DuplicateSwitchRow("Only show groups matching a Reference folder", onlyGroupsWithRef) { onlyGroupsWithRef = it }
            }
            DuplicateSwitchRow("Use persistent hash cache", usePersistentCache) { usePersistentCache = it }

            OutlinedButton(
                onClick = onClearCache,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Clear Persistent Hash Cache")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onApply(buildUpdatedConfig(), false) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save")
                }
                Button(
                    onClick = { onApply(buildUpdatedConfig(), true) },
                    modifier = Modifier.weight(1.3f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    )
                ) {
                    Text("Apply & Scan")
                }
            }
        }
    }
}

@Composable
private fun DirectoryListEditor(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    paths: List<String>,
    input: String,
    onInputChange: (String) -> Unit,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        paths.forEach { path ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(
                        text = path,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onRemove(path) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Remove path", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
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
private fun DuplicateSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SelectByPathDialog(
    onApply: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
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
                Text(
                    text = "At least one copy per group and all Reference files stay protected.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onApply(query, useRegex) },
                enabled = query.trim().isNotEmpty()
            ) {
                Text("Select Matches")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun MoveDuplicatesDialog(
    defaultDest: String,
    count: Int,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var dest by remember { mutableStateOf(defaultDest) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move $count duplicates") },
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
            Button(
                onClick = { onConfirm(dest.trim()) },
                enabled = dest.trim().isNotEmpty()
            ) {
                Text("Move")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

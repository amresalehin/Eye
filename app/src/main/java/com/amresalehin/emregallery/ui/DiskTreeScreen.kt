package com.amresalehin.emregallery.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesomeMosaic
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.files.DiskTreeEngine
import com.amresalehin.emregallery.files.DiskTreeNode
import com.amresalehin.emregallery.files.DiskTreeScanProgress
import com.amresalehin.emregallery.files.DiskTreeSnapshot
import com.amresalehin.emregallery.files.DiskTreeSortField
import com.amresalehin.emregallery.files.DiskTreeViewMode
import com.amresalehin.emregallery.files.ExtensionStat
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.files.FileExplorerEngine
import com.amresalehin.emregallery.files.FileExplorerToolsEngine
import com.amresalehin.emregallery.files.StorageVolumeInfo
import com.amresalehin.emregallery.files.TreemapRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
fun DiskTreeScreen(
    rootPath: String,
    volumes: List<StorageVolumeInfo>,
    showHidden: Boolean,
    onOpenEntry: (FileEntry) -> Unit,
    onJumpToFolder: (String) -> Unit,
    onConvertPaths: (List<String>) -> Unit,
    onRefreshExplorer: (List<String>) -> Unit,
    onMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeRootPath by remember(rootPath) { mutableStateOf(rootPath) }
    var snapshot by remember { mutableStateOf<DiskTreeSnapshot?>(null) }
    var isScanning by remember { mutableStateOf(true) }
    var scanProgress by remember { mutableStateOf<DiskTreeScanProgress?>(null) }
    var scanNonce by remember { mutableIntStateOf(0) }

    var viewMode by remember { mutableStateOf(DiskTreeViewMode.TREE) }
    var currentDirPath by remember(activeRootPath) { mutableStateOf(activeRootPath) }
    var sortField by remember { mutableStateOf(DiskTreeSortField.SIZE) }
    var sortAscending by remember { mutableStateOf(false) }
    var groupBy by remember { mutableStateOf(DiskTreeGroupBy.NONE) }
    var layoutMode by remember { mutableStateOf(DiskTreeLayoutMode.LIST) }
    var showInlineTreemap by remember { mutableStateOf(true) }
    var showViewOptionsSheet by remember { mutableStateOf(false) }

    // File View filters
    var fileQuery by remember { mutableStateOf("") }
    var fileUseRegex by remember { mutableStateOf(false) }
    var extensionFilter by remember { mutableStateOf<String?>(null) }
    var minSizeBytes by remember { mutableLongStateOf(0L) }
    var duplicatesOnly by remember { mutableStateOf(false) }

    // Selection & inspection
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var inspectedNode by remember { mutableStateOf<DiskTreeNode?>(null) }
    var confirmPermanentDelete by remember { mutableStateOf(false) }

    // Two-phase WizTree-speed boot: instant SQLite/memory hydration + live parallel Os.lstat scan
    LaunchedEffect(activeRootPath, showHidden, scanNonce) {
        isScanning = true
        scanProgress = null
        selectedPaths = emptySet()
        inspectedNode = null
        currentDirPath = activeRootPath

        val cached = if (scanNonce == 0) {
            DiskTreeEngine.getCachedSnapshot(activeRootPath, showHidden)
                ?: withContext(Dispatchers.IO) {
                    DiskTreeEngine.buildFromDatabaseIndex(context, activeRootPath, showHidden)
                }
        } else {
            null
        }
        if (cached != null) {
            snapshot = cached
            currentDirPath = cached.rootPath
        }

        val live = withContext(Dispatchers.IO) {
            DiskTreeEngine.scanLive(
                rootPath = activeRootPath,
                showHidden = showHidden,
                useCache = false,
                onProgress = { prog -> scanProgress = prog }
            )
        }
        snapshot = live
        if (live.nodeByPath[currentDirPath] == null) {
            currentDirPath = live.rootPath
        }
        isScanning = false
    }

    val activeSnapshot = snapshot
    val currentNode = remember(activeSnapshot, currentDirPath) {
        activeSnapshot?.nodeByPath?.get(currentDirPath) ?: activeSnapshot?.rootNode
    }
    val breadcrumbs = remember(activeSnapshot, currentDirPath) {
        if (activeSnapshot != null) DiskTreeEngine.breadcrumbsFor(activeSnapshot, currentDirPath) else emptyList()
    }
    val sortedChildren = remember(currentNode, sortField, sortAscending) {
        if (currentNode != null) {
            DiskTreeEngine.sortNodes(currentNode.children, sortField, sortAscending)
        } else {
            emptyList()
        }
    }
    val filteredFiles = remember(
        activeSnapshot, fileQuery, fileUseRegex, extensionFilter, minSizeBytes, duplicatesOnly, sortField, sortAscending
    ) {
        if (activeSnapshot == null) emptyList()
        else {
            val matched = DiskTreeEngine.filterFiles(
                snapshot = activeSnapshot,
                query = fileQuery,
                useRegex = fileUseRegex,
                extensionFilter = extensionFilter,
                minSizeBytes = minSizeBytes,
                duplicatesOnly = duplicatesOnly
            )
            if (sortField == DiskTreeSortField.SIZE && !sortAscending) matched
            else DiskTreeEngine.sortNodes(matched, sortField, sortAscending)
        }
    }

    fun applyDeletion(paths: List<String>, permanent: Boolean) {
        if (paths.isEmpty()) return
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                if (permanent) {
                    FileExplorerEngine.deletePaths(paths)
                } else {
                    FileExplorerToolsEngine.moveToTrash(context, paths)
                }
            }
            onMessage(res.message)
            if (res.successCount > 0) {
                val removedSet = paths.toSet()
                snapshot = snapshot?.let { DiskTreeEngine.removePathsFromSnapshot(it, removedSet) }
                selectedPaths = selectedPaths - removedSet
                if (inspectedNode?.path in removedSet) inspectedNode = null
                onRefreshExplorer(res.affectedPaths.ifEmpty { paths })
            }
        }
    }

    if (confirmPermanentDelete && selectedPaths.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { confirmPermanentDelete = false },
            title = { Text("Delete permanently?") },
            text = {
                Text("Permanently delete ${selectedPaths.size} selected item(s)? This cannot be undone.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmPermanentDelete = false
                        applyDeletion(selectedPaths.toList(), permanent = true)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmPermanentDelete = false }) { Text("Cancel") }
            }
        )
    }

    val topSubtitle = remember(activeSnapshot, currentNode, viewMode, filteredFiles, isScanning, scanProgress) {
        when {
            isScanning && scanProgress != null -> {
                val p = scanProgress!!
                val rate = if (p.filesPerSecond > 0) " · ${p.filesPerSecond}/s" else ""
                "Scanning ${p.scannedFiles} files · ${formatBytes(p.totalBytes)}$rate"
            }
            isScanning && activeSnapshot != null -> {
                "${formatBytes(activeSnapshot.rootNode.sizeBytes)} · refreshing…"
            }
            isScanning -> "Scanning storage…"
            activeSnapshot != null -> when (viewMode) {
                DiskTreeViewMode.FILES -> {
                    val matchedBytes = filteredFiles.sumOf { it.sizeBytes }
                    "${formatBytes(matchedBytes)} · ${filteredFiles.size} files"
                }
                DiskTreeViewMode.EXTENSIONS -> {
                    "${formatBytes(activeSnapshot.rootNode.sizeBytes)} · ${activeSnapshot.extensionStats.size} types"
                }
                else -> {
                    val target = currentNode ?: activeSnapshot.rootNode
                    "${formatBytes(target.sizeBytes)} · ${target.fileCount} files"
                }
            }
            else -> null
        }
    }

    val selectedChipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.inverseSurface,
        selectedLabelColor = MaterialTheme.colorScheme.inverseOnSurface,
        selectedLeadingIconColor = MaterialTheme.colorScheme.inverseOnSurface
    )

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("files_tool_screen_tree"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = "Tree",
                subtitle = topSubtitle,
                onBack = onBack,
                searchQuery = fileQuery,
                onSearchQueryChange = { fileQuery = it },
                searchPlaceholder = if (fileUseRegex) "Regex filter…" else "Filter files (*.mp4, IMG_*, name)…",
                searchEnabled = viewMode == DiskTreeViewMode.FILES && activeSnapshot != null && !isScanning,
                actions = {
                    val localVolumes = remember(volumes) { volumes.filter { !it.isSafVolume } }
                    if (localVolumes.size > 1) {
                        var showVolumeMenu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(
                                onClick = { showVolumeMenu = true },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Storage,
                                    contentDescription = "Switch storage volume",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = showVolumeMenu,
                                onDismissRequest = { showVolumeMenu = false }
                            ) {
                                localVolumes.forEach { vol ->
                                    DropdownMenuItem(
                                        text = { Text(vol.name) },
                                        trailingIcon = if (activeRootPath == vol.rootPath) {
                                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                                        } else null,
                                        onClick = {
                                            activeRootPath = vol.rootPath
                                            showVolumeMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    if (activeSnapshot != null && (viewMode == DiskTreeViewMode.TREE || viewMode == DiskTreeViewMode.FILES)) {
                        IconButton(
                            onClick = { showViewOptionsSheet = true },
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("disk_tree_view_options_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "View, sort and group options",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    if (activeSnapshot != null) {
                        IconButton(
                            onClick = {
                                val snap = activeSnapshot
                                val node = currentNode ?: snap.rootNode
                                scope.launch {
                                    val destDir = File(activeRootPath, "Download")
                                    val res = withContext(Dispatchers.IO) {
                                        DiskTreeEngine.exportToCsv(snap, destDir, node)
                                    }
                                    onMessage(res.message)
                                    if (res.successCount > 0) {
                                        onRefreshExplorer(res.affectedPaths)
                                    }
                                }
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Export CSV",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            DiskTreeEngine.invalidateCache(activeRootPath)
                            scanNonce++
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Rescan",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (selectedPaths.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp,
                    shadowElevation = 10.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    shape = RoundedCornerShape(28.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "${selectedPaths.size} selected",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        val selectedFilesOnly = remember(selectedPaths, activeSnapshot) {
                            selectedPaths.filter { p -> activeSnapshot?.nodeByPath?.get(p)?.isDirectory == false }
                        }
                        if (selectedFilesOnly.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    onConvertPaths(selectedFilesOnly)
                                }
                            ) {
                                Icon(Icons.Default.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Convert")
                            }
                        }
                        TextButton(
                            onClick = { applyDeletion(selectedPaths.toList(), permanent = false) }
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Bin")
                        }
                        IconButton(
                            onClick = { confirmPermanentDelete = true },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Default.DeleteForever,
                                contentDescription = "Delete permanently",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = { selectedPaths = emptySet() },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Clear selection", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            } else {
                TreeBottomNavigationBar(
                    activeMode = viewMode,
                    onSelectMode = { viewMode = it },
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (activeSnapshot == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = scanProgress?.let { "${it.scannedFiles} files · ${formatBytes(it.totalBytes)}" }
                                ?: "Analyzing storage…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                when (viewMode) {
                    DiskTreeViewMode.TREE -> {
                        TreeHierarchyContent(
                            currentNode = currentNode ?: activeSnapshot.rootNode,
                            breadcrumbs = breadcrumbs,
                            sortedChildren = sortedChildren,
                            groupBy = groupBy,
                            layoutMode = layoutMode,
                            showInlineTreemap = showInlineTreemap,
                            selectedPaths = selectedPaths,
                            onNavigateToDir = { currentDirPath = it },
                            onToggleSelect = { path ->
                                selectedPaths = if (path in selectedPaths) selectedPaths - path else selectedPaths + path
                            },
                            onInspectNode = { inspectedNode = it },
                            onOpenFile = { node ->
                                File(node.path).takeIf { it.exists() }?.let { onOpenEntry(FileExplorerEngine.toFileEntry(it)) }
                            }
                        )
                    }

                    DiskTreeViewMode.FILES -> {
                        TreeFilesViewContent(
                            snapshot = activeSnapshot,
                            files = filteredFiles,
                            useRegex = fileUseRegex,
                            extensionFilter = extensionFilter,
                            minSizeBytes = minSizeBytes,
                            duplicatesOnly = duplicatesOnly,
                            groupBy = groupBy,
                            layoutMode = layoutMode,
                            selectedPaths = selectedPaths,
                            selectedChipColors = selectedChipColors,
                            onToggleRegex = { fileUseRegex = !fileUseRegex },
                            onClearExtension = { extensionFilter = null },
                            onMinSizeChange = { minSizeBytes = it },
                            onToggleDuplicates = { duplicatesOnly = !duplicatesOnly },
                            onToggleSelect = { path ->
                                selectedPaths = if (path in selectedPaths) selectedPaths - path else selectedPaths + path
                            },
                            onInspectNode = { inspectedNode = it },
                            onOpenFile = { node ->
                                File(node.path).takeIf { it.exists() }?.let { onOpenEntry(FileExplorerEngine.toFileEntry(it)) }
                            }
                        )
                    }

                    DiskTreeViewMode.EXTENSIONS -> {
                        TreeExtensionsViewContent(
                            stats = activeSnapshot.extensionStats,
                            totalBytes = activeSnapshot.rootNode.sizeBytes,
                            onSelectExtension = { ext ->
                                extensionFilter = ext
                                viewMode = DiskTreeViewMode.FILES
                            }
                        )
                    }

                    DiskTreeViewMode.TREEMAP -> {
                        TreeFullMapContent(
                            currentNode = currentNode ?: activeSnapshot.rootNode,
                            breadcrumbs = breadcrumbs,
                            onNavigateToDir = { currentDirPath = it },
                            onInspectNode = { inspectedNode = it }
                        )
                    }
                }
            }
        }
    }

    if (showViewOptionsSheet) {
        DiskTreeViewOptionsSheet(
            sortField = sortField,
            sortAscending = sortAscending,
            groupBy = groupBy,
            layoutMode = layoutMode,
            showInlineTreemap = showInlineTreemap,
            showTreemapOption = viewMode == DiskTreeViewMode.TREE,
            onSelectSortField = { field ->
                if (sortField == field) {
                    sortAscending = !sortAscending
                } else {
                    sortField = field
                    sortAscending = (field == DiskTreeSortField.NAME)
                }
            },
            onSelectGroupBy = { groupBy = it },
            onSelectLayoutMode = { layoutMode = it },
            onToggleInlineTreemap = { showInlineTreemap = it },
            onDismiss = { showViewOptionsSheet = false }
        )
    }

    // Node Inspection Quick Action Dialog
    inspectedNode?.let { node ->
        AlertDialog(
            onDismissRequest = { inspectedNode = null },
            title = {
                Text(
                    text = node.name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = node.path,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Size: ${formatBytes(node.sizeBytes)} · Allocated: ${formatBytes(node.allocatedBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                    if (node.isDirectory) {
                        Text(
                            text = "${node.fileCount} files · ${node.folderCount} folders · ${String.format(Locale.US, "%.1f%%", node.percentOfRoot * 100f)} of root",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = "${String.format(Locale.US, "%.2f%%", node.percentOfRoot * 100f)} of root · .${node.extension}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (node.isDirectory) {
                            TextButton(
                                onClick = {
                                    inspectedNode = null
                                    currentDirPath = node.path
                                    viewMode = DiskTreeViewMode.TREE
                                }
                            ) {
                                Text("Drill in")
                            }
                        } else {
                            TextButton(
                                onClick = {
                                    inspectedNode = null
                                    File(node.path).takeIf { it.exists() }?.let { onOpenEntry(FileExplorerEngine.toFileEntry(it)) }
                                }
                            ) {
                                Text("Open")
                            }
                            TextButton(
                                onClick = {
                                    inspectedNode = null
                                    onConvertPaths(listOf(node.path))
                                }
                            ) {
                                Text("Convert")
                            }
                        }
                        TextButton(
                            onClick = {
                                inspectedNode = null
                                val dir = if (node.isDirectory) node.path else node.parentPath
                                onJumpToFolder(dir)
                            }
                        ) {
                            Text("Explore")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pathToTrash = node.path
                        inspectedNode = null
                        applyDeletion(listOf(pathToTrash), permanent = false)
                    }
                ) {
                    Text("Move to Bin", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { inspectedNode = null }) { Text("Close") }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeHierarchyContent(
    currentNode: DiskTreeNode,
    breadcrumbs: List<DiskTreeNode>,
    sortedChildren: List<DiskTreeNode>,
    groupBy: DiskTreeGroupBy,
    layoutMode: DiskTreeLayoutMode,
    showInlineTreemap: Boolean,
    selectedPaths: Set<String>,
    onNavigateToDir: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    onInspectNode: (DiskTreeNode) -> Unit,
    onOpenFile: (DiskTreeNode) -> Unit
) {
    val listState = rememberLazyListState()
    val groupedChildren = remember(sortedChildren, groupBy) {
        groupDiskTreeNodes(sortedChildren, groupBy)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Breadcrumbs (shown when drilled into a subfolder)
        if (breadcrumbs.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                breadcrumbs.forEachIndexed { idx, crumb ->
                    if (idx > 0) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    val isLast = idx == breadcrumbs.lastIndex
                    Text(
                        text = if (idx == 0) "Root" else crumb.name,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isLast) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .combinedClickable(onClick = { onNavigateToDir(crumb.path) })
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(if (layoutMode == DiskTreeLayoutMode.COMPACT) 4.dp else 6.dp)
        ) {
            if (showInlineTreemap && currentNode.children.isNotEmpty()) {
                item(key = "inline_treemap_${currentNode.path}") {
                    SquarifiedTreemapCanvas(
                        nodes = currentNode.children,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp)
                            .clip(RoundedCornerShape(16.dp)),
                        onTapNode = { tapped ->
                            if (tapped.isDirectory) onNavigateToDir(tapped.path) else onInspectNode(tapped)
                        },
                        onLongPressNode = { onInspectNode(it) }
                    )
                }
            }

            groupedChildren.forEach { (groupTitle, groupNodes) ->
                if (groupTitle != null) {
                    item(key = "tree_group_$groupTitle") {
                        Text(
                            text = "$groupTitle (${groupNodes.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp)
                        )
                    }
                }
                items(groupNodes, key = { it.path }) { node ->
                    val isSelected = node.path in selectedPaths
                    DiskTreeRowItem(
                        node = node,
                        isSelected = isSelected,
                        showParentPath = false,
                        compact = layoutMode == DiskTreeLayoutMode.COMPACT,
                        onClick = {
                            if (selectedPaths.isNotEmpty()) {
                                onToggleSelect(node.path)
                            } else if (node.isDirectory) {
                                onNavigateToDir(node.path)
                            } else {
                                onOpenFile(node)
                            }
                        },
                        onLongClick = { onToggleSelect(node.path) },
                        onInfoClick = { onInspectNode(node) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TreeFilesViewContent(
    snapshot: DiskTreeSnapshot,
    files: List<DiskTreeNode>,
    useRegex: Boolean,
    extensionFilter: String?,
    minSizeBytes: Long,
    duplicatesOnly: Boolean,
    groupBy: DiskTreeGroupBy,
    layoutMode: DiskTreeLayoutMode,
    selectedPaths: Set<String>,
    selectedChipColors: androidx.compose.material3.SelectableChipColors,
    onToggleRegex: () -> Unit,
    onClearExtension: () -> Unit,
    onMinSizeChange: (Long) -> Unit,
    onToggleDuplicates: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onInspectNode: (DiskTreeNode) -> Unit,
    onOpenFile: (DiskTreeNode) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Quick Filters: Size thresholds, Duplicates, Regex, Extension chip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (extensionFilter != null) {
                FilterChip(
                    selected = true,
                    onClick = onClearExtension,
                    label = { Text(".$extensionFilter ×", style = MaterialTheme.typography.labelSmall) },
                    shape = CircleShape,
                    colors = selectedChipColors
                )
            }
            FilterChip(
                selected = duplicatesOnly,
                onClick = onToggleDuplicates,
                label = {
                    Text(
                        "Duplicates (${snapshot.duplicateGroups.size})",
                        style = MaterialTheme.typography.labelSmall
                    )
                },
                shape = CircleShape,
                colors = selectedChipColors
            )
            FilterChip(
                selected = useRegex,
                onClick = onToggleRegex,
                label = { Text("Regex", style = MaterialTheme.typography.labelSmall) },
                shape = CircleShape,
                colors = selectedChipColors
            )
            val sizeOptions = listOf(
                0L to "All sizes",
                10L * 1024 * 1024 to ">10 MB",
                100L * 1024 * 1024 to ">100 MB",
                500L * 1024 * 1024 to ">500 MB"
            )
            sizeOptions.forEach { (bytes, label) ->
                FilterChip(
                    selected = minSizeBytes == bytes,
                    onClick = { onMinSizeChange(bytes) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    shape = CircleShape,
                    colors = selectedChipColors
                )
            }
        }

        val cappedFiles = remember(files) { files.take(500) }
        val groupedFiles = remember(cappedFiles, groupBy) {
            groupDiskTreeNodes(cappedFiles, groupBy)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(if (layoutMode == DiskTreeLayoutMode.COMPACT) 4.dp else 6.dp)
        ) {
            groupedFiles.forEach { (groupTitle, groupNodes) ->
                if (groupTitle != null) {
                    item(key = "files_group_$groupTitle") {
                        Text(
                            text = "$groupTitle (${groupNodes.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp)
                        )
                    }
                }
                items(groupNodes, key = { it.path }) { node ->
                    DiskTreeRowItem(
                        node = node,
                        isSelected = node.path in selectedPaths,
                        showParentPath = true,
                        compact = layoutMode == DiskTreeLayoutMode.COMPACT,
                        onClick = {
                            if (selectedPaths.isNotEmpty()) onToggleSelect(node.path) else onOpenFile(node)
                        },
                        onLongClick = { onToggleSelect(node.path) },
                        onInfoClick = { onInspectNode(node) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TreeExtensionsViewContent(
    stats: List<ExtensionStat>,
    totalBytes: Long,
    onSelectExtension: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(stats, key = { it.extension }) { stat ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                onClick = { onSelectExtension(stat.extension) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = treeExtensionIcon(stat.extension),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = if (stat.extension == "(no ext)") "(no extension)" else ".${stat.extension.uppercase(Locale.ROOT)}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${stat.fileCount} files",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = formatBytes(stat.totalSizeBytes),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(stat.percentOfTotal.coerceIn(0.01f, 1f))
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f))
                            )
                        }
                        Text(
                            text = String.format(Locale.US, "%.1f%%", stat.percentOfTotal * 100f),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeFullMapContent(
    currentNode: DiskTreeNode,
    breadcrumbs: List<DiskTreeNode>,
    onNavigateToDir: (String) -> Unit,
    onInspectNode: (DiskTreeNode) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            breadcrumbs.forEachIndexed { idx, crumb ->
                if (idx > 0) {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = if (idx == 0) "Root" else crumb.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (idx == breadcrumbs.lastIndex) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .combinedClickable(onClick = { onNavigateToDir(crumb.path) })
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }

        SquarifiedTreemapCanvas(
            nodes = currentNode.children,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(bottom = 16.dp)
                .clip(RoundedCornerShape(18.dp)),
            onTapNode = { tapped ->
                if (tapped.isDirectory) onNavigateToDir(tapped.path) else onInspectNode(tapped)
            },
            onLongPressNode = { onInspectNode(it) }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiskTreeRowItem(
    node: DiskTreeNode,
    isSelected: Boolean,
    showParentPath: Boolean,
    compact: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onInfoClick: () -> Unit
) {
    val barFraction = if (showParentPath) node.percentOfRoot else node.percentOfParent
    val icon = if (node.isDirectory) Icons.Default.Folder else treeExtensionIcon(node.extension)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = if (compact) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.CheckBox else icon,
                    contentDescription = null,
                    tint = if (node.isDirectory || isSelected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (node.isDirectory) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = if (showParentPath) {
                        node.parentPath
                    } else if (node.isDirectory) {
                        "${node.fileCount} files · ${node.folderCount} folders"
                    } else {
                        "Allocated ${formatBytes(node.allocatedBytes)}"
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatBytes(node.sizeBytes),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f%%", barFraction * 100f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onInfoClick,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = "Details",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(barFraction.coerceIn(0.01f, 1f))
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(
                            if (node.isDirectory) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                        )
                )
            }
        }
    }
}

@Composable
private fun SquarifiedTreemapCanvas(
    nodes: List<DiskTreeNode>,
    modifier: Modifier = Modifier,
    onTapNode: (DiskTreeNode) -> Unit,
    onLongPressNode: (DiskTreeNode) -> Unit
) {
    val borderColor = MaterialTheme.colorScheme.background
    val textColor = Color.White

    BoxWithConstraints(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
    ) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }

        val rects: List<TreemapRect> = remember(nodes, widthPx, heightPx) {
            DiskTreeEngine.computeSquarifiedTreemap(nodes, widthPx, heightPx, maxBlocks = 48)
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(rects) {
                    detectTapGestures(
                        onTap = { offset ->
                            val hit = rects.firstOrNull { r ->
                                offset.x >= r.left && offset.x <= r.right &&
                                    offset.y >= r.top && offset.y <= r.bottom
                            }
                            if (hit != null && !hit.isGroupedOther) {
                                onTapNode(hit.node)
                            }
                        },
                        onLongPress = { offset ->
                            val hit = rects.firstOrNull { r ->
                                offset.x >= r.left && offset.x <= r.right &&
                                    offset.y >= r.top && offset.y <= r.bottom
                            }
                            if (hit != null && !hit.isGroupedOther) {
                                onLongPressNode(hit.node)
                            }
                        }
                    )
                }
        ) {
            for (rect in rects) {
                val fill = if (rect.isGroupedOther) {
                    Color(0xFF424242)
                } else {
                    extensionBlockColor(rect.node.extension, rect.node.isDirectory)
                }
                val topLeft = Offset(rect.left, rect.top)
                val size = Size(rect.width, rect.height)
                drawRect(color = fill, topLeft = topLeft, size = size)
                drawRect(color = borderColor, topLeft = topLeft, size = size, style = Stroke(width = 2f))
            }
        }

        // Crisp labels overlaid on blocks large enough to stay readable
        for (rect in rects) {
            val wDp = with(density) { rect.width.toDp() }
            val hDp = with(density) { rect.height.toDp() }
            if (wDp >= 64.dp && hDp >= 30.dp) {
                val xDp = with(density) { rect.left.toDp() }
                val yDp = with(density) { rect.top.toDp() }
                Box(
                    modifier = Modifier
                        .padding(start = xDp + 4.dp, top = yDp + 3.dp)
                        .width((wDp - 8.dp).coerceAtLeast(1.dp))
                        .height((hDp - 6.dp).coerceAtLeast(1.dp))
                ) {
                    Column {
                        Text(
                            text = rect.node.name,
                            color = textColor,
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (hDp >= 44.dp) {
                            Text(
                                text = formatBytes(rect.node.sizeBytes),
                                color = textColor.copy(alpha = 0.85f),
                                fontSize = 9.sp,
                                lineHeight = 11.sp,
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

private fun extensionBlockColor(extension: String, isDirectory: Boolean): Color {
    if (isDirectory) return Color(0xFF2B2B2B)
    return when (extension.lowercase(Locale.ROOT)) {
        "mp4", "mkv", "mov", "webm", "avi", "3gp" -> Color(0xFF3949AB)
        "jpg", "jpeg", "png", "webp", "heic", "gif", "bmp", "dng" -> Color(0xFF00897B)
        "mp3", "m4a", "flac", "wav", "ogg", "opus" -> Color(0xFF8E24AA)
        "pdf", "docx", "doc", "txt", "md", "rtf", "epub" -> Color(0xFFD84315)
        "zip", "tar", "gz", "tgz", "7z", "rar", "cbz" -> Color(0xFFF9A825)
        "apk", "aab", "dex", "so" -> Color(0xFF546E7A)
        "json", "csv", "tsv", "xml", "yaml", "yml", "xlsx", "db" -> Color(0xFF2E7D32)
        else -> Color(0xFF455A64)
    }
}


@Composable
private fun TreeBottomNavigationBar(
    activeMode: DiskTreeViewMode,
    onSelectMode: (DiskTreeViewMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOf(
        Triple(DiskTreeViewMode.TREE, "Tree", Icons.Default.Folder),
        Triple(DiskTreeViewMode.FILES, "Files", Icons.Default.InsertDriveFile),
        Triple(DiskTreeViewMode.EXTENSIONS, "Types", Icons.Default.BarChart),
        Triple(DiskTreeViewMode.TREEMAP, "Map", Icons.Default.AutoAwesomeMosaic)
    )
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("tree_bottom_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { (mode, label, icon) ->
                val selected = activeMode == mode
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh),
                    label = "tree_nav_item_press"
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
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 32.dp),
                            onClick = { onSelectMode(mode) }
                        )
                        .padding(vertical = 4.dp)
                        .testTag("tree_nav_${label.lowercase(Locale.ROOT)}"),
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
                                .width(if (selected) 52.dp else 36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = label,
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
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private enum class DiskTreeGroupBy(val label: String) {
    NONE("None"),
    TYPE("Type"),
    SIZE("Size")
}

private enum class DiskTreeLayoutMode(val label: String) {
    LIST("List"),
    COMPACT("Compact")
}

private fun treeExtensionIcon(extension: String) = when (extension.lowercase(Locale.ROOT)) {
    "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "dng", "svg" -> Icons.Default.Image
    "mp4", "mkv", "mov", "webm", "avi", "3gp", "m4v" -> Icons.Default.Videocam
    "mp3", "m4a", "flac", "wav", "ogg", "opus", "aac" -> Icons.Default.Audiotrack
    "pdf", "docx", "doc", "txt", "md", "html", "rtf", "epub", "csv", "json", "xml", "xlsx" -> Icons.Default.Description
    "zip", "tar", "gz", "tgz", "7z", "rar", "cbz" -> Icons.Default.Archive
    "apk", "aab" -> Icons.Default.Apps
    else -> Icons.Default.InsertDriveFile
}

private fun groupDiskTreeNodes(
    nodes: List<DiskTreeNode>,
    groupBy: DiskTreeGroupBy
): List<Pair<String?, List<DiskTreeNode>>> {
    if (groupBy == DiskTreeGroupBy.NONE || nodes.isEmpty()) {
        return listOf(null to nodes)
    }
    val map = LinkedHashMap<String, MutableList<DiskTreeNode>>()
    for (node in nodes) {
        val bucket = when (groupBy) {
            DiskTreeGroupBy.NONE -> ""
            DiskTreeGroupBy.TYPE -> when {
                node.isDirectory -> "Folders"
                node.extension.lowercase(Locale.ROOT) in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "dng") -> "Images"
                node.extension.lowercase(Locale.ROOT) in setOf("mp4", "mkv", "mov", "webm", "avi", "3gp") -> "Videos"
                node.extension.lowercase(Locale.ROOT) in setOf("mp3", "m4a", "flac", "wav", "ogg", "opus", "aac") -> "Audio"
                node.extension.lowercase(Locale.ROOT) in setOf("pdf", "docx", "doc", "txt", "md", "html", "rtf", "epub", "csv", "json", "xml", "xlsx") -> "Documents"
                node.extension.lowercase(Locale.ROOT) in setOf("zip", "tar", "gz", "tgz", "7z", "rar", "cbz") -> "Archives"
                node.extension.lowercase(Locale.ROOT) in setOf("apk", "aab") -> "Apps"
                else -> "Other"
            }
            DiskTreeGroupBy.SIZE -> when {
                node.sizeBytes >= 100L * 1024 * 1024 -> "Large (>100 MB)"
                node.sizeBytes >= 10L * 1024 * 1024 -> "Medium (10–100 MB)"
                else -> "Small (<10 MB)"
            }
        }
        map.getOrPut(bucket) { mutableListOf() }.add(node)
    }
    return map.entries.map { it.key to it.value }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiskTreeViewOptionsSheet(
    sortField: DiskTreeSortField,
    sortAscending: Boolean,
    groupBy: DiskTreeGroupBy,
    layoutMode: DiskTreeLayoutMode,
    showInlineTreemap: Boolean,
    showTreemapOption: Boolean,
    onSelectSortField: (DiskTreeSortField) -> Unit,
    onSelectGroupBy: (DiskTreeGroupBy) -> Unit,
    onSelectLayoutMode: (DiskTreeLayoutMode) -> Unit,
    onToggleInlineTreemap: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 1. View section
            Text(
                text = "View",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    Triple(DiskTreeLayoutMode.LIST, "List", Icons.Default.ViewAgenda),
                    Triple(DiskTreeLayoutMode.COMPACT, "Compact", Icons.Default.Notes)
                ).forEach { (mode, label, icon) ->
                    val selected = layoutMode == mode
                    Surface(
                        onClick = { onSelectLayoutMode(mode) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            if (showTreemapOption) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleInlineTreemap(!showInlineTreemap) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesomeMosaic,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Inline treemap",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Switch(
                            checked = showInlineTreemap,
                            onCheckedChange = onToggleInlineTreemap
                        )
                    }
                }
            }

            // 2. Sort By section
            Text(
                text = "Sort By",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DiskTreeSortField.entries.chunked(2).forEach { rowFields ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowFields.forEach { field ->
                            val selected = sortField == field
                            Surface(
                                onClick = { onSelectSortField(field) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = field.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                    )
                                    if (selected) {
                                        Icon(
                                            imageVector = if (sortAscending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                                            contentDescription = if (sortAscending) "Ascending" else "Descending",
                                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (rowFields.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            // 3. Group By section
            Text(
                text = "Group By",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DiskTreeGroupBy.entries.forEach { option ->
                    val selected = groupBy == option
                    Surface(
                        onClick = { onSelectGroupBy(option) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

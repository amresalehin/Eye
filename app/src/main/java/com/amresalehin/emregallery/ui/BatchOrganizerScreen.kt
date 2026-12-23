package com.amresalehin.emregallery.ui

import android.os.Environment
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.AppNotifications
import com.amresalehin.emregallery.batchorganizer.*
import com.amresalehin.emregallery.files.KrokietScanMode
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchOrganizerScreen(
    request: BatchOrganizerRequest = BatchOrganizerRequest(),
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
    onFilesChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val defaultRoot = remember { Environment.getExternalStorageDirectory().absolutePath }

    LaunchedEffect(Unit) {
        BatchOrganizerStore.ensureLoaded(context)
    }

    val presets by BatchOrganizerStore.presets.collectAsStateWithLifecycle()
    val workflows by BatchOrganizerStore.workflows.collectAsStateWithLifecycle()
    val watchers by BatchOrganizerStore.watchers.collectAsStateWithLifecycle()
    val undoBatches by BatchOrganizerStore.undoBatches.collectAsStateWithLifecycle()
    val runLogs by BatchOrganizerStore.runLogs.collectAsStateWithLifecycle()
    val isWatcherServiceRunning by BatchFolderWatcherService.isRunning.collectAsStateWithLifecycle()

    var activeTab by remember(request) { mutableStateOf(request.initialTab) }
    var activeDuplicateMode by remember { mutableStateOf<KrokietScanMode?>(null) }

    var editingPreset by remember { mutableStateOf<BatchPreset?>(null) }
    var previewPreset by remember { mutableStateOf<BatchPreset?>(null) }
    var previewItems by remember { mutableStateOf<List<BatchPreviewItem>>(emptyList()) }
    var manualReviewItems by remember { mutableStateOf<List<BatchPreviewItem>?>(null) }
    var manualReviewFolderPick by remember { mutableStateOf(false) }

    var editingWorkflow by remember { mutableStateOf<BatchWorkflow?>(null) }
    var editingWatcher by remember { mutableStateOf<FolderAutomationRule?>(null) }
    var showTaskerDialog by remember { mutableStateOf(false) }

    var isBusy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var busyProgress by remember { mutableFloatStateOf(0f) }

    // If launched with an explicit tool from a shortcut, open its editor directly
    LaunchedEffect(request.initialTool) {
        val tool = request.initialTool ?: return@LaunchedEffect
        if (tool == BatchActionType.MANUAL_REVIEW) {
            if (request.initialPaths.isNotEmpty()) {
                manualReviewItems = request.initialPaths.map { p ->
                    val f = File(p)
                    BatchPreviewItem(p, f.name, p, f.name, "Review", willChange = false)
                }
            } else {
                manualReviewFolderPick = true
            }
        } else {
            editingPreset = BatchPreset(
                name = tool.label,
                actionType = tool,
                sourceFolders = listOfNotNull(request.initialFolder)
            )
        }
    }

    // Embedded Duplicate / Similar Images (PHash & AverageHash) full-screen view
    val dupMode = activeDuplicateMode
    if (dupMode != null) {
        DuplicateFinderScreen(
            rootPath = request.initialFolder ?: defaultRoot,
            showHidden = false,
            onDeletePaths = { paths ->
                paths.forEach { runCatching { File(it).delete() } }
                onFilesChanged()
                onShowMessage("Deleted ${paths.size} files")
            },
            onBack = { activeDuplicateMode = null },
            onRefreshExplorer = { _ -> onFilesChanged() },
            onMessage = onShowMessage,
            screenTitle = if (dupMode == KrokietScanMode.SIMILAR_IMAGES) "Similar Images" else "Duplicates",
            allowedModes = listOf(dupMode),
            initialMode = dupMode
        )
        return
    }

    fun runPresetWithProgress(preset: BatchPreset) {
        val explicitPaths = request.initialPaths
        val fallbackFolders = if (preset.sourceFolders.isEmpty() && explicitPaths.isEmpty()) {
            listOfNotNull(request.initialFolder)
        } else emptyList()

        val hasSmbSource = preset.sourceType == BatchSourceType.SMB_REMOTE && preset.smbSourceRemoteName.isNotBlank()
        if (!hasSmbSource && preset.sourceFolders.isEmpty() && fallbackFolders.isEmpty() && explicitPaths.isEmpty()) {
            onShowMessage("Add a source folder or SMB remote")
            editingPreset = preset
            return
        }

        scope.launch {
            isBusy = true
            busyLabel = preset.name
            busyProgress = 0f
            try {
                val res = BatchOrganizerEngine.executePreset(
                    context = context,
                    preset = preset,
                    overrideFolders = fallbackFolders,
                    explicitFilePaths = explicitPaths,
                    trigger = "Manual",
                    onProgress = { done, total, _ ->
                        busyProgress = if (total > 0) done.toFloat() / total.toFloat() else 0f
                    }
                )
                if (res.affectedPaths.isNotEmpty()) onFilesChanged()
                val savedSuffix = if (res.bytesSaved > 0L) " · saved ${AppNotifications.formatCompactBytes(res.bytesSaved)}" else ""
                onShowMessage("${res.title}: ${res.processed} done, ${res.skipped} skipped$savedSuffix")
            } finally {
                isBusy = false
            }
        }
    }

    fun openPreviewForPreset(preset: BatchPreset) {
        val explicitPaths = request.initialPaths
        val fallbackFolders = if (preset.sourceFolders.isEmpty() && explicitPaths.isEmpty()) {
            listOfNotNull(request.initialFolder)
        } else emptyList()
        val hasSmbSource = preset.sourceType == BatchSourceType.SMB_REMOTE && preset.smbSourceRemoteName.isNotBlank()
        if (!hasSmbSource && preset.sourceFolders.isEmpty() && fallbackFolders.isEmpty() && explicitPaths.isEmpty()) {
            onShowMessage("Add a source folder or SMB remote")
            editingPreset = preset
            return
        }
        scope.launch {
            isBusy = true
            busyLabel = "Scanning…"
            busyProgress = 0f
            try {
                val items = BatchOrganizerEngine.previewPreset(
                    context = context,
                    preset = preset,
                    overrideFolders = fallbackFolders,
                    explicitFilePaths = explicitPaths
                )
                previewItems = items
                previewPreset = preset
            } finally {
                isBusy = false
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Batch Organizer",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (undoBatches.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                val latest = undoBatches.first()
                                scope.launch {
                                    isBusy = true
                                    busyLabel = "Undoing ${latest.label}…"
                                    try {
                                        val res = BatchOrganizerEngine.undoBatch(context, latest)
                                        onFilesChanged()
                                        onShowMessage("Restored ${res.processed} files")
                                    } finally {
                                        isBusy = false
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.Outlined.Restore, contentDescription = "Undo last batch")
                        }
                    }
                    IconButton(onClick = { showTaskerDialog = true }) {
                        Icon(Icons.Default.Bolt, contentDescription = "Tasker integration")
                    }
                }
            )
        },
        floatingActionButton = {
            when (activeTab) {
                BatchOrganizerTab.PRESETS -> FloatingActionButton(
                    onClick = {
                        editingPreset = BatchPreset(
                            name = "",
                            actionType = BatchActionType.RENAME,
                            sourceFolders = listOfNotNull(request.initialFolder)
                        )
                    },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                ) {
                    Icon(Icons.Default.Add, contentDescription = "New preset")
                }
                BatchOrganizerTab.WORKFLOWS -> FloatingActionButton(
                    onClick = {
                        editingWorkflow = BatchWorkflow(name = "")
                    },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                ) {
                    Icon(Icons.Default.Add, contentDescription = "New workflow")
                }
                BatchOrganizerTab.WATCHERS -> FloatingActionButton(
                    onClick = {
                        editingWatcher = FolderAutomationRule(
                            name = "",
                            watchFolderPath = request.initialFolder.orEmpty(),
                            presetId = presets.firstOrNull()?.id
                        )
                    },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                ) {
                    Icon(Icons.Default.Add, contentDescription = "New folder automation")
                }
                else -> Unit
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Single compact horizontal tab chip row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BatchOrganizerTab.entries.forEach { tab ->
                    BatchChoicePill(
                        label = tab.label,
                        selected = activeTab == tab,
                        onClick = { activeTab = tab }
                    )
                }
            }

            if (isBusy) {
                LinearProgressIndicator(
                    progress = { busyProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            when (activeTab) {
                BatchOrganizerTab.PRESETS -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(presets, key = { it.id }) { preset ->
                            PresetCard(
                                preset = preset,
                                onEdit = { editingPreset = preset },
                                onPreview = { openPreviewForPreset(preset) },
                                onRun = { runPresetWithProgress(preset) },
                                onDelete = { BatchOrganizerStore.deletePreset(context, preset.id) }
                            )
                        }
                    }
                }

                BatchOrganizerTab.WORKFLOWS -> {
                    if (workflows.isEmpty()) {
                        EmptyStateBox("No workflows")
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(workflows, key = { it.id }) { wf ->
                                WorkflowCard(
                                    workflow = wf,
                                    onEdit = { editingWorkflow = wf },
                                    onToggle = { enabled ->
                                        BatchOrganizerStore.upsertWorkflow(context, wf.copy(enabled = enabled))
                                        BatchWorkflowScheduler.syncScheduledWorkflows(context)
                                    },
                                    onRunNow = {
                                        scope.launch {
                                            isBusy = true
                                            busyLabel = wf.name
                                            try {
                                                val res = BatchOrganizerEngine.executeWorkflow(context, wf)
                                                if (res.affectedPaths.isNotEmpty()) onFilesChanged()
                                                onShowMessage("${wf.name}: ${res.processed} done")
                                            } finally {
                                                isBusy = false
                                            }
                                        }
                                    },
                                    onDelete = {
                                        BatchOrganizerStore.deleteWorkflow(context, wf.id)
                                        BatchWorkflowScheduler.syncScheduledWorkflows(context)
                                    }
                                )
                            }
                        }
                    }
                }

                BatchOrganizerTab.WATCHERS -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (isWatcherServiceRunning) "Monitor active" else "Monitor idle",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    TextButton(onClick = { BatchWorkflowScheduler.syncFolderWatchers(context) }) {
                                        Text("Sync")
                                    }
                                }
                            }
                        }
                        if (watchers.isEmpty()) {
                            item { EmptyStateBox("No folder automations") }
                        } else {
                            items(watchers, key = { it.id }) { rule ->
                                WatcherCard(
                                    rule = rule,
                                    targetName = presets.firstOrNull { it.id == rule.presetId }?.name
                                        ?: workflows.firstOrNull { it.id == rule.workflowId }?.name
                                        ?: "Unlinked",
                                    onEdit = { editingWatcher = rule },
                                    onToggle = { enabled ->
                                        BatchOrganizerStore.upsertWatcher(context, rule.copy(enabled = enabled))
                                        BatchWorkflowScheduler.syncFolderWatchers(context)
                                    },
                                    onDelete = {
                                        BatchOrganizerStore.deleteWatcher(context, rule.id)
                                        BatchWorkflowScheduler.syncFolderWatchers(context)
                                    }
                                )
                            }
                        }
                    }
                }

                BatchOrganizerTab.TOOLS -> {
                    val toolTiles = remember {
                        listOf(
                            Triple<BatchActionType?, String, ImageVector>(null, "Duplicates", Icons.Default.ContentCopy),
                            Triple<BatchActionType?, String, ImageVector>(null, "Similar", Icons.Default.PhotoLibrary),
                            Triple(BatchActionType.MANUAL_REVIEW, "Manual Review", Icons.Outlined.Edit),
                            Triple(BatchActionType.EXIF_EDIT, "EXIF Editor", Icons.Outlined.Tune),
                            Triple(BatchActionType.DATE_SHIFT, "Shift Date", Icons.Default.Schedule),
                            Triple(BatchActionType.DATE_SET_INCREMENT, "Set Date", Icons.Default.CalendarMonth),
                            Triple(BatchActionType.PARSE_DATE_FROM_FILENAME, "Filename Date", Icons.Default.SortByAlpha),
                            Triple(BatchActionType.FIX_FILE_MODIFIED_DATE, "Fix Modified", Icons.Default.History),
                            Triple(BatchActionType.GPX_GEOTAG, "GPX Geotag", Icons.Default.AddLocationAlt),
                            Triple(BatchActionType.ADD_EXIF_THUMBNAILS, "Thumbnails", Icons.Default.Photo),
                            Triple(BatchActionType.OPTIMIZE_IMAGES, "Optimize WebP", Icons.Default.HighQuality),
                            Triple(BatchActionType.MOVE_COPY, "Move / SMB", Icons.Default.DriveFileMove)
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(toolTiles.chunked(2)) { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                pair.forEach { (action, label, icon) ->
                                    ToolGridTile(
                                        title = label,
                                        icon = icon,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            when {
                                                action == null && label == "Duplicates" ->
                                                    activeDuplicateMode = KrokietScanMode.DUPLICATES
                                                action == null ->
                                                    activeDuplicateMode = KrokietScanMode.SIMILAR_IMAGES
                                                action == BatchActionType.MANUAL_REVIEW -> {
                                                    if (request.initialPaths.isNotEmpty()) {
                                                        manualReviewItems = request.initialPaths.map { p ->
                                                            val f = File(p)
                                                            BatchPreviewItem(p, f.name, p, f.name, "Review", willChange = false)
                                                        }
                                                    } else {
                                                        manualReviewFolderPick = true
                                                    }
                                                }
                                                else -> {
                                                    editingPreset = BatchPreset(
                                                        name = label,
                                                        actionType = action,
                                                        sourceFolders = listOfNotNull(request.initialFolder)
                                                    )
                                                }
                                            }
                                        }
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                BatchOrganizerTab.LOGS -> {
                    if (runLogs.isEmpty()) {
                        EmptyStateBox("No activity yet")
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(onClick = { BatchOrganizerStore.clearRunLogs(context) }) {
                                        Text("Clear")
                                    }
                                }
                            }
                            items(runLogs, key = { it.id }) { log ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(log.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                            Text(
                                                log.trigger,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            log.summary,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(log.timestampMillis)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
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

    // Dialogs
    editingPreset?.let { preset ->
        BatchPresetEditorDialog(
            initialPreset = preset,
            onSave = { updated ->
                BatchOrganizerStore.upsertPreset(context, updated)
                editingPreset = null
            },
            onSaveAndPreview = { updated ->
                BatchOrganizerStore.upsertPreset(context, updated)
                editingPreset = null
                openPreviewForPreset(updated)
            },
            onDismiss = { editingPreset = null }
        )
    }

    previewPreset?.let { preset ->
        BatchPreviewDialog(
            title = preset.name,
            items = previewItems,
            onConfirmRun = {
                previewPreset = null
                runPresetWithProgress(preset)
            },
            onDismiss = { previewPreset = null }
        )
    }

    if (manualReviewFolderPick) {
        FolderPickerDialog(
            initialPath = request.initialFolder ?: defaultRoot,
            title = "Select folder to review",
            onSelect = { folderPath ->
                manualReviewFolderPick = false
                val files = File(folderPath).listFiles()
                    ?.filter { it.isFile && !it.name.startsWith(".") }
                    ?.sortedBy { it.name.lowercase(Locale.ROOT) }
                    ?: emptyList()
                manualReviewItems = files.map { f ->
                    BatchPreviewItem(f.absolutePath, f.name, f.absolutePath, f.name, "Review", willChange = false)
                }
            },
            onDismiss = { manualReviewFolderPick = false }
        )
    }

    manualReviewItems?.let { items ->
        ManualReviewDialog(
            initialItems = items,
            onApply = { updated ->
                manualReviewItems = null
                scope.launch {
                    isBusy = true
                    busyLabel = "Applying…"
                    try {
                        val res = BatchOrganizerEngine.executeManualReview(context, updated)
                        if (res.affectedPaths.isNotEmpty()) onFilesChanged()
                        onShowMessage("Applied ${res.processed} changes")
                    } finally {
                        isBusy = false
                    }
                }
            },
            onDismiss = { manualReviewItems = null }
        )
    }

    editingWorkflow?.let { wf ->
        WorkflowEditorDialog(
            initialWorkflow = wf,
            availablePresets = presets,
            onSave = { updated ->
                BatchOrganizerStore.upsertWorkflow(context, updated)
                BatchWorkflowScheduler.syncScheduledWorkflows(context)
                editingWorkflow = null
            },
            onDismiss = { editingWorkflow = null }
        )
    }

    editingWatcher?.let { rule ->
        WatcherEditorDialog(
            initialRule = rule,
            presets = presets,
            workflows = workflows,
            onSave = { updated ->
                BatchOrganizerStore.upsertWatcher(context, updated)
                BatchWorkflowScheduler.syncFolderWatchers(context)
                editingWatcher = null
            },
            onDismiss = { editingWatcher = null }
        )
    }

    if (showTaskerDialog) {
        TaskerIntegrationDialog(
            presets = presets,
            workflows = workflows,
            onCopy = onShowMessage,
            onDismiss = { showTaskerDialog = false }
        )
    }
}

@Composable
private fun PresetCard(
    preset: BatchPreset,
    onEdit: () -> Unit,
    onPreview: () -> Unit,
    onRun: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preset.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val sourceBadge = when {
                    preset.sourceType == BatchSourceType.SMB_REMOTE && preset.smbSourceRemoteName.isNotBlank() ->
                        " · SMB:${preset.smbSourceRemoteName}"
                    preset.sourceFolders.isNotEmpty() ->
                        " · ${preset.sourceFolders.size} folder${if (preset.sourceFolders.size == 1) "" else "s"}"
                    else -> ""
                }
                Text(
                    text = "${preset.actionType.shortLabel}$sourceBadge",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onPreview, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Visibility, contentDescription = "Preview", modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onRun, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = "Run", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun WorkflowCard(
    workflow: BatchWorkflow,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(workflow.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                val sched = when (workflow.schedule.mode) {
                    WorkflowScheduleMode.MANUAL -> "Manual"
                    WorkflowScheduleMode.INTERVAL -> "Every ${workflow.schedule.intervalHours}h"
                    WorkflowScheduleMode.WEEKLY -> String.format(Locale.US, "%02d:%02d", workflow.schedule.hourOfDay, workflow.schedule.minute)
                }
                Text(
                    "${workflow.presetIds.size} steps · $sched",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onRunNow, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = "Run", modifier = Modifier.size(20.dp))
            }
            Switch(checked = workflow.enabled, onCheckedChange = onToggle)
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun WatcherCard(
    rule: FolderAutomationRule,
    targetName: String,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(rule.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "${rule.watchFolderPath.substringAfterLast('/')} → $targetName",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Switch(checked = rule.enabled, onCheckedChange = onToggle)
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun ToolGridTile(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .height(92.dp)
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EmptyStateBox(label: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 64.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

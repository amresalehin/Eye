package com.amresalehin.emre.batchorganizer

import android.os.Environment
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.AppNotifications
import com.amresalehin.emre.files.duplicates.CleanupScanMode
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
import androidx.compose.material3.ExperimentalMaterial3Api
import com.amresalehin.emre.files.explorer.FileToolFloatingTopBar
import com.amresalehin.emre.files.duplicates.DuplicateFinderScreen
import com.amresalehin.emre.files.duplicates.FolderPickerDialog
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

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
    var activeDuplicateMode by remember { mutableStateOf<CleanupScanMode?>(null) }

    val isStandaloneTool = request.standaloneMode &&
        request.initialTool != null &&
        request.initialTool != BatchActionType.MANUAL_REVIEW
    var editingPreset by remember(request) {
        mutableStateOf(
            if (isStandaloneTool) {
                BatchPreset(
                    name = request.initialTool!!.label,
                    actionType = request.initialTool,
                    sourceFolders = listOfNotNull(request.initialFolder)
                )
            } else null
        )
    }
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
        } else if (editingPreset == null) {
            editingPreset = BatchPreset(
                name = tool.label,
                actionType = tool,
                sourceFolders = listOfNotNull(request.initialFolder)
            )
        }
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

        val appCtx = context.applicationContext
        BatchScreenBgScope.launch {
            isBusy = true
            busyLabel = preset.name
            busyProgress = 0f
            try {
                val res = BatchOrganizerEngine.executePreset(
                    context = appCtx,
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
        val appCtx = context.applicationContext
        BatchScreenBgScope.launch {
            isBusy = true
            busyLabel = "Scanning…"
            busyProgress = 0f
            try {
                val items = BatchOrganizerEngine.previewPreset(
                    context = appCtx,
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

    // Dedicated edge-to-edge full-screen subscreens (never floating Dialog modals)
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
            screenTitle = if (dupMode == CleanupScanMode.SIMILAR_IMAGES) "Similar Images" else "Duplicates",
            allowedModes = listOf(dupMode),
            initialMode = dupMode
        )
        return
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
        return
    }

    editingPreset?.let { preset ->
        BatchPresetEditorDialog(
            initialPreset = preset,
            titleOverride = if (isStandaloneTool) request.initialTool?.label else null,
            lockActionType = isStandaloneTool,
            enableBackHandler = !isStandaloneTool,
            isBusy = isBusy,
            busyProgress = busyProgress,
            onSave = { updated ->
                BatchOrganizerStore.upsertPreset(context, updated)
                onShowMessage("Saved ${updated.name}")
                if (isStandaloneTool) {
                    onBack()
                } else {
                    editingPreset = null
                }
            },
            onSaveAndPreview = { updated ->
                BatchOrganizerStore.upsertPreset(context, updated)
                if (isStandaloneTool) {
                    editingPreset = updated
                } else {
                    editingPreset = null
                }
                openPreviewForPreset(updated)
            },
            onDismiss = {
                if (isStandaloneTool) {
                    onBack()
                } else {
                    editingPreset = null
                }
            }
        )
        return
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
        return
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
        return
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("batch_organizer_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = if (request.standaloneMode) activeTab.label else "Batch Organizer",
                onBack = onBack,
                actions = {
                    if (undoBatches.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                val latest = undoBatches.first()
                                val appCtx = context.applicationContext
                                BatchScreenBgScope.launch {
                                    isBusy = true
                                    busyLabel = "Undoing ${latest.label}…"
                                    try {
                                        val res = BatchOrganizerEngine.undoBatch(appCtx, latest)
                                        onFilesChanged()
                                        onShowMessage("Restored ${res.processed} files")
                                    } finally {
                                        isBusy = false
                                    }
                                }
                            }
                        ) {
                            Icon(
                                Icons.Outlined.Restore,
                                contentDescription = "Undo last batch",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    IconButton(onClick = { showTaskerDialog = true }) {
                        Icon(
                            Icons.Outlined.Bolt,
                            contentDescription = "Tasker integration",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (!request.standaloneMode) {
                BatchOrganizerBottomNavigationBar(
                    activeTab = activeTab,
                    onSelectTab = { activeTab = it },
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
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
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "New preset")
                }
                BatchOrganizerTab.WORKFLOWS -> FloatingActionButton(
                    onClick = {
                        editingWorkflow = BatchWorkflow(name = "")
                    },
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "New workflow")
                }
                BatchOrganizerTab.WATCHERS -> FloatingActionButton(
                    onClick = {
                        editingWatcher = FolderAutomationRule(
                            name = "",
                            watchFolderPath = request.initialFolder.orEmpty(),
                            presetId = presets.firstOrNull()?.id
                        )
                    },
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "New folder automation")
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
            if (isBusy) {
                LinearProgressIndicator(
                    progress = { busyProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            }

            val batchHaptic = LocalHapticFeedback.current
            val batchPullState = rememberPullToRefreshState()
            var isRefreshingBatch by remember { mutableStateOf(false) }
            PullToRefreshBox(
                isRefreshing = isRefreshingBatch,
                onRefresh = {
                    batchHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    scope.launch {
                        isRefreshingBatch = true
                        withContext(Dispatchers.IO) {
                            BatchOrganizerStore.ensureLoaded(context)
                        }
                        onFilesChanged()
                        kotlinx.coroutines.delay(300L)
                        isRefreshingBatch = false
                    }
                },
                modifier = Modifier.fillMaxSize(),
                state = batchPullState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = batchPullState,
                        isRefreshing = isRefreshingBatch,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            ) {
            when (activeTab) {
                BatchOrganizerTab.PRESETS -> {
                    val listState = rememberLazyListState()
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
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
                        HomeFastScrollbar(
                            listState = listState,
                            topContentPadding = 8.dp,
                            bottomContentPadding = 96.dp,
                            thumbColor = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                BatchOrganizerTab.WORKFLOWS -> {
                    if (workflows.isEmpty()) {
                        EmptyStateBox("No workflows")
                    } else {
                        val listState = rememberLazyListState()
                        Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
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
                                        val appCtx = context.applicationContext
                                        BatchScreenBgScope.launch {
                                            isBusy = true
                                            busyLabel = wf.name
                                            try {
                                                val res = BatchOrganizerEngine.executeWorkflow(appCtx, wf)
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
                        HomeFastScrollbar(
                            listState = listState,
                            topContentPadding = 8.dp,
                            bottomContentPadding = 96.dp,
                            thumbColor = MaterialTheme.colorScheme.primary
                        )
                        }
                    }
                }

                BatchOrganizerTab.WATCHERS -> {
                    val listState = rememberLazyListState()
                    Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                tonalElevation = 2.dp,
                                shadowElevation = 3.5.dp,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Visibility,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                        Text(
                                            text = if (isWatcherServiceRunning) "Monitor active" else "Monitor idle",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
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
                    HomeFastScrollbar(
                        listState = listState,
                        topContentPadding = 8.dp,
                        bottomContentPadding = 96.dp,
                        thumbColor = MaterialTheme.colorScheme.primary
                    )
                    }
                }

                BatchOrganizerTab.TOOLS -> {
                    val toolTiles = remember {
                        listOf(
                            Triple<BatchActionType?, String, ImageVector>(null, "Duplicates", Icons.Outlined.ContentCopy),
                            Triple<BatchActionType?, String, ImageVector>(null, "Similar", Icons.Outlined.PhotoAlbum),
                            Triple(BatchActionType.MANUAL_REVIEW, "Manual Review", Icons.Outlined.Edit),
                            Triple(BatchActionType.EXIF_EDIT, "EXIF Editor", Icons.Outlined.Tune),
                            Triple(BatchActionType.DATE_SHIFT, "Shift Date", Icons.Outlined.Schedule),
                            Triple(BatchActionType.DATE_SET_INCREMENT, "Set Date", Icons.Outlined.DateRange),
                            Triple(BatchActionType.PARSE_DATE_FROM_FILENAME, "Filename Date", Icons.Outlined.SortByAlpha),
                            Triple(BatchActionType.FIX_FILE_MODIFIED_DATE, "Fix Modified", Icons.Outlined.History),
                            Triple(BatchActionType.GPX_GEOTAG, "GPX Geotag", Icons.Outlined.LocationOn),
                            Triple(BatchActionType.ADD_EXIF_THUMBNAILS, "Thumbnails", Icons.Outlined.Photo),
                            Triple(BatchActionType.OPTIMIZE_IMAGES, "Optimize WebP", Icons.Outlined.AutoAwesome),
                            Triple(BatchActionType.MOVE_COPY, "Move / SMB", Icons.Outlined.DriveFileMove)
                        )
                    }
                    val listState = rememberLazyListState()
                    Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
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
                                                    activeDuplicateMode = CleanupScanMode.DUPLICATES
                                                action == null ->
                                                    activeDuplicateMode = CleanupScanMode.SIMILAR_IMAGES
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
                    HomeFastScrollbar(
                        listState = listState,
                        topContentPadding = 8.dp,
                        bottomContentPadding = 24.dp,
                        thumbColor = MaterialTheme.colorScheme.primary
                    )
                    }
                }

                BatchOrganizerTab.LOGS -> {
                    if (runLogs.isEmpty()) {
                        EmptyStateBox("No activity yet")
                    } else {
                        val listState = rememberLazyListState()
                        Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(onClick = { BatchOrganizerStore.clearRunLogs(context) }) {
                                        Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Clear")
                                    }
                                }
                            }
                            items(runLogs, key = { it.id }) { log ->
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    tonalElevation = 2.dp,
                                    shadowElevation = 3.5.dp,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                log.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                                            )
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
                        HomeFastScrollbar(
                            listState = listState,
                            topContentPadding = 8.dp,
                            bottomContentPadding = 24.dp,
                            thumbColor = MaterialTheme.colorScheme.primary
                        )
                        }
                    }
                }
            }
            }
        }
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
private fun BatchOrganizerBottomNavigationBar(
    activeTab: BatchOrganizerTab,
    onSelectTab: (BatchOrganizerTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val tabIcons = remember {
        mapOf(
            BatchOrganizerTab.PRESETS to Icons.Outlined.Tune,
            BatchOrganizerTab.WORKFLOWS to Icons.Outlined.PlayArrow,
            BatchOrganizerTab.WATCHERS to Icons.Outlined.Visibility,
            BatchOrganizerTab.TOOLS to Icons.Outlined.Build,
            BatchOrganizerTab.LOGS to Icons.Outlined.History
        )
    }
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("batch_organizer_bottom_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BatchOrganizerTab.entries.forEach { tab ->
                val selected = activeTab == tab
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessHigh
                    ),
                    label = "batch_nav_item_press"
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
                            onClick = { onSelectTab(tab) }
                        )
                        .padding(vertical = 4.dp)
                        .testTag("batch_nav_${tab.label.lowercase(Locale.ROOT)}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                            modifier = Modifier
                                .height(30.dp)
                                .width(if (selected) 52.dp else 36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = tabIcons[tab] ?: Icons.Outlined.Tune,
                                    contentDescription = tab.label,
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
                            text = tab.label,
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

@Composable
private fun PresetCard(
    preset: BatchPreset,
    onEdit: () -> Unit,
    onPreview: () -> Unit,
    onRun: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        onClick = onEdit,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 3.5.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preset.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPreview, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Visibility, contentDescription = "Preview", modifier = Modifier.size(18.dp))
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
        onClick = onEdit,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 3.5.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    workflow.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                val sched = when (workflow.schedule.mode) {
                    WorkflowScheduleMode.MANUAL -> "Manual"
                    WorkflowScheduleMode.INTERVAL -> "Every ${workflow.schedule.intervalHours}h"
                    WorkflowScheduleMode.WEEKLY -> String.format(Locale.US, "%02d:%02d", workflow.schedule.hourOfDay, workflow.schedule.minute)
                }
                Text(
                    "${workflow.presetIds.size} steps · $sched",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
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
        onClick = onEdit,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 3.5.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Visibility,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    rule.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    "${rule.watchFolderPath.substringAfterLast('/')} → $targetName",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = rule.enabled, onCheckedChange = onToggle)
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Delete", modifier = Modifier.size(18.dp))
                }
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
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 3.5.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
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

private val BatchScreenBgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

package com.amresalehin.emregallery.ui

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
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Restore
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
import com.amresalehin.emregallery.datefixer.*
import com.amresalehin.emregallery.metadata.RealExifToolBridge
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateFixerScreen(
    request: DateFixerRequest = DateFixerRequest(),
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
    onFilesChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val storageRoot = remember { DateFixerEngine.defaultStorageRoot().absolutePath }

    LaunchedEffect(Unit) {
        DateFixerStore.ensureLoaded(context)
    }

    val undoBatches by DateFixerStore.undoBatches.collectAsStateWithLifecycle()
    val customPatterns by DateFixerStore.customPatterns.collectAsStateWithLifecycle()
    val filterConfig by DateFixerStore.filterConfig.collectAsStateWithLifecycle()
    val exifToolAvailable = remember { RealExifToolBridge.isAvailable(context) }

    var activeTab by remember(request) { mutableStateOf(request.initialTab) }
    var selectedPaths by remember(request) {
        mutableStateOf(
            request.initialPaths.ifEmpty {
                listOf(File(storageRoot, "DCIM").absolutePath).filter { File(it).exists() }
            }
        )
    }

    var assistantReport by remember { mutableStateOf<AssistantScanReport?>(null) }
    var assistantFixCreationOrder by remember { mutableStateOf(false) }

    var previewMode by remember { mutableStateOf<DateFixerMode?>(null) }
    var previewTitle by remember { mutableStateOf("") }
    var previewItems by remember { mutableStateOf<List<DateFixerPreviewItem>>(emptyList()) }
    var previewArchiveConfig by remember { mutableStateOf<ArchiveRestoreConfig?>(null) }

    var showFolderPicker by remember { mutableStateOf(false) }
    var showFilterDialog by remember { mutableStateOf(false) }
    var showFilenameDialog by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var showUtcDialog by remember { mutableStateOf(false) }
    var showCreationOrderDialog by remember { mutableStateOf(false) }

    var archiveConfig by remember {
        mutableStateOf(
            ArchiveRestoreConfig(
                outputFolderPath = File(storageRoot, "Pictures/Restored").absolutePath,
                useExifTool = filterConfig.useExifTool
            )
        )
    }
    var showArchiveSourcePicker by remember { mutableStateOf(false) }
    var showArchiveOutputPicker by remember { mutableStateOf(false) }

    var isBusy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var busyProgress by remember { mutableFloatStateOf(0f) }

    fun runWithProgress(label: String, block: suspend ((Int, Int) -> Unit) -> Unit) {
        if (isBusy) return
        scope.launch {
            isBusy = true
            busyLabel = label
            busyProgress = 0f
            try {
                block { done, total ->
                    busyProgress = if (total > 0) done.toFloat() / total.toFloat() else 0f
                }
            } finally {
                isBusy = false
                busyLabel = ""
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Text(
                        text = "Date Fixer",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (undoBatches.isNotEmpty()) {
                        IconButton(onClick = { activeTab = DateFixerTab.HISTORY }) {
                            Icon(Icons.Outlined.Restore, contentDescription = "Undo history")
                        }
                    }
                    IconButton(onClick = { showFilterDialog = true }) {
                        Icon(Icons.Outlined.Tune, contentDescription = "Filters")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isBusy) {
                LinearProgressIndicator(
                    progress = { busyProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
                if (busyLabel.isNotBlank()) {
                    Text(
                        text = busyLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
            }

            // Single compact pill row below top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DateFixerTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val label = if (tab == DateFixerTab.HISTORY && undoBatches.isNotEmpty()) {
                        "${tab.label} (${undoBatches.size})"
                    } else tab.label
                    DateFixerChoicePill(
                        label = label,
                        selected = selected,
                        onClick = { activeTab = tab }
                    )
                }
            }

            when (activeTab) {
                DateFixerTab.ASSISTANT -> {
                    AssistantTabContent(
                        selectedPaths = selectedPaths,
                        storageRoot = storageRoot,
                        report = assistantReport,
                        fixCreationOrderAfter = assistantFixCreationOrder,
                        onToggleFixCreationOrder = { assistantFixCreationOrder = it },
                        onAddFolder = { showFolderPicker = true },
                        onQuickAddFolder = { path ->
                            if (path !in selectedPaths) selectedPaths = selectedPaths + path
                        },
                        onRemoveFolder = { path -> selectedPaths = selectedPaths - path },
                        onScan = {
                            if (selectedPaths.isEmpty()) {
                                onShowMessage("Select a folder first")
                                return@AssistantTabContent
                            }
                            runWithProgress("Scanning files...") { onProg ->
                                val rep = DateFixerEngine.runAssistantScan(
                                    context = context,
                                    paths = selectedPaths,
                                    filter = filterConfig,
                                    filenameConfig = FilenameParseConfig(
                                        customPatterns = customPatterns,
                                        writeMetadata = filterConfig.writeMetadataTags,
                                        writeExifOffsetAndGpsTime = filterConfig.writeExifOffsetAndGpsTime
                                    ),
                                    onProgress = onProg
                                )
                                assistantReport = rep
                            }
                        },
                        onPreviewReport = { rep ->
                            previewMode = DateFixerMode.METADATA
                            previewTitle = "Assistant Preview"
                            previewArchiveConfig = null
                            previewItems = rep.previewItems
                        },
                        onApplyAll = { rep ->
                            runWithProgress("Fixing dates...") { onProg ->
                                val res = DateFixerEngine.applyPreviewItems(
                                    context = context,
                                    mode = DateFixerMode.METADATA,
                                    items = rep.previewItems,
                                    useExifTool = filterConfig.useExifTool,
                                    writeExifOffsetAndGpsTime = filterConfig.writeExifOffsetAndGpsTime,
                                    onProgress = onProg
                                )
                                var extra = ""
                                if (assistantFixCreationOrder && res.fixedCount > 0) {
                                    val orderItems = DateFixerEngine.previewCreationOrder(
                                        context = context,
                                        paths = selectedPaths,
                                        filter = filterConfig
                                    )
                                    val ordRes = DateFixerEngine.applyCreationOrderRewrite(
                                        context = context,
                                        orderedItems = orderItems,
                                        onProgress = onProg
                                    )
                                    extra = " · Reordered ${ordRes.fixedCount}"
                                }
                                assistantReport = null
                                onFilesChanged()
                                onShowMessage("Fixed ${res.fixedCount} files$extra")
                            }
                        }
                    )
                }

                DateFixerTab.TOOLS -> {
                    ToolsTabContent(
                        selectedPaths = selectedPaths,
                        storageRoot = storageRoot,
                        exifToolAvailable = exifToolAvailable,
                        filterConfig = filterConfig,
                        onAddFolder = { showFolderPicker = true },
                        onQuickAddFolder = { path ->
                            if (path !in selectedPaths) selectedPaths = selectedPaths + path
                        },
                        onRemoveFolder = { path -> selectedPaths = selectedPaths - path },
                        onRunMetadata = {
                            if (selectedPaths.isEmpty()) {
                                onShowMessage("Select a folder first")
                                return@ToolsTabContent
                            }
                            runWithProgress("Reading metadata...") { onProg ->
                                val items = DateFixerEngine.previewMetadataFix(
                                    context = context,
                                    paths = selectedPaths,
                                    filter = filterConfig,
                                    onProgress = onProg
                                )
                                previewMode = DateFixerMode.METADATA
                                previewTitle = "Metadata Preview"
                                previewArchiveConfig = null
                                previewItems = items
                            }
                        },
                        onOpenFilename = {
                            if (selectedPaths.isEmpty()) {
                                onShowMessage("Select a folder first")
                                return@ToolsTabContent
                            }
                            showFilenameDialog = true
                        },
                        onRunWhatsApp = {
                            runWithProgress("Scanning WhatsApp...") { onProg ->
                                val items = DateFixerEngine.previewWhatsAppFix(
                                    paths = selectedPaths.filter { it.contains("WhatsApp", true) },
                                    filter = filterConfig,
                                    injectMetadata = true,
                                    onProgress = onProg
                                )
                                if (items.isEmpty()) {
                                    onShowMessage("No WhatsApp media found")
                                } else {
                                    previewMode = DateFixerMode.WHATSAPP
                                    previewTitle = "WhatsApp Fix (${items.size})"
                                    previewArchiveConfig = null
                                    previewItems = items
                                }
                            }
                        },
                        onOpenManual = {
                            if (selectedPaths.isEmpty()) {
                                onShowMessage("Select a folder first")
                                return@ToolsTabContent
                            }
                            showManualDialog = true
                        },
                        onOpenCreationOrder = {
                            if (selectedPaths.isEmpty()) {
                                onShowMessage("Select a folder first")
                                return@ToolsTabContent
                            }
                            showCreationOrderDialog = true
                        },
                        onOpenUtc = {
                            if (selectedPaths.isEmpty()) {
                                onShowMessage("Select a folder first")
                                return@ToolsTabContent
                            }
                            showUtcDialog = true
                        },
                        onOpenFilters = { showFilterDialog = true }
                    )
                }

                DateFixerTab.ARCHIVES -> {
                    ArchivesTabContent(
                        config = archiveConfig,
                        onUpdateConfig = { archiveConfig = it },
                        onPickSource = { showArchiveSourcePicker = true },
                        onPickOutput = { showArchiveOutputPicker = true },
                        onPreviewArchive = {
                            if (archiveConfig.archiveOrFolderPath.isBlank()) {
                                onShowMessage("Select an archive or folder first")
                                return@ArchivesTabContent
                            }
                            runWithProgress("Scanning archive...") { _ ->
                                val cfg = archiveConfig.copy(
                                    useExifTool = filterConfig.useExifTool,
                                    writeExifOffsetAndGpsTime = filterConfig.writeExifOffsetAndGpsTime
                                )
                                val items = DateFixerArchiveEngine.previewArchive(cfg)
                                if (items.isEmpty()) {
                                    onShowMessage("No media found in archive")
                                } else {
                                    previewMode = DateFixerMode.ARCHIVE
                                    previewTitle = "${cfg.sourceType.label} (${items.size})"
                                    previewArchiveConfig = cfg
                                    previewItems = items
                                }
                            }
                        }
                    )
                }

                DateFixerTab.HISTORY -> {
                    HistoryTabContent(
                        batches = undoBatches,
                        onUndo = { batch ->
                            runWithProgress("Restoring timestamps...") { onProg ->
                                val (restored, failed) = DateFixerEngine.undoBatch(context, batch, onProg)
                                onFilesChanged()
                                onShowMessage(
                                    if (failed == 0) "Restored $restored files"
                                    else "Restored $restored, failed $failed"
                                )
                            }
                        },
                        onClearAll = {
                            DateFixerStore.clearUndoHistory(context)
                            onShowMessage("History cleared")
                        }
                    )
                }
            }
        }
    }

    if (showFolderPicker) {
        FolderPickerDialog(
            initialPath = selectedPaths.lastOrNull() ?: storageRoot,
            title = "Select Folder",
            onSelect = { path ->
                if (path !in selectedPaths) selectedPaths = selectedPaths + path
                showFolderPicker = false
            },
            onDismiss = { showFolderPicker = false }
        )
    }

    if (showFilterDialog) {
        DateFixerFilterDialog(
            current = filterConfig,
            onSave = {
                DateFixerStore.updateFilterConfig(context, it)
                showFilterDialog = false
            },
            onDismiss = { showFilterDialog = false }
        )
    }

    if (showFilenameDialog) {
        DateFixerFilenameConfigDialog(
            initial = FilenameParseConfig(
                customPatterns = customPatterns,
                writeMetadata = filterConfig.writeMetadataTags,
                writeExifOffsetAndGpsTime = filterConfig.writeExifOffsetAndGpsTime
            ),
            savedPatterns = customPatterns,
            onSaveCustomPattern = { DateFixerStore.saveCustomPattern(context, it) },
            onDeleteCustomPattern = { DateFixerStore.deleteCustomPattern(context, it) },
            onRunPreview = { cfg ->
                showFilenameDialog = false
                runWithProgress("Parsing filenames...") { onProg ->
                    val items = DateFixerEngine.previewFilenameFix(
                        context = context,
                        paths = selectedPaths,
                        filter = filterConfig,
                        config = cfg,
                        onProgress = onProg
                    )
                    previewMode = DateFixerMode.FILENAME
                    previewTitle = "Filename Preview"
                    previewArchiveConfig = null
                    previewItems = items
                }
            },
            onDismiss = { showFilenameDialog = false }
        )
    }

    if (showManualDialog) {
        DateFixerManualEditDialog(
            initial = ManualEditConfig(
                writeMetadata = filterConfig.writeMetadataTags,
                writeExifOffsetAndGpsTime = filterConfig.writeExifOffsetAndGpsTime
            ),
            onRunPreview = { cfg ->
                showManualDialog = false
                runWithProgress("Preparing manual edit...") { _ ->
                    val items = DateFixerEngine.previewManualEdit(
                        paths = selectedPaths,
                        filter = filterConfig,
                        config = cfg
                    )
                    previewMode = DateFixerMode.MANUAL
                    previewTitle = "Manual Edit (${cfg.mode.label})"
                    previewArchiveConfig = null
                    previewItems = items
                }
            },
            onDismiss = { showManualDialog = false }
        )
    }

    if (showUtcDialog) {
        DateFixerUtcConfigDialog(
            initial = UtcConversionConfig(useExifTool = filterConfig.useExifTool),
            onRunPreview = { cfg ->
                showUtcDialog = false
                runWithProgress("Computing UTC dates...") { onProg ->
                    val items = DateFixerEngine.previewUtcConversion(
                        context = context,
                        paths = selectedPaths,
                        filter = filterConfig,
                        config = cfg,
                        onProgress = onProg
                    )
                    previewMode = DateFixerMode.UTC_CONVERSION
                    previewTitle = "UTC Conversion"
                    previewArchiveConfig = null
                    previewItems = items
                }
            },
            onDismiss = { showUtcDialog = false }
        )
    }

    if (showCreationOrderDialog) {
        DateFixerCreationOrderDialog(
            initial = CreationOrderConfig(),
            onRunPreview = { cfg ->
                showCreationOrderDialog = false
                runWithProgress("Sorting timeline...") { onProg ->
                    val items = DateFixerEngine.previewCreationOrder(
                        context = context,
                        paths = selectedPaths,
                        filter = filterConfig,
                        config = cfg,
                        onProgress = onProg
                    )
                    previewMode = DateFixerMode.CREATION_ORDER
                    previewTitle = "Creation Order (${items.size})"
                    previewArchiveConfig = null
                    previewItems = items
                }
            },
            onDismiss = { showCreationOrderDialog = false }
        )
    }

    if (showArchiveSourcePicker) {
        DateFixerArchivePickerDialog(
            initialPath = archiveConfig.archiveOrFolderPath.ifBlank { File(storageRoot, "Download").absolutePath },
            onSelect = { path ->
                archiveConfig = archiveConfig.copy(archiveOrFolderPath = path)
                showArchiveSourcePicker = false
            },
            onDismiss = { showArchiveSourcePicker = false }
        )
    }

    if (showArchiveOutputPicker) {
        FolderPickerDialog(
            initialPath = archiveConfig.outputFolderPath.ifBlank { storageRoot },
            title = "Output Folder",
            onSelect = { path ->
                archiveConfig = archiveConfig.copy(outputFolderPath = path)
                showArchiveOutputPicker = false
            },
            onDismiss = { showArchiveOutputPicker = false }
        )
    }

    previewMode?.let { mode ->
        DateFixerPreviewDialog(
            title = previewTitle,
            items = previewItems,
            onUpdateItems = { previewItems = it },
            onApply = {
                val itemsToApply = previewItems
                val archCfg = previewArchiveConfig
                previewMode = null
                runWithProgress("Applying changes...") { onProg ->
                    val res = if (mode == DateFixerMode.ARCHIVE && archCfg != null) {
                        DateFixerArchiveEngine.applyArchiveRestore(
                            context = context,
                            config = archCfg,
                            selectedItems = itemsToApply,
                            onProgress = onProg
                        )
                    } else {
                        DateFixerEngine.applyPreviewItems(
                            context = context,
                            mode = mode,
                            items = itemsToApply,
                            useExifTool = filterConfig.useExifTool,
                            writeExifOffsetAndGpsTime = filterConfig.writeExifOffsetAndGpsTime,
                            onProgress = onProg
                        )
                    }
                    onFilesChanged()
                    val msg = buildString {
                        append("Fixed ${res.fixedCount}")
                        if (res.metadataWrittenCount > 0) append(" · EXIF ${res.metadataWrittenCount}")
                        if (res.failedCount > 0) append(" · Failed ${res.failedCount}")
                    }
                    onShowMessage(msg)
                }
            },
            onDismiss = { previewMode = null }
        )
    }
}

@Composable
private fun FolderSelectorSection(
    selectedPaths: List<String>,
    storageRoot: String,
    onAddFolder: () -> Unit,
    onQuickAddFolder: (String) -> Unit,
    onRemoveFolder: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Folders",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            TextButton(
                onClick = onAddFolder,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add")
            }
        }

        if (selectedPaths.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                selectedPaths.forEach { path ->
                    val short = path.removePrefix(storageRoot).trimStart('/').ifBlank { "Storage" }
                    DateFixerChoicePill(
                        label = short,
                        selected = true,
                        onClick = { onRemoveFolder(path) },
                        trailingIcon = Icons.Default.Close
                    )
                }
            }
        } else {
            val quickFolders = remember(storageRoot) {
                listOf(
                    "DCIM" to File(storageRoot, "DCIM").absolutePath,
                    "Pictures" to File(storageRoot, "Pictures").absolutePath,
                    "Download" to File(storageRoot, "Download").absolutePath
                ).filter { File(it.second).exists() }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                quickFolders.forEach { (label, path) ->
                    DateFixerChoicePill(
                        label = label,
                        selected = false,
                        onClick = { onQuickAddFolder(path) },
                        leadingIcon = Icons.Outlined.Folder
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantTabContent(
    selectedPaths: List<String>,
    storageRoot: String,
    report: AssistantScanReport?,
    fixCreationOrderAfter: Boolean,
    onToggleFixCreationOrder: (Boolean) -> Unit,
    onAddFolder: () -> Unit,
    onQuickAddFolder: (String) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onScan: () -> Unit,
    onPreviewReport: (AssistantScanReport) -> Unit,
    onApplyAll: (AssistantScanReport) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            FolderSelectorSection(
                selectedPaths = selectedPaths,
                storageRoot = storageRoot,
                onAddFolder = onAddFolder,
                onQuickAddFolder = onQuickAddFolder,
                onRemoveFolder = onRemoveFolder
            )
        }

        item {
            Button(
                onClick = onScan,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Scan")
            }
        }

        if (report != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard("Metadata", report.metadataFixable.toString(), Modifier.weight(1f))
                        StatCard("WhatsApp", report.whatsappFixable.toString(), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard("Filename", report.filenameFixable.toString(), Modifier.weight(1f))
                        StatCard("OK / None", "${report.alreadyCorrect} / ${report.unresolvable}", Modifier.weight(1f))
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Fix creation order after", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = fixCreationOrderAfter, onCheckedChange = onToggleFixCreationOrder)
                    }
                }
            }

            item {
                val fixable = report.metadataFixable + report.whatsappFixable + report.filenameFixable
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { onPreviewReport(report) },
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Text("Preview (${report.totalFiles})")
                    }
                    Button(
                        onClick = { onApplyAll(report) },
                        enabled = fixable > 0,
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        )
                    ) {
                        Text("Fix ($fixable)")
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolsTabContent(
    selectedPaths: List<String>,
    storageRoot: String,
    exifToolAvailable: Boolean,
    filterConfig: DateFixerFilterConfig,
    onAddFolder: () -> Unit,
    onQuickAddFolder: (String) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onRunMetadata: () -> Unit,
    onOpenFilename: () -> Unit,
    onRunWhatsApp: () -> Unit,
    onOpenManual: () -> Unit,
    onOpenCreationOrder: () -> Unit,
    onOpenUtc: () -> Unit,
    onOpenFilters: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            FolderSelectorSection(
                selectedPaths = selectedPaths,
                storageRoot = storageRoot,
                onAddFolder = onAddFolder,
                onQuickAddFolder = onQuickAddFolder,
                onRemoveFolder = onRemoveFolder
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ToolTile("Metadata", "EXIF & QuickTime", Icons.Default.CalendarMonth, onRunMetadata, Modifier.weight(1f))
                    ToolTile("Filename", "Multi-format & regex", Icons.Default.TextFields, onOpenFilename, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ToolTile("WhatsApp", "One-click + EXIF", Icons.Default.Bolt, onRunWhatsApp, Modifier.weight(1f))
                    ToolTile("Manual Edit", "Set, step & offset", Icons.Outlined.Edit, onOpenManual, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ToolTile("Creation Order", "Recents & social apps", Icons.Default.SwapVert, onOpenCreationOrder, Modifier.weight(1f))
                    ToolTile("UTC Convert", "Offset & GPS", Icons.Default.Language, onOpenUtc, Modifier.weight(1f))
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DateFixerChoicePill(
                    label = if (exifToolAvailable && filterConfig.useExifTool) "ExifTool active" else "Built-in EXIF",
                    selected = exifToolAvailable && filterConfig.useExifTool,
                    onClick = onOpenFilters
                )
                val types = buildList {
                    if (filterConfig.includeImages) add("IMG")
                    if (filterConfig.includeVideos) add("VID")
                    if (filterConfig.includePdfs) add("PDF")
                    if (filterConfig.includeOtherFiles) add("Other")
                }.joinToString(" · ")
                DateFixerChoicePill(
                    label = types.ifEmpty { "None" },
                    selected = false,
                    onClick = onOpenFilters,
                    leadingIcon = Icons.Outlined.Tune
                )
            }
        }
    }
}

@Composable
private fun ArchivesTabContent(
    config: ArchiveRestoreConfig,
    onUpdateConfig: (ArchiveRestoreConfig) -> Unit,
    onPickSource: () -> Unit,
    onPickOutput: () -> Unit,
    onPreviewArchive: () -> Unit
) {
    val isZip = config.archiveOrFolderPath.endsWith(".zip", ignoreCase = true)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ArchiveSourceType.entries.forEach { src ->
                    DateFixerChoicePill(
                        label = src.label,
                        selected = config.sourceType == src,
                        onClick = { onUpdateConfig(config.copy(sourceType = src)) }
                    )
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onPickSource)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Archive, contentDescription = null)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Archive or Folder", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = config.archiveOrFolderPath.ifBlank { "Tap to select .zip or folder" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (isZip) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onPickOutput)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Extract To", style = MaterialTheme.typography.labelMedium)
                            Text(
                                text = config.outputFolderPath.ifBlank { "Select output folder" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Keep original filename", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = config.keepOriginalFilename,
                            onCheckedChange = { onUpdateConfig(config.copy(keepOriginalFilename = it)) }
                        )
                    }
                    if (config.sourceType == ArchiveSourceType.SNAPCHAT) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Filename date fallback", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = config.snapchatFilenameFallback,
                                onCheckedChange = { onUpdateConfig(config.copy(snapchatFilenameFallback = it)) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Write EXIF / QuickTime", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = config.writeMetadata,
                            onCheckedChange = { onUpdateConfig(config.copy(writeMetadata = it)) }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Write GPS coordinates", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = config.writeGpsIfPresent,
                            onCheckedChange = { onUpdateConfig(config.copy(writeGpsIfPresent = it)) }
                        )
                    }
                }
            }
        }

        item {
            Button(
                onClick = onPreviewArchive,
                enabled = config.archiveOrFolderPath.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text("Preview Archive")
            }
        }
    }
}

@Composable
private fun HistoryTabContent(
    batches: List<DateFixerUndoBatch>,
    onUndo: (DateFixerUndoBatch) -> Unit,
    onClearAll: () -> Unit
) {
    if (batches.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Default.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "No undo history",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onClearAll,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
                ) {
                    Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Clear")
                }
            }
        }
        items(batches, key = { it.id }) { batch ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Schedule, contentDescription = null)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = batch.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = DateFixerEngine.formatDisplayDate(batch.createdAtMillis),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    DateFixerChoicePill(
                        label = "Undo",
                        selected = true,
                        onClick = { onUndo(batch) },
                        leadingIcon = Icons.Outlined.Restore
                    )

                }
            }
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ToolTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

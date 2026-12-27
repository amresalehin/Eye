package com.amresalehin.emregallery.studio.datefixer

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
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Tune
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
import com.amresalehin.emregallery.studio.metadata.RealExifToolBridge
import kotlinx.coroutines.launch
import java.io.File
import java.util.TimeZone
import java.util.Locale
import com.amresalehin.emregallery.files.explorer.FileToolFloatingTopBar
import com.amresalehin.emregallery.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emregallery.files.tools.FolderPickerDialog
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import com.amresalehin.emregallery.studio.batchorganizer.FileToolTextField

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

    // Dedicated edge-to-edge full-screen preview view (never a floating modal)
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
        return
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("date_fixer_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            val screenTitle = if (request.standaloneMode) {
                when (request.initialMode) {
                    DateFixerMode.ARCHIVE -> "Archive Restore"
                    DateFixerMode.UTC_CONVERSION -> "UTC Converter"
                    else -> activeTab.label
                }
            } else {
                "Date Fixer"
            }
            FileToolFloatingTopBar(
                title = screenTitle,
                onBack = onBack,
                actions = {
                    if (!request.standaloneMode && undoBatches.isNotEmpty()) {
                        IconButton(onClick = { activeTab = DateFixerTab.HISTORY }) {
                            Icon(
                                Icons.Outlined.Restore,
                                contentDescription = "Undo history",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    IconButton(onClick = { showFilterDialog = true }) {
                        Icon(
                            Icons.Outlined.Tune,
                            contentDescription = "Filters",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (!request.standaloneMode) {
                DateFixerBottomNavigationBar(
                    activeTab = activeTab,
                    historyCount = undoBatches.size,
                    onSelectTab = { activeTab = it },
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

            if (request.standaloneMode && request.initialMode == DateFixerMode.UTC_CONVERSION) {
                StandaloneUtcConverterContent(
                    selectedPaths = selectedPaths,
                    storageRoot = storageRoot,
                    initial = UtcConversionConfig(useExifTool = filterConfig.useExifTool),
                    onAddFolder = { showFolderPicker = true },
                    onQuickAddFolder = { path ->
                        selectedPaths = listOf(path)
                    },
                    onRemoveFolder = { path -> selectedPaths = selectedPaths - path },
                    onRunPreview = { cfg ->
                        if (selectedPaths.isEmpty()) {
                            onShowMessage("Select a folder first")
                            return@StandaloneUtcConverterContent
                        }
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
                    }
                )
            } else when (activeTab) {
                DateFixerTab.ASSISTANT -> {
                    AssistantTabContent(
                        selectedPaths = selectedPaths,
                        storageRoot = storageRoot,
                        report = assistantReport,
                        fixCreationOrderAfter = assistantFixCreationOrder,
                        onToggleFixCreationOrder = { assistantFixCreationOrder = it },
                        onAddFolder = { showFolderPicker = true },
                        onQuickAddFolder = { path ->
                            selectedPaths = listOf(path)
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
                            selectedPaths = listOf(path)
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
}

@Composable
private fun DateFixerBottomNavigationBar(
    activeTab: DateFixerTab,
    historyCount: Int,
    onSelectTab: (DateFixerTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val tabIcons = remember {
        mapOf(
            DateFixerTab.ASSISTANT to Icons.Outlined.AutoAwesome,
            DateFixerTab.TOOLS to Icons.Outlined.Build,
            DateFixerTab.ARCHIVES to Icons.Outlined.Archive,
            DateFixerTab.HISTORY to Icons.Outlined.History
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
            .testTag("date_fixer_bottom_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            DateFixerTab.entries.forEach { tab ->
                val selected = activeTab == tab
                val label = if (tab == DateFixerTab.HISTORY && historyCount > 0) {
                    "${tab.label} ($historyCount)"
                } else {
                    tab.label
                }
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessHigh
                    ),
                    label = "date_fixer_nav_item_press"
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
                        .testTag("date_fixer_nav_${tab.label.lowercase(Locale.ROOT)}"),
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
                                    imageVector = tabIcons[tab] ?: Icons.Outlined.AutoAwesome,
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

@Composable
private fun FolderSelectorSection(
    selectedPaths: List<String>,
    storageRoot: String,
    onAddFolder: () -> Unit,
    onQuickAddFolder: (String) -> Unit,
    onRemoveFolder: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val quickFolders = remember(storageRoot) {
            buildList {
                add("Storage" to storageRoot)
                listOf(
                    "DCIM" to File(storageRoot, "DCIM").absolutePath,
                    "Pictures" to File(storageRoot, "Pictures").absolutePath,
                    "Download" to File(storageRoot, "Download").absolutePath
                ).filter { File(it.second).exists() }.forEach { add(it) }
            }
        }
        Surface(
            shape = RoundedCornerShape(20.dp),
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
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Folders",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 2.dp)
                    )
                    Surface(
                        onClick = onAddFolder,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.height(32.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(horizontal = 12.dp)
                        ) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(
                                text = "Pick",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                FileToolScrollableChoicePillRow(
                    options = quickFolders,
                    selectedOption = quickFolders.firstOrNull { (_, path) -> selectedPaths == listOf(path) },
                    labelFor = { it.first },
                    onSelect = { (_, path) -> onQuickAddFolder(path) }
                )

                if (selectedPaths.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        selectedPaths.forEach { path ->
                            val short = path.removePrefix(storageRoot).trimStart('/').ifBlank { "Storage" }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = short,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    IconButton(
                                        onClick = { onRemoveFolder(path) },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "Remove",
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
    val listState = rememberLazyListState()
    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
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
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "Fix creation order after",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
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
    HomeFastScrollbar(
        listState = listState,
        topContentPadding = 8.dp,
        bottomContentPadding = 24.dp,
        thumbColor = MaterialTheme.colorScheme.primary
    )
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
    val listState = rememberLazyListState()
    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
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
                    ToolTile("Metadata", Icons.Outlined.DateRange, onRunMetadata, Modifier.weight(1f))
                    ToolTile("Filename", Icons.Outlined.TextFields, onOpenFilename, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ToolTile("WhatsApp", Icons.Outlined.Bolt, onRunWhatsApp, Modifier.weight(1f))
                    ToolTile("Manual Edit", Icons.Outlined.Edit, onOpenManual, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ToolTile("Creation Order", Icons.Outlined.SwapVert, onOpenCreationOrder, Modifier.weight(1f))
                    ToolTile("UTC Convert", Icons.Outlined.Language, onOpenUtc, Modifier.weight(1f))
                }
            }
        }

        item {
            DateFixerOutlinedPillRow {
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
    HomeFastScrollbar(
        listState = listState,
        topContentPadding = 8.dp,
        bottomContentPadding = 24.dp,
        thumbColor = MaterialTheme.colorScheme.primary
    )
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
    val listState = rememberLazyListState()

    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            FileToolScrollableChoicePillRow(
                options = ArchiveSourceType.entries,
                selectedOption = config.sourceType,
                labelFor = { it.label },
                onSelect = { onUpdateConfig(config.copy(sourceType = it)) }
            )
        }

        item {
            Surface(
                onClick = onPickSource,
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
                            Icons.Outlined.Archive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Archive or Folder",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = config.archiveOrFolderPath.ifBlank { "Tap to select .zip or folder" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }
        }

        if (isZip) {
            item {
                Surface(
                    onClick = onPickOutput,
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
                                Icons.Outlined.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Extract To",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = config.outputFolderPath.ifBlank { "Select output folder" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    }
                }
            }
        }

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
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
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
    HomeFastScrollbar(
        listState = listState,
        topContentPadding = 8.dp,
        bottomContentPadding = 24.dp,
        thumbColor = MaterialTheme.colorScheme.primary
    )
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
                    Icons.Outlined.History,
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
                            Icons.Outlined.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = batch.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Text(
                            text = DateFixerEngine.formatDisplayDate(batch.createdAtMillis),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        onClick = { onUndo(batch) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.height(34.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(horizontal = 12.dp)
                        ) {
                            Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(
                                text = "Undo",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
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

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 3.5.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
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
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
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
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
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
private fun StandaloneUtcConverterContent(
    selectedPaths: List<String>,
    storageRoot: String,
    initial: UtcConversionConfig,
    onAddFolder: () -> Unit,
    onQuickAddFolder: (String) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onRunPreview: (UtcConversionConfig) -> Unit
) {
    var strategy by remember(initial) { mutableStateOf(initial.strategy) }
    var tzId by remember(initial) { mutableStateOf(initial.fallbackTimeZoneId.ifBlank { TimeZone.getDefault().id }) }
    var updateOffset by remember(initial) { mutableStateOf(initial.updateExifOffsetTag) }

    val listState = rememberLazyListState()
    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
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
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 2.dp,
                shadowElevation = 3.5.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Strategy",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    FileToolScrollableChoicePillRow(
                        options = UtcConversionStrategy.entries,
                        selectedOption = strategy,
                        labelFor = { it.label },
                        onSelect = { strategy = it }
                    )
                    if (strategy == UtcConversionStrategy.AUTO || strategy == UtcConversionStrategy.MANUAL_TIMEZONE) {
                        FileToolTextField(
                            value = tzId,
                            onValueChange = { tzId = it },
                            label = { Text("Timezone (e.g. Asia/Kolkata, UTC)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Update EXIF offset tag",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(checked = updateOffset, onCheckedChange = { updateOffset = it })
                    }
                }
            }
        }
        item {
            Button(
                onClick = {
                    onRunPreview(
                        initial.copy(
                            strategy = strategy,
                            fallbackTimeZoneId = tzId.trim(),
                            updateExifOffsetTag = updateOffset
                        )
                    )
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Preview UTC Conversion")
            }
        }
    }
    HomeFastScrollbar(
        listState = listState,
        topContentPadding = 8.dp,
        bottomContentPadding = 32.dp,
        thumbColor = MaterialTheme.colorScheme.primary
    )
    }
}

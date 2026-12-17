package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.amresalehin.emregallery.files.BatchConversionSummary
import com.amresalehin.emregallery.files.ConversionItemResult
import com.amresalehin.emregallery.files.ConversionOptions
import com.amresalehin.emregallery.files.ConversionProgress
import com.amresalehin.emregallery.files.ConvertCategory
import com.amresalehin.emregallery.files.ConvertFormat
import com.amresalehin.emregallery.files.ConvertOutputMode
import com.amresalehin.emregallery.files.FileCategory
import com.amresalehin.emregallery.files.FileConverterEngine
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.files.FileExplorerEngine
import com.amresalehin.emregallery.files.FileSortField
import com.amresalehin.emregallery.files.FileSortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.zip.Deflater

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileConverterScreen(
    rootPath: String,
    initialPaths: List<String>,
    showHidden: Boolean,
    onOpenEntry: (FileEntry) -> Unit,
    onJumpToFolder: (String) -> Unit,
    onRefreshExplorer: (List<String>) -> Unit,
    onMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var queuedPaths by remember(initialPaths) {
        mutableStateOf(initialPaths.filter { File(it).exists() }.distinct())
    }
    var recentSuggestions by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var showFilePicker by remember { mutableStateOf(false) }

    // Format & Options State
    val compatibleTargets = remember(queuedPaths) {
        FileConverterEngine.compatibleTargetsFor(queuedPaths)
    }
    var selectedFormat by remember(compatibleTargets) {
        mutableStateOf(compatibleTargets.firstOrNull() ?: ConvertFormat.WEBP)
    }
    var quality by remember { mutableIntStateOf(85) }
    var maxDimensionPx by remember { mutableIntStateOf(0) }
    var rotateDegrees by remember { mutableIntStateOf(0) }
    var flipHorizontal by remember { mutableStateOf(false) }
    var flipVertical by remember { mutableStateOf(false) }
    var grayscale by remember { mutableStateOf(false) }
    var stripMetadata by remember { mutableStateOf(false) }
    var pdfDpi by remember { mutableIntStateOf(150) }
    var pdfPageRange by remember { mutableStateOf("") }
    var mergeBatchIntoSingle by remember { mutableStateOf(false) }
    var audioBitrateKbps by remember { mutableIntStateOf(192) }
    var zipCompressionLevel by remember { mutableIntStateOf(Deflater.DEFAULT_COMPRESSION) }
    var outputMode by remember { mutableStateOf(ConvertOutputMode.BESIDE_ORIGINAL) }
    var filenameSuffix by remember { mutableStateOf("") }
    var moveOriginalsToTrash by remember { mutableStateOf(false) }
    var showAdvancedOptions by remember { mutableStateOf(false) }

    // Execution state
    var isConverting by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ConversionProgress?>(null) }
    var summary by remember { mutableStateOf<BatchConversionSummary?>(null) }

    LaunchedEffect(rootPath) {
        if (queuedPaths.isEmpty()) {
            val recent = withContext(Dispatchers.IO) {
                runCatching {
                    FileExplorerEngine.loadCategoryFilesFast(
                        context = context,
                        rootPath = rootPath,
                        category = FileCategory.RECENT,
                        showHidden = showHidden
                    ).take(16)
                }.getOrDefault(emptyList())
            }
            recentSuggestions = recent
        }
    }

    val totalQueuedBytes = remember(queuedPaths) {
        queuedPaths.sumOf { File(it).let { f -> if (f.isFile) f.length() else 0L } }
    }

    val selectedChipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.inverseSurface,
        selectedLabelColor = MaterialTheme.colorScheme.inverseOnSurface,
        selectedLeadingIconColor = MaterialTheme.colorScheme.inverseOnSurface
    )

    val matchingPresets = remember(compatibleTargets) {
        val compatSet = compatibleTargets.toSet()
        FileConverterEngine.quickPresets.filter { it.options.targetFormat in compatSet }
    }

    fun startConversion(overrideOptions: ConversionOptions? = null) {
        if (queuedPaths.isEmpty() || isConverting) return
        val opts = overrideOptions ?: ConversionOptions(
            targetFormat = selectedFormat,
            quality = quality,
            maxDimensionPx = maxDimensionPx,
            rotateDegrees = rotateDegrees,
            flipHorizontal = flipHorizontal,
            flipVertical = flipVertical,
            grayscale = grayscale,
            stripMetadata = stripMetadata,
            pdfDpi = pdfDpi,
            pdfPageRange = pdfPageRange,
            mergeBatchIntoSingle = mergeBatchIntoSingle,
            audioBitrateKbps = audioBitrateKbps,
            zipCompressionLevel = zipCompressionLevel,
            outputMode = outputMode,
            filenameSuffix = filenameSuffix.trim(),
            moveOriginalsToTrash = moveOriginalsToTrash
        )
        scope.launch {
            isConverting = true
            summary = null
            progress = ConversionProgress(0, queuedPaths.size, "Starting…", 0L)
            val result = withContext(Dispatchers.IO) {
                FileConverterEngine.convertBatch(
                    context = context,
                    sourcePaths = queuedPaths,
                    options = opts,
                    onProgress = { p -> progress = p }
                )
            }
            summary = result
            isConverting = false
            progress = null
            if (result.allOutputPaths.isNotEmpty()) {
                onRefreshExplorer(result.allOutputPaths)
            }
            val msg = if (result.failureCount == 0) {
                "Converted ${result.successCount} file(s) in ${String.format(Locale.US, "%.2fs", result.totalDurationMs / 1000.0)}"
            } else {
                "Converted ${result.successCount}, ${result.failureCount} failed"
            }
            onMessage(msg)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("files_tool_screen_convert"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = "Convert",
                subtitle = if (queuedPaths.isEmpty()) {
                    ""
                } else {
                    "${queuedPaths.size} ${if (queuedPaths.size == 1) "file" else "files"} · ${formatBytes(totalQueuedBytes)}"
                },
                onBack = onBack,
                actions = {
                    if (queuedPaths.isNotEmpty() && !isConverting) {
                        TextButton(
                            onClick = {
                                queuedPaths = emptyList()
                                summary = null
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Text("Clear", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    IconButton(
                        onClick = { showFilePicker = true },
                        enabled = !isConverting,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add files",
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (queuedPaths.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    if (isConverting) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = progress?.currentFileName?.ifBlank { "Converting…" } ?: "Converting…",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${progress?.completedFiles ?: 0}/${progress?.totalFiles ?: queuedPaths.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { progress?.fraction ?: 0f },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape)
                                )
                            }
                        }
                    } else {
                        Button(
                            onClick = { startConversion() },
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("convert_start_button")
                        ) {
                            Icon(Icons.Default.CompareArrows, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Convert ${queuedPaths.size} ${if (queuedPaths.size == 1) "file" else "files"} → ${selectedFormat.label}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Input Queue or Empty Dropzone
            if (queuedPaths.isEmpty()) {
                item(key = "empty_dropzone") {
                    Surface(
                        onClick = { showFilePicker = true },
                        enabled = !isConverting,
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Text(
                                text = "Select Files",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                if (recentSuggestions.isNotEmpty()) {
                    item(key = "recent_suggestions") {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Recent",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                                recentSuggestions.take(6).forEachIndexed { idx, entry ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { queuedPaths = (queuedPaths + entry.path).distinct() }
                                            .padding(horizontal = 6.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = iconForExtension(entry.extension),
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = entry.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${entry.extension.uppercase(Locale.ROOT)} · ${formatBytes(entry.sizeBytes)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = "Add",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    if (idx < minOf(recentSuggestions.size, 6) - 1) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                            modifier = Modifier.padding(start = 50.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "input_section") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Files (${queuedPaths.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 2.dp)
                                )
                                TextButton(
                                    onClick = { showFilePicker = true },
                                    enabled = !isConverting,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Add")
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                queuedPaths.take(8).forEach { path ->
                                    val file = File(path)
                                    val ext = FileConverterEngine.extensionOf(path)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .padding(horizontal = 4.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = iconForExtension(ext),
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = file.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${ext.uppercase(Locale.ROOT).ifBlank { "FILE" }} · ${formatBytes(file.length())}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = { queuedPaths = queuedPaths - path },
                                            enabled = !isConverting,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Remove",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                                if (queuedPaths.size > 8) {
                                    Text(
                                        text = "+${queuedPaths.size - 8} more",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Quick 1-Tap Presets (Filee-style)
            if (queuedPaths.isNotEmpty() && matchingPresets.isNotEmpty()) {
                item(key = "presets_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 2.dp)
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(
                                text = "Presets",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            matchingPresets.forEach { preset ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                    onClick = {
                                        selectedFormat = preset.options.targetFormat
                                        quality = preset.options.quality
                                        maxDimensionPx = preset.options.maxDimensionPx
                                        stripMetadata = preset.options.stripMetadata
                                        pdfDpi = preset.options.pdfDpi
                                        mergeBatchIntoSingle = preset.options.mergeBatchIntoSingle
                                        audioBitrateKbps = preset.options.audioBitrateKbps
                                        startConversion(
                                            preset.options.copy(
                                                outputMode = outputMode,
                                                moveOriginalsToTrash = moveOriginalsToTrash
                                            )
                                        )
                                    }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = preset.detail,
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

            // 3. Compatible Target Formats
            if (queuedPaths.isNotEmpty() && compatibleTargets.isNotEmpty()) {
                item(key = "targets_section") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Format",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                compatibleTargets.forEach { fmt ->
                                    FilterChip(
                                        selected = selectedFormat == fmt,
                                        onClick = { selectedFormat = fmt },
                                        label = {
                                            Text(
                                                text = fmt.label,
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        },
                                        leadingIcon = if (selectedFormat == fmt) {
                                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(15.dp)) }
                                        } else null,
                                        shape = CircleShape,
                                        colors = selectedChipColors
                                    )
                                }
                            }
                        }
                    }
                }

                // 4. Contextual Format & Output Settings
                item(key = "options_section") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showAdvancedOptions = !showAdvancedOptions },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = "Settings",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Icon(
                                    imageVector = if (showAdvancedOptions) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = if (showAdvancedOptions) "Collapse" else "Expand",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            if (showAdvancedOptions) {
                                // Quality slider for lossy image/PDF targets
                                if (selectedFormat in setOf(
                                        ConvertFormat.JPG, ConvertFormat.WEBP,
                                        ConvertFormat.PDF_COMPRESS, ConvertFormat.VIDEO_FRAME_JPG, ConvertFormat.CBZ
                                    )
                                ) {
                                    Column {
                                        Text(
                                            text = "Quality: $quality%",
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                        Slider(
                                            value = quality.toFloat(),
                                            onValueChange = { quality = it.toInt() },
                                            valueRange = 20f..100f
                                        )
                                    }
                                }

                                // Image resize, rotate, grayscale, strip EXIF
                                if (selectedFormat.category == ConvertCategory.IMAGE ||
                                    (selectedFormat == ConvertFormat.PDF && queuedPaths.all {
                                        FileConverterEngine.extensionOf(it) in setOf("jpg", "jpeg", "png", "webp", "bmp", "heic")
                                    })
                                ) {
                                    Text("Max dimension", style = MaterialTheme.typography.labelMedium)
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        listOf(0 to "Original", 1920 to "1920px", 1280 to "1280px", 720 to "720px").forEach { (px, lbl) ->
                                            FilterChip(
                                                selected = maxDimensionPx == px,
                                                onClick = { maxDimensionPx = px },
                                                label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                shape = CircleShape,
                                                colors = selectedChipColors
                                            )
                                        }
                                    }
                                    Text("Rotate", style = MaterialTheme.typography.labelMedium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(0, 90, 180, 270).forEach { deg ->
                                            FilterChip(
                                                selected = rotateDegrees == deg,
                                                onClick = { rotateDegrees = deg },
                                                label = { Text("${deg}°", style = MaterialTheme.typography.labelSmall) },
                                                shape = CircleShape,
                                                colors = selectedChipColors
                                            )
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        FilterChip(
                                            selected = flipHorizontal,
                                            onClick = { flipHorizontal = !flipHorizontal },
                                            label = { Text("Flip H", style = MaterialTheme.typography.labelSmall) },
                                            shape = CircleShape,
                                            colors = selectedChipColors
                                        )
                                        FilterChip(
                                            selected = flipVertical,
                                            onClick = { flipVertical = !flipVertical },
                                            label = { Text("Flip V", style = MaterialTheme.typography.labelSmall) },
                                            shape = CircleShape,
                                            colors = selectedChipColors
                                        )
                                        FilterChip(
                                            selected = grayscale,
                                            onClick = { grayscale = !grayscale },
                                            label = { Text("Grayscale", style = MaterialTheme.typography.labelSmall) },
                                            shape = CircleShape,
                                            colors = selectedChipColors
                                        )
                                        FilterChip(
                                            selected = stripMetadata,
                                            onClick = { stripMetadata = !stripMetadata },
                                            label = { Text("Strip EXIF", style = MaterialTheme.typography.labelSmall) },
                                            shape = CircleShape,
                                            colors = selectedChipColors
                                        )
                                    }
                                }

                                // PDF DPI & Page range
                                if (selectedFormat.category == ConvertCategory.PDF ||
                                    queuedPaths.any { FileConverterEngine.extensionOf(it) == "pdf" }
                                ) {
                                    Text("DPI", style = MaterialTheme.typography.labelMedium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(72, 110, 150, 200, 300).forEach { dpi ->
                                            FilterChip(
                                                selected = pdfDpi == dpi,
                                                onClick = { pdfDpi = dpi },
                                                label = { Text("$dpi", style = MaterialTheme.typography.labelSmall) },
                                                shape = CircleShape,
                                                colors = selectedChipColors
                                            )
                                        }
                                    }
                                    OutlinedTextField(
                                        value = pdfPageRange,
                                        onValueChange = { pdfPageRange = it },
                                        label = { Text("Pages") },
                                        placeholder = { Text("1-3, 5") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                // Audio bitrate
                                if (selectedFormat == ConvertFormat.M4A) {
                                    Text("Bitrate", style = MaterialTheme.typography.labelMedium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(96, 128, 192, 256, 320).forEach { kbps ->
                                            FilterChip(
                                                selected = audioBitrateKbps == kbps,
                                                onClick = { audioBitrateKbps = kbps },
                                                label = { Text("${kbps}k", style = MaterialTheme.typography.labelSmall) },
                                                shape = CircleShape,
                                                colors = selectedChipColors
                                            )
                                        }
                                    }
                                }

                                // Batch merge option
                                if (queuedPaths.size > 1 && selectedFormat.isBatchMergeCapable) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Merge into single file",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Switch(
                                            checked = mergeBatchIntoSingle,
                                            onCheckedChange = { mergeBatchIntoSingle = it }
                                        )
                                    }
                                }

                                // Output destination
                                Text("Output", style = MaterialTheme.typography.labelMedium)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(
                                        ConvertOutputMode.BESIDE_ORIGINAL,
                                        ConvertOutputMode.CONVERTED_FOLDER
                                    ).forEach { mode ->
                                        FilterChip(
                                            selected = outputMode == mode,
                                            onClick = { outputMode = mode },
                                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                                            shape = CircleShape,
                                            colors = selectedChipColors
                                        )
                                    }
                                }

                                OutlinedTextField(
                                    value = filenameSuffix,
                                    onValueChange = { filenameSuffix = it },
                                    label = { Text("Suffix") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Trash originals",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Switch(
                                        checked = moveOriginalsToTrash,
                                        onCheckedChange = { moveOriginalsToTrash = it }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 5. Conversion Results Card
            summary?.let { sum ->
                item(key = "results_section") {
                    ConversionResultsCard(
                        summary = sum,
                        onOpenOutput = { path ->
                            File(path).takeIf { it.exists() }?.let { onOpenEntry(FileExplorerEngine.toFileEntry(it)) }
                        },
                        onShareOutputs = { paths ->
                            val entries = paths.map { File(it) }.filter { it.exists() }.map { FileExplorerEngine.toFileEntry(it) }
                            if (entries.isNotEmpty()) {
                                FileExplorerEngine.shareFiles(context, entries)
                            }
                        },
                        onJumpToOutputFolder = { path ->
                            val parent = File(path).parent ?: rootPath
                            onJumpToFolder(parent)
                        }
                    )
                }
            }
        }
    }

    // Built-in Fast Multi-Select File Picker Dialog
    if (showFilePicker) {
        ConverterFilePickerDialog(
            rootPath = rootPath,
            showHidden = showHidden,
            alreadySelected = queuedPaths.toSet(),
            onConfirm = { picked ->
                queuedPaths = (queuedPaths + picked).distinct()
                summary = null
                showFilePicker = false
            },
            onDismiss = { showFilePicker = false }
        )
    }
}

@Composable
private fun ConversionResultsCard(
    summary: BatchConversionSummary,
    onOpenOutput: (String) -> Unit,
    onShareOutputs: (List<String>) -> Unit,
    onJumpToOutputFolder: (String) -> Unit
) {
    val deltaBytes = summary.totalInputBytes - summary.totalOutputBytes
    val deltaPct = if (summary.totalInputBytes > 0L) {
        ((deltaBytes.toDouble() / summary.totalInputBytes.toDouble()) * 100.0).toInt()
    } else 0

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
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
                Column {
                    Text(
                        text = "${summary.successCount} converted" +
                            if (summary.failureCount > 0) " · ${summary.failureCount} failed" else "",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    val deltaLabel = when {
                        deltaBytes > 0L -> "Saved ${formatBytes(deltaBytes)} ($deltaPct%)"
                        deltaBytes < 0L -> "+${formatBytes(-deltaBytes)}"
                        else -> "Same size"
                    }
                    Text(
                        text = "${formatBytes(summary.totalInputBytes)} → ${formatBytes(summary.totalOutputBytes)} · $deltaLabel · ${String.format(Locale.US, "%.2fs", summary.totalDurationMs / 1000.0)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (summary.allOutputPaths.isNotEmpty()) {
                    IconButton(
                        onClick = { onShareOutputs(summary.allOutputPaths) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = "Share outputs", modifier = Modifier.size(18.dp))
                    }
                }
            }

            summary.results.forEach { item: ConversionItemResult ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = item.success && item.outputPaths.isNotEmpty()) {
                            onOpenOutput(item.outputPaths.first())
                        }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (item.success) Icons.Default.Check else Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = if (item.success) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.message,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (item.success) {
                                "${formatBytes(item.inputBytes)} → ${formatBytes(item.outputBytes)} · ${item.durationMs} ms"
                            } else {
                                item.sourceName
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (item.success && item.outputPaths.isNotEmpty()) {
                        IconButton(
                            onClick = { onJumpToOutputFolder(item.outputPaths.first()) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = "Show in folder", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConverterFilePickerDialog(
    rootPath: String,
    showHidden: Boolean,
    alreadySelected: Set<String>,
    onConfirm: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var currentDir by remember { mutableStateOf(rootPath) }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var picked by remember { mutableStateOf(alreadySelected) }

    LaunchedEffect(currentDir, showHidden) {
        entries = withContext(Dispatchers.IO) {
            FileExplorerEngine.listDirectory(
                directoryPath = currentDir,
                showHidden = showHidden,
                sortOrder = FileSortOrder(field = FileSortField.NAME, ascending = true, foldersFirst = true)
            )
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                FileToolFloatingTopBar(
                    title = File(currentDir).name.ifBlank { "Storage" },
                    subtitle = "${picked.size} selected",
                    onBack = {
                        val parent = File(currentDir).parent
                        if (currentDir != rootPath && parent != null && parent.startsWith(rootPath)) {
                            currentDir = parent
                        } else {
                            onDismiss()
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = { onConfirm(picked.toList()) },
                            enabled = picked.isNotEmpty()
                        ) {
                            Text("Done (${picked.size})")
                        }
                    }
                )
            }
        ) { pad ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(entries, key = { it.path }) { entry ->
                    val isPicked = entry.path in picked
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isPicked) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer,
                        onClick = {
                            if (entry.isDirectory) {
                                currentDir = entry.path
                            } else {
                                picked = if (isPicked) picked - entry.path else picked + entry.path
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (entry.isDirectory) Icons.Default.Folder
                                else if (isPicked) Icons.Default.CheckBox
                                else Icons.Default.CheckBoxOutlineBlank,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!entry.isDirectory) {
                                    Text(
                                        text = formatBytes(entry.sizeBytes),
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

private fun iconForExtension(ext: String) = when (ext.lowercase(Locale.ROOT)) {
    "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "ico", "dng" -> Icons.Default.Image
    "mp4", "mkv", "mov", "webm", "avi", "3gp" -> Icons.Default.Videocam
    "mp3", "m4a", "flac", "wav", "ogg", "opus", "aac" -> Icons.Default.Audiotrack
    "zip", "tar", "gz", "tgz", "tar.gz", "cbz" -> Icons.Default.Archive
    "pdf", "docx", "txt", "md", "html", "rtf", "csv", "json", "xml", "xlsx", "srt", "vtt" -> Icons.Default.Description
    else -> Icons.Default.InsertDriveFile
}

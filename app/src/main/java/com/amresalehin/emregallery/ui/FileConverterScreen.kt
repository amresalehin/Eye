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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import coil.request.ImageRequest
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
import com.amresalehin.emregallery.files.FileExplorerThumbnailFetcher
import com.amresalehin.emregallery.files.FilePreviewRequest
import com.amresalehin.emregallery.files.FileSortField
import com.amresalehin.emregallery.files.FileSortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import com.amresalehin.emregallery.files.FileGroupBy
import com.amresalehin.emregallery.files.FileViewMode
import java.text.SimpleDateFormat
import java.util.Date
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
    var showOptionsSheet by remember { mutableStateOf(false) }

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

    val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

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
                        IconButton(
                            onClick = { showOptionsSheet = true },
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("convert_options_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Conversion options",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                queuedPaths = emptyList()
                                summary = null
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Clear queue",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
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
                            tint = MaterialTheme.colorScheme.onSurface,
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
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = cardBorder,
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
                                    color = MaterialTheme.colorScheme.onSurface,
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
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
                            shape = CircleShape,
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
                        border = cardBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 28.dp),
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
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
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
                            border = cardBorder,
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
                                        ConverterFileThumbnail(
                                            path = entry.path,
                                            name = entry.name,
                                            extension = entry.extension,
                                            isDirectory = entry.isDirectory,
                                            lastModifiedMillis = entry.lastModifiedMillis,
                                            sizeBytes = entry.sizeBytes,
                                            size = 40.dp,
                                            cornerRadius = 10.dp
                                        )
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
                        border = cardBorder,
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
                                Surface(
                                    onClick = { showFilePicker = true },
                                    enabled = !isConverting,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = cardBorder
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Add,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Add",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                queuedPaths.take(8).forEach { path ->
                                    val file = File(path)
                                    val ext = FileConverterEngine.extensionOf(path)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                if (file.exists()) onOpenEntry(FileExplorerEngine.toFileEntry(file))
                                            }
                                            .padding(horizontal = 4.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        ConverterFileThumbnail(
                                            path = path,
                                            name = file.name,
                                            extension = ext,
                                            isDirectory = false,
                                            lastModifiedMillis = file.lastModified(),
                                            sizeBytes = file.length(),
                                            size = 42.dp,
                                            cornerRadius = 10.dp
                                        )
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
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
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

            // 2. Quick 1-Tap Presets
            if (queuedPaths.isNotEmpty() && matchingPresets.isNotEmpty()) {
                item(key = "presets_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 2.dp)
                        ) {
                            Icon(
                                Icons.Default.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Presets",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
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
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = cardBorder,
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
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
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

            // 3. Compatible Target Formats (monochrome CircleShape pills matching app theme)
            if (queuedPaths.isNotEmpty() && compatibleTargets.isNotEmpty()) {
                item(key = "targets_section") {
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
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Format",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Surface(
                                    onClick = { showOptionsSheet = true },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = cardBorder
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Tune,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "Options",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                compatibleTargets.forEach { fmt ->
                                    ConverterChoicePill(
                                        label = fmt.label,
                                        selected = selectedFormat == fmt,
                                        onClick = { selectedFormat = fmt }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Conversion Results Card
            summary?.let { sum ->
                item(key = "results_section") {
                    ConversionResultsCard(
                        summary = sum,
                        cardBorder = cardBorder,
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

    // Conversion Options Bottom Sheet (matching HomeViewOptionsBottomSheet & FileExplorerViewOptionsSheet)
    if (showOptionsSheet) {
        ConverterOptionsBottomSheet(
            selectedFormat = selectedFormat,
            queuedPaths = queuedPaths,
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
            outputMode = outputMode,
            filenameSuffix = filenameSuffix,
            moveOriginalsToTrash = moveOriginalsToTrash,
            onQualityChange = { quality = it },
            onMaxDimensionChange = { maxDimensionPx = it },
            onRotateChange = { rotateDegrees = it },
            onFlipHorizontalChange = { flipHorizontal = it },
            onFlipVerticalChange = { flipVertical = it },
            onGrayscaleChange = { grayscale = it },
            onStripMetadataChange = { stripMetadata = it },
            onPdfDpiChange = { pdfDpi = it },
            onPdfPageRangeChange = { pdfPageRange = it },
            onMergeBatchChange = { mergeBatchIntoSingle = it },
            onAudioBitrateChange = { audioBitrateKbps = it },
            onOutputModeChange = { outputMode = it },
            onFilenameSuffixChange = { filenameSuffix = it },
            onMoveOriginalsToTrashChange = { moveOriginalsToTrash = it },
            onResetDefaults = {
                quality = 85
                maxDimensionPx = 0
                rotateDegrees = 0
                flipHorizontal = false
                flipVertical = false
                grayscale = false
                stripMetadata = false
                pdfDpi = 150
                pdfPageRange = ""
                mergeBatchIntoSingle = false
                audioBitrateKbps = 192
                outputMode = ConvertOutputMode.BESIDE_ORIGINAL
                filenameSuffix = ""
                moveOriginalsToTrash = false
            },
            onDismiss = { showOptionsSheet = false }
        )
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
private fun ConverterChoicePill(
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
private fun ConverterOptionTile(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        modifier = modifier.height(44.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ConverterSwitchCard(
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConverterOptionsBottomSheet(
    selectedFormat: ConvertFormat,
    queuedPaths: List<String>,
    quality: Int,
    maxDimensionPx: Int,
    rotateDegrees: Int,
    flipHorizontal: Boolean,
    flipVertical: Boolean,
    grayscale: Boolean,
    stripMetadata: Boolean,
    pdfDpi: Int,
    pdfPageRange: String,
    mergeBatchIntoSingle: Boolean,
    audioBitrateKbps: Int,
    outputMode: ConvertOutputMode,
    filenameSuffix: String,
    moveOriginalsToTrash: Boolean,
    onQualityChange: (Int) -> Unit,
    onMaxDimensionChange: (Int) -> Unit,
    onRotateChange: (Int) -> Unit,
    onFlipHorizontalChange: (Boolean) -> Unit,
    onFlipVerticalChange: (Boolean) -> Unit,
    onGrayscaleChange: (Boolean) -> Unit,
    onStripMetadataChange: (Boolean) -> Unit,
    onPdfDpiChange: (Int) -> Unit,
    onPdfPageRangeChange: (String) -> Unit,
    onMergeBatchChange: (Boolean) -> Unit,
    onAudioBitrateChange: (Int) -> Unit,
    onOutputModeChange: (ConvertOutputMode) -> Unit,
    onFilenameSuffixChange: (String) -> Unit,
    onMoveOriginalsToTrashChange: (Boolean) -> Unit,
    onResetDefaults: () -> Unit,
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
            // Quality slider for lossy image/PDF targets
            if (selectedFormat in setOf(
                    ConvertFormat.JPG, ConvertFormat.WEBP,
                    ConvertFormat.PDF_COMPRESS, ConvertFormat.VIDEO_FRAME_JPG, ConvertFormat.CBZ
                )
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Quality",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$quality%",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Slider(
                        value = quality.toFloat(),
                        onValueChange = { onQualityChange(it.toInt()) },
                        valueRange = 20f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.onSurface,
                            activeTrackColor = MaterialTheme.colorScheme.onSurface,
                            inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                    )
                }
            }

            // Image resize, rotate, transforms
            if (selectedFormat.category == ConvertCategory.IMAGE ||
                (selectedFormat == ConvertFormat.PDF && queuedPaths.all {
                    FileConverterEngine.extensionOf(it) in setOf("jpg", "jpeg", "png", "webp", "bmp", "heic")
                })
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Max Dimension",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(0 to "Original", 1920 to "1920px", 1280 to "1280px", 720 to "720px").forEach { (px, lbl) ->
                            ConverterOptionTile(
                                label = lbl,
                                selected = maxDimensionPx == px,
                                onClick = { onMaxDimensionChange(px) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Rotate",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(0, 90, 180, 270).forEach { deg ->
                            ConverterOptionTile(
                                label = "${deg}°",
                                selected = rotateDegrees == deg,
                                onClick = { onRotateChange(deg) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ConverterSwitchCard("Flip Horizontal", flipHorizontal, onFlipHorizontalChange)
                    ConverterSwitchCard("Flip Vertical", flipVertical, onFlipVerticalChange)
                    ConverterSwitchCard("Grayscale", grayscale, onGrayscaleChange)
                    ConverterSwitchCard("Strip EXIF Metadata", stripMetadata, onStripMetadataChange)
                }
            }

            // PDF DPI & Page range
            if (selectedFormat.category == ConvertCategory.PDF ||
                queuedPaths.any { FileConverterEngine.extensionOf(it) == "pdf" }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "DPI",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(72, 110, 150, 200, 300).forEach { dpi ->
                            ConverterOptionTile(
                                label = "$dpi",
                                selected = pdfDpi == dpi,
                                onClick = { onPdfDpiChange(dpi) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = pdfPageRange,
                    onValueChange = onPdfPageRangeChange,
                    label = { Text("Pages") },
                    placeholder = { Text("1-3, 5") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Audio bitrate
            if (selectedFormat == ConvertFormat.M4A) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Bitrate",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(96, 128, 192, 256, 320).forEach { kbps ->
                            ConverterOptionTile(
                                label = "${kbps}k",
                                selected = audioBitrateKbps == kbps,
                                onClick = { onAudioBitrateChange(kbps) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Output destination
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Output",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        ConvertOutputMode.BESIDE_ORIGINAL,
                        ConvertOutputMode.CONVERTED_FOLDER
                    ).forEach { mode ->
                        ConverterOptionTile(
                            label = mode.label,
                            selected = outputMode == mode,
                            onClick = { onOutputModeChange(mode) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            OutlinedTextField(
                value = filenameSuffix,
                onValueChange = onFilenameSuffixChange,
                label = { Text("Filename Suffix") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (queuedPaths.size > 1 && selectedFormat.isBatchMergeCapable) {
                    ConverterSwitchCard("Merge into Single File", mergeBatchIntoSingle, onMergeBatchChange)
                }
                ConverterSwitchCard("Move Originals to Bin", moveOriginalsToTrash, onMoveOriginalsToTrashChange)
            }

            // Reset to Default pill (matching HomeViewOptionsBottomSheet & FileExplorerViewOptionsSheet)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onResetDefaults,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.height(48.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Reset to Default",
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversionResultsCard(
    summary: BatchConversionSummary,
    cardBorder: BorderStroke,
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
                        Icon(
                            Icons.Default.Share,
                            contentDescription = "Share outputs",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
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
                    val outFile = item.outputPaths.firstOrNull()?.let { File(it) }?.takeIf { it.exists() }
                    if (item.success && outFile != null) {
                        ConverterFileThumbnail(
                            path = outFile.absolutePath,
                            name = outFile.name,
                            extension = FileConverterEngine.extensionOf(outFile.absolutePath),
                            isDirectory = false,
                            lastModifiedMillis = outFile.lastModified(),
                            sizeBytes = outFile.length(),
                            size = 40.dp,
                            cornerRadius = 10.dp
                        )
                    } else {
                        Icon(
                            imageVector = if (item.success) Icons.Default.Check else Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = if (item.success) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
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
                            Icon(
                                Icons.Default.FolderOpen,
                                contentDescription = "Show in folder",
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
private fun ConverterFilePickerDialog(
    rootPath: String,
    showHidden: Boolean,
    alreadySelected: Set<String>,
    onConfirm: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var currentDir by remember { mutableStateOf(rootPath) }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var picked by remember { mutableStateOf(alreadySelected) }
    var searchQuery by remember { mutableStateOf("") }
    var showViewOptionsSheet by remember { mutableStateOf(false) }

    // Match the main File Explorer's defaults from FilesPreferencesStore
    var globalViewMode by remember { mutableStateOf(FilesPreferencesStore.loadViewMode(context)) }
    var globalGridColumns by remember { mutableIntStateOf(FilesPreferencesStore.loadGridColumns(context)) }
    var globalSortOrder by remember { mutableStateOf(FilesPreferencesStore.loadSortOrder(context)) }
    var globalGroupBy by remember { mutableStateOf(FilesPreferencesStore.loadGroupBy(context)) }
    var globalShowHidden by remember { mutableStateOf(FilesPreferencesStore.loadShowHidden(context) || showHidden) }

    val folderOverride = remember(currentDir) {
        FilesPreferencesStore.loadFolderOverride(context, currentDir)
    }
    var overrideClearedForDir by remember(currentDir) { mutableStateOf(false) }
    val activeOverride = if (overrideClearedForDir) null else folderOverride

    val effectiveViewMode = activeOverride?.viewMode ?: globalViewMode
    val effectiveGridColumns = (activeOverride?.gridColumns ?: globalGridColumns).coerceIn(1, 6)
    val effectiveSortOrder = activeOverride?.sortOrder ?: globalSortOrder
    val effectiveGroupBy = activeOverride?.groupBy ?: globalGroupBy
    val effectiveShowHidden = activeOverride?.showHidden ?: globalShowHidden

    LaunchedEffect(currentDir, effectiveShowHidden, effectiveSortOrder) {
        entries = withContext(Dispatchers.IO) {
            FileExplorerEngine.listDirectory(
                directoryPath = currentDir,
                showHidden = effectiveShowHidden,
                sortOrder = effectiveSortOrder
            )
        }
    }

    val filteredEntries = remember(entries, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) entries else entries.filter { it.name.contains(q, ignoreCase = true) }
    }
    val groupedEntries = remember(filteredEntries, effectiveGroupBy) {
        FileExplorerEngine.groupEntries(filteredEntries, effectiveGroupBy)
    }
    val dateFormatter = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }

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
                            searchQuery = ""
                        } else {
                            onDismiss()
                        }
                    },
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    searchPlaceholder = "Filter folder…",
                    actions = {
                        IconButton(
                            onClick = { showViewOptionsSheet = true },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "View options",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Surface(
                            onClick = { onConfirm(picked.toList()) },
                            enabled = picked.isNotEmpty(),
                            shape = CircleShape,
                            color = if (picked.isNotEmpty()) {
                                MaterialTheme.colorScheme.inverseSurface
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            modifier = Modifier.padding(end = 4.dp)
                        ) {
                            Text(
                                text = "Done (${picked.size})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (picked.isNotEmpty()) {
                                    MaterialTheme.colorScheme.inverseOnSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                )
            }
        ) { pad ->
            val onEntryClick: (FileEntry) -> Unit = { entry ->
                if (entry.isDirectory) {
                    currentDir = entry.path
                    searchQuery = ""
                } else {
                    picked = if (entry.path in picked) picked - entry.path else picked + entry.path
                }
            }

            if (effectiveViewMode == FileViewMode.LIST || effectiveViewMode == FileViewMode.COMPACT) {
                val isCompact = effectiveViewMode == FileViewMode.COMPACT
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(pad),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 6.dp,
                        bottom = 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (isCompact) 3.dp else 6.dp)
                ) {
                    if (filteredEntries.isEmpty()) {
                        item(key = "picker_empty_list") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (searchQuery.isNotBlank()) "No matching files" else "Empty folder",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        groupedEntries.forEach { group ->
                            if (group.title != null) {
                                item(key = "picker_group_${group.key}", contentType = "group_header") {
                                    ConverterPickerGroupHeader(
                                        title = group.title,
                                        count = group.entries.size
                                    )
                                }
                            }
                            items(
                                items = group.entries,
                                key = { it.path },
                                contentType = { entry ->
                                    when {
                                        entry.isDirectory -> "dir"
                                        entry.isImage || entry.isVideo -> "media"
                                        else -> "file"
                                    }
                                }
                            ) { entry ->
                                ConverterPickerListRow(
                                    entry = entry,
                                    selected = entry.path in picked,
                                    compact = isCompact,
                                    dateFormatter = dateFormatter,
                                    onClick = { onEntryClick(entry) }
                                )
                            }
                        }
                    }
                }
            } else {
                val gridSpacing = if (effectiveGridColumns >= 4) 6.dp else 8.dp
                val gridHorizontalPadding = if (effectiveGridColumns >= 5) 10.dp else 14.dp
                LazyVerticalGrid(
                    columns = GridCells.Fixed(effectiveGridColumns),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(pad),
                    contentPadding = PaddingValues(
                        start = gridHorizontalPadding,
                        end = gridHorizontalPadding,
                        top = 8.dp,
                        bottom = 24.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                    verticalArrangement = Arrangement.spacedBy(gridSpacing)
                ) {
                    if (filteredEntries.isEmpty()) {
                        item(
                            key = "picker_empty_grid",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (searchQuery.isNotBlank()) "No matching files" else "Empty folder",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        groupedEntries.forEach { group ->
                            if (group.title != null) {
                                item(
                                    key = "picker_grid_group_${group.key}",
                                    span = { GridItemSpan(maxLineSpan) },
                                    contentType = "group_header"
                                ) {
                                    ConverterPickerGroupHeader(
                                        title = group.title,
                                        count = group.entries.size
                                    )
                                }
                            }
                            gridItems(
                                items = group.entries,
                                key = { it.path },
                                contentType = { entry ->
                                    when {
                                        entry.isDirectory -> "dir"
                                        entry.isImage || entry.isVideo -> "media"
                                        else -> "file"
                                    }
                                }
                            ) { entry ->
                                ConverterPickerGridCard(
                                    entry = entry,
                                    gridColumns = effectiveGridColumns,
                                    selected = entry.path in picked,
                                    onClick = { onEntryClick(entry) }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showViewOptionsSheet) {
            FileSortAndViewSheet(
                sortOrder = effectiveSortOrder,
                groupBy = effectiveGroupBy,
                viewMode = effectiveViewMode,
                gridColumns = effectiveGridColumns,
                showHidden = effectiveShowHidden,
                onSortOrderChange = { next ->
                    overrideClearedForDir = true
                    globalSortOrder = next
                    FilesPreferencesStore.saveSortOrder(context, next)
                },
                onGroupByChange = { next ->
                    overrideClearedForDir = true
                    globalGroupBy = next
                    FilesPreferencesStore.saveGroupBy(context, next)
                },
                onViewModeChange = { next ->
                    overrideClearedForDir = true
                    globalViewMode = next
                    FilesPreferencesStore.saveViewMode(context, next)
                },
                onGridColumnsChange = { next ->
                    overrideClearedForDir = true
                    globalGridColumns = next.coerceIn(1, 6)
                    FilesPreferencesStore.saveGridColumns(context, globalGridColumns)
                },
                onShowHiddenChange = { next ->
                    overrideClearedForDir = true
                    globalShowHidden = next
                    FilesPreferencesStore.saveShowHidden(context, next)
                },
                onDismiss = { showViewOptionsSheet = false }
            )
        }
    }
}

@Composable
private fun ConverterPickerGroupHeader(
    title: String,
    count: Int
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "$count ${if (count == 1) "item" else "items"}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ConverterPickerListRow(
    entry: FileEntry,
    selected: Boolean,
    compact: Boolean,
    dateFormatter: SimpleDateFormat,
    onClick: () -> Unit
) {
    val compactMetric = remember(entry) {
        if (entry.isDirectory) {
            if (entry.childCount >= 0) "${entry.childCount}" else ""
        } else if (entry.sizeBytes == 0L) {
            "0 B"
        } else {
            formatBytes(entry.sizeBytes)
        }
    }
    val subtitle = remember(entry) {
        if (entry.isDirectory) {
            if (entry.childCount >= 0) {
                "${entry.childCount} ${if (entry.childCount == 1) "item" else "items"}"
            } else {
                "Folder"
            }
        } else {
            val sizeStr = if (entry.sizeBytes == 0L) "0 B" else formatBytes(entry.sizeBytes)
            val dateStr = if (entry.lastModifiedMillis > 0L) dateFormatter.format(Date(entry.lastModifiedMillis)) else ""
            listOf(sizeStr, dateStr).filter { it.isNotBlank() }.joinToString(" · ")
        }
    }

    val cornerRadius = if (compact) 10.dp else 16.dp
    Surface(
        shape = RoundedCornerShape(cornerRadius),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)) else null,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (compact) 10.dp else 12.dp,
                    vertical = if (compact) 5.dp else 10.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp)
        ) {
            ConverterFileThumbnail(
                path = entry.path,
                name = entry.name,
                extension = entry.extension,
                isDirectory = entry.isDirectory,
                lastModifiedMillis = entry.lastModifiedMillis,
                sizeBytes = entry.sizeBytes,
                size = if (compact) 28.dp else 52.dp,
                cornerRadius = if (compact) 8.dp else 12.dp,
                decodeSizePx = if (compact) 96 else 200
            )

            if (compact) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (entry.isHidden) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (compactMetric.isNotBlank()) {
                    Text(
                        text = compactMetric,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            } else {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = entry.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (entry.isHidden) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (!entry.isDirectory && !entry.isImage && !entry.isVideo && entry.extension.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Text(
                                    text = entry.extension.uppercase(Locale.ROOT).take(5),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!entry.isDirectory) {
                val badgeSize = if (compact) 20.dp else 24.dp
                Surface(
                    shape = CircleShape,
                    color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.size(badgeSize)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(if (compact) 12.dp else 14.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConverterPickerGridCard(
    entry: FileEntry,
    gridColumns: Int,
    selected: Boolean,
    onClick: () -> Unit
) {
    val cardCorner = when {
        gridColumns >= 5 -> 10.dp
        gridColumns == 4 -> 12.dp
        else -> 16.dp
    }
    val textPaddingHorizontal = when {
        gridColumns >= 5 -> 5.dp
        gridColumns == 4 -> 6.dp
        gridColumns == 3 -> 8.dp
        else -> 10.dp
    }
    val textPaddingVertical = when {
        gridColumns >= 5 -> 5.dp
        gridColumns == 4 -> 6.dp
        else -> 8.dp
    }
    val decodeSizePx = when {
        gridColumns <= 1 -> 900
        gridColumns == 2 -> 512
        gridColumns == 3 -> 360
        else -> 240
    }
    val showSecondaryLine = gridColumns <= 4
    val isMedia = entry.isImage || entry.isVideo
    val subtitleText = remember(entry) {
        if (entry.isDirectory) {
            if (entry.childCount >= 0) "${entry.childCount} items" else "Folder"
        } else if (entry.sizeBytes == 0L) {
            "0 B"
        } else {
            formatBytes(entry.sizeBytes)
        }
    }

    Surface(
        shape = RoundedCornerShape(cardCorner),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)) else null,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
                contentAlignment = Alignment.Center
            ) {
                ConverterFileThumbnail(
                    path = entry.path,
                    name = entry.name,
                    extension = entry.extension,
                    isDirectory = entry.isDirectory,
                    lastModifiedMillis = entry.lastModifiedMillis,
                    sizeBytes = entry.sizeBytes,
                    size = 64.dp,
                    cornerRadius = 0.dp,
                    decodeSizePx = decodeSizePx,
                    fillMaxSize = true
                )
                if (!entry.isDirectory) {
                    val badgeSize = if (gridColumns >= 5) 18.dp else 22.dp
                    Surface(
                        shape = CircleShape,
                        color = when {
                            selected -> MaterialTheme.colorScheme.inverseSurface
                            isMedia -> Color.Black.copy(alpha = 0.45f)
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f)
                        },
                        border = if (selected) null else BorderStroke(
                            1.dp,
                            if (isMedia) Color.White.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(if (gridColumns >= 4) 4.dp else 6.dp)
                            .size(badgeSize)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                    modifier = Modifier.size(if (gridColumns >= 5) 11.dp else 13.dp)
                                )
                            }
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = textPaddingHorizontal, vertical = textPaddingVertical),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = entry.name,
                    style = when {
                        gridColumns <= 2 -> MaterialTheme.typography.bodyMedium
                        gridColumns == 3 -> MaterialTheme.typography.bodySmall
                        else -> MaterialTheme.typography.labelSmall
                    },
                    fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (entry.isHidden) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (showSecondaryLine) {
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ConverterFileThumbnail(
    path: String,
    name: String,
    extension: String,
    isDirectory: Boolean,
    lastModifiedMillis: Long,
    sizeBytes: Long,
    size: Dp,
    cornerRadius: Dp = 10.dp,
    decodeSizePx: Int = 160,
    fillMaxSize: Boolean = false
) {
    val context = LocalContext.current
    val extLower = extension.lowercase(Locale.ROOT)
    val isImage = !isDirectory && extLower in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "ico", "dng", "avif")
    val isVideo = !isDirectory && extLower in setOf("mp4", "mkv", "mov", "webm", "avi", "3gp", "m4v")
    val boxModifier = if (fillMaxSize) Modifier.fillMaxSize() else Modifier.size(size)

    if (isImage || isVideo) {
        Box(
            modifier = boxModifier
                .then(if (cornerRadius > 0.dp) Modifier.clip(RoundedCornerShape(cornerRadius)) else Modifier)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            val imageRequest = remember(context, path, decodeSizePx) {
                ImageRequest.Builder(context)
                    .data(File(path))
                    .size(decodeSizePx)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (isVideo) {
                val badgeSize = if (fillMaxSize) 28.dp else (size * 0.44f).coerceIn(14.dp, 22.dp)
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier.size(badgeSize)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(badgeSize * 0.64f)
                        )
                    }
                }
            }
        }
    } else {
        val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        val supportsRichPreview = !isDirectory && FileExplorerThumbnailFetcher.isSupportedExtension(extLower)
        val isApk = extLower == "apk"
        var hasLoadedPreview by remember(path, lastModifiedMillis, sizeBytes) { mutableStateOf(false) }

        Surface(
            shape = RoundedCornerShape(cornerRadius),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = boxModifier
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (!hasLoadedPreview) {
                    Icon(
                        imageVector = if (isDirectory) Icons.Default.Folder else iconForExtension(extLower),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(if (fillMaxSize) 32.dp else size * 0.5f)
                    )
                }
                if (supportsRichPreview) {
                    val previewRequest = remember(context, path, extLower, lastModifiedMillis, sizeBytes, decodeSizePx, isDarkTheme) {
                        ImageRequest.Builder(context)
                            .data(
                                FilePreviewRequest(
                                    path = path,
                                    extension = extLower,
                                    lastModifiedMillis = lastModifiedMillis,
                                    sizeBytes = sizeBytes,
                                    isDarkTheme = isDarkTheme
                                )
                            )
                            .size(decodeSizePx)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = previewRequest,
                        contentDescription = name,
                        contentScale = if (isApk) ContentScale.Fit else ContentScale.Crop,
                        onSuccess = { hasLoadedPreview = true },
                        onError = { hasLoadedPreview = false },
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (isApk) Modifier.padding(if (fillMaxSize) 12.dp else 6.dp) else Modifier)
                    )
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

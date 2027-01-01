package com.amresalehin.emre.files.converter

import com.amresalehin.emre.core.ui.EmreTextField
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.amresalehin.emre.files.explorer.FileCategory
import com.amresalehin.emre.files.explorer.FileEntry
import com.amresalehin.emre.files.explorer.FileExplorerEngine
import com.amresalehin.emre.files.explorer.FileExplorerThumbnailFetcher
import com.amresalehin.emre.files.explorer.FilePreviewRequest
import com.amresalehin.emre.files.explorer.FileViewMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import com.amresalehin.emre.core.media.formatBytes
import com.amresalehin.emre.core.ui.LocalScreenBackActive
import com.amresalehin.emre.files.explorer.FileSortAndViewSheet
import com.amresalehin.emre.files.explorer.FileToolFloatingTopBar
import com.amresalehin.emre.files.explorer.FilesPreferencesStore
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.files.disktree.*
import com.amresalehin.emre.files.duplicates.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

private sealed interface ConverterSubScreen {
    data object Hub : ConverterSubScreen
    data class Category(val category: ConvertCategory) : ConverterSubScreen
    data class Settings(val returnTo: ConverterSubScreen) : ConverterSubScreen
    data class Queue(val returnTo: ConverterSubScreen) : ConverterSubScreen
    data class Results(val returnTo: ConverterSubScreen) : ConverterSubScreen
    data class FilePicker(val returnTo: ConverterSubScreen) : ConverterSubScreen
}

private data class ConverterCategoryMeta(
    val category: ConvertCategory,
    val title: String,
    val icon: ImageVector
)

private val ConverterCategories = listOf(
    ConverterCategoryMeta(ConvertCategory.IMAGE, "Image converter", Icons.Outlined.Image),
    ConverterCategoryMeta(ConvertCategory.PDF, "PDF converter", Icons.Outlined.PictureAsPdf),
    ConverterCategoryMeta(ConvertCategory.MEDIA, "Audio & Video converter", Icons.Outlined.Audiotrack),
    ConverterCategoryMeta(ConvertCategory.DOCUMENT, "Document converter", Icons.Outlined.Description),
    ConverterCategoryMeta(ConvertCategory.DATA, "Data converter", Icons.Outlined.Storage),
    ConverterCategoryMeta(ConvertCategory.ARCHIVE, "Archive converter", Icons.Outlined.Archive)
)

@Composable
fun FileConverterScreen(
    rootPath: String,
    initialPaths: List<String>,
    showHidden: Boolean,
    isVisible: Boolean = true,
    allowedCategories: List<ConvertCategory>? = null,
    screenTitle: String = "File Converter",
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
    val isSingleCategoryStandalone = allowedCategories?.size == 1
    val visibleCategories = remember(allowedCategories) {
        if (allowedCategories.isNullOrEmpty()) ConverterCategories
        else ConverterCategories.filter { it.category in allowedCategories }
    }
    var activeSubScreen by remember(allowedCategories) {
        mutableStateOf<ConverterSubScreen>(
            if (isSingleCategoryStandalone) {
                ConverterSubScreen.Category(allowedCategories!!.first())
            } else {
                ConverterSubScreen.Hub
            }
        )
    }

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

    val totalQueuedBytes = remember(queuedPaths) {
        queuedPaths.sumOf { File(it).let { f -> if (f.isFile) f.length() else 0L } }
    }

    // Native Emre card tokens
    val cardShape = RoundedCornerShape(16.dp)
    val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

    val matchingPresets = remember(compatibleTargets) {
        val compatSet = compatibleTargets.toSet()
        FileConverterEngine.quickPresets.filter { it.options.targetFormat in compatSet }
    }

    fun navigateBack() {
        when (val screen = activeSubScreen) {
            ConverterSubScreen.Hub -> onBack()
            is ConverterSubScreen.Category -> {
                if (isSingleCategoryStandalone) onBack()
                else activeSubScreen = ConverterSubScreen.Hub
            }
            is ConverterSubScreen.Settings -> activeSubScreen = screen.returnTo
            is ConverterSubScreen.Queue -> activeSubScreen = screen.returnTo
            is ConverterSubScreen.Results -> activeSubScreen = screen.returnTo
            is ConverterSubScreen.FilePicker -> activeSubScreen = screen.returnTo
        }
    }

    val isAtRootSubScreen = activeSubScreen is ConverterSubScreen.Hub ||
        (isSingleCategoryStandalone && activeSubScreen is ConverterSubScreen.Category)
    val isBackActive = isVisible && LocalScreenBackActive.current
    BackHandler(enabled = isBackActive && !isAtRootSubScreen) {
        navigateBack()
    }

    fun shareOutputFiles(paths: List<String>) {
        val files = paths.mapNotNull { File(it).takeIf(File::exists) }
        if (files.isNotEmpty()) {
            FileExplorerEngine.shareFiles(
                context,
                files.map { FileExplorerEngine.toFileEntry(it) }
            )
        }
    }

    fun startConversion(overrideOptions: ConversionOptions? = null) {
        if (queuedPaths.isEmpty() || isConverting) return
        val returnTarget = when (val s = activeSubScreen) {
            is ConverterSubScreen.Category -> s
            else -> ConverterSubScreen.Hub
        }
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
        val appCtx = context.applicationContext
        ConverterBgScope.launch {
            isConverting = true
            summary = null
            progress = ConversionProgress(0, queuedPaths.size, "Starting…", 0L)
            val result = withContext(Dispatchers.IO) {
                FileConverterEngine.convertBatch(
                    context = appCtx,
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
            activeSubScreen = ConverterSubScreen.Results(returnTarget)
        }
    }

    // FilePicker owns its own Scaffold with FileToolFloatingTopBar search + ConverterFloatingBottomBar
    val pickerScreen = activeSubScreen as? ConverterSubScreen.FilePicker
    if (pickerScreen != null) {
        ConverterFilePickerSubScreen(
            rootPath = rootPath,
            showHidden = showHidden,
            alreadySelected = queuedPaths.toSet(),
            cardShape = cardShape,
            cardBorder = cardBorder,
            onConfirm = { picked ->
                queuedPaths = picked
                activeSubScreen = pickerScreen.returnTo
            },
            onDismiss = { activeSubScreen = pickerScreen.returnTo }
        )
        return
    }

    val topTitle = when (val screen = activeSubScreen) {
        ConverterSubScreen.Hub -> screenTitle
        is ConverterSubScreen.Category -> if (isSingleCategoryStandalone) screenTitle else (ConverterCategories.firstOrNull { it.category == screen.category }?.title ?: screen.category.label)
        is ConverterSubScreen.Settings -> "Settings"
        is ConverterSubScreen.Queue -> "Selected files"
        is ConverterSubScreen.Results -> "Conversion results"
        is ConverterSubScreen.FilePicker -> "Select files"
    }

    val topSubtitle: String? = when (activeSubScreen) {
        is ConverterSubScreen.Queue -> if (queuedPaths.isEmpty()) "No files" else "${queuedPaths.size} ${if (queuedPaths.size == 1) "file" else "files"} · ${formatBytes(totalQueuedBytes)}"
        is ConverterSubScreen.Results -> summary?.let { "${it.successCount} converted" + if (it.failureCount > 0) " · ${it.failureCount} failed" else "" }
        else -> null
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("files_tool_screen_convert"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = topTitle,
                subtitle = topSubtitle,
                onBack = ::navigateBack,
                actions = {
                    when (activeSubScreen) {
                        ConverterSubScreen.Hub, is ConverterSubScreen.Category -> {
                            if (queuedPaths.isNotEmpty() && !isConverting) {
                                IconButton(
                                    onClick = {
                                        queuedPaths = emptyList()
                                        summary = null
                                    },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Clear queue",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = { activeSubScreen = ConverterSubScreen.Settings(activeSubScreen) },
                                modifier = Modifier
                                    .size(38.dp)
                                    .testTag("convert_options_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Settings,
                                    contentDescription = "Settings",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        is ConverterSubScreen.Queue -> {
                            if (queuedPaths.isNotEmpty() && !isConverting) {
                                IconButton(
                                    onClick = {
                                        queuedPaths = emptyList()
                                        summary = null
                                    },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Clear all",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        is ConverterSubScreen.Results -> {
                            val outputs = summary?.allOutputPaths.orEmpty()
                            if (outputs.isNotEmpty()) {
                                IconButton(
                                    onClick = { shareOutputFiles(outputs) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Share,
                                        contentDescription = "Share outputs",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        is ConverterSubScreen.Settings, is ConverterSubScreen.FilePicker -> Unit
                    }
                }
            )
        },
        bottomBar = {
            when (val screen = activeSubScreen) {
                ConverterSubScreen.Hub -> {
                    ConverterFloatingBottomBar(
                        queuedPaths = queuedPaths,
                        totalQueuedBytes = totalQueuedBytes,
                        isConverting = isConverting,
                        progress = progress,
                        onFileClick = {
                            if (queuedPaths.isEmpty()) {
                                activeSubScreen = ConverterSubScreen.FilePicker(screen)
                            } else {
                                activeSubScreen = ConverterSubScreen.Queue(screen)
                            }
                        },
                        actionContent = {
                            ConverterBarCircleAction(
                                icon = Icons.Outlined.Add,
                                contentDescription = "Add files",
                                enabled = !isConverting,
                                onClick = { activeSubScreen = ConverterSubScreen.FilePicker(screen) }
                            )
                        }
                    )
                }
                is ConverterSubScreen.Category -> {
                    ConverterFloatingBottomBar(
                        queuedPaths = queuedPaths,
                        totalQueuedBytes = totalQueuedBytes,
                        isConverting = isConverting,
                        progress = progress,
                        onFileClick = {
                            if (queuedPaths.isEmpty()) {
                                activeSubScreen = ConverterSubScreen.FilePicker(screen)
                            } else {
                                activeSubScreen = ConverterSubScreen.Queue(screen)
                            }
                        },
                        actionContent = {
                            if (queuedPaths.isEmpty()) {
                                ConverterBarCircleAction(
                                    icon = Icons.Outlined.Add,
                                    contentDescription = "Add files",
                                    enabled = !isConverting,
                                    onClick = { activeSubScreen = ConverterSubScreen.FilePicker(screen) }
                                )
                            } else {
                                ConverterBarPillAction(
                                    icon = Icons.Default.CompareArrows,
                                    label = "Convert",
                                    enabled = !isConverting,
                                    onClick = { startConversion() },
                                    modifier = Modifier.testTag("convert_start_button")
                                )
                            }
                        }
                    )
                }
                is ConverterSubScreen.Settings -> {
                    ConverterFloatingBottomBar(
                        queuedPaths = emptyList(),
                        totalQueuedBytes = 0L,
                        isConverting = false,
                        progress = null,
                        showEmptyPrompt = false,
                        customLeftText = "Applies to next conversion",
                        onFileClick = {},
                        actionContent = {
                            ConverterBarPillAction(
                                icon = Icons.Outlined.Check,
                                label = "Save",
                                enabled = true,
                                onClick = {
                                    activeSubScreen = screen.returnTo
                                    onMessage("Conversion settings saved")
                                }
                            )
                        }
                    )
                }
                is ConverterSubScreen.Queue -> {
                    ConverterFloatingBottomBar(
                        queuedPaths = queuedPaths,
                        totalQueuedBytes = totalQueuedBytes,
                        isConverting = isConverting,
                        progress = progress,
                        onFileClick = { activeSubScreen = ConverterSubScreen.FilePicker(screen) },
                        actionContent = {
                            ConverterBarCircleAction(
                                icon = Icons.Outlined.Add,
                                contentDescription = "Add files",
                                enabled = !isConverting,
                                onClick = { activeSubScreen = ConverterSubScreen.FilePicker(screen) }
                            )
                        }
                    )
                }
                is ConverterSubScreen.Results -> {
                    val completed = summary
                    val outputs = completed?.allOutputPaths.orEmpty()
                    ConverterFloatingBottomBar(
                        queuedPaths = emptyList(),
                        totalQueuedBytes = 0L,
                        isConverting = false,
                        progress = null,
                        showEmptyPrompt = false,
                        customLeftText = if (completed != null) {
                            "${completed.successCount} output${if (completed.successCount == 1) "" else "s"} · ${formatBytes(completed.totalOutputBytes)}"
                        } else {
                            "No results"
                        },
                        onFileClick = {},
                        actionContent = {
                            if (outputs.isNotEmpty()) {
                                ConverterBarPillAction(
                                    icon = Icons.Outlined.Share,
                                    label = "Share",
                                    enabled = true,
                                    onClick = { shareOutputFiles(outputs) }
                                )
                            } else {
                                ConverterBarPillAction(
                                    icon = Icons.Outlined.Check,
                                    label = "Done",
                                    enabled = true,
                                    onClick = { activeSubScreen = screen.returnTo }
                                )
                            }
                        }
                    )
                }
                is ConverterSubScreen.FilePicker -> Unit
            }
        }
    ) { innerPadding ->
        when (val screen = activeSubScreen) {
            ConverterSubScreen.Hub -> {
                LazyColumn(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = innerPadding.calculateTopPadding() + 6.dp,
                        bottom = innerPadding.calculateBottomPadding() + 16.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    summary?.let { completed ->
                        item(key = "hub_last_result") {
                            ConverterCategoryListCard(
                                icon = Icons.Outlined.Check,
                                title = "Last conversion (${completed.successCount} file${if (completed.successCount == 1) "" else "s"})",
                                badgeText = formatBytes(completed.totalOutputBytes),
                                cardShape = cardShape,
                                cardBorder = cardBorder,
                                onClick = { activeSubScreen = ConverterSubScreen.Results(screen) }
                            )
                        }
                    }

                    items(visibleCategories, key = { it.category.name }) { meta ->
                        val compatCount = if (queuedPaths.isEmpty()) {
                            0
                        } else {
                            compatibleTargets.count { it.category == meta.category }
                        }
                        ConverterCategoryListCard(
                            icon = meta.icon,
                            title = meta.title,
                            badgeText = if (compatCount > 0) "$compatCount" else null,
                            cardShape = cardShape,
                            cardBorder = cardBorder,
                            onClick = {
                                val firstInCategory = compatibleTargets.firstOrNull { it.category == meta.category }
                                    ?: ConvertFormat.entries.firstOrNull { it.category == meta.category }
                                if (firstInCategory != null) {
                                    selectedFormat = firstInCategory
                                }
                                activeSubScreen = ConverterSubScreen.Category(meta.category)
                            }
                        )
                    }
                }
            }

            is ConverterSubScreen.Category -> {
                val categoryFormats = remember(screen.category, compatibleTargets, queuedPaths) {
                    if (queuedPaths.isEmpty()) {
                        ConvertFormat.entries.filter { it.category == screen.category }
                    } else {
                        compatibleTargets.filter { it.category == screen.category }
                            .ifEmpty { ConvertFormat.entries.filter { it.category == screen.category } }
                    }
                }
                val categoryPresets = remember(screen.category, matchingPresets) {
                    matchingPresets.filter { it.options.targetFormat.category == screen.category }
                }

                LazyColumn(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = innerPadding.calculateTopPadding() + 6.dp,
                        bottom = innerPadding.calculateBottomPadding() + 16.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Selected files section card
                    item(key = "cat_files_card") {
                        ConverterSectionCard(
                            title = if (queuedPaths.isEmpty()) "Selected files" else "Selected files (${queuedPaths.size})",
                            trailingActionLabel = if (queuedPaths.isNotEmpty()) "Manage" else null,
                            onTrailingActionClick = { activeSubScreen = ConverterSubScreen.Queue(screen) },
                            cardShape = cardShape,
                            cardBorder = cardBorder
                        ) {
                            if (queuedPaths.isEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { activeSubScreen = ConverterSubScreen.FilePicker(screen) }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Outlined.Add,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "Select files to convert",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            } else {
                                val previewPaths = queuedPaths.take(4)
                                previewPaths.forEachIndexed { idx, filePath ->
                                    val f = File(filePath)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        ConverterFileThumbnail(
                                            path = filePath,
                                            name = f.name,
                                            extension = FileConverterEngine.extensionOf(filePath),
                                            isDirectory = false,
                                            lastModifiedMillis = f.lastModified(),
                                            sizeBytes = f.length(),
                                            size = 40.dp,
                                            cornerRadius = 10.dp
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = f.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            Text(
                                                text = "${FileConverterEngine.extensionOf(filePath).uppercase(Locale.ROOT)} · ${formatBytes(f.length())}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = { queuedPaths = queuedPaths - filePath },
                                            enabled = !isConverting,
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = "Remove",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    if (idx < previewPaths.lastIndex || queuedPaths.size > 4) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                    }
                                }
                                if (queuedPaths.size > 4) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { activeSubScreen = ConverterSubScreen.Queue(screen) }
                                            .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "View all ${queuedPaths.size} selected files",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Target formats card
                    item(key = "cat_formats_card") {
                        ConverterSectionCard(title = "Convert to", cardShape = cardShape, cardBorder = cardBorder) {
                            categoryFormats.forEachIndexed { idx, fmt ->
                                val isSelected = selectedFormat == fmt
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !isConverting) { selectedFormat = fmt }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = fmt.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                                    ) {
                                        Text(
                                            text = fmt.extension.uppercase(Locale.ROOT),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Icon(
                                        imageVector = if (isSelected) Icons.Default.RadioButtonChecked else Icons.Default.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                if (idx < categoryFormats.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                }
                            }
                        }
                    }

                    // Quick presets card (if any)
                    if (categoryPresets.isNotEmpty() && queuedPaths.isNotEmpty()) {
                        item(key = "cat_presets_card") {
                            ConverterSectionCard(title = "Quick presets", cardShape = cardShape, cardBorder = cardBorder) {
                                categoryPresets.forEachIndexed { idx, preset ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(enabled = !isConverting) {
                                                selectedFormat = preset.options.targetFormat
                                                startConversion(
                                                    preset.options.copy(
                                                        outputMode = outputMode,
                                                        filenameSuffix = filenameSuffix.trim(),
                                                        moveOriginalsToTrash = moveOriginalsToTrash
                                                    )
                                                )
                                            }
                                            .padding(vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Bolt,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    if (idx < categoryPresets.lastIndex) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                    }
                                }
                            }
                        }
                    }

                    // Settings navigation card
                    item(key = "cat_settings_link") {
                        ConverterCategoryListCard(
                            icon = Icons.Outlined.Tune,
                            title = "Conversion settings",
                            badgeText = "$quality%",
                            cardShape = cardShape,
                            cardBorder = cardBorder,
                            onClick = { activeSubScreen = ConverterSubScreen.Settings(screen) }
                        )
                    }

                    // Recent suggestions when empty
                    if (queuedPaths.isEmpty() && recentSuggestions.isNotEmpty()) {
                        item(key = "cat_recent") {
                            ConverterSectionCard(title = "Recent files", cardShape = cardShape, cardBorder = cardBorder) {
                                recentSuggestions.take(6).forEachIndexed { idx, entry ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { queuedPaths = (queuedPaths + entry.path).distinct() }
                                            .padding(vertical = 6.dp),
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
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            Text(
                                                text = "${entry.extension.uppercase(Locale.ROOT)} · ${formatBytes(entry.sizeBytes)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Outlined.Add,
                                            contentDescription = "Add",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    if (idx < minOf(recentSuggestions.size, 6) - 1) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            is ConverterSubScreen.Settings -> {
                ConverterSettingsPage(
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = innerPadding.calculateTopPadding() + 6.dp,
                        bottom = innerPadding.calculateBottomPadding() + 16.dp
                    ),
                    cardShape = cardShape,
                    cardBorder = cardBorder,
                    quality = quality,
                    onQualityChange = { quality = it },
                    maxDimensionPx = maxDimensionPx,
                    onMaxDimensionChange = { maxDimensionPx = it },
                    rotateDegrees = rotateDegrees,
                    onRotateChange = { rotateDegrees = it },
                    flipHorizontal = flipHorizontal,
                    onFlipHorizontalChange = { flipHorizontal = it },
                    flipVertical = flipVertical,
                    onFlipVerticalChange = { flipVertical = it },
                    grayscale = grayscale,
                    onGrayscaleChange = { grayscale = it },
                    stripMetadata = stripMetadata,
                    onStripMetadataChange = { stripMetadata = it },
                    pdfDpi = pdfDpi,
                    onPdfDpiChange = { pdfDpi = it },
                    pdfPageRange = pdfPageRange,
                    onPdfPageRangeChange = { pdfPageRange = it },
                    mergeBatchIntoSingle = mergeBatchIntoSingle,
                    onMergeBatchChange = { mergeBatchIntoSingle = it },
                    audioBitrateKbps = audioBitrateKbps,
                    onAudioBitrateChange = { audioBitrateKbps = it },
                    zipCompressionLevel = zipCompressionLevel,
                    onZipCompressionChange = { zipCompressionLevel = it },
                    outputMode = outputMode,
                    onOutputModeChange = { outputMode = it },
                    filenameSuffix = filenameSuffix,
                    onFilenameSuffixChange = { filenameSuffix = it },
                    moveOriginalsToTrash = moveOriginalsToTrash,
                    onMoveOriginalsChange = { moveOriginalsToTrash = it }
                )
            }

            is ConverterSubScreen.Queue -> {
                ConverterQueuePage(
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = innerPadding.calculateTopPadding() + 6.dp,
                        bottom = innerPadding.calculateBottomPadding() + 16.dp
                    ),
                    queuedPaths = queuedPaths,
                    recentSuggestions = recentSuggestions,
                    isConverting = isConverting,
                    cardShape = cardShape,
                    cardBorder = cardBorder,
                    onRemovePath = { path -> queuedPaths = queuedPaths - path },
                    onAddPath = { path -> queuedPaths = (queuedPaths + path).distinct() },
                    onBrowseFiles = { activeSubScreen = ConverterSubScreen.FilePicker(screen) }
                )
            }

            is ConverterSubScreen.Results -> {
                val completed = summary
                ConverterResultsPage(
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = innerPadding.calculateTopPadding() + 6.dp,
                        bottom = innerPadding.calculateBottomPadding() + 16.dp
                    ),
                    summary = completed,
                    cardShape = cardShape,
                    cardBorder = cardBorder,
                    onOpenOutput = { outPath ->
                        val f = File(outPath)
                        if (f.exists()) onOpenEntry(FileExplorerEngine.toFileEntry(f))
                    },
                    onJumpToOutputFolder = { outPath ->
                        File(outPath).parent?.let(onJumpToFolder)
                    }
                )
            }

            is ConverterSubScreen.FilePicker -> Unit
        }
    }
}

@Composable
private fun ConverterCategoryListCard(
    icon: ImageVector,
    title: String,
    badgeText: String?,
    cardShape: RoundedCornerShape,
    cardBorder: BorderStroke,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
            )
            if (badgeText != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun ConverterSectionCard(
    title: String,
    cardShape: RoundedCornerShape,
    cardBorder: BorderStroke,
    trailingActionLabel: String? = null,
    onTrailingActionClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (trailingActionLabel != null && onTrailingActionClick != null) {
                    Surface(
                        onClick = onTrailingActionClick,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = trailingActionLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            content()
        }
    }
}

@Composable
private fun ConverterFloatingBottomBar(
    queuedPaths: List<String>,
    totalQueuedBytes: Long,
    isConverting: Boolean,
    progress: ConversionProgress?,
    showEmptyPrompt: Boolean = true,
    customLeftText: String? = null,
    onFileClick: () -> Unit,
    actionContent: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
        ) {
            if (isConverting) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = progress?.currentFileName?.ifBlank { "Converting…" } ?: "Converting…",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Text(
                            text = "${progress?.completedFiles ?: 0}/${progress?.totalFiles ?: queuedPaths.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { progress?.fraction ?: 0f },
                        color = MaterialTheme.colorScheme.onSurface,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape)
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 12.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .clickable(
                                enabled = (showEmptyPrompt || queuedPaths.isNotEmpty()) && customLeftText == null,
                                onClick = onFileClick
                            )
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val firstPath = queuedPaths.firstOrNull()
                        if (customLeftText != null) {
                            Text(
                                text = customLeftText,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(start = 4.dp).basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        } else if (firstPath != null) {
                            val firstFile = File(firstPath)
                            val ext = FileConverterEngine.extensionOf(firstPath).uppercase(Locale.ROOT)
                            ConverterFileThumbnail(
                                path = firstPath,
                                name = firstFile.name,
                                extension = ext,
                                isDirectory = false,
                                lastModifiedMillis = firstFile.lastModified(),
                                sizeBytes = firstFile.length(),
                                size = 38.dp,
                                cornerRadius = 10.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (queuedPaths.size == 1) firstFile.name else "${firstFile.name} (+${queuedPaths.size - 1})",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Spacer(Modifier.height(2.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (ext.isNotBlank()) {
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = MaterialTheme.colorScheme.inverseSurface
                                        ) {
                                            Text(
                                                text = ext.take(6),
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                                    ) {
                                        Text(
                                            text = formatBytes(totalQueuedBytes),
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        } else if (showEmptyPrompt) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.InsertDriveFile,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Text(
                                text = "No file selected",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    actionContent()
                }
            }
        }
    }
}

@Composable
private fun ConverterBarCircleAction(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        modifier = Modifier.size(44.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun ConverterBarPillAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (enabled) {
        MaterialTheme.colorScheme.inverseSurface
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val contentColor = if (enabled) {
        MaterialTheme.colorScheme.inverseOnSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier.height(44.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = contentColor
            )
        }
    }
}

@Composable
private fun ConverterQueuePage(
    contentPadding: PaddingValues,
    queuedPaths: List<String>,
    recentSuggestions: List<FileEntry>,
    isConverting: Boolean,
    cardShape: RoundedCornerShape,
    cardBorder: BorderStroke,
    onRemovePath: (String) -> Unit,
    onAddPath: (String) -> Unit,
    onBrowseFiles: () -> Unit
) {
    LazyColumn(
        flingBehavior = rememberGalleryFlingBehavior(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (queuedPaths.isEmpty()) {
            item(key = "queue_empty") {
                ConverterSectionCard(title = "Queue is empty", cardShape = cardShape, cardBorder = cardBorder) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onBrowseFiles)
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Browse storage to add files",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        } else {
            items(queuedPaths, key = { it }) { filePath ->
                val f = File(filePath)
                val ext = FileConverterEngine.extensionOf(filePath).uppercase(Locale.ROOT)
                Surface(
                    shape = cardShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = cardBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ConverterFileThumbnail(
                            path = filePath,
                            name = f.name,
                            extension = ext,
                            isDirectory = false,
                            lastModifiedMillis = f.lastModified(),
                            sizeBytes = f.length(),
                            size = 46.dp,
                            cornerRadius = 12.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = f.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            Spacer(Modifier.height(3.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (ext.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = MaterialTheme.colorScheme.inverseSurface
                                    ) {
                                        Text(
                                            text = ext.take(6),
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = formatBytes(f.length()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = { onRemovePath(filePath) },
                            enabled = !isConverting,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Remove",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        val addableRecent = recentSuggestions.filter { it.path !in queuedPaths }.take(6)
        if (addableRecent.isNotEmpty()) {
            item(key = "queue_recent") {
                ConverterSectionCard(title = "Add from recent files", cardShape = cardShape, cardBorder = cardBorder) {
                    addableRecent.forEachIndexed { idx, entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isConverting) { onAddPath(entry.path) }
                                .padding(vertical = 6.dp),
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
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Text(
                                    text = "${entry.extension.uppercase(Locale.ROOT)} · ${formatBytes(entry.sizeBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = "Add",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (idx < addableRecent.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConverterResultsPage(
    contentPadding: PaddingValues,
    summary: BatchConversionSummary?,
    cardShape: RoundedCornerShape,
    cardBorder: BorderStroke,
    onOpenOutput: (String) -> Unit,
    onJumpToOutputFolder: (String) -> Unit
) {
    LazyColumn(
        flingBehavior = rememberGalleryFlingBehavior(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (summary == null) {
            item(key = "results_empty") {
                ConverterSectionCard(title = "No conversion results", cardShape = cardShape, cardBorder = cardBorder) {
                    Text(
                        text = "Convert one or more files to inspect outputs here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                }
            }
        } else {
            val deltaBytes = summary.totalInputBytes - summary.totalOutputBytes
            val deltaPct = if (summary.totalInputBytes > 0L) {
                ((deltaBytes.toDouble() / summary.totalInputBytes.toDouble()) * 100.0).toInt()
            } else 0
            val deltaLabel = when {
                deltaBytes > 0L -> "Saved ${formatBytes(deltaBytes)} ($deltaPct%)"
                deltaBytes < 0L -> "+${formatBytes(-deltaBytes)}"
                else -> "Same size"
            }

            item(key = "results_summary") {
                ConverterSectionCard(title = "Summary", cardShape = cardShape, cardBorder = cardBorder) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Completed",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${summary.successCount} succeeded" +
                                if (summary.failureCount > 0) " · ${summary.failureCount} failed" else "",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Size change",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${formatBytes(summary.totalInputBytes)} → ${formatBytes(summary.totalOutputBytes)} ($deltaLabel)",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Duration",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = String.format(Locale.US, "%.2fs", summary.totalDurationMs / 1000.0),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            items(summary.results, key = { "${it.sourcePath}:${it.outputPaths.firstOrNull().orEmpty()}" }) { item: ConversionItemResult ->
                val outFile = item.outputPaths.firstOrNull()?.let { File(it) }?.takeIf { it.exists() }
                Surface(
                    onClick = {
                        if (item.success && item.outputPaths.isNotEmpty()) {
                            onOpenOutput(item.outputPaths.first())
                        }
                    },
                    enabled = item.success && item.outputPaths.isNotEmpty(),
                    shape = cardShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = cardBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (item.success && outFile != null) {
                            ConverterFileThumbnail(
                                path = outFile.absolutePath,
                                name = outFile.name,
                                extension = FileConverterEngine.extensionOf(outFile.absolutePath),
                                isDirectory = false,
                                lastModifiedMillis = outFile.lastModified(),
                                sizeBytes = outFile.length(),
                                size = 46.dp,
                                cornerRadius = 12.dp
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(46.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (item.success) Icons.Outlined.Check else Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = if (item.success) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = outFile?.name ?: item.message,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            Text(
                                text = if (item.success) {
                                    "${formatBytes(item.inputBytes)} → ${formatBytes(item.outputBytes)} · ${item.durationMs} ms"
                                } else {
                                    item.message
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                        if (item.success && item.outputPaths.isNotEmpty()) {
                            IconButton(
                                onClick = { onJumpToOutputFolder(item.outputPaths.first()) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = "Show in folder",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConverterSettingsPage(
    contentPadding: PaddingValues,
    cardShape: RoundedCornerShape,
    cardBorder: BorderStroke,
    quality: Int,
    onQualityChange: (Int) -> Unit,
    maxDimensionPx: Int,
    onMaxDimensionChange: (Int) -> Unit,
    rotateDegrees: Int,
    onRotateChange: (Int) -> Unit,
    flipHorizontal: Boolean,
    onFlipHorizontalChange: (Boolean) -> Unit,
    flipVertical: Boolean,
    onFlipVerticalChange: (Boolean) -> Unit,
    grayscale: Boolean,
    onGrayscaleChange: (Boolean) -> Unit,
    stripMetadata: Boolean,
    onStripMetadataChange: (Boolean) -> Unit,
    pdfDpi: Int,
    onPdfDpiChange: (Int) -> Unit,
    pdfPageRange: String,
    onPdfPageRangeChange: (String) -> Unit,
    mergeBatchIntoSingle: Boolean,
    onMergeBatchChange: (Boolean) -> Unit,
    audioBitrateKbps: Int,
    onAudioBitrateChange: (Int) -> Unit,
    zipCompressionLevel: Int,
    onZipCompressionChange: (Int) -> Unit,
    outputMode: ConvertOutputMode,
    onOutputModeChange: (ConvertOutputMode) -> Unit,
    filenameSuffix: String,
    onFilenameSuffixChange: (String) -> Unit,
    moveOriginalsToTrash: Boolean,
    onMoveOriginalsChange: (Boolean) -> Unit
) {
    LazyColumn(
        flingBehavior = rememberGalleryFlingBehavior(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Output section
        item(key = "set_output") {
            ConverterSectionCard(title = "Output", cardShape = cardShape, cardBorder = cardBorder) {
                ConverterDropdownRow(
                    label = "Destination",
                    value = outputMode.label,
                    options = ConvertOutputMode.entries.map { it to it.label },
                    onSelect = { onOutputModeChange(it) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                EmreTextField(
                    value = filenameSuffix,
                    onValueChange = onFilenameSuffixChange,
                    label = { Text("Filename suffix (optional)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                ConverterSwitchRow(
                    label = "Move originals to Recycle Bin",
                    checked = moveOriginalsToTrash,
                    onCheckedChange = onMoveOriginalsChange
                )
            }
        }

        // Quality & Encoding section
        item(key = "set_quality") {
            ConverterSectionCard(title = "Quality & bitrate", cardShape = cardShape, cardBorder = cardBorder) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Image quality", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "$quality%",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = quality.toFloat(),
                        onValueChange = { onQualityChange(it.toInt().coerceIn(10, 100)) },
                        valueRange = 10f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.onSurface,
                            activeTrackColor = MaterialTheme.colorScheme.onSurface,
                            inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                ConverterDropdownRow(
                    label = "Audio bitrate",
                    value = "$audioBitrateKbps kbps",
                    options = listOf(96, 128, 192, 256, 320).map { it to "$it kbps" },
                    onSelect = onAudioBitrateChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                ConverterDropdownRow(
                    label = "ZIP compression",
                    value = when (zipCompressionLevel) {
                        Deflater.NO_COMPRESSION -> "Store (Fastest)"
                        Deflater.BEST_SPEED -> "Fast"
                        Deflater.BEST_COMPRESSION -> "Maximum"
                        else -> "Balanced"
                    },
                    options = listOf(
                        Deflater.NO_COMPRESSION to "Store (Fastest)",
                        Deflater.BEST_SPEED to "Fast",
                        Deflater.DEFAULT_COMPRESSION to "Balanced",
                        Deflater.BEST_COMPRESSION to "Maximum"
                    ),
                    onSelect = onZipCompressionChange
                )
            }
        }

        // Adjustments section
        item(key = "set_adjustments") {
            ConverterSectionCard(title = "Adjustments", cardShape = cardShape, cardBorder = cardBorder) {
                ConverterDropdownRow(
                    label = "Max dimension",
                    value = if (maxDimensionPx == 0) "Original" else "${maxDimensionPx}px",
                    options = listOf(
                        0 to "Original",
                        1080 to "1080px",
                        1920 to "1920px",
                        2560 to "2560px",
                        3840 to "3840px"
                    ),
                    onSelect = onMaxDimensionChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                ConverterDropdownRow(
                    label = "Rotate",
                    value = if (rotateDegrees == 0) "Disabled" else "$rotateDegrees°",
                    options = listOf(0 to "Disabled", 90 to "90°", 180 to "180°", 270 to "270°"),
                    onSelect = onRotateChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                ConverterSwitchRow(
                    label = "Mirror horizontal",
                    checked = flipHorizontal,
                    onCheckedChange = onFlipHorizontalChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                ConverterSwitchRow(
                    label = "Mirror vertical",
                    checked = flipVertical,
                    onCheckedChange = onFlipVerticalChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                ConverterSwitchRow(
                    label = "Grayscale",
                    checked = grayscale,
                    onCheckedChange = onGrayscaleChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                ConverterSwitchRow(
                    label = "Strip metadata",
                    checked = stripMetadata,
                    onCheckedChange = onStripMetadataChange
                )
            }
        }

        // PDF section
        item(key = "set_pdf") {
            ConverterSectionCard(title = "PDF", cardShape = cardShape, cardBorder = cardBorder) {
                ConverterDropdownRow(
                    label = "Render DPI",
                    value = "$pdfDpi DPI",
                    options = listOf(72, 120, 150, 200, 300).map { it to "$it DPI" },
                    onSelect = onPdfDpiChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                EmreTextField(
                    value = pdfPageRange,
                    onValueChange = onPdfPageRangeChange,
                    label = { Text("Page range (e.g. 1-3, 5)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                ConverterSwitchRow(
                    label = "Merge batch into single file",
                    checked = mergeBatchIntoSingle,
                    onCheckedChange = onMergeBatchChange
                )
            }
        }
    }
}

@Composable
private fun <T> ConverterDropdownRow(
    label: String,
    value: String,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Icon(
                imageVector = Icons.Outlined.ArrowDropDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { (option, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

@Composable
private fun ConverterSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ConverterFilePickerSubScreen(
    rootPath: String,
    showHidden: Boolean,
    alreadySelected: Set<String>,
    cardShape: RoundedCornerShape,
    cardBorder: BorderStroke,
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
    val pickedBytes = remember(picked) {
        picked.sumOf { File(it).let { f -> if (f.isFile) f.length() else 0L } }
    }
    val dateFormatter = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }

    fun navigatePickerBack() {
        val parent = File(currentDir).parent
        if (currentDir != rootPath && parent != null && parent.startsWith(rootPath)) {
            currentDir = parent
            searchQuery = ""
        } else {
            onDismiss()
        }
    }

    val isPickerBackActive = LocalScreenBackActive.current
    BackHandler(enabled = isPickerBackActive) {
        navigatePickerBack()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = File(currentDir).name.ifBlank { "Storage" },
                subtitle = if (picked.isEmpty()) "Tap files to select" else "${picked.size} selected · ${formatBytes(pickedBytes)}",
                onBack = ::navigatePickerBack,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                searchPlaceholder = "Filter folder…",
                actions = {
                    if (picked.isNotEmpty()) {
                        IconButton(
                            onClick = { picked = emptySet() },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Clear selection",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { showViewOptionsSheet = true },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = "View options",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            )
        },
        bottomBar = {
            ConverterFloatingBottomBar(
                queuedPaths = picked.toList(),
                totalQueuedBytes = pickedBytes,
                isConverting = false,
                progress = null,
                showEmptyPrompt = true,
                onFileClick = {},
                actionContent = {
                    ConverterBarPillAction(
                        icon = Icons.Outlined.Check,
                        label = if (picked.isEmpty()) "Done" else "Done (${picked.size})",
                        enabled = picked.isNotEmpty(),
                        onClick = { onConfirm(picked.toList()) }
                    )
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
                flingBehavior = rememberGalleryFlingBehavior(),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad),
                contentPadding = PaddingValues(
                    start = 14.dp,
                    end = 14.dp,
                    top = 6.dp,
                    bottom = 16.dp
                ),
                verticalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 6.dp)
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
                                cardShape = if (isCompact) RoundedCornerShape(10.dp) else cardShape,
                                cardBorder = cardBorder,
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
                flingBehavior = rememberGalleryFlingBehavior(),
                columns = GridCells.Fixed(effectiveGridColumns),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad),
                contentPadding = PaddingValues(
                    start = gridHorizontalPadding,
                    end = gridHorizontalPadding,
                    top = 6.dp,
                    bottom = 16.dp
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
                            val gridCardShape = when {
                                effectiveGridColumns >= 5 -> RoundedCornerShape(10.dp)
                                effectiveGridColumns == 4 -> RoundedCornerShape(12.dp)
                                else -> cardShape
                            }
                            ConverterPickerGridCard(
                                entry = entry,
                                gridColumns = effectiveGridColumns,
                                selected = entry.path in picked,
                                cardShape = gridCardShape,
                                cardBorder = cardBorder,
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
    cardShape: RoundedCornerShape,
    cardBorder: BorderStroke,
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

    Surface(
        shape = cardShape,
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)) else cardBorder,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (compact) 10.dp else 12.dp,
                    vertical = if (compact) 6.dp else 10.dp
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
                size = if (compact) 28.dp else 48.dp,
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
                    softWrap = false,
                    modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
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
                            softWrap = false,
                            modifier = Modifier.weight(1f, fill = false).basicMarquee(iterations = Int.MAX_VALUE)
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
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
            }

            if (entry.isDirectory) {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            } else {
                val badgeSize = if (compact) 20.dp else 22.dp
                Surface(
                    shape = CircleShape,
                    color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.size(badgeSize)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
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
    cardShape: RoundedCornerShape,
    cardBorder: BorderStroke,
    onClick: () -> Unit
) {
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
        shape = cardShape,
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)) else cardBorder,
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
                                    imageVector = Icons.Outlined.Check,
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
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                    .precision(Precision.INEXACT)
                    .memoryCacheKey("conv_thumb:$path:$decodeSizePx")
                    .diskCacheKey("conv_thumb:$path:$decodeSizePx")
                    .allowRgb565(true)
                    .allowHardware(true)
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
                            imageVector = Icons.Outlined.PlayArrow,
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
                        imageVector = if (isDirectory) Icons.Outlined.Folder else iconForExtension(extLower),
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
                            .precision(Precision.INEXACT)
                            .memoryCacheKey("conv_preview:$path:$lastModifiedMillis:$sizeBytes:$decodeSizePx:$isDarkTheme")
                            .diskCacheKey("conv_preview:$path:$lastModifiedMillis:$sizeBytes:$decodeSizePx:$isDarkTheme")
                            .allowRgb565(!isApk)
                            .allowHardware(true)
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
    "zip", "tar", "gz", "tgz", "tar.gz", "cbz" -> Icons.Outlined.Archive
    "pdf", "docx", "txt", "md", "html", "rtf", "csv", "json", "xml", "xlsx", "srt", "vtt" -> Icons.Default.Description
    else -> Icons.Default.InsertDriveFile
}

private val ConverterBgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

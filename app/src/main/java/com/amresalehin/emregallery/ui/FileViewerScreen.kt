package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.ui.theme.LocalEmreGalleryDarkTheme

import android.graphics.Bitmap
import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.files.ApkInfo
import com.amresalehin.emregallery.files.AudioFileMetadata
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.files.FileExplorerEngine
import com.amresalehin.emregallery.files.FileExplorerToolsEngine
import com.amresalehin.emregallery.files.GanderBridge
import com.amresalehin.emregallery.files.HexChunk
import com.amresalehin.emregallery.files.PdfDocumentSession
import com.amresalehin.emregallery.files.TextFileChunk
import com.amresalehin.emregallery.files.UniversalFilePreviewEngine
import com.amresalehin.emregallery.rclone.RcloneEngine
import com.amresalehin.emregallery.files.ZipEntryInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private const val HEX_PAGE_SIZE = 4096
private val FLOATING_TOP_BAR_CLEARANCE = 72.dp
private val FLOATING_BOTTOM_BAR_CLEARANCE = 88.dp

enum class FileViewerMode {
    PDF,
    DOCUMENT,
    AUDIO,
    TEXT,
    ZIP,
    APK,
    HEX
}

@Immutable
data class FileViewerRequest(
    val entry: FileEntry,
    val mode: FileViewerMode
)

/**
 * Dedicated full-screen file viewer destination using Emre Gallery's floating pill chrome.
 * Supports PDF, Audio, Text/Code/CSV/JSON, ZIP archives, APK packages, and paged Hex inspection.
 */
@Composable
fun FileViewerScreen(
    request: FileViewerRequest,
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
    onFilesChanged: (List<String>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entry = request.entry
    val isRclonePreviewCache = remember(entry.path) { RcloneEngine.isPreviewCachePath(context, entry.path) }
    var activeMode by remember(request) { mutableStateOf(request.mode) }

    BackHandler(onBack = onBack)

    val openExternal: () -> Unit = {
        if (!FileExplorerEngine.openWithSystemApp(context, entry)) {
            onShowMessage("No app found to open ${entry.name}")
        }
    }
    val openInDocumentView: () -> Unit = {
        activeMode = FileViewerMode.DOCUMENT
    }
    val shareFile: () -> Unit = { FileExplorerEngine.shareFiles(context, listOf(entry)) }

    when (activeMode) {
        FileViewerMode.PDF -> PdfViewerContent(
            entry = entry,
            onBack = onBack,
            onShare = shareFile,
            onOpenInGander = openInDocumentView,
            onOpenExternal = openExternal
        )

        FileViewerMode.DOCUMENT -> {
            val extLower = entry.extension
                .ifBlank { if (entry.name.contains('.')) entry.name.substringAfterLast('.') else "" }
                .lowercase(Locale.ROOT)
            val canOpenRawText = entry.isTextEditable ||
                extLower in setOf(
                    "md", "markdown", "html", "htm", "csv", "tsv", "json",
                    "txt", "log", "xml", "yaml", "yml", "svg", "srt", "vtt", "tex"
                ) ||
                entry.mimeType.startsWith("text/", ignoreCase = true)
            DocumentViewerContent(
                entry = entry,
                onBack = onBack,
                onShare = shareFile,
                onOpenExternal = openExternal,
                onShowMessage = onShowMessage,
                onOpenRawText = if (canOpenRawText) ({ activeMode = FileViewerMode.TEXT }) else null
            )
        }

        FileViewerMode.AUDIO -> AudioPlayerContent(
            entry = entry,
            onBack = onBack,
            onShare = shareFile,
            onOpenExternal = openExternal
        )

        FileViewerMode.ZIP -> ZipBrowserContent(
            entry = entry,
            onBack = onBack,
            onExtractAll = { onDone ->
                val destDir = if (isRclonePreviewCache) {
                    File(FileExplorerEngine.primaryStorageRootPath(), "Download/Rclone/Extracted").apply { mkdirs() }.absolutePath
                } else {
                    File(entry.path).parent ?: FileExplorerEngine.primaryStorageRootPath()
                }
                scope.launch {
                    val res = withContext(Dispatchers.IO) { FileExplorerEngine.extractZip(entry.path, destDir) }
                    onDone()
                    onShowMessage(res.message)
                    onFilesChanged(res.affectedPaths)
                }
            },
            onExtractEntry = { entryName, onDone ->
                val destDir = if (isRclonePreviewCache) {
                    File(FileExplorerEngine.primaryStorageRootPath(), "Download/Rclone/Extracted").apply { mkdirs() }.absolutePath
                } else {
                    File(entry.path).parent ?: FileExplorerEngine.primaryStorageRootPath()
                }
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        FileExplorerToolsEngine.extractSingleZipEntry(entry.path, entryName, destDir)
                    }
                    onDone()
                    onShowMessage(res.message)
                    onFilesChanged(res.affectedPaths)
                }
            }
        )

        FileViewerMode.APK -> ApkInspectorContent(
            entry = entry,
            onBack = onBack,
            onShare = shareFile,
            onInstallOrOpen = {
                if (!FileExplorerEngine.openWithSystemApp(context, entry)) {
                    onShowMessage("Unable to launch APK installer")
                }
            }
        )

        FileViewerMode.HEX -> HexViewerContent(
            entry = entry,
            onBack = onBack,
            onShare = shareFile,
            onOpenInGander = openInDocumentView,
            onOpenExternal = openExternal
        )

        FileViewerMode.TEXT -> TextEditorContent(
            entry = entry,
            onBack = onBack,
            onOpenInGander = openInDocumentView,
            onOpenExternal = openExternal,
            onSwitchToHex = { activeMode = FileViewerMode.HEX },
            forceReadOnly = isRclonePreviewCache,
            readOnlyBadgeLabel = if (isRclonePreviewCache) "Cloud preview · Read-only" else null,
            onSave = { updated, onSaved ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        FileExplorerEngine.writeTextFile(entry.path, updated)
                    }
                    result.onSuccess {
                        onShowMessage("Saved ${entry.name}")
                        onFilesChanged(listOf(entry.path))
                        onSaved()
                    }.onFailure { err ->
                        onShowMessage("Failed to save: ${err.message}")
                    }
                }
            }
        )
    }
}

// --- Shared Floating Pill Chrome & Placeholders ---

@Composable
internal fun FileViewerFloatingScaffold(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    backgroundColor: Color = MaterialTheme.colorScheme.background,
    showChrome: Boolean = true,
    badge: (@Composable () -> Unit)? = null,
    topActions: @Composable RowScope.() -> Unit = {},
    bottomBar: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable BoxScope.(PaddingValues) -> Unit
) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val contentPadding = PaddingValues(
        top = statusTop + FLOATING_TOP_BAR_CLEARANCE,
        bottom = navBottom + if (bottomBar != null) FLOATING_BOTTOM_BAR_CLEARANCE else 16.dp
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
    ) {
        content(contentPadding)

        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            FileViewerFloatingTopBar(
                title = title,
                subtitle = subtitle,
                subtitleColor = subtitleColor,
                onBack = onBack,
                badge = badge,
                actions = topActions
            )
        }

        if (bottomBar != null) {
            AnimatedVisibility(
                visible = showChrome,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                FileViewerFloatingBottomBar(content = bottomBar)
            }
        }
    }
}

@Composable
private fun FileViewerFloatingTopBar(
    title: String,
    subtitle: String,
    subtitleColor: Color,
    onBack: () -> Unit,
    badge: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        badge?.invoke()
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = subtitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                actions()
            }
        }
    }
}

@Composable
private fun FileViewerFloatingBottomBar(
    content: @Composable RowScope.() -> Unit
) {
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
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                content = content
            )
        }
    }
}

@Composable
private fun FloatingPillActionButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (enabled) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = if (enabled) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(end = 4.dp)
            .height(36.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun FileViewerFastScrollRail(
    progress: Float,
    indicatorLabel: (Float) -> String,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val thumbHeight = FAST_SCROLLBAR_THUMB_HEIGHT_DP.dp
    val thumbWidth = FAST_SCROLLBAR_THUMB_WIDTH_DP.dp
    val thumbHeightPx = with(density) { thumbHeight.toPx() }
    var isDragging by remember { mutableStateOf(false) }
    var isVisible by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(progress.coerceIn(0f, 1f)) }
    val displayedProgress = if (isDragging) dragProgress else progress.coerceIn(0f, 1f)

    LaunchedEffect(progress, isDragging) {
        isVisible = true
        if (!isDragging) {
            delay(650L)
            if (!isDragging) isVisible = false
        }
    }

    val scrollbarAlpha by animateFloatAsState(
        targetValue = if (isVisible || isDragging) 1f else 0f,
        animationSpec = tween(durationMillis = if (isVisible || isDragging) 0 else 180),
        label = "file viewer fast scrollbar visibility"
    )

    fun progressAt(y: Float, height: Float): Float {
        val travel = (height - thumbHeightPx).coerceAtLeast(1f)
        return ((y - thumbHeightPx / 2f) / travel).coerceIn(0f, 1f)
    }

    BoxWithConstraints(
        modifier = modifier
            .width(36.dp)
            .fillMaxHeight()
            .pointerInput(Unit) {
                detectTapGestures { tap ->
                    val selected = progressAt(tap.y, size.height.toFloat())
                    isVisible = true
                    dragProgress = selected
                    onSeek(selected)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start ->
                        isDragging = true
                        isVisible = true
                        dragProgress = progressAt(start.y, size.height.toFloat())
                    },
                    onDragEnd = {
                        isDragging = false
                        onSeek(dragProgress)
                    },
                    onDragCancel = {
                        isDragging = false
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        dragProgress = progressAt(change.position.y, size.height.toFloat())
                    }
                )
            }
    ) {
        val actualThumbHeight = thumbHeight.coerceAtMost(maxHeight)
        val thumbTravel = (maxHeight - actualThumbHeight).coerceAtLeast(0.dp)
        val previewHeight = 42.dp
        val previewTop = (
            thumbTravel * displayedProgress + actualThumbHeight / 2f - previewHeight / 2f
        ).coerceIn(0.dp, (maxHeight - previewHeight).coerceAtLeast(0.dp))

        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = (-44).dp, y = previewTop)
                .widthIn(min = 112.dp, max = 184.dp)
                .heightIn(min = previewHeight)
                .graphicsLayer { alpha = scrollbarAlpha },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 4.dp
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = indicatorLabel(displayedProgress),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 15.sp,
                        lineHeight = 20.sp
                    ),
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = (-1.5).dp, y = thumbTravel * displayedProgress)
                .size(width = thumbWidth, height = actualThumbHeight)
                .graphicsLayer { alpha = scrollbarAlpha }
                .clip(CircleShape)
                .background(
                    MaterialTheme.colorScheme.primary.copy(
                        alpha = if (isDragging) 1f else 0.92f
                    )
                )
        )
    }
}

@Composable
internal fun FileViewerStatePlaceholder(
    loading: Boolean = false,
    loadingLabel: String? = null,
    errorMessage: String? = null,
    emptyMessage: String? = null,
    onOpenExternal: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            loading -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator()
                if (!loadingLabel.isNullOrBlank()) {
                    Text(
                        text = loadingLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            errorMessage != null -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(44.dp)
                )
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onOpenExternal != null) {
                        FilledTonalButton(onClick = onOpenExternal) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open externally")
                        }
                    }
                    if (secondaryActionLabel != null && onSecondaryAction != null) {
                        OutlinedButton(onClick = onSecondaryAction) {
                            Text(secondaryActionLabel)
                        }
                    }
                }
            }

            emptyMessage != null -> Text(
                text = emptyMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ViewerInfoRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = if (monospace) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

// --- 1. PDF Viewer ---

@Composable
private fun PdfViewerContent(
    entry: FileEntry,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onOpenInGander: () -> Unit,
    onOpenExternal: () -> Unit
) {
    var pageCount by remember(entry.path) { mutableIntStateOf(0) }
    var currentPage by remember(entry.path) { mutableIntStateOf(0) }
    var pageBitmap by remember(entry.path) { mutableStateOf<Bitmap?>(null) }
    var loadingDoc by remember(entry.path) { mutableStateOf(true) }
    var loadingPage by remember(entry.path) { mutableStateOf(false) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }
    var showControls by remember(entry.path) { mutableStateOf(true) }

    var zoom by remember(entry.path, currentPage) { mutableFloatStateOf(1f) }
    var panX by remember(entry.path, currentPage) { mutableFloatStateOf(0f) }
    var panY by remember(entry.path, currentPage) { mutableFloatStateOf(0f) }
    var pdfSession by remember(entry.path) { mutableStateOf<PdfDocumentSession?>(null) }

    DisposableEffect(entry.path) {
        onDispose {
            runCatching { pdfSession?.close() }
            pdfSession = null
        }
    }

    var renderedPageKey by remember(entry.path) { mutableStateOf<Pair<Int, Int>?>(null) }

    LaunchedEffect(entry.path) {
        loadingDoc = true
        errorMessage = null
        val initialResult = withContext(Dispatchers.IO) {
            PdfDocumentSession.open(entry.path).map { session ->
                val firstBmp = if (session.pageCount > 0) {
                    runCatching { session.renderPage(0, targetWidthPx = 1280) }.getOrNull()
                } else {
                    null
                }
                session to firstBmp
            }
        }
        initialResult
            .onSuccess { (session, firstBmp) ->
                runCatching { pdfSession?.close() }
                pdfSession = session
                pageCount = session.pageCount
                currentPage = 0
                if (session.pageCount <= 0) {
                    errorMessage = "This PDF has no renderable pages or could not be opened."
                } else if (firstBmp != null) {
                    pageBitmap = firstBmp
                    renderedPageKey = 0 to 1280
                }
            }
            .onFailure { err -> errorMessage = err.message ?: "Unable to open PDF document." }
        loadingDoc = false
    }

    val renderBucketWidth = if (zoom > 1.5f) 2200 else 1280
    val allowPageFastScroll = pageCount >= 8 && zoom <= 1.001f
    LaunchedEffect(pdfSession, currentPage, pageCount, renderBucketWidth) {
        val session = pdfSession ?: return@LaunchedEffect
        if (pageCount <= 0 || currentPage !in 0 until pageCount) return@LaunchedEffect
        val targetKey = currentPage to renderBucketWidth
        if (renderedPageKey == targetKey && pageBitmap != null) return@LaunchedEffect
        loadingPage = true
        withContext(Dispatchers.IO) { runCatching { session.renderPage(currentPage, targetWidthPx = renderBucketWidth) } }
            .onSuccess { bmp ->
                if (bmp != null) {
                    pageBitmap = bmp
                    renderedPageKey = targetKey
                    errorMessage = null
                } else {
                    errorMessage = "Failed to render page ${currentPage + 1}."
                }
            }
            .onFailure { err -> errorMessage = err.message ?: "Failed to render page ${currentPage + 1}." }
        loadingPage = false
    }

    FileViewerFloatingScaffold(
        title = entry.name,
        subtitle = when {
            pageCount > 0 -> "${currentPage + 1} / $pageCount · ${(zoom * 100).toInt()}%"
            else -> formatBytes(entry.sizeBytes)
        },
        onBack = onBack,
        backgroundColor = if (LocalEmreGalleryDarkTheme.current) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surfaceContainerLow,
        showChrome = showControls,
        topActions = {
            IconButton(onClick = onOpenInGander, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.Visibility, contentDescription = "Document View", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onShare, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.Share, contentDescription = "Share PDF", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onOpenExternal, modifier = Modifier.size(40.dp)) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open externally", modifier = Modifier.size(20.dp))
            }
        },
        bottomBar = if (pageCount > 0) {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { if (currentPage > 0) currentPage-- },
                        enabled = currentPage > 0 && !loadingPage,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "Previous page")
                    }
                    Text(
                        text = "${currentPage + 1} / $pageCount",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    IconButton(
                        onClick = { if (currentPage < pageCount - 1) currentPage++ },
                        enabled = currentPage < pageCount - 1 && !loadingPage,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.KeyboardArrowRight, contentDescription = "Next page")
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = {
                            zoom = (zoom - 0.5f).coerceAtLeast(1f)
                            if (zoom == 1f) {
                                panX = 0f
                                panY = 0f
                            }
                        },
                        enabled = zoom > 1f,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "Zoom out", modifier = Modifier.size(20.dp))
                    }
                    IconButton(
                        onClick = {
                            zoom = 1f
                            panX = 0f
                            panY = 0f
                        },
                        enabled = zoom != 1f || panX != 0f || panY != 0f,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = "Reset zoom", modifier = Modifier.size(20.dp))
                    }
                    IconButton(
                        onClick = { zoom = (zoom + 0.5f).coerceAtMost(4f) },
                        enabled = zoom < 4f,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Zoom in", modifier = Modifier.size(20.dp))
                    }
                }
            }
        } else null
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(entry.path, allowPageFastScroll) {
                    detectTapGestures(onTap = { tap ->
                        if (!allowPageFastScroll || tap.x < size.width - 40.dp.toPx()) {
                            showControls = !showControls
                        }
                    })
                },
            contentAlignment = Alignment.Center
        ) {
            when {
                errorMessage != null && pageBitmap == null -> FileViewerStatePlaceholder(
                    errorMessage = errorMessage,
                    onOpenExternal = onOpenExternal
                )
                else -> {
                    pageBitmap?.let { bmp ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(end = if (allowPageFastScroll) 30.dp else 0.dp)
                                .pointerInput(currentPage) {
                                    detectTransformGestures { _, pan, gestureZoom, _ ->
                                        val nextZoom = (zoom * gestureZoom).coerceIn(1f, 4f)
                                        zoom = nextZoom
                                        if (nextZoom > 1f) {
                                            val maxPanX = (size.width * (nextZoom - 1f)) / 2f
                                            val maxPanY = (size.height * (nextZoom - 1f)) / 2f
                                            panX = (panX + pan.x).coerceIn(-maxPanX, maxPanX)
                                            panY = (panY + pan.y).coerceIn(-maxPanY, maxPanY)
                                        } else {
                                            panX = 0f
                                            panY = 0f
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                color = Color.White,
                                shape = RoundedCornerShape(8.dp),
                                shadowElevation = 4.dp,
                                modifier = Modifier
                                    .padding(12.dp)
                                    .graphicsLayer {
                                        scaleX = zoom
                                        scaleY = zoom
                                        translationX = panX
                                        translationY = panY
                                    }
                            ) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "PDF page ${currentPage + 1}",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        if (allowPageFastScroll) {
                            FileViewerFastScrollRail(
                                progress = currentPage.toFloat() / (pageCount - 1).coerceAtLeast(1).toFloat(),
                                indicatorLabel = { selected ->
                                    "Page ${((selected * (pageCount - 1)).toInt() + 1).coerceIn(1, pageCount)} / $pageCount"
                                },
                                onSeek = { selected ->
                                    currentPage = (selected * (pageCount - 1)).toInt().coerceIn(0, pageCount - 1)
                                },
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(vertical = 16.dp)
                            )
                        }
                    }

                }
            }
        }
    }
}

// --- 2. Audio Player ---

@Composable
private fun AudioPlayerContent(
    entry: FileEntry,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit
) {
    var metadata by remember(entry.path) { mutableStateOf<AudioFileMetadata?>(null) }
    var mediaPlayer by remember(entry.path) { mutableStateOf<MediaPlayer?>(null) }
    var isPrepared by remember(entry.path) { mutableStateOf(false) }
    var isPlaying by remember(entry.path) { mutableStateOf(false) }
    var durationMs by remember(entry.path) { mutableLongStateOf(0L) }
    var positionMs by remember(entry.path) { mutableLongStateOf(0L) }
    var isSeeking by remember(entry.path) { mutableStateOf(false) }
    var seekSliderValue by remember(entry.path) { mutableFloatStateOf(0f) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }

    LaunchedEffect(entry.path) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { UniversalFilePreviewEngine.readAudioMetadata(entry.path) }.getOrNull()
        }
        metadata = loaded
        if (durationMs <= 0L && loaded != null && loaded.durationMs > 0L) {
            durationMs = loaded.durationMs
        }
    }

    DisposableEffect(entry.path) {
        val mp = MediaPlayer()
        var disposed = false
        val startedAsync = runCatching {
            mp.setDataSource(entry.path)
            mp.setOnPreparedListener { readyMp ->
                if (disposed) {
                    runCatching { readyMp.release() }
                    return@setOnPreparedListener
                }
                durationMs = readyMp.duration.toLong().coerceAtLeast(0L)
                isPrepared = true
                mediaPlayer = readyMp
            }
            mp.setOnCompletionListener {
                isPlaying = false
                positionMs = 0L
                seekSliderValue = 0f
                runCatching { it.seekTo(0) }
            }
            mp.setOnErrorListener { _, _, _ ->
                isPlaying = false
                isPrepared = false
                errorMessage = "Audio playback error."
                true
            }
            mp.prepareAsync()
        }.onFailure { err ->
            errorMessage = err.message ?: "Unable to play this audio file."
            runCatching { mp.release() }
        }.isSuccess

        onDispose {
            disposed = true
            isPlaying = false
            isPrepared = false
            mediaPlayer = null
            if (startedAsync) {
                runCatching { if (mp.isPlaying) mp.stop() }
                runCatching { mp.release() }
            }
        }
    }

    LaunchedEffect(isPlaying, mediaPlayer) {
        while (isPlaying) {
            val mp = mediaPlayer ?: break
            val current = runCatching { mp.currentPosition.toLong() }.getOrDefault(positionMs)
            positionMs = current.coerceAtLeast(0L)
            if (!isSeeking) seekSliderValue = positionMs.toFloat()
            delay(250L)
        }
    }

    val effectiveDuration = durationMs.takeIf { it > 0L } ?: metadata?.durationMs ?: 0L
    val displayPosition = if (isSeeking) seekSliderValue.toLong() else positionMs
    val trackTitle = metadata?.title?.takeIf { it.isNotBlank() } ?: entry.name
    val artistAlbum = listOfNotNull(
        metadata?.artist?.takeIf { it.isNotBlank() },
        metadata?.album?.takeIf { it.isNotBlank() }
    ).joinToString(" · ")
    val techParts = buildList {
        add(formatBytes(entry.sizeBytes))
        metadata?.bitrateKbps?.takeIf { it > 0 }?.let { add("$it kbps") }
        metadata?.sampleRateHz?.takeIf { it > 0 }?.let { add(String.format(Locale.US, "%.1f kHz", it / 1000.0)) }
        metadata?.mimeType?.takeIf { it.isNotBlank() }?.let { add(it) }
    }.joinToString(" · ")

    FileViewerFloatingScaffold(
        title = entry.name,
        subtitle = techParts,
        onBack = onBack,
        topActions = {
            IconButton(onClick = onShare, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.Share, contentDescription = "Share audio", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onOpenExternal, modifier = Modifier.size(40.dp)) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open externally", modifier = Modifier.size(20.dp))
            }
        }
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(160.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Audiotrack,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(64.dp)
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            Text(
                text = trackTitle,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (artistAlbum.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = artistAlbum,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (errorMessage != null) {
                Spacer(Modifier.height(16.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = errorMessage ?: "Unable to play audio.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            Slider(
                value = seekSliderValue.coerceIn(0f, effectiveDuration.coerceAtLeast(1L).toFloat()),
                onValueChange = {
                    isSeeking = true
                    seekSliderValue = it
                },
                onValueChangeFinished = {
                    val targetMs = seekSliderValue.toLong().coerceIn(0L, effectiveDuration.coerceAtLeast(0L))
                    runCatching { mediaPlayer?.seekTo(targetMs.toInt()) }
                    positionMs = targetMs
                    isSeeking = false
                },
                valueRange = 0f..effectiveDuration.coerceAtLeast(1L).toFloat(),
                enabled = isPrepared && effectiveDuration > 0L,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatDuration(displayPosition),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = formatDuration(effectiveDuration),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(20.dp))

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            val target = (positionMs - 10_000L).coerceAtLeast(0L)
                            runCatching { mediaPlayer?.seekTo(target.toInt()) }
                            positionMs = target
                            seekSliderValue = target.toFloat()
                        },
                        enabled = isPrepared
                    ) {
                        Text("-10s")
                    }

                    FilledIconButton(
                        onClick = {
                            val mp = mediaPlayer ?: return@FilledIconButton
                            runCatching {
                                if (isPlaying) {
                                    mp.pause()
                                    isPlaying = false
                                } else {
                                    mp.start()
                                    isPlaying = true
                                }
                            }.onFailure {
                                errorMessage = it.message ?: "Playback failed."
                                isPlaying = false
                            }
                        },
                        enabled = isPrepared,
                        shape = CircleShape,
                        modifier = Modifier.size(56.dp)
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    TextButton(
                        onClick = {
                            val target = (positionMs + 10_000L).coerceAtMost(effectiveDuration.coerceAtLeast(0L))
                            runCatching { mediaPlayer?.seekTo(target.toInt()) }
                            positionMs = target
                            seekSliderValue = target.toFloat()
                        },
                        enabled = isPrepared && effectiveDuration > 0L
                    ) {
                        Text("+10s")
                    }
                }
            }
        }
    }
}

// --- 3. ZIP Archive Browser ---

@Composable
private fun ZipBrowserContent(
    entry: FileEntry,
    onBack: () -> Unit,
    onExtractAll: (onDone: () -> Unit) -> Unit,
    onExtractEntry: (String, onDone: () -> Unit) -> Unit
) {
    var entries by remember(entry.path) { mutableStateOf<List<ZipEntryInfo>>(emptyList()) }
    var loading by remember(entry.path) { mutableStateOf(true) }
    var extracting by remember(entry.path) { mutableStateOf(false) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }
    var filterQuery by remember(entry.path) { mutableStateOf("") }

    LaunchedEffect(entry.path) {
        loading = true
        errorMessage = null
        withContext(Dispatchers.IO) { FileExplorerToolsEngine.listZipEntries(entry.path) }
            .onSuccess { entries = it }
            .onFailure { errorMessage = it.message ?: "Unable to read ZIP archive." }
        loading = false
    }

    val filteredEntries = remember(entries, filterQuery) {
        if (filterQuery.isBlank()) entries
        else entries.filter { it.name.contains(filterQuery.trim(), ignoreCase = true) }
    }
    val archiveListState = rememberLazyListState()
    val archiveScope = rememberCoroutineScope()
    val showArchiveFastScroll = filteredEntries.size > 24
    LaunchedEffect(entry.path, filterQuery, filteredEntries.size) {
        if (filteredEntries.isNotEmpty()) archiveListState.scrollToItem(0)
    }
    val totalCompressed = remember(entries) { entries.sumOf { it.compressedSize.coerceAtLeast(0L) } }
    val totalUncompressed = remember(entries) { entries.sumOf { it.uncompressedSize.coerceAtLeast(0L) } }

    FileViewerFloatingScaffold(
        title = entry.name,
        subtitle = if (loading && entries.isEmpty()) formatBytes(entry.sizeBytes) else "${entries.size} entries · ${formatBytes(entry.sizeBytes)}",
        onBack = onBack,
        topActions = {
            FloatingPillActionButton(
                label = "Extract",
                icon = Icons.Default.Unarchive,
                enabled = !loading && !extracting && errorMessage == null,
                onClick = {
                    extracting = true
                    onExtractAll { extracting = false }
                }
            )
        }
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = contentPadding.calculateTopPadding())
        ) {
            if (extracting) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(CircleShape)
                )
                Spacer(Modifier.height(6.dp))
            }

            if (!loading && errorMessage == null && entries.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val ratio = if (totalUncompressed > 0L) {
                            ((1.0 - (totalCompressed.toDouble() / totalUncompressed.toDouble())) * 100.0).coerceIn(0.0, 100.0)
                        } else 0.0
                        Text(
                            text = "Compressed ${formatBytes(totalCompressed)} · Uncompressed ${formatBytes(totalUncompressed)} (${ratio.toInt()}% saved)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (entries.size > 8) {
                            OutlinedTextField(
                                value = filterQuery,
                                onValueChange = { filterQuery = it },
                                singleLine = true,
                                shape = CircleShape,
                                placeholder = { Text("Filter archive entries…") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (filterQuery.isNotEmpty()) {
                                        IconButton(onClick = { filterQuery = "" }) {
                                            Icon(Icons.Default.Close, contentDescription = "Clear filter")
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            when {
                errorMessage != null -> FileViewerStatePlaceholder(errorMessage = errorMessage)
                !loading && filteredEntries.isEmpty() -> FileViewerStatePlaceholder(
                    emptyMessage = if (entries.isEmpty()) "Archive is empty." else "No entries match \"$filterQuery\"."
                )
                else -> Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = archiveListState,
                        flingBehavior = rememberGalleryFlingBehavior(),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(end = if (showArchiveFastScroll) 30.dp else 0.dp),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 8.dp,
                        bottom = contentPadding.calculateBottomPadding()
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filteredEntries, key = { it.name }) { item ->
                        val triggerExtract = {
                            if (!extracting && !item.isDirectory) {
                                extracting = true
                                onExtractEntry(item.name) { extracting = false }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(enabled = !item.isDirectory && !extracting, onClick = triggerExtract)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = if (item.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                                    contentDescription = null,
                                    tint = if (item.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (item.isDirectory) {
                                            "Folder"
                                        } else {
                                            "${formatBytes(item.compressedSize)} compressed · ${formatBytes(item.uncompressedSize)} raw"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (!item.isDirectory) {
                                    IconButton(onClick = triggerExtract, enabled = !extracting) {
                                        Icon(
                                            imageVector = Icons.Default.Download,
                                            contentDescription = "Extract entry",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (showArchiveFastScroll) {
                    val progress = if (filteredEntries.size > 1) {
                        archiveListState.firstVisibleItemIndex.toFloat() /
                            (filteredEntries.size - 1).toFloat()
                    } else 0f
                    FileViewerFastScrollRail(
                        progress = progress,
                        indicatorLabel = { selected ->
                            val index = ((selected * (filteredEntries.size - 1)).toInt() + 1)
                                .coerceIn(1, filteredEntries.size)
                            "Entry $index / ${filteredEntries.size}"
                        },
                        onSeek = { selected ->
                            val target = (selected * (filteredEntries.size - 1)).toInt()
                                .coerceIn(0, filteredEntries.lastIndex)
                            archiveScope.launch { archiveListState.scrollToItem(target) }
                        },
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(
                                top = 16.dp,
                                bottom = contentPadding.calculateBottomPadding()
                            )
                    )
                }
                }
            }
        }
    }
}

// --- 4. APK Inspector ---

@Composable
private fun ApkInspectorContent(
    entry: FileEntry,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onInstallOrOpen: () -> Unit
) {
    val context = LocalContext.current
    var apkInfo by remember(entry.path) { mutableStateOf<ApkInfo?>(null) }
    var loading by remember(entry.path) { mutableStateOf(true) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }
    var permissionsExpanded by remember(entry.path) { mutableStateOf(false) }

    LaunchedEffect(entry.path) {
        loading = true
        errorMessage = null
        withContext(Dispatchers.IO) { runCatching { FileExplorerToolsEngine.inspectApk(context, entry.path) } }
            .onSuccess { info ->
                apkInfo = info
                if (info == null) errorMessage = "Could not parse APK package metadata."
            }
            .onFailure { err -> errorMessage = err.message ?: "Failed to inspect APK file." }
        loading = false
    }

    FileViewerFloatingScaffold(
        title = apkInfo?.appName?.takeIf { it.isNotBlank() } ?: entry.name,
        subtitle = formatBytes(apkInfo?.fileSizeBytes?.takeIf { it > 0L } ?: entry.sizeBytes),
        onBack = onBack,
        topActions = {
            IconButton(onClick = onShare, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.Share, contentDescription = "Share APK", modifier = Modifier.size(20.dp))
            }
            FloatingPillActionButton(
                label = "Install",
                icon = Icons.AutoMirrored.Filled.OpenInNew,
                onClick = onInstallOrOpen
            )
        }
    ) { contentPadding ->
        when {
            !loading && apkInfo == null -> FileViewerStatePlaceholder(
                errorMessage = errorMessage ?: "Unable to inspect this APK.",
                onOpenExternal = onInstallOrOpen
            )
            else -> {
                val info = apkInfo
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(contentPadding)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.Apps,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                                Column {
                                    Text(
                                        text = info?.appName?.ifBlank { entry.name } ?: entry.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = entry.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                            ViewerInfoRow("Package", info?.packageName?.ifBlank { "Unknown" } ?: "—", monospace = true)
                            ViewerInfoRow(
                                label = "Version",
                                value = if (info != null) "${info.versionName.ifBlank { "—" }} (code ${info.versionCode})" else "—"
                            )
                            ViewerInfoRow(
                                label = "SDK levels",
                                value = if (info != null) "Min API ${info.minSdk} · Target API ${info.targetSdk}" else "—"
                            )
                            ViewerInfoRow(
                                label = "APK size",
                                value = formatBytes(info?.fileSizeBytes?.takeIf { it > 0L } ?: entry.sizeBytes)
                            )
                        }
                    }

                    if (info != null) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                        onClick = { permissionsExpanded = !permissionsExpanded },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Shield,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = "Permissions (${info.permissions.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Icon(
                                    imageVector = if (permissionsExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = if (permissionsExpanded) "Collapse" else "Expand"
                                )
                            }

                            if (permissionsExpanded) {
                                Spacer(Modifier.height(10.dp))
                                if (info.permissions.isEmpty()) {
                                    Text(
                                        text = "No permissions declared.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        info.permissions.forEach { perm ->
                                            Text(
                                                text = perm,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.5.sp
                                                ),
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
        }
    }
}

// --- 5. Hex Binary Viewer ---

@Composable
private fun HexViewerContent(
    entry: FileEntry,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onOpenInGander: () -> Unit,
    onOpenExternal: () -> Unit
) {
    var offset by remember(entry.path) { mutableLongStateOf(0L) }
    var chunk by remember(entry.path) { mutableStateOf<HexChunk?>(null) }
    var loading by remember(entry.path) { mutableStateOf(true) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }

    LaunchedEffect(entry.path, offset) {
        loading = true
        errorMessage = null
        withContext(Dispatchers.IO) { UniversalFilePreviewEngine.readHexChunk(entry.path, offset, HEX_PAGE_SIZE) }
            .onSuccess { chunk = it }
            .onFailure { errorMessage = it.message ?: "Unable to read binary chunk." }
        loading = false
    }

    val totalBytes = chunk?.totalBytes ?: entry.sizeBytes
    val pageEnd = (offset + HEX_PAGE_SIZE).coerceAtMost(totalBytes)

    FileViewerFloatingScaffold(
        title = entry.name,
        subtitle = String.format(Locale.US, "Offset 0x%08X · %s", offset, formatBytes(totalBytes)),
        onBack = onBack,
        topActions = {
            IconButton(onClick = onOpenInGander, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.Visibility, contentDescription = "Document View", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onShare, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.Share, contentDescription = "Share file", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onOpenExternal, modifier = Modifier.size(40.dp)) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open externally", modifier = Modifier.size(20.dp))
            }
        },
        bottomBar = {
            TextButton(
                onClick = { offset = (offset - HEX_PAGE_SIZE).coerceAtLeast(0L) },
                enabled = offset > 0L && !loading
            ) {
                Icon(Icons.Default.KeyboardArrowLeft, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(2.dp))
                Text("Prev 4 KB")
            }

            Text(
                text = if (totalBytes > 0L) String.format(Locale.US, "0x%X – 0x%X", offset, pageEnd) else "0 bytes",
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            TextButton(
                onClick = { offset += HEX_PAGE_SIZE },
                enabled = offset + HEX_PAGE_SIZE < totalBytes && !loading
            ) {
                Text("Next 4 KB")
                Spacer(Modifier.width(2.dp))
                Icon(Icons.Default.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    ) { contentPadding ->
        when {
            errorMessage != null -> FileViewerStatePlaceholder(errorMessage = errorMessage, onOpenExternal = onOpenExternal)
            !loading && (chunk == null || chunk!!.lines.isEmpty()) -> FileViewerStatePlaceholder(emptyMessage = "File is empty.")
            chunk == null -> Unit
            else -> {
                val hScroll = rememberScrollState()
                val allowFastScroll = totalBytes > HEX_PAGE_SIZE * 8L
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(end = if (allowFastScroll) 30.dp else 0.dp)
                            .horizontalScroll(hScroll),
                        contentPadding = PaddingValues(
                            start = 14.dp,
                            end = 14.dp,
                            top = contentPadding.calculateTopPadding() + 4.dp,
                            bottom = contentPadding.calculateBottomPadding()
                        ),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(chunk!!.lines) { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                softWrap = false
                            )
                        }
                    }
                    if (allowFastScroll) {
                        val maxOffset = ((totalBytes - 1L).coerceAtLeast(0L) / HEX_PAGE_SIZE) * HEX_PAGE_SIZE
                        FileViewerFastScrollRail(
                            progress = (offset.toDouble() / totalBytes.coerceAtLeast(1L).toDouble()).toFloat(),
                            indicatorLabel = { selected ->
                                "Offset ${formatBytes((selected * totalBytes.toDouble()).toLong())}"
                            },
                            onSeek = { selected ->
                                val selectedOffset = (selected * totalBytes.toDouble()).toLong()
                                offset = ((selectedOffset / HEX_PAGE_SIZE) * HEX_PAGE_SIZE).coerceIn(0L, maxOffset)
                            },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(vertical = 16.dp)
                        )
                    }
                }
            }
        }
    }
}

// --- 6. Text / Code / CSV / JSON Viewer & Editor ---

private const val LARGE_TEXT_MAX_LINE_SEGMENT_CHARS = 4096

private fun splitForLargeTextViewer(
    text: String,
    maxSegmentChars: Int = LARGE_TEXT_MAX_LINE_SEGMENT_CHARS
): List<String> {
    if (text.isEmpty()) return emptyList()
    val result = ArrayList<String>()
    var lineStart = 0
    val len = text.length
    while (lineStart <= len) {
        val nextNewline = text.indexOf('\n', lineStart)
        val lineEnd = if (nextNewline >= 0) nextNewline else len
        val trimmedEnd = if (lineEnd > lineStart && text[lineEnd - 1] == '\r') lineEnd - 1 else lineEnd
        val lineLength = trimmedEnd - lineStart
        if (lineLength <= maxSegmentChars) {
            result.add(text.substring(lineStart, trimmedEnd))
        } else {
            var segStart = lineStart
            while (segStart < trimmedEnd) {
                val segEnd = minOf(segStart + maxSegmentChars, trimmedEnd)
                result.add(text.substring(segStart, segEnd))
                segStart = segEnd
            }
        }
        if (nextNewline < 0) break
        lineStart = nextNewline + 1
    }
    return result
}

@Composable
private fun TextEditorContent(
    entry: FileEntry,
    onBack: () -> Unit,
    onOpenInGander: () -> Unit,
    onOpenExternal: () -> Unit,
    onSwitchToHex: () -> Unit,
    onSave: (String, onSaved: () -> Unit) -> Unit,
    forceReadOnly: Boolean = false,
    readOnlyBadgeLabel: String? = null
) {
    var loading by remember(entry.path) { mutableStateOf(true) }
    var loadError by remember(entry.path) { mutableStateOf<String?>(null) }
    var savedText by remember(entry.path) { mutableStateOf("") }
    var content by remember(entry.path) { mutableStateOf("") }
    var currentChunk by remember(entry.path) { mutableStateOf<TextFileChunk?>(null) }
    var pageStartOffsets by remember(entry.path) { mutableStateOf(listOf(0L)) }
    var pageIndex by remember(entry.path) { mutableIntStateOf(0) }
    var showSearchBar by remember(entry.path) { mutableStateOf(false) }
    var searchQuery by remember(entry.path) { mutableStateOf("") }
    var formatError by remember(entry.path) { mutableStateOf<String?>(null) }

    val currentOffset = pageStartOffsets.getOrElse(pageIndex) { 0L }
    val largeTextListState = rememberLazyListState()

    LaunchedEffect(entry.path, currentOffset) {
        loading = true
        loadError = null
        formatError = null
        withContext(Dispatchers.IO) {
            FileExplorerEngine.readTextChunk(
                entry.path,
                offset = currentOffset,
                alignToLineBoundary = currentOffset > 0L && pageIndex == 0 && pageStartOffsets.size == 1
            )
        }
            .onSuccess { chunk ->
                currentChunk = chunk
                savedText = chunk.text
                content = chunk.text
                if (!chunk.isFullFile) {
                    largeTextListState.scrollToItem(0)
                }
            }
            .onFailure { err ->
                loadError = err.message ?: "Unable to read text file."
            }
        loading = false
    }

    val isLargePagedMode = currentChunk?.let { !it.isFullFile }
        ?: (entry.sizeBytes > FileExplorerEngine.MAX_TEXT_EDITOR_BYTES)
    val canEditInline = entry.canWrite && !isLargePagedMode && !forceReadOnly
    val hasChanges = !loading && loadError == null && canEditInline && content != savedText
    val isJson = entry.extension.equals("json", ignoreCase = true) || entry.name.endsWith(".json", ignoreCase = true)
    val isCsv = entry.extension.equals("csv", ignoreCase = true) || entry.extension.equals("tsv", ignoreCase = true)
    var showCsvTable by remember(entry.path) { mutableStateOf(isCsv) }

    val csvRows = remember(content, isCsv, showCsvTable) {
        if (isCsv && showCsvTable) {
            val normalized = if (entry.extension.equals("tsv", ignoreCase = true)) content.replace('\t', ',') else content
            UniversalFilePreviewEngine.parseCsvPreview(normalized, maxRows = 120)
        } else {
            emptyList()
        }
    }
    val largeTextLines = remember(content, isLargePagedMode) {
        if (isLargePagedMode) splitForLargeTextViewer(content) else emptyList()
    }
    val lineCount = remember(content) { if (content.isEmpty()) 0 else content.count { it == '\n' } + 1 }
    val matchCount = remember(content, searchQuery) {
        if (searchQuery.isEmpty()) 0
        else {
            var count = 0
            var index = 0
            while (index in content.indices) {
                val found = content.indexOf(searchQuery, startIndex = index, ignoreCase = true)
                if (found >= 0) {
                    count++
                    index = found + searchQuery.length
                } else break
            }
            count
        }
    }

    val activeChunk = currentChunk

    FileViewerFloatingScaffold(
        title = entry.name,
        subtitle = when {
            loadError != null -> formatBytes(entry.sizeBytes)
            isLargePagedMode && activeChunk != null -> {
                "Page ${pageIndex + 1} · ${formatBytes(activeChunk.startOffset)}–${formatBytes(activeChunk.endOffset)} / ${formatBytes(activeChunk.totalBytes)}"
            }
            loading && activeChunk == null -> formatBytes(entry.sizeBytes)
            else -> buildString {
                append("$lineCount lines · ${content.length} chars")
                if (hasChanges) append(" · Unsaved")
            }
        },
        subtitleColor = if (hasChanges) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        onBack = onBack,
        badge = if (!canEditInline) {
            {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            Icons.Default.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(11.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = readOnlyBadgeLabel ?: if (isLargePagedMode) "Large file · Read-only" else "Read-only",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
        } else null,
        topActions = {
            if (!loading && loadError == null) {
                IconButton(onClick = { showSearchBar = !showSearchBar }, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.Search, contentDescription = "Find in file", modifier = Modifier.size(20.dp))
                }
                if (isCsv) {
                    IconButton(onClick = { showCsvTable = !showCsvTable }, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = if (showCsvTable) Icons.Default.Edit else Icons.Default.GridView,
                            contentDescription = if (showCsvTable) {
                                if (canEditInline) "Edit raw text" else "View raw text"
                            } else {
                                "Table preview"
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                if (isJson && canEditInline) {
                    IconButton(
                        onClick = {
                            formatError = null
                            UniversalFilePreviewEngine.prettyFormatJson(content)
                                .onSuccess { content = it }
                                .onFailure { formatError = "Invalid JSON: ${it.message ?: "parse error"}" }
                        },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = "Pretty format JSON", modifier = Modifier.size(20.dp))
                    }
                }
            }
            IconButton(onClick = onOpenInGander, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Default.Visibility, contentDescription = "Document View", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onOpenExternal, modifier = Modifier.size(38.dp)) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open externally", modifier = Modifier.size(20.dp))
            }
            if (!loading && loadError == null && canEditInline && hasChanges) {
                FloatingPillActionButton(
                    label = "Save",
                    icon = Icons.Default.Check,
                    onClick = { onSave(content) { savedText = content } }
                )
            }
        },
        bottomBar = if (loadError == null && isLargePagedMode && activeChunk != null) {
            {
                val progressPercent = if (activeChunk.totalBytes <= 0L) {
                    100
                } else {
                    ((activeChunk.endOffset * 100L) / activeChunk.totalBytes).toInt().coerceIn(0, 100)
                }
                TextButton(
                    enabled = pageIndex > 0,
                    onClick = { pageIndex = (pageIndex - 1).coerceAtLeast(0) }
                ) {
                    Icon(Icons.Default.KeyboardArrowLeft, contentDescription = null)
                    Text("Prev")
                }
                Text(
                    text = "Page ${pageIndex + 1} · $progressPercent%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
                TextButton(
                    enabled = activeChunk.hasMore,
                    onClick = {
                        val nextOffset = activeChunk.endOffset
                        val nextIdx = pageIndex + 1
                        if (nextIdx >= pageStartOffsets.size) {
                            pageStartOffsets = pageStartOffsets + nextOffset
                        }
                        pageIndex = nextIdx
                    }
                ) {
                    Text("Next")
                    Icon(Icons.Default.KeyboardArrowRight, contentDescription = null)
                }
            }
        } else null
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(top = contentPadding.calculateTopPadding())
        ) {
            when {
                loadError != null -> FileViewerStatePlaceholder(
                    errorMessage = loadError,
                    onOpenExternal = onOpenExternal,
                    secondaryActionLabel = "Inspect as Hex",
                    onSecondaryAction = onSwitchToHex
                )
                else -> {
                    if (showSearchBar) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 4.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    singleLine = true,
                                    shape = CircleShape,
                                    placeholder = {
                                        Text(if (isLargePagedMode) "Find in current page…" else "Find in file…")
                                    },
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                    trailingIcon = {
                                        if (searchQuery.isNotEmpty()) {
                                            IconButton(onClick = { searchQuery = "" }) {
                                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = if (matchCount > 0) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHighest
                                ) {
                                    Text(
                                        text = "$matchCount",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (matchCount > 0) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    formatError?.let { err ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { formatError = null }, modifier = Modifier.size(24.dp)) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Dismiss error",
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (isCsv && showCsvTable && csvRows.isNotEmpty()) {
                        val hScroll = rememberScrollState()
                        LazyColumn(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            modifier = Modifier
                                .fillMaxSize()
                                .horizontalScroll(hScroll),
                            contentPadding = PaddingValues(
                                start = 14.dp,
                                end = 14.dp,
                                top = 8.dp,
                                bottom = contentPadding.calculateBottomPadding()
                            ),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            itemsIndexed(csvRows) { rowIndex, cols ->
                                val isHeader = rowIndex == 0
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = when {
                                        isHeader -> MaterialTheme.colorScheme.secondaryContainer
                                        rowIndex % 2 == 0 -> MaterialTheme.colorScheme.surfaceContainerLow
                                        else -> MaterialTheme.colorScheme.surface
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        cols.forEach { cell ->
                                            Text(
                                                text = cell,
                                                style = if (isHeader) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
                                                fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.width(140.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else if (isLargePagedMode) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(
                                    start = 14.dp,
                                    end = 14.dp,
                                    top = 6.dp,
                                    bottom = contentPadding.calculateBottomPadding()
                                )
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                SelectionContainer {
                                    LazyColumn(
                                        flingBehavior = rememberGalleryFlingBehavior(),
                                        state = largeTextListState,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(end = if (activeChunk != null) 28.dp else 0.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        itemsIndexed(largeTextLines) { _, line ->
                                            val isMatch = searchQuery.isNotEmpty() && line.contains(searchQuery, ignoreCase = true)
                                            Text(
                                                text = if (line.isEmpty()) " " else line,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 13.sp,
                                                    lineHeight = 19.sp
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(
                                                        color = if (isMatch) {
                                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                                        } else {
                                                            Color.Transparent
                                                        },
                                                        shape = RoundedCornerShape(4.dp)
                                                    )
                                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                                activeChunk?.takeIf { it.totalBytes > 0L }?.let { chunkForScroll ->
                                    FileViewerFastScrollRail(
                                        progress = (chunkForScroll.startOffset.toDouble() / chunkForScroll.totalBytes.toDouble()).toFloat(),
                                        indicatorLabel = { selected ->
                                            "${formatBytes((selected * chunkForScroll.totalBytes.toDouble()).toLong())} / ${formatBytes(chunkForScroll.totalBytes)}"
                                        },
                                        onSeek = { selected ->
                                            val maxOffset = (chunkForScroll.totalBytes - 1L).coerceAtLeast(0L)
                                            val targetOffset = (selected * chunkForScroll.totalBytes.toDouble())
                                                .toLong()
                                                .coerceIn(0L, maxOffset)
                                            pageStartOffsets = listOf(targetOffset)
                                            pageIndex = 0
                                        },
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .padding(vertical = 16.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = content,
                            onValueChange = {
                                if (canEditInline) {
                                    content = it
                                    formatError = null
                                }
                            },
                            readOnly = !canEditInline,
                            shape = RoundedCornerShape(20.dp),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            ),
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(
                                    start = 14.dp,
                                    end = 14.dp,
                                    top = 6.dp,
                                    bottom = contentPadding.calculateBottomPadding()
                                )
                        )
                    }
                }
            }
        }
    }
}

package com.amresalehin.emregallery.ui

import android.graphics.Bitmap
import android.media.MediaPlayer
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.amresalehin.emregallery.files.ApkInfo
import com.amresalehin.emregallery.files.AudioFileMetadata
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.files.FileExplorerToolsEngine
import com.amresalehin.emregallery.files.HexChunk
import com.amresalehin.emregallery.files.PdfDocumentSession
import com.amresalehin.emregallery.files.UniversalFilePreviewEngine
import com.amresalehin.emregallery.files.ZipEntryInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private const val HEX_PAGE_SIZE = 4096

@Composable
private fun ConfigureFullscreenDialogWindow(hideSystemBars: Boolean) {
    val view = LocalView.current
    val dialogWindow = (view.parent as? DialogWindowProvider)?.window
    DisposableEffect(dialogWindow, hideSystemBars) {
        val window = dialogWindow
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            if (hideSystemBars) {
                controller?.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller?.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (hideSystemBars) {
                controller?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfViewerDialog(
    entry: FileEntry,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit
) {
    var pageCount by remember(entry.path) { mutableIntStateOf(0) }
    var currentPage by remember(entry.path) { mutableIntStateOf(0) }
    var pageBitmap by remember(entry.path) { mutableStateOf<Bitmap?>(null) }
    var loadingDoc by remember(entry.path) { mutableStateOf(true) }
    var loadingPage by remember(entry.path) { mutableStateOf(false) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }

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

    LaunchedEffect(entry.path) {
        loadingDoc = true
        errorMessage = null
        val opened = withContext(Dispatchers.IO) {
            PdfDocumentSession.open(entry.path)
        }
        opened.onSuccess { session ->
            runCatching { pdfSession?.close() }
            pdfSession = session
            pageCount = session.pageCount
            currentPage = 0
            if (session.pageCount <= 0) {
                errorMessage = "This PDF has no renderable pages or could not be opened."
            }
        }.onFailure { err ->
            errorMessage = err.message ?: "Unable to open PDF document."
        }
        loadingDoc = false
    }

    val renderBucketWidth = if (zoom > 1.5f) 2200 else 1280
    LaunchedEffect(pdfSession, currentPage, pageCount, renderBucketWidth) {
        val session = pdfSession ?: return@LaunchedEffect
        if (pageCount <= 0 || currentPage !in 0 until pageCount) return@LaunchedEffect
        loadingPage = true
        val bmpResult = withContext(Dispatchers.IO) {
            runCatching { session.renderPage(currentPage, targetWidthPx = renderBucketWidth) }
        }
        bmpResult.onSuccess { bmp ->
            if (bmp != null) {
                pageBitmap = bmp
                errorMessage = null
            } else {
                errorMessage = "Failed to render page ${currentPage + 1}."
            }
        }.onFailure { err ->
            errorMessage = err.message ?: "Failed to render page ${currentPage + 1}."
        }
        loadingPage = false
    }

    var showControls by remember(entry.path) { mutableStateOf(true) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        ConfigureFullscreenDialogWindow(hideSystemBars = true)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(entry.path) {
                        detectTapGestures(onTap = { showControls = !showControls })
                    },
                contentAlignment = Alignment.Center
            ) {
                when {
                    loadingDoc -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = "Loading PDF…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    errorMessage != null && pageBitmap == null -> {
                        Column(
                            modifier = Modifier.padding(24.dp),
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
                                text = errorMessage ?: "Unable to display PDF.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FilledTonalButton(onClick = onOpenExternal) {
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Open externally")
                            }
                        }
                    }
                    else -> {
                        val bmp = pageBitmap
                        if (bmp != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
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
                        }
                        if (loadingPage) {
                            CircularProgressIndicator(modifier = Modifier.size(36.dp))
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                TopAppBar(
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f)
                    ),
                    title = {
                        Column {
                            Text(
                                text = entry.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = when {
                                    loadingDoc -> "Opening PDF…"
                                    pageCount > 0 -> "${currentPage + 1} / $pageCount · ${(zoom * 100).toInt()}%"
                                    else -> formatBytes(entry.sizeBytes)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close PDF viewer")
                        }
                    },
                    actions = {
                        IconButton(onClick = onShare) {
                            Icon(Icons.Default.Share, contentDescription = "Share PDF")
                        }
                        IconButton(onClick = onOpenExternal) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open externally")
                        }
                    }
                )
            }

            AnimatedVisibility(
                visible = showControls && pageCount > 0,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Surface(
                    tonalElevation = 3.dp,
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            FilledTonalIconButton(
                                onClick = { if (currentPage > 0) currentPage-- },
                                enabled = currentPage > 0 && !loadingPage
                            ) {
                                Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "Previous page")
                            }
                            Text(
                                text = "${currentPage + 1} / $pageCount",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                            FilledTonalIconButton(
                                onClick = { if (currentPage < pageCount - 1) currentPage++ },
                                enabled = currentPage < pageCount - 1 && !loadingPage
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
                                enabled = zoom > 1f
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = "Zoom out")
                            }
                            IconButton(
                                onClick = {
                                    zoom = 1f
                                    panX = 0f
                                    panY = 0f
                                },
                                enabled = zoom != 1f || panX != 0f || panY != 0f
                            ) {
                                Icon(Icons.Default.RestartAlt, contentDescription = "Reset zoom")
                            }
                            IconButton(
                                onClick = { zoom = (zoom + 0.5f).coerceAtMost(4f) },
                                enabled = zoom < 4f
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Zoom in")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlayerBottomSheet(
    entry: FileEntry,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit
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
                runCatching {
                    if (mp.isPlaying) mp.stop()
                }
                runCatching { mp.release() }
            }
        }
    }

    LaunchedEffect(isPlaying, mediaPlayer) {
        while (isPlaying) {
            val mp = mediaPlayer ?: break
            val current = runCatching { mp.currentPosition.toLong() }.getOrDefault(positionMs)
            positionMs = current.coerceAtLeast(0L)
            if (!isSeeking) {
                seekSliderValue = positionMs.toFloat()
            }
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(56.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Audiotrack,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = trackTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (artistAlbum.isNotBlank()) {
                        Text(
                            text = artistAlbum,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val techParts = buildList {
                        add(formatBytes(entry.sizeBytes))
                        val bitrate = metadata?.bitrateKbps ?: 0
                        if (bitrate > 0) add("$bitrate kbps")
                        val sampleRate = metadata?.sampleRateHz ?: 0
                        if (sampleRate > 0) {
                            add(String.format(Locale.US, "%.1f kHz", sampleRate / 1000.0))
                        }
                        metadata?.mimeType?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                    Text(
                        text = techParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (errorMessage != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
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

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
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

                Spacer(Modifier.width(12.dp))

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

                Spacer(Modifier.width(12.dp))

                TextButton(
                    onClick = {
                        val maxPos = effectiveDuration.coerceAtLeast(0L)
                        val target = (positionMs + 10_000L).coerceAtMost(maxPos)
                        runCatching { mediaPlayer?.seekTo(target.toInt()) }
                        positionMs = target
                        seekSliderValue = target.toFloat()
                    },
                    enabled = isPrepared && effectiveDuration > 0L
                ) {
                    Text("+10s")
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onShare,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Share")
                }
                FilledTonalButton(
                    onClick = onOpenExternal,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open with")
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZipArchiveBrowserDialog(
    entry: FileEntry,
    onExtractAll: () -> Unit,
    onExtractEntry: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var entries by remember(entry.path) { mutableStateOf<List<ZipEntryInfo>>(emptyList()) }
    var loading by remember(entry.path) { mutableStateOf(true) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }
    var filterQuery by remember(entry.path) { mutableStateOf("") }

    LaunchedEffect(entry.path) {
        loading = true
        errorMessage = null
        val result = withContext(Dispatchers.IO) {
            FileExplorerToolsEngine.listZipEntries(entry.path)
        }
        result.onSuccess { list ->
            entries = list
        }.onFailure { err ->
            errorMessage = err.message ?: "Unable to read ZIP archive."
        }
        loading = false
    }

    val filteredEntries = remember(entries, filterQuery) {
        if (filterQuery.isBlank()) entries
        else entries.filter { it.name.contains(filterQuery.trim(), ignoreCase = true) }
    }
    val totalCompressed = remember(entries) { entries.sumOf { it.compressedSize.coerceAtLeast(0L) } }
    val totalUncompressed = remember(entries) { entries.sumOf { it.uncompressedSize.coerceAtLeast(0L) } }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        ConfigureFullscreenDialogWindow(hideSystemBars = true)
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                TopAppBar(
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    title = {
                        Column {
                            Text(
                                text = entry.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = if (loading) "Reading archive…" else "${entries.size} entries · ${formatBytes(entry.sizeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close archive browser")
                        }
                    },
                    actions = {
                        FilledTonalButton(
                            onClick = onExtractAll,
                            enabled = !loading && errorMessage == null,
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(Icons.Default.Unarchive, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Extract all")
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
                if (!loading && errorMessage == null && entries.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val ratio = if (totalUncompressed > 0L) {
                                ((1.0 - (totalCompressed.toDouble() / totalUncompressed.toDouble())) * 100.0)
                                    .coerceIn(0.0, 100.0)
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
                    loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    errorMessage != null -> {
                        Box(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text(
                                    text = errorMessage ?: "Failed to read archive.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    filteredEntries.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = if (entries.isEmpty()) "Archive is empty." else "No entries match \"$filterQuery\".",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filteredEntries, key = { it.name }) { item ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(enabled = !item.isDirectory) {
                                            onExtractEntry(item.name)
                                        }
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
                                            tint = if (item.isDirectory) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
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
                                            IconButton(onClick = { onExtractEntry(item.name) }) {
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
                    }
                }
            }
        }
    }
}

@Composable
fun ApkInspectorDialog(
    entry: FileEntry,
    onInstallOrOpen: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var apkInfo by remember(entry.path) { mutableStateOf<ApkInfo?>(null) }
    var loading by remember(entry.path) { mutableStateOf(true) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }
    var permissionsExpanded by remember(entry.path) { mutableStateOf(false) }

    LaunchedEffect(entry.path) {
        loading = true
        errorMessage = null
        val result = withContext(Dispatchers.IO) {
            runCatching { FileExplorerToolsEngine.inspectApk(context, entry.path) }
        }
        result.onSuccess { info ->
            apkInfo = info
            if (info == null) {
                errorMessage = "Could not parse APK package metadata."
            }
        }.onFailure { err ->
            errorMessage = err.message ?: "Failed to inspect APK file."
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Apps, contentDescription = null) },
        title = {
            Text(
                text = apkInfo?.appName?.takeIf { it.isNotBlank() } ?: entry.name,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            when {
                loading -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(32.dp))
                    }
                }
                apkInfo == null -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorMessage ?: "Unable to inspect this APK.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = "File size: ${formatBytes(entry.sizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> {
                    val info = apkInfo!!
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ViewerInfoRow("Package", info.packageName.ifBlank { "Unknown" }, monospace = true)
                        ViewerInfoRow(
                            label = "Version",
                            value = "${info.versionName.ifBlank { "—" }} (code ${info.versionCode})"
                        )
                        ViewerInfoRow(
                            label = "SDK levels",
                            value = "Min API ${info.minSdk} · Target API ${info.targetSdk}"
                        )
                        ViewerInfoRow(
                            label = "APK size",
                            value = formatBytes(info.fileSizeBytes.takeIf { it > 0L } ?: entry.sizeBytes)
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            onClick = { permissionsExpanded = !permissionsExpanded },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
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
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "Permissions (${info.permissions.size})",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Icon(
                                        imageVector = if (permissionsExpanded) {
                                            Icons.Default.KeyboardArrowUp
                                        } else {
                                            Icons.Default.KeyboardArrowDown
                                        },
                                        contentDescription = if (permissionsExpanded) "Collapse" else "Expand"
                                    )
                                }

                                if (permissionsExpanded) {
                                    Spacer(Modifier.height(8.dp))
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
                                                        fontSize = 11.sp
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
        },
        confirmButton = {
            Button(onClick = onInstallOrOpen) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open / Install")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HexBinaryViewerDialog(
    entry: FileEntry,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit
) {
    var offset by remember(entry.path) { mutableLongStateOf(0L) }
    var chunk by remember(entry.path) { mutableStateOf<HexChunk?>(null) }
    var loading by remember(entry.path) { mutableStateOf(true) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }

    LaunchedEffect(entry.path, offset) {
        loading = true
        errorMessage = null
        val result = withContext(Dispatchers.IO) {
            UniversalFilePreviewEngine.readHexChunk(entry.path, offset, HEX_PAGE_SIZE)
        }
        result.onSuccess { loaded ->
            chunk = loaded
        }.onFailure { err ->
            errorMessage = err.message ?: "Unable to read binary chunk."
        }
        loading = false
    }

    val totalBytes = chunk?.totalBytes ?: entry.sizeBytes
    val pageEnd = (offset + HEX_PAGE_SIZE).coerceAtMost(totalBytes)
    val hasPrev = offset > 0L
    val hasNext = offset + HEX_PAGE_SIZE < totalBytes

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        ConfigureFullscreenDialogWindow(hideSystemBars = true)
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                TopAppBar(
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    title = {
                        Column {
                            Text(
                                text = entry.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Offset 0x%08X · %s",
                                    offset,
                                    formatBytes(totalBytes)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close hex viewer")
                        }
                    },
                    actions = {
                        IconButton(onClick = onOpenExternal) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open externally")
                        }
                    }
                )
            },
            bottomBar = {
                Surface(
                    tonalElevation = 3.dp,
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        FilledTonalButton(
                            onClick = { offset = (offset - HEX_PAGE_SIZE).coerceAtLeast(0L) },
                            enabled = hasPrev && !loading
                        ) {
                            Icon(Icons.Default.KeyboardArrowLeft, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Prev 4 KB")
                        }

                        Text(
                            text = if (totalBytes > 0L) {
                                String.format(Locale.US, "0x%X – 0x%X", offset, pageEnd)
                            } else {
                                "0 bytes"
                            },
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        FilledTonalButton(
                            onClick = { offset += HEX_PAGE_SIZE },
                            enabled = hasNext && !loading
                        ) {
                            Text("Next 4 KB")
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Default.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            ) {
                when {
                    loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    errorMessage != null -> {
                        Box(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text(
                                    text = errorMessage ?: "Error reading file.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    chunk == null || chunk!!.lines.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "File is empty.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    else -> {
                        val hScroll = rememberScrollState()
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .horizontalScroll(hScroll),
                            contentPadding = PaddingValues(12.dp),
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
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnhancedTextCodeEditorDialog(
    entry: FileEntry,
    initialText: String,
    onSave: (String) -> Unit,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit
) {
    var content by remember(entry.path, initialText) { mutableStateOf(initialText) }
    var showSearchBar by remember(entry.path) { mutableStateOf(false) }
    var searchQuery by remember(entry.path) { mutableStateOf("") }
    var formatError by remember(entry.path) { mutableStateOf<String?>(null) }

    val hasChanges = content != initialText
    val isJson = entry.extension.equals("json", ignoreCase = true) ||
        entry.name.endsWith(".json", ignoreCase = true)
    val isCsv = entry.extension.equals("csv", ignoreCase = true) ||
        entry.extension.equals("tsv", ignoreCase = true)
    var showCsvTable by remember(entry.path) { mutableStateOf(isCsv) }
    val csvRows = remember(content, isCsv, showCsvTable) {
        if (isCsv && showCsvTable) {
            val normalized = if (entry.extension.equals("tsv", ignoreCase = true)) {
                content.replace('	', ',')
            } else {
                content
            }
            UniversalFilePreviewEngine.parseCsvPreview(normalized, maxRows = 120)
        } else {
            emptyList()
        }
    }
    val lineCount = remember(content) {
        if (content.isEmpty()) 0 else content.count { it == '\n' } + 1
    }
    val charCount = content.length
    val matchCount = remember(content, searchQuery) {
        if (searchQuery.isEmpty()) {
            0
        } else {
            var count = 0
            var index = 0
            while (index >= 0 && index < content.length) {
                val found = content.indexOf(searchQuery, startIndex = index, ignoreCase = true)
                if (found >= 0) {
                    count++
                    index = found + searchQuery.length
                } else {
                    break
                }
            }
            count
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        ConfigureFullscreenDialogWindow(hideSystemBars = true)
        Scaffold(
            contentWindowInsets = WindowInsets.ime,
            topBar = {
                TopAppBar(
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    title = {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = entry.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (!entry.canWrite) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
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
                                                modifier = Modifier.size(12.dp),
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                            Text(
                                                text = "Read-only",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                text = buildString {
                                    append("$lineCount lines · $charCount chars")
                                    if (hasChanges) append(" · Unsaved")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasChanges) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close editor")
                        }
                    },
                    actions = {
                        IconButton(onClick = { showSearchBar = !showSearchBar }) {
                            Icon(Icons.Default.Search, contentDescription = "Find in file")
                        }
                        if (isCsv) {
                            IconButton(onClick = { showCsvTable = !showCsvTable }) {
                                Icon(
                                    imageVector = if (showCsvTable) Icons.Default.Edit else Icons.Default.GridView,
                                    contentDescription = if (showCsvTable) "Edit raw text" else "Table preview"
                                )
                            }
                        }
                        if (isJson && entry.canWrite) {
                            IconButton(
                                onClick = {
                                    formatError = null
                                    UniversalFilePreviewEngine.prettyFormatJson(content)
                                        .onSuccess { pretty -> content = pretty }
                                        .onFailure { err ->
                                            formatError = "Invalid JSON: ${err.message ?: "parse error"}"
                                        }
                                }
                            ) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = "Pretty format JSON")
                            }
                        }
                        IconButton(onClick = onOpenExternal) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open externally")
                        }
                        FilledTonalButton(
                            onClick = { onSave(content) },
                            enabled = hasChanges && entry.canWrite,
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Save")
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
                if (showSearchBar) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                placeholder = { Text("Find in file…") },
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
                                shape = RoundedCornerShape(10.dp),
                                color = if (matchCount > 0) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                }
                            ) {
                                Text(
                                    text = if (searchQuery.isEmpty()) "0" else "$matchCount",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (matchCount > 0) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                if (formatError != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatError!!,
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
                        modifier = Modifier
                            .fillMaxSize()
                            .horizontalScroll(hScroll)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(csvRows) { rowIndex, cols ->
                            val isHeader = rowIndex == 0
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isHeader) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else if (rowIndex % 2 == 0) {
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                } else {
                                    MaterialTheme.colorScheme.surface
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    cols.forEach { cell ->
                                        Text(
                                            text = cell,
                                            style = if (isHeader) {
                                                MaterialTheme.typography.labelMedium
                                            } else {
                                                MaterialTheme.typography.bodySmall
                                            },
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
                } else {
                OutlinedTextField(
                    value = content,
                    onValueChange = {
                        if (entry.canWrite) {
                            content = it
                            formatError = null
                        }
                    },
                    readOnly = !entry.canWrite,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp)
                )
                }
            }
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

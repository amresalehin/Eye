package com.amresalehin.emre.video

import com.amresalehin.emre.core.ui.EmreTextField
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.view.TextureView
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem as Media3MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emre.core.catalog.MediaItem
import kotlinx.coroutines.Job
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.amresalehin.emre.video.cinema.EmreFilmAudioDsp
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import com.amresalehin.emre.core.media.formatDuration
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emre.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.gallery.viewer.ShadowedViewerIcon
import com.amresalehin.emre.gallery.viewer.viewerTextShadow
import com.amresalehin.emre.imagestudio.PickerBarActionPill
import com.amresalehin.emre.imagestudio.PickerFloatingSearchBar
import com.amresalehin.emre.imagestudio.StudioAdaptivePillRow
import com.amresalehin.emre.imagestudio.StudioPillChip
import com.amresalehin.emre.imagestudio.StudioSliderRow
import com.amresalehin.emre.video.cinema.EmreFilmAudioDspControls
import com.amresalehin.emre.video.cinema.EmreFilmCaptionsAndTime
import com.amresalehin.emre.video.cinema.EmreFilmCaptionsControls
import com.amresalehin.emre.video.cinema.EmreFilmColorPipeline
import com.amresalehin.emre.video.cinema.EmreFilmEditSpec
import com.amresalehin.emre.video.cinema.EmreFilmGradeControls
import com.amresalehin.emre.video.cinema.EmreFilmScopes
import com.amresalehin.emre.video.cinema.EmreFilmTimecodeAndMarkersCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

private enum class VideoStudioTab(val label: String, val icon: ImageVector) {
    TRIM("Trim", Icons.Outlined.Tune),
    TRANSFORM("Crop", Icons.Outlined.ScreenRotation),
    TEXT("Text", Icons.Filled.TextFields),
    AUDIO("Audio", Icons.Filled.Audiotrack),
    COLOR("Color", Icons.Filled.Palette),
    EXPORT("Export", Icons.Outlined.AutoAwesome),
}

private val SPEED_OPTIONS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 4f)

/**
 * 100% native pure-Kotlin monochrome Video Editor Studio matching Emre's Image Studio:
 * floating pill top bar, fixed outlined resizable canvas with full real-time live previews
 * (color/filters, trim/cut scrubbing, crop, rotate/flip, text pill, synced BGM, and ONNX cutout),
 * choice pill rows, monochrome sliders, and floating bottom navigation dock.
 */
@Composable
fun NativeVideoEditorScreen(
    request: VideoEditorRequest?,
    allGalleryMedia: List<MediaItem> = emptyList(),
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit = {},
    onSaved: (VideoSaveResult, Boolean) -> Unit = { _, _ -> },
) {
    val galleryVideos = remember(allGalleryMedia) {
        allGalleryMedia.filter { it.isVideo && !it.isTrashed }
    }
    var activeUris by remember(request) {
        mutableStateOf(VideoEditorLauncher.extractUris(request?.items.orEmpty()))
    }
    val launchedDirectly = remember(request) {
        VideoEditorLauncher.extractUris(request?.items.orEmpty()).isNotEmpty()
    }

    if (activeUris.isEmpty()) {
        VideoPickerHub(
            galleryVideos = galleryVideos,
            onBack = onBack,
            onSelectUris = { uris -> activeUris = uris },
        )
    } else {
        VideoEditorStudio(
            uris = activeUris,
            returnToViewerOnSave = request?.returnToViewerOnSave == true,
            onPickDifferentVideos = { activeUris = emptyList() },
            onBack = {
                if (launchedDirectly) {
                    onBack()
                } else {
                    activeUris = emptyList()
                }
            },
            onShowMessage = onShowMessage,
            onSaved = onSaved,
            onExportFinished = onBack,
        )
    }
}

@Composable
private fun VideoPickerHub(
    galleryVideos: List<MediaItem>,
    onBack: () -> Unit,
    onSelectUris: (List<Uri>) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedUris by remember { mutableStateOf<List<String>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    val filteredVideos = remember(galleryVideos, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            galleryVideos
        } else {
            galleryVideos.filter { item ->
                item.name.contains(q, ignoreCase = true) ||
                    item.relativePath.contains(q, ignoreCase = true)
            }
        }
    }
    val gridState = rememberLazyGridState()
    val showBackToTop by remember(gridState) {
        derivedStateOf {
            gridState.firstVisibleItemIndex > 6 || gridState.firstVisibleItemScrollOffset > 1200
        }
    }

    val systemPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 12)
    ) { uris ->
        if (uris.isNotEmpty()) onSelectUris(uris)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        if (galleryVideos.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.surfaceContainerLowest,
                    border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VideoLibrary,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(36.dp),
                        )
                        Text(
                            text = "No videos in your gallery yet",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface,
                        )
                        StudioPillChip(
                            label = "Choose Video",
                            selected = true,
                            icon = Icons.Outlined.Add,
                            onClick = {
                                systemPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                )
                            },
                        )
                    }
                }
            }
        } else if (filteredVideos.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(top = 76.dp, start = 24.dp, end = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "No videos match \"$searchQuery\"",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(3),
                flingBehavior = rememberGalleryFlingBehavior(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 76.dp,
                    bottom = 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(filteredVideos, key = { it.id }) { item ->
                    val index = selectedUris.indexOf(item.uri)
                    val isSelected = index >= 0
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceContainerLowest)
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) colors.inverseSurface else colors.outlineVariant.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(14.dp),
                            )
                            .clickable {
                                if (selectedUris.isEmpty()) {
                                    onSelectUris(listOf(Uri.parse(item.uri)))
                                } else {
                                    selectedUris = if (isSelected) {
                                        selectedUris - item.uri
                                    } else {
                                        selectedUris + item.uri
                                    }
                                }
                            },
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(item.uri)
                                .crossfade(true)
                                .build(),
                            contentDescription = item.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) colors.inverseSurface else Color.Black.copy(alpha = 0.55f)
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                                .clickable {
                                    selectedUris = if (isSelected) {
                                        selectedUris - item.uri
                                    } else {
                                        selectedUris + item.uri
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = colors.inverseOnSurface,
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(6.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.65f))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Videocam,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(11.dp),
                                )
                                if (item.durationMillis > 0L) {
                                    Text(
                                        text = VideoEditorEngine.formatDuration(item.durationMillis),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            HomeFastGridScrollbar(
                gridState = gridState,
                thumbColor = colors.primary,
            )
            CollectionBackToTopButton(
                visible = showBackToTop,
                onClick = { scope.launch { gridState.animateScrollToItem(0) } },
                bottomPadding = 20.dp,
            )
            }
        }

        // Single app-style floating search top bar with Back & Pick/Edit/Merge buttons inside it
        PickerFloatingSearchBar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = when {
                selectedUris.isNotEmpty() -> "${selectedUris.size} selected · Search videos…"
                galleryVideos.isEmpty() -> "Search videos…"
                else -> "Search videos or folders…"
            },
            leadingIcon = Icons.AutoMirrored.Outlined.ArrowBack,
            leadingContentDescription = "Back",
            onLeadingClick = onBack,
            searchEnabled = galleryVideos.isNotEmpty(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            trailingContent = {
                if (selectedUris.isNotEmpty()) {
                    PickerBarActionPill(
                        label = if (selectedUris.size > 1) "Merge (${selectedUris.size})" else "Edit",
                        highlighted = true,
                        icon = Icons.Outlined.Check,
                        onClick = { onSelectUris(selectedUris.map(Uri::parse)) },
                    )
                } else {
                    PickerBarActionPill(
                        label = "Pick",
                        highlighted = false,
                        icon = Icons.Outlined.Add,
                        onClick = {
                            systemPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                    )
                }
            },
        )
    }
}

@OptIn(UnstableApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun VideoEditorStudio(
    uris: List<Uri>,
    returnToViewerOnSave: Boolean,
    onPickDifferentVideos: () -> Unit,
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
    onSaved: (VideoSaveResult, Boolean) -> Unit,
    onExportFinished: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    var metadata by remember(uris) { mutableStateOf(VideoMetadataInfo(0L, 0, 0, 0)) }
    var spec by remember(uris) { mutableStateOf(VideoEditSpec()) }
    var activeTab by remember { mutableStateOf(VideoStudioTab.TRIM) }
    var showOriginalCompare by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var currentPositionMs by remember { mutableLongStateOf(0L) }
    var isProcessing by remember { mutableStateOf(false) }
    var processingLabel by remember { mutableStateOf("Exporting") }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var isRunningAiCutout by remember { mutableStateOf(false) }
    var cutoutPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cutoutStickerBorder by remember { mutableStateOf(true) }
    var cutoutStickerFormat by remember { mutableStateOf(StickerExportFormat.PNG) }
    var cutoutComposedSticker by remember { mutableStateOf<Bitmap?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    // Track whether video effects have been attached so we don't call setVideoEffects(emptyList()) unnecessarily on initial load
    var hasAttachedVideoEffects by remember(uris) { mutableStateOf(false) }

    // Resizable canvas fraction matching ImageStudioScreen (0.30f..0.80f)
    var previewAreaFraction by remember(uris) { mutableFloatStateOf(0.56f) }
    var workspaceHeightPx by remember { mutableFloatStateOf(1f) }

    // Live pinch-to-zoom & pan state matching ImageStudioScreen (1f..6f)
    var previewZoomScale by remember(uris) { mutableFloatStateOf(1f) }
    var previewPanX by remember(uris) { mutableFloatStateOf(0f) }
    var previewPanY by remember(uris) { mutableFloatStateOf(0f) }
    var liveVideoWidth by remember(uris) { mutableStateOf(0) }
    var liveVideoHeight by remember(uris) { mutableStateOf(0) }

    val hasEdits = spec.hasEdits(metadata.durationMs)

    var parsedCustomLut by remember(uris) { mutableStateOf<EmreFilmColorPipeline.ParsedLut?>(null) }
    var scopeSnapshot by remember(uris) { mutableStateOf<EmreFilmScopes.ScopeSnapshot?>(null) }
    var copiedFilmRecipe by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(spec.film.grade.customLutUri) {
        val lutUri = spec.film.grade.customLutUri
        parsedCustomLut = if (lutUri != null) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                EmreFilmColorPipeline.loadLutFromUri(context, lutUri, spec.film.grade.customLutName)
            }
        } else null
    }

    val lutPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { lutUri ->
        if (lutUri != null) {
            val name = resolveDisplayName(context, lutUri) ?: "Custom LUT"
            spec = spec.copy(
                film = spec.film.copy(
                    grade = spec.film.grade.copy(customLutUri = lutUri, customLutName = name)
                )
            )
            statusMessage = "Loaded LUT: $name"
        }
    }

    val subtitlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { subUri ->
        if (subUri != null) {
            scope.launch {
                val cues = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    EmreFilmCaptionsAndTime.loadSubtitlesFromUri(context, subUri)
                }
                if (cues.isNotEmpty()) {
                    spec = spec.copy(film = spec.film.copy(captions = cues))
                    statusMessage = "Imported ${cues.size} captions"
                } else {
                    statusMessage = "No valid SRT/VTT cues found"
                }
            }
        }
    }

    val subtitleExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { destUri ->
        if (destUri != null) {
            val cuesToExport = spec.film.captions
            scope.launch {
                val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val srtText = EmreFilmCaptionsAndTime.writeSrt(cuesToExport)
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            out.write(srtText.toByteArray(Charsets.UTF_8))
                        } ?: error("Could not open output file")
                    }
                }
                statusMessage = if (result.isSuccess) {
                    "Exported ${cuesToExport.size} captions (.srt)"
                } else {
                    "Subtitle export failed: ${result.exceptionOrNull()?.message ?: "unknown error"}"
                }
            }
        }
    }

    val cubeLutExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { destUri ->
        if (destUri != null) {
            val gradeSnapshot = spec.film.grade
            val lutSnapshot = parsedCustomLut
            val title = (resolveDisplayName(context, uris.first()) ?: "Emre Video").substringBeforeLast('.').ifBlank { "Emre Grade" }
            scope.launch {
                val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching {
                        val cubeText = EmreFilmColorPipeline
                            .bakeGradeToLut3D(gradeSnapshot, lutSnapshot, title = title, size = 33)
                            .toCubeString()
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            context.contentResolver.openOutputStream(destUri)?.use { out ->
                                out.write(cubeText.toByteArray(Charsets.UTF_8))
                            } ?: error("Could not open output file")
                        }
                    }
                }
                statusMessage = if (result.isSuccess) {
                    "Saved 3D LUT (.cube)"
                } else {
                    "LUT export failed: ${result.exceptionOrNull()?.message ?: "unknown error"}"
                }
            }
        }
    }

    var loudnessReading by remember(uris) { mutableStateOf<EmreFilmAudioDsp.LoudnessReading?>(null) }
    var isMeasuringLoudness by remember { mutableStateOf(false) }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { audioUri ->
        if (audioUri != null) {
            val name = resolveDisplayName(context, audioUri) ?: "Audio Track"
            spec = spec.copy(
                backgroundAudioUri = audioUri,
                backgroundAudioName = name,
            )
            statusMessage = "Live previewing music: $name"
        }
    }

    val exoPlayer = remember(uris) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ALL
            uris.forEach { uri -> addMediaItem(Media3MediaItem.fromUri(uri)) }
            prepare()
        }
    }

    // Synced secondary ExoPlayer for live background music preview
    val bgmPlayer = remember(spec.backgroundAudioUri) {
        spec.backgroundAudioUri?.let { bgUri ->
            ExoPlayer.Builder(context).build().apply {
                repeatMode = Player.REPEAT_MODE_ALL
                setMediaItem(Media3MediaItem.fromUri(bgUri))
                prepare()
            }
        }
    }

    DisposableEffect(bgmPlayer) {
        onDispose {
            bgmPlayer?.release()
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    liveVideoWidth = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt().coerceAtLeast(1)
                    liveVideoHeight = videoSize.height
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
            cutoutPreviewBitmap?.let { if (!it.isRecycled) it.recycle() }
            cutoutComposedSticker?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    // Keep background music player synced with video playback & Compare Original toggle
    LaunchedEffect(bgmPlayer, isPlaying, showOriginalCompare, spec.film.audioDsp.bgmVolume) {
        val bgm = bgmPlayer ?: return@LaunchedEffect
        bgm.volume = if (showOriginalCompare) 0f else spec.film.audioDsp.bgmVolume.coerceIn(0f, 1f)
        if (isPlaying && !showOriginalCompare) {
            if (!bgm.isPlaying) bgm.play()
        } else {
            if (bgm.isPlaying) bgm.pause()
        }
    }

    LaunchedEffect(uris) {
        val info = VideoEditorEngine.probeMetadata(context, uris.first())
        metadata = info
        if (info.durationMs > 0L) {
            spec = spec.copy(startMs = 0L, endMs = info.durationMs)
        }
    }

    // Live speed & mute preview
    LaunchedEffect(spec.speed, spec.muteAudio, showOriginalCompare) {
        exoPlayer.setPlaybackSpeed(if (showOriginalCompare) 1f else spec.speed.coerceIn(0.25f, 4f))
        exoPlayer.volume = if (!showOriginalCompare && spec.muteAudio) 0f else 1f
    }

    // Live OpenGL/Media3 color & filter preview (works both playing and paused)
    LaunchedEffect(
        exoPlayer,
        spec.filterPreset,
        spec.brightness,
        spec.contrast,
        spec.saturation,
        spec.hue,
        spec.film.grade,
        parsedCustomLut,
        showOriginalCompare,
    ) {
        val effects = if (showOriginalCompare) {
            emptyList()
        } else {
            VideoEditorEngine.buildPreviewColorEffects(spec, parsedCustomLut)
        }
        if (effects.isEmpty() && !hasAttachedVideoEffects) return@LaunchedEffect
        delay(90L)
        hasAttachedVideoEffects = true
        runCatching {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val wasPlaying = exoPlayer.playWhenReady
            exoPlayer.setVideoEffects(effects)
            exoPlayer.seekTo(pos)
            exoPlayer.playWhenReady = wasPlaying
        }
    }

    // Live trim & middle cut-out playback loop
    LaunchedEffect(exoPlayer, bgmPlayer, spec.startMs, spec.endMs, spec.cutStartMs, spec.cutEndMs, showOriginalCompare, uris.size) {
        while (true) {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            currentPositionMs = pos
            if (!showOriginalCompare && uris.size == 1 && spec.endMs > spec.startMs && exoPlayer.isPlaying) {
                val cs = spec.cutStartMs
                val ce = spec.cutEndMs
                if (pos < spec.startMs || pos >= spec.endMs) {
                    exoPlayer.seekTo(spec.startMs)
                    bgmPlayer?.seekTo(0L)
                } else if (cs != null && ce != null && ce > cs && pos >= cs && pos < ce) {
                    exoPlayer.seekTo(ce.coerceAtMost(spec.endMs))
                }
            }
            delay(100L)
        }
    }

    fun triggerExport() {
        if (isProcessing || isRunningAiCutout) return
        exoPlayer.pause()
        bgmPlayer?.pause()
        isProcessing = true
        processingLabel = "Exporting"
        exportProgress = 0f
        statusMessage = null
        val appCtx = context.applicationContext
        activeJob = VideoEditorBgScope.launch {
            runCatching {
                VideoEditorEngine.exportVideo(
                    context = appCtx,
                    uris = uris,
                    spec = spec,
                    primaryMetadata = metadata,
                    onProgress = { p -> exportProgress = p },
                    customLut = parsedCustomLut,
                )
            }.onSuccess { saved ->
                isProcessing = false
                val msg = "Saved ${saved.displayName} (${VideoEditorEngine.formatSize(saved.sizeBytes)})"
                statusMessage = msg
                onShowMessage(msg)
                onSaved(saved, returnToViewerOnSave)
                if (!returnToViewerOnSave) {
                    onExportFinished()
                }
            }.onFailure { err ->
                isProcessing = false
                statusMessage = err.message ?: "Export failed"
            }
        }
    }

    BackHandler(enabled = cutoutPreviewBitmap != null || isProcessing) {
        when {
            cutoutPreviewBitmap != null -> {
                cutoutPreviewBitmap?.recycle()
                cutoutPreviewBitmap = null
            }
            isProcessing -> {
                activeJob?.cancel()
                isProcessing = false
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        // =============================================================
        // WORKSPACE: Resizable Outlined Canvas + Drag Handle + Scrollable Controls
        // =============================================================
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = 72.dp, bottom = 88.dp)
                .onSizeChanged { workspaceHeightPx = it.height.toFloat().coerceAtLeast(1f) },
        ) {
            // Single Fixed Outlined Preview Canvas Container (exact ImageStudioScreen tokens)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.surfaceContainerLowest,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(previewAreaFraction)
                    .padding(horizontal = 16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val activeCropRatio = if (showOriginalCompare) null else spec.cropPreset.ratio
                    val applyCroppedStage = activeCropRatio != null && activeTab != VideoStudioTab.TRANSFORM
                    val effectiveRotation = if (showOriginalCompare) 0f else spec.rotationDegrees.toFloat()
                    val effectiveFlipX = if (!showOriginalCompare && spec.flipHorizontal) -1f else 1f
                    val effectiveFlipY = if (!showOriginalCompare && spec.flipVertical) -1f else 1f
                    val isQuarterTurn = (effectiveRotation.toInt() % 180) != 0

                    val sourceW = metadata.displayWidth.takeIf { it > 0 } ?: liveVideoWidth
                    val sourceH = metadata.displayHeight.takeIf { it > 0 } ?: liveVideoHeight
                    val videoAspect = remember(sourceW, sourceH) {
                        if (sourceW > 0 && sourceH > 0) {
                            (sourceW.toFloat() / sourceH.toFloat()).coerceIn(0.25f, 4f)
                        } else {
                            16f / 9f
                        }
                    }
                    val rotatedVideoAspect = if (isQuarterTurn) (1f / videoAspect) else videoAspect

                    // Zoomable & pannable TextureView stage (matching ImageStudioScreen BitmapPreviewCard)
                    // Using TextureView instead of SurfaceView ensures rotationZ, flip scaleX/Y, zoom, pan,
                    // and rounded/crop clipping all render 100% live on the GPU display list.
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(12.dp))
                            .pointerInput(uris) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val next = (previewZoomScale * zoom).coerceIn(1f, 6f)
                                    previewZoomScale = next
                                    if (next <= 1.01f) {
                                        previewZoomScale = 1f
                                        previewPanX = 0f
                                        previewPanY = 0f
                                    } else {
                                        val maxPanX = (size.width * (next - 1f) * 0.55f)
                                        val maxPanY = (size.height * (next - 1f) * 0.55f)
                                        previewPanX = (previewPanX + pan.x).coerceIn(-maxPanX, maxPanX)
                                        previewPanY = (previewPanY + pan.y).coerceIn(-maxPanY, maxPanY)
                                    }
                                }
                            }
                            .pointerInput(uris) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        if (previewZoomScale > 1.05f) {
                                            previewZoomScale = 1f
                                            previewPanX = 0f
                                            previewPanY = 0f
                                        } else {
                                            previewZoomScale = 2.5f
                                        }
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        val availW = maxWidth.value.coerceAtLeast(1f)
                        val availH = maxHeight.value.coerceAtLeast(1f)

                        val stageW: Float
                        val stageH: Float
                        val textureW: Float
                        val textureH: Float

                        if (applyCroppedStage && activeCropRatio != null) {
                            stageH = minOf(availH, availW / activeCropRatio).coerceAtLeast(1f)
                            stageW = stageH * activeCropRatio
                            val coverRotW: Float
                            val coverRotH: Float
                            if (rotatedVideoAspect >= activeCropRatio) {
                                coverRotH = stageH
                                coverRotW = stageH * rotatedVideoAspect
                            } else {
                                coverRotW = stageW
                                coverRotH = stageW / rotatedVideoAspect
                            }
                            textureW = if (isQuarterTurn) coverRotH else coverRotW
                            textureH = if (isQuarterTurn) coverRotW else coverRotH
                        } else {
                            val radians = Math.toRadians(effectiveRotation.toDouble())
                            val cosAngle = abs(cos(radians)).toFloat()
                            val sinAngle = abs(sin(radians)).toFloat()
                            val fittedH = minOf(
                                availH / (sinAngle * videoAspect + cosAngle).coerceAtLeast(0.001f),
                                availW / (cosAngle * videoAspect + sinAngle).coerceAtLeast(0.001f),
                            ).coerceAtLeast(1f)
                            val fittedW = fittedH * videoAspect
                            textureW = fittedW
                            textureH = fittedH
                            stageW = if (isQuarterTurn) fittedH else fittedW
                            stageH = if (isQuarterTurn) fittedW else fittedH
                        }

                        Box(
                            modifier = Modifier
                                .graphicsLayer {
                                    scaleX = previewZoomScale
                                    scaleY = previewZoomScale
                                    translationX = previewPanX
                                    translationY = previewPanY
                                }
                                .size(width = stageW.dp, height = stageH.dp)
                                .clip(RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            AndroidView(
                                factory = { ctx ->
                                    TextureView(ctx).apply {
                                        isOpaque = false
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                        )
                                        tag = exoPlayer
                                        exoPlayer.setVideoTextureView(this)
                                    }
                                },
                                update = { view ->
                                    if (view.tag !== exoPlayer) {
                                        view.tag = exoPlayer
                                        exoPlayer.setVideoTextureView(view)
                                    }
                                },
                                onRelease = { view ->
                                    exoPlayer.clearVideoTextureView(view)
                                },
                                modifier = Modifier
                                    .requiredSize(width = textureW.dp, height = textureH.dp)
                                    .graphicsLayer {
                                        rotationZ = effectiveRotation
                                        scaleX = effectiveFlipX
                                        scaleY = effectiveFlipY
                                    },
                            )

                            // Live Aspect Crop Guide Overlay while on the Crop tab
                            if (activeCropRatio != null && activeTab == VideoStudioTab.TRANSFORM) {
                                LiveAspectCropGuide(
                                    targetRatio = activeCropRatio,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }

                            // Live Text / Watermark Preview Pill (rendered inside cropped stage too!)
                            val previewText = if (showOriginalCompare) "" else spec.overlayText.trim()
                            if (previewText.isNotEmpty()) {
                                val badgeAlignment = when (spec.overlayPosition) {
                                    VideoOverlayPosition.TOP -> Alignment.TopCenter
                                    VideoOverlayPosition.CENTER -> Alignment.Center
                                    VideoOverlayPosition.BOTTOM -> Alignment.BottomCenter
                                }
                                val bottomPad = if (spec.overlayPosition == VideoOverlayPosition.BOTTOM) 56.dp else 16.dp
                                Box(
                                    modifier = Modifier
                                        .align(badgeAlignment)
                                        .padding(top = 16.dp, bottom = bottomPad, start = 16.dp, end = 16.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (spec.overlayDarkPill) Color(0xC3121212) else Color(0xDCF5F5F5)
                                        )
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = previewText,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                        color = if (spec.overlayDarkPill) Color.White else Color(0xFF141414),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            // Live Cinema Vignette & Anamorphic Letterbox Preview
                            if (!showOriginalCompare && (!spec.film.vfx.isIdentity)) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    if (spec.film.vfx.vignetteAmount >= 0.5f) {
                                        val alpha = (spec.film.vfx.vignetteAmount / 100f).coerceIn(0f, 1f) * 0.72f
                                        drawRect(
                                            brush = androidx.compose.ui.graphics.Brush.radialGradient(
                                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = alpha)),
                                                center = Offset(size.width * 0.5f, size.height * 0.5f),
                                                radius = maxOf(size.width, size.height) * 0.72f,
                                            ),
                                        )
                                    }
                                    spec.film.vfx.letterbox.ratio?.let { targetRatio ->
                                        val curRatio = size.width / size.height.coerceAtLeast(1f)
                                        if (targetRatio > curRatio + 0.02f) {
                                            val barH = ((size.height - (size.width / targetRatio)) * 0.5f).coerceAtLeast(0f)
                                            drawRect(Color.Black, Offset.Zero, Size(size.width, barH))
                                            drawRect(Color.Black, Offset(0f, size.height - barH), Size(size.width, barH))
                                        }
                                    }
                                }
                            }

                            // Live Timed Caption Preview
                            val liveCaption = if (showOriginalCompare || !spec.film.burnInCaptions) null
                            else EmreFilmCaptionsAndTime.activeCueAt(spec.film.captions, currentPositionMs)
                            if (liveCaption != null) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 54.dp, start = 14.dp, end = 14.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xC8121212))
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        text = liveCaption.text,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        // Resolution & Zoom indicator pill (matching ImageStudioScreen; tap when zoomed to reset)
                        if ((sourceW > 0 && sourceH > 0) || previewZoomScale > 1.05f) {
                            val dimW = if (isQuarterTurn) sourceH else sourceW
                            val dimH = if (isQuarterTurn) sourceW else sourceH
                            val badgeLabel = buildString {
                                if (dimW > 0 && dimH > 0) append("$dimW × $dimH")
                                if (previewZoomScale > 1.05f) {
                                    if (isNotEmpty()) append(" · ")
                                    append(String.format("%.1f×", previewZoomScale))
                                }
                            }
                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.62f),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(4.dp)
                                    .clickable(enabled = previewZoomScale > 1.05f) {
                                        previewZoomScale = 1f
                                        previewPanX = 0f
                                        previewPanY = 0f
                                    },
                            ) {
                                Text(
                                    text = badgeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }

                    // Floating Compare Original pill (exact ImageStudioScreen style)
                    if (hasEdits && !isProcessing && cutoutPreviewBitmap == null) {
                        StudioPillChip(
                            label = if (showOriginalCompare) "Original" else "Compare",
                            selected = showOriginalCompare,
                            icon = Icons.Outlined.Visibility,
                            onClick = { showOriginalCompare = !showOriginalCompare },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp),
                        )
                    }

                    // Transparent floating transport scrubber + live Trim/Cut timeline indicator (matching ViewerVideoPlayer)
                    if (cutoutPreviewBitmap == null) {
                        val totalMs = (exoPlayer.duration.takeIf { it > 0L } ?: metadata.durationMs).coerceAtLeast(1L)
                        val controlContentColor = colors.onSurface
                        val timeShadow = viewerTextShadow(controlContentColor)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.Transparent,
                            contentColor = controlContentColor,
                            tonalElevation = 0.dp,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                if (uris.size == 1 && !showOriginalCompare && (spec.startMs > 0L || (spec.endMs in 1L until totalMs) || (spec.cutStartMs != null && spec.cutEndMs != null))) {
                                    LiveTrimCutTimelineBar(
                                        durationMs = totalMs,
                                        startMs = spec.startMs,
                                        endMs = if (spec.endMs > 0L) spec.endMs else totalMs,
                                        cutStartMs = spec.cutStartMs,
                                        cutEndMs = spec.cutEndMs,
                                        currentMs = currentPositionMs,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                            .height(4.dp),
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    IconButton(
                                        onClick = {
                                            if (exoPlayer.isPlaying) {
                                                exoPlayer.pause()
                                            } else {
                                                if (!showOriginalCompare && uris.size == 1 && currentPositionMs >= spec.endMs && spec.endMs > spec.startMs) {
                                                    exoPlayer.seekTo(spec.startMs)
                                                }
                                                exoPlayer.play()
                                            }
                                        },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        ShadowedViewerIcon(
                                            icon = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                            contentDescription = if (isPlaying) "Pause" else "Play",
                                            tint = controlContentColor,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                    Text(
                                        text = VideoEditorEngine.formatDuration(currentPositionMs),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFeatureSettings = "tnum",
                                            fontWeight = FontWeight.SemiBold,
                                            shadow = timeShadow,
                                        ),
                                        color = controlContentColor,
                                    )
                                    Slider(
                                        value = (currentPositionMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
                                        onValueChange = { fraction ->
                                            val target = (fraction * totalMs).toLong()
                                            exoPlayer.seekTo(target)
                                            bgmPlayer?.seekTo(target)
                                            currentPositionMs = target
                                        },
                                        colors = SliderDefaults.colors(
                                            thumbColor = controlContentColor,
                                            activeTrackColor = controlContentColor,
                                            inactiveTrackColor = controlContentColor.copy(alpha = 0.38f),
                                        ),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = VideoEditorEngine.formatDuration(totalMs),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFeatureSettings = "tnum",
                                            fontWeight = FontWeight.SemiBold,
                                            shadow = timeShadow,
                                        ),
                                        color = controlContentColor.copy(alpha = 0.82f),
                                    )
                                }
                            }
                        }
                    }

                    // Live ONNX AI Cutout & Sticker Preview Overlay with transparent checkerboard backdrop
                    val cutoutBmp = cutoutPreviewBitmap
                    LaunchedEffect(cutoutBmp, cutoutStickerBorder, cutoutStickerFormat) {
                        if (cutoutBmp == null || cutoutBmp.isRecycled) {
                            cutoutComposedSticker?.let { if (!it.isRecycled) it.recycle() }
                            cutoutComposedSticker = null
                            return@LaunchedEffect
                        }
                        val next = withContext(Dispatchers.Default) {
                            runCatching {
                                CutoutStickerComposer.composeSticker(
                                    cutout = cutoutBmp,
                                    options = CutoutStickerOptions(
                                        trimToSubject = true,
                                        whiteOutline = cutoutStickerBorder,
                                        format = cutoutStickerFormat
                                    )
                                )
                            }.getOrNull()
                        }
                        if (next != null) {
                            cutoutComposedSticker?.let { if (!it.isRecycled) it.recycle() }
                            cutoutComposedSticker = next
                        }
                    }
                    if (cutoutBmp != null && !cutoutBmp.isRecycled) {
                        val displaySticker = cutoutComposedSticker?.takeIf { !it.isRecycled } ?: cutoutBmp
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceContainerLowest),
                            contentAlignment = Alignment.Center,
                        ) {
                            CheckerboardBackdrop(modifier = Modifier.fillMaxSize())
                            Image(
                                bitmap = displaySticker.asImageBitmap(),
                                contentDescription = "AI Cutout Sticker Preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(start = 12.dp, end = 12.dp, top = 46.dp, bottom = 54.dp),
                            )
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 8.dp, start = 10.dp, end = 10.dp)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                StudioPillChip(
                                    label = "Border",
                                    selected = cutoutStickerBorder,
                                    icon = if (cutoutStickerBorder) Icons.Outlined.Check else null,
                                    onClick = { cutoutStickerBorder = !cutoutStickerBorder },
                                )
                                StickerExportFormat.entries.forEach { fmt ->
                                    StudioPillChip(
                                        label = fmt.label,
                                        selected = cutoutStickerFormat == fmt,
                                        onClick = { cutoutStickerFormat = fmt },
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(10.dp)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                StudioPillChip(
                                    label = "Save Sticker",
                                    selected = true,
                                    icon = Icons.Outlined.Check,
                                    onClick = {
                                        scope.launch {
                                            runCatching {
                                                CutoutStickerComposer.saveStickerToGallery(
                                                    context = context,
                                                    sticker = displaySticker,
                                                    format = cutoutStickerFormat,
                                                    baseName = uris.firstOrNull()?.let { resolveDisplayName(context, it) } ?: "EmreSticker"
                                                )
                                            }.onSuccess { saved ->
                                                statusMessage = "Saved sticker: ${saved.displayName}"
                                                cutoutComposedSticker?.recycle()
                                                cutoutComposedSticker = null
                                                cutoutPreviewBitmap?.recycle()
                                                cutoutPreviewBitmap = null
                                            }.onFailure { err ->
                                                statusMessage = err.message ?: "Could not save sticker"
                                            }
                                        }
                                    },
                                )
                                StudioPillChip(
                                    label = "Share",
                                    selected = false,
                                    icon = Icons.Outlined.Share,
                                    onClick = {
                                        scope.launch {
                                            val shared = CutoutStickerComposer.shareSticker(
                                                context = context,
                                                sticker = displaySticker,
                                                format = cutoutStickerFormat,
                                                baseName = uris.firstOrNull()?.let { resolveDisplayName(context, it) } ?: "EmreSticker"
                                            )
                                            if (!shared) statusMessage = "Could not share sticker"
                                        }
                                    },
                                )
                                StudioPillChip(
                                    label = "Close",
                                    selected = false,
                                    icon = Icons.Outlined.Close,
                                    onClick = {
                                        cutoutComposedSticker?.recycle()
                                        cutoutComposedSticker = null
                                        cutoutPreviewBitmap?.recycle()
                                        cutoutPreviewBitmap = null
                                    },
                                )
                            }
                        }
                    }

                    // Export / Audio Extraction Progress Overlay
                    if (isProcessing) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black.copy(alpha = 0.72f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = colors.surfaceContainer,
                                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = "$processingLabel ${(exportProgress * 100).toInt()}%",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSurface,
                                    )
                                    LinearProgressIndicator(
                                        progress = { exportProgress },
                                        color = colors.onSurface,
                                        trackColor = colors.surfaceContainerHighest,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    StudioPillChip(
                                        label = "Cancel",
                                        selected = false,
                                        icon = Icons.Outlined.Close,
                                        onClick = {
                                            activeJob?.cancel()
                                            isProcessing = false
                                            statusMessage = "$processingLabel cancelled"
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            // Drag handle to resize preview canvas and controls (exact ImageStudioScreen UX)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .pointerInput(workspaceHeightPx) {
                        detectVerticalDragGestures { change, dragAmount ->
                            change.consume()
                            previewAreaFraction = (previewAreaFraction + dragAmount / workspaceHeightPx)
                                .coerceIn(0.30f, 0.80f)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier.size(width = 42.dp, height = 5.dp),
                    shape = RoundedCornerShape(50),
                    color = colors.onSurfaceVariant.copy(alpha = 0.55f),
                ) {}
            }

            // Scrollable Tool Controls Panel underneath the resizable canvas
            LazyColumn(
                flingBehavior = rememberGalleryFlingBehavior(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f - previewAreaFraction),
            ) {
                if (statusMessage != null) {
                    item(key = "status_banner") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.surfaceContainer,
                            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = statusMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { statusMessage = null },
                                    modifier = Modifier.size(24.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Dismiss",
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                when (activeTab) {
                    VideoStudioTab.TRIM -> {
                        item {
                            val totalMs = (exoPlayer.duration.takeIf { it > 0L } ?: metadata.durationMs).coerceAtLeast(1L)
                            EmreFilmTimecodeAndMarkersCard(
                                filmSpec = spec.film,
                                currentPositionMs = currentPositionMs,
                                durationMs = totalMs,
                                onFilmSpecChange = { spec = spec.copy(film = it) },
                                onSeekTo = { target ->
                                    exoPlayer.seekTo(target)
                                    bgmPlayer?.seekTo(target)
                                    currentPositionMs = target
                                },
                            )
                        }
                        if (uris.size > 1) {
                            item {
                                Text(
                                    text = "Merging ${uris.size} videos in order. All Crop, Text, Audio, Color, and Export settings apply across the sequence.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        } else {
                            item {
                                val durationMs = metadata.durationMs.coerceAtLeast(1000L)
                                val (safeStart, safeEnd) = VideoEditorEngine.sanitizeTrimRange(
                                    spec.startMs,
                                    spec.endMs,
                                    durationMs,
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = "Start ${VideoEditorEngine.formatDuration(safeStart)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.onSurface,
                                        )
                                        Text(
                                            text = "Clip ${VideoEditorEngine.formatDuration((safeEnd - safeStart).coerceAtLeast(0L))}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.onSurface,
                                        )
                                        Text(
                                            text = "End ${VideoEditorEngine.formatDuration(safeEnd)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.onSurface,
                                        )
                                    }
                                    RangeSlider(
                                        value = safeStart.toFloat()..safeEnd.toFloat(),
                                        onValueChange = { range ->
                                            val (cs, ce) = VideoEditorEngine.sanitizeTrimRange(
                                                range.start.toLong(),
                                                range.endInclusive.toLong(),
                                                durationMs,
                                            )
                                            // Live scrub video frame to whichever trim handle moved
                                            val seekTarget = if (cs != spec.startMs) cs else ce
                                            exoPlayer.seekTo(seekTarget)
                                            currentPositionMs = seekTarget
                                            spec = spec.copy(startMs = cs, endMs = ce)
                                        },
                                        valueRange = 0f..durationMs.toFloat(),
                                        colors = SliderDefaults.colors(
                                            thumbColor = colors.onSurface,
                                            activeTrackColor = colors.onSurface,
                                            inactiveTrackColor = colors.surfaceContainerHighest,
                                        ),
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        StudioPillChip(
                                            label = "Set Start Here",
                                            selected = false,
                                            onClick = {
                                                val (cs, ce) = VideoEditorEngine.sanitizeTrimRange(
                                                    currentPositionMs,
                                                    spec.endMs,
                                                    durationMs,
                                                )
                                                spec = spec.copy(startMs = cs, endMs = ce)
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                        StudioPillChip(
                                            label = "Set End Here",
                                            selected = false,
                                            onClick = {
                                                val (cs, ce) = VideoEditorEngine.sanitizeTrimRange(
                                                    spec.startMs,
                                                    currentPositionMs,
                                                    durationMs,
                                                )
                                                spec = spec.copy(startMs = cs, endMs = ce)
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                            item {
                                val durationMs = metadata.durationMs.coerceAtLeast(1000L)
                                val (safeStart, safeEnd) = VideoEditorEngine.sanitizeTrimRange(
                                    spec.startMs,
                                    spec.endMs,
                                    durationMs,
                                )
                                val hasCut = spec.cutStartMs != null && spec.cutEndMs != null
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = if (hasCut) {
                                                "Cut Out ${VideoEditorEngine.formatDuration(spec.cutStartMs ?: 0L)} – ${VideoEditorEngine.formatDuration(spec.cutEndMs ?: 0L)}"
                                            } else {
                                                "Cut Out Middle Segment"
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.onSurface,
                                        )
                                        StudioPillChip(
                                            label = if (hasCut) "Clear Cut" else "Add Cut",
                                            selected = hasCut,
                                            onClick = {
                                                if (hasCut) {
                                                    spec = spec.copy(cutStartMs = null, cutEndMs = null)
                                                } else if (safeEnd - safeStart >= 1500L) {
                                                    val span = safeEnd - safeStart
                                                    val cs = safeStart + (span / 3L)
                                                    val ce = safeStart + ((span * 2L) / 3L)
                                                    exoPlayer.seekTo(cs)
                                                    currentPositionMs = cs
                                                    spec = spec.copy(cutStartMs = cs, cutEndMs = ce)
                                                }
                                            },
                                        )
                                    }
                                    if (hasCut && safeEnd > safeStart + 500L) {
                                        val cs = (spec.cutStartMs ?: safeStart).coerceIn(safeStart, safeEnd - 200L)
                                        val ce = (spec.cutEndMs ?: safeEnd).coerceIn(cs + 200L, safeEnd)
                                        RangeSlider(
                                            value = cs.toFloat()..ce.toFloat(),
                                            onValueChange = { range ->
                                                val s = range.start.toLong().coerceIn(safeStart, safeEnd - 200L)
                                                val e = range.endInclusive.toLong().coerceIn(s + 200L, safeEnd)
                                                val seekTarget = if (s != spec.cutStartMs) s else e
                                                exoPlayer.seekTo(seekTarget)
                                                currentPositionMs = seekTarget
                                                spec = spec.copy(cutStartMs = s, cutEndMs = e)
                                            },
                                            valueRange = safeStart.toFloat()..safeEnd.toFloat(),
                                            colors = SliderDefaults.colors(
                                                thumbColor = colors.onSurface,
                                                activeTrackColor = colors.onSurface,
                                                inactiveTrackColor = colors.surfaceContainerHighest,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    VideoStudioTab.TRANSFORM -> {
                        item {
                            Text(
                                text = "Orientation",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                StudioPillChip(
                                    label = "${spec.rotationDegrees}°",
                                    selected = spec.rotationDegrees % 360 != 0,
                                    icon = Icons.Outlined.ScreenRotation,
                                    onClick = { spec = spec.copy(rotationDegrees = (spec.rotationDegrees + 90) % 360) },
                                    modifier = Modifier.weight(1f),
                                )
                                StudioPillChip(
                                    label = "Flip H",
                                    selected = spec.flipHorizontal,
                                    icon = Icons.Filled.CompareArrows,
                                    onClick = { spec = spec.copy(flipHorizontal = !spec.flipHorizontal) },
                                    modifier = Modifier.weight(1f),
                                )
                                StudioPillChip(
                                    label = "Flip V",
                                    selected = spec.flipVertical,
                                    icon = Icons.Filled.SwapVert,
                                    onClick = { spec = spec.copy(flipVertical = !spec.flipVertical) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        item {
                            Text(
                                text = "Aspect Crop",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(8.dp))
                            StudioAdaptivePillRow(
                                items = VideoCropPreset.entries,
                                label = { it.label },
                                selected = { spec.cropPreset == it },
                                onClick = { spec = spec.copy(cropPreset = it) },
                            )
                        }
                    }

                    VideoStudioTab.TEXT -> {
                        item {
                            EmreTextField(
                                value = spec.overlayText,
                                onValueChange = { if (it.length <= 80) spec = spec.copy(overlayText = it) },
                                label = { Text("Caption or Watermark") },
                                singleLine = true,
                                trailingIcon = {
                                    if (spec.overlayText.isNotEmpty()) {
                                        IconButton(onClick = { spec = spec.copy(overlayText = "") }) {
                                            Icon(Icons.Outlined.Close, contentDescription = "Clear text")
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        item {
                            Text(
                                text = "Position",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(8.dp))
                            StudioAdaptivePillRow(
                                items = VideoOverlayPosition.entries,
                                label = { it.label },
                                selected = { spec.overlayPosition == it },
                                onClick = { spec = spec.copy(overlayPosition = it) },
                            )
                        }
                        item {
                            Text(
                                text = "Badge Style",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                StudioPillChip(
                                    label = "Dark Pill",
                                    selected = spec.overlayDarkPill,
                                    onClick = { spec = spec.copy(overlayDarkPill = true) },
                                    modifier = Modifier.weight(1f),
                                )
                                StudioPillChip(
                                    label = "Light Pill",
                                    selected = !spec.overlayDarkPill,
                                    onClick = { spec = spec.copy(overlayDarkPill = false) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        item {
                            EmreFilmCaptionsControls(
                                filmSpec = spec.film,
                                currentPositionMs = currentPositionMs,
                                onFilmSpecChange = { spec = spec.copy(film = it) },
                                onImportSubtitleFile = { subtitlePicker.launch(arrayOf("text/*", "application/x-subrip", "*/*")) },
                                onSeekTo = { target ->
                                    exoPlayer.seekTo(target)
                                    currentPositionMs = target
                                },
                                onExportSubtitleFile = {
                                    val base = (resolveDisplayName(context, uris.first()) ?: "Emre Video").substringBeforeLast('.').ifBlank { "captions" }
                                    subtitleExporter.launch("$base.srt")
                                },
                            )
                        }
                    }

                    VideoStudioTab.AUDIO -> {
                        item {
                            Text(
                                text = "Speed (${spec.speed}x)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(8.dp))
                            StudioAdaptivePillRow(
                                items = SPEED_OPTIONS,
                                label = { "${it}x" },
                                selected = { kotlin.math.abs(spec.speed - it) < 0.01f },
                                onClick = { spec = spec.copy(speed = it) },
                            )
                        }
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = colors.surfaceContainer,
                                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "Mute Original Audio",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.onSurface,
                                    )
                                    Switch(
                                        checked = spec.muteAudio,
                                        onCheckedChange = { spec = spec.copy(muteAudio = it) },
                                    )
                                }
                            }
                        }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StudioPillChip(
                                    label = spec.backgroundAudioName ?: "Add Background Music",
                                    selected = spec.backgroundAudioUri != null,
                                    icon = Icons.Filled.Audiotrack,
                                    onClick = { audioPicker.launch(arrayOf("audio/*")) },
                                    modifier = Modifier.weight(1f),
                                )
                                if (spec.backgroundAudioUri != null) {
                                    StudioPillChip(
                                        label = "Remove",
                                        selected = false,
                                        icon = Icons.Outlined.Close,
                                        onClick = {
                                            spec = spec.copy(backgroundAudioUri = null, backgroundAudioName = null)
                                            statusMessage = "Background music removed"
                                        },
                                    )
                                }
                            }
                        }
                        item {
                            StudioPillChip(
                                label = "Extract Audio Track (.m4a)",
                                selected = false,
                                icon = Icons.Filled.Audiotrack,
                                onClick = {
                                    if (!isProcessing && !isRunningAiCutout) {
                                        exoPlayer.pause()
                                        bgmPlayer?.pause()
                                        isProcessing = true
                                        processingLabel = "Extracting Audio"
                                        exportProgress = 0f
                                        statusMessage = null
                                        val appCtx = context.applicationContext
                                        activeJob = VideoEditorBgScope.launch {
                                            runCatching {
                                                VideoEditorEngine.extractAudio(
                                                    context = appCtx,
                                                    uri = uris.first(),
                                                    spec = spec,
                                                    metadata = metadata,
                                                    onProgress = { p -> exportProgress = p },
                                                )
                                            }.onSuccess { saved ->
                                                isProcessing = false
                                                statusMessage = "Extracted ${saved.displayName} (${VideoEditorEngine.formatSize(saved.sizeBytes)}) to Music/Emre"
                                            }.onFailure { err ->
                                                isProcessing = false
                                                statusMessage = err.message ?: "Audio extraction failed"
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        item {
                            EmreFilmAudioDspControls(
                                audioDsp = spec.film.audioDsp,
                                hasBgm = spec.backgroundAudioUri != null,
                                onChange = { dsp -> spec = spec.copy(film = spec.film.copy(audioDsp = dsp)) },
                                loudnessReading = loudnessReading,
                                isMeasuringLoudness = isMeasuringLoudness,
                                onMeasureLoudness = {
                                    if (!isMeasuringLoudness) {
                                        isMeasuringLoudness = true
                                        scope.launch {
                                            val reading = EmreFilmAudioDsp.measureMediaLoudness(
                                                context = context,
                                                uri = uris.first(),
                                                trimStartMs = spec.startMs,
                                                trimEndMs = spec.endMs,
                                            )
                                            loudnessReading = reading
                                            isMeasuringLoudness = false
                                            statusMessage = if (reading != null) {
                                                "Loudness: ${EmreFilmAudioDsp.formatLufsReadout(reading.integratedLufs)}"
                                            } else {
                                                "No audio track to measure"
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }

                    VideoStudioTab.COLOR -> {
                        item {
                            EmreFilmGradeControls(
                                filmSpec = spec.film,
                                scopeSnapshot = scopeSnapshot,
                                copiedRecipeJson = copiedFilmRecipe,
                                onFilmSpecChange = { spec = spec.copy(film = it) },
                                onPickLutFile = { lutPicker.launch(arrayOf("*/*")) },
                                onCopyRecipe = {
                                    copiedFilmRecipe = spec.film.toJsonString()
                                    statusMessage = "Copied cinema recipe"
                                },
                                onPasteRecipe = {
                                    copiedFilmRecipe?.let { json ->
                                        EmreFilmEditSpec.fromJsonString(json)?.let { parsed ->
                                            spec = spec.copy(film = parsed.copy(captions = spec.film.captions, markers = spec.film.markers))
                                            statusMessage = "Pasted cinema recipe"
                                        }
                                    }
                                },
                                onRefreshScopes = {
                                    scope.launch {
                                        scopeSnapshot = VideoEditorEngine.sampleVideoScopes(
                                            context = context,
                                            uri = uris.first(),
                                            positionMs = currentPositionMs,
                                            spec = spec,
                                            customLut = parsedCustomLut,
                                        )
                                    }
                                },
                                onExportCubeLut = {
                                    val base = (resolveDisplayName(context, uris.first()) ?: "Emre Video").substringBeforeLast('.').ifBlank { "emre_grade" }
                                    cubeLutExporter.launch("${base}_grade.cube")
                                },
                            )
                        }
                        item {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = colors.surfaceContainerLow,
                                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = "Filters",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSurface,
                                    )
                                    StudioAdaptivePillRow(
                                        items = VideoFilterPreset.entries,
                                        label = { it.label },
                                        selected = { spec.filterPreset == it },
                                        onClick = { spec = spec.copy(filterPreset = it) },
                                    )
                                }
                            }
                        }
                        item {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = colors.surfaceContainerLow,
                                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = "Adjust",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSurface,
                                    )
                                    StudioSliderRow(
                                        label = "Brightness",
                                        value = spec.brightness,
                                        valueRange = -0.6f..0.6f,
                                        valueText = "%+.0f%%".format(spec.brightness * 100f),
                                        onValueChange = { spec = spec.copy(brightness = it) },
                                    )
                                    StudioSliderRow(
                                        label = "Contrast",
                                        value = spec.contrast,
                                        valueRange = -0.6f..0.6f,
                                        valueText = "%+.0f%%".format(spec.contrast * 100f),
                                        onValueChange = { spec = spec.copy(contrast = it) },
                                    )
                                    StudioSliderRow(
                                        label = "Saturation",
                                        value = spec.saturation,
                                        valueRange = -1f..1f,
                                        valueText = "%+.0f%%".format(spec.saturation * 100f),
                                        onValueChange = { spec = spec.copy(saturation = it) },
                                    )
                                    StudioSliderRow(
                                        label = "Hue",
                                        value = spec.hue,
                                        valueRange = -180f..180f,
                                        valueText = "%+.0f°".format(spec.hue),
                                        onValueChange = { spec = spec.copy(hue = it) },
                                    )
                                }
                            }
                        }
                    }

                    VideoStudioTab.EXPORT -> {
                        item {
                            Text(
                                text = "Frame & On-Device AI (ONNX)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                StudioPillChip(
                                    label = "Save Frame",
                                    selected = false,
                                    icon = Icons.Filled.CameraAlt,
                                    onClick = {
                                        if (!isProcessing && !isRunningAiCutout) {
                                            scope.launch {
                                                runCatching {
                                                    VideoEditorEngine.captureFrame(
                                                        context = context,
                                                        uri = uris.first(),
                                                        positionMs = currentPositionMs,
                                                    )
                                                }.onSuccess { saved ->
                                                    statusMessage = "Saved frame: ${saved.displayName}"
                                                }.onFailure { err ->
                                                    statusMessage = err.message ?: "Could not capture frame"
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                StudioPillChip(
                                    label = if (isRunningAiCutout) "Cutting…" else "AI Cutout",
                                    selected = isRunningAiCutout || cutoutPreviewBitmap != null,
                                    icon = Icons.Outlined.AutoAwesome,
                                    onClick = {
                                        if (!isProcessing && !isRunningAiCutout) {
                                            exoPlayer.pause()
                                            bgmPlayer?.pause()
                                            isRunningAiCutout = true
                                            statusMessage = "Running on-device ONNX cutout…"
                                            scope.launch {
                                                runCatching {
                                                    VideoEditorEngine.generateAiCutoutBitmap(
                                                        context = context,
                                                        uri = uris.first(),
                                                        positionMs = currentPositionMs,
                                                        onStatus = { msg -> statusMessage = msg },
                                                    )
                                                }.onSuccess { bmp ->
                                                    val old = cutoutPreviewBitmap
                                                    cutoutPreviewBitmap = bmp
                                                    if (old != null && old !== bmp && !old.isRecycled) old.recycle()
                                                    isRunningAiCutout = false
                                                    statusMessage = "Previewing AI Cutout — tap Save PNG on canvas"
                                                }.onFailure { err ->
                                                    isRunningAiCutout = false
                                                    statusMessage = err.message ?: "AI cutout failed"
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        item {
                            Text(
                                text = "Resolution",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(8.dp))
                            StudioAdaptivePillRow(
                                items = VideoExportResolution.entries,
                                label = { it.label },
                                selected = { spec.resolution == it },
                                onClick = { spec = spec.copy(resolution = it) },
                            )
                        }
                        item {
                            Text(
                                text = "Video Codec",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(8.dp))
                            StudioAdaptivePillRow(
                                items = VideoExportCodec.entries,
                                label = { it.label },
                                selected = { spec.codec == it },
                                onClick = { spec = spec.copy(codec = it) },
                            )
                        }
                    }
                }
            }
        }

        // =============================================================
        // FLOATING PILL TOP BAR (exact ImageStudioScreen design)
        // =============================================================
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = colors.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.35f)),
                onClick = {
                    if (isProcessing) {
                        activeJob?.cancel()
                        isProcessing = false
                    } else {
                        onBack()
                    }
                },
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = colors.onSurface,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            val hasVideoMeta = metadata.displayWidth > 0 && metadata.displayHeight > 0
            Surface(
                shape = CircleShape,
                color = colors.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(horizontal = 10.dp),
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = 16.dp,
                        vertical = if (hasVideoMeta) 6.dp else 10.dp,
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = if (uris.size > 1) "Merge ${uris.size} Clips" else "Video Editor",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                    )
                    if (hasVideoMeta) {
                        Text(
                            text = "${metadata.displayWidth}×${metadata.displayHeight} · ${VideoEditorEngine.formatDuration(metadata.durationMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                        )
                    }
                }
            }

            Surface(
                shape = CircleShape,
                color = colors.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.height(44.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(
                        enabled = !isProcessing && !isRunningAiCutout,
                        onClick = onPickDifferentVideos,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VideoLibrary,
                            contentDescription = "Change videos",
                            tint = colors.onSurface,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    if (hasEdits) {
                        IconButton(
                            enabled = !isProcessing && !isRunningAiCutout,
                            onClick = {
                                spec = VideoEditSpec(startMs = 0L, endMs = metadata.durationMs)
                                showOriginalCompare = false
                                statusMessage = "Edits reset"
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Reset edits",
                                tint = colors.onSurface,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                    if (isProcessing) {
                        Surface(
                            shape = CircleShape,
                            color = colors.inverseSurface,
                            contentColor = colors.inverseOnSurface,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CircularProgressIndicator(
                                    color = colors.inverseOnSurface,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "${(exportProgress * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    } else {
                        StudioPillChip(
                            label = "Export",
                            selected = true,
                            icon = Icons.Outlined.Check,
                            onClick = ::triggerExport,
                        )
                    }
                }
            }
        }

        // =============================================================
        // FLOATING BOTTOM NAVIGATION DOCK (exact ImageStudioScreen design)
        // =============================================================
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = colors.surfaceContainer,
                tonalElevation = 6.dp,
                shadowElevation = 10.dp,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
            ) {
                CenteredScrollablePillRow(
                    modifier = Modifier.fillMaxSize(),
                    rowModifier = Modifier.fillMaxHeight(),
                    spacing = 6.dp,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    outlinedRow = false,
                ) {
                    VideoStudioTab.entries.forEach { tab ->
                        VideoBottomNavItem(
                            label = tab.label,
                            icon = tab.icon,
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoBottomNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val pillColor = if (selected) colors.secondaryContainer else Color.Transparent
    val iconTint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    val labelColor = if (selected) colors.onSurface else colors.onSurfaceVariant

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(
                shape = CircleShape,
                color = pillColor,
                modifier = Modifier
                    .height(30.dp)
                    .width(if (selected) 52.dp else 36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = labelColor,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

/**
 * Draws a live timeline bar indicating trimmed kept range, middle cut-out gap, and playhead.
 */
@Composable
private fun LiveTrimCutTimelineBar(
    durationMs: Long,
    startMs: Long,
    endMs: Long,
    cutStartMs: Long?,
    cutEndMs: Long?,
    currentMs: Long,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val total = durationMs.coerceAtLeast(1L).toFloat()
        // Base dimmed track
        drawRect(Color.White.copy(alpha = 0.22f))
        // Kept trimmed window
        val sFrac = (startMs / total).coerceIn(0f, 1f)
        val eFrac = (endMs / total).coerceIn(sFrac, 1f)
        drawRect(
            color = Color.White.copy(alpha = 0.85f),
            topLeft = Offset(sFrac * size.width, 0f),
            size = Size((eFrac - sFrac) * size.width, size.height),
        )
        // Cut-out middle gap
        if (cutStartMs != null && cutEndMs != null && cutEndMs > cutStartMs) {
            val csFrac = (cutStartMs / total).coerceIn(sFrac, eFrac)
            val ceFrac = (cutEndMs / total).coerceIn(csFrac, eFrac)
            drawRect(
                color = Color(0xFFD32F2F),
                topLeft = Offset(csFrac * size.width, 0f),
                size = Size((ceFrac - csFrac) * size.width, size.height),
            )
        }
        // Current playhead marker
        val curX = (currentMs / total).coerceIn(0f, 1f) * size.width
        drawLine(
            color = Color.White,
            start = Offset(curX, -2f),
            end = Offset(curX, size.height + 2f),
            strokeWidth = 2.dp.toPx(),
        )
    }
}

/**
 * Draws a neutral monochrome transparency checkerboard behind the live AI cutout preview.
 */
@Composable
private fun CheckerboardBackdrop(modifier: Modifier = Modifier) {
    val light = Color(0xFFDCDCDC)
    val dark = Color(0xFFB8B8B8)
    Canvas(modifier = modifier) {
        val tile = 14.dp.toPx()
        val cols = (size.width / tile).toInt() + 1
        val rows = (size.height / tile).toInt() + 1
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                drawRect(
                    color = if ((r + c) % 2 == 0) light else dark,
                    topLeft = Offset(c * tile, r * tile),
                    size = Size(tile, tile),
                )
            }
        }
    }
}

/**
 * Draws a live rule-of-thirds aspect crop guide directly over the video canvas,
 * matching ImageToolbox's InteractiveCropPreview scrim and border style.
 */
@Composable
private fun LiveAspectCropGuide(
    targetRatio: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        if (size.width <= 1f || size.height <= 1f || targetRatio <= 0f) return@Canvas
        val canvasRatio = size.width / size.height
        val cropW: Float
        val cropH: Float
        if (canvasRatio > targetRatio) {
            cropH = size.height
            cropW = (cropH * targetRatio).coerceAtMost(size.width)
        } else {
            cropW = size.width
            cropH = (cropW / targetRatio).coerceAtMost(size.height)
        }
        val l = (size.width - cropW) / 2f
        val t = (size.height - cropH) / 2f
        val r = l + cropW
        val b = t + cropH
        val scrim = Color.Black.copy(alpha = 0.56f)

        drawRect(scrim, Offset(0f, 0f), Size(size.width, t))
        drawRect(scrim, Offset(0f, b), Size(size.width, size.height - b))
        drawRect(scrim, Offset(0f, t), Size(l, b - t))
        drawRect(scrim, Offset(r, t), Size(size.width - r, b - t))

        drawRect(
            color = Color.White,
            topLeft = Offset(l, t),
            size = Size(cropW, cropH),
            style = Stroke(width = 2.dp.toPx()),
        )
        val thirdW = cropW / 3f
        val thirdH = cropH / 3f
        val gridColor = Color.White.copy(alpha = 0.4f)
        for (i in 1..2) {
            drawLine(gridColor, Offset(l + thirdW * i, t), Offset(l + thirdW * i, b), strokeWidth = 1.dp.toPx())
            drawLine(gridColor, Offset(l, t + thirdH * i), Offset(r, t + thirdH * i), strokeWidth = 1.dp.toPx())
        }
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment
}

private val VideoEditorBgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

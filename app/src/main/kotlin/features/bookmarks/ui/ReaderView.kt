package com.amresalehin.emre.bookmarks

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Distraction-free monochrome Reader View coordinator matching Emre's design language.
 * TTS lives in [ReaderTtsController.kt], top chrome & header live in [ReaderHeaderAndArticle.kt],
 * sheet/dialog wiring lives in [ReaderOverlaySheetsHost.kt], Markdown parsing & media helpers
 * live in [ReaderMarkdown.kt], article body & action strip live in [ReaderArticleBody.kt],
 * and individual sheets/dialogs live in [ReaderDialogsAndSheets.kt] & [ReaderMoreSheet.kt].
 */
@Composable
internal fun WebClipReaderOverlay(
    clip: WebClipRecord,
    isTrashed: Boolean = false,
    onDismiss: () -> Unit,
    onOpenBrowser: ((String) -> Unit)?,
    onTagClick: ((String) -> Unit)? = null,
    onUpdated: () -> Unit,
    onMoveToTrash: (WebClipRecord) -> Unit = {},
    onRestoreFromTrash: (WebClipRecord) -> Unit = {},
    onDeleteForever: (WebClipRecord) -> Unit = {},
    externalScrollState: ScrollState? = null,
    onOpenMedia: ((String, List<String>) -> Unit)? = null,
    isEmbeddedInSheet: Boolean = false,
    onCollapseToStack: (() -> Unit)? = null,
    onHeaderVerticalDrag: ((Float) -> Unit)? = null,
    onHeaderVerticalDragEnd: ((Float) -> Unit)? = null,
    onOpenVisualStack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = externalScrollState ?: rememberScrollState()

    val clipsVersion by WebClipperEngine.clipsVersion.collectAsState()
    var bodyMarkdown by remember(clip.file.absolutePath) { mutableStateOf("") }
    var liveThumbnailUrl by remember(clip.file.absolutePath, clip.thumbnailUrl) { mutableStateOf(clip.thumbnailUrl) }
    val isGitHubRepo = remember(clip.url) { WebClipperEngine.extractGitHubRepoSlug(clip.url) != null }

    val dialogs = rememberReaderOverlayDialogsState(clip.file.absolutePath)
    val ttsState = rememberReaderTtsState(context, clip.file.absolutePath)

    val clipperSettings by WebClipperEngine.settingsFlow.collectAsState()
    val readerPrefs by WebClipperEngine.readerPrefsFlow.collectAsState()
    LaunchedEffect(Unit) {
        WebClipperEngine.getSettings(context)
        WebClipperEngine.getReaderTypographyPrefs(context)
    }

    var restoredScroll by remember(clip.file.absolutePath) { mutableStateOf(false) }
    LaunchedEffect(clip.file.absolutePath, clip.sizeBytes, clipsVersion) {
        bodyMarkdown = withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) }
    }

    LaunchedEffect(scrollState.maxValue, bodyMarkdown) {
        if (!restoredScroll && scrollState.maxValue > 0 && clip.readingProgress > 0.02f && clip.readingProgress < 0.98f) {
            restoredScroll = true
            scrollState.scrollTo((scrollState.maxValue * clip.readingProgress).roundToInt())
        }
    }

    val liveProgress by remember {
        derivedStateOf {
            if (scrollState.maxValue <= 0) clip.readingProgress
            else (scrollState.value.toFloat() / scrollState.maxValue.toFloat()).coerceIn(0f, 1f)
        }
    }

    // Persist reading progress and clean up TTS on exit
    DisposableEffect(clip.file.absolutePath) {
        onDispose {
            ttsState.dispose()
            val finalProgress = if (scrollState.maxValue > 0) {
                (scrollState.value.toFloat() / scrollState.maxValue.toFloat()).coerceIn(0f, 1f)
            } else {
                clip.readingProgress
            }
            if (abs(finalProgress - clip.readingProgress) >= 0.02f) {
                val appCtx = context.applicationContext
                val targetFile = clip.file
                // Use an uncancelled IO scope because rememberCoroutineScope() is already cancelled in onDispose.
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    WebClipperEngine.updateReadingProgress(appCtx, targetFile, finalProgress)
                }
            }
        }
    }

    fun openExternalUrl(url: String) {
        if (onOpenBrowser != null) {
            onOpenBrowser(url)
            onDismiss()
        } else {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Throwable) {
                // Ignore if no browser handler is installed
            }
        }
    }

    val defaultScheme = MaterialTheme.colorScheme
    val palette = remember(readerPrefs.theme, defaultScheme) {
        resolveReaderPalette(readerPrefs.theme, defaultScheme)
    }

    val bodyFontFamily = when (readerPrefs.font) {
        ReaderFontOption.SANS -> FontFamily.SansSerif
        ReaderFontOption.SERIF -> FontFamily.Serif
        ReaderFontOption.MONO -> FontFamily.Monospace
    }
    val bodyFontSize = readerPrefs.fontSizeSp.sp
    val bodyLineHeight = (readerPrefs.fontSizeSp * readerPrefs.lineHeightMultiplier).sp
    val blocks = remember(bodyMarkdown) { parseMarkdownBlocks(bodyMarkdown) }

    val readerVisualMedia = remember(clip.file.absolutePath, liveThumbnailUrl, bodyMarkdown) {
        extractBookmarkVisualMedia(clip, bodyMarkdown, liveThumbnailUrl)
    }
    val readerViewerUris = remember(readerVisualMedia) {
        readerVisualMedia.map { it.viewerUri }
    }
    fun openImageInViewer(source: String, fallbackLink: String?) {
        if (onOpenMedia != null) {
            val normalized = normalizeBookmarkMediaUri(source)
            val list = if (readerViewerUris.contains(normalized)) {
                readerViewerUris
            } else {
                listOf(normalized) + readerViewerUris
            }
            onOpenMedia(normalized, list)
        } else if (!fallbackLink.isNullOrBlank()) {
            openExternalUrl(fallbackLink)
        }
    }

    val headerDragModifier = if (isEmbeddedInSheet && onHeaderVerticalDrag != null && onHeaderVerticalDragEnd != null) {
        Modifier.pointerInput(clip.file.absolutePath, isEmbeddedInSheet) {
            var lastDelta = 0f
            detectVerticalDragGestures(
                onVerticalDrag = { change, dragAmount ->
                    change.consume()
                    lastDelta = dragAmount
                    onHeaderVerticalDrag(dragAmount)
                },
                onDragEnd = {
                    onHeaderVerticalDragEnd(lastDelta)
                    lastDelta = 0f
                },
                onDragCancel = {
                    onHeaderVerticalDragEnd(0f)
                    lastDelta = 0f
                }
            )
        }
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ReaderTopBar(
                clip = clip,
                palette = palette,
                liveProgress = liveProgress,
                isEmbeddedInSheet = isEmbeddedInSheet,
                headerDragModifier = headerDragModifier,
                isSpeaking = ttsState.isSpeaking,
                speechRate = ttsState.speechRate,
                onCollapseToStack = onCollapseToStack,
                onDismiss = onDismiss,
                onCycleSpeechRate = ttsState::cycleSpeechRate,
                onToggleTts = { ttsState.toggleSpeak(clip.title, bodyMarkdown) },
                onOpenTypography = { dialogs.showTypographySheet = true },
                onOpenMore = { dialogs.showMoreSheet = true }
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 22.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ReaderArticleHeader(
                    context = context,
                    clip = clip,
                    liveThumbnailUrl = liveThumbnailUrl,
                    blocks = blocks,
                    readerVisualMediaCount = readerVisualMedia.size,
                    palette = palette,
                    bodyFontFamily = bodyFontFamily,
                    onOpenImage = ::openImageInViewer,
                    onTagClick = onTagClick,
                    onDismiss = onDismiss
                )

                ReaderMarkdownBody(
                    blocks = blocks,
                    clipUrl = clip.url,
                    palette = palette,
                    fontSizeSp = readerPrefs.fontSizeSp,
                    bodyFontFamily = bodyFontFamily,
                    bodyFontSize = bodyFontSize,
                    bodyLineHeight = bodyLineHeight,
                    hasMediaViewer = onOpenMedia != null,
                    onOpenUrl = ::openExternalUrl,
                    onOpenImage = ::openImageInViewer
                )

                Spacer(Modifier.height(92.dp))
            }
        }

        if (!isEmbeddedInSheet) {
            val clipUrl = clip.url
            ReaderBottomActionBar(
                clip = clip,
                palette = palette,
                onToggleRead = {
                    val wasRead = clip.isRead
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            WebClipperEngine.toggleRead(context, clip.file)
                        }
                        Toast.makeText(
                            context,
                            if (wasRead) "Marked unread" else "Marked read",
                            Toast.LENGTH_SHORT
                        ).show()
                        onUpdated()
                    }
                },
                onTogglePin = {
                    scope.launch {
                        withContext(Dispatchers.IO) { WebClipperEngine.togglePin(context, clip.file) }
                        onUpdated()
                    }
                },
                onHighlight = {
                    dialogs.highlightPrefill = ""
                    dialogs.showHighlightDialog = true
                },
                onEditTags = { dialogs.showEditTagsDialog = true },
                onPrimaryExternal = {
                    if (!clipUrl.isNullOrBlank()) {
                        openExternalUrl(clipUrl)
                    } else {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, clip.title)
                            putExtra(Intent.EXTRA_TEXT, "${clip.title}\n\n${bodyMarkdown.take(2000)}")
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(shareIntent, "Share note"))
                        }
                    }
                },
                primaryExternalLabel = if (!clipUrl.isNullOrBlank()) "Open" else "Share",
                primaryExternalIcon = if (!clipUrl.isNullOrBlank()) Icons.AutoMirrored.Filled.OpenInNew else Icons.Outlined.Share,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }
    }

    ReaderOverlaySheetsHost(
        context = context,
        scope = scope,
        clip = clip,
        isTrashed = isTrashed,
        bodyMarkdown = bodyMarkdown,
        clipperSettings = clipperSettings,
        readerPrefs = readerPrefs,
        hasVisualMedia = readerVisualMedia.isNotEmpty(),
        isGitHubRepo = isGitHubRepo,
        dialogs = dialogs,
        onBodyMarkdownChanged = { bodyMarkdown = it },
        onThumbnailUrlChanged = { liveThumbnailUrl = it },
        onOpenExternalUrl = ::openExternalUrl,
        onOpenVisualStack = onOpenVisualStack,
        onDismissReader = onDismiss,
        onUpdated = onUpdated,
        onMoveToTrash = onMoveToTrash,
        onRestoreFromTrash = onRestoreFromTrash,
        onDeleteForever = onDeleteForever
    )
}

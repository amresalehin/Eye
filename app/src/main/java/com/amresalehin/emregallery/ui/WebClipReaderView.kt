package com.amresalehin.emregallery.ui

import android.content.Intent
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.AskEmreIntent
import com.amresalehin.emregallery.data.OkHttpDownloader
import com.amresalehin.emregallery.pkm.ReadItLaterParsers
import com.amresalehin.emregallery.pkm.ReaderFontOption
import com.amresalehin.emregallery.pkm.ReaderThemeOption
import com.amresalehin.emregallery.pkm.WaybackLookupResult
import com.amresalehin.emregallery.pkm.WebClipRecord
import com.amresalehin.emregallery.pkm.WebClipResult
import com.amresalehin.emregallery.pkm.WebClipperEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Code(val language: String, val code: String) : MdBlock
    data class Image(val alt: String, val source: String, val linkUrl: String? = null) : MdBlock
    data class Quote(val text: String, val highlightColor: String? = null, val note: String? = null) : MdBlock
    data class Bullet(val indent: Int, val marker: String, val text: String) : MdBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock
    data object Divider : MdBlock
}

private data class ReaderPalette(
    val background: Color,
    val surface: Color,
    val onBackground: Color,
    val secondaryText: Color,
    val codeBg: Color,
    val divider: Color
)

/**
 * Minimal, strictly monochrome distraction-free Reader View matching Emre Gallery's design language:
 * - Rich Markdown rendering (underlined links, bold/italic/code/strikethrough, inline images,
 *   scrollable code blocks with copy, GFM tables, and monochrome tonal highlights + margin notes)
 * - Persistent scroll/reading progress + auto-mark-read at 90%
 * - Typography & Reader Theme controls (Sans/Serif/Mono, font size, line height, System/Light/Paper/Dark)
 * - Built-in Android Text-to-Speech (Listen mode) with speed control
 * - Lossless Refresh, Document Notes, Highlights, Ask Emre, Wayback & GitHub enrichment
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    onHeaderVerticalDragEnd: ((Float) -> Unit)? = null
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val scrollState = externalScrollState ?: rememberScrollState()

    var bodyMarkdown by remember(clip.file.absolutePath) { mutableStateOf("") }
    var isRefreshing by remember { mutableStateOf(false) }
    var isCapturingScreenshot by remember(clip.file.absolutePath) { mutableStateOf(false) }
    var liveThumbnailUrl by remember(clip.file.absolutePath, clip.thumbnailUrl) { mutableStateOf(clip.thumbnailUrl) }
    var isEnrichingAi by remember { mutableStateOf(false) }
    var isCheckingWayback by remember { mutableStateOf(false) }
    var waybackResult by remember { mutableStateOf<WaybackLookupResult?>(null) }
    var isEnrichingGitHub by remember { mutableStateOf(false) }
    val isGitHubRepo = remember(clip.url) { WebClipperEngine.extractGitHubRepoSlug(clip.url) != null }

    var showTypographySheet by remember { mutableStateOf(false) }
    var showHighlightDialog by remember { mutableStateOf(false) }
    var highlightPrefill by remember { mutableStateOf("") }
    var showNoteDialog by remember { mutableStateOf(false) }
    var showEditTagsDialog by remember { mutableStateOf(false) }
    var showListsDialog by remember { mutableStateOf(false) }
    val clipperSettings by WebClipperEngine.settingsFlow.collectAsState()
    LaunchedEffect(Unit) { WebClipperEngine.getSettings(context) }
    var restoredScroll by remember(clip.file.absolutePath) { mutableStateOf(false) }

    // Text-to-Speech state
    var isSpeaking by remember { mutableStateOf(false) }
    var speechRate by remember { mutableFloatStateOf(1.0f) }
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }

    val readerPrefs by WebClipperEngine.readerPrefsFlow.collectAsState()
    LaunchedEffect(Unit) {
        WebClipperEngine.getReaderTypographyPrefs(context)
    }

    LaunchedEffect(clip.file.absolutePath, clip.sizeBytes) {
        bodyMarkdown = withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) }
    }

    // Restore saved scroll position once content is laid out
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
            runCatching {
                ttsEngine?.stop()
                ttsEngine?.shutdown()
            }
            val finalProgress = if (scrollState.maxValue > 0) {
                (scrollState.value.toFloat() / scrollState.maxValue.toFloat()).coerceIn(0f, 1f)
            } else {
                clip.readingProgress
            }
            if (finalProgress > clip.readingProgress + 0.02f) {
                val appCtx = context.applicationContext
                scope.launch(Dispatchers.IO) {
                    WebClipperEngine.updateReadingProgress(appCtx, clip.file, finalProgress)
                }
            }
        }
    }

    fun startOrStopTts() {
        if (isSpeaking) {
            runCatching { ttsEngine?.stop() }
            isSpeaking = false
            return
        }
        val plain = stripMarkdownForSpeech("${clip.title}. $bodyMarkdown")
        if (plain.isBlank()) {
            Toast.makeText(context, "Nothing to read aloud", Toast.LENGTH_SHORT).show()
            return
        }
        fun speakChunks(engine: TextToSpeech) {
            engine.setSpeechRate(speechRate)
            engine.stop()
            val chunks = plain.chunked(3200)
            chunks.forEachIndexed { idx, chunk ->
                val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                engine.speak(chunk, mode, null, "emre_tts_$idx")
            }
            isSpeaking = true
        }
        val existing = ttsEngine
        if (existing != null) {
            speakChunks(existing)
        } else {
            lateinit var created: TextToSpeech
            created = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    created.language = Locale.getDefault()
                    ttsEngine = created
                    speakChunks(created)
                } else {
                    Toast.makeText(context, "Text-to-Speech unavailable on this device", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun openExternalUrl(url: String) {
        if (onOpenBrowser != null) {
            onOpenBrowser(url)
            onDismiss()
        } else {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        }
    }

    val defaultScheme = MaterialTheme.colorScheme
    val palette = remember(readerPrefs.theme, defaultScheme) {
        when (readerPrefs.theme) {
            ReaderThemeOption.LIGHT -> ReaderPalette(
                background = Color(0xFFFFFFFF),
                surface = Color(0xFFF6F6F6),
                onBackground = Color(0xFF141414),
                secondaryText = Color(0xFF5E5E5E),
                codeBg = Color(0xFFF0F0F0),
                divider = Color(0xFFE0E0E0)
            )
            ReaderThemeOption.SEPIA -> ReaderPalette(
                background = Color(0xFFF5F4F0),
                surface = Color(0xFFECEAE3),
                onBackground = Color(0xFF1F1F1C),
                secondaryText = Color(0xFF63625C),
                codeBg = Color(0xFFEAE8E1),
                divider = Color(0xFFDCD9D0)
            )
            ReaderThemeOption.DARK -> ReaderPalette(
                background = Color(0xFF101010),
                surface = Color(0xFF171717),
                onBackground = Color(0xFFEDEDED),
                secondaryText = Color(0xFF9E9E9E),
                codeBg = Color(0xFF1E1E1E),
                divider = Color(0xFF2C2C2C)
            )
            ReaderThemeOption.SYSTEM -> ReaderPalette(
                background = defaultScheme.background,
                surface = defaultScheme.surfaceContainerLow,
                onBackground = defaultScheme.onBackground,
                secondaryText = defaultScheme.onSurfaceVariant,
                codeBg = defaultScheme.surfaceContainer,
                divider = defaultScheme.outlineVariant.copy(alpha = 0.35f)
            )
        }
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
            if (isEmbeddedInSheet && onCollapseToStack != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(headerDragModifier)
                        .clickable { onCollapseToStack() }
                        .padding(top = 8.dp, bottom = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(44.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(palette.secondaryText.copy(alpha = 0.45f))
                    )
                }
            }
            // Floating Pill Top Reader Bar (matches Bookmarks & app screens)
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.divider),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .height(52.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { onCollapseToStack?.invoke() ?: onDismiss() },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = palette.onBackground,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .then(headerDragModifier)
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = clip.siteName ?: clip.domain,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${clip.readingMinutes} min • ${(liveProgress * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (isSpeaking) {
                        Surface(
                            shape = CircleShape,
                            color = palette.background,
                            border = BorderStroke(1.dp, palette.divider),
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    speechRate = when {
                                        speechRate < 1.15f -> 1.25f
                                        speechRate < 1.4f -> 1.5f
                                        speechRate < 1.8f -> 2.0f
                                        else -> 1.0f
                                    }
                                    ttsEngine?.setSpeechRate(speechRate)
                                    Toast.makeText(context, "Speed ${speechRate}x", Toast.LENGTH_SHORT).show()
                                }
                        ) {
                            Text(
                                text = "${speechRate}x",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.onBackground,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { startOrStopTts() },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = if (isSpeaking) Icons.Filled.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isSpeaking) "Stop listening" else "Listen (TTS)",
                            tint = palette.onBackground,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = { showTypographySheet = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.TextFields,
                            contentDescription = "Typography & theme",
                            tint = palette.onBackground,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                WebClipperEngine.toggleRead(context, clip.file)
                            }
                            Toast.makeText(
                                context,
                                if (clip.isRead) "Marked unread" else "Marked read",
                                Toast.LENGTH_SHORT
                            ).show()
                            onUpdated()
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = if (clip.isRead) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                            contentDescription = if (clip.isRead) "Mark unread" else "Mark read",
                            tint = if (clip.isRead) palette.onBackground else palette.secondaryText,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    if (!clip.url.isNullOrBlank()) {
                        IconButton(
                            onClick = { openExternalUrl(clip.url) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Open original",
                                tint = palette.onBackground,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }

            // Hairline Monochrome Reading Progress
            LinearProgressIndicator(
                progress = { liveProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.5.dp),
                color = palette.onBackground,
                trackColor = palette.divider
            )

            // Scrollable Article Body
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 22.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val firstBodyImageSrc = (blocks.firstOrNull() as? MdBlock.Image)?.source
                val activeThumb = liveThumbnailUrl
                val showHeroThumb = !activeThumb.isNullOrBlank() &&
                    activeThumb.trim() != firstBodyImageSrc?.trim()
                if (showHeroThumb) {
                    val heroSrc = activeThumb!!
                    var heroFailed by remember(heroSrc) { mutableStateOf(false) }
                    if (!heroFailed) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(palette.surface)
                                .clickable { openImageInViewer(heroSrc, clip.url) },
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(
                                model = buildReaderImageRequest(context, heroSrc, clip.url),
                                contentDescription = clip.title,
                                contentScale = ContentScale.Fit,
                                onError = { heroFailed = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 320.dp)
                            )
                        }
                    }
                }

                // Quiet metadata line
                val metaParts = buildList {
                    add(clip.domain)
                    add("${clip.readingMinutes} min read")
                    clip.publishedIso?.take(10)?.takeIf { it.length == 10 }?.let { add(it) }
                }
                Text(
                    text = metaParts.joinToString(" • "),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = clip.title,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontFamily = bodyFontFamily,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 31.sp
                    ),
                    color = palette.onBackground
                )

                if (!clip.author.isNullOrBlank()) {
                    Text(
                        text = "By ${clip.author}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.secondaryText
                    )
                }

                // Minimal Action Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ReaderPill(
                        label = "Ask Emre",
                        icon = Icons.Outlined.AutoAwesome,
                        emphasized = true,
                        palette = palette,
                        onClick = {
                            runCatching {
                                val fileUri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    clip.file
                                )
                                context.startActivity(
                                    AskEmreIntent.create(
                                        context = context,
                                        initialPrompt = "Summarize key takeaways from \"${clip.title}\"",
                                        attachmentUris = listOf(fileUri)
                                    )
                                )
                                onDismiss()
                            }.onFailure {
                                Toast.makeText(context, "Could not launch Ask Emre", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                    if (!isTrashed) {
                        ReaderPill(
                            label = if (isEnrichingAi) "Enriching…" else "AI Enrich",
                            icon = Icons.Outlined.AutoAwesome,
                            palette = palette,
                            onClick = {
                                if (!isEnrichingAi) {
                                    isEnrichingAi = true
                                    scope.launch {
                                        val outcome = try {
                                            WebClipperEngine.enrichClipWithAiDetailed(context, clip)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (t: Throwable) {
                                            WebClipperEngine.AiEnrichmentOutcome.Failure(
                                                t.message?.take(120) ?: "AI enrichment failed"
                                            )
                                        } finally {
                                            isEnrichingAi = false
                                        }
                                        when (outcome) {
                                            is WebClipperEngine.AiEnrichmentOutcome.Success -> {
                                                Toast.makeText(context, "Enriched", Toast.LENGTH_SHORT).show()
                                                onUpdated()
                                            }
                                            is WebClipperEngine.AiEnrichmentOutcome.Failure -> {
                                                Toast.makeText(
                                                    context,
                                                    "AI enrichment: ${outcome.reason}",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                                }
                            }
                        )
                    }
                    ReaderPill(
                        label = "Highlight",
                        icon = Icons.Outlined.Edit,
                        palette = palette,
                        onClick = {
                            highlightPrefill = ""
                            showHighlightDialog = true
                        }
                    )
                    ReaderPill(
                        label = "Note",
                        icon = Icons.Filled.Notes,
                        palette = palette,
                        onClick = { showNoteDialog = true }
                    )
                    ReaderPill(
                        label = if (clip.isPinned) "Pinned" else "Pin",
                        icon = Icons.Default.PushPin,
                        palette = palette,
                        onClick = {
                            scope.launch(Dispatchers.IO) { WebClipperEngine.togglePin(context, clip.file) }
                            onUpdated()
                        }
                    )
                    ReaderPill(
                        label = "Tags",
                        icon = Icons.Outlined.Tune,
                        palette = palette,
                        onClick = { showEditTagsDialog = true }
                    )
                    if (clipperSettings.lists.isNotEmpty()) {
                        ReaderPill(
                            label = if (clip.listIds.isNotEmpty()) "Lists (${clip.listIds.size})" else "Lists",
                            icon = Icons.Filled.Notes,
                            palette = palette,
                            onClick = { showListsDialog = true }
                        )
                    }
                    if (!clip.url.isNullOrBlank()) {
                        ReaderPill(
                            label = if (isRefreshing) "Refreshing…" else "Refresh",
                            icon = Icons.Outlined.Refresh,
                            palette = palette,
                            onClick = {
                                if (!isRefreshing) {
                                    isRefreshing = true
                                    scope.launch {
                                        val res = WebClipperEngine.clipUrl(
                                            context = context,
                                            url = clip.url,
                                            fallbackTitle = clip.title,
                                            existingFileOverride = clip.file,
                                            forceRefresh = true,
                                        )
                                        isRefreshing = false
                                        when (res) {
                                            is WebClipResult.Saved -> {
                                                bodyMarkdown = withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) }
                                                res.record.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { liveThumbnailUrl = it }
                                                Toast.makeText(context, "Refreshed (highlights preserved)", Toast.LENGTH_SHORT).show()
                                                onUpdated()
                                            }
                                            is WebClipResult.DuplicateSkipped -> {
                                                Toast.makeText(context, "Already up to date", Toast.LENGTH_SHORT).show()
                                            }
                                            is WebClipResult.Failed -> {
                                                Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                }
                            }
                        )
                        ReaderPill(
                            label = if (isCapturingScreenshot) "Capturing…" else "Screenshot",
                            icon = Icons.Filled.CameraAlt,
                            palette = palette,
                            onClick = {
                                if (!isCapturingScreenshot) {
                                    isCapturingScreenshot = true
                                    scope.launch {
                                        val res = WebClipperEngine.captureManualScreenshot(context, clip)
                                        isCapturingScreenshot = false
                                        when (res) {
                                            is WebClipResult.Saved -> {
                                                liveThumbnailUrl = res.record.thumbnailUrl
                                                Toast.makeText(context, "Screenshot saved", Toast.LENGTH_SHORT).show()
                                                onUpdated()
                                            }
                                            is WebClipResult.DuplicateSkipped -> {
                                                Toast.makeText(context, "Screenshot unchanged", Toast.LENGTH_SHORT).show()
                                            }
                                            is WebClipResult.Failed -> {
                                                Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                }
                            }
                        )
                        ReaderPill(
                            label = if (clip.isVideo) "Watch" else "Open",
                            icon = if (clip.isVideo) Icons.Outlined.PlayArrow else Icons.AutoMirrored.Filled.OpenInNew,
                            palette = palette,
                            onClick = { openExternalUrl(clip.url) }
                        )
                    }
                    clip.archivePath?.let { archivePath ->
                        ReaderPill(
                            label = "Offline MHT",
                            icon = Icons.Outlined.Archive,
                            palette = palette,
                            onClick = {
                                runCatching {
                                    val uri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        File(archivePath)
                                    )
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(uri, "multipart/related")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(intent)
                                }.onFailure {
                                    Toast.makeText(context, "Archive saved at $archivePath", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                    if (!clip.url.isNullOrBlank()) {
                        ReaderPill(
                            label = if (isCheckingWayback) "Checking…" else "Wayback",
                            icon = Icons.Filled.Language,
                            palette = palette,
                            onClick = {
                                if (!isCheckingWayback) {
                                    isCheckingWayback = true
                                    scope.launch {
                                        waybackResult = WebClipperEngine.lookupWaybackSnapshot(clip.url)
                                        isCheckingWayback = false
                                    }
                                }
                            }
                        )
                    }
                    if (isGitHubRepo && !isTrashed) {
                        ReaderPill(
                            label = if (isEnrichingGitHub) "Fetching…" else "GitHub",
                            icon = Icons.Filled.Code,
                            palette = palette,
                            onClick = {
                                if (!isEnrichingGitHub) {
                                    isEnrichingGitHub = true
                                    scope.launch {
                                        val meta = WebClipperEngine.enrichGitHubRepoClip(context, clip)
                                        isEnrichingGitHub = false
                                        if (meta != null) {
                                            Toast.makeText(
                                                context,
                                                "Updated: ★ ${meta.stars}${meta.language?.let { " • $it" }.orEmpty()}",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            onUpdated()
                                        } else {
                                            Toast.makeText(context, "Could not fetch GitHub repo info", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        )
                    }
                    if (isTrashed) {
                        ReaderPill(
                            label = "Restore",
                            icon = Icons.Outlined.Refresh,
                            palette = palette,
                            onClick = { onRestoreFromTrash(clip) }
                        )
                        ReaderPill(
                            label = "Delete Forever",
                            icon = Icons.Outlined.Delete,
                            palette = palette,
                            onClick = { onDeleteForever(clip) }
                        )
                    } else {
                        ReaderPill(
                            label = if (clip.isArchived) "Unarchive" else "Archive",
                            icon = Icons.Outlined.Archive,
                            palette = palette,
                            onClick = {
                                scope.launch(Dispatchers.IO) { WebClipperEngine.toggleArchive(context, clip.file) }
                                onUpdated()
                            }
                        )
                        ReaderPill(
                            label = "Trash",
                            icon = Icons.Outlined.Delete,
                            palette = palette,
                            onClick = { onMoveToTrash(clip) }
                        )
                    }
                }

                // Summary callout
                if (!clip.summary.isNullOrBlank()) {
                    val isFallbackNotice = clip.summary.startsWith("Preview unavailable.") ||
                        clip.summary == "Fetching article in background…" ||
                        clip.clipStatus.equals("failed", ignoreCase = true) ||
                        clip.clipStatus.equals("partial", ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, palette.divider),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = clip.summary,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = bodyFontFamily,
                                lineHeight = 22.sp
                            ),
                            color = palette.onBackground,
                            textAlign = if (isFallbackNotice) TextAlign.Center else TextAlign.Start,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp)
                        )
                    }
                }

                // Clickable tags strip
                if (clip.tags.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val aiTagSet = clip.aiTags.map { it.lowercase(Locale.ROOT) }.toSet()
                        clip.tags.forEach { tag ->
                            val isAiTag = tag.lowercase(Locale.ROOT) in aiTagSet
                            Text(
                                text = if (isAiTag) "✦ $tag" else tag,
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.secondaryText,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        onTagClick?.invoke(tag)
                                        if (onTagClick != null) onDismiss()
                                    }
                                    .padding(vertical = 2.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = palette.divider)

                // Rich Distraction-Free Markdown Renderer
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        blocks.forEach { block ->
                            when (block) {
                                is MdBlock.Heading -> {
                                    val hSize = when (block.level) {
                                        1 -> (readerPrefs.fontSizeSp + 6f).sp
                                        2 -> (readerPrefs.fontSizeSp + 4f).sp
                                        3 -> (readerPrefs.fontSizeSp + 2f).sp
                                        else -> (readerPrefs.fontSizeSp + 1f).sp
                                    }
                                    Text(
                                        text = buildInlineMarkdown(
                                            raw = block.text,
                                            palette = palette,
                                            onOpenUrl = ::openExternalUrl
                                        ),
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontFamily = bodyFontFamily,
                                            fontSize = hSize,
                                            fontWeight = FontWeight.Bold,
                                            lineHeight = (hSize.value * 1.3f).sp
                                        ),
                                        color = palette.onBackground,
                                        modifier = Modifier.padding(top = 6.dp)
                                    )
                                }
                                is MdBlock.Paragraph -> {
                                    Text(
                                        text = buildInlineMarkdown(
                                            raw = block.text,
                                            palette = palette,
                                            onOpenUrl = ::openExternalUrl
                                        ),
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = bodyFontFamily,
                                            fontSize = bodyFontSize,
                                            lineHeight = bodyLineHeight
                                        ),
                                        color = palette.onBackground
                                    )
                                }
                                is MdBlock.Bullet -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = (block.indent * 14).dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = block.marker,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontFamily = bodyFontFamily,
                                                fontSize = bodyFontSize,
                                                fontWeight = FontWeight.SemiBold,
                                                lineHeight = bodyLineHeight
                                            ),
                                            color = palette.secondaryText
                                        )
                                        Text(
                                            text = buildInlineMarkdown(
                                                raw = block.text,
                                                palette = palette,
                                                onOpenUrl = ::openExternalUrl
                                            ),
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontFamily = bodyFontFamily,
                                                fontSize = bodyFontSize,
                                                lineHeight = bodyLineHeight
                                            ),
                                            color = palette.onBackground,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                is MdBlock.Quote -> {
                                    val barAlpha = highlightBarAlpha(block.highlightColor)
                                    val bgColor = if (block.highlightColor != null) {
                                        palette.onBackground.copy(alpha = highlightFillAlpha(block.highlightColor))
                                    } else {
                                        palette.surface
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = bgColor,
                                        border = if (block.highlightColor.equals("pink", ignoreCase = true)) {
                                            BorderStroke(1.dp, palette.divider)
                                        } else {
                                            null
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                                            Box(
                                                modifier = Modifier
                                                    .width(3.dp)
                                                    .fillMaxHeight()
                                                    .background(palette.onBackground.copy(alpha = barAlpha))
                                            )
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(
                                                    text = buildInlineMarkdown(
                                                        raw = block.text,
                                                        palette = palette,
                                                        onOpenUrl = ::openExternalUrl
                                                    ),
                                                    style = MaterialTheme.typography.bodyMedium.copy(
                                                        fontFamily = bodyFontFamily,
                                                        fontSize = bodyFontSize,
                                                        lineHeight = bodyLineHeight,
                                                        fontStyle = if (block.highlightColor == null) FontStyle.Italic else FontStyle.Normal
                                                    ),
                                                    color = palette.onBackground
                                                )
                                                if (!block.note.isNullOrBlank()) {
                                                    Text(
                                                        text = block.note,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = palette.secondaryText
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                is MdBlock.Code -> {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = palette.codeBg,
                                        border = BorderStroke(1.dp, palette.divider),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = block.language.ifBlank { "code" },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.secondaryText
                                                )
                                                IconButton(
                                                    onClick = {
                                                        clipboard.setText(AnnotatedString(block.code))
                                                        Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
                                                    },
                                                    modifier = Modifier.size(30.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.ContentCopy,
                                                        contentDescription = "Copy code",
                                                        tint = palette.secondaryText,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                }
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState())
                                                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                                            ) {
                                                Text(
                                                    text = block.code,
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = (readerPrefs.fontSizeSp - 2.5f).coerceAtLeast(11.5f).sp,
                                                        lineHeight = 19.sp
                                                    ),
                                                    color = palette.onBackground
                                                )
                                            }
                                        }
                                    }
                                }
                                is MdBlock.Image -> {
                                    var imgLoadFailed by remember(block.source) { mutableStateOf(false) }
                                    val clickTarget = block.linkUrl
                                        ?: block.source.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                                        ?: clip.url
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (!imgLoadFailed) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(palette.surface)
                                                    .clickable { openImageInViewer(block.source, clickTarget) },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                AsyncImage(
                                                    model = buildReaderImageRequest(context, block.source, clip.url),
                                                    contentDescription = block.alt,
                                                    contentScale = ContentScale.Fit,
                                                    onError = { imgLoadFailed = true },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(min = 64.dp, max = 520.dp)
                                                )
                                            }
                                        } else {
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = palette.surface,
                                                border = BorderStroke(1.dp, palette.divider),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .then(
                                                        if (!clickTarget.isNullOrBlank()) {
                                                            Modifier.clickable { openExternalUrl(clickTarget) }
                                                        } else {
                                                            Modifier
                                                        }
                                                    )
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.Language,
                                                        contentDescription = null,
                                                        tint = palette.secondaryText,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Text(
                                                        text = block.alt.takeIf { it.isNotBlank() && !it.equals("image", true) }
                                                            ?.let { "Image unavailable: $it" }
                                                            ?: "Image unavailable — tap to open",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = palette.secondaryText,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                        val hasCaption = block.alt.isNotBlank() && !block.alt.equals("image", ignoreCase = true)
                                        val hasLinkedTarget = !block.linkUrl.isNullOrBlank() && onOpenMedia != null
                                        if (hasCaption || hasLinkedTarget) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                if (hasCaption) {
                                                    Text(
                                                        text = block.alt,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontStyle = FontStyle.Italic,
                                                        color = palette.secondaryText,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                } else {
                                                    Spacer(Modifier.weight(1f))
                                                }
                                                if (hasLinkedTarget) {
                                                    Text(
                                                        text = "Open link ↗",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = palette.onBackground,
                                                        textDecoration = TextDecoration.Underline,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(6.dp))
                                                            .clickable { openExternalUrl(block.linkUrl!!) }
                                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                is MdBlock.Table -> {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = palette.surface,
                                        border = BorderStroke(1.dp, palette.divider),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .horizontalScroll(rememberScrollState())
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                block.headers.forEach { header ->
                                                    Text(
                                                        text = header,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = palette.onBackground,
                                                        modifier = Modifier.width(120.dp)
                                                    )
                                                }
                                            }
                                            HorizontalDivider(color = palette.divider)
                                            block.rows.forEach { row ->
                                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                    row.forEach { cell ->
                                                        Text(
                                                            text = cell,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = palette.onBackground,
                                                            modifier = Modifier.width(120.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                MdBlock.Divider -> HorizontalDivider(color = palette.divider)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(48.dp))
            }
        }
    }

    // Typography & Theme Bottom Sheet
    if (showTypographySheet) {
        ModalBottomSheet(
            onDismissRequest = { showTypographySheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Text(
                    text = "Appearance",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                // Theme selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Theme",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReaderThemeOption.entries.forEach { opt ->
                            val selected = readerPrefs.theme == opt
                            val displayLabel = if (opt == ReaderThemeOption.SEPIA) "Paper" else opt.label
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .clickable {
                                        WebClipperEngine.updateReaderTypographyPrefs(context) { it.copy(theme = opt) }
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                    Text(
                                        text = displayLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }

                // Typeface selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Typeface",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReaderFontOption.entries.forEach { opt ->
                            val selected = readerPrefs.font == opt
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .clickable {
                                        WebClipperEngine.updateReaderTypographyPrefs(context) { it.copy(font = opt) }
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                    Text(
                                        text = opt.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }

                // Font size stepper
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Size · ${readerPrefs.fontSizeSp.roundToInt()}sp",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            onClick = {
                                WebClipperEngine.updateReaderTypographyPrefs(context) { it.copy(fontSizeSp = it.fontSizeSp - 1f) }
                            }
                        ) {
                            Text(
                                text = "A-",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            onClick = {
                                WebClipperEngine.updateReaderTypographyPrefs(context) { it.copy(fontSizeSp = it.fontSizeSp + 1f) }
                            }
                        ) {
                            Text(
                                text = "A+",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                // Line spacing selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Spacing",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Compact" to 1.35f, "Normal" to 1.55f, "Relaxed" to 1.80f).forEach { (label, mult) ->
                            val selected = kotlin.math.abs(readerPrefs.lineHeightMultiplier - mult) < 0.08f
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        WebClipperEngine.updateReaderTypographyPrefs(context) { it.copy(lineHeightMultiplier = mult) }
                                    }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Highlight + Margin Note Dialog (monochrome emphasis tiers)
    if (showHighlightDialog) {
        var highlightText by remember(highlightPrefill) { mutableStateOf(highlightPrefill) }
        var noteText by remember { mutableStateOf("") }
        var selectedTone by remember { mutableStateOf("yellow") }
        AlertDialog(
            onDismissRequest = { showHighlightDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Text(
                    text = "Add Highlight",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "yellow" to "Soft",
                            "green" to "Medium",
                            "blue" to "Strong",
                            "pink" to "Framed"
                        ).forEach { (key, label) ->
                            val selected = selectedTone == key
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { selectedTone = key }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = highlightText,
                        onValueChange = { highlightText = it },
                        minLines = 3,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Passage") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = {
                            val clipText = clipboard.getText()?.text?.trim().orEmpty()
                            if (clipText.isNotEmpty()) {
                                highlightText = clipText
                            } else {
                                Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                            }
                        }
                    ) {
                        Text("Paste from clipboard")
                    }
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        minLines = 1,
                        maxLines = 3,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Note") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = highlightText.isNotBlank(),
                    onClick = {
                        val passage = highlightText.trim()
                        val note = noteText.trim().takeIf { it.isNotEmpty() }
                        val tone = selectedTone
                        showHighlightDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                WebClipperEngine.addHighlight(context, clip.file, passage, note = note, color = tone)
                            }
                            bodyMarkdown = withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) }
                            Toast.makeText(context, "Highlight saved", Toast.LENGTH_SHORT).show()
                            onUpdated()
                        }
                    }
                ) { Text("Save", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showHighlightDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Personal Document Note Dialog
    if (showNoteDialog) {
        var noteInput by remember(bodyMarkdown) {
            mutableStateOf(ReadItLaterParsers.extractPersonalNoteText(bodyMarkdown))
        }
        AlertDialog(
            onDismissRequest = { showNoteDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Text(
                    text = "Personal Note",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                OutlinedTextField(
                    value = noteInput,
                    onValueChange = { noteInput = it },
                    minLines = 4,
                    maxLines = 10,
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("Note") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val savedNote = noteInput
                        showNoteDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                WebClipperEngine.updatePersonalNote(context, clip.file, savedNote)
                            }
                            bodyMarkdown = withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) }
                            Toast.makeText(context, "Note saved", Toast.LENGTH_SHORT).show()
                            onUpdated()
                        }
                    }
                ) { Text("Save", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showNoteDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Assign Bookmark Lists Dialog
    if (showListsDialog) {
        var selectedListIds by remember(clip.id, clip.listIds) { mutableStateOf(clip.listIds.toSet()) }
        AlertDialog(
            onDismissRequest = { showListsDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Text(
                    text = "Lists",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    clipperSettings.lists.forEach { list ->
                        val checked = list.id in selectedListIds
                        val displayPath = WebClipperEngine.formatListDisplayPath(clipperSettings.lists, list.id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    selectedListIds = if (checked) selectedListIds - list.id else selectedListIds + list.id
                                }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (checked) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = displayPath,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showListsDialog = false
                        scope.launch(Dispatchers.IO) {
                            WebClipperEngine.setClipLists(context, clip.file, selectedListIds.toList())
                        }
                        onUpdated()
                    }
                ) { Text("Save", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showListsDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Edit Tags Dialog
    if (showEditTagsDialog) {
        var tagsInput by remember { mutableStateOf(clip.tags.joinToString(", ")) }
        AlertDialog(
            onDismissRequest = { showEditTagsDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Text(
                    text = "Tags",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = tagsInput,
                        onValueChange = { tagsInput = it },
                        singleLine = false,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Tags") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val updatedTags = tagsInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        showEditTagsDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                WebClipperEngine.updateTags(context, clip.file, updatedTags)
                            }
                            Toast.makeText(context, "Bookmark updated", Toast.LENGTH_SHORT).show()
                            onUpdated()
                        }
                    }
                ) { Text("Save", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showEditTagsDialog = false }) { Text("Cancel") }
            }
        )
    }

    waybackResult?.let { wbRes ->
        val formattedDate = wbRes.timestamp?.takeIf { it.length >= 8 }?.let { ts ->
            "${ts.substring(0, 4)}-${ts.substring(4, 6)}-${ts.substring(6, 8)}"
        }
        AlertDialog(
            onDismissRequest = { waybackResult = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Wayback Machine", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    if (wbRes.available) formattedDate ?: "Snapshot available"
                    else "No snapshot found"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = if (wbRes.available && !wbRes.snapshotUrl.isNullOrBlank()) wbRes.snapshotUrl else wbRes.saveUrl
                        waybackResult = null
                        openExternalUrl(target)
                    }
                ) { Text(if (wbRes.available) "Open Snapshot" else "Save Snapshot", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                if (wbRes.available) {
                    TextButton(
                        onClick = {
                            val saveTarget = wbRes.saveUrl
                            waybackResult = null
                            openExternalUrl(saveTarget)
                        }
                    ) { Text("Save Fresh") }
                } else {
                    TextButton(onClick = { waybackResult = null }) { Text("Close") }
                }
            }
        )
    }
}

@Composable
private fun ReaderPill(
    label: String,
    icon: ImageVector,
    palette: ReaderPalette,
    emphasized: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (emphasized) palette.onBackground else palette.surface,
        border = BorderStroke(1.dp, if (emphasized) palette.onBackground else palette.divider),
        modifier = Modifier
            .height(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (emphasized) palette.background else palette.onBackground,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                color = if (emphasized) palette.background else palette.onBackground
            )
        }
    }
}

private fun highlightBarAlpha(name: String?): Float = when (name?.lowercase(Locale.ROOT)) {
    "yellow" -> 0.42f
    "green" -> 0.62f
    "blue" -> 0.82f
    "pink" -> 1.00f
    else -> 0.35f
}

private fun highlightFillAlpha(name: String?): Float = when (name?.lowercase(Locale.ROOT)) {
    "yellow" -> 0.06f
    "green" -> 0.09f
    "blue" -> 0.13f
    "pink" -> 0.04f
    else -> 0.05f
}

private val LINKED_IMAGE_BLOCK_REGEX = Regex("""^\[!\[([^\]\n]*)]\(((?:[^)\s]|\([^)\s]*\))+)\)]\((https?://[^)\s]+)\)$""")
private val IMAGE_BLOCK_REGEX = Regex("""^!\[([^\]\n]*)]\(((?:[^)\s]|\([^)\s]*\))+)\)$""")
private val EMBEDDED_IMAGE_REGEX = Regex("""\[!\[([^\]\n]*)]\(((?:[^)\s]|\([^)\s]*\))+)\)]\((https?://[^)\s]+)\)|!\[([^\]\n]*)]\(((?:[^)\s]|\([^)\s]*\))+)\)""")

internal data class BookmarkVisualMedia(
    val source: String,
    val viewerUri: String,
    val label: String,
    val isScreenshot: Boolean = false
)

internal fun normalizeBookmarkMediaUri(source: String): String {
    val clean = source.trim()
    return when {
        clean.startsWith("http://", ignoreCase = true) ||
            clean.startsWith("https://", ignoreCase = true) ||
            clean.startsWith("file://", ignoreCase = true) ||
            clean.startsWith("content://", ignoreCase = true) -> clean
        clean.startsWith("/") -> Uri.fromFile(File(clean)).toString()
        else -> clean
    }
}

internal fun extractBookmarkVisualMedia(
    clip: WebClipRecord,
    bodyMarkdown: String,
    liveThumbnailOverride: String? = null
): List<BookmarkVisualMedia> {
    val result = mutableListOf<BookmarkVisualMedia>()
    val seen = LinkedHashSet<String>()

    fun addSource(rawSource: String?, label: String, isScreenshot: Boolean = false) {
        val clean = rawSource?.trim()?.takeIf { it.isNotBlank() } ?: return
        if (clean.startsWith("data:", ignoreCase = true)) return
        if (clean.startsWith("/")) {
            val file = File(clean)
            if (!file.exists() || file.length() <= 0L) return
        }
        val normalized = normalizeBookmarkMediaUri(clean)
        val dedupKey = normalized.lowercase(Locale.ROOT)
        if (!seen.add(dedupKey)) return
        result += BookmarkVisualMedia(
            source = clean,
            viewerUri = normalized,
            label = label,
            isScreenshot = isScreenshot
        )
    }

    val thumb = (liveThumbnailOverride ?: clip.thumbnailUrl)?.trim()
    if (!thumb.isNullOrBlank()) {
        val isShot = thumb.contains("thumb_screenshot_", ignoreCase = true)
        addSource(
            rawSource = thumb,
            label = "",
            isScreenshot = isShot
        )
    }

    if (bodyMarkdown.isNotBlank()) {
        val blocks = parseMarkdownBlocks(bodyMarkdown)
        var imageIdx = 1
        for (block in blocks) {
            if (block is MdBlock.Image) {
                val caption = block.alt.trim().takeIf { it.isNotBlank() && !it.equals("image", ignoreCase = true) }
                    ?: "Image $imageIdx"
                addSource(block.source, caption, isScreenshot = false)
                imageIdx++
            }
        }
    }

    return result
}

internal fun buildReaderImageRequest(
    context: android.content.Context,
    source: String,
    refererUrl: String?
): ImageRequest {
    val clean = source.trim()
    val model: Any = if (clean.startsWith("/")) File(clean) else clean
    val builder = ImageRequest.Builder(context)
        .data(model)
        .crossfade(true)
    if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
        builder.addHeader("User-Agent", OkHttpDownloader.DEFAULT_USER_AGENT)
        refererUrl?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }?.let {
            builder.addHeader("Referer", it)
        }
    }
    return builder.build()
}

private fun matchStandaloneImageBlock(trimmed: String): MdBlock.Image? {
    val linked = LINKED_IMAGE_BLOCK_REGEX.find(trimmed)
    if (linked != null) {
        return MdBlock.Image(
            alt = linked.groupValues[1],
            source = linked.groupValues[2],
            linkUrl = linked.groupValues[3]
        )
    }
    val plain = IMAGE_BLOCK_REGEX.find(trimmed)
    if (plain != null) {
        return MdBlock.Image(
            alt = plain.groupValues[1],
            source = plain.groupValues[2]
        )
    }
    return null
}

private fun emitParagraphWithEmbeddedImages(text: String, blocks: MutableList<MdBlock>) {
    val matches = EMBEDDED_IMAGE_REGEX.findAll(text).toList()
    if (matches.isEmpty()) {
        blocks.add(MdBlock.Paragraph(text))
        return
    }
    var cursor = 0
    for (m in matches) {
        if (m.range.first > cursor) {
            val before = text.substring(cursor, m.range.first).trim()
            if (before.isNotEmpty()) blocks.add(MdBlock.Paragraph(before))
        }
        if (m.groupValues[2].isNotEmpty()) {
            blocks.add(MdBlock.Image(m.groupValues[1], m.groupValues[2], m.groupValues[3]))
        } else {
            blocks.add(MdBlock.Image(m.groupValues[4], m.groupValues[5]))
        }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) {
        val after = text.substring(cursor).trim()
        if (after.isNotEmpty()) blocks.add(MdBlock.Paragraph(after))
    }
}
private val ORDERED_LIST_REGEX = Regex("""^(\s*)(\d+\.)\s+(.*)$""")
private val UNORDERED_LIST_REGEX = Regex("""^(\s*)[-*+]\s+(.*)$""")
private val INLINE_TOKEN_REGEX = Regex(
    """\[([^\]]+)]\((https?://[^)\s]+)\)|\*\*([^*]+)\*\*|~~([^~]+)~~|==([^=]+)==|`([^`]+)`|\*([^*]+)\*"""
)

private fun parseMarkdownBlocks(markdown: String): List<MdBlock> {
    val lines = markdown.replace("\r\n", "\n").lines()
    val blocks = ArrayList<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            i++
            continue
        }
        // Fenced code block
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = ArrayList<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines.add(lines[i])
                i++
            }
            if (i < lines.size) i++
            if (codeLines.isNotEmpty()) {
                blocks.add(MdBlock.Code(lang, codeLines.joinToString("\n")))
            }
            continue
        }
        // Horizontal rule
        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            blocks.add(MdBlock.Divider)
            i++
            continue
        }
        // Heading
        val headingMatch = Regex("""^(#{1,6})\s+(.*)$""").find(trimmed)
        if (headingMatch != null) {
            blocks.add(MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim()))
            i++
            continue
        }
        // Standalone or linked image
        val imgBlock = matchStandaloneImageBlock(trimmed)
        if (imgBlock != null) {
            blocks.add(imgBlock)
            i++
            continue
        }
        // GFM Table
        if (trimmed.startsWith("|") && trimmed.endsWith("|") &&
            i + 1 < lines.size && lines[i + 1].trim().matches(Regex("""^\|[\s:|-]+\|$"""))
        ) {
            val headers = parseTableRow(trimmed)
            i += 2
            val rows = ArrayList<List<String>>()
            while (i < lines.size && lines[i].trim().startsWith("|") && lines[i].trim().endsWith("|")) {
                rows.add(parseTableRow(lines[i].trim()))
                i++
            }
            if (headers.isNotEmpty()) {
                blocks.add(MdBlock.Table(headers, rows))
            }
            continue
        }
        // Blockquote / Highlight
        if (trimmed.startsWith("> ")) {
            var content = trimmed.removePrefix("> ").trim()
            var hlColor: String? = null
            val colorMatch = Regex("""^\[!(yellow|green|blue|pink)]\s*(.*)$""", RegexOption.IGNORE_CASE).find(content)
            if (colorMatch != null) {
                hlColor = colorMatch.groupValues[1].lowercase(Locale.ROOT)
                content = colorMatch.groupValues[2].trim()
            } else if (content.startsWith("==") && content.endsWith("==")) {
                hlColor = "yellow"
            }
            val cleanQuote = content.removeSurrounding("==").trim()
            var note: String? = null
            if (i + 1 < lines.size && lines[i + 1].trim().startsWith("> Note:", ignoreCase = true)) {
                note = lines[i + 1].trim().substringAfter(":").trim()
                i++
            }
            blocks.add(MdBlock.Quote(cleanQuote, hlColor, note))
            i++
            continue
        }
        // Lists
        val olMatch = ORDERED_LIST_REGEX.find(raw)
        if (olMatch != null) {
            val indent = olMatch.groupValues[1].length / 2
            blocks.add(MdBlock.Bullet(indent, olMatch.groupValues[2], olMatch.groupValues[3].trim()))
            i++
            continue
        }
        val ulMatch = UNORDERED_LIST_REGEX.find(raw)
        if (ulMatch != null) {
            val indent = ulMatch.groupValues[1].length / 2
            blocks.add(MdBlock.Bullet(indent, "•", ulMatch.groupValues[2].trim()))
            i++
            continue
        }
        // Paragraph (group consecutive plain lines)
        val para = StringBuilder(trimmed)
        i++
        while (i < lines.size) {
            val next = lines[i].trim()
            if (next.isEmpty() || next.startsWith("#") || next.startsWith("> ") ||
                next.startsWith("```") || next.startsWith("|") ||
                matchStandaloneImageBlock(next) != null ||
                UNORDERED_LIST_REGEX.matches(lines[i]) ||
                ORDERED_LIST_REGEX.matches(lines[i])
            ) {
                break
            }
            para.append(' ').append(next)
            i++
        }
        emitParagraphWithEmbeddedImages(para.toString(), blocks)
    }
    return blocks
}

private fun parseTableRow(line: String): List<String> =
    line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

private fun buildInlineMarkdown(
    raw: String,
    palette: ReaderPalette,
    onOpenUrl: (String) -> Unit
): AnnotatedString {
    return buildAnnotatedString {
        var cursor = 0
        for (match in INLINE_TOKEN_REGEX.findAll(raw)) {
            if (match.range.first > cursor) {
                append(raw.substring(cursor, match.range.first))
            }
            val linkLabel = match.groupValues[1]
            val linkUrl = match.groupValues[2]
            val bold = match.groupValues[3]
            val strike = match.groupValues[4]
            val highlight = match.groupValues[5]
            val code = match.groupValues[6]
            val italic = match.groupValues[7]

            when {
                linkLabel.isNotEmpty() && linkUrl.isNotEmpty() -> {
                    val start = length
                    append(linkLabel)
                    addLink(
                        clickable = LinkAnnotation.Clickable(
                            tag = "url",
                            styles = TextLinkStyles(
                                style = SpanStyle(
                                    color = palette.onBackground,
                                    textDecoration = TextDecoration.Underline
                                )
                            ),
                            linkInteractionListener = { onOpenUrl(linkUrl) }
                        ),
                        start = start,
                        end = length
                    )
                }
                bold.isNotEmpty() -> {
                    val start = length
                    append(bold)
                    addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
                }
                strike.isNotEmpty() -> {
                    val start = length
                    append(strike)
                    addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, length)
                }
                highlight.isNotEmpty() -> {
                    val start = length
                    append(highlight)
                    addStyle(SpanStyle(background = palette.onBackground.copy(alpha = 0.14f)), start, length)
                }
                code.isNotEmpty() -> {
                    val start = length
                    append(" $code ")
                    addStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = palette.codeBg
                        ),
                        start,
                        length
                    )
                }
                italic.isNotEmpty() -> {
                    val start = length
                    append(italic)
                    addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
                }
            }
            cursor = match.range.last + 1
        }
        if (cursor < raw.length) {
            append(raw.substring(cursor))
        }
    }
}

private fun stripMarkdownForSpeech(md: String): String {
    return md
        .replace(Regex("""```[\s\S]*?```"""), " Code snippet omitted. ")
        .replace(Regex("""!\[[^\]]*]\([^)]+\)"""), "")
        .replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "$1")
        .replace(Regex("""[#>*_`~|=]+"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
}

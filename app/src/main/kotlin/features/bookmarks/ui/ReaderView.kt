package com.amresalehin.emre.bookmarks

import kotlin.math.abs
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import android.speech.tts.UtteranceProgressListener
import android.os.Looper
import android.os.Handler
import android.content.Intent
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.amresalehin.emre.AskEmreIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Distraction-free monochrome Reader View coordinator matching Emre's design language.
 * Markdown parsing & media helpers live in [ReaderMarkdown.kt], article body & action strip
 * live in [ReaderArticleBody.kt], and sheets/dialogs live in [ReaderDialogsAndSheets.kt].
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
    var isRefreshing by remember(clip.file.absolutePath) { mutableStateOf(false) }
    var isCapturingScreenshot by remember(clip.file.absolutePath) { mutableStateOf(false) }
    var liveThumbnailUrl by remember(clip.file.absolutePath, clip.thumbnailUrl) { mutableStateOf(clip.thumbnailUrl) }
    var isEnrichingAi by remember(clip.file.absolutePath) { mutableStateOf(false) }
    var isCheckingWayback by remember(clip.file.absolutePath) { mutableStateOf(false) }
    var waybackResult by remember(clip.file.absolutePath) { mutableStateOf<WaybackLookupResult?>(null) }
    var isEnrichingGitHub by remember(clip.file.absolutePath) { mutableStateOf(false) }
    val isGitHubRepo = remember(clip.url) { WebClipperEngine.extractGitHubRepoSlug(clip.url) != null }

    var showTypographySheet by remember { mutableStateOf(false) }
    var showMoreSheet by remember { mutableStateOf(false) }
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

    LaunchedEffect(clip.file.absolutePath, clip.sizeBytes, clipsVersion) {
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
            try {
                ttsEngine?.stop()
                ttsEngine?.shutdown()
            } catch (_: Throwable) {
                // Ignore TTS shutdown failures
            }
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

    fun splitSpeechIntoChunks(text: String, maxLen: Int = 3200): List<String> {
        if (text.length <= maxLen) return listOf(text)
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            val end = (start + maxLen).coerceAtMost(text.length)
            if (end == text.length) {
                out.add(text.substring(start).trim())
                break
            }
            val window = text.substring(start, end)
            val sentenceBreak = maxOf(
                window.lastIndexOf(". "),
                window.lastIndexOf("! "),
                window.lastIndexOf("? "),
                window.lastIndexOf('\n')
            )
            val splitAt = when {
                sentenceBreak >= maxLen / 2 -> start + sentenceBreak + 1
                window.lastIndexOf(' ') >= maxLen / 2 -> start + window.lastIndexOf(' ') + 1
                else -> end
            }
            val chunk = text.substring(start, splitAt).trim()
            if (chunk.isNotEmpty()) out.add(chunk)
            start = splitAt
        }
        return out
    }

    fun startOrStopTts() {
        val mainHandler = Handler(Looper.getMainLooper())
        if (isSpeaking) {
            try {
                ttsEngine?.stop()
            } catch (_: Throwable) {
                // Ignore TTS stop failures
            }
            isSpeaking = false
            return
        }
        val plain = stripMarkdownForSpeech("${clip.title}. $bodyMarkdown")
        if (plain.isBlank()) {
            Toast.makeText(context, "Nothing to read aloud", Toast.LENGTH_SHORT).show()
            return
        }
        fun speakChunks(engine: TextToSpeech) {
            val chunks = splitSpeechIntoChunks(plain)
            val lastUtteranceId = "emre_tts_${chunks.lastIndex}"
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == lastUtteranceId) {
                        mainHandler.post { isSpeaking = false }
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post { isSpeaking = false }
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    mainHandler.post { isSpeaking = false }
                }
            })
            engine.setSpeechRate(speechRate)
            engine.stop()
            chunks.forEachIndexed { idx, chunk ->
                val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                engine.speak(chunk, mode, null, "emre_tts_$idx")
            }
            mainHandler.post { isSpeaking = true }
        }
        val existing = ttsEngine
        if (existing != null) {
            speakChunks(existing)
        } else {
            lateinit var created: TextToSpeech
            created = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    created.language = Locale.getDefault()
                    mainHandler.post { ttsEngine = created }
                    speakChunks(created)
                } else {
                    mainHandler.post {
                        Toast.makeText(context, "Text-to-Speech unavailable on this device", Toast.LENGTH_SHORT).show()
                    }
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
                background = Color(0xFF000000),
                surface = Color(0xFF141414),
                onBackground = Color(0xFFEDEDED),
                secondaryText = Color(0xFF9E9E9E),
                codeBg = Color(0xFF1A1A1A),
                divider = Color(0xFF2C2C2C)
            )
            ReaderThemeOption.SYSTEM -> ReaderPalette(
                background = defaultScheme.background,
                surface = defaultScheme.surfaceContainerHigh,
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
                            .width(40.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(palette.secondaryText.copy(alpha = 0.35f))
                    )
                }
            }

            // Floating Pill Top Reader Bar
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
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Text(
                            text = "${clip.readingMinutes} min • ${(liveProgress * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondaryText,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                    if (isSpeaking) {
                        Surface(
                            shape = CircleShape,
                            color = palette.background,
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
                            imageVector = if (isSpeaking) Icons.Filled.Stop else Icons.Outlined.VolumeUp,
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
                            imageVector = Icons.Outlined.TextFields,
                            contentDescription = "Typography & theme",
                            tint = palette.onBackground,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = { showMoreSheet = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "More actions",
                            tint = palette.onBackground,
                            modifier = Modifier.size(19.dp)
                        )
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
                if (showHeroThumb && activeThumb != null) {
                    val heroSrc = activeThumb
                    var heroFailed by remember(heroSrc) { mutableStateOf(false) }
                    if (!heroFailed) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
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
                            if (readerVisualMedia.size > 1) {
                                Surface(
                                    shape = CircleShape,
                                    color = palette.onBackground.copy(alpha = 0.78f),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        text = "1 / ${readerVisualMedia.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.background,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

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
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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



                // Summary callout
                if (!clip.summary.isNullOrBlank()) {
                    val isFallbackNotice = clip.summary.startsWith("Preview unavailable.") ||
                        clip.summary == "Fetching article in background…" ||
                        clip.clipStatus.equals("failed", ignoreCase = true) ||
                        clip.clipStatus.equals("partial", ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(18.dp),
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
                    highlightPrefill = ""
                    showHighlightDialog = true
                },
                onEditTags = { showEditTagsDialog = true },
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

    if (showMoreSheet) {
        ReaderMoreSheet(
            clip = clip,
            isTrashed = isTrashed,
            hasLists = clipperSettings.lists.isNotEmpty(),
            hasVisualMedia = readerVisualMedia.isNotEmpty(),
            isGitHubRepo = isGitHubRepo,
            isEnrichingAi = isEnrichingAi,
            isRefreshing = isRefreshing,
            isCapturingScreenshot = isCapturingScreenshot,
            isCheckingWayback = isCheckingWayback,
            isEnrichingGitHub = isEnrichingGitHub,
            onDismiss = { showMoreSheet = false },
            onAskEmre = {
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
            },
            onAiEnrich = {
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
                                Toast.makeText(context, "AI enrichment: ${outcome.reason}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            },
            onNote = { showNoteDialog = true },
            onEditLists = { showListsDialog = true },
            onEditTags = { showEditTagsDialog = true },
            onToggleArchive = {
                scope.launch(Dispatchers.IO) { WebClipperEngine.toggleArchive(context, clip.file) }
                onUpdated()
            },
            onRefresh = {
                val url = clip.url ?: return@ReaderMoreSheet
                if (!isRefreshing) {
                    isRefreshing = true
                    scope.launch {
                        val res = WebClipperEngine.clipUrl(
                            context = context,
                            url = url,
                            fallbackTitle = clip.title,
                            existingFileOverride = clip.file,
                            forceRefresh = true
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
            },
            onScreenshot = {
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
            },
            onOpenVisualStack = onOpenVisualStack,
            onOpenOriginal = ::openExternalUrl,
            onOpenOfflineArchive = { archivePath ->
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
            },
            onCheckWayback = { url ->
                if (!isCheckingWayback) {
                    isCheckingWayback = true
                    scope.launch {
                        waybackResult = WebClipperEngine.lookupWaybackSnapshot(url)
                        isCheckingWayback = false
                    }
                }
            },
            onEnrichGitHub = {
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
            },
            onRestore = { onRestoreFromTrash(clip) },
            onDeleteForever = { onDeleteForever(clip) },
            onMoveToTrash = { onMoveToTrash(clip) }
        )
    }

    if (showTypographySheet) {
        ReaderAppearanceSheet(
            readerPrefs = readerPrefs,
            onUpdatePrefs = { update ->
                WebClipperEngine.updateReaderTypographyPrefs(context, update)
            },
            onDismiss = { showTypographySheet = false }
        )
    }

    if (showHighlightDialog) {
        AddHighlightDialog(
            initialText = highlightPrefill,
            onDismiss = { showHighlightDialog = false },
            onSave = { passage, note, tone ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        WebClipperEngine.addHighlight(context, clip.file, passage, note = note, color = tone)
                    }
                    bodyMarkdown = withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) }
                    Toast.makeText(context, "Highlight saved", Toast.LENGTH_SHORT).show()
                    onUpdated()
                }
            }
        )
    }

    if (showNoteDialog) {
        PersonalNoteDialog(
            initialNote = BookmarkParsers.extractPersonalNoteText(bodyMarkdown),
            onDismiss = { showNoteDialog = false },
            onSave = { savedNote ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        WebClipperEngine.updatePersonalNote(context, clip.file, savedNote)
                    }
                    bodyMarkdown = withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) }
                    Toast.makeText(context, "Note saved", Toast.LENGTH_SHORT).show()
                    onUpdated()
                }
            }
        )
    }

    if (showListsDialog) {
        AssignBookmarkListsDialog(
            lists = clipperSettings.lists,
            initialSelectedIds = clip.listIds.toSet(),
            onDismiss = { showListsDialog = false },
            onSave = { selected ->
                scope.launch(Dispatchers.IO) {
                    WebClipperEngine.setClipLists(context, clip.file, selected)
                }
                onUpdated()
            }
        )
    }

    if (showEditTagsDialog) {
        EditBookmarkTagsDialog(
            initialTags = clip.tags,
            onDismiss = { showEditTagsDialog = false },
            onSave = { updatedTags ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        WebClipperEngine.updateTags(context, clip.file, updatedTags)
                    }
                    Toast.makeText(context, "Bookmark updated", Toast.LENGTH_SHORT).show()
                    onUpdated()
                }
            }
        )
    }

    waybackResult?.let { wbRes ->
        WaybackResultDialog(
            result = wbRes,
            onDismiss = { waybackResult = null },
            onOpenUrl = ::openExternalUrl
        )
    }
}

package com.amresalehin.emre.browser.downloader

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.amresalehin.emre.core.ui.LocalEmreDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emre.core.preferences.DownloaderPreferencesManager
import com.amresalehin.emre.core.preferences.DownloaderResultsSettingsSnapshot
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.amresalehin.emre.core.preferences.DownloaderSubfolderMode
import com.amresalehin.emre.core.preferences.DownloaderVideoQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import java.util.Locale
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material3.ExperimentalMaterial3Api
import com.amresalehin.emre.core.media.BrowserSearchEngine
import com.amresalehin.emre.core.media.DeliveryProtocol
import com.amresalehin.emre.core.media.LiveStatus
import com.amresalehin.emre.core.media.MediaClassifier
import com.amresalehin.emre.core.media.MediaKind
import com.amresalehin.emre.core.media.formatDuration
import com.amresalehin.emre.core.storage.AppStorageCleanupManager
import com.amresalehin.emre.core.network.OkHttpDownloader
import com.amresalehin.emre.core.storage.StorageCleanupCategory
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.gallery.albums.CollectionTile
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior

/**
 * Recognized media platforms with custom brand color and iconography.
 */
enum class DetectedPlatform(
    val title: String,
    val icon: ImageVector,
    val badgeColor: Color,
    val onBadgeColor: Color,
    val description: String,
    val defaultUrl: String
) {
    YOUTUBE("YouTube", Icons.Default.PlayCircle, Color(0xFF202020), Color.White, "Videos, Shorts & Audio", "https://youtube.com"),
    INSTAGRAM("Instagram", Icons.Default.CameraAlt, Color(0xFF2C2C2C), Color.White, "Reels, Posts & Stories", "https://instagram.com"),
    TIKTOK("TikTok", Icons.Default.Audiotrack, Color(0xFF181818), Color.White, "No-watermark Clips", "https://tiktok.com"),
    TWITTER("X / Twitter", Icons.Default.AlternateEmail, Color(0xFF242424), Color.White, "Videos, GIFs & Media", "https://x.com"),
    REDDIT("Reddit", Icons.Default.Forum, Color(0xFF303030), Color.White, "Posts & Video Clips", "https://reddit.com"),
    PINTEREST("Pinterest", Icons.Default.PushPin, Color(0xFF282828), Color.White, "Full-res Pins & Boards", "https://pinterest.com"),
    FACEBOOK("Facebook", Icons.Default.VideoLibrary, Color(0xFF222222), Color.White, "Public Reels & Videos", "https://facebook.com"),
    DIRECT_MEDIA("Direct Media", Icons.Default.Download, Color(0xFF383838), Color.White, "Raw MP4, WEBM or JPG", ""),
    GENERIC_WEB("Any Website", Icons.Default.Language, Color(0xFF444444), Color.White, "Deep Scrape All Media", "")
}

fun detectPlatform(url: String): DetectedPlatform {
    val lower = url.trim().lowercase(Locale.ROOT)
    return when {
        lower.contains("youtube.com") || lower.contains("youtu.be") -> DetectedPlatform.YOUTUBE
        lower.contains("instagram.com") -> DetectedPlatform.INSTAGRAM
        lower.contains("tiktok.com") -> DetectedPlatform.TIKTOK
        lower.contains("twitter.com") || lower.contains("x.com") -> DetectedPlatform.TWITTER
        lower.contains("reddit.com") || lower.contains("redd.it") -> DetectedPlatform.REDDIT
        lower.contains("pinterest.com") || lower.contains("pin.it") -> DetectedPlatform.PINTEREST
        lower.contains("facebook.com") || lower.contains("fb.watch") -> DetectedPlatform.FACEBOOK
        lower.endsWith(".mp4") || lower.endsWith(".webm") || lower.endsWith(".m3u8") ||
                lower.endsWith(".mpd") || lower.endsWith(".jpg") || lower.endsWith(".png") ||
                lower.endsWith(".gif") || lower.endsWith(".webp") || lower.endsWith(".mp3") -> DetectedPlatform.DIRECT_MEDIA
        else -> DetectedPlatform.GENERIC_WEB
    }
}

/**
 * Normalizes a downloader search-bar value into a navigable web URL.
 * Blank input is kept blank so callers can decide whether to open the browser home.
 */
fun normalizeDownloaderTargetUrl(target: String): String {
    val trimmed = target.trim()
    if (trimmed.isBlank()) return ""
    return if (
        trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "https://$trimmed"
    }
}

/**
 * Minimal Emre-style Search & URL Fetch Page for the Media Downloader.
 * Clean monochromatic URL input with a compact list of recently visited sites.
 */
data class DownloaderPill(
    val domain: String,
    val name: String,
    val url: String,
    val explicitFaviconUrl: String? = null
) {
    val faviconUrl: String
        get() = explicitFaviconUrl ?: "https://www.google.com/s2/favicons?domain=${domain.removePrefix("www.")}&sz=64"

    val initial: String
        get() = name.firstOrNull()?.uppercaseChar()?.toString() ?: "W"
}

/**
 * Compact favicon for Inbox history rows. Keep a letter fallback visible while
 * loading and when the remote favicon cannot be retrieved.
 */
@Composable
private fun InboxSearchFavicon(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val host = remember(url) {
        runCatching {
            URL(normalizeDownloaderTargetUrl(url)).host.removePrefix("www.").lowercase(Locale.ROOT)
        }.getOrDefault("")
    }
    val faviconUrl = remember(host) {
        if (host.isBlank() || host.any { it.isWhitespace() || it in "/?#@" }) "" 
        else "https://www.google.com/s2/favicons?domain=$host&sz=96"
    }
    var loaded by remember(faviconUrl) { mutableStateOf(false) }
    var failed by remember(faviconUrl) { mutableStateOf(faviconUrl.isBlank()) }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center
    ) {
        // Show fallback initial only when no favicon is available or loading failed.
        if (failed) {
            Text(
                text = host.firstOrNull()?.uppercaseChar()?.toString() ?: "W",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (!failed && faviconUrl.isNotBlank()) {
            AsyncImage(
                model = remember(faviconUrl, context) {
                    ImageRequest.Builder(context)
                        .data(faviconUrl)
                        .crossfade(false)
                        .listener(
                            onSuccess = { _, _ ->
                                loaded = true
                                failed = false
                            },
                            onError = { _, _ ->
                                loaded = false
                                failed = true
                            }
                        )
                        .build()
                },
                contentDescription = "$host favicon",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(5.dp)
            )
        }
    }
}

@Composable
fun DownloaderSearchMainPage(
    onFetchUrl: (String) -> Unit,
    onOpenBrowser: ((String) -> Unit)? = null,
    onViewSavedLibrary: () -> Unit,
    onOpenActivity: () -> Unit = {},
    onOpenMedia: ((DownloadActivityItem) -> Unit)? = null,
    onOpenSearchHistory: () -> Unit = {},
    onBack: () -> Unit = {},
    activeDownloadsCount: Int = 0,
    savedStacksCount: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val inboxSearchHistory = remember { com.amresalehin.emre.browser.downloader.MediaInboxSearchHistory(context) }
    val recentInboxSearches by inboxSearchHistory.recentSearches.collectAsState(initial = emptyList())
    val downloaderPrefs = remember { DownloaderPreferencesManager(context) }
    var showDownloaderSettings by remember { mutableStateOf(false) }
    val activities by DownloadActivityManager.activities.collectAsState()
    LaunchedEffect(Unit) {
        DownloadActivityManager.initialize(context)
        DownloadActivityManager.syncWithInboxRepository()
    }
    var urlInput by rememberSaveable { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    fun submitSearch(target: String) {
        val trimmed = target.trim()
        if (trimmed.isBlank()) return
        keyboardController?.hide()
        focusManager.clearFocus()
        val normalized = normalizeDownloaderTargetUrl(trimmed)
        // Persist before switching screens so the home composable cannot cancel the history write.
        scope.launch {
            runCatching { inboxSearchHistory.recordSearch(normalized) }
            onFetchUrl(normalized)
        }
    }

    var showCleanConfirmDialog by remember { mutableStateOf(false) }
    var isCleaningInbox by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .verticalScroll(scrollState)
            .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp)
            .testTag("downloader_search_main_page"),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(16.dp)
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
                .testTag("downloader_main_search_card")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("downloader_main_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (urlInput.isEmpty()) {
                        Text(
                            text = "Paste link or enter URL",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Go
                        ),
                        keyboardActions = KeyboardActions(
                            onGo = {
                                if (urlInput.isNotBlank()) submitSearch(urlInput)
                            }
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focusState ->
                                isSearchFocused = focusState.isFocused
                            }
                            .testTag("downloader_main_url_input")
                    )
                }

                AnimatedContent(
                    targetState = urlInput.isNotBlank(),
                    transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(150)) },
                    label = "search_bar_actions"
                ) { hasQuery ->
                    if (hasQuery) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            IconButton(
                                onClick = { urlInput = "" },
                                modifier = Modifier
                                    .size(32.dp)
                                    .testTag("downloader_clear_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp)
                                )
                            }

                            if (onOpenBrowser != null) {
                                IconButton(
                                    onClick = {
                                        onOpenBrowser(normalizeDownloaderTargetUrl(urlInput))
                                    },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("downloader_home_open_browser_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = "Open in browser",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = { submitSearch(urlInput) },
                                modifier = Modifier
                                    .size(34.dp)
                                    .testTag("downloader_action_download_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowDownward,
                                    contentDescription = "Download media from URL",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    } else {
                        IconButton(
                            onClick = {
                                val clipText = clipboardManager.getText()?.text?.trim().orEmpty()
                                if (clipText.isNotBlank()) {
                                    urlInput = clipText
                                    submitSearch(clipText)
                                }
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("downloader_paste_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentPaste,
                                contentDescription = "Paste from clipboard and fetch",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("downloader_home_quick_actions"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CollectionTile(
                    title = "Activity",
                    count = if (activities.size == 1) "1 download" else "${activities.size} downloads",
                    icon = Icons.Default.Download,
                    onClick = onOpenActivity,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("downloader_home_activity_btn")
                )
                CollectionTile(
                    title = "History",
                    count = if (recentInboxSearches.size == 1) "1 search" else "${recentInboxSearches.size} searches",
                    icon = Icons.Default.History,
                    onClick = onOpenSearchHistory,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("downloader_history_button")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CollectionTile(
                    title = "Saved",
                    count = "$savedStacksCount saved",
                    icon = Icons.Outlined.Folder,
                    onClick = onViewSavedLibrary,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("downloader_home_saved_btn")
                )
                CollectionTile(
                    title = "Clean",
                    count = if (isCleaningInbox) "Cleaning…" else "Cache & history",
                    icon = Icons.Default.DeleteSweep,
                    onClick = { if (!isCleaningInbox) showCleanConfirmDialog = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("downloader_home_clean_btn")
                )
            }
        }

        if (showCleanConfirmDialog) {
            AlertDialog(
                onDismissRequest = { if (!isCleaningInbox) showCleanConfirmDialog = false },
                title = { Text("Clear Downloads") },
                text = {
                    Text("Clear Inbox search history, finished download activity, and in-app browser cache? Your saved media files will not be deleted.")
                },
                confirmButton = {
                    TextButton(
                        enabled = !isCleaningInbox,
                        onClick = {
                            isCleaningInbox = true
                            scope.launch {
                                runCatching { inboxSearchHistory.clear() }
                                runCatching { DownloadActivityManager.clearFinished() }
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        AppStorageCleanupManager.clearCategory(
                                            context,
                                            StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY
                                        )
                                    }
                                }
                                isCleaningInbox = false
                                showCleanConfirmDialog = false
                                Toast.makeText(context, "Downloads cache and history cleared", Toast.LENGTH_SHORT).show()
                            }
                        }
                    ) {
                        Text("Clean")
                    }
                },
                dismissButton = {
                    TextButton(
                        enabled = !isCleaningInbox,
                        onClick = { showCleanConfirmDialog = false }
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        // Keep the homepage compact; the full search history remains available on demand.
        if (recentInboxSearches.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("downloader_recent_searches")
            ) {
                Text(
                    text = "Recent searches",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                recentInboxSearches.take(5).forEachIndexed { index, query ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                urlInput = query
                                submitSearch(query)
                            }
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 4.dp, vertical = 8.dp)
                            .testTag("downloader_recent_row_$index"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        InboxSearchFavicon(url = query, modifier = Modifier.size(36.dp))
                        Text(
                            text = query,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(40.dp)
                                .padding(9.dp)
                        )
                    }
                    if (index < minOf(recentInboxSearches.size, 5) - 1) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 52.dp)
                                .height(1.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        )
                    }
                }

            }
        }

        // Reuse the established Activity preview with thumbnail and status overlays.
        if (activities.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("downloader_recent_activity_section")
            ) {
                Text(
                    text = "Recent Activities",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                ActivityPreviewCard(
                    activities = activities,
                    onOpenActivity = onOpenActivity,
                    onOpenMedia = onOpenMedia,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("downloader_recent_activity")
                )
            }
        }

    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloaderSearchHistoryPage(
    onBack: () -> Unit,
    onOpenSearch: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val history = remember { MediaInboxSearchHistory(context) }
    val recentSearches by history.recentSearches.collectAsState(initial = emptyList())
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val keyboardController = LocalSoftwareKeyboardController.current

    val filteredSearches = remember(recentSearches, searchQuery) {
        if (searchQuery.isBlank()) recentSearches
        else recentSearches.filter { it.contains(searchQuery.trim(), ignoreCase = true) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize().testTag("downloader_search_history_page"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        onClick = onBack,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        tonalElevation = 6.dp,
                        shadowElevation = 8.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.size(44.dp).testTag("search_history_back_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 4.dp,
                        shadowElevation = 8.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .testTag("search_history_search_bar")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Search history...",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = {
                                        keyboardController?.hide()
                                    }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("search_history_search_input")
                                )
                            }
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier
                                        .size(38.dp)
                                        .testTag("search_history_clear_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Clear search",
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
    ) { innerPadding ->
        if (filteredSearches.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .testTag("search_history_empty_state"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (recentSearches.isEmpty()) "No recent searches" else "No matching searches",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val histHaptic = LocalHapticFeedback.current
            val histPullState = rememberPullToRefreshState()
            var isRefreshingHist by remember { mutableStateOf(false) }
            val histRefreshScope = rememberCoroutineScope()
            PullToRefreshBox(
                isRefreshing = isRefreshingHist,
                onRefresh = {
                    histHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    histRefreshScope.launch {
                        isRefreshingHist = true
                        kotlinx.coroutines.delay(300L)
                        isRefreshingHist = false
                    }
                },
                modifier = Modifier.fillMaxSize(),
                state = histPullState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = histPullState,
                        isRefreshing = isRefreshingHist,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = innerPadding.calculateTopPadding())
                    )
                }
            ) {
            LazyColumn(
                flingBehavior = rememberGalleryFlingBehavior(),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("search_history_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    bottom = innerPadding.calculateBottomPadding() + 8.dp
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(filteredSearches, key = { index, query -> "$index:$query" }) { index, query ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onOpenSearch(query) }
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 4.dp, vertical = 8.dp)
                            .testTag("search_history_row_$index"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        InboxSearchFavicon(url = query, modifier = Modifier.size(36.dp))
                        Text(
                            text = query,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (index < filteredSearches.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 52.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        )
                    }
                }
            }
            }
        }
    }
}

/**
 * Saved Preview Section matching the layout of image_1d9653bc.png:
 * - Rounded card container with cloud download icon, "Saved" bold title, and "See All >" button
 * - Horizontal scroll of real stacked media cards with colored layer effect
 * - Item count badge on top-right of image, bold title, formatted timestamp
 * - Centered indicator dots below cards
 */
@Composable
fun SavedPreviewSection(
    stacks: List<MediaInboxStack>,
    onViewSavedLibrary: () -> Unit,
    onSelectStack: (MediaInboxStack) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalEmreDarkTheme.current
    val listState = rememberLazyListState()
    val containerShape = RoundedCornerShape(24.dp)

    Surface(
        shape = containerShape,
        color = if (isDark) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.65f else 0.75f)
        ),
        modifier = modifier
            .shadow(
                elevation = 6.dp,
                shape = containerShape,
                ambientColor = if (isDark) Color.Black.copy(alpha = 0.5f) else Color.Black.copy(alpha = 0.12f),
                spotColor = if (isDark) Color.Black.copy(alpha = 0.65f) else Color.Black.copy(alpha = 0.18f)
            )
            .testTag("downloader_saved_preview_section")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp, bottom = 14.dp, start = 18.dp, end = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            val displayStacks = remember(stacks) { stacks.take(5) }
            if (displayStacks.isNotEmpty()) {
                // Horizontal list of stacked preview cards (bounded to max 5 items to avoid unlimited horizontal scrolling)
                LazyRow(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("saved_preview_cards_row"),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 6.dp)
                ) {
                    itemsIndexed(displayStacks, key = { _, item -> item.id }) { index, stack ->
                        SavedStackPreviewCard(
                            stack = stack,
                            accentIndex = index,
                            onClick = { onSelectStack(stack) }
                        )
                    }
                }
            } else {
                // Clean empty state with no text or explanation matching image_6118052c.png
                val placeholderColor = if (isDark) {
                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
                val placeholderSubColor = if (isDark) {
                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.35f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 8.dp)
                        .clickable(onClick = onViewSavedLibrary)
                        .testTag("saved_empty_state_container"),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    repeat(2) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            // Rounded thumbnail placeholder
                            Box(
                                modifier = Modifier
                                    .size(width = 86.dp, height = 52.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(placeholderColor)
                            )

                            // Title & subtitle line placeholders
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.72f)
                                        .height(11.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(placeholderColor)
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.44f)
                                        .height(9.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(placeholderSubColor)
                                )
                            }
                        }
                    }
                }
            }

            if (stacks.size > 5) {
                TextButton(
                    onClick = onViewSavedLibrary,
                    modifier = Modifier
                        .align(Alignment.End)
                        .testTag("downloader_saved_see_all_btn")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "See all",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Individual Saved Stack Preview Card:
 * - Stacked layered cards effect behind the main card with pastel accents
 * - Rounded cover image with item count badge
 * - Stack title and formatted timestamp
 */
@Composable
fun SavedStackPreviewCard(
    stack: MediaInboxStack,
    accentIndex: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalEmreDarkTheme.current
    val layer1Color = MaterialTheme.colorScheme.surfaceContainerHigh
    val layer2Color = MaterialTheme.colorScheme.surfaceContainerHighest
    val layer1Border = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.55f else 0.65f)
    val layer2Border = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.45f else 0.55f)

    val cardWidth = 176.dp
    val cardHeight = 210.dp
    val cardShape = RoundedCornerShape(20.dp)

    Box(
        modifier = modifier
            .width(cardWidth + 12.dp)
            .height(cardHeight + 12.dp)
            .clickable(onClick = onClick)
            .testTag("saved_preview_stack_${stack.id}")
    ) {
        // Layer 2 (Backmost stacked card)
        Box(
            modifier = Modifier
                .offset(x = 10.dp, y = 10.dp)
                .width(cardWidth)
                .height(cardHeight)
                .background(layer2Color, shape = cardShape)
                .border(1.dp, layer2Border, shape = cardShape)
        )

        // Layer 1 (Middle stacked card)
        Box(
            modifier = Modifier
                .offset(x = 5.dp, y = 5.dp)
                .width(cardWidth)
                .height(cardHeight)
                .background(layer1Color, shape = cardShape)
                .border(1.dp, layer1Border, shape = cardShape)
        )

        // Front Main Card
        Surface(
            modifier = Modifier
                .width(cardWidth)
                .height(cardHeight),
            shape = cardShape,
            color = if (isDark) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            shadowElevation = if (isDark) 1.dp else 4.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp)
            ) {
                // Thumbnail Box with item count badge
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(116.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                ) {
                    val context = LocalContext.current
                    val coverItem = stack.items.firstOrNull {
                        resolveMediaInboxThumbnailCandidates(it).isNotEmpty()
                    } ?: stack.items.firstOrNull()
                    val imageCandidates = remember(coverItem) {
                        coverItem?.let(::resolveMediaInboxThumbnailCandidates).orEmpty()
                    }
                    var imageCandidateIndex by remember(coverItem?.id, imageCandidates) {
                        mutableIntStateOf(0)
                    }
                    var imageFailed by remember(coverItem?.id, imageCandidates) {
                        mutableStateOf(false)
                    }
                    val requestIndex = imageCandidateIndex
                    val imageRequest = remember(context, imageCandidates, requestIndex) {
                        imageCandidates.getOrNull(requestIndex)?.let { imageUrl ->
                            ImageRequest.Builder(context)
                                .data(imageUrl)
                                .crossfade(true)
                                .listener(
                                    onError = { _, _ ->
                                        if (imageCandidateIndex == requestIndex) {
                                            if (requestIndex < imageCandidates.lastIndex) {
                                                imageCandidateIndex = requestIndex + 1
                                            } else {
                                                imageFailed = true
                                            }
                                        }
                                    }
                                )
                                .build()
                        }
                    }

                    if (imageRequest != null && !imageFailed) {
                        AsyncImage(
                            model = imageRequest,
                            contentDescription = stack.title,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.size(36.dp)
                            )
                        }
                    }

                    // Count Badge in top-right (e.g. 16, 24, 8)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color.Black.copy(alpha = 0.72f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .testTag("saved_preview_count_badge")
                    ) {
                        Text(
                            text = "${stack.items.size}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Title
                Text(
                    text = stack.title.ifBlank { "Saved Collection" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    softWrap = false,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 4.dp).basicMarquee(iterations = Int.MAX_VALUE)
                )

                Spacer(Modifier.height(2.dp))

                // Formatted Date & Time (e.g. Nov 04, 2026 • 9:02 AM)
                val dateFormatted = remember(stack.timestampMillis) {
                    try {
                        val sdf = java.text.SimpleDateFormat("MMM dd, yyyy • h:mm a", java.util.Locale.getDefault())
                        sdf.format(java.util.Date(stack.timestampMillis))
                    } catch (e: Exception) {
                        ""
                    }
                }
                Text(
                    text = dateFormatted,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 4.dp).basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
        }
    }
}

/**
 * Dedicated Downloader Page that opens when the user enters or pastes a URL and chooses "Fetch".
 * Executes deep multi-provider extraction, displays real-time progress, filter chips,
 * staggered result cards, and sticky bottom download control.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloaderResultsPage(
    targetUrl: String,
    onBack: () -> Unit,
    onOpenBrowser: ((String) -> Unit)? = null,
    showBrowserActions: Boolean = true,
    applyStatusBarsPadding: Boolean = true,
    onDownloadComplete: (Int) -> Unit,
    onViewSavedLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dualExtractor = remember { DualMediaExtractor(context) }

    DisposableEffect(Unit) {
        onDispose {
            dualExtractor.cleanup()
        }
    }

    val extractorState by dualExtractor.state.collectAsState()

    // Active URL & Editing State
    var activeUrl by remember(targetUrl) { mutableStateOf(targetUrl) }
    var resetKey by remember(targetUrl) { mutableIntStateOf(0) }
    var isEditingUrl by remember { mutableStateOf(false) }
    val cleanDisplayUrl = remember(activeUrl) {
        activeUrl.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
    }
    var urlTextFieldValue by remember(cleanDisplayUrl) {
        mutableStateOf(
            TextFieldValue(
                text = cleanDisplayUrl,
                selection = TextRange(cleanDisplayUrl.length)
            )
        )
    }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(isEditingUrl) {
        if (isEditingUrl) {
            urlTextFieldValue = TextFieldValue(
                text = cleanDisplayUrl,
                selection = TextRange(cleanDisplayUrl.length)
            )
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    val downloaderPrefs = remember { DownloaderPreferencesManager(context) }
    val initialResultsSettings = remember(context) {
        DownloaderResultsSettingsSnapshot(
            videoQualityCap = DownloaderPreferencesManager.getVideoQualityCapSync(context),
            audioOnlyMode = DownloaderPreferencesManager.isAudioOnlySync(context),
            searchEngine = DownloaderPreferencesManager.getSearchEngineSync(context)
        )
    }
    val resultsSettings by downloaderPrefs.resultsSettings.collectAsState(initial = initialResultsSettings)
    val searchEnginePref = resultsSettings.searchEngine

    var browserMenuExpanded by remember { mutableStateOf(false) }
    var showDownloaderSettings by remember { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current

    // Trigger extraction on mount or URL change
    LaunchedEffect(activeUrl) {
        if (activeUrl.isNotBlank()) {
            resetKey++
            DownloaderSession.startSession(activeUrl)
            dualExtractor.extract(activeUrl, scope)
        }
    }

    fun performFetch(target: String) {
        val trimmed = target.trim()
        if (trimmed.isNotBlank()) {
            val sanitized = MediaClassifier.sanitizeUrl(trimmed)
            if (sanitized != activeUrl) {
                activeUrl = sanitized
            } else {
                resetKey++
                DownloaderSession.startSession(sanitized)
                dualExtractor.extract(sanitized, scope)
            }
        }
        isEditingUrl = false
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun performOpenInBrowser(target: String) {
        val trimmed = target.trim()
        if (trimmed.isNotBlank()) {
            val destinationUrl = MediaClassifier.formatQueryOrUrl(trimmed, searchEnginePref)
            isEditingUrl = false
            focusManager.clearFocus()
            keyboardController?.hide()
            if (onOpenBrowser != null) {
                onOpenBrowser(destinationUrl)
            } else {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(destinationUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }
            }
        }
    }

    fun performOpenInExternalBrowser(target: String) {
        val trimmed = target.trim()
        if (trimmed.isNotBlank()) {
            val destinationUrl = MediaClassifier.formatQueryOrUrl(trimmed, searchEnginePref)
            isEditingUrl = false
            focusManager.clearFocus()
            keyboardController?.hide()
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(destinationUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }

    fun performShareUrl(target: String) {
        val trimmed = target.trim()
        if (trimmed.isNotBlank()) {
            val destinationUrl = MediaClassifier.formatQueryOrUrl(trimmed, searchEnginePref)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, destinationUrl)
            }
            runCatching {
                context.startActivity(
                    Intent.createChooser(shareIntent, "Share URL").apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }

    val sessionItems by DownloaderSession.discoveredItems.collectAsState()
    val allScrapedItems = remember(extractorState.items, sessionItems) {
        MediaClassifier.deduplicateScrapedItems(extractorState.items + sessionItems)
    }

    BackHandler(enabled = isEditingUrl) {
        isEditingUrl = false
        urlTextFieldValue = TextFieldValue(cleanDisplayUrl, selection = TextRange(cleanDisplayUrl.length))
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = modifier.fillMaxSize().testTag("downloader_results_page")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Top Browser Bar: Single rounded horizontal bar with navigation and address
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = if (applyStatusBarsPadding) 8.dp else 2.dp,
                        bottom = 8.dp
                    )
            ) {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.85f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("downloader_top_browser_bar")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Back Button
                        IconButton(
                            onClick = {
                                if (isEditingUrl) {
                                    isEditingUrl = false
                                    urlTextFieldValue = TextFieldValue(cleanDisplayUrl, selection = TextRange(cleanDisplayUrl.length))
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                } else {
                                    onBack()
                                }
                            },
                            modifier = Modifier.size(40.dp).testTag("downloader_results_back_btn")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        // Web Address Area: Tappable to edit, sets cursor to the end of typed text
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    if (!isEditingUrl) {
                                        urlTextFieldValue = TextFieldValue(
                                            text = cleanDisplayUrl,
                                            selection = TextRange(cleanDisplayUrl.length)
                                        )
                                        isEditingUrl = true
                                    }
                                }
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (!isEditingUrl) {
                                Text(
                                    text = cleanDisplayUrl.ifBlank { "Paste link or enter URL..." },
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.fillMaxWidth().testTag("downloader_results_address_display").basicMarquee(iterations = Int.MAX_VALUE),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            } else {
                                BasicTextField(
                                    value = urlTextFieldValue,
                                    onValueChange = { urlTextFieldValue = it },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Uri,
                                        imeAction = ImeAction.Go
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onGo = {
                                            performFetch(urlTextFieldValue.text)
                                        }
                                    ),
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 15.sp
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester)
                                        .testTag("downloader_results_url_input")
                                )
                            }
                        }

                        // Trailing Controls:
                        // When editing/focused: show Clear, Open in Live Browser, AND Fetch button so user can fetch new sites or launch browser
                        if (isEditingUrl) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                // 1. Clear / Cancel Button
                                IconButton(
                                    onClick = {
                                        if (urlTextFieldValue.text.isNotEmpty()) {
                                            urlTextFieldValue = TextFieldValue("", selection = TextRange(0))
                                        } else {
                                            isEditingUrl = false
                                            urlTextFieldValue = TextFieldValue(cleanDisplayUrl, selection = TextRange(cleanDisplayUrl.length))
                                            focusManager.clearFocus()
                                            keyboardController?.hide()
                                        }
                                    },
                                    modifier = Modifier.size(34.dp).testTag("downloader_clear_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = if (urlTextFieldValue.text.isNotEmpty()) "Clear text" else "Cancel editing",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                if (showBrowserActions) {
                                    IconButton(
                                        onClick = {
                                            val target = urlTextFieldValue.text.ifBlank { activeUrl }
                                            performOpenInBrowser(target)
                                        },
                                        modifier = Modifier.size(34.dp).testTag("downloader_action_browse_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                            contentDescription = "Open in browser",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }

                                // 3. Fetch / Scrape new site directly on this page
                                Surface(
                                    onClick = {
                                        val target = urlTextFieldValue.text.ifBlank { activeUrl }
                                        performFetch(target)
                                    },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(32.dp).testTag("downloader_action_fetch_btn")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                            contentDescription = "Fetch media",
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                // When not editing: Progress indicator morphs into Reload button once scraping finishes
                                if (extractorState.isRunning) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .testTag("downloader_progress_indicator"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                } else {
                                    IconButton(
                                        onClick = {
                                            resetKey++
                                            dualExtractor.extract(activeUrl, scope)
                                        },
                                        modifier = Modifier.size(36.dp).testTag("downloader_refresh_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Refresh,
                                            contentDescription = "Reload",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                // Three-dot Overflow Menu in Top Bar Right Corner
                                Box {
                                    IconButton(
                                        onClick = { browserMenuExpanded = true },
                                        modifier = Modifier
                                            .size(40.dp)
                                            .testTag("downloader_browser_menu_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.MoreVert,
                                            contentDescription = "More browser options",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }

                                    DropdownMenu(
                                        expanded = browserMenuExpanded,
                                        onDismissRequest = { browserMenuExpanded = false },
                                        modifier = Modifier.testTag("downloader_browser_dropdown_menu")
                                    ) {
                                        if (showBrowserActions) {
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        if (onOpenBrowser != null) "Open in browser" else "Open in external browser"
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = if (onOpenBrowser != null) Icons.Default.TravelExplore else Icons.AutoMirrored.Filled.OpenInNew,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                },
                                                onClick = {
                                                    browserMenuExpanded = false
                                                    performOpenInBrowser(activeUrl)
                                                },
                                                modifier = Modifier.testTag("downloader_menu_open_browser")
                                            )
                                        }

                                        if (showBrowserActions && onOpenBrowser != null) {
                                            DropdownMenuItem(
                                                text = { Text("Open externally") },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                },
                                                onClick = {
                                                    browserMenuExpanded = false
                                                    performOpenInExternalBrowser(activeUrl)
                                                },
                                                modifier = Modifier.testTag("downloader_menu_open_external")
                                            )
                                        }

                                        DropdownMenuItem(
                                            text = { Text("Copy URL") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.ContentCopy,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            },
                                            onClick = {
                                                browserMenuExpanded = false
                                                val targetUrl = MediaClassifier.formatQueryOrUrl(activeUrl, searchEnginePref)
                                                clipboardManager.setText(AnnotatedString(targetUrl))
                                                Toast.makeText(context, "URL copied", Toast.LENGTH_SHORT).show()
                                            },
                                            modifier = Modifier.testTag("downloader_menu_copy_url")
                                        )

                                        DropdownMenuItem(
                                            text = { Text("Share URL") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Outlined.Share,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            },
                                            onClick = {
                                                browserMenuExpanded = false
                                                performShareUrl(activeUrl)
                                            },
                                            modifier = Modifier.testTag("downloader_menu_share_url")
                                        )

                                        HorizontalDivider()

                                        DropdownMenuItem(
                                            text = { Text("Reload & scan") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Outlined.Refresh,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            },
                                            onClick = {
                                                browserMenuExpanded = false
                                                resetKey++
                                                dualExtractor.extract(activeUrl, scope)
                                            },
                                            modifier = Modifier.testTag("downloader_menu_reload")
                                        )

                                        DropdownMenuItem(
                                            text = { Text("Saved library") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Outlined.Folder,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            },
                                            onClick = {
                                                browserMenuExpanded = false
                                                onViewSavedLibrary()
                                            },
                                            modifier = Modifier.testTag("downloader_menu_saved_library")
                                        )

                                        DropdownMenuItem(
                                            text = { Text("Downloader settings") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Outlined.Settings,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            },
                                            onClick = {
                                                browserMenuExpanded = false
                                                showDownloaderSettings = true
                                            },
                                            modifier = Modifier.testTag("downloader_menu_settings")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            DownloaderResultsContent(
                items = allScrapedItems,
                sourceUrl = activeUrl,
                pageTitle = extractorState.pageTitle,
                sourceDomain = extractorState.domain,
                isExtracting = extractorState.isRunning,
                statusMessage = extractorState.statusMessage,
                errorMessage = extractorState.errorMessage,
                resetKey = resetKey,
                showDownloaderSettings = showDownloaderSettings,
                onShowDownloaderSettingsChange = { showDownloaderSettings = it },
                onOpenBrowser = onOpenBrowser,
                onDownloadComplete = onDownloadComplete,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        }
    }
}

/**
 * Shared data-driven media results UI used by both [DownloaderResultsPage] (share sheet /
 * downloader tab) and [FullScreenBrowserView]'s discovered-media bottom sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloaderResultsContent(
    items: List<ScrapedMediaItem>,
    sourceUrl: String,
    pageTitle: String,
    sourceDomain: String,
    isExtracting: Boolean = false,
    statusMessage: String = "",
    errorMessage: String? = null,
    resetKey: Int = 0,
    showDownloaderSettings: Boolean? = null,
    onShowDownloaderSettingsChange: ((Boolean) -> Unit)? = null,
    onOpenBrowser: ((String) -> Unit)? = null,
    onDownloadComplete: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedFilter by remember(sourceUrl, resetKey) { mutableStateOf<String?>(null) }
    var selectedItemIds by remember(sourceUrl, resetKey) { mutableStateOf(setOf<String>()) }
    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var downloadStatusText by remember { mutableStateOf("") }
    var sortDropdownExpanded by remember { mutableStateOf(false) }
    var sortOption by remember { mutableStateOf("Default") }

    // Download & Checkbox dynamic states
    var isDownloaded by remember(sourceUrl, resetKey) { mutableStateOf(false) }

    val finishedActivityKeys by remember {
        DownloadActivityManager.activities
            .map { list ->
                val finished = list.filter { it.status == DownloadActivityStatus.FINISHED }
                finished.map { it.mediaUrl }.toSet() to finished.map { it.id }.toSet()
            }
            .distinctUntilChanged()
    }.collectAsState(initial = emptySet<String>() to emptySet<String>())
    val finishedMediaUrls = finishedActivityKeys.first
    val finishedIds = finishedActivityKeys.second

    val downloaderPrefs = remember { DownloaderPreferencesManager(context) }
    val initialResultsSettings = remember(context) {
        DownloaderResultsSettingsSnapshot(
            videoQualityCap = DownloaderPreferencesManager.getVideoQualityCapSync(context),
            audioOnlyMode = DownloaderPreferencesManager.isAudioOnlySync(context),
            searchEngine = DownloaderPreferencesManager.getSearchEngineSync(context)
        )
    }
    val resultsSettings by downloaderPrefs.resultsSettings.collectAsState(initial = initialResultsSettings)
    val persistedMinKb = resultsSettings.minKbFilter
    val persistedMinWidth = resultsSettings.minWidthFilter
    val persistedMinHeight = resultsSettings.minHeightFilter
    val persistedShowSvg = resultsSettings.showSvg
    val videoQualityCap = resultsSettings.videoQualityCap
    val audioOnlyMode = resultsSettings.audioOnlyMode

    // Dimension & SVG Filters (synchronized with persistent DownloaderPreferencesManager)
    var showDimensionFilter by remember { mutableStateOf(false) }
    var minWidthFilter by remember(persistedMinWidth) { mutableFloatStateOf(persistedMinWidth.toFloat()) }
    var minHeightFilter by remember(persistedMinHeight) { mutableFloatStateOf(persistedMinHeight.toFloat()) }
    var showSvg by remember(persistedShowSvg) { mutableStateOf(persistedShowSvg) }
    var minKbInput by remember(persistedMinKb) { mutableStateOf(persistedMinKb.toString()) }
    var qualityMenuExpanded by remember { mutableStateOf(false) }
    var internalShowDownloaderSettings by remember { mutableStateOf(false) }
    val resolvedShowDownloaderSettings = showDownloaderSettings ?: internalShowDownloaderSettings
    fun setShowDownloaderSettings(visible: Boolean) {
        if (onShowDownloaderSettingsChange != null) {
            onShowDownloaderSettingsChange(visible)
        } else {
            internalShowDownloaderSettings = visible
        }
    }

    val dynamicDimensions = remember(sourceUrl, resetKey) { mutableStateMapOf<String, Pair<Int, Int>>() }
    val dynamicDurations = remember(sourceUrl, resetKey) { mutableStateMapOf<String, Long>() }

    // Auto-select newly discovered items
    LaunchedEffect(items.size, isExtracting) {
        if (items.isNotEmpty() && selectedItemIds.isEmpty() && !isExtracting) {
            selectedItemIds = items.map { it.id }.toSet()
        }
    }

    // Throttled & batched dimension prober in background (Semaphore(4) + 250ms/5-item batch flush)
    LaunchedEffect(items) {
        val itemsToProbe = items.filter { item ->
            item.mediaKind == MediaKind.IMAGE &&
                    dynamicDimensions[item.id] == null &&
                    parseScrapedMediaDimensions(item).let { (w, h) -> w == null && h == null }
        }.take(50)
        if (itemsToProbe.isEmpty()) return@LaunchedEffect

        // Immediately populate any dimensions already cached in ImageDimensionProber
        val cachedBatch = mutableMapOf<String, Pair<Int, Int>>()
        val remainingToProbe = mutableListOf<ScrapedMediaItem>()
        for (item in itemsToProbe) {
            val cached = ImageDimensionProber.getCached(item.url)
            if (cached != null) {
                cachedBatch[item.id] = cached
            } else {
                remainingToProbe.add(item)
            }
        }
        if (cachedBatch.isNotEmpty()) {
            dynamicDimensions.putAll(cachedBatch)
        }
        if (remainingToProbe.isEmpty()) return@LaunchedEffect

        val probeSemaphore = kotlinx.coroutines.sync.Semaphore(4)
        val stagedUpdates = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Int>>()
        val flushMutex = kotlinx.coroutines.sync.Mutex()
        var lastFlushTime = System.currentTimeMillis()

        suspend fun flushStaged(force: Boolean = false) {
            flushMutex.lock()
            try {
                val now = System.currentTimeMillis()
                if (stagedUpdates.isNotEmpty() && (force || stagedUpdates.size >= 5 || now - lastFlushTime >= 250L)) {
                    val snapshot = HashMap(stagedUpdates)
                    stagedUpdates.clear()
                    lastFlushTime = now
                    kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                        dynamicDimensions.putAll(snapshot)
                    }
                }
            } finally {
                flushMutex.unlock()
            }
        }

        kotlinx.coroutines.coroutineScope {
            for (item in remainingToProbe) {
                launch(Dispatchers.IO) {
                    probeSemaphore.acquire()
                    try {
                        val probed = ImageDimensionProber.probe(item.url, referer = sourceUrl)
                        if (probed != null) {
                            stagedUpdates[item.id] = probed
                            flushStaged(force = false)
                        }
                    } finally {
                        probeSemaphore.release()
                    }
                }
            }
        }
        flushStaged(force = true)
    }

    // Throttled & batched duration prober for direct video/audio URLs missing page metadata
    LaunchedEffect(items) {
        val itemsToProbe = items.filter { item ->
            resolveScrapedDurationMillis(item, dynamicDurations) == null &&
                    VideoDurationProber.isDirectlyProbable(item) &&
                    !VideoDurationProber.hasAttempted(item.url)
        }.take(25)
        if (itemsToProbe.isEmpty()) return@LaunchedEffect

        val cachedBatch = mutableMapOf<String, Long>()
        val remainingToProbe = mutableListOf<ScrapedMediaItem>()
        for (item in itemsToProbe) {
            val cached = VideoDurationProber.getCached(item.url)
            if (cached != null && cached > 0L) {
                cachedBatch[item.id] = cached
            } else {
                remainingToProbe.add(item)
            }
        }
        if (cachedBatch.isNotEmpty()) {
            dynamicDurations.putAll(cachedBatch)
        }
        if (remainingToProbe.isEmpty()) return@LaunchedEffect

        val probeSemaphore = kotlinx.coroutines.sync.Semaphore(2)
        val stagedUpdates = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val flushMutex = kotlinx.coroutines.sync.Mutex()
        var lastFlushTime = System.currentTimeMillis()

        suspend fun flushDurations(force: Boolean = false) {
            flushMutex.lock()
            try {
                val now = System.currentTimeMillis()
                if (stagedUpdates.isNotEmpty() && (force || stagedUpdates.size >= 3 || now - lastFlushTime >= 250L)) {
                    val snapshot = HashMap(stagedUpdates)
                    stagedUpdates.clear()
                    lastFlushTime = now
                    kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                        dynamicDurations.putAll(snapshot)
                    }
                }
            } finally {
                flushMutex.unlock()
            }
        }

        kotlinx.coroutines.coroutineScope {
            for (item in remainingToProbe) {
                launch(Dispatchers.IO) {
                    probeSemaphore.acquire()
                    try {
                        val probed = VideoDurationProber.probe(item.url, referer = sourceUrl, requestHeaders = item.downloadHeaders)
                        if (probed != null && probed > 0L) {
                            stagedUpdates[item.id] = probed
                            flushDurations(force = false)
                        }
                    } finally {
                        probeSemaphore.release()
                    }
                }
            }
        }
        flushDurations(force = true)
    }

    val minKbVal = minKbInput.toFloatOrNull() ?: 0f
    val minBytesThreshold = (minKbVal * 1024L).toLong()

    val dimensionFiltered = remember(
        items,
        minWidthFilter,
        minHeightFilter,
        showSvg,
        minBytesThreshold,
        dynamicDimensions.size
    ) {
        val targetMinWidth = minWidthFilter.toInt()
        val targetMinHeight = minHeightFilter.toInt()

        items.filter { item ->
            if (!showSvg && MediaClassifier.isSvg(item.url, item.mimeType, item.format)) {
                return@filter false
            }
            if (minBytesThreshold > 0L) {
                val knownSize = item.sizeBytes ?: ImageDimensionProber.getCachedSize(item.url)
                if (knownSize != null && knownSize < minBytesThreshold) {
                    return@filter false
                }
            }
            if (targetMinWidth > 0 || targetMinHeight > 0) {
                if (!passesDimensionFilter(item, targetMinWidth, targetMinHeight, dynamicDimensions)) {
                    return@filter false
                }
            }
            true
        }
    }

    val mediaKinds = MediaKind.values().toList()
    val filteredItems = remember(selectedFilter, dimensionFiltered, sortOption) {
        val kind = mediaKinds.firstOrNull { it.label == selectedFilter }
        val kindFiltered = if (kind == null) dimensionFiltered else dimensionFiltered.filter { it.mediaKind == kind }
        when (sortOption) {
            "Title (A-Z)" -> kindFiltered.sortedBy { it.title.lowercase() }
            "Videos First" -> kindFiltered.sortedByDescending { it.mediaKind == MediaKind.VIDEO }
            "Images First" -> kindFiltered.sortedBy { it.mediaKind != MediaKind.IMAGE }
            "Audio First" -> kindFiltered.sortedByDescending { it.mediaKind == MediaKind.AUDIO }
            "Documents First" -> kindFiltered.sortedByDescending { it.mediaKind == MediaKind.DOCUMENT }
            else -> kindFiltered
        }
    }

    val selectedFilteredItems = remember(filteredItems, selectedItemIds) {
        filteredItems.filter { it.id in selectedItemIds }
    }
    val isAllSelected = filteredItems.isNotEmpty() && selectedFilteredItems.size == filteredItems.size
    val filterOptions = mediaKinds.map { it.label }

    BackHandler(enabled = showDimensionFilter) {
        showDimensionFilter = false
    }

    val categories = mediaKinds.map { kind ->
        val icon = when (kind) {
            MediaKind.IMAGE -> Icons.Default.Image
            MediaKind.VIDEO -> Icons.Default.Videocam
            MediaKind.AUDIO -> Icons.Default.MusicNote
            MediaKind.DOCUMENT -> Icons.Default.Description
            MediaKind.ARCHIVE -> Icons.Outlined.Archive
            MediaKind.SUBTITLE -> Icons.Default.ClosedCaption
            MediaKind.PLAYLIST -> Icons.Default.QueueMusic
            MediaKind.FONT -> Icons.Default.FontDownload
            MediaKind.MODEL_3D -> Icons.Default.ViewInAr
            MediaKind.OTHER -> Icons.Default.PermMedia
        }
        Triple(kind.label, icon, dimensionFiltered.count { it.mediaKind == kind })
    }

    Column(modifier = modifier) {
        // 2. Media Category Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Category choices expand when they fit and scroll when the list grows.
            CenteredScrollablePillRow(
                modifier = Modifier.weight(1f),
                spacing = 8.dp
            ) {
                categories.forEach { (categoryName, icon, count) ->
                    val isSelected = selectedFilter == categoryName
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .height(36.dp)
                            .clickable {
                                selectedFilter = if (isSelected) null else categoryName
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = categoryName,
                                tint = if (isSelected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "$count",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = if (isSelected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.width(8.dp))

            // Vertical Divider between categories and utilities
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(20.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )

            Spacer(Modifier.width(8.dp))

            // Grouped Controls: Quality/Audio Picker, Sort, Filter, Select All, Settings
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Quality / Audio-Only Picker Pill
                Box {
                    val activeQualityLabel = if (audioOnlyMode) "Audio" else when (videoQualityCap) {
                        DownloaderVideoQuality.BEST -> "Best"
                        DownloaderVideoQuality.Q8K -> "8K"
                        DownloaderVideoQuality.Q4K -> "4K"
                        DownloaderVideoQuality.Q2K -> "2K"
                        DownloaderVideoQuality.Q1080P -> "1080p"
                        DownloaderVideoQuality.Q720P -> "720p"
                        DownloaderVideoQuality.Q480P -> "480p"
                        DownloaderVideoQuality.Q360P -> "360p"
                    }
                    val isCustomQuality = audioOnlyMode || videoQualityCap != DownloaderVideoQuality.BEST
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isCustomQuality) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .height(34.dp)
                            .clickable { qualityMenuExpanded = true }
                            .testTag("downloader_quality_picker_btn")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (audioOnlyMode) Icons.Default.Audiotrack else Icons.Default.HighQuality,
                                contentDescription = "Quality & Audio mode",
                                tint = if (isCustomQuality) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = activeQualityLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isCustomQuality) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = qualityMenuExpanded,
                        onDismissRequest = { qualityMenuExpanded = false }
                    ) {
                        DownloaderVideoQuality.entries.forEach { q ->
                            val selected = !audioOnlyMode && videoQualityCap == q
                            DropdownMenuItem(
                                text = { Text(q.label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (selected) Icons.Default.RadioButtonChecked else Icons.Default.RadioButtonUnchecked,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    qualityMenuExpanded = false
                                    scope.launch {
                                        downloaderPrefs.setAudioOnlyMode(false)
                                        downloaderPrefs.setVideoQualityCap(q)
                                    }
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Audio Only (M4A/MP3)",
                                    fontWeight = if (audioOnlyMode) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (audioOnlyMode) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                qualityMenuExpanded = false
                                scope.launch {
                                    downloaderPrefs.setAudioOnlyMode(!audioOnlyMode)
                                }
                            }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Downloader Settings…") },
                            leadingIcon = {
                                Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                qualityMenuExpanded = false
                                setShowDownloaderSettings(true)
                            }
                        )
                    }
                }

                // Sort Control
                Box {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .size(34.dp)
                            .clickable { sortDropdownExpanded = true }
                            .testTag("downloader_sort_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.SwapVert,
                                contentDescription = "Sort",
                                tint = if (sortOption != "Default") MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = sortDropdownExpanded,
                        onDismissRequest = { sortDropdownExpanded = false }
                    ) {
                        listOf("Default", "Title (A-Z)", "Videos First", "Images First", "Audio First", "Documents First").forEach { opt ->
                            DropdownMenuItem(
                                text = { Text(opt, fontWeight = if (sortOption == opt) FontWeight.Bold else FontWeight.Normal) },
                                onClick = {
                                    sortOption = opt
                                    sortDropdownExpanded = false
                                }
                            )
                        }
                    }
                }

                // Dimension / Filter Control
                val hasActiveDimensionFilter = minWidthFilter > 0 || minHeightFilter > 0 || showSvg || (minKbInput.toIntOrNull() ?: 1) > 1
                Surface(
                    shape = CircleShape,
                    color = if (hasActiveDimensionFilter) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .size(34.dp)
                        .clickable { showDimensionFilter = !showDimensionFilter }
                        .testTag("downloader_filter_tune_btn")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = "Filter dimensions & size",
                            tint = if (hasActiveDimensionFilter) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Selection Checkbox Control
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .size(34.dp)
                        .clickable {
                            isDownloaded = false
                            val ids = filteredItems.map { it.id }.toSet()
                            selectedItemIds = if (isAllSelected) selectedItemIds - ids else selectedItemIds + ids
                        }
                        .testTag("downloader_select_all_btn")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isAllSelected) Icons.Outlined.Check else Icons.Default.CheckBoxOutlineBlank,
                            contentDescription = "Select All",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Dimension & Size Filter Drawer (Animated, Dark-Mode Native, Persisted)
        AnimatedVisibility(visible = showDimensionFilter) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Dimension & Size Filter",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { setShowDownloaderSettings(true) }) {
                                Text("Settings", color = MaterialTheme.colorScheme.primary)
                            }
                            TextButton(onClick = {
                                minWidthFilter = 0f
                                minHeightFilter = 0f
                                showSvg = false
                                minKbInput = "1"
                                scope.launch {
                                    downloaderPrefs.setMinWidthFilter(0)
                                    downloaderPrefs.setMinHeightFilter(0)
                                    downloaderPrefs.setShowSvg(false)
                                    downloaderPrefs.setMinKbFilter(1)
                                }
                            }) {
                                Text("Reset", color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }

                    // Min File Size (KB) Filter Control
                    val currentMinKb = minKbInput.toFloatOrNull()?.coerceIn(0f, 1024f) ?: 1f
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Hide media smaller than: ${if (currentMinKb <= 0f) "0 KB (All)" else "${currentMinKb.toInt()} KB"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = currentMinKb,
                        onValueChange = {
                            val rounded = it.toInt()
                            minKbInput = rounded.toString()
                        },
                        onValueChangeFinished = {
                            scope.launch {
                                downloaderPrefs.setMinKbFilter(minKbInput.toIntOrNull() ?: 1)
                            }
                        },
                        valueRange = 0f..512f,
                        modifier = Modifier.fillMaxWidth().testTag("downloader_min_kb_slider")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Min Width: ${if (minWidthFilter <= 0f) "Any" else "${minWidthFilter.toInt()}px"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = minWidthFilter,
                        onValueChange = { minWidthFilter = it },
                        onValueChangeFinished = {
                            scope.launch { downloaderPrefs.setMinWidthFilter(minWidthFilter.toInt()) }
                        },
                        valueRange = 0f..3840f,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Min Height: ${if (minHeightFilter <= 0f) "Any" else "${minHeightFilter.toInt()}px"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = minHeightFilter,
                        onValueChange = { minHeightFilter = it },
                        onValueChangeFinished = {
                            scope.launch { downloaderPrefs.setMinHeightFilter(minHeightFilter.toInt()) }
                        },
                        valueRange = 0f..2160f,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Show SVG images", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Switch(
                            checked = showSvg,
                            onCheckedChange = {
                                showSvg = it
                                scope.launch { downloaderPrefs.setShowSvg(it) }
                            }
                        )
                    }
                }
            }
        }

        if (resolvedShowDownloaderSettings) {
            DownloaderSettingsBottomSheet(
                downloaderPrefs = downloaderPrefs,
                onDismiss = { setShowDownloaderSettings(false) }
            )
        }

        // 3. Media Grid Area with Floating Centered Download Pill
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (filteredItems.isNotEmpty()) {
                LazyVerticalGrid(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    columns = GridCells.Fixed(3),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp)
                        .testTag("downloader_results_grid"),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 80.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filteredItems, key = { it.id }) { item ->
                        DownloaderMediaCard(
                            item = item,
                            isSelected = item.id in selectedItemIds,
                            isDownloaded = item.id in finishedIds || item.url in finishedMediaUrls,
                            dynamicDimensions = dynamicDimensions,
                            dynamicDurations = dynamicDurations,
                            onToggle = {
                                isDownloaded = false
                                selectedItemIds = if (item.id in selectedItemIds) {
                                    selectedItemIds - item.id
                                } else {
                                    selectedItemIds + item.id
                                }
                            }
                        )
                    }
                }
            } else if (isExtracting) {
                // Keep the result area settled while extraction continues; the top-bar
                // activity indicator already communicates that the scan is in progress.
                Spacer(modifier = Modifier.fillMaxSize())
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.widthIn(max = 420.dp)
                    ) {
                        val failureReason = errorMessage?.ifBlank { null }
                            ?: statusMessage.takeIf {
                                it.contains("protect", true) || it.contains("challenge", true) ||
                                it.contains("waf", true) || it.contains("restricted", true) ||
                                it.contains("timeout", true) || it.contains("failed", true)
                            }
                        val isChallenge = failureReason?.let {
                            it.contains("protect", true) || it.contains("challenge", true) ||
                            it.contains("waf", true) || it.contains("bot", true) ||
                            it.contains("turnstile", true) || it.contains("captcha", true)
                        } == true

                        Icon(
                            imageVector = if (isChallenge) Icons.Default.Shield else Icons.Default.SearchOff,
                            contentDescription = null,
                            tint = if (isChallenge) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(48.dp)
                        )
                        Text(
                            text = if (isChallenge) "Verification Required" else "No media discovered",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (failureReason != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isChallenge) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = failureReason,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = if (isChallenge) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    if (isChallenge) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = "Open Live Browser once to resolve the challenge. Media will automatically appear here.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        } else {
                            Text(
                                text = "The webpage might be dynamically protected, require login, or filter settings are excluding items.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                        if (onOpenBrowser != null) {
                            Spacer(Modifier.height(4.dp))
                            Button(
                                onClick = { onOpenBrowser(sourceUrl) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.onSurface,
                                    contentColor = MaterialTheme.colorScheme.surface
                                )
                            ) {
                                Icon(Icons.Default.TravelExplore, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(if (isChallenge) "Verify in Live Browser" else "Open in Live Browser")
                            }
                        }
                    }
                }
            }

            // 6. Centered Floating Download Action Pill (Theme-aware black/white contrast)
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
                    .clickable(enabled = !isDownloading) {
                        if (selectedFilteredItems.isEmpty() || isDownloading) return@clickable
                        isDownloading = true
                        downloadProgress = 0.2f
                        downloadStatusText = "Preparing download batch..."
                        scope.launch {
                            val selectedItems = selectedFilteredItems
                                .map { item ->
                                    val refinedKind = VideoDurationProber.getCachedMediaKind(item.url) ?: item.mediaKind
                                    item.copy(
                                        durationMillis = resolveScrapedDurationMillis(item, dynamicDurations)
                                            ?: item.durationMillis,
                                        mediaKind = refinedKind,
                                        category = refinedKind.toLegacyCategory(),
                                        isVideo = refinedKind == MediaKind.VIDEO,
                                        isAudio = refinedKind == MediaKind.AUDIO,
                                        isStream = item.deliveryProtocol == DeliveryProtocol.HLS ||
                                            item.deliveryProtocol == DeliveryProtocol.DASH,
                                        liveStatus = VideoDurationProber.getCachedLiveStatus(item.url)
                                            .takeUnless { it == LiveStatus.UNKNOWN } ?: item.liveStatus
                                    )
                                }
                            val deduplicated = MediaClassifier.deduplicateScrapedItems(selectedItems)
                            val stackId = "stack_${System.currentTimeMillis()}"
                            val stackTitle = pageTitle.ifBlank { sourceDomain.ifBlank { "Media Download" } }

                            DownloadQueueManager.enqueueBatch(
                                context = context,
                                items = deduplicated,
                                referer = sourceUrl,
                                stackId = stackId,
                                stackTitle = stackTitle,
                                sourceDomain = sourceDomain,
                                sourceUrl = sourceUrl
                            )

                            downloadProgress = 1.0f
                            downloadStatusText = "Queued ${deduplicated.size} item(s)"
                            delay(300)
                            isDownloading = false
                            onDownloadComplete(deduplicated.size)
                        }
                    }
                    .testTag("downloader_download_selected_btn")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isDownloading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.surface
                        )
                    } else if (isDownloaded) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = "Downloaded",
                            tint = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.ArrowDownward,
                            contentDescription = "Download selected",
                            tint = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = "(${selectedFilteredItems.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.surface
                    )
                }
            }
        }
    }
}

/**
 * Modal Bottom Sheet for configuring persistent Media Downloader preferences:
 * - Default Video Quality Cap & Audio-Only mode
 * - Subfolder organization (Flat, By Domain, By Stack Title)
 * - Wi-Fi only downloads (NetworkType.UNMETERED)
 * - Default Browser Search Engine
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloaderSettingsBottomSheet(
    downloaderPrefs: DownloaderPreferencesManager,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val videoQuality by downloaderPrefs.videoQualityCap.collectAsState(initial = DownloaderVideoQuality.BEST)
    val audioOnly by downloaderPrefs.audioOnlyMode.collectAsState(initial = false)
    val subfolderMode by downloaderPrefs.subfolderMode.collectAsState(initial = DownloaderSubfolderMode.FLAT)
    val wifiOnly by downloaderPrefs.wifiOnlyDownloads.collectAsState(initial = false)
    val searchEngine by downloaderPrefs.searchEngine.collectAsState(initial = BrowserSearchEngine.DUCKDUCKGO)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Downloader Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            // 1. Video Quality Cap
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Preferred Video Quality",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                CenteredScrollablePillRow(spacing = 8.dp) {
                    DownloaderVideoQuality.entries.forEach { q ->
                        FilterChip(
                            selected = !audioOnly && videoQuality == q,
                            onClick = {
                                scope.launch {
                                    downloaderPrefs.setAudioOnlyMode(false)
                                    downloaderPrefs.setVideoQualityCap(q)
                                }
                            },
                            label = {
                                Text(
                                    text = q.label,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().basicMarquee(iterations = Int.MAX_VALUE),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                    }
                }
            }

            // 2. Audio-Only Extraction Mode
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Audio-Only Mode",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Extract best audio stream (.m4a/.mp3) from social videos",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = audioOnly,
                    onCheckedChange = { enabled ->
                        scope.launch { downloaderPrefs.setAudioOnlyMode(enabled) }
                    }
                )
            }

            // 3. Subfolder Organization Mode
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Download Folder Organization",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                DownloaderSubfolderMode.entries.forEach { mode ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (subfolderMode == mode) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch { downloaderPrefs.setSubfolderMode(mode) }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = subfolderMode == mode,
                                onClick = { scope.launch { downloaderPrefs.setSubfolderMode(mode) } }
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = mode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 4. Wi-Fi Only Downloads
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Wi-Fi Only Downloads",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Require unmetered Wi-Fi network for background downloads",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = wifiOnly,
                    onCheckedChange = { enabled ->
                        scope.launch { downloaderPrefs.setWifiOnlyDownloads(enabled) }
                    }
                )
            }

            // 5. Default Browser Search Engine
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Default Search Engine",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                CenteredScrollablePillRow(spacing = 8.dp) {
                    BrowserSearchEngine.entries.forEach { engine ->
                        FilterChip(
                            selected = searchEngine == engine,
                            onClick = {
                                scope.launch { downloaderPrefs.setSearchEngine(engine) }
                            },
                            label = {
                                Text(
                                    text = engine.label,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().basicMarquee(iterations = Int.MAX_VALUE),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * Build the request headers used by the original page extractor. Referer is important for
 * CDNs that reject hotlinked thumbnails; the shared OkHttp image client supplies session cookies.
 */
internal fun buildDownloaderPreviewHeaders(item: ScrapedMediaItem): Map<String, String> {
    val headers = linkedMapOf<String, String>()
    item.downloadHeaders.forEach { (name, value) ->
        val cleanName = name.trim()
        if (cleanName.isNotEmpty() && value.isNotBlank() &&
            headers.keys.none { it.equals(cleanName, ignoreCase = true) }
        ) {
            headers[cleanName] = value
        }
    }

    fun containsHeader(name: String): Boolean =
        headers.keys.any { it.equals(name, ignoreCase = true) }

    if (!containsHeader("User-Agent")) {
        headers["User-Agent"] = OkHttpDownloader.DEFAULT_USER_AGENT
    }
    val pageUrl = item.provenance.pageUrl
        .takeIf { it.isNotBlank() }
        ?: item.metadata["source_url"]?.takeIf { it.isNotBlank() }
    if (!containsHeader("Referer") && pageUrl != null) {
        headers["Referer"] = pageUrl
    }
    if (!containsHeader("Accept")) {
        headers["Accept"] = "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"
    }
    return headers
}

/**
 * Loads a still-image preview with the original page context. Video streams are never sent to
 * Coil as image URLs: a remote MP4 is not a poster image and usually cannot be decoded by Coil.
 */
@Composable
private fun DownloaderMediaThumbnail(
    item: ScrapedMediaItem,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val youtubeId = remember(item.url, item.provenance.pageUrl) {
        MediaClassifier.extractYouTubeVideoId(item.url)
            ?: MediaClassifier.extractYouTubeVideoId(item.provenance.pageUrl)
    }
    val candidates = remember(
        item.id,
        item.thumbnailUrl,
        item.url,
        item.isVideo,
        item.isStream,
        item.isAudio,
        item.metadata,
        youtubeId
    ) {
        buildList {
            item.thumbnailUrl?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
            listOf("thumbnail_url", "thumbnail", "poster_url", "poster", "preview_url").forEach { key ->
                item.metadata[key]?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let(::add)
            }
            if (item.mediaKind == MediaKind.VIDEO && youtubeId != null) {
                add("https://i.ytimg.com/vi/$youtubeId/hqdefault.jpg")
            }
            // Still images can be previewed from their media URL. Video/audio/stream
            // URLs must not be tried here because Coil's image decoder cannot render them.
            if (item.mediaKind == MediaKind.IMAGE) {
                item.url.trim().takeIf { it.isNotEmpty() }?.let(::add)
            }
        }.distinct()
    }
    var candidateIndex by remember(item.id, candidates) { mutableIntStateOf(0) }
    var hasFailed by remember(item.id, candidates, candidateIndex) { mutableStateOf(false) }
    val previewUrl = candidates.getOrNull(candidateIndex)
    val requestIndex = candidateIndex
    val requestHeaders = remember(item.downloadHeaders, item.provenance.pageUrl, item.metadata) {
        buildDownloaderPreviewHeaders(item)
    }

    val imageRequest = remember(context, item.id, previewUrl, requestHeaders, requestIndex) {
        previewUrl?.let { url ->
            ImageRequest.Builder(context)
                .data(url)
                .crossfade(false)
                .apply {
                    requestHeaders.forEach { (name, value) -> setHeader(name, value) }
                }
                .listener(
                    onError = { _, _ ->
                        if (candidateIndex == requestIndex) {
                            if (requestIndex < candidates.lastIndex) {
                                candidateIndex = requestIndex + 1
                            } else {
                                hasFailed = true
                            }
                        }
                    }
                )
                .build()
        }
    }

    if (imageRequest != null && !hasFailed) {
        Box(modifier = modifier) {
            AsyncImage(
                model = imageRequest,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    } else {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = when (item.mediaKind) {
                    MediaKind.IMAGE -> Icons.Default.Image
                    MediaKind.VIDEO -> Icons.Default.VideoLibrary
                    MediaKind.AUDIO -> Icons.Default.Audiotrack
                    MediaKind.DOCUMENT -> Icons.Default.Description
                    MediaKind.ARCHIVE -> Icons.Outlined.Archive
                    MediaKind.SUBTITLE -> Icons.Default.ClosedCaption
                    MediaKind.PLAYLIST -> Icons.Default.QueueMusic
                    MediaKind.FONT -> Icons.Default.FontDownload
                    MediaKind.MODEL_3D -> Icons.Default.ViewInAr
                    MediaKind.OTHER -> Icons.Default.PermMedia
                },
                contentDescription = "Preview unavailable",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(30.dp)
            )
        }
    }
}

/**
 * Clean, prominent media card conforming to the minimal Emre design language (Dark-Mode Native).
 * Format label top-left, selection checkbox top-right, filename below thumbnail,
 * dimensions/size bottom-left, media category bottom-right.
 */
@Composable
fun DownloaderMediaCard(
    item: ScrapedMediaItem,
    isSelected: Boolean,
    dynamicDimensions: Map<String, Pair<Int, Int>>,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    isDownloaded: Boolean = false,
    dynamicDurations: Map<String, Long> = emptyMap()
) {
    val dimText = formatScrapedMediaDimensionOrSize(item, dynamicDimensions)
    val durationMillis = resolveScrapedDurationMillis(item, dynamicDurations)
    val cachedLiveStatus = VideoDurationProber.getCachedLiveStatus(item.url)
    val effectiveLiveStatus = item.liveStatus.takeIf { it != LiveStatus.UNKNOWN } ?: cachedLiveStatus
    val categoryText = listOfNotNull(
        item.mediaKind.label,
        item.deliveryProtocol.takeIf { it == DeliveryProtocol.HLS || it == DeliveryProtocol.DASH }?.label,
        effectiveLiveStatus.takeIf { it != LiveStatus.UNKNOWN }?.label
    ).joinToString(" • ")
    val rawFormat = item.format.uppercase().trim()
    val videoFormat = when (rawFormat) {
        "MP4", "M4V", "WEBM", "MKV", "MOV", "AVI", "FLV", "3GP", "TS" -> rawFormat
        else -> when {
            item.mimeType.equals("video/webm", ignoreCase = true) -> "WEBM"
            item.mimeType.equals("video/quicktime", ignoreCase = true) -> "MOV"
            item.mimeType.equals("video/x-matroska", ignoreCase = true) -> "MKV"
            else -> "MP4"
        }
    }
    val formatText = when (item.deliveryProtocol) {
        DeliveryProtocol.HLS -> "HLS"
        DeliveryProtocol.DASH -> "DASH"
        else -> when {
            rawFormat.contains("4K") -> "JPG"
            rawFormat == "JPEG" -> "JPG"
            rawFormat.isNotBlank() -> rawFormat
            item.mediaKind == MediaKind.VIDEO -> videoFormat
            item.mediaKind == MediaKind.AUDIO -> "MP3"
            else -> "FILE"
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .testTag("scraped_media_card_${item.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Thumbnail container
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(118.dp)
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                val isAudioWithoutArt = item.mediaKind == MediaKind.AUDIO && item.thumbnailUrl.isNullOrBlank()
                if (isAudioWithoutArt) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Audiotrack,
                                    contentDescription = item.title,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }
                } else {
                    DownloaderMediaThumbnail(
                        item = item,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Top-Left Format Pill
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    shadowElevation = 1.dp,
                    modifier = Modifier
                        .padding(start = 6.dp, top = 6.dp)
                        .align(Alignment.TopStart)
                ) {
                    Text(
                        text = formatText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }

                // Top-Right Checkbox: Turns ticked on download with theme-aware contrast
                val isTicked = isSelected || isDownloaded
                Box(
                    modifier = Modifier
                        .padding(end = 6.dp, top = 6.dp)
                        .align(Alignment.TopEnd)
                        .size(20.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (isTicked) MaterialTheme.colorScheme.onSurface else Color.Black.copy(alpha = 0.25f))
                        .border(
                            width = 1.5.dp,
                            color = if (isTicked) MaterialTheme.colorScheme.surface else Color.White,
                            shape = RoundedCornerShape(4.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isTicked) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = if (isDownloaded) "Downloaded" else "Selected",
                            tint = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }

                // Bottom-Right Duration Pill for video, audio, and stream previews
                if (durationMillis != null && durationMillis > 0L &&
                    (item.mediaKind == MediaKind.VIDEO || item.mediaKind == MediaKind.AUDIO)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Black.copy(alpha = 0.72f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 6.dp, bottom = 6.dp)
                            .testTag("scraped_media_duration_${item.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = if (item.mediaKind == MediaKind.AUDIO) Icons.Default.Audiotrack else Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(10.dp)
                            )
                            Text(
                                text = formatDuration(durationMillis),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 9.sp,
                                color = Color.White,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Info below thumbnail
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 7.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = item.title.ifBlank { "media_${item.id.takeLast(6)}" },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = dimText,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Text(
                        text = categoryText,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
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

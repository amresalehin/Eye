package com.amresalehin.emregallery.browser.web

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.browser.adblock.AdBlockEngine
import java.util.Locale

/**
 * Shared browser-home favicon renderer. The site's clean brand initial stays visible
 * while the remote icon loads and remains as a fallback if the favicon request fails.
 */
@Composable
internal fun BrowserHomeFavicon(
    site: BrowserSite,
    modifier: Modifier = Modifier,
    iconPadding: Dp = 8.dp
) {
    val context = LocalContext.current
    val cachedIconFile = remember(site.domain) {
        BrowserFaviconCache.getCachedIconFile(context, site.domain)
    }
    val brandLabel = remember(site.siteName, site.title, site.domain) {
        BrowserSiteLabelResolver.resolveShortcutLabel(site)
    }
    var faviconLoaded by remember(cachedIconFile) { mutableStateOf(false) }
    var faviconFailed by remember(cachedIconFile) { mutableStateOf(cachedIconFile == null) }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        if (!faviconLoaded || faviconFailed) {
            Text(
                text = brandLabel.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "W",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
        if (cachedIconFile != null && !faviconFailed) {
            AsyncImage(
                model = remember(cachedIconFile, context) {
                    ImageRequest.Builder(context)
                        .data(cachedIconFile)
                        .crossfade(true)
                        .listener(
                            onSuccess = { _, _ -> faviconLoaded = true },
                            onError = { _, _ ->
                                faviconLoaded = false
                                faviconFailed = true
                            }
                        )
                        .build()
                },
                contentDescription = "$brandLabel favicon",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(iconPadding),
                contentScale = ContentScale.Fit
            )
        }
    }
}

/**
 * Standard 4-column responsive shortcut tile grid (matching Chrome/Brave/Safari Android NTP).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowserShortcutGrid(
    sites: List<BrowserSite>,
    tagPrefix: String,
    longClickLabel: String,
    onNavigate: (String) -> Unit,
    onLongClick: (BrowserSite) -> Unit
) {
    val rows = remember(sites) { sites.chunked(4) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        rows.forEach { rowSites ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowSites.forEach { site ->
                    val shortLabel = remember(site.siteName, site.title, site.domain) {
                        BrowserSiteLabelResolver.resolveShortcutLabel(site)
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .combinedClickable(
                                onClick = { onNavigate(site.url) },
                                onLongClick = { onLongClick(site) },
                                onLongClickLabel = longClickLabel
                            )
                            .padding(vertical = 2.dp)
                            .testTag("${tagPrefix}${site.domain}")
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier.size(52.dp)
                        ) {
                            BrowserHomeFavicon(
                                site = site,
                                modifier = Modifier.fillMaxSize(),
                                iconPadding = 11.dp
                            )
                        }
                        Spacer(Modifier.height(7.dp))
                        Text(
                            text = shortLabel,
                            style = MaterialTheme.typography.labelSmall.copy(lineHeight = 15.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
                repeat(4 - rowSites.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Browser home content. The fixed toolbar above this page is the single URL/search field.
 * Each site is assigned to one home section only: saved, then frequent shortcuts, then recent.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowserEmptyHomePage(
    onNavigate: (String) -> Unit,
    onRemoveSavedSite: (BrowserSite) -> Unit = {},
    onRemoveHistorySite: (BrowserSite) -> Unit = {},
    showShortcuts: Boolean = true,
    showRecentlyVisited: Boolean = true,
    showShieldsStats: Boolean = true,
    adBlockBlockedCount: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val historyManager = remember { BrowserHistoryManager(context) }
    val allHistorySites by historyManager.allSites.collectAsState(initial = emptyList())
    val savedSites by historyManager.savedSites.collectAsState(initial = emptyList())
    var savedSitePendingRemoval by remember { mutableStateOf<BrowserSite?>(null) }
    var historySitePendingRemoval by remember { mutableStateOf<BrowserSite?>(null) }
    var showAllSaved by remember { mutableStateOf(false) }

    val liveBlockedCount = if (showShieldsStats) {
        val stats by AdBlockEngine.stats.collectAsState()
        stats.totalBlocked
    } else {
        adBlockBlockedCount
    }
    val savedUrlKeys = remember(savedSites) {
        savedSites.mapTo(HashSet()) { BrowserSiteLabelResolver.normalizeUrlKey(it.url) }
    }
    val savedDomains = remember(savedSites) {
        savedSites.mapTo(HashSet()) { BrowserSiteLabelResolver.normalizeDomain(it.domain) }
    }
    val shortcutSites = remember(allHistorySites, savedDomains, showShortcuts) {
        if (showShortcuts) {
            allHistorySites
                .groupBy { BrowserSiteLabelResolver.normalizeDomain(it.domain) }
                .filterKeys { it.isNotBlank() && it !in savedDomains }
                .values
                .map { group ->
                    val latest = group.maxBy { it.lastVisitedMillis }
                    latest.copy(visitCount = group.sumOf { it.visitCount })
                }
                .sortedWith(
                    compareByDescending<BrowserSite> { it.visitCount }
                        .thenByDescending { it.lastVisitedMillis }
                )
                .take(8)
        } else {
            emptyList()
        }
    }
    val shortcutUrlKeys = remember(shortcutSites) {
        shortcutSites.mapTo(HashSet()) { BrowserSiteLabelResolver.normalizeUrlKey(it.url) }
    }
    val recentSites = remember(allHistorySites, savedUrlKeys, shortcutUrlKeys, showShortcuts, showRecentlyVisited) {
        if (showRecentlyVisited) {
            allHistorySites
                .asSequence()
                .filterNot { BrowserSiteLabelResolver.normalizeUrlKey(it.url) in savedUrlKeys }
                .filterNot { showShortcuts && BrowserSiteLabelResolver.normalizeUrlKey(it.url) in shortcutUrlKeys }
                .sortedByDescending { it.lastVisitedMillis }
                .take(12)
                .toList()
        } else {
            emptyList()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        horizontalAlignment = Alignment.Start
    ) {
        if (showShieldsStats) {
            BrowserNtpStatsCard(liveBlockedCount = liveBlockedCount)
        }

        if (shortcutSites.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Shortcuts",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = shortcutSites.size.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                BrowserShortcutGrid(
                    sites = shortcutSites,
                    tagPrefix = "browser_shortcut_",
                    longClickLabel = "Remove shortcut",
                    onNavigate = onNavigate,
                    onLongClick = { historySitePendingRemoval = it }
                )
            }
        }

        if (savedSites.isNotEmpty()) {
            val visibleSavedSites = remember(savedSites, showAllSaved) {
                if (showAllSaved || savedSites.size <= 8) savedSites else savedSites.take(8)
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Saved",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (savedSites.size > 8) {
                        Text(
                            text = if (showAllSaved) "Show less" else "Show all (${savedSites.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clickable { showAllSaved = !showAllSaved }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    } else {
                        Text(
                            text = savedSites.size.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                BrowserShortcutGrid(
                    sites = visibleSavedSites,
                    tagPrefix = "browser_saved_site_",
                    longClickLabel = "Remove saved site",
                    onNavigate = onNavigate,
                    onLongClick = { savedSitePendingRemoval = it }
                )
            }
        }

        if (recentSites.isNotEmpty()) {
            BrowserRecentlyVisitedSection(
                recentSites = recentSites,
                onNavigate = onNavigate,
                onRemoveHistorySite = onRemoveHistorySite,
                onLongClickSite = { historySitePendingRemoval = it }
            )
        }

        if (allHistorySites.isEmpty() && savedSites.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 36.dp, bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.Language,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp)
                )
                Text(
                    "Your browsing starts here",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    "Websites you visit will appear here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }

        Spacer(Modifier.height(12.dp))
    }

    savedSitePendingRemoval?.let { site ->
        val label = BrowserSiteLabelResolver.resolveShortcutLabel(site)
        AlertDialog(
            onDismissRequest = { savedSitePendingRemoval = null },
            title = { Text("Remove saved site?") },
            text = {
                Text(
                    "Remove $label from Saved? This will not delete its browsing history."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveSavedSite(site)
                        savedSitePendingRemoval = null
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { savedSitePendingRemoval = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    historySitePendingRemoval?.let { site ->
        val label = BrowserSiteLabelResolver.resolveShortcutLabel(site)
        AlertDialog(
            onDismissRequest = { historySitePendingRemoval = null },
            title = { Text("Remove shortcut?") },
            text = {
                Text("Remove $label from your browser home page history?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveHistorySite(site)
                        historySitePendingRemoval = null
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { historySitePendingRemoval = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun BrowserNtpStatsCard(liveBlockedCount: Int) {
    val estDataSavedKb = liveBlockedCount * 38
    val dataSavedLabel = if (estDataSavedKb >= 1024) {
        String.format(Locale.US, "%.1f MB", estDataSavedKb / 1024f)
    } else {
        "$estDataSavedKb KB"
    }
    val timeSavedSec = (liveBlockedCount * 50) / 1000
    val timeSavedLabel = if (timeSavedSec >= 60) "${timeSavedSec / 60}m" else "${timeSavedSec}s"
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("brave_ntp_stats_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.Start) {
                Text(
                    text = "$liveBlockedCount",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Trackers & ads",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = dataSavedLabel,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Est. data saved",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = timeSavedLabel,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Est. time saved",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowserRecentlyVisitedSection(
    recentSites: List<BrowserSite>,
    onNavigate: (String) -> Unit,
    onRemoveHistorySite: (BrowserSite) -> Unit,
    onLongClickSite: (BrowserSite) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Recently visited",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = recentSites.size.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                recentSites.forEachIndexed { index, site ->
                    val recentTitle = remember(site.title, site.siteName, site.domain) {
                        BrowserSiteLabelResolver.resolveRecentTitle(site)
                    }
                    val hostLabel = remember(site.domain) {
                        BrowserSiteLabelResolver.normalizeDomain(site.domain).ifBlank { site.domain }
                    }
                    val relativeTime = remember(site.lastVisitedMillis) {
                        formatRelativeVisitTime(site.lastVisitedMillis)
                    }
                    val subtitle = if (relativeTime.isNotBlank()) {
                        "$hostLabel · $relativeTime"
                    } else {
                        hostLabel
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp)
                            .combinedClickable(
                                onClick = { onNavigate(site.url) },
                                onLongClick = { onLongClickSite(site) },
                                onLongClickLabel = "Remove from history"
                            )
                            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp)
                            .testTag("browser_recent_site_$index"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.size(38.dp)
                        ) {
                            BrowserHomeFavicon(
                                site = site,
                                modifier = Modifier.fillMaxSize(),
                                iconPadding = 8.dp
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = recentTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                        IconButton(
                            onClick = { onRemoveHistorySite(site) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Remove from recently visited",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    if (index < recentSites.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 64.dp, end = 14.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                        )
                    }
                }
            }
        }
    }
}

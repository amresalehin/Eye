package com.amresalehin.emre.browser.web

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import java.net.URL
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.ui.draw.clip
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar
import com.amresalehin.emre.gallery.albums.CollectionSelectionTopBar

@Composable
internal fun BrowserPullToRefreshIndicator(
    pullToRefreshOffsetPx: Float,
    isPullRefreshing: Boolean,
    pullThresholdPx: Float,
    modifier: Modifier = Modifier
) {
    if (pullToRefreshOffsetPx <= 1f && !isPullRefreshing) return
    val pullProgress = (pullToRefreshOffsetPx / pullThresholdPx).coerceIn(0f, 1f)
    Surface(
        modifier = modifier
            .zIndex(5f)
            .graphicsLayer {
                translationY = (pullToRefreshOffsetPx - pullThresholdPx * 0.45f).coerceAtLeast(8f)
                alpha = if (isPullRefreshing) 1f else pullProgress.coerceIn(0.25f, 1f)
                val scale = if (isPullRefreshing) 1f else 0.78f + 0.22f * pullProgress
                scaleX = scale
                scaleY = scale
            },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center
        ) {
            if (isPullRefreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "Pull to refresh",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer {
                            rotationZ = pullProgress * 270f
                        }
                )
            }
        }
    }
}

@Composable
internal fun BrowserRendererCrashCard(
    recoveryMessage: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .padding(24.dp)
            .zIndex(4f),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 8.dp,
        shadowElevation = 12.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Outlined.Refresh,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(28.dp)
            )
            Text(
                recoveryMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                "Your browser settings and discovered media are preserved.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onRetry,
                modifier = Modifier.testTag("browser_renderer_retry")
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Retry page")
            }
        }
    }
}

@Composable
internal fun BrowserPageErrorCard(
    error: BrowserPageError,
    canGoBack: Boolean,
    onGoBack: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .padding(24.dp)
            .zIndex(4f),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 8.dp,
        shadowElevation = 12.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = if (error.isSslError) Icons.Outlined.Lock else Icons.Default.Language,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(28.dp)
            )
            Text(
                text = error.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = error.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (canGoBack) {
                    OutlinedButton(onClick = onGoBack) {
                        Text("Go back")
                    }
                }
                Button(onClick = onRetry) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Retry")
                }
            }
        }
    }
}

@Composable
internal fun BrowserAutocompleteSuggestions(
    addressInputState: State<String>,
    savedSites: List<BrowserSite>,
    allHistorySites: List<BrowserSite>,
    isBottomToolbar: Boolean,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val trimmed = addressInputState.value.trim()
    if (trimmed.isBlank()) return
    val suggestions = remember(trimmed, savedSites, allHistorySites) {
        val lower = trimmed.lowercase()
        (savedSites + allHistorySites)
            .distinctBy { BrowserSiteLabelResolver.normalizeUrlKey(it.url) }
            .filter { site ->
                site.url.contains(lower, ignoreCase = true) ||
                    site.title.contains(lower, ignoreCase = true) ||
                    site.domain.contains(lower, ignoreCase = true)
            }
            .take(5)
    }
    if (suggestions.isEmpty()) return

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = 16.dp,
                vertical = if (isBottomToolbar) 72.dp else 0.dp
            )
            .then(
                if (isBottomToolbar) {
                    Modifier.navigationBarsPadding()
                } else {
                    Modifier.statusBarsPadding().padding(top = 68.dp)
                }
            )
            .zIndex(6f)
            .testTag("browser_autocomplete_suggestions")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            suggestions.forEachIndexed { idx, site ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onNavigate(site.url) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Language,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = BrowserSiteLabelResolver.resolveRecentTitle(site),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Text(
                            text = site.url,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
                if (idx < suggestions.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                }
            }
        }
    }
}

@Composable
internal fun BrowserFullscreenCustomViewOverlay(
    customView: View,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .zIndex(20f)
    ) {
        AndroidView(
            factory = { ctx ->
                FrameLayout(ctx).apply {
                    (customView.parent as? ViewGroup)?.removeView(customView)
                    addView(
                        customView,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    )
                }
            },
            onRelease = { host -> host.removeAllViews() },
            modifier = Modifier.fillMaxSize()
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BrowserTabSwitcherSheet(
    tabs: List<BrowserTabSession>,
    activeTabId: Int,
    onCreateTab: () -> Unit,
    onActivateTab: (Int) -> Unit,
    onCloseTab: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTabIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val isSelectionMode = selectedTabIds.isNotEmpty()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 18.dp)
        ) {
            if (isSelectionMode) {
                CollectionSelectionTopBar(
                    selectedCount = selectedTabIds.size,
                    allSelected = tabs.isNotEmpty() && selectedTabIds.size == tabs.size,
                    onClose = { selectedTabIds = emptySet() },
                    onToggleSelectAll = {
                        selectedTabIds = if (selectedTabIds.size == tabs.size) {
                            emptySet()
                        } else {
                            tabs.map { it.id }.toSet()
                        }
                    },
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Tabs",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "${tabs.size} open",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close tabs overview")
                    }
                }

                FilledTonalButton(
                    onClick = onCreateTab,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .testTag("browser_new_tab_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("New tab")
                }
            }

            LazyVerticalGrid(
                flingBehavior = rememberGalleryFlingBehavior(),
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .testTag("browser_tabs_grid"),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(tabs, key = { it.id }) { tab ->
                    val isSelected = tab.id in selectedTabIds
                    BrowserTabGridCard(
                        tab = tab,
                        isActive = tab.id == activeTabId,
                        isSelected = isSelected,
                        onActivate = {
                            if (isSelectionMode) {
                                selectedTabIds = if (isSelected) selectedTabIds - tab.id else selectedTabIds + tab.id
                            } else {
                                onActivateTab(tab.id)
                            }
                        },
                        onLongClick = {
                            selectedTabIds = if (isSelected) selectedTabIds - tab.id else selectedTabIds + tab.id
                        },
                        onClose = { onCloseTab(tab.id) }
                    )
                }
            }

            if (isSelectionMode) {
                Spacer(Modifier.height(12.dp))
                CollectionSelectionActionBar(
                    actions = listOf(
                        CatalogueSelectionAction(
                            label = "Close tabs",
                            icon = Icons.Outlined.Close,
                            isDestructive = true,
                            onClick = {
                                val targets = selectedTabIds.toList()
                                selectedTabIds = emptySet()
                                targets.forEach(onCloseTab)
                            }
                        )
                    )
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowserTabGridCard(
    tab: BrowserTabSession,
    isActive: Boolean,
    isSelected: Boolean = false,
    onActivate: () -> Unit,
    onLongClick: () -> Unit = {},
    onClose: () -> Unit
) {
    val displayTitle = tab.title.ifBlank {
        if (tab.url.isBlank()) "New tab"
        else runCatching { URL(tab.url).host }.getOrDefault(tab.url)
    }
    val displayAddress = tab.url.ifBlank { "Start page" }
    val tabDomain = remember(tab.url) {
        runCatching { URL(tab.url).host.removePrefix("www.") }.getOrDefault("")
    }
    val tabSite = remember(tab.url, displayTitle, tabDomain) {
        BrowserSite(
            url = tab.url,
            title = displayTitle,
            domain = tabDomain
        )
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 142.dp)
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(
                onClick = onActivate,
                onLongClick = onLongClick
            )
            .testTag("browser_tab_${tab.id}"),
        shape = RoundedCornerShape(18.dp),
        color = when {
            isSelected -> MaterialTheme.colorScheme.surfaceContainerHighest
            isActive -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            if (isSelected) 1.5.dp else 1.dp,
            when {
                isSelected -> MaterialTheme.colorScheme.onSurface
                isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            }
        ),
        tonalElevation = if (isActive) 1.dp else 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.size(36.dp)
                ) {
                    BrowserHomeFavicon(
                        site = tabSite,
                        modifier = Modifier.fillMaxSize(),
                        iconPadding = 7.dp
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("browser_close_tab_${tab.id}")
                ) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "Close $displayTitle tab",
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
            Text(
                displayTitle,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
            Text(
                displayAddress,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

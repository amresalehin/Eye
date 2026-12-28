package com.amresalehin.emregallery.browser.web

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BookmarkRemove
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.amresalehin.emregallery.browser.adblock.AdBlockEngine
import com.amresalehin.emregallery.core.preferences.BrowserSettingsSnapshot
import kotlinx.coroutines.launch
import com.amresalehin.emregallery.browser.adblock.BraveSettingsRoute

@Composable
internal fun BrowserLoadingProgressBar(
    isLoading: Boolean,
    progressState: FloatState
) {
    if (isLoading) {
        LinearProgressIndicator(
            progress = { progressState.floatValue },
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}

@Composable
internal fun BrowserToolbar(
    state: DirectBrowserState,
    browserSettings: BrowserSettingsSnapshot,
    isBrowserHomePage: Boolean,
    currentSiteIsSaved: Boolean,
    discoveredCount: Int,
    onClose: (() -> Unit)?,
    onOpenSidePanel: (() -> Unit)?,
    onSwitchToMediaTab: () -> Unit,
    onAddressBarFocusChanged: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier
) {
    val isBottomToolbar = browserSettings.bottomToolbarEnabled
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (isBottomToolbar) Modifier.navigationBarsPadding() else Modifier.statusBarsPadding())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .zIndex(2f)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("browser_search_bar")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isBrowserHomePage || browserSettings.showHomeButton) {
                    IconButton(
                        onClick = {
                            if (isBrowserHomePage) {
                                onOpenSidePanel?.invoke()
                            } else {
                                state.navigateToBrowserHome()
                            }
                        },
                        enabled = isBrowserHomePage || onOpenSidePanel != null || state.currentUrl.isNotBlank(),
                        modifier = Modifier
                            .size(40.dp)
                            .testTag(if (isBrowserHomePage) "browser_app_menu_btn" else "browser_home_btn")
                    ) {
                        Icon(
                            imageVector = if (isBrowserHomePage) Icons.Outlined.Menu else Icons.Outlined.Home,
                            contentDescription = if (isBrowserHomePage) {
                                "Open app navigation menu"
                            } else {
                                "Go to browser home"
                            },
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    Spacer(Modifier.width(10.dp))
                }

                // Show the site/security indicator only after navigating; keep the home field clean.
                if (state.currentUrl.isNotBlank()) {
                    val isSecure = state.currentUrl.startsWith("https://", ignoreCase = true)
                    Icon(
                        imageVector = if (isSecure) Icons.Outlined.Lock else Icons.Default.Language,
                        contentDescription = null,
                        tint = if (isSecure) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                }

                BrowserAddressInputSection(
                    addressInputState = state.addressInputState,
                    isAddressBarFocused = state.isAddressBarFocused,
                    alwaysShowFullUrls = browserSettings.alwaysShowFullUrls,
                    onFocusChanged = { focused ->
                        state.isAddressBarFocused = focused
                        onAddressBarFocusChanged?.invoke(focused)
                    },
                    onNavigate = { target -> state.navigateToUrl(target) },
                    modifier = Modifier.weight(1f)
                )

                if (browserSettings.showShieldsIconInToolbar && state.currentUrl.isNotBlank()) {
                    val shieldsUpForCurrent = AdBlockEngine.isShieldsEnabledForUrl(state.currentUrl)
                    IconButton(
                        onClick = { state.showBraveShieldsPanel = true },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("browser_shields_toolbar_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = "Emre Shields",
                            tint = if (shieldsUpForCurrent) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                // Chrome-style tab switcher: a rounded outlined tile with the tab count inside.
                IconButton(
                    onClick = { state.showTabSwitcher = true },
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("browser_tabs_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .border(
                                BorderStroke(1.6.dp, MaterialTheme.colorScheme.onSurface),
                                RoundedCornerShape(5.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (state.browserTabs.size > 99) "99+" else state.browserTabs.size.toString(),
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = if (state.browserTabs.size > 99) 8.sp else 11.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1
                        )
                    }
                }

                // Three-dot Overflow Menu in Browser Top Bar Right Corner
                Box {
                    IconButton(
                        onClick = { state.browserMenuExpanded = true },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("browser_more_menu_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "More browser options",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    BrowserOverflowMenu(
                        state = state,
                        browserSettings = browserSettings,
                        currentSiteIsSaved = currentSiteIsSaved,
                        discoveredCount = discoveredCount,
                        onSwitchToMediaTab = onSwitchToMediaTab,
                        onClose = onClose
                    )
                }
            }
        }
    }
}

@Composable
private fun BrowserOverflowMenu(
    state: DirectBrowserState,
    browserSettings: BrowserSettingsSnapshot,
    currentSiteIsSaved: Boolean,
    discoveredCount: Int,
    onSwitchToMediaTab: () -> Unit,
    onClose: (() -> Unit)?
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    DropdownMenu(
        expanded = state.browserMenuExpanded,
        onDismissRequest = { state.browserMenuExpanded = false },
        modifier = Modifier.testTag("browser_dropdown_menu")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    state.browserMenuExpanded = false
                    state.webViewInstance?.goBack()
                },
                enabled = state.canGoBack,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("browser_menu_back")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back",
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(
                onClick = {
                    state.browserMenuExpanded = false
                    state.webViewInstance?.goForward()
                },
                enabled = state.canGoForward,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("browser_menu_forward")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                    contentDescription = "Forward",
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(
                onClick = {
                    state.browserMenuExpanded = false
                    if (state.isLoading) state.webViewInstance?.stopLoading()
                    else state.webViewInstance?.reload()
                },
                enabled = state.currentUrl.isNotBlank() || state.isLoading,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("browser_menu_reload")
            ) {
                Icon(
                    imageVector = if (state.isLoading) Icons.Outlined.Close else Icons.Outlined.Refresh,
                    contentDescription = if (state.isLoading) "Stop loading" else "Reload",
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        HorizontalDivider()

        DropdownMenuItem(
            text = { Text("Home") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Home,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
            },
            onClick = {
                state.browserMenuExpanded = false
                state.navigateToBrowserHome()
            },
            modifier = Modifier.testTag("browser_menu_home")
        )

        DropdownMenuItem(
            text = {
                Text(
                    if (discoveredCount > 0) "Discovered media ($discoveredCount)" else "Discovered media"
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.PermMedia,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
            },
            onClick = {
                state.browserMenuExpanded = false
                onSwitchToMediaTab()
            },
            modifier = Modifier.testTag("browser_menu_discovered_media")
        )

        DropdownMenuItem(
            text = { Text(if (currentSiteIsSaved) "Remove saved shortcut" else "Save to shortcuts") },
            leadingIcon = {
                Icon(
                    imageVector = if (currentSiteIsSaved) Icons.Default.BookmarkRemove else Icons.Default.BookmarkAdd,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
            },
            enabled = state.currentUrl.isNotBlank(),
            onClick = {
                state.browserMenuExpanded = false
                val targetUrl = state.currentUrl
                val targetTitle = state.pageTitle
                state.coroutineScope.launch {
                    if (currentSiteIsSaved) {
                        state.historyManager.removeSavedSite(targetUrl)
                    } else {
                        state.historyManager.saveSite(targetUrl, targetTitle)
                    }
                }
            },
            modifier = Modifier.testTag("browser_menu_save_shortcut")
        )

        HorizontalDivider()

        DropdownMenuItem(
            text = { Text("Save Bookmark") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
            },
            enabled = state.currentUrl.isNotBlank(),
            onClick = {
                state.browserMenuExpanded = false
                state.saveCurrentPageBookmark()
            },
            modifier = Modifier.testTag("browser_menu_clip_to_vault")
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
            enabled = state.currentUrl.isNotBlank(),
            onClick = {
                state.browserMenuExpanded = false
                if (state.currentUrl.isNotBlank()) {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, state.currentUrl)
                    }
                    runCatching {
                        context.startActivity(
                            Intent.createChooser(shareIntent, "Share URL").apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    }
                }
            },
            modifier = Modifier.testTag("browser_menu_share_url")
        )

        DropdownMenuItem(
            text = { Text("Copy URL") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
            },
            enabled = state.currentUrl.isNotBlank(),
            onClick = {
                state.browserMenuExpanded = false
                if (state.currentUrl.isNotBlank()) {
                    clipboardManager.setText(AnnotatedString(state.currentUrl))
                    Toast.makeText(context, "URL copied", Toast.LENGTH_SHORT).show()
                }
            },
            modifier = Modifier.testTag("browser_menu_copy_url")
        )

        DropdownMenuItem(
            text = { Text("Open in external browser") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
            },
            enabled = state.currentUrl.isNotBlank(),
            onClick = {
                state.browserMenuExpanded = false
                if (state.currentUrl.isNotBlank()) {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(state.currentUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }
                }
            },
            modifier = Modifier.testTag("browser_menu_open_external")
        )

        HorizontalDivider()

        DropdownMenuItem(
            text = { Text("Desktop site") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.DesktopWindows,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
            },
            trailingIcon = {
                Icon(
                    imageVector = if (state.isDesktopMode) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = {
                state.browserMenuExpanded = false
                state.isDesktopMode = !state.isDesktopMode
            },
            modifier = Modifier.testTag("browser_menu_desktop_site")
        )

        if (browserSettings.readerModeAvailable && state.currentUrl.isNotBlank()) {
            DropdownMenuItem(
                text = { Text("Simplified view") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.MenuBook,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                },
                onClick = {
                    state.browserMenuExpanded = false
                    state.webViewInstance?.evaluateJavascript(AdBlockEngine.getReaderModeScript(), null)
                },
                modifier = Modifier.testTag("browser_menu_reader_mode")
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .testTag("browser_menu_zoom_controls"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Zoom",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            IconButton(
                onClick = {
                    state.applyPageZoom(
                        stepBrowserZoomPercent(state.pageZoomPercent, -BROWSER_ZOOM_STEP_PERCENT)
                    )
                },
                enabled = state.currentUrl.isNotBlank() &&
                    state.webViewInstance != null &&
                    state.pageZoomPercent > BROWSER_MIN_ZOOM_PERCENT,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("browser_menu_zoom_out")
            ) {
                Icon(
                    imageVector = Icons.Default.Remove,
                    contentDescription = "Zoom out",
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = "${state.pageZoomPercent}%",
                modifier = Modifier
                    .widthIn(min = 48.dp)
                    .clickable(
                        enabled = state.currentUrl.isNotBlank() &&
                            state.webViewInstance != null &&
                            state.pageZoomPercent != 100
                    ) {
                        state.applyPageZoom(100)
                    }
                    .testTag("browser_menu_zoom_reset")
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
            IconButton(
                onClick = {
                    state.applyPageZoom(
                        stepBrowserZoomPercent(state.pageZoomPercent, BROWSER_ZOOM_STEP_PERCENT)
                    )
                },
                enabled = state.currentUrl.isNotBlank() &&
                    state.webViewInstance != null &&
                    state.pageZoomPercent < BROWSER_MAX_ZOOM_PERCENT,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("browser_menu_zoom_in")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = "Zoom in",
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        HorizontalDivider()

        DropdownMenuItem(
            text = { Text("Emre Shields") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
            },
            onClick = {
                state.browserMenuExpanded = false
                state.showBraveShieldsPanel = true
            },
            modifier = Modifier.testTag("browser_menu_brave_shields")
        )

        DropdownMenuItem(
            text = { Text("Browser settings") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
            },
            onClick = {
                state.browserMenuExpanded = false
                state.browserSettingsInitialRoute = BraveSettingsRoute.MAIN
                state.showBrowserSettings = true
            },
            modifier = Modifier.testTag("browser_menu_settings")
        )

        if (onClose != null) {
            DropdownMenuItem(
                text = { Text("Close browser") },
                leadingIcon = {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                },
                onClick = {
                    state.browserMenuExpanded = false
                    state.performBrowserExitCleanup(clearTabs = true)
                    onClose.invoke()
                },
                modifier = Modifier.testTag("browser_menu_close_browser")
            )
        }
    }
}

/**
 * Isolated recomposition scope for address-bar typing so each keystroke does not
 * recompose DirectBrowserView or its WebView host.
 */
@Composable
private fun BrowserAddressInputSection(
    addressInputState: MutableState<String>,
    isAddressBarFocused: Boolean,
    alwaysShowFullUrls: Boolean = false,
    onFocusChanged: (Boolean) -> Unit,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val addressInput = addressInputState.value
    val displayedAddress = remember(addressInput, isAddressBarFocused, alwaysShowFullUrls) {
        if (isAddressBarFocused || alwaysShowFullUrls || addressInput.isBlank()) {
            addressInput
        } else {
            AdBlockEngine.normalizeHost(addressInput).ifBlank { addressInput }
        }
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (addressInput.isEmpty()) {
                Text(
                    text = "Search or type URL",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = displayedAddress,
                onValueChange = { addressInputState.value = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go
                ),
                keyboardActions = KeyboardActions(
                    onGo = { onNavigate(addressInputState.value) }
                ),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focusState ->
                        onFocusChanged(focusState.isFocused)
                    }
                    .testTag("browser_address_input")
            )
        }

        if (isAddressBarFocused && addressInput.isNotEmpty()) {
            IconButton(
                onClick = { addressInputState.value = "" },
                modifier = Modifier
                    .size(32.dp)
                    .testTag("browser_address_clear_btn")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Clear address",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        if (isAddressBarFocused && addressInput.isNotBlank()) {
            IconButton(
                onClick = { onNavigate(addressInputState.value) },
                modifier = Modifier
                    .size(32.dp)
                    .testTag("browser_go_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                    contentDescription = "Go",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

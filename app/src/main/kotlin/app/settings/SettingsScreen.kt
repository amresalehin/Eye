package com.amresalehin.emre.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Restore
import com.amresalehin.emre.widgets.EmreWidgetPickerSheet
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.storage.AppStorageCleanupManager
import com.amresalehin.emre.search.FuzzySearchMatcher
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior

private data class SettingsTileEntry(
    val title: String,
    val routeKey: String,
    val icon: ImageVector,
    val keywords: List<String> = emptyList()
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    theme: String,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    onTheme: (String) -> Unit,
    onSettings: (String) -> Unit,
    onMenuClick: () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        if (AppStorageCleanupManager.getCachedBreakdown() == null) {
            runCatching { AppStorageCleanupManager.inspectStorage(context) }
        }
    }

    var query by remember { mutableStateOf("") }

    val themeMatches = query.isBlank() ||
        FuzzySearchMatcher.matches("Theme", query) ||
        FuzzySearchMatcher.matches("Dark", query) ||
        FuzzySearchMatcher.matches("Light", query) ||
        FuzzySearchMatcher.matches("System", query)

    val allTiles = remember {
        listOf(
            SettingsTileEntry(
                title = "Folders",
                routeKey = "Folders",
                icon = Icons.Outlined.Folder,
                keywords = listOf("Folders", "Hidden Folders", "Device Folders", "Individual Folders", "Visibility")
            ),
            SettingsTileEntry(
                title = "People",
                routeKey = "People",
                icon = Icons.Outlined.Person,
                keywords = listOf("People", "Faces", "Persons", "Clusters")
            ),
            SettingsTileEntry(
                title = "AI",
                routeKey = "AI & API Key",
                icon = Icons.Outlined.AutoAwesome,
                keywords = listOf("AI & API Key", "Cloud", "Local Models", "VLM", "OCR")
            ),
            SettingsTileEntry(
                title = "Search",
                routeKey = "Search",
                icon = Icons.Outlined.Search,
                keywords = listOf("Search", "OCR", "Semantic", "Fuzzy", "Natural Language", "Q&A", "Relevance", "Filters", "History")
            ),
            SettingsTileEntry(
                title = "Indexing",
                routeKey = "Indexing Status",
                icon = Icons.Outlined.Storage,
                keywords = listOf("Indexing Status", "Scan", "OCR", "Faces", "Semantic")
            ),
            SettingsTileEntry(
                title = "Speech",
                routeKey = "Speech to Text",
                icon = Icons.Outlined.Audiotrack,
                keywords = listOf("Speech to Text", "STT", "Whisper", "Transcribe", "Voice", "Audio", "Transcript", "Dictate")
            ),
            SettingsTileEntry(
                title = "Metadata",
                routeKey = "Metadata & Sidecars",
                icon = Icons.Outlined.Tune,
                keywords = listOf("Metadata & Sidecars", "EXIF", "XMP", "IPTC", "C2PA", "Sidecar", "GPS", "ExifTool")
            ),
            SettingsTileEntry(
                title = "Batch Organizer",
                routeKey = "Batch Organizer",
                icon = Icons.Outlined.DriveFileMove,
                keywords = listOf("Batch Organizer", "Rename", "Organize", "Workflow", "Watcher", "Automation", "EXIF", "GPX", "SMB", "Tasker", "WebP")
            ),
            SettingsTileEntry(
                title = "Date Fixer",
                routeKey = "Date Fixer",
                icon = Icons.Outlined.Schedule,
                keywords = listOf("Date Fixer", "EXIF", "QuickTime", "WhatsApp", "Filename", "UTC", "Creation Date", "Google Takeout", "Meta", "Snapchat", "ExifTool", "Undo")
            ),
            SettingsTileEntry(
                title = "Storage",
                routeKey = "Storage & Clear Data",
                icon = Icons.Outlined.DeleteSweep,
                keywords = listOf("Storage & Clear Data", "Cache", "Clear Data", "Temp", "Junk", "Cleanup", "Models")
            ),
            SettingsTileEntry(
                title = "Backup",
                routeKey = "Backup & Restore",
                icon = Icons.Outlined.Restore,
                keywords = listOf("Backup & Restore", "Export", "Import", "Migration")
            ),
            SettingsTileEntry(
                title = "Widgets",
                routeKey = "Widgets",
                icon = Icons.Outlined.Apps,
                keywords = listOf("Home Screen", "Widgets", "Photo Frame", "Search", "Quick Actions", "Pulse")
            ),
            SettingsTileEntry(
                title = "About",
                routeKey = "About",
                icon = Icons.Outlined.Info,
                keywords = listOf("Version", "GitHub", "Creator", "Amre", "Emre")
            )
        )
    }

    val filteredTiles = remember(query, allTiles) {
        if (query.isBlank()) {
            allTiles
        } else {
            allTiles.filter { entry ->
                FuzzySearchMatcher.matches(entry.title, query) ||
                    entry.keywords.any { kw -> FuzzySearchMatcher.matches(kw, query) }
            }
        }
    }

    val tileRows = remember(filteredTiles) { filteredTiles.chunked(2) }
    val hasAnyResult = themeMatches || filteredTiles.isNotEmpty()
    var showWidgetsSheet by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            flingBehavior = rememberGalleryFlingBehavior(),
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(
                top = topContentPadding + 64.dp,
                bottom = bottomContentPadding
            )
        ) {
            if (!hasAnyResult && query.isNotBlank()) {
                item(key = "settings_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(56.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Outlined.SearchOff,
                                        contentDescription = null,
                                        modifier = Modifier.size(28.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "No settings found",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "No settings match \"$query\"",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (themeMatches) {
                item(key = "settings_theme_card") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        tonalElevation = 2.dp,
                        shadowElevation = 3.5.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = when (theme) {
                                            "dark" -> Icons.Outlined.DarkMode
                                            "light" -> Icons.Outlined.LightMode
                                            else -> Icons.Outlined.BrightnessAuto
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(
                                    text = "Theme",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.height(40.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val isLight = theme == "light"
                                    val isDark = theme == "dark"
                                    val isAuto = !isLight && !isDark

                                    Surface(
                                        onClick = { onTheme("system") },
                                        shape = CircleShape,
                                        color = if (isAuto) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .testTag("settings_theme_auto")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Outlined.BrightnessAuto,
                                                contentDescription = "Auto theme",
                                                tint = if (isAuto) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    Spacer(Modifier.width(2.dp))

                                    Surface(
                                        onClick = { onTheme("light") },
                                        shape = CircleShape,
                                        color = if (isLight) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .testTag("settings_theme_light")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Outlined.LightMode,
                                                contentDescription = "Light mode",
                                                tint = if (isLight) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    Spacer(Modifier.width(2.dp))

                                    Surface(
                                        onClick = { onTheme("dark") },
                                        shape = CircleShape,
                                        color = if (isDark) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .testTag("settings_theme_dark")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Outlined.DarkMode,
                                                contentDescription = "Dark mode",
                                                tint = if (isDark) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            items(tileRows, key = { row -> row.joinToString("_") { it.routeKey } }) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { entry ->
                        SettingsGridTile(
                            entry = entry,
                            onClick = {
                                if (entry.routeKey == "Widgets") {
                                    showWidgetsSheet = true
                                } else {
                                    onSettings(entry.routeKey)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (row.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // Match the Discover page's floating search pill geometry and placement.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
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
                        .padding(start = 4.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onMenuClick, modifier = Modifier.size(44.dp)) {
                        Icon(
                            Icons.Outlined.Menu,
                            contentDescription = "Open navigation menu",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(start = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Search,
                            contentDescription = "Search settings",
                            modifier = Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    "Search settings…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "Clear search",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
        if (showWidgetsSheet) {
            EmreWidgetPickerSheet(onDismiss = { showWidgetsSheet = false })
        }
    }
}

@Composable
private fun SettingsGridTile(
    entry: SettingsTileEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("settings_tile_${entry.routeKey.lowercase().replace(" ", "_")}"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 3.5.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = entry.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.data.FuzzySearchMatcher

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    total: Int,
    theme: String,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    onTheme: (String) -> Unit,
    onRefresh: () -> Unit,
    onSettings: (String) -> Unit,
    onPermissionSettings: () -> Unit,
    onMenuClick: () -> Unit
) {
    var query by remember { mutableStateOf("") }

    val viewOptionsQueryMatch = query.isBlank() ||
        FuzzySearchMatcher.matches("Hidden Folders", query) ||
        FuzzySearchMatcher.matches("Individual Folders", query)

    val backupQueryMatch = query.isBlank() ||
        FuzzySearchMatcher.matches("Export", query) ||
        FuzzySearchMatcher.matches("Import", query) ||
        FuzzySearchMatcher.matches("Migration", query)

    val storageQueryMatch = query.isBlank() ||
        FuzzySearchMatcher.matches("Cache", query) ||
        FuzzySearchMatcher.matches("Clear Data", query) ||
        FuzzySearchMatcher.matches("Temp", query) ||
        FuzzySearchMatcher.matches("Junk", query) ||
        FuzzySearchMatcher.matches("Cleanup", query) ||
        FuzzySearchMatcher.matches("Models", query)

    val metadataQueryMatch = query.isBlank() ||
        FuzzySearchMatcher.matches("EXIF", query) ||
        FuzzySearchMatcher.matches("XMP", query) ||
        FuzzySearchMatcher.matches("IPTC", query) ||
        FuzzySearchMatcher.matches("C2PA", query) ||
        FuzzySearchMatcher.matches("Sidecar", query) ||
        FuzzySearchMatcher.matches("GPS", query)

    var showMetadataSettingsDialog by remember { mutableStateOf(false) }

    val entries = listOf(
        "Theme" to Icons.Default.Palette,
        "View Options" to Icons.Default.Visibility,
        "AI & API Key" to Icons.Outlined.AutoAwesome,
        "Indexing Status" to Icons.Default.Storage,
        "Metadata & Sidecars" to Icons.Default.Tune,
        "Storage & Clear Data" to Icons.Default.DeleteSweep,
        "Backup & Restore" to Icons.Default.Restore,
        "About" to Icons.Default.Info
    ).filter {
        query.isBlank() ||
            FuzzySearchMatcher.matches(it.first, query) ||
            (it.first == "View Options" && viewOptionsQueryMatch) ||
            (it.first == "Storage & Clear Data" && storageQueryMatch) ||
            (it.first == "Backup & Restore" && backupQueryMatch) ||
            (it.first == "Metadata & Sidecars" && metadataQueryMatch)
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(
                top = topContentPadding + 64.dp,
                bottom = bottomContentPadding
            )
        ) {
            if (entries.isEmpty() && query.isNotBlank()) {
                item {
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
                                        Icons.Default.SearchOff,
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

            items(entries) { (label, icon) ->
                if (label == "Theme") {
                    ElevatedCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            when (theme) {
                                                "dark" -> Icons.Default.DarkMode
                                                "light" -> Icons.Default.LightMode
                                                else -> Icons.Default.BrightnessAuto
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(24.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                Spacer(Modifier.width(14.dp))
                                Column {
                                    Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        when (theme) {
                                            "dark" -> "Dark"
                                            "light" -> "Light"
                                            else -> "System"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            // Three-way theme selector: follow the device, or choose a fixed palette.
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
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
                                        color = if (isAuto) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                                        modifier = Modifier.size(34.dp).testTag("settings_theme_auto")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Default.BrightnessAuto,
                                                contentDescription = "Auto theme",
                                                tint = if (isAuto) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    Spacer(Modifier.width(2.dp))

                                    Surface(
                                        onClick = { onTheme("light") },
                                        shape = CircleShape,
                                        color = if (isLight) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                                        modifier = Modifier.size(34.dp).testTag("settings_theme_light")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Default.LightMode,
                                                contentDescription = "Light mode",
                                                tint = if (isLight) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    Spacer(Modifier.width(2.dp))

                                    Surface(
                                        onClick = { onTheme("dark") },
                                        shape = CircleShape,
                                        color = if (isDark) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                                        modifier = Modifier.size(34.dp).testTag("settings_theme_dark")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Default.DarkMode,
                                                contentDescription = "Dark mode",
                                                tint = if (isDark) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    ElevatedCard(
                        onClick = {
                            if (label == "Metadata & Sidecars") {
                                showMetadataSettingsDialog = true
                            } else {
                                onSettings(label)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_tile_${label.lowercase().replace(" ", "_")}"),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        )
                    ) {
                        Row(
                            Modifier.padding(horizontal = 18.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(24.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    when (label) {
                                        "View Options" -> "Hidden files & folder visibility"
                                        "AI & API Key" -> "Configure Cloud or Local Models"
                                        "OCR Settings" -> "Google ML Kit (multi-language) & Tesseract models"
                                        "Indexing Status" -> "Local MediaStore scan & OCR status"
                                        "Metadata & Sidecars" -> "EXIF/XMP/IPTC, C2PA, sidecar sync & privacy share"
                                        "Storage & Clear Data" -> "Manage caches, temp files & downloaded models"
                                        "Backup & Restore" -> "Export & restore AI, faces, OCR & albums"
                                        "About" -> "Emre Gallery · 0.1.0"
                                        else -> ""
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // Match the Albums page's floating search pill geometry and placement.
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
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(start = 4.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onMenuClick, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.Menu, contentDescription = "Open navigation menu", tint = MaterialTheme.colorScheme.onSurface)
                    }
                    Row(
                        modifier = Modifier.weight(1f).fillMaxHeight().padding(start = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = "Search settings",
                            modifier = Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text("Search settings…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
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
                                Icon(Icons.Default.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMetadataSettingsDialog) {
        MetadataSettingsDialog(onDismiss = { showMetadataSettingsDialog = false })
    }
}

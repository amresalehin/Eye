package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.data.SearchSettings
import com.amresalehin.emregallery.data.SearchSettingsStore

/**
 * Dedicated Settings screen for controlling Gallery Search sources, matching strategies,
 * ranking behavior, and history.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SearchSettingsScreen(
    onClearHistory: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val settings by remember(context) { SearchSettingsStore.settingsFlow(context) }.collectAsState()
    var historyCleared by remember { mutableStateOf(false) }

    fun updateSettings(transform: (SearchSettings) -> SearchSettings) {
        SearchSettingsStore.update(context, transform)
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 68.dp,
                bottom = 36.dp + navBarBottom
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                SearchSettingsSectionHeader(title = "Search Sources")
                Spacer(Modifier.height(8.dp))
                SearchSourceTilesGrid(
                    settings = settings,
                    onUpdate = ::updateSettings
                )
            }

            item {
                SearchSettingsSectionHeader(title = "Matching & Intelligence")
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SearchToggleRow(
                            icon = Icons.Filled.TextFields,
                            title = "Fuzzy & Typo Tolerance",
                            checked = settings.fuzzyMatchingEnabled,
                            testTag = "search_toggle_fuzzy",
                            onCheckedChange = { v -> updateSettings { it.copy(fuzzyMatchingEnabled = v) } }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        SearchToggleRow(
                            icon = Icons.Filled.Language,
                            title = "Natural Language Parsing",
                            checked = settings.naturalLanguageParsingEnabled,
                            testTag = "search_toggle_nl",
                            onCheckedChange = { v -> updateSettings { it.copy(naturalLanguageParsingEnabled = v) } }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        SearchToggleRow(
                            icon = Icons.Outlined.AutoAwesome,
                            title = "Grounded AI Q&A",
                            checked = settings.aiGroundedQaEnabled,
                            testTag = "search_toggle_ai_qa",
                            onCheckedChange = { v -> updateSettings { it.copy(aiGroundedQaEnabled = v) } }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        SearchToggleRow(
                            icon = Icons.Filled.Tag,
                            title = "Match Badges & OCR Snippets",
                            checked = settings.showMatchBadges,
                            testTag = "search_toggle_match_badges",
                            onCheckedChange = { v -> updateSettings { it.copy(showMatchBadges = v) } }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        SearchToggleRow(
                            icon = Icons.Filled.VideoLibrary,
                            title = "Video Face Matches",
                            checked = settings.includeVideoFaces,
                            testTag = "search_toggle_video_faces",
                            onCheckedChange = { v -> updateSettings { it.copy(includeVideoFaces = v) } }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        SearchToggleRow(
                            icon = Icons.Filled.Storage,
                            title = "Include Archived Media",
                            checked = settings.includeArchivedMedia,
                            testTag = "search_toggle_archived",
                            onCheckedChange = { v -> updateSettings { it.copy(includeArchivedMedia = v) } }
                        )
                    }
                }
            }

            item {
                SearchSettingsSectionHeader(title = "Ranking & History")
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SearchToggleRow(
                            icon = Icons.Filled.SortByAlpha,
                            title = "Prefer Relevance Ranking",
                            checked = settings.preferRelevanceSort,
                            testTag = "search_toggle_relevance",
                            onCheckedChange = { v -> updateSettings { it.copy(preferRelevanceSort = v) } }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        SearchToggleRow(
                            icon = Icons.Filled.GridView,
                            title = "Flatten Date Groups on Relevance",
                            checked = settings.flattenGroupingOnRelevance,
                            testTag = "search_toggle_flatten_relevance",
                            onCheckedChange = { v -> updateSettings { it.copy(flattenGroupingOnRelevance = v) } }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        SearchToggleRow(
                            icon = Icons.Filled.History,
                            title = "Save Recent Searches",
                            checked = settings.saveRecentSearches,
                            testTag = "search_toggle_recent_history",
                            onCheckedChange = { v -> updateSettings { it.copy(saveRecentSearches = v) } }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Surface(
                            onClick = {
                                onClearHistory()
                                historyCleared = true
                            },
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("search_settings_clear_history")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteSweep,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = if (historyCleared) "Search History Cleared" else "Clear Recent Searches",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        // Floating header matching Backup & Restore and Storage & Data.
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .size(44.dp)
                    .testTag("search_settings_back_button")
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
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )
            ) {
                Text(
                    text = "Search",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }

            Surface(
                onClick = { SearchSettingsStore.reset(context) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .size(44.dp)
                    .testTag("search_settings_reset_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.RestartAlt,
                        contentDescription = "Reset defaults",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

/**
 * Reusable compact Search Settings section embedded inside the Search View Options bottom sheet.
 * Shares the same reactive [SearchSettingsStore] backing state as [SearchSettingsScreen].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchSettingsSheetSection(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settings by remember(context) { SearchSettingsStore.settingsFlow(context) }.collectAsState()

    fun updateSettings(transform: (SearchSettings) -> SearchSettings) {
        SearchSettingsStore.update(context, transform)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Search Sources",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        SearchSourceTilesGrid(
            settings = settings,
            onUpdate = ::updateSettings
        )

        Text(
            text = "Search Behaviour",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SearchToggleRow(
                    icon = Icons.Filled.TextFields,
                    title = "Fuzzy Matching",
                    checked = settings.fuzzyMatchingEnabled,
                    testTag = "sheet_search_toggle_fuzzy",
                    onCheckedChange = { v -> updateSettings { it.copy(fuzzyMatchingEnabled = v) } }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                SearchToggleRow(
                    icon = Icons.Filled.Language,
                    title = "Natural Language",
                    checked = settings.naturalLanguageParsingEnabled,
                    testTag = "sheet_search_toggle_nl",
                    onCheckedChange = { v -> updateSettings { it.copy(naturalLanguageParsingEnabled = v) } }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                SearchToggleRow(
                    icon = Icons.Outlined.AutoAwesome,
                    title = "Grounded AI Q&A",
                    checked = settings.aiGroundedQaEnabled,
                    testTag = "sheet_search_toggle_ai_qa",
                    onCheckedChange = { v -> updateSettings { it.copy(aiGroundedQaEnabled = v) } }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                SearchToggleRow(
                    icon = Icons.Filled.Tag,
                    title = "Match Badges & Snippets",
                    checked = settings.showMatchBadges,
                    testTag = "sheet_search_toggle_badges",
                    onCheckedChange = { v -> updateSettings { it.copy(showMatchBadges = v) } }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                SearchToggleRow(
                    icon = Icons.Filled.SortByAlpha,
                    title = "Prefer Relevance Sort",
                    checked = settings.preferRelevanceSort,
                    testTag = "sheet_search_toggle_relevance",
                    onCheckedChange = { v -> updateSettings { it.copy(preferRelevanceSort = v) } }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                SearchToggleRow(
                    icon = Icons.Filled.Storage,
                    title = "Include Archived",
                    checked = settings.includeArchivedMedia,
                    testTag = "sheet_search_toggle_archived",
                    onCheckedChange = { v -> updateSettings { it.copy(includeArchivedMedia = v) } }
                )
            }
        }
    }
}

private data class SearchSourceOption(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean,
    val testTag: String,
    val onClick: () -> Unit
)

@Composable
private fun SearchSourceTilesGrid(
    settings: SearchSettings,
    onUpdate: ((SearchSettings) -> SearchSettings) -> Unit
) {
    val options = listOf(
        SearchSourceOption(
            label = "Filename",
            icon = Icons.Outlined.Folder,
            selected = settings.includeFilenameAndFolder,
            testTag = "search_source_filename",
            onClick = { onUpdate { it.copy(includeFilenameAndFolder = !it.includeFilenameAndFolder) } }
        ),
        SearchSourceOption(
            label = "OCR Text",
            icon = Icons.Filled.Description,
            selected = settings.includeOcrText,
            testTag = "search_source_ocr",
            onClick = { onUpdate { it.copy(includeOcrText = !it.includeOcrText) } }
        ),
        SearchSourceOption(
            label = "AI Metadata",
            icon = Icons.Outlined.AutoAwesome,
            selected = settings.includeAiMetadata,
            testTag = "search_source_ai",
            onClick = { onUpdate { it.copy(includeAiMetadata = !it.includeAiMetadata) } }
        ),
        SearchSourceOption(
            label = "Visual Semantic",
            icon = Icons.Filled.Image,
            selected = settings.includeVisualSemantic,
            testTag = "search_source_semantic",
            onClick = { onUpdate { it.copy(includeVisualSemantic = !it.includeVisualSemantic) } }
        ),
        SearchSourceOption(
            label = "Knowledge",
            icon = Icons.Filled.Layers,
            selected = settings.includeKnowledgeSemantic,
            testTag = "search_source_knowledge",
            onClick = { onUpdate { it.copy(includeKnowledgeSemantic = !it.includeKnowledgeSemantic) } }
        ),
        SearchSourceOption(
            label = "People",
            icon = Icons.Outlined.Person,
            selected = settings.includePeopleAndFaces,
            testTag = "search_source_people",
            onClick = { onUpdate { it.copy(includePeopleAndFaces = !it.includePeopleAndFaces) } }
        ),
        SearchSourceOption(
            label = "Places",
            icon = Icons.Outlined.LocationOn,
            selected = settings.includePlaces,
            testTag = "search_source_places",
            onClick = { onUpdate { it.copy(includePlaces = !it.includePlaces) } }
        ),
        SearchSourceOption(
            label = "Notes",
            icon = Icons.Filled.Notes,
            selected = settings.includeNotes,
            testTag = "search_source_notes",
            onClick = { onUpdate { it.copy(includeNotes = !it.includeNotes) } }
        ),
        SearchSourceOption(
            label = "Colors",
            icon = Icons.Filled.Palette,
            selected = settings.includeColors,
            testTag = "search_source_colors",
            onClick = { onUpdate { it.copy(includeColors = !it.includeColors) } }
        ),
        SearchSourceOption(
            label = "Albums & Tags",
            icon = Icons.Filled.LocalOffer,
            selected = settings.includeAlbumsAndTags,
            testTag = "search_source_albums_tags",
            onClick = { onUpdate { it.copy(includeAlbumsAndTags = !it.includeAlbumsAndTags) } }
        )
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.chunked(3).forEach { rowOptions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowOptions.forEach { option ->
                    SearchSourceTile(
                        label = option.label,
                        icon = option.icon,
                        selected = option.selected,
                        testTag = option.testTag,
                        modifier = Modifier.weight(1f),
                        onClick = option.onClick
                    )
                }
                repeat(3 - rowOptions.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SearchSourceTile(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val container = if (selected) {
        MaterialTheme.colorScheme.inverseSurface
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val content = if (selected) {
        MaterialTheme.colorScheme.inverseOnSurface
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = container,
        contentColor = content,
        border = if (selected) {
            null
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        modifier = modifier
            .height(72.dp)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.height(3.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = label,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = 11.sp,
                    color = content,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun SearchToggleRow(
    icon: ImageVector,
    title: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        onClick = { onCheckedChange(!checked) },
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
        }
    }
}

@Composable
private fun SearchSettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

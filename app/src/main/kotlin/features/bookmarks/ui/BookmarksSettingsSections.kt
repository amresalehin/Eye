package com.amresalehin.emre.bookmarks

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.ai.settings.AiExactPromptPreviewCard
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import java.util.Locale

@Composable
internal fun BookmarksSearchModeCard(
    context: Context,
    settings: WebClipperSettings
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bookmarks_settings_search_mode_pill")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SettingsSectionHeader("Search Mode")
            BookmarkPillSwitchTrack {
                BookmarkSearchMode.entries.forEach { mode ->
                    val selected = settings.searchMode == mode
                    BookmarkPillSwitchItem(
                        selected = selected,
                        onClick = {
                            WebClipperEngine.updateSettings(context) { it.copy(searchMode = mode) }
                        },
                        modifier = Modifier.testTag("bookmarks_settings_search_mode_${mode.key}")
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BookmarksDuplicatePolicyCard(
    context: Context,
    settings: WebClipperSettings
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SettingsSectionHeader("Duplicate URLs")
            FileToolScrollableChoicePillRow(
                options = DuplicateClipPolicy.entries,
                selectedOption = settings.duplicatePolicy,
                labelFor = { it.label },
                onSelect = { policy ->
                    WebClipperEngine.updateSettings(context) { it.copy(duplicatePolicy = policy) }
                }
            )
        }
    }
}

@Composable
internal fun BookmarksCaptureTogglesCard(
    context: Context,
    settings: WebClipperSettings
) {
    val toggleRows = listOf<Triple<String, Boolean, (Boolean) -> Unit>>(
        Triple("Cache images offline", settings.downloadImagesOffline) { enabled: Boolean ->
            WebClipperEngine.updateSettings(context) { it.copy(downloadImagesOffline = enabled) }
        },
        Triple("Auto-archive when read", settings.autoArchiveOnRead) { enabled: Boolean ->
            WebClipperEngine.updateSettings(context) { it.copy(autoArchiveOnRead = enabled) }
        },
        Triple("Offline archive (.mht)", settings.saveOfflineArchive) { enabled: Boolean ->
            WebClipperEngine.updateSettings(context) { it.copy(saveOfflineArchive = enabled) }
        },
        Triple("Auto AI enrichment", settings.autoAiEnrichment) { enabled: Boolean ->
            WebClipperEngine.updateSettings(context) { it.copy(autoAiEnrichment = enabled) }
        },
        Triple("Include existing tags", settings.aiEnrichmentIncludeExistingTags) { enabled: Boolean ->
            WebClipperEngine.updateSettings(context) { it.copy(aiEnrichmentIncludeExistingTags = enabled) }
        },
        Triple("Use in-app browser cookies", settings.useBrowserCookies) { enabled: Boolean ->
            WebClipperEngine.updateSettings(context) { it.copy(useBrowserCookies = enabled) }
        }
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 4.dp)) {
                SettingsSectionHeader("Capture & Reading")
            }
            toggleRows.forEachIndexed { index, (title, checked, onChanged) ->
                SettingsToggleRow(
                    title = title,
                    checked = checked,
                    onCheckedChange = onChanged
                )
                if (index < toggleRows.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                    )
                }
            }
        }
    }
}

@Composable
internal fun BookmarksAiPromptSection(
    context: Context,
    settings: WebClipperSettings,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    var bookmarkSystemPromptInput by remember(settings.aiEnrichmentSystemPrompt) {
        mutableStateOf(settings.aiEnrichmentSystemPrompt)
    }
    var bookmarkPromptInput by remember(settings.aiEnrichmentPrompt) {
        mutableStateOf(settings.aiEnrichmentPrompt)
    }
    var bookmarkPromptSaveMessage by remember { mutableStateOf<String?>(null) }

    val isPromptCustomized = settings.aiEnrichmentSystemPrompt != DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT ||
        settings.aiEnrichmentPrompt != DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT ||
        settings.aiEnrichmentFinalPromptOverride.isNotBlank()

    CollapsibleSettingsCard(
        title = "AI Enhancement Prompt",
        summary = if (isPromptCustomized) "Custom" else "Default",
        expanded = expanded,
        onToggle = onToggle
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            EmreTextField(
                value = bookmarkSystemPromptInput,
                onValueChange = {
                    bookmarkSystemPromptInput = it
                    bookmarkPromptSaveMessage = null
                },
                label = { Text("System prompt") },
                minLines = 2,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bookmark_ai_enrichment_system_prompt_input")
            )
            EmreTextField(
                value = bookmarkPromptInput,
                onValueChange = {
                    bookmarkPromptInput = it
                    bookmarkPromptSaveMessage = null
                },
                label = { Text("User prompt template") },
                minLines = 4,
                maxLines = 10,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bookmark_ai_enrichment_prompt_input")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = {
                        keyboardController?.hide()
                        WebClipperEngine.updateSettings(context) {
                            it.copy(
                                aiEnrichmentSystemPrompt = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT,
                                aiEnrichmentPrompt = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                            )
                        }
                        bookmarkSystemPromptInput = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                        bookmarkPromptInput = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                        bookmarkPromptSaveMessage = "Default restored"
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("bookmark_ai_enrichment_prompt_reset")
                ) { Text("Reset") }
                Button(
                    onClick = {
                        keyboardController?.hide()
                        val savedSystem = bookmarkSystemPromptInput.trim().ifBlank {
                            DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                        }
                        val saved = bookmarkPromptInput.trim().ifBlank {
                            DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                        }
                        WebClipperEngine.updateSettings(context) {
                            it.copy(
                                aiEnrichmentSystemPrompt = savedSystem,
                                aiEnrichmentPrompt = saved
                            )
                        }
                        bookmarkSystemPromptInput = savedSystem
                        bookmarkPromptInput = saved
                        bookmarkPromptSaveMessage = "Saved"
                    },
                    enabled = bookmarkPromptInput.trim() != settings.aiEnrichmentPrompt.trim() ||
                        bookmarkSystemPromptInput.trim() != settings.aiEnrichmentSystemPrompt.trim(),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("bookmark_ai_enrichment_prompt_save")
                ) { Text("Save") }
            }
            bookmarkPromptSaveMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("bookmark_ai_enrichment_prompt_feedback")
                )
            }
            val (_, defaultSheetPreviewUser) = remember(settings, bookmarkSystemPromptInput, bookmarkPromptInput) {
                WebClipperEngine.previewAiEnrichmentRequest(
                    settings = settings,
                    systemPromptOverride = bookmarkSystemPromptInput,
                    userPromptOverride = bookmarkPromptInput,
                    finalPromptOverride = ""
                )
            }
            val (previewSys, previewUser) = remember(settings, bookmarkSystemPromptInput, bookmarkPromptInput) {
                WebClipperEngine.previewAiEnrichmentRequest(
                    settings = settings,
                    systemPromptOverride = bookmarkSystemPromptInput,
                    userPromptOverride = bookmarkPromptInput
                )
            }
            AiExactPromptPreviewCard(
                title = "Prompt Preview",
                systemPromptText = previewSys,
                promptLabel = "Final user prompt",
                promptText = previewUser,
                isCustomOverride = settings.aiEnrichmentFinalPromptOverride.isNotBlank(),
                onSave = { sys, finalPrompt ->
                    val savedSystem = sys?.trim().orEmpty().ifBlank {
                        DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                    }
                    val trimmedFinal = finalPrompt.trim()
                    val overrideToSave = if (trimmedFinal == defaultSheetPreviewUser.trim()) "" else trimmedFinal
                    WebClipperEngine.updateSettings(context) {
                        it.copy(
                            aiEnrichmentSystemPrompt = savedSystem,
                            aiEnrichmentFinalPromptOverride = overrideToSave
                        )
                    }
                    bookmarkSystemPromptInput = savedSystem
                },
                onReset = {
                    WebClipperEngine.updateSettings(context) {
                        it.copy(
                            aiEnrichmentSystemPrompt = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT,
                            aiEnrichmentFinalPromptOverride = ""
                        )
                    }
                    bookmarkSystemPromptInput = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                },
                testTag = "bookmark_sheet_exact_prompt_preview"
            )
        }
    }
}

@Composable
internal fun BookmarksAutoRulesCard(
    settings: WebClipperSettings,
    onAddRuleClick: () -> Unit,
    onEditRuleClick: (WebClipRule) -> Unit,
    onDeleteRuleClick: (WebClipRule) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    SettingsSectionHeader("Auto-Rules (${settings.rules.size})")
                }
                TextButton(onClick = onAddRuleClick) {
                    Text("Add", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                }
            }
            if (settings.rules.isEmpty()) {
                Text(
                    text = "No auto-rules yet",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                )
            } else {
                settings.rules.forEachIndexed { index, rule ->
                    val conditions = buildList {
                        add(rule.trigger.label)
                        if (rule.urlContains.isNotBlank()) add("URL: ${rule.urlContains}")
                        if (rule.titleContains.isNotBlank()) add("Title: ${rule.titleContains}")
                        if (rule.hasTag.isNotBlank()) add(rule.hasTag)
                        rule.clipTypeFilter?.let { add(it.uppercase(Locale.ROOT)) }
                    }.joinToString(" · ")
                    val listName = rule.addToListId?.let { id ->
                        WebClipperEngine.formatListDisplayPath(settings.lists, id).takeIf { it.isNotBlank() }
                    }
                    val actions = buildList {
                        if (rule.addTags.isNotEmpty()) add(rule.addTags.joinToString(" "))
                        listName?.let { add("List: $it") }
                        if (rule.autoPin) add("Pin")
                        if (rule.autoArchive) add("Archive")
                        if (rule.saveOfflineArchive) add("Offline MHT")
                    }.joinToString(" • ")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = conditions,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (actions.isNotBlank()) {
                                Text(
                                    text = actions,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = { onEditRuleClick(rule) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = "Edit rule",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = { onDeleteRuleClick(rule) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = "Delete rule",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    if (index < settings.rules.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BookmarksLibraryToolsSection(
    onImportBookmarksClick: () -> Unit,
    onExportBookmarksClick: () -> Unit,
    onExportHighlightsClick: () -> Unit,
    onTidyTagsClick: () -> Unit,
    onRetryFailedClick: () -> Unit
) {
    val tools = listOf(
        Triple("Import (.html)", Icons.Outlined.FolderOpen, onImportBookmarksClick),
        Triple("Export (.html)", Icons.Outlined.Description, onExportBookmarksClick),
        Triple("Export Highlights", Icons.Outlined.AutoAwesome, onExportHighlightsClick),
        Triple("Tidy Up Tags", Icons.Outlined.CleaningServices, onTidyTagsClick),
        Triple("Retry Failed", Icons.Outlined.Refresh, onRetryFailedClick)
    )
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SettingsSectionHeader("Library Tools")
        tools.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                pair.forEach { (label, icon, action) ->
                    LibraryToolTile(
                        title = label,
                        icon = icon,
                        onClick = action,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

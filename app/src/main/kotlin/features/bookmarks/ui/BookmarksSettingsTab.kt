package com.amresalehin.emre.bookmarks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.ai.settings.AiExactPromptPreviewCard
import com.amresalehin.emre.ai.settings.AiFeatureProviderSelector
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiProviderProfile
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.ui.EmreTextField
import java.util.Locale

@Composable
internal fun BookmarksSettingsTab(
    settings: WebClipperSettings,
    configuredAiProviders: List<AiProviderProfile>,
    assignedProviderId: String?,
    defaultAiProvider: AiProviderProfile?,
    aiPreferences: PreferencesRepository,
    onBack: () -> Unit,
    onAddListClick: () -> Unit,
    onEditListClick: (BookmarkList) -> Unit,
    onDeleteListClick: (BookmarkList) -> Unit,
    onAddSmartListClick: () -> Unit,
    onEditSmartListClick: (SmartBookmarkList) -> Unit,
    onDeleteSmartListClick: (SmartBookmarkList) -> Unit,
    onAddRuleClick: () -> Unit,
    onEditRuleClick: (WebClipRule) -> Unit,
    onDeleteRuleClick: (WebClipRule) -> Unit,
    onImportBookmarksClick: () -> Unit,
    onExportHighlightsClick: () -> Unit,
    onTidyTagsClick: () -> Unit,
    onRetryFailedClick: () -> Unit,
    onExportBookmarksClick: () -> Unit
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var bookmarkSystemPromptInput by remember(settings.aiEnrichmentSystemPrompt) {
        mutableStateOf(settings.aiEnrichmentSystemPrompt)
    }
    var bookmarkPromptInput by remember(settings.aiEnrichmentPrompt) {
        mutableStateOf(settings.aiEnrichmentPrompt)
    }
    var bookmarkPromptSaveMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("bookmarks_settings_screen")
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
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
                    onClick = onBack,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = "Bookmark Settings",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .padding(bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 0. Search Mode (full-width outlined pill)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSectionHeader("Search Mode")
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .testTag("bookmarks_settings_search_mode_pill")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BookmarkSearchMode.entries.forEach { mode ->
                            val selected = settings.searchMode == mode
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                                onClick = {
                                    WebClipperEngine.updateSettings(context) { it.copy(searchMode = mode) }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .testTag("bookmarks_settings_search_mode_${mode.key}")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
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

            // 1. Duplicate URL Policy
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSectionHeader("Duplicate URLs")
                DuplicateClipPolicy.entries.forEach { policy ->
                    val selected = settings.duplicatePolicy == policy
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        onClick = {
                            WebClipperEngine.updateSettings(context) { it.copy(duplicatePolicy = policy) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    WebClipperEngine.updateSettings(context) { it.copy(duplicatePolicy = policy) }
                                }
                            )
                            Text(
                                text = policy.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Bookmark-specific AI provider and enrichment controls.
            AiFeatureProviderSelector(
                slot = AiFeatureSlot.BOOKMARKS,
                configuredProviders = configuredAiProviders,
                assignedProviderId = assignedProviderId,
                defaultProvider = defaultAiProvider,
                prefs = aiPreferences
            )

            // 2. Offline & Reading Workflow Toggles (grouped card)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSectionHeader("Capture & Reading")
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsToggleRow(
                            title = "Cache images offline",
                            checked = settings.downloadImagesOffline,
                            onCheckedChange = { enabled ->
                                WebClipperEngine.updateSettings(context) { it.copy(downloadImagesOffline = enabled) }
                            }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )
                        SettingsToggleRow(
                            title = "Auto-archive when read",
                            checked = settings.autoArchiveOnRead,
                            onCheckedChange = { enabled ->
                                WebClipperEngine.updateSettings(context) { it.copy(autoArchiveOnRead = enabled) }
                            }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )
                        SettingsToggleRow(
                            title = "Offline archive (.mht)",
                            checked = settings.saveOfflineArchive,
                            onCheckedChange = { enabled ->
                                WebClipperEngine.updateSettings(context) { it.copy(saveOfflineArchive = enabled) }
                            }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )
                        SettingsToggleRow(
                            title = "Auto AI enrichment",
                            checked = settings.autoAiEnrichment,
                            onCheckedChange = { enabled ->
                                WebClipperEngine.updateSettings(context) { it.copy(autoAiEnrichment = enabled) }
                            }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )
                        SettingsToggleRow(
                            title = "Include existing tags",
                            checked = settings.aiEnrichmentIncludeExistingTags,
                            onCheckedChange = { enabled ->
                                WebClipperEngine.updateSettings(context) {
                                    it.copy(aiEnrichmentIncludeExistingTags = enabled)
                                }
                            }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )
                        SettingsToggleRow(
                            title = "Use in-app browser cookies",
                            checked = settings.useBrowserCookies,
                            onCheckedChange = { enabled ->
                                WebClipperEngine.updateSettings(context) { it.copy(useBrowserCookies = enabled) }
                            }
                        )
                    }
                }
            }

            SettingsSectionHeader("AI Request Tuning")
            BookmarkAiTuningControls(
                settings = settings,
                onSettingsChange = { update ->
                    WebClipperEngine.updateSettings(context, update)
                }
            )

            // 3. Bookmark Enhancement Prompt
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSectionHeader("AI Enhancement Prompt")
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
                        shape = RoundedCornerShape(20.dp),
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

            // 4a. Lists (including Nested Lists)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        SettingsSectionHeader("Lists (${settings.lists.size})")
                    }
                    TextButton(onClick = onAddListClick) {
                        Text("Add list", color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                settings.lists.forEach { list ->
                    val displayPath = WebClipperEngine.formatListDisplayPath(settings.lists, list.id)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = displayPath,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onEditListClick(list) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Edit list",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(
                                onClick = { onDeleteListClick(list) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = "Delete list",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 4b. Smart Lists
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        SettingsSectionHeader("Smart Lists (${settings.smartLists.size})")
                    }
                    TextButton(onClick = onAddSmartListClick) {
                        Text("Add smart list", color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                settings.smartLists.forEach { smart ->
                    val criteria = buildList {
                        if (smart.query.isNotBlank()) add("\"${smart.query}\"")
                        smart.tag?.let { add(it) }
                        smart.clipType?.let { add(it.uppercase(Locale.ROOT)) }
                        if (smart.unreadOnly) add("Unread")
                        if (smart.pinnedOnly) add("Pinned")
                        smart.maxReadingMinutes?.let { add("≤${it}m") }
                    }.joinToString(" • ")
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "✦ ${smart.name}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                if (criteria.isNotBlank()) {
                                    Text(
                                        text = criteria,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onEditSmartListClick(smart) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Edit smart list",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(
                                onClick = { onDeleteSmartListClick(smart) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = "Delete smart list",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 4c. Auto-Rules
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        SettingsSectionHeader("Auto-Rules (${settings.rules.size})")
                    }
                    TextButton(onClick = onAddRuleClick) {
                        Text("Add rule", color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                settings.rules.forEach { rule ->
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
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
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
                    }
                }
            }

            // 5. Library Tools
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSectionHeader("Library Tools")
                LibraryToolCard(title = "Import Bookmarks (.html)", onClick = onImportBookmarksClick)
                LibraryToolCard(title = "Export Highlights (.md)", onClick = onExportHighlightsClick)
                LibraryToolCard(title = "Tidy Up Tags", onClick = onTidyTagsClick)
                LibraryToolCard(title = "Retry failed clips", onClick = onRetryFailedClick)
                LibraryToolCard(title = "Export Bookmarks (.html)", onClick = onExportBookmarksClick)
            }
        }
    }
}

@Composable
internal fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun SettingsToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun LibraryToolCard(title: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp)
        )
    }
}

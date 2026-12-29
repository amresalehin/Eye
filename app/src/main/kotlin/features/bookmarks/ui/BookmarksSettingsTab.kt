package com.amresalehin.emre.bookmarks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.ai.settings.AiFeatureProviderSelector
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiProviderProfile
import com.amresalehin.emre.core.preferences.PreferencesRepository

/**
 * Top-level Bookmarks Settings tab coordinator.
 * Reusable primitives live in [BookmarksSettingsComponents.kt] and individual cards in [BookmarksSettingsSections.kt].
 */
@Composable
internal fun BookmarksSettingsTab(
    settings: WebClipperSettings,
    configuredAiProviders: List<AiProviderProfile>,
    assignedProviderId: String?,
    defaultAiProvider: AiProviderProfile?,
    aiPreferences: PreferencesRepository,
    onBack: () -> Unit,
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
    var tuningExpanded by remember { mutableStateOf(false) }
    var promptExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("bookmarks_settings_screen")
    ) {
        BookmarksSettingsTopBar(onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .padding(bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            BookmarksSearchModeCard(context = context, settings = settings)

            BookmarksDuplicatePolicyCard(context = context, settings = settings)

            AiFeatureProviderSelector(
                slot = AiFeatureSlot.BOOKMARKS,
                configuredProviders = configuredAiProviders,
                assignedProviderId = assignedProviderId,
                defaultProvider = defaultAiProvider,
                prefs = aiPreferences
            )

            BookmarksCaptureTogglesCard(context = context, settings = settings)

            CollapsibleSettingsCard(
                title = "AI Request Tuning",
                summary = if (settings.aiEnrichmentMaxTokens > 0) "${settings.aiEnrichmentMaxTokens} tok" else "Default",
                expanded = tuningExpanded,
                onToggle = { tuningExpanded = !tuningExpanded }
            ) {
                BookmarkAiTuningControls(
                    settings = settings,
                    onSettingsChange = { update ->
                        WebClipperEngine.updateSettings(context, update)
                    }
                )
            }

            BookmarksAiPromptSection(
                context = context,
                settings = settings,
                expanded = promptExpanded,
                onToggle = { promptExpanded = !promptExpanded }
            )

            BookmarksAutoRulesCard(
                settings = settings,
                onAddRuleClick = onAddRuleClick,
                onEditRuleClick = onEditRuleClick,
                onDeleteRuleClick = onDeleteRuleClick
            )

            BookmarksLibraryToolsSection(
                onImportBookmarksClick = onImportBookmarksClick,
                onExportBookmarksClick = onExportBookmarksClick,
                onExportHighlightsClick = onExportHighlightsClick,
                onTidyTagsClick = onTidyTagsClick,
                onRetryFailedClick = onRetryFailedClick
            )
        }
    }
}

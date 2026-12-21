package com.amresalehin.emregallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.AiFeatureSlot
import com.amresalehin.emregallery.data.preferences.AiProviderProfile
import com.amresalehin.emregallery.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

internal enum class AiSettingsDestination(val title: String) {
    HUB("AI"),
    PROVIDERS("API Keys & Providers"),
    LOCAL_MODELS("Local Models"),
    MEDIA_ANALYSIS("Media Analysis"),
    ASK_EMRE("Ask Emre"),
    BOOKMARKS("Bookmarks"),
    OCR_DEEP_READ("OCR & Deep Read"),
    KNOWLEDGE_INDEXING("Knowledge Indexing")
}

@Composable
fun AiSettingsScreen(
    onBack: () -> Unit,
    preloadedConfigFlow: StateFlow<AiConfig>? = null,
    preloadedProvidersFlow: StateFlow<List<AiProviderProfile>?>? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { PreferencesRepository.getInstance(context.applicationContext) }

    val config by (preloadedConfigFlow ?: prefs.aiConfig).collectAsStateWithLifecycle(
        initialValue = preloadedConfigFlow?.value ?: AiConfig()
    )
    val providersState by (preloadedProvidersFlow ?: prefs.aiProviders).collectAsStateWithLifecycle(
        initialValue = preloadedProvidersFlow?.value
    )
    val providers = providersState.orEmpty()
    val providersLoaded = providersState != null
    val featureAssignments by prefs.aiFeatureAssignments.collectAsStateWithLifecycle(
        initialValue = emptyMap()
    )

    var destination by rememberSaveable { mutableStateOf(AiSettingsDestination.HUB) }

    BackHandler(enabled = destination != AiSettingsDestination.HUB) {
        destination = AiSettingsDestination.HUB
    }

    val navigateBack: () -> Unit = {
        if (destination == AiSettingsDestination.HUB) onBack()
        else destination = AiSettingsDestination.HUB
    }

    val configuredProviders = remember(providers) { providers.filter { it.isConfigured } }
    val remoteProviders = remember(providers) {
        providers.filterNot { LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl) }
    }
    val installedLocalCount = remember(context, destination) {
        DeepReadModel.GENERAL_VISION_PRIORITY.count { DeepReadModelManager.isModelInstalled(context, it) }
    }
    val defaultProvider = remember(configuredProviders, config.providerId) {
        configuredProviders.firstOrNull { it.id == config.providerId } ?: configuredProviders.firstOrNull()
    }

    fun slotLabel(slot: AiFeatureSlot): String {
        val assignedId = featureAssignments[slot]
        val assigned = assignedId?.let { id -> configuredProviders.firstOrNull { it.id == id } }
        return assigned?.name ?: (defaultProvider?.name?.let { "Default · $it" } ?: "Default")
    }

    when (destination) {
        AiSettingsDestination.HUB -> {
            AiScreenScaffold(
                title = destination.title,
                onBack = navigateBack
            ) {
                // Master toggles
                AiGroupedCard {
                    AiSwitchRow(
                        icon = Icons.Outlined.AutoAwesome,
                        title = "AI Features",
                        checked = config.enabled,
                        onCheckedChange = { enabled ->
                            scope.launch { prefs.setAiEnabled(enabled) }
                        }
                    )
                    AiCardDivider()
                    AiSwitchRow(
                        icon = Icons.Outlined.Lock,
                        title = "Strict Local Only",
                        checked = config.strictLocalOnly,
                        onCheckedChange = { strict ->
                            scope.launch { prefs.setAiStrictLocalOnly(strict) }
                        }
                    )
                }

                // Credentials & Models
                AiSectionLabel("Providers & Keys")
                AiGroupedCard {
                    AiNavRow(
                        icon = Icons.Outlined.Tune,
                        title = "API Keys & Providers",
                        trailingValue = defaultProvider?.name ?: "${remoteProviders.size}",
                        onClick = { destination = AiSettingsDestination.PROVIDERS },
                        modifier = Modifier.testTag("ai_nav_providers")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Filled.Storage,
                        title = "Local Models",
                        trailingValue = "$installedLocalCount installed",
                        onClick = { destination = AiSettingsDestination.LOCAL_MODELS },
                        modifier = Modifier.testTag("ai_nav_local_models")
                    )
                }

                // Independent Feature Routing & Configuration
                AiSectionLabel("Features")
                AiGroupedCard {
                    AiNavRow(
                        icon = Icons.Filled.Image,
                        title = "Media Analysis",
                        trailingValue = slotLabel(AiFeatureSlot.MEDIA_ANALYSIS),
                        onClick = { destination = AiSettingsDestination.MEDIA_ANALYSIS },
                        modifier = Modifier.testTag("ai_nav_media_analysis")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Outlined.Search,
                        title = "Ask Emre",
                        trailingValue = slotLabel(AiFeatureSlot.ASK_EMRE),
                        onClick = { destination = AiSettingsDestination.ASK_EMRE },
                        modifier = Modifier.testTag("ai_nav_ask_emre")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Filled.Language,
                        title = "Bookmarks",
                        trailingValue = slotLabel(AiFeatureSlot.BOOKMARKS),
                        onClick = { destination = AiSettingsDestination.BOOKMARKS },
                        modifier = Modifier.testTag("ai_nav_bookmarks")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Filled.TextFields,
                        title = "OCR & Deep Read",
                        trailingValue = slotLabel(AiFeatureSlot.OCR_DEEP_READ),
                        onClick = { destination = AiSettingsDestination.OCR_DEEP_READ },
                        modifier = Modifier.testTag("ai_nav_ocr")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Outlined.Folder,
                        title = "Knowledge Indexing",
                        trailingValue = null,
                        onClick = { destination = AiSettingsDestination.KNOWLEDGE_INDEXING },
                        modifier = Modifier.testTag("ai_nav_knowledge_indexing")
                    )
                }
            }
        }

        AiSettingsDestination.PROVIDERS -> AiProvidersScreen(
            config = config,
            providers = providers,
            providersLoaded = providersLoaded,
            prefs = prefs,
            onBack = navigateBack
        )

        AiSettingsDestination.LOCAL_MODELS -> AiLocalModelsScreen(
            config = config,
            configuredProviders = configuredProviders,
            prefs = prefs,
            onBack = navigateBack
        )

        AiSettingsDestination.MEDIA_ANALYSIS -> AiMediaAnalysisScreen(
            config = config,
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.MEDIA_ANALYSIS],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack
        )

        AiSettingsDestination.ASK_EMRE -> AiAskEmreScreen(
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.ASK_EMRE],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack
        )

        AiSettingsDestination.BOOKMARKS -> AiBookmarksScreen(
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.BOOKMARKS],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack
        )

        AiSettingsDestination.OCR_DEEP_READ -> AiOcrScreen(
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.OCR_DEEP_READ],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack
        )

        AiSettingsDestination.KNOWLEDGE_INDEXING -> AiKnowledgeIndexingScreen(
            onBack = navigateBack
        )
    }
}

@Composable
internal fun AiScreenScaffold(
    title: String,
    onBack: () -> Unit,
    trailingAction: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = statusBarTop + 68.dp,
                    bottom = 36.dp + navBarBottom
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            content()
        }

        // Floating pill header matching Search, Storage & Data, and Backup & Restore.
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
                    .testTag("ai_settings_back_button")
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
                ),
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }

            if (trailingAction != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        trailingAction()
                    }
                }
            } else {
                Spacer(Modifier.size(44.dp))
            }
        }
    }
}

@Composable
internal fun AiSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun AiGroupedCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
internal fun AiCardDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    )
}

@Composable
internal fun AiSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun AiNavRow(
    title: String,
    trailingValue: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (!trailingValue.isNullOrBlank()) {
            Text(
                text = trailingValue,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.size(18.dp)
        )
    }
}

package com.amresalehin.emre.ai.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiProviderProfile
import com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel
import com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
import com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer
import java.util.Locale
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.ai.client.*

enum class AiSettingsDestination(val title: String) {
    HUB("AI"),
    PROVIDERS("API Keys & Providers"),
    LOCAL_MODELS("Local Models"),
    MEDIA_ANALYSIS("Media Analysis"),
    ASK_EMRE("Ask Emre"),
    RESEARCH("Research"),
    BOOKMARKS("Bookmarks"),
    OCR_VLM("Text Recognition (OCR)"),
    GRAPH("Connections"),
    SPEECH("Speech"),
    AI_LOCATION("AI Location"),
    KNOWLEDGE_INDEXING("Document Indexing")
}

@Composable
fun AiSettingsScreen(
    onBack: () -> Unit,
    preloadedConfigFlow: StateFlow<AiConfig>? = null,
    preloadedProvidersFlow: StateFlow<List<AiProviderProfile>?>? = null,
    initialDestination: AiSettingsDestination = AiSettingsDestination.HUB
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

    var destination by rememberSaveable(initialDestination) { mutableStateOf(initialDestination) }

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
    val installedLocalCount by produceState(initialValue = 0, context, destination) {
        value = withContext(Dispatchers.IO) {
            VlmOcrModel.GENERAL_VISION_PRIORITY.count { VlmModelManager.isModelInstalled(context, it) }
        }
    }
    val defaultProvider = remember(configuredProviders, config.providerId) {
        configuredProviders.firstOrNull { it.id == config.providerId } ?: configuredProviders.firstOrNull()
    }
    val graphAssignedProvider = remember(configuredProviders, featureAssignments) {
        featureAssignments[AiFeatureSlot.VISUAL_GRAPH]
            ?.let { id -> configuredProviders.firstOrNull { it.id == id } }
    }

    val topLevelBottomBar: @Composable () -> Unit = {
        AiBottomNavigationBar(
            activeDestination = destination,
            onSelectDestination = { destination = it }
        )
    }

    when (destination) {
        AiSettingsDestination.HUB -> {
            AiScreenScaffold(
                title = destination.title,
                onBack = navigateBack,
                bottomBar = topLevelBottomBar
            ) {
                AiSectionLabel("Controls")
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

                AiSectionLabel("Providers, Models & Indexing")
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
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Outlined.Folder,
                        title = "Document Indexing",
                        trailingValue = graphAssignedProvider?.name ?: defaultProvider?.name,
                        onClick = { destination = AiSettingsDestination.KNOWLEDGE_INDEXING },
                        modifier = Modifier.testTag("ai_nav_knowledge_indexing")
                    )
                }

                fun assignedName(slot: AiFeatureSlot, fallback: AiProviderProfile? = defaultProvider): String? =
                    featureAssignments[slot]
                        ?.let { id -> configuredProviders.firstOrNull { it.id == id }?.name }
                        ?: fallback?.name

                AiSectionLabel("Features")
                AiGroupedCard {
                    AiNavRow(
                        icon = Icons.Outlined.Search,
                        title = "Ask Emre",
                        trailingValue = assignedName(AiFeatureSlot.ASK_EMRE),
                        onClick = { destination = AiSettingsDestination.ASK_EMRE },
                        modifier = Modifier.testTag("ai_nav_ask_emre")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Filled.Image,
                        title = "Media Analysis",
                        trailingValue = assignedName(AiFeatureSlot.MEDIA_ANALYSIS),
                        onClick = { destination = AiSettingsDestination.MEDIA_ANALYSIS },
                        modifier = Modifier.testTag("ai_nav_media_analysis")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Outlined.Tune,
                        title = "Research",
                        trailingValue = assignedName(AiFeatureSlot.RESEARCH),
                        onClick = { destination = AiSettingsDestination.RESEARCH },
                        modifier = Modifier.testTag("ai_nav_research")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Filled.Language,
                        title = "Bookmarks",
                        trailingValue = assignedName(AiFeatureSlot.BOOKMARKS),
                        onClick = { destination = AiSettingsDestination.BOOKMARKS },
                        modifier = Modifier.testTag("ai_nav_bookmarks")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Filled.TextFields,
                        title = "Text Recognition (OCR)",
                        trailingValue = assignedName(AiFeatureSlot.OCR_VLM),
                        onClick = { destination = AiSettingsDestination.OCR_VLM },
                        modifier = Modifier.testTag("ai_nav_ocr_deep_read")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Outlined.Layers,
                        title = "Connections",
                        trailingValue = assignedName(AiFeatureSlot.VISUAL_GRAPH),
                        onClick = { destination = AiSettingsDestination.GRAPH },
                        modifier = Modifier.testTag("ai_nav_graph")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Outlined.Audiotrack,
                        title = "Speech",
                        trailingValue = assignedName(AiFeatureSlot.SPEECH_TRANSCRIPTION),
                        onClick = { destination = AiSettingsDestination.SPEECH },
                        modifier = Modifier.testTag("ai_nav_speech")
                    )
                    AiCardDivider()
                    AiNavRow(
                        icon = Icons.Outlined.LocationOn,
                        title = "AI Location",
                        trailingValue = assignedName(AiFeatureSlot.AI_LOCATION),
                        onClick = { destination = AiSettingsDestination.AI_LOCATION },
                        modifier = Modifier.testTag("ai_nav_ai_location")
                    )
                }

            }
        }

        AiSettingsDestination.PROVIDERS -> AiProvidersScreen(
            config = config,
            providers = providers,
            providersLoaded = providersLoaded,
            featureAssignments = featureAssignments,
            prefs = prefs,
            onBack = navigateBack,
            bottomBar = topLevelBottomBar
        )

        AiSettingsDestination.LOCAL_MODELS -> AiLocalModelsScreen(
            config = config,
            configuredProviders = configuredProviders,
            prefs = prefs,
            onBack = navigateBack,
            bottomBar = null,
            onNavigateDestination = { destination = it }
        )

        AiSettingsDestination.MEDIA_ANALYSIS -> AiMediaAnalysisScreen(
            config = config,
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.MEDIA_ANALYSIS],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack,
            bottomBar = topLevelBottomBar
        )

        AiSettingsDestination.ASK_EMRE -> AiAskEmreScreen(
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.ASK_EMRE],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack,
            bottomBar = topLevelBottomBar
        )

        AiSettingsDestination.RESEARCH -> AiResearchScreen(
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.RESEARCH],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack,
            bottomBar = topLevelBottomBar
        )

        AiSettingsDestination.BOOKMARKS -> AiBookmarksScreen(
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.BOOKMARKS],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack,
            bottomBar = topLevelBottomBar
        )

        AiSettingsDestination.OCR_VLM -> AiOcrScreen(
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.OCR_VLM],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack,
            bottomBar = topLevelBottomBar
        )

        AiSettingsDestination.GRAPH -> AiConnectionsScreen(
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.VISUAL_GRAPH],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack,
            bottomBar = topLevelBottomBar
        )

        AiSettingsDestination.SPEECH -> AiSpeechScreen(
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.SPEECH_TRANSCRIPTION],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack,
            bottomBar = topLevelBottomBar
        )

        AiSettingsDestination.AI_LOCATION -> AiLocationScreen(
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.AI_LOCATION],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack,
            bottomBar = topLevelBottomBar
        )

        AiSettingsDestination.KNOWLEDGE_INDEXING -> AiKnowledgeIndexingScreen(
            configuredProviders = configuredProviders,
            assignedProviderId = featureAssignments[AiFeatureSlot.VISUAL_GRAPH],
            defaultProvider = defaultProvider,
            prefs = prefs,
            onBack = navigateBack,
            bottomBar = null
        )
    }
}

@Composable
internal fun AiScreenScaffold(
    title: String,
    onBack: () -> Unit,
    trailingAction: (@Composable () -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomContentPadding = if (bottomBar != null) 100.dp + navBarBottom else 28.dp + navBarBottom

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        LazyColumn(
            flingBehavior = rememberGalleryFlingBehavior(),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 68.dp,
                bottom = bottomContentPadding
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "ai_screen_content") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    content()
                }
            }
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
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).basicMarquee(iterations = Int.MAX_VALUE)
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

        if (bottomBar != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                bottomBar()
            }
        }
    }
}

@Composable
private fun AiBottomNavigationBar(
    activeDestination: AiSettingsDestination,
    onSelectDestination: (AiSettingsDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOf(
        Triple(AiSettingsDestination.HUB, "General", Icons.Outlined.AutoAwesome),
        Triple(AiSettingsDestination.MEDIA_ANALYSIS, "Media", Icons.Filled.Image),
        Triple(AiSettingsDestination.ASK_EMRE, "Ask", Icons.Outlined.Search),
        Triple(AiSettingsDestination.RESEARCH, "Research", Icons.Outlined.Tune),
        Triple(AiSettingsDestination.BOOKMARKS, "Bookmarks", Icons.Filled.Language),
        Triple(AiSettingsDestination.OCR_VLM, "OCR", Icons.Filled.TextFields),
        Triple(AiSettingsDestination.GRAPH, "Connections", Icons.Outlined.Layers),
        Triple(AiSettingsDestination.SPEECH, "Speech", Icons.Outlined.Audiotrack),
        Triple(AiSettingsDestination.AI_LOCATION, "Location", Icons.Outlined.LocationOn)
    )
    val navScrollState = rememberScrollState()
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("ai_bottom_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(navScrollState)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { (dest, label, icon) ->
                val selected = activeDestination == dest
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessHigh
                    ),
                    label = "ai_nav_item_press"
                )
                Box(
                    modifier = Modifier
                        .widthIn(min = 64.dp)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 32.dp),
                            onClick = { onSelectDestination(dest) }
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("ai_bottom_nav_${label.lowercase(Locale.ROOT).replace(" ", "_")}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (selected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                Color.Transparent
                            },
                            modifier = Modifier
                                .height(30.dp)
                                .width(if (selected) 48.dp else 34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = label,
                                    tint = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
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
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
internal fun AiCollapsibleCard(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconHighlighted: Boolean = false,
    summary: String? = null,
    initiallyExpanded: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    verticalSpacing: Dp = 10.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "ai_card_chevron"
    )
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (icon != null) {
                    AiRowIconBadge(icon = icon, highlighted = iconHighlighted || expanded)
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (!summary.isNullOrBlank()) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp).basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = chevronRotation }
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    AiCardDivider()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(contentPadding),
                        verticalArrangement = Arrangement.spacedBy(verticalSpacing),
                        content = content
                    )
                }
            }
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
internal fun AiRowIconBadge(
    icon: ImageVector,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        modifier = modifier.size(40.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlighted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(20.dp)
            )
        }
    }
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
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (icon != null) {
            AiRowIconBadge(icon = icon, highlighted = checked)
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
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
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (icon != null) {
            AiRowIconBadge(icon = icon)
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
        )
        if (!trailingValue.isNullOrBlank()) {
            Text(
                text = trailingValue,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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

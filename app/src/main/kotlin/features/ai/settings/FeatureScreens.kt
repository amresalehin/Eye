package com.amresalehin.emre.ai.settings

import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.core.preferences.EmreLimitsConfig
import com.amresalehin.emre.core.preferences.EmreLimitsStore
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiProviderProfile
import com.amresalehin.emre.ai.ocr.aireader.AiOcrEnricher
import com.amresalehin.emre.ai.connections.GraphPromptSettings
import com.amresalehin.emre.ai.connections.ConnectionGraphAiEngine
import com.amresalehin.emre.ai.connections.GraphAiBehaviorSettings
import com.amresalehin.emre.ai.connections.GraphPromptSlot
import com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
import com.amresalehin.emre.ai.research.EmreResearchPromptSettings
import com.amresalehin.emre.ai.research.EmreResearchPromptSlot
import com.amresalehin.emre.ai.documents.AskEmrePromptProfile
import com.amresalehin.emre.bookmarks.DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
import com.amresalehin.emre.bookmarks.DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
import com.amresalehin.emre.ai.documents.VaultGroundedQaEngine
import com.amresalehin.emre.ai.documents.KnowledgeFileWatcher
import com.amresalehin.emre.notes.KnowledgeLinkEvents
import com.amresalehin.emre.gallery.map.AiLocationEstimationManager
import com.amresalehin.emre.gallery.map.AiLocationEstimationOptions
import com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.OnDeviceReranker
import com.amresalehin.emre.notes.VaultWorkspaceStore
import com.amresalehin.emre.notes.VaultWorkspace
import com.amresalehin.emre.ai.embeddings.IndexedKnowledgeDoc
import androidx.compose.material.icons.outlined.Delete
import com.amresalehin.emre.bookmarks.WebClipperEngine
import com.amresalehin.emre.ai.speech.SpeechEngineMode
import com.amresalehin.emre.ai.speech.SpeechToTextSettings
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.bookmarks.BookmarkAiTuningControls
import com.amresalehin.emre.ai.client.*
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Composable
internal fun AiFeatureProviderSelector(
    slot: AiFeatureSlot,
    configuredProviders: List<AiProviderProfile>,
    assignedProviderId: String?,
    defaultProvider: AiProviderProfile?,
    prefs: PreferencesRepository,
    sectionLabel: String = "Model",
    defaultOptionPrefix: String = "Default"
) {
    val scope = rememberCoroutineScope()
    var menuExpanded by remember { mutableStateOf(false) }
    val assignedProvider = remember(configuredProviders, assignedProviderId) {
        assignedProviderId?.let { id -> configuredProviders.firstOrNull { it.id == id } }
    }

    AiSectionLabel(sectionLabel)
    AiGroupedCard(
        modifier = Modifier.testTag("ai_slot_${slot.key}_selector_card")
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = configuredProviders.isNotEmpty()) { menuExpanded = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AiRowIconBadge(
                    icon = Icons.Outlined.AutoAwesome,
                    highlighted = assignedProvider != null || defaultProvider != null
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = assignedProvider?.name ?: defaultOptionPrefix,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    val modelSubtitle = assignedProvider?.modelId
                        ?: defaultProvider?.let { "${it.name} · ${it.modelId}" }
                    if (!modelSubtitle.isNullOrBlank()) {
                        Text(
                            text = modelSubtitle,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Outlined.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = defaultProvider?.let { "$defaultOptionPrefix (${it.name})" } ?: defaultOptionPrefix,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    },
                    trailingIcon = if (assignedProvider == null) {
                        { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else null,
                    onClick = {
                        menuExpanded = false
                        scope.launch { prefs.setAiFeatureProvider(slot, null) }
                    }
                )
                configuredProviders.forEach { provider ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "${provider.name} · ${provider.modelId}",
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        },
                        trailingIcon = if (assignedProvider?.id == provider.id) {
                            { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        onClick = {
                            menuExpanded = false
                            scope.launch { prefs.setAiFeatureProvider(slot, provider.id) }
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun AiExactPromptPreviewCard(
    title: String,
    promptText: String,
    icon: ImageVector? = Icons.Filled.Visibility,
    subtitle: String? = null,
    systemPromptText: String? = null,
    systemPromptLabel: String = "System prompt",
    promptLabel: String = "Final prompt",
    isCustomOverride: Boolean = false,
    onSave: ((systemPrompt: String?, finalPrompt: String) -> Unit)? = null,
    onReset: (() -> Unit)? = null,
    testTag: String = "ai_exact_prompt_preview"
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    var expanded by remember { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "ai_prompt_preview_chevron"
    )
    var draftSystem by remember(systemPromptText) { mutableStateOf(systemPromptText.orEmpty()) }
    var draftPrompt by remember(promptText) { mutableStateOf(promptText) }
    var feedback by remember { mutableStateOf<String?>(null) }

    val editable = onSave != null
    val hasChanges = editable && (
        draftPrompt != promptText ||
            (systemPromptText != null && draftSystem != systemPromptText)
        )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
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
                    AiRowIconBadge(icon = icon, highlighted = expanded || (editable && isCustomOverride))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (editable && isCustomOverride) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = "Custom",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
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
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                if (editable) {
                    if (systemPromptText != null) {
                        EmreTextField(
                            value = draftSystem,
                            onValueChange = { draftSystem = it; feedback = null },
                            label = { Text(systemPromptLabel) },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            minLines = 2,
                            maxLines = 8,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("${testTag}_system_input")
                        )
                    }
                    EmreTextField(
                        value = draftPrompt,
                        onValueChange = { draftPrompt = it; feedback = null },
                        label = { Text(promptLabel) },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        minLines = 6,
                        maxLines = 16,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${testTag}_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onReset != null) {
                            OutlinedButton(
                                onClick = {
                                    keyboardController?.hide()
                                    onReset()
                                    feedback = "Reset"
                                },
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("${testTag}_reset")
                            ) { Text("Reset") }
                        }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                onSave?.invoke(
                                    if (systemPromptText != null) draftSystem else null,
                                    draftPrompt
                                )
                                feedback = "Saved"
                            },
                            enabled = hasChanges,
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("${testTag}_save")
                        ) { Text("Save") }
                    }
                    feedback?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("${testTag}_feedback")
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SelectionContainer {
                            Text(
                                text = promptText,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AiMediaAnalysisScreen(
    config: AiConfig,
    configuredProviders: List<AiProviderProfile>,
    assignedProviderId: String?,
    defaultProvider: AiProviderProfile?,
    prefs: PreferencesRepository,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current

    var delayMs by remember(config.batchDelayMs) { mutableLongStateOf(config.batchDelayMs) }
    var delayInput by remember(config.batchDelayMs) {
        mutableStateOf(String.format("%.1f", config.batchDelayMs / 1000f))
    }
    var promptInput by remember(config.analysisPromptTemplate) { mutableStateOf(config.analysisPromptTemplate) }
    var saveMessage by remember { mutableStateOf<String?>(null) }

    var tempInput by remember(config.analysisTemperature) {
        mutableStateOf(String.format(java.util.Locale.US, "%.2f", config.analysisTemperature))
    }
    var maxTokensInput by remember(config.analysisMaxTokens) { mutableStateOf(config.analysisMaxTokens.toString()) }
    var timeoutSecInput by remember(config.analysisRequestTimeoutSec) { mutableStateOf(config.analysisRequestTimeoutSec.toString()) }
    var imageMaxDimInput by remember(config.analysisImageMaxDimension) { mutableStateOf(config.analysisImageMaxDimension.toString()) }
    var jpegQualityInput by remember(config.analysisImageJpegQuality) { mutableStateOf(config.analysisImageJpegQuality.toString()) }
    var forceJsonMode by remember(config.analysisForceJsonMode) { mutableStateOf(config.analysisForceJsonMode) }
    var paramsMessage by remember { mutableStateOf<String?>(null) }

    AiScreenScaffold(title = "Media Analysis", onBack = onBack, bottomBar = bottomBar) {
        AiFeatureProviderSelector(
            slot = AiFeatureSlot.MEDIA_ANALYSIS,
            configuredProviders = configuredProviders,
            assignedProviderId = assignedProviderId,
            defaultProvider = defaultProvider,
            prefs = prefs
        )

        AiSectionLabel("Automation")
        AiGroupedCard {
            AiSwitchRow(
                icon = Icons.Outlined.AutoAwesome,
                title = "Auto-apply tags",
                checked = config.autoApplyTags,
                onCheckedChange = { scope.launch { prefs.setAiAutoApplyTags(it) } }
            )
            AiCardDivider()
            AiSwitchRow(
                icon = Icons.Outlined.Folder,
                title = "Auto-organize collections",
                checked = config.autoOrganizeCollections,
                onCheckedChange = { scope.launch { prefs.setAiAutoOrganizeCollections(it) } }
            )
        }

        AiSectionLabel("Request Delay")
        AiGroupedCard(
            modifier = Modifier.testTag("ai_request_delay_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${String.format("%.1f", delayMs / 1000f)} s",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    EmreTextField(
                        value = delayInput,
                        onValueChange = { raw ->
                            delayInput = raw
                            raw.toFloatOrNull()?.let { sec ->
                                val ms = (sec.coerceIn(0f, 30f) * 1000f).roundToLong()
                                delayMs = ms
                                scope.launch { prefs.setAiBatchDelayMs(ms) }
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth(0.35f)
                            .testTag("ai_request_delay_input")
                    )
                }
                Slider(
                    value = (delayMs / 1000f).coerceIn(0f, 10f),
                    onValueChange = { sec ->
                        val ms = (sec * 1000f).roundToLong()
                        delayMs = ms
                        delayInput = String.format("%.1f", sec)
                    },
                    onValueChangeFinished = {
                        scope.launch { prefs.setAiBatchDelayMs(delayMs) }
                    },
                    valueRange = 0f..60f,
                    modifier = Modifier.testTag("ai_request_delay_slider")
                )
            }
        }

        AiCollapsibleCard(
            title = "Prompt",
            icon = Icons.Outlined.Edit,
            initiallyExpanded = false,
            modifier = Modifier.testTag("ai_custom_prompt_card")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EmreTextField(
                    value = promptInput,
                    onValueChange = { promptInput = it; saveMessage = null },
                    label = { Text("Analysis prompt") },
                    minLines = 5,
                    maxLines = 12,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_custom_prompt_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            keyboardController?.hide()
                            promptInput = AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE
                            scope.launch {
                                prefs.setAiAnalysisPromptTemplate(AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE)
                                prefs.setAiAnalysisOutputRequirements("")
                            }
                            saveMessage = "Reset"
                        },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_custom_prompt_reset_button")
                    ) { Text("Reset") }
                    Button(
                        onClick = {
                            keyboardController?.hide()
                            scope.launch {
                                prefs.setAiAnalysisPromptTemplate(promptInput)
                                prefs.setAiAnalysisOutputRequirements("")
                            }
                            saveMessage = "Saved"
                        },
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_custom_prompt_save_button")
                    ) { Text("Save") }
                }
                saveMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("ai_custom_prompt_save_feedback")
                    )
                }
            }
        }

        AiCollapsibleCard(
            title = "Metadata Privacy",
            icon = Icons.Outlined.Lock,
            summary = if (config.includeMetadataContext) "On" else "Off",
            initiallyExpanded = false,
            contentPadding = PaddingValues(0.dp),
            verticalSpacing = 0.dp,
            modifier = Modifier.testTag("ai_media_metadata_privacy_card")
        ) {
            AiSwitchRow(
                title = "Include metadata",
                checked = config.includeMetadataContext,
                onCheckedChange = { enabled ->
                    scope.launch {
                        prefs.setAiMediaAnalysisPrivacy(
                            includeMetadataContext = enabled,
                            includeFileName = config.includeFileNameInPrompt,
                            includeLocalPath = config.includeLocalPathInPrompt,
                            includeDateTime = config.includeDateTimeInPrompt,
                            includeLocation = config.includeLocationInPrompt,
                            includePeople = config.includePeopleInPrompt
                        )
                    }
                }
            )
            if (config.includeMetadataContext) {
                AiCardDivider()
                AiSwitchRow(
                    title = "File name",
                    checked = config.includeFileNameInPrompt,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            prefs.setAiMediaAnalysisPrivacy(
                                includeMetadataContext = config.includeMetadataContext,
                                includeFileName = enabled,
                                includeLocalPath = config.includeLocalPathInPrompt,
                                includeDateTime = config.includeDateTimeInPrompt,
                                includeLocation = config.includeLocationInPrompt,
                                includePeople = config.includePeopleInPrompt
                            )
                        }
                    }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Folder path",
                    checked = config.includeLocalPathInPrompt,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            prefs.setAiMediaAnalysisPrivacy(
                                includeMetadataContext = config.includeMetadataContext,
                                includeFileName = config.includeFileNameInPrompt,
                                includeLocalPath = enabled,
                                includeDateTime = config.includeDateTimeInPrompt,
                                includeLocation = config.includeLocationInPrompt,
                                includePeople = config.includePeopleInPrompt
                            )
                        }
                    }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Date & time",
                    checked = config.includeDateTimeInPrompt,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            prefs.setAiMediaAnalysisPrivacy(
                                includeMetadataContext = config.includeMetadataContext,
                                includeFileName = config.includeFileNameInPrompt,
                                includeLocalPath = config.includeLocalPathInPrompt,
                                includeDateTime = enabled,
                                includeLocation = config.includeLocationInPrompt,
                                includePeople = config.includePeopleInPrompt
                            )
                        }
                    }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "GPS location",
                    checked = config.includeLocationInPrompt,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            prefs.setAiMediaAnalysisPrivacy(
                                includeMetadataContext = config.includeMetadataContext,
                                includeFileName = config.includeFileNameInPrompt,
                                includeLocalPath = config.includeLocalPathInPrompt,
                                includeDateTime = config.includeDateTimeInPrompt,
                                includeLocation = enabled,
                                includePeople = config.includePeopleInPrompt
                            )
                        }
                    }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "People",
                    checked = config.includePeopleInPrompt,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            prefs.setAiMediaAnalysisPrivacy(
                                includeMetadataContext = config.includeMetadataContext,
                                includeFileName = config.includeFileNameInPrompt,
                                includeLocalPath = config.includeLocalPathInPrompt,
                                includeDateTime = config.includeDateTimeInPrompt,
                                includeLocation = config.includeLocationInPrompt,
                                includePeople = enabled
                            )
                        }
                    }
                )
            }
        }

        AiCollapsibleCard(
            title = "Request Parameters",
            icon = Icons.Outlined.Tune,
            summary = "${config.analysisMaxTokens} tok",
            initiallyExpanded = false,
            modifier = Modifier.testTag("ai_media_request_params_card")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmreTextField(
                        value = tempInput,
                        onValueChange = { tempInput = it; paramsMessage = null },
                        label = { Text("Temperature") },
                        supportingText = { Text("0.00–2.00") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    EmreTextField(
                        value = maxTokensInput,
                        onValueChange = { maxTokensInput = it; paramsMessage = null },
                        label = { Text("Max tokens") },
                        supportingText = { Text("128–65536") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmreTextField(
                        value = timeoutSecInput,
                        onValueChange = { timeoutSecInput = it; paramsMessage = null },
                        label = { Text("Timeout (sec)") },
                        supportingText = { Text("15–600") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    EmreTextField(
                        value = imageMaxDimInput,
                        onValueChange = { imageMaxDimInput = it; paramsMessage = null },
                        label = { Text("Image max px") },
                        supportingText = { Text("384–4096") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                EmreTextField(
                    value = jpegQualityInput,
                    onValueChange = { jpegQualityInput = it; paramsMessage = null },
                    label = { Text("JPEG quality (%)") },
                    supportingText = { Text("40–100") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                AiSwitchRow(
                    title = "JSON mode",
                    checked = forceJsonMode,
                    onCheckedChange = { forceJsonMode = it; paramsMessage = null }
                )
                val parsedTemp = tempInput.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..2f }
                val parsedMaxTok = maxTokensInput.toIntOrNull()?.takeIf { it in 128..65536 }
                val parsedTimeout = timeoutSecInput.toIntOrNull()?.takeIf { it in 15..600 }
                val parsedDim = imageMaxDimInput.toIntOrNull()?.takeIf { it in 384..4096 }
                val parsedQuality = jpegQualityInput.toIntOrNull()?.takeIf { it in 40..100 }
                val validParams = parsedTemp != null && parsedMaxTok != null &&
                    parsedTimeout != null && parsedDim != null && parsedQuality != null
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            keyboardController?.hide()
                            tempInput = "0.20"
                            maxTokensInput = "1024"
                            timeoutSecInput = "120"
                            imageMaxDimInput = "1024"
                            jpegQualityInput = "82"
                            forceJsonMode = true
                            scope.launch {
                                prefs.setAiMediaAnalysisRequestParams(0.2f, 1024, 120, true, 1024, 82)
                            }
                            paramsMessage = "Reset"
                        },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("Reset") }
                    Button(
                        onClick = {
                            keyboardController?.hide()
                            scope.launch {
                                prefs.setAiMediaAnalysisRequestParams(
                                    temperature = parsedTemp ?: return@launch,
                                    maxTokens = parsedMaxTok ?: return@launch,
                                    timeoutSec = parsedTimeout ?: return@launch,
                                    forceJsonMode = forceJsonMode,
                                    imageMaxDimension = parsedDim ?: return@launch,
                                    imageJpegQuality = parsedQuality ?: return@launch
                                )
                            }
                            paramsMessage = "Saved"
                        },
                        enabled = validParams,
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier.weight(1f)
                    ) { Text("Save") }
                }
                paramsMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        val defaultMediaPreview = remember(config, promptInput) {
            AiClient.shared.previewAnalysisPrompt(
                config = config,
                templateOverride = promptInput,
                outputRequirementsOverride = "",
                finalPromptOverride = ""
            )
        }
        val activeMediaPreview = remember(config, promptInput) {
            AiClient.shared.previewAnalysisPrompt(
                config = config,
                templateOverride = promptInput,
                outputRequirementsOverride = ""
            )
        }
        AiExactPromptPreviewCard(
            title = "Prompt Preview",
            systemPromptText = config.analysisSystemPrompt,
            promptText = activeMediaPreview,
            isCustomOverride = config.analysisFinalPromptOverride.isNotBlank() ||
                config.analysisSystemPrompt.isNotBlank(),
            onSave = { sys, finalPrompt ->
                scope.launch {
                    prefs.setAiAnalysisSystemPrompt(sys.orEmpty())
                    val trimmedFinal = finalPrompt.trim()
                    prefs.setAiAnalysisFinalPromptOverride(
                        if (trimmedFinal == defaultMediaPreview.trim()) "" else trimmedFinal
                    )
                }
            },
            onReset = {
                scope.launch {
                    prefs.setAiAnalysisSystemPrompt("")
                    prefs.setAiAnalysisFinalPromptOverride("")
                }
            },
            testTag = "ai_media_exact_prompt_preview"
        )
    }
}

@Composable
internal fun AiAskEmreScreen(
    configuredProviders: List<AiProviderProfile>,
    assignedProviderId: String?,
    defaultProvider: AiProviderProfile?,
    prefs: PreferencesRepository,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var cachedTuning by remember { mutableStateOf(KnowledgeIndexingSettings.load(context)) }

    var selectedProfileKey by remember { mutableStateOf(AskEmrePromptProfile.GLOBAL_INSTRUCTIONS.storageKey) }
    val selectedProfile = AskEmrePromptProfile.entries.firstOrNull { it.storageKey == selectedProfileKey }
        ?: AskEmrePromptProfile.GLOBAL_INSTRUCTIONS
    var promptInput by remember(selectedProfileKey) {
        mutableStateOf(cachedTuning.promptFor(selectedProfile))
    }
    var promptFeedback by remember { mutableStateOf<String?>(null) }
    var finalSystemPromptOverride by remember { mutableStateOf(cachedTuning.qaFinalSystemPromptOverride) }

    var qaContextWindow by remember { mutableIntStateOf(cachedTuning.qaContextWindowTokens) }
    var qaMaxSources by remember { mutableIntStateOf(cachedTuning.qaMaxSourceChunks) }
    var qaMaxTokens by remember { mutableIntStateOf(cachedTuning.qaMaxResponseTokens) }
    var qaTemperature by remember { mutableFloatStateOf(cachedTuning.qaTemperature) }
    var qaFeedback by remember { mutableStateOf<String?>(null) }

    var nativeToolsEnabled by remember { mutableStateOf(cachedTuning.qaNativeToolsEnabled) }
    var parallelReadOnlyTools by remember { mutableStateOf(cachedTuning.qaParallelReadOnlyTools) }
    var rollingCompactionEnabled by remember { mutableStateOf(cachedTuning.qaRollingCompactionEnabled) }
    var streamingPacingEnabled by remember { mutableStateOf(cachedTuning.qaStreamingPacingEnabled) }
    var privacyPolicyMode by remember { mutableStateOf(cachedTuning.qaPrivacyPolicyMode) }
    var maxAgentIterations by remember { mutableIntStateOf(cachedTuning.qaMaxAgentIterations) }

    fun persistAgentEngine() {
        KnowledgeIndexingSettings.saveAgentEngineSettings(
            context = context,
            nativeToolsEnabled = nativeToolsEnabled,
            parallelReadOnlyTools = parallelReadOnlyTools,
            rollingCompactionEnabled = rollingCompactionEnabled,
            streamingPacingEnabled = streamingPacingEnabled,
            privacyPolicyMode = privacyPolicyMode,
            maxAgentIterations = maxAgentIterations
        )
        cachedTuning = cachedTuning.copy(
            qaNativeToolsEnabled = nativeToolsEnabled,
            qaParallelReadOnlyTools = parallelReadOnlyTools,
            qaRollingCompactionEnabled = rollingCompactionEnabled,
            qaStreamingPacingEnabled = streamingPacingEnabled,
            qaPrivacyPolicyMode = privacyPolicyMode,
            qaMaxAgentIterations = maxAgentIterations
        )
    }

    AiScreenScaffold(title = "Ask Emre", onBack = onBack, bottomBar = bottomBar) {
        AiFeatureProviderSelector(
            slot = AiFeatureSlot.ASK_EMRE,
            configuredProviders = configuredProviders,
            assignedProviderId = assignedProviderId,
            defaultProvider = defaultProvider,
            prefs = prefs
        )

        AiSectionLabel("Assistant Behavior")
        AiGroupedCard(
            modifier = Modifier.testTag("ai_agent_engine_card")
        ) {
            AiSwitchRow(
                icon = Icons.Outlined.AutoAwesome,
                title = "Direct App Actions",
                checked = nativeToolsEnabled,
                onCheckedChange = {
                    nativeToolsEnabled = it
                    persistAgentEngine()
                }
            )
            AiCardDivider()
            AiSwitchRow(
                icon = Icons.Outlined.Tune,
                title = "Run Searches in Parallel",
                checked = parallelReadOnlyTools,
                onCheckedChange = {
                    parallelReadOnlyTools = it
                    persistAgentEngine()
                }
            )
            AiCardDivider()
            AiSwitchRow(
                icon = Icons.Outlined.Layers,
                title = "Auto-Summarize Long Chats",
                checked = rollingCompactionEnabled,
                onCheckedChange = {
                    rollingCompactionEnabled = it
                    persistAgentEngine()
                }
            )
            AiCardDivider()
            AiSwitchRow(
                icon = Icons.Outlined.Search,
                title = "Smooth Typing Effect",
                checked = streamingPacingEnabled,
                onCheckedChange = {
                    streamingPacingEnabled = it
                    persistAgentEngine()
                }
            )
            AiCardDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Local vs. Cloud Routing",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FileToolScrollableChoicePillRow(
                    options = KnowledgeIndexingSettings.QA_PRIVACY_POLICY_OPTIONS,
                    selectedOption = privacyPolicyMode,
                    labelFor = { mode -> mode.lowercase().replaceFirstChar { it.uppercase() } },
                    onSelect = {
                        privacyPolicyMode = it
                        persistAgentEngine()
                    },
                    modifier = Modifier.testTag("ai_privacy_routing_pills")
                )

                Text(
                    text = "Max Tool Rounds",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FileToolScrollableChoicePillRow(
                    options = KnowledgeIndexingSettings.QA_AGENT_ITERATION_PRESETS,
                    selectedOption = maxAgentIterations,
                    labelFor = { "$it" },
                    onSelect = {
                        maxAgentIterations = it
                        persistAgentEngine()
                    },
                    modifier = Modifier.testTag("ai_max_tool_rounds_pills")
                )
            }
        }

        var askLimits by remember { mutableStateOf(EmreLimitsStore.load(context)) }
        AiSectionLabel("Context & Tool Budgets")
        AiGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AiLimitChoiceBlock(
                    label = "Cloud History Budget",
                    options = EmreLimitsConfig.QA_HISTORY_PRESETS,
                    selectedOption = askLimits.qaCloudHistoryCharBudget,
                    suffix = "chars",
                    testTag = "ai_limit_cloud_history_pills",
                    onSelect = { value ->
                        askLimits = EmreLimitsStore.update(context) { it.copy(qaCloudHistoryCharBudget = value) }
                    }
                )
                AiLimitChoiceBlock(
                    label = "File & Web Read Limit",
                    options = EmreLimitsConfig.QA_TOOL_READ_PRESETS,
                    selectedOption = askLimits.qaToolReadMaxChars,
                    suffix = "chars",
                    testTag = "ai_limit_tool_read_pills",
                    onSelect = { value ->
                        askLimits = EmreLimitsStore.update(context) { it.copy(qaToolReadMaxChars = value) }
                    }
                )
                AiLimitChoiceBlock(
                    label = "Attachment Text Limit",
                    options = EmreLimitsConfig.QA_ATTACHMENT_PRESETS,
                    selectedOption = askLimits.qaMaxAttachmentChars,
                    suffix = "chars",
                    testTag = "ai_limit_attachment_pills",
                    onSelect = { value ->
                        askLimits = EmreLimitsStore.update(context) { it.copy(qaMaxAttachmentChars = value) }
                    }
                )
                AiLimitChoiceBlock(
                    label = "Gallery Scan Rows",
                    options = EmreLimitsConfig.GALLERY_ROW_PRESETS,
                    selectedOption = askLimits.galleryAgentMaxRows,
                    testTag = "ai_limit_gallery_rows_pills",
                    onSelect = { value ->
                        askLimits = EmreLimitsStore.update(context) { it.copy(galleryAgentMaxRows = value) }
                    }
                )
                AiLimitChoiceBlock(
                    label = "Browser History Retention",
                    options = EmreLimitsConfig.RETENTION_PRESETS,
                    selectedOption = askLimits.browserMaxHistory,
                    testTag = "ai_limit_browser_history_pills",
                    onSelect = { value ->
                        askLimits = EmreLimitsStore.update(context) { it.copy(browserMaxHistory = value) }
                    }
                )
            }
        }

        AiCollapsibleCard(
            title = "Prompt",
            icon = Icons.Outlined.Edit,
            summary = selectedProfile.title,
            initiallyExpanded = false,
            modifier = Modifier.testTag("ai_vault_qa_card")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FileToolScrollableChoicePillRow(
                    options = AskEmrePromptProfile.entries,
                    selectedOption = selectedProfile,
                    labelFor = { it.title },
                    onSelect = { profile ->
                        selectedProfileKey = profile.storageKey
                        promptFeedback = null
                    },
                    modifier = Modifier.testTag("ai_prompt_profile_selector")
                )

                EmreTextField(
                    value = promptInput,
                    onValueChange = { promptInput = it; promptFeedback = null },
                    label = { Text(selectedProfile.title, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)) },
                    minLines = 5,
                    maxLines = 12,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_prompt_profile_editor")
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            keyboardController?.hide()
                            KnowledgeIndexingSettings.resetPromptProfile(context, selectedProfile)
                            promptInput = KnowledgeIndexingSettings.defaultPromptFor(selectedProfile)
                            promptFeedback = "Reset"
                        },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_prompt_profile_reset")
                    ) { Text("Reset") }
                    Button(
                        onClick = {
                            keyboardController?.hide()
                            val toSave = promptInput.trim().ifBlank {
                                KnowledgeIndexingSettings.defaultPromptFor(selectedProfile)
                            }
                            KnowledgeIndexingSettings.savePromptProfile(context, selectedProfile, toSave)
                            promptInput = toSave
                            promptFeedback = "Saved"
                        },
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_prompt_profile_save")
                    ) { Text("Save") }
                }

                promptFeedback?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("ai_prompt_profile_feedback")
                    )
                }
            }
        }

        val previewTuning = remember(cachedTuning, promptInput, selectedProfile, finalSystemPromptOverride) {
            val current = cachedTuning.copy(
                qaFinalSystemPromptOverride = finalSystemPromptOverride
            )
            if (selectedProfile == AskEmrePromptProfile.GLOBAL_INSTRUCTIONS) {
                current.copy(qaSystemPrompt = promptInput)
            } else {
                current.copy(qaPromptProfiles = current.qaPromptProfiles + (selectedProfile to promptInput))
            }
        }
        val previewTaskProfile = if (selectedProfile == AskEmrePromptProfile.GLOBAL_INSTRUCTIONS) {
            AskEmrePromptProfile.GENERAL_CHAT
        } else {
            selectedProfile
        }
        val previewIncludeWorkspace = selectedProfile == AskEmrePromptProfile.WORKSPACE_INSTRUCTIONS
        val previewIncludeSources = selectedProfile == AskEmrePromptProfile.RUNTIME_CONTEXT ||
            selectedProfile == AskEmrePromptProfile.OUTPUT_CONSTRAINTS ||
            selectedProfile == AskEmrePromptProfile.VAULT_QA
        val defaultAskEmrePreview = remember(previewTuning, previewTaskProfile, previewIncludeWorkspace, previewIncludeSources) {
            VaultGroundedQaEngine.buildAskEmreSystemPrompt(
                tuning = previewTuning,
                taskProfile = previewTaskProfile,
                includeWorkspaceInstructions = previewIncludeWorkspace,
                includeSourceContextInstructions = previewIncludeSources,
                ignoreFinalOverride = true
            )
        }
        val activeAskEmrePreview = remember(previewTuning, previewTaskProfile, previewIncludeWorkspace, previewIncludeSources) {
            VaultGroundedQaEngine.buildAskEmreSystemPrompt(
                tuning = previewTuning,
                taskProfile = previewTaskProfile,
                includeWorkspaceInstructions = previewIncludeWorkspace,
                includeSourceContextInstructions = previewIncludeSources
            )
        }
        AiExactPromptPreviewCard(
            title = "Prompt Preview",
            promptLabel = "Final system prompt",
            promptText = activeAskEmrePreview,
            isCustomOverride = finalSystemPromptOverride.isNotBlank(),
            onSave = { _, finalPrompt ->
                val trimmedFinal = finalPrompt.trim()
                val overrideToSave = if (trimmedFinal == defaultAskEmrePreview.trim()) "" else trimmedFinal
                KnowledgeIndexingSettings.saveFinalSystemPromptOverride(context, overrideToSave)
                finalSystemPromptOverride = overrideToSave
            },
            onReset = {
                KnowledgeIndexingSettings.resetFinalSystemPromptOverride(context)
                finalSystemPromptOverride = ""
            },
            testTag = "ai_ask_emre_exact_prompt_preview"
        )

        AiCollapsibleCard(
            title = "Parameters",
            icon = Icons.Outlined.Tune,
            summary = "$qaMaxTokens tok",
            initiallyExpanded = false
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Context Window",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FileToolScrollableChoicePillRow(
                    options = KnowledgeIndexingSettings.QA_CONTEXT_WINDOW_PRESETS,
                    selectedOption = qaContextWindow,
                    labelFor = { preset ->
                        when {
                            preset == 0 -> "Auto"
                            preset < 1024 -> "$preset"
                            else -> "${preset / 1024}K"
                        }
                    },
                    onSelect = {
                        qaContextWindow = it
                        qaFeedback = null
                    }
                )

                Text(
                    text = "Source Chunks · $qaMaxSources",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Slider(
                    value = qaMaxSources.toFloat(),
                    onValueChange = {
                        qaMaxSources = it.roundToInt().coerceIn(
                            KnowledgeIndexingSettings.MIN_QA_SOURCE_CHUNKS,
                            KnowledgeIndexingSettings.MAX_QA_SOURCE_CHUNKS
                        )
                        qaFeedback = null
                    },
                    valueRange = KnowledgeIndexingSettings.MIN_QA_SOURCE_CHUNKS.toFloat()..KnowledgeIndexingSettings.MAX_QA_SOURCE_CHUNKS.toFloat()
                )

                Text(
                    text = "Max Tokens · $qaMaxTokens",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Slider(
                    value = qaMaxTokens.toFloat(),
                    onValueChange = {
                        qaMaxTokens = ((it / 256f).roundToInt() * 256).coerceIn(
                            KnowledgeIndexingSettings.MIN_QA_RESPONSE_TOKENS,
                            KnowledgeIndexingSettings.MAX_QA_RESPONSE_TOKENS
                        )
                        qaFeedback = null
                    },
                    valueRange = KnowledgeIndexingSettings.MIN_QA_RESPONSE_TOKENS.toFloat()..KnowledgeIndexingSettings.MAX_QA_RESPONSE_TOKENS.toFloat()
                )

                Text(
                    text = "Temperature · ${String.format(java.util.Locale.US, "%.2f", qaTemperature)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Slider(
                    value = qaTemperature,
                    onValueChange = {
                        qaTemperature = ((it * 20f).roundToInt() / 20f).coerceIn(
                            KnowledgeIndexingSettings.MIN_QA_TEMPERATURE,
                            KnowledgeIndexingSettings.MAX_QA_TEMPERATURE
                        )
                        qaFeedback = null
                    },
                    valueRange = KnowledgeIndexingSettings.MIN_QA_TEMPERATURE..KnowledgeIndexingSettings.MAX_QA_TEMPERATURE
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            KnowledgeIndexingSettings.resetQaParameters(context)
                            qaContextWindow = KnowledgeIndexingSettings.DEFAULT_QA_CONTEXT_WINDOW_AUTO
                            qaMaxSources = KnowledgeIndexingSettings.DEFAULT_QA_MAX_SOURCE_CHUNKS
                            qaMaxTokens = KnowledgeIndexingSettings.DEFAULT_QA_MAX_RESPONSE_TOKENS
                            qaTemperature = KnowledgeIndexingSettings.DEFAULT_QA_TEMPERATURE
                            qaFeedback = "Reset"
                        },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_vault_qa_reset_button")
                    ) { Text("Reset") }
                    Button(
                        onClick = {
                            KnowledgeIndexingSettings.saveQaTuning(
                                context = context,
                                contextWindowTokens = qaContextWindow,
                                maxSourceChunks = qaMaxSources,
                                maxResponseTokens = qaMaxTokens,
                                systemPrompt = KnowledgeIndexingSettings.load(context).qaSystemPrompt,
                                temperature = qaTemperature
                            )
                            qaFeedback = "Saved"
                        },
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_vault_qa_save_button")
                    ) { Text("Save") }
                }

                qaFeedback?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("ai_vault_qa_save_feedback")
                    )
                }
            }
        }
    }
}

@Composable
internal fun AiBookmarksScreen(
    configuredProviders: List<AiProviderProfile>,
    assignedProviderId: String?,
    defaultProvider: AiProviderProfile?,
    prefs: PreferencesRepository,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val initialSettings = remember(context) { WebClipperEngine.getSettings(context) }
    val settings by WebClipperEngine.settingsFlow.collectAsStateWithLifecycle(initialValue = initialSettings)

    var systemPromptInput by remember(settings.aiEnrichmentSystemPrompt) {
        mutableStateOf(settings.aiEnrichmentSystemPrompt)
    }
    var promptInput by remember(settings.aiEnrichmentPrompt) { mutableStateOf(settings.aiEnrichmentPrompt) }
    var feedback by remember { mutableStateOf<String?>(null) }

    AiScreenScaffold(title = "Bookmarks", onBack = onBack, bottomBar = bottomBar) {
        AiFeatureProviderSelector(
            slot = AiFeatureSlot.BOOKMARKS,
            configuredProviders = configuredProviders,
            assignedProviderId = assignedProviderId,
            defaultProvider = defaultProvider,
            prefs = prefs
        )

        AiSectionLabel("Automation")
        AiGroupedCard {
            AiSwitchRow(
                icon = Icons.Outlined.AutoAwesome,
                title = "Auto AI enrichment",
                checked = settings.autoAiEnrichment,
                onCheckedChange = { enabled ->
                    WebClipperEngine.updateSettings(context) { it.copy(autoAiEnrichment = enabled) }
                }
            )
            AiCardDivider()
            AiSwitchRow(
                title = "Include existing tags",
                checked = settings.aiEnrichmentIncludeExistingTags,
                onCheckedChange = { enabled ->
                    WebClipperEngine.updateSettings(context) { it.copy(aiEnrichmentIncludeExistingTags = enabled) }
                }
            )
        }

        AiCollapsibleCard(
            title = "Request Tuning",
            icon = Icons.Outlined.Tune,
            summary = "${settings.aiEnrichmentTimeoutMs / 1000L}s · ${settings.aiEnrichmentMaxTokens} tok",
            initiallyExpanded = false,
            modifier = Modifier.testTag("ai_bookmark_request_tuning_card")
        ) {
            BookmarkAiTuningControls(
                settings = settings,
                onSettingsChange = { update ->
                    WebClipperEngine.updateSettings(context, update)
                }
            )
        }

        AiCollapsibleCard(
            title = "Prompt",
            icon = Icons.Outlined.Edit,
            initiallyExpanded = false
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EmreTextField(
                    value = systemPromptInput,
                    onValueChange = { systemPromptInput = it; feedback = null },
                    label = { Text("System prompt") },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_bookmark_enrichment_system_prompt_input")
                )
                EmreTextField(
                    value = promptInput,
                    onValueChange = { promptInput = it; feedback = null },
                    label = { Text("Instructions") },
                    minLines = 5,
                    maxLines = 12,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_bookmark_enrichment_prompt_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            keyboardController?.hide()
                            WebClipperEngine.updateSettings(context) {
                                it.copy(
                                    aiEnrichmentSystemPrompt = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT,
                                    aiEnrichmentPrompt = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                                )
                            }
                            systemPromptInput = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                            promptInput = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                            feedback = "Reset"
                        },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_bookmark_enrichment_prompt_reset")
                    ) { Text("Reset") }
                    Button(
                        onClick = {
                            keyboardController?.hide()
                            val savedSystem = systemPromptInput.trim()
                            val saved = promptInput.trim().ifBlank { DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT }
                            WebClipperEngine.updateSettings(context) {
                                it.copy(
                                    aiEnrichmentSystemPrompt = savedSystem,
                                    aiEnrichmentPrompt = saved
                                )
                            }
                            systemPromptInput = savedSystem
                            promptInput = saved
                            feedback = "Saved"
                        },
                        enabled = promptInput.trim() != settings.aiEnrichmentPrompt.trim() ||
                            systemPromptInput.trim() != settings.aiEnrichmentSystemPrompt.trim(),
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_bookmark_enrichment_prompt_save")
                    ) { Text("Save") }
                }
                feedback?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("ai_bookmark_enrichment_prompt_feedback")
                    )
                }
            }
        }

        val (_, defaultPreviewUser) = remember(settings, systemPromptInput, promptInput) {
            WebClipperEngine.previewAiEnrichmentRequest(
                settings = settings,
                systemPromptOverride = systemPromptInput,
                userPromptOverride = promptInput,
                finalPromptOverride = ""
            )
        }
        val (previewSys, previewUser) = remember(settings, systemPromptInput, promptInput) {
            WebClipperEngine.previewAiEnrichmentRequest(
                settings = settings,
                systemPromptOverride = systemPromptInput,
                userPromptOverride = promptInput
            )
        }
        AiExactPromptPreviewCard(
            title = "Prompt Preview",
            systemPromptText = previewSys,
            promptLabel = "Final user prompt",
            promptText = previewUser,
            isCustomOverride = settings.aiEnrichmentFinalPromptOverride.isNotBlank(),
            onSave = { sys, finalPrompt ->
                val savedSystem = sys?.trim().orEmpty()
                    .ifBlank { DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT }
                val trimmedFinal = finalPrompt.trim()
                val overrideToSave = if (trimmedFinal == defaultPreviewUser.trim()) "" else trimmedFinal
                WebClipperEngine.updateSettings(context) {
                    it.copy(
                        aiEnrichmentSystemPrompt = savedSystem,
                        aiEnrichmentFinalPromptOverride = overrideToSave
                    )
                }
                systemPromptInput = savedSystem
            },
            onReset = {
                WebClipperEngine.updateSettings(context) {
                    it.copy(
                        aiEnrichmentSystemPrompt = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT,
                        aiEnrichmentFinalPromptOverride = ""
                    )
                }
                systemPromptInput = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
            },
            testTag = "ai_bookmark_exact_prompt_preview"
        )
    }
}

@Composable
internal fun AiOcrScreen(
    configuredProviders: List<AiProviderProfile>,
    assignedProviderId: String?,
    defaultProvider: AiProviderProfile?,
    prefs: PreferencesRepository,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val ocrModes = remember { listOf("Cloud OCR", "AI Text Reader") }
    var selectedMode by remember { mutableStateOf(ocrModes.first()) }
    var ocrPrompt by remember { mutableStateOf(AiOcrEnricher.resolveEnrichmentInstructions(context)) }
    var ocrSystemPrompt by remember { mutableStateOf(AiOcrEnricher.getCustomSystemPrompt(context)) }
    var ocrFinalPromptOverride by remember { mutableStateOf(AiOcrEnricher.getCustomFinalPromptOverride(context)) }
    val selectedLocalModel = remember { VlmModelManager.getSelectedModel(context) }
    var localVlmOcrPrompt by remember {
        mutableStateOf(VlmModelManager.resolveOcrPrompt(context, selectedLocalModel))
    }
    var feedback by remember { mutableStateOf<String?>(null) }

    AiScreenScaffold(title = "Text Recognition (OCR)", onBack = onBack, bottomBar = bottomBar) {
        AiFeatureProviderSelector(
            slot = AiFeatureSlot.OCR_VLM,
            configuredProviders = configuredProviders,
            assignedProviderId = assignedProviderId,
            defaultProvider = defaultProvider,
            prefs = prefs
        )

        AiCollapsibleCard(
            title = "Prompt",
            icon = Icons.Outlined.Edit,
            summary = selectedMode,
            initiallyExpanded = true,
            modifier = Modifier.testTag("ai_ocr_prompt_card")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FileToolScrollableChoicePillRow(
                    options = ocrModes,
                    selectedOption = selectedMode,
                    labelFor = { it },
                    onSelect = {
                        selectedMode = it
                        feedback = null
                    }
                )

                if (selectedMode == "Cloud OCR") {
                    EmreTextField(
                        value = ocrPrompt,
                        onValueChange = { ocrPrompt = it; feedback = null },
                        label = { Text("Instructions") },
                        minLines = 5,
                        maxLines = 12,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_ocr_prompt_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                keyboardController?.hide()
                                AiOcrEnricher.setCustomEnrichmentPrompt(context, "")
                                ocrPrompt = AiOcrEnricher.DEFAULT_ENRICHMENT_INSTRUCTIONS
                                feedback = "Reset"
                            },
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_ocr_prompt_reset_button")
                        ) { Text("Reset") }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                AiOcrEnricher.setCustomEnrichmentPrompt(context, ocrPrompt)
                                feedback = "Saved"
                            },
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_ocr_prompt_save_button")
                        ) { Text("Save") }
                    }
                } else {
                    EmreTextField(
                        value = localVlmOcrPrompt,
                        onValueChange = { localVlmOcrPrompt = it; feedback = null },
                        label = { Text("AI text reading prompt") },
                        minLines = 3,
                        maxLines = 8,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_deep_read_prompt_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                keyboardController?.hide()
                                VlmModelManager.setCustomOcrPrompt(context, "")
                                localVlmOcrPrompt = selectedLocalModel.defaultPrompt
                                feedback = "Reset"
                            },
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("Reset") }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                val clean = localVlmOcrPrompt.trim()
                                VlmModelManager.setCustomOcrPrompt(
                                    context,
                                    if (clean == selectedLocalModel.defaultPrompt) "" else clean
                                )
                                localVlmOcrPrompt = VlmModelManager.resolveOcrPrompt(context, selectedLocalModel)
                                feedback = "Saved"
                            },
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier.weight(1f)
                        ) { Text("Save") }
                    }
                }

                feedback?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("ai_ocr_prompt_save_feedback")
                    )
                }
            }
        }

        if (selectedMode == "Cloud OCR") {
            val defaultOcrPreview = remember(ocrPrompt) {
                AiOcrEnricher.previewEnrichmentPrompt(ocrPrompt, finalPromptOverride = "")
            }
            val activeOcrPreview = remember(ocrPrompt, ocrFinalPromptOverride) {
                AiOcrEnricher.previewEnrichmentPrompt(ocrPrompt, finalPromptOverride = ocrFinalPromptOverride)
            }
            AiExactPromptPreviewCard(
                title = "Prompt Preview",
                systemPromptText = ocrSystemPrompt,
                promptText = activeOcrPreview,
                isCustomOverride = ocrFinalPromptOverride.isNotBlank() || ocrSystemPrompt.isNotBlank(),
                onSave = { sys, finalPrompt ->
                    val savedSystem = sys.orEmpty().trim()
                    val trimmedFinal = finalPrompt.trim()
                    val overrideToSave = if (trimmedFinal == defaultOcrPreview.trim()) "" else trimmedFinal
                    AiOcrEnricher.setCustomSystemPrompt(context, savedSystem)
                    AiOcrEnricher.setCustomFinalPromptOverride(context, overrideToSave)
                    ocrSystemPrompt = savedSystem
                    ocrFinalPromptOverride = overrideToSave
                },
                onReset = {
                    AiOcrEnricher.setCustomSystemPrompt(context, "")
                    AiOcrEnricher.setCustomFinalPromptOverride(context, "")
                    ocrSystemPrompt = ""
                    ocrFinalPromptOverride = ""
                },
                testTag = "ai_ocr_exact_prompt_preview"
            )
        } else {
            AiExactPromptPreviewCard(
                title = "Prompt Preview",
                promptLabel = "Final prompt",
                promptText = localVlmOcrPrompt,
                isCustomOverride = VlmModelManager.getCustomOcrPrompt(context).isNotBlank(),
                onSave = { _, finalPrompt ->
                    val clean = finalPrompt.trim()
                    VlmModelManager.setCustomOcrPrompt(
                        context,
                        if (clean == selectedLocalModel.defaultPrompt) "" else clean
                    )
                    localVlmOcrPrompt = VlmModelManager.resolveOcrPrompt(context, selectedLocalModel)
                },
                onReset = {
                    VlmModelManager.setCustomOcrPrompt(context, "")
                    localVlmOcrPrompt = selectedLocalModel.defaultPrompt
                },
                testTag = "ai_deep_read_exact_prompt_preview"
            )
        }

        var ocrLimits by remember { mutableStateOf(EmreLimitsStore.load(context)) }
        AiSectionLabel("Limits")
        AiGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AiLimitChoiceBlock(
                    label = "PDF OCR Pages",
                    options = EmreLimitsConfig.PDF_OCR_PAGE_PRESETS,
                    selectedOption = ocrLimits.pdfOcrMaxPages,
                    suffix = "pages",
                    testTag = "ai_limit_pdf_ocr_pages_pills",
                    onSelect = { value ->
                        ocrLimits = EmreLimitsStore.update(context) { it.copy(pdfOcrMaxPages = value) }
                    }
                )
                AiLimitChoiceBlock(
                    label = "Background OCR Batch",
                    options = EmreLimitsConfig.OCR_BACKGROUND_BATCH_PRESETS,
                    selectedOption = ocrLimits.ocrBackgroundMaxItems,
                    suffix = "items",
                    testTag = "ai_limit_ocr_bg_batch_pills",
                    onSelect = { value ->
                        ocrLimits = EmreLimitsStore.update(context) { it.copy(ocrBackgroundMaxItems = value) }
                    }
                )
            }
        }
    }
}

@Composable
internal fun AiKnowledgeIndexingScreen(
    configuredProviders: List<AiProviderProfile> = emptyList(),
    assignedProviderId: String? = null,
    defaultProvider: AiProviderProfile? = null,
    prefs: PreferencesRepository? = null,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val initial = remember { KnowledgeIndexingSettings.load(context) }

    var autoIndexEnabled by remember { mutableStateOf(initial.autoIndexEnabled) }
    var includeAiDescribedMedia by remember { mutableStateOf(initial.includeAiDescribedMedia) }
    var includeOcrOrTranscriptOnlyMedia by remember { mutableStateOf(initial.includeOcrOrTranscriptOnlyMedia) }
    var pdfVisualCaptioningEnabled by remember { mutableStateOf(initial.pdfVisualCaptioningEnabled) }
    var maxFileSizeMb by remember { mutableIntStateOf(initial.maxFileSizeMb) }
    var maxChunks by remember { mutableIntStateOf(initial.maxChunksPerFile) }
    var maxFilesPerPass by remember { mutableIntStateOf(initial.maxFilesPerPass) }
    var chunkWordLimit by remember { mutableIntStateOf(initial.chunkWordLimit) }
    var chunkWordOverlap by remember { mutableIntStateOf(initial.chunkWordOverlap) }
    var excludedInput by remember {
        mutableStateOf(KnowledgeIndexingSettings.formatExcludedFolders(initial.extraExcludedFolders))
    }
    var extensionsInput by remember {
        mutableStateOf(KnowledgeIndexingSettings.formatExtensions(initial.effectiveExtensions))
    }
    var feedback by remember { mutableStateOf<String?>(null) }

    var indexedDocs by remember { mutableStateOf<List<IndexedKnowledgeDoc>>(emptyList()) }
    var workspaces by remember { mutableStateOf<List<VaultWorkspace>>(emptyList()) }
    var docRefreshTick by remember { mutableIntStateOf(0) }
    var docFeedback by remember { mutableStateOf<String?>(null) }

    var rerankerInstalled by remember { mutableStateOf(OnDeviceReranker.isInstalled(context)) }
    val rerankerState by RerankerDownloadSession.state.collectAsState()
    val rerankerDownloading = rerankerState.downloading
    val rerankerProgress = rerankerState.progress
    val rerankerStatus = rerankerState.status
    LaunchedEffect(rerankerState.refreshNonce) {
        rerankerInstalled = withContext(Dispatchers.IO) { OnDeviceReranker.isInstalled(context.applicationContext) }
    }

    LaunchedEffect(docRefreshTick) {
        val loaded = withContext(Dispatchers.IO) {
            val profile = SemanticIndexingSettings.getSelectedProfile(context)
            val kbCfg = com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings.load(context)
            val includeMedia = com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isMediaKnowledgeEnabled(kbCfg)
            val docs = runCatching {
                MediaKnowledgeStore.getInstance(context).listIndexedDocuments(
                    modelId = profile.knowledgeModelId,
                    onlyFilesAndNotes = !includeMedia,
                    limit = Int.MAX_VALUE
                ).filter { doc ->
                    !includeMedia ||
                        doc.mediaUri.startsWith("file://", ignoreCase = true) ||
                        doc.mediaUri.startsWith("note://", ignoreCase = true) ||
                        com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isSynthesizedMediaFingerprint(doc.fileFingerprint)
                }
            }.getOrDefault(emptyList())
            val ws = runCatching {
                VaultWorkspaceStore.getInstance(context).listWorkspaces().filterNot { it.isDefault }
            }.getOrDefault(emptyList())
            docs to ws
        }
        indexedDocs = loaded.first
        workspaces = loaded.second
    }

    AiScreenScaffold(title = "Document Indexing", onBack = onBack, bottomBar = bottomBar) {
        if (prefs != null) {
            AiFeatureProviderSelector(
                slot = AiFeatureSlot.VISUAL_GRAPH,
                configuredProviders = configuredProviders,
                assignedProviderId = assignedProviderId,
                defaultProvider = defaultProvider,
                prefs = prefs,
                sectionLabel = "Connections",
                defaultOptionPrefix = "Default"
            )
        }
        AiGroupedCard {
            Column(modifier = Modifier.fillMaxWidth()) {
                AiSwitchRow(
                    title = "Auto-Index Documents",
                    checked = autoIndexEnabled,
                    onCheckedChange = { enabled ->
                        autoIndexEnabled = enabled
                        KnowledgeIndexingSettings.saveAutoIndexEnabled(context, enabled)
                        IndexingForegroundService.markAutoTask(context, IndexingForegroundService.TASK_KNOWLEDGE, enabled)
                        if (enabled) {
                            KnowledgeFileWatcher.start(context)
                        } else {
                            KnowledgeFileWatcher.stop()
                        }
                    }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Include AI-Described Media",
                    checked = includeAiDescribedMedia,
                    onCheckedChange = { enabled ->
                        includeAiDescribedMedia = enabled
                        KnowledgeIndexingSettings.saveIncludeAiDescribedMedia(context, enabled)
                        UnifiedKnowledgeIndexer.invalidateCountCache()
                        KnowledgeLinkEvents.notifyChanged()
                        docRefreshTick++
                    }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Include OCR & Transcript Media",
                    checked = includeOcrOrTranscriptOnlyMedia,
                    onCheckedChange = { enabled ->
                        includeOcrOrTranscriptOnlyMedia = enabled
                        KnowledgeIndexingSettings.saveIncludeOcrOrTranscriptOnlyMedia(context, enabled)
                        UnifiedKnowledgeIndexer.invalidateCountCache()
                        KnowledgeLinkEvents.notifyChanged()
                        docRefreshTick++
                    }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "PDF Visual Captioning",
                    checked = pdfVisualCaptioningEnabled,
                    onCheckedChange = { enabled ->
                        pdfVisualCaptioningEnabled = enabled
                        KnowledgeIndexingSettings.savePdfVisualCaptioningEnabled(context, enabled)
                    }
                )
            }
        }
        AiCollapsibleCard(
            title = "Document Splitting & Limits",
            icon = Icons.Outlined.Tune,
            summary = if (chunkWordLimit == 0) "Auto" else "${chunkWordLimit}w",
            initiallyExpanded = false,
            modifier = Modifier.testTag("ai_knowledge_indexing_card")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (chunkWordLimit == 0) "Chunk Size · Auto" else "Chunk Size · $chunkWordLimit words",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    KnowledgeIndexingSettings.CHUNK_WORD_LIMIT_PRESETS.forEach { preset ->
                        val selected = chunkWordLimit == preset
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.inverseSurface
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            },
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    chunkWordLimit = preset
                                    feedback = null
                                }
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (preset == 0) "Auto" else preset.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.inverseOnSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Text("Chunk Overlap · $chunkWordOverlap words", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = chunkWordOverlap.toFloat(),
                    onValueChange = {
                        chunkWordOverlap = it.roundToInt().coerceIn(
                            KnowledgeIndexingSettings.MIN_CHUNK_WORD_OVERLAP,
                            KnowledgeIndexingSettings.MAX_CHUNK_WORD_OVERLAP
                        )
                        feedback = null
                    },
                    valueRange = KnowledgeIndexingSettings.MIN_CHUNK_WORD_OVERLAP.toFloat()..KnowledgeIndexingSettings.MAX_CHUNK_WORD_OVERLAP.toFloat()
                )

                Text(if (maxFileSizeMb <= 0) "Max File Size · Unlimited" else "Max File Size · $maxFileSizeMb MB", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = maxFileSizeMb.toFloat(),
                    onValueChange = {
                        maxFileSizeMb = it.roundToInt().coerceIn(
                            KnowledgeIndexingSettings.MIN_FILE_SIZE_MB,
                            KnowledgeIndexingSettings.MAX_FILE_SIZE_MB
                        )
                        feedback = null
                    },
                    valueRange = KnowledgeIndexingSettings.MIN_FILE_SIZE_MB.toFloat()..KnowledgeIndexingSettings.MAX_FILE_SIZE_MB.toFloat()
                )

                Text(if (maxChunks <= 0) "Chunks Per File · Unlimited" else "Chunks Per File · $maxChunks", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = maxChunks.toFloat(),
                    onValueChange = {
                        maxChunks = it.roundToInt().coerceIn(
                            KnowledgeIndexingSettings.MIN_CHUNKS_PER_FILE,
                            KnowledgeIndexingSettings.MAX_CHUNKS_PER_FILE
                        )
                        feedback = null
                    },
                    valueRange = KnowledgeIndexingSettings.MIN_CHUNKS_PER_FILE.toFloat()..KnowledgeIndexingSettings.MAX_CHUNKS_PER_FILE.toFloat()
                )

                Text(if (maxFilesPerPass <= 0) "Files Per Pass · Unlimited" else "Files Per Pass · $maxFilesPerPass", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = maxFilesPerPass.toFloat(),
                    onValueChange = {
                        maxFilesPerPass = it.roundToInt().coerceIn(
                            KnowledgeIndexingSettings.MIN_FILES_PER_PASS,
                            KnowledgeIndexingSettings.MAX_FILES_PER_PASS
                        )
                        feedback = null
                    },
                    valueRange = KnowledgeIndexingSettings.MIN_FILES_PER_PASS.toFloat()..KnowledgeIndexingSettings.MAX_FILES_PER_PASS.toFloat()
                )

                EmreTextField(
                    value = excludedInput,
                    onValueChange = { excludedInput = it; feedback = null },
                    label = { Text("Excluded folders") },
                    singleLine = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_knowledge_excluded_folders_input")
                )

                EmreTextField(
                    value = extensionsInput,
                    onValueChange = { extensionsInput = it; feedback = null },
                    label = { Text("File extensions") },
                    singleLine = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_knowledge_extensions_input")
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            keyboardController?.hide()
                            KnowledgeIndexingSettings.resetIndexingTuning(context)
                            maxFileSizeMb = KnowledgeIndexingSettings.DEFAULT_MAX_FILE_SIZE_MB
                            maxChunks = KnowledgeIndexingSettings.DEFAULT_MAX_CHUNKS_PER_FILE
                            maxFilesPerPass = KnowledgeIndexingSettings.DEFAULT_MAX_FILES_PER_PASS
                            chunkWordLimit = KnowledgeIndexingSettings.DEFAULT_CHUNK_WORD_LIMIT_AUTO
                            chunkWordOverlap = KnowledgeIndexingSettings.DEFAULT_CHUNK_WORD_OVERLAP
                            excludedInput = ""
                            extensionsInput = KnowledgeIndexingSettings.formatExtensions(
                                UnifiedKnowledgeIndexer.INDEXABLE_EXTENSIONS
                            )
                            feedback = "Reset"
                        },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_knowledge_indexing_reset_button")
                    ) { Text("Reset") }
                    Button(
                        onClick = {
                            keyboardController?.hide()
                            KnowledgeIndexingSettings.saveIndexingTuning(
                                context = context,
                                maxFileSizeMb = maxFileSizeMb,
                                maxChunksPerFile = maxChunks,
                                maxFilesPerPass = maxFilesPerPass,
                                extraExcludedFoldersRaw = excludedInput,
                                extensionsRaw = extensionsInput,
                                chunkWordLimit = chunkWordLimit,
                                chunkWordOverlap = chunkWordOverlap
                            )
                            val reloaded = KnowledgeIndexingSettings.load(context)
                            excludedInput = KnowledgeIndexingSettings.formatExcludedFolders(reloaded.extraExcludedFolders)
                            extensionsInput = KnowledgeIndexingSettings.formatExtensions(reloaded.effectiveExtensions)
                            feedback = "Saved"
                        },
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_knowledge_indexing_save_button")
                    ) { Text("Save") }
                }

                feedback?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("ai_knowledge_indexing_save_feedback")
                    )
                }
            }
        }

        AiSectionLabel("Search Ranking")
        AiGroupedCard(
            modifier = Modifier.testTag("ai_knowledge_reranker_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = OnDeviceReranker.MODEL_NAME,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Text(
                            text = when {
                                rerankerDownloading -> "${(rerankerProgress * 100).toInt()}%"
                                rerankerInstalled -> "Installed · ${OnDeviceReranker.APPROX_SIZE_LABEL}"
                                else -> OnDeviceReranker.APPROX_SIZE_LABEL
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (rerankerInstalled) {
                        OutlinedButton(
                            onClick = {
                                val appCtx = context.applicationContext
                                RerankerDownloadSession.scope.launch {
                                    withContext(Dispatchers.IO) { OnDeviceReranker.deleteModel(appCtx) }
                                    RerankerDownloadSession.update {
                                        it.copy(status = "Removed", refreshNonce = it.refreshNonce + 1L)
                                    }
                                }
                            },
                            shape = RoundedCornerShape(18.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) { Text("Delete", style = MaterialTheme.typography.labelMedium) }
                    } else {
                        Button(
                            enabled = !rerankerDownloading,
                            onClick = {
                                if (RerankerDownloadSession.current.downloading) return@Button
                                val appCtx = context.applicationContext
                                RerankerDownloadSession.update {
                                    it.copy(downloading = true, progress = 0f, status = null)
                                }
                                RerankerDownloadSession.scope.launch {
                                    runCatching {
                                        OnDeviceReranker.downloadModel(appCtx) { dl, total ->
                                            if (total > 0L) {
                                                val pct = (dl.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                                RerankerDownloadSession.update { it.copy(progress = pct) }
                                            }
                                        }
                                    }.onSuccess {
                                        RerankerDownloadSession.update {
                                            it.copy(
                                                downloading = false,
                                                progress = 1f,
                                                status = "Installed",
                                                refreshNonce = it.refreshNonce + 1L
                                            )
                                        }
                                    }.onFailure { err ->
                                        RerankerDownloadSession.update {
                                            it.copy(
                                                downloading = false,
                                                status = err.message ?: "Failed"
                                            )
                                        }
                                    }
                                }
                            },
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) { Text(if (rerankerDownloading) "Downloading" else "Download", style = MaterialTheme.typography.labelMedium) }
                    }
                }
                if (rerankerDownloading) {
                    LinearProgressIndicator(
                        progress = { rerankerProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                rerankerStatus?.let { st ->
                    Text(
                        text = st,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        AiCollapsibleCard(
            title = "Document Library",
            icon = Icons.Outlined.Folder,
            summary = "${indexedDocs.size}",
            initiallyExpanded = false,
            contentPadding = PaddingValues(0.dp),
            verticalSpacing = 0.dp,
            modifier = Modifier.testTag("ai_knowledge_indexed_docs_card")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = docFeedback ?: "${indexedDocs.size} documents",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val removed = withContext(Dispatchers.IO) {
                                UnifiedKnowledgeIndexer.pruneStaleDocuments(context)
                            }
                            docFeedback = "Pruned $removed"
                            docRefreshTick++
                        }
                    },
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("ai_knowledge_prune_stale_button")
                ) {
                    Text("Remove Missing", style = MaterialTheme.typography.labelMedium)
                }
            }
            if (indexedDocs.isNotEmpty()) {
                var docSearchQuery by remember { mutableStateOf("") }
                var visibleDocCount by remember(indexedDocs.size, docSearchQuery) { mutableIntStateOf(50) }
                val filteredDocs = remember(indexedDocs, docSearchQuery) {
                    val q = docSearchQuery.trim()
                    if (q.isEmpty()) indexedDocs
                    else indexedDocs.filter { it.title.contains(q, ignoreCase = true) || it.mediaUri.contains(q, ignoreCase = true) }
                }
                val displayedDocs = remember(filteredDocs, visibleDocCount) {
                    if (filteredDocs.size <= visibleDocCount) filteredDocs else filteredDocs.subList(0, visibleDocCount)
                }
                if (indexedDocs.size > 20) {
                    EmreTextField(
                        value = docSearchQuery,
                        onValueChange = { docSearchQuery = it },
                        placeholder = { Text("Filter ${indexedDocs.size} indexed items...") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
                AiCardDivider()
                displayedDocs.forEachIndexed { idx, doc ->
                    if (idx > 0) AiCardDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = doc.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            Text(
                                text = "${doc.chunkCount} chunks",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (workspaces.isNotEmpty()) {
                            var attachMenuExpanded by remember(doc.mediaUri) { mutableStateOf(false) }
                            Box {
                                OutlinedButton(
                                    onClick = { attachMenuExpanded = true },
                                    shape = RoundedCornerShape(16.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                ) {
                                    Text("Attach", style = MaterialTheme.typography.labelSmall)
                                }
                                DropdownMenu(
                                    expanded = attachMenuExpanded,
                                    onDismissRequest = { attachMenuExpanded = false }
                                ) {
                                    workspaces.forEach { ws ->
                                        DropdownMenuItem(
                                            text = { Text(ws.name, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)) },
                                            onClick = {
                                                attachMenuExpanded = false
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        VaultWorkspaceStore.getInstance(context).attachDocumentsToWorkspace(
                                                            ws.id,
                                                            listOf(doc.mediaUri to doc.title)
                                                        )
                                                    }
                                                    docFeedback = "Attached to ${ws.name}"
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        IconButton(
                            onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        MediaKnowledgeStore.getInstance(context).deleteDocument(doc.mediaUri)
                                    }
                                    docFeedback = "Removed"
                                    docRefreshTick++
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = "Remove",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                if (displayedDocs.size < filteredDocs.size) {
                    AiCardDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val remaining = filteredDocs.size - displayedDocs.size
                        OutlinedButton(
                            onClick = { visibleDocCount += 100 },
                            shape = RoundedCornerShape(18.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text("Show more ($remaining left)", style = MaterialTheme.typography.labelMedium)
                        }
                        if (remaining > 100) {
                            OutlinedButton(
                                onClick = { visibleDocCount = filteredDocs.size },
                                shape = RoundedCornerShape(18.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text("Show all", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AiResearchScreen(
    configuredProviders: List<AiProviderProfile>,
    assignedProviderId: String?,
    defaultProvider: AiProviderProfile?,
    prefs: PreferencesRepository,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var selectedSlot by remember { mutableStateOf(EmreResearchPromptSlot.QUERY_PLANNER) }
    var systemInput by remember(selectedSlot) {
        mutableStateOf(EmreResearchPromptSettings.getSystemPrompt(context, selectedSlot))
    }
    var userInput by remember(selectedSlot) {
        mutableStateOf(EmreResearchPromptSettings.getUserInstructions(context, selectedSlot))
    }
    var feedback by remember { mutableStateOf<String?>(null) }

    AiScreenScaffold(title = "Research", onBack = onBack, bottomBar = bottomBar) {
        AiFeatureProviderSelector(
            slot = AiFeatureSlot.RESEARCH,
            configuredProviders = configuredProviders,
            assignedProviderId = assignedProviderId,
            defaultProvider = defaultProvider,
            prefs = prefs,
            sectionLabel = "Model"
        )

        AiCollapsibleCard(
            title = "Prompt",
            icon = Icons.Outlined.Edit,
            summary = selectedSlot.label,
            initiallyExpanded = true,
            modifier = Modifier.testTag("ai_research_prompt_card")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FileToolScrollableChoicePillRow(
                    options = EmreResearchPromptSlot.entries,
                    selectedOption = selectedSlot,
                    labelFor = { it.label },
                    onSelect = {
                        selectedSlot = it
                        feedback = null
                    },
                    modifier = Modifier.testTag("ai_research_prompt_selector")
                )

                EmreTextField(
                    value = systemInput,
                    onValueChange = { systemInput = it; feedback = null },
                    label = { Text("System prompt") },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )

                EmreTextField(
                    value = userInput,
                    onValueChange = { userInput = it; feedback = null },
                    label = { Text("Instructions") },
                    minLines = 4,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            keyboardController?.hide()
                            EmreResearchPromptSettings.resetSlot(context, selectedSlot)
                            systemInput = selectedSlot.defaultSystemPrompt
                            userInput = selectedSlot.defaultUserInstructions
                            feedback = "Reset"
                        },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("Reset") }
                    Button(
                        onClick = {
                            keyboardController?.hide()
                            EmreResearchPromptSettings.savePrompt(context, selectedSlot, systemInput, userInput)
                            systemInput = EmreResearchPromptSettings.getSystemPrompt(context, selectedSlot)
                            userInput = EmreResearchPromptSettings.getUserInstructions(context, selectedSlot)
                            feedback = "Saved"
                        },
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier.weight(1f)
                    ) { Text("Save") }
                }

                feedback?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        AiExactPromptPreviewCard(
            title = "Prompt Preview",
            systemPromptText = systemInput,
            promptLabel = "Instructions",
            promptText = userInput,
            isCustomOverride = EmreResearchPromptSettings.isCustomized(context, selectedSlot),
            onSave = { sys, finalPrompt ->
                EmreResearchPromptSettings.savePrompt(
                    context = context,
                    slot = selectedSlot,
                    systemPrompt = sys.orEmpty(),
                    userInstructions = finalPrompt
                )
                systemInput = EmreResearchPromptSettings.getSystemPrompt(context, selectedSlot)
                userInput = EmreResearchPromptSettings.getUserInstructions(context, selectedSlot)
            },
            onReset = {
                EmreResearchPromptSettings.resetSlot(context, selectedSlot)
                systemInput = selectedSlot.defaultSystemPrompt
                userInput = selectedSlot.defaultUserInstructions
            },
            testTag = "ai_research_exact_prompt_preview"
        )

        var researchLimits by remember { mutableStateOf(EmreLimitsStore.load(context)) }
        AiSectionLabel("Limits")
        AiGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AiLimitChoiceBlock(
                    label = "Max Research Iterations",
                    options = EmreLimitsConfig.DEEP_RESEARCH_ITERATION_PRESETS,
                    selectedOption = researchLimits.deepResearchMaxIterations,
                    testTag = "ai_limit_research_iters_pills",
                    onSelect = { value ->
                        researchLimits = EmreLimitsStore.update(context) { it.copy(deepResearchMaxIterations = value) }
                    }
                )
                AiLimitChoiceBlock(
                    label = "Max Sources",
                    options = EmreLimitsConfig.DEEP_RESEARCH_SOURCE_PRESETS,
                    selectedOption = researchLimits.deepResearchMaxSources,
                    testTag = "ai_limit_research_sources_pills",
                    onSelect = { value ->
                        researchLimits = EmreLimitsStore.update(context) { it.copy(deepResearchMaxSources = value) }
                    }
                )
                AiLimitChoiceBlock(
                    label = "Source Snippet Budget",
                    options = EmreLimitsConfig.DEEP_RESEARCH_SNIPPET_PRESETS,
                    selectedOption = researchLimits.deepResearchSnippetChars,
                    suffix = "chars",
                    testTag = "ai_limit_research_snippet_pills",
                    onSelect = { value ->
                        researchLimits = EmreLimitsStore.update(context) { it.copy(deepResearchSnippetChars = value) }
                    }
                )
                AiLimitChoiceBlock(
                    label = "Summary Length Limit",
                    options = EmreLimitsConfig.DEEP_RESEARCH_TOKEN_PRESETS,
                    selectedOption = researchLimits.deepResearchMaxTokens,
                    testTag = "ai_limit_research_tokens_pills",
                    onSelect = { value ->
                        researchLimits = EmreLimitsStore.update(context) { it.copy(deepResearchMaxTokens = value) }
                    }
                )
            }
        }
    }
}

@Composable
internal fun AiConnectionsScreen(
    configuredProviders: List<AiProviderProfile>,
    assignedProviderId: String?,
    defaultProvider: AiProviderProfile?,
    prefs: PreferencesRepository,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var selectedSlot by remember { mutableStateOf(GraphPromptSlot.TRIPLE_EXTRACTION) }
    var systemInput by remember(selectedSlot) {
        mutableStateOf(GraphPromptSettings.getSystemPrompt(context, selectedSlot))
    }
    var userInput by remember(selectedSlot) {
        mutableStateOf(GraphPromptSettings.getUserInstructions(context, selectedSlot))
    }
    var feedback by remember { mutableStateOf<String?>(null) }

    AiScreenScaffold(title = "Connections", onBack = onBack, bottomBar = bottomBar) {
        AiFeatureProviderSelector(
            slot = AiFeatureSlot.VISUAL_GRAPH,
            configuredProviders = configuredProviders,
            assignedProviderId = assignedProviderId,
            defaultProvider = defaultProvider,
            prefs = prefs,
            sectionLabel = "Model",
            defaultOptionPrefix = "Default"
        )

        AiCollapsibleCard(
            title = "Prompt",
            icon = Icons.Outlined.Edit,
            summary = selectedSlot.label,
            initiallyExpanded = true,
            modifier = Modifier.testTag("ai_graph_prompt_card")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FileToolScrollableChoicePillRow(
                    options = GraphPromptSlot.entries,
                    selectedOption = selectedSlot,
                    labelFor = { it.label },
                    onSelect = {
                        selectedSlot = it
                        feedback = null
                    },
                    modifier = Modifier.testTag("ai_graph_prompt_selector")
                )

                EmreTextField(
                    value = systemInput,
                    onValueChange = { systemInput = it; feedback = null },
                    label = { Text("System prompt") },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )

                EmreTextField(
                    value = userInput,
                    onValueChange = { userInput = it; feedback = null },
                    label = { Text("Instructions") },
                    minLines = 4,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            keyboardController?.hide()
                            GraphPromptSettings.resetSlot(context, selectedSlot)
                            systemInput = selectedSlot.defaultSystemPrompt
                            userInput = selectedSlot.defaultUserInstructions
                            feedback = "Reset"
                        },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("Reset") }
                    Button(
                        onClick = {
                            keyboardController?.hide()
                            GraphPromptSettings.savePrompt(context, selectedSlot, systemInput, userInput)
                            systemInput = GraphPromptSettings.getSystemPrompt(context, selectedSlot)
                            userInput = GraphPromptSettings.getUserInstructions(context, selectedSlot)
                            feedback = "Saved"
                        },
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier.weight(1f)
                    ) { Text("Save") }
                }

                feedback?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        AiExactPromptPreviewCard(
            title = "Prompt Preview",
            systemPromptText = systemInput,
            promptLabel = "Instructions",
            promptText = userInput,
            isCustomOverride = GraphPromptSettings.isCustomized(context, selectedSlot),
            onSave = { sys, finalPrompt ->
                GraphPromptSettings.savePrompt(
                    context = context,
                    slot = selectedSlot,
                    systemPrompt = sys.orEmpty(),
                    userInstructions = finalPrompt
                )
                systemInput = GraphPromptSettings.getSystemPrompt(context, selectedSlot)
                userInput = GraphPromptSettings.getUserInstructions(context, selectedSlot)
            },
            onReset = {
                GraphPromptSettings.resetSlot(context, selectedSlot)
                systemInput = selectedSlot.defaultSystemPrompt
                userInput = selectedSlot.defaultUserInstructions
            },
            testTag = "ai_graph_exact_prompt_preview"
        )

        var graphAiBehavior by remember { mutableStateOf(GraphAiBehaviorSettings.load(context)) }
        var clusterCacheFeedback by remember { mutableStateOf<String?>(null) }
        AiSectionLabel("AI Graph")
        AiGroupedCard {
            Column(modifier = Modifier.fillMaxWidth()) {
                AiSwitchRow(
                    title = "Auto-Index Graph",
                    checked = graphAiBehavior.autoIndexEnabled,
                    onCheckedChange = { enabled ->
                        graphAiBehavior = GraphAiBehaviorSettings.update(context) { it.copy(autoIndexEnabled = enabled) }
                        IndexingForegroundService.markAutoTask(context, IndexingForegroundService.TASK_VISUAL_GRAPH, enabled)
                    }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "AI Cluster Naming",
                    checked = graphAiBehavior.aiClusterNaming,
                    onCheckedChange = { enabled ->
                        graphAiBehavior = GraphAiBehaviorSettings.update(context) { it.copy(aiClusterNaming = enabled) }
                    }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Auto-Explain Paths",
                    checked = graphAiBehavior.aiPathExplanation,
                    onCheckedChange = { enabled ->
                        graphAiBehavior = GraphAiBehaviorSettings.update(context) { it.copy(aiPathExplanation = enabled) }
                    }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "AI Semantic Search",
                    checked = graphAiBehavior.semanticVectorSearch,
                    onCheckedChange = { enabled ->
                        graphAiBehavior = GraphAiBehaviorSettings.update(context) { it.copy(semanticVectorSearch = enabled) }
                    }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "On-Device GGUF Fallback",
                    checked = graphAiBehavior.allowLocalGgufFallback,
                    onCheckedChange = { enabled ->
                        graphAiBehavior = GraphAiBehaviorSettings.update(context) { it.copy(allowLocalGgufFallback = enabled) }
                    }
                )
                AiCardDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = clusterCacheFeedback ?: "Cluster Name Cache",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    OutlinedButton(
                        onClick = {
                            val cleared = ConnectionGraphAiEngine.clearClusterLabelCache(context)
                            clusterCacheFeedback = if (cleared > 0) "Cleared $cleared cached names" else "Cache already empty"
                        },
                        shape = RoundedCornerShape(20.dp)
                    ) { Text("Clear") }
                }
            }
        }

        var graphLimits by remember { mutableStateOf(EmreLimitsStore.load(context)) }
        AiSectionLabel("Limits")
        AiGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AiLimitChoiceBlock(
                    label = "Sections per Document",
                    options = EmreLimitsConfig.KG_CHUNK_PRESETS,
                    selectedOption = graphLimits.kgMaxChunksPerDoc,
                    testTag = "ai_limit_kg_chunks_pills",
                    onSelect = { value ->
                        graphLimits = EmreLimitsStore.update(context) { it.copy(kgMaxChunksPerDoc = value) }
                    }
                )
                AiLimitChoiceBlock(
                    label = "Extraction Max Tokens",
                    options = EmreLimitsConfig.KG_TOKEN_PRESETS,
                    selectedOption = graphLimits.kgExtractionMaxTokens,
                    testTag = "ai_limit_kg_tokens_pills",
                    onSelect = { value ->
                        graphLimits = EmreLimitsStore.update(context) { it.copy(kgExtractionMaxTokens = value) }
                    }
                )
                AiLimitChoiceBlock(
                    label = "Connection Depth",
                    options = EmreLimitsConfig.KG_DEPTH_PRESETS,
                    selectedOption = graphLimits.kgMaxTraversalDepth,
                    suffix = "hops",
                    testTag = "ai_limit_kg_depth_pills",
                    onSelect = { value ->
                        graphLimits = EmreLimitsStore.update(context) { it.copy(kgMaxTraversalDepth = value) }
                    }
                )
            }
        }
    }
}

@Composable
internal fun AiSpeechScreen(
    configuredProviders: List<AiProviderProfile>,
    assignedProviderId: String?,
    defaultProvider: AiProviderProfile?,
    prefs: PreferencesRepository,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val appCtx = context.applicationContext
    LaunchedEffect(Unit) { SpeechToTextSettings.load(appCtx) }
    val sttConfig by SpeechToTextSettings.state.collectAsStateWithLifecycle()

    AiScreenScaffold(title = "Speech", onBack = onBack, bottomBar = bottomBar) {
        AiFeatureProviderSelector(
            slot = AiFeatureSlot.SPEECH_TRANSCRIPTION,
            configuredProviders = configuredProviders,
            assignedProviderId = assignedProviderId,
            defaultProvider = defaultProvider,
            prefs = prefs,
            sectionLabel = "Model",
            defaultOptionPrefix = "Default"
        )

        AiSectionLabel("Engine")
        AiGroupedCard {
            FileToolScrollableChoicePillRow(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                options = SpeechEngineMode.entries,
                selectedOption = sttConfig.engineMode,
                labelFor = { it.label },
                onSelect = { SpeechToTextSettings.setEngineMode(appCtx, it) }
            )
        }

        AiSectionLabel("Options")
        AiGroupedCard {
            AiSwitchRow(
                icon = Icons.Outlined.Tune,
                title = "Timestamps",
                checked = sttConfig.includeTimestamps,
                onCheckedChange = { SpeechToTextSettings.setIncludeTimestamps(appCtx, it) }
            )
            AiCardDivider()
            AiSwitchRow(
                icon = Icons.Outlined.AutoAwesome,
                title = "Identify Speakers",
                checked = sttConfig.enableSpeakerDiarization,
                onCheckedChange = { SpeechToTextSettings.setEnableSpeakerDiarization(appCtx, it) }
            )
            AiCardDivider()
            AiSwitchRow(
                icon = Icons.Outlined.Tune,
                title = "Auto-stop on Silence",
                checked = sttConfig.autoStopOnSilence,
                onCheckedChange = { SpeechToTextSettings.setAutoStopOnSilence(appCtx, it) }
            )
            AiCardDivider()
            AiSwitchRow(
                icon = Icons.Outlined.Tune,
                title = "Auto-punctuation",
                checked = sttConfig.autoPunctuation,
                onCheckedChange = { SpeechToTextSettings.setAutoPunctuation(appCtx, it) }
            )
            AiCardDivider()
            AiSwitchRow(
                icon = Icons.Outlined.AutoAwesome,
                title = "Live Device Preview",
                checked = sttConfig.liveAndroidPreview,
                onCheckedChange = { SpeechToTextSettings.setLiveAndroidPreview(appCtx, it) }
            )
        }

        var speechLimits by remember { mutableStateOf(EmreLimitsStore.load(appCtx)) }
        AiSectionLabel("Retention")
        AiGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AiLimitChoiceBlock(
                    label = "Saved Transcripts",
                    options = EmreLimitsConfig.RETENTION_PRESETS,
                    selectedOption = speechLimits.speechMaxTranscripts,
                    testTag = "ai_limit_speech_retention_pills",
                    onSelect = { value ->
                        speechLimits = EmreLimitsStore.update(appCtx) { it.copy(speechMaxTranscripts = value) }
                    }
                )
            }
        }
    }
}

@Composable
private fun AiLimitChoiceBlock(
    label: String,
    options: List<Int>,
    selectedOption: Int,
    suffix: String = "",
    testTag: String,
    onSelect: (Int) -> Unit
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    FileToolScrollableChoicePillRow(
        options = options,
        selectedOption = selectedOption,
        labelFor = { EmreLimitsConfig.formatLimitLabel(it, suffix) },
        onSelect = onSelect,
        modifier = Modifier.testTag(testTag)
    )
}

private data class RerankerDownloadState(
    val downloading: Boolean = false,
    val progress: Float = 0f,
    val status: String? = null,
    val refreshNonce: Long = 0L
)

private object RerankerDownloadSession {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(RerankerDownloadState())
    val state: StateFlow<RerankerDownloadState> = _state.asStateFlow()
    val current: RerankerDownloadState get() = _state.value
    fun update(transform: (RerankerDownloadState) -> RerankerDownloadState) = _state.update(transform)
}

@Composable
internal fun AiLocationScreen(
    configuredProviders: List<AiProviderProfile>,
    assignedProviderId: String?,
    defaultProvider: AiProviderProfile?,
    prefs: PreferencesRepository,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    var options by remember { mutableStateOf(AiLocationEstimationManager.ensureOptionsLoaded(context)) }

    fun update(transform: (AiLocationEstimationOptions) -> AiLocationEstimationOptions) {
        val next = transform(options)
        options = next
        AiLocationEstimationManager.updateOptions(context, next)
    }

    AiScreenScaffold(title = "AI Location", onBack = onBack, bottomBar = bottomBar) {
        AiFeatureProviderSelector(
            slot = AiFeatureSlot.AI_LOCATION,
            configuredProviders = configuredProviders,
            assignedProviderId = assignedProviderId,
            defaultProvider = defaultProvider,
            prefs = prefs
        )

        AiSectionLabel("Signals & Vision")
        AiGroupedCard {
            Column(modifier = Modifier.fillMaxWidth()) {
                AiSwitchRow(
                    title = "Vision AI Reasoning",
                    checked = options.enableVlmReasoning,
                    onCheckedChange = { enabled -> update { it.copy(enableVlmReasoning = enabled) } }
                )
                if (options.enableVlmReasoning) {
                    AiCardDivider()
                    AiSwitchRow(
                        title = "Vision AI Only on Low Confidence",
                        checked = options.vlmOnlyWhenLowConfidence,
                        onCheckedChange = { enabled -> update { it.copy(vlmOnlyWhenLowConfidence = enabled) } }
                    )
                }
                AiCardDivider()
                AiSwitchRow(
                    title = "Temporal Anchors",
                    checked = options.enableTemporalAnchors,
                    onCheckedChange = { enabled -> update { it.copy(enableTemporalAnchors = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Timeline Journey Signal",
                    checked = options.enableTimelineSignal,
                    onCheckedChange = { enabled -> update { it.copy(enableTimelineSignal = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Visual Place Recognition",
                    checked = options.enableVisualVpr,
                    onCheckedChange = { enabled -> update { it.copy(enableVisualVpr = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Offline GeoNames & CLIP",
                    checked = options.enableOfflineZeroShot,
                    onCheckedChange = { enabled -> update { it.copy(enableOfflineZeroShot = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "OCR Place Clues",
                    checked = options.enableOcrClues,
                    onCheckedChange = { enabled -> update { it.copy(enableOcrClues = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Social Co-Occurrence",
                    checked = options.enableSocialCooccurrence,
                    onCheckedChange = { enabled -> update { it.copy(enableSocialCooccurrence = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Routine Prior",
                    checked = options.enableRoutinePrior,
                    onCheckedChange = { enabled -> update { it.copy(enableRoutinePrior = enabled) } }
                )
            }
        }

        AiSectionLabel("Precision & Coverage")
        AiGroupedCard {
            Column(modifier = Modifier.fillMaxWidth()) {
                AiSwitchRow(
                    title = "Physics Verification",
                    checked = options.enablePhysicsVerification,
                    onCheckedChange = { enabled -> update { it.copy(enablePhysicsVerification = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Strict Precision Mode",
                    checked = options.strictPrecisionMode,
                    onCheckedChange = { enabled -> update { it.copy(strictPrecisionMode = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Allow File-Time Fallback",
                    checked = options.allowFileTimeFallback,
                    onCheckedChange = { enabled -> update { it.copy(allowFileTimeFallback = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Skip Screenshots & Downloads",
                    checked = options.skipScreenshotsAndDownloads,
                    onCheckedChange = { enabled -> update { it.copy(skipScreenshotsAndDownloads = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Auto Background Estimation",
                    checked = options.enableAutoBackgroundEstimation,
                    onCheckedChange = { enabled -> update { it.copy(enableAutoBackgroundEstimation = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Calendar Cross-Check",
                    checked = options.enableCalendarCrossCheck,
                    onCheckedChange = { enabled -> update { it.copy(enableCalendarCrossCheck = enabled) } }
                )
            }
        }

        AiSectionLabel("Timeline Vault")
        AiGroupedCard {
            Column(modifier = Modifier.fillMaxWidth()) {
                AiSwitchRow(
                    title = "Auto-Save Daily Journey Journals",
                    checked = options.autoSyncTimelineJournalsToVault,
                    onCheckedChange = { enabled -> update { it.copy(autoSyncTimelineJournalsToVault = enabled) } }
                )
                AiCardDivider()
                AiSwitchRow(
                    title = "Replace Old Journals on New Upload",
                    checked = options.pruneStaleTimelineJournalsOnReplace,
                    onCheckedChange = { enabled -> update { it.copy(pruneStaleTimelineJournalsOnReplace = enabled) } }
                )
            }
        }
    }
}

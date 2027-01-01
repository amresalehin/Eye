package com.amresalehin.emre.ai.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiProviderProfile
import com.amresalehin.emre.core.preferences.isOllamaEndpoint
import com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer
import kotlinx.coroutines.launch
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.ai.client.*

private data class AiProviderQuickPreset(
    val label: String,
    val baseUrl: String,
    val protocol: String
)

private val AI_PROVIDER_QUICK_PRESETS = listOf(
    AiProviderQuickPreset("OpenAI", "https://api.openai.com/v1", "openai"),
    AiProviderQuickPreset("DeepSeek", "https://api.deepseek.com/v1", "openai"),
    AiProviderQuickPreset("Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini"),
    AiProviderQuickPreset("Anthropic", "https://api.anthropic.com/v1", "anthropic"),
    AiProviderQuickPreset("OpenRouter", "https://openrouter.ai/api/v1", "openai"),
    AiProviderQuickPreset("Groq", "https://api.groq.com/openai/v1", "openai"),
    AiProviderQuickPreset("Ollama", "http://127.0.0.1:11434/v1", "openai")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiProvidersScreen(
    config: AiConfig,
    providers: List<AiProviderProfile>,
    providersLoaded: Boolean,
    featureAssignments: Map<AiFeatureSlot, String> = emptyMap(),
    prefs: PreferencesRepository,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val aiClient = AiClient.shared

    val configuredProviders = remember(providers) { providers.filter { it.isConfigured } }
    val remoteProviders = remember(providers) {
        providers.filterNot { LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl) }
    }
    val defaultProvider = remember(configuredProviders, config.providerId) {
        configuredProviders.firstOrNull { it.id == config.providerId } ?: configuredProviders.firstOrNull()
    }

    var defaultMenuExpanded by remember { mutableStateOf(false) }
    var isAddingProvider by remember { mutableStateOf(false) }
    var editingProviderId by remember { mutableStateOf<String?>(null) }
    var pendingDeleteProvider by remember { mutableStateOf<AiProviderProfile?>(null) }

    var nameInput by remember { mutableStateOf("") }
    var baseUrlInput by remember { mutableStateOf("") }
    var apiKeyInput by remember { mutableStateOf("") }
    var modelInput by remember { mutableStateOf("") }
    var protocolOverrideInput by remember { mutableStateOf("auto") }
    var customHeadersInput by remember { mutableStateOf("") }
    var showApiKey by remember { mutableStateOf(false) }

    var availableModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    var isFetchingModels by remember { mutableStateOf(false) }
    var isTestingConnection by remember { mutableStateOf(false) }
    var capabilityReport by remember { mutableStateOf<EndpointCapabilityReport?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun resetForm() {
        isAddingProvider = false
        editingProviderId = null
        nameInput = ""
        baseUrlInput = ""
        apiKeyInput = ""
        modelInput = ""
        protocolOverrideInput = "auto"
        customHeadersInput = ""
        showApiKey = false
        availableModels = emptyList()
        capabilityReport = null
        errorMessage = null
    }

    fun startEdit(provider: AiProviderProfile) {
        isAddingProvider = false
        editingProviderId = provider.id
        nameInput = provider.name
        baseUrlInput = provider.baseUrl
        apiKeyInput = provider.apiKey
        modelInput = provider.modelId
        protocolOverrideInput = provider.protocolOverride.ifBlank { "auto" }
        customHeadersInput = provider.customHeadersJson
        showApiKey = false
        availableModels = emptyList()
        capabilityReport = null
        statusMessage = null
        errorMessage = null
    }

    val showNewForm = shouldShowNewAiProviderForm(
        providersLoaded = providersLoaded,
        configuredProviderCount = remoteProviders.count { it.isConfigured },
        isAddingProvider = isAddingProvider,
        editingProviderId = editingProviderId
    )
    val showForm = showNewForm || editingProviderId != null

    AiScreenScaffold(
        title = "API Keys & Providers",
        onBack = onBack,
        bottomBar = bottomBar,
        trailingAction = {
            IconButton(
                onClick = {
                    editingProviderId = null
                    nameInput = ""
                    baseUrlInput = ""
                    apiKeyInput = ""
                    modelInput = ""
                    protocolOverrideInput = "auto"
                    customHeadersInput = ""
                    availableModels = emptyList()
                    capabilityReport = null
                    statusMessage = null
                    errorMessage = null
                    isAddingProvider = true
                },
                modifier = Modifier
                    .size(40.dp)
                    .testTag("ai_add_provider_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = "Add provider",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    ) {
        // Default Provider Selector (static single-row card matching sibling screens)
        AiSectionLabel("Default Provider")
        AiGroupedCard(
            modifier = Modifier.testTag("ai_default_model_card")
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = configuredProviders.isNotEmpty()) { defaultMenuExpanded = true }
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("ai_default_model_selector"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AiRowIconBadge(
                        icon = Icons.Outlined.AutoAwesome,
                        highlighted = defaultProvider != null
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = defaultProvider?.name ?: "None",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        if (defaultProvider != null) {
                            Text(
                                text = defaultProvider.modelId,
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
                    expanded = defaultMenuExpanded,
                    onDismissRequest = { defaultMenuExpanded = false }
                ) {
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
                            trailingIcon = if (provider.id == defaultProvider?.id) {
                                { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            onClick = {
                                defaultMenuExpanded = false
                                scope.launch { prefs.selectAiProvider(provider.id) }
                            }
                        )
                    }
                }
            }
        }

        if (configuredProviders.isNotEmpty()) {
            val customAssignedCount = remember(featureAssignments, configuredProviders) {
                AiFeatureSlot.entries.count { slot ->
                    val id = featureAssignments[slot]
                    id != null && configuredProviders.any { it.id == id }
                }
            }
            AiCollapsibleCard(
                title = "Feature Assignments",
                icon = Icons.Outlined.Tune,
                summary = if (customAssignedCount > 0) "$customAssignedCount custom" else "All Default",
                initiallyExpanded = false,
                modifier = Modifier.testTag("ai_provider_feature_assignments_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    AiFeatureSlot.entries.forEachIndexed { idx, slot ->
                        if (idx > 0) AiCardDivider()
                        var slotMenuExpanded by remember(slot) { mutableStateOf(false) }
                        val assignedId = featureAssignments[slot]
                        val assignedProvider = assignedId?.let { id -> configuredProviders.firstOrNull { it.id == id } }
                        val valueLabel = assignedProvider?.name
                            ?: defaultProvider?.let { "Default (${it.name})" }
                            ?: "Default"
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { slotMenuExpanded = true }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = slot.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .weight(1f)
                                        .basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Text(
                                    text = valueLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (assignedProvider != null) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Icon(
                                    imageVector = Icons.Outlined.ArrowDropDown,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = slotMenuExpanded,
                                onDismissRequest = { slotMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = defaultProvider?.let { "Default (${it.name})" } ?: "Default",
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    },
                                    trailingIcon = if (assignedProvider == null) {
                                        { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                    } else null,
                                    onClick = {
                                        slotMenuExpanded = false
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
                                        trailingIcon = if (provider.id == assignedProvider?.id) {
                                            { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                        } else null,
                                        onClick = {
                                            slotMenuExpanded = false
                                            scope.launch { prefs.setAiFeatureProvider(slot, provider.id) }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Saved Cloud / Ollama Providers
        AiSectionLabel("Saved Providers")
        AiGroupedCard(
            modifier = Modifier.testTag("ai_configured_models_card")
        ) {
            if (remoteProviders.isEmpty()) {
                Text(
                    text = "No providers",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 16.dp)
                        .testTag("ai_configured_models_empty_state")
                )
            } else {
                remoteProviders.forEachIndexed { idx, provider ->
                    if (idx > 0) AiCardDivider()
                    Column(modifier = Modifier.fillMaxWidth()) {
                        val isActiveProvider = provider.id == config.providerId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { scope.launch { prefs.selectAiProvider(provider.id) } }
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .testTag("ai_configured_model_${provider.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            AiRowIconBadge(
                                icon = Icons.Outlined.Tune,
                                highlighted = isActiveProvider
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = provider.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Text(
                                    text = buildString {
                                        append(provider.modelId.ifBlank { provider.baseUrl })
                                        val proto = provider.protocolOverride.trim().lowercase()
                                        if (proto.isNotEmpty() && proto != "auto") {
                                            append(" · ")
                                            append(proto.replaceFirstChar { it.uppercase() })
                                        }
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isActiveProvider) FontWeight.Medium else FontWeight.Normal,
                                    color = if (isActiveProvider) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                            IconButton(
                                onClick = { startEdit(provider) },
                                modifier = Modifier
                                    .size(34.dp)
                                    .testTag("ai_edit_provider_${provider.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Edit",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            IconButton(
                                onClick = { pendingDeleteProvider = provider },
                                modifier = Modifier
                                    .size(34.dp)
                                    .testTag("ai_delete_provider_${provider.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Add / Edit Provider Form (static active form matching sibling screens)
        if (showForm) {
            AiSectionLabel(if (editingProviderId != null) "Edit Provider" else "New Provider")
            AiGroupedCard(
                modifier = Modifier.testTag("ai_unified_config_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                val fetchModelsAction: () -> Unit = {
                    val cleanUrl = baseUrlInput.trim().trimEnd('/')
                    if (cleanUrl.isNotBlank() && !isFetchingModels) {
                        isFetchingModels = true
                        errorMessage = null
                        scope.launch {
                            val fetchCfg = AiConfig(
                                baseUrl = cleanUrl,
                                apiKey = apiKeyInput.trim(),
                                modelId = modelInput.trim(),
                                protocolOverride = protocolOverrideInput,
                                customHeadersJson = customHeadersInput.trim()
                            )
                            aiClient.fetchAvailableModels(fetchCfg)
                                .onSuccess { list ->
                                    availableModels = list
                                    if (modelInput.isBlank() && list.isNotEmpty()) {
                                        modelInput = list.first()
                                    }
                                    modelMenuExpanded = list.isNotEmpty()
                                }
                                .onFailure { err ->
                                    errorMessage = err.message ?: "Failed to fetch models"
                                }
                            isFetchingModels = false
                        }
                    }
                }

                    val matchedPreset = AI_PROVIDER_QUICK_PRESETS.firstOrNull { preset ->
                        baseUrlInput.trim().trimEnd('/').equals(preset.baseUrl, ignoreCase = true)
                    }
                    FileToolScrollableChoicePillRow(
                        options = AI_PROVIDER_QUICK_PRESETS,
                        selectedOption = matchedPreset,
                        labelFor = { it.label },
                        onSelect = { preset ->
                            if (nameInput.isBlank() || AI_PROVIDER_QUICK_PRESETS.any { it.label.equals(nameInput.trim(), ignoreCase = true) }) {
                                nameInput = preset.label
                            }
                            baseUrlInput = preset.baseUrl
                            protocolOverrideInput = preset.protocol
                            availableModels = emptyList()
                            capabilityReport = null
                            errorMessage = null
                        },
                        modifier = Modifier.testTag("ai_provider_quick_presets")
                    )

                    EmreTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it; errorMessage = null },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_provider_name_input")
                    )

                    EmreTextField(
                        value = baseUrlInput,
                        onValueChange = { baseUrlInput = it; errorMessage = null },
                        label = { Text("Base URL") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_base_url_input")
                    )

                    EmreTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it; errorMessage = null },
                        label = { Text("API Key") },
                        singleLine = true,
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(
                                onClick = { showApiKey = !showApiKey },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = "Toggle key visibility",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_api_key_input")
                    )

                    val filteredModels = remember(availableModels, modelInput) {
                        val q = modelInput.trim()
                        if (q.isEmpty() || availableModels.any { it.equals(q, ignoreCase = true) }) {
                            availableModels
                        } else {
                            availableModels.filter { it.contains(q, ignoreCase = true) }
                                .ifEmpty { availableModels }
                        }
                    }
                    val isModelDropdownOpen = modelMenuExpanded && !isFetchingModels && filteredModels.isNotEmpty()
                    val dropdownChevronRotation by animateFloatAsState(
                        targetValue = if (isModelDropdownOpen) 180f else 0f,
                        label = "ai_model_dropdown_chevron"
                    )

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        EmreTextField(
                            value = modelInput,
                            onValueChange = {
                                modelInput = it
                                errorMessage = null
                            },
                            label = { Text("Model") },
                            singleLine = true,
                            trailingIcon = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(end = 4.dp)
                                ) {
                                    IconButton(
                                        onClick = {
                                            keyboardController?.hide()
                                            fetchModelsAction()
                                        },
                                        enabled = !isFetchingModels && baseUrlInput.isNotBlank(),
                                        modifier = Modifier
                                            .size(36.dp)
                                            .testTag("ai_fetch_models_button")
                                    ) {
                                        if (isFetchingModels) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Outlined.Refresh,
                                                contentDescription = "Fetch models",
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            keyboardController?.hide()
                                            if (availableModels.isNotEmpty()) {
                                                modelMenuExpanded = !modelMenuExpanded
                                            } else {
                                                fetchModelsAction()
                                            }
                                        },
                                        enabled = !isFetchingModels && (availableModels.isNotEmpty() || baseUrlInput.isNotBlank()),
                                        modifier = Modifier
                                            .size(36.dp)
                                            .testTag("ai_model_dropdown_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.KeyboardArrowDown,
                                            contentDescription = if (isModelDropdownOpen) "Hide models" else "Show models",
                                            modifier = Modifier
                                                .size(20.dp)
                                                .graphicsLayer { rotationZ = dropdownChevronRotation }
                                        )
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_model_id_input")
                        )

                        AnimatedVisibility(visible = isModelDropdownOpen) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    filteredModels.forEachIndexed { idx, m ->
                                        val isCurrentModel = m.equals(modelInput.trim(), ignoreCase = true)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    modelInput = m
                                                    modelMenuExpanded = false
                                                    errorMessage = null
                                                    keyboardController?.hide()
                                                }
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = m,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (isCurrentModel) FontWeight.SemiBold else FontWeight.Normal,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            if (isCurrentModel) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Check,
                                                    contentDescription = "Selected",
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        if (idx < filteredModels.lastIndex) {
                                            HorizontalDivider(
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = "Protocol",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val protocolOptions = listOf(
                        "auto" to "Auto",
                        "openai" to "OpenAI",
                        "gemini" to "Gemini",
                        "anthropic" to "Anthropic"
                    )
                    FileToolScrollableChoicePillRow(
                        options = protocolOptions,
                        selectedOption = protocolOptions.firstOrNull { (key, _) ->
                            protocolOverrideInput.equals(key, ignoreCase = true)
                        } ?: protocolOptions.first(),
                        labelFor = { it.second },
                        onSelect = { (key, _) ->
                            protocolOverrideInput = key
                            capabilityReport = null
                        }
                    )

                    EmreTextField(
                        value = customHeadersInput,
                        onValueChange = { customHeadersInput = it; errorMessage = null },
                        label = { Text("Custom headers") },
                        placeholder = { Text("Key: value or JSON") },
                        singleLine = false,
                        minLines = 1,
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_custom_headers_input")
                    )

                    val canTest = !isTestingConnection &&
                        baseUrlInput.isNotBlank() &&
                        modelInput.isNotBlank() &&
                        (apiKeyInput.isNotBlank() || isOllamaEndpoint(baseUrlInput))

                    OutlinedButton(
                        onClick = {
                            keyboardController?.hide()
                            isTestingConnection = true
                            errorMessage = null
                            capabilityReport = null
                            scope.launch {
                                val testCfg = AiConfig(
                                    baseUrl = baseUrlInput.trim().trimEnd('/'),
                                    apiKey = apiKeyInput.trim(),
                                    modelId = modelInput.trim(),
                                    protocolOverride = protocolOverrideInput,
                                    customHeadersJson = customHeadersInput.trim()
                                )
                                aiClient.testEndpointCapabilities(testCfg)
                                    .onSuccess { report -> capabilityReport = report }
                                    .onFailure { err -> errorMessage = err.message ?: "Connection test failed" }
                                isTestingConnection = false
                            }
                        },
                        enabled = canTest,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .testTag("ai_test_connection_button")
                    ) {
                        Text(if (isTestingConnection) "Testing…" else "Test Connection")
                    }

                    capabilityReport?.let { report ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_capability_report_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Protocol: ${report.protocolLabel}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Text: ${if (report.text.supported) "OK" else "Failed"} · ${report.text.detail}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Vision: ${if (report.vision.supported) "OK" else "Failed"} · ${report.vision.detail}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    val canSave = !isSaving &&
                        nameInput.isNotBlank() &&
                        baseUrlInput.isNotBlank() &&
                        modelInput.isNotBlank() &&
                        (apiKeyInput.isNotBlank() || isOllamaEndpoint(baseUrlInput))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (remoteProviders.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { resetForm() },
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Text("Cancel")
                            }
                        }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                isSaving = true
                                errorMessage = null
                                scope.launch {
                                    try {
                                        runCatching {
                                            prefs.saveAiProviderConfig(
                                                providerId = editingProviderId ?: "__new_provider__",
                                                name = nameInput,
                                                baseUrl = baseUrlInput.trim().trimEnd('/'),
                                                apiKey = apiKeyInput.trim(),
                                                modelId = modelInput.trim(),
                                                protocolOverride = protocolOverrideInput,
                                                customHeadersJson = customHeadersInput.trim()
                                            )
                                        }.onSuccess {
                                            resetForm()
                                            statusMessage = "Saved"
                                        }.onFailure { err ->
                                            errorMessage = err.message ?: "Save failed"
                                        }
                                    } finally {
                                        isSaving = false
                                    }
                                }
                            },
                            enabled = canSave,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("ai_save_config_action_button")
                        ) {
                            Text(if (isSaving) "Saving…" else "Save")
                        }
                    }

                    errorMessage?.let { err ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.testTag("ai_connection_status_banner")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = err,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    statusMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    pendingDeleteProvider?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteProvider = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Delete ${target.name}?", fontWeight = FontWeight.SemiBold) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = target.id
                        pendingDeleteProvider = null
                        if (editingProviderId == id) resetForm()
                        scope.launch { prefs.deleteAiProvider(id) }
                    }
                ) { Text("Delete", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteProvider = null }) { Text("Cancel") }
            }
        )
    }
}

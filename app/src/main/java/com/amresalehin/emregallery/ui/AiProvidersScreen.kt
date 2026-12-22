package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.ai.EndpointCapabilityReport
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.AiProviderProfile
import com.amresalehin.emregallery.data.preferences.isOllamaEndpoint
import com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer
import kotlinx.coroutines.launch

@Composable
internal fun AiProvidersScreen(
    config: AiConfig,
    providers: List<AiProviderProfile>,
    providersLoaded: Boolean,
    prefs: PreferencesRepository,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val aiClient = CustomAiClient.shared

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
        // Default Provider Selector
        AiCollapsibleCard(
            title = "Default Provider",
            icon = Icons.Outlined.AutoAwesome,
            summary = defaultProvider?.name ?: "None",
            initiallyExpanded = true,
            contentPadding = PaddingValues(0.dp),
            verticalSpacing = 0.dp,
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
                            overflow = TextOverflow.Ellipsis
                        )
                        if (defaultProvider != null) {
                            Text(
                                text = defaultProvider.modelId,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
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
                                    overflow = TextOverflow.Ellipsis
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

        // Saved Cloud / Ollama Providers
        AiCollapsibleCard(
            title = "Saved Providers",
            icon = Icons.Outlined.Tune,
            summary = "${remoteProviders.size}",
            initiallyExpanded = true,
            contentPadding = PaddingValues(0.dp),
            verticalSpacing = 0.dp,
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
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = provider.modelId.ifBlank { provider.baseUrl },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isActiveProvider) FontWeight.Medium else FontWeight.Normal,
                                    color = if (isActiveProvider) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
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

        // Add / Edit Provider Form
        if (showForm) {
            AiCollapsibleCard(
                title = if (editingProviderId != null) "Edit Provider" else "New Provider",
                icon = if (editingProviderId != null) Icons.Outlined.Edit else Icons.Outlined.Add,
                initiallyExpanded = true,
                modifier = Modifier.testTag("ai_unified_config_card")
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it; errorMessage = null },
                        label = { Text("Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_provider_name_input")
                    )

                    OutlinedTextField(
                        value = baseUrlInput,
                        onValueChange = { baseUrlInput = it; errorMessage = null },
                        label = { Text("Base URL") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_base_url_input")
                    )

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it; errorMessage = null },
                        label = { Text("API Key") },
                        singleLine = true,
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showApiKey = !showApiKey }) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = "Toggle key visibility",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_api_key_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            OutlinedTextField(
                                value = modelInput,
                                onValueChange = { modelInput = it; errorMessage = null },
                                label = { Text("Model") },
                                singleLine = true,
                                trailingIcon = if (availableModels.isNotEmpty()) {
                                    {
                                        IconButton(
                                            onClick = { modelMenuExpanded = true },
                                            modifier = Modifier.testTag("ai_model_dropdown_button")
                                        ) {
                                            Icon(Icons.Outlined.ArrowDropDown, contentDescription = "Models")
                                        }
                                    }
                                } else null,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ai_model_id_input")
                            )
                            DropdownMenu(
                                expanded = modelMenuExpanded,
                                onDismissRequest = { modelMenuExpanded = false }
                            ) {
                                availableModels.forEach { m ->
                                    DropdownMenuItem(
                                        text = { Text(m, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        onClick = {
                                            modelInput = m
                                            modelMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val cleanUrl = baseUrlInput.trim().trimEnd('/')
                                if (cleanUrl.isBlank()) return@OutlinedButton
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
                                            if (list.isNotEmpty()) modelMenuExpanded = true
                                        }
                                        .onFailure { err ->
                                            errorMessage = err.message ?: "Failed to fetch models"
                                        }
                                    isFetchingModels = false
                                }
                            },
                            enabled = !isFetchingModels && baseUrlInput.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(54.dp)
                                .testTag("ai_fetch_models_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Fetch models",
                                modifier = Modifier.size(18.dp)
                            )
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        protocolOptions.forEach { (key, label) ->
                            val selected = protocolOverrideInput.equals(key, ignoreCase = true)
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        protocolOverrideInput = key
                                        capabilityReport = null
                                    }
                                    .testTag("ai_protocol_option_$key")
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = customHeadersInput,
                        onValueChange = { customHeadersInput = it; errorMessage = null },
                        label = { Text("Custom headers") },
                        placeholder = { Text("Key: value or JSON") },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(14.dp),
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
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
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
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.weight(1f)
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
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier
                                .weight(1f)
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

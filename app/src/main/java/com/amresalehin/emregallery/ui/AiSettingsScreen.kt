package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.ai.CapabilityCheckResult
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.ai.EndpointCapabilityReport
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.isOllamaEndpoint
import com.amresalehin.emregallery.pkm.AskEmrePromptProfile
import com.amresalehin.emregallery.pkm.KnowledgeIndexingSettings
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.pkm.WebClipperEngine
import com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.automirrored.outlined.ArrowBack

@Composable
fun AiSettingsScreen(
    onBack: () -> Unit,
    preloadedConfigFlow: kotlinx.coroutines.flow.StateFlow<AiConfig>? = null,
    preloadedProvidersFlow: kotlinx.coroutines.flow.StateFlow<List<com.amresalehin.emregallery.data.preferences.AiProviderProfile>?>? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val nameFocusRequester = remember { FocusRequester() }
    val baseUrlFocusRequester = remember { FocusRequester() }
    val apiKeyFocusRequester = remember { FocusRequester() }
    val modelFocusRequester = remember { FocusRequester() }
    val prefs = remember { PreferencesRepository.getInstance(context.applicationContext) }
    val aiClient = CustomAiClient.shared
    val initialBookmarkSettings = remember(context) { WebClipperEngine.getSettings(context) }
    val bookmarkSettings by WebClipperEngine.settingsFlow.collectAsStateWithLifecycle(
        initialValue = initialBookmarkSettings
    )
    val config by (preloadedConfigFlow ?: prefs.aiConfig).collectAsStateWithLifecycle(
        initialValue = preloadedConfigFlow?.value ?: AiConfig()
    )
    val providersState by (preloadedProvidersFlow ?: prefs.aiProviders).collectAsStateWithLifecycle(
        initialValue = preloadedProvidersFlow?.value
    )
    val providers = providersState.orEmpty()
    val providersLoaded = providersState != null
    // These fields belong to the setup/editor form, not to the active default
    // provider. A new provider must always start empty; existing values are loaded
    // only after the user explicitly chooses Edit.
    var providerNameInput by remember { mutableStateOf("") }
    var baseUrlInput by remember { mutableStateOf("") }
    var apiKeyInput by remember { mutableStateOf("") }
    var modelInput by remember { mutableStateOf("") }
    var isProviderNameFocused by remember { mutableStateOf(false) }
    var isBaseUrlFocused by remember { mutableStateOf(false) }
    var isApiKeyFocused by remember { mutableStateOf(false) }
    var isModelFocused by remember { mutableStateOf(false) }
    var availableModels by remember(config.providerId, config.baseUrl, config.apiKey) { mutableStateOf(emptyList<String>()) }
    var isFetchingModels by remember { mutableStateOf(false) }
    var isModelMenuExpanded by remember { mutableStateOf(false) }
    var modelFetchError by remember { mutableStateOf<String?>(null) }
    var promptInput by remember(config.analysisPromptTemplate) { mutableStateOf(config.analysisPromptTemplate) }
    var outputRequirementsInput by remember(config.analysisOutputRequirements) {
        mutableStateOf(config.analysisOutputRequirements)
    }
    var isSavingPrompt by remember { mutableStateOf(false) }
    var promptSaveMessage by remember { mutableStateOf<String?>(null) }
    var promptSaveError by remember { mutableStateOf<String?>(null) }

    fun savePromptSettings(
        template: String,
        requirements: String,
        successMessage: String
    ) {
        if (isSavingPrompt) return
        keyboardController?.hide()
        scope.launch {
            isSavingPrompt = true
            promptSaveMessage = null
            promptSaveError = null
            try {
                prefs.setAiAnalysisPromptTemplate(template)
                prefs.setAnalysisOutputRequirements(requirements)
                promptSaveMessage = successMessage
            } catch (error: Exception) {
                promptSaveError = error.message ?: "Could not save custom prompt"
            } finally {
                isSavingPrompt = false
            }
        }
    }
    fun formatDelaySeconds(delayMs: Long): String {
        val wholeSeconds = delayMs / 1000L
        val remainderMs = delayMs % 1000L
        if (remainderMs == 0L) return wholeSeconds.toString()
        return "$wholeSeconds.${remainderMs.toString().padStart(3, '0').trimEnd('0')}"
    }
    var requestDelayMs by remember(config.batchDelayMs) {
        mutableLongStateOf(config.batchDelayMs.coerceAtLeast(0L))
    }
    var requestDelayInput by remember(config.batchDelayMs) {
        mutableStateOf(formatDelaySeconds(config.batchDelayMs.coerceAtLeast(0L)))
    }
    val commitRequestDelayInput = {
        val seconds = requestDelayInput.toDoubleOrNull()
        if (seconds != null && seconds.isFinite() && seconds >= 0.0 &&
            seconds <= Long.MAX_VALUE.toDouble() / 1000.0
        ) {
            val savedDelay = (seconds * 1000.0).roundToLong()
            requestDelayMs = savedDelay
            requestDelayInput = formatDelaySeconds(savedDelay)
            scope.launch { prefs.setAiBatchDelayMs(savedDelay) }
        } else {
            requestDelayInput = formatDelaySeconds(requestDelayMs)
        }
    }

    var actionFeedback by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var isSavingConfig by remember { mutableStateOf(false) }
    var providerToDelete by remember { mutableStateOf<Pair<String, String>?>(null) }
    var isAddingProvider by remember { mutableStateOf(false) }
    var editingProviderId by remember { mutableStateOf<String?>(null) }

    fun resetProviderForm() {
        isAddingProvider = false
        editingProviderId = null
        providerNameInput = ""
        baseUrlInput = ""
        apiKeyInput = ""
        modelInput = ""
        availableModels = emptyList()
        isModelMenuExpanded = false
        modelFetchError = null
        actionFeedback = null
        saveError = null
    }

    DisposableEffect(Unit) {
        onDispose { resetProviderForm() }
    }

    val configuredProviders = providers.filter { it.isConfigured }
    val isCreatingProvider = shouldShowNewAiProviderForm(
        providersLoaded = providersLoaded,
        configuredProviderCount = configuredProviders.size,
        isAddingProvider = isAddingProvider,
        editingProviderId = editingProviderId
    )

    val pageBackground = MaterialTheme.colorScheme.background
    val cardBackground = MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(
        1.dp,
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )
    val editingProvider = remember(providers, editingProviderId, config.providerId, isCreatingProvider) {
        if (isCreatingProvider) {
            null
        } else {
            providers.firstOrNull { it.id == (editingProviderId ?: config.providerId) }
        }
    }
    val normalizedBaseUrlInput = baseUrlInput.trim().trimEnd('/')
    val normalizedApiKeyInput = apiKeyInput.trim()
    val normalizedModelInput = modelInput.trim()
    val normalizedProviderNameInput = providerNameInput.trim()
    val isProviderFormValid = normalizedProviderNameInput.isNotBlank() &&
        normalizedBaseUrlInput.isNotBlank() &&
        (normalizedApiKeyInput.isNotBlank() || isOllamaEndpoint(baseUrlInput)) &&
        normalizedModelInput.isNotBlank()
    val hasProviderChanges = if (editingProvider == null) {
        isProviderFormValid
    } else {
        normalizedProviderNameInput != editingProvider.name.trim() ||
            normalizedBaseUrlInput != editingProvider.baseUrl.trim().trimEnd('/') ||
            normalizedApiKeyInput != editingProvider.apiKey.trim() ||
            normalizedModelInput != editingProvider.modelId.trim()
    }
    val isProviderSavedState = (!isCreatingProvider && editingProvider != null && !hasProviderChanges) ||
        (actionFeedback == "Saved" && !hasProviderChanges)
    val saveActionLabel = when {
        isSavingConfig -> "Saving…"
        saveError != null -> "Retry save"
        isProviderSavedState -> "Saved"
        else -> "Save"
    }
    val saveButtonEnabled = isProviderFormValid && hasProviderChanges && !isSavingConfig

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.statusBarsPadding())
            Spacer(Modifier.height(56.dp))

            var isDefaultModelMenuExpanded by remember { mutableStateOf(false) }
            if (providersLoaded) {
                val defaultProvider = configuredProviders.firstOrNull { it.id == config.providerId }
                    ?: configuredProviders.firstOrNull()

                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBackground),
                    border = cardBorder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_default_model_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Default Model",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .clickable(enabled = configuredProviders.isNotEmpty()) { isDefaultModelMenuExpanded = true }
                                .testTag("ai_default_model_selector")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = defaultProvider?.let { "${it.name} · ${it.modelId}" } ?: "No model configured",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Outlined.ArrowDropDown,
                                    contentDescription = "Choose default model",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = isDefaultModelMenuExpanded,
                            onDismissRequest = { isDefaultModelMenuExpanded = false }
                        ) {
                            configuredProviders.forEach { provider ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = provider.name,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = provider.modelId,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    },
                                    trailingIcon = if (provider.id == defaultProvider?.id) {
                                        {
                                            Icon(
                                                Icons.Outlined.Check,
                                                contentDescription = "Default model",
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        isDefaultModelMenuExpanded = false
                                        if (provider.id != config.providerId) {
                                            scope.launch { prefs.selectAiProvider(provider.id) }
                                            actionFeedback = null
                                            saveError = null
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBackground),
                    border = cardBorder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_configured_models_card")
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
                            Text(
                                text = "API Models",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            IconButton(
                                onClick = {
                                    isAddingProvider = true
                                    editingProviderId = null
                                    providerNameInput = ""
                                    baseUrlInput = ""
                                    apiKeyInput = ""
                                    modelInput = ""
                                    availableModels = emptyList()
                                    modelFetchError = null
                                    actionFeedback = null
                                    saveError = null
                                },
                                modifier = Modifier.testTag("ai_add_provider_button")
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = "Add model")
                            }
                        }

                        val localVlmModels = com.amresalehin.emregallery.ocr.vlm.DeepReadModel.GENERAL_VISION_PRIORITY
                        Text(
                            text = "Local Models",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        var installedLocalVlmIds by remember {
                            mutableStateOf<Set<String>>(
                                localVlmModels
                                    .filter { com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager.isModelInstalled(context, it) }
                                    .mapTo(HashSet()) { it.id }
                            )
                        }
                        var downloadingLocalVlmId by remember { mutableStateOf<String?>(null) }
                        var localVlmDownloadProgress by remember { mutableFloatStateOf(0f) }
                        var localVlmDownloadJob by remember { mutableStateOf<Job?>(null) }
                        var localVlmError by remember { mutableStateOf<Pair<String, String>?>(null) }

                        fun startLocalVlmDownload(targetModel: com.amresalehin.emregallery.ocr.vlm.DeepReadModel) {
                            if (downloadingLocalVlmId != null) return
                            downloadingLocalVlmId = targetModel.id
                            localVlmDownloadProgress = 0f
                            localVlmError = null
                            localVlmDownloadJob = scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager.downloadModel(
                                            context = context,
                                            model = targetModel
                                        ) { downloaded, total, _ ->
                                            if (total > 0L) {
                                                localVlmDownloadProgress = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                            }
                                        }
                                    }
                                    prefs.selectAiProvider(
                                        com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.providerIdForModel(targetModel)
                                    )
                                    installedLocalVlmIds = installedLocalVlmIds + targetModel.id
                                    downloadingLocalVlmId = null
                                    localVlmDownloadProgress = 1f
                                    localVlmDownloadJob = null
                                } catch (_: CancellationException) {
                                    downloadingLocalVlmId = null
                                    localVlmDownloadProgress = 0f
                                    localVlmDownloadJob = null
                                } catch (err: Exception) {
                                    downloadingLocalVlmId = null
                                    localVlmDownloadJob = null
                                    localVlmError = targetModel.id to (err.localizedMessage ?: err.message ?: "Download failed")
                                }
                            }
                        }

                        fun deleteLocalVlm(targetModel: com.amresalehin.emregallery.ocr.vlm.DeepReadModel) {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager.deleteModel(context, targetModel)
                                }
                                installedLocalVlmIds = installedLocalVlmIds - targetModel.id
                                localVlmError = null
                                val targetProviderId = com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.providerIdForModel(targetModel)
                                if (config.providerId == targetProviderId) {
                                    val nextProvider = configuredProviders.firstOrNull {
                                        it.id != config.providerId
                                    }
                                    if (nextProvider != null) {
                                        runCatching { prefs.selectAiProvider(nextProvider.id) }
                                    }
                                }
                            }
                        }

                        localVlmModels.forEach { localVlmModel ->
                            val isInstalled = localVlmModel.id in installedLocalVlmIds
                            val isDownloadingThis = downloadingLocalVlmId == localVlmModel.id
                            val downloadPercent = (localVlmDownloadProgress * 100f).roundToInt()
                            val rowError = localVlmError?.takeIf { it.first == localVlmModel.id }?.second
                            val modelProviderId = com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.providerIdForModel(localVlmModel)
                            val isActiveProvider = config.providerId == modelProviderId
                            var showModelActionMenu by remember(localVlmModel.id) { mutableStateOf(false) }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ai_ondevice_${localVlmModel.id}_row")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = localVlmModel.shortName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!isInstalled && !isDownloadingThis) {
                                            Text(
                                                text = localVlmModel.approxSizeLabel,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        rowError?.let { err ->
                                            Text(
                                                text = err,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.error,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    if (isDownloadingThis) {
                                        IconButton(
                                            onClick = {
                                                localVlmDownloadJob?.cancel()
                                                localVlmDownloadJob = null
                                                downloadingLocalVlmId = null
                                                localVlmDownloadProgress = 0f
                                            },
                                            modifier = Modifier
                                                .size(34.dp)
                                                .testTag("ai_stop_download_${localVlmModel.id}_button")
                                        ) {
                                            Icon(
                                                Icons.Default.Stop,
                                                contentDescription = "Cancel ${localVlmModel.shortName} download",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }

                                    // Dynamic Corner Box Status Indicator Pill (matches Indexing Status screen cards)
                                    Box {
                                        Surface(
                                            onClick = {
                                                when {
                                                    isDownloadingThis -> Unit
                                                    isInstalled -> showModelActionMenu = true
                                                    else -> startLocalVlmDownload(localVlmModel)
                                                }
                                            },
                                            enabled = isDownloadingThis || isInstalled || downloadingLocalVlmId == null,
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (isDownloadingThis) {
                                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerHigh
                                            },
                                            border = BorderStroke(
                                                1.dp,
                                                if (isDownloadingThis) {
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                                } else {
                                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                                }
                                            ),
                                            modifier = Modifier
                                                .height(40.dp)
                                                .defaultMinSize(minWidth = 92.dp)
                                                .testTag(
                                                    when {
                                                        isDownloadingThis -> "ai_download_progress_${localVlmModel.id}_pill"
                                                        isInstalled -> "ai_installed_${localVlmModel.id}_pill"
                                                        else -> "ai_download_${localVlmModel.id}_button"
                                                    }
                                                )
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center
                                            ) {
                                                when {
                                                    isDownloadingThis -> {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(13.dp),
                                                            strokeWidth = 2.dp,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                        Spacer(Modifier.width(6.dp))
                                                        Text(
                                                            text = "$downloadPercent% · Saving",
                                                            style = MaterialTheme.typography.labelMedium.copy(
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.primary
                                                            )
                                                        )
                                                    }
                                                    isInstalled -> {
                                                        Icon(
                                                            Icons.Outlined.Check,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(15.dp)
                                                        )
                                                        Spacer(Modifier.width(5.dp))
                                                        Text(
                                                            text = "100% · Done",
                                                            style = MaterialTheme.typography.labelMedium.copy(
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.onSurface
                                                            )
                                                        )
                                                    }
                                                    else -> {
                                                        Icon(
                                                            Icons.Default.Download,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.onSurface,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                        Spacer(Modifier.width(5.dp))
                                                        Text(
                                                            text = "Download",
                                                            style = MaterialTheme.typography.labelMedium.copy(
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.onSurface
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        DropdownMenu(
                                            expanded = showModelActionMenu,
                                            onDismissRequest = { showModelActionMenu = false }
                                        ) {
                                            if (!isActiveProvider) {
                                                DropdownMenuItem(
                                                    text = { Text("Use as Active Model") },
                                                    onClick = {
                                                        showModelActionMenu = false
                                                        scope.launch {
                                                            runCatching { prefs.selectAiProvider(modelProviderId) }
                                                        }
                                                    }
                                                )
                                            }
                                            DropdownMenuItem(
                                                text = { Text("Re-download Model") },
                                                enabled = downloadingLocalVlmId == null,
                                                onClick = {
                                                    showModelActionMenu = false
                                                    startLocalVlmDownload(localVlmModel)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete Model") },
                                                onClick = {
                                                    showModelActionMenu = false
                                                    deleteLocalVlm(localVlmModel)
                                                },
                                                modifier = Modifier.testTag("ai_delete_${localVlmModel.id}_button")
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        val cloudProviders = configuredProviders.filterNot {
                            com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl)
                        }
                        if (cloudProviders.isEmpty() && installedLocalVlmIds.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(88.dp)
                                    .testTag("ai_configured_models_empty_state")
                            ) {}
                        } else {
                            cloudProviders.forEach { provider ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ai_configured_model_${provider.id}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = provider.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${provider.modelId} · ${provider.baseUrl}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                isAddingProvider = false
                                                editingProviderId = provider.id
                                                providerNameInput = provider.name
                                                baseUrlInput = provider.baseUrl
                                                apiKeyInput = provider.apiKey
                                                modelInput = provider.modelId
                                                availableModels = emptyList()
                                                modelFetchError = null
                                                actionFeedback = null
                                                saveError = null
                                            },
                                            modifier = Modifier.testTag("ai_edit_provider_${provider.id}")
                                        ) {
                                            Icon(Icons.Outlined.Edit, contentDescription = "Edit ${provider.name}")
                                        }
                                        IconButton(
                                            onClick = { providerToDelete = provider.id to provider.name },
                                            modifier = Modifier.testTag("ai_delete_provider_${provider.id}")
                                        ) {
                                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete ${provider.name}")
                                        }
                                    }
                                }

                                if (editingProviderId == provider.id) {
                                    Card(
                                        shape = RoundedCornerShape(18.dp),
                                        colors = CardDefaults.cardColors(containerColor = cardBackground),
                                        border = cardBorder,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 8.dp)
                                            .testTag("ai_inline_model_editor_${provider.id}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Text(
                                                text = "Edit model",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            OutlinedTextField(
                                                value = providerNameInput,
                                                onValueChange = { providerNameInput = it; actionFeedback = null; saveError = null },
                                                label = { Text("Name") },
                                                singleLine = true,
                                                trailingIcon = {
                                                    if (providerNameInput.isNotEmpty() && isProviderNameFocused) IconButton(onClick = {
                                            providerNameInput = ""; actionFeedback = null; saveError = null
                                            nameFocusRequester.requestFocus()
                                            keyboardController?.show()
                                        }) {
                                                        Icon(Icons.Outlined.Close, contentDescription = "Clear name")
                                                    }
                                                },
                                                shape = RoundedCornerShape(14.dp),
                                                modifier = Modifier.fillMaxWidth().focusRequester(nameFocusRequester)
                                                .onFocusChanged { isProviderNameFocused = it.isFocused }
                                                .testTag("ai_inline_provider_name_input")
                                            )
                                            OutlinedTextField(
                                                value = baseUrlInput,
                                                onValueChange = {
                                                    baseUrlInput = it
                                                    actionFeedback = null
                                                    saveError = null
                                                },
                                                label = { Text("Base URL") },
                                                singleLine = true,
                                                trailingIcon = {
                                                    if (baseUrlInput.isNotEmpty() && isBaseUrlFocused) IconButton(onClick = {
                                                        baseUrlInput = ""
                                                        actionFeedback = null; saveError = null
                                                        baseUrlFocusRequester.requestFocus(); keyboardController?.show()
                                                    }) { Icon(Icons.Outlined.Close, contentDescription = "Clear base URL") }
                                                },
                                                shape = RoundedCornerShape(14.dp),
                                                modifier = Modifier.fillMaxWidth().focusRequester(baseUrlFocusRequester)
                                                .onFocusChanged { isBaseUrlFocused = it.isFocused }
                                                .testTag("ai_inline_base_url_input")
                                            )
                                            OutlinedTextField(
                                                value = apiKeyInput,
                                                onValueChange = {
                                                    apiKeyInput = it
                                                    actionFeedback = null
                                                    saveError = null
                                                },
                                                label = { Text("API Key") },
                                                singleLine = true,
                                                trailingIcon = {
                                                    if (apiKeyInput.isNotEmpty() && isApiKeyFocused) IconButton(onClick = {
                                                        apiKeyInput = ""
                                                        actionFeedback = null; saveError = null
                                                        apiKeyFocusRequester.requestFocus(); keyboardController?.show()
                                                    }) { Icon(Icons.Outlined.Close, contentDescription = "Clear API key") }
                                                },
                                                shape = RoundedCornerShape(14.dp),
                                                modifier = Modifier.fillMaxWidth().focusRequester(apiKeyFocusRequester)
                                                .onFocusChanged { isApiKeyFocused = it.isFocused }
                                                .testTag("ai_inline_api_key_input")
                                            )
                                            OutlinedTextField(
                                                value = modelInput,
                                                onValueChange = {
                                                    modelInput = it
                                                    actionFeedback = null
                                                    saveError = null
                                                },
                                                label = { Text("Model") },
                                                singleLine = true,
                                                trailingIcon = {
                                                    if (modelInput.isNotEmpty() && isModelFocused) IconButton(onClick = {
                                                        modelInput = ""
                                                        actionFeedback = null; saveError = null
                                                        modelFocusRequester.requestFocus(); keyboardController?.show()
                                                    }) { Icon(Icons.Outlined.Close, contentDescription = "Clear model") }
                                                },
                                                shape = RoundedCornerShape(14.dp),
                                                modifier = Modifier.fillMaxWidth().focusRequester(modelFocusRequester)
                                                .onFocusChanged { isModelFocused = it.isFocused }
                                                .testTag("ai_inline_model_id_input")
                                            )
                                            saveError?.let { message ->
                                                Text(
                                                    text = message,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.error
                                                )
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedButton(
                                                    onClick = { resetProviderForm() },
                                                    modifier = Modifier.weight(1f).height(48.dp)
                                                ) { Text("Cancel") }
                                                Button(
                                                    onClick = {
                                                        isSavingConfig = true
                                                        saveError = null
                                                        scope.launch {
                                                            try {
                                                                prefs.saveAiProviderConfig(
                                                                    providerId = provider.id,
                                                                    name = providerNameInput,
                                                                    baseUrl = baseUrlInput.trim().trimEnd('/'),
                                                                    apiKey = apiKeyInput.trim(),
                                                                    modelId = modelInput.trim()
                                                                )
                                                                resetProviderForm()
                                                                actionFeedback = "Saved"
                                                            } catch (error: Exception) {
                                                                saveError = error.message ?: "Could not save model"
                                                            } finally {
                                                                isSavingConfig = false
                                                            }
                                                        }
                                                    },
                                                    enabled = saveButtonEnabled,
                                                    modifier = Modifier.weight(1f).height(48.dp)
                                                ) {
                                                    Text(saveActionLabel)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }


            if (isCreatingProvider) {
            Card(
                shape = RoundedCornerShape(26.dp),
                colors = CardDefaults.cardColors(containerColor = cardBackground),
                border = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_unified_config_card")
            ) {


                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 16.dp)
                        ) {
                        Text(
                            text = "Add Model",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)
                        )
                        // Provider name is a normal editable field, matching the endpoint fields.
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedTextField(
                                value = providerNameInput,
                                onValueChange = {
                                    providerNameInput = it
                                    actionFeedback = null
                                    saveError = null
                                },
                                label = { Text("Name") },
                                singleLine = true,
                                trailingIcon = {
                                    if (providerNameInput.isNotEmpty() && isProviderNameFocused) {
                                        IconButton(onClick = {
                                                            providerNameInput = ""; actionFeedback = null; saveError = null
                                                            nameFocusRequester.requestFocus()
                                                            keyboardController?.show()
                                                        }) {
                                            Icon(Icons.Outlined.Close, contentDescription = "Clear name")
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(nameFocusRequester)
                                                .onFocusChanged { isProviderNameFocused = it.isFocused }
                                                .testTag("ai_provider_name_input")
                            )
    
                            OutlinedTextField(
                                value = baseUrlInput,
                                onValueChange = {
                                    baseUrlInput = it
                                    availableModels = emptyList()
                                    isModelMenuExpanded = false
                                    modelFetchError = null
                                    actionFeedback = null
                                    saveError = null
                                },
                                label = { Text("Base URL") },
                                singleLine = true,
                                trailingIcon = {
                                    if (baseUrlInput.isNotEmpty() && isBaseUrlFocused) {
                                        IconButton(onClick = {
                                            baseUrlInput = ""
                                            baseUrlFocusRequester.requestFocus()
                                            keyboardController?.show()
                                            availableModels = emptyList()
                                            isModelMenuExpanded = false
                                            modelFetchError = null
                                            actionFeedback = null
                                            saveError = null
                                        }) { Icon(Icons.Outlined.Close, contentDescription = "Clear base URL") }
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(baseUrlFocusRequester)
                                                .onFocusChanged { isBaseUrlFocused = it.isFocused }
                                                .testTag("ai_base_url_input")
                            )
    
                            OutlinedTextField(
                                value = apiKeyInput,
                                onValueChange = {
                                    apiKeyInput = it
                                    availableModels = emptyList()
                                    isModelMenuExpanded = false
                                    modelFetchError = null
                                    actionFeedback = null
                                    saveError = null
                                },
                                label = { Text("API Key") },
                                singleLine = true,
                                trailingIcon = {
                                    if (apiKeyInput.isNotEmpty() && isApiKeyFocused) {
                                        IconButton(onClick = {
                                            apiKeyInput = ""
                                            apiKeyFocusRequester.requestFocus()
                                            keyboardController?.show()
                                            availableModels = emptyList()
                                            isModelMenuExpanded = false
                                            modelFetchError = null
                                            actionFeedback = null
                                            saveError = null
                                        }) { Icon(Icons.Outlined.Close, contentDescription = "Clear API key") }
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(apiKeyFocusRequester)
                                                .onFocusChanged { isApiKeyFocused = it.isFocused }
                                                .testTag("ai_api_key_input")
                            )
    
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = modelInput,
                                    onValueChange = { value ->
                                        modelInput = value
                                        actionFeedback = null
                                        saveError = null
                                    },
                                    singleLine = true,
                                    label = { Text("Model") },
                                    placeholder = { Text("Enter or select model") },
                                    trailingIcon = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (modelInput.isNotEmpty() && isModelFocused) {
                                                IconButton(onClick = {
                                                    modelInput = ""
                                                    modelFocusRequester.requestFocus()
                                                    keyboardController?.show()
                                                    actionFeedback = null
                                                    saveError = null
                                                }) {
                                                    Icon(Icons.Outlined.Close, contentDescription = "Clear model")
                                                }
                                            }
                                            IconButton(
                                                onClick = {
                                                    isFetchingModels = true
                                                    isModelMenuExpanded = false
                                                    availableModels = emptyList()
                                                    modelFetchError = null
                                                    scope.launch {
                                                        val fetchConfig = config.copy(
                                                            baseUrl = baseUrlInput.trim().trimEnd('/'),
                                                            apiKey = apiKeyInput.trim()
                                                        )
                                                        try {
                                                            aiClient.fetchAvailableModels(fetchConfig)
                                                                .onSuccess { models ->
                                                                    availableModels = models
                                                                    modelFetchError = null
                                                                    isModelMenuExpanded = false
                                                                }
                                                                .onFailure { error ->
                                                                    modelFetchError = error.message ?: "Could not fetch models"
                                                                    isModelMenuExpanded = false
                                                                }
                                                        } finally {
                                                            isFetchingModels = false
                                                        }
                                                    }
                                                },
                                                enabled = !isFetchingModels &&
                                                    baseUrlInput.isNotBlank() &&
                                                    (apiKeyInput.isNotBlank() || isOllamaEndpoint(baseUrlInput)),
                                                modifier = Modifier.testTag("ai_fetch_models_button")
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
                                                onClick = { isModelMenuExpanded = !isModelMenuExpanded },
                                                enabled = !isFetchingModels && availableModels.isNotEmpty(),
                                                modifier = Modifier.testTag("ai_model_dropdown_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.ArrowDropDown,
                                                    contentDescription = "Show available models"
                                                )
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(56.dp)
                                        .focusRequester(modelFocusRequester)
                                                .onFocusChanged { isModelFocused = it.isFocused }
                                                .testTag("ai_model_id_input")
                                )
                                DropdownMenu(
                                    expanded = isModelMenuExpanded && !isFetchingModels && availableModels.isNotEmpty(),
                                    onDismissRequest = { isModelMenuExpanded = false },
                                    modifier = Modifier
                                        .width(maxWidth)
                                        .heightIn(max = 320.dp)
                                ) {
                                    availableModels.forEach { model ->
                                        DropdownMenuItem(
                                            text = { Text(model, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            onClick = {
                                                modelInput = model
                                                isModelMenuExpanded = false
                                                actionFeedback = null
                                                saveError = null
                                            }
                                        )
                                    }
                                }
                            }
                                modelFetchError?.let { message ->
                                    Text(
                                        text = message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }

                        Spacer(Modifier.height(12.dp))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (configuredProviders.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = { resetProviderForm() },
                                        enabled = !isSavingConfig,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(56.dp)
                                    ) {
                                        Text(
                                            text = "Cancel",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                }

                                Button(
                                    onClick = {
                                        isSavingConfig = true
                                        saveError = null
                                        scope.launch {
                                            try {
                                                runCatching {
                                                    prefs.saveAiProviderConfig(
                                                        providerId = if (isCreatingProvider) "__new_provider__" else editingProviderId ?: config.providerId,
                                                        name = providerNameInput,
                                                        baseUrl = baseUrlInput.trim().trimEnd('/'),
                                                        apiKey = apiKeyInput.trim(),
                                                        modelId = modelInput.trim()
                                                    )
                                                }.onSuccess {
                                                    resetProviderForm()
                                                    actionFeedback = "Saved"
                                                }.onFailure { error ->
                                                    actionFeedback = null
                                                    saveError = error.message ?: "Could not save AI provider"
                                                }
                                            } finally {
                                                isSavingConfig = false
                                            }
                                        }
                                    },
                                    enabled = saveButtonEnabled,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(56.dp)
                                        .testTag("ai_save_config_action_button")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        if (isProviderSavedState) {
                                            Icon(
                                                imageVector = Icons.Outlined.CheckCircle,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        } else if (saveError != null) {
                                            Icon(
                                                imageVector = Icons.Default.ErrorOutline,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(
                                            text = saveActionLabel,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }

                            saveError?.let { errMsg ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 18.dp, vertical = 10.dp)
                                        .testTag("ai_connection_status_banner")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = errMsg,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
    
                    
                }

            }

            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = cardBackground),
                border = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_request_delay_card")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Request delay",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Slider(
                            value = requestDelayMs.coerceIn(0L, 5000L).toFloat(),
                            onValueChange = {
                                requestDelayMs = it.roundToLong()
                                requestDelayInput = formatDelaySeconds(requestDelayMs)
                            },
                            valueRange = 0f..5000f,
                            steps = 19,
                            onValueChangeFinished = {
                                scope.launch { prefs.setAiBatchDelayMs(requestDelayMs) }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_request_delay_slider")
                        )
                        OutlinedTextField(
                            value = requestDelayInput,
                            onValueChange = { value ->
                                if (value.matches(Regex("\\d*(\\.\\d{0,3})?"))) {
                                    requestDelayInput = value
                                }
                            },
                            label = { Text("Seconds") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { commitRequestDelayInput() }
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .width(112.dp)
                                .onFocusChanged { focusState ->
                                    if (!focusState.isFocused &&
                                        requestDelayInput != formatDelaySeconds(requestDelayMs)
                                    ) {
                                        commitRequestDelayInput()
                                    }
                                }
                                .testTag("ai_request_delay_input")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("No delay", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("5 s max", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = cardBackground),
                border = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_custom_prompt_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Custom prompt",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = promptInput,
                        onValueChange = {
                            promptInput = it
                            promptSaveMessage = null
                            promptSaveError = null
                        },
                        label = { Text("Editable prompt") },
                        minLines = 12,
                        maxLines = 20,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_custom_prompt_input")
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_prompt_output_requirements_editor"),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Output requirements",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedTextField(
                            value = outputRequirementsInput,
                            onValueChange = {
                                outputRequirementsInput = it
                                promptSaveMessage = null
                                promptSaveError = null
                            },
                            label = { Text("Output requirements sent to API") },
                            minLines = 8,
                            maxLines = 18,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_prompt_mandatory_output_requirements_input")
                        )
                    }
                    val hasPromptChanges = promptInput != config.analysisPromptTemplate ||
                        outputRequirementsInput != config.analysisOutputRequirements
                    val isDefaultPrompt = promptInput == AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE &&
                        outputRequirementsInput == AiConfig.MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                promptInput = AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE
                                outputRequirementsInput = AiConfig.MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS
                                savePromptSettings(
                                    template = AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE,
                                    requirements = AiConfig.MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS,
                                    successMessage = "Default prompt restored"
                                )
                            },
                            enabled = !isSavingPrompt && !isDefaultPrompt,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_custom_prompt_reset_button")
                        ) {
                            Text("Reset to Default")
                        }
                        Button(
                            onClick = {
                                savePromptSettings(
                                    template = promptInput,
                                    requirements = outputRequirementsInput,
                                    successMessage = "Custom prompt saved"
                                )
                            },
                            enabled = !isSavingPrompt && hasPromptChanges,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_custom_prompt_save_button")
                        ) {
                            if (isSavingPrompt) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(8.dp))
                            } else if (!hasPromptChanges) {
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                when {
                                    isSavingPrompt -> "Saving…"
                                    hasPromptChanges -> "Save"
                                    else -> "Saved"
                                }
                            )
                        }
                    }
                    (promptSaveError ?: promptSaveMessage)?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (promptSaveError != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.testTag("ai_custom_prompt_save_feedback")
                        )
                    }

                }
            }

            var ocrPromptInput by remember {
                mutableStateOf(
                    com.amresalehin.emregallery.ocr.vlm.AiOcrEnricher.resolveEnrichmentInstructions(context)
                )
            }
            var ocrPromptSaveMessage by remember { mutableStateOf<String?>(null) }

            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = cardBackground),
                border = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_ocr_prompt_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "AI OCR prompt",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = ocrPromptInput,
                        onValueChange = {
                            ocrPromptInput = it
                            ocrPromptSaveMessage = null
                        },
                        label = { Text("Editable AI OCR prompt") },
                        minLines = 4,
                        maxLines = 10,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_ocr_prompt_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                keyboardController?.hide()
                                com.amresalehin.emregallery.ocr.vlm.AiOcrEnricher.setCustomEnrichmentPrompt(context, "")
                                ocrPromptInput = com.amresalehin.emregallery.ocr.vlm.AiOcrEnricher.DEFAULT_ENRICHMENT_INSTRUCTIONS
                                ocrPromptSaveMessage = "Default AI OCR prompt restored"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_ocr_prompt_reset_button")
                        ) {
                            Text("Reset to Default")
                        }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                com.amresalehin.emregallery.ocr.vlm.AiOcrEnricher.setCustomEnrichmentPrompt(context, ocrPromptInput)
                                ocrPromptSaveMessage = if (ocrPromptInput.isBlank()) {
                                    "Using default AI OCR prompt"
                                } else {
                                    "AI OCR prompt saved"
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_ocr_prompt_save_button")
                        ) {
                            Text("Save")
                        }
                    }
                    ocrPromptSaveMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("ai_ocr_prompt_save_feedback")
                        )
                    }
                }
            }

            val initialKnowledgeConfig = remember { KnowledgeIndexingSettings.load(context) }
            var kbMaxFileSizeMb by remember { mutableIntStateOf(initialKnowledgeConfig.maxFileSizeMb) }
            var kbMaxChunksPerFile by remember { mutableIntStateOf(initialKnowledgeConfig.maxChunksPerFile) }
            var kbMaxFilesPerPass by remember { mutableIntStateOf(initialKnowledgeConfig.maxFilesPerPass) }
            var kbExcludedFoldersInput by remember {
                mutableStateOf(KnowledgeIndexingSettings.formatExcludedFolders(initialKnowledgeConfig.extraExcludedFolders))
            }
            var kbExtensionsInput by remember {
                mutableStateOf(KnowledgeIndexingSettings.formatExtensions(initialKnowledgeConfig.effectiveExtensions))
            }
            var kbIndexingSaveMessage by remember { mutableStateOf<String?>(null) }

            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = cardBackground),
                border = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_knowledge_indexing_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Knowledge indexing",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Max file size",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "$kbMaxFileSizeMb MB",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Slider(
                            value = kbMaxFileSizeMb.toFloat(),
                            onValueChange = {
                                kbMaxFileSizeMb = it.roundToInt().coerceIn(
                                    KnowledgeIndexingSettings.MIN_FILE_SIZE_MB,
                                    KnowledgeIndexingSettings.MAX_FILE_SIZE_MB
                                )
                                kbIndexingSaveMessage = null
                            },
                            valueRange = KnowledgeIndexingSettings.MIN_FILE_SIZE_MB.toFloat()..KnowledgeIndexingSettings.MAX_FILE_SIZE_MB.toFloat(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${KnowledgeIndexingSettings.MIN_FILE_SIZE_MB} MB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${KnowledgeIndexingSettings.MAX_FILE_SIZE_MB} MB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Max chunks per file",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "$kbMaxChunksPerFile chunks",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Slider(
                            value = kbMaxChunksPerFile.toFloat(),
                            onValueChange = {
                                kbMaxChunksPerFile = ((it / 4f).roundToInt() * 4).coerceIn(
                                    KnowledgeIndexingSettings.MIN_CHUNKS_PER_FILE,
                                    KnowledgeIndexingSettings.MAX_CHUNKS_PER_FILE
                                )
                                kbIndexingSaveMessage = null
                            },
                            valueRange = KnowledgeIndexingSettings.MIN_CHUNKS_PER_FILE.toFloat()..KnowledgeIndexingSettings.MAX_CHUNKS_PER_FILE.toFloat(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${KnowledgeIndexingSettings.MIN_CHUNKS_PER_FILE}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${KnowledgeIndexingSettings.MAX_CHUNKS_PER_FILE}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Files per pass",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "$kbMaxFilesPerPass files",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Slider(
                            value = kbMaxFilesPerPass.toFloat(),
                            onValueChange = {
                                kbMaxFilesPerPass = ((it / 50f).roundToInt() * 50).coerceIn(
                                    KnowledgeIndexingSettings.MIN_FILES_PER_PASS,
                                    KnowledgeIndexingSettings.MAX_FILES_PER_PASS
                                )
                                kbIndexingSaveMessage = null
                            },
                            valueRange = KnowledgeIndexingSettings.MIN_FILES_PER_PASS.toFloat()..KnowledgeIndexingSettings.MAX_FILES_PER_PASS.toFloat(),
                            steps = 18,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${KnowledgeIndexingSettings.MIN_FILES_PER_PASS}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${KnowledgeIndexingSettings.MAX_FILES_PER_PASS}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    OutlinedTextField(
                        value = kbExcludedFoldersInput,
                        onValueChange = {
                            kbExcludedFoldersInput = it
                            kbIndexingSaveMessage = null
                        },
                        label = { Text("Extra excluded folders") },
                        placeholder = { Text("archive, temp, drafts") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_knowledge_excluded_folders_input")
                    )

                    OutlinedTextField(
                        value = kbExtensionsInput,
                        onValueChange = {
                            kbExtensionsInput = it
                            kbIndexingSaveMessage = null
                        },
                        label = { Text("Indexed file extensions") },
                        placeholder = { Text("md, txt, pdf, docx, csv") },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_knowledge_extensions_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                keyboardController?.hide()
                                KnowledgeIndexingSettings.resetIndexingTuning(context)
                                kbMaxFileSizeMb = KnowledgeIndexingSettings.DEFAULT_MAX_FILE_SIZE_MB
                                kbMaxChunksPerFile = KnowledgeIndexingSettings.DEFAULT_MAX_CHUNKS_PER_FILE
                                kbMaxFilesPerPass = KnowledgeIndexingSettings.DEFAULT_MAX_FILES_PER_PASS
                                kbExcludedFoldersInput = ""
                                kbExtensionsInput = KnowledgeIndexingSettings.formatExtensions(
                                    UnifiedKnowledgeIndexer.INDEXABLE_EXTENSIONS
                                )
                                kbIndexingSaveMessage = "Default knowledge indexing settings restored"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_knowledge_indexing_reset_button")
                        ) {
                            Text("Reset to Default")
                        }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                KnowledgeIndexingSettings.saveIndexingTuning(
                                    context = context,
                                    maxFileSizeMb = kbMaxFileSizeMb,
                                    maxChunksPerFile = kbMaxChunksPerFile,
                                    maxFilesPerPass = kbMaxFilesPerPass,
                                    extraExcludedFoldersRaw = kbExcludedFoldersInput,
                                    extensionsRaw = kbExtensionsInput
                                )
                                val reloaded = KnowledgeIndexingSettings.load(context)
                                kbExcludedFoldersInput = KnowledgeIndexingSettings.formatExcludedFolders(reloaded.extraExcludedFolders)
                                kbExtensionsInput = KnowledgeIndexingSettings.formatExtensions(reloaded.effectiveExtensions)
                                kbIndexingSaveMessage = "Knowledge indexing settings saved"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_knowledge_indexing_save_button")
                        ) {
                            Text("Save")
                        }
                    }

                    kbIndexingSaveMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("ai_knowledge_indexing_save_feedback")
                        )
                    }
                }
            }

            var bookmarkEnhancementPromptInput by remember(bookmarkSettings.aiEnrichmentPrompt) {
                mutableStateOf(bookmarkSettings.aiEnrichmentPrompt)
            }
            var bookmarkEnhancementPromptSaveMessage by remember { mutableStateOf<String?>(null) }
            var qaContextWindow by remember { mutableIntStateOf(initialKnowledgeConfig.qaContextWindowTokens) }
            var qaMaxSources by remember { mutableIntStateOf(initialKnowledgeConfig.qaMaxSourceChunks) }
            var qaMaxTokens by remember { mutableIntStateOf(initialKnowledgeConfig.qaMaxResponseTokens) }
            var qaSaveMessage by remember { mutableStateOf<String?>(null) }
            var selectedPromptProfileKey by remember {
                mutableStateOf(AskEmrePromptProfile.GLOBAL_INSTRUCTIONS.storageKey)
            }
            val selectedPromptProfile = AskEmrePromptProfile.entries.firstOrNull {
                it.storageKey == selectedPromptProfileKey
            } ?: AskEmrePromptProfile.GLOBAL_INSTRUCTIONS
            var promptProfileInput by remember(selectedPromptProfile) {
                mutableStateOf(initialKnowledgeConfig.promptFor(selectedPromptProfile))
            }
            var promptProfileSavedValue by remember(selectedPromptProfile) {
                mutableStateOf(initialKnowledgeConfig.promptFor(selectedPromptProfile))
            }
            var promptProfileSaveMessage by remember(selectedPromptProfile) {
                mutableStateOf<String?>(null)
            }

            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = cardBackground),
                border = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_vault_qa_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Prompt Management",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("ai_prompt_profile_selector"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AskEmrePromptProfile.entries.forEach { profile ->
                            val selected = profile == selectedPromptProfile
                            Surface(
                                onClick = {
                                    selectedPromptProfileKey = profile.storageKey
                                    keyboardController?.hide()
                                },
                                shape = CircleShape,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.inverseSurface
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = if (selected) {
                                    null
                                } else {
                                    BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    )
                                },
                                modifier = Modifier.testTag("ai_prompt_profile_${profile.storageKey}")
                            ) {
                                Text(
                                    text = profile.title,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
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

                    OutlinedTextField(
                        value = promptProfileInput,
                        onValueChange = {
                            promptProfileInput = it
                            promptProfileSaveMessage = null
                        },
                        label = { Text(selectedPromptProfile.title) },
                        minLines = 4,
                        maxLines = 9,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_prompt_profile_editor")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                keyboardController?.hide()
                                KnowledgeIndexingSettings.resetPromptProfile(context, selectedPromptProfile)
                                val defaultPrompt = KnowledgeIndexingSettings.defaultPromptFor(selectedPromptProfile)
                                promptProfileInput = defaultPrompt
                                promptProfileSavedValue = defaultPrompt
                                promptProfileSaveMessage = "Default restored"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_prompt_profile_reset")
                        ) {
                            Text("Reset")
                        }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                val savedPrompt = promptProfileInput.trim().ifBlank {
                                    KnowledgeIndexingSettings.defaultPromptFor(selectedPromptProfile)
                                }
                                KnowledgeIndexingSettings.savePromptProfile(
                                    context = context,
                                    profile = selectedPromptProfile,
                                    prompt = savedPrompt
                                )
                                promptProfileInput = savedPrompt
                                promptProfileSavedValue = savedPrompt
                                promptProfileSaveMessage = "Saved"
                            },
                            enabled = promptProfileInput.trim() != promptProfileSavedValue.trim(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_prompt_profile_save")
                        ) {
                            Text("Save")
                        }
                    }

                    promptProfileSaveMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("ai_prompt_profile_feedback")
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                    Text(
                        text = "Bookmark Enhancement",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Used by the Bookmarks background enrichment task. This prompt is separate from Ask Emre chat profiles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = bookmarkEnhancementPromptInput,
                        onValueChange = {
                            bookmarkEnhancementPromptInput = it
                            bookmarkEnhancementPromptSaveMessage = null
                        },
                        label = { Text("Bookmark enhancement prompt") },
                        supportingText = {
                            Text("Placeholders: {{title}}, {{content}}, {{categories}}")
                        },
                        minLines = 5,
                        maxLines = 12,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_bookmark_enrichment_prompt_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                keyboardController?.hide()
                                WebClipperEngine.updateSettings(context) {
                                    it.copy(aiEnrichmentPrompt = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT)
                                }
                                bookmarkEnhancementPromptInput = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                                bookmarkEnhancementPromptSaveMessage = "Default restored"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_bookmark_enrichment_prompt_reset")
                        ) {
                            Text("Reset")
                        }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                val savedPrompt = bookmarkEnhancementPromptInput.trim().ifBlank {
                                    DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                                }
                                WebClipperEngine.updateSettings(context) {
                                    it.copy(aiEnrichmentPrompt = savedPrompt)
                                }
                                bookmarkEnhancementPromptInput = savedPrompt
                                bookmarkEnhancementPromptSaveMessage = "Saved"
                            },
                            enabled = bookmarkEnhancementPromptInput.trim() != bookmarkSettings.aiEnrichmentPrompt.trim(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_bookmark_enrichment_prompt_save")
                        ) {
                            Text("Save")
                        }
                    }
                    bookmarkEnhancementPromptSaveMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("ai_bookmark_enrichment_prompt_feedback")
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                    Text(
                        text = "Vault Context",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Context window",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            KnowledgeIndexingSettings.QA_CONTEXT_WINDOW_PRESETS.forEach { preset ->
                                val selected = qaContextWindow == preset
                                val label = if (preset == 0) "Auto" else preset.toString()
                                Surface(
                                    onClick = {
                                        qaContextWindow = preset
                                        qaSaveMessage = null
                                    },
                                    shape = CircleShape,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.inverseSurface
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    border = if (selected) {
                                        null
                                    } else {
                                        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.inverseOnSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Sources per answer",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "$qaMaxSources notes",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Slider(
                            value = qaMaxSources.toFloat(),
                            onValueChange = {
                                qaMaxSources = it.roundToInt().coerceIn(
                                    KnowledgeIndexingSettings.MIN_QA_SOURCE_CHUNKS,
                                    KnowledgeIndexingSettings.MAX_QA_SOURCE_CHUNKS
                                )
                                qaSaveMessage = null
                            },
                            valueRange = KnowledgeIndexingSettings.MIN_QA_SOURCE_CHUNKS.toFloat()..KnowledgeIndexingSettings.MAX_QA_SOURCE_CHUNKS.toFloat(),
                            steps = KnowledgeIndexingSettings.MAX_QA_SOURCE_CHUNKS - KnowledgeIndexingSettings.MIN_QA_SOURCE_CHUNKS - 1,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${KnowledgeIndexingSettings.MIN_QA_SOURCE_CHUNKS}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${KnowledgeIndexingSettings.MAX_QA_SOURCE_CHUNKS}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Max response length",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "$qaMaxTokens tokens",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Slider(
                            value = qaMaxTokens.toFloat(),
                            onValueChange = {
                                qaMaxTokens = ((it / 64f).roundToInt() * 64).coerceIn(
                                    KnowledgeIndexingSettings.MIN_QA_RESPONSE_TOKENS,
                                    KnowledgeIndexingSettings.MAX_QA_RESPONSE_TOKENS
                                )
                                qaSaveMessage = null
                            },
                            valueRange = KnowledgeIndexingSettings.MIN_QA_RESPONSE_TOKENS.toFloat()..KnowledgeIndexingSettings.MAX_QA_RESPONSE_TOKENS.toFloat(),
                            steps = 13,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${KnowledgeIndexingSettings.MIN_QA_RESPONSE_TOKENS}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${KnowledgeIndexingSettings.MAX_QA_RESPONSE_TOKENS}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                keyboardController?.hide()
                                KnowledgeIndexingSettings.resetQaParameters(context)
                                qaContextWindow = KnowledgeIndexingSettings.DEFAULT_QA_CONTEXT_WINDOW_AUTO
                                qaMaxSources = KnowledgeIndexingSettings.DEFAULT_QA_MAX_SOURCE_CHUNKS
                                qaMaxTokens = KnowledgeIndexingSettings.DEFAULT_QA_MAX_RESPONSE_TOKENS
                                qaSaveMessage = "Default Vault settings restored"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_vault_qa_reset_button")
                        ) {
                            Text("Reset to Default")
                        }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                KnowledgeIndexingSettings.saveQaTuning(
                                    context = context,
                                    contextWindowTokens = qaContextWindow,
                                    maxSourceChunks = qaMaxSources,
                                    maxResponseTokens = qaMaxTokens,
                                    systemPrompt = KnowledgeIndexingSettings.load(context).qaSystemPrompt
                                )
                                qaSaveMessage = "Vault settings saved"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_vault_qa_save_button")
                        ) {
                            Text("Save")
                        }
                    }

                    qaSaveMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("ai_vault_qa_save_feedback")
                        )
                    }
                }
            }

            Spacer(Modifier.navigationBarsPadding())
            Spacer(Modifier.height(16.dp))
        }

        // Back navigation only; the page title/header is intentionally removed.
        Surface(
            onClick = {
                resetProviderForm()
                onBack()
            },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 16.dp, top = 8.dp)
                .size(48.dp)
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
    }

    providerToDelete?.let { (providerId, providerName) ->
        AlertDialog(
            onDismissRequest = { providerToDelete = null },
            title = { Text("Delete model?") },
            text = { Text("Delete $providerName and its saved API key? This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        providerToDelete = null
                        if (editingProviderId == providerId) editingProviderId = null
                        if (configuredProviders.size <= 1) {
                            isAddingProvider = false
                            providerNameInput = ""
                            baseUrlInput = ""
                            apiKeyInput = ""
                            modelInput = ""
                        }
                        scope.launch {
                            prefs.deleteAiProvider(providerId)
                            actionFeedback = null
                            saveError = null
                        }
                    }
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { providerToDelete = null }) { Text("Cancel") }
            }
        )
    }

}
@Composable
private fun CapabilityResultRow(
    label: String,
    result: CapabilityCheckResult,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (result.supported) Icons.Outlined.CheckCircle else Icons.Default.Cancel,
            contentDescription = if (result.supported) "$label supported" else "$label failed",
            tint = if (result.supported) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.widthIn(min = 48.dp)
        )
        Text(
            text = result.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

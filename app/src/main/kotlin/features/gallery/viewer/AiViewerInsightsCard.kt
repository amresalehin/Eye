package com.amresalehin.emre.gallery.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.ai.settings.AiMediaAnalysis
import com.amresalehin.emre.ai.settings.AiMetadataStore
import com.amresalehin.emre.ai.settings.AiStoreEvents
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal data class ViewerAiAnalysisTaskState(
    val isAnalyzing: Boolean = false,
    val error: String? = null,
    val completedAnalysis: AiMediaAnalysis? = null
)

/**
 * Process-scoped coordinator for single-photo AI analysis from the Viewer details sheet.
 * Closing or dismissing the details sheet never cancels an in-flight AI analysis.
 */
internal object ViewerAiAnalysisManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val _states = MutableStateFlow<Map<String, ViewerAiAnalysisTaskState>>(emptyMap())
    val states: StateFlow<Map<String, ViewerAiAnalysisTaskState>> = _states.asStateFlow()

    fun startAnalysis(
        context: Context,
        mediaUri: String,
        aiConfig: AiConfig,
        onAddTags: (Collection<String>) -> Unit,
        onAddToNamedAlbum: (Collection<String>) -> Unit
    ) {
        if (_states.value[mediaUri]?.isAnalyzing == true) return
        val appCtx = context.applicationContext
        activeJobs.remove(mediaUri)?.cancel()
        _states.update { map ->
            map + (mediaUri to ViewerAiAnalysisTaskState(isAnalyzing = true, error = null))
        }
        val job = scope.launch {
            try {
                val result = AiClient.shared.analyzeImage(
                    context = appCtx,
                    mediaUri = mediaUri,
                    config = aiConfig
                )
                result.onSuccess { parsed ->
                    AiMetadataStore.getInstance(appCtx).saveAnalysis(parsed)
                    if (aiConfig.autoApplyTags && parsed.tags.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            runCatching { onAddTags(parsed.tags) }
                        }
                    }
                    if (aiConfig.autoOrganizeCollections && parsed.suggestedCollections.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            runCatching { onAddToNamedAlbum(parsed.suggestedCollections) }
                        }
                    }
                    _states.update { map ->
                        map + (mediaUri to ViewerAiAnalysisTaskState(isAnalyzing = false, error = null, completedAnalysis = parsed))
                    }
                }.onFailure { err ->
                    _states.update { map ->
                        map + (mediaUri to ViewerAiAnalysisTaskState(isAnalyzing = false, error = err.message ?: "Analysis failed"))
                    }
                }
            } catch (cancelled: CancellationException) {
                _states.update { map ->
                    val prev = map[mediaUri]
                    map + (mediaUri to ViewerAiAnalysisTaskState(isAnalyzing = false, completedAnalysis = prev?.completedAnalysis))
                }
                throw cancelled
            } catch (err: Exception) {
                _states.update { map ->
                    map + (mediaUri to ViewerAiAnalysisTaskState(isAnalyzing = false, error = err.message ?: "Analysis failed"))
                }
            } finally {
                activeJobs.remove(mediaUri)
            }
        }
        activeJobs[mediaUri] = job
    }
}

@Composable
fun AiViewerInsightsCard(
    item: MediaItem,
    onAddTags: (Collection<String>) -> Unit,
    onAddToNamedAlbum: (Collection<String>) -> Unit,
    onOpenAiSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { PreferencesRepository.getInstance(context.applicationContext) }
    val restoreVersion by com.amresalehin.emre.backup.BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    val aiStore = remember(context, restoreVersion) { AiMetadataStore.getInstance(context.applicationContext) }
    val aiClient = AiClient.shared
    val aiConfig by prefs.aiConfigFor(AiFeatureSlot.MEDIA_ANALYSIS).collectAsStateWithLifecycle(initialValue = AiConfig())
    val aiProviders by prefs.aiProviders.collectAsStateWithLifecycle(initialValue = emptyList())
    val configuredProviders = aiProviders.filter { it.isConfigured }

    var analysis by remember(item.uri) { mutableStateOf<AiMediaAnalysis?>(null) }
    val allTaskStates by ViewerAiAnalysisManager.states.collectAsStateWithLifecycle()
    val taskState = allTaskStates[item.uri]
    val isAnalyzing = taskState?.isAnalyzing == true
    var localConfigError by remember(item.uri) { mutableStateOf<String?>(null) }
    val analysisError = localConfigError ?: taskState?.error
    var providerMenuExpanded by remember { mutableStateOf(false) }
    val loadGeneration = remember(item.uri, restoreVersion) { AtomicInteger(0) }

    LaunchedEffect(item.uri, restoreVersion) {
        suspend fun loadCached() {
            val request = loadGeneration.incrementAndGet()
            val loaded = withContext(Dispatchers.IO) { aiStore.getAnalysis(item.uri) }
            if (loadGeneration.get() == request) {
                analysis = loaded
            }
        }
        loadCached()
        AiStoreEvents.updates.collect { updatedUri ->
            if (updatedUri.isBlank() || updatedUri == item.uri) {
                loadCached()
            }
        }
    }

    fun triggerAnalysis() {
        if (item.isVideo || isAnalyzing) return
        if (!aiConfig.hasCredentials) {
            onOpenAiSettings?.invoke()
            return
        }
        if (!aiConfig.enabled) {
            localConfigError = "AI features are currently paused in AI Settings."
            return
        }
        localConfigError = null
        ViewerAiAnalysisManager.startAnalysis(
            context = context.applicationContext,
            mediaUri = item.uri,
            aiConfig = aiConfig,
            onAddTags = onAddTags,
            onAddToNamedAlbum = onAddToNamedAlbum
        )
    }


    if (item.isVideo) return

    val currentAnalysis = (taskState?.completedAnalysis ?: analysis)?.takeIf { it.isCompleted }
    var descriptionExpanded by remember(item.uri, currentAnalysis?.description) {
        mutableStateOf(false)
    }
    var descriptionOverflows by remember(item.uri, currentAnalysis?.description) {
        mutableStateOf(false)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("viewer_ai_insights_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Keep the existing provider and settings actions, without an AI Insights heading.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Description",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (aiConfig.hasCredentials && currentAnalysis != null) {
                    IconButton(
                        onClick = ::triggerAnalysis,
                        enabled = !isAnalyzing,
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("viewer_ai_reanalyze_button")
                    ) {
                        if (isAnalyzing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Re-analyze photo",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                if (configuredProviders.isNotEmpty()) {
                    Box {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .clickable(enabled = !isAnalyzing) { providerMenuExpanded = true }
                                .testTag("viewer_ai_provider_selector")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = aiConfig.providerName,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.widthIn(max = 132.dp).basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Icon(
                                    imageVector = Icons.Outlined.ArrowDropDown,
                                    contentDescription = "Switch AI provider",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = providerMenuExpanded,
                            onDismissRequest = { providerMenuExpanded = false }
                        ) {
                            configuredProviders.forEach { provider ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = provider.name,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            Text(
                                                text = provider.modelId,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                        }
                                    },
                                    trailingIcon = if (provider.id == aiConfig.providerId) {
                                        {
                                            Icon(
                                                Icons.Outlined.Check,
                                                contentDescription = "Active provider",
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else null,
                                    enabled = !isAnalyzing,
                                    onClick = {
                                        providerMenuExpanded = false
                                        if (provider.id != aiConfig.providerId) {
                                            scope.launch {
                                                prefs.setAiFeatureProvider(AiFeatureSlot.MEDIA_ANALYSIS, provider.id)
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                if (onOpenAiSettings != null) {
                    IconButton(
                        onClick = onOpenAiSettings,
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("viewer_ai_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = "AI Settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }


        if (aiConfig.hasCredentials && currentAnalysis == null) {
            DetailCard {
                Button(
                    onClick = ::triggerAnalysis,
                    enabled = !isAnalyzing,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("viewer_ai_analyze_button")
                ) {
                    if (isAnalyzing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.5.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(if (isAnalyzing) "Analyzing..." else "Analyze This Photo")
                }
            }
        }

        if (!aiConfig.hasCredentials) {
            DetailCard {
                // Empty-state pill identical to "Add to album" / "Add tag" / "Add location"
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                    modifier = Modifier
                        .clickable(enabled = onOpenAiSettings != null) { onOpenAiSettings?.invoke() }
                        .testTag("viewer_ai_setup_key_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Key,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Configure AI",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        } else {
            if (currentAnalysis != null) {
                val displayDescription = currentAnalysis.description.ifBlank {
                    currentAnalysis.title.takeIf { it.isNotBlank() && it != "Analyzed Image" }
                        ?: "Analyzed (no description returned)"
                }
                if (displayDescription.isNotBlank()) {
                    DetailCard {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = displayDescription,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (descriptionExpanded) Int.MAX_VALUE else 5,
                                overflow = TextOverflow.Ellipsis,
                                onTextLayout = { layoutResult ->
                                    val hasOverflow = layoutResult.hasVisualOverflow
                                    if (descriptionOverflows != hasOverflow) {
                                        descriptionOverflows = hasOverflow
                                    }
                                }
                            )

                            if (descriptionOverflows || descriptionExpanded) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { descriptionExpanded = !descriptionExpanded }
                                        .padding(vertical = 4.dp, horizontal = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = if (descriptionExpanded) "Show less" else "Show more",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Icon(
                                        imageVector = if (descriptionExpanded) {
                                            Icons.Outlined.KeyboardArrowUp
                                        } else {
                                            Icons.Outlined.KeyboardArrowDown
                                        },
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            analysisError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

    }
}

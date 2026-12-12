package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Tune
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
import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.ai.AiStoreEvents
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.knowledge.FactOverride
import com.amresalehin.emregallery.knowledge.FactOverrideAction
import com.amresalehin.emregallery.knowledge.KnowledgeGraphEvents
import com.amresalehin.emregallery.knowledge.KnowledgeGraphStore
import com.amresalehin.emregallery.knowledge.KnowledgeMemoryDynamics
import com.amresalehin.emregallery.knowledge.KnowledgeNodeType
import com.amresalehin.emregallery.knowledge.KnowledgeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val restoreVersion by com.amresalehin.emregallery.backup.BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    val aiStore = remember(context, restoreVersion) { AiMetadataStore.getInstance(context.applicationContext) }
    val kgStore = remember(context, restoreVersion) { KnowledgeGraphStore.getInstance(context.applicationContext) }
    val aiClient = CustomAiClient.shared
    val aiConfig by prefs.aiConfig.collectAsStateWithLifecycle(initialValue = AiConfig())
    val aiProviders by prefs.aiProviders.collectAsStateWithLifecycle(initialValue = emptyList())
    val configuredProviders = aiProviders.filter { it.isConfigured }

    var analysis by remember(item.uri) { mutableStateOf<AiMediaAnalysis?>(null) }
    var isAnalyzing by remember(item.uri) { mutableStateOf(false) }
    var analysisError by remember(item.uri) { mutableStateOf<String?>(null) }
    var analysisJob by remember(item.uri) { mutableStateOf<Job?>(null) }
    DisposableEffect(item.uri) {
        onDispose {
            analysisJob?.cancel()
            analysisJob = null
        }
    }
    var providerMenuExpanded by remember { mutableStateOf(false) }
    var userVerifiedNote by remember(item.uri) { mutableStateOf<String?>(null) }
    var isMediaMutedInKg by remember(item.uri) { mutableStateOf(false) }
    var isMediaPinnedInKg by remember(item.uri) { mutableStateOf(false) }
    var showCorrectionDialog by remember(item.uri) { mutableStateOf(false) }


    LaunchedEffect(item.uri, restoreVersion) {
        suspend fun loadCached() {
            analysis = withContext(Dispatchers.IO) { aiStore.getAnalysis(item.uri) }
        }
        loadCached()
        AiStoreEvents.updates.collect { updatedUri ->
            if (updatedUri.isBlank() || updatedUri == item.uri) {
                loadCached()
            }
        }
    }

    LaunchedEffect(item.uri, restoreVersion) {
        suspend fun loadUserOverrides() {
            val snapshot = withContext(Dispatchers.IO) {
                val muted = kgStore.isMediaMuted(item.uri)
                val nodeId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, item.uri)
                val node = kgStore.getNode(nodeId)
                val verifiedClaim = kgStore.getGroundedClaimsForMedia(item.uri, limit = 8)
                    .firstOrNull { it.claim.source == KnowledgeSource.USER_VERIFIED }
                val note = verifiedClaim?.claim?.claimText
                    ?: node?.takeIf { it.source == KnowledgeSource.USER_VERIFIED }?.summary?.takeIf { it.isNotBlank() }
                Triple(muted, node?.isPinned == true, note)
            }
            isMediaMutedInKg = snapshot.first
            isMediaPinnedInKg = snapshot.second
            userVerifiedNote = snapshot.third
        }
        loadUserOverrides()
        KnowledgeGraphEvents.updates.collect { updated ->
            if (updated.isBlank() || updated == item.uri) {
                loadUserOverrides()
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
            analysisError = "AI features are currently paused in AI Settings."
            return
        }
        val targetUri = item.uri
        isAnalyzing = true
        analysisError = null
        analysisJob?.cancel()
        analysisJob = scope.launch {
            try {
                val result = aiClient.analyzeImage(
                    context = context,
                    mediaUri = targetUri,
                    config = aiConfig
                )
                result.onSuccess { parsed ->
                    withContext(Dispatchers.IO) { aiStore.saveAnalysis(parsed) }
                    if (aiConfig.autoApplyTags && parsed.tags.isNotEmpty()) {
                        if (item.uri == targetUri) {
                            onAddTags(parsed.tags)
                        } else {
                            withContext(Dispatchers.IO) { prefs.addTagsForMedia(targetUri, parsed.tags) }
                        }
                    }
                    if (aiConfig.autoOrganizeCollections && parsed.suggestedCollections.isNotEmpty()) {
                        if (item.uri == targetUri) {
                            onAddToNamedAlbum(parsed.suggestedCollections)
                        } else {
                            withContext(Dispatchers.IO) { prefs.ensureAlbumsAndAddMedia(parsed.suggestedCollections, targetUri) }
                        }
                    }
                    if (item.uri == targetUri) {
                        analysis = parsed
                    }
                }.onFailure { err ->
                    if (item.uri == targetUri) {
                        analysisError = err.message ?: "Analysis failed"
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                if (item.uri == targetUri) {
                    analysisError = err.message ?: "Analysis failed"
                }
            } finally {
                if (item.uri == targetUri) {
                    isAnalyzing = false
                }
            }
        }
    }


    if (item.isVideo) return

    val currentAnalysis = analysis?.takeIf { it.isCompleted }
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
                IconButton(
                    onClick = { showCorrectionDialog = true },
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("viewer_ai_correct_pin_button")
                ) {
                    Icon(
                        imageVector = if (isMediaPinnedInKg) Icons.Default.PushPin else Icons.Default.Edit,
                        contentDescription = "Correct or Pin",
                        tint = if (isMediaPinnedInKg) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            if (isMediaMutedInKg) {
                                kgStore.unmuteMedia(item.uri)
                            } else {
                                kgStore.applyFactOverride(
                                    FactOverride(
                                        id = "ov_mute_media_${KnowledgeMemoryDynamics.sha256Hex(item.uri).take(12)}",
                                        targetKind = "media",
                                        targetId = item.uri,
                                        action = FactOverrideAction.MUTE,
                                        reason = "Ignored from knowledge graph"
                                    )
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("viewer_ai_mute_button")
                ) {
                    Icon(
                        imageVector = if (isMediaMutedInKg) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                        contentDescription = if (isMediaMutedInKg) "Unmute" else "Mute",
                        tint = if (isMediaMutedInKg) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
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
                                imageVector = Icons.Default.Refresh,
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
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 132.dp)
                                )
                                Icon(
                                    imageVector = Icons.Default.ArrowDropDown,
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
                                    trailingIcon = if (provider.id == aiConfig.providerId) {
                                        {
                                            Icon(
                                                Icons.Default.Check,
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
                                                prefs.selectAiProvider(provider.id)
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                } else if (onOpenAiSettings != null) {
                    IconButton(
                        onClick = onOpenAiSettings,
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("viewer_ai_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = "AI Setup",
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showCorrectionDialog = true },
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (isMediaMutedInKg) {
                                Text(
                                    text = "Muted from knowledge graph",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.error
                                )
                            } else if (!userVerifiedNote.isNullOrBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "User verified",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = userVerifiedNote.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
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
                                            Icons.Default.KeyboardArrowUp
                                        } else {
                                            Icons.Default.KeyboardArrowDown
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

        // Always expose human-in-the-loop fact verification, pinning, and mute/unmute controls
        // even before AI Vision has run on this photo.
        if (currentAnalysis == null && (isMediaMutedInKg || !userVerifiedNote.isNullOrBlank())) {
            DetailCard {
                if (isMediaMutedInKg) {
                    Text(
                        text = "Muted from knowledge graph",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "User verified",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = userVerifiedNote.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

    }

    if (showCorrectionDialog) {
        var factText by remember(item.uri, userVerifiedNote) {
            mutableStateOf(userVerifiedNote ?: currentAnalysis?.description.orEmpty())
        }
        var topicLabel by remember(item.uri) { mutableStateOf("") }
        var pinFact by remember(item.uri, isMediaPinnedInKg) { mutableStateOf(isMediaPinnedInKg) }
        AlertDialog(
            onDismissRequest = { showCorrectionDialog = false },
            title = { Text("Verify or Correct Fact") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = factText,
                        onValueChange = { factText = it },
                        label = { Text("Verified context (e.g. Neurology ward whiteboard)") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = topicLabel,
                        onValueChange = { topicLabel = it },
                        label = { Text("Optional topic / entity tag") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(checked = pinFact, onCheckedChange = { pinFact = it })
                        Text("Pin memory (protect from decay)", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = factText.trim()
                        if (cleaned.isNotEmpty()) {
                            scope.launch(Dispatchers.IO) {
                                kgStore.upsertUserVerifiedFactForMedia(
                                    mediaUri = item.uri,
                                    factText = cleaned,
                                    conceptLabel = topicLabel.trim().takeIf { it.isNotBlank() },
                                    pin = pinFact
                                )
                            }
                        }
                        showCorrectionDialog = false
                    }
                ) {
                    Text("Save Verified")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                kgStore.applyFactOverride(
                                    FactOverride(
                                        id = "ov_mute_media_${KnowledgeMemoryDynamics.sha256Hex(item.uri).take(12)}",
                                        targetKind = "media",
                                        targetId = item.uri,
                                        action = FactOverrideAction.MUTE,
                                        reason = "Ignore from knowledge graph"
                                    )
                                )
                            }
                            showCorrectionDialog = false
                        }
                    ) {
                        Text("Mute Photo", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { showCorrectionDialog = false }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }
}

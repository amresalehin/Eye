package com.amresalehin.emregallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.AiProviderProfile
import com.amresalehin.emregallery.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun AiLocalModelsScreen(
    config: AiConfig,
    configuredProviders: List<AiProviderProfile>,
    prefs: PreferencesRepository,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    onNavigateDestination: ((AiSettingsDestination) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val models = DeepReadModel.GENERAL_VISION_PRIORITY

    var installedIds by remember {
        mutableStateOf(
            models.filter { DeepReadModelManager.isModelInstalled(context, it) }.map { it.id }.toSet()
        )
    }
    var downloadingId by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var errorPair by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun startDownload(model: DeepReadModel) {
        if (downloadingId != null) return
        downloadingId = model.id
        downloadProgress = 0f
        errorPair = null
        downloadJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    DeepReadModelManager.downloadModel(context = context, model = model) { downloaded, total, _ ->
                        if (total > 0L) {
                            downloadProgress = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        }
                    }
                }
                installedIds = installedIds + model.id
                downloadingId = null
                downloadProgress = 1f
                downloadJob = null
            } catch (_: CancellationException) {
                downloadingId = null
                downloadProgress = 0f
                downloadJob = null
            } catch (err: Exception) {
                downloadingId = null
                downloadJob = null
                errorPair = model.id to (err.localizedMessage ?: err.message ?: "Download failed")
            }
        }
    }

    fun deleteModel(model: DeepReadModel) {
        scope.launch {
            withContext(Dispatchers.IO) {
                DeepReadModelManager.deleteModel(context, model)
            }
            installedIds = installedIds - model.id
            errorPair = null
            val targetProviderId = LocalVlmVisionAnalyzer.providerIdForModel(model)
            if (config.providerId == targetProviderId) {
                configuredProviders.firstOrNull { it.id != targetProviderId }?.let { next ->
                    runCatching { prefs.selectAiProvider(next.id) }
                }
            }
        }
    }

    AiScreenScaffold(
        title = "Local Models",
        onBack = onBack,
        bottomBar = bottomBar
    ) {
        models.forEach { model ->
            AiGroupedCard {
                val isInstalled = model.id in installedIds
                val isDownloading = downloadingId == model.id
                val modelProviderId = LocalVlmVisionAnalyzer.providerIdForModel(model)
                val isActiveDefault = config.providerId == modelProviderId
                val percent = (downloadProgress * 100f).roundToInt()

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("ai_ondevice_${model.id}_row"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        AiRowIconBadge(
                            icon = Icons.Filled.Storage,
                            highlighted = isActiveDefault || isInstalled
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = model.shortName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    isDownloading -> "Downloading · $percent%"
                                    isActiveDefault -> "Default · ${model.approxSizeLabel}"
                                    isInstalled -> "Installed · ${model.approxSizeLabel}"
                                    else -> model.approxSizeLabel
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isActiveDefault || isInstalled || isDownloading) FontWeight.Medium else FontWeight.Normal,
                                color = if (isActiveDefault || isInstalled || isDownloading) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }

                        if (isDownloading) {
                            IconButton(
                                onClick = { downloadJob?.cancel() },
                                modifier = Modifier
                                    .size(34.dp)
                                    .testTag("ai_stop_download_${model.id}_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Stop",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else if (isInstalled) {
                            if (!isActiveDefault) {
                                IconButton(
                                    onClick = { scope.launch { runCatching { prefs.selectAiProvider(modelProviderId) } } },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "Use as default",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = { deleteModel(model) },
                                modifier = Modifier
                                    .size(34.dp)
                                    .testTag("ai_delete_${model.id}_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else {
                            IconButton(
                                onClick = { startDownload(model) },
                                enabled = downloadingId == null,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Download,
                                    contentDescription = "Download",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    if (isDownloading) {
                        LinearProgressIndicator(
                            progress = { downloadProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                    }

                    errorPair?.takeIf { it.first == model.id }?.let { (_, msg) ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        val qaTuning = remember(context) {
            com.amresalehin.emregallery.pkm.KnowledgeIndexingSettings.load(context)
        }
        AiSectionLabel("Active Local Inference Controls")
        AiGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("ai_local_models_inference_summary"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Local VLMs follow your Media Analysis and Ask Emre prompt, token, temperature, and image-size settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Media Analysis: max ${config.analysisMaxTokens} tokens · temp ${String.format(java.util.Locale.US, "%.2f", config.analysisTemperature)} · ${config.analysisImageMaxDimension}px · ${if (config.includeMetadataContext) "metadata on" else "photo only"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Ask Emre: max ${qaTuning.qaMaxResponseTokens} tokens · context ${if (qaTuning.qaContextWindowTokens <= 0) "Auto" else qaTuning.qaContextWindowTokens} · temp ${String.format(java.util.Locale.US, "%.2f", qaTuning.qaTemperature)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (onNavigateDestination != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onNavigateDestination(AiSettingsDestination.MEDIA_ANALYSIS) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_local_open_media_controls")
                        ) {
                            Text("Media Controls")
                        }
                        OutlinedButton(
                            onClick = { onNavigateDestination(AiSettingsDestination.ASK_EMRE) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_local_open_ask_controls")
                        ) {
                            Text("Ask Emre")
                        }
                    }
                }
            }
        }
    }
}

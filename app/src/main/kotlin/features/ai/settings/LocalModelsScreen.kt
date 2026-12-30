package com.amresalehin.emre.ai.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.core.preferences.AiProviderProfile
import com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel
import com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
import com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.amresalehin.emre.ai.client.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private data class LocalModelsDownloadState(
    val downloadingId: String? = null,
    val downloadProgress: Float = 0f,
    val downloadJob: Job? = null,
    val errorPair: Pair<String, String>? = null,
    val refreshNonce: Long = 0L
)

private object LocalModelsDownloadSession {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(LocalModelsDownloadState())
    val state: StateFlow<LocalModelsDownloadState> = _state.asStateFlow()
    val current: LocalModelsDownloadState get() = _state.value
    fun update(transform: (LocalModelsDownloadState) -> LocalModelsDownloadState) = _state.update(transform)
}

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
    val appCtx = context.applicationContext
    val models = VlmOcrModel.GENERAL_VISION_PRIORITY
    val downloadState by LocalModelsDownloadSession.state.collectAsState()

    var installedIds by remember {
        mutableStateOf(
            models.filter { VlmModelManager.isModelInstalled(appCtx, it) }.map { it.id }.toSet()
        )
    }
    LaunchedEffect(downloadState.refreshNonce) {
        installedIds = withContext(Dispatchers.IO) {
            models.filter { VlmModelManager.isModelInstalled(appCtx, it) }.map { it.id }.toSet()
        }
    }
    val downloadingId = downloadState.downloadingId
    val downloadProgress = downloadState.downloadProgress
    val downloadJob = downloadState.downloadJob
    val errorPair = downloadState.errorPair

    fun startDownload(model: VlmOcrModel) {
        if (LocalModelsDownloadSession.current.downloadingId != null) return
        val job = LocalModelsDownloadSession.scope.launch(start = CoroutineStart.LAZY) {
            try {
                withContext(Dispatchers.IO) {
                    VlmModelManager.downloadModel(context = appCtx, model = model) { downloaded, total, _ ->
                        if (total > 0L) {
                            val pct = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            LocalModelsDownloadSession.update { it.copy(downloadProgress = pct) }
                        }
                    }
                }
                LocalModelsDownloadSession.update {
                    it.copy(
                        downloadingId = null,
                        downloadProgress = 1f,
                        downloadJob = null,
                        refreshNonce = it.refreshNonce + 1L
                    )
                }
            } catch (_: CancellationException) {
                LocalModelsDownloadSession.update {
                    it.copy(downloadingId = null, downloadProgress = 0f, downloadJob = null)
                }
            } catch (err: Exception) {
                LocalModelsDownloadSession.update {
                    it.copy(
                        downloadingId = null,
                        downloadJob = null,
                        errorPair = model.id to (err.localizedMessage ?: err.message ?: "Download failed")
                    )
                }
            }
        }
        LocalModelsDownloadSession.update {
            it.copy(downloadingId = model.id, downloadProgress = 0f, errorPair = null, downloadJob = job)
        }
        job.start()
    }

    fun deleteModel(model: VlmOcrModel) {
        LocalModelsDownloadSession.scope.launch {
            withContext(Dispatchers.IO) {
                VlmModelManager.deleteModel(appCtx, model)
            }
            val targetProviderId = LocalVlmVisionAnalyzer.providerIdForModel(model)
            if (config.providerId == targetProviderId) {
                configuredProviders.firstOrNull { it.id != targetProviderId }?.let { next ->
                    runCatching { prefs.selectAiProvider(next.id) }
                }
            }
            LocalModelsDownloadSession.update {
                it.copy(errorPair = null, refreshNonce = it.refreshNonce + 1L)
            }
        }
    }

    AiScreenScaffold(
        title = "Local Models",
        onBack = onBack,
        bottomBar = bottomBar
    ) {
        AiSectionLabel("On-Device Models")
        AiGroupedCard {
            models.forEachIndexed { idx, model ->
                if (idx > 0) AiCardDivider()
                Column(modifier = Modifier.fillMaxWidth()) {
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
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                                    onClick = {
                                        LocalModelsDownloadSession.scope.launch {
                                            runCatching { prefs.selectAiProvider(modelProviderId) }
                                        }
                                    },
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
        }

        if (onNavigateDestination != null) {
            AiSectionLabel("Parameters")
            AiGroupedCard(
                modifier = Modifier.testTag("ai_local_models_inference_summary")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onNavigateDestination(AiSettingsDestination.MEDIA_ANALYSIS) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_local_open_media_controls")
                    ) {
                        Text("Media Analysis")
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

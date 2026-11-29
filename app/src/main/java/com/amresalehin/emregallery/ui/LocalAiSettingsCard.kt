package com.amresalehin.emregallery.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.ai.EndpointCapabilityReport
import com.amresalehin.emregallery.ai.LocalAiModelManager
import com.amresalehin.emregallery.ai.LocalModelDownloadState
import com.amresalehin.emregallery.ai.LocalModelInstallStatus
import com.amresalehin.emregallery.ai.LocalVlmRegistry
import com.amresalehin.emregallery.ai.LocalVlmSpec
import com.amresalehin.emregallery.data.preferences.AiConfig
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Minimalist multi-model On-Device AI card matching AiSettingsScreen's 22dp card
 * and 14dp row styling, supporting SmolVLM 500M, Qwen 3.5 2B, Qwen2.5-VL 3B,
 * and custom GGUF + mmproj imports.
 */
@Composable
internal fun LocalAiModelsCard(
    activeProviderId: String,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onSelectLocalModel: (LocalVlmSpec) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloadStates by LocalAiModelManager.states.collectAsStateWithLifecycle()

    var models by remember { mutableStateOf(LocalVlmRegistry.allModels(context)) }
    var modelToDelete by remember { mutableStateOf<LocalVlmSpec?>(null) }
    var pendingImportModelUri by remember { mutableStateOf<Uri?>(null) }
    var pendingImportName by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    var isImporting by remember { mutableStateOf(false) }
    val aiClient = remember { CustomAiClient() }
    var testingModelId by remember { mutableStateOf<String?>(null) }
    var testReports by remember { mutableStateOf<Map<String, EndpointCapabilityReport>>(emptyMap()) }
    var testErrors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    LaunchedEffect(Unit) {
        LocalAiModelManager.refreshStates(context)
        models = LocalVlmRegistry.allModels(context)
    }

    val mmprojPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { mmprojUri ->
        val modelUri = pendingImportModelUri
        pendingImportModelUri = null
        if (modelUri != null && mmprojUri != null) {
            isImporting = true
            importError = null
            scope.launch {
                val res = LocalAiModelManager.importCustomModel(
                    context = context,
                    displayName = pendingImportName.ifBlank { "Custom GGUF" },
                    modelUri = modelUri,
                    mmprojUri = mmprojUri
                )
                res.onSuccess {
                    models = LocalVlmRegistry.allModels(context)
                }.onFailure { err ->
                    importError = err.message ?: "Could not import GGUF model"
                }
                isImporting = false
            }
        }
    }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { modelUri ->
        if (modelUri != null) {
            pendingImportModelUri = modelUri
            pendingImportName = modelUri.lastPathSegment
                ?.substringAfterLast('/')
                ?.removeSuffix(".gguf")
                ?.take(32)
                .orEmpty()
            mmprojPicker.launch(arrayOf("*/*"))
        }
    }

    val installedBytes = remember(downloadStates, models) {
        models.sumOf { spec ->
            val st = downloadStates[spec.id]
            if (st?.status == LocalModelInstallStatus.READY) st.totalBytes else 0L
        }
    }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("ai_local_models_card")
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
                    text = "On-Device",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (installedBytes > 0L) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                            )
                        ) {
                            Text(
                                text = "${formatBytesShort(installedBytes)} used",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            importError = null
                            modelPicker.launch(arrayOf("*/*"))
                        },
                        enabled = !isImporting,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("ai_import_local_gguf_button")
                    ) {
                        if (isImporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = "Import local GGUF",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                models.forEach { spec ->
                    val state = downloadStates[spec.id] ?: LocalModelDownloadState(
                        modelId = spec.id,
                        status = if (LocalAiModelManager.isModelInstalled(context, spec)) {
                            LocalModelInstallStatus.READY
                        } else {
                            LocalModelInstallStatus.NOT_DOWNLOADED
                        },
                        totalBytes = spec.totalExpectedBytes
                    )
                    val isDefault = state.status == LocalModelInstallStatus.READY &&
                        activeProviderId == spec.id

                    LocalModelRow(
                        spec = spec,
                        state = state,
                        isDefault = isDefault,
                        isTesting = testingModelId == spec.id,
                        anyTesting = testingModelId != null,
                        testReport = testReports[spec.id],
                        testError = testErrors[spec.id],
                        onDownload = { LocalAiModelManager.startDownload(context, spec.id) },
                        onCancel = { LocalAiModelManager.cancelDownload(context, spec.id) },
                        onTest = {
                            if (testingModelId == null) {
                                testingModelId = spec.id
                                testErrors = testErrors - spec.id
                                testReports = testReports - spec.id
                                scope.launch {
                                    try {
                                        val testConfig = AiConfig(
                                            enabled = true,
                                            baseUrl = spec.providerBaseUrl,
                                            modelId = spec.id,
                                            providerId = spec.id,
                                            providerName = spec.displayName
                                        )
                                        aiClient.testEndpointCapabilities(testConfig, context)
                                            .onSuccess { report ->
                                                testReports = testReports + (spec.id to report)
                                            }
                                            .onFailure { err ->
                                                testErrors = testErrors + (spec.id to (err.message ?: "Test failed"))
                                            }
                                    } finally {
                                        if (testingModelId == spec.id) {
                                            testingModelId = null
                                        }
                                    }
                                }
                            }
                        },
                        onUse = { onSelectLocalModel(spec) },
                        onDeleteRequest = { modelToDelete = spec }
                    )
                }
            }

            importError?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }

    modelToDelete?.let { spec ->
        AlertDialog(
            onDismissRequest = { modelToDelete = null },
            title = { Text("Delete local model?") },
            text = {
                Text(
                    "Remove ${spec.displayName} weights from device storage and free ${formatBytesShort(spec.totalExpectedBytes)}?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        modelToDelete = null
                        scope.launch {
                            LocalAiModelManager.deleteModel(context, spec.id)
                            models = LocalVlmRegistry.allModels(context)
                        }
                    }
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { modelToDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun LocalModelRow(
    spec: LocalVlmSpec,
    state: LocalModelDownloadState,
    isDefault: Boolean,
    isTesting: Boolean,
    anyTesting: Boolean,
    testReport: EndpointCapabilityReport?,
    testError: String?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onTest: () -> Unit,
    onUse: () -> Unit,
    onDeleteRequest: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (isDefault) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .testTag("ai_local_model_${spec.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = spec.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = when (state.status) {
                        LocalModelInstallStatus.DOWNLOADING -> {
                            "${formatBytesShort(state.bytesDownloaded)} / ${formatBytesShort(state.totalBytes)} · ${state.progressPercent}%"
                        }
                        LocalModelInstallStatus.READY -> {
                            "${spec.quantLabel} · ${formatBytesShort(state.totalBytes.takeIf { it > 0L } ?: spec.totalExpectedBytes)} · Ready"
                        }
                        LocalModelInstallStatus.FAILED -> {
                            state.errorMessage ?: "Download failed"
                        }
                        LocalModelInstallStatus.NOT_DOWNLOADED -> {
                            "${spec.quantLabel} · ${formatBytesShort(spec.totalExpectedBytes)}"
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.status == LocalModelInstallStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                when (state.status) {
                    LocalModelInstallStatus.NOT_DOWNLOADED,
                    LocalModelInstallStatus.FAILED -> {
                        Button(
                            onClick = onDownload,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .height(34.dp)
                                .testTag("ai_local_download_${spec.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (state.status == LocalModelInstallStatus.FAILED) "Retry" else "Get",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    LocalModelInstallStatus.DOWNLOADING -> {
                        OutlinedButton(
                            onClick = onCancel,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .height(34.dp)
                                .testTag("ai_local_cancel_${spec.id}")
                        ) {
                            Text(
                                text = "Cancel",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    LocalModelInstallStatus.READY -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            OutlinedButton(
                                onClick = onTest,
                                enabled = !anyTesting,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .height(34.dp)
                                    .testTag("ai_local_test_${spec.id}")
                            ) {
                                if (isTesting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Text(
                                        text = "Test",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            FilledTonalButton(
                                onClick = onUse,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(50),
                                colors = if (isDefault) {
                                    ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.primary
                                    )
                                } else {
                                    ButtonDefaults.filledTonalButtonColors()
                                },
                                modifier = Modifier
                                    .height(34.dp)
                                    .testTag("ai_local_use_${spec.id}")
                            ) {
                                Text(
                                    text = if (isDefault) "Default" else "Use",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            IconButton(
                                onClick = onDeleteRequest,
                                enabled = !isTesting,
                                modifier = Modifier
                                    .size(34.dp)
                                    .testTag("ai_local_delete_${spec.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "Delete ${spec.displayName}",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            val statusText = when {
                testError != null -> testError
                testReport != null -> buildString {
                    append(if (testReport.text.supported) "Text OK (${testReport.text.latencyMs ?: 0}ms)" else "Text failed: ${testReport.text.detail}")
                    append(" · ")
                    append(if (testReport.vision.supported) "Vision OK (${testReport.vision.latencyMs ?: 0}ms)" else "Vision failed: ${testReport.vision.detail}")
                }
                else -> null
            }
            if (statusText != null) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (testError != null || testReport?.fullyReady == false) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
                        .testTag("ai_local_test_result_${spec.id}")
                )
            }

            if (state.status == LocalModelInstallStatus.DOWNLOADING) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(state.progressFraction)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
    }
}

private fun formatBytesShort(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val gb = bytes / 1_000_000_000.0
    return if (gb >= 1.0) {
        String.format(Locale.US, "%.2f GB", gb)
    } else {
        val mb = (bytes / 1_000_000.0).toInt().coerceAtLeast(1)
        "$mb MB"
    }
}

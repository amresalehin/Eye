package com.amresalehin.emregallery.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.pkm.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.KnowledgeUri
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.speech.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
private fun SpeechScannerIcon(tint: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 1.6.dp.toPx()
            val cornerLength = 4.5.dp.toPx()
            val w = size.width
            val h = size.height

            // Match the scanner-frame geometry used by the other indexing cards.
            drawLine(tint, Offset(0f, 0f), Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, Offset(0f, 0f), Offset(0f, cornerLength), strokeWidth)

            drawLine(tint, Offset(w, 0f), Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, Offset(w, 0f), Offset(w, cornerLength), strokeWidth)

            drawLine(tint, Offset(0f, h), Offset(cornerLength, h), strokeWidth)
            drawLine(tint, Offset(0f, h), Offset(0f, h - cornerLength), strokeWidth)

            drawLine(tint, Offset(w, h), Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, Offset(w, h), Offset(w, h - cornerLength), strokeWidth)

            // Draw a compact 14dp microphone glyph in the centre, matching sibling icon scale.
            val glyphInset = (24.dp.toPx() - 14.dp.toPx()) / 2f
            val glyphCenterX = w / 2f
            val micWidth = 4.6.dp.toPx()
            val micTop = glyphInset + 2.1.dp.toPx()
            val micHeight = 6.8.dp.toPx()
            val micRadius = micWidth / 2f
            val roundCap = StrokeCap.Round

            drawRoundRect(
                color = tint,
                topLeft = Offset(glyphCenterX - micWidth / 2f, micTop),
                size = androidx.compose.ui.geometry.Size(micWidth, micHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(micRadius, micRadius),
                style = Stroke(strokeWidth)
            )

            val cradleWidth = 9.2.dp.toPx()
            val cradleTop = glyphInset + 5.3.dp.toPx()
            val cradleHeight = 6.2.dp.toPx()
            drawArc(
                color = tint,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(glyphCenterX - cradleWidth / 2f, cradleTop),
                size = androidx.compose.ui.geometry.Size(cradleWidth, cradleHeight),
                style = Stroke(strokeWidth, cap = roundCap)
            )

            val stemTop = cradleTop + cradleHeight / 2f
            val stemBottom = glyphInset + 13.2.dp.toPx()
            drawLine(
                tint,
                Offset(glyphCenterX, stemTop),
                Offset(glyphCenterX, stemBottom),
                strokeWidth,
                roundCap
            )
            drawLine(
                tint,
                Offset(glyphCenterX - 2.6.dp.toPx(), stemBottom),
                Offset(glyphCenterX + 2.6.dp.toPx(), stemBottom),
                strokeWidth,
                roundCap
            )
        }
    }
}

/** Speech-to-text indexing card using the shared indexing-card layout and pill system. */
@Composable
fun SpeechIndexingCard(
    cardBackground: Color,
    cardBorder: BorderStroke,
    onOpenAiSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val config by SpeechToTextSettings.state.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var whisperInstalled by remember { mutableStateOf(false) }
    var whisperAvailable by remember { mutableStateOf(false) }
    var cloudReady by remember { mutableStateOf(false) }
    var isRunning by remember { mutableStateOf(false) }
    var runModeLabel by remember { mutableStateOf("") }
    var progressCurrent by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var availableFolders by remember { mutableStateOf<List<File>>(emptyList()) }
    var failedAudioFiles by remember { mutableStateOf<List<File>>(emptyList()) }

    LaunchedEffect(Unit) { SpeechToTextSettings.load(context) }
    LaunchedEffect(context) {
        availableFolders = withContext(Dispatchers.IO) {
            val roots = KnowledgeVaultManager.getAllKnowledgeRoots(context)
            val fullStorage = KnowledgeVaultManager.resolveFullExternalStorageRoot()
            buildList {
                roots.forEach { (root, _) ->
                    if (fullStorage != null && root.absolutePath == fullStorage.absolutePath) {
                        val children = root.listFiles()?.filter { it.isDirectory && it.canRead() }
                            ?.sortedBy { it.name.lowercase() }.orEmpty()
                        if (children.isEmpty()) add(root) else addAll(children)
                    } else if (root.exists() && root.isDirectory && root.canRead()) add(root)
                }
            }.distinctBy { it.absolutePath }.sortedBy { it.name.lowercase() }
        }
    }
    LaunchedEffect(config.whisperTier, config.engineMode) {
        val ready = withContext(Dispatchers.IO) {
            Triple(
                WhisperOnnxEngine.isInstalled(context, config.whisperTier),
                WhisperOnnxEngine.anyTierInstalled(context) != null,
                SpeechToTextEngine.isCloudSttConfigured(context)
            )
        }
        whisperInstalled = ready.first
        whisperAvailable = ready.second
        cloudReady = ready.third
    }

    val selectedFolders = config.audioTranscriptionFolders
        .filter { path -> availableFolders.any { it.absolutePath == path } }.toSet()
    val allFoldersSelected = selectedFolders.isEmpty()
    val engineReady = when (config.engineMode) {
        SpeechEngineMode.AUTO -> whisperAvailable || cloudReady
        SpeechEngineMode.LOCAL -> whisperAvailable
        SpeechEngineMode.CLOUD -> cloudReady
    }
    val needsCloudConfiguration =
        config.engineMode == SpeechEngineMode.CLOUD && !cloudReady
    val needsModelDownload = !whisperAvailable && (
        config.engineMode == SpeechEngineMode.LOCAL ||
            (config.engineMode == SpeechEngineMode.AUTO && !cloudReady)
        )
    val hasCompletedRun = statusMessage?.let { message ->
        message.startsWith("Indexed ") ||
            message == "No audio files in selected folders" ||
            message.startsWith("Retried ")
    } == true
    val headerActionLabel = when {
        isRunning -> if (progressTotal > 0) "$progressCurrent/$progressTotal" else runModeLabel
        needsCloudConfiguration -> "Configure"
        needsModelDownload -> "Download"
        failedAudioFiles.isNotEmpty() && engineReady -> "Retry (${failedAudioFiles.size})"
        hasCompletedRun -> "Rerun"
        else -> "Transcribe"
    }
    val headerActionEnabled = !isRunning && when {
        needsCloudConfiguration || needsModelDownload -> true
        failedAudioFiles.isNotEmpty() && engineReady -> true
        else -> engineReady && availableFolders.isNotEmpty()
    }
    val progress = if (isRunning && progressTotal > 0)
        (progressCurrent.toFloat() / progressTotal.toFloat()).coerceIn(0f, 1f) else 0f
    val animatedProgress by animateFloatAsState(progress, label="speech_progress")
    val chevronRotation by animateFloatAsState(if (expanded) 180f else 0f, label="speech_chevron")

    fun toggleWhisperModel() {
        if (isRunning || config.engineMode == SpeechEngineMode.CLOUD) return
        val tier = config.whisperTier
        activeJob = scope.launch(Dispatchers.IO) {
            isRunning = true
            runModeLabel = if (whisperInstalled) "Removing model" else "Downloading model"
            statusMessage = null; progressCurrent = 0; progressTotal = 100
            try {
                if (whisperInstalled) {
                    val removed = WhisperOnnxEngine.deleteModel(context, tier)
                    whisperInstalled = WhisperOnnxEngine.isInstalled(context, tier)
                    whisperAvailable = WhisperOnnxEngine.anyTierInstalled(context) != null
                    statusMessage = if (removed && !whisperInstalled) "Whisper model removed"
                        else "Could not remove Whisper model"
                } else {
                    val result = WhisperOnnxEngine.downloadModel(context, tier) { bytes, total ->
                        if (total > 0L) progressCurrent = ((bytes * 100L) / total).toInt().coerceIn(0,100)
                    }
                    whisperInstalled = WhisperOnnxEngine.isInstalled(context, tier)
                    whisperAvailable = WhisperOnnxEngine.anyTierInstalled(context) != null
                    statusMessage = if (result.isSuccess && whisperInstalled) "Whisper model ready"
                        else result.exceptionOrNull()?.message ?: "Whisper download failed"
                }
            } catch (cancelled: CancellationException) {
                statusMessage = "Model operation stopped"; throw cancelled
            } catch (error: Exception) {
                statusMessage = error.message ?: "Model operation failed"
            } finally {
                isRunning = false; runModeLabel = ""; activeJob = null
            }
        }
    }

    fun transcribeSelectedAudio(rescanAll: Boolean = false) {
        if (isRunning || availableFolders.isEmpty()) return
        val roots = if (selectedFolders.isEmpty()) availableFolders
            else availableFolders.filter { it.absolutePath in selectedFolders }
        activeJob = scope.launch(Dispatchers.IO) {
            isRunning = true; runModeLabel = "Transcribing"; statusMessage = null
            progressCurrent = 0; progressTotal = 0
            try {
                val vaultRoot = KnowledgeVaultManager.resolveVaultRoot(context)
                val audioFiles = roots.asSequence().flatMap { root ->
                    root.walkTopDown()
                        .onEnter { dir -> !UnifiedKnowledgeIndexer.isIgnoredDirectoryName(dir.name) }
                        .filter { file -> file.isFile &&
                            file.extension.lowercase() in SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS }
                }.distinctBy { it.absolutePath }.toList()
                progressTotal = audioFiles.size
                if (audioFiles.isEmpty()) {
                    statusMessage = "No audio files in selected folders"
                } else {
                    var indexed = 0; var skipped = 0; var failed = 0
                    val exceptionPaths = mutableSetOf<String>()
                    audioFiles.forEachIndexed { index, file ->
                        currentCoroutineContext().ensureActive()
                        try {
                            val inVault = UnifiedKnowledgeIndexer.isPathInsideRoot(
                                file.absolutePath, vaultRoot.absolutePath)
                            val didIndex = UnifiedKnowledgeIndexer.indexSingleFile(
                                context=context, file=file, isVaultRoot=inVault,
                                forceAudioTranscription=true, rescanAll=rescanAll)
                            if (didIndex) indexed++ else skipped++
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) { failed++; exceptionPaths += file.absolutePath }
                        progressCurrent = index + 1
                    }
                    val profile = SemanticIndexingSettings.getSelectedProfile(context)
                    val failedUris = runCatching {
                        MediaKnowledgeStore.getInstance(context).getFailedHashes(profile.knowledgeModelId).keys
                    }.getOrDefault(emptySet())
                    failedAudioFiles = audioFiles.filter { file ->
                        KnowledgeUri.forFile(file.absolutePath) in failedUris || file.absolutePath in exceptionPaths
                    }
                    val reportedFailed = maxOf(failed, failedAudioFiles.size)
                    val reportedSkipped = (skipped - failedAudioFiles.size).coerceAtLeast(0)
                    statusMessage = "Indexed " + indexed + " of " + audioFiles.size +
                        (if (reportedSkipped > 0) " · " + reportedSkipped + " unchanged/skipped" else "") +
                        (if (reportedFailed > 0) " · " + reportedFailed + " failed" else "")
                }
            } catch (cancelled: CancellationException) {
                statusMessage = "Stopped · processed " + progressCurrent + " of " + progressTotal
                throw cancelled
            } catch (error: Exception) {
                statusMessage = error.message ?: "Audio transcription failed"
            } finally {
                isRunning = false; runModeLabel = ""; activeJob = null
            }
        }
    }

    fun retryFailedAudio() {
        if (isRunning || failedAudioFiles.isEmpty()) return
        val retryFiles = failedAudioFiles
        activeJob = scope.launch(Dispatchers.IO) {
            isRunning = true; runModeLabel = "Retrying"; statusMessage = null
            progressCurrent = 0; progressTotal = retryFiles.size
            val exceptionPaths = mutableSetOf<String>()
            try {
                val vaultRoot = KnowledgeVaultManager.resolveVaultRoot(context)
                var retried = 0
                retryFiles.forEachIndexed { index, file ->
                    currentCoroutineContext().ensureActive()
                    try {
                        val inVault = UnifiedKnowledgeIndexer.isPathInsideRoot(file.absolutePath, vaultRoot.absolutePath)
                        if (UnifiedKnowledgeIndexer.indexSingleFile(
                                context = context, file = file, isVaultRoot = inVault,
                                forceAudioTranscription = true, rescanAll = true
                            )
                        ) retried++
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        exceptionPaths += file.absolutePath
                    }
                    progressCurrent = index + 1
                }
                val profile = SemanticIndexingSettings.getSelectedProfile(context)
                val failedUris = runCatching {
                    MediaKnowledgeStore.getInstance(context).getFailedHashes(profile.knowledgeModelId).keys
                }.getOrDefault(emptySet())
                failedAudioFiles = retryFiles.filter { file ->
                    KnowledgeUri.forFile(file.absolutePath) in failedUris || file.absolutePath in exceptionPaths
                }
                statusMessage = "Retried " + retryFiles.size + " failed files · indexed " + retried +
                    (if (failedAudioFiles.isNotEmpty()) " · " + failedAudioFiles.size + " still failing" else "")
            } catch (cancelled: CancellationException) {
                statusMessage = "Retry stopped · processed " + progressCurrent + " of " + progressTotal
                throw cancelled
            } catch (error: Exception) {
                statusMessage = error.message ?: "Retry failed"
            } finally {
                isRunning = false; runModeLabel = ""; activeJob = null
            }
        }
    }

    fun toggleFolder(path: String) {
        val next = if (selectedFolders.isEmpty()) setOf(path)
            else if (path in selectedFolders) selectedFolders - path else selectedFolders + path
        SpeechToTextSettings.setAudioTranscriptionFolders(
            context, if (next.isEmpty() || next.size >= availableFolders.size) emptySet() else next)
    }

    Card(
        shape=RoundedCornerShape(26.dp),
        colors=CardDefaults.cardColors(containerColor=cardBackground),
        border=cardBorder,
        modifier=modifier.fillMaxWidth().testTag("speech_indexing_card")
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded=!expanded }
                    .padding(start=18.dp,end=10.dp,top=18.dp,bottom=18.dp),
                verticalAlignment=Alignment.CenterVertically
            ) {
                Surface(shape=CircleShape,
                    color=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=0.7f),
                    modifier=Modifier.size(46.dp)) {
                    Box(contentAlignment=Alignment.Center) {
                        SpeechScannerIcon(MaterialTheme.colorScheme.onSurface)
                    }
                }
                Spacer(Modifier.width(16.dp))
                Text("Speech to Text",
                    style=MaterialTheme.typography.titleMedium.copy(
                        fontSize=17.sp,fontWeight=FontWeight.SemiBold,
                        color=MaterialTheme.colorScheme.onSurface),
                    maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
                if (isRunning) {
                    IconButton(onClick={ activeJob?.cancel(); statusMessage="Stopping…" },
                        modifier=Modifier.size(34.dp).testTag("speech_stop_button")) {
                        Icon(Icons.Outlined.Close,"Stop",tint=MaterialTheme.colorScheme.error,
                            modifier=Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Surface(
                    onClick = {
                        when {
                            needsCloudConfiguration -> onOpenAiSettings?.invoke() ?: run { expanded = true }
                            needsModelDownload -> toggleWhisperModel()
                            failedAudioFiles.isNotEmpty() && engineReady -> retryFailedAudio()
                            hasCompletedRun -> transcribeSelectedAudio(rescanAll = true)
                            else -> transcribeSelectedAudio()
                        }
                    },
                    enabled = headerActionEnabled,
                    shape = RoundedCornerShape(14.dp),
                    color = if (isRunning) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(
                        1.dp,
                        if (isRunning) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier.height(40.dp).defaultMinSize(minWidth = 92.dp)
                        .testTag("speech_engine_status_action")
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (isRunning) {
                            CircularProgressIndicator(
                                Modifier.size(13.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(6.dp))
                        } else {
                            val actionIcon = when {
                                needsCloudConfiguration -> Icons.Outlined.Settings
                                needsModelDownload -> Icons.Default.Download
                                failedAudioFiles.isNotEmpty() && engineReady -> Icons.Outlined.Refresh
                                hasCompletedRun -> Icons.Outlined.Refresh
                                else -> Icons.Outlined.Mic
                            }
                            Icon(
                                imageVector = actionIcon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(
                            headerActionLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isRunning) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Outlined.KeyboardArrowDown,if(expanded) "Collapse" else "Expand",
                    tint=MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier=Modifier.padding(end=6.dp).size(22.dp)
                        .graphicsLayer { rotationZ=chevronRotation })
            }

            if (expanded || isRunning) {
                Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.CenterStart) {
                    HorizontalDivider(thickness=1.dp,
                        color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=0.25f))
                    if (isRunning && progressTotal<=0) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp),
                            color=MaterialTheme.colorScheme.primary,trackColor=Color.Transparent)
                    } else if (isRunning) {
                        LinearProgressIndicator(progress={animatedProgress},
                            modifier=Modifier.fillMaxWidth().height(2.dp),
                            color=MaterialTheme.colorScheme.primary,trackColor=Color.Transparent)
                    }
                }
            }
            if (!isRunning && !statusMessage.isNullOrBlank()) {
                Text(statusMessage.orEmpty(),style=MaterialTheme.typography.bodySmall,
                    color=if(statusMessage.orEmpty().contains("failed",true) ||
                        statusMessage.orEmpty().contains("could not",true))
                        MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines=2,overflow=TextOverflow.Ellipsis,
                    modifier=Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=8.dp))
            }

            AnimatedVisibility(visible=expanded,
                enter=expandVertically()+fadeIn(),exit=shrinkVertically()+fadeOut()) {
                Column(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=14.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text("Engine",style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.SemiBold)
                    FileToolScrollableChoicePillRow(
                        options=SpeechEngineMode.entries,selectedOption=config.engineMode,
                        labelFor={it.label},
                        onSelect={SpeechToTextSettings.setEngineMode(context,it)})
                    Text("Language",style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.SemiBold)
                    FileToolScrollableChoicePillRow(
                        options=SpeechLanguage.entries,selectedOption=config.language,
                        labelFor={it.label},
                        onSelect={SpeechToTextSettings.setLanguage(context,it)})

                    if(config.engineMode!=SpeechEngineMode.CLOUD) {
                        Text("Whisper model",style=MaterialTheme.typography.bodyMedium,
                            fontWeight=FontWeight.SemiBold)
                        FileToolScrollableChoicePillRow(
                            options=WhisperModelTier.entries,selectedOption=config.whisperTier,
                            labelFor={it.shortLabel},
                            onSelect={SpeechToTextSettings.setWhisperTier(context,it)})
                    }

                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
                        verticalAlignment=Alignment.CenterVertically) {
                        Text("Folders",style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.SemiBold)
                        Surface(onClick={SpeechToTextSettings.setAudioTranscriptionFolders(context,emptySet())},
                            enabled=!isRunning,shape=RoundedCornerShape(16.dp),
                            color=if(allFoldersSelected) MaterialTheme.colorScheme.inverseSurface
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                            border=BorderStroke(1.dp,if(allFoldersSelected)
                                MaterialTheme.colorScheme.inverseSurface
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha=0.35f)),
                            modifier=Modifier.height(34.dp).testTag("speech_all_folders")) {
                            Box(Modifier.padding(horizontal=12.dp),contentAlignment=Alignment.Center) {
                                Text("All folders",style=MaterialTheme.typography.labelMedium,
                                    fontWeight=if(allFoldersSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color=if(allFoldersSelected) MaterialTheme.colorScheme.inverseOnSurface
                                        else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                    if(availableFolders.isNotEmpty()) {
                        CenteredScrollablePillRow(rowModifier=Modifier.testTag("speech_folders_row"),
                            spacing=6.dp,outlinedRow=true) {
                            availableFolders.forEach { folder ->
                                val selected=allFoldersSelected || folder.absolutePath in selectedFolders
                                val label=if(folder.absolutePath==
                                    KnowledgeVaultManager.resolveFullExternalStorageRoot()?.absolutePath)
                                    "Internal storage" else folder.name.ifBlank { folder.absolutePath }
                                Surface(shape=RoundedCornerShape(16.dp),
                                    color=if(selected) MaterialTheme.colorScheme.inverseSurface
                                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border=BorderStroke(1.dp,if(selected) MaterialTheme.colorScheme.inverseSurface
                                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha=0.35f)),
                                    modifier=Modifier.height(34.dp).clip(RoundedCornerShape(16.dp))
                                        .clickable(enabled=!isRunning){toggleFolder(folder.absolutePath)}) {
                                    Box(Modifier.padding(horizontal=12.dp),contentAlignment=Alignment.Center) {
                                        Text(label,style=MaterialTheme.typography.labelMedium,
                                            fontWeight=if(selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color=if(selected) MaterialTheme.colorScheme.inverseOnSurface
                                                else MaterialTheme.colorScheme.onSurface,
                                            maxLines=1,softWrap=false,overflow=TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    } else {
                        Text("No readable folders available",style=MaterialTheme.typography.bodySmall,
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    if(config.engineMode==SpeechEngineMode.CLOUD && !cloudReady) {
                        Text("Cloud speech recognition requires an AI provider configuration.",
                            style=MaterialTheme.typography.bodySmall,
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    IndexingCardActionButtonGrid(
                        modifier = Modifier.testTag("speech_actions_grid"),
                        actions = buildList {
                            if (isRunning) {
                                add(
                                    IndexingCardAction(
                                        label = "Stop",
                                        onClick = { activeJob?.cancel(); statusMessage = "Stopping…" },
                                        isDestructive = true,
                                        leadingIcon = Icons.Default.Stop,
                                        testTag = "speech_action_stop"
                                    )
                                )
                            }
                            if (failedAudioFiles.isNotEmpty()) {
                                add(
                                    IndexingCardAction(
                                        label = "Retry (${failedAudioFiles.size})",
                                        onClick = { retryFailedAudio() },
                                        enabled = !isRunning && engineReady,
                                        leadingIcon = Icons.Outlined.Refresh,
                                        testTag = "speech_action_retry"
                                    )
                                )
                            }
                            if (config.engineMode != SpeechEngineMode.CLOUD) {
                                add(
                                    IndexingCardAction(
                                        label = if (whisperInstalled) "Remove model" else "Download model",
                                        onClick = { toggleWhisperModel() },
                                        enabled = !isRunning,
                                        isDestructive = whisperInstalled,
                                        leadingIcon = if (whisperInstalled) Icons.Outlined.DeleteOutline
                                            else Icons.Default.Download,
                                        testTag = "speech_action_model"
                                    )
                                )
                            }
                            if (needsCloudConfiguration) {
                                add(
                                    IndexingCardAction(
                                        label = "Configure AI",
                                        onClick = { onOpenAiSettings?.invoke() },
                                        enabled = !isRunning && onOpenAiSettings != null,
                                        leadingIcon = Icons.Outlined.Settings,
                                        testTag = "speech_action_configure_ai"
                                    )
                                )
                            }
                            add(
                                IndexingCardAction(
                                    label = if (hasCompletedRun) "Rerun" else "Transcribe",
                                    onClick = {
                                        if (hasCompletedRun) transcribeSelectedAudio(rescanAll = true)
                                        else transcribeSelectedAudio()
                                    },
                                    enabled = !isRunning && engineReady && availableFolders.isNotEmpty(),
                                    leadingIcon = if (hasCompletedRun) Icons.Outlined.Refresh
                                        else Icons.Outlined.Mic,
                                    testTag = "speech_action_transcribe"
                                )
                            )
                        }
                    )
                }
            }
        }
    }
}


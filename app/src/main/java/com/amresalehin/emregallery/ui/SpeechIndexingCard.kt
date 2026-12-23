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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.pkm.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.speech.SpeechEngineMode
import com.amresalehin.emregallery.speech.SpeechLanguage
import com.amresalehin.emregallery.speech.SpeechToTextEngine
import com.amresalehin.emregallery.speech.SpeechToTextSettings
import com.amresalehin.emregallery.speech.WhisperModelTier
import com.amresalehin.emregallery.speech.WhisperOnnxEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 4-corner scanner frame + minimal microphone glyph matching sibling Indexing cards.
 */
@Composable
private fun SpeechScannerIcon(
    tint: Color,
    modifier: Modifier = Modifier.size(22.dp)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.085f
        val corner = w * 0.24f
        val inset = w * 0.08f
        val cap = StrokeCap.Round

        // 4 scanner brackets
        drawLine(tint, Offset(inset, inset + corner), Offset(inset, inset), stroke, cap)
        drawLine(tint, Offset(inset, inset), Offset(inset + corner, inset), stroke, cap)
        drawLine(tint, Offset(w - inset - corner, inset), Offset(w - inset, inset), stroke, cap)
        drawLine(tint, Offset(w - inset, inset), Offset(w - inset, inset + corner), stroke, cap)
        drawLine(tint, Offset(inset, h - inset - corner), Offset(inset, h - inset), stroke, cap)
        drawLine(tint, Offset(inset, h - inset), Offset(inset + corner, h - inset), stroke, cap)
        drawLine(tint, Offset(w - inset - corner, h - inset), Offset(w - inset, h - inset), stroke, cap)
        drawLine(tint, Offset(w - inset, h - inset), Offset(w - inset, h - inset - corner), stroke, cap)

        // Centered microphone capsule + stem
        val cx = w * 0.5f
        val micW = w * 0.22f
        val micTop = h * 0.24f
        val micH = h * 0.32f
        drawRoundRect(
            color = tint,
            topLeft = Offset(cx - micW * 0.5f, micTop),
            size = androidx.compose.ui.geometry.Size(micW, micH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(micW * 0.5f, micW * 0.5f),
            style = Stroke(width = stroke)
        )
        drawArc(
            color = tint,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(cx - w * 0.22f, h * 0.34f),
            size = androidx.compose.ui.geometry.Size(w * 0.44f, h * 0.32f),
            style = Stroke(width = stroke, cap = cap)
        )
        drawLine(tint, Offset(cx, h * 0.66f), Offset(cx, h * 0.78f), stroke, cap)
    }
}

/**
 * Minimalist monochrome collapsible card on [IndexingStatusScreen] for configuring
 * Multilingual Speech-to-Text (Auto / Local Whisper ONNX / Cloud Whisper & Gemini Audio),
 * selecting spoken language, downloading Whisper ONNX tiers, and batch-transcribing vault audio.
 */
@Composable
fun SpeechIndexingCard(
    cardBackground: Color,
    cardBorder: BorderStroke,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by SpeechToTextSettings.state.collectAsState()

    var expanded by rememberSaveable { mutableStateOf(false) }
    var whisperInstalled by remember { mutableStateOf(false) }
    var cloudReady by remember { mutableStateOf(false) }
    var isRunning by remember { mutableStateOf(false) }
    var runModeLabel by remember { mutableStateOf("") }
    var progressCurrent by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(config.whisperTier, config.engineMode) {
        val (inst, cloud) = withContext(Dispatchers.IO) {
            SpeechToTextSettings.load(context.applicationContext)
            WhisperOnnxEngine.isInstalled(context.applicationContext, config.whisperTier) to
                SpeechToTextEngine.isCloudSttConfigured(context.applicationContext)
        }
        whisperInstalled = inst
        cloudReady = cloud
    }

    val rawProgress = if (isRunning && progressTotal > 0) {
        (progressCurrent.toFloat() / progressTotal.toFloat()).coerceIn(0f, 1f)
    } else if (!isRunning && (whisperInstalled || cloudReady)) {
        1f
    } else {
        0f
    }
    val animatedProgress by animateFloatAsState(targetValue = rawProgress, label = "stt_progress")
    val chevronRotation by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "stt_chevron")

    fun toggleWhisperDownload() {
        if (isRunning) return
        val tier = config.whisperTier
        activeJob = scope.launch(Dispatchers.IO) {
            if (whisperInstalled) {
                WhisperOnnxEngine.deleteModel(context.applicationContext, tier)
                whisperInstalled = false
                statusMessage = "Removed ${tier.shortLabel}"
                return@launch
            }
            isRunning = true
            runModeLabel = "Downloading"
            statusMessage = null
            progressCurrent = 0
            progressTotal = 100
            try {
                val res = WhisperOnnxEngine.downloadModel(context.applicationContext, tier) { dl, total ->
                    if (total > 0L) {
                        progressCurrent = ((dl * 100L) / total).toInt().coerceIn(0, 100)
                    }
                }
                whisperInstalled = WhisperOnnxEngine.isInstalled(context.applicationContext, tier)
                statusMessage = if (res.isSuccess && whisperInstalled) {
                    "Whisper ${tier.shortLabel} ready (99 languages offline)"
                } else {
                    res.exceptionOrNull()?.message ?: "Whisper download failed"
                }
            } finally {
                isRunning = false
                runModeLabel = ""
            }
        }
    }

    fun startTranscribeVaultAudio() {
        if (isRunning) return
        activeJob = scope.launch(Dispatchers.IO) {
            isRunning = true
            runModeLabel = "Transcribing"
            statusMessage = null
            progressCurrent = 0
            progressTotal = 0
            try {
                val appCtx = context.applicationContext
                val vaultRoot = KnowledgeVaultManager.resolveVaultRoot(appCtx)
                val audioFiles = vaultRoot.walkTopDown()
                    .maxDepth(6)
                    .filter { it.isFile && it.extension.lowercase() in SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS }
                    .take(100)
                    .toList()
                progressTotal = audioFiles.size
                var indexed = 0
                for (i in audioFiles.indices) {
                    if (UnifiedKnowledgeIndexer.indexSingleFile(appCtx, audioFiles[i], isVaultRoot = true)) {
                        indexed++
                    }
                    progressCurrent = i + 1
                }
                statusMessage = when {
                    audioFiles.isEmpty() -> "No audio files found in vault"
                    indexed > 0 -> "Transcribed $indexed/${audioFiles.size} audio files"
                    else -> "All ${audioFiles.size} audio files already indexed"
                }
            } finally {
                isRunning = false
                runModeLabel = ""
            }
        }
    }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("speech_indexing_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(start = 18.dp, end = 10.dp, top = 18.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        SpeechScannerIcon(tint = MaterialTheme.colorScheme.onSurface)
                    }
                }

                Spacer(Modifier.width(16.dp))

                Text(
                    text = "Speech to Text",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (isRunning) {
                    IconButton(
                        onClick = {
                            activeJob?.cancel()
                            isRunning = false
                            runModeLabel = ""
                            statusMessage = "Stopped"
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Stop",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    val isReady = whisperInstalled || cloudReady
                    Surface(
                        shape = CircleShape,
                        color = if (isReady) {
                            MaterialTheme.colorScheme.inverseSurface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        }
                    ) {
                        Text(
                            text = when {
                                whisperInstalled -> "Offline"
                                cloudReady -> "Cloud"
                                else -> "System"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = if (isReady) {
                                MaterialTheme.colorScheme.inverseOnSurface
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                Spacer(Modifier.width(4.dp))

                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .size(22.dp)
                        .graphicsLayer { rotationZ = chevronRotation }
                )
            }

            // Compact summary & progress bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 18.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val leftStatus = when {
                        isRunning && progressTotal > 0 -> "$runModeLabel · $progressCurrent / $progressTotal"
                        isRunning -> "$runModeLabel…"
                        else -> "${config.engineMode.label} · ${config.language.label}"
                    }
                    Text(
                        text = leftStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = when {
                            whisperInstalled -> "Offline"
                            cloudReady -> "Cloud"
                            else -> "System"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.onSurface,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )

                if (!statusMessage.isNullOrBlank()) {
                    Text(
                        text = statusMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    // Row 1: Engine Mode (Auto / Local / Cloud)
                    FileToolScrollableChoicePillRow(
                        options = SpeechEngineMode.entries,
                        selectedOption = config.engineMode,
                        labelFor = { it.label },
                        onSelect = { SpeechToTextSettings.setEngineMode(context.applicationContext, it) }
                    )

                    // Row 2: Multilingual Language Selector
                    FileToolScrollableChoicePillRow(
                        options = SpeechLanguage.entries,
                        selectedOption = config.language,
                        labelFor = { it.label },
                        onSelect = { SpeechToTextSettings.setLanguage(context.applicationContext, it) }
                    )

                    // Row 3: Whisper Local Model Tier
                    FileToolScrollableChoicePillRow(
                        options = WhisperModelTier.entries,
                        selectedOption = config.whisperTier,
                        labelFor = { it.shortLabel },
                        onSelect = { SpeechToTextSettings.setWhisperTier(context.applicationContext, it) }
                    )

                    // Row 4: Actions (Download/Remove Local Model + Transcribe Vault Audio)
                    CenteredScrollablePillRow(
                        spacing = 6.dp,
                        outlinedRow = false
                    ) {
                        SpeechActionPill(
                            label = if (whisperInstalled) "Remove" else "Download",
                            selected = !whisperInstalled,
                            enabled = !isRunning,
                            onClick = { toggleWhisperDownload() }
                        )
                        SpeechActionPill(
                            label = "Transcribe Audio",
                            selected = false,
                            enabled = !isRunning,
                            onClick = { startTranscribeVaultAudio() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeechActionPill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.inverseSurface
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.inverseOnSurface
            } else if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            },
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

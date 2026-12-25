package com.amresalehin.emregallery.assist

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.AskEmreIntent
import com.amresalehin.emregallery.LaunchState
import com.amresalehin.emregallery.pkm.vault.VaultGroundedQaEngine
import com.amresalehin.emregallery.pkm.vault.VaultQaAnswer
import com.amresalehin.emregallery.pkm.vault.VaultQaTurn
import com.amresalehin.emregallery.pkm.vault.VaultWorkspace
import com.amresalehin.emregallery.pkm.vault.VaultWorkspaceStore
import com.amresalehin.emregallery.core.ui.EmreMicIcon
import com.amresalehin.emregallery.core.ui.rememberVoiceInputController
import com.amresalehin.emregallery.core.ui.theme.EmreGalleryTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EmreAssistOverlayActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val screenshotBase64 = AssistSessionSnapshotStore.latestScreenshotBase64.get()
        val webUri = AssistSessionSnapshotStore.latestWebUri.get()

        setContent {
            EmreGalleryTheme(theme = LaunchState.theme, window = window) {
                EmreAssistOverlaySheet(
                    hasScreenshot = !screenshotBase64.isNullOrBlank(),
                    screenshotBase64 = screenshotBase64,
                    webUri = webUri,
                    onSaveToThread = { question, answer ->
                        lifecycleScope.launch {
                            val threadId = withContext(Dispatchers.IO) {
                                runCatching {
                                    val store = VaultWorkspaceStore.getInstance(applicationContext)
                                    val thread = store.createThread(
                                        workspaceId = VaultWorkspace.DEFAULT_WORKSPACE_ID,
                                        title = question.take(48).ifBlank { "Assistant Chat" }
                                    )
                                    store.appendTurn(thread.id, VaultQaTurn(question = question, answer = answer))
                                    thread.id
                                }.getOrNull()
                            }
                            if (threadId != null) {
                                LaunchState.stageAskEmreRequest(threadId = threadId)
                                startActivity(AskEmreIntent.create(this@EmreAssistOverlayActivity, threadId = threadId))
                            }
                            AssistSessionSnapshotStore.clear()
                            finish()
                        }
                    },
                    onDismiss = {
                        AssistSessionSnapshotStore.clear()
                        finish()
                    }
                )
            }
        }
    }
}

@Composable
private fun EmreAssistOverlaySheet(
    hasScreenshot: Boolean,
    screenshotBase64: String?,
    webUri: String?,
    onSaveToThread: (String, VaultQaAnswer) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var input by remember { mutableStateOf("") }
    var includeScreenshot by remember { mutableStateOf(hasScreenshot) }
    var lastQuestion by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf("Ask about your screen, storage, or anything") }
    var streamedText by remember { mutableStateOf("") }
    var finalAnswer by remember { mutableStateOf<VaultQaAnswer?>(null) }
    var isStreaming by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    val voice = rememberVoiceInputController(
        onPartialResult = { partial -> input = partial },
        onFinalResult = { final -> input = final },
        onError = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    )

    DisposableEffect(Unit) {
        onDispose { activeJob?.cancel() }
    }

    fun submit(raw: String) {
        val q = raw.trim()
        if (q.isEmpty()) return
        voice.stopListening()
        activeJob?.cancel()
        lastQuestion = q
        input = ""
        streamedText = ""
        finalAnswer = null
        isStreaming = true
        statusText = "Thinking…"

        val promptWithUrl = if (!webUri.isNullOrBlank()) "$q\n\nActive screen URL: $webUri" else q
        val images = if (includeScreenshot && !screenshotBase64.isNullOrBlank()) {
            listOf("image/jpeg" to screenshotBase64)
        } else {
            emptyList()
        }

        activeJob = scope.launch {
            try {
                val answer = VaultGroundedQaEngine.streamChat(
                    context = context.applicationContext,
                    userMessage = promptWithUrl,
                    useVaultContext = true,
                    attachedImages = images,
                    enableAgentTools = true,
                    onStatus = { st -> withContext(Dispatchers.Main) { statusText = st } },
                    onDelta = { delta -> withContext(Dispatchers.Main) { streamedText += delta } }
                )
                finalAnswer = answer
                streamedText = answer.answerText
                statusText = answer.engineLabel
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                statusText = "Error: ${e.message ?: "Request failed"}"
            } finally {
                isStreaming = false
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) {}
                .imePadding()
                .navigationBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Emre Assistant", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close")
                    }
                }

                if (hasScreenshot) {
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (includeScreenshot) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.clickable { includeScreenshot = !includeScreenshot }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Image,
                                contentDescription = null,
                                tint = if (includeScreenshot) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (includeScreenshot) "Screen screenshot attached" else "Attach screen screenshot",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (includeScreenshot) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                if (isStreaming || streamedText.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp, max = 240.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (isStreaming) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                }
                                Text(statusText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (streamedText.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text(streamedText, style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp))
                            }
                        }
                    }
                    finalAnswer?.let { ans ->
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.inverseSurface,
                            modifier = Modifier.clickable { onSaveToThread(lastQuestion, ans) }
                        ) {
                            Text(
                                text = "Save to Ask Emre",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = voice.toggleListening,
                            enabled = !isStreaming && !voice.isTranscribing,
                            modifier = Modifier.size(36.dp)
                        ) {
                            if (voice.isTranscribing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            } else {
                                Icon(
                                    imageVector = EmreMicIcon,
                                    contentDescription = if (voice.isListening) "Stop voice input" else "Voice input",
                                    tint = if (voice.isListening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Box(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                            if (input.isEmpty()) {
                                Text(
                                    text = when {
                                        voice.isListening -> "Listening…"
                                        voice.isTranscribing -> "Transcribing…"
                                        else -> "Ask Emre anything…"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            BasicTextField(
                                value = input,
                                onValueChange = { input = it },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = if (!isStreaming && input.isNotBlank()) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .size(36.dp)
                                .clickable(enabled = !isStreaming && input.isNotBlank()) { submit(input) }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.Send,
                                    contentDescription = "Send",
                                    tint = if (!isStreaming && input.isNotBlank()) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

package com.amresalehin.emregallery

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.ai.rag.VaultGroundedQaEngine
import com.amresalehin.emregallery.ai.rag.VaultQaAnswer
import com.amresalehin.emregallery.ai.rag.VaultQaTurn
import com.amresalehin.emregallery.notes.VaultWorkspace
import com.amresalehin.emregallery.notes.VaultWorkspaceStore
import com.amresalehin.emregallery.core.ui.EmreTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.amresalehin.emregallery.ai.indexing.service.*
import com.amresalehin.emregallery.gallery.viewer.pip.*

enum class ProcessTextPreset(val label: String, val instruction: String) {
    SUMMARIZE("Summarize", "Summarize the following text concisely into key points:"),
    EXPLAIN("Explain", "Explain the following text clearly in plain language:"),
    POLISH("Polish", "Rewrite the following text so it is clear, natural, and well-polished. Return ONLY the rewritten text:"),
    FIX_GRAMMAR("Fix Grammar", "Fix grammar, spelling, and punctuation in the following text while preserving meaning. Return ONLY the corrected text:"),
    RESEARCH("Research", "Fact-check and provide helpful context or references for the following text:")
}

object ProcessTextPromptBuilder {
    fun buildPresetPrompt(preset: ProcessTextPreset, selectedText: String): String {
        val clean = selectedText.trim()
        return "${preset.instruction}\n\n\"\"\"\n$clean\n\"\"\""
    }

    fun buildCustomPrompt(instruction: String, selectedText: String): String {
        val cleanInst = instruction.trim()
        val cleanText = selectedText.trim()
        return if (cleanInst.isEmpty()) cleanText else "$cleanInst\n\n\"\"\"\n$cleanText\n\"\"\""
    }
}

class ProcessTextAskActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val selectedText = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
        val isReadOnly = intent?.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true) ?: true

        if (selectedText.isEmpty()) {
            finish()
            return
        }

        setContent {
            EmreTheme(theme = LaunchState.theme, window = window) {
                ProcessTextAskSheet(
                    selectedText = selectedText,
                    isReadOnly = isReadOnly,
                    onReplace = { replacement ->
                        val result = Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, replacement)
                        setResult(Activity.RESULT_OK, result)
                        finish()
                    },
                    onContinueInApp = { prompt, answer ->
                        lifecycleScope.launch {
                            val threadId = withContext(Dispatchers.IO) {
                                runCatching {
                                    val store = VaultWorkspaceStore.getInstance(applicationContext)
                                    val thread = store.createThread(
                                        workspaceId = VaultWorkspace.DEFAULT_WORKSPACE_ID,
                                        title = selectedText.take(48).ifBlank { "Text Selection" }
                                    )
                                    store.appendTurn(thread.id, VaultQaTurn(question = prompt, answer = answer))
                                    thread.id
                                }.getOrNull()
                            }
                            if (threadId != null) {
                                LaunchState.stageAskEmreRequest(threadId = threadId)
                                startActivity(AskEmreIntent.create(this@ProcessTextAskActivity, threadId = threadId))
                            }
                            finish()
                        }
                    },
                    onDismiss = { finish() }
                )
            }
        }
    }
}

@Composable
private fun ProcessTextAskSheet(
    selectedText: String,
    isReadOnly: Boolean,
    onReplace: (String) -> Unit,
    onContinueInApp: (String, VaultQaAnswer) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var customPrompt by remember { mutableStateOf("") }
    var lastPrompt by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf("Choose an action or ask about the selection") }
    var streamedText by remember { mutableStateOf("") }
    var finalAnswer by remember { mutableStateOf<VaultQaAnswer?>(null) }
    var isStreaming by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose { activeJob?.cancel() }
    }

    fun runPrompt(prompt: String) {
        activeJob?.cancel()
        lastPrompt = prompt
        streamedText = ""
        finalAnswer = null
        isStreaming = true
        statusText = "Thinking…"
        activeJob = scope.launch {
            try {
                val answer = VaultGroundedQaEngine.streamChat(
                    context = context.applicationContext,
                    userMessage = prompt,
                    useVaultContext = true,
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
            .background(Color.Black.copy(alpha = 0.48f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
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
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Ask Emre",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close")
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = selectedText,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProcessTextPreset.entries.forEach { preset ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier.clickable(enabled = !isStreaming) {
                                runPrompt(ProcessTextPromptBuilder.buildPresetPrompt(preset, selectedText))
                            }
                        ) {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                if (isStreaming || streamedText.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp, max = 240.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isStreaming) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp
                                    )
                                }
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (streamedText.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = streamedText,
                                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp)
                                )
                            }
                        }
                    }

                    if (!isStreaming && streamedText.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.clickable {
                                    clipboard.setText(AnnotatedString(streamedText))
                                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Text("Copy", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            if (!isReadOnly) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.inverseSurface,
                                    modifier = Modifier.clickable { onReplace(streamedText) }
                                ) {
                                    Text(
                                        text = "Replace",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.inverseOnSurface,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                            finalAnswer?.let { ans ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.clickable { onContinueInApp(lastPrompt, ans) }
                                ) {
                                    Text(
                                        text = "Open in Ask Emre",
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (customPrompt.isEmpty()) {
                                Text(
                                    text = "Custom instruction…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            BasicTextField(
                                value = customPrompt,
                                onValueChange = { customPrompt = it },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        IconButton(
                            enabled = !isStreaming && customPrompt.isNotBlank(),
                            onClick = {
                                val prompt = ProcessTextPromptBuilder.buildCustomPrompt(customPrompt, selectedText)
                                customPrompt = ""
                                runPrompt(prompt)
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Outlined.Send, contentDescription = "Run instruction", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

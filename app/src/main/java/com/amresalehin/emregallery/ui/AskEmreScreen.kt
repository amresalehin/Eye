package com.amresalehin.emregallery.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.amresalehin.emregallery.pkm.AskLlmEngineMode
import com.amresalehin.emregallery.pkm.AskLlmEngineSummary
import com.amresalehin.emregallery.pkm.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.pkm.VaultActionType
import com.amresalehin.emregallery.pkm.VaultAssistantAction
import com.amresalehin.emregallery.pkm.VaultAssistantActions
import com.amresalehin.emregallery.pkm.VaultChatThread
import com.amresalehin.emregallery.pkm.VaultGroundedQaEngine
import com.amresalehin.emregallery.pkm.VaultQaAnswer
import com.amresalehin.emregallery.pkm.VaultQaCitation
import com.amresalehin.emregallery.pkm.VaultQaTurn
import com.amresalehin.emregallery.pkm.VaultWorkspace
import com.amresalehin.emregallery.pkm.VaultWorkspaceStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val CHAT_STARTER_PROMPTS = listOf(
    "Summarize my recent notes",
    "Help me brainstorm ideas",
    "Explain a complex topic simply",
    "Draft a concise message"
)

private val SLASH_COMMAND_HINTS = listOf(
    "/reset" to "New chat",
    "/summarize" to "Summarize",
    "/notes" to "Vault mode",
    "/pure" to "Pure LLM"
)

private val TRAILING_ACTION_FRAGMENT_REGEX = Regex("""\[ACTION:[^\]]*$""")

/**
 * True multi-turn streaming LLM chat screen ("Ask Emre") with optional Vault RAG grounding,
 * workspace system prompts, live SSE streaming + stop generation, Markdown/code rendering,
 * and persistent chat threads — built in Emre Gallery's monochrome design system.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskEmreScreen(
    bottomContentPadding: Dp,
    onOpenMenu: () -> Unit,
    onOpenAiSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val workspaceStore = remember(context) { VaultWorkspaceStore.getInstance(context) }

    var composerText by rememberSaveable { mutableStateOf("") }
    var useVaultContext by rememberSaveable { mutableStateOf(true) }
    var engineMode by rememberSaveable { mutableStateOf(AskLlmEngineMode.AUTO) }

    var engineSummary by remember {
        mutableStateOf(
            AskLlmEngineSummary(
                cloudModelLabel = null,
                localModelLabel = null,
                activeLabel = "Loading…",
                hasAnyLlm = false
            )
        )
    }
    var totalIndexedFiles by remember { mutableStateOf(0) }

    var workspaces by remember { mutableStateOf<List<VaultWorkspace>>(emptyList()) }
    var activeWorkspaceId by rememberSaveable { mutableStateOf(VaultWorkspace.DEFAULT_WORKSPACE_ID) }
    var threads by remember { mutableStateOf<List<VaultChatThread>>(emptyList()) }
    var activeThreadId by rememberSaveable { mutableStateOf<String?>(null) }
    var chatTurns by remember { mutableStateOf<List<VaultQaTurn>>(emptyList()) }

    // Live streaming state
    var streamingJob by remember { mutableStateOf<Job?>(null) }
    var streamingReplaceLastTurn by remember { mutableStateOf(false) }
    var pendingUserPrompt by remember { mutableStateOf<String?>(null) }
    var streamingBuffer by remember { mutableStateOf("") }
    var streamingStatus by remember { mutableStateOf("Thinking…") }
    val isStreaming = streamingJob != null

    var busyActionKey by remember { mutableStateOf<String?>(null) }
    var activeNoteFile by remember { mutableStateOf<File?>(null) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    var editingWorkspace by remember { mutableStateOf<VaultWorkspace?>(null) }
    var showCreateWorkspaceDialog by remember { mutableStateOf(false) }
    var tagDialogCitations by remember { mutableStateOf<List<VaultQaCitation>?>(null) }

    val knowledgeVersion by KnowledgeLinkEvents.version.collectAsState()

    val activeWorkspace = remember(workspaces, activeWorkspaceId) {
        workspaces.firstOrNull { it.id == activeWorkspaceId }
            ?: workspaces.firstOrNull()
            ?: VaultWorkspace(id = VaultWorkspace.DEFAULT_WORKSPACE_ID, name = "All Vault")
    }

    LaunchedEffect(Unit) {
        workspaces = withContext(Dispatchers.IO) { workspaceStore.listWorkspaces() }
    }

    LaunchedEffect(engineMode) {
        engineSummary = withContext(Dispatchers.IO) {
            VaultGroundedQaEngine.resolveActiveEngineSummary(context.applicationContext, engineMode)
        }
    }

    LaunchedEffect(activeWorkspace.id) {
        threads = withContext(Dispatchers.IO) { workspaceStore.listThreads(activeWorkspace.id) }
    }

    LaunchedEffect(knowledgeVersion) {
        totalIndexedFiles = withContext(Dispatchers.IO) {
            UnifiedKnowledgeIndexer.countAllKnowledgeFiles(context.applicationContext)
        }
    }

    val shouldAutoScroll by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            if (total == 0) {
                true
            } else {
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= (total - 2).coerceAtLeast(0)
            }
        }
    }

    // Auto-scroll to bottom when near bottom and not actively dragging
    LaunchedEffect(chatTurns.size, pendingUserPrompt, streamingBuffer.length / 40) {
        val itemCount = chatTurns.size + if (pendingUserPrompt != null) 1 else 0
        if (itemCount > 0 && shouldAutoScroll && !listState.isScrollInProgress) {
            listState.animateScrollToItem(itemCount - 1)
        }
    }

    fun openLocalDocument(file: File) {
        if (!file.exists()) {
            Toast.makeText(context, "File no longer exists", Toast.LENGTH_SHORT).show()
            return
        }
        if (isInAppEditableTextFile(file)) {
            activeNoteFile = file
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, context.contentResolver.getType(uri) ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, file.name))
        }.onFailure {
            Toast.makeText(context, "No app found to open ${file.name}", Toast.LENGTH_SHORT).show()
        }
    }

    fun stopStreaming() {
        val job = streamingJob ?: return
        val prompt = pendingUserPrompt
        val partial = streamingBuffer.replace(TRAILING_ACTION_FRAGMENT_REGEX, "").trim()
        val wasReplacing = streamingReplaceLastTurn
        val wsId = activeWorkspace.id
        val existingThreadId = activeThreadId
        streamingJob = null
        streamingReplaceLastTurn = false
        pendingUserPrompt = null
        streamingBuffer = ""
        job.cancel()
        if (prompt != null && partial.isNotEmpty()) {
            val stoppedTurn = VaultQaTurn(
                question = prompt,
                answer = VaultQaAnswer(
                    answerText = partial,
                    citations = emptyList(),
                    engineLabel = "${engineSummary.activeLabel} (stopped)",
                    isExtractiveFallback = false
                )
            )
            chatTurns = chatTurns + stoppedTurn
            scope.launch(Dispatchers.IO) {
                val id = existingThreadId ?: workspaceStore.createThread(wsId, prompt).id
                if (wasReplacing && existingThreadId != null) {
                    workspaceStore.replaceLastTurn(id, stoppedTurn)
                } else {
                    workspaceStore.appendTurn(id, stoppedTurn)
                }
                val updatedThreads = workspaceStore.listThreads(wsId)
                withContext(Dispatchers.Main) {
                    if (activeWorkspace.id == wsId) {
                        activeThreadId = id
                        threads = updatedThreads
                    }
                }
            }
        }
    }

    fun sendMessage(rawPrompt: String, replaceLastTurn: Boolean = false) {
        val trimmed = rawPrompt.trim()
        if (trimmed.isEmpty() || isStreaming) return
        focusManager.clearFocus()

        var effectivePrompt = trimmed
        var ragOverride: Boolean? = null
        if (!replaceLastTurn && trimmed.startsWith("/")) {
            val parts = trimmed.split(Regex("\\s+"), limit = 2)
            val cmd = parts[0].lowercase()
            val arg = parts.getOrNull(1)?.trim().orEmpty()
            when (cmd) {
                "/reset" -> {
                    activeThreadId = null
                    chatTurns = emptyList()
                    composerText = ""
                    Toast.makeText(context, "Started new chat", Toast.LENGTH_SHORT).show()
                    return
                }
                "/pure" -> {
                    useVaultContext = false
                    ragOverride = false
                    if (arg.isEmpty()) {
                        composerText = ""
                        Toast.makeText(context, "Switched to Pure LLM mode", Toast.LENGTH_SHORT).show()
                        return
                    }
                    effectivePrompt = arg
                }
                "/notes" -> {
                    useVaultContext = true
                    ragOverride = true
                    if (arg.isEmpty()) {
                        composerText = ""
                        Toast.makeText(context, "Switched to Vault mode", Toast.LENGTH_SHORT).show()
                        return
                    }
                    effectivePrompt = arg
                }
                "/summarize" -> {
                    effectivePrompt = if (arg.isEmpty()) {
                        "Summarize the key takeaways from this conversation and cited notes in concise bullet points."
                    } else {
                        "Summarize in concise bullet points: $arg"
                    }
                }
            }
        }

        val cleanPrompt = effectivePrompt.trim()
        if (cleanPrompt.isEmpty()) return

        val baseTurns = if (replaceLastTurn && chatTurns.isNotEmpty()) {
            chatTurns.dropLast(1)
        } else {
            chatTurns
        }
        if (replaceLastTurn) {
            chatTurns = baseTurns
        }

        val history = baseTurns.map { it.question to it.answer.answerText }
        val ws = activeWorkspace
        val ragEnabled = ragOverride ?: useVaultContext
        val mode = engineMode
        val existingThreadId = activeThreadId

        composerText = ""
        pendingUserPrompt = cleanPrompt
        streamingBuffer = ""
        streamingReplaceLastTurn = replaceLastTurn
        streamingStatus = if (ragEnabled) "Searching Vault context…" else "Connecting to model…"

        lateinit var launchedJob: Job
        launchedJob = scope.launch {
            try {
                val answer = VaultGroundedQaEngine.streamChat(
                    context = context.applicationContext,
                    userMessage = cleanPrompt,
                    conversationHistory = history,
                    workspace = ws,
                    useVaultContext = ragEnabled,
                    engineMode = mode,
                    onStatus = { status ->
                        withContext(Dispatchers.Main) {
                            if (streamingJob === launchedJob) {
                                streamingStatus = status
                            }
                        }
                    },
                    onDelta = { chunk ->
                        withContext(Dispatchers.Main) {
                            if (streamingJob === launchedJob) {
                                streamingBuffer += chunk
                            }
                        }
                    }
                )
                val newTurn = VaultQaTurn(question = cleanPrompt, answer = answer)
                val targetThreadId = withContext(Dispatchers.IO) {
                    val id = existingThreadId ?: workspaceStore.createThread(ws.id, cleanPrompt).id
                    if (replaceLastTurn && existingThreadId != null) {
                        workspaceStore.replaceLastTurn(id, newTurn)
                    } else {
                        workspaceStore.appendTurn(id, newTurn)
                    }
                    id
                }
                activeThreadId = targetThreadId
                chatTurns = baseTurns + newTurn
                threads = withContext(Dispatchers.IO) { workspaceStore.listThreads(ws.id) }
            } catch (_: CancellationException) {
                // Handled cleanly in stopStreaming()
            } catch (e: Exception) {
                val errorTurn = VaultQaTurn(
                    question = cleanPrompt,
                    answer = VaultQaAnswer(
                        answerText = "Something went wrong: ${e.message ?: "Unexpected error"}\n\nTap Retry or check AI Settings.",
                        citations = emptyList(),
                        engineLabel = "Error",
                        isExtractiveFallback = true
                    )
                )
                chatTurns = baseTurns + errorTurn
            } finally {
                if (streamingJob === launchedJob) {
                    pendingUserPrompt = null
                    streamingBuffer = ""
                    streamingJob = null
                    streamingReplaceLastTurn = false
                }
            }
        }
        streamingJob = launchedJob
    }

    fun executeAssistantAction(actionKey: String, turn: VaultQaTurn, action: VaultAssistantAction) {
        if (busyActionKey != null) return
        if (action.type == VaultActionType.TAG_CITED_FILES && action.payload.isBlank()) {
            tagDialogCitations = turn.answer.citations
            return
        }
        busyActionKey = actionKey
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                when (action.type) {
                    VaultActionType.SAVE_AS_NOTE -> VaultAssistantActions.saveAnswerAsNote(
                        context = context.applicationContext,
                        question = turn.question,
                        answer = turn.answer,
                        workspaceName = activeWorkspace.name,
                        customTitle = action.payload.takeIf { it.isNotBlank() }
                    )
                    VaultActionType.APPEND_TO_DAILY -> VaultAssistantActions.appendAnswerToDailyNote(
                        context = context.applicationContext,
                        question = turn.question,
                        answer = turn.answer
                    )
                    VaultActionType.TAG_CITED_FILES -> {
                        val tags = action.payload.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                        VaultAssistantActions.tagCitedFiles(
                            context = context.applicationContext,
                            citations = turn.answer.citations,
                            rawTags = tags
                        )
                    }
                }
            }
            busyActionKey = null
            Toast.makeText(context, outcome.message, Toast.LENGTH_SHORT).show()
            outcome.createdFile?.let { created ->
                if (isInAppEditableTextFile(created)) activeNoteFile = created
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .imePadding()
    ) {
        // 1. Floating 52dp Monochrome Top Capsule
        AskEmreChatTopBar(
            engineSummary = engineSummary,
            onOpenMenu = onOpenMenu,
            onOpenAiSettings = onOpenAiSettings,
            onOpenHistory = { showHistoryDialog = true },
            onNewChat = {
                if (isStreaming) stopStreaming()
                activeThreadId = null
                chatTurns = emptyList()
                composerText = ""
            }
        )

        Spacer(Modifier.height(6.dp))

        // 2. Workspace Pills (centered inside standard CenteredScrollablePillRow)
        AskEmreWorkspaceBar(
            workspaces = workspaces,
            activeWorkspace = activeWorkspace,
            onSelectWorkspace = { ws ->
                if (ws.id == activeWorkspace.id) {
                    editingWorkspace = ws
                } else {
                    if (isStreaming) stopStreaming()
                    activeWorkspaceId = ws.id
                    activeThreadId = null
                    chatTurns = emptyList()
                }
            },
            onCreateWorkspace = { showCreateWorkspaceDialog = true }
        )

        Spacer(Modifier.height(8.dp))

        // 3. Engine Mode Segmented Pill Row + Vault RAG Grounding Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FileToolScrollableChoicePillRow(
                options = AskLlmEngineMode.entries,
                selectedOption = engineMode,
                labelFor = { it.label },
                onSelect = { engineMode = it },
                modifier = Modifier.weight(1f)
            )

            Surface(
                shape = CircleShape,
                color = if (useVaultContext) {
                    MaterialTheme.colorScheme.inverseSurface
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = BorderStroke(
                    1.dp,
                    if (useVaultContext) {
                        MaterialTheme.colorScheme.inverseSurface
                    } else {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
                    }
                ),
                modifier = Modifier
                    .height(40.dp)
                    .clip(CircleShape)
                    .clickable { useVaultContext = !useVaultContext }
                    .testTag("ask_emre_vault_rag_toggle")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Folder,
                        contentDescription = "Toggle Vault RAG",
                        tint = if (useVaultContext) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = if (useVaultContext) "Vault" else "Pure",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (useVaultContext) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (useVaultContext) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // 4. Full-Height Chat Message Stream
        if (chatTurns.isEmpty() && pendingUserPrompt == null) {
            AskEmreEmptyChatState(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                engineSummary = engineSummary,
                workspaceName = activeWorkspace.name,
                useVaultContext = useVaultContext,
                totalIndexedFiles = totalIndexedFiles,
                onOpenAiSettings = onOpenAiSettings,
                onPickStarter = { prompt -> sendMessage(prompt) }
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 12.dp
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                itemsIndexed(chatTurns, key = { idx, t -> "${idx}_${t.question.hashCode()}" }) { idx, turn ->
                    AskEmreChatTurnItem(
                        turnIndex = idx,
                        turn = turn,
                        isLatestTurn = idx == chatTurns.lastIndex && !isStreaming,
                        busyActionKey = busyActionKey,
                        onCopy = {
                            clipboard.setText(AnnotatedString(turn.answer.answerText))
                            Toast.makeText(context, "Copied response", Toast.LENGTH_SHORT).show()
                        },
                        onRegenerate = { sendMessage(turn.question, replaceLastTurn = true) },
                        onOpenCitation = { citation ->
                            citation.localPath?.let { openLocalDocument(File(it)) }
                        },
                        onOpenAiSettings = onOpenAiSettings,
                        onRunAction = { key, t, action -> executeAssistantAction(key, t, action) }
                    )
                }

                pendingUserPrompt?.let { livePrompt ->
                    item(key = "streaming_turn_live") {
                        AskEmreStreamingTurnItem(
                            question = livePrompt,
                            streamedText = streamingBuffer,
                            statusLabel = streamingStatus,
                            engineLabel = engineSummary.activeLabel
                        )
                    }
                }
            }
        }

        // 4b. Slash command quick-hint pills when typing "/"
        if (composerText.startsWith("/") && !isStreaming) {
            val prefix = composerText.trim().lowercase()
            val matching = SLASH_COMMAND_HINTS.filter { (cmd, _) ->
                prefix == "/" || cmd.startsWith(prefix)
            }
            if (matching.isNotEmpty()) {
                CenteredScrollablePillRow(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    spacing = 6.dp
                ) {
                    matching.forEach { (cmd, desc) ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier
                                .height(30.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (cmd == "/reset" || cmd == "/summarize") {
                                        sendMessage(cmd)
                                    } else {
                                        composerText = "$cmd "
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = cmd,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Pinned Bottom Chat Composer
        val isImeVisible = WindowInsets.isImeVisible
        AskEmreChatComposer(
            value = composerText,
            onValueChange = { composerText = it },
            placeholder = if (useVaultContext) "Message Emre with Vault…" else "Message Emre…",
            isStreaming = isStreaming,
            bottomPadding = if (isImeVisible) 8.dp else bottomContentPadding + 8.dp,
            onSend = { sendMessage(composerText) },
            onStop = { stopStreaming() }
        )
    }

    // Shared Vault Dialogs
    activeNoteFile?.let { file ->
        InAppMarkdownNoteDialog(
            file = file,
            onDismiss = { activeNoteFile = null },
            onSaved = { KnowledgeLinkEvents.notifyChanged() }
        )
    }

    if (showHistoryDialog) {
        VaultChatHistoryDialog(
            workspaceName = activeWorkspace.name,
            threads = threads,
            activeThreadId = activeThreadId,
            onDismiss = { showHistoryDialog = false },
            onSelectThread = { thread ->
                showHistoryDialog = false
                if (isStreaming) stopStreaming()
                activeThreadId = thread.id
                scope.launch {
                    chatTurns = withContext(Dispatchers.IO) { workspaceStore.loadTurns(thread.id) }
                }
            },
            onRenameThread = { thread, newTitle ->
                scope.launch {
                    withContext(Dispatchers.IO) { workspaceStore.renameThread(thread.id, newTitle) }
                    threads = withContext(Dispatchers.IO) { workspaceStore.listThreads(activeWorkspace.id) }
                }
            },
            onDeleteThread = { thread ->
                if (isStreaming && activeThreadId == thread.id) stopStreaming()
                scope.launch {
                    withContext(Dispatchers.IO) { workspaceStore.deleteThread(thread.id) }
                    if (activeThreadId == thread.id) {
                        activeThreadId = null
                        chatTurns = emptyList()
                    }
                    threads = withContext(Dispatchers.IO) { workspaceStore.listThreads(activeWorkspace.id) }
                }
            },
            onClearAll = {
                if (isStreaming) stopStreaming()
                scope.launch {
                    withContext(Dispatchers.IO) { workspaceStore.clearWorkspaceThreads(activeWorkspace.id) }
                    activeThreadId = null
                    chatTurns = emptyList()
                    threads = emptyList()
                }
            },
            onNewChat = {
                showHistoryDialog = false
                if (isStreaming) stopStreaming()
                activeThreadId = null
                chatTurns = emptyList()
                composerText = ""
            }
        )
    }

    if (showCreateWorkspaceDialog || editingWorkspace != null) {
        val target = editingWorkspace
        VaultWorkspaceEditorDialog(
            existing = target,
            onDismiss = {
                showCreateWorkspaceDialog = false
                editingWorkspace = null
            },
            onSave = { name, sysPrompt, pinnedFolders, temperature, chatMode ->
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        workspaceStore.saveWorkspace(
                            id = target?.id,
                            name = name,
                            systemPrompt = sysPrompt,
                            pinnedFolders = pinnedFolders,
                            pinnedFiles = target?.pinnedFiles.orEmpty(),
                            temperature = temperature,
                            similarityThreshold = target?.similarityThreshold ?: 0.22f,
                            historyDepth = target?.historyDepth ?: 12,
                            chatMode = chatMode
                        )
                    }
                    workspaces = withContext(Dispatchers.IO) { workspaceStore.listWorkspaces() }
                    activeWorkspaceId = saved.id
                    showCreateWorkspaceDialog = false
                    editingWorkspace = null
                }
            },
            onDelete = if (target != null && !target.isDefault) {
                {
                    scope.launch {
                        withContext(Dispatchers.IO) { workspaceStore.deleteWorkspace(target.id) }
                        workspaces = withContext(Dispatchers.IO) { workspaceStore.listWorkspaces() }
                        activeWorkspaceId = VaultWorkspace.DEFAULT_WORKSPACE_ID
                        activeThreadId = null
                        chatTurns = emptyList()
                        editingWorkspace = null
                    }
                }
            } else {
                null
            }
        )
    }

    tagDialogCitations?.let { citationsToTag ->
        VaultTagCitedFilesDialog(
            fileCount = citationsToTag.mapNotNull { it.localPath }.distinct().size,
            onDismiss = { tagDialogCitations = null },
            onApplyTags = { rawInput ->
                val tags = rawInput.split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }
                tagDialogCitations = null
                scope.launch {
                    val outcome = withContext(Dispatchers.IO) {
                        VaultAssistantActions.tagCitedFiles(
                            context = context.applicationContext,
                            citations = citationsToTag,
                            rawTags = tags
                        )
                    }
                    Toast.makeText(context, outcome.message, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun AskEmreChatTopBar(
    engineSummary: AskLlmEngineSummary,
    onOpenMenu: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onNewChat: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .height(52.dp)
            .testTag("ask_emre_top_capsule")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onOpenMenu,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Menu,
                    contentDescription = "Open navigation menu",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenAiSettings)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Ask Emre",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = engineSummary.activeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onOpenHistory,
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = "Chat history",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(
                onClick = onNewChat,
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = "New chat",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun AskEmreWorkspaceBar(
    workspaces: List<VaultWorkspace>,
    activeWorkspace: VaultWorkspace,
    onSelectWorkspace: (VaultWorkspace) -> Unit,
    onCreateWorkspace: () -> Unit
) {
    CenteredScrollablePillRow(
        modifier = Modifier.padding(horizontal = 16.dp),
        spacing = 6.dp
    ) {
        workspaces.forEach { ws ->
            val selected = ws.id == activeWorkspace.id
            Surface(
                shape = CircleShape,
                color = if (selected) {
                    MaterialTheme.colorScheme.inverseSurface
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                border = BorderStroke(
                    1.dp,
                    if (selected) {
                        MaterialTheme.colorScheme.inverseSurface
                    } else {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    }
                ),
                modifier = Modifier
                    .height(34.dp)
                    .clip(CircleShape)
                    .clickable { onSelectWorkspace(ws) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
                ) {
                    Text(
                        text = ws.name,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (selected) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = "Edit workspace",
                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }

        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier
                .height(34.dp)
                .clip(CircleShape)
                .clickable(onClick = onCreateWorkspace)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = "New workspace",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Space",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun AskEmreEmptyChatState(
    modifier: Modifier,
    engineSummary: AskLlmEngineSummary,
    workspaceName: String,
    useVaultContext: Boolean,
    totalIndexedFiles: Int,
    onOpenAiSettings: () -> Unit,
    onPickStarter: (String) -> Unit
) {
    Column(
        modifier = modifier.padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.size(56.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(26.dp)
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Text(
            text = "What can I help with?",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(Modifier.height(6.dp))

        val subtitle = buildString {
            append(engineSummary.activeLabel)
            if (useVaultContext && totalIndexedFiles > 0) {
                append(" · $totalIndexedFiles docs in $workspaceName")
            } else if (!useVaultContext) {
                append(" · Pure LLM chat")
            }
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2
        )

        if (!engineSummary.hasAnyLlm) {
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                modifier = Modifier
                    .height(38.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenAiSettings)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Configure AI Model",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.inverseOnSurface
                    )
                }
            }
        }

        Spacer(Modifier.height(22.dp))

        CenteredScrollablePillRow(spacing = 6.dp) {
            CHAT_STARTER_PROMPTS.forEach { prompt ->
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .height(34.dp)
                        .clip(CircleShape)
                        .clickable { onPickStarter(prompt) }
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AskEmreChatTurnItem(
    turnIndex: Int,
    turn: VaultQaTurn,
    isLatestTurn: Boolean,
    busyActionKey: String?,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onOpenCitation: (VaultQaCitation) -> Unit,
    onOpenAiSettings: () -> Unit,
    onRunAction: (String, VaultQaTurn, VaultAssistantAction) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // User Message Bubble (high-contrast monochrome right-aligned)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 20.dp,
                    topEnd = 20.dp,
                    bottomStart = 20.dp,
                    bottomEnd = 6.dp
                ),
                color = MaterialTheme.colorScheme.inverseSurface,
                modifier = Modifier.widthIn(max = 296.dp)
            ) {
                SelectionContainer {
                    Text(
                        text = turn.question,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }

        // Assistant Message Card
        Surface(
            shape = RoundedCornerShape(
                topStart = 6.dp,
                topEnd = 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 20.dp
            ),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = turn.answer.engineLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                AskEmreMarkdownContent(text = turn.answer.answerText, selectable = true)

                // Passage-Level Citation Pills when Vault RAG contributed sources
                if (turn.answer.citations.isNotEmpty()) {
                    CenteredScrollablePillRow(
                        spacing = 6.dp,
                        outlinedRow = false
                    ) {
                        turn.answer.citations.forEach { citation ->
                            val section = citation.sectionLabel
                                ?.takeIf { it.isNotBlank() }
                                ?.let { " · $it" }
                                .orEmpty()
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier
                                    .height(28.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = !citation.localPath.isNullOrBlank()) {
                                        onOpenCitation(citation)
                                    }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 10.dp)
                                ) {
                                    Text(
                                        text = "[${citation.index}] ${citation.title.take(22)}$section",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Message Actions Row (Copy, Regenerate, Save Note, Daily Note, Tag Sources)
                val pkmActions = remember(turn) {
                    buildList {
                        addAll(turn.answer.suggestedActions)
                        if (none { it.type == VaultActionType.SAVE_AS_NOTE }) {
                            add(VaultAssistantAction(VaultActionType.SAVE_AS_NOTE, "Save Note"))
                        }
                        if (none { it.type == VaultActionType.APPEND_TO_DAILY }) {
                            add(VaultAssistantAction(VaultActionType.APPEND_TO_DAILY, "Daily Note"))
                        }
                        if (turn.answer.citations.any { !it.localPath.isNullOrBlank() } &&
                            none { it.type == VaultActionType.TAG_CITED_FILES }
                        ) {
                            add(VaultAssistantAction(VaultActionType.TAG_CITED_FILES, "Tag Sources"))
                        }
                    }
                }

                CenteredScrollablePillRow(
                    spacing = 6.dp,
                    outlinedRow = false
                ) {
                    AskEmreMiniActionPill(
                        label = "Copy",
                        icon = Icons.Default.ContentCopy,
                        onClick = onCopy
                    )
                    if (isLatestTurn) {
                        AskEmreMiniActionPill(
                            label = "Retry",
                            icon = Icons.Outlined.Refresh,
                            onClick = onRegenerate
                        )
                    }
                    if (turn.answer.isExtractiveFallback) {
                        AskEmreMiniActionPill(
                            label = "Configure AI",
                            icon = Icons.Outlined.Settings,
                            onClick = onOpenAiSettings
                        )
                    }
                    pkmActions.forEachIndexed { aIdx, action ->
                        val key = "$turnIndex:$aIdx:${action.type.wire}"
                        val busy = busyActionKey == key
                        AskEmreMiniActionPill(
                            label = action.label,
                            isBusy = busy,
                            enabled = busyActionKey == null,
                            onClick = { onRunAction(key, turn, action) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AskEmreStreamingTurnItem(
    question: String,
    streamedText: String,
    statusLabel: String,
    engineLabel: String
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 20.dp,
                    topEnd = 20.dp,
                    bottomStart = 20.dp,
                    bottomEnd = 6.dp
                ),
                color = MaterialTheme.colorScheme.inverseSurface,
                modifier = Modifier.widthIn(max = 296.dp)
            ) {
                Text(
                    text = question,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(
                topStart = 6.dp,
                topEnd = 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 20.dp
            ),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 1.8.dp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (streamedText.isBlank()) statusLabel else engineLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                val visibleStreamed = streamedText.replace(TRAILING_ACTION_FRAGMENT_REGEX, "")
                if (visibleStreamed.isNotEmpty()) {
                    AskEmreMarkdownContent(text = "$visibleStreamed▍", selectable = false)
                }
            }
        }
    }
}

@Composable
private fun AskEmreMiniActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    isBusy: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .height(28.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(11.dp),
                    strokeWidth = 1.5.dp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun AskEmreChatComposer(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isStreaming: Boolean,
    bottomPadding: Dp,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottomPadding)
            .testTag("ask_emre_chat_composer")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 38.dp, max = 128.dp)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (!isStreaming && value.isNotBlank()) onSend()
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.width(8.dp))

            val canSend = value.isNotBlank() && !isStreaming
            Surface(
                shape = CircleShape,
                color = if (isStreaming || canSend) {
                    MaterialTheme.colorScheme.inverseSurface
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .clickable(enabled = isStreaming || canSend) {
                        if (isStreaming) onStop() else onSend()
                    }
                    .testTag("ask_emre_send_or_stop_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isStreaming) Icons.Default.Stop else Icons.Outlined.Send,
                        contentDescription = if (isStreaming) "Stop generating" else "Send message",
                        tint = if (isStreaming || canSend) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

private sealed interface MarkdownBlock {
    data class Code(val language: String, val content: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
}

private fun parseMarkdownBlocks(raw: String): List<MarkdownBlock> {
    val blocks = mutableListOf<MarkdownBlock>()
    val lines = raw.replace("\r\n", "\n").split('\n')
    val paraBuf = StringBuilder()
    var inCode = false
    var codeLang = ""
    val codeBuf = StringBuilder()

    fun flushPara() {
        val text = paraBuf.toString().trimEnd()
        if (text.isNotEmpty()) blocks.add(MarkdownBlock.Paragraph(text))
        paraBuf.clear()
    }

    for (line in lines) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            if (!inCode) {
                flushPara()
                inCode = true
                codeLang = trimmed.removePrefix("```").trim()
                codeBuf.clear()
            } else {
                blocks.add(MarkdownBlock.Code(codeLang, codeBuf.toString().trimEnd()))
                inCode = false
                codeLang = ""
                codeBuf.clear()
            }
        } else if (inCode) {
            codeBuf.appendLine(line)
        } else {
            paraBuf.appendLine(line)
        }
    }
    if (inCode && codeBuf.isNotEmpty()) {
        blocks.add(MarkdownBlock.Code(codeLang, codeBuf.toString().trimEnd()))
    } else {
        flushPara()
    }
    return blocks
}

@Composable
private fun AskEmreMarkdownContent(text: String, selectable: Boolean = false) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val blocks = remember(text) { parseMarkdownBlocks(text) }
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val inlineCodeColor = MaterialTheme.colorScheme.onSurface

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Code -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = codeBg,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = block.language.ifBlank { "code" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Copy",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable {
                                            clipboard.setText(AnnotatedString(block.content))
                                            Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
                                        }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            if (selectable) {
                                SelectionContainer {
                                    Text(
                                        text = block.content,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            lineHeight = 18.sp
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            } else {
                                Text(
                                    text = block.content,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        lineHeight = 18.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
                is MarkdownBlock.Paragraph -> {
                    val styled = remember(block.text, codeBg, inlineCodeColor) {
                        formatInlineMarkdown(block.text, codeBg, inlineCodeColor)
                    }
                    if (selectable) {
                        SelectionContainer {
                            Text(
                                text = styled,
                                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else {
                        Text(
                            text = styled,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

private fun formatInlineMarkdown(
    text: String,
    codeBg: androidx.compose.ui.graphics.Color,
    codeFg: androidx.compose.ui.graphics.Color
): AnnotatedString = buildAnnotatedString {
    val lines = text.split('\n')
    lines.forEachIndexed { lineIdx, rawLine ->
        if (lineIdx > 0) append('\n')
        val trimmed = rawLine.trimStart()
        val isHeading = trimmed.startsWith("### ") || trimmed.startsWith("## ") || trimmed.startsWith("# ")
        val cleanLine = when {
            trimmed.startsWith("### ") -> trimmed.removePrefix("### ")
            trimmed.startsWith("## ") -> trimmed.removePrefix("## ")
            trimmed.startsWith("# ") -> trimmed.removePrefix("# ")
            trimmed.startsWith("- ") -> "• " + trimmed.removePrefix("- ")
            trimmed.startsWith("* ") -> "• " + trimmed.removePrefix("* ")
            else -> rawLine
        }

        val lineStart = length
        var i = 0
        while (i < cleanLine.length) {
            when {
                cleanLine.startsWith("**", i) -> {
                    val end = cleanLine.indexOf("**", i + 2)
                    if (end > i + 2) {
                        val s = length
                        append(cleanLine.substring(i + 2, end))
                        addStyle(SpanStyle(fontWeight = FontWeight.Bold), s, length)
                        i = end + 2
                    } else {
                        append(cleanLine[i])
                        i++
                    }
                }
                cleanLine[i] == '`' -> {
                    val end = cleanLine.indexOf('`', i + 1)
                    if (end > i + 1) {
                        val s = length
                        append(" ${cleanLine.substring(i + 1, end)} ")
                        addStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = codeBg,
                                color = codeFg,
                                fontSize = 13.sp
                            ),
                            s,
                            length
                        )
                        i = end + 1
                    } else {
                        append(cleanLine[i])
                        i++
                    }
                }
                cleanLine[i] == '*' -> {
                    val end = cleanLine.indexOf('*', i + 1)
                    if (end > i + 1) {
                        val s = length
                        append(cleanLine.substring(i + 1, end))
                        addStyle(SpanStyle(fontStyle = FontStyle.Italic), s, length)
                        i = end + 1
                    } else {
                        append(cleanLine[i])
                        i++
                    }
                }
                else -> {
                    append(cleanLine[i])
                    i++
                }
            }
        }
        if (isHeading) {
            addStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp), lineStart, length)
        }
    }
}

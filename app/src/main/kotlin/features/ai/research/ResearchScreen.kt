package com.amresalehin.emre.ai.research

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emre.core.ui.EmreMicIcon
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.core.ui.rememberVoiceInputController
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private data class ResearchLiveState(
    val job: Job? = null,
    val isResearching: Boolean = false,
    val statusLabel: String = "",
    val lastSubmittedQuery: String = "",
    val streamingText: String = "",
    val latestReport: EmreResearchReport? = null,
    val generatedAssetTitle: String = "",
    val generatedAssetPreview: String = "",
    val generatedAssetFile: File? = null,
    val runningAutomationId: String? = null,
    val reloadNonce: Long = 0L
)

private object ResearchLiveSession {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(ResearchLiveState())
    val state: StateFlow<ResearchLiveState> = _state.asStateFlow()
    val current: ResearchLiveState get() = _state.value
    fun update(transform: (ResearchLiveState) -> ResearchLiveState) = _state.update(transform)
}

private data class ResearchPendingImage(
    val uri: Uri,
    val displayName: String
)

private fun resolveResearchImageName(context: Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "Image" } ?: "Image"
}

private fun encodeResearchImageToJpegBase64(context: Context, uri: Uri, maxDim: Int = 1024): Pair<String, String>? {
    return runCatching {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2) {
            sample *= 2
        }
        val decoded = cr.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val scale = minOf(1f, maxDim.toFloat() / maxOf(decoded.width, decoded.height).toFloat())
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true
            ).also { if (it !== decoded) decoded.recycle() }
        } else {
            decoded
        }
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, baos)
        scaled.recycle()
        "image/jpeg" to Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }.getOrNull()
}

internal enum class EmreResearchTab(val label: String) {
    RESEARCH("Research"),
    AGENTS("Agents"),
    MEMORIES("Memories"),
    AUTOMATIONS("Automations")
}

private val RESEARCH_CARD_SHAPE = RoundedCornerShape(18.dp)

@Composable
private fun researchCardBorder(): BorderStroke =
    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

@Composable
fun EmreResearchHubScreen(
    onBack: () -> Unit,
    onOpenAiSettings: () -> Unit = {},
    onOpenLocalFile: (File) -> Unit = {}
) {
    var activeTab by rememberSaveable { mutableStateOf(EmreResearchTab.RESEARCH) }
    var showProviderSettingsDialog by remember { mutableStateOf(false) }
    var newActionNonce by remember { mutableStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        EmreResearchHubContent(
            activeTab = activeTab,
            onSelectTab = { activeTab = it },
            onOpenAiSettings = onOpenAiSettings,
            onOpenLocalFile = onOpenLocalFile,
            showProviderSettingsDialog = showProviderSettingsDialog,
            onOpenProviderSettings = { showProviderSettingsDialog = true },
            onDismissProviderSettingsDialog = { showProviderSettingsDialog = false },
            newActionNonce = newActionNonce,
            onTriggerNewAction = { newActionNonce++ },
            onBack = onBack,
            bottomContentPadding = 20.dp,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
internal fun EmreResearchHubContent(
    activeTab: EmreResearchTab,
    onSelectTab: (EmreResearchTab) -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenLocalFile: (File) -> Unit,
    showProviderSettingsDialog: Boolean,
    onOpenProviderSettings: () -> Unit,
    onDismissProviderSettingsDialog: () -> Unit,
    newActionNonce: Int = 0,
    onTriggerNewAction: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    showSectionPills: Boolean = true,
    composerBottomPadding: Dp = 10.dp,
    bottomContentPadding: Dp = 16.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { ResearchStore.getInstance(context) }

    var agents by remember { mutableStateOf<List<EmreAgentProfile>>(emptyList()) }
    var selectedAgentId by rememberSaveable { mutableStateOf(ResearchStore.AGENT_ID_RESEARCHER) }
    var memories by remember { mutableStateOf<List<EmreMemoryItem>>(emptyList()) }
    var automations by remember { mutableStateOf<List<EmreScheduledAutomation>>(emptyList()) }
    var starterPrompts by remember { mutableStateOf<List<String>>(emptyList()) }

    val appCtx = context.applicationContext
    val liveState by ResearchLiveSession.state.collectAsState()
    var queryText by rememberSaveable { mutableStateOf("") }
    val lastSubmittedQuery = liveState.lastSubmittedQuery
    var filterText by rememberSaveable { mutableStateOf("") }
    var showResearchOptionsDialog by remember { mutableStateOf(false) }
    var pendingImages by remember { mutableStateOf<List<ResearchPendingImage>>(emptyList()) }
    val isResearching = liveState.isResearching

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val added = uris.map { uri ->
                ResearchPendingImage(uri = uri, displayName = resolveResearchImageName(context, uri))
            }
            val merged = (pendingImages + added).distinctBy { it.uri }
            pendingImages = merged
        }
    }
    val statusLabel = liveState.statusLabel
    val streamingText = liveState.streamingText
    val latestReport = liveState.latestReport

    var editingAgent by remember { mutableStateOf<EmreAgentProfile?>(null) }
    var showNewAgentDialog by remember { mutableStateOf(false) }
    var showNewMemoryDialog by remember { mutableStateOf(false) }
    var editingMemory by remember { mutableStateOf<EmreMemoryItem?>(null) }
    var showNewAutomationDialog by remember { mutableStateOf(false) }
    var editingAutomation by remember { mutableStateOf<EmreScheduledAutomation?>(null) }
    val runningAutomationId = liveState.runningAutomationId
    val generatedAssetTitle = liveState.generatedAssetTitle
    val generatedAssetPreview = liveState.generatedAssetPreview
    val generatedAssetFile = liveState.generatedAssetFile

    fun reloadAll() {
        scope.launch(Dispatchers.IO) {
            val loadedAgents = store.listAgents()
            val loadedMemories = store.listMemories()
            val loadedAutos = store.listAutomations()
            val prompts = EmreReflectivePromptEngine.generateStarterPrompts(context)
            withContext(Dispatchers.Main) {
                agents = loadedAgents
                memories = loadedMemories
                automations = loadedAutos
                starterPrompts = prompts
            }
        }
    }

    LaunchedEffect(liveState.reloadNonce) { reloadAll() }

    fun stopResearch() {
        ResearchLiveSession.current.job?.cancel()
        ResearchLiveSession.update { it.copy(job = null, isResearching = false, statusLabel = "") }
    }

    LaunchedEffect(newActionNonce) {
        if (newActionNonce > 0) {
            when (activeTab) {
                EmreResearchTab.AGENTS -> showNewAgentDialog = true
                EmreResearchTab.MEMORIES -> showNewMemoryDialog = true
                EmreResearchTab.AUTOMATIONS -> showNewAutomationDialog = true
                EmreResearchTab.RESEARCH -> {
                    stopResearch()
                    queryText = ""
                    pendingImages = emptyList()
                    ResearchLiveSession.update {
                        it.copy(
                            lastSubmittedQuery = "",
                            streamingText = "",
                            latestReport = null,
                            generatedAssetTitle = "",
                            generatedAssetPreview = "",
                            generatedAssetFile = null
                        )
                    }
                }
            }
        }
    }

    val activeAgent = remember(agents, selectedAgentId) {
        agents.firstOrNull { it.id == selectedAgentId }
            ?: agents.firstOrNull()
            ?: ResearchStore.builtInAgents().first()
    }

    fun launchResearch(prompt: String) {
        val clean = prompt.trim()
        if ((clean.isEmpty() && pendingImages.isEmpty()) || ResearchLiveSession.current.isResearching) return
        val effectivePrompt = clean.ifBlank { "Analyze the attached image." }
        val imagesSnapshot = pendingImages
        val agentSnapshot = activeAgent
        pendingImages = emptyList()
        queryText = ""
        val job = ResearchLiveSession.scope.launch(start = CoroutineStart.LAZY) {
            val selfJob = coroutineContext[Job]
            val encodedImages = withContext(Dispatchers.IO) {
                imagesSnapshot.mapNotNull { encodeResearchImageToJpegBase64(appCtx, it.uri) }
            }
            val report = runCatching {
                EmreDeepResearchEngine.runResearch(
                    context = appCtx,
                    rawQuery = effectivePrompt,
                    agent = agentSnapshot,
                    maxIterations = if (agentSnapshot.deepResearchDefault) 2 else 1,
                    attachedImages = encodedImages,
                    onStatus = { status ->
                        if (ResearchLiveSession.current.job === selfJob) {
                            ResearchLiveSession.update { it.copy(statusLabel = status) }
                        }
                    },
                    onDelta = { delta ->
                        if (ResearchLiveSession.current.job === selfJob) {
                            ResearchLiveSession.update { it.copy(streamingText = it.streamingText + delta) }
                        }
                    }
                )
            }.getOrNull()
            if (ResearchLiveSession.current.job === selfJob) {
                ResearchLiveSession.update {
                    it.copy(
                        isResearching = false,
                        job = null,
                        statusLabel = "",
                        latestReport = report ?: it.latestReport,
                        streamingText = report?.answerMarkdown ?: it.streamingText
                    )
                }
                if (report == null) {
                    Toast.makeText(appCtx, "Research failed", Toast.LENGTH_SHORT).show()
                }
            }
        }
        ResearchLiveSession.update {
            it.copy(
                job = job,
                lastSubmittedQuery = effectivePrompt,
                isResearching = true,
                statusLabel = "Starting…",
                streamingText = "",
                latestReport = null
            )
        }
        job.start()
    }

    fun launchQuickAsset(kind: String) {
        val clean = queryText.trim()
        if (clean.isEmpty() || ResearchLiveSession.current.isResearching) {
            if (clean.isEmpty()) Toast.makeText(appCtx, "Enter a prompt first", Toast.LENGTH_SHORT).show()
            return
        }
        val initialStatus = when (kind) {
            "mermaid" -> "Generating Mermaid diagram…"
            "excalidraw" -> "Generating Excalidraw scene…"
            else -> "Generating image…"
        }
        val job = ResearchLiveSession.scope.launch(start = CoroutineStart.LAZY) {
            val selfJob = coroutineContext[Job]
            when (kind) {
                "mermaid" -> {
                    val res = runCatching {
                        ResearchMediaEngine.generateMermaidDiagram(appCtx, clean)
                    }.getOrNull()
                    if (ResearchLiveSession.current.job === selfJob) {
                        ResearchLiveSession.update {
                            it.copy(
                                isResearching = false,
                                job = null,
                                statusLabel = "",
                                generatedAssetTitle = if (res != null) "Mermaid Diagram" else it.generatedAssetTitle,
                                generatedAssetPreview = if (res != null) "```mermaid\n${res.code}\n```" else it.generatedAssetPreview,
                                generatedAssetFile = res?.savedFile ?: it.generatedAssetFile
                            )
                        }
                        if (res != null) {
                            res.savedFile?.let { Toast.makeText(appCtx, "Saved ${it.name}", Toast.LENGTH_SHORT).show() }
                        } else {
                            Toast.makeText(appCtx, "Diagram generation failed", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                "excalidraw" -> {
                    val res = runCatching {
                        ResearchMediaEngine.generateExcalidrawDiagram(appCtx, clean)
                    }.getOrNull()
                    if (ResearchLiveSession.current.job === selfJob) {
                        ResearchLiveSession.update {
                            it.copy(
                                isResearching = false,
                                job = null,
                                statusLabel = "",
                                generatedAssetTitle = if (res != null) "Excalidraw Scene (.excalidraw)" else it.generatedAssetTitle,
                                generatedAssetPreview = if (res != null) res.code.take(1200) else it.generatedAssetPreview,
                                generatedAssetFile = res?.savedFile ?: it.generatedAssetFile
                            )
                        }
                        if (res != null) {
                            res.savedFile?.let { Toast.makeText(appCtx, "Saved ${it.name}", Toast.LENGTH_SHORT).show() }
                        } else {
                            Toast.makeText(appCtx, "Excalidraw generation failed", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                else -> {
                    val res = runCatching {
                        ResearchMediaEngine.generateImage(appCtx, clean)
                    }.getOrNull()
                    if (ResearchLiveSession.current.job === selfJob) {
                        val ok = res != null && res.errorMessage == null
                        ResearchLiveSession.update {
                            it.copy(
                                isResearching = false,
                                job = null,
                                statusLabel = "",
                                generatedAssetTitle = if (ok) "Generated Image (${res!!.provider})" else it.generatedAssetTitle,
                                generatedAssetPreview = if (ok) (res!!.savedFile?.name ?: res.remoteUrl.orEmpty()) else it.generatedAssetPreview,
                                generatedAssetFile = if (ok) res!!.savedFile else it.generatedAssetFile
                            )
                        }
                        if (ok) {
                            res!!.savedFile?.let { Toast.makeText(appCtx, "Saved ${it.name}", Toast.LENGTH_SHORT).show() }
                        } else {
                            Toast.makeText(
                                appCtx,
                                res?.errorMessage ?: "Image generation failed",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
        }
        ResearchLiveSession.update {
            it.copy(
                job = job,
                isResearching = true,
                generatedAssetTitle = "",
                generatedAssetPreview = "",
                generatedAssetFile = null,
                statusLabel = initialStatus
            )
        }
        job.start()
    }

    val isResearchTab = activeTab == EmreResearchTab.RESEARCH
    val activeInputValue = if (isResearchTab) queryText else filterText
    val voiceInput = rememberVoiceInputController(
        onPartialResult = { partial ->
            if (isResearchTab) queryText = partial else filterText = partial
        },
        onFinalResult = { finalText ->
            if (isResearchTab) {
                queryText = finalText
                if (finalText.isNotBlank()) launchResearch(finalText)
            } else {
                filterText = finalText
            }
        },
        onError = {}
    )

    Column(modifier = modifier.fillMaxSize()) {
        if (showSectionPills) {
            // Standalone screen keeps top back/search bar and section pills
            ResearchSearchBarCapsule(
                value = activeInputValue,
                onValueChange = { updated ->
                    if (isResearchTab) queryText = updated else filterText = updated
                },
                placeholder = when {
                    voiceInput.isListening -> "Listening…"
                    voiceInput.isTranscribing -> "Transcribing…"
                    activeTab == EmreResearchTab.RESEARCH -> "Research anything…"
                    activeTab == EmreResearchTab.AGENTS -> "Search agents…"
                    activeTab == EmreResearchTab.MEMORIES -> "Search memories…"
                    else -> "Search automations…"
                },
                isResearchTab = isResearchTab,
                isResearching = isResearching,
                isListening = voiceInput.isListening,
                isTranscribing = voiceInput.isTranscribing,
                onBack = onBack,
                onClear = {
                    if (isResearchTab) queryText = "" else filterText = ""
                },
                onToggleVoice = voiceInput.toggleListening,
                onSubmit = {
                    voiceInput.stopListening()
                    if (isResearchTab) launchResearch(queryText)
                },
                onOpenProviderSettings = if (onBack != null && isResearchTab) onOpenProviderSettings else null,
                onOpenAiSettings = if (onBack != null && isResearchTab) onOpenAiSettings else null,
                onAddItem = if (onBack != null && !isResearchTab) onTriggerNewAction else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )

            FileToolScrollableChoicePillRow(
                options = EmreResearchTab.entries,
                selectedOption = activeTab,
                labelFor = { it.label },
                onSelect = onSelectTab,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp)
                    .testTag("emre_research_section_pills")
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when (activeTab) {
                EmreResearchTab.RESEARCH -> ResearchTabContent(
                    activeAgent = activeAgent,
                    lastSubmittedQuery = lastSubmittedQuery,
                    isResearching = isResearching,
                    statusLabel = statusLabel,
                    streamingText = streamingText,
                    report = latestReport,
                    starterPrompts = starterPrompts,
                    onRunResearch = ::launchResearch,
                    onCopyReport = { text ->
                        clipboard.setText(AnnotatedString(text))
                        Toast.makeText(context, "Copied response", Toast.LENGTH_SHORT).show()
                    },
                    generatedAssetTitle = generatedAssetTitle,
                    generatedAssetPreview = generatedAssetPreview,
                    generatedAssetFile = generatedAssetFile,
                    onSaveToVault = { report ->
                        scope.launch(Dispatchers.IO) {
                            val file = EmreDeepResearchEngine.saveReportToVault(context, report)
                            withContext(Dispatchers.Main) {
                                if (file != null) {
                                    Toast.makeText(context, "Saved to ${file.name}", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "Could not save report", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    onOpenLocalFile = onOpenLocalFile,
                    bottomContentPadding = bottomContentPadding
                )

                EmreResearchTab.AGENTS -> AgentsTabContent(
                    agents = agents,
                    filterQuery = filterText,
                    selectedAgentId = selectedAgentId,
                    onSelectAgent = {
                        selectedAgentId = it.id
                        onSelectTab(EmreResearchTab.RESEARCH)
                    },
                    onEditAgent = { editingAgent = it },
                    onDeleteAgent = { agent ->
                        scope.launch(Dispatchers.IO) {
                            store.deleteAgent(agent.id)
                            reloadAll()
                        }
                    },
                    bottomContentPadding = bottomContentPadding
                )

                EmreResearchTab.MEMORIES -> MemoriesTabContent(
                    memories = memories,
                    filterQuery = filterText,
                    onTogglePin = { item ->
                        scope.launch(Dispatchers.IO) {
                            store.updateMemory(item.copy(pinned = !item.pinned))
                            reloadAll()
                        }
                    },
                    onEdit = { editingMemory = it },
                    onDelete = { item ->
                        scope.launch(Dispatchers.IO) {
                            store.deleteMemory(item.id)
                            reloadAll()
                        }
                    },
                    bottomContentPadding = bottomContentPadding
                )

                EmreResearchTab.AUTOMATIONS -> AutomationsTabContent(
                    automations = automations,
                    filterQuery = filterText,
                    runningAutomationId = runningAutomationId,
                    onToggleEnabled = { auto, enabled ->
                        scope.launch(Dispatchers.IO) {
                            store.saveAutomation(auto.copy(enabled = enabled))
                            EmreAutomationScheduler.syncSchedule(context)
                            reloadAll()
                        }
                    },
                    onRunNow = { auto ->
                        if (ResearchLiveSession.current.runningAutomationId == null) {
                            ResearchLiveSession.update { it.copy(runningAutomationId = auto.id) }
                            ResearchLiveSession.scope.launch(Dispatchers.IO) {
                                try {
                                    EmreAutomationScheduler.runAutomationNow(appCtx, auto)
                                } finally {
                                    ResearchLiveSession.update {
                                        it.copy(runningAutomationId = null, reloadNonce = it.reloadNonce + 1L)
                                    }
                                }
                            }
                        }
                    },
                    onEdit = { editingAutomation = it },
                    onDelete = { auto ->
                        scope.launch(Dispatchers.IO) {
                            store.deleteAutomation(auto.id)
                            EmreAutomationScheduler.syncSchedule(context)
                            reloadAll()
                        }
                    },
                    onOpenFile = onOpenLocalFile,
                    bottomContentPadding = bottomContentPadding
                )
            }
        }

        if (!showSectionPills) {
            if (isResearchTab && pendingImages.isNotEmpty()) {
                CenteredScrollablePillRow(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    spacing = 6.dp,
                    outlinedRow = false
                ) {
                    pendingImages.forEach { img ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = researchCardBorder(),
                            modifier = Modifier
                                .height(30.dp)
                                .clip(CircleShape)
                                .clickable { pendingImages = pendingImages.filterNot { it.uri == img.uri } }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Image,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = img.displayName.take(18),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Remove image",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
            }

            ResearchBottomComposer(
                value = activeInputValue,
                onValueChange = { updated ->
                    if (isResearchTab) queryText = updated else filterText = updated
                },
                placeholder = when {
                    voiceInput.isListening -> "Listening…"
                    voiceInput.isTranscribing -> "Transcribing…"
                    activeTab == EmreResearchTab.RESEARCH -> "Research anything…"
                    activeTab == EmreResearchTab.AGENTS -> "Search agents…"
                    activeTab == EmreResearchTab.MEMORIES -> "Search memories…"
                    else -> "Search automations…"
                },
                isResearchTab = isResearchTab,
                hasAttachments = isResearchTab && pendingImages.isNotEmpty(),
                isResearching = isResearching,
                isListening = voiceInput.isListening,
                isTranscribing = voiceInput.isTranscribing,
                bottomPadding = composerBottomPadding,
                onAttachImage = { imagePicker.launch(arrayOf("image/*")) },
                onOpenOptions = { showResearchOptionsDialog = true },
                onClear = {
                    if (isResearchTab) queryText = "" else filterText = ""
                },
                onToggleVoice = voiceInput.toggleListening,
                onSubmit = {
                    voiceInput.stopListening()
                    if (isResearchTab) launchResearch(queryText)
                },
                onStop = ::stopResearch
            )
        }
    }

    if (showResearchOptionsDialog) {
        ResearchOptionsDialog(
            agents = agents,
            activeAgent = activeAgent,
            onSelectAgent = { selectedAgentId = it.id },
            onInsertFilterToken = { token ->
                val sep = if (queryText.isBlank() || queryText.endsWith(" ")) "" else " "
                queryText = "$queryText$sep$token "
                showResearchOptionsDialog = false
            },
            onGenerateAsset = { kind ->
                showResearchOptionsDialog = false
                launchQuickAsset(kind)
            },
            onDismiss = { showResearchOptionsDialog = false }
        )
    }

    if (showNewAgentDialog || editingAgent != null) {
        AgentEditorDialog(
            initial = editingAgent,
            onDismiss = {
                showNewAgentDialog = false
                editingAgent = null
            },
            onSave = { profile ->
                scope.launch(Dispatchers.IO) {
                    store.saveAgent(profile)
                    withContext(Dispatchers.Main) {
                        showNewAgentDialog = false
                        editingAgent = null
                    }
                    reloadAll()
                }
            }
        )
    }

    if (showNewMemoryDialog || editingMemory != null) {
        MemoryEditorDialog(
            initial = editingMemory,
            onDismiss = {
                showNewMemoryDialog = false
                editingMemory = null
            },
            onSave = { content, category, pinned ->
                scope.launch(Dispatchers.IO) {
                    val existing = editingMemory
                    if (existing != null) {
                        store.updateMemory(existing.copy(content = content, category = category, pinned = pinned))
                    } else {
                        store.saveMemory(content = content, category = category, pinned = pinned)
                    }
                    withContext(Dispatchers.Main) {
                        showNewMemoryDialog = false
                        editingMemory = null
                    }
                    reloadAll()
                }
            }
        )
    }

    if (showNewAutomationDialog || editingAutomation != null) {
        AutomationEditorDialog(
            initial = editingAutomation,
            agents = agents,
            onDismiss = {
                showNewAutomationDialog = false
                editingAutomation = null
            },
            onSave = { auto ->
                scope.launch(Dispatchers.IO) {
                    store.saveAutomation(auto)
                    EmreAutomationScheduler.syncSchedule(context)
                    withContext(Dispatchers.Main) {
                        showNewAutomationDialog = false
                        editingAutomation = null
                    }
                    reloadAll()
                }
            }
        )
    }

    if (showProviderSettingsDialog) {
        ProviderSettingsDialog(
            initialSearch = remember { EmreWebSearchSettings.load(context) },
            initialImage = remember { EmreImageGenSettings.load(context) },
            onDismiss = onDismissProviderSettingsDialog,
            onSave = { searchCfg, imageCfg ->
                EmreWebSearchSettings.save(context, searchCfg)
                EmreImageGenSettings.save(context, imageCfg)
                onDismissProviderSettingsDialog()
                Toast.makeText(
                    context,
                    "Search: ${searchCfg.provider.label} · Image: ${imageCfg.provider.label}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }
}

@Composable
private fun ResearchSearchBarCapsule(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isResearchTab: Boolean,
    isResearching: Boolean,
    isListening: Boolean,
    isTranscribing: Boolean,
    onBack: (() -> Unit)?,
    onClear: () -> Unit,
    onToggleVoice: () -> Unit,
    onSubmit: () -> Unit,
    onOpenProviderSettings: (() -> Unit)?,
    onOpenAiSettings: (() -> Unit)?,
    onAddItem: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = modifier
            .height(52.dp)
            .testTag("emre_research_search_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack != null) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else {
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
            }

            Box(
                modifier = Modifier.weight(1f),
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
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = KeyboardOptions(
                        imeAction = if (isResearchTab) ImeAction.Send else ImeAction.Search
                    ),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (isResearchTab && value.isNotBlank() && !isResearching) onSubmit()
                        },
                        onSearch = {
                            if (isResearchTab && value.isNotBlank() && !isResearching) onSubmit()
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (value.isNotEmpty() && !isResearching) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            IconButton(
                onClick = onToggleVoice,
                enabled = !isResearching && !isTranscribing,
                modifier = Modifier.size(36.dp)
            ) {
                if (isTranscribing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                } else {
                    Icon(
                        imageVector = EmreMicIcon,
                        contentDescription = if (isListening) "Stop voice input" else "Voice input",
                        tint = if (isListening) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            if (onOpenProviderSettings != null) {
                IconButton(
                    onClick = onOpenProviderSettings,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "Search & Image Providers",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            if (onOpenAiSettings != null) {
                IconButton(
                    onClick = onOpenAiSettings,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "AI Settings",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            if (onAddItem != null) {
                IconButton(
                    onClick = onAddItem,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = "Add",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (isResearchTab) {
                Spacer(Modifier.width(2.dp))
                val canRun = value.isNotBlank() && !isResearching
                Surface(
                    shape = CircleShape,
                    color = if (canRun || isResearching) {
                        MaterialTheme.colorScheme.inverseSurface
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canRun) { onSubmit() }
                        .testTag("emre_research_submit_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isResearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.inverseOnSurface
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Send,
                                contentDescription = "Run research",
                                tint = if (canRun) {
                                    MaterialTheme.colorScheme.inverseOnSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResearchChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.inverseSurface
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.inverseOnSurface
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp).basicMarquee(iterations = Int.MAX_VALUE)
        )
    }
}

@Composable
private fun ResearchBottomComposer(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isResearchTab: Boolean,
    hasAttachments: Boolean = false,
    isResearching: Boolean,
    isListening: Boolean,
    isTranscribing: Boolean,
    bottomPadding: Dp,
    onAttachImage: () -> Unit = {},
    onOpenOptions: () -> Unit,
    onClear: () -> Unit,
    onToggleVoice: () -> Unit,
    onSubmit: () -> Unit,
    onStop: () -> Unit = {}
) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottomPadding)
            .testTag("emre_research_search_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            if (isResearchTab) {
                IconButton(
                    onClick = onAttachImage,
                    enabled = !isResearching,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Image,
                        contentDescription = "Attach image",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onOpenOptions,
                    enabled = !isResearching,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "Research options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
            } else {
                Box(
                    modifier = Modifier.size(38.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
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
                    maxLines = if (isResearchTab) 5 else 1,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = KeyboardOptions(
                        imeAction = if (isResearchTab) ImeAction.Send else ImeAction.Search
                    ),
                    keyboardActions = KeyboardActions(
                        onSend = { if (isResearchTab && value.isNotBlank() && !isResearching) onSubmit() },
                        onSearch = { if (isResearchTab && value.isNotBlank() && !isResearching) onSubmit() }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (!isResearchTab && value.isNotEmpty()) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(Modifier.width(4.dp))

            IconButton(
                onClick = onToggleVoice,
                enabled = !isResearching && !isTranscribing,
                modifier = Modifier.size(38.dp)
            ) {
                if (isTranscribing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                } else {
                    Icon(
                        imageVector = EmreMicIcon,
                        contentDescription = if (isListening) "Stop voice input" else "Voice input",
                        tint = if (isListening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (isResearchTab) {
                Spacer(Modifier.width(4.dp))
                val canRun = (value.isNotBlank() || hasAttachments) && !isResearching
                Surface(
                    shape = CircleShape,
                    color = if (canRun || isResearching) {
                        MaterialTheme.colorScheme.inverseSurface
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canRun || isResearching) {
                            if (isResearching) onStop() else onSubmit()
                        }
                        .testTag("emre_research_submit_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isResearching) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Stop research",
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Send,
                                contentDescription = "Run research",
                                tint = if (canRun) {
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
    }
}

@Composable
private fun ResearchOptionsDialog(
    agents: List<EmreAgentProfile>,
    activeAgent: EmreAgentProfile,
    onSelectAgent: (EmreAgentProfile) -> Unit,
    onInsertFilterToken: (String) -> Unit,
    onGenerateAsset: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Research Options",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (agents.isNotEmpty()) {
                    Text(
                        text = "Agent",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FileToolScrollableChoicePillRow(
                        options = agents,
                        selectedOption = activeAgent,
                        labelFor = { it.name },
                        onSelect = onSelectAgent
                    )
                }

                Text(
                    text = "Filters",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                CenteredScrollablePillRow(
                    spacing = 8.dp,
                    outlinedRow = false
                ) {
                    listOf(
                        "dt>=\"last week\"",
                        "file:\"*.md\"",
                        "file:\"*.org\"",
                        "+\"exact\"",
                        "-\"exclude\""
                    ).forEach { token ->
                        ResearchChoicePill(
                            label = token,
                            selected = false,
                            onClick = { onInsertFilterToken(token) }
                        )
                    }
                }

                Text(
                    text = "Generate",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                CenteredScrollablePillRow(
                    spacing = 8.dp,
                    outlinedRow = false
                ) {
                    ResearchChoicePill(
                        label = "Mermaid",
                        selected = false,
                        onClick = { onGenerateAsset("mermaid") }
                    )
                    ResearchChoicePill(
                        label = "Excalidraw",
                        selected = false,
                        onClick = { onGenerateAsset("excalidraw") }
                    )
                    ResearchChoicePill(
                        label = "Image",
                        selected = false,
                        onClick = { onGenerateAsset("image") }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

@Composable
private fun ResearchTabContent(
    activeAgent: EmreAgentProfile,
    lastSubmittedQuery: String,
    isResearching: Boolean,
    statusLabel: String,
    streamingText: String,
    report: EmreResearchReport?,
    starterPrompts: List<String>,
    onRunResearch: (String) -> Unit,
    onCopyReport: (String) -> Unit,
    generatedAssetTitle: String,
    generatedAssetPreview: String,
    generatedAssetFile: File?,
    onSaveToVault: (EmreResearchReport) -> Unit,
    onOpenLocalFile: (File) -> Unit,
    bottomContentPadding: Dp
) {
    val isEmptyCanvas = lastSubmittedQuery.isBlank() &&
        !isResearching &&
        streamingText.isBlank() &&
        generatedAssetTitle.isBlank()

    if (isEmptyCanvas) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = researchCardBorder(),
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
                text = "What do you want to research?",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(6.dp))

            Text(
                text = activeAgent.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )

            if (starterPrompts.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    starterPrompts.take(3).forEach { prompt ->
                        Surface(
                            onClick = { onRunResearch(prompt) },
                            shape = RESEARCH_CARD_SHAPE,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = researchCardBorder(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = prompt,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 8.dp,
            bottom = bottomContentPadding
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (lastSubmittedQuery.isNotBlank()) {
            item(key = "research_user_bubble") {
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
                        modifier = Modifier.widthIn(max = 300.dp)
                    ) {
                        Text(
                            text = lastSubmittedQuery,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
                        )
                    }
                }
            }
        }

        if (isResearching && streamingText.isBlank() && statusLabel.isNotBlank()) {
            item(key = "research_status_card") {
                Surface(
                    shape = RESEARCH_CARD_SHAPE,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = researchCardBorder(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (streamingText.isNotBlank()) {
            item(key = "research_response_card") {
                Surface(
                    shape = RESEARCH_CARD_SHAPE,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = researchCardBorder(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (report != null) {
                                    "${report.agentName} · ${report.citations.size} sources"
                                } else {
                                    activeAgent.name
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        SelectionContainer {
                            Text(
                                text = streamingText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        if (report != null && report.citations.isNotEmpty()) {
                            CenteredScrollablePillRow(
                                spacing = 8.dp,
                                outlinedRow = false
                            ) {
                                report.citations.forEach { citation ->
                                    ResearchChoicePill(
                                        label = "[${citation.index}] ${citation.title.take(26)}",
                                        selected = false,
                                        onClick = {
                                            citation.localPath?.let { p ->
                                                val file = File(p)
                                                if (file.exists()) onOpenLocalFile(file)
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                onClick = { onCopyReport(streamingText) },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Copy",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            if (report != null) {
                                ResearchChoicePill(
                                    label = "Save",
                                    selected = false,
                                    onClick = { onSaveToVault(report) }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (generatedAssetTitle.isNotBlank()) {
            item(key = "research_generated_asset") {
                Surface(
                    shape = RESEARCH_CARD_SHAPE,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = researchCardBorder(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = generatedAssetTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (generatedAssetFile != null) {
                                ResearchChoicePill(
                                    label = "Open",
                                    selected = true,
                                    onClick = { onOpenLocalFile(generatedAssetFile) }
                                )
                            }
                        }
                        if (generatedAssetPreview.isNotBlank()) {
                            SelectionContainer {
                                Text(
                                    text = generatedAssetPreview,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        val followUps = report?.followUpQuestions.orEmpty()
        if (!isResearching && followUps.isNotEmpty()) {
            items(followUps) { prompt ->
                Surface(
                    onClick = { onRunResearch(prompt) },
                    shape = RESEARCH_CARD_SHAPE,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = researchCardBorder(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentsTabContent(
    agents: List<EmreAgentProfile>,
    filterQuery: String,
    selectedAgentId: String,
    onSelectAgent: (EmreAgentProfile) -> Unit,
    onEditAgent: (EmreAgentProfile) -> Unit,
    onDeleteAgent: (EmreAgentProfile) -> Unit,
    bottomContentPadding: Dp
) {
    val filtered = remember(agents, filterQuery) {
        val q = filterQuery.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) agents else agents.filter {
            it.name.lowercase(Locale.ROOT).contains(q) ||
                it.description.lowercase(Locale.ROOT).contains(q)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 4.dp,
            bottom = bottomContentPadding
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (filtered.isEmpty()) {
            item {
                Surface(
                    shape = RESEARCH_CARD_SHAPE,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = researchCardBorder(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (filterQuery.isBlank()) "No agents yet" else "No matching agents",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp, horizontal = 16.dp)
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { agent ->
                Surface(
                    onClick = { onSelectAgent(agent) },
                    shape = RESEARCH_CARD_SHAPE,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        width = if (agent.id == selectedAgentId) 1.5.dp else 1.dp,
                        color = if (agent.id == selectedAgentId) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = agent.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE),
                                maxLines = 1,
                                softWrap = false
                            )
                            IconButton(onClick = { onEditAgent(agent) }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Edit agent", modifier = Modifier.size(18.dp))
                            }
                            if (!agent.isBuiltIn) {
                                IconButton(onClick = { onDeleteAgent(agent) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete agent", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        if (agent.description.isNotBlank()) {
                            Text(
                                text = agent.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (agent.enabledCapabilities.isNotEmpty()) {
                            CenteredScrollablePillRow(
                                spacing = 6.dp,
                                outlinedRow = false
                            ) {
                                agent.enabledCapabilities.forEach { cap ->
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                                    ) {
                                        Text(
                                            text = cap.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoriesTabContent(
    memories: List<EmreMemoryItem>,
    filterQuery: String,
    onTogglePin: (EmreMemoryItem) -> Unit,
    onEdit: (EmreMemoryItem) -> Unit,
    onDelete: (EmreMemoryItem) -> Unit,
    bottomContentPadding: Dp
) {
    val filtered = remember(memories, filterQuery) {
        val q = filterQuery.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) memories else memories.filter {
            it.content.lowercase(Locale.ROOT).contains(q) || it.category.lowercase(Locale.ROOT).contains(q)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 4.dp,
            bottom = bottomContentPadding
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (filtered.isEmpty()) {
            item {
                Surface(
                    shape = RESEARCH_CARD_SHAPE,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = researchCardBorder(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (filterQuery.isBlank()) "No saved memories yet" else "No matching memories",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp, horizontal = 16.dp)
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { item ->
                Surface(
                    shape = RESEARCH_CARD_SHAPE,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = researchCardBorder(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ResearchChoicePill(
                                label = if (item.pinned) "${item.category} · Pinned" else item.category,
                                selected = item.pinned,
                                onClick = { onTogglePin(item) }
                            )
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { onEdit(item) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Edit memory", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onDelete(item) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete memory", modifier = Modifier.size(18.dp))
                            }
                        }
                        Text(text = item.content, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun AutomationsTabContent(
    automations: List<EmreScheduledAutomation>,
    filterQuery: String,
    runningAutomationId: String?,
    onToggleEnabled: (EmreScheduledAutomation, Boolean) -> Unit,
    onRunNow: (EmreScheduledAutomation) -> Unit,
    onEdit: (EmreScheduledAutomation) -> Unit,
    onDelete: (EmreScheduledAutomation) -> Unit,
    onOpenFile: (File) -> Unit,
    bottomContentPadding: Dp
) {
    val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
    val filtered = remember(automations, filterQuery) {
        val q = filterQuery.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) automations else automations.filter {
            it.title.lowercase(Locale.ROOT).contains(q) || it.prompt.lowercase(Locale.ROOT).contains(q)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 4.dp,
            bottom = bottomContentPadding
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (filtered.isEmpty()) {
            item {
                Surface(
                    shape = RESEARCH_CARD_SHAPE,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = researchCardBorder(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (filterQuery.isBlank()) "No scheduled automations yet" else "No matching automations",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp, horizontal = 16.dp)
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { auto ->
                Surface(
                    shape = RESEARCH_CARD_SHAPE,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = researchCardBorder(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = auto.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.Schedule,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = EmreCronEngine.describe(auto.cronExpression),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = auto.enabled,
                                onCheckedChange = { onToggleEnabled(auto, it) }
                            )
                        }

                        Text(
                            text = auto.prompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (auto.lastRunAtMillis != null) {
                            Text(
                                text = "Last run ${dateFmt.format(Date(auto.lastRunAtMillis))} · ${auto.lastRunStatus.orEmpty()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ResearchChoicePill(
                                label = if (runningAutomationId == auto.id) "Running…" else "Run now",
                                selected = false,
                                onClick = { onRunNow(auto) }
                            )
                            auto.lastSavedPath?.let { path ->
                                val f = File(path)
                                if (f.exists()) {
                                    ResearchChoicePill(
                                        label = "Open report",
                                        selected = false,
                                        onClick = { onOpenFile(f) }
                                    )
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { onEdit(auto) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Edit automation", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onDelete(auto) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete automation", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentEditorDialog(
    initial: EmreAgentProfile?,
    onDismiss: () -> Unit,
    onSave: (EmreAgentProfile) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var description by remember { mutableStateOf(initial?.description ?: "") }
    var persona by remember { mutableStateOf(initial?.persona ?: "") }
    var capabilities by remember {
        mutableStateOf(initial?.enabledCapabilities ?: EmreAgentToolCapability.entries.toSet())
    }
    var deepResearch by remember { mutableStateOf(initial?.deepResearchDefault ?: false) }
    var useMemories by remember { mutableStateOf(initial?.useMemories ?: true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(if (initial == null) "New Assistant" else "Edit Assistant") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EmreTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Short description") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = persona,
                    onValueChange = { persona = it },
                    label = { Text("System instructions") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                CenteredScrollablePillRow(
                    spacing = 6.dp,
                    outlinedRow = false
                ) {
                    EmreAgentToolCapability.entries.forEach { cap ->
                        val selected = cap in capabilities
                        ResearchChoicePill(
                            label = cap.label,
                            selected = selected,
                            onClick = {
                                capabilities = if (selected) capabilities - cap else capabilities + cap
                            }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Deep research", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = deepResearch, onCheckedChange = { deepResearch = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Use memories", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = useMemories, onCheckedChange = { useMemories = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && persona.isNotBlank(),
                onClick = {
                    onSave(
                        (initial ?: EmreAgentProfile(id = "", name = "", description = "", persona = "")).copy(
                            name = name.trim(),
                            description = description.trim(),
                            persona = persona.trim(),
                            enabledCapabilities = capabilities,
                            deepResearchDefault = deepResearch,
                            useMemories = useMemories
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun MemoryEditorDialog(
    initial: EmreMemoryItem?,
    onDismiss: () -> Unit,
    onSave: (content: String, category: String, pinned: Boolean) -> Unit
) {
    var content by remember { mutableStateOf(initial?.content ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: EmreMemoryItem.CATEGORY_GENERAL) }
    var pinned by remember { mutableStateOf(initial?.pinned ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(if (initial == null) "Add Memory" else "Edit Memory") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EmreTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Memory fact or preference") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                FileToolScrollableChoicePillRow(
                    options = EmreMemoryItem.ALL_CATEGORIES,
                    selectedOption = category,
                    labelFor = { it },
                    onSelect = { category = it }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Pinned", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = pinned, onCheckedChange = { pinned = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = content.isNotBlank(),
                onClick = { onSave(content.trim(), category, pinned) }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun AutomationEditorDialog(
    initial: EmreScheduledAutomation?,
    agents: List<EmreAgentProfile>,
    onDismiss: () -> Unit,
    onSave: (EmreScheduledAutomation) -> Unit
) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var prompt by remember { mutableStateOf(initial?.prompt ?: "") }
    var cron by remember { mutableStateOf(initial?.cronExpression ?: AutomationSchedulePreset.DAILY_MORNING.cron) }
    var agentId by remember { mutableStateOf(initial?.agentId ?: ResearchStore.AGENT_ID_RESEARCHER) }
    var saveToVault by remember { mutableStateOf(initial?.saveToVault ?: true) }
    val cronValid = remember(cron) { EmreCronEngine.isValid(cron) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(if (initial == null) "New Automation" else "Edit Automation") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EmreTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("Prompt") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                FileToolScrollableChoicePillRow(
                    options = AutomationSchedulePreset.entries,
                    selectedOption = AutomationSchedulePreset.entries.firstOrNull {
                        EmreCronEngine.normalize(cron) == it.cron
                    },
                    labelFor = { it.label },
                    onSelect = { cron = it.cron }
                )
                EmreTextField(
                    value = cron,
                    onValueChange = { cron = it },
                    label = { Text("Cron (min hour dom mon dow)") },
                    isError = !cronValid,
                    supportingText = {
                        Text(if (cronValid) EmreCronEngine.describe(cron) else "Invalid or sub-hourly cron")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (agents.isNotEmpty()) {
                    FileToolScrollableChoicePillRow(
                        options = agents,
                        selectedOption = agents.firstOrNull { it.id == agentId },
                        labelFor = { it.name },
                        onSelect = { agentId = it.id }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Save report", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = saveToVault, onCheckedChange = { saveToVault = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = prompt.isNotBlank() && cronValid,
                onClick = {
                    onSave(
                        (initial ?: EmreScheduledAutomation(id = "", title = "", prompt = "")).copy(
                            title = title.trim().ifBlank { prompt.trim().take(40) },
                            prompt = prompt.trim(),
                            cronExpression = EmreCronEngine.normalize(cron),
                            agentId = agentId,
                            saveToVault = saveToVault
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ProviderSettingsDialog(
    initialSearch: EmreWebSearchConfig,
    initialImage: EmreImageGenConfig,
    onDismiss: () -> Unit,
    onSave: (EmreWebSearchConfig, EmreImageGenConfig) -> Unit
) {
    var searchProvider by remember { mutableStateOf(initialSearch.provider) }
    var searchBaseUrl by remember { mutableStateOf(initialSearch.baseUrl) }
    var searchApiKey by remember { mutableStateOf(initialSearch.apiKey) }
    var googleCx by remember { mutableStateOf(initialSearch.googleSearchEngineId) }

    var imageProvider by remember { mutableStateOf(initialImage.provider) }
    var imageBaseUrl by remember { mutableStateOf(initialImage.baseUrl) }
    var imageApiKey by remember { mutableStateOf(initialImage.apiKey) }
    var imageModel by remember { mutableStateOf(initialImage.model) }
    var imageSize by remember { mutableStateOf(initialImage.size) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Search & Image Providers") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Web Search", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FileToolScrollableChoicePillRow(
                    options = EmreWebSearchProvider.entries,
                    selectedOption = searchProvider,
                    labelFor = { it.label },
                    onSelect = { searchProvider = it }
                )
                if (searchProvider != EmreWebSearchProvider.DUCKDUCKGO) {
                    EmreTextField(
                        value = searchBaseUrl,
                        onValueChange = { searchBaseUrl = it },
                        placeholder = {
                            Text(
                                searchProvider.defaultBaseUrl.ifBlank { "https://searx.example.org" }
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchProvider in setOf(
                        EmreWebSearchProvider.EXA,
                        EmreWebSearchProvider.FIRECRAWL,
                        EmreWebSearchProvider.SERPER,
                        EmreWebSearchProvider.GOOGLE_CSE
                    )
                ) {
                    EmreTextField(
                        value = searchApiKey,
                        onValueChange = { searchApiKey = it },
                        placeholder = { Text("${searchProvider.label} API Key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchProvider == EmreWebSearchProvider.GOOGLE_CSE) {
                    EmreTextField(
                        value = googleCx,
                        onValueChange = { googleCx = it },
                        placeholder = { Text("Google Search Engine ID (cx)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(Modifier.height(4.dp))
                Text("Image Generation", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FileToolScrollableChoicePillRow(
                    options = EmreImageGenProvider.entries,
                    selectedOption = imageProvider,
                    labelFor = { it.label },
                    onSelect = { imageProvider = it }
                )
                EmreTextField(
                    value = imageBaseUrl,
                    onValueChange = { imageBaseUrl = it },
                    placeholder = { Text(imageProvider.defaultBaseUrl) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = imageApiKey,
                    onValueChange = { imageApiKey = it },
                    placeholder = { Text("${imageProvider.label} API Key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = imageModel,
                    onValueChange = { imageModel = it },
                    placeholder = { Text("Model (${imageProvider.defaultModel})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = imageSize,
                    onValueChange = { imageSize = it },
                    placeholder = { Text("Size (e.g. 1024x1024)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        EmreWebSearchConfig(
                            provider = searchProvider,
                            baseUrl = searchBaseUrl,
                            apiKey = searchApiKey,
                            googleSearchEngineId = googleCx
                        ),
                        EmreImageGenConfig(
                            provider = imageProvider,
                            baseUrl = imageBaseUrl,
                            apiKey = imageApiKey,
                            model = imageModel,
                            size = imageSize
                        )
                    )
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

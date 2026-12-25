package com.amresalehin.emregallery.intelligence.research

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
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
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.core.ui.EmreTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class EmreResearchTab(val label: String) {
    RESEARCH("Research"),
    AGENTS("Agents"),
    MEMORIES("Memories"),
    AUTOMATIONS("Automations")
}

@Composable
fun EmreResearchHubScreen(
    onBack: () -> Unit,
    onOpenAiSettings: () -> Unit = {},
    onOpenLocalFile: (File) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { EmreKhojStore.getInstance(context) }

    var activeTab by rememberSaveable { mutableStateOf(EmreResearchTab.RESEARCH) }
    var agents by remember { mutableStateOf<List<EmreAgentProfile>>(emptyList()) }
    var selectedAgentId by rememberSaveable { mutableStateOf(EmreKhojStore.AGENT_ID_RESEARCHER) }
    var memories by remember { mutableStateOf<List<EmreMemoryItem>>(emptyList()) }
    var automations by remember { mutableStateOf<List<EmreScheduledAutomation>>(emptyList()) }
    var starterPrompts by remember { mutableStateOf<List<String>>(emptyList()) }

    var queryText by rememberSaveable { mutableStateOf("") }
    var isResearching by remember { mutableStateOf(false) }
    var statusLabel by remember { mutableStateOf("") }
    var streamingText by remember { mutableStateOf("") }
    var latestReport by remember { mutableStateOf<EmreResearchReport?>(null) }

    var editingAgent by remember { mutableStateOf<EmreAgentProfile?>(null) }
    var showNewAgentDialog by remember { mutableStateOf(false) }
    var showNewMemoryDialog by remember { mutableStateOf(false) }
    var editingMemory by remember { mutableStateOf<EmreMemoryItem?>(null) }
    var showNewAutomationDialog by remember { mutableStateOf(false) }
    var editingAutomation by remember { mutableStateOf<EmreScheduledAutomation?>(null) }
    var runningAutomationId by remember { mutableStateOf<String?>(null) }
    var showProviderSettingsDialog by remember { mutableStateOf(false) }
    var generatedAssetTitle by remember { mutableStateOf("") }
    var generatedAssetPreview by remember { mutableStateOf("") }
    var generatedAssetFile by remember { mutableStateOf<File?>(null) }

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

    LaunchedEffect(Unit) { reloadAll() }

    val activeAgent = remember(agents, selectedAgentId) {
        agents.firstOrNull { it.id == selectedAgentId }
            ?: agents.firstOrNull()
            ?: EmreKhojStore.builtInAgents().first()
    }

    fun launchResearch(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty() || isResearching) return
        queryText = clean
        isResearching = true
        statusLabel = "Starting…"
        streamingText = ""
        latestReport = null
        scope.launch {
            val report = runCatching {
                EmreDeepResearchEngine.runResearch(
                    context = context,
                    rawQuery = clean,
                    agent = activeAgent,
                    maxIterations = if (activeAgent.deepResearchDefault) 2 else 1,
                    onStatus = { status -> withContext(Dispatchers.Main) { statusLabel = status } },
                    onDelta = { delta -> withContext(Dispatchers.Main) { streamingText += delta } }
                )
            }.getOrNull()
            isResearching = false
            statusLabel = ""
            if (report != null) {
                latestReport = report
                streamingText = report.answerMarkdown
            } else {
                Toast.makeText(context, "Research failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun launchQuickAsset(kind: String) {
        val clean = queryText.trim()
        if (clean.isEmpty() || isResearching) {
            if (clean.isEmpty()) Toast.makeText(context, "Enter a prompt first", Toast.LENGTH_SHORT).show()
            return
        }
        isResearching = true
        generatedAssetTitle = ""
        generatedAssetPreview = ""
        generatedAssetFile = null
        statusLabel = when (kind) {
            "mermaid" -> "Generating Mermaid diagram…"
            "excalidraw" -> "Generating Excalidraw scene…"
            else -> "Generating image…"
        }
        scope.launch {
            when (kind) {
                "mermaid" -> {
                    val res = runCatching {
                        EmreKhojDiagramAndImageEngine.generateMermaidDiagram(context, clean)
                    }.getOrNull()
                    isResearching = false
                    statusLabel = ""
                    if (res != null) {
                        generatedAssetTitle = "Mermaid Diagram"
                        generatedAssetPreview = "```mermaid\n${res.code}\n```"
                        generatedAssetFile = res.savedFile
                        res.savedFile?.let { Toast.makeText(context, "Saved ${it.name}", Toast.LENGTH_SHORT).show() }
                    } else {
                        Toast.makeText(context, "Diagram generation failed", Toast.LENGTH_SHORT).show()
                    }
                }
                "excalidraw" -> {
                    val res = runCatching {
                        EmreKhojDiagramAndImageEngine.generateExcalidrawDiagram(context, clean)
                    }.getOrNull()
                    isResearching = false
                    statusLabel = ""
                    if (res != null) {
                        generatedAssetTitle = "Excalidraw Scene (.excalidraw)"
                        generatedAssetPreview = res.code.take(1200)
                        generatedAssetFile = res.savedFile
                        res.savedFile?.let { Toast.makeText(context, "Saved ${it.name}", Toast.LENGTH_SHORT).show() }
                    } else {
                        Toast.makeText(context, "Excalidraw generation failed", Toast.LENGTH_SHORT).show()
                    }
                }
                else -> {
                    val res = runCatching {
                        EmreKhojDiagramAndImageEngine.generateImage(context, clean)
                    }.getOrNull()
                    isResearching = false
                    statusLabel = ""
                    if (res != null && res.errorMessage == null) {
                        generatedAssetTitle = "Generated Image (${res.provider})"
                        generatedAssetPreview = res.savedFile?.name ?: res.remoteUrl.orEmpty()
                        generatedAssetFile = res.savedFile
                        res.savedFile?.let { Toast.makeText(context, "Saved ${it.name}", Toast.LENGTH_SHORT).show() }
                    } else {
                        Toast.makeText(
                            context,
                            res?.errorMessage ?: "Image generation failed",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        text = "Emre Research",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    when (activeTab) {
                        EmreResearchTab.AGENTS -> IconButton(onClick = { showNewAgentDialog = true }) {
                            Icon(Icons.Outlined.Add, contentDescription = "New agent")
                        }
                        EmreResearchTab.MEMORIES -> IconButton(onClick = { showNewMemoryDialog = true }) {
                            Icon(Icons.Outlined.Add, contentDescription = "Add memory")
                        }
                        EmreResearchTab.AUTOMATIONS -> IconButton(onClick = { showNewAutomationDialog = true }) {
                            Icon(Icons.Outlined.Add, contentDescription = "New automation")
                        }
                        EmreResearchTab.RESEARCH -> Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { showProviderSettingsDialog = true }) {
                                Icon(Icons.Outlined.Tune, contentDescription = "Search & Image Providers")
                            }
                            IconButton(onClick = onOpenAiSettings) {
                                Icon(Icons.Outlined.Settings, contentDescription = "AI Settings")
                            }
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Centered monochrome pill tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                ) {
                    EmreResearchTab.entries.forEach { tab ->
                        ResearchChoicePill(
                            label = tab.label,
                            selected = activeTab == tab,
                            onClick = { activeTab = tab }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (activeTab) {
                EmreResearchTab.RESEARCH -> ResearchTabContent(
                    agents = agents,
                    activeAgent = activeAgent,
                    onSelectAgent = { selectedAgentId = it.id },
                    queryText = queryText,
                    onQueryChange = { queryText = it },
                    isResearching = isResearching,
                    statusLabel = statusLabel,
                    streamingText = streamingText,
                    report = latestReport,
                    starterPrompts = starterPrompts,
                    onRunResearch = ::launchResearch,
                    onGenerateAsset = ::launchQuickAsset,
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
                    onOpenLocalFile = onOpenLocalFile
                )

                EmreResearchTab.AGENTS -> AgentsTabContent(
                    agents = agents,
                    selectedAgentId = selectedAgentId,
                    onSelectAgent = {
                        selectedAgentId = it.id
                        activeTab = EmreResearchTab.RESEARCH
                    },
                    onEditAgent = { editingAgent = it },
                    onDeleteAgent = { agent ->
                        scope.launch(Dispatchers.IO) {
                            store.deleteAgent(agent.id)
                            reloadAll()
                        }
                    }
                )

                EmreResearchTab.MEMORIES -> MemoriesTabContent(
                    memories = memories,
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
                    }
                )

                EmreResearchTab.AUTOMATIONS -> AutomationsTabContent(
                    automations = automations,
                    runningAutomationId = runningAutomationId,
                    onToggleEnabled = { auto, enabled ->
                        scope.launch(Dispatchers.IO) {
                            store.saveAutomation(auto.copy(enabled = enabled))
                            EmreAutomationScheduler.syncSchedule(context)
                            reloadAll()
                        }
                    },
                    onRunNow = { auto ->
                        if (runningAutomationId == null) {
                            runningAutomationId = auto.id
                            scope.launch(Dispatchers.IO) {
                                EmreAutomationScheduler.runAutomationNow(context, auto)
                                withContext(Dispatchers.Main) {
                                    runningAutomationId = null
                                }
                                reloadAll()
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
                    onOpenFile = onOpenLocalFile
                )
            }
        }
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
            onDismiss = { showProviderSettingsDialog = false },
            onSave = { searchCfg, imageCfg ->
                EmreWebSearchSettings.save(context, searchCfg)
                EmreImageGenSettings.save(context, imageCfg)
                showProviderSettingsDialog = false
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
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResearchTabContent(
    agents: List<EmreAgentProfile>,
    activeAgent: EmreAgentProfile,
    onSelectAgent: (EmreAgentProfile) -> Unit,
    queryText: String,
    onQueryChange: (String) -> Unit,
    isResearching: Boolean,
    statusLabel: String,
    streamingText: String,
    report: EmreResearchReport?,
    starterPrompts: List<String>,
    onRunResearch: (String) -> Unit,
    onGenerateAsset: (String) -> Unit,
    generatedAssetTitle: String,
    generatedAssetPreview: String,
    generatedAssetFile: File?,
    onSaveToVault: (EmreResearchReport) -> Unit,
    onOpenLocalFile: (File) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                agents.forEach { agent ->
                    ResearchChoicePill(
                        label = agent.name,
                        selected = agent.id == activeAgent.id,
                        onClick = { onSelectAgent(agent) }
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EmreTextField(
                    value = queryText,
                    onValueChange = onQueryChange,
                    placeholder = { Text("Ask or filter: dt>=\"last week\" file:\"*.md\"") },
                    modifier = Modifier.weight(1f),
                    maxLines = 4
                )
                Surface(
                    onClick = { onRunResearch(queryText) },
                    enabled = queryText.isNotBlank() && !isResearching,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isResearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.inverseOnSurface
                            )
                        } else {
                            Icon(Icons.Outlined.Send, contentDescription = "Run research")
                        }
                    }
                }
            }
        }

        // Quick filter syntax inserts
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                        onClick = {
                            val sep = if (queryText.isBlank() || queryText.endsWith(" ")) "" else " "
                            onQueryChange("$queryText$sep$token ")
                        }
                    )
                }
            }
        }

        // Quick diagram & image creation pills
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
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

        if (generatedAssetTitle.isNotBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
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
                                    label = "Open in Vault",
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

        if (isResearching && statusLabel.isNotBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(statusLabel, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        if (streamingText.isNotBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (report != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${report.agentName} · ${report.citations.size} sources",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                ResearchChoicePill(
                                    label = "Save to Vault",
                                    selected = false,
                                    onClick = { onSaveToVault(report) }
                                )
                            }
                        }

                        SelectionContainer {
                            Text(
                                text = streamingText,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }

                        if (report != null && report.citations.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                report.citations.forEach { citation ->
                                    ResearchChoicePill(
                                        label = "[${citation.index}] ${citation.title.take(26)}",
                                        selected = false,
                                        onClick = {
                                            citation.localPath?.let { path ->
                                                val file = File(path)
                                                if (file.exists()) onOpenLocalFile(file)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val suggestions = report?.followUpQuestions?.takeIf { it.isNotEmpty() } ?: starterPrompts
        if (!isResearching && suggestions.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    suggestions.forEach { prompt ->
                        Surface(
                            onClick = { onRunResearch(prompt) },
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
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
                                    modifier = Modifier.size(18.dp),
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
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentsTabContent(
    agents: List<EmreAgentProfile>,
    selectedAgentId: String,
    onSelectAgent: (EmreAgentProfile) -> Unit,
    onEditAgent: (EmreAgentProfile) -> Unit,
    onDeleteAgent: (EmreAgentProfile) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(agents, key = { it.id }) { agent ->
            Surface(
                onClick = { onSelectAgent(agent) },
                shape = RoundedCornerShape(18.dp),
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
                            modifier = Modifier.weight(1f)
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
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        agent.enabledCapabilities.forEach { cap ->
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Text(
                                    text = cap.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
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
    onTogglePin: (EmreMemoryItem) -> Unit,
    onEdit: (EmreMemoryItem) -> Unit,
    onDelete: (EmreMemoryItem) -> Unit
) {
    var search by rememberSaveable { mutableStateOf("") }
    val filtered = remember(memories, search) {
        val q = search.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) memories else memories.filter {
            it.content.lowercase(Locale.ROOT).contains(q) || it.category.lowercase(Locale.ROOT).contains(q)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            EmreTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search memories") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (filtered.isEmpty()) {
            item {
                Text(
                    text = "No saved memories yet",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp)
                )
            }
        } else {
            items(filtered, key = { it.id }) { item ->
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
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
    runningAutomationId: String?,
    onToggleEnabled: (EmreScheduledAutomation, Boolean) -> Unit,
    onRunNow: (EmreScheduledAutomation) -> Unit,
    onEdit: (EmreScheduledAutomation) -> Unit,
    onDelete: (EmreScheduledAutomation) -> Unit,
    onOpenFile: (File) -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (automations.isEmpty()) {
            item {
                Text(
                    text = "No scheduled automations yet",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp)
                )
            }
        } else {
            items(automations, key = { it.id }) { auto ->
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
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
                                    fontWeight = FontWeight.SemiBold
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

@OptIn(ExperimentalLayoutApi::class)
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
        title = { Text(if (initial == null) "New Agent" else "Edit Agent") },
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
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EmreMemoryItem.ALL_CATEGORIES.forEach { cat ->
                        ResearchChoicePill(
                            label = cat,
                            selected = category == cat,
                            onClick = { category = cat }
                        )
                    }
                }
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
    var agentId by remember { mutableStateOf(initial?.agentId ?: EmreKhojStore.AGENT_ID_RESEARCHER) }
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AutomationSchedulePreset.entries.forEach { preset ->
                        ResearchChoicePill(
                            label = preset.label,
                            selected = EmreCronEngine.normalize(cron) == preset.cron,
                            onClick = { cron = preset.cron }
                        )
                    }
                }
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        agents.forEach { ag ->
                            ResearchChoicePill(
                                label = ag.name,
                                selected = agentId == ag.id,
                                onClick = { agentId = ag.id }
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Save report to Vault", style = MaterialTheme.typography.bodyMedium)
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
@OptIn(ExperimentalLayoutApi::class)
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
        title = { Text("Search & Image Providers") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Web Search", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EmreWebSearchProvider.entries.forEach { p ->
                        ResearchChoicePill(
                            label = p.label,
                            selected = searchProvider == p,
                            onClick = { searchProvider = p }
                        )
                    }
                }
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
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EmreImageGenProvider.entries.forEach { p ->
                        ResearchChoicePill(
                            label = p.label,
                            selected = imageProvider == p,
                            onClick = { imageProvider = p }
                        )
                    }
                }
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

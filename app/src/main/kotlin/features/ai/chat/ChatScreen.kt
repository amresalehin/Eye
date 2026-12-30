package com.amresalehin.emre.ai.chat

import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
import com.amresalehin.emre.core.preferences.EmreLimitsConfig
import com.amresalehin.emre.core.preferences.EmreLimitsStore
import com.amresalehin.emre.core.ui.EmreTextField
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emre.ai.documents.AskLlmEngineMode
import com.amresalehin.emre.ai.documents.AskLlmEngineSummary
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings
import com.amresalehin.emre.ai.documents.AskEmrePromptProfile
import com.amresalehin.emre.ai.agent.VaultActionType
import com.amresalehin.emre.ai.documents.VaultAiRequestDraft
import com.amresalehin.emre.ai.agent.VaultAssistantAction
import com.amresalehin.emre.ai.agent.VaultAssistantActions
import com.amresalehin.emre.AskEmreOpenRequest
import com.amresalehin.emre.ai.agent.ChatAttachmentParser
import com.amresalehin.emre.notes.VaultChatThread
import com.amresalehin.emre.ai.documents.VaultGroundedQaEngine
import com.amresalehin.emre.ai.documents.VaultQaAnswer
import com.amresalehin.emre.ai.documents.VaultQaCitation
import com.amresalehin.emre.ai.documents.VaultQaTurn
import com.amresalehin.emre.notes.VaultWorkspace
import com.amresalehin.emre.notes.VaultWorkspaceStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import com.amresalehin.emre.core.ui.EmreMicIcon
import com.amresalehin.emre.core.ui.rememberVoiceInputController
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.notes.VaultChatHistoryDialog
import com.amresalehin.emre.notes.VaultTagCitedFilesDialog
import com.amresalehin.emre.notes.VaultWorkspaceEditorDialog
import com.amresalehin.emre.ai.research.EmreResearchHubContent
import com.amresalehin.emre.ai.research.EmreResearchTab
import com.amresalehin.emre.notes.isInAppEditableTextFile
import com.amresalehin.emre.ai.client.*
import com.amresalehin.emre.ai.settings.*

private enum class AskEmreTopTab(val label: String) {
    CHAT("Chat"),
    RESEARCH("Research"),
    AGENTS("Agents"),
    MEMORIES("Memories"),
    AUTOMATIONS("Automations");

    fun toResearchTab(): EmreResearchTab = when (this) {
        RESEARCH -> EmreResearchTab.RESEARCH
        AGENTS -> EmreResearchTab.AGENTS
        MEMORIES -> EmreResearchTab.MEMORIES
        AUTOMATIONS -> EmreResearchTab.AUTOMATIONS
        CHAT -> EmreResearchTab.RESEARCH
    }
}

private val CHAT_STARTER_PROMPTS = listOf(
    "Summarize my recent notes",
    "Help me brainstorm ideas",
    "Explain a complex topic simply",
    "Draft a concise message"
)

private val SLASH_COMMAND_HINTS = listOf(
    "/reset" to "New chat",
    "/summarize" to "Summarize",
    "/notes" to "Storage mode",
    "/pure" to "Pure LLM"
)

private val TRAILING_ACTION_FRAGMENT_REGEX = Regex("""\[ACTION:[^\]]*$""")
private val SLASH_SPLIT_REGEX = Regex("\\s+")

private data class AskEmrePendingAttachment(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val isImage: Boolean
)

private data class AskEmrePendingRequestReview(
    val draft: VaultAiRequestDraft,
    val completion: CompletableDeferred<VaultAiRequestDraft?>,
    val restorePrompt: String,
    val restoreAttachments: List<AskEmrePendingAttachment>
)

private fun resolveAttachmentMeta(context: android.content.Context, uri: Uri): AskEmrePendingAttachment {
    val cr = context.contentResolver
    val mime = cr.getType(uri).orEmpty().ifBlank { "application/octet-stream" }
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "Attachment"
    runCatching {
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { name = it }
            }
        }
    }
    return AskEmrePendingAttachment(
        uri = uri,
        displayName = name,
        mimeType = mime,
        isImage = mime.startsWith("image/", ignoreCase = true)
    )
}

private fun encodeImageAttachmentBase64(
    context: android.content.Context,
    uri: Uri,
    maxEdgePx: Int = 1280
): Pair<String, String>? = runCatching {
    val cr = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val w = bounds.outWidth
    val h = bounds.outHeight
    if (w <= 0 || h <= 0) return@runCatching null
    var sampleSize = 1
    while ((w / sampleSize) > maxEdgePx * 2 || (h / sampleSize) > maxEdgePx * 2) {
        sampleSize *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        ?: return@runCatching null
    val scaled = if (decoded.width > maxEdgePx || decoded.height > maxEdgePx) {
        val ratio = maxEdgePx.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
        val nw = (decoded.width * ratio).toInt().coerceAtLeast(1)
        val nh = (decoded.height * ratio).toInt().coerceAtLeast(1)
        Bitmap.createScaledBitmap(decoded, nw, nh, true).also {
            if (it !== decoded) decoded.recycle()
        }
    } else {
        decoded
    }
    val baos = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 85, baos)
    scaled.recycle()
    "image/jpeg" to Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
}.getOrNull()

private const val ASK_EMRE_UI_PREFS_NAME = "ask_emre_ui_state"
private const val ASK_EMRE_ACTIVE_WORKSPACE_KEY = "active_workspace_id"
private const val ASK_EMRE_ACTIVE_THREAD_KEY = "active_thread_id"
private const val ASK_EMRE_SHOW_BOTTOM_NAV_KEY = "show_bottom_nav_bar_v2"
private const val ASK_EMRE_REVIEW_REQUESTS_KEY = "review_ai_requests_before_send"
private const val ASK_EMRE_USE_VAULT_CONTEXT_KEY = "use_vault_context_v2"

private object AskEmreUiCache {
    @Volatile var lastEngineSummary: AskLlmEngineSummary? = null
    @Volatile var lastWorkspaces: List<VaultWorkspace> = emptyList()
    @Volatile var lastThreadId: String? = null
    @Volatile var lastChatTurns: List<VaultQaTurn> = emptyList()
}

private data class AskEmreStreamState(
    val job: Job? = null,
    val workspaceId: String? = null,
    val threadId: String? = null,
    val pendingUserPrompt: String? = null,
    val streamingBuffer: String = "",
    val streamingStatus: String = "Thinking…",
    val replaceLastTurn: Boolean = false,
    val completedNonce: Long = 0L,
    val completedWorkspaceId: String? = null,
    val completedThreadId: String? = null,
    val completedTurns: List<VaultQaTurn>? = null,
    val completedThreads: List<VaultChatThread>? = null
)

/**
 * Process-scoped coroutine session for Ask Emre so in-flight LLM/RAG streaming,
 * thread persistence, and rolling compaction survive screen switches and navigation.
 */
private object AskEmreLiveSession {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(AskEmreStreamState())
    val state: StateFlow<AskEmreStreamState> = _state.asStateFlow()
    val current: AskEmreStreamState get() = _state.value

    fun update(transform: (AskEmreStreamState) -> AskEmreStreamState) {
        _state.update(transform)
    }
}

/**
 * True multi-turn streaming LLM chat screen ("Ask Emre") with optional Vault RAG grounding,
 * workspace system prompts, live SSE streaming + stop generation, Markdown/code rendering,
 * and persistent chat threads — built in Emre's monochrome design system.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
@Suppress("UNUSED_PARAMETER")
fun AskEmreScreen(
    bottomContentPadding: Dp = 0.dp,
    onOpenMenu: () -> Unit,
    onOpenAiSettings: () -> Unit = {},
    onOpenResearch: () -> Unit = {},
    onOpenLocalFile: (File) -> Unit = {},
    onGlobalNavigationVisibilityChanged: (Boolean) -> Unit = {},
    externalAskEmreRequest: AskEmreOpenRequest? = null,
    onExternalAskEmreRequestConsumed: ((Long) -> Unit)? = null
) {
    val context = LocalContext.current
    val askEmreUiPrefs = remember(context) {
        context.getSharedPreferences(ASK_EMRE_UI_PREFS_NAME, Context.MODE_PRIVATE)
    }
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val workspaceStore = remember(context) { VaultWorkspaceStore.getInstance(context) }

    var activeTopTab by rememberSaveable { mutableStateOf(AskEmreTopTab.CHAT) }
    var researchSubTab by rememberSaveable { mutableStateOf(EmreResearchTab.RESEARCH) }
    var showResearchProviderSettings by remember { mutableStateOf(false) }
    var researchNewActionNonce by remember { mutableStateOf(0) }
    var composerText by rememberSaveable { mutableStateOf("") }
    var useVaultContext by rememberSaveable {
        mutableStateOf(askEmreUiPrefs.getBoolean(ASK_EMRE_USE_VAULT_CONTEXT_KEY, false))
    }
    var showBottomNavBar by rememberSaveable {
        mutableStateOf(askEmreUiPrefs.getBoolean(ASK_EMRE_SHOW_BOTTOM_NAV_KEY, true))
    }
    var reviewRequestsBeforeSend by rememberSaveable {
        mutableStateOf(askEmreUiPrefs.getBoolean(ASK_EMRE_REVIEW_REQUESTS_KEY, false))
    }
    var engineMode by rememberSaveable { mutableStateOf(AskLlmEngineMode.AUTO) }

    var engineSummary by remember {
        mutableStateOf(
            AskEmreUiCache.lastEngineSummary ?: AskLlmEngineSummary(
                cloudModelLabel = null,
                localModelLabel = null,
                activeLabel = "",
                hasAnyLlm = true
            )
        )
    }
    var engineSummaryLoaded by remember { mutableStateOf(AskEmreUiCache.lastEngineSummary != null) }

    var workspaces by remember { mutableStateOf(AskEmreUiCache.lastWorkspaces) }
    var activeWorkspaceId by rememberSaveable {
        mutableStateOf(
            askEmreUiPrefs.getString(ASK_EMRE_ACTIVE_WORKSPACE_KEY, VaultWorkspace.DEFAULT_WORKSPACE_ID)
                ?: VaultWorkspace.DEFAULT_WORKSPACE_ID
        )
    }
    var threads by remember { mutableStateOf<List<VaultChatThread>>(emptyList()) }
    var activeThreadId by rememberSaveable {
        mutableStateOf(askEmreUiPrefs.getString(ASK_EMRE_ACTIVE_THREAD_KEY, null))
    }
    var chatTurns by remember {
        mutableStateOf(
            if (activeThreadId != null && activeThreadId == AskEmreUiCache.lastThreadId) {
                AskEmreUiCache.lastChatTurns
            } else {
                emptyList()
            }
        )
    }
    var isLoadingThread by remember(activeThreadId) {
        mutableStateOf(activeThreadId != null && activeThreadId != AskEmreUiCache.lastThreadId)
    }

    LaunchedEffect(showBottomNavBar) {
        askEmreUiPrefs.edit().putBoolean(ASK_EMRE_SHOW_BOTTOM_NAV_KEY, showBottomNavBar).apply()
        onGlobalNavigationVisibilityChanged(showBottomNavBar)
    }

    LaunchedEffect(reviewRequestsBeforeSend) {
        askEmreUiPrefs.edit()
            .putBoolean(ASK_EMRE_REVIEW_REQUESTS_KEY, reviewRequestsBeforeSend)
            .apply()
    }

    LaunchedEffect(useVaultContext) {
        askEmreUiPrefs.edit()
            .putBoolean(ASK_EMRE_USE_VAULT_CONTEXT_KEY, useVaultContext)
            .apply()
    }

    LaunchedEffect(activeWorkspaceId, activeThreadId) {
        askEmreUiPrefs.edit().apply {
            putString(ASK_EMRE_ACTIVE_WORKSPACE_KEY, activeWorkspaceId)
            if (activeThreadId.isNullOrBlank()) {
                remove(ASK_EMRE_ACTIVE_THREAD_KEY)
            } else {
                putString(ASK_EMRE_ACTIVE_THREAD_KEY, activeThreadId)
            }
        }.apply()
    }

    // Live streaming state (backed by AskEmreLiveSession so screen changes never cancel work)
    val liveStream by AskEmreLiveSession.state.collectAsState()
    val isStreaming = liveStream.job != null
    val isLiveStreamForCurrentView = liveStream.pendingUserPrompt != null &&
        liveStream.workspaceId == activeWorkspaceId &&
        (liveStream.threadId == activeThreadId || (liveStream.threadId == null && activeThreadId == null))
    val pendingUserPrompt = if (isLiveStreamForCurrentView) liveStream.pendingUserPrompt else null
    val streamingBuffer = if (isLiveStreamForCurrentView) liveStream.streamingBuffer else ""
    val streamingStatus = liveStream.streamingStatus
    val compactionPrefs = remember(context) {
        context.applicationContext.getSharedPreferences("emre_thread_compactions", Context.MODE_PRIVATE)
    }
    val threadCompactions = remember { mutableStateMapOf<String, EmreSessionCompaction>() }
    fun loadThreadCompaction(threadId: String?): EmreSessionCompaction? {
        if (threadId.isNullOrBlank()) return null
        threadCompactions[threadId]?.let { return it }
        val decoded = EmreSessionCompaction.decode(compactionPrefs.getString(threadId, null))
        if (decoded != null) threadCompactions[threadId] = decoded
        return decoded
    }
    fun saveThreadCompaction(threadId: String, compaction: EmreSessionCompaction) {
        threadCompactions[threadId] = compaction
        compactionPrefs.edit().putString(threadId, compaction.encode()).apply()
    }

    // Sync completed background turn into UI if AskEmreScreen is on screen when generation finishes
    LaunchedEffect(liveStream.completedNonce) {
        if (liveStream.completedNonce <= 0L) return@LaunchedEffect
        if (liveStream.completedWorkspaceId == activeWorkspaceId) {
            liveStream.completedThreadId?.let { activeThreadId = it }
            liveStream.completedTurns?.let { chatTurns = it }
            liveStream.completedThreads?.let { threads = it }
        }
    }

    var busyActionKey by remember { mutableStateOf<String?>(null) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    var showChatOptionsSheet by remember { mutableStateOf(false) }
    var editingWorkspace by remember { mutableStateOf<VaultWorkspace?>(null) }
    var showCreateWorkspaceDialog by remember { mutableStateOf(false) }
    var tagDialogCitations by remember { mutableStateOf<List<VaultQaCitation>?>(null) }
    var pendingAttachments by remember { mutableStateOf<List<AskEmrePendingAttachment>>(emptyList()) }
    var pendingRequestReview by remember { mutableStateOf<AskEmrePendingRequestReview?>(null) }
    var editingTurn by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var resumeNonce by remember { mutableStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeNonce += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val attachmentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val meta = resolveAttachmentMeta(context, uri)
            if (pendingAttachments.none { it.uri == uri }) {
                pendingAttachments = pendingAttachments + meta
            }
        }
    }

    val voiceInput = rememberVoiceInputController(
        onPartialResult = { partial -> composerText = partial },
        onFinalResult = { finalText -> composerText = finalText },
        onError = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    )

    LaunchedEffect(externalAskEmreRequest?.requestId) {
        val req = externalAskEmreRequest ?: return@LaunchedEffect
        activeTopTab = AskEmreTopTab.CHAT
        req.threadId?.let { tid ->
            activeThreadId = tid
        }
        req.initialPrompt?.let { prompt ->
            composerText = prompt
        }
        if (req.attachmentUris.isNotEmpty()) {
            val resolved = withContext(Dispatchers.IO) {
                req.attachmentUris.map { uri -> resolveAttachmentMeta(context, uri) }
            }
            pendingAttachments = (pendingAttachments + resolved)
                .distinctBy { it.uri }
        }
        onExternalAskEmreRequestConsumed?.invoke(req.requestId)
    }

    val activeWorkspace = remember(workspaces, activeWorkspaceId) {
        workspaces.firstOrNull { it.id == activeWorkspaceId }
            ?: workspaces.firstOrNull()
            ?: VaultWorkspace(id = VaultWorkspace.DEFAULT_WORKSPACE_ID, name = "All Storage")
    }
    // Query (Docs only) workspaces require retrieval regardless of the global toggle.
    val effectiveVaultGrounding = useVaultContext || activeWorkspace.isStrictQueryMode

    LaunchedEffect(Unit) {
        val loadedWorkspaces = withContext(Dispatchers.IO) { workspaceStore.listWorkspaces() }
        workspaces = loadedWorkspaces
        AskEmreUiCache.lastWorkspaces = loadedWorkspaces
    }

    LaunchedEffect(engineMode, resumeNonce) {
        val resolved = withContext(Dispatchers.IO) {
            VaultGroundedQaEngine.resolveActiveEngineSummary(context.applicationContext, engineMode)
        }
        engineSummary = resolved
        engineSummaryLoaded = true
        AskEmreUiCache.lastEngineSummary = resolved
    }

    LaunchedEffect(activeWorkspace.id) {
        threads = withContext(Dispatchers.IO) { workspaceStore.listThreads(activeWorkspace.id) }
    }

    // Centralized thread loader: recovers turns after AI Settings / rotation and avoids rapid-switch races
    LaunchedEffect(activeThreadId) {
        val id = activeThreadId
        if (id == null) {
            isLoadingThread = false
            AskEmreUiCache.lastThreadId = null
            AskEmreUiCache.lastChatTurns = emptyList()
            return@LaunchedEffect
        }
        if (isStreaming) {
            isLoadingThread = false
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) { workspaceStore.loadTurns(id) }
        if (activeThreadId == id) {
            chatTurns = loaded
            isLoadingThread = false
            AskEmreUiCache.lastThreadId = id
            AskEmreUiCache.lastChatTurns = loaded
        }
    }

    LaunchedEffect(activeThreadId, chatTurns) {
        val id = activeThreadId
        if (id != null && !isLoadingThread) {
            AskEmreUiCache.lastThreadId = id
            AskEmreUiCache.lastChatTurns = chatTurns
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

    val isImeVisible = WindowInsets.isImeVisible

    // Follow live output in larger increments. IME visibility is deliberately not a key:
    // keyboard transitions must not trigger a second scroll or disturb the user's viewport.
    LaunchedEffect(chatTurns.size, pendingUserPrompt, streamingBuffer.length / 360) {
        val itemCount = chatTurns.size + if (pendingUserPrompt != null) 1 else 0
        if (itemCount > 0 && shouldAutoScroll && !listState.isScrollInProgress) {
            runCatching { listState.scrollToItem(itemCount - 1) }
        }
    }

    fun openLocalDocument(file: File) {
        if (!file.exists() || !file.isFile) {
            Toast.makeText(context, "File no longer exists", Toast.LENGTH_SHORT).show()
            return
        }
        // Save before leaving this destination so returning from FILE_VIEWER restores
        // the same workspace and persisted conversation thread.
        askEmreUiPrefs.edit().apply {
            putString(ASK_EMRE_ACTIVE_WORKSPACE_KEY, activeWorkspaceId)
            if (activeThreadId.isNullOrBlank()) {
                remove(ASK_EMRE_ACTIVE_THREAD_KEY)
            } else {
                putString(ASK_EMRE_ACTIVE_THREAD_KEY, activeThreadId)
            }
        }.apply()
        onOpenLocalFile(file)
    }

    fun stopStreaming() {
        val snapshot = AskEmreLiveSession.current
        val job = snapshot.job ?: return
        val prompt = snapshot.pendingUserPrompt
        val partial = snapshot.streamingBuffer.replace(TRAILING_ACTION_FRAGMENT_REGEX, "").trim()
        val wasReplacing = snapshot.replaceLastTurn
        val wsId = snapshot.workspaceId ?: activeWorkspace.id
        val existingThreadId = snapshot.threadId ?: activeThreadId
        AskEmreLiveSession.update {
            it.copy(
                job = null,
                replaceLastTurn = false,
                pendingUserPrompt = null,
                streamingBuffer = ""
            )
        }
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
            val updatedTurns = chatTurns + stoppedTurn
            chatTurns = updatedTurns
            AskEmreLiveSession.scope.launch(Dispatchers.IO) {
                val saved = runCatching {
                    val id = existingThreadId ?: workspaceStore.createThread(wsId, prompt).id
                    if (wasReplacing && existingThreadId != null) {
                        workspaceStore.replaceLastTurn(id, stoppedTurn)
                    } else {
                        workspaceStore.appendTurn(id, stoppedTurn)
                    }
                    id to workspaceStore.listThreads(wsId)
                }.getOrNull() ?: return@launch
                val (id, updatedThreads) = saved
                AskEmreUiCache.lastThreadId = id
                AskEmreUiCache.lastChatTurns = updatedTurns
                askEmreUiPrefs.edit().putString(ASK_EMRE_ACTIVE_THREAD_KEY, id).apply()
                AskEmreLiveSession.update {
                    it.copy(
                        completedNonce = it.completedNonce + 1L,
                        completedWorkspaceId = wsId,
                        completedThreadId = id,
                        completedTurns = updatedTurns,
                        completedThreads = updatedThreads
                    )
                }
            }
        }
    }

    fun sendMessage(rawPrompt: String, replaceLastTurn: Boolean = false) {
        val trimmed = rawPrompt.trim()
        if (trimmed.isEmpty() || isStreaming) return
        // Sending explicitly dismisses the keyboard. Streaming/layout changes must never
        // cause the composer to regain focus or reopen the IME.
        focusManager.clearFocus(force = true)
        keyboardController?.hide()

        var effectivePrompt = trimmed
        var ragOverride: Boolean? = null
        if (!replaceLastTurn && trimmed.startsWith("/")) {
            val parts = trimmed.split(SLASH_SPLIT_REGEX, limit = 2)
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
                        Toast.makeText(context, "Switched to Storage mode", Toast.LENGTH_SHORT).show()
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
        val ragEnabled = ragOverride ?: (useVaultContext || ws.isStrictQueryMode)
        val mode = engineMode
        val existingThreadId = activeThreadId
        val attachmentsSnapshot = if (replaceLastTurn) emptyList() else pendingAttachments

        composerText = ""
        if (!replaceLastTurn) pendingAttachments = emptyList()
        val displayPrompt = if (attachmentsSnapshot.isNotEmpty()) {
            val names = attachmentsSnapshot.joinToString(", ") { it.displayName }
            "$cleanPrompt\n[$names]"
        } else {
            cleanPrompt
        }
        val initialStatus = if (attachmentsSnapshot.isNotEmpty()) {
            "Preparing attachments…"
        } else if (ragEnabled) {
            "Searching storage…"
        } else {
            "Connecting to model…"
        }
        val appContext = context.applicationContext
        val appUiPrefs = appContext.getSharedPreferences(ASK_EMRE_UI_PREFS_NAME, Context.MODE_PRIVATE)
        val launchedJob = AskEmreLiveSession.scope.launch(start = CoroutineStart.LAZY) {
            val selfJob = coroutineContext[Job]
            try {
                val (encodedImages, filesContext) = withContext(Dispatchers.IO) {
                    val imgs = ArrayList<Pair<String, String>>()
                    val fileExcerpts = StringBuilder()
                    for (att in attachmentsSnapshot) {
                        if (att.isImage) {
                            encodeImageAttachmentBase64(context.applicationContext, att.uri)?.let { imgs.add(it) }
                        } else {
                            ChatAttachmentParser.extractText(
                            context = context.applicationContext,
                            uri = att.uri,
                            displayName = att.displayName,
                            mimeType = att.mimeType,
                            maxChars = EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(context.applicationContext).qaMaxAttachmentChars)
                        )?.let { excerpt ->
                                fileExcerpts.appendLine("=== ${att.displayName} ===")
                                fileExcerpts.appendLine(excerpt)
                                fileExcerpts.appendLine()
                            }
                        }
                    }
                    imgs to fileExcerpts.toString().trim()
                }

                val streamDeltaAccumulator = StringBuilder()
                var lastUiDeltaFlushMs = 0L
                val kbSettings = KnowledgeIndexingSettings.load(context.applicationContext)
                val existingCompaction = loadThreadCompaction(existingThreadId)
                val pacingController = if (kbSettings.qaStreamingPacingEnabled) {
                    EmreStreamingPacingController(
                        scope = this,
                        onPaced = { visibleText, _ ->
                            if (AskEmreLiveSession.current.job === selfJob) {
                                AskEmreLiveSession.update { it.copy(streamingBuffer = visibleText) }
                            }
                        }
                    ).also { it.start() }
                } else {
                    null
                }
                val answer = try {
                    VaultGroundedQaEngine.streamChat(
                        context = context.applicationContext,
                        userMessage = cleanPrompt,
                        conversationHistory = history,
                        workspace = ws,
                        useVaultContext = ragEnabled,
                        engineMode = mode,
                        attachedImages = encodedImages,
                        attachedFilesContext = filesContext,
                        sessionCompaction = existingCompaction,
                        onRequestReview = { draft ->
                            if (!reviewRequestsBeforeSend) {
                                draft
                            } else {
                                val review = AskEmrePendingRequestReview(
                                    draft = draft,
                                    completion = CompletableDeferred(),
                                    restorePrompt = cleanPrompt,
                                    restoreAttachments = attachmentsSnapshot
                                )
                                withContext(Dispatchers.Main.immediate) {
                                    pendingRequestReview = review
                                }
                                try {
                                    review.completion.await()
                                } finally {
                                    withContext(Dispatchers.Main.immediate) {
                                        if (pendingRequestReview === review) {
                                            pendingRequestReview = null
                                        }
                                    }
                                }
                            }
                        },
                        onStatus = { status ->
                            if (AskEmreLiveSession.current.job === selfJob) {
                                AskEmreLiveSession.update { it.copy(streamingStatus = status) }
                            }
                        },
                        onDelta = { chunk ->
                            streamDeltaAccumulator.append(chunk)
                            val snapshot = streamDeltaAccumulator.toString()
                            if (pacingController != null) {
                                pacingController.onTextSnapshot(snapshot)
                            } else {
                                val nowMs = System.currentTimeMillis()
                                if (nowMs - lastUiDeltaFlushMs >= 80L) {
                                    lastUiDeltaFlushMs = nowMs
                                    if (AskEmreLiveSession.current.job === selfJob) {
                                        AskEmreLiveSession.update { it.copy(streamingBuffer = snapshot) }
                                    }
                                }
                            }
                        }
                    )
                } finally {
                    pacingController?.finish()
                }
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
                val refreshedThreads = withContext(Dispatchers.IO) { workspaceStore.listThreads(ws.id) }
                val updatedTurns = baseTurns + newTurn
                AskEmreUiCache.lastThreadId = targetThreadId
                AskEmreUiCache.lastChatTurns = updatedTurns
                appUiPrefs.edit().putString(ASK_EMRE_ACTIVE_THREAD_KEY, targetThreadId).apply()
                if (AskEmreLiveSession.current.job === selfJob) {
                    AskEmreLiveSession.update {
                        it.copy(
                            completedNonce = it.completedNonce + 1L,
                            completedWorkspaceId = ws.id,
                            completedThreadId = targetThreadId,
                            completedTurns = updatedTurns,
                            completedThreads = refreshedThreads
                        )
                    }
                }
                if (kbSettings.qaRollingCompactionEnabled && updatedTurns.size > EmreSessionCompactor.DEFAULT_PROTECTED_RECENT_TURNS) {
                    val turnsSnapshot = updatedTurns.map { it.question to it.answer.answerText }
                    val prevCompaction = loadThreadCompaction(targetThreadId)
                    AskEmreLiveSession.scope.launch(Dispatchers.IO) {
                        val compactor = EmreSessionCompactor(
                            generator = EmreSummaryGenerator { compactionPrompt ->
                                val cfg = runCatching {
                                    AiPreferencesManager(context.applicationContext)
                                        .currentConfigFor(AiFeatureSlot.ASK_EMRE)
                                }.getOrNull()
                                if (cfg == null) {
                                    EmreCompactionSlots()
                                } else {
                                    val sb = StringBuilder()
                                    runCatching {
                                        AiClient.shared.streamChat(
                                            config = cfg,
                                            systemPrompt = "You are a concise session state compactor. Output strict JSON only.",
                                            messages = listOf(AiChatMessage(role = "user", content = compactionPrompt)),
                                            temperature = 0.1,
                                            maxTokens = 600,
                                            onDelta = { sb.append(it) }
                                        )
                                    }
                                    EmreSessionCompactor.parseSlotsFromRawResponse(sb.toString())
                                        ?: EmreCompactionSlots()
                                }
                            }
                        )
                        val nextCompaction = runCatching {
                            compactor.maybeCompact(turnsSnapshot, prevCompaction)
                        }.getOrNull()
                        if (nextCompaction != null && nextCompaction != prevCompaction) {
                            withContext(Dispatchers.Main) {
                                saveThreadCompaction(targetThreadId, nextCompaction)
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Handled cleanly in stopStreaming()
            } catch (e: Exception) {
                if (AskEmreLiveSession.current.job === selfJob) {
                    val errorTurn = VaultQaTurn(
                        question = cleanPrompt,
                        answer = VaultQaAnswer(
                            answerText = "Something went wrong: ${e.message ?: "Unexpected error"}\n\nTap Retry or check AI Settings.",
                            citations = emptyList(),
                            engineLabel = "Error",
                            isExtractiveFallback = true
                        )
                    )
                    val errTurns = baseTurns + errorTurn
                    AskEmreUiCache.lastChatTurns = errTurns
                    AskEmreLiveSession.update {
                        it.copy(
                            completedNonce = it.completedNonce + 1L,
                            completedWorkspaceId = ws.id,
                            completedThreadId = existingThreadId,
                            completedTurns = errTurns
                        )
                    }
                }
            } finally {
                if (AskEmreLiveSession.current.job === selfJob) {
                    AskEmreLiveSession.update {
                        it.copy(
                            pendingUserPrompt = null,
                            streamingBuffer = "",
                            job = null,
                            replaceLastTurn = false
                        )
                    }
                }
            }
        }
        AskEmreLiveSession.update {
            it.copy(
                job = launchedJob,
                workspaceId = ws.id,
                threadId = existingThreadId,
                pendingUserPrompt = displayPrompt,
                streamingBuffer = "",
                streamingStatus = initialStatus,
                replaceLastTurn = replaceLastTurn
            )
        }
        launchedJob.start()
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
                    VaultActionType.CREATE_CALENDAR_EVENT,
                    VaultActionType.DRAFT_EMAIL,
                    VaultActionType.SHARE_TEXT -> withContext(Dispatchers.Main) {
                        VaultAssistantActions.launchAndroidAction(
                            context = context,
                            action = action
                        )
                    }
                }
            }
            busyActionKey = null
            Toast.makeText(context, outcome.message, Toast.LENGTH_SHORT).show()
            outcome.createdFile?.let { created ->
                if (isInAppEditableTextFile(created)) openLocalDocument(created)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
    ) {
        // Keep the conversation as the primary surface. Workspace, model and grounding
        // controls live in the Chat Options sheet instead of occupying permanent rows.
        AskEmreChatTopBar(
            engineSummary = engineSummary,
            activeTopTab = activeTopTab,
            researchSubTab = activeTopTab.toResearchTab(),
            onOpenMenu = onOpenMenu,
            onOpenAiSettings = onOpenAiSettings,
            onOpenChatOptions = { showChatOptionsSheet = true },
            onOpenHistory = { showHistoryDialog = true },
            onNewChat = {
                if (isStreaming) stopStreaming()
                activeThreadId = null
                chatTurns = emptyList()
                composerText = ""
            },
            onOpenResearchProviders = { showResearchProviderSettings = true },
            onTriggerResearchNewAction = { researchNewActionNonce++ }
        )

        AskFloatingTabPillBar(
            tabs = AskEmreTopTab.entries.map { it.label },
            selectedIndex = AskEmreTopTab.entries.indexOf(activeTopTab),
            onSelect = { idx ->
                AskEmreTopTab.entries.getOrNull(idx)?.let { activeTopTab = it }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 8.dp)
                .testTag("ask_emre_top_tab_switcher")
        )

        if (activeTopTab != AskEmreTopTab.CHAT) {
            val mappedResearchTab = activeTopTab.toResearchTab()
            val researchComposerBottomPadding by animateDpAsState(
                targetValue = if (showBottomNavBar && !isImeVisible) 86.dp else 10.dp,
                animationSpec = tween(160),
                label = "ask_emre_research_composer_bottom_padding"
            )
            EmreResearchHubContent(
                activeTab = mappedResearchTab,
                onSelectTab = { target ->
                    researchSubTab = target
                    activeTopTab = when (target) {
                        EmreResearchTab.RESEARCH -> AskEmreTopTab.RESEARCH
                        EmreResearchTab.AGENTS -> AskEmreTopTab.AGENTS
                        EmreResearchTab.MEMORIES -> AskEmreTopTab.MEMORIES
                        EmreResearchTab.AUTOMATIONS -> AskEmreTopTab.AUTOMATIONS
                    }
                },
                onOpenAiSettings = onOpenAiSettings,
                onOpenLocalFile = ::openLocalDocument,
                showProviderSettingsDialog = showResearchProviderSettings,
                onOpenProviderSettings = { showResearchProviderSettings = true },
                onDismissProviderSettingsDialog = { showResearchProviderSettings = false },
                newActionNonce = researchNewActionNonce,
                onTriggerNewAction = { researchNewActionNonce++ },
                onBack = null,
                showSectionPills = false,
                composerBottomPadding = researchComposerBottomPadding,
                bottomContentPadding = 12.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        } else {
        // 4. Full-Height Chat Message Stream
        if (isLoadingThread && chatTurns.isEmpty() && pendingUserPrompt == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        } else if (chatTurns.isEmpty() && pendingUserPrompt == null) {
            AskEmreEmptyChatState(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                hasAnyLlm = if (engineSummaryLoaded) engineSummary.hasAnyLlm else true,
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
                        onEditPrompt = { editingTurn = idx to turn.question },
                        onForkTurn = {
                            if (!isStreaming) {
                                val forkedTurns = chatTurns.take(idx + 1)
                                val wsId = activeWorkspace.id
                                scope.launch {
                                    val newThread = withContext(Dispatchers.IO) {
                                        val created = workspaceStore.createThread(wsId, "Fork: ${turn.question.take(40)}")
                                        workspaceStore.appendTurnsBatch(created.id, forkedTurns)
                                        created
                                    }
                                    activeThreadId = newThread.id
                                    chatTurns = forkedTurns
                                    threads = withContext(Dispatchers.IO) { workspaceStore.listThreads(wsId) }
                                    Toast.makeText(context, "Forked chat from turn ${idx + 1}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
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
                    spacing = 6.dp,
                    outlinedRow = false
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

        // 4c. Pending Image / File Attachments Strip
        if (pendingAttachments.isNotEmpty()) {
            CenteredScrollablePillRow(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                spacing = 6.dp,
                outlinedRow = false
            ) {
                pendingAttachments.forEach { att ->
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier
                            .height(30.dp)
                            .clip(CircleShape)
                            .clickable { pendingAttachments = pendingAttachments.filterNot { it.uri == att.uri } }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxHeight()
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (att.isImage) Icons.Filled.Image else Icons.Outlined.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = att.displayName.take(20),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Remove attachment",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
        }

        // 5. Pinned Bottom Chat Composer
        val composerBottomPadding by animateDpAsState(
            targetValue = if (showBottomNavBar && !isImeVisible) 86.dp else 10.dp,
            animationSpec = tween(160),
            label = "ask_emre_composer_bottom_padding"
        )
        AskEmreChatComposer(
            value = composerText,
            onValueChange = { composerText = it },
            placeholder = when {
                voiceInput.isListening -> "Listening…"
                voiceInput.isTranscribing -> "Transcribing…"
                effectiveVaultGrounding -> "Message Emre…"
                else -> "Message Emre…"
            },
            isStreaming = isStreaming,
            isListening = voiceInput.isListening,
            isTranscribing = voiceInput.isTranscribing,
            bottomPadding = composerBottomPadding,
            onAttach = {
                attachmentPicker.launch(
                    arrayOf(
                        "image/*",
                        "text/*",
                        "application/pdf",
                        "application/epub+zip",
                        "application/rtf",
                        "application/json",
                        "application/xml",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                        "application/vnd.oasis.opendocument.text",
                        "application/vnd.oasis.opendocument.spreadsheet",
                        "application/vnd.oasis.opendocument.presentation",
                        "*/*"
                    )
                )
            },
            onToggleVoice = voiceInput.toggleListening,
            onSend = {
                voiceInput.stopListening()
                sendMessage(composerText)
            },
            onStop = { stopStreaming() }
        )
        }
    }

    if (showChatOptionsSheet) {
        var selectedEngineMode by remember(engineMode) { mutableStateOf(engineMode) }
        var selectedPromptProfileKey by rememberSaveable {
            mutableStateOf(AskEmrePromptProfile.GLOBAL_INSTRUCTIONS.storageKey)
        }
        val selectedPromptProfile = AskEmrePromptProfile.entries.firstOrNull {
            it.storageKey == selectedPromptProfileKey
        } ?: AskEmrePromptProfile.GLOBAL_INSTRUCTIONS
        var promptProfileInput by remember(selectedPromptProfile) {
            mutableStateOf(
                KnowledgeIndexingSettings.load(context.applicationContext)
                    .promptFor(selectedPromptProfile)
            )
        }
        var promptProfileSavedValue by remember(selectedPromptProfile) {
            mutableStateOf(
                KnowledgeIndexingSettings.load(context.applicationContext)
                    .promptFor(selectedPromptProfile)
            )
        }
        var promptProfileSaveMessage by remember(selectedPromptProfile) {
            mutableStateOf<String?>(null)
        }
        val applyChatOptions = {
            engineMode = selectedEngineMode
        }
        val chatOptionsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        ModalBottomSheet(
            sheetState = chatOptionsSheetState,
            onDismissRequest = {
                applyChatOptions()
                showChatOptionsSheet = false
            },
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Text(
                    text = "Chat Options",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Workspace",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    AskEmreWorkspaceBar(
                        workspaces = workspaces,
                        activeWorkspace = activeWorkspace,
                        onSelectWorkspace = { ws ->
                            applyChatOptions()
                            showChatOptionsSheet = false
                            if (ws.id == activeWorkspace.id) {
                                editingWorkspace = ws
                            } else {
                                if (isStreaming) stopStreaming()
                                activeWorkspaceId = ws.id
                                activeThreadId = null
                                chatTurns = emptyList()
                            }
                        },
                        onCreateWorkspace = {
                            applyChatOptions()
                            showChatOptionsSheet = false
                            showCreateWorkspaceDialog = true
                        }
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Model",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FileToolScrollableChoicePillRow(
                        options = AskLlmEngineMode.entries,
                        selectedOption = selectedEngineMode,
                        labelFor = { it.label },
                        onSelect = { selectedEngineMode = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Prompt Management",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    CenteredScrollablePillRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ask_emre_prompt_profile_selector"),
                        spacing = 8.dp
                    ) {
                        AskEmrePromptProfile.entries.forEach { profile ->
                            val selected = profile == selectedPromptProfile
                            Surface(
                                onClick = {
                                    selectedPromptProfileKey = profile.storageKey
                                    keyboardController?.hide()
                                },
                                shape = CircleShape,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.inverseSurface
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = if (selected) {
                                    null
                                } else {
                                    BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    )
                                },
                                modifier = Modifier.testTag("ask_emre_prompt_profile_${profile.storageKey}")
                            ) {
                                Text(
                                    text = profile.title,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp).basicMarquee(iterations = Int.MAX_VALUE),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.inverseOnSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                    EmreTextField(
                        value = promptProfileInput,
                        onValueChange = {
                            promptProfileInput = it
                            promptProfileSaveMessage = null
                        },
                        label = { Text(selectedPromptProfile.title, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)) },
                        minLines = 4,
                        maxLines = 9,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ask_emre_prompt_profile_editor")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                keyboardController?.hide()
                                KnowledgeIndexingSettings.resetPromptProfile(
                                    context.applicationContext,
                                    selectedPromptProfile
                                )
                                val defaultText = KnowledgeIndexingSettings.defaultPromptFor(selectedPromptProfile)
                                promptProfileInput = defaultText
                                promptProfileSavedValue = defaultText
                                promptProfileSaveMessage = if (defaultText.isBlank()) "Reset to empty" else "Reset to default"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ask_emre_prompt_profile_reset")
                        ) {
                            Text("Reset")
                        }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                val savedPrompt = promptProfileInput.trim()
                                KnowledgeIndexingSettings.savePromptProfile(
                                    context = context.applicationContext,
                                    profile = selectedPromptProfile,
                                    prompt = savedPrompt
                                )
                                promptProfileInput = savedPrompt
                                promptProfileSavedValue = savedPrompt
                                promptProfileSaveMessage = if (savedPrompt.isEmpty()) "Cleared" else "Saved"
                            },
                            enabled = promptProfileInput.trim() != promptProfileSavedValue.trim(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ask_emre_prompt_profile_save")
                        ) {
                            Text("Save")
                        }
                    }
                    promptProfileSaveMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("ask_emre_prompt_profile_feedback")
                        )
                    }
                    var sheetFinalSystemPromptOverride by remember {
                        mutableStateOf(KnowledgeIndexingSettings.load(context.applicationContext).qaFinalSystemPromptOverride)
                    }
                    val previewQaTuning = remember(promptProfileInput, selectedPromptProfile, sheetFinalSystemPromptOverride) {
                        val current = KnowledgeIndexingSettings.load(context.applicationContext).copy(
                            qaFinalSystemPromptOverride = sheetFinalSystemPromptOverride
                        )
                        if (selectedPromptProfile == AskEmrePromptProfile.GLOBAL_INSTRUCTIONS) {
                            current.copy(qaSystemPrompt = promptProfileInput)
                        } else {
                            current.copy(qaPromptProfiles = current.qaPromptProfiles + (selectedPromptProfile to promptProfileInput))
                        }
                    }
                    val sheetPreviewTaskProfile = if (selectedPromptProfile == AskEmrePromptProfile.GLOBAL_INSTRUCTIONS) {
                        AskEmrePromptProfile.GENERAL_CHAT
                    } else {
                        selectedPromptProfile
                    }
                    val sheetIncludeWorkspace = selectedPromptProfile == AskEmrePromptProfile.WORKSPACE_INSTRUCTIONS ||
                        activeWorkspace.systemPrompt.isNotBlank()
                    val defaultSheetPreview = remember(previewQaTuning, sheetPreviewTaskProfile, sheetIncludeWorkspace, effectiveVaultGrounding) {
                        VaultGroundedQaEngine.buildAskEmreSystemPrompt(
                            tuning = previewQaTuning,
                            taskProfile = sheetPreviewTaskProfile,
                            includeWorkspaceInstructions = sheetIncludeWorkspace,
                            includeSourceContextInstructions = effectiveVaultGrounding,
                            ignoreFinalOverride = true
                        )
                    }
                    val activeSheetPreview = remember(previewQaTuning, sheetPreviewTaskProfile, sheetIncludeWorkspace, effectiveVaultGrounding) {
                        VaultGroundedQaEngine.buildAskEmreSystemPrompt(
                            tuning = previewQaTuning,
                            taskProfile = sheetPreviewTaskProfile,
                            includeWorkspaceInstructions = sheetIncludeWorkspace,
                            includeSourceContextInstructions = effectiveVaultGrounding
                        )
                    }
                    AiExactPromptPreviewCard(
                        title = "Prompt Preview",
                        promptLabel = "Final system prompt",
                        promptText = activeSheetPreview,
                        isCustomOverride = sheetFinalSystemPromptOverride.isNotBlank(),
                        onSave = { _, finalPrompt ->
                            val trimmedFinal = finalPrompt.trim()
                            val overrideToSave = if (trimmedFinal == defaultSheetPreview.trim()) "" else trimmedFinal
                            KnowledgeIndexingSettings.saveFinalSystemPromptOverride(context.applicationContext, overrideToSave)
                            sheetFinalSystemPromptOverride = overrideToSave
                        },
                        onReset = {
                            KnowledgeIndexingSettings.resetFinalSystemPromptOverride(context.applicationContext)
                            sheetFinalSystemPromptOverride = ""
                        },
                        testTag = "ask_emre_sheet_exact_prompt_preview"
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Storage Grounding",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Switch(
                        checked = effectiveVaultGrounding,
                        enabled = !activeWorkspace.isStrictQueryMode,
                        onCheckedChange = { useVaultContext = it },
                        modifier = Modifier.testTag("ask_emre_vault_rag_toggle")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Review AI Requests",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Switch(
                        checked = reviewRequestsBeforeSend,
                        onCheckedChange = { reviewRequestsBeforeSend = it },
                        modifier = Modifier.testTag("ask_emre_request_review_toggle")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Bottom Navigation Bar",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Switch(
                        checked = showBottomNavBar,
                        onCheckedChange = { showBottomNavBar = it },
                        modifier = Modifier.testTag("ask_emre_bottom_nav_toggle")
                    )
                }

                TextButton(
                    onClick = {
                        applyChatOptions()
                        showChatOptionsSheet = false
                        onOpenAiSettings()
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("AI Settings")
                }
            }
        }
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
            },
            onRenameThread = { thread, newTitle ->
                scope.launch {
                    withContext(Dispatchers.IO) { workspaceStore.renameThread(thread.id, newTitle) }
                    threads = withContext(Dispatchers.IO) { workspaceStore.listThreads(activeWorkspace.id) }
                }
            },
            onExportThread = { thread ->
                scope.launch {
                    val exportedMd = withContext(Dispatchers.IO) {
                        val turnsToExport = workspaceStore.loadTurns(thread.id)
                        val md = buildString {
                            appendLine("# ${thread.title}")
                            appendLine()
                            turnsToExport.forEach { t ->
                                appendLine("## User")
                                appendLine(t.question)
                                appendLine()
                                appendLine("## Assistant (${t.answer.engineLabel})")
                                appendLine(t.answer.answerText)
                                if (t.answer.citations.isNotEmpty()) {
                                    appendLine()
                                    appendLine("**Sources:** " + t.answer.citations.joinToString(", ") { "[${it.index}] ${it.title}" })
                                }
                                appendLine()
                            }
                        }
                        val clipsDir = File(KnowledgeVaultManager.resolveVaultRoot(context.applicationContext), "clips").apply { mkdirs() }
                        val safeName = thread.title.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().take(48).ifBlank { "chat" }
                        val outFile = File(clipsDir, "${safeName}_${System.currentTimeMillis() / 1000}.md")
                        runCatching { outFile.writeText(md, Charsets.UTF_8) }
                        md to outFile.name
                    }
                    clipboard.setText(AnnotatedString(exportedMd.first))
                    Toast.makeText(context, "Copied & exported to clips/${exportedMd.second}", Toast.LENGTH_LONG).show()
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
            onSave = { name, sysPrompt, pinnedFolders, pinnedFiles, temperature, similarityThreshold, historyDepth, chatMode, topN, vectorSearchMode, queryRefusalResponse ->
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        workspaceStore.saveWorkspace(
                            id = target?.id,
                            name = name,
                            systemPrompt = sysPrompt,
                            pinnedFolders = pinnedFolders,
                            pinnedFiles = pinnedFiles,
                            temperature = temperature,
                            similarityThreshold = similarityThreshold,
                            historyDepth = historyDepth,
                            chatMode = chatMode,
                            topN = topN,
                            vectorSearchMode = vectorSearchMode,
                            queryRefusalResponse = queryRefusalResponse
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

    pendingRequestReview?.let { review ->
        var editedSystemPrompt by remember(review) {
            mutableStateOf(review.draft.systemPrompt)
        }
        var editedTemperature by remember(review) {
            mutableStateOf(String.format(java.util.Locale.US, "%.2f", review.draft.temperature))
        }
        var editedMaxTokens by remember(review) {
            mutableStateOf(review.draft.maxTokens.toString())
        }
        AlertDialog(
            onDismissRequest = {
                composerText = review.restorePrompt
                pendingAttachments = review.restoreAttachments
                review.completion.complete(null)
            },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    text = "Review AI Request",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "${review.draft.requestPurpose} · ${review.draft.modelLabel}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "System prompt",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    EmreTextField(
                        value = editedSystemPrompt,
                        onValueChange = { editedSystemPrompt = it },
                        minLines = 5,
                        maxLines = 12,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ask_emre_request_system_prompt")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EmreTextField(
                            value = editedTemperature,
                            onValueChange = { editedTemperature = it },
                            label = { Text("Temperature") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        EmreTextField(
                            value = editedMaxTokens,
                            onValueChange = { editedMaxTokens = it },
                            label = { Text("Max tokens") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        text = "Storage grounding: ${if (review.draft.vaultGroundingEnabled) "On" else "Off"} · Agent tools: ${if (review.draft.agentToolsEnabled) "On" else "Off"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Approx. input: ~${review.draft.estimatedTextInputTokens} text tokens · image tokens and provider overhead excluded",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("ask_emre_request_input_estimate")
                    )
                    Text(
                        text = "Messages (${review.draft.messages.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    review.draft.messages.forEachIndexed { index, message ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (message.content.startsWith(VaultGroundedQaEngine.SOURCE_CONTEXT_MARKER)) {
                                    "Source context"
                                } else {
                                    message.role.replaceFirstChar { it.uppercase() } +
                                        if (message.images.isNotEmpty()) " · ${message.images.size} image(s)" else ""
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            SelectionContainer {
                                Text(
                                    text = message.content.ifBlank {
                                        if (message.images.isNotEmpty()) "[Image attachment]" else "[Empty message]"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val parsedTemp = editedTemperature.toDoubleOrNull()
                            ?.takeIf { it.isFinite() }
                            ?.coerceIn(0.0, 2.0)
                            ?: review.draft.temperature
                        val parsedMaxTokens = editedMaxTokens.toIntOrNull()
                            ?.coerceIn(64, 65536)
                            ?: review.draft.maxTokens
                        review.completion.complete(
                            review.draft.copy(
                                systemPrompt = editedSystemPrompt,
                                temperature = parsedTemp,
                                maxTokens = parsedMaxTokens
                            )
                        )
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    )
                ) {
                    Text("Send Request")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        composerText = review.restorePrompt
                        pendingAttachments = review.restoreAttachments
                        review.completion.complete(null)
                    }
                ) {
                    Text("Cancel Request", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    editingTurn?.let { (turnIdx, originalPrompt) ->
        var editedText by remember(turnIdx, originalPrompt) { mutableStateOf(originalPrompt) }
        AlertDialog(
            onDismissRequest = { editingTurn = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    text = "Edit & Resend",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                EmreTextField(
                    value = editedText,
                    onValueChange = { editedText = it },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val updated = editedText.trim()
                        editingTurn = null
                        if (updated.isNotEmpty() && !isStreaming) {
                            val kept = chatTurns.take(turnIdx)
                            chatTurns = kept
                            val tid = activeThreadId
                            scope.launch {
                                if (tid != null) {
                                    withContext(Dispatchers.IO) {
                                        workspaceStore.truncateTurnsAfter(tid, turnIdx)
                                    }
                                }
                                sendMessage(updated)
                            }
                        }
                    },
                    enabled = editedText.isNotBlank(),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    )
                ) {
                    Text("Resend")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingTurn = null }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }
}

@Composable
private fun AskEmreChatTopBar(
    engineSummary: AskLlmEngineSummary,
    activeTopTab: AskEmreTopTab,
    researchSubTab: EmreResearchTab,
    onOpenMenu: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenChatOptions: () -> Unit,
    onOpenHistory: () -> Unit,
    onNewChat: () -> Unit,
    onOpenResearchProviders: () -> Unit,
    onTriggerResearchNewAction: () -> Unit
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
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }

            if (activeTopTab == AskEmreTopTab.CHAT) {
                IconButton(
                    onClick = onOpenChatOptions,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "Chat options",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(19.dp)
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
            } else {
                if (researchSubTab == EmreResearchTab.RESEARCH) {
                    IconButton(
                        onClick = onOpenResearchProviders,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = "Search & Image Providers",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = onTriggerResearchNewAction,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = "New research",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    IconButton(
                        onClick = onTriggerResearchNewAction,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = when (researchSubTab) {
                                EmreResearchTab.AGENTS -> "New agent"
                                EmreResearchTab.MEMORIES -> "Add memory"
                                EmreResearchTab.AUTOMATIONS -> "New automation"
                                EmreResearchTab.RESEARCH -> "Add"
                            },
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onOpenAiSettings,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "AI Settings",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AskFloatingTabPillBar(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier.height(44.dp)
    ) {
        CenteredScrollablePillRow(
            modifier = Modifier.fillMaxSize(),
            rowModifier = Modifier.fillMaxHeight(),
            spacing = 4.dp,
            contentPadding = PaddingValues(3.dp),
            outlinedRow = false
        ) {
            tabs.forEachIndexed { idx, label ->
                val selected = selectedIndex == idx
                Surface(
                    onClick = { onSelect(idx) },
                    shape = CircleShape,
                    color = if (selected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.inverseOnSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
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
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskEmreEmptyChatState(
    modifier: Modifier,
    hasAnyLlm: Boolean,
    onOpenAiSettings: () -> Unit,
    onPickStarter: (String) -> Unit
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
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

        Text(
            text = "Start with a question, or choose a prompt below.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2
        )

        if (!hasAnyLlm) {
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
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
    onEditPrompt: () -> Unit,
    onForkTurn: () -> Unit,
    onOpenCitation: (VaultQaCitation) -> Unit,
    onOpenAiSettings: () -> Unit,
    onRunAction: (String, VaultQaTurn, VaultAssistantAction) -> Unit
) {
    var sourcesExpanded by remember(turnIndex, turn.answer.citations) { mutableStateOf(false) }
    var actionsMenuExpanded by remember(turnIndex) { mutableStateOf(false) }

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

                // Sources remain available without taking permanent space in every response.
                if (turn.answer.citations.isNotEmpty()) {
                    TextButton(
                        onClick = { sourcesExpanded = !sourcesExpanded },
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = if (sourcesExpanded) {
                                "Hide sources · ${turn.answer.citations.size}"
                            } else {
                                "Sources · ${turn.answer.citations.size}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (sourcesExpanded) {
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
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (turn.answer.artifacts.isNotEmpty()) {
                    val artifactContext = LocalContext.current
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        turn.answer.artifacts.forEach { artifact ->
                            EmreChatArtifactCard(
                                artifact = artifact,
                                onOpenMediaUri = { rawUri ->
                                    runCatching {
                                        val parsed = Uri.parse(rawUri)
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(parsed, "image/*")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        artifactContext.startActivity(intent)
                                    }.onFailure {
                                        Toast.makeText(artifactContext, "Couldn't open image", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                    }
                }

                // Keep the frequent action visible; move all secondary actions into More.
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AskEmreMiniActionPill(
                        label = "Copy",
                        icon = Icons.Default.ContentCopy,
                        onClick = onCopy
                    )

                    Box {
                        IconButton(
                            onClick = { actionsMenuExpanded = true },
                            modifier = Modifier
                                .size(32.dp)
                                .testTag("ask_emre_message_more_actions")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = "More message actions",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = actionsMenuExpanded,
                            onDismissRequest = { actionsMenuExpanded = false }
                        ) {
                            if (isLatestTurn) {
                                DropdownMenuItem(
                                    text = { Text("Retry response") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Refresh, contentDescription = null)
                                    },
                                    onClick = {
                                        actionsMenuExpanded = false
                                        onRegenerate()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Edit prompt") },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Edit, contentDescription = null)
                                },
                                onClick = {
                                    actionsMenuExpanded = false
                                    onEditPrompt()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Fork conversation") },
                                onClick = {
                                    actionsMenuExpanded = false
                                    onForkTurn()
                                }
                            )
                            if (turn.answer.isExtractiveFallback) {
                                DropdownMenuItem(
                                    text = { Text("Configure AI") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Settings, contentDescription = null)
                                    },
                                    onClick = {
                                        actionsMenuExpanded = false
                                        onOpenAiSettings()
                                    }
                                )
                            }

                            if (pkmActions.isNotEmpty()) {
                                HorizontalDivider()
                                pkmActions.forEachIndexed { aIdx, action ->
                                    val key = "$turnIndex:$aIdx:${action.type.wire}"
                                    val busy = busyActionKey == key
                                    DropdownMenuItem(
                                        text = { Text(action.label) },
                                        enabled = busyActionKey == null,
                                        leadingIcon = if (busy) {
                                            {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(16.dp),
                                                    strokeWidth = 1.8.dp
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            actionsMenuExpanded = false
                                            onRunAction(key, turn, action)
                                        }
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

                val visibleStreamed = remember(streamedText) {
                    streamedText.replace(TRAILING_ACTION_FRAGMENT_REGEX, "")
                }
                if (visibleStreamed.isNotEmpty()) {
                    Text(
                        text = "$visibleStreamed▍",
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth()
                    )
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
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
    isListening: Boolean = false,
    isTranscribing: Boolean = false,
    bottomPadding: Dp,
    onAttach: () -> Unit,
    onToggleVoice: () -> Unit = {},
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
                .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            IconButton(
                onClick = onAttach,
                enabled = !isStreaming,
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Image,
                    contentDescription = "Attach image or file",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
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

            Spacer(Modifier.width(4.dp))

            IconButton(
                onClick = onToggleVoice,
                enabled = !isStreaming && !isTranscribing,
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

            Spacer(Modifier.width(4.dp))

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
    data class Table(
        val headers: List<String>,
        val rows: List<List<String>>,
        val alignments: List<TextAlign> = emptyList()
    ) : MarkdownBlock
    data class Blockquote(val text: String) : MarkdownBlock
    data object HorizontalRule : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
}

private fun isMarkdownTableSeparator(line: String): Boolean {
    val trimmed = line.trim().trim('|')
    if (trimmed.isEmpty() || !line.contains('|')) return false
    return trimmed.split('|').all { cell ->
        val c = cell.trim()
        c.isNotEmpty() && c.any { it == '-' } && c.all { it == '-' || it == ':' }
    }
}

private fun parseMarkdownTableAlignments(line: String): List<TextAlign> =
    line.trim().trim('|').split('|').map { cell ->
        val c = cell.trim()
        when {
            c.startsWith(":") && c.endsWith(":") -> TextAlign.Center
            c.endsWith(":") -> TextAlign.End
            else -> TextAlign.Start
        }
    }

private fun splitMarkdownTableRow(line: String): List<String> {
    val trimmed = line.trim()
    val stripped = trimmed.removePrefix("|").removeSuffix("|")
    val cells = mutableListOf<String>()
    val buf = StringBuilder()
    var i = 0
    while (i < stripped.length) {
        val ch = stripped[i]
        if (ch == '\\' && i + 1 < stripped.length && stripped[i + 1] == '|') {
            buf.append('|')
            i += 2
        } else if (ch == '|') {
            cells.add(buf.toString().trim())
            buf.clear()
            i++
        } else {
            buf.append(ch)
            i++
        }
    }
    cells.add(buf.toString().trim())
    return cells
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

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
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
            i++
        } else if (inCode) {
            codeBuf.appendLine(line)
            i++
        } else if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            flushPara()
            blocks.add(MarkdownBlock.HorizontalRule)
            i++
        } else if (trimmed.startsWith(">")) {
            flushPara()
            val quoteBuf = StringBuilder()
            while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                if (quoteBuf.isNotEmpty()) quoteBuf.append('\n')
                quoteBuf.append(lines[i].trimStart().removePrefix(">").trimStart())
                i++
            }
            blocks.add(MarkdownBlock.Blockquote(quoteBuf.toString()))
        } else if (line.contains('|') && i + 1 < lines.size && isMarkdownTableSeparator(lines[i + 1])) {
            flushPara()
            val headers = splitMarkdownTableRow(line)
            val alignments = parseMarkdownTableAlignments(lines[i + 1])
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) {
                rows.add(splitMarkdownTableRow(lines[i]))
                i++
            }
            blocks.add(MarkdownBlock.Table(headers, rows, alignments))
        } else {
            paraBuf.appendLine(line)
            i++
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
    val linkColor = MaterialTheme.colorScheme.onSurface

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.HorizontalRule -> {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
                is MarkdownBlock.Blockquote -> {
                    val styled = remember(block.text, codeBg, inlineCodeColor, linkColor) {
                        formatInlineMarkdown(block.text, codeBg, inlineCodeColor, linkColor)
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                            Box(
                                modifier = Modifier
                                    .width(2.dp)
                                    .heightIn(min = 18.dp)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = styled,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    lineHeight = 20.sp,
                                    fontStyle = FontStyle.Italic
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                is MarkdownBlock.Table -> {
                    AskEmreMarkdownTable(
                        table = block,
                        codeBg = codeBg,
                        inlineCodeColor = inlineCodeColor,
                        linkColor = linkColor,
                        selectable = selectable,
                        onCopy = {
                            val tsv = buildString {
                                appendLine(block.headers.joinToString("\t"))
                                block.rows.forEach { r ->
                                    appendLine(block.headers.indices.joinToString("\t") { idx -> r.getOrNull(idx).orEmpty() })
                                }
                            }.trimEnd()
                            clipboard.setText(AnnotatedString(tsv))
                            Toast.makeText(context, "Table copied", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
                is MarkdownBlock.Code -> {
                    val normalizedLang = block.language.trim().lowercase()
                    val isMermaid = normalizedLang == "mermaid"
                    val isSvg = normalizedLang == "svg" ||
                        (normalizedLang in setOf("", "xml", "html") &&
                            block.content.trimStart().startsWith("<svg", ignoreCase = true))
                    if (isMermaid || isSvg) {
                        AskEmreDiagramBlock(
                            source = block.content,
                            isMermaid = isMermaid,
                            codeBg = codeBg,
                            selectable = selectable,
                            onCopy = {
                                clipboard.setText(AnnotatedString(block.content))
                                Toast.makeText(context, "Diagram source copied", Toast.LENGTH_SHORT).show()
                            }
                        )
                    } else {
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
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                ) {
                                    if (selectable) {
                                        SelectionContainer {
                                            Text(
                                                text = block.content,
                                                softWrap = false,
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
                                            softWrap = false,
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
                    }
                }
                is MarkdownBlock.Paragraph -> {
                    val styled = remember(block.text, codeBg, inlineCodeColor, linkColor) {
                        formatInlineMarkdown(block.text, codeBg, inlineCodeColor, linkColor)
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

@Composable
private fun AskEmreDiagramBlock(
    source: String,
    isMermaid: Boolean,
    codeBg: androidx.compose.ui.graphics.Color,
    selectable: Boolean,
    onCopy: () -> Unit
) {
    val context = LocalContext.current
    var showCode by remember(source) { mutableStateOf(false) }
    var showFullscreen by remember { mutableStateOf(false) }
    val bgColor = MaterialTheme.colorScheme.surfaceContainerLow
    val fgColor = MaterialTheme.colorScheme.onSurface
    val bgHex = remember(bgColor) { String.format(java.util.Locale.US, "#%06X", 0xFFFFFF and bgColor.toArgb()) }
    val fgHex = remember(fgColor) { String.format(java.util.Locale.US, "#%06X", 0xFFFFFF and fgColor.toArgb()) }
    val isDarkSurface = remember(bgColor) {
        val argb = bgColor.toArgb()
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        (0.299 * r + 0.587 * g + 0.114 * b) < 128.0
    }
    val hasLocalMermaidAsset = remember(context, isMermaid) {
        if (!isMermaid) false else runCatching {
            context.assets.open("mermaid.min.js").use { true }
        }.getOrDefault(false)
    }

    val htmlDoc = remember(source, isMermaid, bgHex, fgHex, isDarkSurface, hasLocalMermaidAsset) {
        buildDiagramHtmlDocument(
            source = source,
            isMermaid = isMermaid,
            bgHex = bgHex,
            fgHex = fgHex,
            isDark = isDarkSurface,
            hasLocalMermaidAsset = hasLocalMermaidAsset
        )
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isMermaid) "Mermaid Diagram" else "SVG Graphic",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (showCode) "Preview" else "Code",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { showCode = !showCode }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    if (!showCode) {
                        Text(
                            text = "Zoom",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { showFullscreen = true }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "Copy",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onCopy)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            )

            if (showCode) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(codeBg)
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    if (selectable) {
                        SelectionContainer {
                            Text(
                                text = source,
                                softWrap = false,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 18.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else {
                        Text(
                            text = source,
                            softWrap = false,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 18.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            } else {
                DiagramWebView(
                    html = htmlDoc,
                    enableJs = isMermaid,
                    allowZoom = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                )
            }
        }
    }

    if (showFullscreen) {
        Dialog(
            onDismissRequest = { showFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                color = bgColor,
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isMermaid) "Mermaid Diagram" else "SVG Graphic",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = fgColor
                        )
                        IconButton(onClick = { showFullscreen = false }) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Close diagram",
                                tint = fgColor
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    DiagramWebView(
                        html = htmlDoc,
                        enableJs = isMermaid,
                        allowZoom = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DiagramWebView(
    html: String,
    enableJs: Boolean,
    allowZoom: Boolean,
    modifier: Modifier = Modifier
) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.javaScriptEnabled = enableJs
                settings.domStorageEnabled = false
                settings.allowContentAccess = false
                settings.allowFileAccess = true
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = allowZoom
                settings.setSupportZoom(allowZoom)
                settings.builtInZoomControls = allowZoom
                settings.displayZoomControls = false
                webViewClient = WebViewClient()
                tag = html
                loadDataWithBaseURL("file:///android_asset/", html, "text/html", "UTF-8", null)
            }
        },
        update = { wv ->
            if (wv.tag != html) {
                wv.tag = html
                wv.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "UTF-8", null)
            }
        }
    )
}

private fun buildDiagramHtmlDocument(
    source: String,
    isMermaid: Boolean,
    bgHex: String,
    fgHex: String,
    isDark: Boolean,
    hasLocalMermaidAsset: Boolean
): String {
    if (!isMermaid) {
        return """
            <!DOCTYPE html><html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1.0">
            <style>
              html,body{margin:0;padding:12px;background:$bgHex;color:$fgHex;display:flex;justify-content:center;align-items:center;min-height:100%;box-sizing:border-box;}
              svg{max-width:100%;height:auto;display:block;}
            </style></head><body>$source</body></html>
        """.trimIndent()
    }
    val escaped = source
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
    val scriptSrc = if (hasLocalMermaidAsset) {
        "file:///android_asset/mermaid.min.js"
    } else {
        "https://cdn.jsdelivr.net/npm/mermaid@11/dist/mermaid.min.js"
    }
    val mermaidTheme = if (isDark) "dark" else "neutral"
    return """
        <!DOCTYPE html><html><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1.0">
        <style>
          html,body{margin:0;padding:12px;background:$bgHex;color:$fgHex;font-family:sans-serif;box-sizing:border-box;}
          .mermaid{display:flex;justify-content:center;overflow-x:auto;}
          .mermaid svg{max-width:100%;height:auto;}
          .fallback{font-family:monospace;font-size:12px;white-space:pre;overflow-x:auto;opacity:0.85;}
        </style>
        <script src="$scriptSrc" onerror="document.getElementById('m').className='fallback';"></script>
        </head><body>
        <div id="m" class="mermaid">$escaped</div>
        <script>
          if (window.mermaid) {
            mermaid.initialize({ startOnLoad: true, theme: '$mermaidTheme', securityLevel: 'strict' });
          }
        </script>
        </body></html>
    """.trimIndent()
}

@Composable
private fun AskEmreMarkdownTable(
    table: MarkdownBlock.Table,
    codeBg: androidx.compose.ui.graphics.Color,
    inlineCodeColor: androidx.compose.ui.graphics.Color,
    linkColor: androidx.compose.ui.graphics.Color,
    selectable: Boolean,
    onCopy: () -> Unit
) {
    val colCount = maxOf(table.headers.size, table.rows.maxOfOrNull { it.size } ?: 0)
    if (colCount == 0) return

    // Compute fixed per-column widths so every row aligns cleanly into a true grid
    val columnWidths = remember(table.headers, table.rows) {
        List(colCount) { colIdx ->
            val headerLen = table.headers.getOrNull(colIdx)?.length ?: 0
            val maxBodyLen = table.rows.maxOfOrNull { row ->
                row.getOrNull(colIdx)
                    ?.replace("**", "")
                    ?.replace("`", "")
                    ?.length ?: 0
            } ?: 0
            val maxChars = maxOf(headerLen, maxBodyLen)
            val estimated = (maxChars * 7.5f + 32f).dp
            estimated.coerceIn(92.dp, 220.dp)
        }
    }
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val totalTableWidth = remember(columnWidths) {
        columnWidths.fold(0.dp) { acc, w -> acc + w } + ((colCount - 1).coerceAtLeast(0) * 1).dp
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, dividerColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Compact header bar with row count & Copy pill (matches Code block chrome)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (table.rows.size == 1) "Table • 1 row" else "Table • ${table.rows.size} rows",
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
                        .clickable(onClick = onCopy)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            HorizontalDivider(thickness = 1.dp, color = dividerColor)

            // Horizontally scrollable grid with aligned columns and row striping
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                val tableGrid: @Composable () -> Unit = {
                    Column(modifier = Modifier.width(totalTableWidth)) {
                        // Header row
                        Row(
                            modifier = Modifier
                                .width(totalTableWidth)
                                .height(IntrinsicSize.Min)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        ) {
                            for (colIdx in 0 until colCount) {
                                if (colIdx > 0) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .width(1.dp)
                                            .background(dividerColor.copy(alpha = 0.55f))
                                    )
                                }
                                val rawHeader = table.headers.getOrNull(colIdx).orEmpty()
                                val styledHeader = remember(rawHeader, codeBg, inlineCodeColor, linkColor) {
                                    formatInlineMarkdown(rawHeader, codeBg, inlineCodeColor, linkColor)
                                }
                                Text(
                                    text = styledHeader,
                                    style = MaterialTheme.typography.labelMedium.copy(lineHeight = 18.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = table.alignments.getOrNull(colIdx) ?: TextAlign.Start,
                                    modifier = Modifier
                                        .width(columnWidths[colIdx])
                                        .padding(horizontal = 12.dp, vertical = 9.dp)
                                )
                            }
                        }

                        HorizontalDivider(
                            thickness = 1.dp,
                            color = dividerColor,
                            modifier = Modifier.width(totalTableWidth)
                        )

                        // Data rows
                        table.rows.forEachIndexed { rowIdx, row ->
                            val rowBg = if (rowIdx % 2 == 1) {
                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            }
                            Row(
                                modifier = Modifier
                                    .width(totalTableWidth)
                                    .height(IntrinsicSize.Min)
                                    .background(rowBg)
                            ) {
                                for (colIdx in 0 until colCount) {
                                    if (colIdx > 0) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .width(1.dp)
                                                .background(dividerColor.copy(alpha = 0.4f))
                                        )
                                    }
                                    val rawCell = row.getOrNull(colIdx).orEmpty()
                                    val styledCell = remember(rawCell, codeBg, inlineCodeColor, linkColor) {
                                        formatInlineMarkdown(rawCell, codeBg, inlineCodeColor, linkColor)
                                    }
                                    Text(
                                        text = styledCell,
                                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = table.alignments.getOrNull(colIdx) ?: TextAlign.Start,
                                        modifier = Modifier
                                            .width(columnWidths[colIdx])
                                            .padding(horizontal = 12.dp, vertical = 9.dp)
                                    )
                                }
                            }
                            if (rowIdx < table.rows.lastIndex) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = dividerColor.copy(alpha = 0.55f),
                                    modifier = Modifier.width(totalTableWidth)
                                )
                            }
                        }
                    }
                }
                if (selectable) {
                    SelectionContainer { tableGrid() }
                } else {
                    tableGrid()
                }
            }
        }
    }
}

private fun formatInlineMarkdown(
    text: String,
    codeBg: androidx.compose.ui.graphics.Color,
    codeFg: androidx.compose.ui.graphics.Color,
    linkColor: androidx.compose.ui.graphics.Color
): AnnotatedString = buildAnnotatedString {
    val lines = text.split('\n')
    lines.forEachIndexed { lineIdx, rawLine ->
        if (lineIdx > 0) append('\n')
        val leadingSpaces = rawLine.takeWhile { it == ' ' || it == '\t' }.length
        val indent = " ".repeat((leadingSpaces / 2).coerceAtMost(4) * 2)
        val trimmed = rawLine.trimStart()
        val headingLevel = when {
            trimmed.startsWith("### ") -> 3
            trimmed.startsWith("## ") -> 2
            trimmed.startsWith("# ") -> 1
            else -> 0
        }
        val cleanLine = when {
            headingLevel == 3 -> trimmed.removePrefix("### ")
            headingLevel == 2 -> trimmed.removePrefix("## ")
            headingLevel == 1 -> trimmed.removePrefix("# ")
            trimmed.startsWith("- ") -> "$indent• " + trimmed.removePrefix("- ")
            trimmed.startsWith("* ") -> "$indent• " + trimmed.removePrefix("* ")
            else -> rawLine
        }

        val lineStart = length
        if (!cleanLine.contains('*') && !cleanLine.contains('`') && !cleanLine.contains('[')) {
            append(cleanLine)
            if (headingLevel > 0) {
                val hSize = when (headingLevel) {
                    1 -> 19.sp
                    2 -> 17.sp
                    else -> 15.sp
                }
                addStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = hSize), lineStart, length)
            }
            return@forEachIndexed
        }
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
                cleanLine[i] == '[' -> {
                    val closeBracket = cleanLine.indexOf(']', i + 1)
                    if (closeBracket > i + 1 &&
                        closeBracket + 1 < cleanLine.length &&
                        cleanLine[closeBracket + 1] == '('
                    ) {
                        val closeParen = cleanLine.indexOf(')', closeBracket + 2)
                        if (closeParen > closeBracket + 2) {
                            val label = cleanLine.substring(i + 1, closeBracket)
                            val s = length
                            append(label)
                            addStyle(
                                SpanStyle(
                                    color = linkColor,
                                    fontWeight = FontWeight.Medium,
                                    textDecoration = TextDecoration.Underline
                                ),
                                s,
                                length
                            )
                            i = closeParen + 1
                            continue
                        }
                    }
                    append(cleanLine[i])
                    i++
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
                cleanLine[i] == '*' && i + 1 < cleanLine.length && !cleanLine[i + 1].isWhitespace() -> {
                    val end = cleanLine.indexOf('*', i + 1)
                    if (end > i + 1 && !cleanLine[end - 1].isWhitespace()) {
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
        if (headingLevel > 0) {
            val hSize = when (headingLevel) {
                1 -> 19.sp
                2 -> 17.sp
                else -> 15.sp
            }
            addStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = hSize), lineStart, length)
        }
    }
}

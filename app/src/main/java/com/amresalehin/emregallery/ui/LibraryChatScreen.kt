package com.amresalehin.emregallery.ui

import android.os.Environment
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.ai.LibraryRagEngine
import com.amresalehin.emregallery.ai.RagChatMessage
import com.amresalehin.emregallery.ai.RagCitation
import com.amresalehin.emregallery.asr.TranscriptStore
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.files.DocumentIndexStore
import com.amresalehin.emregallery.files.DocumentIndexingEngine
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryChatScreen(
    allMedia: List<MediaItem>,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var input by remember { mutableStateOf("") }
    var isThinking by remember { mutableStateOf(false) }
    var messages by remember {
        mutableStateOf(
            listOf(
                RagChatMessage(
                    id = "welcome",
                    isUser = false,
                    text = "Ask anything across your photos, OCR text, video speech transcripts, notes, people, and indexed local documents (PDF, DOCX, EPUB, Markdown).",
                    backendUsed = "Multimodal Local RAG"
                )
            )
        )
    }

    var indexedDocCount by remember { mutableIntStateOf(DocumentIndexStore.getInstance(context).indexedCount()) }
    var transcriptCount by remember { mutableIntStateOf(TranscriptStore.getInstance(context).indexedCount()) }
    var isIndexingDocs by remember { mutableStateOf(false) }
    var docIndexStatus by remember { mutableStateOf<String?>(null) }

    val starterPrompts = listOf(
        "Find receipts or invoices",
        "Summarize documents in Downloads",
        "Find whiteboard notes",
        "Videos mentioning project"
    )

    fun sendQuestion(q: String) {
        val clean = q.trim()
        if (clean.isEmpty() || isThinking) return
        val userMsg = RagChatMessage(id = "u_${System.currentTimeMillis()}", isUser = true, text = clean)
        val snapshotHistory = messages
        messages = messages + userMsg
        input = ""
        isThinking = true
        scope.launch {
            listState.animateScrollToItem(messages.lastIndex.coerceAtLeast(0))
            val reply = LibraryRagEngine.answerQuestion(
                context = context,
                question = clean,
                scopeMedia = allMedia,
                history = snapshotHistory
            )
            messages = messages + reply
            isThinking = false
            listState.animateScrollToItem(messages.lastIndex.coerceAtLeast(0))
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                title = {
                    Column {
                        Text("Ask Your Library", fontWeight = FontWeight.Bold)
                        Text(
                            "${allMedia.size} media · $transcriptCount transcripts · $indexedDocCount docs",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        enabled = !isIndexingDocs,
                        onClick = {
                            isIndexingDocs = true
                            docIndexStatus = "Scanning Documents & Downloads…"
                            scope.launch {
                                val dirs = listOf(
                                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                ).filter { it.isDirectory }
                                var newly = 0
                                for (dir in dirs) {
                                    val summary = DocumentIndexingEngine.indexDirectory(
                                        context = context,
                                        directory = dir,
                                        recursive = true
                                    ) { done, total, name ->
                                        docIndexStatus = "Indexing $done/$total: $name"
                                    }
                                    newly += summary.newlyIndexed
                                }
                                indexedDocCount = DocumentIndexStore.getInstance(context).indexedCount()
                                isIndexingDocs = false
                                docIndexStatus = null
                                Toast.makeText(
                                    context,
                                    "Indexed $newly new documents ($indexedDocCount total)",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isIndexingDocs) "Indexing…" else "Index Docs")
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 4.dp,
                modifier = Modifier.navigationBarsPadding().imePadding()
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (docIndexStatus != null) {
                        Text(
                            text = docIndexStatus.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            placeholder = { Text("Ask about photos, OCR, transcripts, docs…") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(24.dp),
                            maxLines = 3
                        )
                        FilledIconButton(
                            onClick = { sendQuestion(input) },
                            enabled = input.isNotBlank() && !isThinking
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (messages.size <= 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    starterPrompts.forEach { prompt ->
                        AssistChip(
                            onClick = { sendQuestion(prompt) },
                            label = { Text(prompt) },
                            leadingIcon = {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        )
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    RagMessageBubble(
                        message = msg,
                        onCitationClick = { citation ->
                            val media = citation.mediaItem
                            if (media != null) {
                                val related = msg.citations.mapNotNull { it.mediaItem }.ifEmpty { listOf(media) }
                                onOpenMedia(media, related)
                            } else if (citation.documentPath != null) {
                                Toast.makeText(
                                    context,
                                    "Document: ${File(citation.documentPath).name}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    )
                }
                if (isThinking) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Searching local indexes & synthesizing…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RagMessageBubble(
    message: RagChatMessage,
    onCitationClick: (RagCitation) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (message.isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (message.isUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            modifier = Modifier.widthIn(max = 340.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!message.isUser && message.backendUsed.isNotBlank()) {
                    Text(
                        text = message.backendUsed,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (message.isUser) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
            }
        }

        if (message.citations.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                message.citations.forEach { citation ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.clickable { onCitationClick(citation) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (citation.mediaItem != null) Icons.Default.Photo else Icons.Default.Description,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = citation.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 150.dp)
                                )
                                Text(
                                    text = citation.sourceKind,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

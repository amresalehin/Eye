package com.amresalehin.emregallery.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.amresalehin.emregallery.pkm.FileSidecarMeta
import com.amresalehin.emregallery.pkm.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.KnowledgeLinkStore
import com.amresalehin.emregallery.pkm.KnowledgeUri
import com.amresalehin.emregallery.pkm.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.SidecarTag
import com.amresalehin.emregallery.pkm.TagSpacesSidecarCodec
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeHit
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.pkm.VaultGroundedQaEngine
import com.amresalehin.emregallery.pkm.VaultQaAnswer
import com.amresalehin.emregallery.pkm.VaultActionType
import com.amresalehin.emregallery.pkm.VaultAssistantAction
import com.amresalehin.emregallery.pkm.VaultAssistantActions
import com.amresalehin.emregallery.pkm.VaultChatThread
import com.amresalehin.emregallery.pkm.VaultQaCitation
import com.amresalehin.emregallery.pkm.VaultQaTurn
import com.amresalehin.emregallery.pkm.VaultWorkspace
import com.amresalehin.emregallery.pkm.VaultWorkspaceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal fun isInAppEditableTextFile(file: File): Boolean {
    val ext = TagSpacesSidecarCodec.extractFileExtension(file.name)
    return ext in setOf("md", "markdown", "txt", "org")
}

@Composable
fun VaultFolderPickerDialog(
    currentPath: String,
    onDismiss: () -> Unit,
    onUpdated: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val storageRoot = remember {
        com.amresalehin.emregallery.files.FileExplorerEngine.primaryStorageRootPath()
    }
    val initialPath = remember(currentPath, storageRoot) {
        val currentDir = File(currentPath)
        if (currentPath.isNotBlank() &&
            currentDir.exists() &&
            currentDir.isDirectory &&
            currentDir.canRead() &&
            currentDir.absolutePath.startsWith(storageRoot)
        ) {
            currentDir.absolutePath
        } else {
            storageRoot
        }
    }

    FolderPickerDialog(
        initialPath = initialPath,
        title = "Vault Folder",
        onSelect = { chosen ->
            val trimmed = chosen.trim()
            if (trimmed.isEmpty()) return@FolderPickerDialog
            scope.launch {
                val success = withContext(Dispatchers.IO) {
                    runCatching {
                        val target = File(trimmed)
                        if (!target.exists()) target.mkdirs()
                        if (!target.exists() || !target.isDirectory) return@runCatching false
                        KnowledgeVaultManager.setCustomVaultRoot(context.applicationContext, target.absolutePath)
                        KnowledgeLinkEvents.notifyChanged()
                        true
                    }.getOrDefault(false)
                }
                if (success) {
                    Toast.makeText(context, "Vault folder updated", Toast.LENGTH_SHORT).show()
                    onUpdated()
                } else {
                    Toast.makeText(context, "Could not access folder", Toast.LENGTH_SHORT).show()
                }
            }
        },
        onDismiss = onDismiss
    )
}

@Composable
fun AddIndexedFolderDialog(
    onDismiss: () -> Unit,
    onAdded: (File) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val storageRoot = remember {
        com.amresalehin.emregallery.files.FileExplorerEngine.primaryStorageRootPath()
    }

    FolderPickerDialog(
        initialPath = storageRoot,
        title = "Add Local Folder",
        onSelect = { chosen ->
            val trimmed = chosen.trim()
            if (trimmed.isEmpty()) return@FolderPickerDialog
            scope.launch {
                val addedDir = withContext(Dispatchers.IO) {
                    val dir = File(trimmed)
                    if (KnowledgeVaultManager.addIndexedFolder(context.applicationContext, dir.absolutePath)) {
                        dir
                    } else {
                        null
                    }
                }
                if (addedDir != null) {
                    Toast.makeText(context, "Added ${addedDir.name}", Toast.LENGTH_SHORT).show()
                    onAdded(addedDir)
                } else {
                    Toast.makeText(context, "Folder not found or inaccessible", Toast.LENGTH_SHORT).show()
                }
            }
        },
        onDismiss = onDismiss
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileSidecarEditorDialog(
    file: File,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {},
    onSavedPaths: ((List<String>) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var existingMeta by remember { mutableStateOf<FileSidecarMeta?>(null) }
    var tags by remember { mutableStateOf<List<String>>(emptyList()) }
    var newTagInput by remember { mutableStateOf("") }
    var descriptionText by remember { mutableStateOf("") }
    val isDir = remember(file.absolutePath) { file.isDirectory }
    var embedInFilename by remember(file.absolutePath) {
        mutableStateOf(!file.isDirectory && TagSpacesSidecarCodec.extractFilenameTags(file.name).isNotEmpty())
    }
    var hadFilenameTags by remember(file.absolutePath) {
        mutableStateOf(!file.isDirectory && TagSpacesSidecarCodec.extractFilenameTags(file.name).isNotEmpty())
    }

    LaunchedEffect(file.absolutePath) {
        isLoading = true
        val loaded = withContext(Dispatchers.IO) {
            val sidecar = TagSpacesSidecarCodec.readFileSidecar(file)
            val filenameTags = if (file.isDirectory) emptyList() else TagSpacesSidecarCodec.extractFilenameTags(file.name)
            val mergedTags = buildList {
                sidecar?.tags?.forEach { add(it.title) }
                addAll(filenameTags)
            }.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.distinct()
            Triple(sidecar, mergedTags, sidecar?.description.orEmpty())
        }
        existingMeta = loaded.first
        tags = loaded.second
        descriptionText = loaded.third
        isLoading = false
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Column {
                Text(
                    text = if (isDir) "Folder Tags & Note" else "Tags & Note",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (tags.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            tags.forEach { tag ->
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                    ),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { tags = tags.filterNot { it == tag } }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            text = "#$tag",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "Remove tag",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = newTagInput,
                            onValueChange = { newTagInput = it },
                            placeholder = { Text("Add tag") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                val cleaned = TagSpacesSidecarCodec.sanitizeTagTitle(
                                    newTagInput.trim().removePrefix("#")
                                )
                                if (!cleaned.isNullOrBlank() && cleaned !in tags) {
                                    tags = tags + cleaned
                                }
                                newTagInput = ""
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = "Add tag",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    if (!isDir) {
                        val previewName = remember(file.name, tags, embedInFilename) {
                            if (embedInFilename) {
                                TagSpacesSidecarCodec.generateTaggedFileName(file.name, tags)
                            } else {
                                TagSpacesSidecarCodec.stripFilenameTags(file.name)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "Embed tags in filename",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = previewName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = embedInFilename,
                                onCheckedChange = { embedInFilename = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = MaterialTheme.colorScheme.inverseOnSurface,
                                    checkedTrackColor = MaterialTheme.colorScheme.inverseSurface,
                                    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant
                                )
                            )
                        }
                    }

                    OutlinedTextField(
                        value = descriptionText,
                        onValueChange = { descriptionText = it },
                        placeholder = { Text("Markdown description, [[wikilinks]], or notes…") },
                        minLines = 3,
                        maxLines = 6,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isSaving || isLoading) return@Button
                    val pendingTag = TagSpacesSidecarCodec.sanitizeTagTitle(
                        newTagInput.trim().removePrefix("#")
                    )
                    val finalTags = if (!pendingTag.isNullOrBlank() && pendingTag !in tags) {
                        tags + pendingTag
                    } else {
                        tags
                    }
                    isSaving = true
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            var targetFile = file
                            if (!isDir && (embedInFilename || hadFilenameTags)) {
                                val desiredName = if (embedInFilename) {
                                    TagSpacesSidecarCodec.generateTaggedFileName(file.name, finalTags)
                                } else {
                                    TagSpacesSidecarCodec.stripFilenameTags(file.name)
                                }
                                if (desiredName.isNotBlank() && desiredName != file.name) {
                                    val candidate = File(file.parentFile, desiredName)
                                    if (!candidate.exists() && file.renameTo(candidate)) {
                                        TagSpacesSidecarCodec.syncSidecarOnRename(file, candidate)
                                        targetFile = candidate
                                    }
                                }
                            }
                            val base = existingMeta ?: FileSidecarMeta()
                            val updated = base.copy(
                                tags = finalTags.map { SidecarTag(title = it) },
                                description = descriptionText.trim(),
                                lastUpdated = System.currentTimeMillis()
                            )
                            val ok = TagSpacesSidecarCodec.writeFileSidecar(targetFile, updated)
                            if (ok) {
                                val appCtx = context.applicationContext
                                val ext = TagSpacesSidecarCodec.extractFileExtension(targetFile.name)
                                val isVaultNote = !targetFile.isDirectory &&
                                    (ext == "md" || ext == "markdown") &&
                                    UnifiedKnowledgeIndexer.isPathInsideRoot(
                                        targetFile.absolutePath,
                                        KnowledgeVaultManager.resolveVaultRoot(appCtx).absolutePath
                                    )
                                val uri = if (isVaultNote) {
                                    KnowledgeUri.forNote(targetFile.absolutePath)
                                } else {
                                    KnowledgeUri.forFile(targetFile.absolutePath)
                                }
                                val combined = buildString {
                                    append(descriptionText.trim())
                                    if (finalTags.isNotEmpty()) {
                                        append("\n")
                                        append(finalTags.joinToString(" ") { "#$it" })
                                    }
                                }
                                KnowledgeLinkStore.getInstance(appCtx)
                                    .syncLinksFromText(uri, combined)
                                KnowledgeLinkEvents.notifyChanged()
                                if (!targetFile.isDirectory) {
                                    runCatching { UnifiedKnowledgeIndexer.indexSingleFile(appCtx, targetFile) }
                                }
                            }
                            ok to listOf(file.absolutePath, targetFile.absolutePath).distinct()
                        }
                        val ok = saved.first
                        val affectedPaths = saved.second
                        isSaving = false
                        Toast.makeText(
                            context,
                            if (ok) "Saved sidecar metadata" else "Could not write sidecar",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (ok) {
                            onSavedPaths?.invoke(affectedPaths)
                            onSaved()
                            onDismiss()
                        }
                    }
                },
                enabled = !isLoading && !isSaving,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text(if (isSaving) "Saving…" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = { if (!isSaving) onDismiss() }) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

@Composable
fun InAppMarkdownNoteDialog(
    file: File,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {}
) {
    val context = LocalContext.current
    val entry = remember(file.absolutePath) {
        com.amresalehin.emregallery.files.FileExplorerEngine.toFileEntry(file)
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        FileViewerScreen(
            request = FileViewerRequest(
                entry = entry,
                mode = FileViewerMode.TEXT
            ),
            onBack = onDismiss,
            onShowMessage = { msg ->
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            },
            onFilesChanged = { onSaved() }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VaultSearchHitsSection(
    hits: List<UnifiedKnowledgeHit>,
    isVaultOnlyMode: Boolean,
    query: String = "",
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val workspaceStore = remember(context) { VaultWorkspaceStore.getInstance(context) }

    var activeNoteFile by remember { mutableStateOf<File?>(null) }
    var workspaces by remember { mutableStateOf<List<VaultWorkspace>>(emptyList()) }
    var activeWorkspaceId by remember { mutableStateOf(VaultWorkspace.DEFAULT_WORKSPACE_ID) }
    var workspaceThreads by remember { mutableStateOf<List<VaultChatThread>>(emptyList()) }
    var activeThreadId by remember { mutableStateOf<String?>(null) }
    var showWorkspaceEditor by remember { mutableStateOf(false) }
    var editingWorkspace by remember { mutableStateOf<VaultWorkspace?>(null) }
    var showThreadHistory by remember { mutableStateOf(false) }
    var tagCitationsTarget by remember { mutableStateOf<List<VaultQaCitation>?>(null) }
    var runningActionKey by remember { mutableStateOf<String?>(null) }

    // Optional scope token: "tag:<name>" or "folder:<name>", null means All hits
    var selectedScope by remember(query) { mutableStateOf<String?>(null) }
    var qaTurns by remember(query, selectedScope, activeWorkspaceId) { mutableStateOf<List<VaultQaTurn>>(emptyList()) }
    var followUpInput by remember(query, selectedScope, activeWorkspaceId) { mutableStateOf("") }
    var isAskingQa by remember(query, selectedScope, activeWorkspaceId) { mutableStateOf(false) }

    LaunchedEffect(workspaceStore) {
        workspaces = withContext(Dispatchers.IO) { workspaceStore.listWorkspaces() }
    }

    LaunchedEffect(workspaceStore, activeWorkspaceId) {
        workspaceThreads = withContext(Dispatchers.IO) { workspaceStore.listThreads(activeWorkspaceId) }
        activeThreadId = null
    }

    val activeWorkspace = remember(workspaces, activeWorkspaceId) {
        workspaces.firstOrNull { it.id == activeWorkspaceId }
            ?: workspaces.firstOrNull()
            ?: VaultWorkspace(id = VaultWorkspace.DEFAULT_WORKSPACE_ID, name = "All Vault")
    }

    if (hits.isEmpty() && !isVaultOnlyMode) return

    val scopeOptions = remember(hits) {
        val folders = hits.mapNotNull { hit ->
            KnowledgeUri.extractLocalPath(hit.uri)?.let { File(it).parentFile?.name }?.takeIf { it.isNotBlank() }
        }.distinct()
        val tags = hits.flatMap { it.tags }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        buildList {
            if (folders.size >= 2) {
                folders.take(4).forEach { add("folder:$it" to it) }
            }
            tags.take(5).forEach { add("tag:$it" to "#$it") }
        }
    }

    val scopedHits = remember(hits, selectedScope, activeWorkspace) {
        val workspaceFiltered = if (activeWorkspace.pinnedFolders.isNotEmpty() || activeWorkspace.pinnedFiles.isNotEmpty()) {
            val folderPaths = activeWorkspace.pinnedFolders.map { File(it).absolutePath }
            val filePaths = activeWorkspace.pinnedFiles.mapTo(HashSet()) { File(it).absolutePath }
            hits.filter { hit ->
                val path = KnowledgeUri.extractLocalPath(hit.uri) ?: return@filter false
                path in filePaths || folderPaths.any { root -> UnifiedKnowledgeIndexer.isPathInsideRoot(path, root) }
            }.ifEmpty { hits }
        } else {
            hits
        }
        val active = selectedScope ?: return@remember workspaceFiltered
        when {
            active.startsWith("tag:") -> {
                val t = active.removePrefix("tag:")
                workspaceFiltered.filter { hit -> hit.tags.any { it.equals(t, ignoreCase = true) } }
            }
            active.startsWith("folder:") -> {
                val f = active.removePrefix("folder:")
                workspaceFiltered.filter { hit ->
                    KnowledgeUri.extractLocalPath(hit.uri)?.let { File(it).parentFile?.name }
                        .equals(f, ignoreCase = true)
                }
            }
            else -> workspaceFiltered
        }.ifEmpty { workspaceFiltered }
    }

    fun openCitationFile(file: File) {
        if (!file.exists()) return
        if (isInAppEditableTextFile(file)) {
            activeNoteFile = file
        } else {
            runCatching {
                val contentUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "*/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(intent)
            }.onFailure {
                Toast.makeText(context, "Vault file: ${file.name}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun submitVaultQuestion(questionText: String, appendToThread: Boolean) {
        val cleanQ = questionText.trim()
        if (cleanQ.isEmpty() || isAskingQa) return
        val history = if (appendToThread) {
            qaTurns.map { it.question to it.answer.answerText }
        } else {
            emptyList()
        }
        val currentWorkspace = activeWorkspace
        val existingThreadId = if (appendToThread) activeThreadId else null
        isAskingQa = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                VaultGroundedQaEngine.answer(
                    context = context.applicationContext,
                    query = cleanQ,
                    vaultHits = scopedHits,
                    conversationHistory = history,
                    workspace = currentWorkspace
                )
            }
            val newTurn = VaultQaTurn(question = cleanQ, answer = result)
            val savedThreadId = withContext(Dispatchers.IO) {
                val tid = existingThreadId ?: workspaceStore.createThread(
                    workspaceId = currentWorkspace.id,
                    title = cleanQ
                ).id
                workspaceStore.appendTurn(tid, newTurn)
                tid
            }
            activeThreadId = savedThreadId
            qaTurns = if (appendToThread) qaTurns + newTurn else listOf(newTurn)
            if (appendToThread) followUpInput = ""
            workspaceThreads = withContext(Dispatchers.IO) {
                workspaceStore.listThreads(currentWorkspace.id)
            }
            isAskingQa = false
        }
    }

    fun runAssistantAction(actionKey: String, turn: VaultQaTurn, action: VaultAssistantAction) {
        if (runningActionKey != null) return
        runningActionKey = actionKey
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
            runningActionKey = null
            Toast.makeText(context, outcome.message, Toast.LENGTH_SHORT).show()
            if (outcome.success && action.type == VaultActionType.SAVE_AS_NOTE && outcome.createdFile != null) {
                activeNoteFile = outcome.createdFile
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (isVaultOnlyMode) "Vault & Notes" else "From Vault",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${scopedHits.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (query.isNotBlank() && (scopedHits.isNotEmpty() || activeWorkspace.pinnedFolders.isNotEmpty() || activeWorkspace.pinnedFiles.isNotEmpty())) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(enabled = !isAskingQa) {
                            submitVaultQuestion(query, appendToThread = false)
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        if (isAskingQa) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.5.dp,
                                color = MaterialTheme.colorScheme.inverseOnSurface
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (isAskingQa) "Thinking…" else "Ask ${activeWorkspace.name.take(14)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.inverseOnSurface
                        )
                    }
                }
            }
        }

        // AI Workspaces & Saved Chats bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val displayedWorkspaces = workspaces.ifEmpty { listOf(activeWorkspace) }
            displayedWorkspaces.forEach { ws ->
                val isSelected = ws.id == activeWorkspace.id
                Surface(
                    shape = CircleShape,
                    color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            activeWorkspaceId = ws.id
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = ws.name,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (ws.pinnedFolders.isNotEmpty() || ws.pinnedFiles.isNotEmpty()) {
                            val pinCount = ws.pinnedFolders.size + ws.pinnedFiles.size
                            Text(
                                text = "·$pinCount",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.78f)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable {
                        editingWorkspace = activeWorkspace
                        showWorkspaceEditor = true
                    }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Edit workspace",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "Configure",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable {
                        editingWorkspace = null
                        showWorkspaceEditor = true
                    }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = "New workspace",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "Workspace",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (workspaceThreads.isNotEmpty()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { showThreadHistory = true }
                ) {
                    Text(
                        text = "Chats (${workspaceThreads.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        if (scopeOptions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val allSelected = selectedScope == null
                Surface(
                    shape = CircleShape,
                    color = if (allSelected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { selectedScope = null }
                ) {
                    Text(
                        text = "All",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (allSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                scopeOptions.forEach { (token, label) ->
                    val isSelected = selectedScope == token
                    Surface(
                        shape = CircleShape,
                        color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { selectedScope = if (isSelected) null else token }
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        if (qaTurns.isNotEmpty()) {
            val latestEngine = qaTurns.last().answer.engineLabel
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "${activeWorkspace.name} · $latestEngine",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                qaTurns = emptyList()
                                activeThreadId = null
                                followUpInput = ""
                            },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Close chat",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    qaTurns.forEachIndexed { turnIdx, turn ->
                        if (turnIdx > 0) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            )
                            Text(
                                text = turn.question,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = turn.answer.answerText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (turn.answer.citations.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                turn.answer.citations.forEach { citation ->
                                    val file = citation.localPath?.let { File(it) }?.takeIf { it.exists() }
                                    val sectionSuffix = citation.sectionLabel
                                        ?.takeIf { it.isNotBlank() }
                                        ?.let { " · $it" }
                                        .orEmpty()
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                        ),
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable(enabled = file != null) {
                                                if (file != null) openCitationFile(file)
                                            }
                                    ) {
                                        Text(
                                            text = "[${citation.index}] ${citation.title}$sectionSuffix",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Actionable PKM tool pills for each assistant turn
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val saveKey = "save:$turnIdx"
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(enabled = runningActionKey == null) {
                                        runAssistantAction(
                                            actionKey = saveKey,
                                            turn = turn,
                                            action = VaultAssistantAction(
                                                type = VaultActionType.SAVE_AS_NOTE,
                                                label = "Save Note"
                                            )
                                        )
                                    }
                            ) {
                                Text(
                                    text = if (runningActionKey == saveKey) "Saving…" else "Save Note",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }

                            val dailyKey = "daily:$turnIdx"
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(enabled = runningActionKey == null) {
                                        runAssistantAction(
                                            actionKey = dailyKey,
                                            turn = turn,
                                            action = VaultAssistantAction(
                                                type = VaultActionType.APPEND_TO_DAILY,
                                                label = "Daily Note"
                                            )
                                        )
                                    }
                            ) {
                                Text(
                                    text = if (runningActionKey == dailyKey) "Adding…" else "Daily Note",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }

                            if (turn.answer.citations.any { !it.localPath.isNullOrBlank() }) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(enabled = runningActionKey == null) {
                                            tagCitationsTarget = turn.answer.citations
                                        }
                                ) {
                                    Text(
                                        text = "Tag Sources",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            turn.answer.suggestedActions.forEachIndexed { actionIdx, suggested ->
                                val key = "ai:$turnIdx:$actionIdx"
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.inverseSurface,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(enabled = runningActionKey == null) {
                                            runAssistantAction(key, turn, suggested)
                                        }
                                ) {
                                    Text(
                                        text = if (runningActionKey == key) "Running…" else suggested.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.inverseOnSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = followUpInput,
                            onValueChange = { followUpInput = it },
                            placeholder = { Text("Ask a follow-up…", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            textStyle = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { submitVaultQuestion(followUpInput, appendToThread = true) },
                            enabled = !isAskingQa && followUpInput.isNotBlank()
                        ) {
                            if (isAskingQa) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 1.5.dp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                    contentDescription = "Send follow-up",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        val visibleHits = if (isVaultOnlyMode) scopedHits else scopedHits.take(4)
        visibleHits.forEach { hit ->
            val localPath = KnowledgeUri.extractLocalPath(hit.uri)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = !localPath.isNullOrBlank()) {
                        val file = localPath?.let { File(it) } ?: return@clickable
                        openCitationFile(file)
                    }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = hit.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (hit.snippet.isNotBlank()) {
                        Text(
                            text = hit.snippet,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (hit.tags.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = hit.tags.take(4).joinToString("  ") { "#$it" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    if (showWorkspaceEditor) {
        VaultWorkspaceEditorDialog(
            existing = editingWorkspace,
            onDismiss = { showWorkspaceEditor = false },
            onSave = { name, systemPrompt, pinnedFolders ->
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        workspaceStore.saveWorkspace(
                            id = editingWorkspace?.id,
                            name = name,
                            systemPrompt = systemPrompt,
                            pinnedFolders = pinnedFolders,
                            pinnedFiles = editingWorkspace?.pinnedFiles.orEmpty()
                        )
                    }
                    workspaces = withContext(Dispatchers.IO) { workspaceStore.listWorkspaces() }
                    activeWorkspaceId = saved.id
                    showWorkspaceEditor = false
                }
            },
            onDelete = editingWorkspace?.takeIf { !it.isDefault }?.let { wsToDelete ->
                {
                    scope.launch {
                        withContext(Dispatchers.IO) { workspaceStore.deleteWorkspace(wsToDelete.id) }
                        workspaces = withContext(Dispatchers.IO) { workspaceStore.listWorkspaces() }
                        activeWorkspaceId = VaultWorkspace.DEFAULT_WORKSPACE_ID
                        showWorkspaceEditor = false
                    }
                }
            }
        )
    }

    if (showThreadHistory) {
        VaultChatHistoryDialog(
            workspaceName = activeWorkspace.name,
            threads = workspaceThreads,
            activeThreadId = activeThreadId,
            onDismiss = { showThreadHistory = false },
            onSelectThread = { thread ->
                scope.launch {
                    val loaded = withContext(Dispatchers.IO) { workspaceStore.loadTurns(thread.id) }
                    activeThreadId = thread.id
                    qaTurns = loaded
                    showThreadHistory = false
                }
            },
            onDeleteThread = { thread ->
                scope.launch {
                    withContext(Dispatchers.IO) { workspaceStore.deleteThread(thread.id) }
                    workspaceThreads = withContext(Dispatchers.IO) { workspaceStore.listThreads(activeWorkspace.id) }
                    if (activeThreadId == thread.id) {
                        activeThreadId = null
                        qaTurns = emptyList()
                    }
                }
            },
            onNewChat = {
                activeThreadId = null
                qaTurns = emptyList()
                followUpInput = ""
                showThreadHistory = false
            }
        )
    }

    tagCitationsTarget?.let { citationsToTag ->
        VaultTagCitedFilesDialog(
            fileCount = citationsToTag.mapNotNull { it.localPath }.distinct().size,
            onDismiss = { tagCitationsTarget = null },
            onApplyTags = { rawInput ->
                val tags = rawInput.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                tagCitationsTarget = null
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

    activeNoteFile?.let { file ->
        InAppMarkdownNoteDialog(
            file = file,
            onDismiss = { activeNoteFile = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VaultWorkspaceEditorDialog(
    existing: VaultWorkspace?,
    onDismiss: () -> Unit,
    onSave: (name: String, systemPrompt: String, pinnedFolders: List<String>) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var systemPrompt by remember(existing) { mutableStateOf(existing?.systemPrompt.orEmpty()) }
    var selectedFolders by remember(existing) { mutableStateOf(existing?.pinnedFolders.orEmpty().toSet()) }

    val availableFolders = remember(context) {
        buildList {
            KnowledgeVaultManager.getAllKnowledgeRoots(context).forEach { (dir, isVault) ->
                if (dir.exists() && dir.isDirectory) {
                    add(dir.absolutePath to (if (isVault) "Vault Root" else dir.name))
                    if (isVault) {
                        dir.listFiles()
                            ?.filter { it.isDirectory && !UnifiedKnowledgeIndexer.isIgnoredDirectoryName(it.name) }
                            ?.sortedBy { it.name.lowercase() }
                            ?.take(12)
                            ?.forEach { sub -> add(sub.absolutePath to "Vault/${sub.name}") }
                    }
                }
            }
        }.distinctBy { it.first }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = when {
                    existing == null -> "New AI Workspace"
                    existing.isDefault -> "Configure All Vault"
                    else -> "Edit Workspace"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (existing?.isDefault != true) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Workspace name") },
                        placeholder = { Text("e.g., Medical Notes, Research") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = { Text("Custom system prompt (optional)") },
                    placeholder = { Text("e.g., Answer concisely with bullet points and cite exact sections.") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                if (existing?.isDefault != true && availableFolders.isNotEmpty()) {
                    Text(
                        text = "Pinned folders (optional scope)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        availableFolders.forEach { (path, label) ->
                            val isSelected = path in selectedFolders
                            Surface(
                                shape = CircleShape,
                                color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        selectedFolders = if (isSelected) selectedFolders - path else selectedFolders + path
                                    }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, systemPrompt, selectedFolders.toList()) },
                enabled = existing?.isDefault == true || name.isNotBlank(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}

@Composable
internal fun VaultChatHistoryDialog(
    workspaceName: String,
    threads: List<VaultChatThread>,
    activeThreadId: String?,
    onDismiss: () -> Unit,
    onSelectThread: (VaultChatThread) -> Unit,
    onDeleteThread: (VaultChatThread) -> Unit,
    onNewChat: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "$workspaceName Chats",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (threads.isEmpty()) {
                    Text(
                        text = "No saved chats in this workspace yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    threads.forEach { thread ->
                        val isCurrent = thread.id == activeThreadId
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrent) {
                                MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.12f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectThread(thread) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = thread.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${thread.turnCount} ${if (thread.turnCount == 1) "turn" else "turns"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteThread(thread) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Delete chat",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onNewChat,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text("New Chat")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
internal fun VaultTagCitedFilesDialog(
    fileCount: Int,
    onDismiss: () -> Unit,
    onApplyTags: (String) -> Unit
) {
    var tagsInput by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Tag $fileCount Cited ${if (fileCount == 1) "Source" else "Sources"}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            OutlinedTextField(
                value = tagsInput,
                onValueChange = { tagsInput = it },
                label = { Text("Tags (comma-separated)") },
                placeholder = { Text("e.g., high-yield, review") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onApplyTags(tagsInput) },
                enabled = tagsInput.isNotBlank(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

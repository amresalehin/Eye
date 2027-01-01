package com.amresalehin.emre.notes

import com.amresalehin.emre.core.ui.EmreTextField
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.IndexedKnowledgeDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.files.explorer.FileViewerMode
import com.amresalehin.emre.files.explorer.FileViewerRequest
import com.amresalehin.emre.files.explorer.FileViewerScreen
import com.amresalehin.emre.files.duplicates.FolderPickerDialog
import com.amresalehin.emre.ai.agent.*
import com.amresalehin.emre.ai.documents.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.CheckCircle

internal fun isInAppEditableTextFile(file: File): Boolean {
    val ext = SidecarTagCodec.extractFileExtension(file.name)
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
        com.amresalehin.emre.files.explorer.FileExplorerEngine.primaryStorageRootPath()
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
        title = "Notes Folder",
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
                    Toast.makeText(context, "Notes folder updated", Toast.LENGTH_SHORT).show()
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
        com.amresalehin.emre.files.explorer.FileExplorerEngine.primaryStorageRootPath()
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
        mutableStateOf(!file.isDirectory && SidecarTagCodec.extractFilenameTags(file.name).isNotEmpty())
    }
    var hadFilenameTags by remember(file.absolutePath) {
        mutableStateOf(!file.isDirectory && SidecarTagCodec.extractFilenameTags(file.name).isNotEmpty())
    }

    LaunchedEffect(file.absolutePath) {
        isLoading = true
        val loaded = withContext(Dispatchers.IO) {
            val sidecar = SidecarTagCodec.readFileSidecar(file)
            val filenameTags = if (file.isDirectory) emptyList() else SidecarTagCodec.extractFilenameTags(file.name)
            val mergedTags = buildList {
                sidecar?.tags?.forEach { add(it.title) }
                addAll(filenameTags)
            }.mapNotNull { SidecarTagCodec.sanitizeTagTitle(it) }.distinct()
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
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                                            text = tag,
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
                        EmreTextField(
                            value = newTagInput,
                            onValueChange = { newTagInput = it },
                            placeholder = { Text("Add tag") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                val cleaned = SidecarTagCodec.sanitizeTagTitle(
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
                                SidecarTagCodec.generateTaggedFileName(file.name, tags)
                            } else {
                                SidecarTagCodec.stripFilenameTags(file.name)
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
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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

                    EmreTextField(
                        value = descriptionText,
                        onValueChange = { descriptionText = it },
                        placeholder = { Text("Markdown description, [[wikilinks]], or notes…") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isSaving || isLoading) return@Button
                    val pendingTag = SidecarTagCodec.sanitizeTagTitle(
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
                                    SidecarTagCodec.generateTaggedFileName(file.name, finalTags)
                                } else {
                                    SidecarTagCodec.stripFilenameTags(file.name)
                                }
                                if (desiredName.isNotBlank() && desiredName != file.name) {
                                    val candidate = File(file.parentFile, desiredName)
                                    if (!candidate.exists() && file.renameTo(candidate)) {
                                        SidecarTagCodec.syncSidecarOnRename(file, candidate)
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
                            val ok = SidecarTagCodec.writeFileSidecar(targetFile, updated)
                            if (ok) {
                                val appCtx = context.applicationContext
                                val ext = SidecarTagCodec.extractFileExtension(targetFile.name)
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
        com.amresalehin.emre.files.explorer.FileExplorerEngine.toFileEntry(file)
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
internal fun VaultWorkspaceEditorDialog(
    existing: VaultWorkspace?,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        systemPrompt: String,
        pinnedFolders: List<String>,
        pinnedFiles: List<String>,
        temperature: Float,
        similarityThreshold: Float,
        historyDepth: Int,
        chatMode: String,
        topN: Int,
        vectorSearchMode: String,
        queryRefusalResponse: String
    ) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var systemPrompt by remember(existing) { mutableStateOf(existing?.systemPrompt.orEmpty()) }
    var selectedFolders by remember(existing) { mutableStateOf(existing?.pinnedFolders.orEmpty().toSet()) }
    var pinnedFiles by remember(existing) { mutableStateOf(existing?.pinnedFiles.orEmpty()) }
    var temperature by remember(existing) { mutableStateOf((existing?.temperature ?: 0.6f).coerceIn(0f, 1f)) }
    val scope = rememberCoroutineScope()
    var similarityThreshold by remember(existing) {
        mutableStateOf((existing?.similarityThreshold ?: 0.25f).coerceIn(0f, 0.9f))
    }
    var historyDepth by remember(existing) { mutableStateOf((existing?.historyDepth ?: 12).coerceIn(2, 128)) }
    var chatMode by remember(existing) {
        mutableStateOf(
            if (existing?.isStrictQueryMode == true) VaultWorkspace.MODE_QUERY else VaultWorkspace.MODE_CHAT
        )
    }
    var topN by remember(existing) { mutableStateOf((existing?.topN ?: VaultWorkspace.DEFAULT_TOP_N).coerceIn(1, 64)) }
    var vectorSearchMode by remember(existing) {
        mutableStateOf(
            if (existing?.usesReranker == true) VaultWorkspace.SEARCH_MODE_RERANK else VaultWorkspace.SEARCH_MODE_DEFAULT
        )
    }
    var queryRefusalResponse by remember(existing) { mutableStateOf(existing?.queryRefusalResponse.orEmpty()) }
    var attachedDocs by remember(existing) { mutableStateOf<List<WorkspaceDocument>>(emptyList()) }
    var libraryDocs by remember(existing) { mutableStateOf<List<IndexedKnowledgeDoc>>(emptyList()) }
    var showAddDocMenu by remember { mutableStateOf(false) }
    var docsTick by remember { mutableStateOf(0) }

    LaunchedEffect(existing?.id, docsTick) {
        val wsId = existing?.id
        if (wsId != null && !existing.isDefault) {
            val loaded = withContext(Dispatchers.IO) {
                val wsStore = VaultWorkspaceStore.getInstance(context)
                val profile = SemanticIndexingSettings.getSelectedProfile(context)
                val attached = wsStore.listWorkspaceDocuments(wsId)
                val kbCfg = com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings.load(context)
                val includeMedia = com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isMediaKnowledgeEnabled(kbCfg)
                val library = runCatching {
                    MediaKnowledgeStore.getInstance(context).listIndexedDocuments(
                        modelId = profile.knowledgeModelId,
                        onlyFilesAndNotes = !includeMedia,
                        limit = Int.MAX_VALUE
                    ).filter { doc ->
                        !includeMedia ||
                            doc.mediaUri.startsWith("file://", ignoreCase = true) ||
                            doc.mediaUri.startsWith("note://", ignoreCase = true) ||
                            com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isSynthesizedMediaFingerprint(doc.fileFingerprint)
                    }
                }.getOrDefault(emptyList())
                attached to library
            }
            attachedDocs = loaded.first
            libraryDocs = loaded.second
        }
    }
    var availableFolders by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    LaunchedEffect(context) {
        availableFolders = withContext(Dispatchers.IO) {
            buildList {
                val extRoot = KnowledgeVaultManager.resolveFullExternalStorageRoot()
                if (extRoot != null && extRoot.exists() && extRoot.isDirectory) {
                    extRoot.listFiles()
                        ?.filter {
                            it.isDirectory &&
                                it.canRead() &&
                                !it.name.startsWith(".") &&
                                !UnifiedKnowledgeIndexer.isIgnoredDirectoryName(it.name)
                        }
                        ?.sortedBy { it.name.lowercase() }
                        ?.take(24)
                        ?.forEach { sub -> add(sub.absolutePath to sub.name) }
                }
                KnowledgeVaultManager.getIndexedFolders(context).forEach { dir ->
                    if (dir.exists() && dir.isDirectory) {
                        add(dir.absolutePath to dir.name)
                    }
                }
            }.distinctBy { it.first }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = when {
                    existing == null -> "New AI Workspace"
                    existing.isDefault -> "Configure All Storage"
                    else -> "Edit Workspace"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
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
                    EmreTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Workspace name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                EmreTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = { Text("Workspace instructions (optional)") },
                    supportingText = { Text("Appended after your global Ask Emre instructions for this workspace.") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Workspace mode",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FileToolScrollableChoicePillRow(
                        options = listOf(VaultWorkspace.MODE_CHAT, VaultWorkspace.MODE_QUERY),
                        selectedOption = chatMode,
                        labelFor = { mode ->
                            if (mode == VaultWorkspace.MODE_QUERY) "Query (Docs only)" else "Chat"
                        },
                        onSelect = { chatMode = it }
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Temperature",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = String.format(Locale.US, "%.2f", temperature),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val globalQaTemp = remember(context) {
                        com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings.load(context).qaTemperature
                    }
                    Text(
                        text = "Overrides global Ask Emre temperature (${String.format(Locale.US, "%.2f", globalQaTemp)}) for this workspace.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = temperature,
                        onValueChange = { raw ->
                            temperature = ((raw * 20f).toInt() / 20f).coerceIn(0f, 1f)
                        },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.inverseSurface,
                            activeTrackColor = MaterialTheme.colorScheme.inverseSurface,
                            inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant
                        )
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "RAG similarity threshold",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (similarityThreshold <= 0.001f) "No restriction" else "${(similarityThreshold * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = similarityThreshold,
                        onValueChange = { raw ->
                            similarityThreshold = ((raw * 20f).toInt() / 20f).coerceIn(0f, 0.9f)
                        },
                        valueRange = 0f..0.9f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.inverseSurface,
                            activeTrackColor = MaterialTheme.colorScheme.inverseSurface,
                            inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant
                        )
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Chat memory depth",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$historyDepth turns",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = historyDepth.toFloat(),
                        onValueChange = { raw ->
                            historyDepth = ((raw / 2f).toInt() * 2).coerceIn(2, 128)
                        },
                        valueRange = 2f..128f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.inverseSurface,
                            activeTrackColor = MaterialTheme.colorScheme.inverseSurface,
                            inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant
                        )
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Search mode",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FileToolScrollableChoicePillRow(
                        options = listOf(VaultWorkspace.SEARCH_MODE_DEFAULT, VaultWorkspace.SEARCH_MODE_RERANK),
                        selectedOption = vectorSearchMode,
                        labelFor = { mode ->
                            if (mode == VaultWorkspace.SEARCH_MODE_RERANK) "Rerank" else "Default"
                        },
                        onSelect = { vectorSearchMode = it }
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Max context snippets",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$topN",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = topN.toFloat(),
                        onValueChange = { raw -> topN = raw.toInt().coerceIn(1, 64) },
                        valueRange = 1f..64f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.inverseSurface,
                            activeTrackColor = MaterialTheme.colorScheme.inverseSurface,
                            inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant
                        )
                    )
                }

                if (chatMode == VaultWorkspace.MODE_QUERY) {
                    EmreTextField(
                        value = queryRefusalResponse,
                        onValueChange = { queryRefusalResponse = it },
                        label = { Text("Query refusal response") },
                        singleLine = false,
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (existing != null && !existing.isDefault) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Workspace documents · ${attachedDocs.size}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val unattached = libraryDocs.filter { lib -> attachedDocs.none { it.docUri == lib.mediaUri } }
                        if (unattached.isNotEmpty()) {
                            TextButton(onClick = { showAddDocMenu = true }) {
                                Text("Add")
                            }
                            if (showAddDocMenu) {
                                var addDocQuery by remember { mutableStateOf("") }
                                val matchingUnattached = remember(unattached, addDocQuery) {
                                    val q = addDocQuery.trim()
                                    if (q.isEmpty()) unattached
                                    else unattached.filter { it.title.contains(q, ignoreCase = true) || it.mediaUri.contains(q, ignoreCase = true) }
                                }
                                AlertDialog(
                                    onDismissRequest = { showAddDocMenu = false },
                                    title = { Text("Add document (${unattached.size})") },
                                    text = {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            EmreTextField(
                                                value = addDocQuery,
                                                onValueChange = { addDocQuery = it },
                                                placeholder = { Text("Search documents...") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            LazyColumn(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 320.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                items(matchingUnattached, key = { it.mediaUri }) { libDoc ->
                                                    Surface(
                                                        shape = RoundedCornerShape(10.dp),
                                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clickable {
                                                                showAddDocMenu = false
                                                                scope.launch {
                                                                    withContext(Dispatchers.IO) {
                                                                        VaultWorkspaceStore.getInstance(context).attachDocumentsToWorkspace(
                                                                            existing.id,
                                                                            listOf(libDoc.mediaUri to libDoc.title)
                                                                        )
                                                                    }
                                                                    docsTick++
                                                                }
                                                            }
                                                    ) {
                                                        Text(
                                                            text = libDoc.title,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            maxLines = 1,
                                                            softWrap = false,
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                                                .basicMarquee(iterations = Int.MAX_VALUE)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    confirmButton = {
                                        TextButton(onClick = { showAddDocMenu = false }) { Text("Close") }
                                    }
                                )
                            }
                        }
                    }
                    if (attachedDocs.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            attachedDocs.forEach { wsDoc ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = wsDoc.docTitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        Surface(
                                            shape = CircleShape,
                                            color = if (wsDoc.pinned) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .clickable {
                                                    scope.launch {
                                                        withContext(Dispatchers.IO) {
                                                            VaultWorkspaceStore.getInstance(context).setDocumentPinned(
                                                                existing.id,
                                                                wsDoc.docUri,
                                                                !wsDoc.pinned
                                                            )
                                                        }
                                                        docsTick++
                                                    }
                                                }
                                        ) {
                                            Text(
                                                text = if (wsDoc.pinned) "Pinned" else "Pin",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (wsDoc.pinned) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .clickable {
                                                    scope.launch {
                                                        withContext(Dispatchers.IO) {
                                                            VaultWorkspaceStore.getInstance(context).detachDocumentFromWorkspace(
                                                                existing.id,
                                                                wsDoc.docUri
                                                            )
                                                        }
                                                        docsTick++
                                                    }
                                                }
                                        ) {
                                            Text(
                                                text = "×",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (existing?.isDefault != true && availableFolders.isNotEmpty()) {
                    Text(
                        text = "Pinned folders (optional scope)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    CenteredScrollablePillRow(
                        modifier = Modifier.fillMaxWidth(),
                        spacing = 6.dp
                    ) {
                        availableFolders.forEach { (path, label) ->
                            val isSelected = path in selectedFolders
                            Surface(
                                shape = CircleShape,
                                color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                ),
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

                if (existing?.isDefault != true && pinnedFiles.isNotEmpty()) {
                    Text(
                        text = "Pinned files",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        pinnedFiles.forEach { filePath ->
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                ),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { pinnedFiles = pinnedFiles.filterNot { it == filePath } }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = File(filePath).name.take(24),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Remove pinned file",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(12.dp)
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
                onClick = {
                    onSave(
                        name,
                        systemPrompt,
                        selectedFolders.toList(),
                        pinnedFiles,
                        temperature,
                        similarityThreshold,
                        historyDepth,
                        chatMode,
                        topN,
                        vectorSearchMode,
                        queryRefusalResponse
                    )
                },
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
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VaultChatHistoryDialog(
    workspaceName: String,
    threads: List<VaultChatThread>,
    activeThreadId: String?,
    onDismiss: () -> Unit,
    onSelectThread: (VaultChatThread) -> Unit,
    onRenameThread: (VaultChatThread, String) -> Unit = { _, _ -> },
    onExportThread: (VaultChatThread) -> Unit = {},
    onDeleteThread: (VaultChatThread) -> Unit,
    onClearAll: () -> Unit = {},
    onNewChat: () -> Unit
) {
    var renamingThread by remember { mutableStateOf<VaultChatThread?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var selectedThreadIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val isSelectionMode = selectedThreadIds.isNotEmpty()

    AlertDialog(
        onDismissRequest = {
            if (isSelectionMode) selectedThreadIds = emptySet() else onDismiss()
        },
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isSelectionMode) "${selectedThreadIds.size} selected" else "$workspaceName Chats",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (isSelectionMode) {
                    TextButton(
                        onClick = {
                            selectedThreadIds = if (selectedThreadIds.size == threads.size) {
                                emptySet()
                            } else {
                                threads.map { it.id }.toSet()
                            }
                        }
                    ) {
                        Text(if (selectedThreadIds.size == threads.size) "Deselect" else "Select all")
                    }
                }
            }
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
                        val isSelected = thread.id in selectedThreadIds
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = when {
                                isSelected -> MaterialTheme.colorScheme.surfaceContainerHighest
                                isCurrent -> MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.12f)
                                else -> MaterialTheme.colorScheme.surfaceContainer
                            },
                            border = BorderStroke(
                                if (isSelected) 1.5.dp else 1.dp,
                                if (isSelected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isCurrent) 0.55f else 0.3f)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .combinedClickable(
                                    onClick = {
                                        if (isSelectionMode) {
                                            selectedThreadIds = if (isSelected) {
                                                selectedThreadIds - thread.id
                                            } else {
                                                selectedThreadIds + thread.id
                                            }
                                        } else {
                                            onSelectThread(thread)
                                        }
                                    },
                                    onLongClick = {
                                        selectedThreadIds = if (isSelected) {
                                            selectedThreadIds - thread.id
                                        } else {
                                            selectedThreadIds + thread.id
                                        }
                                    }
                                )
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
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Text(
                                        text = "${thread.turnCount} ${if (thread.turnCount == 1) "turn" else "turns"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    IconButton(
                                        onClick = { onExportThread(thread) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Download,
                                            contentDescription = "Export chat as Markdown",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            renamingThread = thread
                                            renameInput = thread.title
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = "Rename chat",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp)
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
            }
        },
        confirmButton = {
            if (isSelectionMode) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            val targets = threads.filter { it.id in selectedThreadIds }
                            selectedThreadIds = emptySet()
                            targets.forEach(onExportThread)
                        }
                    ) {
                        Text("Export")
                    }
                    Button(
                        onClick = {
                            val targets = threads.filter { it.id in selectedThreadIds }
                            selectedThreadIds = emptySet()
                            targets.forEach(onDeleteThread)
                        },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Text("Delete (${selectedThreadIds.size})")
                    }
                }
            } else {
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
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (threads.isNotEmpty()) {
                    TextButton(onClick = onClearAll) {
                        Text("Clear All", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    )

    renamingThread?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingThread = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    text = "Rename Chat",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                EmreTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    label = { Text("Chat title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = renameInput.trim()
                        if (cleaned.isNotEmpty()) {
                            onRenameThread(target, cleaned)
                        }
                        renamingThread = null
                    },
                    enabled = renameInput.isNotBlank(),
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
                TextButton(onClick = { renamingThread = null }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }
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
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = "Tag $fileCount Cited ${if (fileCount == 1) "Source" else "Sources"}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            EmreTextField(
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
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

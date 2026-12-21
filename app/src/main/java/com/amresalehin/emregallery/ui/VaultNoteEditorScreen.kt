package com.amresalehin.emregallery.ui

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.pkm.KnowledgeLinkEdge
import com.amresalehin.emregallery.pkm.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.KnowledgeLinkStore
import com.amresalehin.emregallery.pkm.KnowledgeUri
import com.amresalehin.emregallery.pkm.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.TagSpacesSidecarCodec
import com.amresalehin.emregallery.pkm.VaultNoteMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import androidx.compose.material.icons.outlined.ArrowBack

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VaultNoteEditorScreen(
    existingFile: File? = null,
    targetDir: File? = null,
    startInEditMode: Boolean = existingFile == null,
    onBack: () -> Unit,
    onSaved: (File) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var currentFile by remember(existingFile?.absolutePath) { mutableStateOf(existingFile) }
    var isLoading by remember(existingFile?.absolutePath) { mutableStateOf(existingFile != null) }
    var isEditing by remember(existingFile?.absolutePath) { mutableStateOf(startInEditMode) }
    var isSaving by remember { mutableStateOf(false) }
    var hasUnsavedChanges by remember { mutableStateOf(false) }

    var title by remember(existingFile?.absolutePath) {
        mutableStateOf(existingFile?.nameWithoutExtension.orEmpty())
    }
    var bodyField by remember(existingFile?.absolutePath) {
        mutableStateOf(TextFieldValue(""))
    }
    var tags by remember(existingFile?.absolutePath) { mutableStateOf<List<String>>(emptyList()) }
    var showAddTagField by remember { mutableStateOf(false) }
    var newTagInput by remember { mutableStateOf("") }
    var parsedMeta by remember(existingFile?.absolutePath) { mutableStateOf<VaultNoteMetadata?>(null) }
    var backlinks by remember(existingFile?.absolutePath) { mutableStateOf<List<KnowledgeLinkEdge>>(emptyList()) }

    val isMarkdown = remember(currentFile?.name) {
        val f = currentFile
        if (f == null) true
        else {
            val ext = TagSpacesSidecarCodec.extractFileExtension(f.name)
            ext == "md" || ext == "markdown"
        }
    }

    LaunchedEffect(existingFile?.absolutePath) {
        val f = existingFile ?: return@LaunchedEffect
        isLoading = true
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val raw = if (f.length() > 512 * 1024L) {
                    f.inputStream().use { input ->
                        val buf = ByteArray(512 * 1024)
                        val n = input.read(buf)
                        val prefix = if (n > 0) String(buf, 0, n, Charsets.UTF_8) else ""
                        "$prefix\n\n[Note truncated at 512 KB for editor stability]"
                    }
                } else {
                    f.readText(Charsets.UTF_8)
                }
                val ext = TagSpacesSidecarCodec.extractFileExtension(f.name)
                val md = ext == "md" || ext == "markdown"
                val parsed = if (md) {
                    KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, f.nameWithoutExtension)
                } else {
                    null
                }
                val noteUri = if (md) KnowledgeUri.forNote(f.absolutePath) else KnowledgeUri.forFile(f.absolutePath)
                val links = KnowledgeLinkStore.getInstance(context.applicationContext).getBacklinks(noteUri)
                Triple(parsed, raw, links)
            }.getOrNull()
        }
        if (loaded != null) {
            val (parsed, raw, links) = loaded
            if (parsed != null) {
                parsedMeta = parsed.metadata
                title = parsed.metadata.title
                bodyField = TextFieldValue(parsed.body)
                tags = parsed.metadata.tags
            } else {
                parsedMeta = VaultNoteMetadata(title = f.nameWithoutExtension)
                title = f.nameWithoutExtension
                bodyField = TextFieldValue(raw)
                tags = emptyList()
            }
            backlinks = links
        }
        hasUnsavedChanges = false
        isLoading = false
    }

    fun persistNote(switchToPreview: Boolean = false, showToast: Boolean = true) {
        if (isSaving) return
        val cleanTitle = title.trim().ifBlank { "Untitled Note" }
        val cleanBody = bodyField.text
        val cleanTags = tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.distinct()

        isSaving = true
        scope.launch {
            val savedFile = withContext(Dispatchers.IO) {
                runCatching {
                    val appCtx = context.applicationContext
                    val existing = currentFile
                    val writtenFile = if (existing == null) {
                        if (targetDir != null && targetDir.exists() && targetDir.isDirectory) {
                            KnowledgeVaultManager.saveMarkdownNote(
                                context = appCtx,
                                title = cleanTitle,
                                body = cleanBody.trim(),
                                tags = cleanTags,
                                subFolder = "",
                                vaultRootOverride = targetDir
                            )
                        } else {
                            KnowledgeVaultManager.saveMarkdownNote(
                                context = appCtx,
                                title = cleanTitle,
                                body = cleanBody.trim(),
                                tags = cleanTags
                            )
                        }
                    } else {
                        val updatedMeta = (parsedMeta ?: VaultNoteMetadata(title = cleanTitle)).copy(
                            title = cleanTitle,
                            updatedIso = KnowledgeVaultManager.nowIsoUtc(),
                            tags = cleanTags
                        )
                        val outText = if (isMarkdown) {
                            KnowledgeVaultManager.renderMarkdownWithFrontmatter(
                                meta = updatedMeta,
                                body = cleanBody.trimEnd()
                            )
                        } else {
                            cleanBody
                        }
                        existing.writeText(outText, Charsets.UTF_8)
                        withContext(Dispatchers.Main) { parsedMeta = updatedMeta }
                        val uri = if (isMarkdown) {
                            KnowledgeUri.forNote(existing.absolutePath)
                        } else {
                            KnowledgeUri.forFile(existing.absolutePath)
                        }
                        KnowledgeLinkStore.getInstance(appCtx).syncLinksFromText(uri, outText)
                        KnowledgeLinkEvents.notifyChanged()
                        existing
                    }
                    runCatching {
                        com.amresalehin.emregallery.pkm.UnifiedKnowledgeIndexer.indexSingleFile(
                            context = appCtx,
                            file = writtenFile,
                            isVaultRoot = true
                        )
                    }
                    writtenFile
                }.getOrNull()
            }
            isSaving = false
            if (savedFile != null) {
                currentFile = savedFile
                title = cleanTitle
                hasUnsavedChanges = false
                if (switchToPreview) isEditing = false
                if (showToast) {
                    Toast.makeText(context, "Saved ${savedFile.name}", Toast.LENGTH_SHORT).show()
                }
                onSaved(savedFile)
            } else {
                Toast.makeText(context, "Could not save note", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun applyWrap(prefix: String, suffix: String = prefix, placeholder: String = "") {
        val text = bodyField.text
        val sel = bodyField.selection
        val start = sel.min.coerceIn(0, text.length)
        val end = sel.max.coerceIn(0, text.length)
        val selected = text.substring(start, end).ifEmpty { placeholder }
        val replacement = "$prefix$selected$suffix"
        val updated = text.replaceRange(start, end, replacement)
        val cursorPos = if (start == end && placeholder.isNotEmpty()) {
            start + prefix.length + selected.length
        } else {
            start + replacement.length
        }
        bodyField = TextFieldValue(updated, TextRange(cursorPos))
        hasUnsavedChanges = true
    }

    fun applyLinePrefix(prefix: String) {
        val text = bodyField.text
        val cursor = bodyField.selection.min.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0)).let {
            if (it < 0) 0 else it + 1
        }
        val updated = text.substring(0, lineStart) + prefix + text.substring(lineStart)
        bodyField = TextFieldValue(updated, TextRange(cursor + prefix.length))
        hasUnsavedChanges = true
    }

    fun insertBlock(snippet: String) {
        val text = bodyField.text
        val pos = bodyField.selection.max.coerceIn(0, text.length)
        val needsNewline = pos > 0 && text[pos - 1] != '\n'
        val insertion = (if (needsNewline) "\n" else "") + snippet
        val updated = text.substring(0, pos) + insertion + text.substring(pos)
        bodyField = TextFieldValue(updated, TextRange(pos + insertion.length))
        hasUnsavedChanges = true
    }

    fun toggleTaskLine(lineIndex: Int) {
        val lines = bodyField.text.lines().toMutableList()
        if (lineIndex !in lines.indices) return
        val line = lines[lineIndex]
        val updatedLine = when {
            line.trimStart().startsWith("- [ ] ") -> line.replaceFirst("- [ ] ", "- [x] ")
            line.trimStart().startsWith("- [x] ", ignoreCase = true) ->
                line.replaceFirst(Regex("- \\[[xX]] "), "- [ ] ")
            else -> return
        }
        lines[lineIndex] = updatedLine
        bodyField = TextFieldValue(lines.joinToString("\n"))
        hasUnsavedChanges = true
        if (currentFile != null) {
            persistNote(switchToPreview = false, showToast = false)
        }
    }

    BackHandler {
        if (hasUnsavedChanges && (title.isNotBlank() || bodyField.text.isNotBlank())) {
            persistNote(switchToPreview = false, showToast = true)
        }
        onBack()
    }

    val wordCount = remember(bodyField.text) {
        val trimmed = bodyField.text.trim()
        if (trimmed.isEmpty()) 0 else trimmed.split(Regex("\\s+")).size
    }
    val readMinutes = remember(wordCount) {
        if (wordCount == 0) 0 else ceil(wordCount / 200.0).toInt().coerceAtLeast(1)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = {
                            if (hasUnsavedChanges && (title.isNotBlank() || bodyField.text.isNotBlank())) {
                                persistNote(switchToPreview = false, showToast = true)
                            }
                            onBack()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Text(
                        text = when {
                            isSaving -> "Saving…"
                            hasUnsavedChanges -> "Unsaved"
                            currentFile != null -> "Saved"
                            else -> "New Note"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )

                    // Share note
                    IconButton(
                        onClick = {
                            val shareText = buildString {
                                if (title.isNotBlank()) appendLine("# ${title.trim()}").appendLine()
                                append(bodyField.text.trim())
                            }
                            if (shareText.isNotBlank()) {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, title.trim().ifBlank { "Note" })
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                context.startActivity(Intent.createChooser(intent, "Share note"))
                            }
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = "Share note",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    // Preview / Edit toggle pill
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !isLoading && !isSaving) {
                                isEditing = !isEditing
                            }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Icon(
                                imageVector = if (isEditing) Icons.Outlined.Visibility else Icons.Outlined.Edit,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (isEditing) "Preview" else "Edit",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // Save pill
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !isLoading && !isSaving) {
                                persistNote(switchToPreview = false, showToast = true)
                            }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Save",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.inverseOnSurface
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
            }
        },
        bottomBar = {
            if (isEditing && !isLoading && isMarkdown) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .imePadding()
                        .navigationBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FormatToolbarPill("H1") { applyLinePrefix("# ") }
                        FormatToolbarPill("H2") { applyLinePrefix("## ") }
                        FormatToolbarPill("H3") { applyLinePrefix("### ") }
                        FormatToolbarPill("B", fontWeight = FontWeight.Bold) { applyWrap("**", "**") }
                        FormatToolbarPill("I", fontStyle = FontStyle.Italic) { applyWrap("*", "*") }
                        FormatToolbarPill("`Code`") { applyWrap("`", "`") }
                        FormatToolbarPill("• List") { applyLinePrefix("- ") }
                        FormatToolbarPill("1. List") { applyLinePrefix("1. ") }
                        FormatToolbarPill("☑ Task") { applyLinePrefix("- [ ] ") }
                        FormatToolbarPill("> Quote") { applyLinePrefix("> ") }
                        FormatToolbarPill("[[Link]]") { applyWrap("[[", "]]") }
                        FormatToolbarPill("#Tag") { applyWrap("#", "") }
                        FormatToolbarPill("—") { insertBlock("---\n") }
                    }
                }
            }
        }
    ) { innerPadding ->
        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Title
                if (isEditing) {
                    BasicTextField(
                        value = title,
                        onValueChange = {
                            title = it
                            hasUnsavedChanges = true
                        },
                        textStyle = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                        singleLine = false,
                        maxLines = 3,
                        decorationBox = { innerTextField ->
                            Box(modifier = Modifier.fillMaxWidth()) {
                                if (title.isEmpty()) {
                                    Text(
                                        text = "Note title",
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                    )
                                }
                                innerTextField()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(
                        text = title.ifBlank { "Untitled Note" },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Metadata strip: word count, reading time, folder/file location
                val locationLabel = remember(currentFile, targetDir) {
                    when {
                        currentFile != null -> "${currentFile?.parentFile?.name.orEmpty()}/${currentFile?.name.orEmpty()}"
                        targetDir != null -> targetDir.name
                        else -> "EmreVault/notes"
                    }
                }
                Text(
                    text = buildString {
                        append("$wordCount ${if (wordCount == 1) "word" else "words"}")
                        if (readMinutes > 0) append(" · $readMinutes min read")
                        if (locationLabel.isNotBlank()) append(" · $locationLabel")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                // Tag strip
                if (isMarkdown && (tags.isNotEmpty() || isEditing)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        tags.forEach { tag ->
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(enabled = isEditing) {
                                        tags = tags.filterNot { it == tag }
                                        hasUnsavedChanges = true
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = "#$tag",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (isEditing) {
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

                        if (isEditing) {
                            if (showAddTagField) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                    )
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        BasicTextField(
                                            value = newTagInput,
                                            onValueChange = { newTagInput = it },
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.labelMedium.copy(
                                                color = MaterialTheme.colorScheme.onSurface
                                            ),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                            keyboardActions = KeyboardActions(
                                                onDone = {
                                                    val cleaned = TagSpacesSidecarCodec.sanitizeTagTitle(
                                                        newTagInput.trim().removePrefix("#")
                                                    )
                                                    if (!cleaned.isNullOrBlank() && cleaned !in tags) {
                                                        tags = tags + cleaned
                                                        hasUnsavedChanges = true
                                                    }
                                                    newTagInput = ""
                                                    showAddTagField = false
                                                }
                                            ),
                                            decorationBox = { inner ->
                                                Box(modifier = Modifier.width(88.dp)) {
                                                    if (newTagInput.isEmpty()) {
                                                        Text(
                                                            text = "tag name",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                    inner()
                                                }
                                            }
                                        )
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = "Confirm tag",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable {
                                                    val cleaned = TagSpacesSidecarCodec.sanitizeTagTitle(
                                                        newTagInput.trim().removePrefix("#")
                                                    )
                                                    if (!cleaned.isNullOrBlank() && cleaned !in tags) {
                                                        tags = tags + cleaned
                                                        hasUnsavedChanges = true
                                                    }
                                                    newTagInput = ""
                                                    showAddTagField = false
                                                }
                                        )
                                    }
                                }
                            } else {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    ),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { showAddTagField = true }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Add,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(Modifier.width(3.dp))
                                        Text(
                                            text = "Tag",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                // Body Canvas: Edit vs Rich Interactive Preview
                if (isEditing) {
                    BasicTextField(
                        value = bodyField,
                        onValueChange = {
                            bodyField = it
                            hasUnsavedChanges = true
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 25.sp
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                        decorationBox = { innerTextField ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(420.dp)
                            ) {
                                if (bodyField.text.isEmpty()) {
                                    Text(
                                        text = "Start writing… Use Markdown, [[wikilinks]], #tags, or the formatting bar below.",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                    )
                                }
                                innerTextField()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    val lines = remember(bodyField.text) { bodyField.text.lines() }
                    if (bodyField.text.isBlank()) {
                        Text(
                            text = "Empty note. Tap Edit to start writing.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            lines.forEachIndexed { idx, rawLine ->
                                val trimmedStart = rawLine.trimStart()
                                val line = rawLine.trimEnd()
                                when {
                                    trimmedStart == "---" || trimmedStart == "***" -> {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                            modifier = Modifier.padding(vertical = 6.dp)
                                        )
                                    }
                                    trimmedStart.startsWith("### ") -> {
                                        Text(
                                            text = renderInlineMarkdown(trimmedStart.removePrefix("### ").trim()),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    trimmedStart.startsWith("## ") -> {
                                        Text(
                                            text = renderInlineMarkdown(trimmedStart.removePrefix("## ").trim()),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    trimmedStart.startsWith("# ") -> {
                                        Text(
                                            text = renderInlineMarkdown(trimmedStart.removePrefix("# ").trim()),
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    trimmedStart.startsWith("- [ ] ") || trimmedStart.startsWith("- [x] ", ignoreCase = true) -> {
                                        val checked = trimmedStart.startsWith("- [x] ", ignoreCase = true)
                                        val taskText = trimmedStart.drop(6)
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { toggleTaskLine(idx) }
                                                .padding(vertical = 2.dp)
                                        ) {
                                            Checkbox(
                                                checked = checked,
                                                onCheckedChange = { toggleTaskLine(idx) },
                                                colors = CheckboxDefaults.colors(
                                                    checkedColor = MaterialTheme.colorScheme.inverseSurface,
                                                    checkmarkColor = MaterialTheme.colorScheme.inverseOnSurface,
                                                    uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant
                                                ),
                                                modifier = Modifier.size(28.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = renderInlineMarkdown(taskText),
                                                style = MaterialTheme.typography.bodyLarge.copy(
                                                    textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None
                                                ),
                                                color = if (checked) {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                }
                                            )
                                        }
                                    }
                                    trimmedStart.startsWith("> ") -> {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(IntrinsicSize.Min)
                                                .padding(vertical = 2.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .width(3.dp)
                                                    .fillMaxHeight()
                                                    .background(
                                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                                        CircleShape
                                                    )
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                text = renderInlineMarkdown(trimmedStart.removePrefix("> ").trim()),
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontStyle = FontStyle.Italic,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    trimmedStart.startsWith("- ") || trimmedStart.startsWith("* ") -> {
                                        Row(
                                            modifier = Modifier.padding(start = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = "•",
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = renderInlineMarkdown(trimmedStart.drop(2).trim()),
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                    line.isBlank() -> Spacer(Modifier.height(4.dp))
                                    else -> {
                                        Text(
                                            text = renderInlineMarkdown(line),
                                            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Backlinks footer in Preview mode
                    if (backlinks.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Linked From (${backlinks.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            backlinks.forEach { edge ->
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    )
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Folder,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = KnowledgeUri.displayLabel(edge.sourceUri),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(48.dp))
            }
        }
    }
}

@Composable
private fun FormatToolbarPill(
    label: String,
    fontWeight: FontWeight = FontWeight.Medium,
    fontStyle: FontStyle = FontStyle.Normal,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = fontWeight,
                fontStyle = fontStyle
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
        )
    }
}

private val INLINE_MD_REGEX = Regex(
    "(\\*\\*[^*]+\\*\\*|\\*[^*]+\\*|`[^`]+`|\\[\\[[^\\]]+\\]\\])"
)

@Composable
private fun renderInlineMarkdown(text: String): AnnotatedString {
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val accentColor = MaterialTheme.colorScheme.onSurface
    return remember(text, codeBg, accentColor) {
        buildAnnotatedString {
            var lastIndex = 0
            for (match in INLINE_MD_REGEX.findAll(text)) {
                if (match.range.first > lastIndex) {
                    append(text.substring(lastIndex, match.range.first))
                }
                val token = match.value
                when {
                    token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(token.substring(2, token.length - 2))
                        }
                    }
                    token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(token.substring(1, token.length - 1))
                        }
                    }
                    token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = codeBg
                            )
                        ) {
                            append(" ${token.substring(1, token.length - 1)} ")
                        }
                    }
                    token.startsWith("[[") && token.endsWith("]]") && token.length > 4 -> {
                        val inner = token.substring(2, token.length - 2)
                        val display = inner.substringAfter('|', inner)
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.SemiBold,
                                textDecoration = TextDecoration.Underline,
                                color = accentColor
                            )
                        ) {
                            append(display)
                        }
                    }
                    else -> append(token)
                }
                lastIndex = match.range.last + 1
            }
            if (lastIndex < text.length) {
                append(text.substring(lastIndex))
            }
        }
    }
}

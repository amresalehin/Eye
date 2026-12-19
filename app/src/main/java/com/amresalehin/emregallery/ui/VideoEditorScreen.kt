package com.amresalehin.emregallery.ui

import android.app.Application
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.capcraft.CapCraftLauncher
import com.amresalehin.emregallery.capcraft.CapCraftPlatformBridge
import com.amresalehin.emregallery.capcraft.VideoEditorRequest
import com.amresalehin.emregallery.capcraft.VideoProjectSummary
import com.amresalehin.emregallery.capcraft.VideoQuickTool
import com.amresalehin.emregallery.ui.theme.LocalEmreGalleryDarkTheme
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

private data class ActiveTimelineSession(
    val projectPath: String,
    val incomingUris: List<Uri> = emptyList(),
    val initialTool: String? = null,
    val exitOnClose: Boolean = false,
)

/**
 * 100% native Emre Gallery monochrome Video Editor hub & embedded timeline host.
 * Follows Emre Gallery's Light / Dark / System theme and neutral Material 3 design system.
 */
@Composable
fun NativeVideoEditorScreen(
    request: VideoEditorRequest?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val application = context.applicationContext as Application
    val darkTheme = LocalEmreGalleryDarkTheme.current
    val scope = rememberCoroutineScope()

    val initialUris = remember(request) {
        CapCraftLauncher.extractUris(request?.items.orEmpty())
    }
    val initialTool = remember(request) { request?.initialTool }

    var engineReady by remember { mutableStateOf<Result<Unit>?>(null) }
    var projects by remember { mutableStateOf<List<VideoProjectSummary>>(emptyList()) }
    var loadingProjects by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var activeSession by remember { mutableStateOf<ActiveTimelineSession?>(null) }
    var pendingTool by remember { mutableStateOf<VideoQuickTool?>(null) }
    var renamingProject by remember { mutableStateOf<VideoProjectSummary?>(null) }
    var deletingProject by remember { mutableStateOf<VideoProjectSummary?>(null) }

    fun refreshProjects() {
        scope.launch {
            loadingProjects = true
            CapCraftPlatformBridge.listProjects()
                .onSuccess { projects = it }
                .onFailure { statusMessage = it.message ?: "Could not load projects" }
            loadingProjects = false
        }
    }

    fun startNewProject(uris: List<Uri>, toolKey: String?, exitOnClose: Boolean) {
        scope.launch {
            val name = CapCraftLauncher.nextProjectName(projects.map { it.name })
            CapCraftPlatformBridge.createProject(name)
                .onSuccess { created ->
                    activeSession = ActiveTimelineSession(
                        projectPath = created.path,
                        incomingUris = uris,
                        initialTool = toolKey,
                        exitOnClose = exitOnClose,
                    )
                }
                .onFailure { statusMessage = it.message ?: "Could not create project" }
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)
    ) { uris ->
        val tool = pendingTool
        pendingTool = null
        if (uris.isNotEmpty()) {
            startNewProject(uris = uris, toolKey = tool?.engineKey, exitOnClose = false)
        }
    }

    LaunchedEffect(Unit) {
        val initResult = CapCraftPlatformBridge.ensureReady(application)
        engineReady = initResult
        if (initResult.isSuccess) {
            val loaded = CapCraftPlatformBridge.listProjects().getOrDefault(emptyList())
            projects = loaded
            if (initialUris.isNotEmpty()) {
                val name = CapCraftLauncher.nextProjectName(loaded.map { it.name })
                CapCraftPlatformBridge.createProject(name)
                    .onSuccess { created ->
                        activeSession = ActiveTimelineSession(
                            projectPath = created.path,
                            incomingUris = initialUris,
                            initialTool = initialTool,
                            exitOnClose = true,
                        )
                    }
                    .onFailure { statusMessage = it.message ?: "Could not open video" }
            }
        }
    }

    val session = activeSession
    if (session != null) {
        CapCraftPlatformBridge.EmbeddedTimelineEditor(
            projectPath = session.projectPath,
            incomingUris = session.incomingUris,
            initialTool = session.initialTool,
            darkTheme = darkTheme,
            onClose = {
                if (session.exitOnClose) {
                    activeSession = null
                    onBack()
                } else {
                    activeSession = null
                    refreshProjects()
                }
            },
        )
        return
    }

    BackHandler(onBack = onBack)

    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Monochrome Emre Gallery top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = colors.onBackground,
                )
            }
            Text(
                text = "Video Editor",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onBackground,
                modifier = Modifier.weight(1f),
            )
            if (engineReady?.isSuccess == true) {
                Button(
                    onClick = {
                        pendingTool = VideoQuickTool.NEW_VIDEO
                        mediaPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    },
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("New", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        when (val ready = engineReady) {
            null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            color = colors.primary,
                            strokeWidth = 2.5.dp,
                        )
                        Text(
                            text = "Preparing Video Editor…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            else -> ready.fold(
                onFailure = { err ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VideoLibrary,
                                contentDescription = null,
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(36.dp),
                            )
                            Text(
                                text = err.message ?: "Video Editor could not be initialized.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = onBack) {
                                Text("Back")
                            }
                        }
                    }
                },
                onSuccess = {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (statusMessage != null) {
                            item(key = "status_banner") {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = colors.surfaceContainer,
                                    border = BorderStroke(1.dp, colors.outlineVariant),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { statusMessage = null },
                                ) {
                                    Text(
                                        text = statusMessage.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurface,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    )
                                }
                            }
                        }

                        // Primary monochrome hero card
                        item(key = "create_card") {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = colors.surfaceContainerLow,
                                border = BorderStroke(1.dp, colors.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        pendingTool = VideoQuickTool.NEW_VIDEO
                                        mediaPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                        )
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(18.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(colors.primary),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = null,
                                            tint = colors.onPrimary,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "New Video Project",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.onSurface,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = "Pick videos or photos for multi-track editing",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }

                        // Quick Tools strip
                        item(key = "quick_tools_header") {
                            Text(
                                text = "Quick Tools",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.onSurfaceVariant,
                            )
                        }

                        item(key = "quick_tools_row") {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(VideoQuickTool.entries.filter { it != VideoQuickTool.NEW_VIDEO }) { tool ->
                                    QuickToolCard(
                                        tool = tool,
                                        onClick = {
                                            pendingTool = tool
                                            val mediaType = if (tool.videoOnly) {
                                                ActivityResultContracts.PickVisualMedia.VideoOnly
                                            } else {
                                                ActivityResultContracts.PickVisualMedia.ImageAndVideo
                                            }
                                            mediaPicker.launch(PickVisualMediaRequest(mediaType))
                                        },
                                    )
                                }
                            }
                        }

                        // Projects section header
                        item(key = "projects_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Projects",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                if (projects.isNotEmpty()) {
                                    Text(
                                        text = "${projects.size}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        if (loadingProjects && projects.isEmpty()) {
                            item(key = "projects_loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 32.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        color = colors.primary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            }
                        } else if (projects.isEmpty()) {
                            item(key = "projects_empty") {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = colors.surfaceContainerLow,
                                    border = BorderStroke(1.dp, colors.outlineVariant),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 28.dp, horizontal = 20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Videocam,
                                            contentDescription = null,
                                            tint = colors.onSurfaceVariant,
                                            modifier = Modifier.size(28.dp),
                                        )
                                        Text(
                                            text = "No projects yet",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.onSurface,
                                        )
                                        Text(
                                            text = "Start a new video project or open any video from your gallery.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        } else {
                            items(projects, key = { it.path }) { project ->
                                ProjectItemRow(
                                    project = project,
                                    onOpen = {
                                        activeSession = ActiveTimelineSession(
                                            projectPath = project.path,
                                            exitOnClose = false,
                                        )
                                    },
                                    onRename = { renamingProject = project },
                                    onDuplicate = {
                                        scope.launch {
                                            CapCraftPlatformBridge.duplicateProject(project.path, "${project.name} copy")
                                                .onSuccess { refreshProjects() }
                                                .onFailure { statusMessage = it.message ?: "Could not duplicate project" }
                                        }
                                    },
                                    onDelete = { deletingProject = project },
                                )
                            }
                        }
                    }
                },
            )
        }
    }

    // Rename dialog
    renamingProject?.let { target ->
        var text by remember(target.path) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renamingProject = null },
            title = { Text("Rename project") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("Project name") },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = text.isNotBlank(),
                    onClick = {
                        val trimmed = text.trim()
                        renamingProject = null
                        scope.launch {
                            CapCraftPlatformBridge.renameProject(target.path, trimmed)
                                .onSuccess { refreshProjects() }
                                .onFailure { statusMessage = it.message ?: "Could not rename project" }
                        }
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingProject = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    // Delete confirmation dialog
    deletingProject?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingProject = null },
            title = { Text("Move project to Trash?") },
            text = { Text("\"${target.name}\" will be moved to Trash and kept for 30 days.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletingProject = null
                        scope.launch {
                            CapCraftPlatformBridge.trashProject(target.path)
                                .onSuccess { refreshProjects() }
                                .onFailure { statusMessage = it.message ?: "Could not delete project" }
                        }
                    },
                ) {
                    Text("Move to Trash")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingProject = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun QuickToolCard(
    tool: VideoQuickTool,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier
            .width(116.dp)
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = tool.icon(),
                    contentDescription = null,
                    tint = colors.onSurface,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column {
                Text(
                    text = tool.title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = tool.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ProjectItemRow(
    project: VideoProjectSummary,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }

    val coverFile = remember(project.coverPath) {
        project.coverPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
    }
    val dateLabel = remember(project.modifiedMs) {
        if (project.modifiedMs > 0L) {
            DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(project.modifiedMs))
        } else {
            ""
        }
    }
    val metaLine = remember(project.durationUs, project.sizeBytes, dateLabel) {
        listOf(
            CapCraftLauncher.formatDuration(project.durationUs),
            CapCraftLauncher.formatSize(project.sizeBytes),
            dateLabel,
        ).filter { it.isNotBlank() }.joinToString(" · ")
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                if (coverFile != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(coverFile)
                            .crossfade(true)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Videocam,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Project options",
                        tint = colors.onSurfaceVariant,
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Duplicate") },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            menuExpanded = false
                            onDuplicate()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Move to Trash") },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

private fun VideoQuickTool.icon(): ImageVector = when (this) {
    VideoQuickTool.NEW_VIDEO -> Icons.Default.Add
    VideoQuickTool.AUTO_CAPTIONS -> Icons.Filled.ClosedCaption
    VideoQuickTool.SPEED -> Icons.Filled.Tune
    VideoQuickTool.REMOVE_BG -> Icons.Filled.FilterCenterFocus
    VideoQuickTool.ENHANCE -> Icons.Filled.AutoAwesome
    VideoQuickTool.STABILIZE -> Icons.Filled.Bolt
    VideoQuickTool.NOISE_REDUCE -> Icons.Filled.Audiotrack
    VideoQuickTool.EXTRACT_AUDIO -> Icons.Filled.Audiotrack
}

package com.amresalehin.emre.files.rclone

import com.amresalehin.emre.core.ui.EmreTextField
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.UUID
import com.amresalehin.emre.files.explorer.FileToolFloatingTopBar
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.gallery.home.HomeFastScrollStateScrollbar

/**
 * Full-screen Round Sync–style Create / Edit Sync Task subscreen.
 */
@Composable
internal fun RcloneEditTaskScreen(
    remotes: List<RcloneRemote>,
    localStorageRoot: String,
    existingTask: RcloneSavedTask?,
    prefillRemoteName: String?,
    prefillRemotePath: String,
    isVisible: Boolean = true,
    onSave: (RcloneSavedTask, runImmediately: Boolean) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(enabled = isVisible, onBack = onBack)

    var title by remember(existingTask) {
        mutableStateOf(existingTask?.title.orEmpty())
    }
    var selectedRemote by remember(existingTask, prefillRemoteName) {
        mutableStateOf(
            existingTask?.remoteName
                ?: prefillRemoteName
                ?: remotes.firstOrNull()?.name.orEmpty()
        )
    }
    var remotePath by remember(existingTask, prefillRemotePath) {
        mutableStateOf(existingTask?.remotePath ?: prefillRemotePath)
    }
    var localPath by remember(existingTask) {
        mutableStateOf(existingTask?.localPath ?: File(localStorageRoot, "DCIM").absolutePath)
    }
    var mode by remember(existingTask) {
        mutableStateOf(existingTask?.mode ?: RcloneTransferMode.COPY)
    }
    var direction by remember(existingTask) {
        mutableStateOf(existingTask?.direction ?: RcloneTaskDirection.UPLOAD)
    }
    var bisyncResync by remember(existingTask) {
        mutableStateOf(existingTask?.bisyncResync ?: true)
    }

    fun buildTask(): RcloneSavedTask {
        val cleanRemote = selectedRemote.trim()
        val effectiveDir = if (mode == RcloneTransferMode.BISYNC) RcloneTaskDirection.BIDIRECTIONAL else direction
        val autoTitle = title.trim().ifBlank { "$cleanRemote ${mode.label}" }
        return RcloneSavedTask(
            id = existingTask?.id ?: UUID.randomUUID().toString(),
            title = autoTitle,
            remoteName = cleanRemote,
            remotePath = RcloneEngine.normalizeSubPath(remotePath),
            localPath = localPath.trim(),
            mode = mode,
            direction = effectiveDir,
            bisyncResync = mode == RcloneTransferMode.BISYNC && bisyncResync
        )
    }

    val hasTaskChanges = existingTask == null ||
        title.trim() != existingTask.title.trim() ||
        selectedRemote.trim() != existingTask.remoteName.trim() ||
        RcloneEngine.normalizeSubPath(remotePath) != RcloneEngine.normalizeSubPath(existingTask.remotePath) ||
        localPath.trim() != existingTask.localPath.trim() ||
        mode != existingTask.mode ||
        (if (mode == RcloneTransferMode.BISYNC) RcloneTaskDirection.BIDIRECTIONAL else direction) != existingTask.direction ||
        (mode == RcloneTransferMode.BISYNC && bisyncResync) != existingTask.bisyncResync
    val canSave = selectedRemote.isNotBlank() && localPath.isNotBlank()

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rclone_edit_task_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = if (existingTask == null) "New Sync Task" else "Edit Task",
                subtitle = selectedRemote.takeIf { it.isNotBlank() },
                onBack = onBack
            )
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (remotes.isEmpty()) {
                    Text(
                        text = "Add a remote first to create a sync task.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (localPath.isBlank()) {
                    Text(
                        text = "Enter a local folder path to continue.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        enabled = canSave && hasTaskChanges,
                        onClick = { onSave(buildTask(), false) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) {
                        Text(
                            when {
                                existingTask == null -> "Save"
                                hasTaskChanges -> "Save Changes"
                                else -> "No Changes"
                            },
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                    Button(
                        enabled = canSave,
                        onClick = { onSave(buildTask(), true) },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (existingTask != null && !hasTaskChanges) "Run Task" else "Save & Run",
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        val editTaskScrollState = rememberScrollState()
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(editTaskScrollState)
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = innerPadding.calculateTopPadding() + 10.dp,
                        bottom = innerPadding.calculateBottomPadding() + 10.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                EmreTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Task title") },
                    placeholder = { Text("Camera Backup") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (remotes.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Remote", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FileToolScrollableChoicePillRow(
                            options = remotes.map { it.name },
                            selectedOption = selectedRemote.takeIf { it.isNotBlank() },
                            labelFor = { it },
                            onSelect = { selectedRemote = it }
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Mode", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FileToolScrollableChoicePillRow(
                        options = listOf(RcloneTransferMode.COPY, RcloneTransferMode.SYNC, RcloneTransferMode.BISYNC),
                        selectedOption = mode,
                        labelFor = { it.label },
                        onSelect = {
                            mode = it
                            if (it == RcloneTransferMode.BISYNC) direction = RcloneTaskDirection.BIDIRECTIONAL
                            else if (direction == RcloneTaskDirection.BIDIRECTIONAL) direction = RcloneTaskDirection.UPLOAD
                        }
                    )
                }
                if (mode != RcloneTransferMode.BISYNC) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Direction", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FileToolScrollableChoicePillRow(
                            options = listOf(RcloneTaskDirection.UPLOAD, RcloneTaskDirection.DOWNLOAD),
                            selectedOption = direction,
                            labelFor = { it.label },
                            onSelect = { direction = it }
                        )
                    }
                }
                EmreTextField(
                    value = localPath,
                    onValueChange = { localPath = it },
                    label = { Text("Local folder path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = remotePath,
                    onValueChange = { remotePath = it },
                    label = { Text("Remote folder path (optional)") },
                    placeholder = { Text("Backup/DCIM") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (mode == RcloneTransferMode.BISYNC) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { bisyncResync = !bisyncResync }
                    ) {
                        Checkbox(checked = bisyncResync, onCheckedChange = { bisyncResync = it })
                        Text("Initial resync (--resync)", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            HomeFastScrollStateScrollbar(
                scrollState = editTaskScrollState,
                topContentPadding = 10.dp,
                bottomContentPadding = 16.dp,
                thumbColor = MaterialTheme.colorScheme.primary
            )
        }
    }
}

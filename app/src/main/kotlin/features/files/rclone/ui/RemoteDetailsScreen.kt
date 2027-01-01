package com.amresalehin.emre.files.rclone

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.media.formatBytes
import com.amresalehin.emre.files.explorer.FileToolFloatingTopBar
import com.amresalehin.emre.gallery.home.HomeFastScrollStateScrollbar

/**
 * Full-screen Round Sync–style Remote Details & Storage Quota subscreen.
 */
@Composable
internal fun RcloneRemoteDetailsScreen(
    remote: RcloneRemote,
    activeServe: RcloneServeInstance?,
    isVisible: Boolean = true,
    onBrowse: () -> Unit,
    onEdit: () -> Unit,
    onNewTask: () -> Unit,
    onToggleStream: () -> Unit,
    onCopyUrl: (String) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(enabled = isVisible, onBack = onBack)
    val context = LocalContext.current
    var about by remember(remote) { mutableStateOf<RcloneAbout?>(null) }
    var loadingAbout by remember(remote) { mutableStateOf(true) }
    var aboutError by remember(remote) { mutableStateOf<String?>(null) }
    var refreshNonce by remember(remote) { mutableIntStateOf(0) }

    LaunchedEffect(remote, refreshNonce) {
        loadingAbout = true
        aboutError = null
        RcloneEngine.about(context, remote.name)
            .onSuccess { about = it }
            .onFailure { aboutError = it.message }
        loadingAbout = false
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rclone_remote_details_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = remote.name,
                subtitle = displayNameForRemoteType(remote.type),
                onBack = onBack
            )
        }
    ) { innerPadding ->
        val detailsScrollState = rememberScrollState()
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(detailsScrollState)
                    .navigationBarsPadding()
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = innerPadding.calculateTopPadding() + 10.dp,
                        bottom = innerPadding.calculateBottomPadding() + 10.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Storage quota card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(providerIconFor(remote.type), contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("Storage Quota", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            }
                            if (!loadingAbout) {
                                IconButton(
                                    onClick = { refreshNonce += 1 },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.Refresh,
                                        contentDescription = "Refresh quota",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                        when {
                            loadingAbout -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text("Fetching storage info…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            aboutError != null -> {
                                Text(
                                    text = aboutError ?: "Quota not supported by this provider",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            about != null -> {
                                val total = about!!.total ?: 0L
                                val used = about!!.used ?: 0L
                                if (total > 0L) {
                                    val frac = (used.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)
                                    )
                                }
                                about!!.used?.let { Text("Used: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                                about!!.free?.let { Text("Free: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                                about!!.total?.let { Text("Total: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                                about!!.trashed?.let { Text("Trash: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                                if (about!!.total == null && about!!.used == null && about!!.free == null) {
                                    Text("This remote does not report storage quota.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                // Local HTTP serve card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Local HTTP Stream", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        if (activeServe != null) {
                            Text(
                                text = "http://${activeServe.addr}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { onCopyUrl("http://${activeServe.addr}") },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Copy URL")
                                }
                                FilledTonalButton(
                                    onClick = onToggleStream,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Stop Serve")
                                }
                            }
                        } else {
                            Text(
                                text = "Serve this remote over localhost HTTP for direct video & photo streaming.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(onClick = onToggleStream, modifier = Modifier.fillMaxWidth()) {
                                Text("Start HTTP Serve")
                            }
                        }
                    }
                }

                // Quick Actions
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        RcloneSheetActionRow("Browse files", Icons.Outlined.Folder, onBrowse)
                        RcloneSheetActionRow("Edit remote configuration", Icons.Outlined.Edit, onEdit)
                        RcloneSheetActionRow("Create sync task", Icons.Default.CompareArrows, onNewTask)
                        RcloneSheetActionRow("Delete remote", Icons.Outlined.Delete, onDelete)
                    }
                }
            }
            HomeFastScrollStateScrollbar(
                scrollState = detailsScrollState,
                topContentPadding = 10.dp,
                bottomContentPadding = 16.dp,
                thumbColor = MaterialTheme.colorScheme.primary
            )
        }
    }
}

package com.amresalehin.emregallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.asr.TranscriptStore
import com.amresalehin.emregallery.asr.WhisperModelSpec
import com.amresalehin.emregallery.asr.WhisperOnnxAsrEngine
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.network.LocalWebWorkstationServer
import com.amresalehin.emregallery.network.WebDavConfig
import com.amresalehin.emregallery.network.WebDavSyncClient
import kotlinx.coroutines.launch

/**
 * Hub for:
 * 1. Local Wi-Fi Web Workstation (PIN-authenticated LAN browser dashboard)
 * 2. WebDAV Encrypted Backup Sync configuration & connection test
 * 3. On-Device Whisper ONNX Speech-to-Text (ASR) model management
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebWorkstationScreen(
    allMedia: List<MediaItem>,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val serverState by LocalWebWorkstationServer.state.collectAsState()

    var davConfig by remember { mutableStateOf(WebDavSyncClient.loadConfig(context)) }
    var davStatus by remember { mutableStateOf<String?>(null) }
    var isTestingDav by remember { mutableStateOf(false) }

    var asrDownloadProgress by remember { mutableStateOf<Pair<Float, String>?>(null) }
    var asrRefreshNonce by remember { mutableIntStateOf(0) }
    val transcriptCount = remember(asrRefreshNonce) { TranscriptStore.getInstance(context).indexedCount() }

    LaunchedEffect(allMedia) {
        LocalWebWorkstationServer.updateMediaSnapshot(allMedia)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                title = { Text("Workstation, Sync & ASR", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Section 1: Local Wi-Fi Web Workstation
            item {
                ElevatedCard(shape = RoundedCornerShape(20.dp), colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.DesktopWindows, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Local Wi-Fi Web Workstation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            "Browse your gallery, search OCR/transcripts/documents, and upload files from any desktop browser on the same Wi-Fi — 100% offline.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (serverState.running) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Server Running", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    Text(serverState.url, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                    Text("6-Digit PIN: ${serverState.pin}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("Eye Workstation URL", serverState.url))
                                        Toast.makeText(context, "Copied LAN URL to clipboard", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Copy URL")
                                }
                                Button(
                                    onClick = { LocalWebWorkstationServer.stop() },
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                                ) {
                                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Stop Server")
                                }
                            }
                        } else {
                            serverState.lastError?.let { err ->
                                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            Button(
                                onClick = {
                                    LocalWebWorkstationServer.updateMediaSnapshot(allMedia)
                                    LocalWebWorkstationServer.start(context)
                                }
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Start Local Workstation")
                            }
                        }
                    }
                }
            }

            // Section 2: On-Device Whisper ASR Models
            item {
                ElevatedCard(shape = RoundedCornerShape(20.dp), colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.ClosedCaption, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("On-Device Speech-to-Text (Whisper ONNX)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            "Transcribe videos locally for spoken-word search and .srt/.vtt subtitles. Indexed transcripts: $transcriptCount.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        asrDownloadProgress?.let { (frac, label) ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                LinearProgressIndicator(progress = { frac.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                                Text(label, style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        WhisperModelSpec.entries.forEach { spec ->
                            val downloaded = remember(asrRefreshNonce) { WhisperOnnxAsrEngine.isModelDownloaded(context, spec) }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(spec.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text("~${spec.approxSizeMb} MB · ${if (downloaded) "Installed" else "Not downloaded"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                FilledTonalButton(
                                    enabled = !downloaded && asrDownloadProgress == null,
                                    onClick = {
                                        scope.launch {
                                            asrDownloadProgress = 0.02f to "Starting download…"
                                            val res = WhisperOnnxAsrEngine.downloadModel(context, spec) { p, msg ->
                                                asrDownloadProgress = p to msg
                                            }
                                            asrDownloadProgress = null
                                            asrRefreshNonce++
                                            Toast.makeText(
                                                context,
                                                if (res.isSuccess) "${spec.displayName} ready" else "Download failed: ${res.exceptionOrNull()?.message}",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                ) {
                                    Text(if (downloaded) "Ready" else "Download")
                                }
                            }
                        }
                    }
                }
            }

            // Section 3: WebDAV Sync Bridge
            item {
                ElevatedCard(shape = RoundedCornerShape(20.dp), colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("WebDAV Encrypted Backup Bridge", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            "Connect to a local NAS, Nextcloud, or WebDAV server to sync encrypted Eye intelligence backups.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = davConfig.baseUrl,
                            onValueChange = { davConfig = davConfig.copy(baseUrl = it) },
                            label = { Text("WebDAV Folder URL (https://…)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = davConfig.username,
                                onValueChange = { davConfig = davConfig.copy(username = it) },
                                label = { Text("Username") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = davConfig.password,
                                onValueChange = { davConfig = davConfig.copy(password = it) },
                                label = { Text("Password") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    WebDavSyncClient.saveConfig(context, davConfig)
                                    Toast.makeText(context, "Saved WebDAV config", Toast.LENGTH_SHORT).show()
                                }
                            ) { Text("Save") }
                            OutlinedButton(
                                enabled = !isTestingDav && davConfig.baseUrl.isNotBlank(),
                                onClick = {
                                    isTestingDav = true
                                    davStatus = "Testing…"
                                    scope.launch {
                                        WebDavSyncClient.saveConfig(context, davConfig)
                                        val res = WebDavSyncClient.testConnection(davConfig)
                                        isTestingDav = false
                                        davStatus = res.getOrElse { "Error: ${it.message}" }
                                    }
                                }
                            ) { Text(if (isTestingDav) "Testing…" else "Test Connection") }
                        }
                        davStatus?.let {
                            Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

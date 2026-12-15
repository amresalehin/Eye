package com.amresalehin.emregallery.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.metadata.RedactionRegion
import com.amresalehin.emregallery.metadata.RedactionStyle
import com.amresalehin.emregallery.metadata.SmartRedactionEngine
import kotlinx.coroutines.launch

/**
 * One-Tap Smart Redaction Before Sharing modal bottom sheet.
 * Auto-detects faces from FaceClusterStore and sensitive PII text from OcrResultStore,
 * lets the user toggle regions and pick a redaction style, strips metadata, and shares.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartRedactionSheet(
    item: MediaItem,
    onDismiss: () -> Unit,
    onShareRedactedUri: (android.net.Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var regions by remember(item.uri) { mutableStateOf<List<RedactionRegion>>(emptyList()) }
    var isScanning by remember(item.uri) { mutableStateOf(true) }
    var selectedStyle by remember { mutableStateOf(RedactionStyle.PIXELATE) }
    var stripMetadata by remember { mutableStateOf(true) }
    var isRendering by remember { mutableStateOf(false) }

    LaunchedEffect(item.uri) {
        isScanning = true
        regions = SmartRedactionEngine.detectRegions(context, item)
        isScanning = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Smart Redact & Share", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(
                "Blur detected faces and sensitive OCR text (emails, phones, cards/IDs) on a clean copy before sharing.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RedactionStyle.entries.forEach { st ->
                    FilterChip(
                        selected = selectedStyle == st,
                        onClick = { selectedStyle = st },
                        label = { Text(st.label) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Strip EXIF / GPS / XMP metadata", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = stripMetadata, onCheckedChange = { stripMetadata = it })
            }

            if (isScanning) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Scanning faces & OCR boxes…", style = MaterialTheme.typography.bodySmall)
                }
            } else if (regions.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "No faces or PII text detected yet. You can still share a metadata-scrubbed copy below.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 220.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(regions, key = { it.id }) { region ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(region.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text(region.kind.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Checkbox(
                                    checked = region.enabled,
                                    onCheckedChange = { checked ->
                                        regions = regions.map { if (it.id == region.id) it.copy(enabled = checked) else it }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Button(
                enabled = !isRendering && !isScanning,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    isRendering = true
                    scope.launch {
                        val uri = SmartRedactionEngine.renderRedactedShareUri(
                            context = context,
                            item = item,
                            regions = regions,
                            style = selectedStyle,
                            stripMetadata = stripMetadata
                        )
                        isRendering = false
                        if (uri != null) {
                            onDismiss()
                            onShareRedactedUri(uri)
                        } else {
                            Toast.makeText(context, "Unable to render redacted copy", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (isRendering) "Rendering…" else "Redact & Share (${regions.count { it.enabled }} regions)")
            }
        }
    }
}

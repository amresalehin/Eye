package com.amresalehin.emregallery.intelligence.indexing

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

data class FaceFolderInfo(
    val path: String,
    val name: String,
    val photoCount: Int,
    val coverUri: String? = null
)

@Composable
fun FaceScanOptionsDialog(
    onDismiss: () -> Unit,
    onRescanAll: () -> Unit,
    onRemainingOnly: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rescan faces") },
        text = {
            Text("Choose whether to scan only photos that have not been indexed, or clear the existing face index and scan every photo again.")
        },
        confirmButton = {
            TextButton(onClick = onRescanAll) { Text("Rescan all") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                TextButton(onClick = onRemainingOnly) { Text("Remaining only") }
            }
        }
    )
}

@Composable
fun ModelDownloadRequiredDialog(
    engineId: String = com.amresalehin.emregallery.people.engine.YoloFaceConstants.ENGINE_ID,
    onDismiss: () -> Unit,
    onDownloadModel: () -> Unit
) {
    val isYolo = engineId == com.amresalehin.emregallery.people.engine.YoloFaceConstants.ENGINE_ID
    val title = if (isYolo) "YOLO v5 Face Model Required" else "Buffalo_L Model Required"
    val body = if (isYolo) {
        "Face recognition uses the on-device YOLO v5 face model (YOLOv5n-Face + ArcFace embeddings). Please download the model pack to enable face detection and identity clustering."
    } else {
        "Face recognition uses the on-device Buffalo_L model (InsightFace SCRFD + ArcFace 512-d). Please download the model pack to enable face detection and identity clustering."
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            Button(onClick = onDownloadModel) { Text("Download model") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

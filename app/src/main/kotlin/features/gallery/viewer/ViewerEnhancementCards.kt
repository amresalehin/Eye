package com.amresalehin.emre.gallery.viewer

import com.amresalehin.emre.core.ui.EmreTextField
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.amresalehin.emre.core.catalog.MediaColorPalette
import com.amresalehin.emre.core.catalog.MediaColorPaletteStore
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.catalog.MediaNoteEvents
import com.amresalehin.emre.core.catalog.MediaNoteStore

@Composable
fun ViewerNoteCard(
    item: MediaItem,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val noteStore = remember(context) { MediaNoteStore.getInstance(context.applicationContext) }
    val noteDataVersion by MediaNoteEvents.dataVersion.collectAsStateWithLifecycle()
    var savedNote by remember(item.uri) { mutableStateOf("") }
    var draftNote by remember(item.uri) { mutableStateOf("") }
    var isEditing by remember(item.uri) { mutableStateOf(false) }

    LaunchedEffect(item.uri, noteDataVersion) {
        val loaded = withContext(Dispatchers.IO) { noteStore.getNote(item.uri) }
        savedNote = loaded
        if (!isEditing) {
            draftNote = loaded
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Note",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!isEditing && savedNote.isNotBlank()) {
                IconButton(
                    onClick = {
                        draftNote = savedNote
                        isEditing = true
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Edit note",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (isEditing) {
            DetailCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    EmreTextField(
                        value = draftNote,
                        onValueChange = { draftNote = it },
                        placeholder = { Text("Write a note about this media…") },
                        minLines = 2,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (savedNote.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    val targetUri = item.uri
                                    scope.launch {
                                        val cleared = withContext(Dispatchers.IO) {
                                            noteStore.saveNote(targetUri, "")
                                        }
                                        if (cleared) {
                                            savedNote = ""
                                            draftNote = ""
                                            isEditing = false
                                        } else {
                                            android.widget.Toast.makeText(
                                                context,
                                                "Failed to clear note",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            ) {
                                Text("Clear", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        TextButton(onClick = {
                            draftNote = savedNote
                            isEditing = false
                        }) {
                            Text("Cancel")
                        }
                        Spacer(Modifier.width(6.dp))
                        Button(
                            onClick = {
                                val targetUri = item.uri
                                val trimmed = draftNote.trim()
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) {
                                        noteStore.saveNote(targetUri, trimmed)
                                    }
                                    if (saved) {
                                        savedNote = trimmed
                                        draftNote = trimmed
                                        isEditing = false
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            "Failed to save note",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            )
                        ) {
                            Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Save")
                        }
                    }
                }
            }
        } else if (savedNote.isNotBlank()) {
            DetailCard(
                onClick = {
                    draftNote = savedNote
                    isEditing = true
                }
            ) {
                Text(
                    text = savedNote,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable {
                        draftNote = ""
                        isEditing = true
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Add note",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ViewerMajorColorsCard(
    item: MediaItem,
    modifier: Modifier = Modifier,
    onSearchColor: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val colorStore = remember(context) { MediaColorPaletteStore.getInstance(context.applicationContext) }
    var palette by remember(item.uri) { mutableStateOf<MediaColorPalette?>(null) }
    var copiedHex by remember(item.uri) { mutableStateOf<String?>(null) }

    LaunchedEffect(item.uri) {
        palette = withContext(Dispatchers.IO) {
            colorStore.getOrExtractPalette(context.applicationContext, item)
        }
    }

    LaunchedEffect(copiedHex) {
        if (copiedHex != null) {
            delay(2000L)
            copiedHex = null
        }
    }

    val swatches = palette?.swatches.orEmpty()
    if (swatches.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Major Colours",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            val statusLabel = when {
                copiedHex != null -> "Copied $copiedHex"
                onSearchColor != null -> "Tap to search"
                else -> null
            }
            if (statusLabel != null) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (copiedHex != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = FontWeight.Medium
                )
            }
        }

        DetailCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                swatches.forEach { swatch ->
                    val colorKey = MediaColorPaletteStore.normalizeColorKey(swatch.name) ?: swatch.name
                    val colorLabel = colorKey.replaceFirstChar { ch ->
                        if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
                    }
                    fun copyHex() {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Color hex", swatch.hex))
                        copiedHex = swatch.hex
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .combinedClickable(
                                onClick = {
                                    if (onSearchColor != null && colorKey.isNotBlank()) {
                                        onSearchColor(colorKey)
                                    } else {
                                        copyHex()
                                    }
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    copyHex()
                                }
                            )
                            .padding(vertical = 6.dp, horizontal = 2.dp)
                            .testTag("viewer_color_swatch_$colorKey")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color(swatch.argb))
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                    CircleShape
                                )
                        )
                        if (colorLabel.isNotBlank()) {
                            Text(
                                text = colorLabel,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}


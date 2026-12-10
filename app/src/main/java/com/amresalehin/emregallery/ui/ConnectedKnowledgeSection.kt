package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
import com.amresalehin.emregallery.knowledge.AssociativeRecallEngine
import com.amresalehin.emregallery.knowledge.KnowledgeGraphEvents
import com.amresalehin.emregallery.knowledge.KnowledgeGraphStore
import com.amresalehin.emregallery.knowledge.MediaConnectedKnowledge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Compact, zero-clutter section for ViewerDetailsDrawer displaying the current photo's
 * consolidated chapter, people, place, notes, extracted concepts, and associatively connected memories.
 * Renders nothing if this media item has not been connected in the knowledge graph yet.
 */
@Composable
fun ConnectedKnowledgeSection(
    mediaUri: String,
    onOpenTag: ((String) -> Unit)? = null,
    onOpenRelatedMedia: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var graphTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        KnowledgeGraphEvents.updates.collect { graphTick++ }
    }

    val connected by produceState<MediaConnectedKnowledge?>(initialValue = null, mediaUri, graphTick) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val store = KnowledgeGraphStore.getInstance(context.applicationContext)
                AssociativeRecallEngine(store, context.applicationContext).recallConnectedToMedia(mediaUri, maxRelatedMedia = 8)
            }.getOrNull()
        }
    }

    val data = connected ?: return
    if (!data.hasAnyContent) return

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Connected Knowledge",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }

            data.episode?.let { ep ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.CalendarMonth,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ep.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (ep.summary.isNotBlank()) {
                                Text(
                                    text = ep.summary,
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

            // People & Place chips
            if (data.people.isNotEmpty() || data.place != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    data.place?.let { place ->
                        KnowledgeEntityChip(
                            icon = Icons.Default.Place,
                            label = place.label,
                            enabled = onOpenTag != null,
                            onClick = { onOpenTag?.invoke(place.label) }
                        )
                    }
                    data.people.take(5).forEach { person ->
                        KnowledgeEntityChip(
                            icon = Icons.Default.Face,
                            label = person.label,
                            enabled = onOpenTag != null,
                            onClick = { onOpenTag?.invoke(person.label) }
                        )
                    }
                }
            }

            if (data.concepts.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    data.concepts.take(6).forEach { concept ->
                        KnowledgeEntityChip(
                            icon = Icons.Default.Tag,
                            label = concept.label,
                            enabled = onOpenTag != null,
                            onClick = { onOpenTag?.invoke(concept.label) }
                        )
                    }
                }
            }

            if (data.notes.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    data.notes.take(3).forEach { note ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = onOpenTag != null) {
                                    onOpenTag?.invoke(note.label)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Notes,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(7.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = note.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (note.summary.isNotBlank()) {
                                        Text(
                                            text = note.summary,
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
                }
            }

            if (data.relatedMedia.isNotEmpty()) {
                Text(
                    text = "Related memories",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(data.relatedMedia, key = { it.node.id }) { hit ->
                        Column(
                            modifier = Modifier.width(72.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AsyncImage(
                                model = hit.node.canonicalKey,
                                contentDescription = hit.node.label,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = onOpenRelatedMedia != null) {
                                        onOpenRelatedMedia?.invoke(hit.node.canonicalKey)
                                    }
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = hit.reason,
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
    }
}

@Composable
private fun KnowledgeEntityChip(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

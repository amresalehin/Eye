package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.knowledge.AssociativeRecallEngine
import com.amresalehin.emregallery.knowledge.KnowledgeGraphEvents
import com.amresalehin.emregallery.knowledge.KnowledgeGraphStore
import com.amresalehin.emregallery.knowledge.MediaConnectedKnowledge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Clean "Similar" section for ViewerDetailsDrawer showing only related media thumbnails.
 * Positioned at the bottom of the Overview tab directly above Metadata.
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
                AssociativeRecallEngine(store, context.applicationContext)
                    .recallConnectedToMedia(mediaUri, maxRelatedMedia = 12)
            }.getOrNull()
        }
    }

    val relatedMedia = connected?.relatedMedia.orEmpty()
    if (relatedMedia.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Similar",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "${relatedMedia.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 2.dp)
        ) {
            items(relatedMedia, key = { it.node.id }) { hit ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .size(88.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = onOpenRelatedMedia != null) {
                            onOpenRelatedMedia?.invoke(hit.node.canonicalKey)
                        }
                ) {
                    AsyncImage(
                        model = hit.node.canonicalKey,
                        contentDescription = hit.node.label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

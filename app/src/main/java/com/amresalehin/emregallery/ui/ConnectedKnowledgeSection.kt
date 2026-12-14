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
import com.amresalehin.emregallery.knowledge.MediaSimilarityGraphEngine
import com.amresalehin.emregallery.semantic.MediaKnowledgeEvents
import com.amresalehin.emregallery.semantic.SemanticStoreEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
        var refreshJob: Job? = null
        fun scheduleRefresh() {
            refreshJob?.cancel()
            refreshJob = launch {
                delay(1_000L)
                graphTick++
            }
        }
        launch { SemanticStoreEvents.updates.collect { scheduleRefresh() } }
        launch { MediaKnowledgeEvents.updates.collect { scheduleRefresh() } }
    }
    val related by produceState<List<Pair<String, Float>>>(initialValue = emptyList(), mediaUri, graphTick) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                MediaSimilarityGraphEngine.findSimilarMedia(context.applicationContext, mediaUri, limit = 12)
            }.getOrDefault(emptyList())
        }
    }
    if (related.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Similar", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(related.size.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(related, key = { it.first }) { (uri, _) ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.size(88.dp).clip(RoundedCornerShape(14.dp)).clickable(enabled = onOpenRelatedMedia != null) {
                        onOpenRelatedMedia?.invoke(uri)
                    }
                ) {
                    AsyncImage(model = uri, contentDescription = "Related media", contentScale = ContentScale.Crop)
                }
            }
        }
    }
}

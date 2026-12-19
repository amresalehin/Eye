package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.semantic.SemanticSearchHit
import com.amresalehin.emregallery.semantic.SemanticStoreEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Clean "Similar" section for ViewerDetailsDrawer powered directly by visual
 * image embeddings ([SemanticEmbeddingStore.findSimilarToMedia]).
 */
@Composable
fun ConnectedKnowledgeSection(
    mediaUri: String,
    @Suppress("UNUSED_PARAMETER") onOpenTag: ((String) -> Unit)? = null,
    onOpenRelatedMedia: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var updateTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        SemanticStoreEvents.updates.collect { updateTick++ }
    }

    val similarHits by produceState<List<SemanticSearchHit>>(initialValue = emptyList(), mediaUri, updateTick) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val appCtx = context.applicationContext
                val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
                SemanticEmbeddingStore.getInstance(appCtx).findSimilarToMedia(
                    mediaUri = mediaUri,
                    minSimilarity = 0.50f,
                    limit = 12,
                    modelId = profile.visionModelId
                )
            }.getOrDefault(emptyList())
        }
    }

    if (similarHits.isEmpty()) return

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
                text = "${similarHits.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        LazyRow(
            flingBehavior = rememberGalleryFlingBehavior(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 2.dp)
        ) {
            items(similarHits, key = { it.mediaUri }) { hit ->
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
                            onOpenRelatedMedia?.invoke(hit.mediaUri)
                        }
                ) {
                    AsyncImage(
                        model = remember(hit.mediaUri, context) {
                            ThumbnailUtils.buildThumbnailRequest(context, hit.mediaUri)
                        },
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

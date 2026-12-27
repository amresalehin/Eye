package com.amresalehin.emregallery.gallery.viewer

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.amresalehin.emregallery.pkm.vault.KnowledgeKind
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEdge
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkStore
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkType
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri
import com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.SemanticSearchHit
import com.amresalehin.emregallery.intelligence.semantic.SemanticStoreEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import com.amresalehin.emregallery.core.media.ThumbnailUtils
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emregallery.pkm.vault.InAppMarkdownNoteDialog
import com.amresalehin.emregallery.pkm.vault.isInAppEditableTextFile

/**
 * Unified "Connected Knowledge" section for ViewerDetailsDrawer:
 * 1. Explicit bidirectional links & backlinks from [KnowledgeLinkStore]
 *    (Vault Markdown notes, `[[wikilinks]]`, and cross-referenced media).
 * 2. Visually similar media powered by [SemanticEmbeddingStore.findSimilarToMedia].
 */
@Composable
fun ConnectedKnowledgeSection(
    mediaUri: String,
    onOpenTag: ((String) -> Unit)? = null,
    onOpenRelatedMedia: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var updateTick by remember { mutableIntStateOf(0) }
    var linkTick by remember { mutableIntStateOf(0) }
    var activeNoteFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(Unit) {
        SemanticStoreEvents.updates.collect { updateTick++ }
    }
    LaunchedEffect(Unit) {
        KnowledgeLinkEvents.version.collect { linkTick++ }
    }

    val linkedEdges by produceState<List<KnowledgeLinkEdge>>(initialValue = emptyList(), mediaUri, linkTick) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val store = KnowledgeLinkStore.getInstance(context.applicationContext)
                val backlinks = store.getBacklinks(mediaUri)
                val outgoing = store.getOutgoingLinks(mediaUri, excludeTags = false)
                (backlinks + outgoing).distinctBy { "${it.sourceUri}|${it.targetUri}|${it.linkType.wire}" }
            }.getOrDefault(emptyList())
        }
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

    if (linkedEdges.isEmpty() && similarHits.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (linkedEdges.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Linked Knowledge",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${linkedEdges.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                LazyRow(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 2.dp)
                ) {
                    items(
                        items = linkedEdges,
                        key = { "${it.sourceUri}|${it.targetUri}|${it.linkType.wire}" }
                    ) { edge ->
                        val isBacklink = edge.targetUri == mediaUri
                        val peerUri = if (isBacklink) edge.sourceUri else edge.targetUri
                        val peerKind = KnowledgeUri.kindOf(peerUri)
                        val label = if (isBacklink) {
                            KnowledgeUri.displayLabel(peerUri)
                        } else {
                            edge.targetLabel.ifBlank { KnowledgeUri.displayLabel(peerUri) }
                        }
                        val localPath = KnowledgeUri.extractLocalPath(peerUri)
                        val isActionable = (edge.linkType == KnowledgeLinkType.TAG && onOpenTag != null) ||
                            (peerKind == KnowledgeKind.MEDIA && onOpenRelatedMedia != null) ||
                            !localPath.isNullOrBlank()

                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = isActionable) {
                                    when {
                                        edge.linkType == KnowledgeLinkType.TAG && onOpenTag != null -> {
                                            onOpenTag(label.removePrefix("#"))
                                        }
                                        peerKind == KnowledgeKind.MEDIA && onOpenRelatedMedia != null -> {
                                            onOpenRelatedMedia(peerUri)
                                        }
                                        !localPath.isNullOrBlank() -> {
                                            val file = File(localPath)
                                            if (file.exists()) {
                                                if (isInAppEditableTextFile(file)) {
                                                    activeNoteFile = file
                                                } else {
                                                    runCatching {
                                                        val contentUri = FileProvider.getUriForFile(
                                                            context,
                                                            "${context.packageName}.fileprovider",
                                                            file
                                                        )
                                                        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                                            setDataAndType(contentUri, "*/*")
                                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                        }
                                                        context.startActivity(viewIntent)
                                                    }.onFailure {
                                                        Toast.makeText(
                                                            context,
                                                            "File: ${file.name}",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                if (edge.linkType != KnowledgeLinkType.TAG) {
                                    Icon(
                                        imageVector = when (peerKind) {
                                            KnowledgeKind.MEDIA -> Icons.Outlined.Photo
                                            else -> Icons.Outlined.Folder
                                        },
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (similarHits.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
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
    }

    activeNoteFile?.let { file ->
        InAppMarkdownNoteDialog(
            file = file,
            onDismiss = { activeNoteFile = null },
            onSaved = { linkTick++ }
        )
    }
}

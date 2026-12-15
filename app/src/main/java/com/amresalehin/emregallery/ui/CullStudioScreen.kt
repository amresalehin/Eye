package com.amresalehin.emregallery.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.MediaQualityScore
import com.amresalehin.emregallery.data.MediaQualityScorer
import kotlinx.coroutines.launch
import java.util.Locale

private enum class CullFilterMode(val label: String) {
    ALL_PHOTOS("All Photos"),
    BLURRY("Blurry / Low Quality"),
    SCREENSHOTS("Screenshots")
}

/**
 * Automated Best-Shot Picker & Rapid Swipe-to-Cull Studio.
 * Scores photos via [MediaQualityScorer] (Laplacian sharpness, exposure, resolution, faces)
 * and lets the user rapidly Keep, Favourite, or Bin clutter.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CullStudioScreen(
    allMedia: List<MediaItem>,
    onToggleFavourite: (String) -> Unit,
    onMoveToBin: (List<MediaItem>) -> Unit,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var filterMode by remember { mutableStateOf(CullFilterMode.ALL_PHOTOS) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var isScanningBlurry by remember { mutableStateOf(false) }
    var scoreCache by remember { mutableStateOf<Map<String, MediaQualityScore>>(emptyMap()) }
    var binnedCount by remember { mutableIntStateOf(0) }
    var keptCount by remember { mutableIntStateOf(0) }

    val photos = remember(allMedia) { allMedia.filter { !it.isVideo && !it.isTrashed } }

    val queue = remember(photos, filterMode, scoreCache) {
        when (filterMode) {
            CullFilterMode.ALL_PHOTOS -> photos
            CullFilterMode.SCREENSHOTS -> photos.filter {
                val h = "${it.relativePath} ${it.name}".lowercase(Locale.ROOT)
                h.contains("screenshot") || h.contains("screen_shot")
            }
            CullFilterMode.BLURRY -> photos.filter { scoreCache[it.uri]?.isBlurry == true }
        }
    }

    val safeIndex = currentIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
    val currentItem = queue.getOrNull(safeIndex)
    val currentScore = currentItem?.let { scoreCache[it.uri] }

    LaunchedEffect(currentItem?.uri) {
        val item = currentItem ?: return@LaunchedEffect
        if (!scoreCache.containsKey(item.uri)) {
            val score = MediaQualityScorer.scoreItem(context, item)
            scoreCache = scoreCache + (item.uri to score)
        }
    }

    LaunchedEffect(filterMode) {
        currentIndex = 0
        if (filterMode == CullFilterMode.BLURRY && !isScanningBlurry) {
            isScanningBlurry = true
            val batch = photos.take(80)
            val updated = scoreCache.toMutableMap()
            for (p in batch) {
                if (!updated.containsKey(p.uri)) {
                    updated[p.uri] = MediaQualityScorer.scoreItem(context, p)
                }
            }
            scoreCache = updated
            isScanningBlurry = false
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                title = {
                    Column {
                        Text("Cull Studio", fontWeight = FontWeight.Bold)
                        Text(
                            "Kept $keptCount · Binned $binnedCount · Queue ${queue.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val blurryItems = remember(photos, scoreCache) {
                        photos.filter { scoreCache[it.uri]?.isBlurry == true }
                    }
                    if (blurryItems.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                onMoveToBin(blurryItems)
                                binnedCount += blurryItems.size
                                Toast.makeText(
                                    context,
                                    "Moved ${blurryItems.size} blurry photos to Bin",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        ) {
                            Text("Bin ${blurryItems.size} Blurry")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CullFilterMode.entries.forEach { mode ->
                    FilterChip(
                        selected = filterMode == mode,
                        onClick = { filterMode = mode },
                        label = { Text(mode.label) }
                    )
                }
            }

            if (isScanningBlurry) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator()
                        Text("Analyzing sharpness & exposure…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else if (currentItem == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(40.dp))
                        Text("Queue complete!", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "No remaining items in ${filterMode.label}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                // Main review card
                ElevatedCard(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Box(Modifier.fillMaxSize()) {
                        AsyncImage(
                            model = ThumbnailUtils.buildViewerRequest(context, currentItem.uri, false),
                            contentDescription = currentItem.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        )
                        // Quality HUD overlay
                        if (currentScore != null) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(12.dp)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Text(
                                        text = "Score ${currentScore.overallScore.toInt()}/100 · ${currentScore.reason}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (currentScore.isBlurry) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        }
                                    )
                                    Text(
                                        text = "Sharpness ${currentScore.sharpnessScore.toInt()}% · Exposure ${currentScore.exposureScore.toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        currentItem.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${safeIndex + 1} of ${queue.size} · ${currentItem.width}×${currentItem.height}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = { onOpenInViewer(currentItem, queue) }) {
                                    Text("Inspect")
                                }
                            }
                        }
                    }
                }

                // Rapid action controls: Bin / Favourite / Keep
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = {
                            onMoveToBin(listOf(currentItem))
                            binnedCount++
                            if (currentIndex < queue.lastIndex) currentIndex++
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ),
                        shape = CircleShape,
                        modifier = Modifier.height(52.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Bin")
                    }

                    FilledTonalIconButton(
                        onClick = {
                            onToggleFavourite(currentItem.uri)
                            keptCount++
                            if (currentIndex < queue.lastIndex) currentIndex++
                        },
                        modifier = Modifier.size(52.dp)
                    ) {
                        Icon(Icons.Default.Favorite, contentDescription = "Favourite & Next")
                    }

                    Button(
                        onClick = {
                            keptCount++
                            if (currentIndex < queue.lastIndex) currentIndex++
                        },
                        shape = CircleShape,
                        modifier = Modifier.height(52.dp)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Keep")
                    }
                }
            }
        }
    }
}

package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.MediaItem
import java.util.Locale
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction

data class DuplicateAlbumPair(
    val primary: CustomAlbum,
    val secondary: CustomAlbum,
    val primaryCount: Int,
    val secondaryCount: Int
)

data class SuggestedAlbumCluster(
    val title: String,
    val uris: List<String>,
    val previewUri: String?
)

data class AlbumTidyReport(
    val emptyAlbums: List<CustomAlbum>,
    val duplicatePairs: List<DuplicateAlbumPair>,
    val tinyAlbums: List<Pair<CustomAlbum, Int>>,
    val unorganizedCount: Int,
    val suggestedClusters: List<SuggestedAlbumCluster>
) {
    val totalIssues: Int
        get() = emptyAlbums.size + duplicatePairs.size + tinyAlbums.size
}

internal fun analyzeAlbumsForTidyUp(
    albums: List<CustomAlbum>,
    media: List<MediaItem>,
    hidden: Set<String>,
    inBin: Set<String>,
    archive: Set<String>
): AlbumTidyReport {
    val activeMedia = media.filter { it.uri !in hidden && it.uri !in inBin && it.uri !in archive }
    val activeUris = activeMedia.mapTo(HashSet(activeMedia.size)) { it.uri }

    val countByAlbumId = albums.associate { album ->
        album.id to album.mediaUris.count { it in activeUris }
    }

    val emptyAlbums = albums.filter { (countByAlbumId[it.id] ?: 0) == 0 }
    val tinyAlbums = albums
        .mapNotNull { album ->
            val count = countByAlbumId[album.id] ?: 0
            if (count in 1..2) album to count else null
        }
        .sortedBy { it.second }

    // Detect duplicate/near-duplicate album names (case-insensitive, stripped trailing digits/punctuation)
    fun normName(raw: String): String = raw.lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
        .replace(Regex("\\s+\\d+$"), "")
        .trim()

    val duplicatePairs = mutableListOf<DuplicateAlbumPair>()
    val byNorm = albums.groupBy { normName(it.name) }.filterKeys { it.isNotBlank() }
    byNorm.values.forEach { group ->
        if (group.size >= 2) {
            val sorted = group.sortedByDescending { countByAlbumId[it.id] ?: 0 }
            val primary = sorted.first()
            sorted.drop(1).forEach { secondary ->
                duplicatePairs += DuplicateAlbumPair(
                    primary = primary,
                    secondary = secondary,
                    primaryCount = countByAlbumId[primary.id] ?: 0,
                    secondaryCount = countByAlbumId[secondary.id] ?: 0
                )
            }
        }
    }

    val assignedUris = albums.flatMapTo(HashSet()) { it.mediaUris }
    val unorganizedMedia = activeMedia.filter { it.uri !in assignedUris }
    val existingNamesLower = albums.mapTo(HashSet()) { it.name.lowercase(Locale.ROOT) }
    val suggestedClusters = unorganizedMedia
        .groupBy { item ->
            item.relativePath.trimEnd('/').substringAfterLast('/').ifBlank { "Camera" }
        }
        .entries
        .filter { (folderName, items) ->
            items.size >= 5 && folderName.lowercase(Locale.ROOT) !in existingNamesLower
        }
        .sortedByDescending { it.value.size }
        .take(5)
        .map { (folderName, items) ->
            SuggestedAlbumCluster(
                title = folderName,
                uris = items.map { it.uri },
                previewUri = items.firstOrNull()?.uri
            )
        }

    return AlbumTidyReport(
        emptyAlbums = emptyAlbums,
        duplicatePairs = duplicatePairs,
        tinyAlbums = tinyAlbums,
        unorganizedCount = unorganizedMedia.size,
        suggestedClusters = suggestedClusters
    )
}

@Composable
fun TidyUpAlbumsScreen(
    albums: List<CustomAlbum>,
    media: List<MediaItem>,
    hidden: Set<String>,
    inBin: Set<String>,
    archive: Set<String>,
    onOpenAlbum: (CustomAlbum) -> Unit,
    onDeleteAlbum: (String) -> Unit,
    onMergeAlbums: (sourceAlbumId: String, targetAlbumId: String) -> Unit,
    onCreateAlbumWithMedia: (name: String, uris: Collection<String>) -> Unit,
    onBack: () -> Unit
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val pageBackground = MaterialTheme.colorScheme.background
    val cardBackground = MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(
        1.dp,
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var searchQuery by remember { mutableStateOf("") }
    val report = remember(albums, media, hidden, inBin, archive) {
        analyzeAlbumsForTidyUp(albums, media, hidden, inBin, archive)
    }
    val trimmedQuery = searchQuery.trim().lowercase(Locale.ROOT)
    val filteredEmptyAlbums = remember(report.emptyAlbums, trimmedQuery) {
        if (trimmedQuery.isEmpty()) report.emptyAlbums
        else report.emptyAlbums.filter { it.name.lowercase(Locale.ROOT).contains(trimmedQuery) }
    }
    val filteredDuplicatePairs = remember(report.duplicatePairs, trimmedQuery) {
        if (trimmedQuery.isEmpty()) report.duplicatePairs
        else report.duplicatePairs.filter {
            it.primary.name.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                it.secondary.name.lowercase(Locale.ROOT).contains(trimmedQuery)
        }
    }
    val filteredTinyAlbums = remember(report.tinyAlbums, trimmedQuery) {
        if (trimmedQuery.isEmpty()) report.tinyAlbums
        else report.tinyAlbums.filter { it.first.name.lowercase(Locale.ROOT).contains(trimmedQuery) }
    }
    val filteredSuggestedClusters = remember(report.suggestedClusters, trimmedQuery) {
        if (trimmedQuery.isEmpty()) report.suggestedClusters
        else report.suggestedClusters.filter { it.title.lowercase(Locale.ROOT).contains(trimmedQuery) }
    }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
            .testTag("tidy_up_albums_screen")
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 72.dp,
                bottom = navBarBottom + 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!feedbackMessage.isNullOrBlank()) {
                item(key = "tidy_feedback") {
                    Surface(
                        onClick = { feedbackMessage = null },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = feedbackMessage.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Summary header card
            item(key = "tidy_summary") {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = cardBackground,
                    border = cardBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (report.totalIssues == 0) Icons.Default.Check else Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (report.totalIssues == 0) "Albums are tidy" else "${report.totalIssues} cleanup suggestions",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${albums.size} albums · ${report.unorganizedCount} unorganized photos",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 1. Empty Albums
            if (filteredEmptyAlbums.isNotEmpty()) {
                item(key = "tidy_empty_section") {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = cardBackground,
                        border = cardBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Empty albums (${filteredEmptyAlbums.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                TextButton(
                                    onClick = {
                                        val count = report.emptyAlbums.size
                                        report.emptyAlbums.forEach { onDeleteAlbum(it.id) }
                                        feedbackMessage = "Deleted $count empty ${if (count == 1) "album" else "albums"}"
                                    }
                                ) {
                                    Text("Delete all", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            filteredEmptyAlbums.forEach { album ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.FolderOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = album.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            onDeleteAlbum(album.id)
                                            feedbackMessage = "Deleted \"${album.name}\""
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "Delete",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Duplicate / Similar Albums
            if (filteredDuplicatePairs.isNotEmpty()) {
                item(key = "tidy_duplicates_section") {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = cardBackground,
                        border = cardBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Similar album names (${filteredDuplicatePairs.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            filteredDuplicatePairs.forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${pair.secondary.name} → ${pair.primary.name}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${pair.secondaryCount} + ${pair.primaryCount} items",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Surface(
                                        onClick = {
                                            onMergeAlbums(pair.secondary.id, pair.primary.id)
                                            feedbackMessage = "Merged \"${pair.secondary.name}\" into \"${pair.primary.name}\""
                                        },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.inverseSurface
                                    ) {
                                        Text(
                                            text = "Merge",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Tiny Albums (1–2 items)
            if (filteredTinyAlbums.isNotEmpty()) {
                item(key = "tidy_tiny_section") {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = cardBackground,
                        border = cardBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Small albums (${filteredTinyAlbums.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            filteredTinyAlbums.forEach { (album, count) ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = album.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "$count ${if (count == 1) "item" else "items"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(onClick = { onOpenAlbum(album) }) {
                                        Text("Open")
                                    }
                                    IconButton(
                                        onClick = {
                                            onDeleteAlbum(album.id)
                                            feedbackMessage = "Deleted \"${album.name}\""
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "Delete",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Suggested New Albums from Unorganized Folders
            if (filteredSuggestedClusters.isNotEmpty()) {
                item(key = "tidy_suggested_header") {
                    Text(
                        text = "Quick organize",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                    )
                }
                items(filteredSuggestedClusters, key = { it.title }) { cluster ->
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = cardBackground,
                        border = cardBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (cluster.previewUri != null) {
                                AsyncImage(
                                    model = cluster.previewUri,
                                    contentDescription = cluster.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cluster.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${cluster.uris.size} unorganized items",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                onClick = {
                                    onCreateAlbumWithMedia(cluster.title, cluster.uris)
                                    feedbackMessage = "Created \"${cluster.title}\" (${cluster.uris.size} items)"
                                },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.inverseSurface
                            ) {
                                Text(
                                    text = "Create",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.inverseOnSurface,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Wide floating top search bar matching KnowledgeScreen, DeviceFoldersScreen, and SettingsScreen
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 4.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search tidy up albums…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    keyboardController?.hide()
                                    focusManager.clearFocus()
                                }
                            ),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear search",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Spacer(Modifier.width(12.dp))
                    }
                }
            }
        }
    }
}

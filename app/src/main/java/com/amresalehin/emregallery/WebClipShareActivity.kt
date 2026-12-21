package com.amresalehin.emregallery

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.amresalehin.emregallery.data.MediaClassifier
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.pkm.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.pkm.WebClipResult
import com.amresalehin.emregallery.pkm.WebClipperEngine
import com.amresalehin.emregallery.ui.theme.EmreGalleryTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dedicated translucent Android share-sheet target for Webclipping to Vault.
 * Completely independent of [ShareReceiverActivity] and the media downloader:
 * never mounts DownloaderResultsPage or runs media extraction.
 */
class WebClipShareActivity : ComponentActivity() {

    private data class IncomingClipPayload(
        val url: String?,
        val plainText: String?,
        val sharedQuote: String?,
        val subject: String?,
        val sharedUri: Uri? = null,
        val sharedMimeType: String? = null
    )

    private val payloadState = mutableStateOf<IncomingClipPayload?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val initialPayload = extractPayload(intent)
        if (initialPayload == null) {
            Toast.makeText(this, "No link or text found to clip", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        payloadState.value = initialPayload

        val preferences = PreferencesRepository.getInstance(applicationContext)
        lifecycleScope.launch {
            val safeThemeFlow = preferences.theme.catch { error ->
                Log.e(TAG, "Failed to read theme preference; falling back to system", error)
                emit("system")
            }
            val initialTheme = safeThemeFlow.first()
            setContent {
                val theme by safeThemeFlow.collectAsStateWithLifecycle(initialValue = initialTheme)
                val payload by payloadState
                EmreGalleryTheme(theme = theme, surfaceColor = Color.Transparent) {
                    payload?.let { current ->
                        WebClipShareSheet(
                            url = current.url,
                            plainText = current.plainText,
                            sharedUri = current.sharedUri,
                            sharedMimeType = current.sharedMimeType,
                            initialQuote = current.sharedQuote.orEmpty(),
                            initialTitle = current.subject.orEmpty(),
                            onDismiss = { finishWithFade() }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        extractPayload(intent)?.let { payloadState.value = it }
    }

    private fun extractPayload(intent: Intent?): IncomingClipPayload? {
        if (intent == null || intent.action != Intent.ACTION_SEND) return null
        val mime = intent.type?.lowercase().orEmpty()
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()?.takeIf { it.isNotBlank() }

        @Suppress("DEPRECATION")
        val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        } ?: intent.clipData?.let { cd ->
            if (cd.itemCount > 0) cd.getItemAt(0).uri else null
        }

        if (streamUri != null && (mime.startsWith("image/") || mime == "application/pdf")) {
            return IncomingClipPayload(
                url = null,
                plainText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotBlank() },
                sharedQuote = null,
                subject = subject,
                sharedUri = streamUri,
                sharedMimeType = mime
            )
        }

        val rawText = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.dataString
            ?: intent.clipData?.let { cd ->
                if (cd.itemCount > 0) cd.getItemAt(0).text?.toString() ?: cd.getItemAt(0).uri?.toString() else null
            }
        val trimmed = rawText?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val extractedUrl = MediaClassifier.extractFirstUrl(trimmed)
        // Preserve any quoted/highlighted text shared alongside the URL (e.g. Chrome/Reddit/X share)
        val sharedQuote = if (extractedUrl != null) {
            val remainder = trimmed.replace(extractedUrl, "")
                .trim()
                .trim('"', '\'', '“', '”', '-', '–', '—')
                .trim()
            if (remainder.isNotBlank() && !remainder.equals(subject, ignoreCase = true)) remainder else null
        } else {
            null
        }
        return IncomingClipPayload(
            url = extractedUrl,
            plainText = if (extractedUrl == null) trimmed else null,
            sharedQuote = sharedQuote,
            subject = subject
        )
    }

    private fun finishWithFade() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, android.R.anim.fade_out)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, android.R.anim.fade_out)
        }
    }

    companion object {
        private const val TAG = "WebClipShareActivity"
    }
}

@Composable
private fun WebClipShareSheet(
    url: String?,
    plainText: String?,
    sharedUri: Uri?,
    sharedMimeType: String?,
    initialQuote: String,
    initialTitle: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backProgress = remember { Animatable(0f) }

    var titleInput by remember(url, plainText, initialTitle) { mutableStateOf(initialTitle) }
    var tagsInput by remember(url, plainText) { mutableStateOf("") }
    var highlightInput by remember(url, initialQuote) { mutableStateOf(initialQuote) }
    var selectedCategory by remember(url, plainText) { mutableStateOf<String?>(null) }
    var showDetails by remember(url, initialQuote) { mutableStateOf(initialQuote.isNotBlank()) }
    var isSaving by remember { mutableStateOf(false) }
    var alreadySavedTitle by remember(url) { mutableStateOf<String?>(null) }

    val isSharedImage = sharedUri != null && sharedMimeType?.startsWith("image/") == true
    val isSharedPdf = sharedUri != null && sharedMimeType == "application/pdf"
    val hostLabel = remember(url, isSharedImage, isSharedPdf) {
        when {
            isSharedImage -> "Image (OCR)"
            isSharedPdf -> "PDF Document"
            url.isNullOrBlank() -> "Quick Note"
            else -> runCatching { Uri.parse(url).host?.removePrefix("www.") }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Web Link"
        }
    }

    LaunchedEffect(url) {
        if (url.isNullOrBlank()) {
            alreadySavedTitle = null
            return@LaunchedEffect
        }
        alreadySavedTitle = withContext(Dispatchers.IO) {
            val canonical = WebClipperEngine.canonicalizeUrl(url) ?: return@withContext null
            val existing = WebClipperEngine.findClipByCanonicalUrlCached(context.applicationContext, canonical)
                ?: return@withContext null
            runCatching {
                KnowledgeVaultManager.parseMarkdownWithFrontmatter(
                    existing.readText(),
                    fallbackTitle = existing.nameWithoutExtension
                ).metadata.title
            }.getOrNull() ?: existing.nameWithoutExtension
        }
    }

    PredictiveBackHandler { progress: Flow<BackEventCompat> ->
        var cancelled = false
        try {
            progress.collect { backEvent ->
                backProgress.snapTo(backEvent.progress)
            }
            onDismiss()
        } catch (e: CancellationException) {
            cancelled = true
            scope.launch {
                backProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f)
                )
            }
            throw e
        } finally {
            if (!cancelled) {
                scope.launch { backProgress.snapTo(0f) }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = backProgress.value.coerceIn(0f, 1f)
                alpha = (1f - p * 0.7f).coerceIn(0f, 1f)
            }
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .testTag("webclip_share_root"),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.background,
            tonalElevation = 0.dp,
            shadowElevation = 16.dp,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val p = backProgress.value.coerceIn(0f, 1f)
                    translationY = size.height * 0.25f * p
                    val s = 1f - (p * 0.05f)
                    scaleX = s
                    scaleY = s
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { /* consume clicks inside sheet */ }
                )
                .testTag("webclip_share_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 10.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Drag handle
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .background(
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                                CircleShape
                            )
                    )
                }

                // Minimal Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Save",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = hostLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                // URL / snippet preview card
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Language,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                        Text(
                            text = url ?: plainText.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                if (!alreadySavedTitle.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Already saved: $alreadySavedTitle",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                // Category pills (for URL clips)
                if (url != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val options = listOf<String?>(null) + WebClipperEngine.KNOWN_CATEGORIES
                        options.forEach { cat ->
                            val selected = selectedCategory == cat
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { selectedCategory = cat }
                            ) {
                                Text(
                                    text = cat ?: "Auto",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                // Optional metadata toggle (keeps 1-tap share clean; auto-expands when a quote is shared)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showDetails = !showDetails }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (showDetails) "Hide details" else "Details",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!showDetails && (titleInput.isNotBlank() || tagsInput.isNotBlank() || highlightInput.isNotBlank())) {
                        Text(
                            text = "Edited",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                }

                AnimatedVisibility(visible = showDetails) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = titleInput,
                            onValueChange = { titleInput = it },
                            label = { Text("Title") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = tagsInput,
                            onValueChange = { tagsInput = it },
                            label = { Text("Tags") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (url != null) {
                            OutlinedTextField(
                                value = highlightInput,
                                onValueChange = { highlightInput = it },
                                label = { Text("Note") },
                                minLines = 1,
                                maxLines = 4,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))

                // Monochrome primary action capsule
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("webclip_share_save_button"),
                    onClick = {
                        if (isSaving) return@Surface
                        isSaving = true
                        val parsedTags = tagsInput
                            .split(',', ';')
                            .map { it.trim().removePrefix("#").lowercase() }
                            .filter { it.isNotBlank() }
                        val customTitle = titleInput.trim().takeIf { it.isNotBlank() }
                        val initialHighlight = highlightInput.trim().takeIf { it.isNotBlank() }
                        scope.launch {
                            val appCtx = context.applicationContext
                            val toastMsg = when {
                                isSharedImage && sharedUri != null -> {
                                    when (
                                        val res = WebClipperEngine.saveImageBookmark(
                                            context = appCtx,
                                            imageUri = sharedUri,
                                            title = customTitle,
                                            note = plainText,
                                            tags = parsedTags,
                                            category = selectedCategory
                                        )
                                    ) {
                                        is WebClipResult.Saved -> "Saved image bookmark (OCR indexed)"
                                        is WebClipResult.DuplicateSkipped -> "Already saved: ${res.existing.title}"
                                        is WebClipResult.Failed -> "Save failed: ${res.message}"
                                    }
                                }
                                isSharedPdf && sharedUri != null -> {
                                    when (
                                        val res = WebClipperEngine.savePdfBookmark(
                                            context = appCtx,
                                            pdfUri = sharedUri,
                                            title = customTitle,
                                            tags = parsedTags,
                                            category = selectedCategory
                                        )
                                    ) {
                                        is WebClipResult.Saved -> "Saved PDF bookmark"
                                        is WebClipResult.DuplicateSkipped -> "Already saved: ${res.existing.title}"
                                        is WebClipResult.Failed -> "Save failed: ${res.message}"
                                    }
                                }
                                url != null -> {
                                    val baseTags = (listOf("web-clip") + parsedTags).distinct()
                                    when (
                                        val res = WebClipperEngine.enqueueDurableUrlClip(
                                            context = appCtx,
                                            url = url,
                                            fallbackTitle = customTitle,
                                            baseTags = baseTags,
                                            categoryOverride = selectedCategory,
                                            initialHighlight = initialHighlight
                                        )
                                    ) {
                                        is WebClipResult.Saved -> {
                                            if (res.updatedExisting) "Refreshing bookmark in background…" else "Saved! Enriching in background…"
                                        }
                                        is WebClipResult.DuplicateSkipped ->
                                            if (initialHighlight != null) "Added highlight to: ${res.existing.title}"
                                            else "Already bookmarked: ${res.existing.title}"
                                        is WebClipResult.Failed ->
                                            "Clip failed: ${res.message}"
                                    }
                                }
                                else -> {
                                    when (
                                        val res = WebClipperEngine.saveQuickNoteBookmark(
                                            context = appCtx,
                                            title = customTitle,
                                            body = plainText.orEmpty(),
                                            tags = parsedTags,
                                            category = selectedCategory
                                        )
                                    ) {
                                        is WebClipResult.Saved -> "Saved note bookmark"
                                        is WebClipResult.DuplicateSkipped -> "Already saved: ${res.existing.title}"
                                        is WebClipResult.Failed -> "Save failed: ${res.message}"
                                    }
                                }
                            }
                            Toast.makeText(appCtx, toastMsg, Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                    }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BookmarkAdd,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = when {
                                isSaving -> "Saving…"
                                isSharedImage -> "Save Image (OCR)"
                                isSharedPdf -> "Save PDF"
                                url != null -> "Save Bookmark"
                                else -> "Save Note"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.inverseOnSurface
                        )
                    }
                }
            }
        }
    }
}

package com.amresalehin.emregallery

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import kotlinx.coroutines.flow.Flow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.BackEventCompat
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.setValue
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import com.amresalehin.emregallery.browser.downloader.DownloaderResultsPage
import com.amresalehin.emregallery.core.ui.EmreTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.amresalehin.emregallery.ai.indexing.service.*
import com.amresalehin.emregallery.gallery.viewer.pip.*

/**
 * Translucent share-sheet target that opens directly over the sharing app
 * (e.g. Chrome, Twitter, Instagram, YouTube) without switching applications.
 *
 * - For shared text links: opens the translucent downloader bottom sheet.
 * - For shared images or videos: imports the shared media into the gallery.
 */
class ShareReceiverActivity : ComponentActivity() {

    private val sharedUrlState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val sharedMediaUri = extractSharedMediaUri(intent)
        if (sharedMediaUri != null) {
            importSharedMedia(sharedMediaUri, intent?.type)
            return
        }

        val extracted = extractUrlFromIntent(intent)
        if (extracted == null) {
            val sharedPlainText = intent?.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!sharedPlainText.isNullOrBlank()) {
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                lifecycleScope.launch {
                    val clipFile = withContext(Dispatchers.IO) {
                        val file = com.amresalehin.emregallery.notes.KnowledgeVaultManager.clipWebContentToVault(
                            context = applicationContext,
                            url = null,
                            title = subject,
                            rawContent = sharedPlainText,
                            isHtml = false,
                            tags = listOf("quick-note")
                        )
                        runCatching {
                            com.amresalehin.emregallery.ai.rag.UnifiedKnowledgeIndexer.indexSingleFile(
                                context = applicationContext,
                                file = file,
                                isVaultRoot = true
                            )
                        }
                        file
                    }
                    Toast.makeText(applicationContext, "Saved: ${clipFile.name}", Toast.LENGTH_SHORT).show()
                    finish()
                }
                return
            }
            Toast.makeText(this, "No valid link or media found in shared content", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        sharedUrlState.value = extracted

        val preferences = PreferencesRepository.getInstance(applicationContext)
        lifecycleScope.launch {
            // Resolve the saved palette before rendering the translucent share UI;
            // otherwise "system" may briefly override the user's explicit theme.
            val safeThemeFlow = preferences.theme.catch { error ->
                Log.e(TAG, "Failed to read theme preference; falling back to system", error)
                emit("system")
            }
            val initialTheme = safeThemeFlow.first()
            setContent {
                val theme by safeThemeFlow.collectAsStateWithLifecycle(initialValue = initialTheme)
                val currentUrl by sharedUrlState

                EmreTheme(theme = theme, surfaceColor = Color.Transparent) {
                    if (currentUrl != null) {
                        ShareReceiverScreen(
                            url = currentUrl!!,
                            onDismiss = {
                                finishWithFade()
                            },
                            onDownloadComplete = {
                                Toast.makeText(
                                    applicationContext,
                                    "Download queued in background",
                                    Toast.LENGTH_SHORT
                                ).show()
                                finishWithFade()
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val sharedMediaUri = extractSharedMediaUri(intent)
        if (sharedMediaUri != null) {
            importSharedMedia(sharedMediaUri, intent.type)
            return
        }
        val extracted = extractUrlFromIntent(intent)
        if (extracted != null) {
            sharedUrlState.value = extracted
        }
    }

    private fun extractSharedMediaUri(intent: Intent?): Uri? {
        if (intent == null || intent.action != Intent.ACTION_SEND) return null
        val mime = intent.type?.lowercase() ?: return null
        if (!mime.startsWith("image/") && !mime.startsWith("video/")) return null
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        } ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri ?: return null

        if (!uri.scheme.equals("content", ignoreCase = true)) return null
        val authority = uri.authority?.lowercase()
        val pkgLower = packageName.lowercase()
        if (authority != null && (
                authority == "$pkgLower.fileprovider" ||
                authority == pkgLower ||
                authority.startsWith("$pkgLower.")
            )
        ) {
            return null
        }
        return uri
    }

    private fun importSharedMedia(sourceUri: Uri, intentMimeType: String?) {
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                var insertedUri: Uri? = null
                try {
                    val rawMime = contentResolver.getType(sourceUri)
                        ?.takeIf { it.isNotBlank() && !it.contains('*') }
                        ?: intentMimeType?.takeIf { it.isNotBlank() }
                        ?: "image/jpeg"
                    val isVideo = rawMime.startsWith("video/", ignoreCase = true)
                    val resolvedMime = if (rawMime.contains('*')) {
                        if (isVideo) "video/mp4" else "image/jpeg"
                    } else {
                        rawMime
                    }
                    val displayName = resolveDisplayName(sourceUri, isVideo)
                    val collection = if (isVideo) {
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    }
                    val targetDir = if (isVideo) {
                        "${Environment.DIRECTORY_MOVIES}/EmreGallery"
                    } else {
                        "${Environment.DIRECTORY_PICTURES}/EmreGallery"
                    }
                    val cv = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                        put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            put(MediaStore.MediaColumns.RELATIVE_PATH, targetDir)
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                    }
                    insertedUri = contentResolver.insert(collection, cv) ?: return@withContext false
                    var copied = 0L
                    contentResolver.openInputStream(sourceUri)?.use { input ->
                        contentResolver.openOutputStream(insertedUri)?.use { output ->
                            copied = input.copyTo(output, 64 * 1024)
                        }
                    }
                    if (copied <= 0L) {
                        runCatching { contentResolver.delete(insertedUri, null, null) }
                        return@withContext false
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cv.clear()
                        cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
                        contentResolver.update(insertedUri, cv, null, null)
                    }
                    true
                } catch (cancelled: CancellationException) {
                    runCatching { insertedUri?.let { contentResolver.delete(it, null, null) } }
                    throw cancelled
                } catch (e: Exception) {
                    runCatching { insertedUri?.let { contentResolver.delete(it, null, null) } }
                    Log.e(TAG, "Failed to import shared media from $sourceUri", e)
                    false
                }
            }
            Toast.makeText(
                applicationContext,
                if (saved) "Saved shared media to Emre" else "Could not save shared media",
                Toast.LENGTH_SHORT
            ).show()
            finish()
        }
    }

    private fun resolveDisplayName(uri: Uri, isVideo: Boolean): String {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        val ext = if (isVideo) "mp4" else "jpg"
        return "Shared_${System.currentTimeMillis()}.$ext"
    }

    private fun extractUrlFromIntent(intent: Intent?): String? {
        if (intent == null || intent.action != Intent.ACTION_SEND) return null

        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.dataString
            ?: intent.clipData?.let { cd ->
                if (cd.itemCount > 0) cd.getItemAt(0).text?.toString() ?: cd.getItemAt(0).uri?.toString() else null
            }

        return MediaClassifier.extractFirstUrl(text)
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
        private const val TAG = "ShareReceiverActivity"
    }
}

@Composable
private fun ShareReceiverScreen(
    url: String,
    onDismiss: () -> Unit,
    onDownloadComplete: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backProgress = remember { Animatable(0f) }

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
            .testTag("share_receiver_root"),
        contentAlignment = androidx.compose.ui.Alignment.BottomCenter
    ) {
        androidx.compose.material3.Surface(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(
                topStart = androidx.compose.ui.unit.Dp(28f),
                topEnd = androidx.compose.ui.unit.Dp(28f)
            ),
            color = androidx.compose.material3.MaterialTheme.colorScheme.background,
            tonalElevation = androidx.compose.ui.unit.Dp(6f),
            shadowElevation = androidx.compose.ui.unit.Dp(16f),
            modifier = Modifier
                .fillMaxSize()
                .padding(top = androidx.compose.ui.unit.Dp(96f))
                .graphicsLayer {
                    val p = backProgress.value.coerceIn(0f, 1f)
                    translationY = size.height * 0.25f * p
                    val s = 1f - (p * 0.06f)
                    scaleX = s
                    scaleY = s
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { /* consume clicks inside bottom sheet */ }
                )
                .testTag("share_receiver_bottom_sheet")
        ) {
            var isClipping by remember { mutableStateOf(false) }

            androidx.compose.foundation.layout.Column(modifier = Modifier.fillMaxSize()) {
                // Centered drag handle
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 10.dp),
                    contentAlignment = androidx.compose.ui.Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(38.dp)
                            .height(4.dp)
                            .background(
                                androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                                androidx.compose.foundation.shape.CircleShape
                            )
                    )
                }

                // Wide monochrome Webclip capsule matching the downloader top bar geometry
                androidx.compose.material3.Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp),
                    color = androidx.compose.material3.MaterialTheme.colorScheme.inverseSurface,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
                        .height(48.dp)
                        .testTag("share_sheet_webclip_button"),
                    onClick = {
                        if (isClipping) return@Surface
                        isClipping = true
                        scope.launch {
                            val appCtx = context.applicationContext
                            val msg = when (val res = com.amresalehin.emregallery.bookmarks.WebClipperEngine.enqueueDurableUrlClip(appCtx, url)) {
                                is com.amresalehin.emregallery.bookmarks.WebClipResult.Saved ->
                                    if (res.updatedExisting) "Refreshing bookmark in background…" else "Saved! Enriching in background…"
                                is com.amresalehin.emregallery.bookmarks.WebClipResult.DuplicateSkipped ->
                                    "Already bookmarked: ${res.existing.title}"
                                is com.amresalehin.emregallery.bookmarks.WebClipResult.Failed ->
                                    "Clip failed: ${res.message}"
                            }
                            Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                    }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.CenterHorizontally),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BookmarkAdd,
                            contentDescription = null,
                            tint = androidx.compose.material3.MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.size(19.dp)
                        )
                        androidx.compose.material3.Text(
                            text = if (isClipping) "Clipping…" else "Save Bookmark",
                            style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = androidx.compose.material3.MaterialTheme.colorScheme.inverseOnSurface
                        )
                    }
                }

                DownloaderResultsPage(
                    targetUrl = url,
                    onBack = onDismiss,
                    applyStatusBarsPadding = false,
                    onOpenBrowser = { browserUrl ->
                        runCatching {
                            context.startActivity(BrowserTabIntent.create(context, browserUrl))
                            onDismiss()
                        }.onFailure {
                            Toast.makeText(
                                context,
                                "Could not open the link in the main browser",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onDownloadComplete = { _ ->
                        onDownloadComplete()
                    },
                    onViewSavedLibrary = {
                        val mainIntent = Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        }
                        context.startActivity(mainIntent)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

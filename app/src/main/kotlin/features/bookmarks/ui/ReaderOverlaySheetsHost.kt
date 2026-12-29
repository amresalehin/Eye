package com.amresalehin.emre.bookmarks

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.amresalehin.emre.AskEmreIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Stable
internal class ReaderOverlayDialogsState {
    var showTypographySheet by mutableStateOf(false)
    var showMoreSheet by mutableStateOf(false)
    var showHighlightDialog by mutableStateOf(false)
    var highlightPrefill by mutableStateOf("")
    var showNoteDialog by mutableStateOf(false)
    var showEditTagsDialog by mutableStateOf(false)
    var showListsDialog by mutableStateOf(false)
    var waybackResult by mutableStateOf<WaybackLookupResult?>(null)
    var isRefreshing by mutableStateOf(false)
    var isCapturingScreenshot by mutableStateOf(false)
    var isEnrichingAi by mutableStateOf(false)
    var isCheckingWayback by mutableStateOf(false)
    var isEnrichingGitHub by mutableStateOf(false)
}

@Composable
internal fun rememberReaderOverlayDialogsState(key: Any): ReaderOverlayDialogsState {
    return remember(key) { ReaderOverlayDialogsState() }
}

@Composable
internal fun ReaderOverlaySheetsHost(
    context: Context,
    scope: CoroutineScope,
    clip: WebClipRecord,
    isTrashed: Boolean,
    bodyMarkdown: String,
    clipperSettings: WebClipperSettings,
    readerPrefs: ReaderTypographyPrefs,
    hasVisualMedia: Boolean,
    isGitHubRepo: Boolean,
    dialogs: ReaderOverlayDialogsState,
    onBodyMarkdownChanged: (String) -> Unit,
    onThumbnailUrlChanged: (String?) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onOpenVisualStack: (() -> Unit)?,
    onDismissReader: () -> Unit,
    onUpdated: () -> Unit,
    onMoveToTrash: (WebClipRecord) -> Unit,
    onRestoreFromTrash: (WebClipRecord) -> Unit,
    onDeleteForever: (WebClipRecord) -> Unit
) {
    if (dialogs.showMoreSheet) {
        ReaderMoreSheet(
            clip = clip,
            isTrashed = isTrashed,
            hasLists = clipperSettings.lists.isNotEmpty(),
            hasVisualMedia = hasVisualMedia,
            isGitHubRepo = isGitHubRepo,
            isEnrichingAi = dialogs.isEnrichingAi,
            isRefreshing = dialogs.isRefreshing,
            isCapturingScreenshot = dialogs.isCapturingScreenshot,
            isCheckingWayback = dialogs.isCheckingWayback,
            isEnrichingGitHub = dialogs.isEnrichingGitHub,
            onDismiss = { dialogs.showMoreSheet = false },
            onAskEmre = {
                runCatching {
                    val fileUri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        clip.file
                    )
                    context.startActivity(
                        AskEmreIntent.create(
                            context = context,
                            initialPrompt = "Summarize key takeaways from \"${clip.title}\"",
                            attachmentUris = listOf(fileUri)
                        )
                    )
                    onDismissReader()
                }.onFailure {
                    Toast.makeText(context, "Could not launch Ask Emre", Toast.LENGTH_SHORT).show()
                }
            },
            onAiEnrich = {
                if (!dialogs.isEnrichingAi) {
                    dialogs.isEnrichingAi = true
                    scope.launch {
                        val outcome = try {
                            WebClipperEngine.enrichClipWithAiDetailed(context, clip)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            WebClipperEngine.AiEnrichmentOutcome.Failure(
                                t.message?.take(120) ?: "AI enrichment failed"
                            )
                        } finally {
                            dialogs.isEnrichingAi = false
                        }
                        when (outcome) {
                            is WebClipperEngine.AiEnrichmentOutcome.Success -> {
                                Toast.makeText(context, "Enriched", Toast.LENGTH_SHORT).show()
                                onUpdated()
                            }
                            is WebClipperEngine.AiEnrichmentOutcome.Failure -> {
                                Toast.makeText(context, "AI enrichment: ${outcome.reason}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            },
            onNote = { dialogs.showNoteDialog = true },
            onEditLists = { dialogs.showListsDialog = true },
            onEditTags = { dialogs.showEditTagsDialog = true },
            onToggleArchive = {
                scope.launch(Dispatchers.IO) { WebClipperEngine.toggleArchive(context, clip.file) }
                onUpdated()
            },
            onRefresh = {
                val url = clip.url ?: return@ReaderMoreSheet
                if (!dialogs.isRefreshing) {
                    dialogs.isRefreshing = true
                    scope.launch {
                        val res = WebClipperEngine.clipUrl(
                            context = context,
                            url = url,
                            fallbackTitle = clip.title,
                            existingFileOverride = clip.file,
                            forceRefresh = true
                        )
                        dialogs.isRefreshing = false
                        when (res) {
                            is WebClipResult.Saved -> {
                                onBodyMarkdownChanged(withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) })
                                res.record.thumbnailUrl?.takeIf { it.isNotBlank() }?.let(onThumbnailUrlChanged)
                                Toast.makeText(context, "Refreshed (highlights preserved)", Toast.LENGTH_SHORT).show()
                                onUpdated()
                            }
                            is WebClipResult.DuplicateSkipped -> {
                                Toast.makeText(context, "Already up to date", Toast.LENGTH_SHORT).show()
                            }
                            is WebClipResult.Failed -> {
                                Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            },
            onScreenshot = {
                if (!dialogs.isCapturingScreenshot) {
                    dialogs.isCapturingScreenshot = true
                    scope.launch {
                        val res = WebClipperEngine.captureManualScreenshot(context, clip)
                        dialogs.isCapturingScreenshot = false
                        when (res) {
                            is WebClipResult.Saved -> {
                                onThumbnailUrlChanged(res.record.thumbnailUrl)
                                Toast.makeText(context, "Screenshot saved", Toast.LENGTH_SHORT).show()
                                onUpdated()
                            }
                            is WebClipResult.DuplicateSkipped -> {
                                Toast.makeText(context, "Screenshot unchanged", Toast.LENGTH_SHORT).show()
                            }
                            is WebClipResult.Failed -> {
                                Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            },
            onOpenVisualStack = onOpenVisualStack,
            onOpenOriginal = onOpenExternalUrl,
            onOpenOfflineArchive = { archivePath ->
                runCatching {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        File(archivePath)
                    )
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "multipart/related")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(intent)
                }.onFailure {
                    Toast.makeText(context, "Archive saved at $archivePath", Toast.LENGTH_SHORT).show()
                }
            },
            onCheckWayback = { url ->
                if (!dialogs.isCheckingWayback) {
                    dialogs.isCheckingWayback = true
                    scope.launch {
                        dialogs.waybackResult = WebClipperEngine.lookupWaybackSnapshot(url)
                        dialogs.isCheckingWayback = false
                    }
                }
            },
            onEnrichGitHub = {
                if (!dialogs.isEnrichingGitHub) {
                    dialogs.isEnrichingGitHub = true
                    scope.launch {
                        val meta = WebClipperEngine.enrichGitHubRepoClip(context, clip)
                        dialogs.isEnrichingGitHub = false
                        if (meta != null) {
                            Toast.makeText(
                                context,
                                "Updated: ★ ${meta.stars}${meta.language?.let { " • $it" }.orEmpty()}",
                                Toast.LENGTH_SHORT
                            ).show()
                            onUpdated()
                        } else {
                            Toast.makeText(context, "Could not fetch GitHub repo info", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            onRestore = { onRestoreFromTrash(clip) },
            onDeleteForever = { onDeleteForever(clip) },
            onMoveToTrash = { onMoveToTrash(clip) }
        )
    }

    if (dialogs.showTypographySheet) {
        ReaderAppearanceSheet(
            readerPrefs = readerPrefs,
            onUpdatePrefs = { update ->
                WebClipperEngine.updateReaderTypographyPrefs(context, update)
            },
            onDismiss = { dialogs.showTypographySheet = false }
        )
    }

    if (dialogs.showHighlightDialog) {
        AddHighlightDialog(
            initialText = dialogs.highlightPrefill,
            onDismiss = { dialogs.showHighlightDialog = false },
            onSave = { passage, note, tone ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        WebClipperEngine.addHighlight(context, clip.file, passage, note = note, color = tone)
                    }
                    onBodyMarkdownChanged(withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) })
                    Toast.makeText(context, "Highlight saved", Toast.LENGTH_SHORT).show()
                    onUpdated()
                }
            }
        )
    }

    if (dialogs.showNoteDialog) {
        PersonalNoteDialog(
            initialNote = BookmarkParsers.extractPersonalNoteText(bodyMarkdown),
            onDismiss = { dialogs.showNoteDialog = false },
            onSave = { savedNote ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        WebClipperEngine.updatePersonalNote(context, clip.file, savedNote)
                    }
                    onBodyMarkdownChanged(withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) })
                    Toast.makeText(context, "Note saved", Toast.LENGTH_SHORT).show()
                    onUpdated()
                }
            }
        )
    }

    if (dialogs.showListsDialog) {
        AssignBookmarkListsDialog(
            lists = clipperSettings.lists,
            initialSelectedIds = clip.listIds.toSet(),
            onDismiss = { dialogs.showListsDialog = false },
            onSave = { selected ->
                scope.launch(Dispatchers.IO) {
                    WebClipperEngine.setClipLists(context, clip.file, selected)
                }
                onUpdated()
            }
        )
    }

    if (dialogs.showEditTagsDialog) {
        EditBookmarkTagsDialog(
            initialTags = clip.tags,
            onDismiss = { dialogs.showEditTagsDialog = false },
            onSave = { updatedTags ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        WebClipperEngine.updateTags(context, clip.file, updatedTags)
                    }
                    Toast.makeText(context, "Bookmark updated", Toast.LENGTH_SHORT).show()
                    onUpdated()
                }
            }
        )
    }

    dialogs.waybackResult?.let { wbRes ->
        WaybackResultDialog(
            result = wbRes,
            onDismiss = { dialogs.waybackResult = null },
            onOpenUrl = onOpenExternalUrl
        )
    }
}

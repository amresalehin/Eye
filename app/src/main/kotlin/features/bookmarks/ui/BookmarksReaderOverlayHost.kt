package com.amresalehin.emre.bookmarks

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.amresalehin.emre.core.ui.PredictiveBackSubScreenContainer

@Composable
internal fun BookmarksReaderOverlayHost(
    clip: WebClipRecord,
    isTrashed: Boolean,
    showVisualStackOverlay: Boolean,
    onShowVisualStackChange: (Boolean) -> Unit,
    onCloseReader: () -> Unit,
    onOpenBrowser: ((String) -> Unit)?,
    onOpenMediaItem: ((String) -> Unit)?,
    onOpenMediaWithList: ((String, List<String>) -> Unit)?,
    onSelectTagFromReader: (String) -> Unit,
    onRefresh: () -> Unit,
    actions: BookmarksActionRunner
) {
    val mediaHandler: ((String, List<String>) -> Unit)? = if (onOpenMediaWithList != null || onOpenMediaItem != null) {
        { uri, allUris ->
            if (onOpenMediaWithList != null) onOpenMediaWithList(uri, allUris)
            else onOpenMediaItem?.invoke(uri)
        }
    } else null

    val handleBack = {
        if (showVisualStackOverlay) {
            onShowVisualStackChange(false)
        } else {
            onCloseReader()
        }
    }

    val handleMoveToTrash: (WebClipRecord) -> Unit = { target ->
        onShowVisualStackChange(false)
        onCloseReader()
        actions.trashWithUndo(listOf(target))
    }

    val handleRestoreFromTrash: (WebClipRecord) -> Unit = { target ->
        onShowVisualStackChange(false)
        onCloseReader()
        actions.restoreFromTrashWithSnackbar(target, message = "Bookmark restored")
    }

    val handleDeleteForever: (WebClipRecord) -> Unit = { target ->
        onShowVisualStackChange(false)
        onCloseReader()
        actions.deleteForeverWithSnackbar(target)
    }

    PredictiveBackSubScreenContainer(
        enabled = true,
        onBack = handleBack,
        modifier = Modifier.fillMaxSize()
    ) {
        if (showVisualStackOverlay) {
            BookmarkStackDetailOverlay(
                clip = clip,
                isTrashed = isTrashed,
                onDismiss = { onShowVisualStackChange(false) },
                onOpenBrowser = onOpenBrowser,
                onOpenMedia = mediaHandler,
                onTagClick = { tag ->
                    onShowVisualStackChange(false)
                    onSelectTagFromReader(tag)
                },
                onUpdated = onRefresh,
                onMoveToTrash = handleMoveToTrash,
                onRestoreFromTrash = handleRestoreFromTrash,
                onDeleteForever = handleDeleteForever
            )
        } else {
            WebClipReaderOverlay(
                clip = clip,
                isTrashed = isTrashed,
                onDismiss = onCloseReader,
                onOpenBrowser = onOpenBrowser,
                onOpenMedia = mediaHandler,
                onOpenVisualStack = { onShowVisualStackChange(true) },
                onTagClick = onSelectTagFromReader,
                onUpdated = onRefresh,
                onMoveToTrash = handleMoveToTrash,
                onRestoreFromTrash = handleRestoreFromTrash,
                onDeleteForever = handleDeleteForever
            )
        }
    }
}

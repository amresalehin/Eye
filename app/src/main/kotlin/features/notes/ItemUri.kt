package com.amresalehin.emregallery.notes

import java.io.File
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.ai.rag.*

/**
 * Canonical typed-URI layer bridging Emre's MediaStore items, local filesystem
 * documents, standalone Markdown vault notes, and clipped web pages inside one unified
 * knowledge graph and semantic index.
 *
 * Raw Android `content://` MediaStore URIs remain untouched as [KnowledgeKind.MEDIA]
 * for 100% backwards compatibility with existing databases (`MediaKnowledgeStore`,
 * `MediaNoteStore`, `OcrResultStore`, `SemanticEmbeddingStore`).
 */
enum class KnowledgeKind(val schemePrefix: String) {
    MEDIA("media://"),
    FILE("file://"),
    NOTE("note://"),
    WEB("web://")
}

object KnowledgeUri {

    fun forMedia(mediaStoreUri: String): String = mediaStoreUri.trim()

    fun forFile(absolutePath: String): String {
        val clean = normalizePath(absolutePath)
        return if (clean.startsWith(KnowledgeKind.FILE.schemePrefix)) {
            clean
        } else {
            "${KnowledgeKind.FILE.schemePrefix}$clean"
        }
    }

    fun forNote(absolutePath: String): String {
        val clean = normalizePath(absolutePath)
        return if (clean.startsWith(KnowledgeKind.NOTE.schemePrefix)) {
            clean
        } else {
            "${KnowledgeKind.NOTE.schemePrefix}$clean"
        }
    }

    fun forWeb(url: String): String {
        val clean = url.trim()
        return if (clean.startsWith(KnowledgeKind.WEB.schemePrefix)) {
            clean
        } else {
            "${KnowledgeKind.WEB.schemePrefix}$clean"
        }
    }

    fun kindOf(uri: String): KnowledgeKind {
        val trimmed = uri.trim()
        return when {
            trimmed.startsWith(KnowledgeKind.NOTE.schemePrefix, ignoreCase = true) -> KnowledgeKind.NOTE
            trimmed.startsWith(KnowledgeKind.FILE.schemePrefix, ignoreCase = true) -> KnowledgeKind.FILE
            trimmed.startsWith(KnowledgeKind.WEB.schemePrefix, ignoreCase = true) -> KnowledgeKind.WEB
            else -> KnowledgeKind.MEDIA
        }
    }

    fun extractLocalPath(uri: String): String? {
        val trimmed = uri.trim()
        return when {
            trimmed.startsWith(KnowledgeKind.NOTE.schemePrefix, ignoreCase = true) ->
                trimmed.substring(KnowledgeKind.NOTE.schemePrefix.length)
            trimmed.startsWith(KnowledgeKind.FILE.schemePrefix, ignoreCase = true) ->
                trimmed.substring(KnowledgeKind.FILE.schemePrefix.length)
            else -> null
        }?.takeIf { it.isNotBlank() }
    }

    /**
     * Returns the normalized parent folder for local note/file URIs.
     * Non-local sources and paths without a parent have no folder scope.
     */
    fun extractFolderScope(uri: String): String? {
        val path = extractLocalPath(uri) ?: return null
        return File(path).parent
            ?.replace('\\', '/')
            ?.trimEnd('/')
            ?.takeIf { it.isNotBlank() }
    }

    fun extractWebUrl(uri: String): String? {
        val trimmed = uri.trim()
        return if (trimmed.startsWith(KnowledgeKind.WEB.schemePrefix, ignoreCase = true)) {
            trimmed.substring(KnowledgeKind.WEB.schemePrefix.length).takeIf { it.isNotBlank() }
        } else {
            null
        }
    }

    fun displayLabel(uri: String): String {
        val trimmed = uri.trim()
        return when (kindOf(trimmed)) {
            KnowledgeKind.NOTE, KnowledgeKind.FILE -> {
                val path = extractLocalPath(trimmed).orEmpty()
                File(path).name.ifBlank { trimmed }
            }
            KnowledgeKind.WEB -> extractWebUrl(trimmed) ?: trimmed
            KnowledgeKind.MEDIA -> trimmed.substringAfterLast('/').ifBlank { trimmed }
        }
    }

    private fun normalizePath(path: String): String {
        return path.trim().replace('\\', '/')
    }
}

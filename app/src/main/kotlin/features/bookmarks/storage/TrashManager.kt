package com.amresalehin.emre.bookmarks

import android.content.Context
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import java.io.File
import java.util.Locale
import com.amresalehin.emre.notes.KnowledgeLinkEvents
import com.amresalehin.emre.notes.KnowledgeLinkStore
import com.amresalehin.emre.notes.KnowledgeUri
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer

internal object WebClipperTrashManager : WebClipperTrashContract {

    private const val TRASH_RETENTION_MS = 90L * 24L * 60L * 60L * 1000L

    private fun resolveTrashDir(context: Context): File =
        File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash").apply { mkdirs() }

    override fun moveToTrash(context: Context, record: WebClipRecord): File? {
        if (!record.file.exists()) return null
        return runCatching {
            val trashDir = resolveTrashDir(context)
            var dest = File(trashDir, record.file.name)
            var counter = 1
            while (dest.exists()) {
                dest = File(trashDir, "${record.file.nameWithoutExtension}_$counter.${record.file.extension}")
                counter++
            }
            val moved = record.file.renameTo(dest) || run {
                record.file.copyTo(dest, overwrite = true)
                record.file.delete()
            }
            if (!moved) return null
            dest.setLastModified(System.currentTimeMillis())
            WebClipperStorageDao.invalidateCacheFor(record.file)
            record.canonicalUrl?.lowercase(Locale.ROOT)?.let { WebClipperStorageDao.canonicalPathIndex.remove(it) }
            val noteUri = KnowledgeUri.forNote(record.file.absolutePath)
            KnowledgeLinkStore.getInstance(context).deleteSource(noteUri)
            runCatching { MediaKnowledgeStore.getInstance(context).deleteDocument(noteUri) }
            KnowledgeLinkEvents.notifyChanged()
            WebClipperStorageDao.notifyClipsChanged()
            dest
        }.getOrNull()
    }

    override fun restoreFromTrash(context: Context, trashedFile: File): WebClipRecord? {
        if (!trashedFile.exists()) return null
        return runCatching {
            val clipsDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips").apply { mkdirs() }
            var dest = File(clipsDir, trashedFile.name)
            var counter = 1
            while (dest.exists()) {
                dest = File(clipsDir, "${trashedFile.nameWithoutExtension}_restored_$counter.${trashedFile.extension}")
                counter++
            }
            val moved = trashedFile.renameTo(dest) || run {
                trashedFile.copyTo(dest, overwrite = true)
                trashedFile.delete()
            }
            if (!moved) return null
            WebClipperStorageDao.invalidateCacheFor(trashedFile)
            WebClipperStorageDao.invalidateCacheFor(dest)
            val restored = WebClipperStorageDao.parseClipFile(dest)
            restored?.canonicalUrl?.lowercase(Locale.ROOT)?.let {
                WebClipperStorageDao.canonicalPathIndex[it] = dest.absolutePath
            }
            UnifiedKnowledgeIndexer.indexSingleFileAsync(context.applicationContext, dest, isVaultRoot = true)
            WebClipperStorageDao.notifyClipsChanged()
            restored
        }.getOrNull()
    }

    override fun listTrashedClips(context: Context): List<WebClipRecord> {
        val trashDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash")
        if (!trashDir.exists() || !trashDir.isDirectory) return emptyList()
        return trashDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            ?.mapNotNull { WebClipperStorageDao.parseClipFile(it) }
            ?.sortedByDescending { it.file.lastModified() }
            .orEmpty()
    }

    override fun purgeExpiredTrash(context: Context): Int {
        val trashDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash")
        if (!trashDir.exists() || !trashDir.isDirectory) return 0
        val cutoff = System.currentTimeMillis() - TRASH_RETENTION_MS
        var purged = 0
        trashDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            ?.forEach { file ->
                if (file.lastModified() in 1L until cutoff) {
                    if (cleanupClipArtifacts(context, file, WebClipperStorageDao.parseClipFile(file))) {
                        purged++
                    }
                }
            }
        pruneOrphanedClipAssets(context)
        if (purged > 0) WebClipperStorageDao.notifyClipsChanged()
        return purged
    }

    /**
     * Reclaims orphaned asset folders (`clips/assets/<id>/`), legacy thumbnails, unreferenced
     * `.mht` archives, and stale `.tmp` files that belong to no active or trashed bookmark.
     * Skips anything modified within the last 10 minutes so in-flight clips are never touched.
     */
    internal fun pruneOrphanedClipAssets(context: Context): Int {
        return runCatching {
            val vaultRoot = KnowledgeVaultManager.resolveVaultRoot(context)
            val clipsDir = File(vaultRoot, "clips")
            if (!clipsDir.exists() || !clipsDir.isDirectory) return 0

            val activeRecords = WebClipperStorageDao.listClips(context) + listTrashedClips(context)
            val validIds = activeRecords.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }.toHashSet()
            val validArchivePaths = activeRecords.mapNotNull { it.archivePath?.let { p -> File(p).absolutePath } }.toHashSet()
            val safeAgeCutoff = System.currentTimeMillis() - 10L * 60L * 1000L
            var removed = 0

            // 1. Prune orphaned clips/assets/<id> directories & legacy thumb_<id>.jpg files
            val assetsRoot = File(clipsDir, "assets")
            if (assetsRoot.exists() && assetsRoot.isDirectory) {
                assetsRoot.listFiles()?.forEach { entry ->
                    if (entry.lastModified() >= safeAgeCutoff) return@forEach
                    if (entry.isDirectory) {
                        val newestChildMod = entry.listFiles()?.maxOfOrNull { it.lastModified() } ?: entry.lastModified()
                        if (newestChildMod < safeAgeCutoff && entry.name !in validIds) {
                            if (entry.deleteRecursively()) removed++
                        }
                    } else if (entry.isFile && entry.name.startsWith("thumb_") && entry.name.endsWith(".jpg")) {
                        val id = entry.name.removePrefix("thumb_").removeSuffix(".jpg")
                        if (id !in validIds && entry.delete()) removed++
                    }
                }
            }

            // 2. Prune orphaned .mht archives not referenced by any active or trashed clip
            val archivesDir = File(clipsDir, "archives")
            if (archivesDir.exists() && archivesDir.isDirectory) {
                archivesDir.listFiles()?.forEach { file ->
                    if (file.isFile && file.lastModified() < safeAgeCutoff && file.absolutePath !in validArchivePaths) {
                        if (file.delete()) removed++
                    }
                }
            }

            // 3. Prune stale .tmp files left behind by interrupted atomic writes
            clipsDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".tmp") && file.lastModified() < safeAgeCutoff) {
                    if (file.delete()) removed++
                }
            }
            removed
        }.getOrDefault(0)
    }

    private fun cleanupClipArtifacts(context: Context, file: File, record: WebClipRecord?): Boolean {
        runCatching {
            record?.archivePath?.let { path ->
                val f = File(path)
                if (f.exists()) f.delete()
            }
            val clipId = record?.id
            if (!clipId.isNullOrBlank()) {
                val vaultRoot = KnowledgeVaultManager.resolveVaultRoot(context)
                val assetsDir = File(vaultRoot, "clips/assets/$clipId")
                if (assetsDir.exists()) assetsDir.deleteRecursively()
                val thumbFile = File(vaultRoot, "clips/assets/thumb_$clipId.jpg")
                if (thumbFile.exists()) thumbFile.delete()
            }
            WebClipperStorageDao.invalidateCacheFor(file)
            record?.canonicalUrl?.lowercase(Locale.ROOT)?.let { WebClipperStorageDao.canonicalPathIndex.remove(it) }
            val noteUri = KnowledgeUri.forNote(file.absolutePath)
            KnowledgeLinkStore.getInstance(context).deleteSource(noteUri)
            runCatching { MediaKnowledgeStore.getInstance(context).deleteDocument(noteUri) }
            KnowledgeLinkEvents.notifyChanged()
        }
        return !file.exists() || runCatching { file.delete() }.getOrDefault(false)
    }

    override fun emptyTrash(context: Context): Int {
        val trashDir = File(KnowledgeVaultManager.resolveVaultRoot(context), "clips/.trash")
        if (!trashDir.exists() || !trashDir.isDirectory) return 0
        var removed = 0
        trashDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                if (cleanupClipArtifacts(context, file, WebClipperStorageDao.parseClipFile(file))) removed++
            }
        }
        if (removed > 0) WebClipperStorageDao.notifyClipsChanged()
        return removed
    }

    override fun deleteClip(context: Context, record: WebClipRecord) {
        runCatching {
            record.archivePath?.let { path ->
                val f = File(path)
                if (f.exists()) f.delete()
            }
            val vaultRoot = KnowledgeVaultManager.resolveVaultRoot(context)
            val assetsDir = File(vaultRoot, "clips/assets/${record.id}")
            if (assetsDir.exists()) assetsDir.deleteRecursively()
            val thumbFile = File(vaultRoot, "clips/assets/thumb_${record.id}.jpg")
            if (thumbFile.exists()) thumbFile.delete()
            if (record.file.exists()) record.file.delete()
            WebClipperStorageDao.invalidateCacheFor(record.file)
            record.canonicalUrl?.lowercase(Locale.ROOT)?.let { WebClipperStorageDao.canonicalPathIndex.remove(it) }
            val noteUri = KnowledgeUri.forNote(record.file.absolutePath)
            KnowledgeLinkStore.getInstance(context).deleteSource(noteUri)
            runCatching { MediaKnowledgeStore.getInstance(context).deleteDocument(noteUri) }
            KnowledgeLinkEvents.notifyChanged()
            WebClipperStorageDao.notifyClipsChanged()
        }
    }

}

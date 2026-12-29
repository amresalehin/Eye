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
        if (purged > 0) WebClipperStorageDao.notifyClipsChanged()
        return purged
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

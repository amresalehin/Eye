package com.amresalehin.emre.ai.documents

import android.content.Context
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import java.io.File
import com.amresalehin.emre.ai.agent.*
import com.amresalehin.emre.notes.*

/** Knowledge index clearing, stale-document pruning, and cached file counting for [UnifiedKnowledgeIndexer]. */
internal object UnifiedKnowledgeMaintenance {

    private const val COUNT_CACHE_TTL_MS = 15_000L

    private const val MAX_COUNT_DIRS = Int.MAX_VALUE

    private const val MAX_COUNT_DEPTH = Int.MAX_VALUE

    @Volatile
    private var cachedAllFilesCount: Int = -1

    @Volatile
    private var cachedAllFilesAtMs: Long = 0L

    /**
     * Clears only Knowledge (`file://` and `note://`) documents, chunks, FTS rows, failure markers,
     * and backlink sources for the active embedding model without touching photo (`content://`) embeddings.
     */
    fun clearKnowledgeIndex(
        context: Context,
        modelId: String? = null
    ): Int {
        val appCtx = context.applicationContext
        val resolvedModelId = modelId ?: SemanticIndexingSettings.getSelectedProfile(appCtx).knowledgeModelId
        val store = MediaKnowledgeStore.getInstance(appCtx)
        val knowledgeUris = LinkedHashSet<String>()
        store.getIndexedHashes(resolvedModelId).keys.forEach { uri ->
            if (uri.startsWith("file://", ignoreCase = true) || uri.startsWith("note://", ignoreCase = true)) {
                knowledgeUris.add(uri)
            }
        }
        runCatching {
            store.listIndexedDocuments(
                modelId = resolvedModelId,
                onlyFilesAndNotes = false,
                limit = Int.MAX_VALUE
            ).forEach { doc ->
                if (MediaKnowledgeBridge.isSynthesizedMediaFingerprint(doc.fileFingerprint)) {
                    knowledgeUris.add(doc.mediaUri)
                }
            }
        }
        store.getFailedHashes(resolvedModelId).keys.forEach { uri ->
            if (uri.startsWith("file://", ignoreCase = true) || uri.startsWith("note://", ignoreCase = true)) {
                knowledgeUris.add(uri)
            }
        }
        if (knowledgeUris.isNotEmpty()) {
            store.deleteBatch(knowledgeUris, modelId = resolvedModelId)
            runCatching {
                KnowledgeLinkStore.getInstance(appCtx).deleteSources(knowledgeUris)
            }
        }
        runCatching { store.clearSkippedForModel(resolvedModelId) }
        UnifiedKnowledgePolicy.fastFingerprintCache.clear()
        invalidateCountCache()
        com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.clearIdleTaskSnapshot(
            appCtx,
            com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.TASK_KNOWLEDGE
        )
        KnowledgeLinkEvents.notifyChanged()
        return knowledgeUris.size
    }

    /**
     * Removes indexed `file://` and `note://` documents whose backing files were deleted
     * or moved from disk, keeping the SQLite vector + FTS4 index clean (AnythingLLM style).
     */
    fun pruneStaleDocuments(
        context: Context,
        modelId: String? = null
    ): Int {
        val appCtx = context.applicationContext
        val resolvedModelId = modelId ?: SemanticIndexingSettings.getSelectedProfile(appCtx).knowledgeModelId
        val store = MediaKnowledgeStore.getInstance(appCtx)
        val indexedDocs = store.listIndexedDocuments(
            modelId = resolvedModelId,
            onlyFilesAndNotes = true,
            limit = Int.MAX_VALUE
        )
        if (indexedDocs.isEmpty()) return 0
        val staleUris = ArrayList<String>()
        for (doc in indexedDocs) {
            val localPath = KnowledgeUri.extractLocalPath(doc.mediaUri) ?: continue
            val f = File(localPath)
            if (!f.exists() || !f.isFile) {
                staleUris.add(doc.mediaUri)
            }
        }
        if (staleUris.isNotEmpty()) {
            store.deleteBatch(staleUris, modelId = null)
            runCatching {
                KnowledgeLinkStore.getInstance(appCtx).deleteSources(staleUris)
            }
            UnifiedKnowledgePolicy.fastFingerprintCache.clear()
        }
        return staleUris.size
    }

    fun countVaultNotes(context: Context): Int {
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val root = KnowledgeVaultManager.resolveVaultRoot(appCtx)
        return countIndexableFilesInDir(
            root = root,
            ignoredDirectories = tuning.effectiveIgnoredDirectories,
            allowedExtensions = tuning.effectiveExtensions,
            maxFileSizeBytes = tuning.maxFileSizeBytes
        )
    }

    fun invalidateCountCache() {
        cachedAllFilesAtMs = 0L
        if (UnifiedKnowledgePolicy.fastFingerprintCache.size > 50_000) {
            UnifiedKnowledgePolicy.fastFingerprintCache.clear()
        }
    }

    fun countAllKnowledgeFiles(context: Context, forceRefresh: Boolean = false): Int {
        val now = System.currentTimeMillis()
        val cached = cachedAllFilesCount
        if (!forceRefresh && cached >= 0 && (now - cachedAllFilesAtMs) < COUNT_CACHE_TTL_MS) {
            return cached
        }
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val effectiveIgnored = tuning.effectiveIgnoredDirectories
        val effectiveExtensions = tuning.effectiveExtensions
        val maxFileSizeBytes = tuning.maxFileSizeBytes
        val seenPaths = HashSet<String>()
        val visitedDirs = HashSet<String>()
        var scannedDirs = 0
        var count = 0
        for ((root, _) in KnowledgeVaultManager.getAllKnowledgeRoots(appCtx)) {
            if (!root.exists() || !root.isDirectory) continue
            val stack = ArrayDeque<Pair<File, Int>>()
            stack.add(root to 0)
            while (stack.isNotEmpty() && scannedDirs < MAX_COUNT_DIRS) {
                val (dir, depth) = stack.removeFirst()
                val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
                if (!visitedDirs.add(canonical)) continue
                scannedDirs++
                val children = dir.listFiles() ?: continue
                for (child in children) {
                    if (child.isDirectory) {
                        if (depth < MAX_COUNT_DEPTH && !UnifiedKnowledgePolicy.isIgnoredDirectoryName(child.name, effectiveIgnored)) {
                            stack.add(child to (depth + 1))
                        }
                    } else {
                        val ext = SidecarTagCodec.extractFileExtension(child.name)
                        if (ext in effectiveExtensions &&
                            child.length() in 1L..maxFileSizeBytes &&
                            seenPaths.add(child.absolutePath)
                        ) {
                            count++
                        }
                    }
                }
            }
        }
        count += MediaKnowledgeBridge.countEligibleMediaForKnowledge(appCtx, tuning)
        cachedAllFilesCount = count
        cachedAllFilesAtMs = System.currentTimeMillis()
        return count
    }

    private fun countIndexableFilesInDir(
        root: File,
        ignoredDirectories: Set<String> = UnifiedKnowledgePolicy.DEFAULT_IGNORED_DIRECTORIES,
        allowedExtensions: Set<String> = UnifiedKnowledgePolicy.INDEXABLE_EXTENSIONS,
        maxFileSizeBytes: Long = UnifiedKnowledgePolicy.MAX_FILE_SIZE_BYTES
    ): Int {
        if (!root.exists() || !root.isDirectory) return 0
        var count = 0
        var scannedDirs = 0
        val visitedDirs = HashSet<String>()
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.add(root to 0)
        while (stack.isNotEmpty() && scannedDirs < MAX_COUNT_DIRS) {
            val (dir, depth) = stack.removeFirst()
            val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (!visitedDirs.add(canonical)) continue
            scannedDirs++
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    if (depth < MAX_COUNT_DEPTH && !UnifiedKnowledgePolicy.isIgnoredDirectoryName(child.name, ignoredDirectories)) {
                        stack.add(child to (depth + 1))
                    }
                } else {
                    val ext = SidecarTagCodec.extractFileExtension(child.name)
                    if (ext in allowedExtensions && child.length() in 1L..maxFileSizeBytes) count++
                }
            }
        }
        return count
    }
}

package com.amresalehin.emre.ai.documents

import android.content.Context
import android.os.Build
import android.os.FileObserver
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emre.ai.agent.*
import com.amresalehin.emre.notes.*

/**
 * Lightweight foreground filesystem watcher for the Vault and user-indexed local folders.
 *
 * Debounces file-write/create/move events per path and triggers single-file incremental
 * re-indexing via [UnifiedKnowledgeIndexer.indexSingleFile] without running a persistent
 * background daemon when the app is stopped.
 */
object KnowledgeFileWatcher {

    private const val WATCH_MASK =
        FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.CREATE or
            FileObserver.DELETE or FileObserver.MOVED_FROM or FileObserver.DELETE_SELF
    private const val DEBOUNCE_MS = 2500L

    private val lock = Any()
    private val activeObservers = ArrayList<FileObserver>()
    private val pendingJobs = ConcurrentHashMap<String, Job>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var isStarted: Boolean = false

    private var rebuildJob: Job? = null
    private var rebuildGeneration = 0L

    fun start(context: Context) {
        val ctx = context.applicationContext
        if (!KnowledgeIndexingSettings.load(ctx).autoIndexEnabled) {
            stop()
            return
        }
        synchronized(lock) {
            appContext = ctx
            if (isStarted) return
            isStarted = true
            scheduleRebuildLocked(ctx)
        }
    }

    fun refreshRoots(context: Context) {
        val ctx = context.applicationContext
        if (!KnowledgeIndexingSettings.load(ctx).autoIndexEnabled) {
            stop()
            return
        }
        synchronized(lock) {
            if (!isStarted) return
            appContext = ctx
            scheduleRebuildLocked(ctx)
        }
    }

    fun stop() {
        synchronized(lock) {
            isStarted = false
            rebuildGeneration++
            rebuildJob?.cancel()
            rebuildJob = null
            stopObserversLocked()
            pendingJobs.values.forEach { it.cancel() }
            pendingJobs.clear()
        }
    }

    private fun stopObserversLocked() {
        for (observer in activeObservers) {
            runCatching { observer.stopWatching() }
        }
        activeObservers.clear()
    }

    private const val MAX_WATCHED_DIRS = 4_096

    /**
     * Schedule all filesystem enumeration and FileObserver registration on the watcher's
     * IO scope. Never hold [lock] while traversing storage: lifecycle callbacks run on
     * the main thread and must remain constant-time.
     */
    private fun scheduleRebuildLocked(ctx: Context) {
        rebuildGeneration += 1L
        val generation = rebuildGeneration
        rebuildJob?.cancel()
        rebuildJob = scope.launch {
            rebuildObservers(ctx, generation)
        }
    }

    private suspend fun rebuildObservers(ctx: Context, generation: Long) {
        val coroutineContext = currentCoroutineContext()
        val dirsToWatch = LinkedHashMap<String, Boolean>()
        val ignoredDirs = KnowledgeIndexingSettings.load(ctx).effectiveIgnoredDirectories

        fun collectDirs(dir: File, isVault: Boolean, depth: Int) {
            coroutineContext.ensureActive()
            if (dirsToWatch.size >= MAX_WATCHED_DIRS || depth > 8) return
            if (!dir.exists() || !dir.isDirectory || !dir.canRead()) return
            val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (canonical in dirsToWatch) return
            dirsToWatch[canonical] = isVault
            val children = dir.listFiles() ?: return
            for (child in children) {
                coroutineContext.ensureActive()
                if (dirsToWatch.size >= MAX_WATCHED_DIRS) break
                if (!child.isDirectory) continue
                val name = child.name
                if (name.startsWith(".") || name.lowercase() in ignoredDirs ||
                    UnifiedKnowledgeIndexer.isIgnoredDirectoryName(name)
                ) continue
                collectDirs(child, isVault, depth + 1)
            }
        }

        val nextObservers = ArrayList<FileObserver>()
        var installed = false
        try {
            for ((rootDir, isVault) in KnowledgeVaultManager.getAllKnowledgeRoots(ctx)) {
                coroutineContext.ensureActive()
                if (dirsToWatch.size >= MAX_WATCHED_DIRS) break
                collectDirs(rootDir, isVault, 0)
            }

            for ((dirPath, isVault) in dirsToWatch) {
                coroutineContext.ensureActive()
                val observer = createObserver(File(dirPath), isVault)
                runCatching { observer.startWatching() }
                    .onSuccess { nextObservers.add(observer) }
            }

            coroutineContext.ensureActive()
            val previousObservers = synchronized(lock) {
                if (!isStarted || rebuildGeneration != generation) {
                    null
                } else {
                    installed = true
                    activeObservers.toList().also {
                        activeObservers.clear()
                        activeObservers.addAll(nextObservers)
                    }
                }
            }
            previousObservers?.forEach { runCatching { it.stopWatching() } }
        } finally {
            if (!installed) {
                nextObservers.forEach { runCatching { it.stopWatching() } }
            }
        }
    }

    private fun createObserver(dir: File, isVault: Boolean): FileObserver {
        val onEventHandler: (Int, String?) -> Unit = { event, relativePath ->
            if (!relativePath.isNullOrBlank() &&
                !relativePath.startsWith(".") &&
                !relativePath.endsWith(".tmp")
            ) {
                val target = File(dir, relativePath)
                val cleanEvent = event and FileObserver.ALL_EVENTS
                val isDeletion = (cleanEvent and (FileObserver.DELETE or FileObserver.MOVED_FROM or FileObserver.DELETE_SELF)) != 0
                if (isDeletion || !target.exists()) {
                    scheduleEviction(target)
                } else if (target.isDirectory && (cleanEvent and (FileObserver.CREATE or FileObserver.MOVED_TO)) != 0) {
                    val ctx = appContext
                    if (ctx != null && !UnifiedKnowledgeIndexer.isIgnoredDirectoryName(target.name)) {
                        synchronized(lock) {
                            if (isStarted && activeObservers.size < MAX_WATCHED_DIRS) {
                                val vaultPath = KnowledgeVaultManager.resolveVaultRoot(ctx).absolutePath
                                val subIsVault = UnifiedKnowledgeIndexer.isPathInsideRoot(target.absolutePath, vaultPath)
                                val subObserver = createObserver(target, subIsVault)
                                runCatching {
                                    subObserver.startWatching()
                                    activeObservers.add(subObserver)
                                }
                            }
                        }
                    }
                } else if (target.isFile) {
                    val ext = SidecarTagCodec.extractFileExtension(target.name)
                    if (ext in UnifiedKnowledgeIndexer.INDEXABLE_EXTENSIONS) {
                        scheduleReindex(target, isVault)
                    }
                }
            }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(dir, WATCH_MASK) {
                override fun onEvent(event: Int, path: String?) = onEventHandler(event, path)
            }
        } else {
            @Suppress("DEPRECATION")
            object : FileObserver(dir.absolutePath, WATCH_MASK) {
                override fun onEvent(event: Int, path: String?) = onEventHandler(event, path)
            }
        }
    }


    private fun scheduleEviction(file: File) {
        val ctx = appContext ?: return
        val key = file.absolutePath
        pendingJobs[key]?.cancel()
        val job = scope.launch {
            delay(DEBOUNCE_MS)
            try {
                if (file.exists()) return@launch
                runCatching {
                    val profile = SemanticIndexingSettings.getSelectedProfile(ctx)
                    val store = MediaKnowledgeStore.getInstance(ctx)
                    store.deleteBatch(
                        listOf(KnowledgeUri.forFile(key), KnowledgeUri.forNote(key)),
                        profile.knowledgeModelId
                    )
                    UnifiedKnowledgeIndexer.invalidateCountCache()
                    KnowledgeLinkEvents.notifyChanged()
                }
            } finally {
                pendingJobs.remove(key)
            }
        }
        pendingJobs[key] = job
    }

    private fun scheduleReindex(file: File, isVault: Boolean) {
        val ctx = appContext ?: return
        val key = file.absolutePath
        pendingJobs[key]?.cancel()
        val job = scope.launch {
            delay(DEBOUNCE_MS)
            try {
                if (!file.exists() || !file.isFile) return@launch
                runCatching {
                    UnifiedKnowledgeIndexer.indexSingleFile(
                        context = ctx,
                        file = file,
                        isVaultRoot = isVault
                    )
                    UnifiedKnowledgeIndexer.invalidateCountCache()
                    KnowledgeLinkEvents.notifyChanged()
                }
            } finally {
                pendingJobs.remove(key)
            }
        }
        pendingJobs[key] = job
    }
}

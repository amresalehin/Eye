package com.amresalehin.emregallery.pkm

import android.content.Context
import android.os.Build
import android.os.FileObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight foreground filesystem watcher for the Vault and user-indexed local folders.
 *
 * Debounces file-write/create/move events per path and triggers single-file incremental
 * re-indexing via [UnifiedKnowledgeIndexer.indexSingleFile] without running a persistent
 * background daemon when the app is stopped.
 */
object KnowledgeFileWatcher {

    private const val WATCH_MASK =
        FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.CREATE
    private const val DEBOUNCE_MS = 2500L

    private val lock = Any()
    private val activeObservers = ArrayList<FileObserver>()
    private val pendingJobs = ConcurrentHashMap<String, Job>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var isStarted: Boolean = false

    fun start(context: Context) {
        val ctx = context.applicationContext
        synchronized(lock) {
            appContext = ctx
            isStarted = true
            rebuildObserversLocked(ctx)
        }
    }

    fun refreshRoots(context: Context) {
        val ctx = context.applicationContext
        synchronized(lock) {
            if (!isStarted) return
            appContext = ctx
            rebuildObserversLocked(ctx)
        }
    }

    fun stop() {
        synchronized(lock) {
            isStarted = false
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

    private fun rebuildObserversLocked(ctx: Context) {
        stopObserversLocked()
        val roots = KnowledgeVaultManager.getAllKnowledgeRoots(ctx)
        val dirsToWatch = LinkedHashMap<String, Boolean>()

        for ((rootDir, isVault) in roots) {
            if (!rootDir.exists() || !rootDir.isDirectory) continue
            dirsToWatch[rootDir.absolutePath] = isVault
            if (isVault) {
                listOf("notes", "daily", "clips").forEach { sub ->
                    val subDir = File(rootDir, sub)
                    if (subDir.exists() && subDir.isDirectory) {
                        dirsToWatch[subDir.absolutePath] = true
                    }
                }
            } else {
                listOf("Documents", "Download").forEach { sub ->
                    val subDir = File(rootDir, sub)
                    if (subDir.exists() && subDir.isDirectory) {
                        dirsToWatch[subDir.absolutePath] = false
                    }
                }
            }
        }

        for ((dirPath, isVault) in dirsToWatch) {
            val dir = File(dirPath)
            val observer = createObserver(dir, isVault)
            runCatching {
                observer.startWatching()
                activeObservers.add(observer)
            }
        }
    }

    private fun createObserver(dir: File, isVault: Boolean): FileObserver {
        val onEventHandler: (Int, String?) -> Unit = { _, relativePath ->
            if (!relativePath.isNullOrBlank() &&
                !relativePath.startsWith(".") &&
                !relativePath.endsWith(".tmp")
            ) {
                val target = File(dir, relativePath)
                if (target.isFile) {
                    scheduleReindex(target, isVault)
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

    private fun scheduleReindex(file: File, isVault: Boolean) {
        val ctx = appContext ?: return
        val key = file.absolutePath
        pendingJobs[key]?.cancel()
        val job = scope.launch {
            delay(DEBOUNCE_MS)
            try {
                if (!file.exists() || !file.isFile) return@launch
                UnifiedKnowledgeIndexer.indexSingleFile(
                    context = ctx,
                    file = file,
                    isVaultRoot = isVault
                )
            } finally {
                pendingJobs.remove(key)
            }
        }
        pendingJobs[key] = job
    }
}

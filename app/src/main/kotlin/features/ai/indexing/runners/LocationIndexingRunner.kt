package com.amresalehin.emre.ai.indexing.runners

import android.os.Process
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_LOCATION
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Extracts and caches GPS coordinates for photos into [PhotoMapLocationCache].
 */
internal class LocationIndexingRunner(
    private val runnerContext: IndexingRunnerContext
) {
    suspend fun run(rescanAll: Boolean) {
        val appCtx = runnerContext.appContext
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }

        val photos = runnerContext.loadAllVisibleMedia()
        val cache = PhotoMapLocationCache.getInstance(appCtx)
        if (rescanAll) {
            withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) { cache.clearAll() }
        }
        val cached = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) { cache.loadAll() }
        val pending = if (rescanAll) photos else photos.filterNot { cached.containsKey(it.uri) }
        var locatedCount = cached.values.count { it.point != null }
        val doneCount = photos.size - pending.size

        runnerContext.updateState(
            task = TASK_LOCATION,
            running = true,
            paused = runnerContext.isPaused(TASK_LOCATION),
            processed = doneCount,
            total = photos.size,
            located = locatedCount,
            error = null
        )
        runnerContext.postProgress(TASK_LOCATION, "Map", "$doneCount / ${photos.size}", doneCount, photos.size, force = true)

        var completed = doneCount
        for (item in pending) {
            runnerContext.awaitResume(TASK_LOCATION)
            currentCoroutineContext().ensureActive()
            val point = try {
                withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                    UiResponsivenessCoordinator.withBackgroundPriority {
                        PhotoMapLocationCache.extractLocation(appCtx, item.uri, isVideo = item.isVideo)
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            runCatching {
                withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                    cache.save(item.uri, point)
                }
            }
            if (point != null) locatedCount++
            completed++
            runnerContext.updateState(
                task = TASK_LOCATION,
                processed = completed,
                total = photos.size,
                located = locatedCount
            )
            if (completed % 8 == 0 || completed == photos.size) {
                val locPart = if (locatedCount > 0) " · $locatedCount pinned" else ""
                runnerContext.postProgress(TASK_LOCATION, "Map", "$completed / ${photos.size}$locPart", completed, photos.size)
            }
            yield()
        }
    }
}

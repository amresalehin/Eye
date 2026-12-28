package com.amresalehin.emregallery.studio.batchorganizer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/**
 * Bounded lock-free work-stealing parallel coroutine executor for batch file operations.
 */
internal object BatchParallelExecutor {

    internal val workerConcurrency: Int = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val parallelIoDispatcher = Dispatchers.IO.limitedParallelism(workerConcurrency)

    /**
     * Lock-free work-stealing parallel executor with fixed worker coroutines (zero coroutine-per-file allocation).
     */
    internal suspend fun <T> parallelForEachIndexed(
        items: List<T>,
        concurrency: Int = workerConcurrency,
        block: suspend (index: Int, item: T) -> Unit
    ) {
        if (items.isEmpty()) return
        val workers = concurrency.coerceIn(1, items.size)
        if (workers == 1) {
            for (i in items.indices) {
                coroutineContext.ensureActive()
                block(i, items[i])
            }
            return
        }
        val cursor = AtomicInteger(0)
        coroutineScope {
            repeat(workers) {
                launch(parallelIoDispatcher) {
                    while (true) {
                        coroutineContext.ensureActive()
                        val idx = cursor.getAndIncrement()
                        if (idx >= items.size) break
                        block(idx, items[idx])
                    }
                }
            }
        }
    }
}

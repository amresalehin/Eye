package com.amresalehin.emregallery.pkm

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Durable background WorkManager worker for scraping, Jsoup Readability / site-specific parsing,
 * offline image caching, rule evaluation, AI summary/tag enrichment, and Knowledge Vault
 * indexing. Survives dismissing the share sheet, Doze mode, and process death.
 */
class WebClipWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val singleUrl = inputData.getString(KEY_URL)?.trim()
        val batchUrls = inputData.getStringArray(KEY_BATCH_URLS)

        if (!singleUrl.isNullOrEmpty()) {
            val fallbackTitle = inputData.getString(KEY_TITLE)
            val tags = inputData.getStringArray(KEY_TAGS)?.toList().orEmpty().ifEmpty { listOf("web-clip") }
            val createdIso = inputData.getString(KEY_CREATED_ISO)
            val existingPath = inputData.getString(KEY_EXISTING_PATH)
            val existingFile = existingPath?.let { File(it) }?.takeIf { it.exists() }

            val res = WebClipperEngine.clipUrl(
                context = applicationContext,
                url = singleUrl,
                fallbackTitle = fallbackTitle,
                baseTags = tags,
                createdIsoOverride = createdIso,
                existingFileOverride = existingFile,
                forceRefresh = existingFile != null,
            )
            return when (res) {
                is WebClipResult.Saved -> {
                    if (res.record.clipStatus.equals("partial", ignoreCase = true) &&
                        runAttemptCount < MAX_RETRY_ATTEMPTS
                    ) {
                        Result.retry()
                    } else {
                        Result.success()
                    }
                }
                is WebClipResult.DuplicateSkipped -> Result.success()
                is WebClipResult.Failed -> {
                    if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                        Result.retry()
                    } else {
                        if (existingFile != null) {
                            WebClipperEngine.markClipFailed(applicationContext, existingFile, res.message)
                        }
                        Result.failure()
                    }
                }
            }
        }

        if (!batchUrls.isNullOrEmpty()) {
            for (index in batchUrls.indices) {
                if (isStopped) {
                    val remaining = batchUrls.drop(index).map { it.trim() }.filter { it.isNotEmpty() }
                    if (remaining.isNotEmpty()) {
                        enqueueBatchEnrichment(applicationContext, remaining)
                    }
                    return Result.success()
                }
                val clean = batchUrls[index].trim()
                if (clean.isEmpty()) continue
                var failureReason: String? = null
                val res = try {
                    WebClipperEngine.clipUrl(
                        context = applicationContext,
                        url = clean,
                        forceRefresh = true
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    val remaining = batchUrls.drop(index).map { it.trim() }.filter { it.isNotEmpty() }
                    if (remaining.isNotEmpty()) {
                        enqueueBatchEnrichment(applicationContext, remaining)
                    }
                    throw e
                } catch (t: Throwable) {
                    failureReason = t.message?.take(120) ?: "Unexpected error"
                    null
                }
                val finalError = (res as? WebClipResult.Failed)?.message ?: failureReason
                if (finalError != null) {
                    val canonical = WebClipperEngine.canonicalizeUrl(clean)
                    val file = canonical?.let { WebClipperEngine.findClipByCanonicalUrlCached(applicationContext, it) }
                    if (file != null) {
                        WebClipperEngine.markClipFailed(applicationContext, file, finalError)
                    }
                }
            }
            return Result.success()
        }

        return Result.success()
    }

    companion object {
        private const val KEY_URL = "clip_url"
        private const val KEY_TITLE = "clip_title"
        private const val KEY_TAGS = "clip_tags"
        private const val KEY_CREATED_ISO = "clip_created_iso"
        private const val KEY_EXISTING_PATH = "clip_existing_path"
        private const val KEY_BATCH_URLS = "clip_batch_urls"
        private const val WORK_TAG = "emre_web_clip_worker"
        private const val MAX_RETRY_ATTEMPTS = 4

        // WorkManager Data.MAX_DATA_BYTES is 10,240 bytes; reserve generous headroom for
        // ObjectOutputStream/Data framing and key overhead.
        internal const val MAX_BATCH_DATA_BYTES = 7_500
        internal const val MAX_BATCH_URL_COUNT = 8
        private const val PER_URL_OVERHEAD_BYTES = 24

        /**
         * Splits [urls] into chunks guaranteed to fit safely below WorkManager's 10,240-byte
         * [Data] serialization limit even when URLs are very long (e.g. Google/Amazon links).
         */
        internal fun chunkUrlsForWorkData(
            urls: List<String>,
            maxBytes: Int = MAX_BATCH_DATA_BYTES,
            maxCount: Int = MAX_BATCH_URL_COUNT
        ): List<List<String>> {
            val distinct = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (distinct.isEmpty()) return emptyList()

            val chunks = ArrayList<List<String>>()
            var current = ArrayList<String>()
            var currentBytes = 0

            for (url in distinct) {
                val urlBytes = url.toByteArray(Charsets.UTF_8).size + PER_URL_OVERHEAD_BYTES
                if (urlBytes > maxBytes) {
                    // Single URL exceeds safe WorkManager Data budget; flush current chunk and skip
                    // oversized entry so enqueueBatchEnrichment never throws IllegalStateException.
                    if (current.isNotEmpty()) {
                        chunks.add(current)
                        current = ArrayList()
                        currentBytes = 0
                    }
                    continue
                }
                if (current.isNotEmpty() && (current.size >= maxCount || currentBytes + urlBytes > maxBytes)) {
                    chunks.add(current)
                    current = ArrayList()
                    currentBytes = 0
                }
                current.add(url)
                currentBytes += urlBytes
            }
            if (current.isNotEmpty()) {
                chunks.add(current)
            }
            return chunks
        }

        fun enqueueUrlClip(
            context: Context,
            url: String,
            fallbackTitle: String? = null,
            tags: List<String> = listOf("web-clip"),
            createdIsoOverride: String? = null,
            existingFile: File? = null
        ) {
            val data = Data.Builder()
                .putString(KEY_URL, url)
                .apply {
                    if (!fallbackTitle.isNullOrBlank()) putString(KEY_TITLE, fallbackTitle)
                    if (tags.isNotEmpty()) putStringArray(KEY_TAGS, tags.toTypedArray())
                    
                    if (!createdIsoOverride.isNullOrBlank()) putString(KEY_CREATED_ISO, createdIsoOverride)
                    if (existingFile != null) putString(KEY_EXISTING_PATH, existingFile.absolutePath)
                }
                .build()

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<WebClipWorker>()
                .setInputData(data)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(WORK_TAG)
                .build()

            val uniqueName = "webclip_${(WebClipperEngine.canonicalizeUrl(url) ?: url).hashCode()}"
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, request)
        }

        fun enqueueBatchEnrichment(context: Context, urls: List<String>) {
            val chunks = chunkUrlsForWorkData(urls)
            if (chunks.isEmpty()) return
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val wm = WorkManager.getInstance(context.applicationContext)
            val stamp = System.currentTimeMillis()
            chunks.forEachIndexed { idx, chunk ->
                val data = runCatching {
                    Data.Builder()
                        .putStringArray(KEY_BATCH_URLS, chunk.toTypedArray())
                        .build()
                }.getOrNull() ?: return@forEachIndexed
                val req = OneTimeWorkRequestBuilder<WebClipWorker>()
                    .setInputData(data)
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .addTag(WORK_TAG)
                    .build()
                wm.enqueueUniqueWork("webclip_import_batch_${stamp}_$idx", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
            }
        }
    }
}

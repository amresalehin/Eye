package com.amresalehin.emregallery.pkm

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File

/**
 * Durable background WorkManager worker for scraping, Readability-to-Markdown conversion,
 * rule evaluation, AI summary/tag/category enrichment, and Knowledge Vault indexing.
 * Survives dismissing the share sheet, Doze mode, and process death.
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
                forceRefresh = existingFile != null
            )
            return when (res) {
                is WebClipResult.Saved,
                is WebClipResult.DuplicateSkipped -> Result.success()
                is WebClipResult.Failed -> if (runAttemptCount < 2) Result.retry() else Result.failure()
            }
        }

        if (!batchUrls.isNullOrEmpty()) {
            for (url in batchUrls) {
                if (isStopped) break
                val clean = url.trim()
                if (clean.isEmpty()) continue
                runCatching {
                    WebClipperEngine.clipUrl(
                        context = applicationContext,
                        url = clean,
                        forceRefresh = true
                    )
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
                .addTag(WORK_TAG)
                .build()

            val uniqueName = "webclip_${(WebClipperEngine.canonicalizeUrl(url) ?: url).hashCode()}"
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, request)
        }

        fun enqueueBatchEnrichment(context: Context, urls: List<String>) {
            val distinct = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (distinct.isEmpty()) return
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val wm = WorkManager.getInstance(context.applicationContext)
            distinct.chunked(25).forEachIndexed { idx, chunk ->
                val data = Data.Builder()
                    .putStringArray(KEY_BATCH_URLS, chunk.toTypedArray())
                    .build()
                val req = OneTimeWorkRequestBuilder<WebClipWorker>()
                    .setInputData(data)
                    .setConstraints(constraints)
                    .addTag(WORK_TAG)
                    .build()
                wm.enqueueUniqueWork("webclip_import_batch_${System.currentTimeMillis()}_$idx", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
            }
        }
    }
}

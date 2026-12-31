package com.amresalehin.emre.ai.ocr

import android.content.Context
import android.net.Uri
import com.amresalehin.emre.core.catalog.MediaItem
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Manages OCR result caching (SQLite store + legacy file migration), selection checks,
 * full-text search index synchronization, and cache clearing.
 */
internal object TesseractOcrCacheManager {

    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val sha256Local = ThreadLocal.withInitial { java.security.MessageDigest.getInstance("SHA-256") }

    private fun cacheKey(uri: Uri): String {
        val md = sha256Local.get() ?: java.security.MessageDigest.getInstance("SHA-256")
        md.reset()
        val bytes = md.digest(uri.toString().toByteArray(Charsets.UTF_8))
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xff
            chars[i * 2] = HEX_CHARS[v ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[v and 0x0f]
        }
        return String(chars)
    }

    private fun cacheDirectory(context: Context): File =
        File(context.filesDir, "ocr-results").also {
            if (!it.exists() && !it.mkdirs()) error("Could not create OCR result cache.")
        }

    private fun cacheFile(context: Context, uri: Uri): File =
        File(cacheDirectory(context), "${cacheKey(uri)}.txt")

    private fun cacheResultsFile(context: Context, uri: Uri): File =
        File(cacheDirectory(context), "${cacheKey(uri)}.json")

    private fun importLegacyCacheFiles(context: Context, uri: Uri) {
        val legacyDir = File(context.filesDir, "ocr-results")
        if (!legacyDir.isDirectory) return
        val entries = legacyDir.list()
        if (entries == null || entries.isEmpty()) return
        val store = OcrResultStore.get(context)
        val structuredFile = runCatching { cacheResultsFile(context, uri) }.getOrNull()
        if (structuredFile?.isFile == true) {
            val imported = runCatching {
                val root = JSONObject(structuredFile.readText(Charsets.UTF_8))
                val array = root.optJSONArray("results") ?: JSONArray()
                buildList {
                    for (index in 0 until array.length()) {
                        val value = array.optJSONObject(index) ?: continue
                        val status = runCatching {
                            OcrResultStatus.valueOf(value.optString("status", "FAILED"))
                        }.getOrDefault(OcrResultStatus.FAILED)
                        add(OcrLanguageResult(
                            languageCode = value.optString("languageCode", "unknown"),
                            languageName = value.optString("languageName", "Unknown language"),
                            engine = value.optString("engine", "unknown"),
                            status = status,
                            text = value.optString("text", ""),
                            errorMessage = if (value.isNull("errorMessage")) null else value.optString("errorMessage"),
                            modelId = value.optString("modelId", "")
                        ))
                    }
                }
            }.getOrNull()
            if (imported != null) {
                store.importIfAbsent(uri.toString(), imported)
                structuredFile.delete()
            }
        }

        val legacyFile = runCatching { cacheFile(context, uri) }.getOrNull()
        if (legacyFile?.isFile == true) {
            val text = runCatching { legacyFile.readText(Charsets.UTF_8) }.getOrDefault("")
            store.importIfAbsent(uri.toString(), listOf(OcrLanguageResult(
                languageCode = "legacy",
                languageName = "Previous OCR result",
                engine = "legacy",
                status = if (text.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
                text = text,
                modelId = "legacy"
            )))
            legacyFile.delete()
        }
    }

    fun hasCachedResult(context: Context, uri: Uri): Boolean =
        readCachedResults(context, uri).isNotEmpty()

    /** Reads all independent engine/model/language records, migrating old cache files once. */
    fun readCachedResults(context: Context, uri: Uri): List<OcrLanguageResult> {
        importLegacyCacheFiles(context, uri)
        return OcrResultStore.get(context).readForMedia(uri.toString())
    }

    /** Compatibility accessor used by document search and older call sites. */
    fun readCachedResult(context: Context, uri: Uri): String? =
        readCachedResults(context, uri)
            .filter { it.status == OcrResultStatus.SUCCESS && it.text.isNotBlank() }
            .joinToString("\n\n") { it.text }
            .takeIf { it.isNotBlank() }

    /**
     * One-query set of media already processed for this exact engine/model/languages.
     * Returns null when legacy per-file caches still exist (callers then use the per-item path).
     */
    fun cachedUriSetForSelection(
        context: Context,
        engine: String,
        languageCodes: Collection<String>,
        modelId: String = ""
    ): Set<String>? {
        val legacyDir = File(context.filesDir, "ocr-results")
        val hasLegacyFiles = legacyDir.isDirectory && legacyDir.listFiles()
            ?.any { it.isFile && (it.extension == "txt" || it.extension == "json") } == true
        if (hasLegacyFiles) return null
        return runCatching {
            OcrResultStore.get(context).mediaUrisForSelection(engine, modelId, languageCodes)
        }.getOrNull()
    }

    fun hasCachedResultsForSelection(
        context: Context,
        uri: Uri,
        engine: String,
        languageCodes: Collection<String>,
        modelId: String = ""
    ): Boolean {
        if (languageCodes.isEmpty()) return false
        val results = readCachedResults(context, uri)
        return languageCodes.distinct().all { code ->
            results.any { result ->
                result.engine.equals(engine, true) &&
                    result.languageCode.equals(code, true) &&
                    result.modelId.equals(modelId, true) &&
                    (result.status == OcrResultStatus.SUCCESS || result.status == OcrResultStatus.EMPTY)
            }
        }
    }

    /** Upserts only matching engine/model/language keys; all other OCR results are retained. */
    fun saveCachedResults(context: Context, uri: Uri, results: List<OcrLanguageResult>) {
        if (results.isEmpty()) return
        importLegacyCacheFiles(context, uri)
        OcrResultStore.get(context).upsert(uri.toString(), results)
        if (results.any { it.status == OcrResultStatus.SUCCESS && it.text.isNotBlank() }) {
            refreshSearchIndex(context, listOf(uri.toString()))
        }
    }

    /**
     * Batched persistence for background/foreground OCR indexing:
     * checks legacy dir existence once per batch, commits all OCR rows in a single SQLite
     * transaction, and updates FTS5 in a single transaction.
     */
    fun saveCachedResultsBatch(context: Context, batch: List<Pair<Uri, List<OcrLanguageResult>>>) {
        if (batch.isEmpty()) return
        val nonEmpty = batch.filter { it.second.isNotEmpty() }
        if (nonEmpty.isEmpty()) return
        val legacyDir = File(context.filesDir, "ocr-results")
        val hasLegacyFiles = legacyDir.isDirectory && legacyDir.list()?.isNotEmpty() == true
        if (hasLegacyFiles) {
            for ((uri, _) in nonEmpty) {
                importLegacyCacheFiles(context, uri)
            }
        }
        val storeEntries = nonEmpty.map { (uri, results) -> uri.toString() to results }
        OcrResultStore.get(context).upsertBatch(storeEntries)
        val urisWithText = nonEmpty
            .filter { (_, results) -> results.any { it.status == OcrResultStatus.SUCCESS && it.text.isNotBlank() } }
            .map { (uri, _) -> uri.toString() }
        if (urisWithText.isNotEmpty()) {
            refreshSearchIndex(context, urisWithText)
        }
    }

    /**
     * Clears only the selected OCR engine, model, and languages across the supplied media set.
     * Legacy per-image files are migrated first so their unrelated OCR records are preserved.
     */
    fun clearCachedResultsForSelection(
        context: Context,
        mediaUris: Collection<String>,
        engine: String,
        modelId: String,
        languageCodes: Collection<String>
    ): Int {
        if (mediaUris.isEmpty() || languageCodes.isEmpty()) return 0
        mediaUris.distinct().forEach { mediaUri ->
            runCatching { importLegacyCacheFiles(context, Uri.parse(mediaUri)) }
        }
        val (deleted, affectedUris) = OcrResultStore.get(context).deleteSelection(
            engine,
            modelId,
            languageCodes,
            mediaUris
        )
        refreshSearchIndex(context, affectedUris)
        return deleted
    }

    private fun refreshSearchIndex(context: Context, mediaUris: Collection<String>) {
        if (mediaUris.isEmpty()) return
        runCatching {
            val store = OcrResultStore.get(context)
            val index = OcrSearchIndex.get(context)
            val distinctUris = mediaUris.distinct()
            if (distinctUris.size == 1) {
                val mediaUri = distinctUris[0]
                val searchableText = store.readForMedia(mediaUri)
                    .filter { it.status == OcrResultStatus.SUCCESS && it.text.isNotBlank() }
                    .joinToString("\n\n") { it.text }
                index.save(mediaUri, searchableText)
            } else {
                val entries = distinctUris.map { mediaUri ->
                    val searchableText = store.readForMedia(mediaUri)
                        .filter { it.status == OcrResultStatus.SUCCESS && it.text.isNotBlank() }
                        .joinToString("\n\n") { it.text }
                    mediaUri to searchableText
                }
                index.saveBatch(entries)
            }
        }
    }

    /** Legacy wrapper for older callers. New OCR code should save language result records. */
    fun saveCachedResult(context: Context, uri: Uri, text: String) {
        saveCachedResults(context, uri, listOf(OcrLanguageResult(
            languageCode = "legacy",
            languageName = "Previous OCR result",
            engine = "legacy",
            status = if (text.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
            text = text,
            modelId = "legacy"
        )))
    }

        /** Returns media URIs whose already-recognized OCR text matches the query. */
    fun searchCachedResults(
        context: Context,
        query: String,
        limit: Int? = null,
        allowFuzzy: Boolean = true
    ): Set<String> =
        runCatching {
            OcrSearchIndex.get(context).searchUris(query, limit, allowFuzzy)
        }.getOrDefault(emptySet())

    /**
     * Imports legacy OCR cache files into the searchable SQLite index.
     * Runs on a background dispatcher when called by the search screen.
     */
    fun indexExistingCachedResults(context: Context, media: List<MediaItem>): Int {
        if (media.isEmpty()) return 0
        val index = OcrSearchIndex.get(context)
        val alreadyIndexed = index.indexedUris()
        val pending = media.filterNot { it.uri in alreadyIndexed }
        if (pending.isEmpty()) return 0

        var imported = 0
        pending.chunked(200).forEach { batch ->
            val documents = batch.map { item ->
                val text = runCatching {
                    readCachedResult(context, Uri.parse(item.uri)).orEmpty()
                }.getOrDefault("")
                item.uri to text
            }
            imported += index.importLegacyCache(documents)
        }
        return imported
    }

    fun countOcrEnrichmentProgress(context: Context): Pair<Int, Int> {
        val (storeTotal, storeDone) = runCatching {
            OcrResultStore.get(context).countEnrichmentProgress()
        }.getOrDefault(0 to 0)
        if (storeTotal > 0) return storeTotal to storeDone
        // Fallback: if ocr_results has no raw rows yet but OcrSearchIndex holds indexed OCR text
        // (e.g. restored or legacy index), report those URIs so Fix OCR can still process them.
        val searchUris = runCatching { OcrSearchIndex.get(context).readNonEmptyUris() }.getOrDefault(emptyList())
        if (searchUris.isEmpty()) return 0 to 0
        val enriched = enrichedMediaUris(context)
        return searchUris.size to searchUris.count { it in enriched }
    }

    fun readRawOcrMediaUrisForEnrichment(context: Context): List<String> {
        val storeUris = runCatching {
            OcrResultStore.get(context).readRawOcrMediaUrisForEnrichment()
        }.getOrDefault(emptyList())
        if (storeUris.isNotEmpty()) return storeUris
        return runCatching { OcrSearchIndex.get(context).readNonEmptyUris() }.getOrDefault(emptyList())
    }

    fun readRawOcrTextForMedia(context: Context, mediaUri: String): String {
        val fromStore = runCatching {
            OcrResultStore.get(context).readRawOcrTextForMedia(mediaUri)
        }.getOrDefault("")
        if (fromStore.isNotBlank()) return fromStore
        return runCatching { OcrSearchIndex.get(context).readTextForUri(mediaUri) }.getOrDefault("")
    }

    fun readRawOcrTextMapForEnrichment(context: Context): Map<String, String> {
        val fromStore = runCatching { OcrResultStore.get(context).readRawOcrTextMapForEnrichment() }.getOrDefault(emptyMap())
        if (fromStore.isNotEmpty()) return fromStore
        val uris = runCatching { OcrSearchIndex.get(context).readNonEmptyUris() }.getOrDefault(emptyList())
        if (uris.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>(uris.size)
        for (uri in uris) {
            val txt = runCatching { OcrSearchIndex.get(context).readTextForUri(uri) }.getOrDefault("")
            if (txt.isNotBlank()) out[uri] = txt
        }
        return out
    }

    fun enrichedMediaUris(context: Context): Set<String> =
        runCatching { OcrResultStore.get(context).enrichedMediaUris() }.getOrDefault(emptySet())

    fun clearEnrichmentResults(context: Context): Int {
        val (deleted, affectedUris) = runCatching {
            OcrResultStore.get(context).clearEnrichmentResults()
        }.getOrDefault(0 to emptySet())
        if (affectedUris.isNotEmpty()) {
            refreshSearchIndex(context, affectedUris)
        }
        return deleted
    }

    fun cachedResultCount(context: Context): Int {
        val databaseCount = runCatching { OcrResultStore.get(context).cachedMediaCount() }.getOrDefault(0)
        val legacyFileCount = File(context.filesDir, "ocr-results").listFiles()
            ?.count { it.isFile && (it.extension == "txt" || it.extension == "json") } ?: 0
        return databaseCount + legacyFileCount
    }

    /**
     * Counts how many of [mediaUris] have a cached OCR result using a single bulk DB query
     * instead of per-photo SQLite/filesystem checks.
     */
    fun countCachedResults(context: Context, mediaUris: Collection<String>): Int {
        if (mediaUris.isEmpty()) return 0
        val dbUris = runCatching { OcrResultStore.get(context).cachedMediaUris() }.getOrDefault(emptySet())
        val legacyDir = File(context.filesDir, "ocr-results")
        val hasLegacyFiles = legacyDir.isDirectory && legacyDir.listFiles()
            ?.any { it.isFile && (it.extension == "txt" || it.extension == "json") } == true
        if (!hasLegacyFiles) {
            return mediaUris.count { it in dbUris }
        }
        return mediaUris.count { uri ->
            uri in dbUris || hasCachedResult(context, Uri.parse(uri))
        }
    }

    fun clearCachedResults(context: Context): Int {
        val legacyDirectory = File(context.filesDir, "ocr-results")
        val legacyFileCount = legacyDirectory.listFiles()
            ?.count { it.isFile && (it.extension == "txt" || it.extension == "json") } ?: 0
        val deletedMediaCount = runCatching { OcrResultStore.get(context).clearAll() }.getOrDefault(0)
        val directory = File(context.filesDir, "ocr-results")
        if (directory.isDirectory) {
            directory.listFiles()?.filter {
                it.isFile && (it.extension == "txt" || it.extension == "json")
            }?.forEach { it.delete() }
            if (directory.list()?.isEmpty() == true) {
                directory.delete()
            }
        }
        runCatching {
            OcrSearchIndex.get(context).clear()
        }
        runCatching {
            com.amresalehin.emre.ai.indexing.IndexingStatusCountsCache.clear(context)
            com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.clearIdleTaskSnapshot(
                context,
                com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.TASK_OCR
            )
        }
        OcrSyncEvents.notifyBulkDataChanged()
        return deletedMediaCount + legacyFileCount
    }
}

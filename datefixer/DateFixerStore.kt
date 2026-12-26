package com.amresalehin.emregallery.studio.datefixer

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Atomic JSON + `.bak` persistent store for Emre Date Fixer:
 * - Undo history batches (restore previous timestamps & EXIF dates anytime)
 * - Saved custom filename pattern rules
 * - Default filter & engine preferences
 */
object DateFixerStore {

    private const val STORE_FILE = "emre_date_fixer_store.json"
    private const val BACKUP_FILE = "emre_date_fixer_store.json.bak"
    private const val MAX_UNDO_BATCHES = Int.MAX_VALUE

    private val lock = Any()

    @Volatile
    private var loaded = false

    private val _undoBatches = MutableStateFlow<List<DateFixerUndoBatch>>(emptyList())
    val undoBatches: StateFlow<List<DateFixerUndoBatch>> = _undoBatches.asStateFlow()

    private val _customPatterns = MutableStateFlow<List<FilenamePatternRule>>(emptyList())
    val customPatterns: StateFlow<List<FilenamePatternRule>> = _customPatterns.asStateFlow()

    private val _filterConfig = MutableStateFlow(DateFixerFilterConfig())
    val filterConfig: StateFlow<DateFixerFilterConfig> = _filterConfig.asStateFlow()

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            loadFromDiskLocked(context.applicationContext)
            loaded = true
        }
    }

    fun reloadFromDisk(context: Context) {
        synchronized(lock) {
            loadFromDiskLocked(context.applicationContext)
            loaded = true
        }
    }

    fun pushUndoBatch(context: Context, batch: DateFixerUndoBatch) {
        ensureLoaded(context)
        synchronized(lock) {
            val next = (listOf(batch) + _undoBatches.value).take(MAX_UNDO_BATCHES)
            _undoBatches.value = next
            persistLocked(context.applicationContext)
        }
    }

    fun removeUndoBatch(context: Context, batchId: String) {
        ensureLoaded(context)
        synchronized(lock) {
            _undoBatches.value = _undoBatches.value.filterNot { it.id == batchId }
            persistLocked(context.applicationContext)
        }
    }

    fun clearUndoHistory(context: Context) {
        ensureLoaded(context)
        synchronized(lock) {
            _undoBatches.value = emptyList()
            persistLocked(context.applicationContext)
        }
    }

    fun saveCustomPattern(context: Context, rule: FilenamePatternRule) {
        ensureLoaded(context)
        synchronized(lock) {
            val existing = _customPatterns.value.toMutableList()
            val idx = existing.indexOfFirst { it.id == rule.id }
            if (idx >= 0) existing[idx] = rule else existing.add(0, rule)
            _customPatterns.value = existing
            persistLocked(context.applicationContext)
        }
    }

    fun deleteCustomPattern(context: Context, ruleId: String) {
        ensureLoaded(context)
        synchronized(lock) {
            _customPatterns.value = _customPatterns.value.filterNot { it.id == ruleId }
            persistLocked(context.applicationContext)
        }
    }

    fun updateFilterConfig(context: Context, config: DateFixerFilterConfig) {
        ensureLoaded(context)
        synchronized(lock) {
            _filterConfig.value = config
            persistLocked(context.applicationContext)
        }
    }

    internal fun resetForTests() {
        synchronized(lock) {
            loaded = false
            _undoBatches.value = emptyList()
            _customPatterns.value = emptyList()
            _filterConfig.value = DateFixerFilterConfig()
        }
    }

    private fun loadFromDiskLocked(context: Context) {
        val primary = File(context.filesDir, STORE_FILE)
        val backup = File(context.filesDir, BACKUP_FILE)
        val parsed = readJsonFile(primary) ?: readJsonFile(backup) ?: return

        val batches = mutableListOf<DateFixerUndoBatch>()
        val batchArr = parsed.optJSONArray("undoBatches")
        if (batchArr != null) {
            for (i in 0 until batchArr.length()) {
                val b = batchArr.optJSONObject(i) ?: continue
                val entriesArr = b.optJSONArray("entries")
                val entries = mutableListOf<DateFixerUndoEntry>()
                if (entriesArr != null) {
                    for (j in 0 until entriesArr.length()) {
                        val e = entriesArr.optJSONObject(j) ?: continue
                        val path = e.optString("filePath")
                        if (path.isBlank()) continue
                        entries += DateFixerUndoEntry(
                            filePath = path,
                            previousLastModifiedMillis = e.optLong("previousLastModifiedMillis", 0L),
                            newLastModifiedMillis = e.optLong("newLastModifiedMillis", 0L),
                            previousExifDateTimeOriginal = e.optString("previousExifDateTimeOriginal").takeIf { it.isNotEmpty() },
                            metadataWasModified = e.optBoolean("metadataWasModified", false)
                        )
                    }
                }
                val mode = runCatching { DateFixerMode.valueOf(b.optString("mode")) }
                    .getOrDefault(DateFixerMode.METADATA)
                batches += DateFixerUndoBatch(
                    id = b.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    createdAtMillis = b.optLong("createdAtMillis", System.currentTimeMillis()),
                    mode = mode,
                    label = b.optString("label", mode.label),
                    entries = entries
                )
            }
        }
        _undoBatches.value = batches

        val patterns = mutableListOf<FilenamePatternRule>()
        val patArr = parsed.optJSONArray("customPatterns")
        if (patArr != null) {
            for (i in 0 until patArr.length()) {
                val p = patArr.optJSONObject(i) ?: continue
                patterns += FilenamePatternRule(
                    id = p.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    name = p.optString("name"),
                    regex = p.optString("regex"),
                    dateFormat = p.optString("dateFormat"),
                    enabled = p.optBoolean("enabled", true),
                    isBuiltIn = false
                )
            }
        }
        _customPatterns.value = patterns

        parsed.optJSONObject("filterConfig")?.let { f ->
            val excludeFolders = mutableListOf<String>()
            val exArr = f.optJSONArray("excludeFolderNames")
            if (exArr != null) {
                for (i in 0 until exArr.length()) {
                    val s = exArr.optString(i)
                    if (s.isNotBlank()) excludeFolders += s
                }
            }
            _filterConfig.value = DateFixerFilterConfig(
                includeImages = f.optBoolean("includeImages", true),
                includeVideos = f.optBoolean("includeVideos", true),
                includePdfs = f.optBoolean("includePdfs", false),
                includeOtherFiles = f.optBoolean("includeOtherFiles", false),
                recursive = f.optBoolean("recursive", true),
                includePattern = f.optString("includePattern", ""),
                excludePattern = f.optString("excludePattern", ""),
                excludeFolderNames = excludeFolders.ifEmpty { listOf(".thumbnails", "Thumbnails", ".Trash") },
                minDeltaSeconds = f.optLong("minDeltaSeconds", 2L),
                onlyMissingExif = f.optBoolean("onlyMissingExif", false),
                useExifTool = f.optBoolean("useExifTool", true),
                writeMetadataTags = f.optBoolean("writeMetadataTags", true),
                writeExifOffsetAndGpsTime = f.optBoolean("writeExifOffsetAndGpsTime", true)
            )
        }
    }

    private fun readJsonFile(file: File): JSONObject? {
        if (!file.isFile) return null
        return runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun persistLocked(context: Context) {
        val root = JSONObject()

        val batchArr = JSONArray()
        for (batch in _undoBatches.value) {
            val bObj = JSONObject().apply {
                put("id", batch.id)
                put("createdAtMillis", batch.createdAtMillis)
                put("mode", batch.mode.name)
                put("label", batch.label)
            }
            val entriesArr = JSONArray()
            for (e in batch.entries) {
                entriesArr.put(JSONObject().apply {
                    put("filePath", e.filePath)
                    put("previousLastModifiedMillis", e.previousLastModifiedMillis)
                    put("newLastModifiedMillis", e.newLastModifiedMillis)
                    if (e.previousExifDateTimeOriginal != null) {
                        put("previousExifDateTimeOriginal", e.previousExifDateTimeOriginal)
                    }
                    put("metadataWasModified", e.metadataWasModified)
                })
            }
            bObj.put("entries", entriesArr)
            batchArr.put(bObj)
        }
        root.put("undoBatches", batchArr)

        val patArr = JSONArray()
        for (p in _customPatterns.value) {
            patArr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("regex", p.regex)
                put("dateFormat", p.dateFormat)
                put("enabled", p.enabled)
            })
        }
        root.put("customPatterns", patArr)

        val f = _filterConfig.value
        root.put("filterConfig", JSONObject().apply {
            put("includeImages", f.includeImages)
            put("includeVideos", f.includeVideos)
            put("includePdfs", f.includePdfs)
            put("includeOtherFiles", f.includeOtherFiles)
            put("recursive", f.recursive)
            put("includePattern", f.includePattern)
            put("excludePattern", f.excludePattern)
            put("excludeFolderNames", JSONArray(f.excludeFolderNames))
            put("minDeltaSeconds", f.minDeltaSeconds)
            put("onlyMissingExif", f.onlyMissingExif)
            put("useExifTool", f.useExifTool)
            put("writeMetadataTags", f.writeMetadataTags)
            put("writeExifOffsetAndGpsTime", f.writeExifOffsetAndGpsTime)
        })

        val primary = File(context.filesDir, STORE_FILE)
        val backup = File(context.filesDir, BACKUP_FILE)
        val tmp = File(context.filesDir, "$STORE_FILE.tmp")
        runCatching {
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (primary.isFile) {
                primary.copyTo(backup, overwrite = true)
            }
            if (!tmp.renameTo(primary)) {
                tmp.copyTo(primary, overwrite = true)
                tmp.delete()
            }
        }
    }
}

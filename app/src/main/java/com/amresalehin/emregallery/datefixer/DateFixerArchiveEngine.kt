package com.amresalehin.emregallery.datefixer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipFile

/**
 * Restores original capture dates (and optional GPS coordinates) from exported archives or
 * extracted folders of:
 * - Google Takeout (`.json`, `.supplemental-metadata.json`, `.suppl.json`, truncated 46-char names, `-edited`, `(N)`)
 * - Meta (Facebook & Instagram JSON exports: `your_photos.json`, `posts_*.json`, `media.json`, `stories.json`, `album/*.json`, `message_*.json`)
 * - Snapchat (`memories_history.json`, per-file JSON sidecars, plus filename date fallback per v3.10.0)
 *
 * Supports keeping original filenames (`keepOriginalFilename = true`, v3.11.0) or prefixing
 * with chronological `yyyyMMdd_HHmmss_` on extraction.
 */
object DateFixerArchiveEngine {

    private const val MIN_VALID_EPOCH_MS = 631_152_000_000L
    private const val MAX_VALID_EPOCH_MS = 4_102_444_800_000L

    private val MEDIA_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "dng", "tif", "tiff",
        "mp4", "mov", "m4v", "3gp", "mkv", "avi", "webm"
    )

    data class ArchiveMediaMetadata(
        val epochMillis: Long,
        val sourceKind: DateSourceKind,
        val detail: String,
        val gpsLat: Double? = null,
        val gpsLon: Double? = null
    )

    fun previewArchive(config: ArchiveRestoreConfig): List<DateFixerPreviewItem> {
        val source = File(config.archiveOrFolderPath)
        if (!source.exists()) return emptyList()
        return if (source.isFile && source.extension.equals("zip", ignoreCase = true)) {
            previewZipArchive(source, config)
        } else if (source.isDirectory) {
            previewExtractedFolder(source, config)
        } else {
            emptyList()
        }
    }

    suspend fun applyArchiveRestore(
        context: Context,
        config: ArchiveRestoreConfig,
        selectedItems: List<DateFixerPreviewItem>,
        onProgress: ((Int, Int) -> Unit)? = null
    ): DateFixerRunResult {
        val source = File(config.archiveOrFolderPath)
        val targets = selectedItems.filter { it.selected && it.canApply }
        if (targets.isEmpty()) {
            return DateFixerRunResult(
                mode = DateFixerMode.ARCHIVE,
                totalScanned = selectedItems.size,
                fixedCount = 0,
                metadataWrittenCount = 0,
                skippedCount = selectedItems.size,
                failedCount = 0
            )
        }

        val isZip = source.isFile && source.extension.equals("zip", ignoreCase = true)
        val outputDir = if (isZip) {
            val out = File(config.outputFolderPath.ifBlank {
                File(source.parentFile ?: context.cacheDir, "${source.nameWithoutExtension}_restored").absolutePath
            })
            out.mkdirs()
            out
        } else null

        var fixed = 0
        var metaWritten = 0
        var failed = 0
        val errors = mutableListOf<String>()
        val undoEntries = mutableListOf<DateFixerUndoEntry>()
        val mediaSyncItems = mutableListOf<DateFixerMetadataEngine.MediaStoreSyncItem>()

        if (isZip && outputDir != null) {
            ZipFile(source).use { zip ->
                targets.forEachIndexed { idx, item ->
                    onProgress?.invoke(idx, targets.size)
                    val entryName = item.archiveEntryName
                    val entry = entryName?.let { zip.getEntry(it) }
                    val targetMs = item.afterEpochMillis
                    if (entry == null || targetMs == null) {
                        failed++
                        errors += "${item.displayName}: missing zip entry"
                        return@forEachIndexed
                    }
                    val desiredName = item.targetOutputName ?: computeOutputFileName(
                        originalName = item.displayName,
                        epochMillis = targetMs,
                        keepOriginalFilename = config.keepOriginalFilename
                    )
                    val outFile = uniqueFileInDir(outputDir, desiredName)
                    val ok = runCatching {
                        zip.getInputStream(entry).use { inp ->
                            FileOutputStream(outFile).use { fos -> inp.copyTo(fos, 131_072) }
                        }
                        val wroteMeta = DateFixerMetadataEngine.writeMetadataAndTimestamp(
                            context = context,
                            file = outFile,
                            epochMillis = targetMs,
                            writeMetadata = config.writeMetadata,
                            useExifTool = config.useExifTool,
                            writeExifOffsetAndGpsTime = config.writeExifOffsetAndGpsTime,
                            gpsLat = if (config.writeGpsIfPresent) item.gpsLat else null,
                            gpsLon = if (config.writeGpsIfPresent) item.gpsLon else null,
                            deferMediaStoreSync = true
                        )
                        if (wroteMeta) metaWritten++
                        mediaSyncItems += DateFixerMetadataEngine.MediaStoreSyncItem(outFile.absolutePath, targetMs)
                        true
                    }.getOrElse {
                        errors += "${item.displayName}: ${it.message}"
                        false
                    }
                    if (ok) fixed++ else failed++
                }
            }
        } else {
            // In-place restoration on extracted folder (supports Undo!)
            targets.forEachIndexed { idx, item ->
                onProgress?.invoke(idx, targets.size)
                val file = File(item.filePath)
                val targetMs = item.afterEpochMillis ?: return@forEachIndexed
                if (!file.isFile) {
                    failed++
                    errors += "${item.displayName}: file not found"
                    return@forEachIndexed
                }
                val prevMtime = file.lastModified()
                val prevExif = DateFixerMetadataEngine.readRawExifDateTimeOriginal(file)
                val ok = runCatching {
                    val wroteMeta = DateFixerMetadataEngine.writeMetadataAndTimestamp(
                        context = context,
                        file = file,
                        epochMillis = targetMs,
                        writeMetadata = config.writeMetadata,
                        useExifTool = config.useExifTool,
                        writeExifOffsetAndGpsTime = config.writeExifOffsetAndGpsTime,
                        gpsLat = if (config.writeGpsIfPresent) item.gpsLat else null,
                        gpsLon = if (config.writeGpsIfPresent) item.gpsLon else null,
                        deferMediaStoreSync = true
                    )
                    if (wroteMeta) metaWritten++
                    mediaSyncItems += DateFixerMetadataEngine.MediaStoreSyncItem(file.absolutePath, targetMs)
                    undoEntries += DateFixerUndoEntry(
                        filePath = file.absolutePath,
                        previousLastModifiedMillis = prevMtime,
                        newLastModifiedMillis = targetMs,
                        previousExifDateTimeOriginal = prevExif,
                        metadataWasModified = wroteMeta
                    )
                    true
                }.getOrElse {
                    errors += "${item.displayName}: ${it.message}"
                    false
                }
                if (ok) fixed++ else failed++
            }
        }

        DateFixerMetadataEngine.syncMediaStoreBatch(context, mediaSyncItems)
        onProgress?.invoke(targets.size, targets.size)
        val batchId = if (undoEntries.isNotEmpty()) {
            val batch = DateFixerUndoBatch(
                mode = DateFixerMode.ARCHIVE,
                label = "${config.sourceType.label} (${undoEntries.size} files)",
                entries = undoEntries
            )
            DateFixerStore.pushUndoBatch(context, batch)
            batch.id
        } else null

        return DateFixerRunResult(
            mode = DateFixerMode.ARCHIVE,
            totalScanned = selectedItems.size,
            fixedCount = fixed,
            metadataWrittenCount = metaWritten,
            skippedCount = selectedItems.size - targets.size,
            failedCount = failed,
            undoBatchId = batchId,
            errors = errors
        )
    }

    private fun previewZipArchive(zipFile: File, config: ArchiveRestoreConfig): List<DateFixerPreviewItem> {
        val jsonContents = LinkedHashMap<String, String>()
        val mediaEntries = mutableListOf<Pair<String, Long>>()

        ZipFile(zipFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val name = entry.name
                val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                when {
                    ext == "json" && entry.size in 1L..32_000_000L -> {
                        val text = runCatching {
                            zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
                        }.getOrNull()
                        if (text != null) jsonContents[name] = text
                    }
                    ext in MEDIA_EXTENSIONS -> {
                        mediaEntries += name to entry.time
                    }
                }
            }
        }

        val index = buildMetadataIndex(config.sourceType, jsonContents)
        return mediaEntries.map { (entryName, entryTime) ->
            val baseName = entryName.substringAfterLast('/')
            val meta = resolveMediaMetadata(entryName, baseName, config, index)
            val outName = meta?.let {
                computeOutputFileName(baseName, it.epochMillis, config.keepOriginalFilename)
            }
            DateFixerPreviewItem(
                filePath = "${zipFile.absolutePath}::$entryName",
                displayName = baseName,
                beforeEpochMillis = entryTime.takeIf { it > 0L } ?: zipFile.lastModified(),
                afterEpochMillis = meta?.epochMillis,
                sourceKind = meta?.sourceKind ?: DateSourceKind.NONE,
                matchedDetail = meta?.detail ?: "No metadata match",
                selected = meta != null,
                willWriteMetadata = config.writeMetadata && meta != null,
                archiveEntryName = entryName,
                targetOutputName = outName,
                gpsLat = meta?.gpsLat,
                gpsLon = meta?.gpsLon
            )
        }
    }

    private fun previewExtractedFolder(folder: File, config: ArchiveRestoreConfig): List<DateFixerPreviewItem> {
        val jsonContents = LinkedHashMap<String, String>()
        val mediaFiles = mutableListOf<File>()
        val rootPath = folder.absolutePath.trimEnd(File.separatorChar) + File.separator

        folder.walkTopDown().forEach { f ->
            if (!f.isFile) return@forEach
            val rel = f.absolutePath.removePrefix(rootPath).replace('\\', '/')
            val ext = f.extension.lowercase(Locale.ROOT)
            when {
                ext == "json" && f.length() in 1L..32_000_000L -> {
                    runCatching { f.readText(Charsets.UTF_8) }.getOrNull()?.let { jsonContents[rel] = it }
                }
                ext in MEDIA_EXTENSIONS -> mediaFiles += f
            }
        }

        val index = buildMetadataIndex(config.sourceType, jsonContents)
        return mediaFiles.map { file ->
            val rel = file.absolutePath.removePrefix(rootPath).replace('\\', '/')
            val meta = resolveMediaMetadata(rel, file.name, config, index)
            DateFixerPreviewItem(
                filePath = file.absolutePath,
                displayName = file.name,
                beforeEpochMillis = file.lastModified(),
                afterEpochMillis = meta?.epochMillis,
                sourceKind = meta?.sourceKind ?: DateSourceKind.NONE,
                matchedDetail = meta?.detail ?: "No metadata match",
                selected = meta != null,
                willWriteMetadata = config.writeMetadata && meta != null,
                gpsLat = meta?.gpsLat,
                gpsLon = meta?.gpsLon
            )
        }
    }

    private data class ArchiveMetadataIndex(
        val byRelativePath: Map<String, ArchiveMediaMetadata>,
        val byFileName: Map<String, ArchiveMediaMetadata>,
        val byNormalizedStem: Map<String, ArchiveMediaMetadata>
    )

    private fun buildMetadataIndex(
        sourceType: ArchiveSourceType,
        jsonContents: Map<String, String>
    ): ArchiveMetadataIndex {
        val byRel = LinkedHashMap<String, ArchiveMediaMetadata>()
        val byName = LinkedHashMap<String, ArchiveMediaMetadata>()
        val byStem = LinkedHashMap<String, ArchiveMediaMetadata>()

        fun register(relKey: String?, fileName: String?, meta: ArchiveMediaMetadata) {
            if (!relKey.isNullOrBlank()) {
                byRel.putIfAbsent(relKey.lowercase(Locale.ROOT), meta)
            }
            if (!fileName.isNullOrBlank()) {
                val lower = fileName.lowercase(Locale.ROOT)
                byName.putIfAbsent(lower, meta)
                val stem = normalizeStemForLookup(lower)
                if (stem.isNotEmpty()) byStem.putIfAbsent(stem, meta)
            }
        }

        when (sourceType) {
            ArchiveSourceType.GOOGLE_TAKEOUT -> {
                for ((jsonPath, text) in jsonContents) {
                    val parsed = parseGoogleTakeoutJson(text) ?: continue
                    val dir = jsonPath.substringBeforeLast('/', "")
                    val title = parsed.first
                    val meta = parsed.second
                    if (!title.isNullOrBlank()) {
                        val rel = if (dir.isNotEmpty()) "$dir/$title" else title
                        register(rel, title, meta)
                    }
                    // Also derive media filename from the sidecar JSON filename itself
                    val jsonName = jsonPath.substringAfterLast('/')
                    val stripped = stripTakeoutJsonSuffix(jsonName)
                    if (stripped.isNotBlank()) {
                        val rel = if (dir.isNotEmpty()) "$dir/$stripped" else stripped
                        register(rel, stripped, meta)
                    }
                }
            }
            ArchiveSourceType.META -> {
                for ((_, text) in jsonContents) {
                    parseMetaJsonEntries(text).forEach { (uri, meta) ->
                        val cleanUri = uri.trimStart('/')
                        val base = cleanUri.substringAfterLast('/')
                        register(cleanUri, base, meta)
                    }
                }
            }
            ArchiveSourceType.SNAPCHAT -> {
                for ((jsonPath, text) in jsonContents) {
                    parseSnapchatJsonEntries(jsonPath, text).forEach { (key, meta) ->
                        val base = key.substringAfterLast('/')
                        register(key, base, meta)
                    }
                }
            }
        }

        return ArchiveMetadataIndex(byRel, byName, byStem)
    }

    private fun resolveMediaMetadata(
        relativePath: String,
        fileName: String,
        config: ArchiveRestoreConfig,
        index: ArchiveMetadataIndex
    ): ArchiveMediaMetadata? {
        val relLower = relativePath.lowercase(Locale.ROOT)
        val nameLower = fileName.lowercase(Locale.ROOT)
        val stem = normalizeStemForLookup(nameLower)

        index.byRelativePath[relLower]?.let { return it }
        index.byFileName[nameLower]?.let { return it }
        // Handle Google Takeout `-edited` suffix
        val withoutEdited = nameLower.replace("-edited.", ".")
        if (withoutEdited != nameLower) {
            index.byFileName[withoutEdited]?.let { return it }
        }
        if (stem.isNotEmpty()) {
            index.byNormalizedStem[stem]?.let { return it }
            // Handle Google Takeout 46-char truncation
            if (stem.length > 40) {
                index.byNormalizedStem.entries.firstOrNull { (k, _) ->
                    k.length >= 36 && (stem.startsWith(k) || k.startsWith(stem))
                }?.value?.let { return it }
            }
        }

        // Snapchat v3.10.0 fallback: parse date from filename when JSON is missing/unmatched
        if (config.sourceType == ArchiveSourceType.SNAPCHAT && config.snapchatFilenameFallback) {
            val parsed = DateFixerFilenameParser.parse(fileName)
            if (parsed != null) {
                return ArchiveMediaMetadata(
                    epochMillis = parsed.epochMillis,
                    sourceKind = DateSourceKind.ARCHIVE_SNAPCHAT_FILENAME,
                    detail = "Filename fallback (${parsed.patternName})"
                )
            }
        }
        return null
    }

    internal fun parseGoogleTakeoutJson(jsonText: String): Pair<String?, ArchiveMediaMetadata>? {
        return runCatching {
            val obj = JSONObject(jsonText)
            val takenSec = obj.optJSONObject("photoTakenTime")?.optString("timestamp")?.toLongOrNull()
                ?: obj.optJSONObject("creationTime")?.optString("timestamp")?.toLongOrNull()
                ?: return null
            val epochMs = takenSec * 1000L
            if (epochMs !in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) return null
            val title = obj.optString("title").takeIf { it.isNotBlank() }

            val geo = obj.optJSONObject("geoDataExif") ?: obj.optJSONObject("geoData")
            val lat = geo?.optDouble("latitude", Double.NaN)?.takeIf { !it.isNaN() && it != 0.0 }
            val lon = geo?.optDouble("longitude", Double.NaN)?.takeIf { !it.isNaN() && it != 0.0 }

            title to ArchiveMediaMetadata(
                epochMillis = epochMs,
                sourceKind = DateSourceKind.ARCHIVE_GOOGLE_TAKEOUT,
                detail = if (lat != null && lon != null) "Takeout JSON + GPS" else "Takeout JSON",
                gpsLat = lat,
                gpsLon = lon
            )
        }.getOrNull()
    }

    internal fun parseMetaJsonEntries(jsonText: String): List<Pair<String, ArchiveMediaMetadata>> {
        val out = mutableListOf<Pair<String, ArchiveMediaMetadata>>()
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    val uri = node.optString("uri").takeIf { it.isNotBlank() }
                    val tsSec = node.optLong("creation_timestamp", -1L).takeIf { it > 0L }
                        ?: node.optLong("taken_timestamp", -1L).takeIf { it > 0L }
                        ?: node.optJSONObject("media_metadata")
                            ?.optJSONObject("photo_metadata")
                            ?.optJSONArray("exif_data")
                            ?.optJSONObject(0)
                            ?.optLong("taken_timestamp", -1L)
                            ?.takeIf { it > 0L }
                    val tsMs = node.optLong("timestamp_ms", -1L).takeIf { it > 0L }
                    val epochMs = when {
                        tsSec != null -> tsSec * 1000L
                        tsMs != null -> tsMs
                        else -> null
                    }
                    if (uri != null && epochMs != null && epochMs in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) {
                        out += uri to ArchiveMediaMetadata(
                            epochMillis = epochMs,
                            sourceKind = DateSourceKind.ARCHIVE_META,
                            detail = "Meta JSON"
                        )
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        walk(node.opt(keys.next()))
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i))
                }
            }
        }
        runCatching {
            val trimmed = jsonText.trim()
            if (trimmed.startsWith("{")) walk(JSONObject(trimmed))
            else if (trimmed.startsWith("[")) walk(JSONArray(trimmed))
        }
        return out
    }

    internal fun parseSnapchatJsonEntries(
        jsonPath: String,
        jsonText: String
    ): List<Pair<String, ArchiveMediaMetadata>> {
        val out = mutableListOf<Pair<String, ArchiveMediaMetadata>>()
        runCatching {
            val trimmed = jsonText.trim()
            if (!trimmed.startsWith("{")) return out
            val root = JSONObject(trimmed)

            // 1. memories_history.json -> "Saved Media": [ { "Date": "2024-05-12 14:30:22 UTC", "Location": "...", "Download Link": "..." } ]
            val savedMedia = root.optJSONArray("Saved Media")
            if (savedMedia != null) {
                for (i in 0 until savedMedia.length()) {
                    val item = savedMedia.optJSONObject(i) ?: continue
                    val dateStr = item.optString("Date").trim()
                    val epochMs = parseSnapchatDate(dateStr) ?: continue
                    val (lat, lon) = parseSnapchatLocation(item.optString("Location"))
                    val meta = ArchiveMediaMetadata(
                        epochMillis = epochMs,
                        sourceKind = DateSourceKind.ARCHIVE_SNAPCHAT_JSON,
                        detail = if (lat != null) "Snapchat JSON + GPS" else "Snapchat JSON",
                        gpsLat = lat,
                        gpsLon = lon
                    )
                    // Match by explicit filename, mid/sid query parameter, or date-based stem
                    val explicitFile = item.optString("File Name").takeIf { it.isNotBlank() }
                        ?: item.optString("filename").takeIf { it.isNotBlank() }
                    if (explicitFile != null) {
                        out += explicitFile to meta
                    }
                    val link = item.optString("Download Link")
                    val mid = Regex("""[?&]mid=([^&]+)""").find(link)?.groupValues?.getOrNull(1)
                    if (!mid.isNullOrBlank()) {
                        out += mid to meta
                    }
                    val dateStem = formatUtcDateStem(epochMs)
                    out += dateStem to meta
                }
            }

            // 2. Single-file Snapchat JSON sidecar
            val singleDate = root.optString("Date").takeIf { it.isNotBlank() }
                ?: root.optString("date").takeIf { it.isNotBlank() }
                ?: root.optString("timestamp").takeIf { it.isNotBlank() }
            if (singleDate != null) {
                val epochMs = parseSnapchatDate(singleDate)
                    ?: singleDate.toLongOrNull()?.let { if (it > 10_000_000_000L) it else it * 1000L }
                if (epochMs != null && epochMs in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) {
                    val key = jsonPath.removeSuffix(".json")
                    out += key to ArchiveMediaMetadata(
                        epochMillis = epochMs,
                        sourceKind = DateSourceKind.ARCHIVE_SNAPCHAT_JSON,
                        detail = "Snapchat JSON"
                    )
                }
            }
        }
        return out
    }

    internal fun parseSnapchatDate(raw: String): Long? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        val patterns = listOf(
            "yyyy-MM-dd HH:mm:ss 'UTC'",
            "yyyy-MM-dd HH:mm:ss z",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (p in patterns) {
            val ms = runCatching {
                SimpleDateFormat(p, Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(cleaned)?.time
            }.getOrNull()
            if (ms != null && ms in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) return ms
        }
        return null
    }

    private fun parseSnapchatLocation(raw: String): Pair<Double?, Double?> {
        val m = Regex("""(-?\d+\.\d+)\s*,\s*(-?\d+\.\d+)""").find(raw) ?: return null to null
        val lat = m.groupValues[1].toDoubleOrNull()?.takeIf { it in -90.0..90.0 && it != 0.0 }
        val lon = m.groupValues[2].toDoubleOrNull()?.takeIf { it in -180.0..180.0 && it != 0.0 }
        return lat to lon
    }

    private fun stripTakeoutJsonSuffix(jsonName: String): String {
        val suffixes = listOf(
            ".supplemental-metadata.json",
            ".supplemental-metada.json",
            ".supplemental-metad.json",
            ".supplemental-meta.json",
            ".supplemental-met.json",
            ".supplemental-me.json",
            ".supplemental-m.json",
            ".supplemental-.json",
            ".supplemental.json",
            ".suppl.json",
            ".json"
        )
        val lower = jsonName.lowercase(Locale.ROOT)
        for (s in suffixes) {
            if (lower.endsWith(s)) {
                return jsonName.dropLast(s.length)
            }
        }
        return jsonName
    }

    private fun normalizeStemForLookup(fileNameLower: String): String {
        return fileNameLower
            .substringBeforeLast('.')
            .replace("-edited", "")
            .trim()
    }

    private fun formatUtcDateStem(epochMillis: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return sdf.format(Date(epochMillis))
    }

    fun computeOutputFileName(
        originalName: String,
        epochMillis: Long,
        keepOriginalFilename: Boolean
    ): String {
        if (keepOriginalFilename) return originalName
        val prefix = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(epochMillis))
        return "${prefix}_$originalName"
    }

    private fun uniqueFileInDir(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val stem = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var counter = 1
        while (candidate.exists()) {
            val nextName = if (ext.isNotEmpty()) "${stem}_$counter.$ext" else "${stem}_$counter"
            candidate = File(dir, nextName)
            counter++
        }
        return candidate
    }
}

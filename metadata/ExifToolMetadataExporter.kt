package com.amresalehin.emregallery.studio.metadata

import android.content.Context
import android.os.Environment
import androidx.core.content.FileProvider
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Selective metadata cloning (`-TagsFromFile`), ExifTool-compatible JSON/CSV export,
 * and batch `.xmp` sidecar export/import.
 */
internal object ExifToolMetadataExporter {

    fun buildCloneMetadataPatch(
        context: Context,
        sourceItem: MediaItem,
        copyCameraAndExposure: Boolean = true,
        copyDateAndTime: Boolean = false,
        copyGpsAndLocation: Boolean = true,
        copyEditorial: Boolean = true,
        copyKeywordsAndRating: Boolean = true,
        copySoftwareAndOrientation: Boolean = false,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO
    ): MetadataEditPatch {
        val src = UnifiedMetadataExtractor.extract(context, sourceItem, includeAllTags = false)
        return MetadataEditPatch(
            title = if (copyEditorial && src.title.isNotBlank()) src.title else null,
            description = if (copyEditorial && src.description.isNotBlank()) src.description else null,
            author = if (copyEditorial && src.author.isNotBlank()) src.author else null,
            copyright = if (copyEditorial && src.copyright.isNotBlank()) src.copyright else null,
            keywordsAdd = if (copyKeywordsAndRating) src.keywords else emptyList(),
            rating = if (copyKeywordsAndRating) src.rating else null,
            label = if (copyKeywordsAndRating && src.label.isNotBlank()) src.label else null,
            setCaptureDateMillis = if (copyDateAndTime) src.captureDateMillis else null,
            setTimezoneOffset = if (copyDateAndTime && src.offsetTimeOriginal.isNotBlank()) src.offsetTimeOriginal else null,
            setLatitude = if (copyGpsAndLocation) src.latitude else null,
            setLongitude = if (copyGpsAndLocation) src.longitude else null,
            setAltitudeMeters = if (copyGpsAndLocation) src.altitudeMeters else null,
            city = if (copyGpsAndLocation && src.city.isNotBlank()) src.city else null,
            state = if (copyGpsAndLocation && src.state.isNotBlank()) src.state else null,
            country = if (copyGpsAndLocation && src.country.isNotBlank()) src.country else null,
            make = if (copyCameraAndExposure && src.make.isNotBlank()) src.make else null,
            model = if (copyCameraAndExposure && src.model.isNotBlank()) src.model else null,
            lensModel = if (copyCameraAndExposure && src.lens.isNotBlank()) src.lens else null,
            iso = if (copyCameraAndExposure) src.iso else null,
            aperture = if (copyCameraAndExposure) src.aperture else null,
            shutterSeconds = if (copyCameraAndExposure) src.shutterSeconds else null,
            focalLengthMm = if (copyCameraAndExposure) src.focalLengthMm else null,
            focalLength35mm = if (copyCameraAndExposure) src.focalLength35mm else null,
            exposureBiasEv = if (copyCameraAndExposure) src.exposureBiasEv else null,
            software = if (copySoftwareAndOrientation && src.software.isNotBlank()) src.software else null,
            orientation = if (copySoftwareAndOrientation) src.orientation else null,
            writeMode = writeMode
        )
    }

    // ──────────────────────────────────────────────────────────────────────────
    // ExifTool JSON (-j -G1) & CSV (-csv) Export
    // ──────────────────────────────────────────────────────────────────────────

    fun exportMetadataToJson(
        records: List<Pair<MediaItem, UnifiedMediaMetadata>>,
        includeGroupNames: Boolean = true
    ): String {
        val root = JSONArray()
        for ((item, meta) in records) {
            val obj = JSONObject()
            val sourcePath = if (item.relativePath.isNotBlank()) {
                "${item.relativePath.trimEnd('/')}/${item.name}"
            } else {
                item.name
            }
            obj.put("SourceFile", sourcePath)
            obj.put("File:FileName", item.name)
            obj.put("File:FileSize", item.sizeBytes)
            if (meta.allTags.isNotEmpty()) {
                for (tag in meta.allTags) {
                    val key = if (includeGroupNames) "${tag.namespace.name}:${tag.key}" else tag.key
                    obj.put(key, tag.rawValue)
                }
            } else {
                if (meta.make.isNotBlank()) obj.put(if (includeGroupNames) "EXIF:Make" else "Make", meta.make)
                if (meta.model.isNotBlank()) obj.put(if (includeGroupNames) "EXIF:Model" else "Model", meta.model)
                if (meta.lens.isNotBlank()) obj.put(if (includeGroupNames) "EXIF:LensModel" else "LensModel", meta.lens)
                meta.captureDateMillis?.let {
                    obj.put(if (includeGroupNames) "EXIF:DateTimeOriginal" else "DateTimeOriginal", ExifToolEngine.formatExifDate(it, meta.offsetTimeOriginal))
                }
                meta.latitude?.let { obj.put(if (includeGroupNames) "GPS:GPSLatitude" else "GPSLatitude", it) }
                meta.longitude?.let { obj.put(if (includeGroupNames) "GPS:GPSLongitude" else "GPSLongitude", it) }
                if (meta.author.isNotBlank()) obj.put(if (includeGroupNames) "EXIF:Artist" else "Artist", meta.author)
                if (meta.copyright.isNotBlank()) obj.put(if (includeGroupNames) "EXIF:Copyright" else "Copyright", meta.copyright)
                if (meta.title.isNotBlank()) obj.put(if (includeGroupNames) "XMP:Title" else "Title", meta.title)
                if (meta.description.isNotBlank()) obj.put(if (includeGroupNames) "XMP:Description" else "Description", meta.description)
                if (meta.keywords.isNotEmpty()) obj.put(if (includeGroupNames) "XMP:Subject" else "Subject", JSONArray(meta.keywords))
                meta.rating?.let { obj.put(if (includeGroupNames) "XMP:Rating" else "Rating", it) }
            }
            root.put(obj)
        }
        return root.toString(2)
    }

    fun exportMetadataToCsv(records: List<Pair<MediaItem, UnifiedMediaMetadata>>): String {
        val headers = listOf(
            "SourceFile", "FileName", "FileSizeBytes", "Make", "Model", "LensModel",
            "ISO", "FNumber", "ExposureTime", "FocalLength", "DateTimeOriginal", "OffsetTimeOriginal",
            "GPSLatitude", "GPSLongitude", "GPSAltitude", "City", "State", "Country",
            "Title", "Description", "Artist", "Copyright", "Rating", "Label", "Keywords",
            "Software", "HasSidecarXmp", "HasC2PA"
        )
        val sb = StringBuilder(records.size * 180)
        sb.append(headers.joinToString(",")).append('\n')
        for ((item, m) in records) {
            val sourcePath = if (item.relativePath.isNotBlank()) {
                "${item.relativePath.trimEnd('/')}/${item.name}"
            } else {
                item.name
            }
            val row = listOf(
                sourcePath,
                item.name,
                item.sizeBytes.toString(),
                m.make,
                m.model,
                m.lens,
                m.iso?.toString().orEmpty(),
                m.aperture?.let { String.format(Locale.US, "%.2f", it) }.orEmpty(),
                m.shutterSeconds?.let { String.format(Locale.US, "%.6f", it) }.orEmpty(),
                m.focalLengthMm?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
                m.captureDateMillis?.let { ExifToolEngine.formatExifDate(it, m.offsetTimeOriginal) }.orEmpty(),
                m.offsetTimeOriginal,
                m.latitude?.let { String.format(Locale.US, "%.6f", it) }.orEmpty(),
                m.longitude?.let { String.format(Locale.US, "%.6f", it) }.orEmpty(),
                m.altitudeMeters?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
                m.city,
                m.state,
                m.country,
                m.title,
                m.description,
                m.author,
                m.copyright,
                m.rating?.toString().orEmpty(),
                m.label,
                m.keywords.joinToString("; "),
                m.software,
                m.hasSidecarXmp.toString(),
                m.c2pa.present.toString()
            )
            sb.append(row.joinToString(",") { escapeCsvCell(it) }).append('\n')
        }
        return sb.toString()
    }

    private fun escapeCsvCell(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuotes) "\"${value.replace("\"", "\"\"")}\"" else value
    }

    suspend fun exportSelectedMetadata(
        context: Context,
        items: List<MediaItem>,
        asCsv: Boolean,
        includeGroupNames: Boolean = true
    ): Result<ExifToolEngine.ExportedFileResult> = withContext(Dispatchers.IO) {
        runCatching {
            val realCliContent = if (RealExifToolBridge.isAvailable(context)) {
                val flags = if (asCsv) listOf("-csv") else if (includeGroupNames) listOf("-j", "-G1", "-a", "-u", "-s") else listOf("-j", "-a", "-u", "-s")
                val res = RealExifToolBridge.executeCliOnItems(context, items, flags, addOverwriteOriginal = false)
                if (res.isSuccess && res.stdout.isNotBlank()) res.stdout else null
            } else null

            val content = realCliContent ?: run {
                val extracted = items.map { item ->
                    item to UnifiedMetadataExtractor.extract(context, item, includeAllTags = !asCsv)
                }
                if (asCsv) exportMetadataToCsv(extracted) else exportMetadataToJson(extracted, includeGroupNames)
            }
            val ext = if (asCsv) "csv" else "json"
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "emre_exiftool_${stamp}.$ext"

            val dir = runCatching {
                val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                val target = File(docs, "EmreGallery/metadata_exports")
                if (target.exists() || target.mkdirs()) target else null
            }.getOrNull() ?: File(context.cacheDir, "metadata_exports").apply { mkdirs() }

            val outFile = File(dir, fileName)
            outFile.writeText(content, Charsets.UTF_8)

            // Also copy into cacheDir for FileProvider sharing if saved in public Documents
            val shareFile = if (outFile.absolutePath.startsWith(context.cacheDir.absolutePath)) {
                outFile
            } else {
                val cacheCopyDir = File(context.cacheDir, "metadata_exports").apply { mkdirs() }
                File(cacheCopyDir, fileName).apply { writeText(content, Charsets.UTF_8) }
            }
            val shareUri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shareFile)
            }.getOrNull()

            ExifToolEngine.ExportedFileResult(outFile, shareUri)
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Two-way .xmp Sidecar Batch Sync
    // ──────────────────────────────────────────────────────────────────────────

    suspend fun batchExportSidecars(
        context: Context,
        items: List<MediaItem>,
        includeAiTags: Boolean = true,
        includeUserNote: Boolean = true,
        includeFaceRegions: Boolean = true,
        onProgress: ((Int, Int) -> Unit)? = null
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        var ok = 0
        var fail = 0
        items.forEachIndexed { idx, item ->
            val res = SidecarSyncManager.exportEmreIntelligenceToSidecar(
                context, item, includeAiTags, includeUserNote, includeFaceRegions
            )
            if (res.isSuccess) ok++ else fail++
            onProgress?.invoke(idx + 1, items.size)
        }
        ok to fail
    }

    /**
     * Bakes existing `.xmp` sidecar metadata (Title, Description, Author, Copyright, Date, GPS)
     * back into embedded EXIF inside each supported media file.
     */
    suspend fun batchImportSidecarsToEmbedded(
        context: Context,
        items: List<MediaItem>,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult = withContext(Dispatchers.IO) {
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        val summary = "Import .xmp → Embedded (${items.size} items)"
        var ok = 0
        var fail = 0
        var c2pa = 0
        val needsPerm = ArrayList<String>()

        items.forEachIndexed { idx, item ->
            val sidecar = SidecarSyncManager.readSidecarXmp(context, item)?.second
            if (sidecar != null && sidecar.present) {
                val parsedDate = listOf(sidecar.dateCreatedIso, sidecar.createDateIso)
                    .firstOrNull { it.isNotBlank() }
                    ?.let { ExifToolDateAndArgParser.parseIsoTimestamp(it) ?: ExifToolEngine.parseDateInput(it) }
                val lat = sidecar.rawProperties.entries
                    .firstOrNull { it.key.equals("exif:GPSLatitude", ignoreCase = true) }
                    ?.value?.let { UnifiedMetadataExtractor.parseXmpDms(it) }
                val lon = sidecar.rawProperties.entries
                    .firstOrNull { it.key.equals("exif:GPSLongitude", ignoreCase = true) }
                    ?.value?.let { UnifiedMetadataExtractor.parseXmpDms(it) }

                val patch = MetadataEditPatch(
                    title = sidecar.title.takeIf { it.isNotBlank() },
                    description = sidecar.description.takeIf { it.isNotBlank() },
                    author = sidecar.creator.takeIf { it.isNotBlank() },
                    copyright = sidecar.copyright.takeIf { it.isNotBlank() },
                    setCaptureDateMillis = parsedDate,
                    setLatitude = lat,
                    setLongitude = lon,
                    writeMode = MetadataWriteMode.EMBEDDED_ONLY
                )
                if (patch.hasAnyChange) {
                    when (val out = MetadataWriteEngine.applyEdit(context, item, patch, batchId, summary, recordUndo = true, skipSidecarWrite = true)) {
                        is MetadataWriteOutcome.Success -> ok++
                        is MetadataWriteOutcome.NeedsC2paConfirmation -> c2pa++
                        is MetadataWriteOutcome.NeedsScopedStoragePermission -> needsPerm.addAll(out.mediaUris)
                        is MetadataWriteOutcome.Failure -> fail++
                    }
                }
            }
            onProgress?.invoke(idx + 1, items.size)
        }

        if (ok > 0) MetadataSyncEvents.notifyBatchMutated(items.map { it.uri })
        BulkMetadataEditor.BulkEditResult(batchId, items.size, ok, fail, c2pa, needsPerm, summary)
    }
}

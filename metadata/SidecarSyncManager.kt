package com.amresalehin.emregallery.studio.metadata

import android.content.Context
import android.os.Environment
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.catalog.MediaNoteStore
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import java.io.File
import java.util.Locale

/**
 * Manages two-way `.xmp` sidecar synchronization (`IMG_001.xmp` and `IMG_001.jpg.xmp`),
 * Google Takeout `.json` sidecar baking, and optional export of Emre intelligence
 * (AI tags, user notes, and named face regions as `mwg-rs`) into portable `.xmp` sidecars.
 */
object SidecarSyncManager {

    enum class SidecarNamingStyle(val id: String, val label: String) {
        BASE_XMP("base_xmp", "Standard (IMG_001.xmp)"),
        EXT_XMP("ext_xmp", "Darktable / DigiKam (IMG_001.jpg.xmp)")
    }

    private const val PREFS_NAME = "emre_metadata_prefs"
    private const val KEY_AUTO_SIDECAR = "auto_write_xmp_sidecar"
    private const val KEY_SIDECAR_STYLE = "xmp_sidecar_naming_style"
    private const val KEY_WRITE_MODE = "default_metadata_write_mode"
    private const val KEY_SCRUB_ON_SHARE = "scrub_metadata_on_share_default"

    fun isAutoSidecarEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_SIDECAR, false)

    fun setAutoSidecarEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_SIDECAR, enabled).apply()
    }

    fun getSidecarNamingStyle(context: Context): SidecarNamingStyle {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SIDECAR_STYLE, SidecarNamingStyle.BASE_XMP.id)
        return SidecarNamingStyle.entries.firstOrNull { it.id == raw } ?: SidecarNamingStyle.BASE_XMP
    }

    fun setSidecarNamingStyle(context: Context, style: SidecarNamingStyle) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_SIDECAR_STYLE, style.id).apply()
    }

    fun getDefaultWriteMode(context: Context): MetadataWriteMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_WRITE_MODE, MetadataWriteMode.AUTO.name)
        return MetadataWriteMode.entries.firstOrNull { it.name == raw } ?: MetadataWriteMode.AUTO
    }

    fun setDefaultWriteMode(context: Context, mode: MetadataWriteMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_WRITE_MODE, mode.name).apply()
    }

    fun isScrubOnShareDefault(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SCRUB_ON_SHARE, false)

    fun setScrubOnShareDefault(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SCRUB_ON_SHARE, enabled).apply()
    }

    /**
     * Resolves candidate `.xmp` sidecar files on storage for [item], checking both
     * `IMG_001.jpg.xmp` and `IMG_001.xmp` (case-insensitive).
     */
    fun findExistingSidecarFile(item: MediaItem): File? {
        if (item.relativePath.isBlank() || item.name.isBlank()) return null
        val dir = resolveStorageDir(item.relativePath) ?: return null
        if (!dir.isDirectory) return null
        val base = item.name.substringBeforeLast('.', item.name)
        val candidates = listOf(
            "${item.name}.xmp",
            "${item.name}.XMP",
            "$base.xmp",
            "$base.XMP"
        )
        return candidates.asSequence()
            .map { File(dir, it) }
            .firstOrNull { it.isFile && it.canRead() }
    }

    fun resolveTargetSidecarFile(context: Context, item: MediaItem): File? {
        findExistingSidecarFile(item)?.let { return it }
        if (item.relativePath.isBlank() || item.name.isBlank()) return null
        val dir = resolveStorageDir(item.relativePath) ?: return null
        val style = getSidecarNamingStyle(context)
        val fileName = when (style) {
            SidecarNamingStyle.BASE_XMP -> "${item.name.substringBeforeLast('.', item.name)}.xmp"
            SidecarNamingStyle.EXT_XMP -> "${item.name}.xmp"
        }
        return File(dir, fileName)
    }

    /**
     * Reads and parses an existing `.xmp` sidecar if present on storage.
     */
    fun readSidecarXmp(context: Context, item: MediaItem): Pair<String, XmpMetadata>? {
        val file = findExistingSidecarFile(item) ?: return null
        return runCatching {
            if (file.length() > 2 * 1024 * 1024L) return null
            val xml = file.readText(Charsets.UTF_8)
            val parsed = XmpCodec.parseXmp(xml)
            if (parsed.present) file.absolutePath to parsed else null
        }.getOrNull()
    }

    /**
     * Writes an `.xmp` sidecar atomically alongside [item] on shared storage.
     * Requires writable access to the folder (e.g. All Files Access on Android 11+).
     */
    fun writeSidecarXmp(
        context: Context,
        item: MediaItem,
        xmpXml: String
    ): Result<File> {
        val target = resolveTargetSidecarFile(context, item)
            ?: return Result.failure(IllegalStateException("Could not resolve sidecar path for ${item.name}"))
        return runCatching {
            val parent = target.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val temp = File(parent, ".${target.name}.tmp")
            temp.writeText(xmpXml, Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                target.writeText(xmpXml, Charsets.UTF_8)
                temp.delete()
            }
            target
        }
    }

    /**
     * Exports Emre's AI tags, user notes, and named face regions (`mwg-rs`)
     * merged with existing metadata into a portable `.xmp` sidecar.
     */
    fun exportEmreIntelligenceToSidecar(
        context: Context,
        item: MediaItem,
        includeAiTags: Boolean = true,
        includeUserNote: Boolean = true,
        includeFaceRegions: Boolean = true
    ): Result<File> {
        val existing = UnifiedMetadataExtractor.extract(context, item, includeAllTags = false)
        val keywords = LinkedHashSet<String>(existing.keywords)
        var description = existing.description

        if (includeAiTags) {
            runCatching {
                val ai = AiMetadataStore.getInstance(context).getAnalysis(item.uri)
                if (ai != null) {
                    keywords.addAll(ai.tags)
                    if (description.isBlank() && ai.description.isNotBlank()) {
                        description = ai.description
                    }
                }
            }
        }

        if (includeUserNote) {
            runCatching {
                val note = MediaNoteStore.getInstance(context).getNote(item.uri)?.trim()
                if (!note.isNullOrBlank()) {
                    val trimmedDesc = description.trim()
                    if (trimmedDesc.isEmpty()) {
                        description = note
                    } else if (trimmedDesc != note && !trimmedDesc.contains(note)) {
                        description = "$description\n\n$note"
                    }
                }
            }
        }

        val faceRegions = ArrayList<XmpFaceRegion>()
        if (includeFaceRegions && !item.isVideo) {
            runCatching {
                val activeFaceEngine = FaceRecognitionSettings.getActiveEngine(context)
                val faces = FaceClusterStore.getInstance(context).facesForMedia(item.uri, engineId = activeFaceEngine)
                val w = item.width.coerceAtLeast(1).toFloat()
                val h = item.height.coerceAtLeast(1).toFloat()
                for (f in faces) {
                    val personName = f.displayName.trim()
                    if (personName.isBlank()) continue
                    val boxW = (f.boxRight - f.boxLeft).coerceAtLeast(0f)
                    val boxH = (f.boxBottom - f.boxTop).coerceAtLeast(0f)
                    if (boxW <= 0f || boxH <= 0f) continue
                    val normW = (if (f.boxRight <= 1.05f) boxW else boxW / w).coerceIn(0.01f, 1f)
                    val normH = (if (f.boxBottom <= 1.05f) boxH else boxH / h).coerceIn(0.01f, 1f)
                    val cx = (if (f.boxRight <= 1.05f) (f.boxLeft + f.boxRight) * 0.5f else (f.boxLeft + f.boxRight) * 0.5f / w).coerceIn(0f, 1f)
                    val cy = (if (f.boxBottom <= 1.05f) (f.boxTop + f.boxBottom) * 0.5f else (f.boxTop + f.boxBottom) * 0.5f / h).coerceIn(0f, 1f)
                    faceRegions.add(XmpFaceRegion(personName, cx, cy, normW, normH))
                }
            }
        }

        val dateIso = existing.captureDateMillis?.let { UnifiedMetadataExtractor.formatIsoUtc(it) }.orEmpty()
        val xml = XmpCodec.serializeXmp(
            title = existing.title,
            description = description,
            creator = existing.author,
            copyright = existing.copyright,
            keywords = keywords.toList(),
            rating = existing.rating,
            label = existing.label,
            dateCreatedIso = dateIso,
            latitude = existing.latitude,
            longitude = existing.longitude,
            altitudeMeters = existing.altitudeMeters,
            city = existing.city,
            state = existing.state,
            country = existing.country,
            faceRegions = faceRegions
        )
        val result = writeSidecarXmp(context, item, xml)
        if (result.isSuccess) {
            val refreshed = UnifiedMetadataExtractor.extract(context, item, includeAllTags = false)
            UnifiedMetadataStore.getInstance(context).save(refreshed)
            MetadataSyncEvents.notifyMutated(item.uri)
        }
        return result
    }

    /**
     * Builds a [MetadataEditPatch] from a companion Google Takeout `.json` sidecar so
     * photoTakenTime, GPS, description, and people keywords can be baked into EXIF/XMP.
     */
    fun buildTakeoutBakePatch(
        context: Context,
        item: MediaItem,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO
    ): MetadataEditPatch? {
        val dir = resolveStorageDir(item.relativePath) ?: return null
        val candidates = com.amresalehin.emregallery.core.catalog.MediaCaptureDateResolver.takeoutSidecarNames(item.name)
        val jsonFile = candidates.asSequence()
            .map { File(dir, it) }
            .firstOrNull { it.isFile && it.canRead() }
            ?: return null
        val parsed = UnifiedMetadataExtractor.parseTakeoutJson(
            runCatching { jsonFile.readText(Charsets.UTF_8) }.getOrNull() ?: return null,
            jsonFile.absolutePath
        ) ?: return null

        val patch = MetadataEditPatch(
            description = parsed.description.takeIf { it.isNotBlank() },
            keywordsAdd = parsed.people,
            setCaptureDateMillis = parsed.photoTakenTimeMillis ?: parsed.creationTimeMillis,
            setLatitude = parsed.latitude,
            setLongitude = parsed.longitude,
            setAltitudeMeters = parsed.altitudeMeters,
            writeMode = writeMode
        )
        return patch.takeIf { it.hasAnyChange }
    }

    private fun resolveStorageDir(relativePath: String): File? {
        val trimmed = relativePath.trim().trimStart('/')
        if (trimmed.isBlank()) return null
        val root = runCatching { Environment.getExternalStorageDirectory() }
            .getOrNull() ?: File("/storage/emulated/0")
        return File(root, trimmed)
    }
}

package com.amresalehin.emregallery.notes

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.ai.rag.*

/**
 * TagSpaces-interoperable `.ts/` sidecar metadata & filename-bracket tag codec.
 *
 * Implements:
 * - `.ts/{filename}.ext.json` per-file sidecars (`id`, `tags`, `description`, `lat`, `lng`, `lastUpdated`, `appName`)
 * - `.ts/tsm.json` per-folder metadata sidecars
 * - Automatic 0-byte `.ts/.nomedia` marker so Android MediaScanner never indexes sidecar thumbnails
 * - Filename-bracket tag parsing & generation (`name[tag1 tag2].ext`) with compound-extension
 *   and dot-in-tag safety (`.tar.gz`, `[20120125 89.4kg]`)
 * - Atomic sidecar synchronization on rename, move, delete, and orphan cleanup
 */
data class SidecarTag(
    val title: String,
    val type: String = "sidecar",
    val color: String? = null,
    val textColor: String? = null
)

data class FileSidecarMeta(
    val id: String = UUID.randomUUID().toString().replace("-", ""),
    val tags: List<SidecarTag> = emptyList(),
    val description: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    val color: String? = null,
    val lastUpdated: Long = System.currentTimeMillis(),
    val appName: String = "Emre"
)

object TagSpacesSidecarCodec {

    const val META_FOLDER = ".ts"
    const val FOLDER_META_FILE = "tsm.json"
    const val FOLDER_INDEX_FILE = "tsi.json"
    const val FOLDER_TAG_GROUPS_FILE = "tsl.json"
    const val FOLDER_THUMB_FILE = "tst.jpg"
    const val FOLDER_BGND_FILE = "tsb.jpg"
    const val NOMEDIA_FILE = ".nomedia"

    private val RESERVED_META_FILES = setOf(
        FOLDER_META_FILE,
        FOLDER_INDEX_FILE,
        FOLDER_TAG_GROUPS_FILE,
        FOLDER_THUMB_FILE,
        FOLDER_BGND_FILE,
        NOMEDIA_FILE,
        "tsft.jsonl",
        "tsft.json"
    )

    private val COMPOUND_EXTENSIONS = listOf(
        "tar.gz", "tar.xz", "tar.bz2", "tar.zst",
        "tar.lz", "tar.lzma", "tar.lz4", "tar.lzo", "cpio.gz"
    )

    private val INVALID_TAG_CHARS = Regex("[#\\\\/*?\"<>|&%\\[\\]]")

    // -------------------------------------------------------------------------
    // 1. Filename-bracket tag encoding/decoding (`report[study cardio].pdf`)
    // -------------------------------------------------------------------------

    fun extractFileExtension(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
        if (base.isEmpty()) return ""
        val lower = base.lowercase(Locale.ROOT)
        for (compound in COMPOUND_EXTENSIONS) {
            if (lower.endsWith(".$compound") && lower.length > compound.length + 1) {
                return compound
            }
        }
        val lastDot = base.lastIndexOf('.')
        if (lastDot <= 0 || lastDot == base.length - 1) return ""
        // Dots inside a trailing tag container like `[20120125 89.4kg]` are not extensions.
        val lastCloseBracket = base.lastIndexOf(']')
        if (lastCloseBracket > lastDot) return ""
        return base.substring(lastDot + 1).trim().lowercase(Locale.ROOT)
    }

    /**
     * Extracts tags from the final `[tag1 tag2]` container before the file extension.
     * Using the final bracket pair avoids clobbering earlier literal brackets like `report [draft] [tag1 tag2].pdf`.
     */
    fun extractFilenameTags(fileName: String, delimiter: String = " "): List<String> {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
        val ext = extractFileExtension(base)
        val stem = if (ext.isNotEmpty()) base.dropLast(ext.length + 1) else base
        val end = stem.lastIndexOf(']')
        if (end < 0) return emptyList()
        val begin = stem.lastIndexOf('[', startIndex = end)
        if (begin < 0 || begin >= end) return emptyList()
        val inner = stem.substring(begin + 1, end).trim()
        if (inner.isEmpty()) return emptyList()
        return inner.split(delimiter)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    fun stripFilenameTags(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
        val ext = extractFileExtension(base)
        val stem = if (ext.isNotEmpty()) base.dropLast(ext.length + 1) else base
        val end = stem.lastIndexOf(']')
        val cleanedStem = if (end >= 0) {
            val begin = stem.lastIndexOf('[', startIndex = end)
            if (begin >= 0 && begin < end) {
                (stem.substring(0, begin) + stem.substring(end + 1)).trimEnd()
            } else {
                stem
            }
        } else {
            stem
        }
        return if (ext.isNotEmpty()) "$cleanedStem.$ext" else cleanedStem
    }

    fun generateTaggedFileName(
        fileName: String,
        tags: Collection<String>,
        delimiter: String = " ",
        prefix: String = ""
    ): String {
        val cleanTags = tags.mapNotNull { sanitizeTagTitle(it) }.distinct()
        val base = stripFilenameTags(fileName)
        val ext = extractFileExtension(base)
        val stem = if (ext.isNotEmpty()) base.dropLast(ext.length + 1) else base
        if (cleanTags.isEmpty()) {
            return if (ext.isNotEmpty()) "$stem.$ext" else stem
        }
        val tagContainer = "[${cleanTags.joinToString(delimiter)}]"
        val appliedPrefix = if (prefix.isNotEmpty() && !stem.endsWith(prefix)) prefix else ""
        val taggedStem = "$stem$appliedPrefix$tagContainer"
        return if (ext.isNotEmpty()) "$taggedStem.$ext" else taggedStem
    }

    fun sanitizeTagTitle(raw: String): String? {
        val cleaned = raw.trim()
            .replace(INVALID_TAG_CHARS, "")
            .replace(Regex("\\s+"), "-")
            .trim('-')
        return cleaned.takeIf { it.isNotEmpty() }
    }

    // -------------------------------------------------------------------------
    // 2. `.ts/` sidecar paths & JSON serialization
    // -------------------------------------------------------------------------

    fun metaDirForParent(parentDir: File): File = File(parentDir, META_FOLDER)

    fun sidecarJsonForFile(targetFile: File): File {
        val parent = targetFile.parentFile ?: File(".")
        return File(metaDirForParent(parent), "${targetFile.name}.json")
    }

    fun sidecarThumbForFile(targetFile: File): File {
        val parent = targetFile.parentFile ?: File(".")
        return File(metaDirForParent(parent), "${targetFile.name}.jpg")
    }

    fun sidecarTextForFile(targetFile: File): File {
        val parent = targetFile.parentFile ?: File(".")
        return File(metaDirForParent(parent), "${targetFile.name}.txt")
    }

    fun sidecarJsonForDirectory(dir: File): File = File(metaDirForParent(dir), FOLDER_META_FILE)

    fun readFileSidecar(targetFile: File): FileSidecarMeta? {
        val sidecar = if (targetFile.isDirectory) {
            sidecarJsonForDirectory(targetFile)
        } else {
            sidecarJsonForFile(targetFile)
        }
        if (!sidecar.exists() || !sidecar.isFile) return null
        return runCatching {
            fromJson(sidecar.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    fun writeFileSidecar(targetFile: File, meta: FileSidecarMeta): Boolean {
        val sidecar = if (targetFile.isDirectory) {
            sidecarJsonForDirectory(targetFile)
        } else {
            sidecarJsonForFile(targetFile)
        }
        return runCatching {
            val metaDir = sidecar.parentFile ?: return false
            if (!metaDir.exists()) metaDir.mkdirs()
            ensureNoMediaMarker(metaDir)
            val tmp = File(metaDir, "${sidecar.name}.tmp")
            tmp.writeText(toJson(meta), Charsets.UTF_8)
            if (!tmp.renameTo(sidecar)) {
                sidecar.writeText(toJson(meta), Charsets.UTF_8)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Returns merged tags from both the `.ts/{name}.json` sidecar and filename `[tag]` brackets.
     */
    fun getAllTagsForFile(targetFile: File): List<String> {
        val combined = LinkedHashSet<String>()
        if (!targetFile.isDirectory) {
            combined.addAll(extractFilenameTags(targetFile.name))
        }
        readFileSidecar(targetFile)?.tags?.forEach { tag ->
            val t = tag.title.trim()
            if (t.isNotEmpty()) combined.add(t)
        }
        return combined.toList()
    }

    fun toJson(meta: FileSidecarMeta): String {
        val obj = JSONObject()
        obj.put("id", meta.id)
        val tagsArr = JSONArray()
        for (tag in meta.tags) {
            val t = JSONObject()
            t.put("title", tag.title)
            t.put("type", tag.type)
            tag.color?.let { t.put("color", it) }
            tag.textColor?.let { t.put("textcolor", it) }
            tagsArr.put(t)
        }
        obj.put("tags", tagsArr)
        if (meta.description.isNotBlank()) obj.put("description", meta.description)
        meta.lat?.let { obj.put("lat", it) }
        meta.lng?.let { obj.put("lng", it) }
        meta.color?.let { obj.put("color", it) }
        obj.put("lastUpdated", meta.lastUpdated)
        obj.put("appName", meta.appName)
        return obj.toString(2)
    }

    fun fromJson(jsonText: String): FileSidecarMeta {
        val obj = JSONObject(jsonText)
        val id = obj.optString("id").ifBlank { UUID.randomUUID().toString().replace("-", "") }
        val tagsList = ArrayList<SidecarTag>()
        val arr = obj.optJSONArray("tags")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("title").trim()
                if (title.isEmpty()) continue
                tagsList.add(
                    SidecarTag(
                        title = title,
                        type = item.optString("type", "sidecar"),
                        color = item.optString("color").takeIf { it.isNotBlank() },
                        textColor = item.optString("textcolor").takeIf { it.isNotBlank() }
                    )
                )
            }
        }
        val lat = if (obj.has("lat") && !obj.isNull("lat")) obj.optDouble("lat") else null
        val lng = when {
            obj.has("lng") && !obj.isNull("lng") -> obj.optDouble("lng")
            obj.has("lon") && !obj.isNull("lon") -> obj.optDouble("lon")
            else -> null
        }
        return FileSidecarMeta(
            id = id,
            tags = tagsList,
            description = obj.optString("description", ""),
            lat = lat,
            lng = lng,
            color = obj.optString("color").takeIf { it.isNotBlank() },
            lastUpdated = obj.optLong("lastUpdated", System.currentTimeMillis()),
            appName = obj.optString("appName", "Emre")
        )
    }

    // -------------------------------------------------------------------------
    // 3. Sidecar synchronization on Rename / Move / Delete + Orphan Cleaner
    // -------------------------------------------------------------------------

    fun syncSidecarOnRename(oldFile: File, newFile: File) {
        if (oldFile.isDirectory || newFile.isDirectory) return
        val pairs = listOf(
            sidecarJsonForFile(oldFile) to sidecarJsonForFile(newFile),
            sidecarThumbForFile(oldFile) to sidecarThumbForFile(newFile),
            sidecarTextForFile(oldFile) to sidecarTextForFile(newFile)
        )
        for ((src, dst) in pairs) {
            if (!src.exists()) continue
            runCatching {
                dst.parentFile?.mkdirs()
                dst.parentFile?.let { ensureNoMediaMarker(it) }
                if (!src.renameTo(dst)) {
                    src.copyTo(dst, overwrite = true)
                    src.delete()
                }
            }
        }
    }

    fun syncSidecarOnMove(oldFile: File, newFile: File) {
        syncSidecarOnRename(oldFile, newFile)
    }

    fun deleteSidecarForFile(targetFile: File) {
        if (targetFile.isDirectory) return
        val sidecars = listOf(
            sidecarJsonForFile(targetFile),
            sidecarThumbForFile(targetFile),
            sidecarTextForFile(targetFile)
        )
        for (file in sidecars) {
            if (file.exists()) {
                runCatching { file.delete() }
            }
        }
    }

    /**
     * Walks `.ts/` subfolders under [rootDir] and removes orphaned `.json`/`.jpg`/`.txt`
     * sidecars whose parent origin file no longer exists, while preserving reserved files.
     */
    fun cleanOrphanSidecars(rootDir: File, dryRun: Boolean = false): Int {
        if (!rootDir.exists() || !rootDir.isDirectory) return 0
        var removed = 0
        rootDir.walkTopDown().forEach { dir ->
            if (!dir.isDirectory || dir.name != META_FOLDER) return@forEach
            val parentDir = dir.parentFile ?: return@forEach
            val children = dir.listFiles() ?: return@forEach
            for (metaFile in children) {
                if (!metaFile.isFile) continue
                if (metaFile.name in RESERVED_META_FILES) continue
                val originName = when {
                    metaFile.name.endsWith(".json") -> metaFile.name.removeSuffix(".json")
                    metaFile.name.endsWith(".jpg") -> metaFile.name.removeSuffix(".jpg")
                    metaFile.name.endsWith(".txt") -> metaFile.name.removeSuffix(".txt")
                    else -> continue
                }
                val originFile = File(parentDir, originName)
                if (!originFile.exists()) {
                    if (dryRun || runCatching { metaFile.delete() }.getOrDefault(false)) {
                        removed++
                    }
                }
            }
        }
        return removed
    }

    private fun ensureNoMediaMarker(metaDir: File) {
        val nomedia = File(metaDir, NOMEDIA_FILE)
        if (!nomedia.exists()) {
            runCatching { nomedia.createNewFile() }
        }
    }
}

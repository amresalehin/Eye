package com.amresalehin.emregallery.studio.batchorganizer

import java.io.File
import java.util.Locale

/**
 * Discovers candidate local files, evaluates basic filename/size/extension filters,
 * evaluates EXIF filter conditions, and sorts candidate lists.
 */
object BatchFileDiscovery {

    internal class CompiledBasicFilter(val filter: BatchFileFilter) {
        val customExts: Set<String> = filter.customExtensions
            .map { it.trim().trimStart('.').lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toHashSet()
        val includeKeywords: List<String> = filter.includeKeywords
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
        val excludeKeywords: List<String> = filter.excludeKeywords
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
        val filenameRegex: Regex? = filter.filenameRegex.takeIf { it.isNotBlank() }?.let {
            runCatching { Regex(it) }.getOrNull()
        }
        val checkSize: Boolean = filter.minSizeBytes != null || filter.maxSizeBytes != null

        fun matches(file: File): Boolean =
            matchesNameAndSize(file.name, if (checkSize) file.length() else -1L)

        fun matchesRemote(name: String, size: Long): Boolean {
            if (!filter.includeHidden && name.startsWith(".")) return false
            return matchesNameAndSize(name, size)
        }

        private fun matchesNameAndSize(name: String, size: Long): Boolean {
            val dotIdx = name.lastIndexOf('.')
            val ext = if (dotIdx > 0 && dotIdx < name.lastIndex) name.substring(dotIdx + 1).lowercase(Locale.ROOT) else ""
            val scopeOk = when (filter.mediaScope) {
                BatchMediaScope.ALL -> true
                BatchMediaScope.IMAGES -> ext in BatchOrganizerConstants.IMAGE_EXTENSIONS
                BatchMediaScope.VIDEOS -> ext in BatchOrganizerConstants.VIDEO_EXTENSIONS
                BatchMediaScope.MEDIA -> ext in BatchOrganizerConstants.IMAGE_EXTENSIONS || ext in BatchOrganizerConstants.VIDEO_EXTENSIONS
                BatchMediaScope.CUSTOM -> customExts.isEmpty() || ext in customExts
            }
            if (!scopeOk) return false

            if (checkSize && size >= 0L) {
                if (filter.minSizeBytes != null && size < filter.minSizeBytes) return false
                if (filter.maxSizeBytes != null && size > filter.maxSizeBytes) return false
            }

            if (includeKeywords.isNotEmpty() || excludeKeywords.isNotEmpty()) {
                val lowerName = name.lowercase(Locale.ROOT)
                if (includeKeywords.isNotEmpty() && includeKeywords.none { lowerName.contains(it) }) return false
                if (excludeKeywords.isNotEmpty() && excludeKeywords.any { lowerName.contains(it) }) return false
            }
            if (filenameRegex != null && !filenameRegex.containsMatchIn(name)) return false
            return true
        }
    }

    fun collectCandidateFiles(
        folders: List<String>,
        explicitFilePaths: List<String> = emptyList(),
        filter: BatchFileFilter
    ): List<File> {
        val compiled = CompiledBasicFilter(filter)
        val result = LinkedHashMap<String, File>()
        if (explicitFilePaths.isNotEmpty()) {
            explicitFilePaths.forEach { path ->
                val f = File(path)
                if (f.isFile && compiled.matches(f)) {
                    result[f.absolutePath] = f
                }
            }
            return result.values.toList()
        }

        for (folderPath in folders) {
            val dir = File(folderPath)
            if (!dir.isDirectory) continue
            collectFromDir(dir, compiled, result)
        }
        return result.values.toList()
    }

    private fun collectFromDir(dir: File, compiled: CompiledBasicFilter, out: MutableMap<String, File>) {
        val children = dir.listFiles() ?: return
        val includeHidden = compiled.filter.includeHidden
        val recursive = compiled.filter.recursive
        for (child in children) {
            if (!includeHidden && child.name.startsWith(".")) continue
            if (child.isDirectory) {
                if (recursive) {
                    collectFromDir(child, compiled, out)
                }
            } else if (child.isFile) {
                if (compiled.matches(child)) {
                    out[child.absolutePath] = child
                }
            }
        }
    }

    internal fun matchesBasicFilter(file: File, filter: BatchFileFilter): Boolean =
        CompiledBasicFilter(filter).matches(file)

    internal fun matchesExifConditions(meta: BatchFileMetadata, conditions: List<ExifCondition>): Boolean {
        if (conditions.isEmpty()) return true
        return conditions.all { cond ->
            val rawValue: String? = when (cond.field) {
                ExifField.MAKE -> meta.make.ifBlank { null }
                ExifField.MODEL -> meta.model.ifBlank { null }
                ExifField.LENS -> meta.lens.ifBlank { null }
                ExifField.DATE_TAKEN -> meta.captureDateMillis?.toString()
                ExifField.GPS -> if (meta.latitude != null && meta.longitude != null) "${meta.latitude},${meta.longitude}" else null
                ExifField.ISO -> meta.iso?.toString()
                ExifField.WIDTH -> meta.width.takeIf { it > 0 }?.toString()
                ExifField.HEIGHT -> meta.height.takeIf { it > 0 }?.toString()
                ExifField.ORIENTATION -> meta.orientation.takeIf { it > 0 }?.toString()
                ExifField.ARTIST -> meta.artist.ifBlank { null }
                ExifField.COPYRIGHT -> meta.copyright.ifBlank { null }
                ExifField.DESCRIPTION -> meta.description.ifBlank { null }
                ExifField.SOFTWARE -> meta.software.ifBlank { null }
                ExifField.HAS_THUMBNAIL -> if (meta.hasThumbnail) "true" else null
            }
            val target = cond.value.trim()
            when (cond.operator) {
                ExifConditionOperator.EXISTS -> !rawValue.isNullOrBlank()
                ExifConditionOperator.MISSING -> rawValue.isNullOrBlank()
                ExifConditionOperator.EQUALS -> rawValue != null && rawValue.equals(target, ignoreCase = true)
                ExifConditionOperator.NOT_EQUALS -> rawValue == null || !rawValue.equals(target, ignoreCase = true)
                ExifConditionOperator.CONTAINS -> rawValue != null && rawValue.contains(target, ignoreCase = true)
                ExifConditionOperator.NOT_CONTAINS -> rawValue == null || !rawValue.contains(target, ignoreCase = true)
                ExifConditionOperator.GREATER_THAN -> {
                    val a = rawValue?.toDoubleOrNull()
                    val b = target.toDoubleOrNull()
                    a != null && b != null && a > b
                }
                ExifConditionOperator.LESS_THAN -> {
                    val a = rawValue?.toDoubleOrNull()
                    val b = target.toDoubleOrNull()
                    a != null && b != null && a < b
                }
            }
        }
    }

    internal fun sortFiles(
        files: List<File>,
        order: BatchSortOrder,
        metaMap: Map<String, BatchFileMetadata>
    ): List<File> = when (order) {
        BatchSortOrder.NAME_ASC -> files.sortedBy { it.name.lowercase(Locale.ROOT) }
        BatchSortOrder.NAME_DESC -> files.sortedByDescending { it.name.lowercase(Locale.ROOT) }
        BatchSortOrder.EXIF_DATE_ASC -> files.sortedBy { metaMap[it.absolutePath]?.captureDateMillis ?: it.lastModified() }
        BatchSortOrder.EXIF_DATE_DESC -> files.sortedByDescending { metaMap[it.absolutePath]?.captureDateMillis ?: it.lastModified() }
        BatchSortOrder.MODIFIED_ASC -> files.sortedBy { it.lastModified() }
        BatchSortOrder.MODIFIED_DESC -> files.sortedByDescending { it.lastModified() }
        BatchSortOrder.SIZE_ASC -> files.sortedBy { it.length() }
        BatchSortOrder.SIZE_DESC -> files.sortedByDescending { it.length() }
    }
}

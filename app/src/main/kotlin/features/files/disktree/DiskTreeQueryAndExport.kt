package com.amresalehin.emre.files.disktree

import com.amresalehin.emre.files.explorer.FileOperationResult
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Sorting, wildcard/regex filtering, breadcrumbs, and WizTree CSV export for [DiskTreeEngine].
 */
internal object DiskTreeQueryAndExport {

    fun sortNodes(
        nodes: List<DiskTreeNode>,
        field: DiskTreeSortField,
        ascending: Boolean
    ): List<DiskTreeNode> {
        val comparator: Comparator<DiskTreeNode> = when (field) {
            DiskTreeSortField.SIZE -> compareBy<DiskTreeNode> { it.sizeBytes }
                .thenBy { it.name.lowercase(Locale.ROOT) }
            DiskTreeSortField.ALLOCATED -> compareBy<DiskTreeNode> { it.allocatedBytes }
                .thenBy { it.sizeBytes }
            DiskTreeSortField.FILES -> compareBy<DiskTreeNode> { it.totalItems }
                .thenBy { it.sizeBytes }
            DiskTreeSortField.MODIFIED -> compareBy<DiskTreeNode> { it.lastModifiedMillis }
                .thenBy { it.sizeBytes }
            DiskTreeSortField.NAME -> compareBy<DiskTreeNode> { it.name.lowercase(Locale.ROOT) }
        }
        return if (ascending) nodes.sortedWith(comparator) else nodes.sortedWith(comparator.reversed())
    }

    fun filterFiles(
        snapshot: DiskTreeSnapshot,
        query: String = "",
        useRegex: Boolean = false,
        extensionFilter: String? = null,
        minSizeBytes: Long = 0L,
        duplicatesOnly: Boolean = false,
        scopePath: String? = null
    ): List<DiskTreeNode> {
        val duplicatePaths: Set<String>? = if (duplicatesOnly) {
            snapshot.duplicateGroups.flatMap { it.files }.mapTo(HashSet()) { it.path }
        } else {
            null
        }
        val normalizedScope = scopePath?.let { DiskTreePathUtils.normalizePath(it) }?.takeIf { it != snapshot.rootPath }
        val trimmedQuery = query.trim()

        val matcher: ((DiskTreeNode) -> Boolean)? = if (trimmedQuery.isEmpty()) {
            null
        } else if (useRegex) {
            val regex = runCatching { Regex(trimmedQuery, RegexOption.IGNORE_CASE) }.getOrNull()
            if (regex != null) { node -> regex.containsMatchIn(node.name) || regex.containsMatchIn(node.path) }
            else { node -> node.name.contains(trimmedQuery, ignoreCase = true) }
        } else if (trimmedQuery.contains('*') || trimmedQuery.contains('?') || trimmedQuery.contains('|')) {
            val patterns = trimmedQuery.split('|')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { wildcardToRegex(it) }
            if (patterns.isEmpty()) null
            else { node -> patterns.any { it.matches(node.name) } }
        } else {
            { node ->
                node.name.contains(trimmedQuery, ignoreCase = true) ||
                    node.parentPath.contains(trimmedQuery, ignoreCase = true)
            }
        }

        val normalizedExt = extensionFilter?.lowercase(Locale.ROOT)?.trim()?.takeIf { it.isNotEmpty() }

        return snapshot.allFilesBySize.filter { node ->
            if (node.sizeBytes < minSizeBytes) return@filter false
            if (normalizedExt != null && node.extension != normalizedExt) return@filter false
            if (duplicatePaths != null && node.path !in duplicatePaths) return@filter false
            if (normalizedScope != null) {
                val inScope = node.path.length > normalizedScope.length &&
                    node.path.startsWith(normalizedScope) &&
                    node.path[normalizedScope.length] == '/'
                if (!inScope) return@filter false
            }
            matcher == null || matcher(node)
        }
    }

    fun wildcardToRegex(pattern: String): Regex {
        val sb = StringBuilder("^")
        for (ch in pattern) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                '.', '(', ')', '+', '[', ']', '^', '$', '\\', '{', '}' -> sb.append('\\').append(ch)
                else -> sb.append(ch)
            }
        }
        sb.append('$')
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    fun exportToCsv(
        snapshot: DiskTreeSnapshot,
        destinationDir: File,
        scopeNode: DiskTreeNode = snapshot.rootNode
    ): FileOperationResult {
        return try {
            if (!destinationDir.exists()) destinationDir.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val safeName = scopeNode.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "root" }
            val outFile = File(destinationDir, "tree_${safeName}_$stamp.csv")
            val modFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

            BufferedWriter(OutputStreamWriter(FileOutputStream(outFile), Charsets.UTF_8), 32 * 1024).use { writer ->
                writer.write("File Name,Size,Allocated,Modified,Attributes,Files,Folders\n")

                fun writeNode(node: DiskTreeNode) {
                    val escapedPath = csvEscape(if (node.isDirectory) "${node.path}/" else node.path)
                    val modified = if (node.lastModifiedMillis > 0L) {
                        modFormatter.format(Date(node.lastModifiedMillis))
                    } else {
                        ""
                    }
                    val attrs = if (node.isDirectory) "D" else "F"
                    writer.write(
                        "$escapedPath,${node.sizeBytes},${node.allocatedBytes},$modified,$attrs,${node.fileCount},${node.folderCount}\n"
                    )
                    for (child in node.children) {
                        writeNode(child)
                    }
                }

                writeNode(scopeNode)
            }

            FileOperationResult(
                successCount = 1,
                failureCount = 0,
                message = "Exported CSV to ${outFile.name}",
                affectedPaths = listOf(outFile.absolutePath)
            )
        } catch (t: Throwable) {
            FileOperationResult(
                successCount = 0,
                failureCount = 1,
                message = "CSV export failed: ${t.message ?: "Unknown error"}"
            )
        }
    }

    private fun csvEscape(value: String): String {
        return if (value.contains(',') || value.contains('"') || value.contains('\n')) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
    }

    fun breadcrumbsFor(snapshot: DiskTreeSnapshot, targetPath: String): List<DiskTreeNode> {
        val normalized = DiskTreePathUtils.normalizePath(targetPath)
        val chain = ArrayList<DiskTreeNode>()
        var cursor = snapshot.nodeByPath[normalized] ?: snapshot.rootNode
        chain.add(cursor)
        var guard = 0
        while (cursor.path != snapshot.rootPath && guard < 64) {
            val parent = snapshot.nodeByPath[cursor.parentPath] ?: break
            chain.add(parent)
            cursor = parent
            guard++
        }
        chain.reverse()
        return chain
    }
}

package com.amresalehin.emregallery.files.duplicates

import java.util.Locale
import com.amresalehin.emregallery.files.explorer.DuplicateGroup
import com.amresalehin.emregallery.files.explorer.FileEntry
import com.amresalehin.emregallery.files.disktree.*

/** Group sorting, Krokiet selection rules, wildcard path filters, and selection inversion. */
internal object DuplicateSelectionAndSorting {

    fun sortGroups(
        groups: List<DuplicateGroup>,
        sortOption: DuplicateSortOption
    ): List<DuplicateGroup> = when (sortOption) {
        DuplicateSortOption.RECLAIMABLE_DESC -> groups.sortedWith(
            compareByDescending<DuplicateGroup> { it.reclaimableBytes }
                .thenByDescending { it.sizeBytes }
        )
        DuplicateSortOption.SIZE_DESC -> groups.sortedWith(
            compareByDescending<DuplicateGroup> { it.sizeBytes }
                .thenByDescending { it.files.size }
        )
        DuplicateSortOption.COUNT_DESC -> groups.sortedWith(
            compareByDescending<DuplicateGroup> { it.files.size }
                .thenByDescending { it.reclaimableBytes }
        )
        DuplicateSortOption.NAME_ASC -> groups.sortedBy {
            it.files.firstOrNull()?.name?.lowercase(Locale.ROOT).orEmpty()
        }
        DuplicateSortOption.NEWEST_DESC -> groups.sortedByDescending { group ->
            group.files.maxOfOrNull { it.lastModifiedMillis } ?: 0L
        }
        DuplicateSortOption.OLDEST_ASC -> groups.sortedBy { group ->
            group.files.minOfOrNull { it.lastModifiedMillis } ?: Long.MAX_VALUE
        }
    }

    fun applySelectionRule(
        groups: List<DuplicateGroup>,
        rule: DuplicateSelectionRule
    ): Set<String> {
        val selected = LinkedHashSet<String>()
        for (group in groups) {
            if (group.files.size < 2) continue
            if (group.referencePaths.isNotEmpty()) {
                group.files.forEach { entry ->
                    if (entry.path !in group.referencePaths) selected += entry.path
                }
                continue
            }

            val keeper = when (rule) {
                DuplicateSelectionRule.KEEP_OLDEST -> group.files.minWithOrNull(
                    compareBy<FileEntry> { it.lastModifiedMillis }.thenBy { it.path.length }
                )
                DuplicateSelectionRule.KEEP_NEWEST -> group.files.maxWithOrNull(
                    compareBy<FileEntry> { it.lastModifiedMillis }.thenByDescending { -it.path.length }
                )
                DuplicateSelectionRule.KEEP_SHORTEST_PATH -> group.files.minWithOrNull(
                    compareBy<FileEntry> { it.path.length }.thenBy { it.lastModifiedMillis }
                )
                DuplicateSelectionRule.KEEP_LONGEST_PATH -> group.files.maxWithOrNull(
                    compareBy<FileEntry> { it.path.length }.thenBy { -it.lastModifiedMillis }
                )
                DuplicateSelectionRule.KEEP_SHORTEST_NAME -> group.files.minWithOrNull(
                    compareBy<FileEntry> { it.name.length }.thenBy { it.path.length }
                )
                DuplicateSelectionRule.KEEP_LARGEST -> group.files.maxWithOrNull(
                    compareBy<FileEntry> { it.sizeBytes }.thenBy { -it.path.length }
                )
                DuplicateSelectionRule.KEEP_SMALLEST -> group.files.minWithOrNull(
                    compareBy<FileEntry> { it.sizeBytes }.thenBy { it.path.length }
                )
            }

            group.files.forEach { entry ->
                if (entry.path != keeper?.path) selected += entry.path
            }
        }
        return selected
    }

    fun selectByPathFilter(
        groups: List<DuplicateGroup>,
        query: String,
        useRegex: Boolean = false,
        protectAtLeastOnePerGroup: Boolean = true
    ): Set<String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptySet()

        val regex = if (useRegex) {
            runCatching { Regex(trimmed, RegexOption.IGNORE_CASE) }.getOrNull() ?: return emptySet()
        } else if (trimmed.contains('*') || trimmed.contains('?')) {
            DuplicateFinderConstants.wildcardToRegex(trimmed)
        } else {
            null
        }

        fun matches(path: String): Boolean = when {
            regex != null -> regex.containsMatchIn(path)
            else -> path.contains(trimmed, ignoreCase = true)
        }

        val selected = LinkedHashSet<String>()
        for (group in groups) {
            val matching = group.files.filter { it.path !in group.referencePaths && matches(it.path) }
            if (matching.isEmpty()) continue
            val hasUnmatchedOrRef = group.files.size > matching.size
            if (!protectAtLeastOnePerGroup || hasUnmatchedOrRef) {
                matching.forEach { selected += it.path }
            } else {
                matching.drop(1).forEach { selected += it.path }
            }
        }
        return selected
    }

    fun selectFlatByPathFilter(
        items: List<CleanupFlatItem>,
        query: String,
        useRegex: Boolean = false
    ): Set<String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptySet()
        val regex = if (useRegex) {
            runCatching { Regex(trimmed, RegexOption.IGNORE_CASE) }.getOrNull() ?: return emptySet()
        } else if (trimmed.contains('*') || trimmed.contains('?')) {
            DuplicateFinderConstants.wildcardToRegex(trimmed)
        } else {
            null
        }
        return items.asSequence()
            .filterNot { it.isReference }
            .map { it.entry.path }
            .filter { path ->
                if (regex != null) regex.containsMatchIn(path) else path.contains(trimmed, ignoreCase = true)
            }
            .toSet()
    }

    fun invertSelection(
        groups: List<DuplicateGroup>,
        currentSelected: Set<String>
    ): Set<String> {
        val inverted = LinkedHashSet<String>()
        for (group in groups) {
            val candidates = group.files.filter { it.path !in group.referencePaths }
            val newlySelected = candidates.filter { it.path !in currentSelected }
            if (group.referencePaths.isEmpty() && newlySelected.size == group.files.size) {
                newlySelected.drop(1).forEach { inverted += it.path }
            } else {
                newlySelected.forEach { inverted += it.path }
            }
        }
        return inverted
    }
}

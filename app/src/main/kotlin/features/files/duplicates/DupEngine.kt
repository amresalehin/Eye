package com.amresalehin.emregallery.files.duplicates

import android.content.Context
import java.io.File
import java.util.Locale
import com.amresalehin.emregallery.files.explorer.DuplicateGroup
import com.amresalehin.emregallery.files.explorer.FileExplorerEngine
import com.amresalehin.emregallery.files.explorer.FileOperationResult
import com.amresalehin.emregallery.files.converter.*
import com.amresalehin.emregallery.files.disktree.*

object DuplicateFinderEngine {

    fun clearPersistentCache(context: Context?) = DuplicateHashCacheManager.clearPersistentCache(context = context)

    suspend fun scan(
        context: Context?,
        config: DuplicateScanConfig,
        onProgress: (DuplicateScanProgress) -> Unit = {}
    ): DuplicateScanSummary {
        val startMs = System.currentTimeMillis()
        val db = if (config.usePersistentCache) DuplicateHashCacheManager.getCacheDb(context) else null
        val workers = FastHashPrimitives.workerCount()

        onProgress(DuplicateScanProgress(phase = DuplicateScanPhase.WALKING))
        val candidates = DuplicateCandidateScanner.collectCandidates(config, onProgress)
        if (candidates.isEmpty()) {
            onProgress(DuplicateScanProgress(phase = DuplicateScanPhase.DONE))
            return DuplicateScanSummary(
                mode = config.mode,
                groups = emptyList(),
                flatItems = emptyList(),
                totalScannedFiles = 0,
                totalDuplicateFiles = 0,
                totalReclaimableBytes = 0L,
                elapsedMillis = (System.currentTimeMillis() - startMs).coerceAtLeast(0L),
                workerThreads = workers
            )
        }

        var cacheHits = 0
        var prehashEliminated = 0
        var rawGroups: List<DuplicateGroup> = emptyList()
        var flatItems: List<KrokietFlatItem> = emptyList()

        when (config.mode) {
            KrokietScanMode.DUPLICATES -> {
                when (config.checkMethod) {
                    DuplicateCheckMethod.HASH -> {
                        val (groups, hits, eliminated) = DuplicateCandidateScanner.findHashDuplicatesParallel(
                            candidates = candidates,
                            algorithm = config.hashAlgorithm,
                            db = db,
                            onProgress = onProgress
                        )
                        rawGroups = groups
                        cacheHits = hits
                        prehashEliminated = eliminated
                    }
                    DuplicateCheckMethod.NAME -> {
                        rawGroups = DuplicateCandidateScanner.findByKey(
                            candidates = candidates,
                            matchLabel = if (config.caseSensitiveName) "Same name (case)" else "Same name",
                            keySelector = {
                                val name = it.file.name
                                if (config.caseSensitiveName) name else name.lowercase(Locale.ROOT)
                            }
                        )
                    }
                    DuplicateCheckMethod.SIZE -> {
                        rawGroups = DuplicateCandidateScanner.findByKey(
                            candidates = candidates,
                            matchLabel = "Same size",
                            keySelector = { it.sizeBytes.toString() }
                        )
                    }
                    DuplicateCheckMethod.SIZE_AND_NAME -> {
                        rawGroups = DuplicateCandidateScanner.findByKey(
                            candidates = candidates,
                            matchLabel = "Same size & name",
                            keySelector = {
                                val name = if (config.caseSensitiveName) it.file.name else it.file.name.lowercase(Locale.ROOT)
                                "${it.sizeBytes}|$name"
                            }
                        )
                    }
                }
            }
            KrokietScanMode.SIMILAR_IMAGES -> {
                val (groups, hits) = DuplicateMediaAnalyzers.findSimilarImagesParallel(
                    candidates = candidates,
                    algorithm = config.imageHashAlgorithm,
                    preset = config.imageSimilarityPreset,
                    db = db,
                    onProgress = onProgress
                )
                rawGroups = groups
                cacheHits = hits
            }
            KrokietScanMode.SIMILAR_VIDEOS -> {
                val (groups, hits) = DuplicateMediaAnalyzers.findSimilarVideosParallel(
                    candidates = candidates,
                    preset = config.imageSimilarityPreset,
                    db = db,
                    onProgress = onProgress
                )
                rawGroups = groups
                cacheHits = hits
            }
            KrokietScanMode.SAME_MUSIC -> {
                rawGroups = DuplicateMediaAnalyzers.findSameMusicParallel(candidates, onProgress)
            }
            KrokietScanMode.BIG_FILES -> {
                flatItems = candidates
                    .sortedByDescending { it.sizeBytes }
                    .take(config.bigFilesLimit.coerceIn(10, 1000))
                    .map { cand ->
                        val entry = FileExplorerEngine.toFileEntry(cand.file, computeChildCount = false)
                        KrokietFlatItem(
                            entry = entry,
                            badge = entry.extension.uppercase(Locale.ROOT).ifBlank { "FILE" },
                            detail = File(entry.path).parent ?: entry.path,
                            isReference = cand.isReference
                        )
                    }
            }
            KrokietScanMode.EMPTY_FILES -> {
                flatItems = candidates
                    .filter { it.sizeBytes == 0L }
                    .sortedBy { it.file.path.lowercase(Locale.ROOT) }
                    .map { cand ->
                        val entry = FileExplorerEngine.toFileEntry(cand.file, computeChildCount = false)
                        KrokietFlatItem(
                            entry = entry,
                            badge = "0 B",
                            detail = File(entry.path).parent ?: entry.path,
                            isReference = cand.isReference
                        )
                    }
            }
            KrokietScanMode.TEMPORARY_FILES -> {
                flatItems = candidates
                    .filter { DuplicateFinderConstants.isTemporaryFile(it.file.name) }
                    .sortedByDescending { it.sizeBytes }
                    .map { cand ->
                        val entry = FileExplorerEngine.toFileEntry(cand.file, computeChildCount = false)
                        KrokietFlatItem(
                            entry = entry,
                            badge = "TEMP",
                            detail = File(entry.path).parent ?: entry.path,
                            isReference = cand.isReference
                        )
                    }
            }
            KrokietScanMode.BAD_EXTENSIONS -> {
                flatItems = DuplicateMediaAnalyzers.findBadExtensionsParallel(candidates, onProgress)
            }
            KrokietScanMode.BROKEN_FILES -> {
                flatItems = DuplicateMediaAnalyzers.findBrokenFilesParallel(candidates, onProgress)
            }
        }

        val filteredGroups = if (config.onlyGroupsWithReference && config.referenceDirectories.isNotEmpty()) {
            rawGroups.filter { group ->
                group.referencePaths.isNotEmpty() && group.files.any { it.path !in group.referencePaths }
            }
        } else {
            rawGroups
        }

        val sortedGroups = DuplicateSelectionAndSorting.sortGroups(filteredGroups, DuplicateSortOption.RECLAIMABLE_DESC)
        val totalDuplicateFiles = if (config.mode.isGrouped) {
            sortedGroups.sumOf { (it.files.size - 1).coerceAtLeast(0) }
        } else {
            flatItems.size
        }
        val totalReclaimable = if (config.mode.isGrouped) {
            sortedGroups.sumOf { it.reclaimableBytes }
        } else {
            flatItems.filterNot { it.isReference }.sumOf { it.entry.sizeBytes }
        }

        onProgress(
            DuplicateScanProgress(
                phase = DuplicateScanPhase.DONE,
                scannedFiles = candidates.size,
                processedCandidates = candidates.size,
                totalCandidates = candidates.size
            )
        )

        return DuplicateScanSummary(
            mode = config.mode,
            groups = sortedGroups,
            flatItems = flatItems,
            totalScannedFiles = candidates.size,
            totalDuplicateFiles = totalDuplicateFiles,
            totalReclaimableBytes = totalReclaimable,
            elapsedMillis = (System.currentTimeMillis() - startMs).coerceAtLeast(0L),
            cacheHits = cacheHits,
            prehashEliminated = prehashEliminated,
            workerThreads = workers
        )
    }


    // Sorting & selection rules

    fun sortGroups(
        groups: List<DuplicateGroup>,
        sortOption: DuplicateSortOption
    ): List<DuplicateGroup> = DuplicateSelectionAndSorting.sortGroups(groups = groups, sortOption = sortOption)

    fun applySelectionRule(
        groups: List<DuplicateGroup>,
        rule: DuplicateSelectionRule
    ): Set<String> = DuplicateSelectionAndSorting.applySelectionRule(groups = groups, rule = rule)

    fun selectByPathFilter(
        groups: List<DuplicateGroup>,
        query: String,
        useRegex: Boolean = false,
        protectAtLeastOnePerGroup: Boolean = true
    ): Set<String> = DuplicateSelectionAndSorting.selectByPathFilter(groups = groups, query = query, useRegex = useRegex, protectAtLeastOnePerGroup = protectAtLeastOnePerGroup)

    fun selectFlatByPathFilter(
        items: List<KrokietFlatItem>,
        query: String,
        useRegex: Boolean = false
    ): Set<String> = DuplicateSelectionAndSorting.selectFlatByPathFilter(items = items, query = query, useRegex = useRegex)

    fun invertSelection(
        groups: List<DuplicateGroup>,
        currentSelected: Set<String>
    ): Set<String> = DuplicateSelectionAndSorting.invertSelection(groups = groups, currentSelected = currentSelected)


    // File actions & report export

    fun fixBadExtensions(
        items: List<KrokietFlatItem>,
        selectedPaths: Set<String>
    ): FileOperationResult = DuplicateActionsAndExport.fixBadExtensions(items = items, selectedPaths = selectedPaths)

    fun moveDuplicatesToFolder(
        paths: List<String>,
        destinationDirPath: String
    ): FileOperationResult = DuplicateActionsAndExport.moveDuplicatesToFolder(paths = paths, destinationDirPath = destinationDirPath)

    fun replaceWithHardlinks(
        groups: List<DuplicateGroup>,
        selectedPaths: Set<String>
    ): FileOperationResult = DuplicateActionsAndExport.replaceWithHardlinks(groups = groups, selectedPaths = selectedPaths)

    fun exportReport(
        summary: DuplicateScanSummary,
        destinationDirPath: String,
        asJson: Boolean
    ): Result<File> = DuplicateActionsAndExport.exportReport(summary = summary, destinationDirPath = destinationDirPath, asJson = asJson)
}

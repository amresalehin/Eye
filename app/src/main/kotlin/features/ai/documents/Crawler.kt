package com.amresalehin.emre.ai.documents

import android.content.Context
import java.io.File
import com.amresalehin.emre.ai.agent.*
import com.amresalehin.emre.notes.*

/**
 * Incremental filesystem crawler & hybrid search fusion engine,
 * hardened for mobile Android storage and SQLite Int8 vector constraints:
 *
 * - Default noisy-directory exclusion list (`.git`, `.ts`, `node_modules`, `build`, `cache`, etc.)
 *   plus user-configured exclusions from [KnowledgeIndexingSettings]
 * - Fast-path `mtime + size` short-circuit before hashing/re-embedding
 * - Configurable per-file size cap, chunk cap, and file-extension allowlist
 * - Reciprocal Rank Fusion (RRF, `k = 60`) merging lexical FTS hits and semantic Int8 vector hits
 */
object UnifiedKnowledgeIndexer {

    const val MAX_FILE_SIZE_BYTES = UnifiedKnowledgePolicy.MAX_FILE_SIZE_BYTES
    const val MAX_CHUNKS_PER_FILE = UnifiedKnowledgePolicy.MAX_CHUNKS_PER_FILE
    const val DEFAULT_RRF_K = UnifiedKnowledgePolicy.DEFAULT_RRF_K
    private const val SEARCH_HEAD_BYTES = UnifiedKnowledgePolicy.SEARCH_HEAD_BYTES

    val DEFAULT_IGNORED_DIRECTORIES: Set<String> = UnifiedKnowledgePolicy.DEFAULT_IGNORED_DIRECTORIES
    val INDEXABLE_EXTENSIONS: Set<String> = UnifiedKnowledgePolicy.INDEXABLE_EXTENSIONS

    enum class FileIndexOutcome {
        INDEXED,
        SKIPPED_UNCHANGED,
        FAILED
    }

    // Eligibility, path checks & fingerprint cache

    internal fun readHeadUtf8(file: File, maxBytes: Int = SEARCH_HEAD_BYTES): String = UnifiedKnowledgePolicy.readHeadUtf8(file = file, maxBytes = maxBytes)

    fun isIgnoredDirectoryName(
        name: String,
        ignoredDirectories: Set<String> = DEFAULT_IGNORED_DIRECTORIES
    ): Boolean = UnifiedKnowledgePolicy.isIgnoredDirectoryName(name = name, ignoredDirectories = ignoredDirectories)

    fun isPathInsideRoot(candidatePath: String, rootPath: String): Boolean = UnifiedKnowledgePolicy.isPathInsideRoot(candidatePath = candidatePath, rootPath = rootPath)

    fun evaluateFileForIndexing(
        file: File,
        cachedFingerprint: String? = null,
        allowedExtensions: Set<String> = INDEXABLE_EXTENSIONS,
        maxFileSizeBytes: Long = MAX_FILE_SIZE_BYTES
    ): FileIndexSkipDecision = UnifiedKnowledgePolicy.evaluateFileForIndexing(file = file, cachedFingerprint = cachedFingerprint, allowedExtensions = allowedExtensions, maxFileSizeBytes = maxFileSizeBytes)

    fun fastFingerprint(file: File): String = UnifiedKnowledgePolicy.fastFingerprint(file = file)

    fun clearFastFingerprintCache() = UnifiedKnowledgePolicy.clearFastFingerprintCache()


    // File, directory & multi-root indexing

    fun indexSingleFileAsync(
        context: Context,
        file: File,
        isVaultRoot: Boolean? = null
    ) = UnifiedKnowledgeFileIndexer.indexSingleFileAsync(context = context, file = file, isVaultRoot = isVaultRoot)

    suspend fun indexDirectoryIntoKnowledgeStore(
        context: Context,
        rootDir: File,
        isVaultRoot: Boolean = false,
        maxFilesPerPass: Int? = null,
        rescanAll: Boolean = false,
        beforeEachFile: (suspend () -> Unit)? = null,
        onFileEvaluated: (suspend (fileName: String, indexedSoFar: Int) -> Unit)? = null,
        onFileOutcome: (suspend (fileName: String, indexedSoFar: Int, failed: Boolean) -> Unit)? = null,
        seenPaths: MutableSet<String>? = null
    ): Int = UnifiedKnowledgeFileIndexer.indexDirectoryIntoKnowledgeStore(context = context, rootDir = rootDir, isVaultRoot = isVaultRoot, maxFilesPerPass = maxFilesPerPass, rescanAll = rescanAll, beforeEachFile = beforeEachFile, onFileEvaluated = onFileEvaluated, onFileOutcome = onFileOutcome, seenPaths = seenPaths)

    suspend fun indexSingleFile(
        context: Context,
        file: File,
        isVaultRoot: Boolean? = null,
        forceAudioTranscription: Boolean = false,
        rescanAll: Boolean = false
    ): Boolean = UnifiedKnowledgeFileIndexer.indexSingleFile(context = context, file = file, isVaultRoot = isVaultRoot, forceAudioTranscription = forceAudioTranscription, rescanAll = rescanAll)

    suspend fun indexSingleFileOutcome(
        context: Context,
        file: File,
        isVaultRoot: Boolean? = null,
        forceAudioTranscription: Boolean = false,
        rescanAll: Boolean = false
    ): FileIndexOutcome = UnifiedKnowledgeFileIndexer.indexSingleFileOutcome(context = context, file = file, isVaultRoot = isVaultRoot, forceAudioTranscription = forceAudioTranscription, rescanAll = rescanAll)

    suspend fun indexAllKnowledgeRoots(
        context: Context,
        maxFilesPerRoot: Int? = null,
        rescanAll: Boolean = false,
        precomputedTotalFiles: Int? = null,
        initialCompletedFiles: Int = 0,
        beforeEachFile: (suspend () -> Unit)? = null,
        onProgress: (suspend (processed: Int, total: Int, currentName: String) -> Unit)? = null,
        onProgressWithFailures: (suspend (processed: Int, total: Int, failed: Int, currentName: String) -> Unit)? = null
    ): Int = UnifiedKnowledgeFileIndexer.indexAllKnowledgeRoots(context = context, maxFilesPerRoot = maxFilesPerRoot, rescanAll = rescanAll, precomputedTotalFiles = precomputedTotalFiles, initialCompletedFiles = initialCompletedFiles, beforeEachFile = beforeEachFile, onProgress = onProgress, onProgressWithFailures = onProgressWithFailures)


    // Maintenance, pruning & file counting

    fun clearKnowledgeIndex(
        context: Context,
        modelId: String? = null
    ): Int = UnifiedKnowledgeMaintenance.clearKnowledgeIndex(context = context, modelId = modelId)

    fun pruneStaleDocuments(
        context: Context,
        modelId: String? = null
    ): Int = UnifiedKnowledgeMaintenance.pruneStaleDocuments(context = context, modelId = modelId)

    fun countVaultNotes(context: Context): Int = UnifiedKnowledgeMaintenance.countVaultNotes(context = context)

    fun invalidateCountCache() = UnifiedKnowledgeMaintenance.invalidateCountCache()

    fun countAllKnowledgeFiles(context: Context, forceRefresh: Boolean = false): Int = UnifiedKnowledgeMaintenance.countAllKnowledgeFiles(context = context, forceRefresh = forceRefresh)


    // Hybrid search & RRF fusion

    fun fuseLexicalAndSemantic(
        lexicalRanked: List<UnifiedKnowledgeHit>,
        semanticRanked: List<UnifiedKnowledgeHit>,
        k: Float = DEFAULT_RRF_K,
        lexicalWeight: Float = 1.0f,
        semanticWeight: Float = 1.0f,
        limit: Int = 500
    ): List<UnifiedKnowledgeHit> = UnifiedKnowledgeSearchEngine.fuseLexicalAndSemantic(lexicalRanked = lexicalRanked, semanticRanked = semanticRanked, k = k, lexicalWeight = lexicalWeight, semanticWeight = semanticWeight, limit = limit)

    fun searchVaultAndIndexedDocs(
        context: Context,
        query: String,
        limit: Int = 200
    ): List<UnifiedKnowledgeHit> = UnifiedKnowledgeSearchEngine.searchVaultAndIndexedDocs(context = context, query = query, limit = limit)
}

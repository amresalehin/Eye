package com.amresalehin.emregallery.pkm.vault

import android.content.Context
import com.amresalehin.emregallery.files.explorer.FileContentSearchEngine
import com.amresalehin.emregallery.files.explorer.FileEntry
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeDocumentBuilder
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.intelligence.speech.SpeechToTextEngine
import com.amresalehin.emregallery.intelligence.speech.SpeechToTextSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emregallery.intelligence.graph.KnowledgeGraphExtractor
import com.amresalehin.emregallery.intelligence.research.EmreKhojContentChunker
import com.amresalehin.emregallery.intelligence.research.EmreKhojQueryFilters
import com.amresalehin.emregallery.intelligence.research.EmreKhojReranker

data class UnifiedKnowledgeHit(
    val uri: String,
    val kind: KnowledgeKind,
    val title: String,
    val snippet: String,
    val fusedScore: Float,
    val lexicalRank: Int? = null,
    val semanticRank: Int? = null,
    val tags: List<String> = emptyList()
)

data class FileIndexSkipDecision(
    val shouldIndex: Boolean,
    val reason: String
)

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

    const val MAX_FILE_SIZE_BYTES = 15L * 1024L * 1024L
    const val MAX_CHUNKS_PER_FILE = KnowledgeIndexingSettings.MAX_CHUNKS_PER_FILE
    const val DEFAULT_RRF_K = 60f

    private const val MAX_SEARCH_DIRS = Int.MAX_VALUE
    private const val MAX_SEARCH_DEPTH = Int.MAX_VALUE
    private const val MAX_SEARCH_FILES = Int.MAX_VALUE
    private const val SEARCH_HEAD_BYTES = 2 * 1024 * 1024
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val asyncIndexScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fastFingerprintCache = ConcurrentHashMap<String, String>()

    internal fun readHeadUtf8(file: File, maxBytes: Int = SEARCH_HEAD_BYTES): String {
        if (!file.exists() || !file.isFile) return ""
        val len = file.length()
        if (len <= 0L) return ""
        return runCatching {
            if (len <= maxBytes) {
                file.readText(Charsets.UTF_8)
            } else {
                file.inputStream().use { input ->
                    val buf = ByteArray(maxBytes)
                    var offset = 0
                    while (offset < maxBytes) {
                        val n = input.read(buf, offset, maxBytes - offset)
                        if (n <= 0) break
                        offset += n
                    }
                    if (offset > 0) String(buf, 0, offset, Charsets.UTF_8) else ""
                }
            }
        }.getOrDefault("")
    }

    fun indexSingleFileAsync(
        context: Context,
        file: File,
        isVaultRoot: Boolean? = null
    ) {
        val appCtx = context.applicationContext
        asyncIndexScope.launch {
            runCatching { indexSingleFile(appCtx, file, isVaultRoot) }
        }
    }

    val DEFAULT_IGNORED_DIRECTORIES: Set<String> = setOf(
        ".git", ".hg", ".svn", ".ts", ".gradle", ".idea", ".cache", ".venv",
        "node_modules", "build", "dist", "out", "target", "__pycache__",
        "thumbnails", ".thumbnails", "cache", "code_cache", "app_webview",
        "android", "lost.dir", ".android_secure", ".miui", ".recycle"
    )

    val INDEXABLE_EXTENSIONS: Set<String> = setOf(
        "md", "markdown", "txt", "log", "pdf", "docx", "docm", "xlsx", "xlsm", "pptx", "pptm",
        "odt", "ods", "odp", "epub", "rtf", "csv", "tsv",
        "json", "yaml", "yml", "xml", "html", "htm", "xhtml", "org",
        "tex", "bib", "srt", "vtt", "ini", "toml", "conf", "ics", "vcf",
        "kt", "java", "py", "js", "ts", "tsx", "c", "cpp", "h", "rs", "go", "sql", "sh"
    ) + SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS

    fun isIgnoredDirectoryName(
        name: String,
        ignoredDirectories: Set<String> = DEFAULT_IGNORED_DIRECTORIES
    ): Boolean {
        val lower = name.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return false
        return lower in ignoredDirectories || lower.startsWith(".trash")
    }

    /**
     * Exact directory containment check (fixes prefix false-matches like `/docs` matching `/docs_archive`).
     */
    fun isPathInsideRoot(candidatePath: String, rootPath: String): Boolean {
        val normCandidate = candidatePath.replace('\\', '/').trimEnd('/')
        val normRoot = rootPath.replace('\\', '/').trimEnd('/')
        if (normRoot.isEmpty()) return false
        return normCandidate == normRoot || normCandidate.startsWith("$normRoot/")
    }

    fun evaluateFileForIndexing(
        file: File,
        cachedFingerprint: String? = null,
        allowedExtensions: Set<String> = INDEXABLE_EXTENSIONS,
        maxFileSizeBytes: Long = MAX_FILE_SIZE_BYTES
    ): FileIndexSkipDecision {
        if (!file.exists() || !file.isFile) {
            return FileIndexSkipDecision(false, "missing")
        }
        val ext = TagSpacesSidecarCodec.extractFileExtension(file.name)
        if (ext !in allowedExtensions) {
            return FileIndexSkipDecision(false, "unsupported_extension")
        }
        val size = file.length()
        if (size <= 0L) return FileIndexSkipDecision(false, "empty")
        if (size > maxFileSizeBytes) return FileIndexSkipDecision(false, "exceeds_size_cap")

        val fingerprint = fastFingerprint(file)
        if (cachedFingerprint != null && cachedFingerprint == fingerprint) {
            return FileIndexSkipDecision(false, "unchanged_mtime_size")
        }
        return FileIndexSkipDecision(true, "ready")
    }

    enum class FileIndexOutcome {
        INDEXED,
        SKIPPED_UNCHANGED,
        FAILED
    }

    fun fastFingerprint(file: File): String = "${file.length()}:${file.lastModified()}"

    fun clearFastFingerprintCache() {
        fastFingerprintCache.clear()
    }

    /**
     * Walks [rootDir] incrementally (pruning noisy/hidden folders) and indexes text/documents
     * plus `.ts/` sidecar metadata into [MediaKnowledgeStore] using typed `note://` / `file://` URIs.
     */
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
    ): Int {
        if (!rootDir.exists() || !rootDir.isDirectory) return 0
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val effectiveMaxFiles = maxFilesPerPass ?: tuning.maxFilesPerPass
        val effectiveIgnored = tuning.effectiveIgnoredDirectories
        val effectiveExtensions = tuning.effectiveExtensions
        val maxFileSizeBytes = tuning.maxFileSizeBytes
        val maxChunksPerFile = tuning.maxChunksPerFile

        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val existingHashes = knowledgeStore.getIndexedHashes(profile.knowledgeModelId)
        val existingFingerprints = if (rescanAll) {
            emptyMap()
        } else {
            runCatching { knowledgeStore.getIndexedFingerprints(profile.knowledgeModelId) }.getOrDefault(emptyMap())
        }
        val failedHashes = if (rescanAll) {
            emptyMap()
        } else {
            runCatching { knowledgeStore.getFailedHashes(profile.knowledgeModelId) }.getOrDefault(emptyMap())
        }
        val parentTagCache = HashMap<String, List<String>>()
        val visitedDirs = HashSet<String>()

        var indexed = 0
        val stack = ArrayDeque<File>()
        stack.add(rootDir)

        while (stack.isNotEmpty() && indexed < effectiveMaxFiles) {
            val current = stack.removeFirst()
            val canonicalDir = runCatching { current.canonicalPath }.getOrDefault(current.absolutePath)
            if (!visitedDirs.add(canonicalDir)) continue
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (indexed >= effectiveMaxFiles) break
                if (child.isDirectory) {
                    if (!isIgnoredDirectoryName(child.name, effectiveIgnored)) {
                        stack.add(child)
                    }
                    continue
                }
                val ext = TagSpacesSidecarCodec.extractFileExtension(child.name)
                if (ext !in effectiveExtensions || child.length() !in 1L..maxFileSizeBytes) {
                    continue
                }
                if (seenPaths != null && !seenPaths.add(child.absolutePath)) {
                    continue
                }
                currentCoroutineContext().ensureActive()
                beforeEachFile?.invoke()
                val outcome = indexFileInternal(
                    appCtx = appCtx,
                    file = child,
                    isVaultRoot = isVaultRoot,
                    profile = profile,
                    knowledgeStore = knowledgeStore,
                    existingHashLookup = { uri -> existingHashes[uri] },
                    existingFingerprintLookup = { uri -> existingFingerprints[uri] },
                    failedHashLookup = { uri -> failedHashes[uri] },
                    parentTagCache = parentTagCache,
                    effectiveExtensions = effectiveExtensions,
                    maxFileSizeBytes = maxFileSizeBytes,
                    maxChunksPerFile = maxChunksPerFile,
                    chunkWordLimitOverride = tuning.chunkWordLimit,
                    chunkWordOverlapOverride = tuning.chunkWordOverlap,
                    rescanAll = rescanAll
                )
                if (outcome == FileIndexOutcome.INDEXED) indexed++
                onFileEvaluated?.invoke(child.name, indexed)
                onFileOutcome?.invoke(child.name, indexed, outcome == FileIndexOutcome.FAILED)
            }
        }
        return indexed
    }

    /**
     * Incrementally indexes a single file right after save, clip, or FileObserver edit.
     * Automatically falls back to on-device scanned-PDF OCR when a PDF has no embedded text,
     * and merges parent folder `.ts/tsm.json` tags into the indexed document.
     */
    suspend fun indexSingleFile(
        context: Context,
        file: File,
        isVaultRoot: Boolean? = null,
        forceAudioTranscription: Boolean = false,
        rescanAll: Boolean = false
    ): Boolean = indexSingleFileOutcome(
        context = context,
        file = file,
        isVaultRoot = isVaultRoot,
        forceAudioTranscription = forceAudioTranscription,
        rescanAll = rescanAll
    ) == FileIndexOutcome.INDEXED

    suspend fun indexSingleFileOutcome(
        context: Context,
        file: File,
        isVaultRoot: Boolean? = null,
        forceAudioTranscription: Boolean = false,
        rescanAll: Boolean = false
    ): FileIndexOutcome {
        if (!file.exists() || !file.isFile) return FileIndexOutcome.SKIPPED_UNCHANGED
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val resolvedIsVault = isVaultRoot ?: isPathInsideRoot(
            file.absolutePath,
            KnowledgeVaultManager.resolveVaultRoot(appCtx).absolutePath
        )
        val effectiveExts = if (forceAudioTranscription) {
            tuning.effectiveExtensions + SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS
        } else {
            tuning.effectiveExtensions
        }
        val effectiveMaxBytes = if (forceAudioTranscription) {
            maxOf(tuning.maxFileSizeBytes, 512L * 1024L * 1024L)
        } else {
            tuning.maxFileSizeBytes
        }
        return indexFileInternal(
            appCtx = appCtx,
            file = file,
            isVaultRoot = resolvedIsVault,
            profile = profile,
            knowledgeStore = knowledgeStore,
            existingHashLookup = { uri -> knowledgeStore.getIndexedHash(uri, profile.knowledgeModelId) },
            existingFingerprintLookup = { null },
            failedHashLookup = { uri -> knowledgeStore.getFailedHash(uri, profile.knowledgeModelId) },
            parentTagCache = null,
            effectiveExtensions = effectiveExts,
            maxFileSizeBytes = effectiveMaxBytes,
            maxChunksPerFile = tuning.maxChunksPerFile,
            chunkWordLimitOverride = tuning.chunkWordLimit,
            chunkWordOverlapOverride = tuning.chunkWordOverlap,
            forceAudioTranscription = forceAudioTranscription,
            rescanAll = rescanAll
        )
    }

    private suspend fun indexFileInternal(
        appCtx: Context,
        file: File,
        isVaultRoot: Boolean,
        profile: com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile,
        knowledgeStore: MediaKnowledgeStore,
        existingHashLookup: (String) -> String?,
        existingFingerprintLookup: (String) -> String? = { null },
        failedHashLookup: (String) -> String?,
        parentTagCache: MutableMap<String, List<String>>?,
        effectiveExtensions: Set<String>,
        maxFileSizeBytes: Long,
        maxChunksPerFile: Int,
        chunkWordLimitOverride: Int = 0,
        chunkWordOverlapOverride: Int = KnowledgeIndexingSettings.DEFAULT_CHUNK_WORD_OVERLAP,
        rescanAll: Boolean = false,
        forceAudioTranscription: Boolean = false
    ): FileIndexOutcome {
        val ext = TagSpacesSidecarCodec.extractFileExtension(file.name)
        val canonicalUri = if (isVaultRoot && (ext == "md" || ext == "markdown" || ext == "org")) {
            KnowledgeUri.forNote(file.absolutePath)
        } else {
            KnowledgeUri.forFile(file.absolutePath)
        }
        val fpKey = "${profile.knowledgeModelId}|$canonicalUri"
        val cachedFp = if (rescanAll) {
            null
        } else {
            fastFingerprintCache[fpKey]
                ?: existingFingerprintLookup(canonicalUri)?.takeIf { it.isNotBlank() && existingHashLookup(canonicalUri) != null }
        }
        val decision = evaluateFileForIndexing(
            file = file,
            cachedFingerprint = cachedFp,
            allowedExtensions = effectiveExtensions,
            maxFileSizeBytes = maxFileSizeBytes
        )
        if (!decision.shouldIndex) return FileIndexOutcome.SKIPPED_UNCHANGED
        val currentFp = fastFingerprint(file)

        var audioTranscriptionError: String? = null
        var extractedText = if (ext in SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS) {
            val speechConfig = SpeechToTextSettings.current(appCtx)
            val inSelectedAudioScope = speechConfig.audioTranscriptionFolders.isEmpty() ||
                speechConfig.audioTranscriptionFolders.any { selectedRoot ->
                    isPathInsideRoot(file.absolutePath, selectedRoot)
                }
            if (inSelectedAudioScope || forceAudioTranscription) {
                try {
                    val transcript = SpeechToTextEngine.transcribeAudioFile(appCtx, file)
                    if (transcript.text.isBlank() && !transcript.error.isNullOrBlank()) {
                        audioTranscriptionError = transcript.error
                    }
                    transcript.text
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (err: Throwable) {
                    audioTranscriptionError = err.message?.takeIf { it.isNotBlank() } ?: "Audio transcription failed"
                    ""
                }
            } else {
                ""
            }
        } else {
            runCatching {
                val entry = FileEntry(
                    path = file.absolutePath,
                    name = file.name,
                    isDirectory = false,
                    sizeBytes = file.length(),
                    lastModifiedMillis = file.lastModified(),
                    extension = ext,
                    mimeType = "text/plain"
                )
                FileContentSearchEngine.extractSearchableText(entry)
            }.getOrNull().orEmpty()
        }

        // Scanned-PDF OCR fallback when embedded PDF text streams are empty or near-empty.
        if (ext == "pdf") {
            if (extractedText.trim().length < PdfOcrExtractor.MIN_EMBEDDED_TEXT_CHARS) {
                val ocrText = PdfOcrExtractor.extractTextFromScannedPdf(appCtx, file)
                if (ocrText.isNotBlank()) {
                    extractedText = if (extractedText.isBlank()) ocrText else "$extractedText\n\n$ocrText"
                }
            }
            // Optional on-device VLM captioning for PDF pages containing charts, diagrams, or figures
            val visualCaptions = runCatching {
                PdfOcrExtractor.extractVisualDiagramCaptions(appCtx, file, maxPages = 3)
            }.getOrDefault("")
            if (visualCaptions.isNotBlank()) {
                extractedText = if (extractedText.isBlank()) visualCaptions else "$extractedText\n\n$visualCaptions"
            }
        }

        val sidecar = TagSpacesSidecarCodec.readFileSidecar(file)
        val sidecarTags = sidecar?.tags?.map { it.title }.orEmpty()
        val filenameTags = TagSpacesSidecarCodec.extractFilenameTags(file.name)
        val parentFolderTags = file.parentFile?.let { parent ->
            val pKey = parent.absolutePath
            parentTagCache?.get(pKey) ?: run {
                val loaded = TagSpacesSidecarCodec.readFileSidecar(parent)?.tags?.map { t -> t.title }.orEmpty()
                parentTagCache?.put(pKey, loaded)
                loaded
            }
        }.orEmpty()
        val tags = (sidecarTags + filenameTags + parentFolderTags).distinct()
        if (extractedText.isBlank() && audioTranscriptionError != null) {
            knowledgeStore.recordFailure(
                mediaUri = canonicalUri,
                modelId = profile.knowledgeModelId,
                contentHash = currentFp,
                reason = audioTranscriptionError ?: "Audio transcription failed"
            )
            return FileIndexOutcome.FAILED
        }
        if (extractedText.isBlank() && sidecar?.description.isNullOrBlank() && tags.isEmpty()) {
            fastFingerprintCache[fpKey] = currentFp
            return FileIndexOutcome.SKIPPED_UNCHANGED
        }

        val doc = MediaKnowledgeDocumentBuilder.buildForFile(
            canonicalUri = canonicalUri,
            fileName = file.name,
            folderPath = file.parentFile?.name.orEmpty(),
            extractedText = extractedText,
            sidecarDescription = sidecar?.description,
            tags = tags,
            lastModifiedMillis = file.lastModified(),
            chunkWordLimit = if (chunkWordLimitOverride > 0) chunkWordLimitOverride else profile.chunkWordLimit,
            chunkWordOverlap = chunkWordOverlapOverride.coerceAtLeast(0),
            maxChunks = maxChunksPerFile
        )

        if (!rescanAll) {
            if (existingHashLookup(canonicalUri) == doc.contentHash) {
                fastFingerprintCache[fpKey] = currentFp
                return FileIndexOutcome.SKIPPED_UNCHANGED
            }
            val failedHash = runCatching { failedHashLookup(canonicalUri) }.getOrNull()
            if (failedHash == doc.contentHash) {
                return FileIndexOutcome.FAILED
            }
        }

        // Khoj-style chunk-level SHA-256 incremental diffing:
        // Reuse existing embeddings for unchanged chunks and only embed new/modified chunks.
        val existingByHash = if (!rescanAll) {
            runCatching {
                knowledgeStore.getChunkEmbeddingsByHash(doc.mediaUri, profile.knowledgeModelId)
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
        val chunkHashes = if (doc.chunkHashes.size == doc.chunks.size) {
            doc.chunkHashes
        } else {
            doc.chunks.map { EmreKhojContentChunker.sha256(it) }
        }
        val assembled = arrayOfNulls<FloatArray>(doc.chunks.size)
        val missingIndices = ArrayList<Int>()
        val missingTexts = ArrayList<String>()
        for (i in doc.chunks.indices) {
            val cachedVec = existingByHash[chunkHashes[i]]
            if (cachedVec != null) {
                assembled[i] = cachedVec
            } else {
                missingIndices.add(i)
                missingTexts.add(doc.chunks[i])
            }
        }

        val batchResult = if (missingTexts.isEmpty()) {
            Result.success(emptyList<FloatArray?>())
        } else {
            runCatching {
                MediaKnowledgeEmbedder.embedBatch(appCtx, missingTexts, profile, batchSize = 8)
            }
        }
        val embeddedMissing = batchResult.getOrNull()
        val missingOk = embeddedMissing != null &&
            embeddedMissing.size == missingTexts.size &&
            embeddedMissing.all { it != null }
        if (missingOk && embeddedMissing != null) {
            for (k in missingIndices.indices) {
                assembled[missingIndices[k]] = embeddedMissing[k]
            }
        }
        val vectors = if (missingOk && assembled.all { it != null }) {
            assembled.map { it!! }
        } else {
            runCatching {
                knowledgeStore.deleteBatch(listOf(doc.mediaUri), modelId = profile.knowledgeModelId)
                fastFingerprintCache.remove(fpKey)
                knowledgeStore.recordFailure(
                    mediaUri = doc.mediaUri,
                    modelId = profile.knowledgeModelId,
                    contentHash = doc.contentHash,
                    reason = batchResult.exceptionOrNull()?.message ?: "Embedding failed"
                )
            }
            return FileIndexOutcome.FAILED
        }
        if (vectors.size != doc.chunks.size) return FileIndexOutcome.FAILED
        if (doc.isTruncated) {
            android.util.Log.w(
                "UnifiedKnowledgeIndexer",
                "Document truncated during indexing: ${file.name} (${doc.chunks.size}/${doc.totalChunksBeforeCap} chunks; raise Chunks Per File in Knowledge Indexing settings)"
            )
        }

        knowledgeStore.saveDocumentWithEmbeddings(
            doc = doc,
            chunkEmbeddings = vectors,
            modelId = profile.knowledgeModelId,
            fileFingerprint = currentFp,
            docTitle = file.name
        )
        runCatching {
            KnowledgeLinkStore.getInstance(appCtx).syncLinksFromText(
                sourceUri = canonicalUri,
                text = extractedText
            )
        }
        runCatching {
            KnowledgeGraphExtractor.ingestHeuristicTriples(
                context = appCtx,
                sourceUri = canonicalUri,
                docTitle = file.name,
                sourceText = extractedText
            )
        }
        runCatching {
            KnowledgeGraphExtractor.linkSimilarDocumentsForUri(
                context = appCtx,
                sourceUri = canonicalUri
            )
        }
        fastFingerprintCache[fpKey] = currentFp
        return FileIndexOutcome.INDEXED
    }

    /**
     * Reciprocal Rank Fusion (RRF) combining ranked lexical hits and ranked semantic hits.
     *
     * Formula: `score(d) = lexicalWeight / (k + rank_lex) + semanticWeight / (k + rank_sem)`
     */
    fun fuseLexicalAndSemantic(
        lexicalRanked: List<UnifiedKnowledgeHit>,
        semanticRanked: List<UnifiedKnowledgeHit>,
        k: Float = DEFAULT_RRF_K,
        lexicalWeight: Float = 1.0f,
        semanticWeight: Float = 1.0f,
        limit: Int = 500
    ): List<UnifiedKnowledgeHit> {
        val byUri = LinkedHashMap<String, UnifiedKnowledgeHit>()

        lexicalRanked.forEachIndexed { idx, hit ->
            val rank = idx + 1
            val rrf = lexicalWeight / (k + rank)
            val existing = byUri[hit.uri]
            if (existing == null) {
                byUri[hit.uri] = hit.copy(fusedScore = rrf, lexicalRank = rank)
            } else {
                byUri[hit.uri] = existing.copy(
                    fusedScore = existing.fusedScore + rrf,
                    lexicalRank = minOf(existing.lexicalRank ?: rank, rank),
                    snippet = existing.snippet.ifBlank { hit.snippet }
                )
            }
        }

        semanticRanked.forEachIndexed { idx, hit ->
            val rank = idx + 1
            val rrf = semanticWeight / (k + rank)
            val existing = byUri[hit.uri]
            if (existing == null) {
                byUri[hit.uri] = hit.copy(fusedScore = rrf, semanticRank = rank)
            } else {
                byUri[hit.uri] = existing.copy(
                    fusedScore = existing.fusedScore + rrf,
                    semanticRank = minOf(existing.semanticRank ?: rank, rank),
                    snippet = existing.snippet.ifBlank { hit.snippet }
                )
            }
        }

        return byUri.values
            .sortedByDescending { it.fusedScore }
            .take(limit)
    }

    suspend fun indexAllKnowledgeRoots(
        context: Context,
        maxFilesPerRoot: Int? = null,
        rescanAll: Boolean = false,
        beforeEachFile: (suspend () -> Unit)? = null,
        onProgress: (suspend (processed: Int, total: Int, currentName: String) -> Unit)? = null,
        onProgressWithFailures: (suspend (processed: Int, total: Int, failed: Int, currentName: String) -> Unit)? = null
    ): Int {
        val appCtx = context.applicationContext
        val effectiveLimit = maxFilesPerRoot ?: KnowledgeIndexingSettings.load(appCtx).maxFilesPerPass
        if (rescanAll) {
            fastFingerprintCache.clear()
            runCatching {
                val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
                val store = MediaKnowledgeStore.getInstance(appCtx)
                val failedKnowledgeUris = store.getFailedHashes(profile.knowledgeModelId).keys.filter {
                    it.startsWith("file://", ignoreCase = true) || it.startsWith("note://", ignoreCase = true)
                }
                if (failedKnowledgeUris.isNotEmpty()) {
                    store.deleteBatch(failedKnowledgeUris, modelId = profile.knowledgeModelId)
                }
            }
        }
        val trackProgress = onProgress != null || onProgressWithFailures != null
        val totalFiles = if (trackProgress) countAllKnowledgeFiles(appCtx, forceRefresh = true) else 0
        var completedOrSkipped = 0
        var failedCount = 0
        var totalIndexed = 0
        val seenPaths = HashSet<String>()
        for ((rootDir, isVault) in KnowledgeVaultManager.getAllKnowledgeRoots(appCtx)) {
            totalIndexed += indexDirectoryIntoKnowledgeStore(
                context = appCtx,
                rootDir = rootDir,
                isVaultRoot = isVault,
                maxFilesPerPass = effectiveLimit,
                rescanAll = rescanAll,
                beforeEachFile = beforeEachFile,
                onFileOutcome = if (trackProgress) {
                    { fileName, _, failed ->
                        if (failed) {
                            failedCount++
                        } else {
                            completedOrSkipped++
                        }
                        val evaluated = completedOrSkipped + failedCount
                        val boundedTotal = maxOf(totalFiles, evaluated)
                        val boundedProcessed = completedOrSkipped.coerceAtMost(boundedTotal)
                        onProgress?.invoke(boundedProcessed, boundedTotal, fileName)
                        onProgressWithFailures?.invoke(boundedProcessed, boundedTotal, failedCount, fileName)
                    }
                } else {
                    null
                },
                seenPaths = seenPaths
            )
        }
        runCatching { pruneStaleDocuments(appCtx) }
        invalidateCountCache()
        return totalIndexed
    }

    /**
     * Clears only Knowledge (`file://` and `note://`) documents, chunks, FTS rows, failure markers,
     * and backlink sources for the active embedding model without touching photo (`content://`) embeddings.
     */
    fun clearKnowledgeIndex(
        context: Context,
        modelId: String? = null
    ): Int {
        val appCtx = context.applicationContext
        val resolvedModelId = modelId ?: SemanticIndexingSettings.getSelectedProfile(appCtx).knowledgeModelId
        val store = MediaKnowledgeStore.getInstance(appCtx)
        val knowledgeUris = LinkedHashSet<String>()
        store.getIndexedHashes(resolvedModelId).keys.forEach { uri ->
            if (uri.startsWith("file://", ignoreCase = true) || uri.startsWith("note://", ignoreCase = true)) {
                knowledgeUris.add(uri)
            }
        }
        store.getFailedHashes(resolvedModelId).keys.forEach { uri ->
            if (uri.startsWith("file://", ignoreCase = true) || uri.startsWith("note://", ignoreCase = true)) {
                knowledgeUris.add(uri)
            }
        }
        if (knowledgeUris.isNotEmpty()) {
            store.deleteBatch(knowledgeUris, modelId = resolvedModelId)
            runCatching {
                KnowledgeLinkStore.getInstance(appCtx).deleteSources(knowledgeUris)
            }
        }
        fastFingerprintCache.clear()
        invalidateCountCache()
        com.amresalehin.emregallery.IndexingForegroundService.clearIdleTaskSnapshot(
            appCtx,
            com.amresalehin.emregallery.IndexingForegroundService.TASK_KNOWLEDGE
        )
        KnowledgeLinkEvents.notifyChanged()
        return knowledgeUris.size
    }

    /**
     * Removes indexed `file://` and `note://` documents whose backing files were deleted
     * or moved from disk, keeping the SQLite vector + FTS4 index clean (AnythingLLM style).
     */
    fun pruneStaleDocuments(
        context: Context,
        modelId: String? = null
    ): Int {
        val appCtx = context.applicationContext
        val resolvedModelId = modelId ?: SemanticIndexingSettings.getSelectedProfile(appCtx).knowledgeModelId
        val store = MediaKnowledgeStore.getInstance(appCtx)
        val indexedDocs = store.listIndexedDocuments(
            modelId = resolvedModelId,
            onlyFilesAndNotes = true,
            limit = 10_000
        )
        if (indexedDocs.isEmpty()) return 0
        val staleUris = ArrayList<String>()
        for (doc in indexedDocs) {
            val localPath = KnowledgeUri.extractLocalPath(doc.mediaUri) ?: continue
            val f = File(localPath)
            if (!f.exists() || !f.isFile) {
                staleUris.add(doc.mediaUri)
            }
        }
        if (staleUris.isNotEmpty()) {
            store.deleteBatch(staleUris, modelId = null)
            runCatching {
                KnowledgeLinkStore.getInstance(appCtx).deleteSources(staleUris)
            }
            fastFingerprintCache.clear()
        }
        return staleUris.size
    }

    fun countVaultNotes(context: Context): Int {
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val root = KnowledgeVaultManager.resolveVaultRoot(appCtx)
        return countIndexableFilesInDir(
            root = root,
            ignoredDirectories = tuning.effectiveIgnoredDirectories,
            allowedExtensions = tuning.effectiveExtensions,
            maxFileSizeBytes = tuning.maxFileSizeBytes
        )
    }

    private const val COUNT_CACHE_TTL_MS = 15_000L
    private const val MAX_COUNT_DIRS = Int.MAX_VALUE
    private const val MAX_COUNT_DEPTH = Int.MAX_VALUE

    @Volatile
    private var cachedAllFilesCount: Int = -1

    @Volatile
    private var cachedAllFilesAtMs: Long = 0L

    fun invalidateCountCache() {
        cachedAllFilesAtMs = 0L
        if (fastFingerprintCache.size > 4_000) {
            fastFingerprintCache.clear()
        }
    }

    fun countAllKnowledgeFiles(context: Context, forceRefresh: Boolean = false): Int {
        val now = System.currentTimeMillis()
        val cached = cachedAllFilesCount
        if (!forceRefresh && cached >= 0 && (now - cachedAllFilesAtMs) < COUNT_CACHE_TTL_MS) {
            return cached
        }
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val effectiveIgnored = tuning.effectiveIgnoredDirectories
        val effectiveExtensions = tuning.effectiveExtensions
        val maxFileSizeBytes = tuning.maxFileSizeBytes
        val seenPaths = HashSet<String>()
        val visitedDirs = HashSet<String>()
        var scannedDirs = 0
        var count = 0
        for ((root, _) in KnowledgeVaultManager.getAllKnowledgeRoots(appCtx)) {
            if (!root.exists() || !root.isDirectory) continue
            val stack = ArrayDeque<Pair<File, Int>>()
            stack.add(root to 0)
            while (stack.isNotEmpty() && scannedDirs < MAX_COUNT_DIRS) {
                val (dir, depth) = stack.removeFirst()
                val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
                if (!visitedDirs.add(canonical)) continue
                scannedDirs++
                val children = dir.listFiles() ?: continue
                for (child in children) {
                    if (child.isDirectory) {
                        if (depth < MAX_COUNT_DEPTH && !isIgnoredDirectoryName(child.name, effectiveIgnored)) {
                            stack.add(child to (depth + 1))
                        }
                    } else {
                        val ext = TagSpacesSidecarCodec.extractFileExtension(child.name)
                        if (ext in effectiveExtensions &&
                            child.length() in 1L..maxFileSizeBytes &&
                            seenPaths.add(child.absolutePath)
                        ) {
                            count++
                        }
                    }
                }
            }
        }
        cachedAllFilesCount = count
        cachedAllFilesAtMs = System.currentTimeMillis()
        return count
    }

    private fun countIndexableFilesInDir(
        root: File,
        ignoredDirectories: Set<String> = DEFAULT_IGNORED_DIRECTORIES,
        allowedExtensions: Set<String> = INDEXABLE_EXTENSIONS,
        maxFileSizeBytes: Long = MAX_FILE_SIZE_BYTES
    ): Int {
        if (!root.exists() || !root.isDirectory) return 0
        var count = 0
        var scannedDirs = 0
        val visitedDirs = HashSet<String>()
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.add(root to 0)
        while (stack.isNotEmpty() && scannedDirs < MAX_COUNT_DIRS) {
            val (dir, depth) = stack.removeFirst()
            val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (!visitedDirs.add(canonical)) continue
            scannedDirs++
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    if (depth < MAX_COUNT_DEPTH && !isIgnoredDirectoryName(child.name, ignoredDirectories)) {
                        stack.add(child to (depth + 1))
                    }
                } else {
                    val ext = TagSpacesSidecarCodec.extractFileExtension(child.name)
                    if (ext in allowedExtensions && child.length() in 1L..maxFileSizeBytes) count++
                }
            }
        }
        return count
    }

    /**
     * Searches the local Markdown Vault (notes, clips, daily notes) and indexed local folders.
     * When [query] is blank, returns the most recently modified notes/docs.
     */
    fun searchVaultAndIndexedDocs(
        context: Context,
        query: String,
        limit: Int = 200
    ): List<UnifiedKnowledgeHit> {
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val effectiveIgnored = tuning.effectiveIgnoredDirectories
        val effectiveExtensions = tuning.effectiveExtensions
        val maxFileSizeBytes = tuning.maxFileSizeBytes

        val parsedKhojQuery = EmreKhojQueryFilters.parse(query)
        val effectiveSearchQuery = parsedKhojQuery.cleanQuery
        val tokens = effectiveSearchQuery.lowercase(Locale.ROOT)
            .split(WHITESPACE_REGEX)
            .filter { it.isNotBlank() }

        val seenPaths = HashSet<String>()
        val candidates = ArrayList<Pair<Long, UnifiedKnowledgeHit>>()

        // 1. Primary: instant SQLite FTS4 + BM25 search across ALL indexed documents
        // with Khoj query filter enforcement (`dt>=`, `file:`, `+"exact"`, `-"exclude"`).
        if (tokens.isNotEmpty()) {
            val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
            val ftsHits = runCatching {
                MediaKnowledgeStore.getInstance(appCtx).searchLexicalChunks(
                    query = effectiveSearchQuery,
                    modelId = profile.knowledgeModelId,
                    limit = (limit * 3).coerceAtLeast(36),
                    maxChunksPerUri = 1
                )
            }.getOrDefault(emptyList())
            val vaultRootPath = runCatching {
                KnowledgeVaultManager.resolveVaultRoot(appCtx).absolutePath
            }.getOrDefault("")
            for (hit in ftsHits) {
                val localPath = KnowledgeUri.extractLocalPath(hit.mediaUri) ?: continue
                val file = File(localPath)
                if (!file.exists() || !file.isFile) continue
                if (parsedKhojQuery.hasFilters && !EmreKhojQueryFilters.matches(
                        parsed = parsedKhojQuery,
                        filePath = file.absolutePath,
                        content = "${file.name}\n${hit.chunkText}",
                        modifiedAtMillis = file.lastModified()
                    )
                ) continue
                if (!seenPaths.add(file.absolutePath)) continue
                val ext = TagSpacesSidecarCodec.extractFileExtension(file.name)
                val isNote = (ext == "md" || ext == "markdown" || ext == "org") &&
                    vaultRootPath.isNotBlank() && isPathInsideRoot(file.absolutePath, vaultRootPath)
                val kind = if (isNote) KnowledgeKind.NOTE else KnowledgeKind.FILE
                val snippet = hit.chunkText
                    .replace(WHITESPACE_REGEX, " ")
                    .trim()
                    .take(180)
                candidates.add(
                    file.lastModified() to UnifiedKnowledgeHit(
                        uri = hit.mediaUri,
                        kind = kind,
                        title = file.name,
                        snippet = snippet,
                        fusedScore = hit.similarity + 0.5f,
                        tags = TagSpacesSidecarCodec.extractFilenameTags(file.name)
                    )
                )
            }
            if (candidates.size >= limit) {
                return EmreKhojReranker.rerankUnifiedHits(
                    query = query,
                    hits = candidates,
                    limit = limit,
                    hasExplicitDateFilter = parsedKhojQuery.dateBounds != null
                )
            }
        }

        val roots = KnowledgeVaultManager.getAllKnowledgeRoots(appCtx)
        if (roots.isEmpty()) {
            return candidates
                .sortedWith(compareByDescending<Pair<Long, UnifiedKnowledgeHit>> { it.second.fusedScore }.thenByDescending { it.first })
                .take(limit)
                .map { it.second }
        }
        val visitedDirs = HashSet<String>()
        var scannedDirs = 0
        var scannedFiles = 0
        for ((root, isVaultRoot) in roots) {
            if (scannedDirs >= MAX_SEARCH_DIRS || scannedFiles >= MAX_SEARCH_FILES) break
            if (!root.exists() || !root.isDirectory) continue
            val stack = ArrayDeque<Pair<File, Int>>()
            stack.add(root to 0)
            while (stack.isNotEmpty() && scannedDirs < MAX_SEARCH_DIRS && scannedFiles < MAX_SEARCH_FILES) {
                val (dir, depth) = stack.removeFirst()
                val canonicalDir = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
                if (!visitedDirs.add(canonicalDir)) continue
                scannedDirs++
                val children = dir.listFiles() ?: continue
                for (child in children) {
                    if (scannedFiles >= MAX_SEARCH_FILES) break
                    if (child.isDirectory) {
                        if (depth < MAX_SEARCH_DEPTH && !isIgnoredDirectoryName(child.name, effectiveIgnored)) {
                            stack.add(child to (depth + 1))
                        }
                        continue
                    }
                    val ext = TagSpacesSidecarCodec.extractFileExtension(child.name)
                    if (ext !in effectiveExtensions || child.length() > maxFileSizeBytes) continue
                    if (!seenPaths.add(child.absolutePath)) continue
                    scannedFiles++

                    val rawText = when (ext) {
                        "md", "markdown", "txt", "org", "json", "csv", "log" -> {
                            readHeadUtf8(child, SEARCH_HEAD_BYTES)
                        }
                        else -> ""
                    }
                    val parsed = if (ext == "md" || ext == "markdown") {
                        KnowledgeVaultManager.parseMarkdownWithFrontmatter(rawText, child.nameWithoutExtension)
                    } else {
                        null
                    }
                    val sidecar = TagSpacesSidecarCodec.readFileSidecar(child)
                    val title = parsed?.metadata?.title ?: child.name
                    val body = parsed?.body ?: rawText
                    val tags = (
                        parsed?.metadata?.tags.orEmpty() +
                            sidecar?.tags?.map { it.title }.orEmpty() +
                            TagSpacesSidecarCodec.extractFilenameTags(child.name)
                    ).distinct()
                    val lowerTitle = title.lowercase(Locale.ROOT)
                    val lowerBody = body.lowercase(Locale.ROOT)
                    val searchable = buildString(lowerTitle.length + child.name.length + lowerBody.length + 64) {
                        append(lowerTitle).append(' ')
                        append(child.name.lowercase(Locale.ROOT)).append(' ')
                        if (tags.isNotEmpty()) append(tags.joinToString(" ").lowercase(Locale.ROOT)).append(' ')
                        sidecar?.description?.takeIf { it.isNotBlank() }?.let {
                            append(it.lowercase(Locale.ROOT)).append(' ')
                        }
                        append(lowerBody)
                    }

                    val score: Float
                    val snippet: String
                    if (tokens.isEmpty()) {
                        score = 1.0f
                        snippet = body.take(220).replace(WHITESPACE_REGEX, " ").trim().take(160)
                    } else {
                        val matchedTokens = tokens.count { it in searchable }
                        if (matchedTokens == 0) continue
                        val titleHits = tokens.count { it in lowerTitle }
                        score = (matchedTokens.toFloat() / tokens.size.toFloat()) + (titleHits * 0.5f)
                        val firstTok = tokens.firstOrNull { it in lowerBody }
                        snippet = if (firstTok != null) {
                            val idx = lowerBody.indexOf(firstTok)
                            val start = (idx - 40).coerceAtLeast(0)
                            val end = (idx + 120).coerceAtMost(body.length)
                            body.substring(start, end).replace(WHITESPACE_REGEX, " ").trim()
                        } else {
                            body.take(220).replace(WHITESPACE_REGEX, " ").trim().take(160)
                        }
                    }

                    if (parsedKhojQuery.hasFilters && !EmreKhojQueryFilters.matches(
                            parsed = parsedKhojQuery,
                            filePath = child.absolutePath,
                            content = "$title\n$body",
                            modifiedAtMillis = child.lastModified()
                        )
                    ) continue
                    val kind = if (isVaultRoot && (ext == "md" || ext == "markdown" || ext == "org")) KnowledgeKind.NOTE else KnowledgeKind.FILE
                    val uri = if (kind == KnowledgeKind.NOTE) {
                        KnowledgeUri.forNote(child.absolutePath)
                    } else {
                        KnowledgeUri.forFile(child.absolutePath)
                    }
                    candidates.add(
                        child.lastModified() to UnifiedKnowledgeHit(
                            uri = uri,
                            kind = kind,
                            title = title,
                            snippet = snippet,
                            fusedScore = score,
                            tags = tags
                        )
                    )
                }
            }
        }

        return EmreKhojReranker.rerankUnifiedHits(
            query = query,
            hits = candidates,
            limit = limit,
            hasExplicitDateFilter = parsedKhojQuery.dateBounds != null
        )
    }
}

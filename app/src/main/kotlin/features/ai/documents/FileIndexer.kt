package com.amresalehin.emre.ai.documents

import android.content.Context
import com.amresalehin.emre.files.explorer.FileContentSearchEngine
import com.amresalehin.emre.files.explorer.FileEntry
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeDocumentBuilder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.speech.SpeechToTextEngine
import com.amresalehin.emre.ai.speech.SpeechToTextSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import java.io.File
import com.amresalehin.emre.ai.connections.KnowledgeGraphExtractor
import com.amresalehin.emre.ai.research.ResearchContentChunker
import com.amresalehin.emre.ai.agent.*
import com.amresalehin.emre.notes.*

/** Single-file, directory, and multi-root document ingestion into [MediaKnowledgeStore]. */
internal object UnifiedKnowledgeFileIndexer {

    private val asyncIndexScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
        val rawMaxFiles = maxFilesPerPass ?: tuning.maxFilesPerPass
        val effectiveMaxFiles = if (rawMaxFiles <= 0) Int.MAX_VALUE else rawMaxFiles
        val effectiveIgnored = tuning.effectiveIgnoredDirectories
        val effectiveExtensions = tuning.effectiveExtensions
        val maxFileSizeBytes = tuning.maxFileSizeBytes
        val maxChunksPerFile = if (tuning.maxChunksPerFile <= 0) Int.MAX_VALUE else tuning.maxChunksPerFile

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
                    if (!UnifiedKnowledgePolicy.isIgnoredDirectoryName(child.name, effectiveIgnored)) {
                        stack.add(child)
                    }
                    continue
                }
                val ext = SidecarTagCodec.extractFileExtension(child.name)
                val fileLen = child.length()
                if (ext !in effectiveExtensions || fileLen <= 0L || (maxFileSizeBytes > 0L && fileLen > maxFileSizeBytes)) {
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
                if (outcome == UnifiedKnowledgeIndexer.FileIndexOutcome.INDEXED) indexed++
                onFileEvaluated?.invoke(child.name, indexed)
                onFileOutcome?.invoke(child.name, indexed, outcome == UnifiedKnowledgeIndexer.FileIndexOutcome.FAILED)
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
    ) == UnifiedKnowledgeIndexer.FileIndexOutcome.INDEXED

    suspend fun indexSingleFileOutcome(
        context: Context,
        file: File,
        isVaultRoot: Boolean? = null,
        forceAudioTranscription: Boolean = false,
        rescanAll: Boolean = false
    ): UnifiedKnowledgeIndexer.FileIndexOutcome {
        if (!file.exists() || !file.isFile) return UnifiedKnowledgeIndexer.FileIndexOutcome.SKIPPED_UNCHANGED
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val resolvedIsVault = isVaultRoot ?: UnifiedKnowledgePolicy.isPathInsideRoot(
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
            maxChunksPerFile = if (tuning.maxChunksPerFile <= 0) Int.MAX_VALUE else tuning.maxChunksPerFile,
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
        profile: com.amresalehin.emre.ai.embeddings.SemanticModelProfile,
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
    ): UnifiedKnowledgeIndexer.FileIndexOutcome {
        val ext = SidecarTagCodec.extractFileExtension(file.name)
        val canonicalUri = if (isVaultRoot && (ext == "md" || ext == "markdown" || ext == "org")) {
            KnowledgeUri.forNote(file.absolutePath)
        } else {
            KnowledgeUri.forFile(file.absolutePath)
        }
        val fpKey = "${profile.knowledgeModelId}|$canonicalUri"
        val cachedFp = if (rescanAll) {
            null
        } else {
            UnifiedKnowledgePolicy.fastFingerprintCache[fpKey]
                ?: existingFingerprintLookup(canonicalUri)?.takeIf { it.isNotBlank() && existingHashLookup(canonicalUri) != null }
        }
        val decision = UnifiedKnowledgePolicy.evaluateFileForIndexing(
            file = file,
            cachedFingerprint = cachedFp,
            allowedExtensions = effectiveExtensions,
            maxFileSizeBytes = maxFileSizeBytes
        )
        if (!decision.shouldIndex) return UnifiedKnowledgeIndexer.FileIndexOutcome.SKIPPED_UNCHANGED
        val currentFp = UnifiedKnowledgePolicy.fastFingerprint(file)

        var audioTranscriptionError: String? = null
        var extractedText = if (ext in SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS) {
            val speechConfig = SpeechToTextSettings.current(appCtx)
            val inSelectedAudioScope = speechConfig.audioTranscriptionFolders.isEmpty() ||
                speechConfig.audioTranscriptionFolders.any { selectedRoot ->
                    UnifiedKnowledgePolicy.isPathInsideRoot(file.absolutePath, selectedRoot)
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
                val ocrText = UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                    runCatching { PdfOcrExtractor.extractTextFromScannedPdf(appCtx, file) }.getOrDefault("")
                }
                if (ocrText.isNotBlank()) {
                    extractedText = if (extractedText.isBlank()) ocrText else "$extractedText\n\n$ocrText"
                }
            }
            // Optional on-device VLM captioning for PDF pages containing charts, diagrams, or figures
            val visualCaptions = UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                runCatching {
                    PdfOcrExtractor.extractVisualDiagramCaptions(appCtx, file, maxPages = PdfOcrExtractor.DEFAULT_MAX_PAGES)
                }.getOrDefault("")
            }
            if (visualCaptions.isNotBlank()) {
                extractedText = if (extractedText.isBlank()) visualCaptions else "$extractedText\n\n$visualCaptions"
            }
        }

        val sidecar = SidecarTagCodec.readFileSidecar(file)
        val sidecarTags = sidecar?.tags?.map { it.title }.orEmpty()
        val filenameTags = SidecarTagCodec.extractFilenameTags(file.name)
        val parentFolderTags = file.parentFile?.let { parent ->
            val pKey = parent.absolutePath
            parentTagCache?.get(pKey) ?: run {
                val loaded = SidecarTagCodec.readFileSidecar(parent)?.tags?.map { t -> t.title }.orEmpty()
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
            return UnifiedKnowledgeIndexer.FileIndexOutcome.FAILED
        }
        if (extractedText.isBlank() && sidecar?.description.isNullOrBlank() && tags.isEmpty()) {
            UnifiedKnowledgePolicy.fastFingerprintCache[fpKey] = currentFp
            return UnifiedKnowledgeIndexer.FileIndexOutcome.SKIPPED_UNCHANGED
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
                UnifiedKnowledgePolicy.fastFingerprintCache[fpKey] = currentFp
                return UnifiedKnowledgeIndexer.FileIndexOutcome.SKIPPED_UNCHANGED
            }
            val failedHash = runCatching { failedHashLookup(canonicalUri) }.getOrNull()
            if (failedHash == doc.contentHash) {
                return UnifiedKnowledgeIndexer.FileIndexOutcome.FAILED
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
            doc.chunks.map { ResearchContentChunker.sha256(it) }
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
            UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                runCatching {
                    MediaKnowledgeEmbedder.embedBatch(appCtx, missingTexts, profile, batchSize = 8)
                }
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
                UnifiedKnowledgePolicy.fastFingerprintCache.remove(fpKey)
                knowledgeStore.recordFailure(
                    mediaUri = doc.mediaUri,
                    modelId = profile.knowledgeModelId,
                    contentHash = doc.contentHash,
                    reason = batchResult.exceptionOrNull()?.message ?: "Embedding failed"
                )
            }
            return UnifiedKnowledgeIndexer.FileIndexOutcome.FAILED
        }
        if (vectors.size != doc.chunks.size) return UnifiedKnowledgeIndexer.FileIndexOutcome.FAILED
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
        UnifiedKnowledgePolicy.fastFingerprintCache[fpKey] = currentFp
        return UnifiedKnowledgeIndexer.FileIndexOutcome.INDEXED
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
            UnifiedKnowledgePolicy.fastFingerprintCache.clear()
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
        val totalFiles = if (trackProgress) UnifiedKnowledgeMaintenance.countAllKnowledgeFiles(appCtx, forceRefresh = true) else 0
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
        runCatching { UnifiedKnowledgeMaintenance.pruneStaleDocuments(appCtx) }
        UnifiedKnowledgeMaintenance.invalidateCountCache()
        return totalIndexed
    }
}

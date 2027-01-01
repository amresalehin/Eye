package com.amresalehin.emre.ai.documents

import android.content.Context
import android.util.Log
import com.amresalehin.emre.files.explorer.FileContentSearchEngine
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeDocument
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeDocumentBuilder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.speech.SpeechToTextEngine
import com.amresalehin.emre.ai.speech.SpeechToTextSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import java.io.File
import com.amresalehin.emre.ai.research.ResearchContentChunker
import com.amresalehin.emre.ai.agent.*
import com.amresalehin.emre.notes.*

/** Single-file, directory, and multi-root document ingestion into [MediaKnowledgeStore]. */
internal object UnifiedKnowledgeFileIndexer {

    private const val TAG = "UnifiedKnowledgeIndexer"
    private const val SQLITE_COMMIT_BATCH_DOCS = 8
    private const val SQLITE_COMMIT_BATCH_CHUNKS = 64
    private const val SQLITE_COMMIT_BATCH_CHARS = 256_000
    private const val SKIP_PROGRESS_BATCH_SIZE = 32
    private const val SKIP_PROGRESS_INTERVAL_MS = 200L

    private val asyncIndexScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal data class KnowledgeIndexSnapshot(
        val existingHashes: Map<String, String>,
        val existingFingerprints: Map<String, String>,
        val failedHashes: Map<String, String>,
        val skippedFingerprints: Map<String, String>
    )

    private data class PendingDocumentWrite(
        val doc: MediaKnowledgeDocument,
        val vectors: List<FloatArray>,
        val fileFingerprint: String,
        val fpKey: String,
        val canonicalUri: String
    )

    private sealed interface FileProcessResult {
        data object SkippedUnchanged : FileProcessResult
        data object Failed : FileProcessResult
        data class ReadyToSave(val pending: PendingDocumentWrite) : FileProcessResult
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
        seenPaths: MutableSet<String>? = null,
        sharedSnapshot: KnowledgeIndexSnapshot? = null,
        onSkippedBatch: (suspend (skippedCount: Int, lastFileName: String) -> Unit)? = null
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
        val snapshot = sharedSnapshot ?: loadSnapshot(knowledgeStore, profile.knowledgeModelId, rescanAll)
        val parentTagCache = HashMap<String, List<String>>()
        val visitedDirs = HashSet<String>()

        val pendingWrites = ArrayList<PendingDocumentWrite>(SQLITE_COMMIT_BATCH_DOCS)
        var pendingChunks = 0
        var pendingChars = 0

        fun flushPendingWrites() {
            if (pendingWrites.isEmpty()) return
            val batch = pendingWrites.toList()
            pendingWrites.clear()
            pendingChunks = 0
            pendingChars = 0
            try {
                knowledgeStore.saveDocumentsBatch(
                    entries = batch.map { Triple(it.doc, it.vectors, it.fileFingerprint) },
                    modelId = profile.knowledgeModelId
                )
                val linkStore = runCatching { KnowledgeLinkStore.getInstance(appCtx) }.getOrNull()
                for (item in batch) {
                    UnifiedKnowledgePolicy.fastFingerprintCache[item.fpKey] = item.fileFingerprint
                    if (linkStore != null) {
                        runCatching {
                            linkStore.syncLinksFromText(
                                sourceUri = item.canonicalUri,
                                text = item.doc.fullText
                            )
                        }
                    }
                }
            } catch (err: Throwable) {
                Log.w(TAG, "Batch SQLite commit failed (${batch.size} docs), falling back to single saves: ${err.message}")
                val linkStore = runCatching { KnowledgeLinkStore.getInstance(appCtx) }.getOrNull()
                for (item in batch) {
                    runCatching {
                        knowledgeStore.saveDocumentWithEmbeddings(
                            doc = item.doc,
                            chunkEmbeddings = item.vectors,
                            modelId = profile.knowledgeModelId,
                            fileFingerprint = item.fileFingerprint,
                            docTitle = item.doc.title
                        )
                        UnifiedKnowledgePolicy.fastFingerprintCache[item.fpKey] = item.fileFingerprint
                        linkStore?.syncLinksFromText(
                            sourceUri = item.canonicalUri,
                            text = item.doc.fullText
                        )
                    }
                }
            }
        }

        var indexed = 0
        var pendingSkippedCount = 0
        var lastSkippedName = ""
        var lastSkipFlushMs = System.currentTimeMillis()

        suspend fun flushSkippedProgress(force: Boolean) {
            if (pendingSkippedCount <= 0) return
            val now = System.currentTimeMillis()
            if (!force && pendingSkippedCount < SKIP_PROGRESS_BATCH_SIZE && (now - lastSkipFlushMs) < SKIP_PROGRESS_INTERVAL_MS) {
                return
            }
            val count = pendingSkippedCount
            val name = lastSkippedName
            pendingSkippedCount = 0
            lastSkipFlushMs = now
            onSkippedBatch?.invoke(count, name)
        }

        val stack = ArrayDeque<File>()
        stack.add(rootDir)

        try {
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

                    // Fast-path skip BEFORE thermal/memory waits or file I/O
                    val canonicalUri = canonicalUriFor(child, ext, isVaultRoot)
                    val fpKey = "${profile.knowledgeModelId}|$canonicalUri"
                    if (!rescanAll) {
                        val currentFp = UnifiedKnowledgePolicy.fastFingerprint(child)
                        val alreadyIndexed = UnifiedKnowledgePolicy.fastFingerprintCache[fpKey] == currentFp ||
                            (snapshot.existingFingerprints[canonicalUri] == currentFp && snapshot.existingHashes[canonicalUri] != null)
                        val alreadySkipped = snapshot.skippedFingerprints[canonicalUri] == currentFp
                        val alreadyFailedFp = snapshot.failedHashes[canonicalUri] == currentFp
                        if (alreadyIndexed || alreadySkipped) {
                            UnifiedKnowledgePolicy.fastFingerprintCache[fpKey] = currentFp
                            if (onSkippedBatch != null) {
                                pendingSkippedCount++
                                lastSkippedName = child.name
                                flushSkippedProgress(force = false)
                            } else {
                                onFileEvaluated?.invoke(child.name, indexed)
                                onFileOutcome?.invoke(child.name, indexed, false)
                            }
                            continue
                        }
                        if (alreadyFailedFp) {
                            flushSkippedProgress(force = true)
                            onFileEvaluated?.invoke(child.name, indexed)
                            onFileOutcome?.invoke(child.name, indexed, true)
                            continue
                        }
                    }

                    flushSkippedProgress(force = true)
                    beforeEachFile?.invoke()

                    val result = try {
                        processFileForIndexing(
                            appCtx = appCtx,
                            file = child,
                            isVaultRoot = isVaultRoot,
                            profile = profile,
                            knowledgeStore = knowledgeStore,
                            existingHashLookup = { uri -> snapshot.existingHashes[uri] },
                            existingFingerprintLookup = { uri -> snapshot.existingFingerprints[uri] },
                            failedHashLookup = { uri -> snapshot.failedHashes[uri] },
                            skippedFingerprintLookup = { uri -> snapshot.skippedFingerprints[uri] },
                            parentTagCache = parentTagCache,
                            effectiveExtensions = effectiveExtensions,
                            maxFileSizeBytes = maxFileSizeBytes,
                            maxChunksPerFile = maxChunksPerFile,
                            chunkWordLimitOverride = tuning.chunkWordLimit,
                            chunkWordOverlapOverride = tuning.chunkWordOverlap,
                            pdfVisualCaptioningEnabled = tuning.pdfVisualCaptioningEnabled,
                            rescanAll = rescanAll
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (oom: OutOfMemoryError) {
                        Log.e(TAG, "OutOfMemoryError while indexing ${child.name}; isolating file and continuing", oom)
                        runCatching { MediaKnowledgeEmbedder.close() }
                        runCatching {
                            knowledgeStore.recordFailure(
                                mediaUri = canonicalUri,
                                modelId = profile.knowledgeModelId,
                                contentHash = UnifiedKnowledgePolicy.fastFingerprint(child),
                                reason = "Out of memory while indexing file"
                            )
                        }
                        FileProcessResult.Failed
                    } catch (err: Throwable) {
                        Log.w(TAG, "Unexpected error while indexing ${child.name}: ${err.message}", err)
                        runCatching {
                            knowledgeStore.recordFailure(
                                mediaUri = canonicalUri,
                                modelId = profile.knowledgeModelId,
                                contentHash = UnifiedKnowledgePolicy.fastFingerprint(child),
                                reason = err.message?.takeIf { it.isNotBlank() } ?: "Indexing error"
                            )
                        }
                        FileProcessResult.Failed
                    }

                    when (result) {
                        is FileProcessResult.ReadyToSave -> {
                            indexed++
                            pendingWrites.add(result.pending)
                            pendingChunks += result.pending.doc.chunks.size
                            pendingChars += result.pending.doc.fullText.length
                            if (pendingWrites.size >= SQLITE_COMMIT_BATCH_DOCS ||
                                pendingChunks >= SQLITE_COMMIT_BATCH_CHUNKS ||
                                pendingChars >= SQLITE_COMMIT_BATCH_CHARS
                            ) {
                                flushPendingWrites()
                            }
                            onFileEvaluated?.invoke(child.name, indexed)
                            onFileOutcome?.invoke(child.name, indexed, false)
                        }
                        FileProcessResult.SkippedUnchanged -> {
                            onFileEvaluated?.invoke(child.name, indexed)
                            onFileOutcome?.invoke(child.name, indexed, false)
                        }
                        FileProcessResult.Failed -> {
                            onFileEvaluated?.invoke(child.name, indexed)
                            onFileOutcome?.invoke(child.name, indexed, true)
                        }
                    }
                }
            }
        } finally {
            flushPendingWrites()
        }
        flushSkippedProgress(force = true)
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
        val result = try {
            processFileForIndexing(
                appCtx = appCtx,
                file = file,
                isVaultRoot = resolvedIsVault,
                profile = profile,
                knowledgeStore = knowledgeStore,
                existingHashLookup = { uri -> knowledgeStore.getIndexedHash(uri, profile.knowledgeModelId) },
                existingFingerprintLookup = { null },
                failedHashLookup = { uri -> knowledgeStore.getFailedHash(uri, profile.knowledgeModelId) },
                skippedFingerprintLookup = { null },
                parentTagCache = null,
                effectiveExtensions = effectiveExts,
                maxFileSizeBytes = effectiveMaxBytes,
                maxChunksPerFile = if (tuning.maxChunksPerFile <= 0) Int.MAX_VALUE else tuning.maxChunksPerFile,
                chunkWordLimitOverride = tuning.chunkWordLimit,
                chunkWordOverlapOverride = tuning.chunkWordOverlap,
                pdfVisualCaptioningEnabled = tuning.pdfVisualCaptioningEnabled,
                forceAudioTranscription = forceAudioTranscription,
                rescanAll = rescanAll
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (oom: OutOfMemoryError) {
            runCatching { MediaKnowledgeEmbedder.close() }
            return UnifiedKnowledgeIndexer.FileIndexOutcome.FAILED
        } catch (_: Throwable) {
            return UnifiedKnowledgeIndexer.FileIndexOutcome.FAILED
        }

        return when (result) {
            is FileProcessResult.ReadyToSave -> {
                val item = result.pending
                knowledgeStore.saveDocumentWithEmbeddings(
                    doc = item.doc,
                    chunkEmbeddings = item.vectors,
                    modelId = profile.knowledgeModelId,
                    fileFingerprint = item.fileFingerprint,
                    docTitle = item.doc.title
                )
                runCatching {
                    KnowledgeLinkStore.getInstance(appCtx).syncLinksFromText(
                        sourceUri = item.canonicalUri,
                        text = item.doc.fullText
                    )
                }
                UnifiedKnowledgePolicy.fastFingerprintCache[item.fpKey] = item.fileFingerprint
                UnifiedKnowledgeIndexer.FileIndexOutcome.INDEXED
            }
            FileProcessResult.SkippedUnchanged -> UnifiedKnowledgeIndexer.FileIndexOutcome.SKIPPED_UNCHANGED
            FileProcessResult.Failed -> UnifiedKnowledgeIndexer.FileIndexOutcome.FAILED
        }
    }

    private fun canonicalUriFor(file: File, ext: String, isVaultRoot: Boolean): String =
        if (isVaultRoot && (ext == "md" || ext == "markdown" || ext == "org")) {
            KnowledgeUri.forNote(file.absolutePath)
        } else {
            KnowledgeUri.forFile(file.absolutePath)
        }

    private fun loadSnapshot(
        knowledgeStore: MediaKnowledgeStore,
        modelId: String,
        rescanAll: Boolean
    ): KnowledgeIndexSnapshot {
        val existingHashes = knowledgeStore.getIndexedHashes(modelId)
        val existingFingerprints = if (rescanAll) {
            emptyMap()
        } else {
            runCatching { knowledgeStore.getIndexedFingerprints(modelId) }.getOrDefault(emptyMap())
        }
        val failedHashes = if (rescanAll) {
            emptyMap()
        } else {
            runCatching { knowledgeStore.getFailedHashes(modelId) }.getOrDefault(emptyMap())
        }
        val skippedFingerprints = if (rescanAll) {
            emptyMap()
        } else {
            runCatching { knowledgeStore.getSkippedFingerprints(modelId) }.getOrDefault(emptyMap())
        }
        return KnowledgeIndexSnapshot(
            existingHashes = existingHashes,
            existingFingerprints = existingFingerprints,
            failedHashes = failedHashes,
            skippedFingerprints = skippedFingerprints
        )
    }

    private suspend fun processFileForIndexing(
        appCtx: Context,
        file: File,
        isVaultRoot: Boolean,
        profile: com.amresalehin.emre.ai.embeddings.SemanticModelProfile,
        knowledgeStore: MediaKnowledgeStore,
        existingHashLookup: (String) -> String?,
        existingFingerprintLookup: (String) -> String? = { null },
        failedHashLookup: (String) -> String?,
        skippedFingerprintLookup: (String) -> String? = { null },
        parentTagCache: MutableMap<String, List<String>>?,
        effectiveExtensions: Set<String>,
        maxFileSizeBytes: Long,
        maxChunksPerFile: Int,
        chunkWordLimitOverride: Int = 0,
        chunkWordOverlapOverride: Int = KnowledgeIndexingSettings.DEFAULT_CHUNK_WORD_OVERLAP,
        pdfVisualCaptioningEnabled: Boolean = false,
        rescanAll: Boolean = false,
        forceAudioTranscription: Boolean = false
    ): FileProcessResult {
        val ext = SidecarTagCodec.extractFileExtension(file.name)
        val canonicalUri = canonicalUriFor(file, ext, isVaultRoot)
        val fpKey = "${profile.knowledgeModelId}|$canonicalUri"
        val cachedFp = if (rescanAll) {
            null
        } else {
            UnifiedKnowledgePolicy.fastFingerprintCache[fpKey]
                ?: existingFingerprintLookup(canonicalUri)?.takeIf { it.isNotBlank() && existingHashLookup(canonicalUri) != null }
                ?: skippedFingerprintLookup(canonicalUri)?.takeIf { it.isNotBlank() }
        }
        val decision = UnifiedKnowledgePolicy.evaluateFileForIndexing(
            file = file,
            cachedFingerprint = cachedFp,
            allowedExtensions = effectiveExtensions,
            maxFileSizeBytes = maxFileSizeBytes
        )
        if (!decision.shouldIndex) return FileProcessResult.SkippedUnchanged
        val currentFp = UnifiedKnowledgePolicy.fastFingerprint(file)

        if (!rescanAll) {
            val priorFailed = runCatching { failedHashLookup(canonicalUri) }.getOrNull()
            if (priorFailed == currentFp) {
                return FileProcessResult.Failed
            }
        }

        val job = currentCoroutineContext()[Job]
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
                } catch (cancelled: CancellationException) {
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
                FileContentSearchEngine.extractTextForKnowledgeIndexing(file, ext)
            }.getOrNull().orEmpty()
        }

        // Scanned-PDF OCR fallback when embedded PDF text streams are empty or near-empty.
        if (ext == "pdf") {
            currentCoroutineContext().ensureActive()
            if (extractedText.trim().length < PdfOcrExtractor.MIN_EMBEDDED_TEXT_CHARS) {
                val ocrText = UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                    runCatching {
                        PdfOcrExtractor.extractTextFromScannedPdf(
                            context = appCtx,
                            pdfFile = file,
                            shouldContinue = { job == null || job.isActive }
                        )
                    }.getOrDefault("")
                }
                currentCoroutineContext().ensureActive()
                if (ocrText.isNotBlank()) {
                    extractedText = if (extractedText.isBlank()) ocrText else "$extractedText\n\n$ocrText"
                }
            }
            // Opt-in on-device VLM captioning for PDF pages containing charts/diagrams.
            // Unload ONNX embedder first so VLM and embedder never compete for native RAM.
            if (pdfVisualCaptioningEnabled) {
                currentCoroutineContext().ensureActive()
                runCatching { MediaKnowledgeEmbedder.close() }
                val visualCaptions = UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                    runCatching {
                        PdfOcrExtractor.extractVisualDiagramCaptions(
                            context = appCtx,
                            pdfFile = file,
                            maxPages = PdfOcrExtractor.DEFAULT_MAX_PAGES,
                            shouldContinue = { job == null || job.isActive }
                        )
                    }.getOrDefault("")
                }
                currentCoroutineContext().ensureActive()
                if (visualCaptions.isNotBlank()) {
                    extractedText = if (extractedText.isBlank()) visualCaptions else "$extractedText\n\n$visualCaptions"
                }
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
            return FileProcessResult.Failed
        }
        if (extractedText.isBlank() && sidecar?.description.isNullOrBlank() && tags.isEmpty()) {
            UnifiedKnowledgePolicy.fastFingerprintCache[fpKey] = currentFp
            runCatching {
                knowledgeStore.recordSkippedFingerprint(
                    mediaUri = canonicalUri,
                    modelId = profile.knowledgeModelId,
                    fileFingerprint = currentFp
                )
            }
            return FileProcessResult.SkippedUnchanged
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
                return FileProcessResult.SkippedUnchanged
            }
            val failedHash = runCatching { failedHashLookup(canonicalUri) }.getOrNull()
            if (failedHash == doc.contentHash) {
                return FileProcessResult.Failed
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
                try {
                    Result.success(
                        MediaKnowledgeEmbedder.embedBatch(
                            context = appCtx,
                            texts = missingTexts,
                            profile = profile,
                            batchSize = 8,
                            beforeEachBatch = {
                                if (job != null && !job.isActive) {
                                    throw CancellationException("Knowledge embedding cancelled")
                                }
                            }
                        )
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (oom: OutOfMemoryError) {
                    runCatching { MediaKnowledgeEmbedder.close() }
                    Result.failure(oom)
                } catch (t: Throwable) {
                    Result.failure(t)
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
            return FileProcessResult.Failed
        }
        if (vectors.size != doc.chunks.size) return FileProcessResult.Failed
        if (doc.isTruncated) {
            Log.w(
                TAG,
                "Document truncated during indexing: ${file.name} (${doc.chunks.size}/${doc.totalChunksBeforeCap} chunks; raise Chunks Per File in Knowledge Indexing settings)"
            )
        }

        return FileProcessResult.ReadyToSave(
            PendingDocumentWrite(
                doc = doc,
                vectors = vectors,
                fileFingerprint = currentFp,
                fpKey = fpKey,
                canonicalUri = canonicalUri
            )
        )
    }

    suspend fun indexAllKnowledgeRoots(
        context: Context,
        maxFilesPerRoot: Int? = null,
        rescanAll: Boolean = false,
        precomputedTotalFiles: Int? = null,
        initialCompletedFiles: Int = 0,
        beforeEachFile: (suspend () -> Unit)? = null,
        onProgress: (suspend (processed: Int, total: Int, currentName: String) -> Unit)? = null,
        onProgressWithFailures: (suspend (processed: Int, total: Int, failed: Int, currentName: String) -> Unit)? = null
    ): Int {
        val appCtx = context.applicationContext
        val effectiveLimit = maxFilesPerRoot ?: KnowledgeIndexingSettings.load(appCtx).maxFilesPerPass
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val store = MediaKnowledgeStore.getInstance(appCtx)
        if (rescanAll) {
            UnifiedKnowledgePolicy.fastFingerprintCache.clear()
            runCatching {
                val failedKnowledgeUris = store.getFailedHashes(profile.knowledgeModelId).keys.filter {
                    it.startsWith("file://", ignoreCase = true) || it.startsWith("note://", ignoreCase = true)
                }
                if (failedKnowledgeUris.isNotEmpty()) {
                    store.deleteBatch(failedKnowledgeUris, modelId = profile.knowledgeModelId)
                }
                store.clearSkippedForModel(profile.knowledgeModelId)
            }
        }
        val sharedSnapshot = loadSnapshot(store, profile.knowledgeModelId, rescanAll)
        val trackProgress = onProgress != null || onProgressWithFailures != null
        val totalFiles = if (trackProgress) {
            precomputedTotalFiles ?: UnifiedKnowledgeMaintenance.countAllKnowledgeFiles(appCtx, forceRefresh = true)
        } else {
            0
        }
        var completedOrSkipped = 0
        var newlyIndexedTotal = 0
        var failedCount = 0
        var totalIndexed = 0
        val baselineCompleted = if (rescanAll) 0 else initialCompletedFiles.coerceAtLeast(0)

        suspend fun emitProgress(itemName: String) {
            val effectiveCompleted = if (rescanAll) {
                completedOrSkipped
            } else {
                maxOf(completedOrSkipped, baselineCompleted + newlyIndexedTotal)
            }
            val evaluated = effectiveCompleted + failedCount
            val boundedTotal = maxOf(totalFiles, evaluated)
            val boundedProcessed = effectiveCompleted.coerceAtMost(boundedTotal)
            onProgress?.invoke(boundedProcessed, boundedTotal, itemName)
            onProgressWithFailures?.invoke(boundedProcessed, boundedTotal, failedCount, itemName)
        }

        var lastMediaIndexed = 0
        totalIndexed += MediaKnowledgeBridge.indexEligibleMediaIntoKnowledgeStore(
            context = appCtx,
            rescanAll = rescanAll,
            beforeEachItem = beforeEachFile,
            onItemOutcome = if (trackProgress) {
                { itemName, indexedSoFar, failed ->
                    if (failed) {
                        failedCount++
                    } else {
                        completedOrSkipped++
                        if (indexedSoFar > lastMediaIndexed) {
                            newlyIndexedTotal += (indexedSoFar - lastMediaIndexed)
                            lastMediaIndexed = indexedSoFar
                        }
                    }
                    emitProgress(itemName)
                }
            } else {
                null
            }
        )
        val seenPaths = HashSet<String>()
        for ((rootDir, isVault) in KnowledgeVaultManager.getAllKnowledgeRoots(appCtx)) {
            var lastDirIndexed = 0
            totalIndexed += indexDirectoryIntoKnowledgeStore(
                context = appCtx,
                rootDir = rootDir,
                isVaultRoot = isVault,
                maxFilesPerPass = effectiveLimit,
                rescanAll = rescanAll,
                beforeEachFile = beforeEachFile,
                onFileOutcome = if (trackProgress) {
                    { fileName, indexedSoFar, failed ->
                        if (failed) {
                            failedCount++
                        } else {
                            completedOrSkipped++
                            if (indexedSoFar > lastDirIndexed) {
                                newlyIndexedTotal += (indexedSoFar - lastDirIndexed)
                                lastDirIndexed = indexedSoFar
                            }
                        }
                        emitProgress(fileName)
                    }
                } else {
                    null
                },
                seenPaths = seenPaths,
                sharedSnapshot = sharedSnapshot,
                onSkippedBatch = if (trackProgress) {
                    { skippedCount, lastFileName ->
                        completedOrSkipped += skippedCount
                        emitProgress(lastFileName)
                    }
                } else {
                    null
                }
            )
        }
        runCatching { UnifiedKnowledgeMaintenance.pruneStaleDocuments(appCtx) }
        UnifiedKnowledgeMaintenance.invalidateCountCache()
        return totalIndexed
    }
}

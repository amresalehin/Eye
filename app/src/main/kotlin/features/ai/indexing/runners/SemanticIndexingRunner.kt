package com.amresalehin.emre.ai.indexing.runners

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.util.Log
import com.amresalehin.emre.AppNotifications
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_SEMANTIC
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.Companion.TASK_SEMANTIC_MODEL
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.catalog.MediaNoteStore
import com.amresalehin.emre.core.catalog.MediaRepository
import com.amresalehin.emre.core.media.ExifMetadataCache
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.ai.settings.AiMetadataStore
import com.amresalehin.emre.ai.connections.KnowledgeGraphStore
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.ai.ocr.TesseractOcr
import com.amresalehin.emre.ai.embeddings.ClipOnnxEngine
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeDocument
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeDocumentBuilder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelManager
import com.amresalehin.emre.ai.embeddings.SemanticModelProfile
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.notes.KnowledgeKind
import com.amresalehin.emre.notes.KnowledgeLinkStore
import com.amresalehin.emre.notes.KnowledgeUri
import com.amresalehin.emre.search.PlaceLocationResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.yield

/**
 * Executes semantic (CLIP / SigLIP 2 + MediaKnowledgeDocument) indexing and semantic model downloads.
 */
internal class SemanticIndexingRunner(
    private val runnerContext: IndexingRunnerContext
) {
    suspend fun downloadModel(force: Boolean) {
        val appCtx = runnerContext.appContext
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        runnerContext.updateState(
            task = TASK_SEMANTIC_MODEL,
            running = true,
            paused = runnerContext.isPaused(TASK_SEMANTIC_MODEL),
            processed = 0,
            total = 100,
            stage = "connecting",
            error = null
        )
        runnerContext.postProgress(TASK_SEMANTIC_MODEL, profile.displayName, "Connecting…", 0, 100, force = true)

        SemanticModelManager.downloadModel(
            context = appCtx,
            profile = profile,
            force = force,
            onProgress = { done, total ->
                val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
                runnerContext.updateState(
                    task = TASK_SEMANTIC_MODEL,
                    running = true,
                    paused = runnerContext.isPaused(TASK_SEMANTIC_MODEL),
                    processed = pct,
                    total = 100,
                    bytes = done,
                    bytesTotal = total
                )
                val sizeText = if (total > 0L) {
                    "${AppNotifications.formatCompactBytes(done)} / ${AppNotifications.formatCompactBytes(total)}"
                } else {
                    AppNotifications.formatCompactBytes(done)
                }
                runnerContext.postProgress(TASK_SEMANTIC_MODEL, profile.displayName, sizeText, pct, 100)
            },
            onStage = { stg ->
                runnerContext.updateState(task = TASK_SEMANTIC_MODEL, running = true, stage = stg)
                runnerContext.postProgress(
                    TASK_SEMANTIC_MODEL,
                    profile.displayName,
                    when (stg) {
                        "connecting" -> "Connecting…"
                        "verifying" -> "Verifying…"
                        "extracting" -> "Extracting…"
                        "installing" -> "Installing…"
                        "ready" -> "Ready"
                        else -> "Downloading…"
                    },
                    -1,
                    0,
                    force = true
                )
            },
            awaitIfResumed = { runnerContext.awaitResume(TASK_SEMANTIC_MODEL) },
            onDetailedProgress = { prog ->
                val pct = if (prog.totalBytes > 0L) {
                    ((prog.bytesReceived * 100L) / prog.totalBytes).toInt().coerceIn(0, 100)
                } else {
                    0
                }
                runnerContext.updateState(
                    task = TASK_SEMANTIC_MODEL,
                    running = true,
                    paused = runnerContext.isPaused(TASK_SEMANTIC_MODEL),
                    processed = pct,
                    total = 100,
                    stage = prog.stage,
                    bytes = prog.bytesReceived,
                    bytesTotal = prog.totalBytes,
                    speed = prog.speedBytesPerSec,
                    eta = prog.etaSeconds
                )
                if (prog.totalBytes > 0L) {
                    runnerContext.postProgress(
                        TASK_SEMANTIC_MODEL,
                        profile.displayName,
                        "${AppNotifications.formatCompactBytes(prog.bytesReceived)} / ${AppNotifications.formatCompactBytes(prog.totalBytes)}",
                        pct,
                        100
                    )
                }
            }
        )
    }

    suspend fun run(rescanAll: Boolean): String? {
        val appCtx = runnerContext.appContext
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
        runnerContext.updateState(
            task = TASK_SEMANTIC,
            running = true,
            paused = runnerContext.isPaused(TASK_SEMANTIC),
            currentItemName = "Preparing…",
            currentItemStatus = "Scanning library…",
            error = null
        )

        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val hasClip = SemanticModelManager.isInstalled(appCtx, profile)
        val hasKnowledge = SemanticModelManager.isKnowledgeModelInstalled(appCtx, profile)
        check(hasClip) { "${profile.displayName} models are not downloaded yet." }

        val clipStore = SemanticEmbeddingStore.getInstance(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        // Load MediaStore, preferences, and existing index tables in parallel (single DB read each).
        val (rawLoadResult, hiddenUris, binUris, initialClipUris, initialKnowledgeHashes) = coroutineScope {
            val mediaDeferred = async(Dispatchers.IO) {
                runCatching { MediaRepository(appCtx.contentResolver).loadMediaOrThrow() }
            }
            val prefsRepo = PreferencesRepository.getInstance(appCtx)
            val hiddenDeferred = async(Dispatchers.IO) {
                runCatching { prefsRepo.hidden.first() }.getOrDefault(emptySet())
            }
            val binDeferred = async(Dispatchers.IO) {
                runCatching { prefsRepo.bin.first() }.getOrDefault(emptySet())
            }
            val clipDeferred = async(Dispatchers.IO) {
                if (rescanAll) emptySet() else clipStore.getIndexedUris(profile.visionModelId)
            }
            val kbDeferred = async(Dispatchers.IO) {
                if (rescanAll) emptyMap() else knowledgeStore.getIndexedHashes(profile.knowledgeModelId)
            }
            Tuple5(
                mediaDeferred.await(),
                hiddenDeferred.await(),
                binDeferred.await(),
                clipDeferred.await(),
                kbDeferred.await()
            )
        }
        val mediaLoadOk = rawLoadResult.isSuccess
        val visibleMedia = rawLoadResult.getOrNull()
            ?.filterNot { it.isTrashed || it.uri in hiddenUris || it.uri in binUris }
            ?: runnerContext.loadAllVisibleMedia()
        val visibleUriSet = visibleMedia.mapTo(HashSet(visibleMedia.size)) { it.uri }

        val (prunedClipUris, prunedKnowledgeHashes) = if (!rescanAll && mediaLoadOk && visibleUriSet.isNotEmpty()) {
            pruneStaleEmbeddingsFromLoaded(
                appCtx = appCtx,
                clipStore = clipStore,
                knowledgeStore = knowledgeStore,
                profile = profile,
                visibleUriSet = visibleUriSet,
                indexedClipUris = initialClipUris,
                indexedKnowledgeHashes = initialKnowledgeHashes
            )
        } else {
            initialClipUris to initialKnowledgeHashes
        }

        val allMedia = SemanticIndexingSettings.filterMediaForSemanticIndexing(
            context = appCtx,
            media = visibleMedia
        ) { it.relativePath }
        val total = allMedia.size
        if (total == 0) {
            runnerContext.updateState(task = TASK_SEMANTIC, running = false, processed = 0, total = 0, error = null)
            return null
        }

        if (rescanAll) {
            resetForRescan(appCtx, clipStore, knowledgeStore, profile, allMedia)
        }

        val alreadyClip = if (rescanAll) emptySet() else prunedClipUris
        val alreadyFailedClip = if (rescanAll) emptySet() else clipStore.getFailedUris(profile.visionModelId)
        val existingHashes = if (rescanAll) emptyMap() else prunedKnowledgeHashes
        val existingFailedKnowledgeHashes = if (rescanAll) emptyMap() else knowledgeStore.getFailedHashes(profile.knowledgeModelId)

        val pendingVision = allMedia.filter { item ->
            !item.isVideo && (rescanAll || (item.uri !in alreadyClip && item.uri !in alreadyFailedClip))
        }
        val initialCompleted = if (rescanAll) {
            0
        } else {
            allMedia.count { item ->
                val hasKb = !hasKnowledge || item.uri in existingHashes || item.uri in existingFailedKnowledgeHashes
                val hasVis = item.isVideo || item.uri in alreadyClip || item.uri in alreadyFailedClip
                hasKb && hasVis
            }
        }
        var fullyCompleted = initialCompleted
        var visionOnlyDone = 0
        val visionOnlyUris = HashSet<String>(pendingVision.size)
        fun reportedProcessed(): Int {
            val weighted = fullyCompleted + (visionOnlyDone * 3) / 4
            return if (hasKnowledge && fullyCompleted < total) {
                weighted.coerceAtMost((total - 1).coerceAtLeast(0))
            } else {
                weighted.coerceAtMost(total)
            }
        }
        var processed = reportedProcessed()
        var firstError: String? = null
        var fatalFailure: Throwable? = null

        runnerContext.updateState(
            task = TASK_SEMANTIC,
            running = true,
            paused = runnerContext.isPaused(TASK_SEMANTIC),
            processed = processed,
            total = total,
            currentItemName = if (pendingVision.isNotEmpty()) pendingVision.first().name else allMedia.first().name,
            currentItemStatus = if (pendingVision.isNotEmpty()) "Loading visual model…" else "Preparing text index…",
            error = null
        )
        runnerContext.postProgress(TASK_SEMANTIC, "Semantic", "$processed / $total", processed, total, force = true)

        var errorEvents = 0
        var consecutiveStateErrors = 0
        // A lone IllegalStateException or single-item OOM is recoverable; native link / OrtException / 3 consecutive failures are fatal.
        fun isFatalEngineError(err: Throwable): Boolean {
            errorEvents++
            if (err is UnsatisfiedLinkError || err.javaClass.name.contains("OrtException")) return true
            if (err is IllegalStateException) {
                consecutiveStateErrors++
                return consecutiveStateErrors >= 3
            }
            return false
        }

        suspend fun checkPauseAndHeadroom(itemName: String, checkSystemHeadroom: Boolean) {
            currentCoroutineContext().ensureActive()
            val pauseSignal = runnerContext.pauseSignalFor(TASK_SEMANTIC)
            if (pauseSignal.value) {
                runnerContext.updateState(task = TASK_SEMANTIC, running = true, paused = true, processed = processed, total = total, error = firstError)
                runnerContext.refreshAggregateNotification(force = true)
                pauseSignal.first { !it }
                runnerContext.updateState(task = TASK_SEMANTIC, running = true, paused = false, processed = processed, total = total, error = firstError)
                runnerContext.refreshAggregateNotification(force = true)
            }
            if (!checkSystemHeadroom) return
            runnerContext.awaitUiIdle()
            runnerContext.awaitThermalCooldown(
                task = TASK_SEMANTIC,
                delayMs = 5_000L,
                onCooldownStart = {
                    runnerContext.updateState(
                        task = TASK_SEMANTIC,
                        running = true,
                        paused = false,
                        processed = processed,
                        total = total,
                        currentItemName = itemName,
                        currentItemStatus = "Cooling down…",
                        error = firstError
                    )
                },
                onCooldownEnd = {
                    runnerContext.updateState(
                        task = TASK_SEMANTIC,
                        running = true,
                        paused = false,
                        processed = processed,
                        total = total,
                        currentItemName = itemName,
                        currentItemStatus = "",
                        error = firstError
                    )
                }
            )
            runnerContext.awaitMemoryHeadroom(TASK_SEMANTIC)
        }

        // Two-phase streaming: run Vision ONNX alone and close it BEFORE loading Knowledge text ONNX,
        // cutting peak native RSS in half with zero artificial item caps.
        val visionCompletedUris = HashSet<String>(pendingVision.size)
        if (pendingVision.isNotEmpty()) {
            data class PrefetchedVision(val item: MediaItem, val bitmap: Bitmap?, val decodeError: Throwable?)
            val dbWriteBuffer = ArrayList<Pair<String, FloatArray>>(VISION_DB_BATCH_SIZE)
            fun flushVisionDbBuffer() {
                if (dbWriteBuffer.isNotEmpty()) {
                    clipStore.saveEmbeddingsBatch(dbWriteBuffer.toList(), profile.visionModelId)
                    dbWriteBuffer.clear()
                }
            }

            var visitedVision = 0
            try {
                coroutineScope {
                    // Bounded prefetch of tiny targetSize x targetSize bitmaps (~0.2-0.6 MB each, <2.5 MB total)
                    // overlaps disk/EXIF decode with ONNX inference while guaranteeing zero leaks on cancel.
                    val prefetchChannel = Channel<PrefetchedVision>(
                        capacity = VISION_PREFETCH_CAPACITY,
                        onUndeliveredElement = { undelivered ->
                            undelivered.bitmap?.let { if (!it.isRecycled) it.recycle() }
                        }
                    )
                    val producer = launch(Dispatchers.IO) {
                        try {
                            for (item in pendingVision) {
                                currentCoroutineContext().ensureActive()
                                val decoded = runCatching {
                                    UiResponsivenessCoordinator.withBackgroundPriority {
                                        ClipOnnxEngine.decodePreparedBitmap(
                                            context = appCtx,
                                            uri = Uri.parse(item.uri),
                                            targetSize = profile.imageSize,
                                            centerCrop = profile.centerCropImage
                                        )
                                    }
                                }
                                prefetchChannel.send(
                                    PrefetchedVision(
                                        item = item,
                                        bitmap = decoded.getOrNull(),
                                        decodeError = decoded.exceptionOrNull()
                                    )
                                )
                            }
                        } finally {
                            prefetchChannel.close()
                        }
                    }

                    val microBatch = ArrayList<PrefetchedVision>(VISION_INFERENCE_BATCH_SIZE)
                    try {
                        while (true) {
                            val first = prefetchChannel.receiveCatching().getOrNull() ?: break
                            microBatch.clear()
                            microBatch.add(first)
                            // Drain any already-decoded items up to micro-batch size without blocking.
                            while (microBatch.size < VISION_INFERENCE_BATCH_SIZE) {
                                val next = prefetchChannel.tryReceive().getOrNull() ?: break
                                microBatch.add(next)
                            }

                            checkPauseAndHeadroom(microBatch[0].item.name, checkSystemHeadroom = visitedVision % 8 == 0)

                            val validEntries = ArrayList<PrefetchedVision>(microBatch.size)
                            for (entry in microBatch) {
                                val dErr = entry.decodeError
                                if (dErr != null) {
                                    if (dErr is CancellationException) throw dErr
                                    val reason = dErr.localizedMessage ?: dErr.javaClass.simpleName
                                    if (firstError == null) firstError = "Visual encoder: $reason"
                                    clipStore.recordFailure(entry.item.uri, profile.visionModelId, reason)
                                    visionCompletedUris.add(entry.item.uri)
                                } else if (entry.bitmap == null) {
                                    val reason = "Visual encoder: failed to decode ${entry.item.name}"
                                    if (firstError == null) firstError = reason
                                    clipStore.recordFailure(entry.item.uri, profile.visionModelId, reason)
                                    visionCompletedUris.add(entry.item.uri)
                                } else {
                                    validEntries.add(entry)
                                }
                            }

                            if (validEntries.isNotEmpty()) {
                                val errorEventsBefore = errorEvents
                                val bitmaps = validEntries.map { it.bitmap!! }
                                val inferResult = try {
                                    UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                                        UiResponsivenessCoordinator.withBackgroundPriority {
                                            runCatching {
                                                if (bitmaps.size == 1) {
                                                    listOf(ClipOnnxEngine.encodeImageBitmap(appCtx, bitmaps[0], profile))
                                                } else {
                                                    ClipOnnxEngine.encodePreparedBitmapsBatch(appCtx, bitmaps, profile)
                                                }
                                            }
                                        }
                                    }
                                } finally {
                                    for (bmp in bitmaps) {
                                        if (!bmp.isRecycled) bmp.recycle()
                                    }
                                }

                                val err = inferResult.exceptionOrNull()
                                if (err != null) {
                                    if (err is CancellationException) throw err
                                    val reason = err.localizedMessage ?: err.javaClass.simpleName
                                    if (firstError == null) firstError = "Visual encoder: $reason"
                                    Log.e(TAG, "Visual embed failed for batch starting at ${validEntries[0].item.name}", err)
                                    if (err is OutOfMemoryError) {
                                        ClipOnnxEngine.closeVisionSession()
                                        for (entry in validEntries) {
                                            clipStore.recordFailure(entry.item.uri, profile.visionModelId, "Out of memory decoding ${entry.item.name}")
                                            visionCompletedUris.add(entry.item.uri)
                                        }
                                    } else if (isFatalEngineError(err)) {
                                        fatalFailure = err
                                        break
                                    } else {
                                        for (entry in validEntries) {
                                            clipStore.recordFailure(entry.item.uri, profile.visionModelId, reason)
                                            visionCompletedUris.add(entry.item.uri)
                                        }
                                    }
                                } else {
                                    val vecs = inferResult.getOrNull().orEmpty()
                                    for (i in validEntries.indices) {
                                        val entry = validEntries[i]
                                        val vec = vecs.getOrNull(i)
                                        if (vec != null) {
                                            dbWriteBuffer.add(entry.item.uri to vec)
                                        } else {
                                            val reason = "Visual encoder: failed to encode ${entry.item.name}"
                                            if (firstError == null) firstError = reason
                                            clipStore.recordFailure(entry.item.uri, profile.visionModelId, reason)
                                        }
                                        visionCompletedUris.add(entry.item.uri)
                                    }
                                }
                                if (errorEvents == errorEventsBefore) consecutiveStateErrors = 0
                            }

                            if (dbWriteBuffer.size >= VISION_DB_BATCH_SIZE) {
                                flushVisionDbBuffer()
                            }

                            for (entry in microBatch) {
                                val hasKbDone = !hasKnowledge || (!rescanAll && (entry.item.uri in existingHashes || entry.item.uri in existingFailedKnowledgeHashes))
                                if (hasKbDone) {
                                    fullyCompleted = (fullyCompleted + 1).coerceAtMost(total)
                                } else if (visionOnlyUris.add(entry.item.uri)) {
                                    visionOnlyDone++
                                }
                                visitedVision++
                            }
                            processed = reportedProcessed()
                            val lastItemName = microBatch.last().item.name
                            yield()
                            runnerContext.updateState(
                                task = TASK_SEMANTIC,
                                running = true,
                                paused = runnerContext.isPaused(TASK_SEMANTIC),
                                processed = processed,
                                total = total,
                                currentItemName = lastItemName,
                                currentItemStatus = "Visual indexing ($visitedVision/${pendingVision.size})",
                                error = firstError
                            )
                            runnerContext.postProgress(TASK_SEMANTIC, "Semantic", "$processed / $total", processed, total)
                        }
                    } finally {
                        producer.cancel()
                        while (true) {
                            val leftover = prefetchChannel.tryReceive().getOrNull() ?: break
                            leftover.bitmap?.let { if (!it.isRecycled) it.recycle() }
                        }
                    }
                }
            } finally {
                runCatching { flushVisionDbBuffer() }
                // Immediately free vision ONNX native memory before Phase 2
                ClipOnnxEngine.closeVisionSession()
            }
        }

        // Phase 2: Knowledge text embedding with bulk metadata load, cross-document chunk batching,
        // and batched SQLite/FTS5 commits (zero N+1 queries and zero artificial item caps).
        if (hasKnowledge && fatalFailure == null) {
            runnerContext.updateState(
                task = TASK_SEMANTIC,
                running = true,
                paused = runnerContext.isPaused(TASK_SEMANTIC),
                processed = processed,
                total = total,
                currentItemStatus = "Preparing text index…",
                error = firstError
            )
            val (metadata, cachedLocationsForKnowledge, allOcrTexts, allNotes, synthesizedMediaUris) = coroutineScope {
                val metaDef = async(Dispatchers.IO) { snapshotAuxiliaryMetadata(appCtx, allMedia) }
                val locDef = async(Dispatchers.IO) {
                    PlaceLocationResolver.hydrateFromDisk(appCtx)
                    runCatching { PhotoMapLocationCache.getInstance(appCtx).loadAll() }.getOrDefault(emptyMap())
                }
                val ocrDef = async(Dispatchers.IO) { TesseractOcr.readAllCachedTexts(appCtx) }
                val notesDef = async(Dispatchers.IO) {
                    runCatching { MediaNoteStore.getInstance(appCtx).getAllNotes() }.getOrDefault(emptyMap())
                }
                val synthDef = async(Dispatchers.IO) {
                    runCatching {
                        knowledgeStore.listIndexedDocuments(
                            modelId = profile.knowledgeModelId,
                            onlyFilesAndNotes = false,
                            limit = Int.MAX_VALUE
                        ).filter {
                            com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isSynthesizedMediaFingerprint(it.fileFingerprint)
                        }.mapTo(HashSet()) { it.mediaUri }
                    }.getOrDefault(emptySet())
                }
                Tuple5(metaDef.await(), locDef.await(), ocrDef.await(), notesDef.await(), synthDef.await())
            }

            val pendingDocBatch = ArrayList<Pair<MediaItem, MediaKnowledgeDocument>>(KNOWLEDGE_DOC_BATCH_SIZE)
            var pendingChunkCount = 0

            suspend fun flushKnowledgeDocBatch() {
                if (pendingDocBatch.isEmpty()) return
                val batchSnapshot = pendingDocBatch.toList()
                pendingDocBatch.clear()
                pendingChunkCount = 0

                val flatChunks = ArrayList<String>(batchSnapshot.sumOf { it.second.chunks.size })
                for ((_, doc) in batchSnapshot) {
                    flatChunks.addAll(doc.chunks)
                }

                val errorEventsBefore = errorEvents
                var knowledgeErrReason: String? = null
                val batchResult = UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                    UiResponsivenessCoordinator.withBackgroundPriority {
                        runCatching {
                            MediaKnowledgeEmbedder.embedBatch(
                                context = appCtx,
                                texts = flatChunks,
                                profile = profile,
                                batchSize = KNOWLEDGE_CHUNK_BATCH_SIZE
                            )
                        }
                    }
                }
                val err = batchResult.exceptionOrNull()
                if (err != null) {
                    if (err is CancellationException) throw err
                    knowledgeErrReason = err.localizedMessage ?: err.javaClass.simpleName
                    if (firstError == null) firstError = "Knowledge embedder: $knowledgeErrReason"
                    Log.e(TAG, "Knowledge batch embed failed (${batchSnapshot.size} docs)", err)
                    if (err is OutOfMemoryError) {
                        MediaKnowledgeEmbedder.close()
                    } else if (isFatalEngineError(err)) {
                        fatalFailure = err
                        return
                    }
                    for ((item, doc) in batchSnapshot) {
                        knowledgeStore.recordFailure(
                            mediaUri = item.uri,
                            modelId = profile.knowledgeModelId,
                            contentHash = doc.contentHash,
                            reason = knowledgeErrReason ?: "Knowledge embed failed"
                        )
                    }
                } else {
                    val flatVecs = batchResult.getOrNull().orEmpty()
                    val readyToSave = ArrayList<Triple<MediaKnowledgeDocument, List<FloatArray>, String>>(batchSnapshot.size)
                    var cursor = 0
                    for ((item, doc) in batchSnapshot) {
                        val count = doc.chunks.size
                        val slice = if (cursor + count <= flatVecs.size) {
                            flatVecs.subList(cursor, cursor + count).filterNotNull()
                        } else {
                            emptyList()
                        }
                        cursor += count
                        if (slice.size != count) {
                            knowledgeStore.recordFailure(
                                mediaUri = item.uri,
                                modelId = profile.knowledgeModelId,
                                contentHash = doc.contentHash,
                                reason = "Incomplete chunk embeddings"
                            )
                        } else {
                            readyToSave.add(Triple(doc, slice, ""))
                        }
                    }
                    if (readyToSave.isNotEmpty()) {
                        knowledgeStore.saveDocumentsBatch(readyToSave, modelId = profile.knowledgeModelId)
                    }
                }
                if (errorEvents == errorEventsBefore) consecutiveStateErrors = 0
            }



            var visitedKnowledge = 0
            try {
                for (item in allMedia) {
                    checkPauseAndHeadroom(item.name, checkSystemHeadroom = visitedKnowledge % 16 == 0)
                    val wasAlreadyCounted = !rescanAll &&
                        (item.uri in existingHashes || item.uri in existingFailedKnowledgeHashes) &&
                        (item.isVideo || item.uri in alreadyClip || item.uri in alreadyFailedClip || item.uri in visionCompletedUris)

                    if (item.uri in synthesizedMediaUris) {
                        val clipDone = item.isVideo || item.uri in alreadyClip || item.uri in alreadyFailedClip || item.uri in visionCompletedUris
                        if (clipDone && !wasAlreadyCounted) {
                            if (visionOnlyUris.remove(item.uri)) visionOnlyDone = (visionOnlyDone - 1).coerceAtLeast(0)
                            fullyCompleted = (fullyCompleted + 1).coerceAtMost(total)
                            processed = reportedProcessed()
                        }
                        visitedKnowledge++
                        continue
                    }

                    val ocrText = allOcrTexts[item.uri]
                    val people = buildList {
                        addAll(metadata.namedPeopleByUri[item.uri].orEmpty())
                        addAll(metadata.customPeopleMap[item.uri].orEmpty())
                    }
                    val effectivePlace = PlaceLocationResolver.getCachedEffectivePlace(appCtx, item.uri, cachedLocationsForKnowledge)
                    val doc = MediaKnowledgeDocumentBuilder.build(
                        item = item,
                        placeName = effectivePlace,
                        peopleNames = people,
                        faceCount = metadata.faceCounts[item.uri] ?: 0,
                        albumNames = metadata.albumsByUri[item.uri].orEmpty(),
                        customTags = metadata.customTagsMap[item.uri].orEmpty(),
                        isFavorite = item.uri in metadata.favourites,
                        ocrText = ocrText,
                        aiAnalysis = metadata.aiAnalyses[item.uri],
                        exif = metadata.exifMap[item.uri],
                        userNote = allNotes[item.uri].orEmpty(),
                        chunkWordLimit = profile.chunkWordLimit,
                        chunkWordOverlap = profile.chunkWordOverlap
                    )
                    if (rescanAll || (existingHashes[item.uri] != doc.contentHash && existingFailedKnowledgeHashes[item.uri] != doc.contentHash)) {
                        pendingDocBatch.add(item to doc)
                        pendingChunkCount += doc.chunks.size
                        if (pendingChunkCount >= KNOWLEDGE_CHUNK_BATCH_SIZE || pendingDocBatch.size >= KNOWLEDGE_DOC_BATCH_SIZE) {
                            flushKnowledgeDocBatch()
                            if (fatalFailure != null) break
                        }
                    }

                    val clipDone = item.isVideo || item.uri in alreadyClip || item.uri in alreadyFailedClip || item.uri in visionCompletedUris
                    if (clipDone && !wasAlreadyCounted) {
                        if (visionOnlyUris.remove(item.uri)) visionOnlyDone = (visionOnlyDone - 1).coerceAtLeast(0)
                        fullyCompleted = (fullyCompleted + 1).coerceAtMost(total)
                        processed = reportedProcessed()
                    }
                    visitedKnowledge++
                    if (visitedKnowledge % 8 == 0) yield()
                    if (visitedKnowledge <= 5 || visitedKnowledge % 4 == 0 || visitedKnowledge == total) {
                        runnerContext.updateState(
                            task = TASK_SEMANTIC,
                            running = true,
                            paused = runnerContext.isPaused(TASK_SEMANTIC),
                            processed = processed,
                            total = total,
                            currentItemName = item.name,
                            currentItemStatus = "Text indexing ($visitedKnowledge/$total)",
                            error = firstError
                        )
                        runnerContext.postProgress(TASK_SEMANTIC, "Semantic", "$processed / $total", processed, total)
                    }
                }
                if (fatalFailure == null && pendingDocBatch.isNotEmpty()) {
                    flushKnowledgeDocBatch()
                }
            } finally {
                MediaKnowledgeEmbedder.close()
            }
        }

        return firstError
    }

    private fun pruneStaleEmbeddingsFromLoaded(
        appCtx: Context,
        clipStore: SemanticEmbeddingStore,
        knowledgeStore: MediaKnowledgeStore,
        profile: SemanticModelProfile,
        visibleUriSet: Set<String>,
        indexedClipUris: Set<String>,
        indexedKnowledgeHashes: Map<String, String>
    ): Pair<Set<String>, Map<String, String>> {
        val staleClipUris = indexedClipUris.filter { it !in visibleUriSet }
        val cleanClipUris = if (staleClipUris.isNotEmpty()) {
            clipStore.deleteBatch(staleClipUris, profile.visionModelId)
            indexedClipUris - staleClipUris.toSet()
        } else {
            indexedClipUris
        }
        val staleKnowledgeUris = indexedKnowledgeHashes.keys.filter { uri ->
            KnowledgeUri.kindOf(uri) == KnowledgeKind.MEDIA && uri !in visibleUriSet
        }
        val cleanKnowledgeHashes = if (staleKnowledgeUris.isNotEmpty()) {
            knowledgeStore.deleteBatch(staleKnowledgeUris, profile.knowledgeModelId)
            runCatching { KnowledgeLinkStore.getInstance(appCtx).deleteSources(staleKnowledgeUris) }
            indexedKnowledgeHashes - staleKnowledgeUris.toSet()
        } else {
            indexedKnowledgeHashes
        }
        return cleanClipUris to cleanKnowledgeHashes
    }

    private data class Tuple5<A, B, C, D, E>(val first: A, val second: B, val third: C, val fourth: D, val fifth: E)

    private fun resetForRescan(
        appCtx: Context,
        clipStore: SemanticEmbeddingStore,
        knowledgeStore: MediaKnowledgeStore,
        profile: SemanticModelProfile,
        allMedia: List<MediaItem>
    ) {
        val synthMediaUris = runCatching {
            knowledgeStore.listIndexedDocuments(
                modelId = profile.knowledgeModelId,
                onlyFilesAndNotes = false,
                limit = Int.MAX_VALUE
            ).filter {
                com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isSynthesizedMediaFingerprint(it.fileFingerprint)
            }.mapTo(HashSet()) { it.mediaUri }
        }.getOrDefault(emptySet())
        if (SemanticIndexingSettings.isIndexAllFolders(appCtx)) {
            clipStore.clearForModel(profile.visionModelId)
            val mediaOnlyUris = knowledgeStore.getIndexedHashes(profile.knowledgeModelId).keys.filter { uri ->
                KnowledgeUri.kindOf(uri) == KnowledgeKind.MEDIA && uri !in synthMediaUris
            }
            if (mediaOnlyUris.isNotEmpty()) {
                knowledgeStore.deleteBatch(mediaOnlyUris, profile.knowledgeModelId)
            }
        } else {
            val scopedUris = allMedia.map { it.uri }
            clipStore.deleteBatch(scopedUris, profile.visionModelId)
            val nonSynthScoped = scopedUris.filterNot { it in synthMediaUris }
            if (nonSynthScoped.isNotEmpty()) {
                knowledgeStore.deleteBatch(nonSynthScoped, profile.knowledgeModelId)
            }
        }
    }

    private suspend fun snapshotAuxiliaryMetadata(
        appCtx: Context,
        allMedia: List<MediaItem>
    ): AuxiliaryMediaMetadata {
        val prefsRepo = PreferencesRepository.getInstance(appCtx)
        val favourites = runCatching { prefsRepo.favourites.first() }.getOrDefault(emptySet())
        val customTagsMap = runCatching { prefsRepo.customTagsMap.first() }.getOrDefault(emptyMap())
        val customPeopleMap = runCatching { prefsRepo.customPeopleMap.first() }.getOrDefault(emptyMap())
        val customAlbums = runCatching { prefsRepo.customAlbums.first() }.getOrDefault(emptyList())
        val albumsByUri = HashMap<String, MutableList<String>>()
        for (album in customAlbums) {
            for (u in album.mediaUris) {
                albumsByUri.getOrPut(u) { mutableListOf() }.add(album.name)
            }
        }
        val aiAnalyses = runCatching { AiMetadataStore.getInstance(appCtx).getAllCompleted() }.getOrDefault(emptyMap())
        val exifMap = runCatching { ExifMetadataCache.getInstance(appCtx).loadAll() }.getOrDefault(emptyMap())
        val faceStore = FaceClusterStore.getInstance(appCtx)
        val activeFaceEngine = FaceRecognitionSettings.getActiveEngine(appCtx)
        val faceCounts = runCatching { faceStore.getFaceCountsByMediaUri(activeFaceEngine) }.getOrDefault(emptyMap())
        val namedPeopleByUri = HashMap<String, MutableList<String>>()
        runCatching {
            val summaries = faceStore.loadVisiblePeopleCached(activeFaceEngine)
                .filter { it.isNamed && it.displayName.isNotBlank() }
            val index = faceStore.personMediaIndex(activeFaceEngine, allMedia.filterNot { it.isVideo }.map { it.uri })
            for (summary in summaries) {
                index[summary.id]?.mediaUris?.forEach { uri ->
                    namedPeopleByUri.getOrPut(uri) { mutableListOf() }.add(summary.displayName)
                }
            }
        }
        return AuxiliaryMediaMetadata(
            favourites = favourites,
            customTagsMap = customTagsMap,
            customPeopleMap = customPeopleMap,
            albumsByUri = albumsByUri,
            aiAnalyses = aiAnalyses,
            exifMap = exifMap,
            faceCounts = faceCounts,
            namedPeopleByUri = namedPeopleByUri
        )
    }

    private class AuxiliaryMediaMetadata(
        val favourites: Set<String>,
        val customTagsMap: Map<String, Set<String>>,
        val customPeopleMap: Map<String, Set<String>>,
        val albumsByUri: Map<String, List<String>>,
        val aiAnalyses: Map<String, com.amresalehin.emre.ai.settings.AiMediaAnalysis>,
        val exifMap: Map<String, ExifMetadataCache.CachedExif>,
        val faceCounts: Map<String, Int>,
        val namedPeopleByUri: Map<String, List<String>>
    )

    companion object {
        private const val TAG = "SemanticIndexingRunner"
        private const val VISION_PREFETCH_CAPACITY = 4
        private const val VISION_INFERENCE_BATCH_SIZE = 4
        private const val VISION_DB_BATCH_SIZE = 16
        private const val KNOWLEDGE_DOC_BATCH_SIZE = 16
        private const val KNOWLEDGE_CHUNK_BATCH_SIZE = 24
    }
}

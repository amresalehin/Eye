package com.amresalehin.emre.ai.indexing.runners

import android.content.Context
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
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
            error = null
        )

        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val hasClip = SemanticModelManager.isInstalled(appCtx, profile)
        val hasKnowledge = SemanticModelManager.isKnowledgeModelInstalled(appCtx, profile)
        check(hasClip) { "${profile.displayName} models are not downloaded yet." }

        val clipStore = SemanticEmbeddingStore.getInstance(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        // Single MediaStore scan (eliminates previous double loadMedia() RAM spike)
        val rawLoadResult = runCatching { MediaRepository(appCtx.contentResolver).loadMediaOrThrow() }
        val mediaLoadOk = rawLoadResult.isSuccess
        val prefsRepo = PreferencesRepository.getInstance(appCtx)
        val hiddenUris = runCatching { prefsRepo.hidden.first() }.getOrDefault(emptySet())
        val binUris = runCatching { prefsRepo.bin.first() }.getOrDefault(emptySet())
        val visibleMedia = rawLoadResult.getOrNull()
            ?.filterNot { it.isTrashed || it.uri in hiddenUris || it.uri in binUris }
            ?: runnerContext.loadAllVisibleMedia()
        val visibleUriSet = visibleMedia.mapTo(HashSet(visibleMedia.size)) { it.uri }

        if (mediaLoadOk && visibleUriSet.isNotEmpty()) {
            pruneStaleEmbeddings(appCtx, clipStore, knowledgeStore, profile, visibleUriSet)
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

        val alreadyClip = if (rescanAll) emptySet() else clipStore.getIndexedUris(profile.visionModelId)
        val alreadyFailedClip = if (rescanAll) emptySet() else clipStore.getFailedUris(profile.visionModelId)
        val existingHashes = if (rescanAll) emptyMap() else knowledgeStore.getIndexedHashes(profile.knowledgeModelId)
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
        var processed = initialCompleted
        var firstError: String? = null
        var fatalFailure: Throwable? = null

        runnerContext.updateState(
            task = TASK_SEMANTIC,
            running = true,
            paused = runnerContext.isPaused(TASK_SEMANTIC),
            processed = processed,
            total = total,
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

        suspend fun checkPauseAndHeadroom(itemName: String) {
            currentCoroutineContext().ensureActive()
            runnerContext.awaitUiIdle()
            val pauseSignal = runnerContext.pauseSignalFor(TASK_SEMANTIC)
            if (pauseSignal.value) {
                runnerContext.updateState(task = TASK_SEMANTIC, running = true, paused = true, processed = processed, total = total, error = firstError)
                runnerContext.refreshAggregateNotification(force = true)
                pauseSignal.first { !it }
                runnerContext.updateState(task = TASK_SEMANTIC, running = true, paused = false, processed = processed, total = total, error = firstError)
                runnerContext.refreshAggregateNotification(force = true)
            }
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
            var visitedVision = 0
            try {
                for (item in pendingVision) {
                    checkPauseAndHeadroom(item.name)
                    val errorEventsBefore = errorEvents
                    val result = UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                        runCatching { ClipOnnxEngine.encodeImageUri(appCtx, Uri.parse(item.uri), profile) }
                    }
                    val err = result.exceptionOrNull()
                    if (err != null) {
                        if (err is CancellationException) throw err
                        val reason = err.localizedMessage ?: err.javaClass.simpleName
                        if (firstError == null) firstError = "Visual encoder: $reason"
                        Log.e(TAG, "Visual embed failed for ${item.name}", err)
                        if (err is OutOfMemoryError) {
                            ClipOnnxEngine.closeVisionSession()
                            clipStore.recordFailure(item.uri, profile.visionModelId, "Out of memory decoding ${item.name}")
                            visionCompletedUris.add(item.uri)
                        } else if (isFatalEngineError(err)) {
                            fatalFailure = err
                            break
                        } else {
                            clipStore.recordFailure(item.uri, profile.visionModelId, reason)
                            visionCompletedUris.add(item.uri)
                        }
                    } else {
                        val vec = result.getOrNull()
                        if (vec != null) {
                            clipStore.saveEmbedding(item.uri, vec, profile.visionModelId)
                        } else {
                            val reason = "Visual encoder: failed to decode ${item.name}"
                            if (firstError == null) firstError = reason
                            clipStore.recordFailure(item.uri, profile.visionModelId, reason)
                        }
                        visionCompletedUris.add(item.uri)
                    }
                    if (errorEvents == errorEventsBefore) consecutiveStateErrors = 0
                    val hasKbDone = !hasKnowledge || (!rescanAll && (item.uri in existingHashes || item.uri in existingFailedKnowledgeHashes))
                    if (hasKbDone) {
                        processed = (processed + 1).coerceAtMost(total)
                    }
                    visitedVision++
                    yield()
                    if (visitedVision <= 5 || visitedVision % 4 == 0 || visitedVision == pendingVision.size) {
                        runnerContext.updateState(
                            task = TASK_SEMANTIC,
                            running = true,
                            paused = runnerContext.isPaused(TASK_SEMANTIC),
                            processed = processed,
                            total = total,
                            currentItemName = item.name,
                            error = firstError
                        )
                        runnerContext.postProgress(TASK_SEMANTIC, "Semantic", "$processed / $total", processed, total)
                    }
                }
            } finally {
                // Immediately free vision ONNX native memory before Phase 2
                ClipOnnxEngine.closeVisionSession()
            }
        }

        // Phase 2: Knowledge text embedding (metadata loaded only if needed, then GC-eligible after phase)
        if (hasKnowledge && fatalFailure == null) {
            val metadata = snapshotAuxiliaryMetadata(appCtx, allMedia)
            PlaceLocationResolver.hydrateFromDisk(appCtx)
            val cachedLocationsForKnowledge = runCatching {
                PhotoMapLocationCache.getInstance(appCtx).loadAll()
            }.getOrDefault(emptyMap())
            var visitedKnowledge = 0
            try {
                for (item in allMedia) {
                    checkPauseAndHeadroom(item.name)
                    val errorEventsBefore = errorEvents
                    val wasAlreadyCounted = !rescanAll &&
                        (item.uri in existingHashes || item.uri in existingFailedKnowledgeHashes) &&
                        (item.isVideo || item.uri in alreadyClip || item.uri in alreadyFailedClip || item.uri in visionCompletedUris)

                    val ocrText = runCatching { TesseractOcr.readCachedResult(appCtx, Uri.parse(item.uri)) }.getOrNull()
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
                        userNote = MediaNoteStore.getInstance(appCtx).getNote(item.uri),
                        chunkWordLimit = profile.chunkWordLimit,
                        chunkWordOverlap = profile.chunkWordOverlap
                    )
                    if (rescanAll || (existingHashes[item.uri] != doc.contentHash && existingFailedKnowledgeHashes[item.uri] != doc.contentHash)) {
                        var knowledgeErrReason: String? = null
                        val batchResult = UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                            runCatching { MediaKnowledgeEmbedder.embedBatch(appCtx, doc.chunks, profile, batchSize = 8) }
                        }
                        val err = batchResult.exceptionOrNull()
                        val chunkVecs = if (err != null) {
                            if (err is CancellationException) throw err
                            knowledgeErrReason = err.localizedMessage ?: err.javaClass.simpleName
                            if (firstError == null) firstError = "Knowledge embedder: $knowledgeErrReason"
                            Log.e(TAG, "Knowledge embed failed for ${item.name}", err)
                            if (err is OutOfMemoryError) {
                                MediaKnowledgeEmbedder.close()
                            } else if (isFatalEngineError(err)) {
                                fatalFailure = err
                            }
                            emptyList()
                        } else {
                            batchResult.getOrNull().orEmpty().filterNotNull()
                        }
                        if (fatalFailure != null) break
                        if (chunkVecs.size != doc.chunks.size) {
                            knowledgeStore.recordFailure(
                                mediaUri = item.uri,
                                modelId = profile.knowledgeModelId,
                                contentHash = doc.contentHash,
                                reason = knowledgeErrReason ?: "Incomplete chunk embeddings"
                            )
                        } else {
                            knowledgeStore.saveDocumentWithEmbeddings(
                                doc = doc,
                                chunkEmbeddings = chunkVecs,
                                modelId = profile.knowledgeModelId
                            )
                            upsertKnowledgeGraphForPhoto(appCtx, item, effectivePlace, people, metadata)
                        }
                    }

                    if (errorEvents == errorEventsBefore) consecutiveStateErrors = 0
                    val clipDone = item.isVideo || item.uri in alreadyClip || item.uri in alreadyFailedClip || item.uri in visionCompletedUris
                    if (clipDone && !wasAlreadyCounted) {
                        processed = (processed + 1).coerceAtMost(total)
                    }
                    visitedKnowledge++
                    yield()
                    if (visitedKnowledge <= 5 || visitedKnowledge % 4 == 0 || visitedKnowledge == total) {
                        runnerContext.updateState(
                            task = TASK_SEMANTIC,
                            running = true,
                            paused = runnerContext.isPaused(TASK_SEMANTIC),
                            processed = processed,
                            total = total,
                            currentItemName = item.name,
                            error = firstError
                        )
                        runnerContext.postProgress(TASK_SEMANTIC, "Semantic", "$processed / $total", processed, total)
                    }
                }
            } finally {
                MediaKnowledgeEmbedder.close()
            }
        }

        return firstError
    }

    private fun pruneStaleEmbeddings(
        appCtx: Context,
        clipStore: SemanticEmbeddingStore,
        knowledgeStore: MediaKnowledgeStore,
        profile: SemanticModelProfile,
        visibleUriSet: Set<String>
    ) {
        val staleClipUris = clipStore.getIndexedUris(profile.visionModelId).filter { it !in visibleUriSet }
        if (staleClipUris.isNotEmpty()) {
            clipStore.deleteBatch(staleClipUris, profile.visionModelId)
        }
        val staleKnowledgeUris = knowledgeStore.getIndexedHashes(profile.knowledgeModelId).keys.filter { uri ->
            KnowledgeUri.kindOf(uri) == KnowledgeKind.MEDIA && uri !in visibleUriSet
        }
        if (staleKnowledgeUris.isNotEmpty()) {
            knowledgeStore.deleteBatch(staleKnowledgeUris, profile.knowledgeModelId)
            runCatching { KnowledgeLinkStore.getInstance(appCtx).deleteSources(staleKnowledgeUris) }
        }
    }

    private fun resetForRescan(
        appCtx: Context,
        clipStore: SemanticEmbeddingStore,
        knowledgeStore: MediaKnowledgeStore,
        profile: SemanticModelProfile,
        allMedia: List<MediaItem>
    ) {
        if (SemanticIndexingSettings.isIndexAllFolders(appCtx)) {
            clipStore.clearForModel(profile.visionModelId)
            val mediaOnlyUris = knowledgeStore.getIndexedHashes(profile.knowledgeModelId).keys.filter { uri ->
                KnowledgeUri.kindOf(uri) == KnowledgeKind.MEDIA
            }
            if (mediaOnlyUris.isNotEmpty()) {
                knowledgeStore.deleteBatch(mediaOnlyUris, profile.knowledgeModelId)
            }
        } else {
            val scopedUris = allMedia.map { it.uri }
            clipStore.deleteBatch(scopedUris, profile.visionModelId)
            knowledgeStore.deleteBatch(scopedUris, profile.knowledgeModelId)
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

    private fun upsertKnowledgeGraphForPhoto(
        appCtx: Context,
        item: MediaItem,
        effectivePlace: String?,
        people: List<String>,
        metadata: AuxiliaryMediaMetadata
    ) {
        runCatching {
            val kg = KnowledgeGraphStore.getInstance(appCtx)
            val effectiveTs = if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L
            val exifInfo = metadata.exifMap[item.uri]
            val aiInfo = metadata.aiAnalyses[item.uri]
            kg.upsertPhotoExifGraph(
                mediaUri = item.uri,
                displayName = item.name,
                dateTakenMillis = effectiveTs,
                placeName = effectivePlace,
                cameraModel = exifInfo?.cameraDisplayName?.takeIf { it.isNotBlank() },
                peopleNames = people
            )
            val visualConcepts = buildList {
                addAll(metadata.customTagsMap[item.uri].orEmpty())
                if (aiInfo != null && aiInfo.isCompleted) {
                    addAll(aiInfo.tags)
                    addAll(aiInfo.suggestedCollections)
                }
            }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            if (visualConcepts.isNotEmpty() || !aiInfo?.description.isNullOrBlank()) {
                kg.linkVisualEntitiesToPhoto(
                    mediaUri = item.uri,
                    concepts = visualConcepts,
                    summaryDescription = aiInfo?.description
                )
            }
        }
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
    }
}

package com.amresalehin.emregallery.intelligence.indexing.runners

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.util.Log
import com.amresalehin.emregallery.AppNotifications
import com.amresalehin.emregallery.IndexingForegroundService.Companion.TASK_SEMANTIC
import com.amresalehin.emregallery.IndexingForegroundService.Companion.TASK_SEMANTIC_MODEL
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.catalog.MediaNoteStore
import com.amresalehin.emregallery.core.catalog.MediaRepository
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.intelligence.graph.KnowledgeGraphStore
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingRunnerContext
import com.amresalehin.emregallery.intelligence.ocr.TesseractOcr
import com.amresalehin.emregallery.intelligence.semantic.ClipOnnxEngine
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeDocumentBuilder
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelManager
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.pkm.vault.KnowledgeKind
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkStore
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri
import com.amresalehin.emregallery.search.PlaceLocationResolver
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
        val mediaLoadOk = runCatching { MediaRepository(appCtx.contentResolver).loadMediaOrThrow() }.isSuccess
        val visibleMedia = runnerContext.loadAllVisibleMedia()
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

        val metadata = snapshotAuxiliaryMetadata(appCtx, allMedia)
        val alreadyClip = if (rescanAll) emptySet() else clipStore.getIndexedUris(profile.visionModelId)
        val alreadyFailedClip = if (rescanAll) emptySet() else clipStore.getFailedUris(profile.visionModelId)
        val existingHashes = if (rescanAll) emptyMap() else knowledgeStore.getIndexedHashes(profile.knowledgeModelId)
        val existingFailedKnowledgeHashes = if (rescanAll) emptyMap() else knowledgeStore.getFailedHashes(profile.knowledgeModelId)
        val powerManager = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager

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
        var visited = 0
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
        // A lone IllegalStateException (e.g. one undecodable image) is not fatal; three in a row is.
        fun isFatalEngineError(err: Throwable): Boolean {
            errorEvents++
            if (err is UnsatisfiedLinkError || err is OutOfMemoryError || err.javaClass.name.contains("OrtException")) return true
            if (err is IllegalStateException) {
                consecutiveStateErrors++
                return consecutiveStateErrors >= 3
            }
            return false
        }

        PlaceLocationResolver.hydrateFromDisk(appCtx)
        val cachedLocationsForKnowledge = runCatching {
            PhotoMapLocationCache.getInstance(appCtx).loadAll()
        }.getOrDefault(emptyMap())

        try {
            for (item in allMedia) {
                currentCoroutineContext().ensureActive()
                val errorEventsBefore = errorEvents
                runnerContext.awaitUiIdle()

                val pauseSignal = runnerContext.pauseSignalFor(TASK_SEMANTIC)
                if (pauseSignal.value) {
                    runnerContext.updateState(task = TASK_SEMANTIC, running = true, paused = true, processed = processed, total = total, error = firstError)
                    runnerContext.refreshAggregateNotification(force = true)
                    pauseSignal.first { !it }
                    runnerContext.updateState(task = TASK_SEMANTIC, running = true, paused = false, processed = processed, total = total, error = firstError)
                    runnerContext.refreshAggregateNotification(force = true)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
                    var thermalChecks = 0
                    while (powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE && thermalChecks < 12) {
                        currentCoroutineContext().ensureActive()
                        runnerContext.updateState(
                            task = TASK_SEMANTIC,
                            running = true,
                            paused = false,
                            processed = processed,
                            total = total,
                            currentItemName = item.name,
                            currentItemStatus = "Cooling down…",
                            error = firstError
                        )
                        delay(5_000L)
                        thermalChecks++
                    }
                }

                val wasAlreadyCounted = !rescanAll &&
                    (!hasKnowledge || item.uri in existingHashes || item.uri in existingFailedKnowledgeHashes) &&
                    (item.isVideo || item.uri in alreadyClip || item.uri in alreadyFailedClip)

                // 1. Build & embed unified MediaKnowledgeDocument if new or metadata changed.
                var knowledgeOk = !hasKnowledge
                if (hasKnowledge) {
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
                        val chunkVecs = ArrayList<FloatArray>(doc.chunks.size)
                        var knowledgeErrReason: String? = null
                        for (chunk in doc.chunks) {
                            val result = runCatching { MediaKnowledgeEmbedder.embedText(appCtx, chunk, profile) }
                            val err = result.exceptionOrNull()
                            if (err != null) {
                                if (err is CancellationException) throw err
                                knowledgeErrReason = err.localizedMessage ?: err.javaClass.simpleName
                                if (firstError == null) firstError = "Knowledge embedder: $knowledgeErrReason"
                                Log.e(TAG, "Knowledge embed failed for ${item.name}", err)
                                if (isFatalEngineError(err)) {
                                    fatalFailure = err
                                    break
                                }
                                break
                            }
                            val vec = result.getOrNull()
                            if (vec == null) {
                                knowledgeErrReason = "Empty knowledge embedding"
                                break
                            }
                            chunkVecs.add(vec)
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
                            knowledgeOk = true
                        }
                    } else {
                        knowledgeOk = true
                    }
                }

                // 2. Encode raw photo pixels with active visual encoder (CLIP / SigLIP 2).
                var clipOk = item.isVideo || (!rescanAll && (item.uri in alreadyClip || item.uri in alreadyFailedClip))
                if (!item.isVideo && (rescanAll || (item.uri !in alreadyClip && item.uri !in alreadyFailedClip))) {
                    val result = UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                        runCatching { ClipOnnxEngine.encodeImageUri(appCtx, Uri.parse(item.uri), profile) }
                    }
                    val err = result.exceptionOrNull()
                    if (err != null) {
                        if (err is CancellationException) throw err
                        val reason = err.localizedMessage ?: err.javaClass.simpleName
                        if (firstError == null) firstError = "Visual encoder: $reason"
                        Log.e(TAG, "Visual embed failed for ${item.name}", err)
                        if (isFatalEngineError(err)) {
                            fatalFailure = err
                            break
                        }
                        clipStore.recordFailure(item.uri, profile.visionModelId, reason)
                        clipOk = true
                    } else {
                        val vec = result.getOrNull()
                        if (vec != null) {
                            clipStore.saveEmbedding(item.uri, vec, profile.visionModelId)
                            clipOk = true
                        } else {
                            val reason = "Visual encoder: failed to decode ${item.name}"
                            if (firstError == null) firstError = reason
                            clipStore.recordFailure(item.uri, profile.visionModelId, reason)
                            clipOk = true
                        }
                    }
                }

                if (errorEvents == errorEventsBefore) consecutiveStateErrors = 0
                if (!knowledgeOk && hasKnowledge && firstError != null && fatalFailure == null) knowledgeOk = true
                if (knowledgeOk && clipOk && !wasAlreadyCounted) {
                    processed = (processed + 1).coerceAtMost(total)
                }
                visited++
                yield()
                if (visited <= 5 || visited % 4 == 0 || visited == total) {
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
            ClipOnnxEngine.closeVisionSession()
            MediaKnowledgeEmbedder.close()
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
        val aiAnalyses: Map<String, com.amresalehin.emregallery.intelligence.ask.AiMediaAnalysis>,
        val exifMap: Map<String, ExifMetadataCache.CachedExif>,
        val faceCounts: Map<String, Int>,
        val namedPeopleByUri: Map<String, List<String>>
    )

    companion object {
        private const val TAG = "SemanticIndexingRunner"
    }
}

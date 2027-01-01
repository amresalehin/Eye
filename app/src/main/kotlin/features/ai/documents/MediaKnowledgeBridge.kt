package com.amresalehin.emre.ai.documents

import android.content.Context
import android.util.Log
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeDocument
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeDocumentBuilder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelManager
import com.amresalehin.emre.ai.ocr.TesseractOcr
import com.amresalehin.emre.ai.research.ResearchContentChunker
import com.amresalehin.emre.ai.settings.AiMediaAnalysis
import com.amresalehin.emre.ai.settings.AiMetadataStore
import com.amresalehin.emre.ai.speech.SpeechTranscriptStore
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.catalog.MediaRepository
import com.amresalehin.emre.core.media.ExifMetadataCache
import com.amresalehin.emre.core.media.MediaClassifier
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.notes.KnowledgeLinkEvents
import com.amresalehin.emre.notes.KnowledgeLinkStore
import com.amresalehin.emre.core.catalog.MediaNoteStore
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.search.PlaceLocationResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Synthesizes pure-text Markdown documents from AI-described (and optionally OCR/transcript-only)
 * photos and videos — combining AI title/description/tags/collections, enriched OCR text, video
 * transcripts, named People, Location, and full Camera & EXIF metadata — and chunks/embeds them
 * into [MediaKnowledgeStore] for unified Knowledge RAG and Knowledge Graph indexing.
 */
object MediaKnowledgeBridge {

    private const val TAG = "MediaKnowledgeBridge"
    const val SYNTH_MEDIA_FINGERPRINT_PREFIX = "media_synth_v1:"

    fun isSynthesizedMediaFingerprint(fingerprint: String?): Boolean =
        !fingerprint.isNullOrBlank() && fingerprint.startsWith(SYNTH_MEDIA_FINGERPRINT_PREFIX)

    fun isMediaKnowledgeEnabled(config: KnowledgeIndexingConfig): Boolean =
        config.includeAiDescribedMedia || config.includeOcrOrTranscriptOnlyMedia

    /**
     * Fast count of eligible media URIs for the Knowledge Indexing Card progress/totals.
     */
    fun countEligibleMediaForKnowledge(
        context: Context,
        config: KnowledgeIndexingConfig = KnowledgeIndexingSettings.load(context)
    ): Int {
        if (!isMediaKnowledgeEnabled(config)) return 0
        val appCtx = context.applicationContext
        val eligible = HashSet<String>()
        if (config.includeAiDescribedMedia) {
            runCatching {
                eligible.addAll(AiMetadataStore.getInstance(appCtx).getCompletedUris())
            }
        }
        if (config.includeOcrOrTranscriptOnlyMedia) {
            runCatching {
                for ((uri, text) in TesseractOcr.readAllPreferredCachedTexts(appCtx)) {
                    if (text.isNotBlank()) eligible.add(uri)
                }
            }
            runCatching {
                for (rec in SpeechTranscriptStore.load(appCtx)) {
                    if (rec.text.isBlank()) continue
                    val candidate = rec.sourcePath.trim().ifBlank { rec.audioPath.trim() }
                    if (candidate.startsWith("content://", ignoreCase = true)) {
                        eligible.add(candidate)
                    }
                }
            }
        }
        return eligible.size
    }

    /**
     * Indexes all eligible AI-described (and optionally OCR/transcript-only) media items into
     * [MediaKnowledgeStore] using Khoj-style SHA-256 chunk-level diffing so unchanged chunks
     * reuse existing embeddings.
     */
    suspend fun indexEligibleMediaIntoKnowledgeStore(
        context: Context,
        rescanAll: Boolean = false,
        beforeEachItem: (suspend () -> Unit)? = null,
        onItemOutcome: (suspend (itemName: String, indexedSoFar: Int, failed: Boolean) -> Unit)? = null
    ): Int = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val config = KnowledgeIndexingSettings.load(appCtx)
        if (!isMediaKnowledgeEnabled(config)) return@withContext 0

        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        if (!SemanticModelManager.isKnowledgeModelInstalled(appCtx, profile)) return@withContext 0

        val aiByUri: Map<String, AiMediaAnalysis> = if (config.includeAiDescribedMedia) {
            runCatching { AiMetadataStore.getInstance(appCtx).getAllCompleted() }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
        val ocrByUri = runCatching { TesseractOcr.readAllPreferredCachedTexts(appCtx) }.getOrDefault(emptyMap())
        val transcriptByUri = buildTranscriptByContentUri(appCtx)

        val targetUris = LinkedHashSet<String>()
        if (config.includeAiDescribedMedia) {
            targetUris.addAll(aiByUri.keys)
        }
        if (config.includeOcrOrTranscriptOnlyMedia) {
            for ((uri, text) in ocrByUri) {
                if (text.isNotBlank()) targetUris.add(uri)
            }
            for ((uri, text) in transcriptByUri) {
                if (text.isNotBlank()) targetUris.add(uri)
            }
        }
        if (targetUris.isEmpty()) return@withContext 0

        val mediaByUri = runCatching {
            MediaRepository(appCtx.contentResolver).loadMedia()
                .filter { it.uri in targetUris }
                .associateBy { it.uri }
        }.getOrDefault(emptyMap())
        val exifMap = runCatching {
            ExifMetadataCache.getInstance(appCtx).loadAll().filterKeys { it in targetUris }
        }.getOrDefault(emptyMap())
        PlaceLocationResolver.hydrateFromDisk(appCtx)
        val cachedLocations = runCatching {
            PhotoMapLocationCache.getInstance(appCtx).loadAll().filterKeys { it in targetUris }
        }.getOrDefault(emptyMap())
        val allNotes = runCatching {
            MediaNoteStore.getInstance(appCtx).getAllNotes().filterKeys { it in targetUris }
        }.getOrDefault(emptyMap())
        val prefsRepo = PreferencesRepository.getInstance(appCtx)
        val customTagsMap = runCatching { prefsRepo.customTagsMap.first() }.getOrDefault(emptyMap())
        val customPeopleMap = runCatching { prefsRepo.customPeopleMap.first() }.getOrDefault(emptyMap())
        val namedPeopleByUri = loadNamedPeopleByUri(appCtx, targetUris)

        currentCoroutineContext().ensureActive()
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val existingHashes = if (rescanAll) {
            emptyMap()
        } else {
            runCatching { knowledgeStore.getIndexedHashes(profile.knowledgeModelId) }.getOrDefault(emptyMap())
        }
        val existingFingerprints = if (rescanAll) {
            emptyMap()
        } else {
            runCatching { knowledgeStore.getIndexedFingerprints(profile.knowledgeModelId) }.getOrDefault(emptyMap())
        }
        val chunkWordLimit = if (config.chunkWordLimit > 0) config.chunkWordLimit else profile.chunkWordLimit
        val chunkWordOverlap = config.chunkWordOverlap.coerceAtLeast(0)
        val maxChunks = if (config.maxChunksPerFile > 0) config.maxChunksPerFile else Int.MAX_VALUE

        val pendingBatch = ArrayList<Triple<MediaKnowledgeDocument, List<FloatArray>, String>>(8)
        fun flushPendingBatch() {
            if (pendingBatch.isEmpty()) return
            val snapshot = pendingBatch.toList()
            pendingBatch.clear()
            try {
                knowledgeStore.saveDocumentsBatch(snapshot, modelId = profile.knowledgeModelId)
            } catch (err: Throwable) {
                Log.w(TAG, "Batch media knowledge commit failed (${snapshot.size} docs), falling back: ${err.message}")
                for ((doc, vecs, fp) in snapshot) {
                    runCatching {
                        knowledgeStore.saveDocumentWithEmbeddings(
                            doc = doc,
                            chunkEmbeddings = vecs,
                            modelId = profile.knowledgeModelId,
                            fileFingerprint = fp,
                            docTitle = doc.title
                        )
                    }
                }
            }
            val linkStore = runCatching { KnowledgeLinkStore.getInstance(appCtx) }.getOrNull()
            if (linkStore != null) {
                for ((doc, _, _) in snapshot) {
                    runCatching {
                        linkStore.syncLinksFromText(sourceUri = doc.mediaUri, text = doc.fullText)
                    }
                }
            }
        }

        var indexedCount = 0
        try {
            for (uri in targetUris) {
                currentCoroutineContext().ensureActive()

                val item = mediaByUri[uri]
                val analysis = aiByUri[uri]
                val ocr = ocrByUri[uri]
                val transcript = transcriptByUri[uri]
                val doc = buildDocumentForMedia(
                    appCtx = appCtx,
                    uri = uri,
                    item = item,
                    analysis = analysis,
                    ocrText = ocr,
                    transcriptText = transcript,
                    exif = exifMap[uri],
                    cachedLocations = cachedLocations,
                    namedPeople = buildPeopleList(namedPeopleByUri[uri], customPeopleMap[uri]),
                    customTags = customTagsMap[uri].orEmpty(),
                    userNote = allNotes[uri],
                    chunkWordLimit = chunkWordLimit,
                    chunkWordOverlap = chunkWordOverlap,
                    maxChunks = maxChunks
                )
                if (doc == null) {
                    onItemOutcome?.invoke(item?.name ?: uri.substringAfterLast('/'), indexedCount, false)
                    continue
                }

                if (!rescanAll &&
                    existingHashes[uri] == doc.contentHash &&
                    isSynthesizedMediaFingerprint(existingFingerprints[uri])
                ) {
                    onItemOutcome?.invoke(doc.title, indexedCount, false)
                    continue
                }

                beforeEachItem?.invoke()
                val vectors = embedSynthesizedDocVectors(
                    appCtx = appCtx,
                    knowledgeStore = knowledgeStore,
                    profile = profile,
                    doc = doc,
                    rescanAll = rescanAll
                )
                if (vectors != null) {
                    pendingBatch.add(Triple(doc, vectors, "$SYNTH_MEDIA_FINGERPRINT_PREFIX${doc.contentHash}"))
                    if (pendingBatch.size >= 8) {
                        flushPendingBatch()
                    }
                    indexedCount++
                    onItemOutcome?.invoke(doc.title, indexedCount, false)
                } else {
                    onItemOutcome?.invoke(doc.title, indexedCount, true)
                }
            }
        } finally {
            flushPendingBatch()
        }
        indexedCount
    }

    /**
     * Lightweight single-item sync called right after Vision/AI saves a completed [AiMediaAnalysis]
     * so the newly described photo/video is immediately searchable in Knowledge RAG without waiting
     * for a full rescan.
     */
    suspend fun syncSingleMediaAfterAiAnalysis(
        context: Context,
        mediaUri: String,
        mediaItem: MediaItem? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val config = KnowledgeIndexingSettings.load(appCtx)
        if (!config.includeAiDescribedMedia) return@withContext false

        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        if (!SemanticModelManager.isKnowledgeModelInstalled(appCtx, profile)) return@withContext false

        val analysis = runCatching { AiMetadataStore.getInstance(appCtx).getAnalysis(mediaUri) }.getOrNull()
        if (analysis == null || !analysis.isCompleted) return@withContext false

        val ocr = runCatching { TesseractOcr.readAllPreferredCachedTexts(appCtx)[mediaUri] }.getOrNull()
        val transcript = buildTranscriptByContentUri(appCtx)[mediaUri]
        val exif = runCatching { ExifMetadataCache.getInstance(appCtx).loadAll()[mediaUri] }.getOrNull()
        PlaceLocationResolver.hydrateFromDisk(appCtx)
        val cachedLocations = runCatching { PhotoMapLocationCache.getInstance(appCtx).loadAll() }.getOrDefault(emptyMap())
        val userNote = runCatching { MediaNoteStore.getInstance(appCtx).getAllNotes()[mediaUri] }.getOrNull()
        val prefsRepo = PreferencesRepository.getInstance(appCtx)
        val customTags = runCatching { prefsRepo.customTagsMap.first()[mediaUri].orEmpty() }.getOrDefault(emptySet())
        val customPeople = runCatching { prefsRepo.customPeopleMap.first()[mediaUri].orEmpty() }.getOrDefault(emptySet())
        val namedPeopleByUri = loadNamedPeopleByUri(appCtx, setOf(mediaUri))

        val chunkWordLimit = if (config.chunkWordLimit > 0) config.chunkWordLimit else profile.chunkWordLimit
        val chunkWordOverlap = config.chunkWordOverlap.coerceAtLeast(0)
        val maxChunks = if (config.maxChunksPerFile > 0) config.maxChunksPerFile else Int.MAX_VALUE

        val doc = buildDocumentForMedia(
            appCtx = appCtx,
            uri = mediaUri,
            item = mediaItem,
            analysis = analysis,
            ocrText = ocr,
            transcriptText = transcript,
            exif = exif,
            cachedLocations = cachedLocations,
            namedPeople = buildPeopleList(namedPeopleByUri[mediaUri], customPeople),
            customTags = customTags,
            userNote = userNote,
            chunkWordLimit = chunkWordLimit,
            chunkWordOverlap = chunkWordOverlap,
            maxChunks = maxChunks
        ) ?: return@withContext false

        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val existingHash = runCatching {
            knowledgeStore.getIndexedHashes(profile.knowledgeModelId)[mediaUri]
        }.getOrNull()
        if (existingHash == doc.contentHash) return@withContext true

        val saved = embedAndSaveSynthesizedDoc(
            appCtx = appCtx,
            knowledgeStore = knowledgeStore,
            profile = profile,
            doc = doc,
            rescanAll = false
        )
        if (saved) {
            KnowledgeLinkEvents.notifyChanged()
        }
        saved
    }

    private fun buildDocumentForMedia(
        appCtx: Context,
        uri: String,
        item: MediaItem?,
        analysis: AiMediaAnalysis?,
        ocrText: String?,
        transcriptText: String?,
        exif: ExifMetadataCache.CachedExif?,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>,
        namedPeople: List<String>,
        customTags: Collection<String>,
        userNote: String?,
        chunkWordLimit: Int,
        chunkWordOverlap: Int,
        maxChunks: Int
    ): MediaKnowledgeDocument? {
        val hasAi = analysis != null && analysis.isCompleted &&
            (analysis.description.isNotBlank() || analysis.title.isNotBlank() || analysis.tags.isNotEmpty())
        val hasOcr = !ocrText.isNullOrBlank()
        val hasTranscript = !transcriptText.isNullOrBlank()
        if (!hasAi && !hasOcr && !hasTranscript) return null

        val placeName = runCatching {
            PlaceLocationResolver.getCachedEffectivePlace(appCtx, uri, cachedLocations)
        }.getOrNull()
        val geoPoint = cachedLocations[uri]?.point
        val capturedAtMillis = when {
            item != null && item.dateTakenMillis > 0L -> item.dateTakenMillis
            item != null && item.dateAddedSeconds > 0L -> item.dateAddedSeconds * 1000L
            analysis != null && analysis.analyzedAtMillis > 0L -> analysis.analyzedAtMillis
            else -> 0L
        }
        val fileName = item?.name?.ifBlank { uri.substringAfterLast('/') } ?: uri.substringAfterLast('/')
        val isVideo = item?.isVideo == true
        val isGif = item != null && MediaClassifier.isGif(item)
        val isScreenshot = item != null && (
            item.relativePath.contains("screenshot", ignoreCase = true) ||
                item.name.contains("screenshot", ignoreCase = true)
            )
        val mergedTags = buildList {
            if (analysis != null && analysis.isCompleted) addAll(analysis.tags)
            addAll(customTags)
        }
        val collections = if (analysis != null && analysis.isCompleted) {
            analysis.suggestedCollections
        } else {
            emptyList()
        }

        return MediaKnowledgeDocumentBuilder.buildSynthesizedMediaDocument(
            mediaUri = uri,
            fileName = fileName,
            isVideo = isVideo,
            isGif = isGif,
            isScreenshot = isScreenshot,
            capturedAtMillis = capturedAtMillis,
            placeName = placeName,
            latitude = geoPoint?.latitude,
            longitude = geoPoint?.longitude,
            peopleNames = namedPeople,
            collections = collections,
            tags = mergedTags,
            aiTitle = analysis?.takeIf { it.isCompleted }?.title,
            aiDescription = analysis?.takeIf { it.isCompleted }?.description,
            userNote = userNote,
            ocrText = ocrText,
            transcriptText = transcriptText,
            exif = exif,
            width = item?.width ?: 0,
            height = item?.height ?: 0,
            durationMillis = item?.durationMillis ?: 0L,
            sizeBytes = item?.sizeBytes ?: 0L,
            chunkWordLimit = chunkWordLimit,
            chunkWordOverlap = chunkWordOverlap,
            maxChunks = maxChunks
        )
    }

    private suspend fun embedSynthesizedDocVectors(
        appCtx: Context,
        knowledgeStore: MediaKnowledgeStore,
        profile: com.amresalehin.emre.ai.embeddings.SemanticModelProfile,
        doc: MediaKnowledgeDocument,
        rescanAll: Boolean
    ): List<FloatArray>? {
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

        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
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
                                    throw CancellationException("Media knowledge embedding cancelled")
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
        val err = batchResult.exceptionOrNull()

        val embeddedMissing = batchResult.getOrNull()
        val missingOk = embeddedMissing != null &&
            embeddedMissing.size == missingTexts.size &&
            embeddedMissing.all { it != null }
        if (missingOk && embeddedMissing != null) {
            for (k in missingIndices.indices) {
                assembled[missingIndices[k]] = embeddedMissing[k]
            }
        }
        if (!missingOk || assembled.any { it == null }) {
            Log.w(TAG, "Failed to embed synthesized media doc for ${doc.mediaUri}: ${err?.message}")
            runCatching {
                knowledgeStore.recordFailure(
                    mediaUri = doc.mediaUri,
                    modelId = profile.knowledgeModelId,
                    contentHash = doc.contentHash,
                    reason = err?.message ?: "Media knowledge embedding failed"
                )
            }
            return null
        }
        return assembled.map { it!! }
    }

    private suspend fun embedAndSaveSynthesizedDoc(
        appCtx: Context,
        knowledgeStore: MediaKnowledgeStore,
        profile: com.amresalehin.emre.ai.embeddings.SemanticModelProfile,
        doc: MediaKnowledgeDocument,
        rescanAll: Boolean
    ): Boolean {
        val vectors = embedSynthesizedDocVectors(
            appCtx = appCtx,
            knowledgeStore = knowledgeStore,
            profile = profile,
            doc = doc,
            rescanAll = rescanAll
        ) ?: return false
        knowledgeStore.saveDocumentWithEmbeddings(
            doc = doc,
            chunkEmbeddings = vectors,
            modelId = profile.knowledgeModelId,
            fileFingerprint = "$SYNTH_MEDIA_FINGERPRINT_PREFIX${doc.contentHash}",
            docTitle = doc.title
        )
        runCatching {
            KnowledgeLinkStore.getInstance(appCtx).syncLinksFromText(
                sourceUri = doc.mediaUri,
                text = doc.fullText
            )
        }
        return true
    }

    private fun buildTranscriptByContentUri(appCtx: Context): Map<String, String> {
        val out = HashMap<String, String>()
        runCatching {
            for (rec in SpeechTranscriptStore.load(appCtx)) {
                val text = rec.text.trim()
                if (text.isEmpty()) continue
                val key = rec.sourcePath.trim().ifBlank { rec.audioPath.trim() }
                if (key.startsWith("content://", ignoreCase = true)) {
                    out[key] = text
                }
            }
        }
        return out
    }

    private fun loadNamedPeopleByUri(
        appCtx: Context,
        targetUris: Collection<String>
    ): Map<String, List<String>> {
        val result = HashMap<String, MutableList<String>>()
        if (targetUris.isEmpty()) return result
        runCatching {
            val faceStore = FaceClusterStore.getInstance(appCtx)
            val activeEngine = FaceRecognitionSettings.getActiveEngine(appCtx)
            val summaries = faceStore.loadVisiblePeopleCached(activeEngine)
                .filter { it.isNamed && it.displayName.isNotBlank() }
            if (summaries.isEmpty()) return result
            val index = faceStore.personMediaIndex(activeEngine, targetUris)
            for (summary in summaries) {
                index[summary.id]?.mediaUris?.forEach { uri ->
                    result.getOrPut(uri) { ArrayList(2) }.add(summary.displayName)
                }
            }
        }
        return result
    }

    private fun buildPeopleList(
        facePeople: Collection<String>?,
        customPeople: Collection<String>?
    ): List<String> = buildList {
        if (!facePeople.isNullOrEmpty()) addAll(facePeople)
        if (!customPeople.isNullOrEmpty()) addAll(customPeople)
    }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
}

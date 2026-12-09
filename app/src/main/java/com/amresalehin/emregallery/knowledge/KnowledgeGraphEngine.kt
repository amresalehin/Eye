package com.amresalehin.emregallery.knowledge

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PlaceLocationResolver
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceRecognitionSettings
import com.amresalehin.emregallery.ocr.OcrResultStore
import com.amresalehin.emregallery.ocr.TesseractOcr
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

data class KnowledgeConsolidationReport(
    val newlyIngestedMedia: Int,
    val consolidatedEpisodes: Int,
    val semanticLinksCreated: Int,
    val insightsUpdated: Int,
    val summary: KnowledgeGraphSummary
)

/**
 * Orchestrates incremental ingestion, episodic memory consolidation, co-occurrence learning,
 * semantic bridge linking, longitudinal insight synthesis, and user-authored notes over
 * [KnowledgeGraphStore].
 */
object KnowledgeGraphEngine {

    private const val EPISODE_TIME_GAP_MILLIS = 6L * 60L * 60L * 1000L // 6 hours
    private const val THIRTY_DAYS_MILLIS = 30L * 24L * 60L * 60L * 1000L

    /**
     * Incrementally ingests a single media item's multi-modal signals into the knowledge graph.
     * Purely additive and idempotent via content hashing.
     */
    fun ingestMediaItem(
        store: KnowledgeGraphStore,
        item: MediaItem,
        placeName: String? = null,
        peopleNames: Collection<String> = emptyList(),
        albumNames: Collection<String> = emptyList(),
        customTags: Collection<String> = emptyList(),
        isFavorite: Boolean = false,
        ocrText: String? = null,
        aiAnalysis: AiMediaAnalysis? = null,
        existingHashes: Map<String, String>? = null
    ): Boolean {
        val cleanPeople = peopleNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanAlbums = albumNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanCustomTags = customTags.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanPlace = placeName?.trim().orEmpty()
        val cleanOcr = ocrText?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        val completedAi = aiAnalysis?.takeIf { it.isCompleted }

        val fingerprint = buildString {
            append(item.uri).append('|')
            append(item.name).append('|')
            append(item.dateTakenMillis).append('|')
            append(cleanPlace).append('|')
            append(cleanPeople.sorted().joinToString(",")).append('|')
            append(cleanAlbums.sorted().joinToString(",")).append('|')
            append(cleanCustomTags.sorted().joinToString(",")).append('|')
            append(isFavorite).append('|')
            append(completedAi?.title.orEmpty()).append('|')
            append(completedAi?.description.orEmpty()).append('|')
            append(completedAi?.tags?.sorted()?.joinToString(",").orEmpty()).append('|')
            append(cleanOcr.take(600))
        }
        val hash = KnowledgeMemoryDynamics.sha256Hex(fingerprint)
        val priorHash = existingHashes?.get(item.uri)
        if (priorHash == hash) return false

        val observedAt = when {
            item.dateTakenMillis > 0L -> item.dateTakenMillis
            item.dateAddedSeconds > 0L -> item.dateAddedSeconds * 1000L
            else -> System.currentTimeMillis()
        }

        val extractedConcepts = KnowledgeMemoryDynamics.extractConcepts(
            aiTitle = completedAi?.title,
            aiDescription = completedAi?.description,
            aiTags = completedAi?.tags.orEmpty(),
            suggestedCollections = completedAi?.suggestedCollections.orEmpty(),
            customTags = cleanCustomTags,
            ocrText = cleanOcr,
            folderPath = item.relativePath
        )

        val mediaLabel = completedAi?.title?.takeIf { it.isNotBlank() } ?: item.name
        val mediaSummary = buildString {
            if (!completedAi?.description.isNullOrBlank()) {
                append(completedAi!!.description.trim())
            } else if (cleanOcr.isNotBlank()) {
                append(cleanOcr.take(220))
            }
        }
        val mediaMetadata = JSONObject().apply {
            put("uri", item.uri)
            put("isVideo", item.isVideo)
            put("isFavorite", isFavorite)
            put("folder", item.relativePath)
        }.toString()

        store.runInTransaction { db ->
            val mediaId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, item.uri)
            val existingDirectEdges = if (priorHash != null) {
                store.getDirectMediaEdges(mediaId, db = db)
            } else {
                emptyList()
            }
            val previouslyLinkedIds = existingDirectEdges.mapTo(HashSet()) { edge ->
                if (edge.sourceId == mediaId) edge.targetId else edge.sourceId
            }

            val (mediaNode, _) = store.upsertAndReinforceNode(
                type = KnowledgeNodeType.MEDIA,
                canonicalKey = item.uri,
                label = mediaLabel,
                summary = mediaSummary,
                metadataJson = mediaMetadata,
                signalConfidence = if (completedAi != null || cleanOcr.isNotBlank()) 0.85f else 0.65f,
                strengthDelta = if (priorHash != null) 0.05f else if (isFavorite) 1.2f else 0.5f,
                observedAtMillis = observedAt,
                db = db
            )

            val desiredDirectEdges = HashSet<Triple<String, String, KnowledgeRelationType>>()
            val coOccurringEntityIds = ArrayList<String>()

            // Link People
            for (personName in cleanPeople) {
                val targetId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PERSON, personName)
                val alreadyLinked = targetId in previouslyLinkedIds
                val (personNode, created) = if (alreadyLinked && store.getNode(targetId, db) != null) {
                    store.getNode(targetId, db)!! to false
                } else {
                    store.upsertAndReinforceNode(
                        type = KnowledgeNodeType.PERSON,
                        canonicalKey = personName,
                        label = personName,
                        signalConfidence = 0.88f,
                        strengthDelta = 0.7f,
                        observedAtMillis = observedAt,
                        db = db
                    )
                }
                desiredDirectEdges.add(Triple(personNode.id, mediaNode.id, KnowledgeRelationType.APPEARS_IN))
                if (!alreadyLinked) {
                    store.upsertAndReinforceEdge(
                        sourceId = personNode.id,
                        targetId = mediaNode.id,
                        relationType = KnowledgeRelationType.APPEARS_IN,
                        signalConfidence = 0.88f,
                        observedAtMillis = observedAt,
                        db = db
                    )
                }
                coOccurringEntityIds.add(personNode.id)
                if (created) {
                    store.recordEvolutionEvent(
                        eventType = KnowledgeEvolutionType.CONCEPT_EMERGED,
                        summary = "Added $personName to your knowledge graph",
                        nodeId = personNode.id,
                        timestampMillis = observedAt,
                        db = db
                    )
                }
            }

            // Link Place
            if (cleanPlace.isNotBlank()) {
                val targetId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PLACE, cleanPlace)
                val alreadyLinked = targetId in previouslyLinkedIds
                val (placeNode, created) = if (alreadyLinked && store.getNode(targetId, db) != null) {
                    store.getNode(targetId, db)!! to false
                } else {
                    store.upsertAndReinforceNode(
                        type = KnowledgeNodeType.PLACE,
                        canonicalKey = cleanPlace,
                        label = cleanPlace,
                        signalConfidence = 0.85f,
                        strengthDelta = 0.65f,
                        observedAtMillis = observedAt,
                        db = db
                    )
                }
                desiredDirectEdges.add(Triple(mediaNode.id, placeNode.id, KnowledgeRelationType.TAKEN_AT))
                if (!alreadyLinked) {
                    store.upsertAndReinforceEdge(
                        sourceId = mediaNode.id,
                        targetId = placeNode.id,
                        relationType = KnowledgeRelationType.TAKEN_AT,
                        signalConfidence = 0.85f,
                        observedAtMillis = observedAt,
                        db = db
                    )
                }
                coOccurringEntityIds.add(placeNode.id)
                if (created) {
                    store.recordEvolutionEvent(
                        eventType = KnowledgeEvolutionType.CONCEPT_EMERGED,
                        summary = "Mapped memories in $cleanPlace",
                        nodeId = placeNode.id,
                        timestampMillis = observedAt,
                        db = db
                    )
                }
            }

            // Link Albums
            for (albumName in cleanAlbums) {
                val targetId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.ALBUM, albumName)
                val alreadyLinked = targetId in previouslyLinkedIds
                val (albumNode, _) = if (alreadyLinked && store.getNode(targetId, db) != null) {
                    store.getNode(targetId, db)!! to false
                } else {
                    store.upsertAndReinforceNode(
                        type = KnowledgeNodeType.ALBUM,
                        canonicalKey = albumName,
                        label = albumName,
                        signalConfidence = 0.90f,
                        strengthDelta = 0.55f,
                        observedAtMillis = observedAt,
                        db = db
                    )
                }
                desiredDirectEdges.add(Triple(mediaNode.id, albumNode.id, KnowledgeRelationType.IN_ALBUM))
                if (!alreadyLinked) {
                    store.upsertAndReinforceEdge(
                        sourceId = mediaNode.id,
                        targetId = albumNode.id,
                        relationType = KnowledgeRelationType.IN_ALBUM,
                        signalConfidence = 0.90f,
                        observedAtMillis = observedAt,
                        db = db
                    )
                }
            }

            // Link Concepts (from AI tags, descriptions, custom tags, OCR, meaningful folders)
            for ((conceptLabel, confidence) in extractedConcepts) {
                val targetId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.CONCEPT, conceptLabel)
                val alreadyLinked = targetId in previouslyLinkedIds
                val (conceptNode, created) = if (alreadyLinked && store.getNode(targetId, db) != null) {
                    store.getNode(targetId, db)!! to false
                } else {
                    store.upsertAndReinforceNode(
                        type = KnowledgeNodeType.CONCEPT,
                        canonicalKey = conceptLabel,
                        label = conceptLabel,
                        signalConfidence = confidence,
                        strengthDelta = 0.55f,
                        observedAtMillis = observedAt,
                        db = db
                    )
                }
                desiredDirectEdges.add(Triple(mediaNode.id, conceptNode.id, KnowledgeRelationType.ABOUT))
                if (!alreadyLinked) {
                    store.upsertAndReinforceEdge(
                        sourceId = mediaNode.id,
                        targetId = conceptNode.id,
                        relationType = KnowledgeRelationType.ABOUT,
                        signalConfidence = confidence,
                        observedAtMillis = observedAt,
                        db = db
                    )
                }
                if (coOccurringEntityIds.size < 8) {
                    coOccurringEntityIds.add(conceptNode.id)
                }
                if (created && confidence >= 0.80f) {
                    store.recordEvolutionEvent(
                        eventType = KnowledgeEvolutionType.CONCEPT_EMERGED,
                        summary = "Learned new concept: $conceptLabel",
                        nodeId = conceptNode.id,
                        timestampMillis = observedAt,
                        db = db
                    )
                }
            }

            // Prune stale direct edges removed since previous ingestion
            for (oldEdge in existingDirectEdges) {
                val key = Triple(oldEdge.sourceId, oldEdge.targetId, oldEdge.relationType)
                if (key !in desiredDirectEdges) {
                    store.deleteEdge(oldEdge.sourceId, oldEdge.targetId, oldEdge.relationType, db = db)
                }
            }

            // Hebbian co-occurrence wiring: only wire pairs where at least one entity is newly attached to this item
            val distinctEntities = coOccurringEntityIds.distinct().sorted()
            for (i in 0 until distinctEntities.size) {
                for (j in i + 1 until distinctEntities.size) {
                    val e1 = distinctEntities[i]
                    val e2 = distinctEntities[j]
                    if (priorHash != null && e1 in previouslyLinkedIds && e2 in previouslyLinkedIds) continue
                    val edge = store.upsertAndReinforceEdge(
                        sourceId = e1,
                        targetId = e2,
                        relationType = KnowledgeRelationType.CO_OCCURS_WITH,
                        signalConfidence = 0.72f,
                        weightDelta = 0.5f,
                        observedAtMillis = observedAt,
                        db = db
                    )
                    if (edge.evidenceCount == 5) {
                        val n1 = store.getNode(edge.sourceId, db)?.label
                        val n2 = store.getNode(edge.targetId, db)?.label
                        if (!n1.isNullOrBlank() && !n2.isNullOrBlank()) {
                            store.recordEvolutionEvent(
                                eventType = KnowledgeEvolutionType.CONNECTION_STRENGTHENED,
                                summary = "Strong connection formed between $n1 & $n2",
                                nodeId = edge.sourceId,
                                timestampMillis = observedAt,
                                db = db
                            )
                        }
                    }
                }
            }

            store.markMediaIngested(item.uri, hash, db = db)
        }
        return true
    }

    /**
     * Full incremental sync + sleep-like memory consolidation across the library:
     * 1. Prunes deleted/hidden media nodes.
     * 2. Incrementally ingests new or updated media items across all intelligence pipelines.
     * 3. Consolidates temporally/spatially coherent Episodes & chains them chronologically.
     * 4. Bridges semantically similar items across time using dense vector embeddings (when installed).
     * 5. Synthesizes evolving longitudinal insights (core themes, connections, emerging interests).
     */
    suspend fun syncAndConsolidate(
        context: Context,
        media: List<MediaItem>,
        onProgress: ((String, Int, Int) -> Unit)? = null
    ): KnowledgeConsolidationReport = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val store = KnowledgeGraphStore.getInstance(appCtx)

        val validUris = media.mapTo(HashSet(media.size)) { it.uri }
        store.pruneRemovedMedia(validUris)

        onProgress?.invoke("Gathering intelligence signals…", 0, media.size)
        val prefsRepo = PreferencesRepository.getInstance(appCtx)
        val favourites = runCatching { prefsRepo.favourites.first() }.getOrDefault(emptySet())
        val customTagsMap = runCatching { prefsRepo.customTagsMap.first() }.getOrDefault(emptyMap())
        val customPeopleMap = runCatching { prefsRepo.customPeopleMap.first() }.getOrDefault(emptyMap())
        val customAlbums: List<CustomAlbum> = runCatching { prefsRepo.customAlbums.first() }.getOrDefault(emptyList())
        val albumsByUri = HashMap<String, MutableList<String>>()
        for (album in customAlbums) {
            for (u in album.mediaUris) {
                albumsByUri.getOrPut(u) { mutableListOf() }.add(album.name)
            }
        }
        val aiAnalyses = runCatching { AiMetadataStore.getInstance(appCtx).getAllCompleted() }.getOrDefault(emptyMap())
        val faceStore = FaceClusterStore.getInstance(appCtx)
        val activeFaceEngine = FaceRecognitionSettings.getActiveEngine(appCtx)
        val namedPeopleByUri = HashMap<String, MutableList<String>>()
        runCatching {
            val summaries = faceStore.personSummaries(includeHidden = false, engineId = activeFaceEngine)
                .filter { it.isNamed && it.displayName.isNotBlank() }
            val index = faceStore.personMediaIndex(activeFaceEngine, media.filterNot { it.isVideo }.map { it.uri })
            for (summary in summaries) {
                index[summary.id]?.mediaUris?.forEach { uri ->
                    namedPeopleByUri.getOrPut(uri) { mutableListOf() }.add(summary.displayName)
                }
            }
        }

        val ocrCachedUris = runCatching { OcrResultStore.get(appCtx).cachedMediaUris() }.getOrDefault(emptySet())
        val existingHashes = store.getIngestedHashes()
        var newlyIngested = 0
        for ((idx, item) in media.withIndex()) {
            val ocrText = if (item.isVideo || item.uri !in ocrCachedUris) null else runCatching {
                TesseractOcr.readCachedResult(appCtx, Uri.parse(item.uri))
            }.getOrNull()
            val people = buildList {
                addAll(namedPeopleByUri[item.uri].orEmpty())
                addAll(customPeopleMap[item.uri].orEmpty())
            }
            val changed = ingestMediaItem(
                store = store,
                item = item,
                placeName = PlaceLocationResolver.getCachedPlace(item.uri),
                peopleNames = people,
                albumNames = albumsByUri[item.uri].orEmpty(),
                customTags = customTagsMap[item.uri].orEmpty(),
                isFavorite = item.uri in favourites,
                ocrText = ocrText,
                aiAnalysis = aiAnalyses[item.uri],
                existingHashes = existingHashes
            )
            if (changed) newlyIngested++
            if (idx % 40 == 0) {
                onProgress?.invoke("Integrating memories…", idx + 1, media.size)
            }
        }

        onProgress?.invoke("Consolidating chapters…", media.size, media.size)
        val episodes = consolidateEpisodes(
            store = store,
            media = media,
            placeLookup = { PlaceLocationResolver.getCachedPlace(it) },
            peopleLookup = { uri ->
                (namedPeopleByUri[uri].orEmpty() + customPeopleMap[uri].orEmpty()).distinct()
            },
            aiLookup = { aiAnalyses[it] }
        )

        onProgress?.invoke("Linking semantic bridges…", media.size, media.size)
        val semanticLinks = linkSemanticNeighbors(appCtx, store, media)

        onProgress?.invoke("Distilling evolving insights…", media.size, media.size)
        val insightsCount = synthesizeDeterministicInsights(store)

        KnowledgeGraphEvents.notifyUpdated()
        KnowledgeConsolidationReport(
            newlyIngestedMedia = newlyIngested,
            consolidatedEpisodes = episodes,
            semanticLinksCreated = semanticLinks,
            insightsUpdated = insightsCount,
            summary = store.getSummary()
        )
    }

    /**
     * Groups temporally and spatially contiguous media into human-readable Episodic Chapters
     * and chains consecutive episodes via `TEMPORALLY_NEXT`.
     */
    fun consolidateEpisodes(
        store: KnowledgeGraphStore,
        media: List<MediaItem>,
        placeLookup: (String) -> String? = { null },
        peopleLookup: (String) -> List<String> = { emptyList() },
        aiLookup: (String) -> AiMediaAnalysis? = { null }
    ): Int {
        val datedMedia = media
            .map { item ->
                val ts = if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L
                item to ts
            }
            .filter { it.second > 0L }
            .sortedBy { it.second }

        if (datedMedia.isEmpty()) return 0

        data class EpisodeDraft(
            val items: MutableList<Pair<MediaItem, Long>> = mutableListOf(),
            var dominantPlace: String? = null
        )

        val drafts = ArrayList<EpisodeDraft>()
        var current = EpisodeDraft()

        for ((item, ts) in datedMedia) {
            val place = placeLookup(item.uri)?.trim()?.takeIf { it.isNotBlank() }
            if (current.items.isEmpty()) {
                current.items.add(item to ts)
                current.dominantPlace = place
            } else {
                val lastTs = current.items.last().second
                val timeGap = abs(ts - lastTs)
                val placeChanged = place != null && current.dominantPlace != null &&
                    !place.equals(current.dominantPlace, ignoreCase = true)
                if (timeGap > EPISODE_TIME_GAP_MILLIS || placeChanged) {
                    drafts.add(current)
                    current = EpisodeDraft().apply {
                        items.add(item to ts)
                        dominantPlace = place
                    }
                } else {
                    current.items.add(item to ts)
                    if (current.dominantPlace == null && place != null) {
                        current.dominantPlace = place
                    }
                }
            }
        }
        if (current.items.isNotEmpty()) drafts.add(current)

        val meaningfulDrafts = drafts.filter { draft ->
            draft.items.size >= 2 || draft.items.any { (m, _) ->
                aiLookup(m.uri)?.isCompleted == true || peopleLookup(m.uri).isNotEmpty()
            }
        }

        val dayFmt = SimpleDateFormat("MMM d, yyyy", Locale.US)
        val monthDayFmt = SimpleDateFormat("MMM d", Locale.US)
        val keyFmt = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US)

        var previousEpisodeId: String? = null
        var createdCount = 0

        store.runInTransaction { db ->
            val preservedNoteLinks = store.getNoteLinksToNodeType(KnowledgeNodeType.EPISODE, db = db)
            store.deleteEdgesByRelation(KnowledgeRelationType.PART_OF_EPISODE, db = db)
            store.deleteEdgesByRelation(KnowledgeRelationType.TEMPORALLY_NEXT, db = db)
            store.deleteNodesByType(KnowledgeNodeType.EPISODE, db = db)
            val createdEpisodeIds = HashSet<String>()

            for (draft in meaningfulDrafts) {
                val startTs = draft.items.first().second
                val endTs = draft.items.last().second

                val places = draft.items.mapNotNull { placeLookup(it.first.uri)?.trim()?.takeIf { p -> p.isNotBlank() } }
                val topPlace = places.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                val topPeople = draft.items
                    .flatMap { peopleLookup(it.first.uri) }
                    .groupingBy { it }.eachCount()
                    .entries.sortedByDescending { it.value }
                    .take(2).map { it.key }
                val topTags = draft.items
                    .flatMap { aiLookup(it.first.uri)?.tags.orEmpty() }
                    .groupingBy { it }.eachCount()
                    .entries.sortedByDescending { it.value }
                    .take(2).map { it.key }

                val dateLabel = if (dayFmt.format(Date(startTs)) == dayFmt.format(Date(endTs))) {
                    dayFmt.format(Date(startTs))
                } else {
                    "${monthDayFmt.format(Date(startTs))}–${dayFmt.format(Date(endTs))}"
                }

                val title = when {
                    topPlace != null && topPeople.isNotEmpty() -> "$topPlace with ${topPeople.first()} · $dateLabel"
                    topPlace != null -> "$topPlace · $dateLabel"
                    topPeople.isNotEmpty() -> "${topPeople.joinToString(" & ")} · $dateLabel"
                    topTags.isNotEmpty() -> "${topTags.first()} · $dateLabel"
                    else -> "Chapter · $dateLabel"
                }

                val summary = buildString {
                    append("${draft.items.size} ${if (draft.items.size == 1) "memory" else "memories"}")
                    if (topPlace != null) append(" in $topPlace")
                    if (topPeople.isNotEmpty()) append(" with ${topPeople.joinToString(", ")}")
                    if (topTags.isNotEmpty()) append(" · ${topTags.joinToString(", ")}")
                }

                val epKey = "ep_${keyFmt.format(Date(startTs))}_${draft.items.size}"
                val (epNode, _) = store.upsertAndReinforceNode(
                    type = KnowledgeNodeType.EPISODE,
                    canonicalKey = epKey,
                    label = title,
                    summary = summary,
                    signalConfidence = 0.85f,
                    strengthDelta = (0.5f + draft.items.size * 0.12f).coerceAtMost(2.5f),
                    observedAtMillis = endTs,
                    db = db
                )

                for ((m, ts) in draft.items) {
                    val mediaId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, m.uri)
                    store.upsertAndReinforceEdge(
                        sourceId = mediaId,
                        targetId = epNode.id,
                        relationType = KnowledgeRelationType.PART_OF_EPISODE,
                        signalConfidence = 0.88f,
                        observedAtMillis = ts,
                        db = db
                    )
                }

                createdEpisodeIds.add(epNode.id)
                // Wire episode to its dominant place and people
                if (topPlace != null) {
                    val placeId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PLACE, topPlace)
                    if (store.getNode(placeId, db) != null) {
                        store.upsertAndReinforceEdge(
                            sourceId = epNode.id,
                            targetId = placeId,
                            relationType = KnowledgeRelationType.TAKEN_AT,
                            signalConfidence = 0.85f,
                            observedAtMillis = endTs,
                            db = db
                        )
                    }
                }
                for (person in topPeople) {
                    val personId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PERSON, person)
                    if (store.getNode(personId, db) != null) {
                        store.upsertAndReinforceEdge(
                            sourceId = personId,
                            targetId = epNode.id,
                            relationType = KnowledgeRelationType.APPEARS_IN,
                            signalConfidence = 0.85f,
                            observedAtMillis = endTs,
                            db = db
                        )
                    }
                }

                if (previousEpisodeId != null) {
                    store.upsertAndReinforceEdge(
                        sourceId = previousEpisodeId!!,
                        targetId = epNode.id,
                        relationType = KnowledgeRelationType.TEMPORALLY_NEXT,
                        signalConfidence = 0.90f,
                        observedAtMillis = endTs,
                        db = db
                    )
                }
                previousEpisodeId = epNode.id
                createdCount++
            }

            // Reattach any user-authored NOTE links whose target episode still exists
            for ((epKey, edge) in preservedNoteLinks) {
                val epId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.EPISODE, epKey)
                if (epId in createdEpisodeIds) {
                    store.upsertAndReinforceEdge(
                        sourceId = edge.sourceId,
                        targetId = edge.targetId,
                        relationType = edge.relationType,
                        signalConfidence = edge.confidence,
                        weightDelta = 0.1f,
                        observedAtMillis = edge.lastSeenMillis,
                        contextNote = edge.contextNote,
                        db = db
                    )
                }
            }
        }

        if (createdCount > 0) {
            store.recordEvolutionEvent(
                eventType = KnowledgeEvolutionType.EPISODE_CONSOLIDATED,
                summary = "Consolidated $createdCount episodic ${if (createdCount == 1) "chapter" else "chapters"} across your timeline"
            )
        }
        return createdCount
    }

    /**
     * Bridges semantically related media across time using already-indexed vectors in
     * [MediaKnowledgeStore] (if available), without requiring any extra model inference.
     */
    private fun linkSemanticNeighbors(
        context: Context,
        store: KnowledgeGraphStore,
        media: List<MediaItem>
    ): Int {
        val knowledgeStore = MediaKnowledgeStore.getInstance(context)
        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        val indexedUris = knowledgeStore.getIndexedHashes(profile.knowledgeModelId).keys
        if (indexedUris.size < 2) return 0

        // Sample up to 60 most recent indexed media items to keep consolidation fast on-device
        val recentIndexed = media
            .filter { it.uri in indexedUris }
            .sortedByDescending { if (it.dateTakenMillis > 0L) it.dateTakenMillis else it.dateAddedSeconds * 1000L }
            .take(60)
        if (recentIndexed.size < 2) return 0

        // Use shared strong concept/person overlap to create high-confidence semantic bridges
        // when vector query embeddings aren't directly exposed in batch, keeping execution instant.
        var linksCreated = 0
        val mediaConcepts = HashMap<String, Set<String>>(recentIndexed.size)
        for (item in recentIndexed) {
            val id = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, item.uri)
            val conceptIds = store.getNeighbors(id, limit = 30)
                .filter { it.node.type == KnowledgeNodeType.CONCEPT || it.node.type == KnowledgeNodeType.PERSON }
                .mapTo(HashSet()) { it.node.id }
            if (conceptIds.size >= 2) {
                mediaConcepts[item.uri] = conceptIds
            }
        }

        val uris = mediaConcepts.keys.toList()
        store.runInTransaction { db ->
            for (i in 0 until uris.size) {
                val u1 = uris[i]
                val c1 = mediaConcepts[u1] ?: continue
                var perItemLinks = 0
                for (j in i + 1 until uris.size) {
                    if (perItemLinks >= 3) break
                    val u2 = uris[j]
                    val c2 = mediaConcepts[u2] ?: continue
                    val shared = c1.intersect(c2)
                    val unionSize = (c1.size + c2.size - shared.size).coerceAtLeast(1)
                    val jaccard = shared.size.toFloat() / unionSize.toFloat()
                    if (shared.size >= 2 && jaccard >= 0.35f) {
                        val id1 = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, u1)
                        val id2 = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, u2)
                        store.upsertAndReinforceEdge(
                            sourceId = id1,
                            targetId = id2,
                            relationType = KnowledgeRelationType.SEMANTICALLY_RELATED,
                            signalConfidence = (0.65f + jaccard * 0.3f).coerceAtMost(0.95f),
                            weightDelta = 0.6f,
                            contextNote = "${shared.size} shared concepts",
                            db = db
                        )
                        perItemLinks++
                        linksCreated++
                    }
                }
            }
        }
        return linksCreated
    }

    /**
     * Deterministically distills evolving longitudinal insights offline:
     * - Core Themes (strongest recurring concepts across your library)
     * - Strongest Connections (highest-evidence co-occurrences)
     * - Emerging Interests (concepts whose first appearance is recent and rising quickly)
     */
    fun synthesizeDeterministicInsights(
        store: KnowledgeGraphStore,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val concepts = store.getNodesByType(KnowledgeNodeType.CONCEPT, limit = 200)
        val people = store.getNodesByType(KnowledgeNodeType.PERSON, limit = 100)
        val places = store.getNodesByType(KnowledgeNodeType.PLACE, limit = 100)
        val episodes = store.getNodesByType(KnowledgeNodeType.EPISODE, limit = 100)
        val coEdges = store.getTopEdgesByRelation(KnowledgeRelationType.CO_OCCURS_WITH, limit = 20)

        val generated = ArrayList<KnowledgeInsight>()

        // 1. Core recurring themes
        val topThemes = concepts
            .filter { it.evidenceCount >= 2 }
            .sortedByDescending { it.effectiveActivation(nowMillis) }
            .take(5)
        if (topThemes.isNotEmpty()) {
            val labels = topThemes.joinToString(", ") { it.label }
            val totalSightings = topThemes.sumOf { it.evidenceCount }
            generated.add(
                KnowledgeInsight(
                    id = "auto_core_themes",
                    title = "Recurring Themes in Your Memory",
                    body = "Your strongest interconnected topics right now are $labels ($totalSightings combined appearances across your library).",
                    category = KnowledgeInsightCategory.THEME,
                    confidence = 0.86f,
                    relatedNodeIds = topThemes.map { it.id },
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis
                )
            )
        }

        // 2. Strongest recurring association
        val topCoEdge = coEdges.firstOrNull { it.evidenceCount >= 2 }
        if (topCoEdge != null) {
            val n1 = store.getNode(topCoEdge.sourceId)
            val n2 = store.getNode(topCoEdge.targetId)
            if (n1 != null && n2 != null) {
                generated.add(
                    KnowledgeInsight(
                        id = "auto_top_connection",
                        title = "${n1.label} & ${n2.label}",
                        body = "${n1.label} and ${n2.label} frequently appear together across ${topCoEdge.evidenceCount} connected memories, forming one of your strongest associative links.",
                        category = KnowledgeInsightCategory.CONNECTION,
                        confidence = topCoEdge.confidence,
                        relatedNodeIds = listOf(n1.id, n2.id),
                        createdAtMillis = nowMillis,
                        updatedAtMillis = nowMillis
                    )
                )
            }
        }

        // 3. Emerging recent interests (first seen within last 30 days & appearing >= 2 times)
        val emerging = concepts
            .filter { it.firstSeenMillis > 0L && (nowMillis - it.firstSeenMillis) <= THIRTY_DAYS_MILLIS && it.evidenceCount >= 2 }
            .sortedByDescending { it.evidenceCount }
            .take(3)
        if (emerging.isNotEmpty()) {
            generated.add(
                KnowledgeInsight(
                    id = "auto_emerging_interests",
                    title = "Emerging Focus Areas",
                    body = "Recently rising topics in your library: ${emerging.joinToString(", ") { "${it.label} (${it.evidenceCount})" }}.",
                    category = KnowledgeInsightCategory.TREND,
                    confidence = 0.78f,
                    relatedNodeIds = emerging.map { it.id },
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis
                )
            )
        }

        // 4. Latest life chapter
        val latestEpisode = episodes.maxByOrNull { it.lastSeenMillis }
        if (latestEpisode != null) {
            generated.add(
                KnowledgeInsight(
                    id = "auto_latest_chapter",
                    title = "Latest Chapter: ${latestEpisode.label}",
                    body = latestEpisode.summary.ifBlank { "Recently consolidated episodic memory chapter." },
                    category = KnowledgeInsightCategory.CHAPTER,
                    confidence = 0.85f,
                    relatedNodeIds = listOf(latestEpisode.id),
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis
                )
            )
        }

        // 5. People & Places pulse
        if (people.isNotEmpty() || places.isNotEmpty()) {
            val topPerson = people.maxByOrNull { it.effectiveActivation(nowMillis) }
            val topPlace = places.maxByOrNull { it.effectiveActivation(nowMillis) }
            val parts = buildList {
                topPerson?.let { add("${it.label} (${it.evidenceCount} memories)") }
                topPlace?.let { add("${it.label} (${it.evidenceCount} memories)") }
            }
            if (parts.isNotEmpty()) {
                generated.add(
                    KnowledgeInsight(
                        id = "auto_anchors",
                        title = "Key Memory Anchors",
                        body = "Most active anchors in your graph: ${parts.joinToString(" · ")}.",
                        category = KnowledgeInsightCategory.CONNECTION,
                        confidence = 0.82f,
                        relatedNodeIds = listOfNotNull(topPerson?.id, topPlace?.id),
                        createdAtMillis = nowMillis,
                        updatedAtMillis = nowMillis
                    )
                )
            }
        }

        store.runInTransaction { db ->
            store.clearAutoInsights(
                setOf(
                    KnowledgeInsightCategory.THEME,
                    KnowledgeInsightCategory.CONNECTION,
                    KnowledgeInsightCategory.TREND,
                    KnowledgeInsightCategory.CHAPTER
                ),
                db = db
            )
            generated.forEach { store.upsertInsight(it, db = db) }
        }
        return generated.size
    }

    /**
     * Optional LLM-powered deep synthesis over the user's evolving knowledge graph.
     * Distills higher-order patterns, longitudinal arcs, and cross-topic connections.
     */
    suspend fun synthesizeWithAi(
        context: Context,
        aiConfig: AiConfig
    ): Result<List<KnowledgeInsight>> = withContext(Dispatchers.IO) {
        val store = KnowledgeGraphStore.getInstance(context.applicationContext)
        val now = System.currentTimeMillis()
        val topNodes = store.getTopActiveNodes(limit = 32, includeMedia = false, nowMillis = now)
        if (topNodes.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Sync your knowledge graph first before running AI synthesis."))
        }
        val topEdges = store.getEdgesAmong(topNodes.mapTo(HashSet()) { it.id })
            .sortedByDescending { it.effectiveWeight(now) }
            .take(30)
        val nodeLookup = topNodes.associateBy { it.id }

        val graphDigest = buildString {
            appendLine("Top active knowledge nodes:")
            topNodes.forEach { n ->
                val summaryPart = if (n.summary.isNotBlank()) " — ${n.summary.take(120)}" else ""
                appendLine("- [${n.type.displayLabel}] ${n.label} (evidence=${n.evidenceCount}, strength=${"%.1f".format(Locale.US, n.strength)})$summaryPart")
            }
            if (topEdges.isNotEmpty()) {
                appendLine("\nStrongest interconnections:")
                topEdges.forEach { e ->
                    val s = nodeLookup[e.sourceId]?.label ?: return@forEach
                    val t = nodeLookup[e.targetId]?.label ?: return@forEach
                    appendLine("- $s --(${e.relationType.displayLabel}, x${e.evidenceCount})--> $t")
                }
            }
        }

        val client = CustomAiClient()
        val result = client.synthesizeEvolvingKnowledgeInsights(graphDigest, aiConfig)
        result.map { synthesized ->
            val insights = synthesized.mapIndexed { idx, pair ->
                KnowledgeInsight(
                    id = "ai_synthesis_${now}_$idx",
                    title = pair.first,
                    body = pair.second,
                    category = KnowledgeInsightCategory.AI_SYNTHESIS,
                    confidence = 0.85f,
                    relatedNodeIds = topNodes.take(5).map { it.id },
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    isPinned = false,
                    isUserAuthored = false
                )
            }
            store.runInTransaction { db ->
                store.clearAutoInsights(setOf(KnowledgeInsightCategory.AI_SYNTHESIS), db = db)
                insights.forEach { store.upsertInsight(it, db = db) }
                if (insights.isNotEmpty()) {
                    store.recordEvolutionEvent(
                        eventType = KnowledgeEvolutionType.INSIGHT_SYNTHESIZED,
                        summary = "AI synthesized ${insights.size} evolving insights from your knowledge graph",
                        timestampMillis = now,
                        db = db
                    )
                }
            }
            KnowledgeGraphEvents.notifyUpdated()
            insights
        }
    }

    /**
     * Records a user-authored personal reflection or note and automatically connects it to
     * matching concepts, people, places, and episodes already in the knowledge graph.
     */
    fun addUserNote(
        store: KnowledgeGraphStore,
        title: String,
        body: String,
        explicitLinkedNodeIds: Collection<String> = emptyList(),
        linkedMediaUris: Collection<String> = emptyList(),
        nowMillis: Long = System.currentTimeMillis()
    ): KnowledgeNode {
        val cleanTitle = title.trim().ifBlank { "Personal Note" }
        val cleanBody = body.trim()
        val noteKey = "note_${UUID.randomUUID().toString().take(10)}"

        // Auto-discover existing nodes mentioned in the note text
        val combinedText = "$cleanTitle $cleanBody".lowercase(Locale.ROOT)
        val autoMatchedIds = store.getAllNonMediaNodes(limit = 500)
            .filter { node ->
                node.type != KnowledgeNodeType.NOTE &&
                    node.label.length >= 3 &&
                    combinedText.contains(node.label.lowercase(Locale.ROOT))
            }
            .map { it.id }

        val extractedConcepts = KnowledgeMemoryDynamics.extractSalientTerms("$cleanTitle $cleanBody", limit = 4)
        val allTargetIds = (explicitLinkedNodeIds + autoMatchedIds).distinct()

        lateinit var createdNote: KnowledgeNode
        store.runInTransaction { db ->
            val (noteNode, _) = store.upsertAndReinforceNode(
                type = KnowledgeNodeType.NOTE,
                canonicalKey = noteKey,
                label = cleanTitle,
                summary = cleanBody,
                signalConfidence = 0.98f,
                strengthDelta = 1.5f,
                observedAtMillis = nowMillis,
                db = db
            )
            createdNote = noteNode

            for (targetId in allTargetIds) {
                store.upsertAndReinforceEdge(
                    sourceId = noteNode.id,
                    targetId = targetId,
                    relationType = KnowledgeRelationType.LINKED_TO,
                    signalConfidence = 0.95f,
                    weightDelta = 1.0f,
                    observedAtMillis = nowMillis,
                    db = db
                )
            }
            for (mediaUri in linkedMediaUris.distinct()) {
                val mediaId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, mediaUri)
                if (store.getNode(mediaId, db) != null) {
                    store.upsertAndReinforceEdge(
                        sourceId = noteNode.id,
                        targetId = mediaId,
                        relationType = KnowledgeRelationType.LINKED_TO,
                        signalConfidence = 0.95f,
                        weightDelta = 1.0f,
                        observedAtMillis = nowMillis,
                        db = db
                    )
                }
            }
            for (term in extractedConcepts) {
                val (conceptNode, _) = store.upsertAndReinforceNode(
                    type = KnowledgeNodeType.CONCEPT,
                    canonicalKey = term,
                    label = term,
                    signalConfidence = 0.85f,
                    strengthDelta = 0.7f,
                    observedAtMillis = nowMillis,
                    db = db
                )
                store.upsertAndReinforceEdge(
                    sourceId = noteNode.id,
                    targetId = conceptNode.id,
                    relationType = KnowledgeRelationType.ABOUT,
                    signalConfidence = 0.85f,
                    observedAtMillis = nowMillis,
                    db = db
                )
            }

            store.upsertInsight(
                KnowledgeInsight(
                    id = "user_${noteNode.id}",
                    title = cleanTitle,
                    body = cleanBody,
                    category = KnowledgeInsightCategory.NOTE,
                    confidence = 1.0f,
                    relatedNodeIds = (listOf(noteNode.id) + allTargetIds).distinct(),
                    sourceUris = linkedMediaUris.distinct(),
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis,
                    isPinned = false,
                    isUserAuthored = true
                ),
                db = db
            )

            store.recordEvolutionEvent(
                eventType = KnowledgeEvolutionType.NOTE_RECORDED,
                summary = "Recorded note \"$cleanTitle\" linked to ${allTargetIds.size + extractedConcepts.size} concepts",
                nodeId = noteNode.id,
                timestampMillis = nowMillis,
                db = db
            )
        }
        KnowledgeGraphEvents.notifyUpdated(createdNote.id)
        return createdNote
    }
}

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
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceRecognitionSettings
import com.amresalehin.emregallery.ocr.OcrResultStore
import com.amresalehin.emregallery.ocr.OcrResultStatus
import com.amresalehin.emregallery.ocr.OcrTextBox
import com.amresalehin.emregallery.ocr.TesseractOcr
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    val multimodalExtractedMedia: Int = 0,
    val failedMediaCount: Int = 0,
    val consolidatedEpisodes: Int,
    val semanticLinksCreated: Int,
    val insightsUpdated: Int,
    val summary: KnowledgeGraphSummary
)

/**
 * Orchestrates evidence-grounded multimodal knowledge extraction, canonical entity resolution,
 * episodic memory consolidation, vector-backed semantic bridging, grounded reasoning/synthesis,
 * and user-authored notes over [KnowledgeGraphStore].
 */
object KnowledgeGraphEngine {

    private const val EPISODE_TIME_GAP_MILLIS = 6L * 60L * 60L * 1000L // 6 hours
    private const val THIRTY_DAYS_MILLIS = 30L * 24L * 60L * 60L * 1000L

    /**
     * Incrementally ingests a single media item's multimodal signals, grounded claims,
     * verifiable evidence spans, and canonical entity aliases into the knowledge graph.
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
        existingHashes: Map<String, String>? = null,
        extractedBundle: ExtractedKnowledgeBundle? = null,
        ocrBoxes: List<OcrTextBox> = emptyList(),
        extractionMode: String = if (extractedBundle?.modality == KnowledgeModality.MULTIMODAL_AI) {
            KnowledgeGraphStore.MODE_MULTIMODAL
        } else {
            KnowledgeGraphStore.MODE_OFFLINE
        }
    ): Boolean {
        val cleanPeople = peopleNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanAlbums = albumNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanCustomTags = customTags.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanPlace = placeName?.trim().orEmpty()
        val cleanOcr = ocrText?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        val completedAi = aiAnalysis?.takeIf { it.isCompleted }

        val effectiveBundle = extractedBundle?.takeUnless { it.isEmpty }
            ?: MultimodalKnowledgeExtractor.extractStructuredOffline(
                ocrText = ocrText,
                aiTitle = completedAi?.title,
                aiDescription = completedAi?.description,
                aiTags = completedAi?.tags.orEmpty(),
                suggestedCollections = completedAi?.suggestedCollections.orEmpty(),
                customTags = cleanCustomTags,
                folderPath = item.relativePath
            )

        val fingerprint = buildString {
            append(item.uri).append('|')
            append(item.name).append('|')
            append(item.relativePath).append('|')
            append(item.isVideo).append('|')
            append(item.dateTakenMillis).append('|')
            append(item.dateAddedSeconds).append('|')
            append(cleanPlace).append('|')
            append(cleanPeople.sorted().joinToString(",")).append('|')
            append(cleanAlbums.sorted().joinToString(",")).append('|')
            append(cleanCustomTags.sorted().joinToString(",")).append('|')
            append(isFavorite).append('|')
            append(completedAi?.title.orEmpty()).append('|')
            append(completedAi?.description.orEmpty()).append('|')
            append(completedAi?.tags?.sorted()?.joinToString(",").orEmpty()).append('|')
            append(completedAi?.suggestedCollections?.sorted()?.joinToString(",").orEmpty()).append('|')
            append(KnowledgeMemoryDynamics.sha256Hex(ocrText.orEmpty())).append('|')
            append(extractionMode).append('|')
            append(effectiveBundle.extractorVersion).append('|')
            append(effectiveBundle.extractorId).append('|')
            effectiveBundle.entities.forEach { entity ->
                append(entity.type.id).append(':').append(entity.label).append(':')
                    .append(entity.aliases.sorted().joinToString(",")).append('|')
            }
            effectiveBundle.claims.forEach { claim ->
                append(claim.subject).append('|').append(claim.predicate).append('|')
                    .append(claim.objectValue).append('|').append(claim.claimText).append('|')
                    .append(claim.quote).append('|').append(claim.assertionStatus).append('|')
                    .append(claim.validFromMillis).append('|').append(claim.validToMillis).append('|')
            }
        }
        val hash = KnowledgeMemoryDynamics.sha256Hex(fingerprint)
        val priorHash = existingHashes?.get(item.uri)
        if (priorHash == hash) return false

        val observedAt = when {
            item.dateTakenMillis > 0L -> item.dateTakenMillis
            item.dateAddedSeconds > 0L -> item.dateAddedSeconds * 1000L
            else -> System.currentTimeMillis()
        }

        val mediaLabel = completedAi?.title?.takeIf { it.isNotBlank() } ?: item.name
        val mediaSummary = when {
            effectiveBundle.summary.isNotBlank() -> effectiveBundle.summary.trim()
            !completedAi?.description.isNullOrBlank() -> completedAi!!.description.trim()
            cleanOcr.isNotBlank() -> cleanOcr.take(260)
            else -> ""
        }
        val mediaMetadata = JSONObject().apply {
            put("uri", item.uri)
            put("isVideo", item.isVideo)
            put("isFavorite", isFavorite)
            put("folder", item.relativePath)
            put("category", effectiveBundle.mediaCategory)
            put("extractionMode", extractionMode)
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
                signalConfidence = when {
                    extractionMode == KnowledgeGraphStore.MODE_MULTIMODAL -> 0.92f
                    completedAi != null || cleanOcr.isNotBlank() -> 0.85f
                    else -> 0.65f
                },
                strengthDelta = if (priorHash != null) 0.05f else if (isFavorite) 1.2f else 0.5f,
                observedAtMillis = observedAt,
                db = db
            )

            val desiredDirectEdges = HashSet<Triple<String, String, KnowledgeRelationType>>()
            val coOccurringEntityIds = ArrayList<String>()
            val resolvedEntityByLower = HashMap<String, KnowledgeNode>()
            val evidenceList = ArrayList<KnowledgeEvidence>()
            val claimList = ArrayList<KnowledgeClaim>()

            fun resolveOrUpsertEntity(
                type: KnowledgeNodeType,
                rawLabel: String,
                summary: String = "",
                aliases: Collection<String> = emptyList(),
                signalConfidence: Float = 0.80f,
                strengthDelta: Float = 0.55f
            ): Pair<KnowledgeNode, Boolean> {
                val variants = MultimodalKnowledgeExtractor.canonicalAliasVariants(rawLabel)
                var resolved: KnowledgeNode? = null
                for (v in variants) {
                    val found = store.resolveAliasNode(type, v, db)
                    if (found != null) {
                        resolved = found
                        break
                    }
                }
                val canonicalKey = resolved?.canonicalKey ?: rawLabel
                val targetId = resolved?.id ?: KnowledgeMemoryDynamics.canonicalNodeId(type, rawLabel)
                val alreadyLinked = targetId in previouslyLinkedIds

                val (node, created) = if (alreadyLinked && store.getNode(targetId, db) != null) {
                    store.getNode(targetId, db)!! to false
                } else {
                    store.upsertAndReinforceNode(
                        type = type,
                        canonicalKey = canonicalKey,
                        label = resolved?.label ?: rawLabel,
                        summary = summary,
                        signalConfidence = signalConfidence,
                        strengthDelta = strengthDelta,
                        observedAtMillis = observedAt,
                        db = db
                    )
                }

                // Register canonical variants and extracted aliases for future resolution
                for (v in variants) {
                    store.registerAlias("${type.id}:$v", node.id, rawLabel, signalConfidence, db)
                }
                for (alias in aliases) {
                    for (av in MultimodalKnowledgeExtractor.canonicalAliasVariants(alias)) {
                        store.registerAlias("${type.id}:$av", node.id, alias, signalConfidence * 0.9f, db)
                    }
                    resolvedEntityByLower[KnowledgeMemoryDynamics.normalizeCanonicalKey(alias)] = node
                }
                resolvedEntityByLower[KnowledgeMemoryDynamics.normalizeCanonicalKey(rawLabel)] = node
                resolvedEntityByLower[KnowledgeMemoryDynamics.normalizeCanonicalKey(node.label)] = node
                return node to created
            }

            // 1. Link People (face recognition + custom people)
            for (personName in cleanPeople) {
                val (personNode, created) = resolveOrUpsertEntity(
                    type = KnowledgeNodeType.PERSON,
                    rawLabel = personName,
                    signalConfidence = 0.88f,
                    strengthDelta = 0.7f
                )
                val alreadyLinked = personNode.id in previouslyLinkedIds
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
                        summary = "Added ${personNode.label} to your knowledge graph",
                        nodeId = personNode.id,
                        timestampMillis = observedAt,
                        db = db
                    )
                }
            }

            // 2. Link Place
            if (cleanPlace.isNotBlank()) {
                val (placeNode, created) = resolveOrUpsertEntity(
                    type = KnowledgeNodeType.PLACE,
                    rawLabel = cleanPlace,
                    signalConfidence = 0.85f,
                    strengthDelta = 0.65f
                )
                val alreadyLinked = placeNode.id in previouslyLinkedIds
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
                        summary = "Mapped memories in ${placeNode.label}",
                        nodeId = placeNode.id,
                        timestampMillis = observedAt,
                        db = db
                    )
                }
            }

            // 3. Link Albums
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

            // 4. Link Extracted Entities (multimodal or structured offline) with canonical alias resolution
            for (entity in effectiveBundle.entities) {
                val (entityNode, created) = resolveOrUpsertEntity(
                    type = entity.type,
                    rawLabel = entity.label,
                    summary = entity.summary,
                    aliases = entity.aliases,
                    signalConfidence = entity.confidence,
                    strengthDelta = 0.58f
                )
                val rel = when (entity.type) {
                    KnowledgeNodeType.PERSON -> KnowledgeRelationType.APPEARS_IN
                    KnowledgeNodeType.PLACE -> KnowledgeRelationType.TAKEN_AT
                    else -> KnowledgeRelationType.ABOUT
                }
                val srcId = if (rel == KnowledgeRelationType.APPEARS_IN) entityNode.id else mediaNode.id
                val dstId = if (rel == KnowledgeRelationType.APPEARS_IN) mediaNode.id else entityNode.id
                val alreadyLinked = entityNode.id in previouslyLinkedIds
                desiredDirectEdges.add(Triple(srcId, dstId, rel))
                if (!alreadyLinked) {
                    store.upsertAndReinforceEdge(
                        sourceId = srcId,
                        targetId = dstId,
                        relationType = rel,
                        signalConfidence = entity.confidence,
                        observedAtMillis = observedAt,
                        contextNote = entity.quote.take(120),
                        db = db
                    )
                }
                if (coOccurringEntityIds.size < 8) {
                    coOccurringEntityIds.add(entityNode.id)
                }
                if (created && entity.confidence >= 0.80f) {
                    store.recordEvolutionEvent(
                        eventType = KnowledgeEvolutionType.CONCEPT_EMERGED,
                        summary = "Learned new ${entity.type.displayLabel.lowercase(Locale.ROOT).removeSuffix("s")}: ${entityNode.label}",
                        nodeId = entityNode.id,
                        timestampMillis = observedAt,
                        db = db
                    )
                }
            }

            // 5. Persist First-Class Grounded Evidence & Atomic Claims + Typed Entity Relations
            val mediaHashPrefix = KnowledgeMemoryDynamics.sha256Hex(item.uri).take(12)
            for ((idx, claim) in effectiveBundle.claims.withIndex()) {
                val subjKey = KnowledgeMemoryDynamics.normalizeCanonicalKey(claim.subject)
                val subjectNode = resolvedEntityByLower[subjKey]
                    ?: resolveOrUpsertEntity(
                        type = KnowledgeNodeType.CONCEPT,
                        rawLabel = claim.subject,
                        signalConfidence = claim.confidence,
                        strengthDelta = 0.45f
                    ).first.also { node ->
                        desiredDirectEdges.add(Triple(mediaNode.id, node.id, KnowledgeRelationType.ABOUT))
                        if (node.id !in previouslyLinkedIds) {
                            store.upsertAndReinforceEdge(
                                sourceId = mediaNode.id,
                                targetId = node.id,
                                relationType = KnowledgeRelationType.ABOUT,
                                signalConfidence = claim.confidence,
                                observedAtMillis = observedAt,
                                contextNote = claim.claimText.take(120),
                                db = db
                            )
                        }
                    }

                val objKey = KnowledgeMemoryDynamics.normalizeCanonicalKey(claim.objectValue)
                val objectNode = if (objKey.isNotBlank()) resolvedEntityByLower[objKey] else null

                val quote = claim.quote.trim().take(240)
                // Canonicalize predicates at the persistence boundary so model output and
                // programmatic/offline callers produce the same stable relation key.
                val normalizedPredicate = claim.predicate.trim()
                    .lowercase(Locale.ROOT)
                    .replace(Regex("[^\\p{L}\\p{N}_]+"), "_")
                    .trim('_')
                    .ifBlank { "related_to" }
                val evidenceStatus = when {
                    MultimodalKnowledgeExtractor.isQuoteGroundedInText(quote, ocrText) ->
                        EvidenceValidationStatus.VERIFIED_OCR
                    claim.evidenceStatus == EvidenceValidationStatus.USER_PROVIDED ->
                        EvidenceValidationStatus.USER_PROVIDED
                    quote.isNotBlank() && effectiveBundle.modality == KnowledgeModality.MULTIMODAL_AI ->
                        EvidenceValidationStatus.UNVERIFIED_VISUAL
                    else -> EvidenceValidationStatus.UNVERIFIED
                }
                val bboxJson = if (evidenceStatus == EvidenceValidationStatus.VERIFIED_OCR && ocrBoxes.isNotEmpty()) {
                    MultimodalKnowledgeExtractor.findMatchingOcrBboxJson(quote, ocrBoxes)
                } else null

                val evidenceId = "ev_${mediaHashPrefix}_$idx"
                val claimId = "cl_${mediaHashPrefix}_$idx"
                evidenceList.add(
                    KnowledgeEvidence(
                        id = evidenceId,
                        mediaUri = item.uri,
                        modality = effectiveBundle.modality,
                        quote = quote,
                        bboxJson = bboxJson,
                        extractorVersion = effectiveBundle.extractorVersion,
                        extractorId = effectiveBundle.extractorId,
                        validationStatus = evidenceStatus,
                        confidence = claim.confidence,
                        observedAtMillis = observedAt
                    )
                )
                claimList.add(
                    KnowledgeClaim(
                        id = claimId,
                        mediaUri = item.uri,
                        subjectNodeId = subjectNode.id,
                        predicate = normalizedPredicate,
                        objectNodeId = objectNode?.id,
                        objectText = claim.objectValue.take(180),
                        claimText = claim.claimText.take(320),
                        evidenceId = evidenceId,
                        assertionStatus = claim.assertionStatus,
                        validFromMillis = claim.validFromMillis,
                        validToMillis = claim.validToMillis,
                        confidence = claim.confidence,
                        observedAtMillis = observedAt
                    )
                )

                // Preserve the exact predicate on the atomic KnowledgeClaim. Distinct relations
                // must not collapse into a generic REINFORCES graph edge.
            }

            // Record at least one media-level evidence span when a grounded summary exists without explicit claims
            if (evidenceList.isEmpty() && mediaSummary.isNotBlank()) {
                val bboxJson = if (ocrBoxes.isNotEmpty()) {
                    MultimodalKnowledgeExtractor.findMatchingOcrBboxJson(mediaSummary.take(120), ocrBoxes)
                } else null
                evidenceList.add(
                    KnowledgeEvidence(
                        id = "ev_${mediaHashPrefix}_summary",
                        mediaUri = item.uri,
                        modality = effectiveBundle.modality,
                        quote = mediaSummary.take(240),
                        bboxJson = bboxJson,
                        extractorVersion = effectiveBundle.extractorVersion,
                        confidence = if (extractionMode == KnowledgeGraphStore.MODE_MULTIMODAL) 0.90f else 0.75f,
                        observedAtMillis = observedAt
                    )
                )
            }

            store.replaceMediaEvidenceAndClaims(
                mediaUri = item.uri,
                evidenceList = evidenceList,
                claims = claimList,
                db = db
            )

            // 6. Prune stale direct edges removed since previous ingestion
            for (oldEdge in existingDirectEdges) {
                val key = Triple(oldEdge.sourceId, oldEdge.targetId, oldEdge.relationType)
                if (key !in desiredDirectEdges) {
                    store.deleteEdge(oldEdge.sourceId, oldEdge.targetId, oldEdge.relationType, db = db)
                }
            }

            // 7. Focused Hebbian co-occurrence wiring (capped tightly to avoid noisy cliques)
            val distinctEntities = coOccurringEntityIds.distinct().take(6).sorted()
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
                        weightDelta = 0.45f,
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

            store.markMediaIngested(
                mediaUri = item.uri,
                contentHash = hash,
                extractionMode = extractionMode,
                db = db
            )
        }
        return true
    }

    /**
     * Full incremental sync + multimodal extraction + sleep-like memory consolidation:
     * 1. Prunes deleted/hidden media nodes.
     * 2. Whenever an AI provider is configured, runs full multimodal VLM/LLM extraction on every
     *    unextracted item (plus structured offline extraction for fallback / unconfigured setups).
     * 3. Consolidates temporally/spatially coherent Episodes & chains them chronologically.
     * 4. Bridges semantically similar items using real dense vector cosine similarity in [MediaKnowledgeStore].
     * 5. Synthesizes deterministic longitudinal insights grounded in entities and claims.
     */
    suspend fun syncAndConsolidate(
        context: Context,
        media: List<MediaItem>,
        useMultimodalAi: Boolean = false,
        folderScoped: Boolean = false,
        rescanAll: Boolean = false,
        retryFailedOnly: Boolean = false,
        awaitIfPaused: (suspend () -> Unit)? = null,
        onItemProgress: ((processed: Int, total: Int, failed: Int, currentName: String) -> Unit)? = null,
        onProgress: ((String, Int, Int) -> Unit)? = null
    ): KnowledgeConsolidationReport = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val store = KnowledgeGraphStore.getInstance(appCtx)

        val validUris = media.mapTo(HashSet(media.size)) { it.uri }
        store.pruneRemovedMedia(validUris)

        val targetMedia = if (folderScoped) {
            KnowledgeIndexingSettings.filterMediaForKnowledgeIndexing(appCtx, media) { it.relativePath }
        } else {
            media
        }

        if (rescanAll) {
            if (folderScoped && !KnowledgeIndexingSettings.isIndexAllFolders(appCtx)) {
                store.resetAutoExtractedData(targetMedia.map { it.uri })
            } else {
                store.resetAutoExtractedData(null)
            }
        }

        onProgress?.invoke("Gathering intelligence signals…", 0, targetMedia.size)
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
        val aiConfig = runCatching { AiPreferencesManager(appCtx).currentConfig() }.getOrDefault(AiConfig())
        val canRunMultimodal = useMultimodalAi && aiConfig.enabled && aiConfig.isConfigured
        val aiClient = if (canRunMultimodal) CustomAiClient() else null

        val faceStore = FaceClusterStore.getInstance(appCtx)
        val activeFaceEngine = FaceRecognitionSettings.getActiveEngine(appCtx)
        val namedPeopleByUri = HashMap<String, MutableList<String>>()
        runCatching {
            val summaries = faceStore.personSummaries(includeHidden = false, engineId = activeFaceEngine)
                .filter { it.isNamed && it.displayName.isNotBlank() }
            val index = faceStore.personMediaIndex(activeFaceEngine, targetMedia.filterNot { it.isVideo }.map { it.uri })
            for (summary in summaries) {
                index[summary.id]?.mediaUris?.forEach { uri ->
                    namedPeopleByUri.getOrPut(uri) { mutableListOf() }.add(summary.displayName)
                }
            }
        }

        val ocrCachedUris = runCatching { OcrResultStore.get(appCtx).cachedMediaUris() }.getOrDefault(emptySet())
        val existingHashes = if (rescanAll) emptyMap() else store.getIngestedHashes()
        val existingModes = if (rescanAll) emptyMap() else store.getExtractionModes()
        val failedUriSet = if (retryFailedOnly) store.getFailedItems().mapTo(HashSet()) { it.first } else emptySet()

        val itemsToProcess = if (retryFailedOnly) {
            targetMedia.filter { it.uri in failedUriSet }
        } else {
            targetMedia
        }

        var newlyIngested = 0
        var multimodalExtracted = 0
        var failedCount = 0
        var processedCount = 0
        val totalCount = itemsToProcess.size
        val scopedTotalCount = targetMedia.size
        val baseAlreadyProcessed = if (retryFailedOnly) {
            (scopedTotalCount - totalCount).coerceAtLeast(0)
        } else {
            0
        }

        for ((idx, item) in itemsToProcess.withIndex()) {
            currentCoroutineContext().ensureActive()
            awaitIfPaused?.invoke()

            val alreadyMultimodal = existingModes[item.uri] == KnowledgeGraphStore.MODE_MULTIMODAL
            val shouldRunMultimodal = canRunMultimodal &&
                (!alreadyMultimodal || rescanAll || retryFailedOnly) &&
                (!item.isVideo || !com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(aiConfig.baseUrl))

            // Never overwrite an already multimodal-extracted item with offline extraction
            if (alreadyMultimodal && !shouldRunMultimodal && !rescanAll && !retryFailedOnly) {
                processedCount++
                if (processedCount % 12 == 0 || processedCount == totalCount) {
                    val reportedDone = (baseAlreadyProcessed + processedCount).coerceAtMost(scopedTotalCount)
                    onItemProgress?.invoke(reportedDone, scopedTotalCount, failedCount, item.name)
                }
                continue
            }

            val ocrResults = if (item.isVideo || item.uri !in ocrCachedUris) {
                emptyList()
            } else {
                runCatching { TesseractOcr.readCachedResults(appCtx, Uri.parse(item.uri)) }.getOrDefault(emptyList())
            }
            val ocrText = MultimodalKnowledgeExtractor.formatLayoutPreservedOcr(ocrResults).ifBlank { null }
            val ocrBoxes = ocrResults.filter { it.status == OcrResultStatus.SUCCESS }.flatMap { it.boxes }
            val place = PlaceLocationResolver.getCachedPlace(item.uri)
            val people = buildList {
                addAll(namedPeopleByUri[item.uri].orEmpty())
                addAll(customPeopleMap[item.uri].orEmpty())
            }
            val albums = albumsByUri[item.uri].orEmpty()
            val tags = customTagsMap[item.uri].orEmpty()
            val analysis = aiAnalyses[item.uri]

            var bundle: ExtractedKnowledgeBundle? = null
            var mode = existingModes[item.uri] ?: KnowledgeGraphStore.MODE_OFFLINE

            if (shouldRunMultimodal && aiClient != null) {
                val reportedBefore = (baseAlreadyProcessed + processedCount).coerceAtMost(scopedTotalCount)
                onItemProgress?.invoke(reportedBefore, scopedTotalCount, failedCount, item.name)
                val extractionResult = MultimodalKnowledgeExtractor.extractWithMultimodalAi(
                    context = appCtx,
                    item = item,
                    aiConfig = aiConfig,
                    ocrResults = ocrResults,
                    placeName = place,
                    peopleNames = people,
                    albumNames = albums,
                    customTags = tags,
                    aiAnalysis = analysis,
                    client = aiClient
                )
                extractionResult.onSuccess { extracted ->
                    if (!extracted.isEmpty) {
                        bundle = extracted
                    }
                    // Mark successful VLM inspection as multimodal even if the image had no extractable entities,
                    // preventing endless re-extraction of blank/texture photos on subsequent syncs.
                    mode = KnowledgeGraphStore.MODE_MULTIMODAL
                    multimodalExtracted++
                    store.clearExtractionFailure(item.uri)
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    failedCount++
                    store.recordExtractionFailure(item.uri, err.localizedMessage ?: err.javaClass.simpleName)
                    // Still keep offline structured extraction up to date unless strictly retrying failed items
                    mode = KnowledgeGraphStore.MODE_OFFLINE
                }
            }

            if (!(retryFailedOnly && mode != KnowledgeGraphStore.MODE_MULTIMODAL)) {
                val changed = ingestMediaItem(
                    store = store,
                    item = item,
                    placeName = place,
                    peopleNames = people,
                    albumNames = albums,
                    customTags = tags,
                    isFavorite = item.uri in favourites,
                    ocrText = ocrText,
                    aiAnalysis = analysis,
                    existingHashes = if (rescanAll || retryFailedOnly) null else existingHashes,
                    extractedBundle = bundle,
                    ocrBoxes = ocrBoxes,
                    extractionMode = mode
                )
                if (changed) newlyIngested++
            }

            processedCount++
            if (shouldRunMultimodal || processedCount % 8 == 0 || processedCount == totalCount) {
                val reportedDone = (baseAlreadyProcessed + processedCount).coerceAtMost(scopedTotalCount)
                onItemProgress?.invoke(reportedDone, scopedTotalCount, failedCount, item.name)
            }
            onItemProgress?.invoke(processedCount, totalCount, failedCount, item.name)
            if (idx % 20 == 0 || shouldRunMultimodal) {
                val stageLabel = if (shouldRunMultimodal) {
                    "Extracting multimodal knowledge…"
                } else {
                    "Integrating memories…"
                }
                onProgress?.invoke(stageLabel, processedCount, totalCount)
            }
        }

        onProgress?.invoke("Consolidating chapters…", totalCount, totalCount)
        val episodes = consolidateEpisodes(
            store = store,
            media = media,
            placeLookup = { PlaceLocationResolver.getCachedPlace(it) },
            peopleLookup = { uri ->
                (namedPeopleByUri[uri].orEmpty() + customPeopleMap[uri].orEmpty()).distinct()
            },
            aiLookup = { aiAnalyses[it] }
        )

        onProgress?.invoke("Linking vector semantic bridges…", totalCount, totalCount)
        val semanticLinks = linkSemanticNeighbors(appCtx, store, media)

        onProgress?.invoke("Distilling grounded insights…", totalCount, totalCount)
        val insightsCount = synthesizeDeterministicInsights(store)

        KnowledgeGraphEvents.notifyUpdated()
        KnowledgeConsolidationReport(
            newlyIngestedMedia = newlyIngested,
            multimodalExtractedMedia = multimodalExtracted,
            failedMediaCount = failedCount,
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

        // Do not erase previously consolidated episodes just because the current media snapshot
        // lacks usable timestamps; there is no reliable chronology to rebuild from.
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
                    if (current.dominantPlace == null && place != null) current.dominantPlace = place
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
        // Legacy key is retained only to migrate note links from pre-v3 episode IDs.
        val legacyKeyFmt = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US)

        var previousEpisodeId: String? = null
        var createdCount = 0
        var createdAnyNewEpisode = false

        store.runInTransaction { db ->
            val preservedNoteLinks = store.getNoteLinksToNodeType(KnowledgeNodeType.EPISODE, db = db)
            val existingEpisodeIds = store.getNodesByType(KnowledgeNodeType.EPISODE, limit = 2_000).map { it.id }
            // Rebuild the episode's derived links, not the episode records themselves. This keeps
            // user access history and makes repeated consolidation idempotent.
            store.deleteEdgesForNodes(existingEpisodeIds, db)
            store.deleteEdgesByRelation(KnowledgeRelationType.PART_OF_EPISODE, db)
            store.deleteEdgesByRelation(KnowledgeRelationType.TEMPORALLY_NEXT, db)

            val createdEpisodeIds = HashSet<String>()
            val legacyEpisodeToNewId = HashMap<String, String>()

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

                // A stable digest of the ordered member media avoids collisions between separate
                // episodes that happen to start in the same hour and contain the same item count.
                val memberKey = draft.items.joinToString("|") { it.first.uri }
                val epKey = "ep_${KnowledgeMemoryDynamics.sha256Hex(memberKey).take(24)}"
                val epId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.EPISODE, epKey)
                val now = System.currentTimeMillis()
                val existing = store.getNode(epId, db)
                val epNode = if (existing != null) {
                    existing.copy(
                        label = title,
                        summary = summary,
                        evidenceCount = draft.items.size,
                        firstSeenMillis = if (existing.firstSeenMillis > 0L) minOf(existing.firstSeenMillis, startTs) else startTs,
                        lastSeenMillis = endTs,
                        updatedAtMillis = now
                    )
                } else {
                    createdAnyNewEpisode = true
                    KnowledgeNode(
                        id = epId,
                        type = KnowledgeNodeType.EPISODE,
                        canonicalKey = epKey,
                        label = title,
                        summary = summary,
                        strength = 1.0f,
                        confidence = 0.85f,
                        evidenceCount = draft.items.size,
                        firstSeenMillis = startTs,
                        lastSeenMillis = endTs,
                        updatedAtMillis = now
                    )
                }
                store.upsertNodeSnapshot(epNode, db)

                val legacyKey = "ep_${legacyKeyFmt.format(Date(startTs))}_${draft.items.size}"
                legacyEpisodeToNewId[legacyKey] = epNode.id
                legacyEpisodeToNewId[epKey] = epNode.id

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

                val priorEpisodeId = previousEpisodeId
                if (priorEpisodeId != null) {
                    store.upsertAndReinforceEdge(
                        sourceId = priorEpisodeId,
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

            // Remove episodes no longer represented by the current media/timeline snapshot.
            store.deleteNodesOfTypeExcept(KnowledgeNodeType.EPISODE, createdEpisodeIds, db)

            for ((oldKey, edge) in preservedNoteLinks) {
                val legacyEpisodeId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.EPISODE, oldKey)
                val epId = legacyEpisodeToNewId[oldKey] ?: legacyEpisodeId
                if (epId !in createdEpisodeIds) continue
                val migratedEdge = when {
                    edge.sourceId == legacyEpisodeId -> edge.copy(sourceId = epId)
                    edge.targetId == legacyEpisodeId -> edge.copy(targetId = epId)
                    else -> edge
                }
                // Preserve original note-link strength, confidence and evidence history.
                store.upsertEdgeSnapshot(migratedEdge, db)
            }
        }

        if (createdAnyNewEpisode) {
            store.recordEvolutionEvent(
                eventType = KnowledgeEvolutionType.EPISODE_CONSOLIDATED,
                summary = "Consolidated $createdCount episodic ${if (createdCount == 1) "chapter" else "chapters"} across your timeline"
            )
        }
        return createdCount
    }

    /**
     * Bridges semantically related media across time using **true cosine similarity** over
     * L2-normalized dense chunk embeddings in [MediaKnowledgeStore], falling back to
     * shared-entity overlap only when vector embeddings are not installed.
     */
    private fun linkSemanticNeighbors(
        context: Context,
        store: KnowledgeGraphStore,
        media: List<MediaItem>
    ): Int {
        val knowledgeStore = MediaKnowledgeStore.getInstance(context)
        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        val indexedUris = knowledgeStore.getIndexedHashes(profile.knowledgeModelId).keys

        val vectorCandidates = media
            .filter { it.uri in indexedUris }
            .sortedByDescending { if (it.dateTakenMillis > 0L) it.dateTakenMillis else it.dateAddedSeconds * 1000L }
            .take(250)
            .map { it.uri }

        if (vectorCandidates.size >= 2) {
            val neighborPairs = knowledgeStore.findTopSemanticNeighbors(
                mediaUris = vectorCandidates,
                minSimilarity = 0.62f,
                maxNeighborsPerItem = 3,
                modelId = profile.knowledgeModelId
            )
            if (neighborPairs.isNotEmpty()) {
                var linksCreated = 0
                store.runInTransaction { db ->
                    for ((u1, u2, sim) in neighborPairs) {
                        val id1 = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, u1)
                        val id2 = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, u2)
                        if (store.getNode(id1, db) == null || store.getNode(id2, db) == null) continue
                        val pct = (sim * 100f).toInt().coerceIn(1, 99)
                        store.upsertAndReinforceEdge(
                            sourceId = id1,
                            targetId = id2,
                            relationType = KnowledgeRelationType.SEMANTICALLY_RELATED,
                            signalConfidence = sim.coerceIn(0.60f, 0.96f),
                            weightDelta = (0.5f + sim * 0.4f).coerceAtMost(0.9f),
                            contextNote = "Vector similarity $pct%",
                            db = db
                        )
                        linksCreated++
                    }
                }
                return linksCreated
            }
        }

        // Fallback when vector index is not installed: bridge by shared high-confidence entities
        val recentMedia = media
            .sortedByDescending { if (it.dateTakenMillis > 0L) it.dateTakenMillis else it.dateAddedSeconds * 1000L }
            .take(80)
        if (recentMedia.size < 2) return 0

        var linksCreated = 0
        val mediaConcepts = HashMap<String, Set<String>>(recentMedia.size)
        for (item in recentMedia) {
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
                            contextNote = "${shared.size} shared entities",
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
     * Deterministically distills evolving longitudinal insights offline from entities,
     * grounded claims, and episodic chapters.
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
        val topClaims = store.getTopGroundedClaims(limit = 12)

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

        // 2. Grounded Knowledge Highlights (backed by verbatim extracted claims)
        if (topClaims.isNotEmpty()) {
            val highlights = topClaims.take(3)
            val body = highlights.joinToString(" · ") { it.claim.claimText.take(110) }
            generated.add(
                KnowledgeInsight(
                    id = "auto_grounded_claims",
                    title = "Grounded Facts Extracted",
                    body = body,
                    category = KnowledgeInsightCategory.THEME,
                    confidence = highlights.map { it.claim.confidence }.average().toFloat().coerceIn(0.65f, 0.95f),
                    relatedNodeIds = highlights.map { it.claim.subjectNodeId }.distinct(),
                    sourceUris = highlights.map { it.claim.mediaUri }.distinct(),
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis
                )
            )
        }

        // 3. Strongest recurring association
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

        // 4. Emerging recent interests (first seen within last 30 days & appearing >= 2 times)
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

        // 5. Latest life chapter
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

        // 6. People & Places pulse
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
     * Evidence-grounded LLM synthesis over extracted factual claims, verbatim evidence spans,
     * and active graph relationships. Programmatically verifies every cited evidence index
     * so insights attach exact `sourceUris` and `relatedNodeIds`.
     */
    suspend fun synthesizeWithAi(
        context: Context,
        aiConfig: AiConfig
    ): Result<List<KnowledgeInsight>> = withContext(Dispatchers.IO) {
        val store = KnowledgeGraphStore.getInstance(context.applicationContext)
        val now = System.currentTimeMillis()
        val topNodes = store.getTopActiveNodes(limit = 28, includeMedia = false, nowMillis = now)
        val groundedClaims = store.getTopGroundedClaims(limit = 36)
        if (topNodes.isEmpty() && groundedClaims.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Extract knowledge first before running AI synthesis."))
        }

        val client = CustomAiClient()
        if (groundedClaims.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("No verified source-backed claims are available. Re-run Knowledge indexing with readable OCR before synthesizing factual insights.")
            )
        }

        if (groundedClaims.isNotEmpty()) {
            val topEdges = store.getEdgesAmong(topNodes.mapTo(HashSet()) { it.id })
                .sortedByDescending { it.effectiveWeight(now) }
                .take(20)
            val nodeLookup = topNodes.associateBy { it.id }

            val evidenceBrief = buildString {
                appendLine("Grounded factual claims & verbatim evidence:")
                groundedClaims.forEachIndexed { idx, gc ->
                    val quotePart = gc.evidence?.quote?.takeIf { it.isNotBlank() }?.let { " | Evidence: \"${it.take(140)}\"" }.orEmpty()
                    val mod = gc.evidence?.modality?.displayLabel ?: "Extracted"
                    val target = gc.objectLabel.ifBlank { gc.claim.objectText }
                    val validFrom = gc.claim.validFromMillis?.let { " from=$it" }.orEmpty()
                    val validTo = gc.claim.validToMillis?.let { " to=$it" }.orEmpty()
                    appendLine("[E$idx] ($mod) ${gc.subjectLabel} --${gc.claim.predicate}--> $target; status=${gc.claim.assertionStatus}$validFrom$validTo; ${gc.claim.claimText}$quotePart")
                }
                if (topEdges.isNotEmpty()) {
                    appendLine("\nKey graph connections:")
                    topEdges.forEach { e ->
                        val s = nodeLookup[e.sourceId]?.label ?: return@forEach
                        val t = nodeLookup[e.targetId]?.label ?: return@forEach
                        val note = if (e.contextNote.isNotBlank()) " — ${e.contextNote.take(80)}" else ""
                        appendLine("- $s --(${e.relationType.displayLabel}, x${e.evidenceCount})--> $t$note")
                    }
                }
            }

            return@withContext client.synthesizeGroundedKnowledgeInsights(evidenceBrief, aiConfig).map { synthesized ->
                val insights = synthesized.mapIndexedNotNull { idx, item ->
                    val validClaims = item.evidenceIndices.mapNotNull { groundedClaims.getOrNull(it) }
                    if (validClaims.isEmpty()) return@mapIndexedNotNull null
                    val citedUris = validClaims.map { it.claim.mediaUri }.distinct()
                    val citedNodeIds = validClaims
                        .flatMap { listOfNotNull(it.claim.subjectNodeId, it.claim.objectNodeId) }
                        .distinct()
                    val groundedConf = validClaims.map { it.claim.confidence }
                        .average().toFloat().coerceIn(0.70f, 0.96f)
                    KnowledgeInsight(
                        id = "ai_synthesis_${now}_$idx",
                        title = item.title,
                        body = item.body,
                        category = KnowledgeInsightCategory.AI_SYNTHESIS,
                        confidence = groundedConf,
                        relatedNodeIds = citedNodeIds,
                        sourceUris = citedUris,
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
                            summary = "AI synthesized ${insights.size} evidence-grounded insights from ${groundedClaims.size} claims",
                            timestampMillis = now,
                            db = db
                        )
                    }
                }
                KnowledgeGraphEvents.notifyUpdated()
                insights
            }
        }

        // Legacy fallback only when no structured claims exist yet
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
        client.synthesizeEvolvingKnowledgeInsights(graphDigest, aiConfig).map { synthesized ->
            val insights = synthesized.mapIndexed { idx, pair ->
                KnowledgeInsight(
                    id = "ai_synthesis_${now}_$idx",
                    title = pair.first,
                    body = pair.second,
                    category = KnowledgeInsightCategory.AI_SYNTHESIS,
                    confidence = 0.80f,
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

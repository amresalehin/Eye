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
import com.amresalehin.emregallery.semantic.KnowledgeFieldType
import com.amresalehin.emregallery.semantic.MediaKnowledgeDocumentBuilder
import com.amresalehin.emregallery.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.semantic.SemanticModelManager
import com.amresalehin.emregallery.semantic.SemanticVectorMath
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
import kotlinx.coroutines.delay

data class KnowledgeConsolidationReport(
    val newlyIngestedMedia: Int,
    val multimodalExtractedMedia: Int = 0,
    val failedMediaCount: Int = 0,
    val consolidatedEpisodes: Int,
    val semanticLinksCreated: Int,
    val insightsUpdated: Int,
    val summary: KnowledgeGraphSummary,
    val lastError: String? = null
)

/**
 * Orchestrates evidence-grounded multimodal knowledge extraction, canonical entity resolution,
 * episodic memory consolidation, vector-backed semantic bridging, grounded reasoning/synthesis,
 * and user-authored notes over [KnowledgeGraphStore].
 */
object KnowledgeGraphEngine {

    private const val EPISODE_TIME_GAP_MILLIS = 6L * 60L * 60L * 1000L // 6 hours
    private const val VISUAL_DRIFT_GAP_MILLIS = 20L * 60L * 1000L // 20 minutes
    private const val LONG_DRIFT_GAP_MILLIS = 90L * 60L * 1000L // 90 minutes
    private const val BURST_GAP_MILLIS = 5L * 60L * 1000L // 5 minutes
    private const val ONE_DAY_MILLIS = 24L * 60L * 60L * 1000L
    private const val THIRTY_DAYS_MILLIS = 30L * 24L * 60L * 60L * 1000L
    private const val MAX_VECTOR_MEDOIDS = 1200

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
        },
        preserveMultimodalExtraction: Boolean = false
    ): Boolean {
        // Respect user-muted media overrides so ignored memes/screenshots never re-enter the graph.
        if (store.isMediaMuted(item.uri)) return false
        val cleanPeople = peopleNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanAlbums = albumNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanCustomTags = customTags.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanPlace = placeName?.trim().orEmpty()
        val cleanOcr = ocrText?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        val completedAi = aiAnalysis?.takeIf { it.isCompleted }

        val effectiveBundle = extractedBundle?.takeUnless { it.isEmpty }
            ?: ExtractedKnowledgeBundle(
                mediaCategory = if (item.isVideo) "video" else "photo",
                summary = completedAi?.description?.trim().orEmpty(),
                modality = KnowledgeModality.USER_TAG,
                extractorVersion = "metadata_only"
            )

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
            append(cleanOcr.take(1200)).append('|')
            append(extractionMode).append('|')
            append(if (preserveMultimodalExtraction) MultimodalKnowledgeExtractor.VERSION_MULTIMODAL else effectiveBundle.extractorVersion)
        }
        val hash = KnowledgeMemoryDynamics.sha256Hex(fingerprint)
        val priorHash = existingHashes?.get(item.uri)
        if (priorHash == hash) return false

        val learnedAt = System.currentTimeMillis()
        val observedAt = when {
            item.dateTakenMillis > 0L -> item.dateTakenMillis
            item.dateAddedSeconds > 0L -> item.dateAddedSeconds * 1000L
            else -> learnedAt
        }

        val mediaLabel = completedAi?.title?.takeIf { it.isNotBlank() } ?: item.name
        val mediaSummary = if (preserveMultimodalExtraction) {
            ""
        } else {
            when {
                effectiveBundle.summary.isNotBlank() -> effectiveBundle.summary.trim()
                !completedAi?.description.isNullOrBlank() -> completedAi!!.description.trim()
                cleanOcr.isNotBlank() -> cleanOcr.take(260)
                else -> ""
            }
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
            val existingDirectEdges = if (priorHash != null || preserveMultimodalExtraction) {
                store.getDirectMediaEdges(mediaId, db = db)
            } else {
                emptyList()
            }
            val previouslyLinkedIds = existingDirectEdges.mapTo(HashSet()) { edge ->
                if (edge.sourceId == mediaId) edge.targetId else edge.sourceId
            }
            val previousClaimPairs = if (priorHash != null && !preserveMultimodalExtraction) {
                store.getClaimEntityPairsForMedia(item.uri, db = db)
            } else {
                emptySet()
            }
            val claimLinkedNodeIds = if (preserveMultimodalExtraction) {
                store.getClaimLinkedNodeIdsForMedia(item.uri, db = db)
            } else {
                emptySet()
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
                val variants = MultimodalKnowledgeExtractor.canonicalAliasVariants(rawLabel, type)
                var resolved: KnowledgeNode? = null
                val searchTypes = when (type) {
                    KnowledgeNodeType.CONCEPT -> listOf(KnowledgeNodeType.CONCEPT, KnowledgeNodeType.PERSON, KnowledgeNodeType.PLACE)
                    else -> listOf(type)
                }
                outer@ for (searchType in searchTypes) {
                    for (v in variants) {
                        val found = store.resolveAliasNode(searchType, v, db)
                        if (found != null) {
                            resolved = found
                            break@outer
                        }
                    }
                }
                val effectiveType = resolved?.type ?: type
                val canonicalKey = resolved?.canonicalKey ?: rawLabel
                val targetId = resolved?.id ?: KnowledgeMemoryDynamics.canonicalNodeId(effectiveType, rawLabel)
                val alreadyLinked = targetId in previouslyLinkedIds

                val (node, created) = if (alreadyLinked && store.getNode(targetId, db) != null) {
                    store.getNode(targetId, db)!! to false
                } else {
                    store.upsertAndReinforceNode(
                        type = effectiveType,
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
                val finalVariants = MultimodalKnowledgeExtractor.canonicalAliasVariants(rawLabel, node.type)
                for (v in finalVariants) {
                    store.registerAlias("${node.type.id}:$v", node.id, rawLabel, signalConfidence, db)
                    resolvedEntityByLower[v] = node
                }
                for (alias in aliases) {
                    for (av in MultimodalKnowledgeExtractor.canonicalAliasVariants(alias, node.type)) {
                        store.registerAlias("${node.type.id}:$av", node.id, alias, signalConfidence * 0.9f, db)
                        resolvedEntityByLower[av] = node
                    }
                    resolvedEntityByLower[KnowledgeMemoryDynamics.normalizeCanonicalKey(alias)] = node
                }
                resolvedEntityByLower[KnowledgeMemoryDynamics.normalizeCanonicalKey(rawLabel)] = node
                resolvedEntityByLower[KnowledgeMemoryDynamics.normalizeCanonicalKey(node.label)] = node
                for (nv in MultimodalKnowledgeExtractor.canonicalAliasVariants(node.label, node.type)) {
                    resolvedEntityByLower[nv] = node
                }
                return node to created
            }

            fun findExistingEntityByVariants(rawText: String): KnowledgeNode? {
                val variants = MultimodalKnowledgeExtractor.canonicalAliasVariants(rawText)
                for (v in variants) {
                    resolvedEntityByLower[v]?.let { return it }
                }
                val norm = KnowledgeMemoryDynamics.normalizeCanonicalKey(rawText)
                resolvedEntityByLower[norm]?.let { return it }
                for (searchType in listOf(KnowledgeNodeType.PERSON, KnowledgeNodeType.PLACE, KnowledgeNodeType.CONCEPT)) {
                    for (v in variants) {
                        store.resolveAliasNode(searchType, v, db)?.let { return it }
                    }
                }
                return null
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
                        timestampMillis = learnedAt,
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
                        timestampMillis = learnedAt,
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

            // 3b. Link explicit user-authored custom tags (no noisy offline OCR/regex extraction)
            for (rawTag in cleanCustomTags) {
                val cleanTag = KnowledgeMemoryDynamics.cleanEntityLabel(rawTag) ?: continue
                val (tagNode, created) = resolveOrUpsertEntity(
                    type = KnowledgeNodeType.CONCEPT,
                    rawLabel = cleanTag,
                    signalConfidence = 0.92f,
                    strengthDelta = 0.60f
                )
                val alreadyLinked = tagNode.id in previouslyLinkedIds
                desiredDirectEdges.add(Triple(mediaNode.id, tagNode.id, KnowledgeRelationType.ABOUT))
                if (!alreadyLinked) {
                    store.upsertAndReinforceEdge(
                        sourceId = mediaNode.id,
                        targetId = tagNode.id,
                        relationType = KnowledgeRelationType.ABOUT,
                        signalConfidence = 0.92f,
                        observedAtMillis = observedAt,
                        contextNote = "User tag: $cleanTag",
                        db = db
                    )
                }
                if (coOccurringEntityIds.size < 8) {
                    coOccurringEntityIds.add(tagNode.id)
                }
                if (created) {
                    store.recordEvolutionEvent(
                        eventType = KnowledgeEvolutionType.CONCEPT_EMERGED,
                        summary = "Added tag ${tagNode.label} to your knowledge graph",
                        nodeId = tagNode.id,
                        timestampMillis = learnedAt,
                        db = db
                    )
                }
            }

            // 4. Link Multimodal AI Extracted Entities with canonical alias resolution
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
                        timestampMillis = learnedAt,
                        db = db
                    )
                }
            }

            // 5. Persist First-Class Grounded Evidence & Atomic Claims + Typed Entity Relations
            if (!preserveMultimodalExtraction) {
                val desiredClaimPairs = HashSet<Pair<String, String>>()
                val mediaHashPrefix = KnowledgeMemoryDynamics.sha256Hex(item.uri).take(12)
                for ((idx, claim) in effectiveBundle.claims.withIndex()) {
                    val subjectNode = findExistingEntityByVariants(claim.subject)
                        ?: resolveOrUpsertEntity(
                            type = KnowledgeNodeType.CONCEPT,
                            rawLabel = claim.subject,
                            signalConfidence = claim.confidence,
                            strengthDelta = 0.45f
                        ).first
                    val subjRel = when (subjectNode.type) {
                        KnowledgeNodeType.PERSON -> KnowledgeRelationType.APPEARS_IN
                        KnowledgeNodeType.PLACE -> KnowledgeRelationType.TAKEN_AT
                        else -> KnowledgeRelationType.ABOUT
                    }
                    val subjSrc = if (subjRel == KnowledgeRelationType.APPEARS_IN) subjectNode.id else mediaNode.id
                    val subjDst = if (subjRel == KnowledgeRelationType.APPEARS_IN) mediaNode.id else subjectNode.id
                    val subjEdgeKey = Triple(subjSrc, subjDst, subjRel)
                    if (desiredDirectEdges.add(subjEdgeKey) && subjectNode.id !in previouslyLinkedIds) {
                        store.upsertAndReinforceEdge(
                            sourceId = subjSrc,
                            targetId = subjDst,
                            relationType = subjRel,
                            signalConfidence = claim.confidence,
                            observedAtMillis = observedAt,
                            contextNote = claim.claimText.take(120),
                            db = db
                        )
                    }

                    val objectNode = if (claim.objectValue.isNotBlank()) {
                        findExistingEntityByVariants(claim.objectValue)
                    } else null

                    val quote = claim.quote.ifBlank { claim.claimText }.take(240)
                    val bboxJson = if (ocrBoxes.isNotEmpty()) {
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
                            confidence = claim.confidence,
                            observedAtMillis = observedAt
                        )
                    )
                    claimList.add(
                        KnowledgeClaim(
                            id = claimId,
                            mediaUri = item.uri,
                            subjectNodeId = subjectNode.id,
                            predicate = claim.predicate,
                            objectNodeId = objectNode?.id,
                            objectText = claim.objectValue.take(180),
                            claimText = claim.claimText.take(320),
                            evidenceId = evidenceId,
                            confidence = claim.confidence,
                            observedAtMillis = observedAt
                        )
                    )

                    // Wire explicit grounded relation edge between subject and object entities (idempotent on retries)
                    if (objectNode != null && objectNode.id != subjectNode.id) {
                        val pair = subjectNode.id to objectNode.id
                        desiredClaimPairs.add(pair)
                        if (pair !in previousClaimPairs) {
                            store.upsertAndReinforceEdge(
                                sourceId = subjectNode.id,
                                targetId = objectNode.id,
                                relationType = KnowledgeRelationType.REINFORCES,
                                signalConfidence = claim.confidence,
                                weightDelta = 0.7f,
                                observedAtMillis = observedAt,
                                contextNote = "${claim.predicate.replace('_', ' ')}: ${claim.claimText.take(90)}",
                                db = db
                            )
                        }
                    }
                }

                // Prune/decrement stale REINFORCES edges from claims that no longer exist on this item
                for (oldPair in previousClaimPairs) {
                    if (oldPair !in desiredClaimPairs) {
                        store.decrementOrDeleteEdge(
                            sourceId = oldPair.first,
                            targetId = oldPair.second,
                            relationType = KnowledgeRelationType.REINFORCES,
                            db = db
                        )
                    }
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
            }

            // 6. Prune stale direct edges removed since previous ingestion
            val desiredEntityIds = desiredDirectEdges.mapTo(HashSet()) { (src, dst, _) ->
                if (src == mediaId) dst else src
            }
            val removedCoOccurEntityIds = HashSet<String>()
            for (oldEdge in existingDirectEdges) {
                val key = Triple(oldEdge.sourceId, oldEdge.targetId, oldEdge.relationType)
                if (key !in desiredDirectEdges) {
                    val otherId = if (oldEdge.sourceId == mediaId) oldEdge.targetId else oldEdge.sourceId
                    val shouldPreserve = preserveMultimodalExtraction && (
                        otherId in claimLinkedNodeIds ||
                            (oldEdge.relationType == KnowledgeRelationType.ABOUT && !oldEdge.contextNote.startsWith("User tag:")) ||
                            ((oldEdge.relationType == KnowledgeRelationType.APPEARS_IN || oldEdge.relationType == KnowledgeRelationType.TAKEN_AT) && oldEdge.contextNote.isNotBlank())
                        )
                    if (shouldPreserve) continue
                    store.deleteEdge(oldEdge.sourceId, oldEdge.targetId, oldEdge.relationType, db = db)
                    if (otherId !in desiredEntityIds && (
                        otherId.startsWith("${KnowledgeNodeType.PERSON.id}:") ||
                            otherId.startsWith("${KnowledgeNodeType.PLACE.id}:") ||
                            otherId.startsWith("${KnowledgeNodeType.CONCEPT.id}:")
                        )
                    ) {
                        removedCoOccurEntityIds.add(otherId)
                    }
                }
            }

            // Decrement/delete CO_OCCURS_WITH edges involving entities removed from this media item
            if (removedCoOccurEntityIds.isNotEmpty()) {
                val prevCoEntities = previouslyLinkedIds.filter { id ->
                    id.startsWith("${KnowledgeNodeType.PERSON.id}:") ||
                        id.startsWith("${KnowledgeNodeType.PLACE.id}:") ||
                        id.startsWith("${KnowledgeNodeType.CONCEPT.id}:")
                }
                val decrementedPairs = HashSet<Pair<String, String>>()
                for (removedId in removedCoOccurEntityIds) {
                    for (otherId in prevCoEntities) {
                        if (otherId == removedId) continue
                        val e1 = if (removedId < otherId) removedId else otherId
                        val e2 = if (removedId < otherId) otherId else removedId
                        if (decrementedPairs.add(e1 to e2)) {
                            store.decrementOrDeleteEdge(
                                sourceId = e1,
                                targetId = e2,
                                relationType = KnowledgeRelationType.CO_OCCURS_WITH,
                                db = db
                            )
                        }
                    }
                }
            }

            // 7. Focused Hebbian co-occurrence wiring (capped tightly to avoid noisy cliques)
            val distinctEntities = coOccurringEntityIds.distinct().take(6).sorted()
            for (i in 0 until distinctEntities.size) {
                for (j in i + 1 until distinctEntities.size) {
                    val e1 = distinctEntities[i]
                    val e2 = distinctEntities[j]
                    if ((priorHash != null || preserveMultimodalExtraction) && e1 in previouslyLinkedIds && e2 in previouslyLinkedIds) continue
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
                                timestampMillis = learnedAt,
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
     *    unextracted item (metadata-only sync when AI is unconfigured).
     * 3. Consolidates temporally/spatially coherent Episodes & chains them chronologically.
     * 4. Bridges semantically similar items using real dense vector cosine similarity in [MediaKnowledgeStore].
     * 5. Synthesizes deterministic longitudinal insights grounded in entities and claims.
     */
    suspend fun syncAndConsolidate(
        context: Context,
        media: List<MediaItem>,
        useMultimodalAi: Boolean = true,
        folderScoped: Boolean = false,
        rescanAll: Boolean = false,
        retryFailedOnly: Boolean = false,
        aiConfigOverride: AiConfig? = null,
        awaitIfPaused: (suspend () -> Unit)? = null,
        onItemProgress: ((processed: Int, total: Int, failed: Int, currentName: String) -> Unit)? = null,
        onProgress: ((String, Int, Int) -> Unit)? = null
    ): KnowledgeConsolidationReport = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val store = KnowledgeGraphStore.getInstance(appCtx)

        val mutedUris = store.getMutedMediaUris()
        val validUris = media.asSequence()
            .filterNot { it.uri in mutedUris }
            .mapTo(HashSet(media.size)) { it.uri }
        if (validUris.isNotEmpty()) store.pruneRemovedMedia(validUris)

        val unmutedMedia = if (mutedUris.isEmpty()) media else media.filterNot { it.uri in mutedUris }
        val targetMedia = if (folderScoped) {
            KnowledgeIndexingSettings.filterMediaForKnowledgeIndexing(appCtx, unmutedMedia) { it.relativePath }
        } else {
            unmutedMedia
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
        val aiConfig = aiConfigOverride ?: runCatching {
            KnowledgeIndexingSettings.resolveKnowledgeAiConfig(appCtx)
        }.getOrDefault(AiConfig())
        val canRunMultimodal = useMultimodalAi && aiConfig.enabled && aiConfig.isConfigured
        val aiClient = if (canRunMultimodal) CustomAiClient() else null
        val isOnDeviceVlm = canRunMultimodal &&
            com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(aiConfig.baseUrl)
        val eligibleMedia = if (isOnDeviceVlm) targetMedia.filterNot { it.isVideo } else targetMedia

        val faceStore = FaceClusterStore.getInstance(appCtx)
        val activeFaceEngine = FaceRecognitionSettings.getActiveEngine(appCtx)
        val namedPeopleByUri = HashMap<String, MutableList<String>>()
        runCatching {
            val summaries = faceStore.loadVisiblePeopleCached(activeFaceEngine)
                .filter { it.isNamed && it.displayName.isNotBlank() }
            val index = faceStore.personMediaIndex(activeFaceEngine, eligibleMedia.filterNot { it.isVideo }.map { it.uri })
            for (summary in summaries) {
                index[summary.id]?.mediaUris?.forEach { uri ->
                    namedPeopleByUri.getOrPut(uri) { mutableListOf() }.add(summary.displayName)
                }
            }
        }

        val ocrCachedUris = runCatching { OcrResultStore.get(appCtx).cachedMediaUris() }.getOrDefault(emptySet())
        val existingHashes = if (rescanAll) emptyMap() else store.getIngestedHashes()
        val existingModes = if (rescanAll) emptyMap() else store.getExtractionModes()
        PlaceLocationResolver.hydrateFromDisk(appCtx)
        val cachedGpsLocations = runCatching { com.amresalehin.emregallery.data.PhotoMapLocationCache.getInstance(appCtx).loadAll() }.getOrDefault(emptyMap())
        val failedUriSet = if (retryFailedOnly) store.getFailedItems().mapTo(HashSet()) { it.first } else emptySet()

        val itemsToProcess = if (retryFailedOnly) {
            eligibleMedia.filter { it.uri in failedUriSet }
        } else {
            eligibleMedia
        }

        var newlyIngested = 0
        var multimodalExtracted = 0
        var failedCount = 0
        var lastErrorMessage: String? = null
        val scopedTotalCount = eligibleMedia.size
        var completedCount = if (rescanAll) {
            0
        } else if (canRunMultimodal) {
            eligibleMedia.count { existingModes[it.uri] == KnowledgeGraphStore.MODE_MULTIMODAL }
        } else {
            eligibleMedia.count { it.uri in existingHashes }
        }
        onItemProgress?.invoke(completedCount, scopedTotalCount, failedCount, "")

        for ((idx, item) in itemsToProcess.withIndex()) {
            currentCoroutineContext().ensureActive()
            awaitIfPaused?.invoke()

            val alreadyMultimodal = existingModes[item.uri] == KnowledgeGraphStore.MODE_MULTIMODAL
            val ocrResults = if (item.isVideo || item.uri !in ocrCachedUris) {
                emptyList()
            } else {
                runCatching { TesseractOcr.readCachedResults(appCtx, Uri.parse(item.uri)) }.getOrDefault(emptyList())
            }
            val ocrText = MultimodalKnowledgeExtractor.formatLayoutPreservedOcr(ocrResults).ifBlank { null }
            val ocrBoxes = ocrResults.filter { it.status == OcrResultStatus.SUCCESS }.flatMap { it.boxes }
            val place = PlaceLocationResolver.getCachedEffectivePlace(appCtx, item.uri, cachedGpsLocations)
            val people = buildList {
                addAll(namedPeopleByUri[item.uri].orEmpty())
                addAll(customPeopleMap[item.uri].orEmpty())
            }
            val albums = albumsByUri[item.uri].orEmpty()
            val tags = customTagsMap[item.uri].orEmpty()
            val analysis = aiAnalyses[item.uri]

            if (!canRunMultimodal) {
                if (retryFailedOnly) continue
                val wasIngested = item.uri in existingHashes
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
                    existingHashes = if (rescanAll) null else existingHashes,
                    extractedBundle = null,
                    ocrBoxes = ocrBoxes,
                    extractionMode = if (alreadyMultimodal) {
                        KnowledgeGraphStore.MODE_MULTIMODAL
                    } else {
                        KnowledgeGraphStore.MODE_OFFLINE
                    },
                    preserveMultimodalExtraction = alreadyMultimodal
                )
                if (changed) newlyIngested++
                if (!wasIngested || rescanAll) {
                    completedCount = (completedCount + 1).coerceAtMost(scopedTotalCount)
                }
                if (idx % 20 == 0 || idx == itemsToProcess.lastIndex) {
                    onItemProgress?.invoke(completedCount, scopedTotalCount, failedCount, item.name)
                    onProgress?.invoke("Syncing gallery metadata…", completedCount, scopedTotalCount)
                }
                continue
            }

            if (alreadyMultimodal && !rescanAll && !retryFailedOnly) {
                // Keep multimodal extraction intact while syncing newly added faces, places, tags, OCR, or favorites.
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
                    existingHashes = existingHashes,
                    extractedBundle = null,
                    ocrBoxes = ocrBoxes,
                    extractionMode = KnowledgeGraphStore.MODE_MULTIMODAL,
                    preserveMultimodalExtraction = true
                )
                if (changed) newlyIngested++
                continue
            }

            onItemProgress?.invoke(completedCount, scopedTotalCount, failedCount, item.name)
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
                client = aiClient!!
            )

            var bundle: ExtractedKnowledgeBundle? = null
            var extractedOk = false
            extractionResult.onSuccess { extracted ->
                if (extracted.isEmpty) {
                    failedCount++
                    lastErrorMessage = "Empty or unparseable model response"
                    store.recordExtractionFailure(item.uri, lastErrorMessage!!)
                } else {
                    bundle = extracted
                    extractedOk = true
                    multimodalExtracted++
                    if (!alreadyMultimodal || rescanAll) {
                        completedCount = (completedCount + 1).coerceAtMost(scopedTotalCount)
                    }
                    store.clearExtractionFailure(item.uri)
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                failedCount++
                lastErrorMessage = err.localizedMessage ?: err.javaClass.simpleName
                store.recordExtractionFailure(item.uri, lastErrorMessage!!)
            }

            if (extractedOk) {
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
                    extractionMode = KnowledgeGraphStore.MODE_MULTIMODAL
                )
                if (changed) newlyIngested++
            }

            onItemProgress?.invoke(completedCount, scopedTotalCount, failedCount, item.name)
            onProgress?.invoke("Extracting knowledge…", completedCount, scopedTotalCount)
            if (!isOnDeviceVlm && aiConfig.batchDelayMs > 0L) {
                delay(aiConfig.batchDelayMs)
            }
        }

        val activeProfile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val visualVectors = runCatching {
            SemanticEmbeddingStore.getInstance(appCtx).getAllVectors(activeProfile.visionModelId)
        }.getOrDefault(emptyMap())

        onProgress?.invoke("Consolidating chapters…", scopedTotalCount, scopedTotalCount)
        val episodes = consolidateEpisodes(
            store = store,
            media = targetMedia,
            placeLookup = { PlaceLocationResolver.getCachedEffectivePlace(appCtx, it, cachedGpsLocations) },
            peopleLookup = { uri ->
                (namedPeopleByUri[uri].orEmpty() + customPeopleMap[uri].orEmpty()).distinct()
            },
            aiLookup = { aiAnalyses[it] },
            visualVectors = visualVectors
        )

        onProgress?.invoke("Linking vector semantic bridges…", scopedTotalCount, scopedTotalCount)
        val semanticLinks = linkSemanticNeighbors(appCtx, store, targetMedia)
        try {
            linkSemanticConceptNodesFromEmbedder(appCtx, store)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Concept-level synonym linking is best-effort
        }

        onProgress?.invoke("Distilling grounded insights…", scopedTotalCount, scopedTotalCount)
        synthesizeDeterministicInsights(store)
        val insightsCount = store.getInsights(limit = 40)
            .count { it.category == KnowledgeInsightCategory.AI_SYNTHESIS || it.isUserAuthored }

        KnowledgeGraphEvents.notifyUpdated()
        KnowledgeConsolidationReport(
            newlyIngestedMedia = newlyIngested,
            multimodalExtractedMedia = multimodalExtracted,
            failedMediaCount = failedCount,
            consolidatedEpisodes = episodes,
            semanticLinksCreated = semanticLinks,
            insightsUpdated = insightsCount,
            summary = store.getSummary(),
            lastError = lastErrorMessage
        )
    }

    /**
     * Groups temporally, spatially, and visually coherent media into human-readable Episodic Chapters,
     * chains consecutive episodes via `TEMPORALLY_NEXT`, and links recurring visual chapters across days
     * via `EVOLVES_FROM`.
     */
    fun consolidateEpisodes(
        store: KnowledgeGraphStore,
        media: List<MediaItem>,
        placeLookup: (String) -> String? = { null },
        peopleLookup: (String) -> List<String> = { emptyList() },
        aiLookup: (String) -> AiMediaAnalysis? = { null },
        visualVectors: Map<String, FloatArray> = emptyMap()
    ): Int {
        val datedMedia = media
            .map { item ->
                val ts = if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L
                item to ts
            }
            .filter { it.second > 0L }
            .sortedBy { it.second }

        if (datedMedia.isEmpty()) return 0

        class EpisodeDraft {
            val items: MutableList<Pair<MediaItem, Long>> = mutableListOf()
            val pendingDriftItems: MutableList<Triple<MediaItem, Long, String?>> = mutableListOf()
            var dominantPlace: String? = null
            private var centroidSum: FloatArray? = null
            private var centroidCount: Int = 0
            var normalizedCentroid: FloatArray? = null

            fun addVisualVector(vec: FloatArray?) {
                if (!isNonZeroVector(vec)) return
                val nonNullVec = vec!!
                val sum = centroidSum
                if (sum == null) {
                    centroidSum = nonNullVec.copyOf()
                    centroidCount = 1
                } else if (sum.size == nonNullVec.size) {
                    for (i in sum.indices) sum[i] += nonNullVec[i]
                    centroidCount++
                }
                centroidSum?.let {
                    normalizedCentroid = SemanticVectorMath.l2Normalize(it)
                }
            }

            fun flushPendingDrift(visualVectors: Map<String, FloatArray>) {
                for ((pendingItem, pendingTs, pendingPlace) in pendingDriftItems) {
                    items.add(pendingItem to pendingTs)
                    if (dominantPlace == null && pendingPlace != null) {
                        dominantPlace = pendingPlace
                    }
                    addVisualVector(visualVectors[pendingItem.uri])
                }
                pendingDriftItems.clear()
            }
        }

        val drafts = ArrayList<EpisodeDraft>()
        var current = EpisodeDraft()

        for ((item, ts) in datedMedia) {
            val place = placeLookup(item.uri)?.trim()?.takeIf { it.isNotBlank() }
            val vec = visualVectors[item.uri]
            if (current.items.isEmpty()) {
                current.items.add(item to ts)
                current.dominantPlace = place
                current.addVisualVector(vec)
            } else {
                val lastTs = current.pendingDriftItems.lastOrNull()?.second ?: current.items.last().second
                val timeGap = abs(ts - lastTs)
                val placeChanged = place != null && current.dominantPlace != null &&
                    !place.equals(current.dominantPlace, ignoreCase = true)

                if (timeGap > EPISODE_TIME_GAP_MILLIS || placeChanged) {
                    current.flushPendingDrift(visualVectors)
                    drafts.add(current)
                    current = EpisodeDraft().apply {
                        items.add(item to ts)
                        dominantPlace = place
                        addVisualVector(vec)
                    }
                    continue
                }

                val curCentroid = current.normalizedCentroid
                val hasComparableVec = isNonZeroVector(vec) && isNonZeroVector(curCentroid) &&
                    vec!!.size == curCentroid!!.size

                if (current.pendingDriftItems.isNotEmpty()) {
                    if (hasComparableVec && SemanticVectorMath.dotProduct(curCentroid!!, vec!!) < 0.42f) {
                        val promoted = current.pendingDriftItems.toList()
                        current.pendingDriftItems.clear()
                        drafts.add(current)
                        current = EpisodeDraft().apply {
                            for ((pItem, pTs, pPlace) in promoted) {
                                items.add(pItem to pTs)
                                if (dominantPlace == null && pPlace != null) dominantPlace = pPlace
                                addVisualVector(visualVectors[pItem.uri])
                            }
                            items.add(item to ts)
                            if (dominantPlace == null && place != null) dominantPlace = place
                            addVisualVector(vec)
                        }
                    } else {
                        current.flushPendingDrift(visualVectors)
                        current.items.add(item to ts)
                        if (current.dominantPlace == null && place != null) current.dominantPlace = place
                        current.addVisualVector(vec)
                    }
                } else if (timeGap > VISUAL_DRIFT_GAP_MILLIS && hasComparableVec) {
                    val visSim = SemanticVectorMath.dotProduct(curCentroid!!, vec!!)
                    if (timeGap > LONG_DRIFT_GAP_MILLIS && visSim < 0.38f) {
                        drafts.add(current)
                        current = EpisodeDraft().apply {
                            items.add(item to ts)
                            dominantPlace = place
                            addVisualVector(vec)
                        }
                    } else if (visSim < 0.42f) {
                        current.pendingDriftItems.add(Triple(item, ts, place))
                    } else {
                        current.items.add(item to ts)
                        if (current.dominantPlace == null && place != null) current.dominantPlace = place
                        current.addVisualVector(vec)
                    }
                } else {
                    current.items.add(item to ts)
                    if (current.dominantPlace == null && place != null) current.dominantPlace = place
                    current.addVisualVector(vec)
                }
            }
        }
        current.flushPendingDrift(visualVectors)
        if (current.items.isNotEmpty()) drafts.add(current)

        val meaningfulDrafts = drafts.filter { draft ->
            draft.items.size >= 2 || draft.items.any { (m, _) ->
                aiLookup(m.uri)?.isCompleted == true || peopleLookup(m.uri).isNotEmpty()
            }
        }

        val dayFmt = SimpleDateFormat("MMM d, yyyy", Locale.US)
        val monthDayFmt = SimpleDateFormat("MMM d", Locale.US)
        val keyFmt = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US)

        data class FinalizedEpisode(
            val node: KnowledgeNode,
            val startTs: Long,
            val endTs: Long,
            val centroid: FloatArray?
        )

        var previousEpisodeId: String? = null
        var createdCount = 0
        val finalizedEpisodes = ArrayList<FinalizedEpisode>(meaningfulDrafts.size)

        store.runInTransaction { db ->
            val existingEpisodes = store.getEpisodesWithMedia(db = db)
            store.deleteEdgesByRelation(KnowledgeRelationType.PART_OF_EPISODE, db = db)
            store.deleteEdgesByRelation(KnowledgeRelationType.TEMPORALLY_NEXT, db = db)
            store.deleteEdgesByRelation(KnowledgeRelationType.EVOLVES_FROM, sourcePrefix = "${KnowledgeNodeType.EPISODE.id}:", db = db)
            store.deleteEdgesByRelation(KnowledgeRelationType.TAKEN_AT, sourcePrefix = "${KnowledgeNodeType.EPISODE.id}:", db = db)
            val createdEpisodeIds = HashSet<String>()
            val matchedExistingIds = HashSet<String>()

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

                val epMeta = JSONObject().apply {
                    put("startMillis", startTs)
                    put("endMillis", endTs)
                    put("itemCount", draft.items.size)
                    if (draft.normalizedCentroid != null) put("hasVisualCentroid", true)
                }.toString()

                val baseEpKey = "ep_${keyFmt.format(Date(startTs))}"
                var epKey = baseEpKey
                var suffix = 2
                while (KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.EPISODE, epKey) in createdEpisodeIds) {
                    epKey = "${baseEpKey}_$suffix"
                    suffix++
                }
                val draftMediaIds = draft.items.mapTo(HashSet(draft.items.size)) {
                    KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, it.first.uri)
                }
                val unmatchedExisting = existingEpisodes.filter { (ep, _) -> ep.id !in matchedExistingIds }
                val matchedEntry = unmatchedExisting.firstOrNull { (ep, _) -> ep.canonicalKey == epKey }
                    ?: unmatchedExisting.firstOrNull { (ep, _) -> ep.canonicalKey.startsWith("${baseEpKey}_") }
                    ?: unmatchedExisting.mapNotNull { entry ->
                        val existingMedia = entry.second
                        if (existingMedia.isEmpty()) return@mapNotNull null
                        val overlap = draftMediaIds.count { it in existingMedia }
                        if (overlap == 0) return@mapNotNull null
                        val minSize = minOf(draftMediaIds.size, existingMedia.size).coerceAtLeast(1)
                        val ratio = overlap.toFloat() / minSize.toFloat()
                        if (ratio >= 0.5f) entry to (overlap * 10f + ratio) else null
                    }.maxByOrNull { it.second }?.first

                val epNode = if (matchedEntry != null) {
                    val existingEp = matchedEntry.first
                    matchedExistingIds.add(existingEp.id)
                    val keepCustomLabel = existingEp.isPinned || existingEp.source == KnowledgeSource.USER_VERIFIED
                    val updatedEp = existingEp.copy(
                        label = if (keepCustomLabel && existingEp.label.isNotBlank()) existingEp.label else title,
                        summary = summary,
                        metadataJson = epMeta,
                        confidence = maxOf(existingEp.confidence, 0.85f),
                        evidenceCount = maxOf(existingEp.evidenceCount, draft.items.size),
                        firstSeenMillis = if (existingEp.firstSeenMillis > 0L) minOf(existingEp.firstSeenMillis, startTs) else startTs,
                        lastSeenMillis = maxOf(existingEp.lastSeenMillis, endTs),
                        updatedAtMillis = System.currentTimeMillis()
                    )
                    store.saveNodePreservingState(updatedEp, db = db)
                    updatedEp
                } else {
                    store.upsertAndReinforceNode(
                        type = KnowledgeNodeType.EPISODE,
                        canonicalKey = epKey,
                        label = title,
                        summary = summary,
                        metadataJson = epMeta,
                        signalConfidence = 0.85f,
                        strengthDelta = (0.5f + draft.items.size * 0.12f).coerceAtMost(2.5f),
                        observedAtMillis = endTs,
                        db = db
                    ).first
                }
                finalizedEpisodes.add(FinalizedEpisode(epNode, startTs, endTs, draft.normalizedCentroid))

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
                    val resolvedPlace = store.resolveAliasNode(
                        KnowledgeNodeType.PLACE,
                        KnowledgeMemoryDynamics.normalizeCanonicalKey(topPlace),
                        db
                    ) ?: store.getNode(KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PLACE, topPlace), db)
                    if (resolvedPlace != null) {
                        store.upsertAndReinforceEdge(
                            sourceId = epNode.id,
                            targetId = resolvedPlace.id,
                            relationType = KnowledgeRelationType.TAKEN_AT,
                            signalConfidence = 0.85f,
                            observedAtMillis = endTs,
                            db = db
                        )
                    }
                }
                for (person in topPeople) {
                    val resolvedPerson = store.resolveAliasNode(
                        KnowledgeNodeType.PERSON,
                        KnowledgeMemoryDynamics.normalizeCanonicalKey(person),
                        db
                    ) ?: store.getNode(KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PERSON, person), db)
                    if (resolvedPerson != null) {
                        store.setEdgeExact(
                            sourceId = resolvedPerson.id,
                            targetId = epNode.id,
                            relationType = KnowledgeRelationType.APPEARS_IN,
                            weight = 1.0f,
                            confidence = 0.85f,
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

            // Link recurring visual chapters separated by at least 24 hours via EVOLVES_FROM
            for (i in finalizedEpisodes.indices) {
                val newer = finalizedEpisodes[i]
                val cNew = newer.centroid ?: continue
                var bestMatch: Pair<FinalizedEpisode, Float>? = null
                for (j in 0 until i) {
                    val older = finalizedEpisodes[j]
                    val cOld = older.centroid ?: continue
                    if (cNew.size != cOld.size) continue
                    val gap = abs(newer.startTs - older.endTs)
                    if (gap < ONE_DAY_MILLIS) continue
                    val sim = SemanticVectorMath.dotProduct(cNew, cOld)
                    if (sim >= 0.76f && (bestMatch == null || sim > bestMatch!!.second)) {
                        bestMatch = older to sim
                    }
                }
                bestMatch?.let { (older, sim) ->
                    val pct = (sim * 100f).toInt().coerceIn(1, 99)
                    val days = (abs(newer.startTs - older.endTs) / ONE_DAY_MILLIS).coerceAtLeast(1L)
                    store.upsertAndReinforceEdge(
                        sourceId = newer.node.id,
                        targetId = older.node.id,
                        relationType = KnowledgeRelationType.EVOLVES_FROM,
                        signalConfidence = sim.coerceIn(0.70f, 0.96f),
                        weightDelta = (0.55f + sim * 0.35f).coerceAtMost(0.9f),
                        observedAtMillis = newer.endTs,
                        contextNote = "Recurring chapter · $pct% · ${days}d later",
                        db = db
                    )
                }
            }

            // Delete only obsolete, unpinned, non-user-verified episodes (cleaning FTS & aliases)
            val staleEpisodeIds = existingEpisodes
                .map { it.first }
                .filter { ep ->
                    ep.id !in matchedExistingIds &&
                        ep.id !in createdEpisodeIds &&
                        !ep.isPinned &&
                        ep.source != KnowledgeSource.USER_VERIFIED
                }
                .map { it.id }
            if (staleEpisodeIds.isNotEmpty()) {
                store.deleteNodeIdsInternal(db, staleEpisodeIds)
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
     * Bridges semantically related media across time by fusing:
     * 1. Visual vectors from [SemanticEmbeddingStore] (CLIP / SigLIP 2)
     * 2. Isolated `CAPTION` vectors (title, description, tags, meaningful folders)
     * 3. Isolated `OCR` vectors (pure extracted text)
     * 4. `SEARCH_DOC` fallback vectors when channel vectors are not yet indexed
     *
     * Suppresses near-duplicate bursts (< 5 min, >= 0.90 visual similarity), reserves slots for
     * cross-day/cross-episode matches, and emits directed `EVOLVES_FROM` edges (newer -> older)
     * for cross-day evolutions.
     */
    private fun linkSemanticNeighbors(
        context: Context,
        store: KnowledgeGraphStore,
        media: List<MediaItem>
    ): Int {
        val knowledgeStore = MediaKnowledgeStore.getInstance(context)
        val semanticStore = SemanticEmbeddingStore.getInstance(context)
        val profile = SemanticIndexingSettings.getSelectedProfile(context)

        val visualVectors = runCatching { semanticStore.getAllVectors(profile.visionModelId) }.getOrDefault(emptyMap())
        val captionVectors = runCatching { knowledgeStore.getChannelVectors(profile.knowledgeModelId, KnowledgeFieldType.CAPTION) }.getOrDefault(emptyMap())
        val ocrVectors = runCatching { knowledgeStore.getChannelVectors(profile.knowledgeModelId, KnowledgeFieldType.OCR) }.getOrDefault(emptyMap())
        val docVectors = runCatching { knowledgeStore.getChannelVectors(profile.knowledgeModelId, KnowledgeFieldType.SEARCH_DOC) }.getOrDefault(emptyMap())

        if (visualVectors.isNotEmpty() || captionVectors.isNotEmpty() || ocrVectors.isNotEmpty() || docVectors.isNotEmpty()) {
            val episodeByMediaId = HashMap<String, String>()
            val mediaIds = media.map { KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, it.uri) }.toSet()
            if (mediaIds.isNotEmpty()) {
                for (edge in store.getTopEdgesByRelation(KnowledgeRelationType.PART_OF_EPISODE, limit = 5000)) {
                    if (edge.sourceId in mediaIds) {
                        episodeByMediaId[edge.sourceId] = edge.targetId
                    }
                }
            }
            val links = linkMultimodalTemporalNeighbors(
                store = store,
                media = media,
                visualVectors = visualVectors,
                captionVectors = captionVectors,
                ocrVectors = ocrVectors,
                docVectors = docVectors,
                episodeByMediaId = episodeByMediaId
            )
            if (links > 0) return links
        }

        // Fallback when vector index is not installed: bridge by shared high-confidence entities
        val recentMedia = media
            .sortedByDescending { if (it.dateTakenMillis > 0L) it.dateTakenMillis else it.dateAddedSeconds * 1000L }
            .take(150)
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
        val recentMediaIds = recentMedia.mapTo(HashSet(recentMedia.size)) {
            KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, it.uri)
        }
        store.runInTransaction { db ->
            val existingMediaEdges = store.getEdgesByRelationWithPrefix(
                relationType = KnowledgeRelationType.SEMANTICALLY_RELATED,
                sourcePrefix = "${KnowledgeNodeType.MEDIA.id}:",
                db = db
            )
            for (edge in existingMediaEdges) {
                if (edge.sourceId in recentMediaIds && edge.targetId in recentMediaIds) {
                    store.deleteEdge(edge.sourceId, edge.targetId, edge.relationType, db = db)
                }
            }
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
     * Cleans up legacy unpinned deterministic boilerplate insights (THEME, CHAPTER, CONNECTION, TREND)
     * that merely rephrased existing CONCEPT/EPISODE nodes and edges. Real insights come from
     * grounded AI Synthesis (`synthesizeWithAi`) and user-authored notes.
     */
    fun synthesizeDeterministicInsights(
        store: KnowledgeGraphStore,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val redundantCategories = setOf(
            KnowledgeInsightCategory.THEME,
            KnowledgeInsightCategory.CHAPTER,
            KnowledgeInsightCategory.CONNECTION,
            KnowledgeInsightCategory.TREND
        )
        store.getInsights(limit = 200)
            .filter { !it.isPinned && !it.isUserAuthored && it.category in redundantCategories }
            .forEach { store.deleteInsight(it.id) }
        return 0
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
        val groundedClaims = store.getDiverseGroundedClaims(limit = 36, maxPerMedia = 3)
        if (topNodes.isEmpty() && groundedClaims.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Extract knowledge first before running AI synthesis."))
        }

        val client = CustomAiClient()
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
                    appendLine("[E$idx] ($mod) ${gc.claim.claimText}$quotePart")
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
                val evolutionEdges = store.getTopEdgesByRelation(KnowledgeRelationType.EVOLVES_FROM, limit = 8)
                if (evolutionEdges.isNotEmpty()) {
                    val evoIds = evolutionEdges.flatMap { listOf(it.sourceId, it.targetId) }.toSet()
                    val evoNodes = store.getNodesByIds(evoIds)
                    appendLine("\nTemporal evolution chains:")
                    evolutionEdges.forEach { e ->
                        val s = evoNodes[e.sourceId]?.label ?: return@forEach
                        val t = evoNodes[e.targetId]?.label ?: return@forEach
                        val note = if (e.contextNote.isNotBlank()) " (${e.contextNote.take(80)})" else ""
                        appendLine("- $s evolves from $t$note")
                    }
                }
            }

            return@withContext client.synthesizeGroundedKnowledgeInsights(evidenceBrief, aiConfig).map { synthesized ->
                val insights = synthesized.mapIndexedNotNull { idx, item ->
                    val validClaims = item.evidenceIndices.mapNotNull { groundedClaims.getOrNull(it) }
                    val citedUris = validClaims.map { it.claim.mediaUri }.distinct()
                    val citedNodeIds = validClaims
                        .flatMap { listOfNotNull(it.claim.subjectNodeId, it.claim.objectNodeId) }
                        .distinct()
                        .ifEmpty { topNodes.take(3).map { it.id } }
                    val groundedConf = if (validClaims.isNotEmpty()) {
                        validClaims.map { it.claim.confidence }.average().toFloat().coerceIn(0.70f, 0.96f)
                    } else {
                        0.72f
                    }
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

        val combinedText = "$cleanTitle $cleanBody"
        val noteTokens = combinedText
            .lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }
            .distinct()
        val ftsCandidateMap = store.searchNodeIdsByText(combinedText, noteTokens, limit = 160)
        val candidateNodes = LinkedHashMap<String, KnowledgeNode>()
        if (ftsCandidateMap.isNotEmpty()) {
            store.getNodesByIds(ftsCandidateMap.keys).values.forEach { candidateNodes[it.id] = it }
        }
        store.getAllNonMediaNodes(limit = 400).forEach { candidateNodes.putIfAbsent(it.id, it) }

        fun matchesWordBoundary(haystack: String, needle: String): Boolean {
            if (needle.length < 3) return false
            val escaped = Regex.escape(needle)
            return Regex("(?iu)(?<![\\p{L}\\p{N}])$escaped(?![\\p{L}\\p{N}])").containsMatchIn(haystack)
        }

        val autoMatchedIds = candidateNodes.values
            .filter { node ->
                if (node.type == KnowledgeNodeType.NOTE) return@filter false
                val matchedAlias = ftsCandidateMap[node.id].orEmpty()
                matchesWordBoundary(combinedText, node.label) ||
                    (matchedAlias.isNotBlank() && matchesWordBoundary(combinedText, matchedAlias))
            }
            .map { it.id }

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
                summary = "Recorded note \"$cleanTitle\" linked to ${allTargetIds.size} entities",
                nodeId = noteNode.id,
                timestampMillis = nowMillis,
                db = db
            )
        }
        KnowledgeGraphEvents.notifyUpdated(createdNote.id)
        return createdNote
    }

    private fun isNonZeroVector(vec: FloatArray?): Boolean {
        if (vec == null || vec.isEmpty()) return false
        for (v in vec) {
            if (v != 0f && v.isFinite()) return true
        }
        return false
    }

    internal fun linkMultimodalTemporalNeighbors(
        store: KnowledgeGraphStore,
        media: List<MediaItem>,
        visualVectors: Map<String, FloatArray> = emptyMap(),
        captionVectors: Map<String, FloatArray> = emptyMap(),
        ocrVectors: Map<String, FloatArray> = emptyMap(),
        docVectors: Map<String, FloatArray> = emptyMap(),
        episodeByMediaId: Map<String, String> = emptyMap(),
        minSimilarity: Float = 0.64f,
        maxNeighborsPerItem: Int = 3
    ): Int {
        data class IndexedMediaItem(
            val uri: String,
            val nodeId: String,
            val ts: Long,
            val episodeId: String?,
            val vis: FloatArray?,
            val cap: FloatArray?,
            val ocr: FloatArray?,
            val doc: FloatArray?
        )

        val candidateNodeIds = media.map { KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, it.uri) }
        val existingMediaIds = if (candidateNodeIds.isNotEmpty()) store.getNodesByIds(candidateNodeIds).keys else emptySet()

        val rawCandidates = media.mapNotNull { item ->
            val vis = visualVectors[item.uri]?.takeIf { isNonZeroVector(it) }
            val cap = captionVectors[item.uri]?.takeIf { isNonZeroVector(it) }
            val ocr = ocrVectors[item.uri]?.takeIf { isNonZeroVector(it) }
            val doc = docVectors[item.uri]?.takeIf { isNonZeroVector(it) }
            if (vis == null && cap == null && ocr == null && doc == null) return@mapNotNull null
            val nodeId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, item.uri)
            if (nodeId !in existingMediaIds) return@mapNotNull null
            val ts = if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L
            IndexedMediaItem(
                uri = item.uri,
                nodeId = nodeId,
                ts = ts,
                episodeId = episodeByMediaId[nodeId],
                vis = vis,
                cap = cap,
                ocr = ocr,
                doc = doc
            )
        }
        if (rawCandidates.size < 2) return 0

        // Collapse burst duplicates (< 5 min apart & >= 0.90 visual similarity) to one medoid
        val sortedByTime = rawCandidates.sortedBy { it.ts }
        val medoids = ArrayList<IndexedMediaItem>(sortedByTime.size)
        for (cand in sortedByTime) {
            val prev = medoids.lastOrNull()
            val isBurstDup = if (prev != null && cand.ts > 0L && prev.ts > 0L && abs(cand.ts - prev.ts) < BURST_GAP_MILLIS) {
                val v1 = prev.vis
                val v2 = cand.vis
                v1 != null && v2 != null && v1.size == v2.size && SemanticVectorMath.dotProduct(v1, v2) >= 0.90f
            } else {
                false
            }
            if (!isBurstDup) {
                medoids.add(cand)
            }
        }

        val pool = if (medoids.size > MAX_VECTOR_MEDOIDS) {
            medoids.sortedByDescending { it.ts }.take(MAX_VECTOR_MEDOIDS)
        } else {
            medoids
        }
        val n = pool.size
        if (n < 2) return 0

        data class NeighborCandidate(
            val otherIdx: Int,
            val score: Float,
            val isEvolution: Boolean,
            val reasonLabel: String
        )

        // Compute upper-triangle pairwise scores in pure memory (zero SQLite lock contention, 2x faster)
        val crossBuckets = Array(n) { ArrayList<NeighborCandidate>() }
        val localBuckets = Array(n) { ArrayList<NeighborCandidate>() }

        for (i in 0 until n) {
            val a = pool[i]
            for (j in i + 1 until n) {
                val b = pool[j]
                val deltaMillis = if (a.ts > 0L && b.ts > 0L) abs(a.ts - b.ts) else Long.MAX_VALUE

                val visSim = if (a.vis != null && b.vis != null && a.vis.size == b.vis.size) {
                    SemanticVectorMath.dotProduct(a.vis, b.vis)
                } else -1f
                val capSim = if (a.cap != null && b.cap != null && a.cap.size == b.cap.size) {
                    SemanticVectorMath.dotProduct(a.cap, b.cap)
                } else -1f
                val ocrSim = if (a.ocr != null && b.ocr != null && a.ocr.size == b.ocr.size) {
                    SemanticVectorMath.dotProduct(a.ocr, b.ocr)
                } else -1f
                val docSim = if (capSim < 0f && ocrSim < 0f && a.doc != null && b.doc != null && a.doc.size == b.doc.size) {
                    SemanticVectorMath.dotProduct(a.doc, b.doc)
                } else -1f

                if (deltaMillis < BURST_GAP_MILLIS && (visSim >= 0.90f || capSim >= 0.94f || docSim >= 0.94f)) {
                    continue
                }

                val baseSim = when {
                    visSim >= 0f && capSim >= 0f -> (0.55f * visSim + 0.45f * capSim)
                    visSim >= 0f && docSim >= 0f -> (0.60f * visSim + 0.40f * docSim)
                    visSim >= 0f -> visSim
                    capSim >= 0f -> capSim
                    docSim >= 0f -> docSim
                    else -> -1f
                }
                val corroborationBonus = if (visSim >= 0.65f && (capSim >= 0.65f || ocrSim >= 0.65f)) 0.05f else 0f
                val effectiveSim = maxOf(baseSim, ocrSim).let {
                    if (it > 0f) (it + corroborationBonus).coerceAtMost(0.99f) else -1f
                }

                val qualifies = effectiveSim >= minSimilarity || visSim >= 0.72f || ocrSim >= 0.72f || capSim >= 0.72f
                if (!qualifies) continue

                val isCrossDay = a.ts > 0L && b.ts > 0L && deltaMillis >= ONE_DAY_MILLIS
                val isDifferentEpisode = a.episodeId != null && b.episodeId != null && a.episodeId != b.episodeId
                val isEvolution = isCrossDay && (
                    (visSim >= 0.75f && ocrSim >= 0.68f) ||
                        visSim >= 0.80f ||
                        ocrSim >= 0.80f ||
                        effectiveSim >= 0.78f
                    )

                val pct = (effectiveSim * 100f).toInt().coerceIn(1, 99)
                val channelLabel = when {
                    visSim >= 0.72f && ocrSim >= 0.68f -> "Visual + OCR"
                    visSim >= 0.68f && capSim >= 0.68f -> "Visual + semantic"
                    ocrSim >= 0.72f && ocrSim >= visSim && ocrSim >= capSim -> "OCR topic"
                    visSim >= 0.70f && visSim >= capSim -> "Visual"
                    capSim >= 0.70f -> "Semantic"
                    else -> "Vector"
                }
                val reason = if (isEvolution) {
                    val days = (deltaMillis / ONE_DAY_MILLIS).coerceAtLeast(1L)
                    "$channelLabel evolution · $pct% · ${days}d later"
                } else {
                    "$channelLabel bridge · $pct%"
                }

                val isCross = isCrossDay || isDifferentEpisode
                if (isCross) {
                    crossBuckets[i].add(NeighborCandidate(j, effectiveSim, isEvolution, reason))
                    crossBuckets[j].add(NeighborCandidate(i, effectiveSim, isEvolution, reason))
                } else {
                    localBuckets[i].add(NeighborCandidate(j, effectiveSim, isEvolution, reason))
                    localBuckets[j].add(NeighborCandidate(i, effectiveSim, isEvolution, reason))
                }
            }
        }

        data class PlannedEdge(
            val sourceId: String,
            val targetId: String,
            val relationType: KnowledgeRelationType,
            val confidence: Float,
            val weightDelta: Float,
            val observedAtMillis: Long,
            val contextNote: String
        )

        val plannedEdges = ArrayList<PlannedEdge>()
        val seenUndirected = HashSet<String>()
        val seenDirected = HashSet<String>()
        val crossQuota = (maxNeighborsPerItem - 1).coerceAtLeast(1)

        for (i in 0 until n) {
            val a = pool[i]
            val crossPool = crossBuckets[i]
            val localPool = localBuckets[i]
            if (crossPool.isEmpty() && localPool.isEmpty()) continue

            crossPool.sortByDescending { it.score }
            localPool.sortByDescending { it.score }

            val selected = ArrayList<NeighborCandidate>(maxNeighborsPerItem)
            selected.addAll(crossPool.take(crossQuota))
            val remaining = maxNeighborsPerItem - selected.size
            if (remaining > 0) {
                selected.addAll(localPool.take(remaining))
            }
            if (selected.size < maxNeighborsPerItem && crossPool.size > crossQuota) {
                selected.addAll(crossPool.drop(crossQuota).take(maxNeighborsPerItem - selected.size))
            }

            for (match in selected) {
                val b = pool[match.otherIdx]
                val observed = maxOf(a.ts, b.ts)

                if (match.isEvolution && a.ts > 0L && b.ts > 0L && a.ts != b.ts) {
                    val newer = if (a.ts > b.ts) a else b
                    val older = if (a.ts > b.ts) b else a
                    val dirKey = "${newer.nodeId}->${older.nodeId}"
                    if (seenDirected.add(dirKey)) {
                        plannedEdges.add(
                            PlannedEdge(
                                sourceId = newer.nodeId,
                                targetId = older.nodeId,
                                relationType = KnowledgeRelationType.EVOLVES_FROM,
                                confidence = match.score.coerceIn(0.65f, 0.98f),
                                weightDelta = (0.55f + match.score * 0.35f).coerceAtMost(0.95f),
                                observedAtMillis = observed,
                                contextNote = match.reasonLabel
                            )
                        )
                    }
                } else {
                    val pairKey = if (a.nodeId < b.nodeId) "${a.nodeId}||${b.nodeId}" else "${b.nodeId}||${a.nodeId}"
                    if (seenUndirected.add(pairKey)) {
                        plannedEdges.add(
                            PlannedEdge(
                                sourceId = a.nodeId,
                                targetId = b.nodeId,
                                relationType = KnowledgeRelationType.SEMANTICALLY_RELATED,
                                confidence = match.score.coerceIn(0.60f, 0.96f),
                                weightDelta = (0.5f + match.score * 0.4f).coerceAtMost(0.9f),
                                observedAtMillis = observed,
                                contextNote = match.reasonLabel
                            )
                        )
                    }
                }
            }
        }

        val poolNodeIds = pool.mapTo(HashSet(pool.size)) { it.nodeId }
        // Open SQLite write transaction strictly for fast batch persistence
        store.runInTransaction { db ->
            val existingSemantic = store.getEdgesByRelationWithPrefix(
                relationType = KnowledgeRelationType.SEMANTICALLY_RELATED,
                sourcePrefix = "${KnowledgeNodeType.MEDIA.id}:",
                db = db
            )
            for (edge in existingSemantic) {
                if (edge.sourceId in poolNodeIds && edge.targetId in poolNodeIds) {
                    store.deleteEdge(edge.sourceId, edge.targetId, edge.relationType, db = db)
                }
            }
            val existingEvolves = store.getEdgesByRelationWithPrefix(
                relationType = KnowledgeRelationType.EVOLVES_FROM,
                sourcePrefix = "${KnowledgeNodeType.MEDIA.id}:",
                db = db
            )
            for (edge in existingEvolves) {
                if (edge.sourceId in poolNodeIds && edge.targetId in poolNodeIds) {
                    store.deleteEdge(edge.sourceId, edge.targetId, edge.relationType, db = db)
                }
            }
            for (edge in plannedEdges) {
                store.setEdgeExact(
                    sourceId = edge.sourceId,
                    targetId = edge.targetId,
                    relationType = edge.relationType,
                    weight = (1.0f + edge.weightDelta).coerceAtMost(2.0f),
                    confidence = edge.confidence,
                    observedAtMillis = edge.observedAtMillis,
                    contextNote = edge.contextNote,
                    db = db
                )
            }
        }
        return plannedEdges.size
    }

    private suspend fun linkSemanticConceptNodesFromEmbedder(
        context: Context,
        store: KnowledgeGraphStore
    ): Int {
        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        if (!SemanticModelManager.isKnowledgeModelInstalled(context, profile)) return 0
        val nodes = (store.getNodesByType(KnowledgeNodeType.CONCEPT, limit = 160) +
            store.getNodesByType(KnowledgeNodeType.ALBUM, limit = 60))
            .filter { MediaKnowledgeDocumentBuilder.isMeaningfulFolderOrAlbumName(it.label) }
            .distinctBy { it.id }
        if (nodes.size < 2) return 0

        val vectors = HashMap<String, FloatArray>(nodes.size)
        try {
            for (node in nodes) {
                currentCoroutineContext().ensureActive()
                val res = runCatching { MediaKnowledgeEmbedder.embedText(context, node.label, profile) }
                val err = res.exceptionOrNull()
                if (err is CancellationException) throw err
                val vec = res.getOrNull()
                if (isNonZeroVector(vec)) {
                    vectors[node.id] = vec!!
                }
            }
        } finally {
            // Release native ONNX session so background syncs never pin 150-400 MB in RAM
            MediaKnowledgeEmbedder.close()
        }
        if (vectors.size < 2) return 0
        return linkSemanticConceptNodes(store, vectors)
    }

    /**
     * Connects semantically equivalent `CONCEPT` and meaningful `ALBUM` nodes (e.g. synonyms or
     * multilingual variants) using node-level text vectors, and registers high-confidence aliases
     * in `kg_aliases`. Never merges `PERSON` or `PLACE` nodes via text vectors.
     */
    internal fun linkSemanticConceptNodes(
        store: KnowledgeGraphStore,
        conceptVectors: Map<String, FloatArray>,
        similarityThreshold: Float = 0.86f,
        aliasThreshold: Float = 0.91f
    ): Int {
        if (conceptVectors.size < 2) return 0
        val nodesById = store.getNodesByIds(conceptVectors.keys)
        val eligible = nodesById.values
            .filter { it.type == KnowledgeNodeType.CONCEPT || it.type == KnowledgeNodeType.ALBUM }
            .sortedByDescending { it.evidenceCount * 10f + it.strength }
        if (eligible.size < 2) return 0

        var linksCreated = 0
        val eligibleIds = eligible.mapTo(HashSet(eligible.size)) { it.id }
        val desiredPairs = HashSet<Pair<String, String>>()
        val now = System.currentTimeMillis()
        store.runInTransaction { db ->
            for (i in eligible.indices) {
                val n1 = eligible[i]
                val v1 = conceptVectors[n1.id] ?: continue
                for (j in i + 1 until eligible.size) {
                    val n2 = eligible[j]
                    if (n1.type != n2.type) continue
                    val v2 = conceptVectors[n2.id] ?: continue
                    if (v1.size != v2.size) continue
                    val sim = SemanticVectorMath.dotProduct(v1, v2)
                    if (sim < similarityThreshold) continue

                    val pct = (sim * 100f).toInt().coerceIn(1, 99)
                    desiredPairs.add(n1.id to n2.id)
                    store.setEdgeExact(
                        sourceId = n1.id,
                        targetId = n2.id,
                        relationType = KnowledgeRelationType.SEMANTICALLY_RELATED,
                        weight = (1.0f + sim * 0.65f).coerceIn(1.0f, 1.65f),
                        confidence = sim.coerceIn(0.75f, 0.98f),
                        observedAtMillis = now,
                        contextNote = "Concept match · $pct%",
                        db = db
                    )
                    linksCreated++
                }
            }
            // Prune stale concept synonym edges among evaluated nodes that no longer qualify
            val existingConceptEdges = store.getEdgesByRelationWithPrefix(
                relationType = KnowledgeRelationType.SEMANTICALLY_RELATED,
                sourcePrefix = "${KnowledgeNodeType.CONCEPT.id}:",
                db = db
            ) + store.getEdgesByRelationWithPrefix(
                relationType = KnowledgeRelationType.SEMANTICALLY_RELATED,
                sourcePrefix = "${KnowledgeNodeType.ALBUM.id}:",
                db = db
            )
            for (edge in existingConceptEdges) {
                if (edge.sourceId in eligibleIds && edge.targetId in eligibleIds) {
                    if ((edge.sourceId to edge.targetId) !in desiredPairs && (edge.targetId to edge.sourceId) !in desiredPairs) {
                        store.deleteEdge(edge.sourceId, edge.targetId, edge.relationType, db = db)
                    }
                }
            }
        }
        return linksCreated
    }

}

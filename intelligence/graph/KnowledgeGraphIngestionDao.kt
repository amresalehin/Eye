package com.amresalehin.emregallery.intelligence.graph

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.update
import com.amresalehin.emregallery.pkm.vault.KnowledgeKind
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkType
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri
import com.amresalehin.emregallery.pkm.vault.ParsedLink

/** Photo EXIF, visual entity, document graph ingestion and orphan pruning for [KnowledgeGraphStore]. */
internal class KnowledgeGraphIngestionDao(
    private val writableDb: () -> SQLiteDatabase
) {

    /**
     * Phase 1 (Fast Path): Ingest a photo's EXIF + face metadata into structured
     * `Photo`, `Date`, `Location`, `Camera`, and `Person` nodes with typed edges
     * and dimension cross-edges (Date <-> Location, Date <-> Camera).
     */
    fun upsertPhotoExifGraph(
        mediaUri: String,
        displayName: String,
        dateTakenMillis: Long,
        exifDateString: String? = null,
        placeName: String? = null,
        cameraModel: String? = null,
        peopleNames: Collection<String> = emptyList()
    ) {
        val cleanUri = KnowledgeUri.forMedia(mediaUri)
        if (cleanUri.isBlank()) return

        val now = System.currentTimeMillis()
        val parsedDate = TemporalQueryParser.parseExifOrEpochDate(exifDateString, dateTakenMillis)
        val effectiveTs = if (dateTakenMillis > 0L) {
            dateTakenMillis
        } else {
            parsedDate?.atStartOfDay(java.time.ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: 0L
        }

        runCatching {
            val db = writableDb()
            db.beginTransaction()
            try {
                // Exact-ID Photo hub (never fuzzy-matched)
                KnowledgeGraphSqlSupport.upsertEntityTx(
                    db = db,
                    entity = GraphEntity(
                        id = cleanUri,
                        kind = GraphNodeKind.PHOTO,
                        label = displayName.ifBlank { KnowledgeUri.displayLabel(cleanUri) },
                        normalizedKey = cleanUri,
                        sourceUri = cleanUri,
                        timestampMillis = effectiveTs,
                        updatedAt = now
                    )
                )

                // Replace prior EXIF/face dimension edges so edited dates, geotags, or untagged people don't leave stale links
                db.delete(
                    KnowledgeGraphSchema.TABLE_RELATIONS,
                    "source_id = ? AND relation_type IN (?, ?, ?, ?)",
                    arrayOf(
                        cleanUri,
                        GraphRelationType.TAKEN_ON.wire,
                        GraphRelationType.TAKEN_AT.wire,
                        GraphRelationType.CAPTURED_WITH.wire,
                        GraphRelationType.FEATURES_PERSON.wire
                    )
                )

                val dimensionIds = ArrayList<Pair<String, GraphRelationType>>()

                // Exact-ID Date hub (YYYY-MM-DD, never fuzzy-matched)
                if (parsedDate != null) {
                    val dateId = KnowledgeGraphSchema.dateNodeId(parsedDate)
                    KnowledgeGraphSqlSupport.upsertEntityTx(
                        db,
                        GraphEntity(
                            id = dateId,
                            kind = GraphNodeKind.DATE,
                            label = parsedDate.toString(),
                            normalizedKey = parsedDate.toString(),
                            timestampMillis = parsedDate.atStartOfDay(java.time.ZoneId.systemDefault())
                                .toInstant().toEpochMilli(),
                            updatedAt = now
                        )
                    )
                    KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanUri, dateId, GraphRelationType.TAKEN_ON, 1f, "Taken on $parsedDate", now)
                    dimensionIds.add(dateId to GraphRelationType.TAKEN_ON)
                }

                // Canonicalized Location hub
                if (!placeName.isNullOrBlank()) {
                    val locId = KnowledgeGraphSqlSupport.resolveOrCreateEntityTx(
                        db = db,
                        kind = GraphNodeKind.LOCATION,
                        rawLabel = placeName,
                        timestampMillis = effectiveTs,
                        now = now
                    )
                    KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanUri, locId, GraphRelationType.TAKEN_AT, 1f, "Taken at $placeName", now)
                    dimensionIds.add(locId to GraphRelationType.TAKEN_AT)
                }

                // Canonicalized Camera hub
                if (!cameraModel.isNullOrBlank()) {
                    val camId = KnowledgeGraphSqlSupport.resolveOrCreateEntityTx(
                        db = db,
                        kind = GraphNodeKind.CAMERA,
                        rawLabel = cameraModel,
                        timestampMillis = effectiveTs,
                        now = now
                    )
                    KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanUri, camId, GraphRelationType.CAPTURED_WITH, 1f, "Captured with $cameraModel", now)
                    dimensionIds.add(camId to GraphRelationType.CAPTURED_WITH)
                }

                // Recognized Person hubs (from FaceIdentityStore)
                for (person in peopleNames) {
                    val trimmed = person.trim()
                    if (trimmed.isEmpty()) continue
                    val personId = KnowledgeGraphSqlSupport.resolveOrCreateEntityTx(
                        db = db,
                        kind = GraphNodeKind.PERSON,
                        rawLabel = trimmed,
                        timestampMillis = effectiveTs,
                        now = now
                    )
                    KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanUri, personId, GraphRelationType.FEATURES_PERSON, 1f, "Features $trimmed", now)
                    dimensionIds.add(personId to GraphRelationType.FEATURES_PERSON)
                }

                // Only link high-signal Person <-> Location pairs (skip Date/Camera CO_OCCURS hairballs)
                val personDims = dimensionIds.filter { it.second == GraphRelationType.FEATURES_PERSON }
                val locationDims = dimensionIds.filter { it.second == GraphRelationType.TAKEN_AT }
                for (p in personDims) {
                    for (loc in locationDims) {
                        if (p.first != loc.first) {
                            KnowledgeGraphSqlSupport.upsertRelationTx(db, p.first, loc.first, GraphRelationType.TAKEN_AT, 0.75f, "Photographed together", now)
                        }
                    }
                }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        KnowledgeGraphEvents.notifyChanged()
    }

    /**
     * Phase 2 (VLM / AI Vision Path): Link extracted visual concepts, tags, or scene labels
     * to an existing Photo hub via `APPEARS_IN` edges without scanning unrelated photos.
     */
    fun linkVisualEntitiesToPhoto(
        mediaUri: String,
        concepts: Collection<String>,
        summaryDescription: String? = null
    ) {
        val cleanUri = KnowledgeUri.forMedia(mediaUri)
        if (cleanUri.isBlank() || concepts.isEmpty()) return
        val now = System.currentTimeMillis()

        runCatching {
            val db = writableDb()
            db.beginTransaction()
            try {
                if (!summaryDescription.isNullOrBlank()) {
                    val cv = ContentValues().apply {
                        put("description", summaryDescription.take(600))
                        put("updated_at", now)
                    }
                    db.update(KnowledgeGraphSchema.TABLE_ENTITIES, cv, "id = ?", arrayOf(cleanUri))
                }
                for (rawConcept in concepts) {
                    val clean = rawConcept.trim()
                    if (clean.length < 2) continue
                    val conceptId = KnowledgeGraphSqlSupport.resolveOrCreateEntityTx(
                        db = db,
                        kind = GraphNodeKind.CONCEPT,
                        rawLabel = clean,
                        timestampMillis = 0L,
                        now = now
                    )
                    KnowledgeGraphSqlSupport.upsertRelationTx(
                        db = db,
                        sourceId = conceptId,
                        targetId = cleanUri,
                        type = GraphRelationType.APPEARS_IN,
                        weight = 0.85f,
                        description = "",
                        now = now
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        KnowledgeGraphEvents.notifyChanged()
    }

    /**
     * Ingests a Markdown note, daily note, or web clip as a `NOTE` / `WEB_CLIP` / `FILE` hub,
     * links explicit `ParsedLink` references, and automatically links any mentioned date
     * (ported from `paulvisciano/knowledge-graph`'s `link_note_to_date`).
     */
    fun upsertDocumentGraph(
        documentUri: String,
        title: String,
        bodyText: String,
        parsedLinks: List<ParsedLink>,
        lastModifiedMillis: Long = System.currentTimeMillis()
    ) {
        val cleanUri = documentUri.trim()
        if (cleanUri.isBlank()) return
        val now = System.currentTimeMillis()
        val nodeKind = when (KnowledgeUri.kindOf(cleanUri)) {
            KnowledgeKind.NOTE -> GraphNodeKind.NOTE
            KnowledgeKind.WEB -> GraphNodeKind.WEB_CLIP
            KnowledgeKind.FILE -> GraphNodeKind.FILE
            KnowledgeKind.MEDIA -> GraphNodeKind.PHOTO
        }

        val mentionedDate = TemporalQueryParser.scanSingleDate(title)
            ?: TemporalQueryParser.scanSingleDate(bodyText)
            ?: TemporalQueryParser.parseExifOrEpochDate(epochMillis = lastModifiedMillis)

        val effectiveTs = if (mentionedDate != null) {
            mentionedDate.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        } else {
            lastModifiedMillis
        }

        runCatching {
            val db = writableDb()
            db.beginTransaction()
            try {
                KnowledgeGraphSqlSupport.upsertEntityTx(
                    db,
                    GraphEntity(
                        id = cleanUri,
                        kind = nodeKind,
                        label = title.ifBlank { KnowledgeUri.displayLabel(cleanUri) },
                        normalizedKey = KnowledgeGraphSchema.normalizeForMatching(title.ifBlank { KnowledgeUri.displayLabel(cleanUri) }),
                        description = bodyText.take(400),
                        sourceUri = cleanUri,
                        timestampMillis = effectiveTs,
                        updatedAt = now
                    )
                )

                // Replace outgoing document-derived edges cleanly
                db.delete(
                    KnowledgeGraphSchema.TABLE_RELATIONS,
                    "source_id = ? AND relation_type IN (?, ?, ?, ?)",
                    arrayOf(
                        cleanUri,
                        GraphRelationType.WIKILINK.wire,
                        GraphRelationType.MEDIA_EMBED.wire,
                        GraphRelationType.TAGGED_WITH.wire,
                        GraphRelationType.MENTIONS_DATE.wire
                    )
                )

                if (mentionedDate != null) {
                    val dateId = KnowledgeGraphSchema.dateNodeId(mentionedDate)
                    KnowledgeGraphSqlSupport.upsertEntityTx(
                        db,
                        GraphEntity(
                            id = dateId,
                            kind = GraphNodeKind.DATE,
                            label = mentionedDate.toString(),
                            normalizedKey = mentionedDate.toString(),
                            timestampMillis = effectiveTs,
                            updatedAt = now
                        )
                    )
                    KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanUri, dateId, GraphRelationType.MENTIONS_DATE, 1f, "Mentions $mentionedDate", now)
                }

                for (link in parsedLinks) {
                    when (link.linkType) {
                        KnowledgeLinkType.TAG -> {
                            val tagId = KnowledgeGraphSqlSupport.resolveOrCreateEntityTx(db, GraphNodeKind.TAG, link.targetLabel.removePrefix("#"), 0L, now)
                            KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanUri, tagId, GraphRelationType.TAGGED_WITH, 0.8f, "", now)
                        }
                        KnowledgeLinkType.MEDIA_EMBED -> {
                            KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanUri, link.targetUri, GraphRelationType.MEDIA_EMBED, 1f, link.targetLabel, now)
                        }
                        KnowledgeLinkType.WIKILINK -> {
                            // Resolve wikilink to an existing NOTE entity by normalized title if present
                            val resolvedTarget = KnowledgeGraphSqlSupport.findNoteByNormalizedTitleTx(db, link.targetLabel) ?: link.targetUri
                            if (resolvedTarget == link.targetUri) {
                                KnowledgeGraphSqlSupport.upsertEntityTx(
                                    db,
                                    GraphEntity(
                                        id = link.targetUri,
                                        kind = GraphNodeKind.CONCEPT,
                                        label = link.targetLabel,
                                        normalizedKey = KnowledgeGraphSchema.normalizeForMatching(link.targetLabel),
                                        updatedAt = now
                                    )
                                )
                            }
                            KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanUri, resolvedTarget, GraphRelationType.WIKILINK, 1f, link.targetLabel, now)
                        }
                        KnowledgeLinkType.FILE_LINK, KnowledgeLinkType.WEB_CLIP -> {
                            KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanUri, link.targetUri, GraphRelationType.WIKILINK, 0.9f, link.targetLabel, now)
                        }
                    }
                }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        KnowledgeGraphEvents.notifyChanged()
    }

    /**
     * Removes a deleted photo/note/file entity and all incident edges, plus cleans up
     * any non-hub dimension/concept entities left with zero edges (orphan prevention).
     */
    fun deleteSourcesAndPruneOrphans(sourceUris: Collection<String>) {
        if (sourceUris.isEmpty()) return
        runCatching {
            val db = writableDb()
            db.beginTransaction()
            try {
                for (uri in sourceUris) {
                    if (uri.isBlank()) continue
                    db.delete(KnowledgeGraphSchema.TABLE_RELATIONS, "source_id = ? OR target_id = ?", arrayOf(uri, uri))
                    db.delete(KnowledgeGraphSchema.TABLE_ENTITIES, "id = ? OR source_uri = ?", arrayOf(uri, uri))
                }
                // Prune orphaned non-content entities with zero remaining relations
                db.execSQL(
                    """
                    DELETE FROM ${KnowledgeGraphSchema.TABLE_ENTITIES}
                    WHERE kind IN ('date', 'location', 'camera', 'concept', 'tag')
                      AND id NOT IN (SELECT source_id FROM ${KnowledgeGraphSchema.TABLE_RELATIONS})
                      AND id NOT IN (SELECT target_id FROM ${KnowledgeGraphSchema.TABLE_RELATIONS})
                    """.trimIndent()
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        KnowledgeGraphEvents.notifyChanged()
    }
}

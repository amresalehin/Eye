package com.amresalehin.emre.ai.connections

import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emre.notes.ParsedLink

/**
 * Graph ingestion boundary and orphan pruning for [KnowledgeGraphStore].
 *
 * Non-LLM photo EXIF/date/camera/tag and document regex/wikilink ingestion methods are
 * intentionally no-ops so the Knowledge Graph is constructed strictly by the LLM.
 */
internal class KnowledgeGraphIngestionDao(
    private val writableDb: () -> SQLiteDatabase
) {

    /** Disabled: Knowledge Graph is strictly LLM-generated (zero hardcoded EXIF/date/camera/person nodes). */
    fun upsertPhotoExifGraph(
        mediaUri: String,
        displayName: String,
        dateTakenMillis: Long,
        exifDateString: String? = null,
        placeName: String? = null,
        cameraModel: String? = null,
        peopleNames: Collection<String> = emptyList()
    ) {
        // Intentional no-op: graph nodes and relations are created exclusively by LLM extraction.
    }

    /** Disabled: Knowledge Graph is strictly LLM-generated (zero non-LLM visual tag injection). */
    fun linkVisualEntitiesToPhoto(
        mediaUri: String,
        concepts: Collection<String>,
        summaryDescription: String? = null
    ) {
        // Intentional no-op: graph nodes and relations are created exclusively by LLM extraction.
    }

    /** Disabled: Knowledge Graph is strictly LLM-generated (zero hardcoded date/tag/wikilink injection). */
    fun upsertDocumentGraph(
        documentUri: String,
        title: String,
        bodyText: String,
        parsedLinks: List<ParsedLink>,
        lastModifiedMillis: Long = System.currentTimeMillis()
    ) {
        // Intentional no-op: graph nodes and relations are created exclusively by LLM extraction.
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

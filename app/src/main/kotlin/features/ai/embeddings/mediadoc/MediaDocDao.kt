package com.amresalehin.emre.ai.embeddings

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emre.ai.research.ResearchContentChunker
import com.amresalehin.emre.ai.gallery3d.*

/** Document/chunk persistence, failure tracking, metadata reads, and deletion for [MediaKnowledgeStore]. */
internal class MediaKnowledgeDocumentDao(
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase,
    private val vectorCache: MediaKnowledgeVectorCache
) {

    @Synchronized
    fun recordFailure(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        contentHash: String = "",
        reason: String = ""
    ) {
        val cv = ContentValues().apply {
            put("media_uri", mediaUri)
            put("model_id", modelId)
            put("content_hash", contentHash)
            put("error_reason", reason.take(240))
            put("failed_at_millis", System.currentTimeMillis())
        }
        writableDb().insertWithOnConflict(MediaKnowledgeSchema.TABLE_FAILED, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getFailedHashes(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): Map<String, String> {
        val map = HashMap<String, String>()
        readableDb().rawQuery(
            "SELECT media_uri, content_hash FROM ${MediaKnowledgeSchema.TABLE_FAILED} WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                map[cursor.getString(0)] = cursor.getString(1)
            }
        }
        return map
    }

    @Synchronized
    fun clearFailuresForModel(modelId: String) {
        writableDb().delete(MediaKnowledgeSchema.TABLE_FAILED, "model_id = ?", arrayOf(modelId))
    }

    fun getIndexedHash(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? {
        readableDb().rawQuery(
            "SELECT content_hash FROM ${MediaKnowledgeSchema.TABLE_DOCS} WHERE media_uri = ? AND model_id = ? LIMIT 1",
            arrayOf(mediaUri, modelId)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    fun getFailedHash(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? {
        readableDb().rawQuery(
            "SELECT content_hash FROM ${MediaKnowledgeSchema.TABLE_FAILED} WHERE media_uri = ? AND model_id = ? LIMIT 1",
            arrayOf(mediaUri, modelId)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    fun getIndexedHashes(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): Map<String, String> {
        val map = HashMap<String, String>()
        readableDb().rawQuery(
            "SELECT media_uri, content_hash FROM ${MediaKnowledgeSchema.TABLE_DOCS} WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                map[cursor.getString(0)] = cursor.getString(1)
            }
        }
        return map
    }

    fun getIndexedCount(
        uris: Collection<String>,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): Int {
        if (uris.isEmpty()) return 0
        val indexed = getIndexedHashes(modelId).keys
        return uris.count { it in indexed }
    }

    @Synchronized
    fun saveDocumentWithEmbeddings(
        doc: MediaKnowledgeDocument,
        chunkEmbeddings: List<FloatArray>,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        fileFingerprint: String = "",
        docTitle: String = doc.title
    ) {
        require(doc.chunks.size == chunkEmbeddings.size) {
            "Chunk text count (${doc.chunks.size}) must match embedding count (${chunkEmbeddings.size})"
        }
        val normChunks = ArrayList<FloatArray>(doc.chunks.size)
        for (i in doc.chunks.indices) {
            val raw = chunkEmbeddings[i]
            if (raw.isEmpty() || raw.any { !it.isFinite() }) {
                recordFailure(doc.mediaUri, modelId, doc.contentHash, "Invalid non-finite or empty chunk embedding")
                return
            }
            val norm = SemanticVectorMath.l2Normalize(raw)
            if (norm.all { it == 0f }) {
                recordFailure(doc.mediaUri, modelId, doc.contentHash, "Zero-norm chunk embedding")
                return
            }
            normChunks.add(norm)
        }
        val cachedVectors = ArrayList<CachedChunkVector>(doc.chunks.size)

        val db = writableDb()
        db.beginTransaction()
        try {
            val ftsAvailable = MediaKnowledgeSchema.hasFtsTable(db)
            val resolvedTitle = docTitle.ifBlank { doc.title }
            db.delete(MediaKnowledgeSchema.TABLE_CHUNKS, "media_uri = ? AND model_id = ?", arrayOf(doc.mediaUri, modelId))
            db.delete(MediaKnowledgeSchema.TABLE_FAILED, "media_uri = ? AND model_id = ?", arrayOf(doc.mediaUri, modelId))
            if (ftsAvailable) {
                db.delete(MediaKnowledgeSchema.TABLE_FTS, "media_uri = ? AND model_id = ?", arrayOf(doc.mediaUri, modelId))
            }
            val docValues = ContentValues().apply {
                put("media_uri", doc.mediaUri)
                put("content_hash", doc.contentHash)
                put("full_text", doc.fullText)
                put("model_id", modelId)
                put("indexed_at_millis", System.currentTimeMillis())
                put("file_fingerprint", fileFingerprint)
                put("doc_title", resolvedTitle)
            }
            db.insertWithOnConflict(MediaKnowledgeSchema.TABLE_DOCS, null, docValues, SQLiteDatabase.CONFLICT_REPLACE)

            for (i in doc.chunks.indices) {
                val norm = normChunks[i]
                cachedVectors.add(CachedChunkVector(chunkIndex = i, embedding = SemanticVectorMath.quantizeInt8(norm)))
                val chunkValues = ContentValues().apply {
                    put("media_uri", doc.mediaUri)
                    put("chunk_index", i)
                    put("chunk_text", doc.chunks[i])
                    put("dim", norm.size)
                    put("embedding", SemanticVectorMath.toByteArray(norm))
                    put("model_id", modelId)
                    put("field_type", MediaKnowledgeSchema.FIELD_TYPE_SEARCH_DOC)
                }
                db.insertWithOnConflict(MediaKnowledgeSchema.TABLE_CHUNKS, null, chunkValues, SQLiteDatabase.CONFLICT_REPLACE)
                if (ftsAvailable) {
                    val ftsValues = ContentValues().apply {
                        put("media_uri", doc.mediaUri)
                        put("model_id", modelId)
                        put("chunk_index", i)
                        put("doc_title", resolvedTitle)
                        put("chunk_text", doc.chunks[i])
                    }
                    db.insert(MediaKnowledgeSchema.TABLE_FTS, null, ftsValues)
                }
            }

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        // Incrementally update cache if already loaded for this model
        val currentCache = vectorCache.chunkCache
        if (currentCache != null && currentCache.modelId == modelId) {
            currentCache.chunksByUri[doc.mediaUri] = cachedVectors
            currentCache.ivfDirty = true
        }
        MediaKnowledgeEvents.notifyUpdated(doc.mediaUri)
    }

    data class DocumentBatchEntry(
        val doc: MediaKnowledgeDocument,
        val chunkEmbeddings: List<FloatArray>,
        val fileFingerprint: String = "",
        val docTitle: String = doc.title
    )

    /**
     * Commits multiple knowledge documents + chunk embeddings + FTS5 rows in one SQLite
     * transaction and emits a single cache/UI update event.
     */
    @Synchronized
    fun saveDocumentsBatch(
        entries: List<DocumentBatchEntry>,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ) {
        if (entries.isEmpty()) return
        val prepared = ArrayList<Triple<DocumentBatchEntry, List<FloatArray>, List<CachedChunkVector>>>(entries.size)
        val failures = ArrayList<Triple<String, String, String>>()
        for (entry in entries) {
            val doc = entry.doc
            if (doc.chunks.size != entry.chunkEmbeddings.size) {
                failures.add(Triple(doc.mediaUri, doc.contentHash, "Chunk count mismatch"))
                continue
            }
            val normChunks = ArrayList<FloatArray>(doc.chunks.size)
            var invalidReason: String? = null
            for (i in doc.chunks.indices) {
                val raw = entry.chunkEmbeddings[i]
                if (raw.isEmpty() || raw.any { !it.isFinite() }) {
                    invalidReason = "Invalid non-finite or empty chunk embedding"
                    break
                }
                val norm = SemanticVectorMath.l2Normalize(raw)
                if (norm.all { it == 0f }) {
                    invalidReason = "Zero-norm chunk embedding"
                    break
                }
                normChunks.add(norm)
            }
            if (invalidReason != null) {
                failures.add(Triple(doc.mediaUri, doc.contentHash, invalidReason))
            } else {
                val cached = normChunks.mapIndexed { idx, norm ->
                    CachedChunkVector(chunkIndex = idx, embedding = SemanticVectorMath.quantizeInt8(norm))
                }
                prepared.add(Triple(entry, normChunks, cached))
            }
        }

        val now = System.currentTimeMillis()
        val db = writableDb()
        db.beginTransaction()
        try {
            val ftsAvailable = MediaKnowledgeSchema.hasFtsTable(db)
            val docValues = ContentValues(7)
            val chunkValues = ContentValues(7)
            val ftsValues = ContentValues(5)
            for ((entry, normChunks, _) in prepared) {
                val doc = entry.doc
                val resolvedTitle = entry.docTitle.ifBlank { doc.title }
                val uriModelArgs = arrayOf(doc.mediaUri, modelId)
                db.delete(MediaKnowledgeSchema.TABLE_CHUNKS, "media_uri = ? AND model_id = ?", uriModelArgs)
                db.delete(MediaKnowledgeSchema.TABLE_FAILED, "media_uri = ? AND model_id = ?", uriModelArgs)
                if (ftsAvailable) {
                    db.delete(MediaKnowledgeSchema.TABLE_FTS, "media_uri = ? AND model_id = ?", uriModelArgs)
                }
                docValues.clear()
                docValues.put("media_uri", doc.mediaUri)
                docValues.put("content_hash", doc.contentHash)
                docValues.put("full_text", doc.fullText)
                docValues.put("model_id", modelId)
                docValues.put("indexed_at_millis", now)
                docValues.put("file_fingerprint", entry.fileFingerprint)
                docValues.put("doc_title", resolvedTitle)
                db.insertWithOnConflict(MediaKnowledgeSchema.TABLE_DOCS, null, docValues, SQLiteDatabase.CONFLICT_REPLACE)

                for (i in doc.chunks.indices) {
                    val norm = normChunks[i]
                    chunkValues.clear()
                    chunkValues.put("media_uri", doc.mediaUri)
                    chunkValues.put("chunk_index", i)
                    chunkValues.put("chunk_text", doc.chunks[i])
                    chunkValues.put("dim", norm.size)
                    chunkValues.put("embedding", SemanticVectorMath.toByteArray(norm))
                    chunkValues.put("model_id", modelId)
                    chunkValues.put("field_type", MediaKnowledgeSchema.FIELD_TYPE_SEARCH_DOC)
                    db.insertWithOnConflict(MediaKnowledgeSchema.TABLE_CHUNKS, null, chunkValues, SQLiteDatabase.CONFLICT_REPLACE)
                    if (ftsAvailable) {
                        ftsValues.clear()
                        ftsValues.put("media_uri", doc.mediaUri)
                        ftsValues.put("model_id", modelId)
                        ftsValues.put("chunk_index", i)
                        ftsValues.put("doc_title", resolvedTitle)
                        ftsValues.put("chunk_text", doc.chunks[i])
                        db.insert(MediaKnowledgeSchema.TABLE_FTS, null, ftsValues)
                    }
                }
            }
            val failCv = ContentValues(5)
            for ((uri, hash, reason) in failures) {
                failCv.clear()
                failCv.put("media_uri", uri)
                failCv.put("model_id", modelId)
                failCv.put("content_hash", hash)
                failCv.put("error_reason", reason.take(240))
                failCv.put("failed_at_millis", now)
                db.insertWithOnConflict(MediaKnowledgeSchema.TABLE_FAILED, null, failCv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        val currentCache = vectorCache.chunkCache
        if (currentCache != null && currentCache.modelId == modelId && prepared.isNotEmpty()) {
            for ((entry, _, cached) in prepared) {
                currentCache.chunksByUri[entry.doc.mediaUri] = cached
            }
            currentCache.ivfDirty = true
        }
        if (prepared.isNotEmpty()) {
            MediaKnowledgeEvents.notifyUpdated(if (prepared.size == 1) prepared[0].first.doc.mediaUri else "")
        }
    }

    /**
     * Khoj-style chunk-level incremental indexing helper:
     * Returns existing chunk embeddings keyed by SHA-256(chunk_text) for a document so
     * unchanged chunks skip ONNX re-embedding when a note is edited.
     */
    fun getChunkEmbeddingsByHash(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): Map<String, FloatArray> {
        val map = HashMap<String, FloatArray>()
        readableDb().rawQuery(
            "SELECT chunk_text, dim, embedding FROM ${MediaKnowledgeSchema.TABLE_CHUNKS} WHERE media_uri = ? AND model_id = ? AND field_type = ?",
            arrayOf(mediaUri, modelId, MediaKnowledgeSchema.FIELD_TYPE_SEARCH_DOC)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val text = cursor.getString(0) ?: continue
                val dim = cursor.getInt(1)
                val blob = cursor.getBlob(2) ?: continue
                val vec = SemanticVectorMath.fromByteArray(blob, dim) ?: continue
                map[ResearchContentChunker.sha256(text)] = vec
            }
        }
        return map
    }

    fun getChunkText(
        mediaUri: String,
        chunkIndex: Int,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? {
        readableDb().rawQuery(
            "SELECT chunk_text FROM ${MediaKnowledgeSchema.TABLE_CHUNKS} WHERE media_uri = ? AND model_id = ? AND field_type = ? AND chunk_index = ? LIMIT 1",
            arrayOf(mediaUri, modelId, MediaKnowledgeSchema.FIELD_TYPE_SEARCH_DOC, chunkIndex.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(0)
            }
        }
        return null
    }

    /**
     * Returns persistent `(media_uri -> file_fingerprint)` map so incremental crawlers
     * can skip unchanged files across app restarts without re-extracting or re-hashing.
     */
    fun getIndexedFingerprints(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): Map<String, String> {
        val result = HashMap<String, String>()
        readableDb().rawQuery(
            "SELECT media_uri, file_fingerprint FROM ${MediaKnowledgeSchema.TABLE_DOCS} WHERE model_id = ? AND file_fingerprint != ''",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result[cursor.getString(0)] = cursor.getString(1)
            }
        }
        return result
    }

    /**
     * Reads the full indexed text for a document (used for AnythingLLM-style pinned document
     * full-context injection, including PDFs and Office docs).
     */
    fun getDocumentFullText(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? {
        runCatching {
            readableDb().rawQuery(
                "SELECT full_text FROM ${MediaKnowledgeSchema.TABLE_DOCS} WHERE media_uri = ? AND model_id = ? LIMIT 1",
                arrayOf(mediaUri, modelId)
            ).use { cursor ->
                if (cursor.moveToFirst()) return cursor.getString(0)
            }
            // Fallback: any model if user switched embedding profile
            readableDb().rawQuery(
                "SELECT full_text FROM ${MediaKnowledgeSchema.TABLE_DOCS} WHERE media_uri = ? ORDER BY indexed_at_millis DESC LIMIT 1",
                arrayOf(mediaUri)
            ).use { cursor ->
                if (cursor.moveToFirst()) return cursor.getString(0)
            }
        }.onFailure {
            // Reconstruct safely from chunks if full_text exceeds Android's 2MB SQLite CursorWindow
            val sb = StringBuilder()
            runCatching {
                readableDb().rawQuery(
                    "SELECT chunk_text FROM ${MediaKnowledgeSchema.TABLE_CHUNKS} WHERE media_uri = ? AND model_id = ? ORDER BY chunk_index ASC",
                    arrayOf(mediaUri, modelId)
                ).use { c ->
                    while (c.moveToNext()) {
                        val part = c.getString(0).orEmpty()
                        if (part.isNotEmpty()) {
                            if (sb.isNotEmpty()) sb.append("\n\n")
                            sb.append(part)
                        }
                    }
                }
            }
            if (sb.isNotEmpty()) return sb.toString()
        }
        return null
    }

    /**
     * Lists indexed documents (excluding content:// media unless requested) for AnythingLLM-style
     * Document Manager inspection, per-document deletion, and stale-file pruning.
     */
    fun listIndexedDocuments(
        modelId: String? = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        onlyFilesAndNotes: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<IndexedKnowledgeDoc> {
        val (sql, args) = if (modelId != null) {
            val wherePrefix = if (onlyFilesAndNotes) {
                "(d.media_uri LIKE 'file://%' OR d.media_uri LIKE 'note://%') AND "
            } else {
                ""
            }
            """
                SELECT d.media_uri, d.doc_title, d.indexed_at_millis, d.file_fingerprint, COUNT(c.chunk_index)
                FROM ${MediaKnowledgeSchema.TABLE_DOCS} d
                LEFT JOIN ${MediaKnowledgeSchema.TABLE_CHUNKS} c ON c.media_uri = d.media_uri AND c.model_id = d.model_id
                WHERE ${wherePrefix}d.model_id = ?
                GROUP BY d.media_uri, d.model_id
                ORDER BY d.indexed_at_millis DESC
                LIMIT ?
            """.trimIndent() to arrayOf(modelId, limit.coerceAtLeast(1).toString())
        } else {
            val whereClause = if (onlyFilesAndNotes) {
                "WHERE (d.media_uri LIKE 'file://%' OR d.media_uri LIKE 'note://%')"
            } else {
                ""
            }
            """
                SELECT d.media_uri, MAX(d.doc_title), MAX(d.indexed_at_millis), MAX(d.file_fingerprint), COUNT(c.chunk_index)
                FROM ${MediaKnowledgeSchema.TABLE_DOCS} d
                LEFT JOIN ${MediaKnowledgeSchema.TABLE_CHUNKS} c ON c.media_uri = d.media_uri AND c.model_id = d.model_id
                $whereClause
                GROUP BY d.media_uri
                ORDER BY MAX(d.indexed_at_millis) DESC
                LIMIT ?
            """.trimIndent() to arrayOf(limit.coerceAtLeast(1).toString())
        }
        val out = ArrayList<IndexedKnowledgeDoc>()
        readableDb().rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                val rawTitle = cursor.getString(1).orEmpty()
                val title = rawTitle.ifBlank {
                    uri.substringAfterLast('/').ifBlank { uri }
                }
                out.add(
                    IndexedKnowledgeDoc(
                        mediaUri = uri,
                        title = title,
                        indexedAtMillis = cursor.getLong(2),
                        fileFingerprint = cursor.getString(3).orEmpty(),
                        chunkCount = cursor.getInt(4)
                    )
                )
            }
        }
        return out
    }

    @Synchronized
    fun recordSkippedFingerprint(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        fileFingerprint: String
    ) {
        if (mediaUri.isBlank() || fileFingerprint.isBlank()) return
        runCatching {
            val db = writableDb()
            MediaKnowledgeSchema.createSkippedTable(db)
            val cv = ContentValues(4).apply {
                put("media_uri", mediaUri)
                put("model_id", modelId)
                put("file_fingerprint", fileFingerprint)
                put("skipped_at_millis", System.currentTimeMillis())
            }
            db.insertWithOnConflict(MediaKnowledgeSchema.TABLE_SKIPPED, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    fun getSkippedFingerprints(
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): Map<String, String> {
        val out = HashMap<String, String>()
        runCatching {
            val db = readableDb()
            db.rawQuery(
                "SELECT media_uri, file_fingerprint FROM ${MediaKnowledgeSchema.TABLE_SKIPPED} WHERE model_id = ?",
                arrayOf(modelId)
            ).use { c ->
                while (c.moveToNext()) {
                    val uri = c.getString(0) ?: continue
                    val fp = c.getString(1).orEmpty()
                    if (fp.isNotBlank()) out[uri] = fp
                }
            }
        }
        return out
    }

    @Synchronized
    fun clearSkippedForModel(
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ) {
        runCatching {
            val db = writableDb()
            MediaKnowledgeSchema.createSkippedTable(db)
            db.delete(MediaKnowledgeSchema.TABLE_SKIPPED, "model_id = ?", arrayOf(modelId))
        }
    }

        @Synchronized
    fun deleteDocument(uri: String) {
        deleteBatch(listOf(uri), modelId = null)
    }

    @Synchronized
    fun deleteBatch(uris: Collection<String>, modelId: String? = null) {
        val distinct = uris.distinct()
        if (distinct.isEmpty()) return
        val db = writableDb()
        db.beginTransaction()
        try {
            distinct.chunked(900).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                if (modelId != null) {
                    val args = arrayOf(modelId) + chunk.toTypedArray()
                    db.delete(MediaKnowledgeSchema.TABLE_CHUNKS, "model_id = ? AND media_uri IN ($placeholders)", args)
                    db.delete(MediaKnowledgeSchema.TABLE_DOCS, "model_id = ? AND media_uri IN ($placeholders)", args)
                    db.delete(MediaKnowledgeSchema.TABLE_FAILED, "model_id = ? AND media_uri IN ($placeholders)", args)
                    if (MediaKnowledgeSchema.hasFtsTable(db)) {
                        db.delete(MediaKnowledgeSchema.TABLE_FTS, "model_id = ? AND media_uri IN ($placeholders)", args)
                    }
                } else {
                    val args = chunk.toTypedArray()
                    db.delete(MediaKnowledgeSchema.TABLE_CHUNKS, "media_uri IN ($placeholders)", args)
                    db.delete(MediaKnowledgeSchema.TABLE_DOCS, "media_uri IN ($placeholders)", args)
                    db.delete(MediaKnowledgeSchema.TABLE_FAILED, "media_uri IN ($placeholders)", args)
                    if (MediaKnowledgeSchema.hasFtsTable(db)) {
                        db.delete(MediaKnowledgeSchema.TABLE_FTS, "media_uri IN ($placeholders)", args)
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val currentCache = vectorCache.chunkCache
        if (currentCache != null && (modelId == null || currentCache.modelId == modelId)) {
            distinct.forEach { currentCache.chunksByUri.remove(it) }
            currentCache.ivfDirty = true
        }
        MediaKnowledgeEvents.notifyUpdated()
    }

    @Synchronized
    fun clearForModel(modelId: String) {
        val db = writableDb()
        db.beginTransaction()
        try {
            db.delete(MediaKnowledgeSchema.TABLE_CHUNKS, "model_id = ?", arrayOf(modelId))
            db.delete(MediaKnowledgeSchema.TABLE_DOCS, "model_id = ?", arrayOf(modelId))
            db.delete(MediaKnowledgeSchema.TABLE_FAILED, "model_id = ?", arrayOf(modelId))
            if (MediaKnowledgeSchema.hasFtsTable(db)) {
                db.delete(MediaKnowledgeSchema.TABLE_FTS, "model_id = ?", arrayOf(modelId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (vectorCache.chunkCache?.modelId == modelId) {
            vectorCache.chunkCache = null
        }
        MediaKnowledgeEvents.notifyUpdated()
    }

    @Synchronized
    fun clearAll() {
        val db = writableDb()
        db.beginTransaction()
        try {
            db.delete(MediaKnowledgeSchema.TABLE_CHUNKS, null, null)
            db.delete(MediaKnowledgeSchema.TABLE_DOCS, null, null)
            db.delete(MediaKnowledgeSchema.TABLE_FAILED, null, null)
            if (MediaKnowledgeSchema.hasFtsTable(db)) {
                db.delete(MediaKnowledgeSchema.TABLE_FTS, null, null)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        vectorCache.chunkCache = null
        MediaKnowledgeEvents.notifyUpdated()
    }
}

package com.amresalehin.emre.ai.embeddings

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.amresalehin.emre.ai.gallery3d.*

/**
 * Local WAL-mode SQLite Vector Knowledge Base over the full MediaStore.
 *
 * Each media item is stored as a synthesized document (`media_knowledge_docs`) plus
 * chunked L2-normalized `search_doc` embeddings (`media_knowledge_chunks`) keyed by
 * `(media_uri, model_id, field_type, chunk_index)` for natural-language semantic search.
 */
class MediaKnowledgeStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    MediaKnowledgeSchema.DB_NAME,
    null,
    MediaKnowledgeSchema.DB_VERSION
) {
    private val vectorCache = MediaKnowledgeVectorCache(
        readableDb = { readableDatabase }
    )
    private val documentDao = MediaKnowledgeDocumentDao(
        readableDb = { readableDatabase },
        writableDb = { writableDatabase },
        vectorCache = vectorCache
    )
    private val vectorSearch = MediaKnowledgeVectorSearchEngine(
        vectorCache = vectorCache,
        documentDao = documentDao
    )
    private val lexicalSearch = MediaKnowledgeLexicalSearchEngine(
        readableDb = { readableDatabase }
    )

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous = NORMAL")
            db.execSQL("PRAGMA temp_store = MEMORY")
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        MediaKnowledgeSchema.createAllTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        MediaKnowledgeSchema.upgradeDatabase(db, oldVersion, newVersion)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) {
            runCatching { MediaKnowledgeSchema.createSkippedTable(db) }
        }
    }

    // Document, chunk, failure & deletion operations

    fun recordFailure(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        contentHash: String = "",
        reason: String = ""
    ) = documentDao.recordFailure(mediaUri = mediaUri, modelId = modelId, contentHash = contentHash, reason = reason)

    fun getFailedHashes(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): Map<String, String> = documentDao.getFailedHashes(modelId = modelId)

    fun clearFailuresForModel(modelId: String) = documentDao.clearFailuresForModel(modelId = modelId)

    fun getIndexedHash(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? = documentDao.getIndexedHash(mediaUri = mediaUri, modelId = modelId)

    fun getFailedHash(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? = documentDao.getFailedHash(mediaUri = mediaUri, modelId = modelId)

    fun getIndexedHashes(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): Map<String, String> = documentDao.getIndexedHashes(modelId = modelId)

    fun getIndexedCount(
        uris: Collection<String>,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): Int = documentDao.getIndexedCount(uris = uris, modelId = modelId)

    fun saveDocumentWithEmbeddings(
        doc: MediaKnowledgeDocument,
        chunkEmbeddings: List<FloatArray>,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        fileFingerprint: String = "",
        docTitle: String = doc.title
    ) = documentDao.saveDocumentWithEmbeddings(doc = doc, chunkEmbeddings = chunkEmbeddings, modelId = modelId, fileFingerprint = fileFingerprint, docTitle = docTitle)

    fun saveDocumentsBatch(
        entries: List<Triple<MediaKnowledgeDocument, List<FloatArray>, String>>,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ) = documentDao.saveDocumentsBatch(
        entries = entries.map { (doc, vecs, fp) ->
            MediaKnowledgeDocumentDao.DocumentBatchEntry(
                doc = doc,
                chunkEmbeddings = vecs,
                fileFingerprint = fp,
                docTitle = doc.title
            )
        },
        modelId = modelId
    )

    fun getChunkEmbeddingsByHash(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): Map<String, FloatArray> = documentDao.getChunkEmbeddingsByHash(mediaUri = mediaUri, modelId = modelId)

    fun getChunkText(
        mediaUri: String,
        chunkIndex: Int,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? = documentDao.getChunkText(mediaUri = mediaUri, chunkIndex = chunkIndex, modelId = modelId)

    fun getIndexedFingerprints(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): Map<String, String> = documentDao.getIndexedFingerprints(modelId = modelId)

    fun recordSkippedFingerprint(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        fileFingerprint: String
    ) = documentDao.recordSkippedFingerprint(mediaUri = mediaUri, modelId = modelId, fileFingerprint = fileFingerprint)

    fun getSkippedFingerprints(
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): Map<String, String> = documentDao.getSkippedFingerprints(modelId = modelId)

    fun clearSkippedForModel(
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ) = documentDao.clearSkippedForModel(modelId = modelId)

    fun getDocumentFullText(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? = documentDao.getDocumentFullText(mediaUri = mediaUri, modelId = modelId)

    fun listIndexedDocuments(
        modelId: String? = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        onlyFilesAndNotes: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<IndexedKnowledgeDoc> = documentDao.listIndexedDocuments(modelId = modelId, onlyFilesAndNotes = onlyFilesAndNotes, limit = limit)

    fun deleteDocument(uri: String) = documentDao.deleteDocument(uri = uri)

    fun deleteBatch(uris: Collection<String>, modelId: String? = null) = documentDao.deleteBatch(uris = uris, modelId = modelId)

    fun clearForModel(modelId: String) = documentDao.clearForModel(modelId = modelId)

    fun clearAll() = documentDao.clearAll()


    // Dense vector & pairwise document similarity search

    fun searchSimilar(
        queryEmbedding: FloatArray,
        candidateUris: Set<String>? = null,
        minSimilarity: Float = SemanticSearchConstants.KNOWLEDGE_MIN_SIMILARITY,
        limit: Int = SemanticSearchConstants.DEFAULT_MAX_RESULTS,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): List<KnowledgeSearchHit> = vectorSearch.searchSimilar(queryEmbedding = queryEmbedding, candidateUris = candidateUris, minSimilarity = minSimilarity, limit = limit, modelId = modelId)

    fun searchSimilarChunks(
        queryEmbedding: FloatArray,
        candidateUris: Set<String>? = null,
        minSimilarity: Float = SemanticSearchConstants.KNOWLEDGE_MIN_SIMILARITY,
        limit: Int = 12,
        maxChunksPerUri: Int = 3,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): List<KnowledgeChunkHit> = vectorSearch.searchSimilarChunks(queryEmbedding = queryEmbedding, candidateUris = candidateUris, minSimilarity = minSimilarity, limit = limit, maxChunksPerUri = maxChunksPerUri, modelId = modelId)

    fun findSimilarDocumentsForUri(
        sourceUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        onlyFilesAndNotes: Boolean = true,
        includeCrossModalPhotos: Boolean = true,
        topK: Int = 3,
        minSimilarity: Float = 0.60f
    ): List<Pair<String, Float>> = vectorSearch.findSimilarDocumentsForUri(sourceUri = sourceUri, modelId = modelId, onlyFilesAndNotes = onlyFilesAndNotes, includeCrossModalPhotos = includeCrossModalPhotos, topK = topK, minSimilarity = minSimilarity)

    fun findTopSimilarDocumentPairs(
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        onlyFilesAndNotes: Boolean = true,
        includeCrossModalPhotos: Boolean = true,
        topK: Int = 3,
        minSimilarity: Float = 0.60f,
        maxDocs: Int = Int.MAX_VALUE
    ): List<Triple<String, String, Float>> = vectorSearch.findTopSimilarDocumentPairs(modelId = modelId, onlyFilesAndNotes = onlyFilesAndNotes, includeCrossModalPhotos = includeCrossModalPhotos, topK = topK, minSimilarity = minSimilarity, maxDocs = maxDocs)


    // FTS5 lexical search

    fun searchLexicalChunks(
        query: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        candidateUris: Set<String>? = null,
        limit: Int = 24,
        maxChunksPerUri: Int = 3
    ): List<KnowledgeChunkHit> = lexicalSearch.searchLexicalChunks(query = query, modelId = modelId, candidateUris = candidateUris, limit = limit, maxChunksPerUri = maxChunksPerUri)


    // Vector cache lifecycle

    fun trimCache() = vectorCache.trimCache()

    companion object {
        @Volatile
        private var sharedInstance: MediaKnowledgeStore? = null
        @Volatile
        private var sharedAppContext: Context? = null

        fun trimCacheIfInitialized() {
            sharedInstance?.trimCache()
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                sharedInstance?.let {
                    runCatching { it.trimCache() }
                    runCatching { it.close() }
                }
                sharedInstance = null
                sharedAppContext = null
            }
        }

        fun getInstance(context: Context): MediaKnowledgeStore {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    current?.let { runCatching { it.close() } }
                    MediaKnowledgeStore(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }
    }
}

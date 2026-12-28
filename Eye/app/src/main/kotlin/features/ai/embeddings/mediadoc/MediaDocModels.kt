package com.amresalehin.emregallery.ai.embeddings

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emregallery.ai.constellation.*

data class KnowledgeSearchHit(
    val mediaUri: String,
    val similarity: Float
)

data class KnowledgeChunkHit(
    val mediaUri: String,
    val chunkIndex: Int,
    val chunkText: String,
    val similarity: Float
)

data class IndexedKnowledgeDoc(
    val mediaUri: String,
    val title: String,
    val chunkCount: Int,
    val indexedAtMillis: Long,
    val fileFingerprint: String = ""
)

object MediaKnowledgeEvents {
    private val _updates = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val updates: SharedFlow<String> = _updates.asSharedFlow()

    fun notifyUpdated(uri: String = "") {
        _updates.tryEmit(uri)
    }
}

internal data class CachedChunkVector(
    val chunkIndex: Int,
    val embedding: QuantizedVector
)

internal data class IvfPosting(
    val uri: String,
    val chunkIndex: Int,
    val embedding: QuantizedVector
)

internal class IvfIndex(
    val centroids: Array<QuantizedVector>,
    val buckets: Array<MutableList<IvfPosting>>,
    val totalChunks: Int
)

internal class ChunkCache(
    val modelId: String,
    val chunksByUri: ConcurrentHashMap<String, List<CachedChunkVector>>,
    @Volatile var ivfIndex: IvfIndex? = null,
    @Volatile var ivfDirty: Boolean = false
)

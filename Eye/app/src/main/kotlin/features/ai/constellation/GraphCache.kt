package com.amresalehin.emregallery.ai.constellation

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.amresalehin.emregallery.ai.embeddings.*

/**
 * WAL-mode SQLite cache for computed [EmbeddingGraphSnapshot] layouts so opening
 * ConstellationScreen renders the visual embedding map instantaneously without recomputing
 * PCA, k-NN, or force layout until embeddings actually change.
 */
class EmbeddingGraphCacheStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 4000", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous = NORMAL")
            db.execSQL("PRAGMA temp_store = MEMORY")
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_META (
                model_id TEXT PRIMARY KEY,
                signature_hash TEXT NOT NULL,
                computed_at_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_NODES (
                model_id TEXT NOT NULL,
                media_uri TEXT NOT NULL,
                x REAL NOT NULL,
                y REAL NOT NULL,
                z REAL NOT NULL,
                cluster_id INTEGER NOT NULL,
                degree INTEGER NOT NULL,
                PRIMARY KEY (model_id, media_uri)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_EDGES (
                model_id TEXT NOT NULL,
                source_uri TEXT NOT NULL,
                target_uri TEXT NOT NULL,
                similarity REAL NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_emb_edges_model ON $TABLE_EDGES(model_id)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CLUSTERS (
                model_id TEXT NOT NULL,
                cluster_id INTEGER NOT NULL,
                cover_uri TEXT NOT NULL,
                center_x REAL NOT NULL,
                center_y REAL NOT NULL,
                center_z REAL NOT NULL,
                color_index INTEGER NOT NULL,
                PRIMARY KEY (model_id, cluster_id)
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE_META")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_NODES")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_EDGES")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_CLUSTERS")
        onCreate(db)
    }

    fun loadIfMatching(modelId: String, expectedSignature: String): EmbeddingGraphSnapshot? {
        val db = readableDatabase
        db.beginTransactionNonExclusive()
        return try {
            var computedAt = 0L
            var matches = false
            db.rawQuery(
                "SELECT signature_hash, computed_at_millis FROM $TABLE_META WHERE model_id = ?",
                arrayOf(modelId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    matches = cursor.getString(0) == expectedSignature
                    computedAt = cursor.getLong(1)
                }
            }
            if (!matches) return null
            loadSnapshotInternal(db, modelId, expectedSignature, computedAt)
        } finally {
            db.endTransaction()
        }
    }

    fun loadLatest(modelId: String): EmbeddingGraphSnapshot? {
        val db = readableDatabase
        db.beginTransactionNonExclusive()
        return try {
            var signatureHash: String? = null
            var computedAt = 0L
            db.rawQuery(
                "SELECT signature_hash, computed_at_millis FROM $TABLE_META WHERE model_id = ?",
                arrayOf(modelId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    signatureHash = cursor.getString(0)
                    computedAt = cursor.getLong(1)
                }
            }
            val sig = signatureHash ?: return null
            loadSnapshotInternal(db, modelId, sig, computedAt)
        } finally {
            db.endTransaction()
        }
    }

    private fun loadSnapshotInternal(
        db: SQLiteDatabase,
        modelId: String,
        signatureHash: String,
        computedAt: Long
    ): EmbeddingGraphSnapshot {
        val nodes = ArrayList<EmbeddingGraphNode>()
        val clusterMembers = LinkedHashMap<Int, MutableList<String>>()
        db.rawQuery(
            "SELECT media_uri, x, y, z, cluster_id, degree FROM $TABLE_NODES WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                val x = cursor.getFloat(1)
                val y = cursor.getFloat(2)
                val z = cursor.getFloat(3)
                val cid = cursor.getInt(4)
                val deg = cursor.getInt(5)
                nodes.add(EmbeddingGraphNode(uri, x, y, z, cid, deg))
                clusterMembers.getOrPut(cid) { ArrayList() }.add(uri)
            }
        }

        val edges = ArrayList<EmbeddingGraphEdge>()
        db.rawQuery(
            "SELECT source_uri, target_uri, similarity FROM $TABLE_EDGES WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                edges.add(
                    EmbeddingGraphEdge(
                        sourceUri = cursor.getString(0),
                        targetUri = cursor.getString(1),
                        similarity = cursor.getFloat(2)
                    )
                )
            }
        }

        val clusters = ArrayList<EmbeddingCluster>()
        db.rawQuery(
            "SELECT cluster_id, cover_uri, center_x, center_y, center_z, color_index FROM $TABLE_CLUSTERS WHERE model_id = ? ORDER BY cluster_id ASC",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val cid = cursor.getInt(0)
                val members = clusterMembers[cid].orEmpty()
                if (members.isEmpty()) continue
                clusters.add(
                    EmbeddingCluster(
                        id = cid,
                        memberUris = members,
                        coverUri = cursor.getString(1),
                        centerX = cursor.getFloat(2),
                        centerY = cursor.getFloat(3),
                        centerZ = cursor.getFloat(4),
                        colorIndex = cursor.getInt(5)
                    )
                )
            }
        }

        return EmbeddingGraphSnapshot(
            modelId = modelId,
            nodes = nodes,
            edges = edges,
            clusters = clusters,
            signatureHash = signatureHash,
            computedAtMillis = computedAt
        )
    }

    @Synchronized
    fun saveSnapshot(snapshot: EmbeddingGraphSnapshot) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val args = arrayOf(snapshot.modelId)
            db.delete(TABLE_META, "model_id = ?", args)
            db.delete(TABLE_NODES, "model_id = ?", args)
            db.delete(TABLE_EDGES, "model_id = ?", args)
            db.delete(TABLE_CLUSTERS, "model_id = ?", args)

            val metaCv = ContentValues().apply {
                put("model_id", snapshot.modelId)
                put("signature_hash", snapshot.signatureHash)
                put("computed_at_millis", snapshot.computedAtMillis)
            }
            db.insertWithOnConflict(TABLE_META, null, metaCv, SQLiteDatabase.CONFLICT_REPLACE)

            db.compileStatement(
                "INSERT OR REPLACE INTO $TABLE_NODES (model_id, media_uri, x, y, z, cluster_id, degree) VALUES (?, ?, ?, ?, ?, ?, ?)"
            ).use { nodeStmt ->
                for (node in snapshot.nodes) {
                    nodeStmt.clearBindings()
                    nodeStmt.bindString(1, snapshot.modelId)
                    nodeStmt.bindString(2, node.uri)
                    nodeStmt.bindDouble(3, node.x.toDouble())
                    nodeStmt.bindDouble(4, node.y.toDouble())
                    nodeStmt.bindDouble(5, node.z.toDouble())
                    nodeStmt.bindLong(6, node.clusterId.toLong())
                    nodeStmt.bindLong(7, node.degree.toLong())
                    nodeStmt.executeInsert()
                }
            }

            db.compileStatement(
                "INSERT INTO $TABLE_EDGES (model_id, source_uri, target_uri, similarity) VALUES (?, ?, ?, ?)"
            ).use { edgeStmt ->
                for (edge in snapshot.edges) {
                    edgeStmt.clearBindings()
                    edgeStmt.bindString(1, snapshot.modelId)
                    edgeStmt.bindString(2, edge.sourceUri)
                    edgeStmt.bindString(3, edge.targetUri)
                    edgeStmt.bindDouble(4, edge.similarity.toDouble())
                    edgeStmt.executeInsert()
                }
            }

            db.compileStatement(
                "INSERT OR REPLACE INTO $TABLE_CLUSTERS (model_id, cluster_id, cover_uri, center_x, center_y, center_z, color_index) VALUES (?, ?, ?, ?, ?, ?, ?)"
            ).use { clusterStmt ->
                for (cluster in snapshot.clusters) {
                    clusterStmt.clearBindings()
                    clusterStmt.bindString(1, snapshot.modelId)
                    clusterStmt.bindLong(2, cluster.id.toLong())
                    clusterStmt.bindString(3, cluster.coverUri)
                    clusterStmt.bindDouble(4, cluster.centerX.toDouble())
                    clusterStmt.bindDouble(5, cluster.centerY.toDouble())
                    clusterStmt.bindDouble(6, cluster.centerZ.toDouble())
                    clusterStmt.bindLong(7, cluster.colorIndex.toLong())
                    clusterStmt.executeInsert()
                }
            }

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun clearAll() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_META, null, null)
            db.delete(TABLE_NODES, null, null)
            db.delete(TABLE_EDGES, null, null)
            db.delete(TABLE_CLUSTERS, null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        private const val DB_NAME = "emre_embedding_graph.db"
        private const val DB_VERSION = 1
        private const val TABLE_META = "embedding_graph_meta"
        private const val TABLE_NODES = "embedding_graph_nodes"
        private const val TABLE_EDGES = "embedding_graph_edges"
        private const val TABLE_CLUSTERS = "embedding_graph_clusters"

        @Volatile
        private var sharedInstance: EmbeddingGraphCacheStore? = null
        @Volatile
        private var sharedAppContext: Context? = null

        fun resetInstanceForRestore() {
            synchronized(this) {
                sharedInstance?.let { runCatching { it.close() } }
                sharedInstance = null
                sharedAppContext = null
            }
        }

        fun getInstance(context: Context): EmbeddingGraphCacheStore {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    current?.let { runCatching { it.close() } }
                    EmbeddingGraphCacheStore(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }
    }
}

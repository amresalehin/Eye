package com.amresalehin.emregallery.notes

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.ai.rag.*

data class VaultWorkspace(
    val id: String,
    val name: String,
    val systemPrompt: String = "",
    val pinnedFolders: List<String> = emptyList(),
    val pinnedFiles: List<String> = emptyList(),
    val temperature: Float = 0.6f,
    val similarityThreshold: Float = 0.25f,
    val historyDepth: Int = 12,
    val chatMode: String = MODE_CHAT,
    val topN: Int = DEFAULT_TOP_N,
    val vectorSearchMode: String = SEARCH_MODE_DEFAULT,
    val queryRefusalResponse: String = "",
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    val isDefault: Boolean get() = id == DEFAULT_WORKSPACE_ID
    val isStrictQueryMode: Boolean get() = chatMode.equals(MODE_QUERY, ignoreCase = true)
    val usesReranker: Boolean get() = vectorSearchMode.equals(SEARCH_MODE_RERANK, ignoreCase = true)
    val effectiveQueryRefusalResponse: String
        get() = queryRefusalResponse.trim().ifBlank { DEFAULT_QUERY_REFUSAL_RESPONSE }

    companion object {
        const val DEFAULT_WORKSPACE_ID = "default"
        const val MODE_CHAT = "chat"
        const val MODE_QUERY = "query"
        const val SEARCH_MODE_DEFAULT = "default"
        const val SEARCH_MODE_RERANK = "rerank"
        const val DEFAULT_TOP_N = 4
        const val DEFAULT_QUERY_REFUSAL_RESPONSE =
            "There is no relevant information in this workspace to answer your query."
    }
}

/**
 * AnythingLLM-style workspace document attachment (`workspace_documents`).
 * Documents live in the shared SQLite vector cache ([com.amresalehin.emregallery.semantic.MediaKnowledgeStore])
 * and are attached to isolated workspaces without re-embedding.
 */
data class WorkspaceDocument(
    val workspaceId: String,
    val docUri: String,
    val docTitle: String,
    val pinned: Boolean = false,
    val attachedAtMillis: Long = System.currentTimeMillis()
)

data class VaultChatThread(
    val id: String,
    val workspaceId: String,
    val title: String,
    val turnCount: Int = 0,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

/**
 * Local WAL-mode SQLite persistence for named AI Workspaces (with custom system prompts
 * and pinned folders/files) and saved multi-turn Vault chat threads.
 */
class VaultWorkspaceStore private constructor(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {

    @Volatile
    private var defaultWorkspaceEnsured = false

    private fun ensureDefaultOnce() {
        if (defaultWorkspaceEnsured) return
        synchronized(this) {
            if (!defaultWorkspaceEnsured) {
                ensureDefaultWorkspaceRow(writableDatabase)
                defaultWorkspaceEnsured = true
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("PRAGMA synchronous = NORMAL")
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_WORKSPACES (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                system_prompt TEXT NOT NULL DEFAULT '',
                pinned_folders_json TEXT NOT NULL DEFAULT '[]',
                pinned_files_json TEXT NOT NULL DEFAULT '[]',
                temperature REAL NOT NULL DEFAULT 0.6,
                similarity_threshold REAL NOT NULL DEFAULT 0.22,
                history_depth INTEGER NOT NULL DEFAULT 12,
                chat_mode TEXT NOT NULL DEFAULT 'chat',
                top_n INTEGER NOT NULL DEFAULT 4,
                vector_search_mode TEXT NOT NULL DEFAULT 'default',
                query_refusal_response TEXT NOT NULL DEFAULT '',
                created_at_millis INTEGER NOT NULL DEFAULT 0,
                updated_at_millis INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_THREADS (
                id TEXT PRIMARY KEY,
                workspace_id TEXT NOT NULL,
                title TEXT NOT NULL,
                created_at_millis INTEGER NOT NULL DEFAULT 0,
                updated_at_millis INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY (workspace_id) REFERENCES $TABLE_WORKSPACES(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_TURNS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                thread_id TEXT NOT NULL,
                question TEXT NOT NULL,
                answer_text TEXT NOT NULL,
                engine_label TEXT NOT NULL DEFAULT 'Vault',
                is_extractive INTEGER NOT NULL DEFAULT 0,
                citations_json TEXT NOT NULL DEFAULT '[]',
                actions_json TEXT NOT NULL DEFAULT '[]',
                created_at_millis INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY (thread_id) REFERENCES $TABLE_THREADS(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        createWorkspaceDocumentsTable(db)
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_vw_threads_ws ON $TABLE_THREADS(workspace_id, updated_at_millis DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_vw_turns_thread ON $TABLE_TURNS(thread_id, id ASC)")
        ensureDefaultWorkspaceRow(db)
    }

    private fun createWorkspaceDocumentsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_WORKSPACE_DOCS (
                workspace_id TEXT NOT NULL,
                doc_uri TEXT NOT NULL,
                doc_title TEXT NOT NULL DEFAULT '',
                pinned INTEGER NOT NULL DEFAULT 0,
                attached_at_millis INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (workspace_id, doc_uri),
                FOREIGN KEY (workspace_id) REFERENCES $TABLE_WORKSPACES(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_vw_docs_ws ON $TABLE_WORKSPACE_DOCS(workspace_id, pinned DESC, attached_at_millis DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE $TABLE_WORKSPACES ADD COLUMN temperature REAL NOT NULL DEFAULT 0.6") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_WORKSPACES ADD COLUMN similarity_threshold REAL NOT NULL DEFAULT 0.22") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_WORKSPACES ADD COLUMN history_depth INTEGER NOT NULL DEFAULT 12") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_WORKSPACES ADD COLUMN chat_mode TEXT NOT NULL DEFAULT 'chat'") }
        }
        if (oldVersion < 3) {
            runCatching { db.execSQL("ALTER TABLE $TABLE_WORKSPACES ADD COLUMN top_n INTEGER NOT NULL DEFAULT 4") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_WORKSPACES ADD COLUMN vector_search_mode TEXT NOT NULL DEFAULT 'default'") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_WORKSPACES ADD COLUMN query_refusal_response TEXT NOT NULL DEFAULT ''") }
            createWorkspaceDocumentsTable(db)
        }
    }

    private fun ensureDefaultWorkspaceRow(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("id", VaultWorkspace.DEFAULT_WORKSPACE_ID)
            put("name", "All Storage")
            put("system_prompt", "")
            put("pinned_folders_json", "[]")
            put("pinned_files_json", "[]")
            put("created_at_millis", now)
            put("updated_at_millis", now)
        }
        db.insertWithOnConflict(TABLE_WORKSPACES, null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun listWorkspaces(): List<VaultWorkspace> {
        ensureDefaultOnce()
        val result = ArrayList<VaultWorkspace>()
        readableDatabase.rawQuery(
            """
            SELECT id, name, system_prompt, pinned_folders_json, pinned_files_json,
                   temperature, similarity_threshold, history_depth, chat_mode,
                   top_n, vector_search_mode, query_refusal_response,
                   created_at_millis, updated_at_millis
            FROM $TABLE_WORKSPACES
            ORDER BY CASE WHEN id = '${VaultWorkspace.DEFAULT_WORKSPACE_ID}' THEN 0 ELSE 1 END, updated_at_millis DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    VaultWorkspace(
                        id = c.getString(0),
                        name = c.getString(1),
                        systemPrompt = c.getString(2),
                        pinnedFolders = decodeStringList(c.getString(3)),
                        pinnedFiles = decodeStringList(c.getString(4)),
                        temperature = c.getFloat(5).coerceIn(0f, 1.5f),
                        similarityThreshold = c.getFloat(6).coerceIn(0f, 0.9f),
                        historyDepth = c.getInt(7).coerceAtLeast(2),
                        chatMode = c.getString(8)?.takeIf { it.isNotBlank() } ?: VaultWorkspace.MODE_CHAT,
                        topN = c.getInt(9).coerceAtLeast(1),
                        vectorSearchMode = c.getString(10)?.takeIf { it.isNotBlank() } ?: VaultWorkspace.SEARCH_MODE_DEFAULT,
                        queryRefusalResponse = c.getString(11).orEmpty(),
                        createdAtMillis = c.getLong(12),
                        updatedAtMillis = c.getLong(13)
                    )
                )
            }
        }
        return result
    }

    fun getWorkspace(id: String): VaultWorkspace? {
        ensureDefaultOnce()
        readableDatabase.rawQuery(
            """
            SELECT id, name, system_prompt, pinned_folders_json, pinned_files_json,
                   temperature, similarity_threshold, history_depth, chat_mode,
                   top_n, vector_search_mode, query_refusal_response,
                   created_at_millis, updated_at_millis
            FROM $TABLE_WORKSPACES
            WHERE id = ?
            LIMIT 1
            """.trimIndent(),
            arrayOf(id)
        ).use { c ->
            if (c.moveToFirst()) {
                return VaultWorkspace(
                    id = c.getString(0),
                    name = c.getString(1),
                    systemPrompt = c.getString(2),
                    pinnedFolders = decodeStringList(c.getString(3)),
                    pinnedFiles = decodeStringList(c.getString(4)),
                    temperature = c.getFloat(5).coerceIn(0f, 1.5f),
                    similarityThreshold = c.getFloat(6).coerceIn(0f, 0.9f),
                    historyDepth = c.getInt(7).coerceAtLeast(2),
                    chatMode = c.getString(8)?.takeIf { it.isNotBlank() } ?: VaultWorkspace.MODE_CHAT,
                    topN = c.getInt(9).coerceAtLeast(1),
                    vectorSearchMode = c.getString(10)?.takeIf { it.isNotBlank() } ?: VaultWorkspace.SEARCH_MODE_DEFAULT,
                    queryRefusalResponse = c.getString(11).orEmpty(),
                    createdAtMillis = c.getLong(12),
                    updatedAtMillis = c.getLong(13)
                )
            }
        }
        return null
    }

    @Synchronized
    fun saveWorkspace(
        id: String? = null,
        name: String,
        systemPrompt: String = "",
        pinnedFolders: List<String> = emptyList(),
        pinnedFiles: List<String> = emptyList(),
        temperature: Float = 0.6f,
        similarityThreshold: Float = 0.25f,
        historyDepth: Int = 12,
        chatMode: String = VaultWorkspace.MODE_CHAT,
        topN: Int = VaultWorkspace.DEFAULT_TOP_N,
        vectorSearchMode: String = VaultWorkspace.SEARCH_MODE_DEFAULT,
        queryRefusalResponse: String = ""
    ): VaultWorkspace {
        val now = System.currentTimeMillis()
        val resolvedId = id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val existing = getWorkspace(resolvedId)
        val cleanName = if (resolvedId == VaultWorkspace.DEFAULT_WORKSPACE_ID) {
            "All Storage"
        } else {
            name.trim().ifBlank { "Workspace" }
        }
        val cleanFolders = pinnedFolders.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val cleanFiles = pinnedFiles.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val clampedTemp = temperature.coerceIn(0f, 1.5f)
        val clampedSim = similarityThreshold.coerceIn(0f, 0.9f)
        val clampedHist = historyDepth.coerceAtLeast(2)
        val clampedTopN = topN.coerceAtLeast(1)
        val cleanMode = if (chatMode.equals(VaultWorkspace.MODE_QUERY, ignoreCase = true)) {
            VaultWorkspace.MODE_QUERY
        } else {
            VaultWorkspace.MODE_CHAT
        }
        val cleanSearchMode = if (vectorSearchMode.equals(VaultWorkspace.SEARCH_MODE_RERANK, ignoreCase = true)) {
            VaultWorkspace.SEARCH_MODE_RERANK
        } else {
            VaultWorkspace.SEARCH_MODE_DEFAULT
        }
        val cleanRefusal = queryRefusalResponse.trim()
        val created = existing?.createdAtMillis ?: now
        val cv = ContentValues().apply {
            put("id", resolvedId)
            put("name", cleanName)
            put("system_prompt", systemPrompt.trim())
            put("pinned_folders_json", encodeStringList(cleanFolders))
            put("pinned_files_json", encodeStringList(cleanFiles))
            put("temperature", clampedTemp)
            put("similarity_threshold", clampedSim)
            put("history_depth", clampedHist)
            put("chat_mode", cleanMode)
            put("top_n", clampedTopN)
            put("vector_search_mode", cleanSearchMode)
            put("query_refusal_response", cleanRefusal)
            put("created_at_millis", created)
            put("updated_at_millis", now)
        }
        writableDatabase.insertWithOnConflict(TABLE_WORKSPACES, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return VaultWorkspace(
            id = resolvedId,
            name = cleanName,
            systemPrompt = systemPrompt.trim(),
            pinnedFolders = cleanFolders,
            pinnedFiles = cleanFiles,
            temperature = clampedTemp,
            similarityThreshold = clampedSim,
            historyDepth = clampedHist,
            chatMode = cleanMode,
            topN = clampedTopN,
            vectorSearchMode = cleanSearchMode,
            queryRefusalResponse = cleanRefusal,
            createdAtMillis = created,
            updatedAtMillis = now
        )
    }

    // --- AnythingLLM Workspace Document Containerization & Pinning ---

    fun listWorkspaceDocuments(workspaceId: String): List<WorkspaceDocument> {
        ensureDefaultOnce()
        val out = ArrayList<WorkspaceDocument>()
        readableDatabase.rawQuery(
            """
            SELECT workspace_id, doc_uri, doc_title, pinned, attached_at_millis
            FROM $TABLE_WORKSPACE_DOCS
            WHERE workspace_id = ?
            ORDER BY pinned DESC, attached_at_millis DESC
            """.trimIndent(),
            arrayOf(workspaceId)
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    WorkspaceDocument(
                        workspaceId = c.getString(0),
                        docUri = c.getString(1),
                        docTitle = c.getString(2),
                        pinned = c.getInt(3) != 0,
                        attachedAtMillis = c.getLong(4)
                    )
                )
            }
        }
        return out
    }

    fun getWorkspaceDocumentUris(workspaceId: String): Set<String> {
        val out = LinkedHashSet<String>()
        readableDatabase.rawQuery(
            "SELECT doc_uri FROM $TABLE_WORKSPACE_DOCS WHERE workspace_id = ?",
            arrayOf(workspaceId)
        ).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    fun getPinnedDocumentUris(workspaceId: String): Set<String> {
        val out = LinkedHashSet<String>()
        readableDatabase.rawQuery(
            "SELECT doc_uri FROM $TABLE_WORKSPACE_DOCS WHERE workspace_id = ? AND pinned = 1",
            arrayOf(workspaceId)
        ).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    @Synchronized
    fun attachDocumentsToWorkspace(workspaceId: String, docs: List<Pair<String, String>>) {
        if (docs.isEmpty()) return
        ensureDefaultOnce()
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((uri, title) in docs) {
                val cv = ContentValues().apply {
                    put("workspace_id", workspaceId)
                    put("doc_uri", uri)
                    put("doc_title", title.ifBlank { uri.substringAfterLast('/') })
                    put("pinned", 0)
                    put("attached_at_millis", now)
                }
                db.insertWithOnConflict(TABLE_WORKSPACE_DOCS, null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun detachDocumentFromWorkspace(workspaceId: String, docUri: String): Boolean {
        return writableDatabase.delete(
            TABLE_WORKSPACE_DOCS,
            "workspace_id = ? AND doc_uri = ?",
            arrayOf(workspaceId, docUri)
        ) > 0
    }

    @Synchronized
    fun setDocumentPinned(workspaceId: String, docUri: String, pinned: Boolean): Boolean {
        val cv = ContentValues().apply { put("pinned", if (pinned) 1 else 0) }
        return writableDatabase.update(
            TABLE_WORKSPACE_DOCS,
            cv,
            "workspace_id = ? AND doc_uri = ?",
            arrayOf(workspaceId, docUri)
        ) > 0
    }

    @Synchronized
    fun deleteWorkspace(id: String): Boolean {
        if (id == VaultWorkspace.DEFAULT_WORKSPACE_ID) return false
        return writableDatabase.delete(TABLE_WORKSPACES, "id = ?", arrayOf(id)) > 0
    }

    fun listThreads(workspaceId: String, limit: Int = Int.MAX_VALUE): List<VaultChatThread> {
        val result = ArrayList<VaultChatThread>()
        readableDatabase.rawQuery(
            """
            SELECT t.id, t.workspace_id, t.title, COUNT(m.id) AS turn_count, t.created_at_millis, t.updated_at_millis
            FROM $TABLE_THREADS t
            LEFT JOIN $TABLE_TURNS m ON m.thread_id = t.id
            WHERE t.workspace_id = ?
            GROUP BY t.id
            ORDER BY t.updated_at_millis DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(workspaceId, limit.coerceAtLeast(1).toString())
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    VaultChatThread(
                        id = c.getString(0),
                        workspaceId = c.getString(1),
                        title = c.getString(2),
                        turnCount = c.getInt(3),
                        createdAtMillis = c.getLong(4),
                        updatedAtMillis = c.getLong(5)
                    )
                )
            }
        }
        return result
    }

    @Synchronized
    fun createThread(workspaceId: String, title: String): VaultChatThread {
        ensureDefaultOnce()
        val now = System.currentTimeMillis()
        val threadId = UUID.randomUUID().toString()
        val cleanTitle = title.trim().take(72).ifBlank { "Untitled Chat" }
        val cv = ContentValues().apply {
            put("id", threadId)
            put("workspace_id", workspaceId)
            put("title", cleanTitle)
            put("created_at_millis", now)
            put("updated_at_millis", now)
        }
        writableDatabase.insertWithOnConflict(TABLE_THREADS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return VaultChatThread(
            id = threadId,
            workspaceId = workspaceId,
            title = cleanTitle,
            turnCount = 0,
            createdAtMillis = now,
            updatedAtMillis = now
        )
    }

    @Synchronized
    fun appendTurn(threadId: String, turn: VaultQaTurn) {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("thread_id", threadId)
                put("question", turn.question)
                put("answer_text", turn.answer.answerText)
                put("engine_label", turn.answer.engineLabel)
                put("is_extractive", if (turn.answer.isExtractiveFallback) 1 else 0)
                put("citations_json", encodeCitations(turn.answer.citations))
                put("actions_json", encodeActions(turn.answer.suggestedActions))
                put("created_at_millis", now)
            }
            db.insert(TABLE_TURNS, null, cv)
            val touch = ContentValues().apply { put("updated_at_millis", now) }
            db.update(TABLE_THREADS, touch, "id = ?", arrayOf(threadId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun appendTurnsBatch(threadId: String, turns: List<VaultQaTurn>) {
        if (turns.isEmpty()) return
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            turns.forEachIndexed { idx, turn ->
                val cv = ContentValues().apply {
                    put("thread_id", threadId)
                    put("question", turn.question)
                    put("answer_text", turn.answer.answerText)
                    put("engine_label", turn.answer.engineLabel)
                    put("is_extractive", if (turn.answer.isExtractiveFallback) 1 else 0)
                    put("citations_json", encodeCitations(turn.answer.citations))
                    put("actions_json", encodeActions(turn.answer.suggestedActions))
                    put("created_at_millis", now + idx)
                }
                db.insert(TABLE_TURNS, null, cv)
            }
            val touch = ContentValues().apply { put("updated_at_millis", now) }
            db.update(TABLE_THREADS, touch, "id = ?", arrayOf(threadId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadTurns(threadId: String): List<VaultQaTurn> {
        val turns = ArrayList<VaultQaTurn>()
        readableDatabase.rawQuery(
            """
            SELECT question, answer_text, engine_label, is_extractive, citations_json, actions_json
            FROM $TABLE_TURNS
            WHERE thread_id = ?
            ORDER BY id ASC
            """.trimIndent(),
            arrayOf(threadId)
        ).use { c ->
            while (c.moveToNext()) {
                val question = c.getString(0)
                val answerText = c.getString(1)
                val engineLabel = c.getString(2)
                val isExtractive = c.getInt(3) != 0
                val citations = decodeCitations(c.getString(4))
                val actions = decodeActions(c.getString(5))
                turns.add(
                    VaultQaTurn(
                        question = question,
                        answer = VaultQaAnswer(
                            answerText = answerText,
                            citations = citations,
                            engineLabel = engineLabel,
                            isExtractiveFallback = isExtractive,
                            suggestedActions = actions
                        )
                    )
                )
            }
        }
        return turns
    }

    @Synchronized
    fun replaceLastTurn(threadId: String, turn: VaultQaTurn) {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                """
                DELETE FROM $TABLE_TURNS
                WHERE id = (
                    SELECT id FROM $TABLE_TURNS
                    WHERE thread_id = ?
                    ORDER BY id DESC LIMIT 1
                )
                """.trimIndent(),
                arrayOf(threadId)
            )
            val cv = ContentValues().apply {
                put("thread_id", threadId)
                put("question", turn.question)
                put("answer_text", turn.answer.answerText)
                put("engine_label", turn.answer.engineLabel)
                put("is_extractive", if (turn.answer.isExtractiveFallback) 1 else 0)
                put("citations_json", encodeCitations(turn.answer.citations))
                put("actions_json", encodeActions(turn.answer.suggestedActions))
                put("created_at_millis", now)
            }
            db.insert(TABLE_TURNS, null, cv)
            val touch = ContentValues().apply { put("updated_at_millis", now) }
            db.update(TABLE_THREADS, touch, "id = ?", arrayOf(threadId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun renameThread(threadId: String, newTitle: String): Boolean {
        val clean = newTitle.trim().take(72)
        if (clean.isEmpty()) return false
        val cv = ContentValues().apply {
            put("title", clean)
            put("updated_at_millis", System.currentTimeMillis())
        }
        return writableDatabase.update(TABLE_THREADS, cv, "id = ?", arrayOf(threadId)) > 0
    }

    @Synchronized
    fun truncateTurnsAfter(threadId: String, keepCount: Int) {
        val db = writableDatabase
        val idsToKeep = ArrayList<Long>()
        if (keepCount > 0) {
            db.rawQuery(
                "SELECT id FROM $TABLE_TURNS WHERE thread_id = ? ORDER BY id ASC LIMIT ?",
                arrayOf(threadId, keepCount.toString())
            ).use { c ->
                while (c.moveToNext()) idsToKeep.add(c.getLong(0))
            }
        }
        if (idsToKeep.isEmpty()) {
            db.delete(TABLE_TURNS, "thread_id = ?", arrayOf(threadId))
        } else {
            val maxKeepId = idsToKeep.last()
            db.delete(TABLE_TURNS, "thread_id = ? AND id > ?", arrayOf(threadId, maxKeepId.toString()))
        }
    }

    @Synchronized
    fun clearWorkspaceThreads(workspaceId: String): Int {
        return writableDatabase.delete(TABLE_THREADS, "workspace_id = ?", arrayOf(workspaceId))
    }

    @Synchronized
    fun deleteThread(threadId: String): Boolean {
        return writableDatabase.delete(TABLE_THREADS, "id = ?", arrayOf(threadId)) > 0
    }

    companion object {
        private const val DB_NAME = "emre_vault_workspaces.db"
        private const val DB_VERSION = 3
        private const val TABLE_WORKSPACES = "vault_workspaces"
        private const val TABLE_THREADS = "vault_chat_threads"
        private const val TABLE_TURNS = "vault_chat_turns"
        private const val TABLE_WORKSPACE_DOCS = "vault_workspace_documents"

        @Volatile
        private var instance: VaultWorkspaceStore? = null

        fun getInstance(context: Context): VaultWorkspaceStore {
            return instance ?: synchronized(this) {
                instance ?: VaultWorkspaceStore(context.applicationContext).also { instance = it }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                runCatching { instance?.defaultWorkspaceEnsured = false }
                runCatching { instance?.close() }
                instance = null
            }
        }

        /**
         * Resolves all canonical `note://` and `file://` URIs belonging to a workspace's
         * pinned files and pinned folders (bounded to [maxFiles] for snappy mobile RAG).
         */
        fun resolveWorkspacePinnedUris(
            context: Context,
            workspace: VaultWorkspace,
            maxFiles: Int = Int.MAX_VALUE
        ): Set<String> {
            if (workspace.pinnedFiles.isEmpty() && workspace.pinnedFolders.isEmpty()) {
                return emptySet()
            }
            val vaultRootPath = KnowledgeVaultManager.resolveVaultRoot(context).absolutePath
            val allowedExt = KnowledgeIndexingSettings.load(context).effectiveExtensions
            val result = LinkedHashSet<String>()

            fun addFile(file: File, explicitPin: Boolean = false) {
                if (result.size >= maxFiles || !file.exists() || !file.isFile) return
                val ext = TagSpacesSidecarCodec.extractFileExtension(file.name)
                if (!explicitPin && ext.isNotEmpty() && ext !in allowedExt) return
                val resolvedPath = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                val isVault = UnifiedKnowledgeIndexer.isPathInsideRoot(resolvedPath, vaultRootPath)
                val uri = if (isVault && (ext == "md" || ext == "markdown")) {
                    KnowledgeUri.forNote(resolvedPath)
                } else {
                    KnowledgeUri.forFile(resolvedPath)
                }
                result.add(uri)
            }

            workspace.pinnedFiles.forEach { path -> addFile(File(path), explicitPin = true) }
            workspace.pinnedFolders.forEach { dirPath ->
                val dir = File(dirPath)
                if (!dir.exists() || !dir.isDirectory) return@forEach
                val queue = ArrayDeque<File>()
                queue.add(dir)
                while (queue.isNotEmpty() && result.size < maxFiles) {
                    val current = queue.removeFirst()
                    val children = current.listFiles() ?: continue
                    for (child in children) {
                        if (result.size >= maxFiles) break
                        if (child.isDirectory) {
                            if (!UnifiedKnowledgeIndexer.isIgnoredDirectoryName(child.name)) {
                                queue.add(child)
                            }
                        } else if (child.isFile) {
                            addFile(child)
                        }
                    }
                }
            }
            return result
        }

        internal fun encodeStringList(items: List<String>): String {
            val arr = JSONArray()
            items.forEach { arr.put(it) }
            return arr.toString()
        }

        internal fun decodeStringList(json: String?): List<String> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
                (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
            }.getOrDefault(emptyList())
        }

        internal fun encodeCitations(citations: List<VaultQaCitation>): String {
            val arr = JSONArray()
            citations.forEach { c ->
                val obj = JSONObject().apply {
                    put("index", c.index)
                    put("title", c.title)
                    put("uri", c.uri)
                    if (c.localPath != null) put("localPath", c.localPath)
                    if (c.chunkIndex != null) put("chunkIndex", c.chunkIndex)
                    if (c.sectionLabel != null) put("sectionLabel", c.sectionLabel)
                }
                arr.put(obj)
            }
            return arr.toString()
        }

        internal fun decodeCitations(json: String?): List<VaultQaCitation> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
                (0 until arr.length()).mapNotNull { i ->
                    val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                    VaultQaCitation(
                        index = obj.optInt("index", i + 1),
                        title = obj.optString("title", "Source"),
                        uri = obj.optString("uri", ""),
                        localPath = obj.optString("localPath", "").takeIf { it.isNotBlank() },
                        chunkIndex = if (!obj.isNull("chunkIndex")) obj.optInt("chunkIndex") else null,
                        sectionLabel = obj.optString("sectionLabel", "").takeIf { it.isNotBlank() }
                    )
                }
            }.getOrDefault(emptyList())
        }

        internal fun encodeActions(actions: List<VaultAssistantAction>): String {
            val arr = JSONArray()
            actions.forEach { a ->
                val obj = JSONObject().apply {
                    put("type", a.type.wire)
                    put("label", a.label)
                    put("payload", a.payload)
                }
                arr.put(obj)
            }
            return arr.toString()
        }

        internal fun decodeActions(json: String?): List<VaultAssistantAction> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
                (0 until arr.length()).mapNotNull { i ->
                    val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                    val type = VaultActionType.fromWire(obj.optString("type")) ?: return@mapNotNull null
                    VaultAssistantAction(
                        type = type,
                        label = obj.optString("label", type.wire),
                        payload = obj.optString("payload", "")
                    )
                }
            }.getOrDefault(emptyList())
        }
    }
}

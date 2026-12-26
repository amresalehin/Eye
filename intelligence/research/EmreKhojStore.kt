package com.amresalehin.emregallery.intelligence.research

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import java.util.Locale
import java.util.UUID

data class EmreMemoryItem(
    val id: String,
    val content: String,
    val category: String = CATEGORY_GENERAL,
    val source: String = "manual",
    val pinned: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    companion object {
        const val CATEGORY_GENERAL = "General"
        const val CATEGORY_PREFERENCE = "Preference"
        const val CATEGORY_PROJECT = "Project"
        const val CATEGORY_STUDY = "Study"
        val ALL_CATEGORIES = listOf(CATEGORY_GENERAL, CATEGORY_PREFERENCE, CATEGORY_PROJECT, CATEGORY_STUDY)
    }
}

enum class EmreAgentToolCapability(val key: String, val label: String) {
    VAULT_NOTES("notes", "Local Storage"),
    WEB_SEARCH("web", "Web Search"),
    WEBPAGE_READ("webpage", "Web Reader"),
    KNOWLEDGE_GRAPH("graph", "Knowledge Graph"),
    MEMORIES("memory", "Memories"),
    OS_ACTIONS("actions", "Device Actions")
}

data class EmreAgentProfile(
    val id: String,
    val name: String,
    val description: String,
    val persona: String,
    val enabledCapabilities: Set<EmreAgentToolCapability> = EmreAgentToolCapability.entries.toSet(),
    val deepResearchDefault: Boolean = false,
    val useMemories: Boolean = true,
    val temperature: Float = 0.5f,
    val isBuiltIn: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

data class EmreScheduledAutomation(
    val id: String,
    val title: String,
    val prompt: String,
    val agentId: String = EmreKhojStore.AGENT_ID_RESEARCHER,
    val cronExpression: String = AutomationSchedulePreset.DAILY_MORNING.cron,
    val enabled: Boolean = true,
    val saveToVault: Boolean = true,
    val lastRunAtMillis: Long? = null,
    val lastRunStatus: String? = null,
    val lastRunSummary: String? = null,
    val lastSavedPath: String? = null,
    val nextRunAtMillis: Long? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

/**
 * Local WAL-mode SQLite persistence for Khoj-ported Emre Research features:
 * - Persistent user memories (`emre_memories`) with keyword + recency recall
 * - Custom AI agents & personas (`emre_agents`) with curated built-in defaults
 * - Scheduled recurring automations (`emre_automations`)
 */
class EmreKhojStore private constructor(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {

    @Volatile
    private var seededBuiltIns = false

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching {
            db.rawQuery("PRAGMA synchronous = NORMAL", null).close()
            db.rawQuery("PRAGMA temp_store = MEMORY", null).close()
            db.rawQuery("PRAGMA cache_size = -4096", null).close()
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS emre_memories (
                id TEXT PRIMARY KEY,
                content TEXT NOT NULL,
                category TEXT NOT NULL,
                source TEXT NOT NULL,
                pinned INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS emre_agents (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                description TEXT NOT NULL,
                persona TEXT NOT NULL,
                capabilities_json TEXT NOT NULL,
                deep_research INTEGER NOT NULL DEFAULT 0,
                use_memories INTEGER NOT NULL DEFAULT 1,
                temperature REAL NOT NULL DEFAULT 0.5,
                is_builtin INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS emre_automations (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                prompt TEXT NOT NULL,
                agent_id TEXT NOT NULL,
                cron_expression TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                save_to_vault INTEGER NOT NULL DEFAULT 1,
                last_run_at INTEGER,
                last_run_status TEXT,
                last_run_summary TEXT,
                last_saved_path TEXT,
                next_run_at INTEGER,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_emre_memories_updated ON emre_memories(pinned DESC, updated_at DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_emre_automations_next ON emre_automations(enabled, next_run_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    // -------------------------------------------------------------------------
    // Memories
    // -------------------------------------------------------------------------

    fun listMemories(categoryFilter: String? = null, query: String = ""): List<EmreMemoryItem> {
        val db = readableDatabase
        val all = ArrayList<EmreMemoryItem>()
        db.rawQuery(
            "SELECT id, content, category, source, pinned, created_at, updated_at FROM emre_memories ORDER BY pinned DESC, updated_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                all += EmreMemoryItem(
                    id = c.getString(0),
                    content = c.getString(1),
                    category = c.getString(2),
                    source = c.getString(3),
                    pinned = c.getInt(4) != 0,
                    createdAtMillis = c.getLong(5),
                    updatedAtMillis = c.getLong(6)
                )
            }
        }
        val q = query.trim().lowercase(Locale.ROOT)
        return all.filter { item ->
            val catOk = categoryFilter.isNullOrBlank() || item.category.equals(categoryFilter, ignoreCase = true)
            val qOk = q.isEmpty() || item.content.lowercase(Locale.ROOT).contains(q) || item.category.lowercase(Locale.ROOT).contains(q)
            catOk && qOk
        }
    }

    fun saveMemory(
        content: String,
        category: String = EmreMemoryItem.CATEGORY_GENERAL,
        source: String = "manual",
        pinned: Boolean = false,
        id: String? = null
    ): EmreMemoryItem {
        val clean = content.trim()
        require(clean.isNotEmpty()) { "Memory content cannot be empty." }
        val now = System.currentTimeMillis()

        // Deduplicate near-identical memory if inserting a new one
        if (id == null) {
            val normalizedNew = clean.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
            val existing = listMemories().firstOrNull {
                it.content.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ") == normalizedNew
            }
            if (existing != null) {
                return updateMemory(existing.copy(updatedAtMillis = now, pinned = existing.pinned || pinned))
            }
        }

        val resolvedId = id ?: UUID.randomUUID().toString()
        val item = EmreMemoryItem(
            id = resolvedId,
            content = clean,
            category = category.ifBlank { EmreMemoryItem.CATEGORY_GENERAL },
            source = source,
            pinned = pinned,
            createdAtMillis = now,
            updatedAtMillis = now
        )
        writableDatabase.insertWithOnConflict(
            "emre_memories",
            null,
            ContentValues().apply {
                put("id", item.id)
                put("content", item.content)
                put("category", item.category)
                put("source", item.source)
                put("pinned", if (item.pinned) 1 else 0)
                put("created_at", item.createdAtMillis)
                put("updated_at", item.updatedAtMillis)
            },
            SQLiteDatabase.CONFLICT_REPLACE
        )
        return item
    }

    fun updateMemory(item: EmreMemoryItem): EmreMemoryItem {
        val updated = item.copy(content = item.content.trim(), updatedAtMillis = System.currentTimeMillis())
        writableDatabase.update(
            "emre_memories",
            ContentValues().apply {
                put("content", updated.content)
                put("category", updated.category)
                put("pinned", if (updated.pinned) 1 else 0)
                put("updated_at", updated.updatedAtMillis)
            },
            "id = ?",
            arrayOf(updated.id)
        )
        return updated
    }

    fun deleteMemory(id: String): Boolean {
        return writableDatabase.delete("emre_memories", "id = ?", arrayOf(id)) > 0
    }

    /**
     * Ranks memories by pinned boost + lexical token overlap + recency for prompt injection.
     */
    fun recallRelevantMemories(query: String, limit: Int = 8): List<EmreMemoryItem> {
        val all = listMemories()
        if (all.isEmpty()) return emptyList()
        val queryTokens = query.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }
            .toSet()

        val now = System.currentTimeMillis().coerceAtLeast(1L)
        return all.map { item ->
            val memLower = item.content.lowercase(Locale.ROOT)
            val overlap = if (queryTokens.isEmpty()) 0f else {
                queryTokens.count { memLower.contains(it) }.toFloat() / queryTokens.size.toFloat()
            }
            val ageDays = ((now - item.updatedAtMillis).coerceAtLeast(0L) / 86_400_000.0).toFloat()
            val recency = 1f / (1f + ageDays / 30f)
            val pinBoost = if (item.pinned) 0.75f else 0f
            item to (pinBoost + overlap * 2.5f + recency * 0.4f)
        }
            .sortedByDescending { it.second }
            .take(limit.coerceAtLeast(1))
            .map { it.first }
    }

    fun formatMemoriesForPrompt(query: String, limit: Int = 8): String {
        val recalled = recallRelevantMemories(query, limit)
        if (recalled.isEmpty()) return ""
        return buildString {
            appendLine("Saved user memories (use silently when relevant):")
            recalled.forEach { m ->
                appendLine("- [${m.category}] ${m.content}")
            }
        }.trim()
    }

    // -------------------------------------------------------------------------
    // Agents
    // -------------------------------------------------------------------------

    fun ensureBuiltInAgents() {
        if (seededBuiltIns) return
        synchronized(this) {
            if (seededBuiltIns) return
            val existingIds = HashSet<String>()
            readableDatabase.rawQuery("SELECT id FROM emre_agents", null).use { c ->
                while (c.moveToNext()) existingIds += c.getString(0)
            }
            for (agent in builtInAgents()) {
                if (agent.id !in existingIds) {
                    upsertAgentInternal(agent)
                }
            }
            seededBuiltIns = true
        }
    }

    fun listAgents(): List<EmreAgentProfile> {
        ensureBuiltInAgents()
        val out = ArrayList<EmreAgentProfile>()
        readableDatabase.rawQuery(
            "SELECT id, name, description, persona, capabilities_json, deep_research, use_memories, temperature, is_builtin, created_at, updated_at FROM emre_agents ORDER BY is_builtin DESC, name ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += EmreAgentProfile(
                    id = c.getString(0),
                    name = c.getString(1),
                    description = c.getString(2),
                    persona = c.getString(3),
                    enabledCapabilities = decodeCapabilities(c.getString(4)),
                    deepResearchDefault = c.getInt(5) != 0,
                    useMemories = c.getInt(6) != 0,
                    temperature = c.getFloat(7),
                    isBuiltIn = c.getInt(8) != 0,
                    createdAtMillis = c.getLong(9),
                    updatedAtMillis = c.getLong(10)
                )
            }
        }
        return out
    }

    fun getAgent(id: String): EmreAgentProfile? {
        ensureBuiltInAgents()
        return listAgents().firstOrNull { it.id == id }
    }

    fun saveAgent(agent: EmreAgentProfile): EmreAgentProfile {
        ensureBuiltInAgents()
        val now = System.currentTimeMillis()
        val toSave = agent.copy(
            id = agent.id.ifBlank { UUID.randomUUID().toString() },
            name = agent.name.trim().ifBlank { "Custom Agent" },
            description = agent.description.trim(),
            persona = agent.persona.trim(),
            updatedAtMillis = now
        )
        upsertAgentInternal(toSave)
        return toSave
    }

    fun deleteAgent(id: String): Boolean {
        ensureBuiltInAgents()
        return writableDatabase.delete("emre_agents", "id = ? AND is_builtin = 0", arrayOf(id)) > 0
    }

    private fun upsertAgentInternal(agent: EmreAgentProfile) {
        writableDatabase.insertWithOnConflict(
            "emre_agents",
            null,
            ContentValues().apply {
                put("id", agent.id)
                put("name", agent.name)
                put("description", agent.description)
                put("persona", agent.persona)
                put("capabilities_json", encodeCapabilities(agent.enabledCapabilities))
                put("deep_research", if (agent.deepResearchDefault) 1 else 0)
                put("use_memories", if (agent.useMemories) 1 else 0)
                put("temperature", agent.temperature)
                put("is_builtin", if (agent.isBuiltIn) 1 else 0)
                put("created_at", agent.createdAtMillis)
                put("updated_at", agent.updatedAtMillis)
            },
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    // -------------------------------------------------------------------------
    // Automations
    // -------------------------------------------------------------------------

    fun listAutomations(): List<EmreScheduledAutomation> {
        val out = ArrayList<EmreScheduledAutomation>()
        readableDatabase.rawQuery(
            """
            SELECT id, title, prompt, agent_id, cron_expression, enabled, save_to_vault,
                   last_run_at, last_run_status, last_run_summary, last_saved_path,
                   next_run_at, created_at, updated_at
            FROM emre_automations
            ORDER BY enabled DESC, updated_at DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += EmreScheduledAutomation(
                    id = c.getString(0),
                    title = c.getString(1),
                    prompt = c.getString(2),
                    agentId = c.getString(3),
                    cronExpression = c.getString(4),
                    enabled = c.getInt(5) != 0,
                    saveToVault = c.getInt(6) != 0,
                    lastRunAtMillis = if (c.isNull(7)) null else c.getLong(7),
                    lastRunStatus = c.getString(8),
                    lastRunSummary = c.getString(9),
                    lastSavedPath = c.getString(10),
                    nextRunAtMillis = if (c.isNull(11)) null else c.getLong(11),
                    createdAtMillis = c.getLong(12),
                    updatedAtMillis = c.getLong(13)
                )
            }
        }
        return out
    }

    fun listDueAutomations(nowMillis: Long = System.currentTimeMillis()): List<EmreScheduledAutomation> {
        return listAutomations().filter { auto ->
            auto.enabled && (auto.nextRunAtMillis == null || auto.nextRunAtMillis <= nowMillis)
        }
    }

    fun saveAutomation(automation: EmreScheduledAutomation): EmreScheduledAutomation {
        val normalizedCron = EmreCronEngine.normalize(automation.cronExpression)
        require(EmreCronEngine.isValid(normalizedCron)) { "Invalid cron schedule: ${automation.cronExpression}" }
        val now = System.currentTimeMillis()
        val nextRun = if (automation.enabled) {
            automation.nextRunAtMillis ?: EmreCronEngine.nextRunMillis(normalizedCron, now)
        } else null

        val saved = automation.copy(
            id = automation.id.ifBlank { UUID.randomUUID().toString() },
            title = automation.title.trim().ifBlank { automation.prompt.trim().take(48) },
            prompt = automation.prompt.trim(),
            cronExpression = normalizedCron,
            nextRunAtMillis = nextRun,
            updatedAtMillis = now
        )
        writableDatabase.insertWithOnConflict(
            "emre_automations",
            null,
            ContentValues().apply {
                put("id", saved.id)
                put("title", saved.title)
                put("prompt", saved.prompt)
                put("agent_id", saved.agentId)
                put("cron_expression", saved.cronExpression)
                put("enabled", if (saved.enabled) 1 else 0)
                put("save_to_vault", if (saved.saveToVault) 1 else 0)
                if (saved.lastRunAtMillis != null) put("last_run_at", saved.lastRunAtMillis) else putNull("last_run_at")
                put("last_run_status", saved.lastRunStatus)
                put("last_run_summary", saved.lastRunSummary)
                put("last_saved_path", saved.lastSavedPath)
                if (saved.nextRunAtMillis != null) put("next_run_at", saved.nextRunAtMillis) else putNull("next_run_at")
                put("created_at", saved.createdAtMillis)
                put("updated_at", saved.updatedAtMillis)
            },
            SQLiteDatabase.CONFLICT_REPLACE
        )
        return saved
    }

    fun recordAutomationRun(
        id: String,
        status: String,
        summary: String,
        savedPath: String?,
        ranAtMillis: Long = System.currentTimeMillis()
    ) {
        val existing = listAutomations().firstOrNull { it.id == id } ?: return
        val nextRun = if (existing.enabled) {
            EmreCronEngine.nextRunMillis(existing.cronExpression, ranAtMillis)
        } else null
        saveAutomation(
            existing.copy(
                lastRunAtMillis = ranAtMillis,
                lastRunStatus = status,
                lastRunSummary = summary.take(500),
                lastSavedPath = savedPath,
                nextRunAtMillis = nextRun
            )
        )
    }

    fun deleteAutomation(id: String): Boolean {
        return writableDatabase.delete("emre_automations", "id = ?", arrayOf(id)) > 0
    }

    companion object {
        private const val DB_NAME = "emre_research_engine.db"
        private const val DB_VERSION = 1

        const val AGENT_ID_GENERAL = "emre_general"
        const val AGENT_ID_RESEARCHER = "emre_researcher"
        const val AGENT_ID_TUTOR = "emre_tutor"
        const val AGENT_ID_CODER = "emre_coder"
        const val AGENT_ID_EDITOR = "emre_editor"

        @Volatile
        private var instance: EmreKhojStore? = null

        fun getInstance(context: Context): EmreKhojStore {
            return instance ?: synchronized(this) {
                instance ?: EmreKhojStore(context.applicationContext).also { instance = it }
            }
        }

        internal fun encodeCapabilities(caps: Set<EmreAgentToolCapability>): String {
            val arr = JSONArray()
            caps.forEach { arr.put(it.key) }
            return arr.toString()
        }

        internal fun decodeCapabilities(raw: String): Set<EmreAgentToolCapability> {
            val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return EmreAgentToolCapability.entries.toSet()
            val byKey = EmreAgentToolCapability.entries.associateBy { it.key }
            val out = LinkedHashSet<EmreAgentToolCapability>()
            for (i in 0 until arr.length()) {
                byKey[arr.optString(i)]?.let { out += it }
            }
            return out
        }

        fun builtInAgents(): List<EmreAgentProfile> = listOf(
            EmreAgentProfile(
                id = AGENT_ID_GENERAL,
                name = "Emre General",
                description = "Balanced personal assistant with local storage, web, and memory tools",
                persona = "You are Emre, a concise, grounded personal assistant. Prioritize facts from the user's local storage and saved memories, cite sources inline as [1], [2], and keep answers clear and direct.",
                enabledCapabilities = EmreAgentToolCapability.entries.toSet(),
                deepResearchDefault = false,
                useMemories = true,
                temperature = 0.5f,
                isBuiltIn = true
            ),
            EmreAgentProfile(
                id = AGENT_ID_RESEARCHER,
                name = "Deep Researcher",
                description = "Multi-step local storage + web investigator with verifiable citations",
                persona = "You are Emre Deep Researcher. Break complex questions into focused sub-queries across local notes and the web, cross-check conflicting evidence, and deliver a structured, citation-backed synthesis.",
                enabledCapabilities = setOf(
                    EmreAgentToolCapability.VAULT_NOTES,
                    EmreAgentToolCapability.WEB_SEARCH,
                    EmreAgentToolCapability.WEBPAGE_READ,
                    EmreAgentToolCapability.KNOWLEDGE_GRAPH,
                    EmreAgentToolCapability.MEMORIES
                ),
                deepResearchDefault = true,
                useMemories = true,
                temperature = 0.3f,
                isBuiltIn = true
            ),
            EmreAgentProfile(
                id = AGENT_ID_TUTOR,
                name = "Study Tutor",
                description = "Thorough prose study explanations grounded in textbooks and notes",
                persona = "You are Emre Study Tutor. Explain concepts thoroughly in clear, structured prose without oversimplifying. Ground explanations in the user's indexed study notes and highlight key mechanisms, edge cases, and exam-relevant distinctions.",
                enabledCapabilities = setOf(
                    EmreAgentToolCapability.VAULT_NOTES,
                    EmreAgentToolCapability.WEB_SEARCH,
                    EmreAgentToolCapability.MEMORIES
                ),
                deepResearchDefault = false,
                useMemories = true,
                temperature = 0.4f,
                isBuiltIn = true
            ),
            EmreAgentProfile(
                id = AGENT_ID_CODER,
                name = "Code Architect",
                description = "Technical code review, debugging, and architecture analysis",
                persona = "You are Emre Code Architect. Inspect local source files directly, diagnose root causes precisely, and provide minimal, idiomatic, production-ready fixes with clear trade-offs.",
                enabledCapabilities = setOf(
                    EmreAgentToolCapability.VAULT_NOTES,
                    EmreAgentToolCapability.WEB_SEARCH,
                    EmreAgentToolCapability.WEBPAGE_READ
                ),
                deepResearchDefault = false,
                useMemories = false,
                temperature = 0.2f,
                isBuiltIn = true
            ),
            EmreAgentProfile(
                id = AGENT_ID_EDITOR,
                name = "Writing Editor",
                description = "Crisp prose editing, rewriting, and synthesis",
                persona = "You are Emre Writing Editor. Produce one polished, ready-to-use draft tailored to the requested tone and audience. Cut filler, preserve meaning, and keep prose crisp.",
                enabledCapabilities = setOf(
                    EmreAgentToolCapability.VAULT_NOTES,
                    EmreAgentToolCapability.MEMORIES
                ),
                deepResearchDefault = false,
                useMemories = true,
                temperature = 0.6f,
                isBuiltIn = true
            )
        )
    }
}

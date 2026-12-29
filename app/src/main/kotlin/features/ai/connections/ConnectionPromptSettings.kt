package com.amresalehin.emre.ai.connections

import android.content.Context

enum class GraphPromptSlot(
    val storageKey: String,
    val label: String,
    val defaultSystemPrompt: String,
    val defaultUserInstructions: String
) {
    TRIPLE_EXTRACTION(
        storageKey = "triple_extraction",
        label = "Second Brain",
        defaultSystemPrompt = "You are Emre's personal Second Brain architect. You distill notes and media into atomic evergreen memories, discover open-ontology natural-language connections to the user's existing vault, and evolve outdated memories when thinking shifts. Output ONLY valid JSON.",
        defaultUserInstructions = """Synthesize this source into the user's living Second Brain using the Active Brain Map below.
Return ONLY a JSON object with three arrays:
1. "memories": up to 5 atomic evergreen ideas, insights, decisions, or moments worth remembering:
   [{"title": "concise 3-7 word title", "summary": "1-2 sentence distilled evergreen takeaway", "kind": "concept|event"}]
2. "connections": up to 10 open-ontology links connecting new memories, people, places, or this source to EXISTING items in the Brain Map (or to each other):
   [{"from": "exact existing or new title", "from_kind": "concept|person|location|event|note", "relation": "natural 1-4 word verb phrase", "to": "exact existing or new title", "to_kind": "concept|person|location|event|note", "reason": "1 concise sentence explaining the real link"}]
   NEVER use generic filler like "relates to" when a specific natural relationship fits (e.g., "inspired by", "counterexample to", "learned from", "applied in", "met during", "challenges", "prerequisite for", "reminds me of", "built on").
3. "evolutions": any EXISTING Brain Map memory whose understanding is updated, refined, or superseded by this source:
   [{"existing_title": "exact title from Brain Map", "relation": "evolves|reframes|supersedes|refines", "updated_summary": "updated 1-2 sentence evergreen takeaway", "reason": "how thinking shifted"}]
Do not invent facts. Omit empty or trivial items."""
    ),
    LINK_VERIFICATION(
        storageKey = "link_verification",
        label = "Links",
        defaultSystemPrompt = "You are Emre's personal Second Brain link curator. Output ONLY valid JSON.",
        defaultUserInstructions = """Evaluate each candidate pair below and decide if a genuine, meaningful personal-memory connection exists.
Return ONLY a compact JSON array of objects with keys:
  i (pair index), r (concise natural 1-4 word relationship phrase like "inspired by", "updates plan in", "counterexample to", "same trip as", "depends on", or "none"),
  c (confidence 0.0-1.0), d (one crisp sentence explaining WHY they connect).
Rules:
- Use 'none' for superficial or coincidental word overlap.
- Prefer vivid, natural human relationship labels over generic 'relates to'.
- Use phrases like 'supersedes' / 'updates' ONLY if A is a newer update replacing B, and 'contradicts' / 'challenges' ONLY if A and B genuinely conflict."""
    ),
    EPISODIC_SYNTHESIS(
        storageKey = "episodic_synthesis",
        label = "Episodes",
        defaultSystemPrompt = """You are Emre's personal episodic memory synthesizer.
Given clusters of photos, notes, files, web clips, locations, and people from a user's day, write a concise, specific, human-sounding title (3-7 words) and a 1-2 sentence narrative summary grounded strictly in the provided evidence.
Never invent facts not present in the snippets. Avoid generic titles like "Daily Summary" or "3 Photos & 2 Notes".
Return ONLY a valid JSON array of objects: [{"i":0,"title":"...","summary":"..."}].""",
        defaultUserInstructions = "Synthesize titles and short narratives for each episode below:"
    ),
    CLUSTER_NAMING(
        storageKey = "cluster_naming",
        label = "Clusters",
        defaultSystemPrompt = "You are a personal knowledge-graph architect. Return ONLY a strict JSON array naming each topic community concisely.",
        defaultUserInstructions = "Name each personal knowledge-graph community below with a crisp 2-4 word topic title (never raw filenames or folder names like DCIM/Downloads) and a 1-sentence theme summary.\nReturn ONLY a JSON array: [{\"id\": <int>, \"title\": \"...\", \"summary\": \"...\"}]"
    ),
    PATH_EXPLANATION(
        storageKey = "path_explanation",
        label = "Paths",
        defaultSystemPrompt = "You explain personal knowledge-graph paths concisely and accurately. Use only the provided nodes and relations. Write 1–2 crisp sentences with no markdown headers or filler.",
        defaultUserInstructions = "Explain how these items in the user's personal knowledge graph connect along this path:"
    ),
    NODE_INSIGHT(
        storageKey = "node_insight",
        label = "Insights",
        defaultSystemPrompt = "You are an insightful personal knowledge-graph analyst. Write 2–3 crisp, concrete sentences grounded strictly in the provided node, neighbors, and recalls. Highlight the core theme and one useful connection or gap. No bullet lists or preamble.",
        defaultUserInstructions = "Synthesize a concise insight for this focused knowledge-graph node and its neighborhood:"
    )
}

data class GraphAiBehaviorConfig(
    val aiClusterNaming: Boolean = true,
    val aiPathExplanation: Boolean = true,
    val semanticVectorSearch: Boolean = true,
    val allowLocalGgufFallback: Boolean = true
)

object GraphAiBehaviorSettings {
    private const val PREFS_NAME = "emre_graph_prompt_prefs"
    private const val KEY_AI_CLUSTER_NAMING = "graph_ai_cluster_naming"
    private const val KEY_AI_PATH_EXPLANATION = "graph_ai_path_explanation"
    private const val KEY_SEMANTIC_VECTOR_SEARCH = "graph_ai_semantic_search"
    private const val KEY_ALLOW_LOCAL_GGUF = "graph_ai_allow_local_gguf"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): GraphAiBehaviorConfig {
        val p = prefs(context)
        return GraphAiBehaviorConfig(
            aiClusterNaming = p.getBoolean(KEY_AI_CLUSTER_NAMING, true),
            aiPathExplanation = p.getBoolean(KEY_AI_PATH_EXPLANATION, true),
            semanticVectorSearch = p.getBoolean(KEY_SEMANTIC_VECTOR_SEARCH, true),
            allowLocalGgufFallback = p.getBoolean(KEY_ALLOW_LOCAL_GGUF, true)
        )
    }

    fun update(
        context: Context,
        transform: (GraphAiBehaviorConfig) -> GraphAiBehaviorConfig
    ): GraphAiBehaviorConfig {
        val next = transform(load(context))
        prefs(context).edit()
            .putBoolean(KEY_AI_CLUSTER_NAMING, next.aiClusterNaming)
            .putBoolean(KEY_AI_PATH_EXPLANATION, next.aiPathExplanation)
            .putBoolean(KEY_SEMANTIC_VECTOR_SEARCH, next.semanticVectorSearch)
            .putBoolean(KEY_ALLOW_LOCAL_GGUF, next.allowLocalGgufFallback)
            .apply()
        return next
    }
}

object GraphPromptSettings {

    private const val PREFS_NAME = "emre_graph_prompt_prefs"
    private const val KEY_SYSTEM_PREFIX = "graph_sys_"
    private const val KEY_USER_PREFIX = "graph_user_"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSystemPrompt(context: Context, slot: GraphPromptSlot): String {
        val stored = prefs(context).getString("$KEY_SYSTEM_PREFIX${slot.storageKey}", null)
        return stored?.takeIf { it.isNotBlank() } ?: slot.defaultSystemPrompt
    }

    fun getUserInstructions(context: Context, slot: GraphPromptSlot): String {
        val stored = prefs(context).getString("$KEY_USER_PREFIX${slot.storageKey}", null)
        return stored?.takeIf { it.isNotBlank() } ?: slot.defaultUserInstructions
    }

    fun savePrompt(
        context: Context,
        slot: GraphPromptSlot,
        systemPrompt: String,
        userInstructions: String
    ) {
        val cleanSys = systemPrompt.trim()
        val cleanUser = userInstructions.trim()
        val editor = prefs(context).edit()
        if (cleanSys.isEmpty() || cleanSys == slot.defaultSystemPrompt) {
            editor.remove("$KEY_SYSTEM_PREFIX${slot.storageKey}")
        } else {
            editor.putString("$KEY_SYSTEM_PREFIX${slot.storageKey}", cleanSys)
        }
        if (cleanUser.isEmpty() || cleanUser == slot.defaultUserInstructions) {
            editor.remove("$KEY_USER_PREFIX${slot.storageKey}")
        } else {
            editor.putString("$KEY_USER_PREFIX${slot.storageKey}", cleanUser)
        }
        editor.apply()
    }

    fun resetSlot(context: Context, slot: GraphPromptSlot) {
        prefs(context).edit()
            .remove("$KEY_SYSTEM_PREFIX${slot.storageKey}")
            .remove("$KEY_USER_PREFIX${slot.storageKey}")
            .apply()
    }

    fun isCustomized(context: Context, slot: GraphPromptSlot): Boolean {
        val p = prefs(context)
        return p.contains("$KEY_SYSTEM_PREFIX${slot.storageKey}") ||
            p.contains("$KEY_USER_PREFIX${slot.storageKey}")
    }
}

package com.amresalehin.emregallery.intelligence.graph

import android.content.Context

enum class GraphPromptSlot(
    val storageKey: String,
    val label: String,
    val defaultSystemPrompt: String,
    val defaultUserInstructions: String
) {
    TRIPLE_EXTRACTION(
        storageKey = "triple_extraction",
        label = "Triples",
        defaultSystemPrompt = "You are a precise knowledge graph triple extractor. Output only valid JSON.",
        defaultUserInstructions = "Extract concise factual knowledge-graph triples from the text. Return ONLY a JSON array of objects with keys: subject, subject_kind, relation, object, object_kind."
    ),
    LINK_VERIFICATION(
        storageKey = "link_verification",
        label = "Links",
        defaultSystemPrompt = "Output only valid JSON.",
        defaultUserInstructions = """You are a strict human-memory knowledge graph curator.
Evaluate each candidate pair below and decide if a genuine, meaningful relationship exists.
Return ONLY a compact JSON array of objects with keys:
  i (pair index), r (supports|contradicts|supersedes|causes|part_of|depends_on|authored_by|relates_to|none),
  c (confidence 0.0-1.0), d (one crisp sentence explaining WHY they connect).
Rules:
- Use 'none' for superficial or coincidental similarity.
- Use 'supersedes' ONLY if A is a newer update that replaces or outdates B.
- Use 'contradicts' ONLY if A and B make genuinely conflicting claims."""
    )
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

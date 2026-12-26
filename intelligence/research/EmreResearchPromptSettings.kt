package com.amresalehin.emregallery.intelligence.research

import android.content.Context

enum class EmreResearchPromptSlot(
    val storageKey: String,
    val label: String,
    val defaultSystemPrompt: String,
    val defaultUserInstructions: String
) {
    QUERY_PLANNER(
        storageKey = "query_planner",
        label = "Planner",
        defaultSystemPrompt = "You are a research query planner. Return valid JSON only.",
        defaultUserInstructions = "Break this research question into 2 to 4 concise, non-overlapping search queries.\nReturn ONLY a JSON object: {\"queries\":[{\"source\":\"vault\"|\"web\",\"query\":\"...\"}]}"
    ),
    GAP_ANALYZER(
        storageKey = "gap_analyzer",
        label = "Gaps",
        defaultSystemPrompt = "You are a research gap analyzer. Return valid JSON only.",
        defaultUserInstructions = "If enough evidence exists, return {\"queries\":[]}. Otherwise return 1 to 2 follow-up queries in JSON: {\"queries\":[{\"source\":\"vault\"|\"web\",\"query\":\"...\"}]}"
    ),
    SYNTHESIS(
        storageKey = "synthesis",
        label = "Synthesis",
        defaultSystemPrompt = "Cite evidence inline as [1], [2], etc. matching the numbered sources provided. Never fabricate citations.",
        defaultUserInstructions = "Answer the research question using the retrieved evidence. If no local or web sources matched, note that clearly."
    ),
    MERMAID_DIAGRAM(
        storageKey = "mermaid_diagram",
        label = "Mermaid",
        defaultSystemPrompt = "You are a Mermaid.js diagram architect. Output valid Mermaid syntax only.",
        defaultUserInstructions = "Generate a clean, valid Mermaid.js diagram. Quote node labels containing parentheses, brackets, or colons. Return ONLY the Mermaid code inside a ```mermaid fence."
    ),
    EXCALIDRAW_DIAGRAM(
        storageKey = "excalidraw_diagram",
        label = "Excalidraw",
        defaultSystemPrompt = "You are a diagram layout planner. Return valid JSON only.",
        defaultUserInstructions = "Decompose this diagram into nodes and directed edges for an Excalidraw canvas.\nReturn ONLY JSON: {\"nodes\":[{\"id\":\"n1\",\"label\":\"...\"}],\"edges\":[{\"from\":\"n1\",\"to\":\"n2\"}]}"
    )
}

object EmreResearchPromptSettings {

    private const val PREFS_NAME = "emre_research_prompt_prefs"
    private const val KEY_SYSTEM_PREFIX = "research_sys_"
    private const val KEY_USER_PREFIX = "research_user_"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSystemPrompt(context: Context, slot: EmreResearchPromptSlot): String {
        val stored = prefs(context).getString("$KEY_SYSTEM_PREFIX${slot.storageKey}", null)
        return stored?.takeIf { it.isNotBlank() } ?: slot.defaultSystemPrompt
    }

    fun getUserInstructions(context: Context, slot: EmreResearchPromptSlot): String {
        val stored = prefs(context).getString("$KEY_USER_PREFIX${slot.storageKey}", null)
        return stored?.takeIf { it.isNotBlank() } ?: slot.defaultUserInstructions
    }

    fun savePrompt(
        context: Context,
        slot: EmreResearchPromptSlot,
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

    fun resetSlot(context: Context, slot: EmreResearchPromptSlot) {
        prefs(context).edit()
            .remove("$KEY_SYSTEM_PREFIX${slot.storageKey}")
            .remove("$KEY_USER_PREFIX${slot.storageKey}")
            .apply()
    }

    fun isCustomized(context: Context, slot: EmreResearchPromptSlot): Boolean {
        val p = prefs(context)
        return p.contains("$KEY_SYSTEM_PREFIX${slot.storageKey}") ||
            p.contains("$KEY_USER_PREFIX${slot.storageKey}")
    }
}

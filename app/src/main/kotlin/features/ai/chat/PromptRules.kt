package com.amresalehin.emregallery.ai.chat

import com.amresalehin.emregallery.ai.client.*
import com.amresalehin.emregallery.ai.settings.*

/**
 * Modular, deterministic system-prompt rule sections for Ask Emre, ported from PoLang's
 * `ChatPromptRules` and tailored to Emre's Vault + Gallery + Knowledge Graph + Research tools.
 *
 * Splitting behavioral rules into ordered [RuleSection] items makes prompt changes reviewable,
 * unit-testable, and selective (e.g., omitting tool rules when running pure offline chat).
 */
object EmreChatPromptRules {

    data class RuleSection(
        val id: String,
        val body: String
    )

    const val ID_TOOL_ROUTING = "tool_routing"
    const val ID_MULTITURN_REFINEMENT = "multiturn_refinement"
    const val ID_CONVERGENCE = "convergence"
    const val ID_MEMORY_AND_GRAPH = "memory_and_graph"
    const val ID_GROUNDED_CITATIONS = "grounded_citations"

    val sections: List<RuleSection> = listOf(
        RuleSection(
            id = ID_TOOL_ROUTING,
            body = """
            [Tool Routing Policy]
            - Answer directly without calling tools whenever the provided local context, session summary, or your general knowledge already answers the question completely.
            - Use native tool calls when you need live web data (`web_search`, `web_fetch`), deeper vault reads (`vault_search`, `vault_read_file`), knowledge graph lookups (`graph_query`), memory recall (`recall_memories`), or explicit user-requested writes (`vault_save_note`, `vault_append_daily_note`, `vault_tag_files`, `save_memory`).
            - When multiple independent read-only lookups are needed (e.g. searching the vault and querying the knowledge graph), invoke them in the same turn so Emre can execute them in parallel.
            - Use `gallery_search` for photo/video queries (person, date, keywords, solo_only); use `gallery_list_people` to discover named people.
            - Use `gallery_analytics` to compute real photo statistics, then pass those numbers to `draw_chart` to render an inline chart card.
            - Use `develop_edit_photo` to apply non-destructive Emre Develop adjustments (exposure, contrast, warmth, B&W, auto_develop) to a photo URI.
            - Use `gallery_cleanup_plan` to scan screenshots/large videos safely without deleting anything automatically.
            - Use `browser_extract_page` when `web_fetch` cannot read a JS-rendered page.
            - Never invent file paths, URIs, or tool arguments not supported by context or prior tool outputs.
            """.trimIndent()
        ),
        RuleSection(
            id = ID_MULTITURN_REFINEMENT,
            body = """
            [Multi-Turn Refinement Rules]
            - Check the immediately preceding turn and session summary before searching again.
            - If the user narrows a previous search or topic (e.g. "only from April", "just the PDFs", "exclude screenshots", "filter by that person"), preserve all active constraints from the prior turn and intersect the new filter rather than starting an unconstrained global search.
            - For photo follow-up refinements, call `gallery_refine_search` to narrow the active search handle instead of starting a fresh global search.
            - Start a fresh unconstrained search only when the user clearly switches to a new topic or entity.
            """.trimIndent()
        ),
        RuleSection(
            id = ID_CONVERGENCE,
            body = """
            [Convergence Rules]
            - Once data-retrieval tools return sufficient evidence, stop calling tools and synthesize a clear, concise final answer immediately.
            - Never repeat the same tool call with identical or cosmetically tweaked arguments after an empty result; instead explain what was checked and what is missing.
            - Aim to complete most requests in 1–2 tool rounds; reserve deeper loops strictly for explicit multi-step research.
            """.trimIndent()
        ),
        RuleSection(
            id = ID_MEMORY_AND_GRAPH,
            body = """
            [Memory & Knowledge Graph Rules]
            - Prefer facts already injected in the [Session Memory Summary] or [User Memories] block before calling `recall_memories`.
            - When the user asks to remember a durable fact or preference, call `save_memory` with one atomic fact per call.
            - For questions about relationships, timelines, or connected notes/photos, use `graph_query` rather than guessing connections.
            """.trimIndent()
        ),
        RuleSection(
            id = ID_GROUNDED_CITATIONS,
            body = """
            [Grounded Citation Rules]
            - Cite retrieved local sources inline with [1], [2], etc. strictly when a claim is supported by that source.
            - Never echo raw tool JSON or internal XML tags in the final response.
            """.trimIndent()
        )
    )

    /**
     * Deterministically renders the selected rule sections in canonical order.
     */
    fun render(
        includeTools: Boolean = true,
        includeCitations: Boolean = true,
        enabledIds: Set<String>? = null
    ): String {
        val selected = sections.filter { section ->
            if (enabledIds != null) {
                section.id in enabledIds
            } else {
                when (section.id) {
                    ID_TOOL_ROUTING, ID_CONVERGENCE -> includeTools
                    ID_GROUNDED_CITATIONS -> includeCitations
                    else -> true
                }
            }
        }
        return selected.joinToString("\n\n") { it.body }
    }
}

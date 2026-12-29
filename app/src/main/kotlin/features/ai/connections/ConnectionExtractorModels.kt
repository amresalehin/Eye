package com.amresalehin.emre.ai.connections

data class ExtractedTriple(
    val subject: String,
    val subjectKind: GraphNodeKind,
    val relation: GraphRelationType,
    val obj: String,
    val objectKind: GraphNodeKind,
    val description: String = "",
    val predicateLabel: String = ""
)

data class AtomicMemory(
    val title: String,
    val summary: String,
    val kind: GraphNodeKind = GraphNodeKind.CONCEPT
)

data class OpenConnection(
    val source: String,
    val sourceKind: GraphNodeKind = GraphNodeKind.CONCEPT,
    val predicate: String,
    val target: String,
    val targetKind: GraphNodeKind = GraphNodeKind.CONCEPT,
    val reason: String = ""
)

data class MemoryEvolution(
    val existingTitle: String,
    val predicate: String = "evolves",
    val updatedSummary: String,
    val reason: String = ""
)

data class EmergentNode(
    val label: String,
    val type: String = "",
    val summary: String = ""
)

data class EmergentEdge(
    val from: String,
    val relation: String,
    val to: String,
    val reason: String = ""
)

data class EmergentNodeUpdate(
    val label: String,
    val summary: String = "",
    val type: String = ""
)

data class EmergentGraphOps(
    val nodes: List<EmergentNode> = emptyList(),
    val edges: List<EmergentEdge> = emptyList(),
    val updates: List<EmergentNodeUpdate> = emptyList()
) {
    fun isEmpty(): Boolean = nodes.isEmpty() && edges.isEmpty() && updates.isEmpty()
}

data class SecondBrainSynthesis(
    val memories: List<AtomicMemory> = emptyList(),
    val connections: List<OpenConnection> = emptyList(),
    val evolutions: List<MemoryEvolution> = emptyList()
) {
    fun isEmpty(): Boolean = memories.isEmpty() && connections.isEmpty() && evolutions.isEmpty()
}

data class GraphEnrichResult(
    val triplesAdded: Int,
    val usedLlm: Boolean,
    val message: String,
    val shouldMarkEnriched: Boolean = true,
    val llmFailed: Boolean = false
)

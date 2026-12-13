package com.amresalehin.emregallery.ui

import androidx.compose.ui.geometry.Offset
import com.amresalehin.emregallery.knowledge.KnowledgeNode
import com.amresalehin.emregallery.knowledge.KnowledgeNodeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class ConstellationGraphLayoutTest {

    @Test
    fun nearbyNodesAggregateAtOverviewZoom() {
        val nodes = listOf(node("a"), node("b"), node("c"))
        val positions = mapOf(
            "a" to Offset(200f, 200f),
            "b" to Offset(280f, 210f),
            "c" to Offset(420f, 340f)
        )

        val rendered = buildConstellationRenderItems(
            nodes = nodes,
            positions = positions,
            canvasWidth = 500f,
            canvasHeight = 500f,
            scale = 0.5f,
            panOffset = Offset.Zero,
            cellSizePx = 72f
        )

        assertEquals(2, rendered.size)
        assertTrue(rendered.any { it.isCluster && it.members.size == 2 })
        assertEquals(3, rendered.sumOf { it.members.size })
    }

    @Test
    fun nodesSeparateIntoIndividualMarkersAsUserZoomsIn() {
        val nodes = listOf(node("a"), node("b"))
        val positions = mapOf(
            "a" to Offset(200f, 200f),
            "b" to Offset(280f, 200f)
        )

        val rendered = buildConstellationRenderItems(
            nodes = nodes,
            positions = positions,
            canvasWidth = 500f,
            canvasHeight = 500f,
            scale = 2.0f,
            panOffset = Offset.Zero,
            cellSizePx = 72f
        )

        assertEquals(2, rendered.size)
        assertTrue(rendered.none { it.isCluster })
    }

    @Test
    fun collisionRelaxationSeparatesCoincidentNodes() {
        val nodes = listOf(node("a"), node("b"))
        val positions = mapOf(
            "a" to Offset(200f, 200f),
            "b" to Offset(200f, 200f)
        )

        val resolved = resolveConstellationNodeCollisions(
            nodes = nodes,
            positions = positions,
            canvasWidth = 500f,
            canvasHeight = 500f,
            minSeparationPx = 54f
        )

        val distance = hypot(
            resolved.getValue("a").x - resolved.getValue("b").x,
            resolved.getValue("a").y - resolved.getValue("b").y
        )
        assertTrue("Node centers should be separated after layout", distance >= 53f)
    }

    private fun node(id: String) = KnowledgeNode(
        id = id,
        type = KnowledgeNodeType.CONCEPT,
        canonicalKey = id,
        label = id.uppercase()
    )
}

package com.amresalehin.emregallery.ui

import androidx.compose.ui.geometry.Offset
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.knowledge.KnowledgeNode
import com.amresalehin.emregallery.knowledge.KnowledgeNodeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test
    fun clusterThumbnailPicksHighestSalienceMemberWithLiveMedia() {
        val a = node("a")
        val b = node("b")
        val cluster = ConstellationRenderItem(listOf(a, b), Offset(100f, 100f))
        val media = mapOf(
            "content://media/1" to mediaItem(1L, "content://media/1"),
            "content://media/2" to mediaItem(2L, "content://media/2")
        )
        val uris = mapOf(
            "a" to listOf("content://media/1"),
            "b" to listOf("content://media/stale", "content://media/2")
        )

        val thumb = constellationRenderItemThumbnailUri(
            item = cluster,
            nodeMediaUris = uris,
            nodeSalience = mapOf("a" to 0.3f, "b" to 0.9f),
            mediaByUri = media
        )
        assertEquals("content://media/2", thumb)

        val emptyCluster = ConstellationRenderItem(listOf(node("c")), Offset(0f, 0f))
        assertNull(constellationRenderItemThumbnailUri(emptyCluster, uris, emptyMap(), media))
    }

    @Test
    fun drawerSectionsIncludeAllLiveMediaPerNodeWithoutCapping() {
        val a = node("a")
        val b = node("b")
        val allUris = (1..10).map { "content://media/$it" }
        val media = allUris.mapIndexed { idx, uri -> uri to mediaItem(idx.toLong() + 1L, uri) }.toMap()

        val sections = buildConstellationDrawerSections(
            nodes = listOf(a, b),
            nodeMediaUris = mapOf(
                "a" to allUris + listOf("content://media/1", "content://media/deleted"),
                "b" to emptyList()
            ),
            mediaByUri = media
        )

        assertEquals(2, sections.size)
        assertEquals(10, sections[0].entries.size)
        assertEquals(allUris, sections[0].entries.map { it.uri })
        assertTrue(sections[1].entries.isEmpty())
    }

    private fun node(id: String) = KnowledgeNode(
        id = id,
        type = KnowledgeNodeType.CONCEPT,
        canonicalKey = id,
        label = id.uppercase()
    )

    private fun mediaItem(id: Long, uri: String) = MediaItem(
        id = id,
        uri = uri,
        name = "img_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1_700_000_000L + id,
        dateTakenMillis = (1_700_000_000L + id) * 1000L,
        sizeBytes = 1024L,
        width = 1080,
        height = 1080,
        relativePath = "DCIM/Camera/",
        isVideo = false
    )
}

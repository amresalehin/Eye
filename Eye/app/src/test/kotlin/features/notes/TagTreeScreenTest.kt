package com.amresalehin.emregallery.notes

import com.amresalehin.emregallery.core.catalog.MetadataNameNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.amresalehin.emregallery.ai.agent.*

class TagTreeScreenTest {

    @Test
    fun normalizeTagPath_handlesSeparatorsAcronymsAndWhitespace() {
        assertEquals("Travel/Japan/Tokyo", MetadataNameNormalizer.normalizeTagPath("  #travel / japan : tokyo "))
        assertEquals("AI/NYC", MetadataNameNormalizer.normalizeTagPath("ai//nyc/"))
        assertEquals("", MetadataNameNormalizer.normalizeTagPath("  / :  "))
    }

    @Test
    fun tagPathMatches_supportsHierarchyWithoutPrefixCollision() {
        assertTrue(MetadataNameNormalizer.tagPathMatches("Travel/Japan", "travel", includeDescendants = true))
        assertTrue(MetadataNameNormalizer.tagPathMatches("Travel:Japan", "Travel/Japan", includeDescendants = false))
        assertFalse(MetadataNameNormalizer.tagPathMatches("Travel/Japan", "Travel", includeDescendants = false))
        assertFalse(MetadataNameNormalizer.tagPathMatches("Traveling", "Travel", includeDescendants = true))
    }

    @Test
    fun remapTagPathForRename_updatesBranchAndDescendantsOnly() {
        assertEquals("Vacations", MetadataNameNormalizer.remapTagPathForRename("Travel", "Travel", "Vacations"))
        assertEquals("Vacations/Japan/Tokyo", MetadataNameNormalizer.remapTagPathForRename("Travel/Japan/Tokyo", "Travel", "Vacations"))
        assertEquals("Trips/Asia/Japan", MetadataNameNormalizer.remapTagPathForRename("Travel:Japan", "Travel/Japan", "Trips/Asia/Japan"))
        assertNull(MetadataNameNormalizer.remapTagPathForRename("Traveling", "Travel", "Vacations"))
    }

    @Test
    fun buildTagTree_aggregatesCountsTimestampsAndAiFlags() {
        val custom = mapOf(
            "u1" to setOf("Travel/Japan"),
            "u2" to setOf("Travel/Italy")
        )
        val ai = mapOf(
            "u2" to setOf("Travel/Italy", "Sunset"),
            "u3" to setOf("Sunset")
        )
        val timestamps = mapOf("u1" to 1000L, "u2" to 5000L, "u3" to 3000L)

        val roots = buildTagTree(
            customTagsMap = custom,
            aiTagsMap = ai,
            validMediaUris = setOf("u1", "u2", "u3"),
            mediaTimestampsByUri = timestamps,
            sortOrder = "name_asc"
        )

        assertEquals(listOf("Sunset", "Travel"), roots.map { it.name })

        val sunset = roots[0]
        assertTrue(sunset.isAiTag)
        assertFalse(sunset.hasCustomTag)
        assertEquals(2, sunset.totalMediaCount)
        assertEquals(5000L, sunset.latestTimestampMillis)
        assertEquals("u2", sunset.previewUri)

        val travel = roots[1]
        assertFalse(travel.isAiTag)
        assertTrue(travel.hasCustomTag)
        assertTrue(travel.hasAiTag)
        assertEquals(2, travel.totalMediaCount)
        assertEquals(5000L, travel.latestTimestampMillis)
        assertEquals("u2", travel.previewUri)
        assertEquals(listOf("Italy", "Japan"), travel.children.map { it.name })
    }

    @Test
    fun sortTagTreeNodes_sortsRootsAndChildrenRecursively() {
        val custom = mapOf(
            "u1" to setOf("Travel/Alpha"),
            "u2" to setOf("Travel/Zeta"),
            "u3" to setOf("Travel/Zeta"),
            "u4" to setOf("Food")
        )
        val timestamps = mapOf("u1" to 9000L, "u2" to 1000L, "u3" to 2000L, "u4" to 8000L)
        val base = buildTagTree(customTagsMap = custom, mediaTimestampsByUri = timestamps)

        assertEquals(listOf("Travel", "Food"), sortTagTreeNodes(base, "most_items").map { it.name })
        assertEquals(listOf("Zeta", "Alpha"), sortTagTreeNodes(base, "most_items").first().children.map { it.name })

        assertEquals(listOf("Food", "Travel"), sortTagTreeNodes(base, "fewest_items").map { it.name })
        assertEquals(listOf("Alpha", "Zeta"), sortTagTreeNodes(base, "name_asc").last().children.map { it.name })
        assertEquals(listOf("Travel", "Food"), sortTagTreeNodes(base, "name_desc").map { it.name })
        assertEquals(listOf("Travel", "Food"), sortTagTreeNodes(base, "newest").map { it.name })
        assertEquals(listOf("Alpha", "Zeta"), sortTagTreeNodes(base, "newest").first().children.map { it.name })
        assertEquals(listOf("Food", "Travel"), sortTagTreeNodes(base, "oldest").map { it.name })
    }

    @Test
    fun groupTagTreeInDisplayOrder_preservesSortOrderByInitial() {
        val custom = mapOf(
            "u1" to setOf("Zebra"),
            "u2" to setOf("Zebra"),
            "u3" to setOf("Apple"),
            "u4" to setOf("Apricot")
        )
        val roots = buildTagTree(customTagsMap = custom, sortOrder = "most_items")
        val grouped = groupTagTreeInDisplayOrder(roots, "initial")

        assertEquals(listOf("Z", "A"), grouped.map { it.first })
        assertEquals(listOf("Zebra"), grouped[0].second.map { it.name })
        assertEquals(listOf("Apple", "Apricot"), grouped[1].second.map { it.name })
    }
}

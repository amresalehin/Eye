package com.amresalehin.emregallery.gallery.albums

import com.amresalehin.emregallery.core.catalog.CustomAlbum
import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumCatalogSortingTest {

    private fun album(id: String, name: String, parentPath: String = "") =
        CustomAlbum(id = id, name = name, parentPath = parentPath, mediaUris = emptySet())

    @Test
    fun albumNameAscendingSortsByNameAcrossDifferentParentPaths() {
        val albums = listOf(
            album("z", "Zebra", "A folder"),
            album("a", "Apple", "Z folder"),
            album("b", "Berry", "M folder")
        )

        val sorted = sortAlbumCatalogItems(albums, "name_asc", emptyMap(), emptyMap())

        assertEquals(listOf("Apple", "Berry", "Zebra"), sorted.map { it.name })
    }

    @Test
    fun albumNameDescendingSortsByNameAcrossDifferentParentPaths() {
        val albums = listOf(
            album("a", "Apple", "Z folder"),
            album("z", "Zebra", "A folder"),
            album("b", "Berry", "M folder")
        )

        val sorted = sortAlbumCatalogItems(albums, "name_desc", emptyMap(), emptyMap())

        assertEquals(listOf("Zebra", "Berry", "Apple"), sorted.map { it.name })
    }

    @Test
    fun initialGroupsFollowAscendingAlbumNameOrder() {
        val albums = listOf(
            album("a", "Apple"),
            album("b", "Berry"),
            album("z", "Zebra"),
            album("a2", "Apricot")
        )

        val groups = groupAlbumsInDisplayOrder(albums, "initial", emptyMap())

        assertEquals(listOf("A", "B", "Z"), groups.map { it.first })
        assertEquals(listOf("Apple", "Apricot"), groups.first().second.map { it.name })
    }

    @Test
    fun initialGroupsFollowDescendingAlbumNameOrder() {
        val albums = listOf(
            album("z", "Zebra"),
            album("b", "Berry"),
            album("a", "Apple"),
            album("a2", "Apricot")
        )

        val groups = groupAlbumsInDisplayOrder(albums, "initial", emptyMap())

        assertEquals(listOf("Z", "B", "A"), groups.map { it.first })
        assertEquals(listOf("Apple", "Apricot"), groups.last().second.map { it.name })
    }

    @Test
    fun parentFolderGroupsFollowFirstAlbumInGlobalSortOrder() {
        val albums = listOf(
            album("a", "Apple", "Z folder"),
            album("b", "Berry", "A folder"),
            album("c", "Cherry", "Z folder")
        )

        val groups = groupAlbumsInDisplayOrder(albums, "folder", emptyMap())

        assertEquals(listOf("Z folder", "A folder"), groups.map { it.first })
        assertEquals(listOf("Apple", "Cherry"), groups.first().second.map { it.name })
    }
}

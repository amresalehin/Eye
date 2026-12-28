package com.amresalehin.emregallery.core.preferences

import com.amresalehin.emregallery.core.catalog.CustomAlbum
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomAlbumOperationsTest {

    @Test
    fun duplicatePathCheckIsCaseInsensitiveAndScopedToParent() {
        val albums = listOf(
            CustomAlbum(id = "a1", name = "Trips", parentPath = ""),
            CustomAlbum(id = "a2", name = "Paris", parentPath = "Trips")
        )

        assertTrue(hasDuplicateCustomAlbumPath(albums, "trips", ""))
        assertTrue(hasDuplicateCustomAlbumPath(albums, "PARIS", "Trips"))
        assertFalse(hasDuplicateCustomAlbumPath(albums, "Paris", ""))
        assertFalse(hasDuplicateCustomAlbumPath(albums, "Trips", "", excludingAlbumId = "a1"))
        assertFalse(hasDuplicateCustomAlbumPath(albums, "   ", ""))
    }

    @Test
    fun renameCustomAlbumCascadesToNestedChildrenAndGrandchildren() {
        val albums = listOf(
            CustomAlbum(id = "root", name = "Travel", parentPath = ""),
            CustomAlbum(id = "child", name = "Europe", parentPath = "Travel"),
            CustomAlbum(id = "grand", name = "Rome", parentPath = "Travel / Europe"),
            CustomAlbum(id = "other", name = "Family", parentPath = "")
        )

        val renamed = renameCustomAlbumInList(albums, "root", "Trips")

        assertEquals("Trips", renamed.first { it.id == "root" }.fullPath)
        assertEquals("Trips", renamed.first { it.id == "child" }.parentPath)
        assertEquals("Trips / Europe", renamed.first { it.id == "grand" }.parentPath)
        assertEquals("", renamed.first { it.id == "other" }.parentPath)
    }

    @Test
    fun renameCustomAlbumRejectsBlankOrDuplicateName() {
        val albums = listOf(
            CustomAlbum(id = "a1", name = "Alpha", parentPath = ""),
            CustomAlbum(id = "a2", name = "Beta", parentPath = "")
        )

        assertEquals(albums, renameCustomAlbumInList(albums, "a1", "   "))
        assertEquals(albums, renameCustomAlbumInList(albums, "a1", "beta"))
    }

    @Test
    fun deleteCustomAlbumReparentsChildrenAndDescendantsCleanly() {
        val albums = listOf(
            CustomAlbum(id = "root", name = "Travel", parentPath = ""),
            CustomAlbum(id = "child", name = "Europe", parentPath = "Travel"),
            CustomAlbum(id = "grand", name = "Rome", parentPath = "Travel / Europe")
        )

        val afterDeletingMiddle = deleteCustomAlbumFromList(albums, "child")
        assertEquals(listOf("root", "grand"), afterDeletingMiddle.map { it.id })
        assertEquals("Travel", afterDeletingMiddle.first { it.id == "grand" }.parentPath)

        val afterDeletingRoot = deleteCustomAlbumFromList(albums, "root")
        assertEquals(listOf("child", "grand"), afterDeletingRoot.map { it.id })
        assertEquals("", afterDeletingRoot.first { it.id == "child" }.parentPath)
        assertEquals("Europe", afterDeletingRoot.first { it.id == "grand" }.parentPath)
    }

    @Test
    fun batchAddAndRemoveUpdateAlbumUrisAtomically() {
        val albums = listOf(
            CustomAlbum(id = "a1", name = "Trips", mediaUris = setOf("uri://1")),
            CustomAlbum(id = "a2", name = "Other", mediaUris = setOf("uri://9"))
        )

        val added = addMediaBatchToCustomAlbumInList(albums, "a1", listOf("uri://2", "uri://3", "", "uri://1"))
        assertEquals(setOf("uri://1", "uri://2", "uri://3"), added.first { it.id == "a1" }.mediaUris)
        assertEquals(setOf("uri://9"), added.first { it.id == "a2" }.mediaUris)

        val removed = removeMediaBatchFromCustomAlbumInList(added, "a1", listOf("uri://1", "uri://3"))
        assertEquals(setOf("uri://2"), removed.first { it.id == "a1" }.mediaUris)
    }
}

package com.amresalehin.emregallery.core.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.amresalehin.emregallery.navigation.Destination

class GalleryMediaFilterTagTest {
    private fun item(id: Long, path: String = "DCIM/Camera") = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        name = "photo_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1L,
        dateTakenMillis = 1_000L,
        sizeBytes = 3L,
        width = 100,
        height = 100,
        relativePath = path,
        isVideo = false
    )

    @Test
    fun encodeAndExtractTagFilterPathNormalizesHierarchy() {
        val encoded = GalleryMediaFilter.encodeTagFilter("  Travel / Japan / Kyoto  ")
        assertEquals("tag:Travel/Japan/Kyoto", encoded)
        assertEquals("Travel/Japan/Kyoto", GalleryMediaFilter.extractTagFilterPath(encoded))
        assertNull(GalleryMediaFilter.extractTagFilterPath("Travel/Japan/Kyoto"))
        assertNull(GalleryMediaFilter.extractTagFilterPath("tag:   "))
        assertNull(GalleryMediaFilter.extractTagFilterPath(null))
    }

    @Test
    fun filterVisibleMediaMatchesHierarchicalCustomTagsAndPrecomputedAiUris() {
        val directTag = item(1L)
        val nestedTag = item(2L)
        val aiOnlyTag = item(3L)
        val unrelated = item(4L)
        val hiddenTagged = item(5L)

        val visible = GalleryMediaFilter.filterVisibleMedia(
            media = listOf(directTag, nestedTag, aiOnlyTag, unrelated, hiddenTagged),
            hidden = setOf(hiddenTagged.uri),
            inBin = emptySet(),
            archive = emptySet(),
            favourites = emptySet(),
            albumFilter = GalleryMediaFilter.encodeTagFilter("Travel"),
            albumFilterReturnDestination = Destination.TAG_TREE,
            customAlbums = emptyList(),
            isDeviceFolderCollection = false,
            customTagsMap = mapOf(
                directTag.uri to setOf("Travel"),
                nestedTag.uri to setOf("Travel/Japan/Kyoto"),
                unrelated.uri to setOf("Food/Ramen"),
                hiddenTagged.uri to setOf("Travel/Europe")
            ),
            tagMatchedUris = setOf(aiOnlyTag.uri)
        )

        assertEquals(listOf(directTag, nestedTag, aiOnlyTag), visible)
    }

    @Test
    fun resolveCollectionMediaTypeAndTitleRecognizeTagCollections() {
        val filter = GalleryMediaFilter.encodeTagFilter("Travel/Japan")
        assertEquals(
            "tag",
            GalleryMediaFilter.resolveCollectionMediaType(
                albumFilter = filter,
                albumFilterReturnDestination = Destination.TAG_TREE,
                activeCustomAlbum = null,
                isDeviceFolderCollection = false
            )
        )
        assertEquals(
            "Travel/Japan",
            GalleryMediaFilter.resolveCollectionTitle(
                albumFilter = filter,
                activeCustomAlbum = null,
                albumFilterReturnDestination = Destination.TAG_TREE,
                isDeviceFolderCollection = false
            )
        )
    }
}

package com.amresalehin.emre.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedMetadataFtsTest {

    @Test
    fun buildFtsMatchQuery_buildsSafePrefixTokensAndStripsReservedOperators() {
        assertEquals("sony* 35mm*", UnifiedMetadataStore.buildFtsMatchQuery("Sony 35mm"))
        assertEquals("canon* sony*", UnifiedMetadataStore.buildFtsMatchQuery("Canon OR Sony"))
        assertEquals("black* white* sepia*", UnifiedMetadataStore.buildFtsMatchQuery("black AND white NOT sepia"))
        assertEquals("f1* 8*", UnifiedMetadataStore.buildFtsMatchQuery("f1/8"))
        assertNull(UnifiedMetadataStore.buildFtsMatchQuery("   "))
        assertNull(UnifiedMetadataStore.buildFtsMatchQuery("AND OR NOT"))
        assertNull(UnifiedMetadataStore.buildFtsMatchQuery("/// ---"))
    }

    @Test
    fun buildCameraFtsText_includesBodyLensSoftwareExposureAndComputationalFlags() {
        val meta = UnifiedMediaMetadata(
            mediaUri = "content://media/1",
            make = "Sony",
            model = "ILCE-7M4",
            lens = "FE 35mm F1.4 GM",
            software = "Lightroom",
            focalLength35mm = 35,
            aperture = 1.4,
            iso = 800,
            computational = ComputationalPhotoFlags(isUltraHdr = true, isMotionPhoto = true)
        )
        val text = UnifiedMetadataStore.buildCameraFtsText(meta)
        assertTrue(text.contains("Sony ILCE-7M4"))
        assertTrue(text.contains("FE 35mm F1.4 GM"))
        assertTrue(text.contains("Lightroom"))
        assertTrue(text.contains("35mm"))
        assertTrue(text.contains("f1.4"))
        assertTrue(text.contains("iso800"))
        assertTrue(text.contains("ultra hdr"))
        assertTrue(text.contains("motion photo"))
    }

    @Test
    fun buildC2paFtsText_indexesCredentialsClaimGeneratorSignerActionsAndAiFlag() {
        val c2pa = C2paManifestInfo(
            present = true,
            claimGenerator = "Adobe Photoshop 26.0",
            signerName = "Adobe Inc.",
            aiGenerated = true,
            actions = listOf(C2paAction(action = "c2pa.edited", softwareAgent = "Firefly"))
        )
        val text = UnifiedMetadataStore.buildC2paFtsText(c2pa)
        assertTrue(text.contains("c2pa"))
        assertTrue(text.contains("Adobe Photoshop 26.0"))
        assertTrue(text.contains("Adobe Inc."))
        assertTrue(text.contains("Firefly"))
        assertTrue(text.contains("ai generated"))

        assertEquals("", UnifiedMetadataStore.buildC2paFtsText(C2paManifestInfo()))
    }

    @Test
    fun buildMetadataMatchSnippet_formatsC2paCameraVideoAndAuthorMatches() {
        val c2paMeta = UnifiedMediaMetadata(
            mediaUri = "content://media/2",
            c2pa = C2paManifestInfo(
                present = true,
                claimGenerator = "Adobe Photoshop",
                aiGenerated = true
            )
        )
        assertEquals(
            "C2PA · Adobe Photoshop · AI",
            UnifiedMetadataStore.buildMetadataMatchSnippet(c2paMeta, "c2pa adobe")
        )

        val gearMeta = UnifiedMediaMetadata(
            mediaUri = "content://media/3",
            make = "Sony",
            model = "ILCE-7M4",
            lens = "FE 35mm F1.4 GM"
        )
        assertEquals(
            "EXIF · Sony ILCE-7M4 · FE 35mm F1.4 GM",
            UnifiedMetadataStore.buildMetadataMatchSnippet(gearMeta, "sony 35mm")
        )

        val videoMeta = UnifiedMediaMetadata(
            mediaUri = "content://media/4",
            video = VideoStreamMetadata(videoCodec = "HEVC", hdrFormat = "Dolby Vision", audioCodec = "AAC")
        )
        val videoSnippet = UnifiedMetadataStore.buildMetadataMatchSnippet(videoMeta, "dolby")
        assertNotNull(videoSnippet)
        assertTrue(videoSnippet!!.startsWith("Video · HEVC · Dolby Vision"))

        val authorMeta = UnifiedMediaMetadata(
            mediaUri = "content://media/5",
            author = "Amre Salehin"
        )
        assertEquals(
            "Author · Amre Salehin",
            UnifiedMetadataStore.buildMetadataMatchSnippet(authorMeta, "amre")
        )

        assertNull(UnifiedMetadataStore.buildMetadataMatchSnippet(gearMeta, "unrelated query"))
    }
}

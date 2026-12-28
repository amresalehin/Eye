package com.amresalehin.emre.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataActionsSectionTest {

    @Test
    fun hasProvenanceSignals_isFalseWhenNullOrEmpty() {
        assertFalse(hasProvenanceSignals(null))
        assertFalse(hasProvenanceSignals(UnifiedMediaMetadata(mediaUri = "content://media/1")))
    }

    @Test
    fun hasProvenanceSignals_detectsEachSupportedSignal() {
        assertTrue(
            hasProvenanceSignals(
                UnifiedMediaMetadata(
                    mediaUri = "content://media/1",
                    captureDateSource = MetadataSource.EXIF_ORIGINAL
                )
            )
        )
        assertTrue(
            hasProvenanceSignals(
                UnifiedMediaMetadata(
                    mediaUri = "content://media/1",
                    c2pa = C2paManifestInfo(present = true)
                )
            )
        )
        assertTrue(
            hasProvenanceSignals(
                UnifiedMediaMetadata(
                    mediaUri = "content://media/1",
                    hasSidecarXmp = true
                )
            )
        )
        assertTrue(
            hasProvenanceSignals(
                UnifiedMediaMetadata(
                    mediaUri = "content://media/1",
                    hasTakeoutJson = true
                )
            )
        )
        assertTrue(
            hasProvenanceSignals(
                UnifiedMediaMetadata(
                    mediaUri = "content://media/1",
                    video = VideoStreamMetadata(hdrFormat = "HDR10")
                )
            )
        )
        assertTrue(
            hasProvenanceSignals(
                UnifiedMediaMetadata(
                    mediaUri = "content://media/1",
                    computational = ComputationalPhotoFlags(isUltraHdr = true)
                )
            )
        )
        assertTrue(
            hasProvenanceSignals(
                UnifiedMediaMetadata(
                    mediaUri = "content://media/1",
                    computational = ComputationalPhotoFlags(isMotionPhoto = true)
                )
            )
        )
        assertTrue(
            hasProvenanceSignals(
                UnifiedMediaMetadata(
                    mediaUri = "content://media/1",
                    conflicts = listOf(
                        MetadataConflict(
                            fieldName = "Capture Date",
                            primarySource = MetadataSource.EXIF_ORIGINAL,
                            primaryValue = "2025-01-01",
                            conflictingSource = MetadataSource.FILE_MTIME,
                            conflictingValue = "2025-01-02"
                        )
                    )
                )
            )
        )
    }

    @Test
    fun resolveProvenanceInitialNamespace_prioritizesPopulatedProvenanceNamespaces() {
        val conflictMeta = UnifiedMediaMetadata(
            mediaUri = "content://media/1",
            c2pa = C2paManifestInfo(present = true),
            conflicts = listOf(
                MetadataConflict(
                    fieldName = "Date",
                    primarySource = MetadataSource.EXIF_ORIGINAL,
                    primaryValue = "A",
                    conflictingSource = MetadataSource.MEDIASTORE,
                    conflictingValue = "B"
                )
            )
        )
        assertEquals(MetadataNamespace.PROVENANCE, resolveProvenanceInitialNamespace(conflictMeta))

        val c2paMeta = UnifiedMediaMetadata(
            mediaUri = "content://media/1",
            c2pa = C2paManifestInfo(present = true)
        )
        assertEquals(MetadataNamespace.C2PA, resolveProvenanceInitialNamespace(c2paMeta))

        val sidecarMeta = UnifiedMediaMetadata(
            mediaUri = "content://media/1",
            hasSidecarXmp = true
        )
        assertEquals(MetadataNamespace.SIDECAR, resolveProvenanceInitialNamespace(sidecarMeta))

        val compMeta = UnifiedMediaMetadata(
            mediaUri = "content://media/1",
            computational = ComputationalPhotoFlags(isUltraHdr = true)
        )
        assertEquals(MetadataNamespace.COMPUTATIONAL, resolveProvenanceInitialNamespace(compMeta))

        val hdrVideoMeta = UnifiedMediaMetadata(
            mediaUri = "content://media/1",
            video = VideoStreamMetadata(hdrFormat = "Dolby Vision")
        )
        assertEquals(MetadataNamespace.VIDEO, resolveProvenanceInitialNamespace(hdrVideoMeta))

        val basicDateOnlyMeta = UnifiedMediaMetadata(
            mediaUri = "content://media/1",
            captureDateSource = MetadataSource.EXIF_ORIGINAL
        )
        assertNull(resolveProvenanceInitialNamespace(basicDateOnlyMeta))
    }
}

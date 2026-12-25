package com.amresalehin.emregallery.studio.metadata

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RealExifToolBridgeTest {

    @Test
    fun parseExifToolJsonTagsMapsNamespacesAndGroupsCorrectly() {
        val sampleJson = """
            [
              {
                "SourceFile": "/storage/emulated/0/DCIM/IMG_001.jpg",
                "System:FileName": "IMG_001.jpg",
                "IFD0:Make": "Fujifilm",
                "ExifIFD:ISO": 800,
                "GPS:GPSLatitude": 22.5726,
                "XMP-xmp:Rating": 5,
                "IPTC:By-line": "Amre Salehin",
                "FujiFilm:FilmMode": "Classic Chrome",
                "QuickTime:VideoFrameRate": 60,
                "Composite:ShutterSpeed": "1/250"
              }
            ]
        """.trimIndent()

        val tags = RealExifToolBridge.parseExifToolJsonTags(sampleJson)
        assertEquals(9, tags.size)

        val byKey = tags.associateBy { it.displayName }
        assertEquals(MetadataNamespace.FILE, byKey["System:FileName"]!!.namespace)
        assertFalse(byKey["System:FileName"]!!.editable)

        assertEquals(MetadataNamespace.EXIF, byKey["IFD0:Make"]!!.namespace)
        assertEquals("Fujifilm", byKey["IFD0:Make"]!!.rawValue)

        assertEquals(MetadataNamespace.EXIF, byKey["ExifIFD:ISO"]!!.namespace)
        assertEquals("800", byKey["ExifIFD:ISO"]!!.rawValue)

        assertEquals(MetadataNamespace.GPS, byKey["GPS:GPSLatitude"]!!.namespace)
        assertEquals(MetadataNamespace.XMP, byKey["XMP-xmp:Rating"]!!.namespace)
        assertEquals(MetadataNamespace.IPTC, byKey["IPTC:By-line"]!!.namespace)
        assertEquals(MetadataNamespace.MAKER_NOTES, byKey["FujiFilm:FilmMode"]!!.namespace)
        assertEquals(MetadataNamespace.VIDEO, byKey["QuickTime:VideoFrameRate"]!!.namespace)
        assertEquals(MetadataNamespace.PROVENANCE, byKey["Composite:ShutterSpeed"]!!.namespace)
    }

    @Test
    fun bridgeReportsUnavailableGracefullyInRobolectricWithoutNativeLib() {
        val ctx = RuntimeEnvironment.getApplication()
        assertFalse(RealExifToolBridge.isAvailable(ctx))
    }
}

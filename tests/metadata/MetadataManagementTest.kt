package com.amresalehin.emregallery.studio.metadata

import com.amresalehin.emregallery.search.SearchOperatorKey
import com.amresalehin.emregallery.search.SearchQueryParser
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MetadataManagementTest {

    @Test
    fun xmpCodecRoundTripsStructuredPropertiesAndFaceRegions() {
        val xml = XmpCodec.serializeXmp(
            title = "Sunset over Howrah Bridge",
            description = "Golden hour shot from the riverbank",
            creator = "Amre Salehin",
            copyright = "© 2026 Amre Salehin",
            keywords = listOf("kolkata", "sunset", "architecture"),
            rating = 5,
            label = "Green",
            dateCreatedIso = "2026-12-13T17:15:00Z",
            latitude = 22.5851,
            longitude = 88.3468,
            altitudeMeters = 12.5,
            city = "Kolkata",
            state = "West Bengal",
            country = "India",
            faceRegions = listOf(
                XmpFaceRegion(name = "Amre", centerX = 0.5f, centerY = 0.4f, width = 0.2f, height = 0.25f)
            )
        )

        val parsed = XmpCodec.parseXmp(xml)
        assertTrue(parsed.present)
        assertEquals("Sunset over Howrah Bridge", parsed.title)
        assertEquals("Golden hour shot from the riverbank", parsed.description)
        assertEquals("Amre Salehin", parsed.creator)
        assertEquals("© 2026 Amre Salehin", parsed.copyright)
        assertEquals(listOf("kolkata", "sunset", "architecture"), parsed.keywords)
        assertEquals(5, parsed.rating)
        assertEquals("Green", parsed.label)
        assertEquals("Kolkata", parsed.city)
        assertEquals("West Bengal", parsed.state)
        assertEquals("India", parsed.country)
        assertEquals(1, parsed.faceRegions.size)
        assertEquals("Amre", parsed.faceRegions.first().name)
    }

    @Test
    fun xmpCodecDetectsComputationalPhotoFlags() {
        val xml = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description rdf:about=""
                  xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
                  xmlns:hdrgm="http://ns.adobe.com/hdr-gain-map/1.0/"
                  GCamera:MotionPhoto="1"
                  GCamera:MicroVideoOffset="123456"
                  hdrgm:Version="1.0" />
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()
        val parsed = XmpCodec.parseXmp(xml)
        val flags = XmpCodec.extractComputationalFlags(parsed)
        assertTrue(flags.isMotionPhoto)
        assertEquals(123456L, flags.motionPhotoOffsetBytes)
        assertTrue(flags.isUltraHdr)
    }

    @Test
    fun iptcIimParserReadsRecord2Datasets() {
        val out = ByteArrayOutputStream()
        fun addDataset(record: Int, dataset: Int, text: String) {
            val bytes = text.toByteArray(StandardCharsets.UTF_8)
            out.write(0x1C)
            out.write(record)
            out.write(dataset)
            out.write((bytes.size shr 8) and 0xFF)
            out.write(bytes.size and 0xFF)
            out.write(bytes)
        }
        addDataset(2, 5, "Monsoon Street")
        addDataset(2, 25, "rain")
        addDataset(2, 25, "street")
        addDataset(2, 80, "Amre Salehin")
        addDataset(2, 90, "Kolkata")
        addDataset(2, 101, "India")
        addDataset(2, 116, "© 2026 Amre")
        addDataset(2, 120, "Rainy afternoon in Ballygunge")

        val iptc = IptcIimParser.parseRawIptcRecords(out.toByteArray())
        assertTrue(iptc.present)
        assertEquals("Monsoon Street", iptc.objectName)
        assertEquals(listOf("rain", "street"), iptc.keywords)
        assertEquals("Amre Salehin", iptc.byline)
        assertEquals("Kolkata", iptc.city)
        assertEquals("India", iptc.country)
        assertEquals("© 2026 Amre", iptc.copyrightNotice)
        assertEquals("Rainy afternoon in Ballygunge", iptc.caption)
    }

    @Test
    fun c2paInspectorParsesCborClaimsActionsAndAiDisclosure() {
        val out = ByteArrayOutputStream()
        fun writeCborText(s: String) {
            val b = s.toByteArray(StandardCharsets.UTF_8)
            when {
                b.size < 24 -> out.write(0x60 or b.size)
                b.size < 256 -> {
                    out.write(0x78)
                    out.write(b.size)
                }
            }
            out.write(b)
        }
        writeCborText("c2pa.claim")
        writeCborText("claim_generator")
        writeCborText("Adobe Photoshop 25.0")
        writeCborText("c2pa.created")
        writeCborText("softwareAgent")
        writeCborText("Adobe Firefly")
        writeCborText("http://cv.iptc.org/newscodes/digitalsourcetype/trainedAlgorithmicMedia")
        writeCborText("c2pa.training-mining")
        writeCborText("notAllowed")
        writeCborText("c2pa.signature")

        val info = C2paInspector.parseC2paJumbfPayload(out.toByteArray())
        assertTrue(info.present)
        assertEquals("Adobe Photoshop 25.0", info.claimGenerator)
        assertTrue(info.aiGenerated)
        assertTrue(info.aiTrainingDisallowed)
        assertEquals(C2paVerificationStatus.SIGNED_STRUCTURE_VALID, info.verificationStatus)
        assertTrue(info.actions.any { it.action == "c2pa.created" })
    }

    @Test
    fun advancedVideoExtractorParsesIso6709WithAltitude() {
        val parsed = AdvancedVideoMetadataExtractor.parseIso6709("+22.5280+088.3652+015.4/")
        assertNotNull(parsed)
        assertEquals(22.5280, parsed!!.first, 0.0001)
        assertEquals(88.3652, parsed.second, 0.0001)
        assertEquals(15.4, parsed.third!!, 0.01)
    }

    @Test
    fun unifiedExtractorParsesTakeoutJsonAndXmpDms() {
        val json = """
            {
              "title": "IMG_1024.JPG",
              "description": "Family dinner",
              "photoTakenTime": { "timestamp": "1734100000" },
              "geoDataExif": { "latitude": 22.53, "longitude": 88.36, "altitude": 11.0 },
              "people": [ { "name": "Jui" } ],
              "favorited": true
            }
        """.trimIndent()
        val parsed = UnifiedMetadataExtractor.parseTakeoutJson(json)
        assertNotNull(parsed)
        assertEquals("Family dinner", parsed!!.description)
        assertEquals(1734100000_000L, parsed.photoTakenTimeMillis)
        assertEquals(22.53, parsed.latitude!!, 0.0001)
        assertEquals(listOf("Jui"), parsed.people)
        assertTrue(parsed.favorited)

        val lat = UnifiedMetadataExtractor.parseXmpDms("22,35.106000N")
        assertNotNull(lat)
        assertEquals(22.5851, lat!!, 0.001)
    }

    @Test
    fun searchQueryParserSupportsAllNewMetadataOperators() {
        val q = SearchQueryParser.parse(
            "author:\"Amre\" rating:>=4 codec:hevc fps:>=60 hdr:hdr10 altitude:>500m datesource:exif metadata:conflict has:c2pa"
        )
        assertTrue(q.requiresUnifiedMetadata)
        val keys = q.clauses.map { it.key }.toSet()
        assertTrue(SearchOperatorKey.AUTHOR in keys)
        assertTrue(SearchOperatorKey.RATING in keys)
        assertTrue(SearchOperatorKey.CODEC in keys)
        assertTrue(SearchOperatorKey.FPS in keys)
        assertTrue(SearchOperatorKey.HDR in keys)
        assertTrue(SearchOperatorKey.ALTITUDE in keys)
        assertTrue(SearchOperatorKey.DATESOURCE in keys)
        assertTrue(SearchOperatorKey.METADATA in keys)
        assertTrue(SearchOperatorKey.HAS in keys)
    }
}

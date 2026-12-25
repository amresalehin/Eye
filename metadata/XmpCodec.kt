package com.amresalehin.emregallery.studio.metadata

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.util.Locale

/**
 * Full RDF/XML XMP packet parser and standards-compliant XMP sidecar/packet serializer.
 *
 * Handles both RDF attribute shorthand (`xmp:Rating="5"`) and element/container syntax
 * (`<dc:subject><rdf:Bag><rdf:li>...</rdf:li></rdf:Bag></dc:subject>`, `rdf:Alt`, `rdf:Seq`),
 * plus MWG face regions (`mwg-rs`), Google Motion Photo (`GCamera`), and Ultra HDR (`hdrgm`).
 */
object XmpCodec {

    private const val XMP_START_TAG = "<x:xmpmeta"
    private const val XMP_END_TAG = "</x:xmpmeta>"
    private const val RDF_START_TAG = "<rdf:RDF"
    private const val RDF_END_TAG = "</rdf:RDF>"

    /**
     * Extracts the first XMP XML packet embedded inside raw file bytes (JPEG APP1, PNG iTXt,
     * WebP XMP, MP4/MOV uuid box, HEIF/AVIF item, or raw .xmp sidecar text).
     */
    fun extractXmpPacket(rawBytes: ByteArray): String? {
        if (rawBytes.isEmpty()) return null
        val text = String(rawBytes, Charsets.UTF_8)
        return extractXmpPacketFromString(text)
            ?: extractXmpPacketFromString(String(rawBytes, Charsets.ISO_8859_1))
    }

    fun extractXmpPacketFromString(text: String): String? {
        val xStart = text.indexOf(XMP_START_TAG, ignoreCase = true)
        if (xStart >= 0) {
            val xEnd = text.indexOf(XMP_END_TAG, xStart, ignoreCase = true)
            if (xEnd > xStart) {
                return text.substring(xStart, xEnd + XMP_END_TAG.length)
            }
        }
        val rStart = text.indexOf(RDF_START_TAG, ignoreCase = true)
        if (rStart >= 0) {
            val rEnd = text.indexOf(RDF_END_TAG, rStart, ignoreCase = true)
            if (rEnd > rStart) {
                return text.substring(rStart, rEnd + RDF_END_TAG.length)
            }
        }
        return null
    }

    fun parseXmp(xmpXml: String?): XmpMetadata {
        if (xmpXml.isNullOrBlank()) return XmpMetadata()
        val packet = extractXmpPacketFromString(xmpXml) ?: xmpXml
        val rawProps = LinkedHashMap<String, String>()
        val keywords = LinkedHashSet<String>()
        val creators = LinkedHashSet<String>()
        val faceRegions = ArrayList<XmpFaceRegion>()

        var title = ""
        var description = ""
        var copyright = ""
        var rating: Int? = null
        var label = ""
        var dateCreated = ""
        var createDate = ""
        var modifyDate = ""
        var city = ""
        var state = ""
        var country = ""
        var sublocation = ""
        var lens = ""
        var software = ""

        runCatching {
            val factory = XmlPullParserFactory.newInstance().apply {
                isNamespaceAware = false
            }
            val parser = factory.newPullParser()
            parser.setInput(StringReader(packet))

            val tagStack = ArrayDeque<String>()
            var currentContainerProp: String? = null

            // Temporary state for MWG face region parsing
            var inRegionStruct = false
            var regionName = ""
            var regionX: Float? = null
            var regionY: Float? = null
            var regionW: Float? = null
            var regionH: Float? = null

            fun recordProperty(fullKey: String, rawVal: String) {
                val value = rawVal.trim()
                if (value.isEmpty()) return
                val normKey = fullKey.trim()
                val lower = normKey.lowercase(Locale.ROOT)
                val local = lower.substringAfter(':')

                if (!rawProps.containsKey(normKey)) {
                    rawProps[normKey] = value
                } else if (local == "subject" || local == "keywords" || local == "lastkeywordxmp") {
                    rawProps[normKey] = "${rawProps[normKey]}, $value"
                }

                when {
                    lower == "dc:title" || lower == "xmp:title" -> if (title.isBlank()) title = value
                    lower == "dc:description" || lower == "photoshop:caption" || lower == "exif:usercomment" ->
                        if (description.isBlank()) description = value
                    lower == "dc:creator" || lower == "xmp:creator" || lower == "tiff:artist" ->
                        creators.add(value)
                    lower == "dc:rights" || lower == "xmprights:usageterms" || lower == "tiff:copyright" ->
                        if (copyright.isBlank()) copyright = value
                    lower == "dc:subject" || lower == "microsoftphoto:lastkeywordxmp" ||
                        lower == "lr:hierarchicalsubject" || local == "keywords" -> {
                        value.split(',', ';', '|').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                            keywords.add(it)
                        }
                    }
                    lower == "xmp:rating" -> rating = value.toDoubleOrNull()?.toInt()?.coerceIn(-1, 5)
                    lower == "xmp:label" -> if (label.isBlank()) label = value
                    lower == "photoshop:datecreated" || lower == "xmp:datecreated" ->
                        if (dateCreated.isBlank()) dateCreated = value
                    lower == "xmp:createdate" || lower == "exif:datetimeoriginal" ->
                        if (createDate.isBlank()) createDate = value
                    lower == "xmp:modifydate" || lower == "xmp:metadatadate" ->
                        if (modifyDate.isBlank()) modifyDate = value
                    lower == "photoshop:city" || lower == "iptccore:city" ->
                        if (city.isBlank()) city = value
                    lower == "photoshop:state" || lower == "iptccore:provincestate" ->
                        if (state.isBlank()) state = value
                    lower == "photoshop:country" || lower == "iptccore:countryname" ->
                        if (country.isBlank()) country = value
                    lower == "iptccore:location" || lower == "iptccore:sublocation" ->
                        if (sublocation.isBlank()) sublocation = value
                    lower == "aux:lens" || lower == "exifex:lensmodel" || lower == "exif:lensmodel" ->
                        if (lens.isBlank()) lens = value
                    lower == "xmp:creatortool" || lower == "tiff:software" ->
                        if (software.isBlank()) software = value
                }
            }

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name.orEmpty()
                        val lowerName = name.lowercase(Locale.ROOT)
                        tagStack.addLast(name)

                        if (lowerName == "rdf:li") {
                            // Check if this li is an MWG face region struct
                            if (currentContainerProp?.lowercase(Locale.ROOT) == "mwg-rs:regionlist") {
                                inRegionStruct = true
                                regionName = ""
                                regionX = null; regionY = null; regionW = null; regionH = null
                            }
                        } else if (lowerName != "rdf:bag" && lowerName != "rdf:seq" && lowerName != "rdf:alt" &&
                            lowerName != "rdf:description" && lowerName != "rdf:rdf" && lowerName != "x:xmpmeta"
                        ) {
                            currentContainerProp = name
                        }

                        // Parse all attributes on this element
                        for (i in 0 until parser.attributeCount) {
                            val attrName = parser.getAttributeName(i).orEmpty()
                            val attrVal = parser.getAttributeValue(i).orEmpty()
                            if (attrName.startsWith("xmlns", ignoreCase = true) ||
                                attrName.equals("rdf:about", ignoreCase = true) ||
                                attrName.equals("xml:lang", ignoreCase = true) ||
                                attrName.equals("rdf:parseType", ignoreCase = true)
                            ) continue

                            recordProperty(attrName, attrVal)

                            if (inRegionStruct) {
                                when (attrName.lowercase(Locale.ROOT)) {
                                    "mwg-rs:name" -> regionName = attrVal.trim()
                                    "starea:x" -> regionX = attrVal.toFloatOrNull()
                                    "starea:y" -> regionY = attrVal.toFloatOrNull()
                                    "starea:w" -> regionW = attrVal.toFloatOrNull()
                                    "starea:h" -> regionH = attrVal.toFloatOrNull()
                                }
                            }
                        }
                    }

                    XmlPullParser.TEXT, XmlPullParser.CDSECT -> {
                        val textVal = parser.text?.trim().orEmpty()
                        if (textVal.isNotEmpty()) {
                            val activeTag = tagStack.lastOrNull().orEmpty()
                            val activeLower = activeTag.lowercase(Locale.ROOT)
                            if (activeLower == "rdf:li" && currentContainerProp != null) {
                                recordProperty(currentContainerProp!!, textVal)
                            } else if (activeLower != "rdf:bag" && activeLower != "rdf:seq" &&
                                activeLower != "rdf:alt" && activeLower != "rdf:description" &&
                                activeLower != "rdf:rdf" && activeLower != "x:xmpmeta" &&
                                activeLower != "rdf:li"
                            ) {
                                recordProperty(activeTag, textVal)
                                if (inRegionStruct) {
                                    when (activeLower) {
                                        "mwg-rs:name" -> regionName = textVal
                                        "starea:x" -> regionX = textVal.toFloatOrNull()
                                        "starea:y" -> regionY = textVal.toFloatOrNull()
                                        "starea:w" -> regionW = textVal.toFloatOrNull()
                                        "starea:h" -> regionH = textVal.toFloatOrNull()
                                    }
                                }
                            }
                        }
                    }

                    XmlPullParser.END_TAG -> {
                        val closing = tagStack.removeLastOrNull().orEmpty()
                        val closingLower = closing.lowercase(Locale.ROOT)
                        if (closingLower == "rdf:li") {
                            if (inRegionStruct) {
                                if (regionName.isNotBlank() && regionX != null && regionY != null &&
                                    regionW != null && regionH != null
                                ) {
                                    faceRegions.add(
                                        XmpFaceRegion(
                                            name = regionName,
                                            centerX = regionX!!,
                                            centerY = regionY!!,
                                            width = regionW!!,
                                            height = regionH!!
                                        )
                                    )
                                }
                                inRegionStruct = false
                            }
                        } else if (closing == currentContainerProp) {
                            currentContainerProp = tagStack.lastOrNull { t ->
                                val l = t.lowercase(Locale.ROOT)
                                l != "rdf:bag" && l != "rdf:seq" && l != "rdf:alt" &&
                                    l != "rdf:description" && l != "rdf:rdf" && l != "x:xmpmeta" &&
                                    l != "rdf:li"
                            }
                        }
                    }
                }
                event = parser.next()
            }
        }

        val hasAny = rawProps.isNotEmpty() || title.isNotBlank() || description.isNotBlank() ||
            creators.isNotEmpty() || copyright.isNotBlank() || keywords.isNotEmpty() ||
            rating != null || label.isNotBlank() || faceRegions.isNotEmpty()

        return XmpMetadata(
            present = hasAny,
            title = title,
            description = description,
            creator = creators.joinToString(", "),
            copyright = copyright,
            keywords = keywords.toList(),
            rating = rating,
            label = label,
            dateCreatedIso = dateCreated,
            createDateIso = createDate,
            modifyDateIso = modifyDate,
            city = city,
            state = state,
            country = country,
            sublocation = sublocation,
            lens = lens,
            software = software,
            faceRegions = faceRegions,
            rawProperties = rawProps
        )
    }

    /**
     * Parses Google computational photo flags (`GCamera:MotionPhoto`, `MicroVideo`, `hdrgm:Version`,
     * `GDepth`, `GPano`) from raw XMP properties.
     */
    fun extractComputationalFlags(xmp: XmpMetadata): ComputationalPhotoFlags {
        if (!xmp.present && xmp.rawProperties.isEmpty()) return ComputationalPhotoFlags()
        val props = xmp.rawProperties.entries.associate { (k, v) -> k.lowercase(Locale.ROOT) to v }

        val isMotion = props["gcamera:motionphoto"] == "1" ||
            props["gcamera:microvideo"] == "1"
        val motionOffset = props["gcamera:microvideooffset"]?.toLongOrNull()
        val isUltraHdr = props.keys.any { it.startsWith("hdrgm:") }
        val hasDepth = props.keys.any { it.startsWith("gdepth:") }
        val burstId = props["gcamera:burstid"].orEmpty()
        val isBurst = burstId.isNotBlank() || props["gcamera:burstprimary"] == "1"
        val isPanorama = props["gpano:usepanoramaviewer"].equals("true", ignoreCase = true) ||
            props.keys.any { it.startsWith("gpano:projectiontype") }

        return ComputationalPhotoFlags(
            isMotionPhoto = isMotion,
            motionPhotoOffsetBytes = motionOffset,
            isUltraHdr = isUltraHdr,
            hasDepthMap = hasDepth,
            isBurst = isBurst,
            burstId = burstId,
            isPanorama = isPanorama
        )
    }

    /**
     * Serializes an [XmpMetadata] payload (plus optional GPS & EXIF date fields) into a clean,
     * Adobe/Lightroom/Darktable-compatible XMP packet suitable for `.xmp` sidecars or JPEG/PNG injection.
     */
    fun serializeXmp(
        title: String = "",
        description: String = "",
        creator: String = "",
        copyright: String = "",
        keywords: List<String> = emptyList(),
        rating: Int? = null,
        label: String = "",
        dateCreatedIso: String = "",
        latitude: Double? = null,
        longitude: Double? = null,
        altitudeMeters: Double? = null,
        city: String = "",
        state: String = "",
        country: String = "",
        faceRegions: List<XmpFaceRegion> = emptyList(),
        creatorTool: String = "Emre Gallery",
        customProperties: Map<String, String> = emptyMap()
    ): String {
        val sb = StringBuilder(1024)
        sb.append("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n")
        sb.append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\" x:xmptk=\"Emre Gallery Metadata Engine\">\n")
        sb.append("  <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n")
        sb.append("    <rdf:Description rdf:about=\"\"\n")
        sb.append("      xmlns:dc=\"http://purl.org/dc/elements/1.1/\"\n")
        sb.append("      xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\"\n")
        sb.append("      xmlns:photoshop=\"http://ns.adobe.com/photoshop/1.0/\"\n")
        sb.append("      xmlns:exif=\"http://ns.adobe.com/exif/1.0/\"\n")
        sb.append("      xmlns:Iptc4xmpCore=\"http://iptc.org/std/Iptc4xmpCore/1.0/xmlns/\"")
        if (faceRegions.isNotEmpty()) {
            sb.append("\n      xmlns:mwg-rs=\"http://www.metadataworkinggroup.com/schemas/regions/\"")
            sb.append("\n      xmlns:stArea=\"http://ns.adobe.com/xmp/sType/Area#\"")
        }
        val cleanCustom = customProperties.entries
            .mapNotNull { (k, v) ->
                val ck = k.trim()
                val cv = v.trim()
                if (ck.isEmpty() || cv.isEmpty()) null else ck to cv
            }
        val knownPrefixes = setOf("dc", "xmp", "photoshop", "exif", "iptc4xmpcore", "mwg-rs", "starea")
        val extraPrefixes = cleanCustom.map { it.first.substringBefore(':', "emre").lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() && it !in knownPrefixes }
            .distinct()
        for (prefix in extraPrefixes) {
            val uri = when (prefix) {
                "aux" -> "http://ns.adobe.com/exif/1.0/aux/"
                "tiff" -> "http://ns.adobe.com/tiff/1.0/"
                "exifex" -> "http://cipa.jp/exif/1.0/"
                "xmprights" -> "http://ns.adobe.com/xap/1.0/rights/"
                "lr" -> "http://ns.adobe.com/lightroom/1.0/"
                else -> "http://ns.amresalehin.com/emre/1.0/$prefix/"
            }
            sb.append("\n      xmlns:$prefix=\"$uri\"")
        }
        if (creatorTool.isNotBlank()) {
            sb.append("\n      xmp:CreatorTool=\"${escapeXml(creatorTool)}\"")
        }
        if (rating != null) {
            sb.append("\n      xmp:Rating=\"${rating.coerceIn(-1, 5)}\"")
        }
        if (label.isNotBlank()) {
            sb.append("\n      xmp:Label=\"${escapeXml(label)}\"")
        }
        if (dateCreatedIso.isNotBlank()) {
            sb.append("\n      xmp:CreateDate=\"${escapeXml(dateCreatedIso)}\"")
            sb.append("\n      photoshop:DateCreated=\"${escapeXml(dateCreatedIso)}\"")
        }
        if (city.isNotBlank()) {
            sb.append("\n      photoshop:City=\"${escapeXml(city)}\"")
        }
        if (state.isNotBlank()) {
            sb.append("\n      photoshop:State=\"${escapeXml(state)}\"")
        }
        if (country.isNotBlank()) {
            sb.append("\n      photoshop:Country=\"${escapeXml(country)}\"")
        }
        if (latitude != null && longitude != null && latitude.isFinite() && longitude.isFinite()) {
            sb.append("\n      exif:GPSLatitude=\"${formatXmpGps(latitude, isLat = true)}\"")
            sb.append("\n      exif:GPSLongitude=\"${formatXmpGps(longitude, isLat = false)}\"")
        }
        if (altitudeMeters != null && altitudeMeters.isFinite()) {
            val ref = if (altitudeMeters < 0.0) "1" else "0"
            val absAlt = kotlin.math.abs(altitudeMeters)
            sb.append("\n      exif:GPSAltitude=\"${(absAlt * 100.0).toLong()}/100\"")
            sb.append("\n      exif:GPSAltitudeRef=\"$ref\"")
        }
        val xmlNameRegex = Regex("^[A-Za-z_][A-Za-z0-9._-]*(:[A-Za-z_][A-Za-z0-9._-]*)?$")
        for ((rawKey, rawVal) in cleanCustom) {
            val qualifiedKey = if (rawKey.contains(':')) rawKey else "emre:$rawKey"
            if (xmlNameRegex.matches(qualifiedKey)) {
                sb.append("\n      $qualifiedKey=\"${escapeXml(rawVal)}\"")
            }
        }
        sb.append(">\n")

        if (title.isNotBlank()) {
            sb.append("      <dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">${escapeXml(title)}</rdf:li></rdf:Alt></dc:title>\n")
        }
        if (description.isNotBlank()) {
            sb.append("      <dc:description><rdf:Alt><rdf:li xml:lang=\"x-default\">${escapeXml(description)}</rdf:li></rdf:Alt></dc:description>\n")
        }
        if (creator.isNotBlank()) {
            sb.append("      <dc:creator><rdf:Seq><rdf:li>${escapeXml(creator)}</rdf:li></rdf:Seq></dc:creator>\n")
        }
        if (copyright.isNotBlank()) {
            sb.append("      <dc:rights><rdf:Alt><rdf:li xml:lang=\"x-default\">${escapeXml(copyright)}</rdf:li></rdf:Alt></dc:rights>\n")
        }
        val cleanKeywords = keywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanKeywords.isNotEmpty()) {
            sb.append("      <dc:subject><rdf:Bag>\n")
            for (kw in cleanKeywords) {
                sb.append("        <rdf:li>${escapeXml(kw)}</rdf:li>\n")
            }
            sb.append("      </rdf:Bag></dc:subject>\n")
        }
        if (faceRegions.isNotEmpty()) {
            sb.append("      <mwg-rs:Regions rdf:parseType=\"Resource\">\n")
            sb.append("        <mwg-rs:RegionList><rdf:Bag>\n")
            for (region in faceRegions) {
                sb.append("          <rdf:li rdf:parseType=\"Resource\">\n")
                sb.append("            <mwg-rs:Name>${escapeXml(region.name)}</mwg-rs:Name>\n")
                sb.append("            <mwg-rs:Type>Face</mwg-rs:Type>\n")
                sb.append(
                    String.format(
                        Locale.US,
                        "            <mwg-rs:Area stArea:x=\"%.5f\" stArea:y=\"%.5f\" stArea:w=\"%.5f\" stArea:h=\"%.5f\" stArea:unit=\"normalized\"/>\n",
                        region.centerX, region.centerY, region.width, region.height
                    )
                )
                sb.append("          </rdf:li>\n")
            }
            sb.append("        </rdf:Bag></mwg-rs:RegionList>\n")
            sb.append("      </mwg-rs:Regions>\n")
        }

        sb.append("    </rdf:Description>\n")
        sb.append("  </rdf:RDF>\n")
        sb.append("</x:xmpmeta>\n")
        sb.append("<?xpacket end=\"w\"?>")
        return sb.toString()
    }

    private fun formatXmpGps(decimalDegrees: Double, isLat: Boolean): String {
        val hemisphere = if (isLat) {
            if (decimalDegrees >= 0.0) "N" else "S"
        } else {
            if (decimalDegrees >= 0.0) "E" else "W"
        }
        val abs = kotlin.math.abs(decimalDegrees)
        val deg = abs.toInt()
        val minutes = (abs - deg) * 60.0
        return String.format(Locale.US, "%d,%.6f%s", deg, minutes, hemisphere)
    }

    private fun escapeXml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}

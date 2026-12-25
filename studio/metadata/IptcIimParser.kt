package com.amresalehin.emregallery.studio.metadata

import java.nio.charset.Charset

/**
 * Pure-Kotlin IPTC IIM (Information Interchange Model) parser.
 *
 * Parses JPEG APP13 ("Photoshop 3.0\0") 8BIM resource `0x0404` blocks as well as raw
 * IPTC Record 2 (0x1C 0x02) datasets directly, so IPTC metadata works even if a file's
 * wrapper isn't recognized by secondary extractors.
 */
object IptcIimParser {

    private val PHOTOSHOP_HEADER = "Photoshop 3.0\u0000".toByteArray(Charsets.ISO_8859_1)

    /**
     * Scans JPEG segments for APP13 (0xFF 0xED) containing Photoshop 8BIM resource 0x0404 (IPTC-NAA).
     */
    fun parseFromJpegBytes(bytes: ByteArray): IptcMetadata {
        if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) {
            return IptcMetadata()
        }
        var offset = 2
        while (offset + 4 <= bytes.size) {
            if ((bytes[offset].toInt() and 0xFF) != 0xFF) break
            while (offset < bytes.size && (bytes[offset].toInt() and 0xFF) == 0xFF) {
                offset++
            }
            if (offset >= bytes.size) break
            val marker = bytes[offset].toInt() and 0xFF
            offset++
            // SOS (0xDA) or EOI (0xD9) -> stop scanning headers
            if (marker == 0xDA || marker == 0xD9) break
            if (marker == 0x01 || (marker in 0xD0..0xD7)) continue
            if (offset + 2 > bytes.size) break
            val segmentLen = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
            if (segmentLen < 2 || offset + segmentLen > bytes.size) break
            val payloadStart = offset + 2
            val payloadEnd = offset + segmentLen

            if (marker == 0xED && matchesPrefix(bytes, payloadStart, payloadEnd, PHOTOSHOP_HEADER)) {
                val bimStart = payloadStart + PHOTOSHOP_HEADER.size
                val parsed = parsePhotoshop8Bim(bytes, bimStart, payloadEnd)
                if (parsed.present) return parsed
            }
            offset = payloadEnd
        }
        return IptcMetadata()
    }

    private fun parsePhotoshop8Bim(bytes: ByteArray, start: Int, end: Int): IptcMetadata {
        var pos = start
        while (pos + 12 <= end) {
            // Signature "8BIM"
            if (bytes[pos] != '8'.code.toByte() ||
                bytes[pos + 1] != 'B'.code.toByte() ||
                bytes[pos + 2] != 'I'.code.toByte() ||
                bytes[pos + 3] != 'M'.code.toByte()
            ) {
                break
            }
            pos += 4
            val resourceId = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            pos += 2
            // Pascal string name, padded to even total length (length byte + chars)
            val nameLen = bytes[pos].toInt() and 0xFF
            val paddedNameLen = if ((nameLen + 1) % 2 == 0) nameLen + 1 else nameLen + 2
            pos += paddedNameLen
            if (pos + 4 > end) break
            val dataSize = ((bytes[pos].toInt() and 0xFF) shl 24) or
                ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                (bytes[pos + 3].toInt() and 0xFF)
            pos += 4
            if (dataSize < 0 || dataSize > end - pos) break
            if (resourceId == 0x0404) {
                return parseRawIptcRecords(bytes, pos, pos + dataSize)
            }
            pos += dataSize
            if (dataSize % 2 != 0) pos++
        }
        return IptcMetadata()
    }

    /**
     * Parses raw IPTC IIM datasets (tag marker 0x1C, record number, dataset number, length, payload).
     */
    fun parseRawIptcRecords(bytes: ByteArray, start: Int = 0, end: Int = bytes.size): IptcMetadata {
        var pos = start
        var charset: Charset = Charsets.UTF_8
        val rawRecords = LinkedHashMap<String, String>()
        val keywords = LinkedHashSet<String>()

        var objectName = ""
        var headline = ""
        var caption = ""
        var byline = ""
        var credit = ""
        var source = ""
        var copyrightNotice = ""
        var city = ""
        var provinceState = ""
        var country = ""
        var sublocation = ""
        var dateCreated = ""
        var timeCreated = ""

        while (pos + 5 <= end) {
            if ((bytes[pos].toInt() and 0xFF) != 0x1C) {
                pos++
                continue
            }
            val record = bytes[pos + 1].toInt() and 0xFF
            val dataset = bytes[pos + 2].toInt() and 0xFF
            val lenHigh = bytes[pos + 3].toInt() and 0xFF
            val lenLow = bytes[pos + 4].toInt() and 0xFF
            pos += 5

            val dataLen: Int
            if ((lenHigh and 0x80) != 0) {
                val extCount = ((lenHigh and 0x7F) shl 8) or lenLow
                if (extCount !in 1..4 || pos + extCount > end) break
                var computed = 0
                for (i in 0 until extCount) {
                    computed = (computed shl 8) or (bytes[pos + i].toInt() and 0xFF)
                }
                pos += extCount
                dataLen = computed
            } else {
                dataLen = (lenHigh shl 8) or lenLow
            }

            if (dataLen < 0 || dataLen > end - pos) break

            // Record 1, Dataset 90 = Coded Character Set (ESC % G => UTF-8)
            if (record == 1 && dataset == 90 && dataLen >= 3) {
                if (bytes[pos] == 0x1B.toByte() && bytes[pos + 1] == 0x25.toByte() && bytes[pos + 2] == 0x47.toByte()) {
                    charset = Charsets.UTF_8
                }
            } else if (record == 2 && dataLen > 0) {
                val value = String(bytes, pos, dataLen, charset).trim()
                if (value.isNotEmpty()) {
                    val key = datasetName(dataset)
                    if (dataset == 25) {
                        keywords.add(value)
                        rawRecords[key] = keywords.joinToString(", ")
                    } else {
                        rawRecords[key] = value
                    }
                    when (dataset) {
                        5 -> if (objectName.isBlank()) objectName = value
                        55 -> if (dateCreated.isBlank()) dateCreated = value
                        60 -> if (timeCreated.isBlank()) timeCreated = value
                        80 -> if (byline.isBlank()) byline = value
                        90 -> if (city.isBlank()) city = value
                        92 -> if (sublocation.isBlank()) sublocation = value
                        95 -> if (provinceState.isBlank()) provinceState = value
                        101 -> if (country.isBlank()) country = value
                        105 -> if (headline.isBlank()) headline = value
                        110 -> if (credit.isBlank()) credit = value
                        115 -> if (source.isBlank()) source = value
                        116 -> if (copyrightNotice.isBlank()) copyrightNotice = value
                        120 -> if (caption.isBlank()) caption = value
                    }
                }
            }

            pos += dataLen
        }

        return IptcMetadata(
            present = rawRecords.isNotEmpty(),
            objectName = objectName,
            headline = headline,
            caption = caption,
            byline = byline,
            credit = credit,
            source = source,
            copyrightNotice = copyrightNotice,
            keywords = keywords.toList(),
            city = city,
            provinceState = provinceState,
            country = country,
            sublocation = sublocation,
            dateCreated = dateCreated,
            timeCreated = timeCreated,
            rawRecords = rawRecords
        )
    }

    private fun datasetName(dataset: Int): String = when (dataset) {
        5 -> "IPTC:ObjectName"
        25 -> "IPTC:Keywords"
        55 -> "IPTC:DateCreated"
        60 -> "IPTC:TimeCreated"
        80 -> "IPTC:By-line"
        85 -> "IPTC:By-lineTitle"
        90 -> "IPTC:City"
        92 -> "IPTC:Sub-location"
        95 -> "IPTC:Province-State"
        100 -> "IPTC:CountryCode"
        101 -> "IPTC:Country"
        105 -> "IPTC:Headline"
        110 -> "IPTC:Credit"
        115 -> "IPTC:Source"
        116 -> "IPTC:CopyrightNotice"
        120 -> "IPTC:Caption-Abstract"
        122 -> "IPTC:Writer-Editor"
        else -> "IPTC:2:$dataset"
    }

    private fun matchesPrefix(bytes: ByteArray, start: Int, end: Int, prefix: ByteArray): Boolean {
        if (end - start < prefix.size) return false
        for (i in prefix.indices) {
            if (bytes[start + i] != prefix[i]) return false
        }
        return true
    }
}

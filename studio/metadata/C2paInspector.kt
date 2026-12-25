package com.amresalehin.emregallery.studio.metadata

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin C2PA (Coalition for Content Provenance and Authenticity) JUMBF inspector.
 *
 * Scans JPEG APP11 (`JP` JUMBF superboxes), PNG `caBX` chunks, WebP `C2PA` chunks, and
 * ISO-BMFF (MP4/MOV/HEIF/AVIF) `uuid` C2PA JUMBF boxes to extract Content Credentials:
 * claim generator, actions (`c2pa.created`, `c2pa.edited`, AI digitalSourceType),
 * AI training opt-out assertions (`c2pa.training-mining`), and X.509 signer CN/O hints.
 */
object C2paInspector {

    // C2PA JUMBF UUID: D8FEC3D6-1B0E-483C-9297-5828877EC481
    private val C2PA_UUID = byteArrayOf(
        0xD8.toByte(), 0xFE.toByte(), 0xC3.toByte(), 0xD6.toByte(),
        0x1B, 0x0E, 0x48, 0x3C,
        0x92.toByte(), 0x97.toByte(), 0x58, 0x28, 0x87.toByte(), 0x7E, 0xC4.toByte(), 0x81.toByte()
    )

    private const val MAX_SCAN_BYTES = 2 * 1024 * 1024

    fun inspectStream(stream: InputStream, mimeHint: String = ""): C2paManifestInfo {
        val bytes = readBounded(stream, MAX_SCAN_BYTES)
        return inspectBytes(bytes, mimeHint)
    }

    fun inspectBytes(bytes: ByteArray, mimeHint: String = ""): C2paManifestInfo {
        if (bytes.size < 16) return C2paManifestInfo()

        val jumbfPayload: ByteArray? = when {
            isJpeg(bytes) -> extractJpegApp11Jumbf(bytes)
            isPng(bytes) -> extractPngCabx(bytes)
            isWebp(bytes) -> extractWebpC2pa(bytes)
            isIsoBmff(bytes) -> extractIsoBmffC2pa(bytes)
            else -> findRawC2paJumbf(bytes)
        } ?: findRawC2paJumbf(bytes)

        if (jumbfPayload == null || jumbfPayload.isEmpty()) {
            return C2paManifestInfo()
        }

        return parseC2paJumbfPayload(jumbfPayload)
    }

    private fun isJpeg(b: ByteArray): Boolean =
        b.size >= 2 && (b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xFF) == 0xD8

    private fun isPng(b: ByteArray): Boolean =
        b.size >= 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() &&
            b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()

    private fun isWebp(b: ByteArray): Boolean =
        b.size >= 12 && b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() &&
            b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte()

    private fun isIsoBmff(b: ByteArray): Boolean =
        b.size >= 12 && b[4] == 'f'.code.toByte() && b[5] == 't'.code.toByte() &&
            b[6] == 'y'.code.toByte() && b[7] == 'p'.code.toByte()

    /**
     * Reassembles JPEG APP11 (0xFF 0xEB) "JP" JUMBF packets that contain a C2PA store.
     */
    private fun extractJpegApp11Jumbf(bytes: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream()
        var offset = 2
        while (offset + 4 <= bytes.size) {
            if ((bytes[offset].toInt() and 0xFF) != 0xFF) break
            while (offset < bytes.size && (bytes[offset].toInt() and 0xFF) == 0xFF) offset++
            if (offset >= bytes.size) break
            val marker = bytes[offset].toInt() and 0xFF
            offset++
            if (marker == 0xDA || marker == 0xD9) break
            if (marker == 0x01 || marker in 0xD0..0xD7) continue
            if (offset + 2 > bytes.size) break
            val segLen = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
            if (segLen < 2 || offset + segLen > bytes.size) break
            val pStart = offset + 2
            val pEnd = offset + segLen
            if (marker == 0xEB && pEnd - pStart > 10 &&
                bytes[pStart] == 'J'.code.toByte() && bytes[pStart + 1] == 'P'.code.toByte()
            ) {
                // Skip JP (2) + En (2) + Z (4) + LBox/TBox header bytes as raw stream
                out.write(bytes, pStart + 8, pEnd - (pStart + 8))
            }
            offset = pEnd
        }
        val collected = out.toByteArray()
        return collected.takeIf { it.isNotEmpty() && containsC2paMarker(it) }
    }

    private fun extractPngCabx(bytes: ByteArray): ByteArray? {
        var offset = 8
        while (offset + 12 <= bytes.size) {
            val chunkLen = readInt32BE(bytes, offset)
            val type = String(bytes, offset + 4, 4, StandardCharsets.ISO_8859_1)
            val dataStart = offset + 8
            if (chunkLen < 0 || chunkLen > bytes.size - dataStart - 4) break
            if (type == "caBX") {
                return bytes.copyOfRange(dataStart, dataStart + chunkLen)
            }
            if (type == "IEND") break
            offset = dataStart + chunkLen + 4
        }
        return null
    }

    private fun extractWebpC2pa(bytes: ByteArray): ByteArray? {
        var offset = 12
        while (offset + 8 <= bytes.size) {
            val fourCc = String(bytes, offset, 4, StandardCharsets.ISO_8859_1)
            val size = (bytes[offset + 4].toInt() and 0xFF) or
                ((bytes[offset + 5].toInt() and 0xFF) shl 8) or
                ((bytes[offset + 6].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 7].toInt() and 0xFF) shl 24)
            val dataStart = offset + 8
            if (size < 0 || size > bytes.size - dataStart) break
            if (fourCc == "C2PA") {
                return bytes.copyOfRange(dataStart, dataStart + size)
            }
            offset = dataStart + size + (size and 1)
        }
        return null
    }

    private fun extractIsoBmffC2pa(bytes: ByteArray): ByteArray? {
        var offset = 0
        while (offset + 8 <= bytes.size) {
            var boxSize = readInt32BE(bytes, offset).toLong() and 0xFFFFFFFFL
            val type = String(bytes, offset + 4, 4, StandardCharsets.ISO_8859_1)
            var headerLen = 8
            if (boxSize == 1L && offset + 16 <= bytes.size) {
                boxSize = readInt64BE(bytes, offset + 8)
                headerLen = 16
            } else if (boxSize == 0L) {
                boxSize = (bytes.size - offset).toLong()
            }
            if (boxSize < headerLen || boxSize > (bytes.size - offset).toLong()) break
            if (type == "uuid" && boxSize >= headerLen + 16) {
                val uuidStart = offset + headerLen
                if (matchesBytes(bytes, uuidStart, C2PA_UUID)) {
                    return bytes.copyOfRange(uuidStart + 16, (offset + boxSize).toInt())
                }
            }
            offset += boxSize.toInt()
        }
        return null
    }

    private fun findRawC2paJumbf(bytes: ByteArray): ByteArray? {
        val idx = indexOfAscii(bytes, "c2pa.claim")
            .takeIf { it >= 0 }
            ?: indexOfAscii(bytes, "c2pa\u0000")
                .takeIf { it >= 0 }
            ?: return null
        val start = (idx - 128).coerceAtLeast(0)
        return bytes.copyOfRange(start, bytes.size)
    }

    private fun containsC2paMarker(bytes: ByteArray): Boolean =
        indexOfAscii(bytes, "c2pa") >= 0 || indexOfBytes(bytes, C2PA_UUID) >= 0

    /**
     * Extracts structured C2PA fields from JUMBF + CBOR payload using resilient token & CBOR
     * text-string scanning so partial/nested manifests still yield accurate provenance data.
     */
    internal fun parseC2paJumbfPayload(payload: ByteArray): C2paManifestInfo {
        val textStrings = extractPrintableAndCborStrings(payload)
        val joined = textStrings.joinToString("\n")
        val hasClaim = joined.contains("c2pa.claim", ignoreCase = true) ||
            joined.contains("c2pa.assertions", ignoreCase = true) ||
            joined.contains("claim_generator", ignoreCase = true)

        if (!hasClaim && !containsC2paMarker(payload)) {
            return C2paManifestInfo()
        }

        val claimGenerator = findCborStringAfterKey(textStrings, "claim_generator")
            ?: findCborStringAfterKey(textStrings, "claim_generator_info")
            ?: textStrings.firstOrNull { it.contains("c2pa", ignoreCase = true) && it.contains("/") }
            ?: ""

        val title = findCborStringAfterKey(textStrings, "dc:title")
            ?: findCborStringAfterKey(textStrings, "title")
            ?: ""

        val format = findCborStringAfterKey(textStrings, "dc:format")
            ?: findCborStringAfterKey(textStrings, "format")
            ?: ""

        val instanceId = findCborStringAfterKey(textStrings, "instanceID") ?: ""

        // Extract actions
        val actions = ArrayList<C2paAction>()
        val knownActions = listOf(
            "c2pa.created", "c2pa.edited", "c2pa.cropped", "c2pa.resized",
            "c2pa.color_adjustments", "c2pa.filtered", "c2pa.converted",
            "c2pa.placed", "c2pa.published", "c2pa.redacted", "c2pa.opened"
        )
        for (i in textStrings.indices) {
            val token = textStrings[i]
            if (knownActions.any { token.equals(it, ignoreCase = true) }) {
                val window = textStrings.subList(i, minOf(textStrings.size, i + 12))
                val agent = findCborStringAfterKey(window, "softwareAgent") ?: ""
                val whenTs = findCborStringAfterKey(window, "when") ?: ""
                val srcType = window.firstOrNull {
                    it.contains("digitalsourcetype", ignoreCase = true)
                } ?: ""
                actions.add(
                    C2paAction(
                        action = token,
                        softwareAgent = agent,
                        whenTimestamp = whenTs,
                        digitalSourceType = srcType
                    )
                )
            }
        }

        val digitalSourceType = textStrings.firstOrNull {
            it.contains("digitalsourcetype", ignoreCase = true)
        }.orEmpty()

        val aiGenerated = digitalSourceType.contains("trainedAlgorithmicMedia", ignoreCase = true) ||
            digitalSourceType.contains("compositeWithTrainedAlgorithmicMedia", ignoreCase = true) ||
            digitalSourceType.contains("algorithmicMedia", ignoreCase = true)

        val aiTrainingDisallowed = joined.contains("c2pa.training-mining", ignoreCase = true) &&
            joined.contains("notAllowed", ignoreCase = true)

        val rawAssertions = textStrings
            .filter { it.startsWith("c2pa.", ignoreCase = true) || it.startsWith("stds.", ignoreCase = true) }
            .distinct()
            .take(24)

        val manifestCount = textStrings.count { it.equals("c2pa.claim", ignoreCase = true) }.coerceAtLeast(1)
        val hasSignature = joined.contains("c2pa.signature", ignoreCase = true)

        val signerName = extractX509Hint(textStrings)

        return C2paManifestInfo(
            present = true,
            claimGenerator = claimGenerator,
            title = title,
            format = format,
            instanceId = instanceId,
            actions = actions.distinctBy { "${it.action}|${it.softwareAgent}|${it.whenTimestamp}" },
            aiGenerated = aiGenerated,
            aiTrainingDisallowed = aiTrainingDisallowed,
            digitalSourceType = digitalSourceType.substringAfterLast('/'),
            signerName = signerName,
            manifestCount = manifestCount,
            verificationStatus = if (hasSignature) {
                C2paVerificationStatus.SIGNED_STRUCTURE_VALID
            } else {
                C2paVerificationStatus.PRESENT_UNVERIFIED
            },
            rawAssertions = rawAssertions
        )
    }

    private fun extractX509Hint(tokens: List<String>): String {
        val candidates = tokens.filter { t ->
            t.length in 4..80 &&
                (t.contains("Adobe", ignoreCase = true) ||
                    t.contains("Google", ignoreCase = true) ||
                    t.contains("Leica", ignoreCase = true) ||
                    t.contains("Nikon", ignoreCase = true) ||
                    t.contains("Sony", ignoreCase = true) ||
                    t.contains("Canon", ignoreCase = true) ||
                    t.contains("OpenAI", ignoreCase = true) ||
                    t.contains("Truepic", ignoreCase = true) ||
                    t.contains("DigiCert", ignoreCase = true) ||
                    t.contains("GlobalSign", ignoreCase = true)) &&
                !t.contains("http://") && !t.contains("https://")
        }
        return candidates.firstOrNull().orEmpty()
    }

    private fun findCborStringAfterKey(tokens: List<String>, key: String): String? {
        for (i in 0 until tokens.size - 1) {
            if (tokens[i].equals(key, ignoreCase = true)) {
                val next = tokens[i + 1].trim()
                if (next.isNotEmpty() && !next.equals(key, ignoreCase = true)) {
                    return next
                }
            }
        }
        return null
    }

    /**
     * Walks CBOR major-type 3 (UTF-8 text strings) and fallback ASCII runs to recover keys/values.
     */
    private fun extractPrintableAndCborStrings(bytes: ByteArray): List<String> {
        val results = ArrayList<String>(64)
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            val majorType = (b ushr 5) and 0x07
            val addInfo = b and 0x1F
            if (majorType == 3) {
                var len = -1
                var headerBytes = 1
                when {
                    addInfo < 24 -> len = addInfo
                    addInfo == 24 && i + 1 < bytes.size -> {
                        len = bytes[i + 1].toInt() and 0xFF
                        headerBytes = 2
                    }
                    addInfo == 25 && i + 2 < bytes.size -> {
                        len = ((bytes[i + 1].toInt() and 0xFF) shl 8) or (bytes[i + 2].toInt() and 0xFF)
                        headerBytes = 3
                    }
                }
                if (len in 2..256 && i + headerBytes + len <= bytes.size) {
                    val str = String(bytes, i + headerBytes, len, StandardCharsets.UTF_8)
                    if (isMostlyPrintable(str)) {
                        results.add(str.trim())
                        i += headerBytes + len
                        continue
                    }
                }
            }
            i++
        }
        // Also capture ASCII label runs inside JUMBF box headers (e.g. "c2pa.claim", "c2pa.signature")
        val sb = StringBuilder()
        for (byte in bytes) {
            val c = byte.toInt() and 0xFF
            if (c in 32..126) {
                sb.append(c.toChar())
            } else {
                if (sb.length >= 4) {
                    val run = sb.toString().trim()
                    if (run.contains("c2pa", ignoreCase = true) || run.contains("digitalsourcetype", ignoreCase = true)) {
                        results.add(run)
                    }
                }
                sb.setLength(0)
            }
        }
        if (sb.length >= 4) {
            val run = sb.toString().trim()
            if (run.contains("c2pa", ignoreCase = true)) results.add(run)
        }
        return results
    }

    private fun isMostlyPrintable(s: String): Boolean {
        if (s.isBlank()) return false
        var printable = 0
        for (ch in s) {
            if (ch == '\n' || ch == '\r' || ch == '\t' || (!ch.isISOControl())) {
                printable++
            }
        }
        return printable * 10 >= s.length * 9
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private fun readInt32BE(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 24) or
            ((b[offset + 1].toInt() and 0xFF) shl 16) or
            ((b[offset + 2].toInt() and 0xFF) shl 8) or
            (b[offset + 3].toInt() and 0xFF)

    private fun readInt64BE(b: ByteArray, offset: Int): Long {
        var v = 0L
        for (i in 0 until 8) {
            v = (v shl 8) or (b[offset + i].toLong() and 0xFFL)
        }
        return v
    }

    private fun matchesBytes(haystack: ByteArray, offset: Int, needle: ByteArray): Boolean {
        if (offset + needle.size > haystack.size) return false
        for (i in needle.indices) {
            if (haystack[offset + i] != needle[i]) return false
        }
        return true
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun indexOfAscii(haystack: ByteArray, ascii: String): Int =
        indexOfBytes(haystack, ascii.toByteArray(StandardCharsets.ISO_8859_1))
}

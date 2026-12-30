package com.amresalehin.emre.files.telegram

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Self-contained ISO/IEC 18004 QR Code (Byte mode, ECC Level L, Versions 1..10)
 * renderer for Telegram QR login links (`tg://login?token=...`) with zero external dependencies.
 */
@Composable
internal fun TelegramQrCodeBox(
    content: String,
    size: Dp = 210.dp,
    modifier: Modifier = Modifier
) {
    val matrix = remember(content) {
        runCatching { PureKotlinQrEncoder.encode(content) }.getOrNull()
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(14.dp)
    ) {
        if (matrix != null) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val n = matrix.size
                if (n <= 0) return@Canvas
                val cell = minOf(this.size.width, this.size.height) / n.toFloat()
                val offsetX = (this.size.width - cell * n) / 2f
                val offsetY = (this.size.height - cell * n) / 2f
                for (r in 0 until n) {
                    val row = matrix[r]
                    for (c in 0 until n) {
                        if (row[c]) {
                            drawRect(
                                color = Color.Black,
                                topLeft = Offset(offsetX + c * cell, offsetY + r * cell),
                                size = Size(cell + 0.5f, cell + 0.5f)
                            )
                        }
                    }
                }
            }
        }
    }
}

internal object PureKotlinQrEncoder {

    private data class VersionSpec(
        val version: Int,
        val totalCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val numBlocks: Int,
        val alignmentCenters: IntArray
    ) {
        val dataCodewords: Int get() = totalCodewords - ecCodewordsPerBlock * numBlocks
        val size: Int get() = version * 4 + 17
    }

    // ECC Level L specifications for Versions 1..10 (up to 271 UTF-8 bytes)
    private val SPECS_L = arrayOf(
        VersionSpec(1, 26, 7, 1, intArrayOf()),
        VersionSpec(2, 44, 10, 1, intArrayOf(6, 18)),
        VersionSpec(3, 70, 15, 1, intArrayOf(6, 22)),
        VersionSpec(4, 100, 20, 1, intArrayOf(6, 26)),
        VersionSpec(5, 134, 26, 1, intArrayOf(6, 30)),
        VersionSpec(6, 172, 18, 2, intArrayOf(6, 34)),
        VersionSpec(7, 196, 20, 2, intArrayOf(6, 22, 38)),
        VersionSpec(8, 242, 24, 2, intArrayOf(6, 24, 42)),
        VersionSpec(9, 292, 30, 2, intArrayOf(6, 26, 46)),
        VersionSpec(10, 346, 18, 4, intArrayOf(6, 28, 50))
    )

    fun encode(text: String): Array<BooleanArray> {
        val payload = text.toByteArray(Charsets.UTF_8)
        val spec = SPECS_L.firstOrNull { s ->
            val lenBits = if (s.version <= 9) 8 else 16
            val neededBits = 4 + lenBits + payload.size * 8
            neededBits <= s.dataCodewords * 8
        } ?: throw IllegalArgumentException("QR payload too large (${payload.size} bytes)")

        val dataBytes = buildDataCodewords(payload, spec)
        val allCodewords = interleaveWithEcc(dataBytes, spec)

        val n = spec.size
        val modules = Array(n) { BooleanArray(n) }
        val isFunction = Array(n) { BooleanArray(n) }

        drawFunctionPatterns(spec, modules, isFunction)
        drawCodewords(allCodewords, modules, isFunction)

        // Pick mask (0..7) with lowest penalty score
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        for (mask in 0..7) {
            applyMask(mask, modules, isFunction)
            drawFormatBits(mask, modules, isFunction)
            val penalty = computePenalty(modules)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
            }
            applyMask(mask, modules, isFunction) // unapply
        }
        applyMask(bestMask, modules, isFunction)
        drawFormatBits(bestMask, modules, isFunction)
        if (spec.version >= 7) {
            drawVersionBits(spec.version, modules, isFunction)
        }
        return modules
    }

    private fun buildDataCodewords(payload: ByteArray, spec: VersionSpec): ByteArray {
        val bits = ArrayList<Int>(spec.dataCodewords * 8)
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bits.add((value ushr i) and 1)
            }
        }
        // Mode indicator: Byte = 0100
        appendBits(0b0100, 4)
        // Character count indicator
        appendBits(payload.size, if (spec.version <= 9) 8 else 16)
        for (b in payload) {
            appendBits(b.toInt() and 0xFF, 8)
        }
        val capacityBits = spec.dataCodewords * 8
        val terminator = minOf(4, capacityBits - bits.size)
        repeat(terminator) { bits.add(0) }
        while (bits.size % 8 != 0) bits.add(0)

        val out = ByteArray(spec.dataCodewords)
        var byteIdx = 0
        var i = 0
        while (i < bits.size) {
            var v = 0
            for (j in 0 until 8) {
                v = (v shl 1) or bits[i + j]
            }
            out[byteIdx++] = v.toByte()
            i += 8
        }
        var padToggle = false
        while (byteIdx < out.size) {
            out[byteIdx++] = (if (padToggle) 0x11 else 0xEC).toByte()
            padToggle = !padToggle
        }
        return out
    }

    private fun interleaveWithEcc(data: ByteArray, spec: VersionSpec): ByteArray {
        val numBlocks = spec.numBlocks
        val ecLen = spec.ecCodewordsPerBlock
        val shortBlockDataLen = data.size / numBlocks
        val numLongBlocks = data.size % numBlocks
        val numShortBlocks = numBlocks - numLongBlocks

        val genPoly = rsGeneratorPoly(ecLen)
        val dataBlocks = ArrayList<ByteArray>(numBlocks)
        val eccBlocks = ArrayList<ByteArray>(numBlocks)

        var offset = 0
        for (b in 0 until numBlocks) {
            val blockLen = shortBlockDataLen + if (b >= numShortBlocks) 1 else 0
            val block = data.copyOfRange(offset, offset + blockLen)
            offset += blockLen
            dataBlocks.add(block)
            eccBlocks.add(rsComputeRemainder(block, genPoly))
        }

        val result = ByteArray(spec.totalCodewords)
        var outIdx = 0
        val maxDataLen = shortBlockDataLen + if (numLongBlocks > 0) 1 else 0
        for (i in 0 until maxDataLen) {
            for (b in 0 until numBlocks) {
                if (i < dataBlocks[b].size) {
                    result[outIdx++] = dataBlocks[b][i]
                }
            }
        }
        for (i in 0 until ecLen) {
            for (b in 0 until numBlocks) {
                result[outIdx++] = eccBlocks[b][i]
            }
        }
        return result
    }

    private fun rsMultiply(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z
    }

    private fun rsGeneratorPoly(degree: Int): IntArray {
        val coeffs = IntArray(degree)
        coeffs[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in 0 until degree) {
                coeffs[j] = rsMultiply(coeffs[j], root)
                if (j + 1 < degree) {
                    coeffs[j] = coeffs[j] xor coeffs[j + 1]
                }
            }
            root = rsMultiply(root, 0x02)
        }
        return coeffs
    }

    private fun rsComputeRemainder(data: ByteArray, gen: IntArray): ByteArray {
        val rem = IntArray(gen.size)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, rem.size - 1)
            rem[rem.size - 1] = 0
            for (j in gen.indices) {
                rem[j] = rem[j] xor rsMultiply(gen[j], factor)
            }
        }
        return ByteArray(rem.size) { rem[it].toByte() }
    }

    private fun setFunc(
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        r: Int,
        c: Int,
        dark: Boolean
    ) {
        if (r in modules.indices && c in modules.indices) {
            modules[r][c] = dark
            isFunction[r][c] = true
        }
    }

    private fun drawFunctionPatterns(
        spec: VersionSpec,
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val n = spec.size
        // Timing patterns
        for (i in 0 until n) {
            setFunc(modules, isFunction, 6, i, i % 2 == 0)
            setFunc(modules, isFunction, i, 6, i % 2 == 0)
        }
        // Finder patterns + separators
        drawFinderPattern(modules, isFunction, 3, 3)
        drawFinderPattern(modules, isFunction, 3, n - 4)
        drawFinderPattern(modules, isFunction, n - 4, 3)

        // Alignment patterns
        val centers = spec.alignmentCenters
        for (i in centers.indices) {
            for (j in centers.indices) {
                val isCorner = (i == 0 && j == 0) ||
                    (i == 0 && j == centers.lastIndex) ||
                    (i == centers.lastIndex && j == 0)
                if (!isCorner) {
                    drawAlignmentPattern(modules, isFunction, centers[i], centers[j])
                }
            }
        }

        // Reserve format info + dark module
        drawFormatBits(0, modules, isFunction)
        if (spec.version >= 7) {
            drawVersionBits(spec.version, modules, isFunction)
        }
    }

    private fun drawFinderPattern(
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        centerR: Int,
        centerC: Int
    ) {
        for (dr in -4..4) {
            for (dc in -4..4) {
                val dist = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc))
                val dark = dist != 2 && dist != 4
                setFunc(modules, isFunction, centerR + dr, centerC + dc, dark)
            }
        }
    }

    private fun drawAlignmentPattern(
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        centerR: Int,
        centerC: Int
    ) {
        for (dr in -2..2) {
            for (dc in -2..2) {
                val dark = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc)) != 1
                setFunc(modules, isFunction, centerR + dr, centerC + dc, dark)
            }
        }
    }

    private fun drawFormatBits(
        mask: Int,
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val n = modules.size
        // ECC Level L format bits = 01
        val data = (0b01 shl 3) or mask
        var rem = data
        repeat(10) {
            rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        for (i in 0..5) setFunc(modules, isFunction, 8, i, ((bits ushr i) and 1) != 0)
        setFunc(modules, isFunction, 8, 7, ((bits ushr 6) and 1) != 0)
        setFunc(modules, isFunction, 8, 8, ((bits ushr 7) and 1) != 0)
        setFunc(modules, isFunction, 7, 8, ((bits ushr 8) and 1) != 0)
        for (i in 9..14) setFunc(modules, isFunction, 14 - i, 8, ((bits ushr i) and 1) != 0)

        for (i in 0..7) setFunc(modules, isFunction, n - 1 - i, 8, ((bits ushr i) and 1) != 0)
        for (i in 8..14) setFunc(modules, isFunction, 8, n - 15 + i, ((bits ushr i) and 1) != 0)
        setFunc(modules, isFunction, n - 8, 8, true) // Dark module
    }

    private fun drawVersionBits(
        version: Int,
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val n = modules.size
        var rem = version
        repeat(12) {
            rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
        }
        val bits = (version shl 12) or rem
        for (i in 0 until 18) {
            val bit = ((bits ushr i) and 1) != 0
            val a = n - 11 + (i % 3)
            val b = i / 3
            setFunc(modules, isFunction, a, b, bit)
            setFunc(modules, isFunction, b, a, bit)
        }
    }

    private fun drawCodewords(
        codewords: ByteArray,
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val n = modules.size
        var bitIdx = 0
        var right = n - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until n) {
                for (j in 0..1) {
                    val c = right - j
                    val upward = ((right + 1) and 2) == 0
                    val r = if (upward) n - 1 - vert else vert
                    if (!isFunction[r][c] && bitIdx < codewords.size * 8) {
                        val dark = ((codewords[bitIdx ushr 3].toInt() ushr (7 - (bitIdx and 7))) and 1) != 0
                        modules[r][c] = dark
                        bitIdx++
                    }
                }
            }
            right -= 2
        }
    }

    private fun applyMask(
        mask: Int,
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val n = modules.size
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (isFunction[r][c]) continue
                val invert = when (mask) {
                    0 -> (r + c) % 2 == 0
                    1 -> r % 2 == 0
                    2 -> c % 3 == 0
                    3 -> (r + c) % 3 == 0
                    4 -> (r / 2 + c / 3) % 2 == 0
                    5 -> (r * c) % 2 + (r * c) % 3 == 0
                    6 -> ((r * c) % 2 + (r * c) % 3) % 2 == 0
                    7 -> ((r + c) % 2 + (r * c) % 3) % 2 == 0
                    else -> false
                }
                if (invert) modules[r][c] = !modules[r][c]
            }
        }
    }

    private fun computePenalty(modules: Array<BooleanArray>): Int {
        val n = modules.size
        var penalty = 0
        // Rule 1: runs of 5+ same color
        for (r in 0 until n) {
            var runColor = modules[r][0]
            var runLen = 1
            for (c in 1 until n) {
                if (modules[r][c] == runColor) {
                    runLen++
                    if (runLen == 5) penalty += 3 else if (runLen > 5) penalty += 1
                } else {
                    runColor = modules[r][c]
                    runLen = 1
                }
            }
        }
        for (c in 0 until n) {
            var runColor = modules[0][c]
            var runLen = 1
            for (r in 1 until n) {
                if (modules[r][c] == runColor) {
                    runLen++
                    if (runLen == 5) penalty += 3 else if (runLen > 5) penalty += 1
                } else {
                    runColor = modules[r][c]
                    runLen = 1
                }
            }
        }
        // Rule 2: 2x2 blocks
        for (r in 0 until n - 1) {
            for (c in 0 until n - 1) {
                val color = modules[r][c]
                if (color == modules[r][c + 1] && color == modules[r + 1][c] && color == modules[r + 1][c + 1]) {
                    penalty += 3
                }
            }
        }
        return penalty
    }
}

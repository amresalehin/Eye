package com.amresalehin.emregallery.files.duplicates

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import kotlin.coroutines.coroutineContext
import com.amresalehin.emregallery.files.converter.*
import com.amresalehin.emregallery.files.disktree.*

/**
 * High-speed hashing, BK-Tree perceptual indexing, magic-byte sniffing, and
 * lock-free multi-core coroutine parallelism inspired by Czkawka Core.
 */
object FastHashPrimitives {

    private const val STREAM_BUFFER_SIZE = 128 * 1024 // 128 KB reusable per-worker buffer
    private const val PREHASH_CHUNK_BYTES = 4096

    fun workerCount(): Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)

    /**
     * Lock-free multi-core parallel map over [items] using [workerCount] coroutines on Dispatchers.IO.
     * Avoids Channel contention and supports instant cooperative cancellation.
     */
    suspend fun <T, R> parallelMap(
        items: List<T>,
        concurrency: Int = workerCount(),
        transform: suspend (index: Int, item: T) -> R
    ): List<R> {
        if (items.isEmpty()) return emptyList()
        if (items.size == 1 || concurrency <= 1) {
            return items.mapIndexed { idx, item ->
                coroutineContext.ensureActive()
                transform(idx, item)
            }
        }
        val results = arrayOfNulls<Any?>(items.size)
        val cursor = AtomicInteger(0)
        val workers = concurrency.coerceAtMost(items.size)

        coroutineScope {
            List(workers) {
                async(Dispatchers.IO) {
                    while (true) {
                        coroutineContext.ensureActive()
                        val idx = cursor.getAndIncrement()
                        if (idx >= items.size) break
                        results[idx] = transform(idx, items[idx])
                    }
                }
            }.awaitAll()
        }

        @Suppress("UNCHECKED_CAST")
        return results.asList() as List<R>
    }

    // -------------------------------------------------------------------------
    // Prehash & Full-File Streaming Hashes
    // -------------------------------------------------------------------------

    fun computePrehash(file: File, algorithm: DuplicateHashAlgorithm): String? = runCatching {
        val len = file.length()
        if (len <= PREHASH_CHUNK_BYTES * 2L) {
            return@runCatching computeFullHash(file, algorithm)
        }
        val head = ByteArray(PREHASH_CHUNK_BYTES)
        val tail = ByteArray(PREHASH_CHUNK_BYTES)
        RandomAccessFile(file, "r").use { raf ->
            raf.readFully(head)
            raf.seek(len - PREHASH_CHUNK_BYTES)
            raf.readFully(tail)
        }
        hashChunks(algorithm, head, tail)
    }.getOrNull()

    fun computeFullHash(file: File, algorithm: DuplicateHashAlgorithm): String? = runCatching {
        val buf = ByteArray(STREAM_BUFFER_SIZE)
        when (algorithm) {
            DuplicateHashAlgorithm.BLAKE3 -> {
                val hasher = Blake3Hasher()
                FileInputStream(file).use { input ->
                    var read = input.read(buf)
                    while (read != -1) {
                        hasher.update(buf, 0, read)
                        read = input.read(buf)
                    }
                }
                hasher.digestHex()
            }
            DuplicateHashAlgorithm.XXH64 -> {
                val hasher = XxHash64()
                FileInputStream(file).use { input ->
                    var read = input.read(buf)
                    while (read != -1) {
                        hasher.update(buf, 0, read)
                        read = input.read(buf)
                    }
                }
                "%016x".format(Locale.US, hasher.digest())
            }
            DuplicateHashAlgorithm.CRC32 -> {
                val crc = CRC32()
                FileInputStream(file).use { input ->
                    var read = input.read(buf)
                    while (read != -1) {
                        crc.update(buf, 0, read)
                        read = input.read(buf)
                    }
                }
                "%08x".format(Locale.US, crc.value)
            }
            DuplicateHashAlgorithm.SHA256,
            DuplicateHashAlgorithm.SHA1,
            DuplicateHashAlgorithm.MD5 -> {
                val md = MessageDigest.getInstance(
                    when (algorithm) {
                        DuplicateHashAlgorithm.SHA256 -> "SHA-256"
                        DuplicateHashAlgorithm.SHA1 -> "SHA-1"
                        else -> "MD5"
                    }
                )
                FileInputStream(file).use { input ->
                    var read = input.read(buf)
                    while (read != -1) {
                        md.update(buf, 0, read)
                        read = input.read(buf)
                    }
                }
                toHex(md.digest())
            }
        }
    }.getOrNull()

    fun hashChunks(algorithm: DuplicateHashAlgorithm, vararg chunks: ByteArray): String = when (algorithm) {
        DuplicateHashAlgorithm.BLAKE3 -> {
            val hasher = Blake3Hasher()
            chunks.forEach { hasher.update(it, 0, it.size) }
            hasher.digestHex()
        }
        DuplicateHashAlgorithm.XXH64 -> {
            val hasher = XxHash64()
            chunks.forEach { hasher.update(it, 0, it.size) }
            "%016x".format(Locale.US, hasher.digest())
        }
        DuplicateHashAlgorithm.CRC32 -> {
            val crc = CRC32()
            chunks.forEach { crc.update(it) }
            "%08x".format(Locale.US, crc.value)
        }
        DuplicateHashAlgorithm.SHA256,
        DuplicateHashAlgorithm.SHA1,
        DuplicateHashAlgorithm.MD5 -> {
            val md = MessageDigest.getInstance(
                when (algorithm) {
                    DuplicateHashAlgorithm.SHA256 -> "SHA-256"
                    DuplicateHashAlgorithm.SHA1 -> "SHA-1"
                    else -> "MD5"
                }
            )
            chunks.forEach { md.update(it) }
            toHex(md.digest())
        }
    }

    private fun toHex(bytes: ByteArray): String {
        val hexChars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hexChars[i * 2] = digits[v ushr 4]
            hexChars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hexChars)
    }

    // -------------------------------------------------------------------------
    // Pure-Kotlin Streaming XXH64 (zero-allocation inner loop, Czkawka-fast)
    // -------------------------------------------------------------------------

    class XxHash64(private val seed: Long = 0L) {
        private var v1 = seed + PRIME64_1 + PRIME64_2
        private var v2 = seed + PRIME64_2
        private var v3 = seed
        private var v4 = seed - PRIME64_1
        private var totalLen = 0L
        private val mem = ByteArray(32)
        private var memSize = 0

        fun update(data: ByteArray, offset: Int, length: Int) {
            if (length <= 0) return
            totalLen += length
            var p = offset
            val end = offset + length

            if (memSize + length < 32) {
                System.arraycopy(data, p, mem, memSize, length)
                memSize += length
                return
            }

            if (memSize > 0) {
                val fill = 32 - memSize
                System.arraycopy(data, p, mem, memSize, fill)
                v1 = round(v1, readLe64(mem, 0))
                v2 = round(v2, readLe64(mem, 8))
                v3 = round(v3, readLe64(mem, 16))
                v4 = round(v4, readLe64(mem, 24))
                p += fill
                memSize = 0
            }

            val limit = end - 32
            while (p <= limit) {
                v1 = round(v1, readLe64(data, p))
                v2 = round(v2, readLe64(data, p + 8))
                v3 = round(v3, readLe64(data, p + 16))
                v4 = round(v4, readLe64(data, p + 24))
                p += 32
            }

            if (p < end) {
                memSize = end - p
                System.arraycopy(data, p, mem, 0, memSize)
            }
        }

        fun digest(): Long {
            var h64 = if (totalLen >= 32) {
                var acc = java.lang.Long.rotateLeft(v1, 1) +
                    java.lang.Long.rotateLeft(v2, 7) +
                    java.lang.Long.rotateLeft(v3, 12) +
                    java.lang.Long.rotateLeft(v4, 18)
                acc = mergeRound(acc, v1)
                acc = mergeRound(acc, v2)
                acc = mergeRound(acc, v3)
                mergeRound(acc, v4)
            } else {
                seed + PRIME64_5
            }

            h64 += totalLen

            var p = 0
            while (p + 8 <= memSize) {
                val k1 = round(0L, readLe64(mem, p))
                h64 = h64 xor k1
                h64 = java.lang.Long.rotateLeft(h64, 27) * PRIME64_1 + PRIME64_4
                p += 8
            }
            if (p + 4 <= memSize) {
                h64 = h64 xor ((readLe32(mem, p).toLong() and 0xFFFFFFFFL) * PRIME64_1)
                h64 = java.lang.Long.rotateLeft(h64, 23) * PRIME64_2 + PRIME64_3
                p += 4
            }
            while (p < memSize) {
                h64 = h64 xor ((mem[p].toLong() and 0xFFL) * PRIME64_5)
                h64 = java.lang.Long.rotateLeft(h64, 11) * PRIME64_1
                p++
            }

            h64 = h64 xor (h64 ushr 33)
            h64 *= PRIME64_2
            h64 = h64 xor (h64 ushr 29)
            h64 *= PRIME64_3
            h64 = h64 xor (h64 ushr 32)
            return h64
        }

        companion object {
            private const val PRIME64_1 = -7046029288634856825L // 0x9E3779B185EBCA87
            private const val PRIME64_2 = -4417276706812531889L // 0xC2B2AE3D27D4EB4F
            private const val PRIME64_3 = 1609587929392839161L  // 0x165667B19E3779F9
            private const val PRIME64_4 = -8796714831421723037L // 0x85EBCA77C2B2AE63
            private const val PRIME64_5 = 2870177450012600261L  // 0x27D4EB2F165667C5

            private fun round(acc: Long, input: Long): Long {
                var a = acc + input * PRIME64_2
                a = java.lang.Long.rotateLeft(a, 31)
                return a * PRIME64_1
            }

            private fun mergeRound(acc: Long, value: Long): Long {
                val v = round(0L, value)
                return (acc xor v) * PRIME64_1 + PRIME64_4
            }

            private fun readLe32(b: ByteArray, o: Int): Int =
                (b[o].toInt() and 0xFF) or
                    ((b[o + 1].toInt() and 0xFF) shl 8) or
                    ((b[o + 2].toInt() and 0xFF) shl 16) or
                    ((b[o + 3].toInt() and 0xFF) shl 24)

            private fun readLe64(b: ByteArray, o: Int): Long =
                (b[o].toLong() and 0xFFL) or
                    ((b[o + 1].toLong() and 0xFFL) shl 8) or
                    ((b[o + 2].toLong() and 0xFFL) shl 16) or
                    ((b[o + 3].toLong() and 0xFFL) shl 24) or
                    ((b[o + 4].toLong() and 0xFFL) shl 32) or
                    ((b[o + 5].toLong() and 0xFFL) shl 40) or
                    ((b[o + 6].toLong() and 0xFFL) shl 48) or
                    ((b[o + 7].toLong() and 0xFFL) shl 56)
        }
    }

    // -------------------------------------------------------------------------
    // Pure-Kotlin Official BLAKE3 (256-bit cryptographic hash, Czkawka default)
    // -------------------------------------------------------------------------

    class Blake3Hasher {
        private val cvStack = Array(54) { IntArray(8) }
        private var cvStackLen = 0
        private var chunkCv = IV.copyOf()
        private var chunkCounter = 0L
        private val block = ByteArray(BLOCK_LEN)
        private var blockLen = 0
        private var blocksCompressed = 0

        fun update(input: ByteArray, offset: Int, length: Int) {
            var pos = offset
            val end = offset + length
            while (pos < end) {
                if (chunkLen() == CHUNK_LEN) {
                    val cv = finalizeChunkOutput().chainingValue()
                    val totalChunks = chunkCounter + 1L
                    addChunkChainingValue(cv, totalChunks)
                    chunkCv = IV.copyOf()
                    chunkCounter = totalChunks
                    blockLen = 0
                    blocksCompressed = 0
                }
                val want = CHUNK_LEN - chunkLen()
                val take = minOf(want, end - pos)
                updateChunk(input, pos, take)
                pos += take
            }
        }

        fun digestHex(): String {
            var out = finalizeChunkOutput()
            var parentNodesRemaining = cvStackLen
            while (parentNodesRemaining > 0) {
                parentNodesRemaining--
                out = parentOutput(cvStack[parentNodesRemaining], out.chainingValue())
            }
            val words = compress(out.inputCv, out.blockWords, 0L, out.blockLen, out.flags or ROOT)
            val bytes = ByteArray(32)
            for (i in 0 until 8) {
                val w = words[i]
                bytes[i * 4] = (w and 0xFF).toByte()
                bytes[i * 4 + 1] = ((w ushr 8) and 0xFF).toByte()
                bytes[i * 4 + 2] = ((w ushr 16) and 0xFF).toByte()
                bytes[i * 4 + 3] = ((w ushr 24) and 0xFF).toByte()
            }
            return toHex(bytes)
        }

        private fun chunkLen(): Int = BLOCK_LEN * blocksCompressed + blockLen

        private fun updateChunk(input: ByteArray, offset: Int, length: Int) {
            var pos = offset
            val end = offset + length
            while (pos < end) {
                if (blockLen == BLOCK_LEN) {
                    val words = bytesToWords(block)
                    val flags = if (blocksCompressed == 0) CHUNK_START else 0
                    chunkCv = first8(compress(chunkCv, words, chunkCounter, BLOCK_LEN, flags))
                    blocksCompressed++
                    block.fill(0)
                    blockLen = 0
                }
                val take = minOf(BLOCK_LEN - blockLen, end - pos)
                System.arraycopy(input, pos, block, blockLen, take)
                blockLen += take
                pos += take
            }
        }

        private fun finalizeChunkOutput(): Output {
            val padded = ByteArray(BLOCK_LEN)
            System.arraycopy(block, 0, padded, 0, blockLen)
            val flags = (if (blocksCompressed == 0) CHUNK_START else 0) or CHUNK_END
            return Output(chunkCv, bytesToWords(padded), chunkCounter, blockLen, flags)
        }

        private fun addChunkChainingValue(firstCv: IntArray, totalChunksInit: Long) {
            var newCv = firstCv
            var totalChunks = totalChunksInit
            while ((totalChunks and 1L) == 0L) {
                cvStackLen--
                newCv = parentOutput(cvStack[cvStackLen], newCv).chainingValue()
                totalChunks = totalChunks ushr 1
            }
            cvStack[cvStackLen] = newCv
            cvStackLen++
        }

        private fun parentOutput(leftCv: IntArray, rightCv: IntArray): Output {
            val words = IntArray(16)
            System.arraycopy(leftCv, 0, words, 0, 8)
            System.arraycopy(rightCv, 0, words, 8, 8)
            return Output(IV, words, 0L, BLOCK_LEN, PARENT)
        }

        private class Output(
            val inputCv: IntArray,
            val blockWords: IntArray,
            val counter: Long,
            val blockLen: Int,
            val flags: Int
        ) {
            fun chainingValue(): IntArray = first8(compress(inputCv, blockWords, counter, blockLen, flags))
        }

        companion object {
            private const val BLOCK_LEN = 64
            private const val CHUNK_LEN = 1024
            private const val CHUNK_START = 1
            private const val CHUNK_END = 2
            private const val PARENT = 4
            private const val ROOT = 8

            private val IV = intArrayOf(
                0x6A09E667, 0xBB67AE85.toInt(), 0x3C6EF372, 0xA54FF53A.toInt(),
                0x510E527F, 0x9B05688C.toInt(), 0x1F83D9AB, 0x5BE0CD19
            )

            private val MSG_PERMUTATION = intArrayOf(
                2, 6, 3, 10, 7, 0, 4, 13, 1, 11, 12, 5, 9, 14, 15, 8
            )

            private fun first8(state: IntArray): IntArray = state.copyOf(8)

            private fun bytesToWords(b: ByteArray): IntArray {
                val out = IntArray(16)
                for (i in 0 until 16) {
                    val o = i * 4
                    out[i] = (b[o].toInt() and 0xFF) or
                        ((b[o + 1].toInt() and 0xFF) shl 8) or
                        ((b[o + 2].toInt() and 0xFF) shl 16) or
                        ((b[o + 3].toInt() and 0xFF) shl 24)
                }
                return out
            }

            private fun g(s: IntArray, a: Int, b: Int, c: Int, d: Int, mx: Int, my: Int) {
                s[a] = s[a] + s[b] + mx
                s[d] = Integer.rotateRight(s[d] xor s[a], 16)
                s[c] = s[c] + s[d]
                s[b] = Integer.rotateRight(s[b] xor s[c], 12)
                s[a] = s[a] + s[b] + my
                s[d] = Integer.rotateRight(s[d] xor s[a], 8)
                s[c] = s[c] + s[d]
                s[b] = Integer.rotateRight(s[b] xor s[c], 7)
            }

            private fun round(s: IntArray, m: IntArray) {
                g(s, 0, 4, 8, 12, m[0], m[1])
                g(s, 1, 5, 9, 13, m[2], m[3])
                g(s, 2, 6, 10, 14, m[4], m[5])
                g(s, 3, 7, 11, 15, m[6], m[7])
                g(s, 0, 5, 10, 15, m[8], m[9])
                g(s, 1, 6, 11, 12, m[10], m[11])
                g(s, 2, 7, 8, 13, m[12], m[13])
                g(s, 3, 4, 9, 14, m[14], m[15])
            }

            private fun permute(m: IntArray): IntArray {
                val out = IntArray(16)
                for (i in 0 until 16) out[i] = m[MSG_PERMUTATION[i]]
                return out
            }

            private fun compress(
                cv: IntArray,
                blockWords: IntArray,
                counter: Long,
                blockLen: Int,
                flags: Int
            ): IntArray {
                val state = intArrayOf(
                    cv[0], cv[1], cv[2], cv[3], cv[4], cv[5], cv[6], cv[7],
                    IV[0], IV[1], IV[2], IV[3],
                    counter.toInt(), (counter ushr 32).toInt(), blockLen, flags
                )
                var m = blockWords
                round(state, m); m = permute(m)
                round(state, m); m = permute(m)
                round(state, m); m = permute(m)
                round(state, m); m = permute(m)
                round(state, m); m = permute(m)
                round(state, m); m = permute(m)
                round(state, m)

                for (i in 0 until 8) {
                    state[i] = state[i] xor state[i + 8]
                    state[i + 8] = state[i + 8] xor cv[i]
                }
                return state
            }
        }
    }

    // -------------------------------------------------------------------------
    // BK-Tree for Sub-Linear Hamming-Space Clustering (scales to 50k+ images)
    // -------------------------------------------------------------------------

    class HammingBkTree {
        private class Node(val hash: Long) {
            val indices = ArrayList<Int>(2)
            val children = HashMap<Int, Node>(4)
        }

        private var root: Node? = null

        fun add(hash: Long, itemIndex: Int) {
            val r = root
            if (r == null) {
                root = Node(hash).apply { indices += itemIndex }
                return
            }
            var cur: Node = r
            while (true) {
                val dist = java.lang.Long.bitCount(hash xor cur.hash)
                if (dist == 0) {
                    cur.indices += itemIndex
                    return
                }
                val next = cur.children[dist]
                if (next == null) {
                    cur.children[dist] = Node(hash).apply { indices += itemIndex }
                    return
                }
                cur = next
            }
        }

        fun queryWithin(hash: Long, maxDistance: Int, onMatch: (itemIndex: Int, distance: Int) -> Unit) {
            val r = root ?: return
            val stack = ArrayDeque<Node>()
            stack.addLast(r)
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                val dist = java.lang.Long.bitCount(hash xor node.hash)
                if (dist <= maxDistance) {
                    for (idx in node.indices) {
                        onMatch(idx, dist)
                    }
                }
                val minD = (dist - maxDistance).coerceAtLeast(1)
                val maxD = dist + maxDistance
                for ((edgeDist, child) in node.children) {
                    if (edgeDist in minD..maxD) {
                        stack.addLast(child)
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Multi-Algorithm Perceptual Image Hashing (64-bit)
    // -------------------------------------------------------------------------

    fun computePerceptualHash64(file: File, algorithm: ImageHashAlgorithm): Long? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= 32 && bounds.outHeight / (sampleSize * 2) >= 32) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@runCatching null
        try {
            computePerceptualHash64(decoded, algorithm)
        } finally {
            decoded.recycle()
        }
    }.getOrNull()

    fun computePerceptualHash64(bitmap: Bitmap, algorithm: ImageHashAlgorithm): Long {
        return when (algorithm) {
            ImageHashAlgorithm.GRADIENT -> {
                val scaled = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
                try {
                    var hash = 0L
                    var bit = 0
                    for (y in 0 until 8) {
                        for (x in 0 until 8) {
                            if (luma(scaled.getPixel(x, y)) > luma(scaled.getPixel(x + 1, y))) {
                                hash = hash or (1L shl bit)
                            }
                            bit++
                        }
                    }
                    hash
                } finally {
                    if (scaled !== bitmap) scaled.recycle()
                }
            }
            ImageHashAlgorithm.VERT_GRADIENT -> {
                val scaled = Bitmap.createScaledBitmap(bitmap, 8, 9, true)
                try {
                    var hash = 0L
                    var bit = 0
                    for (y in 0 until 8) {
                        for (x in 0 until 8) {
                            if (luma(scaled.getPixel(x, y)) > luma(scaled.getPixel(x, y + 1))) {
                                hash = hash or (1L shl bit)
                            }
                            bit++
                        }
                    }
                    hash
                } finally {
                    if (scaled !== bitmap) scaled.recycle()
                }
            }
            ImageHashAlgorithm.DOUBLE_GRADIENT -> {
                // 32 bits horizontal (5x8 -> 4x8=32) + 32 bits vertical (8x5 -> 8x4=32)
                val scaledH = Bitmap.createScaledBitmap(bitmap, 5, 8, true)
                val scaledV = Bitmap.createScaledBitmap(bitmap, 8, 5, true)
                try {
                    var hash = 0L
                    var bit = 0
                    for (y in 0 until 8) {
                        for (x in 0 until 4) {
                            if (luma(scaledH.getPixel(x, y)) > luma(scaledH.getPixel(x + 1, y))) {
                                hash = hash or (1L shl bit)
                            }
                            bit++
                        }
                    }
                    for (y in 0 until 4) {
                        for (x in 0 until 8) {
                            if (luma(scaledV.getPixel(x, y)) > luma(scaledV.getPixel(x, y + 1))) {
                                hash = hash or (1L shl bit)
                            }
                            bit++
                        }
                    }
                    hash
                } finally {
                    if (scaledH !== bitmap) scaledH.recycle()
                    if (scaledV !== bitmap) scaledV.recycle()
                }
            }
            ImageHashAlgorithm.MEAN -> {
                val scaled = Bitmap.createScaledBitmap(bitmap, 8, 8, true)
                try {
                    val lumas = IntArray(64)
                    var sum = 0
                    for (y in 0 until 8) {
                        for (x in 0 until 8) {
                            val l = luma(scaled.getPixel(x, y))
                            lumas[y * 8 + x] = l
                            sum += l
                        }
                    }
                    val avg = sum / 64
                    var hash = 0L
                    for (i in 0 until 64) {
                        if (lumas[i] >= avg) hash = hash or (1L shl i)
                    }
                    hash
                } finally {
                    if (scaled !== bitmap) scaled.recycle()
                }
            }
        }
    }

    private fun luma(pixel: Int): Int {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    // -------------------------------------------------------------------------
    // Magic-Byte Signature Sniffer (for Krokiet Bad Extensions mode)
    // -------------------------------------------------------------------------

    data class DetectedSignature(
        val preferredExtension: String,
        val validExtensions: Set<String>
    )

    fun detectSignature(file: File): DetectedSignature? = runCatching {
        if (!file.exists() || !file.isFile || file.length() < 4L) return@runCatching null
        val header = ByteArray(16)
        val n = FileInputStream(file).use { it.read(header) }
        if (n < 4) return@runCatching null

        fun b(i: Int): Int = header[i].toInt() and 0xFF

        when {
            // JPEG: FF D8 FF
            b(0) == 0xFF && b(1) == 0xD8 && b(2) == 0xFF ->
                DetectedSignature("jpg", setOf("jpg", "jpeg", "jfif", "jpe"))
            // PNG: 89 50 4E 47 0D 0A 1A 0A
            n >= 8 && b(0) == 0x89 && b(1) == 0x50 && b(2) == 0x4E && b(3) == 0x47 ->
                DetectedSignature("png", setOf("png", "apng"))
            // GIF: GIF87a / GIF89a
            n >= 6 && b(0) == 0x47 && b(1) == 0x49 && b(2) == 0x46 && b(3) == 0x38 ->
                DetectedSignature("gif", setOf("gif"))
            // WebP: RIFF....WEBP
            n >= 12 && b(0) == 0x52 && b(1) == 0x49 && b(2) == 0x46 && b(3) == 0x46 &&
                b(8) == 0x57 && b(9) == 0x45 && b(10) == 0x42 && b(11) == 0x50 ->
                DetectedSignature("webp", setOf("webp"))
            // WAV: RIFF....WAVE
            n >= 12 && b(0) == 0x52 && b(1) == 0x49 && b(2) == 0x46 && b(3) == 0x46 &&
                b(8) == 0x57 && b(9) == 0x41 && b(10) == 0x56 && b(11) == 0x45 ->
                DetectedSignature("wav", setOf("wav"))
            // AVI: RIFF....AVI
            n >= 12 && b(0) == 0x52 && b(1) == 0x49 && b(2) == 0x46 && b(3) == 0x46 &&
                b(8) == 0x41 && b(9) == 0x56 && b(10) == 0x49 && b(11) == 0x20 ->
                DetectedSignature("avi", setOf("avi"))
            // PDF: %PDF-
            n >= 5 && b(0) == 0x25 && b(1) == 0x50 && b(2) == 0x44 && b(3) == 0x46 && b(4) == 0x2D ->
                DetectedSignature("pdf", setOf("pdf"))
            // ZIP container (zip, apk, jar, docx, xlsx, pptx, epub, cbz, odt, xapk)
            b(0) == 0x50 && b(1) == 0x4B && (b(2) == 0x03 || b(2) == 0x05) && (b(3) == 0x04 || b(3) == 0x06) ->
                DetectedSignature(
                    "zip",
                    setOf("zip", "apk", "xapk", "apkm", "jar", "docx", "xlsx", "pptx", "epub", "cbz", "odt", "ods", "odp", "aab")
                )
            // RAR: Rar!
            n >= 7 && b(0) == 0x52 && b(1) == 0x61 && b(2) == 0x72 && b(3) == 0x21 ->
                DetectedSignature("rar", setOf("rar", "cbr"))
            // 7z: 37 7A BC AF 27 1C
            n >= 6 && b(0) == 0x37 && b(1) == 0x7A && b(2) == 0xBC && b(3) == 0xAF ->
                DetectedSignature("7z", setOf("7z", "cb7"))
            // GZIP: 1F 8B
            b(0) == 0x1F && b(1) == 0x8B ->
                DetectedSignature("gz", setOf("gz", "tgz", "gzip"))
            // FLAC: fLaC
            b(0) == 0x66 && b(1) == 0x4C && b(2) == 0x61 && b(3) == 0x43 ->
                DetectedSignature("flac", setOf("flac"))
            // OGG: OggS
            b(0) == 0x4F && b(1) == 0x67 && b(2) == 0x67 && b(3) == 0x53 ->
                DetectedSignature("ogg", setOf("ogg", "oga", "ogv", "opus"))
            // MP3: ID3 or frame sync FF FB / FF F3 / FF F2
            (b(0) == 0x49 && b(1) == 0x44 && b(2) == 0x33) ||
                (b(0) == 0xFF && (b(1) == 0xFB || b(1) == 0xF3 || b(1) == 0xF2)) ->
                DetectedSignature("mp3", setOf("mp3"))
            // Matroska / WebM: 1A 45 DF A3
            b(0) == 0x1A && b(1) == 0x45 && b(2) == 0xDF && b(3) == 0xA3 ->
                DetectedSignature("mkv", setOf("mkv", "webm", "mka"))
            // ISO BMFF (ftyp): MP4 / MOV / M4A / HEIC / AVIF / 3GP
            n >= 12 && b(4) == 0x66 && b(5) == 0x74 && b(6) == 0x79 && b(7) == 0x70 -> {
                val brand = String(header, 8, 4, Charsets.US_ASCII).lowercase(Locale.ROOT)
                when {
                    brand.startsWith("heic") || brand.startsWith("heix") || brand == "mif1" ->
                        DetectedSignature("heic", setOf("heic", "heif"))
                    brand.startsWith("avif") || brand == "avis" ->
                        DetectedSignature("avif", setOf("avif"))
                    brand == "m4a " ->
                        DetectedSignature("m4a", setOf("m4a", "mp4", "aac"))
                    brand == "qt  " ->
                        DetectedSignature("mov", setOf("mov", "mp4"))
                    else ->
                        DetectedSignature("mp4", setOf("mp4", "m4v", "m4a", "mov", "3gp", "3g2", "heic", "heif", "avif"))
                }
            }
            // SQLite 3
            n >= 16 && String(header, 0, 15, Charsets.US_ASCII) == "SQLite format 3" ->
                DetectedSignature("db", setOf("db", "sqlite", "sqlite3", "db3"))
            else -> null
        }
    }.getOrNull()
}

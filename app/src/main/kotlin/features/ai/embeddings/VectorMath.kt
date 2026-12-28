package com.amresalehin.emregallery.ai.embeddings

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import com.amresalehin.emregallery.ai.constellation.*

/**
 * Compact per-vector symmetric Int8 quantized embedding (4x smaller than Float32:
 * 50,000 x 768-dim vectors take ~38 MB instead of ~153 MB, with < 0.002 cosine error).
 */
class QuantizedVector(
    val data: ByteArray,
    val scale: Float
) {
    val dim: Int get() = data.size
}

/**
 * Vector math, symmetric Int8 quantization, and compact binary serialization helpers
 * for L2-normalized semantic embeddings stored in SQLite.
 */
object SemanticVectorMath {

    fun l2Normalize(vector: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vector) {
            sumSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-12f || !norm.isFinite()) return FloatArray(vector.size)
        val inv = 1.0f / norm
        return FloatArray(vector.size) { i -> vector[i] * inv }
    }

    /**
     * Dot product of two L2-normalized vectors equals their cosine similarity.
     */
    fun dotProduct(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        val len = a.size
        var sum = 0f
        var i = 0
        while (i < len) {
            sum += a[i] * b[i]
            i++
        }
        return sum
    }

    fun quantizeInt8(normalized: FloatArray): QuantizedVector {
        var maxAbs = 0f
        for (v in normalized) {
            if (!v.isFinite()) {
                return QuantizedVector(ByteArray(normalized.size), 0f)
            }
            val a = abs(v)
            if (a > maxAbs) maxAbs = a
        }
        if (maxAbs <= 1e-12f || !maxAbs.isFinite()) {
            return QuantizedVector(ByteArray(normalized.size), 0f)
        }
        val scale = maxAbs / 127f
        val invScale = 127f / maxAbs
        val out = ByteArray(normalized.size)
        for (i in normalized.indices) {
            out[i] = (normalized[i] * invScale).roundToInt().coerceIn(-127, 127).toByte()
        }
        return QuantizedVector(out, scale)
    }

    fun dequantizeInt8(q: QuantizedVector): FloatArray {
        val out = FloatArray(q.data.size)
        val s = q.scale
        if (s == 0f || !s.isFinite()) return out
        for (i in q.data.indices) {
            out[i] = q.data[i].toInt() * s
        }
        return out
    }

    fun dotProductQuantized(a: QuantizedVector, b: QuantizedVector): Float {
        if (a.data.size != b.data.size || a.data.isEmpty()) return 0f
        val len = a.data.size
        val ab = a.data
        val bb = b.data
        var acc = 0
        var i = 0
        while (i < len) {
            acc += ab[i].toInt() * bb[i].toInt()
            i++
        }
        return acc.toFloat() * (a.scale * b.scale)
    }

    fun dotProductFloatQuantized(a: FloatArray, b: QuantizedVector): Float {
        if (a.size != b.data.size || a.isEmpty()) return 0f
        val len = a.size
        val bb = b.data
        var sum = 0f
        var i = 0
        while (i < len) {
            sum += a[i] * bb[i].toInt()
            i++
        }
        return sum * b.scale
    }

    fun toByteArray(vector: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vector) {
            buf.putFloat(v)
        }
        return buf.array()
    }

    fun fromByteArray(bytes: ByteArray, expectedDim: Int = SemanticSearchConstants.EMBEDDING_DIM): FloatArray? {
        if (expectedDim <= 0 || bytes.size != expectedDim * 4) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(expectedDim) { buf.float }
    }
}

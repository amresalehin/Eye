package com.amresalehin.emregallery.people.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Dedicated vector math algorithms for face embeddings:
 * normalization, cosine distance, and byte buffer serialization.
 */
object FaceVectorMath {

    fun normalize(values: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in values) {
            if (!v.isFinite()) return FloatArray(values.size)
            sumSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(sumSq).toFloat()
        if (!norm.isFinite() || norm <= 1e-12f) return FloatArray(values.size)
        return FloatArray(values.size) { values[it] / norm }
    }

    fun cosineDistance(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return Float.POSITIVE_INFINITY
        var similarity = 0f
        for (i in a.indices) similarity += a[i] * b[i]
        if (!similarity.isFinite()) return Float.POSITIVE_INFINITY
        return (1f - similarity).coerceAtLeast(0f)
    }

    fun floatsToBytes(values: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(values.size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
        values.forEach(buffer::putFloat)
        return buffer.array()
    }

    fun bytesToFloats(bytes: ByteArray): FloatArray {
        if (bytes.isEmpty() || bytes.size % Float.SIZE_BYTES != 0) return FloatArray(0)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
        return FloatArray(bytes.size / Float.SIZE_BYTES) { buffer.getFloat() }
    }
}

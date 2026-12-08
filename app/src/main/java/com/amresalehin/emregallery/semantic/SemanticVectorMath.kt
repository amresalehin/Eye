package com.amresalehin.emregallery.semantic

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Vector math and compact binary serialization helpers for L2-normalized
 * semantic embeddings stored in SQLite.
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
        val len = minOf(a.size, b.size)
        var sum = 0f
        var i = 0
        while (i < len) {
            sum += a[i] * b[i]
            i++
        }
        return sum
    }

    fun toByteArray(vector: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vector) {
            buf.putFloat(v)
        }
        return buf.array()
    }

    fun fromByteArray(bytes: ByteArray, expectedDim: Int = SemanticSearchConstants.EMBEDDING_DIM): FloatArray? {
        if (bytes.size != expectedDim * 4) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(expectedDim) { buf.float }
    }
}

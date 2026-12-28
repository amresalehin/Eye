package com.amresalehin.emregallery.ai.embeddings

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import com.amresalehin.emregallery.ai.constellation.*

class SemanticVectorMathTest {

    @Test
    fun l2NormalizeProducesUnitVectorAndDotProductEqualsCosineSimilarity() {
        val a = SemanticVectorMath.l2Normalize(floatArrayOf(3f, 4f, 0f))
        val b = SemanticVectorMath.l2Normalize(floatArrayOf(6f, 8f, 0f))
        val ortho = SemanticVectorMath.l2Normalize(floatArrayOf(0f, 0f, 5f))

        assertEquals(1.0f, SemanticVectorMath.dotProduct(a, b), 1e-5f)
        assertEquals(0.0f, SemanticVectorMath.dotProduct(a, ortho), 1e-5f)
    }

    @Test
    fun byteSerializationRoundTripsAccurately() {
        val vec = FloatArray(SemanticSearchConstants.EMBEDDING_DIM) { i -> (i - 256) * 0.001f }
        val bytes = SemanticVectorMath.toByteArray(vec)
        val restored = SemanticVectorMath.fromByteArray(bytes)

        assertNotNull(restored)
        assertArrayEquals(vec, restored, 1e-7f)
        assertNull(SemanticVectorMath.fromByteArray(ByteArray(12)))
        assertNull(SemanticVectorMath.fromByteArray(ByteArray(0), expectedDim = 0))
    }

    @Test
    fun quantizeInt8HandlesNonFiniteInputsWithoutThrowing() {
        val withNan = floatArrayOf(0.5f, Float.NaN, -0.5f)
        val qNan = SemanticVectorMath.quantizeInt8(withNan)
        assertEquals(0f, qNan.scale, 0f)
        assertEquals(3, qNan.dim)

        val withInf = floatArrayOf(0.5f, Float.POSITIVE_INFINITY, 0.2f)
        val qInf = SemanticVectorMath.quantizeInt8(withInf)
        assertEquals(0f, qInf.scale, 0f)
    }

    @Test
    fun dotProductsReturnZeroOnDimensionMismatch() {
        val a = SemanticVectorMath.l2Normalize(floatArrayOf(1f, 0f, 0f))
        val b = SemanticVectorMath.l2Normalize(floatArrayOf(1f, 0f))
        assertEquals(0f, SemanticVectorMath.dotProduct(a, b), 0f)
        assertEquals(
            0f,
            SemanticVectorMath.dotProductQuantized(
                SemanticVectorMath.quantizeInt8(a),
                SemanticVectorMath.quantizeInt8(b)
            ),
            0f
        )
        assertEquals(
            0f,
            SemanticVectorMath.dotProductFloatQuantized(a, SemanticVectorMath.quantizeInt8(b)),
            0f
        )
    }
}

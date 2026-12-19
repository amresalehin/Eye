package com.amresalehin.emregallery.semantic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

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
    }
}

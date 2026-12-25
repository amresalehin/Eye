package com.amresalehin.emregallery.intelligence.semantic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipBpeTokenizerTest {

    private fun buildTestTokenizer(maxLen: Int = 10): ClipBpeTokenizer {
        val vocab = mapOf(
            ClipBpeTokenizer.BOS_TOKEN to 49406,
            ClipBpeTokenizer.EOS_TOKEN to 49407,
            "s" to 1,
            "u" to 2,
            "n" to 3,
            "e" to 4,
            "t</w>" to 5,
            "su" to 10,
            "sun" to 11,
            "se" to 12,
            "set</w>" to 13,
            "sunset</w>" to 14
        )
        val merges = mapOf(
            ("s" to "u") to 0,
            ("su" to "n") to 1,
            ("s" to "e") to 2,
            ("se" to "t</w>") to 3,
            ("sun" to "set</w>") to 4
        )
        return ClipBpeTokenizer(encoder = vocab, bpeRanks = merges, maxLength = maxLen)
    }

    @Test
    fun mergesTokensInRankOrderAndWrapsWithSpecialTokens() {
        val tokenizer = buildTestTokenizer(maxLen = 8)
        val result = tokenizer.tokenize("  SUNSET  ")

        assertEquals(8, result.inputIds.size)
        assertEquals(8, result.attentionMask.size)
        assertEquals(49406L, result.inputIds[0])
        assertEquals(14L, result.inputIds[1])
        assertEquals(49407L, result.inputIds[2])
        assertEquals(0L, result.inputIds[3])

        assertEquals(1L, result.attentionMask[0])
        assertEquals(1L, result.attentionMask[1])
        assertEquals(1L, result.attentionMask[2])
        assertEquals(0L, result.attentionMask[3])
    }

    @Test
    fun truncatesLongSequencesToMaxLengthEndingWithEos() {
        val tokenizer = buildTestTokenizer(maxLen = 4)
        val result = tokenizer.tokenize("sunset sunset sunset sunset")

        assertEquals(49406L, result.inputIds[0])
        assertEquals(14L, result.inputIds[1])
        assertEquals(14L, result.inputIds[2])
        assertEquals(49407L, result.inputIds[3])
        assertTrue(result.attentionMask.all { it == 1L })
    }
}

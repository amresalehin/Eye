package com.amresalehin.emregallery.ai.embeddings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.StandardCharsets
import com.amresalehin.emregallery.ai.constellation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HuggingFaceTokenizerTest {

    @Test
    fun siglip2BpeLowercasesSplitsDigitsAndPadsToFixedLength() {
        val json = """
            {
              "added_tokens": [
                {"id": 0, "content": "<pad>", "special": true},
                {"id": 1, "content": "<eos>", "special": true},
                {"id": 2, "content": "<bos>", "special": true},
                {"id": 3, "content": "<unk>", "special": true}
              ],
              "model": {
                "type": "BPE",
                "vocab": {
                  "<pad>": 0,
                  "<eos>": 1,
                  "<bos>": 2,
                  "<unk>": 3,
                  "c": 10,
                  "a": 11,
                  "t": 12,
                  "ca": 13,
                  "cat": 14,
                  "\u2581": 15,
                  "2": 16,
                  "0": 17,
                  "6": 18,
                  "2026": 19
                },
                "merges": [
                  "c a",
                  "ca t",
                  "2 0"
                ]
              }
            }
        """.trimIndent()
        val tmp = File.createTempFile("siglip2_tok_", ".json")
        try {
            tmp.writeText(json, StandardCharsets.UTF_8)
            val tok = HuggingFaceTokenizer.fromFile(tmp)
            val encoded = tok.tokenizeSiglip2("Cat 2026", maxLength = 16)

            assertEquals(16, encoded.inputIds.size)
            assertEquals(16, encoded.attentionMask.size)
            // "cat" -> 14, "\u2581" -> 15, digits split individually: "2", "0", "2", "6" -> 16, 17, 16, 18, then <eos> -> 1
            assertEquals(14L, encoded.inputIds[0])
            assertEquals(15L, encoded.inputIds[1])
            assertEquals(16L, encoded.inputIds[2])
            assertEquals(17L, encoded.inputIds[3])
            assertEquals(16L, encoded.inputIds[4])
            assertEquals(18L, encoded.inputIds[5])
            assertEquals(1L, encoded.inputIds[6])
            // Must NOT emit merged "2026" (id 19)
            assertFalse(encoded.inputIds.contains(19L))
            // Remaining positions padded with <pad> (0) and attentionMask = 0
            for (i in 7 until 16) {
                assertEquals(0L, encoded.inputIds[i])
                assertEquals(0L, encoded.attentionMask[i])
            }
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun xlmRobertaUnigramExcludesSpecialTokensFromViterbi() {
        val json = """
            {
              "added_tokens": [
                {"id": 0, "content": "<s>", "special": true},
                {"id": 1, "content": "<pad>", "special": true},
                {"id": 2, "content": "</s>", "special": true},
                {"id": 3, "content": "<unk>", "special": true}
              ],
              "model": {
                "type": "Unigram",
                "unk_id": 3,
                "vocab": [
                  ["<s>", 0.0],
                  ["<pad>", 0.0],
                  ["</s>", 0.0],
                  ["<unk>", 0.0],
                  ["\u2581", -2.0],
                  ["<", -5.0],
                  ["s", -5.0],
                  [">", -5.0],
                  ["\u2581hello", -3.0]
                ]
              }
            }
        """.trimIndent()
        val tmp = File.createTempFile("xlmr_tok_", ".json")
        try {
            tmp.writeText(json, StandardCharsets.UTF_8)
            val tok = HuggingFaceTokenizer.fromFile(tmp)
            val encoded = tok.tokenizeXlmRoberta("hello <s>", maxLength = 32)

            // First token is BOS (0), last is EOS (2)
            assertEquals(0L, encoded.inputIds.first())
            assertEquals(2L, encoded.inputIds.last())
            // Literal "<s>" in the middle must be tokenized as '<', 's', '>' (5, 6, 7), NOT BOS (0)
            val middle = encoded.inputIds.slice(1 until encoded.inputIds.size - 1)
            assertFalse(middle.contains(0L))
            assertTrue(middle.contains(8L)) // \u2581hello
            assertTrue(middle.contains(5L))
            assertTrue(middle.contains(6L))
            assertTrue(middle.contains(7L))
        } finally {
            tmp.delete()
        }
    }
}

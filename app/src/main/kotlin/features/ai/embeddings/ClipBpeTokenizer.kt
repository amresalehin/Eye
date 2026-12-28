package com.amresalehin.emregallery.ai.embeddings

import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emregallery.ai.constellation.*

data class ClipTokenizedInput(
    val inputIds: LongArray,
    val attentionMask: LongArray
)

/**
 * Pure-Kotlin OpenAI CLIP Byte-Level BPE tokenizer compatible with `Xenova/clip-vit-base-patch32`
 * (`vocab.json` + `merges.txt`, context length 77).
 */
class ClipBpeTokenizer(
    private val encoder: Map<String, Int>,
    private val bpeRanks: Map<Pair<String, String>, Int>,
    private val maxLength: Int = SemanticSearchConstants.MAX_TEXT_TOKENS
) {
    private val byteEncoder: Map<Int, Char> = buildByteEncoder()
    private val cache = ConcurrentHashMap<String, List<String>>()

    private val bosTokenId: Int = encoder[BOS_TOKEN] ?: DEFAULT_BOS_ID
    private val eosTokenId: Int = encoder[EOS_TOKEN] ?: DEFAULT_EOS_ID

    fun tokenize(text: String): ClipTokenizedInput {
        val cleaned = cleanWhitespace(text).lowercase(Locale.ROOT)
        val tokens = ArrayList<Int>(maxLength)
        tokens.add(bosTokenId)

        if (cleaned.isNotEmpty()) {
            val matches = TOKEN_PATTERN.findAll(cleaned)
            for (match in matches) {
                val utf8Bytes = match.value.toByteArray(StandardCharsets.UTF_8)
                val encodedWord = buildString(utf8Bytes.size) {
                    for (b in utf8Bytes) {
                        append(byteEncoder[b.toInt() and 0xFF] ?: ' ')
                    }
                }
                val bpeTokens = bpe(encodedWord)
                for (bpeTok in bpeTokens) {
                    val id = encoder[bpeTok] ?: continue
                    if (tokens.size < maxLength - 1) {
                        tokens.add(id)
                    } else {
                        break
                    }
                }
                if (tokens.size >= maxLength - 1) break
            }
        }

        tokens.add(eosTokenId)

        val inputIds = LongArray(maxLength) { 0L }
        val attentionMask = LongArray(maxLength) { 0L }
        val count = minOf(tokens.size, maxLength)
        for (i in 0 until count) {
            inputIds[i] = tokens[i].toLong()
            attentionMask[i] = 1L
        }
        return ClipTokenizedInput(inputIds = inputIds, attentionMask = attentionMask)
    }

    private fun bpe(token: String): List<String> {
        cache[token]?.let { return it }
        if (token.isEmpty()) return emptyList()

        var word = ArrayList<String>(token.length)
        for (i in 0 until token.length - 1) {
            word.add(token[i].toString())
        }
        word.add("${token[token.length - 1]}</w>")

        while (word.size > 1) {
            var bestPair: Pair<String, String>? = null
            var bestRank = Int.MAX_VALUE
            for (i in 0 until word.size - 1) {
                val pair = word[i] to word[i + 1]
                val rank = bpeRanks[pair]
                if (rank != null && rank < bestRank) {
                    bestRank = rank
                    bestPair = pair
                }
            }
            if (bestPair == null) break

            val (first, second) = bestPair
            val merged = ArrayList<String>(word.size)
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == first && word[i + 1] == second) {
                    merged.add(first + second)
                    i += 2
                } else {
                    merged.add(word[i])
                    i += 1
                }
            }
            word = merged
        }

        if (cache.size < 4096) {
            cache[token] = word
        }
        return word
    }

    companion object {
        const val BOS_TOKEN = "<|startoftext|>"
        const val EOS_TOKEN = "<|endoftext|>"
        const val DEFAULT_BOS_ID = 49406
        const val DEFAULT_EOS_ID = 49407

        private val TOKEN_PATTERN = Regex(
            """<\|startoftext\|>|<\|endoftext\|>|'s|'t|'re|'ve|'m|'ll|'d|[\p{L}]+|[\p{N}]|[^\s\p{L}\p{N}]+""",
            RegexOption.IGNORE_CASE
        )

        fun fromFiles(vocabFile: File, mergesFile: File): ClipBpeTokenizer {
            val vocabJson = JSONObject(vocabFile.readText(StandardCharsets.UTF_8))
            val encoder = HashMap<String, Int>(vocabJson.length())
            val keys = vocabJson.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                encoder[k] = vocabJson.getInt(k)
            }

            val bpeRanks = HashMap<Pair<String, String>, Int>(50_000)
            var rank = 0
            mergesFile.forEachLine(StandardCharsets.UTF_8) { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#version:")) return@forEachLine
                val spaceIdx = line.indexOf(' ')
                if (spaceIdx > 0 && spaceIdx < line.length - 1) {
                    val left = line.substring(0, spaceIdx)
                    val right = line.substring(spaceIdx + 1)
                    bpeRanks[left to right] = rank++
                }
            }
            return ClipBpeTokenizer(encoder = encoder, bpeRanks = bpeRanks)
        }

        private fun cleanWhitespace(text: String): String =
            text.replace(Regex("\\s+"), " ").trim()

        /**
         * Standard GPT-2 / OpenAI CLIP byte-to-unicode mapping so every UTF-8 byte maps
         * cleanly to a printable Unicode character.
         */
        internal fun buildByteEncoder(): Map<Int, Char> {
            val bs = ArrayList<Int>(256)
            for (b in '!'.code..'~'.code) bs.add(b)
            for (b in '¡'.code..'¬'.code) bs.add(b)
            for (b in '®'.code..'ÿ'.code) bs.add(b)
            val cs = ArrayList<Int>(bs)
            var n = 0
            for (b in 0..255) {
                if (b !in bs) {
                    bs.add(b)
                    cs.add(256 + n)
                    n++
                }
            }
            val map = HashMap<Int, Char>(256)
            for (i in bs.indices) {
                map[bs[i]] = cs[i].toChar()
            }
            return map
        }
    }
}

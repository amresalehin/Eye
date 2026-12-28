package com.amresalehin.emregallery.ai.embeddings

import java.io.File
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.Locale
import com.amresalehin.emregallery.ai.constellation.*

data class WordPieceInput(
    val inputIds: LongArray,
    val attentionMask: LongArray,
    val tokenTypeIds: LongArray
)

/**
 * Pure-Kotlin BERT WordPiece tokenizer compatible with `Xenova/all-MiniLM-L6-v2` (`vocab.txt`).
 */
class WordPieceTokenizer(
    private val vocab: Map<String, Int>,
    private val maxLength: Int = 256
) {
    private val clsId: Int = vocab["[CLS]"] ?: 101
    private val sepId: Int = vocab["[SEP]"] ?: 102
    private val unkId: Int = vocab["[UNK]"] ?: 100
    private val padId: Int = vocab["[PAD]"] ?: 0

    fun tokenize(text: String): WordPieceInput {
        val ids = ArrayList<Int>(maxLength)
        ids.add(clsId)

        val basicTokens = basicTokenize(text)
        for (word in basicTokens) {
            if (ids.size >= maxLength - 1) break
            val subTokens = wordPieceTokenize(word)
            for (subId in subTokens) {
                if (ids.size < maxLength - 1) {
                    ids.add(subId)
                } else {
                    break
                }
            }
        }
        ids.add(sepId)

        val seqLen = ids.size
        val inputIds = LongArray(seqLen) { ids[it].toLong() }
        val attentionMask = LongArray(seqLen) { 1L }
        val tokenTypeIds = LongArray(seqLen) { 0L }
        return WordPieceInput(inputIds, attentionMask, tokenTypeIds)
    }

    /**
     * Encodes a `(query, passage)` pair as `[CLS] query [SEP] passage [SEP]` with
     * `tokenTypeIds = 0` for segment A and `1` for segment B, used by BERT/MiniLM
     * cross-encoder rerankers (AnythingLLM `ms-marco-MiniLM-L-6-v2`).
     */
    fun tokenizePair(query: String, passage: String): WordPieceInput {
        val ids = ArrayList<Int>(maxLength)
        val types = ArrayList<Int>(maxLength)

        ids.add(clsId)
        types.add(0)

        val maxQueryTokens = (maxLength / 3).coerceAtLeast(32)
        for (word in basicTokenize(query)) {
            if (ids.size >= maxQueryTokens) break
            for (subId in wordPieceTokenize(word)) {
                if (ids.size < maxQueryTokens) {
                    ids.add(subId)
                    types.add(0)
                } else {
                    break
                }
            }
        }
        ids.add(sepId)
        types.add(0)

        for (word in basicTokenize(passage)) {
            if (ids.size >= maxLength - 1) break
            for (subId in wordPieceTokenize(word)) {
                if (ids.size < maxLength - 1) {
                    ids.add(subId)
                    types.add(1)
                } else {
                    break
                }
            }
        }
        ids.add(sepId)
        types.add(1)

        val seqLen = ids.size
        val inputIds = LongArray(seqLen) { ids[it].toLong() }
        val attentionMask = LongArray(seqLen) { 1L }
        val tokenTypeIds = LongArray(seqLen) { types[it].toLong() }
        return WordPieceInput(inputIds, attentionMask, tokenTypeIds)
    }

    private fun basicTokenize(text: String): List<String> {
        val normalized = stripAccents(text.lowercase(Locale.ROOT))
        val tokens = ArrayList<String>()
        val current = StringBuilder()

        fun flush() {
            if (current.isNotEmpty()) {
                tokens.add(current.toString())
                current.setLength(0)
            }
        }

        for (ch in normalized) {
            when {
                ch.isWhitespace() || Character.getType(ch) == Character.CONTROL.toInt() -> flush()
                isPunctuation(ch) -> {
                    flush()
                    tokens.add(ch.toString())
                }
                else -> current.append(ch)
            }
        }
        flush()
        return tokens
    }

    private fun wordPieceTokenize(word: String): List<Int> {
        if (word.length > 100) return listOf(unkId)
        vocab[word]?.let { return listOf(it) }

        val subIds = ArrayList<Int>()
        var start = 0
        while (start < word.length) {
            var end = word.length
            var matchedId: Int? = null
            while (start < end) {
                val substr = if (start > 0) "##${word.substring(start, end)}" else word.substring(start, end)
                val id = vocab[substr]
                if (id != null) {
                    matchedId = id
                    break
                }
                end--
            }
            if (matchedId == null) {
                return listOf(unkId)
            }
            subIds.add(matchedId)
            start = end
        }
        return subIds
    }

    private fun stripAccents(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun isPunctuation(ch: Char): Boolean {
        val cp = ch.code
        if ((cp in 33..47) || (cp in 58..64) || (cp in 91..96) || (cp in 123..126)) return true
        return when (Character.getType(ch).toByte()) {
            Character.CONNECTOR_PUNCTUATION,
            Character.DASH_PUNCTUATION,
            Character.END_PUNCTUATION,
            Character.FINAL_QUOTE_PUNCTUATION,
            Character.INITIAL_QUOTE_PUNCTUATION,
            Character.OTHER_PUNCTUATION,
            Character.START_PUNCTUATION -> true
            else -> false
        }
    }

    companion object {
        fun fromVocabFile(vocabFile: File, maxLength: Int = 256): WordPieceTokenizer {
            val vocab = HashMap<String, Int>(32_000)
            var idx = 0
            vocabFile.forEachLine(StandardCharsets.UTF_8) { line ->
                val tok = line.trimEnd('\r', '\n')
                if (tok.isNotEmpty()) {
                    vocab[tok] = idx
                }
                idx++
            }
            return WordPieceTokenizer(vocab = vocab, maxLength = maxLength)
        }
    }
}

package com.amresalehin.emregallery.ai.embeddings

import android.util.JsonReader
import android.util.JsonToken
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emregallery.ai.constellation.*

data class HfTokenizedInput(
    val inputIds: LongArray,
    val attentionMask: LongArray
)

/**
 * Pure-Kotlin streaming Hugging Face `tokenizer.json` tokenizer supporting both:
 * - SentencePiece **BPE** (e.g., Google SigLIP 2 / Gemma 256k vocab with `<0xHH>` byte fallback
 *   and `split_digits` handling)
 * - SentencePiece **Unigram** (e.g., XLM-RoBERTa / `Xenova/multilingual-e5-base` 250k vocab via Viterbi DP)
 *
 * Uses [JsonReader] streaming so 17–34 MB `tokenizer.json` files parse cleanly on Android
 * without allocating a massive in-memory JSON DOM.
 */
class HuggingFaceTokenizer private constructor(
    private val modelType: ModelType,
    private val vocab: Map<String, Int>,
    private val unigramScores: FloatArray?,
    private val unigramMaxPieceLen: Int,
    private val bpeRanks: Map<Pair<String, String>, Int>,
    private val specialTokenIds: Set<Int>,
    private val unkId: Int,
    private val bosId: Int?,
    private val eosId: Int?,
    private val padId: Int
) {
    enum class ModelType { BPE, UNIGRAM }

    private val bpeCache = ConcurrentHashMap<String, List<String>>()

    /**
     * Tokenizes text for **SigLIP 2** (lowercased, SentencePiece-BPE/Unigram, `<eos>` appended,
     * right-padded with `<pad>` to fixed [maxLength] = 64, no `<bos>`).
     */
    fun tokenizeSiglip2(text: String, maxLength: Int = 64): HfTokenizedInput {
        val cleaned = text.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
        val eos = eosId ?: 1
        val pad = padId
        val ids = ArrayList<Int>(maxLength)

        if (cleaned.isNotEmpty()) {
            val spText = cleaned.replace(' ', METASPACE)
            val pieceIds = encodeRawPieces(spText, splitDigits = true)
            val limit = maxLength - 1
            for (id in pieceIds) {
                if (ids.size >= limit) break
                ids.add(id)
            }
        }
        ids.add(eos)

        val inputIds = LongArray(maxLength) { pad.toLong() }
        val attentionMask = LongArray(maxLength) { 0L }
        val count = minOf(ids.size, maxLength)
        for (i in 0 until count) {
            inputIds[i] = ids[i].toLong()
            attentionMask[i] = 1L
        }
        return HfTokenizedInput(inputIds = inputIds, attentionMask = attentionMask)
    }

    /**
     * Tokenizes text for **XLM-RoBERTa / Multilingual-E5** (`<s>` + SentencePiece Unigram + `</s>`,
     * dynamic sequence length up to [maxLength] = 512, attention mask = 1 for active tokens).
     */
    fun tokenizeXlmRoberta(text: String, maxLength: Int = 512): HfTokenizedInput {
        val cleaned = text.trim().replace(Regex("\\s+"), " ")
        val bos = bosId ?: 0
        val eos = eosId ?: 2
        val ids = ArrayList<Int>(minOf(maxLength, cleaned.length + 4))
        ids.add(bos)

        if (cleaned.isNotEmpty()) {
            val spText = METASPACE + cleaned.replace(' ', METASPACE)
            val pieceIds = encodeRawPieces(spText, splitDigits = false)
            val limit = maxLength - 1
            for (id in pieceIds) {
                if (ids.size >= limit) break
                ids.add(id)
            }
        }
        ids.add(eos)

        val seqLen = ids.size
        val inputIds = LongArray(seqLen) { ids[it].toLong() }
        val attentionMask = LongArray(seqLen) { 1L }
        return HfTokenizedInput(inputIds = inputIds, attentionMask = attentionMask)
    }

    private fun encodeRawPieces(spText: String, splitDigits: Boolean): List<Int> {
        return when (modelType) {
            ModelType.UNIGRAM -> encodeUnigramViterbi(spText)
            ModelType.BPE -> encodeBpe(spText, splitDigits = splitDigits)
        }
    }

    private fun encodeUnigramViterbi(text: String): List<Int> {
        val scores = unigramScores ?: return emptyList()
        val n = text.length
        if (n == 0) return emptyList()

        val bestScore = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val bestStart = IntArray(n + 1) { -1 }
        val bestTokenId = IntArray(n + 1) { unkId }
        bestScore[0] = 0.0

        val unkPenalty = -20.0
        val maxLen = unigramMaxPieceLen.coerceIn(1, 64)

        for (i in 0 until n) {
            val base = bestScore[i]
            if (base == Double.NEGATIVE_INFINITY) continue
            var matchedAny = false
            val endLimit = minOf(n, i + maxLen)
            for (j in (i + 1)..endLimit) {
                val sub = text.substring(i, j)
                val id = vocab[sub]
                if (id != null && id in scores.indices && id !in specialTokenIds) {
                    val candidate = base + scores[id].toDouble()
                    if (candidate > bestScore[j]) {
                        bestScore[j] = candidate
                        bestStart[j] = i
                        bestTokenId[j] = id
                    }
                    matchedAny = true
                }
            }
            if (!matchedAny) {
                // Step over one Unicode code point as UNK
                val step = Character.charCount(text.codePointAt(i))
                val next = (i + step).coerceAtMost(n)
                val candidate = base + unkPenalty
                if (candidate > bestScore[next]) {
                    bestScore[next] = candidate
                    bestStart[next] = i
                    bestTokenId[next] = unkId
                }
            }
        }

        val reversed = ArrayList<Int>(n / 2 + 2)
        var pos = n
        while (pos > 0) {
            val prev = bestStart[pos]
            if (prev < 0) {
                reversed.add(unkId)
                pos--
            } else {
                reversed.add(bestTokenId[pos])
                pos = prev
            }
        }
        reversed.reverse()
        return reversed
    }

    private fun encodeBpe(spText: String, splitDigits: Boolean): List<Int> {
        val out = ArrayList<Int>()
        // Split on metaspace boundaries while keeping metaspace attached to the start of each word.
        // For Gemma / SigLIP 2 (`split_digits = true`), isolate each ASCII digit so multi-digit
        // numbers tokenize as individual digits rather than merging.
        var i = 0
        val n = spText.length
        while (i < n) {
            var j = i + 1
            while (j < n && spText[j] != METASPACE) {
                j++
            }
            val chunk = spText.substring(i, j)
            val segments = if (splitDigits) splitChunkOnDigits(chunk) else listOf(chunk)
            for (segment in segments) {
                val pieces = runBpeOnWord(segment)
                for (piece in pieces) {
                    val id = vocab[piece]
                    if (id != null) {
                        out.add(id)
                    } else {
                        // SentencePiece UTF-8 byte fallback: `<0xHH>`
                        val bytes = piece.toByteArray(StandardCharsets.UTF_8)
                        for (b in bytes) {
                            val hex = String.format(Locale.US, "<0x%02X>", b.toInt() and 0xFF)
                            out.add(vocab[hex] ?: unkId)
                        }
                    }
                }
            }
            i = j
        }
        return out
    }

    private fun splitChunkOnDigits(chunk: String): List<String> {
        var hasDigit = false
        for (c in chunk) {
            if (c in '0'..'9') {
                hasDigit = true
                break
            }
        }
        if (!hasDigit) return listOf(chunk)

        val parts = ArrayList<String>(chunk.length)
        val current = StringBuilder()
        for (c in chunk) {
            if (c in '0'..'9') {
                if (current.isNotEmpty()) {
                    parts.add(current.toString())
                    current.setLength(0)
                }
                parts.add(c.toString())
            } else {
                current.append(c)
            }
        }
        if (current.isNotEmpty()) {
            parts.add(current.toString())
        }
        return parts
    }

    private fun runBpeOnWord(word: String): List<String> {
        bpeCache[word]?.let { return it }
        if (word.isEmpty()) return emptyList()

        var symbols = ArrayList<String>(word.length)
        var idx = 0
        while (idx < word.length) {
            val cp = word.codePointAt(idx)
            val len = Character.charCount(cp)
            symbols.add(word.substring(idx, idx + len))
            idx += len
        }

        while (symbols.size > 1) {
            var bestPair: Pair<String, String>? = null
            var bestRank = Int.MAX_VALUE
            for (k in 0 until symbols.size - 1) {
                val pair = symbols[k] to symbols[k + 1]
                val rank = bpeRanks[pair]
                if (rank != null && rank < bestRank) {
                    bestRank = rank
                    bestPair = pair
                }
            }
            if (bestPair == null) break

            val (first, second) = bestPair
            val merged = ArrayList<String>(symbols.size)
            var k = 0
            while (k < symbols.size) {
                if (k < symbols.size - 1 && symbols[k] == first && symbols[k + 1] == second) {
                    merged.add(first + second)
                    k += 2
                } else {
                    merged.add(symbols[k])
                    k += 1
                }
            }
            symbols = merged
        }

        if (bpeCache.size < 4096) {
            bpeCache[word] = symbols
        }
        return symbols
    }

    companion object {
        private const val METASPACE = '\u2581'

        fun fromFile(file: File): HuggingFaceTokenizer {
            var typeStr: String? = null
            var unkId = 3
            var unkToken: String? = null
            val bpeVocab = HashMap<String, Int>(65_536)
            val bpeRanks = HashMap<Pair<String, String>, Int>(65_536)
            val unigramPieces = ArrayList<String>()
            val unigramScoreList = ArrayList<Float>()
            val addedTokens = HashMap<String, Int>()
            val specialIds = HashSet<Int>()

            JsonReader(BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8), 64 * 1024)).use { reader ->
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "added_tokens" -> {
                            reader.beginArray()
                            while (reader.hasNext()) {
                                var tokId = -1
                                var tokContent: String? = null
                                var isSpecial = false
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "id" -> tokId = reader.nextInt()
                                        "content" -> tokContent = reader.nextString()
                                        "special" -> isSpecial = reader.nextBoolean()
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()
                                if (tokId >= 0 && tokContent != null) {
                                    addedTokens[tokContent] = tokId
                                    if (isSpecial) {
                                        specialIds.add(tokId)
                                    }
                                }
                            }
                            reader.endArray()
                        }
                        "model" -> {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "type" -> {
                                        if (reader.peek() == JsonToken.NULL) reader.nextNull()
                                        else typeStr = reader.nextString()
                                    }
                                    "unk_id" -> {
                                        if (reader.peek() == JsonToken.NULL) reader.nextNull()
                                        else unkId = reader.nextInt()
                                    }
                                    "unk_token" -> {
                                        if (reader.peek() == JsonToken.NULL) reader.nextNull()
                                        else unkToken = reader.nextString()
                                    }
                                    "vocab" -> {
                                        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                            // Unigram format: [[piece, score], ...]
                                            reader.beginArray()
                                            while (reader.hasNext()) {
                                                reader.beginArray()
                                                val piece = reader.nextString()
                                                val score = reader.nextDouble().toFloat()
                                                while (reader.hasNext()) reader.skipValue()
                                                reader.endArray()
                                                unigramPieces.add(piece)
                                                unigramScoreList.add(score)
                                            }
                                            reader.endArray()
                                        } else if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                            // BPE format: { "piece": id, ... }
                                            reader.beginObject()
                                            while (reader.hasNext()) {
                                                val k = reader.nextName()
                                                val v = reader.nextInt()
                                                bpeVocab[k] = v
                                            }
                                            reader.endObject()
                                        } else {
                                            reader.skipValue()
                                        }
                                    }
                                    "merges" -> {
                                        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                            var rank = 0
                                            reader.beginArray()
                                            while (reader.hasNext()) {
                                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                                    reader.beginArray()
                                                    val left = reader.nextString()
                                                    val right = reader.nextString()
                                                    while (reader.hasNext()) reader.skipValue()
                                                    reader.endArray()
                                                    bpeRanks[left to right] = rank++
                                                } else if (reader.peek() == JsonToken.STRING) {
                                                    val line = reader.nextString()
                                                    val sp = line.indexOf(' ')
                                                    if (sp > 0 && sp < line.length - 1) {
                                                        bpeRanks[line.substring(0, sp) to line.substring(sp + 1)] = rank++
                                                    }
                                                } else {
                                                    reader.skipValue()
                                                }
                                            }
                                            reader.endArray()
                                        } else {
                                            reader.skipValue()
                                        }
                                    }
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
            }

            val isUnigram = typeStr.equals("Unigram", ignoreCase = true) ||
                (unigramPieces.isNotEmpty() && bpeVocab.isEmpty())

            return if (isUnigram) {
                val vocabMap = HashMap<String, Int>(unigramPieces.size + addedTokens.size)
                var maxLen = 1
                for (i in unigramPieces.indices) {
                    val p = unigramPieces[i]
                    vocabMap[p] = i
                    if (p.length > maxLen) maxLen = p.length
                }
                for ((tok, id) in addedTokens) {
                    vocabMap.putIfAbsent(tok, id)
                }
                val scores = FloatArray(unigramScoreList.size) { unigramScoreList[it] }
                val bos = addedTokens["<s>"] ?: vocabMap["<s>"] ?: addedTokens["<bos>"] ?: vocabMap["<bos>"]
                val eos = addedTokens["</s>"] ?: vocabMap["</s>"] ?: addedTokens["<eos>"] ?: vocabMap["<eos>"]
                val pad = addedTokens["<pad>"] ?: vocabMap["<pad>"] ?: 1
                val resolvedUnk = unkToken?.let { vocabMap[it] } ?: unkId
                bos?.let { specialIds.add(it) }
                eos?.let { specialIds.add(it) }
                specialIds.add(pad)
                specialIds.add(resolvedUnk)
                vocabMap["<mask>"]?.let { specialIds.add(it) }
                HuggingFaceTokenizer(
                    modelType = ModelType.UNIGRAM,
                    vocab = vocabMap,
                    unigramScores = scores,
                    unigramMaxPieceLen = maxLen,
                    bpeRanks = emptyMap(),
                    specialTokenIds = specialIds,
                    unkId = resolvedUnk,
                    bosId = bos,
                    eosId = eos,
                    padId = pad
                )
            } else {
                for ((tok, id) in addedTokens) {
                    bpeVocab.putIfAbsent(tok, id)
                }
                val bos = addedTokens["<bos>"] ?: bpeVocab["<bos>"] ?: addedTokens["<s>"] ?: bpeVocab["<s>"]
                val eos = addedTokens["<eos>"] ?: bpeVocab["<eos>"] ?: addedTokens["</s>"] ?: bpeVocab["</s>"]
                val pad = addedTokens["<pad>"] ?: bpeVocab["<pad>"] ?: 0
                val resolvedUnk = unkToken?.let { bpeVocab[it] }
                    ?: addedTokens["<unk>"] ?: bpeVocab["<unk>"] ?: unkId
                bos?.let { specialIds.add(it) }
                eos?.let { specialIds.add(it) }
                specialIds.add(pad)
                specialIds.add(resolvedUnk)
                HuggingFaceTokenizer(
                    modelType = ModelType.BPE,
                    vocab = bpeVocab,
                    unigramScores = null,
                    unigramMaxPieceLen = 1,
                    bpeRanks = bpeRanks,
                    specialTokenIds = specialIds,
                    unkId = resolvedUnk,
                    bosId = bos,
                    eosId = eos,
                    padId = pad
                )
            }
        }
    }
}

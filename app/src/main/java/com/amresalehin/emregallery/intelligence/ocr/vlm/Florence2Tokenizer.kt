package com.amresalehin.emregallery.intelligence.ocr.vlm

import android.util.JsonReader
import android.util.JsonToken
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin streaming ByteLevel BPE tokenizer for Microsoft Florence-2 (`tokenizer.json`).
 *
 * Supports RoBERTa / BART GPT-2 byte-level BPE encoding (`<s>` = 0, `<pad>` = 1, `</s>` = 2)
 * and decoding back to UTF-8 strings, including Florence-2's 1,000 `<loc_0>`..`<loc_999>`
 * added tokens.
 */
class Florence2Tokenizer internal constructor(
    private val vocab: Map<String, Int>,
    private val idToToken: Array<String?>,
    private val bpeRanks: Map<Pair<String, String>, Int>,
    private val addedTokens: Map<String, Int>,
    private val specialTokenIds: Set<Int>,
    val bosId: Int = 0,
    val padId: Int = 1,
    val eosId: Int = 2,
    val unkId: Int = 3
) {
    private val bpeCache = ConcurrentHashMap<String, List<String>>()

    private val addedTokensRegex: Regex? by lazy {
        val keys = addedTokens.keys.filter { it.isNotEmpty() }
        if (keys.isEmpty()) {
            null
        } else {
            Regex(keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) })
        }
    }

    fun encode(text: String, addSpecialTokens: Boolean = true): LongArray {
        val ids = ArrayList<Int>(text.length / 2 + 4)
        if (addSpecialTokens) ids.add(bosId)

        if (text.isNotEmpty()) {
            // Check if the entire string is an added special token first.
            val exactAdded = addedTokens[text]
            if (exactAdded != null) {
                ids.add(exactAdded)
            } else {
                fun encodePlainSegment(segment: String) {
                    if (segment.isEmpty()) return
                    for (match in PRETOKENIZE_REGEX.findAll(segment)) {
                        val piece = match.value
                        val byteEncoded = bytesToUnicodeString(piece.toByteArray(StandardCharsets.UTF_8))
                        val bpeTokens = runBpe(byteEncoded)
                        for (tok in bpeTokens) {
                            ids.add(vocab[tok] ?: unkId)
                        }
                    }
                }

                val regex = addedTokensRegex
                if (regex == null) {
                    encodePlainSegment(text)
                } else {
                    var cursor = 0
                    for (match in regex.findAll(text)) {
                        if (match.range.first > cursor) {
                            encodePlainSegment(text.substring(cursor, match.range.first))
                        }
                        val addedId = addedTokens[match.value]
                        if (addedId != null) {
                            ids.add(addedId)
                        } else {
                            encodePlainSegment(match.value)
                        }
                        cursor = match.range.last + 1
                    }
                    if (cursor < text.length) {
                        encodePlainSegment(text.substring(cursor))
                    }
                }
            }
        }

        if (addSpecialTokens) ids.add(eosId)
        return LongArray(ids.size) { ids[it].toLong() }
    }

    fun decode(
        tokenIds: IntArray,
        skipSpecialTokens: Boolean = true,
        stripLocTokens: Boolean = true
    ): String {
        val out = StringBuilder(tokenIds.size * 4)
        val byteBuf = ByteArrayOutputStream(tokenIds.size * 8 + 16)

        fun flushBytes() {
            if (byteBuf.size() > 0) {
                out.append(String(byteBuf.toByteArray(), StandardCharsets.UTF_8))
                byteBuf.reset()
            }
        }

        for (id in tokenIds) {
            val token = if (id in idToToken.indices) idToToken[id] else null
            if (token.isNullOrEmpty()) continue

            if (token.startsWith("<loc_") && token.endsWith(">")) {
                if (stripLocTokens) {
                    continue
                } else {
                    flushBytes()
                    out.append(token)
                    continue
                }
            }

            if (skipSpecialTokens && id in specialTokenIds) continue

            if (token in addedTokens) {
                flushBytes()
                out.append(token)
                continue
            }

            for (ch in token) {
                val b = UNICODE_TO_BYTE[ch]
                if (b != null) {
                    byteBuf.write(b.toInt() and 0xFF)
                } else {
                    flushBytes()
                    out.append(ch)
                }
            }
        }
        flushBytes()
        return out.toString()
    }

    private fun runBpe(token: String): List<String> {
        bpeCache[token]?.let { return it }
        if (token.isEmpty()) return emptyList()

        var word = ArrayList<String>(token.length)
        for (ch in token) {
            word.add(ch.toString())
        }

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
            val pair = bestPair ?: break
            val merged = pair.first + pair.second
            val next = ArrayList<String>(word.size)
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == pair.first && word[i + 1] == pair.second) {
                    next.add(merged)
                    i += 2
                } else {
                    next.add(word[i])
                    i += 1
                }
            }
            word = next
        }

        if (bpeCache.size < 4096) {
            bpeCache[token] = word
        }
        return word
    }

    companion object {
        // Standard GPT-2 / RoBERTa ByteLevel pre-tokenization pattern.
        private val PRETOKENIZE_REGEX = Regex(
            """'s|'t|'re|'ve|'m|'ll|'d| ?\p{L}+| ?\p{N}+| ?[^\s\p{L}\p{N}]+|\s+(?!\S)|\s+"""
        )

        private val BYTE_TO_UNICODE: CharArray = buildByteToUnicodeTable()
        private val UNICODE_TO_BYTE: Map<Char, Byte> = buildMap(256) {
            for (b in 0 until 256) {
                put(BYTE_TO_UNICODE[b], b.toByte())
            }
        }

        private fun buildByteToUnicodeTable(): CharArray {
            val bs = ArrayList<Int>(256)
            for (i in 33..126) bs.add(i)
            for (i in 161..172) bs.add(i)
            for (i in 174..255) bs.add(i)
            val cs = ArrayList<Int>(bs)
            var n = 0
            for (b in 0 until 256) {
                if (b !in bs) {
                    bs.add(b)
                    cs.add(256 + n)
                    n++
                }
            }
            val table = CharArray(256)
            for (i in bs.indices) {
                table[bs[i]] = cs[i].toChar()
            }
            return table
        }

        private fun bytesToUnicodeString(bytes: ByteArray): String {
            val chars = CharArray(bytes.size)
            for (i in bytes.indices) {
                chars[i] = BYTE_TO_UNICODE[bytes[i].toInt() and 0xFF]
            }
            return String(chars)
        }

        fun loadFromFile(file: File): Florence2Tokenizer {
            val vocab = HashMap<String, Int>(52000)
            val bpeRanks = HashMap<Pair<String, String>, Int>(52000)
            val addedTokens = HashMap<String, Int>(1200)
            val specialIds = HashSet<Int>(16)
            var maxId = 0

            BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8), 64 * 1024).use { br ->
                JsonReader(br).use { reader ->
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "added_tokens" -> {
                                reader.beginArray()
                                while (reader.hasNext()) {
                                    var id = -1
                                    var content: String? = null
                                    var isSpecial = false
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        when (reader.nextName()) {
                                            "id" -> id = reader.nextInt()
                                            "content" -> content = reader.nextString()
                                            "special" -> isSpecial = reader.nextBoolean()
                                            else -> reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                    if (id >= 0 && content != null) {
                                        addedTokens[content] = id
                                        vocab[content] = id
                                        if (id > maxId) maxId = id
                                        if (isSpecial) specialIds.add(id)
                                    }
                                }
                                reader.endArray()
                            }
                            "model" -> {
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "vocab" -> {
                                            reader.beginObject()
                                            while (reader.hasNext()) {
                                                val token = reader.nextName()
                                                val id = reader.nextInt()
                                                vocab[token] = id
                                                if (id > maxId) maxId = id
                                            }
                                            reader.endObject()
                                        }
                                        "merges" -> {
                                            reader.beginArray()
                                            var rank = 0
                                            while (reader.hasNext()) {
                                                val tok = reader.peek()
                                                if (tok == JsonToken.STRING) {
                                                    val line = reader.nextString()
                                                    val sp = line.indexOf(' ')
                                                    if (sp > 0 && sp < line.length - 1) {
                                                        bpeRanks[line.substring(0, sp) to line.substring(sp + 1)] = rank
                                                    }
                                                } else if (tok == JsonToken.BEGIN_ARRAY) {
                                                    reader.beginArray()
                                                    val a = if (reader.hasNext()) reader.nextString() else ""
                                                    val b = if (reader.hasNext()) reader.nextString() else ""
                                                    while (reader.hasNext()) reader.skipValue()
                                                    reader.endArray()
                                                    if (a.isNotEmpty() && b.isNotEmpty()) {
                                                        bpeRanks[a to b] = rank
                                                    }
                                                } else {
                                                    reader.skipValue()
                                                }
                                                rank++
                                            }
                                            reader.endArray()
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
            }

            val idToToken = arrayOfNulls<String>(maxId + 1)
            for ((tok, id) in vocab) {
                if (id in idToToken.indices) {
                    idToToken[id] = tok
                }
            }
            val bosId = vocab["<s>"] ?: 0
            val padId = vocab["<pad>"] ?: 1
            val eosId = vocab["</s>"] ?: 2
            val unkId = vocab["<unk>"] ?: 3
            specialIds.add(bosId)
            specialIds.add(padId)
            specialIds.add(eosId)

            return Florence2Tokenizer(
                vocab = vocab,
                idToToken = idToToken,
                bpeRanks = bpeRanks,
                addedTokens = addedTokens,
                specialTokenIds = specialIds,
                bosId = bosId,
                padId = padId,
                eosId = eosId,
                unkId = unkId
            )
        }
    }
}

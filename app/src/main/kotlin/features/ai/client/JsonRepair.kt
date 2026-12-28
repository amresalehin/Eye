package com.amresalehin.emregallery.ai.client

import com.amresalehin.emregallery.ai.settings.*

/**
 * Some vision-language models are capped at a few hundred tokens, so a long description can be cut
 * off in the middle of a JSON object. This helper proposes "closed" candidates for such
 * text; the caller keeps the first candidate that actually parses.
 *
 * Pure Kotlin (no org.json) so it can be unit-tested on the JVM.
 */
internal object TruncatedJson {

    /**
     * Returns candidate documents ordered from most to least complete: first the text closed
     * exactly where it stopped, then the text cut back before each earlier top-level-ish comma
     * (dropping a dangling key or half-written value) and closed.
     *
     * [raw] may contain leading prose / code fences; scanning starts at the first '{'.
     */
    fun repairCandidates(raw: String, maxCandidates: Int = 12): List<String> {
        val start = raw.indexOf('{')
        if (start < 0) return emptyList()
        val text = raw.substring(start)

        // Positions of commas that are outside strings: potential cut points.
        val commas = ArrayList<Int>()
        var inString = false
        var escaped = false
        for (i in text.indices) {
            val ch = text[i]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
            } else if (ch == '"') {
                inString = true
            } else if (ch == ',') {
                commas.add(i)
            }
        }

        val result = LinkedHashSet<String>()
        closeOpenStructures(text)?.let { result.add(it) }
        for (pos in commas.asReversed()) {
            if (result.size >= maxCandidates) break
            closeOpenStructures(text.substring(0, pos))?.let { result.add(it) }
        }
        return result.toList()
    }

    /** Appends whatever is needed to balance strings, arrays and objects; null if malformed. */
    private fun closeOpenStructures(head: String): String? {
        val stack = ArrayList<Char>()
        var inString = false
        var escaped = false
        for (ch in head) {
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> stack.add('}')
                '[' -> stack.add(']')
                '}', ']' -> {
                    if (stack.isEmpty() || stack.last() != ch) return null
                    stack.removeAt(stack.size - 1)
                }
            }
        }
        // Text that stops inside an array string ("tags":["Receipt","Tot) holds a half-written
        // element; keeping it would store a bogus value, so let the caller cut back instead.
        if (inString && stack.isNotEmpty() && stack.last() == ']') return null
        val sb = StringBuilder(head.trimEnd())
        if (inString) {
            if (escaped && sb.isNotEmpty() && sb.last() == '\\') sb.setLength(sb.length - 1)
            sb.append('"')
        }
        // A trailing comma before the closers would be invalid JSON.
        while (sb.isNotEmpty() && sb.last().isWhitespace()) sb.setLength(sb.length - 1)
        if (sb.isNotEmpty() && sb.last() == ',') sb.setLength(sb.length - 1)
        for (i in stack.indices.reversed()) sb.append(stack[i])
        return sb.toString()
    }
}

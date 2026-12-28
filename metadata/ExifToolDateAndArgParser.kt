package com.amresalehin.emregallery.studio.metadata

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * ExifTool date parsing/formatting, relative date-shift expressions, filename timestamp extraction,
 * and shell-style CLI argument tokenization.
 */
internal object ExifToolDateAndArgParser {

    /**
     * Parses common date strings (`yyyy:MM:dd HH:mm:ss`, `yyyy-MM-dd HH:mm:ss`, ISO-8601, `yyyy-MM-dd`)
     * into epoch milliseconds using local timezone unless offset is provided.
     */
    fun parseDateInput(raw: String, offsetTime: String = ""): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val tz = if (offsetTime.isNotBlank()) TimeZone.getTimeZone("GMT$offsetTime") else TimeZone.getDefault()
        val patterns = listOf(
            "yyyy:MM:dd HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy/MM/dd HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy:MM:dd HH:mm",
            "yyyy-MM-dd HH:mm",
            "yyyy-MM-dd",
            "yyyy:MM:dd"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone = tz
                }.parse(trimmed)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return runCatching { Instant.parse(trimmed).toEpochMilli() }.getOrNull()
    }

    /** Parses ISO-8601 timestamps, preserving explicit UTC offsets from XMP sidecars. */
    fun parseIsoTimestamp(iso: String): Long? {
        val value = iso.trim()
        if (value.isEmpty()) return null
        return runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
            ?: runCatching {
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.parse(value, Instant::from).toEpochMilli()
            }.getOrNull()
    }

    fun formatExifDate(millis: Long, offsetTime: String = ""): String {
        val tz = if (offsetTime.isNotBlank()) TimeZone.getTimeZone("GMT$offsetTime") else TimeZone.getDefault()
        return SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
            timeZone = tz
        }.format(Date(millis))
    }

    /**
     * Parses ExifTool shift expressions:
     * - `Y:M:D h:m:s` (e.g. `0:0:1 2:30:0`)
     * - `D h:m:s` or `h:m:s` (e.g. `5:30:0`)
     * - Shorthand durations (`2h`, `30m`, `1d`, `45s`, `1d 2h 30m`)
     * Returns positive duration in milliseconds (caller applies sign from `+=` / `-=`).
     */
    fun parseShiftExpression(expr: String): Long? {
        val clean = expr.trim()
        if (clean.isEmpty()) return null

        // Format: Y:M:D h:m:s
        val fullMatch = Regex("^(\\d+):(\\d+):(\\d+)\\s+(\\d+):(\\d+):(\\d+)$").matchEntire(clean)
        if (fullMatch != null) {
            val y = fullMatch.groupValues[1].toLong()
            val mo = fullMatch.groupValues[2].toLong()
            val d = fullMatch.groupValues[3].toLong()
            val h = fullMatch.groupValues[4].toLong()
            val mi = fullMatch.groupValues[5].toLong()
            val s = fullMatch.groupValues[6].toLong()
            val totalDays = y * 365L + mo * 30L + d
            return (((totalDays * 24L + h) * 60L + mi) * 60L + s) * 1000L
        }

        // Format: D h:m:s
        val dhmsMatch = Regex("^(\\d+)\\s+(\\d+):(\\d+):(\\d+)$").matchEntire(clean)
        if (dhmsMatch != null) {
            val d = dhmsMatch.groupValues[1].toLong()
            val h = dhmsMatch.groupValues[2].toLong()
            val mi = dhmsMatch.groupValues[3].toLong()
            val s = dhmsMatch.groupValues[4].toLong()
            return (((d * 24L + h) * 60L + mi) * 60L + s) * 1000L
        }

        // Format: h:m:s
        val hmsMatch = Regex("^(\\d+):(\\d+):(\\d+)$").matchEntire(clean)
        if (hmsMatch != null) {
            val h = hmsMatch.groupValues[1].toLong()
            val mi = hmsMatch.groupValues[2].toLong()
            val s = hmsMatch.groupValues[3].toLong()
            return ((h * 60L + mi) * 60L + s) * 1000L
        }

        // Format: shorthand tokens like 1d 2h 30m 15s
        val tokenRegex = Regex("(\\d+)\\s*([dhms])", RegexOption.IGNORE_CASE)
        val matches = tokenRegex.findAll(clean).toList()
        if (matches.isNotEmpty()) {
            var totalMs = 0L
            for (m in matches) {
                val n = m.groupValues[1].toLong()
                when (m.groupValues[2].lowercase(Locale.ROOT)) {
                    "d" -> totalMs += n * 86_400_000L
                    "h" -> totalMs += n * 3_600_000L
                    "m" -> totalMs += n * 60_000L
                    "s" -> totalMs += n * 1_000L
                }
            }
            return totalMs
        }
        return null
    }

    /**
     * Parses capture date/time from common camera, phone, WhatsApp, and screenshot filenames
     * (`-DateTimeOriginal<Filename`).
     */
    fun parseDateFromFilename(filename: String): Long? {
        val base = filename.substringBeforeLast('.', filename)
        val pattern = Regex(
            "(?<!\\d)((?:19|20)\\d{2})[-_.]?([01]\\d)[-_.]?([0-3]\\d)(?:[T _-]?([0-2]\\d)[-_.:]?([0-5]\\d)(?:[-_.:]?([0-5]\\d))?)?(?!\\d)"
        )
        val match = pattern.find(base) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val day = match.groupValues[3].toIntOrNull()?.takeIf { it in 1..31 } ?: return null
        val hour = match.groupValues[4].toIntOrNull()?.takeIf { it in 0..23 } ?: 12
        val minute = match.groupValues[5].toIntOrNull()?.takeIf { it in 0..59 } ?: 0
        val second = match.groupValues[6].toIntOrNull()?.takeIf { it in 0..59 } ?: 0
        return runCatching {
            LocalDateTime.of(year, month, day, hour, minute, second)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }

    /**
     * Shell-style argument tokenizer supporting single and double quotes.
     */
    fun tokenizeArgs(commandLine: String): List<String> {
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        var quoteChar: Char? = null
        var i = 0
        while (i < commandLine.length) {
            val ch = commandLine[i]
            when {
                ch == '\\' && i + 1 < commandLine.length && quoteChar != '\'' -> {
                    current.append(commandLine[i + 1])
                    i += 2
                    continue
                }
                quoteChar != null -> {
                    if (ch == quoteChar) {
                        quoteChar = null
                    } else {
                        current.append(ch)
                    }
                }
                ch == '"' || ch == '\'' -> {
                    quoteChar = ch
                }
                ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        tokens.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
            i++
        }
        if (current.isNotEmpty()) {
            tokens.add(current.toString())
        }
        return tokens
    }
}

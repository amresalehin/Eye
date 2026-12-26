package com.amresalehin.emregallery.studio.batchorganizer

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin filename timestamp extractor supporting WhatsApp, Telegram, Signal,
 * Pixel/Android cameras, Samsung, Screenshots, ISO dates, Unix epoch ms/sec,
 * and user-supplied custom regex + date patterns.
 */
object BatchFilenameDateParser {

    data class ParsedFilenameDate(
        val epochMillis: Long,
        val matchedPattern: String,
        val hasTimeComponent: Boolean
    )

    private val MIN_VALID_EPOCH_MS = 946_684_800_000L // 2000-01-01T00:00:00Z
    private val MAX_VALID_EPOCH_MS = 4_102_444_800_000L // 2100-01-01T00:00:00Z

    // YYYYMMDD_HHMMSS or YYYYMMDD-HHMMSS (with optional ms)
    private val FULL_COMPACT_REGEX = Regex(
        """(?<!\d)((?:19|20)\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])[_\-\sT.]?([01]\d|2[0-3])([0-5]\d)([0-5]\d)(?:\.?(\d{1,3}))?(?!\d)"""
    )

    // YYYY-MM-DD HH.MM.SS / YYYY_MM_DD_HH_MM_SS / Signal / Telegram
    private val FULL_SEPARATED_REGEX = Regex(
        """(?<!\d)((?:19|20)\d{2})[-_.\s](0[1-9]|1[0-2])[-_.\s](0[1-9]|[12]\d|3[01])[-_.\sT]+([01]\d|2[0-3])[-_.:]([0-5]\d)(?:[-_.:]([0-5]\d))?(?!\d)"""
    )

    // WhatsApp: IMG-20240512-WA0001 / VID-20240512-WA0003
    private val WHATSAPP_REGEX = Regex(
        """(?i)(?:IMG|VID|AUD|PTT|DOC)[-_]((?:19|20)\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])[-_]WA(\d{1,6})"""
    )

    // Date only: YYYY-MM-DD or YYYYMMDD
    private val DATE_ONLY_SEPARATED_REGEX = Regex(
        """(?<!\d)((?:19|20)\d{2})[-_.](0[1-9]|1[0-2])[-_.](0[1-9]|[12]\d|3[01])(?!\d)"""
    )
    private val DATE_ONLY_COMPACT_REGEX = Regex(
        """(?<!\d)((?:19|20)\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])(?!\d)"""
    )

    // Unix epoch milliseconds (13 digits) or seconds (10 digits)
    private val UNIX_MS_REGEX = Regex("""(?<!\d)(1\d{12})(?!\d)""")
    private val UNIX_SEC_REGEX = Regex("""(?<!\d)(1\d{9})(?!\d)""")

    fun parse(
        fileName: String,
        customRegex: String = "",
        customDateFormat: String = "",
        timeZone: TimeZone = TimeZone.getDefault()
    ): ParsedFilenameDate? {
        val stem = fileName.substringBeforeLast('.')

        // 1. Custom regex + SimpleDateFormat if configured
        if (customRegex.isNotBlank() && customDateFormat.isNotBlank()) {
            val customMatch = runCatching {
                val regex = Regex(customRegex)
                val match = regex.find(stem) ?: regex.find(fileName)
                val raw = match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: match?.value
                if (raw != null) {
                    val sdf = SimpleDateFormat(customDateFormat, Locale.US).apply {
                        isLenient = false
                        this.timeZone = timeZone
                    }
                    sdf.parse(raw)?.time?.takeIf { it in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS }
                } else null
            }.getOrNull()
            if (customMatch != null) {
                val hasTime = customDateFormat.contains('H') || customDateFormat.contains('h') || customDateFormat.contains('m')
                return ParsedFilenameDate(customMatch, "Custom ($customDateFormat)", hasTime)
            }
        }

        // 2. Separated full date + time (Telegram, Signal, ISO, Screenshots)
        FULL_SEPARATED_REGEX.find(stem)?.let { m ->
            val epoch = buildEpoch(
                year = m.groupValues[1].toInt(),
                month = m.groupValues[2].toInt(),
                day = m.groupValues[3].toInt(),
                hour = m.groupValues[4].toInt(),
                minute = m.groupValues[5].toInt(),
                second = m.groupValues[6].toIntOrNull() ?: 0,
                millis = 0,
                timeZone = timeZone
            )
            if (epoch != null) return ParsedFilenameDate(epoch, "YYYY-MM-DD HH:MM:SS", true)
        }

        // 3. Compact full date + time (Pixel PXL_, Samsung, Android IMG_, DSC_)
        FULL_COMPACT_REGEX.find(stem)?.let { m ->
            val msRaw = m.groupValues[7]
            val millis = when (msRaw.length) {
                1 -> msRaw.toInt() * 100
                2 -> msRaw.toInt() * 10
                3 -> msRaw.toInt()
                else -> 0
            }
            val epoch = buildEpoch(
                year = m.groupValues[1].toInt(),
                month = m.groupValues[2].toInt(),
                day = m.groupValues[3].toInt(),
                hour = m.groupValues[4].toInt(),
                minute = m.groupValues[5].toInt(),
                second = m.groupValues[6].toInt(),
                millis = millis,
                timeZone = timeZone
            )
            if (epoch != null) return ParsedFilenameDate(epoch, "YYYYMMDD_HHMMSS", true)
        }

        // 4. WhatsApp pattern (uses WA sequence number as seconds offset from 12:00:00 to preserve order)
        WHATSAPP_REGEX.find(stem)?.let { m ->
            val seq = (m.groupValues[4].toIntOrNull() ?: 0).coerceIn(0, 43_199)
            val hour = 12 + (seq / 3600)
            val minute = (seq % 3600) / 60
            val second = seq % 60
            val epoch = buildEpoch(
                year = m.groupValues[1].toInt(),
                month = m.groupValues[2].toInt(),
                day = m.groupValues[3].toInt(),
                hour = hour.coerceAtMost(23),
                minute = minute,
                second = second,
                millis = 0,
                timeZone = timeZone
            )
            if (epoch != null) return ParsedFilenameDate(epoch, "WhatsApp", false)
        }

        // 5. Separated date only
        DATE_ONLY_SEPARATED_REGEX.find(stem)?.let { m ->
            val epoch = buildEpoch(
                year = m.groupValues[1].toInt(),
                month = m.groupValues[2].toInt(),
                day = m.groupValues[3].toInt(),
                hour = 12,
                minute = 0,
                second = 0,
                millis = 0,
                timeZone = timeZone
            )
            if (epoch != null) return ParsedFilenameDate(epoch, "YYYY-MM-DD", false)
        }

        // 6. Compact date only
        DATE_ONLY_COMPACT_REGEX.find(stem)?.let { m ->
            val epoch = buildEpoch(
                year = m.groupValues[1].toInt(),
                month = m.groupValues[2].toInt(),
                day = m.groupValues[3].toInt(),
                hour = 12,
                minute = 0,
                second = 0,
                millis = 0,
                timeZone = timeZone
            )
            if (epoch != null) return ParsedFilenameDate(epoch, "YYYYMMDD", false)
        }

        // 7. Unix epoch milliseconds (13 digits)
        UNIX_MS_REGEX.find(stem)?.let { m ->
            val ms = m.groupValues[1].toLongOrNull()
            if (ms != null && ms in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) {
                return ParsedFilenameDate(ms, "Unix Milliseconds", true)
            }
        }

        // 8. Unix epoch seconds (10 digits)
        UNIX_SEC_REGEX.find(stem)?.let { m ->
            val sec = m.groupValues[1].toLongOrNull()
            val ms = sec?.times(1_000L)
            if (ms != null && ms in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) {
                return ParsedFilenameDate(ms, "Unix Seconds", true)
            }
        }

        return null
    }

    private fun buildEpoch(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int,
        millis: Int,
        timeZone: TimeZone
    ): Long? {
        if (year !in 1970..2099 || month !in 1..12 || day !in 1..31) return null
        if (hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        val cal = Calendar.getInstance(timeZone, Locale.US).apply {
            isLenient = false
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, second)
            set(Calendar.MILLISECOND, millis)
        }
        return runCatching { cal.timeInMillis }
            .getOrNull()
            ?.takeIf { it in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS }
    }
}

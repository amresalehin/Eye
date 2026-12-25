package com.amresalehin.emregallery.studio.datefixer

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin filename timestamp parser with single-format and multi-format support:
 * - Camera / Android / Pixel / Samsung (IMG_YYYYMMDD_HHMMSS, PXL_YYYYMMDD_HHMMSSmmm, VID_, DSC_)
 * - WhatsApp (IMG-YYYYMMDD-WAxxxx, VID-YYYYMMDD-WAxxxx, AUD-, PTT-, DOC-) with sequence ordering
 * - Telegram, Signal, ISO-8601, Screenshots (YYYY-MM-DD HH.MM.SS)
 * - Snapchat (Snapchat-YYYYMMDD_HHMMSS, YYYY-MM-DD_..., epoch-based)
 * - Unix timestamps (13-digit ms and 10-digit sec)
 * - Date-only formats (YYYY-MM-DD, YYYYMMDD, DD-MM-YYYY) with configurable default time
 * - User-defined custom regex + SimpleDateFormat patterns
 */
object DateFixerFilenameParser {

    data class ParsedDate(
        val epochMillis: Long,
        val patternName: String,
        val sourceKind: DateSourceKind,
        val hasTimeComponent: Boolean
    )

    private const val MIN_VALID_EPOCH_MS = 631_152_000_000L   // 1990-01-01T00:00:00Z
    private const val MAX_VALID_EPOCH_MS = 4_102_444_800_000L // 2100-01-01T00:00:00Z

    // WhatsApp: IMG-20240512-WA0001 / VID-20240512-WA0003 / PTT-20240512-WA0000
    private val WHATSAPP_REGEX = Regex(
        """(?i)(?:IMG|VID|AUD|PTT|DOC|STK)[-_]((?:19|20)\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])[-_]WA(\d{1,6})"""
    )

    // Snapchat: Snapchat-20240512_143022 / snapchat_2024-05-12_14-30-22 / 2024-05-12_14-30-22_snapchat
    private val SNAPCHAT_FULL_REGEX = Regex(
        """(?i)snapchat[-_.\s]*((?:19|20)\d{2})[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\d|3[01])[-_.\sT]?([01]\d|2[0-3])[-_.:]?([0-5]\d)[-_.:]?([0-5]\d)"""
    )
    private val SNAPCHAT_DATE_REGEX = Regex(
        """(?i)snapchat[-_.\s]*((?:19|20)\d{2})[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\d|3[01])"""
    )

    // Separated full date + time: YYYY-MM-DD HH.MM.SS / YYYY_MM_DD_HH_MM_SS / Signal / Telegram / Screenshots
    private val FULL_SEPARATED_REGEX = Regex(
        """(?<!\d)((?:19|20)\d{2})[-_.\s](0[1-9]|1[0-2])[-_.\s](0[1-9]|[12]\d|3[01])[-_.\sT]+([01]\d|2[0-3])[-_.:]([0-5]\d)(?:[-_.:]([0-5]\d))?(?!\d)"""
    )

    // Compact full date + time: PXL_20240512_143022123 / IMG_20240512_143022 / 20240512-143022
    private val FULL_COMPACT_REGEX = Regex(
        """(?<!\d)((?:19|20)\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])[_\-\sT.]?([01]\d|2[0-3])([0-5]\d)([0-5]\d)(?:\.?(\d{1,3}))?(?!\d)"""
    )

    // Date only: YYYY-MM-DD or YYYYMMDD
    private val DATE_ONLY_SEPARATED_REGEX = Regex(
        """(?<!\d)((?:19|20)\d{2})[-_.](0[1-9]|1[0-2])[-_.](0[1-9]|[12]\d|3[01])(?!\d)"""
    )
    private val DATE_ONLY_COMPACT_REGEX = Regex(
        """(?<!\d)((?:19|20)\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])(?!\d)"""
    )

    // Unix timestamps: 13 digits (ms) or 10 digits (sec)
    private val UNIX_MS_REGEX = Regex("""(?<!\d)(1\d{12})(?!\d)""")
    private val UNIX_SEC_REGEX = Regex("""(?<!\d)(1\d{9})(?!\d)""")

    fun isWhatsAppFilename(fileName: String): Boolean {
        val stem = fileName.substringBeforeLast('.')
        return WHATSAPP_REGEX.containsMatchIn(stem)
    }

    fun parseWhatsApp(
        fileName: String,
        defaultHour: Int = 12,
        defaultMinute: Int = 0,
        timeZone: TimeZone = TimeZone.getDefault()
    ): ParsedDate? {
        val stem = fileName.substringBeforeLast('.')
        val m = WHATSAPP_REGEX.find(stem) ?: return null
        val seq = m.groupValues[4].toIntOrNull() ?: 0
        // Preserve relative ordering for same-day WhatsApp files (1 second per sequence step, capped within day)
        val totalSeconds = (defaultHour * 3600 + defaultMinute * 60 + seq).coerceIn(0, 86_399)
        val h = totalSeconds / 3600
        val min = (totalSeconds % 3600) / 60
        val sec = totalSeconds % 60
        val epoch = buildEpoch(
            year = m.groupValues[1].toInt(),
            month = m.groupValues[2].toInt(),
            day = m.groupValues[3].toInt(),
            hour = h,
            minute = min,
            second = sec,
            millis = 0,
            timeZone = timeZone
        ) ?: return null
        return ParsedDate(
            epochMillis = epoch,
            patternName = "WhatsApp (WA${m.groupValues[4]})",
            sourceKind = DateSourceKind.WHATSAPP,
            hasTimeComponent = false
        )
    }

    fun parse(
        fileName: String,
        config: FilenameParseConfig = FilenameParseConfig()
    ): ParsedDate? {
        val tz = config.timeZoneId.takeIf { it.isNotBlank() }?.let { TimeZone.getTimeZone(it) }
            ?: TimeZone.getDefault()
        val stem = fileName.substringBeforeLast('.')

        // 1. Direct custom regex + format (highest priority when specified)
        if (config.customRegex.isNotBlank() && config.customDateFormat.isNotBlank()) {
            parseCustomRule(
                stem = stem,
                fullName = fileName,
                regexPattern = config.customRegex,
                dateFormat = config.customDateFormat,
                label = "Custom (${config.customDateFormat})",
                timeZone = tz
            )?.let { return it }
        }

        // 2. Saved custom pattern rules
        for (rule in config.customPatterns) {
            if (!rule.enabled || rule.regex.isBlank() || rule.dateFormat.isBlank()) continue
            parseCustomRule(
                stem = stem,
                fullName = fileName,
                regexPattern = rule.regex,
                dateFormat = rule.dateFormat,
                label = rule.name.ifBlank { rule.dateFormat },
                timeZone = tz
            )?.let { return it }
        }

        if (!config.multiFormatMode && config.enabledBuiltInIds.isEmpty()) {
            return null
        }

        val enabled = if (config.multiFormatMode) {
            config.enabledBuiltInIds.ifEmpty { FilenameParseConfig.DEFAULT_BUILT_IN_PATTERN_IDS }
        } else {
            config.enabledBuiltInIds
        }

        // 3. WhatsApp
        if (FilenameParseConfig.ID_WHATSAPP in enabled) {
            parseWhatsApp(fileName, config.defaultHour, config.defaultMinute, tz)?.let { return it }
        }

        // 4. Snapchat
        if (FilenameParseConfig.ID_SNAPCHAT in enabled) {
            SNAPCHAT_FULL_REGEX.find(stem)?.let { m ->
                val epoch = buildEpoch(
                    m.groupValues[1].toInt(),
                    m.groupValues[2].toInt(),
                    m.groupValues[3].toInt(),
                    m.groupValues[4].toInt(),
                    m.groupValues[5].toInt(),
                    m.groupValues[6].toInt(),
                    0,
                    tz
                )
                if (epoch != null) {
                    return ParsedDate(epoch, "Snapchat", DateSourceKind.FILENAME, true)
                }
            }
            SNAPCHAT_DATE_REGEX.find(stem)?.let { m ->
                val epoch = buildEpoch(
                    m.groupValues[1].toInt(),
                    m.groupValues[2].toInt(),
                    m.groupValues[3].toInt(),
                    config.defaultHour,
                    config.defaultMinute,
                    config.defaultSecond,
                    0,
                    tz
                )
                if (epoch != null) {
                    return ParsedDate(epoch, "Snapchat Date", DateSourceKind.FILENAME, false)
                }
            }
        }

        // 5. Separated full date + time (Telegram, Signal, ISO, Screenshots)
        if (FilenameParseConfig.ID_SEPARATED in enabled) {
            FULL_SEPARATED_REGEX.find(stem)?.let { m ->
                val epoch = buildEpoch(
                    year = m.groupValues[1].toInt(),
                    month = m.groupValues[2].toInt(),
                    day = m.groupValues[3].toInt(),
                    hour = m.groupValues[4].toInt(),
                    minute = m.groupValues[5].toInt(),
                    second = m.groupValues[6].toIntOrNull() ?: 0,
                    millis = 0,
                    timeZone = tz
                )
                if (epoch != null) {
                    return ParsedDate(epoch, "YYYY-MM-DD HH:MM:SS", DateSourceKind.FILENAME, true)
                }
            }
        }

        // 6. Camera / Android / Pixel / Samsung compact full date + time
        if (FilenameParseConfig.ID_CAMERA in enabled) {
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
                    timeZone = tz
                )
                if (epoch != null) {
                    return ParsedDate(epoch, "YYYYMMDD_HHMMSS", DateSourceKind.FILENAME, true)
                }
            }
        }

        // 7. Date-only separated or compact
        if (FilenameParseConfig.ID_DATE_ONLY in enabled) {
            DATE_ONLY_SEPARATED_REGEX.find(stem)?.let { m ->
                val epoch = buildEpoch(
                    m.groupValues[1].toInt(),
                    m.groupValues[2].toInt(),
                    m.groupValues[3].toInt(),
                    config.defaultHour,
                    config.defaultMinute,
                    config.defaultSecond,
                    0,
                    tz
                )
                if (epoch != null) {
                    return ParsedDate(epoch, "YYYY-MM-DD", DateSourceKind.FILENAME, false)
                }
            }
            DATE_ONLY_COMPACT_REGEX.find(stem)?.let { m ->
                val epoch = buildEpoch(
                    m.groupValues[1].toInt(),
                    m.groupValues[2].toInt(),
                    m.groupValues[3].toInt(),
                    config.defaultHour,
                    config.defaultMinute,
                    config.defaultSecond,
                    0,
                    tz
                )
                if (epoch != null) {
                    return ParsedDate(epoch, "YYYYMMDD", DateSourceKind.FILENAME, false)
                }
            }
        }

        // 8. Unix timestamps (ms or sec)
        if (FilenameParseConfig.ID_UNIX in enabled) {
            UNIX_MS_REGEX.find(stem)?.let { m ->
                val epoch = m.groupValues[1].toLongOrNull()
                if (epoch != null && epoch in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) {
                    return ParsedDate(epoch, "Unix (ms)", DateSourceKind.FILENAME, true)
                }
            }
            UNIX_SEC_REGEX.find(stem)?.let { m ->
                val sec = m.groupValues[1].toLongOrNull()
                val epoch = sec?.times(1000L)
                if (epoch != null && epoch in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) {
                    return ParsedDate(epoch, "Unix (sec)", DateSourceKind.FILENAME, true)
                }
            }
        }

        return null
    }

    /**
     * Converts a simple user-friendly date format (e.g. `yyyyMMdd_HHmmss`) into a matching regex
     * when the user does not want to write regex manually.
     */
    fun buildRegexFromDateFormat(dateFormat: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < dateFormat.length) {
            val ch = dateFormat[i]
            if (ch in listOf('y', 'M', 'd', 'H', 'h', 'm', 's', 'S')) {
                var j = i
                while (j < dateFormat.length && dateFormat[j] == ch) j++
                val count = j - i
                sb.append("\\d{").append(count).append("}")
                i = j
            } else {
                sb.append(Regex.escape(ch.toString()))
                i++
            }
        }
        return "(${sb})"
    }

    private fun parseCustomRule(
        stem: String,
        fullName: String,
        regexPattern: String,
        dateFormat: String,
        label: String,
        timeZone: TimeZone
    ): ParsedDate? {
        return runCatching {
            val regex = Regex(regexPattern)
            val match = regex.find(stem) ?: regex.find(fullName) ?: return null
            val raw = match.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() } ?: match.value
            val sdf = SimpleDateFormat(dateFormat, Locale.US).apply {
                isLenient = false
                this.timeZone = timeZone
            }
            val epoch = sdf.parse(raw)?.time ?: return null
            if (epoch !in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) return null
            val hasTime = dateFormat.contains('H') || dateFormat.contains('h') || dateFormat.contains('m')
            ParsedDate(epoch, label, DateSourceKind.FILENAME, hasTime)
        }.getOrNull()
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
        if (year !in 1990..2099 || month !in 1..12 || day !in 1..31) return null
        if (hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        return runCatching {
            val cal = Calendar.getInstance(timeZone, Locale.US).apply {
                isLenient = false
                clear()
                set(year, month - 1, day, hour, minute, second)
                set(Calendar.MILLISECOND, millis)
            }
            val ms = cal.timeInMillis
            if (ms in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) ms else null
        }.getOrNull()
    }
}

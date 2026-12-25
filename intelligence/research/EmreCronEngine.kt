package com.amresalehin.emregallery.intelligence.research

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

data class ParsedCron(
    val normalizedExpression: String,
    val minutes: Set<Int>,
    val hours: Set<Int>,
    val daysOfMonth: Set<Int>,
    val months: Set<Int>,
    val daysOfWeek: Set<Int> // 0 = Sunday .. 6 = Saturday
)

enum class AutomationSchedulePreset(val label: String, val cron: String) {
    DAILY_MORNING("Daily 8:00 AM", "0 8 * * *"),
    DAILY_EVENING("Daily 8:00 PM", "0 20 * * *"),
    WEEKLY_SUNDAY("Weekly Sun 9:00 AM", "0 9 * * 0"),
    EVERY_12_HOURS("Every 12 hours", "0 */12 * * *")
}

/**
 * Zero-dependency 5-field Unix cron parser, next-run calculator, and human-readable
 * schedule descriptor (replaces Khoj's APScheduler + cron_descriptor on Android).
 *
 * Enforces Khoj's safety guardrail disallowing every-minute schedules on mobile.
 */
object EmreCronEngine {

    private val DAY_NAMES = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

    fun normalize(rawCron: String): String {
        val parts = rawCron.trim().replace("?", "*").split(Regex("\\s+"))
        return if (parts.size >= 5) parts.take(5).joinToString(" ") else rawCron.trim()
    }

    fun parse(rawCron: String): Result<ParsedCron> = runCatching {
        val normalized = normalize(rawCron)
        val fields = normalized.split(" ")
        require(fields.size == 5) { "Cron expression must have 5 fields (min hour dom month dow)." }

        val minuteField = fields[0]
        require(minuteField != "*" && !minuteField.startsWith("*/")) {
            "Sub-hourly or every-minute schedules are disabled to protect battery."
        }

        val minutes = parseField(minuteField, 0, 59)
        val hours = parseField(fields[1], 0, 23)
        val doms = parseField(fields[2], 1, 31)
        val months = parseField(fields[3], 1, 12)
        val dows = parseField(fields[4], 0, 7).map { if (it == 7) 0 else it }.toSet()

        ParsedCron(
            normalizedExpression = normalized,
            minutes = minutes,
            hours = hours,
            daysOfMonth = doms,
            months = months,
            daysOfWeek = dows
        )
    }

    fun isValid(rawCron: String): Boolean = parse(rawCron).isSuccess

    /**
     * Computes the next fire timestamp strictly after [afterMillis] (up to 1 year ahead).
     */
    fun nextRunMillis(
        rawCron: String,
        afterMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long? {
        val parsed = parse(rawCron).getOrNull() ?: return null
        var cursor = Instant.ofEpochMilli(afterMillis)
            .atZone(zoneId)
            .withSecond(0)
            .withNano(0)
            .plusMinutes(1)

        val limit = cursor.plusYears(1)
        while (cursor.isBefore(limit)) {
            if (cursor.monthValue !in parsed.months) {
                cursor = cursor.plusMonths(1).withDayOfMonth(1).withHour(0).withMinute(0)
                continue
            }
            val dowZeroSun = cursor.dayOfWeek.value % 7 // Mon=1..Sat=6, Sun=7->0
            if (cursor.dayOfMonth !in parsed.daysOfMonth || dowZeroSun !in parsed.daysOfWeek) {
                cursor = cursor.plusDays(1).withHour(0).withMinute(0)
                continue
            }
            if (cursor.hour !in parsed.hours) {
                cursor = cursor.plusHours(1).withMinute(0)
                continue
            }
            if (cursor.minute !in parsed.minutes) {
                cursor = cursor.plusMinutes(1)
                continue
            }
            return cursor.toInstant().toEpochMilli()
        }
        return null
    }

    fun describe(rawCron: String): String {
        val parsed = parse(rawCron).getOrNull() ?: return rawCron
        val fields = parsed.normalizedExpression.split(" ")
        val min = parsed.minutes.min()
        val timeStr = if (parsed.hours.size == 1 && parsed.minutes.size == 1) {
            formatTime(parsed.hours.first(), min)
        } else null

        if (fields[1].startsWith("*/") && fields[2] == "*" && fields[3] == "*" && fields[4] == "*") {
            val step = fields[1].removePrefix("*/").toIntOrNull()
            if (step != null && step > 0) return "Every $step hours"
        }
        if (timeStr != null && fields[2] == "*" && fields[3] == "*" && fields[4] == "*") {
            return "Daily at $timeStr"
        }
        if (timeStr != null && fields[2] == "*" && fields[3] == "*" && fields[4] != "*") {
            val days = parsed.daysOfWeek.sorted().mapNotNull { DAY_NAMES.getOrNull(it) }.joinToString(", ")
            return "Every $days at $timeStr"
        }
        if (timeStr != null && fields[2] != "*" && fields[3] == "*" && fields[4] == "*") {
            return "Monthly on day ${fields[2]} at $timeStr"
        }
        return parsed.normalizedExpression
    }

    private fun formatTime(hour24: Int, minute: Int): String {
        val amPm = if (hour24 < 12) "AM" else "PM"
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        return String.format(Locale.US, "%d:%02d %s", hour12, minute, amPm)
    }

    private fun parseField(field: String, min: Int, max: Int): Set<Int> {
        val out = LinkedHashSet<Int>()
        for (segment in field.split(",")) {
            val trimmed = segment.trim()
            require(trimmed.isNotEmpty()) { "Empty cron segment in '$field'" }
            val stepParts = trimmed.split("/")
            require(stepParts.size <= 2) { "Invalid step syntax '$trimmed'" }
            val step = if (stepParts.size == 2) {
                stepParts[1].toIntOrNull()?.takeIf { it > 0 }
                    ?: throw IllegalArgumentException("Invalid step value in '$trimmed'")
            } else 1

            val rangePart = stepParts[0]
            val (start, end) = when {
                rangePart == "*" -> min to max
                "-" in rangePart -> {
                    val bounds = rangePart.split("-")
                    require(bounds.size == 2) { "Invalid range '$rangePart'" }
                    val a = bounds[0].toInt()
                    val b = bounds[1].toInt()
                    require(a in min..max && b in min..max && a <= b) {
                        "Range $a-$b out of bounds [$min..$max]"
                    }
                    a to b
                }
                else -> {
                    val v = rangePart.toInt()
                    require(v in min..max) { "Value $v out of bounds [$min..$max]" }
                    if (stepParts.size == 2) v to max else v to v
                }
            }
            var cur = start
            while (cur <= end) {
                out += cur
                cur += step
            }
        }
        require(out.isNotEmpty()) { "No values matched in cron field '$field'" }
        return out
    }
}

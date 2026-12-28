package com.amresalehin.emregallery.studio.batchorganizer

import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Pure, unit-testable token expansion, filename rename formatting, folder path formatting,
 * case transforms, and filename sanitization.
 */
object BatchTokenFormatter {

    private val RANDOM_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    private val secureRandom = SecureRandom()
    private val CUSTOM_DT_TOKEN_REGEX = Regex("""\{DT:([^}]+)\}""")

    fun formatRenameTarget(
        originalName: String,
        parentFolderName: String,
        fileLastModifiedMillis: Long,
        metadata: BatchFileMetadata,
        config: BatchRenameConfig,
        counterValue: Int,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val dotIndex = originalName.lastIndexOf('.')
        val origStem = if (dotIndex > 0) originalName.substring(0, dotIndex) else originalName
        val origExt = if (dotIndex > 0 && dotIndex < originalName.lastIndex) originalName.substring(dotIndex + 1) else ""

        val effectiveDateMs = metadata.captureDateMillis
            ?: BatchFilenameDateParser.parse(originalName, timeZone = timeZone)?.epochMillis
            ?: fileLastModifiedMillis.takeIf { it > 0L }
            ?: System.currentTimeMillis()

        val counterStr = counterValue.toString().padStart(config.counterPadDigits.coerceIn(1, 8), '0')

        var stem = if (config.randomizeLength > 0) {
            randomAlphanumeric(config.randomizeLength.coerceIn(4, 32))
        } else if (config.formatTemplate.isNotBlank()) {
            applyTokens(
                template = config.formatTemplate,
                origStem = origStem,
                origExt = origExt,
                parentName = parentFolderName,
                dateMillis = effectiveDateMs,
                meta = metadata,
                counterStr = counterStr,
                timeZone = timeZone,
                isPathTemplate = false
            )
        } else {
            origStem
        }

        // Find & Replace
        if (config.findText.isNotEmpty()) {
            stem = if (config.useRegex) {
                runCatching {
                    val opts = if (config.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                    Regex(config.findText, opts).replace(stem, config.replaceText)
                }.getOrDefault(stem)
            } else {
                stem.replace(config.findText, config.replaceText, ignoreCase = !config.caseSensitive)
            }
        }

        // Append counter if toggled on and template didn't already include {COUNTER}
        if (config.useCounter && !config.formatTemplate.contains("{COUNTER}", ignoreCase = true)) {
            stem = if (stem.isEmpty()) counterStr else "${stem}_$counterStr"
        }

        // Prefix & Suffix
        stem = "${config.prefix}$stem${config.suffix}"

        // Case transform
        stem = applyCaseTransform(stem, config.caseTransform)
        stem = sanitizeFileNamePart(stem).ifBlank { origStem }

        val ext = if (origExt.isNotEmpty()) {
            applyCaseTransform(origExt, config.extensionCase)
        } else ""

        return if (ext.isNotEmpty()) "$stem.$ext" else stem
    }

    fun formatFolderPath(
        template: String,
        originalName: String,
        parentFolderName: String,
        fileLastModifiedMillis: Long,
        metadata: BatchFileMetadata,
        fallbackFolder: String,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val dotIndex = originalName.lastIndexOf('.')
        val origStem = if (dotIndex > 0) originalName.substring(0, dotIndex) else originalName
        val origExt = if (dotIndex > 0 && dotIndex < originalName.lastIndex) originalName.substring(dotIndex + 1) else ""

        val effectiveDateMs = metadata.captureDateMillis
            ?: BatchFilenameDateParser.parse(originalName, timeZone = timeZone)?.epochMillis
            ?: fileLastModifiedMillis.takeIf { it > 0L }

        val resolved = applyTokens(
            template = template,
            origStem = origStem,
            origExt = origExt,
            parentName = parentFolderName,
            dateMillis = effectiveDateMs,
            meta = metadata,
            counterStr = "001",
            timeZone = timeZone,
            isPathTemplate = true
        )

        val segments = resolved.split('/', '\\')
            .map { sanitizeFileNamePart(it) }
            .filter { it.isNotBlank() && it != "." && it != ".." }

        return if (segments.isEmpty()) {
            sanitizeFileNamePart(fallbackFolder).ifBlank { "Unsorted" }
        } else {
            segments.joinToString("/")
        }
    }

    private fun applyTokens(
        template: String,
        origStem: String,
        origExt: String,
        parentName: String,
        dateMillis: Long?,
        meta: BatchFileMetadata,
        counterStr: String,
        timeZone: TimeZone,
        isPathTemplate: Boolean
    ): String {
        val date = dateMillis?.let { Date(it) }
        fun fmt(pattern: String): String {
            if (date == null) return ""
            return runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { this.timeZone = timeZone }.format(date)
            }.getOrDefault("")
        }

        // First expand custom {DT:...} tokens (supports single quotes like {DT:'IMG_'yyyyMMdd})
        var out = CUSTOM_DT_TOKEN_REGEX.replace(template) { m ->
            val pattern = m.groupValues[1]
            fmt(pattern)
        }

        val replacements = linkedMapOf(
            // Combined date tokens must be expanded before their component tokens.
            "{YYYY-MM-DD}" to fmt("yyyy-MM-dd"),
            "{YYYY-MM}" to fmt("yyyy-MM"),
            "{YYYY}" to fmt("yyyy"),
            "{YY}" to fmt("yy"),
            "{MM}" to fmt("MM"),
            "{DD}" to fmt("dd"),
            "{HH}" to fmt("HH"),
            "{mm}" to fmt("mm"),
            "{ss}" to fmt("ss"),
            "{SSS}" to fmt("SSS"),
            "{DATE}" to fmt("yyyy-MM-dd"),
            "{TIME}" to fmt("HH-mm-ss"),
            "{DATETIME}" to fmt("yyyyMMdd_HHmmss"),
            "{DAY_NAME}" to fmt("EEEE"),
            "{MONTH_NAME}" to fmt("MMMM"),
            "{EPOCH}" to (dateMillis?.div(1000L)?.toString().orEmpty()),
            "{MAKE}" to meta.make,
            "{MODEL}" to meta.model,
            "{LENS}" to meta.lens,
            "{ISO}" to (meta.iso?.toString().orEmpty()),
            "{FSTOP}" to meta.fStop,
            "{SHUTTER}" to meta.shutterSpeed,
            "{FOCAL}" to meta.focalLength,
            "{WIDTH}" to (meta.width.takeIf { it > 0 }?.toString().orEmpty()),
            "{HEIGHT}" to (meta.height.takeIf { it > 0 }?.toString().orEmpty()),
            "{RES}" to (if (meta.width > 0 && meta.height > 0) "${meta.width}x${meta.height}" else ""),
            "{ORIENTATION}" to (meta.orientation.takeIf { it > 0 }?.toString().orEmpty()),
            "{ARTIST}" to meta.artist,
            "{COPYRIGHT}" to meta.copyright,
            "{COUNTRY}" to meta.country,
            "{STATE}" to meta.state,
            "{CITY}" to meta.city,
            "{SUBLOCATION}" to meta.sublocation,
            "{LAT}" to (meta.latitude?.let { String.format(Locale.US, "%.4f", it) }.orEmpty()),
            "{LON}" to (meta.longitude?.let { String.format(Locale.US, "%.4f", it) }.orEmpty()),
            "{NAME}" to origStem,
            "{EXT}" to origExt.uppercase(Locale.ROOT),
            "{PARENT}" to parentName,
            "{COUNTER}" to counterStr,
            "{RANDOM}" to randomAlphanumeric(8),
            "{UUID}" to UUID.randomUUID().toString().take(8)
        )

        for ((token, value) in replacements) {
            if (out.contains(token)) {
                out = out.replace(token, value)
            }
        }

        if (!isPathTemplate) {
            // Collapse redundant separators created when an optional EXIF token (e.g. {MODEL}) was empty
            out = out.replace(Regex("_{2,}"), "_")
                .replace(Regex("-{2,}"), "-")
                .replace(Regex("\\s{2,}"), " ")
                .trim('_', '-', ' ')
        }
        return out
    }

    internal fun applyCaseTransform(input: String, transform: RenameCaseTransform): String = when (transform) {
        RenameCaseTransform.ORIGINAL -> input
        RenameCaseTransform.LOWERCASE -> input.lowercase(Locale.ROOT)
        RenameCaseTransform.UPPERCASE -> input.uppercase(Locale.ROOT)
        RenameCaseTransform.TITLE_CASE -> input.split(Regex("(?<=[\\s_-])|(?=[\\s_-])")).joinToString("") { part ->
            if (part.isNotEmpty() && part[0].isLetter()) {
                part[0].titlecase(Locale.ROOT) + part.substring(1).lowercase(Locale.ROOT)
            } else part
        }
        RenameCaseTransform.SNAKE_CASE -> input.trim()
            .replace(Regex("[\\s-]+"), "_")
            .replace(Regex("([a-z0-9])([A-Z])"), "$1_$2")
            .lowercase(Locale.ROOT)
    }

    internal fun sanitizeFileNamePart(raw: String): String =
        raw.replace(Regex("[/\\\\:*?\"<>|\\u0000-\\u001F]"), "_").trim().trim('.')

    private fun randomAlphanumeric(length: Int): String = buildString(length) {
        repeat(length) {
            append(RANDOM_ALPHABET[secureRandom.nextInt(RANDOM_ALPHABET.length)])
        }
    }
}

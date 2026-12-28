package com.amresalehin.emregallery.files.explorer

import com.amresalehin.emregallery.search.FuzzySearchMatcher
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Hints derived from a parsed File Explorer query so [FileExplorerDatabase] can push
 * as much filtering as possible into SQLite FTS4 and B-tree indexes before Kotlin scoring.
 */
data class FileSearchSqlHints(
    val ftsMatchExpression: String?,
    val likeTokens: List<String>,
    val extensions: Set<String>,
    val category: FileCategory?,
    val foldersOnly: Boolean,
    val filesOnly: Boolean,
    val minSizeBytes: Long?,
    val maxSizeBytes: Long?,
    val modifiedAfterMillis: Long?,
    val modifiedBeforeMillis: Long?,
    val pathContains: List<String>,
    val showHidden: Boolean,
    val canUseFtsFastPath: Boolean,
    val supportsFuzzyFallback: Boolean
)

/**
 * Pure-Kotlin search query parser, multi-field fuzzy matcher, and relevance ranker
 * for the built-in File Explorer.
 *
 * Supported syntax:
 * - Plain keywords with diacritic folding, camelCase/separator tokenization, and typo tolerance
 * - Parent folder / relative path matching (e.g. `whatsapp pdf`, `dcim invoice`)
 * - Quoted phrases (`"tax return"`)
 * - Wildcards (`*`, `?`), OR (`|`), negation (`!term` or `-term`), and regex mode
 * - Inline structured operators:
 *   - `ext:pdf` or `ext:jpg,png`
 *   - `type:image|video|audio|doc|docs|archive|apk|folder|file`
 *   - `is:folder|dir|file|hidden|large|recent`
 *   - `size:>10mb`, `size:>=50m`, `size:<1mb`, `size:<=500kb`
 *   - `in:downloads`, `folder:dcim`, `path:whatsapp`
 *   - `date:today|24h|7d|30d`, `after:YYYY-MM-DD`, `before:YYYY-MM-DD`
 */
object FileExplorerSearchEngine {

    private const val LARGE_FILE_THRESHOLD_BYTES = 50L * 1024L * 1024L
    private const val RECENT_WINDOW_MILLIS = 7L * 24L * 60L * 60L * 1000L

    data class CompiledToken(
        val raw: String,
        val normalized: String,
        val negated: Boolean,
        val isQuoted: Boolean,
        val globRegex: Regex?,
        val asciiCharMask: Long = computePureAsciiAlnumMask(normalized),
        val maxFuzzyEdits: Int = maxFuzzyEditsForLength(normalized.length)
    )

    data class CompiledBranch(
        val tokens: List<CompiledToken>
    )

    data class ContentTextHit(
        val score: Int,
        val matchStart: Int,
        val matchLength: Int
    )

    data class CompiledFileSearch(
        val rawQuery: String,
        val useRegex: Boolean,
        val regex: Regex?,
        val hasTextQuery: Boolean,
        val effectiveFilter: FileSearchFilter,
        val extensions: Set<String>,
        val filesOnly: Boolean,
        val pathIncludes: List<String>,
        val pathExcludes: List<String>,
        val sqlHints: FileSearchSqlHints,
        internal val branches: List<CompiledBranch>,
        val normalizedRawQuery: String = normalizeForMatch(rawQuery)
    )

    fun compile(
        rawQuery: String,
        baseFilter: FileSearchFilter,
        nowMillis: Long = System.currentTimeMillis()
    ): CompiledFileSearch {
        val trimmed = rawQuery.trim()
        if (baseFilter.useRegex) {
            val regex = if (trimmed.isEmpty()) {
                null
            } else {
                runCatching { Regex(trimmed, RegexOption.IGNORE_CASE) }.getOrNull()
            }
            val sqlHints = FileSearchSqlHints(
                ftsMatchExpression = null,
                likeTokens = emptyList(),
                extensions = emptySet(),
                category = baseFilter.category,
                foldersOnly = baseFilter.foldersOnly,
                filesOnly = false,
                minSizeBytes = baseFilter.minSizeBytes,
                maxSizeBytes = baseFilter.maxSizeBytes,
                modifiedAfterMillis = baseFilter.modifiedAfterMillis,
                modifiedBeforeMillis = baseFilter.modifiedBeforeMillis,
                pathContains = emptyList(),
                showHidden = baseFilter.showHidden,
                canUseFtsFastPath = false,
                supportsFuzzyFallback = false
            )
            return CompiledFileSearch(
                rawQuery = trimmed,
                useRegex = true,
                regex = regex,
                hasTextQuery = trimmed.isNotEmpty(),
                effectiveFilter = baseFilter,
                extensions = emptySet(),
                filesOnly = false,
                pathIncludes = emptyList(),
                pathExcludes = emptyList(),
                sqlHints = sqlHints,
                branches = emptyList()
            )
        }

        val extensions = LinkedHashSet<String>()
        val pathIncludes = ArrayList<String>()
        val pathExcludes = ArrayList<String>()
        var category = baseFilter.category
        var foldersOnly = baseFilter.foldersOnly
        var filesOnly = false
        var minSize = baseFilter.minSizeBytes
        var maxSize = baseFilter.maxSizeBytes
        var modifiedAfter = baseFilter.modifiedAfterMillis
        var modifiedBefore = baseFilter.modifiedBeforeMillis
        var showHidden = baseFilter.showHidden
        var searchContent = baseFilter.searchContent

        val rawBranches = splitTopLevelOr(trimmed)
        val compiledBranches = ArrayList<CompiledBranch>(rawBranches.size)

        for (rawBranch in rawBranches) {
            val parts = tokenizeQueryParts(rawBranch)
            val textTokens = ArrayList<CompiledToken>(parts.size)
            for ((part, wasQuoted) in parts) {
                if (!wasQuoted) {
                    val negatedOp = (part.startsWith("!") || part.startsWith("-")) && part.length > 1
                    val opBody = if (negatedOp) part.substring(1) else part
                    val colonIdx = opBody.indexOf(':')
                    if (colonIdx > 0 && colonIdx + 1 < opBody.length) {
                        val key = opBody.substring(0, colonIdx).lowercase(Locale.ROOT)
                        val value = opBody.substring(colonIdx + 1).trim().trim('"')
                        var consumed = true
                        when (key) {
                            "ext", "extension" -> {
                                value.split(',')
                                    .map { it.trim().trimStart('.').lowercase(Locale.ROOT) }
                                    .filter { it.isNotEmpty() }
                                    .forEach { extensions.add(it) }
                            }
                            "type", "kind", "cat", "category" -> {
                                when (value.lowercase(Locale.ROOT)) {
                                    "folder", "folders", "dir", "dirs", "directory" -> {
                                        foldersOnly = !negatedOp
                                        if (negatedOp) filesOnly = true
                                    }
                                    "file", "files" -> {
                                        filesOnly = !negatedOp
                                        if (negatedOp) foldersOnly = true
                                    }
                                    "image", "images", "img", "photo", "photos", "pic", "pics" -> {
                                        category = FileCategory.IMAGES
                                    }
                                    "video", "videos", "vid", "movie", "movies" -> {
                                        category = FileCategory.VIDEOS
                                    }
                                    "audio", "music", "song", "songs", "sound" -> {
                                        category = FileCategory.AUDIO
                                    }
                                    "doc", "docs", "document", "documents", "text" -> {
                                        category = FileCategory.DOCUMENTS
                                    }
                                    "archive", "archives", "zip", "compressed" -> {
                                        category = FileCategory.ARCHIVES
                                    }
                                    "apk", "apks", "app", "apps" -> {
                                        category = FileCategory.APKS
                                    }
                                    "large", "big" -> {
                                        category = FileCategory.LARGE_FILES
                                    }
                                    "recent" -> {
                                        category = FileCategory.RECENT
                                    }
                                    else -> consumed = false
                                }
                            }
                            "is" -> {
                                when (value.lowercase(Locale.ROOT)) {
                                    "folder", "dir", "directory" -> {
                                        if (negatedOp) filesOnly = true else foldersOnly = true
                                    }
                                    "file" -> {
                                        if (negatedOp) foldersOnly = true else filesOnly = true
                                    }
                                    "hidden" -> {
                                        if (!negatedOp) showHidden = true
                                    }
                                    "large", "big" -> {
                                        minSize = maxOf(minSize ?: 0L, LARGE_FILE_THRESHOLD_BYTES)
                                    }
                                    "recent" -> {
                                        modifiedAfter = maxOf(modifiedAfter ?: 0L, nowMillis - RECENT_WINDOW_MILLIS)
                                    }
                                    else -> consumed = false
                                }
                            }
                            "size" -> {
                                val parsed = parseSizeConstraint(value)
                                if (parsed != null) {
                                    val (op, bytes) = parsed
                                    when (op) {
                                        ">", ">=" -> minSize = maxOf(minSize ?: 0L, bytes)
                                        "<", "<=" -> maxSize = minOf(maxSize ?: Long.MAX_VALUE, bytes)
                                        else -> {
                                            minSize = bytes
                                            maxSize = bytes
                                        }
                                    }
                                } else {
                                    consumed = false
                                }
                            }
                            "in", "folder", "path", "dir" -> {
                                val norm = normalizeForMatch(value)
                                if (norm.isNotEmpty()) {
                                    if (negatedOp) pathExcludes.add(norm) else pathIncludes.add(norm)
                                }
                            }
                            "date", "modified" -> {
                                val cutoff = parseRelativeDateCutoff(value, nowMillis)
                                if (cutoff != null) {
                                    modifiedAfter = maxOf(modifiedAfter ?: 0L, cutoff)
                                } else {
                                    val dayRange = parseIsoDateRange(value)
                                    if (dayRange != null) {
                                        modifiedAfter = maxOf(modifiedAfter ?: 0L, dayRange.first)
                                        modifiedBefore = minOf(modifiedBefore ?: Long.MAX_VALUE, dayRange.second)
                                    } else {
                                        consumed = false
                                    }
                                }
                            }
                            "after", "since" -> {
                                val ts = parseIsoDateRange(value)?.first ?: parseRelativeDateCutoff(value, nowMillis)
                                if (ts != null) {
                                    modifiedAfter = maxOf(modifiedAfter ?: 0L, ts)
                                } else {
                                    consumed = false
                                }
                            }
                            "before", "until" -> {
                                val ts = parseIsoDateRange(value)?.second
                                if (ts != null) {
                                    modifiedBefore = minOf(modifiedBefore ?: Long.MAX_VALUE, ts)
                                } else {
                                    consumed = false
                                }
                            }
                            "content", "text", "body" -> {
                                if (value.isNotEmpty()) {
                                    searchContent = true
                                    val norm = normalizeForMatch(value)
                                    val globRegex = if (value.contains('*') || value.contains('?')) {
                                        globToRegex(value.lowercase(Locale.ROOT))
                                    } else {
                                        null
                                    }
                                    textTokens.add(
                                        CompiledToken(
                                            raw = value,
                                            normalized = norm,
                                            negated = negatedOp,
                                            isQuoted = value.contains(' '),
                                            globRegex = globRegex
                                        )
                                    )
                                } else {
                                    consumed = false
                                }
                            }
                            else -> consumed = false
                        }
                        if (consumed) continue
                    }
                }

                val negated = !wasQuoted && (part.startsWith("!") || part.startsWith("-")) && part.length > 1
                val expr = if (negated) part.substring(1) else part
                if (expr.isEmpty()) continue
                val norm = normalizeForMatch(expr)
                val globRegex = if (!wasQuoted && (expr.contains('*') || expr.contains('?'))) {
                    globToRegex(expr.lowercase(Locale.ROOT))
                } else {
                    null
                }
                textTokens.add(
                    CompiledToken(
                        raw = expr,
                        normalized = norm,
                        negated = negated,
                        isQuoted = wasQuoted,
                        globRegex = globRegex
                    )
                )
            }
            if (textTokens.isNotEmpty()) {
                compiledBranches.add(CompiledBranch(textTokens))
            }
        }

        val effectiveFilter = baseFilter.copy(
            minSizeBytes = minSize,
            maxSizeBytes = maxSize,
            modifiedAfterMillis = modifiedAfter,
            modifiedBeforeMillis = modifiedBefore,
            category = category,
            foldersOnly = foldersOnly,
            showHidden = showHidden,
            searchContent = searchContent
        )

        val ftsExpr = buildFtsMatchExpression(compiledBranches, pathIncludes)
        val likeTokens = extractSqlLikeTokens(compiledBranches)
        val hasPositiveTextTokens = compiledBranches.any { branch ->
            branch.tokens.any { !it.negated }
        }
        val hasWildcardOrNegationOnly = compiledBranches.any { branch ->
            branch.tokens.any { it.globRegex != null }
        }
        val sqlHints = FileSearchSqlHints(
            ftsMatchExpression = ftsExpr,
            likeTokens = likeTokens,
            extensions = extensions,
            category = effectiveFilter.category,
            foldersOnly = effectiveFilter.foldersOnly,
            filesOnly = filesOnly,
            minSizeBytes = effectiveFilter.minSizeBytes,
            maxSizeBytes = effectiveFilter.maxSizeBytes,
            modifiedAfterMillis = effectiveFilter.modifiedAfterMillis,
            modifiedBeforeMillis = effectiveFilter.modifiedBeforeMillis,
            pathContains = pathIncludes,
            showHidden = effectiveFilter.showHidden,
            canUseFtsFastPath = !ftsExpr.isNullOrBlank(),
            supportsFuzzyFallback = hasPositiveTextTokens && !hasWildcardOrNegationOnly
        )

        return CompiledFileSearch(
            rawQuery = trimmed,
            useRegex = false,
            regex = null,
            hasTextQuery = compiledBranches.isNotEmpty(),
            effectiveFilter = effectiveFilter,
            extensions = extensions,
            filesOnly = filesOnly,
            pathIncludes = pathIncludes,
            pathExcludes = pathExcludes,
            sqlHints = sqlHints,
            branches = compiledBranches
        )
    }

    /**
     * Checks whether [entry] satisfies all structural filters (hidden, foldersOnly/filesOnly,
     * category, extension, size, modified time, and `in:`/`folder:` path constraints).
     */
    fun matchesStructuredFilter(
        entry: FileEntry,
        compiled: CompiledFileSearch,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val filter = compiled.effectiveFilter
        if (!filter.showHidden && entry.isHidden) return false
        if (filter.foldersOnly && !entry.isDirectory) return false
        if (compiled.filesOnly && entry.isDirectory) return false

        if (compiled.extensions.isNotEmpty()) {
            if (entry.isDirectory) return false
            if (entry.extension.lowercase(Locale.ROOT) !in compiled.extensions) return false
        }

        if (filter.category != null && filter.category != FileCategory.ALL) {
            if (entry.isDirectory) return false
            val matchesCat = when (filter.category) {
                FileCategory.LARGE_FILES -> entry.sizeBytes >= LARGE_FILE_THRESHOLD_BYTES
                FileCategory.RECENT -> (nowMillis - entry.lastModifiedMillis) <= RECENT_WINDOW_MILLIS
                else -> entry.category == filter.category
            }
            if (!matchesCat) return false
        }
        if (filter.minSizeBytes != null) {
            if (entry.isDirectory || entry.sizeBytes < filter.minSizeBytes) return false
        }
        if (filter.maxSizeBytes != null) {
            if (entry.isDirectory || entry.sizeBytes > filter.maxSizeBytes) return false
        }
        if (filter.modifiedAfterMillis != null && entry.lastModifiedMillis < filter.modifiedAfterMillis) {
            return false
        }
        if (filter.modifiedBeforeMillis != null && entry.lastModifiedMillis > filter.modifiedBeforeMillis) {
            return false
        }

        if (compiled.pathIncludes.isNotEmpty() || compiled.pathExcludes.isNotEmpty()) {
            val normPath = normalizeForMatch(entry.path)
            for (inc in compiled.pathIncludes) {
                if (!normPath.contains(inc)) return false
            }
            for (exc in compiled.pathExcludes) {
                if (normPath.contains(exc)) return false
            }
        }
        return true
    }

    /**
     * Evaluates a compiled query against a filename only (used for `FileExplorerEngine.matchesSearchQuery`).
     */
    fun matchesNameOnly(name: String, compiled: CompiledFileSearch): Boolean {
        if (!compiled.hasTextQuery) return true
        if (compiled.useRegex) {
            val rx = compiled.regex ?: return false
            return rx.containsMatchIn(name)
        }
        val normName = normalizeForMatch(name)
        val lowerName = name.lowercase(Locale.ROOT)
        return compiled.branches.any { branch ->
            branch.tokens.all { token ->
                val hit = scoreTokenAgainstText(
                    token = token,
                    rawLower = lowerName,
                    normalized = normName,
                    allowFuzzy = true
                ) > 0
                if (token.negated) !hit else hit
            }
        }
    }

    /**
     * Scores [entry] against [compiled] across filename, stem, parent path, extension, and category.
     * Returns `0` for non-match, or `1..1000` where higher means a stronger match.
     */
    private class ScoredFileEntry(
        val entry: FileEntry,
        val score: Int
    )

    fun scoreEntry(
        entry: FileEntry,
        compiled: CompiledFileSearch,
        scopeRootPath: String = "",
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        if (!matchesStructuredFilter(entry, compiled, nowMillis)) return 0
        return scoreTextOnly(
            path = entry.path,
            name = entry.name,
            isDirectory = entry.isDirectory,
            extension = entry.extension,
            compiled = compiled,
            cleanScopeRoot = scopeRootPath.trimEnd('/')
        )
    }

    /**
     * Zero-allocation raw-column scorer for streaming SQLite cursor scans (structural SQL filters
     * are already enforced in SQLite; checks `pathExcludes` + full multi-field text/fuzzy scoring
     * before allocating any [FileEntry]).
     */
    internal fun scoreRawRow(
        path: String,
        name: String,
        isDirectory: Boolean,
        extension: String,
        compiled: CompiledFileSearch,
        cleanScopeRoot: String
    ): Int {
        if (compiled.pathExcludes.isNotEmpty()) {
            val normPath = normalizeForMatch(path)
            for (exc in compiled.pathExcludes) {
                if (normPath.contains(exc)) return 0
            }
        }
        return scoreTextOnly(
            path = path,
            name = name,
            isDirectory = isDirectory,
            extension = extension,
            compiled = compiled,
            cleanScopeRoot = cleanScopeRoot
        )
    }

    private fun scoreTextOnly(
        path: String,
        name: String,
        isDirectory: Boolean,
        extension: String,
        compiled: CompiledFileSearch,
        cleanScopeRoot: String
    ): Int {
        if (!compiled.hasTextQuery) return 100

        if (compiled.useRegex) {
            val rx = compiled.regex ?: return 0
            return if (rx.containsMatchIn(name)) 850 else 0
        }

        val isAsciiName = isPureAscii(name)
        val lowerName = name.lowercase(Locale.ROOT)
        val normName = if (isAsciiName) lowerName.trim() else normalizeForMatch(name)
        val dotIdx = normName.lastIndexOf('.')
        val normStem = if (!isDirectory && dotIdx > 0) normName.substring(0, dotIdx) else normName
        val normExt = if (extension.isEmpty()) "" else extension.lowercase(Locale.ROOT)

        // Compute name bitmask and normalized parent path lazily only when actually needed.
        var nameMaskComputed = false
        var nameAsciiMask = 0L
        fun getNameMask(): Long {
            if (!nameMaskComputed) {
                nameAsciiMask = computeAsciiPresenceMask(normName)
                nameMaskComputed = true
            }
            return nameAsciiMask
        }

        var parentComputed = false
        var normParent = ""
        var parentMaskComputed = false
        var parentAsciiMask = 0L
        fun getNormParent(): String {
            if (!parentComputed) {
                val rel = computeRelativeParentPreTrimmed(path, cleanScopeRoot)
                normParent = if (rel.isNotEmpty()) normalizeForMatch(rel) else ""
                parentComputed = true
            }
            return normParent
        }
        fun getParentMask(): Long {
            if (!parentMaskComputed) {
                parentAsciiMask = computeAsciiPresenceMask(getNormParent())
                parentMaskComputed = true
            }
            return parentAsciiMask
        }

        var bestBranchScore = 0
        for (branch in compiled.branches) {
            var branchMatched = true
            var tokenScoreSum = 0
            var positiveCount = 0

            for (token in branch.tokens) {
                if (token.negated) {
                    val excludedInName = scoreTokenAgainstText(
                        token = token,
                        rawLower = lowerName,
                        normalized = normName,
                        allowFuzzy = false
                    ) > 0
                    val excludedInParent = !excludedInName &&
                        token.globRegex == null &&
                        getNormParent().let { it.isNotEmpty() && it.contains(token.normalized) }
                    if (excludedInName || excludedInParent) {
                        branchMatched = false
                        break
                    }
                    continue
                }

                positiveCount++
                val nameScore = scorePositiveTokenInName(
                    token = token,
                    rawLowerName = lowerName,
                    normName = normName,
                    normStem = normStem,
                    getNameMask = { getNameMask() }
                )
                val tokenScore = if (nameScore > 0) {
                    nameScore
                } else if (token.globRegex == null) {
                    // Fallback: match against extension or parent folder path
                    when {
                        normExt.isNotEmpty() && normExt == token.normalized -> 560
                        else -> {
                            val np = getNormParent()
                            when {
                                np.isNotEmpty() && np.contains(token.normalized) -> 420
                                np.isNotEmpty() &&
                                    token.maxFuzzyEdits > 0 &&
                                    passesAsciiFuzzyPreFilter(token, getParentMask()) &&
                                    FuzzySearchMatcher.score(np, token.normalized) >= 48 -> 320
                                else -> 0
                            }
                        }
                    }
                } else {
                    0
                }

                if (tokenScore == 0) {
                    branchMatched = false
                    break
                }
                tokenScoreSum += tokenScore
            }

            if (branchMatched) {
                var branchScore = if (positiveCount > 0) tokenScoreSum / positiveCount else 100
                // Bonus if the full unsplit normalized query matches the filename directly
                val normFullQuery = compiled.normalizedRawQuery
                if (normFullQuery.isNotEmpty() && positiveCount > 1) {
                    when {
                        normName == normFullQuery || normStem == normFullQuery -> branchScore = 1000
                        normName.startsWith(normFullQuery) -> branchScore = maxOf(branchScore, 920)
                        normName.contains(normFullQuery) -> branchScore = maxOf(branchScore, 800)
                    }
                }
                if (branchScore > bestBranchScore) {
                    bestBranchScore = branchScore
                }
            }
        }
        return bestBranchScore
    }

    /**
     * Filters and ranks [candidates] by relevance (when a text query is present) or
     * by foldersFirst + recency (when filter-only).
     */
    fun filterAndRank(
        candidates: Iterable<FileEntry>,
        compiled: CompiledFileSearch,
        scopeRootPath: String = "",
        maxResults: Int = Int.MAX_VALUE,
        nowMillis: Long = System.currentTimeMillis()
    ): List<FileEntry> {
        if (!compiled.hasTextQuery && !compiled.effectiveFilter.hasActiveConstraints &&
            compiled.extensions.isEmpty() && !compiled.filesOnly &&
            compiled.pathIncludes.isEmpty() && compiled.pathExcludes.isEmpty()
        ) {
            return emptyList()
        }

        val cleanScopeRoot = scopeRootPath.trimEnd('/')
        val scored = ArrayList<ScoredFileEntry>(128)
        for (entry in candidates) {
            if (!matchesStructuredFilter(entry, compiled, nowMillis)) continue
            val score = scoreTextOnly(
                path = entry.path,
                name = entry.name,
                isDirectory = entry.isDirectory,
                extension = entry.extension,
                compiled = compiled,
                cleanScopeRoot = cleanScopeRoot
            )
            if (score > 0) {
                scored.add(ScoredFileEntry(entry, score))
            }
        }
        if (scored.isEmpty()) return emptyList()

        if (compiled.hasTextQuery) {
            scored.sortWith(
                compareByDescending<ScoredFileEntry> { it.score }
                    .thenBy { it.entry.name.length }
                    .thenByDescending { it.entry.isDirectory }
                    .thenByDescending { it.entry.lastModifiedMillis }
            )
        } else {
            scored.sortWith(
                compareByDescending<ScoredFileEntry> { it.entry.isDirectory }
                    .thenByDescending { it.entry.lastModifiedMillis }
            )
        }

        val limit = if (maxResults <= 0) scored.size else minOf(maxResults, scored.size)
        val out = ArrayList<FileEntry>(limit)
        for (i in 0 until limit) {
            out.add(scored[i].entry)
        }
        return out
    }

    /**
     * Evaluates [compiled] against extracted file body [text], supporting regex,
     * OR (`|`), multi-term AND, quoted phrases, wildcards, negation, and diacritic folding.
     * Returns the match score and the character range of the first positive hit for snippet preview.
     */
    /**
     * Builds an SQLite FTS4 `MATCH` expression targeting `file_content_fts.body` for
     * O(log N) full-storage content search. Returns `null` when the query uses regex,
     * leading wildcards, or negation-only terms that require a streaming scan instead.
     */
    fun buildContentFtsExpression(compiled: CompiledFileSearch): String? {
        if (compiled.useRegex || compiled.branches.isEmpty()) return null
        val branchClauses = ArrayList<String>(compiled.branches.size)
        for (branch in compiled.branches) {
            val parts = ArrayList<String>(branch.tokens.size)
            var hasPositive = false
            for (token in branch.tokens) {
                if (token.globRegex != null) return null
                val words = extractFtsWords(token.normalized)
                if (words.isEmpty()) continue
                if (token.negated) {
                    if (token.isQuoted && words.size > 1) {
                        parts.add("NOT \"${words.joinToString(" ")}\"")
                    } else {
                        for (w in words) {
                            parts.add("NOT $w*")
                        }
                    }
                } else {
                    hasPositive = true
                    if (token.isQuoted && words.size > 1) {
                        parts.add("\"${words.joinToString(" ")}\"")
                    } else {
                        for (w in words) {
                            parts.add("$w*")
                        }
                    }
                }
            }
            if (!hasPositive) return null
            branchClauses.add(parts.joinToString(" "))
        }
        return when (branchClauses.size) {
            0 -> null
            1 -> branchClauses[0]
            else -> branchClauses.joinToString(" OR ")
        }
    }

    private fun isTokenChar(ch: Char): Boolean {
        if (ch.isLetterOrDigit()) return true
        val type = Character.getType(ch)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private fun extractFtsWords(normalized: String): List<String> {
        if (normalized.isEmpty()) return emptyList()
        val out = ArrayList<String>(4)
        val cur = StringBuilder()
        for (ch in normalized) {
            if (isTokenChar(ch)) {
                cur.append(ch)
            } else if (cur.isNotEmpty()) {
                out.add(cur.toString())
                cur.setLength(0)
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    fun matchContentText(
        text: String,
        compiled: CompiledFileSearch
    ): ContentTextHit? {
        if (!compiled.hasTextQuery || text.isEmpty()) return null
        if (compiled.useRegex) {
            val rx = compiled.regex ?: return null
            val m = rx.find(text) ?: return null
            val len = (m.range.last - m.range.first + 1).coerceAtLeast(1)
            return ContentTextHit(score = 720, matchStart = m.range.first, matchLength = len)
        }

        // Fast case-insensitive path on the original text first; fall back to diacritic-folded text
        // only when needed so we preserve exact snippet indices on normal ASCII/UTF-8 files.
        val lowerText = text.lowercase(Locale.ROOT)
        var lazyNormText: String? = null
        fun normText(): String {
            return lazyNormText ?: normalizeForMatch(text).also { lazyNormText = it }
        }

        var bestHit: ContentTextHit? = null
        for (branch in compiled.branches) {
            var branchMatched = true
            var scoreSum = 0
            var positiveCount = 0
            var firstHitStart = -1
            var firstHitLen = 0

            for (token in branch.tokens) {
                val rawNeedle = token.raw.lowercase(Locale.ROOT)
                val normNeedle = token.normalized
                if (token.negated) {
                    val found = when {
                        token.globRegex != null -> token.globRegex.containsMatchIn(lowerText)
                        rawNeedle.isNotEmpty() && lowerText.contains(rawNeedle) -> true
                        normNeedle.isNotEmpty() && normNeedle != rawNeedle && normText().contains(normNeedle) -> true
                        else -> false
                    }
                    if (found) {
                        branchMatched = false
                        break
                    }
                    continue
                }

                positiveCount++
                var hitStart = -1
                var hitLen = 0
                var tokenScore = 0

                if (token.globRegex != null) {
                    val m = token.globRegex.find(lowerText)
                    if (m != null) {
                        hitStart = m.range.first
                        hitLen = (m.range.last - m.range.first + 1).coerceAtLeast(1)
                        tokenScore = 640
                    }
                } else {
                    if (rawNeedle.isNotEmpty()) {
                        val idx = lowerText.indexOf(rawNeedle)
                        if (idx >= 0) {
                            hitStart = idx
                            hitLen = rawNeedle.length
                            val boundaryBefore = idx == 0 || !lowerText[idx - 1].isLetterOrDigit()
                            val afterIdx = idx + rawNeedle.length
                            val boundaryAfter = afterIdx >= lowerText.length || !lowerText[afterIdx].isLetterOrDigit()
                            tokenScore = when {
                                boundaryBefore && boundaryAfter -> 700
                                boundaryBefore -> 650
                                else -> 580
                            }
                        }
                    }
                    if (tokenScore == 0 && normNeedle.isNotEmpty() && normNeedle != rawNeedle) {
                        val nIdx = normText().indexOf(normNeedle)
                        if (nIdx >= 0) {
                            hitStart = nIdx.coerceAtMost((text.length - 1).coerceAtLeast(0))
                            hitLen = normNeedle.length
                            tokenScore = 560
                        }
                    }
                }

                if (tokenScore == 0) {
                    branchMatched = false
                    break
                }
                if (firstHitStart < 0 && hitStart >= 0) {
                    firstHitStart = hitStart
                    firstHitLen = hitLen
                }
                scoreSum += tokenScore
            }

            if (branchMatched && positiveCount > 0) {
                val avgScore = scoreSum / positiveCount
                if (bestHit == null || avgScore > bestHit.score) {
                    bestHit = ContentTextHit(
                        score = avgScore,
                        matchStart = firstHitStart.coerceAtLeast(0),
                        matchLength = firstHitLen.coerceAtLeast(1)
                    )
                }
            }
        }
        return bestHit
    }

    /**
     * Builds an FTS4-friendly token string from a filename or path by preserving the raw
     * text and also splitting on underscores, hyphens, dots, slashes, and camelCase boundaries
     * so searching `"2026"`, `"invoice"`, or `"budget"` matches `"invoice_2026.pdf"` or
     * `"MyBudgetSheet.xlsx"` in O(log N) via SQLite FTS4.
     */
    fun buildSearchableTokens(text: String): String {
        if (text.isBlank()) return ""
        val norm = normalizeForMatch(text)
        val sb = StringBuilder(norm.length * 2)
        sb.append(norm)
        sb.append(' ')
        var prevWasSep = true
        for (i in text.indices) {
            val ch = text[i]
            if (isTokenChar(ch)) {
                // Split camelCase ("MyBudget" -> "My Budget") and letter<->digit ("IMG2026" -> "IMG 2026")
                if (!prevWasSep && i > 0) {
                    val prev = text[i - 1]
                    val camelBoundary = ch.isUpperCase() && prev.isLowerCase()
                    val digitBoundary = (ch.isDigit() && prev.isLetter()) || (ch.isLetter() && prev.isDigit())
                    if (camelBoundary || digitBoundary) {
                        sb.append(' ')
                    }
                }
                sb.append(ch.lowercaseChar())
                prevWasSep = false
            } else {
                if (!prevWasSep) {
                    sb.append(' ')
                    prevWasSep = true
                }
            }
        }
        return normalizeForMatch(sb.toString())
    }

    // -------------------------------------------------------------------------
    // Internal scoring & parsing helpers
    // -------------------------------------------------------------------------

    private inline fun scorePositiveTokenInName(
        token: CompiledToken,
        rawLowerName: String,
        normName: String,
        normStem: String,
        getNameMask: () -> Long
    ): Int {
        if (token.globRegex != null) {
            return if (token.globRegex.matches(rawLowerName)) 860 else 0
        }
        val q = token.normalized
        if (q.isEmpty()) return 0

        if (normName == q || normStem == q) return 1000
        if (normName.startsWith(q)) return 900

        val idx = normName.indexOf(q)
        if (idx > 0) {
            val prev = normName[idx - 1]
            val isWordBoundary = !prev.isLetterOrDigit()
            return if (isWordBoundary) 820 else 740
        }

        // FuzzySearchMatcher requires token length >= 4 for edit-distance/subsequence matches;
        // shorter tokens already exhausted exact/prefix/substring checks above.
        if (token.isQuoted || token.maxFuzzyEdits == 0) return 0
        if (!passesAsciiFuzzyPreFilter(token, getNameMask())) return 0

        // Fuzzy + camelCase / typo-tolerant match via shared FuzzySearchMatcher
        val fuzzyScore = FuzzySearchMatcher.score(normName, q)
        if (fuzzyScore > 0) {
            return (480 + fuzzyScore * 2).coerceAtMost(700)
        }
        return 0
    }

    private fun scoreTokenAgainstText(
        token: CompiledToken,
        rawLower: String,
        normalized: String,
        allowFuzzy: Boolean
    ): Int {
        if (token.globRegex != null) {
            return if (token.globRegex.matches(rawLower)) 860 else 0
        }
        val q = token.normalized
        if (q.isEmpty()) return 0
        if (normalized == q) return 1000
        if (normalized.startsWith(q)) return 900
        if (normalized.contains(q)) return 740
        if (!allowFuzzy || token.isQuoted) return 0
        val fuzzy = FuzzySearchMatcher.score(normalized, q)
        return if (fuzzy > 0) (480 + fuzzy * 2).coerceAtMost(700) else 0
    }

    private fun formatFtsPrefixTerm(rawTerm: String): String {
        val lower = rawTerm.lowercase(Locale.ROOT)
        return if (lower == "and" || lower == "or" || lower == "not" || lower == "near") {
            "\"$lower\"*"
        } else {
            "$lower*"
        }
    }

    private fun buildFtsMatchExpression(
        branches: List<CompiledBranch>,
        pathIncludes: List<String>
    ): String? {
        if (branches.isEmpty() && pathIncludes.isEmpty()) return null

        val pathTerms = ArrayList<String>(2)
        for (p in pathIncludes) {
            for (sub in extractAlnumTokens(p)) {
                if (sub.isNotEmpty()) {
                    pathTerms.add(formatFtsPrefixTerm(sub))
                }
            }
        }

        if (branches.isEmpty()) {
            return if (pathTerms.isEmpty()) null else pathTerms.distinct().joinToString(" ")
        }

        val branchExprs = ArrayList<String>(branches.size)
        for (branch in branches) {
            val ftsTerms = ArrayList<String>(4)
            for (token in branch.tokens) {
                if (token.negated) continue
                if (token.globRegex != null) {
                    // Leading wildcards (e.g. "*ice.pdf") can match mid-word substrings that FTS4
                    // prefix search cannot see; route those to SQLite LIKE pre-filter instead.
                    if (token.raw.startsWith("*") || token.raw.startsWith("?")) {
                        return null
                    }
                    val literal = extractLongestLiteralSegment(token.raw)
                    if (literal.length >= 2) {
                        ftsTerms.add(formatFtsPrefixTerm(literal))
                    }
                    continue
                }
                val subTokens = extractAlnumTokens(token.normalized)
                for (sub in subTokens) {
                    if (sub.isNotEmpty()) {
                        ftsTerms.add(formatFtsPrefixTerm(sub))
                    }
                }
            }
            ftsTerms.addAll(pathTerms)
            if (ftsTerms.isEmpty()) {
                // If any OR branch cannot be narrowed via FTS4, avoid dropping matches from that branch
                return null
            }
            branchExprs.add(ftsTerms.distinct().joinToString(" "))
        }

        return when (branchExprs.size) {
            0 -> null
            1 -> branchExprs[0]
            else -> branchExprs.joinToString(" OR ")
        }
    }

    private fun extractSqlLikeTokens(branches: List<CompiledBranch>): List<String> {
        if (branches.size != 1) return emptyList()
        val out = ArrayList<String>(3)
        for (token in branches[0].tokens) {
            if (token.negated) continue
            if (token.globRegex != null) {
                val lit = extractLongestLiteralSegment(token.raw)
                if (lit.isNotEmpty()) out.add(lit)
            } else if (token.normalized.isNotEmpty()) {
                out.add(token.normalized)
            }
        }
        return out.distinct().take(4)
    }

    private fun extractLongestLiteralSegment(glob: String): String {
        var best = ""
        val sb = StringBuilder()
        for (ch in glob) {
            if (ch.isLetterOrDigit()) {
                sb.append(ch.lowercaseChar())
            } else {
                if (sb.length > best.length) best = sb.toString()
                sb.setLength(0)
            }
        }
        if (sb.length > best.length) best = sb.toString()
        return best
    }

    private fun extractAlnumTokens(text: String): List<String> {
        val out = ArrayList<String>(3)
        var start = -1
        for (i in text.indices) {
            if (text[i].isLetterOrDigit()) {
                if (start == -1) start = i
            } else if (start != -1) {
                out.add(text.substring(start, i))
                start = -1
            }
        }
        if (start != -1) out.add(text.substring(start))
        return out
    }

    private fun computeRelativeParentPreTrimmed(path: String, cleanRoot: String): String {
        val slash = path.lastIndexOf('/')
        if (slash <= 0) return ""
        val parent = path.substring(0, slash)
        return if (cleanRoot.isNotEmpty() && parent.startsWith(cleanRoot)) {
            val start = if (parent.length > cleanRoot.length && parent[cleanRoot.length] == '/') {
                cleanRoot.length + 1
            } else {
                cleanRoot.length
            }
            if (start < parent.length) parent.substring(start) else ""
        } else {
            parent
        }
    }

    private fun isPureAscii(text: String): Boolean {
        for (i in text.indices) {
            if (text[i].code >= 128) return false
        }
        return true
    }

    private fun maxFuzzyEditsForLength(len: Int): Int = when {
        len <= 3 -> 0
        len <= 6 -> 1
        else -> 2
    }

    private fun computePureAsciiAlnumMask(normalized: String): Long {
        if (normalized.isEmpty()) return 0L
        var mask = 0L
        for (i in normalized.indices) {
            val ch = normalized[i]
            val bit = when (ch) {
                in 'a'..'z' -> ch.code - 'a'.code
                in '0'..'9' -> 26 + (ch.code - '0'.code)
                else -> return 0L // non-alnum or non-ASCII: bypass pre-filter to guarantee 0 false negatives
            }
            mask = mask or (1L shl bit)
        }
        return mask
    }

    private fun computeAsciiPresenceMask(normalized: String): Long {
        var mask = 0L
        for (i in normalized.indices) {
            val ch = normalized[i]
            val bit = when (ch) {
                in 'a'..'z' -> ch.code - 'a'.code
                in '0'..'9' -> 26 + (ch.code - '0'.code)
                else -> -1
            }
            if (bit >= 0) {
                mask = mask or (1L shl bit)
            }
        }
        return mask
    }

    private fun passesAsciiFuzzyPreFilter(token: CompiledToken, targetMask: Long): Boolean {
        val qMask = token.asciiCharMask
        if (qMask == 0L) return true
        val missing = java.lang.Long.bitCount(qMask and targetMask.inv())
        return missing <= token.maxFuzzyEdits
    }

    private fun splitTopLevelOr(query: String): List<String> {
        if (query.isEmpty()) return emptyList()
        val result = ArrayList<String>(2)
        val current = StringBuilder()
        var inQuotes = false
        for (ch in query) {
            when {
                ch == '"' -> {
                    inQuotes = !inQuotes
                    current.append(ch)
                }
                ch == '|' && !inQuotes -> {
                    val piece = current.toString().trim()
                    if (piece.isNotEmpty()) result.add(piece)
                    current.setLength(0)
                }
                else -> current.append(ch)
            }
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) result.add(tail)
        return result
    }

    private fun tokenizeQueryParts(branch: String): List<Pair<String, Boolean>> {
        val parts = ArrayList<Pair<String, Boolean>>(4)
        var i = 0
        val n = branch.length
        while (i < n) {
            while (i < n && branch[i].isWhitespace()) i++
            if (i >= n) break
            if (branch[i] == '"') {
                val end = branch.indexOf('"', i + 1)
                if (end > i + 1) {
                    parts.add(branch.substring(i + 1, end) to true)
                    i = end + 1
                } else {
                    val rest = branch.substring(i + 1).trim()
                    if (rest.isNotEmpty()) parts.add(rest to true)
                    break
                }
            } else {
                val start = i
                while (i < n && !branch[i].isWhitespace()) i++
                parts.add(branch.substring(start, i) to false)
            }
        }
        return parts
    }

    private fun parseSizeConstraint(raw: String): Pair<String, Long>? {
        val s = raw.trim().lowercase(Locale.ROOT)
        if (s.isEmpty()) return null
        val op = when {
            s.startsWith(">=") -> ">="
            s.startsWith("<=") -> "<="
            s.startsWith(">") -> ">"
            s.startsWith("<") -> "<"
            else -> "="
        }
        val rest = s.removePrefix(op).trim()
        if (rest.isEmpty()) return null
        var numEnd = 0
        while (numEnd < rest.length && (rest[numEnd].isDigit() || rest[numEnd] == '.')) numEnd++
        if (numEnd == 0) return null
        val value = rest.substring(0, numEnd).toDoubleOrNull() ?: return null
        val unit = rest.substring(numEnd).trim()
        val multiplier = when (unit) {
            "", "b" -> 1.0
            "k", "kb" -> 1024.0
            "m", "mb" -> 1024.0 * 1024.0
            "g", "gb" -> 1024.0 * 1024.0 * 1024.0
            else -> return null
        }
        return op to (value * multiplier).toLong().coerceAtLeast(0L)
    }

    private fun parseRelativeDateCutoff(raw: String, nowMillis: Long): Long? {
        val s = raw.trim().lowercase(Locale.ROOT)
        val hourMs = 60L * 60L * 1000L
        val dayMs = 24L * hourMs
        return when (s) {
            "today", "24h", "1d" -> nowMillis - dayMs
            "week", "7d", "1w" -> nowMillis - 7L * dayMs
            "month", "30d", "1m" -> nowMillis - 30L * dayMs
            "year", "365d", "1y" -> nowMillis - 365L * dayMs
            else -> {
                val num = s.dropLast(1).toLongOrNull() ?: return null
                when (s.lastOrNull()) {
                    'h' -> nowMillis - num * hourMs
                    'd' -> nowMillis - num * dayMs
                    'w' -> nowMillis - num * 7L * dayMs
                    else -> null
                }
            }
        }
    }

    private fun parseIsoDateRange(raw: String): Pair<Long, Long>? {
        val s = raw.trim()
        if (s.length != 10 || s[4] != '-' || s[7] != '-') return null
        return runCatching {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
                timeZone = TimeZone.getDefault()
                isLenient = false
            }
            val start = fmt.parse(s)?.time ?: return null
            val end = start + 24L * 60L * 60L * 1000L - 1L
            start to end
        }.getOrNull()
    }

    internal fun normalizeForMatch(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        var hasNonAscii = false
        for (i in trimmed.indices) {
            if (trimmed[i].code >= 128) {
                hasNonAscii = true
                break
            }
        }
        if (!hasNonAscii) return trimmed.lowercase(Locale.ROOT)
        val decomposed = Normalizer.normalize(trimmed, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (i in decomposed.indices) {
            val ch = decomposed[i]
            if (ch !in '\u0300'..'\u036F') {
                sb.append(ch)
            }
        }
        return sb.toString().lowercase(Locale.ROOT)
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder(glob.length + 8)
        sb.append('^')
        for (ch in glob) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                '.', '(', ')', '+', '|', '^', '$', '@', '%', '[', ']', '{', '}', '\\' -> {
                    sb.append('\\').append(ch)
                }
                else -> sb.append(ch)
            }
        }
        sb.append('$')
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }
}

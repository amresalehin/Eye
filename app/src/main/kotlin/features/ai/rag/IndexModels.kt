package com.amresalehin.emregallery.ai.rag

import com.amresalehin.emregallery.ai.speech.SpeechToTextEngine
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.notes.*

data class UnifiedKnowledgeHit(
    val uri: String,
    val kind: KnowledgeKind,
    val title: String,
    val snippet: String,
    val fusedScore: Float,
    val lexicalRank: Int? = null,
    val semanticRank: Int? = null,
    val tags: List<String> = emptyList()
)

data class FileIndexSkipDecision(
    val shouldIndex: Boolean,
    val reason: String
)

/** Indexing eligibility rules, ignored directories, bounded UTF-8 reading, and fingerprint cache. */
internal object UnifiedKnowledgePolicy {

    const val MAX_FILE_SIZE_BYTES = 15L * 1024L * 1024L

    const val MAX_CHUNKS_PER_FILE = KnowledgeIndexingSettings.MAX_CHUNKS_PER_FILE

    const val DEFAULT_RRF_K = 60f

    const val SEARCH_HEAD_BYTES = 2 * 1024 * 1024

    val fastFingerprintCache = ConcurrentHashMap<String, String>()

    val DEFAULT_IGNORED_DIRECTORIES: Set<String> = setOf(
        ".git", ".hg", ".svn", ".ts", ".gradle", ".idea", ".cache", ".venv",
        "node_modules", "build", "dist", "out", "target", "__pycache__",
        "thumbnails", ".thumbnails", "cache", "code_cache", "app_webview",
        "android", "lost.dir", ".android_secure", ".miui", ".recycle"
    )

    val INDEXABLE_EXTENSIONS: Set<String> = setOf(
        "md", "markdown", "txt", "log", "pdf", "docx", "docm", "xlsx", "xlsm", "pptx", "pptm",
        "odt", "ods", "odp", "epub", "rtf", "csv", "tsv",
        "json", "yaml", "yml", "xml", "html", "htm", "xhtml", "org",
        "tex", "bib", "srt", "vtt", "ini", "toml", "conf", "ics", "vcf",
        "kt", "java", "py", "js", "ts", "tsx", "c", "cpp", "h", "rs", "go", "sql", "sh"
    ) + SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS

    fun readHeadUtf8(file: File, maxBytes: Int = SEARCH_HEAD_BYTES): String {
        if (!file.exists() || !file.isFile) return ""
        val len = file.length()
        if (len <= 0L) return ""
        return runCatching {
            if (len <= maxBytes) {
                file.readText(Charsets.UTF_8)
            } else {
                file.inputStream().use { input ->
                    val buf = ByteArray(maxBytes)
                    var offset = 0
                    while (offset < maxBytes) {
                        val n = input.read(buf, offset, maxBytes - offset)
                        if (n <= 0) break
                        offset += n
                    }
                    if (offset > 0) String(buf, 0, offset, Charsets.UTF_8) else ""
                }
            }
        }.getOrDefault("")
    }

    fun isIgnoredDirectoryName(
        name: String,
        ignoredDirectories: Set<String> = DEFAULT_IGNORED_DIRECTORIES
    ): Boolean {
        val lower = name.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return false
        return lower in ignoredDirectories || lower.startsWith(".trash")
    }

    /**
     * Exact directory containment check (fixes prefix false-matches like `/docs` matching `/docs_archive`).
     */
    fun isPathInsideRoot(candidatePath: String, rootPath: String): Boolean {
        val normCandidate = candidatePath.replace('\\', '/').trimEnd('/')
        val normRoot = rootPath.replace('\\', '/').trimEnd('/')
        if (normRoot.isEmpty()) return false
        return normCandidate == normRoot || normCandidate.startsWith("$normRoot/")
    }

    fun evaluateFileForIndexing(
        file: File,
        cachedFingerprint: String? = null,
        allowedExtensions: Set<String> = INDEXABLE_EXTENSIONS,
        maxFileSizeBytes: Long = MAX_FILE_SIZE_BYTES
    ): FileIndexSkipDecision {
        if (!file.exists() || !file.isFile) {
            return FileIndexSkipDecision(false, "missing")
        }
        val ext = TagSpacesSidecarCodec.extractFileExtension(file.name)
        if (ext !in allowedExtensions) {
            return FileIndexSkipDecision(false, "unsupported_extension")
        }
        val size = file.length()
        if (size <= 0L) return FileIndexSkipDecision(false, "empty")
        if (size > maxFileSizeBytes) return FileIndexSkipDecision(false, "exceeds_size_cap")

        val fingerprint = fastFingerprint(file)
        if (cachedFingerprint != null && cachedFingerprint == fingerprint) {
            return FileIndexSkipDecision(false, "unchanged_mtime_size")
        }
        return FileIndexSkipDecision(true, "ready")
    }

    fun fastFingerprint(file: File): String = "${file.length()}:${file.lastModified()}"

    fun clearFastFingerprintCache() {
        fastFingerprintCache.clear()
    }
}

package com.amresalehin.emregallery.files.explorer

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

enum class FileOpenStrategy {
    GALLERY_VIEWER,
    PDF_VIEWER,
    GANDER_VIEWER,
    AUDIO_PLAYER,
    TEXT_EDITOR,
    ZIP_BROWSER,
    APK_INSPECTOR,
    HEX_OR_EXTERNAL
}

/**
 * Security, traversal, MIME-resolution, URI-sharing, and routing hardening utilities
 * for the Files Explorer.
 */
object FileExplorerHardening {

    const val MAX_FILENAME_UTF8_BYTES = 255

    private val APK_EXTENSIONS = setOf("apk", "apks", "xapk", "aab")
    private val ZIP_BROWSABLE_EXTENSIONS = setOf("zip", "jar", "cbz")

    private val EXTRA_TEXT_EXTENSIONS = setOf(
        "srt", "vtt", "ass", "ssa", "sub", "sbv",
        "json5", "jsonc", "scss", "sass", "less", "mjs", "cjs",
        "xhtml", "xsd", "xsl", "plist", "ics", "vcf",
        "tex", "latex", "rst", "org", "swift", "dart", "scala",
        "groovy", "lua", "r", "pl", "pm", "clj", "ex", "exs",
        "erl", "hs", "zig", "nim", "m", "mm", "cc", "cxx", "hh",
        "pyw", "fish", "cmd", "proto", "graphql", "gql",
        "diff", "patch", "cmake", "dockerfile", "makefile"
    )

    private val TEXT_APPLICATION_MIMES = setOf(
        "application/json",
        "application/xml",
        "application/javascript",
        "application/ecmascript",
        "application/x-yaml",
        "application/yaml",
        "application/toml",
        "application/sql",
        "application/x-sh",
        "application/x-httpd-php",
        "application/xhtml+xml",
        "application/x-subrip"
    )

    /**
     * Comprehensive 180+ extension MIME lookup table covering RAW photography,
     * modern image/video/audio codecs, office/ebook formats, source code,
     * archives, Android packages, subtitles, databases, and fonts.
     */
    val RICH_MIME_TYPES: Map<String, String> = mapOf(
        // RAW photos
        "dng" to "image/x-adobe-dng",
        "cr2" to "image/x-canon-cr2",
        "cr3" to "image/x-canon-cr3",
        "nef" to "image/x-nikon-nef",
        "nrw" to "image/x-nikon-nrw",
        "arw" to "image/x-sony-arw",
        "srf" to "image/x-sony-srf",
        "sr2" to "image/x-sony-sr2",
        "raf" to "image/x-fuji-raf",
        "orf" to "image/x-olympus-orf",
        "rw2" to "image/x-panasonic-rw2",
        "pef" to "image/x-pentax-pef",
        "raw" to "image/x-dcraw",
        "iiq" to "image/x-phaseone-iiq",

        // Modern & standard images
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "jpe" to "image/jpeg",
        "jfif" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "bmp" to "image/bmp",
        "dib" to "image/bmp",
        "heic" to "image/heic",
        "heif" to "image/heif",
        "avif" to "image/avif",
        "jxl" to "image/jxl",
        "svg" to "image/svg+xml",
        "svgz" to "image/svg+xml",
        "ico" to "image/x-icon",
        "cur" to "image/x-icon",
        "tif" to "image/tiff",
        "tiff" to "image/tiff",
        "psd" to "image/vnd.adobe.photoshop",
        "ai" to "application/postscript",
        "eps" to "application/postscript",
        "tga" to "image/x-tga",
        "exr" to "image/aces",
        "hdr" to "image/vnd.radiance",
        "jp2" to "image/jp2",
        "j2k" to "image/jp2",

        // Videos
        "mp4" to "video/mp4",
        "m4v" to "video/x-m4v",
        "mkv" to "video/x-matroska",
        "webm" to "video/webm",
        "ts" to "video/mp2t",
        "m2ts" to "video/mp2t",
        "mts" to "video/mp2t",
        "mov" to "video/quicktime",
        "qt" to "video/quicktime",
        "flv" to "video/x-flv",
        "f4v" to "video/x-f4v",
        "avi" to "video/x-msvideo",
        "wmv" to "video/x-ms-wmv",
        "asf" to "video/x-ms-asf",
        "3gp" to "video/3gpp",
        "3g2" to "video/3gpp2",
        "mpeg" to "video/mpeg",
        "mpg" to "video/mpeg",
        "mpe" to "video/mpeg",
        "vob" to "video/x-ms-vob",
        "ogv" to "video/ogg",
        "rm" to "application/vnd.rn-realmedia",
        "rmvb" to "application/vnd.rn-realmedia-vbr",

        // Audio
        "mp3" to "audio/mpeg",
        "flac" to "audio/flac",
        "opus" to "audio/opus",
        "m4a" to "audio/mp4",
        "m4b" to "audio/mp4",
        "aac" to "audio/aac",
        "ogg" to "audio/ogg",
        "oga" to "audio/ogg",
        "wav" to "audio/wav",
        "wave" to "audio/wav",
        "wma" to "audio/x-ms-wma",
        "amr" to "audio/amr",
        "awb" to "audio/amr-wb",
        "aiff" to "audio/aiff",
        "aif" to "audio/aiff",
        "aifc" to "audio/aiff",
        "mid" to "audio/midi",
        "midi" to "audio/midi",
        "alac" to "audio/alac",
        "ape" to "audio/x-ape",
        "wv" to "audio/x-wavpack",
        "dsf" to "audio/x-dsf",
        "ac3" to "audio/ac3",
        "dts" to "audio/vnd.dts",
        "mka" to "audio/x-matroska",
        "caf" to "audio/x-caf",

        // Documents, Office & Ebooks
        "pdf" to "application/pdf",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "dotx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "xlsm" to "application/vnd.ms-excel.sheet.macroEnabled.12",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "pptm" to "application/vnd.ms-powerpoint.presentation.macroEnabled.12",
        "epub" to "application/epub+zip",
        "mobi" to "application/x-mobipocket-ebook",
        "azw" to "application/vnd.amazon.ebook",
        "azw3" to "application/vnd.amazon.ebook",
        "djvu" to "image/vnd.djvu",
        "odt" to "application/vnd.oasis.opendocument.text",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "odp" to "application/vnd.oasis.opendocument.presentation",
        "odg" to "application/vnd.oasis.opendocument.graphics",
        "rtf" to "application/rtf",
        "txt" to "text/plain",
        "md" to "text/markdown",
        "markdown" to "text/markdown",
        "csv" to "text/csv",
        "tsv" to "text/tab-separated-values",
        "tex" to "application/x-tex",
        "latex" to "application/x-latex",
        "rst" to "text/x-rst",
        "org" to "text/org",
        "ics" to "text/calendar",
        "vcf" to "text/vcard",

        // Code, Config & Web
        "kt" to "text/x-kotlin",
        "kts" to "text/x-kotlin",
        "java" to "text/x-java-source",
        "py" to "text/x-python",
        "pyw" to "text/x-python",
        "tsx" to "text/tsx",
        "js" to "text/javascript",
        "mjs" to "text/javascript",
        "cjs" to "text/javascript",
        "jsx" to "text/jsx",
        "rs" to "text/x-rust",
        "go" to "text/x-go",
        "c" to "text/x-c",
        "h" to "text/x-c",
        "cpp" to "text/x-c++src",
        "cc" to "text/x-c++src",
        "cxx" to "text/x-c++src",
        "hpp" to "text/x-c++hdr",
        "hh" to "text/x-c++hdr",
        "cs" to "text/x-csharp",
        "swift" to "text/x-swift",
        "m" to "text/x-objcsrc",
        "mm" to "text/x-objc++src",
        "rb" to "text/x-ruby",
        "php" to "application/x-httpd-php",
        "pl" to "text/x-perl",
        "lua" to "text/x-lua",
        "r" to "text/x-r-source",
        "dart" to "text/x-dart",
        "scala" to "text/x-scala",
        "groovy" to "text/x-groovy",
        "sql" to "application/sql",
        "yaml" to "application/yaml",
        "yml" to "application/yaml",
        "toml" to "application/toml",
        "json" to "application/json",
        "json5" to "application/json",
        "jsonc" to "application/json",
        "xml" to "application/xml",
        "xsd" to "application/xml",
        "xsl" to "application/xml",
        "plist" to "application/xml",
        "html" to "text/html",
        "htm" to "text/html",
        "xhtml" to "application/xhtml+xml",
        "css" to "text/css",
        "scss" to "text/x-scss",
        "sass" to "text/x-sass",
        "less" to "text/x-less",
        "sh" to "application/x-sh",
        "bash" to "application/x-sh",
        "zsh" to "application/x-sh",
        "fish" to "text/plain",
        "bat" to "application/x-bat",
        "cmd" to "application/x-bat",
        "ps1" to "text/x-powershell",
        "gradle" to "text/x-gradle",
        "properties" to "text/plain",
        "ini" to "text/plain",
        "cfg" to "text/plain",
        "conf" to "text/plain",
        "env" to "text/plain",
        "gitignore" to "text/plain",
        "dockerfile" to "text/plain",
        "makefile" to "text/x-makefile",
        "cmake" to "text/x-cmake",
        "proto" to "text/x-protobuf",
        "graphql" to "application/graphql",
        "gql" to "application/graphql",
        "log" to "text/plain",
        "diff" to "text/x-diff",
        "patch" to "text/x-diff",

        // Archives & Disk Images
        "zip" to "application/zip",
        "cbz" to "application/vnd.comicbook+zip",
        "rar" to "application/vnd.rar",
        "cbr" to "application/vnd.comicbook-rar",
        "7z" to "application/x-7z-compressed",
        "tar" to "application/x-tar",
        "gz" to "application/gzip",
        "tgz" to "application/gzip",
        "bz2" to "application/x-bzip2",
        "tbz2" to "application/x-bzip2",
        "xz" to "application/x-xz",
        "txz" to "application/x-xz",
        "zst" to "application/zstd",
        "tzst" to "application/zstd",
        "lz4" to "application/x-lz4",
        "lzma" to "application/x-lzma",
        "cab" to "application/vnd.ms-cab-compressed",
        "iso" to "application/x-iso9660-image",
        "img" to "application/octet-stream",
        "dmg" to "application/x-apple-diskimage",
        "jar" to "application/java-archive",
        "war" to "application/java-archive",
        "deb" to "application/vnd.debian.binary-package",
        "rpm" to "application/x-rpm",

        // Android Packages
        "apk" to "application/vnd.android.package-archive",
        "apks" to "application/vnd.android.package-archive",
        "xapk" to "application/vnd.android.package-archive",
        "aab" to "application/octet-stream",

        // Subtitles
        "srt" to "application/x-subrip",
        "vtt" to "text/vtt",
        "ass" to "text/x-ssa",
        "ssa" to "text/x-ssa",
        "sub" to "text/plain",
        "sbv" to "text/plain",

        // Databases
        "db" to "application/vnd.sqlite3",
        "sqlite" to "application/vnd.sqlite3",
        "sqlite3" to "application/vnd.sqlite3",
        "db3" to "application/vnd.sqlite3",
        "mdb" to "application/x-msaccess",

        // Fonts
        "ttf" to "font/ttf",
        "otf" to "font/otf",
        "woff" to "font/woff",
        "woff2" to "font/woff2",
        "eot" to "application/vnd.ms-fontobject",
        "ttc" to "font/collection",

        // Certificates, Torrents & Misc
        "torrent" to "application/x-bittorrent",
        "wasm" to "application/wasm",
        "pem" to "application/x-pem-file",
        "crt" to "application/x-x509-ca-cert",
        "cer" to "application/pkix-cert",
        "der" to "application/x-x509-ca-cert",
        "p12" to "application/x-pkcs12",
        "pfx" to "application/x-pkcs12",
        "stl" to "model/stl",
        "obj" to "model/obj",
        "gltf" to "model/gltf+json",
        "glb" to "model/gltf-binary"
    )

    /**
     * Validates a candidate filename or folder name.
     * Rejects empty/blank names, `.` and `..`, path separators (`/` or `\`),
     * null/ISO control characters, and names exceeding 255 UTF-8 bytes.
     * Returns the trimmed safe name on success.
     */
    fun validateFileName(raw: String): Result<String> {
        if (raw.any { it == '\u0000' || it.isISOControl() }) {
            return Result.failure(IllegalArgumentException("Name cannot contain null or control characters"))
        }
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Name cannot be empty"))
        }
        if (trimmed == "." || trimmed == "..") {
            return Result.failure(IllegalArgumentException("Name cannot be '.' or '..'"))
        }
        if (trimmed.contains('/') || trimmed.contains('\\')) {
            return Result.failure(IllegalArgumentException("Name cannot contain path separators"))
        }
        val utf8Bytes = trimmed.toByteArray(Charsets.UTF_8).size
        if (utf8Bytes > MAX_FILENAME_UTF8_BYTES) {
            return Result.failure(
                IllegalArgumentException("Name exceeds $MAX_FILENAME_UTF8_BYTES UTF-8 bytes ($utf8Bytes bytes)")
            )
        }
        return Result.success(trimmed)
    }

    /**
     * Guards recursive directory traversal against symlink cycles and duplicate visits.
     * Returns `true` only when [dir] exists, is a readable directory, and its canonical
     * path has not yet been recorded in [visitedCanonicalPaths].
     */
    fun isSafeToTraverse(dir: File, visitedCanonicalPaths: MutableSet<String>): Boolean {
        if (!dir.exists() || !dir.isDirectory) return false
        val readable = runCatching { dir.canRead() }.getOrDefault(false)
        if (!readable) return false
        val canonical = runCatching { dir.canonicalPath }.getOrNull() ?: return false
        return visitedCanonicalPaths.add(canonical)
    }

    /**
     * Resolves a MIME type from a filename, path, or bare extension (with or without leading dot).
     * Falls back to Android's [MimeTypeMap] if available, then `application/octet-stream`.
     */
    fun resolveRichMimeType(fileNameOrExt: String): String {
        val cleaned = fileNameOrExt.trim()
        if (cleaned.isEmpty()) return "application/octet-stream"

        val baseName = cleaned.substringAfterLast('/').substringAfterLast('\\')
        if (baseName.isEmpty()) return "application/octet-stream"

        val ext = if (baseName.contains('.')) {
            baseName.substringAfterLast('.').lowercase(Locale.ROOT)
        } else {
            baseName.lowercase(Locale.ROOT)
        }
        if (ext.isEmpty()) return "application/octet-stream"

        RICH_MIME_TYPES[ext]?.let { return it }

        val platformMime = runCatching {
            MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext)
        }.getOrNull()
        if (!platformMime.isNullOrBlank()) return platformMime

        return "application/octet-stream"
    }

    /**
     * Routes any [FileEntry] to the most appropriate built-in viewer or external-app strategy.
     */
    fun resolveOpenStrategy(entry: FileEntry): FileOpenStrategy {
        if (entry.isDirectory) return FileOpenStrategy.HEX_OR_EXTERNAL

        val ext = entry.extension
            .ifBlank {
                if (entry.name.contains('.')) entry.name.substringAfterLast('.') else ""
            }
            .lowercase(Locale.ROOT)

        val resolvedMime = when {
            entry.mimeType.isNotBlank() && !entry.mimeType.equals("application/octet-stream", ignoreCase = true) ->
                entry.mimeType.lowercase(Locale.ROOT)
            else -> resolveRichMimeType(ext.ifBlank { entry.name }).lowercase(Locale.ROOT)
        }

        return when {
            GanderBridge.isGanderDocumentFormat(ext, resolvedMime) -> FileOpenStrategy.GANDER_VIEWER
            entry.isImage || entry.isVideo -> FileOpenStrategy.GALLERY_VIEWER
            resolvedMime.startsWith("image/") || resolvedMime.startsWith("video/") -> FileOpenStrategy.GALLERY_VIEWER
            ext == "pdf" || resolvedMime == "application/pdf" -> FileOpenStrategy.PDF_VIEWER
            entry.isAudio || resolvedMime.startsWith("audio/") -> FileOpenStrategy.AUDIO_PLAYER
            ext in APK_EXTENSIONS || resolvedMime == "application/vnd.android.package-archive" ->
                FileOpenStrategy.APK_INSPECTOR
            entry.isZipArchive || ext in ZIP_BROWSABLE_EXTENSIONS || resolvedMime == "application/zip" ->
                FileOpenStrategy.ZIP_BROWSER
            entry.isTextEditable ||
                ext in EXTRA_TEXT_EXTENSIONS ||
                resolvedMime.startsWith("text/") ||
                resolvedMime in TEXT_APPLICATION_MIMES -> FileOpenStrategy.TEXT_EDITOR
            else -> FileOpenStrategy.HEX_OR_EXTERNAL
        }
    }

    /**
     * Safely resolves a shareable `content://` URI via [FileProvider] without throwing
     * on unmapped paths, symlinked roots (e.g. `/sdcard` vs `/storage/emulated/0`),
     * missing files, or directories.
     */
    fun safeGetShareableUri(context: Context, file: File): Uri? {
        if (!file.exists() || file.isDirectory) return null
        val authority = "${context.packageName}.fileprovider"
        val direct = runCatching {
            FileProvider.getUriForFile(context, authority, file)
        }.getOrNull()
        if (direct != null) return direct

        return runCatching {
            val canonical = file.canonicalFile
            if (canonical.exists() && !canonical.isDirectory) {
                FileProvider.getUriForFile(context, authority, canonical)
            } else {
                null
            }
        }.getOrNull()
    }

    /**
     * Verifies via canonical path boundaries that [path] is equal to or strictly inside [rootPath].
     * Prevents prefix-match escapes such as `/storage/emulated/02` matching `/storage/emulated/0`
     * or `..` traversal escaping the root.
     */
    fun isWithinRoot(path: String, rootPath: String): Boolean {
        if (path.isBlank() || rootPath.isBlank()) return false
        val canonicalPath = runCatching { File(path).canonicalPath }.getOrNull() ?: return false
        val canonicalRoot = runCatching { File(rootPath).canonicalPath }.getOrNull() ?: return false

        if (canonicalRoot == File.separator) {
            return canonicalPath.startsWith(File.separator)
        }
        val normalizedRoot = canonicalRoot.trimEnd(File.separatorChar)
        return canonicalPath == normalizedRoot ||
            canonicalPath.startsWith("$normalizedRoot${File.separator}")
    }
}

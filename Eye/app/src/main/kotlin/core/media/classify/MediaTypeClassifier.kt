package com.amresalehin.emregallery.core.media

import com.amresalehin.emregallery.core.catalog.MediaItem
import java.net.URL
import java.util.Locale
import com.amresalehin.emregallery.browser.downloader.*

/**
 * Classifies media URLs and local items into MIME types, formats, and safe filenames.
 */
internal object MediaTypeClassifier {

    private val UNSAFE_FILENAME_CHARS_REGEX = Regex("[^a-zA-Z0-9._-]")

    /**
     * Identifies GIF images consistently across gallery, search, and viewer flows.
     * Explicit video metadata wins over a misleading GIF filename; an explicit non-GIF
     * image MIME also wins over a stale or incorrect extension.
     */
    fun isGif(item: MediaItem): Boolean = isGif(item.name, item.mimeType, item.isVideo)

    fun isGif(name: String, mimeType: String? = null, isVideo: Boolean = false): Boolean {
        val mime = mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        if (isVideo || mime.startsWith("video/")) return false
        if (mime == "image/gif" || mime == "image/x-gif") return true
        if (mime.startsWith("image/")) return false

        val cleanName = name.trim().substringBefore('?').substringBefore('#')
        return cleanName.endsWith(".gif", ignoreCase = true)
    }

    /**
     * Checks if a media item is an SVG vector asset based on format, MIME type, or URL extension.
     */
    fun isSvg(url: String, mimeHint: String? = null, format: String? = null): Boolean {
        if (format?.equals("SVG", ignoreCase = true) == true) return true
        if (mimeHint?.contains("svg", ignoreCase = true) == true) return true
        val clean = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return clean.endsWith(".svg")
    }

    /**
     * Classifies a media URL into category (IMAGE, VIDEO, AUDIO, STREAM) and specific format string.
     */
    fun classify(url: String, mimeHint: String? = null): ClassificationResult {
        val lower = url.lowercase(Locale.ROOT)
        val mime = mimeHint?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val path = lower.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "")
        val hls = path.endsWith(".m3u8") || mime.contains("mpegurl") || mime.contains("vnd.apple.mpegurl")
        val dash = path.endsWith(".mpd") || mime.contains("dash+xml") || mime.contains("video/vnd.mpeg.dash.mpd")

        fun result(kind: MediaKind, format: String, type: String,
                   protocol: DeliveryProtocol = DeliveryProtocol.PROGRESSIVE_HTTP) =
            ClassificationResult(
                category = kind.toLegacyCategory(), format = format, mimeType = type,
                isVideo = kind == MediaKind.VIDEO, isAudio = kind == MediaKind.AUDIO,
                isStream = protocol == DeliveryProtocol.HLS || protocol == DeliveryProtocol.DASH,
                mediaKind = kind, deliveryProtocol = protocol, liveStatus = LiveStatus.UNKNOWN
            )

        if (hls) {
            val audioOnly = mime.startsWith("audio/")
            return result(if (audioOnly) MediaKind.AUDIO else MediaKind.VIDEO,
                "HLS (m3u8)", if (audioOnly) mime else "application/x-mpegURL", DeliveryProtocol.HLS)
        }
        if (dash) {
            val audioOnly = mime.startsWith("audio/")
            return result(if (audioOnly) MediaKind.AUDIO else MediaKind.VIDEO,
                "DASH (mpd)", "application/dash+xml", DeliveryProtocol.DASH)
        }
        val specificMime = mime.takeIf { it.isNotBlank() && !it.contains('*') && !it.contains(',') }.orEmpty()

        val image = mapOf("jpg" to "JPEG", "jpeg" to "JPEG", "png" to "PNG", "webp" to "WEBP",
            "gif" to "GIF", "svg" to "SVG", "avif" to "AVIF", "bmp" to "BMP", "heic" to "HEIC",
            "heif" to "HEIF", "ico" to "ICO", "tif" to "TIFF", "tiff" to "TIFF")
        image[ext]?.let {
            if (ext == "gif" && specificMime.startsWith("video/")) {
                return result(MediaKind.VIDEO, specificMime.substringAfter('/').uppercase(Locale.ROOT), specificMime)
            }
            return result(MediaKind.IMAGE, it, when(it) {
                "JPEG" -> "image/jpeg"; "PNG" -> "image/png"; "WEBP" -> "image/webp"; "GIF" -> "image/gif"
                "SVG" -> "image/svg+xml"; "AVIF" -> "image/avif"; "BMP" -> "image/bmp"
                "HEIC", "HEIF" -> "image/heif"; "ICO" -> "image/x-icon"; else -> "image/tiff"
            })
        }

        val video = mapOf("mp4" to ("MP4" to "video/mp4"), "m4v" to ("M4V" to "video/x-m4v"),
            "webm" to ("WEBM" to "video/webm"), "mov" to ("MOV" to "video/quicktime"),
            "mkv" to ("MKV" to "video/x-matroska"), "avi" to ("AVI" to "video/x-msvideo"),
            "flv" to ("FLV" to "video/x-flv"), "3gp" to ("3GP" to "video/3gpp"),
            "ts" to ("TS" to "video/mp2t"), "mpeg" to ("MPEG" to "video/mpeg"),
            "mpg" to ("MPG" to "video/mpeg"), "ogv" to ("OGV" to "video/ogg"))
        video[ext]?.let {
            val isAudioContainerMime = (ext == "mp4" && specificMime in setOf("audio/mp4", "audio/m4a", "audio/aac")) ||
                (ext == "webm" && specificMime in setOf("audio/webm", "audio/opus", "audio/vorbis"))
            if (isAudioContainerMime) {
                return result(MediaKind.AUDIO, specificMime.substringAfter('/').uppercase(Locale.ROOT), specificMime)
            }
            return result(MediaKind.VIDEO, it.first, it.second)
        }

        val audio = mapOf("mp3" to ("MP3" to "audio/mpeg"), "m4a" to ("M4A" to "audio/mp4"),
            "aac" to ("AAC" to "audio/aac"), "wav" to ("WAV" to "audio/wav"),
            "ogg" to ("OGG" to "audio/ogg"), "oga" to ("OGA" to "audio/ogg"),
            "opus" to ("OPUS" to "audio/opus"), "flac" to ("FLAC" to "audio/flac"),
            "wma" to ("WMA" to "audio/x-ms-wma"), "aiff" to ("AIFF" to "audio/aiff"),
            "aif" to ("AIF" to "audio/aiff"), "alac" to ("ALAC" to "audio/alac"),
            "amr" to ("AMR" to "audio/amr"), "mid" to ("MIDI" to "audio/midi"), "midi" to ("MIDI" to "audio/midi"))
        audio[ext]?.let { return result(MediaKind.AUDIO, it.first, it.second) }
        if (ext == "m3u" || ext == "pls") return result(MediaKind.PLAYLIST, ext.uppercase(Locale.ROOT), "application/x-playlist", DeliveryProtocol.OTHER)

        val documents = mapOf("pdf" to ("PDF" to "application/pdf"), "doc" to ("DOC" to "application/msword"),
            "docx" to ("DOCX" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            "odt" to ("ODT" to "application/vnd.oasis.opendocument.text"), "rtf" to ("RTF" to "application/rtf"),
            "txt" to ("TXT" to "text/plain"), "md" to ("MD" to "text/markdown"), "csv" to ("CSV" to "text/csv"),
            "xls" to ("XLS" to "application/vnd.ms-excel"),
            "xlsx" to ("XLSX" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            "ods" to ("ODS" to "application/vnd.oasis.opendocument.spreadsheet"),
            "ppt" to ("PPT" to "application/vnd.ms-powerpoint"),
            "pptx" to ("PPTX" to "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            "odp" to ("ODP" to "application/vnd.oasis.opendocument.presentation"),
            "epub" to ("EPUB" to "application/epub+zip"), "mobi" to ("MOBI" to "application/x-mobipocket-ebook"),
            "azw" to ("AZW" to "application/vnd.amazon.ebook"), "azw3" to ("AZW3" to "application/vnd.amazon.ebook"),
            "json" to ("JSON" to "application/json"), "xml" to ("XML" to "application/xml"),
            "yaml" to ("YAML" to "application/yaml"), "yml" to ("YML" to "application/yaml"))
        documents[ext]?.let { return result(MediaKind.DOCUMENT, it.first, it.second) }

        val archives = mapOf("zip" to ("ZIP" to "application/zip"), "rar" to ("RAR" to "application/vnd.rar"),
            "7z" to ("7Z" to "application/x-7z-compressed"), "tar" to ("TAR" to "application/x-tar"),
            "gz" to ("GZ" to "application/gzip"), "bz2" to ("BZ2" to "application/x-bzip2"),
            "xz" to ("XZ" to "application/x-xz"), "zst" to ("ZST" to "application/zstd"),
            "tgz" to ("TGZ" to "application/gzip"), "iso" to ("ISO" to "application/x-iso9660-image"))
        archives[ext]?.let { return result(MediaKind.ARCHIVE, it.first, it.second) }

        val subtitles = mapOf("srt" to ("SRT" to "application/x-subrip"), "vtt" to ("VTT" to "text/vtt"),
            "ass" to ("ASS" to "text/x-ssa"), "ssa" to ("SSA" to "text/x-ssa"),
            "ttml" to ("TTML" to "application/ttml+xml"), "dfxp" to ("DFXP" to "application/ttml+xml"),
            "sub" to ("SUB" to "text/x-subtitle"))
        subtitles[ext]?.let { return result(MediaKind.SUBTITLE, it.first, it.second) }

        val fonts = mapOf("ttf" to ("TTF" to "font/ttf"), "otf" to ("OTF" to "font/otf"),
            "woff" to ("WOFF" to "font/woff"), "woff2" to ("WOFF2" to "font/woff2"))
        fonts[ext]?.let { return result(MediaKind.FONT, it.first, it.second) }

        val models = mapOf("obj" to ("OBJ" to "model/obj"), "fbx" to ("FBX" to "application/octet-stream"),
            "stl" to ("STL" to "model/stl"), "gltf" to ("GLTF" to "model/gltf+json"),
            "glb" to ("GLB" to "model/gltf-binary"), "usdz" to ("USDZ" to "model/vnd.usdz+zip"),
            "dae" to ("DAE" to "model/vnd.collada+xml"), "3ds" to ("3DS" to "application/octet-stream"),
            "blend" to ("BLEND" to "application/octet-stream"), "ply" to ("PLY" to "model/ply"))
        models[ext]?.let { return result(MediaKind.MODEL_3D, it.first, it.second) }

        val nonMediaWebExtensions = setOf("html", "htm", "xhtml", "php", "asp", "aspx", "jsp", "js", "mjs", "cjs", "css", "map")
        if (ext in nonMediaWebExtensions) {
            return result(MediaKind.OTHER, ext.uppercase(Locale.ROOT), specificMime.ifBlank { "application/octet-stream" }, DeliveryProtocol.OTHER)
        }

        if (specificMime.startsWith("image/")) return result(MediaKind.IMAGE, specificMime.substringAfter('/').uppercase(Locale.ROOT), specificMime)
        if (specificMime.startsWith("video/")) return result(MediaKind.VIDEO, specificMime.substringAfter('/').uppercase(Locale.ROOT), specificMime)
        if (specificMime.startsWith("audio/")) return result(MediaKind.AUDIO, specificMime.substringAfter('/').uppercase(Locale.ROOT), specificMime)

        if (mime == "application/pdf") return result(MediaKind.DOCUMENT, "PDF", mime)
        if (mime.contains("zip") || mime.contains("compressed") || mime.contains("gzip")) return result(MediaKind.ARCHIVE, mime.substringAfter('/').uppercase(Locale.ROOT), mime)
        if (mime.contains("subrip") || mime == "text/vtt" || mime.contains("ttml")) return result(MediaKind.SUBTITLE, mime.substringAfter('/').uppercase(Locale.ROOT), mime)
        if (mime.startsWith("font/") || mime.contains("font-woff") || mime.contains("font-sfnt")) return result(MediaKind.FONT, mime.substringAfter('/').uppercase(Locale.ROOT), mime)
        if (mime.startsWith("model/") || mime.contains("gltf") || mime.contains("collada")) return result(MediaKind.MODEL_3D, mime.substringAfter('/').uppercase(Locale.ROOT), mime)
        if (mime.startsWith("text/") || mime.contains("officedocument") || mime.contains("opendocument") ||
            mime.contains("msword") || mime.contains("spreadsheet") || mime.contains("presentation") ||
            mime.contains("epub") || mime.contains("mobipocket")) return result(MediaKind.DOCUMENT, mime.substringAfter('/').uppercase(Locale.ROOT), mime)
        if (mime.contains("mpegurl")) return result(MediaKind.PLAYLIST, "M3U8", mime, DeliveryProtocol.OTHER)

        return result(MediaKind.OTHER, ext.uppercase(Locale.ROOT).ifBlank { "FILE" },
            mime.ifBlank { "application/octet-stream" }, DeliveryProtocol.OTHER)
    }

    /**
     * Derives a clean filename from URL and format.
     */
    fun deriveFileName(url: String, format: String, fallbackIndex: Int): String {
        return runCatching {
            val cleanUrl = url.substringBefore("?").substringBefore("#")
            val lastSlash = cleanUrl.lastIndexOf('/')
            val segment = if (lastSlash != -1 && lastSlash < cleanUrl.length - 1) cleanUrl.substring(lastSlash + 1) else ""
            val extInSegment = segment.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (segment.length > 2 && extInSegment in MediaUrlFilter.KNOWN_MEDIA_EXTENSIONS) {
                segment
            } else {
                val ext = when (format.uppercase(Locale.ROOT)) {
                    "HLS (M3U8)", "HLS", "M3U8" -> "m3u8"
                    "DASH (MPD)", "DASH", "MPD" -> "mpd"
                    "JPEG", "JPG" -> "jpg"
                    "PNG" -> "png"
                    "WEBP" -> "webp"
                    "GIF" -> "gif"
                    "SVG" -> "svg"
                    "AVIF" -> "avif"
                    "BMP" -> "bmp"
                    "HEIC" -> "heic"
                    "HEIF" -> "heif"
                    "ICO" -> "ico"
                    "TIFF", "TIF" -> "tiff"
                    "MP4" -> "mp4"
                    "M4V" -> "m4v"
                    "WEBM" -> "webm"
                    "MOV" -> "mov"
                    "MKV" -> "mkv"
                    "AVI" -> "avi"
                    "FLV" -> "flv"
                    "3GP" -> "3gp"
                    "TS" -> "ts"
                    "MPEG" -> "mpeg"
                    "MPG" -> "mpg"
                    "OGV" -> "ogv"
                    "MP3", "MPEG_AUDIO" -> "mp3"
                    "M4A" -> "m4a"
                    "AAC" -> "aac"
                    "WAV" -> "wav"
                    "OGG" -> "ogg"
                    "OGA" -> "oga"
                    "OPUS" -> "opus"
                    "FLAC" -> "flac"
                    "WMA" -> "wma"
                    "AIFF" -> "aiff"
                    "AIF" -> "aif"
                    "ALAC" -> "alac"
                    "AMR" -> "amr"
                    "MIDI", "MID" -> "mid"
                    "M3U" -> "m3u"
                    "PLS" -> "pls"
                    "PDF" -> "pdf"
                    "DOC" -> "doc"
                    "DOCX" -> "docx"
                    "ODT" -> "odt"
                    "RTF" -> "rtf"
                    "TXT" -> "txt"
                    "MD" -> "md"
                    "CSV" -> "csv"
                    "XLS" -> "xls"
                    "XLSX" -> "xlsx"
                    "ODS" -> "ods"
                    "PPT" -> "ppt"
                    "PPTX" -> "pptx"
                    "ODP" -> "odp"
                    "EPUB" -> "epub"
                    "MOBI" -> "mobi"
                    "AZW" -> "azw"
                    "AZW3" -> "azw3"
                    "JSON" -> "json"
                    "XML" -> "xml"
                    "YAML" -> "yaml"
                    "YML" -> "yml"
                    "ZIP" -> "zip"
                    "RAR" -> "rar"
                    "7Z" -> "7z"
                    "TAR" -> "tar"
                    "GZ" -> "gz"
                    "BZ2" -> "bz2"
                    "XZ" -> "xz"
                    "ZST" -> "zst"
                    "TGZ" -> "tgz"
                    "ISO" -> "iso"
                    "SRT" -> "srt"
                    "VTT" -> "vtt"
                    "ASS" -> "ass"
                    "SSA" -> "ssa"
                    "TTML" -> "ttml"
                    "DFXP" -> "dfxp"
                    "SUB" -> "sub"
                    "TTF" -> "ttf"
                    "OTF" -> "otf"
                    "WOFF" -> "woff"
                    "WOFF2" -> "woff2"
                    "OBJ" -> "obj"
                    "FBX" -> "fbx"
                    "STL" -> "stl"
                    "GLTF" -> "gltf"
                    "GLB" -> "glb"
                    "USDZ" -> "usdz"
                    "DAE" -> "dae"
                    "3DS" -> "3ds"
                    "BLEND" -> "blend"
                    "PLY" -> "ply"
                    else -> "bin"
                }

                val parsedUrl = runCatching { URL(url) }.getOrNull()
                fun decodeName(value: String): String = runCatching {
                    java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
                }.getOrDefault(value).trim()

                val queryName = parsedUrl?.query
                    ?.split("&")
                    ?.mapNotNull { part ->
                        val key = decodeName(part.substringBefore("=")).lowercase(Locale.ROOT)
                        val value = part.substringAfter("=", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        val priority = when (key) {
                            "filename", "file", "name", "title", "slug" -> 0
                            "video_id", "videoid", "media_id", "mediaid", "id", "v" -> 1
                            else -> return@mapNotNull null
                        }
                        Triple(priority, key, decodeName(value))
                    }
                    ?.sortedBy { it.first }
                    ?.firstOrNull { it.third.isNotBlank() && it.third.length <= 160 }
                    ?.third

                val ignoredPathNames = setOf(
                    "api", "cdn", "download", "embed", "file", "index", "manifest",
                    "master", "media", "play", "playback", "player", "stream",
                    "video", "videos", "videoplayback", "watch"
                )
                val pathName = parsedUrl?.path
                    ?.split("/")
                    ?.asReversed()
                    ?.firstOrNull { part ->
                        val decoded = decodeName(part)
                        decoded.length > 2 && decoded.lowercase(Locale.ROOT) !in ignoredPathNames
                    }
                    ?.let(::decodeName)

                val nameCandidate = (queryName ?: pathName)
                    ?.substringAfterLast("/")
                    ?.substringAfterLast("\\")
                    ?.substringBefore("?")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && it != "." && it != ".." }

                if (nameCandidate != null) {
                    val candidateExt = nameCandidate.substringAfterLast(".", "").lowercase(Locale.ROOT)
                    if (candidateExt in MediaUrlFilter.KNOWN_MEDIA_EXTENSIONS) {
                        nameCandidate
                    } else {
                        val safeBase = nameCandidate
                            .substringBeforeLast(".")
                            .replace(UNSAFE_FILENAME_CHARS_REGEX, "_")
                            .trim('_', '.')
                            .take(96)
                        if (safeBase.isNotBlank()) "$safeBase.$ext" else "media_${fallbackIndex + 1}.$ext"
                    }
                } else {
                    "media_${fallbackIndex + 1}.$ext"
                }
            }
        }.getOrDefault("media_${fallbackIndex + 1}.bin")
    }

    /**
     * Resolves a local file path, URI, or filename into an accurate ClassificationResult
     * with specific audio, video, or image MIME types for ViewerScreen and Share intents.
     */
    fun resolveLocalMediaMimeType(uriOrName: String): ClassificationResult = classify(uriOrName)

    /**
     * Checks whether a media item's MIME type or URI/filename corresponds to an audio file.
     */
    fun isAudioMimeOrUri(mimeType: String?, uriOrName: String): Boolean {
        if (mimeType?.startsWith("audio/", ignoreCase = true) == true) return true
        return resolveLocalMediaMimeType(uriOrName).isAudio
    }
}

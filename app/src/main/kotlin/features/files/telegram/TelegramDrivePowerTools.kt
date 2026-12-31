package com.amresalehin.emre.files.telegram

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Modular power-tool engines for Telegram Drive:
 * - Direct URL -> Cloud Fetch
 * - Cloud ZIP Builder & Single-File Peek / Extract
 * - Batch Virtual Rename Engine
 * - Smart Duplicate Cleanup Selector
 * - Auto-Attach Cloud Subtitles Matcher
 * - Cloud File EXIF / Codec / SHA-256 Inspector
 * - Manifest Snapshot Export / Import
 * - LAN Stream & QR Share HTTP/1.1 Range Server
 * - Watched Local Folder Rules Store
 */
object TelegramDrivePowerTools {

    // -------------------------------------------------------------------------
    // 1. Direct URL -> Telegram Cloud Fetch
    // -------------------------------------------------------------------------

    data class UrlFetchResult(
        val file: File,
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long
    )

    suspend fun fetchUrlToTempFile(
        context: Context,
        rawUrl: String,
        customFileName: String? = null,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<UrlFetchResult> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = rawUrl.trim()
            require(trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
                "URL must start with http:// or https://"
            }
            var currentUrl = trimmed
            var conn: HttpURLConnection? = null
            var redirects = 0
            while (redirects < 6) {
                val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "EmreTelegramDrive/1.0")
                }
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location")
                    c.disconnect()
                    if (loc.isNullOrBlank()) throw IllegalStateException("Redirect without Location header")
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                } else {
                    conn = c
                    break
                }
            }
            val connection = conn ?: throw IllegalStateException("Too many redirects")
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code while fetching URL")
                }
                val totalBytes = connection.contentLengthLong.coerceAtLeast(0L)
                val contentType = connection.contentType?.substringBefore(';')?.trim().orEmpty()
                val disposition = connection.getHeaderField("Content-Disposition")
                val resolvedName = customFileName?.trim()?.takeIf { it.isNotBlank() }
                    ?: extractFileNameFromDisposition(disposition)
                    ?: extractFileNameFromUrl(currentUrl, contentType)
                val safeName = resolvedName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank {
                    "download_${System.currentTimeMillis()}"
                }
                val destDir = TelegramDriveFileUtils.scopedStagingDir(context)
                val destFile = File(destDir, "url_${System.nanoTime()}_$safeName")
                var bytesRead = 0L
                BufferedInputStream(connection.inputStream, 32 * 1024).use { input ->
                    BufferedOutputStream(FileOutputStream(destFile), 32 * 1024).use { out ->
                        val buf = ByteArray(32 * 1024)
                        var n = input.read(buf)
                        while (n >= 0) {
                            if (n > 0) {
                                out.write(buf, 0, n)
                                bytesRead += n
                                onProgress(bytesRead, totalBytes)
                            }
                            n = input.read(buf)
                        }
                    }
                }
                val mime = contentType.ifBlank { TelegramDriveFileUtils.getMimeType(safeName) }
                UrlFetchResult(destFile, safeName, mime, bytesRead)
            } finally {
                connection.disconnect()
            }
        }
    }

    internal fun extractFileNameFromDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val utf8Match = Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(header)
        if (utf8Match != null) {
            return runCatching { URLDecoder.decode(utf8Match.groupValues[1].trim(), "UTF-8") }
                .getOrNull()?.takeIf { it.isNotBlank() }
        }
        val plainMatch = Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(header)
        return plainMatch?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    internal fun extractFileNameFromUrl(urlStr: String, contentType: String = ""): String {
        val path = runCatching { URL(urlStr).path }.getOrNull().orEmpty()
        val lastSeg = path.substringAfterLast('/').substringBefore('?').trim()
        val decoded = runCatching { URLDecoder.decode(lastSeg, "UTF-8") }.getOrNull().orEmpty()
        if (decoded.isNotBlank() && decoded != "/") {
            return decoded
        }
        val ext = when {
            contentType.contains("pdf", true) -> ".pdf"
            contentType.contains("jpeg", true) || contentType.contains("jpg", true) -> ".jpg"
            contentType.contains("png", true) -> ".png"
            contentType.contains("mp4", true) -> ".mp4"
            contentType.contains("mpeg", true) -> ".mp3"
            contentType.contains("zip", true) -> ".zip"
            contentType.contains("json", true) -> ".json"
            contentType.contains("plain", true) -> ".txt"
            else -> ".bin"
        }
        return "cloud_fetch_${System.currentTimeMillis()}$ext"
    }

    // -------------------------------------------------------------------------
    // 2. Cloud Archive Builder & Single-File Peek / Extract
    // -------------------------------------------------------------------------

    fun buildZipArchive(
        sources: List<Pair<File, String>>,
        outputZip: File
    ): File {
        outputZip.parentFile?.mkdirs()
        val usedNames = hashSetOf<String>()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZip), 32 * 1024)).use { zos ->
            val buf = ByteArray(32 * 1024)
            sources.forEach { (file, preferredName) ->
                if (!file.exists() || !file.isFile) return@forEach
                val baseName = preferredName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { file.name }
                var entryName = baseName
                var dup = 1
                while (!usedNames.add(entryName.lowercase(Locale.ROOT))) {
                    val dot = baseName.lastIndexOf('.')
                    entryName = if (dot > 0) {
                        "${baseName.substring(0, dot)}_$dup${baseName.substring(dot)}"
                    } else {
                        "${baseName}_$dup"
                    }
                    dup++
                }
                zos.putNextEntry(ZipEntry(entryName))
                FileInputStream(file).use { fis ->
                    var read = fis.read(buf)
                    while (read >= 0) {
                        if (read > 0) zos.write(buf, 0, read)
                        read = fis.read(buf)
                    }
                }
                zos.closeEntry()
            }
        }
        return outputZip
    }

    fun listZipEntries(zipFile: File): List<TelegramZipEntryInfo> {
        if (!zipFile.exists() || !zipFile.isFile) return emptyList()
        return ZipFile(zipFile).use { zf ->
            val list = mutableListOf<TelegramZipEntryInfo>()
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                val normalized = e.name.trimStart('/')
                if (normalized.contains("..")) continue
                list.add(
                    TelegramZipEntryInfo(
                        name = normalized,
                        size = e.size.coerceAtLeast(0L),
                        compressedSize = e.compressedSize.coerceAtLeast(0L),
                        isDirectory = e.isDirectory
                    )
                )
            }
            list.sortedWith(compareBy<TelegramZipEntryInfo> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
        }
    }

    fun extractSingleZipEntry(
        zipFile: File,
        entryName: String,
        outputDir: File
    ): File? {
        if (!zipFile.exists() || !zipFile.isFile) return null
        outputDir.mkdirs()
        val canonicalOut = outputDir.canonicalFile
        return ZipFile(zipFile).use { zf ->
            val entry = zf.getEntry(entryName) ?: return@use null
            if (entry.isDirectory) return@use null
            val leaf = entry.name.substringAfterLast('/').replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "extracted_file" }
            val dest = File(canonicalOut, leaf).canonicalFile
            if (!dest.path.startsWith(canonicalOut.path + File.separator) && dest.path != canonicalOut.path) {
                throw SecurityException("Blocked zip-slip path: ${entry.name}")
            }
            zf.getInputStream(entry).use { input ->
                BufferedOutputStream(FileOutputStream(dest), 32 * 1024).use { out ->
                    input.copyTo(out)
                }
            }
            dest
        }
    }

    // -------------------------------------------------------------------------
    // 3. Batch Virtual Rename Engine
    // -------------------------------------------------------------------------

    fun applyBatchRenameToName(
        originalName: String,
        rule: TelegramBatchRenameRule,
        index: Int,
        totalCount: Int
    ): String {
        val dot = originalName.lastIndexOf('.')
        val hasExt = dot > 0 && dot < originalName.length - 1
        val rawBase = if (hasExt) originalName.substring(0, dot) else originalName
        val ext = if (hasExt) originalName.substring(dot) else ""

        var base = rawBase
        if (rule.findText.isNotEmpty()) {
            base = base.replace(rule.findText, rule.replaceText, ignoreCase = true)
        }
        val numSuffix = if (rule.useNumbering) {
            val maxNum = rule.startNumber + (totalCount - 1).coerceAtLeast(0)
            val width = maxNum.toString().length.coerceAtLeast(2)
            "_${(rule.startNumber + index).toString().padStart(width, '0')}"
        } else {
            ""
        }
        val composed = "${rule.prefix}$base${rule.suffix}$numSuffix".trim()
        val finalBase = composed.ifBlank { rawBase }
        return "$finalBase$ext"
    }

    fun previewBatchRename(
        files: List<TelegramDriveItem.File>,
        rule: TelegramBatchRenameRule
    ): List<Pair<TelegramDriveItem.File, String>> {
        val total = files.size
        return files.mapIndexed { idx, file ->
            file to applyBatchRenameToName(file.name, rule, idx, total)
        }
    }

    // -------------------------------------------------------------------------
    // 4. Smart Duplicate Cleanup Selector
    // -------------------------------------------------------------------------

    fun selectDuplicatesToTrash(
        groups: List<TelegramDuplicateGroup>,
        mode: TelegramDuplicateKeepMode
    ): List<TelegramDriveItem.File> {
        val redundant = mutableListOf<TelegramDriveItem.File>()
        groups.forEach { group ->
            if (group.items.size <= 1) return@forEach
            val sorted = when (mode) {
                TelegramDuplicateKeepMode.KEEP_NEWEST ->
                    group.items.sortedWith(compareByDescending<TelegramDriveItem.File> { it.createdAt }.thenByDescending { it.id })
                TelegramDuplicateKeepMode.KEEP_LARGEST ->
                    group.items.sortedWith(compareByDescending<TelegramDriveItem.File> { it.size }.thenByDescending { it.createdAt })
            }
            // Keep index 0 as master; mark all remaining duplicates for Trash
            redundant.addAll(sorted.drop(1))
        }
        return redundant
    }

    // -------------------------------------------------------------------------
    // 5. Auto-Attach Cloud Subtitles Matcher
    // -------------------------------------------------------------------------

    fun findMatchingSubtitle(
        videoFile: TelegramDriveItem.File,
        folderFiles: List<TelegramDriveItem.File>
    ): TelegramDriveItem.File? {
        val subtitleExts = setOf("srt", "vtt", "ass", "ssa")
        val candidates = folderFiles.filter { f ->
            f.id != videoFile.id &&
                TelegramDriveFileUtils.extractExtension(f.name) in subtitleExts
        }
        if (candidates.isEmpty()) return null
        val videoStem = videoFile.name.substringBeforeLast('.').lowercase(Locale.ROOT).trim()
        // Exact base-name match first (e.g., movie.mp4 <-> movie.srt or movie.en.srt)
        candidates.firstOrNull { sub ->
            val subStem = sub.name.substringBeforeLast('.').lowercase(Locale.ROOT).trim()
            subStem == videoStem || subStem.startsWith("$videoStem.") || subStem.startsWith("${videoStem}_")
        }?.let { return it }
        // Fallback: if there is exactly 1 subtitle in the folder, attach it
        return if (candidates.size == 1) candidates.first() else null
    }

    // -------------------------------------------------------------------------
    // 6. Cloud File EXIF, Codec & SHA-256 Inspector + Deep-Link
    // -------------------------------------------------------------------------

    fun buildMessageDeepLink(file: TelegramDriveItem.File): String? {
        val chatId = file.parentChatId
        if (file.id <= 0L || chatId == 0L) return null
        // Supergroups & channels in TDLib use -100xxxxxxxxxx IDs -> t.me/c/<internalId>/<msgId>
        val chatStr = chatId.toString()
        val msgId = file.id / 1048576L // TDLib message IDs are shifted left by 20 bits
        val cleanMsgId = if (msgId > 0L) msgId else file.id
        return if (chatStr.startsWith("-100") && chatStr.length > 4) {
            "https://t.me/c/${chatStr.removePrefix("-100")}/$cleanMsgId"
        } else {
            null
        }
    }

    fun computeSha256(file: File): String? {
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(32 * 1024)
                var read = fis.read(buf)
                while (read >= 0) {
                    if (read > 0) md.update(buf, 0, read)
                    read = fis.read(buf)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    suspend fun inspectFileDetails(
        file: TelegramDriveItem.File,
        localFile: File?
    ): TelegramFileDetailedInfo = withContext(Dispatchers.IO) {
        val ext = TelegramDriveFileUtils.extractExtension(file.name)
        var sha256: String? = null
        var width: Int? = null
        var height: Int? = null
        var durationMs: Long? = null
        var bitrateBps: Long? = null
        var cameraModel: String? = null
        var dateTaken: String? = null
        var gpsLatLon: String? = null

        if (localFile != null && localFile.exists() && localFile.isFile) {
            sha256 = computeSha256(localFile)
            val isImage = file.mimeType.startsWith("image/", true) || ext in setOf("jpg", "jpeg", "png", "webp", "heic", "dng")
            val isMedia = file.mimeType.startsWith("video/", true) || file.mimeType.startsWith("audio/", true) ||
                ext in setOf("mp4", "mkv", "mov", "webm", "mp3", "m4a", "flac", "ogg", "wav")

            if (isImage) {
                runCatching {
                    val exif = ExifInterface(localFile.absolutePath)
                    width = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0).takeIf { it > 0 }
                    height = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0).takeIf { it > 0 }
                    val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
                    val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
                    cameraModel = listOf(make, model).filter { it.isNotBlank() }.distinct().joinToString(" ").takeIf { it.isNotBlank() }
                    dateTaken = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                        ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                    val latLon = exif.latLong
                    if (latLon != null && latLon.size == 2) {
                        gpsLatLon = String.format(Locale.US, "%.5f, %.5f", latLon[0], latLon[1])
                    }
                }
            }
            if (isMedia) {
                runCatching {
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(localFile.absolutePath)
                        width = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: width
                        height = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: height
                        durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                        bitrateBps = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
                    } finally {
                        runCatching { mmr.release() }
                    }
                }
            }
        }

        TelegramFileDetailedInfo(
            fileName = file.name,
            sizeBytes = file.size,
            mimeType = file.mimeType.ifBlank { TelegramDriveFileUtils.getMimeType(file.name) },
            extension = ext,
            sha256 = sha256,
            width = width,
            height = height,
            durationMs = durationMs,
            bitrateBps = bitrateBps,
            cameraModel = cameraModel,
            dateTaken = dateTaken,
            gpsLatLon = gpsLatLon,
            caption = file.caption,
            tags = file.tags.split(Regex("\\s+")).filter { it.isNotBlank() },
            messageLink = buildMessageDeepLink(file),
            localPath = localFile?.absolutePath
        )
    }

    // -------------------------------------------------------------------------
    // 7. Manifest Snapshot Export / Import
    // -------------------------------------------------------------------------

    fun exportManifestSnapshotJson(manifest: TelegramDriveManifest): String {
        val wrapper = JSONObject().apply {
            put("format", "emre_telegram_manifest_snapshot_v1")
            put("exportedAt", System.currentTimeMillis())
            put("manifest", JSONObject(TelegramManifestCodec.encodeManifest(manifest)))
        }
        return wrapper.toString(2)
    }

    fun parseManifestSnapshotJson(jsonStr: String): Result<TelegramDriveManifest> = runCatching {
        val trimmed = jsonStr.trim()
        require(trimmed.isNotEmpty()) { "Snapshot JSON is empty" }
        val root = JSONObject(trimmed)
        val manifestJson = root.optJSONObject("manifest")?.toString() ?: trimmed
        TelegramManifestCodec.decodeManifest(manifestJson)
    }
}

/**
 * Lightweight, token-gated LAN HTTP/1.1 Range share server for Telegram Drive.
 *
 * Binds `0.0.0.0` on an ephemeral port and serves either a local cached file or proxies
 * a loopback [TelegramStreamServer] URL so any device on the same Wi-Fi can scan the QR
 * code and stream/download at full LAN speed until the session expires or is stopped.
 */
object TelegramLanShareManager {

    private sealed class ShareBacking {
        data class LocalFile(val file: File, val mimeType: String, val fileName: String) : ShareBacking()
        data class ProxyUrl(val loopbackUrl: String, val mimeType: String, val fileName: String) : ShareBacking()
    }

    private data class ActiveToken(
        val backing: ShareBacking,
        val expiresAtMs: Long
    )

    private val lock = Any()
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null
    private val tokens = ConcurrentHashMap<String, ActiveToken>()

    fun resolveLanIpv4Address(): String {
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        addr.hostAddress?.takeIf { it.isNotBlank() }?.let { return it }
                    }
                }
            }
        }
        return "127.0.0.1"
    }

    fun startLocalFileShare(
        file: File,
        fileName: String,
        mimeType: String,
        ttlMs: Long = 30L * 60L * 1000L
    ): TelegramLanShareSession {
        val port = ensureStarted()
        val token = UUID.randomUUID().toString().replace("-", "").take(16)
        val expiresAt = System.currentTimeMillis() + ttlMs
        tokens[token] = ActiveToken(ShareBacking.LocalFile(file, mimeType, fileName), expiresAt)
        val host = resolveLanIpv4Address()
        val encodedName = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
        return TelegramLanShareSession(
            token = token,
            url = "http://$host:$port/share/$token/$encodedName",
            fileName = fileName,
            expiresAtMs = expiresAt
        )
    }

    fun startLoopbackProxyShare(
        loopbackUrl: String,
        fileName: String,
        mimeType: String,
        ttlMs: Long = 30L * 60L * 1000L
    ): TelegramLanShareSession {
        val port = ensureStarted()
        val token = UUID.randomUUID().toString().replace("-", "").take(16)
        val expiresAt = System.currentTimeMillis() + ttlMs
        tokens[token] = ActiveToken(ShareBacking.ProxyUrl(loopbackUrl, mimeType, fileName), expiresAt)
        val host = resolveLanIpv4Address()
        val encodedName = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
        return TelegramLanShareSession(
            token = token,
            url = "http://$host:$port/share/$token/$encodedName",
            fileName = fileName,
            expiresAtMs = expiresAt
        )
    }

    fun revokeToken(token: String) {
        tokens.remove(token)
        if (tokens.isEmpty()) stop()
    }

    fun stop() {
        synchronized(lock) {
            tokens.clear()
            running.set(false)
            runCatching { serverSocket?.close() }
            serverSocket = null
            executor?.shutdownNow()
            executor = null
        }
    }

    private fun ensureStarted(): Int {
        synchronized(lock) {
            val existing = serverSocket
            if (running.get() && existing != null && !existing.isClosed) {
                return existing.localPort
            }
            val socket = ServerSocket(0, 32, InetAddress.getByName("0.0.0.0"))
            serverSocket = socket
            running.set(true)
            val pool = Executors.newCachedThreadPool { r ->
                Thread(r, "EmreTelegramLanShare").apply { isDaemon = true }
            }
            executor = pool
            pool.execute {
                while (running.get() && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    pool.execute { handleClient(client) }
                }
            }
            return socket.localPort
        }
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            runCatching {
                sock.soTimeout = 20_000
                val reader = sock.getInputStream().bufferedReader()
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase(Locale.ROOT)
                val path = parts[1].substringBefore('?')
                var rangeHeader: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = line.substringAfter(':').trim()
                    }
                }
                val out = BufferedOutputStream(sock.getOutputStream(), 32 * 1024)
                val segs = path.trimStart('/').split("/")
                if (segs.size < 2 || segs[0] != "share") {
                    writeSimpleResponse(out, 404, "Not Found")
                    return
                }
                val token = segs[1]
                val entry = tokens[token]
                if (entry == null || System.currentTimeMillis() > entry.expiresAtMs) {
                    tokens.remove(token)
                    writeSimpleResponse(out, 410, "Share Link Expired")
                    return
                }
                when (val b = entry.backing) {
                    is ShareBacking.LocalFile -> serveLocalFile(out, b, method, rangeHeader)
                    is ShareBacking.ProxyUrl -> serveProxiedLoopback(out, b, method, rangeHeader)
                }
            }
        }
    }

    private fun serveLocalFile(
        out: BufferedOutputStream,
        backing: ShareBacking.LocalFile,
        method: String,
        rangeHeader: String?
    ) {
        val file = backing.file
        if (!file.exists() || !file.isFile) {
            writeSimpleResponse(out, 404, "File Not Found")
            return
        }
        val total = file.length()
        var start = 0L
        var end = (total - 1L).coerceAtLeast(0L)
        var isPartial = false
        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=")) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val s = spec.substring(0, dash).toLongOrNull()
                val e = spec.substring(dash + 1).toLongOrNull()
                if (s != null) {
                    start = s.coerceIn(0L, (total - 1L).coerceAtLeast(0L))
                    end = (e ?: (total - 1L)).coerceIn(start, (total - 1L).coerceAtLeast(0L))
                    isPartial = true
                }
            }
        }
        val contentLen = if (total == 0L) 0L else (end - start + 1L)
        val status = if (isPartial) "206 Partial Content" else "200 OK"
        val headers = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: ${backing.mimeType}\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $contentLen\r\n")
            if (isPartial) append("Content-Range: bytes $start-$end/$total\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.UTF_8))
        if (method != "HEAD" && contentLen > 0L) {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                val buf = ByteArray(32 * 1024)
                var remaining = contentLen
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val n = raf.read(buf, 0, toRead)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    remaining -= n
                }
            }
        }
        out.flush()
    }

    private fun serveProxiedLoopback(
        out: BufferedOutputStream,
        backing: ShareBacking.ProxyUrl,
        method: String,
        rangeHeader: String?
    ) {
        val conn = (URL(backing.loopbackUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = if (method == "HEAD") "HEAD" else "GET"
            connectTimeout = 15_000
            readTimeout = 30_000
            if (!rangeHeader.isNullOrBlank()) setRequestProperty("Range", rangeHeader)
        }
        try {
            val code = conn.responseCode
            val msg = conn.responseMessage ?: "OK"
            val headers = buildString {
                append("HTTP/1.1 $code $msg\r\n")
                append("Content-Type: ${conn.contentType ?: backing.mimeType}\r\n")
                append("Accept-Ranges: bytes\r\n")
                conn.getHeaderField("Content-Length")?.let { append("Content-Length: $it\r\n") }
                conn.getHeaderField("Content-Range")?.let { append("Content-Range: $it\r\n") }
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toByteArray(Charsets.UTF_8))
            if (method != "HEAD" && code in 200..299) {
                conn.inputStream.use { input ->
                    val buf = ByteArray(32 * 1024)
                    var n = input.read(buf)
                    while (n >= 0) {
                        if (n > 0) out.write(buf, 0, n)
                        n = input.read(buf)
                    }
                }
            }
            out.flush()
        } finally {
            conn.disconnect()
        }
    }

    private fun writeSimpleResponse(out: BufferedOutputStream, code: Int, message: String) {
        val body = message.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $code $message\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.UTF_8))
        out.write(body)
        out.flush()
    }
}

/**
 * Persists user-defined local-folder -> Telegram virtual folder auto-backup rules.
 */
object TelegramWatchedFoldersStore {
    private const val KEY_WATCHED_RULES = "tg_watched_folder_rules_v1"

    fun load(secureStore: TelegramSecureStore): List<TelegramWatchedFolderRule> {
        val raw = secureStore.getString(KEY_WATCHED_RULES, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").ifBlank { continue }
                    val localPath = o.optString("localPath", "").ifBlank { continue }
                    add(
                        TelegramWatchedFolderRule(
                            id = id,
                            localPath = localPath,
                            targetChatId = o.optLong("targetChatId", 0L),
                            targetVirtualFolderId = o.optString("targetVirtualFolderId", "0").ifBlank { "0" },
                            targetFolderLabel = o.optString("targetFolderLabel", "Saved Messages").ifBlank { "Saved Messages" },
                            encryptOnUpload = o.optBoolean("encryptOnUpload", false),
                            enabled = o.optBoolean("enabled", true),
                            lastSyncedAt = o.optLong("lastSyncedAt", 0L),
                            syncDirection = TelegramSyncDirection.fromKey(o.optString("syncDirection", "upload")),
                            lastPulledCount = o.optInt("lastPulledCount", 0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun save(secureStore: TelegramSecureStore, rules: List<TelegramWatchedFolderRule>) {
        val arr = JSONArray()
        rules.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("localPath", r.localPath)
                put("targetChatId", r.targetChatId)
                put("targetVirtualFolderId", r.targetVirtualFolderId)
                put("targetFolderLabel", r.targetFolderLabel)
                put("encryptOnUpload", r.encryptOnUpload)
                put("enabled", r.enabled)
                put("lastSyncedAt", r.lastSyncedAt)
                put("syncDirection", r.syncDirection.key)
                put("lastPulledCount", r.lastPulledCount)
            })
        }
        secureStore.saveString(KEY_WATCHED_RULES, arr.toString())
    }
}


/**
 * Shared helpers for File Version History, Smart Virtual Folders, and Multi-Account Routing.
 */
object TelegramDriveAdvancedHelpers {

    fun versionHistoryKey(chatId: Long, virtualFolderId: String?, fileName: String): String {
        val vf = virtualFolderId?.takeIf { it.isNotBlank() } ?: "0"
        return "$chatId:$vf:${fileName.trim().lowercase(Locale.US)}"
    }

    fun builtInSmartFilterPresets(nowMs: Long = System.currentTimeMillis()): List<TelegramSmartFilter> = listOf(
        TelegramSmartFilter(
            id = "preset_last_7d",
            name = "Last 7 Days",
            maxAgeDays = 7,
            createdAt = nowMs,
            pinnedToHome = true
        ),
        TelegramSmartFilter(
            id = "preset_large_videos",
            name = "Videos > 500 MB",
            categoryKey = "videos",
            minSizeBytes = 500L * 1024L * 1024L,
            createdAt = nowMs,
            pinnedToHome = true
        ),
        TelegramSmartFilter(
            id = "preset_large_pdfs",
            name = "Large PDFs",
            extFilter = "pdf",
            minSizeBytes = 10L * 1024L * 1024L,
            createdAt = nowMs,
            pinnedToHome = true
        ),
        TelegramSmartFilter(
            id = "preset_study_notes",
            name = "#study",
            query = "#study",
            createdAt = nowMs,
            pinnedToHome = true
        )
    )

    fun matchesSmartFilter(
        file: TelegramDriveItem.File,
        filter: TelegramSmartFilter,
        nowSec: Long = System.currentTimeMillis() / 1000L
    ): Boolean {
        val ext = file.name.substringAfterLast('.', "").lowercase(Locale.US)
        val mime = file.mimeType.lowercase(Locale.US)

        filter.categoryKey?.takeIf { it.isNotBlank() }?.lowercase(Locale.US)?.let { cat ->
            val ok = when (cat) {
                "photos", "images" -> mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "heic", "gif", "bmp")
                "videos" -> mime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "webm", "avi", "m4v", "3gp")
                "pdfs" -> mime == "application/pdf" || ext == "pdf"
                "audio" -> mime.startsWith("audio/") || ext in setOf("mp3", "m4a", "flac", "wav", "ogg", "opus", "aac")
                "documents" -> ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "epub")
                "archives" -> ext in setOf("zip", "rar", "7z", "tar", "gz", "cbz", "cbr")
                else -> true
            }
            if (!ok) return false
        }

        filter.extFilter?.takeIf { it.isNotBlank() }?.let { wanted ->
            val allowed = wanted.split(',', ' ').map { it.trim().trimStart('.').lowercase(Locale.US) }.filter { it.isNotBlank() }
            if (allowed.isNotEmpty() && ext !in allowed) return false
        }

        filter.minSizeBytes?.let { minB ->
            if (file.size < minB) return false
        }
        filter.maxSizeBytes?.let { maxB ->
            if (file.size > maxB) return false
        }

        filter.maxAgeDays?.takeIf { it > 0 }?.let { days ->
            val cutoffSec = nowSec - days.toLong() * 86_400L
            val createdSec = if (file.createdAt > 1_000_000_000_000L) file.createdAt / 1000L else file.createdAt
            if (createdSec < cutoffSec) return false
        }

        val q = filter.query.trim()
        if (q.isNotEmpty()) {
            val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
            val haystackName = file.name.lowercase(Locale.US)
            val haystackCaption = file.caption.lowercase(Locale.US)
            val haystackTags = file.tags.lowercase(Locale.US)
            for (tok in tokens) {
                val lower = tok.lowercase(Locale.US)
                if (lower.startsWith("#")) {
                    val tagBody = lower.removePrefix("#")
                    if (!haystackTags.contains(tagBody) && !haystackCaption.contains(lower)) return false
                } else {
                    if (!haystackName.contains(lower) && !haystackCaption.contains(lower) && !haystackTags.contains(lower)) {
                        return false
                    }
                }
            }
        }
        return true
    }
}

/**
 * Shared cross-account persistence for Folder -> Target Account routing rules.
 */
object TelegramAccountRoutingStore {
    private const val PREFS_NAME = "emre_tg_account_routing_v1"
    private const val KEY_RULES = "routing_rules"

    fun load(context: Context): List<TelegramAccountRoutingRule> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_RULES, "").orEmpty()
        return decode(raw)
    }

    fun save(context: Context, rules: List<TelegramAccountRoutingRule>) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_RULES, encode(rules)).apply()
    }

    fun encode(rules: List<TelegramAccountRoutingRule>): String {
        val arr = JSONArray()
        rules.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("folderName", r.folderName)
                put("targetAccountId", r.targetAccountId)
                put("targetAccountLabel", r.targetAccountLabel)
                put("targetChatId", r.targetChatId)
            })
        }
        return arr.toString()
    }

    fun decode(raw: String): List<TelegramAccountRoutingRule> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").ifBlank { continue }
                    val folderName = o.optString("folderName", "").ifBlank { continue }
                    val targetAccountId = o.optString("targetAccountId", "").ifBlank { continue }
                    add(
                        TelegramAccountRoutingRule(
                            id = id,
                            folderName = folderName,
                            targetAccountId = targetAccountId,
                            targetAccountLabel = o.optString("targetAccountLabel", targetAccountId),
                            targetChatId = o.optLong("targetChatId", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}

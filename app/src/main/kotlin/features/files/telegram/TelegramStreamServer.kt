package com.amresalehin.emre.files.telegram

import android.util.Log
import org.drinkless.tdlib.TdApi
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Local loopback HTTP/1.1 Range streaming proxy for Telegram Drive media.
 *
 * Allows Emre's ViewerScreen (ExoPlayer / LibVLC) to play and seek Telegram videos
 * and audio immediately over `http://127.0.0.1:<port>/stream/<token>/<name>` while
 * TDLib progressively downloads only the requested byte windows.
 */
class TelegramStreamServer(
    private val gateway: TelegramGateway? = null
) {
    sealed class StreamSource {
        abstract val totalSize: Long
        abstract val mimeType: String
        abstract val fileName: String

        data class TdlibSource(
            val fileId: Int,
            override val totalSize: Long,
            override val mimeType: String,
            override val fileName: String
        ) : StreamSource()

        data class LocalFileSource(
            val file: File,
            override val mimeType: String,
            override val fileName: String
        ) : StreamSource() {
            override val totalSize: Long get() = file.length()
        }
    }

    private val sources = ConcurrentHashMap<String, StreamSource>()
    private val running = AtomicBoolean(false)
    private val lock = Any()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var executor: ExecutorService? = null

    val port: Int
        get() = serverSocket?.localPort ?: -1

    fun ensureStarted(): Int {
        synchronized(lock) {
            val existing = serverSocket
            if (running.get() && existing != null && !existing.isClosed) {
                return existing.localPort
            }
            val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            serverSocket = socket
            running.set(true)
            val pool = Executors.newCachedThreadPool { r ->
                Thread(r, "EmreTelegramStream").apply { isDaemon = true }
            }
            executor = pool
            pool.execute { acceptLoop(socket, pool) }
            Log.d(TAG, "TelegramStreamServer listening on 127.0.0.1:${socket.localPort}")
            return socket.localPort
        }
    }

    fun registerTdlibStream(
        fileId: Int,
        totalSize: Long,
        mimeType: String,
        fileName: String
    ): String {
        val boundPort = ensureStarted()
        val token = UUID.randomUUID().toString().replace("-", "").take(16)
        sources[token] = StreamSource.TdlibSource(
            fileId = fileId,
            totalSize = totalSize,
            mimeType = mimeType.ifBlank { TelegramDriveFileUtils.getMimeType(fileName) },
            fileName = fileName
        )
        return buildStreamUrl(boundPort, token, fileName)
    }

    fun registerLocalFile(
        file: File,
        mimeType: String = TelegramDriveFileUtils.getMimeType(file.name),
        fileName: String = file.name
    ): String {
        val boundPort = ensureStarted()
        val token = UUID.randomUUID().toString().replace("-", "").take(16)
        sources[token] = StreamSource.LocalFileSource(
            file = file,
            mimeType = mimeType.ifBlank { "application/octet-stream" },
            fileName = fileName
        )
        return buildStreamUrl(boundPort, token, fileName)
    }

    fun stop() {
        synchronized(lock) {
            running.set(false)
            sources.clear()
            runCatching { serverSocket?.close() }
            serverSocket = null
            runCatching { executor?.shutdownNow() }
            executor = null
        }
    }

    private fun buildStreamUrl(boundPort: Int, token: String, fileName: String): String {
        val safeEncoded = runCatching {
            URLEncoder.encode(fileName.ifBlank { "media.bin" }, "UTF-8").replace("+", "%20")
        }.getOrDefault("media.bin")
        return "http://127.0.0.1:$boundPort/stream/$token/$safeEncoded"
    }

    private fun acceptLoop(socket: ServerSocket, pool: ExecutorService) {
        while (running.get() && !socket.isClosed) {
            try {
                val client = socket.accept()
                pool.execute { handleClient(client) }
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            runCatching {
                socket.soTimeout = SOCKET_TIMEOUT_MS
                val input = BufferedInputStream(socket.getInputStream())
                val output = BufferedOutputStream(socket.getOutputStream())

                val requestLine = readAsciiLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    writeSimpleResponse(output, 400, "Bad Request")
                    return
                }
                val method = parts[0].uppercase(Locale.US)
                val rawPath = parts[1].substringBefore('?')

                val headers = linkedMapOf<String, String>()
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim().lowercase(Locale.US)
                        val value = line.substring(colon + 1).trim()
                        headers[key] = value
                    }
                }

                if (method != "GET" && method != "HEAD") {
                    writeSimpleResponse(output, 405, "Method Not Allowed")
                    return
                }

                val pathSegments = rawPath.trimStart('/').split('/')
                if (pathSegments.size < 2 || pathSegments[0] != "stream") {
                    writeSimpleResponse(output, 404, "Not Found")
                    return
                }
                val token = pathSegments[1]
                val source = sources[token]
                if (source == null) {
                    writeSimpleResponse(output, 404, "Not Found")
                    return
                }

                val totalLength = resolveTotalLength(source)
                if (totalLength <= 0L) {
                    writeSimpleResponse(output, 404, "Not Found")
                    return
                }

                val rangeHeader = headers["range"]
                val byteRange: LongRange
                val isPartial: Boolean
                if (rangeHeader != null) {
                    val parsed = parseByteRange(rangeHeader, totalLength)
                    if (parsed == null) {
                        writeHeaders(
                            output = output,
                            statusCode = 416,
                            statusText = "Range Not Satisfiable",
                            extraHeaders = mapOf(
                                "Content-Range" to "bytes */$totalLength",
                                "Content-Length" to "0",
                                "Connection" to "close"
                            )
                        )
                        output.flush()
                        return
                    }
                    byteRange = parsed
                    isPartial = true
                } else {
                    byteRange = 0L until totalLength
                    isPartial = false
                }

                val contentLength = (byteRange.last - byteRange.first) + 1L
                val responseHeaders = linkedMapOf(
                    "Content-Type" to source.mimeType,
                    "Accept-Ranges" to "bytes",
                    "Content-Length" to contentLength.toString(),
                    "Connection" to "close"
                )
                if (isPartial) {
                    responseHeaders["Content-Range"] =
                        "bytes ${byteRange.first}-${byteRange.last}/$totalLength"
                }

                writeHeaders(
                    output = output,
                    statusCode = if (isPartial) 206 else 200,
                    statusText = if (isPartial) "Partial Content" else "OK",
                    extraHeaders = responseHeaders
                )
                output.flush()

                if (method == "HEAD") return

                when (source) {
                    is StreamSource.LocalFileSource -> {
                        streamLocalRange(source.file, byteRange.first, contentLength, output)
                    }
                    is StreamSource.TdlibSource -> {
                        streamTdlibRange(source.fileId, byteRange.first, contentLength, totalLength, output)
                    }
                }
                output.flush()
            }
        }
    }

    private fun resolveTotalLength(source: StreamSource): Long {
        return when (source) {
            is StreamSource.LocalFileSource -> if (source.file.exists()) source.file.length() else 0L
            is StreamSource.TdlibSource -> {
                if (source.totalSize > 0L) return source.totalSize
                val tdFile = fetchTdFileSync(source.fileId)
                tdFile?.expectedSize?.takeIf { it > 0L } ?: tdFile?.size ?: 0L
            }
        }
    }

    private fun streamLocalRange(
        file: File,
        startOffset: Long,
        bytesToSend: Long,
        output: OutputStream
    ) {
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(startOffset)
            val buffer = ByteArray(IO_BUFFER_SIZE)
            var remaining = bytesToSend
            while (remaining > 0L && running.get()) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val read = raf.read(buffer, 0, toRead)
                if (read <= 0) break
                output.write(buffer, 0, read)
                remaining -= read
            }
        }
    }

    private fun streamTdlibRange(
        fileId: Int,
        startOffset: Long,
        bytesToSend: Long,
        totalLength: Long,
        output: OutputStream
    ) {
        val gw = gateway ?: return
        var position = startOffset
        var remaining = bytesToSend
        val buffer = ByteArray(IO_BUFFER_SIZE)

        while (remaining > 0L && running.get()) {
            val windowLimit = minOf(PREFETCH_WINDOW, totalLength - position).coerceAtLeast(1L)
            gw.send(TdApi.DownloadFile(fileId, 32, position, windowLimit, false))

            val readyFile = waitForAvailableBytes(fileId, position) ?: break
            val localFile = File(readyFile.local.path)
            if (!localFile.exists()) break

            val availableEnd = if (readyFile.local.isDownloadingCompleted) {
                totalLength
            } else {
                minOf(
                    totalLength,
                    readyFile.local.downloadOffset + readyFile.local.downloadedPrefixSize
                )
            }
            val readableNow = (availableEnd - position).coerceAtMost(remaining)
            if (readableNow <= 0L) {
                Thread.sleep(POLL_INTERVAL_MS)
                continue
            }

            RandomAccessFile(localFile, "r").use { raf ->
                raf.seek(position)
                var chunkLeft = readableNow
                while (chunkLeft > 0L && running.get()) {
                    val toRead = minOf(buffer.size.toLong(), chunkLeft).toInt()
                    val read = raf.read(buffer, 0, toRead)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    position += read
                    remaining -= read
                    chunkLeft -= read
                }
            }
            output.flush()
        }
    }

    private fun waitForAvailableBytes(fileId: Int, position: Long): TdApi.File? {
        val deadline = System.currentTimeMillis() + CHUNK_WAIT_TIMEOUT_MS
        while (running.get() && System.currentTimeMillis() < deadline) {
            val tdFile = fetchTdFileSync(fileId)
            if (tdFile != null && tdFile.local.path.isNotEmpty()) {
                if (tdFile.local.isDownloadingCompleted) return tdFile
                val start = tdFile.local.downloadOffset
                val end = start + tdFile.local.downloadedPrefixSize
                if (position in start until end) {
                    return tdFile
                }
            }
            Thread.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    private fun fetchTdFileSync(fileId: Int): TdApi.File? {
        val gw = gateway ?: return null
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<TdApi.File?>(null)
        gw.send(TdApi.GetFile(fileId)) { obj ->
            if (obj is TdApi.File) {
                resultRef.set(obj)
            }
            latch.countDown()
        }
        latch.await(3, TimeUnit.SECONDS)
        return resultRef.get()
    }

    private fun writeSimpleResponse(output: OutputStream, statusCode: Int, statusText: String) {
        writeHeaders(
            output = output,
            statusCode = statusCode,
            statusText = statusText,
            extraHeaders = mapOf(
                "Content-Length" to "0",
                "Connection" to "close"
            )
        )
        output.flush()
    }

    private fun writeHeaders(
        output: OutputStream,
        statusCode: Int,
        statusText: String,
        extraHeaders: Map<String, String>
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(statusCode).append(' ').append(statusText).append("\r\n")
        extraHeaders.forEach { (k, v) ->
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            b = input.read()
        }
        return sb.toString()
    }

    companion object {
        private const val TAG = "TelegramStreamServer"
        private const val IO_BUFFER_SIZE = 64 * 1024
        private const val PREFETCH_WINDOW = 1024L * 1024L // 1 MiB progressive window
        private const val POLL_INTERVAL_MS = 120L
        private const val CHUNK_WAIT_TIMEOUT_MS = 25_000L
        private const val SOCKET_TIMEOUT_MS = 30_000

        /**
         * Parses an HTTP `Range: bytes=...` header against [totalLength].
         * Supports `bytes=start-end`, `bytes=start-`, and suffix `bytes=-suffixLength`.
         */
        fun parseByteRange(rangeHeader: String?, totalLength: Long): LongRange? {
            if (rangeHeader.isNullOrBlank() || totalLength <= 0L) return null
            val trimmed = rangeHeader.trim()
            if (!trimmed.startsWith("bytes=", ignoreCase = true)) return null
            val spec = trimmed.substring(6).substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return null

            val startPart = spec.substring(0, dash).trim()
            val endPart = spec.substring(dash + 1).trim()

            return if (startPart.isEmpty()) {
                val suffixLength = endPart.toLongOrNull() ?: return null
                if (suffixLength <= 0L) return null
                val start = (totalLength - suffixLength).coerceAtLeast(0L)
                start until totalLength
            } else {
                val start = startPart.toLongOrNull() ?: return null
                if (start < 0L || start >= totalLength) return null
                val end = if (endPart.isEmpty()) {
                    totalLength - 1L
                } else {
                    val parsedEnd = endPart.toLongOrNull() ?: return null
                    if (parsedEnd < start) return null
                    minOf(parsedEnd, totalLength - 1L)
                }
                start..end
            }
        }
    }
}

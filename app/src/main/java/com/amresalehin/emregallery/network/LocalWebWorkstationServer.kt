package com.amresalehin.emregallery.network

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.amresalehin.emregallery.asr.TranscriptStore
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.files.DocumentIndexStore
import com.amresalehin.emregallery.ocr.OcrSearchIndex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class WebWorkstationState(
    val running: Boolean = false,
    val url: String = "",
    val pin: String = "",
    val port: Int = 8765,
    val activeConnections: Int = 0,
    val lastError: String? = null
)

/**
 * Zero-dependency embedded HTTP/1.1 LAN Web Workstation server.
 * Serves a dark-mode desktop web dashboard over local Wi-Fi protected by a 6-digit PIN:
 * - Browse gallery grid & stream full-resolution photos/videos
 * - Search across filenames, OCR text, video speech transcripts, and indexed documents
 * - Upload files directly from desktop browser into `/Pictures/EmreGalleryUploads`
 */
object LocalWebWorkstationServer {
    private val _state = MutableStateFlow(WebWorkstationState())
    val state: StateFlow<WebWorkstationState> = _state.asStateFlow()

    private val isRunning = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val pool = Executors.newCachedThreadPool()

    @Volatile
    private var mediaSnapshot: List<MediaItem> = emptyList()

    fun updateMediaSnapshot(items: List<MediaItem>) {
        mediaSnapshot = items
    }

    fun start(context: Context, port: Int = 8765) {
        if (isRunning.getAndSet(true)) return
        val appCtx = context.applicationContext
        val pin = String.format(Locale.US, "%06d", SecureRandom().nextInt(1_000_000))
        val ip = resolveLocalIpv4Address() ?: "127.0.0.1"

        try {
            val ss = ServerSocket(port)
            serverSocket = ss
            _state.value = WebWorkstationState(
                running = true,
                url = "http://$ip:$port/?pin=$pin",
                pin = pin,
                port = port,
                lastError = null
            )
            acceptThread = Thread {
                while (isRunning.get() && !ss.isClosed) {
                    try {
                        val client = ss.accept()
                        pool.execute { handleClient(appCtx, client, pin) }
                    } catch (_: Throwable) {
                        if (!isRunning.get()) break
                    }
                }
            }.apply {
                name = "EyeWebWorkstationAccept"
                isDaemon = true
                start()
            }
        } catch (t: Throwable) {
            isRunning.set(false)
            _state.value = WebWorkstationState(
                running = false,
                port = port,
                lastError = t.message ?: "Failed to bind port $port"
            )
        }
    }

    fun stop() {
        isRunning.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
        _state.value = WebWorkstationState(running = false)
    }

    private fun handleClient(context: Context, socket: Socket, expectedPin: String) {
        socket.use { sock ->
            sock.soTimeout = 15_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = BufferedOutputStream(sock.getOutputStream())
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.ROOT)
            val fullTarget = parts[1]

            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] =
                        line.substring(colon + 1).trim()
                }
            }

            val qIdx = fullTarget.indexOf('?')
            val path = if (qIdx >= 0) fullTarget.substring(0, qIdx) else fullTarget
            val queryParams = parseQuery(if (qIdx >= 0) fullTarget.substring(qIdx + 1) else "")
            val suppliedPin = queryParams["pin"] ?: headers["x-eye-pin"]

            if (path == "/" || path == "/index.html") {
                val html = buildDashboardHtml(expectedPin)
                sendBytes(output, 200, "OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
                return
            }

            if (suppliedPin != expectedPin) {
                sendJson(output, 401, JSONObject().put("error", "Invalid or missing 6-digit PIN"))
                return
            }

            when {
                method == "GET" && path == "/api/media" -> {
                    val q = queryParams["q"].orEmpty().trim()
                    val limit = queryParams["limit"]?.toIntOrNull()?.coerceIn(1, 500) ?: 120
                    val items = filterMedia(context, q).take(limit)
                    val arr = JSONArray()
                    for (m in items) {
                        arr.put(
                            JSONObject().apply {
                                put("id", m.id)
                                put("name", m.name)
                                put("folder", m.relativePath)
                                put("isVideo", m.isVideo)
                                put("sizeBytes", m.sizeBytes)
                                put("dateTaken", m.dateTakenMillis)
                                put("mimeType", m.mimeType ?: "")
                            }
                        )
                    }
                    val docs = if (q.isNotBlank()) {
                        runCatching { DocumentIndexStore.getInstance(context).search(q, 20) }.getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                    val docArr = JSONArray()
                    for (d in docs) {
                        docArr.put(
                            JSONObject().apply {
                                put("name", d.name)
                                put("ext", d.extension)
                                put("snippet", d.snippet)
                            }
                        )
                    }
                    sendJson(
                        output,
                        200,
                        JSONObject().apply {
                            put("total", mediaSnapshot.size)
                            put("items", arr)
                            put("documents", docArr)
                        }
                    )
                }

                method == "GET" && path.startsWith("/api/file/") -> {
                    val id = path.removePrefix("/api/file/").toLongOrNull()
                    val item = mediaSnapshot.firstOrNull { it.id == id }
                    if (item == null) {
                        sendJson(output, 404, JSONObject().put("error", "Media not found"))
                    } else {
                        streamMedia(context, output, item)
                    }
                }

                method == "POST" && path == "/api/upload" -> {
                    val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                    if (contentLength <= 0 || contentLength > 50 * 1024 * 1024) {
                        sendJson(output, 400, JSONObject().put("error", "Invalid upload size"))
                        return
                    }
                    val rawName = queryParams["name"].orEmpty().ifBlank { "upload_${System.currentTimeMillis()}.bin" }
                    val safeName = rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                        "EmreGalleryUploads"
                    ).apply { mkdirs() }
                    val dest = File(dir, safeName)
                    val buf = ByteArray(16 * 1024)
                    var remaining = contentLength
                    FileOutputStream(dest).use { fos ->
                        while (remaining > 0) {
                            val toRead = minOf(buf.size, remaining)
                            val read = input.read(buf, 0, toRead)
                            if (read <= 0) break
                            fos.write(buf, 0, read)
                            remaining -= read
                        }
                    }
                    sendJson(output, 200, JSONObject().put("saved", dest.absolutePath))
                }

                else -> sendJson(output, 404, JSONObject().put("error", "Not found"))
            }
        }
    }

    private fun filterMedia(context: Context, query: String): List<MediaItem> {
        val all = mediaSnapshot
        if (query.isBlank()) return all
        val lower = query.lowercase(Locale.ROOT)
        val ocrHits = runCatching { OcrSearchIndex.get(context).searchUris(query, 200) }.getOrDefault(emptySet())
        val trHits = runCatching { TranscriptStore.getInstance(context).searchUris(query, 200) }.getOrDefault(emptySet())
        return all.filter { m ->
            m.uri in ocrHits ||
                m.uri in trHits ||
                m.name.lowercase(Locale.ROOT).contains(lower) ||
                m.relativePath.lowercase(Locale.ROOT).contains(lower)
        }
    }

    private fun streamMedia(context: Context, output: BufferedOutputStream, item: MediaItem) {
        val stream = runCatching { context.contentResolver.openInputStream(Uri.parse(item.uri)) }.getOrNull()
        if (stream == null) {
            sendJson(output, 404, JSONObject().put("error", "Cannot open media stream"))
            return
        }
        stream.use { input ->
            val bytes = input.readBytes()
            val mime = item.mimeType ?: if (item.isVideo) "video/mp4" else "image/jpeg"
            sendBytes(output, 200, "OK", mime, bytes)
        }
    }

    private fun sendJson(output: BufferedOutputStream, code: Int, json: JSONObject) {
        sendBytes(output, code, if (code == 200) "OK" else "Error", "application/json; charset=utf-8", json.toString().toByteArray(Charsets.UTF_8))
    }

    private fun sendBytes(output: BufferedOutputStream, code: Int, reason: String, mime: String, body: ByteArray) {
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: $mime\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.ISO_8859_1))
        output.write(body)
        output.flush()
    }

    private fun readLine(input: BufferedInputStream): String? {
        val bos = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (bos.size() == 0) null else bos.toString("ISO-8859-1")
            if (b == '\n'.code) break
            if (b != '\r'.code) bos.write(b)
        }
        return bos.toString("ISO-8859-1")
    }

    private fun parseQuery(qs: String): Map<String, String> {
        if (qs.isBlank()) return emptyMap()
        val map = HashMap<String, String>()
        for (pair in qs.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                val v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                map[k] = v
            }
        }
        return map
    }

    fun resolveLocalIpv4Address(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun buildDashboardHtml(pin: String): String = """
        <!doctype html>
        <html lang="en">
        <head>
          <meta charset="utf-8"/>
          <meta name="viewport" content="width=device-width,initial-scale=1"/>
          <title>Eye — Local Wi-Fi Workstation</title>
          <style>
            :root{--bg:#101010;--surface:#171717;--container:#1E1E1E;--container-high:#262626;--border:#404040;--fg:#EDEDED;--fg-muted:#C0C0C0;--accent:#EEEEEE;--on-accent:#161616}
            @media(prefers-color-scheme:light){:root{--bg:#FFFFFF;--surface:#F6F6F6;--container:#F0F0F0;--container-high:#E9E9E9;--border:#D0D0D0;--fg:#141414;--fg-muted:#444444;--accent:#202020;--on-accent:#FFFFFF}}
            body{margin:0;background:var(--bg);color:var(--fg);font-family:system-ui,-apple-system,sans-serif}
            header{position:sticky;top:0;background:var(--surface);border-bottom:1px solid var(--border);padding:14px 20px;display:flex;gap:12px;align-items:center;flex-wrap:wrap}
            h1{font-size:18px;margin:0;font-weight:700;letter-spacing:-0.01em}
            input[type=search]{flex:1;min-width:220px;background:var(--container);color:var(--fg);border:1px solid var(--border);border-radius:999px;padding:10px 16px;font-size:14px}
            button,.upload-lbl{background:var(--accent);color:var(--on-accent);border:none;border-radius:999px;padding:10px 16px;font-size:13px;font-weight:600;cursor:pointer}
            .grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(170px,1fr));gap:10px;padding:16px}
            .card{background:var(--container);border:1px solid var(--border);border-radius:16px;overflow:hidden;text-decoration:none;color:inherit}
            .card img{width:100%;height:150px;object-fit:cover;display:block;background:var(--bg)}
            .meta{padding:8px 10px;font-size:12px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;color:var(--fg-muted)}
            .docs{padding:0 16px 12px;display:flex;flex-direction:column;gap:8px}
            .doc{background:var(--container);border:1px solid var(--border);border-radius:14px;padding:10px 12px;font-size:13px}
          </style>
        </head>
        <body>
          <header>
            <h1>Eye Workstation</h1>
            <input id="q" type="search" placeholder="Search photos, OCR text, transcripts, documents…" oninput="debouncedLoad()"/>
            <label class="upload-lbl">Upload<input id="up" type="file" style="display:none" onchange="uploadFile(this.files[0])"/></label>
            <span id="status" style="font-size:12px;color:#9aa2b1"></span>
          </header>
          <div id="docs" class="docs"></div>
          <div id="grid" class="grid"></div>
          <script>
            const PIN = new URLSearchParams(location.search).get('pin') || '$pin';
            let timer;
            function debouncedLoad(){ clearTimeout(timer); timer = setTimeout(load, 220); }
            async function load(){
              const q = document.getElementById('q').value;
              const res = await fetch('/api/media?pin=' + encodeURIComponent(PIN) + '&q=' + encodeURIComponent(q));
              const data = await res.json();
              document.getElementById('status').textContent = (data.items||[]).length + ' / ' + (data.total||0) + ' items';
              const docsEl = document.getElementById('docs');
              docsEl.innerHTML = (data.documents||[]).map(d => '<div class="doc"><b>'+d.name+'</b> ('+d.ext+')<div style="color:#9aa2b1;margin-top:4px">'+d.snippet+'</div></div>').join('');
              const grid = document.getElementById('grid');
              grid.innerHTML = (data.items||[]).map(m => {
                const url = '/api/file/' + m.id + '?pin=' + encodeURIComponent(PIN);
                const thumb = m.isVideo ? '<div style="height:150px;display:flex;align-items:center;justify-content:center;background:#111;color:#9aa2b1">VIDEO</div>' : '<img loading="lazy" src="'+url+'"/>';
                return '<a class="card" target="_blank" href="'+url+'">'+thumb+'<div class="meta">'+m.name+'</div></a>';
              }).join('');
            }
            async function uploadFile(file){
              if(!file) return;
              document.getElementById('status').textContent = 'Uploading ' + file.name + '…';
              await fetch('/api/upload?pin=' + encodeURIComponent(PIN) + '&name=' + encodeURIComponent(file.name), { method:'POST', body:file });
              document.getElementById('status').textContent = 'Uploaded ' + file.name;
            }
            load();
          </script>
        </body>
        </html>
    """.trimIndent()
}

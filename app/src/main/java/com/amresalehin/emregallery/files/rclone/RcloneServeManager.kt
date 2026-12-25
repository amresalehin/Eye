package com.amresalehin.emregallery.files.rclone

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

/**
 * Manages local loopback `rclone serve http` servers (`127.0.0.1:<ephemeral>`) so remote
 * cloud images and videos can stream directly into Emre Gallery's built-in ViewerScreen
 * (ExoPlayer / LibVLC / Coil) with full HTTP Range seeking and zero download wait.
 */
object RcloneServeManager {

    private val mutex = Mutex()
    private val _servers = MutableStateFlow<Map<String, RcloneServeInstance>>(emptyMap())
    val servers: StateFlow<Map<String, RcloneServeInstance>> = _servers.asStateFlow()

    suspend fun ensureHttpServer(context: Context, remoteName: String): Result<RcloneServeInstance> =
        mutex.withLock {
            val cleanRemote = remoteName.trim().removeSuffix(":")
            _servers.value[cleanRemote]?.let { return@withLock Result.success(it) }

            val started = RcloneEngine.serveStart(
                context = context,
                remoteName = cleanRemote,
                type = "http",
                addr = "127.0.0.1:0",
                vfsCacheMode = "minimal"
            )
            started.onSuccess { instance ->
                _servers.value = _servers.value + (cleanRemote to instance)
            }
            started
        }

    suspend fun stopRemoteServer(context: Context, remoteName: String): Result<Unit> =
        mutex.withLock {
            val cleanRemote = remoteName.trim().removeSuffix(":")
            val instance = _servers.value[cleanRemote] ?: return@withLock Result.success(Unit)
            val res = RcloneEngine.serveStop(context, instance.id)
            _servers.value = _servers.value - cleanRemote
            res
        }

    suspend fun stopAll(context: Context) = mutex.withLock {
        val current = _servers.value.values.toList()
        current.forEach { instance ->
            runCatching { RcloneEngine.serveStop(context, instance.id) }
        }
        _servers.value = emptyMap()
    }

    fun isLocalStreamUri(uri: String): Boolean {
        val lower = uri.trim().lowercase()
        return lower.startsWith("http://127.0.0.1:") || lower.startsWith("http://localhost:")
    }

    fun buildStreamUrl(instance: RcloneServeInstance, entryPath: String): String {
        val cleanPath = RcloneEngine.normalizeSubPath(entryPath)
        val encodedPath = cleanPath
            .split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { segment -> Uri.encode(segment) }
        val hostPort = instance.addr
            .removePrefix("http://")
            .removePrefix("https://")
            .removeSuffix("/")
        return "http://$hostPort/$encodedPath"
    }

    private fun stableId64(key: String): Long {
        var h = -3750763034362895579L // FNV-1a 64-bit offset basis
        for (ch in key) {
            h = h xor ch.code.toLong()
            h *= 1099511628211L
        }
        return h
    }

    fun toStreamMediaItem(instance: RcloneServeInstance, entry: RcloneEntry): MediaItem {
        val streamUrl = buildStreamUrl(instance, entry.path)
        val modMillis = parseModTimeMillis(entry.modTime)
        val modSec = (modMillis / 1000L).coerceAtLeast(0L)
        val resolvedMime = entry.mimeType.ifBlank {
            when {
                entry.isVideo -> "video/*"
                entry.isAudio -> "audio/*"
                else -> "image/*"
            }
        }
        return MediaItem(
            id = stableId64("rclone:${instance.remoteName}:${entry.path}"),
            uri = streamUrl,
            name = entry.name,
            mimeType = resolvedMime,
            dateAddedSeconds = modSec,
            dateTakenMillis = modMillis,
            sizeBytes = entry.size.coerceAtLeast(0L),
            width = 0,
            height = 0,
            relativePath = "${instance.remoteName}:/${entry.path.substringBeforeLast('/', "")}",
            isVideo = entry.isVideo,
            dateModifiedSeconds = modSec
        )
    }

    internal fun resetForTests() {
        _servers.value = emptyMap()
    }

    private fun parseModTimeMillis(modTime: String): Long =
        runCatching { Instant.parse(modTime).toEpochMilli() }.getOrDefault(0L)
}

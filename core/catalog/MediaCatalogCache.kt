package com.amresalehin.emregallery.core.catalog

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Persistent metadata catalogue used to paint the complete gallery immediately on later launches.
 *
 * This is deliberately separate from the small recent-media snapshot: global name/size/date
 * sorting and count-based folder sections require the complete set, not just the newest rows.
 * Image pixels remain in Coil's thumbnail caches and are never copied into this file.
 */
object MediaCatalogCache {
    private const val FILE_NAME = "media_catalog.bin"
    private const val MAGIC = 0x454D4341 // EMCA
    private const val VERSION = 1
    private const val MAX_ITEMS = Int.MAX_VALUE
    private const val TAG = "MediaCatalogCache"

    @Volatile
    private var lastWrittenFingerprint: Long = Long.MIN_VALUE

    internal fun catalogFile(context: Context): File =
        File(context.noBackupFilesDir, FILE_NAME)

    fun clear(context: Context): Long {
        lastWrittenFingerprint = Long.MIN_VALUE
        val file = catalogFile(context.applicationContext)
        val size = if (file.isFile) file.length() else 0L
        val deleted = runCatching { file.delete() }.getOrDefault(false)
        return if (deleted) size else 0L
    }

    private fun fingerprint(items: List<MediaItem>): Long {
        var hash = items.size.toLong() * 31L
        items.forEach { item ->
            hash = hash * 31L + item.uri.hashCode()
            hash = hash * 31L + item.dateModifiedSeconds
            hash = hash * 31L + item.dateAddedSeconds
            hash = hash * 31L + item.dateTakenMillis
            hash = hash * 31L + (item.mediaStoreDateTakenMillis ?: Long.MIN_VALUE)
            hash = hash * 31L + item.sizeBytes
            hash = hash * 31L + item.name.hashCode()
            hash = hash * 31L + item.relativePath.hashCode()
            hash = hash * 31L + item.orientationDegrees
            if (item.isTrashed) hash++
        }
        return hash
    }

    @Synchronized
    fun read(context: Context): List<MediaItem>? {
        val file = catalogFile(context)
        if (!file.isFile || file.length() <= 0L) return null

        return runCatching {
            DataInputStream(BufferedInputStream(AtomicFile(file).openRead())).use { input ->
                check(input.readInt() == MAGIC) { "Unsupported media catalogue" }
                check(input.readInt() == VERSION) { "Unsupported media catalogue version" }
                val count = input.readInt()
                require(count in 0..MAX_ITEMS) { "Invalid media catalogue size: $count" }

                buildList(count) {
                    repeat(count) {
                        val id = input.readLong()
                        val uri = input.readUTF()
                        val name = input.readUTF()
                        val mimeType = if (input.readBoolean()) input.readUTF() else null
                        val dateAddedSeconds = input.readLong()
                        val dateTakenMillis = input.readLong()
                        val sizeBytes = input.readLong()
                        val width = input.readInt()
                        val height = input.readInt()
                        val relativePath = input.readUTF()
                        val isVideo = input.readBoolean()
                        val durationMillis = input.readLong()
                        val isTrashed = input.readBoolean()
                        val orientationDegrees = input.readInt()
                        val dateModifiedSeconds = input.readLong()
                        val rawDateTaken = input.readLong().takeIf { it != Long.MIN_VALUE }
                        add(
                            MediaItem(
                                id = id,
                                uri = uri,
                                name = name,
                                mimeType = mimeType,
                                dateAddedSeconds = dateAddedSeconds,
                                dateTakenMillis = dateTakenMillis,
                                sizeBytes = sizeBytes,
                                width = width,
                                height = height,
                                relativePath = relativePath,
                                isVideo = isVideo,
                                durationMillis = durationMillis,
                                isTrashed = isTrashed,
                                orientationDegrees = orientationDegrees,
                                dateModifiedSeconds = dateModifiedSeconds,
                                mediaStoreDateTakenMillis = rawDateTaken
                            )
                        )
                    }
                }.distinctBy { it.uri }
            }
        }.onSuccess { items ->
            lastWrittenFingerprint = fingerprint(items)
            Log.d(TAG, "Restored ${items.size} media records")
        }.onFailure { error ->
            Log.w(TAG, "Catalogue read failed; discarding the incomplete cache", error)
            runCatching { AtomicFile(file).delete() }
        }.getOrNull()
    }

    @Synchronized
    fun write(context: Context, media: List<MediaItem>) {
        val items = media.asSequence()
            .filter { it.uri.isNotBlank() }
            .distinctBy { it.uri }
            .take(MAX_ITEMS)
            .toList()
        val currentFingerprint = fingerprint(items)
        val file = catalogFile(context)
        if (currentFingerprint == lastWrittenFingerprint && file.isFile && file.length() > 0L) return

        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            Log.w(TAG, "Catalogue write skipped: cannot create cache directory")
            return
        }

        val atomicFile = AtomicFile(file)
        runCatching {
            val stream = atomicFile.startWrite()
            try {
                val output = DataOutputStream(BufferedOutputStream(stream))
                output.writeInt(MAGIC)
                output.writeInt(VERSION)
                output.writeInt(items.size)
                items.forEach { item ->
                    output.writeLong(item.id)
                    output.writeUTF(item.uri)
                    output.writeUTF(item.name)
                    output.writeBoolean(item.mimeType != null)
                    item.mimeType?.let { output.writeUTF(it) }
                    output.writeLong(item.dateAddedSeconds)
                    output.writeLong(item.dateTakenMillis)
                    output.writeLong(item.sizeBytes)
                    output.writeInt(item.width)
                    output.writeInt(item.height)
                    output.writeUTF(item.relativePath)
                    output.writeBoolean(item.isVideo)
                    output.writeLong(item.durationMillis)
                    output.writeBoolean(item.isTrashed)
                    output.writeInt(item.orientationDegrees)
                    output.writeLong(item.dateModifiedSeconds)
                    output.writeLong(item.mediaStoreDateTakenMillis ?: Long.MIN_VALUE)
                }
                output.flush()
                atomicFile.finishWrite(stream)
                lastWrittenFingerprint = currentFingerprint
            } catch (error: Throwable) {
                atomicFile.failWrite(stream)
                throw error
            }
        }.onSuccess {
            Log.d(TAG, "Saved ${items.size} media records")
        }.onFailure { error ->
            Log.e(TAG, "Catalogue write failed", error)
        }
    }
}

package com.amresalehin.emregallery.data

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Last-resort local-video thumbnail decoder.
 *
 * Android MediaStore thumbnails are attempted first. If the platform cannot create a preview,
 * this uses Eye's bundled LibVLC codec stack to render one frame into an ImageReader surface.
 * Only one native extraction is allowed at a time to keep thumbnail work bounded on low-RAM
 * devices. Hardware decoding is attempted first, followed by LibVLC software decoding.
 */
object LibVlcVideoThumbnailExtractor {
    private const val FRAME_TIMEOUT_MS = 3_000L
    private const val MIN_DIMENSION = 96
    private const val MAX_DIMENSION = 512

    private val extractionMutex = Mutex()
    private val knownVideoExtensions = setOf(
        ".3gp", ".asf", ".avi", ".flv", ".m2ts", ".m4v", ".mkv", ".mov",
        ".mp4", ".mpeg", ".mpg", ".mts", ".ogv", ".ts", ".webm", ".wmv"
    )

    fun isVideoUri(context: Context, uri: Uri): Boolean {
        val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        if (mimeType?.startsWith("video/", ignoreCase = true) == true) return true

        val path = uri.path.orEmpty().substringBefore('?').substringBefore('#')
        return path.contains("/video/", ignoreCase = true) ||
            knownVideoExtensions.any { path.endsWith(it, ignoreCase = true) }
    }

    suspend fun extract(
        context: Context,
        uri: Uri,
        widthPx: Int,
        heightPx: Int
    ): Bitmap? = extractionMutex.withLock {
        val appContext = context.applicationContext
        val width = widthPx.coerceIn(MIN_DIMENSION, MAX_DIMENSION)
        val height = heightPx.coerceIn(MIN_DIMENSION, MAX_DIMENSION)

        extractOnce(appContext, uri, width, height, preferHardware = true)
            ?: extractOnce(appContext, uri, width, height, preferHardware = false)
    }

    private suspend fun extractOnce(
        context: Context,
        uri: Uri,
        width: Int,
        height: Int,
        preferHardware: Boolean
    ): Bitmap? = withContext(Dispatchers.IO) {
        val thread = HandlerThread("EyeVideoThumb").apply { start() }
        val imageHandler = Handler(thread.looper)
        val reader = try {
            ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        } catch (_: Exception) {
            thread.quitSafely()
            return@withContext null
        }

        var libVlc: LibVLC? = null
        var player: MediaPlayer? = null
        var descriptor: AssetFileDescriptor? = null

        try {
            val vlc = LibVLC(
                context,
                arrayListOf("--no-audio", "--no-video-title-show", "--quiet")
            )
            libVlc = vlc
            val mediaPlayer = MediaPlayer(vlc)
            player = mediaPlayer
            mediaPlayer.setVolume(0)

            // IVLCVout surface attachment is a UI-thread API. ImageReader itself remains
            // headless: no gallery cell, activity overlay, or visible player view is created.
            withContext(Dispatchers.Main.immediate) {
                mediaPlayer.vlcVout.setVideoSurface(reader.surface, null)
                mediaPlayer.vlcVout.setWindowSize(width, height)
                mediaPlayer.vlcVout.attachViews()
            }

            val media = if (uri.scheme.equals("content", ignoreCase = true)) {
                val opened = context.contentResolver.openAssetFileDescriptor(uri, "r")
                    ?: return@withContext null
                descriptor = opened
                Media(vlc, opened)
            } else {
                Media(vlc, uri)
            }

            try {
                media.setHWDecoderEnabled(preferHardware, false)
                media.addOption(":no-audio")
                media.addOption(":avcodec-corrupted=true")
                media.addOption(":file-caching=500")
                mediaPlayer.media = media
            } finally {
                media.release()
            }

            withTimeoutOrNull(FRAME_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    val completed = AtomicBoolean(false)

                    fun finish(bitmap: Bitmap?) {
                        if (completed.compareAndSet(false, true)) {
                            if (continuation.isActive) {
                                continuation.resume(bitmap)
                            } else {
                                bitmap?.recycle()
                            }
                        } else {
                            bitmap?.recycle()
                        }
                    }

                    reader.setOnImageAvailableListener({ source ->
                        val bitmap = try {
                            source.acquireLatestImage()?.use { image ->
                                image.toBitmap()
                            }
                        } catch (_: Exception) {
                            null
                        }
                        if (bitmap != null) finish(bitmap)
                    }, imageHandler)

                    mediaPlayer.setEventListener { event ->
                        // Do not fail on EndReached: very short clips can finish before
                        // ImageReader delivers its queued final frame. The bounded timeout is
                        // the terminal no-frame condition.
                        if (event.type == MediaPlayer.Event.EncounteredError) {
                            finish(null)
                        }
                    }

                    continuation.invokeOnCancellation {
                        imageHandler.post {
                            reader.setOnImageAvailableListener(null, null)
                        }
                    }

                    mediaPlayer.play()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } finally {
            runCatching {
                withContext(Dispatchers.Main.immediate) {
                    player?.stop()
                    player?.vlcVout?.detachViews()
                    player?.release()
                }
            }
            runCatching { descriptor?.close() }
            runCatching { reader.setOnImageAvailableListener(null, null) }
            runCatching { reader.close() }
            runCatching { libVlc?.release() }
            thread.quitSafely()
        }
    }

    /**
     * Compact RGBA_8888 ImageReader planes into a tightly packed ARGB_8888 bitmap.
     * This explicitly handles row padding instead of assuming rowStride == width * 4.
     */
    private fun Image.toBitmap(): Bitmap? {
        val plane = planes.firstOrNull() ?: return null
        if (plane.pixelStride != 4 || width <= 0 || height <= 0) return null

        val bytesPerRow = width * 4
        val rowStride = plane.rowStride
        if (rowStride < bytesPerRow) return null

        val source = plane.buffer
        val packed = ByteArray(bytesPerRow * height)
        val row = ByteArray(bytesPerRow)
        for (y in 0 until height) {
            val rowStart = y * rowStride
            if (rowStart + bytesPerRow > source.limit()) return null
            source.position(rowStart)
            source.get(row, 0, bytesPerRow)
            System.arraycopy(row, 0, packed, y * bytesPerRow, bytesPerRow)
        }

        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(packed))
        }
    }
}

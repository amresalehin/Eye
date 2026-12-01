package com.amresalehin.emregallery.ui

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media as VlcMedia
import org.videolan.libvlc.MediaPlayer as VlcMediaPlayer
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import kotlin.math.min

/**
 * Runs only after an explicit user action. The original local file is read-only;
 * the transcoded MP4 is written to a temporary file and copied to the URI chosen by the user.
 */
internal class LocalVideoTranscoder(context: Context) {
    private val appContext = context.applicationContext
    private val workerThread = HandlerThread("Eye-Manual-Transcode").apply { start() }
    private val worker = Handler(workerThread.looper)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var cancelRequested = false
    private var completed = false
    private var player: VlcMediaPlayer? = null
    private var vlc: LibVLC? = null
    private var sourceDescriptor: AssetFileDescriptor? = null
    private var temporaryOutput: File? = null
    private var destinationUri: Uri? = null
    private var callback: ((Boolean, String) -> Unit)? = null

    fun start(
        sourceUri: String,
        sourceFormat: LocalVideoFormat,
        targetHeight: Int,
        destination: Uri,
        onFinished: (Boolean, String) -> Unit
    ) {
        callback = onFinished
        destinationUri = destination
        worker.post {
            runCatching {
                check(!cancelRequested) { "Transcoding cancelled." }
                require(sourceFormat.width > 0 && sourceFormat.height > 0) {
                    "The video's dimensions could not be read."
                }
                val outputFile = File(
                    appContext.cacheDir,
                    "eye-transcode-${System.currentTimeMillis()}.mp4"
                )
                temporaryOutput = outputFile
                outputFile.parentFile?.mkdirs()

                val landscape = sourceFormat.width >= sourceFormat.height
                val targetWidth = if (landscape) targetHeight * 16f / 9f else targetHeight.toFloat()
                val targetHeightPx = if (landscape) targetHeight.toFloat() else targetHeight * 16f / 9f
                val scale = min(
                    1f,
                    min(
                        targetWidth / sourceFormat.width.toFloat(),
                        targetHeightPx / sourceFormat.height.toFloat()
                    )
                ).coerceIn(0.01f, 1f)
                val scaleText = String.format(Locale.US, "%.5f", scale)
                val bitrate = if (targetHeight >= 1080) 5_000 else 2_800
                val escapedPath = outputFile.absolutePath
                    .replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                val sout = "#transcode{vcodec=h264,vb=$bitrate,scale=$scaleText,acodec=mp4a,ab=192,channels=2,scodec=none}:std{access=file,mux=mp4,dst=\"$escapedPath\"}"

                val instance = LibVLC(appContext, arrayListOf("--no-video-title-show", "--sout-keep"))
                vlc = instance
                val mediaPlayer = VlcMediaPlayer(instance)
                player = mediaPlayer
                mediaPlayer.setEventListener { event ->
                    when (event.type) {
                        VlcMediaPlayer.Event.EndReached ->
                            worker.post { finish(true, "Compatible copy saved.") }
                        VlcMediaPlayer.Event.EncounteredError ->
                            worker.post {
                                finish(
                                    false,
                                    "Transcoding failed. This device or the bundled VLC build may not provide a suitable decoder or encoder."
                                )
                            }
                    }
                }

                val parsedUri = Uri.parse(sourceUri)
                val media = if (parsedUri.scheme.equals("content", ignoreCase = true)) {
                    val descriptor = appContext.contentResolver.openAssetFileDescriptor(parsedUri, "r")
                        ?: throw IllegalStateException("The original video could not be opened.")
                    sourceDescriptor = descriptor
                    VlcMedia(instance, descriptor)
                } else {
                    val source = when {
                        parsedUri.scheme.equals("file", ignoreCase = true) -> parsedUri
                        parsedUri.scheme.isNullOrBlank() -> Uri.fromFile(File(sourceUri))
                        else -> parsedUri
                    }
                    VlcMedia(instance, source)
                }
                try {
                    // Manual conversion may need software decoding when hardware cannot decode the source.
                    media.setHWDecoderEnabled(false, false)
                    media.addOption(":sout=$sout")
                    mediaPlayer.media = media
                } finally {
                    media.release()
                }
                // LibVLC's Java MediaPlayer.play() returns Unit; asynchronous failures
                // are reported through EncounteredError above.
                mediaPlayer.play()
            }.onFailure { error ->
                finish(false, error.message?.takeIf { it.isNotBlank() } ?: "The video could not be converted.")
            }
        }
    }

    fun cancel() {
        cancelRequested = true
        worker.post { finish(false, "Transcoding cancelled.") }
    }

    private fun finish(success: Boolean, message: String) {
        if (completed) return
        completed = true
        runCatching { player?.stop() }
        runCatching { player?.release() }
        runCatching { vlc?.release() }
        runCatching { sourceDescriptor?.close() }
        player = null
        vlc = null
        sourceDescriptor = null

        var finalSuccess = success && !cancelRequested
        var finalMessage = if (cancelRequested) "Transcoding cancelled." else message
        val outputFile = temporaryOutput
        val destination = destinationUri
        if (finalSuccess) {
            try {
                val completedFile = outputFile?.takeIf { it.isFile && it.length() > 0L }
                    ?: throw IllegalStateException("VLC did not produce a valid output file.")
                require(destination != null) { "No save location was selected." }
                val outputStream = appContext.contentResolver.openOutputStream(destination, "w")
                    ?: throw IllegalStateException("The selected save location is unavailable.")
                outputStream.use { stream ->
                    FileInputStream(completedFile).use { input -> input.copyTo(stream) }
                }
            } catch (error: Throwable) {
                finalSuccess = false
                finalMessage = error.message?.takeIf { it.isNotBlank() }
                    ?: "The converted file could not be saved."
            }
        }
        if (!finalSuccess && destination != null) {
            runCatching { appContext.contentResolver.delete(destination, null, null) }
        }
        runCatching { outputFile?.delete() }

        val resultSuccess = finalSuccess
        val resultMessage = finalMessage
        callback?.let { onFinished ->
            mainHandler.post { onFinished(resultSuccess, resultMessage) }
        }
        callback = null
        workerThread.quitSafely()
    }
}

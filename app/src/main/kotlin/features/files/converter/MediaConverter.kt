package com.amresalehin.emregallery.files.converter

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import com.amresalehin.emregallery.files.disktree.*

/**
 * Hardware-accelerated audio & video pipeline: zero-reencode MP4/AAC remuxing,
 * MediaCodec PCM WAV decoding, AAC-LC M4A transcoding, and video frame extraction.
 */
internal object MediaFileConverter {

    // -------------------------------------------------------------------------
    // 3. Hardware-Accelerated Audio & Video Pipeline
    // -------------------------------------------------------------------------

    internal fun convertMediaFile(source: File, srcExt: String, outDir: File, options: ConversionOptions): List<File> {
        val base = FileConverterFormatRegistry.baseNameWithoutExt(source)
        return when (options.targetFormat) {
            ConvertFormat.MP4_REMUX -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "mp4", options)
                remuxContainer(source, out, audioOnly = false)
                listOf(out)
            }
            ConvertFormat.M4A -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "m4a", options)
                // Try zero-reencode fast AAC remux first; fall back to hardware MediaCodec transcode
                val remuxed = runCatching { remuxContainer(source, out, audioOnly = true) }.isSuccess
                if (!remuxed || out.length() == 0L) {
                    out.delete()
                    transcodeAudioToAacM4a(source, out, options.audioBitrateKbps)
                }
                listOf(out)
            }
            ConvertFormat.WAV -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "wav", options)
                decodeAudioToWav(source, out)
                listOf(out)
            }
            ConvertFormat.VIDEO_FRAME_JPG, ConvertFormat.VIDEO_FRAME_PNG -> {
                val fmt = if (options.targetFormat == ConvertFormat.VIDEO_FRAME_PNG) {
                    Bitmap.CompressFormat.PNG
                } else {
                    Bitmap.CompressFormat.JPEG
                }
                val ext = options.targetFormat.extension
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(source.absolutePath)
                    val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(0L)
                        ?: throw IllegalStateException("Could not extract video frame")
                    try {
                        val out = FileConverterFormatRegistry.buildOutputFile(outDir, "${base}_frame", ext, options)
                        ImageFileConverter.writeBitmapCompressed(frame, out, fmt, options.quality)
                        listOf(out)
                    } finally {
                        frame.recycle()
                    }
                } finally {
                    runCatching { retriever.release() }
                }
            }
            else -> throw IllegalArgumentException("Unsupported media conversion: .$srcExt → ${options.targetFormat.label}")
        }
    }

    /**
     * Zero-reencode container remux / audio extraction via MediaExtractor + MediaMuxer.
     * Runs at raw storage I/O speed!
     */
    private fun remuxContainer(source: File, outFile: File, audioOnly: Boolean) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(source.absolutePath)
            val trackMap = LinkedHashMap<Int, Int>()
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val include = if (audioOnly) {
                    mime == MediaFormat.MIMETYPE_AUDIO_AAC
                } else {
                    mime.startsWith("video/") || mime.startsWith("audio/")
                }
                if (include) {
                    val dstTrack = muxer.addTrack(format)
                    trackMap[i] = dstTrack
                    extractor.selectTrack(i)
                }
            }
            if (trackMap.isEmpty()) {
                throw IllegalStateException(
                    if (audioOnly) "No direct AAC audio track to remux" else "No compatible video/audio tracks found"
                )
            }

            // Preserve rotation hint if present on video
            if (!audioOnly) {
                val retriever = MediaMetadataRetriever()
                runCatching {
                    retriever.setDataSource(source.absolutePath)
                    val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
                    if (rot != null) muxer.setOrientationHint(rot)
                }
                runCatching { retriever.release() }
            }

            muxer.start()
            val buffer = ByteBuffer.allocateDirect(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val srcTrack = extractor.sampleTrackIndex
                val dstTrack = trackMap[srcTrack]
                if (dstTrack != null) {
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = extractor.sampleTime
                    info.flags = extractor.sampleFlags
                    muxer.writeSampleData(dstTrack, buffer, info)
                }
                extractor.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Decodes any Android-supported audio/video track to 16-bit PCM WAV via hardware MediaCodec.
     */
    private fun decodeAudioToWav(source: File, outFile: File) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(source.absolutePath)
            var audioTrack = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    inputFormat = fmt
                    break
                }
            }
            if (audioTrack < 0 || inputFormat == null) {
                throw IllegalStateException("No audio track found in ${source.name}")
            }
            extractor.selectTrack(audioTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            val pcmTemp = File(outFile.parentFile, ".${outFile.name}.pcm.tmp")
            var totalPcmBytes = 0L
            try {
                BufferedOutputStream(FileOutputStream(pcmTemp), 64 * 1024).use { pcmOut ->
                    val info = MediaCodec.BufferInfo()
                    var inputDone = false
                    var outputDone = false
                    while (!outputDone) {
                        if (!inputDone) {
                            val inIdx = decoder.dequeueInputBuffer(10_000L)
                            if (inIdx >= 0) {
                                val inBuf = decoder.getInputBuffer(inIdx)!!
                                val read = extractor.readSampleData(inBuf, 0)
                                if (read < 0) {
                                    decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    decoder.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }
                        val outIdx = decoder.dequeueOutputBuffer(info, 10_000L)
                        when {
                            outIdx >= 0 -> {
                                if (info.size > 0) {
                                    val outBuf = decoder.getOutputBuffer(outIdx)!!
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    val chunk = ByteArray(info.size)
                                    outBuf.get(chunk)
                                    pcmOut.write(chunk)
                                    totalPcmBytes += chunk.size
                                }
                                decoder.releaseOutputBuffer(outIdx, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    outputDone = true
                                }
                            }
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val outFmt = decoder.outputFormat
                                if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                    sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                }
                                if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                    channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                }
                            }
                        }
                    }
                }
                writeWavWithHeader(pcmTemp, outFile, totalPcmBytes, sampleRate, channels)
            } finally {
                pcmTemp.delete()
            }
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    internal fun writeWavHeader(out: OutputStream, pcmDataBytes: Long, sampleRate: Int, channels: Int, bitsPerSample: Int = 16) {
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val dataSize = pcmDataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val riffSize = (36 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(riffSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1) // PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }
        out.write(header.array())
    }

    private fun writeWavWithHeader(pcmFile: File, wavFile: File, pcmBytes: Long, sampleRate: Int, channels: Int) {
        BufferedOutputStream(FileOutputStream(wavFile), 64 * 1024).use { out ->
            writeWavHeader(out, pcmBytes, sampleRate, channels)
            BufferedInputStream(FileInputStream(pcmFile), 64 * 1024).use { inp ->
                inp.copyTo(out, 64 * 1024)
            }
        }
    }

    /**
     * Hardware MediaCodec decode -> AAC-LC encode -> M4A muxer.
     */
    private fun transcodeAudioToAacM4a(source: File, outFile: File, bitrateKbps: Int) {
        val wavTemp = File(outFile.parentFile, ".${outFile.name}.wav.tmp")
        try {
            decodeAudioToWav(source, wavTemp)
            // Read WAV header parameters
            val header = ByteArray(44)
            FileInputStream(wavTemp).use { it.read(header) }
            val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val channels = bb.getShort(22).toInt().coerceIn(1, 2)
            val sampleRate = bb.getInt(24).coerceIn(8000, 96000)

            val encFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps.coerceIn(64, 320) * 1000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }

            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            var muxer: MediaMuxer? = null
            try {
                encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()
                muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                var muxerTrack = -1
                var muxerStarted = false

                val pcmStream = BufferedInputStream(FileInputStream(wavTemp), 64 * 1024)
                pcmStream.skip(44L)
                val readChunk = ByteArray(8192)
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var totalSamples = 0L
                val bytesPerFrame = channels * 2

                pcmStream.use { inp ->
                    while (!outputDone) {
                        if (!inputDone) {
                            val inIdx = encoder.dequeueInputBuffer(10_000L)
                            if (inIdx >= 0) {
                                val inBuf = encoder.getInputBuffer(inIdx)!!
                                inBuf.clear()
                                val maxRead = min(readChunk.size, inBuf.remaining())
                                val n = inp.read(readChunk, 0, maxRead)
                                if (n < 0) {
                                    encoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    inBuf.put(readChunk, 0, n)
                                    val ptsUs = (totalSamples * 1_000_000L) / sampleRate
                                    totalSamples += n / bytesPerFrame
                                    encoder.queueInputBuffer(inIdx, 0, n, ptsUs, 0)
                                }
                            }
                        }

                        val outIdx = encoder.dequeueOutputBuffer(info, 10_000L)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                muxerTrack = muxer.addTrack(encoder.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                            outIdx >= 0 -> {
                                val outBuf = encoder.getOutputBuffer(outIdx)!!
                                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && muxerStarted) {
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    muxer.writeSampleData(muxerTrack, outBuf, info)
                                }
                                encoder.releaseOutputBuffer(outIdx, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    outputDone = true
                                }
                            }
                        }
                    }
                }
                if (muxerStarted) muxer.stop()
            } finally {
                runCatching { encoder.stop() }
                runCatching { encoder.release() }
                runCatching { muxer?.release() }
            }
        } finally {
            wavTemp.delete()
        }
    }
}

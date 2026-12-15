package com.amresalehin.emregallery.asr

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Extracts mono 16 kHz float PCM audio from any local video or audio URI using
 * Android MediaExtractor + MediaCodec, and computes Whisper-compatible 80-bin
 * log-Mel spectrograms (N_FFT = 400, HOP_LENGTH = 160, 30s frames = 3000).
 */
object AudioPcmExtractor {
    const val TARGET_SAMPLE_RATE = 16_000
    const val WHISPER_N_FFT = 400
    const val WHISPER_HOP_LENGTH = 160
    const val WHISPER_N_MELS = 80
    const val WHISPER_CHUNK_SAMPLES = TARGET_SAMPLE_RATE * 30 // 480,000 samples (30s)
    const val WHISPER_FRAMES_PER_CHUNK = 3000

    private const val MAX_EXTRACT_DURATION_US = 10 * 60 * 1_000_000L // 10 min safety cap

    data class ExtractedAudio(
        val pcm16k: FloatArray,
        val durationMs: Long
    )

    fun extractMono16k(
        context: Context,
        mediaUri: Uri,
        maxDurationUs: Long = MAX_EXTRACT_DURATION_US
    ): ExtractedAudio? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, mediaUri, null)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) return null

            extractor.selectTrack(audioTrackIndex)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return null
            var sampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44100
            }
            var channelCount = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }

            val codec = MediaCodec.createDecoderByType(mime)
            val pcmBytes = ByteArrayOutputStream(256 * 1024)
            try {
                codec.configure(audioFormat, null, null, 0)
                codec.start()

                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false

                while (!sawOutputEos) {
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx) ?: continue
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            val sampleTime = extractor.sampleTime
                            if (sampleSize < 0 || sampleTime > maxDurationUs) {
                                codec.queueInputBuffer(
                                    inIdx,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                sawInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val newFmt = codec.outputFormat
                            if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channelCount = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                val chunk = ByteArray(bufferInfo.size)
                                outBuf.get(chunk)
                                pcmBytes.write(chunk)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutputEos = true
                            }
                        }
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }

            val raw = pcmBytes.toByteArray()
            if (raw.size < 2) return null
            val shortCount = raw.size / 2
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            val frameCount = shortCount / channelCount
            val mono = FloatArray(frameCount)
            for (f in 0 until frameCount) {
                var sum = 0f
                for (c in 0 until channelCount) {
                    sum += bb.short / 32768f
                }
                mono[f] = sum / channelCount
            }

            val resampled = if (sampleRate == TARGET_SAMPLE_RATE) {
                mono
            } else {
                resampleLinear(mono, sampleRate, TARGET_SAMPLE_RATE)
            }
            val durationMs = (resampled.size * 1000L) / TARGET_SAMPLE_RATE
            return ExtractedAudio(resampled, durationMs)
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun resampleLinear(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (input.isEmpty() || srcRate <= 0) return FloatArray(0)
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = max(1, (input.size / ratio).toInt())
        val out = FloatArray(outLen)
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt()
            val frac = (pos - idx).toFloat()
            val s0 = input[idx.coerceIn(0, input.lastIndex)]
            val s1 = input[(idx + 1).coerceIn(0, input.lastIndex)]
            out[i] = s0 + (s1 - s0) * frac
        }
        return out
    }

    /**
     * Computes a [WHISPER_N_MELS] x [WHISPER_FRAMES_PER_CHUNK] log-Mel spectrogram
     * flattened in row-major `[1, 80, 3000]` layout for Whisper ONNX encoder input.
     */
    fun computeLogMelSpectrogram(pcmChunk: FloatArray): FloatArray {
        val padded = FloatArray(WHISPER_CHUNK_SAMPLES)
        val copyLen = minOf(pcmChunk.size, WHISPER_CHUNK_SAMPLES)
        System.arraycopy(pcmChunk, 0, padded, 0, copyLen)

        val fftSize = 512 // next power of 2 >= WHISPER_N_FFT (400)
        val nFreqs = fftSize / 2 + 1
        val hann = FloatArray(WHISPER_N_FFT) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / WHISPER_N_FFT))).toFloat()
        }
        val melFilters = buildMelFilterbank(WHISPER_N_MELS, fftSize, TARGET_SAMPLE_RATE)
        val out = FloatArray(WHISPER_N_MELS * WHISPER_FRAMES_PER_CHUNK)
        val re = DoubleArray(fftSize)
        val im = DoubleArray(fftSize)
        val magSq = FloatArray(nFreqs)

        var maxVal = Float.NEGATIVE_INFINITY
        for (frame in 0 until WHISPER_FRAMES_PER_CHUNK) {
            val start = frame * WHISPER_HOP_LENGTH
            for (i in 0 until fftSize) {
                re[i] = if (i < WHISPER_N_FFT && start + i < padded.size) {
                    (padded[start + i] * hann[i]).toDouble()
                } else {
                    0.0
                }
                im[i] = 0.0
            }
            fftRadix2(re, im)
            for (k in 0 until nFreqs) {
                magSq[k] = (re[k] * re[k] + im[k] * im[k]).toFloat()
            }
            for (m in 0 until WHISPER_N_MELS) {
                var energy = 0f
                val filterRow = melFilters[m]
                for (k in 0 until nFreqs) {
                    energy += filterRow[k] * magSq[k]
                }
                val logSpec = log10(max(energy, 1e-10f))
                out[m * WHISPER_FRAMES_PER_CHUNK + frame] = logSpec
                if (logSpec > maxVal) maxVal = logSpec
            }
        }
        val floor = maxVal - 8.0f
        for (i in out.indices) {
            val clamped = max(out[i], floor)
            out[i] = (clamped + 4.0f) / 4.0f
        }
        return out
    }

    private fun buildMelFilterbank(nMels: Int, nFft: Int, sampleRate: Int): Array<FloatArray> {
        val nFreqs = nFft / 2 + 1
        fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
        fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

        val melMin = hzToMel(0.0)
        val melMax = hzToMel(sampleRate / 2.0)
        val melPoints = DoubleArray(nMels + 2) { i ->
            melMin + (melMax - melMin) * i / (nMels + 1)
        }
        val bins = IntArray(nMels + 2) { i ->
            ((nFft + 1) * melToHz(melPoints[i]) / sampleRate).toInt().coerceIn(0, nFreqs - 1)
        }
        return Array(nMels) { m ->
            val row = FloatArray(nFreqs)
            val left = bins[m]
            val center = bins[m + 1]
            val right = bins[m + 2]
            for (k in left until center) {
                if (center > left) row[k] = (k - left).toFloat() / (center - left)
            }
            for (k in center..right) {
                if (right > center) row[k] = (right - k).toFloat() / (right - center)
            }
            row
        }
    }

    private fun fftRadix2(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wLenRe = cos(angle)
            val wLenIm = sin(angle)
            var i = 0
            while (i < n) {
                var wRe = 1.0
                var wIm = 0.0
                for (k in 0 until len / 2) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + len / 2] * wRe - im[i + k + len / 2] * wIm
                    val vIm = re[i + k + len / 2] * wIm + im[i + k + len / 2] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + len / 2] = uRe - vRe
                    im[i + k + len / 2] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}

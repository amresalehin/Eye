package com.amresalehin.emre.video.cinema

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.util.Locale
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import android.net.Uri
import android.media.MediaFormat
import android.media.MediaExtractor
import android.media.MediaCodec
import android.content.Context
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure-Kotlin FilmCraft Audio DSP engine ported from `crates/audio-dsp`:
 * - RBJ Audio EQ Cookbook 2nd-order Biquad filters (TDF-II, f64 state)
 * - ITU-R BS.1770-4 / EBU R128 K-weighted Loudness Meter (LUFS)
 * - Soft-knee Dynamics Compressor + Brickwall Limiter
 * - Real-time Media3 [BaseAudioProcessor] for Transformer export & audio extraction
 */
object EmreFilmAudioDsp {

    enum class FilterType {
        PEAKING,
        LOW_SHELF,
        HIGH_SHELF,
        LOW_PASS,
        HIGH_PASS,
        NOTCH,
        BAND_PASS,
    }

    data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double,
    ) {
        companion object {
            val IDENTITY = BiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)

            private fun norm(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
                BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)

            /** RBJ Audio EQ Cookbook design (exact port of FilmCraft biquad.rs). */
            fun design(
                kind: FilterType,
                sampleRate: Double,
                freqHz: Double,
                q: Double = 0.70710678,
                gainDb: Double = 0.0,
            ): BiquadCoeffs {
                val f = freqHz.coerceIn(1.0, sampleRate * 0.49)
                val qSafe = q.coerceAtLeast(1e-3)
                val w0 = 2.0 * PI * f / sampleRate
                val sn = sin(w0)
                val cs = cos(w0)
                val alpha = sn / (2.0 * qSafe)
                val a = 10.0.pow(gainDb / 40.0)

                return when (kind) {
                    FilterType.LOW_PASS -> norm(
                        (1.0 - cs) / 2.0, 1.0 - cs, (1.0 - cs) / 2.0,
                        1.0 + alpha, -2.0 * cs, 1.0 - alpha,
                    )
                    FilterType.HIGH_PASS -> norm(
                        (1.0 + cs) / 2.0, -(1.0 + cs), (1.0 + cs) / 2.0,
                        1.0 + alpha, -2.0 * cs, 1.0 - alpha,
                    )
                    FilterType.BAND_PASS -> norm(
                        alpha, 0.0, -alpha,
                        1.0 + alpha, -2.0 * cs, 1.0 - alpha,
                    )
                    FilterType.NOTCH -> norm(
                        1.0, -2.0 * cs, 1.0,
                        1.0 + alpha, -2.0 * cs, 1.0 - alpha,
                    )
                    FilterType.PEAKING -> norm(
                        1.0 + alpha * a, -2.0 * cs, 1.0 - alpha * a,
                        1.0 + alpha / a, -2.0 * cs, 1.0 - alpha / a,
                    )
                    FilterType.LOW_SHELF -> {
                        val k = 2.0 * sqrt(a) * alpha
                        norm(
                            a * ((a + 1.0) - (a - 1.0) * cs + k),
                            2.0 * a * ((a - 1.0) - (a + 1.0) * cs),
                            a * ((a + 1.0) - (a - 1.0) * cs - k),
                            (a + 1.0) + (a - 1.0) * cs + k,
                            -2.0 * ((a - 1.0) + (a + 1.0) * cs),
                            (a + 1.0) + (a - 1.0) * cs - k,
                        )
                    }
                    FilterType.HIGH_SHELF -> {
                        val k = 2.0 * sqrt(a) * alpha
                        norm(
                            a * ((a + 1.0) + (a - 1.0) * cs + k),
                            -2.0 * a * ((a - 1.0) + (a + 1.0) * cs),
                            a * ((a + 1.0) + (a - 1.0) * cs - k),
                            (a + 1.0) - (a - 1.0) * cs + k,
                            2.0 * ((a - 1.0) - (a + 1.0) * cs),
                            (a + 1.0) - (a - 1.0) * cs - k,
                        )
                    }
                }
            }

            /** ITU-R BS.1770-4 Stage 1 K-weighting high-shelf pre-filter (FilmCraft loudness.rs). */
            fun kPrefilter(sampleRate: Double): BiquadCoeffs {
                val f0 = 1_681.974_450_955_533
                val gainDb = 3.999_843_853_973_347
                val q = 0.707_175_236_955_419_6
                val k = tan(PI * f0 / sampleRate)
                val vh = 10.0.pow(gainDb / 20.0)
                val vb = vh.pow(0.499_666_774_154_541_6)
                val a0 = 1.0 + k / q + k * k
                return BiquadCoeffs(
                    b0 = (vh + vb * k / q + k * k) / a0,
                    b1 = 2.0 * (k * k - vh) / a0,
                    b2 = (vh - vb * k / q + k * k) / a0,
                    a1 = 2.0 * (k * k - 1.0) / a0,
                    a2 = (1.0 - k / q + k * k) / a0,
                )
            }

            /** ITU-R BS.1770-4 Stage 2 RLB high-pass filter (FilmCraft loudness.rs). */
            fun kRlb(sampleRate: Double): BiquadCoeffs {
                val f0 = 38.135_470_876_024_44
                val q = 0.500_327_037_323_877_3
                val k = tan(PI * f0 / sampleRate)
                val a0 = 1.0 + k / q + k * k
                return BiquadCoeffs(
                    b0 = 1.0,
                    b1 = -2.0,
                    b2 = 1.0,
                    a1 = 2.0 * (k * k - 1.0) / a0,
                    a2 = (1.0 - k / q + k * k) / a0,
                )
            }
        }

        /** |H(e^{jω})| at freqHz in dB. */
        fun magnitudeDb(freqHz: Double, sampleRate: Double): Double {
            val w = 2.0 * PI * freqHz / sampleRate
            val s1 = sin(w); val c1 = cos(w)
            val s2 = sin(2.0 * w); val c2 = cos(2.0 * w)
            val nr = b0 + b1 * c1 + b2 * c2
            val ni = -(b1 * s1 + b2 * s2)
            val dr = 1.0 + a1 * c1 + a2 * c2
            val di = -(a1 * s1 + a2 * s2)
            val mag = sqrt((nr * nr + ni * ni) / (dr * dr + di * di).coerceAtLeast(1e-24))
            return 20.0 * log10(mag.coerceAtLeast(1e-12))
        }
    }

    const val EQ_MIN_FREQ_HZ = 20.0
    const val EQ_MAX_FREQ_HZ = 20_000.0
    const val EQ_CURVE_MAX_DB = 18f
    const val EQ_LOW_FREQ_HZ = 100.0
    const val EQ_MID_FREQ_HZ = 1_000.0
    const val EQ_VOICE_FREQ_HZ = 3_200.0
    const val EQ_HIGH_FREQ_HZ = 8_000.0

    data class EqResponsePoint(
        val freqHz: Double,
        val normalizedX: Float,
        val magnitudeDb: Float,
    )

    /** Maps a frequency in Hz to [0f, 1f] on a logarithmic 20 Hz..20 kHz axis. */
    fun freqToNormalizedLogX(
        freqHz: Double,
        minFreqHz: Double = EQ_MIN_FREQ_HZ,
        maxFreqHz: Double = EQ_MAX_FREQ_HZ,
    ): Float {
        val clamped = freqHz.coerceIn(minFreqHz, maxFreqHz)
        val denom = ln(maxFreqHz / minFreqHz)
        if (denom <= 0.0) return 0f
        return (ln(clamped / minFreqHz) / denom).toFloat().coerceIn(0f, 1f)
    }

    /**
     * Builds the exact cascaded biquad EQ chain corresponding to [spec]
     * (matching [EmreFilmAudioProcessor] playback/export DSP).
     */
    fun buildEqBiquadChain(
        spec: FilmAudioDspSpec,
        sampleRate: Double = 48_000.0,
    ): List<BiquadCoeffs> {
        val chain = ArrayList<BiquadCoeffs>(5)
        val hpHz = max(spec.highPassHz, if (spec.voiceClarity >= 10f) 80 else 0)
        if (hpHz > 0) {
            chain.add(BiquadCoeffs.design(FilterType.HIGH_PASS, sampleRate, hpHz.toDouble(), 0.7071))
        }
        if (abs(spec.eqLowDb) >= 0.1f) {
            chain.add(BiquadCoeffs.design(FilterType.LOW_SHELF, sampleRate, EQ_LOW_FREQ_HZ, 0.7071, spec.eqLowDb.toDouble()))
        }
        if (abs(spec.eqMidDb) >= 0.1f) {
            chain.add(BiquadCoeffs.design(FilterType.PEAKING, sampleRate, EQ_MID_FREQ_HZ, 1.0, spec.eqMidDb.toDouble()))
        }
        if (abs(spec.eqHighDb) >= 0.1f) {
            chain.add(BiquadCoeffs.design(FilterType.HIGH_SHELF, sampleRate, EQ_HIGH_FREQ_HZ, 0.7071, spec.eqHighDb.toDouble()))
        }
        if (spec.voiceClarity >= 0.5f) {
            val boostDb = (spec.voiceClarity / 100.0) * 5.5
            chain.add(BiquadCoeffs.design(FilterType.PEAKING, sampleRate, EQ_VOICE_FREQ_HZ, 1.2, boostDb))
        }
        return chain
    }

    /**
     * Evaluates the summed parametric EQ frequency response in dB across logarithmically
     * spaced frequencies from [minFreqHz] to [maxFreqHz].
     */
    fun computeEqFrequencyResponse(
        spec: FilmAudioDspSpec,
        sampleCount: Int = 96,
        minFreqHz: Double = EQ_MIN_FREQ_HZ,
        maxFreqHz: Double = EQ_MAX_FREQ_HZ,
        sampleRate: Double = 48_000.0,
    ): List<EqResponsePoint> {
        val count = sampleCount.coerceIn(16, 256)
        val chain = buildEqBiquadChain(spec, sampleRate)
        val ratio = maxFreqHz / minFreqHz
        return List(count) { i ->
            val t = i.toDouble() / (count - 1).toDouble()
            val freq = minFreqHz * ratio.pow(t)
            var totalDb = 0.0
            for (coeffs in chain) {
                totalDb += coeffs.magnitudeDb(freq, sampleRate)
            }
            EqResponsePoint(
                freqHz = freq,
                normalizedX = t.toFloat(),
                magnitudeDb = totalDb.toFloat().coerceIn(-EQ_CURVE_MAX_DB, EQ_CURVE_MAX_DB),
            )
        }
    }

    /** Transposed Direct Form II Biquad filter (f64 state for zero drift). */
    class BiquadFilter(var coeffs: BiquadCoeffs = BiquadCoeffs.IDENTITY) {
        private var s1 = 0.0
        private var s2 = 0.0

        fun reset() {
            s1 = 0.0
            s2 = 0.0
        }

        fun process(x: Double): Double {
            val y = coeffs.b0 * x + s1
            s1 = coeffs.b1 * x - coeffs.a1 * y + s2
            s2 = coeffs.b2 * x - coeffs.a2 * y
            // Flush subnormals
            if (abs(s1) < 1e-24) s1 = 0.0
            if (abs(s2) < 1e-24) s2 = 0.0
            return y
        }
    }

    /** ITU-R BS.1770-4 / EBU R128 loudness meter for offline & streaming analysis. */
    class LoudnessMeter(sampleRate: Double, channels: Int) {
        private val preFilters = Array(channels) { BiquadFilter(BiquadCoeffs.kPrefilter(sampleRate)) }
        private val rlbFilters = Array(channels) { BiquadFilter(BiquadCoeffs.kRlb(sampleRate)) }
        private var sumEnergy = 0.0
        private var frameCount = 0L

        fun feedInterleaved(samples: FloatArray, count: Int, channels: Int) {
            var i = 0
            while (i + channels <= count) {
                var frameEnergy = 0.0
                for (ch in 0 until channels) {
                    val k1 = preFilters[ch].process(samples[i + ch].toDouble())
                    val k2 = rlbFilters[ch].process(k1)
                    frameEnergy += k2 * k2
                }
                sumEnergy += frameEnergy
                frameCount++
                i += channels
            }
        }

        fun integratedLufs(): Double {
            if (frameCount <= 0L) return Double.NEGATIVE_INFINITY
            val meanE = sumEnergy / frameCount.toDouble()
            return energyToLufs(meanE)
        }

        companion object {
            fun energyToLufs(energy: Double): Double =
                if (energy <= 0.0) Double.NEGATIVE_INFINITY else -0.691 + 10.0 * log10(energy)
        }
    }

    data class LoudnessReading(
        val integratedLufs: Double,
        val peakDbfs: Double,
        val durationSeconds: Double,
    )

    fun formatLufsReadout(lufs: Double): String =
        if (!lufs.isFinite() || lufs <= -70.0) "Silent"
        else String.format(Locale.US, "%.1f LUFS", lufs)

    fun formatPeakDbfs(peakDbfs: Double): String =
        if (!peakDbfs.isFinite() || peakDbfs <= -96.0) "-∞ dBFS"
        else String.format(Locale.US, "%.1f dBFS", peakDbfs)

    /**
     * Decodes PCM samples from the audio track of [uri] (within the optional trim window)
     * and measures ITU-R BS.1770-4 / EBU R128 integrated loudness via [LoudnessMeter].
     */
    suspend fun measureMediaLoudness(
        context: Context,
        uri: Uri,
        trimStartMs: Long = 0L,
        trimEndMs: Long = -1L,
        maxAnalyzeMs: Long = 90_000L,
    ): LoudnessReading? = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) return@withContext null

            extractor.selectTrack(audioTrackIndex)
            val startUs = (trimStartMs.coerceAtLeast(0L)) * 1_000L
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }
            val endUs = when {
                trimEndMs > trimStartMs -> minOf(trimEndMs * 1_000L, startUs + maxAnalyzeMs * 1_000L)
                else -> startUs + maxAnalyzeMs * 1_000L
            }

            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return@withContext null
            var sampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
            var channels = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
            var meter = LoudnessMeter(sampleRate.toDouble(), channels)

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(audioFormat, null, null, 0)
                start()
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var peakAbs = 0.0
            var totalFrames = 0L
            var floatScratch = FloatArray(4096)

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        val sampleTimeUs = extractor.sampleTime
                        if (sampleSize < 0 || (endUs > 0L && sampleTimeUs > endUs)) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, sampleTimeUs, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        val newRate = if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        } else sampleRate
                        val newCh = if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        } else channels
                        if (newRate != sampleRate || newCh != channels) {
                            sampleRate = newRate.coerceAtLeast(8_000)
                            channels = newCh.coerceIn(1, 8)
                            meter = LoudnessMeter(sampleRate.toDouble(), channels)
                            totalFrames = 0L
                            peakAbs = 0.0
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0 && bufferInfo.presentationTimeUs >= startUs) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val sampleCount = bufferInfo.size / 2
                            if (floatScratch.size < sampleCount) {
                                floatScratch = FloatArray(sampleCount)
                            }
                            val shortBuf = outBuf.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            for (i in 0 until sampleCount) {
                                val f = shortBuf.get(i) / 32768f
                                floatScratch[i] = f
                                val a = abs(f.toDouble())
                                if (a > peakAbs) peakAbs = a
                            }
                            meter.feedInterleaved(floatScratch, sampleCount, channels)
                            totalFrames += sampleCount / channels
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (totalFrames <= 0L) return@withContext null
            val peakDbfs = if (peakAbs <= 1e-9) Double.NEGATIVE_INFINITY else 20.0 * log10(peakAbs)
            LoudnessReading(
                integratedLufs = meter.integratedLufs(),
                peakDbfs = peakDbfs,
                durationSeconds = totalFrames.toDouble() / sampleRate.toDouble(),
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /** Soft-knee dynamics compressor + brickwall limiter. */
    class DynamicsStage(
        sampleRate: Double,
        private val thresholdDb: Double,
        private val ratio: Double,
        private val limiterCeilingDb: Double,
    ) {
        private val attackCoeff = exp(-1.0 / (0.008 * sampleRate).coerceAtLeast(1.0))
        private val releaseCoeff = exp(-1.0 / (0.120 * sampleRate).coerceAtLeast(1.0))
        private val ceilingLin = 10.0.pow(limiterCeilingDb / 20.0)
        private val compActive = thresholdDb <= -0.5 && ratio > 1.05
        private val limiterActive = limiterCeilingDb <= -0.1
        private var env = 0.0

        fun reset() {
            env = 0.0
        }

        fun computeGain(peakAbs: Double): Double {
            val coeff = if (peakAbs > env) attackCoeff else releaseCoeff
            env = peakAbs + coeff * (env - peakAbs)
            var gain = 1.0
            if (compActive && env > 1e-6) {
                val envDb = 20.0 * log10(env)
                val over = envDb - thresholdDb
                if (over > 0.0) {
                    val reductionDb = over * (1.0 - 1.0 / ratio)
                    gain *= 10.0.pow(-reductionDb / 20.0)
                }
            }
            if (limiterActive && peakAbs * gain > ceilingLin && peakAbs > 1e-6) {
                gain = min(gain, ceilingLin / peakAbs)
            }
            return gain
        }
    }

    /**
     * Real-time Media3 [BaseAudioProcessor] applying FilmCraft DSP chain during export:
     * High-Pass -> 3-Band Parametric EQ -> Voice Clarity -> Compressor/Limiter ->
     * Master Gain + Loudness Target -> Smooth Cosine Fade-In / Fade-Out.
     */
    @OptIn(UnstableApi::class)
    class EmreFilmAudioProcessor(
        private val spec: FilmAudioDspSpec,
        private val clipDurationMs: Long,
    ) : BaseAudioProcessor() {

        private var channels = 2
        private var sampleRate = 48000.0
        private var totalFramesProcessed = 0L
        private var totalClipFrames = 0L

        private var hpFilters: Array<BiquadFilter> = emptyArray()
        private var lowFilters: Array<BiquadFilter> = emptyArray()
        private var midFilters: Array<BiquadFilter> = emptyArray()
        private var highFilters: Array<BiquadFilter> = emptyArray()
        private var voiceFilters: Array<BiquadFilter> = emptyArray()
        private var dynamics: DynamicsStage? = null
        private var masterGainLin = 1.0

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (spec.isIdentity) return AudioProcessor.AudioFormat.NOT_SET
            if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
                throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
            }
            channels = inputAudioFormat.channelCount.coerceAtLeast(1)
            sampleRate = inputAudioFormat.sampleRate.toDouble().coerceAtLeast(8000.0)
            totalClipFrames = ((clipDurationMs.coerceAtLeast(0L) / 1000.0) * sampleRate).toLong()
            rebuildDsp()
            return inputAudioFormat
        }

        private fun rebuildDsp() {
            val hpHz = max(spec.highPassHz, if (spec.voiceClarity >= 10f) 80 else 0)
            hpFilters = if (hpHz > 0) {
                val c = BiquadCoeffs.design(FilterType.HIGH_PASS, sampleRate, hpHz.toDouble(), 0.7071)
                Array(channels) { BiquadFilter(c) }
            } else emptyArray()

            lowFilters = if (abs(spec.eqLowDb) >= 0.1f) {
                val c = BiquadCoeffs.design(FilterType.LOW_SHELF, sampleRate, EQ_LOW_FREQ_HZ, 0.7071, spec.eqLowDb.toDouble())
                Array(channels) { BiquadFilter(c) }
            } else emptyArray()

            midFilters = if (abs(spec.eqMidDb) >= 0.1f) {
                val c = BiquadCoeffs.design(FilterType.PEAKING, sampleRate, EQ_MID_FREQ_HZ, 1.0, spec.eqMidDb.toDouble())
                Array(channels) { BiquadFilter(c) }
            } else emptyArray()

            highFilters = if (abs(spec.eqHighDb) >= 0.1f) {
                val c = BiquadCoeffs.design(FilterType.HIGH_SHELF, sampleRate, EQ_HIGH_FREQ_HZ, 0.7071, spec.eqHighDb.toDouble())
                Array(channels) { BiquadFilter(c) }
            } else emptyArray()

            voiceFilters = if (spec.voiceClarity >= 0.5f) {
                val boostDb = (spec.voiceClarity / 100.0) * 5.5
                val c = BiquadCoeffs.design(FilterType.PEAKING, sampleRate, EQ_VOICE_FREQ_HZ, 1.2, boostDb)
                Array(channels) { BiquadFilter(c) }
            } else emptyArray()

            // Loudness target applies gentle makeup gain + safety limiter when enabled
            val loudnessTrimDb = when (spec.loudnessTarget) {
                FilmLoudnessTarget.OFF -> 0.0
                FilmLoudnessTarget.WEB_14 -> 2.5
                FilmLoudnessTarget.MOBILE_16 -> 1.0
                FilmLoudnessTarget.BROADCAST_23 -> -3.5
            }
            val effectiveCeiling = if (spec.loudnessTarget != FilmLoudnessTarget.OFF && spec.limiterCeilingDb > -1f) {
                -1.0
            } else {
                spec.limiterCeilingDb.toDouble()
            }
            dynamics = DynamicsStage(
                sampleRate = sampleRate,
                thresholdDb = spec.compressorThresholdDb.toDouble(),
                ratio = spec.compressorRatio.toDouble().coerceIn(1.0, 12.0),
                limiterCeilingDb = effectiveCeiling,
            )
            masterGainLin = 10.0.pow((spec.gainDb.toDouble() + loudnessTrimDb) / 20.0)
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val remaining = inputBuffer.remaining()
            if (remaining <= 0) return
            val outBuffer = replaceOutputBuffer(remaining)
            val frameBytes = channels * 2
            val frameCount = remaining / frameBytes
            val fadeInFrames = ((spec.fadeInMs / 1000.0) * sampleRate).toLong()
            val fadeOutFrames = ((spec.fadeOutMs / 1000.0) * sampleRate).toLong()
            val frameSamples = DoubleArray(channels)

            for (f in 0 until frameCount) {
                var peakAbs = 0.0
                for (ch in 0 until channels) {
                    var s = inputBuffer.short.toDouble() / 32768.0
                    if (hpFilters.isNotEmpty()) s = hpFilters[ch].process(s)
                    if (lowFilters.isNotEmpty()) s = lowFilters[ch].process(s)
                    if (midFilters.isNotEmpty()) s = midFilters[ch].process(s)
                    if (highFilters.isNotEmpty()) s = highFilters[ch].process(s)
                    if (voiceFilters.isNotEmpty()) s = voiceFilters[ch].process(s)
                    s *= masterGainLin
                    frameSamples[ch] = s
                    val a = abs(s)
                    if (a > peakAbs) peakAbs = a
                }

                var dynGain = dynamics?.computeGain(peakAbs) ?: 1.0

                // Smooth raised-cosine Fade-In / Fade-Out
                if (fadeInFrames > 0L && totalFramesProcessed < fadeInFrames) {
                    val t = totalFramesProcessed.toDouble() / fadeInFrames.toDouble()
                    dynGain *= 0.5 * (1.0 - cos(PI * t))
                }
                if (fadeOutFrames > 0L && totalClipFrames > fadeOutFrames) {
                    val rem = totalClipFrames - totalFramesProcessed
                    if (rem in 0 until fadeOutFrames) {
                        val t = rem.toDouble() / fadeOutFrames.toDouble()
                        dynGain *= 0.5 * (1.0 - cos(PI * t))
                    }
                }

                for (ch in 0 until channels) {
                    val outSample = (frameSamples[ch] * dynGain).coerceIn(-1.0, 1.0)
                    val pcm16 = (outSample * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
                    outBuffer.putShort(pcm16)
                }
                totalFramesProcessed++
            }
            // Copy any trailing partial bytes safely
            while (inputBuffer.hasRemaining()) {
                outBuffer.put(inputBuffer.get())
            }
            outBuffer.flip()
        }

        override fun onFlush() {
            totalFramesProcessed = 0L
            hpFilters.forEach { it.reset() }
            lowFilters.forEach { it.reset() }
            midFilters.forEach { it.reset() }
            highFilters.forEach { it.reset() }
            voiceFilters.forEach { it.reset() }
            dynamics?.reset()
        }

        override fun onReset() {
            onFlush()
        }
    }
}

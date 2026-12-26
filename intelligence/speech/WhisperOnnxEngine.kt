package com.amresalehin.emregallery.intelligence.speech

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure-Kotlin on-device **Multilingual Whisper ONNX** engine (99+ languages) powered by
 * the app's bundled ONNX Runtime (`com.microsoft.onnxruntime:onnxruntime-android`) and
 * Android's built-in `MediaExtractor` + `MediaCodec` audio/video decoder.
 *
 * Zero extra native libraries required:
 * - Decodes MP3, M4A, AAC, WAV, OGG, FLAC, OPUS, and MP4/MKV/WEBM audio tracks to 16 kHz mono PCM
 * - Computes Whisper's exact 80-bin Slaney Log-Mel Spectrogram (`[1, 80, 3000]`) via radix-2 FFT
 * - Runs quantized `encoder_model_quantized.onnx` + greedy `decoder_model_quantized.onnx`
 * - Decodes GPT-2 byte-level BPE tokens to full UTF-8 multilingual text
 */
object WhisperOnnxEngine {

    const val SAMPLE_RATE = 16_000
    private const val N_FFT = 400
    private const val FFT_SIZE = 512
    private const val HOP_LENGTH = 160
    private const val N_MELS = 80
    private const val N_FRAMES = 3000
    private const val CHUNK_SAMPLES = SAMPLE_RATE * 30
    private const val STRIDE_SAMPLES = SAMPLE_RATE * 28
    private const val MAX_DECODE_TOKENS = 448

    private const val ENCODER_FILE = "encoder_model_quantized.onnx"
    private const val DECODER_FILE = "decoder_model_merged_quantized.onnx"
    private const val LEGACY_DECODER_FILE = "decoder_model_quantized.onnx"
    private const val TOKENIZER_FILE = "tokenizer.json"

    private const val TOKEN_SOT = 50258
    private const val TOKEN_TRANSCRIBE = 50359
    private const val TOKEN_NOTIMESTAMPS = 50363
    private const val TOKEN_TIMESTAMP_BEGIN = 50364
    private const val TOKEN_EOT = 50257

    private val sessionLock = Any()
    @Volatile private var loadedTierId: String? = null
    @Volatile private var encoderSession: OrtSession? = null
    @Volatile private var decoderSession: OrtSession? = null
    @Volatile private var loadedVocab: WhisperVocab? = null

    private data class WhisperVocab(
        val idToToken: Array<String?>,
        val specialTokens: Map<String, Int>,
        val eotId: Int,
        val sotId: Int,
        val transcribeId: Int,
        val noTimestampsId: Int,
        val timestampBeginId: Int
    )

    fun getModelDir(context: Context, tier: WhisperModelTier): File =
        File(context.applicationContext.filesDir, tier.subdir)

    private fun resolveDecoderFile(dir: File): File? {
        val merged = File(dir, DECODER_FILE)
        if (merged.exists() && merged.length() > 0L) return merged
        val legacy = File(dir, LEGACY_DECODER_FILE)
        return if (legacy.exists() && legacy.length() > 0L) legacy else null
    }

    fun isInstalled(context: Context, tier: WhisperModelTier = SpeechToTextSettings.current(context).whisperTier): Boolean {
        val dir = getModelDir(context, tier)
        val enc = File(dir, tier.encoderFileName)
        val dec = if (tier.architecture == SpeechModelArchitecture.WHISPER_ONNX) {
            resolveDecoderFile(dir)
        } else {
            File(dir, tier.decoderFileName).takeIf { it.exists() && it.length() > 0L }
        }
        val tok = File(dir, tier.tokenizerFileName)
        val extraOk = if (tier.extraModelFileName != null && tier.minExtraBytes > 0L) {
            val extra = File(dir, tier.extraModelFileName)
            extra.exists() && extra.length() >= tier.minExtraBytes
        } else {
            true
        }
        return enc.exists() && enc.length() >= tier.minEncoderBytes &&
            dec != null && dec.length() >= tier.minDecoderBytes &&
            tok.exists() && tok.length() >= tier.minTokenizerBytes &&
            extraOk
    }

    fun anyTierInstalled(context: Context): WhisperModelTier? =
        WhisperModelTier.entries.firstOrNull { isInstalled(context, it) }

    fun deleteModel(context: Context, tier: WhisperModelTier): Boolean {
        close()
        return runCatching { getModelDir(context, tier).deleteRecursively() }.getOrDefault(false)
    }

    fun close() {
        synchronized(sessionLock) {
            runCatching { encoderSession?.close() }
            runCatching { decoderSession?.close() }
            encoderSession = null
            decoderSession = null
            loadedVocab = null
            loadedTierId = null
        }
        NemoOnnxAsrEngine.close()
    }

    suspend fun downloadModel(
        context: Context,
        tier: WhisperModelTier,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = getModelDir(context, tier)
            if (!dir.exists()) dir.mkdirs()

            val artifacts = buildList {
                add(Triple(tier.encoderFileName, tier.encoderUrl, tier.minEncoderBytes))
                add(Triple(tier.decoderFileName, tier.decoderUrl, tier.minDecoderBytes))
                add(Triple(tier.tokenizerFileName, tier.tokenizerUrl, tier.minTokenizerBytes))
                if (tier.extraModelFileName != null && tier.extraModelUrl != null) {
                    add(Triple(tier.extraModelFileName, tier.extraModelUrl, tier.minExtraBytes))
                }
            }
            var downloadedBefore = 0L
            val estimatedTotal = tier.minEncoderBytes + tier.minDecoderBytes + tier.minExtraBytes + tier.minTokenizerBytes

            for ((name, urlStr, minBytes) in artifacts) {
                currentCoroutineContext().ensureActive()
                val target = File(dir, name)
                if (target.exists() && target.length() >= minBytes) {
                    downloadedBefore += target.length()
                    onProgress(downloadedBefore, max(estimatedTotal, downloadedBefore))
                    continue
                }
                val tmp = File(dir, "$name.part")
                if (tmp.exists()) tmp.delete()
                try {
                    downloadArtifact(urlStr, tmp) { fileDl, _ ->
                        onProgress(downloadedBefore + fileDl, max(estimatedTotal, downloadedBefore + fileDl))
                    }
                } catch (t: Throwable) {
                    runCatching { tmp.delete() }
                    throw t
                }
                val actualBytes = tmp.length()
                if (actualBytes < minBytes) {
                    tmp.delete()
                    error("Downloaded $name is incomplete ($actualBytes bytes)")
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                downloadedBefore += target.length()
            }
            onProgress(downloadedBefore, downloadedBefore)
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
    }

    private suspend fun downloadArtifact(
        urlStr: String,
        dest: File,
        onBytes: (Long, Long) -> Unit
    ) {
        var currentUrl = urlStr
        var redirects = 0
        while (redirects < 6) {
            currentCoroutineContext().ensureActive()
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "EmreGallery-Android")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: error("Redirect missing Location")
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) error("HTTP $code downloading speech model")
                val total = conn.contentLengthLong.coerceAtLeast(0L)
                var copied = 0L
                BufferedInputStream(conn.inputStream, 65_536).use { input ->
                    FileOutputStream(dest).use { output ->
                        val buf = ByteArray(65_536)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            copied += n
                            onBytes(copied, total)
                        }
                    }
                }
                if (total > 0L && copied < total) {
                    error("Incomplete download ($copied / $total bytes)")
                }
                return
            } finally {
                conn.disconnect()
            }
        }
        error("Too many redirects downloading speech model")
    }

    /**
     * Transcribes 16 kHz mono float PCM (`[-1f, 1f]`) using the installed Whisper ONNX model.
     * Automatically chunks long recordings into 30-second windows with `[MM:SS]` markers.
     */
    fun transcribePcm16k(
        context: Context,
        pcm16k: FloatArray,
        language: SpeechLanguage = SpeechLanguage.AUTO,
        tier: WhisperModelTier = SpeechToTextSettings.current(context).whisperTier,
        includeTimestamps: Boolean = false,
        baseOffsetSeconds: Int = 0
    ): String {
        if (pcm16k.isEmpty()) return ""
        val activeTier = if (isInstalled(context, tier)) tier else anyTierInstalled(context) ?: return ""
        when (activeTier.architecture) {
            SpeechModelArchitecture.NEMOTRON_RNNT_ONNX -> {
                return NemoOnnxAsrEngine.transcribeNemotron(
                    context = context,
                    pcm16k = pcm16k,
                    language = language,
                    tier = activeTier,
                    includeTimestamps = includeTimestamps,
                    baseOffsetSeconds = baseOffsetSeconds
                )
            }
            SpeechModelArchitecture.CANARY_AED_ONNX -> {
                return NemoOnnxAsrEngine.transcribeIndicCanary(
                    context = context,
                    pcm16k = pcm16k,
                    language = language,
                    tier = activeTier,
                    includeTimestamps = includeTimestamps,
                    baseOffsetSeconds = baseOffsetSeconds
                )
            }
            SpeechModelArchitecture.WHISPER_ONNX -> Unit
        }
        val nMels = activeTier.melBins

        return synchronized(sessionLock) {
            val (enc, dec, vocab) = ensureLoadedLocked(context, activeTier) ?: return@synchronized ""
            val env = OrtEnvironment.getEnvironment()
            val out = StringBuilder()
            val totalSamples = pcm16k.size
            // Adaptive noise-floor estimation (15th-percentile 20 ms frame RMS) so steady fans/AC don't fool VAD
            val adaptiveFloor = estimateNoiseFloor(pcm16k)
            val vadThreshold = max(0.004f, adaptiveFloor * 1.85f).coerceAtMost(0.035f)
            var offset = 0
            var prevChunkTail = ""
            while (offset < totalSamples) {
                val remaining = totalSamples - offset
                if (remaining < SAMPLE_RATE / 4 && offset > 0) break
                // Pause-aware chunking: for windows > 30s, find the quietest 200 ms valley in [20s..30s]
                // so we split on natural speech pauses rather than mid-word.
                val len = if (remaining > CHUNK_SAMPLES) {
                    findQuietSplitLength(pcm16k, offset, remaining)
                } else {
                    remaining
                }
                val chunkRms = computeRms(pcm16k, offset, len)
                val peakFrameRms = computePeakFrameRms(pcm16k, offset, len)
                if (chunkRms >= vadThreshold || peakFrameRms >= vadThreshold * 1.6f) {
                    val slice = FloatArray(CHUNK_SAMPLES)
                    System.arraycopy(pcm16k, offset, slice, 0, len)
                    val mel = computeLogMelSpectrogram(slice, activeSamples = len, nMels = nMels)
                    val chunkOffsetSec = baseOffsetSeconds + (offset / SAMPLE_RATE)
                    val rawChunk = runChunkInference(
                        env = env,
                        enc = enc,
                        dec = dec,
                        vocab = vocab,
                        mel = mel,
                        nMels = nMels,
                        language = language,
                        includeTimestamps = includeTimestamps,
                        chunkOffsetSeconds = chunkOffsetSec
                    ).trim()
                    val cleaned = if (isLikelyHallucination(rawChunk, chunkRms)) "" else rawChunk
                    val merged = if (prevChunkTail.isNotEmpty() && cleaned.isNotEmpty() && !includeTimestamps) {
                        stripOverlapPrefix(prevChunkTail, cleaned)
                    } else {
                        cleaned
                    }
                    if (merged.isNotBlank()) {
                        if (out.isNotEmpty()) out.append(if (includeTimestamps) "\n" else " ")
                        if (includeTimestamps && !merged.startsWith("[")) {
                            out.append(formatTimestampTag(chunkOffsetSec)).append(' ')
                        }
                        out.append(merged)
                        prevChunkTail = merged.takeLast(120)
                    }
                }
                if (offset + len >= totalSamples) break
                // Advance cleanly past pause split (or small 0.5s overlap if forced 30s split)
                offset += if (len < CHUNK_SAMPLES) len else (CHUNK_SAMPLES - SAMPLE_RATE / 2)
            }
            out.toString().trim()
        }
    }

    /**
     * Streams any audio/video file in bounded [windowSeconds] PCM windows (up to [maxDurationSeconds],
     * default 3 hours) so long lectures and meetings never hit OOM on mobile devices.
     */
    fun decodeMediaInWindows(
        file: File,
        windowSeconds: Int = 240,
        maxDurationSeconds: Int = 10_800,
        onWindow: (offsetSeconds: Int, pcm16k: FloatArray) -> Boolean
    ): Boolean {
        if (!file.exists() || !file.isFile) return false
        val safeWindowSec = windowSeconds.coerceIn(30, 600)
        val windowSamplesOut = SAMPLE_RATE * safeWindowSec
        val maxSamplesOut = SAMPLE_RATE.toLong() * maxDurationSeconds.coerceAtLeast(safeWindowSec)

        // Fast streaming path for standard 16-bit PCM WAV files
        if (file.extension.equals("wav", ignoreCase = true)) {
            if (tryStreamWavWindows(file, safeWindowSec, maxDurationSeconds, onWindow)) return true
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return runCatching {
            extractor.setDataSource(file.absolutePath)
            var audioTrack = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    inputFormat = fmt
                    break
                }
            }
            if (audioTrack < 0 || inputFormat == null) return false
            extractor.selectTrack(audioTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return false
            var srcSampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(inputFormat, null, null, 0)
                start()
            }
            val activeCodec = codec!!
            val info = MediaCodec.BufferInfo()
            val monoChunks = ArrayList<FloatArray>()
            var bufferedSrcFrames = 0
            var emittedOutSamples = 0L
            var sawInputEos = false
            var sawOutputEos = false
            var emittedAny = false

            fun flushWindow(force: Boolean): Boolean {
                val srcPerWindow = srcSampleRate * safeWindowSec
                if (!force && bufferedSrcFrames < srcPerWindow) return true
                if (bufferedSrcFrames <= 0) return true
                val combined = FloatArray(bufferedSrcFrames)
                var pos = 0
                for (c in monoChunks) {
                    val copyLen = min(c.size, combined.size - pos)
                    if (copyLen <= 0) break
                    System.arraycopy(c, 0, combined, pos, copyLen)
                    pos += copyLen
                }
                monoChunks.clear()
                bufferedSrcFrames = 0

                val remainingAllowed = (maxSamplesOut - emittedOutSamples).coerceAtMost(windowSamplesOut.toLong()).toInt()
                if (remainingAllowed <= 0) return false
                val pcm16k = if (srcSampleRate == SAMPLE_RATE) {
                    combined.copyOf(min(pos, remainingAllowed))
                } else {
                    resampleLinear(combined, pos, srcSampleRate, SAMPLE_RATE, remainingAllowed)
                }
                if (pcm16k.isEmpty()) return true
                val offsetSec = (emittedOutSamples / SAMPLE_RATE).toInt()
                emittedOutSamples += pcm16k.size
                emittedAny = true
                return onWindow(offsetSec, pcm16k)
            }

            while (!sawOutputEos && emittedOutSamples < maxSamplesOut) {
                if (!sawInputEos) {
                    val inIdx = activeCodec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = activeCodec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                activeCodec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                activeCodec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = activeCodec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = activeCodec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = activeCodec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val frames = shortBuf.remaining() / srcChannels
                            if (frames > 0) {
                                val mono = FloatArray(frames)
                                val invScale = 1f / (32768f * srcChannels)
                                for (f in 0 until frames) {
                                    var sum = 0f
                                    for (ch in 0 until srcChannels) {
                                        sum += shortBuf.get()
                                    }
                                    mono[f] = (sum * invScale).coerceIn(-1f, 1f)
                                }
                                monoChunks.add(mono)
                                bufferedSrcFrames += frames
                            }
                        }
                        activeCodec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                        if (bufferedSrcFrames >= srcSampleRate * safeWindowSec) {
                            if (!flushWindow(force = false)) break
                        }
                    }
                }
            }
            if (emittedOutSamples < maxSamplesOut && bufferedSrcFrames > 0) {
                flushWindow(force = true)
            }
            emittedAny
        }.getOrDefault(false).also {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun tryStreamWavWindows(
        file: File,
        windowSeconds: Int,
        maxDurationSeconds: Int,
        onWindow: (offsetSeconds: Int, pcm16k: FloatArray) -> Boolean
    ): Boolean = runCatching {
        FileInputStream(file).use { fis ->
            val hdr = ByteArray(12)
            if (fis.read(hdr) != 12) return false
            if (hdr[0] != 'R'.code.toByte() || hdr[1] != 'I'.code.toByte() ||
                hdr[2] != 'F'.code.toByte() || hdr[3] != 'F'.code.toByte()
            ) return false
            fun u16(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
            fun u32(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xFF) or
                ((b[o + 1].toInt() and 0xFF) shl 8) or
                ((b[o + 2].toInt() and 0xFF) shl 16) or
                ((b[o + 3].toInt() and 0xFF) shl 24)
            var audioFmt = 0
            var channels = 1
            var sampleRate = 0
            var bitsPerSample = 0
            var dataBytesRemaining = -1L
            val chunkHdr = ByteArray(8)
            while (fis.read(chunkHdr) == 8) {
                val id = String(chunkHdr, 0, 4, StandardCharsets.US_ASCII)
                val len = u32(chunkHdr, 4).toLong() and 0xFFFFFFFFL
                if (id == "fmt ") {
                    val fmtBuf = ByteArray(len.toInt().coerceAtLeast(16))
                    if (fis.read(fmtBuf, 0, len.toInt()) != len.toInt()) return false
                    audioFmt = u16(fmtBuf, 0)
                    channels = u16(fmtBuf, 2).coerceAtLeast(1)
                    sampleRate = u32(fmtBuf, 4)
                    bitsPerSample = u16(fmtBuf, 14)
                } else if (id == "data") {
                    dataBytesRemaining = len
                    break
                } else {
                    var toSkip = len
                    while (toSkip > 0L) {
                        val skipped = fis.skip(toSkip)
                        if (skipped <= 0L) break
                        toSkip -= skipped
                    }
                }
            }
            if (audioFmt != 1 || bitsPerSample != 16 || sampleRate <= 0 || dataBytesRemaining <= 0L) return false
            val frameBytes = 2 * channels
            val maxSrcFrames = sampleRate.toLong() * maxDurationSeconds
            val windowSrcFrames = sampleRate * windowSeconds
            val invScale = 1f / (32768f * channels)
            var totalReadFrames = 0L
            var emittedOutSamples = 0L
            var emittedAny = false
            val ioBuf = ByteArray(min(65_536, windowSrcFrames * frameBytes).coerceAtLeast(frameBytes))

            while (dataBytesRemaining > 0L && totalReadFrames < maxSrcFrames) {
                val wantFrames = min(
                    windowSrcFrames.toLong(),
                    min(dataBytesRemaining / frameBytes, maxSrcFrames - totalReadFrames)
                ).toInt()
                if (wantFrames <= 0) break
                val mono = FloatArray(wantFrames)
                var filled = 0
                while (filled < wantFrames) {
                    val bytesWanted = min(ioBuf.size, (wantFrames - filled) * frameBytes)
                    val aligned = (bytesWanted / frameBytes) * frameBytes
                    if (aligned <= 0) break
                    val n = fis.read(ioBuf, 0, aligned)
                    if (n <= 0) break
                    val gotFrames = n / frameBytes
                    var p = 0
                    for (f in 0 until gotFrames) {
                        var sum = 0f
                        for (c in 0 until channels) {
                            val sample = ((ioBuf[p].toInt() and 0xFF) or (ioBuf[p + 1].toInt() shl 8)).toShort()
                            sum += sample
                            p += 2
                        }
                        mono[filled + f] = (sum * invScale).coerceIn(-1f, 1f)
                    }
                    filled += gotFrames
                    dataBytesRemaining -= gotFrames.toLong() * frameBytes
                    totalReadFrames += gotFrames
                }
                if (filled <= 0) break
                val pcm16k = if (sampleRate == SAMPLE_RATE) {
                    if (filled == mono.size) mono else mono.copyOf(filled)
                } else {
                    resampleLinear(mono, filled, sampleRate, SAMPLE_RATE, SAMPLE_RATE * windowSeconds)
                }
                if (pcm16k.isNotEmpty()) {
                    val offsetSec = (emittedOutSamples / SAMPLE_RATE).toInt()
                    emittedOutSamples += pcm16k.size
                    emittedAny = true
                    if (!onWindow(offsetSec, pcm16k)) break
                }
            }
            emittedAny
        }
    }.getOrDefault(false)

    /**
     * Decodes any Android-supported audio or video file (MP3, M4A, AAC, WAV, OGG, FLAC, OPUS,
     * MP4, MKV, WEBM) to 16 kHz mono float PCM using Android's native `MediaExtractor` + `MediaCodec`.
     */
    fun decodeMediaToPcm16k(file: File, maxDurationSeconds: Int = 600): FloatArray {
        if (!file.exists() || !file.isFile) return FloatArray(0)
        // Fast path for standard 16-bit PCM WAV files
        if (file.extension.equals("wav", ignoreCase = true)) {
            val wav = tryDecodeWavFast(file, maxDurationSeconds)
            if (wav != null) return wav
        }
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return runCatching {
            extractor.setDataSource(file.absolutePath)
            var audioTrack = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    inputFormat = fmt
                    break
                }
            }
            if (audioTrack < 0 || inputFormat == null) return FloatArray(0)
            extractor.selectTrack(audioTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return FloatArray(0)
            var srcSampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(inputFormat, null, null, 0)
                start()
            }
            val activeCodec = codec!!
            val info = MediaCodec.BufferInfo()
            val maxSamplesOut = SAMPLE_RATE * maxDurationSeconds
            val monoChunks = ArrayList<FloatArray>()
            var totalSrcFrames = 0L
            val maxSrcFrames = srcSampleRate.toLong() * maxDurationSeconds
            var sawInputEos = false
            var sawOutputEos = false

            while (!sawOutputEos && totalSrcFrames < maxSrcFrames) {
                if (!sawInputEos) {
                    val inIdx = activeCodec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = activeCodec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                activeCodec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                activeCodec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = activeCodec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = activeCodec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = activeCodec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val totalShorts = shortBuf.remaining()
                            val frames = totalShorts / srcChannels
                            if (frames > 0) {
                                val mono = FloatArray(frames)
                                val invScale = 1f / (32768f * srcChannels)
                                for (f in 0 until frames) {
                                    var sum = 0f
                                    for (ch in 0 until srcChannels) {
                                        sum += shortBuf.get()
                                    }
                                    mono[f] = (sum * invScale).coerceIn(-1f, 1f)
                                }
                                monoChunks.add(mono)
                                totalSrcFrames += frames
                            }
                        }
                        activeCodec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                }
            }

            if (monoChunks.isEmpty()) return FloatArray(0)
            val combined = FloatArray(totalSrcFrames.toInt().coerceAtMost(srcSampleRate * maxDurationSeconds))
            var pos = 0
            for (c in monoChunks) {
                val copyLen = min(c.size, combined.size - pos)
                if (copyLen <= 0) break
                System.arraycopy(c, 0, combined, pos, copyLen)
                pos += copyLen
            }
            if (srcSampleRate == SAMPLE_RATE) {
                combined.copyOf(min(pos, maxSamplesOut))
            } else {
                resampleLinear(combined, pos, srcSampleRate, SAMPLE_RATE, maxSamplesOut)
            }
        }.getOrDefault(FloatArray(0)).also {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun tryDecodeWavFast(file: File, maxDurationSeconds: Int): FloatArray? = runCatching {
        val bytes = file.readBytes()
        if (bytes.size < 44) return null
        if (bytes[0] != 'R'.code.toByte() || bytes[1] != 'I'.code.toByte() ||
            bytes[2] != 'F'.code.toByte() || bytes[3] != 'F'.code.toByte()
        ) return null
        fun u16(o: Int): Int = (bytes[o].toInt() and 0xFF) or ((bytes[o + 1].toInt() and 0xFF) shl 8)
        fun u32(o: Int): Int = (bytes[o].toInt() and 0xFF) or
            ((bytes[o + 1].toInt() and 0xFF) shl 8) or
            ((bytes[o + 2].toInt() and 0xFF) shl 16) or
            ((bytes[o + 3].toInt() and 0xFF) shl 24)
        val audioFmt = u16(20)
        val channels = u16(22).coerceAtLeast(1)
        val sampleRate = u32(24)
        val bitsPerSample = u16(34)
        if (audioFmt != 1 || bitsPerSample != 16 || sampleRate <= 0) return null
        var off = 12
        while (off + 8 <= bytes.size) {
            val id = String(bytes, off, 4, StandardCharsets.US_ASCII)
            val chunkLen = u32(off + 4)
            off += 8
            if (id == "data") {
                val avail = min(chunkLen, bytes.size - off)
                val frames = avail / (2 * channels)
                val mono = FloatArray(frames)
                val invScale = 1f / (32768f * channels)
                var p = off
                for (i in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        val sample = ((bytes[p].toInt() and 0xFF) or (bytes[p + 1].toInt() shl 8)).toShort()
                        sum += sample
                        p += 2
                    }
                    mono[i] = (sum * invScale).coerceIn(-1f, 1f)
                }
                val maxOut = SAMPLE_RATE * maxDurationSeconds
                return if (sampleRate == SAMPLE_RATE) {
                    if (mono.size > maxOut) mono.copyOf(maxOut) else mono
                } else {
                    resampleLinear(mono, mono.size, sampleRate, SAMPLE_RATE, maxOut)
                }
            }
            off += chunkLen
        }
        null
    }.getOrNull()

    private fun resampleLinear(
        src: FloatArray,
        srcLen: Int,
        srcRate: Int,
        dstRate: Int,
        maxDstSamples: Int
    ): FloatArray {
        if (srcLen <= 1 || srcRate <= 0) return FloatArray(0)
        val outLen = ((srcLen.toLong() * dstRate) / srcRate).toInt().coerceIn(1, maxDstSamples)
        val out = FloatArray(outLen)
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val lastIdx = srcLen - 1
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt()
            if (idx >= lastIdx) {
                out[i] = src[lastIdx]
            } else {
                val frac = (pos - idx).toFloat()
                out[i] = src[idx] * (1f - frac) + src[idx + 1] * frac
            }
        }
        return out
    }

    private fun ensureLoadedLocked(
        context: Context,
        tier: WhisperModelTier
    ): Triple<OrtSession, OrtSession, WhisperVocab>? {
        if (loadedTierId == tier.id && encoderSession != null && decoderSession != null && loadedVocab != null) {
            return Triple(encoderSession!!, decoderSession!!, loadedVocab!!)
        }
        close()
        val dir = getModelDir(context, tier)
        val encFile = File(dir, ENCODER_FILE)
        val decFile = resolveDecoderFile(dir) ?: return null
        val tokFile = File(dir, TOKENIZER_FILE)
        if (!encFile.exists() || !tokFile.exists()) return null

        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(2)))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val enc = env.createSession(encFile.absolutePath, opts)
        val dec = env.createSession(decFile.absolutePath, opts)
        val vocab = loadWhisperVocab(tokFile)
        encoderSession = enc
        decoderSession = dec
        loadedVocab = vocab
        loadedTierId = tier.id
        return Triple(enc, dec, vocab)
    }

    private fun runChunkInference(
        env: OrtEnvironment,
        enc: OrtSession,
        dec: OrtSession,
        vocab: WhisperVocab,
        mel: FloatArray,
        nMels: Int,
        language: SpeechLanguage,
        includeTimestamps: Boolean,
        chunkOffsetSeconds: Int
    ): String {
        val encInputName = enc.inputNames.firstOrNull() ?: "input_features"
        val melTensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(mel),
            longArrayOf(1L, nMels.toLong(), N_FRAMES.toLong())
        )
        var encResult: OrtSession.Result? = null
        try {
            encResult = enc.run(mapOf(encInputName to melTensor))
            val hiddenTensor = encResult[0] as? OnnxTensor ?: return ""

            val decInputNames = dec.inputNames
            val idsName = decInputNames.firstOrNull { it.contains("input_ids") } ?: "input_ids"
            val hiddenName = decInputNames.firstOrNull { it.contains("encoder_hidden") } ?: "encoder_hidden_states"
            val useCacheName = decInputNames.firstOrNull { it == "use_cache_branch" }

            val prompt = ArrayList<Int>(4)
            prompt.add(vocab.sotId)
            val langTok = if (language.isoCode.isNotEmpty()) {
                vocab.specialTokens["<|${language.isoCode}|>"]
            } else {
                // Proper 1-step Whisper Auto-Language Detection over language token range
                detectLanguageToken(env, dec, idsName, hiddenName, useCacheName, hiddenTensor, vocab)
            }
            if (langTok != null) prompt.add(langTok)
            prompt.add(vocab.transcribeId)
            if (!includeTimestamps) {
                prompt.add(vocab.noTimestampsId)
            }

            if (useCacheName != null) {
                return runCachedDecoderLoop(
                    env = env,
                    dec = dec,
                    idsName = idsName,
                    hiddenName = hiddenName,
                    useCacheName = useCacheName,
                    hiddenTensor = hiddenTensor,
                    prompt = prompt,
                    vocab = vocab,
                    includeTimestamps = includeTimestamps,
                    chunkOffsetSeconds = chunkOffsetSeconds
                )
            }

            val generated = ArrayList<Int>(MAX_DECODE_TOKENS)
            val seq = ArrayList<Long>(prompt.size + MAX_DECODE_TOKENS)
            for (p in prompt) seq.add(p.toLong())
            var lastTimestampTok = vocab.timestampBeginId - 1

            for (step in 0 until MAX_DECODE_TOKENS) {
                val idsArr = LongArray(seq.size) { seq[it] }
                val idsTensor = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(idsArr),
                    longArrayOf(1L, idsArr.size.toLong())
                )
                try {
                    val inputs = HashMap<String, OnnxTensor>(2)
                    inputs[idsName] = idsTensor
                    inputs[hiddenName] = hiddenTensor
                    dec.run(inputs).use { decOut ->
                        val nextId = extractNextToken(
                            rawLogits = decOut[0].value,
                            vocab = vocab,
                            includeTimestamps = includeTimestamps,
                            generated = generated,
                            lastTimestampTok = lastTimestampTok
                        )
                        if (nextId < 0 || nextId == vocab.eotId) {
                            return formatDecodedSequence(generated, vocab, includeTimestamps, chunkOffsetSeconds)
                        }
                        if (nextId < vocab.eotId && isRepetitionLoop(generated, nextId)) {
                            return formatDecodedSequence(generated, vocab, includeTimestamps, chunkOffsetSeconds)
                        }
                        seq.add(nextId.toLong())
                        if (nextId >= vocab.timestampBeginId) {
                            lastTimestampTok = nextId
                            if (includeTimestamps) generated.add(nextId)
                        } else if (nextId < vocab.eotId) {
                            generated.add(nextId)
                        }
                    }
                } finally {
                    idsTensor.close()
                }
            }
            return formatDecodedSequence(generated, vocab, includeTimestamps, chunkOffsetSeconds)
        } catch (_: Throwable) {
            return ""
        } finally {
            runCatching { encResult?.close() }
            runCatching { melTensor.close() }
        }
    }

    /**
     * Selects the next token using Whisper's standard timestamp rules when [includeTimestamps] is
     * enabled: first token must be a timestamp, timestamps are strictly monotonic, and paired
     * open/close timestamps suppress invalid back-to-back loops.
     */
    @Suppress("UNCHECKED_CAST")
    private fun extractNextToken(
        rawLogits: Any?,
        vocab: WhisperVocab,
        includeTimestamps: Boolean,
        generated: List<Int>,
        lastTimestampTok: Int
    ): Int {
        val arr3d = rawLogits as? Array<Array<FloatArray>> ?: return -1
        if (arr3d.isEmpty() || arr3d[0].isEmpty()) return -1
        val lastStep = arr3d[0][arr3d[0].lastIndex]
        val tsBegin = vocab.timestampBeginId

        if (!includeTimestamps) {
            var bestIdx = -1
            var bestVal = Float.NEGATIVE_INFINITY
            for (i in lastStep.indices) {
                if (i >= tsBegin) break
                val v = lastStep[i]
                if (v > bestVal) {
                    bestVal = v
                    bestIdx = i
                }
            }
            return bestIdx
        }

        val lastWasTs = generated.isNotEmpty() && generated.last() >= tsBegin
        val penultimateWasTs = generated.size >= 2 && generated[generated.size - 2] >= tsBegin

        // Rule 1: Very first token of a timestamped chunk must be a timestamp (typically <|0.00|>)
        if (generated.isEmpty()) {
            var bestIdx = tsBegin
            var bestVal = Float.NEGATIVE_INFINITY
            val maxInitialTs = min(lastStep.lastIndex, tsBegin + 50) // within first 1.0s
            for (i in tsBegin..maxInitialTs) {
                if (lastStep[i] > bestVal) {
                    bestVal = lastStep[i]
                    bestIdx = i
                }
            }
            return bestIdx
        }

        var bestIdx = -1
        var bestVal = Float.NEGATIVE_INFINITY
        for (i in lastStep.indices) {
            // Suppress non-timestamp special tokens other than EOT
            if (i > vocab.eotId && i < tsBegin) continue
            val isTs = i >= tsBegin
            if (isTs) {
                // Monotonicity: never jump backward in time
                if (i < lastTimestampTok) continue
                // Never emit 3 consecutive timestamp tokens
                if (lastWasTs && penultimateWasTs) continue
                // Immediately after an opening timestamp, require text (or EOT) rather than closing at same time
                if (lastWasTs && i == lastTimestampTok) continue
            } else if (lastWasTs && penultimateWasTs && i == vocab.eotId) {
                // After a closed segment pair [start][text][end][nextStart], allow text
                continue
            }
            val v = lastStep[i]
            if (v > bestVal) {
                bestVal = v
                bestIdx = i
            }
        }
        return bestIdx
    }

    /**
     * Fast O(N) KV-cached decoding loop for `decoder_model_merged_quantized.onnx` (3x-5x faster).
     * Prefills the prompt once (`use_cache_branch = false`), then feeds 1 token per step with
     * cached decoder & encoder key/value tensors (`use_cache_branch = true`).
     */
    private fun runCachedDecoderLoop(
        env: OrtEnvironment,
        dec: OrtSession,
        idsName: String,
        hiddenName: String,
        useCacheName: String,
        hiddenTensor: OnnxTensor,
        prompt: List<Int>,
        vocab: WhisperVocab,
        includeTimestamps: Boolean,
        chunkOffsetSeconds: Int
    ): String {
        val generated = ArrayList<Int>(MAX_DECODE_TOKENS)
        val pastNames = dec.inputNames.filter { it.startsWith("past_key_values.") }
        val outputNames = dec.outputNames.toList()
        val emptyPast = createEmptyPastTensors(env, dec, pastNames)
        val falseBranch = OnnxTensor.createTensor(env, booleanArrayOf(false))
        val trueBranch = OnnxTensor.createTensor(env, booleanArrayOf(true))

        var prevResult: OrtSession.Result? = null
        var prefillResult: OrtSession.Result? = null
        var nextToken = -1
        var lastTimestampTok = vocab.timestampBeginId - 1

        try {
            // Step 0: Prefill prompt with use_cache_branch = false
            val promptArr = LongArray(prompt.size) { prompt[it].toLong() }
            val promptTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(promptArr), longArrayOf(1L, promptArr.size.toLong()))
            try {
                val inputs = HashMap<String, OnnxTensor>(pastNames.size + 3)
                inputs[idsName] = promptTensor
                inputs[hiddenName] = hiddenTensor
                inputs[useCacheName] = falseBranch
                for ((k, v) in emptyPast) inputs[k] = v
                prefillResult = dec.run(inputs)
                nextToken = extractNextToken(prefillResult[0].value, vocab, includeTimestamps, generated, lastTimestampTok)
            } finally {
                promptTensor.close()
            }

            if (nextToken < 0 || nextToken == vocab.eotId) {
                return formatDecodedSequence(generated, vocab, includeTimestamps, chunkOffsetSeconds)
            }
            if (nextToken >= vocab.timestampBeginId) {
                lastTimestampTok = nextToken
                if (includeTimestamps) generated.add(nextToken)
            } else if (nextToken < vocab.eotId) {
                generated.add(nextToken)
            }

            // Map present.* output indices to past_key_values.* input names
            val outIndexByPastName = HashMap<String, Int>(pastNames.size)
            for (idx in outputNames.indices) {
                val outName = outputNames[idx]
                if (outName.startsWith("present.")) {
                    val pastKey = "past_key_values." + outName.removePrefix("present.")
                    outIndexByPastName[pastKey] = idx
                }
            }

            // Steps 1..N: Single-token decode with KV-cache reuse
            for (step in 1 until MAX_DECODE_TOKENS) {
                val singleTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(nextToken.toLong())), longArrayOf(1L, 1L))
                val stepResult: OrtSession.Result
                try {
                    val inputs = HashMap<String, OnnxTensor>(pastNames.size + 3)
                    inputs[idsName] = singleTensor
                    inputs[hiddenName] = hiddenTensor
                    inputs[useCacheName] = trueBranch
                    val decSrc = prevResult ?: prefillResult!!
                    for (pName in pastNames) {
                        val outIdx = outIndexByPastName[pName]
                        val srcRes = if (pName.contains(".encoder.")) prefillResult!! else decSrc
                        val cached = if (outIdx != null) srcRes[outIdx] as? OnnxTensor else null
                        inputs[pName] = cached ?: emptyPast[pName]!!
                    }
                    stepResult = dec.run(inputs)
                } finally {
                    singleTensor.close()
                }
                val cand = extractNextToken(stepResult[0].value, vocab, includeTimestamps, generated, lastTimestampTok)
                runCatching { prevResult?.close() }
                prevResult = stepResult

                if (cand < 0 || cand == vocab.eotId) {
                    break
                }
                if (cand < vocab.eotId && isRepetitionLoop(generated, cand)) {
                    break
                }
                if (cand >= vocab.timestampBeginId) {
                    lastTimestampTok = cand
                    if (includeTimestamps) generated.add(cand)
                } else if (cand < vocab.eotId) {
                    generated.add(cand)
                }
                nextToken = cand
            }
            return formatDecodedSequence(generated, vocab, includeTimestamps, chunkOffsetSeconds)
        } finally {
            runCatching { prevResult?.close() }
            runCatching { prefillResult?.close() }
            runCatching { falseBranch.close() }
            runCatching { trueBranch.close() }
            for (t in emptyPast.values) runCatching { t.close() }
        }
    }

    private fun createEmptyPastTensors(
        env: OrtEnvironment,
        dec: OrtSession,
        pastNames: List<String>
    ): Map<String, OnnxTensor> {
        val map = HashMap<String, OnnxTensor>(pastNames.size)
        val inputInfo = dec.inputInfo
        for (name in pastNames) {
            val ti = inputInfo[name]?.info as? TensorInfo
            val rawShape = ti?.shape ?: longArrayOf(1L, 6L, 0L, 64L)
            val shape = LongArray(rawShape.size) { idx ->
                when {
                    idx == 0 -> 1L
                    idx == 2 -> 0L
                    rawShape[idx] > 0L -> rawShape[idx]
                    idx == 1 -> 6L
                    else -> 64L
                }
            }
            map[name] = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), shape)
        }
        return map
    }

    @Suppress("UNCHECKED_CAST")
    private fun detectLanguageToken(
        env: OrtEnvironment,
        dec: OrtSession,
        idsName: String,
        hiddenName: String,
        useCacheName: String?,
        hiddenTensor: OnnxTensor,
        vocab: WhisperVocab
    ): Int? {
        val sotArr = longArrayOf(vocab.sotId.toLong())
        val sotTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(sotArr), longArrayOf(1L, 1L))
        val pastNames = if (useCacheName != null) dec.inputNames.filter { it.startsWith("past_key_values.") } else emptyList()
        val emptyPast = if (useCacheName != null) createEmptyPastTensors(env, dec, pastNames) else emptyMap()
        val falseBranch = if (useCacheName != null) OnnxTensor.createTensor(env, booleanArrayOf(false)) else null
        return try {
            val inputs = HashMap<String, OnnxTensor>(pastNames.size + 3)
            inputs[idsName] = sotTensor
            inputs[hiddenName] = hiddenTensor
            if (useCacheName != null && falseBranch != null) {
                inputs[useCacheName] = falseBranch
                for ((k, v) in emptyPast) inputs[k] = v
            }
            dec.run(inputs).use { decOut ->
                val arr3d = decOut[0].value as? Array<Array<FloatArray>> ?: return@use null
                if (arr3d.isEmpty() || arr3d[0].isEmpty()) return@use null
                val logits = arr3d[0][0]
                val startId = (vocab.sotId + 1).coerceAtLeast(0)
                val endId = (vocab.transcribeId - 1).coerceAtMost(logits.lastIndex)
                var bestId = -1
                var bestVal = Float.NEGATIVE_INFINITY
                for (id in startId..endId) {
                    val v = logits[id]
                    if (v > bestVal) {
                        bestVal = v
                        bestId = id
                    }
                }
                if (bestId >= startId) bestId else vocab.specialTokens["<|en|>"]
            }
        } catch (_: Throwable) {
            vocab.specialTokens["<|en|>"]
        } finally {
            sotTensor.close()
            runCatching { falseBranch?.close() }
            for (t in emptyPast.values) runCatching { t.close() }
        }
    }

    private fun isRepetitionLoop(generated: List<Int>, nextId: Int): Boolean {
        val n = generated.size
        if (n >= 3 && generated[n - 1] == nextId && generated[n - 2] == nextId && generated[n - 3] == nextId) {
            return true
        }
        // Check repeating 2..5-token n-grams (3 consecutive occurrences)
        for (gram in 2..5) {
            if (n >= gram * 3 - 1) {
                var allMatch = true
                for (k in 0 until gram) {
                    val c0 = if (k == 0) nextId else generated[n - k]
                    val c1 = generated[n - gram - k]
                    val c2 = generated[n - 2 * gram - k]
                    if (c0 != c1 || c1 != c2) {
                        allMatch = false
                        break
                    }
                }
                if (allMatch) return true
            }
        }
        return false
    }

    private fun computeRms(pcm: FloatArray, offset: Int, len: Int): Float {
        if (len <= 0) return 0f
        var sumSq = 0.0
        val end = min(pcm.size, offset + len)
        for (i in offset until end) {
            val v = pcm[i].toDouble()
            sumSq += v * v
        }
        return kotlin.math.sqrt(sumSq / (end - offset).coerceAtLeast(1)).toFloat()
    }

    private fun estimateNoiseFloor(pcm: FloatArray): Float {
        val frameSize = SAMPLE_RATE / 50 // 20 ms
        val step = frameSize * 2 // sample every 40 ms for speed
        val count = pcm.size / step
        if (count < 8) return 0.003f
        val rmsList = FloatArray(count)
        for (i in 0 until count) {
            rmsList[i] = computeRms(pcm, i * step, frameSize)
        }
        rmsList.sort()
        return rmsList[(count * 0.15f).toInt().coerceIn(0, count - 1)]
    }

    private fun computePeakFrameRms(pcm: FloatArray, offset: Int, len: Int): Float {
        val frameSize = SAMPLE_RATE / 20 // 50 ms
        val end = min(pcm.size, offset + len)
        var peak = 0f
        var pos = offset
        while (pos + frameSize <= end) {
            val r = computeRms(pcm, pos, frameSize)
            if (r > peak) peak = r
            pos += frameSize
        }
        return peak
    }

    /**
     * Finds the lowest-energy 200 ms valley inside [20s..30s] of the current chunk so Whisper splits
     * cleanly between sentences/pauses instead of slicing mid-word.
     */
    private fun findQuietSplitLength(pcm: FloatArray, offset: Int, remaining: Int): Int {
        val minSplit = SAMPLE_RATE * 20
        val maxSplit = min(CHUNK_SAMPLES, remaining)
        if (maxSplit <= minSplit + SAMPLE_RATE / 2) return maxSplit
        val win = SAMPLE_RATE / 5 // 200 ms
        val step = SAMPLE_RATE / 20 // 50 ms
        var bestSplit = maxSplit
        var bestRms = Float.MAX_VALUE
        var rel = minSplit
        while (rel + win <= maxSplit) {
            val r = computeRms(pcm, offset + rel, win)
            if (r < bestRms) {
                bestRms = r
                bestSplit = rel + win / 2
            }
            rel += step
        }
        return bestSplit
    }

    internal fun formatTimestampTag(totalSeconds: Int): String {
        val safe = totalSeconds.coerceAtLeast(0)
        val hrs = safe / 3600
        val mins = (safe % 3600) / 60
        val secs = safe % 60
        return if (hrs > 0) {
            String.format(Locale.ROOT, "[%d:%02d:%02d]", hrs, mins, secs)
        } else {
            String.format(Locale.ROOT, "[%02d:%02d]", mins, secs)
        }
    }

    private fun formatDecodedSequence(
        tokens: List<Int>,
        vocab: WhisperVocab,
        includeTimestamps: Boolean,
        chunkOffsetSeconds: Int
    ): String {
        if (!includeTimestamps) return decodeTokens(tokens, vocab)
        val tsBegin = vocab.timestampBeginId
        val sb = StringBuilder()
        val segTokens = ArrayList<Int>(64)
        var segStartSec = chunkOffsetSeconds

        fun flushSegment() {
            if (segTokens.isEmpty()) return
            val text = decodeTokens(segTokens, vocab).trim()
            segTokens.clear()
            if (text.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(formatTimestampTag(segStartSec)).append(' ').append(text)
            }
        }

        for (tok in tokens) {
            if (tok >= tsBegin) {
                val relSec = ((tok - tsBegin) * 0.02f).toInt().coerceIn(0, 30)
                if (segTokens.isNotEmpty()) {
                    flushSegment()
                }
                segStartSec = chunkOffsetSeconds + relSec
            } else {
                segTokens.add(tok)
            }
        }
        flushSegment()
        return sb.toString().trim()
    }

    private val SILENCE_HALLUCINATIONS = setOf(
        "thank you", "thank you.", "thanks for watching", "thanks for watching.",
        "thank you for watching", "thank you for watching.", "you", "you.",
        "...", "subtitles by the amara.org community", "[blank_audio]", "(music)", "[music]"
    )

    private fun isLikelyHallucination(text: String, chunkRms: Float): Boolean {
        val norm = text.trim().lowercase(Locale.ROOT)
        if (norm.isEmpty()) return true
        if (chunkRms < 0.015f && norm in SILENCE_HALLUCINATIONS) return true
        return false
    }

    private fun stripOverlapPrefix(prevTail: String, current: String): String {
        val prevWords = prevTail.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val curWords = current.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (prevWords.isEmpty() || curWords.isEmpty()) return current
        val maxOverlap = min(6, min(prevWords.size, curWords.size))
        for (k in maxOverlap downTo 1) {
            var match = true
            for (i in 0 until k) {
                val a = prevWords[prevWords.size - k + i].trim('.', ',', '!', '?', ';', ':')
                val b = curWords[i].trim('.', ',', '!', '?', ';', ':')
                if (!a.equals(b, ignoreCase = true)) {
                    match = false
                    break
                }
            }
            if (match) {
                return curWords.drop(k).joinToString(" ")
            }
        }
        return current
    }

    /**
     * Streaming JSON parser for Whisper's `tokenizer.json` (GPT-2 byte-level BPE vocab + special tokens).
     */
    private fun loadWhisperVocab(file: File): WhisperVocab {
        val map = HashMap<Int, String>(52_000)
        val special = HashMap<String, Int>(256)
        var maxId = 51_865
        JsonReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "added_tokens" -> {
                        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                            reader.beginArray()
                            while (reader.hasNext()) {
                                var id = -1
                                var content = ""
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "id" -> id = reader.nextInt()
                                        "content" -> content = reader.nextString()
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()
                                if (id >= 0 && content.isNotEmpty()) {
                                    map[id] = content
                                    special[content] = id
                                    if (id > maxId) maxId = id
                                }
                            }
                            reader.endArray()
                        } else reader.skipValue()
                    }
                    "model" -> {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            if (reader.nextName() == "vocab" && reader.peek() == JsonToken.BEGIN_OBJECT) {
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    val tok = reader.nextName()
                                    val id = reader.nextInt()
                                    map[id] = tok
                                    if (id > maxId) maxId = id
                                }
                                reader.endObject()
                            } else {
                                reader.skipValue()
                            }
                        }
                        reader.endObject()
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
        val arr = arrayOfNulls<String>(maxId + 1)
        for ((id, tok) in map) {
            if (id in arr.indices) arr[id] = tok
        }
        return WhisperVocab(
            idToToken = arr,
            specialTokens = special,
            eotId = special["<|endoftext|>"] ?: TOKEN_EOT,
            sotId = special["<|startoftranscript|>"] ?: TOKEN_SOT,
            transcribeId = special["<|transcribe|>"] ?: TOKEN_TRANSCRIBE,
            noTimestampsId = special["<|notimestamps|>"] ?: TOKEN_NOTIMESTAMPS,
            timestampBeginId = special["<|0.00|>"] ?: TOKEN_TIMESTAMP_BEGIN
        )
    }

    private val byteDecoder: Map<Char, Byte> by lazy {
        val bs = ArrayList<Int>(256)
        for (b in 33..126) bs.add(b)
        for (b in 161..172) bs.add(b)
        for (b in 174..255) bs.add(b)
        val cs = ArrayList<Int>(bs)
        var n = 0
        for (b in 0..255) {
            if (b !in bs) {
                bs.add(b)
                cs.add(256 + n)
                n++
            }
        }
        val map = HashMap<Char, Byte>(256)
        for (i in bs.indices) {
            map[cs[i].toChar()] = bs[i].toByte()
        }
        map
    }

    private fun decodeTokens(ids: List<Int>, vocab: WhisperVocab): String {
        val baos = ByteArrayOutputStream(ids.size * 4)
        for (id in ids) {
            if (id !in vocab.idToToken.indices) continue
            val tok = vocab.idToToken[id] ?: continue
            if (tok.startsWith("<|") && tok.endsWith("|>")) continue
            for (ch in tok) {
                val b = byteDecoder[ch]
                if (b != null) {
                    baos.write(b.toInt() and 0xFF)
                } else {
                    baos.write(ch.toString().toByteArray(StandardCharsets.UTF_8))
                }
            }
        }
        return String(baos.toByteArray(), StandardCharsets.UTF_8).trim()
    }

    // ---- Pure-Kotlin 80-bin Log-Mel Spectrogram (Whisper standard) ----

    private val hannWindow: FloatArray by lazy {
        FloatArray(N_FFT) { i -> (0.5 * (1.0 - cos(2.0 * PI * i / N_FFT))).toFloat() }
    }

    private val melFilters80: Array<FloatArray> by lazy {
        buildSlaneyMelFilterbank(SAMPLE_RATE, N_FFT, 80)
    }

    private val melFilters128: Array<FloatArray> by lazy {
        buildSlaneyMelFilterbank(SAMPLE_RATE, N_FFT, 128)
    }

    // Exact 400-point DFT twiddle tables (201 frequency bins x 400 samples) matching OpenAI whisper/audio.py
    private val dftCos: FloatArray by lazy {
        val nFreqs = N_FFT / 2 + 1
        FloatArray(nFreqs * N_FFT) { idx ->
            val k = idx / N_FFT
            val n = idx % N_FFT
            cos(2.0 * PI * k * n / N_FFT).toFloat()
        }
    }

    private val dftSin: FloatArray by lazy {
        val nFreqs = N_FFT / 2 + 1
        FloatArray(nFreqs * N_FFT) { idx ->
            val k = idx / N_FFT
            val n = idx % N_FFT
            sin(-2.0 * PI * k * n / N_FFT).toFloat()
        }
    }

    private fun computeLogMelSpectrogram(
        pcm: FloatArray,
        activeSamples: Int = pcm.size,
        nMels: Int = N_MELS
    ): FloatArray {
        val nFreqs = N_FFT / 2 + 1
        val halfPad = N_FFT / 2
        val melSpec = FloatArray(nMels * N_FRAMES) { -10.0f }
        val windowed = FloatArray(N_FFT)
        val magSq = FloatArray(nFreqs)
        val win = hannWindow
        val filters = if (nMels == 128) melFilters128 else melFilters80
        val cosT = dftCos
        val sinT = dftSin
        val activeFrames = ((activeSamples + halfPad) / HOP_LENGTH + 2).coerceIn(1, N_FRAMES)
        var maxLog = -10.0f

        for (frame in 0 until activeFrames) {
            val center = frame * HOP_LENGTH
            for (i in 0 until N_FFT) {
                var idx = center - halfPad + i
                // Reflect padding at start/end matching PyTorch torch.stft(center=True)
                if (idx < 0) idx = -idx
                if (idx >= pcm.size) idx = (2 * pcm.size - 2 - idx).coerceIn(0, pcm.lastIndex)
                windowed[i] = pcm[idx] * win[i]
            }
            for (k in 0 until nFreqs) {
                val rowOff = k * N_FFT
                var re = 0f
                var im = 0f
                for (n in 0 until N_FFT) {
                    val x = windowed[n]
                    re += x * cosT[rowOff + n]
                    im += x * sinT[rowOff + n]
                }
                magSq[k] = re * re + im * im
            }
            for (m in 0 until nMels) {
                val f = filters[m]
                var energy = 0f
                for (k in 0 until nFreqs) {
                    energy += f[k] * magSq[k]
                }
                val logVal = log10(max(energy, 1e-10f))
                melSpec[m * N_FRAMES + frame] = logVal
                if (logVal > maxLog) maxLog = logVal
            }
        }
        val floor = maxLog - 8.0f
        for (i in melSpec.indices) {
            val clamped = max(melSpec[i], floor)
            melSpec[i] = (clamped + 4.0f) * 0.25f
        }
        return melSpec
    }

    private fun fftRadix2(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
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
            val half = len shr 1
            val ang = -2.0 * PI / len
            val wLenRe = cos(ang).toFloat()
            val wLenIm = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun buildSlaneyMelFilterbank(sampleRate: Int, fftSize: Int, nMels: Int): Array<FloatArray> {
        fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
        fun melToHz(mel: Double): Double = 700.0 * (Math.pow(10.0, mel / 2595.0) - 1.0)
        val nFreqs = fftSize / 2 + 1
        val minMel = hzToMel(0.0)
        val maxMel = hzToMel(sampleRate / 2.0)
        val melPoints = DoubleArray(nMels + 2) { i -> minMel + (maxMel - minMel) * i / (nMels + 1) }
        val hzPoints = DoubleArray(nMels + 2) { i -> melToHz(melPoints[i]) }
        val binFreqs = DoubleArray(nFreqs) { k -> k.toDouble() * sampleRate / fftSize }

        return Array(nMels) { m ->
            val fLeft = hzPoints[m]
            val fCenter = hzPoints[m + 1]
            val fRight = hzPoints[m + 2]
            val norm = 2.0 / (fRight - fLeft).coerceAtLeast(1e-6)
            FloatArray(nFreqs) { k ->
                val f = binFreqs[k]
                val w = when {
                    f < fLeft || f > fRight -> 0.0
                    f <= fCenter -> (f - fLeft) / (fCenter - fLeft).coerceAtLeast(1e-6)
                    else -> (fRight - f) / (fRight - fCenter).coerceAtLeast(1e-6)
                }
                (w * norm).toFloat()
            }
        }
    }
}

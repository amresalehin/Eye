package com.amresalehin.emregallery.asr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.ModelDownloadHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale

enum class WhisperModelSpec(
    val id: String,
    val displayName: String,
    val approxSizeMb: Int,
    val encoderUrl: String,
    val decoderUrl: String,
    val vocabUrl: String
) {
    WHISPER_TINY_EN(
        id = "whisper-tiny-en",
        displayName = "Whisper Tiny (English, INT8)",
        approxSizeMb = 44,
        encoderUrl = "https://huggingface.co/onnx-community/whisper-tiny.en/resolve/main/onnx/encoder_model_quantized.onnx",
        decoderUrl = "https://huggingface.co/onnx-community/whisper-tiny.en/resolve/main/onnx/decoder_model_quantized.onnx",
        vocabUrl = "https://huggingface.co/onnx-community/whisper-tiny.en/resolve/main/vocab.json"
    ),
    WHISPER_TINY_MULTI(
        id = "whisper-tiny-multi",
        displayName = "Whisper Tiny (Multilingual, INT8)",
        approxSizeMb = 46,
        encoderUrl = "https://huggingface.co/onnx-community/whisper-tiny/resolve/main/onnx/encoder_model_quantized.onnx",
        decoderUrl = "https://huggingface.co/onnx-community/whisper-tiny/resolve/main/onnx/decoder_model_quantized.onnx",
        vocabUrl = "https://huggingface.co/onnx-community/whisper-tiny/resolve/main/vocab.json"
    )
}

/**
 * On-device speech-to-text (ASR) engine using Whisper ONNX models via ONNX Runtime,
 * with automatic sidecar `.srt`/`.vtt` subtitle ingestion fallback.
 */
object WhisperOnnxAsrEngine {
    private const val TOKEN_SOT = 50258L
    private const val TOKEN_EOT = 50257L
    private const val TOKEN_NO_TIMESTAMPS = 50363L
    private const val MAX_DECODE_STEPS = 128

    fun modelDir(context: Context, spec: WhisperModelSpec): File =
        File(File(context.filesDir, "models/asr"), spec.id)

    fun isModelDownloaded(context: Context, spec: WhisperModelSpec): Boolean {
        val dir = modelDir(context, spec)
        return File(dir, "encoder.onnx").length() > 1024L &&
            File(dir, "decoder.onnx").length() > 1024L &&
            File(dir, "vocab.json").length() > 128L
    }

    fun activeDownloadedModel(context: Context): WhisperModelSpec? =
        WhisperModelSpec.entries.firstOrNull { isModelDownloaded(context, it) }

    suspend fun downloadModel(
        context: Context,
        spec: WhisperModelSpec,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = modelDir(context, spec).apply { mkdirs() }
            val files = listOf(
                Triple(spec.vocabUrl, File(dir, "vocab.json"), "Downloading vocabulary…"),
                Triple(spec.encoderUrl, File(dir, "encoder.onnx"), "Downloading Whisper encoder…"),
                Triple(spec.decoderUrl, File(dir, "decoder.onnx"), "Downloading Whisper decoder…")
            )
            val client = ModelDownloadHttpClient.createClient()
            files.forEachIndexed { index, (url, dest, label) ->
                onProgress(index / files.size.toFloat(), label)
                val tmp = File(dir, "${dest.name}.part")
                val req = Request.Builder().url(url).build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code} downloading ${dest.name}")
                    val body = resp.body ?: error("Empty response body for ${dest.name}")
                    val total = body.contentLength()
                    var readTotal = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(tmp).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                out.write(buf, 0, read)
                                readTotal += read
                                if (total > 0L) {
                                    val fileFrac = (readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                    val overall = (index + fileFrac) / files.size.toFloat()
                                    onProgress(overall, label)
                                }
                            }
                        }
                    }
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
            }
            onProgress(1f, "Ready")
        }
    }

    /**
     * Transcribes [item] into timestamped [MediaTranscript] and persists it in [TranscriptStore].
     * Checks for an adjacent `.srt` / `.vtt` subtitle file first for instant zero-cost ingestion,
     * then runs on-device Whisper ONNX inference over 30-second audio chunks.
     */
    suspend fun transcribeMedia(
        context: Context,
        item: MediaItem,
        preferredModel: WhisperModelSpec = WhisperModelSpec.WHISPER_TINY_EN,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<MediaTranscript> = withContext(Dispatchers.IO) {
        runCatching {
            // 1. Check for existing sidecar SRT / VTT subtitle file
            findAdjacentSubtitleFile(item)?.let { subFile ->
                onProgress(0.5f, "Importing sidecar subtitles (${subFile.name})…")
                val segments = parseSubtitles(subFile.readText())
                if (segments.isNotEmpty()) {
                    val transcript = MediaTranscript(
                        mediaUri = item.uri,
                        fullText = segments.joinToString(" ") { it.text }.trim(),
                        segments = segments,
                        language = "auto",
                        modelId = "sidecar:${subFile.extension.lowercase(Locale.ROOT)}"
                    )
                    TranscriptStore.getInstance(context).saveTranscript(transcript)
                    onProgress(1f, "Imported ${segments.size} subtitle cues")
                    return@runCatching transcript
                }
            }

            // 2. Verify Whisper ONNX model availability
            val spec = if (isModelDownloaded(context, preferredModel)) {
                preferredModel
            } else {
                activeDownloadedModel(context)
                    ?: error("No Whisper ONNX model downloaded yet. Download Whisper Tiny in ASR settings.")
            }

            onProgress(0.1f, "Decoding audio track to 16 kHz PCM…")
            val extracted = AudioPcmExtractor.extractMono16k(context, Uri.parse(item.uri))
                ?: error("No decodable audio track found in ${item.name}")

            val dir = modelDir(context, spec)
            val idToToken = loadIdToTokenMap(File(dir, "vocab.json"))
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            }

            val segments = mutableListOf<TranscriptSegment>()
            env.createSession(File(dir, "encoder.onnx").absolutePath, opts).use { encoder ->
                env.createSession(File(dir, "decoder.onnx").absolutePath, opts).use { decoder ->
                    val chunkSamples = AudioPcmExtractor.WHISPER_CHUNK_SAMPLES
                    val totalChunks = ((extracted.pcm16k.size + chunkSamples - 1) / chunkSamples).coerceAtLeast(1)

                    for (chunkIdx in 0 until totalChunks) {
                        val frac = 0.15f + 0.8f * (chunkIdx.toFloat() / totalChunks.toFloat())
                        onProgress(frac, "Transcribing segment ${chunkIdx + 1} of $totalChunks…")

                        val startSample = chunkIdx * chunkSamples
                        val endSample = minOf(startSample + chunkSamples, extracted.pcm16k.size)
                        val slice = extracted.pcm16k.copyOfRange(startSample, endSample)
                        val mel = AudioPcmExtractor.computeLogMelSpectrogram(slice)

                        val text = runWhisperChunk(env, encoder, decoder, mel, idToToken).trim()
                        if (text.isNotEmpty()) {
                            val startMs = (startSample * 1000L) / AudioPcmExtractor.TARGET_SAMPLE_RATE
                            val endMs = (endSample * 1000L) / AudioPcmExtractor.TARGET_SAMPLE_RATE
                            segments.add(TranscriptSegment(startMs, endMs, text))
                        }
                    }
                }
            }

            val fullText = segments.joinToString(" ") { it.text }.trim()
            val transcript = MediaTranscript(
                mediaUri = item.uri,
                fullText = fullText,
                segments = segments,
                language = if (spec == WhisperModelSpec.WHISPER_TINY_EN) "en" else "multi",
                modelId = spec.id
            )
            TranscriptStore.getInstance(context).saveTranscript(transcript)
            onProgress(1f, "Completed")
            transcript
        }
    }

    private fun runWhisperChunk(
        env: OrtEnvironment,
        encoder: OrtSession,
        decoder: OrtSession,
        mel: FloatArray,
        idToToken: Map<Int, String>
    ): String {
        val melShape = longArrayOf(
            1L,
            AudioPcmExtractor.WHISPER_N_MELS.toLong(),
            AudioPcmExtractor.WHISPER_FRAMES_PER_CHUNK.toLong()
        )
        val encInputName = encoder.inputNames.firstOrNull() ?: "input_features"
        val decInputNames = decoder.inputNames.toList()
        val idsInputName = decInputNames.firstOrNull { it.contains("input_ids") } ?: decInputNames.first()
        val hiddenInputName = decInputNames.firstOrNull { it.contains("encoder") || it.contains("hidden") }
            ?: decInputNames.getOrElse(1) { "encoder_hidden_states" }

        return OnnxTensor.createTensor(env, FloatBuffer.wrap(mel), melShape).use { melTensor ->
            encoder.run(mapOf(encInputName to melTensor)).use { encOut ->
                val hiddenTensor = encOut[0] as OnnxTensor
                val tokens = mutableListOf(TOKEN_SOT, TOKEN_NO_TIMESTAMPS)
                val generated = mutableListOf<Int>()

                for (step in 0 until MAX_DECODE_STEPS) {
                    val idsArr = tokens.toLongArray()
                    val idsShape = longArrayOf(1L, idsArr.size.toLong())
                    val nextToken = OnnxTensor.createTensor(env, LongBuffer.wrap(idsArr), idsShape).use { idsTensor ->
                        decoder.run(
                            mapOf(
                                idsInputName to idsTensor,
                                hiddenInputName to hiddenTensor
                            )
                        ).use { decOut ->
                            val logits = decOut[0].value
                            argmaxLastStep(logits)
                        }
                    }
                    if (nextToken == TOKEN_EOT.toInt() || nextToken < 0) break
                    tokens.add(nextToken.toLong())
                    if (nextToken < 50257) {
                        generated.add(nextToken)
                    }
                }
                decodeWhisperTokens(generated, idToToken)
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun argmaxLastStep(logitsObj: Any?): Int {
        val batch = logitsObj as? Array<Array<FloatArray>> ?: return -1
        val seq = batch.firstOrNull() ?: return -1
        val last = seq.lastOrNull() ?: return -1
        var bestIdx = -1
        var bestVal = Float.NEGATIVE_INFINITY
        for (i in last.indices) {
            if (last[i] > bestVal) {
                bestVal = last[i]
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun loadIdToTokenMap(vocabFile: File): Map<Int, String> {
        val json = JSONObject(vocabFile.readText())
        val map = HashMap<Int, String>(json.length())
        val keys = json.keys()
        while (keys.hasNext()) {
            val tok = keys.next()
            val id = json.optInt(tok, -1)
            if (id >= 0) map[id] = tok
        }
        return map
    }

    private fun decodeWhisperTokens(ids: List<Int>, idToToken: Map<Int, String>): String {
        val raw = buildString {
            for (id in ids) {
                append(idToToken[id] ?: "")
            }
        }
        return raw.replace("Ġ", " ").replace("Ċ", "\n").replace(Regex("\\s+"), " ").trim()
    }

    private fun findAdjacentSubtitleFile(item: MediaItem): File? {
        if (item.relativePath.isBlank() || item.name.isBlank()) return null
        val root = Environment.getExternalStorageDirectory()
        val dir = File(root, item.relativePath.trim('/'))
        if (!dir.isDirectory) return null
        val base = item.name.substringBeforeLast('.', item.name)
        return listOf("$base.srt", "$base.vtt", "${item.name}.srt", "${item.name}.vtt")
            .asSequence()
            .map { File(dir, it) }
            .firstOrNull { it.isFile && it.canRead() }
    }

    fun parseSubtitles(raw: String): List<TranscriptSegment> {
        val blocks = raw.replace("\r\n", "\n").split(Regex("\n{2,}"))
        val timeRegex = Regex("""(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})""")
        val out = mutableListOf<TranscriptSegment>()
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val timeIdx = lines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timeIdx < 0) continue
            val match = timeRegex.find(lines[timeIdx]) ?: continue
            val startMs = parseTimestampParts(match.groupValues[1], match.groupValues[2], match.groupValues[3], match.groupValues[4])
            val endMs = parseTimestampParts(match.groupValues[5], match.groupValues[6], match.groupValues[7], match.groupValues[8])
            val text = lines.drop(timeIdx + 1)
                .joinToString(" ")
                .replace(Regex("<[^>]+>"), "")
                .trim()
            if (text.isNotEmpty()) {
                out.add(TranscriptSegment(startMs, endMs, text))
            }
        }
        return out
    }

    private fun parseTimestampParts(hRaw: String, mRaw: String, sRaw: String, msRaw: String): Long {
        val h = hRaw.removeSuffix(":").toLongOrNull() ?: 0L
        val m = mRaw.toLongOrNull() ?: 0L
        val s = sRaw.toLongOrNull() ?: 0L
        val ms = msRaw.toLongOrNull() ?: 0L
        return ((h * 3600L + m * 60L + s) * 1000L) + ms
    }
}
